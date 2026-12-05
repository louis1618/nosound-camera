package io.github.louis1618.nosoundcamera

import android.app.Application
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPointFactory
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import io.github.louis1618.nosoundcamera.camera.AspectRatio
import io.github.louis1618.nosoundcamera.camera.CameraController
import io.github.louis1618.nosoundcamera.camera.CameraFacts
import io.github.louis1618.nosoundcamera.camera.CameraMode
import io.github.louis1618.nosoundcamera.camera.CameraSettings
import io.github.louis1618.nosoundcamera.camera.FlashSetting
import io.github.louis1618.nosoundcamera.camera.FrameMerger
import io.github.louis1618.nosoundcamera.camera.FrameStillEngine
import io.github.louis1618.nosoundcamera.camera.ImageOps
import io.github.louis1618.nosoundcamera.camera.Lens
import io.github.louis1618.nosoundcamera.camera.BitmapPanoCanvas
import io.github.louis1618.nosoundcamera.camera.PanoMotion
import io.github.louis1618.nosoundcamera.camera.YuvPanoFrame
import io.github.louis1618.nosoundcamera.camera.MediaSaver
import io.github.louis1618.nosoundcamera.camera.NightSetting
import io.github.louis1618.nosoundcamera.camera.PanoDirection
import io.github.louis1618.nosoundcamera.camera.PanoProgress
import io.github.louis1618.nosoundcamera.camera.PanoramaStitcher
import io.github.louis1618.nosoundcamera.camera.PhotoMetadata
import io.github.louis1618.nosoundcamera.camera.PhotoStyle
import io.github.louis1618.nosoundcamera.camera.PortraitLighting
import io.github.louis1618.nosoundcamera.camera.PortraitProcessor
import io.github.louis1618.nosoundcamera.camera.SavedMedia
import io.github.louis1618.nosoundcamera.camera.SilentPolicy
import io.github.louis1618.nosoundcamera.camera.StillEngineKind
import io.github.louis1618.nosoundcamera.camera.StyleParameters
import io.github.louis1618.nosoundcamera.camera.StyleRenderer
import io.github.louis1618.nosoundcamera.camera.TimeLapseEncoder
import io.github.louis1618.nosoundcamera.camera.TimerSetting
import io.github.louis1618.nosoundcamera.camera.VideoQuality
import io.github.louis1618.nosoundcamera.camera.DetectedCode
import io.github.louis1618.nosoundcamera.camera.LiveTextFrame
import io.github.louis1618.nosoundcamera.camera.ViewfinderReader
import io.github.louis1618.nosoundcamera.scan.ScanSession
import io.github.louis1618.nosoundcamera.util.DeviceMotion
import io.github.louis1618.nosoundcamera.util.Haptics
import io.github.louis1618.nosoundcamera.util.LocationTracker
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class QuickTake { NONE, HOLDING, LOCKED }

data class FocusIndicator(val position: Offset, val locked: Boolean, val id: Long = System.nanoTime())

/** What the photo looked like at the moment the shutter was pressed. */
private data class CaptureSnapshot(
    val date: Long,
    val front: Boolean,
    val mirror: Boolean,
    val aspect: AspectRatio,
    /** Portrait width/height of the photo. */
    val ratio: Float,
    val style: StyleParameters,
    val portrait: Boolean,
    val aperture: Float,
    val lighting: PortraitLighting,
    val night: Boolean,
    val nightSeconds: Int,
    val flash: Boolean,
    val burst: Boolean,
)

/**
 * The camera's state and behaviour (the Android counterpart of the iOS CameraModel). All state
 * is Compose state; heavy work runs on the analysis thread or Dispatchers.Default.
 */
class CameraViewModel(private val app: Application) : AndroidViewModel(app) {
    val settings = CameraSettings(app)
    val controller = CameraController(app)
    val motion = DeviceMotion(app)
    private val locationTracker = LocationTracker(app)
    private val saver = MediaSaver(app)
    private val frameEngine = FrameStillEngine()
    private val portrait by lazy { PortraitProcessor() }
    private val frameMutex = Mutex()
    val systemEngineAllowed = SilentPolicy.systemEngineAllowed(app)

    // Session
    var mode by mutableStateOf(CameraMode.PHOTO); private set
    var front by mutableStateOf(false); private set
    var facts by mutableStateOf(CameraFacts()); private set
    var engine by mutableStateOf(StillEngineKind.FRAME); private set
    var cameraError by mutableStateOf(false); private set
    var switching by mutableStateOf(false); private set
    var switchSnapshot by mutableStateOf<ImageBitmap?>(null); private set
    var isSecure = false

    // Controls
    var zoom by mutableFloatStateOf(1f); private set
    var exposureBias by mutableFloatStateOf(0f); private set
    var flash by mutableStateOf(FlashSetting.OFF); private set
    var livePhoto by mutableStateOf(true); private set
    var nightSetting by mutableStateOf(NightSetting.AUTO); private set
    var lowLight by mutableStateOf(false); private set
    var nightSecondsAvailable by mutableIntStateOf(3); private set
    var nightSeconds by mutableIntStateOf(0); private set
    var aspect by mutableStateOf(AspectRatio.RATIO_4_3); private set
    var timer by mutableStateOf(TimerSetting.OFF); private set
    var style by mutableStateOf(StyleParameters()); private set
    var lighting by mutableStateOf(PortraitLighting.NATURAL); private set
    var portraitAperture by mutableFloatStateOf(2.8f); private set
    var manual by mutableStateOf(CameraController.Manual()); private set
    var panoDirection by mutableStateOf(PanoDirection.LEFT_TO_RIGHT); private set

    /** Width/height of the screen, for the Full aspect ratio (set by the UI). */
    var screenAspect by mutableFloatStateOf(9f / 19.5f)

    // Lenses: zoom is "virtual" (1× = main lens) and may span separate ultra-wide/tele cameras.
    var lenses by mutableStateOf<List<Lens>>(emptyList()); private set
    var activeLensId by mutableStateOf<String?>(null); private set
    /** True while the user pinches or drags the zoom (the dial is shown). */
    var zoomInteracting by mutableStateOf(false); private set

    // Live feedback
    var portraitOverlay by mutableStateOf<ImageBitmap?>(null); private set
    var portraitActive by mutableStateOf(false); private set
    var faces by mutableStateOf<List<RectF>>(emptyList()); private set
    var focus by mutableStateOf<FocusIndicator?>(null); private set
    var toast by mutableStateOf<String?>(null); private set
    var countdown by mutableIntStateOf(0); private set
    var isRecording by mutableStateOf(false); private set
    var isPaused by mutableStateOf(false); private set
    var recordingSeconds by mutableIntStateOf(0); private set
    var quickTake by mutableStateOf(QuickTake.NONE); private set
    var burstCount by mutableIntStateOf(0); private set
    var blinkTick by mutableIntStateOf(0); private set
    var screenFlash by mutableStateOf(false); private set
    var nightProgress by mutableStateOf<Float?>(null); private set
    var pendingCaptures by mutableIntStateOf(0); private set
    var panoRunning by mutableStateOf(false); private set
    var panoProgress by mutableStateOf<PanoProgress?>(null); private set
    var panoPreview by mutableStateOf<ImageBitmap?>(null); private set
    var thumbnail by mutableStateOf<ImageBitmap?>(null); private set
    var lastSaved by mutableStateOf<SavedMedia?>(null); private set
    /** Items captured since launch (all the lock-screen camera may show, like on iPhone). */
    val sessionMedia = androidx.compose.runtime.mutableStateListOf<SavedMedia>()

    /** Supplied by the UI: a bitmap of what the viewfinder shows right now. */
    var previewSnapshot: (() -> Bitmap?)? = null

    private var owner: LifecycleOwner? = null
    private var started = false

    val nightActive: Boolean
        get() = mode == CameraMode.PHOTO && nightSetting == NightSetting.AUTO && lowLight && flash != FlashSetting.ON && !front
    /** Whether the current binding has the clip stream Live Photos need. */
    var liveSupported by mutableStateOf(false); private set
    val liveActive: Boolean
        get() = mode == CameraMode.PHOTO && livePhoto && liveSupported && !nightActive
    val flashAvailable: Boolean get() = facts.hasFlash || front
    val effectiveNightSeconds: Int get() = if (nightSeconds > 0) nightSeconds else defaultNightSeconds()

    /** The quality actually recorded: the chosen one, or the best this camera offers below it. */
    val effectiveVideoQuality: VideoQuality
        get() {
            val available = facts.videoQualities
            if (available.isEmpty() || settings.videoQuality in available) return settings.videoQuality
            return available.firstOrNull { it.ordinal >= settings.videoQuality.ordinal } ?: available.first()
        }

    /** The frame rate actually recorded (same fallback rule as the quality). */
    val effectiveVideoFps: Int
        get() = settings.videoFps.takeIf { it in facts.frameRates }
            ?: facts.frameRates.filter { it <= settings.videoFps }.maxOrNull()
            ?: facts.frameRates.minOrNull() ?: 30

    private val lensSwitchingAllowed: Boolean
        get() = !front && mode != CameraMode.PANO && mode != CameraMode.SLOMO && lenses.size > 1

    private val activeLens: Lens?
        get() = lenses.firstOrNull { it.cameraId == activeLensId }

    private val activeRatio: Float get() = activeLens?.ratio ?: 1f
    private var mainStops: List<Float> = listOf(1f)

    /** Zoom range across every lens this mode can use. */
    val zoomRange: ClosedFloatingPointRange<Float>
        get() = if (lensSwitchingAllowed) {
            lenses.minOf { it.virtualMin }..lenses.maxOf { it.virtualMax }
        } else {
            (facts.minZoom * activeRatio)..(facts.maxZoom * activeRatio)
        }

    /** Lens buttons (0.5×, 1×, 2×, 3×, 5× …) like the iPhone's. */
    val zoomStops: List<Float>
        get() {
            val stops = sortedSetOf<Float>()
            val base = if (activeLensId == null || !lensSwitchingAllowed) facts.zoomStops.map { it * activeRatio } else mainStops
            base.forEach { stops += (it * 10).roundToInt() / 10f }
            if (lensSwitchingAllowed) lenses.forEach { stops += it.ratio }
            val r = zoomRange
            val list = stops.filter { it >= r.start - 0.01f && it <= r.endInclusive + 0.01f }
            return if (list.size > 5) list.take(2) + list.takeLast(3) else list.ifEmpty { listOf(1f) }
        }

    init {
        Haptics.init(app)
        Haptics.enabled = settings.haptics
        restorePreservedSettings()
        motion.onOrientationChanged = { applyRotation() }
        viewModelScope.launch { monitorLoop() }
        viewModelScope.launch { readerLoop() }
        viewModelScope.launch {
            delay(1500)
            reader.prefetch(app)
        }
    }

    private fun restorePreservedSettings() {
        mode = if (settings.preserveMode) settings.lastMode else CameraMode.PHOTO
        livePhoto = if (settings.preserveLivePhoto) settings.livePhoto else true
        if (settings.preserveCreativeControls) {
            style = StyleParameters(PhotoStyle.parse(settings.lastStyle))
            aspect = settings.lastAspect
            flash = settings.lastFlash
        }
        if (settings.preserveExposure) exposureBias = settings.lastExposure
    }

    /** Applies launch arguments (used by CI screenshots and the system camera intents). */
    fun applyLaunchMode(value: String?) {
        CameraMode.parse(value)?.let { mode = it }
    }

    // MARK: lifecycle

    fun start(owner: LifecycleOwner) {
        this.owner = owner
        foreground = true
        motion.start()
        if (settings.locationTags) locationTracker.start()
        viewModelScope.launch {
            try {
                controller.initialize()
                lenses = runCatching { controller.lensCatalog() }.getOrDefault(emptyList())
                activeLensId = null
                started = true
                rebind(blur = false)
                if (!isSecure) refreshThumbnail()
            } catch (e: Exception) {
                Log.e(TAG, "camera init failed", e)
                cameraError = true
            }
        }
    }

    fun stop() {
        foreground = false
        codes = emptyList()
        liveText = null
        motion.stop()
        locationTracker.stop()
        if (isRecording) {
            if (mode == CameraMode.TIMELAPSE) stopTimelapse() else stopRecording()
        }
        if (panoRunning) finishPanorama()
        stopBurst()
    }

    override fun onCleared() {
        reader.close()
        frameEngine.reset()
        controller.release()
        runCatching { portrait.close() }
    }

    private fun rebind(blur: Boolean = true, keepZoom: Boolean = false) {
        val o = owner ?: return
        if (!started) return
        if (blur) {
            switchSnapshot = previewSnapshot?.invoke()?.asImageBitmap()
            switching = true
        }
        frameEngine.reset()
        portraitOverlay = null
        portraitActive = false
        engine = SilentPolicy.choose(settings.enginePreference, app)
        analysisRole = when (mode) {
            CameraMode.PHOTO, CameraMode.PORTRAIT -> if (engine == StillEngineKind.FRAME) AnalysisRole.FRAME_ENGINE else AnalysisRole.PORTRAIT_SMALL
            CameraMode.TIMELAPSE -> AnalysisRole.TIMELAPSE
            CameraMode.PANO -> AnalysisRole.PANO
            CameraMode.SCAN -> if (engine == StillEngineKind.FRAME) AnalysisRole.DOC_FRAME else AnalysisRole.DOC_SMALL
            else -> AnalysisRole.NONE
        }
        if (mode != CameraMode.SCAN) scan.resetLive()
        portraitPreviewEnabled = mode == CameraMode.PORTRAIT
        controller.analyzer = { image -> onAnalysisFrame(image) }
        val cfg = CameraController.Config(
            mode = mode,
            front = front,
            engine = engine,
            rotation = motion.surfaceRotation,
            videoQuality = settings.videoQuality,
            videoFps = settings.videoFps,
            hdrVideo = settings.hdrVideo,
            stabilization = settings.enhancedStabilization,
            slomoFps = settings.slomoFps,
            mirrorFront = settings.mirrorFrontCamera,
            fasterShooting = settings.prioritizeFasterShooting,
            maxResolution = settings.maxResolution,
            cameraId = if (lensSwitchingAllowed) activeLensId else null,
        )
        val ok = controller.bind(o, cfg)
        cameraError = !ok
        facts = controller.facts
        liveSupported = ok && controller.videoCapture != null
        displayRotation = controller.camera?.cameraInfo?.getSensorRotationDegrees(Surface.ROTATION_0) ?: 90
        if (facts.cameraId != null && cfg.cameraId != null && facts.cameraId != cfg.cameraId) activeLensId = null
        if (activeLensId == null && !front) mainStops = facts.zoomStops
        if (!keepZoom) zoom = 1f.coerceIn(zoomRange.start, zoomRange.endInclusive)
        controller.setZoomRatio(zoom / activeRatio)
        applyExposure()
        controller.setManual(manual)
        if (mode == CameraMode.SLOMO && facts.slomoFps == null && ok) showToast(app.getString(R.string.slomo_unsupported))
        if (!blur) switching = false
        // Safety net in case the stream-state callback never arrives.
        viewModelScope.launch {
            delay(1500)
            switching = false
            switchSnapshot = null
        }
    }

    /** Called by the UI once the new preview stream is running. */
    fun onPreviewStreaming() {
        switching = false
        switchSnapshot = null
        // The user may have kept zooming while the lens switched.
        applyZoom(zoom)
    }

    private fun applyRotation() {
        val recordingLocked = isRecording || panoRunning
        if (!recordingLocked) controller.setRotation(motion.surfaceRotation, includeVideo = true)
    }

    // MARK: analysis routing (analysis thread)

    private enum class AnalysisRole { NONE, FRAME_ENGINE, PORTRAIT_SMALL, TIMELAPSE, PANO, DOC_FRAME, DOC_SMALL }

    @Volatile private var analysisRole = AnalysisRole.NONE
    @Volatile private var portraitPreviewEnabled = false
    @Volatile private var displayRotation = 90
    @Volatile private var portraitParams = Pair(2.8f, PortraitLighting.NATURAL)
    private var frameCounter = 0

    private fun onAnalysisFrame(image: ImageProxy) {
        frameCounter++
        when (analysisRole) {
            AnalysisRole.FRAME_ENGINE -> {
                if (portraitPreviewEnabled && frameCounter % 2 == 0) portraitPreview(image)
                frameEngine.onFrame(image)
            }
            AnalysisRole.PORTRAIT_SMALL -> {
                if (portraitPreviewEnabled) portraitPreview(image)
                image.close()
            }
            AnalysisRole.TIMELAPSE -> {
                timelapseFrame(image)
                image.close()
            }
            AnalysisRole.PANO -> panoramaFrame(image)
            AnalysisRole.DOC_FRAME -> {
                documentFrame(image)
                frameEngine.onFrame(image)
            }
            AnalysisRole.DOC_SMALL -> {
                documentFrame(image)
                image.close()
            }
            AnalysisRole.NONE -> image.close()
        }
    }

    // MARK: codes and Live Text

    private val reader = ViewfinderReader()
    private var lastViewfinderTouch = 0L

    /** A finger went down on the viewfinder (focus, exposure, pinch, mode swipe). */
    fun noteViewfinderTouch() {
        lastViewfinderTouch = SystemClock.uptimeMillis()
    }
    private var foreground = false
    /** Codes in view (QR, barcodes); the first one gets the yellow action chip. */
    var codes by mutableStateOf<List<DetectedCode>>(emptyList()); private set
    /** The latest preview frame with readable text; enables the Live Text button. */
    var liveText by mutableStateOf<LiveTextFrame?>(null); private set
    /** The frozen frame shown full screen for selecting and copying text. */
    var liveTextOpen by mutableStateOf<LiveTextFrame?>(null)

    private val readsViewfinder: Boolean
        get() = foreground && started && controller.camera != null && !switching && !cameraError &&
            (mode == CameraMode.PHOTO || mode == CameraMode.VIDEO || mode == CameraMode.PORTRAIT) &&
            !isRecording && quickTake == QuickTake.NONE && countdown == 0 && pendingCaptures == 0 &&
            nightProgress == null && liveTextOpen == null

    /**
     * Reads a small copy of the preview a few times a second for codes and (every other time,
     * when no code is in view) for text, like the iPhone camera. Runs on the main thread only to
     * grab the frame; detection runs in ML Kit's own threads.
     */
    private suspend fun readerLoop() {
        var tick = 0
        var misses = 0
        while (true) {
            delay(600)
            val wantCodes = settings.scanCodes
            val wantText = settings.showDetectedText
            if (!readsViewfinder || (!wantCodes && !wantText)) {
                if (codes.isNotEmpty()) codes = emptyList()
                if (liveText != null && liveTextOpen == null) liveText = null
                continue
            }
            // Grabbing the frame copies the preview on the main thread: not while a finger is on
            // the viewfinder or the zoom moves, so touch and zoom never wait for it.
            if (zoomInteracting || SystemClock.uptimeMillis() - lastViewfinderTouch < 900) continue
            val snap = runCatching { previewSnapshot?.invoke() }.getOrNull() ?: continue
            val small = withContext(Dispatchers.Default) {
                ImageOps.scaled(snap, 720).also { if (it !== snap) snap.recycle() }
            }
            tick++
            val found = if (wantCodes) reader.codes(small) else emptyList()
            if (!readsViewfinder) continue
            // Keep a code through one missed frame so the chip doesn't flicker.
            if (found.isNotEmpty()) {
                misses = 0
                if (codes.isEmpty()) Haptics.tick()
                codes = found
            } else if (++misses >= 2) {
                codes = emptyList()
            }
            if (!wantText) {
                liveText = null
            } else if (found.isEmpty() && tick % 2 == 0) {
                val lines = reader.lines(small)
                if (readsViewfinder) liveText = if (ViewfinderReader.meaningful(lines)) LiveTextFrame(small, lines) else null
            }
        }
    }

    /** Test hook (emulator cameras show no text): Live Text on a rendered sign. */
    fun liveTextDemo() {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.Default) {
                val b = Bitmap.createBitmap(720, 960, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(b)
                c.drawColor(0xFF2B3A4A.toInt())
                val card = android.graphics.Paint().apply { color = 0xFFF5F2EA.toInt() }
                c.drawRoundRect(70f, 220f, 650f, 760f, 24f, 24f, card)
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C1C1C.toInt(); textSize = 46f }
                listOf("무음 카메라", "Silent Camera", "영업시간 09:00 - 18:00", "Tel 02-1234-5678", "www.example.com").forEachIndexed { i, t ->
                    c.drawText(t, 110f, 320f + i * 95f, p)
                }
                b
            }
            val lines = reader.lines(bmp)
            Log.i(TAG, "Live Text demo: ${lines.size} lines: ${lines.joinToString(" | ") { it.text }}")
            liveTextOpen = LiveTextFrame(bmp, lines)
        }
    }

    fun openLiveText() {
        val frame = liveText ?: return
        Haptics.tap()
        liveTextOpen = frame
    }

    // MARK: document scanner

    val scan = ScanSession(app, viewModelScope).also { s ->
        s.onAutoCapture = { scanCapture(manual = false) }
        s.onMessage = { showToast(it) }
    }
    @Volatile private var documentBusy = false

    /** Live page detection on a small upright copy, off the analysis thread; skips frames while busy. */
    private fun documentFrame(image: ImageProxy) {
        if (documentBusy) return
        val small = runCatching { ImageOps.smallUpright(image, 360, displayRotation) }.getOrNull() ?: return
        documentBusy = true
        viewModelScope.launch(Dispatchers.Default) {
            try {
                scan.onFrame(ScanSession.grayOf(small))
            } finally {
                small.recycle()
                documentBusy = false
            }
        }
    }

    /** Takes a page photo (full resolution, no style) and hands it to the scan session. */
    fun scanCapture(manual: Boolean = !scan.autoCapture) {
        if (controller.camera == null || scan.capturing || mode != CameraMode.SCAN) return
        scan.capturing = true
        Haptics.capture()
        blinkTick++
        val torch = flash == FlashSetting.ON && flashAvailable
        viewModelScope.launch {
            try {
                if (torch) {
                    controller.setTorch(true)
                    delay(500)
                }
                val photo = try {
                    when (engine) {
                        StillEngineKind.FRAME -> {
                            // A few merged frames lower noise in shadows; text stays sharp because
                            // frames are aligned before merging.
                            val frames = if (controller.monitor.ev100 > 8f) 1 else 3
                            val raw = frameMutex.withLock { frameEngine.capture(frames, 0f) }
                            withContext(Dispatchers.Default) { ImageOps.orient(raw.bitmap, raw.rotation, false) }
                        }
                        StillEngineKind.SYSTEM -> {
                            val ic = controller.imageCapture ?: throw IllegalStateException("no ImageCapture")
                            ic.flashMode = ImageCapture.FLASH_MODE_OFF
                            val (b, r) = captureBitmap(ic)
                            withContext(Dispatchers.Default) { ImageOps.orient(b, r, false) }
                        }
                    }
                } finally {
                    if (torch) controller.setTorch(false)
                }
                // Focal length over the sensor's long side, times the current zoom (a crop).
                val f = facts
                val zoomRatio = controller.camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
                val focal = if (f.focalLengthMm > 0f && f.sensorWidthMm > 0f) f.focalLengthMm / max(f.sensorWidthMm, f.sensorHeightMm) * zoomRatio else 0f
                scan.addCapture(photo, manual, focal)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                reportFailure(e)
            } finally {
                scan.capturing = false
            }
        }
    }

    private fun portraitPreview(image: ImageProxy) {
        val (aperture, light) = portraitParams
        val small = runCatching { ImageOps.smallUpright(image, 288, displayRotation) }.getOrNull() ?: return
        val result = runCatching { portrait.previewOverlay(small, aperture, light) }.getOrNull()
        small.recycle()
        viewModelScope.launch(Dispatchers.Main) {
            if (!portraitPreviewEnabled) return@launch
            // Like the iPhone, depth is only applied once a person is detected.
            val active = (result?.second ?: 0f) > PortraitProcessor.MIN_COVERAGE
            portraitActive = active
            portraitOverlay = if (active) result?.first?.asImageBitmap() else null
        }
    }

    // MARK: monitor (exposure, faces, Night)

    private suspend fun monitorLoop() {
        while (true) {
            delay(250)
            if (controller.camera == null) continue
            val ev = controller.monitor.ev100
            lowLight = if (lowLight) ev < 4.5f else ev < 3f
            nightSecondsAvailable = when {
                motion.shake < 0.04f -> 10
                ev < 0f -> 3
                ev < 2f -> 2
                else -> 1
            }
            faces = mapFaces()
            if (mode == CameraMode.PHOTO && engine == StillEngineKind.FRAME) controller.setLowLightBoost(nightActive)
        }
    }

    private fun defaultNightSeconds(): Int {
        val ev = controller.monitor.ev100
        return when {
            ev < 0f -> 3
            ev < 2f -> 2
            else -> 1
        }.coerceAtMost(nightSecondsAvailable)
    }

    /** Face rectangles in normalised portrait-preview coordinates. */
    private fun mapFaces(): List<RectF> {
        val list = controller.monitor.faces
        if (list.isEmpty()) return emptyList()
        val active = facts.activeArray
        val z = zoom.coerceAtLeast(1f)
        return list.filter { it.score >= 40 }.map { f ->
            var l = (f.bounds.left - active.left).toFloat() / active.width()
            var t = (f.bounds.top - active.top).toFloat() / active.height()
            var r = (f.bounds.right - active.left).toFloat() / active.width()
            var b = (f.bounds.bottom - active.top).toFloat() / active.height()
            l = (l - 0.5f) * z + 0.5f; r = (r - 0.5f) * z + 0.5f
            t = (t - 0.5f) * z + 0.5f; b = (b - 0.5f) * z + 0.5f
            val rect = when (displayRotation) {
                90 -> RectF(1 - b, l, 1 - t, r)
                180 -> RectF(1 - r, 1 - b, 1 - l, 1 - t)
                270 -> RectF(t, 1 - r, b, 1 - l)
                else -> RectF(l, t, r, b)
            }
            if (front) RectF(1 - rect.right, rect.top, 1 - rect.left, rect.bottom) else rect
        }
    }

    // MARK: settings

    fun selectMode(newMode: CameraMode) {
        if (newMode == mode || isRecording || panoRunning || countdown > 0) return
        Haptics.tick()
        mode = newMode
        settings.lastMode = newMode
        if (newMode == CameraMode.SCAN && front) front = false
        if (newMode != CameraMode.PORTRAIT) portraitOverlay = null
        activeLensId = null
        rebind()
    }

    fun stepMode(delta: Int) {
        val all = CameraMode.entries
        val next = (mode.ordinal + delta).coerceIn(0, all.size - 1)
        selectMode(all[next])
    }

    fun flipCamera() {
        if (isRecording && quickTake == QuickTake.NONE) return
        if (mode == CameraMode.PANO || mode == CameraMode.SCAN || !controller.hasFrontCamera()) return
        Haptics.tap()
        front = !front
        activeLensId = null
        rebind()
    }

    private var zoomAnimation: Job? = null
    private var zoomHideJob: Job? = null

    /** Zoom set by the user (pinch, dial): stops any lens-button animation. */
    fun zoomTo(ratio: Float) {
        zoomAnimation?.cancel()
        applyZoom(ratio)
    }

    private fun applyZoom(ratio: Float) {
        val range = zoomRange
        val v = ratio.coerceIn(range.start, range.endInclusive)
        zoom = v
        if (switching) return
        val target = lensFor(v)
        if (target != null && target.cameraId != activeLensId && !isRecording && lensSwitchingAllowed) {
            activeLensId = target.cameraId
            Haptics.tick()
            rebind(blur = true, keepZoom = true)
            return
        }
        controller.setZoomRatio(v / activeRatio)
    }

    private fun lensFor(v: Float): Lens? {
        if (!lensSwitchingAllowed) return activeLens
        val main = lenses.firstOrNull { it.cameraId == null } ?: return null
        val wide = lenses.firstOrNull { it.ratio < 1f }
        val tele = lenses.lastOrNull { it.ratio > 1f && it.cameraId != null }
        return when {
            wide != null && v < main.virtualMin - 0.005f -> wide
            tele != null && v >= tele.ratio - 0.005f -> tele
            else -> main
        }
    }

    /** Lens button: glides to the stop like the iPhone (jumps when the lens has to change). */
    fun selectStop(stop: Float) {
        Haptics.tap()
        zoomAnimation?.cancel()
        val from = zoom.coerceAtLeast(0.1f)
        if (lensFor(stop)?.cameraId != activeLensId) {
            applyZoom(stop)
            return
        }
        zoomAnimation = viewModelScope.launch {
            val start = System.nanoTime()
            val duration = 260_000_000f
            while (isActive) {
                val t = ((System.nanoTime() - start) / duration).coerceAtMost(1f)
                val e = 1f - (1f - t) * (1f - t) * (1f - t)
                applyZoom(exp(ln(from) + (ln(stop) - ln(from)) * e))
                if (t >= 1f) break
                delay(16)
            }
        }
    }

    /** Pinch or dial drag started: show the zoom dial (One UI style) until shortly after it ends. */
    fun beginZoomInteraction() {
        zoomHideJob?.cancel()
        zoomInteracting = true
    }

    fun endZoomInteraction() {
        zoomHideJob?.cancel()
        zoomHideJob = viewModelScope.launch {
            delay(1800)
            zoomInteracting = false
        }
    }

    fun setExposure(ev: Float) {
        val range = facts.exposureRange
        val step = facts.exposureStep
        if (step <= 0f) return
        exposureBias = ev.coerceIn(range.first * step, range.last * step)
        settings.lastExposure = exposureBias
        applyExposure()
    }

    private fun applyExposure() {
        val step = facts.exposureStep
        if (step > 0f) controller.setExposureIndex((exposureBias / step).roundToInt())
    }

    fun chooseFlash(value: FlashSetting) {
        flash = value
        settings.lastFlash = value
        if (mode.isVideo) controller.setTorch(value == FlashSetting.ON && isRecording)
    }

    fun cycleFlash() {
        Haptics.tap()
        chooseFlash(
            when (flash) {
                FlashSetting.OFF -> if (mode.isVideo) FlashSetting.ON else FlashSetting.AUTO
                FlashSetting.AUTO -> FlashSetting.ON
                FlashSetting.ON -> FlashSetting.OFF
            }
        )
    }

    fun toggleLive() {
        Haptics.tap()
        livePhoto = !livePhoto
        settings.livePhoto = livePhoto
        showToast(app.getString(if (livePhoto) R.string.live_on else R.string.live_off))
    }

    fun setNight(value: NightSetting) {
        nightSetting = value
    }

    fun chooseNightSeconds(seconds: Int) {
        nightSeconds = seconds.coerceIn(0, nightSecondsAvailable)
        if (nightSeconds == 0) nightSetting = NightSetting.OFF else nightSetting = NightSetting.AUTO
    }

    fun changeAspect(value: AspectRatio) {
        Haptics.tap()
        aspect = value
        settings.lastAspect = value
    }

    fun changeTimer(value: TimerSetting) {
        Haptics.tap()
        timer = value
    }

    fun changeStyle(value: StyleParameters) {
        style = value
        settings.lastStyle = value.style.name
    }

    fun changeLighting(value: PortraitLighting) {
        if (value != lighting) Haptics.tick()
        lighting = value
        portraitParams = Pair(portraitAperture, value)
    }

    fun changeAperture(value: Float) {
        portraitAperture = value
        portraitParams = Pair(value, lighting)
    }

    fun changeManual(value: CameraController.Manual) {
        manual = value
        controller.setManual(value)
    }

    fun togglePanoDirection() {
        Haptics.tap()
        panoDirection = if (panoDirection == PanoDirection.LEFT_TO_RIGHT) PanoDirection.RIGHT_TO_LEFT else PanoDirection.LEFT_TO_RIGHT
    }

    /** Library access may have changed: show the newest item of the whole library. */
    fun onPermissionsChanged() {
        if (started && !isSecure) refreshThumbnail()
    }

    fun onSettingsChanged() {
        Haptics.enabled = settings.haptics
        if (settings.locationTags) locationTracker.start() else locationTracker.stop()
        rebind()
    }

    fun showToast(text: String) {
        toast = text
        val shown = text
        viewModelScope.launch {
            delay(1600)
            if (toast == shown) toast = null
        }
    }

    // MARK: focus

    fun tapFocus(position: Offset, factory: MeteringPointFactory) {
        if (mode == CameraMode.PANO && panoRunning) return
        controller.focus(factory.createPoint(position.x, position.y), lock = false)
        focus = FocusIndicator(position, locked = false)
        if (!settings.preserveExposure) {
            exposureBias = 0f
            applyExposure()
        }
        val id = focus?.id
        viewModelScope.launch {
            delay(2200)
            if (focus?.id == id && focus?.locked == false) focus = null
        }
    }

    fun lockFocus(position: Offset, factory: MeteringPointFactory) {
        Haptics.success()
        controller.focus(factory.createPoint(position.x, position.y), lock = true)
        focus = FocusIndicator(position, locked = true)
    }

    fun clearFocusLock() {
        if (focus?.locked == true) {
            controller.resetFocus()
            focus = null
        }
    }

    // MARK: shutter

    private var countdownJob: Job? = null

    fun shutterTapped() {
        when (mode) {
            CameraMode.PHOTO, CameraMode.PORTRAIT -> {
                if (quickTake == QuickTake.LOCKED) { takePhoto(); return }
                withTimer { takePhoto() }
            }
            CameraMode.VIDEO, CameraMode.SLOMO -> if (isRecording) stopRecording() else withTimer { startRecording(quick = false) }
            CameraMode.TIMELAPSE -> if (isRecording) stopTimelapse() else withTimer { startTimelapse() }
            CameraMode.PANO -> if (panoRunning) finishPanorama() else startPanorama()
            CameraMode.SCAN -> scanCapture()
        }
    }

    private fun withTimer(action: () -> Unit) {
        if (countdownJob?.isActive == true) {
            countdownJob?.cancel()
            countdown = 0
            return
        }
        if (timer == TimerSetting.OFF) {
            action()
            return
        }
        countdownJob = viewModelScope.launch {
            for (s in timer.seconds downTo 1) {
                countdown = s
                Haptics.tick()
                delay(1000)
            }
            countdown = 0
            action()
        }
    }

    private fun snapshot(burst: Boolean): CaptureSnapshot = CaptureSnapshot(
        date = System.currentTimeMillis(),
        front = front,
        mirror = front && settings.mirrorFrontCamera,
        aspect = aspect,
        ratio = aspect.portraitRatio(screenAspect),
        style = style,
        portrait = mode == CameraMode.PORTRAIT,
        aperture = portraitAperture,
        lighting = lighting,
        night = nightActive && !burst,
        nightSeconds = effectiveNightSeconds,
        flash = !burst && flashAvailable && when (flash) {
            FlashSetting.ON -> true
            FlashSetting.AUTO -> controller.monitor.ev100 < 5f
            FlashSetting.OFF -> false
        },
        burst = burst,
    )

    fun takePhoto(burst: Boolean = false) {
        if (controller.camera == null || pendingCaptures >= 6 || nightProgress != null) return
        Haptics.capture()
        blinkTick++
        val s = snapshot(burst)
        val live = if (liveActive && !burst && !isRecording) startLiveClip() else null
        pendingCaptures++
        viewModelScope.launch {
            try {
                when (engine) {
                    StillEngineKind.FRAME -> captureWithFrameEngine(s, live)
                    StillEngineKind.SYSTEM -> captureWithSystemEngine(s, live)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                reportFailure(e)
            } finally {
                pendingCaptures--
                nightProgress = null
            }
        }
    }

    /** Logs a failed capture or save and tells the user why, instead of failing silently. */
    private fun reportFailure(e: Throwable) {
        Log.e(TAG, "capture failed", e)
        val reason = when (e) {
            is OutOfMemoryError -> app.getString(R.string.fail_memory)
            is SecurityException -> app.getString(R.string.fail_storage_permission)
            is java.io.IOException -> app.getString(R.string.fail_storage)
            is IllegalStateException -> app.getString(R.string.fail_camera)
            else -> e.javaClass.simpleName
        }
        showToast(app.getString(R.string.capture_failed) + " · " + reason)
    }

    private fun nightFrameCount(seconds: Int): Int = (seconds * 4).coerceIn(4, 16)

    private fun nightBrighten(): Float {
        val ev = controller.monitor.ev100
        return ((3f - ev) / 5f).coerceIn(0.25f, 1f)
    }

    private suspend fun <T> withFlash(s: CaptureSnapshot, block: suspend () -> T): T {
        if (!s.flash) return block()
        if (s.front) {
            screenFlash = true
            delay(450)
            try { return block() } finally { screenFlash = false }
        }
        controller.setTorch(true)
        delay(650)
        try { return block() } finally { controller.setTorch(false) }
    }

    private suspend fun captureWithFrameEngine(s: CaptureSnapshot, live: CompletableDeferred<File?>?) {
        val ev = controller.monitor.ev100
        val frames = when {
            s.night -> nightFrameCount(s.nightSeconds)
            s.burst -> 1
            settings.prioritizeFasterShooting && ev > 7f -> 1
            ev > 9f -> 1
            else -> 3
        }
        val brighten = if (s.night) nightBrighten() else 0f
        if (s.night) nightProgress = 0f
        val raw = withFlash(s) {
            frameMutex.withLock {
                frameEngine.capture(frames, brighten) { p ->
                    if (s.night) viewModelScope.launch(Dispatchers.Main) { if (nightProgress != null) nightProgress = p }
                }
            }
        }
        nightProgress = null
        val liveFile = live?.let { withTimeoutOrNull(LIVE_CLIP_MAX_MS + 3000) { it.await() } }
        finishAndSave(raw.bitmap, raw.rotation, s, liveFile)
    }

    private suspend fun captureWithSystemEngine(s: CaptureSnapshot, live: CompletableDeferred<File?>?) {
        val ic = controller.imageCapture ?: throw IllegalStateException("no ImageCapture")
        ic.flashMode = when {
            s.front || !s.flash -> ImageCapture.FLASH_MODE_OFF
            flash == FlashSetting.ON -> ImageCapture.FLASH_MODE_ON
            else -> ImageCapture.FLASH_MODE_AUTO
        }
        val needsProcessing = s.portrait || s.night || !s.style.isIdentity || s.aspect != AspectRatio.RATIO_4_3 || live != null
        if (!needsProcessing) {
            val uri = if (s.front && s.flash) withFlash(s) { saveDirect(ic, s) } else saveDirect(ic, s)
            onSaved(SavedMedia(uri, false))
            return
        }
        val (bitmap, rotation) = if (s.night) {
            nightProgress = 0f
            val count = (nightFrameCount(s.nightSeconds) / 2).coerceIn(3, 8)
            val (first, rot) = captureBitmap(ic)
            val merger = withContext(Dispatchers.Default) { FrameMerger(first).also { first.recycle() } }
            for (i in 1 until count) {
                val (b, _) = captureBitmap(ic)
                withContext(Dispatchers.Default) { merger.add(b); b.recycle() }
                nightProgress = (i + 1f) / count
            }
            nightProgress = null
            withContext(Dispatchers.Default) { merger.result(nightBrighten()) } to rot
        } else {
            if (s.front && s.flash) withFlash(s) { captureBitmap(ic) } else captureBitmap(ic)
        }
        val liveFile = live?.let { withTimeoutOrNull(LIVE_CLIP_MAX_MS + 3000) { it.await() } }
        finishAndSave(bitmap, rotation, s, liveFile)
    }

    private suspend fun saveDirect(ic: ImageCapture, s: CaptureSnapshot): Uri = suspendCancellableCoroutine { cont ->
        val name = saver.fileName("IMG", s.date) + ".jpg"
        val where = if (settings.locationTags) locationTracker.last else null
        val meta = ImageCapture.Metadata()
        meta.isReversedHorizontal = s.mirror
        if (where != null) meta.location = where
        val options = ImageCapture.OutputFileOptions.Builder(app.contentResolver, saver.imagesCollection, saver.imageValues(name, s.date))
            .setMetadata(meta)
            .build()
        ic.takePicture(options, controller.captureExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                val uri = outputFileResults.savedUri
                if (uri != null) cont.resume(uri) else cont.resumeWithException(IllegalStateException("no uri"))
            }

            override fun onError(exception: ImageCaptureException) {
                cont.resumeWithException(exception)
            }
        })
    }

    private suspend fun captureBitmap(ic: ImageCapture): Pair<Bitmap, Int> = suspendCancellableCoroutine { cont ->
        ic.takePicture(controller.captureExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    cont.resume(image.toBitmap() to image.imageInfo.rotationDegrees)
                } catch (t: Throwable) {
                    cont.resumeWithException(t)
                } finally {
                    image.close()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                cont.resumeWithException(exception)
            }
        })
    }

    /** Orient, crop, portrait, style, encode and save. */
    private suspend fun finishAndSave(raw: Bitmap, rotation: Int, s: CaptureSnapshot, liveFile: File?) {
        val monitor = controller.monitor
        val meta = PhotoMetadata(
            dateMillis = s.date,
            location = if (settings.locationTags) locationTracker.last else null,
            iso = monitor.iso.takeIf { it > 0 },
            exposureNs = monitor.exposureNs.takeIf { it > 0 },
            aperture = monitor.aperture.takeIf { it > 0 },
            focalLength = monitor.focalLength.takeIf { it > 0 },
            frontCamera = s.front,
        )
        val (uri, thumb) = withContext(Dispatchers.Default) {
            var bmp = ImageOps.orient(raw, rotation, s.mirror)
            val ratio = if (bmp.width > bmp.height) 1f / s.ratio else s.ratio
            bmp = ImageOps.cropToAspect(bmp, ratio)
            if (s.portrait) bmp = portrait.render(bmp, s.aperture, s.lighting)
            val styled = StyleRenderer.apply(s.style, bmp)
            if (styled !== bmp) bmp.recycle()
            val saved = saver.saveBitmap(styled, meta, liveFile)
            val small = ImageOps.scaled(styled, 240)
            val thumbCopy = if (small === styled) styled.copy(Bitmap.Config.ARGB_8888, false) else small
            styled.recycle()
            saved to thumbCopy
        }
        lastSaved = SavedMedia(uri, false)
        thumbnail = thumb.asImageBitmap()
        sessionMedia += SavedMedia(uri, false)
    }

    private fun onSaved(media: SavedMedia) {
        lastSaved = media
        sessionMedia += media
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) { saver.thumbnail(media.uri) }
            if (bmp != null) thumbnail = bmp.asImageBitmap()
        }
    }

    private fun refreshThumbnail() {
        viewModelScope.launch {
            val latest = withContext(Dispatchers.IO) { saver.latest() } ?: return@launch
            lastSaved = latest
            val bmp = withContext(Dispatchers.IO) { saver.thumbnail(latest.uri) }
            if (bmp != null) thumbnail = bmp.asImageBitmap()
        }
    }

    // MARK: Live Photo (Motion Photo)

    private var liveRecording: Recording? = null

    private fun startLiveClip(): CompletableDeferred<File?>? {
        if (liveRecording != null || recording != null) return null
        val file = File(app.cacheDir, "live-${System.nanoTime()}.mp4")
        val done = CompletableDeferred<File?>()
        // Stop once ~1.5 s has actually been recorded (the stream can stall while a still is
        // captured), with a hard cap so a stuck stream never blocks the photo.
        var self: Recording? = null
        val rec = controller.startRecording(FileOutputOptions.Builder(file).build(), audio = true) { event ->
            when (event) {
                is VideoRecordEvent.Status ->
                    if (event.recordingStats.recordedDurationNanos >= LIVE_CLIP_NANOS) self?.stop()
                is VideoRecordEvent.Finalize -> {
                    liveRecording = null
                    val ok = !event.hasError() || event.error == VideoRecordEvent.Finalize.ERROR_NONE
                    if (!ok) {
                        Log.w(TAG, "Live clip failed: error ${event.error}", event.cause)
                        file.delete()
                    }
                    done.complete(if (ok && file.exists()) file else null)
                }
                else -> Unit
            }
        } ?: return null
        self = rec
        liveRecording = rec
        viewModelScope.launch {
            delay(LIVE_CLIP_MAX_MS)
            rec.stop()
        }
        return done
    }

    // MARK: burst

    private var burstJob: Job? = null

    fun startBurst() {
        if (mode != CameraMode.PHOTO || burstJob != null) return
        burstCount = 0
        burstJob = viewModelScope.launch {
            while (isActive) {
                if (pendingCaptures < 4) {
                    takePhoto(burst = true)
                    burstCount++
                }
                delay(if (engine == StillEngineKind.FRAME) 100 else 160)
            }
        }
    }

    fun stopBurst() {
        burstJob?.cancel()
        burstJob = null
        viewModelScope.launch {
            delay(600)
            if (burstJob == null) burstCount = 0
        }
    }

    // MARK: video

    private var recording: Recording? = null

    fun startRecording(quick: Boolean) {
        if (recording != null) return
        liveRecording?.stop()
        val options = saver.videoOutputOptions(System.currentTimeMillis(), if (settings.locationTags) locationTracker.last else null)
        if (flash == FlashSetting.ON && facts.hasFlash) controller.setTorch(true)
        val rec = controller.startRecording(options, audio = true) { event -> onRecordEvent(event) }
        if (rec == null) {
            showToast(app.getString(R.string.record_failed))
            controller.setTorch(false)
            quickTake = QuickTake.NONE
            return
        }
        recording = rec
        isRecording = true
        isPaused = false
        recordingSeconds = 0
        if (quick) quickTake = QuickTake.HOLDING
        Haptics.tap()
    }

    private fun onRecordEvent(event: VideoRecordEvent) {
        when (event) {
            is VideoRecordEvent.Status -> recordingSeconds = (event.recordingStats.recordedDurationNanos / 1_000_000_000L).toInt()
            is VideoRecordEvent.Finalize -> {
                recording = null
                isRecording = false
                isPaused = false
                quickTake = QuickTake.NONE
                controller.setTorch(false)
                val uri = event.outputResults.outputUri
                if (uri != Uri.EMPTY) onSaved(SavedMedia(uri, true)) else showToast(app.getString(R.string.record_failed))
            }
            else -> Unit
        }
    }

    fun stopRecording() {
        val rec = recording ?: return
        Haptics.tap()
        rec.stop()
    }

    fun togglePause() {
        val rec = recording ?: return
        Haptics.tap()
        if (isPaused) rec.resume() else rec.pause()
        isPaused = !isPaused
    }

    fun beginQuickTake() {
        if (mode != CameraMode.PHOTO || controller.videoCapture == null || isRecording) return
        startRecording(quick = true)
    }

    fun endQuickTake() {
        if (quickTake == QuickTake.HOLDING) stopRecording()
    }

    fun lockQuickTake() {
        if (quickTake == QuickTake.HOLDING) {
            quickTake = QuickTake.LOCKED
            Haptics.success()
        }
    }

    /** Still photo while recording: the viewfinder frame at screen resolution. */
    fun captureDuringRecording() {
        val bmp = previewSnapshot?.invoke() ?: return
        Haptics.capture()
        blinkTick++
        val s = snapshot(burst = true).copy(mirror = false, aspect = AspectRatio.RATIO_16_9, ratio = bmp.width.toFloat() / bmp.height)
        viewModelScope.launch {
            runCatching { finishAndSave(bmp, 0, s, null) }.onFailure { reportFailure(it) }
        }
    }

    // MARK: time-lapse (encoder lives on the analysis thread)

    private var lapseEncoder: TimeLapseEncoder? = null
    private var lapseFile: File? = null
    private var lapseRequested = false
    private var lapseIntervalNs = 500_000_000L
    private var lapseNextNs = 0L
    private var tickerJob: Job? = null

    private fun timelapseFrame(image: ImageProxy) {
        if (!lapseRequested) return
        val now = System.nanoTime()
        if (now < lapseNextNs) return
        val encoder = lapseEncoder ?: runCatching {
            TimeLapseEncoder(lapseFile!!, image.width, image.height, image.imageInfo.rotationDegrees)
        }.getOrNull()?.also { lapseEncoder = it } ?: return
        runCatching { encoder.append(image) }
        lapseNextNs = now + lapseIntervalNs
        // Keep long recordings short on playback, like Camera's time-lapse.
        if (encoder.frames > 0 && encoder.frames % 600 == 0) lapseIntervalNs *= 2
    }

    fun startTimelapse() {
        if (isRecording) return
        Haptics.tap()
        val file = File(app.cacheDir, "lapse-${System.nanoTime()}.mp4")
        isRecording = true
        recordingSeconds = 0
        val started = System.currentTimeMillis()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                recordingSeconds = ((System.currentTimeMillis() - started) / 1000).toInt()
                delay(250)
            }
        }
        controller.analysisExecutor.execute {
            lapseFile = file
            lapseIntervalNs = 500_000_000L
            lapseNextNs = 0L
            lapseEncoder = null
            lapseRequested = true
        }
    }

    fun stopTimelapse() {
        if (!isRecording) return
        Haptics.tap()
        isRecording = false
        tickerJob?.cancel()
        val date = System.currentTimeMillis()
        controller.analysisExecutor.execute {
            lapseRequested = false
            val encoder = lapseEncoder
            lapseEncoder = null
            val file = lapseFile
            val ok = encoder != null && encoder.frames >= 8 && runCatching { encoder.finish() }.getOrDefault(false)
            if (!ok) runCatching { encoder?.cancel() }
            viewModelScope.launch {
                if (ok && file != null) {
                    val uri = withContext(Dispatchers.IO) { runCatching { saver.saveVideoFile(file, date) }.getOrNull() }
                    if (uri != null) onSaved(SavedMedia(uri, true)) else showToast(app.getString(R.string.record_failed))
                } else {
                    showToast(app.getString(R.string.timelapse_too_short))
                }
            }
        }
    }

    // MARK: panorama (stitcher lives on the analysis thread)

    private var stitcher: PanoramaStitcher? = null
    private val panoFrames = Array(3) { YuvPanoFrame() }
    private var panoFrameIndex = 0
    private var panoPreviewStrips = -1

    private fun panoramaFrame(image: ImageProxy) {
        val s = stitcher
        if (s == null) {
            image.close()
            return
        }
        // Frames are copied into a small ring of buffers so the camera image is released at once.
        val frame = try {
            panoFrames[panoFrameIndex++ % panoFrames.size].load(image)
        } catch (t: Throwable) {
            Log.w(TAG, "pano frame copy failed", t)
            null
        } finally {
            image.close()
        }
        if (frame == null) return
        val gyro = if (motion.hasGyro) PanoMotion(motion.yaw, motion.pitch) else null
        val done = try {
            s.onFrame(frame, gyro)
        } catch (t: Throwable) {
            Log.e(TAG, "pano frame failed", t)
            false
        }
        val status = s.status()
        val canvas = s.canvas as? BitmapPanoCanvas
        val preview = if (canvas != null && status.strips != panoPreviewStrips && (status.strips % 3 == 1 || done)) {
            panoPreviewStrips = status.strips
            runCatching { canvas.preview(s.paintedWidth, status.direction == PanoDirection.RIGHT_TO_LEFT) }.getOrNull()
        } else {
            null
        }
        viewModelScope.launch(Dispatchers.Main) {
            if (!panoRunning) return@launch
            panoProgress = PanoProgress(status.fraction, status.drift, status.tooFast, null)
            if (status.started && panoDirection != status.direction) panoDirection = status.direction
            preview?.let { panoPreview = it.asImageBitmap() }
        }
        if (done) viewModelScope.launch(Dispatchers.Main) { finishPanorama() }
    }

    fun startPanorama() {
        if (panoRunning) return
        Haptics.tap()
        panoRunning = true
        panoProgress = PanoProgress(0f, 0f, false, null)
        panoPreview = null
        controller.lockExposureAndWhiteBalance(true)
        val direction = panoDirection
        // Focal length over the physical width of the upright frame (the sensor's short side).
        val f = facts
        val focalPerWidth = if (f.focalLengthMm > 0f && f.sensorHeightMm > 0f) f.focalLengthMm / f.sensorHeightMm * zoom else 0f
        controller.analysisExecutor.execute {
            panoPreviewStrips = -1
            stitcher = PanoramaStitcher(direction, focalPerWidth, { w, h -> BitmapPanoCanvas(w, h) })
        }
    }

    fun finishPanorama() {
        if (!panoRunning) return
        Haptics.tap()
        panoRunning = false
        controller.lockExposureAndWhiteBalance(false)
        val date = System.currentTimeMillis()
        val styleNow = style
        controller.analysisExecutor.execute {
            val s = stitcher
            stitcher = null
            val crop = runCatching { s?.finish() }.onFailure { Log.e(TAG, "pano finish failed", it) }.getOrNull()
            val canvas = s?.canvas as? BitmapPanoCanvas
            val result = if (crop != null && canvas != null) {
                runCatching { canvas.extract(crop) }.onFailure { Log.e(TAG, "pano extract failed", it) }.getOrNull()
            } else {
                canvas?.bitmap?.recycle()
                null
            }
            viewModelScope.launch {
                panoProgress = null
                panoPreview = null
                if (result == null) {
                    showToast(app.getString(R.string.pano_too_short))
                    return@launch
                }
                pendingCaptures++
                try {
                    val meta = PhotoMetadata(dateMillis = date, location = if (settings.locationTags) locationTracker.last else null)
                    val (uri, thumb) = withContext(Dispatchers.Default) {
                        val styled = StyleRenderer.apply(styleNow, result)
                        if (styled !== result) result.recycle()
                        val u = saver.saveBitmap(styled, meta, prefix = "PANO")
                        val t = ImageOps.scaled(styled, 240).let { if (it === styled) styled.copy(Bitmap.Config.ARGB_8888, false) else it }
                        styled.recycle()
                        u to t
                    }
                    lastSaved = SavedMedia(uri, false)
                    thumbnail = thumb.asImageBitmap()
                    sessionMedia += SavedMedia(uri, false)
                } catch (e: Throwable) {
                    reportFailure(e)
                } finally {
                    pendingCaptures--
                }
            }
        }
    }

    // MARK: hardware buttons (volume keys)

    private var keyHoldJob: Job? = null
    private var keyHoldActive = false
    private var keyIsDown = false

    fun hardwareShutter(down: Boolean, volumeUp: Boolean) {
        if (down) {
            if (keyIsDown) return
            keyIsDown = true
            if (mode != CameraMode.PHOTO || quickTake == QuickTake.LOCKED) {
                shutterTapped()
                return
            }
            keyHoldJob = viewModelScope.launch {
                delay(450)
                keyHoldActive = true
                if (volumeUp && settings.volumeForBurst) startBurst() else beginQuickTake()
            }
        } else {
            if (!keyIsDown) return
            keyIsDown = false
            if (mode != CameraMode.PHOTO) return
            val job = keyHoldJob
            keyHoldJob = null
            if (keyHoldActive) {
                keyHoldActive = false
                stopBurst()
                endQuickTake()
            } else if (job != null) {
                job.cancel()
                shutterTapped()
            }
        }
    }

    companion object {
        private const val TAG = "CameraViewModel"
        private const val LIVE_CLIP_NANOS = 1_500_000_000L
        private const val LIVE_CLIP_MAX_MS = 4000L

        @Suppress("unused")
        private fun Float.approx(other: Float) = abs(this - other) < 0.01f
    }
}
