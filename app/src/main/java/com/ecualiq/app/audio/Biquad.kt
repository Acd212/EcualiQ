package com.ecualiq.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Filtro biquad en forma directa II transpuesta (RBJ Audio EQ Cookbook).
 * Coeficientes normalizados por a0.
 */
class Biquad {
    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var z1 = 0f
    private var z2 = 0f

    fun reset() {
        z1 = 0f
        z2 = 0f
    }

    fun setBypass() {
        b0 = 1f
        b1 = 0f
        b2 = 0f
        a1 = 0f
        a2 = 0f
        // Se limpia también el estado interno para no arrastrar muestras previas.
        reset()
    }

    private fun set(b0: Float, b1: Float, b2: Float, a0: Float, a1: Float, a2: Float) {
        if (a0 == 0f || a0.isNaN()) {
            setBypass()
            return
        }
        this.b0 = b0 / a0
        this.b1 = b1 / a0
        this.b2 = b2 / a0
        this.a1 = a1 / a0
        this.a2 = a2 / a0
    }

    fun setPeaking(sampleRate: Float, freqHz: Float, gainDb: Float, q: Float) {
        if (abs(gainDb) < 0.01f) {
            setBypass()
            return
        }
        val f = freqHz.coerceIn(10f, sampleRate * 0.45f)
        val qq = q.coerceIn(0.1f, 20f)
        val a = 10f.pow(gainDb / 40f)
        val w0 = 2f * PI.toFloat() * f / sampleRate
        val cosW = cos(w0)
        val alpha = sin(w0) / (2f * qq)
        set(
            b0 = 1f + alpha * a,
            b1 = -2f * cosW,
            b2 = 1f - alpha * a,
            a0 = 1f + alpha / a,
            a1 = -2f * cosW,
            a2 = 1f - alpha / a,
        )
    }

    /**
     * Estante de graves (RBJ Audio EQ Cookbook).
     * [q] controla la pendiente del estante con la misma convención que la campana:
     * a mayor Q, transición más pronunciada.
     */
    fun setLowShelf(sampleRate: Float, freqHz: Float, gainDb: Float, q: Float = 0.70710678f) {
        if (abs(gainDb) < 0.01f) {
            setBypass()
            return
        }
        val f = freqHz.coerceIn(10f, sampleRate * 0.45f)
        val a = 10f.pow(gainDb / 40f)
        val w0 = 2f * PI.toFloat() * f / sampleRate
        val cosW = cos(w0)
        val sinW = sin(w0)
        val qq = q.coerceIn(0.1f, 20f)
        val alpha = sinW / (2f * qq)
        val twoSqrtAAlpha = 2f * sqrt(a) * alpha
        set(
            b0 = a * ((a + 1f) - (a - 1f) * cosW + twoSqrtAAlpha),
            b1 = 2f * a * ((a - 1f) - (a + 1f) * cosW),
            b2 = a * ((a + 1f) - (a - 1f) * cosW - twoSqrtAAlpha),
            a0 = (a + 1f) + (a - 1f) * cosW + twoSqrtAAlpha,
            a1 = -2f * ((a - 1f) + (a + 1f) * cosW),
            a2 = (a + 1f) + (a - 1f) * cosW - twoSqrtAAlpha,
        )
    }

    /**
     * Estante de agudos (RBJ Audio EQ Cookbook).
     * [q] controla la pendiente del estante con la misma convención que la campana:
     * a mayor Q, transición más pronunciada.
     */
    fun setHighShelf(sampleRate: Float, freqHz: Float, gainDb: Float, q: Float = 0.70710678f) {
        if (abs(gainDb) < 0.01f) {
            setBypass()
            return
        }
        val f = freqHz.coerceIn(10f, sampleRate * 0.45f)
        val a = 10f.pow(gainDb / 40f)
        val w0 = 2f * PI.toFloat() * f / sampleRate
        val cosW = cos(w0)
        val sinW = sin(w0)
        val qq = q.coerceIn(0.1f, 20f)
        val alpha = sinW / (2f * qq)
        val twoSqrtAAlpha = 2f * sqrt(a) * alpha
        set(
            b0 = a * ((a + 1f) + (a - 1f) * cosW + twoSqrtAAlpha),
            b1 = -2f * a * ((a - 1f) + (a + 1f) * cosW),
            b2 = a * ((a + 1f) + (a - 1f) * cosW - twoSqrtAAlpha),
            a0 = (a + 1f) - (a - 1f) * cosW + twoSqrtAAlpha,
            a1 = 2f * ((a - 1f) - (a + 1f) * cosW),
            a2 = (a + 1f) - (a - 1f) * cosW - twoSqrtAAlpha,
        )
    }

    /** Paso-bajo Butterworth de 2.º orden (Q = 1/√2), RBJ Audio EQ Cookbook. */
    fun setLowPassButterworth(sampleRate: Float, freqHz: Float) {
        val f = freqHz.coerceIn(10f, sampleRate * 0.45f)
        val w0 = 2f * PI.toFloat() * f / sampleRate
        val cosW = cos(w0)
        val alpha = sin(w0) / (2f * 0.70710678f)
        set(
            b0 = (1f - cosW) / 2f,
            b1 = 1f - cosW,
            b2 = (1f - cosW) / 2f,
            a0 = 1f + alpha,
            a1 = -2f * cosW,
            a2 = 1f - alpha,
        )
    }

    /** Paso-alto Butterworth de 2.º orden (Q = 1/√2), RBJ Audio EQ Cookbook. */
    fun setHighPassButterworth(sampleRate: Float, freqHz: Float) {
        val f = freqHz.coerceIn(10f, sampleRate * 0.45f)
        val w0 = 2f * PI.toFloat() * f / sampleRate
        val cosW = cos(w0)
        val alpha = sin(w0) / (2f * 0.70710678f)
        set(
            b0 = (1f + cosW) / 2f,
            b1 = -(1f + cosW),
            b2 = (1f + cosW) / 2f,
            a0 = 1f + alpha,
            a1 = -2f * cosW,
            a2 = 1f - alpha,
        )
    }

    fun process(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}
