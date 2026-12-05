package io.github.louis1618.nosoundcamera.gallery

import android.net.Uri
import java.util.Calendar

/** One photo or video in the device library (a MediaStore row). */
data class MediaItem(
    val id: Long,
    val uri: Uri,
    val isVideo: Boolean,
    val mime: String,
    /** Capture time in milliseconds (DATE_TAKEN, else DATE_ADDED). */
    val date: Long,
    /** DATE_MODIFIED in seconds; part of thumbnail cache keys so edits refresh. */
    val modified: Long,
    val width: Int,
    val height: Int,
    val orientation: Int,
    val durationMs: Long,
    val size: Long,
    val name: String,
    val bucketId: Long,
    val bucket: String,
    val relativePath: String,
    val favorite: Boolean,
    val trashed: Boolean = false,
    /** When a trashed item is deleted for good (seconds). */
    val expires: Long = 0,
) {
    private val upper get() = name.uppercase()

    val isLive: Boolean get() = !isVideo && (upper.startsWith("MVIMG") || upper.contains(".MP.") || upper.contains("_MP."))
    val isPanorama: Boolean get() = upper.startsWith("PANO") || upper.contains(".PANO.")
    val isPortrait: Boolean get() = !isVideo && upper.contains("PORTRAIT")
    val isScreenshot: Boolean get() = relativePath.contains("Screenshot", ignoreCase = true)
    val isScreenRecording: Boolean get() = isVideo && (relativePath.contains("ScreenRecord", ignoreCase = true) || relativePath.contains("Screen record", ignoreCase = true))
    val isSlowMotion: Boolean get() = isVideo && (upper.contains("SLOMO") || upper.contains("SLOW"))
    val isTimeLapse: Boolean get() = isVideo && (upper.contains("TIMELAPSE") || upper.contains("TIME_LAPSE") || upper.contains(".TL."))
    val isGif: Boolean get() = mime == "image/gif"
    val isRaw: Boolean get() = mime.contains("dng") || upper.endsWith(".DNG")

    /** Displayed size, with the EXIF/MediaStore rotation applied. */
    val displayWidth: Int get() = if (orientation % 180 != 0) height else width
    val displayHeight: Int get() = if (orientation % 180 != 0) width else height
    val aspect: Float get() = if (displayWidth > 0 && displayHeight > 0) displayWidth.toFloat() / displayHeight else 1f

    fun monthKey(): Int {
        val c = Calendar.getInstance().apply { timeInMillis = date }
        return c.get(Calendar.YEAR) * 12 + c.get(Calendar.MONTH)
    }

    fun yearKey(): Int = Calendar.getInstance().apply { timeInMillis = date }.get(Calendar.YEAR)
}

/** An album: a MediaStore bucket (folder) or a smart album computed from the library. */
data class Album(
    val key: String,
    val title: String,
    val count: Int,
    val cover: MediaItem?,
    val kind: AlbumKind,
    val bucketId: Long = 0,
)

enum class AlbumKind {
    RECENTS, FAVORITES, BUCKET, VIDEOS, LIVE, PORTRAIT, PANORAMAS, TIMELAPSE, SLOMO, SCREENSHOTS, SCREEN_RECORDINGS, RAW, ANIMATED, RECENTLY_DELETED, SESSION;

    fun matches(item: MediaItem, bucketId: Long = 0): Boolean = when (this) {
        RECENTS, SESSION -> true
        FAVORITES -> item.favorite
        BUCKET -> item.bucketId == bucketId
        VIDEOS -> item.isVideo
        LIVE -> item.isLive
        PORTRAIT -> item.isPortrait
        PANORAMAS -> item.isPanorama
        TIMELAPSE -> item.isTimeLapse
        SLOMO -> item.isSlowMotion
        SCREENSHOTS -> item.isScreenshot
        SCREEN_RECORDINGS -> item.isScreenRecording
        RAW -> item.isRaw
        ANIMATED -> item.isGif
        RECENTLY_DELETED -> item.trashed
    }
}

/** "0:07", "1:02:03" like the Photos grid. */
fun formatDuration(ms: Long): String {
    val total = (ms + 500) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
