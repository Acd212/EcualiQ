package com.ecualiq.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ecualiq.app.audio.AudioState
import java.util.Locale
import kotlin.math.roundToInt

@Composable
private fun VolumeSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun VolumeScreen(modifier: Modifier = Modifier) {
    val params by AudioState.params.collectAsState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Volumen",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        // ---------- Nivel de salida ----------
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
                        text = "Nivel de salida",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            AudioState.update { it.copy(outputGain = 1f) }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "Predeterminados",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                VolumeSlider(
                    label = "Volumen de salida",
                    valueText = String.format(
                        Locale.US,
                        "%d %%",
                        (params.outputGain * 100f).roundToInt(),
                    ),
                    value = params.outputGain,
                    valueRange = 0f..1f,
                    onValueChange = { value ->
                        AudioState.update { it.copy(outputGain = value) }
                    },
                )

                Text(
                    text = "Atenúa la salida del ecualizador sin cambiar el volumen del sistema.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ---------- Igualación automática (AGC) ----------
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
                        text = "AGC",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            AudioState.update {
                                it.copy(
                                    agcEnabled = false,
                                    agcTargetDb = -18f,
                                    agcMaxGainDb = 12f,
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "Predeterminados",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Switch(
                        checked = params.agcEnabled,
                        onCheckedChange = { checked ->
                            AudioState.update { it.copy(agcEnabled = checked) }
                        },
                    )
                }

                Text(
                    text = "Igualación automática: ajusta el volumen suavemente para mantener un nivel constante.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                VolumeSlider(
                    label = "Objetivo",
                    valueText = String.format(Locale.US, "%.0f dB", params.agcTargetDb),
                    value = params.agcTargetDb,
                    valueRange = -30f..-6f,
                    steps = 23,
                    onValueChange = { value ->
                        AudioState.update { it.copy(agcTargetDb = value) }
                    },
                )

                VolumeSlider(
                    label = "Ganancia máxima",
                    valueText = String.format(Locale.US, "%.0f dB", params.agcMaxGainDb),
                    value = params.agcMaxGainDb,
                    valueRange = 0f..24f,
                    steps = 23,
                    onValueChange = { value ->
                        AudioState.update { it.copy(agcMaxGainDb = value) }
                    },
                )
            }
        }

        // ---------- Balance izquierdo / derecho ----------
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
                        text = "Balance L / R",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            AudioState.update {
                                it.copy(
                                    channelBalanceEnabled = false,
                                    leftGainDb = 0f,
                                    rightGainDb = 0f,
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "Predeterminados",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ajuste independiente por canal",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Actívalo para subir o bajar el volumen de cada lado por separado.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = params.channelBalanceEnabled,
                        onCheckedChange = { checked ->
                            AudioState.update { it.copy(channelBalanceEnabled = checked) }
                        },
                    )
                }

                if (!params.channelBalanceEnabled) {
                    Text(
                        text = "Ajuste por canal desactivado (los dos canales suenan igual).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                VolumeSlider(
                    label = "Izquierdo",
                    valueText = String.format(Locale.US, "%+.1f dB", params.leftGainDb),
                    value = params.leftGainDb.coerceIn(-12f, 12f),
                    valueRange = -12f..12f,
                    steps = 47,
                    enabled = params.channelBalanceEnabled,
                    onValueChange = { value ->
                        AudioState.update { it.copy(leftGainDb = value) }
                    },
                )

                VolumeSlider(
                    label = "Derecho",
                    valueText = String.format(Locale.US, "%+.1f dB", params.rightGainDb),
                    value = params.rightGainDb.coerceIn(-12f, 12f),
                    valueRange = -12f..12f,
                    steps = 47,
                    enabled = params.channelBalanceEnabled,
                    onValueChange = { value ->
                        AudioState.update { it.copy(rightGainDb = value) }
                    },
                )
            }
        }

        // ---------- Información del limitador ----------
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                Text(
                    text = "El limitador final protege la salida contra saturación; " +
                        "configúralo en Efectos.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
