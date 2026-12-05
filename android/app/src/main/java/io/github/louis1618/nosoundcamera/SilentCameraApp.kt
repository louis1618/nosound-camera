package io.github.louis1618.nosoundcamera

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import io.github.louis1618.nosoundcamera.gallery.MediaThumbFetcher
import io.github.louis1618.nosoundcamera.gallery.MediaThumbKeyer
import io.github.louis1618.nosoundcamera.util.Haptics

class SilentCameraApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        Haptics.init(this)
    }

    /** One image loader for the gallery, viewer and editor: MediaStore thumbnails + video frames. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(MediaThumbFetcher.Factory())
                add(MediaThumbKeyer())
                add(VideoFrameDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
            .crossfade(120)
            .build()
}
