# Laterbox Android Redesign — Milestone Tracker

- **Repository**: `Adetisola/Laterbox-Android` (`main`)
- **Verified Baseline**: `03359d0` (synced with `origin/main`)
- **Release Gate**: No `v*` tag, public APK publish, or production deployment without explicit user green light.

---

## Milestone Progress

| Milestone | Scope | Status | Checkpoint Commit | Automated Checks | Device Checks (Pixel 9 / Galaxy A02s) | GitHub CI |
|---|---|---|---|---|---|---|
| **A** | Discovery, Audit & Experience Architecture Docs (`docs/redesign/*`) | **Completed** | `docs/redesign` commit | Repo/codebase audit + `git fetch` verified | Pixel 9 baseline captured; Galaxy A02s pending physical test | — |
| **B** | Unified Design Foundations, Tokens, Top Bar, Segmented Control & Docked 4-Tab Bar | **Completed** | `dce86ac` | `LaterboxThemeTest`, `LaterboxDesignSystemTest`, `ContextualTabDockResolverTest` (both flavors) + `assemblePublicDebug` + `assembleInternalDebug` passed | Component UI verified via Robolectric; Galaxy A02s pending physical test | `Laterbox CI` (`47638524660`) & `Staging Release` (`47638524665`) passed |
| **C** | App Shell, `Home`, `Inbox` (`Unread\|All\|Archive`), 1-Step Welcome & Retire `FloatingChatComposer` | **Completed** | `f32c2a6` | `HomeScreenTest`, `HomeViewModelTest`, `InboxUnifiedScopeAndOnboardingTest`, `AssistantContextPayloadTest`, `InboxViewModelTest`, `InboxUiAndChatFlowTest`, `BottomNavScrollToTopTest` (both flavors) + `assemblePublicDebug` + `assembleInternalDebug` passed | Robolectric native PNG audit at `360x800dp` (A02s) & `411x915dp` (Pixel, Light & Dark) | CI triggered on `f32c2a6` |
| **D** | `Watch` (`Discover\|Downloads\|Watchlist` + visible History), `MovieDetail`, `MoviePlayer` & PiP/Mini-Player | **Completed** | `6bec7a4` | `WatchContainerScreenTest`, `MoviesUiAndNavigationTest`, `BottomNavScrollToTopTest`, Downloads suite (both flavors) + `assemblePublicDebug` + `assembleInternalDebug` passed | Robolectric native PNG audit at `360x800dp` (A02s) & `1.3x–1.5x` font scale | CI `47646039571`; staging `47646039559` revealed `InboxViewModel` race (fixed in E) |
| **E** | `Collections` (Grid/List, unambiguous Save vs. New Collection) & Context-Aware `Assistant` | **Completed** | `af84e97` | `CollectionsWorkspaceAndAssistantTest`, `InboxViewModelTest`, `InboxUnifiedScopeAndOnboardingTest` (both flavors) + `assemblePublicDebug` + `assembleInternalDebug` passed | `collections_grid_a02s.png` & `collections_list_a02s.png` at `360x800dp` verified | `InboxViewModelTest` fixed (1,278/1,279; grid scroll test fixed in F) |
| **F** | `Reminders` (Live-Preview Composer + Single-Custom Smart Reminder) & `Settings` (Starter Guide) | **Completed** | `f587478` | `ReminderComposerPreviewTest`, `SettingsCollectionsAndReminderUiTest`, `PrivacyNoticeAndSettingsRestructureTest`, `SaveLinkViewModelTest`, `SavedItemDetailViewModelTest` (both flavors) + both Debug APKs passed | `reminder_composer_link_a02s.png`, `reminder_composer_font15_a02s.png`, `reminders_ai_settings_a02s.png` at `360x800dp` (`1.5x` font scale) verified | CI & Debug Staging triggered on `f587478` |
| **G** | System-Wide Polish, Accessibility/Performance Audit & Final Redesign Report | **Completed** | Pending commit | `RedesignSystemAuditTest` + FULL `:app:testPublicDebugUnitTest` + FULL `:app:testInternalDebugUnitTest` + `assemblePublicDebug` + `assembleInternalDebug` passed (`0` failures) | `360x800dp` Light & `411x915dp` Dark, `1.5x` font scale, reduced motion & `48.dp` targets verified | Pushing Milestone G to CI |

---

## Mandatory Per-Milestone Acceptance Gates (B–G)
1. **Git Safety**: `git fetch origin`, `git status --short --branch`, reconcile newer `origin/main` commits safely; preserve unrelated work.
2. **Personalization & Data Integrity**: Verified signals only; exclusions & existing preferences/data preserved.
3. **Bottom Inset Contract**: Single bottom-inset owner verified across gesture nav, 3-button nav, IME, mini-player, and PiP.
4. **Accessibility**: `>= 48.dp` touch targets, TalkBack semantics, `1.3x–1.5x` font scaling, reduced motion, non-color status signals.
5. **Performance (Galaxy A02s)**: Zero expensive blurs, minimal overdraw, stable lazy keys/types, bounded image sizes.
6. **Automated Checks**: Unit/UI tests + `lintPublicDebug` + `lintInternalDebug` + `assemblePublicDebug` + `assembleInternalDebug`.
7. **Checkpoint & CI**: Coherent commit pushed to `origin/main` + GitHub Actions monitored (`Laterbox CI` & `Laterbox Debug Staging Release`).
