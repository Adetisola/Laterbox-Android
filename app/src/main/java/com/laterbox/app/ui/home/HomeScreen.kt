package com.laterbox.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.laterbox.app.data.preferences.InboxViewMode
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.reminders.ReminderPresets
import com.laterbox.app.ui.components.EmptyStateVariant
import com.laterbox.app.ui.components.EmptyStateView
import com.laterbox.app.ui.components.InboxSkeletonList
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxPrimaryTopBar
import com.laterbox.app.ui.components.laterboxFrostedChrome
import com.laterbox.app.ui.components.LaterboxQuickSaveButton
import com.laterbox.app.ui.components.LaterboxSecondaryButton
import com.laterbox.app.ui.components.LaterboxShapeTokens
import com.laterbox.app.ui.components.SavedLinkCard
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.components.rememberSyncedTextFieldController
import com.laterbox.app.ui.components.savedLinkCardContentType
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.util.Calendar

object HomeHeaderIntroSession {
    const val INTRO_DURATION_MS: Long = 2_200L

    @Volatile
    var hasPlayedBrandIntro: Boolean = false

    fun resetForTests() {
        hasPlayedBrandIntro = false
    }
}

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    assistantEnabled: Boolean = true,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onAddLinkClick: () -> Unit,
    onAssistantClick: () -> Unit,
    onNotificationHistoryClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onOpenInboxTab: () -> Unit,
    onOpenWatchTab: () -> Unit,
    onOpenCollection: (Collection) -> Unit,
    onSeeAllCollections: (() -> Unit)? = null,
    onContinueWatchingClick: (WatchHistoryItem) -> Unit,
    onRestartContinueWatching: ((WatchHistoryItem) -> Unit)? = null,
    onMarkContinueWatchingWatched: ((WatchHistoryItem) -> Unit)? = null,
    onRemoveContinueWatching: ((WatchHistoryItem) -> Unit)? = null,
    reactionForHistory: ((WatchHistoryItem) -> com.laterbox.app.data.local.entity.TitleReaction?)? = null,
    onSetHistoryTitleReaction: ((WatchHistoryItem, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit)? = null,
    offlineLookup: com.laterbox.app.movies.domain.model.OfflineMediaLookup = com.laterbox.app.movies.domain.model.OfflineMediaLookup.EMPTY,
    onMoviePickClick: (MovieTitleSummary) -> Unit,
    onLinkClick: (SavedLink) -> Unit,
    onQuickOpenClick: (SavedLink) -> Unit,
    onToggleRead: (SavedLink) -> Unit,
    onArchive: (SavedLink) -> Unit,
    onDelete: (SavedLink) -> Unit,
    onReminderClick: (HomeReminderItem) -> Unit,
    onDismissReminder: (HomeReminderItem) -> Unit,
    onQuickSaveUrlChange: ((String) -> Unit)? = null,
    onQuickSaveSubmit: (() -> Unit)? = null,
    onSeedStarterGuide: (() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    scrollToTopSignal: Flow<Unit> = emptyFlow(),
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val bottomChromePadding = LaterboxTheme.bottomChromePadding
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(scrollToTopSignal, listState) {
        scrollToTopSignal.collect {
            listState.animateScrollToItem(0)
        }
    }

    val greetingTitle = remember(uiState.userName) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val base = when {
            hour < 12 -> "Good morning"
            hour < 17 -> "Good afternoon"
            else -> "Good evening"
        }
        val cleanName = uiState.userName.trim()
        if (cleanName.isNotEmpty()) "$base, $cleanName" else base
    }

    val greetingSubtitle = remember(uiState.unreadInboxCount, uiState.continueWatching.size, uiState.upcomingReminders.size) {
        when {
            uiState.upcomingReminders.isNotEmpty() -> {
                val count = uiState.upcomingReminders.size
                "$count ${if (count == 1) "reminder" else "reminders"} waiting"
            }
            uiState.unreadInboxCount > 0 -> {
                "${uiState.unreadInboxCount} unread in inbox"
            }
            uiState.continueWatching.isNotEmpty() -> {
                "Pick up right where you left off"
            }
            else -> "For later, whenever you're ready"
        }
    }

    val topBarHazeState = com.laterbox.app.ui.components.rememberLaterboxHazeState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    var topBarHeightPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val topBarHeightDp = if (topBarHeightPx > 0) with(density) { topBarHeightPx.toDp() } else 64.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("home_screen")
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .laterboxBackdropSource(topBarHazeState)
        ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {

        if (uiState.isLoading || uiState.isFirstRunEmpty) {
            Spacer(modifier = Modifier.height(topBarHeightDp))
            HomeQuickSaveLinkBar(
                url = uiState.quickSaveUrl,
                status = uiState.quickSaveStatus,
                message = uiState.quickSaveMessage,
                onUrlChange = { next -> onQuickSaveUrlChange?.invoke(next) },
                onSubmit = {
                    keyboardController?.hide()
                    if (onQuickSaveSubmit != null) onQuickSaveSubmit() else onAddLinkClick()
                },
                modifier = Modifier.padding(horizontal = spacing.base, vertical = spacing.xs)
            )

        HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.45f), thickness = spacing.hairline)
        }

        when {
            uiState.isLoading -> {
                InboxSkeletonList(
                    isHero = false,
                    modifier = Modifier.fillMaxSize()
                )
            }

            uiState.isFirstRunEmpty && uiState.isSearchActive -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomChromePadding),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyStateView(
                        title = "Nothing matched \"${uiState.searchQuery}\"",
                        subtitle = "Try another keyword across your links, watchlist, or reminders.",
                        actionText = "Clear search",
                        onActionClick = onClearSearch,
                        variant = EmptyStateVariant.NO_RESULTS
                    )
                }
            }

            uiState.isFirstRunEmpty -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomChromePadding),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                        modifier = Modifier.padding(horizontal = spacing.xl)
                    ) {
                        EmptyStateView(
                            title = "Your calm workspace awaits.",
                            subtitle = "Save articles, videos, and shows in one tap—ready offline whenever you have a moment.",
                            actionText = "+ Save your first link",
                            onActionClick = onAddLinkClick,
                            variant = EmptyStateVariant.DEFAULT
                        )
                        if (uiState.showWatchSection) {
                            LaterboxSecondaryButton(
                                text = "Explore Watch",
                                onClick = onOpenWatchTab,
                                modifier = Modifier.fillMaxWidth(0.75f)
                            )
                        }
                        if (onSeedStarterGuide != null) {
                            TextButton(onClick = onSeedStarterGuide) {
                                Text(
                                    text = "Add sample Starter Guide",
                                    style = typography.uiMedium,
                                    color = colors.accentPrimary
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("home_feed_list"),
                    contentPadding = PaddingValues(
                        top = topBarHeightDp + spacing.xs,
                        bottom = bottomChromePadding + 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.md)
                ) {
                    item(key = "home_quick_save_strip", contentType = "home_quick_save_strip") {
                        Column {
                            HomeQuickSaveLinkBar(
                                url = uiState.quickSaveUrl,
                                status = uiState.quickSaveStatus,
                                message = uiState.quickSaveMessage,
                                onUrlChange = { next -> onQuickSaveUrlChange?.invoke(next) },
                                onSubmit = {
                                    keyboardController?.hide()
                                    if (onQuickSaveSubmit != null) onQuickSaveSubmit() else onAddLinkClick()
                                },
                                modifier = Modifier.padding(horizontal = spacing.base, vertical = spacing.xs)
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.45f), thickness = spacing.hairline)
                        }
                    }
                    // 1. Recent Inbox (horizontal carousel, up to 10 recent items)
                    if (uiState.recentInbox.isNotEmpty()) {
                        item(key = "home_section_inbox", contentType = "home_inbox_carousel") {
                            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                                val badgeSuffix = if (uiState.unreadInboxCount > 0) " (${uiState.unreadInboxCount} unread)" else ""
                                HomeSectionHeader(
                                    title = "Recent Inbox$badgeSuffix",
                                    actionLabel = "Open Inbox →",
                                    onActionClick = onOpenInboxTab
                                )
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = spacing.base),
                                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                                    modifier = Modifier.testTag("home_recent_inbox_carousel")
                                ) {
                                    items(
                                        items = uiState.recentInbox.take(10),
                                        key = { "home_link_${it.id}" },
                                        contentType = { "home_inbox_card" }
                                    ) { link ->
                                        SavedLinkCard(
                                            link = link,
                                            onClick = { onLinkClick(link) },
                                            onQuickOpenClick = { onQuickOpenClick(link) },
                                            viewMode = InboxViewMode.EDITORIAL,
                                            onToggleRead = { onToggleRead(link) },
                                            onArchive = { onArchive(link) },
                                            onDelete = { onDelete(link) },
                                            isMediaReady = link.id in uiState.mediaReadyLinkIds,
                                            modifier = Modifier.width(276.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Continue Watching (shared with Watch Discover — identical card, download badge, progress & full more menu)
                    if (uiState.continueWatching.isNotEmpty()) {
                        item(key = "home_section_continue", contentType = "home_continue_section") {
                            val effectiveOfflineLookup = remember(offlineLookup, uiState.offlineMatches) {
                                if (offlineLookup !== com.laterbox.app.movies.domain.model.OfflineMediaLookup.EMPTY) {
                                    offlineLookup
                                } else {
                                    com.laterbox.app.movies.domain.model.OfflineMediaLookup.from(uiState.offlineMatches)
                                }
                            }
                            com.laterbox.app.movies.ui.LaterboxContinueWatchingSection(
                                items = uiState.continueWatching,
                                title = "Continue Watching",
                                subtitle = null,
                                offlineLookup = effectiveOfflineLookup,
                                onResume = onContinueWatchingClick,
                                onOpenDetail = { item ->
                                    onMoviePickClick(
                                        MovieTitleSummary(
                                            id = item.titleId,
                                            providerId = item.providerId,
                                            kind = item.kind,
                                            title = item.title,
                                            posterUrl = item.posterUrl,
                                            backdropUrl = item.backdropUrl
                                        )
                                    )
                                },
                                onRestartFromBeginning = onRestartContinueWatching,
                                onMarkWatched = onMarkContinueWatchingWatched,
                                onRemoveFromContinueWatching = onRemoveContinueWatching,
                                reactionForHistory = reactionForHistory,
                                onSetHistoryTitleReaction = onSetHistoryTitleReaction
                            )
                        }
                    }

                    // 3. Your Watchlist (omitted if empty; no redundant "Browse Watch ->" link)
                    if (uiState.showWatchSection && uiState.watchPicks.isNotEmpty()) {
                        item(key = "home_section_watch_picks", contentType = "home_watch_picks_section") {
                            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                                HomeSectionHeader(
                                    title = uiState.watchPicksHeading,
                                    actionLabel = null,
                                    onActionClick = null
                                )
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = spacing.base),
                                    horizontalArrangement = Arrangement.spacedBy(spacing.sm)
                                ) {
                                    items(
                                        items = uiState.watchPicks,
                                        key = { "pick_${it.stableMediaKey}" },
                                        contentType = { "home_watch_pick_card" }
                                    ) { title ->
                                        HomeWatchPickCard(
                                            item = title,
                                            onClick = { onMoviePickClick(title) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. Due & Upcoming Reminders
                    if (uiState.upcomingReminders.isNotEmpty()) {
                        item(key = "home_section_reminders_header", contentType = "section_header") {
                            HomeSectionHeader(
                                title = "Due & Upcoming",
                                actionLabel = null,
                                onActionClick = null
                            )
                        }
                        items(
                            items = uiState.upcomingReminders,
                            key = { "rem_${it.stableKey}" },
                            contentType = { "home_reminder_row" }
                        ) { reminder ->
                            HomeReminderRow(
                                reminder = reminder,
                                onClick = { onReminderClick(reminder) },
                                onDismiss = { onDismissReminder(reminder) },
                                modifier = Modifier.padding(horizontal = spacing.base)
                            )
                        }
                    }

                    // 5. Collections 2-column 4:3 Grid (capped at 4 cards on Home)
                    val homeCollections = (if (uiState.collectionPreviews.isNotEmpty()) {
                        uiState.collectionPreviews
                    } else {
                        uiState.collections.map { com.laterbox.app.domain.model.CollectionWithCount(it, 0) }
                    }).take(4)
                    if (homeCollections.isNotEmpty() && !uiState.isSearchActive) {
                        item(key = "home_section_collections", contentType = "home_collections_grid") {
                            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                                HomeSectionHeader(
                                    title = "Collections",
                                    actionLabel = if (onSeeAllCollections != null) "See all" else null,
                                    onActionClick = onSeeAllCollections
                                )
                                com.laterbox.app.ui.collections.LaterboxCollectionsGrid(
                                    collections = homeCollections,
                                    onCollectionClick = { onOpenCollection(it.collection) },
                                    cardTestTagPrefix = "home_collection_card",
                                    modifier = Modifier.padding(horizontal = spacing.base)
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        }

        val reduceMotion = com.laterbox.app.ui.theme.rememberReducedMotion()
        var showBrandIntro by remember {
            androidx.compose.runtime.mutableStateOf(!reduceMotion && !HomeHeaderIntroSession.hasPlayedBrandIntro)
        }
        LaunchedEffect(reduceMotion) {
            if (reduceMotion) {
                showBrandIntro = false
                HomeHeaderIntroSession.hasPlayedBrandIntro = true
            } else if (showBrandIntro) {
                kotlinx.coroutines.delay(HomeHeaderIntroSession.INTRO_DURATION_MS)
                showBrandIntro = false
                HomeHeaderIntroSession.hasPlayedBrandIntro = true
            }
        }

        var isHeaderSearchExpanded by remember { mutableStateOf(uiState.searchQuery.isNotBlank()) }
        var searchFieldHadFocus by remember { mutableStateOf(false) }
        val headerSearchFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }

        LaunchedEffect(isHeaderSearchExpanded) {
            if (isHeaderSearchExpanded) {
                searchFieldHadFocus = false
                runCatching { headerSearchFocusRequester.requestFocus() }
                keyboardController?.show()
            } else {
                keyboardController?.hide()
            }
        }

        val festiveState = com.laterbox.app.festive.LocalFestiveExperienceState.current
        val festiveSurfaceActive = com.laterbox.app.festive.LocalFestiveSurfaceActive.current
        val showHomeHeaderFrost = festiveSurfaceActive && festiveState.isFrostedHeaderEnabled

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .laterboxFrostedChrome(
                    hazeState = topBarHazeState,
                    baseColor = colors.surfacePrimary,
                    isDark = colors.isDark
                )
                .let { mod ->
                    with(com.laterbox.app.festive.FestiveHeaderFrostHelper) {
                        mod.applyFrost(showHomeHeaderFrost, colors.isDark)
                    }
                }
                .onSizeChanged { topBarHeightPx = it.height }
                .testTag("home_header")
        ) {
            LaterboxPrimaryTopBar(
                title = greetingTitle,
                subtitle = null,
                titleContent = {
                    androidx.compose.animation.AnimatedContent(
                        targetState = showBrandIntro,
                        transitionSpec = {
                            androidx.compose.animation.ContentTransform(
                                targetContentEnter = androidx.compose.animation.fadeIn(
                                    animationSpec = androidx.compose.animation.core.tween(320)
                                ) + androidx.compose.animation.slideInVertically(
                                    animationSpec = androidx.compose.animation.core.tween(320),
                                    initialOffsetY = { it / 4 }
                                ),
                                initialContentExit = androidx.compose.animation.fadeOut(
                                    animationSpec = androidx.compose.animation.core.tween(240)
                                ) + androidx.compose.animation.slideOutVertically(
                                    animationSpec = androidx.compose.animation.core.tween(240),
                                    targetOffsetY = { -it / 4 }
                                )
                            )
                        },
                        label = "home_header_brand_to_greeting"
                    ) { isIntro ->
                        if (isIntro) {
                            com.laterbox.app.ui.components.LaterboxBrandLockup(
                                compact = false,
                                modifier = Modifier.testTag("home_cold_start_brand_intro")
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                com.laterbox.app.festive.FestiveLaterboxBrandMark(
                                    markSize = 40.dp,
                                    cornerRadius = 10.dp,
                                    imageTestTag = "home_header_logo",
                                )
                                val titleStyle = if (greetingTitle.length > 14) {
                                    typography.editorialDisplay.copy(fontSize = 20.sp, lineHeight = 24.sp)
                                } else {
                                    typography.editorialDisplay.copy(fontSize = 22.sp, lineHeight = 26.sp)
                                }
                                com.laterbox.app.festive.FestiveRotatingHeaderLabel(
                                    primaryText = greetingTitle,
                                    primaryStyle = titleStyle,
                                    includeChristmasGreeting = false,
                                    primaryTestTag = "home_header_greeting",
                                )
                            }
                        }
                    }
                },
                extraLeadingActions = {
                    com.laterbox.app.ui.components.LaterboxIconButton(
                        iconRes = LaterboxIcons.Search,
                        contentDescription = if (isHeaderSearchExpanded) "Close search" else "Search",
                        selected = isHeaderSearchExpanded || uiState.searchQuery.isNotBlank(),
                        onClick = {
                            if (isHeaderSearchExpanded) {
                                isHeaderSearchExpanded = false
                                if (uiState.searchQuery.isNotBlank()) {
                                    onClearSearch()
                                }
                            } else {
                                isHeaderSearchExpanded = true
                            }
                        },
                        modifier = Modifier.testTag("home_header_search_toggle")
                    )
                },
                showAssistant = false,
                onAssistantClick = null,
                unreadNotificationsCount = uiState.unreadNotificationCount,
                onNotificationsClick = onNotificationHistoryClick,
                onSettingsClick = null,
                translucent = false
            )

            androidx.compose.animation.AnimatedVisibility(
                visible = isHeaderSearchExpanded || uiState.searchQuery.isNotBlank(),
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = spacing.base, end = spacing.base, bottom = spacing.sm)
                        .testTag("home_header_search_row"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val searchController = rememberSyncedTextFieldController(uiState.searchQuery)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(LaterboxShapeTokens.InputField)
                            .background(colors.surfacePrimary.copy(alpha = 0.92f))
                            .border(spacing.hairline, colors.borderSubtle, LaterboxShapeTokens.InputField)
                            .padding(horizontal = spacing.md),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(id = LaterboxIcons.Search),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = colors.textSecondary
                            )
                            Spacer(modifier = Modifier.width(spacing.sm))
                            Box(modifier = Modifier.weight(1f)) {
                                if (searchController.text.isEmpty()) {
                                    Text(
                                        text = "Search links, shows, reminders…",
                                        style = typography.bodySecondary,
                                        color = colors.textSecondary.copy(alpha = 0.72f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = searchController.text,
                                    onValueChange = { next ->
                                        searchController.onLocalTextChange(next, onSearchQueryChange)
                                    },
                                    singleLine = true,
                                    textStyle = typography.bodyPrimary.copy(color = colors.textPrimary),
                                    cursorBrush = SolidColor(colors.accentPrimary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = {
                                        keyboardController?.hide()
                                    }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(headerSearchFocusRequester)
                                        .onFocusChanged { focusState ->
                                            if (focusState.isFocused) {
                                                searchFieldHadFocus = true
                                            } else if (searchFieldHadFocus && searchController.text.isBlank()) {
                                                isHeaderSearchExpanded = false
                                            }
                                        }
                                        .testTag("home_search_input")
                                )
                            }
                            if (searchController.text.isNotEmpty() || uiState.searchQuery.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(LaterboxShapeTokens.IconButton)
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = "Clear search",
                                            onClick = { searchController.clearLocal(onClearSearch) }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(id = LaterboxIcons.Close),
                                        contentDescription = "Clear search",
                                        modifier = Modifier.size(16.dp),
                                        tint = colors.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = spacing.hairline,
                color = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.50f else 0.68f)
            )
        }
    }
}

@Composable
private fun HomeQuickSaveLinkBar(
    url: String,
    status: HomeQuickSaveStatus,
    message: String?,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val quickSaveController = rememberSyncedTextFieldController(url)
    val barShape = RoundedCornerShape(10.dp)
    val isSaving = status == HomeQuickSaveStatus.SAVING
    val borderColor = when (status) {
        HomeQuickSaveStatus.ERROR -> colors.statusDanger.copy(alpha = 0.65f)
        HomeQuickSaveStatus.SAVED, HomeQuickSaveStatus.DUPLICATE -> colors.statusSuccess.copy(alpha = 0.65f)
        else -> colors.borderSubtle
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_quick_save_bar"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(barShape)
                .background(colors.surfacePrimary)
                .border(spacing.hairline, borderColor, barShape)
                .padding(start = spacing.md, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            Icon(
                painter = painterResource(id = LaterboxIcons.Link),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.textSecondary
            )
            Box(modifier = Modifier.weight(1f)) {
                if (quickSaveController.text.isEmpty()) {
                    Text(
                        text = "Paste a link to save…",
                        style = typography.bodySecondary,
                        color = colors.textSecondary.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = quickSaveController.text,
                    onValueChange = { next ->
                        quickSaveController.onLocalTextChange(next, onUrlChange)
                    },
                    singleLine = true,
                    enabled = !isSaving,
                    textStyle = typography.bodyPrimary.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentPrimary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_quick_save_input")
                )
            }
            Surface(
                onClick = onSubmit,
                enabled = !isSaving,
                shape = RoundedCornerShape(8.dp),
                color = colors.accentPrimary,
                contentColor = Color.White,
                modifier = Modifier
                    .height(36.dp)
                    .testTag("home_quick_save_submit")
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isSaving) "Saving…" else "Save Link",
                        style = typography.uiMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
        }
        if (!message.isNullOrBlank()) {
            val messageColor = when (status) {
                HomeQuickSaveStatus.ERROR -> colors.statusDanger
                HomeQuickSaveStatus.SAVED, HomeQuickSaveStatus.DUPLICATE -> colors.statusSuccess
                else -> colors.textSecondary
            }
            Text(
                text = message,
                style = typography.metaText,
                color = messageColor,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .testTag("home_quick_save_message")
            )
        }
    }
}

@Composable
private fun HomeSectionHeader(
    title: String,
    actionLabel: String?,
    onActionClick: (() -> Unit)?
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.base),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
        )
        if (actionLabel != null && onActionClick != null) {
            TextButton(
                onClick = onActionClick,
                contentPadding = PaddingValues(horizontal = spacing.xs, vertical = 4.dp)
            ) {
                Text(
                    text = actionLabel,
                    style = typography.uiMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary
                )
            }
        }
    }
}

@Composable
private fun HomeReminderRow(
    reminder: HomeReminderItem,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val formattedTime = remember(reminder.triggerAtMs) {
        ReminderPresets.formatReminderTime(reminder.triggerAtMs)
    }

    Surface(
        onClick = onClick,
        shape = LaterboxShapeTokens.Card,
        color = if (reminder.isOverdue) colors.statusWarningContainer else colors.surfacePrimary,
        border = BorderStroke(
            width = spacing.hairline,
            color = if (reminder.isOverdue) colors.statusWarning.copy(alpha = 0.4f) else colors.borderSubtle
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_reminder_row_${reminder.stableKey}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = spacing.md, end = spacing.xs, top = spacing.sm, bottom = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            Icon(
                painter = painterResource(id = LaterboxIcons.Bell),
                contentDescription = null,
                tint = if (reminder.isOverdue) colors.statusWarning else colors.accentPrimary,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = reminder.title,
                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (reminder.isOverdue) "Due · $formattedTime · ${reminder.subtitle}" else "$formattedTime · ${reminder.subtitle}",
                    style = typography.metaText,
                    color = if (reminder.isOverdue) colors.statusWarning else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(LaterboxShapeTokens.IconButton)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Dismiss reminder",
                        onClick = onDismiss
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = LaterboxIcons.Close),
                    contentDescription = "Dismiss reminder",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun HomeWatchPickCard(
    item: MovieTitleSummary,
    onClick: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val context = LocalContext.current
    val posterUrl = item.posterUrl?.takeIf { it.startsWith("http", true) }
    val posterRequest = remember(posterUrl, context) {
        posterUrl?.let {
            ImageRequest.Builder(context)
                .data(it)
                .crossfade(false)
                .size(240, 360)
                .precision(coil.size.Precision.INEXACT)
                .diskCacheKey(it)
                .memoryCacheKey("${it}_240x360")
                .build()
        }
    }

    Column(
        modifier = Modifier
            .width(116.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("home_watch_pick_${item.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(LaterboxShapeTokens.MediaPoster)
                .background(colors.surfaceSecondary)
                .border(spacing.hairline, colors.borderSubtle, LaterboxShapeTokens.MediaPoster),
            contentAlignment = Alignment.Center
        ) {
            if (posterRequest != null) {
                AsyncImage(
                    model = posterRequest,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = item.title.take(2).uppercase(),
                    style = typography.titleSmall,
                    color = colors.textSecondary
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = item.title,
            style = typography.uiMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        item.releaseYear?.let { year ->
            Text(
                text = "$year · ${item.kind.label}",
                style = typography.metaText.copy(fontSize = 11.sp),
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
