package com.laterbox.app.ui.collections

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.movies.ui.LaterboxImageRequests
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.theme.LaterboxTheme

/**
 * Shared 2-column 4:3 collection card grid used on both Profile and Home.
 * Uses chunked rows rather than a nested LazyVerticalGrid so it embeds cleanly
 * inside parent LazyColumns without nested-scroll conflicts.
 */
@Composable
fun LaterboxCollectionsGrid(
    collections: List<CollectionWithCount>,
    onCollectionClick: (CollectionWithCount) -> Unit,
    modifier: Modifier = Modifier,
    onRenameCollection: ((CollectionWithCount) -> Unit)? = null,
    onDeleteCollection: ((CollectionWithCount) -> Unit)? = null,
    cardTestTagPrefix: String = "collection_grid_card"
) {
    val spacing = LaterboxTheme.spacing
    val rows = remember(collections) { collections.chunked(2) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.md)
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                rowItems.forEach { item ->
                    LaterboxCollectionGridCard(
                        item = item,
                        onClick = { onCollectionClick(item) },
                        onRenameClick = onRenameCollection?.let { cb -> { cb(item) } },
                        onDeleteClick = onDeleteCollection?.let { cb -> { cb(item) } },
                        testTag = "${cardTestTagPrefix}_${item.collection.id}",
                        modifier = Modifier.weight(1f)
                    )
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
fun LaterboxCollectionGridCard(
    item: CollectionWithCount,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRenameClick: (() -> Unit)? = null,
    onDeleteClick: (() -> Unit)? = null,
    testTag: String = "collection_grid_card_${item.collection.id}"
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val context = LocalContext.current

    var menuExpanded by remember(item.collection.id) { mutableStateOf(false) }
    var imageFailed by remember(item.previewImageUrl) { mutableStateOf(false) }
    val hasArtwork = !item.previewImageUrl.isNullOrBlank() && !imageFailed

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.surfaceSecondary,
            border = BorderStroke(spacing.hairline, colors.borderSubtle),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (hasArtwork) {
                    val request = remember(item.previewImageUrl) {
                        LaterboxImageRequests.backdropThumb(context, item.previewImageUrl!!)
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = item.collection.name,
                        contentScale = ContentScale.Crop,
                        onError = { imageFailed = true },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("collection_grid_artwork_${item.collection.id}")
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        colors.surfacePrimary,
                                        colors.surfaceSecondary
                                    )
                                )
                            )
                            .testTag("collection_grid_fallback_${item.collection.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(colors.accentPrimary.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Folder),
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (onRenameClick != null || onDeleteClick != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    ) {
                        Surface(
                            onClick = { menuExpanded = true },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.52f),
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("collection_grid_more_${item.collection.id}")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(LaterboxIcons.MoreVertical),
                                    contentDescription = "Manage ${item.collection.name}",
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = colors.surfaceElevated
                        ) {
                            if (onRenameClick != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Rename",
                                            style = typography.bodyPrimary,
                                            color = colors.textPrimary
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(LaterboxIcons.Folder),
                                            contentDescription = null,
                                            tint = colors.textPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onRenameClick()
                                    }
                                )
                            }
                            if (onDeleteClick != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Delete",
                                            style = typography.bodyPrimary,
                                            color = colors.statusDanger
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(LaterboxIcons.Delete),
                                            contentDescription = null,
                                            tint = colors.statusDanger,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDeleteClick()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = item.collection.name,
                style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = when (item.itemCount) {
                    0 -> "Empty"
                    1 -> "1 item"
                    else -> "${item.itemCount} items"
                },
                style = typography.metaText,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
