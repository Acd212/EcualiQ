package com.ecualiq.app.audio

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * Tests unitarios de [DspChain] centrados en el encaminamiento de la cadena:
 * interruptor maestro, preamp independiente del EQ gráfico y del paramétrico,
 * sensibilidad al Q de los shelves y descarte de bandas extra.
 */
class DspChainTest {

    @Before
    fun setUp() {
        AudioState.update { AudioParams() }
    }

    @After
    fun tearDown() {
        AudioState.update { AudioParams() }
    }

    // ---------- Helpers ----------

    /**
     * AudioParams con todos los efectos dinámicos apagados (compresor, limitador,
     * 3D, AGC, balance) y el paramétrico inactivo por defecto.
     */
    private fun params(
        masterEnabled: Boolean = true,
        preampDb: Float = 0f,
        graphicEnabled: Boolean = true,
        graphicGains: List<Float> = List(AudioParams.GRAPHIC_BAND_COUNT) { 0f },
        paramBands: List<ParamBand> = AudioParams.DEFAULT_PARAM_BANDS.map { it.copy(enabled = false, gainDb = 0f) },
    ): AudioParams = AudioParams(
        masterEnabled = masterEnabled,
        preampDb = preampDb,
        graphicEnabled = graphicEnabled,
        graphicGains = graphicGains,
        paramBands = paramBands,
        compressorEnabled = false,
        limiterEnabled = false,
        spatialEnabled = false,
        agcEnabled = false,
        channelBalanceEnabled = false,
    )

    /** Procesa una copia de [input] con una cadena nueva configurada con [params]. */
    private fun process(params: AudioParams, input: FloatArray): FloatArray {
        val buffer = input.copyOf()
        val chain = DspChain()
        chain.update(params)
        chain.process(buffer, input.size / 2)
        return buffer
    }

    /** Señal estéreo entrelazada: suma de senos (frecuencia to amplitud). */
    private fun sine(
        vararg freqsAmplitudes: Pair<Float, Float>,
        seconds: Float = 0.05f,
        sampleRate: Int = 48000,
    ): FloatArray {
        val frames = (seconds * sampleRate).toInt()
        val out = FloatArray(frames * 2)
        for (i in 0 until frames) {
            var v = 0f
            for ((freq, amp) in freqsAmplitudes) {
                v += amp * sin(2.0 * PI * freq * i / sampleRate).toFloat()
            }
            out[i * 2] = v
            out[i * 2 + 1] = v
        }
        return out
    }

    private fun assertArrayEquals(expected: FloatArray, actual: FloatArray, delta: Float) {
        assertEquals("Longitudes distintas", expected.size, actual.size)
        for (i in expected.indices) {
            assertTrue(
                "Diferencia en [$i]: esperado=${expected[i]} real=${actual[i]}",
                abs(expected[i] - actual[i]) <= delta,
            )
        }
    }

    private fun maxDiff(a: FloatArray, b: FloatArray): Float {
        assertEquals("Longitudes distintas", a.size, b.size)
        var m = 0f
        for (i in a.indices) m = max(m, abs(a[i] - b[i]))
        return m
    }

    private fun allGraphic(gain: Float) = List(AudioParams.GRAPHIC_BAND_COUNT) { gain }

    /** Params con solo la banda shelf indicada activa (+6 dB) con el Q dado. */
    private fun shelfParams(q: Float, type: FilterType): AudioParams {
        val bands = AudioParams.DEFAULT_PARAM_BANDS.mapIndexed { i, band ->
            when (i) {
                5 -> band.copy(
                    enabled = type == FilterType.LOW_SHELF,
                    type = FilterType.LOW_SHELF,
                    freqHz = 200f,
                    gainDb = 6f,
                    q = q,
                )
                6 -> band.copy(
                    enabled = type == FilterType.HIGH_SHELF,
                    type = FilterType.HIGH_SHELF,
                    freqHz = 4000f,
                    gainDb = 6f,
                    q = q,
                )
                else -> band.copy(enabled = false, gainDb = 0f)
            }
        }
        return params(graphicEnabled = false, paramBands = bands)
    }

    // ---------- Tests ----------

    @Test
    fun masterDisabled_returnsInputUnchanged() {
        val activeBands = AudioParams.DEFAULT_PARAM_BANDS.mapIndexed { i, band ->
            band.copy(enabled = i < 4, gainDb = if (i < 4) 6f else 0f)
        }
        val input = sine(100f to 0.1f, 1000f to 0.1f)
        val p = params(
            masterEnabled = false,
            preampDb = 6f,
            graphicGains = allGraphic(12f),
            paramBands = activeBands,
        )

        val out = process(p, input)

        assertArrayEquals(input, out, 0f)
    }

    @Test
    fun preampStillAppliedWhenGraphicDisabled() {
        val input = sine(1000f to 0.1f)
        val p = params(preampDb = 6f, graphicEnabled = false, graphicGains = allGraphic(12f))

        val out = process(p, input)

        val factor = DspChain.dbToLin(6f) // 10^(6/20)
        for (i in input.indices) {
            assertTrue(
                "[$i] esperado=${input[i] * factor} real=${out[i]}",
                abs(out[i] - input[i] * factor) < 1e-3f,
            )
        }
    }

    @Test
    fun graphicDisabled_ignoresGraphicGains() {
        val input = sine(100f to 0.05f, 1000f to 0.05f)

        val off = process(params(graphicEnabled = false, graphicGains = allGraphic(12f)), input)
        val zeroGain = process(params(graphicEnabled = true, graphicGains = allGraphic(0f)), input)

        assertArrayEquals(zeroGain, off, 1e-6f)
    }

    @Test
    fun parametricStillAppliedWhenGraphicDisabled() {
        val input = sine(1000f to 0.1f)
        val withBand = AudioParams.DEFAULT_PARAM_BANDS.mapIndexed { i, band ->
            if (i == 2) {
                band.copy(enabled = true, type = FilterType.PEAKING, freqHz = 1000f, gainDb = 12f, q = 1f)
            } else {
                band.copy(enabled = false, gainDb = 0f)
            }
        }

        val on = process(params(graphicEnabled = false, paramBands = withBand), input)
        val off = process(params(graphicEnabled = false), input)

        val diff = maxDiff(on, off)
        assertTrue("La banda paramétrica no afectó la salida (diff=$diff)", diff > 1e-3f)
    }

    @Test
    fun shelfQChangesOutput() {
        // LOW_SHELF: banda 5 a 200 Hz +6 dB, señal rica en graves/medios.
        val lowSig = sine(100f to 0.1f, 200f to 0.1f, 1000f to 0.05f)
        val lowSoft = process(shelfParams(0.5f, FilterType.LOW_SHELF), lowSig)
        val lowSharp = process(shelfParams(3f, FilterType.LOW_SHELF), lowSig)
        val lowDiff = maxDiff(lowSoft, lowSharp)
        assertTrue("LOW_SHELF insensible al Q (diff=$lowDiff)", lowDiff > 1e-3f)

        // HIGH_SHELF: banda 6 a 4000 Hz +6 dB, señal rica en agudos.
        val highSig = sine(2000f to 0.1f, 4000f to 0.1f, 8000f to 0.05f)
        val highSoft = process(shelfParams(0.5f, FilterType.HIGH_SHELF), highSig)
        val highSharp = process(shelfParams(3f, FilterType.HIGH_SHELF), highSig)
        val highDiff = maxDiff(highSoft, highSharp)
        assertTrue("HIGH_SHELF insensible al Q (diff=$highDiff)", highDiff > 1e-3f)
    }

    @Test
    fun bandsBeyondEightAreIgnored() {
        val tenBands = List(10) { i ->
            if (i < 8) {
                ParamBand(
                    id = i,
                    enabled = false,
                    type = FilterType.PEAKING,
                    freqHz = 100f * (i + 1),
                    gainDb = 0f,
                    q = 1f,
                )
            } else {
                ParamBand(
                    id = i,
                    enabled = true,
                    type = FilterType.PEAKING,
                    freqHz = 1000f,
                    gainDb = 12f,
                    q = 1f,
                )
            }
        }

        val input = sine(1000f to 0.1f)
        val out = process(params(paramBands = tenBands), input)

        assertArrayEquals(input, out, 0f)
    }
}
