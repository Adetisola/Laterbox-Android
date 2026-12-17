package com.laterbox.app.movies.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import com.laterbox.app.ui.components.skeletonShimmer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.compose.AsyncImage
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.movies.domain.model.CastMember
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.LibrarySearchSuggestion
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.OfflineAvailabilityIndex
import com.laterbox.app.movies.domain.model.OfflineAvailabilityStatus
import com.laterbox.app.movies.domain.model.OfflineMediaAvailability
import com.laterbox.app.movies.domain.model.PersonFilmography
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SearchSuggestion
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.util.DurationFormatter
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun OfflineAvailabilityBadge(
    availability: OfflineMediaAvailability,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val label = availability.badgeText() ?: return
    val a11y = availability.accessibilityDescription() ?: label
    val typography = LaterboxTheme.typography
    val containerColor = if (availability.isFullyReady) {
        Color(0xFF1B5E20).copy(alpha = 0.90f)
    } else {
        Color(0xFF1565C0).copy(alpha = 0.88f)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        modifier = modifier.semantics { contentDescription = a11y }
    ) {
        Text(
            text = label,
            style = typography.caption.copy(
                fontSize = if (compact) 8.sp else 10.sp,
                fontWeight = FontWeight.Bold
            ),
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(
                horizontal = if (compact) 5.dp else 7.dp,
                vertical = if (compact) 2.dp else 3.dp
            )
        )
    }
}

@Composable
fun MovieRatingBadge(
    rating: Double,
    modifier: Modifier = Modifier
) {
    if (rating <= 0.0 || rating.isNaN()) return
    val typography = LaterboxTheme.typography
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color.Black.copy(alpha = 0.72f),
        modifier = modifier
    ) {
        Text(
            text = String.format(Locale.US, "★ %.1f", rating),
            style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
            color = Color(0xFFFFD54F),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

private val POSTER_CARD_SHAPE = RoundedCornerShape(14.dp)
private val POSTER_BOTTOM_GRADIENT = Brush.verticalGradient(
    listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MoviePosterCard(
    item: MovieTitleSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 132.dp,
    testTag: String = "movie_card_${item.providerId}_${item.id}",
    isOfflineDownloaded: Boolean = false,
    offlineAvailability: OfflineMediaAvailability? = null,
    isInWatchlist: Boolean = false,
    isWatched: Boolean = false,
    onToggleWatchlist: ((MovieTitleSummary) -> Unit)? = null,
    onAddToCollection: ((MovieTitleSummary) -> Unit)? = null,
    onRemindMe: ((MovieTitleSummary) -> Unit)? = null,
    onMarkWatched: ((MovieTitleSummary) -> Unit)? = null,
    onMarkUnwatched: ((MovieTitleSummary) -> Unit)? = null,
    onHideTitle: ((MovieTitleSummary) -> Unit)? = null,
    onRemoveFromViewed: ((MovieTitleSummary) -> Unit)? = null,
    onShareTitle: ((MovieTitleSummary) -> Unit)? = null,
    titleReaction: com.laterbox.app.data.local.entity.TitleReaction? = null,
    onSetTitleReaction: ((MovieTitleSummary, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit)? = null,
    menuButtonTestTag: String = "poster_actions_${item.id}",
    showSourceStatusBadge: Boolean = false
) {
    val resolvedAvailability = offlineAvailability
        ?: if (isOfflineDownloaded) OfflineMediaAvailability(OfflineAvailabilityStatus.MOVIE_READY) else OfflineMediaAvailability.NONE
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    var menuExpanded by remember { mutableStateOf(false) }
    val hasContextualActions = onToggleWatchlist != null ||
        onAddToCollection != null ||
        onRemindMe != null ||
        onMarkWatched != null ||
        onMarkUnwatched != null ||
        onHideTitle != null ||
        onRemoveFromViewed != null ||
        onShareTitle != null ||
        onSetTitleReaction != null

    Column(
        modifier = modifier
            .width(width)
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (hasContextualActions) ({ menuExpanded = true }) else null
            )
            .padding(bottom = 2.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(POSTER_CARD_SHAPE)
                .background(colors.surfaceSecondary)
                .border(0.75.dp, colors.borderSubtle, POSTER_CARD_SHAPE)
        ) {
            val posterBlurBitmap = rememberDecodedBlurHash(
                blurHash = item.posterBlurHash,
                width = 20,
                height = 30
            )
            if (posterBlurBitmap != null) {
                Image(
                    bitmap = posterBlurBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (!item.posterUrl.isNullOrBlank()) {
                val posterContext = androidx.compose.ui.platform.LocalContext.current
                val posterRequest = remember(item.posterUrl) {
                    LaterboxImageRequests.posterCard(posterContext, item.posterUrl)
                }
                AsyncImage(
                    model = posterRequest,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (posterBlurBitmap == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Movies),
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = colors.textTertiary
                    )
                }
            }

            // Subtle bottom gradient for badge legibility
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .align(Alignment.BottomCenter)
                    .background(POSTER_BOTTOM_GRADIENT)
            )

            // Contextual menu (top-right)
            if (hasContextualActions) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clickable { menuExpanded = true }
                            .testTag(menuButtonTestTag),
                        contentAlignment = Alignment.TopEnd
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.65f),
                            modifier = Modifier
                                .padding(6.dp)
                                .size(24.dp)
                                .clip(CircleShape)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(LaterboxIcons.MoreVertical),
                                    contentDescription = "Title actions",
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                    if (menuExpanded) {
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                    containerColor = colors.surfaceElevated
                                ) {
                                    onToggleWatchlist?.let { toggle ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (isInWatchlist) "Remove from Watchlist" else "Add to Watchlist",
                                                    color = colors.textPrimary
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(LaterboxIcons.Bookmark),
                                                    contentDescription = null,
                                                    tint = colors.textSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                toggle(item)
                                            }
                                        )
                                    }
                                    onAddToCollection?.let { addCol ->
                                        DropdownMenuItem(
                                            text = { Text("Add to Collection", color = colors.textPrimary) },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(LaterboxIcons.FolderAdd),
                                                    contentDescription = null,
                                                    tint = colors.textSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                addCol(item)
                                            }
                                        )
                                    }
                                    onRemindMe?.let { remind ->
                                        DropdownMenuItem(
                                            text = { Text("Remind Me", color = colors.textPrimary) },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(LaterboxIcons.Bell),
                                                    contentDescription = null,
                                                    tint = colors.textSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            modifier = Modifier.testTag("poster_remind_${item.id}"),
                                            onClick = {
                                                menuExpanded = false
                                                remind(item)
                                            }
                                        )
                                    }
                                    if (isWatched && onMarkUnwatched != null) {
                                        DropdownMenuItem(
                                            text = { Text("Mark as unwatched", color = colors.textPrimary) },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(LaterboxIcons.EyeOff),
                                                    contentDescription = null,
                                                    tint = colors.textSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                onMarkUnwatched(item)
                                            }
                                        )
                                    } else {
                                        onMarkWatched?.let { mark ->
                                            DropdownMenuItem(
                                                text = { Text("Mark as watched", color = colors.textPrimary) },
                                                leadingIcon = {
                                                    Icon(
                                                        painter = painterResource(LaterboxIcons.Eye),
                                                        contentDescription = null,
                                                        tint = colors.textSecondary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                },
                                                onClick = {
                                                    menuExpanded = false
                                                    mark(item)
                                                }
                                            )
                                        }
                                    }
                                    onShareTitle?.let { share ->
                                        DropdownMenuItem(
                                            text = { Text("Share", color = colors.textPrimary) },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(LaterboxIcons.Share),
                                                    contentDescription = null,
                                                    tint = colors.textSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            modifier = Modifier.testTag("poster_share_${item.id}"),
                                            onClick = {
                                                menuExpanded = false
                                                share(item)
                                            }
                                        )
                                    }
                                    onRemoveFromViewed?.let { removeViewed ->
                                        DropdownMenuItem(
                                            text = { Text("Remove from Viewed", color = colors.statusDanger) },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(LaterboxIcons.Delete),
                                                    contentDescription = null,
                                                    tint = colors.statusDanger,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            modifier = Modifier.testTag("poster_remove_viewed_${item.id}"),
                                            onClick = {
                                                menuExpanded = false
                                                removeViewed(item)
                                            }
                                        )
                                    }
                                    onHideTitle?.let { hide ->
                                        DropdownMenuItem(
                                            text = { Text("Hide Title", color = colors.statusDanger) },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(LaterboxIcons.Close),
                                                    contentDescription = null,
                                                    tint = colors.statusDanger,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                hide(item)
                                            }
                                        )
                                    }
                                    onSetTitleReaction?.let { react ->
                                        TitleReactionMenuSection(
                                            currentReaction = titleReaction,
                                            onReact = { nextReaction ->
                                                menuExpanded = false
                                                react(item, nextReaction)
                                            },
                                            testTagPrefix = "poster_feedback_${item.id}"
                                        )
                                    }
                                }
                            }
                }
            }

            // Kind micro-badge (bottom-left)
            val badgeText = when (item.kind) {
                MediaKind.TV_SERIES -> "TV SERIES"
                MediaKind.SHORT_DRAMA -> "SHORT"
                MediaKind.MOVIE -> "MOVIE"
            }
            Text(
                text = badgeText,
                style = typography.caption.copy(fontSize = 9.sp, fontWeight = FontWeight.SemiBold),
                color = Color.White.copy(alpha = 0.92f),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 7.dp, vertical = 6.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = item.title,
            style = typography.uiLabel.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 16.sp,
            modifier = Modifier.semantics { contentDescription = item.title }
        )

        val yearText = item.releaseYear?.toString()
        val primaryGenre = item.genres.firstOrNull()?.takeIf { it.isNotBlank() }
        val metaParts = listOfNotNull(yearText, primaryGenre)
        if (metaParts.isNotEmpty()) {
            Text(
                text = metaParts.joinToString(" · "),
                style = typography.metaText.copy(fontSize = 11.sp, lineHeight = 15.sp),
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
            )
        }

        if (showSourceStatusBadge) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = colors.surfaceSecondary,
                    border = BorderStroke(0.5.dp, colors.borderSubtle),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = item.sourceBadge.displayLabel,
                        style = typography.caption.copy(fontSize = 9.sp, fontWeight = FontWeight.Medium),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                if (!item.isPlayableHint) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = colors.surfaceSecondary,
                        border = BorderStroke(0.5.dp, colors.borderSubtle)
                    ) {
                        Text(
                            text = "Info only",
                            style = typography.caption.copy(fontSize = 9.sp, fontWeight = FontWeight.Medium),
                            color = colors.textTertiary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BackdropArtworkBox(
    backdropUrl: String?,
    posterUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    blurPosterFallback: Boolean = false,
    blurHash: String? = null,
    allowPosterFallback: Boolean = true,
    rejectBelowAspectRatio: Double? = null,
    aspectCache: HeroImageAspectCache = HeroImageAspectCache.shared,
    onArtworkRejected: ((String) -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val blurBitmap = rememberDecodedBlurHash(
        blurHash = blurHash,
        width = 32,
        height = 18
    )
    var rejectedByMeasure by remember(backdropUrl, rejectBelowAspectRatio) {
        val status = backdropUrl?.let { aspectCache.statusFor(it) }
        val preRejected = rejectBelowAspectRatio != null &&
            (status is HeroImageAspectCache.Entry.RejectedAspect || status is HeroImageAspectCache.Entry.Broken)
        mutableStateOf(preRejected)
    }
    Box(
        modifier = modifier.background(colors.surfaceSecondary),
        contentAlignment = Alignment.Center
    ) {
        if (blurBitmap != null && !rejectedByMeasure) {
            Image(
                bitmap = blurBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        when {
            !backdropUrl.isNullOrBlank() && !rejectedByMeasure -> {
                val artContext = androidx.compose.ui.platform.LocalContext.current
                val backdropRequest = remember(backdropUrl) {
                    LaterboxImageRequests.backdrop(artContext, backdropUrl)
                }
                AsyncImage(
                    model = backdropRequest,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    onSuccess = { state ->
                        if (rejectBelowAspectRatio != null) {
                            val d = state.result.drawable
                            val w = d.intrinsicWidth
                            val h = d.intrinsicHeight
                            if (w > 0 && h > 0) {
                                aspectCache.recordDimensions(backdropUrl, w, h)
                                if ((w.toDouble() / h.toDouble()) < rejectBelowAspectRatio) {
                                    rejectedByMeasure = true
                                    onArtworkRejected?.invoke(backdropUrl)
                                }
                            } else {
                                aspectCache.recordBroken(backdropUrl)
                                rejectedByMeasure = true
                                onArtworkRejected?.invoke(backdropUrl)
                            }
                        }
                    },
                    onError = { err ->
                        if (rejectBelowAspectRatio != null) {
                            val t = err.result.throwable
                            val isPermanentBroken = t is coil.network.HttpException || t !is java.io.IOException
                            if (isPermanentBroken) {
                                aspectCache.recordBroken(backdropUrl)
                                rejectedByMeasure = true
                                onArtworkRejected?.invoke(backdropUrl)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            allowPosterFallback && !posterUrl.isNullOrBlank() -> {
                // Gradient/alpha scrim instead of .blur(20.dp) to avoid GPU/SW blur allocations on API<=31 scrolling cards.
                val imageModifier = if (blurPosterFallback) {
                    Modifier
                        .fillMaxSize()
                        .alpha(0.62f)
                } else {
                    Modifier.fillMaxSize()
                }
                val artContext = androidx.compose.ui.platform.LocalContext.current
                val fallbackRequest = remember(posterUrl) {
                    LaterboxImageRequests.poster(artContext, posterUrl)
                }
                AsyncImage(
                    model = fallbackRequest,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = imageModifier
                )
                if (blurPosterFallback) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Black.copy(alpha = 0.45f),
                                        Color.Black.copy(alpha = 0.25f),
                                        Color.Black.copy(alpha = 0.45f)
                                    )
                                )
                            )
                    )
                }
            }
            blurBitmap == null || rejectedByMeasure -> {
                Icon(
                    painter = painterResource(LaterboxIcons.Movies),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = colors.textTertiary
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContinueWatchingCard(
    item: WatchHistoryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isOfflineDownloaded: Boolean = false,
    offlineAvailability: OfflineMediaAvailability? = null,
    onRestartFromBeginning: (() -> Unit)? = null,
    onMarkWatched: (() -> Unit)? = null,
    onOpenDetail: (() -> Unit)? = null,
    onRemoveFromContinueWatching: (() -> Unit)? = null,
    titleReaction: com.laterbox.app.data.local.entity.TitleReaction? = null,
    onSetTitleReaction: ((com.laterbox.app.data.local.entity.TitleReaction?) -> Unit)? = null
) {
    val resolvedAvailability = offlineAvailability
        ?: if (isOfflineDownloaded) OfflineMediaAvailability(OfflineAvailabilityStatus.MOVIE_READY) else OfflineMediaAvailability.NONE
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    var menuExpanded by remember { mutableStateOf(false) }
    val hasMenuActions = onRestartFromBeginning != null ||
        onMarkWatched != null ||
        onOpenDetail != null ||
        onRemoveFromContinueWatching != null ||
        onSetTitleReaction != null

    Surface(
        modifier = modifier
            .width(196.dp)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (hasMenuActions) ({ menuExpanded = true }) else null
            )
            .testTag("continue_watching_${item.compositeId}"),
        shape = RoundedCornerShape(14.dp),
        color = colors.surfacePrimary,
        border = BorderStroke(0.75.dp, colors.borderSubtle)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(colors.surfaceSecondary)
            ) {
                BackdropArtworkBox(
                    backdropUrl = item.backdropUrl,
                    posterUrl = item.posterUrl,
                    contentDescription = item.title,
                    blurPosterFallback = false,
                    modifier = Modifier.fillMaxSize()
                )
                if (resolvedAvailability.isAnyReady) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF1B5E20),
                        border = BorderStroke(0.75.dp, Color(0xFF4CAF50)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .size(22.dp)
                            .semantics {
                                contentDescription = resolvedAvailability.accessibilityDescription() ?: "Available offline"
                            }
                            .testTag("continue_watching_offline_${item.titleId}")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Download),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                if (hasMenuActions) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clickable { menuExpanded = true }
                                .testTag("continue_watching_actions_${item.titleId}"),
                            contentAlignment = Alignment.TopEnd
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.MoreVertical),
                                        contentDescription = "Continue watching options",
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                        if (menuExpanded) {
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                                containerColor = colors.surfaceElevated
                            ) {
                                onOpenDetail?.let { openDetail ->
                                    DropdownMenuItem(
                                        text = { Text("View Details", color = colors.textPrimary) },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.ArrowUpRight),
                                                contentDescription = null,
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            openDetail()
                                        }
                                    )
                                }
                                onRestartFromBeginning?.let { restart ->
                                    DropdownMenuItem(
                                        text = { Text("Restart from Beginning", color = colors.textPrimary) },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Refresh),
                                                contentDescription = null,
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            restart()
                                        }
                                    )
                                }
                                onMarkWatched?.let { mark ->
                                    DropdownMenuItem(
                                        text = { Text("Mark as watched", color = colors.textPrimary) },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Eye),
                                                contentDescription = null,
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            mark()
                                        }
                                    )
                                }
                                onRemoveFromContinueWatching?.let { remove ->
                                    DropdownMenuItem(
                                        text = { Text("Remove from Continue Watching", color = colors.statusDanger) },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Delete),
                                                contentDescription = null,
                                                tint = colors.statusDanger,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            remove()
                                        }
                                    )
                                }
                                onSetTitleReaction?.let { react ->
                                    TitleReactionMenuSection(
                                        currentReaction = titleReaction,
                                        onReact = { nextReaction ->
                                            menuExpanded = false
                                            react(nextReaction)
                                        },
                                        testTagPrefix = "cw_feedback_${item.titleId}"
                                    )
                                }
                            }
                        }
                    }
                }
                LinearProgressIndicator(
                    progress = { item.progressFraction.coerceAtLeast(0.04f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter),
                    color = colors.accentPrimary,
                    trackColor = if (colors.isDark) Color.White.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.16f),
                    drawStopIndicator = {}
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = typography.uiLabel.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { contentDescription = item.title }
                    )
                    val subText = item.episodeLabel ?: formatResumeTime(item.positionMs, item.durationMs)
                    Text(
                        text = subText,
                        style = typography.metaText.copy(fontSize = 10.sp),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = colors.accentPrimary,
                    modifier = Modifier
                        .size(26.dp)
                        .testTag("continue_watching_play_${item.compositeId}")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(LaterboxIcons.Play),
                            contentDescription = "Resume",
                            modifier = Modifier.size(12.dp),
                            tint = colors.onAccentPrimary
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shared Continue Watching carousel used identically by both Home and Watch Discover.
 * Deduplicates by [WatchHistoryItem.stableMediaKey] (keeping the most recently watched episode per
 * series) and keys each card by composite + season/episode coordinates as defense-in-depth against
 * Compose duplicate-key exceptions.
 */
@Composable
fun LaterboxContinueWatchingSection(
    items: List<WatchHistoryItem>,
    onResume: (WatchHistoryItem) -> Unit,
    onOpenDetail: (WatchHistoryItem) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Continue Watching",
    subtitle: String? = "Pick up where you left off",
    offlineLookup: com.laterbox.app.movies.domain.model.OfflineMediaLookup = com.laterbox.app.movies.domain.model.OfflineMediaLookup.EMPTY,
    onRestartFromBeginning: ((WatchHistoryItem) -> Unit)? = null,
    onMarkWatched: ((WatchHistoryItem) -> Unit)? = null,
    onRemoveFromContinueWatching: ((WatchHistoryItem) -> Unit)? = null,
    reactionForHistory: ((WatchHistoryItem) -> com.laterbox.app.data.local.entity.TitleReaction?)? = null,
    onSetHistoryTitleReaction: ((WatchHistoryItem, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit)? = null
) {
    val deduplicatedItems = remember(items) {
        items.distinctBy { it.stableMediaKey }
    }
    if (deduplicatedItems.isEmpty()) return

    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Column(
        modifier = modifier.testTag("shared_continue_watching_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = title.ifBlank { "Continue Watching" },
                style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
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
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.testTag("shared_continue_watching_row")
        ) {
            items(
                items = deduplicatedItems,
                key = { "cw_${it.compositeId}:${it.seasonNumber ?: 0}:${it.episodeNumber ?: 0}" },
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
                    onClick = { onResume(entry) },
                    offlineAvailability = offlineAvail,
                    onOpenDetail = { onOpenDetail(entry) },
                    onRestartFromBeginning = onRestartFromBeginning?.let { fn -> { fn(entry) } },
                    onMarkWatched = onMarkWatched?.let { fn -> { fn(entry) } },
                    onRemoveFromContinueWatching = onRemoveFromContinueWatching?.let { fn -> { fn(entry) } },
                    titleReaction = reactionForHistory?.invoke(entry),
                    onSetTitleReaction = onSetHistoryTitleReaction?.let { fn -> { reaction -> fn(entry, reaction) } }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MovieCollectionPickerBottomSheet(
    title: String,
    collections: List<Collection>,
    memberCollectionIds: Set<Long> = emptySet(),
    onSelectCollection: (Long) -> Unit,
    onCreateAndAddCollection: (String) -> Unit,
    onDismiss: () -> Unit,
    sheetTestTag: String = "movie_collection_picker_dialog"
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val maxSheetHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.72f).dp
        .coerceIn(320.dp, 580.dp)
    var newName by remember { mutableStateOf("") }
    var isCreating by remember { mutableStateOf(false) }

    LaunchedEffect(collections.size) {
        isCreating = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceElevated,
        modifier = Modifier.testTag(sheetTestTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Save to Collection",
                        style = typography.sheetTitle,
                        color = colors.textPrimary
                    )
                    Text(
                        text = title,
                        style = typography.metaText,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("Done", color = colors.accentPrimary)
                }
            }

            if (collections.isEmpty()) {
                Text(
                    text = "No collections yet. Create your first one below.",
                    style = typography.bodySecondary,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .testTag("movie_collection_picker_list"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(collections, key = { it.id }) { col ->
                        val isMember = col.id in memberCollectionIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .testTag("collection_picker_item_${col.id}")
                                .clickable { onSelectCollection(col.id) }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Checkbox(
                                checked = isMember,
                                onCheckedChange = null
                            )
                            Icon(
                                painter = painterResource(
                                    if (isMember) LaterboxIcons.Check else LaterboxIcons.Folder
                                ),
                                contentDescription = null,
                                tint = if (isMember) colors.accentPrimary else colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = col.name,
                                style = typography.uiLabel,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.borderSubtle)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("New collection name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                com.laterbox.app.ui.components.LaterboxPrimaryButton(
                    text = "Create",
                    onClick = {
                        val clean = newName.trim()
                        if (clean.isNotEmpty() && !isCreating) {
                            isCreating = true
                            onCreateAndAddCollection(clean)
                            newName = ""
                        }
                    },
                    enabled = newName.isNotBlank() && !isCreating
                )
            }
        }
    }
}

private const val HERO_VIRTUAL_MULTIPLIER = 1000

internal fun virtualIndexToBannerIndex(page: Int, bannerCount: Int): Int {
    if (bannerCount <= 0) return 0
    return ((page % bannerCount) + bannerCount) % bannerCount
}

@Composable
fun MoviesHeroCarousel(
    banners: List<MovieTitleSummary>,
    watchlistIds: Set<String>,
    onBannerClick: (MovieTitleSummary) -> Unit,
    onPlayClick: (MovieTitleSummary) -> Unit,
    onToggleWatchlist: (MovieTitleSummary) -> Unit,
    modifier: Modifier = Modifier,
    eiHeroPicks: List<com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation> = emptyList(),
    aspectCache: HeroImageAspectCache = HeroImageAspectCache.shared,
    offlineLookup: OfflineAvailabilityIndex = OfflineAvailabilityIndex.EMPTY,
    autoAdvanceIntervalMs: Long = 6_000L,
    customSlides: List<com.laterbox.app.remoteconfig.RemoteHeroSlide> = emptyList(),
    onCustomSlideAction: (String) -> Unit = {},
) {
    val aspectRevision by aspectCache.revision.collectAsState()
    val filteredNative = remember(banners, aspectRevision) {
        banners.asSequence()
            .filterNot { aspectCache.isRejectedOrBroken(it) }
            .distinctBy { it.stableMediaKey }
            .take(10)
            .toList()
    }
    val nativeKeys = remember(filteredNative) {
        filteredNative.flatMapTo(mutableSetOf()) {
            listOfNotNull(it.stableMediaKey, it.compositeId, it.canonicalId)
        }
    }
    val filteredEiPicks = remember(eiHeroPicks, nativeKeys, aspectRevision) {
        eiHeroPicks.asSequence()
            .filter { aspectCache.isCandidateAcceptedForHero(it.item, requireVerifiedLandscape = true) }
            .filter {
                val itemKeys = listOfNotNull(it.item.stableMediaKey, it.item.compositeId, it.item.canonicalId)
                itemKeys.none { key -> key in nativeKeys }
            }
            .distinctBy { it.item.compositeId }
            .take(2)
            .toList()
    }
    val eiPickIds = remember(filteredEiPicks) {
        filteredEiPicks.mapTo(mutableSetOf()) { it.item.compositeId }
    }
    val effectiveBanners = remember(filteredNative, filteredEiPicks) {
        (filteredNative + filteredEiPicks.map { it.item }).distinctBy { it.compositeId }
    }
    val combinedEntries = remember(effectiveBanners, customSlides) {
        com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.buildCombinedHeroEntries(
            defaultBanners = effectiveBanners,
            customSlides = customSlides,
            keyForBanner = { _, item -> item.compositeId },
        )
    }
    if (combinedEntries.isEmpty()) return
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    val totalCount = combinedEntries.size
    val isMulti = totalCount > 1
    val virtualPageCount = if (isMulti) totalCount * HERO_VIRTUAL_MULTIPLIER else 1
    val startPage = remember(totalCount) {
        if (isMulti) {
            val mid = virtualPageCount / 2
            mid - (mid % totalCount)
        } else {
            0
        }
    }
    val pagerState = rememberPagerState(
        initialPage = startPage,
        pageCount = { virtualPageCount }
    )
    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    var isLifecycleResumed by remember { mutableStateOf(true) }

    LifecycleResumeEffect(Unit) {
        isLifecycleResumed = true
        onPauseOrDispose {
            isLifecycleResumed = false
        }
    }

    LaunchedEffect(
        totalCount,
        pagerState.settledPage,
        isDragged,
        isLifecycleResumed,
        autoAdvanceIntervalMs
    ) {
        if (!isMulti) return@LaunchedEffect
        // Quietly re-center if the user ever swipes near either virtual boundary.
        val settled = pagerState.settledPage
        if (!isDragged && !pagerState.isScrollInProgress &&
            (settled < totalCount * 10 || settled > virtualPageCount - totalCount * 10)
        ) {
            val mapped = virtualIndexToBannerIndex(settled, totalCount)
            pagerState.scrollToPage(startPage + mapped)
        }
        if (autoAdvanceIntervalMs <= 0L) return@LaunchedEffect
        if (!isLifecycleResumed || isDragged) return@LaunchedEffect
        delay(autoAdvanceIntervalMs)
        if (isMulti && isLifecycleResumed && !isDragged && !pagerState.isScrollInProgress) {
            val nextPage = (pagerState.currentPage + 1).coerceAtMost(virtualPageCount - 1)
            pagerState.animateScrollToPage(
                page = nextPage,
                animationSpec = tween(durationMillis = 550)
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 0,
            contentPadding = PaddingValues(horizontal = 16.dp),
            pageSpacing = 12.dp,
            key = { page ->
                val idx = virtualIndexToBannerIndex(page, totalCount)
                "${combinedEntries[idx].stableKey}_$page"
            },
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .heightIn(min = 216.dp, max = 300.dp)
                .testTag("movies_hero_pager")
        ) { page ->
            val entryIdx = virtualIndexToBannerIndex(page, totalCount)
            when (val entry = combinedEntries[entryIdx]) {
                is com.laterbox.app.remoteconfig.HeroCarouselEntry.CustomSlide -> {
                    val slide = entry.slide
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = colors.surfaceSecondary,
                        border = BorderStroke(0.75.dp, colors.borderSubtle),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("hero_custom_slide_${slide.id}")
                            .let { mod ->
                                if (slide.actionDestination.isNotBlank()) {
                                    mod.clickable { onCustomSlideAction(slide.actionDestination) }
                                } else mod
                            }
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (slide.imageUrl.isNotBlank()) {
                                BackdropArtworkBox(
                                    backdropUrl = slide.imageUrl,
                                    posterUrl = slide.imageUrl,
                                    contentDescription = slide.heading.ifBlank { "Featured Banner" },
                                    blurHash = null,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Black.copy(alpha = 0.14f),
                                                Color.Black.copy(alpha = 0.48f),
                                                Color.Black.copy(alpha = 0.88f)
                                            )
                                        )
                                    )
                            )
                            if (slide.heading.isNotBlank() || slide.subtitle.isNotBlank() || slide.actionDestination.isNotBlank()) {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (slide.heading.isNotBlank()) {
                                        Text(
                                            text = slide.heading,
                                            style = typography.editorialTitle.copy(
                                                fontSize = 22.sp,
                                                lineHeight = 26.sp,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (slide.subtitle.isNotBlank()) {
                                        Text(
                                            text = slide.subtitle,
                                            style = typography.bodySecondary,
                                            color = Color.White.copy(alpha = 0.88f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (slide.actionDestination.isNotBlank()) {
                                        com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                            text = slide.actionLabel.ifBlank { "Explore" },
                                            onClick = { onCustomSlideAction(slide.actionDestination) },
                                            modifier = Modifier.height(36.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                is com.laterbox.app.remoteconfig.HeroCarouselEntry.CatalogueBanner -> {
                    val item = entry.item
                    val isSaved = item.compositeId in watchlistIds
                    val isForYouPick = item.compositeId in eiPickIds

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = colors.surfaceSecondary,
                        border = BorderStroke(0.75.dp, colors.borderSubtle),
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { onBannerClick(item) }
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            BackdropArtworkBox(
                                backdropUrl = item.backdropUrl,
                                posterUrl = null,
                                contentDescription = item.title,
                                blurHash = item.backdropBlurHash,
                                allowPosterFallback = false,
                                rejectBelowAspectRatio = MovieTitleSummary.MIN_HERO_LANDSCAPE_ASPECT,
                                aspectCache = aspectCache,
                                modifier = Modifier.fillMaxSize()
                            )

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Black.copy(alpha = 0.24f),
                                                Color.Black.copy(alpha = 0.58f),
                                                Color.Black.copy(alpha = 0.92f)
                                            )
                                        )
                                    )
                            )

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp)
                                    .align(Alignment.TopCenter)
                            ) {
                                val heroOffline = offlineLookup.availabilityForTitle(item)
                                Row(
                                    modifier = Modifier.align(Alignment.TopStart),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isForYouPick) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = Color.Black.copy(alpha = 0.62f),
                                            border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.24f)),
                                            modifier = Modifier.testTag("hero_for_you_pill_${item.id}")
                                        ) {
                                            Text(
                                                text = "For You",
                                                style = typography.caption.copy(
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                    item.rating?.takeIf { it > 0.0 && !it.isNaN() }?.let { rating ->
                                        Box(
                                            modifier = Modifier
                                                .background(
                                                    Brush.radialGradient(
                                                        colors = listOf(
                                                            Color.Black.copy(alpha = 0.45f),
                                                            Color.Transparent
                                                        )
                                                    )
                                                )
                                        ) {
                                            MovieRatingBadge(
                                                rating = rating,
                                                modifier = Modifier.testTag("hero_rating_badge_${item.id}")
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = { onToggleWatchlist(item) },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(48.dp)
                                        .testTag("hero_bookmark_${item.id}")
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.52f),
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                painter = painterResource(
                                                    if (isSaved) LaterboxIcons.Check else LaterboxIcons.Bookmark
                                                ),
                                                contentDescription = if (isSaved) "In Watchlist" else "Add to Watchlist",
                                                tint = if (isSaved) colors.accentPrimary else Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .padding(16.dp)
                                    .testTag("movies_hero_title_cta_row_${item.id}"),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Bottom
                            ) {
                                val meta = buildList {
                                    add(item.kind.label)
                                    item.releaseYear?.let { add(it.toString()) }
                                    item.genres.firstOrNull()?.takeIf { it.isNotBlank() }?.let { add(it) }
                                    if (item.kind == MediaKind.MOVIE) {
                                        DurationFormatter.formatMinutes(item.durationMinutes)?.let { add(it) }
                                    }
                                }.joinToString(" · ")
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = item.title,
                                        style = typography.editorialTitle.copy(
                                            fontSize = 21.sp,
                                            lineHeight = 25.sp,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("movies_hero_title_${item.id}")
                                    )
                                    if (meta.isNotBlank()) {
                                        Text(
                                            text = meta,
                                            style = typography.caption.copy(fontWeight = FontWeight.Medium),
                                            color = Color.White.copy(alpha = 0.82f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("movies_hero_meta_${item.id}")
                                        )
                                    }
                                }
                                com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                    text = if (item.isPlayableHint) "Watch now" else "Open details",
                                    leadingIcon = if (item.isPlayableHint) LaterboxIcons.Play else LaterboxIcons.Movies,
                                    onClick = {
                                        if (item.isPlayableHint) onPlayClick(item) else onBannerClick(item)
                                    },
                                    modifier = Modifier.testTag("movies_hero_primary_cta_${item.id}")
                                )
                            }
                        }
                    }
                }
            }
        }
        if (isMulti) {
            val activeIdx = virtualIndexToBannerIndex(pagerState.currentPage, totalCount)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .testTag("movies_hero_page_indicators"),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(totalCount) { idx ->
                    val isCurrent = idx == activeIdx
                    Box(
                        modifier = Modifier
                            .height(5.dp)
                            .width(if (isCurrent) 16.dp else 5.dp)
                            .clip(CircleShape)
                            .background(
                                if (isCurrent) colors.accentPrimary else colors.textTertiary.copy(alpha = 0.35f)
                            )
                    )
                }
            }
        }
    }
}

@Composable
fun HeroCarouselSkeleton(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .aspectRatio(16f / 9f)
            .heightIn(min = 216.dp, max = 300.dp)
            .skeletonShimmer(shape = RoundedCornerShape(20.dp))
    )
}

@Composable
fun ContinueWatchingSectionSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .width(160.dp)
                .height(20.dp)
                .skeletonShimmer(shape = RoundedCornerShape(6.dp))
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(2) {
                Box(
                    modifier = Modifier
                        .width(196.dp)
                        .aspectRatio(16f / 9f)
                        .skeletonShimmer(shape = RoundedCornerShape(14.dp))
                )
            }
        }
    }
}

@Composable
fun CatalogueRailsSkeleton(
    railCount: Int = 2,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        repeat(railCount) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .width(180.dp)
                        .height(20.dp)
                        .skeletonShimmer(shape = RoundedCornerShape(6.dp))
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .width(132.dp)
                                .aspectRatio(2f / 3f)
                                .skeletonShimmer(shape = RoundedCornerShape(14.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadResolutionDialog(
    title: String,
    sources: List<PlaybackSource>,
    isEnqueuing: Boolean = false,
    onSelectSource: (PlaybackSource) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val authorisedSources = remember(sources) { sources.filter { it.isAuthorised } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        modifier = Modifier.testTag("download_resolution_dialog"),
        title = {
            Text(
                text = "Download",
                style = typography.sheetTitle,
                color = colors.textPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Choose a video quality for \"$title\".",
                    style = typography.bodySecondary,
                    color = colors.textSecondary
                )
                if (authorisedSources.isEmpty()) {
                    Text(
                        text = "No downloadable video options are available for this title.",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                } else {
                    authorisedSources.forEach { source ->
                        val isAdaptive = source.format.equals("DASH", ignoreCase = true) ||
                            source.format.equals("HLS", ignoreCase = true) ||
                            source.url.contains(".mpd", ignoreCase = true) ||
                            source.url.contains(".m3u8", ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surfaceSecondary,
                            border = BorderStroke(0.75.dp, colors.borderSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !isEnqueuing && !isAdaptive) {
                                    onSelectSource(source)
                                    onDismiss()
                                }
                                .testTag("download_quality_option_${source.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${source.qualityLabel} · ${source.format}",
                                        style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (isAdaptive) colors.textSecondary else colors.textPrimary
                                    )
                                    val metaParts = buildList {
                                        if (isAdaptive) add("Streaming only")
                                        source.sizeMb?.takeIf { it > 0.0 }?.let { mb ->
                                            add(formatDownloadSizeMb(mb))
                                        }
                                    }
                                    if (metaParts.isNotEmpty()) {
                                        Text(
                                            text = metaParts.joinToString(" · "),
                                            style = typography.caption,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (!isAdaptive) {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Download),
                                        contentDescription = "Download ${source.qualityLabel}",
                                        tint = colors.accentPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.textSecondary)
            }
        }
    )
}

@Composable
fun PosterViewerDialog(
    imageUrl: String,
    title: String,
    onDismiss: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val viewerContext = androidx.compose.ui.platform.LocalContext.current
    val fullResolutionRequest = remember(imageUrl) {
        LaterboxImageRequests.fullOriginal(viewerContext, imageUrl)
    }
    var zoomScale by remember(imageUrl) { mutableFloatStateOf(1f) }
    var panOffset by remember(imageUrl) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var containerSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var isLoadingFullRes by remember(imageUrl) { mutableStateOf(imageUrl.isNotBlank()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .onSizeChanged { containerSize = it }
                .pointerInput(imageUrl) {
                    detectTapGestures(
                        onTap = {
                            if (zoomScale > 1.05f) {
                                zoomScale = 1f
                                panOffset = androidx.compose.ui.geometry.Offset.Zero
                            } else {
                                onDismiss()
                            }
                        },
                        onDoubleTap = {
                            if (zoomScale > 1.05f) {
                                zoomScale = 1f
                                panOffset = androidx.compose.ui.geometry.Offset.Zero
                            } else {
                                zoomScale = 2.5f
                            }
                        }
                    )
                }
                .pointerInput(imageUrl) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (zoomScale * zoom).coerceIn(1f, 4f)
                        zoomScale = nextScale
                        panOffset = if (nextScale > 1.01f) {
                            val maxPanX = ((containerSize.width.takeIf { it > 0 } ?: 1080) * (nextScale - 1f) / 2f)
                            val maxPanY = ((containerSize.height.takeIf { it > 0 } ?: 1920) * (nextScale - 1f) / 2f)
                            androidx.compose.ui.geometry.Offset(
                                x = (panOffset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                y = (panOffset.y + pan.y).coerceIn(-maxPanY, maxPanY)
                            )
                        } else {
                            androidx.compose.ui.geometry.Offset.Zero
                        }
                    }
                }
                .testTag("detail_poster_viewer_dialog"),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = fullResolutionRequest,
                contentDescription = title,
                contentScale = ContentScale.Fit,
                onSuccess = { isLoadingFullRes = false },
                onError = { isLoadingFullRes = false },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .aspectRatio(2f / 3f)
                    .graphicsLayer(
                        scaleX = zoomScale,
                        scaleY = zoomScale,
                        translationX = panOffset.x,
                        translationY = panOffset.y
                    )
                    .clip(RoundedCornerShape(16.dp))
            )
            if (isLoadingFullRes) {
                CircularProgressIndicator(
                    color = colors.accentPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(32.dp)
                )
            }
            Surface(
                shape = CircleShape,
                color = colors.surfaceElevated.copy(alpha = 0.85f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(20.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("detail_poster_viewer_close")
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Close),
                        contentDescription = "Close poster",
                        tint = colors.textPrimary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonFilmographyBottomSheet(
    member: CastMember,
    filmography: PersonFilmography?,
    isLoading: Boolean,
    errorMessage: String?,
    onOpenCredit: (providerId: String, titleId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceElevated,
        modifier = Modifier.testTag("person_filmography_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .aspectRatio(1f)
                        .clip(CircleShape)
                        .background(colors.surfaceSecondary)
                        .border(0.75.dp, colors.borderSubtle, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    val img = filmography?.imageUrl ?: member.imageUrl
                    if (!img.isNullOrBlank()) {
                        val avatarContext = androidx.compose.ui.platform.LocalContext.current
                        val avatarRequest = remember(img) { LaterboxImageRequests.avatar(avatarContext, img) }
                        AsyncImage(
                            model = avatarRequest,
                            contentDescription = member.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            painter = painterResource(LaterboxIcons.User),
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = filmography?.name ?: member.name,
                        style = typography.sheetTitle,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    member.role?.takeIf { it.isNotBlank() }?.let { role ->
                        Text(
                            text = "as $role",
                            style = typography.bodySecondary,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            when {
                isLoading -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = colors.accentPrimary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Loading credits...",
                            style = typography.bodySecondary,
                            color = colors.textSecondary
                        )
                    }
                }
                !errorMessage.isNullOrBlank() -> {
                    Text(
                        text = errorMessage,
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
                filmography == null || filmography.credits.isEmpty() -> {
                    Text(
                        text = "No additional catalogue credits found for ${member.name}.",
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
                else -> {
                    Text(
                        text = "Known For (${filmography.credits.size})",
                        style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(filmography.credits, key = { it.compositeId }, contentType = { "movie_card" }) { credit ->
                            MoviePosterCard(
                                item = credit,
                                width = 112.dp,
                                onClick = {
                                    onDismiss()
                                    onOpenCredit(credit.providerId, credit.id)
                                },
                                testTag = "person_credit_${credit.id}"
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DownloadOptionsBottomSheet(
    title: String,
    kind: MediaKind,
    sources: List<PlaybackSource>,
    subtitles: List<SubtitleTrack>,
    seasons: List<SeasonSummary>,
    selectedSeasonNumber: Int?,
    currentEpisodes: List<EpisodeItem>,
    seriesSummary: MovieTitleSummary? = null,
    offlineMatches: List<com.laterbox.app.movies.domain.model.OfflineMediaMatch> = emptyList(),
    isEnqueuing: Boolean = false,
    isLoadingEpisodeSizes: Boolean = false,
    onSelectSeason: (Int) -> Unit = {},
    onSelectSource: (PlaybackSource) -> Unit,
    onDownloadBatch: (seasonNumber: Int, episodeNumbers: List<Int>, preferredQualityHeight: Int?) -> Unit,
    onRequestDownloadAll: ((seasonNumber: Int, groupKey: String, groupLabel: String, preferredQualityHeight: Int?, scopedEpisodeNumbers: List<Int>) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val authorisedSources = remember(sources) { sources.filter { it.isAuthorised } }
    val progressiveSources = remember(authorisedSources) {
        authorisedSources.filter { src ->
            !src.format.equals("DASH", ignoreCase = true) &&
                !src.format.equals("HLS", ignoreCase = true) &&
                !src.url.contains(".mpd", ignoreCase = true) &&
                !src.url.contains(".m3u8", ignoreCase = true)
        }
    }

    var batchSeason by remember(selectedSeasonNumber, seasons) {
        mutableIntStateOf(selectedSeasonNumber ?: seasons.firstOrNull()?.seasonNumber ?: 1)
    }

    val currentSeasonObj = remember(batchSeason, seasons) {
        seasons.firstOrNull { it.seasonNumber == batchSeason }
    }

    val availableQualityHeights = remember(progressiveSources, currentEpisodes, currentSeasonObj, batchSeason) {
        buildSet {
            progressiveSources.map { it.qualityHeight }.filter { it > 0 }.forEach { add(it) }
            currentEpisodes
                .filter { it.seasonNumber == batchSeason }
                .flatMap { it.sizesMbByQuality.keys }
                .filter { it > 0 }
                .forEach { add(it) }
            currentSeasonObj?.availableResolutions?.filter { it > 0 }?.forEach { add(it) }
        }.sortedDescending()
    }

    var batchPreferredQualityHeight by remember(availableQualityHeights) {
        mutableStateOf(availableQualityHeights.firstOrNull())
    }

    val offlineIndex = remember(offlineMatches) {
        OfflineAvailabilityIndex.from(offlineMatches)
    }

    val downloadedEpisodesForSelectedQuality = remember(
        offlineIndex,
        offlineMatches,
        seriesSummary?.providerId,
        seriesSummary?.id,
        seriesSummary?.canonicalId,
        batchSeason,
        batchPreferredQualityHeight
    ) {
        if (offlineMatches.isEmpty()) return@remember emptySet()
        if (seriesSummary != null) {
            offlineIndex.downloadedEpisodesForSeason(
                providerId = seriesSummary.providerId,
                titleId = seriesSummary.id,
                seasonNumber = batchSeason,
                canonicalId = seriesSummary.canonicalId,
                qualityHeight = batchPreferredQualityHeight
            )
        } else {
            buildSet {
                for (match in offlineMatches) {
                    val s = match.seasonNumber ?: continue
                    val e = match.episodeNumber ?: continue
                    if (s != batchSeason) continue
                    val matchHeight = Regex("(\\d{3,4})").find(match.qualityLabel.orEmpty())
                        ?.groupValues?.getOrNull(1)?.toIntOrNull()
                    if (batchPreferredQualityHeight == null || matchHeight == batchPreferredQualityHeight) {
                        add(e)
                    }
                }
            }
        }
    }

    val batchSourceEpisodes = remember(batchSeason, seasons, currentEpisodes, selectedSeasonNumber) {
        val loadedForSeason = currentEpisodes.filter { it.seasonNumber == batchSeason }
        val seasonObj = seasons.firstOrNull { it.seasonNumber == batchSeason }
        when {
            batchSeason == selectedSeasonNumber && loadedForSeason.isNotEmpty() -> loadedForSeason
            batchSeason == selectedSeasonNumber && currentEpisodes.isNotEmpty() -> currentEpisodes
            seasonObj != null && seasonObj.availableEpisodes.isNotEmpty() ->
                seasonObj.availableEpisodes.distinct().sorted().map { epNum ->
                    EpisodeItem(
                        id = "batch_${batchSeason}_$epNum",
                        seasonNumber = batchSeason,
                        episodeNumber = epNum,
                        title = "Episode $epNum"
                    )
                }
            seasonObj != null && seasonObj.episodeCount > 0 ->
                (1..seasonObj.episodeCount).map { epNum ->
                    EpisodeItem(
                        id = "batch_${batchSeason}_$epNum",
                        seasonNumber = batchSeason,
                        episodeNumber = epNum,
                        title = "Episode $epNum"
                    )
                }
            else -> emptyList()
        }
    }

    val isOnePieceAnime = remember(seriesSummary, seasons, batchSourceEpisodes) {
        OnePieceEpisodeRangeBuilder.isOnePieceAnime(
            summary = seriesSummary,
            seasons = seasons,
            episodes = batchSourceEpisodes
        )
    }
    val onePieceRanges = remember(isOnePieceAnime, batchSourceEpisodes) {
        if (isOnePieceAnime && batchSourceEpisodes.isNotEmpty()) {
            OnePieceEpisodeRangeBuilder.buildRanges(batchSourceEpisodes)
        } else {
            emptyList()
        }
    }
    var selectedRangeKey by remember(batchSeason, seriesSummary?.id) {
        mutableStateOf<String?>(null)
    }
    val activeRange = remember(onePieceRanges, selectedRangeKey) {
        if (onePieceRanges.isEmpty()) {
            null
        } else {
            onePieceRanges.firstOrNull { it.key == selectedRangeKey } ?: onePieceRanges.first()
        }
    }
    val displayedEpisodes = remember(activeRange, batchSourceEpisodes) {
        activeRange?.episodes ?: batchSourceEpisodes
    }
    val displayedEpisodeNumbers = remember(displayedEpisodes) {
        displayedEpisodes.map { it.episodeNumber }.distinct()
    }

    // Keyed only by batchSeason / series id so switching episode ranges preserves multi-range selections
    var selectedEpisodes by remember(batchSeason, seriesSummary?.id) {
        mutableStateOf(emptySet<Int>())
    }
    LaunchedEffect(downloadedEpisodesForSelectedQuality) {
        if (downloadedEpisodesForSelectedQuality.isNotEmpty()) {
            val filtered = selectedEpisodes - downloadedEpisodesForSelectedQuality
            if (filtered != selectedEpisodes) {
                selectedEpisodes = filtered
            }
        }
    }
    val episodeListState = rememberLazyListState()
    LaunchedEffect(activeRange?.key) {
        if (activeRange != null) {
            episodeListState.scrollToItem(0)
        }
    }

    val isTvSeriesExperience = kind.isEpisodic && seasons.isNotEmpty()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceElevated,
        modifier = Modifier.testTag("download_resolution_dialog")
    ) {
        if (isTvSeriesExperience) {
            val maxSheetHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.78f).dp
                .coerceIn(320.dp, 620.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
            ) {
                // Fixed header + filter controls above the scrollable episode list
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Download episodes",
                            style = typography.sheetTitle,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Select a season, video quality, and episodes for \"$title\".",
                            style = typography.bodySecondary,
                            color = colors.textSecondary
                        )
                    }

                    // Season selector chips + (for One Piece anime only) 100-episode range selector pills
                    if (seasons.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.testTag("batch_seasons_and_ranges_row")
                        ) {
                            items(seasons, key = { "batch_s_${it.seasonNumber}" }, contentType = { "season_chip" }) { season ->
                                val selected = batchSeason == season.seasonNumber
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) colors.accentPrimary else colors.surfaceSecondary,
                                    border = BorderStroke(
                                        0.75.dp,
                                        if (selected) colors.accentPrimary else colors.borderSubtle
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            if (batchSeason != season.seasonNumber) {
                                                batchSeason = season.seasonNumber
                                                onSelectSeason(season.seasonNumber)
                                            }
                                        }
                                        .testTag("batch_season_chip_${season.seasonNumber}")
                                ) {
                                    Text(
                                        text = "Season ${season.seasonNumber}",
                                        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) colors.onAccentPrimary else colors.textPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }

                            if (onePieceRanges.isNotEmpty()) {
                                item(key = "batch_one_piece_range_divider") {
                                    Box(
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp)
                                            .width(1.dp)
                                            .height(20.dp)
                                            .background(colors.borderSubtle.copy(alpha = 0.85f))
                                            .testTag("batch_one_piece_range_divider")
                                    )
                                }

                                items(
                                    items = onePieceRanges,
                                    key = { range -> "batch_one_piece_range_${range.key}" },
                                    contentType = { "range_chip" }
                                ) { range ->
                                    val isRangeSelected = activeRange?.key == range.key
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = Color.Transparent,
                                        border = BorderStroke(
                                            width = if (isRangeSelected) 1.5.dp else 0.75.dp,
                                            color = if (isRangeSelected) colors.accentPrimary else colors.borderSubtle
                                        ),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable { selectedRangeKey = range.key }
                                            .testTag("batch_one_piece_range_chip_${range.key}")
                                    ) {
                                        Text(
                                            text = range.label,
                                            style = typography.caption.copy(
                                                fontWeight = if (isRangeSelected) FontWeight.SemiBold else FontWeight.Medium
                                            ),
                                            color = if (isRangeSelected) {
                                                if (colors.isDark) Color.White else Color.Black
                                            } else {
                                                colors.textSecondary
                                            },
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Resolution selector chips
                    if (availableQualityHeights.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Quality",
                                style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textSecondary
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(availableQualityHeights, key = { "bq_$it" }) { qualityHeight ->
                                    val selected = batchPreferredQualityHeight == qualityHeight
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) colors.accentContainer else colors.surfaceSecondary,
                                        border = BorderStroke(
                                            0.75.dp,
                                            if (selected) colors.accentPrimary else colors.borderSubtle
                                        ),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { batchPreferredQualityHeight = qualityHeight }
                                            .testTag("batch_quality_chip_$qualityHeight")
                                    ) {
                                        Text(
                                            text = "${qualityHeight}p",
                                            style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (selected) colors.accentPrimary else colors.textSecondary,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Available subtitles
                    if (subtitles.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Subtitles included",
                                style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textSecondary
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(subtitles.distinctBy { it.language }.take(8), key = { "sub_${it.id}" }) { track ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = colors.surfaceSecondary,
                                        border = BorderStroke(0.5.dp, colors.borderSubtle)
                                    ) {
                                        Text(
                                            text = track.language,
                                            style = typography.caption,
                                            color = colors.textSecondary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val headerCountText = if (activeRange != null && selectedEpisodes.isNotEmpty()) {
                            "Episodes (${displayedEpisodes.size}) · ${selectedEpisodes.size} selected"
                        } else {
                            "Episodes (${displayedEpisodes.size})"
                        }
                        Text(
                            text = headerCountText,
                            style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary
                        )
                        val selectableEpisodeNumbers = displayedEpisodeNumbers.filterNot { it in downloadedEpisodesForSelectedQuality }
                        if (selectableEpisodeNumbers.isNotEmpty()) {
                            val allDisplayedSelected = selectableEpisodeNumbers.all { it in selectedEpisodes }
                            TextButton(
                                onClick = {
                                    selectedEpisodes = if (allDisplayedSelected) {
                                        selectedEpisodes - selectableEpisodeNumbers.toSet()
                                    } else {
                                        selectedEpisodes + selectableEpisodeNumbers
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.testTag("batch_select_all_button")
                            ) {
                                Text(
                                    text = if (allDisplayedSelected) {
                                        if (activeRange != null) "Clear Range" else "Clear All"
                                    } else {
                                        "Select All (${selectableEpisodeNumbers.size})"
                                    },
                                    style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accentPrimary
                                )
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.75.dp, color = colors.borderSubtle)
                }

                // Scrollable selectable episode list
                LazyColumn(
                    state = episodeListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .padding(horizontal = 16.dp)
                        .testTag("download_options_list"),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (displayedEpisodes.isEmpty()) {
                        item(key = "dl_no_episodes") {
                            Text(
                                text = "No downloadable episodes found for Season $batchSeason.",
                                style = typography.metaText,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = displayedEpisodes,
                            key = { index, ep -> "batch_ep_${batchSeason}_${ep.id}_${ep.episodeNumber}_$index" },
                            contentType = { _, _ -> "batch_episode" }
                        ) { _, episodeItem ->
                            val epNum = episodeItem.episodeNumber
                            val isDownloadedForQuality = epNum in downloadedEpisodesForSelectedQuality
                            val checked = !isDownloadedForQuality && (epNum in selectedEpisodes)
                            val targetQ = batchPreferredQualityHeight
                            val exactSizeMb = targetQ?.let { q ->
                                episodeItem.sizesMbByQuality[q]
                                    ?: if (epNum == 1 && batchSeason == (selectedSeasonNumber ?: 1)) {
                                        progressiveSources.firstOrNull { it.qualityHeight == q }?.sizeMb
                                    } else {
                                        null
                                    }
                            }
                            val fallbackLowerEntry = if (exactSizeMb == null && targetQ != null) {
                                episodeItem.sizesMbByQuality
                                    .entries
                                    .filter { it.key <= targetQ && it.value > 0.0 }
                                    .maxByOrNull { it.key }
                            } else {
                                null
                            }

                            val sizeSubtitle = when {
                                isDownloadedForQuality ->
                                    targetQ?.let { "Downloaded · ${it}p" } ?: "Already downloaded"
                                exactSizeMb != null && exactSizeMb > 0.0 ->
                                    "${targetQ}p · ${formatDownloadSizeMb(exactSizeMb)}"
                                fallbackLowerEntry != null ->
                                    "${fallbackLowerEntry.key}p · ${formatDownloadSizeMb(fallbackLowerEntry.value)}"
                                episodeItem.sizesMbByQuality.isNotEmpty() && targetQ != null ->
                                    "Not available in ${targetQ}p"
                                isLoadingEpisodeSizes ->
                                    "Calculating size..."
                                targetQ != null ->
                                    "${targetQ}p"
                                else ->
                                    "Standard quality"
                            }

                            val epTitleText = episodeItem.title
                                .takeIf { it.isNotBlank() && !it.equals("Episode $epNum", ignoreCase = true) }
                            val primaryLabel = when {
                                epNum <= 0 -> if (epTitleText != null) "Special — $epTitleText" else "Special"
                                epTitleText != null -> "S$batchSeason · E$epNum — $epTitleText"
                                else -> "S$batchSeason · E$epNum · Episode $epNum"
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.surfaceSecondary)
                                    .clickable(enabled = !isDownloadedForQuality) {
                                        selectedEpisodes = if (checked) {
                                            selectedEpisodes - epNum
                                        } else {
                                            selectedEpisodes + epNum
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("batch_episode_row_$epNum"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = primaryLabel,
                                        style = typography.uiLabel.copy(fontWeight = FontWeight.Medium),
                                        color = if (isDownloadedForQuality) colors.textSecondary else colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = sizeSubtitle,
                                        style = typography.caption,
                                        color = if (isDownloadedForQuality) colors.accentPrimary else colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isDownloadedForQuality) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .testTag("batch_episode_downloaded_$epNum"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painter = painterResource(LaterboxIcons.Check),
                                            contentDescription = "Already downloaded",
                                            tint = colors.accentPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                } else {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { nowChecked ->
                                            selectedEpisodes = if (nowChecked) {
                                                selectedEpisodes + epNum
                                            } else {
                                                selectedEpisodes - epNum
                                            }
                                        },
                                        modifier = Modifier.testTag("batch_episode_checkbox_$epNum")
                                    )
                                }
                            }
                        }
                    }
                }

                // Sticky bottom download CTA container (outside LazyColumn)
                Surface(
                    color = colors.surfaceElevated,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        HorizontalDivider(
                            thickness = 0.75.dp,
                            color = colors.borderSubtle,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                        val count = selectedEpisodes.size
                        val buttonText = when {
                            count == 0 -> "Select episodes to download"
                            count == 1 -> "Download 1 episode"
                            else -> "Download $count episodes"
                        }
                        val scopedNumbers = if (onRequestDownloadAll != null && batchSourceEpisodes.isNotEmpty()) {
                            remember(activeRange, batchSourceEpisodes) {
                                if (activeRange != null) {
                                    batchSourceEpisodes
                                        .filter { activeRange.containsEpisode(it.episodeNumber) }
                                        .map { it.episodeNumber }
                                } else {
                                    batchSourceEpisodes.map { it.episodeNumber }
                                }
                            }
                        } else emptyList()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                text = buttonText,
                                onClick = {
                                    onDownloadBatch(
                                        batchSeason,
                                        selectedEpisodes.sorted(),
                                        batchPreferredQualityHeight
                                    )
                                    onDismiss()
                                },
                                enabled = !isEnqueuing && selectedEpisodes.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("batch_download_confirm_button")
                            )

                            if (onRequestDownloadAll != null && scopedNumbers.isNotEmpty()) {
                                val scopeGroupKey = activeRange?.key ?: "season_$batchSeason"
                                val scopeGroupLabel = if (activeRange != null) "Eps ${activeRange.label}" else "Season $batchSeason"
                                com.laterbox.app.ui.components.LaterboxSecondaryButton(
                                    text = "Download All $scopeGroupLabel",
                                    onClick = {
                                        onRequestDownloadAll(
                                            batchSeason,
                                            scopeGroupKey,
                                            scopeGroupLabel,
                                            batchPreferredQualityHeight,
                                            scopedNumbers
                                        )
                                        onDismiss()
                                    },
                                    enabled = !isEnqueuing,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("download_all_scope_button")
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Movie download sheet experience
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding()
                    .testTag("download_options_list"),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "dl_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Download",
                            style = typography.sheetTitle,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Choose a video quality for \"$title\".",
                            style = typography.bodySecondary,
                            color = colors.textSecondary
                        )
                    }
                }

                if (subtitles.isNotEmpty()) {
                    item(key = "dl_subtitles") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Available Subtitles",
                                style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textSecondary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                subtitles.distinctBy { it.language }.take(6).forEach { track ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = colors.surfaceSecondary,
                                        border = BorderStroke(0.5.dp, colors.borderSubtle)
                                    ) {
                                        Text(
                                            text = track.language,
                                            style = typography.caption,
                                            color = colors.textSecondary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (authorisedSources.isEmpty()) {
                    item(key = "dl_no_sources") {
                        Text(
                            text = "No downloadable video options are available for this title.",
                            style = typography.metaText,
                            color = colors.textSecondary
                        )
                    }
                } else {
                    items(authorisedSources, key = { "dl_src_${it.id}" }) { source ->
                        val isAdaptive = source.format.equals("DASH", ignoreCase = true) ||
                            source.format.equals("HLS", ignoreCase = true) ||
                            source.url.contains(".mpd", ignoreCase = true) ||
                            source.url.contains(".m3u8", ignoreCase = true)
                        val isQualityDownloaded = seriesSummary != null && !isAdaptive &&
                            offlineIndex.hasMovieQuality(
                                providerId = seriesSummary.providerId,
                                titleId = seriesSummary.id,
                                qualityHeight = source.qualityHeight.takeIf { it > 0 }
                                    ?: Regex("(\\d{3,4})").find(source.qualityLabel)?.groupValues?.getOrNull(1)?.toIntOrNull(),
                                canonicalId = seriesSummary.canonicalId
                            )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surfaceSecondary,
                            border = BorderStroke(0.75.dp, colors.borderSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !isEnqueuing && !isAdaptive) {
                                    onSelectSource(source)
                                    onDismiss()
                                }
                                .testTag("download_quality_option_${source.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${source.qualityLabel} · ${source.format}",
                                        style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (isAdaptive) colors.textSecondary else colors.textPrimary
                                    )
                                    val metaParts = buildList {
                                        if (isAdaptive) add("Streaming only")
                                        source.sizeMb?.takeIf { it > 0.0 }?.let { mb ->
                                            add(formatDownloadSizeMb(mb))
                                        }
                                    }
                                    if (metaParts.isNotEmpty()) {
                                        Text(
                                            text = metaParts.joinToString(" · "),
                                            style = typography.caption,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (isQualityDownloaded) {
                                    OfflineAvailabilityBadge(
                                        availability = OfflineMediaAvailability(OfflineAvailabilityStatus.MOVIE_READY),
                                        compact = true,
                                        modifier = Modifier.testTag("download_quality_ready_${source.id}")
                                    )
                                } else if (!isAdaptive) {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Download),
                                        contentDescription = "Download ${source.qualityLabel}",
                                        tint = colors.accentPrimary,
                                        modifier = Modifier.size(18.dp)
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

private fun formatDownloadSizeMb(sizeMb: Double): String {
    return if (sizeMb >= 1024.0) {
        String.format(Locale.US, "%.1f GB", sizeMb / 1024.0)
    } else {
        String.format(Locale.US, "%.0f MB", sizeMb)
    }
}

private fun formatResumeTime(positionMs: Long, durationMs: Long): String {
    val posMin = (positionMs / 60_000L).coerceAtLeast(0L)
    return if (durationMs > 0L) {
        val totalMin = (durationMs / 60_000L).coerceAtLeast(1L)
        "${posMin}m / ${totalMin}m"
    } else {
        "At ${posMin}m"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MoviesSearchSuggestionsDropdown(
    query: String,
    suggestions: List<SearchSuggestion>,
    recentSearches: List<String>,
    isLoading: Boolean,
    errorMessage: String?,
    containerTag: String,
    suggestionTagPrefix: String,
    onSuggestionClick: (SearchSuggestion) -> Unit,
    onSubmitQuery: (String) -> Unit,
    onClearRecent: () -> Unit,
    modifier: Modifier = Modifier,
    librarySuggestions: List<LibrarySearchSuggestion> = emptyList(),
    offlineLookup: OfflineAvailabilityIndex? = null,
    onLibrarySuggestionClick: (LibrarySearchSuggestion) -> Unit = {}
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val trimmedQuery = query.trim()
    val hasQuery = trimmedQuery.length >= 2
    val uniqueRecent = remember(recentSearches) {
        recentSearches
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.US) }
            .take(8)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.borderSubtle),
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .testTag(containerTag)
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp)
        ) {
            // A. Your Searches (when query is empty/short)
            if (!hasQuery && uniqueRecent.isNotEmpty()) {
                Column(modifier = Modifier.testTag("${containerTag}_your_searches")) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Your Searches",
                            style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textSecondary
                        )
                        TextButton(
                            onClick = onClearRecent,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.testTag("${containerTag}_clear_recent")
                        ) {
                            Text("Clear", style = typography.caption, color = colors.accentPrimary)
                        }
                    }
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        uniqueRecent.forEach { recent ->
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = colors.surfaceSecondary,
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { onSubmitQuery(recent) }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = recent,
                                        style = typography.caption.copy(fontSize = 11.sp),
                                        color = colors.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // B. Your Library (navigable local items)
            if (librarySuggestions.isNotEmpty()) {
                if (!hasQuery && uniqueRecent.isNotEmpty()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        thickness = 0.5.dp,
                        color = colors.borderSubtle
                    )
                }
                Column(modifier = Modifier.testTag("${containerTag}_your_library")) {
                    Text(
                        text = "Your Library",
                        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                    librarySuggestions.forEachIndexed { idx, entry ->
                        val summary = entry.summary
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onLibrarySuggestionClick(entry) }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("library_suggestion_item_${summary.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 34.dp, height = 48.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.surfaceSecondary),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!summary.posterUrl.isNullOrBlank()) {
                                    val thumbContext = androidx.compose.ui.platform.LocalContext.current
                                    val thumbRequest = remember(summary.posterUrl) {
                                        LaterboxImageRequests.posterMicro(thumbContext, summary.posterUrl)
                                    }
                                    AsyncImage(
                                        model = thumbRequest,
                                        contentDescription = summary.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Movies),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = colors.textTertiary
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = summary.title,
                                    style = typography.uiLabel,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val metaLine = listOfNotNull(
                                    summary.kind.label,
                                    summary.releaseYear?.toString(),
                                    entry.sourceLabel
                                ).joinToString(" · ")
                                Text(
                                    text = metaLine,
                                    style = typography.caption,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                painter = painterResource(LaterboxIcons.ArrowUpRight),
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = colors.textTertiary
                            )
                        }
                        if (idx < librarySuggestions.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp, color = colors.borderSubtle)
                        }
                    }
                }
            }

            // C. Search Suggestions (upstream keyword autocomplete)
            if (hasQuery) {
                if (librarySuggestions.isNotEmpty()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        thickness = 0.5.dp,
                        color = colors.borderSubtle
                    )
                }
                Column(modifier = Modifier.testTag("${containerTag}_search_suggestions")) {
                    Text(
                        text = "Search Suggestions",
                        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                    when {
                        isLoading && suggestions.isEmpty() -> {
                            com.laterbox.app.ui.components.SearchSuggestionSkeletonRows(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("${containerTag}_loading")
                            )
                        }
                        !errorMessage.isNullOrBlank() && suggestions.isEmpty() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("${containerTag}_error"),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = errorMessage,
                                    style = typography.metaText,
                                    color = colors.textSecondary
                                )
                                Text(
                                    text = "Search all titles for \"$trimmedQuery\"",
                                    style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accentPrimary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onSubmitQuery(trimmedQuery) }
                                        .padding(vertical = 4.dp)
                                )
                            }
                        }
                        suggestions.isNotEmpty() -> {
                            val libraryKeys = remember(librarySuggestions) {
                                buildSet {
                                    librarySuggestions.forEach { entry ->
                                        add("${entry.summary.providerId.trim()}:${entry.summary.id.trim()}".lowercase(Locale.US))
                                        add("${entry.summary.title.trim().lowercase(Locale.US)}:${entry.summary.releaseYear ?: ""}")
                                    }
                                }
                            }
                            val dedupedSuggestions = remember(suggestions, libraryKeys) {
                                suggestions.filterNot { s ->
                                    val idKey = "${s.providerId.trim()}:${s.id.trim()}".lowercase(Locale.US)
                                    val titleKey = "${s.title.trim().lowercase(Locale.US)}:${s.releaseYear ?: ""}"
                                    idKey in libraryKeys || titleKey in libraryKeys
                                }
                            }
                            dedupedSuggestions.forEachIndexed { idx, suggestion ->
                                val suggestionTagSuffix = if (suggestion.hasNavigableId) suggestion.id else "idx_$idx"
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSuggestionClick(suggestion) }
                                        .padding(horizontal = 14.dp, vertical = 9.dp)
                                        .testTag("$suggestionTagPrefix$suggestionTagSuffix"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 34.dp, height = 34.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(colors.surfaceSecondary),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painter = painterResource(
                                                if (suggestion.hasNavigableId) LaterboxIcons.Movies else LaterboxIcons.Search
                                            ),
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                            tint = colors.textTertiary
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = suggestion.title,
                                            style = typography.uiLabel,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val subMeta = if (!suggestion.hasNavigableId) {
                                            "Search query"
                                        } else {
                                            listOfNotNull(
                                                suggestion.kind?.label,
                                                suggestion.releaseYear?.toString()
                                            ).ifEmpty { listOf("Title") }.joinToString(" · ")
                                        }
                                        Text(
                                            text = subMeta,
                                            style = typography.caption,
                                            color = colors.textSecondary
                                        )
                                    }
                                    Icon(
                                        painter = painterResource(
                                            if (suggestion.hasNavigableId) LaterboxIcons.ArrowUpRight else LaterboxIcons.Search
                                        ),
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = colors.textTertiary
                                    )
                                }
                                if (idx < dedupedSuggestions.lastIndex) {
                                    HorizontalDivider(thickness = 0.5.dp, color = colors.borderSubtle)
                                }
                            }
                        }
                        else -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSubmitQuery(trimmedQuery) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                                    .testTag("${containerTag}_empty"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "No instant matches for \"$trimmedQuery\"",
                                        style = typography.bodySecondary,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Tap to run full search",
                                        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.accentPrimary
                                    )
                                }
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Search),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = colors.accentPrimary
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
fun TitleReactionMenuSection(
    currentReaction: com.laterbox.app.data.local.entity.TitleReaction?,
    onReact: (com.laterbox.app.data.local.entity.TitleReaction?) -> Unit,
    testTagPrefix: String = "title_feedback",
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp)
            .testTag("${testTagPrefix}_section"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HorizontalDivider(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .testTag("${testTagPrefix}_divider"),
            thickness = 0.75.dp,
            color = colors.borderSubtle.copy(alpha = 0.75f)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val isLiked = currentReaction == com.laterbox.app.data.local.entity.TitleReaction.LIKE
            val isDisliked = currentReaction == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE

            IconButton(
                onClick = {
                    onReact(if (isLiked) null else com.laterbox.app.data.local.entity.TitleReaction.LIKE)
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        if (isLiked) colors.accentPrimary.copy(alpha = 0.14f) else Color.Transparent
                    )
                    .semantics { selected = isLiked }
                    .testTag("${testTagPrefix}_like")
            ) {
                Icon(
                    painter = painterResource(LaterboxIcons.ThumbsUp),
                    contentDescription = if (isLiked) "Remove like" else "Like title",
                    tint = if (isLiked) colors.accentPrimary else colors.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = {
                    onReact(if (isDisliked) null else com.laterbox.app.data.local.entity.TitleReaction.DISLIKE)
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        if (isDisliked) colors.statusDanger.copy(alpha = 0.14f) else Color.Transparent
                    )
                    .semantics { selected = isDisliked }
                    .testTag("${testTagPrefix}_dislike")
            ) {
                Icon(
                    painter = painterResource(LaterboxIcons.ThumbsDown),
                    contentDescription = if (isDisliked) "Remove dislike" else "Dislike title",
                    tint = if (isDisliked) colors.statusDanger else colors.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun BulkDownloadPreflightDialog(
    preflight: com.laterbox.app.media.data.download.BulkDownloadPreflight,
    onConfirm: (allowCellularOverride: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        modifier = Modifier.testTag("bulk_download_preflight_dialog"),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = preflight.scope.ctaLabel,
                    style = typography.sheetTitle,
                    color = colors.textPrimary
                )
                Text(
                    text = "${preflight.seriesTitle} • Quality: ${preflight.qualityDisplayLabel}",
                    style = typography.metaText,
                    color = colors.textSecondary
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${preflight.eligibleEpisodes.size} episode(s) will be queued cleanly and resolved one by one as downloads run.",
                    style = typography.bodySecondary,
                    color = colors.textPrimary
                )
                if (preflight.alreadyDownloadedCount > 0) {
                    Text(
                        text = "• Already downloaded: ${preflight.alreadyDownloadedCount} (skipped)",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                }
                if (preflight.alreadyQueuedCount > 0) {
                    Text(
                        text = "• Already in queue: ${preflight.alreadyQueuedCount} (skipped)",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                }
                if (preflight.unavailableCount > 0) {
                    Text(
                        text = "• Unavailable right now: ${preflight.unavailableCount} (skipped)",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                }
                val sizeSummary = preflight.estimatedKnownBytes?.let { bytes ->
                    val prefix = if (preflight.knownSizeEpisodeCount < preflight.eligibleEpisodes.size) {
                        "Estimated size (${preflight.knownSizeEpisodeCount}/${preflight.eligibleEpisodes.size} known): "
                    } else {
                        "Estimated size: "
                    }
                    "$prefix~${formatStorageBytesCompact(bytes)}"
                } ?: "Episode file size will resolve automatically as each episode starts."
                Text(
                    text = sizeSummary,
                    style = typography.metaText,
                    color = colors.textSecondary
                )
                if (preflight.availableStorageBytes != Long.MAX_VALUE) {
                    Text(
                        text = "Available device storage: ${formatStorageBytesCompact(preflight.availableStorageBytes)}",
                        style = typography.metaText,
                        color = if (preflight.hasEnoughStorage) colors.textSecondary else colors.statusDanger
                    )
                }
                if (!preflight.hasEnoughStorage) {
                    Text(
                        text = "Not enough storage space for this batch. Free up space before downloading.",
                        style = typography.metaText.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.statusDanger
                    )
                }
                if (preflight.requiresWifiWarning) {
                    Text(
                        text = "You are on a metered connection. Downloads run best on Wi-Fi unless cellular is allowed.",
                        style = typography.metaText,
                        color = colors.accentPrimary
                    )
                }
            }
        },
        confirmButton = {
            com.laterbox.app.ui.components.LaterboxPrimaryButton(
                text = "Queue ${preflight.eligibleEpisodes.size}",
                onClick = { onConfirm(preflight.requiresWifiWarning) },
                enabled = preflight.eligibleEpisodes.isNotEmpty() && preflight.hasEnoughStorage,
                modifier = Modifier.testTag("bulk_download_confirm_button")
            )
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("bulk_download_cancel_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun BulkDownloadBatchProgressCard(
    batch: com.laterbox.app.media.data.download.BulkDownloadBatchProgress,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetryFailed: (String) -> Unit,
    onCancel: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val completedFraction = if (batch.totalCount > 0) {
        (batch.completedCount.toFloat() / batch.totalCount.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = modifier
            .fillMaxWidth()
            .testTag("bulk_download_batch_card_${batch.batchId}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${batch.groupLabel} • ${batch.qualityLabel}",
                    style = typography.uiLabel,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${batch.completedCount}/${batch.totalCount} done",
                    style = typography.metaText,
                    color = colors.accentPrimary
                )
            }
            androidx.compose.material3.LinearProgressIndicator(
                progress = { completedFraction },
                color = colors.accentPrimary,
                trackColor = colors.surfaceSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
            val statusDetail = buildString {
                append(batch.state.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() })
                if (batch.queuedCount > 0) append(" • ${batch.queuedCount} queued")
                if (batch.failedCount > 0) append(" • ${batch.failedCount} failed")
                if (batch.skippedCount > 0) append(" • ${batch.skippedCount} skipped")
            }
            Text(
                text = statusDetail,
                style = typography.metaText,
                color = colors.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (batch.state) {
                    com.laterbox.app.media.data.db.entity.DownloadBatchState.QUEUED,
                    com.laterbox.app.media.data.db.entity.DownloadBatchState.RUNNING -> {
                        TextButton(onClick = { onPause(batch.batchId) }) { Text("Pause") }
                    }
                    com.laterbox.app.media.data.db.entity.DownloadBatchState.PAUSED -> {
                        TextButton(onClick = { onResume(batch.batchId) }) { Text("Resume") }
                    }
                    com.laterbox.app.media.data.db.entity.DownloadBatchState.COMPLETED_WITH_FAILURES,
                    com.laterbox.app.media.data.db.entity.DownloadBatchState.FAILED -> {
                        TextButton(onClick = { onRetryFailed(batch.batchId) }) { Text("Retry Failed") }
                    }
                    else -> Unit
                }
                if (batch.state != com.laterbox.app.media.data.db.entity.DownloadBatchState.COMPLETED &&
                    batch.state != com.laterbox.app.media.data.db.entity.DownloadBatchState.CANCELLED
                ) {
                    TextButton(onClick = { onCancel(batch.batchId) }) {
                        Text("Cancel", color = colors.statusDanger)
                    }
                }
            }
        }
    }
}

internal fun formatStorageBytesCompact(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(java.util.Locale.US, "%.0f MB", mb)
    }
}


