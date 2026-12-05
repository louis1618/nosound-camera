package io.github.louis1618.nosoundcamera.camera

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import androidx.camera.video.MediaStoreOutputOptions
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Capture details written into EXIF. */
data class PhotoMetadata(
    val dateMillis: Long = System.currentTimeMillis(),
    val location: Location? = null,
    val iso: Int? = null,
    val exposureNs: Long? = null,
    val aperture: Float? = null,
    val focalLength: Float? = null,
    val frontCamera: Boolean = false,
)

data class SavedMedia(val uri: Uri, val isVideo: Boolean)

/** Writes photos and videos to DCIM/Camera through MediaStore (no storage permission needed). */
class MediaSaver(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    val relativePath = Environment.DIRECTORY_DCIM + "/Camera"

    fun fileName(prefix: String, dateMillis: Long): String =
        prefix + "_" + SimpleDateFormat("yyyyMMdd_HHmmssSSS", Locale.US).format(Date(dateMillis))

    fun imageValues(name: String, dateMillis: Long, dir: String = relativePath, mime: String = "image/jpeg"): ContentValues = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, dir)
        put(MediaStore.Images.Media.DATE_TAKEN, dateMillis)
    }

    val imagesCollection: Uri get() = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val videoCollection: Uri get() = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** Encodes and saves a processed photo, optionally as a Motion Photo with [motionVideo] appended. */
    fun saveBitmap(
        bitmap: Bitmap,
        meta: PhotoMetadata,
        motionVideo: File? = null,
        presentationUs: Long = 0,
        quality: Int = 95,
        prefix: String = "IMG",
        relativeDir: String = relativePath,
    ): Uri {
        val raw = ByteArrayOutputStream(bitmap.width * bitmap.height / 3).also {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it)) throw IOException("JPEG encoding failed")
        }.toByteArray()
        val jpeg = withExif(raw, meta)
        return saveJpeg(jpeg, meta.dateMillis, motionVideo, presentationUs, prefix, relativeDir)
    }

    fun saveJpeg(
        jpeg: ByteArray,
        dateMillis: Long,
        motionVideo: File? = null,
        presentationUs: Long = 0,
        prefix: String = "IMG",
        relativeDir: String = relativePath,
    ): Uri {
        val video = motionVideo?.takeIf { it.exists() && it.length() > 0 }
        val name = fileName(if (video != null) "MVIMG" else prefix, dateMillis) + ".jpg"
        val values = imageValues(name, dateMillis, relativeDir).apply { put(MediaStore.Images.Media.IS_PENDING, 1) }
        val uri = resolver.insert(imagesCollection, values) ?: throw IOException("MediaStore insert failed")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("Cannot open $uri")
            out.use {
                if (video != null) {
                    it.write(MotionPhoto.insertXmp(jpeg, MotionPhoto.xmp(video.length(), presentationUs)))
                    video.inputStream().use { input -> input.copyTo(it) }
                } else {
                    it.write(jpeg)
                }
            }
            publish(uri)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        } finally {
            video?.delete()
        }
        return uri
    }

    /** Clears IS_PENDING so the item shows up in every gallery; fails loudly if it does not. */
    private fun publish(uri: Uri) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        if (resolver.update(uri, values, null, null) < 1) {
            // A second try after a short pause (some providers are busy right after the write).
            Thread.sleep(50)
            if (resolver.update(uri, values, null, null) < 1) throw IOException("Could not publish $uri")
        }
    }

    /** Copies an encoded movie (time-lapse, panorama video) into the gallery. */
    fun saveVideoFile(file: File, dateMillis: Long, prefix: String = "VID"): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName(prefix, dateMillis) + ".mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Video.Media.DATE_TAKEN, dateMillis)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(videoCollection, values) ?: throw IOException("MediaStore insert failed")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Cannot open $uri")).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            publish(uri)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        } finally {
            file.delete()
        }
        return uri
    }

    fun videoOutputOptions(dateMillis: Long, location: Location?): MediaStoreOutputOptions {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName("VID", dateMillis) + ".mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, relativePath)
        }
        val builder = MediaStoreOutputOptions.Builder(resolver, videoCollection)
        builder.setContentValues(values)
        if (location != null) builder.setLocation(location)
        return builder.build()
    }

    fun thumbnail(uri: Uri, size: Int = 240): Bitmap? =
        runCatching { resolver.loadThumbnail(uri, Size(size, size), null) }.getOrNull()

    /** The newest photo or video this app saved (MediaStore only exposes the app's own items). */
    fun latest(): SavedMedia? {
        fun newest(collection: Uri, dateColumn: String): Pair<Long, Uri>? {
            val projection = arrayOf(MediaStore.MediaColumns._ID, dateColumn)
            return runCatching {
                resolver.query(collection, projection, null, null, "$dateColumn DESC")?.use { c ->
                    if (c.moveToFirst()) c.getLong(1) to ContentUris.withAppendedId(collection, c.getLong(0)) else null
                }
            }.getOrNull()
        }
        val image = newest(imagesCollection, MediaStore.MediaColumns.DATE_ADDED)
        val video = newest(videoCollection, MediaStore.MediaColumns.DATE_ADDED)
        return when {
            image == null && video == null -> null
            video == null || (image != null && image.first >= video.first) -> SavedMedia(image!!.second, false)
            else -> SavedMedia(video!!.second, true)
        }
    }

    private fun withExif(jpeg: ByteArray, meta: PhotoMetadata): ByteArray {
        val tmp = File.createTempFile("exif", ".jpg", appContext.cacheDir)
        return try {
            tmp.writeBytes(jpeg)
            val exif = ExifInterface(tmp)
            val date = Date(meta.dateMillis)
            val fmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
            val offset = SimpleDateFormat("XXX", Locale.US).apply { timeZone = TimeZone.getDefault() }.format(date)
            exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
            exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Silent Camera")
            exif.setAttribute(ExifInterface.TAG_DATETIME, fmt.format(date))
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, fmt.format(date))
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, fmt.format(date))
            exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offset)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            meta.iso?.let { exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString()) }
            meta.exposureNs?.let { exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (it / 1e9).toString()) }
            meta.aperture?.let { exif.setAttribute(ExifInterface.TAG_F_NUMBER, it.toString()) }
            meta.focalLength?.let { exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 1000).toInt()}/1000") }
            meta.location?.let { exif.setGpsInfo(it) }
            exif.saveAttributes()
            tmp.readBytes()
        } catch (_: Exception) {
            jpeg
        } finally {
            tmp.delete()
        }
    }
}
