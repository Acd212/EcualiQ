package com.ecualiq.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ecualiq.app.audio.AudioParams
import com.ecualiq.app.audio.AudioState
import com.ecualiq.app.audio.FilterType
import com.ecualiq.app.audio.ParamBand
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

private fun updateParamBand(index: Int, transform: (ParamBand) -> ParamBand) {
    AudioState.update { current ->
        current.copy(
            paramBands = current.paramBands.mapIndexed { bandIndex, band ->
                if (bandIndex == index) transform(band) else band
            },
        )
    }
}

private fun freqToT(freqHz: Float): Float {
    val clamped = freqHz.coerceIn(20f, 20000f)
    return ln(clamped / 20f) / ln(20000f / 20f)
}

private fun tToFreq(t: Float): Float = 20f * (20000f / 20f).pow(t.coerceIn(0f, 1f))

private fun qToT(q: Float): Float {
    val clamped = q.coerceIn(0.3f, 10f)
    return ln(clamped / 0.3f) / ln(10f / 0.3f)
}

private fun tToQ(t: Float): Float = 0.3f * (10f / 0.3f).pow(t.coerceIn(0f, 1f))

private fun formatFrequency(freqHz: Float): String =
    if (freqHz >= 1000f) {
        String.format(Locale.US, "%.1f kHz", freqHz / 1000f)
    } else {
        String.format(Locale.US, "%.0f Hz", freqHz)
    }

@Composable
private fun ParametricSlider(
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
private fun ParametricBandCard(index: Int, band: ParamBand) {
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
                    text = "Banda ${index + 1}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        updateParamBand(index) { current ->
                            val defaultBand =
                                AudioParams.DEFAULT_PARAM_BANDS.getOrNull(current.id)
                                    ?: ParamBand(id = current.id)
                            defaultBand.copy(id = current.id)
                        }
                    },
                ) {
                    Text(text = "Predeterminado")
                }
                Switch(
                    checked = band.enabled,
                    onCheckedChange = { checked ->
                        updateParamBand(index) { it.copy(enabled = checked) }
                    },
                )
            }

            Column(
                modifier = Modifier.alpha(if (band.enabled) 1f else 0.55f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterType.entries.forEach { type ->
                        FilterChip(
                            selected = band.type == type,
                            onClick = {
                                updateParamBand(index) { it.copy(type = type) }
                            },
                            label = {
                                Text(
                                    text = type.label,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }

                ParametricSlider(
                    label = "Frecuencia",
                    valueText = formatFrequency(band.freqHz),
                    value = freqToT(band.freqHz),
                    valueRange = 0f..1f,
                    onValueChange = { t ->
                        updateParamBand(index) { it.copy(freqHz = tToFreq(t)) }
                    },
                )

                ParametricSlider(
                    label = "Ganancia",
                    valueText = String.format(Locale.US, "%+.1f dB", band.gainDb),
                    value = band.gainDb,
                    valueRange = -12f..12f,
                    steps = 47,
                    onValueChange = { value ->
                        updateParamBand(index) { it.copy(gainDb = value) }
                    },
                )

                ParametricSlider(
                    label = "Q",
                    valueText = String.format(Locale.US, "Q %.2f", band.q),
                    value = qToT(band.q),
                    valueRange = 0f..1f,
                    onValueChange = { t ->
                        updateParamBand(index) { it.copy(q = tToQ(t)) }
                    },
                )
            }
        }
    }
}

@Composable
fun ParametricScreen(modifier: Modifier = Modifier) {
    val params by AudioState.params.collectAsState()

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text = "Paramétrico",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Ajusta bandas individuales por frecuencia, ganancia y Q para afinar el sonido con precisión.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        AudioState.update {
                            it.copy(paramBands = AudioParams.DEFAULT_PARAM_BANDS)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Restablecer paramétrico")
                }
            }
        }
        itemsIndexed(params.paramBands, key = { _, band -> band.id }) { index, band ->
            ParametricBandCard(index = index, band = band)
        }
    }
}
