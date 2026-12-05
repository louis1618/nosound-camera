package io.github.louis1618.nosoundcamera.scan

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How a scanned page is cleaned up (the iOS scanner's filters). */
enum class ScanFilter { COLOR, GRAYSCALE, BLACK_WHITE, PHOTO }

/**
 * Perspective correction: the page's true width/height from the camera geometry, the
 * homography from the output rectangle to the photographed quad, and a bilinear warp.
 */
object DocumentGeometry {

    /**
     * Width/height of the real rectangle seen as [q] in a [w]×[h] photo. Uses the projective
     * method of Zhang & He ("Whiteboard scanning and image enhancement", 2007): the focal length
     * comes from the camera ([focalPx], in pixels of this image) or, if unknown, from the two
     * vanishing points when both are close enough to measure; failing that a typical phone main
     * camera (26 mm equivalent, about 0.75 × the long side) is assumed. Then the ratio follows
     * from the back-projected sides. A tilt about one axis (one pair of sides parallel in the
     * photo) is exactly the case where the focal length cannot be measured but is still needed.
     */
    fun aspectRatio(q: Quad, w: Int, h: Int, focalPx: Float = 0f): Float {
        val cx = w / 2.0
        val cy = h / 2.0
        fun v(p: P) = doubleArrayOf(p.x * w - cx, p.y * h - cy, 1.0)
        val m1 = v(q.tl)
        val m2 = v(q.tr)
        val m3 = v(q.bl)
        val m4 = v(q.br)
        val top = hypot((q.tr.x - q.tl.x) * w, (q.tr.y - q.tl.y) * h)
        val bottom = hypot((q.br.x - q.bl.x) * w, (q.br.y - q.bl.y) * h)
        val left = hypot((q.bl.x - q.tl.x) * w, (q.bl.y - q.tl.y) * h)
        val right = hypot((q.br.x - q.tr.x) * w, (q.br.y - q.tr.y) * h)
        val simple = ((top + bottom) / (left + right)).coerceIn(0.1f, 10f)
        val k2 = dot(cross(m1, m4), m3) / dot(cross(m2, m4), m3)
        val k3 = dot(cross(m1, m4), m2) / dot(cross(m3, m4), m2)
        val n2 = doubleArrayOf(k2 * m2[0] - m1[0], k2 * m2[1] - m1[1], k2 * m2[2] - m1[2])
        val n3 = doubleArrayOf(k3 * m3[0] - m1[0], k3 * m3[1] - m1[1], k3 * m3[2] - m1[2])
        if (!k2.isFinite() || !k3.isFinite()) return simple
        val maxDim = max(w, h).toDouble()
        val f2 = if (focalPx > 0f) {
            focalPx.toDouble() * focalPx
        } else {
            // How near each vanishing point is (image size / its distance from the centre).
            val near2 = abs(n2[2]) * maxDim / hypot(n2[0], n2[1]).coerceAtLeast(1e-9)
            val near3 = abs(n3[2]) * maxDim / hypot(n3[0], n3[1]).coerceAtLeast(1e-9)
            val zz = n2[2] * n3[2]
            val measured = if (abs(zz) > 1e-12) -(n2[0] * n3[0] + n2[1] * n3[1]) / zz else -1.0
            val plausible = measured > 0 && sqrt(measured) in (0.4 * maxDim)..(4 * maxDim)
            if (min(near2, near3) >= 0.05 && plausible) measured else (0.75 * maxDim).let { it * it }
        }
        val num = n2[0] * n2[0] + n2[1] * n2[1] + f2 * n2[2] * n2[2]
        val den = n3[0] * n3[0] + n3[1] * n3[1] + f2 * n3[2] * n3[2]
        if (den <= 0) return simple
        val r = sqrt(num / den).toFloat()
        // Strong disagreement means a bad corner: don't let the estimate run away.
        return if (r.isFinite() && r / simple in 0.6f..1.6f) r else simple
    }

    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    /** Output size: the page's resolution in the photo, with its true aspect, capped at [maxLong]. */
    fun outputSize(q: Quad, w: Int, h: Int, maxLong: Int, focalPx: Float = 0f): Pair<Int, Int> {
        val ratio = aspectRatio(q, w, h, focalPx)
        val left = hypot((q.bl.x - q.tl.x) * w, (q.bl.y - q.tl.y) * h)
        val right = hypot((q.br.x - q.tr.x) * w, (q.br.y - q.tr.y) * h)
        val top = hypot((q.tr.x - q.tl.x) * w, (q.tr.y - q.tl.y) * h)
        val bottom = hypot((q.br.x - q.bl.x) * w, (q.br.y - q.bl.y) * h)
        // Keep the most detailed side's resolution.
        var oh = max(max(left, right), max(top, bottom) / ratio)
        var ow = oh * ratio
        val k = maxLong / max(ow, oh)
        if (k < 1f) { ow *= k; oh *= k }
        return max(16, ow.roundToInt()) to max(16, oh.roundToInt())
    }

    /** Homography (row-major 3×3) mapping each [from] point to the matching [to] point. */
    fun homography(from: List<P>, to: List<P>): DoubleArray {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val (x, y) = from[i].x.toDouble() to from[i].y.toDouble()
            val (u, v) = to[i].x.toDouble() to to[i].y.toDouble()
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        // Gaussian elimination with partial pivoting on the 8×8 system.
        for (col in 0 until 8) {
            var pivot = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            val t = a[col]; a[col] = a[pivot]; a[pivot] = t
            val d = a[col][col]
            if (abs(d) < 1e-12) return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
            for (c in col until 9) a[col][c] /= d
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col]
                if (f == 0.0) continue
                for (c in col until 9) a[r][c] -= f * a[col][c]
            }
        }
        return DoubleArray(9) { if (it < 8) a[it][8] else 1.0 }
    }

    /**
     * Warps the quad [q] of a [sw]×[sh] ARGB image to an [ow]×[oh] rectangle (bilinear, with a
     * small supersample when shrinking so text stays smooth).
     */
    suspend fun warp(src: IntArray, sw: Int, sh: Int, q: Quad, ow: Int, oh: Int): IntArray {
        val corners = q.points.map { P(it.x * (sw - 1), it.y * (sh - 1)) }
        val rect = listOf(P(0f, 0f), P(ow - 1f, 0f), P(ow - 1f, oh - 1f), P(0f, oh - 1f))
        val hm = homography(rect, corners)
        val out = IntArray(ow * oh)
        parallelRows(oh) { y0, y1 ->
            for (y in y0 until y1) {
                for (x in 0 until ow) {
                    val d = hm[6] * x + hm[7] * y + hm[8]
                    val u = ((hm[0] * x + hm[1] * y + hm[2]) / d).toFloat()
                    val v = ((hm[3] * x + hm[4] * y + hm[5]) / d).toFloat()
                    out[y * ow + x] = bilinear(src, sw, sh, u, v)
                }
            }
        }
        return out
    }

    fun bilinear(src: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        val cx = x.coerceIn(0f, w - 1.001f)
        val cy = y.coerceIn(0f, h - 1.001f)
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val fx = cx - x0
        val fy = cy - y0
        val i = y0 * w + x0
        val a = src[i]
        val b = src[i + 1]
        val c = src[i + w]
        val d = src[i + w + 1]
        fun ch(shift: Int): Int {
            val top = ((a shr shift) and 0xFF) * (1 - fx) + ((b shr shift) and 0xFF) * fx
            val bot = ((c shr shift) and 0xFF) * (1 - fx) + ((d shr shift) and 0xFF) * fx
            return (top * (1 - fy) + bot * fy + 0.5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    suspend fun parallelRows(rows: Int, block: (Int, Int) -> Unit) = coroutineScope {
        val n = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val step = (rows + n - 1) / n
        (0 until n).map { k ->
            async(Dispatchers.Default) {
                val y0 = k * step
                val y1 = min(rows, y0 + step)
                if (y0 < y1) block(y0, y1)
            }
        }.awaitAll()
    }
}

/**
 * Cleans a flattened page. The paper's illumination is estimated at low resolution (the
 * brightest value around each cell, so ink doesn't count, then smoothed) and divided out: this
 * removes shadows, vignetting and colour casts so paper becomes white. Then per filter:
 * COLOR keeps ink colours with stretched contrast, GRAYSCALE does the same in grey, BLACK_WHITE
 * thresholds (Otsu on the flattened page) with an anti-aliased ramp so text edges stay smooth.
 */
object DocumentEnhancer {

    suspend fun apply(px: IntArray, w: Int, h: Int, filter: ScanFilter): IntArray {
        if (filter == ScanFilter.PHOTO) return px.copyOf()
        val flat = flatten(px, w, h)
        return when (filter) {
            ScanFilter.COLOR -> levels(flat, w, h, color = true)
            ScanFilter.GRAYSCALE -> levels(flat, w, h, color = false)
            ScanFilter.BLACK_WHITE -> blackWhite(flat, w, h)
            ScanFilter.PHOTO -> px.copyOf()
        }
    }

    /** Divides out the paper's illumination per channel. */
    suspend fun flatten(px: IntArray, w: Int, h: Int): IntArray {
        val cell = max(4, min(w, h) / 64)
        val gw = (w + cell - 1) / cell
        val gh = (h + cell - 1) / cell
        // Per cell: a high percentile of each channel (max is too sensitive to glare specks).
        val bg = Array(3) { FloatArray(gw * gh) }
        val hist = IntArray(256)
        for (gy in 0 until gh) for (gx in 0 until gw) {
            val x0 = gx * cell
            val y0 = gy * cell
            val x1 = min(w, x0 + cell)
            val y1 = min(h, y0 + cell)
            for ((c, shift) in listOf(16, 8, 0).withIndex()) {
                hist.fill(0)
                var n = 0
                for (y in y0 until y1) for (x in x0 until x1) { hist[(px[y * w + x] shr shift) and 0xFF]++; n++ }
                val target = (n * 0.9f).toInt()
                var acc = 0
                var v = 255
                for (i in 0..255) { acc += hist[i]; if (acc >= target) { v = i; break } }
                bg[c][gy * gw + gx] = v.toFloat()
            }
        }
        // Remove ink blobs larger than a cell (max filter), then smooth (box blur twice).
        for (c in 0 until 3) {
            bg[c] = boxBlur(boxBlur(maxFilter(bg[c], gw, gh, 2), gw, gh, 2), gw, gh, 2)
        }
        val out = IntArray(w * h)
        DocumentGeometry.parallelRows(h) { ya, yb ->
            for (y in ya until yb) {
                val gyf = ((y + 0.5f) / cell - 0.5f).coerceIn(0f, gh - 1f)
                val gy0 = gyf.toInt().coerceAtMost(gh - 1)
                val gy1 = min(gh - 1, gy0 + 1)
                val fy = gyf - gy0
                for (x in 0 until w) {
                    val gxf = ((x + 0.5f) / cell - 0.5f).coerceIn(0f, gw - 1f)
                    val gx0 = gxf.toInt().coerceAtMost(gw - 1)
                    val gx1 = min(gw - 1, gx0 + 1)
                    val fx = gxf - gx0
                    val p = px[y * w + x]
                    var rgb = 0xFF shl 24
                    for (c in 0 until 3) {
                        val b = bg[c]
                        val top = b[gy0 * gw + gx0] * (1 - fx) + b[gy0 * gw + gx1] * fx
                        val bot = b[gy1 * gw + gx0] * (1 - fx) + b[gy1 * gw + gx1] * fx
                        val paper = max(24f, top * (1 - fy) + bot * fy)
                        val shift = 16 - 8 * c
                        val v = ((p shr shift) and 0xFF) / paper * 255f
                        rgb = rgb or ((v + 0.5f).toInt().coerceIn(0, 255) shl shift)
                    }
                    out[y * w + x] = rgb
                }
            }
        }
        return out
    }

    private fun maxFilter(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val tmp = FloatArray(w * h)
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0f
            for (d in -r..r) m = max(m, a[y * w + (x + d).coerceIn(0, w - 1)])
            tmp[y * w + x] = m
        }
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0f
            for (d in -r..r) m = max(m, tmp[(y + d).coerceIn(0, h - 1) * w + x])
            out[y * w + x] = m
        }
        return out
    }

    private fun boxBlur(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val tmp = FloatArray(w * h)
        val out = FloatArray(w * h)
        val n = 2 * r + 1f
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (d in -r..r) s += a[y * w + (x + d).coerceIn(0, w - 1)]
            tmp[y * w + x] = s / n
        }
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (d in -r..r) s += tmp[(y + d).coerceIn(0, h - 1) * w + x]
            out[y * w + x] = s / n
        }
        return out
    }

    private fun luma(c: Int) = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8

    /** Stretches ink to black and paper to white; COLOR also lifts ink saturation a little. */
    private suspend fun levels(flat: IntArray, w: Int, h: Int, color: Boolean): IntArray {
        val hist = IntArray(256)
        var i = 0
        val step = max(1, flat.size / 300_000)
        var n = 0
        while (i < flat.size) { hist[luma(flat[i])]++; n++; i += step }
        fun pct(p: Float): Int {
            val t = (n * p).toInt()
            var acc = 0
            for (v in 0..255) { acc += hist[v]; if (acc >= t) return v }
            return 255
        }
        val black = pct(0.01f).coerceAtMost(110).toFloat()
        val white = (pct(0.6f).coerceAtLeast(200) - 4).toFloat()
        val lut = IntArray(256) { v ->
            val t = ((v - black) / (white - black)).coerceIn(0f, 1f)
            // A slight gamma keeps strokes dark and paper clean.
            (255f * Math.pow(t.toDouble(), 1.18).toFloat() + 0.5f).toInt().coerceIn(0, 255)
        }
        val out = IntArray(w * h)
        DocumentGeometry.parallelRows(h) { y0, y1 ->
            for (k in y0 * w until y1 * w) {
                val c = flat[k]
                if (color) {
                    var r = lut[(c shr 16) and 0xFF]
                    var g = lut[(c shr 8) and 0xFF]
                    var b = lut[c and 0xFF]
                    val l = (r * 77 + g * 150 + b * 29) shr 8
                    r = (l + (r - l) * 1.25f).toInt().coerceIn(0, 255)
                    g = (l + (g - l) * 1.25f).toInt().coerceIn(0, 255)
                    b = (l + (b - l) * 1.25f).toInt().coerceIn(0, 255)
                    out[k] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                } else {
                    val v = lut[luma(c)]
                    out[k] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
        }
        return out
    }

    private suspend fun blackWhite(flat: IntArray, w: Int, h: Int): IntArray {
        val grey = IntArray(flat.size) { luma(flat[it]) }
        // Otsu over the flattened page separates ink from paper; bias toward keeping thin strokes.
        val t = (DocumentDetector.otsu(grey) + 12).coerceIn(90, 215)
        val lo = t - 14f
        val hi = t + 14f
        val out = IntArray(w * h)
        DocumentGeometry.parallelRows(h) { y0, y1 ->
            for (k in y0 * w until y1 * w) {
                val s = ((grey[k] - lo) / (hi - lo)).coerceIn(0f, 1f)
                val v = (255f * s * s * (3 - 2 * s)).toInt()
                out[k] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        return out
    }

    /** Mean absolute difference of luma between [a] and [b] (used by tests and auto-capture). */
    fun difference(a: IntArray, b: IntArray): Float {
        var s = 0L
        for (i in a.indices) s += abs(luma(a[i]) - luma(b[i]))
        return s.toFloat() / a.size
    }
}

/** True when the frame-to-frame motion of the detected page is small enough to auto-capture. */
fun stableEnough(history: List<Quad>, tolerance: Float = 0.012f): Boolean =
    history.size >= 2 && history.zipWithNext().all { (a, b) -> a.distance(b) < tolerance }
