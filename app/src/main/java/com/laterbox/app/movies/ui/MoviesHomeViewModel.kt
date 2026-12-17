package com.laterbox.app.movies.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tracing.Trace
import com.laterbox.app.BuildConfig
import com.laterbox.app.ai.RemoteCapabilities
import com.laterbox.app.data.local.entity.IntelligenceSignalEntity
import com.laterbox.app.data.local.entity.IntelligenceSurfaceScope
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.data.preferences.MovieBoxEndpointConfig
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.movies.data.provider.MovieBoxProvider
import com.laterbox.app.movies.domain.engine.IntelligenceDiscoveryProfile
import com.laterbox.app.movies.domain.engine.MoviesDiscoveryEngine
import com.laterbox.app.movies.domain.model.BecauseYouWatchedGroup
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityState
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesDiscoveryShortcut
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation
import com.laterbox.app.movies.domain.model.RuntimeBucket
import com.laterbox.app.movies.domain.model.SearchSuggestion
import com.laterbox.app.movies.domain.model.SurprisePickResult
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.remoteconfig.RemoteConfigManager
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface MarkingWatchedToastState {
    data object Idle : MarkingWatchedToastState
    data class InProgress(
        val requestId: Long,
        val message: String = "Marking episodes as watched..."
    ) : MarkingWatchedToastState
    data class Completed(
        val requestId: Long,
        val message: String
    ) : MarkingWatchedToastState
    data class Failed(
        val requestId: Long,
        val message: String
    ) : MarkingWatchedToastState
}

@androidx.compose.runtime.Immutable
data class ContinueWatchingSectionState(
    val isLoading: Boolean = true,
    val items: List<WatchHistoryItem> = emptyList()
)

@androidx.compose.runtime.Immutable
data class HeroCarouselSectionState(
    val isLoading: Boolean = true,
    val banners: List<MovieTitleSummary> = emptyList(),
    val eiHeroPicks: List<PersonalizedTitleRecommendation> = emptyList(),
    val errorMessage: String? = null
)

@androidx.compose.runtime.Immutable
data class CatalogueRowsSectionState(
    val isLoading: Boolean = true,
    val feed: MoviesHomeFeed? = null,
    val topRatedRail: List<MovieTitleSummary> = emptyList(),
    val recentlyAddedRail: List<MovieTitleSummary> = emptyList(),
    val personalizedSections: List<com.laterbox.app.movies.domain.model.BrowseSection> = emptyList(),
    val becauseYouWatchedGroups: List<BecauseYouWatchedGroup> = emptyList(),
    val personalizedForYouRail: List<PersonalizedTitleRecommendation> = emptyList(),
    val newEpisodesRail: List<MovieTitleSummary> = emptyList(),
    val recommendedDiscoveriesRail: List<MovieTitleSummary> = emptyList(),
    val popularInInterestsRail: List<MovieTitleSummary> = emptyList(),
    val homepagePlan: com.laterbox.app.intelligence.model.HomepageCompositionPlan? = null,
    val surprisePick: SurprisePickResult? = null,
    val isPersonalizationActive: Boolean = false,
    val errorMessage: String? = null
)

enum class HomepageLayoutState {
    NOT_LOADED,
    INITIAL_CONTENT_AVAILABLE,
    COMPOSITION_RESOLVING,
    COMPLETE_LAYOUT_PINNED,
    EXPLICIT_REFRESHING
}

@androidx.compose.runtime.Immutable
data class MoviesHomeUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val feedSessionState: WatchFeedSessionState = WatchFeedSessionState.InitialLoading(
        WatchProcessSession.currentProcessSessionId
    ),
    val homepageLayoutState: HomepageLayoutState = HomepageLayoutState.NOT_LOADED,
    val isContinueWatchingLoading: Boolean = false,
    val isHeroCarouselLoading: Boolean = false,
    val isCatalogueRowsLoading: Boolean = false,
    val feed: MoviesHomeFeed? = null,
    val rankedHeroBanners: List<MovieTitleSummary> = emptyList(),
    val eiHeroPicks: List<PersonalizedTitleRecommendation> = emptyList(),
    val topRatedRail: List<MovieTitleSummary> = emptyList(),
    val watchlist: List<MovieTitleSummary> = emptyList(),
    val continueWatching: List<WatchHistoryItem> = emptyList(),
    val errorMessage: String? = null,
    val movieBoxAvailability: MovieBoxAvailabilityState = MovieBoxAvailabilityState(),
    val movieBoxApiBaseUrl: String = "",
    val effectiveMovieBoxBaseUrl: String = BuildConfig.MOVIEBOX_API_BASE_URL,
    val useSampleFixturesOnly: Boolean = false,
    // Inline Search, Suggestions & Recent Searches
    val searchQuery: String = "",
    val activeSearchQuery: String = "",
    val isSearchFocused: Boolean = false,
    val suggestions: List<SearchSuggestion> = emptyList(),
    val isLoadingSuggestions: Boolean = false,
    val suggestionsError: String? = null,
    val recentSearches: List<String> = emptyList(),
    // Inline Filter & Sort state
    val selectedKind: MediaKind? = null,
    val selectedGenre: String = "All",
    val selectedCountry: String = "All",
    val activeShortcut: MoviesDiscoveryShortcut? = null,
    val availableCountries: List<String> = listOf("All") + MovieBoxProvider.VERIFIED_COUNTRIES,
    val selectedSort: CatalogueSort = CatalogueSort.POPULAR,
    val filteredItems: List<MovieTitleSummary> = emptyList(),
    val filteredPage: Int = 1,
    val filteredHasMore: Boolean = false,
    val isLoadingFiltered: Boolean = false,
    val isLoadingMoreFiltered: Boolean = false,
    val filteredError: String? = null,
    val filteredPaginationError: String? = null,
    // Personal Library & Discovery Engine
    val recentlyViewed: List<MovieTitleSummary> = emptyList(),
    val collectionsWithCounts: List<CollectionWithCount> = emptyList(),
    val becauseYouWatchedGroups: List<BecauseYouWatchedGroup> = emptyList(),
    val personalizedForYouRail: List<PersonalizedTitleRecommendation> = emptyList(),
    val isPersonalizationActive: Boolean = false,
    val recentlyAddedRail: List<MovieTitleSummary> = emptyList(),
    val personalizedSections: List<com.laterbox.app.movies.domain.model.BrowseSection> = emptyList(),
    val newEpisodesRail: List<MovieTitleSummary> = emptyList(),
    val recommendedDiscoveriesRail: List<MovieTitleSummary> = emptyList(),
    val popularInInterestsRail: List<MovieTitleSummary> = emptyList(),
    val homepagePlan: com.laterbox.app.intelligence.model.HomepageCompositionPlan? = null,
    val surprisePick: SurprisePickResult? = null,
    val cloudPersonalizationConsent: Boolean = true,
    val cloudPersonalizationBannerDismissed: Boolean = false,
    val activeV3Composition: com.laterbox.app.intelligence.HomepageCompositionV3Dto? = null,
    val titleReactions: Map<String, com.laterbox.app.data.local.entity.TitleReaction> = emptyMap(),
    val offlineMatches: List<OfflineMediaMatch> = emptyList(),
    val hiddenMediaKeys: Set<String> = emptySet(),
    val completedTitleIds: Set<String> = emptySet(),
    val availableLanguages: List<String> = listOf("All"),
    val selectedLanguage: String = "All",
    val selectedYear: String = "All",
    val selectedRuntimeBucket: RuntimeBucket = RuntimeBucket.ALL,
    val actionFeedbackMessage: String? = null,
    val actionErrorMessage: String? = null
) {
    val collections: List<Collection>
        get() = collectionsWithCounts.map { it.collection }

    fun reactionFor(item: MovieTitleSummary): com.laterbox.app.data.local.entity.TitleReaction? =
        titleReactions[item.stableMediaKey]
            ?: item.canonicalId?.let { titleReactions[it] }
            ?: titleReactions[item.compositeId]

    fun isTitleCompleted(item: MovieTitleSummary): Boolean =
        item.stableMediaKey in completedTitleIds ||
            item.compositeId in completedTitleIds ||
            (!item.canonicalId.isNullOrBlank() && item.canonicalId in completedTitleIds)

    fun reactionForHistory(entry: WatchHistoryItem): com.laterbox.app.data.local.entity.TitleReaction? =
        titleReactions[entry.stableMediaKey]
            ?: entry.canonicalId?.let { titleReactions[it] }
            ?: titleReactions[entry.compositeId]

    val isFilteredMode: Boolean
        get() = selectedKind != null ||
            selectedGenre != "All" ||
            selectedCountry != "All" ||
            selectedLanguage != "All" ||
            selectedYear != "All" ||
            selectedRuntimeBucket != RuntimeBucket.ALL ||
            activeShortcut != null ||
            selectedSort != CatalogueSort.POPULAR ||
            activeSearchQuery.isNotBlank()

    val showSearchDropdown: Boolean
        get() = isSearchFocused && (
            searchQuery.trim().length >= 2 ||
                isLoadingSuggestions ||
                suggestionsError != null ||
                recentSearches.isNotEmpty()
            )
}

private data class MoviesConfigSnapshot(
    val useSampleFixturesOnly: Boolean,
    val movieBoxBaseUrl: String
)

class MoviesHomeViewModel(
    private val moviesRepository: MoviesRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val collectionRepository: CollectionRepository? = null,
    private val computeDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Main.immediate,
    private val userUnderstandingRepository: UserUnderstandingRepository? = null,
    private val remoteConfigManager: RemoteConfigManager? = null,
    private val hybridRecommendationCoordinator: com.laterbox.app.intelligence.HybridRecommendationCoordinator? = null,
    private val contentUnderstandingEngine: com.laterbox.app.movies.domain.engine.ContentUnderstandingEngine = com.laterbox.app.movies.domain.engine.ContentUnderstandingEngine(),
    private val sessionIntentTracker: com.laterbox.app.intelligence.SessionIntentTracker = com.laterbox.app.intelligence.SessionIntentTracker(),
    private val userUnderstandingEngine: com.laterbox.app.intelligence.UserUnderstandingEngine? = null,
    private val recommendationCandidateGenerator: com.laterbox.app.movies.domain.engine.RecommendationCandidateGenerator? = null,
    private val recommendationRanker: com.laterbox.app.movies.domain.engine.RecommendationRanker? = null,
    private val homepageComposer: com.laterbox.app.movies.domain.engine.HomepageComposer = com.laterbox.app.movies.domain.engine.HomepageComposer(),
    private val heroSpotlightSelector: com.laterbox.app.movies.domain.engine.HeroSpotlightSelector? = null,
    private val surpriseMeSelector: com.laterbox.app.movies.domain.engine.SurpriseMeSelector? = null,
    private val localExperienceEvaluator: com.laterbox.app.intelligence.local.LocalExperienceEvaluator? = null,
    private val intelligenceSignalLogger: com.laterbox.app.intelligence.IntelligenceSignalLogger? = null,
    private val eiSyncCoordinator: com.laterbox.app.intelligence.EiSyncCoordinator? = null,
    private val homepageSnapshotStore: com.laterbox.app.movies.data.local.HomepageCompositionSnapshotStore? = null,
    private val coldStartRevalidationGate: java.util.concurrent.atomic.AtomicBoolean = processColdStartEiRevalidated,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val sessionRevalidationTtlMs: Long = DEFAULT_SESSION_REVALIDATION_TTL_MS,
    private val processSessionId: String = WatchProcessSession.currentProcessSessionId,
    private val atomicCompositionCeilingMs: Long = DEFAULT_ATOMIC_COMPOSITION_CEILING_MS
) : ViewModel() {

    val currentProcessSessionId: String
        get() = processSessionId

    private val _feedSessionState = MutableStateFlow<WatchFeedSessionState>(
        WatchFeedSessionState.InitialLoading(processSessionId)
    )
    val feedSessionState: StateFlow<WatchFeedSessionState> = _feedSessionState.asStateFlow()

    private val _savedScrollAnchor = MutableStateFlow(WatchScrollAnchor(processSessionId = processSessionId))
    val savedScrollAnchor: StateFlow<WatchScrollAnchor> = _savedScrollAnchor.asStateFlow()

    fun saveScrollAnchor(firstVisibleItemIndex: Int, firstVisibleItemScrollOffset: Int) {
        val safeIndex = firstVisibleItemIndex.coerceAtLeast(0)
        val safeOffset = firstVisibleItemScrollOffset.coerceAtLeast(0)
        val current = _savedScrollAnchor.value
        if (current.processSessionId != processSessionId ||
            current.firstVisibleItemIndex != safeIndex ||
            current.firstVisibleItemScrollOffset != safeOffset
        ) {
            _savedScrollAnchor.value = WatchScrollAnchor(
                processSessionId = processSessionId,
                firstVisibleItemIndex = safeIndex,
                firstVisibleItemScrollOffset = safeOffset
            )
        }
    }

    private val _uiState = MutableStateFlow(
        MoviesHomeUiState(
            isLoading = true,
            feedSessionState = WatchFeedSessionState.InitialLoading(processSessionId),
            isContinueWatchingLoading = true,
            isHeroCarouselLoading = true,
            isCatalogueRowsLoading = true
        )
    )
    val uiState: StateFlow<MoviesHomeUiState> = _uiState.asStateFlow()

    private val _homepageLayoutState = MutableStateFlow(HomepageLayoutState.NOT_LOADED)
    val homepageLayoutState: StateFlow<HomepageLayoutState> = _homepageLayoutState.asStateFlow()

    private val _continueWatchingState = MutableStateFlow(ContinueWatchingSectionState())
    val continueWatchingState: StateFlow<ContinueWatchingSectionState> = _continueWatchingState.asStateFlow()

    private val _heroCarouselState = MutableStateFlow(HeroCarouselSectionState())
    val heroCarouselState: StateFlow<HeroCarouselSectionState> = _heroCarouselState.asStateFlow()

    private val _catalogueRowsState = MutableStateFlow(CatalogueRowsSectionState())
    val catalogueRowsState: StateFlow<CatalogueRowsSectionState> = _catalogueRowsState.asStateFlow()

    private val _markingWatchedState = MutableStateFlow<MarkingWatchedToastState>(MarkingWatchedToastState.Idle)
    val markingWatchedState: StateFlow<MarkingWatchedToastState> = _markingWatchedState.asStateFlow()
    private val markWatchedSeq = java.util.concurrent.atomic.AtomicLong(0L)

    private data class ComputedDiscoveryBundle(
        val signature: Long,
        val candidatePool: List<MovieTitleSummary>,
        val becauseYouWatchedGroups: List<BecauseYouWatchedGroup>,
        val personalizedForYouRail: List<PersonalizedTitleRecommendation>,
        val isPersonalizationActive: Boolean,
        val recentlyAddedRail: List<MovieTitleSummary>,
        val personalizedSections: List<com.laterbox.app.movies.domain.model.BrowseSection>,
        val availableLanguages: List<String>,
        val surprisePick: SurprisePickResult?,
        val newEpisodesRail: List<MovieTitleSummary> = emptyList(),
        val recommendedDiscoveriesRail: List<MovieTitleSummary> = emptyList(),
        val popularInInterestsRail: List<MovieTitleSummary> = emptyList(),
        val rankedHeroBanners: List<MovieTitleSummary> = emptyList(),
        val eiHeroPicks: List<PersonalizedTitleRecommendation> = emptyList(),
        val homepagePlan: com.laterbox.app.intelligence.model.HomepageCompositionPlan? = null
    )

    private var loadJob: Job? = null
    private var topRatedJob: Job? = null
    private var newestJob: Job? = null
    private var filterJob: Job? = null
    private var suggestJob: Job? = null
    private var discoveryJob: Job? = null
    private var cloudDiscoveryJob: Job? = null
    private var coldStartRevalidateJob: Job? = null
    private var surpriseJob: Job? = null
    private var feedbackMapJob: Job? = null
    private val loadGeneration = AtomicLong(0L)
    private val discoveryGeneration = AtomicLong(0L)
    private var suggestRequestSeq: Long = 0L
    private var filterRequestSeq: Long = 0L
    private var activeSuggestedNormalized: String? = null
    private var lastSuggestedNormalized: String? = null
    private var lastConfigKey: MoviesConfigSnapshot? = null
    private var latestNonTrailerHistory: List<WatchHistoryItem> = emptyList()
    private var rawFilteredItems: List<MovieTitleSummary> = emptyList()
    private var rawWatchlist: List<MovieTitleSummary> = emptyList()
    private var rawContinueWatching: List<WatchHistoryItem> = emptyList()
    private var rawRecentlyViewed: List<MovieTitleSummary> = emptyList()
    private var rawHiddenKeys: Set<String> = emptySet()
    private var latestNewestPool: List<MovieTitleSummary> = emptyList()
    private val pendingRemovedContinueWatchingKeys = mutableMapOf<String, Long>()
    private val pendingRemovedRecentlyViewedKeys = mutableMapOf<String, Long>()
    private val pendingHiddenMediaKeys = mutableSetOf<String>()
    private val pendingWatchlistAdded = linkedMapOf<String, MovieTitleSummary>()
    private val pendingWatchlistRemovedKeys = mutableSetOf<String>()
    private val inFlightMutationKeys = mutableSetOf<String>()
    private var surpriseSeed: Long = 101L
    private var surprisePreferredKind: MediaKind? = null
    @Volatile private var latestFacets: List<UserTasteFacetEntity> = emptyList()
    @Volatile private var latestMediaCues: List<IntelligenceSignalEntity> = emptyList()
    @Volatile private var latestTitleFeedback: List<com.laterbox.app.data.local.entity.TitleFeedbackEntity> = emptyList()
    @Volatile private var latestBehavioralSignals: List<IntelligenceSignalEntity> = emptyList()
    @Volatile private var remoteExperienceIntelligenceEnabled: Boolean = true
    private data class StagedSessionSnapshot(
        val signature: Long,
        val candidatePool: List<MovieTitleSummary>,
        val becauseYouWatchedGroups: List<BecauseYouWatchedGroup>,
        val personalizedForYouRail: List<PersonalizedTitleRecommendation>,
        val isPersonalizationActive: Boolean,
        val recentlyAddedRail: List<MovieTitleSummary>,
        val personalizedSections: List<com.laterbox.app.movies.domain.model.BrowseSection>,
        val availableLanguages: List<String>,
        val surprisePick: SurprisePickResult?,
        val feed: MoviesHomeFeed? = null,
        val topRatedRail: List<MovieTitleSummary>? = null,
        val hasCloudOverlay: Boolean = false,
        val newEpisodesRail: List<MovieTitleSummary> = emptyList(),
        val recommendedDiscoveriesRail: List<MovieTitleSummary> = emptyList(),
        val popularInInterestsRail: List<MovieTitleSummary> = emptyList(),
        val rankedHeroBanners: List<MovieTitleSummary> = emptyList(),
        val eiHeroPicks: List<PersonalizedTitleRecommendation> = emptyList(),
        val homepagePlan: com.laterbox.app.intelligence.model.HomepageCompositionPlan? = null,
        val activeV3Composition: com.laterbox.app.intelligence.HomepageCompositionV3Dto? = null
    )

    private val _hasPendingSessionRefresh = MutableStateFlow(false)
    val hasPendingSessionRefresh: StateFlow<Boolean> = _hasPendingSessionRefresh.asStateFlow()

    @Volatile private var lastComputedSignature: Long? = null
    @Volatile private var lastPublishedDiscoverySignature: Long? = null
    @Volatile private var lastComputedBundle: ComputedDiscoveryBundle? = null
    @Volatile private var isMoviesSessionActive: Boolean = true
    @Volatile private var hasEstablishedSessionFeed: Boolean = false
    @Volatile private var pendingExplicitRefreshApply: Boolean = false
    @Volatile private var pendingSessionSnapshot: StagedSessionSnapshot? = null
    @Volatile private var activeSessionSnapshot: WatchSessionSnapshot? = null
    @Volatile private var activeCloudCandidateIds: List<String>? = null
    @Volatile private var activeAccountScope: String = ""
    @Volatile private var snapshotPersistJob: Job? = null
    private val sessionExposureCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun logWatchSession(event: String, detail: String = "") {
        if (!BuildConfig.DEBUG) return
        runCatching {
            val suffix = if (detail.isBlank()) "" else " $detail"
            android.util.Log.d("WatchFeedSession", "session=$processSessionId event=$event$suffix")
        }
    }

    private fun hasActiveSessionSnapshot(): Boolean {
        val snap = activeSessionSnapshot ?: return false
        return snap.processSessionId == processSessionId && snap.isValidComplete()
    }

    private fun updateFeedSessionState(newState: WatchFeedSessionState) {
        _feedSessionState.value = newState
        _uiState.update { current ->
            if (current.feedSessionState == newState) current
            else current.copy(feedSessionState = newState)
        }
    }

    private fun buildAtomicWatchSnapshot(
        scope: String,
        feed: MoviesHomeFeed,
        topRatedRail: List<MovieTitleSummary>,
        bundle: ComputedDiscoveryBundle,
        overlay: com.laterbox.app.intelligence.HybridHomeDiscoveryOverlay?,
        excludedKeys: Set<String>
    ): WatchSessionSnapshot {
        val staged = buildStagedSnapshot(
            bundle = bundle,
            overlay = overlay,
            feed = feed,
            topRatedRail = topRatedRail.ifEmpty { null }
        )
        val rawState = applyDiscoveryBundle(
            current = _uiState.value.copy(
                feed = feed,
                topRatedRail = topRatedRail
            ),
            bundle = bundle,
            overlay = overlay
        )
        val filteredState = if (excludedKeys.isEmpty()) {
            rawState
        } else {
            excludeKeysFromDiscoveryState(excludedKeys, rawState)
        }
        return WatchSessionSnapshot(
            processSessionId = processSessionId,
            accountScope = scope,
            composedAtMs = clockMs(),
            signature = bundle.signature,
            feed = feed,
            rankedHeroBanners = filteredState.rankedHeroBanners,
            eiHeroPicks = filteredState.eiHeroPicks,
            topRatedRail = filteredState.topRatedRail,
            recentlyAddedRail = filteredState.recentlyAddedRail,
            personalizedSections = filteredState.personalizedSections,
            becauseYouWatchedGroups = filteredState.becauseYouWatchedGroups,
            personalizedForYouRail = filteredState.personalizedForYouRail,
            isPersonalizationActive = filteredState.isPersonalizationActive,
            newEpisodesRail = filteredState.newEpisodesRail,
            recommendedDiscoveriesRail = filteredState.recommendedDiscoveriesRail,
            popularInInterestsRail = filteredState.popularInInterestsRail,
            availableLanguages = filteredState.availableLanguages,
            surprisePick = filteredState.surprisePick,
            homepagePlan = staged.homepagePlan ?: filteredState.homepagePlan,
            activeV3Composition = staged.activeV3Composition ?: filteredState.activeV3Composition,
            hasCloudOverlay = overlay != null
        )
    }

    private fun applyWatchSnapshotToUiState(
        current: MoviesHomeUiState,
        snapshot: WatchSessionSnapshot,
        sessionState: WatchFeedSessionState,
        layoutState: HomepageLayoutState,
        isRefreshing: Boolean = false,
        errorMessage: String? = null,
        actionErrorMessage: String? = current.actionErrorMessage
    ): MoviesHomeUiState = current.copy(
        isLoading = false,
        isRefreshing = isRefreshing,
        feedSessionState = sessionState,
        homepageLayoutState = layoutState,
        isHeroCarouselLoading = false,
        isCatalogueRowsLoading = false,
        feed = snapshot.feed,
        rankedHeroBanners = snapshot.rankedHeroBanners,
        eiHeroPicks = snapshot.eiHeroPicks,
        topRatedRail = snapshot.topRatedRail,
        recentlyAddedRail = snapshot.recentlyAddedRail,
        personalizedSections = snapshot.personalizedSections,
        becauseYouWatchedGroups = snapshot.becauseYouWatchedGroups,
        personalizedForYouRail = snapshot.personalizedForYouRail,
        isPersonalizationActive = snapshot.isPersonalizationActive,
        newEpisodesRail = snapshot.newEpisodesRail,
        recommendedDiscoveriesRail = snapshot.recommendedDiscoveriesRail,
        popularInInterestsRail = snapshot.popularInInterestsRail,
        availableLanguages = snapshot.availableLanguages,
        surprisePick = snapshot.surprisePick,
        homepagePlan = snapshot.homepagePlan,
        activeV3Composition = snapshot.activeV3Composition,
        errorMessage = errorMessage,
        actionErrorMessage = actionErrorMessage
    )

    private fun syncActiveSnapshotFromCurrentUiState() {
        val existing = activeSessionSnapshot ?: return
        if (existing.processSessionId != processSessionId) return
        val cur = _uiState.value
        val curFeed = cur.feed ?: return
        val updated = existing.copy(
            feed = curFeed,
            rankedHeroBanners = cur.rankedHeroBanners,
            eiHeroPicks = cur.eiHeroPicks,
            topRatedRail = cur.topRatedRail,
            recentlyAddedRail = cur.recentlyAddedRail,
            personalizedSections = cur.personalizedSections,
            becauseYouWatchedGroups = cur.becauseYouWatchedGroups,
            personalizedForYouRail = cur.personalizedForYouRail,
            isPersonalizationActive = cur.isPersonalizationActive,
            newEpisodesRail = cur.newEpisodesRail,
            recommendedDiscoveriesRail = cur.recommendedDiscoveriesRail,
            popularInInterestsRail = cur.popularInInterestsRail,
            availableLanguages = cur.availableLanguages,
            surprisePick = cur.surprisePick,
            homepagePlan = cur.homepagePlan,
            activeV3Composition = cur.activeV3Composition
        )
        activeSessionSnapshot = updated
        val nextSessionState = when (val curSession = _feedSessionState.value) {
            is WatchFeedSessionState.Ready -> WatchFeedSessionState.Ready(updated)
            is WatchFeedSessionState.Refreshing -> WatchFeedSessionState.Refreshing(updated)
            is WatchFeedSessionState.ReadyWithRefreshError -> WatchFeedSessionState.ReadyWithRefreshError(updated, curSession.message)
            else -> curSession
        }
        if (nextSessionState != _feedSessionState.value) {
            updateFeedSessionState(nextSessionState)
        }
    }

    private fun isLayoutPinnedForSession(): Boolean =
        _homepageLayoutState.value == HomepageLayoutState.COMPLETE_LAYOUT_PINNED &&
            !pendingExplicitRefreshApply

    private fun updateHomepageLayoutState(newState: HomepageLayoutState) {
        _homepageLayoutState.value = newState
        _uiState.update { current ->
            if (current.homepageLayoutState == newState) current
            else current.copy(homepageLayoutState = newState)
        }
    }

    private fun persistCurrentLayoutSnapshotAsync() {
        val store = homepageSnapshotStore ?: return
        val state = _uiState.value
        val feed = state.feed ?: return
        val scope = activeAccountScope.ifBlank { return }
        val snap = com.laterbox.app.movies.data.local.PersistedHomepageCompositionSnapshot(
            accountScope = scope,
            sessionId = processSessionId,
            personalizationEnabled = state.cloudPersonalizationConsent && remoteExperienceIntelligenceEnabled,
            generatedAtMs = System.currentTimeMillis(),
            feed = feed,
            rankedHeroBanners = state.rankedHeroBanners,
            eiHeroPicks = state.eiHeroPicks,
            becauseYouWatchedGroups = state.becauseYouWatchedGroups,
            personalizedForYouRail = state.personalizedForYouRail,
            isPersonalizationActive = state.isPersonalizationActive,
            recentlyAddedRail = state.recentlyAddedRail,
            recommendedDiscoveriesRail = state.recommendedDiscoveriesRail,
            popularInInterestsRail = state.popularInInterestsRail,
            newEpisodesRail = state.newEpisodesRail,
            topRatedRail = state.topRatedRail,
            personalizedSections = state.personalizedSections,
            availableLanguages = state.availableLanguages,
            surprisePick = state.surprisePick,
            homepagePlan = state.homepagePlan,
            activeV3Composition = state.activeV3Composition
        )
        snapshotPersistJob?.cancel()
        snapshotPersistJob = viewModelScope.launch {
            runCatching { store.saveSnapshot(snap) }
        }
    }

    @Volatile
    private var lastFeedLoadedAtMs: Long = 0L

    @Volatile
    private var backgroundRevalidationJob: Job? = null

    @Volatile
    private var warmCacheJob: Job? = null

    @Volatile
    private var promoteWarmOverlayOnArrival: Boolean = false

    fun onMoviesSessionEntered() {
        isMoviesSessionActive = true
        val activeSnap = activeSessionSnapshot
        logWatchSession(
            event = "watch_entered",
            detail = "state=${_feedSessionState.value::class.simpleName} sections=${activeSnap?.populatedSectionCount() ?: 0}"
        )
        // Strict active-session preservation: ordinary tab navigation or app foregrounding
        // NEVER invalidates, rebuilds, or replaces a healthy current-session Watch feed.
    }

    fun onMoviesSessionExited() {
        isMoviesSessionActive = false
        val activeSnap = activeSessionSnapshot
        logWatchSession(
            event = "watch_exited",
            detail = "state=${_feedSessionState.value::class.simpleName} preservedSections=${activeSnap?.populatedSectionCount() ?: 0}"
        )
    }

    private fun revalidateStaleFeedInBackground() {
        if (backgroundRevalidationJob?.isActive == true || loadJob?.isActive == true) return
        val startGen = loadGeneration.get()
        val capturedScope = activeAccountScope
        backgroundRevalidationJob = viewModelScope.launch {
            val currentBefore = _uiState.value
            val existingFeed = currentBefore.feed ?: return@launch
            val result = runCatching {
                moviesRepository.getHomeFeed(forceRefresh = true)
            }.getOrNull() ?: return@launch
            ensureActive()
            if (startGen != loadGeneration.get() || activeAccountScope != capturedScope) return@launch

            val freshFeed = result.getOrNull() ?: return@launch
            if (freshFeed.sections.isEmpty() && existingFeed.sections.isNotEmpty()) {
                return@launch
            }

            val topRated = runCatching {
                moviesRepository.getCatalogue(
                    kind = null,
                    page = 1,
                    pageSize = 12,
                    sort = CatalogueSort.TOP_RATED
                ).getOrNull()?.items.orEmpty().distinctBy { it.compositeId }
            }.getOrDefault(emptyList())
            val newest = runCatching {
                moviesRepository.getCatalogue(
                    kind = null,
                    page = 1,
                    pageSize = 12,
                    sort = CatalogueSort.NEWEST
                ).getOrNull()?.items.orEmpty().distinctBy { it.compositeId }
            }.getOrDefault(emptyList())
            ensureActive()
            if (startGen != loadGeneration.get() || activeAccountScope != capturedScope) return@launch
            if (newest.isNotEmpty()) {
                latestNewestPool = newest
            }

            val settledState = _uiState.value.copy(
                feed = freshFeed,
                topRatedRail = topRated.ifEmpty { _uiState.value.topRatedRail }
            )
            val bundle = computeDiscoveryBundleOffMain(settledState)
            val coordinator = hybridRecommendationCoordinator
            val overlay = if (remoteExperienceIntelligenceEnabled &&
                settledState.cloudPersonalizationConsent &&
                coordinator != null &&
                bundle.candidatePool.isNotEmpty()
            ) {
                runCatching {
                    coordinator.fetchHybridOverlay(
                        candidatePool = bundle.candidatePool,
                        watchHistory = latestNonTrailerHistory,
                        watchlist = effectiveWatchlist(),
                        hiddenMediaKeys = settledState.hiddenMediaKeys,
                        sessionExposureCounts = sessionExposureCounts.toMap(),
                        recentSearchHints = settledState.recentSearches.take(8),
                        forceRefresh = true
                    )
                }.getOrNull()
            } else {
                null
            }
            ensureActive()
            if (startGen != loadGeneration.get() || activeAccountScope != capturedScope) return@launch

            val staged = buildStagedSnapshot(
                bundle = bundle,
                overlay = overlay,
                feed = freshFeed,
                topRatedRail = topRated.ifEmpty { null }
            )
            lastFeedLoadedAtMs = clockMs()
            if (isMoviesSessionActive) {
                pendingSessionSnapshot = staged
                promotePendingSessionSnapshot(allowDuringPinned = true)
            } else {
                pendingSessionSnapshot = staged
                _hasPendingSessionRefresh.value = true
            }
        }
    }

    private fun promotePendingSessionSnapshot(allowDuringPinned: Boolean = false) {
        if (!allowDuringPinned && isLayoutPinnedForSession()) return
        val staged = pendingSessionSnapshot ?: return
        pendingSessionSnapshot = null
        _hasPendingSessionRefresh.value = false
        val excludedKeys = _uiState.value.hiddenMediaKeys
        val dislikedKeys = _uiState.value.titleReactions
            .filterValues { it == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE }
            .keys
        val combinedExclusions = if (dislikedKeys.isEmpty()) excludedKeys else excludedKeys + dislikedKeys
        _uiState.update { current ->
            val safeFeed = when {
                staged.feed == null -> current.feed
                staged.feed.sections.isEmpty() && !current.feed?.sections.isNullOrEmpty() -> current.feed
                else -> staged.feed
            }
            val currentVisibleCount = current.homepagePlan?.sections?.count { it.isVisible } ?: 0
            val stagedVisibleCount = staged.homepagePlan?.sections?.count { it.isVisible } ?: 0
            val safePlan = when {
                staged.homepagePlan == null -> current.homepagePlan
                !staged.hasCloudOverlay && currentVisibleCount > stagedVisibleCount -> current.homepagePlan
                else -> staged.homepagePlan
            }
            val updated = current.copy(
                becauseYouWatchedGroups = staged.becauseYouWatchedGroups.ifEmpty { current.becauseYouWatchedGroups },
                personalizedForYouRail = staged.personalizedForYouRail.ifEmpty { current.personalizedForYouRail },
                isPersonalizationActive = staged.isPersonalizationActive || current.isPersonalizationActive,
                recentlyAddedRail = staged.recentlyAddedRail.ifEmpty { current.recentlyAddedRail },
                personalizedSections = staged.personalizedSections.ifEmpty { current.personalizedSections },
                availableLanguages = staged.availableLanguages.ifEmpty { current.availableLanguages },
                surprisePick = staged.surprisePick ?: current.surprisePick,
                feed = safeFeed,
                topRatedRail = staged.topRatedRail?.takeIf { it.isNotEmpty() } ?: current.topRatedRail,
                newEpisodesRail = staged.newEpisodesRail.ifEmpty { current.newEpisodesRail },
                recommendedDiscoveriesRail = staged.recommendedDiscoveriesRail.ifEmpty { current.recommendedDiscoveriesRail },
                popularInInterestsRail = staged.popularInInterestsRail.ifEmpty { current.popularInInterestsRail },
                rankedHeroBanners = staged.rankedHeroBanners.ifEmpty { current.rankedHeroBanners },
                eiHeroPicks = staged.eiHeroPicks.ifEmpty { current.eiHeroPicks },
                homepagePlan = safePlan,
                activeV3Composition = staged.activeV3Composition ?: current.activeV3Composition
            )
            if (combinedExclusions.isEmpty()) updated else excludeKeysFromDiscoveryState(combinedExclusions, updated)
        }
        lastPublishedDiscoverySignature = staged.signature
        if (_uiState.value.feed != null) {
            updateHomepageLayoutState(HomepageLayoutState.COMPLETE_LAYOUT_PINNED)
        }
        syncSectionFlowsFromUiState()
        persistCurrentLayoutSnapshotAsync()
    }

    private fun buildStagedSnapshot(
        bundle: ComputedDiscoveryBundle,
        overlay: com.laterbox.app.intelligence.HybridHomeDiscoveryOverlay?,
        feed: MoviesHomeFeed? = null,
        topRatedRail: List<MovieTitleSummary>? = null
    ): StagedSessionSnapshot {
        val v3Comp = overlay?.v3Composition
        val currentState = _uiState.value
        val heroVisible = bundle.homepagePlan?.sections?.any {
            it.type == com.laterbox.app.intelligence.model.HomepageSectionType.HERO_SPOTLIGHT && it.isVisible
        } ?: true
        val effectivePlan = if (v3Comp != null && v3Comp.rails.isNotEmpty()) {
            com.laterbox.app.movies.domain.engine.HomepageComposer.composeFromCloud(
                composition = v3Comp,
                heroVisible = heroVisible,
                hasContinueWatching = currentState.continueWatching.isNotEmpty(),
                hasWatchlist = currentState.watchlist.isNotEmpty(),
                hasRecentlyAdded = (overlay.recentlyAdded.isNotEmpty() || bundle.recentlyAddedRail.isNotEmpty()),
                hasTopRated = ((topRatedRail ?: currentState.topRatedRail).isNotEmpty())
            )
        } else {
            bundle.homepagePlan
        }
        return StagedSessionSnapshot(
            signature = bundle.signature,
            candidatePool = bundle.candidatePool,
            becauseYouWatchedGroups = overlay?.becauseYouWatchedGroups?.takeIf { it.isNotEmpty() }
                ?: bundle.becauseYouWatchedGroups,
            personalizedForYouRail = overlay?.pickedForYou?.takeIf { it.isNotEmpty() }
                ?: bundle.personalizedForYouRail,
            isPersonalizationActive = bundle.isPersonalizationActive || (v3Comp?.personalized == true),
            recentlyAddedRail = overlay?.recentlyAdded?.takeIf { it.isNotEmpty() }
                ?: bundle.recentlyAddedRail,
            personalizedSections = bundle.personalizedSections,
            availableLanguages = bundle.availableLanguages,
            surprisePick = overlay?.surprisePick ?: bundle.surprisePick,
            feed = feed,
            topRatedRail = topRatedRail,
            hasCloudOverlay = overlay != null,
            newEpisodesRail = overlay?.newEpisodes?.takeIf { it.isNotEmpty() }
                ?: bundle.newEpisodesRail,
            recommendedDiscoveriesRail = overlay?.recommendedDiscoveries?.takeIf { it.isNotEmpty() }
                ?: bundle.recommendedDiscoveriesRail,
            popularInInterestsRail = overlay?.popularInInterests?.takeIf { it.isNotEmpty() }
                ?: bundle.popularInInterestsRail,
            rankedHeroBanners = bundle.rankedHeroBanners,
            eiHeroPicks = overlay?.eiHeroPicks ?: bundle.eiHeroPicks,
            homepagePlan = effectivePlan,
            activeV3Composition = v3Comp
        )
    }

    private fun matchesExcludedKeys(item: MovieTitleSummary, excluded: Set<String>): Boolean =
        item.stableMediaKey in excluded ||
            item.compositeId in excluded ||
            (!item.canonicalId.isNullOrBlank() && item.canonicalId in excluded)

    private fun excludeKeysFromDiscoveryState(
        excluded: Set<String>,
        state: MoviesHomeUiState
    ): MoviesHomeUiState {
        if (excluded.isEmpty()) return state
        return state.copy(
            becauseYouWatchedGroups = state.becauseYouWatchedGroups.mapNotNull { group ->
                val filteredItems = group.items.filterNot { matchesExcludedKeys(it, excluded) }
                if (filteredItems.isEmpty()) null else group.copy(items = filteredItems)
            },
            personalizedForYouRail = state.personalizedForYouRail.filterNot { matchesExcludedKeys(it.item, excluded) },
            recentlyAddedRail = state.recentlyAddedRail.filterNot { matchesExcludedKeys(it, excluded) },
            topRatedRail = state.topRatedRail.filterNot { matchesExcludedKeys(it, excluded) },
            personalizedSections = state.personalizedSections.mapNotNull { section ->
                val filteredItems = section.items.filterNot { matchesExcludedKeys(it, excluded) }
                if (filteredItems.isEmpty()) null else section.copy(items = filteredItems)
            },
            newEpisodesRail = state.newEpisodesRail.filterNot { matchesExcludedKeys(it, excluded) },
            recommendedDiscoveriesRail = state.recommendedDiscoveriesRail.filterNot { matchesExcludedKeys(it, excluded) },
            popularInInterestsRail = state.popularInInterestsRail.filterNot { matchesExcludedKeys(it, excluded) },
            rankedHeroBanners = state.rankedHeroBanners.filterNot { matchesExcludedKeys(it, excluded) },
            eiHeroPicks = state.eiHeroPicks.filterNot { matchesExcludedKeys(it.item, excluded) },
            surprisePick = state.surprisePick?.takeUnless { matchesExcludedKeys(it.pick, excluded) }
        )
    }

    private fun excludeKeysFromStagedSnapshot(excluded: Set<String>) {
        val staged = pendingSessionSnapshot ?: return
        if (excluded.isEmpty()) return
        pendingSessionSnapshot = staged.copy(
            becauseYouWatchedGroups = staged.becauseYouWatchedGroups.mapNotNull { group ->
                val filteredItems = group.items.filterNot { matchesExcludedKeys(it, excluded) }
                if (filteredItems.isEmpty()) null else group.copy(items = filteredItems)
            },
            personalizedForYouRail = staged.personalizedForYouRail.filterNot { matchesExcludedKeys(it.item, excluded) },
            recentlyAddedRail = staged.recentlyAddedRail.filterNot { matchesExcludedKeys(it, excluded) },
            topRatedRail = staged.topRatedRail?.filterNot { matchesExcludedKeys(it, excluded) },
            personalizedSections = staged.personalizedSections.mapNotNull { section ->
                val filteredItems = section.items.filterNot { matchesExcludedKeys(it, excluded) }
                if (filteredItems.isEmpty()) null else section.copy(items = filteredItems)
            },
            newEpisodesRail = staged.newEpisodesRail.filterNot { matchesExcludedKeys(it, excluded) },
            recommendedDiscoveriesRail = staged.recommendedDiscoveriesRail.filterNot { matchesExcludedKeys(it, excluded) },
            popularInInterestsRail = staged.popularInInterestsRail.filterNot { matchesExcludedKeys(it, excluded) },
            rankedHeroBanners = staged.rankedHeroBanners.filterNot { matchesExcludedKeys(it, excluded) },
            surprisePick = staged.surprisePick?.takeUnless { matchesExcludedKeys(it.pick, excluded) }
        )
    }

    private fun syncSectionFlowsFromUiState() {
        val current = _uiState.value
        _continueWatchingState.value = ContinueWatchingSectionState(
            isLoading = current.isContinueWatchingLoading,
            items = current.continueWatching
        )
        val fallbackHeroBanners = current.feed?.featuredBanners.orEmpty().let { raw ->
            HeroImageAspectCache.shared.seedFromSummaries(raw)
            val nonRejected = raw.filter {
                it.hasValidHeroBackdrop && !HeroImageAspectCache.shared.isRejectedOrBroken(it)
            }
            if (nonRejected.any { HeroImageAspectCache.shared.isVerifiedLandscape(it) }) {
                nonRejected.filter { HeroImageAspectCache.shared.isVerifiedLandscape(it) }
            } else {
                nonRejected
            }
        }.take(10)
        val activeHeroBanners = if (current.homepagePlan != null) {
            current.rankedHeroBanners
                .filterNot { HeroImageAspectCache.shared.isRejectedOrBroken(it) }
                .take(10)
        } else {
            fallbackHeroBanners
        }
        val activeHeroKeys = activeHeroBanners.flatMapTo(mutableSetOf()) {
            listOfNotNull(it.stableMediaKey, it.compositeId, it.canonicalId)
        }
        val activeEiHeroPicks = if (current.isPersonalizationActive) {
            current.eiHeroPicks
                .asSequence()
                .filter { HeroImageAspectCache.shared.isCandidateAcceptedForHero(it.item, requireVerifiedLandscape = true) }
                .filterNot { matchesExcludedKeys(it.item, activeHeroKeys) }
                .distinctBy { it.item.compositeId }
                .take(2)
                .toList()
        } else {
            emptyList()
        }
        _heroCarouselState.value = HeroCarouselSectionState(
            isLoading = current.isHeroCarouselLoading,
            banners = activeHeroBanners,
            eiHeroPicks = activeEiHeroPicks,
            errorMessage = if (current.feed == null) current.errorMessage else null
        )
        _catalogueRowsState.value = CatalogueRowsSectionState(
            isLoading = current.isCatalogueRowsLoading,
            feed = current.feed,
            topRatedRail = current.topRatedRail,
            recentlyAddedRail = current.recentlyAddedRail,
            personalizedSections = current.personalizedSections,
            becauseYouWatchedGroups = current.becauseYouWatchedGroups,
            personalizedForYouRail = current.personalizedForYouRail,
            newEpisodesRail = current.newEpisodesRail,
            recommendedDiscoveriesRail = current.recommendedDiscoveriesRail,
            popularInInterestsRail = current.popularInInterestsRail,
            homepagePlan = current.homepagePlan,
            surprisePick = current.surprisePick,
            isPersonalizationActive = current.isPersonalizationActive,
            errorMessage = if (current.feed == null) current.errorMessage else null
        )
    }

    private fun effectiveHiddenKeys(): Set<String> =
        if (pendingHiddenMediaKeys.isEmpty()) rawHiddenKeys else rawHiddenKeys + pendingHiddenMediaKeys

    private fun effectiveWatchlist(): List<MovieTitleSummary> {
        val hidden = effectiveHiddenKeys()
        val base = rawWatchlist.filterNot {
            it.stableMediaKey in pendingWatchlistRemovedKeys ||
                it.compositeId in pendingWatchlistRemovedKeys ||
                it.stableMediaKey in hidden ||
                it.compositeId in hidden
        }
        if (pendingWatchlistAdded.isEmpty()) return base
        val existingIds = base.mapTo(HashSet()) { it.compositeId }
        val prepended = pendingWatchlistAdded.values.filter {
            it.compositeId !in existingIds &&
                it.stableMediaKey !in hidden &&
                it.compositeId !in hidden
        }
        return prepended + base
    }

    private fun effectiveRecentlyViewed(): List<MovieTitleSummary> {
        val hidden = effectiveHiddenKeys()
        return rawRecentlyViewed.filterNot {
            it.stableMediaKey in pendingRemovedRecentlyViewedKeys ||
                it.compositeId in pendingRemovedRecentlyViewedKeys ||
                it.stableMediaKey in hidden ||
                it.compositeId in hidden
        }
    }

    private fun effectiveContinueWatching(): List<WatchHistoryItem> {
        val hidden = effectiveHiddenKeys()
        return rawContinueWatching.filterNot { entry ->
            val removedAt = pendingRemovedContinueWatchingKeys[entry.stableMediaKey]
                ?: pendingRemovedContinueWatchingKeys[entry.compositeId]
            val isPendingRemoval = removedAt != null && entry.lastWatchedAt <= removedAt
            isPendingRemoval ||
                entry.stableMediaKey in hidden ||
                entry.compositeId in hidden
        }
    }

    init {
        viewModelScope.launch {
            moviesRepository.movieBoxAvailability.collect { availability ->
                _uiState.update { current ->
                    val hasExistingContent = current.feed != null || current.homepagePlan != null
                    current.copy(
                        movieBoxAvailability = availability,
                        errorMessage = if (availability.status == MovieBoxAvailabilityStatus.UNAVAILABLE && !hasExistingContent) {
                            availability.message ?: current.errorMessage
                        } else {
                            current.errorMessage
                        }
                    )
                }
                if (availability.status == MovieBoxAvailabilityStatus.UNAVAILABLE && _uiState.value.feed == null) {
                    topRatedJob?.cancel()
                    newestJob?.cancel()
                }
                syncSectionFlowsFromUiState()
            }
        }
        viewModelScope.launch {
            HeroImageAspectCache.shared.revision.collect {
                syncSectionFlowsFromUiState()
            }
        }
        viewModelScope.launch {
            runCatching { moviesRepository.reconcileOfflineWatchHistory() }
        }
        viewModelScope.launch {
            moviesRepository.observeWatchlist().collect { list ->
                rawWatchlist = list
                _uiState.update { current ->
                    current.copy(watchlist = effectiveWatchlist())
                }
                scheduleDiscoveryRecompute(immediate = false)
            }
        }
        viewModelScope.launch {
            moviesRepository.observeContinueWatching(12).collect { history ->
                rawContinueWatching = history
                if (pendingRemovedContinueWatchingKeys.isNotEmpty()) {
                    val byKey = HashMap<String, WatchHistoryItem>(history.size * 2)
                    history.forEach { item ->
                        byKey[item.stableMediaKey] = item
                        byKey[item.compositeId] = item
                    }
                    val iterator = pendingRemovedContinueWatchingKeys.entries.iterator()
                    while (iterator.hasNext()) {
                        val (key, removedAt) = iterator.next()
                        val match = byKey[key]
                        if (match != null && match.lastWatchedAt > removedAt) {
                            iterator.remove()
                        } else if (match == null && !inFlightMutationKeys.contains("cw:$key")) {
                            iterator.remove()
                        }
                    }
                }
                val cwEffective = effectiveContinueWatching()
                _uiState.update {
                    it.copy(
                        isContinueWatchingLoading = false,
                        continueWatching = cwEffective
                    )
                }
                _continueWatchingState.value = ContinueWatchingSectionState(
                    isLoading = false,
                    items = cwEffective
                )
            }
        }
        viewModelScope.launch {
            combine(
                moviesRepository.observeMovieWatchHistory(30),
                moviesRepository.observeEpisodeWatchHistory(30)
            ) { movies, episodes ->
                (movies + episodes).sortedByDescending { it.lastWatchedAt }
            }.collect { combined ->
                latestNonTrailerHistory = combined
                scheduleDiscoveryRecompute(immediate = false)
            }
        }
        viewModelScope.launch {
            moviesRepository.observeRecentlyViewed(20).collect { list ->
                rawRecentlyViewed = list
                if (pendingRemovedRecentlyViewedKeys.isNotEmpty()) {
                    val presentKeys = list.flatMapTo(HashSet()) { listOf(it.stableMediaKey, it.compositeId) }
                    val iterator = pendingRemovedRecentlyViewedKeys.keys.iterator()
                    while (iterator.hasNext()) {
                        val key = iterator.next()
                        if (key !in presentKeys && !inFlightMutationKeys.contains("rv:$key")) {
                            iterator.remove()
                        }
                    }
                }
                _uiState.update { current ->
                    current.copy(recentlyViewed = effectiveRecentlyViewed())
                }
                scheduleDiscoveryRecompute(immediate = false)
            }
        }
        viewModelScope.launch {
            moviesRepository.observeOfflineAvailability().collect { matches ->
                _uiState.update { it.copy(offlineMatches = matches) }
            }
        }
        viewModelScope.launch {
            moviesRepository.observeCompletedTitleKeys().collect { completed ->
                _uiState.update { it.copy(completedTitleIds = completed) }
            }
        }
        viewModelScope.launch {
            moviesRepository.observeHiddenHistory(100).collect { hiddenList ->
                val keys = if (hiddenList.isEmpty()) emptySet() else withContext(computeDispatcher) {
                    hiddenList.flatMapTo(LinkedHashSet()) {
                        listOfNotNull(it.stableMediaKey, it.compositeId.takeIf { c -> c.isNotBlank() })
                    }
                }
                rawHiddenKeys = keys
                if (pendingHiddenMediaKeys.isNotEmpty()) {
                    pendingHiddenMediaKeys.removeAll(keys)
                }
                val effectiveHidden = effectiveHiddenKeys()
                val snapshotState = _uiState.value
                val rawSnapshot = rawFilteredItems
                val filtered = if (rawSnapshot.isEmpty()) emptyList() else withContext(computeDispatcher) {
                    MoviesDiscoveryEngine.filterTitles(
                        items = rawSnapshot,
                        kind = snapshotState.selectedKind,
                        genre = snapshotState.selectedGenre,
                        language = snapshotState.selectedLanguage,
                        country = snapshotState.selectedCountry,
                        year = snapshotState.selectedYear,
                        runtimeBucket = snapshotState.selectedRuntimeBucket,
                        hiddenMediaKeys = effectiveHidden
                    )
                }
                _uiState.update { current ->
                    val disliked = current.titleReactions
                        .filterValues { it == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE }
                        .keys
                    val excluded = if (disliked.isEmpty()) effectiveHidden else effectiveHidden + disliked
                    val base = current.copy(
                        hiddenMediaKeys = effectiveHidden,
                        watchlist = effectiveWatchlist(),
                        recentlyViewed = effectiveRecentlyViewed(),
                        continueWatching = effectiveContinueWatching(),
                        filteredItems = if (rawFilteredItems.isEmpty()) emptyList() else filtered
                    )
                    excludeKeysFromDiscoveryState(excluded, base)
                }
                val excludedForStage = effectiveHidden + _uiState.value.titleReactions
                    .filterValues { it == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE }
                    .keys
                excludeKeysFromStagedSnapshot(excludedForStage)
                syncActiveSnapshotFromCurrentUiState()
                syncSectionFlowsFromUiState()
                scheduleDiscoveryRecompute(immediate = false)
            }
        }
        if (collectionRepository != null) {
            viewModelScope.launch {
                collectionRepository.collectionsWithCountsSortedByRecency.collect { cols ->
                    _uiState.update { it.copy(collectionsWithCounts = cols) }
                }
            }
        }
        viewModelScope.launch {
            moviesRepository.observeRecentSearches(8).collect { recent ->
                _uiState.update { it.copy(recentSearches = recent) }
            }
        }
        viewModelScope.launch {
            userPreferencesRepository.migrateLegacyMoviesPreferences()
            userPreferencesRepository.userPreferencesFlow
                .map { prefs ->
                    MoviesConfigSnapshot(
                        useSampleFixturesOnly = BuildConfig.DEBUG && prefs.moviesUseSampleFixturesOnly,
                        movieBoxBaseUrl = prefs.movieBoxApiBaseUrl
                    )
                }
                .distinctUntilChanged()
                .collect { config ->
                    val changed = lastConfigKey != null && lastConfigKey != config
                    lastConfigKey = config
                    val effectiveBase = config.movieBoxBaseUrl.ifBlank { BuildConfig.MOVIEBOX_API_BASE_URL }
                    _uiState.update {
                        it.copy(
                            movieBoxApiBaseUrl = config.movieBoxBaseUrl,
                            effectiveMovieBoxBaseUrl = effectiveBase,
                            useSampleFixturesOnly = config.useSampleFixturesOnly,
                            isRefreshing = if (changed && it.feed != null) true else it.isRefreshing
                        )
                    }
                    if (changed || _uiState.value.feed == null) {
                        loadHome(forceRefresh = changed)
                        if (changed && _uiState.value.isFilteredMode) {
                            loadFiltered(page = 1, append = false)
                        }
                    }
                }
        }
        viewModelScope.launch {
            userPreferencesRepository.userPreferencesFlow
                .map { it.accountScope }
                .distinctUntilChanged()
                .collect { scope ->
                    val prevScope = activeAccountScope
                    activeAccountScope = scope
                    if (prevScope.isNotBlank() && prevScope != scope) {
                        logWatchSession("account_switched", "from=$prevScope to=$scope")
                        loadGeneration.incrementAndGet()
                        cloudDiscoveryJob?.cancel()
                        discoveryJob?.cancel()
                        loadJob?.cancel()
                        backgroundRevalidationJob?.cancel()
                        warmCacheJob?.cancel()
                        topRatedJob?.cancel()
                        newestJob?.cancel()
                        lastFeedLoadedAtMs = 0L
                        activeSessionSnapshot = null
                        pendingSessionSnapshot = null
                        _hasPendingSessionRefresh.value = false
                        hasEstablishedSessionFeed = false
                        pendingExplicitRefreshApply = false
                        lastComputedSignature = null
                        lastPublishedDiscoverySignature = null
                        lastComputedBundle = null
                        _savedScrollAnchor.value = WatchScrollAnchor(processSessionId = processSessionId)
                        updateHomepageLayoutState(HomepageLayoutState.NOT_LOADED)
                        updateFeedSessionState(WatchFeedSessionState.InitialLoading(processSessionId))
                        runCatching { homepageSnapshotStore?.clearScopeSnapshot(prevScope) }
                        _uiState.update {
                            it.copy(
                                isLoading = true,
                                isRefreshing = false,
                                isHeroCarouselLoading = true,
                                isCatalogueRowsLoading = true,
                                feedSessionState = WatchFeedSessionState.InitialLoading(processSessionId),
                                feed = null,
                                errorMessage = null,
                                rankedHeroBanners = emptyList(),
                                eiHeroPicks = emptyList(),
                                becauseYouWatchedGroups = emptyList(),
                                personalizedForYouRail = emptyList(),
                                recentlyAddedRail = emptyList(),
                                recommendedDiscoveriesRail = emptyList(),
                                popularInInterestsRail = emptyList(),
                                newEpisodesRail = emptyList(),
                                topRatedRail = emptyList(),
                                personalizedSections = emptyList(),
                                homepagePlan = null,
                                activeV3Composition = null,
                                surprisePick = null
                            )
                        }
                        syncSectionFlowsFromUiState()
                        loadHome(forceRefresh = true)
                    }
                }
        }
        viewModelScope.launch {
            userPreferencesRepository.userPreferencesFlow
                .map { it.cloudPersonalizationConsent to it.cloudPersonalizationBannerDismissed }
                .distinctUntilChanged()
                .collect { (consent, bannerDismissed) ->
                    val prevConsent = _uiState.value.cloudPersonalizationConsent
                    _uiState.update {
                        it.copy(
                            cloudPersonalizationConsent = consent,
                            cloudPersonalizationBannerDismissed = bannerDismissed,
                            activeV3Composition = if (consent) it.activeV3Composition else null
                        )
                    }
                    if (prevConsent && !consent) {
                        cloudDiscoveryJob?.cancel()
                        pendingSessionSnapshot = null
                        _hasPendingSessionRefresh.value = false
                        val curScope = activeAccountScope
                        if (curScope.isNotBlank()) {
                            runCatching { homepageSnapshotStore?.clearScopeSnapshot(curScope) }
                        }
                        if (_uiState.value.feed != null) {
                            pendingExplicitRefreshApply = true
                            updateHomepageLayoutState(HomepageLayoutState.COMPOSITION_RESOLVING)
                        }
                        scheduleDiscoveryRecompute(immediate = true)
                    } else if (!prevConsent && consent && _uiState.value.feed != null) {
                        pendingExplicitRefreshApply = true
                        updateHomepageLayoutState(HomepageLayoutState.COMPOSITION_RESOLVING)
                        scheduleDiscoveryRecompute(immediate = true)
                    }
                }
        }
        if (remoteConfigManager != null) {
            viewModelScope.launch {
                remoteConfigManager.state
                    .map {
                        it.activeConfig.isFeatureEnabled(
                            RemoteCapabilities.KEY_EXPERIENCE_INTELLIGENCE,
                            defaultValue = true
                        )
                    }
                    .distinctUntilChanged()
                    .collect { enabled ->
                        val changed = remoteExperienceIntelligenceEnabled != enabled
                        remoteExperienceIntelligenceEnabled = enabled
                        if (changed && _uiState.value.feed != null) {
                            pendingExplicitRefreshApply = true
                            updateHomepageLayoutState(HomepageLayoutState.COMPOSITION_RESOLVING)
                            scheduleDiscoveryRecompute(immediate = true)
                        }
                    }
            }
        }
        if (userUnderstandingRepository != null) {
            viewModelScope.launch {
                userUnderstandingRepository.observeAllFacets()
                    .map { facets ->
                        facets.filter {
                            !it.isSuppressedByUser &&
                                (it.surfaceScope == IntelligenceSurfaceScope.MOVIES.name ||
                                    it.surfaceScope == IntelligenceSurfaceScope.ALL.name)
                        }
                    }
                    .distinctUntilChanged()
                    .collect { facets ->
                        latestFacets = facets
                        scheduleDiscoveryRecompute(immediate = false)
                    }
            }
            viewModelScope.launch {
                userUnderstandingRepository.observeSignalCount()
                    .distinctUntilChanged()
                    .collect {
                        val cues = runCatching {
                            userUnderstandingRepository.getRecentMediaCueSignals()
                        }.getOrDefault(emptyList())
                        val signals = runCatching {
                            userUnderstandingRepository.getRecentSignals(limit = 120)
                        }.getOrDefault(emptyList())
                            .filter { it.isMediaCue || it.surfaceScope == IntelligenceSurfaceScope.MOVIES.name }
                        if (cues != latestMediaCues || signals != latestBehavioralSignals) {
                            latestMediaCues = cues
                            latestBehavioralSignals = signals
                            scheduleDiscoveryRecompute(immediate = false)
                        }
                    }
            }
        }
        viewModelScope.launch {
            moviesRepository.observeAllTitleFeedback().collect { list ->
                latestTitleFeedback = list
                val mapped = if (list.isEmpty()) {
                    emptyMap()
                } else {
                    withContext(computeDispatcher) {
                        val map = LinkedHashMap<String, com.laterbox.app.data.local.entity.TitleReaction>(list.size * 3)
                        for (entry in list) {
                            val reaction = runCatching {
                                com.laterbox.app.data.local.entity.TitleReaction.valueOf(entry.reaction)
                            }.getOrNull() ?: continue
                            map[entry.mediaKey] = reaction
                            map[entry.compositeId] = reaction
                            entry.canonicalId?.takeIf { it.isNotBlank() }?.let { map[it] = reaction }
                        }
                        map
                    }
                }
                _uiState.update { it.copy(titleReactions = mapped) }
                scheduleDiscoveryRecompute(immediate = false)
            }
        }
    }

    fun refresh() {
        val currentSession = _feedSessionState.value
        if (currentSession is WatchFeedSessionState.InitialLoadFailed && currentSession.isRetrying && loadJob?.isActive == true) {
            return
        }
        pendingExplicitRefreshApply = true
        val existing = activeSessionSnapshot?.takeIf { it.processSessionId == processSessionId }
        if (existing != null) {
            updateHomepageLayoutState(HomepageLayoutState.EXPLICIT_REFRESHING)
            updateFeedSessionState(WatchFeedSessionState.Refreshing(existing))
        }
        loadHome(forceRefresh = true)
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        }
    }

    fun retryFiltered() {
        val current = _uiState.value
        if (!current.isFilteredMode || current.isLoadingFiltered) return
        loadFiltered(page = 1, append = false)
    }

    fun retryFilteredNextPage() {
        val current = _uiState.value
        if (!current.isFilteredMode || current.isLoadingFiltered || current.isLoadingMoreFiltered || !current.filteredHasMore) {
            return
        }
        loadFiltered(page = current.filteredPage + 1, append = true)
    }

    fun loadHome(forceRefresh: Boolean = false) {
        val existingSnapshot = activeSessionSnapshot?.takeIf {
            it.processSessionId == processSessionId && it.isValidComplete()
        }
        if (!forceRefresh && existingSnapshot != null && !pendingExplicitRefreshApply) {
            logWatchSession(
                event = "load_skipped_active_snapshot",
                detail = "sections=${existingSnapshot.populatedSectionCount()}"
            )
            return
        }
        val myLoadGen = loadGeneration.incrementAndGet()
        val wasExplicitRefresh = forceRefresh || pendingExplicitRefreshApply
        loadJob?.cancel()
        backgroundRevalidationJob?.cancel()
        warmCacheJob?.cancel()
        topRatedJob?.cancel()
        newestJob?.cancel()
        loadJob = viewModelScope.launch {
            var scopeNow = activeAccountScope
            if (scopeNow.isBlank()) {
                scopeNow = runCatching { userPreferencesRepository.userPreferencesFlow.first().accountScope }
                    .getOrDefault("install:default")
                activeAccountScope = scopeNow
            }

            val isInitialSessionLoad = existingSnapshot == null
            logWatchSession(
                event = "load_start",
                detail = "gen=$myLoadGen initial=$isInitialSessionLoad explicit=$wasExplicitRefresh scope=$scopeNow"
            )

            if (existingSnapshot != null) {
                updateHomepageLayoutState(HomepageLayoutState.EXPLICIT_REFRESHING)
                val refreshingState = WatchFeedSessionState.Refreshing(existingSnapshot)
                _feedSessionState.value = refreshingState
                _uiState.update { current ->
                    current.copy(
                        isLoading = false,
                        isRefreshing = true,
                        feedSessionState = refreshingState,
                        actionErrorMessage = null
                    )
                }
                syncSectionFlowsFromUiState()
            } else {
                val previousFailed = _feedSessionState.value as? WatchFeedSessionState.InitialLoadFailed
                // Hybrid SWR: if a recent (<30m, non-stale) cached home feed exists in Room/RAM,
                // paint it immediately (<50ms) while silently refreshing live data in the background.
                val freshCachedFeed = if (previousFailed == null && !wasExplicitRefresh) {
                    runCatching { moviesRepository.getCachedHomeFeedWithinStaleCeiling() }
                        .getOrNull()
                        ?.takeIf { !it.isStale && (it.feed.sections.any { s -> s.items.isNotEmpty() } || it.feed.featuredBanners.isNotEmpty()) }
                        ?.feed
                } else {
                    null
                }
                val nextState: WatchFeedSessionState = if (previousFailed != null) {
                    previousFailed.copy(isRetrying = true)
                } else {
                    WatchFeedSessionState.InitialLoading(processSessionId)
                }
                _feedSessionState.value = nextState
                _uiState.update { current ->
                    if (freshCachedFeed != null) {
                        current.copy(
                            isLoading = false,
                            isRefreshing = true,
                            feedSessionState = nextState,
                            isHeroCarouselLoading = false,
                            isCatalogueRowsLoading = false,
                            feed = freshCachedFeed,
                            rankedHeroBanners = freshCachedFeed.featuredBanners,
                            errorMessage = null,
                            actionErrorMessage = null
                        )
                    } else {
                        current.copy(
                            isLoading = previousFailed == null,
                            isRefreshing = previousFailed != null,
                            feedSessionState = nextState,
                            isHeroCarouselLoading = previousFailed == null,
                            isCatalogueRowsLoading = previousFailed == null,
                            feed = null,
                            rankedHeroBanners = emptyList(),
                            eiHeroPicks = emptyList(),
                            topRatedRail = emptyList(),
                            recentlyAddedRail = emptyList(),
                            personalizedSections = emptyList(),
                            becauseYouWatchedGroups = emptyList(),
                            personalizedForYouRail = emptyList(),
                            newEpisodesRail = emptyList(),
                            recommendedDiscoveriesRail = emptyList(),
                            popularInInterestsRail = emptyList(),
                            homepagePlan = null,
                            activeV3Composition = null,
                            surprisePick = null,
                            errorMessage = previousFailed?.message,
                            actionErrorMessage = null
                        )
                    }
                }
                syncSectionFlowsFromUiState()
            }

            // Strict new-session isolation: ALWAYS request a fresh primary feed from the live
            // provider (forceRefresh = true) so a previous process session's Room disk cache
            // can NEVER appear on initial load, loading placeholder, or failure fallback.
            // Launch secondary rails (topRated, newest) and local Room seeds in parallel with
            // the primary /home request so we pay 1 network RTT instead of 2+ serial hops.
            val boundedRailTimeoutMs: Long? = if (wasExplicitRefresh && existingSnapshot != null) {
                null
            } else {
                (atomicCompositionCeilingMs / 2L).coerceAtLeast(250L)
            }
            val boundedEiTimeoutMs: Long? = if (wasExplicitRefresh && existingSnapshot != null) {
                null
            } else {
                (atomicCompositionCeilingMs - (boundedRailTimeoutMs ?: 0L)).coerceAtLeast(250L)
            }

            val needFacetsSeed = latestFacets.isEmpty() && userUnderstandingRepository != null
            val needHistorySeed = latestNonTrailerHistory.isEmpty()
            val needWatchlistSeed = rawWatchlist.isEmpty()

            val parallelLoad = coroutineScope {
                val primaryDeferred = async { moviesRepository.getHomeFeed(forceRefresh = true) }
                val topRatedDeferred = async(com.laterbox.app.movies.domain.repository.SuppressGlobalOutageReporting) {
                    runCatching {
                        moviesRepository.getCatalogue(
                            kind = null,
                            page = 1,
                            pageSize = 12,
                            sort = CatalogueSort.TOP_RATED
                        ).getOrNull()?.items.orEmpty().distinctBy { m -> m.compositeId }
                    }.getOrDefault(emptyList())
                }
                val newestDeferred = async(com.laterbox.app.movies.domain.repository.SuppressGlobalOutageReporting) {
                    runCatching {
                        moviesRepository.getCatalogue(
                            kind = null,
                            page = 1,
                            pageSize = 12,
                            sort = CatalogueSort.NEWEST
                        ).getOrNull()?.items.orEmpty().distinctBy { m -> m.compositeId }
                    }.getOrDefault(emptyList())
                }
                val facetsDeferred: kotlinx.coroutines.Deferred<List<com.laterbox.app.data.local.entity.UserTasteFacetEntity>>? =
                    if (needFacetsSeed) {
                        async(computeDispatcher) {
                            runCatching {
                                userUnderstandingRepository!!.observeAllFacets().first().filter { facet ->
                                    !facet.isSuppressedByUser &&
                                        (facet.surfaceScope == IntelligenceSurfaceScope.MOVIES.name ||
                                            facet.surfaceScope == IntelligenceSurfaceScope.ALL.name)
                                }
                            }.getOrDefault(emptyList())
                        }
                    } else null
                val movieHistDeferred: kotlinx.coroutines.Deferred<List<WatchHistoryItem>>? =
                    if (needHistorySeed) {
                        async(computeDispatcher) {
                            runCatching { moviesRepository.observeMovieWatchHistory(30).first() }.getOrDefault(emptyList())
                        }
                    } else null
                val epHistDeferred: kotlinx.coroutines.Deferred<List<WatchHistoryItem>>? =
                    if (needHistorySeed) {
                        async(computeDispatcher) {
                            runCatching { moviesRepository.observeEpisodeWatchHistory(30).first() }.getOrDefault(emptyList())
                        }
                    } else null
                val watchlistDeferred: kotlinx.coroutines.Deferred<List<MovieTitleSummary>>? =
                    if (needWatchlistSeed) {
                        async(computeDispatcher) {
                            runCatching { moviesRepository.observeWatchlist().first() }.getOrDefault(emptyList())
                        }
                    } else null

                val primaryResult = primaryDeferred.await()
                if (primaryResult.isFailure) {
                    topRatedDeferred.cancel()
                    newestDeferred.cancel()
                    facetsDeferred?.cancel()
                    movieHistDeferred?.cancel()
                    epHistDeferred?.cancel()
                    watchlistDeferred?.cancel()
                    return@coroutineScope ParallelHomeLoadResult(primaryResult)
                }

                // Single shared deadline across secondary rails (instead of 2x sequential timeouts)
                val (resolvedTopRated, resolvedNewest) = if (boundedRailTimeoutMs != null) {
                    withContext(computeDispatcher) {
                        val deadlineAt = System.nanoTime() + boundedRailTimeoutMs * 1_000_000L
                        val remainingForNewest = ((deadlineAt - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
                        val n = kotlinx.coroutines.withTimeoutOrNull(remainingForNewest) { newestDeferred.await() }.orEmpty()
                        val remainingForTopRated = ((deadlineAt - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
                        val t = kotlinx.coroutines.withTimeoutOrNull(remainingForTopRated) { topRatedDeferred.await() }.orEmpty()
                        t to n
                    }
                } else {
                    topRatedDeferred.await() to newestDeferred.await()
                }

                val seededFacets = facetsDeferred?.await().orEmpty()
                val seededMovies = movieHistDeferred?.await().orEmpty()
                val seededEpisodes = epHistDeferred?.await().orEmpty()
                val seededWatchlist = watchlistDeferred?.await().orEmpty()

                ParallelHomeLoadResult(
                    primaryResult = primaryResult,
                    topRated = resolvedTopRated,
                    newest = resolvedNewest,
                    seededFacets = seededFacets,
                    seededMoviesHistory = seededMovies,
                    seededEpisodesHistory = seededEpisodes,
                    seededWatchlist = seededWatchlist
                )
            }
            val result = parallelLoad.primaryResult
            ensureActive()
            if (myLoadGen != loadGeneration.get() || activeAccountScope != scopeNow) {
                logWatchSession("load_discarded_stale_gen", "gen=$myLoadGen currentGen=${loadGeneration.get()}")
                return@launch
            }

            result.fold(
                onSuccess = { rawFeed ->
                    val rawIsEmpty = rawFeed.sections.none { it.items.isNotEmpty() } &&
                        rawFeed.featuredBanners.isEmpty()
                    if (rawIsEmpty) {
                        pendingExplicitRefreshApply = false
                        if (existingSnapshot != null) {
                            logWatchSession(
                                "reject_empty_refresh",
                                "gen=$myLoadGen preservedSections=${existingSnapshot.populatedSectionCount()}"
                            )
                            val errMsg = "Couldn't refresh your Watch feed right now."
                            val errState = WatchFeedSessionState.ReadyWithRefreshError(existingSnapshot, errMsg)
                            _feedSessionState.value = errState
                            _homepageLayoutState.value = HomepageLayoutState.COMPLETE_LAYOUT_PINNED
                            _uiState.update { current ->
                                applyWatchSnapshotToUiState(
                                    current = current,
                                    snapshot = existingSnapshot,
                                    sessionState = errState,
                                    layoutState = HomepageLayoutState.COMPLETE_LAYOUT_PINNED,
                                    isRefreshing = false,
                                    errorMessage = null,
                                    actionErrorMessage = errMsg
                                )
                            }
                            syncSectionFlowsFromUiState()
                            return@launch
                        } else {
                            logWatchSession("initial_load_empty_failed", "gen=$myLoadGen")
                            val errMsg = "Your recommendations couldn't be loaded right now. Check your connection and try again."
                            val failedState = WatchFeedSessionState.InitialLoadFailed(
                                processSessionId = processSessionId,
                                message = errMsg,
                                isRetrying = false
                            )
                            _feedSessionState.value = failedState
                            _homepageLayoutState.value = HomepageLayoutState.NOT_LOADED
                            _uiState.update { current ->
                                current.copy(
                                    isLoading = false,
                                    isRefreshing = false,
                                    feedSessionState = failedState,
                                    homepageLayoutState = HomepageLayoutState.NOT_LOADED,
                                    isHeroCarouselLoading = false,
                                    isCatalogueRowsLoading = false,
                                    feed = null,
                                    rankedHeroBanners = emptyList(),
                                    eiHeroPicks = emptyList(),
                                    topRatedRail = emptyList(),
                                    recentlyAddedRail = emptyList(),
                                    personalizedSections = emptyList(),
                                    becauseYouWatchedGroups = emptyList(),
                                    personalizedForYouRail = emptyList(),
                                    newEpisodesRail = emptyList(),
                                    recommendedDiscoveriesRail = emptyList(),
                                    popularInInterestsRail = emptyList(),
                                    homepagePlan = null,
                                    activeV3Composition = null,
                                    surprisePick = null,
                                    errorMessage = errMsg
                                )
                            }
                            syncSectionFlowsFromUiState()
                            return@launch
                        }
                    }

                    discoveryGeneration.incrementAndGet()
                    discoveryJob?.cancel()

                    val topRated = parallelLoad.topRated
                    val newest = parallelLoad.newest
                    if (newest.isNotEmpty()) {
                        latestNewestPool = newest
                    }
                    val effectiveTopRated = topRated.ifEmpty {
                        if (existingSnapshot != null) existingSnapshot.topRatedRail else emptyList()
                    }
                    if (latestFacets.isEmpty() && parallelLoad.seededFacets.isNotEmpty()) {
                        latestFacets = parallelLoad.seededFacets
                    }
                    if (latestNonTrailerHistory.isEmpty() &&
                        (parallelLoad.seededMoviesHistory.isNotEmpty() || parallelLoad.seededEpisodesHistory.isNotEmpty())
                    ) {
                        val combinedHistory = (parallelLoad.seededMoviesHistory + parallelLoad.seededEpisodesHistory)
                            .sortedByDescending { it.lastWatchedAt }
                        if (combinedHistory.isNotEmpty()) {
                            latestNonTrailerHistory = combinedHistory
                        }
                    }
                    if (rawWatchlist.isEmpty() && parallelLoad.seededWatchlist.isNotEmpty()) {
                        rawWatchlist = parallelLoad.seededWatchlist
                    }
                    val candidateBaseState = _uiState.value.copy(
                        feed = rawFeed,
                        topRatedRail = effectiveTopRated,
                        watchlist = effectiveWatchlist()
                    )
                    val settledBundle = computeDiscoveryBundleOffMain(candidateBaseState)
                    ensureActive()
                    if (myLoadGen != loadGeneration.get() || activeAccountScope != scopeNow) {
                        logWatchSession("load_discarded_after_bundle", "gen=$myLoadGen")
                        return@launch
                    }

                    // Fresh Cloud EI overlay: never hydrate previous-session disk EI cache on a
                    // new process session. If Cloud EI fails or exceeds its bounded ceiling, we
                    // gracefully publish the complete deterministic fresh feed atomically.
                    val coordinator = hybridRecommendationCoordinator
                    val settledOverlay = if (remoteExperienceIntelligenceEnabled &&
                        candidateBaseState.cloudPersonalizationConsent &&
                        coordinator != null &&
                        settledBundle.candidatePool.isNotEmpty()
                    ) {
                        val fetchBlock: suspend () -> com.laterbox.app.intelligence.HybridHomeDiscoveryOverlay? = {
                            runCatching {
                                coordinator.fetchHybridOverlay(
                                    candidatePool = settledBundle.candidatePool,
                                    watchHistory = latestNonTrailerHistory,
                                    watchlist = effectiveWatchlist(),
                                    hiddenMediaKeys = candidateBaseState.hiddenMediaKeys,
                                    sessionExposureCounts = sessionExposureCounts.toMap(),
                                    recentSearchHints = candidateBaseState.recentSearches.take(8),
                                    forceRefresh = true
                                )
                            }.getOrNull()
                        }
                        if (boundedEiTimeoutMs != null) {
                            withContext(computeDispatcher) {
                                kotlinx.coroutines.withTimeoutOrNull(boundedEiTimeoutMs) { fetchBlock() }
                            }
                        } else {
                            fetchBlock()
                        }
                    } else {
                        null
                    }
                    ensureActive()
                    if (myLoadGen != loadGeneration.get() || activeAccountScope != scopeNow) {
                        logWatchSession("load_discarded_after_ei", "gen=$myLoadGen")
                        return@launch
                    }

                    val excludedNow = _uiState.value.hiddenMediaKeys + _uiState.value.titleReactions
                        .filterValues { it == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE }
                        .keys

                    val candidateSnapshot = buildAtomicWatchSnapshot(
                        scope = scopeNow,
                        feed = rawFeed,
                        topRatedRail = effectiveTopRated,
                        bundle = settledBundle,
                        overlay = settledOverlay,
                        excludedKeys = excludedNow
                    )

                    if (!candidateSnapshot.isValidComplete() || candidateSnapshot.processSessionId != processSessionId) {
                        pendingExplicitRefreshApply = false
                        if (existingSnapshot != null) {
                            logWatchSession(
                                "reject_incomplete_candidate",
                                "gen=$myLoadGen preservedSections=${existingSnapshot.populatedSectionCount()}"
                            )
                            val errMsg = "Couldn't refresh your Watch feed right now."
                            val errState = WatchFeedSessionState.ReadyWithRefreshError(existingSnapshot, errMsg)
                            _feedSessionState.value = errState
                            _homepageLayoutState.value = HomepageLayoutState.COMPLETE_LAYOUT_PINNED
                            _uiState.update { current ->
                                applyWatchSnapshotToUiState(
                                    current = current,
                                    snapshot = existingSnapshot,
                                    sessionState = errState,
                                    layoutState = HomepageLayoutState.COMPLETE_LAYOUT_PINNED,
                                    isRefreshing = false,
                                    errorMessage = null,
                                    actionErrorMessage = errMsg
                                )
                            }
                            syncSectionFlowsFromUiState()
                            return@launch
                        } else {
                            logWatchSession("initial_load_incomplete_failed", "gen=$myLoadGen")
                            val errMsg = "Your recommendations couldn't be loaded right now. Check your connection and try again."
                            val failedState = WatchFeedSessionState.InitialLoadFailed(
                                processSessionId = processSessionId,
                                message = errMsg,
                                isRetrying = false
                            )
                            _feedSessionState.value = failedState
                            _homepageLayoutState.value = HomepageLayoutState.NOT_LOADED
                            _uiState.update { current ->
                                current.copy(
                                    isLoading = false,
                                    isRefreshing = false,
                                    feedSessionState = failedState,
                                    homepageLayoutState = HomepageLayoutState.NOT_LOADED,
                                    isHeroCarouselLoading = false,
                                    isCatalogueRowsLoading = false,
                                    feed = null,
                                    errorMessage = errMsg
                                )
                            }
                            syncSectionFlowsFromUiState()
                            return@launch
                        }
                    }

                    // Atomic publication: single snapshot becomes authoritative for the active process session.
                    val readyState = WatchFeedSessionState.Ready(candidateSnapshot)
                    activeSessionSnapshot = candidateSnapshot
                    hasEstablishedSessionFeed = true
                    lastFeedLoadedAtMs = clockMs()
                    lastPublishedDiscoverySignature = candidateSnapshot.signature
                    pendingExplicitRefreshApply = false
                    pendingSessionSnapshot = null
                    _hasPendingSessionRefresh.value = false
                    _feedSessionState.value = readyState
                    _homepageLayoutState.value = HomepageLayoutState.COMPLETE_LAYOUT_PINNED
                    _uiState.update { current ->
                        applyWatchSnapshotToUiState(
                            current = current,
                            snapshot = candidateSnapshot,
                            sessionState = readyState,
                            layoutState = HomepageLayoutState.COMPLETE_LAYOUT_PINNED,
                            isRefreshing = false,
                            errorMessage = null,
                            actionErrorMessage = null
                        )
                    }
                    syncSectionFlowsFromUiState()
                    persistCurrentLayoutSnapshotAsync()
                    logWatchSession(
                        event = "publish_atomic_snapshot",
                        detail = "gen=$myLoadGen sections=${candidateSnapshot.populatedSectionCount()} cloudOverlay=${candidateSnapshot.hasCloudOverlay}"
                    )

                    val missingHeroMovies = rawFeed.featuredBanners.filter {
                        it.kind == MediaKind.MOVIE && (it.durationMinutes == null || it.durationMinutes <= 0)
                    }
                    if (missingHeroMovies.isNotEmpty()) {
                        launch {
                            val resolved = moviesRepository.enrichMissingMovieDurations(
                                items = missingHeroMovies,
                                maxItems = 10
                            )
                            ensureActive()
                            if (myLoadGen != loadGeneration.get() || resolved.isEmpty()) return@launch
                            val curFeed = _uiState.value.feed ?: return@launch
                            val updatedFeed = withContext(computeDispatcher) {
                                curFeed.copy(
                                    featuredBanners = curFeed.featuredBanners.map { banner ->
                                        val mins = resolved[banner.compositeId]
                                        if (mins != null && banner.kind == MediaKind.MOVIE &&
                                            (banner.durationMinutes == null || banner.durationMinutes <= 0)
                                        ) {
                                            banner.copy(durationMinutes = mins)
                                        } else {
                                            banner
                                        }
                                    },
                                    sections = curFeed.sections.map { section ->
                                        section.copy(
                                            items = section.items.map { item ->
                                                val mins = resolved[item.compositeId]
                                                if (mins != null && item.kind == MediaKind.MOVIE &&
                                                    (item.durationMinutes == null || item.durationMinutes <= 0)
                                                ) {
                                                    item.copy(durationMinutes = mins)
                                                } else {
                                                    item
                                                }
                                            }
                                        )
                                    }
                                )
                            }
                            if (myLoadGen != loadGeneration.get()) return@launch
                            _uiState.update { current ->
                                if (current.feed == null) current else current.copy(feed = updatedFeed)
                            }
                            syncActiveSnapshotFromCurrentUiState()
                            syncSectionFlowsFromUiState()
                            persistCurrentLayoutSnapshotAsync()
                        }
                    }
                },
                onFailure = { error ->
                    if (myLoadGen != loadGeneration.get() || activeAccountScope != scopeNow) return@launch
                    val msg = error.message?.takeIf { m -> m.isNotBlank() }
                        ?: "Your recommendations couldn't be loaded right now. Check your connection and try again."
                    pendingExplicitRefreshApply = false
                    if (existingSnapshot != null) {
                        logWatchSession(
                            "refresh_failed_preserved_snapshot",
                            "gen=$myLoadGen preservedSections=${existingSnapshot.populatedSectionCount()}"
                        )
                        val errState = WatchFeedSessionState.ReadyWithRefreshError(existingSnapshot, msg)
                        _feedSessionState.value = errState
                        _homepageLayoutState.value = HomepageLayoutState.COMPLETE_LAYOUT_PINNED
                        _uiState.update { current ->
                            applyWatchSnapshotToUiState(
                                current = current,
                                snapshot = existingSnapshot,
                                sessionState = errState,
                                layoutState = HomepageLayoutState.COMPLETE_LAYOUT_PINNED,
                                isRefreshing = false,
                                errorMessage = msg,
                                actionErrorMessage = msg
                            ).copy(movieBoxAvailability = moviesRepository.movieBoxAvailability.value)
                        }
                    } else {
                        logWatchSession("initial_load_failed_local_only", "gen=$myLoadGen")
                        val failedState = WatchFeedSessionState.InitialLoadFailed(
                            processSessionId = processSessionId,
                            message = msg,
                            isRetrying = false
                        )
                        _feedSessionState.value = failedState
                        _homepageLayoutState.value = HomepageLayoutState.NOT_LOADED
                        _uiState.update { current ->
                            current.copy(
                                isLoading = false,
                                isRefreshing = false,
                                feedSessionState = failedState,
                                homepageLayoutState = HomepageLayoutState.NOT_LOADED,
                                isHeroCarouselLoading = false,
                                isCatalogueRowsLoading = false,
                                feed = null,
                                rankedHeroBanners = emptyList(),
                                eiHeroPicks = emptyList(),
                                topRatedRail = emptyList(),
                                recentlyAddedRail = emptyList(),
                                personalizedSections = emptyList(),
                                becauseYouWatchedGroups = emptyList(),
                                personalizedForYouRail = emptyList(),
                                newEpisodesRail = emptyList(),
                                recommendedDiscoveriesRail = emptyList(),
                                popularInInterestsRail = emptyList(),
                                homepagePlan = null,
                                activeV3Composition = null,
                                surprisePick = null,
                                movieBoxAvailability = moviesRepository.movieBoxAvailability.value,
                                errorMessage = msg
                            )
                        }
                    }
                    syncSectionFlowsFromUiState()
                    return@launch
                }
            )
        }
    }

    private fun revalidateColdStartCompositionInBackground(scope: String) {
        if (coldStartRevalidateJob?.isActive == true) return
        val currentFeed = _uiState.value.feed ?: return
        coldStartRevalidateJob = viewModelScope.launch {
            val freshFeed = runCatching {
                moviesRepository.getHomeFeed(forceRefresh = true).getOrNull()
            }.getOrNull() ?: currentFeed

            val baseState = _uiState.value.copy(feed = freshFeed)
            val bundle = runCatching {
                computeDiscoveryBundleOffMain(baseState)
            }.getOrNull() ?: return@launch

            val coordinator = hybridRecommendationCoordinator
            val overlay = if (coordinator != null &&
                remoteExperienceIntelligenceEnabled &&
                baseState.cloudPersonalizationConsent &&
                bundle.candidatePool.isNotEmpty()
            ) {
                runCatching {
                    coordinator.fetchHybridOverlay(
                        candidatePool = bundle.candidatePool,
                        watchHistory = latestNonTrailerHistory,
                        watchlist = effectiveWatchlist(),
                        hiddenMediaKeys = baseState.hiddenMediaKeys,
                        sessionExposureCounts = sessionExposureCounts.toMap(),
                        recentSearchHints = baseState.recentSearches.take(8),
                        forceRefresh = true
                    )
                }.getOrNull()
            } else {
                null
            }

            if (overlay == null && freshFeed == currentFeed) {
                // Network/backend unavailable: preserve existing cached feed as-is.
                return@launch
            }

            val nextStaged = applyDiscoveryBundle(
                current = baseState,
                bundle = bundle,
                overlay = overlay
            )
            val excludedNow = _uiState.value.hiddenMediaKeys + _uiState.value.titleReactions
                .filterValues { it == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE }
                .keys

            _uiState.update { current ->
                val updated = current.copy(
                    isLoading = false,
                    isRefreshing = false,
                    feed = freshFeed,
                    rankedHeroBanners = nextStaged.rankedHeroBanners,
                    eiHeroPicks = nextStaged.eiHeroPicks,
                    becauseYouWatchedGroups = nextStaged.becauseYouWatchedGroups,
                    personalizedForYouRail = nextStaged.personalizedForYouRail,
                    isPersonalizationActive = nextStaged.isPersonalizationActive,
                    recentlyAddedRail = nextStaged.recentlyAddedRail,
                    recommendedDiscoveriesRail = nextStaged.recommendedDiscoveriesRail,
                    popularInInterestsRail = nextStaged.popularInInterestsRail,
                    newEpisodesRail = nextStaged.newEpisodesRail,
                    personalizedSections = nextStaged.personalizedSections,
                    availableLanguages = nextStaged.availableLanguages,
                    surprisePick = nextStaged.surprisePick,
                    homepagePlan = nextStaged.homepagePlan ?: current.homepagePlan,
                    activeV3Composition = nextStaged.activeV3Composition ?: current.activeV3Composition,
                    errorMessage = null
                )
                if (excludedNow.isEmpty()) updated else excludeKeysFromDiscoveryState(excludedNow, updated)
            }
            syncSectionFlowsFromUiState()
            activeAccountScope = scope
            persistCurrentLayoutSnapshotAsync()
        }
    }

    private fun warmNextLaunchCachesInBackground(scope: String) {
        val currentFeed = _uiState.value.feed ?: return
        warmCacheJob?.cancel()
        warmCacheJob = viewModelScope.launch {
            val freshFeed = runCatching {
                moviesRepository.getHomeFeed(forceRefresh = false).getOrNull()
            }.getOrNull() ?: currentFeed
            val currentState = _uiState.value
            val bundle = runCatching {
                computeDiscoveryBundleOffMain(currentState.copy(feed = freshFeed))
            }.getOrNull() ?: return@launch
            val coordinator = hybridRecommendationCoordinator
            val overlay = if (coordinator != null &&
                remoteExperienceIntelligenceEnabled &&
                currentState.cloudPersonalizationConsent &&
                bundle.candidatePool.isNotEmpty()
            ) {
                runCatching {
                    coordinator.fetchHybridOverlay(
                        candidatePool = bundle.candidatePool,
                        watchHistory = latestNonTrailerHistory,
                        watchlist = effectiveWatchlist(),
                        hiddenMediaKeys = currentState.hiddenMediaKeys,
                        sessionExposureCounts = sessionExposureCounts.toMap(),
                        recentSearchHints = currentState.recentSearches.take(8),
                        forceRefresh = false
                    )
                }.getOrNull()
            } else {
                null
            }
            val nextState = applyDiscoveryBundle(
                current = currentState.copy(feed = freshFeed),
                bundle = bundle,
                overlay = overlay
            )
            val store = homepageSnapshotStore
            if (store != null) {
                runCatching {
                    store.saveSnapshot(
                        com.laterbox.app.movies.data.local.PersistedHomepageCompositionSnapshot(
                            accountScope = scope,
                            sessionId = nextState.homepagePlan?.sessionId ?: "next_session",
                            personalizationEnabled = currentState.cloudPersonalizationConsent && remoteExperienceIntelligenceEnabled,
                            generatedAtMs = System.currentTimeMillis(),
                            feed = freshFeed,
                            rankedHeroBanners = nextState.rankedHeroBanners,
                            eiHeroPicks = nextState.eiHeroPicks,
                            becauseYouWatchedGroups = nextState.becauseYouWatchedGroups,
                            personalizedForYouRail = nextState.personalizedForYouRail,
                            isPersonalizationActive = nextState.isPersonalizationActive,
                            recentlyAddedRail = nextState.recentlyAddedRail,
                            recommendedDiscoveriesRail = nextState.recommendedDiscoveriesRail,
                            popularInInterestsRail = nextState.popularInInterestsRail,
                            newEpisodesRail = nextState.newEpisodesRail,
                            topRatedRail = nextState.topRatedRail,
                            personalizedSections = nextState.personalizedSections,
                            availableLanguages = nextState.availableLanguages,
                            surprisePick = nextState.surprisePick,
                            homepagePlan = nextState.homepagePlan,
                            activeV3Composition = nextState.activeV3Composition
                        )
                    )
                }
            }
            if (overlay != null &&
                _homepageLayoutState.value == HomepageLayoutState.COMPLETE_LAYOUT_PINNED &&
                _uiState.value.feed != null
            ) {
                val staged = buildStagedSnapshot(
                    bundle = bundle,
                    overlay = overlay,
                    feed = freshFeed,
                    topRatedRail = null
                )
                val excludedNow = _uiState.value.hiddenMediaKeys + _uiState.value.titleReactions
                    .filterValues { it == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE }
                    .keys
                pendingSessionSnapshot = staged
                excludeKeysFromStagedSnapshot(excludedNow)
                if (promoteWarmOverlayOnArrival && isMoviesSessionActive) {
                    promoteWarmOverlayOnArrival = false
                    promotePendingSessionSnapshot(allowDuringPinned = true)
                } else {
                    _hasPendingSessionRefresh.value = true
                }
            }
        }
    }

    private fun normalizeSearchQuery(raw: String): String =
        raw.trim().replace(HOME_MULTI_SPACE_REGEX, " ")

    fun onSearchQueryChange(newQuery: String) {
        val normalized = normalizeSearchQuery(newQuery)
        if (normalized.length < 2) {
            activeSuggestedNormalized = null
            lastSuggestedNormalized = null
            val reqSeq = ++suggestRequestSeq
            suggestJob?.cancel()
            _uiState.update {
                it.copy(
                    searchQuery = newQuery,
                    isSearchFocused = true,
                    suggestions = emptyList(),
                    isLoadingSuggestions = false,
                    suggestionsError = null
                )
            }
            if (normalized.isEmpty() && _uiState.value.activeSearchQuery.isNotEmpty()) {
                _uiState.update { it.copy(activeSearchQuery = "") }
                if (_uiState.value.isFilteredMode) {
                    loadFiltered(page = 1, append = false)
                }
            }
            return
        }

        val currentState = _uiState.value
        if (normalized == lastSuggestedNormalized && currentState.suggestionsError == null && suggestJob?.isActive != true) {
            _uiState.update {
                it.copy(
                    searchQuery = newQuery,
                    isSearchFocused = true,
                    isLoadingSuggestions = false
                )
            }
            return
        }
        if (normalized == activeSuggestedNormalized && suggestJob?.isActive == true) {
            _uiState.update {
                it.copy(
                    searchQuery = newQuery,
                    isSearchFocused = true,
                    isLoadingSuggestions = true
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                searchQuery = newQuery,
                isSearchFocused = true,
                isLoadingSuggestions = true,
                suggestionsError = null
            )
        }
        val reqSeq = ++suggestRequestSeq
        activeSuggestedNormalized = normalized
        suggestJob?.cancel()
        suggestJob = viewModelScope.launch {
            delay(260L)
            if (reqSeq != suggestRequestSeq || normalizeSearchQuery(_uiState.value.searchQuery) != normalized) {
                return@launch
            }
            moviesRepository.getSuggestions(normalized, limit = 8).fold(
                onSuccess = { list ->
                    if (reqSeq != suggestRequestSeq || normalizeSearchQuery(_uiState.value.searchQuery) != normalized) {
                        return@fold
                    }
                    activeSuggestedNormalized = null
                    lastSuggestedNormalized = normalized
                    _uiState.update {
                        it.copy(
                            suggestions = list,
                            isLoadingSuggestions = false,
                            suggestionsError = null
                        )
                    }
                },
                onFailure = { err ->
                    if (reqSeq != suggestRequestSeq || normalizeSearchQuery(_uiState.value.searchQuery) != normalized) {
                        return@fold
                    }
                    activeSuggestedNormalized = null
                    lastSuggestedNormalized = null
                    _uiState.update {
                        it.copy(
                            suggestions = emptyList(),
                            isLoadingSuggestions = false,
                            suggestionsError = err.message?.takeIf { m -> m.isNotBlank() }
                                ?: "Couldn't load suggestions"
                        )
                    }
                }
            )
        }
    }

    private var lastSearchInitiatedAtMs: Long = 0L
    private var lastSubmittedSearchQuery: String? = null

    fun setSearchFocused(focused: Boolean) {
        val currentQuery = normalizeSearchQuery(_uiState.value.searchQuery)
        if (focused) {
            val now = System.currentTimeMillis()
            if (now - lastSearchInitiatedAtMs > 10_000L) {
                lastSearchInitiatedAtMs = now
                viewModelScope.launch {
                    intelligenceSignalLogger?.logSearchInitiated(
                        surfaceScope = com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.MOVIES,
                        entryPoint = "movies_home_search"
                    )
                }
            }
        } else {
            if (currentQuery.length >= 2 && currentQuery != _uiState.value.activeSearchQuery) {
                viewModelScope.launch {
                    intelligenceSignalLogger?.logSearchAbandoned(
                        surfaceScope = com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.MOVIES,
                        query = currentQuery,
                        entryPoint = "movies_home_search"
                    )
                }
            }
            ++suggestRequestSeq
            activeSuggestedNormalized = null
            suggestJob?.cancel()
        }
        _uiState.update {
            it.copy(
                isSearchFocused = focused,
                isLoadingSuggestions = if (focused) it.isLoadingSuggestions else false
            )
        }
    }

    fun submitInlineSearch(overrideQuery: String? = null) {
        val q = normalizeSearchQuery(overrideQuery ?: _uiState.value.searchQuery)
        val prevQuery = lastSubmittedSearchQuery
        ++suggestRequestSeq
        activeSuggestedNormalized = null
        lastSuggestedNormalized = null
        suggestJob?.cancel()
        _uiState.update {
            it.copy(
                searchQuery = q,
                activeSearchQuery = q,
                isSearchFocused = false,
                isLoadingSuggestions = false,
                suggestionsError = null,
                suggestions = emptyList()
            )
        }
        if (q.isNotBlank()) {
            lastSubmittedSearchQuery = q
            sessionIntentTracker.onSearchPerformed(q)
            recommendationRanker?.invalidateCache()
            viewModelScope.launch {
                val activeFilters = buildMap<String, Any?> {
                    _uiState.value.selectedKind?.let { put("kind", it.name) }
                    _uiState.value.selectedGenre?.takeIf { it.isNotBlank() }?.let { put("genre", it) }
                    _uiState.value.selectedCountry?.takeIf { it.isNotBlank() }?.let { put("country", it) }
                }
                if (prevQuery != null && !prevQuery.equals(q, ignoreCase = true)) {
                    intelligenceSignalLogger?.logSearch(
                        surfaceScope = com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.MOVIES,
                        query = q,
                        entryPoint = "movies_home_search",
                        previousQuery = prevQuery,
                        searchFilters = activeFilters
                    )
                }
                moviesRepository.recordSearchQuery(q)
                localExperienceEvaluator?.recordMetric(
                    com.laterbox.app.intelligence.local.LocalExperienceEvaluator.MetricType.SEARCH_PERFORMED,
                    surface = "movies_home"
                )
            }
            scheduleDiscoveryRecompute(immediate = false)
        }
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        }
    }

    fun onSearchResultOpened(summary: MovieTitleSummary, positionIndex: Int) {
        val activeQuery = _uiState.value.activeSearchQuery.ifBlank { _uiState.value.searchQuery }
        viewModelScope.launch {
            intelligenceSignalLogger?.logSearchResultOpened(
                surfaceScope = com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.MOVIES,
                query = activeQuery,
                summary = summary,
                positionIndex = positionIndex,
                entryPoint = "movies_home_search"
            )
        }
    }

    fun onHeroSlideOpened(summary: MovieTitleSummary, positionIndex: Int = 0) {
        viewModelScope.launch {
            intelligenceSignalLogger?.logDiscoveryClick(
                summary = summary,
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.HERO_CLICKED,
                sourceSurface = "movies_hero",
                entryPoint = "hero_carousel",
                positionIndex = positionIndex
            )
        }
    }

    fun onSurprisePickOpened(summary: MovieTitleSummary) {
        viewModelScope.launch {
            intelligenceSignalLogger?.logDiscoveryClick(
                summary = summary,
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.SURPRISE_ME_OPENED,
                sourceSurface = "surprise_me",
                entryPoint = "surprise_me"
            )
        }
    }

    fun clearInlineSearch() {
        ++suggestRequestSeq
        activeSuggestedNormalized = null
        lastSuggestedNormalized = null
        suggestJob?.cancel()
        _uiState.update {
            it.copy(
                searchQuery = "",
                activeSearchQuery = "",
                suggestions = emptyList(),
                isLoadingSuggestions = false,
                suggestionsError = null,
                isSearchFocused = false
            )
        }
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            moviesRepository.clearSearchHistory()
        }
    }

    fun selectKind(kind: MediaKind?) {
        if (_uiState.value.selectedKind == kind) return
        suggestJob?.cancel()
        sessionIntentTracker.onFilterChanged(genre = _uiState.value.selectedGenre, kind = kind)
        recommendationRanker?.invalidateCache()
        _uiState.update { current ->
            val matchedShortcut = matchingShortcut(kind, current.selectedGenre, current.selectedCountry, current.selectedSort)
            current.copy(
                selectedKind = kind,
                activeShortcut = matchedShortcut,
                isSearchFocused = false,
                isLoadingSuggestions = false
            )
        }
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun selectGenre(genre: String) {
        if (_uiState.value.selectedGenre == genre) return
        suggestJob?.cancel()
        sessionIntentTracker.onFilterChanged(genre = genre, kind = _uiState.value.selectedKind)
        recommendationRanker?.invalidateCache()
        _uiState.update { current ->
            val matchedShortcut = matchingShortcut(current.selectedKind, genre, current.selectedCountry, current.selectedSort)
            current.copy(
                selectedGenre = genre,
                activeShortcut = matchedShortcut,
                isSearchFocused = false,
                isLoadingSuggestions = false
            )
        }
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun selectCountry(country: String) {
        if (_uiState.value.selectedCountry == country) return
        suggestJob?.cancel()
        _uiState.update { current ->
            val matchedShortcut = matchingShortcut(current.selectedKind, current.selectedGenre, country, current.selectedSort)
            current.copy(
                selectedCountry = country,
                activeShortcut = matchedShortcut,
                isSearchFocused = false,
                isLoadingSuggestions = false
            )
        }
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun selectLanguage(language: String) {
        if (_uiState.value.selectedLanguage == language) return
        suggestJob?.cancel()
        _uiState.update { it.copy(selectedLanguage = language, isSearchFocused = false, isLoadingSuggestions = false) }
        if (_uiState.value.isFilteredMode) {
            if (rawFilteredItems.isEmpty()) {
                loadFiltered(page = 1, append = false)
            } else {
                applyClientFiltersToFilteredItems()
            }
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun selectYear(year: String) {
        if (_uiState.value.selectedYear == year) return
        suggestJob?.cancel()
        _uiState.update { it.copy(selectedYear = year, isSearchFocused = false, isLoadingSuggestions = false) }
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun selectRuntimeBucket(bucket: RuntimeBucket) {
        if (_uiState.value.selectedRuntimeBucket == bucket) return
        suggestJob?.cancel()
        _uiState.update {
            it.copy(
                selectedRuntimeBucket = bucket,
                isSearchFocused = false,
                isLoadingSuggestions = false
            )
        }
        if (_uiState.value.isFilteredMode) {
            if (rawFilteredItems.isEmpty()) {
                loadFiltered(page = 1, append = false)
            } else {
                applyClientFiltersToFilteredItems()
            }
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun selectShortcut(shortcut: MoviesDiscoveryShortcut) {
        suggestJob?.cancel()
        val isTogglingOff = _uiState.value.activeShortcut == shortcut
        _uiState.update {
            if (isTogglingOff) {
                it.copy(
                    activeShortcut = null,
                    selectedKind = null,
                    selectedGenre = "All",
                    selectedCountry = "All",
                    selectedSort = CatalogueSort.POPULAR,
                    isSearchFocused = false,
                    isLoadingSuggestions = false
                )
            } else {
                it.copy(
                    activeShortcut = shortcut,
                    selectedKind = shortcut.kind,
                    selectedGenre = shortcut.genre ?: "All",
                    selectedCountry = shortcut.country ?: "All",
                    selectedSort = shortcut.sort,
                    isSearchFocused = false,
                    isLoadingSuggestions = false
                )
            }
        }
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun selectSort(sort: CatalogueSort) {
        if (_uiState.value.selectedSort == sort) return
        suggestJob?.cancel()
        _uiState.update { it.copy(selectedSort = sort, isSearchFocused = false, isLoadingSuggestions = false) }
        if (_uiState.value.isFilteredMode) {
            loadFiltered(page = 1, append = false)
        } else {
            rawFilteredItems = emptyList()
            _uiState.update { it.copy(filteredItems = emptyList(), filteredError = null) }
        }
    }

    fun resetFilters() {
        suggestJob?.cancel()
        filterJob?.cancel()
        rawFilteredItems = emptyList()
        _uiState.update {
            it.copy(
                searchQuery = "",
                activeSearchQuery = "",
                isSearchFocused = false,
                suggestions = emptyList(),
                isLoadingSuggestions = false,
                suggestionsError = null,
                selectedKind = null,
                selectedGenre = "All",
                selectedCountry = "All",
                selectedLanguage = "All",
                selectedYear = "All",
                selectedRuntimeBucket = RuntimeBucket.ALL,
                activeShortcut = null,
                selectedSort = CatalogueSort.POPULAR,
                filteredItems = emptyList(),
                filteredPage = 1,
                filteredHasMore = false,
                isLoadingFiltered = false,
                isLoadingMoreFiltered = false,
                filteredError = null
            )
        }
    }

    fun rerollSurpriseMe(preferredKind: MediaKind? = surprisePreferredKind) {
        _uiState.value.surprisePick?.pick?.stableMediaKey?.let { shownKey ->
            sessionExposureCounts[shownKey] = (sessionExposureCounts[shownKey] ?: 0) + 1
        }
        surprisePreferredKind = preferredKind
        surpriseSeed = surpriseSeed * 6364136223846793005L + 1442695040888963407L + System.nanoTime()
        recomputeSurpriseOnly()
    }

    private fun recomputeSurpriseOnly() {
        val snapshot = _uiState.value
        val watchlistSnapshot = effectiveWatchlist()
        val recentlyViewedSnapshot = effectiveRecentlyViewed()
        val personalizationActive = remoteExperienceIntelligenceEnabled
        val facetsSnapshot = latestFacets
        val mediaCuesSnapshot = latestMediaCues
        val feedbackSnapshot = latestTitleFeedback
        val behavioralSnapshot = latestBehavioralSignals
        val historySnapshot = latestNonTrailerHistory
        val newestSnapshot = latestNewestPool
        val exposureSnapshot = sessionExposureCounts.toMap()
        val seed = surpriseSeed
        val prefKind = surprisePreferredKind

        surpriseJob?.cancel()
        surpriseJob = viewModelScope.launch {
            val surprise = withContext(computeDispatcher) {
                val candidatePool = lastComputedBundle?.candidatePool
                    ?: com.laterbox.app.movies.domain.engine.MovieBoxPriorityDeduplicator
                        .deduplicateSummariesPreferringMovieBox(
                            snapshot.feed?.featuredBanners.orEmpty() +
                                snapshot.feed?.sections.orEmpty().flatMap { it.items } +
                                snapshot.topRatedRail +
                                newestSnapshot
                        )
                val profile = IntelligenceDiscoveryProfile(
                    enabled = personalizationActive,
                    facets = facetsSnapshot,
                    recentMediaCues = mediaCuesSnapshot,
                    titleFeedback = feedbackSnapshot,
                    behavioralSignals = behavioralSnapshot,
                    sessionExposureCounts = exposureSnapshot
                )
                MoviesDiscoveryEngine.pickSurpriseMe(
                    watchHistory = historySnapshot,
                    recentlyViewed = recentlyViewedSnapshot,
                    hiddenMediaKeys = snapshot.hiddenMediaKeys,
                    watchlist = watchlistSnapshot,
                    candidatePool = candidatePool,
                    seed = seed,
                    preferredKind = prefKind,
                    profile = profile
                )
            }
            ensureActive()
            _uiState.update { it.copy(surprisePick = surprise) }
            pendingSessionSnapshot = pendingSessionSnapshot?.copy(surprisePick = surprise)
            syncActiveSnapshotFromCurrentUiState()
            syncSectionFlowsFromUiState()
        }
    }

    private val pendingFeedbackV3Queue = mutableListOf<com.laterbox.app.intelligence.FeedbackEventV3Dto>()
    private var feedbackFlushJob: kotlinx.coroutines.Job? = null
    private val reportedImpressionKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun recordCardExposure(mediaKey: String) {
        if (mediaKey.isBlank()) return
        sessionExposureCounts[mediaKey] = (sessionExposureCounts[mediaKey] ?: 0) + 1
        val comp = _uiState.value.activeV3Composition ?: return
        if (!_uiState.value.cloudPersonalizationConsent) return
        val matchedRail = comp.rails.firstOrNull { rail ->
            rail.items.any { it.mediaKey == mediaKey || it.canonicalId == mediaKey || it.titleId == mediaKey }
        } ?: return
        val idx = matchedRail.items.indexOfFirst {
            it.mediaKey == mediaKey || it.canonicalId == mediaKey || it.titleId == mediaKey
        }
        val matchedItem = matchedRail.items.getOrNull(idx) ?: return
        if (!reportedImpressionKeys.add("${comp.snapshotId}:${matchedRail.id}:$mediaKey")) return
        enqueueV3FeedbackEvent(
            com.laterbox.app.intelligence.FeedbackEventV3Dto(
                recommendationId = matchedItem.recommendationId.ifBlank { matchedRail.recommendationId.ifBlank { comp.snapshotId } },
                snapshotId = comp.snapshotId,
                railId = matchedRail.id,
                strategy = matchedRail.strategy,
                mediaKey = matchedItem.mediaKey,
                action = "impression",
                positionIndex = idx.takeIf { it >= 0 },
                genres = matchedItem.genres
            )
        )
    }

    fun recordRecommendationClickFeedback(summary: MovieTitleSummary, railId: String = "", action: String = "open") {
        val comp = _uiState.value.activeV3Composition ?: return
        if (!_uiState.value.cloudPersonalizationConsent) return
        val matchedRail = comp.rails.firstOrNull { rail ->
            (railId.isBlank() || rail.id == railId) &&
                rail.items.any { it.mediaKey == summary.stableMediaKey || it.titleId == summary.id }
        }
        val idx = matchedRail?.items?.indexOfFirst {
            it.mediaKey == summary.stableMediaKey || it.titleId == summary.id
        } ?: -1
        val matchedItem = matchedRail?.items?.getOrNull(idx)
        enqueueV3FeedbackEvent(
            com.laterbox.app.intelligence.FeedbackEventV3Dto(
                recommendationId = matchedItem?.recommendationId?.ifBlank { matchedRail?.recommendationId.orEmpty() }
                    ?.ifBlank { comp.snapshotId } ?: comp.snapshotId,
                snapshotId = comp.snapshotId,
                railId = matchedRail?.id ?: railId,
                strategy = matchedRail?.strategy ?: "",
                mediaKey = matchedItem?.mediaKey ?: summary.stableMediaKey,
                action = action,
                positionIndex = idx.takeIf { it >= 0 },
                genres = summary.genres
            )
        )
    }

    private fun enqueueV3FeedbackEvent(event: com.laterbox.app.intelligence.FeedbackEventV3Dto) {
        val coord = hybridRecommendationCoordinator ?: return
        synchronized(pendingFeedbackV3Queue) {
            pendingFeedbackV3Queue.add(event)
            if (pendingFeedbackV3Queue.size > 100) {
                pendingFeedbackV3Queue.removeAt(0)
            }
        }
        feedbackFlushJob?.cancel()
        feedbackFlushJob = viewModelScope.launch {
            delay(800L)
            val batch = synchronized(pendingFeedbackV3Queue) {
                val copy = pendingFeedbackV3Queue.toList()
                pendingFeedbackV3Queue.clear()
                copy
            }
            if (batch.isNotEmpty()) {
                runCatching { coord.pushFeedbackV3(batch) }
            }
        }
    }

    /** Dismisses only the disclosure banner; never withdraws or grants personalization consent. */
    fun dismissCloudPersonalizationBanner() {
        _uiState.update { it.copy(cloudPersonalizationBannerDismissed = true) }
        viewModelScope.launch {
            userPreferencesRepository.setCloudPersonalizationBannerDismissed(true)
        }
    }

    fun optOutCloudPersonalization() {
        viewModelScope.launch {
            val coordinator = eiSyncCoordinator
            if (coordinator != null) {
                coordinator.setCloudPersonalizationConsent(enabled = false, source = "movies_home_banner")
            } else {
                userPreferencesRepository.setCloudPersonalizationConsent(enabled = false, explicitlySet = true)
            }
            userPreferencesRepository.setCloudPersonalizationBannerDismissed(true)
            cloudDiscoveryJob?.cancel()
            pendingSessionSnapshot = null
            _hasPendingSessionRefresh.value = false
            val curScope = activeAccountScope
            if (curScope.isNotBlank()) {
                runCatching { homepageSnapshotStore?.clearScopeSnapshot(curScope) }
            }
            pendingExplicitRefreshApply = true
            updateHomepageLayoutState(HomepageLayoutState.COMPOSITION_RESOLVING)
            _uiState.update {
                it.copy(
                    cloudPersonalizationConsent = false,
                    cloudPersonalizationBannerDismissed = true,
                    activeV3Composition = null,
                    eiHeroPicks = emptyList()
                )
            }
            scheduleDiscoveryRecompute(immediate = true)
        }
    }

    fun clearMarkingWatchedState() {
        _markingWatchedState.value = MarkingWatchedToastState.Idle
    }

    fun markWatched(item: MovieTitleSummary) {
        val reqId = markWatchedSeq.incrementAndGet()
        if (item.kind.isEpisodic) {
            _markingWatchedState.value = MarkingWatchedToastState.InProgress(
                requestId = reqId,
                message = "Marking episodes as watched..."
            )
        }
        viewModelScope.launch {
            runCatching {
                if (item.kind.isEpisodic) {
                    val details = moviesRepository.getDetails(item.providerId, item.id, forceRefresh = false).getOrNull()
                    val seasons = details?.seasons.orEmpty()
                    val markedCount = if (seasons.isNotEmpty()) {
                        moviesRepository.markSeriesWatched(item = item, seasons = seasons)
                    } else {
                        val season1Eps = moviesRepository.getEpisodes(item.providerId, item.id, 1).getOrNull().orEmpty()
                        if (season1Eps.isNotEmpty()) {
                            moviesRepository.markSeriesWatched(
                                item = item,
                                seasons = listOf(
                                    com.laterbox.app.movies.domain.model.SeasonSummary(
                                        seasonNumber = 1,
                                        episodeCount = season1Eps.size,
                                        availableEpisodes = season1Eps.map { it.episodeNumber }
                                    )
                                ),
                                episodesBySeason = mapOf(1 to season1Eps)
                            )
                        } else {
                            0
                        }
                    }
                    if (markedCount <= 0) {
                        _markingWatchedState.value = MarkingWatchedToastState.Failed(
                            requestId = reqId,
                            message = "No episode list available to mark watched."
                        )
                    } else {
                        _markingWatchedState.value = MarkingWatchedToastState.Completed(
                            requestId = reqId,
                            message = "Series marked as watched."
                        )
                    }
                } else {
                    moviesRepository.markWatched(
                        item = item,
                        durationMs = (item.durationMinutes ?: 90) * 60_000L
                    )
                    _markingWatchedState.value = MarkingWatchedToastState.Completed(
                        requestId = reqId,
                        message = "Marked ${item.title} as watched"
                    )
                }
            }.onFailure {
                _markingWatchedState.value = MarkingWatchedToastState.Failed(
                    requestId = reqId,
                    message = "Couldn't mark ${item.title} as watched."
                )
            }
        }
    }

    fun markUnwatched(item: MovieTitleSummary) {
        viewModelScope.launch {
            moviesRepository.markUnwatched(item.providerId, item.id)
            _uiState.update { it.copy(actionFeedbackMessage = "Marked ${item.title} as unwatched") }
        }
    }

    fun hideTitle(item: MovieTitleSummary) {
        val opKey = "hide:${item.compositeId}"
        if (!inFlightMutationKeys.add(opKey)) return
        val keys = listOfNotNull(
            item.stableMediaKey,
            item.compositeId,
            item.canonicalId?.takeIf { it.isNotBlank() }
        )
        val keySet = keys.toSet()
        pendingHiddenMediaKeys.addAll(keys)
        val hiddenNow = effectiveHiddenKeys()
        var clearedSurprise = false
        _uiState.update { current ->
            val filtered = if (current.filteredItems.isEmpty()) emptyList() else current.filteredItems.filterNot {
                it.stableMediaKey in hiddenNow || it.compositeId in hiddenNow
            }
            val updated = excludeKeysFromDiscoveryState(keySet, current)
            clearedSurprise = current.surprisePick != null && updated.surprisePick == null
            updated.copy(
                hiddenMediaKeys = hiddenNow,
                watchlist = effectiveWatchlist(),
                recentlyViewed = effectiveRecentlyViewed(),
                continueWatching = effectiveContinueWatching(),
                filteredItems = filtered,
                actionFeedbackMessage = "Hidden ${item.title}",
                actionErrorMessage = null
            )
        }
        excludeKeysFromStagedSnapshot(keySet)
        if (clearedSurprise) {
            recomputeSurpriseOnly()
        }
        recordRecommendationClickFeedback(item, action = "hide")
        syncActiveSnapshotFromCurrentUiState()
        syncSectionFlowsFromUiState()
        if (isLayoutPinnedForSession()) {
            persistCurrentLayoutSnapshotAsync()
        }
        scheduleDiscoveryRecompute(immediate = false)

        viewModelScope.launch {
            try {
                val res = runCatching { moviesRepository.setTitleHidden(item, true) }
                if (res.isFailure) {
                    pendingHiddenMediaKeys.removeAll(keySet)
                    val restoredHidden = effectiveHiddenKeys()
                    _uiState.update { current ->
                        current.copy(
                            hiddenMediaKeys = restoredHidden,
                            watchlist = effectiveWatchlist(),
                            recentlyViewed = effectiveRecentlyViewed(),
                            continueWatching = effectiveContinueWatching(),
                            actionFeedbackMessage = null,
                            actionErrorMessage = "Couldn't hide ${item.title}. Please try again."
                        )
                    }
                    if (rawFilteredItems.isNotEmpty()) {
                        applyClientFiltersToFilteredItems()
                    }
                    syncSectionFlowsFromUiState()
                    scheduleDiscoveryRecompute(immediate = true)
                } else {
                    if (keys.any { it in rawHiddenKeys }) {
                        pendingHiddenMediaKeys.removeAll(keySet)
                    }
                }
            } finally {
                inFlightMutationKeys.remove(opKey)
            }
        }
    }

    fun restartFromBeginning(entry: WatchHistoryItem) {
        viewModelScope.launch {
            runCatching {
                moviesRepository.restartFromBeginning(
                    providerId = entry.providerId,
                    titleId = entry.titleId,
                    seasonNumber = entry.seasonNumber,
                    episodeNumber = entry.episodeNumber
                )
            }.onSuccess {
                _uiState.update { it.copy(actionFeedbackMessage = "Reset progress for ${entry.title}") }
            }.onFailure {
                _uiState.update { it.copy(actionErrorMessage = "Couldn't reset progress for ${entry.title}.") }
            }
        }
    }

    fun removeFromContinueWatching(entry: WatchHistoryItem) {
        val opKey = "cw:${entry.compositeId}"
        if (!inFlightMutationKeys.add(opKey)) return
        val keys = listOf(entry.stableMediaKey, entry.compositeId)
        val removedAt = entry.lastWatchedAt
        keys.forEach { pendingRemovedContinueWatchingKeys[it] = removedAt }
        _uiState.update {
            it.copy(
                continueWatching = effectiveContinueWatching(),
                actionFeedbackMessage = "Removed ${entry.title} from Continue Watching",
                actionErrorMessage = null
            )
        }
        syncSectionFlowsFromUiState()
        viewModelScope.launch {
            try {
                val res = runCatching { moviesRepository.removeFromContinueWatching(entry.providerId, entry.titleId) }
                if (res.isFailure) {
                    keys.forEach { pendingRemovedContinueWatchingKeys.remove(it) }
                    _uiState.update {
                        it.copy(
                            continueWatching = effectiveContinueWatching(),
                            actionFeedbackMessage = null,
                            actionErrorMessage = "Couldn't remove ${entry.title} from Continue Watching."
                        )
                    }
                    syncSectionFlowsFromUiState()
                } else {
                    val stillInRaw = rawContinueWatching.any {
                        (it.stableMediaKey in keys || it.compositeId in keys) && it.lastWatchedAt <= removedAt
                    }
                    if (!stillInRaw) {
                        keys.forEach { pendingRemovedContinueWatchingKeys.remove(it) }
                    }
                }
            } finally {
                inFlightMutationKeys.remove(opKey)
            }
        }
    }

    fun removeRecentlyViewed(item: MovieTitleSummary) {
        val opKey = "rv:${item.compositeId}"
        if (!inFlightMutationKeys.add(opKey)) return
        val keys = listOf(item.stableMediaKey, item.compositeId)
        val removedAt = System.currentTimeMillis()
        keys.forEach { pendingRemovedRecentlyViewedKeys[it] = removedAt }
        _uiState.update {
            it.copy(
                recentlyViewed = effectiveRecentlyViewed(),
                actionFeedbackMessage = "Removed ${item.title} from Viewed",
                actionErrorMessage = null
            )
        }
        scheduleDiscoveryRecompute(immediate = false)
        viewModelScope.launch {
            try {
                val res = runCatching { moviesRepository.removeRecentlyViewed(item.providerId, item.id) }
                if (res.isFailure) {
                    keys.forEach { pendingRemovedRecentlyViewedKeys.remove(it) }
                    _uiState.update {
                        it.copy(
                            recentlyViewed = effectiveRecentlyViewed(),
                            actionFeedbackMessage = null,
                            actionErrorMessage = "Couldn't remove ${item.title} from Viewed."
                        )
                    }
                    scheduleDiscoveryRecompute(immediate = false)
                } else {
                    val stillInRaw = rawRecentlyViewed.any {
                        it.stableMediaKey in keys || it.compositeId in keys
                    }
                    if (!stillInRaw) {
                        keys.forEach { pendingRemovedRecentlyViewedKeys.remove(it) }
                    }
                }
            } finally {
                inFlightMutationKeys.remove(opKey)
            }
        }
    }

    fun markHistoryEntryWatched(entry: WatchHistoryItem) {
        viewModelScope.launch {
            val summary = MovieTitleSummary(
                id = entry.titleId,
                providerId = entry.providerId,
                kind = entry.kind,
                title = entry.title,
                posterUrl = entry.posterUrl,
                backdropUrl = entry.backdropUrl,
                canonicalId = entry.canonicalId
            )
            moviesRepository.markWatched(
                item = summary,
                durationMs = entry.durationMs.coerceAtLeast(1_000L),
                seasonNumber = entry.seasonNumber,
                episodeNumber = entry.episodeNumber,
                episodeLabel = entry.episodeLabel
            )
            _uiState.update { it.copy(actionFeedbackMessage = "Marked ${entry.title} as watched") }
        }
    }

    fun observeCollectionIdsForTitle(item: MovieTitleSummary): kotlinx.coroutines.flow.Flow<Set<Long>> =
        moviesRepository.observeCollectionIdsForMedia(item.providerId, item.id)
            .map { it.toSet() }

    fun toggleCollectionMembership(
        item: MovieTitleSummary,
        collectionId: Long,
        currentlyMember: Boolean
    ) {
        viewModelScope.launch {
            if (currentlyMember) {
                moviesRepository.removeMediaFromCollection(item, collectionId)
                _uiState.update { it.copy(actionFeedbackMessage = "Removed ${item.title} from collection") }
            } else {
                moviesRepository.addMediaToCollection(item, collectionId)
                collectionRepository?.recordCollectionSelection(collectionId)
                val colName = _uiState.value.collections.firstOrNull { it.id == collectionId }?.name ?: "collection"
                _uiState.update { it.copy(actionFeedbackMessage = "Added ${item.title} to $colName") }
            }
        }
    }

    fun addToCollection(item: MovieTitleSummary, collectionId: Long) {
        viewModelScope.launch {
            moviesRepository.addMediaToCollection(item, collectionId)
            collectionRepository?.recordCollectionSelection(collectionId)
            val colName = _uiState.value.collections.firstOrNull { it.id == collectionId }?.name ?: "collection"
            _uiState.update { it.copy(actionFeedbackMessage = "Added ${item.title} to $colName") }
        }
    }

    fun createAndAddToCollection(item: MovieTitleSummary, name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || collectionRepository == null) return
        viewModelScope.launch {
            val id = collectionRepository.createCollection(clean)
            moviesRepository.addMediaToCollection(item, id)
            intelligenceSignalLogger?.logCollectionCreated(id)
            _uiState.update { it.copy(actionFeedbackMessage = "Added ${item.title} to $clean") }
        }
    }

    fun clearActionFeedback() {
        _uiState.update { it.copy(actionFeedbackMessage = null) }
    }

    fun clearActionError() {
        _uiState.update { it.copy(actionErrorMessage = null) }
    }

    fun setTitleReaction(
        item: MovieTitleSummary,
        reaction: com.laterbox.app.data.local.entity.TitleReaction?
    ) {
        val keys = listOfNotNull(
            item.stableMediaKey,
            item.compositeId,
            item.canonicalId?.takeIf { it.isNotBlank() }
        )
        val keySet = keys.toSet()
        var clearedSurprise = false
        _uiState.update { current ->
            val updatedReactions = LinkedHashMap(current.titleReactions).apply {
                if (reaction == null) {
                    keys.forEach { remove(it) }
                } else {
                    keys.forEach { put(it, reaction) }
                }
            }
            val updated = if (reaction == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE) {
                excludeKeysFromDiscoveryState(keySet, current).also { after ->
                    clearedSurprise = current.surprisePick != null && after.surprisePick == null
                }
            } else {
                current
            }
            updated.copy(titleReactions = updatedReactions)
        }
        if (reaction == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE) {
            recordRecommendationClickFeedback(item, action = "dislike")
            excludeKeysFromStagedSnapshot(keySet)
            if (clearedSurprise) {
                recomputeSurpriseOnly()
            }
            syncActiveSnapshotFromCurrentUiState()
            syncSectionFlowsFromUiState()
            if (isLayoutPinnedForSession()) {
                persistCurrentLayoutSnapshotAsync()
            }
        } else if (reaction == com.laterbox.app.data.local.entity.TitleReaction.LIKE) {
            recordRecommendationClickFeedback(item, action = "like")
        }
        viewModelScope.launch {
            runCatching { moviesRepository.setTitleReaction(item, reaction) }
        }
    }

    fun setHistoryTitleReaction(
        entry: WatchHistoryItem,
        reaction: com.laterbox.app.data.local.entity.TitleReaction?
    ) {
        val summary = MovieTitleSummary(
            id = entry.titleId,
            providerId = entry.providerId,
            kind = entry.kind,
            title = entry.title,
            posterUrl = entry.posterUrl,
            backdropUrl = entry.backdropUrl,
            canonicalId = entry.canonicalId
        )
        setTitleReaction(summary, reaction)
    }

    private suspend fun computeDiscoveryBundleOffMain(state: MoviesHomeUiState): ComputedDiscoveryBundle {
        val hidden = state.hiddenMediaKeys
        val watchlistSnapshot = effectiveWatchlist()
        val recentlyViewedSnapshot = effectiveRecentlyViewed()
        val personalizationActive = remoteExperienceIntelligenceEnabled
        val facetsSnapshot = latestFacets
        val mediaCuesSnapshot = latestMediaCues
        val feedbackSnapshot = latestTitleFeedback
        val behavioralSnapshot = latestBehavioralSignals
        val historySnapshot = latestNonTrailerHistory
        val newestSnapshot = latestNewestPool
        val exposureSnapshot = sessionExposureCounts.toMap()
        val seed = surpriseSeed
        val prefKind = surprisePreferredKind

        return withContext(computeDispatcher) {
            runCatching { Trace.beginSection("MoviesDiscovery.computeBundle") }
            try {
                val signature = computeDiscoverySignature(
                    feed = state.feed,
                    topRatedRail = state.topRatedRail,
                    newestPool = newestSnapshot,
                    watchlist = watchlistSnapshot,
                    history = historySnapshot,
                    recentlyViewed = recentlyViewedSnapshot,
                    hiddenKeys = hidden,
                    personalizationActive = personalizationActive,
                    facets = facetsSnapshot,
                    mediaCues = mediaCuesSnapshot,
                    titleFeedback = feedbackSnapshot,
                    behavioralSignals = behavioralSnapshot,
                    seed = seed,
                    preferredKind = prefKind
                )
                val cached = lastComputedBundle
                if (cached != null && lastComputedSignature == signature) {
                    return@withContext cached
                }

                val candidatePool = com.laterbox.app.movies.domain.engine.MovieBoxPriorityDeduplicator
                    .deduplicateSummariesPreferringMovieBox(
                        state.feed?.featuredBanners.orEmpty() +
                            state.feed?.sections.orEmpty().flatMap { it.items } +
                            state.topRatedRail +
                            newestSnapshot
                    )

                val profile = IntelligenceDiscoveryProfile(
                    enabled = personalizationActive,
                    facets = facetsSnapshot,
                    recentMediaCues = mediaCuesSnapshot,
                    titleFeedback = feedbackSnapshot,
                    behavioralSignals = behavioralSnapshot,
                    sessionExposureCounts = exposureSnapshot
                )

                val completedLookupResult = runCatching {
                    moviesRepository.getEligibleCompletedTitleKeys()
                }
                val eligibleCompletedKeys: Set<String>? = if (completedLookupResult.isSuccess) {
                    completedLookupResult.getOrNull()
                } else {
                    _uiState.value.completedTitleIds.takeIf { it.isNotEmpty() }
                }

                val bywResult = MoviesDiscoveryEngine.buildBecauseYouWatchedGroupsWithDiagnostics(
                    watchHistory = historySnapshot,
                    watchlist = watchlistSnapshot,
                    candidatePool = candidatePool,
                    hiddenMediaKeys = hidden,
                    profile = profile,
                    completedKeysOverride = eligibleCompletedKeys,
                    eligibilityLookupFailed = completedLookupResult.isFailure
                )
                val byw = bywResult.groups
                val resolvedCompletedKeysForExclusion = eligibleCompletedKeys ?: _uiState.value.completedTitleIds
                val forYou = MoviesDiscoveryEngine.buildPersonalizedForYouRail(
                    watchHistory = historySnapshot,
                    watchlist = watchlistSnapshot,
                    candidatePool = candidatePool,
                    hiddenMediaKeys = hidden,
                    profile = profile
                )
                val recentAdded = MoviesDiscoveryEngine.selectRecentlyAdded(
                    items = candidatePool,
                    hiddenMediaKeys = hidden,
                    profile = profile
                )
                val personalizedSections = MoviesDiscoveryEngine.personalizeBrowseSections(
                    sections = state.feed?.sections.orEmpty(),
                    hiddenMediaKeys = hidden,
                    profile = profile,
                    seasonalRules = remoteConfigManager?.currentConfig?.seasonalCategoryRules.orEmpty()
                )
                val languages = MoviesDiscoveryEngine.extractAvailableLanguages(candidatePool)
                val surpriseFallback = MoviesDiscoveryEngine.pickSurpriseMe(
                    watchHistory = historySnapshot,
                    recentlyViewed = recentlyViewedSnapshot,
                    hiddenMediaKeys = hidden,
                    watchlist = watchlistSnapshot,
                    candidatePool = candidatePool,
                    seed = seed,
                    preferredKind = prefKind,
                    profile = profile
                )

                val prefLayer = buildPreferenceLayerForBundle(
                    facets = facetsSnapshot,
                    feedback = feedbackSnapshot,
                    hiddenKeys = hidden,
                    watchlist = watchlistSnapshot
                )
                val completedKeys = resolvedCompletedKeysForExclusion

                val currentYear = java.time.LocalDate.now().year
                val watchedEpisodicHistory = historySnapshot.filter {
                    !it.isTrailer && (it.kind == MediaKind.TV_SERIES || it.kind == MediaKind.SHORT_DRAMA)
                }
                val followedSeriesKeys = watchedEpisodicHistory
                    .flatMap { listOfNotNull(it.canonicalId, it.compositeId) }
                    .toSet()

                val newEpisodesRail = candidatePool
                    .asSequence()
                    .filter { item ->
                        val isEpisodic = item.kind == MediaKind.TV_SERIES || item.kind == MediaKind.SHORT_DRAMA
                        val isFollowed = item.stableMediaKey in followedSeriesKeys ||
                            item.compositeId in followedSeriesKeys ||
                            item.canonicalId in followedSeriesKeys
                        val isNotHidden = item.stableMediaKey !in hidden && item.compositeId !in hidden
                        val isNotCompleted = item.stableMediaKey !in completedKeys &&
                            item.compositeId !in completedKeys &&
                            (item.canonicalId.isNullOrBlank() || item.canonicalId !in completedKeys)
                        val isRecentRelease = (item.releaseYear ?: 0) >= currentYear - 1
                        isEpisodic && isFollowed && isNotHidden && isNotCompleted && isRecentRelease
                    }
                    .distinctBy { it.stableMediaKey }
                    .take(12)
                    .toList()

                val candGen = recommendationCandidateGenerator
                val recRanker = recommendationRanker
                val rankedCandidates = if (candGen != null && recRanker != null && personalizationActive) {
                    val anchorTitles = candidatePool.filter { item ->
                        item.stableMediaKey in resolvedCompletedKeysForExclusion ||
                            item.compositeId in resolvedCompletedKeysForExclusion ||
                            (!item.canonicalId.isNullOrBlank() && item.canonicalId in resolvedCompletedKeysForExclusion)
                    }.take(4)
                    val cands = candGen.generate(
                        com.laterbox.app.movies.domain.engine.CandidateGenerationInput(
                            catalogTitles = candidatePool,
                            preferenceLayer = prefLayer,
                            watchHistory = historySnapshot,
                            watchlistTitles = watchlistSnapshot,
                            seedAnchorTitles = anchorTitles,
                            followedSeriesWithNewEpisodes = newEpisodesRail,
                            excludedMediaKeys = hidden,
                            recentlyCompletedKeys = completedKeys
                        )
                    )
                    recRanker.rank(
                        candidates = cands,
                        preferenceLayer = prefLayer,
                        recentExposureKeys = exposureSnapshot.filterValues { it >= 3 }.keys,
                        recentCompletedKeys = completedKeys,
                        cacheKey = "home:$signature"
                    )
                } else {
                    emptyList()
                }

                val recommendedDiscoveriesRail = rankedCandidates
                    .asSequence()
                    .filter {
                        com.laterbox.app.intelligence.model.CandidateSource.DISCOVERY_EXPLORATION in it.candidate.sources ||
                            com.laterbox.app.intelligence.model.CandidateSource.RELATED_THEMES_STORYLINES in it.candidate.sources
                    }
                    .map { it.candidate.item }
                    .distinctBy { it.stableMediaKey }
                    .take(10)
                    .toList()
                    .ifEmpty {
                        personalizedSections.firstOrNull()?.items
                            ?.filterNot { matchesExcludedKeys(it, hidden) }
                            ?.take(10)
                            .orEmpty()
                    }

                val popularInInterestsRail = rankedCandidates
                    .asSequence()
                    .filter {
                        com.laterbox.app.intelligence.model.CandidateSource.POPULAR_IN_INTERESTS in it.candidate.sources ||
                            com.laterbox.app.intelligence.model.CandidateSource.LONG_TERM_INTERESTS in it.candidate.sources
                    }
                    .map { it.candidate.item }
                    .distinctBy { it.stableMediaKey }
                    .take(10)
                    .toList()
                    .ifEmpty {
                        state.topRatedRail.filterNot { matchesExcludedKeys(it, hidden) }.take(10)
                    }

                val remoteSnapshot = remoteConfigManager?.currentConfig
                val promotedKeys = com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper
                    .extractPromotedMediaKeys(remoteSnapshot)
                val heroConfig = remoteSnapshot
                    ?.componentsForSurface(com.laterbox.app.remoteconfig.RemoteUiSurface.MOVIES)
                    ?.firstOrNull { it.type == com.laterbox.app.ai.RemoteCapabilities.TYPE_HERO_CAROUSEL }
                val heroVisible = heroConfig?.visible ?: true
                val configuredHeroMax = (heroConfig?.maxItems ?: 10).coerceIn(1, 15)
                val enabledCustomSlidesCount = heroConfig?.slides?.count { it.enabled } ?: 0
                val organicHeroLimit = (configuredHeroMax - enabledCustomSlidesCount).coerceAtLeast(0).coerceAtMost(10)
                val organicExcludedKeys = hidden + promotedKeys

                val rawNativeBanners = state.feed?.featuredBanners.orEmpty()
                HeroImageAspectCache.shared.seedFromSummaries(rawNativeBanners + candidatePool)
                HeroImageAspectCache.shared.probeMissingInBackground(
                    items = rawNativeBanners + candidatePool.take(16),
                    scope = viewModelScope
                )

                val heroSelector = heroSpotlightSelector
                val providerHeroPool = rawNativeBanners
                    .filterNot { it.stableMediaKey in organicExcludedKeys || it.compositeId in organicExcludedKeys }
                    .filterNot { it.hasExplicitNonLandscapeBackdrop || HeroImageAspectCache.shared.isRejectedOrBroken(it) }
                    .let { nonRejected ->
                        when {
                            nonRejected.any { HeroImageAspectCache.shared.isVerifiedLandscape(it) } ->
                                nonRejected.filter { HeroImageAspectCache.shared.isVerifiedLandscape(it) }
                            nonRejected.any { it.hasValidHeroBackdrop } ->
                                nonRejected.filter { it.hasValidHeroBackdrop }
                            else -> nonRejected
                        }
                    }
                    .distinctBy { it.stableMediaKey }

                val hasRealHeroSignals = prefLayer.longTermFacetWeights.isNotEmpty() ||
                    prefLayer.recentBehavioralWeights.isNotEmpty() ||
                    prefLayer.explicitLikedMediaKeys.isNotEmpty() ||
                    prefLayer.sessionIntent.hasIntentSignals

                val rankedHeroBanners = if (!heroVisible || organicHeroLimit <= 0 || providerHeroPool.isEmpty()) {
                    emptyList()
                } else if (heroSelector != null && personalizationActive && hasRealHeroSignals) {
                    heroSelector.selectOrganicSlides(
                        candidatePool = providerHeroPool,
                        preferenceLayer = prefLayer,
                        completedKeys = completedKeys,
                        excludedKeys = organicExcludedKeys,
                        exposureCounts = exposureSnapshot,
                        maxSlides = organicHeroLimit,
                        preserveProviderOrderWeight = 0.80
                    ).slides
                } else {
                    providerHeroPool.take(organicHeroLimit)
                }

                val heroDedupeKeys = rankedHeroBanners
                    .flatMapTo(mutableSetOf()) { listOfNotNull(it.stableMediaKey, it.compositeId, it.canonicalId) }
                val localEiHeroPicks = if (!heroVisible || !personalizationActive || !hasRealHeroSignals) {
                    emptyList()
                } else {
                    rankedCandidates
                        .asSequence()
                        .map { scored ->
                            PersonalizedTitleRecommendation(
                                item = scored.candidate.item,
                                score = scored.breakdown.finalScore,
                                rationale = "For You"
                            )
                        }
                        .filterNot {
                            matchesExcludedKeys(it.item, organicExcludedKeys + heroDedupeKeys + completedKeys) ||
                                HeroImageAspectCache.shared.isRejectedOrBroken(it.item)
                        }
                        .filter { HeroImageAspectCache.shared.isVerifiedLandscape(it.item) }
                        .distinctBy { it.item.compositeId }
                        .take(2)
                        .toList()
                }
                val railExcludeKeys = hidden + heroDedupeKeys

                fun backfillSummaries(
                    base: List<MovieTitleSummary>,
                    preferredPool: List<MovieTitleSummary> = candidatePool,
                    extraExcluded: Set<String> = emptySet(),
                    minTarget: Int = 8,
                    maxCap: Int = 10
                ): List<MovieTitleSummary> {
                    val out = base.filterNot { matchesExcludedKeys(it, railExcludeKeys) }
                        .distinctBy { it.compositeId }
                        .take(maxCap)
                        .toMutableList()
                    if (out.size >= minTarget) return out
                    val seen = out.flatMapTo(mutableSetOf()) { listOf(it.stableMediaKey, it.compositeId) }
                    for (cand in preferredPool) {
                        if (out.size >= minTarget) break
                        if (matchesExcludedKeys(cand, railExcludeKeys) || matchesExcludedKeys(cand, extraExcluded)) continue
                        if (cand.stableMediaKey in seen || cand.compositeId in seen) continue
                        out.add(cand)
                        seen.add(cand.stableMediaKey)
                        seen.add(cand.compositeId)
                    }
                    return out
                }

                val dedupedForYou = forYou.filterNot { matchesExcludedKeys(it.item, heroDedupeKeys) }
                    .let { initial ->
                        if (initial.isEmpty() || initial.size >= 8) {
                            initial.take(10)
                        } else {
                            val padded = initial.toMutableList()
                            val seen = padded.flatMapTo(mutableSetOf()) { listOf(it.item.stableMediaKey, it.item.compositeId) }
                            val watchedSet = historySnapshot.filterNot { it.isTrailer }.map { it.stableMediaKey }.toSet()
                            for (cand in candidatePool) {
                                if (padded.size >= 8) break
                                if (matchesExcludedKeys(cand, railExcludeKeys) || cand.stableMediaKey in watchedSet) continue
                                if (cand.stableMediaKey in seen || cand.compositeId in seen) continue
                                padded.add(
                                    PersonalizedTitleRecommendation(
                                        item = cand,
                                        score = cand.popularityScore ?: 50.0,
                                        rationale = "Matches your viewing profile"
                                    )
                                )
                                seen.add(cand.stableMediaKey)
                                seen.add(cand.compositeId)
                            }
                            padded.take(10)
                        }
                    }
                val dedupedRecentAdded = recentAdded.filterNot { matchesExcludedKeys(it, heroDedupeKeys) }
                    .let { if (it.isNotEmpty()) it else recentAdded }
                    .take(10)
                val dedupedDiscoveries = if (recommendedDiscoveriesRail.isEmpty()) {
                    emptyList()
                } else {
                    backfillSummaries(
                        base = recommendedDiscoveriesRail.filterNot { matchesExcludedKeys(it, heroDedupeKeys) }
                            .ifEmpty { recommendedDiscoveriesRail },
                        minTarget = 8,
                        maxCap = 10
                    )
                }
                val dedupedPopular = if (popularInInterestsRail.isEmpty()) {
                    emptyList()
                } else {
                    backfillSummaries(
                        base = popularInInterestsRail.filterNot { matchesExcludedKeys(it, heroDedupeKeys) }
                            .ifEmpty { popularInInterestsRail },
                        minTarget = 8,
                        maxCap = 10
                    )
                }
                val usedBywKeys = mutableSetOf<String>()
                val dedupedByw = byw.mapNotNull { group ->
                    val kept = group.items.filterNot { matchesExcludedKeys(it, heroDedupeKeys) }
                    val filled = when {
                        kept.isNotEmpty() -> backfillSummaries(
                            base = kept,
                            extraExcluded = usedBywKeys,
                            minTarget = 8,
                            maxCap = 10
                        )
                        group.items.size <= 1 -> group.items
                        else -> emptyList()
                    }
                    if (filled.isEmpty()) {
                        null
                    } else {
                        filled.forEach {
                            usedBywKeys.add(it.stableMediaKey)
                            usedBywKeys.add(it.compositeId)
                        }
                        group.copy(items = filled)
                    }
                }
                val dedupedSections = personalizedSections.map { sec ->
                    val kept = sec.items.filterNot { matchesExcludedKeys(it, heroDedupeKeys) }
                    val base = kept.ifEmpty { sec.items }
                    val filled = if (base.size < 8 && candidatePool.size >= 8) {
                        backfillSummaries(
                            base = base,
                            preferredPool = sec.items + candidatePool,
                            minTarget = 8,
                            maxCap = maxOf(8, sec.items.size)
                        )
                    } else {
                        base
                    }
                    sec.copy(items = filled)
                }

                val surprise = if (personalizationActive && surpriseMeSelector != null) {
                    surpriseMeSelector.pickSurprise(
                        catalogTitles = candidatePool,
                        watchlist = watchlistSnapshot,
                        preferenceLayer = prefLayer,
                        recentExposureKeys = exposureSnapshot.filterValues { it >= 2 }.keys,
                        recentCompletedKeys = completedKeys,
                        rejectedSurpriseKeys = organicExcludedKeys + heroDedupeKeys,
                        preferredKind = prefKind,
                        seed = seed
                    ) ?: surpriseFallback
                } else {
                    surpriseFallback
                }
                val hpPlan = homepageComposer.compose(
                    com.laterbox.app.movies.domain.engine.HomepageCompositionInput(
                        sessionId = prefLayer.sessionIntent.sessionId.ifBlank { "default_session" },
                        heroVisible = heroVisible,
                        recommendationsEnabled = personalizationActive,
                        continueWatchingCount = state.continueWatching.size,
                        newEpisodesCount = newEpisodesRail.size,
                        pickedForYouCount = dedupedForYou.size,
                        becauseYouEnjoyedCount = dedupedByw.size,
                        recommendedDiscoveriesCount = dedupedDiscoveries.size,
                        popularInInterestsCount = dedupedPopular.size,
                        hasSurpriseMe = surprise != null,
                        watchlistCount = watchlistSnapshot.size,
                        recentlyAddedCount = dedupedRecentAdded.size,
                        topRatedCount = state.topRatedRail.size,
                        discoverySectionsCount = dedupedSections.size,
                        preferenceLayer = prefLayer,
                        watchHistoryCount = historySnapshot.size
                    )
                )

                ComputedDiscoveryBundle(
                    signature = signature,
                    candidatePool = candidatePool,
                    becauseYouWatchedGroups = dedupedByw,
                    personalizedForYouRail = dedupedForYou,
                    isPersonalizationActive = personalizationActive,
                    recentlyAddedRail = dedupedRecentAdded,
                    personalizedSections = dedupedSections,
                    availableLanguages = languages,
                    surprisePick = surprise,
                    newEpisodesRail = newEpisodesRail,
                    recommendedDiscoveriesRail = dedupedDiscoveries,
                    popularInInterestsRail = dedupedPopular,
                    rankedHeroBanners = rankedHeroBanners,
                    eiHeroPicks = localEiHeroPicks,
                    homepagePlan = hpPlan
                ).also { fresh ->
                    lastComputedSignature = signature
                    lastComputedBundle = fresh
                }
            } finally {
                runCatching { Trace.endSection() }
            }
        }
    }

    private fun computeDiscoverySignature(
        feed: MoviesHomeFeed?,
        topRatedRail: List<MovieTitleSummary>,
        newestPool: List<MovieTitleSummary>,
        watchlist: List<MovieTitleSummary>,
        history: List<WatchHistoryItem>,
        recentlyViewed: List<MovieTitleSummary>,
        hiddenKeys: Set<String>,
        personalizationActive: Boolean,
        facets: List<UserTasteFacetEntity>,
        mediaCues: List<IntelligenceSignalEntity>,
        titleFeedback: List<com.laterbox.app.data.local.entity.TitleFeedbackEntity>,
        behavioralSignals: List<IntelligenceSignalEntity>,
        seed: Long,
        preferredKind: MediaKind?
    ): Long {
        var h = 1125899906842597L
        fun mix(v: Long) {
            h = (h * 1315423911L) xor v
        }
        fun mixStr(s: String?) {
            if (s != null) mix(s.hashCode().toLong()) else mix(0L)
        }

        if (feed != null) {
            mix(feed.featuredBanners.size.toLong())
            feed.featuredBanners.forEach { b ->
                mixStr(b.compositeId)
                mix((b.durationMinutes ?: -1).toLong())
            }
            mix(feed.sections.size.toLong())
            feed.sections.forEach { sec ->
                mixStr(sec.id)
                mix(sec.items.size.toLong())
                sec.items.forEach { item ->
                    mixStr(item.compositeId)
                    mix((item.durationMinutes ?: -1).toLong())
                }
            }
        } else {
            mix(-1L)
        }

        mix(topRatedRail.size.toLong())
        topRatedRail.forEach { mixStr(it.compositeId) }

        mix(newestPool.size.toLong())
        newestPool.forEach { mixStr(it.compositeId) }

        mix(watchlist.size.toLong())
        watchlist.forEach { mixStr(it.compositeId) }

        mix(history.size.toLong())
        history.forEach {
            mixStr(it.historyKey)
            mix(it.lastWatchedAt)
            mix(if (it.isCompleted) 1L else 0L)
        }

        mix(recentlyViewed.size.toLong())
        recentlyViewed.forEach { mixStr(it.compositeId) }

        mix(hiddenKeys.size.toLong())
        hiddenKeys.sorted().forEach { mixStr(it) }

        mix(if (personalizationActive) 1L else 0L)

        // Only Movies and cross-surface ALL facets can alter Movies discovery; Library-only updates
        // preserve the same signature and skip redundant recomputation.
        val relevantFacets = facets.filter {
            !it.isSuppressedByUser &&
                (it.surfaceScope == IntelligenceSurfaceScope.MOVIES.name ||
                    it.surfaceScope == IntelligenceSurfaceScope.ALL.name)
        }
        mix(relevantFacets.size.toLong())
        relevantFacets.forEach { f ->
            mixStr(f.facetKey)
            mixStr(f.facetType)
            mixStr(f.surfaceScope)
            mix((f.score * 10_000.0).toLong())
            mix((f.confidence * 10_000.0).toLong())
        }

        val relevantCues = mediaCues.filter { it.isMediaCue }
        mix(relevantCues.size.toLong())
        relevantCues.forEach { c ->
            mixStr(c.eventId)
            mixStr(c.signalType)
            mixStr(c.targetKey)
            mix(c.createdAtMs)
        }

        val relevantBehavioral = behavioralSignals.filter {
            it.isMediaCue || it.surfaceScope == IntelligenceSurfaceScope.MOVIES.name
        }
        mix(relevantBehavioral.size.toLong())
        relevantBehavioral.forEach { b ->
            mixStr(b.eventId)
            mixStr(b.signalType)
            mixStr(b.targetKey)
            mix(b.createdAtMs)
        }

        mix(titleFeedback.size.toLong())
        titleFeedback.forEach { fb ->
            mixStr(fb.mediaKey)
            mixStr(fb.reaction)
            mix(fb.updatedAtMs)
        }

        mix(seed)
        mixStr(preferredKind?.wireValue)
        return h
    }

    private suspend fun resolveCachedOverlaySafely(
        candidatePool: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>
    ): com.laterbox.app.intelligence.HybridHomeDiscoveryOverlay? {
        val coordinator = hybridRecommendationCoordinator ?: return null
        if (!remoteExperienceIntelligenceEnabled || !_uiState.value.cloudPersonalizationConsent) return null
        val watchlistSnapshot = effectiveWatchlist()
        val exposureSnapshot = sessionExposureCounts.toMap()
        return runCatching {
            coordinator.getCachedOverlayIfValid(
                candidatePool = candidatePool,
                hiddenMediaKeys = hiddenMediaKeys,
                watchHistory = latestNonTrailerHistory,
                watchlist = watchlistSnapshot,
                sessionExposureCounts = exposureSnapshot
            )
        }.getOrNull()
    }

    private fun applyDiscoveryBundle(
        current: MoviesHomeUiState,
        bundle: ComputedDiscoveryBundle,
        overlay: com.laterbox.app.intelligence.HybridHomeDiscoveryOverlay?
    ): MoviesHomeUiState {
        lastPublishedDiscoverySignature = bundle.signature
        val excluded = current.hiddenMediaKeys + current.titleReactions
            .filterValues { it == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE }
            .keys
        val effectiveOverlay = if (current.cloudPersonalizationConsent) overlay else null
        val heroDedupeKeys = bundle.rankedHeroBanners
            .flatMapTo(mutableSetOf()) { listOfNotNull(it.stableMediaKey, it.compositeId, it.canonicalId) }
        val railExcluded = excluded + heroDedupeKeys
        val usedRailKeys = mutableSetOf<String>()

        fun backfillOverlayRail(
            rawItems: List<MovieTitleSummary>,
            minTarget: Int = 8,
            maxCap: Int = 10
        ): List<MovieTitleSummary> {
            val kept = rawItems.filterNot { matchesExcludedKeys(it, railExcluded) }
                .distinctBy { it.compositeId }
                .take(maxCap)
                .toMutableList()
            kept.forEach {
                usedRailKeys.add(it.stableMediaKey)
                usedRailKeys.add(it.compositeId)
            }
            if (kept.isEmpty() || kept.size >= minTarget) return kept
            val seen = kept.flatMapTo(mutableSetOf()) { listOf(it.stableMediaKey, it.compositeId) }
            for (cand in bundle.candidatePool) {
                if (kept.size >= minTarget) break
                if (matchesExcludedKeys(cand, railExcluded) ||
                    cand.stableMediaKey in usedRailKeys ||
                    cand.compositeId in usedRailKeys ||
                    cand.stableMediaKey in seen ||
                    cand.compositeId in seen
                ) continue
                kept.add(cand)
                seen.add(cand.stableMediaKey)
                seen.add(cand.compositeId)
                usedRailKeys.add(cand.stableMediaKey)
                usedRailKeys.add(cand.compositeId)
            }
            return kept
        }

        val mergedOverlayPicked = effectiveOverlay?.personalizedForYouCompat(excluded)
            ?.let { raw ->
                val deduped = raw.filterNot { matchesExcludedKeys(it.item, heroDedupeKeys) }
                    .let { if (it.isNotEmpty()) it else raw }
                    .distinctBy { it.item.compositeId }
                    .take(10)
                    .toMutableList()
                deduped.forEach {
                    usedRailKeys.add(it.item.stableMediaKey)
                    usedRailKeys.add(it.item.compositeId)
                }
                if (deduped.isNotEmpty() && deduped.size < 8) {
                    val seen = deduped.flatMapTo(mutableSetOf()) { listOf(it.item.stableMediaKey, it.item.compositeId) }
                    for (cand in bundle.candidatePool) {
                        if (deduped.size >= 8) break
                        if (matchesExcludedKeys(cand, railExcluded) ||
                            cand.stableMediaKey in usedRailKeys ||
                            cand.compositeId in usedRailKeys ||
                            cand.stableMediaKey in seen ||
                            cand.compositeId in seen
                        ) continue
                        deduped.add(
                            PersonalizedTitleRecommendation(
                                item = cand,
                                score = cand.popularityScore ?: 50.0,
                                rationale = "Matches your viewing profile"
                            )
                        )
                        seen.add(cand.stableMediaKey)
                        seen.add(cand.compositeId)
                        usedRailKeys.add(cand.stableMediaKey)
                        usedRailKeys.add(cand.compositeId)
                    }
                }
                deduped
            }
            ?.takeIf { it.isNotEmpty() }
            ?: bundle.personalizedForYouRail.also { list ->
                list.forEach {
                    usedRailKeys.add(it.item.stableMediaKey)
                    usedRailKeys.add(it.item.compositeId)
                }
            }
        val mergedOverlayByw = effectiveOverlay?.becauseYouWatchedGroups
            ?.mapNotNull { g ->
                val kept = backfillOverlayRail(g.items)
                when {
                    kept.isNotEmpty() -> g.copy(items = kept)
                    g.items.size <= 1 && g.items.none { matchesExcludedKeys(it, excluded) } -> g
                    else -> null
                }
            }
            ?.takeIf { it.isNotEmpty() }
            ?: bundle.becauseYouWatchedGroups
        val mergedOverlayRecent = effectiveOverlay?.recentlyAdded
            ?.filterNot { matchesExcludedKeys(it, excluded) }
            ?.let { raw ->
                val deduped = raw.filterNot { matchesExcludedKeys(it, heroDedupeKeys) }
                if (deduped.isNotEmpty()) deduped else raw
            }
            ?.take(10)
            ?.takeIf { it.isNotEmpty() }
            ?: bundle.recentlyAddedRail
        val mergedOverlayDiscoveries = effectiveOverlay?.recommendedDiscoveries
            ?.filterNot { matchesExcludedKeys(it, excluded) }
            ?.let { raw -> backfillOverlayRail(raw.filterNot { matchesExcludedKeys(it, heroDedupeKeys) }.ifEmpty { raw }) }
            ?.takeIf { it.isNotEmpty() }
            ?: bundle.recommendedDiscoveriesRail.filterNot { matchesExcludedKeys(it, excluded) }
        val mergedOverlayPopular = effectiveOverlay?.popularInInterests
            ?.filterNot { matchesExcludedKeys(it, excluded) }
            ?.let { raw -> backfillOverlayRail(raw.filterNot { matchesExcludedKeys(it, heroDedupeKeys) }.ifEmpty { raw }) }
            ?.takeIf { it.isNotEmpty() }
            ?: bundle.popularInInterestsRail.filterNot { matchesExcludedKeys(it, excluded) }
        val mergedOverlayNewEpisodes = effectiveOverlay?.newEpisodes
            ?.filterNot { matchesExcludedKeys(it, excluded) }
            ?.takeIf { it.isNotEmpty() }
            ?: bundle.newEpisodesRail.filterNot { matchesExcludedKeys(it, excluded) }
        val mergedSurprise = effectiveOverlay?.surprisePick?.takeUnless { matchesExcludedKeys(it.pick, excluded) }
            ?: bundle.surprisePick
        val personalizationActiveNow = bundle.isPersonalizationActive || (effectiveOverlay?.v3Composition?.personalized == true)
        val mergedHeroPicks = if (!personalizationActiveNow) {
            emptyList()
        } else {
            val rawHeroPicks = (effectiveOverlay?.eiHeroPicks?.takeIf { it.isNotEmpty() } ?: bundle.eiHeroPicks)
            rawHeroPicks
                .filterNot {
                    matchesExcludedKeys(it.item, railExcluded) ||
                        HeroImageAspectCache.shared.isRejectedOrBroken(it.item)
                }
                .filter { HeroImageAspectCache.shared.isVerifiedLandscape(it.item) }
                .distinctBy { it.item.compositeId }
                .take(2)
        }
        val v3Comp = effectiveOverlay?.v3Composition
        val heroVisible = bundle.homepagePlan?.sections?.any {
            it.type == com.laterbox.app.intelligence.model.HomepageSectionType.HERO_SPOTLIGHT && it.isVisible
        } ?: true
        val effectivePlan = if (v3Comp != null && v3Comp.rails.isNotEmpty()) {
            com.laterbox.app.movies.domain.engine.HomepageComposer.composeFromCloud(
                composition = v3Comp,
                heroVisible = heroVisible,
                hasContinueWatching = current.continueWatching.isNotEmpty(),
                hasWatchlist = current.watchlist.isNotEmpty(),
                hasRecentlyAdded = mergedOverlayRecent.isNotEmpty(),
                hasTopRated = current.topRatedRail.isNotEmpty()
            )
        } else {
            bundle.homepagePlan
        }
        val preserveExistingRails = hasEstablishedSessionFeed && current.feed != null
        val currentVisibleSections = current.homepagePlan?.sections?.count { it.isVisible } ?: 0
        val nextVisibleSections = effectivePlan?.sections?.count { it.isVisible } ?: 0
        val resolvedPlan = when {
            effectivePlan == null -> current.homepagePlan
            preserveExistingRails && v3Comp == null && currentVisibleSections > nextVisibleSections -> current.homepagePlan
            else -> effectivePlan
        }
        val updated = current.copy(
            becauseYouWatchedGroups = if (preserveExistingRails) mergedOverlayByw.ifEmpty { current.becauseYouWatchedGroups } else mergedOverlayByw,
            personalizedForYouRail = if (preserveExistingRails) mergedOverlayPicked.ifEmpty { current.personalizedForYouRail } else mergedOverlayPicked,
            isPersonalizationActive = bundle.isPersonalizationActive || (v3Comp?.personalized == true) || (preserveExistingRails && current.isPersonalizationActive),
            recentlyAddedRail = if (preserveExistingRails) mergedOverlayRecent.ifEmpty { current.recentlyAddedRail } else mergedOverlayRecent,
            personalizedSections = if (preserveExistingRails) bundle.personalizedSections.ifEmpty { current.personalizedSections } else bundle.personalizedSections,
            availableLanguages = if (preserveExistingRails) bundle.availableLanguages.ifEmpty { current.availableLanguages } else bundle.availableLanguages,
            surprisePick = mergedSurprise ?: if (preserveExistingRails) current.surprisePick else null,
            newEpisodesRail = if (preserveExistingRails) mergedOverlayNewEpisodes.ifEmpty { current.newEpisodesRail } else mergedOverlayNewEpisodes,
            recommendedDiscoveriesRail = if (preserveExistingRails) mergedOverlayDiscoveries.ifEmpty { current.recommendedDiscoveriesRail } else mergedOverlayDiscoveries,
            popularInInterestsRail = if (preserveExistingRails) mergedOverlayPopular.ifEmpty { current.popularInInterestsRail } else mergedOverlayPopular,
            rankedHeroBanners = bundle.rankedHeroBanners.filterNot { matchesExcludedKeys(it, excluded) }.let { next ->
                if (preserveExistingRails) next.ifEmpty { current.rankedHeroBanners } else next
            },
            eiHeroPicks = if (preserveExistingRails) mergedHeroPicks.ifEmpty { current.eiHeroPicks } else mergedHeroPicks,
            homepagePlan = resolvedPlan,
            activeV3Composition = v3Comp ?: if (preserveExistingRails) current.activeV3Composition else null
        )
        return if (excluded.isEmpty()) updated else excludeKeysFromDiscoveryState(excluded, updated)
    }

    private suspend fun buildPreferenceLayerForBundle(
        facets: List<UserTasteFacetEntity>,
        feedback: List<com.laterbox.app.data.local.entity.TitleFeedbackEntity>,
        hiddenKeys: Set<String>,
        watchlist: List<MovieTitleSummary>
    ): com.laterbox.app.intelligence.model.UserPreferenceLayer {
        userUnderstandingEngine?.let {
            return runCatching { it.buildPreferenceLayer() }.getOrElse { fallbackPreferenceLayer(facets, feedback, hiddenKeys, watchlist) }
        }
        return fallbackPreferenceLayer(facets, feedback, hiddenKeys, watchlist)
    }

    private fun fallbackPreferenceLayer(
        facets: List<UserTasteFacetEntity>,
        feedback: List<com.laterbox.app.data.local.entity.TitleFeedbackEntity>,
        hiddenKeys: Set<String>,
        watchlist: List<MovieTitleSummary>
    ): com.laterbox.app.intelligence.model.UserPreferenceLayer {
        val longTerm = facets.filter { !it.isSuppressedByUser && it.score > 0.0 }
            .associate { it.facetKey.substringAfterLast(':').lowercase() to (it.score * it.confidence) }
        val dislikes = feedback.filter { it.reaction == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE.name }
            .flatMapTo(mutableSetOf()) { listOfNotNull(it.mediaKey, it.compositeId, it.canonicalId) }
        val likes = (feedback.filter { it.reaction == com.laterbox.app.data.local.entity.TitleReaction.LIKE.name }
            .flatMap { listOfNotNull(it.mediaKey, it.compositeId, it.canonicalId) } +
            watchlist.flatMap { listOf(it.stableMediaKey, it.compositeId) }).toSet()
        return com.laterbox.app.intelligence.model.UserPreferenceLayer(
            longTermFacetWeights = longTerm,
            recentBehavioralWeights = longTerm,
            explicitLikedMediaKeys = likes,
            explicitDislikedMediaKeys = dislikes,
            negativeExclusions = hiddenKeys + dislikes,
            sessionIntent = sessionIntentTracker.currentIntentSnapshot()
        )
    }

    private fun com.laterbox.app.intelligence.HybridHomeDiscoveryOverlay.personalizedForYouCompat(
        excluded: Set<String>
    ): List<PersonalizedTitleRecommendation> =
        if (excluded.isEmpty()) pickedForYou else pickedForYou.filterNot { matchesExcludedKeys(it.item, excluded) }

    private fun scheduleCloudOverlayRefresh(
        candidatePool: List<MovieTitleSummary>,
        applyLiveToActive: Boolean = false
    ) {
        val coordinator = hybridRecommendationCoordinator ?: return
        if (!remoteExperienceIntelligenceEnabled ||
            !_uiState.value.cloudPersonalizationConsent ||
            candidatePool.isEmpty()
        ) {
            return
        }
        val candidateIds = candidatePool.map { it.compositeId }
        if (cloudDiscoveryJob?.isActive == true && !applyLiveToActive && activeCloudCandidateIds == candidateIds) {
            return
        }
        val watchlistSnapshot = effectiveWatchlist()
        val capturedFeed = _uiState.value.feed
        val searchHints = _uiState.value.recentSearches.take(8)
        activeCloudCandidateIds = candidateIds
        cloudDiscoveryJob?.cancel()
        cloudDiscoveryJob = viewModelScope.launch {
            val cloudOverlay = runCatching {
                coordinator.fetchHybridOverlay(
                    candidatePool = candidatePool,
                    watchHistory = latestNonTrailerHistory,
                    watchlist = watchlistSnapshot,
                    hiddenMediaKeys = _uiState.value.hiddenMediaKeys,
                    sessionExposureCounts = sessionExposureCounts.toMap(),
                    recentSearchHints = searchHints,
                    forceRefresh = applyLiveToActive
                )
            }.getOrNull() ?: return@launch
            ensureActive()

            val currentSnapshot = _uiState.value
            if (!currentSnapshot.cloudPersonalizationConsent) return@launch
            if (currentSnapshot.feed == null && capturedFeed != null) {
                return@launch
            }
            val shouldApplyDirectly = !isLayoutPinnedForSession() && (
                applyLiveToActive ||
                    !hasEstablishedSessionFeed ||
                    pendingExplicitRefreshApply
                )

            val excludedNow = currentSnapshot.hiddenMediaKeys + currentSnapshot.titleReactions
                .filterValues { it == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE }
                .keys

            val filteredByw = cloudOverlay.becauseYouWatchedGroups.mapNotNull { g ->
                val kept = g.items.filterNot { matchesExcludedKeys(it, excludedNow) }
                if (kept.isEmpty()) null else g.copy(items = kept)
            }
            val filteredPicked = cloudOverlay.personalizedForYouCompat(excludedNow)
            val filteredRecent = cloudOverlay.recentlyAdded.filterNot { matchesExcludedKeys(it, excludedNow) }
            val filteredDiscoveries = cloudOverlay.recommendedDiscoveries.filterNot { matchesExcludedKeys(it, excludedNow) }
            val filteredPopular = cloudOverlay.popularInInterests.filterNot { matchesExcludedKeys(it, excludedNow) }
            val filteredNewEpisodes = cloudOverlay.newEpisodes.filterNot { matchesExcludedKeys(it, excludedNow) }
            val filteredSurprise = cloudOverlay.surprisePick?.takeUnless { matchesExcludedKeys(it.pick, excludedNow) }
            val filteredHeroPicks = cloudOverlay.eiHeroPicks.filterNot { matchesExcludedKeys(it.item, excludedNow) }
            val v3Comp = cloudOverlay.v3Composition
            val heroVisible = currentSnapshot.homepagePlan?.sections?.any {
                it.type == com.laterbox.app.intelligence.model.HomepageSectionType.HERO_SPOTLIGHT && it.isVisible
            } ?: true
            val v3Plan = v3Comp?.takeIf { it.rails.isNotEmpty() }?.let {
                com.laterbox.app.movies.domain.engine.HomepageComposer.composeFromCloud(
                    composition = it,
                    heroVisible = heroVisible,
                    hasContinueWatching = currentSnapshot.continueWatching.isNotEmpty(),
                    hasWatchlist = currentSnapshot.watchlist.isNotEmpty(),
                    hasRecentlyAdded = filteredRecent.isNotEmpty() || currentSnapshot.recentlyAddedRail.isNotEmpty(),
                    hasTopRated = currentSnapshot.topRatedRail.isNotEmpty()
                )
            }

            if (shouldApplyDirectly) {
                _uiState.update { current ->
                    val merged = current.copy(
                        becauseYouWatchedGroups = if (v3Comp != null && !v3Comp.refreshStatus.startsWith("STALE", ignoreCase = true)) {
                            filteredByw
                        } else {
                            filteredByw.takeIf { it.isNotEmpty() } ?: current.becauseYouWatchedGroups
                        },
                        personalizedForYouRail = filteredPicked.takeIf { it.isNotEmpty() }
                            ?: current.personalizedForYouRail,
                        recentlyAddedRail = filteredRecent.takeIf { it.isNotEmpty() }
                            ?: current.recentlyAddedRail,
                        recommendedDiscoveriesRail = filteredDiscoveries.takeIf { it.isNotEmpty() }
                            ?: current.recommendedDiscoveriesRail,
                        popularInInterestsRail = filteredPopular.takeIf { it.isNotEmpty() }
                            ?: current.popularInInterestsRail,
                        newEpisodesRail = filteredNewEpisodes.takeIf { it.isNotEmpty() }
                            ?: current.newEpisodesRail,
                        surprisePick = filteredSurprise ?: current.surprisePick,
                        eiHeroPicks = filteredHeroPicks.ifEmpty { current.eiHeroPicks },
                        homepagePlan = v3Plan ?: current.homepagePlan,
                        activeV3Composition = v3Comp ?: current.activeV3Composition,
                        isPersonalizationActive = current.isPersonalizationActive || (v3Comp?.personalized == true)
                    )
                    if (excludedNow.isEmpty()) merged else excludeKeysFromDiscoveryState(excludedNow, merged)
                }
                pendingExplicitRefreshApply = false
                if (_uiState.value.feed != null) {
                    hasEstablishedSessionFeed = true
                    updateHomepageLayoutState(HomepageLayoutState.COMPLETE_LAYOUT_PINNED)
                    persistCurrentLayoutSnapshotAsync()
                }
                syncSectionFlowsFromUiState()
            } else {
                val base = pendingSessionSnapshot ?: lastComputedBundle?.let { bundle ->
                    buildStagedSnapshot(
                        bundle = bundle,
                        overlay = null,
                        feed = currentSnapshot.feed,
                        topRatedRail = null
                    )
                } ?: StagedSessionSnapshot(
                    signature = lastPublishedDiscoverySignature ?: 0L,
                    candidatePool = candidatePool,
                    becauseYouWatchedGroups = currentSnapshot.becauseYouWatchedGroups,
                    personalizedForYouRail = currentSnapshot.personalizedForYouRail,
                    isPersonalizationActive = currentSnapshot.isPersonalizationActive,
                    recentlyAddedRail = currentSnapshot.recentlyAddedRail,
                    personalizedSections = currentSnapshot.personalizedSections,
                    availableLanguages = currentSnapshot.availableLanguages,
                    surprisePick = currentSnapshot.surprisePick,
                    feed = currentSnapshot.feed,
                    topRatedRail = null
                )
                pendingSessionSnapshot = base.copy(
                    becauseYouWatchedGroups = filteredByw.takeIf { it.isNotEmpty() }
                        ?: base.becauseYouWatchedGroups,
                    personalizedForYouRail = filteredPicked.takeIf { it.isNotEmpty() }
                        ?: base.personalizedForYouRail,
                    recentlyAddedRail = filteredRecent.takeIf { it.isNotEmpty() }
                        ?: base.recentlyAddedRail,
                    recommendedDiscoveriesRail = filteredDiscoveries.takeIf { it.isNotEmpty() }
                        ?: base.recommendedDiscoveriesRail,
                    popularInInterestsRail = filteredPopular.takeIf { it.isNotEmpty() }
                        ?: base.popularInInterestsRail,
                    newEpisodesRail = filteredNewEpisodes.takeIf { it.isNotEmpty() }
                        ?: base.newEpisodesRail,
                    surprisePick = filteredSurprise ?: base.surprisePick,
                    eiHeroPicks = filteredHeroPicks.ifEmpty { base.eiHeroPicks },
                    homepagePlan = v3Plan ?: base.homepagePlan,
                    hasCloudOverlay = true
                )
                excludeKeysFromStagedSnapshot(excludedNow)
                _hasPendingSessionRefresh.value = true
            }
        }
    }

    private fun scheduleDiscoveryRecompute(immediate: Boolean = true) {
        val myGen = discoveryGeneration.incrementAndGet()
        discoveryJob?.cancel()
        discoveryJob = viewModelScope.launch {
            if (!immediate) {
                delay(30L)
                ensureActive()
            }
            if (myGen != discoveryGeneration.get()) return@launch
            val snapshot = _uiState.value
            // Never publish or mutate discovery rails before an authoritative feed exists
            // (prevents partial or stale rails during InitialLoading or InitialLoadFailed).
            if (snapshot.feed == null) {
                return@launch
            }
            val bundle = computeDiscoveryBundleOffMain(snapshot)
            ensureActive()
            if (myGen != discoveryGeneration.get()) return@launch

            if (bundle.signature == lastPublishedDiscoverySignature && !pendingExplicitRefreshApply) {
                return@launch
            }

            val shouldStage = hasActiveSessionSnapshot() && !pendingExplicitRefreshApply
            if (shouldStage) {
                // Active session is strictly pinned: never overwrite activeSessionSnapshot or
                // stage a partial deterministic layout that could strip Cloud EI sections on
                // tab re-entry. Only flag that fresh signals are available for the next explicit refresh.
                _hasPendingSessionRefresh.value = true
                logWatchSession("passive_signal_deferred", "sig=${bundle.signature}")
                return@launch
            }

            // Explicit personalization/consent recompute on the current active feed:
            val cachedOverlay = if (remoteExperienceIntelligenceEnabled && snapshot.cloudPersonalizationConsent) {
                resolveCachedOverlaySafely(bundle.candidatePool, snapshot.hiddenMediaKeys)
            } else {
                null
            }
            ensureActive()
            if (myGen != discoveryGeneration.get()) return@launch

            var applied = false
            _uiState.update { current ->
                if (myGen != discoveryGeneration.get() || current.feed !== snapshot.feed) {
                    current
                } else {
                    applied = true
                    applyDiscoveryBundle(
                        current = current,
                        bundle = bundle,
                        overlay = cachedOverlay
                    )
                }
            }
            if (!applied) {
                if (myGen == discoveryGeneration.get()) {
                    scheduleDiscoveryRecompute(immediate = true)
                }
                return@launch
            }
            val wasExplicit = pendingExplicitRefreshApply
            pendingSessionSnapshot = null
            _hasPendingSessionRefresh.value = false
            pendingExplicitRefreshApply = false
            if (_uiState.value.feed != null && wasExplicit) {
                hasEstablishedSessionFeed = true
                lastPublishedDiscoverySignature = bundle.signature
                syncActiveSnapshotFromCurrentUiState()
                updateHomepageLayoutState(HomepageLayoutState.COMPLETE_LAYOUT_PINNED)
                persistCurrentLayoutSnapshotAsync()
            }
            syncSectionFlowsFromUiState()
            if (wasExplicit && remoteExperienceIntelligenceEnabled && _uiState.value.cloudPersonalizationConsent) {
                scheduleCloudOverlayRefresh(
                    candidatePool = bundle.candidatePool,
                    applyLiveToActive = true
                )
            }
        }
    }

    private fun applyClientFiltersToFilteredItems() {
        val state = _uiState.value
        val rawSnapshot = rawFilteredItems
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            val filtered = withContext(computeDispatcher) {
                MoviesDiscoveryEngine.filterTitles(
                    items = rawSnapshot,
                    kind = state.selectedKind,
                    genre = state.selectedGenre,
                    language = state.selectedLanguage,
                    country = state.selectedCountry,
                    year = state.selectedYear,
                    runtimeBucket = state.selectedRuntimeBucket,
                    hiddenMediaKeys = state.hiddenMediaKeys
                )
            }
            ensureActive()
            _uiState.update { it.copy(filteredItems = filtered) }
        }
    }

    private fun matchingShortcut(
        kind: MediaKind?,
        genre: String,
        country: String,
        sort: CatalogueSort = CatalogueSort.POPULAR
    ): MoviesDiscoveryShortcut? = MoviesDiscoveryShortcut.entries.firstOrNull { shortcut ->
        shortcut.kind == kind &&
            (shortcut.genre ?: "All").equals(genre, ignoreCase = true) &&
            (shortcut.country ?: "All").equals(country, ignoreCase = true) &&
            shortcut.sort == sort
    }

    fun loadMoreFiltered() {
        val current = _uiState.value
        if (!current.isFilteredMode || current.isLoadingFiltered || current.isLoadingMoreFiltered || !current.filteredHasMore) {
            return
        }
        loadFiltered(page = current.filteredPage + 1, append = true)
    }

    private fun loadFiltered(page: Int, append: Boolean) {
        val reqSeq = ++filterRequestSeq
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            if (!append) {
                rawFilteredItems = emptyList()
            }
            _uiState.update {
                if (append) {
                    it.copy(
                        isLoadingMoreFiltered = true,
                        filteredPaginationError = null
                    )
                } else {
                    it.copy(
                        filteredItems = emptyList(),
                        filteredPage = 1,
                        filteredHasMore = false,
                        isLoadingFiltered = true,
                        isLoadingMoreFiltered = false,
                        filteredError = null,
                        filteredPaginationError = null
                    )
                }
            }
            val state = _uiState.value
            val query = state.activeSearchQuery.trim()
            val exactYearParam = state.selectedYear.takeIf { YEAR_REGEX.matches(it) }
            val result = if (query.isNotBlank()) {
                moviesRepository.search(query = query, kind = state.selectedKind, page = page, pageSize = 20)
            } else {
                moviesRepository.getCatalogue(
                    kind = state.selectedKind,
                    page = page,
                    pageSize = 20,
                    genre = state.selectedGenre.takeUnless { it == "All" },
                    sort = state.selectedSort,
                    country = state.selectedCountry.takeUnless { it == "All" },
                    year = exactYearParam
                )
            }

            result.fold(
                onSuccess = { pageResult ->
                    if (reqSeq != filterRequestSeq) return@fold
                    val prevRaw = rawFilteredItems
                    val mergedRaw = withContext(computeDispatcher) {
                        if (append) {
                            (prevRaw + pageResult.items).distinctBy { it.compositeId }
                        } else {
                            pageResult.items.distinctBy { it.compositeId }
                        }
                    }
                    if (reqSeq != filterRequestSeq) return@fold
                    rawFilteredItems = mergedRaw
                    val latest = _uiState.value
                    val filtered = withContext(computeDispatcher) {
                        MoviesDiscoveryEngine.filterTitles(
                            items = mergedRaw,
                            kind = latest.selectedKind,
                            genre = latest.selectedGenre,
                            language = latest.selectedLanguage,
                            country = latest.selectedCountry,
                            year = latest.selectedYear,
                            runtimeBucket = latest.selectedRuntimeBucket,
                            hiddenMediaKeys = latest.hiddenMediaKeys
                        )
                    }
                    if (reqSeq != filterRequestSeq) return@fold
                    _uiState.update { current ->
                        current.copy(
                            filteredItems = filtered,
                            filteredPage = page,
                            filteredHasMore = pageResult.hasMore,
                            isLoadingFiltered = false,
                            isLoadingMoreFiltered = false,
                            filteredError = null,
                            filteredPaginationError = null
                        )
                    }
                },
                onFailure = { error ->
                    if (reqSeq != filterRequestSeq) return@fold
                    val userMessage = WatchErrorMessageMapper.toUserMessage(
                        throwable = error,
                        fallbackMessage = if (append) {
                            "Couldn't load more matching titles."
                        } else {
                            "Unable to load matching titles."
                        }
                    )
                    _uiState.update {
                        if (append) {
                            it.copy(
                                isLoadingMoreFiltered = false,
                                filteredPaginationError = userMessage
                            )
                        } else {
                            it.copy(
                                isLoadingFiltered = false,
                                isLoadingMoreFiltered = false,
                                filteredError = userMessage,
                                filteredPaginationError = null
                            )
                        }
                    }
                }
            )
        }
    }

    fun toggleWatchlist(item: MovieTitleSummary) {
        val opKey = "wl:${item.compositeId}"
        if (!inFlightMutationKeys.add(opKey)) return
        val currentlyInWatchlist = effectiveWatchlist().any {
            it.compositeId == item.compositeId || it.stableMediaKey == item.stableMediaKey
        }
        val keys = listOf(item.stableMediaKey, item.compositeId)
        if (currentlyInWatchlist) {
            pendingWatchlistAdded.remove(item.compositeId)
            pendingWatchlistRemovedKeys.addAll(keys)
        } else {
            pendingWatchlistRemovedKeys.removeAll(keys.toSet())
            pendingWatchlistAdded[item.compositeId] = item
        }
        _uiState.update {
            it.copy(
                watchlist = effectiveWatchlist(),
                actionFeedbackMessage = if (currentlyInWatchlist) {
                    "Removed ${item.title} from Watchlist"
                } else {
                    "Added ${item.title} to Watchlist"
                },
                actionErrorMessage = null
            )
        }
        scheduleDiscoveryRecompute(immediate = false)

        viewModelScope.launch {
            try {
                val res = runCatching { moviesRepository.toggleWatchlist(item) }
                if (res.isFailure) {
                    if (currentlyInWatchlist) {
                        pendingWatchlistRemovedKeys.removeAll(keys.toSet())
                    } else {
                        pendingWatchlistAdded.remove(item.compositeId)
                    }
                    _uiState.update {
                        it.copy(
                            watchlist = effectiveWatchlist(),
                            actionFeedbackMessage = null,
                            actionErrorMessage = "Couldn't update Watchlist for ${item.title}."
                        )
                    }
                    scheduleDiscoveryRecompute(immediate = false)
                } else {
                    pendingWatchlistAdded.remove(item.compositeId)
                    pendingWatchlistRemovedKeys.removeAll(keys.toSet())
                }
            } finally {
                inFlightMutationKeys.remove(opKey)
            }
        }
    }

    fun setMovieBoxBaseUrl(baseUrl: String) {
        if (!MovieBoxEndpointConfig.isValidBaseUrl(baseUrl, BuildConfig.DEBUG)) return
        viewModelScope.launch {
            userPreferencesRepository.setMovieBoxApiBaseUrl(baseUrl)
        }
    }

    fun setSampleFixturesOnly(enabled: Boolean) {
        if (!BuildConfig.DEBUG) return
        viewModelScope.launch {
            userPreferencesRepository.setMoviesUseSampleFixturesOnly(enabled)
        }
    }

    private data class ParallelHomeLoadResult(
        val primaryResult: Result<MoviesHomeFeed>,
        val topRated: List<MovieTitleSummary> = emptyList(),
        val newest: List<MovieTitleSummary> = emptyList(),
        val seededFacets: List<com.laterbox.app.data.local.entity.UserTasteFacetEntity> = emptyList(),
        val seededMoviesHistory: List<WatchHistoryItem> = emptyList(),
        val seededEpisodesHistory: List<WatchHistoryItem> = emptyList(),
        val seededWatchlist: List<MovieTitleSummary> = emptyList()
    )

    companion object {
        const val DEFAULT_SESSION_REVALIDATION_TTL_MS: Long = 5L * 60L * 1000L
        const val DEFAULT_ATOMIC_COMPOSITION_CEILING_MS: Long = 4_500L
        private val processColdStartEiRevalidated = java.util.concurrent.atomic.AtomicBoolean(false)
        private val HOME_MULTI_SPACE_REGEX = Regex("\\s+")
        private val YEAR_REGEX = Regex("\\d{4}")
    }
}
