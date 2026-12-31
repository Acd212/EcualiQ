package com.ecualiq.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Sensibilidad del arrastre fino: cada píxel arrastrado cambia el 35 % de lo
 * que cambiaría el mapeo absoluto. Compartida por [FineSlider] y
 * [VerticalFader] para lograr ajustes precisos con el dedo.
 */
const val FINE_DRAG_SENSITIVITY = 0.35f

/**
 * Slider horizontal de precisión dibujado con [Canvas] (no usa el `Slider`
 * de Material3).
 *
 * Gestos:
 * - Tocar salta al valor de la posición tocada (mapeo absoluto).
 * - Arrastrar ajusta el valor de forma RELATIVA: la fracción de partida es la
 *   del valor actual y cada píxel solo mueve [FINE_DRAG_SENSITIVITY] del
 *   recorrido total, lo que permite ajustes finos sin saltos.
 *
 * Accesibilidad: se expone como barra de progreso ajustable
 * ([ProgressBarRangeInfo]) con [contentDescription] como etiqueta, el valor
 * como estado y la acción `setProgress` para TalkBack.
 */
@Composable
fun FineSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    // Callbacks y valor siempre actuales sin reiniciar el detector de gestos.
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestValue by rememberUpdatedState(value)

    val fillColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.outlineVariant

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .semantics {
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
                stateDescription = String.format(Locale.US, "%.2f", value)
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange)
                setProgress { newValue ->
                    latestOnValueChange(newValue.coerceIn(valueRange.start, valueRange.endInclusive))
                    true
                }
            }
            // Deshabilitado: no se procesa ningún gesto.
            .then(
                if (enabled) {
                    Modifier.pointerInput(valueRange) {
                        // Margen horizontal de la pista: evita que el pulgar se
                        // salga del área visible.
                        val marginPx = 12.dp.toPx()
                        val trackStartPx = marginPx
                        val trackWidthPx = (size.width - 2f * marginPx).coerceAtLeast(1f)
                        val span = valueRange.endInclusive - valueRange.start

                        // Fracción 0..1 a partir de una posición X o de un valor.
                        fun xToFraction(x: Float): Float =
                            ((x - trackStartPx) / trackWidthPx).coerceIn(0f, 1f)

                        fun valueToFraction(v: Float): Float =
                            if (span <= 0f) {
                                0f
                            } else {
                                ((v - valueRange.start) / span).coerceIn(0f, 1f)
                            }

                        fun fractionToValue(fraction: Float): Float =
                            valueRange.start + fraction.coerceIn(0f, 1f) * span

                        coroutineScope {
                            // Tap y arrastre en paralelo: el toque salta al valor
                            // absoluto, el arrastre ajusta de forma relativa y fina.
                            launch {
                                detectTapGestures(
                                    onTap = { offset ->
                                        latestOnValueChange(fractionToValue(xToFraction(offset.x)))
                                    },
                                )
                            }
                            launch {
                                // Arrastre RELATIVO: parte del valor actual al
                                // iniciar el gesto y cada píxel solo mueve una
                                // fracción del recorrido total de la pista.
                                var dragFraction = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { _ ->
                                        dragFraction = valueToFraction(latestValue)
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        dragFraction = (dragFraction +
                                            dragAmount / trackWidthPx * FINE_DRAG_SENSITIVITY)
                                            .coerceIn(0f, 1f)
                                        latestOnValueChange(fractionToValue(dragFraction))
                                    },
                                )
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                // Deshabilitado: se dibuja atenuado.
                .alpha(if (enabled) 1f else 0.38f),
        ) {
            val marginPx = 12.dp.toPx()
            val strokeWidthPx = 4.dp.toPx()
            val thumbRadiusPx = 9.dp.toPx()
            val centerY = size.height / 2f
            val trackStart = marginPx
            val trackEnd = (size.width - marginPx).coerceAtLeast(trackStart + 1f)
            val trackWidth = trackEnd - trackStart
            val span = valueRange.endInclusive - valueRange.start

            val fraction = if (span <= 0f) {
                0f
            } else {
                ((value - valueRange.start) / span).coerceIn(0f, 1f)
            }
            val thumbX = trackStart + fraction * trackWidth

            // Pista inactiva redondeada.
            drawLine(
                color = trackColor,
                start = Offset(trackStart, centerY),
                end = Offset(trackEnd, centerY),
                strokeWidth = strokeWidthPx,
                cap = StrokeCap.Round,
            )

            // Relleno activo desde el inicio de la pista hasta el pulgar.
            drawLine(
                color = fillColor,
                start = Offset(trackStart, centerY),
                end = Offset(thumbX, centerY),
                strokeWidth = strokeWidthPx,
                cap = StrokeCap.Round,
            )

            // Pulgar circular en la posición del valor.
            drawCircle(
                color = fillColor,
                radius = thumbRadiusPx,
                center = Offset(thumbX, centerY),
            )
        }
    }
}
