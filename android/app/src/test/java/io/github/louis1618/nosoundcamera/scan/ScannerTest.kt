package io.github.louis1618.nosoundcamera.scan

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

class ScannerTest {

    private fun inside(q: List<P>, x: Float, y: Float): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val a = q[i]
            val b = q[(i + 1) % 4]
            val c = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)
            val s = if (c >= 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    /**
     * A grey photo of a page: textured, unevenly lit table; a lighter page with lines of "text"
     * (drawn in page coordinates, so they follow the perspective).
     */
    private fun scene(w: Int, h: Int, quad: Quad, paper: Int = 215, table: Int = 85, seed: Int = 1): Gray {
        val rnd = Random(seed)
        val pts = quad.points.map { P(it.x * w, it.y * h) }
        val rect = listOf(P(0f, 0f), P(1f, 0f), P(1f, 1f), P(0f, 1f))
        val inv = DocumentGeometry.homography(pts, rect)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val fx = x + 0.5f
            val fy = y + 0.5f
            var v: Int
            if (inside(pts, fx, fy)) {
                val d = inv[6] * fx + inv[7] * fy + inv[8]
                val u = ((inv[0] * fx + inv[1] * fy + inv[2]) / d).toFloat()
                val t = ((inv[3] * fx + inv[4] * fy + inv[5]) / d).toFloat()
                v = paper - (20 * u).toInt()
                val line = ((t - 0.1f) / 0.06f)
                val inLine = t in 0.1f..0.85f && line - line.toInt() < 0.35f && u in 0.1f..(if (line.toInt() % 3 == 2) 0.6f else 0.9f)
                if (inLine && ((u * 60).toInt() % 4 != 3)) v = 50
            } else {
                v = table + (15 * sin(x / 7.0) * cos(y / 11.0)).toInt() + y * 20 / h
            }
            px[y * w + x] = (v + rnd.nextInt(-6, 7)).coerceIn(0, 255)
        }
        return Gray(w, h, px)
    }

    private val truth = Quad(P(0.22f, 0.17f), P(0.79f, 0.23f), P(0.86f, 0.83f), P(0.14f, 0.78f))

    @Test
    fun detectsPerspectivePage() {
        val g = scene(270, 360, truth)
        val r = DocumentDetector.detect(g)
        assertNotNull("no page found", r)
        val err = r!!.quad.distance(truth)
        assertTrue("corner error $err (${r.quad})", err < 0.03f)
    }

    @Test
    fun detectsLowContrastPage() {
        val q = Quad(P(0.18f, 0.12f), P(0.83f, 0.15f), P(0.8f, 0.88f), P(0.2f, 0.85f))
        val g = scene(270, 360, q, paper = 205, table = 150, seed = 7)
        val r = DocumentDetector.detect(g)
        assertNotNull("no page found", r)
        assertTrue("corner error ${r!!.quad.distance(q)}", r.quad.distance(q) < 0.04f)
    }

    @Test
    fun recoversHiddenCorner() {
        // A finger over the bottom-right corner: the corner is rebuilt from the two side lines.
        val q = Quad(P(0.2f, 0.15f), P(0.8f, 0.17f), P(0.83f, 0.85f), P(0.17f, 0.83f))
        val g = scene(270, 360, q, seed = 4)
        for (y in 0 until 360) for (x in 0 until 270) {
            val dx = (x - 0.83f * 270) / (0.11f * 270)
            val dy = (y - 0.85f * 360) / (0.09f * 360)
            if (dx * dx + dy * dy < 1f) g.px[y * 270 + x] = 140 + (10 * sin(x / 3.0)).toInt()
        }
        val r = DocumentDetector.detect(g)
        assertNotNull("no page found", r)
        assertTrue("corner error ${r!!.quad.distance(q)}", r.quad.distance(q) < 0.03f)
    }

    @Test
    fun findsNothingInEmptyTable() {
        val rnd = Random(3)
        val px = IntArray(270 * 360) { 90 + rnd.nextInt(-8, 9) }
        assertEquals(null, DocumentDetector.detect(Gray(270, 360, px)))
    }

    @Test
    fun rejectsImplausibleTrapezoid() {
        // A bright wedge whose left side is a fifth of its right side: no page looks like this
        // (it is how a cabinet front, a rug edge and a screen edge meet in a room).
        val wedge = Quad(P(0.1f, 0.42f), P(0.85f, 0.28f), P(0.85f, 0.92f), P(0.1f, 0.54f))
        assertEquals(null, DocumentDetector.detect(scene(270, 360, wedge, seed = 9)))
    }

    @Test
    fun refineTightensCorners() {
        val g = scene(900, 1200, truth, seed = 5)
        val rough = truth.mapped { P(it.x + 0.008f, it.y - 0.006f) }
        val fine = DocumentDetector.refine(g, rough)
        val err = fine.distance(truth)
        assertTrue("refined error $err vs rough ${rough.distance(truth)}", err < 0.004f)
    }

    @Test
    fun homographyKeepsProjectiveCentre() {
        val rect = listOf(P(0f, 0f), P(100f, 0f), P(100f, 140f), P(0f, 140f))
        val quad = listOf(P(20f, 30f), P(190f, 50f), P(170f, 260f), P(10f, 220f))
        val hm = DocumentGeometry.homography(rect, quad)
        fun map(p: P): P {
            val d = hm[6] * p.x + hm[7] * p.y + hm[8]
            return P(((hm[0] * p.x + hm[1] * p.y + hm[2]) / d).toFloat(), ((hm[3] * p.x + hm[4] * p.y + hm[5]) / d).toFloat())
        }
        for (i in 0 until 4) {
            val m = map(rect[i])
            assertEquals(quad[i].x, m.x, 0.01f)
            assertEquals(quad[i].y, m.y, 0.01f)
        }
        // The rectangle's centre maps to where the quad's diagonals cross.
        val c = map(P(50f, 70f))
        val (a, b, cc, d) = quad
        val t = ((d.x - a.x) * (d.y - b.y) - (d.y - a.y) * (d.x - b.x)) / ((cc.x - a.x) * (d.y - b.y) - (cc.y - a.y) * (d.x - b.x))
        val cross = P(a.x + t * (cc.x - a.x), a.y + t * (cc.y - a.y))
        assertEquals(cross.x, c.x, 0.05f)
        assertEquals(cross.y, c.y, 0.05f)
    }

    /** Projects an A4 page through a pinhole camera tilted by [tiltX]/[tiltY] degrees. */
    private fun projectedPage(ratio: Float, tiltX: Double, tiltY: Double, w: Int, h: Int, f: Double): Quad {
        val ax = Math.toRadians(tiltX)
        val ay = Math.toRadians(tiltY)
        val corners = listOf(-ratio / 2.0 to -0.5, ratio / 2.0 to -0.5, ratio / 2.0 to 0.5, -ratio / 2.0 to 0.5)
        val pts = corners.map { (x0, y0) ->
            // Rotate about X, then Y, then push away from the camera.
            val y1 = y0 * cos(ax)
            val z1 = y0 * sin(ax)
            val x2 = x0 * cos(ay) + z1 * sin(ay)
            val z2 = -x0 * sin(ay) + z1 * cos(ay) + 1.6
            P(((f * x2 / z2 + w / 2.0) / w).toFloat(), ((f * y1 / z2 + h / 2.0) / h).toFloat())
        }
        return Quad(pts[0], pts[1], pts[2], pts[3])
    }

    @Test
    fun recoversTrueAspectRatio() {
        val w = 3000
        val h = 4000
        val a4 = 210f / 297f
        for ((tx, ty) in listOf(25.0 to 0.0, 30.0 to 15.0, 10.0 to -25.0)) {
            val q = projectedPage(a4, tx, ty, w, h, f = 3200.0)
            val r = DocumentGeometry.aspectRatio(q, w, h)
            assertTrue("tilt $tx/$ty: ratio $r vs $a4", abs(r - a4) / a4 < 0.04f)
        }
    }

    @Test
    fun knownFocalLengthGivesExactAspect() {
        val a4 = 210f / 297f
        for ((tx, ty) in listOf(25.0 to 0.0, 40.0 to 0.0, 0.0 to 35.0, 30.0 to 15.0)) {
            val q = projectedPage(a4, tx, ty, 3000, 4000, f = 3200.0)
            val r = DocumentGeometry.aspectRatio(q, 3000, 4000, focalPx = 3200f)
            assertEquals("tilt $tx/$ty", a4, r, a4 * 0.005f)
        }
    }

    @Test
    fun warpFlattensPage() = runBlocking {
        val w = 600
        val h = 800
        val g = scene(w, h, truth, seed = 9)
        val argb = IntArray(w * h) { val v = g.px[it]; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        val out = DocumentGeometry.warp(argb, w, h, truth, 300, 400)
        // Outside the page there was table (~85); every edge pixel of the output must be paper.
        val edge = (0 until 300).map { out[2 * 300 + it] and 0xFF } + (0 until 400).map { out[it * 300 + 2] and 0xFF }
        assertTrue("edge mean ${edge.average()}", edge.average() > 170)
    }

    @Test
    fun enhancerRemovesShadow() = runBlocking {
        val w = 400
        val h = 300
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            // Paper from 235 down to 115 (a shadow across the page) with dark text strokes.
            val paper = 235 - 120 * x / w
            val text = y % 30 in 10..14 && x % 40 < 30
            val v = if (text) (paper * 0.3).toInt() else paper
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val out = DocumentEnhancer.apply(px, w, h, ScanFilter.GRAYSCALE)
        val paper = ArrayList<Int>()
        val ink = ArrayList<Int>()
        for (y in 0 until h) for (x in 20 until w - 20) {
            val v = out[y * w + x] and 0xFF
            if (y % 30 in 10..14 && x % 40 < 30) ink += v else if (y % 30 !in 7..17) paper += v
        }
        val mean = paper.average()
        val spread = paper.maxOrNull()!! - paper.minOrNull()!!
        assertTrue("paper mean $mean", mean > 225)
        assertTrue("paper spread $spread", spread < 30)
        assertTrue("ink ${ink.average()}", ink.average() < 110)
    }

    @Test
    fun blackWhiteIsBinary() = runBlocking {
        val w = 300
        val h = 200
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val v = if (y % 20 in 6..9 && x % 25 < 18) 60 else 200 - 60 * y / h
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val out = DocumentEnhancer.apply(px, w, h, ScanFilter.BLACK_WHITE)
        val mid = out.count { val v = it and 0xFF; v in 50..205 }
        assertTrue("grey pixels $mid", mid < w * h / 10)
        val white = out.count { (it and 0xFF) > 230 }
        assertTrue("white $white", white > w * h / 2)
    }

    @Test
    fun stabilityNeedsStillCorners() {
        val still = List(5) { truth }
        assertTrue(stableEnough(still))
        val moving = List(5) { i -> truth.mapped { P(it.x + i * 0.02f, it.y) } }
        assertTrue(!stableEnough(moving))
    }

    @Test
    fun pdfHasValidStructure() {
        val bytes = ByteArrayOutputStream()
        val pdf = PdfWriter(bytes)
        val fakeJpeg = ByteArray(500) { (it * 7).toByte() }
        pdf.addPage(fakeJpeg, 100, 141, grey = false, pageW = 595f, pageH = 842f, words = listOf(OcrWord("안녕 Hello", 0.1f, 0.1f, 0.5f, 0.14f)))
        pdf.addPage(fakeJpeg, 141, 100, grey = true, pageW = 842f, pageH = 595f)
        pdf.finish("Scan")
        val data = bytes.toByteArray()
        val text = String(data, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.endsWith("%%EOF\n"))
        assertTrue(text.contains("/Count 2"))
        assertTrue(text.contains("/Encoding /Identity-H"))
        // "안" is U+C548: written as a 2-byte CID.
        assertTrue(text.contains("<C548B155002000480065006C006C006F>"))
        val start = text.substringAfterLast("startxref\n").trim().removeSuffix("%%EOF").trim().toInt()
        assertTrue(text.startsWith("xref", start))
        val lines = text.substring(start).lines()
        val count = lines[1].split(" ")[1].toInt()
        for (id in 1 until count) {
            val entry = lines[2 + id]
            if (entry.endsWith("f ")) continue
            val off = entry.substring(0, 10).toInt()
            assertTrue("object $id at $off", text.startsWith("$id 0 obj", off))
        }
    }

    @Test
    fun pageSizeSnapsToA4() {
        val (w, h) = PdfWriter.pageSize(210f / 297f)
        assertEquals(595f, w, 0.5f)
        assertEquals(842f, h, 0.5f)
        val (lw, lh) = PdfWriter.pageSize(297f / 210f)
        assertEquals(842f, lw, 0.5f)
        assertEquals(595f, lh, 0.5f)
        val (rw, rh) = PdfWriter.pageSize(0.4f)
        assertEquals(595f, rw, 0.5f)
        assertEquals(595f / 0.4f, rh, 1f)
    }

    @Test
    fun outputSizeKeepsAspect() {
        val (w, h) = DocumentGeometry.outputSize(truth, 3000, 4000, 3300)
        val r = DocumentGeometry.aspectRatio(truth, 3000, 4000)
        assertEquals(r, w.toFloat() / h, 0.01f)
        assertTrue(maxOf(w, h) <= 3300)
        assertTrue(hypot(w.toFloat(), h.toFloat()) > 1000)
    }
}
