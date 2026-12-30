package com.ecualiq.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ecualiq.app.data.EqStorage
import com.ecualiq.app.data.PresetExchange
import com.ecualiq.app.update.GitHubUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun SettingsPermissionRow(
    title: String,
    granted: Boolean,
    onGrantClick: (() -> Unit)? = null,
    footer: @Composable () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (granted) "Concedido" else "Faltante",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (granted) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            if (!granted && onGrantClick != null) {
                OutlinedButton(onClick = onGrantClick) {
                    Text(
                        text = "Conceder",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        footer()
    }
}

@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Se refresca al volver a primer plano (p. ej. tras conceder un permiso
    // desde los ajustes del sistema o al volver del diálogo de permiso).
    var permissionTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        permissionTick++
    }

    // ---------- Actualización ----------
    var updateChecking by remember { mutableStateOf(false) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableIntStateOf(0) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    var updateIsError by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<GitHubUpdater.UpdateInfo?>(null) }
    var updateReadyFile by remember { mutableStateOf<java.io.File?>(null) }
    val currentVersion = remember { GitHubUpdater.currentVersionName(context) }

    // ---------- Copia de seguridad y presets ----------
    val scope = rememberCoroutineScope()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    fun setStatus(message: String, isError: Boolean) {
        statusMessage = message
        statusIsError = isError
    }

    // Escribe `content` (UTF-8) en el documento elegido y actualiza el mensaje de estado.
    fun writeDocument(uri: Uri, content: String, successMessage: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("No se pudo abrir el archivo de destino")
                    output.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(content) }
                }
                setStatus(successMessage, isError = false)
            } catch (t: Exception) {
                setStatus(t.message ?: "No se pudo exportar el archivo", isError = true)
            }
        }
    }

    // Lee un documento como texto UTF-8 y aplica `process`; muestra el mensaje o el error.
    fun readAndProcess(uri: Uri, process: (String) -> String) {
        scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("No se pudo abrir el archivo")
                    input.bufferedReader(Charsets.UTF_8).use { reader -> reader.readText() }
                }
                val message = process(text)
                setStatus(message, isError = false)
            } catch (t: Exception) {
                setStatus(t.message ?: "No se pudo importar el archivo", isError = true)
            }
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            writeDocument(uri, EqStorage.exportBackupJson(), "Copia exportada")
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            readAndProcess(uri) { text -> EqStorage.importBackupJson(text) }
        }
    }

    val exportPresetLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            writeDocument(uri, PresetExchange.exportParametricEqText(), "Preset exportado")
        }
    }

    val importPresetLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            readAndProcess(uri) { text -> PresetExchange.importParametricEqText(text) }
        }
    }

    val microphoneGranted = remember(permissionTick, context) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    // En Android 12 o inferior las notificaciones no requieren permiso.
    val notificationsGranted = remember(permissionTick, context) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val dumpGranted = remember(permissionTick, context) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.DUMP) ==
            PackageManager.PERMISSION_GRANTED
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Ajustes",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        // ---------- Permisos ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Permisos",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                SettingsPermissionRow(
                    title = "Micrófono/captura de audio",
                    granted = microphoneGranted,
                    onGrantClick = {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                )

                SettingsPermissionRow(
                    title = "Notificaciones",
                    granted = notificationsGranted,
                    onGrantClick = if (Build.VERSION.SDK_INT >= 33) {
                        { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    } else {
                        null
                    },
                )

                SettingsPermissionRow(
                    title = "Lectura de sesiones (DUMP)",
                    granted = dumpGranted,
                ) {
                    if (!dumpGranted) {
                        Text(
                            text = "adb shell pm grant com.ecualiq.app android.permission.DUMP",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }

        // ---------- Modo global ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Modo global",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Captura el audio de otras apps (YouTube, etc.) y emite lo procesado " +
                        "por el stream multimedia. Spotify puede bloquear la captura interna " +
                        "de audio (requiere una versión modificada de la app).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ---------- Datos ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Datos",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                OutlinedButton(
                    onClick = { EqStorage.resetParams() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Restablecer todos los ajustes")
                }
                OutlinedButton(
                    onClick = { EqStorage.clearPresets() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Borrar presets personalizados")
                }
            }
        }

        // ---------- Copia de seguridad y presets ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Copia de seguridad y presets",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Guarda o restaura tus ajustes y presets, o importa curvas de " +
                        "ParametricEQ, AutoEQ o Peace.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        val timestamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                        exportBackupLauncher.launch("ecualiq_backup_${timestamp}.json")
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Exportar copia de seguridad (JSON)")
                }
                OutlinedButton(
                    onClick = {
                        importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Importar copia de seguridad (JSON)")
                }
                OutlinedButton(
                    onClick = { exportPresetLauncher.launch("ecualiq_preset.txt") },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Exportar preset actual (.txt)")
                }
                OutlinedButton(
                    onClick = {
                        importPresetLauncher.launch(arrayOf("text/plain", "*/*"))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Importar preset (.txt)")
                }
                Text(
                    text = "Al importar se aceptan curvas gráficas (Preamp + GraphicEQ " +
                        "de AutoEQ/ParametricEQ) y filtros paramétricos de Peace/EqualizerAPO.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                statusMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusIsError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
        }

        // ---------- Actualización ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Actualización",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Versión instalada: $currentVersion",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedButton(
                    onClick = {
                        updateChecking = true
                        updateMessage = null
                        updateInfo = null
                        updateReadyFile = null
                        scope.launch {
                            try {
                                val info = GitHubUpdater.fetchLatest(context)
                                if (GitHubUpdater.isNewer(info.version, currentVersion)) {
                                    updateInfo = info
                                } else {
                                    updateIsError = false
                                    updateMessage =
                                        "Estás en la última versión ($currentVersion)."
                                }
                            } catch (e: Exception) {
                                updateIsError = true
                                updateMessage =
                                    e.message ?: "No se pudo comprobar la actualización."
                            } finally {
                                updateChecking = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !updateChecking && !updateDownloading,
                ) {
                    Text(text = "Buscar actualizaciones")
                }

                if (updateChecking) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Buscando actualizaciones...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                updateInfo?.let { info ->
                    Text(
                        text = "Nueva versión disponible: v${info.version}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (info.notes.isNotBlank()) {
                        Text(
                            text = info.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (info.apkSize > 0) {
                        Text(
                            text = "Tamaño: ${
                                String.format(Locale.US, "%.1f MB", info.apkSize / (1024.0 * 1024.0))
                            } · Publicado: ${info.publishedAt.take(10)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (updateDownloading) {
                        LinearProgressIndicator(
                            progress = { updateProgress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "Descargando... $updateProgress %",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    } else {
                        if (info.apkUrl == null) {
                            Text(
                                text = "La última release no incluye un APK descargable.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            Button(
                                onClick = {
                                    val info = updateInfo ?: return@Button
                                    updateDownloading = true
                                    updateProgress = 0
                                    updateMessage = null
                                    updateReadyFile = null
                                    scope.launch {
                                        try {
                                            val file = GitHubUpdater.downloadApk(
                                                context,
                                                info,
                                            ) { percent -> updateProgress = percent }
                                            if (!GitHubUpdater.verifyApkSignature(context, file)) {
                                                file.delete()
                                                updateIsError = true
                                                updateMessage = "El APK descargado no está " +
                                                    "firmado con la misma clave que la app " +
                                                    "instalada; instalación cancelada."
                                            } else {
                                                updateReadyFile = file
                                                val launched = GitHubUpdater.launchInstaller(
                                                    context,
                                                    file,
                                                )
                                                if (launched) {
                                                    updateIsError = false
                                                    updateMessage = "Sigue las instrucciones " +
                                                        "del instalador del sistema."
                                                } else {
                                                    updateIsError = true
                                                    updateMessage = "Activa 'Instalar apps " +
                                                        "desconocidas' para EcualiQ y vuelve " +
                                                        "a intentarlo."
                                                }
                                            }
                                        } catch (e: Exception) {
                                            updateIsError = true
                                            updateMessage = e.message
                                                ?: "No se pudo descargar la actualización."
                                        } finally {
                                            updateDownloading = false
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !updateChecking,
                            ) {
                                Text(text = "Descargar e instalar")
                            }
                        }
                    }

                    TextButton(
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse(info.htmlUrl),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            } catch (_: Exception) {
                            }
                        },
                    ) {
                        Text(text = "Ver en GitHub")
                    }

                    if (updateReadyFile != null && !updateDownloading) {
                        OutlinedButton(
                            onClick = {
                                val file = updateReadyFile ?: return@OutlinedButton
                                val launched = GitHubUpdater.launchInstaller(context, file)
                                if (launched) {
                                    updateIsError = false
                                    updateMessage =
                                        "Sigue las instrucciones del instalador del sistema."
                                } else {
                                    updateIsError = true
                                    updateMessage = "Activa 'Instalar apps desconocidas' " +
                                        "para EcualiQ y vuelve a intentarlo."
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(text = "Abrir instalador")
                        }
                    }
                }

                updateMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateIsError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
        }

        Text(
            text = "EcualiQ $currentVersion",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
