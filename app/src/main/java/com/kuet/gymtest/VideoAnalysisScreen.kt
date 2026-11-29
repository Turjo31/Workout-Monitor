package com.kuet.gymtest

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kuet.gymtest.analysis.ExerciseMonitorRegistry
import com.kuet.gymtest.ui.components.*
import com.kuet.gymtest.ui.theme.*
import com.kuet.gymtest.video.VideoAnalysisResult
import com.kuet.gymtest.video.VideoAnalysisViewModel
import com.kuet.gymtest.video.VideoUiState

private fun clock(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

/** Counts reps in a recorded video, fully on the phone. Nothing is saved or uploaded. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoAnalysisScreen(viewModel: VideoAnalysisViewModel, onBack: () -> Unit, initialExercise: String? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val names = remember { ExerciseMonitorRegistry.all.map { it.exerciseName } }
    var exercise by rememberSaveable { mutableStateOf(initialExercise?.takeIf { it in names } ?: names.first()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.analyze(uri, exercise)
    }
    BackHandler(enabled = state is VideoUiState.Running) { viewModel.cancel() }
    Column(Modifier.fillMaxSize()) {
        WorkoutHeader("Analyze a video", "Count reps from a recording. Works offline.", onBack = onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.Xl),
            verticalArrangement = Arrangement.spacedBy(Space.Lg)
        ) {
            when (val s = state) {
                is VideoUiState.Running -> GlassCard(Modifier.fillMaxWidth()) {
                    Text("Analyzing $exercise…", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(Space.Md))
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth(),
                        color = Forest, trackColor = ActionGreen.copy(alpha = .45f))
                    Spacer(Modifier.height(Space.Sm))
                    Text("${(s.progress * 100).toInt()}% · this takes about as long as the video",
                        color = MutedInk, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { viewModel.cancel() }) { Text("Cancel") }
                }
                is VideoUiState.Done -> ResultCard(s.result) { viewModel.reset() }
                else -> {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Text("1. Pick the exercise", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(Space.Sm))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.Sm)) {
                            names.forEach { WorkoutFilterChip(it, it == exercise) { exercise = it } }
                        }
                        ExerciseMonitorRegistry.find(exercise)?.let {
                            Spacer(Modifier.height(Space.Sm))
                            Text("Best view: ${it.setupGuidance}", color = MutedInk, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Text("2. Choose a video", style = MaterialTheme.typography.titleMedium)
                        Text("Keep the whole body in frame with the camera still and good light. " +
                            "Dim light or a cluttered background lowers accuracy.",
                            color = MutedInk, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(Space.Md))
                        WorkoutPrimaryButton("Choose a video", {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        }, Modifier.fillMaxWidth(), icon = Icons.Default.VideoLibrary)
                        if (s is VideoUiState.Failed) {
                            Spacer(Modifier.height(Space.Md))
                            Text(s.message, color = SoftError, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            Spacer(Modifier.height(Space.Lg))
        }
    }
}

@Composable
private fun ResultCard(result: VideoAnalysisResult, onAgain: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Text(result.exerciseName, style = MaterialTheme.typography.titleMedium, color = MutedInk)
        Text(result.reps.toString(), style = MaterialTheme.typography.displaySmall, color = Forest)
        Text(if (result.reps == 1) "rep counted" else "reps counted", style = MaterialTheme.typography.bodyMedium)
        if (result.repTimesMs.isNotEmpty()) {
            Spacer(Modifier.height(Space.Sm))
            Text("At " + result.repTimesMs.joinToString(" · ") { clock(it) }, color = MutedInk,
                style = MaterialTheme.typography.bodySmall)
        }
    }
    GlassCard(Modifier.fillMaxWidth()) {
        Text("Video quality", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Space.Sm))
        Text("Length: ${clock(result.durationMs)}")
        Text("Body found in ${result.poseFoundPercent}% of frames")
        Text("Tracking reliable in ${result.trackedPercent}% of frames")
        if (result.poseFoundPercent < 60) {
            Spacer(Modifier.height(Space.Sm))
            Text("The body was found in fewer than 60% of frames. Try better light, a plainer background, " +
                "or a view with the whole body visible.", color = MutedInk, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (result.formAssessed && result.reps > 0) GlassCard(Modifier.fillMaxWidth()) {
        Text("Form assessment", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Space.Sm))
        Text("No tracked form issue: ${result.goodFormReps}")
        Text("${result.formIssueLabel}: ${result.formIssueReps}")
        if (result.notAssessedReps > 0) Text("Not assessed: ${result.notAssessedReps}")
        Text("2D estimate; not a technique or safety rating.", color = MutedInk, style = MaterialTheme.typography.bodySmall)
    }
    if (result.incompleteAttempts + result.trackingInterruptedAttempts > 0) GlassCard(Modifier.fillMaxWidth()) {
        Text("Uncounted attempts", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Space.Sm))
        Text("Incomplete attempt: ${result.incompleteAttempts}")
        Text("Tracking interrupted mid-attempt: ${result.trackingInterruptedAttempts}")
        Text("These are observed attempts, not confirmed missed repetitions.", color = MutedInk,
            style = MaterialTheme.typography.bodySmall)
    }
    WorkoutPrimaryButton("Analyze another video", onAgain, Modifier.fillMaxWidth())
}
