package com.laterbox.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.laterbox.app.ai.RemoteCapabilities
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.data.repository.LinkRepository
import com.laterbox.app.data.repository.NotificationHistoryRepository
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.media.data.db.dao.MediaInspectionDao
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.ViewingReminderItem
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.remoteconfig.RemoteConfigManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private data class HomeLinkInputs(
    val inbox: List<SavedLink> = emptyList(),
    val archivedCount: Int = 0,
    val collections: List<com.laterbox.app.domain.model.CollectionWithCount> = emptyList(),
    val unreadNotifs: Int = 0,
    val mediaReadyIds: Set<Long> = emptySet()
)

private data class HomeMediaInputs(
    val continueWatching: List<WatchHistoryItem> = emptyList(),
    val watchlist: List<MovieTitleSummary> = emptyList(),
    val viewingReminders: List<ViewingReminderItem> = emptyList(),
    val hasWatchHistory: Boolean = false,
    val titleReactions: Map<String, TitleReaction> = emptyMap(),
    val cachedDiscovery: List<MovieTitleSummary> = emptyList(),
    val offlineMatches: List<com.laterbox.app.movies.domain.model.OfflineMediaMatch> = emptyList()
) {
    val dislikedKeys: Set<String>
        get() = titleReactions.filterValues { it == TitleReaction.DISLIKE }.keys
}

class HomeViewModel(
    private val linkRepository: LinkRepository,
    private val moviesRepository: MoviesRepository,
    private val collectionRepository: CollectionRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val notificationHistoryRepository: NotificationHistoryRepository? = null,
    private val inspectionDao: MediaInspectionDao? = null,
    private val remoteConfigManager: RemoteConfigManager? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _quickSaveState = MutableStateFlow(Triple("", HomeQuickSaveStatus.IDLE, null as String?))
    private var migrationChecked = false

    private val homeControlsFlow = combine(_searchQuery, _quickSaveState) { query, quickSave ->
        query to quickSave
    }

    private val cachedDiscoveryFlow = flow {
        val cached = runCatching {
            moviesRepository.getCachedHomeFeedWithinStaleCeiling()?.feed
        }.getOrNull()
        val combined = buildList {
            if (cached != null) {
                addAll(cached.featuredBanners)
                cached.sections.forEach { addAll(it.items) }
            }
        }.distinctBy { it.stableMediaKey }.take(12)
        emit(combined)
    }.flowOn(Dispatchers.IO)

    private val linkInputsFlow = combine(
        linkRepository.inboxLinks,
        linkRepository.archivedLinksCount,
        collectionRepository.collectionsWithCountsSortedByRecency,
        notificationHistoryRepository?.unreadCount ?: flowOf(0),
        inspectionDao?.getCompletedInspectionLinkIds()?.map { it.toSet() } ?: flowOf(emptySet())
    ) { inbox, archivedCount, collections, unreadNotifs, mediaReady ->
        HomeLinkInputs(
            inbox = inbox,
            archivedCount = archivedCount,
            collections = collections,
            unreadNotifs = unreadNotifs,
            mediaReadyIds = mediaReady
        )
    }

    @Suppress("UNCHECKED_CAST")
    private val mediaInputsFlow = combine(
        moviesRepository.observeContinueWatching(6),
        moviesRepository.observeWatchlist(),
        moviesRepository.observeActiveViewingReminders(),
        moviesRepository.observeViewingHistory(limit = 1).map { it.isNotEmpty() }.distinctUntilChanged(),
        moviesRepository.observeAllTitleFeedback().map { feedback ->
            feedback.mapNotNull { entry ->
                val parsed = runCatching { TitleReaction.valueOf(entry.reaction) }.getOrNull()
                if (parsed != null) entry.mediaKey to parsed else null
            }.toMap()
        }.distinctUntilChanged(),
        cachedDiscoveryFlow,
        moviesRepository.observeOfflineAvailability()
            .onStart { emit(emptyList()) }
            .distinctUntilChanged()
    ) { args: Array<Any?> ->
        HomeMediaInputs(
            continueWatching = args[0] as List<WatchHistoryItem>,
            watchlist = args[1] as List<MovieTitleSummary>,
            viewingReminders = args[2] as List<ViewingReminderItem>,
            hasWatchHistory = args[3] as Boolean,
            titleReactions = args[4] as Map<String, TitleReaction>,
            cachedDiscovery = args[5] as List<MovieTitleSummary>,
            offlineMatches = args[6] as List<com.laterbox.app.movies.domain.model.OfflineMediaMatch>
        )
    }

    private val remoteFlagsFlow = remoteConfigManager?.state
        ?.map {
            Pair(
                it.activeConfig.isFeatureEnabled(RemoteCapabilities.KEY_MOVIES_TV),
                it.activeConfig.isFeatureEnabled(RemoteCapabilities.KEY_MOVIES_RECOMMENDATIONS)
            )
        }
        ?.distinctUntilChanged()
        ?: flowOf(true to true)

    private val homePrefsFlow = userPreferencesRepository.userPreferences
        .map { it.userName to it.hasCompletedOnboarding }
        .distinctUntilChanged()

    val uiState: StateFlow<HomeUiState> = combine(
        linkInputsFlow,
        mediaInputsFlow,
        homePrefsFlow,
        homeControlsFlow,
        remoteFlagsFlow
    ) { linkIn, mediaIn, (userName, hasCompletedOnboardingPref), (query, quickSaveTriple), (moviesEnabled, recsEnabled) ->
        val hasExistingUserData = linkIn.inbox.isNotEmpty() ||
            linkIn.archivedCount > 0 ||
            mediaIn.hasWatchHistory

        if (!hasCompletedOnboardingPref && hasExistingUserData && !migrationChecked) {
            migrationChecked = true
            viewModelScope.launch {
                userPreferencesRepository.setHasCompletedOnboarding(true)
            }
        }

        val currentMs = nowMs()
        val trimmedQuery = query.trim()

        val activeContinueWatching = if (moviesEnabled) {
            mediaIn.continueWatching
                .filter {
                    !it.isCompleted &&
                        !it.hiddenFromContinueWatching &&
                        !it.isHiddenTitle &&
                        (trimmedQuery.isBlank() || it.title.contains(trimmedQuery, ignoreCase = true))
                }
                .distinctBy { it.stableMediaKey }
                .take(6)
        } else {
            emptyList()
        }

        val linkReminders = linkIn.inbox
            .filter { it.reminderAt != null }
            .mapNotNull { link ->
                val at = link.reminderAt ?: return@mapNotNull null
                HomeReminderItem(
                    stableKey = "link_${link.id}",
                    title = link.title.ifBlank { link.domain },
                    subtitle = link.domain,
                    triggerAtMs = at,
                    isOverdue = at <= currentMs,
                    link = link
                )
            }

        val mediaReminders = if (moviesEnabled) {
            mediaIn.viewingReminders
                .filter { !it.isDismissed }
                .map { rem ->
                    val epTag = if (rem.seasonNumber != null && rem.episodeNumber != null) {
                        " · S${rem.seasonNumber} · E${rem.episodeNumber}"
                    } else {
                        ""
                    }
                    HomeReminderItem(
                        stableKey = "media_${rem.compositeId}",
                        title = rem.title,
                        subtitle = "${rem.kind.label}$epTag",
                        triggerAtMs = rem.triggerAtMillis,
                        isOverdue = rem.triggerAtMillis <= currentMs,
                        mediaProviderId = rem.providerId,
                        mediaTitleId = rem.titleId
                    )
                }
        } else {
            emptyList()
        }

        val allReminders = (linkReminders + mediaReminders)
            .filter {
                trimmedQuery.isBlank() ||
                    it.title.contains(trimmedQuery, ignoreCase = true) ||
                    it.subtitle.contains(trimmedQuery, ignoreCase = true)
            }
            .sortedBy { it.triggerAtMs }
            .distinctBy { it.stableKey }
            .take(4)

        val filteredInbox = if (trimmedQuery.isBlank()) {
            linkIn.inbox.sortedWith(
                compareBy<SavedLink> { it.isRead }.thenByDescending { it.createdAt }
            ).distinctBy { it.id }.take(10)
        } else {
            linkIn.inbox.filter { link ->
                link.title.contains(trimmedQuery, ignoreCase = true) ||
                    link.domain.contains(trimmedQuery, ignoreCase = true) ||
                    (link.personalNote?.contains(trimmedQuery, ignoreCase = true) == true) ||
                    (link.description?.contains(trimmedQuery, ignoreCase = true) == true)
            }.distinctBy { it.id }.take(10)
        }

        val activeContinueKeys = activeContinueWatching.map { it.stableMediaKey }.toSet()
        val watchlistPicks = if (moviesEnabled) {
            mediaIn.watchlist
                .filter { it.stableMediaKey !in activeContinueKeys && it.stableMediaKey !in mediaIn.dislikedKeys }
                .filter { trimmedQuery.isBlank() || it.title.contains(trimmedQuery, ignoreCase = true) }
                .distinctBy { it.stableMediaKey }
        } else {
            emptyList()
        }

        val (watchPicks, picksHeading) = when {
            watchlistPicks.isNotEmpty() -> watchlistPicks.take(8) to "Your Watchlist"
            moviesEnabled && recsEnabled -> {
                val discoveryPicks = mediaIn.cachedDiscovery
                    .filter { it.stableMediaKey !in activeContinueKeys && it.stableMediaKey !in mediaIn.dislikedKeys }
                    .filter { trimmedQuery.isBlank() || it.title.contains(trimmedQuery, ignoreCase = true) }
                    .distinctBy { it.stableMediaKey }
                    .take(8)
                discoveryPicks to "Ready to Watch"
            }
            else -> emptyList<MovieTitleSummary>() to "Watch Next"
        }

        val effectiveCompletedOnboarding = hasCompletedOnboardingPref || hasExistingUserData

        HomeUiState(
            isLoading = false,
            userName = userName,
            searchQuery = query,
            unreadNotificationCount = linkIn.unreadNotifs,
            unreadInboxCount = linkIn.inbox.count { !it.isRead },
            totalInboxCount = linkIn.inbox.size,
            continueWatching = activeContinueWatching,
            upcomingReminders = allReminders,
            recentInbox = filteredInbox,
            collections = linkIn.collections.take(4).map { it.collection },
            collectionPreviews = linkIn.collections.take(4),
            watchPicks = watchPicks,
            watchPicksHeading = picksHeading,
            mediaReadyLinkIds = linkIn.mediaReadyIds,
            showWatchSection = moviesEnabled,
            shouldShowWelcomeSheet = !effectiveCompletedOnboarding,
            hasCompletedOnboarding = effectiveCompletedOnboarding,
            titleReactions = mediaIn.titleReactions,
            offlineMatches = mediaIn.offlineMatches,
            quickSaveUrl = quickSaveTriple.first,
            quickSaveStatus = quickSaveTriple.second,
            quickSaveMessage = quickSaveTriple.third
        )
    }.distinctUntilChanged()
        .flowOn(
            if (android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                Dispatchers.Main.immediate
            } else {
                Dispatchers.Default
            }
        )
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = HomeUiState(isLoading = true)
        )

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun clearSearch() {
        _searchQuery.value = ""
    }

    fun onQuickSaveUrlChange(raw: String) {
        val prev = _quickSaveState.value
        val nextStatus = if (prev.second == HomeQuickSaveStatus.SAVING) prev.second else HomeQuickSaveStatus.IDLE
        val nextMsg = if (prev.second == HomeQuickSaveStatus.SAVING) prev.third else null
        _quickSaveState.value = Triple(raw, nextStatus, nextMsg)
    }

    fun submitQuickSaveLink() {
        val current = _quickSaveState.value
        if (current.second == HomeQuickSaveStatus.SAVING) return
        val trimmed = current.first.trim()
        if (trimmed.isEmpty()) {
            _quickSaveState.value = Triple(
                current.first,
                HomeQuickSaveStatus.ERROR,
                "Paste or enter a link to save."
            )
            return
        }
        val normalizedCandidate = normalizeQuickSaveCandidate(trimmed)
        if (normalizedCandidate == null) {
            _quickSaveState.value = Triple(
                current.first,
                HomeQuickSaveStatus.ERROR,
                "Enter a valid link (e.g. https://example.com)."
            )
            return
        }
        _quickSaveState.value = Triple(current.first, HomeQuickSaveStatus.SAVING, null)
        viewModelScope.launch {
            try {
                val duplicate = runCatching { linkRepository.findDuplicate(normalizedCandidate) }.getOrNull()
                linkRepository.saveLink(
                    originalUrl = normalizedCandidate,
                    autoFetchMetadata = true
                )
                if (duplicate != null) {
                    _quickSaveState.value = Triple(
                        "",
                        HomeQuickSaveStatus.DUPLICATE,
                        "Already in Laterbox — updated in Inbox"
                    )
                } else {
                    _quickSaveState.value = Triple(
                        "",
                        HomeQuickSaveStatus.SAVED,
                        "Saved to Inbox"
                    )
                }
            } catch (_: Throwable) {
                // Retain the user's entered URL on failure so they can edit or retry.
                _quickSaveState.value = Triple(
                    current.first,
                    HomeQuickSaveStatus.ERROR,
                    "Couldn't save link right now. Please try again."
                )
            }
        }
    }

    private fun normalizeQuickSaveCandidate(raw: String): String? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty() || cleaned.any { it.isWhitespace() }) return null
        val withScheme = if (cleaned.startsWith("http://", ignoreCase = true) ||
            cleaned.startsWith("https://", ignoreCase = true)
        ) {
            cleaned
        } else {
            "https://$cleaned"
        }
        val uri = runCatching { java.net.URI(withScheme) }.getOrNull() ?: return null
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty() || !host.contains('.') || host.startsWith('.') || host.endsWith('.')) {
            return null
        }
        return withScheme
    }

    fun dismissLinkReminder(linkId: Long) {
        viewModelScope.launch {
            linkRepository.dismissReminder(linkId)
        }
    }

    fun dismissViewingReminder(providerId: String, titleId: String) {
        viewModelScope.launch {
            moviesRepository.dismissViewingReminder(providerId, titleId)
        }
    }

    fun restartFromBeginning(entry: WatchHistoryItem) {
        viewModelScope.launch {
            moviesRepository.restartFromBeginning(
                providerId = entry.providerId,
                titleId = entry.titleId,
                seasonNumber = entry.seasonNumber,
                episodeNumber = entry.episodeNumber
            )
        }
    }

    fun removeFromContinueWatching(entry: WatchHistoryItem) {
        viewModelScope.launch {
            moviesRepository.removeFromContinueWatching(
                providerId = entry.providerId,
                titleId = entry.titleId
            )
        }
    }

    fun markHistoryEntryWatched(entry: WatchHistoryItem) {
        viewModelScope.launch {
            moviesRepository.markWatched(
                item = MovieTitleSummary(
                    id = entry.titleId,
                    providerId = entry.providerId,
                    kind = entry.kind,
                    title = entry.title,
                    posterUrl = entry.posterUrl,
                    backdropUrl = entry.backdropUrl,
                    canonicalId = entry.canonicalId
                ),
                seasonNumber = entry.seasonNumber,
                episodeNumber = entry.episodeNumber,
                episodeLabel = entry.episodeLabel,
                durationMs = entry.durationMs
            )
        }
    }

    fun setHistoryTitleReaction(entry: WatchHistoryItem, reaction: TitleReaction?) {
        viewModelScope.launch {
            moviesRepository.setTitleReaction(
                item = MovieTitleSummary(
                    id = entry.titleId,
                    providerId = entry.providerId,
                    kind = entry.kind,
                    title = entry.title,
                    posterUrl = entry.posterUrl,
                    backdropUrl = entry.backdropUrl,
                    canonicalId = entry.canonicalId
                ),
                reaction = reaction
            )
        }
    }
}
