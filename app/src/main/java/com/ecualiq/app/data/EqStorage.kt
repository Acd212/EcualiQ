package com.ecualiq.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ecualiq.app.audio.AudioParams
import com.ecualiq.app.audio.AudioState
import com.ecualiq.app.audio.FilterType
import com.ecualiq.app.audio.ParamBand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

private val Context.eqDataStore: DataStore<Preferences> by preferencesDataStore(name = "eq_storage")

/**
 * Persistencia de [AudioParams] y de los presets personalizados del usuario
 * con DataStore Preferences + JSON (`org.json`).
 *
 * El [AudioParams.bypass] nunca se guarda como `true`: siempre se serializa
 * como `false` (es un estado temporal de la notificación).
 */
object EqStorage {

    /** Preset creado por el usuario: parámetros completos del motor de audio. */
    data class CustomPreset(
        val id: Long,
        val name: String,
        val params: AudioParams,
    )

    private val keyAudioParams = stringPreferencesKey("audio_params")
    private val keyUserPresets = stringPreferencesKey("user_presets")

    private const val BACKUP_FORMAT = "ecualiq-backup"
    private const val BACKUP_VERSION = 1

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    @Volatile
    private var initialized = false

    @Volatile
    private var appContext: Context? = null

    private val _userPresets = MutableStateFlow<List<CustomPreset>>(emptyList())

    /** Presets personalizados guardados por el usuario. */
    val userPresets: StateFlow<List<CustomPreset>> = _userPresets.asStateFlow()

    /**
     * Inicializa el almacenamiento (idempotente). Carga los parámetros y los
     * presets guardados y después empieza a persistir los cambios de
     * [AudioState.params] con debounce de 400 ms.
     */
    @OptIn(FlowPreview::class)
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val ctx = context.applicationContext
        appContext = ctx

        scope.launch {
            try {
                val prefs = ctx.eqDataStore.data.first()
                prefs[keyAudioParams]?.let { json ->
                    parseAudioParams(json)?.let { parsed ->
                        AudioState.update { parsed.copy(bypass = false) }
                    }
                }
                prefs[keyUserPresets]?.let { json ->
                    mutex.withLock {
                        _userPresets.value = parseUserPresets(json)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Nunca se debe crashear al arrancar por datos corruptos.
            }

            // Se empieza a guardar solo tras la carga, para no sobrescribir
            // lo guardado con los valores por defecto durante el arranque.
            scope.launch {
                AudioState.params.debounce(400).collect { params ->
                    try {
                        val json = serializeAudioParams(params.copy(bypass = false))
                        ctx.eqDataStore.edit { prefs ->
                            prefs[keyAudioParams] = json
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Ignorar fallos transitorios de escritura.
                    }
                }
            }
        }
    }

    /** Guarda el preset actual (o [params]) como preset personalizado. */
    fun savePreset(name: String, params: AudioParams = AudioState.params.value) {
        val trimmed = name.trim()
        val presetName = trimmed.ifEmpty {
            var n = _userPresets.value.size + 1
            while (_userPresets.value.any { it.name == "Preset $n" }) n++
            "Preset $n"
        }
        val preset = CustomPreset(
            id = System.currentTimeMillis(),
            name = presetName,
            params = params,
        )
        _userPresets.update { current -> current + preset }
        persistPresetsAsync()
    }

    /** Elimina el preset personalizado con el [id] indicado. */
    fun deletePreset(id: Long) {
        _userPresets.update { current -> current.filterNot { it.id == id } }
        persistPresetsAsync()
    }

    /** Elimina todos los presets personalizados. */
    fun clearPresets() {
        _userPresets.value = emptyList()
        persistPresetsAsync()
    }

    /** Aplica un preset personalizado conservando el estado de bypass actual. */
    fun applyPreset(preset: CustomPreset) {
        AudioState.update { preset.params.copy(bypass = it.bypass) }
    }

    /** Restablece todos los parámetros a sus valores por defecto. */
    fun resetParams() {
        AudioState.update { AudioParams() }
    }

    // ---------- Copia de seguridad (JSON) ----------

    /**
     * Serializa en JSON el estado actual ([AudioState.params] con `bypass = false`)
     * y todos los presets personalizados, en un formato reconocible por
     * [importBackupJson].
     */
    fun exportBackupJson(): String {
        val params = AudioState.params.value
        return JSONObject().apply {
            put("format", BACKUP_FORMAT)
            put("version", BACKUP_VERSION)
            put("audioParams", audioParamsToJson(params.copy(bypass = false)))
            put("userPresets", userPresetsToJson(_userPresets.value))
        }.toString()
    }

    /**
     * Restaura una copia creada con [exportBackupJson]: aplica los parámetros de
     * audio conservando el estado de bypass actual y reemplaza los presets
     * personalizados por los de la copia.
     *
     * @throws IllegalArgumentException si el JSON no tiene el formato esperado.
     * @return mensaje de éxito para mostrar al usuario.
     */
    fun importBackupJson(json: String): String {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            throw IllegalArgumentException("Formato de copia no reconocido")
        }
        if (root.optString("format") != BACKUP_FORMAT) {
            throw IllegalArgumentException("Formato de copia no reconocido")
        }
        val paramsObj = root.optJSONObject("audioParams")
            ?: throw IllegalArgumentException("Formato de copia no reconocido")

        val importedParams = parseAudioParamsObject(paramsObj)
        AudioState.update { importedParams.copy(bypass = it.bypass) }

        // Los presets de la copia reemplazan por completo a los actuales.
        val importedPresets = root.optJSONArray("userPresets")?.let { array ->
            parseUserPresets(array.toString())
        } ?: emptyList()
        _userPresets.value = importedPresets
        persistPresetsAsync()

        return "Copia restaurada: ${importedPresets.size} presets"
    }

    private fun persistPresetsAsync() {
        scope.launch {
            mutex.withLock {
                persistUserPresets()
            }
        }
    }

    /** Debe llamarse con [mutex] adquirido; serializa la lista más reciente. */
    private suspend fun persistUserPresets() {
        val ctx = appContext ?: return
        val snapshot = _userPresets.value
        try {
            ctx.eqDataStore.edit { prefs ->
                prefs[keyUserPresets] = serializeUserPresets(snapshot)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Ignorar fallos transitorios de escritura.
        }
    }

    // ---------- Serialización de AudioParams ----------

    private fun serializeAudioParams(params: AudioParams): String =
        audioParamsToJson(params.copy(bypass = false)).toString()

    private fun audioParamsToJson(params: AudioParams): JSONObject {
        val graphic = JSONArray()
        params.graphicGains.forEach { gain -> graphic.put(gain.toDouble()) }

        val bands = JSONArray()
        params.paramBands.forEach { band ->
            bands.put(
                JSONObject().apply {
                    put("id", band.id)
                    put("enabled", band.enabled)
                    put("type", band.type.name)
                    put("freqHz", band.freqHz.toDouble())
                    put("gainDb", band.gainDb.toDouble())
                    put("q", band.q.toDouble())
                },
            )
        }

        return JSONObject().apply {
            put("masterEnabled", params.masterEnabled)
            // El bypass es temporal: siempre se guarda como false.
            put("bypass", false)
            put("preampDb", params.preampDb.toDouble())
            put("graphicGains", graphic)
            put("paramBands", bands)
            put("compressorEnabled", params.compressorEnabled)
            put("compThresholdDb", params.compThresholdDb.toDouble())
            put("compRatio", params.compRatio.toDouble())
            put("compAttackMs", params.compAttackMs.toDouble())
            put("compReleaseMs", params.compReleaseMs.toDouble())
            put("compMakeupDb", params.compMakeupDb.toDouble())
            put("compKneeDb", params.compKneeDb.toDouble())
            put("compMultiband", params.compMultiband)
            put("limiterEnabled", params.limiterEnabled)
            put("limiterThresholdDb", params.limiterThresholdDb.toDouble())
            put("limiterReleaseMs", params.limiterReleaseMs.toDouble())
            put("spatialEnabled", params.spatialEnabled)
            put("spatialWidth", params.spatialWidth.toDouble())
            put("spatialCrossfeed", params.spatialCrossfeed.toDouble())
            put("spatialReverb", params.spatialReverb.toDouble())
            put("agcEnabled", params.agcEnabled)
            put("agcTargetDb", params.agcTargetDb.toDouble())
            put("agcMaxGainDb", params.agcMaxGainDb.toDouble())
            put("muteOriginal", params.muteOriginal)
            put("outputGain", params.outputGain.toDouble())
            put("channelBalanceEnabled", params.channelBalanceEnabled)
            put("leftGainDb", params.leftGainDb.toDouble())
            put("rightGainDb", params.rightGainDb.toDouble())
        }
    }

    /**
     * Parsea un JSON de parámetros. Devuelve `null` solo si el JSON es
     * inválido; los campos ausentes o parciales caen a los valores por
     * defecto de [AudioParams].
     */
    private fun parseAudioParams(json: String): AudioParams? = try {
        parseAudioParamsObject(JSONObject(json))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun parseAudioParamsObject(obj: JSONObject): AudioParams {
        val defaults = AudioParams()

        val graphicArray = obj.optJSONArray("graphicGains")
        val graphicGains = if (graphicArray != null) {
            List(AudioParams.GRAPHIC_BAND_COUNT) { index ->
                graphicArray.optDouble(index, 0.0).toFloat()
            }
        } else {
            defaults.graphicGains
        }

        val bandsArray = obj.optJSONArray("paramBands")
        val paramBands = if (bandsArray != null && bandsArray.length() > 0) {
            List(bandsArray.length()) { index ->
                val defaultBand = AudioParams.DEFAULT_PARAM_BANDS.getOrNull(index)
                    ?: ParamBand(id = index)
                val bandObj = bandsArray.optJSONObject(index)
                if (bandObj == null) {
                    defaultBand
                } else {
                    val typeName = bandObj.optString("type", defaultBand.type.name)
                    val type = try {
                        FilterType.valueOf(typeName)
                    } catch (_: Exception) {
                        defaultBand.type
                    }
                    ParamBand(
                        id = bandObj.optInt("id", defaultBand.id),
                        enabled = bandObj.optBoolean("enabled", defaultBand.enabled),
                        type = type,
                        freqHz = bandObj.optDouble("freqHz", defaultBand.freqHz.toDouble()).toFloat(),
                        gainDb = bandObj.optDouble("gainDb", defaultBand.gainDb.toDouble()).toFloat(),
                        q = bandObj.optDouble("q", defaultBand.q.toDouble()).toFloat(),
                    )
                }
            }
        } else {
            defaults.paramBands
        }

        return AudioParams(
            masterEnabled = obj.optBoolean("masterEnabled", defaults.masterEnabled),
            bypass = false,
            preampDb = obj.optDouble("preampDb", defaults.preampDb.toDouble()).toFloat(),
            graphicGains = graphicGains,
            paramBands = paramBands,
            compressorEnabled = obj.optBoolean("compressorEnabled", defaults.compressorEnabled),
            compThresholdDb = obj.optDouble("compThresholdDb", defaults.compThresholdDb.toDouble()).toFloat(),
            compRatio = obj.optDouble("compRatio", defaults.compRatio.toDouble()).toFloat(),
            compAttackMs = obj.optDouble("compAttackMs", defaults.compAttackMs.toDouble()).toFloat(),
            compReleaseMs = obj.optDouble("compReleaseMs", defaults.compReleaseMs.toDouble()).toFloat(),
            compMakeupDb = obj.optDouble("compMakeupDb", defaults.compMakeupDb.toDouble()).toFloat(),
            compKneeDb = obj.optDouble("compKneeDb", defaults.compKneeDb.toDouble()).toFloat(),
            compMultiband = obj.optBoolean("compMultiband", defaults.compMultiband),
            limiterEnabled = obj.optBoolean("limiterEnabled", defaults.limiterEnabled),
            limiterThresholdDb = obj.optDouble("limiterThresholdDb", defaults.limiterThresholdDb.toDouble()).toFloat(),
            limiterReleaseMs = obj.optDouble("limiterReleaseMs", defaults.limiterReleaseMs.toDouble()).toFloat(),
            spatialEnabled = obj.optBoolean("spatialEnabled", defaults.spatialEnabled),
            spatialWidth = obj.optDouble("spatialWidth", defaults.spatialWidth.toDouble()).toFloat(),
            spatialCrossfeed = obj.optDouble("spatialCrossfeed", defaults.spatialCrossfeed.toDouble()).toFloat(),
            spatialReverb = obj.optDouble("spatialReverb", defaults.spatialReverb.toDouble()).toFloat(),
            agcEnabled = obj.optBoolean("agcEnabled", defaults.agcEnabled),
            agcTargetDb = obj.optDouble("agcTargetDb", defaults.agcTargetDb.toDouble()).toFloat(),
            agcMaxGainDb = obj.optDouble("agcMaxGainDb", defaults.agcMaxGainDb.toDouble()).toFloat(),
            muteOriginal = obj.optBoolean("muteOriginal", defaults.muteOriginal),
            outputGain = obj.optDouble("outputGain", defaults.outputGain.toDouble()).toFloat(),
            channelBalanceEnabled = obj.optBoolean("channelBalanceEnabled", defaults.channelBalanceEnabled),
            leftGainDb = obj.optDouble("leftGainDb", defaults.leftGainDb.toDouble()).toFloat(),
            rightGainDb = obj.optDouble("rightGainDb", defaults.rightGainDb.toDouble()).toFloat(),
        )
    }

    // ---------- Serialización de presets personalizados ----------

    private fun serializeUserPresets(presets: List<CustomPreset>): String =
        userPresetsToJson(presets).toString()

    private fun userPresetsToJson(presets: List<CustomPreset>): JSONArray {
        val array = JSONArray()
        presets.forEach { preset ->
            array.put(
                JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("params", audioParamsToJson(preset.params.copy(bypass = false)))
                },
            )
        }
        return array
    }

    private fun parseUserPresets(json: String): List<CustomPreset> = try {
        val array = JSONArray(json)
        List(array.length()) { index ->
            val obj = array.optJSONObject(index)
            if (obj == null) {
                null
            } else {
                val name = obj.optString("name").ifEmpty { "Preset ${index + 1}" }
                val paramsObj = obj.optJSONObject("params")
                val params = if (paramsObj != null) {
                    parseAudioParamsObject(paramsObj)
                } else {
                    AudioParams()
                }
                CustomPreset(
                    id = obj.optLong("id", (index + 1).toLong()),
                    name = name,
                    params = params,
                )
            }
        }.filterNotNull()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
}
