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
 * Feeds video frames, in time order, through the same analyzer and session ledger as live counting.
 * Pure Kotlin: the caller supplies poses, so it needs no camera or network and is unit-testable.
 */
class VideoRepSession(private val definition: ExerciseMonitorDefinition) {
    private val analyzer = definition.createAnalyzer().also { it.reset() }
    // The target is deliberately huge so no set ever "completes"; one long set holds every repetition.
    private val controller = WorkoutSessionController(definition.exerciseName, 1, 100_000).also { it.start() }
    private val repTimes = mutableListOf<Long>()
    private var frames = 0
    private var withPose = 0
    private var tracked = 0
    private var sequence = 0L

    /** [timeMs] must increase with every call. A null or empty pose is fed as "nobody found", as live mode does. */
    fun add(timeMs: Long, pose: VideoPose?) {
        val state = controller.state
        val frame = PoseFrame(
            FrameKey(state.sessionId, state.cameraEpoch, state.analysisEpoch, ++sequence), timeMs,
            pose?.width ?: 1, pose?.height ?: 1, pose?.landmarks.orEmpty()
        )
        val result = analyzer.processFrame(frame)
        val before = controller.state.totalReps
        controller.accept(result)
        if (controller.state.totalReps > before) repTimes += timeMs
        frames++
        if (pose != null && pose.landmarks.isNotEmpty()) withPose++
        if (result.trackingValid) tracked++
    }

    fun result(durationMs: Long): VideoAnalysisResult {
        val summary = controller.summary(durationMs)
        return VideoAnalysisResult(
            definition.exerciseName, summary.totalReps, repTimes.toList(), durationMs, frames, withPose, tracked,
            summary.goodFormReps, summary.formIssueReps, summary.notAssessedReps,
            summary.incompleteAttempts, summary.trackingInterruptedAttempts,
            definition.formIssueLabel, definition.summariesEnabled
        )
    }
}

object VideoRepCounter {
    /** About 15 frames per second, comfortably inside every analyzer's maximum frame gap. */
    const val STEP_MS = 66L

    /** Pull-style helper (used by tests): samples [poseAt] on a fixed grid. Returns null if cancelled. */
    fun count(
        definition: ExerciseMonitorDefinition,
        durationMs: Long,
        poseAt: (Long) -> VideoPose?,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): VideoAnalysisResult? {
        val session = VideoRepSession(definition)
        var time = 0L
        while (time <= durationMs) {
            if (isCancelled()) return null
            session.add(time, poseAt(time))
            if (durationMs > 0) onProgress((time.toFloat() / durationMs).coerceIn(0f, 1f))
            time += STEP_MS
        }
        return session.result(durationMs)
    }
}