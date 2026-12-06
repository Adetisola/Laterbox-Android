# Laterbox Android — Current-State Product & UX Audit

- **Repository**: `Adetisola/Laterbox-Android` (`main`)
- **Verified Baseline**: `03359d0` (clean working tree, synced with `origin/main`)
- **Design Authorities**: `laterbox-design-intelligence`, `growth-design-intelligence`, 15 supplied visual references, and `/grill-me` architectural decisions.
- **Constrained Target Device**: Samsung Galaxy A02s (Android 12 / API 31, `armeabi-v7a` 32-bit, constrained RAM/CPU).

---

## 1. Complete Screen, Sheet, Dialog & Entry-Point Inventory

### 1.1 Main App Shell & Primary Destinations (`LaterboxNavGraph.kt`)
| Surface | File | Route / Entry | Current Role & Notes |
|---|---|---|---|
| **Inbox** | `ui/inbox/InboxScreen.kt` (1,226 LOC) | `inbox` (`startDestination`) | Primary link list, search, quick filters (`ALL`, `UNREAD`, `MEDIA_READY`, `SCHEDULED`), date range, content type, resurfacing strip, collection suggestions, view mode toggle (`HERO`/`COMPACT`), multi-select, stacked `InboxActionDock` + `FloatingChatComposer`. |
| **Collections** | `ui/collections/CollectionsScreen.kt` (364 LOC) | `collections` | Adaptive 2-column grid of collections + search bar + `InboxActionDock` (`+ New Collection` + `Ask`). No List/Grid toggle, no item previews on cards. |
| **Collection Detail** | `ui/collections/CollectionDetailScreen.kt` (287 LOC) | `collection/{collectionId}/{collectionName}` | Filtered saved links + movies/TV items inside a collection. |
| **Movies & TV** | `movies/ui/MoviesScreen.kt` (2,070 LOC) | `movies` | Entertainment discovery hub: hero carousel, `Continue Watching`, `New Episodes For You`, `Because You Watched`, `Recommended Discoveries`, `Popular in Your Interests`, `Surprise Me`, genre/region chips, `Watchlist` shortcut in dock. |
| **Movies Catalogue** | `movies/ui/MoviesCatalogueScreen.kt` | `movies/catalogue?...` | Filterable/searchable catalogue by kind, genre, sort (`popular`, `newest`, `top_rated`), country, `focusSearch`. |
| **Movies Watchlist** | `movies/ui/MoviesWatchlistScreen.kt` | `movies/watchlist` | Saved watchlist titles. |
| **Viewing History** | `movies/ui/MoviesViewingHistoryScreen.kt` | `movies/viewing_history` | Watch progress/history list (also surfaced via drawer submenu). |
| **Movie Detail** | `movies/ui/MovieDetailScreen.kt` (3,448 LOC) | `movies/detail/{providerId}/{titleId}` | Hero/poster, metadata, Watch CTA, download controls, seasons/episodes (incl. `OnePieceEpisodeNavigation`), cast, related titles, watchlist/collection picker, reminder picker, share sheet. |
| **Movie Player** | `movies/ui/MoviePlayerScreen.kt` (3,367 LOC) + `movies/playback/PlayerActivity.kt` | `movies/player/{providerId}/{titleId}?season=&episode=` | Fullscreen ExoPlayer/Media3 playback, PiP, touch lock, subtitles (`SubtitleStylerDialog.kt`), episode switcher, mini-player bridge (`MiniPlayerBar`). |
| **Downloads** | `media/ui/downloads/DownloadsScreen.kt` (917 LOC) | `downloads` | Downloaded web media + downloaded movie/series episodes, active download progress, offline playback launch (`MediaPlayerScreen`). |
| **Downloaded Series Detail** | `media/ui/downloads/DownloadedSeriesDetailScreen.kt` | `downloads/series/{seriesKey}` | Episodes grouped by downloaded series. |
| **Local Media Player** | `media/ui/viewer/MediaPlayerScreen.kt` | Embedded / viewer route | Local downloaded video/audio playback. |
| **Archive** | `ui/archive/ArchiveScreen.kt` (312 LOC) | `archive` | Archived links list with restore/delete. Currently a top-level tab in both bottom bar and drawer. |
| **Assistant (Chat)** | `ui/chat/ChatScreen.kt` (993 LOC) | `chat?conversationId=&initialPrompt=` | AI Assistant chat with conversation history in drawer, tool actions, confirmation cards, speech dictation, TTS read-aloud. |
| **Notification History** | `ui/notifications/NotificationHistoryScreen.kt` | `notification_history` | Past delivered notifications and recap triggers. |
| **Weekly Recap** | `recap/WeeklyRecapScreen.kt` | `weekly_recap` | Weekly reading/saving/watching recap. |

### 1.2 Settings & Utility Sub-Screens (`ui/settings/`)
| Surface | File | Route |
|---|---|---|
| **Settings Home** | `SettingsScreen.kt` (603 LOC) | `settings` |
| **Appearance & Profile** | `AppearanceProfileSettingsScreen.kt` | `settings/appearance_profile` |
| **Reminders & AI** | `RemindersAiSettingsScreen.kt` (854 LOC) | `settings/reminders_ai` |
| **Capture & Shortcuts** | `CaptureShortcutsSettingsScreen.kt` | `settings/capture_shortcuts` |
| **Reading Behavior** | `ReadingBehaviorSettingsScreen.kt` | `settings/reading_behavior` |
| **Media & Downloads** | `MediaDownloadsSettingsScreen.kt` | `settings/media_downloads` |
| **Movies & TV Settings** | `MoviesSettingsScreen.kt` | `settings/movies_tv` |
| **Data & Storage** | `DataStorageSettingsScreen.kt` | `settings/data_storage` |
| **App Storage** | `AppStorageSettingsScreen.kt` | Triggered from Data & Storage |
| **About & Privacy** | `AboutPrivacySettingsScreen.kt` | Triggered from Settings |
| **Developer Tools** (`internal` flavor) | `debugtools/` + Settings route | `settings/developer_tools` |

### 1.3 Sheets, Dialogs & External Entry Points
- **Sheets**: `OnboardingSheet.kt`, `SaveLinkBottomSheet.kt`, `SavedItemDetailSheet.kt`, `ArticleReaderSheet.kt`, `YouTubeTranscriptSheet.kt`, `LaterboxTitleShareBottomSheet.kt`, `AccessibilityOnboardingSheet.kt`, `MovieCollectionPickerBottomSheet` (`MoviesScreen.kt`).
- **Dialogs**: `CustomReminderPickerDialog.kt`, `LaterboxDialog.kt` (`LaterboxConfirmDialog`), `SubtitleStylerDialog.kt`, `AppUpdateDialog.kt`.
- **External / System Entry Points (`AndroidManifest.xml`, `LaterboxDeepLinks.kt`, `NotificationOpenActivity.kt`)**:
  - `MainActivity`: `ACTION_MAIN`, `EXTRA_OPEN_LINK_ID`, `EXTRA_OPEN_DESTINATION`, `EXTRA_CHAT_INITIAL_PROMPT`, App Links (`https://laterbox.xyz/movie/{id}`, `/series/{id}`, legacy `/movie/{provider}/{id}`, `/series/{provider}/{id}`, `laterbox-website.vercel.app`).
  - `ShareReceiverActivity`: `ACTION_SEND` (`text/plain`).
  - `ProcessTextActivity`: `ACTION_PROCESS_TEXT` (`text/plain`).
  - `QuickSaveActivity` + `QuickSaveTileService`: Quick Settings tile & Accessibility selection overlay (`LaterboxSelectionAccessibilityService`).
  - `NotificationOpenActivity` + `ReminderReceiver` + `BootReceiver`: Alarm-based reminder actions, boot/timezone/package-replaced rescheduling.
  - `PlaybackSessionService`: Media3 background/PiP media session.

---

## 2. Confirmed UX & Architectural Problems (With Code Evidence)

| # | Severity | Confirmed Problem | Evidence in Codebase |
|---|---|---|---|
| **1** | **High** | **No unified personal Home**: Returning users land on raw `Inbox` (`startDestination`) and must switch across `Inbox`, `Movies`, `Downloads`, and `NotificationHistory` to resume watching, reading, or checking reminders. | `LaterboxNavGraph.kt` (`startDestination = LaterboxDestination.Inbox.route`), `MoviesScreen.kt`, `NotificationHistoryScreen.kt`. |
| **2** | **High** | **Redundant 5-tab Bottom Bar + Phone Drawer**: `LaterboxBottomBar.kt` puts 5 destinations (`Inbox`, `Collections`, `Movies`, `Downloads`, `Archive`) in a floating pill with `8.dp` shadow, while `LaterboxDrawer.kt` repeats the exact same 5 destinations plus `New chat`, `Notifications`, and `Settings`. | `LaterboxBottomBar.kt:44-53, 87-96`; `LaterboxDrawer.kt:58-67`. |
| **3** | **High** | **Stacked bottom chrome on Inbox/Tabs**: `InboxScreen` overlays `InboxActionDock` or expanded `FloatingChatComposer` (plus `RemoteFloatingNoticeDeck` and `MiniPlayerBar`) above `LaterboxBottomBar`, consuming substantial height on 360dp devices and requiring manual pixel-height plumbing (`inboxOverlayHeightPx`, `bottomBarHeightPx`, `bottomChromeHeightPx`). | `LaterboxNavGraph.kt:2243-2508`, `FloatingChatComposer.kt` (35KB), `InboxActionDock.kt`. |
| **4** | **High** | **Drawer hides Watch discovery shortcuts on phones**: Search, Watch History, Watchlist, Popular Movies, Popular Series, Recently Added, and Top Rated live inside `MoviesAccordionNavSection` in `LaterboxDrawer.kt`, rather than inside the Watch destination itself. | `LaterboxDrawer.kt:551-719`. |
| **5** | **Medium** | **Modal 2-step onboarding slide deck on first launch**: `OnboardingSheet.kt` overlays a 2-step bottom sheet over Inbox (`step 1..2`), mixing product pitch, starter seed toggle, clipboard import, Quick Save tile pinning, and notification permission before the user has explored the app. | `OnboardingSheet.kt:71-160`. |
| **6** | **Medium** | **Assistant lacks lightweight contextual grounding from item/detail screens**: `LaterboxDestination.Chat` only passes `conversationId` and `initialPrompt` text—not a structured, transparent, removable context attachment for an active saved link, article, collection, or movie. | `LaterboxDestination.kt:33-40`, `ChatScreen.kt`. |
| **7** | **Medium** | **Collections lacks Grid/List toggle & visual previews**: `CollectionsScreen.kt` only supports `LazyVerticalGrid` with basic icon/count cards; `CollectionDetailScreen` and pickers don't share a unified visual preview or contextual Assistant entry. | `CollectionsScreen.kt:154-165`. |
| **8** | **Medium** | **Reminder creation lacks live preview & unified contextual entry**: `CustomReminderPickerDialog.kt` is a plain date/time alert dialog without a live notification preview or quick note/repeat context. | `CustomReminderPickerDialog.kt:64-140`. |
| **9** | **Medium** | **In-app Mini-Player vs. Floating Bottom Bar visual clash**: A `60.dp` rounded mini-player card sits stacked over a floating `20dp` pill nav bar with `8.dp` shadow + margin gaps, creating nested rounded rectangles and extra bottom waste. | `LaterboxNavGraph.kt:2432-2499`, `LaterboxBottomBar.kt:75-100`. |

---

## 3. Codebase Audits Required Before Implementation

### 3.1 Personalization & Intelligence Audit (Verified Real Signals)
Laterbox's intelligence architecture is **already genuinely implemented** on-device + hybrid cloud cache—no simulated data is needed:
- **User Understanding (`intelligence/UserUnderstandingRepository.kt`)**: Manages Room tables `UserTasteFacetEntity` (scopes `MOVIES`, `LIBRARY`, `ALL`; types `ENDURING_INTEREST`, `ACTIVE_GOAL`, `SHORT_TERM_INTENT`, `EXPLICIT_LIKE`, `EXPLICIT_DISLIKE`; `isSuppressedByUser`), `IntelligenceSignalEntity`, `TitleFeedbackEntity` (`LIKE`/`DISLIKE`), `SuggestionDismissalEntity`, and `CloudUserProfileCacheEntity`.
- **Inbox Intelligence (`InboxResurfacer.kt`, `CollectionSuggester.kt`, `SearchTieBreaker.kt`)**:
  - `InboxResurfacer`: Deterministic on-device resurfacer requiring `inboxLinks.size >= 4`, link age `>= 2 days`, `!isArchived && !isRead`, respecting `EXPLICIT_DISLIKE` and persistent `dismissedLinkHashes`.
  - `CollectionSuggester`: Matches uncategorized links to existing collections via domain overlap, token overlap, and `TopicExtractor` tags (score `>= 2.0`, never auto-moves).
- **Movies & TV Intelligence (`MoviesHomeViewModel.kt`, `HybridRecommendationCoordinator.kt`)**:
  - Real `StateFlow`s already computed: `continueWatchingState`, `becauseYouWatchedGroups`, `newEpisodesRail`, `recommendedDiscoveriesRail`, `popularInInterestsRail`, `surprisePick`.
  - Strictly excludes `hiddenMediaKeys` and `TitleReaction.DISLIKE`, respects `HomepageLayoutState` session pinning, and respects `remoteConfig.isFeatureEnabled(KEY_EXPERIENCE_INTELLIGENCE)`.
- **Constraint for Redesign**: `Home` and `Watch` will bind strictly to these real signals, omit sections when empty (no fake placeholders), and fall back cleanly to curated/trending discovery or cold-start guidance when sparse.

### 3.2 Inbox Read/Unread & Archive Data Model Audit
- `SavedLinkEntity.kt` (`app/src/main/java/com/laterbox/app/data/local/entity/SavedLinkEntity.kt`):
  - `isRead: Boolean = false`
  - `isArchived: Boolean = false`
  - `readingProgress: Float` / scroll metadata preserved in `SavedLinkEntity` & `LinkRepository`.
- `InboxViewModel.kt:151-165` already filters `!it.isArchived` and supports `InboxQuickFilter.UNREAD` (`!it.isRead`) and `InboxQuickFilter.ALL`.
- **Verdict**: The existing Room schema fully supports **`Unread | All | Archive`** inside `InboxScreen` without any destructive migration:
  - `Unread`: `!isArchived && !isRead`
  - `All`: `!isArchived`
  - `Archive`: `isArchived` (sourced from `linkRepository.archivedLinks` / `ArchiveViewModel`, keeping restore + undo snackbar + reading progress 100% intact).

### 3.3 Onboarding & Preferences Migration Audit
- `UserPreferencesRepository.kt:117, 338, 507, 818` stores `PreferencesKeys.HAS_COMPLETED_ONBOARDING` (`has_completed_onboarding`, default `false`).
- **Migration Safety Rule**: Do **not** reset `has_completed_onboarding`. Only show the new 1-step welcome when `hasCompletedOnboarding == false` **and** existing local library/watch counts are empty (protecting any upgraded user even if prefs were partially initialized).

### 3.4 Smart Reminder Simplification Audit
- `RemindersAiSettingsScreen.kt` and `UserPreferencesRepository` implement the single-custom Smart Reminder model: `customSmartReminderEnabled: Boolean` + `smartReminderPersistence: SmartReminderPersistence` alongside system notification toggles (`defaultNotificationsEnabled`, `inboxNotificationsEnabled`, `moviesNotifications*`, quiet hours). This simplified model is verified and will be preserved.
