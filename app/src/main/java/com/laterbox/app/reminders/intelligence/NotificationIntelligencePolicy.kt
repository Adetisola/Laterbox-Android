package com.laterbox.app.reminders.intelligence

import com.laterbox.app.reminders.NotificationCategory
import com.laterbox.app.reminders.NotificationGovernor

data class NotificationCategoryWeights(
    val moviesTv: Double = 1.0,
    val inboxDigest: Double = 1.0,
    val collections: Double = 1.0,
    val downloads: Double = 1.0,
    val reminders: Double = 1.0,
    val system: Double = 1.0,
) {
    fun weightFor(category: NotificationCategory): Double = when (category) {
        NotificationCategory.MOVIES_CONTINUE_WATCHING,
        NotificationCategory.MOVIES_NEW_SEASON,
        NotificationCategory.MOVIES_WATCHLIST,
        NotificationCategory.MOVIES_DISCOVERY -> moviesTv
        NotificationCategory.SMART_DIGEST,
        NotificationCategory.CONTEXTUAL_SUMMARY,
        NotificationCategory.HELPFUL_TIP -> inboxDigest
        NotificationCategory.MANUAL_LINK_REMINDER,
        NotificationCategory.MOVIE_VIEWING_REMINDER -> reminders
        NotificationCategory.EXTRACTION_FAILURE,
        NotificationCategory.DOWNLOAD_FAILURE,
        NotificationCategory.FOREGROUND_PROGRESS -> downloads
        NotificationCategory.APP_HEALTH -> system
    }.coerceIn(0.0, 2.0)

    companion object {
        val DEFAULT = NotificationCategoryWeights()
    }
}

/**
 * Remote-tunable policy for proactive (Tier-3) notifications. Defaults reproduce the
 * pre-existing hard-coded [NotificationGovernor] behaviour so an unconfigured or
 * older backend changes nothing.
 */
data class NotificationIntelligencePolicy(
    val globalPaused: Boolean = false,
    val pausedReason: String = "",
    val moviesTvEnabled: Boolean = true,
    val timingPersonalizationEnabled: Boolean = true,
    val dailyTier3Cap: Int = NotificationGovernor.MAX_TIER3_PER_DAY,
    val dailyMoviesTvCap: Int = NotificationGovernor.MAX_MOVIES_TV_PER_DAY,
    val dailyInboxCap: Int = NotificationGovernor.MAX_INBOX_PER_DAY,
    val minTier3SpacingMs: Long = NotificationGovernor.MIN_TIER3_SPACING_MS,
    val minMoviesTvSpacingMs: Long = NotificationGovernor.MIN_MOVIES_TV_SPACING_MS,
    val minInboxSpacingMs: Long = minTier3SpacingMs,
    val globalAntiBurstSpacingMs: Long = NotificationGovernor.GLOBAL_ANTI_BURST_SPACING_MS,
    val moviesNudgeCooldownMs: Long = NotificationGovernor.MOVIES_NUDGE_COOLDOWN_MS,
    val fatigueCooldownMultiplier: Double = 1.25,
    val minRelevanceThreshold: Double = 0.45,
    val maxPendingDeferredPerCategory: Int = 2,
    val categoryWeights: NotificationCategoryWeights = NotificationCategoryWeights.DEFAULT,
) {
    companion object {
        val DEFAULT = NotificationIntelligencePolicy()
    }
}
