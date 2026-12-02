package com.laterbox.app.reminders.intelligence

import com.laterbox.app.reminders.NotificationGovernor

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
    val minTier3SpacingMs: Long = NotificationGovernor.MIN_TIER3_SPACING_MS,
    val moviesNudgeCooldownMs: Long = NotificationGovernor.MOVIES_NUDGE_COOLDOWN_MS,
    val fatigueCooldownMultiplier: Double = 1.5,
    val minRelevanceThreshold: Double = 0.45,
) {
    companion object {
        val DEFAULT = NotificationIntelligencePolicy()
    }
}
