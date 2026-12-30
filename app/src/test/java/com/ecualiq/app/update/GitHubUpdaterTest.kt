package com.ecualiq.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Tests unitarios de [GitHubUpdater]: comparación de versiones y parseo del
 * JSON de `/releases/latest` (funciones puras, sin dependencias de Android).
 */
class GitHubUpdaterTest {

    // ---------- isNewer ----------

    @Test
    fun isNewer_patchMayorEsNueva() {
        assertEquals(true, GitHubUpdater.isNewer("1.0.3", "1.0.0"))
    }

    @Test
    fun isNewer_mismaVersionConPrefijoVNoEsNueva() {
        assertEquals(false, GitHubUpdater.isNewer("v1.0", "1.0"))
    }

    @Test
    fun isNewer_comparacionNumericaNoLexicografica() {
        assertEquals(true, GitHubUpdater.isNewer("1.0.10", "1.0.9"))
    }

    @Test
    fun isNewer_versionMayorConMenosComponentes() {
        assertEquals(true, GitHubUpdater.isNewer("2.0", "1.9.9"))
    }

    @Test
    fun isNewer_rellenoConCerosEsIgual() {
        assertEquals(false, GitHubUpdater.isNewer("1.0", "1.0.0"))
    }

    // ---------- parseReleaseJson ----------

    @Test
    fun parseReleaseJson_extraeVersionYApk() {
        val json = """
            {"tag_name":"v1.0","name":"EcualiQ 1.0","body":"Notas",
             "html_url":"https://github.com/Acd212/EcualiQ/releases/tag/v1.0",
             "published_at":"2026-12-29T12:00:00Z",
             "assets":[
               {"name":"notas.txt","size":10,
                "browser_download_url":"https://github.com/Acd212/EcualiQ/releases/download/v1.0/notas.txt"},
               {"name":"EcualiQ-1.0.apk","size":123456,
                "url":"https://api.github.com/repos/Acd212/EcualiQ/releases/assets/12345",
                "browser_download_url":"https://github.com/Acd212/EcualiQ/releases/download/v1.0/EcualiQ-1.0.apk"}
             ]}
        """.trimIndent()

        val info = GitHubUpdater.parseReleaseJson(json)

        assertEquals("1.0", info.version)
        assertEquals("EcualiQ-1.0.apk", info.apkName)
        assertEquals(
            "https://github.com/Acd212/EcualiQ/releases/download/v1.0/EcualiQ-1.0.apk",
            info.apkUrl,
        )
        assertEquals(
            "https://api.github.com/repos/Acd212/EcualiQ/releases/assets/12345",
            info.apkApiUrl,
        )
        assertEquals(123456L, info.apkSize)
        assertEquals("v1.0", info.tagName)
        assertEquals("EcualiQ 1.0", info.name)
    }

    @Test
    fun parseReleaseJson_urlHttpNoPermitidaDevuelveApkUrlNulo() {
        val json = """
            {"tag_name":"v1.1","name":"EcualiQ 1.1",
             "assets":[
               {"name":"EcualiQ-1.1.apk","size":1000,
                "browser_download_url":"http://github.com/Acd212/EcualiQ/releases/download/v1.1/EcualiQ-1.1.apk"}
             ]}
        """.trimIndent()

        val info = GitHubUpdater.parseReleaseJson(json)

        assertNull("apkUrl debe ser null con URL http", info.apkUrl)
        assertEquals("El nombre del asset se conserva", "EcualiQ-1.1.apk", info.apkName)
    }

    @Test
    fun parseReleaseJson_sinAssetsApkDevuelveNuloYCero() {
        val json = """
            {"tag_name":"v1.2","name":"EcualiQ 1.2",
             "assets":[
               {"name":"notas.txt","size":10,
                "browser_download_url":"https://github.com/Acd212/EcualiQ/releases/download/v1.2/notas.txt"}
             ]}
        """.trimIndent()

        val info = GitHubUpdater.parseReleaseJson(json)

        assertNull("apkUrl debe ser null sin assets .apk", info.apkUrl)
        assertNull("apkName debe ser null sin assets .apk", info.apkName)
        assertEquals("apkSize debe ser 0 sin assets .apk", 0L, info.apkSize)
    }
}
