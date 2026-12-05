package io.github.louis1618.nosoundcamera.camera

import java.util.Random
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sweeps a synthetic scene past a virtual camera and checks that the stitched panorama is long
 * enough and matches the scene (registration and painting are right), in both directions.
 */
class PanoramaStitcherTest {
    private val sw = 5600
    private val sh = 1150
    private val fw = 720
    private val fh = 960
    private val scene = makeScene(sw, sh, 7)

    private class ArrayFrame(val px: IntArray, val stride: Int, val x0: Int, val y0: Int, override val width: Int, override val height: Int) : PanoFrame {
        override fun argb(u: Int, v: Int): Int = px[(y0 + v) * stride + x0 + u]
        override fun luma(u: Int, v: Int): Int {
            val p = argb(u, v)
            return (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
        }
    }

    private fun sweep(positions: List<Pair<Int, Int>>, initial: PanoDirection): Triple<PanoramaStitcher, PanoCrop?, IntArrayPanoCanvas?> {
        var canvas: IntArrayPanoCanvas? = null
        val st = PanoramaStitcher(initial, 0f, { w, h -> IntArrayPanoCanvas(w, h).also { canvas = it } }, maxWidthInFrames = 6.5f)
        for ((x, y) in positions) {
            if (st.onFrame(ArrayFrame(scene, sw, x, y, fw, fh))) break
        }
        return Triple(st, st.finish(), canvas)
    }

    private fun positions(forward: Boolean): List<Pair<Int, Int>> {
        val rnd = Random(3)
        val list = ArrayList<Pair<Int, Int>>()
        var x = if (forward) 60 else sw - fw - 60
        var i = 0
        while (x in 40..(sw - fw - 40)) {
            val y = 90 + (8 * sin(i / 9.0)).toInt()
            list += x to y
            x += (if (forward) 1 else -1) * (22 + rnd.nextInt(9))
            i++
        }
        return list
    }

    /** Smallest mean channel error of the panorama against the scene over plausible offsets. */
    private fun matchError(out: IntArray, w: Int, h: Int, mirrored: Boolean): Pair<Float, Int> {
        fun outPx(x: Int, y: Int) = out[y * w + (if (mirrored) w - 1 - x else x)]
        var best = Float.MAX_VALUE
        var bestDx = 0
        for (dy in 60..130 step 2) {
            for (dx in 0..(sw - w) step 2) {
                var err = 0L
                var n = 0
                var y = 10
                while (y < h - 10) {
                    var x = 10
                    while (x < w - 10) {
                        val a = outPx(x, y)
                        val b = scene[(y + dy) * sw + x + dx]
                        err += abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) + abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) + abs((a and 0xFF) - (b and 0xFF))
                        n += 3
                        x += 37
                    }
                    y += 41
                }
                val e = err.toFloat() / n
                if (e < best) { best = e; bestDx = dx }
            }
        }
        return best to bestDx
    }

    private fun crop(canvas: IntArrayPanoCanvas, c: PanoCrop): IntArray {
        val out = IntArray(c.width * c.height)
        canvas.read(out, c.left, c.top, c.width, c.height)
        return out
    }

    @Test
    fun leftToRightSweepIsStitchedAccurately() {
        val (st, c, canvas) = sweep(positions(forward = true), PanoDirection.LEFT_TO_RIGHT)
        assertNotNull("panorama too short", c)
        c!!
        assertEquals(PanoDirection.LEFT_TO_RIGHT, st.direction)
        assertTrue("width ${c.width}", c.width > fw * 4)
        assertTrue("height ${c.height}", c.height > fh * 8 / 10)
        val (err, _) = matchError(crop(canvas!!, c), c.width, c.height, mirrored = false)
        assertTrue("mean error $err", err < 14f)
    }

    @Test
    fun rightToLeftSweepIsDetectedAndStitched() {
        // The arrow says left-to-right but the user turns the other way.
        val (st, c, canvas) = sweep(positions(forward = false), PanoDirection.LEFT_TO_RIGHT)
        assertNotNull("panorama too short", c)
        c!!
        assertEquals(PanoDirection.RIGHT_TO_LEFT, st.direction)
        assertTrue(c.mirrored)
        assertTrue("width ${c.width}", c.width > fw * 4)
        val (err, _) = matchError(crop(canvas!!, c), c.width, c.height, mirrored = true)
        assertTrue("mean error $err", err < 14f)
    }

    @Test
    fun tooShortSweepGivesNothing() {
        val (_, c, _) = sweep(positions(forward = true).take(6), PanoDirection.LEFT_TO_RIGHT)
        assertEquals(null, c)
    }

    companion object {
        fun makeScene(w: Int, h: Int, seed: Long): IntArray {
            val rnd = Random(seed)
            val px = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val r = (110 + 60 * sin(x / 53.0) + 30 * sin(y / 41.0)).toInt().coerceIn(0, 255)
                val g = (120 + 50 * sin(x / 71.0 + 1) + 40 * sin((x + y) / 97.0)).toInt().coerceIn(0, 255)
                val b = (130 + 70 * sin(y / 63.0 + 2) + 20 * sin(x / 29.0)).toInt().coerceIn(0, 255)
                px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            repeat(900) {
                val rw = 20 + rnd.nextInt(160)
                val rh = 20 + rnd.nextInt(160)
                val rx = rnd.nextInt(w - rw)
                val ry = rnd.nextInt(h - rh)
                val color = (0xFF shl 24) or rnd.nextInt(0xFFFFFF)
                for (y in ry until ry + rh) for (x in rx until rx + rw) px[y * w + x] = color
            }
            return px
        }
    }
}
