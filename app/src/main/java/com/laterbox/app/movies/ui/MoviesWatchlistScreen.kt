package com.laterbox.app.movies.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.OfflineMediaLookup
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.MediaCatalogueSkeletonGrid
import com.laterbox.app.ui.theme.LaterboxTheme

private enum class WatchlistKindFilter(val label: String, val tag: String) {
    ALL("All", "watchlist_filter_all"),
    MOVIES("Movies", "watchlist_filter_movies"),
    TV_SERIES("TV Series", "watchlist_filter_tv"),
    SHORT_DRAMAS("Short Dramas", "watchlist_filter_short_drama")
}

@Composable
fun MoviesWatchlistScreen(
    watchlist: List<MovieTitleSummary>,
    offlineMatches: List<OfflineMediaMatch> = emptyList(),
    collections: List<Collection> = emptyList(),
    isLoading: Boolean = false,
    onBackClick: () -> Unit,
    onExploreClick: () -> Unit,
    onOpenDetail: (providerId: String, titleId: String) -> Unit,
    onToggleWatchlist: (MovieTitleSummary) -> Unit,
    onMarkWatched: (MovieTitleSummary) -> Unit = {},
    onMarkUnwatched: (MovieTitleSummary) -> Unit = {},
    completedTitleIds: Set<String> = emptySet(),
    onHideTitle: (MovieTitleSummary) -> Unit = {},
    onAddToCollection: (MovieTitleSummary, Long) -> Unit = { _, _ -> },
    onCreateAndAddToCollection: (MovieTitleSummary, String) -> Unit = { _, _ -> },
    observeMemberCollectionIds: ((MovieTitleSummary) -> kotlinx.coroutines.flow.Flow<Set<Long>>)? = null,
    onToggleCollectionMembership: ((MovieTitleSummary, Long, Boolean) -> Unit)? = null,
    titleReactions: Map<String, com.laterbox.app.data.local.entity.TitleReaction> = emptyMap(),
    onSetTitleReaction: (MovieTitleSummary, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit = { _, _ -> },
    showHeader: Boolean = true,
    topChromePadding: androidx.compose.ui.unit.Dp = 0.dp,
    isSearchExpanded: Boolean? = null,
    onSearchExpandedChange: ((Boolean) -> Unit)? = null,
    onOpenViewingHistory: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val bottomChromePadding = maxOf(32.dp, LaterboxTheme.bottomChromePadding + 16.dp)
    var kindFilter by remember { mutableStateOf(WatchlistKindFilter.ALL) }
    var internalSearchExpanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = isSearchExpanded ?: internalSearchExpanded
    val setSearchExpanded: (Boolean) -> Unit = { expanded ->
        internalSearchExpanded = expanded
        onSearchExpandedChange?.invoke(expanded)
    }
    var searchQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var collectionPickerTarget by remember { mutableStateOf<MovieTitleSummary?>(null) }
    var shareSheetTarget by remember { mutableStateOf<MovieTitleSummary?>(null) }

    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var searchFieldValue by remember {
        mutableStateOf(
            androidx.compose.ui.text.input.TextFieldValue(
                text = searchQuery,
                selection = androidx.compose.ui.text.TextRange(searchQuery.length)
            )
        )
    }
    androidx.compose.runtime.LaunchedEffect(searchQuery) {
        if (searchFieldValue.text != searchQuery) {
            searchFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                text = searchQuery,
                selection = androidx.compose.ui.text.TextRange(searchQuery.length)
            )
        }
    }
    androidx.compose.runtime.LaunchedEffect(effectiveSearchExpanded) {
        if (effectiveSearchExpanded) {
            searchFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                text = searchQuery,
                selection = androidx.compose.ui.text.TextRange(searchQuery.length)
            )
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            if (searchQuery.isNotEmpty()) {
                searchQuery = ""
            }
        }
    }

    val offlineLookup = remember(offlineMatches) { OfflineMediaLookup.from(offlineMatches) }

    val trimmedQuery = searchQuery.trim()
    val filteredItems = remember(watchlist, kindFilter, trimmedQuery) {
        val byKind = when (kindFilter) {
            WatchlistKindFilter.ALL -> watchlist
            WatchlistKindFilter.MOVIES -> watchlist.filter { it.kind == MediaKind.MOVIE }
            WatchlistKindFilter.TV_SERIES -> watchlist.filter { it.kind == MediaKind.TV_SERIES }
            WatchlistKindFilter.SHORT_DRAMAS -> watchlist.filter { it.kind == MediaKind.SHORT_DRAMA }
        }
        if (trimmedQuery.isBlank()) {
            byKind
        } else {
            byKind.filter { item ->
                item.title.contains(trimmedQuery, ignoreCase = true) ||
                    item.genres.any { it.contains(trimmedQuery, ignoreCase = true) } ||
                    item.releaseYear?.toString()?.contains(trimmedQuery) == true
            }
        }
    }

    shareSheetTarget?.let { target ->
        com.laterbox.app.media.share.LaterboxTitleShareBottomSheet(
            item = target,
            onDismiss = { shareSheetTarget = null }
        )
    }

    collectionPickerTarget?.let { target ->
        val memberIds by (observeMemberCollectionIds?.invoke(target) ?: remember { kotlinx.coroutines.flow.emptyFlow() })
            .collectAsState(initial = emptySet())
        MovieCollectionPickerBottomSheet(
            title = target.title,
            collections = collections,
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

    val topBarHazeState = com.laterbox.app.ui.components.rememberLaterboxHazeState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    var topBarHeightPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val topBarHeightDp = if (showHeader) {
        if (topBarHeightPx > 0) with(density) { topBarHeightPx.toDp() } else 60.dp
    } else {
        topChromePadding
    }

    val expandableSearchBar: @Composable () -> Unit = {
        androidx.compose.animation.AnimatedVisibility(
            visible = effectiveSearchExpanded,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surfacePrimary,
                border = BorderStroke(spacing.hairline, colors.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Search),
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(16.dp)
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchFieldValue.text.isEmpty()) {
                            Text(
                                text = "Search watchlist...",
                                style = typography.bodyPrimary,
                                color = colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        androidx.compose.foundation.text.BasicTextField(
                            value = searchFieldValue,
                            onValueChange = { updated ->
                                searchFieldValue = updated
                                searchQuery = updated.text
                            },
                            singleLine = true,
                            textStyle = typography.bodyPrimary.copy(color = colors.textPrimary),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accentPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .testTag("watchlist_search_input")
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        androidx.compose.material3.IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .size(24.dp)
                                .testTag("watchlist_search_clear")
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Close),
                                contentDescription = "Clear search",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    val filterChipsRow: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WatchlistKindFilter.entries.forEach { option ->
                val selected = kindFilter == option
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (selected) colors.accentPrimary else colors.surfacePrimary,
                    border = BorderStroke(
                        0.75.dp,
                        if (selected) colors.accentPrimary else colors.borderSubtle
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { kindFilter = option }
                        .testTag(option.tag)
                ) {
                    Text(
                        text = option.label,
                        style = typography.caption.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (selected) colors.onAccentPrimary else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("movies_watchlist_screen")
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .let { mod ->
                    if (showHeader) {
                        with(com.laterbox.app.ui.components.LaterboxHazeHelper) {
                            mod.applyBackdropSource(topBarHazeState)
                        }
                    } else {
                        mod
                    }
                }
        ) {
            when {
                isLoading && watchlist.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = topBarHeightDp)
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 16.dp)) { filterChipsRow() }
                        MediaCatalogueSkeletonGrid(
                            columns = 2,
                            rows = 3,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("movies_watchlist_skeleton")
                        )
                    }
                }

                filteredItems.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = topBarHeightDp)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            expandableSearchBar()
                            filterChipsRow()
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp)
                                .testTag("movies_watchlist_empty_state"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    painter = painterResource(LaterboxIcons.Bookmark),
                                    contentDescription = null,
                                    tint = colors.textTertiary,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = if (watchlist.isEmpty()) "Your watchlist is empty" else "No matching saved titles",
                                    style = typography.titleLarge,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = if (watchlist.isEmpty()) {
                                        "Bookmark movies and TV series from discovery or detail pages to watch later."
                                    } else {
                                        "Try switching filters or clearing your search."
                                    },
                                    style = typography.bodySecondary,
                                    color = colors.textSecondary
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                    text = "Explore Movies & TV",
                                    onClick = onExploreClick,
                                    modifier = Modifier.testTag("watchlist_explore_cta")
                                )
                            }
                        }
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = topBarHeightDp + 6.dp,
                            bottom = bottomChromePadding
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("movies_watchlist_grid")
                    ) {
                        item(
                            key = "watchlist_filter_chips",
                            span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) },
                            contentType = "filter_chips"
                        ) {
                            Column {
                                expandableSearchBar()
                                filterChipsRow()
                            }
                        }
                        items(filteredItems, key = { "wl_grid_${it.compositeId}" }, contentType = { "movie_card" }) { item ->
                            val offlineAvail = offlineLookup.availabilityForTitle(item)
                            MoviePosterCard(
                                item = item,
                                onClick = { onOpenDetail(item.providerId, item.id) },
                                modifier = Modifier.fillMaxWidth(),
                                offlineAvailability = offlineAvail,
                                isInWatchlist = true,
                                isWatched = item.stableMediaKey in completedTitleIds ||
                                    item.compositeId in completedTitleIds ||
                                    (!item.canonicalId.isNullOrBlank() && item.canonicalId in completedTitleIds),
                                onToggleWatchlist = onToggleWatchlist,
                                onAddToCollection = { collectionPickerTarget = it },
                                onMarkWatched = onMarkWatched,
                                onMarkUnwatched = onMarkUnwatched,
                                onHideTitle = onHideTitle,
                                onShareTitle = { shareSheetTarget = it },
                                titleReaction = titleReactions[item.stableMediaKey]
                                    ?: item.canonicalId?.let { titleReactions[it] }
                                    ?: titleReactions[item.compositeId],
                                onSetTitleReaction = onSetTitleReaction,
                                menuButtonTestTag = "watchlist_card_menu_${item.id}"
                            )
                        }
                    }
                }
            }
        }

        if (showHeader) {
            com.laterbox.app.ui.components.LaterboxFrostedChildTopBar(
                title = "Watchlist",
                subtitle = "${filteredItems.size} saved title${if (filteredItems.size == 1) "" else "s"}",
                titleStyle = typography.editorialDisplay.copy(fontSize = 24.sp, lineHeight = 28.sp),
                onBackClick = onBackClick,
                backButtonTestTag = "watchlist_back_button",
                hazeState = topBarHazeState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .then(
                        com.laterbox.app.ui.components.LaterboxHazeHelper.measureHeight { topBarHeightPx = it }
                    ),
                actions = {
                    LaterboxIconButton(
                        iconRes = LaterboxIcons.Search,
                        contentDescription = if (effectiveSearchExpanded) "Close watchlist search" else "Search watchlist",
                        selected = effectiveSearchExpanded,
                        onClick = { setSearchExpanded(!effectiveSearchExpanded) },
                        modifier = Modifier.testTag("watchlist_search_button")
                    )
                }
            )
        }
    }
}
