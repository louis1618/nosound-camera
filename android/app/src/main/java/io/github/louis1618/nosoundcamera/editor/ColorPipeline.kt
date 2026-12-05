package io.github.louis1618.nosoundcamera.editor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The colour and detail stages of the photo editor on packed ARGB pixels. Pure Kotlin (no
 * Android types) so it runs in unit tests; work is split across cores by rows.
 *
 * Tone is done with lookup tables: a per-channel curve (exposure, black point, brightness,
 * contrast, fade) and a luminance curve (highlights, shadows, brilliance) applied as a ratio so
 * hues are kept. Then white balance, saturation/vibrance, vignette and grain per pixel; then
 * sharpening, definition (local contrast) and noise reduction from box-blurred copies.
 */
object ColorPipeline {

    /** User adjustments plus the filter's, scaled by the filter intensity. */
    fun effective(edit: PhotoEdit): Adjustments {
        val a = edit.adjust
        val f = edit.filter.adjust
        val k = edit.filterIntensity.coerceIn(0f, 1f)
        fun m(user: Float, filter: Float) = (user + filter * k).coerceIn(-1f, 1f)
        return Adjustments(
            exposure = m(a.exposure, f.exposure),
            brilliance = m(a.brilliance, f.brilliance),
            highlights = m(a.highlights, f.highlights),
            shadows = m(a.shadows, f.shadows),
            contrast = m(a.contrast, f.contrast),
            brightness = m(a.brightness, f.brightness),
            blackPoint = m(a.blackPoint, f.blackPoint),
            saturation = m(a.saturation, f.saturation),
            vibrance = m(a.vibrance, f.vibrance),
            warmth = m(a.warmth, f.warmth + edit.filter.warm),
            tint = m(a.tint, f.tint),
            sharpness = m(a.sharpness, f.sharpness).coerceAtLeast(0f),
            definition = m(a.definition, f.definition),
            noiseReduction = m(a.noiseReduction, f.noiseReduction).coerceAtLeast(0f),
            vignette = m(a.vignette, f.vignette),
            grain = m(a.grain, f.grain).coerceAtLeast(0f),
            fade = m(a.fade, f.fade).coerceAtLeast(0f),
        )
    }

    class Plan(
        val tone: IntArray,
        /** Luminance ratio × 1024 for each luma 0..255. */
        val lumaRatio: IntArray,
        val rGain: Int,
        val gGain: Int,
        val bGain: Int,
        val saturation: Float,
        val vibrance: Float,
        val mono: Float,
        val vignette: Float,
        val grain: Float,
        val sharpness: Float,
        val definition: Float,
        val noiseReduction: Float,
    ) {
        val needsColorPass: Boolean
            get() = !toneIsIdentity || rGain != 1024 || gGain != 1024 || bGain != 1024 ||
                saturation != 0f || vibrance != 0f || mono != 0f || vignette != 0f || grain != 0f
        private val toneIsIdentity = tone.indices.all { tone[it] == it } && lumaRatio.all { it == 1024 }
        val needsDetailPass: Boolean get() = sharpness > 0.001f || abs(definition) > 0.001f || noiseReduction > 0.001f
    }

    fun plan(edit: PhotoEdit): Plan {
        val a = effective(edit)
        val tone = IntArray(256) { i -> (toneCurve(i / 255f, a) * 255f + 0.5f).toInt().coerceIn(0, 255) }
        val ratio = IntArray(256) { i ->
            if (i == 0) {
                1024
            } else {
                val l = i / 255f
                val out = lumaCurve(l, a)
                (out / l * 1024f).toInt().coerceIn(0, 8 * 1024)
            }
        }
        val w = a.warmth
        val t = a.tint
        val r = (1f + 0.13f * w + 0.04f * t)
        val g = (1f + 0.015f * w - 0.11f * t)
        val b = (1f - 0.13f * w + 0.04f * t)
        val mono = if (edit.filter.mono) edit.filterIntensity.coerceIn(0f, 1f) else 0f
        return Plan(
            tone = tone,
            lumaRatio = ratio,
            rGain = (r * 1024).toInt(),
            gGain = (g * 1024).toInt(),
            bGain = (b * 1024).toInt(),
            saturation = a.saturation,
            vibrance = a.vibrance,
            mono = mono,
            vignette = a.vignette,
            grain = a.grain,
            sharpness = a.sharpness,
            definition = a.definition,
            noiseReduction = a.noiseReduction,
        )
    }

    private fun srgbToLinear(c: Float) = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    private fun linearToSrgb(c: Float) = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1f / 2.4f) - 0.055f
    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /** Per-channel tone curve on an sRGB value (0..1). */
    fun toneCurve(x0: Float, a: Adjustments): Float {
        var x = x0
        // Exposure: in linear light, ±2 EV, with a soft shoulder instead of hard clipping.
        if (a.exposure != 0f) {
            var lin = srgbToLinear(x) * 2f.pow(a.exposure * 2f)
            if (lin > 0.8f) lin = 0.8f + 0.2f * tanh((lin - 0.8f) / 0.2f)
            x = linearToSrgb(lin.coerceIn(0f, 1f))
        }
        // Black point: crush (positive) or lift (negative) the blacks.
        if (a.blackPoint != 0f) {
            val bp = a.blackPoint * 0.16f
            x = if (bp > 0) ((x - bp) / (1f - bp)).coerceIn(0f, 1f) else x * (1f + bp) - bp
        }
        // Brightness: a midtone gamma that leaves black and white in place.
        if (a.brightness != 0f) x = x.coerceIn(0f, 1f).pow(2f.pow(-a.brightness * 0.75f))
        // Contrast: an S-curve pivoting on mid grey.
        if (a.contrast != 0f) {
            val k = 2f.pow(a.contrast * 1.15f)
            x = x.coerceIn(0f, 1f)
            x = if (x < 0.5f) 0.5f * (2f * x).pow(k) else 1f - 0.5f * (2f * (1f - x)).pow(k)
        }
        // Fade: lifted, milky blacks.
        if (a.fade > 0f) x = x + (0.14f + x * 0.84f - x) * a.fade
        return x.coerceIn(0f, 1f)
    }

    /** Luminance curve: highlights, shadows and brilliance (which also adds a little contrast). */
    fun lumaCurve(l: Float, a: Adjustments): Float {
        val shadows = a.shadows + a.brilliance * 0.55f
        val highlights = a.highlights - a.brilliance * 0.45f
        var out = l
        if (shadows != 0f) {
            val wgt = (1f - smoothstep(0f, 0.62f, l)) * min(1f, sqrt(l) * 2.2f)
            out += shadows * 0.32f * wgt
        }
        if (highlights != 0f) {
            val wgt = smoothstep(0.38f, 1f, l)
            out += highlights * 0.3f * wgt
        }
        if (a.brilliance != 0f) {
            // Gentle midtone contrast on top of the shadow/highlight balance.
            out += a.brilliance * 0.08f * (l - 0.5f) * (1f - abs(2f * l - 1f))
        }
        return out.coerceIn(0f, 1f)
    }

    /** Runs the colour stage in place on rows [y0, y1). */
    fun colorRows(px: IntArray, width: Int, height: Int, y0: Int, y1: Int, p: Plan) {
        val tone = p.tone
        val ratio = p.lumaRatio
        val sat = p.saturation
        val vib = p.vibrance
        val mono = p.mono
        val cx = width / 2f
        val cy = height / 2f
        val maxD = sqrt(cx * cx + cy * cy)
        val vig = p.vignette
        val grain = p.grain * 22f
        for (y in y0 until y1) {
            val dy = (y - cy) / maxD
            var i = y * width
            for (x in 0 until width) {
                val c = px[i]
                var r = tone[(c shr 16) and 0xFF]
                var g = tone[(c shr 8) and 0xFF]
                var b = tone[c and 0xFF]
                // Luminance curve as a ratio keeps the hue.
                val l0 = (r * 77 + g * 150 + b * 29) shr 8
                val k = ratio[l0]
                if (k != 1024) {
                    r = (r * k) shr 10
                    g = (g * k) shr 10
                    b = (b * k) shr 10
                }
                r = (r * p.rGain) shr 10
                g = (g * p.gGain) shr 10
                b = (b * p.bGain) shr 10
                if (sat != 0f || vib != 0f || mono != 0f) {
                    val l = (r * 77 + g * 150 + b * 29) shr 8
                    val mx = max(r, max(g, b))
                    val mn = min(r, min(g, b))
                    val chroma = (mx - mn) / 255f
                    // Vibrance boosts muted colours more than saturated ones.
                    var s = 1f + sat + vib * (1f - chroma) * (if (vib > 0) 1.1f else 0.9f)
                    s *= (1f - mono)
                    if (s < 0f) s = 0f
                    r = (l + (r - l) * s).toInt()
                    g = (l + (g - l) * s).toInt()
                    b = (l + (b - l) * s).toInt()
                }
                if (vig != 0f) {
                    val dx = (x - cx) / maxD
                    val d = sqrt(dx * dx + dy * dy)
                    val w = smoothstep(0.35f, 1.05f, d)
                    if (vig > 0) {
                        val f = 1f - vig * 0.75f * w
                        r = (r * f).toInt(); g = (g * f).toInt(); b = (b * f).toInt()
                    } else {
                        val f = -vig * 0.55f * w
                        r += ((255 - r) * f).toInt(); g += ((255 - g) * f).toInt(); b += ((255 - b) * f).toInt()
                    }
                }
                if (grain > 0f) {
                    val n = (hash(x, y) - 0.5f) * grain
                    r += n.toInt(); g += n.toInt(); b += n.toInt()
                }
                px[i] = (c and 0xFF000000.toInt()) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(b)
                i++
            }
        }
    }

    private fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v

    private fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 65535f
    }

    /** Colour + detail stages over the whole image, using every core. */
    suspend fun process(px: IntArray, width: Int, height: Int, edit: PhotoEdit) {
        val p = plan(edit)
        if (p.needsColorPass) parallelRows(height) { y0, y1 -> colorRows(px, width, height, y0, y1, p) }
        if (p.needsDetailPass) detail(px, width, height, p)
    }

    /** Sharpening (radius 1), definition (large-radius local contrast) and noise reduction. */
    private suspend fun detail(px: IntArray, width: Int, height: Int, p: Plan) {
        val small = if (p.sharpness > 0f || p.noiseReduction > 0f) boxBlur(px, width, height, 1) else null
        val large = if (abs(p.definition) > 0f) boxBlur(px, width, height, max(2, max(width, height) / 90)) else null
        val sharp = p.sharpness * 1.4f
        val def = p.definition * 0.7f
        val nr = p.noiseReduction * 0.85f
        parallelRows(height) { y0, y1 ->
            for (i in y0 * width until y1 * width) {
                val c = px[i]
                var r = ((c shr 16) and 0xFF).toFloat()
                var g = ((c shr 8) and 0xFF).toFloat()
                var b = (c and 0xFF).toFloat()
                if (small != null) {
                    val s = small[i]
                    val sr = ((s shr 16) and 0xFF).toFloat()
                    val sg = ((s shr 8) and 0xFF).toFloat()
                    val sb = (s and 0xFF).toFloat()
                    if (nr > 0f) {
                        // Smooth flat areas, keep edges (large differences) untouched.
                        val diff = (abs(r - sr) + abs(g - sg) + abs(b - sb)) / 3f
                        val w = nr * (1f - min(1f, diff / 26f))
                        r += (sr - r) * w; g += (sg - g) * w; b += (sb - b) * w
                    }
                    if (sharp > 0f) {
                        r += (r - sr) * sharp; g += (g - sg) * sharp; b += (b - sb) * sharp
                    }
                }
                if (large != null) {
                    val s = large[i]
                    val l = 0.299f * r + 0.587f * g + 0.114f * b
                    val ls = 0.299f * ((s shr 16) and 0xFF) + 0.587f * ((s shr 8) and 0xFF) + 0.114f * (s and 0xFF)
                    // Weaker near black and white so definition does not clip.
                    val d = (l - ls) * def * (1f - abs(l / 127.5f - 1f) * 0.6f)
                    r += d; g += d; b += d
                }
                px[i] = (c and 0xFF000000.toInt()) or (clamp(r.toInt()) shl 16) or (clamp(g.toInt()) shl 8) or clamp(b.toInt())
            }
        }
    }

    /** Separable box blur (two passes ≈ a tent filter) of an ARGB image. */
    suspend fun boxBlur(src: IntArray, width: Int, height: Int, radius: Int): IntArray {
        val tmp = IntArray(src.size)
        val out = IntArray(src.size)
        horizontal(src, tmp, width, height, radius)
        vertical(tmp, out, width, height, radius)
        horizontal(out, tmp, width, height, radius)
        vertical(tmp, out, width, height, radius)
        return out
    }

    private suspend fun horizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) = parallelRows(h) { y0, y1 ->
        val div = 2 * r + 1
        for (y in y0 until y1) {
            val row = y * w
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val c = src[row + k.coerceIn(0, w - 1)]
                sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = (src[row + x] and 0xFF000000.toInt()) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val out = src[row + (x - r).coerceIn(0, w - 1)]
                val inn = src[row + (x + r + 1).coerceIn(0, w - 1)]
                sr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sg += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sb += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    private suspend fun vertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) = parallelRows(w) { x0, x1 ->
        val div = 2 * r + 1
        for (x in x0 until x1) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val c = src[k.coerceIn(0, h - 1) * w + x]
                sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = (src[y * w + x] and 0xFF000000.toInt()) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val out = src[(y - r).coerceIn(0, h - 1) * w + x]
                val inn = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sg += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sb += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    suspend fun parallelRows(rows: Int, block: (Int, Int) -> Unit) = coroutineScope {
        val n = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val chunk = (rows + n - 1) / n
        (0 until n).map { i ->
            async(Dispatchers.Default) {
                val s = i * chunk
                val e = min(rows, s + chunk)
                if (s < e) block(s, e)
            }
        }.awaitAll()
        Unit
    }

    /**
     * iOS "Auto": picks exposure, contrast, highlights, shadows, black point and vibrance from
     * the luminance histogram so the photo is neither dark, flat nor clipped.
     */
    fun autoEnhance(px: IntArray): Adjustments {
        val hist = IntArray(256)
        var sat = 0.0
        val step = max(1, px.size / 200_000)
        var n = 0
        var i = 0
        while (i < px.size) {
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            hist[(r * 77 + g * 150 + b * 29) shr 8]++
            sat += (max(r, max(g, b)) - min(r, min(g, b))) / 255.0
            n++
            i += step
        }
        fun percentile(p: Float): Int {
            val target = (n * p).toInt()
            var acc = 0
            for (v in 0..255) {
                acc += hist[v]
                if (acc >= target) return v
            }
            return 255
        }
        val p1 = percentile(0.01f) / 255f
        val p50 = percentile(0.5f) / 255f
        val p99 = percentile(0.99f) / 255f
        val clipped = hist[255] + hist[254] + hist[253]
        val dark = (0..50).sumOf { hist[it] }.toFloat() / n
        val meanSat = (sat / n).toFloat()
        val exposure = ((0.46f - p50) * 1.2f).coerceIn(-0.45f, 0.55f)
        val spread = p99 - p1
        return Adjustments(
            exposure = exposure,
            contrast = ((0.82f - spread) * 0.6f).coerceIn(-0.1f, 0.3f),
            blackPoint = (p1 * 1.6f).coerceIn(0f, 0.22f),
            highlights = if (clipped > n * 0.01f || p99 > 0.97f) -0.35f else -0.1f,
            shadows = (dark * 0.9f).coerceIn(0f, 0.4f),
            vibrance = ((0.32f - meanSat) * 0.9f).coerceIn(0f, 0.3f),
            brilliance = 0.12f,
        )
    }
}
