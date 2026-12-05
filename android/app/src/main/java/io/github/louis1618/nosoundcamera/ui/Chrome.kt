package io.github.louis1618.nosoundcamera.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Brightness7
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.FaceRetouchingOff
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FilterVintage
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MotionPhotosOff
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louis1618.nosoundcamera.CameraViewModel
import io.github.louis1618.nosoundcamera.QuickTake
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.camera.CameraMode
import io.github.louis1618.nosoundcamera.camera.FlashSetting
import io.github.louis1618.nosoundcamera.camera.NightSetting
import io.github.louis1618.nosoundcamera.camera.PortraitLighting
import io.github.louis1618.nosoundcamera.camera.VideoQuality
import io.github.louis1618.nosoundcamera.scan.ScanStackButton
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class ActiveDial { NONE, EXPOSURE, NIGHT, APERTURE }

fun flashIcon(f: FlashSetting) = when (f) {
    FlashSetting.ON -> Icons.Rounded.FlashOn
    FlashSetting.AUTO -> Icons.Rounded.FlashAuto
    FlashSetting.OFF -> Icons.Rounded.FlashOff
}

fun formatTimer(seconds: Int): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return "%02d:%02d:%02d".format(h, m, s)
}

fun zoomLabel(z: Float, active: Boolean): String {
    val v = (z * 10).roundToInt() / 10f
    val whole = abs(v - v.roundToInt()) < 0.05f
    var s = if (whole) "${v.roundToInt()}" else "%.1f".format(v)
    if (v < 1f) s = s.removePrefix("0")
    return if (active) "$s×" else s
}

// MARK: top bar

@Composable
fun TopBar(vm: CameraViewModel, activeDial: ActiveDial, onDial: (ActiveDial) -> Unit, modifier: Modifier = Modifier) {
    val mode = vm.mode
    Box(modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp)) {
        // Leading: flash.
        if (vm.flashAvailable && mode != CameraMode.PANO && !vm.isRecording) {
            GlassIconButton(
                icon = flashIcon(vm.flash),
                contentDescription = stringResource(R.string.control_flash),
                size = 40.dp,
                active = vm.flash == FlashSetting.ON,
                modifier = Modifier.align(Alignment.CenterStart),
            ) { vm.cycleFlash() }
        }

        // Centre: recording timer, Night, exposure and format badges.
        Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (vm.isRecording) {
                Text(
                    formatTimer(vm.recordingSeconds),
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .background(RecordRed, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            } else {
                if (mode == CameraMode.PHOTO && (vm.lowLight || vm.nightSetting == NightSetting.OFF && vm.lowLight)) {
                    val on = vm.nightActive
                    Row(
                        Modifier
                            .glass(capsule(), tint = if (on) CameraYellow else Color.Unspecified)
                            .clickable { onDial(if (activeDial == ActiveDial.NIGHT) ActiveDial.NONE else ActiveDial.NIGHT) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Bedtime, null, tint = if (on) Color.Black else Color.White, modifier = Modifier.size(16.dp).upright())
                        if (on) {
                            Spacer(Modifier.width(4.dp))
                            Text("${vm.effectiveNightSeconds}s", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (abs(vm.exposureBias) > 0.05f && mode != CameraMode.PANO) {
                    Text(
                        formatEv(vm.exposureBias),
                        color = CameraYellow,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .glass(capsule())
                            .clickable { onDial(if (activeDial == ActiveDial.EXPOSURE) ActiveDial.NONE else ActiveDial.EXPOSURE) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                if (mode == CameraMode.VIDEO) {
                    FormatBadge(vm.effectiveVideoQuality.label) {
                        val options = vm.facts.videoQualities.ifEmpty { VideoQuality.entries }
                        val i = options.indexOf(vm.effectiveVideoQuality)
                        vm.settings.videoQuality = options[(i + 1).mod(options.size)]
                        vm.onSettingsChanged()
                    }
                    FormatBadge("${vm.effectiveVideoFps}") {
                        val options = vm.facts.frameRates.filter { it == 24 || it == 30 || it == 60 }.ifEmpty { listOf(30) }
                        val i = options.indexOf(vm.effectiveVideoFps)
                        vm.settings.videoFps = options[(i + 1).mod(options.size)]
                        vm.onSettingsChanged()
                    }
                }
                if (mode == CameraMode.SLOMO) {
                    FormatBadge("${vm.facts.slomoFps ?: vm.settings.slomoFps}") {
                        vm.settings.slomoFps = if (vm.settings.slomoFps == 240) 120 else 240
                        vm.onSettingsChanged()
                    }
                }
            }
        }

        // Trailing: Live Photo or portrait aperture.
        when {
            mode == CameraMode.PHOTO && !vm.isRecording -> GlassIconButton(
                icon = if (vm.liveActive) Icons.Rounded.MotionPhotosOn else Icons.Rounded.MotionPhotosOff,
                contentDescription = stringResource(R.string.control_live),
                size = 40.dp,
                active = vm.liveActive,
                modifier = Modifier.align(Alignment.CenterEnd),
            ) { vm.toggleLive() }
            mode == CameraMode.PORTRAIT -> Text(
                "ƒ " + "%.1f".format(vm.portraitAperture),
                color = if (activeDial == ActiveDial.APERTURE) CameraYellow else Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .glass(capsule())
                    .clickable { onDial(if (activeDial == ActiveDial.APERTURE) ActiveDial.NONE else ActiveDial.APERTURE) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .upright(),
            )
        }
    }
}

@Composable
private fun FormatBadge(text: String, onClick: () -> Unit) {
    Text(
        text,
        color = Color.White,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .glass(capsule())
            .clickable { Haptics.tap(); onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

// MARK: zoom

/**
 * Lens buttons plus a zoom dial that appears while zooming (One UI and iPhone style). Pinching
 * the viewfinder, dragging across the buttons and dragging the dial all drive the same zoom
 * value, so the dial follows a pinch and a pinch continues from where the dial was left.
 */
@Composable
fun ZoomControl(vm: CameraViewModel, modifier: Modifier = Modifier) {
    val range = vm.zoomRange
    // A fixed-focal camera still shows its "1×" button, like the iPhone's front camera.
    val canZoom = range.endInclusive - range.start >= 0.02f
    val stops = vm.zoomStops
    val lo = log2(range.start.coerceAtLeast(0.1f))
    val hi = log2(range.endInclusive.coerceAtLeast(range.start + 0.1f))
    val density = LocalDensity.current
    val pxPerUnit = with(density) { 70.dp.toPx() }
    val zoomNow by rememberUpdatedState(vm.zoom)
    val stopsNow by rememberUpdatedState(stops)
    val dialAlpha by animateFloatAsState(if (vm.zoomInteracting) 1f else 0f, tween(180), label = "zoomDial")
    Box(
        modifier
            .fillMaxWidth()
            .height(76.dp)
            .pointerInput(lo, hi, canZoom) {
                if (!canZoom) return@pointerInput
                var value = 0f
                var lastStop = Float.NaN
                detectHorizontalDragGestures(
                    onDragStart = {
                        value = log2(zoomNow.coerceAtLeast(0.1f))
                        vm.beginZoomInteraction()
                        Haptics.tap()
                    },
                    onDragEnd = { vm.endZoomInteraction() },
                    onDragCancel = { vm.endZoomInteraction() },
                ) { change, dx ->
                    change.consume()
                    value = (value - dx / pxPerUnit).coerceIn(lo, hi)
                    val near = stopsNow.firstOrNull { abs(log2(it) - value) < 0.025f }
                    if (near != null && near != lastStop) {
                        lastStop = near
                        Haptics.tick()
                    } else if (near == null) {
                        lastStop = Float.NaN
                    }
                    vm.zoomTo(2f.pow(value))
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (dialAlpha < 0.99f) {
            Row(
                Modifier
                    .graphicsLayer {
                        alpha = 1f - dialAlpha
                        scaleX = 1f - 0.1f * dialAlpha
                        scaleY = 1f - 0.1f * dialAlpha
                    }
                    .glass(capsule(), style = GlassStyle.Clear)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val active = stops.lastOrNull { it <= vm.zoom + 0.01f } ?: stops.first()
                for (stop in stops) {
                    val isActive = stop == active
                    val size by animateDpAsState(if (isActive) 40.dp else 34.dp, label = "stopSize")
                    Box(
                        Modifier
                            .size(size)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = if (isActive) 0.35f else 0.18f))
                            .clickable { vm.selectStop(stop) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isActive) zoomLabel(if (abs(vm.zoom - stop) < 0.05f) stop else vm.zoom, active = true) else zoomLabel(stop, active = false),
                            color = if (isActive) CameraYellow else Color.White,
                            fontSize = if (isActive) 13.sp else 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.upright(),
                        )
                    }
                }
            }
        }
        if (dialAlpha > 0.01f) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .graphicsLayer {
                        alpha = dialAlpha
                        scaleX = 0.92f + 0.08f * dialAlpha
                        scaleY = 0.92f + 0.08f * dialAlpha
                    }
                    .glass(RoundedCornerShape(28.dp), style = GlassStyle.Regular)
                    .padding(vertical = 6.dp),
            ) {
                RulerDial(
                    value = log2(vm.zoom.coerceAtLeast(0.1f)),
                    range = lo..hi,
                    label = zoomLabel(vm.zoom, active = true),
                    pointsPerUnit = 70f,
                    minorStep = 0.1f,
                    majorMarks = stops.map { log2(it) },
                    markLabel = { v -> zoomLabel(2f.pow(v), active = false) },
                    interactive = false,
                    onChange = { },
                )
            }
        }
    }
}

// MARK: mode switcher

@Composable
fun ModeSwitcher(vm: CameraViewModel, modifier: Modifier = Modifier) {
    val modes = CameraMode.entries
    val itemWidth = 86.dp
    val density = LocalDensity.current
    val itemPx = with(density) { itemWidth.toPx() }
    var drag by remember { mutableFloatStateOf(0f) }
    val selected = vm.mode.ordinal
    val target = -(selected + 0.5f) * itemPx + drag
    val offset by animateFloatAsState(target, if (drag == 0f) spring(dampingRatio = 0.85f, stiffness = 380f) else spring(stiffness = 10_000f), label = "modes")
    var lastStep by remember { mutableIntStateOf(0) }

    BoxWithConstraints(
        modifier
            .height(40.dp)
            .glass(capsule(), clear = true)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // Fade the labels out towards the capsule's ends.
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Transparent, 0.18f to Color.Black, 0.82f to Color.Black, 1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
            .pointerInput(selected) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val steps = (-drag / itemPx).roundToInt()
                        drag = 0f
                        lastStep = 0
                        if (steps != 0) vm.selectMode(modes[(selected + steps).coerceIn(0, modes.size - 1)])
                    },
                    onDragCancel = { drag = 0f },
                ) { change, dx ->
                    change.consume()
                    drag = (drag + dx).coerceIn(-(modes.size - 1 - selected) * itemPx, selected * itemPx)
                    val step = (-drag / itemPx).roundToInt()
                    if (step != lastStep) {
                        lastStep = step
                        Haptics.tick()
                    }
                }
            },
    ) {
        val center = constraints.maxWidth / 2f
        Row(
            Modifier
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .offset { IntOffset((center + offset).roundToInt(), 0) }
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            modes.forEachIndexed { i, m ->
                val isSelected = i == selected
                Text(
                    stringResource(m.title).uppercase(),
                    color = if (isSelected) CameraYellow else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .width(itemWidth)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { vm.selectMode(m) },
                )
            }
        }
    }
}

// MARK: shutter row

@Composable
fun ShutterButton(vm: CameraViewModel, modifier: Modifier = Modifier) {
    val mode = vm.mode
    var pressed by remember { mutableStateOf(false) }
    var quickDrag by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val lockDistance = with(density) { 100.dp.toPx() }
    val burstDistance = with(density) { 36.dp.toPx() }

    Box(modifier, contentAlignment = Alignment.Center) {
        // QuickTake lock target.
        AnimatedVisibility(
            visible = vm.quickTake == QuickTake.HOLDING,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.offset(x = 100.dp),
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .border(2.dp, Color.White.copy(alpha = 0.7f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Lock, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }

        Box(
            Modifier
                .size(80.dp)
                .pointerInput(mode, vm.quickTake == QuickTake.LOCKED) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        pressed = true
                        if (mode == CameraMode.PHOTO && vm.quickTake == QuickTake.NONE && vm.countdown == 0) {
                            val decided = withTimeoutOrNull(380L) {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull "tap"
                                    if (!c.pressed) return@withTimeoutOrNull "tap"
                                    if (c.position.x - down.position.x < -burstDistance) return@withTimeoutOrNull "burst"
                                }
                                @Suppress("UNREACHABLE_CODE")
                                "tap"
                            }
                            when (decided) {
                                "tap" -> vm.shutterTapped()
                                "burst" -> {
                                    vm.startBurst()
                                    do {
                                        val ev = awaitPointerEvent()
                                    } while (ev.changes.any { it.pressed })
                                    vm.stopBurst()
                                }
                                else -> {
                                    vm.beginQuickTake()
                                    var locked = false
                                    do {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id }
                                        if (c != null && !locked) {
                                            quickDrag = (c.position.x - down.position.x).coerceIn(0f, lockDistance)
                                            if (quickDrag >= lockDistance * 0.95f) {
                                                locked = true
                                                vm.lockQuickTake()
                                                quickDrag = 0f
                                            }
                                        }
                                    } while (ev.changes.any { it.pressed })
                                    quickDrag = 0f
                                    if (!locked) vm.endQuickTake()
                                }
                            }
                        } else {
                            var inside = true
                            do {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull { it.id == down.id }
                                if (c != null) {
                                    inside = c.position.x in 0f..size.width.toFloat() && c.position.y in 0f..size.height.toFloat()
                                }
                            } while (ev.changes.any { it.pressed })
                            if (inside) vm.shutterTapped()
                        }
                        pressed = false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            ShutterFace(vm, pressed, quickDrag)
        }
    }
}

@Composable
private fun ShutterFace(vm: CameraViewModel, pressed: Boolean, quickDrag: Float) {
    val mode = vm.mode
    val recording = vm.isRecording
    val videoLike = mode.isVideo || vm.quickTake != QuickTake.NONE
    val innerSize by animateDpAsState(
        when {
            recording && vm.quickTake != QuickTake.HOLDING -> 30.dp
            pressed -> 58.dp
            else -> 64.dp
        },
        spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "inner",
    )
    val corner by animateDpAsState(if (recording && vm.quickTake != QuickTake.HOLDING) 7.dp else 32.dp, label = "corner")
    val infinite = rememberInfiniteTransition(label = "lapse")
    val spin by infinite.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart), label = "spin")

    Canvas(Modifier.size(80.dp)) {
        val stroke = 4.dp.toPx()
        val r = size.minDimension / 2 - stroke / 2
        if (mode == CameraMode.TIMELAPSE && recording) {
            rotate(spin) {
                drawCircle(Color.White, r, style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))))
            }
        } else {
            drawCircle(Color.White, r, style = Stroke(stroke))
        }
        val progress = vm.nightProgress
        if (progress != null) {
            drawArc(
                CameraYellow,
                startAngle = -90f,
                sweepAngle = 360f * progress,
                useCenter = false,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
    }
    val innerColor = when {
        videoLike -> RecordRed
        mode == CameraMode.PANO && vm.panoRunning -> Color.White
        else -> Color.White
    }
    Box(
        Modifier
            .offset { IntOffset(quickDrag.roundToInt(), 0) }
            .size(innerSize)
            .clip(RoundedCornerShape(corner))
            .background(innerColor),
        contentAlignment = Alignment.Center,
    ) {
        when {
            vm.burstCount > 0 -> Text("${vm.burstCount}", color = Color.Black, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            mode == CameraMode.PANO && vm.panoRunning -> Box(Modifier.size(22.dp).background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(4.dp)))
        }
    }
}

@Composable
fun ThumbnailButton(image: ImageBitmap?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(50.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.5.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        AnimatedContent(image, transitionSpec = { scaleIn(initialScale = 0.6f) + fadeIn() togetherWith fadeOut() }, label = "thumb") { img ->
            if (img != null) {
                Image(img, contentDescription = stringResource(R.string.open_last), contentScale = ContentScale.Crop, modifier = Modifier.size(50.dp).upright())
            }
        }
    }
}

@Composable
fun ShutterRow(vm: CameraViewModel, onOpenLast: () -> Unit, modifier: Modifier = Modifier) {
    var flipTurns by remember { mutableFloatStateOf(0f) }
    val flipAngle by animateFloatAsState(flipTurns, tween(420), label = "flip")
    Box(modifier.fillMaxWidth().height(96.dp).padding(horizontal = 28.dp)) {
        // Leading: thumbnail, or pause while recording video.
        Box(Modifier.align(Alignment.CenterStart)) {
            if (vm.isRecording && vm.mode == CameraMode.VIDEO) {
                GlassIconButton(
                    icon = if (vm.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                    contentDescription = stringResource(if (vm.isPaused) R.string.resume else R.string.pause),
                    size = 50.dp,
                    iconTint = if (vm.isPaused) RecordRed else Color.White,
                ) { vm.togglePause() }
            } else if (vm.mode == CameraMode.SCAN && vm.scan.pages.isNotEmpty()) {
                ScanStackButton(vm.scan)
            } else if (!vm.isRecording) {
                ThumbnailButton(vm.thumbnail, onOpenLast)
            }
        }

        ShutterButton(vm, Modifier.align(Alignment.Center))

        // Trailing: flip, or a still shutter while recording.
        Box(Modifier.align(Alignment.CenterEnd)) {
            if (vm.isRecording && (vm.mode == CameraMode.VIDEO || vm.quickTake == QuickTake.LOCKED)) {
                Box(
                    Modifier
                        .size(50.dp)
                        .glass(CircleShape)
                        .clickable { if (vm.quickTake == QuickTake.LOCKED) vm.takePhoto() else vm.captureDuringRecording() },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(34.dp).background(Color.White, CircleShape))
                }
            } else if (vm.mode == CameraMode.SCAN) {
                if (vm.scan.pages.isNotEmpty()) {
                    GlassButton(
                        stringResource(R.string.scan_save_count, vm.scan.pages.size),
                        onClick = { vm.scan.showSave = true },
                        prominent = true,
                        accent = CameraYellow,
                    )
                }
            } else if (!vm.isRecording && vm.mode != CameraMode.PANO) {
                GlassIconButton(
                    icon = Icons.Rounded.Cameraswitch,
                    contentDescription = stringResource(R.string.flip_camera),
                    size = 50.dp,
                    modifier = Modifier.rotate(flipAngle),
                ) {
                    flipTurns += 180f
                    vm.flipCamera()
                }
            }
        }
    }
}

/** Six-dot button that opens the controls panel (iOS 26 style). */
@Composable
fun ControlsButton(open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    GlassIconButton(
        icon = Icons.Rounded.Apps,
        contentDescription = stringResource(R.string.controls),
        size = 40.dp,
        active = open,
        modifier = modifier,
        onClick = onClick,
    )
}

@Composable
fun LightingPicker(vm: CameraViewModel, modifier: Modifier = Modifier) {
    Row(
        modifier
            .glass(capsule())
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (l in PortraitLighting.entries) {
            val selected = vm.lighting == l
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (selected) CameraYellow.copy(alpha = 0.25f) else Color.Transparent)
                    .clickable { vm.changeLighting(l) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    lightingIcon(l),
                    contentDescription = stringResource(l.title),
                    tint = if (selected) CameraYellow else Color.White,
                    modifier = Modifier.size(18.dp).upright(),
                )
            }
        }
    }
}

fun lightingIcon(l: PortraitLighting) = when (l) {
    PortraitLighting.NATURAL -> Icons.Rounded.FilterVintage
    PortraitLighting.STUDIO -> Icons.Rounded.LightMode
    PortraitLighting.CONTOUR -> Icons.Rounded.Contrast
    PortraitLighting.STAGE -> Icons.Rounded.Face
    PortraitLighting.STAGE_MONO -> Icons.Rounded.FaceRetouchingOff
    PortraitLighting.HIGH_KEY_MONO -> Icons.Rounded.Brightness7
}

/** Timer icon used by the controls panel. */
val TimerIcon = Icons.Rounded.Timer

/** Keeps a value in a nice place for the scale: helper used by the panels. */
fun Float.roundTo(step: Float): Float = (this / step).roundToInt() * step

@Composable
fun BlinkOverlay(tick: Int, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(tick) {
        if (tick == 0) return@LaunchedEffect
        visible = true
        delay(90)
        visible = false
    }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) 40 else 160), label = "blink")
    if (alpha > 0f) Box(modifier.background(Color.Black.copy(alpha = alpha)))
}
