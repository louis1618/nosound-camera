package io.github.louis1618.nosoundcamera.camera

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PanoProgress(val fraction: Float, val drift: Float, val tooFast: Boolean, val preview: Bitmap?)

/**
 * Sweep panorama: each frame is registered against the last key frame (translation search on a
 * quarter-resolution luma image), and a vertical slit around the frame centre is painted into
 * the canvas with a feathered seam. The result is cropped to the band every slit covered.
 */
class PanoramaStitcher(
    private val direction: PanoDirection,
    private val onProgress: (PanoProgress) -> Unit,
) {
    private var rotation = -1
    private var frameW = 0
    private var frameH = 0
    private var margin = 0
    private var canvasW = 0
    private var canvasH = 0
    private var pixels: IntArray? = null

    private var keyLuma: IntArray? = null
    private var keyPos = 0
    private var keyQ = 0
    private var lastShift = 0
    private var paintedTo = 0
    private var minQ = 0
    private var maxQ = 0
    private var strips = 0
    private var lastPos = 0
    private var lastQ = 0
    private var lastFrameShift = 0
    private val lw get() = frameW / SCALE
    private val lh get() = frameH / SCALE

    var finished = false
        private set

    /** Processes a frame on the analysis thread. Returns true when the sweep reached its end. */
    fun onFrame(image: ImageProxy): Boolean {
        if (finished) return true
        if (rotation < 0) {
            rotation = image.imageInfo.rotationDegrees
            val mapper = ImageOps.UprightMapper(image.cropRect.width(), image.cropRect.height(), rotation)
            frameW = mapper.uprightWidth and 3.inv()
            frameH = mapper.uprightHeight and 3.inv()
            margin = frameH / 8
            canvasW = frameW * 6
            canvasH = frameH + 2 * margin
            pixels = IntArray(canvasW * canvasH)
        }
        val planes = ImageOps.YuvPlanes(image)
        val mapper = ImageOps.UprightMapper(image.cropRect.width(), image.cropRect.height(), rotation, image.cropRect.left, image.cropRect.top)
        val luma = luma(planes, mapper)

        val key = keyLuma
        if (key == null) {
            // First frame: paint its left half.
            keyLuma = luma
            keyPos = 0; keyQ = 0; lastPos = 0; lastQ = 0
            paint(planes, mapper, 0, 0, 0, frameW / 2)
            paintedTo = frameW / 2
            report(false)
            return false
        }

        val predicted = lastShift + lastFrameShift
        val (s, t) = register(key, luma, predicted)
        val pos = keyPos + s
        val q = keyQ + t
        val frameShift = pos - lastPos
        lastFrameShift = frameShift.coerceIn(-frameW / 8, frameW / 8)
        lastPos = pos
        lastQ = q
        lastShift = s
        val tooFast = abs(frameShift) > frameW / 10

        if (pos + frameW / 2 > paintedTo + STRIP_MIN && abs(q) < margin) {
            val from = paintedTo - FEATHER - pos
            val to = frameW / 2
            paint(planes, mapper, pos, q, from, to)
            paintedTo = pos + to
            minQ = min(minQ, q); maxQ = max(maxQ, q)
            keyLuma = luma; keyPos = pos; keyQ = q; lastShift = 0
            strips++
        }
        val done = paintedTo + frameW / 2 >= canvasW
        report(tooFast)
        if (done) finished = true
        return done
    }

    /** Paints the rest of the last frame and returns the cropped panorama (upright). */
    fun finish(lastFrame: ImageProxy?): Bitmap? {
        finished = true
        val px = pixels ?: return null
        if (lastFrame != null && keyLuma != null) {
            val planes = ImageOps.YuvPlanes(lastFrame)
            val mapper = ImageOps.UprightMapper(lastFrame.cropRect.width(), lastFrame.cropRect.height(), rotation, lastFrame.cropRect.left, lastFrame.cropRect.top)
            if (abs(lastQ) < margin && lastPos + frameW / 2 > paintedTo) {
                val end = min(frameW, canvasW - lastPos)
                paint(planes, mapper, lastPos, lastQ, paintedTo - FEATHER - lastPos, end)
                paintedTo = lastPos + end
                minQ = min(minQ, lastQ); maxQ = max(maxQ, lastQ)
            }
        }
        val width = paintedTo.coerceIn(1, canvasW)
        if (width < frameW * 3 / 2) return null
        val top = margin + maxQ
        val bottom = margin + minQ + frameH
        val height = (bottom - top).coerceAtLeast(1)
        val out = Bitmap.createBitmap(px, top * canvasW, canvasW, width, height, Bitmap.Config.ARGB_8888)
        pixels = null
        return if (direction == PanoDirection.RIGHT_TO_LEFT) ImageOps.orient(out, 0, true) else out
    }

    private fun report(tooFast: Boolean) {
        val fraction = (paintedTo.toFloat() / canvasW).coerceIn(0f, 1f)
        val drift = (lastQ.toFloat() / margin).coerceIn(-1f, 1f)
        val preview = if (strips % 3 == 0) previewBitmap() else null
        onProgress(PanoProgress(fraction, drift, tooFast, preview))
    }

    private fun previewBitmap(): Bitmap? {
        val px = pixels ?: return null
        val h = 96
        val scale = canvasH.toFloat() / h
        val w = max(1, (paintedTo / scale).toInt())
        val out = IntArray(w * h)
        for (j in 0 until h) {
            val y = min(canvasH - 1, (j * scale).toInt())
            for (i in 0 until w) out[j * w + i] = px[y * canvasW + min(canvasW - 1, (i * scale).toInt())]
        }
        val bmp = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        return if (direction == PanoDirection.RIGHT_TO_LEFT) ImageOps.orient(bmp, 0, true) else bmp
    }

    private fun u(uUpright: Int): Int = if (direction == PanoDirection.RIGHT_TO_LEFT) frameW - 1 - uUpright else uUpright

    private fun luma(planes: ImageOps.YuvPlanes, mapper: ImageOps.UprightMapper): IntArray {
        val w = lw
        val h = lh
        val out = IntArray(w * h)
        for (j in 0 until h) {
            val v = j * SCALE + SCALE / 2
            for (i in 0 until w) {
                val uu = u(i * SCALE + SCALE / 2)
                out[j * w + i] = planes.luma(mapper.rawX(uu, v), mapper.rawY(uu, v))
            }
        }
        return out
    }

    /** Returns (s, t) in full-res pixels so that current(u, v) ≈ key(u + s, v + t). */
    private fun register(key: IntArray, cur: IntArray, predicted: Int): Pair<Int, Int> {
        val w = lw
        val h = lh
        val ps = predicted / SCALE
        var best = Long.MAX_VALUE
        var bs = ps
        var bt = 0
        val radiusX = 10
        val radiusY = 6
        for (t in -radiusY..radiusY) {
            for (s in ps - radiusX..ps + radiusX) {
                var sad = 0L
                var n = 0
                var y = h / 8
                while (y < h - h / 8) {
                    val ky = y + t
                    if (ky in 0 until h) {
                        var x = w / 8
                        while (x < w - w / 8) {
                            val kx = x + s
                            if (kx in 0 until w) {
                                sad += abs(cur[y * w + x] - key[ky * w + kx])
                                n++
                            }
                            x += 2
                        }
                    }
                    y += 2
                }
                if (n > (w * h) / 40) {
                    val norm = sad * 256 / n
                    if (norm < best) { best = norm; bs = s; bt = t }
                }
            }
        }
        return (bs * SCALE) to (bt * SCALE)
    }

    /** Paints frame columns [from, to) at canvas offset (pos, q) with a feathered left edge. */
    private fun paint(planes: ImageOps.YuvPlanes, mapper: ImageOps.UprightMapper, pos: Int, q: Int, from: Int, to: Int) {
        val px = pixels ?: return
        val start = max(0, from)
        val end = min(frameW, to)
        if (end <= start) return
        val featherEnd = from + FEATHER
        for (col in start until end) {
            val cx = pos + col
            if (cx < 0 || cx >= canvasW) continue
            val uu = u(col)
            val alpha = if (col < featherEnd) ((col - from).toFloat() / FEATHER).coerceIn(0f, 1f) else 1f
            for (v in 0 until frameH) {
                val cy = v + q + margin
                if (cy < 0 || cy >= canvasH) continue
                val p = planes.argb(mapper.rawX(uu, v), mapper.rawY(uu, v))
                val i = cy * canvasW + cx
                px[i] = if (alpha >= 1f || px[i] == 0) p else blend(px[i], p, alpha)
            }
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val r = (((a shr 16) and 0xFF) * (1 - t) + ((b shr 16) and 0xFF) * t).roundToInt()
        val g = (((a shr 8) and 0xFF) * (1 - t) + ((b shr 8) and 0xFF) * t).roundToInt()
        val bl = ((a and 0xFF) * (1 - t) + (b and 0xFF) * t).roundToInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    private companion object {
        const val SCALE = 4
        const val FEATHER = 24
        const val STRIP_MIN = 48
    }
}
