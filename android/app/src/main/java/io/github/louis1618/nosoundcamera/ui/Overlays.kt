package io.github.louis1618.nosoundcamera.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louis1618.nosoundcamera.FocusIndicator
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.camera.PanoDirection
import io.github.louis1618.nosoundcamera.camera.PanoProgress
import androidx.compose.ui.res.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun GridOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        val c = Color.White.copy(alpha = 0.35f)
        val w = 0.6.dp.toPx()
        for (i in 1..2) {
            val x = size.width * i / 3f
            val y = size.height * i / 3f
            drawLine(c, Offset(x, 0f), Offset(x, size.height), w)
            drawLine(c, Offset(0f, y), Offset(size.width, y), w)
        }
    }
}

/** Horizon level (turns yellow when straight) and the top-down crosshair when lying flat. */
@Composable
fun LevelOverlay(roll: Float, flat: Boolean, flatX: Float, flatY: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        val center = Offset(size.width / 2, size.height / 2)
        if (flat) {
            val r = 18.dp.toPx()
            val level = abs(flatX) < 0.02f && abs(flatY) < 0.02f
            val color = if (level) CameraYellow else Color.White
            drawCircle(Color.White.copy(alpha = 0.6f), r, center, style = Stroke(1.dp.toPx()))
            val p = Offset(center.x - flatX * 120.dp.toPx(), center.y + flatY * 120.dp.toPx())
            drawLine(color, Offset(p.x - r * 0.6f, p.y), Offset(p.x + r * 0.6f, p.y), 1.5.dp.toPx())
            drawLine(color, Offset(p.x, p.y - r * 0.6f), Offset(p.x, p.y + r * 0.6f), 1.5.dp.toPx())
            return@Canvas
        }
        if (abs(roll) > 10f) return@Canvas
        val level = abs(roll) < 1f
        val half = 40.dp.toPx()
        val gap = 8.dp.toPx()
        val color = if (level) CameraYellow else Color.White
        drawLine(color, Offset(center.x - half * 2, center.y), Offset(center.x - half - gap, center.y), 1.dp.toPx())
        drawLine(color, Offset(center.x + half + gap, center.y), Offset(center.x + half * 2, center.y), 1.dp.toPx())
        rotate(-roll, center) {
            drawLine(color, Offset(center.x - half, center.y), Offset(center.x + half, center.y), 1.5.dp.toPx())
        }
    }
}

/** The yellow focus square with the exposure sun, like Camera's. */
@Composable
fun FocusSquare(focus: FocusIndicator, exposureBias: Float, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val anim = remember(focus.id) { Animatable(1.5f) }
    LaunchedEffect(focus.id) { anim.animateTo(1f, tween(220)) }
    val boxSize = 72.dp
    val half = with(density) { (boxSize / 2).roundToPx() }
    Box(
        modifier
            .offset { IntOffset(focus.position.x.roundToInt() - half, focus.position.y.roundToInt() - half) }
            .size(boxSize + 30.dp, boxSize)
            .scale(anim.value),
    ) {
        Canvas(Modifier.size(boxSize)) {
            val s = 1.2.dp.toPx()
            drawRect(CameraYellow, style = Stroke(s))
            val t = 6.dp.toPx()
            drawLine(CameraYellow, Offset(size.width / 2, 0f), Offset(size.width / 2, t), s)
            drawLine(CameraYellow, Offset(size.width / 2, size.height - t), Offset(size.width / 2, size.height), s)
            drawLine(CameraYellow, Offset(0f, size.height / 2), Offset(t, size.height / 2), s)
            drawLine(CameraYellow, Offset(size.width - t, size.height / 2), Offset(size.width, size.height / 2), s)
        }
        // Exposure sun to the right, moved by the bias.
        val sunOffset = with(density) { (-exposureBias * 14.dp.toPx()).roundToInt() }
        Icon(
            Icons.Rounded.WbSunny,
            contentDescription = null,
            tint = CameraYellow,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset { IntOffset(0, sunOffset) }
                .size(18.dp),
        )
    }
}

@Composable
fun LockBadge(modifier: Modifier = Modifier) {
    Box(
        modifier
            .background(CameraYellow, RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(stringResource(R.string.ae_af_lock), color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Face rectangles (normalised to the stream) mapped into the viewfinder. */
@Composable
fun FaceBoxes(faces: List<android.graphics.RectF>, streamAspect: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        // FILL_CENTER: the stream (width/height = streamAspect) is scaled to cover the box.
        val boxAspect = size.width / size.height
        val (sw, sh) = if (boxAspect > streamAspect) size.width to size.width / streamAspect else size.height * streamAspect to size.height
        val ox = (size.width - sw) / 2
        val oy = (size.height - sh) / 2
        for (f in faces) {
            val l = ox + f.left * sw
            val t = oy + f.top * sh
            val w = (f.right - f.left) * sw
            val h = (f.bottom - f.top) * sh
            drawRoundRect(
                CameraYellow,
                topLeft = Offset(l, t),
                size = Size(w, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                style = Stroke(1.2.dp.toPx()),
            )
        }
    }
}

@Composable
fun CountdownOverlay(seconds: Int, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            "$seconds",
            color = Color.White,
            fontSize = 120.sp,
            fontWeight = FontWeight.Thin,
            modifier = Modifier.upright(),
        )
    }
}

/** Panorama: the arrow riding on the centre line, the strip preview and hints. */
@Composable
fun PanoramaGuide(
    running: Boolean,
    progress: PanoProgress?,
    preview: ImageBitmap?,
    direction: PanoDirection,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.Center).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val hint = when {
                progress?.tooFast == true -> stringResource(R.string.pano_slow_down)
                running && abs(progress?.drift ?: 0f) > 0.5f -> stringResource(R.string.pano_keep_on_line)
                running -> ""
                else -> stringResource(R.string.pano_hint)
            }
            if (hint.isNotEmpty()) {
                Text(
                    hint,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .glass(capsule())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
                Spacer(Modifier.height(16.dp))
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .height(64.dp),
            ) {
                // Track and the panorama-so-far.
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.35f)),
                ) {
                    if (preview != null) {
                        Image(
                            preview,
                            contentDescription = null,
                            contentScale = ContentScale.FillHeight,
                            modifier = Modifier
                                .align(if (direction == PanoDirection.LEFT_TO_RIGHT) Alignment.CenterStart else Alignment.CenterEnd)
                                .height(52.dp)
                                .fillMaxWidth(progress?.fraction ?: 0f),
                        )
                    }
                }
                val fraction = progress?.fraction ?: 0f
                val drift = progress?.drift ?: 0f
                Canvas(Modifier.matchParentSize()) {
                    val y = size.height / 2
                    drawLine(CameraYellow.copy(alpha = 0.9f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    val ax = if (direction == PanoDirection.LEFT_TO_RIGHT) fraction * size.width else size.width - fraction * size.width
                    val ay = y + drift * size.height / 2
                    val dirSign = if (direction == PanoDirection.LEFT_TO_RIGHT) 1f else -1f
                    val r = 14.dp.toPx()
                    val path = Path().apply {
                        moveTo(ax + dirSign * r, ay)
                        lineTo(ax - dirSign * r * 0.7f, ay - r * 0.8f)
                        lineTo(ax - dirSign * r * 0.7f, ay + r * 0.8f)
                        close()
                    }
                    drawPath(path, Color.White)
                }
            }
        }
    }
}

@Composable
fun ToastBubble(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.White,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .glass(capsule())
            .padding(horizontal = 14.dp, vertical = 7.dp)
            .upright(),
    )
}

@Composable
fun PortraitHint(active: Boolean, lightingName: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (active) lightingName.uppercase() else stringResource(R.string.portrait_hint),
            color = if (active) Color.Black else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .background(if (active) CameraYellow else Color.Black.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
