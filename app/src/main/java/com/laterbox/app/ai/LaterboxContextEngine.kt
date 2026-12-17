package com.laterbox.app.ai

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.SavedLinkWithCollection
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.ActivityEventRepository
import com.laterbox.app.diagnostics.AppHealthChecker
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.media.data.adapters.ytdlp.QuickJsHelper
import com.laterbox.app.media.data.adapters.ytdlp.YtDlpInitState
import com.laterbox.app.media.data.adapters.ytdlp.YtDlpRuntimeManager
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.remoteconfig.RemoteConfigManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class BuiltAssistantContext(
    val systemInstruction: String,
    val contextBlock: String,
    val capabilitySnapshot: CapabilitySnapshot = CapabilitySnapshot()
)

class LaterboxContextEngine(
    private val database: LaterboxDatabase,
    private val activityEventRepository: ActivityEventRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val appHealthChecker: AppHealthChecker? = null,
    private val ytDlpRuntimeManager: YtDlpRuntimeManager? = null,
    private val appContext: Context? = null,
    private val remoteConfigManager: RemoteConfigManager? = null,
    private val userUnderstandingRepository: UserUnderstandingRepository? = null,
    private val eiClient: com.laterbox.app.intelligence.LaterboxEiClient? = null
) {

    suspend fun buildContextForPrompt(
        prompt: String,
        pinnedContext: AssistantContextPayload? = null,
        rollingSummary: String? = null
    ): BuiltAssistantContext = withContext(Dispatchers.IO) {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val keywords = extractKeywords(prompt)
        val lowerPrompt = prompt.lowercase()
        val asksAboutArchive = lowerPrompt.contains("archive") || lowerPrompt.contains("archived") || lowerPrompt.contains("old link")
        val asksAboutHealth = lowerPrompt.contains("health") || lowerPrompt.contains("diagnostic") ||
            lowerPrompt.contains("broken") || lowerPrompt.contains("not working") ||
            lowerPrompt.contains("error") || lowerPrompt.contains("bug") || lowerPrompt.contains("troubleshoot")

        val linkDao = database.savedLinkDao()
        val inboxCountDef = async { try { linkDao.getInboxCount() } catch (_: Throwable) { 0 } }
        val archivedCountDef = async { try { linkDao.getArchivedCount() } catch (_: Throwable) { 0 } }
        val archivedLinksDef = async {
            if (!asksAboutArchive) emptyList()
            else try { linkDao.getArchivedLinks().first().take(15) } catch (_: Throwable) { emptyList() }
        }
        val memoriesDef = async {
            try { database.chatDao().getAssistantMemoriesSnapshot(limit = 15) } catch (_: Throwable) { emptyList() }
        }
        val candidateLinksDef = async {
            try {
                val recent = linkDao.getRecentInboxLinksSnapshot(limit = 20)
                if (keywords.isEmpty()) recent
                else {
                    val matched = keywords.take(4).flatMap { kw ->
                        linkDao.searchInboxLinksSnapshot(kw, limit = 10)
                    }
                    (matched + recent).distinctBy { it.link.id }
                }
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val inspectionsDef = async {
            try {
                database.mediaInspectionDao().getRecentInspectionsSnapshot(15)
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val downloadTasksDef = async {
            try {
                database.downloadTaskDao().getRecentTasksSnapshot(15)
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val downloadedAssetCountDef = async {
            try {
                database.downloadedAssetDao().getAssetCount().first()
            } catch (_: Throwable) {
                0
            }
        }
        val storedDocumentAssetsDef = async {
            try {
                database.downloadedAssetDao().filterAssets(MediaType.DOCUMENT.name, "").first()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val offlineMovieAssetsDef = async {
            try {
                database.downloadedAssetDao().filterAssetsByCategory("MOVIES", "").first()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val collectionsListDef = async {
            try {
                database.collectionDao().getCollectionsWithCounts().first()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val watchlistItemsDef = async {
            try {
                database.moviesDao().observeWatchlist().first()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val viewingHistoryDef = async {
            try {
                database.moviesDao().observeViewingHistory(30).first()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val recentlyViewedDef = async {
            try {
                database.moviesDao().getRecentlyViewedSnapshot(20)
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val trailerHistoryDef = async {
            try {
                database.moviesDao().observeTrailerHistory(10).first()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val recentSearchesDef = async {
            try {
                database.moviesDao().observeRecentSearches(10).first()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val likedTitlesDef = async {
            try {
                database.intelligenceDao().getAllTitleFeedbackSnapshot()
                    .filter { it.reaction.equals("LIKE", ignoreCase = true) }
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val activeMovieRemindersDef = async {
            try {
                database.moviesDao().getActiveViewingRemindersSnapshot()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val seriesPrefsDef = async {
            try {
                database.moviesDao().getAllSeriesPreferencesSnapshot()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val collectionMediaDef = async {
            try {
                database.moviesDao().getCollectionMediaSnapshot(50)
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val recentNotificationsDef = async {
            try {
                database.notificationHistoryDao().getRecentHistorySnapshot(8)
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val recentEventsDef = async {
            try {
                activityEventRepository.getRecentEvents(15)
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val healthReportDef = async {
            if (!asksAboutHealth) null
            else try {
                appHealthChecker?.runCheck()
            } catch (_: Throwable) {
                null
            }
        }

        val inboxCount = inboxCountDef.await()
        val archivedCount = archivedCountDef.await()
        val archivedLinks = archivedLinksDef.await()
        val savedMemories = memoriesDef.await()
        val candidateLinks = candidateLinksDef.await()
        val rankedLinks = rankRelevantLinks(candidateLinks, keywords, maxItems = 10)
        val inspections = inspectionsDef.await()
        val downloadTasks = downloadTasksDef.await()
        val downloadedAssetCount = downloadedAssetCountDef.await()
        val storedDocumentAssets = storedDocumentAssetsDef.await()
        val storedDocumentCount = storedDocumentAssets.size
        val offlineMovieAssets = offlineMovieAssetsDef.await()
        val collectionsList = collectionsListDef.await()
        val watchlistItems = watchlistItemsDef.await()
        val viewingHistory = viewingHistoryDef.await()
        val recentlyViewed = recentlyViewedDef.await()
        val trailerHistory = trailerHistoryDef.await()
        val recentSearches = recentSearchesDef.await()
        val likedTitles = likedTitlesDef.await()
        val activeMovieReminders = activeMovieRemindersDef.await()
        val seriesPrefs = seriesPrefsDef.await()
        val collectionMedia = collectionMediaDef.await()
        val recentNotifications = recentNotificationsDef.await()
        val recentEvents = recentEventsDef.await()
        val healthReport = healthReportDef.await()

        val ytDlpState = ytDlpRuntimeManager?.ytDlpState?.value
        val ffmpegState = ytDlpRuntimeManager?.ffmpegState?.value
        val ytDlpVersion = when (ytDlpState) {
            is YtDlpInitState.Initialized -> ytDlpState.version ?: prefs.ytDlpVersion.ifBlank { null }
            else -> prefs.ytDlpVersion.ifBlank { null }
        }
        val quickJsInfo = appContext?.let {
            try {
                QuickJsHelper.inspectQuickJsRuntime(it)
            } catch (_: Throwable) {
                null
            }
        }
        val quickJsReady = quickJsInfo?.isAvailable ?: false
        val quickJsVersion = quickJsInfo?.version?.takeIf { it != "unknown" }?.let { ver ->
            if (!quickJsInfo.identity.isNullOrBlank() && quickJsInfo.identity != "unknown") "${quickJsInfo.identity} $ver" else ver
        }
        val exportFolderWritable = if (!prefs.customExportDirectoryUri.isNullOrBlank() && appContext != null) {
            try {
                val tree = DocumentFile.fromTreeUri(appContext, Uri.parse(prefs.customExportDirectoryUri))
                tree != null && tree.exists() && tree.canWrite()
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
        val nonTrailerHistory = viewingHistory.filter { !it.isTrailer }
        val inProgressHistory = nonTrailerHistory.filterNot { h ->
            com.laterbox.app.movies.domain.engine.PlaybackProgressClassifier.isEntityCompleted(h)
        }
        val completedHistory = nonTrailerHistory.filter { h ->
            com.laterbox.app.movies.domain.engine.PlaybackProgressClassifier.isEntityCompleted(h)
        }
        val quietHoursSummary = if (prefs.quietHoursEnabled) {
            "%02d:00–%02d:00".format(prefs.quietHoursStartHour, prefs.quietHoursEndHour)
        } else {
            "Disabled"
        }
        val rc = remoteConfigManager?.currentConfig
        val onlineServicesPaused = rc?.maintenance?.isOnlineServicesPaused == true
        val remoteMoviesTvEnabled = rc?.isFeatureEnabled(RemoteCapabilities.KEY_MOVIES_TV) ?: true
        val remoteProviderMoviebox = rc?.isFeatureEnabled(RemoteCapabilities.KEY_PROVIDER_MOVIEBOX) ?: true
        val remoteProviderInternetArchive = rc?.isFeatureEnabled(RemoteCapabilities.KEY_PROVIDER_INTERNET_ARCHIVE) ?: true
        val remoteProviderTvmaze = rc?.isFeatureEnabled(RemoteCapabilities.KEY_PROVIDER_TVMAZE) ?: true
        val remoteMoviesRecommendations = rc?.isFeatureEnabled(RemoteCapabilities.KEY_MOVIES_RECOMMENDATIONS) ?: true
        val remotePlayerIntroSkip = rc?.isFeatureEnabled(RemoteCapabilities.KEY_PLAYER_INTRO_SKIP) ?: true
        val remoteAssistantEnabled = rc?.isFeatureEnabled(RemoteCapabilities.KEY_AI_ASSISTANT) ?: true
        val remoteSmartRemindersEnabled = rc?.isFeatureEnabled(RemoteCapabilities.KEY_SMART_REMINDERS) ?: true
        val remoteExperienceIntelligence = rc?.isFeatureEnabled(RemoteCapabilities.KEY_EXPERIENCE_INTELLIGENCE) ?: true

        val activeProviderNames = buildList {
            if (remoteProviderMoviebox) add("Laterbox Catalogue")
            if (remoteProviderInternetArchive) add("Classic Film Catalogue")
            if (remoteProviderTvmaze) add("TV Episode Guide")
        }
        val moviesProvidersSummary = when {
            onlineServicesPaused -> "Paused during maintenance (offline library available)"
            !remoteMoviesTvEnabled -> "Disabled"
            activeProviderNames.isEmpty() -> "None (all online catalogue providers disabled)"
            else -> activeProviderNames.joinToString(", ")
        }

        val capabilitySnapshot = CapabilitySnapshot(
            ytDlpState = ytDlpState?.name ?: "NOT_INITIALIZED",
            ytDlpVersion = ytDlpVersion,
            quickJsReady = quickJsReady,
            quickJsVersion = quickJsVersion,
            ffmpegState = ffmpegState?.name ?: "NOT_INITIALIZED",
            youtubeTranscriptsReady = ytDlpState !is YtDlpInitState.Failed,
            storedDocumentCount = storedDocumentCount,
            configuredExportFolderName = prefs.customExportDirectoryName?.let { sanitize(it, 60) },
            configuredExportFolderWritable = exportFolderWritable,
            assistantEnabled = prefs.assistantEnabled && remoteAssistantEnabled,
            smartRemindersEnabled = prefs.smartRemindersEnabled && remoteSmartRemindersEnabled,
            quietHoursSummary = quietHoursSummary,
            moviesProvidersSummary = moviesProvidersSummary,
            moviesWatchlistCount = watchlistItems.size,
            moviesInProgressCount = inProgressHistory.size,
            moviesCompletedCount = completedHistory.size,
            moviesOfflineCount = offlineMovieAssets.size,
            collectionsCount = collectionsList.size,
            moviesActiveRemindersCount = activeMovieReminders.size,
            clientVersionCode = com.laterbox.app.BuildConfig.VERSION_CODE,
            clientVersionName = com.laterbox.app.BuildConfig.VERSION_NAME,
            onlineServicesPaused = onlineServicesPaused,
            moviesTvEnabled = remoteMoviesTvEnabled,
            providerMovieboxEnabled = remoteProviderMoviebox,
            providerInternetArchiveEnabled = remoteProviderInternetArchive,
            providerTvmazeEnabled = remoteProviderTvmaze,
            moviesRecommendationsEnabled = remoteMoviesRecommendations,
            playerIntroSkipEnabled = remotePlayerIntroSkip
        )
        val evaluatedCapabilities = AppCapabilityRegistry.evaluateCapabilities(capabilitySnapshot)
        val asksAboutAllCapabilities = listOf(
            "what can you", "capabilit", "all features", "what does laterbox", "support", "help"
        ).any { lowerPrompt.contains(it) }
        val scopedCapabilities = if (asksAboutAllCapabilities) {
            evaluatedCapabilities
        } else {
            val selected = evaluatedCapabilities.filter { item ->
                item.status != CapabilityAvailability.SUPPORTED ||
                    keywords.any { kw ->
                        item.title.contains(kw, ignoreCase = true) ||
                            item.section.contains(kw, ignoreCase = true) ||
                            item.id.contains(kw, ignoreCase = true) ||
                            item.description.contains(kw, ignoreCase = true)
                    }
            }
            selected.ifEmpty { evaluatedCapabilities.take(3) }
        }
        var tasteSourceLabel = "On-Device Taste Profile"
        val optInTasteSummary = if (
            prefs.assistantPersonalContextEnabled &&
            remoteExperienceIntelligence
        ) {
            val localSummary = runCatching {
                userUnderstandingRepository?.buildPrivacySafeAssistantSummary().orEmpty()
            }.getOrDefault("")
            val cloudContext = if (!onlineServicesPaused && eiClient != null) {
                runCatching {
                    kotlinx.coroutines.withTimeoutOrNull(800L) {
                        eiClient.getAssistantContext(
                            personalContextEnabled = true,
                            remoteIntelligenceEnabled = remoteExperienceIntelligence,
                            intentHint = sanitize(prompt, 160),
                            maxItems = 8
                        ).getOrNull()
                    }
                }.getOrNull()
            } else null
            if (cloudContext != null && cloudContext.permitted && cloudContext.summaryBlock.isNotBlank()) {
                tasteSourceLabel = "Cloud Taste Profile"
                buildString {
                    append(cloudContext.summaryBlock.trim())
                    if (cloudContext.explicitLikes.isNotEmpty()) {
                        append(" Likes: ${cloudContext.explicitLikes.take(5).joinToString(", ")}.")
                    }
                    if (cloudContext.explicitDislikes.isNotEmpty()) {
                        append(" Dislikes: ${cloudContext.explicitDislikes.take(5).joinToString(", ")}.")
                    }
                    if (cloudContext.interests.isNotEmpty()) {
                        append(" Interests: ${cloudContext.interests.take(5).joinToString(", ")}.")
                    }
                }
            } else {
                localSummary
            }
        } else {
            ""
        }

        val asksForDeepContent = listOf(
            "transcript", "caption", "full article", "summarize the video", "what did they say",
            "read the whole", "word for word", "entire page", "full text"
        ).any { lowerPrompt.contains(it) }

        val rankedWatchlist = rankByKeywords(watchlistItems, keywords, 8) { w ->
            "${w.title} ${w.kind} ${w.genresCsv} ${w.summary.orEmpty()}"
        }
        val rankedHistory = rankByKeywords(nonTrailerHistory, keywords, 8) { h ->
            "${h.title} ${h.kind} ${h.episodeLabel.orEmpty()}"
        }
        val rankedRecentlyViewed = rankByKeywords(recentlyViewed, keywords, 8) { rv ->
            "${rv.title} ${rv.kind} ${rv.genresCsv}"
        }
        val rankedLikedTitles = rankByKeywords(likedTitles, keywords, 8) { lt ->
            "${lt.title} ${lt.kind} ${lt.genresCsv}"
        }
        val collectionNameById = collectionsList.associate { it.id to it.name }
        val rankedCollectionMedia = rankByKeywords(collectionMedia, keywords, 10) { cm ->
            "${cm.title} ${cm.kind} ${collectionNameById[cm.collectionId].orEmpty()}"
        }
        val rankedTrailers = rankByKeywords(trailerHistory, keywords, 6) { tr ->
            "${tr.title} ${tr.kind}"
        }
        val mutedSeriesCount = seriesPrefs.count { it.remindersMuted }

        val contextBlock = buildString {
            val nowMs = System.currentTimeMillis()
            val zoneId = java.time.ZoneId.systemDefault()
            val zonedNow = java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs), zoneId)
            appendLine("=== LATERBOX USER CONTEXT SNAPSHOT ===")
            appendLine("Current local time: $zonedNow (timezone=${zoneId.id}, currentEpochMillis=$nowMs)")
            if (prefs.userName.isNotBlank()) {
                appendLine("User name: ${sanitize(prefs.userName, 40)}")
            }
            if (optInTasteSummary.isNotBlank()) {
                appendLine("$tasteSourceLabel: ${sanitize(optInTasteSummary, 600)}")
            }
            if (savedMemories.isNotEmpty()) {
                appendLine("Saved Personal Memories (user-editable):")
                for (mem in savedMemories.take(15)) {
                    appendLine("- ${sanitize(mem.note, 180)}")
                }
            }
            if (pinnedContext != null) {
                val cleanPinned = pinnedContext.sanitized()
                appendLine("\nPinned Thread Context (active focal item for this conversation):")
                appendLine("- kind=${cleanPinned.kind.displayLabel} title=\"${sanitize(cleanPinned.title, 120)}\" targetId=${sanitize(cleanPinned.targetId, 80)}")
                cleanPinned.subtitle?.let { appendLine("  subtitle=\"${sanitize(it, 100)}\"") }
                cleanPinned.providerId?.let { appendLine("  providerId=$it mediaKind=${cleanPinned.mediaKind ?: "unknown"}") }
                cleanPinned.url?.let { appendLine("  url=${sanitize(it, 240)}") }
                cleanPinned.excerpt?.let { appendLine("  excerpt=\"${sanitize(it, 2400)}\"") }
            }
            if (!rollingSummary.isNullOrBlank()) {
                appendLine("\nRolling Conversation Summary (earlier turns in this thread):")
                appendLine(sanitize(rollingSummary, 1400))
            }
            appendLine(
                "Library summary: $inboxCount inbox links, $archivedCount archived links, " +
                    "${collectionsList.size} collections (${collectionMedia.size} Movies & TV items), $downloadedAssetCount downloaded media files " +
                    "($storedDocumentCount saved documents, ${offlineMovieAssets.size} offline movies/episodes), " +
                    "${watchlistItems.size} Movies & TV watchlist items, ${activeMovieReminders.size} Movies & TV reminders" +
                    (if (mutedSeriesCount > 0) ", $mutedSeriesCount muted series." else ".")
            )
            if (onlineServicesPaused) {
                val maintMsg = rc?.maintenance?.message?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "Online services are temporarily paused during maintenance."
                appendLine("Maintenance notice: ${sanitize(maintMsg, 200)}")
            }
            appendLine()
            appendLine(AppCapabilityRegistry.formatLiveCapabilitiesBlock(capabilitySnapshot))
            appendLine()
            appendLine(AppCapabilityRegistry.formatEvaluatedCapabilitiesBlock(scopedCapabilities))
            val omittedCount = evaluatedCapabilities.size - scopedCapabilities.size
            if (omittedCount > 0) {
                appendLine("- ($omittedCount additional capabilities are SUPPORTED and available.)")
            }

            if (healthReport != null) {
                appendLine()
                appendLine("App Health Summary:")
                appendLine(
                    "- Status=${healthReport.overallStatus.name} | " +
                        "ytDlp=${sanitize(healthReport.ytDlpStateLabel, 24)} | " +
                        "ffmpeg=${sanitize(healthReport.ffmpegStateLabel, 24)} | " +
                        "quickJs=${if (healthReport.quickJsAvailable) "available" else "missing"} | " +
                        "storageFreeMb=${healthReport.availableStorageMb()} | " +
                        "network=${when { healthReport.isNetworkValidated -> "validated"; healthReport.isNetworkConnected -> "connected"; else -> "offline" }} | " +
                        "notifications=${if (healthReport.notificationsEnabled) "enabled" else "disabled"} | " +
                        "exactAlarms=${if (healthReport.exactAlarmsAllowed) "allowed" else "restricted"} | " +
                        "failedInspections=${healthReport.failedInspectionsCount} | " +
                        "failedDownloads=${healthReport.failedDownloadsCount}"
                )
                for (issue in healthReport.issues.take(5)) {
                    appendLine("- [${issue.severity.name}] ${sanitize(issue.title, 80)}: ${sanitize(issue.summary, 120)} (Fix: ${sanitize(issue.suggestedFix, 100)})")
                }
            }

            val explicitlyRequestsCollections = EXPLICIT_COLLECTION_LIST_REGEX.containsMatchIn(lowerPrompt)
            val matchedCollections = collectionsList.filter { col ->
                collectionMatchesPrompt(col.name, keywords, explicitlyRequestsCollections)
            }
            if (matchedCollections.isNotEmpty()) {
                val colSlice = matchedCollections.take(10)
                appendLine("\nCollections (max ${colSlice.size}):")
                for (col in colSlice) {
                    appendLine("- [collectionId=${col.id}] name=\"${sanitize(col.name, 50)}\" items=${col.itemCount}")
                }
            }

            if (rankedLinks.isNotEmpty()) {
                appendLine("\nRelevant & recent saved links (max ${rankedLinks.size}):")
                for (item in rankedLinks) {
                    val l = item.link
                    val visibleCols = item.collections
                        .filter { col -> collectionMatchesPrompt(col.name, keywords, explicitlyRequestsCollections) }
                        .joinToString(", ") { sanitize(it.name, 50) }
                    val linkDateFmt = java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.US)
                    val statusFlags = buildList {
                        if (!l.isRead) add("unread") else add("read")
                        if (l.reminderAt != null && !l.nudgeDismissed) {
                            add("reminder=${linkDateFmt.format(java.util.Date(l.reminderAt))}")
                        }
                    }.joinToString(", ")
                    append("- [linkId=${l.id}] title=\"${sanitize(l.title, 80)}\" domain=${sanitize(l.domain, 40)} url=${sanitize(l.originalUrl, 120)} type=${l.contentType.name} status=($statusFlags)")
                    if (visibleCols.isNotEmpty()) {
                        append(" collections=[$visibleCols]")
                    }
                    if (!l.personalNote.isNullOrBlank()) {
                        append(" note=\"${sanitize(l.personalNote, 120)}\"")
                    }
                    if (!l.description.isNullOrBlank()) {
                        append(" desc=\"${sanitize(l.description, 120)}\"")
                    }
                    appendLine()
                }
            }

            if (archivedLinks.isNotEmpty()) {
                val rankedArchived = rankRelevantLinks(archivedLinks, keywords, maxItems = 8)
                if (rankedArchived.isNotEmpty()) {
                    appendLine("\nArchived saved links (max ${rankedArchived.size}):")
                    for (item in rankedArchived) {
                        val l = item.link
                        append("- [linkId=${l.id}] title=\"${sanitize(l.title, 80)}\" domain=${sanitize(l.domain, 40)} status=(archived)")
                        if (!l.personalNote.isNullOrBlank()) append(" note=\"${sanitize(l.personalNote, 100)}\"")
                        appendLine()
                    }
                }
            }

            if (rankedWatchlist.isNotEmpty()) {
                appendLine("\nMovies & TV Watchlist (max ${rankedWatchlist.size}):")
                for (w in rankedWatchlist) {
                    append("- [providerId=${sanitize(w.providerId, 30)} titleId=${sanitize(w.titleId, 60)}] ")
                    append("title=\"${sanitize(w.title, 70)}\" kind=${w.kind}")
                    w.releaseYear?.let { append(" year=$it") }
                    if (w.genresCsv.isNotBlank()) append(" genres=\"${sanitize(w.genresCsv, 60)}\"")
                    appendLine()
                }
            }

            val rankedContinueWatching = rankByKeywords(inProgressHistory, keywords, 6) { h ->
                "${h.title} ${h.kind} ${h.episodeLabel.orEmpty()}"
            }
            if (rankedContinueWatching.isNotEmpty()) {
                appendLine("\nMovies & TV Watch History — Continue Watching (in-progress, max ${rankedContinueWatching.size}):")
                for (h in rankedContinueWatching) {
                    val pct = if (h.durationMs > 0L) ((h.positionMs * 100L) / h.durationMs).coerceIn(0L, 100L) else 0L
                    append("- [providerId=${sanitize(h.providerId, 30)} titleId=${sanitize(h.titleId, 60)}] ")
                    append("title=\"${sanitize(h.title, 70)}\" kind=${h.kind}")
                    if (h.seasonNumber != null && h.episodeNumber != null) {
                        append(" S${h.seasonNumber}E${h.episodeNumber}")
                    }
                    appendLine(" progress=${pct}%")
                }
            }

            val rankedCompleted = rankByKeywords(completedHistory, keywords, 5) { h ->
                "${h.title} ${h.kind} ${h.episodeLabel.orEmpty()}"
            }
            if (rankedCompleted.isNotEmpty()) {
                appendLine("\nMovies & TV Completed History (max ${rankedCompleted.size}):")
                for (h in rankedCompleted) {
                    append("- [providerId=${sanitize(h.providerId, 30)} titleId=${sanitize(h.titleId, 60)}] ")
                    append("title=\"${sanitize(h.title, 70)}\" kind=${h.kind} status=completed")
                    if (h.rewatchCount > 0) append(" rewatches=${h.rewatchCount}")
                    appendLine()
                }
            }

            if (rankedRecentlyViewed.isNotEmpty()) {
                appendLine("\nMovies & TV Recently Viewed / Opened Detail Pages (max ${rankedRecentlyViewed.size}):")
                for (rv in rankedRecentlyViewed) {
                    append("- [providerId=${sanitize(rv.providerId, 30)} titleId=${sanitize(rv.titleId, 60)}] ")
                    append("title=\"${sanitize(rv.title, 70)}\" kind=${rv.kind}")
                    rv.releaseYear?.let { append(" year=$it") }
                    appendLine()
                }
            }

            if (rankedLikedTitles.isNotEmpty()) {
                appendLine("\nMovies & TV Liked Titles (max ${rankedLikedTitles.size}):")
                for (lt in rankedLikedTitles) {
                    append("- [providerId=${sanitize(lt.providerId, 30)} titleId=${sanitize(lt.titleId, 60)}] ")
                    append("title=\"${sanitize(lt.title, 70)}\" kind=${lt.kind}")
                    if (lt.genresCsv.isNotBlank()) append(" genres=\"${sanitize(lt.genresCsv, 60)}\"")
                    appendLine()
                }
            }

            if (rankedCollectionMedia.isNotEmpty()) {
                appendLine("\nMovies & TV Items in Collections (max ${rankedCollectionMedia.size}):")
                for (cm in rankedCollectionMedia) {
                    val colName = collectionNameById[cm.collectionId]?.let { sanitize(it, 40) } ?: "Collection"
                    append("- [providerId=${sanitize(cm.providerId, 30)} titleId=${sanitize(cm.titleId, 60)}] ")
                    append("title=\"${sanitize(cm.title, 70)}\" kind=${cm.kind} collection=\"$colName\"")
                    cm.releaseYear?.let { append(" year=$it") }
                    appendLine()
                }
            }

            if (rankedTrailers.isNotEmpty()) {
                appendLine("\nMovies & TV Watched Trailers (max ${rankedTrailers.size}):")
                for (tr in rankedTrailers) {
                    append("- [providerId=${sanitize(tr.providerId, 30)} titleId=${sanitize(tr.titleId, 60)}] ")
                    appendLine("title=\"${sanitize(tr.title, 70)}\" kind=${tr.kind}")
                }
            }

            if (recentSearches.isNotEmpty()) {
                val cleanSearches = recentSearches.map { sanitize(it, 50) }.filter { it.isNotBlank() }.distinct().take(8)
                if (cleanSearches.isNotEmpty()) {
                    appendLine("\nRecent Movies & TV Searches: ${cleanSearches.joinToString(", ")}")
                }
            }

            if (activeMovieReminders.isNotEmpty()) {
                val reminderSlice = activeMovieReminders.take(5)
                val dateFmt = java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.US)
                appendLine("\nMovies & TV Viewing Reminders (max ${reminderSlice.size}):")
                for (rem in reminderSlice) {
                    append("- [providerId=${sanitize(rem.providerId, 30)} titleId=${sanitize(rem.titleId, 60)}] ")
                    append("title=\"${sanitize(rem.title, 70)}\" triggerAt=\"${dateFmt.format(java.util.Date(rem.triggerAtMillis))}\"")
                    if (!rem.note.isNullOrBlank()) append(" note=\"${sanitize(rem.note, 80)}\"")
                    appendLine()
                }
            }

            if (offlineMovieAssets.isNotEmpty()) {
                appendLine("\nOffline Downloaded Movies & Episodes (max 6):")
                for (asset in offlineMovieAssets.take(6)) {
                    append("- [assetId=${asset.id}] title=\"${sanitize(asset.title ?: "Downloaded title", 70)}\" category=${asset.contentCategory ?: asset.mediaType}")
                    if (!asset.qualityLabel.isNullOrBlank()) append(" quality=${sanitize(asset.qualityLabel, 20)}")
                    appendLine()
                }
            }

            if (storedDocumentAssets.isNotEmpty()) {
                appendLine("\nSaved Documents & Transcripts in Downloads (max 6):")
                for (doc in storedDocumentAssets.take(6)) {
                    appendLine("- [assetId=${doc.id}] title=\"${sanitize(doc.title ?: "Saved document", 70)}\" type=${doc.mediaType}")
                }
            }

            if (inspections.isNotEmpty()) {
                val relevantInspections = inspections.filter {
                    it.status != "COMPLETED" || keywords.isEmpty() || rankedLinks.any { rl -> rl.link.id == it.savedLinkId }
                }.take(8)
                if (relevantInspections.isNotEmpty()) {
                    appendLine("\nRecent media inspections:")
                    for (insp in relevantInspections) {
                        append("- linkId=${insp.savedLinkId} status=${insp.status}")
                        if (!insp.errorCode.isNullOrBlank()) append(" code=${insp.errorCode}")
                        if (!insp.errorMessage.isNullOrBlank()) append(" detail=\"${sanitize(insp.errorMessage, 100)}\"")
                        appendLine()
                    }
                }
            }

            if (downloadTasks.isNotEmpty()) {
                val tasksSlice = downloadTasks.take(8)
                appendLine("\nRecent download tasks:")
                for (t in tasksSlice) {
                    append("- taskId=${t.id} linkId=${t.savedLinkId} status=${t.status} type=${t.mediaType} progress=${t.progress}%")
                    if (!t.title.isNullOrBlank()) append(" title=\"${sanitize(t.title, 60)}\"")
                    if (!t.errorMessage.isNullOrBlank()) append(" error=\"${sanitize(t.errorMessage, 100)}\"")
                    appendLine()
                }
            }

            if (recentNotifications.isNotEmpty()) {
                appendLine("\nRecent in-app notifications:")
                for (n in recentNotifications.take(5)) {
                    appendLine("- [${n.origin}] ${sanitize(n.title, 70)}: ${sanitize(n.body, 100)}")
                }
            }

            if (recentEvents.isNotEmpty()) {
                appendLine("\nRecent app activity events:")
                for (ev in recentEvents.take(8)) {
                    append("- [${ev.eventType}] ${sanitize(ev.title, 80)}")
                    if (!ev.detail.isNullOrBlank()) append(" (${sanitize(ev.detail, 100)})")
                    appendLine()
                }
            }

            if (asksForDeepContent) {
                appendLine("\nCONTENT GROUNDING NOTE: Laterbox does not store full paywalled article bodies or run local speech-to-text audio transcription. However, Laterbox DOES support verbatim YouTube caption/transcript extraction for single videos and playlists, clipboard copying, and exporting to Markdown (.md), Plain Text (.txt), and PDF (.pdf) into Downloads Library → Documents (and a configured export folder). Never invent or paraphrase unextracted video speech; you may offer OPEN_YOUTUBE_TRANSCRIPTS so the user can extract available captions directly.")
            }
        }.trim()

        val systemInstruction = buildString {
            appendLine(LaterboxKnowledgeBase.FEATURE_GUIDE)
            appendLine()
            appendLine(LaterboxKnowledgeBase.ALLOWED_ACTION_SPEC)
            appendLine()
            appendLine(contextBlock)
        }.trim()

        BuiltAssistantContext(
            systemInstruction = systemInstruction,
            contextBlock = contextBlock,
            capabilitySnapshot = capabilitySnapshot
        )
    }

    private fun extractKeywords(prompt: String): Set<String> {
        return prompt.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()
    }

    private fun <T> rankByKeywords(
        items: List<T>,
        keywords: Set<String>,
        maxItems: Int,
        haystackSelector: (T) -> String
    ): List<T> {
        if (items.isEmpty()) return emptyList()
        if (keywords.isEmpty()) return items.take(maxItems)
        return items.sortedByDescending { item ->
            val haystack = haystackSelector(item).lowercase()
            var score = 0
            for (kw in keywords) {
                if (haystack.contains(kw)) score += 10
            }
            score
        }.take(maxItems)
    }

    private fun rankRelevantLinks(
        links: List<SavedLinkWithCollection>,
        keywords: Set<String>,
        maxItems: Int
    ): List<SavedLinkWithCollection> {
        if (links.isEmpty()) return emptyList()
        if (keywords.isEmpty()) return links.take(maxItems)

        return links.sortedByDescending { item ->
            val l = item.link
            val haystack = buildString {
                append(l.title.lowercase()).append(' ')
                append(l.domain.lowercase()).append(' ')
                append(l.originalUrl.lowercase()).append(' ')
                append(l.personalNote?.lowercase().orEmpty()).append(' ')
                append(l.description?.lowercase().orEmpty()).append(' ')
                item.collections.forEach { append(it.name.lowercase()).append(' ') }
            }
            var score = 0
            for (kw in keywords) {
                if (haystack.contains(kw)) score += 10
            }
            if (!l.isRead) score += 1
            score
        }.take(maxItems)
    }

    private fun collectionMatchesPrompt(
        name: String,
        keywords: Set<String>,
        explicitlyRequestsCollections: Boolean
    ): Boolean {
        if (explicitlyRequestsCollections) return true
        if (keywords.isEmpty()) return false
        val nameTokens = name.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
        if (nameTokens.isEmpty()) return false
        return nameTokens.any { tok -> tok in keywords }
    }

    private fun sanitize(raw: String, maxLen: Int): String {
        return ActivityEventRepository.sanitizeText(raw, maxLen)
            .replace("\n", " ")
            .replace("\r", " ")
    }

    companion object {
        private val EXPLICIT_COLLECTION_LIST_REGEX = Regex(
            pattern = "\\b(?:" +
                "(?:my|all|existing|saved|custom|available|current)\\s+collections(?!\\s+(?:work|works|feature|features|settings?|sync|backup|privacy|help|guide|tab|screen|do|mean)\\b)" +
                "|(?:list|show|view|see|get|display|name|names\\s+of|browse|check|open|find)\\s+(?:all\\s+)?(?:my\\s+|the\\s+)?collections(?!\\s+(?:settings?|help|guide|feature|features|work|works|tab|screen)\\b)" +
                "|(?:what|which)\\s+(?:collections|are\\s+(?:my|the)\\s+collections)(?!\\s+(?:work|works|do|mean|settings?|feature|features)\\b)" +
                "|collections?\\s+(?:list|names?|inventory)" +
                "|collection\\s+names?" +
                ")\\b",
            option = RegexOption.IGNORE_CASE
        )

        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "what", "when", "where",
            "which", "have", "from", "about", "your", "laterbox", "links", "link",
            "saved", "please", "can", "you", "how", "why", "are", "was", "were",
            "not", "ill", "show", "hello", "hey", "sure", "feel", "today",
            "should", "could", "would", "collection", "collections", "does", "did",
            "has", "had", "but", "yet", "now", "just", "very", "too", "also",
            "into", "out", "off", "all", "any", "some", "more", "most", "other",
            "such", "only", "own", "same", "than", "then", "there", "here",
            "these", "those", "they", "them", "their", "who", "whom", "whose",
            "want", "need", "help", "tell", "find", "give", "make", "know",
            "think", "look", "work", "explain", "recommend", "fix"
        )
    }
}
