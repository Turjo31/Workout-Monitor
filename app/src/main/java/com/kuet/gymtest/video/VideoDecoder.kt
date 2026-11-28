package com.kuet.gymtest.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Decodes a video once, in order, and hands over about one frame every [stepMs] as a small upright bitmap.
 * Sequential decoding avoids the per-frame seek and decoder start-up cost of MediaMetadataRetriever,
 * which made long videos take several times their own length.
 */
object VideoDecoder {
    private const val TIMEOUT_US = 10_000L
    private const val MAX_SIDE = 640

    /**
     * Calls [onFrame] with the time since the first frame, a bitmap the callee must recycle, and the video length.
     * Returns the video length in ms, or null if [isCancelled] became true.
     */
    fun decode(
        context: Context, uri: Uri, stepMs: Long, isCancelled: () -> Boolean,
        onFrame: (timeMs: Long, bitmap: Bitmap, durationMs: Long) -> Unit
    ): Long? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: error("This file has no video track.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: error("Unknown video format.")
            val durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var firstMs = -1L
            var nextTarget = 0L
            var lastMs = 0L
            while (!outputDone) {
                if (isCancelled()) return null
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val buffer = decoder.getInputBuffer(index) ?: error("Decoder gave no input buffer.")
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                if (out < 0) continue // try again later, or the output format changed
                val endOfStream = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                if (info.size > 0) {
                    val ptsMs = info.presentationTimeUs / 1000
                    if (firstMs < 0) firstMs = ptsMs
                    val timeMs = ptsMs - firstMs
                    if (timeMs >= nextTarget) {
                        decoder.getOutputImage(out)?.use { image ->
                            onFrame(timeMs, toBitmap(image, rotation), durationMs)
                        }
                        while (nextTarget <= timeMs) nextTarget += stepMs
                        lastMs = timeMs
                    }
                }
                decoder.releaseOutputBuffer(out, false)
                if (endOfStream) outputDone = true
            }
            return max(durationMs, lastMs)
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            codec?.release()
            extractor.release()
        }
    }

    private fun bytesOf(buffer: ByteBuffer): ByteArray {
        val copy = buffer.duplicate()
        return ByteArray(copy.remaining()).also { copy.get(it) }
    }

    /** YUV_420_888 to a downscaled, upright ARGB bitmap. Sampling while converting keeps this to a few milliseconds. */
    private fun toBitmap(image: Image, rotation: Int): Bitmap {
        val crop = image.cropRect
        val srcW = crop.width()
        val srcH = crop.height()
        val scale = min(1f, MAX_SIDE / max(srcW, srcH).toFloat())
        val outW = max(2, (srcW * scale).toInt())
        val outH = max(2, (srcH * scale).toInt())
        val (yPlane, uPlane, vPlane) = image.planes.let { Triple(it[0], it[1], it[2]) }
        val y = bytesOf(yPlane.buffer)
        val u = bytesOf(uPlane.buffer)
        val v = bytesOf(vPlane.buffer)
        val pixels = IntArray(outW * outH)
        var i = 0
        for (oy in 0 until outH) {
            val sy = crop.top + oy * srcH / outH
            val cy = sy shr 1
            for (ox in 0 until outW) {
                val sx = crop.left + ox * srcW / outW
                val cx = sx shr 1
                val yy = (y[min(sy * yPlane.rowStride + sx * yPlane.pixelStride, y.size - 1)].toInt() and 0xFF) - 16
                val uu = (u[min(cy * uPlane.rowStride + cx * uPlane.pixelStride, u.size - 1)].toInt() and 0xFF) - 128
                val vv = (v[min(cy * vPlane.rowStride + cx * vPlane.pixelStride, v.size - 1)].toInt() and 0xFF) - 128
                val c = max(yy, 0) * 1192
                val r = ((c + 1634 * vv) shr 10).coerceIn(0, 255)
                val g = ((c - 400 * uu - 832 * vv) shr 10).coerceIn(0, 255)
                val b = ((c + 2066 * uu) shr 10).coerceIn(0, 255)
                pixels[i++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
        if (rotation == 0) return bitmap
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, outW, outH, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}