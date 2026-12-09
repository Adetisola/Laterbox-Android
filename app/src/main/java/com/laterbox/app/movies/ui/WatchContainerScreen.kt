package com.laterbox.app.movies.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.laterbox.app.data.preferences.SubtitleStyleConfig
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.ui.downloads.DownloadLibraryEntry
import com.laterbox.app.media.ui.downloads.DownloadsScreen
import com.laterbox.app.media.ui.downloads.DownloadsViewModel
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesDiscoveryShortcut
import com.laterbox.app.movies.domain.model.RuntimeBucket
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.remoteconfig.RemoteConfigSnapshot
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxPrimaryTopBar
import com.laterbox.app.ui.components.LaterboxSegmentedControl
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

enum class WatchTabSegment(val label: String) {
    DISCOVER("Discover"),
    DOWNLOADS("Downloads"),
    WATCHLIST("Watchlist")
}

@Composable
fun WatchContainerScreen(
    selectedSegment: WatchTabSegment,
    onSelectSegment: (WatchTabSegment) -> Unit,
    moviesUiState: MoviesHomeUiState,
    downloadsViewModel: DownloadsViewModel,
    activeDownloadsCount: Int,
    unreadNotificationsCount: Int,
    assistantEnabled: Boolean,
    onAssistantClick: () -> Unit,
    onNotificationsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onOpenViewingHistory: () -> Unit,
    // Discover callbacks
    onRefreshMovies: () -> Unit,
    onOpenSearch: (() -> Unit)? = null,
    onOpenCatalogue: (kind: MediaKind?, genre: String?) -> Unit,
    onOpenCatalogueWithSort: (kind: MediaKind?, genre: String?, sort: CatalogueSort?, country: String?) -> Unit,
    onOpenDetail: (providerId: String, titleId: String) -> Unit,
    onOpenPlayer: (providerId: String, titleId: String, seasonNumber: Int?, episodeNumber: Int?) -> Unit,
    onToggleWatchlist: (MovieTitleSummary) -> Unit,
    onToggleSampleFixtures: (Boolean) -> Unit,
    onSaveMovieBoxBaseUrl: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchFocusChange: (Boolean) -> Unit,
    onSubmitSearch: (String?) -> Unit,
    onClearSearch: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onSelectKind: (MediaKind?) -> Unit,
    onSelectGenre: (String) -> Unit,
    onSelectCountry: (String) -> Unit,
    onSelectShortcut: (MoviesDiscoveryShortcut) -> Unit,
    onSelectSort: (CatalogueSort) -> Unit,
    onResetFilters: () -> Unit,
    onLoadMoreFiltered: () -> Unit,
    onRetryFiltered: () -> Unit = onRefreshMovies,
    onRetryFilteredNextPage: () -> Unit = onLoadMoreFiltered,
    onSelectLanguage: (String) -> Unit,
    onSelectYear: (String) -> Unit,
    onSelectRuntimeBucket: (RuntimeBucket) -> Unit,
    onRerollSurprise: (MediaKind?) -> Unit,
    onMarkWatched: (MovieTitleSummary) -> Unit,
    onMarkUnwatched: (MovieTitleSummary) -> Unit,
    onHideTitle: (MovieTitleSummary) -> Unit,
    onAddToCollection: (MovieTitleSummary, Long) -> Unit,
    onCreateAndAddToCollection: (MovieTitleSummary, String) -> Unit,
    observeMemberCollectionIds: ((MovieTitleSummary) -> Flow<Set<Long>>)?,
    onToggleCollectionMembership: ((MovieTitleSummary, Long, Boolean) -> Unit)?,
    onRestartContinueWatching: (WatchHistoryItem) -> Unit,
    onRemoveContinueWatching: (WatchHistoryItem) -> Unit,
    onMarkContinueWatchingWatched: (WatchHistoryItem) -> Unit,
    onRemoveRecentlyViewed: (MovieTitleSummary) -> Unit,
    onOpenCollection: (collectionId: Long, collectionName: String) -> Unit,
    onClearActionFeedback: () -> Unit,
    remoteConfig: RemoteConfigSnapshot,
    recommendationsEnabled: Boolean,
    dismissedAnnouncementIds: Set<String>,
    onRemoteAction: (String) -> Unit,
    onDismissRemoteAnnouncement: (String) -> Unit,
    onRecordCardExposure: (String) -> Unit,
    onRecordRecommendationClick: (MovieTitleSummary, String) -> Unit,
    onSetTitleReaction: (MovieTitleSummary, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit,
    onSetHistoryTitleReaction: (WatchHistoryItem, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit,
    onDismissCloudPersonalizationBanner: () -> Unit,
    onOpenPersonalizationPrivacySettings: () -> Unit,
    onOptOutCloudPersonalization: () -> Unit,
    continueWatchingStateFlow: StateFlow<ContinueWatchingSectionState>?,
    heroCarouselStateFlow: StateFlow<HeroCarouselSectionState>?,
    catalogueRowsStateFlow: StateFlow<CatalogueRowsSectionState>?,
    moviesHomeListState: LazyListState = rememberLazyListState(),
    moviesFilteredListState: LazyListState = rememberLazyListState(),
    moviesScrollToTopSignal: Flow<Unit> = emptyFlow(),
    // Downloads callbacks
    onOpenLinkDetail: (Long) -> Unit,
    onOpenVideoAsset: ((MediaAsset) -> Unit)?,
    onOpenSeries: (DownloadLibraryEntry.SeriesGroup) -> Unit,
    playbackPreferences: PlayerPlaybackPreferences = PlayerPlaybackPreferences(),
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit = {},
    downloadsListState: LazyListState = rememberLazyListState(),
    downloadsScrollToTopSignal: Flow<Unit> = emptyFlow(),
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val spacing = LaterboxTheme.spacing
    val savedDownloadsCountFlow = remember(downloadsViewModel) {
        downloadsViewModel.uiState
            .map { it.assets.size }
            .distinctUntilChanged()
    }
    val savedDownloadsCount by savedDownloadsCountFlow.collectAsStateWithLifecycle(
        initialValue = 0
    )

    val subtitle = when (selectedSegment) {
        WatchTabSegment.DISCOVER -> {
            if (moviesUiState.useSampleFixturesOnly) "Offline sample cinema" else "Discover & stream"
        }
        WatchTabSegment.DOWNLOADS -> {
            if (activeDownloadsCount > 0) {
                "$activeDownloadsCount active · $savedDownloadsCount offline"
            } else {
                "$savedDownloadsCount downloaded offline"
            }
        }
        WatchTabSegment.WATCHLIST -> {
            val wlCount = moviesUiState.watchlist.size
            "$wlCount saved title${if (wlCount == 1) "" else "s"}"
        }
    }

    val downloadsLabel = if (activeDownloadsCount > 0) {
        "Downloads ($activeDownloadsCount)"
    } else {
        WatchTabSegment.DOWNLOADS.label
    }
    val segmentOptions = remember(downloadsLabel) {
        listOf(
            WatchTabSegment.DISCOVER.label,
            downloadsLabel,
            WatchTabSegment.WATCHLIST.label
        )
    }
    val watchlistCollections = remember(moviesUiState.collectionsWithCounts) {
        moviesUiState.collections
    }

    val topBarHazeState = com.laterbox.app.ui.components.rememberLaterboxHazeState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    var topBarHeightPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val topBarHeightDp = if (topBarHeightPx > 0) with(density) { topBarHeightPx.toDp() } else 64.dp
    var isDownloadsSearchExpanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var isWatchlistSearchExpanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(selectedSegment) {
        if (selectedSegment != WatchTabSegment.DOWNLOADS) {
            isDownloadsSearchExpanded = false
        }
        if (selectedSegment != WatchTabSegment.WATCHLIST) {
            isWatchlistSearchExpanded = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("watch_container_screen")
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            com.laterbox.app.ui.components.LocalLaterboxTopChromePadding provides topBarHeightDp
        ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .laterboxBackdropSource(topBarHazeState)
        ) {
            when (selectedSegment) {
                WatchTabSegment.DISCOVER -> {
                    MoviesScreen(
                        uiState = moviesUiState,
                        onRefresh = onRefreshMovies,
                        onOpenCatalogue = onOpenCatalogue,
                        onOpenCatalogueWithSort = onOpenCatalogueWithSort,
                        onOpenDetail = onOpenDetail,
                        onOpenPlayer = onOpenPlayer,
                        onToggleWatchlist = onToggleWatchlist,
                        onToggleSampleFixtures = onToggleSampleFixtures,
                        onSaveMovieBoxBaseUrl = onSaveMovieBoxBaseUrl,
                        onSearchQueryChange = onSearchQueryChange,
                        onSearchFocusChange = onSearchFocusChange,
                        onSubmitSearch = onSubmitSearch,
                        onClearSearch = onClearSearch,
                        onClearSearchHistory = onClearSearchHistory,
                        onSelectKind = onSelectKind,
                        onSelectGenre = onSelectGenre,
                        onSelectCountry = onSelectCountry,
                        onSelectShortcut = onSelectShortcut,
                        onSelectSort = onSelectSort,
                        onResetFilters = onResetFilters,
                        onLoadMoreFiltered = onLoadMoreFiltered,
                        onRetryFiltered = onRetryFiltered,
                        onRetryFilteredNextPage = onRetryFilteredNextPage,
                        onSelectLanguage = onSelectLanguage,
                        onSelectYear = onSelectYear,
                        onSelectRuntimeBucket = onSelectRuntimeBucket,
                        onRerollSurprise = onRerollSurprise,
                        onMarkWatched = onMarkWatched,
                        onMarkUnwatched = onMarkUnwatched,
                        onHideTitle = onHideTitle,
                        onAddToCollection = onAddToCollection,
                        onCreateAndAddToCollection = onCreateAndAddToCollection,
                        observeMemberCollectionIds = observeMemberCollectionIds,
                        onToggleCollectionMembership = onToggleCollectionMembership,
                        onRestartContinueWatching = onRestartContinueWatching,
                        onRemoveContinueWatching = onRemoveContinueWatching,
                        onMarkContinueWatchingWatched = onMarkContinueWatchingWatched,
                        onRemoveRecentlyViewed = onRemoveRecentlyViewed,
                        onOpenCollection = onOpenCollection,
                        onOpenWatchlist = { onSelectSegment(WatchTabSegment.WATCHLIST) },
                        onClearActionFeedback = onClearActionFeedback,
                        onSettingsClick = onSettingsClick,
                        onMenuClick = null,
                        showHeader = false,
                        remoteConfig = remoteConfig,
                        recommendationsEnabled = recommendationsEnabled,
                        dismissedAnnouncementIds = dismissedAnnouncementIds,
                        onRemoteAction = onRemoteAction,
                        onDismissRemoteAnnouncement = onDismissRemoteAnnouncement,
                        onRecordCardExposure = onRecordCardExposure,
                        onRecordRecommendationClick = onRecordRecommendationClick,
                        onSetTitleReaction = onSetTitleReaction,
                        onSetHistoryTitleReaction = onSetHistoryTitleReaction,
                        onDismissCloudPersonalizationBanner = onDismissCloudPersonalizationBanner,
                        onOpenPersonalizationPrivacySettings = onOpenPersonalizationPrivacySettings,
                        onOptOutCloudPersonalization = onOptOutCloudPersonalization,
                        continueWatchingStateFlow = continueWatchingStateFlow,
                        heroCarouselStateFlow = heroCarouselStateFlow,
                        catalogueRowsStateFlow = catalogueRowsStateFlow,
                        homeListState = moviesHomeListState,
                        filteredListState = moviesFilteredListState,
                        scrollToTopSignal = moviesScrollToTopSignal
                    )
                }
                WatchTabSegment.DOWNLOADS -> {
                    DownloadsScreen(
                        viewModel = downloadsViewModel,
                        onSettingsClick = onSettingsClick,
                        onOpenLinkDetail = onOpenLinkDetail,
                        onMenuClick = null,
                        onOpenVideoAsset = onOpenVideoAsset,
                        onOpenSeries = onOpenSeries,
                        onOpenTitleDetails = onOpenDetail,
                        playbackPreferences = playbackPreferences,
                        onSubtitleStyleChange = onSubtitleStyleChange,
                        listState = downloadsListState,
                        scrollToTopSignal = downloadsScrollToTopSignal,
                        showHeader = false,
                        topChromePadding = topBarHeightDp,
                        isSearchExpanded = isDownloadsSearchExpanded,
                        onSearchExpandedChange = { isDownloadsSearchExpanded = it }
                    )
                }
                WatchTabSegment.WATCHLIST -> {
                    MoviesWatchlistScreen(
                        watchlist = moviesUiState.watchlist,
                        offlineMatches = moviesUiState.offlineMatches,
                        collections = watchlistCollections,
                        isLoading = moviesUiState.isLoading,
                        onBackClick = { onSelectSegment(WatchTabSegment.DISCOVER) },
                        onExploreClick = { onSelectSegment(WatchTabSegment.DISCOVER) },
                        onOpenDetail = onOpenDetail,
                        onToggleWatchlist = onToggleWatchlist,
                        onMarkWatched = onMarkWatched,
                        onMarkUnwatched = onMarkUnwatched,
                        completedTitleIds = moviesUiState.completedTitleIds,
                        onHideTitle = onHideTitle,
                        onAddToCollection = onAddToCollection,
                        onCreateAndAddToCollection = onCreateAndAddToCollection,
                        observeMemberCollectionIds = observeMemberCollectionIds,
                        onToggleCollectionMembership = onToggleCollectionMembership,
                        titleReactions = moviesUiState.titleReactions,
                        onSetTitleReaction = onSetTitleReaction,
                        showHeader = false,
                        topChromePadding = topBarHeightDp,
                        isSearchExpanded = isWatchlistSearchExpanded,
                        onSearchExpandedChange = { isWatchlistSearchExpanded = it },
                        onOpenViewingHistory = onOpenViewingHistory
                    )
                }
            }
        }
        }

        com.laterbox.app.ui.components.LaterboxBrandedTopBar(
            translucent = true,
            hazeState = topBarHazeState,
            modifier = Modifier
                .align(androidx.compose.ui.Alignment.TopCenter)
                .onSizeChanged { topBarHeightPx = it.height },
            actions = {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Search,
                    contentDescription = when (selectedSegment) {
                        WatchTabSegment.DOWNLOADS -> if (isDownloadsSearchExpanded) "Close downloads search" else "Search downloads"
                        WatchTabSegment.WATCHLIST -> if (isWatchlistSearchExpanded) "Close watchlist search" else "Search watchlist"
                        WatchTabSegment.DISCOVER -> "Search movies and TV"
                    },
                    selected = (selectedSegment == WatchTabSegment.DOWNLOADS && isDownloadsSearchExpanded) ||
                        (selectedSegment == WatchTabSegment.WATCHLIST && isWatchlistSearchExpanded),
                    onClick = {
                        when (selectedSegment) {
                            WatchTabSegment.DOWNLOADS -> {
                                isDownloadsSearchExpanded = !isDownloadsSearchExpanded
                            }
                            WatchTabSegment.WATCHLIST -> {
                                isWatchlistSearchExpanded = !isWatchlistSearchExpanded
                            }
                            WatchTabSegment.DISCOVER -> {
                                if (onOpenSearch != null) {
                                    onOpenSearch()
                                } else {
                                    val genreArg = moviesUiState.selectedGenre.takeUnless { it == "All" }
                                    onOpenCatalogue(moviesUiState.selectedKind, genreArg)
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag(
                        when (selectedSegment) {
                            WatchTabSegment.DOWNLOADS -> "downloads_header_search_button"
                            WatchTabSegment.WATCHLIST -> "watchlist_search_button"
                            WatchTabSegment.DISCOVER -> "movies_search_button"
                        }
                    )
                )
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Bell,
                    contentDescription = if (unreadNotificationsCount > 0) {
                        "Notifications, $unreadNotificationsCount unread"
                    } else {
                        "Notifications"
                    },
                    onClick = onNotificationsClick,
                    badge = if (unreadNotificationsCount > 0) {
                        {
                            Box(
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(8.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(colors.accentPrimary)
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.testTag("top_bar_notifications_button")
                )
            }
        )
    }
}
