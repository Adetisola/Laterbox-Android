package com.laterbox.app.ui.collections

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.laterbox.app.data.preferences.InboxViewMode
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.movies.domain.model.CollectionMediaItem
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.OfflineAvailabilityIndex
import com.laterbox.app.movies.ui.OfflineAvailabilityBadge
import com.laterbox.app.ui.components.EmptyStateView
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.SavedLinkCard
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.components.laterboxFrostedChrome
import com.laterbox.app.ui.components.rememberLaterboxHazeState
import com.laterbox.app.ui.components.savedLinkCardContentType
import com.laterbox.app.ui.theme.LaterboxTheme

enum class CollectionDetailFilter(val label: String) {
    ALL("All"),
    LINKS("Links"),
    MOVIES("Movies"),
    SERIES("Series")
}

@Composable
fun CollectionDetailScreen(
    uiState: CollectionDetailUiState,
    onBackClick: () -> Unit,
    onLinkClick: (SavedLink) -> Unit,
    onQuickOpenClick: (SavedLink) -> Unit,
    viewMode: InboxViewMode = InboxViewMode.HERO,
    mediaReadyLinkIds: Set<Long> = emptySet(),
    onToggleRead: ((SavedLink) -> Unit)? = null,
    onArchive: ((SavedLink) -> Unit)? = null,
    onOpenMovieDetail: (providerId: String, titleId: String) -> Unit = { _, _ -> },
    onRemoveMediaItem: (CollectionMediaItem) -> Unit = {},
    onAskAssistant: ((com.laterbox.app.ai.AssistantContextPayload) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val bottomChromePadding = maxOf(24.dp, LaterboxTheme.bottomChromePadding + 16.dp)
    val offlineLookup = remember(uiState.offlineMatches) {
        OfflineAvailabilityIndex.from(uiState.offlineMatches)
    }

    val headerHazeState = rememberLaterboxHazeState()
    val density = LocalDensity.current
    var headerHeightPx by remember { mutableIntStateOf(0) }
    val headerHeightDp = if (headerHeightPx > 0) with(density) { headerHeightPx.toDp() } else 68.dp

    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(CollectionDetailFilter.ALL) }

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = searchQuery, selection = TextRange(searchQuery.length)))
    }
    LaunchedEffect(searchQuery) {
        if (textFieldValue.text != searchQuery) {
            textFieldValue = TextFieldValue(text = searchQuery, selection = TextRange(searchQuery.length))
        }
    }
    LaunchedEffect(isSearchExpanded) {
        if (isSearchExpanded) {
            textFieldValue = TextFieldValue(text = searchQuery, selection = TextRange(searchQuery.length))
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val totalSavedCount = uiState.links.size + uiState.mediaItems.size
    val trimmedQuery = searchQuery.trim()

    val filteredMediaItems = remember(uiState.mediaItems, selectedFilter, trimmedQuery) {
        if (selectedFilter == CollectionDetailFilter.LINKS) {
            emptyList()
        } else {
            uiState.mediaItems.filter { item ->
                val matchesKind = when (selectedFilter) {
                    CollectionDetailFilter.ALL -> true
                    CollectionDetailFilter.LINKS -> false
                    CollectionDetailFilter.MOVIES -> item.summary.kind == MediaKind.MOVIE
                    CollectionDetailFilter.SERIES -> item.summary.kind == MediaKind.TV_SERIES ||
                        item.summary.kind == MediaKind.SHORT_DRAMA
                }
                if (!matchesKind) return@filter false
                if (trimmedQuery.isBlank()) return@filter true
                item.summary.title.contains(trimmedQuery, ignoreCase = true) ||
                    item.summary.genres.any { it.contains(trimmedQuery, ignoreCase = true) } ||
                    item.summary.releaseYear?.toString()?.contains(trimmedQuery) == true
            }
        }
    }

    val filteredLinks = remember(uiState.links, selectedFilter, trimmedQuery) {
        if (selectedFilter == CollectionDetailFilter.MOVIES || selectedFilter == CollectionDetailFilter.SERIES) {
            emptyList()
        } else {
            uiState.links.filter { link ->
                if (trimmedQuery.isBlank()) return@filter true
                link.title.contains(trimmedQuery, ignoreCase = true) ||
                    link.domain.contains(trimmedQuery, ignoreCase = true) ||
                    (link.siteName?.contains(trimmedQuery, ignoreCase = true) == true) ||
                    (link.description?.contains(trimmedQuery, ignoreCase = true) == true) ||
                    (link.personalNote?.contains(trimmedQuery, ignoreCase = true) == true)
            }
        }
    }

    val isFilteringActive = selectedFilter != CollectionDetailFilter.ALL || trimmedQuery.isNotBlank()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("collection_detail_screen")
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .laterboxBackdropSource(headerHazeState)
        ) {
            when {
                uiState.isLoading && totalSavedCount == 0 -> {
                    com.laterbox.app.ui.components.CollectionDetailSkeletonList(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = headerHeightDp)
                            .testTag("collection_detail_skeleton")
                    )
                }

                totalSavedCount == 0 -> {
                    EmptyStateView(
                        title = "This collection is empty",
                        subtitle = "You can add links from your Inbox or movies and series from Watch.",
                        actionText = "← Back",
                        onActionClick = onBackClick,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = headerHeightDp)
                    )
                }

                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(
                            start = spacing.base,
                            end = spacing.base,
                            top = headerHeightDp + spacing.sm,
                            bottom = bottomChromePadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("collection_detail_list")
                    ) {
                        item(key = "collection_detail_filters", contentType = "filter_strip") {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp)
                                    .testTag("collection_detail_filter_strip")
                            ) {
                                items(
                                    items = CollectionDetailFilter.entries,
                                    key = { "filter_${it.name}" }
                                ) { filter ->
                                    val selected = selectedFilter == filter
                                    Surface(
                                        onClick = { selectedFilter = filter },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (selected) colors.accentPrimary else colors.surfacePrimary,
                                        border = BorderStroke(
                                            width = spacing.hairline,
                                            color = if (selected) colors.accentPrimary else colors.borderSubtle
                                        ),
                                        modifier = Modifier
                                            .heightIn(min = 44.dp)
                                            .testTag("collection_detail_filter_${filter.name.lowercase()}")
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = filter.label,
                                                style = typography.uiLabel.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                                ),
                                                color = if (selected) colors.onAccentPrimary else colors.textPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (filteredMediaItems.isEmpty() && filteredLinks.isEmpty() && isFilteringActive) {
                            item(key = "collection_detail_filtered_empty", contentType = "empty") {
                                EmptyStateView(
                                    title = "No matching items",
                                    subtitle = "Try a different search term or filter.",
                                    actionText = "Clear filters",
                                    onActionClick = {
                                        selectedFilter = CollectionDetailFilter.ALL
                                        searchQuery = ""
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 32.dp)
                                        .testTag("collection_detail_filtered_empty")
                                )
                            }
                        }

                        if (filteredMediaItems.isNotEmpty()) {
                            item(key = "section_media_header", contentType = "section_header") {
                                Text(
                                    text = "Movies & TV",
                                    style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                                )
                            }
                            items(
                                items = filteredMediaItems,
                                key = { "media_${it.mediaKey}" },
                                contentType = { "collection_media_item" }
                            ) { media ->
                                val summary = media.summary
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = colors.surfacePrimary,
                                    border = BorderStroke(0.75.dp, colors.borderSubtle),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                            onOpenMovieDetail(summary.providerId, summary.id)
                                        }
                                        .testTag("collection_media_item_${summary.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(54.dp)
                                                .height(78.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(colors.surfaceSecondary),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (!summary.posterUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = summary.posterUrl,
                                                    contentDescription = summary.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    painter = painterResource(LaterboxIcons.Movies),
                                                    contentDescription = null,
                                                    tint = colors.textTertiary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = summary.title,
                                                style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.textPrimary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val meta = buildList {
                                                add(summary.kind.label)
                                                summary.releaseYear?.let { add(it.toString()) }
                                                summary.genres.firstOrNull()?.let { add(it) }
                                            }.joinToString(" · ")
                                            Text(
                                                text = meta,
                                                style = typography.metaText,
                                                color = colors.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val mediaOffline = offlineLookup.availabilityForTitle(summary)
                                            if (mediaOffline.isAnyReady) {
                                                OfflineAvailabilityBadge(
                                                    availability = mediaOffline,
                                                    compact = true,
                                                    modifier = Modifier.testTag("collection_media_offline_${summary.id}")
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { onRemoveMediaItem(media) },
                                            modifier = Modifier.testTag("collection_media_remove_${summary.id}")
                                        ) {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Close),
                                                contentDescription = "Remove from collection",
                                                tint = colors.textTertiary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (filteredLinks.isNotEmpty() && filteredMediaItems.isNotEmpty()) {
                            item(key = "section_links_header", contentType = "section_header") {
                                Text(
                                    text = "Saved Links",
                                    style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                )
                            }
                        }

                        items(
                            items = filteredLinks,
                            key = { "link_${it.id}" },
                            contentType = { savedLinkCardContentType(it, viewMode) }
                        ) { link ->
                            SavedLinkCard(
                                link = link,
                                onClick = { onLinkClick(link) },
                                onQuickOpenClick = { onQuickOpenClick(link) },
                                viewMode = viewMode,
                                isMediaReady = link.id in mediaReadyLinkIds,
                                onToggleRead = onToggleRead?.let { cb -> { cb(link) } },
                                onArchive = onArchive?.let { cb -> { cb(link) } }
                            )
                        }
                    }
                }
            }
        }

        // Floating frosted child header
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .laterboxFrostedChrome(
                    hazeState = headerHazeState,
                    baseColor = colors.backgroundPrimary,
                    isDark = colors.isDark
                )
                .onSizeChanged { headerHeightPx = it.height }
                .testTag("collection_detail_header")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.base, vertical = spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.ArrowLeft,
                    contentDescription = "Back",
                    onClick = onBackClick,
                    modifier = Modifier.testTag("collection_detail_back_button")
                )

                Spacer(modifier = Modifier.width(spacing.sm))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = uiState.collectionName,
                        style = typography.displayLarge.copy(fontSize = 22.sp),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$totalSavedCount saved item${if (totalSavedCount != 1) "s" else ""}",
                        style = typography.metaText,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("collection_detail_total_count")
                    )
                }

                LaterboxIconButton(
                    iconRes = LaterboxIcons.Search,
                    contentDescription = if (isSearchExpanded) "Close collection search" else "Search collection",
                    tint = if (isSearchExpanded) colors.accentPrimary else colors.textPrimary,
                    onClick = {
                        val next = !isSearchExpanded
                        isSearchExpanded = next
                        if (!next) {
                            searchQuery = ""
                        }
                    },
                    modifier = Modifier.testTag("collection_detail_search_button")
                )

                if (onAskAssistant != null) {
                    Spacer(modifier = Modifier.width(spacing.xs))
                    LaterboxIconButton(
                        iconRes = LaterboxIcons.Sparkles,
                        contentDescription = "Ask Assistant about ${uiState.collectionName}",
                        tint = colors.accentPrimary,
                        onClick = {
                            val itemTitles = buildList {
                                uiState.links.take(15).forEach { link ->
                                    add(link.title.ifBlank { link.domain })
                                }
                                uiState.mediaItems.take(10).forEach { media ->
                                    add(media.summary.title)
                                }
                            }
                            onAskAssistant(
                                com.laterbox.app.ai.AssistantContextPayload.forCollection(
                                    collectionId = uiState.collectionId,
                                    collectionName = uiState.collectionName,
                                    itemCount = totalSavedCount,
                                    itemTitles = itemTitles
                                )
                            )
                        },
                        modifier = Modifier.testTag("collection_detail_ask_assistant_button")
                    )
                }
            }

            AnimatedVisibility(
                visible = isSearchExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfacePrimary,
                    border = BorderStroke(spacing.hairline, colors.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = spacing.base, end = spacing.base, bottom = spacing.sm)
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
                            if (textFieldValue.text.isEmpty()) {
                                Text(
                                    text = "Search in ${uiState.collectionName}...",
                                    style = typography.bodyPrimary,
                                    color = colors.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = textFieldValue,
                                onValueChange = { updated ->
                                    textFieldValue = updated
                                    searchQuery = updated.text
                                },
                                singleLine = true,
                                textStyle = typography.bodyPrimary.copy(color = colors.textPrimary),
                                cursorBrush = SolidColor(colors.accentPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .testTag("collection_detail_search_input")
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier
                                    .size(24.dp)
                                    .testTag("collection_detail_search_clear")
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

            HorizontalDivider(
                thickness = spacing.hairline,
                color = colors.borderSubtle.copy(alpha = 0.65f)
            )
        }
    }
}
