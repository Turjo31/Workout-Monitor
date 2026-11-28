package com.kuet.gymtest.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.kuet.gymtest.analysis.PoseLandmark
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reads frames from a video file and runs on-device MediaPipe pose detection on them (VIDEO running mode).
 * Frames are upright and unmirrored like live frames, so the same analyzers apply. Close it when done.
 */
class VideoPoseSource private constructor(
    private val retriever: MediaMetadataRetriever,
    private val landmarker: PoseLandmarker,
    val durationMs: Long,
    private val codedWidth: Int,
    private val codedHeight: Int,
    private val rotation: Int
) : AutoCloseable {

    /** Null when no frame could be decoded at that time; otherwise empty landmarks mean nobody was detected. */
    fun poseAt(timeMs: Long): VideoPose? {
        val bitmap = frameAt(timeMs) ?: return null
        val image = BitmapImageBuilder(bitmap).build()
        try {
            val result = landmarker.detectForVideo(image, timeMs)
            val landmarks = result.landmarks().firstOrNull()?.map {
                PoseLandmark(it.x(), it.y(), it.z(), it.visibility().orElse(null), it.presence().orElse(null))
            }.orEmpty()
            return VideoPose(bitmap.width, bitmap.height, landmarks)
        } finally {
            image.close()
            bitmap.recycle()
        }
    }

    private fun frameAt(timeMs: Long): Bitmap? {
        val raw = retriever.getFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        var bitmap = raw
        // Some devices return the coded (unrotated) frame for portrait videos; rotate it upright ourselves.
        if ((rotation == 90 || rotation == 270) && codedWidth != codedHeight &&
            bitmap.width == codedWidth && bitmap.height == codedHeight
        ) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            raw.recycle()
        }
        val longest = max(bitmap.width, bitmap.height)
        if (longest > MAX_SIDE) {
            val scale = MAX_SIDE / longest.toFloat()
            val scaled = Bitmap.createScaledBitmap(
                bitmap, (bitmap.width * scale).roundToInt(), (bitmap.height * scale).roundToInt(), true
            )
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        return bitmap
    }

    override fun close() {
        try { landmarker.close() } finally { retriever.release() }
    }

    companion object {
        private const val MODEL = "pose_landmarker_lite.task"
        private const val MAX_SIDE = 720f

        fun open(context: Context, uri: Uri): VideoPoseSource {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                fun meta(key: Int) = retriever.extractMetadata(key)?.toLongOrNull()
                val duration = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.takeIf { it > 0 } ?: error("Couldn't read the length of this video.")
                val landmarker = PoseLandmarker.createFromOptions(
                    context.applicationContext,
                    PoseLandmarker.PoseLandmarkerOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                        .setRunningMode(RunningMode.VIDEO).setNumPoses(1)
                        .setMinPoseDetectionConfidence(.5f).setMinPosePresenceConfidence(.5f)
                        .setMinTrackingConfidence(.5f).build()
                )
                return VideoPoseSource(
                    retriever, landmarker, duration,
                    (meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) ?: 0L).toInt(),
                    (meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) ?: 0L).toInt(),
                    (meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0L).toInt()
                )
            } catch (e: Exception) {
                retriever.release()
                throw e
            }
        }
    }
}
