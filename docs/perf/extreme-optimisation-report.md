# Laterbox Android — Extreme Performance Optimisation Report

**Baseline Commit:** `6eac5e6b1a538d4116410366117f918f18c50405` (`main`, production baseline `v1.0.98`)
**Optimisation Branch:** `perf/extreme-android-optimisation`
**Target Device:** Samsung Galaxy A02s (`SM-A025F`), Android 12 (API 31), ARM32 (`armeabi-v7a`), ~2 GB RAM
**Build Variants Verified:** `publicDebug`, `internalDebug`, `publicBenchmark` (R8-minified, resource-shrunk, non-debuggable, `<profileable android:shell="true" />`), `:benchmark`, `:baselineprofile`

> [!IMPORTANT]
> **Measurement Provenance**
> This VM has no attached Samsung Galaxy A02s (`adb devices` empty) and no Android emulator installed. All on-device A02s Macrobenchmark metrics (`StartupBenchmark`, `DockBenchmark`, `NavigationBenchmark`, `ScrollBenchmark`, `DetailLoadBenchmark`) are explicitly marked **Pending (A02s)** until `./tools/perf/run_a02s_benchmarks.sh` executes on physical hardware. All VM proxy measurements below were captured directly from real R8 builds, Compose compiler reports, Robolectric Compose UI frame-stepping benchmarks, and deterministic JVM/SQLite unit benchmarks.

---

## 1. Initial Baseline (`6eac5e6`)

| Dimension / Benchmark | Measurement Source | Baseline (`6eac5e6`) | Notes |
|---|---|---|---|
| Cold Startup TTID / TTFD | On-device A02s `StartupBenchmark` | **Pending (A02s)** | Ready via `./tools/perf/run_a02s_benchmarks.sh --baseline` |
| Dock Expansion P95 Frame Overrun | On-device A02s `DockBenchmark` | **Pending (A02s)** | Added in this work |
| Home / Inbox / Watch Scroll P95 & Jank % | On-device A02s `ScrollBenchmark` | **Pending (A02s)** | Expanded to cover Home & Inbox |
| Dock Host Recompositions (30-frame 60Hz transition) | Code audit (`LaterboxDockedBottomBar.kt`) | ~30 recompositions / transition | `watchExpansion`/`inboxExpansion` delegated via `by` in composable body |
| Cold-Start Downloads Queries for Dock Badges | Code audit (`LaterboxNavGraph.kt`) | 9 combined flows (`uiState`) | Subscribed to asset filtering, storage aggregation, and inspection JSON parsing |
| Playback Stream Start Barrier (`MoviePlayerViewModel`) | Code audit (`MoviePlayerViewModel.kt`) | Blocked on `detailsDeferred.await()` | ExoPlayer waited for slow `getDetails()` even after `resolvePlayback()` finished |
| `app-public-armeabi-v7a-benchmark.apk` (R8) | VM R8 build | `55,193,428 bytes` (`52.64 MiB`) | Baseline R8 denominator |
| `app-public-arm64-v8a-benchmark.apk` (R8) | VM R8 build | `61,847,156 bytes` (`58.98 MiB`) | Baseline R8 denominator |
| `app-public-universal-benchmark.apk` (R8) | VM R8 build | `105,348,792 bytes` (`100.47 MiB`) | Baseline R8 denominator |
| Compose Compiler Stability (`app_publicDebug-module.json`) | Compose Compiler Report | `1,135 / 2,425` skippable, StrongSkipping `true`, only 9 composables with unstable params | UI model stability confirmed healthy |
| `Laterbox5xPerceivedSpeedBenchmarkTest` | VM Proxy (`publicDebug`) | `12.89 ms` total | Warm SWR + Detail CTA + Playback fallback + Catalogue repeat |
| `LaterboxEndToEndPerformanceBenchmarkTest` | VM Proxy (`publicDebug`) | `137.23 ms` total | 7 E2E subsystems |
| `LaterboxPerformanceBenchmarkSuiteTest` | VM Proxy (`publicDebug`) | `46.84 ms` total | 7 hot-path algorithms |
| `NetworkWaterfallBaselineTest` (Cold / Cached) | VM Proxy (`publicDebug`) | Cold `1881 ms` / Cached `1 ms` TTID, `17 ms` TTFD | MockWebServer + Robolectric |

---

## 2. Root-Cause Findings

### Confirmed Bottlenecks Addressed

1. **Bottom Dock Per-Frame Recomposition & Relayout (`LaterboxDockedBottomBar.kt`, `LaterboxChromeBlur.kt`, `Motion.kt`)**
   - `watchExpansion` and `inboxExpansion` were read directly via `by dockTransition.animateFloat(...)` inside `LaterboxDockedBottomBar`. On every 60 Hz frame, the entire dock recomposed, re-executed `.laterboxFrostedChrome(...)` (allocating a fresh `HazeChildScope` lambda every frame), re-measured all 4 `PrimaryDockItem`s via `Modifier.weight(...)` and `Modifier.width(...)`, allocated fresh `RoundedCornerShape` instances, and flipped `compactWidth = clamped > 0.25f` mid-animation causing a visible padding jump.
   - `PrimaryDockItem` and `ContextualDockActionItem` read `animateColorAsState` values directly in their container bodies instead of deferring pill backgrounds to `drawBehind` and isolating icon/label tint leaves.
   - `rememberReducedMotion()` invoked `Settings.Global.getFloat(...)` (Binder IPC) independently in multiple screens/components instead of reading a root-provided `LocalLaterboxReducedMotion`.

2. **Cold Startup Contention & Unnecessary Root Work (`LaterboxNavGraph.kt`, `DownloadsViewModel.kt`, `MainActivity.kt`)**
   - `LaterboxNavGraph` observed `downloadsViewModel.uiState` at root solely to render two dock badge booleans (`hasActiveDownloads`, `hasDownloadedNewEpisodes`), forcing `filterAssetsByCategory`, `getStorageBreakdown`, and `inspectionDao.getCompletedInspections()` (including `InspectionResultJsonAdapter.fromJson` JSON parsing) to execute on cold start.
   - `YouTubeTranscriptViewModel` (plus `YouTubeTranscriptExtractor` and `TranscriptExportManager`) was eagerly instantiated at root on every cold start even though it is only opened from Assistant or Saved Item Detail actions.
   - Cold-launched deep links / destination shortcuts (`movies`, `inbox`, `archive`, `downloads`) always composed `HomeScreen` first because `NavHost` hard-coded `startDestination = LaterboxDestination.Home.route`, and title deep links (`movies/detail/{providerId}/{titleId}`) waited until `MovieDetailScreen` composed before starting Room/network detail hydration.

3. **Playback Startup Barrier (`MoviePlayerViewModel.kt`)**
   - `MoviePlayerViewModel.load()` awaited `userPreferencesFlow.firstOrNull()`, `getSeriesPreferences()`, and `findOfflineEpisodeAsset()` sequentially before beginning playback resolution.
   - On the common online streaming path (`!hasPreferredDubLang`), `detailsDeferred.await() to playbackDeferred.await()` blocked `_uiState.update` (and therefore ExoPlayer stream preparation) until `getDetails()` also finished, even when `resolvePlayback()` had already completed.

4. **Scroll-Time Allocations (`MoviesScreen.kt`, `HomeScreen.kt`)**
   - `MoviesScreen` recomputed `uiState.watchlist.distinctBy { ... }.take(...)`, `dedupedFeed.discoverySections.distinctBy { ... }`, and per-section genre/country/sort string scans inside `LazyColumn`/`LazyRow` content lambdas.
   - `HomeScreen` recomputed `recentInbox.take(10)`, `upcomingReminders.any { it.isOverdue }`, and `homeCollections.take(4)` inside the `LazyColumn` scope.

5. **Stale Baseline Profile Generator & Incomplete Macrobenchmark Suite (`baselineprofile/`, `benchmark/`)**
   - `BaselineProfileGenerator.kt` and `BenchmarkNavigationHelper.kt` still searched for obsolete navigation-drawer tags (`Open navigation menu`, `drawer_movies_row`) instead of the current `LaterboxDockedBottomBar` selectors (`docked_bottom_bar_*`), and lacked dedicated `DockBenchmark` and `NavigationBenchmark` suites.

### Hypotheses Investigated and Ruled Out

- **Widespread Compose UI Model Instability**: Ruled out. Compose compiler reports (`app_publicDebug-module.json`, `app_publicDebug-composables.txt`) confirmed StrongSkipping is enabled and only 9 composables in the entire app accept unstable parameters (mostly ViewModels/DAOs/callbacks rather than scrolling item models).
- **Missing Image Sizing on Feed Cards**: Ruled out for core feeds. `LaterboxImageRequests.kt` already implements tiered `RGB_565` + `Precision.INEXACT` + TMDB CDN width rewriting (`posterMicro`, `posterCard`, `poster`, `backdropThumb`, `backdrop`, `avatar`, `localThumbnail`).

---

## 3. Changes Implemented

- **Bottom Dock & Chrome Motion**:
  - [LaterboxDockedBottomBar.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/ui/components/LaterboxDockedBottomBar.kt): Deferred `watchExpansionState` / `inboxExpansionState` reads strictly into custom `Layout` measure/placement (`DockedNavClusterRow`, `ExpandableDockCluster`), `drawBehind`, and `graphicsLayer`; gated contextual action composition with `derivedStateOf { expansionState.value > 0.01f }`; moved indicator pills to `drawBehind`; isolated `DockTintedIcon` / `DockTintedLabel` leaves; hoisted static `RoundedCornerShape` tokens; removed mid-animation `compactWidth` padding jump.
  - [LaterboxChromeBlur.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/ui/components/LaterboxChromeBlur.kt): Cached static `API31_HAZE_CHILD_CONFIG` and `AUTO_HAZE_CHILD_CONFIG` lambdas so `hazeChild` does not invalidate on parent recomposition.
  - [Motion.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/ui/theme/Motion.kt) & [Theme.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/ui/theme/Theme.kt): Provided `LocalLaterboxReducedMotion` once at theme root and tuned critically-damped dock spatial spring specs (`0.86f / 420f` expand, `0.90f / 480f` collapse).
  - [LaterboxNavTransitions.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/ui/navigation/LaterboxNavTransitions.kt): Tightened primary-tab crossfades to `140 ms` fade-in / `90 ms` fade-out while preserving child-screen slide+fade and reduced-motion `0 ms` transitions.
- **Startup, Downloads Badges & Deep Links**:
  - [DownloadsViewModel.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/media/ui/downloads/DownloadsViewModel.kt): Added lightweight `activeDownloadsCount: StateFlow<Int>` and `hasNewEpisodes: StateFlow<Boolean>` flows.
  - [LaterboxNavGraph.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/ui/navigation/LaterboxNavGraph.kt): Switched root dock badges to the lightweight flows; deferred `YouTubeTranscriptViewModel` creation until first activation; resolved top-level `initialStartDestination` directly; added `Laterbox.DeepLinkResolve` trace section.
  - [MainActivity.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/MainActivity.kt): Added `Laterbox.MainActivity.onCreate` trace section and lifecycle-scoped background `moviesRepository.getDetails(...)` prefetch on incoming title deep links.
- **Playback Startup**:
  - [MoviePlayerViewModel.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/movies/ui/MoviePlayerViewModel.kt): Parallelised preferences, series preferences, and offline asset lookup; removed the `getDetails()` barrier on the common online path so ExoPlayer receives the playable source immediately while details + next-episode title/still enrichment complete asynchronously.
- **Scrolling**:
  - [MoviesScreen.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/movies/ui/MoviesScreen.kt) & [HomeScreen.kt](file:///home/ubuntu/Laterbox-Android/app/src/main/java/com/laterbox/app/ui/home/HomeScreen.kt): Memoised list deduplication/slicing and section route parameter resolution with `remember`.
- **Baseline Profile & Macrobenchmarks**:
  - Updated [BaselineProfileGenerator.kt](file:///home/ubuntu/Laterbox-Android/baselineprofile/src/main/java/com/laterbox/baselineprofile/BaselineProfileGenerator.kt), [BenchmarkNavigationHelper.kt](file:///home/ubuntu/Laterbox-Android/benchmark/src/main/java/com/laterbox/benchmark/BenchmarkNavigationHelper.kt), [StartupBenchmark.kt](file:///home/ubuntu/Laterbox-Android/benchmark/src/main/java/com/laterbox/benchmark/StartupBenchmark.kt), [ScrollBenchmark.kt](file:///home/ubuntu/Laterbox-Android/benchmark/src/main/java/com/laterbox/benchmark/ScrollBenchmark.kt), and [run_a02s_benchmarks.sh](file:///home/ubuntu/Laterbox-Android/tools/perf/run_a02s_benchmarks.sh); added [DockBenchmark.kt](file:///home/ubuntu/Laterbox-Android/benchmark/src/main/java/com/laterbox/benchmark/DockBenchmark.kt) and [NavigationBenchmark.kt](file:///home/ubuntu/Laterbox-Android/benchmark/src/main/java/com/laterbox/benchmark/NavigationBenchmark.kt).
- **New Automated Performance Verification Tests**:
  - [DockedBottomBarPerformanceTest.kt](file:///home/ubuntu/Laterbox-Android/app/src/test/java/com/laterbox/app/ui/components/DockedBottomBarPerformanceTest.kt)
  - [PlaybackAndStartupOptimizationTest.kt](file:///home/ubuntu/Laterbox-Android/app/src/test/java/com/laterbox/app/perf/PlaybackAndStartupOptimizationTest.kt)

---

## 4. Before-and-After Measurements

| Journey / Metric | Source | Baseline (`6eac5e6`) | Optimised | Delta / Improvement |
|---|---|---|---|---|
| Dock host recompositions per 30-frame 60Hz transition | VM Compose Benchmark (`DockedBottomBarPerformanceTest`) | ~30 recompositions / transition | **1 target-change + 0 animation-frame recompositions** | **~30× reduction** (0 per-frame recompositions across 90 frames) |
| Cold-start heavy Downloads queries (`assets`, `storage`, `inspections`) | VM Benchmark (`PlaybackAndStartupOptimizationTest`) | 3 heavy queries + inspection JSON parse | **0 queries** (`asset=0, storage=0, inspection=0`) | **100% eliminated on cold start** |
| Playback stream readiness when `getDetails()` is slow | VM Benchmark (`PlaybackAndStartupOptimizationTest`) | Blocked until `getDetails()` completes | **Emits immediately (`8.73–12.21 ms`) while `getDetails()` is still pending** | Unblocked ExoPlayer start |
| `Laterbox5xPerceivedSpeedBenchmarkTest` (total) | VM Proxy (`publicDebug`) | `12.89 ms` | `5.35 ms` | **2.41× faster** (`-58.5%`) |
| `LaterboxEndToEndPerformanceBenchmarkTest` (total) | VM Proxy (`publicDebug`) | `137.23 ms` | `121.95 ms` | **1.13× faster** (`-11.1%`) |
| `NetworkWaterfallBaselineTest` (Cold TTID / Cached TTID) | VM Proxy (`publicDebug`) | `1881 ms` / `1 ms` | `1400 ms` / `0 ms` | `-25.6%` cold VM proxy |
| `app-public-armeabi-v7a-benchmark.apk` (R8) | VM R8 build | `55,193,428 bytes` | `55,202,532 bytes` | `+9,104 bytes` (`+0.016%`, well under `+5%` limit) |
| `app-public-arm64-v8a-benchmark.apk` (R8) | VM R8 build | `61,847,156 bytes` | `61,856,256 bytes` | `+9,100 bytes` (`+0.015%`) |
| `app-public-universal-benchmark.apk` (R8) | VM R8 build | `105,348,792 bytes` | `105,357,892 bytes` | `+9,100 bytes` (`+0.009%`) |
| Cold startup TTID / TTFD | On-device A02s `StartupBenchmark` | **Pending (A02s)** | **Pending (A02s)** | Requires connected SM-A025F |
| Dock expansion P95 frame overrun | On-device A02s `DockBenchmark` | **Pending (A02s)** | **Pending (A02s)** | Requires connected SM-A025F |
| Home / Watch scroll P95 & jank % | On-device A02s `ScrollBenchmark` | **Pending (A02s)** | **Pending (A02s)** | Requires connected SM-A025F |

---

## 5. Verification Gates Executed

| Check | Result |
|---|---|
| `./gradlew lintPublicDebug --no-parallel --max-workers=1` | **PASSED** (0 errors) |
| `./gradlew lintInternalDebug --no-parallel --max-workers=1` | **PASSED** (0 errors) |
| `./gradlew testPublicDebugUnitTest --no-parallel --max-workers=1` | **PASSED** (1,433 / 1,433 passed) |
| `./gradlew testInternalDebugUnitTest --no-parallel --max-workers=1` | **PASSED** (1,433 / 1,433 passed) |
| `./gradlew assemblePublicDebug --no-parallel --max-workers=1` | **PASSED** |
| `./gradlew assembleInternalDebug --no-parallel --max-workers=1` | **PASSED** |
| `./gradlew :app:assemblePublicBenchmark --no-parallel --max-workers=1` | **PASSED** (`+0.016%` ARM32 R8 size) |
| `./gradlew :benchmark:compileBenchmarkKotlin :baselineprofile:compileNonMinifiedReleaseKotlin` | **PASSED** |
| On-device `./tools/perf/run_a02s_benchmarks.sh` (`SM-A025F`) | **NOT RUN (Blocked: no physical A02s attached to VM)** |

---

## 6. Outstanding Hardware-Dependent Work

1. Connect the physical Samsung Galaxy A02s (`SM-A025F`, Android 12 API 31, ARM32) over USB ADB and execute:
   - `./tools/perf/run_a02s_benchmarks.sh --baseline`
   - `./tools/perf/run_a02s_benchmarks.sh --generate-profile` (regenerates `app/src/main/baseline-prof.txt` covering the new dock-based journeys)
   - `./tools/perf/run_a02s_benchmarks.sh --with-profile`
   - `./tools/perf/run_a02s_benchmarks.sh --compare`
2. Inspect on-device Perfetto traces and `FrameTimingMetric` P95/P99 frame overruns for `DockBenchmark`, `NavigationBenchmark`, and `ScrollBenchmark` on the A02s to validate real-world 60 Hz frame budgets.
