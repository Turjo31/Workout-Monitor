package com.kuet.gymtest.video

import com.kuet.gymtest.analysis.ExerciseMonitorDefinition
import com.kuet.gymtest.analysis.FrameKey
import com.kuet.gymtest.analysis.PoseFrame
import com.kuet.gymtest.analysis.PoseLandmark
import com.kuet.gymtest.session.WorkoutSessionController

/** Pose found in one decoded video frame. Empty landmarks mean the model detected nobody. */
class VideoPose(val width: Int, val height: Int, val landmarks: List<PoseLandmark>)

data class VideoAnalysisResult(
    val exerciseName: String,
    val reps: Int,
    val repTimesMs: List<Long>,
    val durationMs: Long,
    val framesAnalyzed: Int,
    val framesWithPose: Int,
    val framesTracked: Int,
    val goodFormReps: Int,
    val formIssueReps: Int,
    val notAssessedReps: Int,
    val incompleteAttempts: Int,
    val trackingInterruptedAttempts: Int,
    val formIssueLabel: String,
    val formAssessed: Boolean
) {
    val poseFoundPercent get() = if (framesAnalyzed == 0) 0 else framesWithPose * 100 / framesAnalyzed
    val trackedPercent get() = if (framesAnalyzed == 0) 0 else framesTracked * 100 / framesAnalyzed
}

/**
 * Replays a recorded video through the same analyzers and session ledger as live counting.
 * Pure Kotlin: the caller supplies poses, so it runs without a camera or network and is unit-testable.
 */
object VideoRepCounter {
    /** About 15 frames per second, comfortably inside every analyzer's maximum frame gap. */
    const val STEP_MS = 66L

    /** Returns null if [isCancelled] became true. A frame with no pose is fed as an empty pose, as live mode does. */
    fun count(
        definition: ExerciseMonitorDefinition,
        durationMs: Long,
        poseAt: (Long) -> VideoPose?,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): VideoAnalysisResult? {
        val analyzer = definition.createAnalyzer().also { it.reset() }
        // The target is deliberately huge so no set ever "completes"; one long set holds every repetition.
        val controller = WorkoutSessionController(definition.exerciseName, 1, 100_000)
        controller.start()
        val repTimes = mutableListOf<Long>()
        var frames = 0
        var withPose = 0
        var tracked = 0
        var sequence = 0L
        var time = 0L
        while (time <= durationMs) {
            if (isCancelled()) return null
            val pose = poseAt(time)
            val state = controller.state
            val frame = PoseFrame(
                FrameKey(state.sessionId, state.cameraEpoch, state.analysisEpoch, ++sequence), time,
                pose?.width ?: 1, pose?.height ?: 1, pose?.landmarks.orEmpty()
            )
            val result = analyzer.processFrame(frame)
            val before = controller.state.totalReps
            controller.accept(result)
            if (controller.state.totalReps > before) repTimes += time
            frames++
            if (pose != null && pose.landmarks.isNotEmpty()) withPose++
            if (result.trackingValid) tracked++
            if (durationMs > 0) onProgress((time.toFloat() / durationMs).coerceIn(0f, 1f))
            time += STEP_MS
        }
        val summary = controller.summary(durationMs)
        return VideoAnalysisResult(
            definition.exerciseName, summary.totalReps, repTimes, durationMs, frames, withPose, tracked,
            summary.goodFormReps, summary.formIssueReps, summary.notAssessedReps,
            summary.incompleteAttempts, summary.trackingInterruptedAttempts,
            definition.formIssueLabel, definition.summariesEnabled
        )
    }
}
