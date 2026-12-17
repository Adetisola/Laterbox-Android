package com.laterbox.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.laterbox.app.reminders.smart.CustomScheduleConfig
import com.laterbox.app.reminders.smart.DailyDigestConfig
import com.laterbox.app.reminders.smart.MorningEveningConfig
import com.laterbox.app.reminders.smart.SmartReminderSettings
import com.laterbox.app.reminders.smart.WeekendConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class InboxViewMode {
    HERO,
    COMPACT,
    EDITORIAL
}

enum class FontSizeScale(val scaleFactor: Float, val label: String) {
    SMALL(0.85f, "Small"),
    SYSTEM(1.0f, "System"),
    LARGE(1.15f, "Large")
}

enum class SmartReminderPersistence(val maxNudges: Int, val label: String) {
    ONCE(1, "1 time"),
    TWICE(2, "2 times"),
    THRICE(3, "3 times"),
    UNTIL_READ(Int.MAX_VALUE, "Until read")
}

enum class MediaDownloadNetworkPolicy(val label: String) {
    WIFI_ONLY("Wi-Fi only"),
    WIFI_OVER_20MB("Wi-Fi for files over 20 MB"),
    ANY_NETWORK("Any network")
}

enum class CardTapAction(val label: String, val description: String) {
    DETAIL_HUB("Open Detail Hub", "Show notes, offline media, transcript tools, and reader"),
    IN_APP_READER("Open In-App Reader", "Jump straight into distraction-free reading mode"),
    EXTERNAL_BROWSER("Open in Browser", "Launch directly in your external browser tab")
}

object MovieBoxEndpointConfig {
    const val DEFAULT_PRODUCTION_BASE_URL = "https://api.laterbox.xyz/"
    const val LEGACY_PRODUCTION_BASE_URL = "https://laterbox-moviebox-api.vercel.app/"
    private val DEBUG_LOOPBACK_HOSTS = setOf("10.0.2.2", "localhost", "127.0.0.1")

    fun normalizeBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    fun isValidBaseUrl(
        rawUrl: String,
        allowDebugCleartextLoopback: Boolean
    ): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return true
        val parsed = try {
            java.net.URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        val scheme = parsed.scheme?.lowercase() ?: return false
        val host = parsed.host?.lowercase() ?: return false
        return when (scheme) {
            "https" -> host.isNotBlank()
            "http" -> allowDebugCleartextLoopback && host in DEBUG_LOOPBACK_HOSTS
            else -> false
        }
    }
}

data class SubtitleStyleConfig(
    val useSystemCaptions: Boolean = false,
    val fontSizeSp: Float = 20f,
    val textColorArgb: Int = 0xFFFFFFFF.toInt(),
    val backgroundColorArgb: Int = 0xFF000000.toInt(),
    val backgroundOpacity: Float = 0.67f,
    val edgeType: Int = 2 // 0=none, 1=outline, 2=drop_shadow
)

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val autoMarkAsRead: Boolean = true,
    val defaultCardTapAction: CardTapAction = CardTapAction.DETAIL_HUB,
    val includeInBackup: Boolean = true,
    val defaultCollectionId: Long? = null,
    val inboxViewMode: InboxViewMode = InboxViewMode.HERO,
    val fontSizeScale: FontSizeScale = FontSizeScale.SYSTEM,
    val hasCompletedOnboarding: Boolean = false,
    val userName: String = "",
    val smartRemindersEnabled: Boolean = true,
    // Morning & Evening schedule
    val morningEveningEnabled: Boolean = false,
    val morningHour: Int = 9,
    val morningMinute: Int = 0,
    val eveningHour: Int = 20,
    val eveningMinute: Int = 0,
    // Weekend Roundup schedule
    val weekendRoundupEnabled: Boolean = false,
    val weekendRoundupHour: Int = 10,
    val weekendRoundupMinute: Int = 0,
    // Daily Digest schedule
    val dailyDigestEnabled: Boolean = true,
    val dailyDigestHour: Int = 20,
    val dailyDigestMinute: Int = 0,
    val dailyDigestWeekdaysOnly: Boolean = false,
    // Custom schedule
    val customScheduleEnabled: Boolean = false,
    val customScheduleDays: Set<Int> = setOf(1, 2, 3, 4, 5),
    val customScheduleHour: Int = 12,
    val customScheduleMinute: Int = 0,
    // Persistence & API key
    val smartReminderPersistence: SmartReminderPersistence = SmartReminderPersistence.TWICE,
    val deliveredSlotKeys: Set<String> = emptySet(),
    val accessibilityCaptureEnabled: Boolean = false,
    val clipboardSuggestionEnabled: Boolean = true,
    val recentClipboardHistory: Set<String> = emptySet(),
    val excludedCapturePackages: Set<String> = emptySet(),
    val overlayXRatio: Float = 0.5f,
    val overlayYRatio: Float = 0.82f,
    val lastUpdateCheckTime: Long = 0L,
    val dismissedUpdateVersion: String = "",
    val dismissedUpdateTimestamp: Long = 0L,
    val mediaDownloadNetworkPolicy: MediaDownloadNetworkPolicy = MediaDownloadNetworkPolicy.WIFI_OVER_20MB,
    val autoInspectMediaOnSave: Boolean = true,
    val fastEngineEnabled: Boolean = true,
    val ytDlpVersion: String = "",
    val lastYtDlpUpdateCheck: Long = 0L,
    val customExportDirectoryUri: String? = null,
    val customExportDirectoryName: String? = null,
    // Hybrid AI Assistant & Contextual Notifications
    val assistantEnabled: Boolean = true,
    val assistantAiDisclosureAccepted: Boolean = false,
    val audioTranscriptionConsentAccepted: Boolean = false,
    val defaultNotificationsEnabled: Boolean = true,
    val inboxNotificationsEnabled: Boolean = true,
    val smartNotificationsExtractionFailure: Boolean = true,
    val smartNotificationsDownloadFailure: Boolean = true,
    val smartNotificationsAppHealth: Boolean = true,
    val smartNotificationsSummaries: Boolean = true,
    val smartNotificationsTips: Boolean = false,
    val smartNotificationsMoviesTv: Boolean = true,
    val moviesNotificationsNewEpisodes: Boolean = true,
    val moviesNotificationsContinueWatching: Boolean = true,
    val moviesNotificationsWatchlist: Boolean = true,
    val moviesNotificationsDiscoveries: Boolean = true,
    val customSmartReminderEnabled: Boolean = false,
    val customSmartReminderMigratedV1: Boolean = false,
    val lastAutomaticNotificationDomain: String = "",
    val quietHoursEnabled: Boolean = true,
    val quietHoursStartHour: Int = 22,
    val quietHoursEndHour: Int = 8,
    val shownTipIds: Set<String> = emptySet(),
    val lastAppHealthAlertAt: Long = 0L,
    val lastTipNotificationAt: Long = 0L,
    val lastSummaryNotificationAt: Long = 0L,
    val lastMoviesNotificationAt: Long = 0L,
    // On-device only product activity counters (never sent off-device)
    val firstLaunchAt: Long = 0L,
    val firstLinkSavedAt: Long = 0L,
    val remindersDeliveredCount: Int = 0,
    val remindersOpenedCount: Int = 0,
    val readerOpensCount: Int = 0,
    val shareCapturesCount: Int = 0,
    val quickTileCapturesCount: Int = 0,
    val manualCapturesCount: Int = 0,
    val tmdbApiKey: String = "",
    val moviesUseSampleFixturesOnly: Boolean = false,
    val movieBoxApiBaseUrl: String = "",
    // Movies & TV player, gesture, subtitle, and playback preferences
    val moviesDoubleTapSeekSeconds: Int = 10,
    val moviesSwipeToSeekEnabled: Boolean = true,
    val moviesSwipeSeekSensitivity: Float = 1.0f,
    val moviesBrightnessGestureEnabled: Boolean = true,
    val moviesVolumeGestureEnabled: Boolean = true,
    val moviesAutoplayNextEpisode: Boolean = true,
    val moviesAutoplayCountdownSeconds: Int = 10,
    val moviesShowSkipButtons: Boolean = true,
    val moviesAutoSkipIntro: Boolean = false,
    val moviesAutoSkipCredits: Boolean = false,
    val moviesDefaultQualityHeight: Int = 720,
    val moviesTrailerMuted: Boolean = false,
    val moviesAmbientModeEnabled: Boolean = false,
    val subtitleUseSystemCaptions: Boolean = false,
    val subtitleFontSizeSp: Float = 20f,
    val subtitleTextColorArgb: Int = 0xFFFFFFFF.toInt(),
    val subtitleBackgroundColorArgb: Int = 0xFF000000.toInt(),
    val subtitleBackgroundOpacity: Float = 0.67f,
    val subtitleEdgeType: Int = 2,
    val grantedAssistantActionCategories: Set<String> = emptySet(),
    val alarmsMigratedV2: Boolean = false,
    val tier3BudgetDayEpoch: Long = 0L,
    val tier3DailyCount: Int = 0,
    val tier3InboxDailyCount: Int = 0,
    val tier3MoviesDailyCount: Int = 0,
    val lastTier3NotificationAt: Long = 0L,
    val lastInboxTier3NotificationAt: Long = 0L,
    val lastMoviesTier3NotificationAt: Long = 0L,
    val tier3CategoryBackoffUntil: Set<String> = emptySet(),
    val tier3SwipeStreak: Set<String> = emptySet(),
    val tier3HourlyPostedCounts: List<Int> = List(24) { 0 },
    val tier3HourlyOpenedCounts: List<Int> = List(24) { 0 },
    val tier3CategoryEngagement: Set<String> = emptySet(),
    val assistantPersonalContextEnabled: Boolean = false,
    val cloudPersonalizationConsent: Boolean = true,
    val cloudPersonalizationExplicitlySet: Boolean = false,
    val cloudPersonalizationBannerDismissed: Boolean = false,
    val personalizationBootstrapped: Boolean = false,
    // Account & EI Cloud Sync metadata (optional login; zero-login guest works offline)
    val accountUid: String = "",
    val accountEmail: String = "",
    val accountDisplayName: String = "",
    val accountPhotoUrl: String? = null,
    val lastEiSyncAtMs: Long = 0L,
    val installId: String = ""
) {
    val allowSystemBackup: Boolean get() = includeInBackup
    val isSignedIn: Boolean get() = accountUid.isNotBlank()
    val accountScope: String get() = if (accountUid.isNotBlank()) "account:$accountUid" else "guest"

    fun tier3BackoffUntilMap(): Map<String, Long> =
        tier3CategoryBackoffUntil.mapNotNull { entry ->
            val sep = entry.indexOf(':')
            if (sep <= 0 || sep >= entry.length - 1) return@mapNotNull null
            val key = entry.substring(0, sep)
            val until = entry.substring(sep + 1).toLongOrNull() ?: return@mapNotNull null
            key to until
        }.toMap()

    fun tier3SwipeStreakMap(): Map<String, Int> =
        tier3SwipeStreak.mapNotNull { entry ->
            val sep = entry.indexOf(':')
            if (sep <= 0 || sep >= entry.length - 1) return@mapNotNull null
            val key = entry.substring(0, sep)
            val count = entry.substring(sep + 1).toIntOrNull() ?: return@mapNotNull null
            key to count
        }.toMap()

    fun toHourlyEngagementProfile(): com.laterbox.app.reminders.intelligence.HourlyEngagementProfile =
        com.laterbox.app.reminders.intelligence.HourlyEngagementProfile(
            posted = IntArray(24) { idx -> tier3HourlyPostedCounts.getOrElse(idx) { 0 }.coerceAtLeast(0) },
            opened = IntArray(24) { idx -> tier3HourlyOpenedCounts.getOrElse(idx) { 0 }.coerceAtLeast(0) }
        )

    fun categoryEngagementCounts(categoryName: String): Pair<Int, Int> {
        val prefix = "$categoryName:"
        val entry = tier3CategoryEngagement.firstOrNull { it.startsWith(prefix) } ?: return 0 to 0
        val parts = entry.removePrefix(prefix).split(':')
        if (parts.size != 2) return 0 to 0
        val posted = parts[0].toIntOrNull()?.coerceAtLeast(0) ?: 0
        val opened = parts[1].toIntOrNull()?.coerceAtLeast(0) ?: 0
        return posted to opened
    }

    /** Laplace-smoothed category open rate, or null when no deliveries have been recorded yet. */
    fun categoryOpenRate(categoryName: String): Double? {
        val (posted, opened) = categoryEngagementCounts(categoryName)
        if (posted <= 0) return null
        return (opened.coerceAtMost(posted) + 1.0) / (posted + 2.0)
    }

    fun toSubtitleStyleConfig(): SubtitleStyleConfig = SubtitleStyleConfig(
        useSystemCaptions = subtitleUseSystemCaptions,
        fontSizeSp = subtitleFontSizeSp.coerceIn(12f, 36f),
        textColorArgb = subtitleTextColorArgb,
        backgroundColorArgb = subtitleBackgroundColorArgb,
        backgroundOpacity = subtitleBackgroundOpacity.coerceIn(0f, 1f),
        edgeType = subtitleEdgeType.coerceIn(0, 2)
    )

    fun toSmartReminderSettings(): SmartReminderSettings = SmartReminderSettings(
        enabled = customSmartReminderEnabled,
        morningEvening = MorningEveningConfig(
            enabled = false,
            morningHour = morningHour,
            morningMinute = morningMinute,
            eveningHour = eveningHour,
            eveningMinute = eveningMinute
        ),
        weekendRoundup = WeekendConfig(
            enabled = false,
            hour = weekendRoundupHour,
            minute = weekendRoundupMinute
        ),
        dailyDigest = DailyDigestConfig(
            enabled = false,
            hour = dailyDigestHour,
            minute = dailyDigestMinute,
            weekdaysOnly = dailyDigestWeekdaysOnly
        ),
        custom = CustomScheduleConfig(
            enabled = customSmartReminderEnabled,
            daysOfWeek = customScheduleDays.ifEmpty { setOf(1, 2, 3, 4, 5, 6, 7) },
            hour = customScheduleHour,
            minute = customScheduleMinute
        ),
        persistence = smartReminderPersistence
    )
}

val Context.userDataStore: DataStore<Preferences> by preferencesDataStore(name = "user_preferences")

class UserPreferencesRepository(
    private val context: Context,
    private val dataStore: DataStore<Preferences> = context.userDataStore
) {

    private object PreferencesKeys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AUTO_MARK_AS_READ = booleanPreferencesKey("auto_mark_as_read")
        val DEFAULT_CARD_TAP_ACTION = stringPreferencesKey("default_card_tap_action")
        val INCLUDE_IN_BACKUP = booleanPreferencesKey("include_in_backup")
        val DEFAULT_COLLECTION_ID = longPreferencesKey("default_collection_id")
        val INBOX_VIEW_MODE = stringPreferencesKey("inbox_view_mode")
        val FONT_SIZE_SCALE = stringPreferencesKey("font_size_scale")
        val HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")
        val USER_NAME = stringPreferencesKey("user_name")
        val SMART_REMINDERS_ENABLED = booleanPreferencesKey("smart_reminders_enabled")
        val SCHEDULES_MIGRATED_V2 = booleanPreferencesKey("schedules_migrated_v2")

        // Legacy schedule keys for migration
        val LEGACY_SMART_REMINDER_SCHEDULE = stringPreferencesKey("smart_reminder_schedule")
        val LEGACY_SMART_REMINDER_HOUR = intPreferencesKey("smart_reminder_hour")
        val LEGACY_SMART_REMINDER_MINUTE = intPreferencesKey("smart_reminder_minute")

        // Morning & Evening
        val MORNING_EVENING_ENABLED = booleanPreferencesKey("morning_evening_enabled")
        val MORNING_HOUR = intPreferencesKey("morning_hour")
        val MORNING_MINUTE = intPreferencesKey("morning_minute")
        val EVENING_HOUR = intPreferencesKey("evening_hour")
        val EVENING_MINUTE = intPreferencesKey("evening_minute")

        // Weekend Roundup
        val WEEKEND_ROUNDUP_ENABLED = booleanPreferencesKey("weekend_roundup_enabled")
        val WEEKEND_ROUNDUP_HOUR = intPreferencesKey("weekend_roundup_hour")
        val WEEKEND_ROUNDUP_MINUTE = intPreferencesKey("weekend_roundup_minute")

        // Daily Digest
        val DAILY_DIGEST_ENABLED = booleanPreferencesKey("daily_digest_enabled")
        val DAILY_DIGEST_HOUR = intPreferencesKey("daily_digest_hour")
        val DAILY_DIGEST_MINUTE = intPreferencesKey("daily_digest_minute")
        val DAILY_DIGEST_WEEKDAYS_ONLY = booleanPreferencesKey("daily_digest_weekdays_only")

        // Custom Schedule
        val CUSTOM_SCHEDULE_ENABLED = booleanPreferencesKey("custom_schedule_enabled")
        val CUSTOM_SCHEDULE_DAYS = stringSetPreferencesKey("custom_schedule_days")
        val CUSTOM_SCHEDULE_HOUR = intPreferencesKey("custom_schedule_hour")
        val CUSTOM_SCHEDULE_MINUTE = intPreferencesKey("custom_schedule_minute")

        val SMART_REMINDER_PERSISTENCE = stringPreferencesKey("smart_reminder_persistence")
        val DELIVERED_SLOT_KEYS = stringSetPreferencesKey("delivered_slot_keys")
        val ACCESSIBILITY_CAPTURE_ENABLED = booleanPreferencesKey("accessibility_capture_enabled")
        val CLIPBOARD_SUGGESTION_ENABLED = booleanPreferencesKey("clipboard_suggestion_enabled")
        val RECENT_CLIPBOARD_HISTORY = stringSetPreferencesKey("recent_clipboard_history")
        val EXCLUDED_CAPTURE_PACKAGES = stringSetPreferencesKey("excluded_capture_packages")
        val OVERLAY_X_RATIO = floatPreferencesKey("overlay_x_ratio")
        val OVERLAY_Y_RATIO = floatPreferencesKey("overlay_y_ratio")
        val LAST_UPDATE_CHECK_TIME = longPreferencesKey("last_update_check_time")
        val DISMISSED_UPDATE_VERSION = stringPreferencesKey("dismissed_update_version")
        val DISMISSED_UPDATE_TIMESTAMP = longPreferencesKey("dismissed_update_timestamp")
        val MEDIA_DOWNLOAD_NETWORK_POLICY = stringPreferencesKey("media_download_network_policy")
        val AUTO_INSPECT_MEDIA_ON_SAVE = booleanPreferencesKey("auto_inspect_media_on_save")
        val FAST_ENGINE_ENABLED = booleanPreferencesKey("fast_engine_enabled")
        val YTDLP_VERSION = stringPreferencesKey("ytdlp_version")
        val LAST_YTDLP_UPDATE_CHECK = longPreferencesKey("last_ytdlp_update_check")
        val CUSTOM_EXPORT_DIRECTORY_URI = stringPreferencesKey("custom_export_directory_uri")
        val CUSTOM_EXPORT_DIRECTORY_NAME = stringPreferencesKey("custom_export_directory_name")

        val ASSISTANT_ENABLED = booleanPreferencesKey("assistant_enabled")
        val ASSISTANT_AI_DISCLOSURE_ACCEPTED = booleanPreferencesKey("assistant_ai_disclosure_accepted")
        val AUDIO_TRANSCRIPTION_CONSENT_ACCEPTED = booleanPreferencesKey("audio_transcription_consent_accepted")
        val DEFAULT_NOTIFICATIONS_ENABLED = booleanPreferencesKey("default_notifications_enabled")
        val INBOX_NOTIFICATIONS_ENABLED = booleanPreferencesKey("inbox_notifications_enabled")
        val SMART_NOTIF_EXTRACTION_FAILURE = booleanPreferencesKey("smart_notif_extraction_failure")
        val SMART_NOTIF_DOWNLOAD_FAILURE = booleanPreferencesKey("smart_notif_download_failure")
        val SMART_NOTIF_APP_HEALTH = booleanPreferencesKey("smart_notif_app_health")
        val SMART_NOTIF_SUMMARIES = booleanPreferencesKey("smart_notif_summaries")
        val SMART_NOTIF_TIPS = booleanPreferencesKey("smart_notif_tips")
        val SMART_NOTIF_MOVIES_TV = booleanPreferencesKey("smart_notif_movies_tv")
        val MOVIES_NOTIF_NEW_EPISODES = booleanPreferencesKey("movies_notif_new_episodes")
        val MOVIES_NOTIF_CONTINUE_WATCHING = booleanPreferencesKey("movies_notif_continue_watching")
        val MOVIES_NOTIF_WATCHLIST = booleanPreferencesKey("movies_notif_watchlist")
        val MOVIES_NOTIF_DISCOVERIES = booleanPreferencesKey("movies_notif_discoveries")
        val CUSTOM_SMART_REMINDER_ENABLED = booleanPreferencesKey("custom_smart_reminder_enabled")
        val CUSTOM_SMART_REMINDER_MIGRATED_V1 = booleanPreferencesKey("custom_smart_reminder_migrated_v1")
        val LAST_AUTOMATIC_NOTIFICATION_DOMAIN = stringPreferencesKey("last_automatic_notification_domain")
        val QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val QUIET_HOURS_START_HOUR = intPreferencesKey("quiet_hours_start_hour")
        val QUIET_HOURS_END_HOUR = intPreferencesKey("quiet_hours_end_hour")
        val SHOWN_TIP_IDS = stringSetPreferencesKey("shown_tip_ids")
        val LAST_APP_HEALTH_ALERT_AT = longPreferencesKey("last_app_health_alert_at")
        val LAST_TIP_NOTIFICATION_AT = longPreferencesKey("last_tip_notification_at")
        val LAST_SUMMARY_NOTIFICATION_AT = longPreferencesKey("last_summary_notification_at")
        val LAST_MOVIES_NOTIFICATION_AT = longPreferencesKey("last_movies_notif_at")

        val FIRST_LAUNCH_AT = longPreferencesKey("first_launch_at")
        val FIRST_LINK_SAVED_AT = longPreferencesKey("first_link_saved_at")
        val REMINDERS_DELIVERED_COUNT = intPreferencesKey("reminders_delivered_count")
        val REMINDERS_OPENED_COUNT = intPreferencesKey("reminders_opened_count")
        val READER_OPENS_COUNT = intPreferencesKey("reader_opens_count")
        val SHARE_CAPTURES_COUNT = intPreferencesKey("share_captures_count")
        val QUICK_TILE_CAPTURES_COUNT = intPreferencesKey("quick_tile_captures_count")
        val MANUAL_CAPTURES_COUNT = intPreferencesKey("manual_captures_count")
        val TMDB_API_KEY = stringPreferencesKey("tmdb_api_key")
        val MOVIES_USE_SAMPLE_FIXTURES_ONLY = booleanPreferencesKey("movies_use_sample_fixtures_only")
        val MOVIES_PROVIDER_MODE = stringPreferencesKey("movies_provider_mode")
        val DEBUG_MOVIES_SAMPLE_FIXTURES = booleanPreferencesKey("debug_movies_sample_fixtures")
        val MOVIES_PREFS_MIGRATED_V2 = booleanPreferencesKey("movies_prefs_migrated_v2")
        val MOVIEBOX_API_BASE_URL = stringPreferencesKey("moviebox_api_base_url")
        val MOVIEBOX_API_KEY = stringPreferencesKey("moviebox_api_key")
        val MOVIES_DOUBLE_TAP_SEEK_SECONDS = intPreferencesKey("movies_double_tap_seek_seconds")
        val MOVIES_SWIPE_TO_SEEK_ENABLED = booleanPreferencesKey("movies_swipe_to_seek_enabled")
        val MOVIES_SWIPE_SEEK_SENSITIVITY = floatPreferencesKey("movies_swipe_seek_sensitivity")
        val MOVIES_BRIGHTNESS_GESTURE_ENABLED = booleanPreferencesKey("movies_brightness_gesture_enabled")
        val MOVIES_VOLUME_GESTURE_ENABLED = booleanPreferencesKey("movies_volume_gesture_enabled")
        val MOVIES_AUTOPLAY_NEXT_EPISODE = booleanPreferencesKey("movies_autoplay_next_episode")
        val MOVIES_AUTOPLAY_COUNTDOWN_SECONDS = intPreferencesKey("movies_autoplay_countdown_seconds")
        val MOVIES_SHOW_SKIP_BUTTONS = booleanPreferencesKey("movies_show_skip_buttons")
        val MOVIES_AUTO_SKIP_INTRO = booleanPreferencesKey("movies_auto_skip_intro")
        val MOVIES_AUTO_SKIP_CREDITS = booleanPreferencesKey("movies_auto_skip_credits")
        val MOVIES_DEFAULT_QUALITY_HEIGHT = intPreferencesKey("movies_default_quality_height")
        val MOVIES_TRAILER_MUTED = booleanPreferencesKey("movies_trailer_muted")
        val MOVIES_AMBIENT_MODE_ENABLED = booleanPreferencesKey("movies_ambient_mode_enabled")
        val SUBTITLE_USE_SYSTEM_CAPTIONS = booleanPreferencesKey("subtitle_use_system_captions")
        val SUBTITLE_FONT_SIZE_SP = floatPreferencesKey("subtitle_font_size_sp")
        val SUBTITLE_TEXT_COLOR_ARGB = intPreferencesKey("subtitle_text_color_argb")
        val SUBTITLE_BACKGROUND_COLOR_ARGB = intPreferencesKey("subtitle_background_color_argb")
        val SUBTITLE_BACKGROUND_OPACITY = floatPreferencesKey("subtitle_background_opacity")
        val SUBTITLE_EDGE_TYPE = intPreferencesKey("subtitle_edge_type")
        val GRANTED_ASSISTANT_CATEGORIES = stringSetPreferencesKey("granted_assistant_categories")
        val ALARMS_MIGRATED_V2 = booleanPreferencesKey("alarms_migrated_v2")
        val TIER3_BUDGET_DAY_EPOCH = longPreferencesKey("tier3_budget_day_epoch")
        val TIER3_DAILY_COUNT = intPreferencesKey("tier3_daily_count")
        val TIER3_INBOX_DAILY_COUNT = intPreferencesKey("tier3_inbox_daily_count")
        val TIER3_MOVIES_DAILY_COUNT = intPreferencesKey("tier3_movies_daily_count")
        val LAST_TIER3_NOTIFICATION_AT = longPreferencesKey("last_tier3_notif_at")
        val LAST_INBOX_TIER3_NOTIFICATION_AT = longPreferencesKey("last_inbox_tier3_notif_at")
        val LAST_MOVIES_TIER3_NOTIFICATION_AT = longPreferencesKey("last_movies_tier3_notif_at")
        val TIER3_CATEGORY_BACKOFF_UNTIL = stringSetPreferencesKey("tier3_cat_backoff_until")
        val TIER3_SWIPE_STREAK = stringSetPreferencesKey("tier3_swipe_streak")
        val TIER3_HOURLY_POSTED_COUNTS = stringPreferencesKey("tier3_hourly_posted_counts")
        val TIER3_HOURLY_OPENED_COUNTS = stringPreferencesKey("tier3_hourly_opened_counts")
        val TIER3_CATEGORY_ENGAGEMENT = stringSetPreferencesKey("tier3_category_engagement")
        val TIER3_RECENT_POST_TOKENS = stringPreferencesKey("tier3_recent_post_tokens")
        val TIER3_RECENT_OPEN_TOKENS = stringPreferencesKey("tier3_recent_open_tokens")
        val ASSISTANT_PERSONAL_CONTEXT_ENABLED = booleanPreferencesKey("assistant_personal_context_enabled")
        val CLOUD_PERSONALIZATION_CONSENT = booleanPreferencesKey("cloud_personalization_consent")
        val CLOUD_PERSONALIZATION_EXPLICITLY_SET = booleanPreferencesKey("cloud_personalization_explicitly_set")
        val CLOUD_PERSONALIZATION_BANNER_DISMISSED = booleanPreferencesKey("cloud_personalization_banner_dismissed")
        val PERSONALIZATION_BOOTSTRAPPED = booleanPreferencesKey("personalization_bootstrapped")
        val ACCOUNT_UID = stringPreferencesKey("account_uid")
        val ACCOUNT_EMAIL = stringPreferencesKey("account_email")
        val ACCOUNT_DISPLAY_NAME = stringPreferencesKey("account_display_name")
        val ACCOUNT_PHOTO_URL = stringPreferencesKey("account_photo_url")
        val LAST_EI_SYNC_AT_MS = longPreferencesKey("last_ei_sync_at_ms")
        val EI_INSTALL_ID = stringPreferencesKey("ei_install_id")
    }

    @Volatile
    private var cachedParsedPreferences: Pair<Preferences, UserPreferences>? = null

    val userPreferencesFlow: Flow<UserPreferences> = dataStore.data
        .catch { cause ->
            if (cause is java.io.IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw cause
            }
        }
        .map { preferences ->
        val cached = cachedParsedPreferences
        if (cached != null && cached.first == preferences) {
            return@map cached.second
        }
        val themeModeStr = preferences[PreferencesKeys.THEME_MODE] ?: ThemeMode.SYSTEM.name
        val themeMode = try {
            ThemeMode.valueOf(themeModeStr)
        } catch (_: Exception) {
            ThemeMode.SYSTEM
        }

        val autoMarkAsRead = preferences[PreferencesKeys.AUTO_MARK_AS_READ] ?: true
        val cardTapStr = preferences[PreferencesKeys.DEFAULT_CARD_TAP_ACTION] ?: CardTapAction.DETAIL_HUB.name
        val defaultCardTapAction = try {
            CardTapAction.valueOf(cardTapStr)
        } catch (_: Exception) {
            CardTapAction.DETAIL_HUB
        }
        val includeInBackup = preferences[PreferencesKeys.INCLUDE_IN_BACKUP] ?: true
        val defaultCollectionId = preferences[PreferencesKeys.DEFAULT_COLLECTION_ID]

        val viewModeStr = preferences[PreferencesKeys.INBOX_VIEW_MODE] ?: InboxViewMode.HERO.name
        val inboxViewMode = try {
            InboxViewMode.valueOf(viewModeStr)
        } catch (_: Exception) {
            InboxViewMode.HERO
        }

        val fontScaleStr = preferences[PreferencesKeys.FONT_SIZE_SCALE] ?: FontSizeScale.SYSTEM.name
        val fontSizeScale = try {
            FontSizeScale.valueOf(fontScaleStr)
        } catch (_: Exception) {
            FontSizeScale.SYSTEM
        }

        val hasCompletedOnboarding = preferences[PreferencesKeys.HAS_COMPLETED_ONBOARDING] ?: false
        val userName = preferences[PreferencesKeys.USER_NAME] ?: ""
        val smartRemindersEnabled = preferences[PreferencesKeys.SMART_REMINDERS_ENABLED] ?: true

        // Schedule migration logic
        val isMigrated = preferences[PreferencesKeys.SCHEDULES_MIGRATED_V2] ?: false
        val legacySchedule = preferences[PreferencesKeys.LEGACY_SMART_REMINDER_SCHEDULE]
        val legacyHour = preferences[PreferencesKeys.LEGACY_SMART_REMINDER_HOUR] ?: 20
        val legacyMinute = preferences[PreferencesKeys.LEGACY_SMART_REMINDER_MINUTE] ?: 0

        val morningEveningEnabled: Boolean
        val weekendRoundupEnabled: Boolean
        val dailyDigestEnabled: Boolean
        val dailyDigestHour: Int
        val dailyDigestMinute: Int

        if (!isMigrated && legacySchedule != null) {
            when (legacySchedule) {
                "TWICE_DAILY" -> {
                    morningEveningEnabled = true
                    weekendRoundupEnabled = false
                    dailyDigestEnabled = false
                    dailyDigestHour = legacyHour
                    dailyDigestMinute = legacyMinute
                }
                "WEEKEND_ROUNDUP" -> {
                    morningEveningEnabled = false
                    weekendRoundupEnabled = true
                    dailyDigestEnabled = false
                    dailyDigestHour = legacyHour
                    dailyDigestMinute = legacyMinute
                }
                else -> {
                    morningEveningEnabled = false
                    weekendRoundupEnabled = false
                    dailyDigestEnabled = true
                    dailyDigestHour = legacyHour
                    dailyDigestMinute = legacyMinute
                }
            }
        } else {
            morningEveningEnabled = preferences[PreferencesKeys.MORNING_EVENING_ENABLED] ?: false
            weekendRoundupEnabled = preferences[PreferencesKeys.WEEKEND_ROUNDUP_ENABLED] ?: false
            dailyDigestEnabled = preferences[PreferencesKeys.DAILY_DIGEST_ENABLED] ?: true
            dailyDigestHour = preferences[PreferencesKeys.DAILY_DIGEST_HOUR] ?: 20
            dailyDigestMinute = preferences[PreferencesKeys.DAILY_DIGEST_MINUTE] ?: 0
        }

        val morningHour = preferences[PreferencesKeys.MORNING_HOUR] ?: 9
        val morningMinute = preferences[PreferencesKeys.MORNING_MINUTE] ?: 0
        val eveningHour = preferences[PreferencesKeys.EVENING_HOUR] ?: 20
        val eveningMinute = preferences[PreferencesKeys.EVENING_MINUTE] ?: 0

        val weekendRoundupHour = preferences[PreferencesKeys.WEEKEND_ROUNDUP_HOUR] ?: 10
        val weekendRoundupMinute = preferences[PreferencesKeys.WEEKEND_ROUNDUP_MINUTE] ?: 0

        val dailyDigestWeekdaysOnly = preferences[PreferencesKeys.DAILY_DIGEST_WEEKDAYS_ONLY] ?: false

        val customScheduleEnabled = preferences[PreferencesKeys.CUSTOM_SCHEDULE_ENABLED] ?: false
        val customDaysRaw = preferences[PreferencesKeys.CUSTOM_SCHEDULE_DAYS] ?: setOf("1", "2", "3", "4", "5")
        val customScheduleDays = customDaysRaw.mapNotNull { it.toIntOrNull() }.toSet()
        val customScheduleHour = preferences[PreferencesKeys.CUSTOM_SCHEDULE_HOUR] ?: 12
        val customScheduleMinute = preferences[PreferencesKeys.CUSTOM_SCHEDULE_MINUTE] ?: 0

        val persistenceStr = preferences[PreferencesKeys.SMART_REMINDER_PERSISTENCE] ?: SmartReminderPersistence.TWICE.name
        val smartReminderPersistence = try {
            SmartReminderPersistence.valueOf(persistenceStr)
        } catch (_: Exception) {
            SmartReminderPersistence.TWICE
        }

        val deliveredSlotKeys = preferences[PreferencesKeys.DELIVERED_SLOT_KEYS] ?: emptySet()

        val accessibilityCaptureEnabled = preferences[PreferencesKeys.ACCESSIBILITY_CAPTURE_ENABLED] ?: false
        val clipboardSuggestionEnabled = preferences[PreferencesKeys.CLIPBOARD_SUGGESTION_ENABLED] ?: true
        val recentClipboardHistory = preferences[PreferencesKeys.RECENT_CLIPBOARD_HISTORY] ?: emptySet()
        val excludedCapturePackages = preferences[PreferencesKeys.EXCLUDED_CAPTURE_PACKAGES] ?: emptySet()
        val overlayXRatio = preferences[PreferencesKeys.OVERLAY_X_RATIO] ?: 0.5f
        val overlayYRatio = preferences[PreferencesKeys.OVERLAY_Y_RATIO] ?: 0.82f
        val lastUpdateCheckTime = preferences[PreferencesKeys.LAST_UPDATE_CHECK_TIME] ?: 0L
        val dismissedUpdateVersion = preferences[PreferencesKeys.DISMISSED_UPDATE_VERSION] ?: ""
        val dismissedUpdateTimestamp = preferences[PreferencesKeys.DISMISSED_UPDATE_TIMESTAMP] ?: 0L
        val mediaPolicyStr = preferences[PreferencesKeys.MEDIA_DOWNLOAD_NETWORK_POLICY] ?: MediaDownloadNetworkPolicy.WIFI_OVER_20MB.name
        val mediaDownloadNetworkPolicy = try {
            MediaDownloadNetworkPolicy.valueOf(mediaPolicyStr)
        } catch (_: Exception) {
            MediaDownloadNetworkPolicy.WIFI_OVER_20MB
        }
        val autoInspectMediaOnSave = preferences[PreferencesKeys.AUTO_INSPECT_MEDIA_ON_SAVE] ?: true
        val fastEngineEnabled = preferences[PreferencesKeys.FAST_ENGINE_ENABLED] ?: true
        val ytDlpVersion = preferences[PreferencesKeys.YTDLP_VERSION] ?: ""
        val lastYtDlpUpdateCheck = preferences[PreferencesKeys.LAST_YTDLP_UPDATE_CHECK] ?: 0L

        val debugSampleFixturesOnly = com.laterbox.app.BuildConfig.DEBUG &&
            (preferences[PreferencesKeys.DEBUG_MOVIES_SAMPLE_FIXTURES] ?: false)
        val movieBoxApiBaseUrl = MovieBoxEndpointConfig.normalizeBaseUrl(
            preferences[PreferencesKeys.MOVIEBOX_API_BASE_URL] ?: ""
        )

        val customSmartReminderMigratedV1 = preferences[PreferencesKeys.CUSTOM_SMART_REMINDER_MIGRATED_V1] ?: false
        val derivedCustomReminderEnabled = if (customSmartReminderMigratedV1) {
            preferences[PreferencesKeys.CUSTOM_SMART_REMINDER_ENABLED] ?: false
        } else {
            val hasExplicitCustomKey = preferences.contains(PreferencesKeys.CUSTOM_SMART_REMINDER_ENABLED)
            if (hasExplicitCustomKey) {
                preferences[PreferencesKeys.CUSTOM_SMART_REMINDER_ENABLED] ?: false
            } else {
                smartRemindersEnabled && (customScheduleEnabled || dailyDigestEnabled || morningEveningEnabled || weekendRoundupEnabled)
            }
        }
        val derivedCustomDays = if (customSmartReminderMigratedV1 || preferences.contains(PreferencesKeys.CUSTOM_SCHEDULE_DAYS)) {
            customScheduleDays.ifEmpty { setOf(1, 2, 3, 4, 5, 6, 7) }
        } else when {
            customScheduleEnabled -> customScheduleDays.ifEmpty { setOf(1, 2, 3, 4, 5, 6, 7) }
            dailyDigestEnabled && dailyDigestWeekdaysOnly -> setOf(1, 2, 3, 4, 5)
            weekendRoundupEnabled && !dailyDigestEnabled && !morningEveningEnabled -> setOf(6, 7)
            else -> setOf(1, 2, 3, 4, 5, 6, 7)
        }
        val derivedCustomHour = if (customSmartReminderMigratedV1 || preferences.contains(PreferencesKeys.CUSTOM_SCHEDULE_HOUR)) {
            customScheduleHour
        } else when {
            customScheduleEnabled -> customScheduleHour
            dailyDigestEnabled -> dailyDigestHour
            morningEveningEnabled -> morningHour
            weekendRoundupEnabled -> weekendRoundupHour
            else -> 20
        }
        val derivedCustomMinute = if (customSmartReminderMigratedV1 || preferences.contains(PreferencesKeys.CUSTOM_SCHEDULE_MINUTE)) {
            customScheduleMinute
        } else when {
            customScheduleEnabled -> customScheduleMinute
            dailyDigestEnabled -> dailyDigestMinute
            morningEveningEnabled -> morningMinute
            weekendRoundupEnabled -> weekendRoundupMinute
            else -> 0
        }

        UserPreferences(
            themeMode = themeMode,
            autoMarkAsRead = autoMarkAsRead,
            defaultCardTapAction = defaultCardTapAction,
            includeInBackup = includeInBackup,
            defaultCollectionId = defaultCollectionId,
            inboxViewMode = inboxViewMode,
            fontSizeScale = fontSizeScale,
            hasCompletedOnboarding = hasCompletedOnboarding,
            userName = userName,
            smartRemindersEnabled = smartRemindersEnabled,
            morningEveningEnabled = morningEveningEnabled,
            morningHour = morningHour,
            morningMinute = morningMinute,
            eveningHour = eveningHour,
            eveningMinute = eveningMinute,
            weekendRoundupEnabled = weekendRoundupEnabled,
            weekendRoundupHour = weekendRoundupHour,
            weekendRoundupMinute = weekendRoundupMinute,
            dailyDigestEnabled = dailyDigestEnabled,
            dailyDigestHour = dailyDigestHour,
            dailyDigestMinute = dailyDigestMinute,
            dailyDigestWeekdaysOnly = dailyDigestWeekdaysOnly,
            customScheduleEnabled = customScheduleEnabled,
            customScheduleDays = derivedCustomDays,
            customScheduleHour = derivedCustomHour,
            customScheduleMinute = derivedCustomMinute,
            smartReminderPersistence = smartReminderPersistence,
            deliveredSlotKeys = deliveredSlotKeys,
            accessibilityCaptureEnabled = accessibilityCaptureEnabled,
            clipboardSuggestionEnabled = clipboardSuggestionEnabled,
            recentClipboardHistory = recentClipboardHistory,
            excludedCapturePackages = excludedCapturePackages,
            overlayXRatio = overlayXRatio,
            overlayYRatio = overlayYRatio,
            lastUpdateCheckTime = lastUpdateCheckTime,
            dismissedUpdateVersion = dismissedUpdateVersion,
            dismissedUpdateTimestamp = dismissedUpdateTimestamp,
            mediaDownloadNetworkPolicy = mediaDownloadNetworkPolicy,
            autoInspectMediaOnSave = autoInspectMediaOnSave,
            fastEngineEnabled = fastEngineEnabled,
            ytDlpVersion = ytDlpVersion,
            lastYtDlpUpdateCheck = lastYtDlpUpdateCheck,
            customExportDirectoryUri = preferences[PreferencesKeys.CUSTOM_EXPORT_DIRECTORY_URI],
            customExportDirectoryName = preferences[PreferencesKeys.CUSTOM_EXPORT_DIRECTORY_NAME],
            assistantEnabled = preferences[PreferencesKeys.ASSISTANT_ENABLED] ?: true,
            assistantAiDisclosureAccepted = preferences[PreferencesKeys.ASSISTANT_AI_DISCLOSURE_ACCEPTED] ?: false,
            audioTranscriptionConsentAccepted = preferences[PreferencesKeys.AUDIO_TRANSCRIPTION_CONSENT_ACCEPTED] ?: false,
            defaultNotificationsEnabled = preferences[PreferencesKeys.DEFAULT_NOTIFICATIONS_ENABLED] ?: true,
            inboxNotificationsEnabled = preferences[PreferencesKeys.INBOX_NOTIFICATIONS_ENABLED] ?: true,
            smartNotificationsExtractionFailure = preferences[PreferencesKeys.SMART_NOTIF_EXTRACTION_FAILURE] ?: true,
            smartNotificationsDownloadFailure = preferences[PreferencesKeys.SMART_NOTIF_DOWNLOAD_FAILURE] ?: true,
            smartNotificationsAppHealth = preferences[PreferencesKeys.SMART_NOTIF_APP_HEALTH] ?: true,
            smartNotificationsSummaries = preferences[PreferencesKeys.SMART_NOTIF_SUMMARIES] ?: true,
            smartNotificationsTips = preferences[PreferencesKeys.SMART_NOTIF_TIPS] ?: false,
            smartNotificationsMoviesTv = preferences[PreferencesKeys.SMART_NOTIF_MOVIES_TV] ?: true,
            moviesNotificationsNewEpisodes = preferences[PreferencesKeys.MOVIES_NOTIF_NEW_EPISODES] ?: true,
            moviesNotificationsContinueWatching = preferences[PreferencesKeys.MOVIES_NOTIF_CONTINUE_WATCHING] ?: true,
            moviesNotificationsWatchlist = preferences[PreferencesKeys.MOVIES_NOTIF_WATCHLIST] ?: true,
            moviesNotificationsDiscoveries = preferences[PreferencesKeys.MOVIES_NOTIF_DISCOVERIES] ?: true,
            customSmartReminderEnabled = derivedCustomReminderEnabled,
            customSmartReminderMigratedV1 = customSmartReminderMigratedV1,
            lastAutomaticNotificationDomain = preferences[PreferencesKeys.LAST_AUTOMATIC_NOTIFICATION_DOMAIN] ?: "",
            quietHoursEnabled = preferences[PreferencesKeys.QUIET_HOURS_ENABLED] ?: true,
            quietHoursStartHour = (preferences[PreferencesKeys.QUIET_HOURS_START_HOUR] ?: 22).coerceIn(0, 23),
            quietHoursEndHour = (preferences[PreferencesKeys.QUIET_HOURS_END_HOUR] ?: 8).coerceIn(0, 23),
            shownTipIds = preferences[PreferencesKeys.SHOWN_TIP_IDS] ?: emptySet(),
            lastAppHealthAlertAt = preferences[PreferencesKeys.LAST_APP_HEALTH_ALERT_AT] ?: 0L,
            lastTipNotificationAt = preferences[PreferencesKeys.LAST_TIP_NOTIFICATION_AT] ?: 0L,
            lastSummaryNotificationAt = preferences[PreferencesKeys.LAST_SUMMARY_NOTIFICATION_AT] ?: 0L,
            lastMoviesNotificationAt = preferences[PreferencesKeys.LAST_MOVIES_NOTIFICATION_AT] ?: 0L,
            firstLaunchAt = preferences[PreferencesKeys.FIRST_LAUNCH_AT] ?: 0L,
            firstLinkSavedAt = preferences[PreferencesKeys.FIRST_LINK_SAVED_AT] ?: 0L,
            remindersDeliveredCount = preferences[PreferencesKeys.REMINDERS_DELIVERED_COUNT] ?: 0,
            remindersOpenedCount = preferences[PreferencesKeys.REMINDERS_OPENED_COUNT] ?: 0,
            readerOpensCount = preferences[PreferencesKeys.READER_OPENS_COUNT] ?: 0,
            shareCapturesCount = preferences[PreferencesKeys.SHARE_CAPTURES_COUNT] ?: 0,
            quickTileCapturesCount = preferences[PreferencesKeys.QUICK_TILE_CAPTURES_COUNT] ?: 0,
            manualCapturesCount = preferences[PreferencesKeys.MANUAL_CAPTURES_COUNT] ?: 0,
            tmdbApiKey = preferences[PreferencesKeys.TMDB_API_KEY] ?: "",
            moviesUseSampleFixturesOnly = debugSampleFixturesOnly,
            movieBoxApiBaseUrl = movieBoxApiBaseUrl,
            moviesDoubleTapSeekSeconds = (preferences[PreferencesKeys.MOVIES_DOUBLE_TAP_SEEK_SECONDS] ?: 10).coerceIn(5, 60),
            moviesSwipeToSeekEnabled = preferences[PreferencesKeys.MOVIES_SWIPE_TO_SEEK_ENABLED] ?: true,
            moviesSwipeSeekSensitivity = (preferences[PreferencesKeys.MOVIES_SWIPE_SEEK_SENSITIVITY] ?: 1.0f).coerceIn(0.25f, 2.0f),
            moviesBrightnessGestureEnabled = preferences[PreferencesKeys.MOVIES_BRIGHTNESS_GESTURE_ENABLED] ?: true,
            moviesVolumeGestureEnabled = preferences[PreferencesKeys.MOVIES_VOLUME_GESTURE_ENABLED] ?: true,
            moviesAutoplayNextEpisode = preferences[PreferencesKeys.MOVIES_AUTOPLAY_NEXT_EPISODE] ?: true,
            moviesAutoplayCountdownSeconds = (preferences[PreferencesKeys.MOVIES_AUTOPLAY_COUNTDOWN_SECONDS] ?: 10).coerceIn(3, 30),
            moviesShowSkipButtons = preferences[PreferencesKeys.MOVIES_SHOW_SKIP_BUTTONS] ?: true,
            moviesAutoSkipIntro = preferences[PreferencesKeys.MOVIES_AUTO_SKIP_INTRO] ?: false,
            moviesAutoSkipCredits = preferences[PreferencesKeys.MOVIES_AUTO_SKIP_CREDITS] ?: false,
            moviesDefaultQualityHeight = (preferences[PreferencesKeys.MOVIES_DEFAULT_QUALITY_HEIGHT] ?: 720).coerceIn(240, 2160),
            moviesTrailerMuted = preferences[PreferencesKeys.MOVIES_TRAILER_MUTED] ?: false,
            moviesAmbientModeEnabled = preferences[PreferencesKeys.MOVIES_AMBIENT_MODE_ENABLED] ?: false,
            subtitleUseSystemCaptions = preferences[PreferencesKeys.SUBTITLE_USE_SYSTEM_CAPTIONS] ?: false,
            subtitleFontSizeSp = (preferences[PreferencesKeys.SUBTITLE_FONT_SIZE_SP] ?: 20f).coerceIn(12f, 36f),
            subtitleTextColorArgb = preferences[PreferencesKeys.SUBTITLE_TEXT_COLOR_ARGB] ?: 0xFFFFFFFF.toInt(),
            subtitleBackgroundColorArgb = preferences[PreferencesKeys.SUBTITLE_BACKGROUND_COLOR_ARGB] ?: 0xFF000000.toInt(),
            subtitleBackgroundOpacity = (preferences[PreferencesKeys.SUBTITLE_BACKGROUND_OPACITY] ?: 0.67f).coerceIn(0f, 1f),
            subtitleEdgeType = (preferences[PreferencesKeys.SUBTITLE_EDGE_TYPE] ?: 2).coerceIn(0, 2),
            grantedAssistantActionCategories = preferences[PreferencesKeys.GRANTED_ASSISTANT_CATEGORIES] ?: emptySet(),
            alarmsMigratedV2 = preferences[PreferencesKeys.ALARMS_MIGRATED_V2] ?: false,
            tier3BudgetDayEpoch = preferences[PreferencesKeys.TIER3_BUDGET_DAY_EPOCH] ?: 0L,
            tier3DailyCount = (preferences[PreferencesKeys.TIER3_DAILY_COUNT] ?: 0).coerceAtLeast(0),
            tier3InboxDailyCount = (preferences[PreferencesKeys.TIER3_INBOX_DAILY_COUNT] ?: 0).coerceAtLeast(0),
            tier3MoviesDailyCount = (preferences[PreferencesKeys.TIER3_MOVIES_DAILY_COUNT] ?: 0).coerceAtLeast(0),
            lastTier3NotificationAt = preferences[PreferencesKeys.LAST_TIER3_NOTIFICATION_AT] ?: 0L,
            lastInboxTier3NotificationAt = preferences[PreferencesKeys.LAST_INBOX_TIER3_NOTIFICATION_AT] ?: 0L,
            lastMoviesTier3NotificationAt = preferences[PreferencesKeys.LAST_MOVIES_TIER3_NOTIFICATION_AT] ?: 0L,
            tier3CategoryBackoffUntil = preferences[PreferencesKeys.TIER3_CATEGORY_BACKOFF_UNTIL] ?: emptySet(),
            tier3SwipeStreak = preferences[PreferencesKeys.TIER3_SWIPE_STREAK] ?: emptySet(),
            tier3HourlyPostedCounts = parseHourlyCounts(preferences[PreferencesKeys.TIER3_HOURLY_POSTED_COUNTS]),
            tier3HourlyOpenedCounts = parseHourlyCounts(preferences[PreferencesKeys.TIER3_HOURLY_OPENED_COUNTS]),
            tier3CategoryEngagement = preferences[PreferencesKeys.TIER3_CATEGORY_ENGAGEMENT] ?: emptySet(),
            assistantPersonalContextEnabled = preferences[PreferencesKeys.ASSISTANT_PERSONAL_CONTEXT_ENABLED] ?: false,
            cloudPersonalizationConsent = preferences[PreferencesKeys.CLOUD_PERSONALIZATION_CONSENT] ?: true,
            cloudPersonalizationExplicitlySet = preferences[PreferencesKeys.CLOUD_PERSONALIZATION_EXPLICITLY_SET] ?: false,
            cloudPersonalizationBannerDismissed = preferences[PreferencesKeys.CLOUD_PERSONALIZATION_BANNER_DISMISSED] ?: false,
            personalizationBootstrapped = preferences[PreferencesKeys.PERSONALIZATION_BOOTSTRAPPED] ?: false,
            accountUid = preferences[PreferencesKeys.ACCOUNT_UID] ?: "",
            accountEmail = preferences[PreferencesKeys.ACCOUNT_EMAIL] ?: "",
            accountDisplayName = preferences[PreferencesKeys.ACCOUNT_DISPLAY_NAME] ?: "",
            accountPhotoUrl = preferences[PreferencesKeys.ACCOUNT_PHOTO_URL]?.takeIf { it.isNotBlank() },
            lastEiSyncAtMs = preferences[PreferencesKeys.LAST_EI_SYNC_AT_MS] ?: 0L,
            installId = preferences[PreferencesKeys.EI_INSTALL_ID] ?: ""
        ).also { parsed ->
            cachedParsedPreferences = preferences to parsed
        }
    }.distinctUntilChanged()

    val userPreferences: Flow<UserPreferences>
        get() = userPreferencesFlow

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.THEME_MODE] = mode.name
        }
    }

    suspend fun setAutoMarkAsRead(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_MARK_AS_READ] = enabled
        }
    }

    suspend fun setDefaultCardTapAction(action: CardTapAction) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_CARD_TAP_ACTION] = action.name
        }
    }

    suspend fun setIncludeInBackup(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.INCLUDE_IN_BACKUP] = enabled
        }
    }

    suspend fun setAllowSystemBackup(enabled: Boolean) = setIncludeInBackup(enabled)

    suspend fun setDefaultCollectionId(collectionId: Long?) {
        dataStore.edit { preferences ->
            if (collectionId != null) {
                preferences[PreferencesKeys.DEFAULT_COLLECTION_ID] = collectionId
            } else {
                preferences.remove(PreferencesKeys.DEFAULT_COLLECTION_ID)
            }
        }
    }

    suspend fun setInboxViewMode(mode: InboxViewMode) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.INBOX_VIEW_MODE] = mode.name
        }
    }

    suspend fun setFontSizeScale(scale: FontSizeScale) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.FONT_SIZE_SCALE] = scale.name
        }
    }

    suspend fun setHasCompletedOnboarding(completed: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.HAS_COMPLETED_ONBOARDING] = completed
        }
    }

    suspend fun setUserName(name: String) {
        dataStore.edit { preferences ->
            val trimmed = name.trim().take(50)
            if (trimmed.isNotBlank()) {
                preferences[PreferencesKeys.USER_NAME] = trimmed
            } else {
                preferences.remove(PreferencesKeys.USER_NAME)
            }
        }
    }

    suspend fun setLocalProfilePhotoUri(uri: String?) {
        val clean = uri?.trim()?.takeIf { it.isNotBlank() }
        dataStore.edit { preferences ->
            if (clean != null) {
                preferences[PreferencesKeys.ACCOUNT_PHOTO_URL] = clean
            } else {
                preferences.remove(PreferencesKeys.ACCOUNT_PHOTO_URL)
            }
        }
    }

    suspend fun setSmartRemindersEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SMART_REMINDERS_ENABLED] = enabled
        }
    }

    suspend fun setMorningEveningEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MORNING_EVENING_ENABLED] = enabled
            preferences[PreferencesKeys.SCHEDULES_MIGRATED_V2] = true
        }
    }

    suspend fun setMorningTime(hour: Int, minute: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MORNING_HOUR] = hour
            preferences[PreferencesKeys.MORNING_MINUTE] = minute
        }
    }

    suspend fun setEveningTime(hour: Int, minute: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.EVENING_HOUR] = hour
            preferences[PreferencesKeys.EVENING_MINUTE] = minute
        }
    }

    suspend fun setWeekendRoundupEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.WEEKEND_ROUNDUP_ENABLED] = enabled
            preferences[PreferencesKeys.SCHEDULES_MIGRATED_V2] = true
        }
    }

    suspend fun setWeekendRoundupTime(hour: Int, minute: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.WEEKEND_ROUNDUP_HOUR] = hour
            preferences[PreferencesKeys.WEEKEND_ROUNDUP_MINUTE] = minute
        }
    }

    suspend fun setDailyDigestEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.DAILY_DIGEST_ENABLED] = enabled
            preferences[PreferencesKeys.SCHEDULES_MIGRATED_V2] = true
        }
    }

    suspend fun setDailyDigestTime(hour: Int, minute: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.DAILY_DIGEST_HOUR] = hour
            preferences[PreferencesKeys.DAILY_DIGEST_MINUTE] = minute
        }
    }

    suspend fun setDailyDigestWeekdaysOnly(weekdaysOnly: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.DAILY_DIGEST_WEEKDAYS_ONLY] = weekdaysOnly
        }
    }

    suspend fun setCustomScheduleEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CUSTOM_SCHEDULE_ENABLED] = enabled
            preferences[PreferencesKeys.SCHEDULES_MIGRATED_V2] = true
        }
    }

    suspend fun setCustomScheduleDays(days: Set<Int>) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CUSTOM_SCHEDULE_DAYS] = days.map { it.toString() }.toSet()
        }
    }

    suspend fun setCustomScheduleTime(hour: Int, minute: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CUSTOM_SCHEDULE_HOUR] = hour
            preferences[PreferencesKeys.CUSTOM_SCHEDULE_MINUTE] = minute
        }
    }

    suspend fun setSmartReminderPersistence(persistence: SmartReminderPersistence) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SMART_REMINDER_PERSISTENCE] = persistence.name
        }
    }

    suspend fun recordDeliveredSlot(slotKey: String) {
        dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.DELIVERED_SLOT_KEYS] ?: emptySet()
            // Keep at most 60 recent slot keys to prevent unbounded growth
            val updated = (current + slotKey).toList().takeLast(60).toSet()
            preferences[PreferencesKeys.DELIVERED_SLOT_KEYS] = updated
        }
    }

    suspend fun setAccessibilityCaptureEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.ACCESSIBILITY_CAPTURE_ENABLED] = enabled
        }
    }

    suspend fun setClipboardSuggestionEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CLIPBOARD_SUGGESTION_ENABLED] = enabled
        }
    }

    suspend fun recordHandledClipboardHash(hash: String, nowMs: Long = System.currentTimeMillis()) {
        dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.RECENT_CLIPBOARD_HISTORY] ?: emptySet()
            val retentionMs = 7L * 24 * 60 * 60 * 1000L // 7-day retention
            val cutoff = nowMs - retentionMs

            val valid = current.mapNotNull { entry ->
                val parts = entry.split(":")
                if (parts.size == 2) {
                    val entryHash = parts[0]
                    val entryTime = parts[1].toLongOrNull() ?: 0L
                    if (entryTime >= cutoff && entryHash != hash) entryHash to entryTime else null
                } else null
            }.sortedBy { it.second }

            val updatedList = (valid.map { "${it.first}:${it.second}" } + "$hash:$nowMs").takeLast(25)
            preferences[PreferencesKeys.RECENT_CLIPBOARD_HISTORY] = updatedList.toSet()
        }
    }

    suspend fun setExcludedCapturePackages(packages: Set<String>) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.EXCLUDED_CAPTURE_PACKAGES] = packages
        }
    }

    suspend fun toggleExcludedCapturePackage(packageName: String) {
        dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.EXCLUDED_CAPTURE_PACKAGES] ?: emptySet()
            val updated = if (current.contains(packageName)) current - packageName else current + packageName
            preferences[PreferencesKeys.EXCLUDED_CAPTURE_PACKAGES] = updated
        }
    }

    suspend fun setOverlayPosition(xRatio: Float, yRatio: Float) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.OVERLAY_X_RATIO] = xRatio.coerceIn(0f, 1f)
            preferences[PreferencesKeys.OVERLAY_Y_RATIO] = yRatio.coerceIn(0f, 1f)
        }
    }

    suspend fun recordUpdateCheck(timestamp: Long = System.currentTimeMillis()) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.LAST_UPDATE_CHECK_TIME] = timestamp
        }
    }

    suspend fun dismissUpdate(version: String, timestamp: Long = System.currentTimeMillis()) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.DISMISSED_UPDATE_VERSION] = version
            preferences[PreferencesKeys.DISMISSED_UPDATE_TIMESTAMP] = timestamp
        }
    }

    suspend fun setMediaDownloadNetworkPolicy(policy: MediaDownloadNetworkPolicy) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MEDIA_DOWNLOAD_NETWORK_POLICY] = policy.name
        }
    }

    suspend fun setAutoInspectMediaOnSave(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUTO_INSPECT_MEDIA_ON_SAVE] = enabled
        }
    }

    suspend fun setFastEngineEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.FAST_ENGINE_ENABLED] = enabled
        }
    }

    suspend fun recordYtDlpUpdate(version: String, timestamp: Long = System.currentTimeMillis()) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.YTDLP_VERSION] = version
            preferences[PreferencesKeys.LAST_YTDLP_UPDATE_CHECK] = timestamp
        }
    }

    suspend fun setCustomExportDirectory(uriString: String?, displayName: String?) {
        dataStore.edit { preferences ->
            if (uriString != null) {
                preferences[PreferencesKeys.CUSTOM_EXPORT_DIRECTORY_URI] = uriString
            } else {
                preferences.remove(PreferencesKeys.CUSTOM_EXPORT_DIRECTORY_URI)
            }
            if (displayName != null) {
                preferences[PreferencesKeys.CUSTOM_EXPORT_DIRECTORY_NAME] = displayName
            } else {
                preferences.remove(PreferencesKeys.CUSTOM_EXPORT_DIRECTORY_NAME)
            }
        }
    }

    suspend fun clearCustomExportDirectory() {
        dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.CUSTOM_EXPORT_DIRECTORY_URI)
            preferences.remove(PreferencesKeys.CUSTOM_EXPORT_DIRECTORY_NAME)
        }
    }

    suspend fun setAssistantEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.ASSISTANT_ENABLED] = enabled
        }
    }

    suspend fun setAssistantAiDisclosureAccepted(accepted: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.ASSISTANT_AI_DISCLOSURE_ACCEPTED] = accepted
        }
    }

    suspend fun setAudioTranscriptionConsentAccepted(accepted: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.AUDIO_TRANSCRIPTION_CONSENT_ACCEPTED] = accepted
        }
    }

    suspend fun setSmartNotificationsExtractionFailure(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SMART_NOTIF_EXTRACTION_FAILURE] = enabled
        }
    }

    suspend fun setSmartNotificationsDownloadFailure(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SMART_NOTIF_DOWNLOAD_FAILURE] = enabled
        }
    }

    suspend fun setSmartNotificationsAppHealth(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SMART_NOTIF_APP_HEALTH] = enabled
        }
    }

    suspend fun setSmartNotificationsSummaries(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SMART_NOTIF_SUMMARIES] = enabled
        }
    }

    suspend fun setSmartNotificationsTips(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SMART_NOTIF_TIPS] = enabled
        }
    }

    suspend fun setSmartNotificationsMoviesTv(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SMART_NOTIF_MOVIES_TV] = enabled
        }
    }

    suspend fun setDefaultNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.DEFAULT_NOTIFICATIONS_ENABLED] = enabled
        }
    }

    suspend fun setInboxNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.INBOX_NOTIFICATIONS_ENABLED] = enabled
        }
    }

    suspend fun setMoviesNotificationsNewEpisodes(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_NOTIF_NEW_EPISODES] = enabled
        }
    }

    suspend fun setMoviesNotificationsContinueWatching(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_NOTIF_CONTINUE_WATCHING] = enabled
        }
    }

    suspend fun setMoviesNotificationsWatchlist(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_NOTIF_WATCHLIST] = enabled
        }
    }

    suspend fun setMoviesNotificationsDiscoveries(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_NOTIF_DISCOVERIES] = enabled
        }
    }

    suspend fun setCustomSmartReminderEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CUSTOM_SMART_REMINDER_ENABLED] = enabled
            preferences[PreferencesKeys.CUSTOM_SMART_REMINDER_MIGRATED_V1] = true
        }
    }

    suspend fun setLastAutomaticNotificationDomain(domain: String) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.LAST_AUTOMATIC_NOTIFICATION_DOMAIN] = domain
        }
    }

    suspend fun migrateCustomSmartReminderIfNeeded(): Boolean {
        val current = userPreferencesFlow.first()
        if (current.customSmartReminderMigratedV1) return false
        dataStore.edit { preferences ->
            if (preferences[PreferencesKeys.CUSTOM_SMART_REMINDER_MIGRATED_V1] == true) return@edit
            preferences[PreferencesKeys.CUSTOM_SMART_REMINDER_ENABLED] = current.customSmartReminderEnabled
            preferences[PreferencesKeys.CUSTOM_SCHEDULE_DAYS] =
                current.customScheduleDays.ifEmpty { setOf(1, 2, 3, 4, 5, 6, 7) }.map { it.toString() }.toSet()
            preferences[PreferencesKeys.CUSTOM_SCHEDULE_HOUR] = current.customScheduleHour
            preferences[PreferencesKeys.CUSTOM_SCHEDULE_MINUTE] = current.customScheduleMinute
            preferences[PreferencesKeys.MORNING_EVENING_ENABLED] = false
            preferences[PreferencesKeys.WEEKEND_ROUNDUP_ENABLED] = false
            preferences[PreferencesKeys.DAILY_DIGEST_ENABLED] = false
            preferences[PreferencesKeys.CUSTOM_SCHEDULE_ENABLED] = current.customSmartReminderEnabled
            preferences[PreferencesKeys.CUSTOM_SMART_REMINDER_MIGRATED_V1] = true
        }
        return true
    }

    suspend fun setQuietHoursEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.QUIET_HOURS_ENABLED] = enabled
        }
    }

    suspend fun setQuietHoursWindow(startHour: Int, endHour: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.QUIET_HOURS_START_HOUR] = startHour.coerceIn(0, 23)
            preferences[PreferencesKeys.QUIET_HOURS_END_HOUR] = endHour.coerceIn(0, 23)
        }
    }

    suspend fun recordShownTip(tipId: String, timestamp: Long = System.currentTimeMillis()) {
        dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.SHOWN_TIP_IDS] ?: emptySet()
            preferences[PreferencesKeys.SHOWN_TIP_IDS] = current + tipId
            preferences[PreferencesKeys.LAST_TIP_NOTIFICATION_AT] = timestamp
        }
    }

    suspend fun resetShownTips() {
        dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.SHOWN_TIP_IDS)
        }
    }

    suspend fun recordAppHealthAlertPosted(timestamp: Long = System.currentTimeMillis()) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.LAST_APP_HEALTH_ALERT_AT] = timestamp
        }
    }

    suspend fun recordSummaryNotificationPosted(timestamp: Long = System.currentTimeMillis()) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.LAST_SUMMARY_NOTIFICATION_AT] = timestamp
        }
    }

    suspend fun recordMoviesNotificationPosted(timestamp: Long = System.currentTimeMillis()) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.LAST_MOVIES_NOTIFICATION_AT] = timestamp
        }
    }

    @Volatile private var firstLaunchRecordedInProcess: Boolean = false
    @Volatile private var firstLinkSavedInProcess: Boolean = false
    @Volatile private var legacyAnalyticsRetiredInProcess: Boolean = false
    @Volatile private var legacyPersonalizationRetiredInProcess: Boolean = false

    suspend fun recordFirstLaunchIfNeeded(timestamp: Long = System.currentTimeMillis()) {
        if (firstLaunchRecordedInProcess) return
        val existing = runCatching { dataStore.data.first()[PreferencesKeys.FIRST_LAUNCH_AT] ?: 0L }.getOrDefault(0L)
        if (existing > 0L) {
            firstLaunchRecordedInProcess = true
            return
        }
        dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.FIRST_LAUNCH_AT] ?: 0L
            if (current <= 0L) {
                preferences[PreferencesKeys.FIRST_LAUNCH_AT] = timestamp
            }
        }
        firstLaunchRecordedInProcess = true
    }

    suspend fun recordFirstLinkSavedIfNeeded(timestamp: Long = System.currentTimeMillis()) {
        if (firstLinkSavedInProcess) return
        val existing = runCatching { dataStore.data.first()[PreferencesKeys.FIRST_LINK_SAVED_AT] ?: 0L }.getOrDefault(0L)
        if (existing > 0L) {
            firstLinkSavedInProcess = true
            return
        }
        dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.FIRST_LINK_SAVED_AT] ?: 0L
            if (current <= 0L) {
                preferences[PreferencesKeys.FIRST_LINK_SAVED_AT] = timestamp
            }
        }
        firstLinkSavedInProcess = true
    }

    suspend fun incrementReaderOpens() {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.READER_OPENS_COUNT] =
                (preferences[PreferencesKeys.READER_OPENS_COUNT] ?: 0) + 1
        }
    }

    suspend fun incrementRemindersDelivered() {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.REMINDERS_DELIVERED_COUNT] =
                (preferences[PreferencesKeys.REMINDERS_DELIVERED_COUNT] ?: 0) + 1
        }
    }

    suspend fun incrementRemindersOpened() {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.REMINDERS_OPENED_COUNT] =
                (preferences[PreferencesKeys.REMINDERS_OPENED_COUNT] ?: 0) + 1
        }
    }

    suspend fun recordCaptureSource(source: com.laterbox.app.capture.CaptureSource) {
        dataStore.edit { preferences ->
            when (source) {
                com.laterbox.app.capture.CaptureSource.SHARE_SHEET,
                com.laterbox.app.capture.CaptureSource.PROCESS_TEXT -> {
                    preferences[PreferencesKeys.SHARE_CAPTURES_COUNT] =
                        (preferences[PreferencesKeys.SHARE_CAPTURES_COUNT] ?: 0) + 1
                }
                com.laterbox.app.capture.CaptureSource.QUICK_SETTINGS_TILE,
                com.laterbox.app.capture.CaptureSource.ACCESSIBILITY_SELECTION -> {
                    preferences[PreferencesKeys.QUICK_TILE_CAPTURES_COUNT] =
                        (preferences[PreferencesKeys.QUICK_TILE_CAPTURES_COUNT] ?: 0) + 1
                }
                com.laterbox.app.capture.CaptureSource.IN_APP,
                com.laterbox.app.capture.CaptureSource.CLIPBOARD_SUGGESTION -> {
                    preferences[PreferencesKeys.MANUAL_CAPTURES_COUNT] =
                        (preferences[PreferencesKeys.MANUAL_CAPTURES_COUNT] ?: 0) + 1
                }
            }
        }
    }

    suspend fun resetActivityCounters() {
        dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.REMINDERS_DELIVERED_COUNT)
            preferences.remove(PreferencesKeys.REMINDERS_OPENED_COUNT)
            preferences.remove(PreferencesKeys.READER_OPENS_COUNT)
            preferences.remove(PreferencesKeys.SHARE_CAPTURES_COUNT)
            preferences.remove(PreferencesKeys.QUICK_TILE_CAPTURES_COUNT)
            preferences.remove(PreferencesKeys.MANUAL_CAPTURES_COUNT)
        }
    }

    suspend fun setTmdbApiKey(apiKey: String) {
        dataStore.edit { preferences ->
            val trimmed = apiKey.trim()
            if (trimmed.isNotBlank()) {
                preferences[PreferencesKeys.TMDB_API_KEY] = trimmed
            } else {
                preferences.remove(PreferencesKeys.TMDB_API_KEY)
            }
        }
    }

    suspend fun setMoviesUseSampleFixturesOnly(enabled: Boolean) {
        dataStore.edit { preferences ->
            if (com.laterbox.app.BuildConfig.DEBUG) {
                preferences[PreferencesKeys.DEBUG_MOVIES_SAMPLE_FIXTURES] = enabled
            } else {
                preferences.remove(PreferencesKeys.DEBUG_MOVIES_SAMPLE_FIXTURES)
            }
            preferences.remove(PreferencesKeys.MOVIES_PROVIDER_MODE)
            preferences.remove(PreferencesKeys.MOVIES_USE_SAMPLE_FIXTURES_ONLY)
            preferences.remove(PreferencesKeys.MOVIEBOX_API_KEY)
            preferences[PreferencesKeys.MOVIES_PREFS_MIGRATED_V2] = true
        }
    }

    @Volatile
    private var legacyMoviesPrefsVerifiedClean: Boolean = false

    suspend fun migrateLegacyMoviesPreferences() {
        if (legacyMoviesPrefsVerifiedClean) return
        val current = dataStore.data.first()
        val alreadyMigrated = current[PreferencesKeys.MOVIES_PREFS_MIGRATED_V2] ?: false
        val hasLegacyKeys = current.contains(PreferencesKeys.MOVIES_PROVIDER_MODE) ||
            current.contains(PreferencesKeys.MOVIES_USE_SAMPLE_FIXTURES_ONLY) ||
            current.contains(PreferencesKeys.MOVIEBOX_API_KEY)
        if (alreadyMigrated && !hasLegacyKeys) {
            legacyMoviesPrefsVerifiedClean = true
            return
        }
        dataStore.edit { preferences ->
            val migratedNow = preferences[PreferencesKeys.MOVIES_PREFS_MIGRATED_V2] ?: false
            val legacyNow = preferences.contains(PreferencesKeys.MOVIES_PROVIDER_MODE) ||
                preferences.contains(PreferencesKeys.MOVIES_USE_SAMPLE_FIXTURES_ONLY) ||
                preferences.contains(PreferencesKeys.MOVIEBOX_API_KEY)
            if (!migratedNow || legacyNow) {
                preferences.remove(PreferencesKeys.MOVIES_PROVIDER_MODE)
                preferences.remove(PreferencesKeys.MOVIES_USE_SAMPLE_FIXTURES_ONLY)
                preferences.remove(PreferencesKeys.MOVIEBOX_API_KEY)
                preferences[PreferencesKeys.MOVIES_PREFS_MIGRATED_V2] = true
            }
        }
        legacyMoviesPrefsVerifiedClean = true
    }

    suspend fun setMovieBoxApiBaseUrl(baseUrl: String) {
        val normalized = MovieBoxEndpointConfig.normalizeBaseUrl(baseUrl)
        dataStore.edit { preferences ->
            if (normalized.isNotBlank()) {
                preferences[PreferencesKeys.MOVIEBOX_API_BASE_URL] = normalized
            } else {
                preferences.remove(PreferencesKeys.MOVIEBOX_API_BASE_URL)
            }
        }
    }

    suspend fun setMoviesDoubleTapSeekSeconds(seconds: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_DOUBLE_TAP_SEEK_SECONDS] = seconds.coerceIn(5, 60)
        }
    }

    suspend fun setMoviesSwipeToSeekEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_SWIPE_TO_SEEK_ENABLED] = enabled
        }
    }

    suspend fun setMoviesSwipeSeekSensitivity(sensitivity: Float) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_SWIPE_SEEK_SENSITIVITY] = sensitivity.coerceIn(0.25f, 2.0f)
        }
    }

    suspend fun setMoviesBrightnessGestureEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_BRIGHTNESS_GESTURE_ENABLED] = enabled
        }
    }

    suspend fun setMoviesVolumeGestureEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_VOLUME_GESTURE_ENABLED] = enabled
        }
    }

    suspend fun setMoviesAutoplayNextEpisode(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_AUTOPLAY_NEXT_EPISODE] = enabled
        }
    }

    suspend fun setMoviesShowSkipButtons(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_SHOW_SKIP_BUTTONS] = enabled
        }
    }

    suspend fun setMoviesAutoSkipIntro(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_AUTO_SKIP_INTRO] = enabled
        }
    }

    suspend fun setMoviesAutoSkipCredits(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_AUTO_SKIP_CREDITS] = enabled
        }
    }

    suspend fun setMoviesAutoplayCountdownSeconds(seconds: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_AUTOPLAY_COUNTDOWN_SECONDS] = seconds.coerceIn(3, 30)
        }
    }

    suspend fun setMoviesDefaultQualityHeight(height: Int) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_DEFAULT_QUALITY_HEIGHT] = height.coerceIn(240, 2160)
        }
    }

    suspend fun setMoviesTrailerMuted(muted: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_TRAILER_MUTED] = muted
        }
    }

    suspend fun setMoviesAmbientModeEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.MOVIES_AMBIENT_MODE_ENABLED] = enabled
        }
    }

    suspend fun setSubtitleUseSystemCaptions(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SUBTITLE_USE_SYSTEM_CAPTIONS] = enabled
        }
    }

    suspend fun setSubtitleStyleConfig(config: SubtitleStyleConfig) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.SUBTITLE_USE_SYSTEM_CAPTIONS] = config.useSystemCaptions
            preferences[PreferencesKeys.SUBTITLE_FONT_SIZE_SP] = config.fontSizeSp.coerceIn(12f, 36f)
            preferences[PreferencesKeys.SUBTITLE_TEXT_COLOR_ARGB] = config.textColorArgb
            preferences[PreferencesKeys.SUBTITLE_BACKGROUND_COLOR_ARGB] = config.backgroundColorArgb
            preferences[PreferencesKeys.SUBTITLE_BACKGROUND_OPACITY] = config.backgroundOpacity.coerceIn(0f, 1f)
            preferences[PreferencesKeys.SUBTITLE_EDGE_TYPE] = config.edgeType.coerceIn(0, 2)
        }
    }

    suspend fun setAssistantCategoryPermission(categoryKey: String, allowed: Boolean) {
        val clean = categoryKey.trim().uppercase()
        if (clean.isEmpty()) return
        dataStore.edit { preferences ->
            val current = preferences[PreferencesKeys.GRANTED_ASSISTANT_CATEGORIES] ?: emptySet()
            preferences[PreferencesKeys.GRANTED_ASSISTANT_CATEGORIES] = if (allowed) {
                current + clean
            } else {
                current - clean
            }
        }
    }

    suspend fun revokeAllAssistantCategoryPermissions() {
        dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.GRANTED_ASSISTANT_CATEGORIES)
        }
    }

    /**
     * Idempotently retires legacy individual analytics opt-out DataStore keys from earlier builds without
     * modifying or resetting any unrelated preferences.
     */
    suspend fun retireLegacyAnalyticsOptOutPreferences() {
        if (legacyAnalyticsRetiredInProcess) return
        val legacyAnalyticsEnabledKey = booleanPreferencesKey("analytics_enabled")
        val legacyMigratedKey = booleanPreferencesKey("analytics_policy_migrated_v1")
        val current = runCatching { dataStore.data.first() }.getOrNull()
        if (current != null && !current.contains(legacyAnalyticsEnabledKey) && !current.contains(legacyMigratedKey)) {
            legacyAnalyticsRetiredInProcess = true
            return
        }
        dataStore.edit { preferences ->
            if (preferences.contains(legacyAnalyticsEnabledKey)) {
                preferences.remove(legacyAnalyticsEnabledKey)
            }
            if (preferences.contains(legacyMigratedKey)) {
                preferences.remove(legacyMigratedKey)
            }
        }
        legacyAnalyticsRetiredInProcess = true
    }

    suspend fun markAlarmsMigratedV2() {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.ALARMS_MIGRATED_V2] = true
        }
    }

    suspend fun recordTier3NotificationPosted(
        dayEpoch: Long,
        timestampMs: Long,
        categoryName: String? = null,
        localHour: Int? = null,
        dedupToken: String? = null
    ) {
        dataStore.edit { preferences ->
            val cleanToken = dedupToken?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanToken != null) {
                val recent = parseTokenList(preferences[PreferencesKeys.TIER3_RECENT_POST_TOKENS])
                if (cleanToken in recent) {
                    return@edit
                }
                preferences[PreferencesKeys.TIER3_RECENT_POST_TOKENS] = appendTokenList(recent, cleanToken)
            }
            val currentDay = preferences[PreferencesKeys.TIER3_BUDGET_DAY_EPOCH] ?: 0L
            val isSameDay = currentDay == dayEpoch
            val currentCount = (preferences[PreferencesKeys.TIER3_DAILY_COUNT] ?: 0).coerceAtLeast(0)
            val currentInboxCount = if (isSameDay) (preferences[PreferencesKeys.TIER3_INBOX_DAILY_COUNT] ?: 0).coerceAtLeast(0) else 0
            val currentMoviesCount = if (isSameDay) (preferences[PreferencesKeys.TIER3_MOVIES_DAILY_COUNT] ?: 0).coerceAtLeast(0) else 0
            preferences[PreferencesKeys.TIER3_BUDGET_DAY_EPOCH] = dayEpoch
            preferences[PreferencesKeys.TIER3_DAILY_COUNT] = if (isSameDay) currentCount + 1 else 1
            preferences[PreferencesKeys.LAST_TIER3_NOTIFICATION_AT] = timestampMs

            val isMoviesCat = categoryName?.startsWith("MOVIES_") == true
            if (isMoviesCat) {
                preferences[PreferencesKeys.TIER3_MOVIES_DAILY_COUNT] = currentMoviesCount + 1
                preferences[PreferencesKeys.TIER3_INBOX_DAILY_COUNT] = currentInboxCount
                preferences[PreferencesKeys.LAST_MOVIES_TIER3_NOTIFICATION_AT] = timestampMs
            } else {
                preferences[PreferencesKeys.TIER3_INBOX_DAILY_COUNT] = currentInboxCount + 1
                preferences[PreferencesKeys.TIER3_MOVIES_DAILY_COUNT] = currentMoviesCount
                preferences[PreferencesKeys.LAST_INBOX_TIER3_NOTIFICATION_AT] = timestampMs
            }

            if (localHour != null && localHour in 0..23) {
                val hourly = parseHourlyCounts(preferences[PreferencesKeys.TIER3_HOURLY_POSTED_COUNTS]).toMutableList()
                hourly[localHour] = (hourly[localHour] + 1).coerceAtLeast(1)
                // Gentle halving decay if cumulative samples grow large so recent behaviour adapts smoothly.
                if (hourly.sum() > 500) {
                    for (h in 0 until 24) {
                        hourly[h] = hourly[h] / 2
                    }
                    val opened = parseHourlyCounts(preferences[PreferencesKeys.TIER3_HOURLY_OPENED_COUNTS]).toMutableList()
                    for (h in 0 until 24) {
                        opened[h] = (opened[h] / 2).coerceAtMost(hourly[h])
                    }
                    preferences[PreferencesKeys.TIER3_HOURLY_OPENED_COUNTS] = encodeHourlyCounts(opened)
                }
                preferences[PreferencesKeys.TIER3_HOURLY_POSTED_COUNTS] = encodeHourlyCounts(hourly)
            }
            val cleanCat = categoryName?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanCat != null) {
                preferences[PreferencesKeys.TIER3_CATEGORY_ENGAGEMENT] = updateCategoryEngagementSet(
                    existing = preferences[PreferencesKeys.TIER3_CATEGORY_ENGAGEMENT] ?: emptySet(),
                    categoryName = cleanCat,
                    deltaPosted = 1,
                    deltaOpened = 0
                )
            }
        }
    }

    suspend fun recordTier3NotificationOpened(
        categoryName: String,
        localHour: Int,
        dedupToken: String? = null
    ) {
        dataStore.edit { preferences ->
            val backoffs = (preferences[PreferencesKeys.TIER3_CATEGORY_BACKOFF_UNTIL] ?: emptySet())
                .filterNot { it.startsWith("$categoryName:") }
                .toSet()
            preferences[PreferencesKeys.TIER3_CATEGORY_BACKOFF_UNTIL] = backoffs

            val streaks = (preferences[PreferencesKeys.TIER3_SWIPE_STREAK] ?: emptySet())
                .filterNot { it.startsWith("$categoryName:") }
                .toSet()
            preferences[PreferencesKeys.TIER3_SWIPE_STREAK] = streaks

            val cleanToken = dedupToken?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanToken != null) {
                val recent = parseTokenList(preferences[PreferencesKeys.TIER3_RECENT_OPEN_TOKENS])
                if (cleanToken in recent) {
                    return@edit
                }
                preferences[PreferencesKeys.TIER3_RECENT_OPEN_TOKENS] = appendTokenList(recent, cleanToken)
            }

            if (localHour in 0..23) {
                val opened = parseHourlyCounts(preferences[PreferencesKeys.TIER3_HOURLY_OPENED_COUNTS]).toMutableList()
                opened[localHour] = (opened[localHour] + 1).coerceAtLeast(1)
                preferences[PreferencesKeys.TIER3_HOURLY_OPENED_COUNTS] = encodeHourlyCounts(opened)
            }

            val cleanCat = categoryName.trim()
            if (cleanCat.isNotEmpty()) {
                preferences[PreferencesKeys.TIER3_CATEGORY_ENGAGEMENT] = updateCategoryEngagementSet(
                    existing = preferences[PreferencesKeys.TIER3_CATEGORY_ENGAGEMENT] ?: emptySet(),
                    categoryName = cleanCat,
                    deltaPosted = 0,
                    deltaOpened = 1
                )
            }
        }
    }

    private fun parseHourlyCounts(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return List(24) { 0 }
        val parts = raw.split(',')
        return List(24) { idx ->
            parts.getOrNull(idx)?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        }
    }

    private fun encodeHourlyCounts(counts: List<Int>): String =
        (0 until 24).joinToString(",") { idx -> counts.getOrElse(idx) { 0 }.coerceAtLeast(0).toString() }

    private fun parseTokenList(raw: String?): List<String> =
        raw?.split('|')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    private fun appendTokenList(existing: List<String>, token: String): String =
        (existing + token.replace("|", "_")).takeLast(24).joinToString("|")

    private fun updateCategoryEngagementSet(
        existing: Set<String>,
        categoryName: String,
        deltaPosted: Int,
        deltaOpened: Int
    ): Set<String> {
        val prefix = "$categoryName:"
        val prev = existing.firstOrNull { it.startsWith(prefix) }
        val parts = prev?.removePrefix(prefix)?.split(':')
        val curPosted = parts?.getOrNull(0)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val curOpened = parts?.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val nextPosted = (curPosted + deltaPosted).coerceAtLeast(0)
        val nextOpened = (curOpened + deltaOpened).coerceAtLeast(0)
        val filtered = existing.filterNot { it.startsWith(prefix) }.toMutableSet()
        filtered.add("$categoryName:$nextPosted:$nextOpened")
        return filtered
    }

    suspend fun applyTier3SwipeBackoff(
        categoryName: String,
        backoffUntilMs: Long,
        newStreak: Int
    ) {
        dataStore.edit { preferences ->
            val backoffs = (preferences[PreferencesKeys.TIER3_CATEGORY_BACKOFF_UNTIL] ?: emptySet())
                .filterNot { it.startsWith("$categoryName:") }
                .toMutableSet()
            backoffs.add("$categoryName:$backoffUntilMs")
            preferences[PreferencesKeys.TIER3_CATEGORY_BACKOFF_UNTIL] = backoffs

            val streaks = (preferences[PreferencesKeys.TIER3_SWIPE_STREAK] ?: emptySet())
                .filterNot { it.startsWith("$categoryName:") }
                .toMutableSet()
            streaks.add("$categoryName:$newStreak")
            preferences[PreferencesKeys.TIER3_SWIPE_STREAK] = streaks
        }
    }

    suspend fun clearTier3SwipeBackoff(categoryName: String) {
        dataStore.edit { preferences ->
            val backoffs = (preferences[PreferencesKeys.TIER3_CATEGORY_BACKOFF_UNTIL] ?: emptySet())
                .filterNot { it.startsWith("$categoryName:") }
                .toSet()
            preferences[PreferencesKeys.TIER3_CATEGORY_BACKOFF_UNTIL] = backoffs

            val streaks = (preferences[PreferencesKeys.TIER3_SWIPE_STREAK] ?: emptySet())
                .filterNot { it.startsWith("$categoryName:") }
                .toSet()
            preferences[PreferencesKeys.TIER3_SWIPE_STREAK] = streaks
        }
    }

    suspend fun resetNotificationGovernorStateForTest() {
        dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.TIER3_BUDGET_DAY_EPOCH)
            preferences.remove(PreferencesKeys.TIER3_DAILY_COUNT)
            preferences.remove(PreferencesKeys.TIER3_INBOX_DAILY_COUNT)
            preferences.remove(PreferencesKeys.TIER3_MOVIES_DAILY_COUNT)
            preferences.remove(PreferencesKeys.LAST_TIER3_NOTIFICATION_AT)
            preferences.remove(PreferencesKeys.LAST_INBOX_TIER3_NOTIFICATION_AT)
            preferences.remove(PreferencesKeys.LAST_MOVIES_TIER3_NOTIFICATION_AT)
            preferences.remove(PreferencesKeys.TIER3_CATEGORY_BACKOFF_UNTIL)
            preferences.remove(PreferencesKeys.TIER3_SWIPE_STREAK)
            preferences.remove(PreferencesKeys.TIER3_HOURLY_POSTED_COUNTS)
            preferences.remove(PreferencesKeys.TIER3_HOURLY_OPENED_COUNTS)
            preferences.remove(PreferencesKeys.TIER3_CATEGORY_ENGAGEMENT)
            preferences.remove(PreferencesKeys.TIER3_RECENT_POST_TOKENS)
            preferences.remove(PreferencesKeys.TIER3_RECENT_OPEN_TOKENS)
            preferences.remove(PreferencesKeys.LAST_APP_HEALTH_ALERT_AT)
            preferences.remove(PreferencesKeys.LAST_TIP_NOTIFICATION_AT)
            preferences.remove(PreferencesKeys.LAST_SUMMARY_NOTIFICATION_AT)
            preferences.remove(PreferencesKeys.LAST_MOVIES_NOTIFICATION_AT)
        }
    }

    suspend fun setAssistantPersonalContextEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.ASSISTANT_PERSONAL_CONTEXT_ENABLED] = enabled
        }
    }

    suspend fun setCloudPersonalizationConsent(enabled: Boolean, explicitlySet: Boolean = true) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CLOUD_PERSONALIZATION_CONSENT] = enabled
            if (explicitlySet) {
                preferences[PreferencesKeys.CLOUD_PERSONALIZATION_EXPLICITLY_SET] = true
            }
        }
    }

    suspend fun setCloudPersonalizationBannerDismissed(dismissed: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.CLOUD_PERSONALIZATION_BANNER_DISMISSED] = dismissed
        }
    }

    suspend fun setPersonalizationBootstrapped(bootstrapped: Boolean) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.PERSONALIZATION_BOOTSTRAPPED] = bootstrapped
        }
    }

    suspend fun retireLegacyPersonalizationOptOutPreferences() {
        if (legacyPersonalizationRetiredInProcess) return
        val legacyPersonalizationEnabledKey = booleanPreferencesKey("personalization_enabled")
        val current = runCatching { dataStore.data.first() }.getOrNull()
        if (current != null && !current.contains(legacyPersonalizationEnabledKey)) {
            legacyPersonalizationRetiredInProcess = true
            return
        }
        dataStore.edit { preferences ->
            if (preferences.contains(legacyPersonalizationEnabledKey)) {
                val legacyEnabled = preferences[legacyPersonalizationEnabledKey]
                val alreadySet = preferences[PreferencesKeys.CLOUD_PERSONALIZATION_EXPLICITLY_SET] == true
                if (!alreadySet && legacyEnabled == false) {
                    preferences[PreferencesKeys.CLOUD_PERSONALIZATION_CONSENT] = false
                    preferences[PreferencesKeys.CLOUD_PERSONALIZATION_EXPLICITLY_SET] = true
                }
                preferences.remove(legacyPersonalizationEnabledKey)
            }
        }
        legacyPersonalizationRetiredInProcess = true
    }

    suspend fun getOrCreateInstallId(): String {
        val current = userPreferencesFlow.first().installId.trim()
        if (current.isNotEmpty()) return current
        val generated = java.util.UUID.randomUUID().toString()
        dataStore.edit { preferences ->
            val existing = preferences[PreferencesKeys.EI_INSTALL_ID]?.trim().orEmpty()
            if (existing.isEmpty()) {
                preferences[PreferencesKeys.EI_INSTALL_ID] = generated
            }
        }
        return userPreferencesFlow.first().installId.trim().ifEmpty { generated }
    }

    suspend fun setSignedInAccount(
        uid: String,
        email: String,
        displayName: String = "",
        photoUrl: String? = null
    ) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.ACCOUNT_UID] = uid.trim()
            preferences[PreferencesKeys.ACCOUNT_EMAIL] = email.trim()
            val cleanName = displayName.trim()
            if (cleanName.isNotEmpty()) {
                preferences[PreferencesKeys.ACCOUNT_DISPLAY_NAME] = cleanName
            } else {
                preferences.remove(PreferencesKeys.ACCOUNT_DISPLAY_NAME)
            }
            val cleanPhoto = photoUrl?.trim().orEmpty()
            if (cleanPhoto.isNotEmpty()) {
                preferences[PreferencesKeys.ACCOUNT_PHOTO_URL] = cleanPhoto
            } else {
                preferences.remove(PreferencesKeys.ACCOUNT_PHOTO_URL)
            }
        }
    }

    suspend fun clearSignedInAccount() {
        dataStore.edit { preferences ->
            preferences.remove(PreferencesKeys.ACCOUNT_UID)
            preferences.remove(PreferencesKeys.ACCOUNT_EMAIL)
            preferences.remove(PreferencesKeys.ACCOUNT_DISPLAY_NAME)
            preferences.remove(PreferencesKeys.ACCOUNT_PHOTO_URL)
            preferences.remove(PreferencesKeys.LAST_EI_SYNC_AT_MS)
        }
    }

    suspend fun setLastEiSyncAtMs(timestampMs: Long) {
        dataStore.edit { preferences ->
            preferences[PreferencesKeys.LAST_EI_SYNC_AT_MS] = timestampMs.coerceAtLeast(0L)
        }
    }
}
