package io.github.louis1618.nosoundcamera.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.Face
import android.hardware.camera2.params.RggbChannelVector
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPoint
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionFilter
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.HighSpeedVideoSessionConfig
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.OutputOptions
import androidx.camera.video.PendingRecording
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapabilities
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.log2
import kotlin.math.sqrt
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Reads exposure, focus and face results of every preview frame (no extra camera work).
 * The values feed the Night mode decision, EXIF and the face boxes.
 */
class CaptureResultMonitor : CameraCaptureSession.CaptureCallback() {
    @Volatile var iso = 0
    @Volatile var exposureNs = 0L
    @Volatile var aperture = 0f
    @Volatile var focalLength = 0f
    @Volatile var ev100 = 10f
    @Volatile var faces: Array<Face> = emptyArray()
    @Volatile var afState = 0
    @Volatile var colorTemperatureGains: RggbChannelVector? = null

    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
        val s = result.get(CaptureResult.SENSOR_SENSITIVITY)
        val t = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        val n = result.get(CaptureResult.LENS_APERTURE)
        result.get(CaptureResult.LENS_FOCAL_LENGTH)?.let { focalLength = it }
        result.get(CaptureResult.CONTROL_AF_STATE)?.let { afState = it }
        result.get(CaptureResult.COLOR_CORRECTION_GAINS)?.let { colorTemperatureGains = it }
        faces = result.get(CaptureResult.STATISTICS_FACES) ?: emptyArray()
        if (s != null && t != null && s > 0 && t > 0) {
            iso = s
            exposureNs = t
            val f = n ?: 1.8f
            aperture = f
            // EV at ISO 100: log2(N² / t) − log2(ISO / 100)
            ev100 = (log2(f.toDouble() * f / (t / 1e9)) - log2(s / 100.0)).toFloat()
        }
    }
}

/** Static facts about the bound camera, used by the UI. */
data class CameraFacts(
    val front: Boolean = false,
    val hasFlash: Boolean = false,
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    val zoomStops: List<Float> = listOf(1f),
    val exposureRange: IntRange = 0..0,
    val exposureStep: Float = 0f,
    val manualSensor: Boolean = false,
    val isoRange: IntRange = 100..3200,
    val exposureTimeRangeNs: LongRange = 100_000L..250_000_000L,
    val minFocusDistance: Float = 0f,
    val sensorOrientation: Int = 90,
    val activeArray: Rect = Rect(0, 0, 4000, 3000),
    val slomoFps: Int? = null,
    val hdrVideo: Boolean = false,
    val videoQualities: List<VideoQuality> = emptyList(),
    val frameRates: List<Int> = listOf(30),
    val lowLightBoost: Boolean = false,
    val stillSize: Size? = null,
    /** Focal length and sensor size (mm) of the bound lens, for the panorama's gyro model. */
    val focalLengthMm: Float = 0f,
    val sensorWidthMm: Float = 0f,
    val sensorHeightMm: Float = 0f,
    val cameraId: String? = null,
)

/**
 * A back lens the app can switch to. [ratio] is its zoom relative to the main (1×) lens;
 * [cameraId] null means the default (possibly logical multi-) camera.
 */
data class Lens(val cameraId: String?, val ratio: Float, val minZoom: Float, val maxZoom: Float) {
    val virtualMin: Float get() = ratio * minZoom
    val virtualMax: Float get() = ratio * maxZoom
}

/**
 * Owns the CameraX session: builds the use cases for each mode, binds them, and exposes
 * zoom, focus, exposure, torch, manual sensor control and video recording.
 */
class CameraController(private val context: Context) {
    data class Config(
        val mode: CameraMode,
        val front: Boolean,
        val engine: StillEngineKind,
        val rotation: Int,
        val videoQuality: VideoQuality,
        val videoFps: Int,
        val hdrVideo: Boolean,
        val stabilization: Boolean,
        val slomoFps: Int,
        val mirrorFront: Boolean,
        val fasterShooting: Boolean,
        val maxResolution: Boolean = false,
        /** A specific back lens (ultra wide, telephoto) instead of the default camera. */
        val cameraId: String? = null,
    )

    private val mainExecutor = ContextCompat.getMainExecutor(context)
    val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "camera-analysis") }
    val captureExecutor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "camera-capture") }
    val monitor = CaptureResultMonitor()

    private var provider: ProcessCameraProvider? = null
    var camera: Camera? = null
        private set
    var preview: Preview? = null
        private set
    var imageCapture: ImageCapture? = null
        private set
    var imageAnalysis: ImageAnalysis? = null
        private set
    var videoCapture: VideoCapture<Recorder>? = null
        private set
    var config: Config? = null
        private set
    var facts = CameraFacts()
        private set

    /** Receives every analysis frame; the receiver must close (or keep and later close) it. */
    @Volatile var analyzer: ((ImageProxy) -> Unit)? = null
    var surfaceProvider: Preview.SurfaceProvider? = null
        set(value) {
            field = value
            preview?.setSurfaceProvider(value)
        }

    suspend fun initialize() {
        if (provider != null) return
        provider = suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    cont.resume(future.get())
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            }, mainExecutor)
        }
    }

    fun hasFrontCamera(): Boolean = runCatching { provider?.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) == true }.getOrDefault(false)

    /**
     * Back lenses: the default camera plus separate ultra-wide or telephoto cameras that its own
     * zoom range does not reach (many phones expose those only as separate camera IDs).
     */
    fun lensCatalog(): List<Lens> {
        val provider = provider ?: return emptyList()
        val main = runCatching { provider.getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrNull() ?: return emptyList()
        val mainZoom = main.zoomState.value
        val mainLens = Lens(null, 1f, mainZoom?.minZoomRatio ?: 1f, mainZoom?.maxZoomRatio ?: 1f)
        val mainEq = equivalentFocal(main) ?: return listOf(mainLens)
        val mainId = runCatching { Camera2CameraInfo.from(main).cameraId }.getOrNull()
        val logicalTele = runCatching { main.physicalCameraInfos }.getOrNull().orEmpty()
            .any { runCatching { it.intrinsicZoomRatio }.getOrDefault(1f) > 1.4f }
        val others = provider.availableCameraInfos.filter { info ->
            info.lensFacing == CameraSelector.LENS_FACING_BACK &&
                runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull().let { it != null && it != mainId }
        }
        var wide: Lens? = null
        var tele: Lens? = null
        for (info in others) {
            val c2 = Camera2CameraInfo.from(info)
            val caps = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: continue
            if (!caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) continue
            val map = c2.getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
            val biggest = map.getOutputSizes(ImageFormat.YUV_420_888)?.maxOfOrNull { it.width.toLong() * it.height } ?: 0L
            if (biggest < 1_900_000L) continue // depth or macro helper sensors
            val eq = equivalentFocal(info) ?: continue
            val ratio = (eq / mainEq * 10).toInt() / 10f
            val z = info.zoomState.value
            val lens = Lens(c2.cameraId, ratio, z?.minZoomRatio ?: 1f, z?.maxZoomRatio ?: 1f)
            when {
                ratio in 0.3f..0.9f && mainLens.minZoom > 0.95f -> if (wide == null || ratio < wide.ratio) wide = lens
                ratio in 1.6f..12f && !logicalTele -> if (tele == null || ratio > tele.ratio) tele = lens
            }
        }
        return listOfNotNull(wide, mainLens, tele)
    }

    private fun equivalentFocal(info: CameraInfo): Float? {
        val c2 = Camera2CameraInfo.from(info)
        val focal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val size = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val diag = sqrt(size.width * size.width + size.height * size.height)
        if (focal <= 0f || diag <= 0f) return null
        return focal * 43.27f / diag
    }

    private fun selectorFor(cfg: Config): CameraSelector {
        val id = cfg.cameraId
        if (cfg.front || id == null) return if (cfg.front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        return CameraSelector.Builder()
            .addCameraFilter { infos -> infos.filter { runCatching { Camera2CameraInfo.from(it).cameraId }.getOrNull() == id } }
            .build()
    }

    fun unbind() {
        provider?.unbindAll()
        camera = null
    }

    /** Binds the use cases for [cfg]. Returns false when the camera could not be opened. */
    fun bind(owner: LifecycleOwner, cfg: Config): Boolean {
        val provider = provider ?: return false
        var selector = selectorFor(cfg)
        var info = runCatching { provider.getCameraInfo(selector) }.getOrNull()
        if (info == null && cfg.cameraId != null) {
            selector = CameraSelector.DEFAULT_BACK_CAMERA
            info = runCatching { provider.getCameraInfo(selector) }.getOrNull()
        }
        if (info == null) return false
        provider.unbindAll()
        imageCapture = null
        imageAnalysis = null
        videoCapture = null
        config = cfg

        val wide = cfg.mode.usesWidePreview
        val previewUseCase = buildPreview(info, if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        preview = previewUseCase

        var slomoFps: Int? = null
        val bound: Camera? = try {
            when (cfg.mode) {
                CameraMode.PHOTO, CameraMode.PORTRAIT, CameraMode.SCAN -> bindStill(owner, selector, info, cfg, previewUseCase)
                CameraMode.VIDEO -> bindVideo(owner, selector, info, cfg, previewUseCase)
                CameraMode.SLOMO -> {
                    val result = bindSlowMotion(owner, selector, info, cfg)
                    slomoFps = result?.second
                    result?.first ?: bindVideo(owner, selector, info, cfg.copy(videoFps = maxFrameRate(info)), previewUseCase)
                }
                CameraMode.TIMELAPSE -> bindAnalysisMode(owner, selector, cfg, previewUseCase, Size(1920, 1080), wide = true)
                CameraMode.PANO -> bindAnalysisMode(owner, selector, cfg, previewUseCase, Size(1920, 1440), wide = false)
            }
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            null
        }
        camera = bound
        if (bound == null) return false
        val stillSize = imageAnalysis?.takeIf { cfg.engine == StillEngineKind.FRAME && (cfg.mode.isStill || cfg.mode == CameraMode.SCAN) }?.resolutionInfo?.resolution
            ?: imageCapture?.resolutionInfo?.resolution
        facts = readFacts(bound.cameraInfo, cfg.front, slomoFps).copy(stillSize = stillSize)
        Log.i(TAG, "bound ${cfg.mode} engine=${cfg.engine} camera=${facts.cameraId} still=$stillSize video=${videoCapture != null}")
        return true
    }

    private fun buildPreview(info: CameraInfo, aspect: AspectRatioStrategy): Preview {
        val builder = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(aspect).build())
        val extender = Camera2Interop.Extender(builder)
        extender.setSessionCaptureCallback(monitor)
        val faceModes = Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
        if (faceModes?.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true) {
            extender.setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE)
        }
        return builder.build().also { it.setSurfaceProvider(surfaceProvider) }
    }

    /**
     * Largest still size for [format] that is at most [maxPixels] and still streams at a usable
     * rate. Some phones list 50–200 MP YUV sizes; streaming those for the frame engine stalls the
     * camera (and every capture with it), so they are left out.
     */
    private fun stillSelector(info: CameraInfo, format: Int, maxPixels: Long, maxFrameNs: Long?): ResolutionSelector {
        val map = runCatching {
            Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        }.getOrNull()
        val filter = ResolutionFilter { sizes, _ ->
            val fits = sizes.filter { size ->
                val pixels = size.width.toLong() * size.height
                val frameNs = if (maxFrameNs == null || map == null) 0L else runCatching { map.getOutputMinFrameDuration(format, size) }.getOrDefault(0L)
                pixels <= maxPixels && (maxFrameNs == null || frameNs <= maxFrameNs)
            }
            fits.ifEmpty { sizes.filter { it.width.toLong() * it.height <= maxPixels }.ifEmpty { sizes } }
        }
        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .setResolutionFilter(filter)
            .build()
    }

    private fun analysis(selector: ResolutionSelector, rotation: Int): ImageAnalysis {
        val a = ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(selector)
            .setTargetRotation(rotation)
            .build()
        a.setAnalyzer(analysisExecutor) { image ->
            val consumer = analyzer
            if (consumer != null) consumer(image) else image.close()
        }
        return a
    }

    private fun recorder(quality: Quality): Recorder = Recorder.Builder()
        .setQualitySelector(QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(quality)))
        .build()

    private fun bindStill(owner: LifecycleOwner, selector: CameraSelector, info: CameraInfo, cfg: Config, preview: Preview): Camera {
        val provider = provider!!
        val still: UseCase = when (cfg.engine) {
            StillEngineKind.FRAME -> analysis(
                stillSelector(info, ImageFormat.YUV_420_888, if (cfg.maxResolution) 26_000_000L else 12_700_000L, 66_700_000L),
                cfg.rotation,
            ).also { imageAnalysis = it }
            StillEngineKind.SYSTEM -> ImageCapture.Builder()
                .setCaptureMode(
                    when {
                        cfg.fasterShooting && info.isZslSupported -> ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                        cfg.fasterShooting -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                        else -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                    }
                )
                .setResolutionSelector(stillSelector(info, ImageFormat.JPEG, if (cfg.maxResolution) Long.MAX_VALUE else 25_000_000L, null))
                .setJpegQuality(95)
                .setTargetRotation(cfg.rotation)
                .build()
                .also { imageCapture = it }
        }
        val extras = mutableListOf<UseCase>()
        if ((cfg.mode == CameraMode.PORTRAIT || cfg.mode == CameraMode.SCAN) && cfg.engine == StillEngineKind.SYSTEM) {
            // Small stream for live person segmentation or document detection.
            val small = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
            extras += analysis(small, cfg.rotation).also { imageAnalysis = it }
        }
        fun clip(quality: Quality) = VideoCapture.Builder(recorder(quality))
            .setMirrorMode(if (cfg.mirrorFront) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF)
            .setTargetRotation(cfg.rotation)
            .build()
        // Stream combinations differ per device: try the full set, then the QuickTake/Live clip
        // stream at a lower quality, then preview + still alone.
        val attempts = mutableListOf<List<UseCase>>()
        if (cfg.mode == CameraMode.PHOTO) {
            attempts += extras + clip(Quality.FHD)
            attempts += extras + clip(Quality.SD)
        }
        attempts += extras
        if (extras.isNotEmpty()) attempts += emptyList<UseCase>()
        var failure: Exception? = null
        var best: Long = 0
        for ((index, set) in attempts.withIndex()) {
            try {
                if (index > 0) provider.unbindAll()
                @Suppress("UNCHECKED_CAST")
                videoCapture = set.firstOrNull { it is VideoCapture<*> } as VideoCapture<Recorder>?
                if (cfg.engine == StillEngineKind.SYSTEM && set.none { it is ImageAnalysis }) imageAnalysis = null
                val cam = provider.bindToLifecycle(owner, selector, *(listOf(preview, still) + set).toTypedArray())
                // An extra stream can make the device lower the still stream; Live Photos are not
                // worth a smaller photo, so then try without it.
                val size = (still as? ImageAnalysis)?.resolutionInfo?.resolution ?: (still as? ImageCapture)?.resolutionInfo?.resolution
                val pixels = size?.let { it.width.toLong() * it.height } ?: 0L
                if (index == 0) best = maxStillPixels(info, cfg)
                val last = index == attempts.lastIndex
                if (!last && set.any { it is VideoCapture<*> } && best > 0 && pixels in 1 until (best * 6 / 10)) {
                    Log.w(TAG, "still stream reduced to $size with a clip stream; retrying without it")
                    continue
                }
                return cam
            } catch (e: Exception) {
                Log.w(TAG, "still binding attempt $index (${set.size} extra streams) failed", e)
                failure = e
            }
        }
        throw failure ?: IllegalStateException("no binding")
    }

    private fun maxStillPixels(info: CameraInfo, cfg: Config): Long {
        val map = runCatching {
            Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        }.getOrNull() ?: return 0L
        val format = if (cfg.engine == StillEngineKind.FRAME) ImageFormat.YUV_420_888 else ImageFormat.JPEG
        val cap = if (cfg.engine == StillEngineKind.FRAME) (if (cfg.maxResolution) 26_000_000L else 12_700_000L) else Long.MAX_VALUE
        return map.getOutputSizes(format)?.map { it.width.toLong() * it.height }?.filter { it <= cap }?.maxOrNull() ?: 0L
    }

    private fun bindVideo(owner: LifecycleOwner, selector: CameraSelector, info: CameraInfo, cfg: Config, preview: Preview): Camera {
        val provider = provider!!
        val caps = Recorder.getVideoCapabilities(info)
        val hdr = cfg.hdrVideo && caps.supportedDynamicRanges.contains(DynamicRange.HLG_10_BIT)
        val quality = when (cfg.videoQuality) {
            VideoQuality.UHD -> Quality.UHD
            VideoQuality.FHD -> Quality.FHD
            VideoQuality.HD -> Quality.HD
        }
        val rates = info.supportedFrameRateRanges
        val fps = if (rates.any { it.lower == cfg.videoFps && it.upper == cfg.videoFps } || rates.any { it.upper >= cfg.videoFps }) cfg.videoFps else 30

        fun build(q: Quality, f: Int, h: Boolean): VideoCapture<Recorder> {
            val builder = VideoCapture.Builder(recorder(q))
                .setMirrorMode(if (cfg.mirrorFront) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF)
                .setTargetRotation(cfg.rotation)
                .setTargetFrameRate(Range(f, f))
                .setDynamicRange(if (h) DynamicRange.HLG_10_BIT else DynamicRange.SDR)
            if (cfg.stabilization && caps.isStabilizationSupported) builder.setVideoStabilizationEnabled(true)
            return builder.build()
        }

        val attempts = listOf(Triple(quality, fps, hdr), Triple(quality, 30, hdr), Triple(quality, 30, false), Triple(Quality.FHD, 30, false))
        var last: Exception? = null
        for ((q, f, h) in attempts.distinct()) {
            try {
                provider.unbindAll()
                val vc = build(q, f, h)
                val cam = provider.bindToLifecycle(owner, selector, preview, vc)
                videoCapture = vc
                return cam
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("video binding failed")
    }

    /** High-speed session with slow-motion output. Returns null when the camera has none. */
    private fun bindSlowMotion(owner: LifecycleOwner, selector: CameraSelector, info: CameraInfo, cfg: Config): Pair<Camera, Int>? {
        val provider = provider!!
        val caps: VideoCapabilities? = runCatching { Recorder.getHighSpeedVideoCapabilities(info) }.getOrNull()
        val qualities = caps?.getSupportedQualities(DynamicRange.SDR).orEmpty()
        if (qualities.isEmpty()) return null
        val quality = qualities.firstOrNull { it == Quality.FHD } ?: qualities.first()
        val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(quality)).build()
        val vc = VideoCapture.Builder(recorder).setTargetRotation(cfg.rotation).build()
        val pv = Preview.Builder().build().also { it.setSurfaceProvider(surfaceProvider) }
        val probe = HighSpeedVideoSessionConfig.Builder(vc).setPreview(pv).build()
        val ranges = runCatching { info.getSupportedFrameRateRanges(probe) }.getOrNull().orEmpty()
        if (ranges.isEmpty()) return null
        val range = ranges.filter { it.upper == cfg.slomoFps }.maxByOrNull { it.lower }
            ?: ranges.maxByOrNull { it.upper * 1000 + it.lower }!!
        val session = HighSpeedVideoSessionConfig.Builder(vc)
            .setPreview(pv)
            .setFrameRateRange(range)
            .setSlowMotionEnabled(true)
            .build()
        val cam = provider.bindToLifecycle(owner, selector, session)
        preview = pv
        videoCapture = vc
        return cam to range.upper
    }

    private fun bindAnalysisMode(owner: LifecycleOwner, selector: CameraSelector, cfg: Config, preview: Preview, target: Size, wide: Boolean): Camera {
        val sel = ResolutionSelector.Builder()
            .setAspectRatioStrategy(if (wide) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .build()
        val a = analysis(sel, cfg.rotation)
        imageAnalysis = a
        return provider!!.bindToLifecycle(owner, selector, preview, a)
    }

    private fun maxFrameRate(info: CameraInfo): Int =
        info.supportedFrameRateRanges.filter { it.lower == it.upper }.maxOfOrNull { it.upper }?.coerceAtMost(60) ?: 30

    private fun readFacts(info: CameraInfo, front: Boolean, slomoFps: Int?): CameraFacts {
        val c2 = Camera2CameraInfo.from(info)
        val zoom = info.zoomState.value
        val minZoom = zoom?.minZoomRatio ?: 1f
        val maxZoom = zoom?.maxZoomRatio ?: 1f
        val exposure = info.exposureState
        val caps = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val manual = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        val iso = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val exp = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val minFocus = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val orientation = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val active = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, 4000, 3000)
        val focal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
        val physical = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val videoCaps = runCatching { Recorder.getVideoCapabilities(info) }.getOrNull()
        val qualities = videoCaps?.getSupportedQualities(DynamicRange.SDR).orEmpty().mapNotNull {
            when (it) {
                Quality.UHD -> VideoQuality.UHD
                Quality.FHD -> VideoQuality.FHD
                Quality.HD -> VideoQuality.HD
                else -> null
            }
        }
        val rates = info.supportedFrameRateRanges.filter { it.lower == it.upper }.map { it.upper }
            .filter { it in listOf(24, 25, 30, 60) }.distinct().sorted()
        return CameraFacts(
            front = front,
            hasFlash = info.hasFlashUnit(),
            minZoom = minZoom,
            maxZoom = maxZoom,
            zoomStops = zoomStops(info, minZoom, maxZoom),
            exposureRange = exposure.exposureCompensationRange.let { it.lower..it.upper },
            exposureStep = exposure.exposureCompensationStep.toFloat(),
            manualSensor = manual,
            isoRange = iso?.let { it.lower..it.upper } ?: 100..3200,
            exposureTimeRangeNs = exp?.let { it.lower..it.upper } ?: 100_000L..250_000_000L,
            minFocusDistance = minFocus,
            sensorOrientation = orientation,
            activeArray = active,
            slomoFps = slomoFps,
            hdrVideo = videoCaps?.supportedDynamicRanges?.contains(DynamicRange.HLG_10_BIT) == true,
            videoQualities = qualities,
            frameRates = rates.ifEmpty { listOf(30) },
            lowLightBoost = info.isLowLightBoostSupported,
            focalLengthMm = focal,
            sensorWidthMm = physical?.width ?: 0f,
            sensorHeightMm = physical?.height ?: 0f,
            cameraId = runCatching { c2.cameraId }.getOrNull(),
        )
    }

    /** Lens buttons: the physical lenses' native ratios where known, plus the 2× crop. */
    private fun zoomStops(info: CameraInfo, minZoom: Float, maxZoom: Float): List<Float> {
        val stops = sortedSetOf<Float>()
        stops += 1f
        if (minZoom < 0.95f) stops += minZoom
        val physical = runCatching { info.physicalCameraInfos }.getOrNull().orEmpty()
        for (p in physical) {
            val r = runCatching { p.intrinsicZoomRatio }.getOrDefault(CameraInfo.INTRINSIC_ZOOM_RATIO_UNKNOWN)
            if (r > 1.4f && r <= maxZoom + 0.01f) stops += (r * 10).toInt() / 10f
        }
        if (maxZoom >= 2f) stops += 2f
        if (stops.none { it > 2.5f } && maxZoom >= 8f) stops += 5f
        // Keep at most four buttons like the iPhone.
        return stops.toList().let { if (it.size > 4) it.take(1) + it.takeLast(3) else it }
    }

    // MARK: controls

    fun setRotation(rotation: Int, includeVideo: Boolean) {
        imageCapture?.targetRotation = rotation
        if (includeVideo) videoCapture?.targetRotation = rotation
        imageAnalysis?.targetRotation = rotation
    }

    fun setZoomRatio(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(facts.minZoom, facts.maxZoom))
    }

    fun focus(point: MeteringPoint, lock: Boolean) {
        val control = camera?.cameraControl ?: return
        val builder = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
        if (lock) builder.disableAutoCancel() else builder.setAutoCancelDuration(5, TimeUnit.SECONDS)
        control.startFocusAndMetering(builder.build())
        setAeLock(lock)
    }

    fun resetFocus() {
        camera?.cameraControl?.cancelFocusAndMetering()
        setAeLock(false)
    }

    private var aeLocked = false
    private var awbLocked = false

    /** Locks exposure and white balance (panorama, AE/AF lock). */
    fun lockExposureAndWhiteBalance(lock: Boolean) {
        if (aeLocked == lock && awbLocked == lock) return
        aeLocked = lock
        awbLocked = lock
        applyInterop()
    }

    private fun setAeLock(lock: Boolean) {
        if (aeLocked == lock) return
        aeLocked = lock
        applyInterop()
    }

    fun setExposureIndex(index: Int) {
        camera?.cameraControl?.setExposureCompensationIndex(index.coerceIn(facts.exposureRange))
    }

    fun setTorch(on: Boolean) {
        camera?.cameraControl?.enableTorch(on)
    }

    fun setLowLightBoost(on: Boolean) {
        if (facts.lowLightBoost) runCatching { camera?.cameraControl?.enableLowLightBoostAsync(on) }
    }

    /** Manual sensor values; null fields stay automatic. */
    data class Manual(
        val iso: Int? = null,
        val exposureNs: Long? = null,
        val whiteBalanceK: Int? = null,
        val focusDiopters: Float? = null,
    ) {
        val isAuto get() = iso == null && exposureNs == null && whiteBalanceK == null && focusDiopters == null
    }

    private var manual = Manual()

    fun setManual(m: Manual) {
        manual = m
        applyInterop()
    }

    private fun applyInterop() {
        val control = camera?.cameraControl ?: return
        val c2 = runCatching { Camera2CameraControl.from(control) }.getOrNull() ?: return
        val b = CaptureRequestOptions.Builder()
        val m = manual
        if (facts.manualSensor && !m.isAuto) {
            val iso = m.iso
            val exposure = m.exposureNs
            if (iso != null || exposure != null) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, (iso ?: monitor.iso.coerceAtLeast(100)).coerceIn(facts.isoRange))
                b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, (exposure ?: monitor.exposureNs.coerceAtLeast(1_000_000L)).coerceIn(facts.exposureTimeRangeNs))
                b.setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, 0L)
            }
            val kelvin = m.whiteBalanceK
            if (kelvin != null) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
                b.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_FAST)
                b.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, gainsFor(kelvin))
            }
            val focus = m.focusDiopters
            if (focus != null) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focus.coerceIn(0f, facts.minFocusDistance))
            }
        }
        if (aeLocked) b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
        if (awbLocked) b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
        c2.setCaptureRequestOptions(b.build())
    }

    /** Approximate per-channel gains for a colour temperature (2000–10000 K). */
    private fun gainsFor(kelvin: Int): RggbChannelVector {
        val t = (kelvin.coerceIn(2000, 10000) - 6500) / 4500f
        val r = (1.9f - 0.9f * t).coerceIn(0.8f, 3.5f)
        val b = (1.9f + 1.1f * t).coerceIn(0.8f, 3.5f)
        return RggbChannelVector(r, 1f, 1f, b)
    }

    // MARK: recording

    @SuppressLint("MissingPermission")
    fun startRecording(output: OutputOptions, audio: Boolean, listener: (VideoRecordEvent) -> Unit): Recording? {
        val vc = videoCapture ?: return null
        val pending: PendingRecording = when (output) {
            is MediaStoreOutputOptions -> vc.output.prepareRecording(context, output)
            is FileOutputOptions -> vc.output.prepareRecording(context, output)
            else -> return null
        }
        val withAudio = if (audio && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending.withAudioEnabled()
        } else {
            pending
        }
        return runCatching { withAudio.start(mainExecutor) { event -> listener(event) } }.getOrNull()
    }

    fun release() {
        unbind()
        analysisExecutor.shutdown()
        captureExecutor.shutdown()
    }

    companion object {
        private const val TAG = "CameraController"
    }
}
