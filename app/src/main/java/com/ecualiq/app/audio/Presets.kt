package com.ecualiq.app.audio

/**
 * Presets integrados del ecualizador gráfico de 10 bandas
 * (31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k).
 *
 * Las ganancias están en dB dentro del rango -6..+6. En los presets que
 * suben mucho se aplica un preamplificador de -2 dB para dejar margen
 * al limitador y evitar saturación.
 */
object Presets {

    val builtIn: List<EqPreset> = listOf(
        EqPreset(
            name = "Flat",
            preampDb = 0f,
            gains = listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            builtIn = true,
        ),
        EqPreset(
            name = "Rock",
            preampDb = -2f,
            gains = listOf(5f, 4f, 3f, 0f, -1f, -2f, 2f, 4f, 5f, 5f),
            builtIn = true,
        ),
        EqPreset(
            name = "Pop",
            preampDb = 0f,
            gains = listOf(-1f, 1f, 3f, 4f, 2f, 0f, -1f, 0f, 1f, 2f),
            builtIn = true,
        ),
        EqPreset(
            name = "Jazz",
            preampDb = 0f,
            gains = listOf(4f, 3f, 1f, 0f, 1f, 2f, 3f, 2f, 1f, 1f),
            builtIn = true,
        ),
        EqPreset(
            name = "Clásica",
            preampDb = 0f,
            gains = listOf(3f, 2f, 1f, 0f, 0f, 1f, 2f, 3f, 2f, 1f),
            builtIn = true,
        ),
        EqPreset(
            name = "Vocal",
            preampDb = 0f,
            gains = listOf(-3f, -2f, -1f, 1f, 3f, 4f, 4f, 2f, 0f, -2f),
            builtIn = true,
        ),
        EqPreset(
            name = "Grave",
            preampDb = -2f,
            gains = listOf(6f, 5f, 4f, 2f, 0f, -1f, -2f, -2f, -3f, -2f),
            builtIn = true,
        ),
        EqPreset(
            name = "Agudos",
            preampDb = -2f,
            gains = listOf(-2f, -3f, -1f, 0f, 1f, 2f, 3f, 4f, 5f, 6f),
            builtIn = true,
        ),
        EqPreset(
            name = "Electrónica",
            preampDb = 0f,
            gains = listOf(4f, 3f, 1f, 0f, -1f, 1f, 3f, 4f, 5f, 5f),
            builtIn = true,
        ),
    )
}
