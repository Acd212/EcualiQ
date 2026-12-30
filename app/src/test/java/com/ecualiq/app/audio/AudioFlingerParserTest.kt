package com.ecualiq.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests del parseo de la tabla de pistas activas de `dumpsys media.audio_flinger`. */
class AudioFlingerParserTest {

    private val dump = """
          Normal mixer raw underrun counters: partial=0 empty=0
          3 Tracks of which 2 are active
            Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT
                   9761    yes   32095/  10291   41745   10318 A  0x000 00000005 00000003  48000  3   1  2
                   9698    yes    4447/  10393   41617   10292 A  0x000 00000005 00000003  48000  3   1  2
                   9650     no    1156/   1041       0       0 I  0x000 00000005 00000003  44100 13   f  0
               P   9763    yes    1156/   1041       0       0 A  0x000 00000005 00000003  48000  3   1  2
      0 Effect Chains
          Local log:
           12-30 00:18:16.051 AT::add       (0xb400007b630c2310)        9666     no   32095/  10291   41529   10245 A  0x000 00000005
    """.trimIndent()

    @Test
    fun encuentraSesionDePistaAAudioPorPidYUid() {
        val sessions = AudioFlingerParser.findSessions(dump, setOf(32095 to 10291))
        assertEquals(setOf(41745), sessions)
    }

    @Test
    fun ignoraOtrasAppsYPistasInactivasOSinSesion() {
        val sessions = AudioFlingerParser.findSessions(dump, setOf(4447 to 10393, 1156 to 1041))
        // La pista activa de 4447 tiene sesión 41617; la de 1156 no tiene sesión (0).
        assertEquals(setOf(41617), sessions)
    }

    @Test
    fun devuelveVacioSiNoHayClientes() {
        assertTrue(AudioFlingerParser.findSessions(dump, emptySet()).isEmpty())
    }

    @Test
    fun aceptaClienteSinEspacioTrasLaBarra() {
        val compact = "           9761    yes   32095/10291   41745   10318 A  0x000 00000005"
        assertEquals(setOf(41745), AudioFlingerParser.findSessions(compact, setOf(32095 to 10291)))
    }

    @Test
    fun devuelveVariasSesionesDelMismoCliente() {
        val multi = """
                   9761    yes   32095/  10291   41745   10318 A  0x000
                   9762    yes   32095/  10291   41746   10319 A  0x000
        """.trimIndent()
        assertEquals(
            setOf(41745, 41746),
            AudioFlingerParser.findSessions(multi, setOf(32095 to 10291)),
        )
    }
}
