package com.ecualiq.app.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Estado global compartido entre la UI y el servicio de captura. */
object AudioState {
    private val _params = MutableStateFlow(AudioParams())
    val params: StateFlow<AudioParams> = _params.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _captureError = MutableStateFlow<String?>(null)
    val captureError: StateFlow<String?> = _captureError.asStateFlow()

    fun update(transform: (AudioParams) -> AudioParams) {
        _params.update(transform)
    }

    fun setRunning(running: Boolean) {
        _running.value = running
    }

    fun setError(message: String?) {
        _captureError.value = message
    }
}
