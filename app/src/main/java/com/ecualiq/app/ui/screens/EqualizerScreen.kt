package com.ecualiq.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ecualiq.app.R
import com.ecualiq.app.audio.AudioParams
import com.ecualiq.app.audio.AudioState
import com.ecualiq.app.audio.Presets
import com.ecualiq.app.data.EqStorage
import com.ecualiq.app.ui.components.FineSlider
import com.ecualiq.app.ui.components.VerticalFader
import java.util.Locale
import kotlin.math.roundToInt

// Etiquetas cortas de cada banda del EQ gráfico, en el mismo orden que GRAPHIC_FREQS.
private val BAND_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

// Color ámbar para el estado "En pausa (bypass)".
private val PausedAmber = Color(0xFFF59E0B)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerScreen(
    onStartCapture: () -> Unit,
    onStopCapture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val params by AudioState.params.collectAsState()
    val running by AudioState.running.collectAsState()
    val captureError by AudioState.captureError.collectAsState()
    val userPresets by EqStorage.userPresets.collectAsState()
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }
    val context = LocalContext.current
    val hasDumpPermission = remember {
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
        // ---------- Tarjeta "Modo global" ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Modo global",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                val statusColor = when {
                    running && !params.bypass -> MaterialTheme.colorScheme.primary
                    running && params.bypass -> PausedAmber
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val statusText = when {
                    running && !params.bypass -> "Activo"
                    running && params.bypass -> "En pausa (bypass)"
                    else -> "Detenido"
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }

                Text(
                    text = "Captura el audio de otras apps (YouTube, Spotify, YouTube Music) " +
                        "y lo procesa con el ecualizador antes de reproducirlo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (!running) {
                    Button(
                        onClick = onStartCapture,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Activar ecualizador global")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { AudioState.update { it.copy(bypass = !it.bypass) } },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = if (params.bypass) "Reanudar" else "Pausar")
                        }
                        Button(
                            onClick = onStopCapture,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = "Apagar")
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Silenciar audio original (evita eco)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Silencia cada app por su sesión de audio y emite lo procesado " +
                                "por el stream multimedia (volumen y auriculares normales).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = params.muteOriginal,
                        onCheckedChange = { checked ->
                            AudioState.update { it.copy(muteOriginal = checked) }
                        },
                    )
                }

                // Volumen de salida del audio procesado (atenuación del track de captura).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Volumen de salida",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${(params.outputGain * 100f).toInt()} %",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                    )
                }
                Slider(
                    value = params.outputGain,
                    onValueChange = { value ->
                        AudioState.update { it.copy(outputGain = value) }
                    },
                    valueRange = 0f..1f,
                    enabled = running,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (!hasDumpPermission) {
                    Text(
                        text = "Falta el permiso DUMP para silenciar el audio original y evitar " +
                            "el eco. Conéctalo por ADB y ejecuta:\n" +
                            "adb shell pm grant com.ecualiq.app android.permission.DUMP",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                captureError?.let { error ->
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        // ---------- Tarjeta "Ecualizador" ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Procesamiento",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = params.masterEnabled,
                        onCheckedChange = { checked ->
                            AudioState.update { it.copy(masterEnabled = checked) }
                        },
                    )
                }

                // Preamplificador
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Preamplificador",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = String.format(Locale.US, "%+.1f dB", params.preampDb),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                    )
                    TextButton(
                        onClick = {
                            AudioState.update { it.copy(preampDb = 0f) }
                        },
                    ) {
                        Text(text = "Predeterminados")
                    }
                }
                FineSlider(
                    value = params.preampDb,
                    onValueChange = { value ->
                        // Redondeo a 0.1 dB para valores estables y legibles.
                        AudioState.update {
                            it.copy(preampDb = ((value * 10f).roundToInt() / 10f).coerceIn(-15f, 15f))
                        }
                    },
                    valueRange = -15f..15f,
                    modifier = Modifier.fillMaxWidth(),
                    contentDescription = "Preamplificador",
                )

                // Interruptor independiente del EQ gráfico: al apagarlo solo se
                // omiten los filtros gráficos; el resto del procesamiento sigue.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "EQ gráfico",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = params.graphicEnabled,
                        onCheckedChange = { checked ->
                            AudioState.update { it.copy(graphicEnabled = checked) }
                        },
                    )
                }

                // Faders de las 10 bandas, desplazables horizontalmente. Se
                // atenúan (sin bloquear su edición) cuando el EQ gráfico está
                // desactivado.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (params.graphicEnabled) 1f else 0.55f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    params.graphicGains.forEachIndexed { index, gain ->
                        val freqLabel = if (index in BAND_LABELS.indices) {
                            BAND_LABELS[index]
                        } else {
                            AudioParams.GRAPHIC_FREQS[index].toInt().toString()
                        }
                        val freqHz = AudioParams.GRAPHIC_FREQS.getOrElse(index) { 0f }.toInt()
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = String.format(Locale.US, "%+.1f", gain),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            VerticalFader(
                                value = gain,
                                range = -12f..12f,
                                onChange = { newValue ->
                                    AudioState.update { current ->
                                        current.copy(
                                            graphicGains = current.graphicGains.mapIndexed { bandIndex, bandGain ->
                                                if (bandIndex == index) newValue else bandGain
                                            },
                                        )
                                    }
                                },
                                onReset = {
                                    AudioState.update { current ->
                                        current.copy(
                                            graphicGains = current.graphicGains.mapIndexed { bandIndex, bandGain ->
                                                if (bandIndex == index) 0f else bandGain
                                            },
                                        )
                                    }
                                },
                                contentDescription = "Banda $freqHz Hz",
                                modifier = Modifier
                                    .width(40.dp)
                                    .height(170.dp),
                            )
                            Text(
                                text = freqLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                TextButton(
                    onClick = {
                        AudioState.update {
                            it.copy(
                                graphicGains = List(AudioParams.GRAPHIC_BAND_COUNT) { 0f },
                                preampDb = 0f,
                            )
                        }
                    },
                ) {
                    Text(text = "Restablecer EQ")
                }
            }
        }

        // ---------- Tarjeta "Presets" ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Presets",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Presets.builtIn.forEach { preset ->
                        val selected = preset.preampDb == params.preampDb &&
                            preset.gains == params.graphicGains
                        FilterChip(
                            selected = selected,
                            onClick = {
                                AudioState.update {
                                    it.copy(
                                        preampDb = preset.preampDb,
                                        graphicGains = preset.gains,
                                    )
                                }
                            },
                            label = {
                                Text(
                                    text = preset.name,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }

                // Presets personalizados del usuario.
                Text(
                    text = "Mis presets",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (userPresets.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        userPresets.forEach { preset ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                FilterChip(
                                    selected = false,
                                    onClick = { EqStorage.applyPreset(preset) },
                                    label = {
                                        Text(
                                            text = preset.name,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                )
                                IconButton(
                                    onClick = { EqStorage.deletePreset(preset.id) },
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_delete),
                                        contentDescription = "Eliminar preset ${preset.name}",
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Aún no hay presets guardados.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedButton(
                    onClick = {
                        presetName = "Preset ${userPresets.size + 1}"
                        showSavePresetDialog = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Guardar preset actual")
                }

                if (showSavePresetDialog) {
                    AlertDialog(
                        onDismissRequest = { showSavePresetDialog = false },
                        title = { Text(text = "Guardar preset") },
                        text = {
                            OutlinedTextField(
                                value = presetName,
                                onValueChange = { presetName = it },
                                label = { Text(text = "Nombre del preset") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    EqStorage.savePreset(presetName)
                                    showSavePresetDialog = false
                                },
                                enabled = presetName.isNotBlank(),
                            ) {
                                Text(text = "Guardar")
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { showSavePresetDialog = false },
                            ) {
                                Text(text = "Cancelar")
                            }
                        },
                    )
                }
            }
        }
    }
}
