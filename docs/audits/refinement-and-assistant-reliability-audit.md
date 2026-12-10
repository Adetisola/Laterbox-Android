# Laterbox Android — Playback, Home, Watch, Inbox & Assistant Refinement Audit

**Date:** 2026-12-10  
**Scope:** `Adetisola/Laterbox-Android` (`main`) & compatible `Adetisola/Laterbox-API` (`staging` only)  
**Target Environment:** Internal Debug Staging (`Adetisola/Laterbox-Dist-Staging`) + Staging API (`staging-api.laterbox.xyz`)

---

## 1. Executive Summary

This release delivers a focused stability, interaction, and Assistant-intelligence pass across Playback, Home, Watch, Inbox, and the Global Assistant surface. All changes preserve the existing Laterbox editorial design language, shared navigation/playback infrastructure, frosted-glass chrome, and Watch session isolation.

### Resolved Design Decisions
1. **Assistant Backend Isolation:** Compatible `Laterbox-API/ai` orchestrator and voice-policy updates were deployed exclusively to the `staging` branch (`staging-api.laterbox.xyz`). Production (`main` / `api.laterbox.xyz`) remained untouched.
2. **Floating Assistant HUD UX:** Expanding the global dock Assistant bookmark-lip keeps the user on their current tab and renders responses in a compact scrollable reply sheet directly above the composer, supporting inline follow-ups plus an explicit **Open Assistant** handoff to the full conversation screen.

---

## 2. Incremental Checkpoints & Root Causes Resolved

### Checkpoint 1 — Playback Reliability, Next Episode & Watch Retry (`9b3139d`)
- **Next Episode Single-Tap Responsiveness:** Eliminated duplicate concurrent next-episode transitions and redundant source fetches in `MoviePlayerViewModel` via `nextEpisodeTransitionJob`, `inFlightNextEpisodeKey`, immediate UI acknowledgement (`isTransitioningNextEpisode`, `transitioningEpisodeLabel`), single-fetch `preResolvedAvailable` handoff, and preserved series metadata across same-series/cross-season transitions.
- **Next Episode Thumbnail Resolution:** Implemented `NextEpisodeThumbnailSource` and `MoviePlayerViewModel.resolveNextEpisodeThumbnail(...)` enforcing strict 4-tier priority: distinct next-episode still > distinct local downloaded frame (`mediaRepository.getAssetById`) > series poster > none (`null`). Explicitly rejects stale current-episode stills and never substitutes series backdrops.
- **Ambient Mode Icon:** Added `ic_huge_sun.xml` and `LaterboxIcons.Sun`, replacing `LaterboxIcons.Sparkles` in `MoviePlayerScreen`.
- **Watch Retry & Standalone Error Alignment:** Wired `LaterboxNavGraph` to refresh `connectivityObserver` before manual Watch Retry, added a duplicate Retry tap guard in `MoviesHomeViewModel` while `InitialLoadFailed.isRetrying`, and centre-aligned standalone Watch error descriptions in `MoviesScreen`.
- **Verification:** 15/15 targeted JVM/Robolectric tests passed (`PlaybackRefinementCheckpoint1Test` 6/6, `WatchSessionIsolationAndAtomicFeedTest` 4/4, `WatchReliabilityAndRetryAuditTest` 5/5).

### Checkpoint 2 — Home & Watch Feed Refinement (`a82ecbd`)
- **Continue Watching Download Parity:** Observed `moviesRepository.observeOfflineAvailability()` in `HomeViewModel`, exposed `offlineMatches`, and wired live `OfflineMediaLookup` into Home's shared `LaterboxContinueWatchingSection` so downloaded movies and episodes display identical top-left Download badges across Home and Watch.
- **Watch Hero Card Metadata:** Refined `MoviesHeroCarousel` in `MoviesUiComponents.kt` into two tightly connected rows: single-line truncated Title (`movies_hero_title_*`) directly above compact Metadata (`movies_hero_meta_*`) beside the primary CTA.
- **Watch Section Subtitles:** Removed redundant Watch rail subtitles across discovery sections in `MoviesScreen.kt` while preserving `Your Watchlist` count subtitle (`"${uiState.watchlist.size} saved titles"`).
- **Verification:** 7/7 targeted tests passed (`HomeAndWatchRefinementCheckpoint2Test` 3/3, `SharedHeadersHomeIntroWatchlistAndHeroTest` 4/4).

### Checkpoint 3 — Home Header, Quick Save & Inbox Reorganisation (`16edf4a`)
- **Home Header & Quick Save:** Standardised the 40dp Laterbox logo + greeting on the left and Search + Notifications on the right; removed the header Assistant shortcut (now owned by the global dock lip); added expandable autofocus header Search; replaced the standalone Save Link strip with an inline rectangular `HomeQuickSaveLinkBar` reusing `LinkRepository.saveLink` / `findDuplicate` (validates, deduplicates, clears on success, retains URL on error). Added `ic_huge_link.xml` + `LaterboxIcons.Link`.
- **Inbox Header & Layout:** Standardised the 40dp logo; replaced header actions with Search + Archive (`LaterboxDestination.Archive.route`) + Notifications; removed the redundant Unread/All/Archive segmented control; moved Search + Date Filter into the expandable header panel; placed Quick Filters + View Mode toggle (`inbox_view_mode_toggle`) on one responsive row.
- **Verification:** 18/18 targeted tests passed (`HomeAndInboxRefinementCheckpoint3Test`, `HomeScreenTest`, `InboxUnifiedScopeAndOnboardingTest`, `RedesignSystemAuditTest`, `LaterboxChromeAndTransitionsTest`).

### Checkpoint 4 — Global Assistant Dock Lip, Expandable HUD & Dedicated Screen (`e162c63`)
- **Global Dock Bookmark-Lip:** Added the protruding central Assistant lip (`dock_assistant_lip`, theme-aware white in dark / black in light) in `LaterboxDockedBottomBar.kt` supporting tap, vertical drag up/down, and long-press gestures.
- **Expandable HUD Reply Sheet:** Hosted `FloatingAssistantHud` globally above the dock in `LaterboxNavGraph.kt` with a compact scrollable reply sheet (`floating_assistant_hud_reply_sheet`) above `FloatingChatComposer` and a clear **Open Assistant** handoff.
- **Dedicated Assistant Screen & History Search:** Added `ChatDao.searchConversations` (searching both persisted conversation titles and message bodies), debounced conversation search, and `newChatRotationSeed` incrementing only on `startNewChat()`. Rebuilt `ChatScreen.kt` with the shared frosted branded header, slide-in right-hand Conversation History panel (`chat_history_panel`) with search + Settings gear, centred `"Ask Laterbox anything"` + 5-prompt rotating pool (max 2 rows), and slightly rounded square-cut composer (`14.dp`/`12.dp`) with focus-pausing reduced-motion-safe rotating placeholder mentioning `@`.
- **Verification:** 14/14 targeted tests passed (`AssistantDockHudAndScreenCheckpoint4Test`, `InboxUiAndChatFlowTest`).

### Checkpoint 5 — Assistant Composer Context, Add Popover & `@` Mentions (`ab93760`)
- **Title-Detail Context Attachment:** Extended `AssistantContextPayload` with `posterUrl`, `providerId`, and `mediaKind`. Opening Assistant from a title detail page starts a fresh conversation with a compact poster+title attachment chip inside the composer header.
- **Add (`+`) Popover & `@` Mentions:** Added `AssistantComposerMentions.kt` with a compact `+` popover (`Add Link` searchable Inbox picker, `Add Movie or Series` searchable Watchlist/History picker), `>= 2`-char `@` mention extraction (ignoring email addresses) with deterministic ranking (exact > prefix > word-boundary > substring > recency), Up/Down/Enter/Escape keyboard navigation, and structured `[Attached Titles]` / `[Referenced Saved Links]` references on send.
- **Verification:** 7/7 targeted tests passed (`AssistantComposerMentionsCheckpoint5Test`, `AssistantDockHudAndScreenCheckpoint4Test`).

### Checkpoint 6 — Assistant Intelligence, Provider Catalogue Access & Sources (`Laterbox-API` `staging` `d143a42` + `Laterbox-Android` `main` `9bfd7dd`)
- **Staging Backend (`Laterbox-API` `staging` `d143a42`, Vercel `READY`):**
  - `ai/voice_policy.py`: Added explicit Open vs Play vs Download intent distinction, disambiguation, and truthful action reporting rules.
  - `ai/orchestrator.py`: Upgraded `_fetch_catalog_context_with_sources` to capture poster URLs and emit provenance-verified structured `sources` (consulted catalogue titles & web grounding links) in `response_complete` SSE events.
  - Verified: 24/24 pytest passed (`tests/test_ai_orchestrator.py`, `tests/test_ai_foundation.py`); production `main` untouched at `7bdf5c6`.
- **Android Client (`Laterbox-Android` `main` `9bfd7dd`):**
  - `LaterboxBackendAiClient.kt`: Added `AssistantResponseSource` and parsed `sources` from `response_complete` (with `groundingSources` fallback).
  - `ChatViewModel.kt`, `ChatScreen.kt`, `AssistantComposerMentions.kt`: Tracked `messageSourcesById` per assistant message and rendered compact provenance-verified **Sources** cards (`AssistantResponseSourcesSection`: 1:1 poster for titles opening detail, link icon for links opening URL, omitted when empty).
  - Verified: 2/2 targeted tests passed (`AssistantSourcesAndActionsCheckpoint6Test`).

### Checkpoint 7 — Full CI Regression Fixes & Final Staging Verification
- **Cold-Start Flow Fixes Found by Full CI:**
  - `MoviesRepository.observeOfflineAvailability()` previously defaulted to `emptyFlow()`, which could stall `HomeViewModel.uiState`'s `combine(...)` in test fakes or before first Room emission. Updated default to `flowOf(emptyList())` and added `.onStart { emit(emptyList()) }` in `HomeViewModel`.
  - `ChatViewModel.searchedConversationsFlow` previously applied a flat `.debounce(180L)` even to the initial empty query `""`, delaying initial `ChatUiState` emission by 180ms. Updated to `.debounce { query -> if (query.isBlank()) 0L else 180L }` so initial state emits immediately while typed search queries remain debounced.
- **Legacy UI Test Alignment:** Updated `MoviesUiAndNavigationTest`, `FloatingChatComposerInputTest`, and `SearchInputSpaceAndDebounceTest` to reflect the intentionally removed Watch rail subtitles, updated `@`-mention composer placeholder, and expandable Inbox header search.

---

## 3. Verification Boundaries

- **Automated Verification:** Full JVM/Robolectric unit test suite (`Laterbox CI` + `Laterbox Debug Staging Release`), lint, internal debug APK compilation, and staging API pytest suite.
- **Environment Limitation:** This remote Linux VM has no physical Android device or emulator attached. On-device touch feel, gesture smoothness, hardware video decoding, and live staging API interaction must be verified using the published Debug staging APK from `Adetisola/Laterbox-Dist-Staging`.
