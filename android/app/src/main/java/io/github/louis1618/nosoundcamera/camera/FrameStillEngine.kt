package io.github.louis1618.nosoundcamera.camera

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

/** A merged still in sensor orientation plus the rotation needed to make it upright. */
class RawStill(val bitmap: Bitmap, val rotation: Int, val timestampNs: Long, val frames: Int)

/**
 * Silent Frame Engine: builds photos from the full-resolution YUV stream of ImageAnalysis.
 * Frames never go through the camera's still-capture request, so no firmware can attach a
 * shutter sound to them. The newest frame is always held, which gives zero shutter lag; more
 * frames are merged for noise reduction and Night mode.
 */
class FrameStillEngine {
    private val lock = Any()
    private var latest: ImageProxy? = null
    private var pending: Collector? = null

    /** Called on the analysis thread for every frame. Takes ownership of [image]. */
    fun onFrame(image: ImageProxy) {
        val collector = synchronized(lock) { pending }
        if (collector != null && collector.offer(image)) {
            synchronized(lock) { if (pending === collector) pending = null }
        }
        synchronized(lock) {
            latest?.close()
            latest = image
        }
    }

    val hasFrame: Boolean get() = synchronized(lock) { latest != null }

    fun reset() {
        synchronized(lock) {
            latest?.close()
            latest = null
            pending?.fail(IllegalStateException("Camera stopped"))
            pending = null
        }
    }

    /**
     * Captures [frameCount] consecutive frames (the first is the one on screen when the shutter
     * was pressed) and merges them. [onProgress] reports 0…1 on the analysis thread.
     */
    suspend fun capture(frameCount: Int, brighten: Float = 0f, onProgress: (Float) -> Unit = {}): RawStill {
        val collector = Collector(frameCount.coerceAtLeast(1), brighten, onProgress)
        val first = synchronized(lock) { latest.also { latest = null } }
        if (first != null) {
            collector.offer(first)
            first.close()
        }
        if (!collector.done) synchronized(lock) {
            pending?.fail(IllegalStateException("Superseded"))
            pending = collector
        }
        return withTimeout(4_000L + frameCount * 600L) { collector.result.await() }
    }

    private class Collector(val needed: Int, val brighten: Float, val onProgress: (Float) -> Unit) {
        val result = CompletableDeferred<RawStill>()
        private var merger: FrameMerger? = null
        private var rotation = 0
        private var timestamp = 0L
        private var received = 0
        val done: Boolean get() = result.isCompleted

        /** Returns true when the collector needs no more frames. Does not close [image]. */
        fun offer(image: ImageProxy): Boolean {
            if (done) return true
            try {
                val bitmap = image.toBitmap()
                val m = merger
                if (m == null) {
                    merger = FrameMerger(bitmap)
                    rotation = image.imageInfo.rotationDegrees
                    timestamp = image.imageInfo.timestamp
                } else {
                    m.add(bitmap)
                }
                bitmap.recycle()
                received++
                onProgress(received.toFloat() / needed)
                if (received >= needed) {
                    val merged = merger!!
                    result.complete(RawStill(merged.result(brighten), rotation, timestamp, merged.frameCount))
                    merger = null
                    return true
                }
            } catch (t: Throwable) {
                fail(t)
                return true
            }
            return false
        }

        fun fail(t: Throwable) {
            merger = null
            result.completeExceptionally(t)
        }
    }
}
