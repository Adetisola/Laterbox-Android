package com.laterbox.app.recap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.LaterboxApplication
import com.laterbox.app.movies.domain.util.DurationFormatter
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxSecondaryButton
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WeeklyRecapScreen(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val context = LocalContext.current
    val isDark = colors.isDark
    val toastController = com.laterbox.app.ui.components.LocalLaterboxToastController.current
    val scope = rememberCoroutineScope()

    var weeksAgo by remember { mutableIntStateOf(0) }
    var recapData by remember { mutableStateOf<WeeklyRecapData?>(null) }
    var isSharing by remember { mutableStateOf(false) }

    LaunchedEffect(weeksAgo) {
        recapData = withContext(Dispatchers.IO) {
            val app = context.applicationContext as? LaterboxApplication ?: return@withContext null
            val db = app.container.database
            val links = db.savedLinkDao().getAllLinksSnapshot()
            val history = db.moviesDao().getWatchHistorySnapshot(250)
            val downloads = db.downloadedAssetDao().getAllAssets().first()
            val window = WeeklyRecapCalculator.localWeekWindow(weeksAgo = weeksAgo)
            WeeklyRecapCalculator.compute(
                links = links,
                watchHistory = history,
                downloads = downloads,
                window = window
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.base, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.ArrowLeft,
                    contentDescription = "Back",
                    onClick = onBackClick
                )
                Spacer(modifier = Modifier.width(spacing.sm))
                Column {
                    Text(
                        text = "Your Week in Laterbox",
                        style = typography.displayLarge.copy(fontSize = 22.sp),
                        color = colors.textPrimary
                    )
                    Text(
                        text = recapData?.weekLabel ?: "Local week summary",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                }
            }
        }

        val navBarBottom = androidx.compose.foundation.layout.WindowInsets.navigationBars
            .asPaddingValues()
            .calculateBottomPadding()
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = spacing.base,
                    end = spacing.base,
                    top = spacing.sm,
                    bottom = spacing.xl + LaterboxTheme.bottomChromePadding + navBarBottom
                ),
            verticalArrangement = Arrangement.spacedBy(spacing.md)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                FilterChip(
                    selected = weeksAgo == 0,
                    onClick = { weeksAgo = 0 },
                    label = {
                        Text(
                            text = "This Week",
                            style = typography.uiLabel.copy(
                                fontWeight = if (weeksAgo == 0) FontWeight.SemiBold else FontWeight.Medium
                            )
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.accentContainer,
                        selectedLabelColor = colors.accentPrimary
                    )
                )
                FilterChip(
                    selected = weeksAgo == 1,
                    onClick = { weeksAgo = 1 },
                    label = {
                        Text(
                            text = "Last Week",
                            style = typography.uiLabel.copy(
                                fontWeight = if (weeksAgo == 1) FontWeight.SemiBold else FontWeight.Medium
                            )
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = colors.accentContainer,
                        selectedLabelColor = colors.accentPrimary
                    )
                )
            }

            val data = recapData
            if (data == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = colors.accentPrimary)
                }
            } else {
                // Hero Bento Card
                BentoCard(
                    modifier = Modifier.fillMaxWidth(),
                    highlighted = data.hasAnyActivity
                ) {
                    Text(
                        text = if (data.isCurrentWeek) "THIS WEEK SO FAR" else "WEEK IN REVIEW",
                        style = typography.metaText.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (!data.hasAnyActivity) {
                        Text(
                            text = "A quiet week so far",
                            style = typography.titleSmall,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Links you save, articles you read, and titles you watch or download this week will appear here.",
                            style = typography.bodySecondary,
                            color = colors.textSecondary
                        )
                    } else {
                        val watchText = DurationFormatter.formatMinutes(data.watchTimeMinutes.toInt()) ?: "0 min"
                        Text(
                            text = "${data.savedLinksCount} saved · $watchText watched",
                            style = typography.titleSmall.copy(fontSize = 22.sp),
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${data.readLinksCount} links read · ${data.episodesCompletedCount} completed · ${data.downloadsCompletedCount} downloaded",
                            style = typography.bodySecondary,
                            color = colors.textSecondary
                        )
                    }
                }

                // 7-Day Rhythm Bento Card
                BentoCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "7-Day Activity Rhythm",
                        style = typography.uiMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Saved links & watched titles per day (${data.weekLabel})",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    val maxTotal = (data.dailyActivity.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
                    val accentColor = colors.accentPrimary
                    val trackColor = colors.borderSubtle
                    val chartDescription = remember(data.dailyActivity) {
                        "7-day activity chart: " + data.dailyActivity.joinToString(", ") { "${it.dayLabel} ${it.total}" }
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(92.dp)
                            .semantics { contentDescription = chartDescription }
                    ) {
                        val barSlot = size.width / 7f
                        val barWidth = (barSlot * 0.44f).coerceAtMost(32.dp.toPx())
                        data.dailyActivity.forEachIndexed { idx, point ->
                            val x = barSlot * idx + (barSlot - barWidth) / 2f
                            val h = if (point.total == 0) 6.dp.toPx()
                            else ((point.total.toFloat() / maxTotal.toFloat()) * (size.height - 8.dp.toPx()))
                                .coerceAtLeast(10.dp.toPx())
                            drawRoundRect(
                                color = if (point.total > 0) accentColor else trackColor,
                                topLeft = Offset(x, size.height - h),
                                size = Size(barWidth, h),
                                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        data.dailyActivity.forEach { point ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = point.dayLabel,
                                    style = typography.metaText.copy(fontSize = 11.sp),
                                    color = colors.textSecondary
                                )
                                Text(
                                    text = "${point.total}",
                                    style = typography.metaText.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                    color = if (point.total > 0) colors.textPrimary else colors.textTertiary
                                )
                            }
                        }
                    }
                }

                // 2-Column Bento Row: Inbox & Reading + Movies & TV
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm)
                ) {
                    BentoCard(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "INBOX & READING",
                            style = typography.metaText.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${data.savedLinksCount}",
                            style = typography.displayLarge.copy(fontSize = 32.sp),
                            color = colors.textPrimary
                        )
                        Text(
                            text = "saved · ${data.readLinksCount} read",
                            style = typography.bodySecondary.copy(fontSize = 12.sp),
                            color = colors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = data.topDomains.firstOrNull()?.let { "Top: ${it.first} (${it.second})" }
                                ?: "No saved domains yet",
                            style = typography.metaText,
                            color = colors.accentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    BentoCard(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "MOVIES & TV",
                            style = typography.metaText.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = DurationFormatter.formatMinutes(data.watchTimeMinutes.toInt()) ?: "0 min",
                            style = typography.displayLarge.copy(fontSize = 26.sp),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${data.moviesWatchedCount} watched · ${data.episodesCompletedCount} completed",
                            style = typography.bodySecondary.copy(fontSize = 12.sp),
                            color = colors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = data.topTitleName ?: "No playback this week",
                            style = typography.metaText,
                            color = colors.accentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Downloads & Queue Balance Bento Card
                BentoCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Offline & Queue",
                                style = typography.uiMedium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "${data.downloadsCompletedCount} completed downloads this week · ${data.inboxUnreadCount} unread waiting in Inbox",
                                style = typography.bodySecondary.copy(fontSize = 12.sp),
                                color = colors.textSecondary
                            )
                        }
                        Icon(
                            painter = painterResource(id = LaterboxIcons.Download),
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                LaterboxSecondaryButton(
                    text = if (isSharing) "Preparing Recap Card..." else "Share Your Week as Image",
                    leadingIcon = LaterboxIcons.Share,
                    enabled = !isSharing,
                    onClick = {
                        scope.launch {
                            isSharing = true
                            val result = WeeklyRecapShareRenderer.shareWeeklyRecap(context, data, isDark)
                            isSharing = false
                            result.onFailure {
                                toastController?.showError("Couldn't share recap image. Please try again.")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun BentoCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = LaterboxTheme.colors
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (highlighted) colors.accentContainer.copy(alpha = 0.45f) else colors.surfaceElevated)
            .border(1.dp, colors.borderSubtle, shape)
            .padding(16.dp)
    ) {
        content()
    }
}
