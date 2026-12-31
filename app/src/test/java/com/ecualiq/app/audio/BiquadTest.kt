package com.ecualiq.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests unitarios de [Biquad] (estado interno, bypass y sensibilidad al Q). */
class BiquadTest {

    @Test
    fun setBypassClearsInternalState() {
        val f = Biquad()
        f.setPeaking(48000f, 1000f, 12f, 1f)

        // Impulso + silencio: carga z1/z2 con el estado del filtro.
        f.process(1f)
        repeat(16) { f.process(0f) }

        f.setBypass()

        // Si no se hubiera limpiado z1/z2, la primera salida no sería exactamente 0.
        assertEquals(0f, f.process(0f), 0f)
        assertEquals(0f, f.process(0f), 0f)
        assertEquals(1f, f.process(1f), 1e-6f) // bypass puro: identidad
    }

    @Test
    fun lowShelfQAffectsCoefficients() {
        fun impulseResponse(q: Float): FloatArray = FloatArray(64).also { out ->
            val f = Biquad()
            f.setLowShelf(48000f, 200f, 6f, q)
            out[0] = f.process(1f)
            for (i in 1 until out.size) out[i] = f.process(0f)
        }

        val soft = impulseResponse(0.5f)
        val sharp = impulseResponse(3f)

        var diff = 0f
        for (i in soft.indices) diff = maxOf(diff, Math.abs(soft[i] - sharp[i]))
        assertTrue("Respuesta al impulso idéntica pese a distinto Q (diff=$diff)", diff > 1e-4f)
    }
}
