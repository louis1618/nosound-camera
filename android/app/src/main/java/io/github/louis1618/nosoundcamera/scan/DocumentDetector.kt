package io.github.louis1618.nosoundcamera.scan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A point in normalised image coordinates (0..1). */
data class P(val x: Float, val y: Float) {
    operator fun minus(o: P) = P(x - o.x, y - o.y)
    operator fun plus(o: P) = P(x + o.x, y + o.y)
    operator fun times(k: Float) = P(x * k, y * k)
}

/** Document corners, clockwise from top-left, in normalised image coordinates. */
data class Quad(val tl: P, val tr: P, val br: P, val bl: P) {
    val points: List<P> get() = listOf(tl, tr, br, bl)

    /** Area as a fraction of the image. */
    fun area(): Float {
        val p = points
        var s = 0f
        for (i in 0 until 4) {
            val a = p[i]
            val b = p[(i + 1) % 4]
            s += a.x * b.y - b.x * a.y
        }
        return abs(s) / 2f
    }

    fun lerp(o: Quad, t: Float): Quad = Quad(tl + (o.tl - tl) * t, tr + (o.tr - tr) * t, br + (o.br - br) * t, bl + (o.bl - bl) * t)

    /** Largest corner movement between two quads. */
    fun distance(o: Quad): Float = points.zip(o.points).maxOf { (a, b) -> hypot(a.x - b.x, a.y - b.y) }

    fun isConvex(): Boolean {
        val p = points
        var sign = 0
        for (i in 0 until 4) {
            val a = p[i]
            val b = p[(i + 1) % 4]
            val c = p[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
            if (s == 0) return false
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    /** Interior angles in degrees, measured in pixels of a [w]×[h] image. */
    fun angles(w: Float, h: Float): List<Float> {
        val p = points.map { P(it.x * w, it.y * h) }
        return (0 until 4).map { i ->
            val prev = p[(i + 3) % 4] - p[i]
            val next = p[(i + 1) % 4] - p[i]
            val d = (prev.x * next.x + prev.y * next.y) / (hypot(prev.x, prev.y) * hypot(next.x, next.y)).coerceAtLeast(1e-6f)
            Math.toDegrees(acos(d.coerceIn(-1f, 1f).toDouble())).toFloat()
        }
    }

    fun mapped(f: (P) -> P) = Quad(f(tl), f(tr), f(br), f(bl))

    companion object {
        val FULL = Quad(P(0f, 0f), P(1f, 0f), P(1f, 1f), P(0f, 1f))

        /** Orders four points clockwise starting at the top-left one. */
        fun ordered(pts: List<P>): Quad {
            require(pts.size == 4)
            val cx = pts.sumOf { it.x.toDouble() }.toFloat() / 4
            val cy = pts.sumOf { it.y.toDouble() }.toFloat() / 4
            val sorted = pts.sortedBy { atan2(it.y - cy, it.x - cx) }
            val start = sorted.indices.minBy { sorted[it].x + sorted[it].y }
            val r = (0 until 4).map { sorted[(start + it) % 4] }
            return Quad(r[0], r[1], r[2], r[3])
        }
    }
}

/** An 8-bit grey image. */
class Gray(val w: Int, val h: Int, val px: IntArray) {
    operator fun get(x: Int, y: Int) = px[y * w + x]

    companion object {
        fun fromArgb(argb: IntArray, w: Int, h: Int) = Gray(w, h, IntArray(w * h) { i ->
            val c = argb[i]
            (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
        })
    }
}

/**
 * Finds a document (a page, card, receipt or whiteboard) in a small grey frame. Three kinds of
 * candidates: connected Canny edge contours and the brightest (Otsu) region, each reduced to the
 * largest quadrilateral on its convex hull; and quadrilaterals built from pairs of straight lines
 * (a gradient-oriented Hough transform), which recover a side from a partial segment, so pages
 * with a hidden corner, a finger over an edge or a low-contrast border are still found.
 * Candidates are scored per side by edge support and by brightness polarity (the page is lighter,
 * or darker, than its surroundings on every side; a row of text inside the page is not), then by
 * size and squareness. [refine] fits each side to the strongest edge in a high-resolution image.
 */
object DocumentDetector {
    class Result(val quad: Quad, val score: Float)

    const val MIN_AREA = 0.08f
    private const val MIN_SCORE = 0.42f
    private const val MIN_SIDE_RATIO = 0.45f

    fun detect(gray: Gray): Result? {
        val w = gray.w
        val h = gray.h
        if (w < 16 || h < 16) return null
        val blurred = gaussian(gray)
        val edges = canny(blurred)
        val support = dilate(edges, w, h)
        val candidates = ArrayList<Quad>()
        // A: edge contours (closed with a dilation so small gaps don't split a page outline).
        for (comp in components(support, w, h, minCount = (w + h) / 2)) {
            hullQuad(comp, w, h)?.let { candidates += it }
        }
        // B: the bright region (paper is usually lighter than the table it's on).
        brightRegion(blurred)?.let { pts -> hullQuad(pts, w, h)?.let { candidates += it } }
        // C: pairs of straight lines.
        candidates += houghQuads(houghLines(edges, blurred), w, h)
        var best: Result? = null
        for (q in candidates) {
            val s = score(q, support, blurred, w, h)
            if (s > MIN_SCORE && (best == null || s > best.score)) best = Result(q, s)
        }
        return best
    }

    // MARK: scoring

    fun score(q: Quad, edges: BooleanArray, g: Gray, w: Int, h: Int): Float {
        if (!q.isConvex()) return 0f
        val area = q.area()
        if (area < MIN_AREA || area > 0.995f) return 0f
        val angles = q.angles(w.toFloat(), h.toFloat())
        if (angles.any { it < 40f || it > 140f }) return 0f
        val p = q.points
        // Perspective makes opposite sides of a page differ only so much; lines that merely
        // happen to meet (furniture, a rug, a screen) often make one side a fraction of the other.
        val len = FloatArray(4) { i -> hypot((p[(i + 1) % 4].x - p[i].x) * w, (p[(i + 1) % 4].y - p[i].y) * h) }
        if (min(len[0], len[2]) < MIN_SIDE_RATIO * max(len[0], len[2]) || min(len[1], len[3]) < MIN_SIDE_RATIO * max(len[1], len[3])) return 0f
        val cx = p.sumOf { it.x.toDouble() }.toFloat() / 4 * (w - 1)
        val cy = p.sumOf { it.y.toDouble() }.toFloat() / 4 * (h - 1)
        // Brightness steps across each side (inside minus outside).
        val steps = (0 until 4).map { sideSteps(g, p[it], p[(it + 1) % 4], cx, cy) }
        val sign = if (steps.sumOf { s -> s.sumOf { it.toDouble() } } >= 0) 1f else -1f
        var total = 0f
        var worst = 1f
        for (i in 0 until 4) {
            val edge = sideSupport(p[i], p[(i + 1) % 4], edges, w, h)
            val st = steps[i]
            val polarity = if (st.isEmpty()) 0.5f else st.count { it * sign > 3f }.toFloat() / st.size
            val s = 0.5f * edge + 0.5f * polarity
            total += s
            worst = min(worst, s)
        }
        if (worst < 0.3f) return 0f
        val support = total / 4f
        // Prefer near-rectangles a little (a page seen at an angle is rarely extreme).
        val squareness = 1f - angles.maxOf { abs(it - 90f) } / 120f
        return support * (0.55f + 0.45f * sqrt(area)) * (0.8f + 0.2f * squareness)
    }

    /** Inside-minus-outside brightness 3 px either side of the side a→b, along it. */
    private fun sideSteps(g: Gray, a: P, b: P, cx: Float, cy: Float): FloatArray {
        val w = g.w
        val h = g.h
        val ax = a.x * (w - 1)
        val ay = a.y * (h - 1)
        val dx = b.x * (w - 1) - ax
        val dy = b.y * (h - 1) - ay
        val len = hypot(dx, dy)
        if (len < 1f) return FloatArray(0)
        var nx = -dy / len
        var ny = dx / len
        if ((cx - (ax + dx / 2)) * nx + (cy - (ay + dy / 2)) * ny < 0) { nx = -nx; ny = -ny }
        val off = 3f
        val n = 40
        val out = FloatArray(n)
        var k = 0
        for (i in 3 until n - 3) {
            val t = i / (n - 1f)
            val px = ax + dx * t
            val py = ay + dy * t
            if (px < off || py < off || px >= w - off || py >= h - off) continue
            out[k++] = sample(g, px + nx * off, py + ny * off) - sample(g, px - nx * off, py - ny * off)
        }
        return out.copyOf(k)
    }

    private fun sideSupport(a: P, b: P, edges: BooleanArray, w: Int, h: Int): Float {
        val n = 48
        var hits = 0
        var count = 0
        // Sides lying on the frame border have no edge to see: count them as half supported.
        val onBorder = (a.x < 0.01f && b.x < 0.01f) || (a.x > 0.99f && b.x > 0.99f) || (a.y < 0.01f && b.y < 0.01f) || (a.y > 0.99f && b.y > 0.99f)
        if (onBorder) return 0.5f
        for (k in 4 until n - 4) {
            val t = k / (n - 1f)
            val x = ((a.x + (b.x - a.x) * t) * (w - 1)).roundToInt()
            val y = ((a.y + (b.y - a.y) * t) * (h - 1)).roundToInt()
            if (x !in 0 until w || y !in 0 until h) continue
            count++
            if (edges[y * w + x]) hits++
        }
        return if (count == 0) 0f else hits.toFloat() / count
    }

    // MARK: candidates

    /** A line x·cos θ + y·sin θ = ρ (pixels) with its Hough votes. */
    class Line(val theta: Float, val rho: Float, val votes: Int)

    private const val THETA_BINS = 90 // 2° each over [0, π)

    /**
     * Straight lines in [edges]: each edge pixel votes only near its own gradient direction
     * (±8°), which keeps the accumulator clean; peaks are local maxima over 5×5 bins.
     */
    fun houghLines(edges: BooleanArray, g: Gray, maxLines: Int = 24): List<Line> {
        val w = g.w
        val h = g.h
        val diag = hypot(w.toFloat(), h.toFloat()).toInt() + 1
        val rhoBins = diag + 1 // 2 px each over [-diag, diag]
        val acc = IntArray(THETA_BINS * rhoBins)
        val cos = FloatArray(THETA_BINS) { kotlin.math.cos((it + 0.5f) * PI.toFloat() / THETA_BINS) }
        val sin = FloatArray(THETA_BINS) { kotlin.math.sin((it + 0.5f) * PI.toFloat() / THETA_BINS) }
        val p = g.px
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            if (!edges[i]) continue
            val gx = (p[i - w + 1] + 2 * p[i + 1] + p[i + w + 1]) - (p[i - w - 1] + 2 * p[i - 1] + p[i + w - 1])
            val gy = (p[i + w - 1] + 2 * p[i + w] + p[i + w + 1]) - (p[i - w - 1] + 2 * p[i - w] + p[i - w + 1])
            var th = atan2(gy.toFloat(), gx.toFloat())
            if (th < 0) th += PI.toFloat()
            val tb = (th / PI.toFloat() * THETA_BINS).toInt().coerceIn(0, THETA_BINS - 1)
            for (d in -4..4) {
                val t = (tb + d + THETA_BINS) % THETA_BINS
                val r = ((x * cos[t] + y * sin[t] + diag) / 2f).toInt()
                if (r in 0 until rhoBins) acc[t * rhoBins + r]++
            }
        }
        val minVotes = max(15, (min(w, h) * 0.12f).toInt())
        val peaks = ArrayList<Line>()
        for (t in 0 until THETA_BINS) for (r in 0 until rhoBins) {
            val v = acc[t * rhoBins + r]
            if (v < minVotes) continue
            var isMax = true
            loop@ for (dt in -2..2) for (dr in -2..2) {
                if (dt == 0 && dr == 0) continue
                val tt = (t + dt + THETA_BINS) % THETA_BINS
                val rr = r + dr
                if (rr !in 0 until rhoBins) continue
                val o = acc[tt * rhoBins + rr]
                // Ties go to the first bin so a flat peak yields one line.
                if (o > v || (o == v && (dt < 0 || (dt == 0 && dr < 0)))) { isMax = false; break@loop }
            }
            if (isMax) peaks += Line((t + 0.5f) * PI.toFloat() / THETA_BINS, r * 2f - diag + 1f, v)
        }
        return peaks.sortedByDescending { it.votes }.take(maxLines)
    }

    private fun cross(l1: Line, l2: Line): P? {
        val a1 = kotlin.math.cos(l1.theta); val b1 = kotlin.math.sin(l1.theta)
        val a2 = kotlin.math.cos(l2.theta); val b2 = kotlin.math.sin(l2.theta)
        val det = a1 * b2 - a2 * b1
        if (abs(det) < 1e-4f) return null
        return P((l1.rho * b2 - l2.rho * b1) / det, (a1 * l2.rho - a2 * l1.rho) / det)
    }

    /** Quads from two near-horizontal and two near-vertical lines, corners inside the frame. */
    fun houghQuads(lines: List<Line>, w: Int, h: Int): List<Quad> {
        val quarter = PI.toFloat() / 4
        val horizontal = lines.filter { it.theta >= quarter && it.theta < 3 * quarter }.take(10)
        val vertical = lines.filter { it.theta < quarter || it.theta >= 3 * quarter }.take(10)
        val out = ArrayList<Quad>()
        for (i in horizontal.indices) for (j in i + 1 until horizontal.size) {
            for (k in vertical.indices) for (l in k + 1 until vertical.size) {
                val pts = ArrayList<P>(4)
                for (hl in listOf(horizontal[i], horizontal[j])) for (vl in listOf(vertical[k], vertical[l])) {
                    val c = cross(hl, vl) ?: break
                    if (c.x < -0.03f * w || c.x > 1.03f * w || c.y < -0.03f * h || c.y > 1.03f * h) break
                    pts += P(c.x.coerceIn(0f, w - 1f) / (w - 1), c.y.coerceIn(0f, h - 1f) / (h - 1))
                }
                if (pts.size == 4) out += Quad.ordered(pts)
            }
        }
        return out
    }

    /** The largest quadrilateral with corners on the convex hull of [pts] (pixel coords). */
    fun hullQuad(pts: IntArray, w: Int, h: Int): Quad? {
        val hull = convexHull(pts)
        if (hull.size < 4 * 2) return null
        val reduced = simplify(hull, 16)
        val n = reduced.size / 2
        if (n < 4) return null
        var bestArea = 0.0
        var best: IntArray? = null
        for (i in 0 until n) for (j in i + 1 until n) for (k in j + 1 until n) for (l in k + 1 until n) {
            val a = polyArea(reduced, intArrayOf(i, j, k, l))
            if (a > bestArea) {
                bestArea = a
                best = intArrayOf(i, j, k, l)
            }
        }
        val idx = best ?: return null
        val hullArea = polyArea(reduced, IntArray(n) { it })
        if (hullArea <= 0 || bestArea / hullArea < 0.85) return null
        val corners = idx.map { P(reduced[it * 2] / (w - 1f), reduced[it * 2 + 1] / (h - 1f)) }
        return Quad.ordered(corners)
    }

    private fun polyArea(xy: IntArray, idx: IntArray): Double {
        var s = 0.0
        for (m in idx.indices) {
            val a = idx[m]
            val b = idx[(m + 1) % idx.size]
            s += xy[a * 2].toDouble() * xy[b * 2 + 1] - xy[b * 2].toDouble() * xy[a * 2 + 1]
        }
        return abs(s) / 2
    }

    /** Andrew's monotone chain over interleaved x,y; returns the hull as interleaved x,y. */
    fun convexHull(pts: IntArray): IntArray {
        val n = pts.size / 2
        if (n < 3) return pts
        val order = (0 until n).sortedWith(compareBy({ pts[it * 2] }, { pts[it * 2 + 1] }))
        val hull = IntArray(2 * n * 2)
        var k = 0
        fun cross(o: Int, a: Int, bx: Int, by: Int): Long {
            val ox = hull[o * 2].toLong()
            val oy = hull[o * 2 + 1].toLong()
            return (hull[a * 2] - ox) * (by - oy) - (hull[a * 2 + 1] - oy) * (bx - ox)
        }
        for (i in order) {
            val x = pts[i * 2]
            val y = pts[i * 2 + 1]
            while (k >= 2 && cross(k - 2, k - 1, x, y) <= 0) k--
            hull[k * 2] = x; hull[k * 2 + 1] = y; k++
        }
        val lower = k + 1
        for (i in order.indices.reversed().drop(1)) {
            val p = order[i]
            val x = pts[p * 2]
            val y = pts[p * 2 + 1]
            while (k >= lower && cross(k - 2, k - 1, x, y) <= 0) k--
            hull[k * 2] = x; hull[k * 2 + 1] = y; k++
        }
        return hull.copyOf((k - 1) * 2)
    }

    /** Drops hull vertices that add the least area until at most [max] remain. */
    private fun simplify(hull: IntArray, max: Int): IntArray {
        val xs = ArrayList<Int>()
        val ys = ArrayList<Int>()
        for (i in 0 until hull.size / 2) { xs += hull[i * 2]; ys += hull[i * 2 + 1] }
        while (xs.size > max) {
            var drop = 0
            var least = Long.MAX_VALUE
            for (i in xs.indices) {
                val a = (i + xs.size - 1) % xs.size
                val b = (i + 1) % xs.size
                val tri = abs((xs[i] - xs[a]).toLong() * (ys[b] - ys[a]) - (ys[i] - ys[a]).toLong() * (xs[b] - xs[a]))
                if (tri < least) { least = tri; drop = i }
            }
            xs.removeAt(drop); ys.removeAt(drop)
        }
        return IntArray(xs.size * 2) { if (it % 2 == 0) xs[it / 2] else ys[it / 2] }
    }

    /** Connected components (8-neighbour) of at least [minCount] pixels, as interleaved x,y. */
    fun components(mask: BooleanArray, w: Int, h: Int, minCount: Int): List<IntArray> {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val out = ArrayList<IntArray>()
        val buf = IntArray(w * h)
        for (start in 0 until w * h) {
            if (!mask[start] || seen[start]) continue
            var sp = 0
            var n = 0
            stack[sp++] = start
            seen[start] = true
            while (sp > 0) {
                val p = stack[--sp]
                buf[n++] = p
                val x = p % w
                val y = p / w
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val q = ny * w + nx
                    if (mask[q] && !seen[q]) { seen[q] = true; stack[sp++] = q }
                }
            }
            if (n >= minCount) {
                // Hull only needs the outline: keep every pixel but it's cheap enough at this size.
                out += IntArray(n * 2) { if (it % 2 == 0) buf[it / 2] % w else buf[it / 2] / w }
            }
        }
        return out.sortedByDescending { it.size }.take(6)
    }

    /** Boundary pixels of the largest bright (Otsu) region, as interleaved x,y. */
    private fun brightRegion(g: Gray): IntArray? {
        val t = otsu(g.px)
        val w = g.w
        val h = g.h
        val mask = BooleanArray(w * h) { g.px[it] > t }
        val opened = dilate(erode(mask, w, h), w, h)
        val comps = components(opened, w, h, minCount = (w * h * MIN_AREA).toInt())
        val biggest = comps.firstOrNull() ?: return null
        return biggest
    }

    fun otsu(px: IntArray): Int {
        val hist = IntArray(256)
        for (v in px) hist[v.coerceIn(0, 255)]++
        val total = px.size.toDouble()
        var sum = 0.0
        for (i in 0..255) sum += i * hist[i].toDouble()
        var sumB = 0.0
        var wB = 0.0
        var best = 0.0
        var t = 127
        for (i in 0..255) {
            wB += hist[i]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += i * hist[i].toDouble()
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; t = i }
        }
        return t
    }

    // MARK: filters

    fun gaussian(g: Gray): Gray {
        val w = g.w
        val h = g.h
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        // 1 4 6 4 1 separable kernel.
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val a = g.px[row + (x - 2).coerceIn(0, w - 1)]
                val b = g.px[row + (x - 1).coerceIn(0, w - 1)]
                val c = g.px[row + x]
                val d = g.px[row + (x + 1).coerceIn(0, w - 1)]
                val e = g.px[row + (x + 2).coerceIn(0, w - 1)]
                tmp[row + x] = a + 4 * b + 6 * c + 4 * d + e
            }
        }
        for (y in 0 until h) for (x in 0 until w) {
            val a = tmp[(y - 2).coerceIn(0, h - 1) * w + x]
            val b = tmp[(y - 1).coerceIn(0, h - 1) * w + x]
            val c = tmp[y * w + x]
            val d = tmp[(y + 1).coerceIn(0, h - 1) * w + x]
            val e = tmp[(y + 2).coerceIn(0, h - 1) * w + x]
            out[y * w + x] = (a + 4 * b + 6 * c + 4 * d + e + 128) shr 8
        }
        return Gray(w, h, out)
    }

    /** Canny edges with thresholds taken from the gradient distribution. */
    fun canny(g: Gray): BooleanArray {
        val w = g.w
        val h = g.h
        val mag = IntArray(w * h)
        val dir = ByteArray(w * h)
        val hist = IntArray(2048)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val p = g.px
            val gx = (p[i - w + 1] + 2 * p[i + 1] + p[i + w + 1]) - (p[i - w - 1] + 2 * p[i - 1] + p[i + w - 1])
            val gy = (p[i + w - 1] + 2 * p[i + w] + p[i + w + 1]) - (p[i - w - 1] + 2 * p[i - w] + p[i - w + 1])
            val m = abs(gx) + abs(gy)
            mag[i] = m
            hist[m.coerceAtMost(2047)]++
            // Quantised direction: 0 = horizontal gradient, 1 = 45°, 2 = vertical, 3 = 135°.
            val ax = abs(gx)
            val ay = abs(gy)
            dir[i] = when {
                ay * 5 < ax * 2 -> 0
                ax * 5 < ay * 2 -> 2
                (gx > 0) == (gy > 0) -> 1
                else -> 3
            }
        }
        var acc = 0
        val target = ((w - 2) * (h - 2) * 0.86).toInt()
        var p86 = 0
        for (v in 0 until 2048) { acc += hist[v]; if (acc >= target) { p86 = v; break } }
        val high = max(60, p86)
        val low = (high * 0.45f).toInt()
        val nms = IntArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val m = mag[i]
            if (m < low) continue
            val (a, b) = when (dir[i].toInt()) {
                0 -> mag[i - 1] to mag[i + 1]
                2 -> mag[i - w] to mag[i + w]
                1 -> mag[i - w - 1] to mag[i + w + 1]
                else -> mag[i - w + 1] to mag[i + w - 1]
            }
            if (m >= a && m >= b) nms[i] = m
        }
        val out = BooleanArray(w * h)
        val stack = IntArray(w * h)
        for (i in 0 until w * h) {
            if (nms[i] < high || out[i]) continue
            var sp = 0
            stack[sp++] = i
            out[i] = true
            while (sp > 0) {
                val p = stack[--sp]
                val x = p % w
                val y = p / w
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val q = ny * w + nx
                    if (!out[q] && nms[q] >= low) { out[q] = true; stack[sp++] = q }
                }
            }
        }
        return out
    }

    fun dilate(m: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            if (!m[y * w + x]) continue
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx
                val ny = y + dy
                if (nx in 0 until w && ny in 0 until h) out[ny * w + nx] = true
            }
        }
        return out
    }

    fun erode(m: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            var all = true
            loop@ for (dy in -1..1) for (dx in -1..1) {
                if (!m[(y + dy) * w + x + dx]) { all = false; break@loop }
            }
            out[y * w + x] = all
        }
        return out
    }

    // MARK: refinement

    /**
     * Snaps each side of [q] to the strongest nearby edge in [g] (a larger image than the one it
     * was found in): sample along the side, search along its normal for the gradient peak
     * (sub-pixel), fit a line through the peaks with outliers dropped, intersect the lines.
     */
    fun refine(g: Gray, q: Quad): Quad {
        val w = g.w
        val h = g.h
        val pts = q.points.map { P(it.x * (w - 1), it.y * (h - 1)) }
        val reach = max(4f, max(w, h) * 0.02f)
        val lines = ArrayList<FloatArray?>() // a, b, c with a x + b y + c = 0, (a, b) unit
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val len = hypot(b.x - a.x, b.y - a.y)
            if (len < 8f) { lines += null; continue }
            val tx = (b.x - a.x) / len
            val ty = (b.y - a.y) / len
            val nx = -ty
            val ny = tx
            val found = ArrayList<P>()
            val samples = 40
            for (k in 3 until samples - 3) {
                val t = k / (samples - 1f)
                val px = a.x + (b.x - a.x) * t
                val py = a.y + (b.y - a.y) * t
                var bestV = 0f
                var bestD = 0f
                var prev = sample(g, px - nx * (reach + 1), py - ny * (reach + 1))
                var d = -reach
                val vals = ArrayList<Float>()
                while (d <= reach) {
                    val v = sample(g, px + nx * d, py + ny * d)
                    vals += abs(v - prev)
                    prev = v
                    d += 1f
                }
                for (m in vals.indices) {
                    if (vals[m] > bestV) { bestV = vals[m]; bestD = -reach + m - 0.5f }
                }
                val m = vals.indexOfFirst { it == bestV }
                if (m in 1 until vals.lastIndex) {
                    // Parabolic peak for sub-pixel position.
                    val l = vals[m - 1]
                    val r = vals[m + 1]
                    val den = l - 2 * bestV + r
                    if (den < 0f) bestD += (0.5f * (l - r) / den).coerceIn(-0.5f, 0.5f)
                }
                if (bestV >= 12f) found += P(px + nx * bestD, py + ny * bestD)
            }
            lines += fitLine(found)
        }
        val out = ArrayList<P>()
        for (i in 0 until 4) {
            val prev = lines[(i + 3) % 4]
            val cur = lines[i]
            val p = if (prev != null && cur != null) intersect(prev, cur) else null
            out += if (p != null && hypot(p.x - pts[i].x, p.y - pts[i].y) < reach * 2.5f) p else pts[i]
        }
        val refined = Quad(out[0], out[1], out[2], out[3]).mapped { P((it.x / (w - 1)).coerceIn(0f, 1f), (it.y / (h - 1)).coerceIn(0f, 1f)) }
        return if (refined.isConvex()) refined else q
    }

    private fun sample(g: Gray, x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, g.w - 1.001f)
        val cy = y.coerceIn(0f, g.h - 1.001f)
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val fx = cx - x0
        val fy = cy - y0
        val a = g[x0, y0]
        val b = g[x0 + 1, y0]
        val c = g[x0, y0 + 1]
        val d = g[x0 + 1, y0 + 1]
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy
    }

    /** Total least squares line through [pts], refitted without points more than 1.5 px off. */
    private fun fitLine(pts: List<P>): FloatArray? {
        var use = pts
        var line: FloatArray? = null
        repeat(2) {
            if (use.size < 6) return line
            val mx = use.sumOf { it.x.toDouble() } / use.size
            val my = use.sumOf { it.y.toDouble() } / use.size
            var sxx = 0.0
            var syy = 0.0
            var sxy = 0.0
            for (p in use) {
                val dx = p.x - mx
                val dy = p.y - my
                sxx += dx * dx; syy += dy * dy; sxy += dx * dy
            }
            // Normal = eigenvector of the smallest eigenvalue of the scatter matrix.
            val theta = 0.5 * atan2(2 * sxy, sxx - syy)
            val dx = kotlin.math.cos(theta)
            val dy = kotlin.math.sin(theta)
            val a = (-dy).toFloat()
            val b = dx.toFloat()
            val c = (-(a * mx + b * my)).toFloat()
            line = floatArrayOf(a, b, c)
            use = use.filter { abs(a * it.x + b * it.y + c) < 1.5f }
        }
        return line
    }

    private fun intersect(l1: FloatArray, l2: FloatArray): P? {
        val det = l1[0] * l2[1] - l2[0] * l1[1]
        if (abs(det) < 1e-4f) return null
        val x = (l1[1] * l2[2] - l2[1] * l1[2]) / det
        val y = (l2[0] * l1[2] - l1[0] * l2[2]) / det
        return P(x, y)
    }
}
