package com.laterbox.app.reminders

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.laterbox.app.ai.AiCopyResult
import com.laterbox.app.ai.LaterboxBackendAiClient
import com.laterbox.app.ai.RemoteCapabilities
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.ActivityEventRepository
import com.laterbox.app.data.repository.ActivityEventType
import com.laterbox.app.diagnostics.AppHealthChecker
import com.laterbox.app.diagnostics.AppHealthReport
import com.laterbox.app.diagnostics.IssueSeverity
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.reminders.intelligence.MovieNudgeSignals
import com.laterbox.app.reminders.intelligence.NotificationIntelligencePolicy
import com.laterbox.app.reminders.intelligence.NotificationRelevanceEngine
import com.laterbox.app.reminders.intelligence.NotificationTelemetryClient
import com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome
import com.laterbox.app.remoteconfig.RemoteConfigManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar

data class ContextualTip(
    val id: String,
    val title: String,
    val body: String,
    val destination: String
)

class ContextualNotificationEngine(
    private val appContext: Context,
    private val database: LaterboxDatabase,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val activityEventRepository: ActivityEventRepository,
    private val appHealthChecker: AppHealthChecker,
    private val remoteConfigManager: RemoteConfigManager? = null,
    private val notificationGovernor: NotificationGovernor = NotificationGovernor(
        userPreferencesRepository,
        policyProvider = {
            remoteConfigManager?.currentConfig?.notificationPolicy
                ?: NotificationIntelligencePolicy.DEFAULT
        }
    ),
    private val telemetryClient: NotificationTelemetryClient? = null,
    private val backendAiClient: LaterboxBackendAiClient? = null
) {

    private suspend fun generateContextualCopy(
        itemsSummary: String,
        digestType: String,
        pendingCount: Int,
        topTopics: List<String>,
        userName: String?,
        fallbackTitle: String,
        fallbackBody: String
    ): Triple<String, String, Boolean> {
        val client = backendAiClient ?: return Triple(fallbackTitle, fallbackBody, false)
        val result = runCatching {
            withTimeoutOrNull(AI_COPY_TIMEOUT_MS) {
                client.generateDigest(
                    itemsSummary = itemsSummary,
                    digestType = digestType,
                    pendingCount = pendingCount,
                    topTopics = topTopics,
                    userName = userName?.takeIf { it.isNotBlank() }
                )
            }
        }.getOrNull()
        return if (result is AiCopyResult.Success &&
            result.copy.title.isNotBlank() &&
            result.copy.body.isNotBlank()
        ) {
            Triple(result.copy.title, result.copy.body, true)
        } else {
            Triple(fallbackTitle, fallbackBody, false)
        }
    }

    private fun currentPolicy(): NotificationIntelligencePolicy =
        remoteConfigManager?.currentConfig?.notificationPolicy ?: NotificationIntelligencePolicy.DEFAULT

    private fun fatigueScoreFor(
        prefs: UserPreferences,
        policy: NotificationIntelligencePolicy,
        nowMs: Long
    ): Double {
        val dailyRatio = (prefs.tier3DailyCount.toDouble() / policy.dailyTier3Cap.coerceAtLeast(1).toDouble())
            .coerceIn(0.0, 1.0)
        val hasBackoff = prefs.tier3BackoffUntilMap().values.any { it > nowMs }
        return if (hasBackoff) maxOf(dailyRatio, 0.85) else dailyRatio
    }

    private fun isTier3RemoteGovernorEnabled(): Boolean {
        return remoteConfigManager?.currentConfig?.isFeatureEnabled(
            RemoteCapabilities.KEY_CONTEXTUAL_NOTIFICATION_GOVERNOR,
            defaultValue = true
        ) ?: true
    }

    suspend fun notifyExtractionFailure(
        savedLinkId: Long,
        url: String,
        linkTitle: String?,
        errorMessage: String,
        dedupKey: String,
        currentHour: Int = currentHourOfDay(),
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val decision = notificationGovernor.evaluate(
            category = NotificationCategory.EXTRACTION_FAILURE,
            prefs = prefs,
            nowMs = nowMs,
            currentHour = currentHour
        )
        if (decision !is GovernorDecision.Allow) {
            if (decision is GovernorDecision.Suppress) {
                telemetryClient?.recordAsync(
                    category = NotificationCategory.EXTRACTION_FAILURE,
                    outcome = NotificationTelemetryOutcome.SUPPRESSED,
                    suppressionReason = decision.reason,
                    localHour = currentHour,
                    explanation = decision.reason,
                    timestampMs = nowMs
                )
            }
            return false
        }

        val cleanTitle = linkTitle?.takeIf { it.isNotBlank() } ?: "Saved link"
        val cleanError = ActivityEventRepository.sanitizeText(errorMessage, 140)
            .ifBlank { "Could not inspect downloadable media formats." }

        val posted = NotificationHelper.showExtractionFailedNotification(
            context = appContext,
            savedLinkId = savedLinkId,
            url = url,
            linkTitle = cleanTitle,
            errorMessage = cleanError,
            dedupKey = dedupKey
        )
        if (posted) {
            activityEventRepository.recordEvent(
                type = ActivityEventType.NOTIFICATION_POSTED,
                title = "Notified: media inspection failed for $cleanTitle",
                detail = cleanError,
                linkId = savedLinkId
            )
            telemetryClient?.recordAsync(
                category = NotificationCategory.EXTRACTION_FAILURE,
                outcome = NotificationTelemetryOutcome.POSTED,
                localHour = currentHour,
                explanation = "extraction_failed",
                timestampMs = nowMs
            )
        }
        return posted
    }

    suspend fun notifyDownloadFailure(
        taskId: String,
        savedLinkId: Long,
        title: String?,
        errorMessage: String,
        dedupKey: String,
        currentHour: Int = currentHourOfDay(),
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val decision = notificationGovernor.evaluate(
            category = NotificationCategory.DOWNLOAD_FAILURE,
            prefs = prefs,
            nowMs = nowMs,
            currentHour = currentHour
        )
        if (decision !is GovernorDecision.Allow) {
            if (decision is GovernorDecision.Suppress) {
                telemetryClient?.recordAsync(
                    category = NotificationCategory.DOWNLOAD_FAILURE,
                    outcome = NotificationTelemetryOutcome.SUPPRESSED,
                    suppressionReason = decision.reason,
                    localHour = currentHour,
                    explanation = decision.reason,
                    timestampMs = nowMs
                )
            }
            return false
        }

        val cleanTitle = title?.takeIf { it.isNotBlank() } ?: "Media download"
        val cleanError = ActivityEventRepository.sanitizeText(errorMessage, 140)
            .ifBlank { "Download could not complete." }

        val posted = NotificationHelper.showDownloadFailedNotification(
            context = appContext,
            taskId = taskId,
            savedLinkId = savedLinkId,
            title = cleanTitle,
            errorMessage = cleanError,
            dedupKey = dedupKey
        )
        if (posted) {
            activityEventRepository.recordEvent(
                type = ActivityEventType.NOTIFICATION_POSTED,
                title = "Notified: download failed for $cleanTitle",
                detail = cleanError,
                linkId = savedLinkId
            )
            telemetryClient?.recordAsync(
                category = NotificationCategory.DOWNLOAD_FAILURE,
                outcome = NotificationTelemetryOutcome.POSTED,
                localHour = currentHour,
                explanation = "download_failed",
                timestampMs = nowMs
            )
        }
        return posted
    }

    suspend fun evaluateAndNotifyAppHealthIfNeeded(
        nowMs: Long = System.currentTimeMillis(),
        currentHour: Int = currentHourOfDay()
    ): AppHealthReport {
        val report = appHealthChecker.runCheck()
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val decision = notificationGovernor.evaluate(
            category = NotificationCategory.APP_HEALTH,
            prefs = prefs,
            nowMs = nowMs,
            currentHour = currentHour
        )
        if (decision !is GovernorDecision.Allow) {
            return report
        }

        // Only surface meaningful actionable device/engine health warnings (avoid nagging on transient offline state)
        val actionableIssues = report.issues.filter { issue ->
            issue.id in setOf("ytdlp_failed", "ffmpeg_failed", "quickjs_missing", "storage_critical", "storage_low") ||
                (issue.id == "failed_inspections" && report.failedInspectionsCount >= 3) ||
                (issue.id == "failed_downloads" && report.failedDownloadsCount >= 2)
        }
        val leadIssue = actionableIssues.firstOrNull { it.severity == IssueSeverity.CRITICAL }
            ?: actionableIssues.firstOrNull()
            ?: return report

        val posted = NotificationHelper.showAppHealthNotification(
            context = appContext,
            title = leadIssue.title,
            body = "${leadIssue.summary} Tap to run a full assistant health check."
        )
        if (posted) {
            userPreferencesRepository.recordAppHealthAlertPosted(nowMs)
            activityEventRepository.recordEvent(
                type = ActivityEventType.NOTIFICATION_POSTED,
                title = "App health alert: ${leadIssue.title}",
                detail = leadIssue.summary
            )
            telemetryClient?.recordAsync(
                category = NotificationCategory.APP_HEALTH,
                outcome = NotificationTelemetryOutcome.POSTED,
                localHour = currentHour,
                explanation = leadIssue.id,
                timestampMs = nowMs
            )
        }
        return report
    }

    suspend fun maybeSendContextualSummaryOrTip(
        nowMs: Long = System.currentTimeMillis(),
        currentHour: Int = currentHourOfDay(),
        postedTier3InCurrentWakeup: Boolean = false
    ): Boolean {
        if (postedTier3InCurrentWakeup || !isTier3RemoteGovernorEnabled()) return false
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val deliveryBlock = NotificationHelper.checkDeliveryBlockReason(
            appContext,
            NotificationHelper.CHANNEL_ID_TIPS_SUMMARIES
        )
        if (deliveryBlock != null) {
            telemetryClient?.recordAsync(
                category = NotificationCategory.CONTEXTUAL_SUMMARY,
                outcome = NotificationTelemetryOutcome.SUPPRESSED,
                suppressionReason = deliveryBlock,
                localHour = currentHour,
                explanation = deliveryBlock,
                timestampMs = nowMs
            )
            return false
        }

        val policy = currentPolicy()
        val engagementProfile = prefs.toHourlyEngagementProfile()
        val fatigue = fatigueScoreFor(prefs, policy, nowMs)
        val inboxWeight = policy.categoryWeights.inboxDigest

        // 1. Contextual library/activity summary
        val summaryScore = (0.75 * inboxWeight).coerceIn(0.0, 1.0)
        val summaryDecision = notificationGovernor.evaluate(
            category = NotificationCategory.CONTEXTUAL_SUMMARY,
            prefs = prefs,
            nowMs = nowMs,
            currentHour = currentHour,
            postedTier3InCurrentWakeup = postedTier3InCurrentWakeup,
            relevanceScore = if (inboxWeight == 1.0) null else summaryScore,
            engagementProfile = engagementProfile
        )
        if (summaryDecision is GovernorDecision.Suppress) {
            telemetryClient?.recordAsync(
                category = NotificationCategory.CONTEXTUAL_SUMMARY,
                outcome = NotificationTelemetryOutcome.SUPPRESSED,
                suppressionReason = summaryDecision.reason,
                relevanceScore = summaryScore,
                fatigueScore = fatigue,
                localHour = currentHour,
                explanation = summaryDecision.reason,
                timestampMs = nowMs
            )
        } else if (summaryDecision is GovernorDecision.Allow) {
            val inbox = database.savedLinkDao().getInboxLinks().first()
            val unread = inbox.filter { !it.link.isRead }
            val failedInspections = database.mediaInspectionDao().countFailedOrNeedsAuth()
            val failedDownloads = database.downloadTaskDao().countFailedTasks()

            if (unread.size >= 3 || failedDownloads > 0 || failedInspections >= 2) {
                val videoCount = unread.count { it.link.contentType == ContentType.VIDEO }
                val fallbackTitle = when {
                    failedDownloads > 0 -> "Downloads & Inbox check-in"
                    unread.size >= 5 -> "${unread.size} saved links waiting in your Inbox"
                    else -> "Your Laterbox catch-up summary"
                }
                val fallbackBody = buildString {
                    append("${unread.size} unread ${if (unread.size == 1) "link" else "links"}")
                    if (videoCount > 0) append(" ($videoCount ${if (videoCount == 1) "video" else "videos"})")
                    if (failedDownloads > 0) append(" • $failedDownloads failed ${if (failedDownloads == 1) "download" else "downloads"}")
                    if (failedInspections >= 2) append(" • $failedInspections media inspections need attention")
                    append(". Tap to open your assistant.")
                }
                val itemsSummary = buildString {
                    append("Unread links (${unread.size}): ")
                    append(unread.take(4).joinToString("; ") { item ->
                        val t = item.link.title.ifBlank { item.link.domain }
                        val note = item.link.personalNote?.takeIf { it.isNotBlank() }?.let { " (note: ${it.take(60)})" } ?: ""
                        "$t$note"
                    })
                    if (failedDownloads > 0) append("\nFailed downloads: $failedDownloads")
                    if (failedInspections >= 2) append("\nMedia inspections needing attention: $failedInspections")
                }
                val (title, body, isAi) = generateContextualCopy(
                    itemsSummary = itemsSummary,
                    digestType = "INBOX_CATCHUP_SUMMARY",
                    pendingCount = unread.size,
                    topTopics = unread.take(4).mapNotNull { it.link.siteName?.takeIf { s -> s.isNotBlank() } ?: it.link.domain.takeIf { d -> d.isNotBlank() } }.distinct(),
                    userName = prefs.userName,
                    fallbackTitle = fallbackTitle,
                    fallbackBody = fallbackBody
                )
                val posted = NotificationHelper.showContextualSummaryOrTipNotification(
                    context = appContext,
                    notificationId = NotificationIds.CONTEXTUAL_SUMMARY_NOTIFICATION_ID,
                    title = title,
                    body = body,
                    destination = "chat",
                    initialPrompt = "Summarize what needs my attention in Laterbox right now",
                    category = NotificationCategory.CONTEXTUAL_SUMMARY
                )
                if (posted) {
                    userPreferencesRepository.recordSummaryNotificationPosted(nowMs)
                    userPreferencesRepository.setLastAutomaticNotificationDomain("INBOX")
                    notificationGovernor.recordTier3Posted(
                        category = NotificationCategory.CONTEXTUAL_SUMMARY,
                        nowMs = nowMs,
                        dedupToken = "summary:${nowMs / 60_000L}"
                    )
                    activityEventRepository.recordEvent(
                        type = ActivityEventType.NOTIFICATION_POSTED,
                        title = title,
                        detail = body
                    )
                    telemetryClient?.recordAsync(
                        category = NotificationCategory.CONTEXTUAL_SUMMARY,
                        outcome = NotificationTelemetryOutcome.POSTED,
                        relevanceScore = summaryScore,
                        fatigueScore = fatigue,
                        localHour = currentHour,
                        explanation = if (isAi) "ai_inbox_summary" else "inbox_summary",
                        timestampMs = nowMs
                    )
                    return true
                }
            }
        }

        // 2. Non-repeating contextual tips
        val tipScore = (0.65 * inboxWeight).coerceIn(0.0, 1.0)
        val tipDecision = notificationGovernor.evaluate(
            category = NotificationCategory.HELPFUL_TIP,
            prefs = prefs,
            nowMs = nowMs,
            currentHour = currentHour,
            postedTier3InCurrentWakeup = postedTier3InCurrentWakeup,
            relevanceScore = if (inboxWeight == 1.0) null else tipScore,
            engagementProfile = engagementProfile
        )
        if (tipDecision is GovernorDecision.Suppress) {
            telemetryClient?.recordAsync(
                category = NotificationCategory.HELPFUL_TIP,
                outcome = NotificationTelemetryOutcome.SUPPRESSED,
                suppressionReason = tipDecision.reason,
                relevanceScore = tipScore,
                fatigueScore = fatigue,
                localHour = currentHour,
                explanation = tipDecision.reason,
                timestampMs = nowMs
            )
        } else if (tipDecision is GovernorDecision.Allow) {
            val nextTip = selectNextUnshownTip(prefs.shownTipIds) ?: return false
            val posted = NotificationHelper.showContextualSummaryOrTipNotification(
                context = appContext,
                notificationId = NotificationIds.helpfulTipNotificationId(nextTip.id),
                title = nextTip.title,
                body = nextTip.body,
                destination = nextTip.destination,
                initialPrompt = null,
                category = NotificationCategory.HELPFUL_TIP
            )
            if (posted) {
                userPreferencesRepository.recordShownTip(nextTip.id, nowMs)
                notificationGovernor.recordTier3Posted(
                    category = NotificationCategory.HELPFUL_TIP,
                    nowMs = nowMs,
                    dedupToken = "tip:${nextTip.id}"
                )
                activityEventRepository.recordEvent(
                    type = ActivityEventType.NOTIFICATION_POSTED,
                    title = "Tip: ${nextTip.title}",
                    detail = nextTip.body
                )
                telemetryClient?.recordAsync(
                    category = NotificationCategory.HELPFUL_TIP,
                    outcome = NotificationTelemetryOutcome.POSTED,
                    relevanceScore = tipScore,
                    fatigueScore = fatigue,
                    localHour = currentHour,
                    explanation = nextTip.id,
                    timestampMs = nowMs
                )
                return true
            }
        }

        return false
    }

    suspend fun maybeNotifyMoviesAndTv(
        moviesRepository: MoviesRepository? = null,
        nowMs: Long = System.currentTimeMillis(),
        currentHour: Int = currentHourOfDay(),
        postedTier3InCurrentWakeup: Boolean = false
    ): Boolean {
        if (postedTier3InCurrentWakeup || !isTier3RemoteGovernorEnabled()) return false
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val deliveryBlock = NotificationHelper.checkDeliveryBlockReason(
            appContext,
            NotificationHelper.CHANNEL_ID_REMINDERS
        )
        if (deliveryBlock != null) {
            telemetryClient?.recordAsync(
                category = NotificationCategory.MOVIES_CONTINUE_WATCHING,
                outcome = NotificationTelemetryOutcome.SUPPRESSED,
                suppressionReason = deliveryBlock,
                localHour = currentHour,
                explanation = deliveryBlock,
                timestampMs = nowMs
            )
            return false
        }

        val policy = currentPolicy()
        val engagementProfile = prefs.toHourlyEngagementProfile()
        val fatigue = fatigueScoreFor(prefs, policy, nowMs)
        val moviesWeight = policy.categoryWeights.moviesTv

        val dao = database.moviesDao()
        val rawMutedKeys = dao.getAllSeriesPreferencesSnapshot()
            .filter { it.remindersMuted }
            .map { it.mediaKey }
            .toSet()
        val linksByCanon = dao.getAllProviderLinks().groupBy { it.canonicalId }
        val mutedKeys = buildSet {
            addAll(rawMutedKeys)
            for ((canonId, links) in linksByCanon) {
                val compositeKeys = links.map { "${it.providerId}:${it.providerTitleId}" }
                if (canonId in rawMutedKeys || compositeKeys.any { it in rawMutedKeys }) {
                    add(canonId)
                    addAll(compositeKeys)
                }
            }
        }

        val feedbackSnapshot = runCatching {
            database.intelligenceDao().getAllTitleFeedbackSnapshot()
        }.getOrDefault(emptyList())
        val dislikedKeys = buildSet {
            feedbackSnapshot
                .filter { it.reaction.equals(TitleReaction.DISLIKE.name, ignoreCase = true) }
                .forEach { fb ->
                    add(fb.mediaKey)
                    add(fb.compositeId)
                    fb.canonicalId?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
        }
        val likedKeys = buildSet {
            feedbackSnapshot
                .filter { it.reaction.equals(TitleReaction.LIKE.name, ignoreCase = true) }
                .forEach { fb ->
                    add(fb.mediaKey)
                    add(fb.compositeId)
                    fb.canonicalId?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
        }

        val watchlistSnapshot = dao.getWatchlistSnapshot()
        val watchlistByComposite = watchlistSnapshot.associateBy { it.compositeId }
        val watchlistByCanonical = watchlistSnapshot
            .filter { !it.canonicalId.isNullOrBlank() }
            .associateBy { it.canonicalId!! }

        val hiddenKeys: Set<String> = runCatching {
            val hiddenItems = moviesRepository?.observeHiddenHistory(500)?.first().orEmpty()
            buildSet {
                hiddenItems.forEach { h ->
                    add(h.compositeId)
                    add(h.stableMediaKey)
                    h.canonicalId?.takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        }.getOrDefault(emptySet())

        fun isMutedOrHidden(canonicalId: String?, compositeId: String, stableMediaKey: String? = null): Boolean =
            (canonicalId != null && (canonicalId in mutedKeys || canonicalId in hiddenKeys)) ||
                compositeId in mutedKeys ||
                compositeId in hiddenKeys ||
                (stableMediaKey != null && (stableMediaKey in mutedKeys || stableMediaKey in hiddenKeys))

        fun isDisliked(canonicalId: String?, compositeId: String): Boolean =
            (canonicalId != null && canonicalId in dislikedKeys) || compositeId in dislikedKeys

        fun isLiked(canonicalId: String?, compositeId: String): Boolean =
            (canonicalId != null && canonicalId in likedKeys) || compositeId in likedKeys

        fun findWatchlistItem(canonicalId: String?, compositeId: String) =
            watchlistByComposite[compositeId] ?: canonicalId?.let { watchlistByCanonical[it] }

        // 1. Continue Watching / Next Episode Nudge
        val continueWatching = dao.observeContinueWatching(10).first()
        val cwOpenRate = prefs.categoryOpenRate(NotificationCategory.MOVIES_CONTINUE_WATCHING.name)
        val rankedCw = continueWatching
            .asSequence()
            .filter { entry ->
                !entry.isTrailer &&
                    !entry.isHiddenTitle &&
                    !isMutedOrHidden(entry.canonicalId, entry.compositeId) &&
                    (nowMs - entry.lastWatchedAt) >= CONTINUE_WATCHING_STALE_MS
            }
            .map { entry ->
                val wlItem = findWatchlistItem(entry.canonicalId, entry.compositeId)
                val progressFrac = if (entry.durationMs > 0L) {
                    (entry.positionMs.toDouble() / entry.durationMs.toDouble()).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                val rel = NotificationRelevanceEngine.score(
                    MovieNudgeSignals(
                        isCompleted = entry.isCompleted,
                        isMutedOrHidden = entry.isHiddenTitle || isMutedOrHidden(entry.canonicalId, entry.compositeId),
                        isDisliked = isDisliked(entry.canonicalId, entry.compositeId),
                        progressFraction = progressFrac,
                        daysSinceLastActivity = ((nowMs - entry.lastWatchedAt).coerceAtLeast(0L)) / 86_400_000.0,
                        onWatchlist = wlItem != null,
                        watchlistAgeDays = wlItem?.let { ((nowMs - it.addedAt).coerceAtLeast(0L)) / 86_400_000.0 } ?: 0.0,
                        tasteAffinity = if (isLiked(entry.canonicalId, entry.compositeId)) 0.85 else 0.5,
                        categoryOpenRate = cwOpenRate,
                        newEpisodeAvailable = false,
                        categoryWeight = moviesWeight,
                    )
                )
                entry to rel
            }
            .filter { it.second.eligible }
            .sortedByDescending { it.second.score }
            .toList()
        for ((cwCandidate, cwRel) in rankedCw) {
            val cwDecision = notificationGovernor.evaluate(
                category = NotificationCategory.MOVIES_CONTINUE_WATCHING,
                prefs = prefs,
                nowMs = nowMs,
                currentHour = currentHour,
                postedTier3InCurrentWakeup = postedTier3InCurrentWakeup,
                relevanceScore = cwRel.score,
                engagementProfile = engagementProfile
            )
            if (cwDecision is GovernorDecision.Suppress) {
                telemetryClient?.recordAsync(
                    category = NotificationCategory.MOVIES_CONTINUE_WATCHING,
                    outcome = NotificationTelemetryOutcome.SUPPRESSED,
                    suppressionReason = cwDecision.reason,
                    relevanceScore = cwRel.score,
                    fatigueScore = fatigue,
                    localHour = currentHour,
                    explanation = cwRel.reasons.joinToString(",").ifBlank { cwDecision.reason },
                    timestampMs = nowMs
                )
                break
            } else if (cwDecision is GovernorDecision.Allow) {
                val isEpisodic = cwCandidate.kind == "tv_series" || cwCandidate.kind == "short_drama"
                val kindLabel = when (cwCandidate.kind) {
                    "tv_series" -> "TV Series"
                    "short_drama" -> "Short Drama"
                    else -> "Movie"
                }
                val fallbackTitle = "Continue \"${cwCandidate.title}\""
                val episodeTag = if (isEpisodic &&
                    cwCandidate.seasonNumber != null &&
                    cwCandidate.episodeNumber != null
                ) {
                    "S${cwCandidate.seasonNumber}E${cwCandidate.episodeNumber}"
                } else null
                val fallbackBody = if (episodeTag != null) {
                    "Pick up $episodeTag where you left off in Movies & TV."
                } else {
                    "Pick up where you left off in Movies & TV."
                }
                val progressPct = if (cwCandidate.durationMs > 0L) {
                    ((cwCandidate.positionMs * 100L) / cwCandidate.durationMs).coerceIn(0L, 100L)
                } else null
                val itemsSummary = buildString {
                    append("Title: ${cwCandidate.title} ($kindLabel)")
                    if (episodeTag != null) append(", Episode: $episodeTag")
                    if (progressPct != null) append(", Progress: ${progressPct}%")
                }
                val (title, body, _) = generateContextualCopy(
                    itemsSummary = itemsSummary,
                    digestType = "MOVIES_CONTINUE_WATCHING",
                    pendingCount = 1,
                    topTopics = listOf("Movies & TV", cwCandidate.title),
                    userName = prefs.userName,
                    fallbackTitle = fallbackTitle,
                    fallbackBody = fallbackBody
                )
                val dedupKey = "movies_cw:${cwCandidate.historyKey}:${cwCandidate.lastWatchedAt}"
                val posted = NotificationHelper.showMoviesSmartNudgeNotification(
                    context = appContext,
                    dedupKey = dedupKey,
                    notificationId = NotificationIds.moviesContinueWatchingNotificationId(cwCandidate.compositeId),
                    providerId = cwCandidate.providerId,
                    titleId = cwCandidate.titleId,
                    title = title,
                    body = body,
                    originTag = "MOVIES_CONTINUE_WATCHING",
                    posterUrl = cwCandidate.posterUrl,
                    category = NotificationCategory.MOVIES_CONTINUE_WATCHING
                )
                if (posted) {
                    userPreferencesRepository.recordMoviesNotificationPosted(nowMs)
                    userPreferencesRepository.setLastAutomaticNotificationDomain("MOVIES_TV")
                    notificationGovernor.recordTier3Posted(
                        category = NotificationCategory.MOVIES_CONTINUE_WATCHING,
                        nowMs = nowMs,
                        dedupToken = dedupKey
                    )
                    activityEventRepository.recordEvent(
                        type = ActivityEventType.NOTIFICATION_POSTED,
                        title = title,
                        detail = body
                    )
                    telemetryClient?.recordAsync(
                        category = NotificationCategory.MOVIES_CONTINUE_WATCHING,
                        outcome = NotificationTelemetryOutcome.POSTED,
                        relevanceScore = cwRel.score,
                        fatigueScore = fatigue,
                        localHour = currentHour,
                        explanation = cwRel.reasons.joinToString(","),
                        timestampMs = nowMs
                    )
                    return true
                }
            }
        }

        // 2. Verified New Season & New Episode Alerts (active catalogue + TVMaze series)
        val seasonPrecheck = notificationGovernor.evaluate(
            category = NotificationCategory.MOVIES_NEW_SEASON,
            prefs = prefs,
            nowMs = nowMs,
            currentHour = currentHour,
            postedTier3InCurrentWakeup = postedTier3InCurrentWakeup,
            relevanceScore = null,
            engagementProfile = engagementProfile
        )
        if (seasonPrecheck is GovernorDecision.Suppress) {
            telemetryClient?.recordAsync(
                category = NotificationCategory.MOVIES_NEW_SEASON,
                outcome = NotificationTelemetryOutcome.SUPPRESSED,
                suppressionReason = seasonPrecheck.reason,
                fatigueScore = fatigue,
                localHour = currentHour,
                explanation = seasonPrecheck.reason,
                timestampMs = nowMs
            )
        } else if (moviesRepository != null && seasonPrecheck is GovernorDecision.Allow) {
            data class SeriesCandidate(
                val providerId: String,
                val titleId: String,
                val compositeId: String,
                val canonicalId: String?,
                val title: String,
                val posterUrl: String?,
                val lastActivityAtMs: Long,
                val watchlistAddedAtMs: Long?
            )
            val watchlistSeries = watchlistSnapshot
                .filter { it.kind == "tv_series" || it.kind == "short_drama" }
                .map {
                    SeriesCandidate(
                        providerId = it.providerId,
                        titleId = it.titleId,
                        compositeId = it.compositeId,
                        canonicalId = it.canonicalId,
                        title = it.title,
                        posterUrl = it.posterUrl,
                        lastActivityAtMs = it.addedAt,
                        watchlistAddedAtMs = it.addedAt
                    )
                }
            val historySeries = dao.getWatchHistorySnapshot(30)
                .filter { (it.kind == "tv_series" || it.kind == "short_drama") && !it.isTrailer && !it.isHiddenTitle }
                .map {
                    val wl = findWatchlistItem(it.canonicalId, it.compositeId)
                    SeriesCandidate(
                        providerId = it.providerId,
                        titleId = it.titleId,
                        compositeId = it.compositeId,
                        canonicalId = it.canonicalId,
                        title = it.title,
                        posterUrl = it.posterUrl,
                        lastActivityAtMs = it.lastWatchedAt,
                        watchlistAddedAtMs = wl?.addedAt
                    )
                }
            val candidates = (historySeries + watchlistSeries)
                .distinctBy { "${it.providerId}:${it.titleId}" }
                .filter { !isMutedOrHidden(it.canonicalId, it.compositeId) && !isDisliked(it.canonicalId, it.compositeId) }
                .take(6)

            val seasonOpenRate = prefs.categoryOpenRate(NotificationCategory.MOVIES_NEW_SEASON.name)
            for (candidate in candidates) {
                val seriesHistory = dao.getHistoryListForTitle(candidate.compositeId, candidate.canonicalId)
                if (seriesHistory.any { it.isHiddenTitle }) continue
                val knownMaxSeason = seriesHistory.mapNotNull { it.seasonNumber }.maxOrNull() ?: 0
                if (knownMaxSeason <= 0) continue
                val knownMaxEpisodeInSeason = seriesHistory
                    .filter { it.seasonNumber == knownMaxSeason }
                    .mapNotNull { it.episodeNumber }
                    .maxOrNull() ?: 0

                val verifiedSeasons = moviesRepository.getSeasons(candidate.providerId, candidate.titleId)
                    .getOrNull()
                    .orEmpty()
                val verifiedMaxSeason = verifiedSeasons.maxOfOrNull { it.seasonNumber } ?: 0
                val currentSeasonSummary = verifiedSeasons.firstOrNull { it.seasonNumber == knownMaxSeason }
                val verifiedSeasonEpisodeCount = currentSeasonSummary?.let {
                    maxOf(it.episodeCount, it.availableEpisodes.maxOrNull() ?: 0)
                } ?: 0

                val hasNewSeason = verifiedMaxSeason > knownMaxSeason
                val hasNewEpisode = !hasNewSeason &&
                    knownMaxEpisodeInSeason > 0 &&
                    verifiedSeasonEpisodeCount > knownMaxEpisodeInSeason &&
                    seriesHistory.any { it.seasonNumber == knownMaxSeason && it.episodeNumber == knownMaxEpisodeInSeason && it.isCompleted }

                if (hasNewSeason || hasNewEpisode) {
                    val latestHistoryMs = seriesHistory.maxOfOrNull { it.lastWatchedAt } ?: candidate.lastActivityAtMs
                    val seasonRel = NotificationRelevanceEngine.score(
                        MovieNudgeSignals(
                            isCompleted = false,
                            isMutedOrHidden = isMutedOrHidden(candidate.canonicalId, candidate.compositeId),
                            isDisliked = isDisliked(candidate.canonicalId, candidate.compositeId),
                            progressFraction = 0.0,
                            daysSinceLastActivity = ((nowMs - latestHistoryMs).coerceAtLeast(0L)) / 86_400_000.0,
                            onWatchlist = candidate.watchlistAddedAtMs != null,
                            watchlistAgeDays = candidate.watchlistAddedAtMs?.let { ((nowMs - it).coerceAtLeast(0L)) / 86_400_000.0 } ?: 0.0,
                            tasteAffinity = if (isLiked(candidate.canonicalId, candidate.compositeId)) 0.85 else 0.5,
                            categoryOpenRate = seasonOpenRate,
                            newEpisodeAvailable = true,
                            categoryWeight = moviesWeight,
                        )
                    )
                    if (!seasonRel.eligible) continue
                    val seasonDecision = notificationGovernor.evaluate(
                        category = NotificationCategory.MOVIES_NEW_SEASON,
                        prefs = prefs,
                        nowMs = nowMs,
                        currentHour = currentHour,
                        postedTier3InCurrentWakeup = postedTier3InCurrentWakeup,
                        relevanceScore = seasonRel.score,
                        engagementProfile = engagementProfile
                    )
                    if (seasonDecision is GovernorDecision.Suppress) {
                        telemetryClient?.recordAsync(
                            category = NotificationCategory.MOVIES_NEW_SEASON,
                            outcome = NotificationTelemetryOutcome.SUPPRESSED,
                            suppressionReason = seasonDecision.reason,
                            relevanceScore = seasonRel.score,
                            fatigueScore = fatigue,
                            localHour = currentHour,
                            explanation = seasonRel.reasons.joinToString(",").ifBlank { seasonDecision.reason },
                            timestampMs = nowMs
                        )
                        continue
                    }

                    val nextEpisodeNum = knownMaxEpisodeInSeason + 1
                    val fallbackTitle = if (hasNewSeason) {
                        "New season of ${candidate.title}"
                    } else {
                        "New episode of ${candidate.title}"
                    }
                    val fallbackBody = if (hasNewSeason) {
                        "Season $verifiedMaxSeason is now available for ${candidate.title}."
                    } else {
                        "S${knownMaxSeason}E${nextEpisodeNum} is now available to watch."
                    }
                    val itemsSummary = if (hasNewSeason) {
                        "Series: ${candidate.title}, Verified new season: Season $verifiedMaxSeason (previously watched up to Season $knownMaxSeason)"
                    } else {
                        "Series: ${candidate.title}, New episode: S${knownMaxSeason}E${nextEpisodeNum} (up to episode $verifiedSeasonEpisodeCount available)"
                    }
                    val (title, body, _) = generateContextualCopy(
                        itemsSummary = itemsSummary,
                        digestType = "MOVIES_NEW_SEASON",
                        pendingCount = 1,
                        topTopics = listOf("Movies & TV", candidate.title),
                        userName = prefs.userName,
                        fallbackTitle = fallbackTitle,
                        fallbackBody = fallbackBody
                    )
                    val dedupKey = if (hasNewSeason) {
                        "${candidate.providerId}_new_season:${candidate.titleId}:s${verifiedMaxSeason}"
                    } else {
                        "${candidate.providerId}_new_episode:${candidate.titleId}:s${knownMaxSeason}e${nextEpisodeNum}"
                    }
                    val posted = NotificationHelper.showMoviesSmartNudgeNotification(
                        context = appContext,
                        dedupKey = dedupKey,
                        notificationId = NotificationIds.moviesNewSeasonNotificationId(candidate.titleId),
                        providerId = candidate.providerId,
                        titleId = candidate.titleId,
                        title = title,
                        body = body,
                        originTag = "MOVIES_NEW_SEASON",
                        posterUrl = candidate.posterUrl,
                        category = NotificationCategory.MOVIES_NEW_SEASON
                    )
                    if (posted) {
                        userPreferencesRepository.recordMoviesNotificationPosted(nowMs)
                        userPreferencesRepository.setLastAutomaticNotificationDomain("MOVIES_TV")
                        notificationGovernor.recordTier3Posted(
                            category = NotificationCategory.MOVIES_NEW_SEASON,
                            nowMs = nowMs,
                            dedupToken = dedupKey
                        )
                        activityEventRepository.recordEvent(
                            type = ActivityEventType.NOTIFICATION_POSTED,
                            title = title,
                            detail = body
                        )
                        telemetryClient?.recordAsync(
                            category = NotificationCategory.MOVIES_NEW_SEASON,
                            outcome = NotificationTelemetryOutcome.POSTED,
                            relevanceScore = seasonRel.score,
                            fatigueScore = fatigue,
                            localHour = currentHour,
                            explanation = seasonRel.reasons.joinToString(","),
                            timestampMs = nowMs
                        )
                        return true
                    }
                }
            }
        }

        // 3. Unwatched Watchlist Nudge
        val historySnapshot = dao.getWatchHistorySnapshot(50).filter { !it.isTrailer }
        val touchedCompositeIds = historySnapshot.map { it.compositeId }.toSet()
        val touchedCanonicalIds = historySnapshot.mapNotNull { it.canonicalId }.toSet()
        val wlOpenRate = prefs.categoryOpenRate(NotificationCategory.MOVIES_WATCHLIST.name)
        val rankedWl = watchlistSnapshot
            .asSequence()
            .filter { item ->
                (nowMs - item.addedAt) >= WATCHLIST_NUDGE_AGE_MS &&
                    !isMutedOrHidden(item.canonicalId, item.compositeId) &&
                    item.compositeId !in touchedCompositeIds &&
                    (item.canonicalId == null || item.canonicalId !in touchedCanonicalIds)
            }
            .map { item ->
                val ageDays = ((nowMs - item.addedAt).coerceAtLeast(0L)) / 86_400_000.0
                val rel = NotificationRelevanceEngine.score(
                    MovieNudgeSignals(
                        isCompleted = false,
                        isMutedOrHidden = isMutedOrHidden(item.canonicalId, item.compositeId),
                        isDisliked = isDisliked(item.canonicalId, item.compositeId),
                        progressFraction = 0.0,
                        daysSinceLastActivity = ageDays,
                        onWatchlist = true,
                        watchlistAgeDays = ageDays,
                        tasteAffinity = if (isLiked(item.canonicalId, item.compositeId)) 0.85 else 0.5,
                        categoryOpenRate = wlOpenRate,
                        newEpisodeAvailable = false,
                        categoryWeight = moviesWeight,
                    )
                )
                item to rel
            }
            .filter { it.second.eligible }
            .sortedByDescending { it.second.score }
            .toList()
        for ((wlCandidate, wlRel) in rankedWl) {
            val watchlistDecision = notificationGovernor.evaluate(
                category = NotificationCategory.MOVIES_WATCHLIST,
                prefs = prefs,
                nowMs = nowMs,
                currentHour = currentHour,
                postedTier3InCurrentWakeup = postedTier3InCurrentWakeup,
                relevanceScore = wlRel.score,
                engagementProfile = engagementProfile
            )
            if (watchlistDecision is GovernorDecision.Suppress) {
                telemetryClient?.recordAsync(
                    category = NotificationCategory.MOVIES_WATCHLIST,
                    outcome = NotificationTelemetryOutcome.SUPPRESSED,
                    suppressionReason = watchlistDecision.reason,
                    relevanceScore = wlRel.score,
                    fatigueScore = fatigue,
                    localHour = currentHour,
                    explanation = wlRel.reasons.joinToString(",").ifBlank { watchlistDecision.reason },
                    timestampMs = nowMs
                )
                break
            } else if (watchlistDecision is GovernorDecision.Allow) {
                val fallbackTitle = "From your watchlist: ${wlCandidate.title}"
                val fallbackBody = "You saved \"${wlCandidate.title}\" to watch later in Movies & TV."
                val ageDays = ((nowMs - wlCandidate.addedAt).coerceAtLeast(0L) / 86_400_000L).toInt()
                val (title, body, _) = generateContextualCopy(
                    itemsSummary = "Watchlist title: ${wlCandidate.title}, saved $ageDays days ago",
                    digestType = "MOVIES_WATCHLIST",
                    pendingCount = watchlistSnapshot.size,
                    topTopics = listOf("Watchlist", wlCandidate.title),
                    userName = prefs.userName,
                    fallbackTitle = fallbackTitle,
                    fallbackBody = fallbackBody
                )
                val dedupKey = "movies_wl:${wlCandidate.compositeId}"
                val posted = NotificationHelper.showMoviesSmartNudgeNotification(
                    context = appContext,
                    dedupKey = dedupKey,
                    notificationId = NotificationIds.moviesWatchlistNotificationId(wlCandidate.compositeId),
                    providerId = wlCandidate.providerId,
                    titleId = wlCandidate.titleId,
                    title = title,
                    body = body,
                    originTag = "MOVIES_WATCHLIST",
                    posterUrl = wlCandidate.posterUrl,
                    category = NotificationCategory.MOVIES_WATCHLIST
                )
                if (posted) {
                    userPreferencesRepository.recordMoviesNotificationPosted(nowMs)
                    userPreferencesRepository.setLastAutomaticNotificationDomain("MOVIES_TV")
                    notificationGovernor.recordTier3Posted(
                        category = NotificationCategory.MOVIES_WATCHLIST,
                        nowMs = nowMs,
                        dedupToken = dedupKey
                    )
                    activityEventRepository.recordEvent(
                        type = ActivityEventType.NOTIFICATION_POSTED,
                        title = title,
                        detail = body
                    )
                    telemetryClient?.recordAsync(
                        category = NotificationCategory.MOVIES_WATCHLIST,
                        outcome = NotificationTelemetryOutcome.POSTED,
                        relevanceScore = wlRel.score,
                        fatigueScore = fatigue,
                        localHour = currentHour,
                        explanation = wlRel.reasons.joinToString(","),
                        timestampMs = nowMs
                    )
                    return true
                }
            }
        }

        // 4. Relevant personalized discoveries & popular-title suggestions (ranked by user taste + rating)
        if (moviesRepository != null) {
            val preferredGenres = buildMap<String, Int> {
                watchlistSnapshot.forEach { wl ->
                    wl.genresCsv?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotBlank() }?.forEach { g ->
                        put(g, (get(g) ?: 0) + 2)
                    }
                }
            }
            val preferredKinds = buildMap<String, Int> {
                historySnapshot.forEach { h -> put(h.kind, (get(h.kind) ?: 0) + 2) }
                watchlistSnapshot.forEach { w -> put(w.kind, (get(w.kind) ?: 0) + 1) }
            }
            val cachedFeed = runCatching { moviesRepository.getCachedHomeFeedWithinStaleCeiling() }.getOrNull()?.feed
            val rankedDiscoveryPool = buildList {
                if (cachedFeed != null) {
                    addAll(cachedFeed.featuredBanners)
                    addAll(cachedFeed.sections.flatMap { it.items })
                }
            }
                .distinctBy { it.stableMediaKey }
                .filter { item ->
                    val cid = item.canonicalId ?: "${item.providerId}:${item.id}"
                    !isMutedOrHidden(item.canonicalId, cid, item.stableMediaKey) &&
                        !isDisliked(item.canonicalId, cid) &&
                        cid !in touchedCompositeIds &&
                        item.compositeId !in touchedCompositeIds &&
                        item.compositeId !in watchlistByComposite &&
                        (item.canonicalId == null || (item.canonicalId !in touchedCanonicalIds && item.canonicalId !in watchlistByCanonical))
                }
                .sortedByDescending { item ->
                    val genreScore = item.genres.sumOf { g -> preferredGenres[g.trim().lowercase()] ?: 0 } * 0.15
                    val kindScore = (preferredKinds[item.kind.wireValue] ?: 0).coerceAtMost(5) * 0.04
                    val ratingScore = ((item.rating ?: 6.5) / 10.0).coerceIn(0.0, 1.0) * 0.45
                    val likedBonus = if (isLiked(item.canonicalId, item.compositeId)) 0.2 else 0.0
                    genreScore + kindScore + ratingScore + likedBonus
                }

            if (rankedDiscoveryPool.isNotEmpty()) {
                val discoveryDecision = notificationGovernor.evaluate(
                    category = NotificationCategory.MOVIES_DISCOVERY,
                    prefs = prefs,
                    nowMs = nowMs,
                    currentHour = currentHour,
                    postedTier3InCurrentWakeup = postedTier3InCurrentWakeup,
                    relevanceScore = (0.72 * moviesWeight).coerceIn(0.0, 1.0),
                    engagementProfile = engagementProfile
                )
                if (discoveryDecision is GovernorDecision.Allow) {
                    for (discoveryCandidate in rankedDiscoveryPool.take(10)) {
                        val hasPersonalizedMatch = discoveryCandidate.genres.any { g ->
                            (preferredGenres[g.trim().lowercase()] ?: 0) > 0
                        }
                        val fallbackTitle = if (hasPersonalizedMatch) {
                            "Picked for you: ${discoveryCandidate.title}"
                        } else {
                            "Popular in Movies & TV: ${discoveryCandidate.title}"
                        }
                        val fallbackBody = buildString {
                            append("\"${discoveryCandidate.title}\"")
                            discoveryCandidate.releaseYear?.let { append(" ($it)") }
                            if (hasPersonalizedMatch) {
                                append(" matches your recent interests in Laterbox.")
                            } else {
                                append(" is trending in Laterbox Movies & TV.")
                            }
                        }
                        val (title, body, _) = generateContextualCopy(
                            itemsSummary = "Discovery: ${discoveryCandidate.title}" +
                                (discoveryCandidate.releaseYear?.let { " ($it)" } ?: "") +
                                (discoveryCandidate.genres.take(2).takeIf { it.isNotEmpty() }?.joinToString(", ", " — ") ?: ""),
                            digestType = "MOVIES_DISCOVERY",
                            pendingCount = rankedDiscoveryPool.size,
                            topTopics = listOf("Movies & TV", discoveryCandidate.title),
                            userName = prefs.userName,
                            fallbackTitle = fallbackTitle,
                            fallbackBody = fallbackBody
                        )
                        val compositeId = "${discoveryCandidate.providerId}:${discoveryCandidate.id}"
                        val dedupKey = "movies_discovery:$compositeId:${nowMs / (7L * 86_400_000L)}"
                        val posted = NotificationHelper.showMoviesSmartNudgeNotification(
                            context = appContext,
                            dedupKey = dedupKey,
                            notificationId = NotificationIds.moviesDiscoveryNotificationId(compositeId),
                            providerId = discoveryCandidate.providerId,
                            titleId = discoveryCandidate.id,
                            title = title,
                            body = body,
                            originTag = "MOVIES_DISCOVERY",
                            posterUrl = discoveryCandidate.posterUrl,
                            category = NotificationCategory.MOVIES_DISCOVERY
                        )
                        if (posted) {
                            userPreferencesRepository.recordMoviesNotificationPosted(nowMs)
                            userPreferencesRepository.setLastAutomaticNotificationDomain("MOVIES_TV")
                            notificationGovernor.recordTier3Posted(
                                category = NotificationCategory.MOVIES_DISCOVERY,
                                nowMs = nowMs,
                                dedupToken = dedupKey
                            )
                            activityEventRepository.recordEvent(
                                type = ActivityEventType.NOTIFICATION_POSTED,
                                title = title,
                                detail = body
                            )
                            telemetryClient?.recordAsync(
                                category = NotificationCategory.MOVIES_DISCOVERY,
                                outcome = NotificationTelemetryOutcome.POSTED,
                                relevanceScore = 0.72,
                                fatigueScore = fatigue,
                                localHour = currentHour,
                                explanation = if (hasPersonalizedMatch) "personalized_discovery" else "popular_discovery",
                                timestampMs = nowMs
                            )
                            return true
                        }
                    }
                }
            }
        }

        return false
    }

    /**
     * Runs one automatic notification cycle independently of Custom Smart Reminder alarms,
     * alternating domain priority between Inbox and Movies & TV to prevent starvation.
     */
    suspend fun runAutomaticNotificationsCycle(
        moviesRepository: MoviesRepository? = null,
        nowMs: Long = System.currentTimeMillis(),
        currentHour: Int = currentHourOfDay()
    ): Boolean {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        if (!prefs.defaultNotificationsEnabled) return false
        if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled()) return false

        runCatching { evaluateAndNotifyAppHealthIfNeeded(nowMs = nowMs, currentHour = currentHour) }

        val preferInboxFirst = prefs.lastAutomaticNotificationDomain == "MOVIES_TV"
        return if (preferInboxFirst) {
            val postedInbox = runCatching {
                maybeSendContextualSummaryOrTip(nowMs = nowMs, currentHour = currentHour, postedTier3InCurrentWakeup = false)
            }.getOrDefault(false)
            if (postedInbox) return true
            runCatching {
                maybeNotifyMoviesAndTv(
                    moviesRepository = moviesRepository,
                    nowMs = nowMs,
                    currentHour = currentHour,
                    postedTier3InCurrentWakeup = false
                )
            }.getOrDefault(false)
        } else {
            val postedMovies = runCatching {
                maybeNotifyMoviesAndTv(
                    moviesRepository = moviesRepository,
                    nowMs = nowMs,
                    currentHour = currentHour,
                    postedTier3InCurrentWakeup = false
                )
            }.getOrDefault(false)
            if (postedMovies) return true
            runCatching {
                maybeSendContextualSummaryOrTip(nowMs = nowMs, currentHour = currentHour, postedTier3InCurrentWakeup = false)
            }.getOrDefault(false)
        }
    }

    private fun currentHourOfDay(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

    companion object {
        private const val AI_COPY_TIMEOUT_MS = 3_500L
        const val HEALTH_ALERT_COOLDOWN_MS = NotificationGovernor.HEALTH_ALERT_COOLDOWN_MS
        const val SUMMARY_COOLDOWN_MS = NotificationGovernor.SUMMARY_COOLDOWN_MS
        const val TIP_COOLDOWN_MS = NotificationGovernor.TIP_COOLDOWN_MS
        const val MOVIES_NUDGE_COOLDOWN_MS = NotificationGovernor.MOVIES_NUDGE_COOLDOWN_MS
        const val CONTINUE_WATCHING_STALE_MS = 6L * 60L * 60L * 1000L
        const val WATCHLIST_NUDGE_AGE_MS = 24L * 60L * 60L * 1000L

        val TIP_CATALOG: List<ContextualTip> = listOf(
            ContextualTip(
                id = "tip_assistant_search",
                title = "Ask your Laterbox assistant",
                body = "Type in the Inbox bar to search your saved links, check media errors, or summarize what's unread.",
                destination = "chat"
            ),
            ContextualTip(
                id = "tip_capture_selection",
                title = "Save links faster from any app",
                body = "Use Share to Laterbox, or turn on the Accessibility floating Save pill in Capture & Shortcuts.",
                destination = "settings/capture_shortcuts"
            ),
            ContextualTip(
                id = "tip_audio_only_download",
                title = "Save audio tracks from videos",
                body = "Open any video link in Laterbox to choose lower data resolutions or extract audio-only formats.",
                destination = "inbox"
            ),
            ContextualTip(
                id = "tip_wifi_download_policy",
                title = "Control cellular data for large media",
                body = "You can require Wi-Fi for downloads over 20 MB in Settings → Media & Downloads.",
                destination = "settings/media_downloads"
            ),
            ContextualTip(
                id = "tip_quiet_hours",
                title = "Keep nights peaceful with Quiet Hours",
                body = "Adjust when contextual alerts and summaries are muted in Settings → Reminders & AI.",
                destination = "settings/reminders_ai"
            )
        )

        fun selectNextUnshownTip(shownTipIds: Set<String>): ContextualTip? =
            TIP_CATALOG.firstOrNull { !shownTipIds.contains(it.id) }
    }
}
