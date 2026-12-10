package com.laterbox.app.reminders

import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.reminders.intelligence.HourlyEngagementProfile
import com.laterbox.app.reminders.intelligence.NotificationIntelligencePolicy
import com.laterbox.app.reminders.intelligence.NotificationTimingEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

enum class NotificationTier {
    COMMITMENT,
    OPERATIONAL,
    SUGGESTION
}

enum class NotificationCategory(val tier: NotificationTier) {
    // Tier 1 — Explicit user-scheduled commitments (NEVER suppressed or delayed by Quiet Hours or caps)
    MANUAL_LINK_REMINDER(NotificationTier.COMMITMENT),
    MOVIE_VIEWING_REMINDER(NotificationTier.COMMITMENT),

    // Tier 2 — Operational & recovery alerts (independent toggles, cooldowns, Quiet Hours except progress)
    EXTRACTION_FAILURE(NotificationTier.OPERATIONAL),
    DOWNLOAD_FAILURE(NotificationTier.OPERATIONAL),
    APP_HEALTH(NotificationTier.OPERATIONAL),
    FOREGROUND_PROGRESS(NotificationTier.OPERATIONAL),

    // Tier 3 — Proactive intelligent suggestions (Quiet Hours + max 1/wakeup + shared daily cap + spacing + swipe backoff)
    SMART_DIGEST(NotificationTier.SUGGESTION),
    CONTEXTUAL_SUMMARY(NotificationTier.SUGGESTION),
    HELPFUL_TIP(NotificationTier.SUGGESTION),
    MOVIES_CONTINUE_WATCHING(NotificationTier.SUGGESTION),
    MOVIES_NEW_SEASON(NotificationTier.SUGGESTION),
    MOVIES_WATCHLIST(NotificationTier.SUGGESTION),
    MOVIES_DISCOVERY(NotificationTier.SUGGESTION)
}

sealed class GovernorDecision {
    data object Allow : GovernorDecision()
    data class Suppress(val reason: String) : GovernorDecision()
}

/**
 * Deterministic notification governor enforcing strict tier isolation:
 * - Tier 1 ([NotificationTier.COMMITMENT]): ALWAYS allowed, ALWAYS bypasses Quiet Hours,
 *   never consumes Tier-3 daily budget.
 * - Tier 2 ([NotificationTier.OPERATIONAL]): respects category toggles, Quiet Hours (except
 *   [NotificationCategory.FOREGROUND_PROGRESS]), and 24h App Health cooldown without touching Tier-3 quota.
 * - Tier 3 ([NotificationTier.SUGGESTION]): enforces Quiet Hours strictly, max 1 notification per
 *   smart-schedule wakeup, shared daily cap ([MAX_TIER3_PER_DAY] = 2), minimum spacing
 *   ([MIN_TIER3_SPACING_MS] = 6h), per-category cooldowns, and isolated swipe backoff protected
 *   by a 1500 ms Clear-All batch-dismissal guard.
 */
class NotificationGovernor(
    private val userPreferencesRepository: UserPreferencesRepository,
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val deferredFlushScope: CoroutineScope? = null,
    private val policyProvider: () -> NotificationIntelligencePolicy = { NotificationIntelligencePolicy.DEFAULT }
) {

    private data class PendingSwipe(
        val category: NotificationCategory,
        val timestampMs: Long
    )

    private val swipeMutex = Mutex()
    private var pendingSwipe: PendingSwipe? = null
    private var clearAllSuppressedUntilMs: Long = 0L
    private var pendingFlushJob: Job? = null

    suspend fun evaluate(
        category: NotificationCategory,
        prefs: UserPreferences,
        nowMs: Long = System.currentTimeMillis(),
        currentHour: Int = Instant.ofEpochMilli(nowMs).atZone(zoneIdProvider()).hour,
        postedTier3InCurrentWakeup: Boolean = false,
        isForegroundProgress: Boolean = false,
        relevanceScore: Double? = null,
        engagementProfile: HourlyEngagementProfile? = null
    ): GovernorDecision {
        val policy = policyProvider()
        // Tier 1 commitments are invariant: ALWAYS allowed, ALWAYS bypass Quiet Hours & caps.
        if (category.tier == NotificationTier.COMMITMENT) {
            return GovernorDecision.Allow
        }

        val flushedSwipe = flushPendingSwipeIfMature(nowMs)
        val effectivePrefs = if (flushedSwipe) {
            userPreferencesRepository.userPreferencesFlow.first()
        } else {
            prefs
        }

        if (category.tier == NotificationTier.OPERATIONAL) {
            if (isForegroundProgress || category == NotificationCategory.FOREGROUND_PROGRESS) {
                return GovernorDecision.Allow
            }
            val toggleEnabled = when (category) {
                NotificationCategory.EXTRACTION_FAILURE ->
                    effectivePrefs.defaultNotificationsEnabled &&
                        effectivePrefs.inboxNotificationsEnabled &&
                        effectivePrefs.smartNotificationsExtractionFailure
                NotificationCategory.DOWNLOAD_FAILURE ->
                    effectivePrefs.defaultNotificationsEnabled &&
                        effectivePrefs.inboxNotificationsEnabled &&
                        effectivePrefs.smartNotificationsDownloadFailure
                NotificationCategory.APP_HEALTH ->
                    effectivePrefs.defaultNotificationsEnabled &&
                        effectivePrefs.inboxNotificationsEnabled &&
                        effectivePrefs.smartNotificationsAppHealth
                NotificationCategory.FOREGROUND_PROGRESS -> true
                else -> true
            }
            if (!toggleEnabled) {
                return GovernorDecision.Suppress("toggle_disabled")
            }
            if (effectivePrefs.quietHoursEnabled &&
                NotificationHelper.isWithinQuietHours(
                    currentHour,
                    effectivePrefs.quietHoursStartHour,
                    effectivePrefs.quietHoursEndHour
                )
            ) {
                return GovernorDecision.Suppress("quiet_hours")
            }
            if (category == NotificationCategory.APP_HEALTH &&
                effectivePrefs.lastAppHealthAlertAt > 0L &&
                nowMs >= effectivePrefs.lastAppHealthAlertAt &&
                (nowMs - effectivePrefs.lastAppHealthAlertAt) < HEALTH_ALERT_COOLDOWN_MS
            ) {
                return GovernorDecision.Suppress("health_cooldown")
            }
            return GovernorDecision.Allow
        }

        // Tier 3 (SUGGESTION)
        if (policy.globalPaused) {
            return GovernorDecision.Suppress("admin_disabled")
        }
        val isMoviesCategory = category == NotificationCategory.MOVIES_CONTINUE_WATCHING ||
            category == NotificationCategory.MOVIES_NEW_SEASON ||
            category == NotificationCategory.MOVIES_WATCHLIST ||
            category == NotificationCategory.MOVIES_DISCOVERY
        if (isMoviesCategory && !policy.moviesTvEnabled) {
            return GovernorDecision.Suppress("admin_disabled")
        }
        val tier3ToggleEnabled = when (category) {
            // Custom Smart Reminder is independent of the default Notifications master switch
            NotificationCategory.SMART_DIGEST -> effectivePrefs.customSmartReminderEnabled
            NotificationCategory.CONTEXTUAL_SUMMARY ->
                effectivePrefs.defaultNotificationsEnabled &&
                    effectivePrefs.inboxNotificationsEnabled &&
                    effectivePrefs.smartNotificationsSummaries
            NotificationCategory.HELPFUL_TIP ->
                effectivePrefs.defaultNotificationsEnabled &&
                    effectivePrefs.inboxNotificationsEnabled &&
                    effectivePrefs.smartNotificationsTips
            NotificationCategory.MOVIES_NEW_SEASON ->
                effectivePrefs.defaultNotificationsEnabled &&
                    effectivePrefs.smartNotificationsMoviesTv &&
                    effectivePrefs.moviesNotificationsNewEpisodes
            NotificationCategory.MOVIES_CONTINUE_WATCHING ->
                effectivePrefs.defaultNotificationsEnabled &&
                    effectivePrefs.smartNotificationsMoviesTv &&
                    effectivePrefs.moviesNotificationsContinueWatching
            NotificationCategory.MOVIES_WATCHLIST ->
                effectivePrefs.defaultNotificationsEnabled &&
                    effectivePrefs.smartNotificationsMoviesTv &&
                    effectivePrefs.moviesNotificationsWatchlist
            NotificationCategory.MOVIES_DISCOVERY ->
                effectivePrefs.defaultNotificationsEnabled &&
                    effectivePrefs.smartNotificationsMoviesTv &&
                    effectivePrefs.moviesNotificationsDiscoveries
            else -> false
        }
        if (!tier3ToggleEnabled) {
            return GovernorDecision.Suppress("user_toggle_disabled")
        }

        if (effectivePrefs.quietHoursEnabled &&
            NotificationHelper.isWithinQuietHours(
                currentHour,
                effectivePrefs.quietHoursStartHour,
                effectivePrefs.quietHoursEndHour
            )
        ) {
            return GovernorDecision.Suppress("quiet_hours")
        }

        if (postedTier3InCurrentWakeup) {
            return GovernorDecision.Suppress("wakeup_burst_cap")
        }

        val todayEpoch = epochDayFor(nowMs)
        if (effectivePrefs.tier3BudgetDayEpoch == todayEpoch) {
            if (isMoviesCategory) {
                val moviesCount = effectivePrefs.tier3MoviesDailyCount
                if (moviesCount >= policy.dailyMoviesTvCap) {
                    return GovernorDecision.Suppress("category_daily_cap")
                }
            } else {
                val inboxCount = if (effectivePrefs.tier3InboxDailyCount == 0 &&
                    effectivePrefs.tier3MoviesDailyCount == 0 &&
                    effectivePrefs.tier3DailyCount > 0
                ) {
                    effectivePrefs.tier3DailyCount
                } else {
                    effectivePrefs.tier3InboxDailyCount
                }
                if (inboxCount >= policy.dailyInboxCap) {
                    return GovernorDecision.Suppress("category_daily_cap")
                }
            }
        }

        // Cross-domain anti-burst guard (2h default) prevents back-to-back notifications
        // without letting Inbox starve Movies & TV across the whole day.
        if (effectivePrefs.lastTier3NotificationAt > 0L &&
            nowMs >= effectivePrefs.lastTier3NotificationAt &&
            (nowMs - effectivePrefs.lastTier3NotificationAt) < policy.globalAntiBurstSpacingMs
        ) {
            return GovernorDecision.Suppress("global_anti_burst")
        }

        // Domain-isolated spacing + domain-scoped fatigue multiplier so swiping an Inbox
        // notification never penalizes Movies & TV spacing.
        val domainFatigued = effectivePrefs.tier3BackoffUntilMap().any { (catName, untilMs) ->
            untilMs > nowMs && (catName.startsWith("MOVIES_") == isMoviesCategory)
        }
        val baseDomainSpacingMs = if (isMoviesCategory) {
            policy.minMoviesTvSpacingMs
        } else {
            policy.minInboxSpacingMs
        }
        val domainSpacingMs = if (domainFatigued) {
            (baseDomainSpacingMs * policy.fatigueCooldownMultiplier).toLong()
        } else {
            baseDomainSpacingMs
        }
        val lastDomainNotificationAt = if (isMoviesCategory) {
            maxOf(effectivePrefs.lastMoviesTier3NotificationAt, effectivePrefs.lastMoviesNotificationAt)
        } else {
            effectivePrefs.lastInboxTier3NotificationAt.takeIf { it > 0L }
                ?: if (effectivePrefs.lastMoviesTier3NotificationAt == 0L) {
                    effectivePrefs.lastTier3NotificationAt
                } else {
                    0L
                }
        }
        if (lastDomainNotificationAt > 0L &&
            nowMs >= lastDomainNotificationAt &&
            (nowMs - lastDomainNotificationAt) < domainSpacingMs
        ) {
            return GovernorDecision.Suppress("category_spacing_cooldown")
        }

        val categoryCooldownSuppress = when (category) {
            NotificationCategory.CONTEXTUAL_SUMMARY ->
                effectivePrefs.lastSummaryNotificationAt > 0L &&
                    nowMs >= effectivePrefs.lastSummaryNotificationAt &&
                    (nowMs - effectivePrefs.lastSummaryNotificationAt) < SUMMARY_COOLDOWN_MS
            NotificationCategory.HELPFUL_TIP ->
                effectivePrefs.lastTipNotificationAt > 0L &&
                    nowMs >= effectivePrefs.lastTipNotificationAt &&
                    (nowMs - effectivePrefs.lastTipNotificationAt) < TIP_COOLDOWN_MS
            NotificationCategory.MOVIES_CONTINUE_WATCHING,
            NotificationCategory.MOVIES_NEW_SEASON,
            NotificationCategory.MOVIES_WATCHLIST,
            NotificationCategory.MOVIES_DISCOVERY ->
                effectivePrefs.lastMoviesNotificationAt > 0L &&
                    nowMs >= effectivePrefs.lastMoviesNotificationAt &&
                    (nowMs - effectivePrefs.lastMoviesNotificationAt) < policy.moviesNudgeCooldownMs
            else -> false
        }
        if (categoryCooldownSuppress) {
            return GovernorDecision.Suppress("category_spacing_cooldown")
        }

        val backoffUntil = effectivePrefs.tier3BackoffUntilMap()[category.name] ?: 0L
        if (backoffUntil > nowMs) {
            return GovernorDecision.Suppress("swipe_backoff")
        }

        if (relevanceScore != null && relevanceScore < policy.minRelevanceThreshold) {
            return GovernorDecision.Suppress("low_relevance")
        }

        val effectiveProfile = engagementProfile ?: effectivePrefs.toHourlyEngagementProfile()
        if (category != NotificationCategory.SMART_DIGEST &&
            policy.timingPersonalizationEnabled &&
            !NotificationTimingEngine.isGoodTimeNow(
                effectiveProfile,
                currentHour,
                effectivePrefs.quietHoursEnabled,
                effectivePrefs.quietHoursStartHour,
                effectivePrefs.quietHoursEndHour
            )
        ) {
            return GovernorDecision.Suppress("timing_deferred")
        }

        return GovernorDecision.Allow
    }

    suspend fun recordTier3Posted(
        category: NotificationCategory,
        nowMs: Long = System.currentTimeMillis(),
        dedupToken: String? = null
    ) {
        if (category.tier != NotificationTier.SUGGESTION) return
        val zoned = Instant.ofEpochMilli(nowMs).atZone(zoneIdProvider())
        val dayEpoch = zoned.toLocalDate().toEpochDay()
        userPreferencesRepository.recordTier3NotificationPosted(
            dayEpoch = dayEpoch,
            timestampMs = nowMs,
            categoryName = category.name,
            localHour = zoned.hour,
            dedupToken = dedupToken
        )
    }

    suspend fun recordNotificationOpened(
        category: NotificationCategory,
        nowMs: Long = System.currentTimeMillis(),
        notificationInstanceKey: String? = null
    ) {
        if (category.tier == NotificationTier.SUGGESTION) {
            val localHour = Instant.ofEpochMilli(nowMs).atZone(zoneIdProvider()).hour
            userPreferencesRepository.recordTier3NotificationOpened(
                categoryName = category.name,
                localHour = localHour,
                dedupToken = notificationInstanceKey
            )
        }
    }

    /**
     * Records a Tier-3 notification swipe dismissal with a 1500 ms Clear-All batch guard.
     *
     * If 2 or more swipe broadcasts arrive within [CLEAR_ALL_BATCH_WINDOW_MS], they are treated
     * as Android "Clear All" noise and zero category backoff is applied. An isolated swipe whose
     * batch window expires (> 1500 ms without another swipe) applies doubled cooldown backoff
     * (24h -> 48h -> 72h max).
     */
    suspend fun onTier3NotificationSwiped(
        category: NotificationCategory,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (category.tier != NotificationTier.SUGGESTION) return
        var matureToCommit: PendingSwipe? = null

        swipeMutex.withLock {
            pendingFlushJob?.cancel()
            pendingFlushJob = null

            if (nowMs <= clearAllSuppressedUntilMs &&
                nowMs >= clearAllSuppressedUntilMs - CLEAR_ALL_BATCH_WINDOW_MS
            ) {
                clearAllSuppressedUntilMs = nowMs + CLEAR_ALL_BATCH_WINDOW_MS
                pendingSwipe = null
                return
            }

            val existing = pendingSwipe
            if (existing != null) {
                val delta = nowMs - existing.timestampMs
                if (delta in 0L..CLEAR_ALL_BATCH_WINDOW_MS) {
                    // Clear-All batch detected: discard both swipes without penalty.
                    pendingSwipe = null
                    clearAllSuppressedUntilMs = nowMs + CLEAR_ALL_BATCH_WINDOW_MS
                    return
                } else if (delta > CLEAR_ALL_BATCH_WINDOW_MS) {
                    matureToCommit = existing
                    pendingSwipe = PendingSwipe(category, nowMs)
                } else {
                    pendingSwipe = PendingSwipe(category, nowMs)
                }
            } else {
                pendingSwipe = PendingSwipe(category, nowMs)
            }
        }

        if (matureToCommit != null) {
            commitSwipeBackoff(matureToCommit!!.category, matureToCommit!!.timestampMs)
        }

        if (deferredFlushScope != null) {
            swipeMutex.withLock {
                if (pendingSwipe != null) {
                    val scheduledAt = pendingSwipe!!.timestampMs
                    pendingFlushJob = deferredFlushScope.launch {
                        delay(CLEAR_ALL_BATCH_WINDOW_MS + 100L)
                        flushPendingSwipeIfMature(scheduledAt + CLEAR_ALL_BATCH_WINDOW_MS + 1L)
                    }
                }
            }
        }
    }

    suspend fun flushPendingSwipeIfMature(nowMs: Long = System.currentTimeMillis()): Boolean {
        val mature = swipeMutex.withLock {
            val current = pendingSwipe ?: return@withLock null
            if (nowMs - current.timestampMs > CLEAR_ALL_BATCH_WINDOW_MS) {
                pendingSwipe = null
                pendingFlushJob?.cancel()
                pendingFlushJob = null
                current
            } else {
                null
            }
        } ?: return false

        commitSwipeBackoff(mature.category, mature.timestampMs)
        return true
    }

    internal suspend fun resetInMemorySwipeStateForTest() {
        swipeMutex.withLock {
            pendingFlushJob?.cancel()
            pendingFlushJob = null
            pendingSwipe = null
            clearAllSuppressedUntilMs = 0L
        }
    }

    private suspend fun commitSwipeBackoff(category: NotificationCategory, swipeAtMs: Long) {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val prevStreak = prefs.tier3SwipeStreakMap()[category.name] ?: 0
        val newStreak = (prevStreak + 1).coerceAtMost(3)
        val multiplier = 1L shl (newStreak - 1)
        val backoffMs = (BASE_SWIPE_BACKOFF_MS * multiplier).coerceAtMost(MAX_SWIPE_BACKOFF_MS)
        userPreferencesRepository.applyTier3SwipeBackoff(
            categoryName = category.name,
            backoffUntilMs = swipeAtMs + backoffMs,
            newStreak = newStreak
        )
    }

    private fun epochDayFor(nowMs: Long): Long =
        Instant.ofEpochMilli(nowMs).atZone(zoneIdProvider()).toLocalDate().toEpochDay()

    companion object {
        const val MAX_TIER3_PER_DAY = 2
        const val MAX_MOVIES_TV_PER_DAY = 2
        const val MAX_INBOX_PER_DAY = 2
        const val MIN_TIER3_SPACING_MS = 6L * 60L * 60L * 1000L
        const val MIN_INBOX_SPACING_MS = 6L * 60L * 60L * 1000L
        const val MIN_MOVIES_TV_SPACING_MS = 4L * 60L * 60L * 1000L
        const val GLOBAL_ANTI_BURST_SPACING_MS = 2L * 60L * 60L * 1000L
        const val HEALTH_ALERT_COOLDOWN_MS = 24L * 60L * 60L * 1000L
        const val SUMMARY_COOLDOWN_MS = 20L * 60L * 60L * 1000L
        const val TIP_COOLDOWN_MS = 24L * 60L * 60L * 1000L
        const val MOVIES_NUDGE_COOLDOWN_MS = 4L * 60L * 60L * 1000L
        const val CLEAR_ALL_BATCH_WINDOW_MS = 1_500L
        const val BASE_SWIPE_BACKOFF_MS = 24L * 60L * 60L * 1000L
        const val MAX_SWIPE_BACKOFF_MS = 72L * 60L * 60L * 1000L
    }
}
