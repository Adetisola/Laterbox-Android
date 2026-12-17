# Laterbox Android — Screen-by-Screen Specifications & Prioritised Backlog

- **Date**: 2026-12-17
- **Design Principle**: Make Laterbox simpler, calmer, more accessible, and faster to navigate without removing any existing capability or diluting Laterbox's Warm Ivory / Carbon Charcoal + Terracotta editorial identity.

---

## 1. Visual & Component Strategy

1. **WCAG AA Dark-Mode Accent Contrast Fix (`Color.kt`)**:
   - Update `DarkLaterboxColors.onAccentPrimary` from `Color(0xFFFFFFFF)` (~3.15:1 contrast on `#E07048`, fails WCAG AA) to `Color(0xFF141414)` (~6.3:1 contrast — matches `DESIGN_SYSTEM.md` specification).
   - Replace hardcoded `Color.White` on `colors.accentPrimary` in `HomeScreen` (`Save Link`) and `CollectionDetailScreen` (selected filter chips) with `colors.onAccentPrimary`.
2. **Complete `MaterialTheme` Bridge (`Theme.kt`)**:
   - Map `LaterboxColors` semantic error tokens (`statusDanger`, `statusDangerContainer`) and `InterFamily` Material3 `Typography` + `LaterboxShapeTokens` into `MaterialTheme(...)` so dialogs, text fields, and M3 components never leak default Roboto typography or stock purple/red error defaults.
3. **Stable 4-Tab Docked Bottom Bar (`LaterboxDockedBottomBar.kt`)**:
   - Render `Home`, `Inbox`, `Watch`, `Profile` at fixed, equal `weight(1f)` with zero horizontal width morphing or inline icon-only expansion.
   - Preserve `AssistantDockLip`, `profilePhotoUrl` avatar, active-downloads/new-episodes dot indicators, and `FestiveDockFrostHelper` intact.
4. **In-Screen `Watch` Segmented Control (`WatchContainerScreen.kt`)**:
   - Activate the already-modeled `WatchTabSegment` (`Discover | Downloads | Watchlist`) as a crisp, full-width `LaterboxSegmentedControl` pinned cleanly beneath `LaterboxBrandedTopBar`, with live active-download count on `Downloads` and `48.dp` accessible tap targets.
   - Route `Watch` segment switching smoothly across `MoviesScreen`, `DownloadsScreen`, and `MoviesWatchlistScreen` (and wire `onOpenViewingHistory` in `MoviesWatchlistScreen` so Viewing History is 1 tap away!).

---

## 2. Screen-by-Screen Improvement Specifications

### 2.1 `HomeScreen`
- **Current Assessment**: Strong resume-first hierarchy (`Quick Save`, `Recent Inbox`, `Continue Watching`, `Your Watchlist`, `Collections`). However, `Save Link` button is `36.dp` tall (<48dp) with hardcoded `Color.White` on `#E07048`, and `greetingSubtitle` is computed but unused.
- **Proposed Design & Interactions**:
  - Increase `Save Link` CTA to `heightIn(min = 44.dp)` inside a `48.dp` touch target using `colors.onAccentPrimary` text color for WCAG AA contrast in both Light and Dark themes.
  - Display the contextual `greetingSubtitle` (or keep header crisp and scannable) so users immediately see unread/reminder status.
- **Expected Result**: Immediate contrast compliance, comfortable one-handed Quick Save tapping, and clearer glanceable status.

### 2.2 `WatchContainerScreen` + `MoviesScreen` + `DownloadsScreen` + `MoviesWatchlistScreen`
- **Current Assessment**: `WatchContainerScreen` only mounts `DISCOVER` while `Downloads` and `Watchlist` are accessed via unlabeled inline-expanding bottom-bar icons. `MoviesWatchlistScreen` has sub-48dp (`~28dp`) filter chips without `Role.Tab`, dead focus state, no `scrollToTopSignal`, and `onOpenViewingHistory = null`.
- **Research Reference**: Disney+ (`For You | Movies | Series`), Netflix (`Shows | Movies`), Prime Video (`Downloads` header summary + compact rows), Android Navigation Patterns (fixed bottom bar + in-screen tabs).
- **Proposed Design & Interactions**:
  - Render `LaterboxSegmentedControl` (`Discover | Downloads | Watchlist`) inside `WatchContainerScreen` beneath `LaterboxBrandedTopBar` (dynamically updating `topBarHeightDp` so content never overlaps).
  - Route legacy `downloads` and `movies/watchlist` triggers cleanly into `Watch` with the respective segment selected (while preserving direct route compatibility for tests and deep links).
  - Upgrade `MoviesWatchlistScreen` filter chips to `>= 48.dp` touch targets with `Role.Tab`, wire `scrollToTopSignal` and `onOpenViewingHistory`, and remove unused focus state.
  - Switch `MoviesScreen` and `DownloadsScreen` from `collectAsState()` to `collectAsStateWithLifecycle()`.
- **Expected Result**: Predictable, non-jumping bottom navigation; labeled, discoverable 1-tap switching between Discover, Downloads, and Watchlist; Viewing History reachable directly from Watchlist.

### 2.3 `MovieDetailScreen` (Title Detail)
- **Current Assessment**: On TV Series (`Ted` screenshot), `Cast` and `More Like This` are stacked **above** `Seasons & Episodes`, forcing viewers to scroll past two unrelated carousels to browse episodes. Primary `Continue`/`Watch` CTA fails dark-mode contrast (`White` on `#E07048`). Root inner `Box` applies `.navigationBarsPadding()` instead of edge-to-edge `contentPadding`.
- **Research Reference**: Netflix, Disney+, Apple TV, and Paramount+ all place **Episodes first** immediately beneath the synopsis/actions on TV Series detail pages.
- **Proposed Design & Interactions**:
  - For **TV Series**, reorder sections so **Seasons & Episodes** appear immediately after the synopsis/audio-dub strip, followed by **Cast**, then **More Like This**. (For Movies, keep Cast → More Like This directly after synopsis.)
  - Apply `colors.onAccentPrimary` (`#141414` in dark mode, `#FFFFFF` in light mode) to primary playback CTAs.
  - Ensure bottom scroll `contentPadding` accounts for `navigationBarsPadding` + `LocalLaterboxBottomChromePadding` cleanly so the last episode card is never clipped.
- **Expected Result**: TV viewers reach season/episode selection with ~60% less scrolling; WCAG AA contrast on primary Play/Continue CTA.

### 2.4 `ProfileScreen`
- **Current Assessment**: Library cards (`Liked titles`, `Watchlist`) are ~200dp tall each with large empty horizontal space on the right, pushing `Collections` off the bottom of the screen. Privacy Policy & Terms links have ~24dp touch height. `scrollToTopSignal` is emitted by NavGraph but never collected.
- **Research Reference**: YouTube `You` tab and Netflix `My Netflix` use compact horizontal library rows/cards (~80–96dp) so History, Library, and Collections fit harmoniously above the fold.
- **Proposed Design & Interactions**:
  - Compact `Library` cards (`Liked titles`, `Watchlist`) to sleek horizontal rows (`88.dp` poster thumbnail height instead of oversized portrait cards) so `History`, `Library`, and `Collections` are all visible with minimal scrolling.
  - Ensure Privacy Policy & Terms links have `heightIn(min = 48.dp)` touch targets.
  - Collect `scrollToTopSignal` on `ProfileScreen`'s `LazyColumn`.
- **Expected Result**: Collections become immediately visible on `Profile` without scrolling past 400dp of mostly empty Library card space; full touch-target compliance.

### 2.5 `InboxScreen`
- **Current Assessment**: Floating header stack (`topChromeHeightDp`) consumes substantial height; `Archive read`, `ClipboardSuggestionBanner` dismiss, `InboxResurfacerStrip` dismiss, and `InboxCollectionSuggestionBanner` dismiss buttons are `28–32.dp` (<48dp); Jump-to-Top FAB is `44.dp`; `headerHeightPx` nested scroll is dead code.
- **Proposed Design & Interactions**:
  - Upgrade all dismiss/archive/FAB interactive targets to `>= 48.dp` (`sizeIn(minWidth = 48.dp, minHeight = 48.dp)` or `48.dp` touch wrapper around compact visual icon).
  - Tighten floating header vertical padding slightly so more saved links appear above the fold.
- **Expected Result**: Safer one-handed dismissal and triage without accidental taps; more visible saved links on 360dp phones.

### 2.6 `SettingsScreen` & Sub-Screens
- **Current Assessment**: `Starter Guide` row is broken due to `LaterboxNavGraph.kt:3282` brace bug. `Your Week in Laterbox` and `Reminders & AI` share the identical `Sparkles` icon. `CaptureShortcutsSettingsScreen` does not re-check system Accessibility status on `LifecycleResumeEffect`. `MoviesSettingsScreen` Viewing History row lacks `48.dp` min height. `AppStorageSettingsScreen` hardcodes `CacheCategoryColor`.
- **Proposed Design & Interactions**:
  - Fix `LaterboxNavGraph.kt:3282` brace bug so `OnboardingSheet` (both first-run and Starter Guide revisit) and festive celebration dialogs render properly!
  - Give `Your Week in Laterbox` a distinct icon (e.g., `LaterboxIcons.Activity` / `LaterboxIcons.Clock` / `LaterboxIcons.Calendar`) so it is visually distinct from `Reminders & AI`.
  - Add `LifecycleResumeEffect` in `CaptureShortcutsSettingsScreen` to refresh `isAccessibilityEnabledInSystem` when returning from Android Settings.
  - Ensure `MoviesSettingsScreen` Viewing History row has `heightIn(min = 48.dp)`.
  - Use `colors.statusWarning` instead of hardcoded `Color(0xFFD9982B)` in `AppStorageSettingsScreen`.

### 2.7 Secondary Screens & Sheets (`NotificationHistory`, `WeeklyRecap`, `LikedTitles`, `DownloadedSeriesDetail`, `CollectionDetail`, `MoviePlayer`, `SavedItemDetailSheet`, `ArticleReaderSheet`)
- **`NotificationHistoryScreen`**: Add `navigationBarsPadding()` to `LazyColumn` bottom `contentPadding`; fix `24.dp` icon button to `48.dp` touch target; use `LaterboxShapeTokens.Card` (16dp); add a clean `Weekly Recap` quick-access banner/button.
- **`WeeklyRecapScreen`**: Add `navigationBarsPadding()` to scroll container; replace raw M3 `FilterChip` with Laterbox-styled chips (`Inter` typography, `48.dp` touch height); add descriptive TalkBack `contentDescription` to the 7-day activity `Canvas` chart; standardize card radius to `LaterboxShapeTokens.Card` (16dp).
- **`LikedTitlesScreen`**: Move `.navigationBarsPadding()` from root `Box` into `LazyVerticalGrid` bottom `contentPadding` for true edge-to-edge scrolling; change `GridCells.Fixed(3)` to `GridCells.Adaptive(minSize = 112.dp)` so 360dp screens show comfortable 2-column posters at `1.5x` font scale while wider phones show 3 columns.
- **`DownloadedSeriesDetailScreen`**: Remove redundant `.navigationBarsPadding()` + `Spacer(64.dp)` double/triple bottom padding, using one consistent `contentPadding(bottom = bottomChromePadding + navigationBars + 24.dp)`.
- **`CollectionDetailScreen`**: Replace hardcoded `Color.White` with `colors.onAccentPrimary`; upgrade filter chips to `>= 48.dp` touch height with `Role.Tab`; add `role = Role.Button` to media cards.
- **`MoviePlayerScreen`**: Upgrade the 3 `40.dp` clickable controls (`L2218`, `L2287`, `L2349`) to `48.dp`.
- **`SavedItemDetailSheet` & `ArticleReaderSheet`**: Upgrade `24.dp` (`L767`, `L845`) and `~36.dp` (`Web ↗`) touch targets to `48.dp`; raise `ArticleReaderSheet` `fontScale` ceiling from `1.3f` to `1.5f` to honor system Accessibility scaling.
- **`LaterboxNavGraph` (Tablet)**: Add `Home` and `Profile` parity to `LaterboxPersistentSidePanel`.

---

## 3. Prioritised Implementation Backlog (P0 – P3)

### P0 — Essential Fixes (Implement Now)
| ID | Item | Problem & Evidence | Effort | Risk |
|---|---|---|---|---|
| **P0-1** | Fix `LaterboxNavGraph.kt:3282` brace-nesting bug | `OnboardingSheet` (first launch & Starter Guide) and festive celebration dialogs are trapped inside `if (selectedLinkForDetails != null \|\| activeViewerAsset != null)` and cannot render. | Low | Low |
| **P0-2** | Fix Dark Mode `onAccentPrimary` WCAG AA contrast (`Color.kt`, `HomeScreen`, `CollectionDetailScreen`) | White `#FFFFFF` on `#E07048` is `3.15:1` (fails WCAG AA 4.5:1); `#141414` gives `6.3:1` and matches `DESIGN_SYSTEM.md`. | Low | Low |
| **P0-3** | Stabilize `LaterboxDockedBottomBar` + activate `WatchContainerScreen` segmented tabs (`Discover \| Downloads \| Watchlist`) | Eliminates morphing bottom-bar width shifts & unlabeled icon-only sub-actions; fulfills locked IA decision. | Medium | Medium |
| **P0-4** | Fix all confirmed `<48.dp` touch targets & missing bottom nav insets | `HomeScreen` (36dp), `InboxScreen` (28–32dp), `ProfileScreen` (24dp), `NotificationHistoryScreen` (24dp + missing inset), `WeeklyRecapScreen` (missing inset + missing chart a11y), `MoviesWatchlistScreen` (28dp), `CollectionDetailScreen` (32dp), `MoviesSettingsScreen`, `MoviePlayerScreen` (40dp), `SavedItemDetailSheet` (24dp), `ArticleReaderSheet` (36dp). | Medium | Low |
| **P0-5** | Complete `MaterialTheme` typography/error bridge (`Theme.kt`) | Prevents Roboto font & stock M3 error color leaks in dialogs/chips/fields. | Low | Low |

### P1 — High-Value Refinements (Implement Now)
| ID | Item | Problem & Evidence | Effort | Risk |
|---|---|---|---|---|
| **P1-1** | Reorder `MovieDetailScreen` TV Series: **Seasons & Episodes FIRST** (above Cast & More Like This) | Confirmed in `Ted` screenshot & all 5 streaming competitors (Netflix, Disney+, Apple TV, Prime Video, Paramount+). | Low | Low |
| **P1-2** | Compact `ProfileScreen` Library cards + wire `scrollToTopSignal` | Confirmed in `Profile` screenshots: ~200dp empty-space Library cards push Collections off-screen. | Low | Low |
| **P1-3** | Wire `MoviesWatchlistScreen` `onOpenViewingHistory` + `scrollToTopSignal` + clean dead focus state | Viewing History was disconnected (`null`) from Watchlist. | Low | Low |
| **P1-4** | Fix `SettingsScreen` duplicate Sparkles icon & `CaptureShortcutsSettingsScreen` `LifecycleResumeEffect` | Improves scan clarity and fixes stale Accessibility toggle status on return from Android Settings. | Low | Low |
| **P1-5** | Fix `LikedTitlesScreen` edge-to-edge padding & adaptive grid + `DownloadedSeriesDetailScreen` triple padding | Prevents 360dp card cramping at 1.5x font scale and removes excess blank scroll tail. | Low | Low |
| **P1-6** | Fix `LaterboxPersistentSidePanel` tablet parity (`Home` & `Profile`) | Tablet rail was missing `Home` and `Profile`. | Low | Low |
| **P1-7** | Switch `MoviesScreen` & `DownloadsScreen` to `collectAsStateWithLifecycle()` | Prevents unnecessary background collection when app is backgrounded. | Low | Low |

### P2 — Secondary Refinements (Implement Now Where Clean & Safe)
| ID | Item | Problem & Evidence | Effort | Risk |
|---|---|---|---|---|
| **P2-1** | Polish `WeeklyRecapScreen` (Laterbox chips, 16dp card radius, chart a11y) & `NotificationHistoryScreen` (16dp card radius + Weekly Recap quick entry) | Eliminates M3 Roboto `FilterChip` mismatch and connects Notifications → Weekly Recap. | Low | Low |
| **P2-2** | Polish `HomeScreen` greeting subtitle & `ArticleReaderSheet` `1.5f` font scaling | Surfaces already-computed contextual status and honors full Accessibility text scale. | Low | Low |
| **P2-3** | Replace hardcoded `CacheCategoryColor` in `AppStorageSettingsScreen` with `colors.statusWarning` | Token consistency across light and dark themes. | Low | Low |
| **P2-4** | Remove `Haze` blur on low-end/API 31? **Decision**: Keep existing `LaterboxChromeBlur` hardware-gated `Fixed(0.5f)` intact unless profiling shows regression, to avoid breaking existing frosted-chrome tests. | Preserves existing chrome contract safely. | — | — |

### P3 — Future Opportunities (Documented, Not Implemented Now)
| ID | Item | Rationale |
|---|---|---|
| **P3-1** | Decompose `LaterboxNavGraph.kt` (3,704L), `MovieDetailScreen.kt` (3,447L), and `MoviePlayerScreen.kt` (3,227L) into feature sub-graphs & sub-files | High architectural value for maintainability, but too large/risky for a UI/UX refinement pass without dedicated refactor tests. |
| **P3-2** | Add Roborazzi/Paparazzi CI golden-image regression suite | Valuable long-term; requires Gradle plugin additions & CI cache updates. |
| **P3-3** | Tabbed `MovieDetailScreen` (`Episodes \| Cast \| More Like This`) with sticky tab bar | Worth A/B evaluating after Episodes-first vertical reordering ships. |
| **P3-4** | Physical-device Perfetto / `dumpsys gfxinfo` profiling on Samsung Galaxy A02s (API 31) | Requires physical hardware or KVM-enabled emulator. |
