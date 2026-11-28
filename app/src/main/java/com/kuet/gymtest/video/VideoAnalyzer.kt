package com.kuet.gymtest.video

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.kuet.gymtest.analysis.ExerciseMonitorDefinition
import com.kuet.gymtest.analysis.PoseLandmark

/** Decodes the video once, runs on-device pose detection on each sampled frame and counts reps. */
object VideoAnalyzer {
    private const val MODEL = "pose_landmarker_lite.task"

    /** Returns null if [isCancelled] became true. Throws if the video can't be read. */
    fun analyze(
        context: Context, uri: Uri, definition: ExerciseMonitorDefinition,
        onProgress: (Float) -> Unit, isCancelled: () -> Boolean
    ): VideoAnalysisResult? {
        val landmarker = PoseLandmarker.createFromOptions(
            context.applicationContext,
            PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                .setRunningMode(RunningMode.VIDEO).setNumPoses(1)
                .setMinPoseDetectionConfidence(.5f).setMinPosePresenceConfidence(.5f)
                .setMinTrackingConfidence(.5f).build()
        )
        try {
            val session = VideoRepSession(definition)
            val duration = VideoDecoder.decode(context, uri, VideoRepCounter.STEP_MS, isCancelled) { timeMs, bitmap, total ->
                session.add(timeMs, detect(landmarker, bitmap, timeMs))
                if (total > 0) onProgress((timeMs.toFloat() / total).coerceIn(0f, 1f))
            } ?: return null
            return session.result(duration)
        } finally {
            landmarker.close()
        }
    }

    private fun detect(landmarker: PoseLandmarker, bitmap: Bitmap, timeMs: Long): VideoPose {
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
}