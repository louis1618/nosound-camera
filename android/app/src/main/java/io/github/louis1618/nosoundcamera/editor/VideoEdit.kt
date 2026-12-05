package io.github.louis1618.nosoundcamera.editor

/** One piece of the source video on the timeline (after trims and splits). */
data class Clip(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val speed: Float = 1f,
    val volume: Float = 1f,
) {
    val sourceMs: Long get() = endMs - startMs

    /** Length on the output timeline. */
    val outMs: Long get() = (sourceMs / speed).toLong().coerceAtLeast(1)
}

/**
 * A non-destructive video edit: an ordered list of clips of one source, plus colour (the photo
 * editor's adjustments and filters), canvas (rotate, mirror, aspect with fit or fill) and text.
 */
data class VideoEdit(
    val clips: List<Clip>,
    val adjust: Adjustments = Adjustments(),
    val filter: PhotoFilter = PhotoFilter.ORIGINAL,
    val filterIntensity: Float = 1f,
    /** Clockwise quarter turns. */
    val quarterTurns: Int = 0,
    val flipH: Boolean = false,
    /** Output width / height; null keeps the source's. */
    val aspect: Float? = null,
    /** With [aspect]: true crops to fill the frame, false fits with black bars. */
    val fill: Boolean = true,
    val texts: List<TextLayer> = emptyList(),
    val muted: Boolean = false,
) {
    val durationMs: Long get() = clips.sumOf { it.outMs }

    /** The colour part, in the photo editor's terms. */
    val color: PhotoEdit get() = PhotoEdit(adjust = adjust, filter = filter, filterIntensity = filterIntensity)

    fun isIdentity(sourceMs: Long): Boolean =
        clips.size == 1 && clips[0].startMs == 0L && clips[0].endMs >= sourceMs && clips[0].speed == 1f && clips[0].volume == 1f &&
            color.isIdentity && quarterTurns == 0 && !flipH && aspect == null && texts.isEmpty() && !muted

    /** Output position → (clip index, source time). */
    fun locate(outMs: Long): Pair<Int, Long> {
        var acc = 0L
        clips.forEachIndexed { i, c ->
            if (outMs < acc + c.outMs || i == clips.lastIndex) {
                val within = (outMs - acc).coerceIn(0, c.outMs)
                return i to (c.startMs + (within * c.speed).toLong()).coerceIn(c.startMs, c.endMs)
            }
            acc += c.outMs
        }
        return 0 to 0L
    }

    /** Where clip [index] starts on the output timeline. */
    fun clipStart(index: Int): Long = clips.take(index).sumOf { it.outMs }

    /** Splits the clip under [outMs]; pieces shorter than [minMs] are not made. */
    fun split(outMs: Long, minMs: Long = 100): VideoEdit? {
        val (i, t) = locate(outMs)
        val c = clips.getOrNull(i) ?: return null
        if (t - c.startMs < minMs || c.endMs - t < minMs) return null
        val a = c.copy(endMs = t)
        val b = c.copy(id = c.id * 31 + System.nanoTime(), startMs = t)
        return copy(clips = clips.toMutableList().apply { set(i, a); add(i + 1, b) })
    }

    /** Output size for a source frame of [w]×[h] (display orientation). */
    fun outputSize(w: Int, h: Int): Pair<Int, Int> {
        val rw = if (quarterTurns % 2 == 0) w else h
        val rh = if (quarterTurns % 2 == 0) h else w
        val a = aspect ?: return rw to rh
        val src = rw.toFloat() / rh
        val (ow, oh) = if (fill == (src > a)) (rh * a) to rh.toFloat() else rw.toFloat() to (rw / a)
        // Encoders want even sizes.
        return (ow.toInt() and 1.inv()).coerceAtLeast(2) to (oh.toInt() and 1.inv()).coerceAtLeast(2)
    }
}
