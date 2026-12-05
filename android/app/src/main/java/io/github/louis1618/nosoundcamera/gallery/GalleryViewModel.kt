package io.github.louis1618.nosoundcamera.gallery

import android.app.Application
import android.content.ContentValues
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.louis1618.nosoundcamera.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** State of the in-app Photos: the library, albums, selection and the actions on them. */
class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    val repo = MediaRepository(app)

    var library by mutableStateOf<List<MediaItem>>(emptyList()); private set
    var trash by mutableStateOf<List<MediaItem>>(emptyList()); private set
    var albums by mutableStateOf<List<Album>>(emptyList()); private set
    var smartAlbums by mutableStateOf<List<Album>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set
    var toast by mutableStateOf<String?>(null)

    /** Lock-screen mode: only what was captured in this camera session may be shown. */
    var sessionIds: Set<Long>? = null
        private set
    val secure: Boolean get() = sessionIds != null

    val selection = mutableStateListOf<Long>()
    var selecting by mutableStateOf(false)

    private var watching: Job? = null

    fun configure(session: List<Uri>?) {
        sessionIds = session?.mapNotNull { it.lastPathSegment?.toLongOrNull() }?.toSet()
    }

    @OptIn(FlowPreview::class)
    fun start() {
        reload()
        if (watching != null) return
        watching = viewModelScope.launch {
            repo.changes().debounce(250).collect { reload() }
        }
    }

    fun reload() {
        viewModelScope.launch {
            val ids = sessionIds
            val (lib, trashed) = withContext(Dispatchers.IO) {
                val lib = repo.query(ids = ids)
                lib to if (ids == null) repo.query(trashed = true) else emptyList()
            }
            library = lib
            trash = trashed
            if (ids == null) {
                albums = repo.albums(lib)
                val ctx = getApplication<Application>()
                smartAlbums = listOf(
                    AlbumKind.VIDEOS to R.string.album_videos,
                    AlbumKind.LIVE to R.string.album_live,
                    AlbumKind.PORTRAIT to R.string.album_portrait,
                    AlbumKind.PANORAMAS to R.string.album_panoramas,
                    AlbumKind.TIMELAPSE to R.string.album_timelapse,
                    AlbumKind.SLOMO to R.string.album_slomo,
                    AlbumKind.SCREENSHOTS to R.string.album_screenshots,
                    AlbumKind.SCREEN_RECORDINGS to R.string.album_screen_recordings,
                    AlbumKind.RAW to R.string.album_raw,
                    AlbumKind.ANIMATED to R.string.album_animated,
                ).map { (kind, title) -> repo.smartAlbum(kind, ctx.getString(title), lib) }.filter { it.count > 0 }
            }
            selection.retainAll(lib.map { it.id }.toSet() + trashed.map { it.id }.toSet())
            loaded = true
        }
    }

    fun favorites(): Album = repo.smartAlbum(AlbumKind.FAVORITES, getApplication<Application>().getString(R.string.album_favorites), library)

    fun recents(): Album = Album(AlbumKind.RECENTS.name, getApplication<Application>().getString(R.string.album_recents), library.size, library.lastOrNull(), AlbumKind.RECENTS)

    fun recentlyDeleted(): Album = Album(AlbumKind.RECENTLY_DELETED.name, getApplication<Application>().getString(R.string.album_recently_deleted), trash.size, trash.lastOrNull(), AlbumKind.RECENTLY_DELETED)

    fun itemsOf(album: Album?): List<MediaItem> = when {
        album == null -> library
        album.kind == AlbumKind.RECENTLY_DELETED -> trash
        album.kind == AlbumKind.RECENTS -> library
        else -> library.filter { album.kind.matches(it, album.bucketId) }
    }

    fun find(id: Long): MediaItem? = library.firstOrNull { it.id == id } ?: trash.firstOrNull { it.id == id }

    fun selected(): List<MediaItem> = selection.mapNotNull { find(it) }

    fun toggleSelection(item: MediaItem) {
        if (item.id in selection) selection.remove(item.id) else selection.add(item.id)
    }

    fun endSelection() {
        selecting = false
        selection.clear()
    }

    // MARK: actions — each returns an IntentSender when the system must confirm.

    fun trash(items: List<MediaItem>): IntentSender? {
        if (items.isEmpty()) return null
        return if (repo.trashSupported) {
            repo.trashRequest(items.map { it.uri }, trash = true)
        } else {
            deleteLegacy(items)
        }
    }

    fun restore(items: List<MediaItem>): IntentSender? = repo.trashRequest(items.map { it.uri }, trash = false)

    fun deleteForever(items: List<MediaItem>): IntentSender? =
        if (repo.trashSupported) repo.deleteRequest(items.map { it.uri }) else deleteLegacy(items)

    private fun deleteLegacy(items: List<MediaItem>): IntentSender? {
        for (item in items) {
            val sender = repo.deleteLegacy(item.uri)
            if (sender != null) return sender
        }
        reload()
        return null
    }

    fun setFavorite(items: List<MediaItem>, favorite: Boolean): IntentSender? {
        val sender = repo.favoriteRequest(items, favorite)
        if (sender == null) reload()
        return sender
    }

    /** Saves a copy of [item] (Photos › Duplicate). */
    fun duplicate(item: MediaItem) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    val collection = if (item.isVideo) {
                        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    } else {
                        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    }
                    val base = item.name.substringBeforeLast('.')
                    val ext = item.name.substringAfterLast('.', if (item.isVideo) "mp4" else "jpg")
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "${base}_copy.$ext")
                        put(MediaStore.MediaColumns.MIME_TYPE, item.mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, item.relativePath.ifEmpty { "DCIM/Camera/" })
                        put(MediaStore.MediaColumns.DATE_TAKEN, item.date)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(collection, values) ?: throw IOException("insert failed")
                    resolver.openInputStream(item.uri).use { input ->
                        resolver.openOutputStream(uri).use { out ->
                            if (input == null || out == null) throw IOException("open failed")
                            input.copyTo(out)
                        }
                    }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                }.isSuccess
            }
            toast = getApplication<Application>().getString(if (ok) R.string.duplicated else R.string.action_failed)
        }
    }

    suspend fun details(item: MediaItem): MediaDetails = withContext(Dispatchers.IO) { repo.details(item) }

    val canFavorite: Boolean get() = !secure
    val canTrash: Boolean get() = !secure || Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
}
