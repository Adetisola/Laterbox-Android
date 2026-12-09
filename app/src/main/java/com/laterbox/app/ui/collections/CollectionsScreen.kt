package com.laterbox.app.ui.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.ui.components.CollectionsSkeletonGrid
import com.laterbox.app.ui.components.EmptyStateView
import com.laterbox.app.ui.components.LaterboxBadge
import com.laterbox.app.ui.components.LaterboxBadgeVariant
import com.laterbox.app.ui.components.LaterboxCard
import com.laterbox.app.ui.components.LaterboxConfirmDialog
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxNewCollectionButton
import com.laterbox.app.ui.components.LaterboxPrimaryTopBar
import com.laterbox.app.ui.components.LaterboxSearchField
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

@Composable
fun CollectionsScreen(
    uiState: CollectionsUiState,
    onCollectionClick: (Collection) -> Unit,
    onOpenCreateDialog: () -> Unit,
    onCloseCreateDialog: () -> Unit,
    onCreateCollection: (String) -> Unit,
    onOpenRenameDialog: (Collection) -> Unit,
    onCloseRenameDialog: () -> Unit,
    onRenameCollection: (Long, String) -> Unit,
    onOpenDeleteDialog: (Collection) -> Unit,
    onCloseDeleteDialog: () -> Unit,
    onDeleteCollection: (Long) -> Unit,
    onSettingsClick: () -> Unit = {},
    onMenuClick: (() -> Unit)? = null,
    onAddLinkClick: (() -> Unit)? = null,
    onAssistantClick: (() -> Unit)? = null,
    assistantEnabled: Boolean = true,
    onNotificationsClick: (() -> Unit)? = null,
    unreadNotificationsCount: Int = 0,
    onToggleViewMode: () -> Unit = {},
    onSearchQueryChange: (String) -> Unit = {},
    onClearSearch: () -> Unit = {},
    gridState: LazyGridState = rememberLazyGridState(),
    listState: LazyListState = rememberLazyListState(),
    scrollToTopSignal: Flow<Unit> = emptyFlow(),
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val bottomChromePadding = maxOf(24.dp, LaterboxTheme.bottomChromePadding + 16.dp)

    LaunchedEffect(scrollToTopSignal, gridState, listState, uiState.viewMode) {
        scrollToTopSignal.collect {
            if (uiState.viewMode == CollectionsViewMode.LIST) {
                listState.animateScrollToItem(0)
            } else {
                gridState.animateScrollToItem(0)
            }
        }
    }

    val subtitleText = if (uiState.collections.isNotEmpty()) {
        val count = uiState.collections.size
        "$count ${if (count == 1) "shelf" else "shelves"}"
    } else {
        "Shelves for your library"
    }

    val topBarHazeState = com.laterbox.app.ui.components.rememberLaterboxHazeState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    var topBarHeightPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val topBarHeightDp = if (topBarHeightPx > 0) with(density) { topBarHeightPx.toDp() } else 64.dp

    val collectionsControlsHeader: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Search + View Mode Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                LaterboxSearchField(
                    query = uiState.searchQuery,
                    onQueryChange = onSearchQueryChange,
                    placeholder = "Search collections...",
                    onClear = onClearSearch,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("collections_search_field")
                )

                LaterboxIconButton(
                    iconRes = if (uiState.viewMode == CollectionsViewMode.GRID) {
                        LaterboxIcons.ViewList
                    } else {
                        LaterboxIcons.ViewCard
                    },
                    contentDescription = if (uiState.viewMode == CollectionsViewMode.GRID) {
                        "Switch to list view"
                    } else {
                        "Switch to grid view"
                    },
                    onClick = onToggleViewMode,
                    modifier = Modifier
                        .sizeIn(minWidth = spacing.minTouchTarget, minHeight = spacing.minTouchTarget)
                        .testTag("collections_view_mode_toggle")
                )
            }

            // Explicit New Collection Bar (clearly distinct from Top Bar Quick Save '+')
            if (!uiState.isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = spacing.xxs),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (uiState.collections.isEmpty()) "Get started" else "${uiState.collections.size} shelves",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                    LaterboxNewCollectionButton(
                        onClick = onOpenCreateDialog,
                        modifier = Modifier.testTag("collections_new_collection_button")
                    )
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("collections_screen")
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .let { mod ->
                    with(com.laterbox.app.ui.components.LaterboxHazeHelper) {
                        mod.applyBackdropSource(topBarHazeState)
                    }
                }
        ) {
            when {
                uiState.isLoading -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = topBarHeightDp)
                    ) {
                        Box(modifier = Modifier.padding(horizontal = spacing.base)) { collectionsControlsHeader() }
                        CollectionsSkeletonGrid(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                    }
                }

                uiState.isEmpty -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = topBarHeightDp)
                    ) {
                        Box(modifier = Modifier.padding(horizontal = spacing.base)) { collectionsControlsHeader() }
                        EmptyStateView(
                            title = "No collections yet.",
                            subtitle = "Create shelves like \"Design Inspiration\", \"Weekend Reading\", or \"Weekend Watch\" to organize links and titles.",
                            actionText = "Create first collection",
                            onActionClick = onOpenCreateDialog,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                uiState.isSearchEmpty -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = topBarHeightDp)
                    ) {
                        Box(modifier = Modifier.padding(horizontal = spacing.base)) { collectionsControlsHeader() }
                        EmptyStateView(
                            title = "No matching collections",
                            subtitle = "Nothing matching \"${uiState.searchQuery}\"",
                            actionText = "Clear search",
                            onActionClick = onClearSearch,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                uiState.viewMode == CollectionsViewMode.LIST -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(
                            start = spacing.base,
                            end = spacing.base,
                            top = topBarHeightDp + spacing.xs,
                            bottom = bottomChromePadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("collections_list")
                    ) {
                        item(key = "collections_list_header_controls", contentType = "header_controls") {
                            collectionsControlsHeader()
                        }
                        items(
                            items = uiState.collections,
                            key = { "list_${it.collection.id}" },
                            contentType = { "collection_list_row" }
                        ) { item ->
                            CollectionListRow(
                                item = item,
                                onClick = { onCollectionClick(item.collection) },
                                onRename = { onOpenRenameDialog(item.collection) },
                                onDelete = { onOpenDeleteDialog(item.collection) }
                            )
                        }
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = 156.dp),
                        contentPadding = PaddingValues(
                            start = spacing.base,
                            end = spacing.base,
                            top = topBarHeightDp + spacing.xs,
                            bottom = bottomChromePadding
                        ),
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("collections_grid")
                    ) {
                        item(
                            key = "collections_grid_header_controls",
                            span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) },
                            contentType = "header_controls"
                        ) {
                            collectionsControlsHeader()
                        }
                        items(
                            items = uiState.collections,
                            key = { "grid_${it.collection.id}" },
                            contentType = { "collection_card" }
                        ) { item ->
                            CollectionCard(
                                item = item,
                                onClick = { onCollectionClick(item.collection) },
                                onRename = { onOpenRenameDialog(item.collection) },
                                onDelete = { onOpenDeleteDialog(item.collection) }
                            )
                        }
                    }
                }
            }
        }

        LaterboxPrimaryTopBar(
            title = "Collections",
            subtitle = subtitleText,
            onQuickSaveClick = onAddLinkClick,
            showAssistant = assistantEnabled && onAssistantClick != null,
            onAssistantClick = onAssistantClick,
            onNotificationsClick = onNotificationsClick,
            unreadNotificationsCount = unreadNotificationsCount,
            onSettingsClick = onSettingsClick,
            translucent = true,
            hazeState = topBarHazeState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(
                    com.laterbox.app.ui.components.LaterboxHazeHelper.measureHeight { topBarHeightPx = it }
                )
        )

        // Create Collection Dialog
        if (uiState.showCreateDialog) {
            CollectionInputDialog(
                title = "New Collection",
                confirmText = "Create",
                initialValue = "",
                onDismiss = onCloseCreateDialog,
                onConfirm = onCreateCollection
            )
        }

        // Rename Collection Dialog
        uiState.collectionToRename?.let { collection ->
            CollectionInputDialog(
                title = "Rename Collection",
                confirmText = "Save",
                initialValue = collection.name,
                onDismiss = onCloseRenameDialog,
                onConfirm = { newName -> onRenameCollection(collection.id, newName) }
            )
        }

        // Delete Collection Dialog
        uiState.collectionToDelete?.let { collection ->
            LaterboxConfirmDialog(
                title = "Delete Collection?",
                message = "\"${collection.name}\" will be removed. Saved links in this collection will not be deleted; they will simply become uncategorised in your Inbox.",
                confirmText = "Delete",
                onConfirm = { onDeleteCollection(collection.id) },
                onDismiss = onCloseDeleteDialog,
                isDestructive = true
            )
        }
    }
}

@Composable
private fun CollectionCard(
    item: CollectionWithCount,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    var showMenu by remember { mutableStateOf(false) }

    LaterboxCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 132.dp)
            .padding(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(LaterboxTheme.shapes.Badge)
                        .background(colors.accentContainer.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(id = LaterboxIcons.Folder),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = colors.accentPrimary
                    )
                }

                CollectionOverflowMenu(
                    collectionName = item.collection.name,
                    expanded = showMenu,
                    onExpandedChange = { showMenu = it },
                    onRename = onRename,
                    onDelete = onDelete
                )
            }

            Column {
                Text(
                    text = item.collection.name,
                    style = typography.titleSmall.copy(fontSize = 15.sp),
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(spacing.xxs))
                val countText = "${item.itemCount} ${if (item.itemCount == 1) "item" else "items"}"
                Text(
                    text = countText,
                    style = typography.metaText,
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun CollectionListRow(
    item: CollectionWithCount,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    var showMenu by remember { mutableStateOf(false) }

    LaterboxCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.md, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(LaterboxTheme.shapes.Badge)
                    .background(colors.accentContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = LaterboxIcons.Folder),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colors.accentPrimary
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.collection.name,
                    style = typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${item.itemCount} saved ${if (item.itemCount == 1) "item" else "items"}",
                    style = typography.metaText,
                    color = colors.textSecondary
                )
            }

            LaterboxBadge(
                text = item.itemCount.toString(),
                variant = if (item.itemCount > 0) LaterboxBadgeVariant.ACCENT else LaterboxBadgeVariant.NEUTRAL,
                isMonospace = true
            )

            CollectionOverflowMenu(
                collectionName = item.collection.name,
                expanded = showMenu,
                onExpandedChange = { showMenu = it },
                onRename = onRename,
                onDelete = onDelete
            )
        }
    }
}

@Composable
private fun CollectionOverflowMenu(
    collectionName: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Box {
        LaterboxIconButton(
            iconRes = LaterboxIcons.MoreVertical,
            contentDescription = "Options for $collectionName",
            onClick = { onExpandedChange(true) },
            containerColor = colors.surfaceSecondary.copy(alpha = 0.5f),
            modifier = Modifier.sizeIn(minWidth = spacing.minTouchTarget, minHeight = spacing.minTouchTarget)
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            containerColor = colors.surfaceElevated
        ) {
            DropdownMenuItem(
                text = { Text("Rename", style = typography.uiMedium, color = colors.textPrimary) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(LaterboxIcons.Folder),
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    onRename()
                }
            )
            DropdownMenuItem(
                text = { Text("Delete", style = typography.uiMedium, color = colors.statusDanger) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(LaterboxIcons.Delete),
                        contentDescription = null,
                        tint = colors.statusDanger,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    onDelete()
                }
            )
        }
    }
}

@Composable
private fun CollectionInputDialog(
    title: String,
    confirmText: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val colors = LaterboxTheme.colors
    var name by remember { mutableStateOf(initialValue) }

    LaterboxConfirmDialog(
        title = title,
        message = "Enter a name for this collection.",
        confirmText = confirmText,
        onConfirm = {
            if (name.isNotBlank()) onConfirm(name.trim())
        },
        onDismiss = onDismiss,
        content = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Collection name") },
                singleLine = true,
                shape = LaterboxTheme.shapes.InputField,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accentPrimary,
                    unfocusedBorderColor = colors.borderSubtle,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    )
}
