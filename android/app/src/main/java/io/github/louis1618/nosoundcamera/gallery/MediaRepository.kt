package io.github.louis1618.nosoundcamera.gallery

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.database.ContentObserver
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import io.github.louis1618.nosoundcamera.util.AppPermissions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Reads the device photo library from MediaStore and performs the Photos actions on it. */
class MediaRepository(context: Context) {
    private val app = context.applicationContext
    private val resolver: ContentResolver = app.contentResolver
    private val favoritesPrefs = app.getSharedPreferences("favorites", Context.MODE_PRIVATE)

    private val filesUri: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private val projection: Array<String> = buildList {
        add(MediaStore.MediaColumns._ID)
        add(MediaStore.Files.FileColumns.MEDIA_TYPE)
        add(MediaStore.MediaColumns.MIME_TYPE)
        add(MediaStore.MediaColumns.DATE_TAKEN)
        add(MediaStore.MediaColumns.DATE_ADDED)
        add(MediaStore.MediaColumns.DATE_MODIFIED)
        add(MediaStore.MediaColumns.WIDTH)
        add(MediaStore.MediaColumns.HEIGHT)
        add(MediaStore.MediaColumns.ORIENTATION)
        add(MediaStore.MediaColumns.DURATION)
        add(MediaStore.MediaColumns.SIZE)
        add(MediaStore.MediaColumns.DISPLAY_NAME)
        add(MediaStore.MediaColumns.BUCKET_ID)
        add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
        add(MediaStore.MediaColumns.RELATIVE_PATH)
        add(MediaStore.MediaColumns.VOLUME_NAME)
        add(MediaStore.MediaColumns.DATE_EXPIRES)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) add(MediaStore.MediaColumns.IS_FAVORITE)
    }.toTypedArray()

    private val mediaSelection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (" +
        "${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE},${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"

    val trashSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Every photo and video the app can see, oldest first (the order of the Photos library). */
    fun query(trashed: Boolean = false, ids: Collection<Long>? = null): List<MediaItem> {
        if (trashed && !trashSupported) return emptyList()
        val selection = buildString {
            append(mediaSelection)
            if (ids != null) {
                if (ids.isEmpty()) return emptyList()
                append(" AND ${MediaStore.MediaColumns._ID} IN (${ids.joinToString(",")})")
            }
        }
        val cursor: Cursor? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val args = Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_ADDED} ASC")
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_EXCLUDE)
                }
                resolver.query(filesUri, projection, args, null)
            } else {
                resolver.query(filesUri, projection, selection, null, "${MediaStore.MediaColumns.DATE_ADDED} ASC")
            }
        }.getOrNull()
        val localFavorites = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) favoritesPrefs.all.keys else emptySet()
        val items = ArrayList<MediaItem>(cursor?.count ?: 0)
        cursor?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val iType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val iTaken = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val iAdded = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val iModified = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val iW = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
            val iH = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
            val iOrientation = c.getColumnIndexOrThrow(MediaStore.MediaColumns.ORIENTATION)
            val iDuration = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
            val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val iBucket = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_ID)
            val iBucketName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val iPath = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
            val iVolume = c.getColumnIndexOrThrow(MediaStore.MediaColumns.VOLUME_NAME)
            val iExpires = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_EXPIRES)
            val iFavorite = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) c.getColumnIndex(MediaStore.MediaColumns.IS_FAVORITE) else -1
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val video = c.getInt(iType) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val volume = c.getString(iVolume) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                val collection = if (video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
                val added = c.getLong(iAdded) * 1000
                val taken = if (c.isNull(iTaken)) 0L else c.getLong(iTaken)
                items += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    isVideo = video,
                    mime = c.getString(iMime) ?: if (video) "video/mp4" else "image/jpeg",
                    date = if (taken > 0) taken else added,
                    modified = c.getLong(iModified),
                    width = c.getInt(iW),
                    height = c.getInt(iH),
                    orientation = c.getInt(iOrientation),
                    durationMs = c.getLong(iDuration),
                    size = c.getLong(iSize),
                    name = c.getString(iName) ?: "",
                    bucketId = c.getLong(iBucket),
                    bucket = c.getString(iBucketName) ?: "",
                    relativePath = c.getString(iPath) ?: "",
                    favorite = if (iFavorite >= 0) c.getInt(iFavorite) == 1 else id.toString() in localFavorites,
                    trashed = trashed,
                    expires = c.getLong(iExpires),
                )
            }
        }
        items.sortBy { it.date }
        return items
    }

    /** Folder albums (MediaStore buckets), the camera roll first, then by size. */
    fun albums(items: List<MediaItem>): List<Album> {
        val buckets = items.groupBy { it.bucketId }
        return buckets.map { (id, list) ->
            Album("bucket:$id", list.last().bucket.ifEmpty { "Unknown" }, list.size, list.last(), AlbumKind.BUCKET, id)
        }.sortedWith(
            compareByDescending<Album> { it.title.equals("Camera", ignoreCase = true) }
                .thenByDescending { it.cover?.date ?: 0L },
        )
    }

    /** Media-type and utility albums that have at least one item. */
    fun smartAlbum(kind: AlbumKind, title: String, items: List<MediaItem>): Album {
        val matching = items.filter { kind.matches(it) }
        return Album(kind.name, title, matching.size, matching.lastOrNull(), kind)
    }

    /** Emits whenever the library changes (another app saved, an item was deleted…). */
    fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        resolver.registerContentObserver(filesUri, true, observer)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate()

    // MARK: actions

    /** Android 11+: a system confirmation that moves [uris] to (or out of) the trash. */
    fun trashRequest(uris: List<Uri>, trash: Boolean): IntentSender? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && uris.isNotEmpty()) {
            MediaStore.createTrashRequest(resolver, uris, trash).intentSender
        } else {
            null
        }

    /** Android 11+: permanent deletion with the system confirmation. */
    fun deleteRequest(uris: List<Uri>): IntentSender? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && uris.isNotEmpty()) {
            MediaStore.createDeleteRequest(resolver, uris).intentSender
        } else {
            null
        }

    /**
     * Android 10: deletes directly. Items of other apps throw a [RecoverableSecurityException]
     * whose intent asks the user; it is returned so the caller can launch it and retry.
     */
    fun deleteLegacy(uri: Uri): IntentSender? = try {
        resolver.delete(uri, null, null)
        null
    } catch (e: RecoverableSecurityException) {
        e.userAction.actionIntent.intentSender
    } catch (_: SecurityException) {
        null
    }

    /** Favourites: MediaStore's own flag on Android 11+, a local list on Android 10. */
    fun favoriteRequest(items: List<MediaItem>, favorite: Boolean): IntentSender? {
        if (items.isEmpty()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return MediaStore.createFavoriteRequest(resolver, items.map { it.uri }, favorite).intentSender
        }
        favoritesPrefs.edit().apply {
            items.forEach { if (favorite) putBoolean(it.id.toString(), true) else remove(it.id.toString()) }
        }.apply()
        resolver.notifyChange(filesUri, null)
        return null
    }

    // MARK: details

    /** EXIF / container metadata for the Info panel. */
    fun details(item: MediaItem): MediaDetails {
        return if (item.isVideo) videoDetails(item) else imageDetails(item)
    }

    private fun imageDetails(item: MediaItem): MediaDetails {
        val uri = if (AppPermissions.granted(app, android.Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            runCatching { MediaStore.setRequireOriginal(item.uri) }.getOrDefault(item.uri)
        } else {
            item.uri
        }
        val exif = runCatching { resolver.openInputStream(uri)?.use { ExifInterface(it) } }.getOrNull()
            ?: runCatching { resolver.openInputStream(item.uri)?.use { ExifInterface(it) } }.getOrNull()
        val latLong = exif?.latLong
        return MediaDetails(
            make = exif?.getAttribute(ExifInterface.TAG_MAKE)?.trim(),
            model = exif?.getAttribute(ExifInterface.TAG_MODEL)?.trim(),
            lens = exif?.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim(),
            software = exif?.getAttribute(ExifInterface.TAG_SOFTWARE)?.trim(),
            focalLength = exif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)?.takeIf { it > 0 },
            focal35 = exif?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)?.takeIf { it > 0 },
            aperture = exif?.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)?.takeIf { it > 0 },
            exposure = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)?.takeIf { it > 0 },
            iso = exif?.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)?.takeIf { it > 0 },
            exposureBias = exif?.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, 0.0),
            latitude = latLong?.getOrNull(0),
            longitude = latLong?.getOrNull(1),
        )
    }

    private fun videoDetails(item: MediaItem): MediaDetails {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(app, item.uri)
            val location = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
            val (lat, lon) = parseIso6709(location)
            MediaDetails(
                make = null,
                model = null,
                frameRate = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull()
                    ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toFloatOrNull()?.let { frames ->
                        if (item.durationMs > 0) frames * 1000f / item.durationMs else null
                    },
                bitrate = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull(),
                hdr = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull().let { it == 6 || it == 7 },
                latitude = lat,
                longitude = lon,
            )
        } catch (_: Exception) {
            MediaDetails()
        } finally {
            runCatching { r.release() }
        }
    }

    private fun parseIso6709(s: String?): Pair<Double?, Double?> {
        if (s == null) return null to null
        val m = Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)").find(s) ?: return null to null
        return m.groupValues[1].toDoubleOrNull() to m.groupValues[2].toDoubleOrNull()
    }
}

data class MediaDetails(
    val make: String? = null,
    val model: String? = null,
    val lens: String? = null,
    val software: String? = null,
    val focalLength: Double? = null,
    val focal35: Int? = null,
    val aperture: Double? = null,
    val exposure: Double? = null,
    val iso: Int? = null,
    val exposureBias: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val frameRate: Float? = null,
    val bitrate: Long? = null,
    val hdr: Boolean = false,
)
