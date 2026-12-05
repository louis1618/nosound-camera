package io.github.louis1618.nosoundcamera.camera

import android.graphics.Bitmap
import android.util.Log
import androidx.camera.core.ImageProxy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A merged still in sensor orientation plus the rotation needed to make it upright. */
class RawStill(val bitmap: Bitmap, val rotation: Int, val timestampNs: Long, val frames: Int)

/**
 * Silent Frame Engine: builds photos from the full-resolution YUV stream of ImageAnalysis.
 * Frames never go through the camera's still-capture request, so no firmware can attach a
 * shutter sound to them.
 *
 * The newest frame is always held, which gives zero shutter lag. The analysis thread only
 * converts frames (fast, native) and hands them over; merging runs on a worker so the camera
 * keeps streaming. A capture never fails just because merging is slow or memory is short: it
 * falls back to fewer frames, and at worst to the single frame that was on screen.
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
            pending?.cancel()
            pending = null
        }
    }

    /**
     * Captures [frameCount] consecutive frames (the first is the one on screen when the shutter
     * was pressed) and merges them. [onProgress] reports 0…1.
     */
    suspend fun capture(frameCount: Int, brighten: Float = 0f, onProgress: (Float) -> Unit = {}): RawStill {
        val needed = frameCount.coerceAtLeast(1)
        // Right after a mode switch there may be no frame yet: wait briefly for one.
        var first = synchronized(lock) { latest.also { latest = null } }
        if (first == null) {
            withTimeoutOrNull(2500L) {
                while (first == null) {
                    delay(30)
                    first = synchronized(lock) { latest.also { latest = null } }
                }
            }
        }
        val firstFrame = first ?: throw IllegalStateException("No camera frames")
        val collector = Collector(needed - 1)
        if (needed > 1) synchronized(lock) {
            pending?.cancel()
            pending = collector
        }
        return withContext(Dispatchers.Default) {
            try {
                val rotation = firstFrame.imageInfo.rotationDegrees
                val timestamp = firstFrame.imageInfo.timestamp
                val firstBitmap = try {
                    firstFrame.toBitmap()
                } finally {
                    firstFrame.close()
                }
                if (needed == 1) return@withContext RawStill(firstBitmap, rotation, timestamp, 1)
                onProgress(1f / needed)
                val merger = try {
                    FrameMerger(firstBitmap)
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "merge skipped (memory)", e)
                    return@withContext RawStill(firstBitmap, rotation, timestamp, 1)
                }
                firstBitmap.recycle()
                var received = 1
                while (received < needed) {
                    val frame = withTimeoutOrNull(if (received == 1) 1500L else 900L) {
                        collector.channel.receiveCatching().getOrNull()
                    } ?: break
                    collector.inFlight.decrementAndGet()
                    try {
                        merger.add(frame)
                    } catch (e: OutOfMemoryError) {
                        Log.w(TAG, "merge stopped at $received frames (memory)", e)
                        break
                    } finally {
                        frame.recycle()
                    }
                    received++
                    onProgress(received.toFloat() / needed)
                }
                RawStill(merger.result(brighten), rotation, timestamp, merger.frameCount)
            } finally {
                synchronized(lock) { if (pending === collector) pending = null }
                collector.cancel()
            }
        }
    }

    /** Receives frames on the analysis thread; at most two converted frames wait at a time. */
    private class Collector(val needed: Int) {
        val channel = Channel<Bitmap>(capacity = 4)
        val inFlight = AtomicInteger(0)
        private var accepted = 0
        @Volatile private var cancelled = false

        /** Returns true when the collector needs no more frames. Does not close [image]. */
        fun offer(image: ImageProxy): Boolean {
            if (cancelled || accepted >= needed) return true
            if (inFlight.get() >= 2) return false
            val bitmap = try {
                image.toBitmap()
            } catch (e: Throwable) {
                Log.w(TAG, "frame conversion failed", e)
                return false
            }
            if (channel.trySend(bitmap).isSuccess) {
                inFlight.incrementAndGet()
                accepted++
            } else {
                bitmap.recycle()
            }
            if (accepted >= needed) {
                channel.close()
                return true
            }
            return false
        }

        fun cancel() {
            cancelled = true
            channel.close()
            while (true) {
                val b = channel.tryReceive().getOrNull() ?: break
                b.recycle()
            }
        }
    }

    private companion object {
        const val TAG = "FrameStillEngine"
    }
}
