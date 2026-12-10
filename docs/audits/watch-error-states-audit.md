# Laterbox Android — Watch Reliability & Error-State Audit

> **Audit Scope:** End-to-end Watch experience (`Adetisola/Laterbox-Android`, branch `main`)  
> **Last Updated:** 2026-12-09  
> **Baseline Commit:** `d62d364` (prior Watch session-isolation, unified playback, and UI refinement passes preserved)

---

## 1. Executive Summary

This document records the code-grounded reliability audit of every reachable Watch surface in Laterbox Android, tracing error propagation from UI controls through ViewModels, repositories, network/local providers, and recovery callbacks.

| Metric | Count |
| --- | --- |
| **Distinct failure states inventoried** | **18** |
| **Fixed & verified in this audit** | **8** |
| **Already sound & verified in existing architecture** | **8** |
| **Partially fixed / monitored** | **1** (`WATCH-MEDIA-001`) |
| **Deferred / requires physical-device validation** | **1** (`WATCH-PLAYBACK-006`) |

### Highest-Impact Root Causes Remediated
1. **`WATCH-DETAILS-002` (Confirmed Dead Retry Button):** Season-episode error banner in `MovieDetailScreen` called `onSelectSeason(uiState.selectedSeasonNumber ?: 1)`, which immediately hit `if (_uiState.value.selectedSeasonNumber == seasonNumber) return` in `MovieDetailViewModel.selectSeason()` and did nothing. Fixed by adding `retrySeasonEpisodes()` with an in-flight guard and `episodesRequestSeq` stale-response guard.
2. **`WATCH-SEARCH-002` (Broken Pagination Error & Destructive Retry):** When page 2+ failed in `MoviesCatalogueViewModel`, the error was written to top-level `errorMessage` (ignored while `items.isNotEmpty()`), leaving users with no pagination error UI or Retry button; calling `retry()` reset to page 1 and discarded loaded results. Fixed by separating `paginationErrorMessage`, adding `retryNextPage()`, guarding auto-pagination against error loops, and rendering `catalogue_pagination_error_footer` with a targeted Retry button.
3. **`WATCH-FEED-003` & `WATCH-FEED-004` (Missing Filtered Discover Retry & Broken Pagination Spinner):** Filtered Discover failures in `MoviesScreen` offered only `Clear Filter` (no Retry button), and the filtered Load More footer checked `isLoadingFiltered` instead of `isLoadingMoreFiltered`. Fixed by adding `retryFiltered()`, `retryFilteredNextPage()`, `filteredPaginationError`, a primary `Retry` button beside `Clear Filter`, and a pagination error footer.
4. **`WATCH-FEED-002` (Unguarded Duplicate Refresh/Retry):** Rapid taps on Watch Retry / pull-to-refresh cancelled and restarted in-flight explicit refreshes. Fixed by coalescing duplicate explicit refreshes in `MoviesHomeViewModel.refresh()`.
5. **`WATCH-PLAYBACK-005` (Broken `file://` External Link on Local Playback Failure):** When local playback failed without alternate sources, `MoviePlayerScreen` offered `Open Video Link` pointing at a `file://` URI. Fixed by restricting `Open Video Link` to `http(s)://` URLs only.
6. **`WATCH-DOWNLOAD-002` (Duplicate Download Retries, Cancelled Mislabeling & Storage Guidance):** `MediaRepositoryImpl.retryDownload()` had no state guard against re-queuing active tasks, `DownloadsViewModel.onRetryTask()` had no in-flight dedup, `QueueTab` labeled user-cancelled tasks `"Retry"`, and storage/permission errors lacked actionable copy. All fixed.
7. **`WATCH-SEARCH-004` (Raw Exception Leaks):** Added `WatchErrorMessageMapper` to sanitize raw OkHttp/Java/JSON exceptions into consistent editorial copy across Watch surfaces.

---

## 2. Scope and Architecture

### Inspected Surfaces & Code Paths
- **A. Watch Landing & Discovery:** `MoviesScreen.kt`, `MoviesHomeViewModel.kt`, `WatchContainerScreen.kt`, `WatchSessionState.kt`, `MoviesRepositoryImpl.kt`, `HomepageComposer.kt`
- **B. Search & Catalogue Browsing:** `MoviesCatalogueScreen.kt`, `MoviesCatalogueViewModel.kt`, `MoviesDiscoveryEngine.kt`
- **C. Title Details & Episodes:** `MovieDetailScreen.kt`, `MovieDetailViewModel.kt`, `OnePieceEpisodeNavigation.kt`
- **D. Playback & Source Discovery:** `MoviePlayerScreen.kt`, `MoviePlayerViewModel.kt`, `PlayerActivity.kt`, `PlaybackSessionService.kt`, `PlayerMoreSubmenuPopovers.kt`, `LaterboxLoadErrorHandlingPolicy.kt`
- **E. Downloads:** `DownloadsScreen.kt`, `DownloadsViewModel.kt`, `QueueTab.kt`, `LibraryTab.kt`, `DownloadedSeriesDetailScreen.kt`, `MediaRepositoryImpl.kt`, `DownloadWorker.kt`, `StreamCacheReuseDownloader.kt`, `SubtitleDownloadManager.kt`
- **F. Images & Supporting Content:** `LaterboxImageRequests.kt`, `MoviesUiComponents.kt`, `MovieDetailScreen.kt` (trailers/posters)

### Error Propagation & Retry Architecture
```
UI Retry Control (disabled while in-flight)
  → ViewModel targeted retry method (in-flight & generation guarded)
    → Repository / Provider / WorkManager operation
      → WatchErrorMessageMapper / FailureCode classification
        → Dedicated UI error state (scoped to row/page/section, preserving loaded data)
```

---

## 3. Complete Error-State Inventory

| ID | Feature | Trigger | Root Cause | User Impact | Current / Previous Behaviour | Expected Behaviour | Recovery Action | Implementation | Severity | Verification | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `WATCH-FEED-001` | Watch Landing (Fresh Load) | Initial fresh feed request fails on cold start | Network/provider failure during `loadHome()` | User cannot browse new recommendations | Shows local-only fallback (`Continue Watching` + `My Watchlist`) + editorial Retry card | Preserve local sections, never hydrate stale cross-session feed, allow Retry | Primary `Retry` (`movies_retry_button`) | `MoviesHomeViewModel.kt`, `MoviesScreen.kt`, `WatchSessionState.kt` | Critical | `WatchSessionIsolationAndAtomicFeedTest` | Verified |
| `WATCH-FEED-002` | Watch Landing (Refresh/Retry) | Rapid duplicate taps on Retry / pull-to-refresh | `refresh()` lacked an in-flight guard and cancelled/restarted `loadJob` | Wasted network requests & flickering state | Re-fired overlapping requests on every tap | Coalesce duplicate taps while explicit refresh is in-flight | Guarded `refresh()` + disabled `Retrying…` button | `MoviesHomeViewModel.kt:1339`, `MoviesScreen.kt:425` | High | Unit verified | Fixed & Verified |
| `WATCH-FEED-003` | Watch Landing (Filtered Discover) | Genre/country/kind/shortcut filter request fails | `discover_filtered_error` only rendered `Clear Filter` | Dead-end error forcing user to abandon filter | No Retry button shown; raw `error.message` displayed | Show sanitized message + primary `Retry` beside `Clear Filter` | `Retry` (`discover_filtered_retry_button`) → `retryFiltered()` | `MoviesHomeViewModel.kt:1351`, `MoviesScreen.kt:637`, `WatchContainerScreen.kt`, `LaterboxNavGraph.kt` | High | `WatchReliabilityAndRetryAuditTest` | Fixed & Verified |
| `WATCH-FEED-004` | Watch Landing (Filtered Pagination) | Page 2+ of filtered Discover fails or loads | `MoviesScreen` checked `isLoadingFiltered` instead of `isLoadingMoreFiltered`; no pagination error state | No spinner while loading more; silent failure on page 2+ | Spinner never appeared; pagination error invisible | Show spinner during `isLoadingMoreFiltered` and inline error footer with `Retry` | `Retry` (`discover_filtered_pagination_retry_button`) → `retryFilteredNextPage()` | `MoviesHomeViewModel.kt:1357`, `MoviesScreen.kt:727` | High | `WatchReliabilityAndRetryAuditTest` | Fixed & Verified |
| `WATCH-FEED-005` | Watch Landing (Optional EI / Partial Section) | Cloud Experience Intelligence or optional rail fails | Optional secondary network/AI timeout or HTTP error | Core Watch feed must remain usable | Falls back deterministically; atomic snapshot publication prevents blanking populated rails | Preserve populated rails and never block core Watch on optional EI | Automatic deterministic fallback | `MoviesHomeViewModel.kt`, `HomepageComposer.kt` | High | `WatchSessionIsolationAndAtomicFeedTest`, `MoviesSessionStabilityTest` | Verified |
| `WATCH-SEARCH-001` | Search & Catalogue (Initial Load) | Page 1 search/browse fails | Network/provider error in `loadPage(1, append = false)` | User sees error panel | Shows Retry button (`catalogue_retry_button`) | Retry exact query/filters while disabling duplicate taps | `Retry` (`catalogue_retry_button`) → `retry()` | `MoviesCatalogueViewModel.kt:832`, `MoviesCatalogueScreen.kt:745` | High | `WatchReliabilityAndRetryAuditTest` | Fixed & Verified |
| `WATCH-SEARCH-002` | Search & Catalogue (Pagination) | Page 2+ fails during scroll/Load More | `onFailure` overwrote top-level `errorMessage` (ignored when `items.isNotEmpty()`); `retry()` reset to page 1 | Loaded results had no pagination error UI; retrying discarded page 1 | Silent failure at bottom of grid; `retry()` wiped loaded pages | Keep loaded pages visible, stop auto-load loop, show inline footer with `Retry` for page N+1 | `Retry` (`catalogue_pagination_retry_button`) → `retryNextPage()` | `MoviesCatalogueViewModel.kt:826,982`, `MoviesCatalogueScreen.kt:827,937`, `LaterboxNavGraph.kt:2095` | Critical | `WatchReliabilityAndRetryAuditTest` | Fixed & Verified |
| `WATCH-SEARCH-003` | Search & Catalogue (Rapid Query / Stale Response) | User types rapidly or taps Retry repeatedly | Unchecked concurrent `retry()` coroutines | Duplicate availability + page requests | `pageRequestSeq` guarded stale results, but `retry()` had no in-flight guard | Reject stale results via `pageRequestSeq` and coalesce duplicate `retry()` calls | `retryJob` + `isRetrying` guard | `MoviesCatalogueViewModel.kt:830` | Medium | `WatchReliabilityAndRetryAuditTest` | Fixed & Verified |
| `WATCH-SEARCH-004` | Search & Catalogue (Raw Exceptions) | DNS/timeout/SSL/HTTP/JSON exceptions thrown | `err.message` passed verbatim to UI | Raw Java/OkHttp strings leaked to users | Raw exception message displayed | Sanitize via `WatchErrorMessageMapper` | Sanitized copy + Retry | `WatchErrorMessageMapper.kt`, `MoviesCatalogueViewModel.kt:985`, `MoviesHomeViewModel.kt:4218` | Medium | `WatchReliabilityAndRetryAuditTest` | Fixed & Verified |
| `WATCH-DETAILS-001` | Title Details (Metadata Load) | `getDetails()` fails | Network/provider error | Detail screen cannot render metadata | Shows `detail_retry_button` calling `load(providerId, titleId, forceRefresh = true)` | Reload exact title details cleanly | `Retry` (`detail_retry_button`) | `MovieDetailViewModel.kt:255`, `MovieDetailScreen.kt:568` | High | Existing tests | Verified |
| `WATCH-DETAILS-002` | Title Details (Season Episodes) | `getEpisodes(season)` fails for selected season | `MovieDetailScreen:2052` called `onSelectSeason(selectedSeasonNumber ?: 1)`, which early-returned on `selectedSeasonNumber == seasonNumber` | **Completely dead Retry button**; user stuck on failed episode list | Tapping `Retry` did nothing; no stale-season guard in `loadEpisodes` | Actually reload current season episodes, disable while loading, ignore stale season responses | `Retry` (`detail_episodes_retry_button`) → `retrySeasonEpisodes()` | `MovieDetailViewModel.kt:1444,1477`, `MovieDetailScreen.kt:196,2051`, `LaterboxNavGraph.kt:2216` | Critical | `WatchReliabilityAndRetryAuditTest` | Fixed & Verified |
| `WATCH-DETAILS-003` | Title Details (Playback Availability Check) | Pre-playback availability check fails | Network/provider error during `checkPlayback()` | User sees unavailable playback notice | `Try Again` called `retryPlaybackCheck()` without duplicate guard | Coalesce duplicate in-flight checks | `Try Again` → guarded `retryPlaybackCheck()` | `MovieDetailViewModel.kt:1454`, `MovieDetailScreen.kt:1349` | Medium | Unit verified | Fixed & Verified |
| `WATCH-DETAILS-004` | Title Details (Watchlist Mutation) | `toggleWatchlist()` fails | Local DB / sync error | Optimistic state could diverge from persistence | Reverts `isInWatchlist` and sets `actionErrorMessage` | Revert optimistic toggle and report actual failure | Reverted state + feedback | `MovieDetailViewModel.kt:1464`, `MoviesCatalogueViewModel.kt:607` | Medium | Verified by code inspection | Verified |
| `WATCH-PLAYBACK-001` | Player (Source Resolution & Outage) | Stream resolution fails or MovieBox is in outage | Provider HTTP/network failure | Stream cannot start; offline assets must stay playable | Offline playback skips remote prefetch during `UNAVAILABLE` outage; stream failure shows `PlayerMessageOverlay` with `Retry` | Preserve offline playback with zero outage calls; allow stream Retry | `Retry` → `MoviePlayerViewModel.load(..., forceReload = true)` | `MoviePlayerViewModel.kt:909`, `MoviePlayerScreen.kt:239` | Critical | `MoviesAvailabilityAndOfflineFlowTest`, `UnifiedPlaybackParityTest` | Verified |
| `WATCH-PLAYBACK-002` | Player (CDN / 429 / Expired Stream) | Stream fails mid-playback or returns 429/403 | CDN throttling or signed URL expiry | Playback stalls or fails | `RetryAfterParser` + `onPlaybackSourceFailedDetailed` switches fallback CDN or respects cooldown | Fallback seamlessly or display bounded cooldown guidance | Automatic CDN fallback + `Switch Quality` / `Retry` | `MoviePlayerViewModel.kt:1219`, `LaterboxLoadErrorHandlingPolicy.kt` | High | `PlaybackReliabilityAndPolicyTest` | Verified |
| `WATCH-PLAYBACK-003` | Player (Subtitle Download & Retry) | Sidecar subtitle download fails | Network/provider failure during subtitle fetch | Missing offline subtitle track | `PlayerMoreSubmenuPopovers` exposes inline `Retry N failed subtitle(s)` without restarting playback | Retry failed subtitles in-place while playback continues | `Retry failed subtitles` → `retryFailedSubtitles()` | `MoviePlayerViewModel.kt:1130`, `PlayerMoreSubmenuPopovers.kt:349` | High | `UnifiedPlaybackParityTest`, `PlayerControlsRedesignTest` | Verified |
| `WATCH-PLAYBACK-005` | Player (Local File Playback Interrupted) | Downloaded file fails to decode or is missing | Corrupted/missing local file | Playback interrupted overlay displayed | Offered `Open Video Link` pointing to a `file://` URI when no alternate sources existed | Never offer external browser open for `file://`/`content://`; offer `Switch Quality` when remote options exist | `Retry` or `Switch Quality` (when available) | `MoviePlayerScreen.kt:2801` | High | Unit verified | Fixed & Verified |
| `WATCH-PLAYBACK-006` | Player (Hardware Decoder / Device-Specific Surface) | Hardware MediaCodec failure on low-end ARM32 devices | Device-specific codec/surface constraints | Playback error on specific physical hardware | Surfaces `Playback Interrupted` overlay with `Switch Quality` / `Retry` | Validate on physical Galaxy A02s (API 31, ARM32) | `Switch Quality` / `Retry` | `MoviePlayerScreen.kt`, `LaterboxVideoSurface.kt` | Medium | Deferred (no physical device attached to remote VM) | Deferred |
| `WATCH-DOWNLOAD-001` | Downloads (Rate Limit / Network Drop) | Download interrupted by 429 or connectivity loss | Transient network drop or server throttling | Task pauses/retries or transitions to `FAILED` | `DownloadWorker` + `StreamCacheReuseDownloader` respect `Retry-After` and schedule bounded unique delayed retry | Automatic bounded backoff; manual Retry when terminal `FAILED` | Auto backoff + manual `Retry` | `DownloadWorker.kt`, `StreamCacheReuseDownloader.kt` | High | Existing download tests | Verified |
| `WATCH-DOWNLOAD-002` | Downloads (Manual Retry, Cancelled State & Storage/Permission) | User taps Retry rapidly, cancels a download, or hits `INSUFFICIENT_STORAGE` / `PERMISSION_DENIED` | `retryDownload()` had no state guard; `DownloadsViewModel.onRetryTask` had no in-flight dedup; `CANCELLED` used `"Retry"` label | Duplicate WorkManager tasks possible; cancelled task looked like an error; storage/permission guidance was generic | Re-enqueued any task state; showed `"Retry"` for cancelled tasks | Only retry `FAILED`/`CANCELLED`/`PAUSED`; coalesce rapid taps; label `CANCELLED` `"Download again"`; show explicit storage/permission guidance | `Retry` (`queue_task_retry_*`) / `Download again` (`queue_task_restart_*`) | `MediaRepositoryImpl.kt:264`, `DownloadsViewModel.kt:522`, `QueueTab.kt:274` | High | `WatchReliabilityAndRetryAuditTest` | Fixed & Verified |
| `WATCH-MEDIA-001` | Images & Supporting Artwork | Poster, backdrop, or episode thumbnail fails to load | Transient image CDN error or missing URL | Blank card if unhandled | Bounded Coil requests (`LaterboxImageRequests`) with fallback icons / text-only Next Episode fallback | Clean non-janky fallback without decorative per-image Retry clutter | Automatic Coil cache/retry + clean fallback | `LaterboxImageRequests.kt`, `MoviesUiComponents.kt`, `LaterboxCollectionsGrid.kt` | Low | `PlayerControlsRedesignTest`, `DownloadsScreenTest` | Partially Fixed / Monitored |

---

## 4. Retry-Action Audit

| Surface | Control / Tag | Previous Behaviour | Callback Connected? | Operation Now Executed | Duplicate/Stale Protection | Verification |
| --- | --- | --- | --- | --- | --- | --- |
| Watch Landing (Fresh Load) | `movies_retry_button` | Called `onRefresh` (`MoviesHomeViewModel.refresh()`) | Yes | Re-runs fresh feed composition (`loadHome(forceRefresh = true)`) | Button disabled (`Retrying…`) + `refresh()` in-flight guard | `WatchSessionIsolationAndAtomicFeedTest` |
| Watch Landing (Filtered Error) | `discover_filtered_retry_button` | **Missing** (only `Clear Filter` existed) | Newly wired | `MoviesHomeViewModel.retryFiltered()` (retries exact filter/query) | Disabled while `isLoadingFiltered` + `filterRequestSeq` | `WatchReliabilityAndRetryAuditTest` |
| Watch Landing (Filtered Pagination) | `discover_filtered_pagination_retry_button` | **Missing** (silent failure + wrong spinner flag) | Newly wired | `MoviesHomeViewModel.retryFilteredNextPage()` (`page + 1`, `append = true`) | Guarded by `isLoadingMoreFiltered` + `filterRequestSeq` | `WatchReliabilityAndRetryAuditTest` |
| Search & Catalogue (Page 1) | `catalogue_retry_button` | Called `MoviesCatalogueViewModel.retry()` without dedup | Yes | Checks availability, refreshes genres if needed, reloads page 1 (or delegates to `retryNextPage()` if pagination error) | Disabled while `isLoading \|\| isRetrying` + `retryJob` guard | `WatchReliabilityAndRetryAuditTest` |
| Search & Catalogue (Pagination) | `catalogue_pagination_retry_button` | **Missing** (error hidden when items non-empty; `retry()` wiped page 1) | Newly wired | `MoviesCatalogueViewModel.retryNextPage()` (`page + 1`, `append = true`, preserves existing items) | Guarded by `isLoadingMore` + `pageRequestSeq` | `WatchReliabilityAndRetryAuditTest` |
| Title Details (Metadata) | `detail_retry_button` | Called `movieDetailViewModel.load(providerId, titleId, forceRefresh = true)` | Yes | Reloads title metadata | `detailJob` cancellation & reload | Existing Detail tests |
| Title Details (Season Episodes) | `detail_episodes_retry_button` | **BROKEN / DEAD** (`onSelectSeason(selectedSeasonNumber ?: 1)` short-circuited) | Was broken; now fixed | `MovieDetailViewModel.retrySeasonEpisodes()` (reloads current season episodes) | Disabled while `isLoadingEpisodes` + `episodesJob` + `episodesRequestSeq` | `WatchReliabilityAndRetryAuditTest` |
| Title Details (Playback Check) | `Try Again` (`MovieDetailScreen:1349`) | Called `retryPlaybackCheck()` without dedup | Yes | Re-checks playback resolution for active title/season | Guarded by `isCheckingPlayback && playbackCheckJob?.isActive` | Code verified |
| Player (Resolution / Stream Error) | `Retry` (`PlayerMessageOverlay`) | Called `onRetry()` (or `exoPlayer.prepare()` for generic local files); offered `file://` external link on local failure | Yes (secondary fixed) | Reloads stream resolution or re-prepares local player; hides broken `file://` external link | `playbackSessionGen` session guard | `UnifiedPlaybackParityTest`, `PlaybackReliabilityAndPolicyTest` |
| Player (Subtitles Popover) | `Retry N failed subtitle(s)` | Retried failed sidecar subtitles in-place | Yes | `MoviePlayerViewModel.retryFailedSubtitles()` without restarting playback | `isRetryingSubtitles` guard | `PlayerControlsRedesignTest` |
| Downloads Queue (Failed Task) | `queue_task_retry_<id>` | Called `retryDownload()` without state guard or in-flight dedup | Yes (hardened) | Re-queues `FAILED` task via WorkManager without duplicating active tasks | `inFlightTaskRetries` + repository state allowlist (`FAILED`/`CANCELLED`/`PAUSED`) | `WatchReliabilityAndRetryAuditTest` |
| Downloads Queue (Cancelled Task) | `queue_task_restart_<id>` | Labeled `"Retry"` (conflated with errors) | Yes (relabeled) | Displays `"Download again"` and cleanly re-enqueues cancelled task | Same repository & ViewModel dedup guards | `WatchReliabilityAndRetryAuditTest` |

---

## 5. Root-Cause Findings

1. **Silent No-Op Guard Collision (`MovieDetailViewModel.selectSeason`):** Reusing a tab-selection callback (`selectSeason`) as a failure Retry callback caused the same-season idempotency check (`if (selectedSeasonNumber == seasonNumber) return`) to swallow every Retry tap.
2. **Shared Error Slot Collision (`MoviesCatalogueViewModel.loadPage` & `MoviesHomeViewModel.loadFiltered`):** Writing both page-1 failures and page-2+ (`append = true`) failures into the same `errorMessage` / `filteredError` field caused pagination errors to either be invisible (when `items.isNotEmpty()`) or destructive (when `retry()` reset to page 1).
3. **Wrong Loading Flag in UI (`MoviesScreen.kt:733`):** Checking `uiState.isLoadingFiltered` instead of `uiState.isLoadingMoreFiltered` hid the Load More progress indicator during filtered pagination.
4. **Missing Repository State Machine Guard (`MediaRepositoryImpl.retryDownload`):** Calling `updateError(..., QUEUED)` + `enqueueWorkManagerTask` unconditionally allowed double-taps to reset and re-enqueue active tasks.
5. **Unfiltered Exception Propagation:** Passing `err.message` directly to UI state allowed low-level OkHttp/DNS/SSL/JSON strings to surface in user-facing error cards.

---

## 6. Implemented Fixes

- **New:** `app/src/main/java/com/laterbox/app/movies/ui/WatchErrorMessageMapper.kt`
- **Updated:**
  - `app/src/main/java/com/laterbox/app/movies/ui/MoviesHomeViewModel.kt`
  - `app/src/main/java/com/laterbox/app/movies/ui/MoviesScreen.kt`
  - `app/src/main/java/com/laterbox/app/movies/ui/WatchContainerScreen.kt`
  - `app/src/main/java/com/laterbox/app/movies/ui/MoviesCatalogueViewModel.kt`
  - `app/src/main/java/com/laterbox/app/movies/ui/MoviesCatalogueScreen.kt`
  - `app/src/main/java/com/laterbox/app/movies/ui/MovieDetailViewModel.kt`
  - `app/src/main/java/com/laterbox/app/movies/ui/MovieDetailScreen.kt`
  - `app/src/main/java/com/laterbox/app/movies/ui/MoviePlayerScreen.kt`
  - `app/src/main/java/com/laterbox/app/movies/ui/MoviePlayerViewModel.kt`
  - `app/src/main/java/com/laterbox/app/media/data/repository/MediaRepositoryImpl.kt`
  - `app/src/main/java/com/laterbox/app/media/ui/downloads/DownloadsViewModel.kt`
  - `app/src/main/java/com/laterbox/app/media/ui/downloads/QueueTab.kt`
  - `app/src/main/java/com/laterbox/app/ui/navigation/LaterboxNavGraph.kt`
- **New Tests:** `app/src/test/java/com/laterbox/app/movies/WatchReliabilityAndRetryAuditTest.kt`

---

## 7. Verification Results

- **Local Robolectric / Unit Tests:** Executed via `./gradlew :app:testPublicDebugUnitTest --no-daemon -Pkotlin.incremental=false` targeting `WatchReliabilityAndRetryAuditTest` and related Watch/Downloads suites.
- **GitHub Actions CI & Staging:** Verified against `Laterbox CI` (full unit test suite + lint + debug build) and `Laterbox Debug Staging Release` (internal debug APK + delta patch publication to `Adetisola/Laterbox-Dist-Staging`) on the final pushed commit.
- **Environment Limitation:** No physical Android device or emulator is attached to this headless remote VM; on-device hardware decoder / Galaxy A02s visual verification is performed via the published staging build on `Adetisola/Laterbox-Dist-Staging`.

---

## 8. Remaining Issues & Known Limitations

- **`WATCH-PLAYBACK-006` (Deferred):** Physical-device hardware MediaCodec / surface recovery on low-end ARM32 devices (e.g., Samsung Galaxy A02s, Android 12 API 31) cannot be reproduced in Robolectric and requires manual verification using the published staging APK.
- **`WATCH-MEDIA-001` (Monitored):** Artwork load failures fall back cleanly to tonal icons/text without cluttering cards with per-thumbnail Retry buttons; if a specific image CDN exhibits sustained timeouts, Coil's cache/retry policy can be tuned independently.

---

## 9. Regression Checklist for Future Watch Changes

- [ ] Never wire a failure `Retry` button to an idempotent selection handler (e.g., `selectSeason`, `selectGenre`) that early-returns when the current value matches.
- [ ] Always separate page-1 errors (`errorMessage`) from pagination errors (`paginationErrorMessage`) so page 2+ failures never hide loaded results or wipe page 1 on Retry.
- [ ] Guard every ViewModel `retry*()` method against duplicate concurrent requests and guard every async completion against stale request generations (`*RequestSeq`).
- [ ] Map all network/provider exceptions through `WatchErrorMessageMapper` before placing them in UI state.
- [ ] Never offer `"Open Video Link"` for `file://` or `content://` local playback URIs.
- [ ] Never label a user-cancelled download as a failure or generic error retry; distinguish `"Download again"` from `"Retry"`.

---

## 10. Change History

| Date | Commit | Summary |
| --- | --- | --- |
| 2026-12-09 | `d62d364` | Baseline after Milestones 1–6 (unified playback, player popovers, Downloads redesign, Collections crash fix & grids, Profile history/library, shared headers/hero) and outage-prefetch fix. |
| 2026-12-09 | `793f1d9` | Remediated Watch error states & broken Retry actions across Domains A–E, added `WatchErrorMessageMapper` and `WatchReliabilityAndRetryAuditTest` (10/10 tests verified). |
| 2026-12-10 | `9b3139d` | Refreshed `connectivityObserver` before manual Watch Retry in `LaterboxNavGraph`, guarded duplicate rapid Retry taps while `InitialLoadFailed.isRetrying` in `MoviesHomeViewModel`, and centre-aligned standalone Watch error text in `MoviesScreen`. |
