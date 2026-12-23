package com.triage.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

@Composable
fun TriageTimelineBar(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    heatmap: List<HeatmapPoint>,
    isActivePane: Boolean,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val progressFraction = (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val bufferFraction = (bufferedPositionMs.toFloat() / safeDuration).coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(safeDuration) {
                detectTapGestures { offset ->
                    val fraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekTo((fraction * safeDuration).toLong())
                }
            }
            .pointerInput(safeDuration) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val fraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekTo((fraction * safeDuration).toLong())
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val trackHeight = 6.dp.toPx()
        val trackTop = h - trackHeight
        val heatmapMaxHeight = h - trackHeight - 2.dp.toPx()

        // 1. Draw YouTube "Most Replayed" heatmap curve above track
        if (heatmap.isNotEmpty() && heatmapMaxHeight > 2f) {
            val path = Path().apply {
                moveTo(0f, trackTop)
                heatmap.forEach { pt ->
                    val startX = ((pt.startMs.toFloat() / safeDuration) * w).coerceIn(0f, w)
                    val endX = (((pt.startMs + pt.durationMs).toFloat() / safeDuration) * w).coerceIn(0f, w)
                    val midX = (startX + endX) * 0.5f
                    val peakY = trackTop - (pt.intensity * heatmapMaxHeight)
                    lineTo(midX, peakY)
                }
                lineTo(w, trackTop)
                close()
            }
            drawPath(
                path = path,
                color = if (isActivePane) Color(0xFFFF9800).copy(alpha = 0.45f) else Color.Gray.copy(alpha = 0.30f)
            )
        }

        // 2. Base unbuffered track
        drawRect(
            color = Color(0xFF2C2C2E),
            topLeft = Offset(0f, trackTop),
            size = Size(w, trackHeight)
        )

        // 3. Buffered span (cyan/teal for high visibility)
        drawRect(
            color = Color(0xFF00E5FF).copy(alpha = 0.55f),
            topLeft = Offset(0f, trackTop),
            size = Size(w * bufferFraction, trackHeight)
        )

        // 4. Current playback position fill
        val accentColor = if (isActivePane) Color(0xFFFF3B30) else Color(0xFF8E8E93)
        drawRect(
            color = accentColor,
            topLeft = Offset(0f, trackTop),
            size = Size(w * progressFraction, trackHeight)
        )

        // 5. Playhead thumb
        drawCircle(
            color = Color.White,
            radius = 5.dp.toPx(),
            center = Offset(w * progressFraction, trackTop + trackHeight * 0.5f)
        )
    }
}
