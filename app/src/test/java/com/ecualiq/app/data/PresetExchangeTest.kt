package com.ecualiq.app.data

import com.ecualiq.app.audio.AudioParams
import com.ecualiq.app.audio.AudioState
import com.ecualiq.app.audio.FilterType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * Tests unitarios de [PresetExchange]: exportación/importación en formato
 * ParametricEQ/AutoEQ (gráfico) y Peace/EqualizerAPO (paramétrico).
 */
class PresetExchangeTest {

    @Before
    fun setUp() {
        AudioState.update { AudioParams() }
    }

    @After
    fun tearDown() {
        AudioState.update { AudioParams() }
    }

    // ---------- Exportación ----------

    @Test
    fun exportParametricEqText_twoLinesWithPreampAndGraphicEq() {
        val text = PresetExchange.exportParametricEqText(
            AudioParams(
                preampDb = -3f,
                graphicGains = listOf(1f, -2f, 3f, -4f, 5f, -6f, 7f, -8f, 9f, -10f),
            ),
        )

        val lines = text.lines()
        assertEquals("Debe tener exactamente 2 líneas pero fue: [$text]", 2, lines.size)
        assertTrue("Debe empezar por 'Preamp: -3.0 dB' pero fue: $text", text.startsWith("Preamp: -3.0 dB"))
        assertEquals(
            "La línea GraphicEQ no coincide",
            "GraphicEQ: 31 1.0; 62 -2.0; 125 3.0; 250 -4.0; 500 5.0; 1000 -6.0; 2000 7.0; 4000 -8.0; 8000 9.0; 16000 -10.0",
            lines[1],
        )
    }

    // ---------- Importación gráfica (ParametricEQ / AutoEQ) ----------

    @Test
    fun importGraphicEq_appliesPreampAndInterpolatesTenBands() {
        val message = PresetExchange.importParametricEqText(
            "Preamp: -4.5 dB\nGraphicEQ: 31 -3.0; 1000 6.0; 16000 -3.0",
        )
        assertTrue("Mensaje inesperado: $message", message.contains("Preset importado"))

        val params = AudioState.params.value

        // Preamp aplicado.
        assertEquals("Preamp no aplicado", -4.5f, params.preampDb, 0.01f)

        // 10 ganancias, una por banda de GRAPHIC_FREQS.
        assertEquals("Debe haber 10 ganancias gráficas", 10, params.graphicGains.size)

        // Extremos exactos.
        assertEquals("31 Hz", -3.0f, params.graphicGains[0], 0.01f)
        assertEquals("1000 Hz", 6.0f, params.graphicGains[5], 0.01f)
        assertEquals("16000 Hz", -3.0f, params.graphicGains[9], 0.01f)

        // 250 Hz: interpolada logarítmicamente entre -3.0 (31 Hz) y 6.0 (1000 Hz).
        val gain250 = params.graphicGains[3]
        assertTrue(
            "250 Hz debe estar interpolada entre -3.0 y 6.0 pero fue $gain250",
            gain250 > -3.0f && gain250 < 6.0f,
        )
    }

    // ---------- Importación paramétrica (Peace / EqualizerAPO) ----------

    @Test
    fun importPeaceFilters_appliesThreeBandsAndKeepsEight() {
        val message = PresetExchange.importParametricEqText(
            "Filter 1: ON PK Fc 100 Hz Gain 3.0 dB Q 1.0\n" +
                "Filter 2: ON LSC Fc 80 Hz Gain 4.0 dB Q 0.7\n" +
                "Filter 3: OFF HSC Fc 8000 Hz Gain -2.0 dB Q 0.7\n" +
                "Filter 4: ON LP Fc 200 Hz Gain 0 dB Q 0.7",
        )
        assertTrue("Mensaje inesperado: $message", message.contains("3"))

        val bands = AudioState.params.value.paramBands
        assertEquals("Deben conservarse 8 bandas en total", 8, bands.size)

        val b0 = bands[0]
        assertEquals(0, b0.id)
        assertEquals(FilterType.PEAKING, b0.type)
        assertEquals(100f, b0.freqHz, 0.01f)
        assertEquals(3.0f, b0.gainDb, 0.01f)
        assertEquals(1.0f, b0.q, 0.01f)
        assertTrue("Banda 0 debe estar habilitada", b0.enabled)

        val b1 = bands[1]
        assertEquals(1, b1.id)
        assertEquals(FilterType.LOW_SHELF, b1.type)
        assertEquals(80f, b1.freqHz, 0.01f)
        assertEquals(4.0f, b1.gainDb, 0.01f)
        assertEquals(0.7f, b1.q, 0.01f)
        assertTrue("Banda 1 debe estar habilitada", b1.enabled)

        val b2 = bands[2]
        assertEquals(2, b2.id)
        assertEquals(FilterType.HIGH_SHELF, b2.type)
        assertEquals(8000f, b2.freqHz, 0.01f)
        assertEquals(-2.0f, b2.gainDb, 0.01f)
        assertEquals(0.7f, b2.q, 0.01f)
        assertTrue("Banda 2 (Filter 3: OFF) debe estar deshabilitada", !b2.enabled)
    }

    // ---------- Errores ----------

    @Test
    fun importUnrecognizedText_throwsIllegalArgumentException() {
        try {
            PresetExchange.importParametricEqText("texto sin formato")
            fail("Se esperaba IllegalArgumentException con texto no reconocido")
        } catch (expected: IllegalArgumentException) {
            // Comportamiento esperado.
        }
    }

    // ---------- Tolerancia de formato: coma decimal y Gain tras Q ----------

    @Test
    fun importPeace_acceptsCommaDecimalsAndGainAfterQ() {
        PresetExchange.importParametricEqText(
            "Filter 1: ON PK Fc 250 Hz Q 1,5 Gain -6,5 dB",
        )

        val band = AudioState.params.value.paramBands[0]
        assertEquals(FilterType.PEAKING, band.type)
        assertEquals(250f, band.freqHz, 0.01f)
        assertEquals(1.5f, band.q, 0.01f)
        assertEquals(-6.5f, band.gainDb, 0.01f)
        assertTrue(band.enabled)
    }
}
