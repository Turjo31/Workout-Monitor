package com.kuet.gymtest

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kuet.gymtest.auth.AuthState
import com.kuet.gymtest.auth.AuthViewModel
import com.kuet.gymtest.data.CloudRepository
import com.kuet.gymtest.session.WorkoutSessionViewModel
import com.kuet.gymtest.ui.components.AppBackground
import com.kuet.gymtest.ui.components.LocalGlassBackdrop
import com.kuet.gymtest.ui.components.WorkoutBottomNavigation
import com.kuet.gymtest.ui.theme.GymTestTheme
import com.kuet.gymtest.video.VideoAnalysisViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Outlined.Home),
    Plan("Plan", Icons.Outlined.FitnessCenter),
    Exercises("Exercises", Icons.AutoMirrored.Outlined.ViewList),
    Profile("Profile", Icons.Outlined.Person)
}

class MainActivity : ComponentActivity() {
    private val workoutSession by viewModels<WorkoutSessionViewModel>()
    private val video by viewModels<VideoAnalysisViewModel>()
    private val auth by viewModels<AuthViewModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        setContent {
            GymTestTheme {
                AppBackground {
                    val status by auth.state.collectAsStateWithLifecycle()
                    when (status) {
                        AuthState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        AuthState.SignedOut -> AuthScreen(auth)
                        // Offline mode: no account, no profile, nothing saved.
                        AuthState.Guest -> OfflineScreen(workoutSession, video, onLogin = auth::leaveGuest)
                        is AuthState.SignedIn -> AppNavigation(workoutSession, video, onSignOut = auth::signOut)
                    }
                }
            }
        }
    }
}

@Composable
fun AppNavigation(workoutSession: WorkoutSessionViewModel, video: VideoAnalysisViewModel, onSignOut: () -> Unit = {}) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var profile by rememberSaveable(stateSaver = ProfileStateSaver) { mutableStateOf<UserProfile?>(null) }
    var activeExerciseName by rememberSaveable { mutableStateOf<String?>(null) }
    var history by rememberSaveable(stateSaver = HistoryStateSaver) { mutableStateOf(emptyList<WorkoutRecord>()) }
    var planNames by rememberSaveable(stateSaver = PlanNamesStateSaver) { mutableStateOf(emptyList<String>()) }
    var showPosePreview by rememberSaveable { mutableStateOf(false) }
    var showVideo by rememberSaveable { mutableStateOf(false) }

    // Cloud sync: load the account's data once after login, then keep Supabase up to date.
    var loaded by rememberSaveable { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var syncedProfile by remember { mutableStateOf<Pair<UserProfile, List<String>>?>(null) }
    var syncedIds by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(attempt) {
        if (loaded) return@LaunchedEffect
        loadError = null
        try {
            val data = CloudRepository.load()
            val cloudProfile = data.profile
            if (cloudProfile != null) {
                profile = cloudProfile
                planNames = data.planNames
                history = data.history
                syncedProfile = cloudProfile to data.planNames
                syncedIds = data.history.mapNotNull { it.sessionId }.toSet()
            }
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.message ?: "Please check your connection and try again."
        }
    }
    // Profile and plan are saved together. A failed save retries every 5 seconds while the app is open.
    LaunchedEffect(profile, planNames, loaded) {
        val p = profile ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        val snapshot = p to planNames
        while (snapshot != syncedProfile) {
            try {
                CloudRepository.saveProfile(p, planNames)
                syncedProfile = snapshot
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                delay(5000)
            }
        }
    }
    LaunchedEffect(history, loaded) {
        if (!loaded) return@LaunchedEffect
        val pending = history.filter { it.sessionId != null && it.kind != WorkoutRecordKind.LEGACY && it.sessionId !in syncedIds }
        if (pending.isEmpty()) return@LaunchedEffect
        while (true) {
            try {
                CloudRepository.saveRecords(pending)
                syncedIds = syncedIds + pending.mapNotNull { it.sessionId }
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                delay(5000)
            }
        }
    }

    val catalogue = remember { RecommendationEngine.getAllExercises() }
    val plan = planNames.mapNotNull { name -> catalogue.find { it.name == name } }
    val exercise = catalogue.find { it.name == activeExerciseName }
    val currentProfile = profile
    val screenState = rememberSaveableStateHolder()
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val startExercise: (Exercise) -> Unit = { workoutSession.discard(); activeExerciseName = it.name }
    val togglePlan: (Exercise) -> Unit = { selected ->
        planNames = if (selected.name in planNames) planNames - selected.name else planNames + selected.name
    }

    when {
        !loaded -> CloudLoadScreen(loadError, { attempt++ }, onSignOut)
        currentProfile == null -> OnboardingScreen {
            profile = it
            tab = Tab.Home
        }
        exercise != null -> {
            BackHandler { workoutSession.discard(); activeExerciseName = null }
            CompositionLocalProvider(LocalGlassBackdrop provides null) {
                WorkoutSessionScreen(
                    exercise = exercise,
                    viewModel = workoutSession,
                    onBack = { workoutSession.discard(); activeExerciseName = null },
                    onFinish = { summary ->
                        if (activeExerciseName != null) {
                            val record = if (com.kuet.gymtest.analysis.ExerciseMonitorRegistry.find(exercise.name) != null) summary?.let(WorkoutRecord::measured)
                            else WorkoutRecord(System.currentTimeMillis(), exercise.name,
                                java.util.UUID.randomUUID().toString(), WorkoutRecordKind.DEMO)
                            if (record != null) history = WorkoutHistoryCodec.appendOnce(history, record)
                            workoutSession.discard()
                            activeExerciseName = null
                        }
                    }
                )
            }
        }
        showVideo -> {
            BackHandler { showVideo = false }
            VideoAnalysisScreen(video, onBack = { showVideo = false })
        }
        showPosePreview -> {
            BackHandler { showPosePreview = false }
            CompositionLocalProvider(LocalGlassBackdrop provides null) {
                CameraScreen(onBack = { showPosePreview = false })
            }
        }
        else -> {
            BackHandler(enabled = tab != Tab.Home) { tab = Tab.Home }
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = { if (!keyboardVisible) WorkoutBottomNavigation(tab) { tab = it } }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
                    screenState.SaveableStateProvider(tab.name) {
                        when (tab) {
                            Tab.Home -> HomeScreen(currentProfile, plan, history, { tab = it }, startExercise)
                            Tab.Plan -> RecommendationScreen(
                                currentProfile, plan, { tab = Tab.Profile }, togglePlan, startExercise
                            )
                            Tab.Exercises -> ExercisePoolScreen(onStart = startExercise)
                            Tab.Profile -> ProfileScreen(
                                initial = currentProfile, history = history, plan = plan,
                                onOpenPlan = { tab = Tab.Plan },
                                onCamera = { showPosePreview = true },
                                onVideo = { showVideo = true },
                                onSignOut = onSignOut,
                                onSubmit = {
                                    profile = it
                                    val eligible = RecommendationEngine.matchingExercises(it).map(Exercise::name).toSet()
                                    planNames = planNames.filter { name -> name in eligible }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}