package com.laterbox.app.reminders.intelligence

import kotlin.math.exp

/** Explainable inputs for scoring a Movies & TV nudge candidate. Pure data, no I/O. */
data class MovieNudgeSignals(
    val isCompleted: Boolean = false,
    val isMutedOrHidden: Boolean = false,
    val isDisliked: Boolean = false,
    /** 0..1 playback progress; use 0 for watchlist-only titles. */
    val progressFraction: Double = 0.0,
    val daysSinceLastActivity: Double = 0.0,
    val onWatchlist: Boolean = false,
    val watchlistAgeDays: Double = 0.0,
    /** 0..1 affinity between the title and the user's learned taste. */
    val tasteAffinity: Double = 0.5,
    /** 0..1 historical open rate for this category; null when unknown. */
    val categoryOpenRate: Double? = null,
    val newEpisodeAvailable: Boolean = false,
    val categoryWeight: Double = 1.0,
)

data class RelevanceResult(
    val score: Double,
    val eligible: Boolean,
    /** Short machine-readable reasons, safe to log. Never contains titles. */
    val reasons: List<String>,
)

/**
 * Deterministic, explainable relevance scorer. Hard eligibility gates run first so a
 * completed, muted, hidden or disliked title can never be nudged regardless of score.
 */
object NotificationRelevanceEngine {

    fun score(s: MovieNudgeSignals): RelevanceResult {
        val blocked = buildList {
            if (s.isCompleted) add("already_completed")
            if (s.isMutedOrHidden) add("muted_or_hidden")
            if (s.isDisliked) add("disliked")
        }
        if (blocked.isNotEmpty()) {
            return RelevanceResult(0.0, false, blocked)
        }

        val recency = exp(-s.daysSinceLastActivity.coerceAtLeast(0.0) / 14.0)
        val progress = when {
            s.progressFraction < 0.03 -> if (s.onWatchlist) {
                if (s.watchlistAgeDays < 1.0) 0.2 else 0.7
            } else 0.2
            s.progressFraction > 0.92 -> 0.1
            else -> 0.6 + 0.4 * s.progressFraction
        }
        val affinity = s.tasteAffinity.coerceIn(0.0, 1.0)
        val engagement = (s.categoryOpenRate ?: 0.5).coerceIn(0.0, 1.0)
        val novelty = if (s.newEpisodeAvailable) 1.0 else 0.0

        val raw = 0.30 * recency + 0.25 * progress + 0.20 * affinity + 0.15 * engagement + 0.10 * novelty
        val weighted = (raw * s.categoryWeight.coerceIn(0.0, 2.0)).coerceIn(0.0, 1.0)

        val reasons = buildList {
            if (recency > 0.6) add("recent_activity")
            if (s.progressFraction in 0.03..0.92) add("unfinished_progress")
            if (s.onWatchlist) add("on_watchlist")
            if (s.newEpisodeAvailable) add("new_episode")
            if (affinity >= 0.7) add("matches_taste")
            if (engagement < 0.2) add("low_historical_engagement")
        }
        return RelevanceResult(weighted, true, reasons)
    }
}
