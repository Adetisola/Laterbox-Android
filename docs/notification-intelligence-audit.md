# Laterbox Notification Intelligence — System Audit & Remediation Report

**Repository:** `Adetisola/Laterbox-Android` (`main`) & `Adetisola/Laterbox-API` (`staging` -> `staging-api.laterbox.xyz`)  
**Scope:** End-to-end audit of notification scheduling, governance, suppression, telemetry reconciliation, permissions/channels, contextual quick actions, dismissal/engagement learning, and artwork presentation.

---

## 1. Architecture Overview

Laterbox uses a **3-tier deterministic notification architecture** enforced on-device by `NotificationGovernor` and observed remotely via privacy-safe telemetry (`NotificationTelemetryClient` -> `POST /notifications/v1/events` -> Control Centre analytics):

1. **Tier 1 — User Commitments (`NotificationTier.COMMITMENT`)**:
   - `MANUAL_LINK_REMINDER`, `MOVIE_VIEWING_REMINDER`.
   - Always allowed, always bypass Quiet Hours and proactive daily budgets, and never consume Tier-3 quota.
2. **Tier 2 — Operational & Recovery Alerts (`NotificationTier.OPERATIONAL`)**:
   - `EXTRACTION_FAILURE`, `DOWNLOAD_FAILURE`, `APP_HEALTH`, `FOREGROUND_PROGRESS`.
   - Governed by per-category toggles, Quiet Hours (except `FOREGROUND_PROGRESS`), and a 24h `APP_HEALTH` cooldown without consuming Tier-3 quota.
3. **Tier 3 — Proactive Intelligent Suggestions (`NotificationTier.SUGGESTION`)**:
   - **Inbox & Links domain (`inbox`)**: `SMART_DIGEST`, `CONTEXTUAL_SUMMARY`, `HELPFUL_TIP`.
   - **Movies & TV domain (`movies_tv`)**: `MOVIES_CONTINUE_WATCHING`, `MOVIES_NEW_SEASON`, `MOVIES_WATCHLIST`, `MOVIES_DISCOVERY`.
   - Governed by `NotificationGovernor` using `NotificationIntelligencePolicy`, `NotificationRelevanceEngine`, and `NotificationTimingEngine`, orchestrated by `ContextualNotificationEngine`, `AutomaticNotificationWorker`, and `ReminderReceiver`.

---

## 2. Inventory of Notification Types & Entry Points

| Domain | Category | Tier | Channel | Trigger Source | Contextual Quick Actions |
|---|---|---|---|---|---|
| `reminders` | `MANUAL_LINK_REMINDER` | 1 | `channel_link_reminders` | `ReminderReceiver` (`ACTION_TRIGGER_REMINDER`) | `Open Link`, `Dismiss` |
| `reminders` | `MOVIE_VIEWING_REMINDER` | 1 | `channel_link_reminders` | `ReminderReceiver` (`ACTION_TRIGGER_MOVIE_REMINDER`) | `Dismiss` |
| `downloads` | `EXTRACTION_FAILURE` | 2 | `channel_recovery_alerts` | `ContextualNotificationEngine.notifyExtractionFailure` | `Ask AI` |
| `downloads` | `DOWNLOAD_FAILURE` | 2 | `channel_recovery_alerts` | `ContextualNotificationEngine.notifyDownloadFailure` | Open Downloads |
| `system` | `APP_HEALTH` | 2 | `channel_app_health` | `ContextualNotificationEngine.evaluateAndNotifyAppHealthIfNeeded` | Open Diagnostics |
| `downloads` | `FOREGROUND_PROGRESS` | 2 | Foreground service | Download workers | `Cancel` |
| `inbox` | `SMART_DIGEST` | 3 | `channel_link_reminders` | `ReminderReceiver` (`ACTION_TRIGGER_SMART_SCHEDULE`) | `Open Link`, `Remind me later` (+3h) |
| `inbox` | `CONTEXTUAL_SUMMARY` | 3 | `channel_tips_summaries` | `ContextualNotificationEngine.maybeSendContextualSummaryOrTip` | Body tap -> Inbox/Assistant |
| `inbox` | `HELPFUL_TIP` | 3 | `channel_tips_summaries` | `ContextualNotificationEngine.maybeSendContextualSummaryOrTip` | Body tap -> destination |
| `movies_tv` | `MOVIES_CONTINUE_WATCHING` | 3 | `channel_link_reminders` | `ContextualNotificationEngine.maybeNotifyMoviesAndTv` | `Play`, `Remind me later` (+3h) |
| `movies_tv` | `MOVIES_NEW_SEASON` | 3 | `channel_link_reminders` | `ContextualNotificationEngine.maybeNotifyMoviesAndTv` | `Play`, `Remind me later` (+3h) |
| `movies_tv` | `MOVIES_WATCHLIST` | 3 | `channel_link_reminders` | `ContextualNotificationEngine.maybeNotifyMoviesAndTv` | `Watch now`, `Remind me later` (+3h) |
| `movies_tv` | `MOVIES_DISCOVERY` | 3 | `channel_link_reminders` | `ContextualNotificationEngine.maybeNotifyMoviesAndTv` | `Add to Watchlist`, `Not interested` |

---

## 3. Root Causes Identified in Audit

### 3.1 Cross-Domain Budget & Spacing Starvation (Movies & TV Starved by Inbox)
- **Root cause:** `NotificationGovernor.evaluate()` previously enforced a **single shared `dailyTier3Cap = 2`** and a **single shared `minTier3SpacingMs = 6h`** across both `inbox` and `movies_tv`, PLUS an **18-hour blanket `lastMoviesNotificationAt` cooldown** across all four Movies & TV categories (`NotificationGovernor.kt:201-241`).
- Furthermore, `val fatigued = effectivePrefs.tier3BackoffUntilMap().any { it.value > nowMs }` multiplied spacing by `1.5x` (`9h`) **globally** whenever *any* single category (e.g., `HELPFUL_TIP`) was swiped.
- **Impact:** Regular Inbox digest/summary activity exhausted the shared 2/day cap and 6h–9h spacing window before Movies & TV nudges could ever post, producing persistent Movies & TV suppression (`0` Movies deliveries on active Inbox days).

### 3.2 7-Day Telemetry Reconciliation Discrepancy (e.g., 228 Global Suppressed vs 265 Domain-Summed Suppressed)
- **Root cause:** In `Laterbox-API` `notifications_intel/repository.py`, global overview totals and per-domain breakdowns previously lacked an explicit reconciliation contract (`funnel`, `reconciliation.globalSuppressed`, `reconciliation.domainSuppressedSum`, `reconciliation.reconciled`) and did not distinguish **deduplicated multi-category evaluation bursts** from **single-candidate suppressions**, while coarse suppression reasons (`toggle_disabled`, `spacing_cooldown`, `daily_cap`) conflated OS permission blocks, disabled channels, user toggles, admin remote-config pauses, and cross-domain spacing.
- **Impact:** Operators saw mismatched suppressed counts between top-level KPI cards and domain breakdowns without knowing whether the difference came from permission denials, channel blocks, shared caps, or duplicate evaluations.

### 3.3 Silent OS Permission & Channel Drops
- **Root cause:** `ContextualNotificationEngine` and `ReminderReceiver` checked `NotificationManagerCompat.from(context).areNotificationsEnabled()` and silently returned `false` without inspecting per-channel `NotificationManager.IMPORTANCE_NONE` or emitting telemetry.
- **Impact:** Devices with revoked `POST_NOTIFICATIONS` or a muted notification channel produced zero visibility in telemetry.

### 3.4 Missing Contextual Quick Actions on Movies & TV Nudges
- **Root cause:** `NotificationHelper.showMoviesSmartNudgeNotification()` previously attached **zero `.addAction(...)` buttons** — only a body tap (`PendingIntent`) and a swipe `deleteIntent`.
- **Impact:** Users could not resume playback (`Play`), snooze (`Remind me later`), bookmark (`Add to Watchlist`), or give explicit negative feedback (`Not interested`) directly from the notification shade.

### 3.5 Ambiguous Dismissal vs Explicit Disinterest
- **Root cause:** Swiping a notification (`deleteIntent` -> `ACTION_NOTIFICATION_SWIPED`) emitted `outcome = dismissed` with no `actionType`, and there was no explicit `Not interested` action. System/shade swipes could not be distinguished from explicit negative feedback on a specific title.

### 3.6 Artwork Stretching & Orientation Risk
- **Root cause:** `NotificationHelper.showReminderNotification()` passed any non-null `previewBitmap` directly to `BigPictureStyle` without checking minimum pixel dimensions, risking stretched low-res favicons; `fetchPreviewImage()` requested `size(1024, 512)` without `Scale.FIT` + `Precision.INEXACT`.

---

## 4. Remediations Implemented

### 4.1 Independent Domain Budgets, Spacing & Domain-Scoped Fatigue (`Laterbox-Android`)
- **`UserPreferencesRepository.kt`**: Added persistent domain-scoped counters and timestamps (`tier3InboxDailyCount`, `tier3MoviesDailyCount`, `lastInboxTier3NotificationAt`, `lastMoviesTier3NotificationAt`) alongside legacy fields for backward compatibility.
- **`NotificationIntelligencePolicy.kt` & `NotificationGovernor.kt`**:
  - **Movies & TV budget**: `dailyMoviesTvCap = 2`, `minMoviesTvSpacingMs = 4h`, `moviesNudgeCooldownMs = 4h`.
  - **Inbox & Links budget**: `dailyInboxCap = 2`, `minInboxSpacingMs = 6h`.
  - **Global anti-burst guard**: `globalAntiBurstSpacingMs = 2h` prevents back-to-back cross-domain bursts without letting Inbox starve Movies & TV across the day.
  - **Domain-scoped fatigue multiplier**: `fatigueCooldownMultiplier = 1.25`, applied **only** when a category in the *same* domain has an active swipe backoff. Swiping an Inbox notification never penalizes Movies & TV spacing.
  - **Granular suppression reasons**: `admin_disabled`, `user_toggle_disabled`, `category_daily_cap`, `category_spacing_cooldown`, `global_anti_burst`.

### 4.2 Granular OS Permission & Channel Visibility (`Laterbox-Android`)
- Added `NotificationHelper.checkDeliveryBlockReason(context, channelId)` distinguishing `os_permission_denied` (Android 13+ `POST_NOTIFICATIONS` revoked or app notifications disabled) vs `channel_disabled` (`NotificationChannel.importance == IMPORTANCE_NONE`).
- Wired `ContextualNotificationEngine` and `ReminderReceiver` to record explicit `SUPPRESSED` telemetry with `os_permission_denied` / `channel_disabled` whenever delivery is blocked at the OS/channel layer.

### 4.3 Contextual Quick Actions & Engagement Learning (`Laterbox-Android`)
- Added strictly disjoint PendingIntent request code bands (`1_100_000 .. 1_599_999`) in `NotificationIds.kt`.
- Added contextual quick actions in `NotificationHelper.kt`:
  - `MOVIES_CONTINUE_WATCHING` / `MOVIES_NEW_SEASON`: **Play** (`actionType = "play"`) + **Remind me later** (`ACTION_MOVIES_REMIND_LATER`, schedules a +3h Tier-1 viewing reminder).
  - `MOVIES_WATCHLIST`: **Watch now** (`actionType = "open_title"`) + **Remind me later**.
  - `MOVIES_DISCOVERY`: **Add to Watchlist** (`ACTION_MOVIES_ADD_WATCHLIST`, idempotently adds to watchlist) + **Not interested** (`ACTION_MOVIES_NOT_INTERESTED`, sets `TitleReaction.DISLIKE` on that specific title without nuking other recommendations).
  - `SMART_DIGEST` (Inbox): **Open Link** (`actionType = "open_link"`) + **Remind me later** (`ACTION_SNOOZE_LINK_REMINDER`, schedules a +3h manual link reminder).
- Updated `NotificationOpenActivity.kt` and `ReminderReceiver.kt` to emit distinct `actionType` telemetry (`body_tap`, `play`, `open_title`, `open_link`, `add_to_watchlist`, `remind_later`, `not_interested`, `system_dismiss`).

### 4.4 Artwork & Orientation Guard (`Laterbox-Android`)
- Added `NotificationHelper.isRichPreviewBitmap(bitmap)` requiring `width >= 200px && height >= 120px` before applying `BigPictureStyle`. Small/favicon-sized bitmaps are constrained strictly to `largeIcon` with `BigTextStyle` and are never stretched into hero banners.
- Configured Coil `fetchPreviewImage()` with `Scale.FIT` and `Precision.INEXACT` to preserve native poster/OG aspect ratios.

### 4.5 Backend Telemetry Reconciliation & Granular Contract (`Laterbox-API` `staging`)
- **`notifications_intel/models.py`** (staging commit `e7c6df8`): Added the 9 granular suppression reasons (`os_permission_denied`, `channel_disabled`, `user_toggle_disabled`, `admin_disabled`, `missing_push_token`, `category_daily_cap`, `category_spacing_cooldown`, `global_anti_burst`, `candidate_expired`) and optional `actionType` field.
- **`notifications_intel/repository.py`**: Added `funnel`, `reconciliation` (`globalSuppressed`, `domainSuppressedSum`, `reconciled`), and `effectivePolicy` blocks to the analytics overview response so global vs domain totals are mathematically reconciled and auditable.

---

## 5. Verification & Limitations

- **Automated JVM/Robolectric verification**:
  - `NotificationIntelligenceCheckpoint6Test`: verifies independent Movies & TV vs Inbox daily caps, 2h global anti-burst guard, domain-scoped swipe fatigue isolation, `os_permission_denied` vs `channel_disabled` detection, contextual quick action buttons per Movies category, favicon-vs-OG `BigPictureStyle` guard, and `actionType` telemetry round-tripping.
  - `NotificationGovernorTest`, `NotificationTelemetryClientTest`, `NotificationNavigationTest`: verify existing Tier-1/2/3 isolation, Clear-All 1500ms batch guard, disjoint ID bands, and telemetry serialization.
  - Backend pytest (`Laterbox-API` `staging`): `tests/test_notifications_intel_reconciliation.py` (reconciliation math, granular suppression reasons, and `actionType` ingestion).
- **Environment limitation**: No physical Android device or emulator is attached to this remote Linux CI/VM environment; lock-screen visual rendering and OEM notification-shade shade animations could not be visually inspected on hardware and should be spot-checked on the Debug staging build.
