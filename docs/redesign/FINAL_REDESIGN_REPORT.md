# Laterbox Android — Total Product & Experience Redesign Report

- **Repository**: `Adetisola/Laterbox-Android` (`main`)
- **Reference Baseline**: `03359d0` (preserved; zero forced resets or production releases)
- **Milestones Completed**: A through G (Design & Engineering Redesign Complete; Debug Staging Verified)
- **Release Gate**: No `v*` production release tag, public APK publish, or Play/production deployment performed.

---

## 1. Executive Summary

Laterbox Android has been transformed from an accumulation of detached features behind a navigation drawer and competing persistent composers into one calm, connected four-pillar product:

1. **Home** — Calm, signal-grounded overview surfacing only verified activity (`Due & Upcoming`, `Continue Watching`, `Recent Inbox`, `Collections`, and `Watch Picks`) with truthful empty fallbacks and zero simulated personalization.
2. **Inbox** — Unified reading queue with an embedded **`Unread | All | Archive`** segmented control backed by an atomic Room flow (`baseLinksFlow` pairing active scope and emissions), preserving reading progress, archive restoration, and notification/widget deep links.
3. **Watch** — Unified cinema hub consolidating **Discover | Downloads | Watchlist** (`WatchContainerScreen`) with a directly visible **Viewing History** entry (`>= 48.dp`), seamless redirection of legacy `Downloads`/`Watchlist` routes, `48.dp` uniform `MovieDetail` top chrome, and context-aware **Ask Assistant** actions.
4. **Collections** — Dedicated shelf workspace supporting a persisted/reactive **Grid | List** toggle, unambiguous separation between top-bar **Quick Save (`+`)** and **New Collection (`+ New collection`)**, shared `LaterboxCollectionSelectorRow` across `SaveLinkForm` and `SavedItemDetailSheet`, and shelf-level **Ask Assistant** handoff.

---

## 2. Key Architectural & Product Shifts

### Navigation & Chrome Contract
- **Retired Drawer & `FloatingChatComposer`**: Primary destinations live cleanly inside `LaterboxDockedBottomBar` (**Home**, **Inbox**, **Watch**, **Collections**). All secondary destinations (Downloads, Watchlist, Viewing History, Settings, Reminders & AI, About & Privacy, Starter Guide) remain reachable without drawer chrome.
- **System Bottom Inset Ownership**: Single-owner `LocalLaterboxBottomChromePadding` coordinates docked navigation, mini-player clearance, IME keyboard overlap, gesture navigation, three-button navigation, and PiP/fullscreen playback transitions without double-padding or clipped action buttons.
- **Separation of Quick Save & Assistant**:
  - **Quick Save (`+`)**: Prominent terracotta icon action in the unified `LaterboxPrimaryTopBar` across Home, Inbox, and Collections, opening `SaveLinkBottomSheet`.
  - **Laterbox Assistant (Sparkle)**: Persistent top-bar sparkle trigger + contextual **Ask Assistant** entry points in `SavedItemDetailSheet`, `ArticleReader`, `MovieDetailScreen`, and `CollectionDetailScreen`, passing validated `AssistantContextPayload` (`SAVED_ITEM`, `ARTICLE`, `MEDIA`, `COLLECTION`) and rendering context-tailored starter prompts in `ChatScreen`.

### First-Launch Onboarding & Safety Migration
- **1-Step Action-First Onboarding (`OnboardingSheet`)**: Replaces multi-step friction with one calm, scrollable welcome card and pinned primary (`Start exploring`) / secondary (`Load Starter Guide sample`) CTAs.
- **Upgrade Safety**: Preserves existing user onboarding completion and all DataStore/Room preferences so upgraded installs do not re-trigger first-launch chrome, while keeping **Starter Guide & Tips** permanently accessible offline inside `SettingsScreen`.

### Reminders & Settings Polish
- **Live Android Notification Preview (`CustomReminderPickerDialog`)**: Upgraded the static "Scheduled for" summary into a real-time Android notification banner preview (`Laterbox · EEE, MMM d · h:mm a`, dynamic context/item title from `SavedItemDetailSheet`, `MovieDetailScreen`, and `SaveLinkForm`) updating immediately across preset pills and custom pickers.
- **Settings Alignment (`RemindersAiSettingsScreen`)**: Removed stale `"floating Message bar"` Assistant copy to match the sparkle + contextual Assistant experience while keeping `customSmartReminderEnabled`, `SmartReminderPersistence`, and exact-alarm/notification checks intact.

---

## 3. Milestone Execution Log

| Milestone | Deliverable Focus | Checkpoint Commit |
|---|---|---|
| **A** | Codebase Discovery, Current-State Audit, IA & Design System Docs (`docs/redesign/*`) | Baseline `docs/redesign` |
| **B** | Design Tokens, Ivory/Charcoal Themes, Top Bar, Segmented Control & Docked 4-Tab Bar | `dce86ac` |
| **C** | Home, Unified Inbox (`Unread\|All\|Archive`), 1-Step Onboarding & Context-Aware Assistant Shell | `f32c2a6` |
| **D** | Unified `Watch` (`Discover\|Downloads\|Watchlist` + Visible History), `MovieDetail` & Player Continuity | `6bec7a4` |
| **E** | `Collections` Grid/List, Unambiguous Quick Save vs. New Collection, Shared Selector & Atomic `InboxViewModel` Flow | `af84e97` |
| **F** | Reminders Live Android Notification Preview Composer & Settings Copy Polish | `f587478` |
| **G** | System-Wide Accessibility/Constrained-Device Audit (`RedesignSystemAuditTest`), Full CI Verification & Final Report | Pending Milestone G commit |

---

## 4. Verification Summary

### Automated Checks (Both Flavors: `publicDebug` & `internalDebug`)
- **Design & Shell**: `LaterboxThemeTest`, `LaterboxDesignSystemTest`, `ContextualTabDockResolverTest`, `BottomNavScrollToTopTest`
- **Home, Inbox & Onboarding**: `HomeScreenTest`, `HomeViewModelTest`, `InboxViewModelTest`, `InboxUnifiedScopeAndOnboardingTest`, `InboxUiAndChatFlowTest`, `AssistantContextPayloadTest`
- **Watch & Media**: `WatchContainerScreenTest`, `MoviesUiAndNavigationTest`, Downloads & Playback suites
- **Collections & Assistant**: `CollectionsWorkspaceAndAssistantTest`, `CollectionsViewModelTest`, `SettingsCollectionsAndReminderUiTest`
- **Reminders & Settings**: `ReminderComposerPreviewTest`, `PrivacyNoticeAndSettingsRestructureTest`, `SaveLinkViewModelTest`, `SavedItemDetailViewModelTest`
- **System-Wide Cross-Screen Audit**: `RedesignSystemAuditTest` covering `HomeScreen`, `InboxScreen`, `WatchContainerScreen`, `CollectionsScreen`, `MovieDetailScreen`, `ChatScreen`, `OnboardingSheet`, and `CustomReminderPickerDialog` across Light/Dark themes, `1.5x` font scale, reduced motion, bottom chrome inset (`84.dp`), and `>= 48.dp` key touch targets.
- **CI Workflows**: Full test suites + Android Lint + APK builds verified via `Laterbox CI` and `Laterbox Debug Staging Release`.

### Rendered Visual Audits (Robolectric Native Graphics)
- Verified rendered UI PNG captures at **`360x800dp` (`xhdpi`, Android 12 / API 31)** representing the constrained Galaxy A02s viewport and **`411x915dp` (`xxhdpi`, Android 14 / API 34)** representing Pixel 9, in Light Ivory and Dark Charcoal modes plus `1.3x–1.5x` font scaling across Home, Inbox, Watch (Discover/Downloads/Watchlist), Collections (Grid/List), Reminder Live Preview, and Reminders & AI Settings.

---

## 5. Physical Device Verification Checklist (Before Any Release Tag)

Install the latest **Debug Staging** pre-release APK generated from `main` on physical hardware:

1. **Samsung Galaxy A02s (Android 12, API 31, `armeabi-v7a`)**:
   - Cold launch & 4-tab switching latency (**Home → Inbox → Watch → Collections**); verify smooth scrolling with zero jank or clipped labels.
   - Verify 3-button / gesture navigation clearance with active mini-player and IME open in **ChatScreen** and **SaveLinkBottomSheet**.
   - Switch **Inbox** `Unread | All | Archive` and **Collections** `Grid | List`; verify `48.dp` tap ergonomics on search, `+`, sparkle, `Viewing History`, and card overflow controls.
   - Open **Custom Reminder** dialog on a saved link and movie title; confirm live notification preview updates when toggling **Tomorrow** / **8:00 PM** and renders cleanly under system Accessibility font scale `1.3x–1.5x`.
2. **Google Pixel 9**:
   - Verify edge-to-edge gesture navigation, Light Ivory & Dark Charcoal system bar contrast, inline trailer / PiP transitions in **MovieDetail** & **MoviePlayer**, and contextual **Ask Assistant** handoff prompts.

Only after physical sign-off on both devices should a `v*` production release tag or deployment be triggered.
