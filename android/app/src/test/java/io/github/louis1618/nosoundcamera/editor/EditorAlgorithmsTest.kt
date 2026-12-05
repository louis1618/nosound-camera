package io.github.louis1618.nosoundcamera.editor

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class EditorAlgorithmsTest {
    private fun image(w: Int, h: Int, seed: Long = 3, scale: Float = 1f): IntArray {
        val rnd = Random(seed)
        return IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            // A gradient with some colour noise: covers shadows, mid-tones and highlights.
            val base = ((x + y) * 255f / (w + h) * scale).toInt()
            val r = (base + rnd.nextInt(30) - 15).coerceIn(0, 255)
            val g = (base * 0.9f + rnd.nextInt(30) - 15).toInt().coerceIn(0, 255)
            val b = (base * 0.7f + rnd.nextInt(30) - 15).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private fun meanLuma(px: IntArray): Double =
        px.sumOf { c -> (((c shr 16) and 0xFF) * 0.299 + ((c shr 8) and 0xFF) * 0.587 + (c and 0xFF) * 0.114) } / px.size

    private fun meanChroma(px: IntArray): Double = px.sumOf { c ->
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        (maxOf(r, g, b) - minOf(r, g, b)).toDouble()
    } / px.size

    @Test
    fun identityEditLeavesPixelsUnchanged() = runBlocking {
        val px = image(64, 48)
        val copy = px.copyOf()
        ColorPipeline.process(copy, 64, 48, PhotoEdit())
        assertArrayEquals(px, copy)
    }

    @Test
    fun exposureAndBrightnessMoveTheMean() = runBlocking {
        val px = image(64, 48)
        val up = px.copyOf().also { ColorPipeline.process(it, 64, 48, PhotoEdit(adjust = Adjustments(exposure = 0.5f))) }
        val down = px.copyOf().also { ColorPipeline.process(it, 64, 48, PhotoEdit(adjust = Adjustments(exposure = -0.5f))) }
        val base = meanLuma(px)
        assertTrue("exposure up ${meanLuma(up)} vs $base", meanLuma(up) > base + 10)
        assertTrue("exposure down ${meanLuma(down)} vs $base", meanLuma(down) < base - 10)
        val bright = px.copyOf().also { ColorPipeline.process(it, 64, 48, PhotoEdit(adjust = Adjustments(brightness = 0.6f))) }
        assertTrue(meanLuma(bright) > base + 5)
    }

    @Test
    fun saturationAndMono() = runBlocking {
        val px = image(64, 48)
        val more = px.copyOf().also { ColorPipeline.process(it, 64, 48, PhotoEdit(adjust = Adjustments(saturation = 0.8f))) }
        val mono = px.copyOf().also { ColorPipeline.process(it, 64, 48, PhotoEdit(filter = PhotoFilter.MONO)) }
        assertTrue(meanChroma(more) > meanChroma(px) * 1.3)
        assertTrue("mono chroma ${meanChroma(mono)}", meanChroma(mono) < 2.5)
    }

    @Test
    fun filterIntensityZeroIsOriginal() = runBlocking {
        val px = image(32, 32)
        val copy = px.copyOf()
        ColorPipeline.process(copy, 32, 32, PhotoEdit(filter = PhotoFilter.VIVID_WARM, filterIntensity = 0f))
        assertArrayEquals(px, copy)
    }

    @Test
    fun autoEnhanceBrightensADarkPhotoAndStaysInRange() {
        val dark = image(120, 80, scale = 0.35f)
        val a = ColorPipeline.autoEnhance(dark)
        assertTrue("exposure ${a.exposure}", a.exposure > 0.1f)
        for (k in AdjustKey.entries) assertTrue("$k=${a[k]}", a[k] in -1f..1f)
        val bright = image(120, 80)
        val b = ColorPipeline.autoEnhance(bright)
        assertTrue(abs(b.exposure) < a.exposure)
    }

    @Test
    fun fitAspectGivesTheRequestedPixelRatio() {
        val canvas = 4f / 3f
        for (target in listOf(1f, 16f / 9f, 9f / 16f, 4f / 5f)) {
            val g = fitAspect(Geometry(), target, canvas)
            val ratio = g.cropWidth / g.cropHeight * canvas
            assertEquals(target, ratio, 0.001f)
            assertTrue(g.cropLeft >= 0f && g.cropTop >= 0f && g.cropRight <= 1f && g.cropBottom <= 1f)
            assertTrue("fills one side", abs(g.cropWidth - 1f) < 1e-4 || abs(g.cropHeight - 1f) < 1e-4)
        }
    }

    @Test
    fun dragCropKeepsBoundsMinimumAndRatio() {
        val g = dragCrop(Geometry(), Handle.TL, 0.9f, 0.9f, null)
        assertTrue(g.cropWidth >= 0.08f - 1e-5 && g.cropHeight >= 0.08f - 1e-5)
        val moved = dragCrop(Geometry(cropLeft = 0.2f, cropRight = 0.6f, cropTop = 0.2f, cropBottom = 0.6f), Handle.MOVE, 0.9f, -0.9f, null)
        assertEquals(0.4f, moved.cropWidth, 1e-5f)
        assertEquals(1f, moved.cropRight, 1e-5f)
        assertEquals(0f, moved.cropTop, 1e-5f)
        val locked = dragCrop(Geometry(cropLeft = 0.1f, cropRight = 0.5f, cropTop = 0.1f, cropBottom = 0.5f), Handle.BR, 0.2f, 0f, 1f)
        assertEquals(locked.cropWidth, locked.cropHeight, 1e-5f)
    }

    // MARK: video

    private fun edit(vararg clips: Clip) = VideoEdit(clips = clips.toList())

    @Test
    fun locateAndSplitFollowSpeedAndOrder() {
        val e = edit(Clip(1, 0, 4000), Clip(2, 6000, 8000, speed = 2f))
        assertEquals(5000L, e.durationMs)
        assertEquals(0 to 1000L, e.locate(1000))
        assertEquals(1 to 7000L, e.locate(4500))
        assertEquals(4000L, e.clipStart(1))
        val s = e.split(4500)
        assertNotNull(s)
        s!!
        assertEquals(3, s.clips.size)
        assertEquals(7000L, s.clips[1].endMs)
        assertEquals(7000L, s.clips[2].startMs)
        assertEquals(e.durationMs, s.durationMs)
        // Too close to an edge: no 20 ms slivers.
        assertNull(e.split(20))
    }

    @Test
    fun outputSizeForCanvasModes() {
        val e = edit(Clip(1, 0, 1000))
        assertEquals(1920 to 1080, e.outputSize(1920, 1080))
        assertEquals(1080 to 1920, e.copy(quarterTurns = 1).outputSize(1920, 1080))
        assertEquals(1080 to 1080, e.copy(aspect = 1f, fill = true).outputSize(1920, 1080))
        assertEquals(1920 to 1920, e.copy(aspect = 1f, fill = false).outputSize(1920, 1080))
        val (w, h) = e.copy(aspect = 9f / 16f, fill = true).outputSize(1920, 1080)
        assertEquals(9f / 16f, w.toFloat() / h, 0.01f)
        assertTrue(w % 2 == 0 && h % 2 == 0)
    }

    @Test
    fun identityAndLutCube() {
        val e = edit(Clip(1, 0, 5000))
        assertTrue(e.isIdentity(5000))
        assertTrue(!e.copy(muted = true).isIdentity(5000))
        assertNull(VideoPipeline.colorCube(e))
        val cube = VideoPipeline.colorCube(e.copy(adjust = Adjustments(exposure = 0.4f)))
        assertNotNull(cube)
        cube!!
        assertEquals(33, cube.size)
        // Brighter mid grey, black stays near black, order is [r][g][b].
        val mid = cube[16][16][16] and 0xFF
        assertTrue("mid $mid", mid > 128)
        assertTrue((cube[0][0][0] and 0xFF) < 20)
        val red = cube[32][0][0]
        assertTrue(((red shr 16) and 0xFF) > ((red shr 8) and 0xFF))
    }
}
