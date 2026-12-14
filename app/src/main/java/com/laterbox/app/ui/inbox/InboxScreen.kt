package com.laterbox.app.ui.inbox

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.text.style.TextOverflow
import com.laterbox.app.intelligence.LinkCollectionSuggestion
import com.laterbox.app.intelligence.ResurfacedLinkSuggestion
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.laterbox.app.capture.ClipboardSuggestion
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.data.preferences.InboxViewMode
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.ui.components.DateGroupHeader
import com.laterbox.app.ui.components.DateGrouper
import com.laterbox.app.ui.components.EmptyStateView
import com.laterbox.app.ui.components.InboxSkeletonList
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxShapeTokens
import com.laterbox.app.ui.components.LaterboxTabHeader
import com.laterbox.app.ui.components.SavedLinkCard
import com.laterbox.app.ui.onboarding.OnboardingSheet
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.launch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.TextButton
import com.laterbox.app.ui.components.LaterboxConfirmDialog
import com.laterbox.app.ui.components.LaterboxHazeHelper
import com.laterbox.app.ui.components.laterboxBackdropSource
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.laterbox.app.ui.components.laterboxFrostedChrome
import com.laterbox.app.ui.components.rememberLaterboxHazeState
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun InboxScreen(
    uiState: InboxUiState,
    onSearchQueryChange: (String) -> Unit,
    onSearchSubmit: (String) -> Unit = {},
    onClearSearch: () -> Unit,
    onFilterContentType: (ContentType?) -> Unit,
    onFilterDateRange: (DateRangeFilter) -> Unit,
    onFilterQuickFilter: (InboxQuickFilter) -> Unit = {},
    onSelectTabScope: (InboxTabScope) -> Unit = {},
    onOpenArchive: (() -> Unit)? = null,
    onArchiveAllRead: () -> Unit = {},
    onLinkClick: (SavedLink) -> Unit,
    onQuickOpenClick: (SavedLink) -> Unit,
    onAddLinkClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onNotificationHistoryClick: () -> Unit = {},
    onAssistantClick: () -> Unit = {},
    showAssistantButton: Boolean = true,
    onToggleViewMode: () -> Unit,
    onRefresh: () -> Unit,
    onCompleteOnboarding: () -> Unit,
    onCompleteOnboardingWithOptions: ((Boolean, String?) -> Unit)? = null,
    onSeedStarterGuide: (() -> Unit)? = null,
    onToggleRead: (SavedLink) -> Unit,
    onArchive: (SavedLink) -> Unit,
    onRestore: (SavedLink) -> Unit = {},
    onDelete: (SavedLink) -> Unit,
    onToggleSelectLink: (Long) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onClearSelection: () -> Unit = {},
    onArchiveSelected: () -> Unit = {},
    onToggleReadSelected: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    onCheckClipboard: (ClipboardManager?) -> Unit = {},
    onSaveClipboardSuggestion: (ClipboardSuggestion) -> Unit = {},
    onDismissClipboardSuggestion: (ClipboardSuggestion) -> Unit = {},
    onMenuClick: (() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    bottomComposerHeightPx: Int = 0,
    remoteConfig: com.laterbox.app.remoteconfig.RemoteConfigSnapshot = com.laterbox.app.remoteconfig.RemoteConfigSnapshot.default(),
    dismissedAnnouncementIds: Set<String> = emptySet(),
    onRemoteAction: (String) -> Unit = {},
    onDismissRemoteAnnouncement: (String) -> Unit = {},
    onOpenResurfacedLink: (ResurfacedLinkSuggestion) -> Unit = {},
    onDismissResurfacedLink: (SavedLink) -> Unit = {},
    onAcceptCollectionSuggestion: (LinkCollectionSuggestion) -> Unit = {},
    onDismissCollectionSuggestion: (LinkCollectionSuggestion) -> Unit = {},
    scrollToTopSignal: Flow<Unit> = emptyFlow(),
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current

    BackHandler(enabled = uiState.isSelectionMode) {
        onClearSelection()
    }

    var showDeleteConfirmDialog by remember { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        val clipboard = runCatching {
            context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        }.getOrNull()
        onCheckClipboard(clipboard)
        onPauseOrDispose {}
    }

    var showDateFilterRow by rememberSaveable { mutableStateOf(false) }
    var collapsedGroups by rememberSaveable { mutableStateOf(setOf<String>()) }

    var scrollJob by remember { mutableStateOf<Job?>(null) }
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    var headerOffsetPx by rememberSaveable { mutableFloatStateOf(0f) }
    var pendingViewModeAnchor by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(scrollToTopSignal, listState) {
        scrollToTopSignal.collect {
            scrollJob?.cancel()
            headerOffsetPx = 0f
            listState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(headerHeightPx) {
        if (headerHeightPx > 0f) {
            val clamped = headerOffsetPx.coerceIn(-headerHeightPx, 0f)
            if (clamped != headerOffsetPx) {
                headerOffsetPx = clamped
            }
        }
    }

    LaunchedEffect(uiState.viewMode) {
        val anchor = pendingViewModeAnchor
        if (anchor != null) {
            pendingViewModeAnchor = null
            runCatching { listState.scrollToItem(anchor.first, anchor.second) }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        }
            .distinctUntilChanged()
            .collect { atTop ->
                if (atTop) {
                    headerOffsetPx = 0f
                }
            }
    }

    val isScrolled by remember {
        derivedStateOf {
            headerHeightPx > 0f && headerOffsetPx <= -headerHeightPx + 10f
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val delta = available.y
                if (delta < 0f && headerHeightPx > 0f && headerOffsetPx > -headerHeightPx) {
                    val newOffset = (headerOffsetPx + delta).coerceIn(-headerHeightPx, 0f)
                    val consumed = newOffset - headerOffsetPx
                    headerOffsetPx = newOffset
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val delta = available.y
                if (delta > 0f && headerHeightPx > 0f && headerOffsetPx < 0f) {
                    val newOffset = (headerOffsetPx + delta).coerceIn(-headerHeightPx, 0f)
                    val consumedY = newOffset - headerOffsetPx
                    headerOffsetPx = newOffset
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }
        }
    }

    val showJumpToTop by remember {
        derivedStateOf {
            (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) && listState.firstVisibleItemIndex >= 3
        }
    }

    if (showDeleteConfirmDialog) {
        LaterboxConfirmDialog(
            title = "Delete ${uiState.selectedCount} ${if (uiState.selectedCount == 1) "link" else "links"}?",
            message = "This permanently removes the selected links and any downloaded media from your device.",
            confirmText = "Delete",
            onConfirm = {
                showDeleteConfirmDialog = false
                onDeleteSelected()
            },
            onDismiss = { showDeleteConfirmDialog = false }
        )
    }

    val topBarHazeState = rememberLaterboxHazeState()
    var topChromeExpandedHeightPx by remember { mutableIntStateOf(0) }
    val chromeDensity = LocalDensity.current
    val topChromeHeightDp = with(chromeDensity) {
        if (topChromeExpandedHeightPx > 0) topChromeExpandedHeightPx.toDp() else 176.dp
    }
    val bottomChromePadding = LaterboxTheme.bottomChromePadding

    val inboxTopChromeContent: @Composable () -> Unit = {
        if (uiState.isSelectionMode) {
            // Contextual Selection Toolbar inside the frosted chrome surface
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.base, vertical = spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Close,
                    contentDescription = "Cancel selection",
                    onClick = onClearSelection
                )
                Spacer(modifier = Modifier.width(spacing.xs))
                Text(
                    text = "${uiState.selectedCount} selected",
                    style = typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onSelectAll,
                    contentPadding = PaddingValues(horizontal = spacing.xs)
                ) {
                    Text(
                        text = "Select all",
                        style = typography.buttonLabel.copy(color = colors.accentPrimary)
                    )
                }

                val selectedLinks = remember(uiState.links, uiState.selectedLinkIds) {
                    uiState.links.filter { it.id in uiState.selectedLinkIds }
                }
                val readCount = selectedLinks.count { it.isRead }
                val allRead = selectedLinks.isNotEmpty() && readCount == selectedLinks.size

                LaterboxIconButton(
                    iconRes = if (allRead) LaterboxIcons.ViewList else LaterboxIcons.Check,
                    contentDescription = if (allRead) "Mark as unread" else "Mark as read",
                    onClick = onToggleReadSelected
                )
                Spacer(modifier = Modifier.width(spacing.xs))
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Archive,
                    contentDescription = "Archive selected",
                    onClick = onArchiveSelected
                )
                Spacer(modifier = Modifier.width(spacing.xs))
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Delete,
                    contentDescription = "Delete selected",
                    onClick = { showDeleteConfirmDialog = true }
                )
            }
        } else {
            var isHeaderSearchExpanded by remember {
                mutableStateOf(uiState.searchQuery.isNotBlank() || uiState.activeDateRangeFilter != DateRangeFilter.ALL)
            }
            var inboxSearchHadFocus by remember { mutableStateOf(false) }
            val inboxSearchFocusRequester = remember { FocusRequester() }

            LaunchedEffect(isHeaderSearchExpanded) {
                if (isHeaderSearchExpanded) {
                    inboxSearchHadFocus = false
                    runCatching { inboxSearchFocusRequester.requestFocus() }
                    keyboardController?.show()
                } else {
                    keyboardController?.hide()
                }
            }

            com.laterbox.app.ui.components.LaterboxPrimaryTopBar(
                title = "Inbox",
                subtitle = null,
                titleContent = {
                    com.laterbox.app.ui.components.LaterboxBrandLockup(
                        compact = false,
                        modifier = Modifier.testTag("inbox_brand_lockup")
                    )
                },
                extraLeadingActions = {
                    LaterboxIconButton(
                        iconRes = LaterboxIcons.Search,
                        contentDescription = if (isHeaderSearchExpanded) "Close search" else "Search inbox",
                        selected = isHeaderSearchExpanded || uiState.searchQuery.isNotBlank() || uiState.activeDateRangeFilter != DateRangeFilter.ALL,
                        onClick = {
                            if (isHeaderSearchExpanded) {
                                isHeaderSearchExpanded = false
                                showDateFilterRow = false
                                if (uiState.searchQuery.isNotBlank()) {
                                    onClearSearch()
                                }
                            } else {
                                isHeaderSearchExpanded = true
                            }
                        },
                        modifier = Modifier.testTag("inbox_header_search_toggle")
                    )
                    LaterboxIconButton(
                        iconRes = LaterboxIcons.Archive,
                        contentDescription = "Archive",
                        selected = uiState.activeTabScope == InboxTabScope.ARCHIVE,
                        onClick = {
                            if (onOpenArchive != null) {
                                onOpenArchive()
                            } else {
                                onSelectTabScope(InboxTabScope.ARCHIVE)
                            }
                        },
                        modifier = Modifier.testTag("inbox_header_archive_button")
                    )
                },
                onQuickSaveClick = null,
                showAssistant = false,
                onAssistantClick = null,
                unreadNotificationsCount = uiState.unreadNotificationCount,
                onNotificationsClick = onNotificationHistoryClick,
                onSettingsClick = null,
                translucent = false
            )

            // Expandable Search + Date Filter inside header
            AnimatedVisibility(
                visible = isHeaderSearchExpanded || uiState.searchQuery.isNotBlank() || uiState.activeDateRangeFilter != DateRangeFilter.ALL,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inbox_header_search_section")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.base, vertical = spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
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

                                val inboxSearchController = com.laterbox.app.ui.components.rememberSyncedTextFieldController(uiState.searchQuery)
                                Box(modifier = Modifier.weight(1f)) {
                                    if (inboxSearchController.text.isEmpty()) {
                                        Text(
                                            text = "Search links, titles, notes...",
                                            style = typography.bodySecondary,
                                            color = colors.textSecondary.copy(alpha = 0.7f)
                                        )
                                    }
                                    BasicTextField(
                                        value = inboxSearchController.text,
                                        onValueChange = { next ->
                                            inboxSearchController.onLocalTextChange(next, onSearchQueryChange)
                                        },
                                        singleLine = true,
                                        textStyle = typography.bodyPrimary.copy(color = colors.textPrimary),
                                        cursorBrush = SolidColor(colors.accentPrimary),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = {
                                            keyboardController?.hide()
                                            onSearchSubmit(inboxSearchController.text)
                                        }),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(inboxSearchFocusRequester)
                                            .onFocusChanged { focusState ->
                                                if (focusState.isFocused) {
                                                    inboxSearchHadFocus = true
                                                } else if (
                                                    inboxSearchHadFocus &&
                                                    inboxSearchController.text.isBlank() &&
                                                    uiState.activeDateRangeFilter == DateRangeFilter.ALL &&
                                                    !showDateFilterRow
                                                ) {
                                                    isHeaderSearchExpanded = false
                                                }
                                            }
                                            .testTag("inbox_search_input")
                                    )
                                }

                                if (inboxSearchController.text.isNotEmpty() || uiState.searchQuery.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(LaterboxShapeTokens.IconButton)
                                            .clickable(
                                                role = Role.Button,
                                                onClickLabel = "Clear search",
                                                onClick = { inboxSearchController.clearLocal(onClearSearch) }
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

                        Spacer(modifier = Modifier.width(spacing.xs))

                        // Date Filter Toggle Button paired with expanded Search
                        LaterboxIconButton(
                            iconRes = LaterboxIcons.Filter,
                            contentDescription = "Filter by date",
                            selected = showDateFilterRow || uiState.activeDateRangeFilter != DateRangeFilter.ALL,
                            onClick = { showDateFilterRow = !showDateFilterRow },
                            modifier = Modifier.testTag("inbox_date_filter_toggle")
                        )
                    }

                    AnimatedVisibility(
                        visible = showDateFilterRow || uiState.activeDateRangeFilter != DateRangeFilter.ALL,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = spacing.base, vertical = spacing.xxs)
                                .testTag("inbox_date_filter_chips"),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                        ) {
                            DateRangeFilter.entries.forEach { filter ->
                                FilterChip(
                                    text = filter.label,
                                    isSelected = uiState.activeDateRangeFilter == filter,
                                    onClick = { onFilterDateRange(filter) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Responsive Quick Filters + View Mode Toggle on the same row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.base, vertical = spacing.xs)
                .testTag("inbox_quick_filters_row"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    text = "All",
                    isSelected = uiState.activeFilterType == null && uiState.activeQuickFilter == InboxQuickFilter.ALL,
                    onClick = {
                        onFilterContentType(null)
                        if (uiState.activeQuickFilter != InboxQuickFilter.ALL) {
                            onFilterQuickFilter(InboxQuickFilter.ALL)
                        }
                    }
                )
                FilterChip(
                    text = if (uiState.unreadInboxCount > 0) "Unread (${uiState.unreadInboxCount})" else InboxQuickFilter.UNREAD.label,
                    isSelected = uiState.activeQuickFilter == InboxQuickFilter.UNREAD,
                    onClick = { onFilterQuickFilter(InboxQuickFilter.UNREAD) }
                )
                FilterChip(
                    text = InboxQuickFilter.MEDIA_READY.label,
                    isSelected = uiState.activeQuickFilter == InboxQuickFilter.MEDIA_READY,
                    onClick = { onFilterQuickFilter(InboxQuickFilter.MEDIA_READY) }
                )
                FilterChip(
                    text = InboxQuickFilter.SCHEDULED.label,
                    isSelected = uiState.activeQuickFilter == InboxQuickFilter.SCHEDULED,
                    onClick = { onFilterQuickFilter(InboxQuickFilter.SCHEDULED) }
                )
                FilterChip(
                    text = "Articles",
                    isSelected = uiState.activeFilterType == ContentType.ARTICLE,
                    onClick = { onFilterContentType(ContentType.ARTICLE) }
                )
                FilterChip(
                    text = "Videos",
                    isSelected = uiState.activeFilterType == ContentType.VIDEO,
                    onClick = { onFilterContentType(ContentType.VIDEO) }
                )
                FilterChip(
                    text = "Discussions",
                    isSelected = uiState.activeFilterType == ContentType.DISCUSSION,
                    onClick = { onFilterContentType(ContentType.DISCUSSION) }
                )
                FilterChip(
                    text = "Products",
                    isSelected = uiState.activeFilterType == ContentType.PRODUCT,
                    onClick = { onFilterContentType(ContentType.PRODUCT) }
                )
                FilterChip(
                    text = "Websites",
                    isSelected = uiState.activeFilterType == ContentType.WEBSITE,
                    onClick = { onFilterContentType(ContentType.WEBSITE) }
                )
                if (uiState.activeTabScope != InboxTabScope.ARCHIVE && uiState.readInboxCount > 0) {
                    Box(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(LaterboxShapeTokens.Chip)
                            .background(colors.accentContainer.copy(alpha = 0.7f))
                            .border(spacing.hairline, colors.accentPrimary.copy(alpha = 0.35f), LaterboxShapeTokens.Chip)
                            .clickable(role = Role.Button, onClick = onArchiveAllRead)
                            .padding(horizontal = spacing.md)
                            .testTag("inbox_archive_read_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Archive read (${uiState.readInboxCount})",
                            style = typography.uiMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = colors.accentPrimary
                        )
                    }
                }
            }

            if (!uiState.isSelectionMode) {
                Spacer(modifier = Modifier.width(spacing.xs))
                val viewToggleDesc = when (uiState.viewMode) {
                    InboxViewMode.HERO -> "Hero view (tap for compact)"
                    InboxViewMode.COMPACT -> "Compact view (tap for editorial)"
                    InboxViewMode.EDITORIAL -> "Editorial view (tap for hero)"
                }
                LaterboxIconButton(
                    iconRes = if (uiState.viewMode == InboxViewMode.COMPACT) LaterboxIcons.ViewCard else LaterboxIcons.ViewList,
                    contentDescription = viewToggleDesc,
                    selected = uiState.viewMode != InboxViewMode.HERO,
                    onClick = {
                        pendingViewModeAnchor =
                            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
                        onToggleViewMode()
                    },
                    modifier = Modifier.testTag("inbox_view_mode_toggle")
                )
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .nestedScroll(nestedScrollConnection)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .laterboxBackdropSource(topBarHazeState)
        ) {
            // Main Content Area with Pull-to-Refresh (scrolls full-bleed beneath floating frosted chrome)
            PullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    uiState.isLoading -> {
                        InboxSkeletonList(
                            isHero = uiState.viewMode == InboxViewMode.HERO,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = topChromeHeightDp)
                        )
                    }

                    uiState.isEmpty -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(top = topChromeHeightDp, bottom = bottomChromePadding),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            when (uiState.activeTabScope) {
                                InboxTabScope.ARCHIVE -> EmptyStateView(
                                    title = "Nothing archived yet",
                                    subtitle = "Archived links stay searchable and ready to restore anytime.",
                                    actionText = "Show Inbox",
                                    onActionClick = { onSelectTabScope(InboxTabScope.ALL) }
                                )
                                InboxTabScope.UNREAD -> EmptyStateView(
                                    title = "All caught up",
                                    subtitle = "Everything in your inbox has been marked read.",
                                    actionText = "Show All",
                                    onActionClick = { onSelectTabScope(InboxTabScope.ALL) }
                                )
                                InboxTabScope.ALL -> {
                                    EmptyStateView(
                                        title = "Nothing saved. Yet.",
                                        subtitle = "Share links from any app to save them here.",
                                        actionText = "+ Add link manually",
                                        onActionClick = onAddLinkClick
                                    )
                                    if (onSeedStarterGuide != null) {
                                        TextButton(onClick = onSeedStarterGuide) {
                                            Text(
                                                text = "Try a sample guide",
                                                style = typography.uiMedium,
                                                color = colors.accentPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    uiState.isSearchEmpty -> {
                        val filterLabel = when (uiState.activeFilterType) {
                            ContentType.ARTICLE -> "articles"
                            ContentType.VIDEO -> "videos"
                            ContentType.DISCUSSION -> "discussions"
                            ContentType.PRODUCT -> "products"
                            ContentType.WEBSITE -> "websites"
                            null -> null
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(top = topChromeHeightDp, bottom = bottomChromePadding),
                            verticalArrangement = Arrangement.Center
                        ) {
                            EmptyStateView(
                                title = if (filterLabel != null && uiState.searchQuery.isBlank()) {
                                    "No ${filterLabel.replaceFirstChar { it.uppercase() }} saved"
                                } else {
                                    "No matching links"
                                },
                                subtitle = if (uiState.searchQuery.isNotBlank() && filterLabel != null) {
                                    "No $filterLabel matching \"${uiState.searchQuery}\""
                                } else if (uiState.searchQuery.isNotBlank()) {
                                    "Nothing saved matching \"${uiState.searchQuery}\""
                                } else if (filterLabel != null) {
                                    "You don't have any links categorized as $filterLabel yet."
                                } else if (uiState.activeQuickFilter != InboxQuickFilter.ALL) {
                                    "No links match the ${uiState.activeQuickFilter.label} filter."
                                } else {
                                    "No links found for this filter."
                                },
                                variant = com.laterbox.app.ui.components.EmptyStateVariant.NO_RESULTS,
                                actionText = "Show all links",
                                onActionClick = {
                                    onClearSearch()
                                    onFilterContentType(null)
                                    onFilterDateRange(DateRangeFilter.ALL)
                                    onFilterQuickFilter(InboxQuickFilter.ALL)
                                }
                            )
                        }
                    }

                    else -> {
                        val groupedLinks = remember(uiState.links) {
                            DateGrouper.groupLinks(uiState.links.distinctBy { it.id })
                        }

                        val density = LocalDensity.current
                        val composerDp = with(density) { bottomComposerHeightPx.toDp() }
                        val listBottomClearance = maxOf(
                            bottomChromePadding + 16.dp,
                            if (bottomComposerHeightPx > 0) composerDp + 12.dp else 24.dp
                        )

                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = spacing.base,
                                end = spacing.base,
                                top = topChromeHeightDp + spacing.xs,
                                bottom = listBottomClearance
                            )
                        ) {
                            // Background Metadata Sync Banner (Quiet editorial bar)
                            if (uiState.pendingMetadataCount > 0) {
                                item(
                                    key = "inbox_pending_metadata_banner",
                                    contentType = "pending_metadata_banner"
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = spacing.xs)
                                            .background(colors.accentContainer.copy(alpha = 0.5f))
                                            .padding(horizontal = spacing.base, vertical = spacing.xxs),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(10.dp),
                                            strokeWidth = 1.5.dp,
                                            color = colors.accentPrimary
                                        )
                                        Spacer(modifier = Modifier.width(spacing.xs))
                                        Text(
                                            text = "Enriching ${uiState.pendingMetadataCount} ${if (uiState.pendingMetadataCount == 1) "link" else "links"} in the background…",
                                            style = typography.metaText,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                            }

                            // Foreground Clipboard Suggestion Banner
                            uiState.clipboardSuggestion?.let { suggestion ->
                                item(
                                    key = "inbox_clipboard_banner",
                                    contentType = "clipboard_suggestion_banner"
                                ) {
                                    ClipboardSuggestionBanner(
                                        suggestion = suggestion,
                                        onSave = { onSaveClipboardSuggestion(suggestion) },
                                        onDismiss = { onDismissClipboardSuggestion(suggestion) }
                                    )
                                }
                            }

                            val inboxComponents = remoteConfig.componentsForSurface(
                                com.laterbox.app.remoteconfig.RemoteUiSurface.INBOX
                            ).filter { it.visible }
                            inboxComponents.forEach { comp ->
                                when (comp.type) {
                                    com.laterbox.app.ai.RemoteCapabilities.TYPE_ANNOUNCEMENT_BANNER -> Unit
                                    com.laterbox.app.ai.RemoteCapabilities.TYPE_FEATURED_CALLOUT_CARD -> {
                                        item(
                                            key = "remote_sdui_callout_${comp.id}",
                                            contentType = "remote_sdui_callout"
                                        ) {
                                            com.laterbox.app.remoteconfig.RemoteFeaturedCalloutCard(
                                                component = comp,
                                                onActionClick = onRemoteAction,
                                                modifier = Modifier.padding(top = 6.dp, bottom = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (!uiState.isSelectionMode && uiState.resurfacedLinks.isNotEmpty()) {
                                item(
                                    key = "inbox_resurfacer_strip",
                                    contentType = "resurfacer_strip"
                                ) {
                                    InboxResurfacerStrip(
                                        suggestions = uiState.resurfacedLinks,
                                        onOpen = { suggestion ->
                                            onOpenResurfacedLink(suggestion)
                                            onLinkClick(suggestion.link)
                                        },
                                        onDismiss = onDismissResurfacedLink
                                    )
                                }
                            }

                            if (!uiState.isSelectionMode && uiState.collectionSuggestions.isNotEmpty()) {
                                val topCollectionSuggestion = uiState.collectionSuggestions.first()
                                item(
                                    key = "inbox_collection_suggestion_${topCollectionSuggestion.link.id}_${topCollectionSuggestion.collection.id}",
                                    contentType = "collection_suggestion_banner"
                                ) {
                                    InboxCollectionSuggestionBanner(
                                        suggestion = topCollectionSuggestion,
                                        onAccept = { onAcceptCollectionSuggestion(topCollectionSuggestion) },
                                        onDismiss = { onDismissCollectionSuggestion(topCollectionSuggestion) }
                                    )
                                }
                            }

                            groupedLinks.forEach { group ->
                                stickyHeader(key = "header_${group.title}", contentType = "date_header") {
                                    val isCollapsed = collapsedGroups.contains(group.title)
                                    DateGroupHeader(
                                        title = group.title,
                                        count = group.links.size,
                                        isCollapsed = isCollapsed,
                                        onToggleCollapse = {
                                            collapsedGroups = if (isCollapsed) {
                                                collapsedGroups - group.title
                                            } else {
                                                collapsedGroups + group.title
                                            }
                                        }
                                    )
                                }

                                if (!collapsedGroups.contains(group.title)) {
                                    itemsIndexed(
                                        items = group.links,
                                        key = { _, it -> it.id },
                                        contentType = { _, it -> com.laterbox.app.ui.components.savedLinkCardContentType(it, uiState.viewMode) }
                                    ) { index, link ->
                                        val cardShape = if (index == 0) {
                                            RoundedCornerShape(
                                                topStart = 0.dp,
                                                topEnd = 16.dp,
                                                bottomStart = 16.dp,
                                                bottomEnd = 16.dp
                                            )
                                        } else {
                                            LaterboxShapeTokens.Card
                                        }
                                        SavedLinkCard(
                                            link = link,
                                            onClick = {
                                                if (uiState.isSelectionMode) {
                                                    onToggleSelectLink(link.id)
                                                } else {
                                                    onLinkClick(link)
                                                }
                                            },
                                            onQuickOpenClick = { onQuickOpenClick(link) },
                                            viewMode = uiState.viewMode,
                                            shape = cardShape,
                                            modifier = Modifier.padding(bottom = spacing.sm),
                                            onToggleRead = { onToggleRead(link) },
                                            onArchive = {
                                                if (link.isArchived) onRestore(link) else onArchive(link)
                                            },
                                            onDelete = { onDelete(link) },
                                            isMediaReady = link.id in uiState.mediaReadyLinkIds,
                                            isSelected = link.id in uiState.selectedLinkIds,
                                            isInSelectionMode = uiState.isSelectionMode,
                                            onLongClick = { onToggleSelectLink(link.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Frosted Top Chrome (samples backdrop source directly behind it)
        val inboxFestiveState = com.laterbox.app.festive.LocalFestiveExperienceState.current
        val inboxFestiveSurfaceActive = com.laterbox.app.festive.LocalFestiveSurfaceActive.current
        val showInboxHeaderFrost = inboxFestiveSurfaceActive && inboxFestiveState.isFrostedHeaderEnabled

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
                        mod.applyFrost(showInboxHeaderFrost, colors.isDark)
                    }
                }
                .then(
                    LaterboxHazeHelper.measureHeight { measured ->
                        if (headerOffsetPx == 0f || topChromeExpandedHeightPx == 0) {
                            topChromeExpandedHeightPx = measured
                        }
                    }
                )
                .testTag("inbox_frosted_header")
        ) {
            inboxTopChromeContent()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(colors.borderSubtle.copy(alpha = 0.55f))
            )
        }

        // Jump to Top (positioned cleanly above bottom chrome bar, hidden while keyboard is open)
        if (!uiState.isSelectionMode) {
            val density = LocalDensity.current
            val composerDp = with(density) { bottomComposerHeightPx.toDp() }
            val isImeVisible = WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
            val jumpBottomClearance = maxOf(
                LaterboxTheme.bottomChromePadding + 16.dp,
                if (bottomComposerHeightPx > 0) composerDp + 12.dp else 20.dp
            )
            AnimatedVisibility(
                visible = showJumpToTop && !isImeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = jumpBottomClearance)
                    .testTag("inbox_jump_to_top")
            ) {
                Surface(
                    onClick = {
                        scrollJob?.cancel()
                        scrollJob = coroutineScope.launch {
                            if (listState.firstVisibleItemIndex > 2) {
                                listState.scrollToItem(2)
                            }
                            listState.animateScrollToItem(0)
                        }
                    },
                    shape = CircleShape,
                    color = colors.surfaceElevated,
                    contentColor = colors.accentPrimary,
                    shadowElevation = 4.dp,
                    border = BorderStroke(spacing.hairline, colors.borderSubtle),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(id = LaterboxIcons.ChevronDown),
                            contentDescription = "Jump to top",
                            modifier = Modifier
                                .size(20.dp)
                                .graphicsLayer(rotationZ = 180f),
                            tint = colors.accentPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChip(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    com.laterbox.app.ui.components.LaterboxFilterChip(
        text = text,
        isSelected = isSelected,
        onClick = onClick
    )
}

@Composable
private fun ClipboardSuggestionBanner(
    suggestion: ClipboardSuggestion,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.base, vertical = spacing.xs)
            .clip(LaterboxShapeTokens.Card)
            .background(colors.surfaceElevated)
            .border(spacing.hairline, colors.borderSubtle, LaterboxShapeTokens.Card)
            .padding(horizontal = spacing.md, vertical = spacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(id = LaterboxIcons.Globe),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = colors.accentPrimary
            )
            Spacer(modifier = Modifier.width(spacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Save link from clipboard?",
                    style = typography.bodyPrimary.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                    color = colors.textPrimary
                )
                Text(
                    text = suggestion.domain,
                    style = typography.metaText,
                    color = colors.textSecondary,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.width(spacing.sm))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(spacing.radiusSmall))
                    .background(colors.accentPrimary)
                    .clickable(role = Role.Button, onClick = onSave)
                    .padding(horizontal = spacing.md, vertical = spacing.xs)
            ) {
                Text(
                    text = "Save",
                    style = typography.buttonLabel.copy(
                        color = colors.backgroundPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                )
            }
            Spacer(modifier = Modifier.width(spacing.xs))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(LaterboxShapeTokens.IconButton)
                    .clickable(role = Role.Button, onClickLabel = "Dismiss", onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = LaterboxIcons.Close),
                    contentDescription = "Dismiss",
                    modifier = Modifier.size(16.dp),
                    tint = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun InboxResurfacerStrip(
    suggestions: List<ResurfacedLinkSuggestion>,
    onOpen: (ResurfacedLinkSuggestion) -> Unit,
    onDismiss: (SavedLink) -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = spacing.xs, bottom = spacing.sm)
            .testTag("inbox_resurfacer_strip"),
        verticalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        Text(
            text = "Pick back up",
            style = typography.metaText.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            items(
                items = suggestions,
                key = { "resurface_${it.link.id}" }
            ) { item ->
                Surface(
                    shape = LaterboxShapeTokens.Card,
                    color = colors.surfacePrimary,
                    border = BorderStroke(0.75.dp, colors.borderSubtle),
                    modifier = Modifier
                        .width(236.dp)
                        .clickable(role = Role.Button) { onOpen(item) }
                        .testTag("inbox_resurface_card_${item.link.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = item.link.title.ifBlank { item.link.domain },
                                style = typography.uiMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.rationale,
                                style = typography.metaText.copy(fontSize = 11.sp),
                                color = colors.accentPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(spacing.xxs))
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(LaterboxShapeTokens.IconButton)
                                .clickable(role = Role.Button, onClickLabel = "Dismiss suggestion") {
                                    onDismiss(item.link)
                                }
                                .testTag("inbox_resurface_dismiss_${item.link.id}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(id = LaterboxIcons.Close),
                                contentDescription = "Dismiss",
                                modifier = Modifier.size(14.dp),
                                tint = colors.textSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxCollectionSuggestionBanner(
    suggestion: LinkCollectionSuggestion,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Surface(
        shape = LaterboxShapeTokens.Card,
        color = colors.surfacePrimary,
        border = BorderStroke(0.75.dp, colors.accentPrimary.copy(alpha = 0.28f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = spacing.sm)
            .testTag("inbox_collection_suggestion_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Add \"${suggestion.link.title.ifBlank { suggestion.link.domain }}\" to \"${suggestion.collection.name}\"?",
                    style = typography.uiMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = suggestion.rationale,
                    style = typography.metaText.copy(fontSize = 11.sp),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(spacing.xs))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(spacing.radiusSmall))
                    .background(colors.accentPrimary)
                    .clickable(role = Role.Button, onClick = onAccept)
                    .padding(horizontal = spacing.sm, vertical = spacing.xs)
                    .testTag("inbox_collection_accept_${suggestion.link.id}")
            ) {
                Text(
                    text = "Add",
                    style = typography.buttonLabel.copy(
                        color = colors.backgroundPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                )
            }
            Spacer(modifier = Modifier.width(spacing.xxs))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(LaterboxShapeTokens.IconButton)
                    .clickable(role = Role.Button, onClickLabel = "Dismiss collection suggestion", onClick = onDismiss)
                    .testTag("inbox_collection_dismiss_${suggestion.link.id}"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = LaterboxIcons.Close),
                    contentDescription = "Dismiss",
                    modifier = Modifier.size(14.dp),
                    tint = colors.textSecondary
                )
            }
        }
    }
}

