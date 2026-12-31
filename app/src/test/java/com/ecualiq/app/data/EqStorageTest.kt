package com.ecualiq.app.data

import com.ecualiq.app.audio.AudioParams
import com.ecualiq.app.audio.AudioState
import com.ecualiq.app.audio.FilterType
import com.ecualiq.app.audio.ParamBand
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tests unitarios de [EqStorage] para la v1.5: normalización de bandas
 * paramétricas, presets paramétricos y copia de seguridad JSON con
 * [AudioParams.graphicEnabled].
 */
class EqStorageTest {

    @Before
    fun setUp() {
        AudioState.update { AudioParams() }
        EqStorage.clearParametricPresets()
        EqStorage.clearPresets()
    }

    @After
    fun tearDown() {
        AudioState.update { AudioParams() }
        EqStorage.clearParametricPresets()
        EqStorage.clearPresets()
    }

    // ---------- normalizeParamBands ----------

    @Test
    fun normalizeParamBands_alwaysReturnsEightNormalizedBands() {
        val bands = buildList {
            add(ParamBand(id = 99, enabled = true, type = FilterType.LOW_SHELF, freqHz = 1f, gainDb = 99f, q = 99f))
            add(ParamBand(id = -5, enabled = false, type = FilterType.HIGH_SHELF, freqHz = 999999f, gainDb = -99f, q = 0.01f))
            repeat(6) { i ->
                add(ParamBand(id = 100 + i, enabled = true, type = FilterType.PEAKING, freqHz = 500f, gainDb = 3f, q = 1f))
            }
            // Extras: índices 8 y 9, deben descartarse.
            add(ParamBand(id = 8, enabled = true, freqHz = 7000f, gainDb = 12f))
            add(ParamBand(id = 9, enabled = true, freqHz = 8000f, gainDb = 12f))
        }

        val normalized = normalizeParamBands(bands)

        assertEquals(8, normalized.size)
        normalized.forEachIndexed { index, band ->
            assertEquals("id[$index]", index, band.id)
            assertTrue("freq[$index] fuera de rango: ${band.freqHz}", band.freqHz in 20f..20000f)
            assertTrue("gain[$index] fuera de rango: ${band.gainDb}", band.gainDb in -12f..12f)
            assertTrue("q[$index] fuera de rango: ${band.q}", band.q in 0.3f..10f)
        }
        // Clamps concretos.
        assertEquals(20f, normalized[0].freqHz, 0f)
        assertEquals(12f, normalized[0].gainDb, 0f)
        assertEquals(10f, normalized[0].q, 0f)
        assertEquals(20000f, normalized[1].freqHz, 0f)
        assertEquals(-12f, normalized[1].gainDb, 0f)
        assertEquals(0.3f, normalized[1].q, 0f)
        // Extras descartadas: solo hay 8 y ninguna coincide con las de más allá del índice 7.
        assertTrue(normalized.none { it.freqHz == 7000f && it.gainDb == 12f && it.q == 1f && it.enabled })
        assertTrue(normalized.none { it.freqHz == 8000f })
    }

    @Test
    fun normalizeParamBands_missingBandsFallBackToDefaults() {
        val normalized = normalizeParamBands(emptyList())

        val defaults = AudioParams.DEFAULT_PARAM_BANDS
        assertEquals(defaults.size, normalized.size)
        normalized.forEachIndexed { index, band ->
            assertEquals(defaults[index].copy(id = index), band)
        }
    }

    // ---------- importBackupJson: clamping y defaults ----------

    @Test
    fun importBackupJson_clampsValuesAndDefaultsGraphicEnabled() {
        val bands = JSONArray()
        for (i in 0 until 12) {
            bands.put(
                JSONObject()
                    .put("id", i)
                    .put("enabled", true)
                    .put("type", "PEAKING")
                    .put("freqHz", if (i % 2 == 0) 1.0 else 999999.0)
                    .put("gainDb", 99.0)
                    .put("q", 99.0),
            )
        }
        val gains = JSONArray()
        repeat(10) { gains.put(999.0) }
        val backup = JSONObject()
            .put("format", "ecualiq-backup")
            .put("version", 1)
            .put(
                "audioParams",
                JSONObject()
                    .put("preampDb", 999.0)
                    .put("graphicGains", gains)
                    .put("paramBands", bands),
            )
        // Sin "graphicEnabled": debe caer al default true.

        val message = EqStorage.importBackupJson(backup.toString())

        assertTrue("Mensaje inesperado: $message", message.contains("Copia restaurada"))
        val params = AudioState.params.value
        assertTrue("graphicEnabled debería ser true por defecto", params.graphicEnabled)
        assertEquals(15f, params.preampDb, 0f)
        params.graphicGains.forEachIndexed { i, g ->
            assertTrue("graphicGains[$i]=$g fuera de rango", g in -12f..12f)
        }
        assertEquals(8, params.paramBands.size)
        params.paramBands.forEachIndexed { index, band ->
            assertEquals("id[$index]", index, band.id)
            assertTrue("freq[$index]=${band.freqHz}", band.freqHz in 20f..20000f)
            assertTrue("gain[$index]=${band.gainDb}", band.gainDb in -12f..12f)
            assertTrue("q[$index]=${band.q}", band.q in 0.3f..10f)
        }
    }

    // ---------- export/import con graphicEnabled y paramPresets ----------

    @Test
    fun exportBackupJson_includesGraphicEnabledAndParamPresets() {
        AudioState.update { it.copy(graphicEnabled = false) }
        val presetBands = List(8) { i ->
            ParamBand(id = i, enabled = i == 2, type = FilterType.PEAKING, freqHz = 1000f, gainDb = 6f, q = 1f)
        }
        EqStorage.saveParametricPreset("Mi param", presetBands)

        val json = EqStorage.exportBackupJson()

        assertTrue("El JSON debe contener \"graphicEnabled\":false", json.contains("\"graphicEnabled\":false"))
        assertTrue("El JSON debe contener \"paramPresets\"", json.contains("paramPresets"))
        assertTrue("El JSON debe contener el nombre del preset", json.contains("Mi param"))

        // Cambia el estado y reimporta: graphicEnabled y el preset deben volver.
        AudioState.update { it.copy(graphicEnabled = true, preampDb = 5f) }
        EqStorage.clearParametricPresets()
        EqStorage.importBackupJson(json)

        assertFalse("graphicEnabled debería haberse restaurado a false", AudioState.params.value.graphicEnabled)
        val presets = EqStorage.paramPresets.value
        assertEquals(1, presets.size)
        assertEquals("Mi param", presets[0].name)
        assertEquals(8, presets[0].bands.size)
        assertTrue(presets[0].bands[2].enabled)
        assertEquals(1000f, presets[0].bands[2].freqHz, 0f)
        assertEquals(6f, presets[0].bands[2].gainDb, 0f)
    }

    // ---------- applyParametricPreset ----------

    @Test
    fun applyParametricPreset_onlyChangesParamBands() {
        AudioState.update {
            it.copy(
                preampDb = 3f,
                graphicEnabled = false,
                masterEnabled = false,
                graphicGains = List(AudioParams.GRAPHIC_BAND_COUNT) { i -> if (i == 4) -5f else 0f },
                compressorEnabled = true,
                limiterEnabled = false,
            )
        }
        val before = AudioState.params.value

        val bands = List(8) { i ->
            ParamBand(id = i, enabled = true, type = FilterType.PEAKING, freqHz = 100f * (i + 1), gainDb = 6f, q = 1.5f)
        }
        val preset = EqStorage.ParametricPreset(id = 1L, name = "Test", bands = bands)
        EqStorage.applyParametricPreset(preset)

        val after = AudioState.params.value
        // Lo que NO debe cambiar.
        assertEquals(before.preampDb, after.preampDb)
        assertEquals(before.graphicEnabled, after.graphicEnabled)
        assertEquals(before.masterEnabled, after.masterEnabled)
        assertEquals(before.graphicGains, after.graphicGains)
        assertEquals(before.compressorEnabled, after.compressorEnabled)
        assertEquals(before.limiterEnabled, after.limiterEnabled)
        assertEquals(before.bypass, after.bypass)
        // Lo que SÍ debe cambiar: las bandas, normalizadas a 8 con ids 0..7.
        assertEquals(8, after.paramBands.size)
        after.paramBands.forEachIndexed { index, band ->
            assertEquals(index, band.id)
            assertEquals(100f * (index + 1), band.freqHz, 0f)
            assertTrue(band.enabled)
        }
    }

    // ---------- Compatibilidad con backups antiguos ----------

    @Test
    fun importOldBackupWithoutParamPresets_keepsCurrentParamPresets() {
        val presetBands = List(8) { i ->
            ParamBand(id = i, enabled = true, type = FilterType.PEAKING, freqHz = 500f, gainDb = 4f, q = 1f)
        }
        EqStorage.saveParametricPreset("Viejo", presetBands)

        val oldBackup = JSONObject()
            .put("format", "ecualiq-backup")
            .put("version", 1)
            .put("audioParams", JSONObject().put("preampDb", 2.0))
        // Sin "paramPresets".

        EqStorage.importBackupJson(oldBackup.toString())

        val presets = EqStorage.paramPresets.value
        assertEquals(1, presets.size)
        assertEquals("Viejo", presets[0].name)
    }

    // ---------- Alta/baja de presets paramétricos ----------

    @Test
    fun deleteParametricPreset_removesIt() {
        val bands = List(8) { i -> ParamBand(id = i, freqHz = 100f * (i + 1), gainDb = 2f) }
        EqStorage.saveParametricPreset("Temporal", bands)
        val saved = EqStorage.paramPresets.value
        assertEquals(1, saved.size)

        EqStorage.deleteParametricPreset(saved[0].id)

        assertTrue(EqStorage.paramPresets.value.isEmpty())
    }

    @Test
    fun saveParametricPreset_autoName() {
        val bands = List(8) { i -> ParamBand(id = i, freqHz = 100f * (i + 1), gainDb = 1f) }

        EqStorage.saveParametricPreset("", bands)

        val presets = EqStorage.paramPresets.value
        assertEquals(1, presets.size)
        assertEquals("Preset 1", presets[0].name)
    }
}
