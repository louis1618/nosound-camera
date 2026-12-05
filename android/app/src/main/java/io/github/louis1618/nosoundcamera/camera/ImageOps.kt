package io.github.louis1618.nosoundcamera.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Bitmap and YUV helpers shared by the capture engines. */
object ImageOps {

    /** Rotates clockwise by [rotation] degrees and optionally mirrors horizontally (after rotating). */
    fun orient(src: Bitmap, rotation: Int, mirror: Boolean): Bitmap {
        val r = ((rotation % 360) + 360) % 360
        if (r == 0 && !mirror) return src
        val m = Matrix()
        m.postRotate(r.toFloat())
        if (mirror) m.postScale(-1f, 1f)
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }

    /** Centre crop to the given width/height ratio. */
    fun cropToAspect(src: Bitmap, widthOverHeight: Float): Bitmap {
        val current = src.width.toFloat() / src.height
        if (kotlin.math.abs(current - widthOverHeight) < 0.01f) return src
        val (w, h) = if (current > widthOverHeight) {
            (src.height * widthOverHeight).roundToInt() to src.height
        } else {
            src.width to (src.width / widthOverHeight).roundToInt()
        }
        val out = Bitmap.createBitmap(src, (src.width - w) / 2, (src.height - h) / 2, w, h)
        if (out !== src) src.recycle()
        return out
    }

    fun scaled(src: Bitmap, maxSide: Int): Bitmap {
        val s = maxSide.toFloat() / max(src.width, src.height)
        if (s >= 1f) return src
        return Bitmap.createScaledBitmap(src, max(1, (src.width * s).roundToInt()), max(1, (src.height * s).roundToInt()), true)
    }

    fun copyWithFilter(src: Bitmap, paint: Paint): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }

    /**
     * Maps a pixel of the upright (display-oriented) image to the raw sensor-oriented buffer.
     * Upright = raw rotated clockwise by [rotation].
     */
    class UprightMapper(rawWidth: Int, rawHeight: Int, rotation: Int, val left: Int = 0, val top: Int = 0) {
        val uprightWidth: Int
        val uprightHeight: Int
        private val ax: Int; private val bx: Int; private val cx: Int
        private val ay: Int; private val by: Int; private val cy: Int

        init {
            when (((rotation % 360) + 360) % 360) {
                90 -> { uprightWidth = rawHeight; uprightHeight = rawWidth; ax = 0; bx = 1; cx = 0; ay = -1; by = 0; cy = rawHeight - 1 }
                180 -> { uprightWidth = rawWidth; uprightHeight = rawHeight; ax = -1; bx = 0; cx = rawWidth - 1; ay = 0; by = -1; cy = rawHeight - 1 }
                270 -> { uprightWidth = rawHeight; uprightHeight = rawWidth; ax = 0; bx = -1; cx = rawWidth - 1; ay = 1; by = 0; cy = 0 }
                else -> { uprightWidth = rawWidth; uprightHeight = rawHeight; ax = 1; bx = 0; cx = 0; ay = 0; by = 1; cy = 0 }
            }
        }

        fun rawX(u: Int, v: Int): Int = ax * u + bx * v + cx + left
        fun rawY(u: Int, v: Int): Int = ay * u + by * v + cy + top
    }

    /** Planes of a YUV_420_888 image with random access by raw coordinates. */
    class YuvPlanes(image: ImageProxy) {
        private val y: ByteBuffer = image.planes[0].buffer
        private val u: ByteBuffer = image.planes[1].buffer
        private val v: ByteBuffer = image.planes[2].buffer
        private val yRow = image.planes[0].rowStride
        private val yPix = image.planes[0].pixelStride
        private val uRow = image.planes[1].rowStride
        private val uPix = image.planes[1].pixelStride
        private val vRow = image.planes[2].rowStride
        private val vPix = image.planes[2].pixelStride

        fun luma(x: Int, y: Int): Int = this.y.get(y * yRow + x * yPix).toInt() and 0xFF

        fun argb(x: Int, y: Int): Int {
            val yy = luma(x, y)
            val cx = x shr 1
            val cy = y shr 1
            val uu = (u.get(cy * uRow + cx * uPix).toInt() and 0xFF) - 128
            val vv = (v.get(cy * vRow + cx * vPix).toInt() and 0xFF) - 128
            val r = clamp(yy + ((1436 * vv) shr 10))
            val g = clamp(yy - ((352 * uu + 731 * vv) shr 10))
            val b = clamp(yy + ((1815 * uu) shr 10))
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        private fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v
    }

    /** Small upright ARGB bitmap straight from the YUV planes (used for previews and analysis). */
    fun smallUpright(image: ImageProxy, longSide: Int, rotation: Int = image.imageInfo.rotationDegrees): Bitmap {
        val crop = image.cropRect
        val mapper = UprightMapper(crop.width(), crop.height(), rotation, crop.left, crop.top)
        val scale = longSide.toFloat() / max(mapper.uprightWidth, mapper.uprightHeight)
        val w = max(1, (mapper.uprightWidth * scale).toInt())
        val h = max(1, (mapper.uprightHeight * scale).toInt())
        val planes = YuvPlanes(image)
        val pixels = IntArray(w * h)
        val step = 1f / scale
        for (j in 0 until h) {
            val v = min(mapper.uprightHeight - 1, (j * step).toInt())
            for (i in 0 until w) {
                val u = min(mapper.uprightWidth - 1, (i * step).toInt())
                pixels[j * w + i] = planes.argb(mapper.rawX(u, v), mapper.rawY(u, v))
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Mean luma (0…255) of a subsampled grid of the Y plane. */
    fun meanLuma(image: ImageProxy): Float {
        val plane = image.planes[0]
        val buf = plane.buffer
        val w = image.width
        val h = image.height
        var sum = 0L
        var n = 0
        val sx = max(1, w / 64)
        val sy = max(1, h / 48)
        var y = sy / 2
        while (y < h) {
            var x = sx / 2
            while (x < w) {
                sum += buf.get(y * plane.rowStride + x * plane.pixelStride).toInt() and 0xFF
                n++
                x += sx
            }
            y += sy
        }
        return if (n == 0) 0f else sum.toFloat() / n
    }
}
