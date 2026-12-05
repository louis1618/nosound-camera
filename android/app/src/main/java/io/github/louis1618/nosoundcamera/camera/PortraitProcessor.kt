package io.github.louis1618.nosoundcamera.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Portrait mode: on-device person segmentation (ML Kit) drives a simulated shallow depth of
 * field and the Portrait Lighting looks, both for the live preview and for the saved photo.
 */
class PortraitProcessor {
    private val streamSegmenter: Segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).build()
    )
    private val stillSegmenter: Segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()
    )

    class Mask(val alpha: Bitmap, val coverage: Float)

    /** Segments a small upright frame; the mask's alpha is the person's confidence. */
    fun segment(small: Bitmap, still: Boolean): Mask? {
        val segmenter = if (still) stillSegmenter else streamSegmenter
        val mask = runCatching { Tasks.await(segmenter.process(InputImage.fromBitmap(small, 0))) }.getOrNull() ?: return null
        val w = mask.width
        val h = mask.height
        val buffer = mask.buffer
        buffer.rewind()
        val bytes = ByteBuffer.allocateDirect(w * h).order(ByteOrder.nativeOrder())
        var sum = 0f
        for (i in 0 until w * h) {
            val c = buffer.float.coerceIn(0f, 1f)
            // Steepen the soft edge a little so hair keeps some definition.
            val a = ((c - 0.25f) / 0.5f).coerceIn(0f, 1f)
            sum += a
            bytes.put((a * 255).roundToInt().toByte())
        }
        bytes.rewind()
        val alpha = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        alpha.copyPixelsFromBuffer(bytes)
        return Mask(alpha, sum / (w * h))
    }

    /** Live preview overlay: the blurred background with the subject cut out (transparent). */
    fun previewOverlay(small: Bitmap, aperture: Float, lighting: PortraitLighting): Pair<Bitmap, Float>? {
        val mask = segment(small, still = false) ?: return null
        val out = Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val dst = Rect(0, 0, small.width, small.height)
        drawBackground(canvas, small, dst, aperture, lighting, previewScale = true)
        // Cut the subject out so the sharp live preview shows through.
        canvas.drawBitmap(mask.alpha, null, dst, Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        })
        mask.alpha.recycle()
        return out to mask.coverage
    }

    /** Renders the final portrait from a full-resolution upright photo. */
    fun render(photo: Bitmap, aperture: Float, lighting: PortraitLighting): Bitmap {
        val small = ImageOps.scaled(photo, 512)
        val mask = segment(small, still = true)
        if (mask == null || mask.coverage < MIN_COVERAGE) {
            if (small !== photo) small.recycle()
            mask?.alpha?.recycle()
            return photo
        }
        val softMask = softened(mask.alpha)
        val out = Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val dst = Rect(0, 0, photo.width, photo.height)
        drawBackground(canvas, small, dst, aperture, lighting, previewScale = false)
        val layer = canvas.saveLayer(null, null)
        canvas.drawBitmap(photo, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = subjectFilter(lighting) })
        canvas.drawBitmap(softMask, null, dst, Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        canvas.restoreToCount(layer)
        if (small !== photo) small.recycle()
        softMask.recycle()
        mask.alpha.recycle()
        photo.recycle()
        return out
    }

    private fun drawBackground(canvas: Canvas, small: Bitmap, dst: Rect, aperture: Float, lighting: PortraitLighting, previewScale: Boolean) {
        when (lighting) {
            PortraitLighting.STAGE, PortraitLighting.STAGE_MONO -> canvas.drawColor(android.graphics.Color.BLACK)
            PortraitLighting.HIGH_KEY_MONO -> canvas.drawColor(android.graphics.Color.WHITE)
            else -> {
                // f/1.4 → strongest blur, f/16 → almost none.
                val strength = ((16f - aperture.coerceIn(1.4f, 16f)) / (16f - 1.4f)).coerceIn(0f, 1f)
                val radius = (if (previewScale) 2f else 3f) + strength * (if (previewScale) 7f else 10f)
                val blurred = boxBlur(ImageOps.scaled(small, if (previewScale) 128 else 256), radius.roundToInt())
                canvas.drawBitmap(blurred, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
                blurred.recycle()
            }
        }
    }

    private fun subjectFilter(lighting: PortraitLighting): ColorMatrixColorFilter? {
        val m = ColorMatrix()
        when (lighting) {
            PortraitLighting.NATURAL -> return null
            PortraitLighting.STUDIO -> m.set(scale(1.08f, 6f))
            PortraitLighting.CONTOUR -> m.set(scale(1.12f, -10f))
            PortraitLighting.STAGE -> m.set(scale(1.1f, 2f))
            PortraitLighting.STAGE_MONO -> { m.setSaturation(0f); m.postConcat(scale(1.15f, -4f)) }
            PortraitLighting.HIGH_KEY_MONO -> { m.setSaturation(0f); m.postConcat(scale(1.05f, 22f)) }
        }
        return ColorMatrixColorFilter(m)
    }

    private fun scale(s: Float, offset: Float) = ColorMatrix(
        floatArrayOf(s, 0f, 0f, 0f, offset, 0f, s, 0f, 0f, offset, 0f, 0f, s, 0f, offset, 0f, 0f, 0f, 1f, 0f)
    )

    private fun softened(alpha: Bitmap): Bitmap {
        val w = alpha.width
        val h = alpha.height
        val down = Bitmap.createScaledBitmap(alpha, max(1, w / 2), max(1, h / 2), true)
        val up = Bitmap.createScaledBitmap(down, w, h, true)
        down.recycle()
        return up
    }

    /** Three box-blur passes (≈ Gaussian) on a small ARGB bitmap. */
    private fun boxBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val a = IntArray(w * h)
        src.getPixels(a, 0, w, 0, 0, w, h)
        val b = IntArray(w * h)
        val r = radius.coerceIn(1, 32)
        repeat(3) {
            pass(a, b, w, h, r, horizontal = true)
            pass(b, a, w, h, r, horizontal = false)
        }
        return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val div = 2 * r + 1
        for (line in 0 until lines) {
            var sr = 0; var sg = 0; var sb = 0
            fun at(k: Int): Int {
                val kk = min(len - 1, max(0, k))
                return if (horizontal) src[line * w + kk] else src[kk * w + line]
            }
            for (k in -r..r) { val p = at(k); sr += (p shr 16) and 0xFF; sg += (p shr 8) and 0xFF; sb += p and 0xFF }
            for (k in 0 until len) {
                val idx = if (horizontal) line * w + k else k * w + line
                dst[idx] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = at(k + r + 1)
                val sub = at(k - r)
                sr += ((add shr 16) and 0xFF) - ((sub shr 16) and 0xFF)
                sg += ((add shr 8) and 0xFF) - ((sub shr 8) and 0xFF)
                sb += (add and 0xFF) - (sub and 0xFF)
            }
        }
    }

    fun close() {
        streamSegmenter.close()
        stillSegmenter.close()
    }

    companion object {
        /** Share of the frame a person must cover before depth is applied. */
        const val MIN_COVERAGE = 0.03f
    }
}
