package io.github.louis1618.nosoundcamera.gallery

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.CancellationSignal
import android.util.Size
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A grid thumbnail. Loaded through MediaStore's own thumbnail cache, which is far faster than
 * decoding the original and works the same for photos and videos.
 */
data class MediaThumb(val uri: Uri, val isVideo: Boolean, val px: Int, val modified: Long = 0)

fun MediaItem.thumb(px: Int) = MediaThumb(uri, isVideo, px, modified)

class MediaThumbFetcher(private val data: MediaThumb, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val resolver = options.context.contentResolver
        val bitmap = suspendCancellableCoroutine<Bitmap> { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            try {
                val b = try {
                    resolver.loadThumbnail(data.uri, Size(data.px, data.px), signal)
                } catch (e: Exception) {
                    if (data.isVideo) throw e
                    // Formats without a cached thumbnail: decode a sampled copy ourselves.
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, data.uri)) { decoder, info, _ ->
                        val s = maxOf(info.size.width, info.size.height).toFloat() / data.px
                        if (s > 1f) decoder.setTargetSize((info.size.width / s).toInt().coerceAtLeast(1), (info.size.height / s).toInt().coerceAtLeast(1))
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                }
                cont.resume(b)
            } catch (e: Exception) {
                cont.resumeWithException(e)
            }
        }
        return ImageFetchResult(bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    class Factory : Fetcher.Factory<MediaThumb> {
        override fun create(data: MediaThumb, options: Options, imageLoader: ImageLoader): Fetcher =
            MediaThumbFetcher(data, options)
    }
}

class MediaThumbKeyer : Keyer<MediaThumb> {
    override fun key(data: MediaThumb, options: Options): String = "thumb:${data.uri}:${data.px}:${data.modified}"
}
