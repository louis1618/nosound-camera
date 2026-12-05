package io.github.louis1618.nosoundcamera.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.camera.core.ImageProxy
import kotlin.math.max

/**
 * A YUV_420_888 camera frame copied out of the ImageProxy (so the proxy can be closed at once)
 * and read upright. [load] reuses the buffers, so a few instances can be cycled per sweep.
 */
class YuvPanoFrame : PanoFrame {
    private var y = ByteArray(0)
    private var u = ByteArray(0)
    private var v = ByteArray(0)
    private var yRow = 0
    private var yPix = 1
    private var uRow = 0
    private var uPix = 1
    private var vRow = 0
    private var vPix = 1
    private var mapper = ImageOps.UprightMapper(1, 1, 0)
    private var w = 0
    private var h = 0

    override val width: Int get() = w
    override val height: Int get() = h

    fun load(image: ImageProxy, rotation: Int = image.imageInfo.rotationDegrees): YuvPanoFrame {
        val crop = image.cropRect
        mapper = ImageOps.UprightMapper(crop.width(), crop.height(), rotation, crop.left, crop.top)
        w = mapper.uprightWidth
        h = mapper.uprightHeight
        val planes = image.planes
        yRow = planes[0].rowStride; yPix = planes[0].pixelStride
        uRow = planes[1].rowStride; uPix = planes[1].pixelStride
        vRow = planes[2].rowStride; vPix = planes[2].pixelStride
        y = copy(planes[0], y)
        u = copy(planes[1], u)
        v = copy(planes[2], v)
        return this
    }

    private fun copy(plane: ImageProxy.PlaneProxy, reuse: ByteArray): ByteArray {
        val buf = plane.buffer
        buf.rewind()
        val n = buf.remaining()
        val out = if (reuse.size == n) reuse else ByteArray(n)
        buf.get(out, 0, n)
        buf.rewind()
        return out
    }

    override fun luma(u: Int, v: Int): Int {
        val x = mapper.rawX(u, v)
        val yy = mapper.rawY(u, v)
        return y[yy * yRow + x * yPix].toInt() and 0xFF
    }

    override fun argb(u: Int, v: Int): Int {
        val x = mapper.rawX(u, v)
        val yy = mapper.rawY(u, v)
        val l = y[yy * yRow + x * yPix].toInt() and 0xFF
        val cx = x shr 1
        val cy = yy shr 1
        val ui = cy * uRow + cx * uPix
        val vi = cy * vRow + cx * vPix
        val cu = (if (ui < this.u.size) this.u[ui].toInt() and 0xFF else 128) - 128
        val cv = (if (vi < this.v.size) this.v[vi].toInt() and 0xFF else 128) - 128
        val r = clamp(l + ((1436 * cv) shr 10))
        val g = clamp(l - ((352 * cu + 731 * cv) shr 10))
        val b = clamp(l + ((1815 * cu) shr 10))
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun clamp(x: Int) = if (x < 0) 0 else if (x > 255) 255 else x
}

/** Panorama canvas in native (Bitmap) memory, so long sweeps do not fill the Java heap. */
class BitmapPanoCanvas(override val width: Int, override val height: Int) : PanoCanvas {
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    override fun write(pixels: IntArray, x: Int, y: Int, w: Int, h: Int) {
        bitmap.setPixels(pixels, 0, w, x, y, w, h)
    }

    override fun read(pixels: IntArray, x: Int, y: Int, w: Int, h: Int) {
        bitmap.getPixels(pixels, 0, w, x, y, w, h)
    }

    /** A strip-sized preview of what has been painted (sweep order, mirrored back if needed). */
    fun preview(paintedWidth: Int, mirrored: Boolean, height: Int = 120): Bitmap? {
        if (paintedWidth <= 0) return null
        val scale = height.toFloat() / this.height
        val w = max(1, (paintedWidth * scale).toInt())
        val out = Bitmap.createBitmap(w, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (mirrored) canvas.concat(Matrix().apply { postScale(-1f, 1f, w / 2f, height / 2f) })
        canvas.drawBitmap(bitmap, Rect(0, 0, paintedWidth, this.height), RectF(0f, 0f, w.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** Crops (and un-mirrors) the finished panorama. The canvas bitmap is recycled. */
    fun extract(crop: PanoCrop): Bitmap {
        val m = Matrix()
        if (crop.mirrored) m.postScale(-1f, 1f)
        val out = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width, crop.height, m, false)
        if (out !== bitmap) bitmap.recycle()
        return out
    }
}

/** What the panorama guide shows. */
data class PanoProgress(val fraction: Float, val drift: Float, val tooFast: Boolean, val preview: Bitmap?)
