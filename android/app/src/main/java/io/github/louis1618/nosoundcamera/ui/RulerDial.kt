package io.github.louis1618.nosoundcamera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Horizontal ruler dial (zoom, exposure, Night, aperture, manual controls): drag the scale under
 * the fixed centre mark; detents tick haptically at major marks like the iPhone dials.
 */
@Composable
fun RulerDial(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    label: String,
    modifier: Modifier = Modifier,
    pointsPerUnit: Float = 60f,
    minorStep: Float = 0.1f,
    majorMarks: List<Float> = emptyList(),
    markLabel: (Float) -> String? = { null },
    tint: Color = CameraYellow,
    /** False when a parent handles the drag (the zoom control keeps one gesture across states). */
    interactive: Boolean = true,
    onChange: (Float) -> Unit,
    onEnd: () -> Unit = {},
) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val end by rememberUpdatedState(onEnd)
    var lastMajor by remember { mutableFloatStateOf(Float.NaN) }
    val density = LocalDensity.current
    val pxPerUnit = with(density) { pointsPerUnit.dp.toPx() }

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .pointerInput(range, interactive) {
                    if (!interactive) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = { end() },
                        onDragCancel = { end() },
                    ) { change2, dx ->
                        change2.consume()
                        val next = (current - dx / pxPerUnit).coerceIn(range.start, range.endInclusive)
                        val major = majorMarks.minByOrNull { abs(it - next) }
                        if (major != null && abs(major - next) < 0.5f / pointsPerUnit * 6 && major != lastMajor) {
                            lastMajor = major
                            Haptics.tick()
                        } else if (major != null && abs(major - next) > 0.05f) {
                            lastMajor = Float.NaN
                        }
                        change(next)
                    }
                },
        ) {
            Canvas(Modifier.matchParentSize()) {
                val cx = size.width / 2
                val unitPx = pxPerUnit
                val first = floor((current - cx / unitPx) / minorStep).toInt() - 1
                val last = ((current + cx / unitPx) / minorStep).toInt() + 1
                val paint = android.graphics.Paint().apply {
                    color = android.graphics.Color.WHITE
                    textSize = 10.sp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                }
                for (i in first..last) {
                    val v = i * minorStep
                    if (v < range.start - 1e-4f || v > range.endInclusive + 1e-4f) continue
                    val x = cx + (v - current) * unitPx
                    val isMajor = majorMarks.any { abs(it - v) < minorStep / 2 } || (i % 10 == 0)
                    val h = if (isMajor) 14.dp.toPx() else 8.dp.toPx()
                    val fade = (1f - abs(x - cx) / cx).coerceIn(0.15f, 1f)
                    drawLine(
                        Color.White.copy(alpha = (if (isMajor) 0.9f else 0.5f) * fade),
                        Offset(x, size.height - h - 6.dp.toPx()),
                        Offset(x, size.height - 6.dp.toPx()),
                        strokeWidth = if (isMajor) 1.5.dp.toPx() else 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                for (m in majorMarks) {
                    val text = markLabel(m) ?: continue
                    val x = cx + (m - current) * unitPx
                    if (x < 0 || x > size.width) continue
                    drawIntoCanvas { it.nativeCanvas.drawText(text, x, 12.dp.toPx(), paint) }
                }
                drawLine(tint, Offset(cx, size.height - 26.dp.toPx()), Offset(cx, size.height - 2.dp.toPx()), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

fun formatEv(v: Float): String {
    val r = (v * 10).roundToInt() / 10f
    return when {
        abs(r) < 0.05f -> "0.0"
        r > 0 -> "+" + "%.1f".format(r)
        else -> "%.1f".format(r)
    }
}
