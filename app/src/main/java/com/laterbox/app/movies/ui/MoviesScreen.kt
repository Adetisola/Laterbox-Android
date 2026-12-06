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

private val YEAR_FILTER_OPTIONS = listOf("All", "2025", "2024", "2020s", "2010s", "2000s", "Classic")
private val PRIORITY_GENRE_ORDER = listOf("Anime", "Action", "Adventure", "Biography")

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
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val effectiveBottomPadding = maxOf(bottomPaddingDp.dp, LaterboxTheme.bottomChromePadding + 16.dp)
    val focusManager = LocalFocusManager.current
    val moviesContext = androidx.compose.ui.platform.LocalContext.current

    val activeListState = if (uiState.isFilteredMode) filteredListState else homeListState

    var isFilterRowVisible by remember { mutableStateOf(true) }
    LaunchedEffect(scrollToTopSignal, uiState.isFilteredMode) {
        scrollToTopSignal.collect {
            isFilterRowVisible = true
            activeListState.animateScrollToItem(0)
        }
    }
    var showExpandedFilters by remember { mutableStateOf(false) }
    var isGenresExpanded by rememberSaveable { mutableStateOf(false) }
    var isRegionsExpanded by rememberSaveable { mutableStateOf(false) }
    var collectionPickerTarget by remember { mutableStateOf<MovieTitleSummary?>(null) }
    var shareSheetTarget by remember { mutableStateOf<MovieTitleSummary?>(null) }
    var pendingRemoveViewed by remember { mutableStateOf<MovieTitleSummary?>(null) }
    var prevIndex by remember(uiState.isFilteredMode) { mutableIntStateOf(0) }
    var prevOffset by remember(uiState.isFilteredMode) { mutableIntStateOf(0) }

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

    pendingRemoveViewed?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingRemoveViewed = null },
            containerColor = colors.surfaceElevated,
            title = {
                Text(
                    text = "Remove from Viewed",
                    style = typography.titleLarge,
                    color = colors.textPrimary
                )
            },
            text = {
                Text(
                    text = "Remove \"${target.title}\" from your Recently Viewed list? Your watch history, progress, and watchlist will not be affected.",
                    style = typography.bodySecondary,
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onRemoveRecentlyViewed(target)
                        pendingRemoveViewed = null
                    },
                    modifier = Modifier.testTag("movies_home_confirm_remove_viewed")
                ) {
                    Text("Remove", color = colors.statusDanger)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { pendingRemoveViewed = null },
                    modifier = Modifier.testTag("movies_home_cancel_remove_viewed")
                ) {
                    Text("Cancel", color = colors.textSecondary)
                }
            }
        )
    }

    LaunchedEffect(activeListState) {
        snapshotFlow {
            activeListState.firstVisibleItemIndex to activeListState.firstVisibleItemScrollOffset
        }.collect { (index, offset) ->
            when {
                index == 0 && offset < 24 -> {
                    isFilterRowVisible = true
                }
                index > prevIndex || (index == prevIndex && offset > prevOffset + 18) -> {
                    isFilterRowVisible = false
                }
                index < prevIndex || (index == prevIndex && offset < prevOffset - 18) -> {
                    isFilterRowVisible = true
                }
            }
            if (index != prevIndex || abs(offset - prevOffset) > 18) {
                prevIndex = index
                prevOffset = offset
            }
        }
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
                val showFullScreenError = !uiState.isFilteredMode &&
                    feed == null &&
                    effectiveErrorMessage != null &&
                    !heroState.isLoading &&
                    !catalogueState.isLoading &&
                    heroState.banners.isEmpty() &&
                    continueWatchingState.items.isEmpty()

                when {
                    showFullScreenError -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = colors.surfacePrimary,
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Movies),
                                        contentDescription = null,
                                        modifier = Modifier.size(36.dp),
                                        tint = colors.accentPrimary
                                    )
                                    Text(
                                        text = "Could not load catalogue",
                                        style = typography.titleLarge,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = effectiveErrorMessage.orEmpty(),
                                        style = typography.bodySecondary,
                                        color = colors.textSecondary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(
                                            onClick = onRefresh,
                                            colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                                            modifier = Modifier.testTag("movies_retry_button")
                                        ) {
                                            Text("Retry")
                                        }
                                        if (BuildConfig.DEBUG) {
                                            OutlinedButton(
                                                onClick = { onToggleSampleFixtures(true) },
                                                border = BorderStroke(1.dp, colors.borderSubtle)
                                            ) {
                                                Text("Fixtures", color = colors.textPrimary)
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
                        if (uiState.isFilteredMode) {
                        val orderedGenres = remember(feed?.genres) {
                            val raw = feed?.genres.orEmpty()
                                .map { it.trim() }
                                .filter {
                                    it.isNotBlank() &&
                                        !it.equals("All", ignoreCase = true) &&
                                        !it.equals("Western", ignoreCase = true)
                                }
                                .distinctBy { it.lowercase() }
                            val priority = PRIORITY_GENRE_ORDER.mapNotNull { target ->
                                raw.firstOrNull { it.equals(target, ignoreCase = true) }
                            }
                            val remaining = raw.filter { candidate ->
                                PRIORITY_GENRE_ORDER.none { it.equals(candidate, ignoreCase = true) }
                            }
                            priority + remaining
                        }
                        val regionFilterItems = remember(uiState.availableCountries) {
                            val shortcuts = MoviesDiscoveryShortcut.entries.map { shortcut ->
                                RegionFilterItem.Shortcut(shortcut)
                            }
                            val countries = uiState.availableCountries
                                .map { it.trim() }
                                .filter { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
                                .distinctBy { it.lowercase() }
                                .filter { country ->
                                    MoviesDiscoveryShortcut.entries.none { it.label.equals(country, ignoreCase = true) }
                                }
                                .map { country -> RegionFilterItem.Country(country) }
                            shortcuts + countries
                        }

                        // Single consolidated horizontal filter row that collapses on scroll down and reveals on scroll up
                        val expandedFilterCount = remember(
                            uiState.selectedLanguage,
                            uiState.selectedYear,
                            uiState.selectedRuntimeBucket
                        ) {
                            listOf(
                                uiState.selectedLanguage != "All",
                                uiState.selectedYear != "All",
                                uiState.selectedRuntimeBucket != RuntimeBucket.ALL
                            ).count { it }
                        }
                        AnimatedVisibility(
                            visible = isFilterRowVisible,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column {
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp, bottom = 8.dp)
                                        .testTag("movies_home_filters_row"),
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (uiState.isFilteredMode) {
                                        item(key = "filter_reset") {
                                            TextButton(
                                                onClick = {
                                                    runCatching { focusManager.clearFocus(force = true) }
                                                    onResetFilters()
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                modifier = Modifier.testTag("movies_home_reset_filters")
                                            ) {
                                                Text(
                                                    text = "Reset",
                                                    style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                                    color = colors.accentPrimary
                                                )
                                            }
                                        }
                                    }

                                    item(key = "filters_toggle") {
                                        FilterChipPill(
                                            label = if (expandedFilterCount > 0) "Filters ($expandedFilterCount)" else "Filters",
                                            selected = showExpandedFilters || expandedFilterCount > 0,
                                            onClick = { showExpandedFilters = !showExpandedFilters },
                                            modifier = Modifier.testTag("movies_filters_toggle")
                                        )
                                    }

                                    // Group 1: Toggleable Content Type (All Movies / TV Series / Short Dramas)
                                    item(key = "kind_movie") {
                                        val isSelected = uiState.selectedKind == MediaKind.MOVIE
                                        FilterChipPill(
                                            label = "All Movies",
                                            selected = isSelected,
                                            onClick = {
                                                onSelectKind(if (isSelected) null else MediaKind.MOVIE)
                                            },
                                            modifier = Modifier.testTag("movies_home_kind_movie")
                                        )
                                    }
                                    item(key = "kind_tv") {
                                        val isSelected = uiState.selectedKind == MediaKind.TV_SERIES
                                        FilterChipPill(
                                            label = "TV Series",
                                            selected = isSelected,
                                            onClick = {
                                                onSelectKind(if (isSelected) null else MediaKind.TV_SERIES)
                                            },
                                            modifier = Modifier.testTag("movies_home_kind_tv")
                                        )
                                    }
                                    item(key = "kind_short_drama") {
                                        val isSelected = uiState.selectedKind == MediaKind.SHORT_DRAMA
                                        FilterChipPill(
                                            label = "Short Dramas",
                                            selected = isSelected,
                                            onClick = {
                                                onSelectKind(if (isSelected) null else MediaKind.SHORT_DRAMA)
                                            },
                                            modifier = Modifier.testTag("movies_home_kind_short_drama")
                                        )
                                    }

                                    item(key = "kind_sort_divider") {
                                        FilterRowVerticalDivider()
                                    }

                                    // Group 2: Popularity / Recency Sort (Popular, Top Rated, Newest)
                                    items(CatalogueSort.entries, key = { "sort_${it.wireValue}" }, contentType = { "filter_pill" }) { sort ->
                                        FilterChipPill(
                                            label = sort.label,
                                            selected = uiState.selectedSort == sort,
                                            onClick = { onSelectSort(sort) },
                                            modifier = Modifier.testTag("movies_home_sort_${sort.wireValue}")
                                        )
                                    }

                                    // Group 3: Actual Genres (max 3 visible initially + minimal arrow expand/collapse)
                                    if (orderedGenres.isNotEmpty()) {
                                        item(key = "sort_genre_divider") {
                                            FilterRowVerticalDivider()
                                        }
                                        val visibleGenres = if (isGenresExpanded) orderedGenres else orderedGenres.take(3)
                                        items(visibleGenres, key = { "genre_$it" }, contentType = { "filter_pill" }) { genre ->
                                            FilterChipPill(
                                                label = genre,
                                                selected = uiState.selectedGenre == genre,
                                                onClick = { onSelectGenre(genre) },
                                                modifier = Modifier.testTag("movies_home_genre_${genre.lowercase().replace(' ', '_')}")
                                            )
                                        }
                                        if (orderedGenres.size > 3) {
                                            item(key = "genres_expand_toggle") {
                                                FilterExpandArrowChip(
                                                    expanded = isGenresExpanded,
                                                    onClick = { isGenresExpanded = !isGenresExpanded },
                                                    contentDescription = if (isGenresExpanded) "Collapse genres" else "Expand genres",
                                                    modifier = Modifier.testTag("movies_home_genres_expand_toggle")
                                                )
                                            }
                                        }
                                    }

                                    // Group 4: Regional / Industry (Hollywood, Bollywood, Western, K-Drama + countries; max 3 visible + expand arrow)
                                    if (regionFilterItems.isNotEmpty()) {
                                        item(key = "genre_region_divider") {
                                            FilterRowVerticalDivider()
                                        }
                                        val visibleRegions = if (isRegionsExpanded) regionFilterItems else regionFilterItems.take(3)
                                        items(visibleRegions, key = { it.key }, contentType = { "filter_pill" }) { regionItem ->
                                            when (regionItem) {
                                                is RegionFilterItem.Shortcut -> {
                                                    FilterChipPill(
                                                        label = regionItem.shortcut.label,
                                                        selected = uiState.activeShortcut == regionItem.shortcut,
                                                        onClick = { onSelectShortcut(regionItem.shortcut) },
                                                        modifier = Modifier.testTag("movies_home_shortcut_${regionItem.shortcut.id}")
                                                    )
                                                }
                                                is RegionFilterItem.Country -> {
                                                    FilterChipPill(
                                                        label = regionItem.country,
                                                        selected = uiState.selectedCountry == regionItem.country,
                                                        onClick = { onSelectCountry(regionItem.country) },
                                                        modifier = Modifier.testTag("movies_home_country_${regionItem.country.lowercase().replace(' ', '_')}")
                                                    )
                                                }
                                            }
                                        }
                                        if (regionFilterItems.size > 3) {
                                            item(key = "regions_expand_toggle") {
                                                FilterExpandArrowChip(
                                                    expanded = isRegionsExpanded,
                                                    onClick = { isRegionsExpanded = !isRegionsExpanded },
                                                    contentDescription = if (isRegionsExpanded) "Collapse regions" else "Expand regions",
                                                    modifier = Modifier.testTag("movies_home_regions_expand_toggle")
                                                )
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(visible = showExpandedFilters) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = colors.surfacePrimary,
                                        border = BorderStroke(0.75.dp, colors.borderSubtle),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 4.dp)
                                            .testTag("movies_expanded_filters_panel")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            // Year / Era row
                                            LazyRow(
                                                contentPadding = PaddingValues(horizontal = 12.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                item(key = "year_label") {
                                                    Text(
                                                        text = "Year",
                                                        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                                        color = colors.textSecondary,
                                                        modifier = Modifier.padding(end = 4.dp)
                                                    )
                                                }
                                                items(YEAR_FILTER_OPTIONS, key = { "year_$it" }, contentType = { "filter_pill" }) { yr ->
                                                    FilterChipPill(
                                                        label = yr,
                                                        selected = uiState.selectedYear == yr,
                                                        onClick = { onSelectYear(yr) },
                                                        modifier = Modifier.testTag("movies_home_year_${yr.lowercase()}")
                                                    )
                                                }
                                            }

                                            // Runtime row
                                            LazyRow(
                                                contentPadding = PaddingValues(horizontal = 12.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                item(key = "runtime_label") {
                                                    Text(
                                                        text = "Length",
                                                        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                                        color = colors.textSecondary,
                                                        modifier = Modifier.padding(end = 4.dp)
                                                    )
                                                }
                                                items(RuntimeBucket.entries, key = { "rt_${it.name}" }, contentType = { "filter_pill" }) { bucket ->
                                                    FilterChipPill(
                                                        label = bucket.label,
                                                        selected = uiState.selectedRuntimeBucket == bucket,
                                                        onClick = { onSelectRuntimeBucket(bucket) },
                                                        modifier = Modifier.testTag("movies_home_runtime_${bucket.name.lowercase()}")
                                                    )
                                                }
                                            }

                                            // Language row (only when languages exist in catalogue)
                                            if (uiState.availableLanguages.size > 1) {
                                                LazyRow(
                                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    item(key = "lang_label") {
                                                        Text(
                                                            text = "Language",
                                                            style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                                            color = colors.textSecondary,
                                                            modifier = Modifier.padding(end = 4.dp)
                                                        )
                                                    }
                                                    items(uiState.availableLanguages, key = { "lang_$it" }, contentType = { "filter_pill" }) { lang ->
                                                        FilterChipPill(
                                                            label = lang,
                                                            selected = uiState.selectedLanguage == lang,
                                                            onClick = { onSelectLanguage(lang) },
                                                            modifier = Modifier.testTag("movies_home_lang_${lang.lowercase().replace(' ', '_')}")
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

                        if (uiState.isFilteredMode) {
                            // Inline Filtered Results
                            LazyColumn(
                                state = filteredListState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("movies_home_filtered_list"),
                                contentPadding = PaddingValues(top = 6.dp, bottom = effectiveBottomPadding),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                item(key = "filtered_header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val heading = if (uiState.activeSearchQuery.isNotBlank()) {
                                            "Results for \"${uiState.activeSearchQuery}\""
                                        } else {
                                            buildList {
                                                val shortcut = uiState.activeShortcut
                                                if (shortcut != null) {
                                                    add(shortcut.label)
                                                } else {
                                                    add(uiState.selectedKind?.label ?: "All Titles")
                                                    if (uiState.selectedGenre != "All") add(uiState.selectedGenre)
                                                    if (uiState.selectedCountry != "All") add(uiState.selectedCountry)
                                                    if (uiState.selectedYear != "All") add(uiState.selectedYear)
                                                    if (uiState.selectedLanguage != "All") add(uiState.selectedLanguage)
                                                    if (uiState.selectedRuntimeBucket != RuntimeBucket.ALL) {
                                                        add(uiState.selectedRuntimeBucket.label)
                                                    }
                                                }
                                                add(uiState.selectedSort.label)
                                            }.joinToString(" · ")
                                        }
                                        Text(
                                            text = heading,
                                            style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = {
                                                onOpenCatalogue(
                                                    uiState.selectedKind,
                                                    uiState.selectedGenre.takeUnless { it == "All" }
                                                )
                                            }
                                        ) {
                                            Text(
                                                text = "Full View",
                                                style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.accentPrimary
                                            )
                                        }
                                    }
                                }

                                when {
                                    uiState.isLoadingFiltered && uiState.filteredItems.isEmpty() -> {
                                        item(key = "filtered_loading") {
                                            com.laterbox.app.ui.components.MediaCatalogueSkeletonGrid(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("movies_filtered_loading_skeleton")
                                            )
                                        }
                                    }
                                    (uiState.filteredError != null ||
                                        uiState.movieBoxAvailability.status == com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus.UNAVAILABLE) &&
                                        uiState.filteredItems.isEmpty() -> {
                                        val effectiveFilteredError = uiState.filteredError
                                            ?: uiState.movieBoxAvailability.message
                                            ?: "Catalogue service is temporarily unavailable."
                                        item(key = "filtered_error") {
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
                                                        text = effectiveFilteredError,
                                                        style = typography.bodySecondary,
                                                        color = colors.textSecondary
                                                    )
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        Button(
                                                            onClick = onRefresh,
                                                            colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                                                            modifier = Modifier.testTag("movies_filtered_retry_button")
                                                        ) {
                                                            Text("Retry")
                                                        }
                                                        OutlinedButton(onClick = onResetFilters) {
                                                            Text("Reset", color = colors.textPrimary)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    uiState.filteredItems.isEmpty() -> {
                                        item(key = "filtered_empty") {
                                            Surface(
                                                shape = RoundedCornerShape(16.dp),
                                                color = colors.surfacePrimary,
                                                border = BorderStroke(0.75.dp, colors.borderSubtle),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp)
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(20.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = "No matching titles found",
                                                        style = typography.titleLarge,
                                                        color = colors.textPrimary
                                                    )
                                                    Text(
                                                        text = "Try a different filter or reset your selection.",
                                                        style = typography.bodySecondary,
                                                        color = colors.textSecondary
                                                    )
                                                    OutlinedButton(onClick = onResetFilters) {
                                                        Text("Reset Filters", color = colors.textPrimary)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    else -> {
                                        val rows = uiState.filteredItems.chunked(3)
                                        items(rows, key = { row -> row.first().compositeId }, contentType = { "catalogue_row" }) { rowItems ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                rowItems.forEach { item ->
                                                    val offlineAvail = offlineLookup.availabilityForTitle(item)
                                                    MoviePosterCard(
                                                        item = item,
                                                        onClick = { onOpenDetail(item.providerId, item.id) },
                                                        modifier = Modifier.weight(1f),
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
                                                repeat(3 - rowItems.size) {
                                                    Spacer(modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }

                                        if (uiState.filteredHasMore) {
                                            item(key = "filtered_load_more") {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 8.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (uiState.isLoadingMoreFiltered) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(24.dp),
                                                            color = colors.accentPrimary
                                                        )
                                                    } else {
                                                        OutlinedButton(
                                                            onClick = onLoadMoreFiltered,
                                                            border = BorderStroke(1.dp, colors.borderSubtle)
                                                        ) {
                                                            Text("Load More", color = colors.textPrimary)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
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

                            val hasCatalogueContent = visibleRecentlyAdded.isNotEmpty() ||
                                visibleTopRated.isNotEmpty() ||
                                visibleSections.isNotEmpty() ||
                                visibleNewEpisodes.isNotEmpty() ||
                                visibleDiscoveries.isNotEmpty() ||
                                visiblePopularInInterests.isNotEmpty() ||
                                (catalogueState.isPersonalizationActive && catalogueState.personalizedForYouRail.isNotEmpty()) ||
                                catalogueState.becauseYouWatchedGroups.any { it.items.isNotEmpty() } ||
                                catalogueState.surprisePick != null

                            LazyColumn(
                                state = homeListState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("movies_home_list"),
                                contentPadding = PaddingValues(top = 4.dp, bottom = effectiveBottomPadding),
                                verticalArrangement = Arrangement.spacedBy(20.dp)
                            ) {
                                // Notice banner for sample fixtures or explicit provider notices
                                if (feed != null && (feed.containsSampleFixtures || !feed.activeProviderNotice.isNullOrBlank())) {
                                    item(key = "notice_banner") {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (feed.containsSampleFixtures) {
                                                colors.statusWarning.copy(alpha = 0.14f)
                                            } else {
                                                colors.accentContainer
                                            },
                                            border = BorderStroke(
                                                0.75.dp,
                                                if (feed.containsSampleFixtures) colors.statusWarning.copy(alpha = 0.35f)
                                                else colors.accentPrimary.copy(alpha = 0.25f)
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp)
                                                .testTag("movies_notice_banner")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = feed.activeProviderNotice ?: "Showing cached items",
                                                    style = typography.metaText,
                                                    color = colors.textPrimary,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                if (feed.containsSampleFixtures) {
                                                    TextButton(onClick = { onToggleSampleFixtures(false) }) {
                                                        Text("Use Live", color = colors.accentPrimary)
                                                    }
                                                } else {
                                                    TextButton(onClick = onRefresh) {
                                                        Text("Refresh", color = colors.accentPrimary)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (feed != null && uiState.cloudPersonalizationConsent && !uiState.cloudPersonalizationBannerDismissed) {
                                    item(key = "cloud_personalization_disclosure_banner") {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = colors.accentContainer,
                                            border = BorderStroke(0.75.dp, colors.accentPrimary.copy(alpha = 0.25f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp)
                                                .testTag("movies_cloud_personalization_banner")
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "Laterbox personalizes Movies discovery using Gemini-powered Cloud Personalization across your searches, viewing activity, and discovery choices.",
                                                    style = typography.metaText,
                                                    color = colors.textPrimary
                                                )
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.End
                                                ) {
                                                    TextButton(onClick = onOptOutCloudPersonalization) {
                                                        Text("Opt Out", color = colors.textSecondary)
                                                    }
                                                    TextButton(onClick = onOpenPersonalizationPrivacySettings) {
                                                        Text("Manage", color = colors.accentPrimary)
                                                    }
                                                    TextButton(onClick = onDismissCloudPersonalizationBanner) {
                                                        Text("Got it", color = colors.accentPrimary)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                var catalogueFallbackEmitted = false

                                // Server-driven allowlisted UI components & ordered rails
                                renderSlots.forEach { slot ->
                                    when (slot.kind) {
                                        com.laterbox.app.remoteconfig.MoviesHomeSlotKind.ANNOUNCEMENT_BANNER -> Unit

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

                                        com.laterbox.app.remoteconfig.MoviesHomeSlotKind.HERO_CAROUSEL -> {
                                            val heroSlides = slot.component?.slides.orEmpty()
                                            if (heroSlides.any { it.enabled } || heroState.isLoading || heroState.banners.isNotEmpty()) {
                                                item(key = "hero_carousel") {
                                                    MoviesHeroCarouselSection(
                                                        heroCarouselStateFlow = heroCarouselStateFlow,
                                                        fallbackState = heroState,
                                                        hiddenMediaKeys = uiState.hiddenMediaKeys,
                                                        watchlistIds = watchlistIds,
                                                        offlineLookup = offlineLookup,
                                                        heroSlides = heroSlides,
                                                        maxItems = slot.maxItems,
                                                        autoAdvanceIntervalMs = (slot.component?.autoAdvanceMs?.toLong() ?: 6_000L),
                                                        onOpenDetail = onOpenDetail,
                                                        onOpenPlayer = onOpenPlayer,
                                                        onToggleWatchlist = onToggleWatchlist,
                                                        onRemoteAction = onRemoteAction
                                                    )
                                                }
                                            }
                                        }

                                        com.laterbox.app.remoteconfig.MoviesHomeSlotKind.CONTENT_RAIL -> when (slot.railId) {
                                            "continue_watching" -> if (continueWatchingState.items.isNotEmpty() || continueWatchingState.isLoading) {
                                                item(key = "continue_watching_rail") {
                                                    MoviesContinueWatchingSection(
                                                        continueWatchingStateFlow = continueWatchingStateFlow,
                                                        fallbackState = continueWatchingState,
                                                        customTitle = slot.customTitle,
                                                        maxItems = slot.maxItems,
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
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(uiState.watchlist.distinctBy { it.compositeId }.take(slot.maxItems), key = { "wl_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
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

                                            "new_episodes" -> if (visibleNewEpisodes.isNotEmpty()) {
                                                item(key = "new_episodes_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_new_episodes_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = "New Episodes For You",
                                                            subtitle = "From series in your library & history",
                                                            onSeeAll = null
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(visibleNewEpisodes.take(slot.maxItems), key = { "ne_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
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

                                            "picked_for_you" -> if (recommendationsEnabled && catalogueState.isPersonalizationActive && catalogueState.personalizedForYouRail.isNotEmpty()) {
                                                item(key = "personalized_for_you_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_for_you_rail")
                                                    ) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                text = "Picked For You",
                                                                style = typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                                                                color = colors.textPrimary,
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                        }
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(
                                                                catalogueState.personalizedForYouRail.distinctBy { it.item.compositeId }.take(slot.maxItems),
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
                                                                    onSetTitleReaction = onSetTitleReaction,
                                                                    modifier = Modifier.width(126.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            "because_you_watched", "because_you_enjoyed" -> if (recommendationsEnabled) {
                                                val distinctBywGroups = catalogueState.becauseYouWatchedGroups
                                                    .filter { it.items.isNotEmpty() }
                                                    .distinctBy { "${it.anchorKind.wireValue}:${it.anchorTitle.trim().lowercase()}" }
                                                distinctBywGroups.forEachIndexed { idx, group ->
                                                    val distinctGroupItems = group.items.distinctBy { it.compositeId }
                                                    if (distinctGroupItems.isNotEmpty()) {
                                                        val groupKey = "byw_${group.anchorKind.wireValue}_${group.anchorTitle.trim().lowercase()}"
                                                        item(key = groupKey) {
                                                            Column(
                                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                                                modifier = Modifier.testTag("movies_home_byw_rail_$idx")
                                                            ) {
                                                                SectionHeaderRow(
                                                                    title = "Because You Watched ${group.anchorTitle}",
                                                                    subtitle = group.rationale ?: "Matched on story & tone",
                                                                    onSeeAll = null
                                                                )
                                                                LazyRow(
                                                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                                ) {
                                                                    items(distinctGroupItems.take(slot.maxItems), key = { "${groupKey}_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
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

                                            "recommended_discoveries" -> if (recommendationsEnabled && visibleDiscoveries.isNotEmpty()) {
                                                item(key = "recommended_discoveries_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_discoveries_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = "Recommended Discoveries",
                                                            subtitle = "Shared themes & storylines beyond usual genres",
                                                            onSeeAll = null
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(visibleDiscoveries.take(slot.maxItems), key = { "disc_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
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

                                            "popular_in_your_interests" -> if (recommendationsEnabled && visiblePopularInInterests.isNotEmpty()) {
                                                item(key = "popular_in_interests_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_popular_interests_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = "Popular in Your Interests",
                                                            subtitle = "High-rated favorites aligned with your taste",
                                                            onSeeAll = null
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(visiblePopularInInterests.take(slot.maxItems), key = { "popint_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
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
                                                catalogueState.surprisePick?.let { surprise ->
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
                                                                        AsyncImage(
                                                                            model = LaterboxImageRequests.poster(moviesContext, surprise.pick.posterUrl),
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

                                            "recently_added" -> if (visibleRecentlyAdded.isNotEmpty()) {
                                                item(key = "recently_added_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_recently_added_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "Recently Added" },
                                                            subtitle = "Latest verified additions & releases",
                                                            onSeeAll = { onOpenCatalogueWithSort(null, null, CatalogueSort.NEWEST, null) }
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(visibleRecentlyAdded.distinctBy { it.compositeId }.take(slot.maxItems), key = { "ra_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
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

                                            "top_rated" -> if (visibleTopRated.isNotEmpty()) {
                                                item(key = "top_rated_rail") {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.testTag("movies_home_top_rated_rail")
                                                    ) {
                                                        SectionHeaderRow(
                                                            title = slot.customTitle.ifBlank { "Top Rated" },
                                                            subtitle = "Highest-rated movies & TV series",
                                                            onSeeAll = { onOpenCatalogueWithSort(null, null, CatalogueSort.TOP_RATED, null) }
                                                        )
                                                        LazyRow(
                                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            items(visibleTopRated.distinctBy { it.compositeId }.take(slot.maxItems), key = { "tr_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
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
                                                if (visibleSections.isNotEmpty()) {
                                                    items(visibleSections.distinctBy { (section, _) -> section.id }, key = { (section, _) -> section.id }, contentType = { "browse_section" }) { (section, sectionItems) ->
                                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                            val sectionTitleLower = section.title.lowercase(java.util.Locale.ROOT)
                                                            val sectionIdLower = section.id.lowercase(java.util.Locale.ROOT)
                                                            val distinctKinds = sectionItems.map { it.kind }.distinct()
                                                            val resolvedKind = when {
                                                                sectionTitleLower.contains("k-drama") || sectionTitleLower.contains("kdrama") -> MediaKind.TV_SERIES
                                                                distinctKinds.size == 1 -> distinctKinds.first()
                                                                else -> sectionItems.firstOrNull()?.kind
                                                            }
                                                            val resolvedGenre = com.laterbox.app.movies.data.provider.MovieBoxProvider.DEFAULT_GENRES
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
                                                            val resolvedCountry = com.laterbox.app.movies.data.provider.MovieBoxProvider.VERIFIED_COUNTRIES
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
                                                            val resolvedSort = when {
                                                                sectionTitleLower.contains("top rated") || sectionTitleLower.contains("highest rated") -> CatalogueSort.TOP_RATED
                                                                sectionTitleLower.contains("new release") || sectionTitleLower.contains("latest") || sectionTitleLower.contains("newest") -> CatalogueSort.NEWEST
                                                                else -> null
                                                            }
                                                            SectionHeaderRow(
                                                                title = section.title,
                                                                subtitle = section.subtitle,
                                                                onSeeAll = {
                                                                    onOpenCatalogueWithSort(resolvedKind, resolvedGenre, resolvedSort, resolvedCountry)
                                                                }
                                                            )
                                                            LazyRow(
                                                                contentPadding = PaddingValues(horizontal = 16.dp),
                                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                            ) {
                                                                items(sectionItems.distinctBy { it.compositeId }.take(slot.maxItems), key = { "${section.id}_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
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
                                                                Button(
                                                                    onClick = onRefresh,
                                                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                                                                    modifier = Modifier.testTag("movies_retry_button")
                                                                ) {
                                                                    Text("Retry")
                                                                }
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
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeaderRow(
                    title = customTitle.ifBlank { "Continue Watching" },
                    subtitle = "Pick up where you left off",
                    onSeeAll = null
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(
                        visibleItems,
                        key = { it.compositeId + (it.episodeLabel ?: "") },
                        contentType = { "continue_watching" }
                    ) { entry ->
                        val offlineAvail = if (entry.seasonNumber != null && entry.episodeNumber != null) {
                            offlineLookup.availabilityForEpisode(
                                entry.providerId,
                                entry.titleId,
                                entry.seasonNumber,
                                entry.episodeNumber,
                                entry.canonicalId
                            )
                        } else {
                            offlineLookup.availabilityForTitle(
                                entry.providerId,
                                entry.titleId,
                                entry.canonicalId,
                                entry.kind
                            )
                        }
                        ContinueWatchingCard(
                            item = entry,
                            onClick = {
                                onOpenPlayer(
                                    entry.providerId,
                                    entry.titleId,
                                    entry.seasonNumber,
                                    entry.episodeNumber
                                )
                            },
                            offlineAvailability = offlineAvail,
                            onOpenDetail = { onOpenDetail(entry.providerId, entry.titleId) },
                            onRestartFromBeginning = { onRestartContinueWatching(entry) },
                            onMarkWatched = { onMarkContinueWatchingWatched(entry) },
                            onRemoveFromContinueWatching = { onRemoveContinueWatching(entry) },
                            titleReaction = reactionForHistory(entry),
                            onSetTitleReaction = { reaction -> onSetHistoryTitleReaction(entry, reaction) }
                        )
                    }
                }
            }
        }
        state.isLoading -> {
            ContinueWatchingSectionSkeleton(modifier = Modifier.testTag("movies_continue_watching_skeleton"))
        }
    }
}

@Composable
private fun FilterRowVerticalDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(18.dp)
            .background(LaterboxTheme.colors.borderSubtle)
    )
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
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) colors.accentPrimary else colors.surfacePrimary,
        border = BorderStroke(
            0.75.dp,
            if (selected) colors.accentPrimary else colors.borderSubtle
        )
    ) {
        Text(
            text = label,
            style = LaterboxTheme.typography.uiLabel.copy(
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) colors.onAccentPrimary else colors.textPrimary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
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
                maxLines = 1,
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

private sealed interface RegionFilterItem {
    val key: String

    data class Shortcut(val shortcut: MoviesDiscoveryShortcut) : RegionFilterItem {
        override val key: String = "region_shortcut_${shortcut.id}"
    }

    data class Country(val country: String) : RegionFilterItem {
        override val key: String = "region_country_${country.lowercase()}"
    }
}

@Composable
private fun FilterExpandArrowChip(
    expanded: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    Surface(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = colors.surfacePrimary,
        border = BorderStroke(0.75.dp, colors.borderSubtle)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(LaterboxIcons.ChevronRight),
                contentDescription = contentDescription,
                tint = colors.textSecondary,
                modifier = Modifier
                    .size(14.dp)
                    .rotate(if (expanded) 180f else 0f)
            )
        }
    }
}

