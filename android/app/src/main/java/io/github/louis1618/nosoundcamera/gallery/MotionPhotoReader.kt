package io.github.louis1618.nosoundcamera.gallery

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Pulls the movie out of a Motion Photo (the Android Live Photo): Google's XMP container
 * (MicroVideoOffset / Item:Length) and Samsung's "MotionPhoto_Data" trailer are understood.
 */
object MotionPhotoReader {
    private val lengthPatterns = listOf(
        Regex("""Item:Semantic="MotionPhoto"[^>]*?Item:Length="(\d+)""""),
        Regex("""Item:Length="(\d+)"[^>]*?Item:Semantic="MotionPhoto""""),
        Regex("""MicroVideoOffset="(\d+)""""),
        Regex("""<GCamera:MicroVideoOffset>(\d+)<"""),
    )
    private val samsungMarker = "MotionPhoto_Data".toByteArray(Charsets.US_ASCII)

    /** Writes the embedded movie of [uri] to the cache and returns it, or null for a still photo. */
    fun extract(context: Context, uri: Uri, id: Long): File? {
        val out = File(context.cacheDir, "motion_$id.mp4")
        if (out.exists() && out.length() > 0) return out
        val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: return null
        val head = String(bytes, 0, minOf(bytes.size, 128 * 1024), Charsets.ISO_8859_1)
        var start = -1
        for (p in lengthPatterns) {
            val len = p.find(head)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            if (len in 1 until bytes.size) {
                start = (bytes.size - len).toInt()
                break
            }
        }
        if (start < 0) {
            val at = lastIndexOf(bytes, samsungMarker)
            if (at >= 0) start = at + samsungMarker.size
        }
        if (start < 0 || !looksLikeMp4(bytes, start)) {
            // Last resort: the first "ftyp" box after the JPEG's end.
            start = findFtyp(bytes) ?: return null
        }
        return runCatching {
            out.outputStream().use { it.write(bytes, start, bytes.size - start) }
            out
        }.getOrNull()
    }

    private fun looksLikeMp4(b: ByteArray, at: Int): Boolean =
        at + 8 <= b.size && b[at + 4] == 'f'.code.toByte() && b[at + 5] == 't'.code.toByte() &&
            b[at + 6] == 'y'.code.toByte() && b[at + 7] == 'p'.code.toByte()

    private fun findFtyp(b: ByteArray): Int? {
        var i = 4
        while (i + 4 < b.size) {
            if (b[i] == 'f'.code.toByte() && b[i + 1] == 't'.code.toByte() && b[i + 2] == 'y'.code.toByte() && b[i + 3] == 'p'.code.toByte()) {
                // A JPEG never contains "ftyp" with a sane box size in front of it.
                val size = ((b[i - 4].toInt() and 0xFF) shl 24) or ((b[i - 3].toInt() and 0xFF) shl 16) or
                    ((b[i - 2].toInt() and 0xFF) shl 8) or (b[i - 1].toInt() and 0xFF)
                if (size in 8..256) return i - 4
            }
            i++
        }
        return null
    }

    private fun lastIndexOf(b: ByteArray, pattern: ByteArray): Int {
        var i = b.size - pattern.size
        while (i >= 0) {
            var match = true
            for (j in pattern.indices) {
                if (b[i + j] != pattern[j]) { match = false; break }
            }
            if (match) return i
            i--
        }
        return -1
    }
}
