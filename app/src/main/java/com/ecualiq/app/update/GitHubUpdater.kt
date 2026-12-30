package com.ecualiq.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * Cliente mínimo para la API pública de GitHub Releases: consulta la última
 * release del repositorio, descarga el APK adjunto por HTTPS y lanza el
 * instalador del sistema tras verificar tamaño y firma.
 *
 * Todo el tráfico es HTTPS contra dominios de GitHub; el APK solo se instala
 * si está firmado con la misma clave que la app instalada.
 */
object GitHubUpdater {

    const val GITHUB_OWNER = "Acd212"
    const val GITHUB_REPO = "EcualiQ"
    const val RELEASES_API_URL =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    private const val USER_AGENT = "EcualiQ-Android"

    data class UpdateInfo(
        val tagName: String,
        val version: String,
        val name: String,
        val notes: String,
        val htmlUrl: String,
        val publishedAt: String,
        val apkName: String?,
        val apkUrl: String?,
        val apkApiUrl: String?,
        val apkSize: Long,
    )

    /** Nombre de versión instalado (fallback "1.0" si el manifest no lo expone). */
    fun currentVersionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"

    /**
     * Compara versiones tipo "1.0.3" (con o sin prefijo "v"): separa por puntos,
     * se queda con los dígitos iniciales de cada parte y compara con 3
     * componentes rellenando con 0. Devuelve true si [latest] es mayor que [current].
     */
    fun isNewer(latest: String, current: String): Boolean {
        fun parse(version: String): List<Int> {
            val parts = version.trim().removePrefix("v").removePrefix("V")
                .split(".").map { part ->
                    part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
                }
            return (0 until 3).map { index -> parts.getOrElse(index) { 0 } }
        }
        val l = parse(latest)
        val c = parse(current)
        for (i in 0 until 3) {
            if (l[i] != c[i]) return l[i] > c[i]
        }
        return false
    }

    /**
     * Parsea el JSON de `/releases/latest`. Si el JSON no es válido lanza
     * [JSONException] (función pura, testeable).
     */
    fun parseReleaseJson(json: String): UpdateInfo {
        val obj = JSONObject(json)
        val tagName = obj.optString("tag_name")
        val version = tagName.trim().removePrefix("v").removePrefix("V")
            .ifEmpty { obj.optString("name").trim().removePrefix("v") }
        val name = obj.optString("name")
        val notes = obj.optString("body")
        val htmlUrl = obj.optString("html_url")
        val publishedAt = obj.optString("published_at")

        var apkName: String? = null
        var apkUrl: String? = null
        var apkApiUrl: String? = null
        var apkSize = 0L
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            // Primer asset .apk; si hay varios, prefiere el que contenga "EcualiQ".
            var chosenIndex = -1
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name")
                if (!assetName.endsWith(".apk", ignoreCase = true)) continue
                if (chosenIndex == -1) {
                    chosenIndex = i
                }
                if (assetName.contains("EcualiQ", ignoreCase = true)) {
                    chosenIndex = i
                    break
                }
            }
            if (chosenIndex != -1) {
                val asset = assets.getJSONObject(chosenIndex)
                val downloadUrl = asset.optString("browser_download_url")
                val apiUrl = asset.optString("url")
                apkName = asset.optString("name")
                apkUrl = if (downloadUrl.startsWith("https://")) downloadUrl else null
                // Alternativa por la API (Accept: application/octet-stream) si la URL
                // pública del asset no está disponible todavía.
                apkApiUrl = if (apiUrl.startsWith("https://api.github.com/")) apiUrl else null
                apkSize = asset.optLong("size", 0L)
            }
        }

        return UpdateInfo(
            tagName = tagName,
            version = version,
            name = name,
            notes = notes,
            htmlUrl = htmlUrl,
            publishedAt = publishedAt,
            apkName = apkName,
            apkUrl = apkUrl,
            apkApiUrl = apkApiUrl,
            apkSize = apkSize,
        )
    }

    /**
     * Excepción interna para errores de estado HTTP de la API; se convierte a
     * [IOException] con mensaje claro sin pasar por el envoltorio de red.
     */
    private class ApiHttpException(val code: Int) : RuntimeException()

    /**
     * Consulta la última release en GitHub (red en [Dispatchers.IO]).
     * Lanza [IOException] con mensajes claros si no hay conexión o la API
     * responde con error (404/403/otro).
     */
    suspend fun fetchLatest(context: Context): UpdateInfo = withContext(Dispatchers.IO) {
        val connection = URL(RELEASES_API_URL).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.connect()

            val code = connection.responseCode
            if (code != 200) throw ApiHttpException(code)

            val body = connection.inputStream
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            parseReleaseJson(body)
        } catch (e: ApiHttpException) {
            when (e.code) {
                404 -> throw IOException(
                    "No se encontró el repositorio o la release en GitHub (404)",
                )
                403 -> throw IOException(
                    "GitHub limitó las consultas. Espera unos minutos e inténtalo de nuevo.",
                )
                else -> throw IOException("No se pudo consultar GitHub (código ${e.code})")
            }
        } catch (e: IOException) {
            throw IOException("Sin conexión o no se pudo conectar con GitHub", e)
        } finally {
            connection.disconnect()
        }
    }

    /** Solo se permiten descargas por HTTPS desde dominios de GitHub. */
    private fun isAllowedHost(connection: HttpURLConnection): Boolean {
        if (connection.url.protocol != "https") return false
        val host = connection.url.host.lowercase(Locale.US)
        return host == "github.com" ||
            host.endsWith(".github.com") ||
            host == "githubusercontent.com" ||
            host.endsWith(".githubusercontent.com") ||
            host.endsWith("github.com")
    }

    /**
     * Abre la descarga probando la URL pública del asset y, si falla, la URL
     * de la API de assets con `Accept: application/octet-stream`. Solo acepta
     * HTTPS contra dominios de GitHub.
     */
    private fun openDownloadConnection(info: UpdateInfo): HttpURLConnection {
        val candidates = listOfNotNull(info.apkUrl, info.apkApiUrl).distinct()
        if (candidates.isEmpty()) throw IOException("La release no incluye un APK descargable.")
        if (candidates.any { !it.startsWith("https://") }) {
            throw IOException("Origen de descarga no permitido.")
        }
        var lastCode = -1
        for (urlStr in candidates) {
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", "application/octet-stream")
                conn.connect()
                if (!isAllowedHost(conn)) {
                    throw SecurityException("Origen de descarga no permitido")
                }
                val code = conn.responseCode
                if (code == 200) return conn
                lastCode = code
            } catch (t: Throwable) {
                conn.disconnect()
                throw t
            }
            conn.disconnect()
        }
        throw IOException("No se pudo descargar el APK (código $lastCode)")
    }

    /**
     * Descarga el APK de la release en `filesDir/updates` con progreso
     * (0–100) y cancelación cooperativa. Devuelve el archivo final `.apk`.
     */
    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val baseName = info.apkName ?: "EcualiQ-${info.version}.apk"
        var safeName = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (!safeName.endsWith(".apk", ignoreCase = true)) {
            safeName += ".apk"
        }
        val target = File(dir, safeName)
        val part = File(dir, "$safeName.part")
        if (part.exists()) part.delete()

        var input: java.io.InputStream? = null
        var output: FileOutputStream? = null
        val connection = openDownloadConnection(info)
        try {
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: info.apkSize
            input = connection.inputStream
            output = FileOutputStream(part)
            val buffer = ByteArray(64 * 1024)
            var downloaded = 0L
            var lastPercent = -1
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                downloaded += read
                val percent = if (total > 0) {
                    ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                } else {
                    0
                }
                if (percent != lastPercent) {
                    lastPercent = percent
                    withContext(Dispatchers.Main) { onProgress(percent) }
                }
            }
            output.flush()

            if (downloaded <= 0L) throw IOException("El APK descargado está vacío.")
            if (info.apkSize > 0L && downloaded != info.apkSize) {
                throw IOException("El APK descargado no coincide con el tamaño publicado en GitHub.")
            }

            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                // Algunos sistemas no renombran entre rutas: copia y borra.
                input.close()
                output.close()
                input = null
                output = null
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            withContext(Dispatchers.Main) { onProgress(100) }
            target
        } catch (t: Throwable) {
            part.delete()
            throw t
        } finally {
            try {
                input?.close()
            } catch (_: Throwable) {
            }
            try {
                output?.close()
            } catch (_: Throwable) {
            }
            connection.disconnect()
        }
    }

    /**
     * Comprueba que el APK descargado esté firmado con el mismo certificado
     * que la app instalada (SHA-256 de los firmantes).
     */
    fun verifyApkSignature(context: Context, apkFile: File): Boolean {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = pm.getPackageInfo(context.packageName, flags).signingInfo
            ?: return false
        val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)?.signingInfo
            ?: return false

        fun sha256Set(signingInfo: android.content.pm.SigningInfo): Set<String> =
            signingInfo.apkContentsSigners
                .map { signer ->
                    MessageDigest.getInstance("SHA-256")
                        .digest(signer.toByteArray())
                        .joinToString("") { "%02x".format(it) }
                }
                .toSet()

        val installedSet = sha256Set(installed)
        val archiveSet = sha256Set(archive)
        return installedSet.isNotEmpty() && installedSet == archiveSet
    }

    /** ¿Tiene EcualiQ permiso para instalar paquetes desconocidos? */
    fun canRequestPackageInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** Abre los ajustes del sistema para conceder "Instalar apps desconocidas". */
    fun openUnknownSourcesSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /**
     * Lanza el instalador del sistema sobre [apkFile]. Devuelve false (y abre
     * los ajustes de fuentes desconocidas) si falta el permiso de instalación.
     */
    fun launchInstaller(context: Context, apkFile: File): Boolean {
        if (!canRequestPackageInstalls(context)) {
            openUnknownSourcesSettings(context)
            return false
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return true
    }
}
