package com.masaai.app.videogen

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/**
 * Encodes a sequence of PNG/JPEG image frames into a standard H.264 (.mp4) video file
 * using Android's hardware MediaCodec + MediaMuxer with zero external FFmpeg bloat.
 */
object Mp4FrameMuxer {

    fun encodeFramesToMp4(
        frameFiles: List<File>,
        outputMp4: File,
        fps: Int,
    ): Boolean {
        if (frameFiles.isEmpty()) return false
        val firstBmp = BitmapFactory.decodeFile(frameFiles.first().absolutePath) ?: return false
        // H.264 requires even width/height
        val width = (firstBmp.width / 2) * 2
        val height = (firstBmp.height / 2) * 2
        firstBmp.recycle()
        if (width < 16 || height < 16) return false

        val safeFps = fps.coerceIn(4, 30)
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, (width * height * safeFps / 3).coerceIn(800_000, 8_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val codec = MediaCodec.createEncoderByType(mime)
        var muxer: MediaMuxer? = null
        var trackIndex = -1
        var muxerStarted = false

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val bufferInfo = MediaCodec.BufferInfo()
            val frameDurationUs = 1_000_000L / safeFps
            val pixels = IntArray(width * height)
            val yuvSize = width * height * 3 / 2
            val nv12 = ByteArray(yuvSize)

            for ((index, frameFile) in frameFiles.withIndex()) {
                val raw = BitmapFactory.decodeFile(frameFile.absolutePath) ?: continue
                val bmp = if (raw.width != width || raw.height != height) {
                    Bitmap.createScaledBitmap(raw, width, height, true).also { raw.recycle() }
                } else {
                    raw
                }
                bmp.getPixels(pixels, 0, width, 0, 0, width, height)
                bmp.recycle()
                argbToNv12(pixels, nv12, width, height)

                val inIdx = codec.dequeueInputBuffer(20_000L)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        val copyLen = minOf(inBuf.capacity(), nv12.size)
                        inBuf.put(nv12, 0, copyLen)
                        val ptsUs = index * frameDurationUs
                        codec.queueInputBuffer(inIdx, 0, copyLen, ptsUs, 0)
                    }
                }
                drainEncoder(codec, bufferInfo, muxer, trackIndex, muxerStarted) { newTrack, started ->
                    trackIndex = newTrack
                    muxerStarted = started
                }
            }

            // Signal end of stream
            val eosIdx = codec.dequeueInputBuffer(20_000L)
            if (eosIdx >= 0) {
                codec.queueInputBuffer(
                    eosIdx,
                    0,
                    0,
                    frameFiles.size * frameDurationUs,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
            }
            drainEncoder(codec, bufferInfo, muxer, trackIndex, muxerStarted, endOfStream = true) { newTrack, started ->
                trackIndex = newTrack
                muxerStarted = started
            }
            return outputMp4.exists() && outputMp4.length() > 1024L
        } catch (_: Throwable) {
            runCatching { outputMp4.delete() }
            return false
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun drainEncoder(
        codec: MediaCodec,
        bufferInfo: MediaCodec.BufferInfo,
        muxer: MediaMuxer,
        currentTrack: Int,
        currentlyStarted: Boolean,
        endOfStream: Boolean = false,
        onState: (Int, Boolean) -> Unit,
    ) {
        var track = currentTrack
        var started = currentlyStarted
        while (true) {
            val outIdx = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 20_000L else 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!started) {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        started = true
                        onState(track, started)
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0 && started) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(track, outBuf, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }

    private fun argbToNv12(argb: IntArray, nv12: ByteArray, width: Int, height: Int) {
        val frameSize = width * height
        var yIndex = 0
        var uvIndex = frameSize
        for (j in 0 until height) {
            for (i in 0 until width) {
                val c = argb[j * width + i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                nv12[yIndex++] = y.coerceIn(0, 255).toByte()
                if (j % 2 == 0 && i % 2 == 0 && uvIndex + 1 < nv12.size) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    nv12[uvIndex++] = u.coerceIn(0, 255).toByte()
                    nv12[uvIndex++] = v.coerceIn(0, 255).toByte()
                }
            }
        }
    }
}
