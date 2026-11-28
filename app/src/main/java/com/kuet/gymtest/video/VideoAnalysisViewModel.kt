package com.kuet.gymtest.video

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kuet.gymtest.analysis.ExerciseMonitorRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface VideoUiState {
    data object Idle : VideoUiState
    data class Running(val progress: Float) : VideoUiState
    data class Done(val result: VideoAnalysisResult) : VideoUiState
    data class Failed(val message: String) : VideoUiState
}

/** Runs one video analysis at a time on a background thread. Nothing is saved or uploaded. */
class VideoAnalysisViewModel(application: Application) : AndroidViewModel(application) {
    private val mutableState = MutableStateFlow<VideoUiState>(VideoUiState.Idle)
    val state: StateFlow<VideoUiState> = mutableState.asStateFlow()
    private var job: Job? = null

    fun analyze(uri: Uri, exerciseName: String) {
        val definition = ExerciseMonitorRegistry.find(exerciseName)
        if (definition == null) {
            mutableState.value = VideoUiState.Failed("No measured analysis exists for $exerciseName.")
            return
        }
        job?.cancel()
        mutableState.value = VideoUiState.Running(0f)
        job = viewModelScope.launch(Dispatchers.Default) {
            try {
                VideoPoseSource.open(getApplication(), uri).use { source ->
                    val result = VideoRepCounter.count(
                        definition, source.durationMs, source::poseAt,
                        onProgress = { mutableState.value = VideoUiState.Running(it) },
                        isCancelled = { !isActive }
                    )
                    mutableState.value = if (result != null) VideoUiState.Done(result) else VideoUiState.Idle
                }
            } catch (e: CancellationException) {
                mutableState.value = VideoUiState.Idle
                throw e
            } catch (e: Exception) {
                mutableState.value = VideoUiState.Failed(
                    "Couldn't analyze that video. Try an MP4 recorded on a phone. ${e.message.orEmpty()}".trim()
                )
            }
        }
    }

    fun cancel() { job?.cancel() }

    fun reset() {
        job?.cancel()
        mutableState.value = VideoUiState.Idle
    }

    override fun onCleared() { job?.cancel() }
}
