package com.ecualiq.app.audio

/** Tipo de filtro del ecualizador paramétrico. */
enum class FilterType(val label: String) {
    PEAKING("Campana"),
    LOW_SHELF("Graves"),
    HIGH_SHELF("Agudos"),
}

/** Una banda del ecualizador paramétrico. */
data class ParamBand(
    val id: Int,
    val enabled: Boolean = true,
    val type: FilterType = FilterType.PEAKING,
    val freqHz: Float = 1000f,
    val gainDb: Float = 0f,
    val q: Float = 1f,
)

/** Parámetros completos del motor de audio. Inmutable: se actualiza con copy(). */
data class AudioParams(
    /** Interruptor maestro del ecualizador (si está apagado, el audio pasa sin procesar). */
    val masterEnabled: Boolean = true,
    /** "Pausar" de la notificación: bypass temporal sin detener la captura. */
    val bypass: Boolean = false,
    val preampDb: Float = 0f,
    val graphicGains: List<Float> = List(GRAPHIC_BAND_COUNT) { 0f },
    /** Interruptor del EQ gráfico de 10 bandas. Si está apagado, el preamp, el paramétrico y el resto siguen activos. */
    val graphicEnabled: Boolean = true,
    val paramBands: List<ParamBand> = DEFAULT_PARAM_BANDS,
    val compressorEnabled: Boolean = false,
    val compThresholdDb: Float = -18f,
    val compRatio: Float = 3f,
    val compAttackMs: Float = 10f,
    val compReleaseMs: Float = 120f,
    val compMakeupDb: Float = 0f,
    /** Rodilla suave del compresor en dB (0..24). */
    val compKneeDb: Float = 6f,
    /** Compresor multibanda (3 bandas) en lugar de banda completa. */
    val compMultiband: Boolean = false,
    val limiterEnabled: Boolean = true,
    val limiterThresholdDb: Float = -1f,
    val limiterReleaseMs: Float = 80f,
    val spatialEnabled: Boolean = false,
    val spatialWidth: Float = 0.3f,
    val spatialCrossfeed: Float = 0.2f,
    /** Mezcla de reverb del 3D (0..1, aprox. 0–40 % wet). */
    val spatialReverb: Float = 0f,
    val agcEnabled: Boolean = false,
    val agcTargetDb: Float = -18f,
    val agcMaxGainDb: Float = 12f,
    /** Silencia cada sesión de audio original (otras apps) para evitar eco; el procesado sale por USAGE_MEDIA. */
    val muteOriginal: Boolean = true,
    /** Ganancia de salida de la captura (0..1). Atenúa el audio procesado sin tocar el stream. */
    val outputGain: Float = 1f,
    /** Ajuste independiente de volumen izquierdo/derecho. */
    val channelBalanceEnabled: Boolean = false,
    /** Ganancia independiente del canal izquierdo en dB (−12..+12). */
    val leftGainDb: Float = 0f,
    /** Ganancia independiente del canal derecho en dB (−12..+12). */
    val rightGainDb: Float = 0f,
) {
    companion object {
        val GRAPHIC_FREQS = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
        const val GRAPHIC_BAND_COUNT = 10

        val DEFAULT_PARAM_BANDS = listOf(
            ParamBand(0, enabled = true, type = FilterType.PEAKING, freqHz = 80f, gainDb = 0f, q = 0.9f),
            ParamBand(1, enabled = true, type = FilterType.PEAKING, freqHz = 250f, gainDb = 0f, q = 1.0f),
            ParamBand(2, enabled = true, type = FilterType.PEAKING, freqHz = 1000f, gainDb = 0f, q = 1.0f),
            ParamBand(3, enabled = true, type = FilterType.PEAKING, freqHz = 4000f, gainDb = 0f, q = 1.0f),
            ParamBand(4, enabled = true, type = FilterType.PEAKING, freqHz = 10000f, gainDb = 0f, q = 1.0f),
            ParamBand(5, enabled = false, type = FilterType.LOW_SHELF, freqHz = 60f, gainDb = 0f, q = 0.7f),
            ParamBand(6, enabled = false, type = FilterType.HIGH_SHELF, freqHz = 12000f, gainDb = 0f, q = 0.7f),
            ParamBand(7, enabled = false, type = FilterType.PEAKING, freqHz = 3000f, gainDb = 0f, q = 2.0f),
        )
    }
}

/** Preset de ecualizador (por ahora solo guarda los parámetros del EQ gráfico). */
data class EqPreset(
    val name: String,
    val preampDb: Float,
    val gains: List<Float>,
    val builtIn: Boolean = false,
)
