# Workout-Monitor

An Android app that watches you exercise through the phone camera and **counts repetitions in real time**.
Pose detection runs entirely on the device, so it works without an internet connection. Signed-in users also get a
profile, a workout plan and a history that sync to their account.

> **Status:** university project, under active development. Rep counting is a 2D camera estimate. The thresholds are
> engineering defaults that still need calibration on more people and devices. It is not a medical or technique-safety tool.

![App flow](docs/workout-monitor-flow-preview.png)

*Editable source of this diagram: [`docs/workout-monitor-flow.drawio`](docs/workout-monitor-flow.drawio) (open with [diagrams.net](https://app.diagrams.net)).*

## Features

- **Live rep counting** with the front or rear camera, a skeleton overlay, live feedback and per-set progress.
- **Seven measured exercises** (see the table below). Other catalog exercises run as a clearly labelled timer demo and are never counted as measured.
- **Session control:** Start, Pause/Resume, whole-workout Reset, manual Next Set and Finish. Paused or interrupted movement is never counted.
- **Summaries:** reps per set, form notes for exercises that support them, and observed incomplete or tracking-interrupted attempts.
- **Video analysis:** pick a recorded video and get a rep count, form notes and tracking quality. Runs on the phone, works offline.
- **Accounts:** email and password sign-up through Supabase, with email confirmation.
- **Cloud sync:** profile (including an optional display name), workout plan and workout history, protected by row-level security.
- **Offline mode:** no account, no profile, nothing saved. Choose a measured exercise and count it live or from a video.
- **Library, plan and history:** searchable exercise catalog with filters, a personal plan, weekly activity and streaks.

### Measured exercises

| Exercise | Camera view | Notes |
| --- | --- | --- |
| Bodyweight Squat | Side | Knee angle state machine with hysteresis |
| Push-up | Side, phone at floor level | Elbow angle plus plank check; elbow-only motion is rejected |
| Jumping Jacks | Front | Arms and feet open/closed cycle |
| Biceps Curl | Side, one arm | Counts a full cycle; flags elbow movement as a form note |
| Lateral Raise | Front, both arms | Arm-height and bend check |
| Dumbbell Shoulder Press | Front, both arms | Rack → overhead → rack cycle |
| Standing Oblique Crunch | Front | Knee lift plus elbow-to-knee closeness; side bend as a form note |

Exercise names must match the catalog exactly to be routed to a measured analyzer.

## How it works

```
Camera / video frame
      │  CameraX ImageAnalysis, or MediaCodec for video files
      ▼
MediaPipe Pose Landmarker (on device)          →  33 body landmarks
      ▼
PoseFrame  (upright, unmirrored, timestamped)
      ▼
ExerciseAnalyzer  (one pure-Kotlin state machine per exercise)  →  repetition events, feedback, form notes
      ▼
WorkoutSessionController  (the one ledger: sets, reps, attempts)  →  WorkoutSessionViewModel  →  Compose UI
```

- **Analyzers are independent of the camera.** They take timestamped landmarks and return results, so they are unit-tested
  with synthetic poses and reused unchanged for video analysis.
- **Strategy + registry:** `ExerciseMonitorRegistry` maps an exact exercise name to a factory that returns a fresh analyzer.
  Adding an exercise needs a new analyzer file, a test, and one registry entry. See
  [`docs/adding-exercise-analyzers.md`](docs/adding-exercise-analyzers.md).
- **Safety rules in the pipeline:** frames are rejected when landmarks are low-confidence, out of frame, out of order or too far
  apart in time, and uncertain partial movement is cancelled instead of counted. Frame epochs stop old results from
  committing after a pause, reset or camera switch.

### Project layout

```
app/src/main/java/com/kuet/gymtest/
├── MainActivity.kt                  navigation, auth gate, cloud sync
├── AuthScreen.kt  OfflineScreen.kt  VideoAnalysisScreen.kt  CloudLoadScreen.kt
├── Home / Recommendation / ExercisePool / Profile / Onboarding screens
├── MeasuredWorkoutScreen.kt  WorkoutSessionScreen.kt  CameraScreen.kt
├── CameraPreview.kt  PoseCamera.kt  PoseDetector.kt  PoseOverlay.kt  CameraFrameConversion.kt
├── analysis/    analyzers, ExerciseMonitorRegistry, FeedbackPresenter, PoseGeometry, FrameClock
├── session/     WorkoutSessionController, WorkoutSessionViewModel
├── video/       VideoDecoder, VideoAnalyzer, VideoRepCounter, VideoAnalysisViewModel
├── auth/        AuthViewModel
├── data/        SupabaseProvider, CloudRepository, LocalStore
└── ui/          components and theme (warm glass design system)
```

## Tech stack

| Area | Choice |
| --- | --- |
| Language / UI | Kotlin 2.2, Jetpack Compose (BOM 2026.02.01), Material 3 |
| Build | Android Gradle Plugin 9.4.1, `minSdk 26`, `targetSdk 37` |
| Camera | CameraX 1.6.2 |
| Pose detection | MediaPipe Tasks Vision 1.1.0 (`pose_landmarker_lite.task`) |
| Backend | Supabase (Auth + Postgres) through supabase-kt 3.2.4 with Ktor 3.3.0 |
| Visual effect | Haze 1.6.10 (glass blur) |
| Tests | JUnit 4 (local JVM) |

## Getting started

### Prerequisites

- Android Studio (recent), Android SDK 37.
- JDK 25 for the Gradle daemon (see `gradle/gradle-daemon-jvm.properties`). Java source and target compatibility is 11.
- A physical Android device is strongly recommended. The camera and pose pipeline are not tested on emulators.

### 1. Clone and add your keys

```bash
git clone https://github.com/Turjo31/Workout-Monitor-.git
cd Workout-Monitor-
```

Create or edit `local.properties` in the project root. It is ignored by Git and must never be committed:

```properties
sdk.dir=C\:\\Users\\YOU\\AppData\\Local\\Android\\Sdk
supabase.url=https://YOUR-PROJECT-ID.supabase.co
supabase.anonKey=YOUR-ANON-OR-PUBLISHABLE-KEY
```

- Use the **anon / publishable** key only. Never use the `service_role` or secret key, and never put keys in the repository.
- The URL is just `https://<project-id>.supabase.co`, with no `/rest/v1` and no trailing slash.
- With the keys missing the app still builds. Sign-up reports "Supabase isn't configured", but **offline mode** works.

### 2. Set up Supabase (only needed for accounts and sync)

1. Create a project at [supabase.com](https://supabase.com).
2. Open **SQL Editor** and run:

```sql
create table public.profiles (
  user_id uuid primary key default auth.uid() references auth.users(id) on delete cascade,
  age int not null check (age between 10 and 100),
  gender text not null,
  goal text not null,
  fitness_level text not null,
  equipment text not null,
  plan_names text[] not null default '{}',
  display_name text check (display_name is null or char_length(display_name) <= 30),
  updated_at timestamptz not null default now()
);

create table public.workout_records (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  session_id text,
  exercise_name text not null,
  performed_at timestamptz not null,
  kind text not null check (kind in ('LEGACY','DEMO','MEASURED')),
  per_set_reps int[],
  target_sets int,
  target_reps int,
  unique (user_id, session_id)
);

alter table public.profiles enable row level security;
alter table public.workout_records enable row level security;

create policy "own profile" on public.profiles for all
  using (auth.uid() = user_id) with check (auth.uid() = user_id);
create policy "own records" on public.workout_records for all
  using (auth.uid() = user_id) with check (auth.uid() = user_id);
```

3. **Authentication → Providers → Email:** keep "Confirm email" on for real use (turn it off only for quick local testing).
4. **Authentication → URL Configuration:** set **Site URL** (and add it to Redirect URLs) to a page you control, for example a
   static "Email confirmed" page. The default points at `localhost`, so the confirmation link ends on an error page even though
   the email is confirmed. Supabase's built-in mail sender allows only a few emails per hour.

### 3. Build and run

```bash
./gradlew :app:assembleDebug
```

On Windows PowerShell (the extra flag is an existing workaround for the Kotlin daemon):

```powershell
.\gradlew.bat :app:assembleDebug '-Pkotlin.compiler.execution.strategy=in-process' --console=plain
```

Run from Android Studio on a device. If installing over an existing build fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`,
the debug signing keys differ. Do not uninstall or clear data to work around it.

## Testing

```powershell
# local JVM tests: analyzers, session controller, history codec, registry
.\gradlew.bat :app:testDebugUnitTest --rerun '-Pkotlin.compiler.execution.strategy=in-process' --console=plain

# lint and the Android test APK
.\gradlew.bat :app:lintDebug :app:assembleDebugAndroidTest
```

- Analyzer tests feed synthetic poses (full, partial, noisy, interrupted and reset cases) and run without a device.
- Instrumented tests need a connected device. Check the signing note above before running them on a phone that has your data.
- CI is manual only (`workflow_dispatch`); the emulator job is disabled.

## Privacy

- Pose detection runs on the device. **Camera frames and videos are never uploaded.**
- Signed-in users store their profile, plan and workout history in Supabase, readable only by that user (row-level security).
- Offline mode stores nothing on the phone except a flag that offline mode is on.

## Known limitations

- **Lighting and background (current focus).** In dim light the body may not be detected, and a cluttered background (for
  example clothes hanging behind the legs) can pull landmarks off the body.
- **2D estimates only.** Angles are measured in the image plane. Camera placement matters: each exercise has a required view.
- **Single person.** The model tracks one pose and cannot tell people apart.
- **Thresholds are provisional.** They need calibration across more users, body types and devices.
- Saved-instance state is not durable storage; only the Supabase copy persists across reinstalls.

## Roadmap

- Better low-light and clutter handling (model choice, exposure, brightening, person mask).
- Normalized database schema (a plan table and a sets table instead of array columns).
- Automatic switch to offline mode when there is no internet connection.
- Deep link for the email confirmation so it opens the app.

## Documentation

- [`docs/adding-exercise-analyzers.md`](docs/adding-exercise-analyzers.md): how to add a measured exercise.
- [`docs/squat-monitoring-design.md`](docs/squat-monitoring-design.md) and [`docs/squat-monitoring-verification.md`](docs/squat-monitoring-verification.md): design and verification record.
- [`docs/samsung-device-testing.md`](docs/samsung-device-testing.md): physical-device test checklist.
- `AGENTS.md`, `ARCHITECTURE.md`, `DECISIONS.md`, `TASKS.md`, `PROJECT.md`, `CONTEXT.md`: working notes and decision log.

## License

No license has been chosen yet. Until one is added, all rights are reserved by the authors.
