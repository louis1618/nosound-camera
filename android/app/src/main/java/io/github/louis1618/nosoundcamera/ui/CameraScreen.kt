package io.github.louis1618.nosoundcamera.ui

import android.app.Activity
import io.github.louis1618.nosoundcamera.scan.DocumentOverlay
import io.github.louis1618.nosoundcamera.scan.ScanBar
import io.github.louis1618.nosoundcamera.scan.ScanLayers
import android.graphics.Paint
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.louis1618.nosoundcamera.CameraViewModel
import io.github.louis1618.nosoundcamera.QuickTake
import io.github.louis1618.nosoundcamera.R
import io.github.louis1618.nosoundcamera.camera.AspectRatio
import io.github.louis1618.nosoundcamera.camera.CameraMode
import io.github.louis1618.nosoundcamera.camera.PortraitLighting
import io.github.louis1618.nosoundcamera.camera.SavedMedia
import io.github.louis1618.nosoundcamera.camera.StyleParameters
import io.github.louis1618.nosoundcamera.camera.StyleRenderer
import io.github.louis1618.nosoundcamera.camera.PhotoStyle
import kotlin.math.abs
import kotlinx.coroutines.delay

private enum class Gesture { TAP, LONG, HORIZONTAL, VERTICAL, PINCH }

@Composable
fun CameraScreen(vm: CameraViewModel, uiArg: String?, onOpenMedia: (SavedMedia?) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val backdrop = rememberLayerBackdrop()
    var panel by remember {
        mutableStateOf(
            when (uiArg) {
                "controls" -> Panel.CONTROLS
                "styles" -> Panel.STYLES
                "pro" -> Panel.PRO
                else -> Panel.NONE
            }
        )
    }
    var dial by remember { mutableStateOf(if (uiArg == "exposure") ActiveDial.EXPOSURE else ActiveDial.NONE) }
    // Test hooks for the document scanner (an emulator camera sees no paper).
    LaunchedEffect(uiArg) {
        suspend fun awaitScanPages(n: Int) {
            repeat(360) {
                if (vm.scan.pages.size >= n && vm.scan.pages.all { it.result != null }) return
                delay(500)
            }
        }
        when (uiArg) {
            "livetext-demo" -> {
                delay(3000)
                vm.liveTextDemo()
            }
            "scan-adjust" -> {
                delay(2500)
                vm.scan.addDemoPage(manual = true)
            }
            "scan-review" -> {
                delay(2500)
                vm.scan.addDemoPage(manual = false, variant = 0)
                vm.scan.addDemoPage(manual = false, variant = 1)
                awaitScanPages(2)
                vm.scan.reviewing = true
            }
            "scan-save" -> {
                delay(2500)
                vm.scan.addDemoPage(manual = false, variant = 0)
                vm.scan.addDemoPage(manual = false, variant = 1)
                awaitScanPages(2)
                vm.scan.showSave = true
                android.util.Log.i("Scanner", "test: save sheet shown")
                delay(5000)
                vm.scan.saveImages()
                // The PDF through the sheet's button, as a finger would press it.
                vm.scan.pressPdf++
            }
        }
    }
    var showSettings by remember { mutableStateOf(uiArg == "settings") }

    val previewView = remember {
        PreviewView(context).apply {
            // TextureView, so the glass controls can sample (blur and refract) the image.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    DisposableEffect(previewView, lifecycleOwner) {
        vm.controller.surfaceProvider = previewView.surfaceProvider
        vm.previewSnapshot = { previewView.bitmap }
        val observer = Observer<PreviewView.StreamState> { state ->
            if (state == PreviewView.StreamState.STREAMING) vm.onPreviewStreaming()
        }
        previewView.previewStreamState.observe(lifecycleOwner, observer)
        onDispose {
            previewView.previewStreamState.removeObserver(observer)
            vm.previewSnapshot = null
        }
    }

    // Photographic Style (and mono Portrait Lighting) applied to the live preview layer.
    val monoLighting = vm.mode == CameraMode.PORTRAIT && (vm.lighting == PortraitLighting.STAGE_MONO || vm.lighting == PortraitLighting.HIGH_KEY_MONO)
    val previewStyle = when {
        monoLighting -> StyleParameters(PhotoStyle.MUTED_BW)
        vm.mode.isStill || vm.mode == CameraMode.PANO -> vm.style
        else -> StyleParameters()
    }
    LaunchedEffect(previewStyle) {
        val filter = StyleRenderer.filter(previewStyle)
        if (filter != null) {
            previewView.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = filter })
        } else {
            previewView.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    // Front "flash": a bright screen at full brightness.
    val activity = context as? Activity
    DisposableEffect(vm.screenFlash) {
        val window = activity?.window
        val previous = window?.attributes?.screenBrightness
        if (vm.screenFlash && window != null) {
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
        }
        onDispose {
            if (window != null && previous != null) window.attributes = window.attributes.apply { screenBrightness = previous }
        }
    }

    BackHandler(enabled = !showSettings && (panel != Panel.NONE || dial != ActiveDial.NONE)) {
        if (panel != Panel.NONE) panel = Panel.NONE else dial = ActiveDial.NONE
    }

    CompositionLocalProvider(
        LocalBackdrop provides backdrop,
        LocalDeviceOrientation provides vm.motion.orientation,
    ) {
      GlassOverlayHost {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val insets = WindowInsets.systemBars.asPaddingValues()
            val topInset = insets.calculateTopPadding()
            val bottomInset = insets.calculateBottomPadding()
            val w = maxWidth
            val h = maxHeight
            LaunchedEffect(w, h) { if (h.value > 0f) vm.screenAspect = w.value / h.value }
            val full = vm.mode.isStill && vm.aspect == AspectRatio.FULL && vm.quickTake == QuickTake.NONE
            val wide = vm.mode.usesWidePreview || vm.quickTake != QuickTake.NONE ||
                (vm.mode.isStill && vm.aspect == AspectRatio.RATIO_16_9)
            val frameTop = topInset + 56.dp
            val targetHeight: Dp = when {
                full -> h
                wide -> w * 16f / 9f
                vm.mode.isStill && vm.aspect == AspectRatio.RATIO_1_1 -> w
                else -> w * 4f / 3f
            }
            val targetTop: Dp = when {
                full -> 0.dp
                wide -> if (topInset + targetHeight <= h) topInset else max(0.dp, (h - targetHeight) / 2)
                vm.mode.isStill && vm.aspect == AspectRatio.RATIO_1_1 -> frameTop + (w * 4f / 3f - w) / 2
                else -> min(frameTop, max(0.dp, h - bottomInset - 200.dp - targetHeight))
            }
            val vfHeight by animateDpAsState(targetHeight, spring(dampingRatio = 0.9f, stiffness = 400f), label = "vfH")
            val vfTop by animateDpAsState(targetTop, spring(dampingRatio = 0.9f, stiffness = 400f), label = "vfTop")
            val streamAspect = if (vm.mode.usesWidePreview) 9f / 16f else 3f / 4f

            // MARK: viewfinder
            // The whole screen (black around the preview) is what glass samples, so sheets and
            // panels that extend past the viewfinder stay opaque instead of showing the chrome.
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(Color.Black)) {
                Box(
                    Modifier
                        .offset(y = vfTop)
                        .width(w)
                        .height(vfHeight)
                        .clipToBounds(),
                ) {
                    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                    val overlay = vm.portraitOverlay
                    if (vm.mode == CameraMode.PORTRAIT && overlay != null) {
                        Image(
                            overlay,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { scaleX = if (vm.front) -1f else 1f },
                        )
                    }
                }
            }
            Box(
                Modifier
                    .offset(y = vfTop)
                    .width(w)
                    .height(vfHeight)
                    .clipToBounds(),
            ) {
                val snapshot = vm.switchSnapshot
                if (vm.switching && snapshot != null) {
                    Image(
                        snapshot,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().blur(28.dp),
                    )
                }
                if (vm.cameraError) {
                    Text(
                        stringResource(R.string.camera_unavailable),
                        color = Color.White,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                }

                ViewfinderGestures(vm, previewView, onSwipeUp = { panel = Panel.CONTROLS }, onSwipeDown = { panel = Panel.NONE; dial = ActiveDial.NONE })

                if (vm.settings.showGrid) GridOverlay()
                if (vm.settings.showLevel && !vm.isRecording) LevelOverlay(vm.motion.roll, vm.motion.isFlat, vm.motion.flatX, vm.motion.flatY)
                if (vm.faces.isNotEmpty() && vm.focus == null) FaceBoxes(vm.faces, streamAspect)
                vm.focus?.let { f -> FocusSquare(f, vm.exposureBias) }
                if (vm.focus?.locked == true) LockBadge(Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
                if (vm.mode == CameraMode.PORTRAIT) {
                    PortraitHint(vm.portraitActive, stringResource(vm.lighting.title), Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
                }
                if (vm.mode == CameraMode.SCAN) DocumentOverlay(vm.scan, streamAspect)
                if (vm.mode == CameraMode.PHOTO || vm.mode == CameraMode.VIDEO || vm.mode == CameraMode.PORTRAIT) {
                    // Keep the chip and Live Text button clear of the controls when the preview runs under them.
                    val covered = max(0.dp, vfTop + vfHeight - (h - bottomInset - 230.dp))
                    ViewfinderReadings(vm, Modifier.padding(bottom = covered))
                }
                if (vm.mode == CameraMode.PANO) {
                    PanoramaGuide(vm.panoRunning, vm.panoProgress, vm.panoPreview, vm.panoDirection)
                }
                if (vm.countdown > 0) CountdownOverlay(vm.countdown)
                if (vm.nightProgress != null) {
                    Text(
                        stringResource(R.string.hold_still),
                        color = CameraYellow,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.Center).upright(),
                    )
                }
                BlinkOverlay(vm.blinkTick, Modifier.fillMaxSize())
                vm.toast?.let { ToastBubble(it, Modifier.align(Alignment.TopCenter).padding(top = 48.dp)) }
            }

            // MARK: chrome
            TopBar(vm, dial, onDial = { dial = it; panel = Panel.NONE }, modifier = Modifier.offset(y = topInset))

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = bottomInset + 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AnimatedContent(
                    targetState = Triple(panel, dial, vm.mode),
                    transitionSpec = {
                        (fadeIn(tween(200)) + slideInVertically { it / 4 }) togetherWith (fadeOut(tween(150)) + slideOutVertically { it / 4 })
                    },
                    label = "panels",
                ) { (p, d, mode) ->
                    when {
                        p == Panel.CONTROLS -> ControlsPanel(
                            vm,
                            onDial = { dial = it; panel = Panel.NONE },
                            onPanel = { panel = it },
                            onSettings = { panel = Panel.NONE; showSettings = true },
                        )
                        p == Panel.STYLES -> StylesPanel(vm, onDone = { panel = Panel.NONE })
                        p == Panel.PRO -> ProPanel(vm, onDone = { panel = Panel.NONE })
                        d != ActiveDial.NONE -> DialPanel(vm, d, onClose = { dial = ActiveDial.NONE })
                        mode == CameraMode.PORTRAIT -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ZoomControl(vm)
                            Spacer(Modifier.height(10.dp))
                            LightingPicker(vm)
                        }
                        mode == CameraMode.PANO -> Spacer(Modifier.height(44.dp))
                        mode == CameraMode.SCAN -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ZoomControl(vm)
                            Spacer(Modifier.height(10.dp))
                            ScanBar(vm.scan)
                        }
                        else -> ZoomControl(vm)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(44.dp)) {
                    // Fades out while recording, like the iPhone (a plain alpha: AnimatedVisibility
                    // would resolve to the enclosing Column's scoped overload here).
                    val switcherAlpha by animateFloatAsState(
                        if (!vm.isRecording && !vm.panoRunning) 1f else 0f, tween(220), label = "switcher",
                    )
                    if (switcherAlpha > 0.01f) {
                        ModeSwitcher(
                            vm,
                            Modifier
                                .align(Alignment.Center)
                                .graphicsLayer { alpha = switcherAlpha }
                                .width(min(w - 120.dp, 280.dp)),
                        )
                    }
                    if (!vm.isRecording && !vm.panoRunning) {
                        ControlsButton(
                            open = panel == Panel.CONTROLS,
                            onClick = { panel = if (panel == Panel.CONTROLS) Panel.NONE else Panel.CONTROLS; dial = ActiveDial.NONE },
                            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                ShutterRow(vm, onOpenLast = { onOpenMedia(vm.lastSaved) })
            }

            ScreenFlashOverlay(vm.screenFlash, Modifier.fillMaxSize())

            SettingsSheet(vm, visible = showSettings, onClose = {
                showSettings = false
                vm.onSettingsChanged()
            })
            ScanLayers(vm.scan)
            LiveTextScreen(vm)
        }
      }
    }
}

/**
 * Viewfinder gestures, like Camera: tap to focus, press and hold for AE/AF Lock, drag the sun
 * vertically for exposure, swipe sideways to change mode, swipe up for controls, pinch to zoom.
 */
@Composable
private fun ViewfinderGestures(vm: CameraViewModel, previewView: PreviewView, onSwipeUp: () -> Unit, onSwipeDown: () -> Unit) {
    val density = LocalDensity.current
    val swipeThreshold = with(density) { 50.dp.toPx() }
    val evPerPx = 1f / with(density) { 140.dp.toPx() }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(vm) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    vm.noteViewfinderTouch()
                    var kind: Gesture? = null
                    val decided = withTimeoutOrNull(500L) {
                        while (kind == null) {
                            val ev = awaitPointerEvent()
                            if (ev.changes.count { it.pressed } >= 2) { kind = Gesture.PINCH; break }
                            val c = ev.changes.firstOrNull { it.id == down.id }
                            if (c == null || !c.pressed) { kind = Gesture.TAP; break }
                            val d = c.position - down.position
                            if (d.getDistance() > viewConfiguration.touchSlop) {
                                kind = if (abs(d.x) > abs(d.y)) Gesture.HORIZONTAL else Gesture.VERTICAL
                            }
                        }
                        true
                    }
                    if (decided == null) kind = Gesture.LONG

                    // A second finger at any point turns the gesture into a pinch.
                    suspend fun AwaitPointerEventScope.pinch() {
                        vm.beginZoomInteraction()
                        var lastDistance = 0f
                        do {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                val dist = (pressed[0].position - pressed[1].position).getDistance()
                                if (lastDistance > 0f && dist > 0f) vm.zoomTo(vm.zoom * dist / lastDistance)
                                lastDistance = dist
                            } else {
                                lastDistance = 0f
                            }
                            ev.changes.forEach { it.consume() }
                        } while (ev.changes.any { it.pressed })
                        vm.endZoomInteraction()
                    }

                    when (kind) {
                        Gesture.TAP -> vm.tapFocus(down.position, previewView.meteringPointFactory)
                        Gesture.LONG -> {
                            vm.lockFocus(down.position, previewView.meteringPointFactory)
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.count { it.pressed } >= 2) { pinch(); break }
                                if (ev.changes.none { it.pressed }) break
                            }
                        }
                        Gesture.HORIZONTAL -> {
                            var last = down.position
                            var pinched = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.count { it.pressed } >= 2) { pinch(); pinched = true; break }
                                val c = ev.changes.firstOrNull { it.id == down.id }
                                if (c != null) {
                                    last = c.position
                                    c.consume()
                                }
                                if (ev.changes.none { it.pressed }) break
                            }
                            val dx = last.x - down.position.x
                            if (!pinched && abs(dx) > swipeThreshold) vm.stepMode(if (dx < 0) 1 else -1)
                        }
                        Gesture.VERTICAL -> {
                            val adjustExposure = vm.focus != null
                            val startEv = vm.exposureBias
                            var last = down.position
                            var pinched = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.count { it.pressed } >= 2) { pinch(); pinched = true; break }
                                val c = ev.changes.firstOrNull { it.id == down.id }
                                if (c != null) {
                                    last = c.position
                                    c.consume()
                                    if (adjustExposure) vm.setExposure(startEv - (c.position.y - down.position.y) * evPerPx)
                                }
                                if (ev.changes.none { it.pressed }) break
                            }
                            if (!adjustExposure && !pinched) {
                                val dy = last.y - down.position.y
                                if (dy < -swipeThreshold) onSwipeUp() else if (dy > swipeThreshold) onSwipeDown()
                            }
                        }
                        Gesture.PINCH, null -> pinch()
                    }
                }
            },
    )
}

@Suppress("unused")
private val Zero = Offset.Zero
