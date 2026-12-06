package com.laterbox.app.ui.inbox

import android.content.ClipboardManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.laterbox.app.ai.RemoteCapabilities
import com.laterbox.app.capture.ClipboardSuggestion
import com.laterbox.app.capture.ClipboardSuggestionManager
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.data.preferences.InboxViewMode
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.data.repository.LinkRepository
import com.laterbox.app.data.repository.NotificationHistoryRepository
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.MetadataStatus
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.intelligence.CollectionSuggester
import com.laterbox.app.intelligence.InboxResurfacer
import com.laterbox.app.intelligence.LinkCollectionSuggestion
import com.laterbox.app.intelligence.ResurfacedLinkSuggestion
import com.laterbox.app.intelligence.SearchTieBreaker
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.remoteconfig.RemoteConfigManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class InboxIntelligenceInputs(
    val facets: List<UserTasteFacetEntity> = emptyList(),
    val collections: List<Collection> = emptyList(),
    val remoteIntelligenceEnabled: Boolean = true,
    val dismissedResurfacedIds: Set<Long> = emptySet(),
    val dismissedCollectionLinkIds: Set<Long> = emptySet(),
    val persistedDismissals: List<com.laterbox.app.data.local.entity.SuggestionDismissalEntity> = emptyList(),
    val archivedCount: Int = 0,
    val inboxUnreadCount: Int = 0,
    val inboxReadCount: Int = 0
)

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModel(
    private val linkRepository: LinkRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val notificationHistoryRepository: NotificationHistoryRepository? = null,
    private val inspectionDao: com.laterbox.app.media.data.db.dao.MediaInspectionDao? = null,
    private val intelligenceSignalLogger: com.laterbox.app.intelligence.IntelligenceSignalLogger? = null,
    private val userUnderstandingRepository: UserUnderstandingRepository? = null,
    private val collectionRepository: CollectionRepository? = null,
    private val remoteConfigManager: RemoteConfigManager? = null
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _activeFilterType = MutableStateFlow<ContentType?>(null)
    val activeFilterType: StateFlow<ContentType?> = _activeFilterType

    private val _activeDateRangeFilter = MutableStateFlow(DateRangeFilter.ALL)
    val activeDateRangeFilter: StateFlow<DateRangeFilter> = _activeDateRangeFilter

    private val _activeQuickFilter = MutableStateFlow(InboxQuickFilter.ALL)
    val activeQuickFilter: StateFlow<InboxQuickFilter> = _activeQuickFilter

    private val _activeTabScope = MutableStateFlow(InboxTabScope.ALL)
    val activeTabScope: StateFlow<InboxTabScope> = _activeTabScope

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    private val _clipboardSuggestion = MutableStateFlow<ClipboardSuggestion?>(null)
    val clipboardSuggestion: StateFlow<ClipboardSuggestion?> = _clipboardSuggestion

    private val baseLinksFlow: kotlinx.coroutines.flow.Flow<Pair<InboxTabScope, List<SavedLink>>> =
        combine(_searchQuery, _activeTabScope) { query, tabScope ->
            query to tabScope
        }.flatMapLatest { (query, tabScope) ->
            when {
                query.isNotBlank() -> linkRepository.searchLinks(query).map { tabScope to it }
                tabScope == InboxTabScope.ARCHIVE -> linkRepository.archivedLinks.map { tabScope to it }
                else -> linkRepository.inboxLinks.map { tabScope to it }
            }
        }

    private val unreadNotificationsFlow = notificationHistoryRepository?.unreadCount ?: flowOf(0)
    private val mediaReadyFlow = inspectionDao?.getCompletedInspectionLinkIds() ?: flowOf<List<Long>>(emptyList())

    private val _selectedLinkIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedLinkIds: StateFlow<Set<Long>> = _selectedLinkIds

    private val _dismissedResurfacedIds = MutableStateFlow<Set<Long>>(emptySet())
    private val _dismissedCollectionLinkIds = MutableStateFlow<Set<Long>>(emptySet())

    private val facetsFlow = userUnderstandingRepository?.observeAllFacets() ?: flowOf(emptyList())
    private val activeDismissalsFlow = userUnderstandingRepository?.observeActiveDismissals() ?: flowOf(emptyList())
    private val collectionsFlow = collectionRepository?.collections ?: flowOf(emptyList())
    private val remoteIntelEnabledFlow = remoteConfigManager?.state
        ?.map { it.activeConfig.isFeatureEnabled(RemoteCapabilities.KEY_EXPERIENCE_INTELLIGENCE, true) }
        ?.distinctUntilChanged()
        ?: flowOf(true)

    private val scopeCountsFlow = combine(
        linkRepository.archivedLinksCount,
        linkRepository.inboxLinks.map { list ->
            val unread = list.count { !it.isRead }
            val read = list.size - unread
            unread to read
        }.distinctUntilChanged()
    ) { archivedCount, (inboxUnread, inboxRead) ->
        Triple(archivedCount, inboxUnread, inboxRead)
    }

    private val inboxPrefsFlow = userPreferencesRepository.userPreferences
        .map { it.inboxViewMode to it.hasCompletedOnboarding }
        .distinctUntilChanged()

    private val intelligenceInputsFlow = combine(
        combine(facetsFlow, collectionsFlow, remoteIntelEnabledFlow) { facets, collections, remoteEnabled ->
            Triple(facets, collections, remoteEnabled)
        },
        combine(_dismissedResurfacedIds, _dismissedCollectionLinkIds, activeDismissalsFlow) { dismissedResurfaced, dismissedColLinks, persisted ->
            Triple(dismissedResurfaced, dismissedColLinks, persisted)
        },
        scopeCountsFlow
    ) { (facets, collections, remoteEnabled), (dismissedResurfaced, dismissedColLinks, persisted), scopeCounts ->
        InboxIntelligenceInputs(
            facets = facets,
            collections = collections,
            remoteIntelligenceEnabled = remoteEnabled,
            dismissedResurfacedIds = dismissedResurfaced,
            dismissedCollectionLinkIds = dismissedColLinks,
            persistedDismissals = persisted,
            archivedCount = scopeCounts.first,
            inboxUnreadCount = scopeCounts.second,
            inboxReadCount = scopeCounts.third
        )
    }

    @Suppress("UNCHECKED_CAST")
    val uiState: StateFlow<InboxUiState> = combine(
        baseLinksFlow,
        _searchQuery,
        _activeFilterType,
        _activeDateRangeFilter,
        _activeQuickFilter,
        _isRefreshing,
        _clipboardSuggestion,
        inboxPrefsFlow,
        unreadNotificationsFlow,
        mediaReadyFlow,
        _selectedLinkIds,
        intelligenceInputsFlow
    ) { args: Array<Any?> ->
        val (activeScope, rawLinks) = args[0] as Pair<InboxTabScope, List<SavedLink>>
        val query = args[1] as String
        val filterType = args[2] as ContentType?
        val dateFilter = args[3] as DateRangeFilter
        val quickFilter = args[4] as InboxQuickFilter
        val refreshing = args[5] as Boolean
        val suggestion = args[6] as ClipboardSuggestion?
        val (inboxViewMode, hasCompletedOnboarding) = args[7] as Pair<InboxViewMode, Boolean>
        val unreadNotifs = args[8] as Int
        val mediaReadyIds = (args[9] as? List<Long>)?.toSet() ?: emptySet()
        val selectedIds = args[10] as Set<Long>
        val intel = args[11] as InboxIntelligenceInputs

        val unarchived = when (activeScope) {
            InboxTabScope.ARCHIVE -> rawLinks.filter { it.isArchived }
            InboxTabScope.UNREAD -> rawLinks.filter { !it.isArchived && !it.isRead }
            InboxTabScope.ALL -> rawLinks.filter { !it.isArchived }
        }

        val dateFiltered = if (dateFilter != DateRangeFilter.ALL) {
            unarchived.filter { dateFilter.matches(it.createdAt) }
        } else {
            unarchived
        }

        val quickFiltered = when (quickFilter) {
            InboxQuickFilter.ALL -> dateFiltered
            InboxQuickFilter.UNREAD -> dateFiltered.filter { !it.isRead }
            InboxQuickFilter.MEDIA_READY -> dateFiltered.filter { it.id in mediaReadyIds }
            InboxQuickFilter.SCHEDULED -> dateFiltered.filter { it.reminderAt != null }
        }

        val filtered = if (filterType != null) {
            quickFiltered.filter { it.contentType == filterType }
        } else {
            quickFiltered
        }

        val intelligenceActive = intel.remoteIntelligenceEnabled
        // Chronological order preserved whenever search is blank; lexical-first SearchTieBreaker only during active search.
        val orderedLinks = if (query.isNotBlank()) {
            SearchTieBreaker.rankLinks(
                links = filtered,
                query = query,
                facets = intel.facets,
                applyTieBreaker = intelligenceActive
            )
        } else {
            filtered
        }

        val isIdle = query.isBlank() &&
            filterType == null &&
            dateFilter == DateRangeFilter.ALL &&
            quickFilter == InboxQuickFilter.ALL

        val nowMs = System.currentTimeMillis()
        val activePersistedPickBackUp = intel.persistedDismissals.filter {
            it.suggestionType == com.laterbox.app.data.local.entity.SuggestionDismissalType.PICK_BACK_UP.name &&
                (it.suppressUntilMs == null || it.suppressUntilMs > nowMs)
        }
        val resurfaceDismissedIds = intel.dismissedResurfacedIds +
            activePersistedPickBackUp.mapNotNull { it.linkId.takeIf { id -> id > 0L } }
        val resurfaceDismissedHashes = activePersistedPickBackUp.map { it.linkIdentityHash }.toSet()

        val activePersistedCollection = intel.persistedDismissals.filter {
            it.suggestionType == com.laterbox.app.data.local.entity.SuggestionDismissalType.COLLECTION_SUGGESTION.name &&
                (it.suppressUntilMs == null || it.suppressUntilMs > nowMs)
        }
        val colDismissedIds = intel.dismissedCollectionLinkIds +
            activePersistedCollection.mapNotNull { it.linkId.takeIf { id -> id > 0L } }
        val colDismissedHashes = activePersistedCollection.map { it.linkIdentityHash }.toSet()

        val showAiSuggestions = intelligenceActive && isIdle && activeScope != InboxTabScope.ARCHIVE
        val resurfaced = if (showAiSuggestions) {
            InboxResurfacer.selectSuggestions(
                inboxLinks = unarchived,
                facets = intel.facets,
                dismissedLinkIds = resurfaceDismissedIds,
                dismissedLinkHashes = resurfaceDismissedHashes,
                nowMs = nowMs
            )
        } else {
            emptyList()
        }

        val colSuggestions = if (showAiSuggestions) {
            CollectionSuggester.suggestForLinks(
                links = unarchived,
                collections = intel.collections,
                dismissedLinkIds = colDismissedIds,
                dismissedLinkHashes = colDismissedHashes,
                maxSuggestions = 2
            )
        } else {
            emptyList()
        }

        val pendingCount = if (activeScope == InboxTabScope.ARCHIVE) {
            0
        } else {
            unarchived.count {
                it.metadataStatus == MetadataStatus.PENDING || it.metadataStatus == MetadataStatus.FETCHING
            }
        }
        val readCount = if (activeScope == InboxTabScope.ARCHIVE) 0 else intel.inboxReadCount

        InboxUiState(
            links = orderedLinks,
            isLoading = false,
            isRefreshing = refreshing,
            searchQuery = query,
            activeFilterType = filterType,
            activeDateRangeFilter = dateFilter,
            activeQuickFilter = quickFilter,
            activeTabScope = activeScope,
            unreadInboxCount = intel.inboxUnreadCount,
            archivedLinksCount = intel.archivedCount,
            readInboxCount = readCount,
            pendingMetadataCount = pendingCount,
            viewMode = inboxViewMode,
            hasCompletedOnboarding = hasCompletedOnboarding,
            clipboardSuggestion = if (activeScope == InboxTabScope.ARCHIVE) null else suggestion,
            unreadNotificationCount = unreadNotifs,
            mediaReadyLinkIds = mediaReadyIds,
            selectedLinkIds = selectedIds,
            resurfacedLinks = resurfaced,
            collectionSuggestions = colSuggestions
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
            initialValue = InboxUiState(isLoading = true)
        )

    fun checkClipboard(clipboardManager: ClipboardManager?) {
        viewModelScope.launch {
            val clipMeta = ClipboardSuggestionManager.extractClipMetadata(clipboardManager) ?: run {
                _clipboardSuggestion.value = null
                return@launch
            }

            val prefs = userPreferencesRepository.userPreferences.first()
            if (!prefs.clipboardSuggestionEnabled) {
                _clipboardSuggestion.value = null
                return@launch
            }

            val candidate = ClipboardSuggestionManager.evaluateCandidate(
                rawText = clipMeta.text,
                isSensitive = clipMeta.isSensitive,
                clipTimestampMs = clipMeta.timestampMs,
                clipboardEnabled = prefs.clipboardSuggestionEnabled,
                recentHistoryEntries = prefs.recentClipboardHistory,
                isAlreadySaved = { false }
            )

            if (candidate != null) {
                val existing = linkRepository.findDuplicate(candidate.url)
                if (existing != null) {
                    userPreferencesRepository.recordHandledClipboardHash(candidate.hash)
                    _clipboardSuggestion.value = null
                } else {
                    _clipboardSuggestion.value = candidate
                }
            } else {
                _clipboardSuggestion.value = null
            }
        }
    }

    fun dismissClipboardSuggestion(suggestion: ClipboardSuggestion): kotlinx.coroutines.Job {
        _clipboardSuggestion.value = null
        return viewModelScope.launch {
            userPreferencesRepository.recordHandledClipboardHash(suggestion.hash)
        }
    }

    fun saveClipboardSuggestion(suggestion: ClipboardSuggestion, onSuccess: () -> Unit = {}): kotlinx.coroutines.Job {
        _clipboardSuggestion.value = null
        return viewModelScope.launch {
            userPreferencesRepository.recordHandledClipboardHash(suggestion.hash)
            linkRepository.saveLink(originalUrl = suggestion.url)
            onSuccess()
        }
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    private var lastSubmittedSearchQuery: String? = null

    fun onSearchSubmit(overrideQuery: String? = null) {
        val clean = (overrideQuery ?: _searchQuery.value).trim()
        if (overrideQuery != null) {
            _searchQuery.value = overrideQuery
        }
        val prev = lastSubmittedSearchQuery
        if (clean.length >= 2) {
            lastSubmittedSearchQuery = clean
        }
        if (clean.length >= 2 && intelligenceSignalLogger != null) {
            val activeFilters = buildMap<String, Any?> {
                _activeFilterType.value?.let { put("contentType", it.name) }
                if (_activeDateRangeFilter.value != DateRangeFilter.ALL) put("dateRange", _activeDateRangeFilter.value.name)
                if (_activeQuickFilter.value != InboxQuickFilter.ALL) put("quickFilter", _activeQuickFilter.value.name)
            }
            viewModelScope.launch {
                intelligenceSignalLogger.logSearch(
                    surfaceScope = com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.LIBRARY,
                    query = clean,
                    entryPoint = "inbox_search",
                    previousQuery = prev,
                    searchFilters = activeFilters
                )
            }
        }
    }

    fun onClearSearch() {
        _searchQuery.value = ""
        _activeDateRangeFilter.value = DateRangeFilter.ALL
        _activeQuickFilter.value = InboxQuickFilter.ALL
    }

    fun onFilterContentType(type: ContentType?) {
        _activeFilterType.value = if (_activeFilterType.value == type) null else type
    }

    fun onFilterDateRange(filter: DateRangeFilter) {
        _activeDateRangeFilter.value = if (_activeDateRangeFilter.value == filter) DateRangeFilter.ALL else filter
    }

    fun onFilterQuickFilter(filter: InboxQuickFilter) {
        _activeQuickFilter.value = if (_activeQuickFilter.value == filter) InboxQuickFilter.ALL else filter
    }

    fun onSelectTabScope(scope: InboxTabScope) {
        if (_activeTabScope.value != scope) {
            _activeTabScope.value = scope
            _selectedLinkIds.value = emptySet()
            if (scope == InboxTabScope.ARCHIVE && _activeQuickFilter.value == InboxQuickFilter.UNREAD) {
                _activeQuickFilter.value = InboxQuickFilter.ALL
            }
        }
    }

    fun onArchiveAllRead(onArchived: (List<Long>) -> Unit = {}): kotlinx.coroutines.Job =
        viewModelScope.launch {
            val archivedIds = linkRepository.archiveAllReadInboxLinks()
            if (archivedIds.isNotEmpty()) {
                onArchived(archivedIds)
            }
        }

    fun unarchiveBatch(linkIds: kotlin.collections.Collection<Long>): kotlinx.coroutines.Job =
        viewModelScope.launch {
            if (linkIds.isNotEmpty()) {
                linkRepository.setArchivedBatch(linkIds, false)
            }
        }

    fun onToggleRead(linkId: Long, currentIsRead: Boolean): kotlinx.coroutines.Job =
        viewModelScope.launch {
            linkRepository.setRead(linkId, !currentIsRead)
        }

    fun onArchive(linkId: Long): kotlinx.coroutines.Job =
        viewModelScope.launch {
            linkRepository.setArchived(linkId, true)
        }

    fun unarchive(linkId: Long): kotlinx.coroutines.Job =
        viewModelScope.launch {
            linkRepository.setArchived(linkId, false)
        }

    fun onDelete(linkId: Long): kotlinx.coroutines.Job =
        viewModelScope.launch {
            linkRepository.deleteLink(linkId)
        }

    fun onToggleSelectLink(linkId: Long) {
        val current = _selectedLinkIds.value
        _selectedLinkIds.value = if (current.contains(linkId)) {
            current - linkId
        } else {
            current + linkId
        }
    }

    fun onSelectAll(links: List<SavedLink>) {
        _selectedLinkIds.value = links.map { it.id }.toSet()
    }

    fun onClearSelection() {
        _selectedLinkIds.value = emptySet()
    }

    fun onArchiveSelected(): kotlinx.coroutines.Job = viewModelScope.launch {
        val ids = _selectedLinkIds.value
        if (ids.isNotEmpty()) {
            linkRepository.setArchivedBatch(ids, true)
            _selectedLinkIds.value = emptySet()
        }
    }

    fun onToggleReadSelected(links: List<SavedLink>): kotlinx.coroutines.Job = viewModelScope.launch {
        val ids = _selectedLinkIds.value
        if (ids.isNotEmpty()) {
            val selectedLinks = links.filter { ids.contains(it.id) }
            val allRead = selectedLinks.isNotEmpty() && selectedLinks.all { it.isRead }
            linkRepository.setReadBatch(ids, !allRead)
            _selectedLinkIds.value = emptySet()
        }
    }

    fun onDeleteSelected(): kotlinx.coroutines.Job = viewModelScope.launch {
        val ids = _selectedLinkIds.value
        if (ids.isNotEmpty()) {
            linkRepository.deleteLinks(ids)
            _selectedLinkIds.value = emptySet()
        }
    }

    fun onRestore(link: SavedLink) {
        viewModelScope.launch {
            linkRepository.restoreLink(link)
        }
    }

    fun restoreLink(link: SavedLink) = onRestore(link)

    fun onLinkOpened(linkId: Long) {
        viewModelScope.launch {
            val autoMark = userPreferencesRepository.userPreferences.first().autoMarkAsRead
            if (autoMark) {
                linkRepository.setRead(linkId, true)
            }
        }
    }

    fun refresh() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            val startTime = System.currentTimeMillis()
            try {
                linkRepository.retryPendingAndFailedFetches()
                val elapsed = System.currentTimeMillis() - startTime
                if (elapsed < 450L) {
                    kotlinx.coroutines.delay(450L - elapsed)
                }
            } catch (_: Exception) {
                // Ensure pull-to-refresh spinner always finishes gracefully
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun onToggleViewMode() {
        viewModelScope.launch {
            val currentMode = userPreferencesRepository.userPreferences.first().inboxViewMode
            val nextMode = when (currentMode) {
                InboxViewMode.HERO -> InboxViewMode.COMPACT
                InboxViewMode.COMPACT -> InboxViewMode.EDITORIAL
                InboxViewMode.EDITORIAL -> InboxViewMode.HERO
            }
            userPreferencesRepository.setInboxViewMode(nextMode)
        }
    }

    fun onCompleteOnboarding() {
        viewModelScope.launch {
            userPreferencesRepository.setHasCompletedOnboarding(true)
        }
    }

    fun completeOnboardingWithOptions(seedStarterLink: Boolean, clipboardUrl: String? = null) {
        viewModelScope.launch {
            userPreferencesRepository.setHasCompletedOnboarding(true)
            if (seedStarterLink) {
                linkRepository.seedStarterGuideIfMissing()
            }
            if (!clipboardUrl.isNullOrBlank()) {
                runCatching { linkRepository.saveLink(originalUrl = clipboardUrl) }
            }
        }
    }

    fun seedStarterGuide() {
        viewModelScope.launch {
            linkRepository.seedStarterGuideIfMissing()
        }
    }

    fun onResurfacedLinkOpened(suggestion: ResurfacedLinkSuggestion) {
        _dismissedResurfacedIds.update { it + suggestion.link.id }
        onLinkOpened(suggestion.link.id)
        viewModelScope.launch {
            intelligenceSignalLogger?.logResurfaceInteraction(suggestion.link, opened = true)
        }
    }

    fun onDismissResurfacedLink(link: SavedLink) {
        _dismissedResurfacedIds.update { it + link.id }
        viewModelScope.launch {
            userUnderstandingRepository?.recordSuggestionDismissal(
                type = com.laterbox.app.data.local.entity.SuggestionDismissalType.PICK_BACK_UP,
                linkId = link.id,
                normalizedUrl = link.normalizedUrl
            )
            intelligenceSignalLogger?.logResurfaceInteraction(link, opened = false)
        }
    }

    fun onAcceptCollectionSuggestion(suggestion: LinkCollectionSuggestion) {
        _dismissedCollectionLinkIds.update { it + suggestion.link.id }
        viewModelScope.launch {
            linkRepository.addLinkToCollection(suggestion.link.id, suggestion.collection.id)
        }
    }

    fun onDismissCollectionSuggestion(suggestion: LinkCollectionSuggestion) {
        _dismissedCollectionLinkIds.update { it + suggestion.link.id }
        viewModelScope.launch {
            userUnderstandingRepository?.recordSuggestionDismissal(
                type = com.laterbox.app.data.local.entity.SuggestionDismissalType.COLLECTION_SUGGESTION,
                linkId = suggestion.link.id,
                normalizedUrl = suggestion.link.normalizedUrl
            )
        }
    }
}
