package com.kuet.gymtest

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kuet.gymtest.analysis.ExerciseMonitorRegistry
import com.kuet.gymtest.session.WorkoutSessionViewModel
import com.kuet.gymtest.session.WorkoutSummary
import com.kuet.gymtest.ui.components.*
import com.kuet.gymtest.ui.theme.*
import com.kuet.gymtest.video.VideoAnalysisViewModel

private enum class OfflineRoute { Home, Video, Live }

/**
 * Offline (guest) mode: no account, no profile and nothing saved. Pick a measured exercise, then count it
 * live with the camera or upload a recorded video. Works with no internet.
 */
@Composable
fun OfflineScreen(workoutSession: WorkoutSessionViewModel, video: VideoAnalysisViewModel, onLogin: () -> Unit) {
    val catalogue = remember { RecommendationEngine.getAllExercises() }
    val monitors = remember { ExerciseMonitorRegistry.all }
    var route by rememberSaveable { mutableStateOf(OfflineRoute.Home) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var finished by remember { mutableStateOf<WorkoutSummary?>(null) }

    when (route) {
        OfflineRoute.Video -> {
            BackHandler { route = OfflineRoute.Home }
            VideoAnalysisScreen(video, onBack = { route = OfflineRoute.Home }, initialExercise = selected)
        }
        OfflineRoute.Live -> {
            val exercise = catalogue.find { it.name == selected }
            if (exercise == null) {
                LaunchedEffect(Unit) { route = OfflineRoute.Home }
            } else {
                val leave = { workoutSession.discard(); route = OfflineRoute.Home }
                BackHandler(onBack = leave)
                CompositionLocalProvider(LocalGlassBackdrop provides null) {
                    WorkoutSessionScreen(
                        exercise = exercise, viewModel = workoutSession, onBack = leave,
                        onFinish = { summary ->
                            workoutSession.discard()
                            finished = summary
                            route = OfflineRoute.Home
                        }
                    )
                }
            }
        }
        OfflineRoute.Home -> Column(Modifier.fillMaxSize()) {
            WorkoutHeader("Offline mode", "No account needed. Nothing is saved on this phone.")
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.Xl),
                verticalArrangement = Arrangement.spacedBy(Space.Md)
            ) {
                GlassCard(Modifier.fillMaxWidth(), fill = ActionGreen.copy(alpha = .3f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Md)) {
                        Icon(Icons.Default.CloudOff, null, tint = Forest)
                        Text("Counting runs on your phone, so it works without internet. " +
                                "Pick an exercise, then use the live camera or upload a video.",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                SectionHeading("Exercises")
                monitors.forEach { monitor ->
                    val exercise = catalogue.find { it.name == monitor.exerciseName }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Md)) {
                            if (exercise != null) ExerciseIcon(exercise)
                            Column(Modifier.weight(1f)) {
                                Text(monitor.exerciseName, style = MaterialTheme.typography.titleMedium)
                                Text(monitor.monitoringLabel, color = MutedInk, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(Space.Md))
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.Sm)) {
                            if (exercise != null) WorkoutPrimaryButton("Live camera", {
                                workoutSession.discard()
                                selected = monitor.exerciseName
                                route = OfflineRoute.Live
                            }, Modifier.weight(1f), icon = Icons.Default.CameraAlt)
                            OutlinedButton(
                                onClick = { selected = monitor.exerciseName; route = OfflineRoute.Video },
                                modifier = Modifier.weight(1f).heightIn(min = 54.dp), shape = WorkoutShapes.Control
                            ) {
                                Icon(Icons.Default.VideoLibrary, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(Space.Sm))
                                Text("Upload video", maxLines = 1)
                            }
                        }
                    }
                }
                TextButton(onClick = onLogin, modifier = Modifier.fillMaxWidth()) { Text("Log in or create an account") }
                Spacer(Modifier.height(Space.Lg))
            }
        }
    }

    finished?.let { summary ->
        AlertDialog(
            onDismissRequest = { finished = null },
            title = { Text("Workout finished") },
            text = {
                Text("${summary.exerciseName}: ${summary.totalReps} counted " +
                        (if (summary.totalReps == 1) "rep" else "reps") + ".\n" +
                        "Reps by set: ${summary.perSet.joinToString()} (target ${summary.targetReps} per set).\n" +
                        "Offline mode doesn't save workouts. Log in to keep a history.")
            },
            confirmButton = { TextButton(onClick = { finished = null }) { Text("Done") } },
            containerColor = IvoryLight
        )
    }
}