package io.github.louis1618.nosoundcamera.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem as ExoItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SingleColorLut
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import io.github.louis1618.nosoundcamera.camera.MediaSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.sqrt

/** What the editor needs to know about the source video. */
data class VideoSource(
    val uri: Uri,
    val durationMs: Long,
    /** Display size (rotation applied). */
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val dateTaken: Long,
    /** Evenly spaced frames for the timeline. */
    val frames: List<Bitmap>,
    /** A middle frame for filter thumbnails and Auto. */
    val poster: Bitmap?,
) {
    fun frameAt(ms: Long): Bitmap? {
        if (frames.isEmpty() || durationMs <= 0) return null
        val i = (ms.toFloat() / durationMs * frames.size).toInt().coerceIn(0, frames.lastIndex)
        return frames[i]
    }

    companion object {
        fun load(context: Context, uri: Uri, dateTaken: Long, frameCount: Int = 16): VideoSource {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                val (dw, dh) = if (rot % 180 == 0) w to h else h to w
                require(duration > 0 && dw > 0 && dh > 0) { "not a playable video" }
                val tw = 160
                val th = max(1, tw * dh / dw)
                val frames = (0 until frameCount).mapNotNull { i ->
                    val t = duration * 1000L * (2 * i + 1) / (2 * frameCount)
                    runCatching { r.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, tw, th) }.getOrNull()
                }
                val poster = runCatching {
                    val pw = 480
                    r.getScaledFrameAtTime(duration * 500L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, pw, max(1, pw * dh / dw))
                        ?.let { if (it.config == Bitmap.Config.ARGB_8888 && it.isMutable) it else it.copy(Bitmap.Config.ARGB_8888, true) }
                }.getOrNull()
                return VideoSource(uri, duration, dw, dh, hasAudio, dateTaken, frames, poster)
            } finally {
                runCatching { r.release() }
            }
        }
    }
}

/**
 * Turns a [VideoEdit] into Media3 effects. Colour is the photo editor's own pipeline baked into
 * a 3D LUT, so a filter looks the same on a photo and a video; geometry and canvas are GL
 * transforms; text and vignette are one frame-sized bitmap overlay.
 */
@OptIn(UnstableApi::class)
object VideoPipeline {
    private const val LUT_SIZE = 33

    /** The colour stage as a LUT cube (indexed [r][g][b]), or null when it changes nothing. */
    fun colorCube(edit: VideoEdit): Array<Array<IntArray>>? {
        val color = edit.color
        if (color.isIdentity) return null
        val p = ColorPipeline.plan(color)
        // Spatial terms (vignette, grain) can't live in a LUT: vignette is an overlay, grain is skipped.
        val plan = ColorPipeline.Plan(
            tone = p.tone, lumaRatio = p.lumaRatio, rGain = p.rGain, gGain = p.gGain, bGain = p.bGain,
            saturation = p.saturation, vibrance = p.vibrance, mono = p.mono,
            vignette = 0f, grain = 0f, sharpness = 0f, definition = 0f, noiseReduction = 0f,
        )
        if (!plan.needsColorPass) return null
        val n = LUT_SIZE
        val px = IntArray(n * n * n)
        var i = 0
        for (r in 0 until n) for (g in 0 until n) for (b in 0 until n) {
            px[i++] = (0xFF shl 24) or ((r * 255 / (n - 1)) shl 16) or ((g * 255 / (n - 1)) shl 8) or (b * 255 / (n - 1))
        }
        ColorPipeline.colorRows(px, px.size, 1, 0, 1, plan)
        i = 0
        return Array(n) { Array(n) { IntArray(n) { px[i++] } } }
    }

    fun colorLut(edit: VideoEdit): SingleColorLut? = colorCube(edit)?.let { SingleColorLut.createFromCube(it) }

    /** Media3 rotates counter-clockwise after scaling; our model turns clockwise, then mirrors. */
    fun rotateEffect(edit: VideoEdit): ScaleAndRotateTransformation? {
        if (edit.quarterTurns % 4 == 0 && !edit.flipH) return null
        val cw = (edit.quarterTurns % 4) * 90f
        return ScaleAndRotateTransformation.Builder()
            .setScale(if (edit.flipH) -1f else 1f, 1f)
            .setRotationDegrees(if (edit.flipH) cw else (360f - cw) % 360f)
            .build()
    }

    fun hasOverlay(edit: VideoEdit): Boolean = edit.texts.any { it.text.isNotBlank() } || effectiveVignette(edit) != 0f

    private fun effectiveVignette(edit: VideoEdit): Float = ColorPipeline.effective(edit.color).vignette

    /** Vignette (as the photo pipeline shapes it) and text, drawn into a frame of [w]×[h]. */
    fun drawFrameOverlay(canvas: Canvas, w: Float, h: Float, edit: VideoEdit, texts: Boolean = true, hideTextId: Long? = null) {
        val vig = effectiveVignette(edit)
        if (vig != 0f) {
            val maxD = sqrt(w * w + h * h) / 2f
            val stops = 12
            // Radius = half the diagonal, the photo pipeline's distance unit.
            val positions = FloatArray(stops + 1) { it / stops.toFloat() }
            val colors = IntArray(stops + 1) { i ->
                val d = positions[i]
                val t = ((d - 0.35f) / 0.7f).coerceIn(0f, 1f)
                val s = t * t * (3 - 2 * t)
                if (vig > 0) {
                    Color.argb((vig * 0.75f * s * 255).toInt().coerceIn(0, 255), 0, 0, 0)
                } else {
                    Color.argb((-vig * 0.55f * s * 255).toInt().coerceIn(0, 255), 255, 255, 255)
                }
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(w / 2f, h / 2f, maxD, colors, positions, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        if (texts) PhotoRenderer.drawOverlays(canvas, w, h, PhotoEdit(texts = edit.texts), hideTextId)
    }

    /** All video effects for export, for a source frame of [srcW]×[srcH] (display orientation). */
    fun effects(edit: VideoEdit, srcW: Int, srcH: Int): List<Effect> = buildList {
        colorLut(edit)?.let { add(it) }
        rotateEffect(edit)?.let { add(it) }
        edit.aspect?.let { a ->
            add(Presentation.createForAspectRatio(a, if (edit.fill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT))
        }
        if (hasOverlay(edit)) {
            val (ow, oh) = edit.outputSize(srcW, srcH)
            // Keep the bitmap reasonable for 4K: draw at most 2560 px wide and scale it up.
            val k = max(1f, max(ow, oh) / 2560f)
            val bw = (ow / k).toInt().coerceAtLeast(2)
            val bh = (oh / k).toInt().coerceAtLeast(2)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            drawFrameOverlay(Canvas(bmp), bw.toFloat(), bh.toFloat(), edit)
            val settings = StaticOverlaySettings.Builder().setScale(ow / bw.toFloat(), oh / bh.toFloat()).build()
            add(OverlayEffect(listOf(BitmapOverlay.createStaticBitmapOverlay(bmp, settings))))
        }
    }

    private fun volumeProcessor(volume: Float): AudioProcessor? {
        if (volume == 1f) return null
        return ChannelMixingAudioProcessor().apply {
            for (ch in 1..2) putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(ch, ch).scaleBy(volume))
        }
    }

    private class ConstantSpeed(private val speed: Float) : SpeedProvider {
        override fun getSpeed(timeUs: Long): Float = speed
        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
    }

    fun mediaItem(uri: Uri, clip: Clip): ExoItem = ExoItem.Builder()
        .setUri(uri)
        .setClippingConfiguration(
            ExoItem.ClippingConfiguration.Builder().setStartPositionMs(clip.startMs).setEndPositionMs(clip.endMs).build(),
        )
        .build()

    /**
     * Renders the edit with Transformer and saves it to the library as a new video (the original
     * is kept). Progress is 0..100. Cancelling the coroutine cancels the export.
     */
    suspend fun export(context: Context, source: VideoSource, edit: VideoEdit, onProgress: (Int) -> Unit): Uri {
        val out = File(context.cacheDir, "edit_${System.currentTimeMillis()}.mp4")
        val withAudio = source.hasAudio && !edit.muted
        val videoEffects = withContext(Dispatchers.Default) { effects(edit, source.width, source.height) }
        val items = edit.clips.map { c ->
            EditedMediaItem.Builder(mediaItem(source.uri, c))
                .setRemoveAudio(!withAudio)
                .setEffects(Effects(listOfNotNull(if (withAudio) volumeProcessor(c.volume) else null), videoEffects))
                .apply { if (c.speed != 1f) setSpeed(ConstantSpeed(c.speed)) }
                .build()
        }
        val sequence = if (withAudio) EditedMediaItemSequence.withAudioAndVideoFrom(items) else EditedMediaItemSequence.withVideoFrom(items)
        val composition = Composition.Builder(sequence)
            // The colour LUT works on SDR; HDR sources are tone-mapped when the colour changes.
            .setHdrMode(if (edit.color.isIdentity) Composition.HDR_MODE_KEEP_HDR else Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
        withContext(Dispatchers.Main) {
            coroutineScope {
                val transformer = Transformer.Builder(context).build()
                val poll = launch {
                    val holder = ProgressHolder()
                    while (isActive) {
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                        delay(150)
                    }
                }
                try {
                    suspendCancellableCoroutine<Unit> { cont ->
                        transformer.addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (cont.isActive) cont.resumeWithException(exportException)
                            }
                        })
                        cont.invokeOnCancellation { transformer.cancel() }
                        transformer.start(composition, out.path)
                    }
                } catch (e: Throwable) {
                    out.delete()
                    throw e
                } finally {
                    poll.cancel()
                }
            }
        }
        onProgress(100)
        return withContext(Dispatchers.IO) { MediaSaver(context).saveVideoFile(out, source.dateTaken, "VID_E") }
    }

    /**
     * A 4×5 colour matrix close to the LUT, for previews where GL effects aren't available
     * (TextureView layer paint). Exposure, brightness, contrast, warmth/tint and saturation.
     */
    fun approxMatrix(edit: VideoEdit): FloatArray {
        val a = ColorPipeline.effective(edit.color)
        val e = Math.pow(2.0, a.exposure * 1.5).toFloat()
        val c = 1f + a.contrast * 0.5f
        val bright = a.brightness * 40f + (1f - c) * 128f
        val rG = (1f + 0.13f * a.warmth + 0.04f * a.tint) * e * c
        val gG = (1f + 0.015f * a.warmth - 0.11f * a.tint) * e * c
        val bG = (1f - 0.13f * a.warmth + 0.04f * a.tint) * e * c
        val mono = if (edit.filter.mono) edit.filterIntensity else 0f
        val s = ((1f + a.saturation + a.vibrance * 0.5f) * (1f - mono)).coerceAtLeast(0f)
        val lr = 0.2126f * (1 - s)
        val lg = 0.7152f * (1 - s)
        val lb = 0.0722f * (1 - s)
        return floatArrayOf(
            (lr + s) * rG, lg * rG, lb * rG, 0f, bright,
            lr * gG, (lg + s) * gG, lb * gG, 0f, bright,
            lr * bG, lg * bG, (lb + s) * bG, 0f, bright,
            0f, 0f, 0f, 1f, 0f,
        )
    }
}
