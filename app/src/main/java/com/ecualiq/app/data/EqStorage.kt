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

/** Convierte un [Double] posiblemente no finito (NaN/Infinity) en un [Float] seguro. */
private fun finiteOr(value: Double, default: Float): Float =
    if (value.isFinite()) value.toFloat() else default

/**
 * Normaliza la lista de bandas del EQ paramétrico para el motor: devuelve
 * SIEMPRE exactamente [AudioParams.DEFAULT_PARAM_BANDS.size] bandas (8).
 *
 * - Toma las primeras bandas de [bands] y descarta silenciosamente las extra.
 * - Rellena las ausentes con el default de ese índice.
 * - Fuerza `id = index` (IDs únicos 0..7).
 * - Clampa `freqHz` a 20..20000 Hz, `gainDb` a −12..+12 dB y `q` a 0.3..10
 *   (los valores no finitos caen al default del índice).
 * - Valida el [FilterType]: si llega inválido se usa el del default del índice.
 */
internal fun normalizeParamBands(bands: List<ParamBand>): List<ParamBand> =
    List(AudioParams.DEFAULT_PARAM_BANDS.size) { index ->
        val default = AudioParams.DEFAULT_PARAM_BANDS[index]
        val incoming = bands.getOrNull(index) ?: return@List default.copy(id = index)
        val type = try {
            FilterType.valueOf(incoming.type.name)
        } catch (_: Exception) {
            default.type
        }
        incoming.copy(
            id = index,
            type = type,
            freqHz = finiteOr(incoming.freqHz.toDouble(), default.freqHz).coerceIn(20f, 20000f),
            gainDb = finiteOr(incoming.gainDb.toDouble(), default.gainDb).coerceIn(-12f, 12f),
            q = finiteOr(incoming.q.toDouble(), default.q).coerceIn(0.3f, 10f),
        )
    }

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

    /** Preset del EQ paramétrico (solo las bandas). */
    data class ParametricPreset(
        val id: Long,
        val name: String,
        val bands: List<ParamBand>,
    )

    private val keyAudioParams = stringPreferencesKey("audio_params")
    private val keyUserPresets = stringPreferencesKey("user_presets")
    private val keyParamPresets = stringPreferencesKey("param_presets")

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

    private val _paramPresets = MutableStateFlow<List<ParametricPreset>>(emptyList())

    /** Presets del EQ paramétrico guardados por el usuario. */
    val paramPresets: StateFlow<List<ParametricPreset>> = _paramPresets.asStateFlow()

    private val _ready = MutableStateFlow(false)

    /** `true` cuando la carga inicial de [init] ha terminado (con éxito o no). */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /**
     * Inicializa el almacenamiento (idempotente). Carga los parámetros, los
     * presets y los presets paramétricos guardados y después empieza a
     * persistir los cambios de [AudioState.params] con debounce de 400 ms.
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
                        // Solo se aplican si el usuario aún no ha cambiado nada,
                        // para no pisar ajustes hechos antes de terminar la carga.
                        if (AudioState.params.value == AudioParams()) {
                            AudioState.update { parsed.copy(bypass = false) }
                        }
                    }
                }
                prefs[keyUserPresets]?.let { json ->
                    mutex.withLock {
                        _userPresets.value = parseUserPresets(json)
                    }
                }
                prefs[keyParamPresets]?.let { json ->
                    mutex.withLock {
                        _paramPresets.value = parseParametricPresets(json)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Nunca se debe crashear al arrancar por datos corruptos.
            }

            // La carga (correcta o con error) terminó: la UI puede mostrarse.
            _ready.value = true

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

    /**
     * Guarda las bandas actuales del paramétrico (o [bands]) como preset
     * paramétrico. Si [name] está vacío se genera un nombre automático
     * `"Preset N"` (mismo patrón que [savePreset]).
     */
    fun saveParametricPreset(name: String, bands: List<ParamBand> = AudioState.params.value.paramBands) {
        val trimmed = name.trim()
        val presetName = trimmed.ifEmpty {
            var n = _paramPresets.value.size + 1
            while (_paramPresets.value.any { it.name == "Preset $n" }) n++
            "Preset $n"
        }
        val preset = ParametricPreset(
            id = System.currentTimeMillis(),
            name = presetName,
            bands = normalizeParamBands(bands),
        )
        _paramPresets.update { current -> current + preset }
        persistParametricPresetsAsync()
    }

    /**
     * Aplica un preset paramétrico: SOLO cambia las bandas del EQ paramétrico.
     * No toca el preamp, las ganancias gráficas, ni el resto de efectos.
     */
    fun applyParametricPreset(preset: ParametricPreset) {
        AudioState.update { it.copy(paramBands = normalizeParamBands(preset.bands)) }
    }

    /** Elimina el preset paramétrico con el [id] indicado. */
    fun deleteParametricPreset(id: Long) {
        _paramPresets.update { current -> current.filterNot { it.id == id } }
        persistParametricPresetsAsync()
    }

    /** Elimina todos los presets paramétricos. */
    fun clearParametricPresets() {
        _paramPresets.value = emptyList()
        persistParametricPresetsAsync()
    }

    /** Restablece todos los parámetros a sus valores por defecto. */
    fun resetParams() {
        AudioState.update { AudioParams() }
    }

    // ---------- Copia de seguridad (JSON) ----------

    /**
     * Serializa en JSON el estado actual ([AudioState.params] con `bypass = false`),
     * todos los presets personalizados y todos los presets paramétricos, en un
     * formato reconocible por [importBackupJson].
     */
    fun exportBackupJson(): String {
        val params = AudioState.params.value
        return JSONObject().apply {
            put("format", BACKUP_FORMAT)
            put("version", BACKUP_VERSION)
            put("audioParams", audioParamsToJson(params.copy(bypass = false)))
            put("userPresets", userPresetsToJson(_userPresets.value))
            put("paramPresets", parametricPresetsToJson(_paramPresets.value))
        }.toString()
    }

    /**
     * Restaura una copia creada con [exportBackupJson]: aplica los parámetros de
     * audio conservando el estado de bypass actual y reemplaza los presets
     * personalizados por los de la copia.
     *
     * Los presets paramétricos solo se reemplazan si la copia los incluye: en
     * una copia antigua (sin `"paramPresets"`) se conservan los actuales.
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

        // Si la copia no incluye presets paramétricos (backup antiguo), se
        // conservan los actuales.
        root.optJSONArray("paramPresets")?.let { array ->
            _paramPresets.value = parseParametricPresets(array.toString())
            persistParametricPresetsAsync()
        }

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

    private fun persistParametricPresetsAsync() {
        scope.launch {
            mutex.withLock {
                persistParametricPresets()
            }
        }
    }

    /** Debe llamarse con [mutex] adquirido; serializa la lista más reciente. */
    private suspend fun persistParametricPresets() {
        val ctx = appContext ?: return
        val snapshot = _paramPresets.value
        try {
            ctx.eqDataStore.edit { prefs ->
                prefs[keyParamPresets] = serializeParametricPresets(snapshot)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Ignorar fallos transitorios de escritura.
        }
    }

    /**
     * Guarda inmediatamente (sin debounce) el estado actual: parámetros de
     * audio (con `bypass = false`), presets personalizados y presets
     * paramétricos. Es seguro llamarlo antes de que termine [init] o en
     * pruebas sin Android (no hace nada si no hay contexto).
     */
    fun flushNow() {
        val ctx = appContext ?: return
        scope.launch {
            mutex.withLock {
                try {
                    val paramsJson = serializeAudioParams(AudioState.params.value.copy(bypass = false))
                    val userPresetsJson = serializeUserPresets(_userPresets.value)
                    val paramPresetsJson = serializeParametricPresets(_paramPresets.value)
                    ctx.eqDataStore.edit { prefs ->
                        prefs[keyAudioParams] = paramsJson
                        prefs[keyUserPresets] = userPresetsJson
                        prefs[keyParamPresets] = paramPresetsJson
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Ignorar fallos transitorios de escritura.
                }
            }
        }
    }

    // ---------- Serialización de AudioParams ----------

    private fun serializeAudioParams(params: AudioParams): String =
        audioParamsToJson(params.copy(bypass = false)).toString()

    /**
     * Serializa una lista de bandas paramétricas a JSON. El `bypass` no aplica
     * a las bandas y no se serializa.
     */
    private fun bandsToJson(bands: List<ParamBand>): JSONArray {
        val array = JSONArray()
        bands.forEach { band ->
            array.put(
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
        return array
    }

    private fun audioParamsToJson(params: AudioParams): JSONObject {
        val graphic = JSONArray()
        params.graphicGains.forEach { gain -> graphic.put(gain.toDouble()) }

        return JSONObject().apply {
            put("masterEnabled", params.masterEnabled)
            put("graphicEnabled", params.graphicEnabled)
            // El bypass es temporal: siempre se guarda como false.
            put("bypass", false)
            put("preampDb", params.preampDb.toDouble())
            put("graphicGains", graphic)
            put("paramBands", bandsToJson(params.paramBands))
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

    /** Clampa un campo numérico a [range]; los no finitos caen a [default]. */
    private fun clampField(
        obj: JSONObject,
        key: String,
        default: Float,
        range: ClosedFloatingPointRange<Float>,
    ): Float = finiteOr(obj.optDouble(key, default.toDouble()), default)
        .coerceIn(range.start, range.endInclusive)

    /** Parsea una banda paramétrica desde JSON con defaults tolerantes. */
    private fun parseParamBand(obj: JSONObject, defaultBand: ParamBand): ParamBand {
        val type = try {
            FilterType.valueOf(obj.optString("type", defaultBand.type.name))
        } catch (_: Exception) {
            defaultBand.type
        }
        return ParamBand(
            id = obj.optInt("id", defaultBand.id),
            enabled = obj.optBoolean("enabled", defaultBand.enabled),
            type = type,
            freqHz = finiteOr(obj.optDouble("freqHz", defaultBand.freqHz.toDouble()), defaultBand.freqHz),
            gainDb = finiteOr(obj.optDouble("gainDb", defaultBand.gainDb.toDouble()), defaultBand.gainDb),
            q = finiteOr(obj.optDouble("q", defaultBand.q.toDouble()), defaultBand.q),
        )
    }

    private fun parseAudioParamsObject(obj: JSONObject): AudioParams {
        val defaults = AudioParams()

        // El EQ gráfico tiene SIEMPRE 10 ganancias, clampeadas a −12..+12 dB.
        val graphicArray = obj.optJSONArray("graphicGains")
        val graphicGains = if (graphicArray != null) {
            List(AudioParams.GRAPHIC_BAND_COUNT) { index ->
                finiteOr(graphicArray.optDouble(index, 0.0), 0f).coerceIn(-12f, 12f)
            }
        } else {
            defaults.graphicGains
        }

        // El paramétrico se normaliza siempre: exactamente 8 bandas con IDs
        // únicos y valores dentro de rango. Las extra (> 8) se descartan
        // silenciosamente y las ausentes se rellenan con los defaults.
        val bandsArray = obj.optJSONArray("paramBands")
        val parsedBands = if (bandsArray != null) {
            List(bandsArray.length()) { index ->
                val defaultBand = AudioParams.DEFAULT_PARAM_BANDS.getOrNull(index)
                    ?: ParamBand(id = index)
                bandsArray.optJSONObject(index)?.let { parseParamBand(it, defaultBand) }
            }.filterNotNull()
        } else {
            emptyList()
        }
        val paramBands = normalizeParamBands(parsedBands)

        return AudioParams(
            masterEnabled = obj.optBoolean("masterEnabled", defaults.masterEnabled),
            graphicEnabled = obj.optBoolean("graphicEnabled", defaults.graphicEnabled),
            bypass = false,
            preampDb = clampField(obj, "preampDb", defaults.preampDb, -15f..15f),
            graphicGains = graphicGains,
            paramBands = paramBands,
            compressorEnabled = obj.optBoolean("compressorEnabled", defaults.compressorEnabled),
            compThresholdDb = clampField(obj, "compThresholdDb", defaults.compThresholdDb, -60f..0f),
            compRatio = clampField(obj, "compRatio", defaults.compRatio, 1f..20f),
            compAttackMs = clampField(obj, "compAttackMs", defaults.compAttackMs, 1f..100f),
            compReleaseMs = clampField(obj, "compReleaseMs", defaults.compReleaseMs, 20f..1000f),
            compMakeupDb = clampField(obj, "compMakeupDb", defaults.compMakeupDb, 0f..12f),
            compKneeDb = clampField(obj, "compKneeDb", defaults.compKneeDb, 0f..24f),
            compMultiband = obj.optBoolean("compMultiband", defaults.compMultiband),
            limiterEnabled = obj.optBoolean("limiterEnabled", defaults.limiterEnabled),
            limiterThresholdDb = clampField(obj, "limiterThresholdDb", defaults.limiterThresholdDb, -6f..0f),
            limiterReleaseMs = clampField(obj, "limiterReleaseMs", defaults.limiterReleaseMs, 10f..500f),
            spatialEnabled = obj.optBoolean("spatialEnabled", defaults.spatialEnabled),
            spatialWidth = clampField(obj, "spatialWidth", defaults.spatialWidth, 0f..1f),
            spatialCrossfeed = clampField(obj, "spatialCrossfeed", defaults.spatialCrossfeed, 0f..1f),
            spatialReverb = clampField(obj, "spatialReverb", defaults.spatialReverb, 0f..1f),
            agcEnabled = obj.optBoolean("agcEnabled", defaults.agcEnabled),
            agcTargetDb = clampField(obj, "agcTargetDb", defaults.agcTargetDb, -30f..-6f),
            agcMaxGainDb = clampField(obj, "agcMaxGainDb", defaults.agcMaxGainDb, 0f..24f),
            muteOriginal = obj.optBoolean("muteOriginal", defaults.muteOriginal),
            outputGain = clampField(obj, "outputGain", defaults.outputGain, 0f..1f),
            channelBalanceEnabled = obj.optBoolean("channelBalanceEnabled", defaults.channelBalanceEnabled),
            leftGainDb = clampField(obj, "leftGainDb", defaults.leftGainDb, -12f..12f),
            rightGainDb = clampField(obj, "rightGainDb", defaults.rightGainDb, -12f..12f),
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

    // ---------- Serialización de presets paramétricos ----------

    private fun serializeParametricPresets(presets: List<ParametricPreset>): String =
        parametricPresetsToJson(presets).toString()

    private fun parametricPresetsToJson(presets: List<ParametricPreset>): JSONArray {
        val array = JSONArray()
        presets.forEach { preset ->
            array.put(
                JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("bands", bandsToJson(preset.bands))
                },
            )
        }
        return array
    }

    private fun parseParametricPresets(json: String): List<ParametricPreset> = try {
        val array = JSONArray(json)
        List(array.length()) { index ->
            val obj = array.optJSONObject(index)
            if (obj == null) {
                null
            } else {
                val name = obj.optString("name").ifEmpty { "Preset ${index + 1}" }
                val bandsArray = obj.optJSONArray("bands")
                val bands = if (bandsArray != null) {
                    List(bandsArray.length()) { bandIndex ->
                        val defaultBand = AudioParams.DEFAULT_PARAM_BANDS.getOrNull(bandIndex)
                            ?: ParamBand(id = bandIndex)
                        bandsArray.optJSONObject(bandIndex)?.let { parseParamBand(it, defaultBand) }
                    }.filterNotNull()
                } else {
                    emptyList()
                }
                ParametricPreset(
                    id = obj.optLong("id", (index + 1).toLong()),
                    name = name,
                    bands = normalizeParamBands(bands),
                )
            }
        }.filterNotNull()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
}
