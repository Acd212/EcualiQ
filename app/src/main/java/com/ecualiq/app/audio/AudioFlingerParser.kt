package com.ecualiq.app.audio

/**
 * Extrae los IDs de sesión de audio de las pistas activas en la salida de
 * `dumpsys media.audio_flinger`.
 *
 * Los reproductores que usan AAudio (p. ej. Brave o Chrome) aparecen en
 * AudioPlaybackConfiguration como `type:AAudio` con `sessionId:-1`, pero su
 * pista real en AudioFlinger sí tiene una sesión positiva y admite efectos.
 * Se localizan las filas activas de las tablas de pistas cuyo cliente
 * (`pid/uid`) coincide con el de la configuración de reproducción.
 */
internal object AudioFlingerParser {

    private val WHITESPACE = Regex("\\s+")

    fun findSessions(dump: String, clients: Set<Pair<Int, Int>>): Set<Int> {
        if (clients.isEmpty()) return emptySet()
        val wanted = clients.toHashSet()
        val sessions = HashSet<Int>()

        for (rawLine in dump.lineSequence()) {
            val tokens = rawLine.trim().split(WHITESPACE)
            val yesIndex = tokens.indexOf("yes")
            if (yesIndex < 1) continue
            // Fila de tabla: [Type] Id yes Client(pid/uid) Session PortId State Flags ...
            if (tokens[yesIndex - 1].toIntOrNull() == null) continue
            val clientToken = tokens.getOrNull(yesIndex + 1) ?: continue
            val pid = clientToken.substringBefore('/').toIntOrNull() ?: continue
            val afterSlash = clientToken.substringAfter('/', "")
            val uid: Int
            val sessionIndex: Int
            if (afterSlash.isNotEmpty()) {
                uid = afterSlash.toIntOrNull() ?: continue
                sessionIndex = yesIndex + 2
            } else {
                uid = tokens.getOrNull(yesIndex + 2)?.toIntOrNull() ?: continue
                sessionIndex = yesIndex + 3
            }
            val session = tokens.getOrNull(sessionIndex)?.toIntOrNull() ?: continue
            val portId = tokens.getOrNull(sessionIndex + 1)?.toIntOrNull() ?: continue
            val state = tokens.getOrNull(sessionIndex + 2) ?: continue
            if (portId < 0 || state.length != 1 || !state[0].isLetter()) continue
            if (session > 0 && (pid to uid) in wanted) {
                sessions.add(session)
            }
        }
        return sessions
    }
}
