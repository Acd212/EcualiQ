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
private fun EffectSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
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
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun EffectSectionCard(
    title: String,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onResetDefaults: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(modifier = modifier.fillMaxWidth()) {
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
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onResetDefaults != null) {
                    TextButton(
                        onClick = onResetDefaults,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Text(
                            text = "Predeterminados",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                )
            }
            content()
        }
    }
}

@Composable
fun EffectsScreen(modifier: Modifier = Modifier) {
    val params by AudioState.params.collectAsState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Efectos",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        // ---------- Compresor ----------
        EffectSectionCard(
            title = "Compresor",
            enabled = params.compressorEnabled,
            onEnabledChange = { checked ->
                AudioState.update { it.copy(compressorEnabled = checked) }
            },
            onResetDefaults = {
                AudioState.update {
                    it.copy(
                        compressorEnabled = false,
                        compThresholdDb = -18f,
                        compRatio = 3f,
                        compAttackMs = 10f,
                        compReleaseMs = 120f,
                        compMakeupDb = 0f,
                        compKneeDb = 6f,
                        compMultiband = false,
                    )
                }
            },
        ) {
            Text(
                text = "Nivela la dinámica reduciendo los picos por encima del umbral. " +
                    "En modo banda completa actúa sobre toda la señal; en multibanda " +
                    "comprime graves, medios y agudos por separado.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            EffectSlider(
                label = "Umbral",
                valueText = String.format(Locale.US, "%.0f dB", params.compThresholdDb),
                value = params.compThresholdDb,
                valueRange = -60f..0f,
                steps = 59,
                onValueChange = { value ->
                    AudioState.update { it.copy(compThresholdDb = value) }
                },
            )

            EffectSlider(
                label = "Relación",
                valueText = String.format(Locale.US, "%.1f:1", params.compRatio),
                value = params.compRatio,
                valueRange = 1f..20f,
                onValueChange = { value ->
                    AudioState.update { it.copy(compRatio = value) }
                },
            )

            EffectSlider(
                label = "Ataque",
                valueText = String.format(Locale.US, "%.0f ms", params.compAttackMs),
                value = params.compAttackMs,
                valueRange = 1f..100f,
                onValueChange = { value ->
                    AudioState.update { it.copy(compAttackMs = value) }
                },
            )

            EffectSlider(
                label = "Liberación",
                valueText = String.format(Locale.US, "%.0f ms", params.compReleaseMs),
                value = params.compReleaseMs,
                valueRange = 20f..1000f,
                onValueChange = { value ->
                    AudioState.update { it.copy(compReleaseMs = value) }
                },
            )

            EffectSlider(
                label = "Rodilla",
                valueText = String.format(Locale.US, "%.0f dB", params.compKneeDb),
                value = params.compKneeDb.coerceIn(0f, 24f),
                valueRange = 0f..24f,
                steps = 23,
                onValueChange = { value ->
                    AudioState.update { it.copy(compKneeDb = value.roundToInt().toFloat()) }
                },
            )

            EffectSlider(
                label = "Ganancia de compensación",
                valueText = String.format(Locale.US, "%+.1f dB", params.compMakeupDb),
                value = params.compMakeupDb,
                valueRange = 0f..12f,
                onValueChange = { value ->
                    AudioState.update { it.copy(compMakeupDb = value) }
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Multibanda (3 bandas)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Comprime graves, medios y agudos por separado",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = params.compMultiband,
                    onCheckedChange = { checked ->
                        AudioState.update { it.copy(compMultiband = checked) }
                    },
                )
            }
        }

        // ---------- Limitador ----------
        EffectSectionCard(
            title = "Limitador",
            enabled = params.limiterEnabled,
            onEnabledChange = { checked ->
                AudioState.update { it.copy(limiterEnabled = checked) }
            },
            onResetDefaults = {
                AudioState.update {
                    it.copy(
                        limiterEnabled = true,
                        limiterThresholdDb = -1f,
                        limiterReleaseMs = 80f,
                    )
                }
            },
        ) {
            EffectSlider(
                label = "Umbral",
                valueText = String.format(Locale.US, "%.1f dB", params.limiterThresholdDb),
                value = params.limiterThresholdDb,
                valueRange = -6f..0f,
                steps = 11,
                onValueChange = { value ->
                    AudioState.update { it.copy(limiterThresholdDb = value) }
                },
            )

            EffectSlider(
                label = "Liberación",
                valueText = String.format(Locale.US, "%.0f ms", params.limiterReleaseMs),
                value = params.limiterReleaseMs,
                valueRange = 10f..500f,
                onValueChange = { value ->
                    AudioState.update { it.copy(limiterReleaseMs = value) }
                },
            )
        }

        // ---------- Estéreo 3D ----------
        EffectSectionCard(
            title = "Estéreo 3D",
            enabled = params.spatialEnabled,
            onEnabledChange = { checked ->
                AudioState.update { it.copy(spatialEnabled = checked) }
            },
            onResetDefaults = {
                AudioState.update {
                    it.copy(
                        spatialEnabled = false,
                        spatialWidth = 0.3f,
                        spatialCrossfeed = 0.2f,
                        spatialReverb = 0f,
                    )
                }
            },
        ) {
            EffectSlider(
                label = "Ancho",
                valueText = String.format(
                    Locale.US,
                    "%d %%",
                    (params.spatialWidth * 100f).roundToInt(),
                ),
                value = params.spatialWidth,
                valueRange = 0f..1f,
                onValueChange = { value ->
                    AudioState.update { it.copy(spatialWidth = value) }
                },
            )

            EffectSlider(
                label = "Crossfeed",
                valueText = String.format(
                    Locale.US,
                    "%d %%",
                    (params.spatialCrossfeed * 100f).roundToInt(),
                ),
                value = params.spatialCrossfeed,
                valueRange = 0f..1f,
                onValueChange = { value ->
                    AudioState.update { it.copy(spatialCrossfeed = value) }
                },
            )

            EffectSlider(
                label = "Reverb",
                valueText = String.format(
                    Locale.US,
                    "%d %%",
                    (params.spatialReverb * 100f).roundToInt(),
                ),
                value = params.spatialReverb.coerceIn(0f, 1f),
                valueRange = 0f..1f,
                onValueChange = { value ->
                    AudioState.update { it.copy(spatialReverb = value) }
                },
            )
        }
    }
}
