package com.ecualiq.app.data

import com.ecualiq.app.audio.AudioParams
import com.ecualiq.app.audio.AudioState
import com.ecualiq.app.audio.FilterType
import com.ecualiq.app.audio.ParamBand
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10

/**
 * Exportación e importación de curvas en formatos de texto de ecualizadores
 * externos:
 *
 * - **ParametricEQ / AutoEQ (gráfico)**: líneas `Preamp: x dB` y
 *   `GraphicEQ: f1 g1; f2 g2; ...`. Se exporta en este formato y al importar
 *   se interpola logarítmicamente la curva en las 10 bandas del EQ gráfico.
 * - **Peace / EqualizerAPO (paramétrico)**: líneas
 *   `Filter N: ON PK Fc 100 Hz Gain 3.0 dB Q 1.0` (se aceptan `PK`/`PEQ`,
 *   `LS`/`LSC`, `HS`/`HSC`, y el `Gain` puede ir antes o después de `Q`).
 *
 * La exportación usa siempre `Locale.US` (punto decimal) para que el archivo
 * se pueda leer en cualquier sistema.
 */
object PresetExchange {

    /** Número máximo de bandas paramétricas que admite el motor. */
    private const val MAX_PARAM_BANDS = 8

    // ---------- Exportación ----------

    /**
     * Genera un texto en formato ParametricEQ/AutoEQ con el preamp y las 10
     * bandas del EQ gráfico, p. ej.:
     * ```
     * Preamp: -3.0 dB
     * GraphicEQ: 31 -3.0; 62 -2.0; ...; 16000 1.0
     * ```
     */
    fun exportParametricEqText(params: AudioParams = AudioState.params.value): String {
        val preamp = formatDecimal(params.preampDb)
        val bands = AudioParams.GRAPHIC_FREQS.mapIndexed { index, freq ->
            val gain = params.graphicGains.getOrElse(index) { 0f }
            "${freq.toInt()} ${formatDecimal(gain)}"
        }.joinToString("; ")
        return "Preamp: $preamp dB\nGraphicEQ: $bands"
    }

    // ---------- Importación ----------

    /**
     * Importa un preset en texto (ParametricEQ/AutoEQ gráfico o Peace/EqualizerAPO
     * paramétrico) y lo aplica a [AudioState]. Si el texto contiene ambos tipos de
     * líneas se aplican los dos.
     *
     * @throws IllegalArgumentException si no se reconoce ningún parámetro.
     * @return mensaje de éxito para mostrar al usuario.
     */
    fun importParametricEqText(text: String): String {
        var preampDb: Float? = null
        val graphicPoints = ArrayList<Pair<Float, Float>>()
        val parametricBands = ArrayList<ParamBand>()

        val preampRegex = Regex("""^\s*preamp\s*:\s*([+-]?\d+(?:\.\d+)?)\s*db""", RegexOption.IGNORE_CASE)
        val graphicEqRegex = Regex("""^\s*graphiceq\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)
        val filterRegex = Regex(
            """^\s*filter\s*\d*\s*:\s*(on|off)\s+(\w+)(.*)$""",
            RegexOption.IGNORE_CASE,
        )
        val numberToken = """([+-]?\d+(?:[.,]\d+)?)"""
        val fcRegex = Regex("""\bfc\s+$numberToken\s*hz\b""", RegexOption.IGNORE_CASE)
        val gainRegex = Regex("""\bgain\s+$numberToken\s*db\b""", RegexOption.IGNORE_CASE)
        val qRegex = Regex("""\bq\s+$numberToken\b""", RegexOption.IGNORE_CASE)
        val pointRegex = Regex("""$numberToken\s+$numberToken""")

        for (rawLine in text.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue

            preampRegex.find(line)?.let { match ->
                parseFloat(match.groupValues[1])?.let { value ->
                    preampDb = value.coerceIn(-15f, 15f)
                }
                return@let
            }

            graphicEqRegex.find(line)?.let { match ->
                pointRegex.findAll(match.groupValues[1]).forEach { point ->
                    val freq = parseFloat(point.groupValues[1]) ?: return@forEach
                    val gain = parseFloat(point.groupValues[2]) ?: return@forEach
                    if (freq > 0f) graphicPoints += freq to gain
                }
            }

            filterRegex.find(line)?.let { match ->
                val enabled = match.groupValues[1].equals("on", ignoreCase = true)
                val typeToken = match.groupValues[2].uppercase(Locale.US)
                val rest = match.groupValues[3]

                val filterType = when (typeToken) {
                    "PK", "PEQ" -> FilterType.PEAKING
                    "LS", "LSC" -> FilterType.LOW_SHELF
                    "HS", "HSC" -> FilterType.HIGH_SHELF
                    // LP/HP y otros tipos no soportados se ignoran.
                    else -> null
                }
                if (filterType == null) return@let
                if (parametricBands.size >= MAX_PARAM_BANDS) return@let

                val freq = fcRegex.find(rest)?.let { parseFloat(it.groupValues[1]) }
                    ?: return@let
                val gain = gainRegex.find(rest)?.let { parseFloat(it.groupValues[1]) } ?: 0f
                val q = qRegex.find(rest)?.let { parseFloat(it.groupValues[1]) } ?: 1f

                parametricBands += ParamBand(
                    id = parametricBands.size,
                    enabled = enabled,
                    type = filterType,
                    freqHz = freq.coerceIn(20f, 20000f),
                    gainDb = gain.coerceIn(-12f, 12f),
                    q = q.coerceIn(0.3f, 10f),
                )
            }
        }

        val hasGraphic = graphicPoints.isNotEmpty()
        val hasParametric = parametricBands.isNotEmpty()
        if (!hasGraphic && !hasParametric) {
            throw IllegalArgumentException("No se reconoció un formato ParametricEQ, AutoEQ o Peace")
        }

        val graphicGains = if (hasGraphic) {
            interpolateGraphicGains(graphicPoints)
        } else {
            null
        }

        val paramBands = if (hasParametric) {
            parametricBands + AudioParams.DEFAULT_PARAM_BANDS
                .drop(parametricBands.size)
                .mapIndexed { offset, band ->
                    band.copy(id = parametricBands.size + offset)
                }
        } else {
            null
        }

        AudioState.update { current ->
            current.copy(
                preampDb = preampDb ?: current.preampDb,
                graphicGains = graphicGains ?: current.graphicGains,
                paramBands = paramBands ?: current.paramBands,
            )
        }

        return when {
            hasGraphic && hasParametric ->
                "Preset importado (${graphicGains?.size ?: 0} bandas gráficas, ${parametricBands.size} paramétricas)"
            hasGraphic -> "Preset importado (${graphicGains?.size ?: 0} bandas)"
            else -> "Preset importado (${parametricBands.size} bandas)"
        }
    }

    // ---------- Utilidades internas ----------

    /**
     * Interpola linealmente en escala logarítmica de frecuencia (log10) la curva
     * definida por [points] en las 10 frecuencias de [AudioParams.GRAPHIC_FREQS],
     * clampeando las ganancias a −12..+12 dB (rango del fader/almacenamiento).
     * Fuera del rango de puntos se usa
     * el valor del extremo más cercano.
     */
    private fun interpolateGraphicGains(points: List<Pair<Float, Float>>): List<Float> {
        val sorted = points.sortedBy { it.first }
        val freqs = sorted.map { log10(it.first.toDouble()) }
        val gains = sorted.map { it.second.toDouble() }

        return AudioParams.GRAPHIC_FREQS.map { target ->
            val targetLog = log10(target.toDouble())
            val interpolated = when {
                targetLog <= freqs.first() -> gains.first()
                targetLog >= freqs.last() -> gains.last()
                else -> {
                    var segment = 0
                    while (segment < freqs.size - 2 && freqs[segment + 1] < targetLog) segment++
                    val f0 = freqs[segment]
                    val f1 = freqs[segment + 1]
                    val g0 = gains[segment]
                    val g1 = gains[segment + 1]
                    val t = if (abs(f1 - f0) < 1e-9) 0.0 else (targetLog - f0) / (f1 - f0)
                    g0 + (g1 - g0) * t
                }
            }
            interpolated.toFloat().coerceIn(-12f, 12f)
        }
    }

    /** Convierte un token decimal (con `.` o `,`) a [Float], o `null` si no es válido. */
    private fun parseFloat(token: String): Float? =
        token.trim().replace(',', '.').toFloatOrNull()

    private fun formatDecimal(value: Float): String =
        String.format(Locale.US, "%.1f", value)
}
