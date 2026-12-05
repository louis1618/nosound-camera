package io.github.louis1618.nosoundcamera.camera

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.camera.core.ImageProxy
import java.io.File

/**
 * Encodes analysis frames into an H.264 movie at 30 fps with explicit timestamps, so a frame
 * taken every half second (or slower) plays back as a time-lapse. MediaCodec makes no sound.
 */
class TimeLapseEncoder(private val file: File, width: Int, height: Int, rotationDegrees: Int) {
    private val width = width and 1.inv()
    private val height = height and 1.inv()
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxerStarted = false
    var frames = 0
        private set

    init {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, this.width, this.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (this@TimeLapseEncoder.width * this@TimeLapseEncoder.height * 6).coerceAtMost(40_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        muxer.setOrientationHint(((rotationDegrees % 360) + 360) % 360)
    }

    /** Appends one frame; must be called from a single thread. */
    fun append(image: ImageProxy) {
        val index = codec.dequeueInputBuffer(50_000)
        if (index < 0) { drain(false); return }
        val input = codec.getInputImage(index)
        if (input == null) {
            codec.queueInputBuffer(index, 0, 0, ptsUs(frames), 0)
            return
        }
        val w = minOf(width, image.width)
        val h = minOf(height, image.height)
        for (p in 0 until 3) {
            val src = image.planes[p]
            val dst = input.planes[p]
            val pw = if (p == 0) w else w / 2
            val ph = if (p == 0) h else h / 2
            val sBuf = src.buffer
            val dBuf = dst.buffer
            val sRow = src.rowStride
            val sPix = src.pixelStride
            val dRow = dst.rowStride
            val dPix = dst.pixelStride
            if (sPix == 1 && dPix == 1) {
                val row = ByteArray(pw)
                for (y in 0 until ph) {
                    sBuf.position(y * sRow); sBuf.get(row, 0, pw)
                    dBuf.position(y * dRow); dBuf.put(row, 0, pw)
                }
            } else {
                for (y in 0 until ph) {
                    val so = y * sRow
                    val dO = y * dRow
                    for (x in 0 until pw) dBuf.put(dO + x * dPix, sBuf.get(so + x * sPix))
                }
            }
        }
        codec.queueInputBuffer(index, 0, width * height * 3 / 2, ptsUs(frames), 0)
        frames++
        drain(false)
    }

    /** Finishes the file; returns false when nothing was recorded. */
    fun finish(): Boolean {
        runCatching {
            val index = codec.dequeueInputBuffer(500_000)
            if (index >= 0) codec.queueInputBuffer(index, 0, 0, ptsUs(frames), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        }
        runCatching { codec.stop() }
        codec.release()
        val ok = muxerStarted && frames > 0
        runCatching { if (muxerStarted) muxer.stop() }
        muxer.release()
        if (!ok) file.delete()
        return ok
    }

    fun cancel() {
        runCatching { codec.stop() }
        codec.release()
        runCatching { if (muxerStarted) muxer.stop() }
        muxer.release()
        file.delete()
    }

    private fun ptsUs(frame: Int): Long = frame * 1_000_000L / FPS

    private fun drain(endOfStream: Boolean) {
        var idle = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (endOfStream) 20_000 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++idle > 50) return
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxerStarted && buffer != null) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    companion object {
        const val FPS = 30
    }
}
