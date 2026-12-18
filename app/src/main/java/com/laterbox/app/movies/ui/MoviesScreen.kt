package com.laterbox.app.movies.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.laterbox.app.BuildConfig
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesDiscoveryShortcut
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.OfflineMediaLookup
import com.laterbox.app.movies.domain.model.RuntimeBucket
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxPrimaryButton
import com.laterbox.app.ui.components.LaterboxSecondaryButton
import com.laterbox.app.ui.components.LaterboxTabHeader
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.math.abs

@Composable
fun MoviesScreen(
    uiState: MoviesHomeUiState,
    onRefresh: () -> Unit,
    onOpenCatalogue: (kind: MediaKind?, genre: String?) -> Unit,
    onOpenDetail: (providerId: String, titleId: String) -> Unit,
    onOpenPlayer: (providerId: String, titleId: String, seasonNumber: Int?, episodeNumber: Int?) -> Unit,
    onToggleWatchlist: (MovieTitleSummary) -> Unit,
    onToggleSampleFixtures: (Boolean) -> Unit,
    onSaveMovieBoxBaseUrl: (baseUrl: String) -> Unit = {},
    onSearchQueryChange: (String) -> Unit = {},
    onSearchFocusChange: (Boolean) -> Unit = {},
    onSubmitSearch: (String?) -> Unit = {},
    onClearSearch: () -> Unit = {},
    onClearSearchHistory: () -> Unit = {},
    onSelectKind: (MediaKind?) -> Unit = {},
    onSelectGenre: (String) -> Unit = {},
    onSelectCountry: (String) -> Unit = {},
    onSelectShortcut: (MoviesDiscoveryShortcut) -> Unit = {},
    onSelectSort: (CatalogueSort) -> Unit = {},
    onResetFilters: () -> Unit = {},
    onLoadMoreFiltered: () -> Unit = {},
    onOpenCatalogueWithSort: (kind: MediaKind?, genre: String?, sort: CatalogueSort?, country: String?) -> Unit = { k, g, _, _ ->
        onOpenCatalogue(k, g)
    },
    onSelectLanguage: (String) -> Unit = {},
    onSelectYear: (String) -> Unit = {},
    onSelectRuntimeBucket: (RuntimeBucket) -> Unit = {},
    onRerollSurprise: (MediaKind?) -> Unit = {},
    onMarkWatched: (MovieTitleSummary) -> Unit = {},
    onMarkUnwatched: (MovieTitleSummary) -> Unit = {},
    onHideTitle: (MovieTitleSummary) -> Unit = {},
    onAddToCollection: (MovieTitleSummary, Long) -> Unit = { _, _ -> },
    onCreateAndAddToCollection: (MovieTitleSummary, String) -> Unit = { _, _ -> },
    observeMemberCollectionIds: ((MovieTitleSummary) -> kotlinx.coroutines.flow.Flow<Set<Long>>)? = null,
    onToggleCollectionMembership: ((MovieTitleSummary, Long, Boolean) -> Unit)? = null,
    onRestartContinueWatching: (WatchHistoryItem) -> Unit = {},
    onRemoveContinueWatching: (WatchHistoryItem) -> Unit = {},
    onMarkContinueWatchingWatched: (WatchHistoryItem) -> Unit = {},
    onRemoveRecentlyViewed: (MovieTitleSummary) -> Unit = {},
    onOpenCollection: (collectionId: Long, collectionName: String) -> Unit = { _, _ -> },
    onOpenWatchlist: () -> Unit = {},
    onClearActionFeedback: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onMenuClick: (() -> Unit)? = null,
    bottomPaddingDp: Int = 96,
    showHeader: Boolean = true,
    remoteConfig: com.laterbox.app.remoteconfig.RemoteConfigSnapshot = com.laterbox.app.remoteconfig.RemoteConfigSnapshot.default(),
    recommendationsEnabled: Boolean = true,
    dismissedAnnouncementIds: Set<String> = emptySet(),
    onRemoteAction: (String) -> Unit = {},
    onDismissRemoteAnnouncement: (String) -> Unit = {},
    onRecordCardExposure: (String) -> Unit = {},
    onRecordRecommendationClick: (MovieTitleSummary, String) -> Unit = { _, _ -> },
    onSetTitleReaction: (MovieTitleSummary, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit = { _, _ -> },
    onSetHistoryTitleReaction: (WatchHistoryItem, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit = { _, _ -> },
    onDismissCloudPersonalizationBanner: () -> Unit = {},
    onOpenPersonalizationPrivacySettings: () -> Unit = {},
    onOptOutCloudPersonalization: () -> Unit = {},
    continueWatchingStateFlow: StateFlow<ContinueWatchingSectionState>? = null,
    heroCarouselStateFlow: StateFlow<HeroCarouselSectionState>? = null,
    catalogueRowsStateFlow: StateFlow<CatalogueRowsSectionState>? = null,
    homeListState: LazyListState = rememberLazyListState(),
    filteredListState: LazyListState = rememberLazyListState(),
    scrollToTopSignal: Flow<Unit> = emptyFlow(),
    onRetryFiltered: () -> Unit = onRefresh,
    onRetryFilteredNextPage: () -> Unit = onLoadMoreFiltered,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val effectiveBottomPadding = maxOf(bottomPaddingDp.dp, LaterboxTheme.bottomChromePadding + 16.dp)
    val moviesContext = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(scrollToTopSignal) {
        scrollToTopSignal.collect {
            homeListState.animateScrollToItem(0)
        }
    }
    var collectionPickerTarget by remember { mutableStateOf<MovieTitleSummary?>(null) }
    var shareSheetTarget by remember { mutableStateOf<MovieTitleSummary?>(null) }

    shareSheetTarget?.let { target ->
        com.laterbox.app.media.share.LaterboxTitleShareBottomSheet(
            item = target,
            onDismiss = { shareSheetTarget = null }
        )
    }

    collectionPickerTarget?.let { target ->
        val memberIds by (observeMemberCollectionIds?.invoke(target) ?: remember { emptyFlow() })
            .collectAsState(initial = emptySet())
        MovieCollectionPickerBottomSheet(
            title = target.title,
            collections = uiState.collections,
            memberCollectionIds = memberIds,
            onSelectCollection = { colId ->
                val toggle = onToggleCollectionMembership
                if (toggle != null) {
                    toggle(target, colId, colId in memberIds)
                } else {
                    onAddToCollection(target, colId)
                    collectionPickerTarget = null
                }
            },
            onCreateAndAddCollection = { name ->
                onCreateAndAddToCollection(target, name)
            },
            onDismiss = { collectionPickerTarget = null }
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("movies_home_screen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
        if (showHeader) {
            LaterboxTabHeader(
                title = "Movies & TV",
                subtitle = if (uiState.useSampleFixturesOnly) {
                    "Offline sample cinema mode"
                } else {
                    "Discover movies & TV series"
                },
                onMenuClick = onMenuClick,
                menuButtonTestTag = "movies_menu_button"
            ) {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Search,
                    contentDescription = "Search movies and TV",
                    onClick = {
                        val genreArg = uiState.selectedGenre.takeUnless { it == "All" }
                        onOpenCatalogue(uiState.selectedKind, genreArg)
                    },
                    modifier = Modifier.testTag("movies_search_button")
                )
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Settings,
                    contentDescription = "Settings",
                    onClick = onSettingsClick,
                    modifier = Modifier.testTag("movies_settings_button")
                )
            }
        }

        if (uiState.isRefreshing) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = colors.accentPrimary,
                trackColor = colors.surfaceSecondary
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxSize()) {
                val catalogueState by (catalogueRowsStateFlow?.collectAsStateWithLifecycle()
                    ?: remember(
                        uiState.isCatalogueRowsLoading,
                        uiState.isLoading,
                        uiState.feed,
                        uiState.topRatedRail,
                        uiState.recentlyAddedRail,
                        uiState.personalizedSections,
                        uiState.becauseYouWatchedGroups,
                        uiState.personalizedForYouRail,
                        uiState.surprisePick,
                        uiState.isPersonalizationActive,
                        uiState.errorMessage
                    ) {
                        mutableStateOf(
                            CatalogueRowsSectionState(
                                isLoading = uiState.isCatalogueRowsLoading || (uiState.isLoading && uiState.feed == null),
                                feed = uiState.feed,
                                topRatedRail = uiState.topRatedRail,
                                recentlyAddedRail = uiState.recentlyAddedRail,
                                personalizedSections = uiState.personalizedSections,
                                becauseYouWatchedGroups = uiState.becauseYouWatchedGroups,
                                personalizedForYouRail = uiState.personalizedForYouRail,
                                surprisePick = uiState.surprisePick,
                                isPersonalizationActive = uiState.isPersonalizationActive,
                                errorMessage = uiState.errorMessage
                            )
                        )
                    })
                val heroState by (heroCarouselStateFlow?.collectAsStateWithLifecycle()
                    ?: remember(uiState.isHeroCarouselLoading, uiState.isLoading, uiState.feed, uiState.errorMessage) {
                        mutableStateOf(
                            HeroCarouselSectionState(
                                isLoading = uiState.isHeroCarouselLoading || (uiState.isLoading && uiState.feed == null),
                                banners = uiState.feed?.featuredBanners.orEmpty(),
                                errorMessage = uiState.errorMessage
                            )
                        )
                    })
                val continueWatchingState by (continueWatchingStateFlow?.collectAsStateWithLifecycle()
                    ?: remember(uiState.isContinueWatchingLoading, uiState.continueWatching) {
                        mutableStateOf(
                            ContinueWatchingSectionState(
                                isLoading = uiState.isContinueWatchingLoading,
                                items = uiState.continueWatching
                            )
                        )
                    })

                val feed = catalogueState.feed ?: uiState.feed
                val effectiveErrorMessage = catalogueState.errorMessage ?: uiState.errorMessage
                val initialLoadFailedState = uiState.feedSessionState as? WatchFeedSessionState.InitialLoadFailed
                val showLocalOnlyFreshLoadFallback = !uiState.isFilteredMode &&
                    feed == null && (
                        initialLoadFailedState != null || (
                            effectiveErrorMessage != null &&
                                !heroState.isLoading &&
                                !catalogueState.isLoading
                            )
                        )

                when {
                    showLocalOnlyFreshLoadFallback -> {
                        val isRetryingFreshLoad = initialLoadFailedState?.isRetrying == true
                        val offlineLookup = remember(uiState.offlineMatches) {
                            OfflineMediaLookup.from(uiState.offlineMatches)
                        }
                        val topChromePadding = com.laterbox.app.ui.components.LocalLaterboxTopChromePadding.current
                        LazyColumn(
                            state = homeListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("movies_fresh_load_fallback_list"),
                            contentPadding = PaddingValues(
                                top = topChromePadding + 12.dp,
                                bottom = effectiveBottomPadding
                            ),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            if (continueWatchingState.items.isNotEmpty()) {
                                item(key = "local_fallback_continue_watching") {
                                    MoviesContinueWatchingSection(
                                        continueWatchingStateFlow = continueWatchingStateFlow,
                                        fallbackState = continueWatchingState,
                                        customTitle = "Continue Watching",
                                        maxItems = 12,
                                        offlineLookup = offlineLookup,
                                        onOpenPlayer = onOpenPlayer,
                                        onOpenDetail = onOpenDetail,
                                        onRestartContinueWatching = onRestartContinueWatching,
                                        onMarkContinueWatchingWatched = onMarkContinueWatchingWatched,
                                        onRemoveContinueWatching = onRemoveContinueWatching,
                                        reactionForHistory = uiState::reactionForHistory,
                                        onSetHistoryTitleReaction = onSetHistoryTitleReaction
                                    )
                                }
                            }
                            if (uiState.watchlist.isNotEmpty()) {
                                item(key = "local_fallback_watchlist") {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.testTag("movies_home_watchlist_rail")
                                    ) {
                                        SectionHeaderRow(
                                            title = "My Watchlist",
                                            subtitle = "${uiState.watchlist.size} saved titles",
                                            onSeeAll = onOpenWatchlist
                                        )
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            items(
                                                items = uiState.watchlist.distinctBy { it.compositeId }.take(12),
                                                key = { "fallback_wl_${it.compositeId}" },
                                                contentType = { "movie_card" }
                                            ) { item ->
                                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                MoviePosterCard(
                                                    item = item,
                                                    onClick = { onOpenDetail(item.providerId, item.id) },
                                                    offlineAvailability = offlineAvail,
                                                    isInWatchlist = true,
                                                    onToggleWatchlist = onToggleWatchlist,
                                                    onAddToCollection = { collectionPickerTarget = it },
                                                    isWatched = uiState.isTitleCompleted(item),
                                                    onMarkWatched = onMarkWatched,
                                                    onMarkUnwatched = onMarkUnwatched,
                                                    onHideTitle = onHideTitle,
                                                    onShareTitle = { shareSheetTarget = it },
                                                    titleReaction = uiState.reactionFor(item),
                                                    onSetTitleReaction = onSetTitleReaction
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            item(key = "local_fallback_error_card") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = colors.surfacePrimary,
                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("movies_fresh_load_error_card")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(22.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Movies),
                                                contentDescription = null,
                                                modifier = Modifier.size(34.dp),
                                                tint = colors.accentPrimary
                                            )
                                            Text(
                                                text = "Couldn't load your Watch feed",
                                                style = typography.titleLarge,
                                                color = colors.textPrimary,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                            )
                                            Text(
                                                text = "Your recommendations couldn't be loaded right now. Check your connection and try again.",
                                                style = typography.bodySecondary,
                                                color = colors.textSecondary,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                                    text = if (isRetryingFreshLoad) "Retrying…" else "Retry",
                                                    enabled = !isRetryingFreshLoad,
                                                    onClick = onRefresh,
                                                    modifier = Modifier.testTag("movies_retry_button")
                                                )
                                                if (BuildConfig.DEBUG) {
                                                    com.laterbox.app.ui.components.LaterboxSecondaryButton(
                                                        text = "Fixtures",
                                                        onClick = { onToggleSampleFixtures(true) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val watchlistIds = remember(uiState.watchlist) {
                            uiState.watchlist.map { it.compositeId }.toSet()
                        }
                        val offlineLookup = remember(uiState.offlineMatches) {
                            OfflineMediaLookup.from(uiState.offlineMatches)
                        }
                        // Curated Discovery Feed (renders progressively per section)
                            val visibleTopRated by remember(catalogueState.topRatedRail, uiState.hiddenMediaKeys) {
                                derivedStateOf {
                                    catalogueState.topRatedRail.filterNot { it.stableMediaKey in uiState.hiddenMediaKeys }
                                }
                            }
                            val visibleRecentlyAdded by remember(catalogueState.recentlyAddedRail, uiState.hiddenMediaKeys) {
                                derivedStateOf {
                                    catalogueState.recentlyAddedRail.filterNot { it.stableMediaKey in uiState.hiddenMediaKeys }
                                }
                            }
                            val sourceSections = catalogueState.personalizedSections.ifEmpty { feed?.sections.orEmpty() }
                            val visibleSections by remember(sourceSections, uiState.hiddenMediaKeys) {
                                derivedStateOf {
                                    sourceSections.mapNotNull { section ->
                                        val filtered = section.items.filterNot { it.stableMediaKey in uiState.hiddenMediaKeys }
                                        if (filtered.isEmpty()) null else section to filtered
                                    }
                                }
                            }

                            val visibleNewEpisodes by remember(catalogueState.newEpisodesRail, uiState.hiddenMediaKeys) {
                                derivedStateOf {
                                    catalogueState.newEpisodesRail.filterNot { it.stableMediaKey in uiState.hiddenMediaKeys }
                                }
                            }
                            val visibleDiscoveries by remember(catalogueState.recommendedDiscoveriesRail, uiState.hiddenMediaKeys) {
                                derivedStateOf {
                                    catalogueState.recommendedDiscoveriesRail.filterNot { it.stableMediaKey in uiState.hiddenMediaKeys }
                                }
                            }
                            val visiblePopularInInterests by remember(catalogueState.popularInInterestsRail, uiState.hiddenMediaKeys) {
                                derivedStateOf {
                                    catalogueState.popularInInterestsRail.filterNot { it.stableMediaKey in uiState.hiddenMediaKeys }
                                }
                            }

                            val baseRenderSlots = remember(remoteConfig, recommendationsEnabled) {
                                com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.buildMoviesHomeSlots(
                                    snapshot = remoteConfig,
                                    recommendationsEnabled = recommendationsEnabled
                                )
                            }
                            val renderSlots = remember(baseRenderSlots, catalogueState.homepagePlan) {
                                com.laterbox.app.movies.domain.engine.HomepageComposer.mergeSlotsWithPlan(
                                    remoteSlots = baseRenderSlots,
                                    plan = catalogueState.homepagePlan
                                )
                            }

                            val dedupedFeed = remember(
                                renderSlots,
                                heroState.banners,
                                continueWatchingState.items,
                                uiState.watchlist,
                                visibleNewEpisodes,
                                catalogueState.personalizedForYouRail,
                                catalogueState.becauseYouWatchedGroups,
                                visibleDiscoveries,
                                visiblePopularInInterests,
                                catalogueState.surprisePick,
                                visibleRecentlyAdded,
                                visibleTopRated,
                                visibleSections,
                                recommendationsEnabled,
                                catalogueState.isPersonalizationActive
                            ) {
                                com.laterbox.app.movies.domain.engine.WatchFeedDeduplicator.deduplicate(
                                    renderSlots = renderSlots,
                                    heroBanners = heroState.banners,
                                    continueWatching = continueWatchingState.items,
                                    watchlist = uiState.watchlist,
                                    newEpisodes = visibleNewEpisodes,
                                    personalizedForYou = catalogueState.personalizedForYouRail,
                                    becauseYouWatchedGroups = catalogueState.becauseYouWatchedGroups,
                                    recommendedDiscoveries = visibleDiscoveries,
                                    popularInInterests = visiblePopularInInterests,
                                    surprisePick = catalogueState.surprisePick,
                                    recentlyAdded = visibleRecentlyAdded,
                                    topRated = visibleTopRated,
                                    discoverySections = visibleSections,
                                    recommendationsEnabled = recommendationsEnabled,
                                    isPersonalizationActive = catalogueState.isPersonalizationActive
                                )
                            }
                            val distinctDiscoverySections = remember(dedupedFeed.discoverySections) {
                                dedupedFeed.discoverySections.distinctBy { (section, _) -> section.id }
                            }

                            val hasCatalogueContent = dedupedFeed.recentlyAdded.isNotEmpty() ||
                                dedupedFeed.topRated.isNotEmpty() ||
                                dedupedFeed.discoverySections.isNotEmpty() ||
                                dedupedFeed.newEpisodes.isNotEmpty() ||
                                dedupedFeed.recommendedDiscoveries.isNotEmpty() ||
                                dedupedFeed.popularInInterests.isNotEmpty() ||
                                (catalogueState.isPersonalizationActive && dedupedFeed.personalizedForYou.isNotEmpty()) ||
                                dedupedFeed.becauseYouWatchedGroups.any { it.items.isNotEmpty() } ||
                                dedupedFeed.surprisePick != null

                            val toastController = com.laterbox.app.ui.components.LocalLaterboxToastController.current
                            LaunchedEffect(
                                feed != null,
                                uiState.cloudPersonalizationConsent,
                                uiState.cloudPersonalizationBannerDismissed
                            ) {
                                if (feed != null &&
                                    uiState.cloudPersonalizationConsent &&
                                    !uiState.cloudPersonalizationBannerDismissed
                                ) {
                                    onDismissCloudPersonalizationBanner()
                                    val openSettings = toastController?.showAndAwaitAction(
                                        message = "Watch discovery uses Cloud Personalization.",
                                        variant = com.laterbox.app.ui.components.LaterboxToastVariant.NEUTRAL,
                                        actionLabel = "Settings"
                                    ) == true
                                    if (openSettings) {
                                        onOpenPersonalizationPrivacySettings()
                                    }
                                }
                            }

                            val discoverQuickFilters = remember {
                                listOf(
                                    MoviesDiscoveryShortcut.MOVIES,
                                    MoviesDiscoveryShortcut.TV_SERIES,
                                    MoviesDiscoveryShortcut.SHORT_DRAMAS,
                                    MoviesDiscoveryShortcut.TOP_RATED,
                                    MoviesDiscoveryShortcut.ANIME,
                                    MoviesDiscoveryShortcut.K_DRAMA
                                )
                            }
                            val visibleFilteredItems by remember(uiState.filteredItems, uiState.hiddenMediaKeys) {
                                derivedStateOf {
                                    uiState.filteredItems.filterNot { it.stableMediaKey in uiState.hiddenMediaKeys }
                                }
                            }

                            val topChromePadding = com.laterbox.app.ui.components.LocalLaterboxTopChromePadding.current
                            LazyColumn(
                                state = homeListState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("movies_home_list"),
                                contentPadding = PaddingValues(top = topChromePadding + 4.dp, bottom = effectiveBottomPadding),
                                verticalArrangement = Arrangement.spacedBy(20.dp)
                            ) {
                                val heroSlot = renderSlots.firstOrNull {
                                    it.kind == com.laterbox.app.remoteconfig.MoviesHomeSlotKind.HERO_CAROUSEL
                                }
                                val heroSlides = heroSlot?.component?.slides.orEmpty()
                                if (heroSlides.any { it.enabled } || heroState.isLoading || heroState.banners.isNotEmpty()) {
                                    item(key = "hero_carousel") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 10.dp)
                                                .testTag("movies_hero_carousel_container")
                                        ) {
                                            MoviesHeroCarouselSection(
                                                heroCarouselStateFlow = heroCarouselStateFlow,
                                                fallbackState = heroState,
                                                hiddenMediaKeys = uiState.hiddenMediaKeys,
                                                watchlistIds = watchlistIds,
                                                offlineLookup = offlineLookup,
                                                heroSlides = heroSlides,
                                                maxItems = heroSlot?.maxItems ?: 6,
                                                autoAdvanceIntervalMs = (heroSlot?.component?.autoAdvanceMs?.toLong() ?: 6_000L),
                                                onOpenDetail = onOpenDetail,
                                                onOpenPlayer = onOpenPlayer,
                                                onToggleWatchlist = onToggleWatchlist,
                                                onRemoteAction = onRemoteAction
                                            )
                                        }
                                    }
                                }

                                // Inbox-style slightly rounded rectangular inline feed filters
                                item(key = "discover_browse_shortcuts") {
                                    LazyRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("movies_discover_browse_shortcuts"),
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        items(
                                            items = discoverQuickFilters,
                                            key = { "shortcut_${it.id}" }
                                        ) { shortcut ->
                                            val isSelected = uiState.activeShortcut == shortcut
                                            Surface(
                                                onClick = { onSelectShortcut(shortcut) },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isSelected) colors.accentPrimary else colors.surfacePrimary,
                                                border = if (isSelected) null else BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier
                                                    .heightIn(min = 38.dp)
                                                    .testTag("discover_shortcut_${shortcut.id}")
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = shortcut.label,
                                                        style = typography.uiLabel.copy(
                                                            fontSize = 13.sp,
                                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                                        ),
                                                        color = if (isSelected) colors.onAccentPrimary else colors.textPrimary,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (uiState.isFilteredMode) {
                                    when {
                                        uiState.isLoadingFiltered && visibleFilteredItems.isEmpty() -> {
                                            item(key = "discover_filtered_loading") {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 40.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    CircularProgressIndicator(color = colors.accentPrimary)
                                                }
                                            }
                                        }
                                        uiState.filteredError != null && visibleFilteredItems.isEmpty() -> {
                                            item(key = "discover_filtered_error") {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 24.dp, vertical = 28.dp)
                                                        .testTag("discover_filtered_error"),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    Text(
                                                        text = uiState.filteredError,
                                                        style = typography.bodySecondary,
                                                        color = colors.textSecondary,
                                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                    )
                                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                        com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                                            text = if (uiState.isLoadingFiltered) "Retrying…" else "Retry",
                                                            enabled = !uiState.isLoadingFiltered,
                                                            onClick = onRetryFiltered,
                                                            modifier = Modifier.testTag("discover_filtered_retry_button")
                                                        )
                                                        com.laterbox.app.ui.components.LaterboxSecondaryButton(
                                                            text = "Clear Filter",
                                                            onClick = onResetFilters
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        visibleFilteredItems.isEmpty() -> {
                                            item(key = "discover_filtered_empty") {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 24.dp, vertical = 28.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Text(
                                                        text = "No matching titles found.",
                                                        style = typography.bodySecondary,
                                                        color = colors.textSecondary
                                                    )
                                                    com.laterbox.app.ui.components.LaterboxSecondaryButton(
                                                        text = "Clear Filter",
                                                        onClick = onResetFilters
                                                    )
                                                }
                                            }
                                        }
                                        else -> {
                                            val rows = visibleFilteredItems.chunked(3)
                                            items(
                                                items = rows.indices.toList(),
                                                key = { rowIdx -> "discover_filtered_row_$rowIdx" }
                                            ) { rowIdx ->
                                                val rowItems = rows[rowIdx]
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 16.dp)
                                                        .testTag("discover_filtered_grid_row_$rowIdx"),
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    rowItems.forEach { item ->
                                                        Box(modifier = Modifier.weight(1f)) {
                                                            MoviePosterCard(
                                                                item = item,
                                                                onClick = { onOpenDetail(item.providerId, item.id) },
                                                                modifier = Modifier.fillMaxWidth(),
                                                                offlineAvailability = offlineLookup.availabilityForTitle(item),
                                                                isInWatchlist = item.compositeId in watchlistIds,
                                                                isWatched = uiState.isTitleCompleted(item),
                                                                onToggleWatchlist = onToggleWatchlist,
                                                                onMarkWatched = onMarkWatched,
                                                                onMarkUnwatched = onMarkUnwatched,
                                                                onHideTitle = onHideTitle,
                                                                titleReaction = uiState.reactionFor(item),
                                                                onSetTitleReaction = onSetTitleReaction
                                                            )
                                                        }
                                                    }
                                                    repeat(3 - rowItems.size) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                            if (uiState.filteredHasMore || uiState.filteredPaginationError != null) {
                                                item(key = "discover_filtered_load_more") {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 16.dp, vertical = 4.dp),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        when {
                                                            uiState.isLoadingMoreFiltered -> {
                                                                CircularProgressIndicator(
                                                                    modifier = Modifier
                                                                        .size(24.dp)
                                                                        .testTag("discover_filtered_loading_more"),
                                                                    color = colors.accentPrimary,
                                                                    strokeWidth = 2.dp
                                                                )
                                                            }
                                                            uiState.filteredPaginationError != null -> {
                                                                Surface(
                                                                    shape = RoundedCornerShape(12.dp),
                                                                    color = colors.surfacePrimary,
                                                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                                                    modifier = Modifier
                                                                        .fillMaxWidth()
                                                                        .testTag("discover_filtered_pagination_error")
                                                                ) {
                                                                    Row(
                                                                        modifier = Modifier
                                                                            .fillMaxWidth()
                                                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                                        verticalAlignment = Alignment.CenterVertically
                                                                    ) {
                                                                        Text(
                                                                            text = uiState.filteredPaginationError,
                                                                            style = typography.metaText,
                                                                            color = colors.textSecondary,
                                                                            modifier = Modifier.weight(1f)
                                                                        )
                                                                        TextButton(
                                                                            onClick = onRetryFilteredNextPage,
                                                                            modifier = Modifier.testTag("discover_filtered_pagination_retry_button")
                                                                        ) {
                                                                            Text("Retry", color = colors.accentPrimary)
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                            else -> {
                                                                com.laterbox.app.ui.components.LaterboxSecondaryButton(
                                                                    text = "Load More",
                                                                    onClick = onLoadMoreFiltered,
                                                                    modifier = Modifier
                                                                        .fillMaxWidth()
                                                                        .testTag("discover_filtered_load_more_button")
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    // Continue Watching immediately below hero carousel & quick-filter strip
                                    if (continueWatchingState.items.isNotEmpty() || continueWatchingState.isLoading) {
                                        item(key = "continue_watching_rail") {
                                            MoviesContinueWatchingSection(
                                                continueWatchingStateFlow = continueWatchingStateFlow,
                                                fallbackState = continueWatchingState,
                                                customTitle = "Continue Watching",
                                                maxItems = 12,
                                                offlineLookup = offlineLookup,
                                                onOpenPlayer = onOpenPlayer,
                                                onOpenDetail = onOpenDetail,
                                                onRestartContinueWatching = onRestartContinueWatching,
                                                onMarkContinueWatchingWatched = onMarkContinueWatchingWatched,
                                                onRemoveContinueWatching = onRemoveContinueWatching,
                                                reactionForHistory = uiState::reactionForHistory,
                                                onSetHistoryTitleReaction = onSetHistoryTitleReaction
                                            )
                                        }
                                    }

                                    var catalogueFallbackEmitted = false
                                    var bywRailEmitted = false

                                    // Server-driven allowlisted UI components & ordered rails
                                    renderSlots.forEach { slot ->
                                        when (slot.kind) {
                                            com.laterbox.app.remoteconfig.MoviesHomeSlotKind.ANNOUNCEMENT_BANNER -> Unit
                                            com.laterbox.app.remoteconfig.MoviesHomeSlotKind.HERO_CAROUSEL -> Unit

                                            com.laterbox.app.remoteconfig.MoviesHomeSlotKind.FEATURED_CALLOUT_CARD -> {
                                                val comp = slot.component ?: return@forEach
                                                item(key = slot.key) {
                                                    com.laterbox.app.remoteconfig.RemoteFeaturedCalloutCard(
                                                        component = comp,
                                                        onActionClick = onRemoteAction,
                                                        modifier = Modifier.padding(horizontal = 16.dp)
                                                    )
                                                }
                                            }

                                            com.laterbox.app.remoteconfig.MoviesHomeSlotKind.CONTENT_RAIL -> when (slot.railId) {
                                                "continue_watching" -> Unit

                                            "watchlist" -> if (uiState.watchlist.isNotEmpty()) {
                                                item(key = "watchlist_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_watchlist_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "Your Watchlist" },
                                                            subtitle = "${uiState.watchlist.size} saved titles",
                                                            onSeeAll = onOpenWatchlist
                                                        )
                                                        val dedupedWatchlist = remember(uiState.watchlist, slot.maxItems) {
                                                            uiState.watchlist.distinctBy { it.compositeId }.take(slot.maxItems)
                                                        }
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(dedupedWatchlist, key = { "wl_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                                                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                MoviePosterCard(
                                                                    item = item,
                                                                    onClick = { onOpenDetail(item.providerId, item.id) },
                                                                    offlineAvailability = offlineAvail,
                                                                    isInWatchlist = true,
                                                                    onToggleWatchlist = onToggleWatchlist,
                                                                    onAddToCollection = { collectionPickerTarget = it },
                                                                    isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                    onHideTitle = onHideTitle,
                                                                    onShareTitle = { shareSheetTarget = it },
                                                                    titleReaction = uiState.reactionFor(item),
                                                                    onSetTitleReaction = onSetTitleReaction
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            // Recently Viewed is intentionally hidden from the Movies & TV main feed;
                                            // the full tab and history remain preserved in Viewing History.
                                            "recently_viewed" -> Unit

                                            "new_episodes" -> if (dedupedFeed.newEpisodes.isNotEmpty()) {
                                                item(key = "new_episodes_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_new_episodes_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "New Episodes For You" },
                                                            subtitle = null,
                                                            onSeeAll = null
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(dedupedFeed.newEpisodes, key = { "ne_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                                                                androidx.compose.runtime.LaunchedEffect(item.stableMediaKey) {
                                                                    onRecordCardExposure(item.stableMediaKey)
                                                                }
                                                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                MoviePosterCard(
                                                                    item = item,
                                                                    onClick = {
                                                                        onRecordRecommendationClick(item, "new_episodes")
                                                                        onOpenDetail(item.providerId, item.id)
                                                                    },
                                                                    offlineAvailability = offlineAvail,
                                                                    isInWatchlist = item.compositeId in watchlistIds,
                                                                    onToggleWatchlist = onToggleWatchlist,
                                                                    onAddToCollection = { collectionPickerTarget = it },
                                                                    isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                    onHideTitle = onHideTitle,
                                                                    onShareTitle = { shareSheetTarget = it },
                                                                    titleReaction = uiState.reactionFor(item),
                                                                    onSetTitleReaction = onSetTitleReaction
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            "picked_for_you" -> if (recommendationsEnabled && catalogueState.isPersonalizationActive && dedupedFeed.personalizedForYou.isNotEmpty()) {
                                                item(key = "personalized_for_you_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_for_you_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "Picked For You" },
                                                            subtitle = null,
                                                            onSeeAll = null
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(
                                                                dedupedFeed.personalizedForYou,
                                                                key = { "fy_${it.item.compositeId}" },
                                                                contentType = { "movie_card" }
                                                            ) { rec ->
                                                                val item = rec.item
                                                                androidx.compose.runtime.LaunchedEffect(item.stableMediaKey) {
                                                                    onRecordCardExposure(item.stableMediaKey)
                                                                }
                                                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                MoviePosterCard(
                                                                    item = item,
                                                                    onClick = {
                                                                        onRecordRecommendationClick(item, "picked_for_you")
                                                                        onOpenDetail(item.providerId, item.id)
                                                                    },
                                                                    offlineAvailability = offlineAvail,
                                                                    isInWatchlist = item.compositeId in watchlistIds,
                                                                    onToggleWatchlist = onToggleWatchlist,
                                                                    onAddToCollection = { collectionPickerTarget = it },
                                                                    isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                    onHideTitle = onHideTitle,
                                                                    onShareTitle = { shareSheetTarget = it },
                                                                    titleReaction = uiState.reactionFor(item),
                                                                    onSetTitleReaction = onSetTitleReaction
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            "because_you_watched", "because_you_enjoyed" -> if (recommendationsEnabled && !bywRailEmitted) {
                                                bywRailEmitted = true
                                                dedupedFeed.becauseYouWatchedGroups.forEachIndexed { idx, group ->
                                                    val distinctGroupItems = group.items
                                                    if (distinctGroupItems.isNotEmpty()) {
                                                        val groupKey = "byw_${group.anchorKind.wireValue}_${group.anchorTitle.trim().lowercase()}"
                                                        item(key = groupKey) {
                                                            Column(
                                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                                                modifier = Modifier.testTag("movies_home_byw_rail_$idx")
                                                            ) {
                                                                SectionHeaderRow(
                                                                    title = "Because You Watched ${group.anchorTitle}",
                                                                    subtitle = null,
                                                                    onSeeAll = null
                                                                )
                                                                LazyRow(
                                                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                                ) {
                                                                    items(distinctGroupItems, key = { "${groupKey}_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                                                                        androidx.compose.runtime.LaunchedEffect(item.stableMediaKey) {
                                                                            onRecordCardExposure(item.stableMediaKey)
                                                                        }
                                                                        val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                        MoviePosterCard(
                                                                            item = item,
                                                                            onClick = {
                                                                                onRecordRecommendationClick(item, "because_you_watched")
                                                                                onOpenDetail(item.providerId, item.id)
                                                                            },
                                                                            offlineAvailability = offlineAvail,
                                                                            isInWatchlist = item.compositeId in watchlistIds,
                                                                            onToggleWatchlist = onToggleWatchlist,
                                                                            onAddToCollection = { collectionPickerTarget = it },
                                                                            isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                            onHideTitle = onHideTitle,
                                                                            onShareTitle = { shareSheetTarget = it },
                                                                            titleReaction = uiState.reactionFor(item),
                                                                            onSetTitleReaction = onSetTitleReaction
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            "recommended_discoveries" -> if (recommendationsEnabled && dedupedFeed.recommendedDiscoveries.isNotEmpty()) {
                                                item(key = "recommended_discoveries_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_discoveries_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "Discover Something New" },
                                                            subtitle = null,
                                                            onSeeAll = null
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(dedupedFeed.recommendedDiscoveries, key = { "disc_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                                                                androidx.compose.runtime.LaunchedEffect(item.stableMediaKey) {
                                                                    onRecordCardExposure(item.stableMediaKey)
                                                                }
                                                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                MoviePosterCard(
                                                                    item = item,
                                                                    onClick = {
                                                                        onRecordRecommendationClick(item, "recommended_discoveries")
                                                                        onOpenDetail(item.providerId, item.id)
                                                                    },
                                                                    offlineAvailability = offlineAvail,
                                                                    isInWatchlist = item.compositeId in watchlistIds,
                                                                    onToggleWatchlist = onToggleWatchlist,
                                                                    onAddToCollection = { collectionPickerTarget = it },
                                                                    isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                    onHideTitle = onHideTitle,
                                                                    onShareTitle = { shareSheetTarget = it },
                                                                    titleReaction = uiState.reactionFor(item),
                                                                    onSetTitleReaction = onSetTitleReaction
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            "popular_in_your_interests" -> if (recommendationsEnabled && dedupedFeed.popularInInterests.isNotEmpty()) {
                                                item(key = "popular_in_interests_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_popular_interests_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "Trending For Your Taste" },
                                                            subtitle = null,
                                                            onSeeAll = null
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(dedupedFeed.popularInInterests, key = { "popint_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                                                                androidx.compose.runtime.LaunchedEffect(item.stableMediaKey) {
                                                                    onRecordCardExposure(item.stableMediaKey)
                                                                }
                                                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                MoviePosterCard(
                                                                    item = item,
                                                                    onClick = {
                                                                        onRecordRecommendationClick(item, "popular_in_your_interests")
                                                                        onOpenDetail(item.providerId, item.id)
                                                                    },
                                                                    offlineAvailability = offlineAvail,
                                                                    isInWatchlist = item.compositeId in watchlistIds,
                                                                    onToggleWatchlist = onToggleWatchlist,
                                                                    onAddToCollection = { collectionPickerTarget = it },
                                                                    isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                    onHideTitle = onHideTitle,
                                                                    onShareTitle = { shareSheetTarget = it },
                                                                    titleReaction = uiState.reactionFor(item),
                                                                    onSetTitleReaction = onSetTitleReaction
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            "surprise_me" -> if (recommendationsEnabled) {
                                                dedupedFeed.surprisePick?.let { surprise ->
                                                    item(key = "surprise_me_card") {
                                                        Surface(
                                                            shape = RoundedCornerShape(16.dp),
                                                            color = colors.surfacePrimary,
                                                            border = BorderStroke(0.75.dp, colors.accentPrimary.copy(alpha = 0.28f)),
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 16.dp)
                                                                .testTag("movies_home_surprise_card")
                                                        ) {
                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .clickable {
                                                                        onRecordRecommendationClick(surprise.pick, "surprise_me")
                                                                        onOpenDetail(surprise.pick.providerId, surprise.pick.id)
                                                                    }
                                                                    .padding(12.dp),
                                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .width(72.dp)
                                                                        .height(104.dp)
                                                                        .clip(RoundedCornerShape(10.dp))
                                                                        .background(colors.surfaceSecondary),
                                                                    contentAlignment = Alignment.Center
                                                                ) {
                                                                    if (!surprise.pick.posterUrl.isNullOrBlank()) {
                                                                        val surprisePosterRequest = remember(surprise.pick.posterUrl) {
                                                                            LaterboxImageRequests.posterMicro(moviesContext, surprise.pick.posterUrl)
                                                                        }
                                                                        AsyncImage(
                                                                            model = surprisePosterRequest,
                                                                            contentDescription = surprise.pick.title,
                                                                            contentScale = ContentScale.Crop,
                                                                            modifier = Modifier.fillMaxSize()
                                                                        )
                                                                    } else {
                                                                        Icon(
                                                                            painter = painterResource(LaterboxIcons.Sparkles),
                                                                            contentDescription = null,
                                                                            tint = colors.accentPrimary
                                                                        )
                                                                    }
                                                                }
                                                                Column(
                                                                    modifier = Modifier.weight(1f),
                                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                                ) {
                                                                    Row(
                                                                        modifier = Modifier.fillMaxWidth(),
                                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                                        verticalAlignment = Alignment.CenterVertically
                                                                    ) {
                                                                        Text(
                                                                            text = "SURPRISE ME",
                                                                            style = typography.caption.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                                                            color = colors.accentPrimary
                                                                        )
                                                                        if (catalogueState.isPersonalizationActive) {
                                                                            Text(
                                                                                text = if (surprise.signalTags.isNotEmpty()) {
                                                                                    "Why this? ${surprise.signalTags.joinToString(" • ")}"
                                                                                } else {
                                                                                    "Why this?"
                                                                                },
                                                                                style = typography.caption.copy(fontSize = 10.sp, fontWeight = FontWeight.Medium),
                                                                                color = colors.textSecondary,
                                                                                maxLines = 1,
                                                                                overflow = TextOverflow.Ellipsis,
                                                                                modifier = Modifier.testTag("movies_surprise_why_badge")
                                                                            )
                                                                        }
                                                                    }
                                                                    Text(
                                                                        text = surprise.pick.title,
                                                                        style = typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                                                                        color = colors.textPrimary,
                                                                        maxLines = 2,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                    Text(
                                                                        text = surprise.rationale,
                                                                        style = typography.metaText,
                                                                        color = colors.textSecondary,
                                                                        maxLines = 2,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                    @OptIn(ExperimentalLayoutApi::class)
                                                                    FlowRow(
                                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                                                        modifier = Modifier.padding(top = 4.dp)
                                                                    ) {
                                                                        LaterboxPrimaryButton(
                                                                            text = "Open",
                                                                            onClick = {
                                                                                onRecordRecommendationClick(surprise.pick, "surprise_me")
                                                                                onOpenDetail(surprise.pick.providerId, surprise.pick.id)
                                                                            },
                                                                            leadingIcon = LaterboxIcons.Play,
                                                                            modifier = Modifier.testTag("movies_surprise_open")
                                                                        )
                                                                        LaterboxSecondaryButton(
                                                                            text = "Pick another",
                                                                            onClick = { onRerollSurprise(null) },
                                                                            leadingIcon = LaterboxIcons.Refresh,
                                                                            modifier = Modifier.testTag("movies_surprise_reroll")
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            "recently_added" -> if (dedupedFeed.recentlyAdded.isNotEmpty()) {
                                                item(key = "recently_added_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_recently_added_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "Recently Added" },
                                                            subtitle = null,
                                                            onSeeAll = { onOpenCatalogueWithSort(null, null, CatalogueSort.NEWEST, null) }
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(dedupedFeed.recentlyAdded, key = { "ra_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                                                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                MoviePosterCard(
                                                                    item = item,
                                                                    onClick = { onOpenDetail(item.providerId, item.id) },
                                                                    offlineAvailability = offlineAvail,
                                                                    isInWatchlist = item.compositeId in watchlistIds,
                                                                    onToggleWatchlist = onToggleWatchlist,
                                                                    onAddToCollection = { collectionPickerTarget = it },
                                                                    isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                    onHideTitle = onHideTitle,
                                                                    onShareTitle = { shareSheetTarget = it },
                                                                    titleReaction = uiState.reactionFor(item),
                                                                    onSetTitleReaction = onSetTitleReaction
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            } else if (!catalogueFallbackEmitted && catalogueState.isLoading && !hasCatalogueContent) {
                                                catalogueFallbackEmitted = true
                                                item(key = "catalogue_loading_skeleton") {
                                                    Box(modifier = Modifier.testTag("movies_loading_skeleton")) {
                                                        CatalogueRailsSkeleton(
                                                            railCount = 2,
                                                            modifier = Modifier.testTag("movies_catalogue_skeleton")
                                                        )
                                                    }
                                                }
                                            }

                                            "top_rated" -> if (dedupedFeed.topRated.isNotEmpty()) {
                                                item(key = "top_rated_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_top_rated_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "Top Rated" },
                                                            subtitle = null,
                                                            onSeeAll = { onOpenCatalogueWithSort(null, null, CatalogueSort.TOP_RATED, null) }
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(dedupedFeed.topRated, key = { "tr_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                                                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                MoviePosterCard(
                                                                    item = item,
                                                                    onClick = { onOpenDetail(item.providerId, item.id) },
                                                                    offlineAvailability = offlineAvail,
                                                                    isInWatchlist = item.compositeId in watchlistIds,
                                                                    onToggleWatchlist = onToggleWatchlist,
                                                                    onAddToCollection = { collectionPickerTarget = it },
                                                                    isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                    onHideTitle = onHideTitle,
                                                                    onShareTitle = { shareSheetTarget = it },
                                                                    titleReaction = uiState.reactionFor(item),
                                                                    onSetTitleReaction = onSetTitleReaction
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            } else if (!catalogueFallbackEmitted && catalogueState.isLoading && !hasCatalogueContent) {
                                                catalogueFallbackEmitted = true
                                                item(key = "catalogue_loading_skeleton") {
                                                    Box(modifier = Modifier.testTag("movies_loading_skeleton")) {
                                                        CatalogueRailsSkeleton(
                                                            railCount = 2,
                                                            modifier = Modifier.testTag("movies_catalogue_skeleton")
                                                        )
                                                    }
                                                }
                                            }

                                            "discovery_sections" -> {
                                                if (distinctDiscoverySections.isNotEmpty()) {
                                                    items(distinctDiscoverySections, key = { (section, _) -> section.id }, contentType = { "browse_section" }) { (section, sectionItems) ->
                                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                            val sectionRouteParams = remember(section.id, section.title, sectionItems) {
                                                                val sectionTitleLower = section.title.lowercase(java.util.Locale.ROOT)
                                                                val sectionIdLower = section.id.lowercase(java.util.Locale.ROOT)
                                                                val distinctKinds = sectionItems.map { it.kind }.distinct()
                                                                val kind = when {
                                                                    sectionTitleLower.contains("k-drama") || sectionTitleLower.contains("kdrama") -> MediaKind.TV_SERIES
                                                                    distinctKinds.size == 1 -> distinctKinds.first()
                                                                    else -> sectionItems.firstOrNull()?.kind
                                                                }
                                                                val genre = com.laterbox.app.movies.data.provider.MovieBoxProvider.DEFAULT_GENRES
                                                                    .firstOrNull { g ->
                                                                        g != "All" && (
                                                                            sectionTitleLower.contains(g.lowercase(java.util.Locale.ROOT)) ||
                                                                                sectionIdLower.contains(g.lowercase(java.util.Locale.ROOT))
                                                                            )
                                                                    }
                                                                    ?: when {
                                                                        sectionTitleLower.contains("sci fi") || sectionTitleLower.contains("science fiction") -> "Sci-Fi"
                                                                        sectionTitleLower.contains("romantic") -> "Romance"
                                                                        sectionTitleLower.contains("animated") || sectionTitleLower.contains("anime") || sectionIdLower.contains("anime") -> "Animation"
                                                                        else -> null
                                                                    }
                                                                val country = com.laterbox.app.movies.data.provider.MovieBoxProvider.VERIFIED_COUNTRIES
                                                                    .firstOrNull { c ->
                                                                        sectionTitleLower.contains(c.lowercase(java.util.Locale.ROOT)) ||
                                                                            sectionIdLower.contains(c.lowercase(java.util.Locale.ROOT))
                                                                    }
                                                                    ?: when {
                                                                        sectionTitleLower.contains("k-drama") || sectionTitleLower.contains("kdrama") || sectionTitleLower.contains("korean") -> "South Korea"
                                                                        sectionTitleLower.contains("nollywood") -> "Nigeria"
                                                                        sectionTitleLower.contains("bollywood") -> "India"
                                                                        else -> null
                                                                    }
                                                                val sort = when {
                                                                    sectionTitleLower.contains("top rated") || sectionTitleLower.contains("highest rated") -> CatalogueSort.TOP_RATED
                                                                    sectionTitleLower.contains("new release") || sectionTitleLower.contains("latest") || sectionTitleLower.contains("newest") -> CatalogueSort.NEWEST
                                                                    else -> null
                                                                }
                                                                arrayOf<Any?>(kind, genre, sort, country)
                                                            }
                                                            SectionHeaderRow(
                                                                title = section.title,
                                                                subtitle = null,
                                                                onSeeAll = {
                                                                    onOpenCatalogueWithSort(
                                                                        sectionRouteParams[0] as MediaKind?,
                                                                        sectionRouteParams[1] as String?,
                                                                        sectionRouteParams[2] as CatalogueSort?,
                                                                        sectionRouteParams[3] as String?
                                                                    )
                                                                }
                                                            )
                                                            LazyRow(
                                                                contentPadding = PaddingValues(horizontal = 16.dp),
                                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                            ) {
                                                                items(sectionItems, key = { "${section.id}_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                                                                    val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                                    MoviePosterCard(
                                                                        item = item,
                                                                        onClick = { onOpenDetail(item.providerId, item.id) },
                                                                        offlineAvailability = offlineAvail,
                                                                        isInWatchlist = item.compositeId in watchlistIds,
                                                                        onToggleWatchlist = onToggleWatchlist,
                                                                        onAddToCollection = { collectionPickerTarget = it },
                                                                        isWatched = uiState.isTitleCompleted(item),
                                                                    onMarkWatched = onMarkWatched,
                                                                    onMarkUnwatched = onMarkUnwatched,
                                                                        onHideTitle = onHideTitle,
                                                                        onShareTitle = { shareSheetTarget = it },
                                                                        titleReaction = uiState.reactionFor(item),
                                                                        onSetTitleReaction = onSetTitleReaction
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                } else if (!catalogueFallbackEmitted && catalogueState.isLoading && !hasCatalogueContent) {
                                                    catalogueFallbackEmitted = true
                                                    item(key = "catalogue_loading_skeleton") {
                                                        Box(modifier = Modifier.testTag("movies_loading_skeleton")) {
                                                            CatalogueRailsSkeleton(
                                                                railCount = 2,
                                                                modifier = Modifier.testTag("movies_catalogue_skeleton")
                                                            )
                                                        }
                                                    }
                                                } else if (!catalogueFallbackEmitted && feed == null && effectiveErrorMessage != null && !catalogueState.isLoading) {
                                                    catalogueFallbackEmitted = true
                                                    item(key = "catalogue_error_banner") {
                                                        Surface(
                                                            shape = RoundedCornerShape(16.dp),
                                                            color = colors.surfacePrimary,
                                                            border = BorderStroke(1.dp, colors.borderSubtle),
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 16.dp)
                                                        ) {
                                                            Column(
                                                                modifier = Modifier.padding(16.dp),
                                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                                            ) {
                                                                Text(
                                                                    text = "Could not load catalogue",
                                                                    style = typography.titleLarge,
                                                                    color = colors.textPrimary
                                                                )
                                                                Text(
                                                                    text = effectiveErrorMessage,
                                                                    style = typography.bodySecondary,
                                                                    color = colors.textSecondary
                                                                )
                                                                com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                                                    text = "Retry",
                                                                    onClick = onRefresh,
                                                                    modifier = Modifier.testTag("movies_retry_button")
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                    if (!catalogueFallbackEmitted && catalogueState.isLoading && !hasCatalogueContent) {
                                        item(key = "catalogue_loading_skeleton") {
                                            Box(modifier = Modifier.testTag("movies_loading_skeleton")) {
                                                CatalogueRailsSkeleton(
                                                    railCount = 2,
                                                    modifier = Modifier.testTag("movies_catalogue_skeleton")
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun MoviesHeroCarouselSection(
    heroCarouselStateFlow: StateFlow<HeroCarouselSectionState>?,
    fallbackState: HeroCarouselSectionState,
    hiddenMediaKeys: Set<String>,
    watchlistIds: Set<String>,
    offlineLookup: OfflineMediaLookup,
    heroSlides: List<com.laterbox.app.remoteconfig.RemoteHeroSlide>,
    maxItems: Int,
    autoAdvanceIntervalMs: Long,
    onOpenDetail: (String, String) -> Unit,
    onOpenPlayer: (String, String, Int?, Int?) -> Unit,
    onToggleWatchlist: (MovieTitleSummary) -> Unit,
    onRemoteAction: (String) -> Unit
) {
    val state by (heroCarouselStateFlow?.collectAsStateWithLifecycle()
        ?: remember(fallbackState) { mutableStateOf(fallbackState) })
    val enabledCustomSlides = remember(heroSlides, maxItems) {
        heroSlides.filter { it.enabled }.sortedBy { it.order }.take(maxItems.coerceAtLeast(0))
    }
    val organicCapacity = (maxItems.coerceAtLeast(0) - enabledCustomSlides.size).coerceAtLeast(0)
    val cappedBanners by remember(state.banners, hiddenMediaKeys, organicCapacity) {
        derivedStateOf {
            state.banners
                .filterNot { it.stableMediaKey in hiddenMediaKeys }
                .take(organicCapacity.coerceAtMost(10))
        }
    }
    val visibleEiHeroPicks by remember(state.eiHeroPicks, hiddenMediaKeys) {
        derivedStateOf {
            state.eiHeroPicks
                .filterNot { it.item.stableMediaKey in hiddenMediaKeys }
                .take(2)
        }
    }
    when {
        enabledCustomSlides.isNotEmpty() || cappedBanners.isNotEmpty() || visibleEiHeroPicks.isNotEmpty() -> {
            MoviesHeroCarousel(
                banners = cappedBanners,
                eiHeroPicks = visibleEiHeroPicks,
                watchlistIds = watchlistIds,
                onBannerClick = { item -> onOpenDetail(item.providerId, item.id) },
                onPlayClick = { item ->
                    val defaultSeason = if (item.kind.isEpisodic) 1 else null
                    val defaultEpisode = if (item.kind.isEpisodic) 1 else null
                    onOpenPlayer(item.providerId, item.id, defaultSeason, defaultEpisode)
                },
                onToggleWatchlist = onToggleWatchlist,
                offlineLookup = offlineLookup,
                autoAdvanceIntervalMs = autoAdvanceIntervalMs,
                customSlides = enabledCustomSlides,
                onCustomSlideAction = onRemoteAction,
            )
        }
        state.isLoading -> {
            HeroCarouselSkeleton(modifier = Modifier.testTag("movies_hero_skeleton"))
        }
    }
}

@Composable
private fun MoviesContinueWatchingSection(
    continueWatchingStateFlow: StateFlow<ContinueWatchingSectionState>?,
    fallbackState: ContinueWatchingSectionState,
    customTitle: String,
    maxItems: Int,
    offlineLookup: OfflineMediaLookup,
    onOpenPlayer: (String, String, Int?, Int?) -> Unit,
    onOpenDetail: (String, String) -> Unit,
    onRestartContinueWatching: (WatchHistoryItem) -> Unit,
    onMarkContinueWatchingWatched: (WatchHistoryItem) -> Unit,
    onRemoveContinueWatching: (WatchHistoryItem) -> Unit,
    reactionForHistory: (WatchHistoryItem) -> com.laterbox.app.data.local.entity.TitleReaction?,
    onSetHistoryTitleReaction: (WatchHistoryItem, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit
) {
    val state by (continueWatchingStateFlow?.collectAsStateWithLifecycle()
        ?: remember(fallbackState) { mutableStateOf(fallbackState) })
    val visibleItems by remember(state.items, maxItems) {
        derivedStateOf { state.items.take(maxItems) }
    }
    when {
        visibleItems.isNotEmpty() -> {
            LaterboxContinueWatchingSection(
                items = visibleItems,
                title = customTitle.ifBlank { "Continue Watching" },
                subtitle = null,
                offlineLookup = offlineLookup,
                onResume = { entry ->
                    onOpenPlayer(
                        entry.providerId,
                        entry.titleId,
                        entry.seasonNumber,
                        entry.episodeNumber
                    )
                },
                onOpenDetail = { entry -> onOpenDetail(entry.providerId, entry.titleId) },
                onRestartFromBeginning = onRestartContinueWatching,
                onMarkWatched = onMarkContinueWatchingWatched,
                onRemoveFromContinueWatching = onRemoveContinueWatching,
                reactionForHistory = reactionForHistory,
                onSetHistoryTitleReaction = onSetHistoryTitleReaction
            )
        }
        state.isLoading -> {
            ContinueWatchingSectionSkeleton(modifier = Modifier.testTag("movies_continue_watching_skeleton"))
        }
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    Surface(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        color = if (selected) colors.accentPrimary else colors.surfacePrimary,
        border = BorderStroke(
            0.75.dp,
            if (selected) colors.accentPrimary else colors.borderSubtle
        )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = LaterboxTheme.typography.uiLabel.copy(
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) colors.onAccentPrimary else colors.textPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SectionHeaderRow(
    title: String,
    subtitle: String?,
    onSeeAll: (() -> Unit)?
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.metaText,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (onSeeAll != null) {
            TextButton(onClick = onSeeAll) {
                Text(
                    text = "See all",
                    style = typography.uiLabel.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary
                )
            }
        }
    }
}

