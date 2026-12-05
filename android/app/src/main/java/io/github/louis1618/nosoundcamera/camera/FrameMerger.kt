package io.github.louis1618.nosoundcamera.camera

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Multi-frame noise reduction: aligns each new frame to the first one (coarse-to-fine global
 * translation search), rejects moving pixels and keeps a per-pixel running average. Used for
 * regular photos in dim light and for Night mode.
 */
class FrameMerger(first: Bitmap) {
    val width = first.width
    val height = first.height
    private val size = width * height
    private val avg = IntArray(size)
    private val refGreen = ByteArray(size)
    private val counts = ByteArray(size)
    private val scratch = IntArray(size)
    private val refCoarse: IntArray
    private val refMid: IntArray
    private val coarseW = max(8, width / COARSE)
    private val coarseH = max(8, height / COARSE)
    private val midW = max(8, width / MID)
    private val midH = max(8, height / MID)

    var frameCount = 1
        private set

    init {
        first.getPixels(avg, 0, width, 0, 0, width, height)
        for (i in 0 until size) {
            refGreen[i] = ((avg[i] shr 8) and 0xFF).toByte()
            counts[i] = 1
        }
        refCoarse = downsample(avg, COARSE, coarseW, coarseH)
        refMid = downsample(avg, MID, midW, midH)
    }

    /** Adds a frame of the same size. Returns false when it could not be aligned and was skipped. */
    fun add(frame: Bitmap): Boolean {
        if (frame.width != width || frame.height != height) return false
        frame.getPixels(scratch, 0, width, 0, 0, width, height)
        val cur = scratch

        // Coarse search, then refine at mid scale and at full resolution.
        val coarse = downsample(cur, COARSE, coarseW, coarseH)
        val (cdx, cdy) = search(refCoarse, coarse, coarseW, coarseH, 0, 0, 10, 2)
        val mid = downsample(cur, MID, midW, midH)
        val (mdx, mdy) = search(refMid, mid, midW, midH, cdx * COARSE / MID, cdy * COARSE / MID, 3, 2)
        val (dx, dy) = searchFull(cur, mdx * MID, mdy * MID, 2)
        if (abs(dx) > width / 8 || abs(dy) > height / 8) return false

        for (y in 0 until height) {
            val sy = y + dy
            if (sy < 0 || sy >= height) continue
            val row = y * width
            val srow = sy * width
            for (x in 0 until width) {
                val sx = x + dx
                if (sx < 0 || sx >= width) continue
                val p = cur[srow + sx]
                val i = row + x
                val g = (p shr 8) and 0xFF
                val rg = refGreen[i].toInt() and 0xFF
                // Reject pixels that moved between frames (ghost suppression).
                if (abs(g - rg) > 28 + (rg shr 3)) continue
                val n = counts[i].toInt()
                val a = avg[i]
                val n1 = n + 1
                val half = n1 shr 1
                val r = (((a shr 16) and 0xFF) * n + ((p shr 16) and 0xFF) + half) / n1
                val gg = (((a shr 8) and 0xFF) * n + g + half) / n1
                val b = ((a and 0xFF) * n + (p and 0xFF) + half) / n1
                avg[i] = (0xFF shl 24) or (r shl 16) or (gg shl 8) or b
                if (n < 120) counts[i] = n1.toByte()
            }
        }
        frameCount++
        return true
    }

    /**
     * The merged image. [brighten] (0…1) lifts the tone curve for Night mode; [sharpen] restores
     * a little of the micro contrast lost to averaging.
     */
    fun result(brighten: Float = 0f): Bitmap {
        if (brighten > 0.01f) {
            val gamma = 1f - 0.35f * brighten
            val gain = 1f + 0.35f * brighten
            val lut = IntArray(256) { v -> (255f * min(1f, (v / 255f * gain)).pow(gamma)).roundToInt().coerceIn(0, 255) }
            for (i in 0 until size) {
                val a = avg[i]
                avg[i] = (0xFF shl 24) or (lut[(a shr 16) and 0xFF] shl 16) or (lut[(a shr 8) and 0xFF] shl 8) or lut[a and 0xFF]
            }
        }
        return Bitmap.createBitmap(avg, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun downsample(px: IntArray, factor: Int, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        val half = factor / 2
        for (j in 0 until h) {
            val y0 = min(height - 1, j * factor)
            val y1 = min(height - 1, j * factor + half)
            for (i in 0 until w) {
                val x0 = min(width - 1, i * factor)
                val x1 = min(width - 1, i * factor + half)
                out[j * w + i] = (green(px[y0 * width + x0]) + green(px[y0 * width + x1]) +
                    green(px[y1 * width + x0]) + green(px[y1 * width + x1]))
            }
        }
        return out
    }

    private fun green(p: Int) = (p shr 8) and 0xFF

    /** Exhaustive SAD search around (cx, cy) within ±radius on a downsampled pair. */
    private fun search(ref: IntArray, cur: IntArray, w: Int, h: Int, cx: Int, cy: Int, radius: Int, step: Int): Pair<Int, Int> {
        var best = Long.MAX_VALUE
        var bx = cx
        var by = cy
        val mx = w / 6
        val my = h / 6
        for (dy in cy - radius..cy + radius) {
            for (dx in cx - radius..cx + radius) {
                var sad = 0L
                var n = 0
                var y = my
                while (y < h - my) {
                    val sy = y + dy
                    if (sy in 0 until h) {
                        var x = mx
                        while (x < w - mx) {
                            val sx = x + dx
                            if (sx in 0 until w) {
                                sad += abs(ref[y * w + x] - cur[sy * w + sx])
                                n++
                            }
                            x += step
                        }
                    }
                    y += step
                }
                if (n > 0) {
                    val norm = sad * 1024 / n
                    if (norm < best) { best = norm; bx = dx; by = dy }
                }
            }
        }
        return bx to by
    }

    private fun searchFull(cur: IntArray, cx: Int, cy: Int, radius: Int): Pair<Int, Int> {
        var best = Long.MAX_VALUE
        var bx = cx
        var by = cy
        val mx = width / 4
        val my = height / 4
        val step = 6
        for (dy in cy - radius..cy + radius) {
            for (dx in cx - radius..cx + radius) {
                var sad = 0L
                var n = 0
                var y = my
                while (y < height - my) {
                    val sy = y + dy
                    if (sy in 0 until height) {
                        var x = mx
                        while (x < width - mx) {
                            val sx = x + dx
                            if (sx in 0 until width) {
                                sad += abs((refGreen[y * width + x].toInt() and 0xFF) - green(cur[sy * width + sx]))
                                n++
                            }
                            x += step
                        }
                    }
                    y += step
                }
                if (n > 0) {
                    val norm = sad * 1024 / n
                    if (norm < best) { best = norm; bx = dx; by = dy }
                }
            }
        }
        return bx to by
    }

    private companion object {
        const val COARSE = 16
        const val MID = 4
    }
}
