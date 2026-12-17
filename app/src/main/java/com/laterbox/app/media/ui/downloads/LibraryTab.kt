package com.laterbox.app.media.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressEntity
import com.laterbox.app.ui.components.EmptyStateView
import com.laterbox.app.ui.components.LaterboxFilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.laterbox.app.media.domain.model.AssetFileStatus
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.ui.components.LaterboxBadge
import com.laterbox.app.ui.components.LaterboxBadgeVariant
import com.laterbox.app.ui.components.LaterboxCard
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxShapeTokens
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.laterbox.app.ui.components.LaterboxConfirmDialog
import com.laterbox.app.ui.theme.LaterboxTheme
import java.io.File

@Composable
fun LibraryAssetCard(
    asset: MediaAsset,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onShare: (() -> Unit)? = null,
    isSelected: Boolean = false,
    isInSelectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    subtitleSummary: com.laterbox.app.movies.data.download.AssetSubtitleSummary? = null,
    isRetryingSubtitles: Boolean = false,
    onRetrySubtitles: (() -> Unit)? = null,
    playbackProgress: DownloadPlaybackProgressEntity? = null,
    useLandscapeThumbnail: Boolean = false,
    isNew: Boolean = false,
    onViewDetails: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val file = File(context.filesDir, "media/${asset.localPath}")

    LaterboxCard(
        onClick = onOpen,
        onLongClick = onLongClick,
        containerColor = if (isSelected) colors.accentContainer.copy(alpha = 0.45f) else Color.Unspecified,
        borderColor = if (isSelected) colors.accentPrimary else Color.Transparent,
        elevation = LaterboxTheme.elevations.card,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Thumbnail or Media Type Icon
            Box(
                modifier = Modifier
                    .then(
                        if (useLandscapeThumbnail) {
                            Modifier
                                .width(96.dp)
                                .aspectRatio(16f / 9f)
                        } else {
                            Modifier.size(56.dp)
                        }
                    )
                    .clip(LaterboxTheme.shapes.Thumbnail)
                    .background(colors.surfaceSecondary),
                contentAlignment = Alignment.Center
            ) {
                val thumbFile = asset.thumbnailPath?.let { File(context.filesDir, it) }
                val imageModel: Any? = when {
                    thumbFile?.exists() == true -> thumbFile
                    asset.mediaType == MediaType.IMAGE && file.exists() -> file
                    !asset.artworkUrl.isNullOrBlank() -> asset.artworkUrl
                    else -> null
                }

                if (imageModel != null) {
                    val thumbReq = remember(imageModel) {
                        com.laterbox.app.movies.ui.LaterboxImageRequests.localThumbnail(
                            context = context,
                            data = imageModel,
                            widthPx = com.laterbox.app.movies.ui.LaterboxImageRequests.POSTER_CARD_W,
                            heightPx = com.laterbox.app.movies.ui.LaterboxImageRequests.POSTER_CARD_H
                        )
                    }
                    AsyncImage(
                        model = thumbReq,
                        contentDescription = asset.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        painter = painterResource(
                            when (asset.mediaType) {
                                MediaType.IMAGE -> LaterboxIcons.Globe
                                MediaType.VIDEO -> LaterboxIcons.ViewCard
                                MediaType.AUDIO -> LaterboxIcons.Bell
                                MediaType.DOCUMENT -> LaterboxIcons.Folder
                                else -> LaterboxIcons.Folder
                            }
                        ),
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }

                // Overlay playback timestamp & progress bar at the bottom edge of the thumbnail
                if (asset.mediaType == MediaType.VIDEO &&
                    playbackProgress != null &&
                    playbackProgress.durationMs > 0L &&
                    playbackProgress.positionMs > 0L
                ) {
                    val fraction = (playbackProgress.positionMs.toFloat() / playbackProgress.durationMs.toFloat())
                        .coerceIn(0f, 1f)
                    val label = if (fraction >= 0.95f) {
                        "Watched"
                    } else {
                        formatPlaybackDuration(playbackProgress.positionMs)
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                androidx.compose.ui.graphics.Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                                )
                            )
                            .testTag("asset_thumbnail_progress_${asset.id}")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = label,
                                style = typography.caption.copy(
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.5.dp),
                                color = colors.accentPrimary,
                                trackColor = Color.White.copy(alpha = 0.28f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(spacing.md))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = asset.title ?: file.name,
                    style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!asset.artist.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = "${asset.artist}${if (!asset.album.isNullOrBlank()) " • ${asset.album}" else ""}",
                        style = typography.bodySmall,
                        color = colors.accentPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(spacing.xxs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val fileExt = asset.mimeType.substringAfterLast('/', asset.mediaType.name)
                        .uppercase(java.util.Locale.US)
                    val resLabel = asset.versionTag?.takeIf { it.isNotBlank() }
                        ?: asset.qualityLabel?.takeIf { it.isNotBlank() }
                        ?: asset.height?.takeIf { it > 0 }?.let { "${it}p" }
                    val metaLine = buildString {
                        append("$fileExt · ${formatBytes(asset.fileSize)}")
                        if (!resLabel.isNullOrBlank()) {
                            append(" · $resLabel")
                        }
                    }
                    Text(
                        text = metaLine,
                        style = typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isNew) {
                        Spacer(modifier = Modifier.width(spacing.xs))
                        LaterboxBadge(
                            text = "NEW",
                            variant = LaterboxBadgeVariant.SUCCESS,
                            modifier = Modifier.testTag("episode_new_badge_${asset.id}")
                        )
                    }
                    if (asset.fileStatus == AssetFileStatus.MISSING) {
                        Spacer(modifier = Modifier.width(spacing.xs))
                        LaterboxBadge(
                            text = "Missing",
                            variant = LaterboxBadgeVariant.DANGER
                        )
                    }
                }
            }

            if (!isInSelectionMode) {
                var showMoreMenu by remember { mutableStateOf(false) }
                Box {
                    IconButton(
                        onClick = { showMoreMenu = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("asset_more_button_${asset.id}")
                    ) {
                        Icon(
                            painter = painterResource(LaterboxIcons.MoreVertical),
                            contentDescription = "More actions",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                        containerColor = colors.surfaceElevated
                    ) {
                        onViewDetails?.let { viewDetailsAction ->
                            DropdownMenuItem(
                                modifier = Modifier.testTag("asset_menu_view_details_${asset.id}"),
                                text = {
                                    Text(
                                        text = "View Details",
                                        style = typography.bodyPrimary,
                                        color = colors.textPrimary
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.ArrowUpRight),
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showMoreMenu = false
                                    viewDetailsAction()
                                }
                            )
                        }
                        DropdownMenuItem(
                            modifier = Modifier.testTag("asset_menu_export_${asset.id}"),
                            text = {
                                Text(
                                    text = "Save to device",
                                    style = typography.bodyPrimary,
                                    color = colors.textPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(LaterboxIcons.Download),
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onExport()
                            }
                        )
                        onShare?.let { shareAction ->
                            DropdownMenuItem(
                                modifier = Modifier.testTag("asset_menu_share_${asset.id}"),
                                text = {
                                    Text(
                                        text = "Share",
                                        style = typography.bodyPrimary,
                                        color = colors.textPrimary
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Share),
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showMoreMenu = false
                                    shareAction()
                                }
                            )
                        }
                        DropdownMenuItem(
                            modifier = Modifier.testTag("asset_menu_delete_${asset.id}"),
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
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadedSeriesGroupCard(
    group: DownloadLibraryEntry.SeriesGroup,
    onOpen: () -> Unit,
    onExportAll: () -> Unit,
    onDeleteSeries: () -> Unit,
    onShareSeries: (() -> Unit)? = null,
    isSelected: Boolean = false,
    isInSelectionMode: Boolean = false,
    onLongClick: () -> Unit = {},
    isNew: Boolean = false,
    onViewDetails: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    var showMoreMenu by remember { mutableStateOf(false) }

    LaterboxCard(
        onClick = onOpen,
        onLongClick = onLongClick,
        borderColor = if (isSelected) colors.accentPrimary else Color.Transparent,
        elevation = LaterboxTheme.elevations.card,
        modifier = modifier.testTag("downloaded_series_card_${group.seriesKey}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (isSelected) colors.accentPrimary.copy(alpha = 0.08f) else colors.surfacePrimary)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isInSelectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onLongClick() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = colors.accentPrimary,
                        checkmarkColor = colors.surfacePrimary
                    )
                )
                Spacer(modifier = Modifier.width(spacing.xs))
            }

            Box(
                modifier = Modifier
                    .width(56.dp)
                    .aspectRatio(2f / 3f)
                    .clip(LaterboxTheme.shapes.Thumbnail)
                    .background(colors.surfaceSecondary),
                contentAlignment = Alignment.Center
            ) {
                val context = LocalContext.current
                val firstAsset = group.allAssets.firstOrNull()
                val thumbFile = firstAsset?.thumbnailPath?.let { File(context.filesDir, it) }
                val imageModel: Any? = when {
                    !group.posterUrl.isNullOrBlank() -> group.posterUrl
                    thumbFile?.exists() == true -> thumbFile
                    else -> null
                }
                if (imageModel != null) {
                    val seriesThumbReq = remember(imageModel) {
                        com.laterbox.app.movies.ui.LaterboxImageRequests.localThumbnail(
                            context = context,
                            data = imageModel,
                            widthPx = com.laterbox.app.movies.ui.LaterboxImageRequests.POSTER_CARD_W,
                            heightPx = com.laterbox.app.movies.ui.LaterboxImageRequests.POSTER_CARD_H
                        )
                    }
                    AsyncImage(
                        model = seriesThumbReq,
                        contentDescription = group.seriesTitle,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        painter = painterResource(LaterboxIcons.Movies),
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(spacing.md))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.seriesTitle,
                    style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(spacing.xxs))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LaterboxBadge(
                        text = "TV Series",
                        variant = LaterboxBadgeVariant.ACCENT
                    )
                    if (isNew) {
                        LaterboxBadge(
                            text = "NEW",
                            variant = LaterboxBadgeVariant.SUCCESS,
                            modifier = Modifier.testTag("series_new_badge_${group.seriesKey}")
                        )
                    }
                    val epLabel = if (group.distinctEpisodeCount == 1) {
                        "1 episode"
                    } else {
                        "${group.distinctEpisodeCount} episodes"
                    }
                    val fileSuffix = if (group.totalFileCount > group.distinctEpisodeCount) {
                        " (${group.totalFileCount} files)"
                    } else {
                        ""
                    }
                    Text(
                        text = "$epLabel$fileSuffix",
                        style = typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(spacing.xxs))
                Text(
                    text = "${group.seasons.size} ${if (group.seasons.size == 1) "season" else "seasons"} · ${formatBytes(group.totalBytes)}",
                    style = typography.metaText,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!isInSelectionMode) {
                Box {
                    IconButton(
                        onClick = { showMoreMenu = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("series_more_button_${group.seriesKey}")
                    ) {
                        Icon(
                            painter = painterResource(LaterboxIcons.MoreVertical),
                            contentDescription = "Series actions",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                        containerColor = colors.surfaceElevated
                    ) {
                        onViewDetails?.let { viewDetailsAction ->
                            DropdownMenuItem(
                                modifier = Modifier.testTag("series_menu_view_details_${group.seriesKey}"),
                                text = {
                                    Text(
                                        text = "View Details",
                                        style = typography.bodyPrimary,
                                        color = colors.textPrimary
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.ArrowUpRight),
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showMoreMenu = false
                                    viewDetailsAction()
                                }
                            )
                        }
                        DropdownMenuItem(
                            modifier = Modifier.testTag("series_menu_export_${group.seriesKey}"),
                            text = {
                                Text(
                                    text = "Save All to Device",
                                    style = typography.bodyPrimary,
                                    color = colors.textPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(LaterboxIcons.Download),
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onExportAll()
                            }
                        )
                        onShareSeries?.let { shareSeriesAction ->
                            DropdownMenuItem(
                                modifier = Modifier.testTag("series_menu_share_${group.seriesKey}"),
                                text = {
                                    Text(
                                        text = "Share Series",
                                        style = typography.bodyPrimary,
                                        color = colors.textPrimary
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Share),
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    showMoreMenu = false
                                    shareSeriesAction()
                                }
                            )
                        }
                        DropdownMenuItem(
                            modifier = Modifier.testTag("series_menu_delete_${group.seriesKey}"),
                            text = {
                                Text(
                                    text = "Delete Series",
                                    style = typography.bodyPrimary,
                                    color = colors.statusDanger
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(LaterboxIcons.Delete),
                                    contentDescription = null,
                                    tint = colors.statusDanger,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onDeleteSeries()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ReadyToDownloadCard(
    item: ReadyToDownloadItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    LaterboxCard(
        onClick = onClick,
        elevation = LaterboxTheme.elevations.card,
        modifier = modifier.width(220.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.sm)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .clip(LaterboxTheme.shapes.Thumbnail)
                    .background(colors.surfaceSecondary),
                contentAlignment = Alignment.Center
            ) {
                if (!item.thumbnailUrl.isNullOrBlank()) {
                    val readyThumbCtx = LocalContext.current
                    val readyThumbReq = remember(item.thumbnailUrl) {
                        com.laterbox.app.movies.ui.LaterboxImageRequests.backdropThumb(readyThumbCtx, item.thumbnailUrl)
                    }
                    AsyncImage(
                        model = readyThumbReq,
                        contentDescription = item.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        painter = painterResource(
                            when (item.mediaType) {
                                MediaType.IMAGE -> LaterboxIcons.Globe
                                MediaType.VIDEO -> LaterboxIcons.ViewCard
                                MediaType.AUDIO -> LaterboxIcons.Bell
                                else -> LaterboxIcons.Folder
                            }
                        ),
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(32.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(spacing.xs)
                ) {
                    LaterboxBadge(
                        text = "${item.candidateCount} ${if (item.candidateCount == 1) "format" else "formats"}",
                        variant = LaterboxBadgeVariant.ACCENT,
                        isMonospace = true
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.xs))

            Text(
                text = item.title,
                style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(spacing.xxs))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(LaterboxIcons.Download),
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Tap to choose & download",
                    style = typography.metaText,
                    color = colors.accentPrimary
                )
            }
        }
    }
}

private fun formatPlaybackDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
    }
}

