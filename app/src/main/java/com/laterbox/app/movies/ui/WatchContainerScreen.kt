package com.laterbox.app.movies.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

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
    val reducedMotion = rememberReducedMotion()
    val downloadsUiState by downloadsViewModel.uiState.collectAsState()

    val subtitle = when (selectedSegment) {
        WatchTabSegment.DISCOVER -> {
            if (moviesUiState.useSampleFixturesOnly) "Offline sample cinema" else "Discover & stream"
        }
        WatchTabSegment.DOWNLOADS -> {
            val savedCount = downloadsUiState.assets.size
            if (activeDownloadsCount > 0) {
                "$activeDownloadsCount active · $savedCount offline"
            } else {
                "$savedCount downloaded offline"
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
    val segmentOptions = listOf(
        WatchTabSegment.DISCOVER.label,
        downloadsLabel,
        WatchTabSegment.WATCHLIST.label
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("watch_container_screen")
    ) {
        LaterboxPrimaryTopBar(
            title = "Watch",
            subtitle = subtitle,
            showAssistant = assistantEnabled,
            onAssistantClick = onAssistantClick,
            onNotificationsClick = onNotificationsClick,
            unreadNotificationsCount = unreadNotificationsCount,
            onSettingsClick = onSettingsClick,
            extraLeadingActions = if (selectedSegment == WatchTabSegment.DISCOVER) {
                {
                    LaterboxIconButton(
                        iconRes = LaterboxIcons.Search,
                        contentDescription = "Search movies and TV",
                        onClick = {
                            val genreArg = moviesUiState.selectedGenre.takeUnless { it == "All" }
                            onOpenCatalogue(moviesUiState.selectedKind, genreArg)
                        },
                        modifier = Modifier.testTag("movies_search_button")
                    )
                }
            } else {
                null
            }
        )

        LaterboxSegmentedControl(
            options = segmentOptions,
            selectedIndex = selectedSegment.ordinal,
            onOptionSelected = { index ->
                onSelectSegment(WatchTabSegment.entries[index])
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.base, vertical = spacing.xs)
                .testTag("watch_scope_segmented_control")
        )

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val renderSegment: @Composable (WatchTabSegment) -> Unit = { segment ->
                when (segment) {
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
                            showHeader = false
                        )
                    }
                    WatchTabSegment.WATCHLIST -> {
                        MoviesWatchlistScreen(
                            watchlist = moviesUiState.watchlist,
                            offlineMatches = moviesUiState.offlineMatches,
                            collections = moviesUiState.collections,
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
                            onOpenViewingHistory = onOpenViewingHistory
                        )
                    }
                }
            }

            if (reducedMotion) {
                renderSegment(selectedSegment)
            } else {
                Crossfade(targetState = selectedSegment, label = "watch_segment_crossfade") { seg ->
                    renderSegment(seg)
                }
            }
        }
    }
}
