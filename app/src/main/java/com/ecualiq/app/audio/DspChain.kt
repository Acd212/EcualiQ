package com.ecualiq.app.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Cadena de procesamiento de audio propia (PCM float estéreo entrelazado).
 *
 * preamp -> EQ gráfico 10 bandas -> EQ paramétrico -> 3D (M/S + crossfeed + reverb)
 *        -> compresor (banda completa o multibanda) -> AGC -> balance L/R -> limitador -> clamp
 */
class DspChain(private val sampleRate: Int = 48000) {

    private val graphic = Array(2) { Array(AudioParams.GRAPHIC_BAND_COUNT) { Biquad() } }
    private val parametric = Array(2) { Array(AudioParams.DEFAULT_PARAM_BANDS.size) { Biquad() } }

    @Volatile
    private var params: AudioParams = AudioParams()
    private var lastParams: AudioParams? = null
    private var preamp = 1f

    // Seguimiento del tipo/activo de cada banda paramétrica (igual para ambos canales)
    // para detectar cambios de tipo y reiniciar el estado del biquad al cambiar de topología.
    private val lastParamTypes = arrayOfNulls<FilterType>(AudioParams.DEFAULT_PARAM_BANDS.size)
    private val lastParamActive = BooleanArray(AudioParams.DEFAULT_PARAM_BANDS.size)

    // Estado de la transición de procesado inactivo -> activo para resetear el motor.
    private var lastProcessingEnabled = true

    private var compAttackCoef = 0f
    private var compReleaseCoef = 0f
    private var compEnv = 0f
    private var compGain = 1f
    private var compThreshold = -18f
    private var compMakeup = 1f
    private var compKneeDb = 6f
    private var compMultiband = false
    private var lastCompressorEnabled = false
    // Envolventes y scratch por banda del modo multibanda (0=graves, 1=medios, 2=agudos).
    private val compEnvBands = FloatArray(3)
    private val compBandL = FloatArray(3)
    private val compBandR = FloatArray(3)
    // Crossover multibanda: graves = LP 200 Hz, agudos = HP 4000 Hz, medios = señal − graves − agudos.
    private val mbLowFilters = Array(2) { Biquad() }
    private val mbHighFilters = Array(2) { Biquad() }

    private var limiterThreshold = 0.89f
    private var limiterReleaseCoef = 0f
    private var limiterEnv = 1f

    private var spatialWidth = 0f
    private var spatialCrossfeed = 0f
    private var spatialLpCoef = 0f
    private var lpL = 0f
    private var lpR = 0f
    private var spatialReverbMix = 0f
    private var lastSpatialEnabled = false

    // Ganancia de balance por canal (1 cuando el ajuste por canal está desactivado).
    private var leftBalanceGain = 1f
    private var rightBalanceGain = 1f

    // Reverb estéreo corta estilo Freeverb-lite: 4 combs en paralelo con realimentación
    // amortiguada + 2 allpass en serie por canal. Los delays base (a 44,1 kHz) se escalan
    // con sampleRate y el canal derecho se desplaza ~23 muestras para descorrelacionarlos.
    private val reverbCombBaseDelays = intArrayOf(1116, 1277, 1422, 1557)
    private val reverbAllpassBaseDelays = intArrayOf(556, 341)
    private val reverbCombDelays: Array<IntArray> = Array(2) { ch ->
        IntArray(reverbCombBaseDelays.size) { i ->
            val scaled = (reverbCombBaseDelays[i] * sampleRate.toFloat() / 44100f).roundToInt()
            val spread = if (ch == 1) (23f * sampleRate.toFloat() / 44100f).roundToInt() else 0
            (scaled + spread).coerceAtLeast(1)
        }
    }
    private val reverbAllpassDelays: Array<IntArray> = Array(2) { ch ->
        IntArray(reverbAllpassBaseDelays.size) { i ->
            val scaled = (reverbAllpassBaseDelays[i] * sampleRate.toFloat() / 44100f).roundToInt()
            val spread = if (ch == 1) (23f * sampleRate.toFloat() / 44100f).roundToInt() else 0
            (scaled + spread).coerceAtLeast(1)
        }
    }
    private val reverbCombBuffers: Array<Array<FloatArray>> = Array(2) { ch ->
        Array(reverbCombDelays[ch].size) { i -> FloatArray(reverbCombDelays[ch][i]) }
    }
    private val reverbCombIndices: Array<IntArray> = Array(2) { ch ->
        IntArray(reverbCombDelays[ch].size)
    }
    private val reverbCombFilterStore: Array<FloatArray> = Array(2) { ch ->
        FloatArray(reverbCombDelays[ch].size)
    }
    private val reverbAllpassBuffers: Array<Array<FloatArray>> = Array(2) { ch ->
        Array(reverbAllpassDelays[ch].size) { i -> FloatArray(reverbAllpassDelays[ch][i]) }
    }
    private val reverbAllpassIndices: Array<IntArray> = Array(2) { ch ->
        IntArray(reverbAllpassDelays[ch].size)
    }

    private var agcEnabled = false
    private var agcTargetDb = -18f
    private var agcMaxGainDb = 12f
    private var agcGainDb = 0f
    private var agcTargetGainDb = 0f
    private var agcGain = 1f
    private var agcSmoothCoef = 0f
    private var agcAccum = 0.0
    private var agcCount = 0
    private val agcBlockSamples = (sampleRate / 10) * 2 // 100 ms estéreo

    init {
        // Crossfeed paso-bajo ~700 Hz a 48 kHz.
        spatialLpCoef = (1.0 - exp(-2.0 * Math.PI * 700.0 / sampleRate)).toFloat()
        agcSmoothCoef = 1f - exp(-1f / (sampleRate * 0.6f))

        // Crossover del compresor multibanda (se recalcula también en update()).
        for (ch in 0..1) {
            mbLowFilters[ch].setLowPassButterworth(sampleRate.toFloat(), MB_LOW_CROSSOVER_HZ)
            mbHighFilters[ch].setHighPassButterworth(sampleRate.toFloat(), MB_HIGH_CROSSOVER_HZ)
        }
    }

    fun update(newParams: AudioParams) {
        if (newParams == lastParams) return
        val wasInitialized = lastParams != null
        val prevParams = lastParams
        lastParams = newParams
        params = newParams

        preamp = dbToLin(newParams.preampDb)
        for (ch in 0..1) {
            for (b in 0 until AudioParams.GRAPHIC_BAND_COUNT) {
                graphic[ch][b].setPeaking(
                    sampleRate.toFloat(),
                    AudioParams.GRAPHIC_FREQS[b],
                    newParams.graphicGains.getOrElse(b) { 0f },
                    1.4f,
                )
            }
        }
        // Al activar el EQ gráfico se limpian sus biquads para no arrastrar estado previo.
        val graphicChanged = wasInitialized && newParams.graphicEnabled != prevParams?.graphicEnabled
        if (graphicChanged) {
            for (ch in 0..1) {
                for (b in 0 until AudioParams.GRAPHIC_BAND_COUNT) {
                    graphic[ch][b].reset()
                }
            }
        }
        val bands = newParams.paramBands
        for (i in 0 until AudioParams.DEFAULT_PARAM_BANDS.size) {
            val band = bands.getOrNull(i)
            if (band == null || !band.enabled || abs(band.gainDb) < 0.01f) {
                for (ch in 0..1) {
                    parametric[ch][i].setBypass()
                }
                lastParamActive[i] = false
                lastParamTypes[i] = null
                continue
            }
            // Al pasar de inactivo a activo o al cambiar de tipo de filtro, el estado
            // interno (z1/z2) ya no corresponde a la nueva topología: se reinicia en
            // ambos canales.
            val modeChanged = wasInitialized &&
                (!lastParamActive[i] || lastParamTypes[i] != band.type)
            for (ch in 0..1) {
                val filter = parametric[ch][i]
                if (modeChanged) {
                    filter.reset()
                }
                when (band.type) {
                    FilterType.PEAKING -> filter.setPeaking(sampleRate.toFloat(), band.freqHz, band.gainDb, band.q)
                    FilterType.LOW_SHELF -> filter.setLowShelf(sampleRate.toFloat(), band.freqHz, band.gainDb, band.q)
                    FilterType.HIGH_SHELF -> filter.setHighShelf(sampleRate.toFloat(), band.freqHz, band.gainDb, band.q)
                }
            }
            lastParamActive[i] = true
            lastParamTypes[i] = band.type
        }

        compAttackCoef = exp(-1f / (sampleRate * newParams.compAttackMs.coerceAtLeast(0.1f) / 1000f))
        compReleaseCoef = exp(-1f / (sampleRate * newParams.compReleaseMs.coerceAtLeast(1f) / 1000f))
        compThreshold = newParams.compThresholdDb
        compMakeup = dbToLin(newParams.compMakeupDb)
        compKneeDb = newParams.compKneeDb.coerceIn(0f, 24f)

        for (ch in 0..1) {
            mbLowFilters[ch].setLowPassButterworth(sampleRate.toFloat(), MB_LOW_CROSSOVER_HZ)
            mbHighFilters[ch].setHighPassButterworth(sampleRate.toFloat(), MB_HIGH_CROSSOVER_HZ)
        }
        val compModeChanged = wasInitialized &&
            (newParams.compressorEnabled != lastCompressorEnabled ||
                newParams.compMultiband != compMultiband)
        compMultiband = newParams.compMultiband
        lastCompressorEnabled = newParams.compressorEnabled
        if (compModeChanged) {
            // Al cambiar de modo la envolvente/estado del crossover ya no es válido:
            // se reinicia para evitar transitorios.
            resetCompressorState()
        }

        limiterThreshold = dbToLin(newParams.limiterThresholdDb.coerceIn(-12f, 0f))
        limiterReleaseCoef = exp(-1f / (sampleRate * newParams.limiterReleaseMs.coerceAtLeast(1f) / 1000f))

        val spatialChanged = spatialWidth != newParams.spatialWidth || spatialCrossfeed != newParams.spatialCrossfeed
        spatialWidth = newParams.spatialWidth.coerceIn(0f, 1f)
        spatialCrossfeed = newParams.spatialCrossfeed.coerceIn(0f, 1f)
        if (spatialChanged) {
            lpL = 0f
            lpR = 0f
        }

        val reverbWasOn = lastSpatialEnabled && spatialReverbMix > 0f
        spatialReverbMix = newParams.spatialReverb.coerceIn(0f, 1f)
        val reverbNowOn = newParams.spatialEnabled && spatialReverbMix > 0f
        if (reverbWasOn != reverbNowOn) {
            // Se limpian los buffers al encender/apagar la reverb para no arrastrar colas.
            resetReverbState()
        }
        lastSpatialEnabled = newParams.spatialEnabled

        leftBalanceGain = if (newParams.channelBalanceEnabled) {
            dbToLin(newParams.leftGainDb.coerceIn(-12f, 12f))
        } else {
            1f
        }
        rightBalanceGain = if (newParams.channelBalanceEnabled) {
            dbToLin(newParams.rightGainDb.coerceIn(-12f, 12f))
        } else {
            1f
        }

        agcEnabled = newParams.agcEnabled
        agcTargetDb = newParams.agcTargetDb
        agcMaxGainDb = newParams.agcMaxGainDb
        if (!agcEnabled) {
            agcGainDb = 0f
            agcTargetGainDb = 0f
            agcGain = 1f
            agcAccum = 0.0
            agcCount = 0
        }

        // Al reactivar el procesado (después de masterEnabled=false o bypass) el estado de
        // compresor/reverb/AGC/filtros quedó congelado: se resetea para evitar transitorios.
        val processing = newParams.masterEnabled && !newParams.bypass
        if (wasInitialized && processing && !lastProcessingEnabled) {
            resetState()
        }
        lastProcessingEnabled = processing
    }

    fun resetState() {
        for (ch in 0..1) {
            graphic[ch].forEach { it.reset() }
            parametric[ch].forEach { it.reset() }
        }
        resetCompressorState()
        limiterEnv = 1f
        lpL = 0f
        lpR = 0f
        resetReverbState()
        agcGainDb = 0f
        agcTargetGainDb = 0f
        agcGain = 1f
        agcAccum = 0.0
        agcCount = 0
    }

    private fun resetCompressorState() {
        compEnv = 0f
        compGain = 1f
        compEnvBands.fill(0f)
        compBandL.fill(0f)
        compBandR.fill(0f)
        for (ch in 0..1) {
            mbLowFilters[ch].reset()
            mbHighFilters[ch].reset()
        }
    }

    private fun resetReverbState() {
        for (ch in 0..1) {
            reverbCombBuffers[ch].forEach { it.fill(0f) }
            reverbCombIndices[ch].fill(0)
            reverbCombFilterStore[ch].fill(0f)
            reverbAllpassBuffers[ch].forEach { it.fill(0f) }
            reverbAllpassIndices[ch].fill(0)
        }
    }

    /**
     * Ganancia del compresor (lineal, con makeup) para una envolvente en lineal.
     * Soft knee: dentro de ±knee/2 alrededor del umbral la reducción crece de forma
     * cuadrática; fuera del rango, 0 por debajo y recta de relación por encima.
     */
    private fun compGainFor(env: Float, ratio: Float): Float {
        val envDb = linToDb(env + 1e-6f)
        val over = envDb - compThreshold
        val slope = 1f - 1f / ratio
        val knee = compKneeDb
        val grDb = if (knee <= 0.01f) {
            if (over > 0f) -over * slope else 0f
        } else {
            val halfKnee = knee * 0.5f
            when {
                over <= -halfKnee -> 0f
                over >= halfKnee -> -over * slope
                else -> {
                    val x = over + halfKnee
                    -slope * x * x / (2f * knee)
                }
            }
        }
        return dbToLin(grDb) * compMakeup
    }

    /**
     * Procesa una muestra de la reverb estéreo para el canal [ch] (0 = L, 1 = R):
     * 4 combs realimentados con amortiguación paso-bajo + 2 allpass en serie.
     * Realimentación < 0.8 y amortiguación en (0, 1): siempre estable.
     */
    private fun processReverb(ch: Int, input: Float): Float {
        val scaled = input * REVERB_INPUT_GAIN
        var wet = 0f
        val combs = reverbCombBuffers[ch]
        val combIndices = reverbCombIndices[ch]
        val combStore = reverbCombFilterStore[ch]
        for (i in combs.indices) {
            val buf = combs[i]
            val idx = combIndices[i]
            val out = buf[idx]
            val filtered = out * (1f - REVERB_DAMP) + combStore[i] * REVERB_DAMP
            combStore[i] = filtered
            buf[idx] = scaled + filtered * REVERB_FEEDBACK
            combIndices[i] = if (idx + 1 >= buf.size) 0 else idx + 1
            wet += out
        }
        var ap = wet
        val allpasses = reverbAllpassBuffers[ch]
        val apIndices = reverbAllpassIndices[ch]
        for (i in allpasses.indices) {
            val buf = allpasses[i]
            val idx = apIndices[i]
            val bufOut = buf[idx]
            val out = -ap + bufOut
            buf[idx] = ap + bufOut * REVERB_ALLPASS_FEEDBACK
            apIndices[i] = if (idx + 1 >= buf.size) 0 else idx + 1
            ap = out
        }
        return ap
    }

    /** Procesa `frames` tramas estéreo in-place sobre `buffer` (longitud >= frames*2). */
    fun process(buffer: FloatArray, frames: Int) {
        val p = params
        if (!p.masterEnabled || p.bypass) return

        val compOn = p.compressorEnabled
        val compMulti = compMultiband
        val limiterOn = p.limiterEnabled
        val spatialOn = p.spatialEnabled &&
            (spatialWidth > 0f || spatialCrossfeed > 0f || spatialReverbMix > 0f)
        val balanceOn = p.channelBalanceEnabled
        val ratio = p.compRatio.coerceAtLeast(1f)
        val paramCount = AudioParams.DEFAULT_PARAM_BANDS.size
        val reverbMix = spatialReverbMix
        val reverbDryGain = 1f - REVERB_DRY_DUCK * reverbMix
        val reverbWetGain = 0.5f * reverbMix

        for (i in 0 until frames) {
            val idx = i * 2
            var l = buffer[idx] * preamp
            var r = buffer[idx + 1] * preamp

            // EQ gráfico de 10 bandas (se puede apagar por separado del resto de la cadena)
            if (p.graphicEnabled) {
                for (b in 0 until AudioParams.GRAPHIC_BAND_COUNT) {
                    l = graphic[0][b].process(l)
                    r = graphic[1][b].process(r)
                }
            }

            // EQ paramétrico
            for (b in 0 until paramCount) {
                l = parametric[0][b].process(l)
                r = parametric[1][b].process(r)
            }

            // 3D: ensanchado mid/side + crossfeed con paso-bajo + reverb opcional
            if (spatialOn) {
                val mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f * (1f + spatialWidth)
                var sl = mid + side
                var sr = mid - side
                if (spatialCrossfeed > 0f) {
                    lpL += spatialLpCoef * (sl - lpL)
                    lpR += spatialLpCoef * (sr - lpR)
                    val cf = spatialCrossfeed * 0.5f
                    val nl = sl * (1f - cf) + lpR * cf
                    val nr = sr * (1f - cf) + lpL * cf
                    sl = nl
                    sr = nr
                }
                if (reverbMix > 0f) {
                    val wetL = processReverb(0, sl)
                    val wetR = processReverb(1, sr)
                    l = sl * reverbDryGain + wetL * reverbWetGain
                    r = sr * reverbDryGain + wetR * reverbWetGain
                } else {
                    l = sl
                    r = sr
                }
            }

            // Compresor estéreo enlazado (feed-forward, detector de pico, rodilla suave)
            if (compOn) {
                if (compMulti) {
                    // Crossover de 3 bandas: LP 200 Hz, HP 4000 Hz, medios = señal − graves − agudos.
                    val lowL = mbLowFilters[0].process(l)
                    val lowR = mbLowFilters[1].process(r)
                    val highL = mbHighFilters[0].process(l)
                    val highR = mbHighFilters[1].process(r)
                    compBandL[0] = lowL
                    compBandR[0] = lowR
                    compBandL[1] = l - lowL - highL
                    compBandR[1] = r - lowR - highR
                    compBandL[2] = highL
                    compBandR[2] = highR
                    var outL = 0f
                    var outR = 0f
                    for (band in 0..2) {
                        val peak = max(abs(compBandL[band]), abs(compBandR[band]))
                        val coef = if (peak > compEnvBands[band]) compAttackCoef else compReleaseCoef
                        compEnvBands[band] = coef * compEnvBands[band] + (1f - coef) * peak
                        val gain = compGainFor(compEnvBands[band], ratio)
                        outL += compBandL[band] * gain
                        outR += compBandR[band] * gain
                    }
                    l = outL
                    r = outR
                } else {
                    val peak = max(abs(l), abs(r))
                    val coef = if (peak > compEnv) compAttackCoef else compReleaseCoef
                    compEnv = coef * compEnv + (1f - coef) * peak
                    compGain = compGainFor(compEnv, ratio)
                    l *= compGain
                    r *= compGain
                }
            }

            // AGC / igualador de volumen
            if (agcEnabled) {
                agcAccum += (l * l + r * r).toDouble()
                agcCount += 2
                if (agcCount >= agcBlockSamples) {
                    val rms = sqrt((agcAccum / agcCount).toFloat())
                    val rmsDb = linToDb(rms + 1e-6f)
                    agcTargetGainDb = (agcTargetDb - rmsDb).coerceIn(-6f, agcMaxGainDb)
                    agcAccum = 0.0
                    agcCount = 0
                }
                agcGainDb += (agcTargetGainDb - agcGainDb) * agcSmoothCoef
                agcGain = dbToLin(agcGainDb)
                l *= agcGain
                r *= agcGain
            }

            // Balance independiente izquierdo/derecho (después del AGC, antes del limitador)
            if (balanceOn) {
                l *= leftBalanceGain
                r *= rightBalanceGain
            }

            // Limitador de seguridad
            if (limiterOn) {
                val peak = max(abs(l), abs(r))
                val target = if (peak > limiterThreshold) limiterThreshold / peak else 1f
                limiterEnv = if (target < limiterEnv) {
                    target
                } else {
                    limiterReleaseCoef * limiterEnv + (1f - limiterReleaseCoef) * target
                }
                l *= limiterEnv
                r *= limiterEnv
            }

            buffer[idx] = l.coerceIn(-1f, 1f)
            buffer[idx + 1] = r.coerceIn(-1f, 1f)
        }
    }

    companion object {
        private const val MB_LOW_CROSSOVER_HZ = 200f
        private const val MB_HIGH_CROSSOVER_HZ = 4000f
        private const val REVERB_FEEDBACK = 0.72f
        private const val REVERB_DAMP = 0.25f
        private const val REVERB_ALLPASS_FEEDBACK = 0.5f
        private const val REVERB_INPUT_GAIN = 0.25f
        private const val REVERB_DRY_DUCK = 0.35f

        fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
        fun linToDb(lin: Float): Float = 20f * ln(lin.coerceAtLeast(1e-9f)) / ln(10f)
    }
}
