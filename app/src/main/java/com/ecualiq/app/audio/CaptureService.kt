package com.ecualiq.app.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.audiofx.DynamicsProcessing
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ecualiq.app.MainActivity
import com.ecualiq.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max

/**
 * Servicio en primer plano que captura el audio de otras apps (AudioPlaybackCapture),
 * lo procesa con [DspChain] y lo vuelve a emitir por el stream multimedia normal.
 *
 * Para evitar el eco sin silenciar el stream completo, se silencia cada sesión de audio
 * original (las de otras apps) adjuntando un efecto DynamicsProcessing con ganancia de
 * entrada −200 dB a esa sesión. El audio procesado sale por USAGE_MEDIA, de modo que los
 * botones de volumen y el enrutado a auriculares funcionan como siempre.
 */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "com.ecualiq.app.action.START_CAPTURE"
        const val ACTION_STOP = "com.ecualiq.app.action.STOP_CAPTURE"
        const val ACTION_TOGGLE_PAUSE = "com.ecualiq.app.action.TOGGLE_PAUSE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val TAG = "EcualiQ"
        private const val CHANNEL_ID = "ecualiq_capture"
        private const val NOTIF_ID = 1001
        private const val SAMPLE_RATE = 48000
        private const val BLOCK_FRAMES = 480 // 10 ms
        private const val MUTE_POLL_MS = 1000L
        /** Sondeo más lento cuando no hay ninguna sesión silenciada (ahorro de batería). */
        private const val MUTE_IDLE_POLL_MS = 2500L
        private const val MUTE_RETRY_MS = 2000L
        /** Margen antes de liberar los efectos si la lista de sesiones llega vacía de forma transitoria. */
        private const val RELEASE_GRACE_MS = 2000L
        private const val DUMP_WARN_INTERVAL_MS = 5000L

        /**
         * Formato de AudioPlaybackConfiguration.toString() en Android 11+:
         * "... u/pid:10213/10804 state:started attr:AudioAttributes: usage=USAGE_MEDIA ...
         *  sessionId:31601 mutedState:none ..."
         */
        private val SESSION_REGEX = Regex(
            """u/pid:(\d+)/(\d+)\s+state:(\w+).*?\busage=(\w+).*?\bsessionId:(-?\d+)""",
        )
        private val MUTABLE_USAGES = setOf("USAGE_MEDIA", "USAGE_GAME", "USAGE_UNKNOWN")
    }

    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var worker: Thread? = null
    private val running = AtomicBoolean(false)
    private var captureStarted = false
    private var playbackCallbackRegistered = false

    private lateinit var audioManager: AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Silenciado por sesión de las apps originales.
    private var muteThread: HandlerThread? = null
    private var muteHandler: Handler? = null
    private val muteLock = Any()
    private val mutedEffects = HashMap<Int, DynamicsProcessing>()
    private val muteFailures = HashMap<Int, Long>()
    private var lastDumpWarningAt = 0L
    private var lastLoggedSessions: Set<Int> = emptySet()
    private var lastSessionsActiveAt = 0L
    @Volatile
    private var hasDumpPermission = false

    /**
     * Compuerta de salida: con "silenciar original" activo solo emitimos audio procesado
     * cuando TODAS las sesiones activas detectadas ya están silenciadas. Así nunca se
     * superponen el original y el procesado (sin duplicado al iniciar/reanudar).
     */
    @Volatile
    private var outputAllowed = false

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            super.onPlaybackConfigChanged(configs)
            // No cerramos la compuerta aquí: este callback puede dispararse en ráfaga
            // (varios eventos por segundo) y abrir/cerrar la salida produciría cortes.
            // refreshSessionMutes cierra la salida solo si detecta una sesión nueva
            // aún sin silenciar, la silencia y la vuelve a abrir.
            scheduleMuteRefresh()
        }
    }

    private val muteRefreshRunnable = Runnable { refreshSessionMutes() }

    private val mutePollRunnable = object : Runnable {
        override fun run() {
            if (!running.get()) return
            refreshSessionMutes()
            // Con sesiones silenciadas se sondea cada segundo; en reposo cada 2,5 s.
            // El callback de reproducción sigue forzando un refresco inmediato.
            val delay = synchronized(muteLock) {
                if (mutedEffects.isEmpty()) MUTE_IDLE_POLL_MS else MUTE_POLL_MS
            }
            muteHandler?.postDelayed(this, delay)
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.w(TAG, "MediaProjection detenida por el sistema/usuario")
            if (running.get() || mediaProjection != null) {
                stopEverything(userInitiated = false)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        hasDumpPermission = checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED
        createChannel()
        // Actualiza la notificación SOLO cuando cambia el estado de pausa (bypass) y
        // reacciona de inmediato a cambios de pausa/maestro/silenciado.
        scope.launch {
            var lastBypass: Boolean? = null
            var lastMuteKey: Triple<Boolean, Boolean, Boolean>? = null
            AudioState.params.collect { p ->
                if (running.get()) {
                    if (lastBypass != p.bypass) {
                        lastBypass = p.bypass
                        getSystemService(NotificationManager::class.java)
                            .notify(NOTIF_ID, buildNotification(p.bypass))
                    }
                    val key = Triple(p.bypass, p.masterEnabled, p.muteOriginal)
                    if (lastMuteKey != null && key != lastMuteKey) {
                        // Al pausar/apagar cerramos nuestra salida de inmediato; al reanudar
                        // sigue cerrada hasta que las sesiones vuelvan a estar silenciadas.
                        outputAllowed = false
                        scheduleMuteRefresh()
                    }
                    lastMuteKey = key
                } else {
                    lastBypass = null
                    lastMuteKey = null
                }
            }
        }

        HandlerThread("EcualiQ-Mute").apply { start() }.also {
            muteThread = it
            muteHandler = Handler(it.looper)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val startIntent = intent ?: return START_NOT_STICKY
                startAsForeground(AudioState.params.value.bypass)
                val resultCode = startIntent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = if (Build.VERSION.SDK_INT >= 33) {
                    startIntent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    startIntent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (data == null) {
                    Log.e(TAG, "ACTION_START sin datos de MediaProjection")
                    stopEverything(userInitiated = false)
                } else if (!captureStarted) {
                    startCapture(resultCode, data)
                }
            }

            ACTION_TOGGLE_PAUSE -> {
                val current = AudioState.params.value
                AudioState.update { it.copy(bypass = !current.bypass) }
            }

            ACTION_STOP -> stopEverything(userInitiated = true)

            else -> if (!running.get() && !captureStarted) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground(paused: Boolean) {
        val notification = buildNotification(paused)
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val projection = mpm.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("getMediaProjection devolvió null")
            mediaProjection = projection
            projection.registerCallback(projectionCallback, mainHandler)

            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                // Nunca capturar nuestra propia salida (evita realimentación).
                .excludeUid(Process.myUid())
                .build()

            val inFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minRecBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_FLOAT,
            )
            val recBytes = max(minRecBytes * 2, BLOCK_FRAMES * 2 * 4 * 4)

            val record = AudioRecord.Builder()
                .setAudioFormat(inFormat)
                .setBufferSizeInBytes(recBytes)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                val state = record.state
                record.release()
                throw IllegalStateException("AudioRecord no inicializado (estado=$state)")
            }
            audioRecord = record

            // Salida por el stream multimedia normal: volumen y auriculares estándar.
            val outAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val outFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()
            val minTrkBytes = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_FLOAT,
            )
            val trackBytes = max(minTrkBytes * 2, BLOCK_FRAMES * 2 * 4 * 4)

            val track = AudioTrack.Builder()
                .setAudioAttributes(outAttrs)
                .setAudioFormat(outFormat)
                .setBufferSizeInBytes(trackBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                val state = track.state
                track.release()
                throw IllegalStateException("AudioTrack no inicializado (estado=$state)")
            }
            audioTrack = track
            // Empieza en silencio; el bucle de captura aplica el volumen según el estado.
            track.setVolume(0f)

            captureStarted = true
            running.set(true)
            AudioState.setError(null)
            AudioState.setRunning(true)

            registerPlaybackCallback()
            startMuteLoop()

            record.startRecording()
            track.play()

            val chain = DspChain(SAMPLE_RATE)
            worker = Thread({ captureLoop(chain) }, "EcualiQ-Capture").apply { start() }
            Log.i(TAG, "Captura iniciada (salida=USAGE_MEDIA, stream multimedia)")
        } catch (t: Throwable) {
            Log.e(TAG, "Error al iniciar captura", t)
            AudioState.setError(t.message ?: t.javaClass.simpleName)
            stopEverything(userInitiated = false)
        }
    }

    private fun captureLoop(chain: DspChain) {
        val buffer = FloatArray(BLOCK_FRAMES * 2)
        val record = audioRecord
        val track = audioTrack
        var lastVolume = -1f
        var blocks = 0
        var peakAccum = 0f
        try {
            if (record == null || track == null) return
            while (running.get()) {
                val params = AudioState.params.value
                chain.update(params)

                // Si está en bypass o el ecualizador maestro está apagado, el original suena
                // directamente y nuestra salida se silencia para no duplicar audio. Con
                // "silenciar original" además esperamos a que el original esté silenciado.
                val processingActive = params.masterEnabled && !params.bypass
                val gateOpen = !params.muteOriginal || outputAllowed
                val targetVolume = if (processingActive && gateOpen) {
                    params.outputGain.coerceIn(0f, 1f)
                } else {
                    0f
                }
                if (targetVolume != lastVolume) {
                    lastVolume = targetVolume
                    track.setVolume(targetVolume)
                }

                val read = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (read <= 0) {
                    if (read < 0) {
                        Log.e(TAG, "AudioRecord.read error=$read")
                        break
                    }
                    continue
                }

                var peak = 0f
                for (i in 0 until read) {
                    val v = abs(buffer[i])
                    if (v > peak) peak = v
                }
                if (peak > peakAccum) peakAccum = peak
                blocks++
                if (blocks >= 200) {
                    val muted = synchronized(muteLock) { mutedEffects.size }
                    Log.d(
                        TAG,
                        "stats: peak=${"%.4f".format(peakAccum)} bypass=${params.bypass} " +
                            "master=${params.masterEnabled} muteOriginal=${params.muteOriginal} " +
                            "sesionesSilenciadas=$muted gate=$outputAllowed",
                    )
                    blocks = 0
                    peakAccum = 0f
                }

                val frames = read / 2
                chain.process(buffer, frames)
                var offset = 0
                while (offset < read && running.get()) {
                    val written = track.write(buffer, offset, read - offset, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) {
                        Log.e(TAG, "AudioTrack.write error=$written")
                        break
                    }
                    offset += written
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Error en bucle de captura", t)
            mainHandler.post { AudioState.setError(t.message ?: t.javaClass.simpleName) }
        } finally {
            if (running.get()) {
                mainHandler.post { stopEverything(userInitiated = false) }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Silenciado por sesión de las apps originales
    // ---------------------------------------------------------------------

    private fun registerPlaybackCallback() {
        if (playbackCallbackRegistered) return
        try {
            audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
            playbackCallbackRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "No se pudo registrar callback de reproducción: ${t.message}")
        }
    }

    private fun unregisterPlaybackCallback() {
        if (!playbackCallbackRegistered) return
        try {
            audioManager.unregisterAudioPlaybackCallback(playbackCallback)
        } catch (_: Throwable) {
        }
        playbackCallbackRegistered = false
    }

    private fun startMuteLoop() {
        val handler = muteHandler ?: return
        handler.removeCallbacks(mutePollRunnable)
        handler.removeCallbacks(muteRefreshRunnable)
        handler.post(mutePollRunnable)
    }

    private fun stopMuteLoop() {
        muteHandler?.removeCallbacks(mutePollRunnable)
        muteHandler?.removeCallbacks(muteRefreshRunnable)
        releaseAllMutes()
    }

    private fun scheduleMuteRefresh() {
        if (!running.get()) return
        val handler = muteHandler ?: return
        handler.removeCallbacks(muteRefreshRunnable)
        handler.post(muteRefreshRunnable)
    }

    /** Debe ejecutarse en el hilo de silenciado (o con muteLock tomado en stop). */
    private fun refreshSessionMutes() {
        if (!running.get()) {
            outputAllowed = false
            releaseAllMutes()
            return
        }
        val p = AudioState.params.value
        val shouldMute = p.muteOriginal && p.masterEnabled && !p.bypass
        if (!shouldMute) {
            outputAllowed = false
            releaseAllMutes()
            return
        }

        // La API pública getActivePlaybackConfigurations() devuelve copias anonimizadas
        // (sin uid ni sessionId). Con el permiso de desarrollo DUMP leemos las sesiones
        // reales desde `dumpsys audio`, igual que hace RootlessJamesDSP con Shizuku.
        val dump = readDumpsys("audio")
        if (dump == null) {
            // Sin lectura de sesiones no podemos garantizar que el original esté mudo:
            // mantenemos la salida cerrada para no generar eco.
            outputAllowed = false
            return
        }
        val activeSessions = HashSet<Int>()
        // Reproductores AAudio (Brave/Chrome) exponen sessionId:-1 aquí; su sesión
        // real se busca después en AudioFlinger por pid/uid.
        val fallbackClients = HashSet<Pair<Int, Int>>()
        for (line in dump.lineSequence()) {
            if (!line.contains("AudioPlaybackConfiguration")) continue
            val m = SESSION_REGEX.find(line) ?: continue
            val uid = m.groupValues[1].toIntOrNull() ?: continue
            if (uid == Process.myUid()) continue
            val pid = m.groupValues[2].toIntOrNull() ?: 0
            val state = m.groupValues[3]
            // Mantener el silencio también en pausa evita un eco breve al reanudar.
            if (state != "started" && state != "paused") continue
            val usage = m.groupValues[4]
            if (usage !in MUTABLE_USAGES) continue
            val sid = m.groupValues[5].toIntOrNull() ?: continue
            if (sid > 0) {
                activeSessions.add(sid)
            } else if (pid > 0) {
                fallbackClients += (pid to uid)
            }
        }
        if (fallbackClients.isNotEmpty()) {
            val flingerDump = readDumpsys("media.audio_flinger")
            if (flingerDump != null) {
                activeSessions.addAll(
                    AudioFlingerParser.findSessions(flingerDump, fallbackClients),
                )
            }
        }
        if (activeSessions != lastLoggedSessions) {
            lastLoggedSessions = activeSessions
            Log.i(TAG, "Sesiones de otras apps detectadas: $activeSessions")
        }

        val now = SystemClock.elapsedRealtime()
        synchronized(muteLock) {
            if (activeSessions.isNotEmpty()) {
                lastSessionsActiveAt = now
            } else if (mutedEffects.isNotEmpty() && now - lastSessionsActiveAt < RELEASE_GRACE_MS) {
                // Lectura transitoria sin sesiones (cambio de pista/anuncio): mantenemos
                // los silenciados y la salida abierta para no parpadear el audio.
                return
            }
            // Si hay una sesión nueva aún sin silenciar, cerramos nuestra salida antes de
            // adjuntar el efecto para que no se sume al original; al quedar muda se reabre.
            val hasNewUnmuted = activeSessions.any { sid ->
                !mutedEffects.containsKey(sid) &&
                    now - (muteFailures[sid] ?: 0L) >= MUTE_RETRY_MS
            }
            if (hasNewUnmuted) outputAllowed = false
            for (sid in activeSessions) {
                if (mutedEffects.containsKey(sid)) continue
                val lastFailure = muteFailures[sid] ?: 0L
                if (now - lastFailure < MUTE_RETRY_MS) continue
                attachMuteLocked(sid, now)
            }
            // Liberar efectos de sesiones que ya no están activas.
            val iterator = mutedEffects.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (!activeSessions.contains(entry.key)) {
                    releaseEffect(entry.value)
                    iterator.remove()
                    Log.i(TAG, "Sesión ${entry.key} liberada")
                }
            }
            muteFailures.keys.retainAll(activeSessions)
            // Abrir la salida solo si hay algo sonando y todas sus sesiones quedaron mudas.
            val gate = activeSessions.isNotEmpty() && activeSessions.all { mutedEffects.containsKey(it) }
            if (gate != outputAllowed) {
                Log.i(TAG, "Salida procesada: ${if (gate) "abierta" else "en espera"}")
            }
            outputAllowed = gate
        }
    }

    /** Lee la salida de `dumpsys <service>` (requiere android.permission.DUMP). */
    private fun readDumpsys(service: String): String? {
        if (!hasDumpPermission) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastDumpWarningAt > DUMP_WARN_INTERVAL_MS) {
                lastDumpWarningAt = now
                Log.w(
                    TAG,
                    "Sin permiso DUMP para leer sesiones de audio; concede con: " +
                        "adb shell pm grant com.ecualiq.app android.permission.DUMP",
                )
            }
            return null
        }
        return try {
            val process = ProcessBuilder("dumpsys", service)
                .redirectErrorStream(true)
                .start()
            val text = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            if (text.contains("Permission Denial") || text.isBlank()) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastDumpWarningAt > DUMP_WARN_INTERVAL_MS) {
                    lastDumpWarningAt = now
                    Log.w(
                        TAG,
                        "Sin permiso DUMP para leer sesiones de audio; concede con: " +
                            "adb shell pm grant com.ecualiq.app android.permission.DUMP",
                    )
                }
                return null
            }
            text
        } catch (t: Throwable) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastDumpWarningAt > DUMP_WARN_INTERVAL_MS) {
                lastDumpWarningAt = now
                Log.w(TAG, "No se pudo ejecutar dumpsys $service: ${t.message}")
            }
            null
        }
    }

    private fun attachMuteLocked(sid: Int, now: Long) {
        try {
            // DynamicsProcessing público; la sesión pertenece a otra app, por eso se usa
            // prioridad máxima y ganancia de entrada mínima para silenciarla por completo.
            val effect = DynamicsProcessing(Int.MAX_VALUE, sid, null)
            effect.setInputGainAllChannelsTo(-200f)
            effect.enabled = true
            mutedEffects[sid] = effect
            muteFailures.remove(sid)
            Log.i(TAG, "Sesión de audio $sid silenciada (DynamicsProcessing)")
        } catch (t: Throwable) {
            muteFailures[sid] = now
            Log.w(TAG, "No se pudo silenciar la sesión $sid: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun releaseEffect(effect: DynamicsProcessing) {
        try {
            effect.enabled = false
        } catch (_: Throwable) {
        }
        try {
            effect.release()
        } catch (_: Throwable) {
        }
    }

    private fun releaseAllMutes() {
        synchronized(muteLock) {
            outputAllowed = false
            if (mutedEffects.isEmpty()) {
                muteFailures.clear()
                return
            }
            val count = mutedEffects.size
            for (effect in mutedEffects.values) {
                releaseEffect(effect)
            }
            mutedEffects.clear()
            muteFailures.clear()
            Log.i(TAG, "Sesiones desilenciadas: $count")
        }
    }

    // ---------------------------------------------------------------------
    // Parada y limpieza
    // ---------------------------------------------------------------------

    private fun stopEverything(userInitiated: Boolean) {
        if (!running.getAndSet(false) && !captureStarted) {
            // Nada que limpiar; asegúrate de quitar el foreground si existía.
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        captureStarted = false

        unregisterPlaybackCallback()
        stopMuteLoop()

        val current = Thread.currentThread()
        worker?.let { w ->
            if (w !== current) {
                try {
                    w.join(400)
                } catch (_: InterruptedException) {
                }
            }
        }
        worker = null

        try {
            audioRecord?.let {
                try {
                    if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop()
                } catch (_: Throwable) {
                }
                it.release()
            }
        } catch (_: Throwable) {
        }
        audioRecord = null

        try {
            audioTrack?.let {
                try {
                    it.stop()
                } catch (_: Throwable) {
                }
                it.release()
            }
        } catch (_: Throwable) {
        }
        audioTrack = null

        val projection = mediaProjection
        mediaProjection = null
        try {
            projection?.unregisterCallback(projectionCallback)
            projection?.stop()
        } catch (_: Throwable) {
        }

        AudioState.setRunning(false)
        if (AudioState.params.value.bypass) {
            AudioState.update { it.copy(bypass = false) }
        }
        if (userInitiated) {
            Log.i(TAG, "Captura detenida por el usuario")
        } else {
            Log.i(TAG, "Captura detenida")
        }

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running.set(false)
        unregisterPlaybackCallback()
        muteHandler?.removeCallbacks(mutePollRunnable)
        muteHandler?.removeCallbacks(muteRefreshRunnable)
        releaseAllMutes()
        try {
            muteThread?.quitSafely()
        } catch (_: Throwable) {
        }
        muteHandler = null
        muteThread = null
        scope.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // Notificación
    // ---------------------------------------------------------------------

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Ecualizador global",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Notificación del ecualizador en segundo plano"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(paused: Boolean): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CaptureService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_eq)
            .setContentTitle(if (paused) "EcualiQ en pausa" else "EcualiQ activo")
            .setContentText(
                if (paused) "Audio original sin procesar"
                else "Ecualizando audio de otras apps",
            )
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, if (paused) "Reanudar" else "Pausar", toggleIntent)
            .addAction(0, "Apagar", stopIntent)
            .build()
    }
}
