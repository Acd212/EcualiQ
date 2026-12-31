package com.ecualiq.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fader vertical para una banda del ecualizador gráfico.
 *
 * Se dibuja con [Canvas]: pista vertical centrada, relleno desde el centro
 * (0 dB) hasta el valor actual y un círculo en la posición del valor.
 * Se asume un rango simétrico (p. ej. -12..12), de modo que el centro es 0.
 *
 * Gestos: tocar salta al valor, arrastrar ajusta el valor de forma relativa
 * y fina (ver [FINE_DRAG_SENSITIVITY]) y doble toque restablece la banda a 0
 * mediante [onReset].
 *
 * Accesibilidad: se expone como barra de progreso ajustable con
 * [contentDescription] como etiqueta (p. ej. "Banda 1000 Hz"), el valor actual
 * en dB como estado y la acción `setProgress` para TalkBack.
 */
@Composable
fun VerticalFader(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Banda",
) {
    // Callbacks siempre actuales sin reiniciar el detector de gestos en cada recomposición.
    val latestOnChange by rememberUpdatedState(onChange)
    val latestOnReset by rememberUpdatedState(onReset)
    // Valor siempre actual, capturado al iniciar cada arrastre.
    val latestValue by rememberUpdatedState(value)

    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val fillColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = modifier
            .semantics {
                this.contentDescription = contentDescription
                stateDescription = String.format(Locale.US, "%+.1f dB", value)
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { newValue ->
                    latestOnChange(newValue.coerceIn(range.start, range.endInclusive))
                    true
                }
            }
            .pointerInput(range) {
            // Convierte una posición Y dentro de la pista en un valor del rango.
            // La pista tiene un margen vertical de 8 dp arriba y abajo; fuera de
            // ella el valor se limita (coerce) al rango. Es el equivalente a
            // range.start + (1f - y / height) * (range.endInclusive - range.start)
            // aplicado sobre el tramo útil de la pista.
            val trackTopPx = 8.dp.toPx()
            val trackBottomPx = size.height - 8.dp.toPx()
            fun yToValue(y: Float): Float {
                val trackHeight = (trackBottomPx - trackTopPx).coerceAtLeast(1f)
                val fraction = (1f - (y - trackTopPx) / trackHeight).coerceIn(0f, 1f)
                val raw = range.start + fraction * (range.endInclusive - range.start)
                return raw.coerceIn(range.start, range.endInclusive)
            }

            // Tap y arrastre se escuchan en paralelo: el toque fija el valor al
            // instante, el arrastre lo sigue y el doble toque restablece a 0.
            // Al consumir los cambios del arrastre, el scroll vertical exterior
            // no se activa mientras se mueve el fader.
            coroutineScope {
                launch {
                    detectTapGestures(
                        onTap = { offset -> latestOnChange(yToValue(offset.y)) },
                        onDoubleTap = { latestOnReset() },
                    )
                }
                launch {
                    // Arrastre RELATIVO y fino: parte del valor actual al iniciar
                    // el gesto y cada píxel solo mueve una fracción
                    // (FINE_DRAG_SENSITIVITY) del recorrido total de la pista.
                    // El tap sigue siendo absoluto (salta al valor tocado).
                    var dragValue = 0f
                    detectVerticalDragGestures(
                        onDragStart = { _ ->
                            dragValue = latestValue.coerceIn(range.start, range.endInclusive)
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val span = range.endInclusive - range.start
                            val trackHeightPx =
                                (size.height - 2f * 8.dp.toPx()).coerceAtLeast(1f)
                            // Subir el dedo (dragAmount.y negativo) sube el valor.
                            val raw = dragValue -
                                (dragAmount / trackHeightPx) * span * FINE_DRAG_SENSITIVITY
                            // Redondeo a 0.1 dB para valores estables y legibles.
                            dragValue = ((raw * 10f).roundToInt() / 10f)
                                .coerceIn(range.start, range.endInclusive)
                            latestOnChange(dragValue)
                        },
                    )
                }
            }
        },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidthPx = 4.dp.toPx()
            val thumbRadiusPx = 9.dp.toPx()
            val marginPx = 8.dp.toPx()

            val centerX = size.width / 2f
            val trackTop = marginPx
            val trackBottom = (size.height - marginPx).coerceAtLeast(trackTop + 1f)
            val trackHeight = trackBottom - trackTop

            fun valueToY(v: Float): Float {
                val clamped = v.coerceIn(range.start, range.endInclusive)
                val span = (range.endInclusive - range.start).coerceAtLeast(1f)
                val fraction = (clamped - range.start) / span
                return trackBottom - fraction * trackHeight
            }

            val centerY = valueToY(0f.coerceIn(range.start, range.endInclusive))
            val thumbY = valueToY(value)

            // Pista vertical redondeada y centrada.
            drawLine(
                color = trackColor,
                start = Offset(centerX, trackTop),
                end = Offset(centerX, trackBottom),
                strokeWidth = strokeWidthPx,
                cap = StrokeCap.Round,
            )

            // Relleno desde el centro (0) hasta el valor; si el valor es 0, solo el círculo.
            if (abs(value) > 0.001f) {
                drawLine(
                    color = fillColor,
                    start = Offset(centerX, centerY),
                    end = Offset(centerX, thumbY),
                    strokeWidth = strokeWidthPx,
                    cap = StrokeCap.Round,
                )
            }

            // Círculo del pulgar en la posición del valor.
            drawCircle(
                color = fillColor,
                radius = thumbRadiusPx,
                center = Offset(centerX, thumbY),
            )
        }
    }
}
