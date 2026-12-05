package io.github.louis1618.nosoundcamera.camera

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/** An upright (display-oriented) frame the stitcher reads from. */
interface PanoFrame {
    val width: Int
    val height: Int
    /** Luma 0…255 at upright pixel (u, v). */
    fun luma(u: Int, v: Int): Int
    /** Opaque ARGB at upright pixel (u, v). */
    fun argb(u: Int, v: Int): Int
}

/** The panorama being painted (a Bitmap on device, an IntArray in tests). */
interface PanoCanvas {
    val width: Int
    val height: Int
    fun write(pixels: IntArray, x: Int, y: Int, w: Int, h: Int)
    fun read(pixels: IntArray, x: Int, y: Int, w: Int, h: Int)
}

class IntArrayPanoCanvas(override val width: Int, override val height: Int) : PanoCanvas {
    val data = IntArray(width * height)
    override fun write(pixels: IntArray, x: Int, y: Int, w: Int, h: Int) {
        for (j in 0 until h) System.arraycopy(pixels, j * w, data, (y + j) * width + x, w)
    }
    override fun read(pixels: IntArray, x: Int, y: Int, w: Int, h: Int) {
        for (j in 0 until h) System.arraycopy(data, (y + j) * width + x, pixels, j * w, w)
    }
}

/** Device rotation since the sweep started (gyroscope, radians). */
data class PanoMotion(val yaw: Float, val pitch: Float)

/** Progress shown by the panorama guide. */
data class PanoStatus(
    val fraction: Float,
    val drift: Float,
    val tooFast: Boolean,
    val direction: PanoDirection,
    val started: Boolean,
    val strips: Int,
)

/** Where the finished panorama lies in the canvas, and whether it must be mirrored back. */
data class PanoCrop(val left: Int, val top: Int, val width: Int, val height: Int, val mirrored: Boolean)

/**
 * Sweep panorama, like the iPhone's: the phone is turned in one direction and a slit around the
 * centre of each frame is painted into a long canvas.
 *
 * Every frame is registered against the last painted (key) frame with a coarse-to-fine search on
 * a luma pyramid. The search is centred on the gyroscope's prediction when there is one (so fast
 * sweeps and repetitive scenes keep tracking) and falls back to it when the image has no texture.
 * The sweep direction is detected from the first movement, whatever the arrow showed.
 */
class PanoramaStitcher(
    initialDirection: PanoDirection,
    /** Focal length divided by the physical width of the upright frame (0: no gyro prediction). */
    private val focalPerWidth: Float,
    private val canvasFactory: (Int, Int) -> PanoCanvas,
    private val maxWidthInFrames: Float = 6f,
) {
    var direction: PanoDirection = initialDirection
        private set
    var canvas: PanoCanvas? = null
        private set
    var finished = false
        private set
    var strips = 0
        private set

    private var frameW = 0
    private var frameH = 0
    private var focalPx = 0f
    private var margin = 0
    private var stripMin = 0
    private var feather = 0
    private var scaleA = 1
    private var scaleB = 1

    // Positions are in "sweep space": the true horizontal axis, mirrored for right-to-left sweeps
    // once the direction is known, so painting always advances to the right.
    private var locked = false
    private var sign = 1
    private var key: Pyramid? = null
    private var keyX = 0f
    private var keyY = 0f
    private var keyMotion: PanoMotion? = null
    private var lastX = 0f
    private var lastY = 0f
    private var velocity = 0f
    private var framesSinceKey = 0
    private var originX = 0f
    private var originY = 0f
    private var paintedTo = 0
    private var minQ = Int.MAX_VALUE
    private var maxQ = Int.MIN_VALUE
    private var lastFrame: PanoFrame? = null
    private var lastFrameX = 0f
    private var lastFrameY = 0f
    private var lastConfident = false
    private var tooFast = false

    /** Processes one frame. Returns true once the canvas is full (the sweep should end). */
    fun onFrame(input: PanoFrame, motion: PanoMotion? = null): Boolean {
        if (finished) return true
        if (frameW == 0) setup(input)
        val frame = oriented(input)
        val pyr = Pyramid.of(frame, scaleA, scaleB, frameW, frameH)
        val k = key
        if (k == null) {
            key = pyr
            keyMotion = motion
            return false
        }
        framesSinceKey++
        val predicted = predict(motion)
        val match = register(k, pyr, predicted)
        val x = keyX + match.s
        val y = keyY + match.t
        val step = x - lastX
        if (match.confident) velocity = if (velocity == 0f) step else velocity * 0.6f + step * 0.4f
        tooFast = abs(step) > frameW / 5f
        lastX = x
        lastY = y
        lastFrame = frame
        lastFrameX = x
        lastFrameY = y
        lastConfident = match.confident

        if (!locked) {
            if (abs(x) >= frameW * 0.08f) lock(x, frame, pyr, motion)
            return false
        }

        val pos = (x - originX).roundToInt()
        val q = (y - originY).roundToInt()
        val centre = pos + frameW / 2
        if (centre - paintedTo >= stripMin && abs(q) <= margin) {
            paint(frame, pos, q, paintedTo - feather, centre)
            paintedTo = max(paintedTo, min(centre, canvas!!.width))
            minQ = min(minQ, q)
            maxQ = max(maxQ, q)
            key = pyr
            keyX = x
            keyY = y
            keyMotion = motion
            framesSinceKey = 0
            strips++
        } else if (framesSinceKey > 45) {
            // Hand held still for a long time: refresh the key so registration stays close.
            if (match.confident) {
                key = pyr; keyX = x; keyY = y; keyMotion = motion; framesSinceKey = 0
            }
        }
        val done = paintedTo + frameW / 2 >= canvas!!.width
        if (done) finished = true
        return done
    }

    fun status(): PanoStatus {
        val c = canvas
        val fraction = if (c == null) 0f else (paintedTo.toFloat() / c.width).coerceIn(0f, 1f)
        val drift = if (margin == 0) 0f else ((lastY - originY) / margin).coerceIn(-1f, 1f)
        return PanoStatus(fraction, if (locked) drift else 0f, tooFast, direction, locked, strips)
    }

    /** Painted width so far (canvas columns), for previews. */
    val paintedWidth: Int get() = paintedTo

    /**
     * Paints the remaining half of the last frame and returns where the panorama lies, or null
     * when the sweep was too short.
     */
    fun finish(): PanoCrop? {
        finished = true
        val c = canvas ?: return null
        val f = lastFrame
        if (f != null && locked && lastConfident) {
            val pos = (lastFrameX - originX).roundToInt()
            val q = (lastFrameY - originY).roundToInt()
            val right = min(pos + frameW, c.width)
            if (abs(q) <= margin && right > paintedTo + stripMin) {
                paint(f, pos, q, paintedTo - feather, right)
                paintedTo = right
                minQ = min(minQ, q)
                maxQ = max(maxQ, q)
            }
        }
        lastFrame = null
        if (paintedTo < frameW * 1.15f || minQ == Int.MAX_VALUE) return null
        val top = margin + maxQ
        val bottom = margin + minQ + frameH
        if (bottom - top < frameH / 2) return null
        return PanoCrop(0, top, paintedTo, bottom - top, direction == PanoDirection.RIGHT_TO_LEFT)
    }

    // MARK: setup and direction

    private fun setup(f: PanoFrame) {
        frameW = f.width and 1.inv()
        frameH = f.height and 1.inv()
        focalPx = focalPerWidth * frameW
        margin = frameH / 10
        stripMin = max(6, frameW / 48)
        feather = max(4, frameW / 40)
        // Fine level about 360 px wide, coarse level half of that.
        scaleB = max(1, frameW / 320)
        scaleA = scaleB * 2
    }

    private fun oriented(f: PanoFrame): PanoFrame = if (locked && sign < 0) MirroredFrame(f) else f

    private fun lock(x: Float, frame: PanoFrame, pyr: Pyramid, motion: PanoMotion?) {
        locked = true
        direction = if (x >= 0) PanoDirection.LEFT_TO_RIGHT else PanoDirection.RIGHT_TO_LEFT
        sign = if (x >= 0) 1 else -1
        val current = if (sign < 0) MirroredFrame(frame) else frame
        val currentPyr = if (sign < 0) pyr.mirrored() else pyr
        // Re-express positions in sweep space with this frame as the canvas origin.
        val sx = sign * x
        velocity *= sign
        lastX = sx
        originX = sx
        originY = lastY
        canvas = canvasFactory((frameW * maxWidthInFrames).toInt(), frameH + 2 * margin)
        paint(current, 0, 0, 0, frameW / 2)
        paintedTo = frameW / 2
        minQ = 0
        maxQ = 0
        key = currentPyr
        keyX = sx
        keyY = lastY
        keyMotion = motion
        framesSinceKey = 0
        lastFrame = current
        lastFrameX = sx
        strips = 1
    }

    private fun predict(motion: PanoMotion?): Pair<Float, Float>? {
        val km = keyMotion
        if (motion == null || km == null || focalPx <= 0f) return null
        val dYaw = motion.yaw - km.yaw
        val dPitch = motion.pitch - km.pitch
        // Turning right (negative yaw) moves the scene left: content of key(u + s) is now at u.
        val s = -tan(dYaw) * focalPx * (if (locked) sign else 1)
        val t = -tan(dPitch) * focalPx
        return s to t
    }

    // MARK: registration

    private class Match(val s: Float, val t: Float, val confident: Boolean)

    private fun register(key: Pyramid, cur: Pyramid, predicted: Pair<Float, Float>?): Match {
        val a = cur.a
        val ka = key.a
        val wA = a.w
        val hA = a.h
        val velocityGuess = velocity * framesSinceKey
        val (centreS, rangeS, stepS) = when {
            predicted != null -> Triple(predicted.first / scaleA, max(6, wA / 8), 1)
            velocity != 0f -> Triple(velocityGuess / scaleA, max(8, wA / 5), 1)
            else -> Triple(0f, (wA * 0.45f).toInt(), 2)
        }
        val centreT = (predicted?.second ?: 0f) / scaleA
        val rangeT = max(3, hA / 24)
        val cs = centreS.roundToInt()
        val ct = centreT.roundToInt()
        var best = Float.MAX_VALUE
        var bs = cs
        var bt = ct
        val costs = HashMap<Int, Float>()
        var s = cs - rangeS
        while (s <= cs + rangeS) {
            var t = ct - rangeT
            while (t <= ct + rangeT) {
                val c = cost(ka, a, s, t, 2)
                if (c < best) { best = c; bs = s; bt = t }
                val prev = costs[s]
                if (prev == null || c < prev) costs[s] = c
                t += stepS
            }
            s += stepS
        }
        if (stepS > 1) {
            // Refine the coarse grid.
            for (ds in -1..1) for (dt in -1..1) {
                val c = cost(ka, a, bs + ds, bt + dt, 2)
                if (c < best) { best = c; bs += ds; bt += dt }
            }
        }
        // Distinctness: the best match must clearly beat matches away from it.
        val second = costs.filterKeys { abs(it - bs) >= 4 }.values.minOrNull() ?: Float.MAX_VALUE
        val texture = a.deviation
        val distinct = best < second * 0.92f || best < 2f
        val confidentA = distinct && texture > 4f && best.isFinite()

        // Fine level.
        val r = scaleA / scaleB
        val b = cur.b
        val kb = key.b
        var fb = Float.MAX_VALUE
        var fs = bs * r
        var ft = bt * r
        val fine = HashMap<Int, Float>()
        for (ds in -r..r) for (dt in -r..r) {
            val c = cost(kb, b, bs * r + ds, bt * r + dt, 2)
            if (c < fb) { fb = c; fs = bs * r + ds; ft = bt * r + dt }
        }
        for (ds in -1..1) fine[ds] = cost(kb, b, fs + ds, ft, 1)
        val c0 = fine[0] ?: fb
        val cm = fine[-1] ?: c0
        val cp = fine[1] ?: c0
        val denom = cm - 2 * c0 + cp
        val sub = if (denom > 1e-3f) ((cm - cp) / (2 * denom)).coerceIn(-0.5f, 0.5f) else 0f
        var sFull = (fs + sub) * scaleB
        var tFull = ft.toFloat() * scaleB

        var confident = confidentA
        if (predicted != null) {
            val disagree = abs(sFull - predicted.first) > frameW / 6f || abs(tFull - predicted.second) > frameH / 8f
            if (!confident || disagree) {
                sFull = predicted.first
                tFull = predicted.second
                confident = !disagree || !confidentA
            }
        } else if (!confident) {
            sFull = velocityGuess
            tFull = 0f
        }
        return Match(sFull, tFull, confident)
    }

    /** Mean absolute difference of current(x, y) and key(x + s, y + t) over their overlap. */
    private fun cost(key: Level, cur: Level, s: Int, t: Int, step: Int): Float {
        val w = cur.w
        val h = cur.h
        val x0 = max(0, -s) + w / 32
        val x1 = min(w, w - s) - w / 32
        val y0 = max(0, -t) + h / 32
        val y1 = min(h, h - t) - h / 32
        if (x1 - x0 < w / 5 || y1 - y0 < h / 2) return Float.MAX_VALUE
        var sum = 0L
        var n = 0
        val kp = key.px
        val cp = cur.px
        var y = y0
        while (y < y1) {
            val row = y * w
            val krow = (y + t) * w + s
            var x = x0
            while (x < x1) {
                sum += abs(cp[row + x] - kp[krow + x])
                n++
                x += step
            }
            y += step
        }
        return if (n == 0) Float.MAX_VALUE else sum.toFloat() / n
    }

    // MARK: painting

    /** Paints canvas columns [from, to) from [frame] placed at canvas offset (pos, q). */
    private fun paint(frame: PanoFrame, pos: Int, q: Int, from: Int, to: Int) {
        val c = canvas ?: return
        val start = max(max(0, from), pos)
        val end = min(min(c.width, to), pos + frameW)
        if (end <= start) return
        val w = end - start
        val h = frameH
        val top = q + margin
        val y0 = max(0, top)
        val y1 = min(c.height, top + h)
        if (y1 <= y0) return
        val rows = y1 - y0
        val strip = IntArray(w * rows)
        for (j in 0 until rows) {
            val v = y0 + j - top
            val base = j * w
            for (i in 0 until w) strip[base + i] = frame.argb(start + i - pos, v)
        }
        // Feather the seam into what is already painted.
        val featherEnd = min(end, from + feather)
        if (from >= 0 && featherEnd > start && strips > 0) {
            val fw = featherEnd - start
            val old = IntArray(fw * rows)
            c.read(old, start, y0, fw, rows)
            for (j in 0 until rows) {
                for (i in 0 until fw) {
                    val o = old[j * fw + i]
                    if (o ushr 24 == 0) continue
                    val alpha = ((start + i - from).toFloat() / feather).coerceIn(0f, 1f)
                    strip[j * w + i] = blend(o, strip[j * w + i], alpha)
                }
            }
        }
        c.write(strip, start, y0, w, rows)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val it = 1f - t
        val r = (((a shr 16) and 0xFF) * it + ((b shr 16) and 0xFF) * t).roundToInt()
        val g = (((a shr 8) and 0xFF) * it + ((b shr 8) and 0xFF) * t).roundToInt()
        val bl = ((a and 0xFF) * it + (b and 0xFF) * t).roundToInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    // MARK: pyramid

    private class Level(val w: Int, val h: Int, val px: IntArray) {
        val deviation: Float by lazy {
            var sum = 0L
            var sq = 0L
            var i = 0
            while (i < px.size) { val v = px[i]; sum += v; sq += v.toLong() * v; i += 3 }
            val n = (px.size + 2) / 3
            val mean = sum.toFloat() / n
            sqrt(max(0f, sq.toFloat() / n - mean * mean))
        }

        fun mirrored(): Level {
            val out = IntArray(px.size)
            for (y in 0 until h) for (x in 0 until w) out[y * w + x] = px[y * w + (w - 1 - x)]
            return Level(w, h, out)
        }
    }

    private class Pyramid(val a: Level, val b: Level) {
        fun mirrored() = Pyramid(a.mirrored(), b.mirrored())

        companion object {
            fun of(f: PanoFrame, scaleA: Int, scaleB: Int, w: Int, h: Int): Pyramid {
                val b = level(f, scaleB, w, h)
                val a = if (scaleA == scaleB) b else downsample(b, scaleA / scaleB)
                return Pyramid(a, b)
            }

            private fun level(f: PanoFrame, scale: Int, w: Int, h: Int): Level {
                val lw = w / scale
                val lh = h / scale
                val out = IntArray(lw * lh)
                val o1 = scale / 4
                val o2 = (scale * 3) / 4
                var sum = 0L
                for (j in 0 until lh) {
                    val v1 = j * scale + o1
                    val v2 = min(h - 1, j * scale + o2)
                    for (i in 0 until lw) {
                        val u1 = i * scale + o1
                        val u2 = min(w - 1, i * scale + o2)
                        val value = if (scale == 1) f.luma(u1, v1) else
                            (f.luma(u1, v1) + f.luma(u2, v1) + f.luma(u1, v2) + f.luma(u2, v2)) shr 2
                        out[j * lw + i] = value
                        sum += value
                    }
                }
                // Zero-mean so small exposure differences do not bias the match.
                val mean = (sum / max(1, out.size)).toInt()
                for (i in out.indices) out[i] -= mean
                return Level(lw, lh, out)
            }

            private fun downsample(src: Level, factor: Int): Level {
                if (factor <= 1) return src
                val w = src.w / factor
                val h = src.h / factor
                val out = IntArray(w * h)
                val area = factor * factor
                for (j in 0 until h) for (i in 0 until w) {
                    var s = 0
                    for (dy in 0 until factor) {
                        val row = (j * factor + dy) * src.w + i * factor
                        for (dx in 0 until factor) s += src.px[row + dx]
                    }
                    out[j * w + i] = s / area
                }
                return Level(w, h, out)
            }
        }
    }

    private class MirroredFrame(private val f: PanoFrame) : PanoFrame {
        override val width get() = f.width
        override val height get() = f.height
        override fun luma(u: Int, v: Int) = f.luma(f.width - 1 - u, v)
        override fun argb(u: Int, v: Int) = f.argb(f.width - 1 - u, v)
    }
}
