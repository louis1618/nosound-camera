package io.github.louis1618.nosoundcamera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.louis1618.nosoundcamera.CameraViewModel
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.camera.AspectRatio
import io.github.louis1618.nosoundcamera.camera.CameraController
import io.github.louis1618.nosoundcamera.camera.CameraMode
import io.github.louis1618.nosoundcamera.camera.FlashSetting
import io.github.louis1618.nosoundcamera.camera.NightSetting
import io.github.louis1618.nosoundcamera.camera.PanoDirection
import io.github.louis1618.nosoundcamera.camera.PhotoStyle
import io.github.louis1618.nosoundcamera.camera.StyleParameters
import io.github.louis1618.nosoundcamera.camera.TimerSetting
import io.github.louis1618.nosoundcamera.util.Haptics
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class Panel { NONE, CONTROLS, STYLES, PRO }

// MARK: controls panel

private class Tile(val icon: ImageVector, val label: String, val value: String, val active: Boolean, val action: () -> Unit)

/** The camera controls grid opened from the six-dot button (iOS 26 Camera). */
@Composable
fun ControlsPanel(
    vm: CameraViewModel,
    onDial: (ActiveDial) -> Unit,
    onPanel: (Panel) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mode = vm.mode
    val s = vm.settings
    val on = stringResource(R.string.on)
    val off = stringResource(R.string.off)
    val auto = stringResource(R.string.auto)
    val tiles = buildList {
        if (vm.flashAvailable && mode != CameraMode.PANO) {
            add(Tile(flashIcon(vm.flash), stringResource(R.string.control_flash),
                when (vm.flash) { FlashSetting.ON -> on; FlashSetting.AUTO -> auto; FlashSetting.OFF -> off },
                vm.flash == FlashSetting.ON) { vm.cycleFlash() })
        }
        if (mode == CameraMode.PHOTO) {
            add(Tile(Icons.Rounded.MotionPhotosOn, stringResource(R.string.control_live), if (vm.livePhoto) on else off, vm.livePhoto) { vm.toggleLive() })
            add(Tile(Icons.Rounded.Bedtime, stringResource(R.string.control_night),
                if (vm.nightSetting == NightSetting.AUTO) auto else off, vm.nightActive) {
                if (vm.lowLight) onDial(ActiveDial.NIGHT) else vm.setNight(if (vm.nightSetting == NightSetting.AUTO) NightSetting.OFF else NightSetting.AUTO)
            })
        }
        if (mode.isStill || mode == CameraMode.VIDEO) {
            add(Tile(TimerIcon, stringResource(R.string.control_timer),
                if (vm.timer == TimerSetting.OFF) off else "${vm.timer.seconds}s", vm.timer != TimerSetting.OFF) { vm.changeTimer(vm.timer.next()) })
        }
        if (mode.isStill) {
            add(Tile(Icons.Rounded.AspectRatio, stringResource(R.string.control_aspect), vm.aspect.label, vm.aspect != AspectRatio.RATIO_4_3) { vm.changeAspect(vm.aspect.next()) })
        }
        add(Tile(Icons.Rounded.Exposure, stringResource(R.string.control_exposure), formatEv(vm.exposureBias), kotlin.math.abs(vm.exposureBias) > 0.05f) { onDial(ActiveDial.EXPOSURE) })
        if (mode.isStill || mode == CameraMode.PANO) {
            add(Tile(Icons.Rounded.Palette, stringResource(R.string.control_styles), stringResource(vm.style.style.title), !vm.style.isIdentity) { onPanel(Panel.STYLES) })
        }
        if (mode == CameraMode.PHOTO && vm.facts.manualSensor) {
            add(Tile(Icons.Rounded.Tune, stringResource(R.string.control_pro), if (vm.manual.isAuto) auto else on, !vm.manual.isAuto) { onPanel(Panel.PRO) })
        }
        if (mode == CameraMode.PANO) {
            add(Tile(Icons.Rounded.SwapHoriz, stringResource(R.string.control_direction),
                if (vm.panoDirection == PanoDirection.LEFT_TO_RIGHT) "→" else "←", false) { vm.togglePanoDirection() })
        }
        add(Tile(Icons.Rounded.GridOn, stringResource(R.string.control_grid), if (s.showGrid) on else off, s.showGrid) { Haptics.tap(); s.showGrid = !s.showGrid })
        add(Tile(Icons.Rounded.Straighten, stringResource(R.string.control_level), if (s.showLevel) on else off, s.showLevel) { Haptics.tap(); s.showLevel = !s.showLevel })
        add(Tile(Icons.Rounded.Settings, stringResource(R.string.settings), "", false) { onSettings() })
    }

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .glass(RoundedCornerShape(30.dp))
            .padding(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.controls), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 6.dp))
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.15f))
                    .clickable { onPanel(Panel.NONE) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Close, stringResource(R.string.close), tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
        tiles.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t -> ControlTile(t, Modifier.weight(1f)) }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ControlTile(t: Tile, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (t.active) CameraYellow.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f))
            .clickable { t.action() }
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(t.icon, null, tint = if (t.active) CameraYellow else Color.White, modifier = Modifier.size(22.dp).upright())
        Spacer(Modifier.height(4.dp))
        Text(t.label, color = Color.White, fontSize = 11.sp, maxLines = 1, textAlign = TextAlign.Center)
        if (t.value.isNotEmpty()) {
            Text(t.value, color = if (t.active) CameraYellow else Color.White.copy(alpha = 0.6f), fontSize = 10.sp, maxLines = 1)
        }
    }
}

// MARK: dials

@Composable
fun DialPanel(vm: CameraViewModel, dial: ActiveDial, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .glass(RoundedCornerShape(28.dp))
            .padding(vertical = 8.dp),
    ) {
        when (dial) {
            ActiveDial.EXPOSURE -> {
                val step = vm.facts.exposureStep
                val lo = vm.facts.exposureRange.first * step
                val hi = vm.facts.exposureRange.last * step
                RulerDial(
                    value = vm.exposureBias,
                    range = minOf(lo, -0.1f)..maxOf(hi, 0.1f),
                    label = stringResource(R.string.control_exposure) + "  " + formatEv(vm.exposureBias),
                    pointsPerUnit = 90f,
                    minorStep = 1f / 3f,
                    majorMarks = listOf(-2f, -1f, 0f, 1f, 2f).filter { it in lo..hi },
                    markLabel = { v -> if (v == 0f) "0" else formatEv(v).trimEnd('0').trimEnd('.') },
                    onChange = { vm.setExposure(it) },
                )
            }
            ActiveDial.NIGHT -> {
                val max = vm.nightSecondsAvailable.toFloat()
                val offLabel = stringResource(R.string.off)
                RulerDial(
                    value = if (vm.nightSetting == NightSetting.OFF) 0f else vm.effectiveNightSeconds.toFloat(),
                    range = 0f..max,
                    label = if (vm.nightSetting == NightSetting.OFF) stringResource(R.string.night_off) else stringResource(R.string.night_seconds, vm.effectiveNightSeconds),
                    pointsPerUnit = 40f,
                    minorStep = 1f,
                    majorMarks = (0..max.toInt()).map { it.toFloat() },
                    markLabel = { v -> if (v == 0f) offLabel else "${v.toInt()}s" },
                    onChange = { vm.chooseNightSeconds(it.roundToInt()) },
                )
            }
            ActiveDial.APERTURE -> {
                val stops = listOf(1.4f, 2f, 2.8f, 4f, 5.6f, 8f, 11f, 16f)
                RulerDial(
                    value = log2(vm.portraitAperture),
                    range = log2(1.4f)..log2(16f),
                    label = stringResource(R.string.depth) + "  ƒ " + "%.1f".format(vm.portraitAperture),
                    pointsPerUnit = 60f,
                    minorStep = 0.1f,
                    majorMarks = stops.map { log2(it) },
                    markLabel = { v -> val f = 2f.pow(v); if (f < 10f) "%.1f".format(f) else "${f.roundToInt()}" },
                    onChange = { vm.changeAperture((2f.pow(it) * 10).roundToInt() / 10f) },
                )
            }
            ActiveDial.NONE -> Unit
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = 10.dp)
                .size(26.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.15f))
                .clickable { onClose() },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, stringResource(R.string.close), tint = Color.White, modifier = Modifier.size(15.dp)) }
    }
}

// MARK: styles

@Composable
fun StylesPanel(vm: CameraViewModel, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val p = vm.style
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { list.scrollToItem((p.style.ordinal - 2).coerceAtLeast(0)) }
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .glass(RoundedCornerShape(30.dp))
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(p.style.title).uppercase(), color = CameraYellow, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            items(PhotoStyle.entries) { st ->
                val selected = st == p.style
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(st.swatch))
                        .border(if (selected) 2.dp else 0.5.dp, if (selected) CameraYellow else Color.White.copy(alpha = 0.4f), CircleShape)
                        .clickable {
                            Haptics.tick()
                            vm.changeStyle(StyleParameters(st, 0f, 0f, 1f))
                        },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            StylePad(p, onChange = { tone, color -> vm.changeStyle(p.copy(tone = tone, color = color)) })
            Spacer(Modifier.width(16.dp))
            Column(Modifier.width(150.dp)) {
                Text(stringResource(R.string.palette), color = Color.White, fontSize = 12.sp)
                Slider(
                    value = p.intensity,
                    onValueChange = { vm.changeStyle(p.copy(intensity = it)) },
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = CameraYellow, inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
                )
                Row {
                    Text(
                        stringResource(R.string.reset),
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.clickable { vm.changeStyle(StyleParameters(p.style)) }.padding(6.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        stringResource(R.string.done),
                        color = CameraYellow,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onDone() }.padding(6.dp),
                    )
                }
            }
        }
    }
}

/** Tone (vertical) and colour (horizontal) pad of Photographic Styles. */
@Composable
private fun StylePad(p: StyleParameters, onChange: (Float, Float) -> Unit) {
    Box(
        Modifier
            .size(96.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(p.style.swatch.map { it.copy(alpha = 0.5f) }))
            .pointerInput(p.style) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val w = this.size.width.toFloat()
                    val h = this.size.height.toFloat()
                    val c = (change.position.x / w * 2 - 1).coerceIn(-1f, 1f)
                    val t = -(change.position.y / h * 2 - 1).coerceIn(-1f, 1f)
                    onChange(t, c)
                }
            },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val step = this.size.width / 4
            for (i in 1..3) {
                drawLine(Color.White.copy(alpha = 0.25f), Offset(step * i, 0f), Offset(step * i, this.size.height), 1f)
                drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, step * i), Offset(this.size.width, step * i), 1f)
            }
            val x = (p.color + 1) / 2 * this.size.width
            val y = (1 - (p.tone + 1) / 2) * this.size.height
            drawCircle(Color.White, 7.dp.toPx(), Offset(x, y))
            drawCircle(Color.Black.copy(alpha = 0.3f), 7.dp.toPx(), Offset(x, y), style = Stroke(1.dp.toPx()))
        }
    }
}

// MARK: Pro (manual) controls

private enum class ProParam { ISO, SHUTTER, WB, FOCUS }

@Composable
fun ProPanel(vm: CameraViewModel, onDone: () -> Unit, modifier: Modifier = Modifier) {
    var param by remember { mutableStateOf(ProParam.ISO) }
    val m = vm.manual
    val f = vm.facts
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .glass(RoundedCornerShape(30.dp))
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (p in ProParam.entries) {
                val isAuto = when (p) {
                    ProParam.ISO -> m.iso == null
                    ProParam.SHUTTER -> m.exposureNs == null
                    ProParam.WB -> m.whiteBalanceK == null
                    ProParam.FOCUS -> m.focusDiopters == null
                }
                val label = when (p) {
                    ProParam.ISO -> "ISO"
                    ProParam.SHUTTER -> "S"
                    ProParam.WB -> "WB"
                    ProParam.FOCUS -> "MF"
                }
                Column(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (p == param) Color.White.copy(alpha = 0.2f) else Color.Transparent)
                        .clickable { param = p }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(label, color = if (isAuto) Color.White else CameraYellow, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(if (isAuto) stringResource(R.string.auto) else proValue(p, m), color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.auto).uppercase(),
                color = Color.Black,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(CameraYellow, RoundedCornerShape(6.dp))
                    .clickable {
                        Haptics.tap()
                        vm.changeManual(
                            when (param) {
                                ProParam.ISO -> m.copy(iso = null)
                                ProParam.SHUTTER -> m.copy(exposureNs = null)
                                ProParam.WB -> m.copy(whiteBalanceK = null)
                                ProParam.FOCUS -> m.copy(focusDiopters = null)
                            }
                        )
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        val monitor = vm.controller.monitor
        when (param) {
            ProParam.ISO -> {
                val lo = log2(f.isoRange.first.toFloat().coerceAtLeast(25f))
                val hi = log2(f.isoRange.last.toFloat().coerceAtLeast(50f))
                val cur = log2((m.iso ?: monitor.iso.coerceAtLeast(50)).toFloat()).coerceIn(lo, hi)
                RulerDial(
                    value = cur, range = lo..hi, label = "ISO ${2f.pow(cur).roundToInt()}",
                    pointsPerUnit = 50f, minorStep = 1f / 3f,
                    majorMarks = listOf(100f, 200f, 400f, 800f, 1600f, 3200f, 6400f).map { log2(it) }.filter { it in lo..hi },
                    markLabel = { v -> "${2f.pow(v).roundToInt()}" },
                    onChange = { vm.changeManual(m.copy(iso = 2f.pow(it).roundToInt())) },
                )
            }
            ProParam.SHUTTER -> {
                val lo = log2(f.exposureTimeRangeNs.first.toFloat().coerceAtLeast(10_000f))
                val hi = log2(f.exposureTimeRangeNs.last.toFloat().coerceAtMost(1_000_000_000f))
                val cur = log2((m.exposureNs ?: monitor.exposureNs.coerceAtLeast(1_000_000L)).toFloat()).coerceIn(lo, hi)
                RulerDial(
                    value = cur, range = lo..hi, label = shutterLabel(2f.pow(cur).roundToLong()),
                    pointsPerUnit = 40f, minorStep = 1f / 3f,
                    majorMarks = listOf(1e9f / 4000, 1e9f / 1000, 1e9f / 250, 1e9f / 60, 1e9f / 15, 1e9f / 4, 1e9f).map { log2(it) }.filter { it in lo..hi },
                    markLabel = { v -> shutterLabel(2f.pow(v).roundToLong()) },
                    onChange = { vm.changeManual(m.copy(exposureNs = 2f.pow(it).roundToLong())) },
                )
            }
            ProParam.WB -> {
                val cur = (m.whiteBalanceK ?: 5500).toFloat()
                RulerDial(
                    value = cur / 1000f, range = 2f..10f, label = "${(cur / 100).roundToInt() * 100} K",
                    pointsPerUnit = 50f, minorStep = 0.1f,
                    majorMarks = listOf(3f, 4f, 5f, 6f, 7f, 8f, 9f),
                    markLabel = { v -> "${v.roundToInt()}K" },
                    onChange = { vm.changeManual(m.copy(whiteBalanceK = (it * 1000).roundToInt())) },
                )
            }
            ProParam.FOCUS -> {
                val maxD = f.minFocusDistance.coerceAtLeast(0.1f)
                val cur = (m.focusDiopters ?: 0f).coerceIn(0f, maxD)
                RulerDial(
                    value = cur, range = 0f..maxD, label = focusLabel(cur),
                    pointsPerUnit = 300f / maxD, minorStep = maxD / 40f,
                    majorMarks = listOf(0f, maxD / 4, maxD / 2, maxD),
                    markLabel = { v -> focusLabel(v) },
                    onChange = { vm.changeManual(m.copy(focusDiopters = it)) },
                )
            }
        }
        Text(
            stringResource(R.string.done),
            color = CameraYellow,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.End).clickable { onDone() }.padding(6.dp),
        )
    }
}

private fun proValue(p: ProParam, m: CameraController.Manual): String = when (p) {
    ProParam.ISO -> "${m.iso}"
    ProParam.SHUTTER -> shutterLabel(m.exposureNs ?: 0L)
    ProParam.WB -> "${m.whiteBalanceK}K"
    ProParam.FOCUS -> focusLabel(m.focusDiopters ?: 0f)
}

fun shutterLabel(ns: Long): String {
    if (ns <= 0) return "—"
    val seconds = ns / 1e9
    return if (seconds >= 0.5) "%.1f\"".format(seconds) else "1/${(1 / seconds).roundToInt()}"
}

fun focusLabel(diopters: Float): String = if (diopters < 0.05f) "∞" else {
    val m = 1f / diopters
    if (m >= 1f) "%.1fm".format(m) else "${(m * 100).roundToInt()}cm"
}

@Suppress("unused")
private fun lnSafe(v: Float) = ln(v.coerceAtLeast(1e-6f))

@Composable
fun ScreenFlashOverlay(visible: Boolean, modifier: Modifier = Modifier) {
    if (visible) Box(modifier.background(Color(0xFFFFF8E7)))
}
