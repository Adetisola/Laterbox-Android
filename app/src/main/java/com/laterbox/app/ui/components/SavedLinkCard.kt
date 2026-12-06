package com.laterbox.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.laterbox.app.data.preferences.InboxViewMode
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.util.rememberLaterboxHaptics

fun savedLinkCardContentType(link: SavedLink, viewMode: InboxViewMode): String {
    val hasHttpImage = link.previewImageUrl?.let {
        it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
    } == true
    return when {
        viewMode == InboxViewMode.HERO && hasHttpImage -> "link_hero"
        viewMode == InboxViewMode.EDITORIAL -> "link_editorial"
        hasHttpImage -> "link_compact"
        else -> "link_text"
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SavedLinkCard(
    link: SavedLink,
    onClick: () -> Unit,
    onQuickOpenClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewMode: InboxViewMode = InboxViewMode.HERO,
    shape: androidx.compose.ui.graphics.Shape = LaterboxShapeTokens.Card,
    onToggleRead: (() -> Unit)? = null,
    onArchive: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    isMediaReady: Boolean = false,
    isSelected: Boolean = false,
    isInSelectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val haptics = rememberLaterboxHaptics()
    var showMenu by remember(link.id) { mutableStateOf(false) }

    val handleLongClick: () -> Unit = {
        haptics.dragHandle()
        if (onLongClick != null) {
            onLongClick()
        } else {
            showMenu = true
        }
    }

    val imageUrl = link.previewImageUrl?.takeIf {
        it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
    }
    var imageLoadFailed by remember(link.id, imageUrl) { mutableStateOf(false) }

    val hasHttpImage = imageUrl != null
    val hasRenderableImage = hasHttpImage && !imageLoadFailed
    val isHeroMode = viewMode == InboxViewMode.HERO && hasHttpImage

    val heroImageRequest = remember(imageUrl, isHeroMode, context) {
        if (!isHeroMode) null else imageUrl?.let {
            ImageRequest.Builder(context)
                .data(it)
                .crossfade(false)
                .size(720, 405)
                .precision(coil.size.Precision.INEXACT)
                .diskCacheKey(it)
                .memoryCacheKey("${it}_hero")
                .build()
        }
    }

    val compactImageRequest = remember(imageUrl, isHeroMode, context) {
        if (isHeroMode) null else imageUrl?.let {
            ImageRequest.Builder(context)
                .data(it)
                .crossfade(false)
                .size(144, 144)
                .precision(coil.size.Precision.INEXACT)
                .diskCacheKey(it)
                .memoryCacheKey("${it}_thumb")
                .build()
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = handleLongClick
            ),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) LaterboxTheme.colors.accentContainer.copy(alpha = 0.45f) else LaterboxTheme.colors.surfacePrimary
        ),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else LaterboxTheme.spacing.hairline,
            color = if (isSelected) LaterboxTheme.colors.accentPrimary else LaterboxTheme.colors.borderSubtle
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            // Text Content Section with standard padding
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = LaterboxTheme.spacing.m,
                        end = LaterboxTheme.spacing.m,
                        top = LaterboxTheme.spacing.sm,
                        bottom = if (isHeroMode) LaterboxTheme.spacing.xs else LaterboxTheme.spacing.xs
                    )
            ) {
                // Header Row: Unread Dot + Favicon + Domain + Content Type
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!link.isRead) {
                        Box(
                            modifier = Modifier
                                .size(LaterboxTheme.spacing.radiusSmall)
                                .clip(CircleShape)
                                .background(LaterboxTheme.colors.accentPrimary)
                        )
                        Spacer(modifier = Modifier.width(LaterboxTheme.spacing.radiusSmall))
                    }

                    FaviconImage(
                        domain = link.domain,
                        faviconUrl = link.faviconUrl,
                        size = LaterboxTheme.spacing.iconSmall
                    )

                    Spacer(modifier = Modifier.width(LaterboxTheme.spacing.sm))

                    Text(
                        text = link.domain,
                        style = LaterboxTheme.typography.metadataMono,
                        color = LaterboxTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    Spacer(modifier = Modifier.width(LaterboxTheme.spacing.sm))

                    ContentTypeBadge(contentType = link.contentType)

                    if (isMediaReady) {
                        Spacer(modifier = Modifier.width(LaterboxTheme.spacing.radiusSmall))
                        MediaReadyBadge()
                    }
                }

                Spacer(modifier = Modifier.height(LaterboxTheme.spacing.xs))

                if (isHeroMode) {
                    // Hero Mode Text Layout: Full-width Title + Notes above the image
                    Text(
                        text = link.title,
                        style = LaterboxTheme.typography.cardTitle,
                        color = LaterboxTheme.colors.textPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    val supportingText = link.personalNote ?: link.description
                    if (!supportingText.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(LaterboxTheme.spacing.xs))
                        Text(
                            text = supportingText,
                            style = LaterboxTheme.typography.bodyPrimary,
                            color = LaterboxTheme.colors.textSecondary,
                            fontStyle = if (!link.personalNote.isNullOrBlank()) FontStyle.Italic else FontStyle.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else if (viewMode == InboxViewMode.EDITORIAL) {
                    // Editorial Reading Mode: High-contrast serif headline + personal note accent + optional compact thumb
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = if (hasRenderableImage) LaterboxTheme.spacing.sm else 0.dp)
                        ) {
                            Text(
                                text = link.title,
                                style = LaterboxTheme.typography.editorialTitle.copy(
                                    fontSize = 18.sp,
                                    lineHeight = 24.sp
                                ),
                                color = LaterboxTheme.colors.textPrimary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )

                            val noteText = link.personalNote?.takeIf { it.isNotBlank() }
                            val descText = link.description?.takeIf { it.isNotBlank() }
                            if (noteText != null) {
                                Spacer(modifier = Modifier.height(LaterboxTheme.spacing.xs))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(LaterboxTheme.colors.surfaceSecondary.copy(alpha = 0.65f))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.dp)
                                            .height(16.dp)
                                            .background(LaterboxTheme.colors.accentPrimary)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = noteText,
                                        style = LaterboxTheme.typography.bodySecondary,
                                        color = LaterboxTheme.colors.textSecondary,
                                        fontStyle = FontStyle.Italic,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else if (descText != null) {
                                Spacer(modifier = Modifier.height(LaterboxTheme.spacing.xs))
                                Text(
                                    text = descText,
                                    style = LaterboxTheme.typography.bodySecondary,
                                    color = LaterboxTheme.colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (hasRenderableImage && compactImageRequest != null) {
                            AsyncImage(
                                model = compactImageRequest,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onError = { imageLoadFailed = true },
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(LaterboxTheme.shapes.Thumbnail)
                                    .background(LaterboxTheme.colors.surfaceSecondary)
                                    .border(
                                        width = LaterboxTheme.spacing.hairline,
                                        color = LaterboxTheme.colors.borderSubtle,
                                        shape = LaterboxTheme.shapes.Thumbnail
                                    )
                            )
                        }
                    }
                } else if (hasRenderableImage && compactImageRequest != null) {
                    // Compact Mode Layout: Two-column asymmetrical (Title on left, 72dp thumbnail on right)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = LaterboxTheme.spacing.sm)
                        ) {
                            Text(
                                text = link.title,
                                style = LaterboxTheme.typography.cardTitle,
                                color = LaterboxTheme.colors.textPrimary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (!link.personalNote.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(LaterboxTheme.spacing.xs))
                                Text(
                                    text = link.personalNote,
                                    style = LaterboxTheme.typography.bodyPrimary,
                                    color = LaterboxTheme.colors.textSecondary,
                                    fontStyle = FontStyle.Italic,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Thumbnail image (72.dp x 72.dp)
                        AsyncImage(
                            model = compactImageRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            onError = { imageLoadFailed = true },
                            modifier = Modifier
                                .size(72.dp)
                                .clip(LaterboxTheme.shapes.Thumbnail)
                                .background(LaterboxTheme.colors.surfaceSecondary)
                                .border(
                                    width = LaterboxTheme.spacing.hairline,
                                    color = LaterboxTheme.colors.borderSubtle,
                                    shape = LaterboxTheme.shapes.Thumbnail
                                )
                        )
                    }
                } else {
                    // Typographic Text-only Layout (Expands full width)
                    Text(
                        text = link.title,
                        style = LaterboxTheme.typography.cardTitle,
                        color = LaterboxTheme.colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    val supportingText = link.personalNote ?: link.description
                    if (!supportingText.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(LaterboxTheme.spacing.xs))
                        Text(
                            text = supportingText,
                            style = LaterboxTheme.typography.bodyPrimary,
                            color = LaterboxTheme.colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Hero Mode: Fixed 16:9 OG Image container so async Coil decode or errors never resize cards mid-scroll
            if (isHeroMode && heroImageRequest != null) {
                Spacer(modifier = Modifier.height(LaterboxTheme.spacing.xs))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(LaterboxTheme.colors.surfaceSecondary)
                        .border(
                            width = LaterboxTheme.spacing.hairline,
                            color = LaterboxTheme.colors.borderSubtle
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (!imageLoadFailed) {
                        AsyncImage(
                            model = heroImageRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            onError = { imageLoadFailed = true },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            painter = painterResource(id = LaterboxIcons.Globe),
                            contentDescription = null,
                            tint = LaterboxTheme.colors.textTertiary.copy(alpha = 0.55f),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            // Card Footer Row: Relative Saved Time + Collection tag on Left; View ↗ and More (⋮) on Right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = LaterboxTheme.spacing.m,
                        end = LaterboxTheme.spacing.m,
                        top = LaterboxTheme.spacing.xs,
                        bottom = LaterboxTheme.spacing.sm
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    val relativeTime = remember(link.id, link.createdAt) {
                        DateGrouper.formatRelativeTime(link.createdAt)
                    }
                    Text(
                        text = relativeTime,
                        style = LaterboxTheme.typography.metadataMono,
                        color = LaterboxTheme.colors.textTertiary
                    )

                    if (!link.collectionName.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(LaterboxTheme.spacing.xs))
                        val extraCount = (link.collectionNames.size - 1).coerceAtLeast(0)
                        val collectionLabel = if (extraCount > 0) {
                            "· #${link.collectionName} +$extraCount"
                        } else {
                            "· #${link.collectionName}"
                        }
                        Text(
                            text = collectionLabel,
                            style = LaterboxTheme.typography.metadataMono,
                            color = LaterboxTheme.colors.accentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(LaterboxTheme.spacing.sm))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LaterboxTheme.spacing.radiusSmall)
                ) {
                    // Direct "View ↗" text button with accessible 48dp min width & 40dp min height
                    Box(
                        modifier = Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 40.dp)
                            .clip(LaterboxTheme.shapes.Button)
                            .background(LaterboxTheme.colors.surfaceSecondary.copy(alpha = 0.8f))
                            .border(
                                BorderStroke(LaterboxTheme.spacing.hairline, LaterboxTheme.colors.borderSubtle.copy(alpha = 0.5f)),
                                LaterboxTheme.shapes.Button
                            )
                            .clickable(onClick = onQuickOpenClick)
                            .padding(horizontal = LaterboxTheme.spacing.md),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "View",
                                style = LaterboxTheme.typography.fieldLabel.copy(fontWeight = FontWeight.SemiBold),
                                color = LaterboxTheme.colors.accentPrimary
                            )
                            Spacer(modifier = Modifier.width(LaterboxTheme.spacing.xs))
                            Icon(
                                painter = painterResource(id = LaterboxIcons.ArrowUpRight),
                                contentDescription = null,
                                modifier = Modifier.size(LaterboxTheme.spacing.iconSmall),
                                tint = LaterboxTheme.colors.accentPrimary
                            )
                        }
                    }

                    // More (⋮) button with accessible hit area and dropdown menu (or checkmark in selection mode)
                    if (!isInSelectionMode) {
                        Box {
                            LaterboxIconButton(
                                iconRes = LaterboxIcons.MoreVertical,
                                contentDescription = "More actions for ${link.title.ifBlank { link.domain }}",
                                onClick = { showMenu = true },
                                containerColor = LaterboxTheme.colors.surfaceSecondary.copy(alpha = 0.8f),
                                modifier = Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                            )

                            LinkQuickActionsMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false },
                                link = link,
                                onToggleRead = { onToggleRead?.invoke() },
                                onCopyLink = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("URL", link.originalUrl))
                                    com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                                        context = context,
                                        message = "Link copied",
                                        variant = LaterboxToastVariant.SUCCESS
                                    )
                                },
                                onShareLink = {
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        putExtra(Intent.EXTRA_TEXT, link.originalUrl)
                                        type = "text/plain"
                                    }
                                    val shareIntent = Intent.createChooser(sendIntent, "Share link")
                                    context.startActivity(shareIntent)
                                },
                                onArchive = { onArchive?.invoke() },
                                onDelete = { onDelete?.invoke() }
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) LaterboxTheme.colors.accentPrimary else LaterboxTheme.colors.surfaceSecondary.copy(alpha = 0.8f))
                                .border(
                                    BorderStroke(
                                        LaterboxTheme.spacing.hairline,
                                        if (isSelected) LaterboxTheme.colors.accentPrimary else LaterboxTheme.colors.borderSubtle
                                    ),
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    painter = painterResource(id = LaterboxIcons.Check),
                                    contentDescription = "Selected",
                                    modifier = Modifier.size(18.dp),
                                    tint = LaterboxTheme.colors.onAccentPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MediaReadyBadge(modifier: Modifier = Modifier) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Box(
        modifier = modifier
            .clip(LaterboxShapeTokens.Badge)
            .background(colors.accentPrimary.copy(alpha = 0.12f))
            .border(
                width = spacing.hairline,
                color = colors.accentPrimary.copy(alpha = 0.35f),
                shape = LaterboxShapeTokens.Badge
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                painter = painterResource(LaterboxIcons.Download),
                contentDescription = null,
                tint = colors.accentPrimary,
                modifier = Modifier.size(10.dp)
            )
            Text(
                text = "Media ready",
                style = typography.caption.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
                color = colors.accentPrimary
            )
        }
    }
}
