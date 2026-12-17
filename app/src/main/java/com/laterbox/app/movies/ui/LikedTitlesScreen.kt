package com.laterbox.app.movies.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.ui.components.LaterboxFrostedChildTopBar
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.components.rememberLaterboxHazeState
import com.laterbox.app.ui.theme.LaterboxTheme

@Composable
fun LikedTitlesScreen(
    likedTitles: List<MovieTitleSummary>,
    onBackClick: () -> Unit,
    onOpenDetail: (providerId: String, titleId: String) -> Unit,
    onUnlikeTitle: (MovieTitleSummary) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val topBarHazeState = rememberLaterboxHazeState()
    val density = LocalDensity.current
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    val topBarHeightDp = if (topBarHeightPx > 0) with(density) { topBarHeightPx.toDp() } else 56.dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("liked_titles_screen")
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .laterboxBackdropSource(topBarHazeState)
        ) {
            if (likedTitles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topBarHeightDp)
                        .padding(spacing.xl),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = LaterboxIcons.ThumbsUp),
                            contentDescription = null,
                            modifier = Modifier.size(32.dp),
                            tint = colors.textTertiary
                        )
                        Text(
                            text = "No liked titles yet",
                            style = typography.titleLarge,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Titles you like while browsing Watch will appear here.",
                            style = typography.bodySecondary,
                            color = colors.textSecondary
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 112.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = spacing.base,
                        end = spacing.base,
                        top = topBarHeightDp + spacing.sm,
                        bottom = spacing.xxl + LaterboxTheme.bottomChromePadding +
                            androidx.compose.foundation.layout.WindowInsets.navigationBars
                                .asPaddingValues()
                                .calculateBottomPadding()
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(likedTitles, key = { it.stableMediaKey }) { item ->
                        MoviePosterCard(
                            item = item,
                            onClick = { onOpenDetail(item.providerId, item.id) },
                            modifier = Modifier.fillMaxWidth(),
                            titleReaction = TitleReaction.LIKE,
                            onSetTitleReaction = { target, reaction ->
                                if (reaction == null) onUnlikeTitle(target)
                            }
                        )
                    }
                }
            }
        }

        LaterboxFrostedChildTopBar(
            title = "Liked titles",
            onBackClick = onBackClick,
            backButtonTestTag = "liked_titles_back_button",
            hazeState = topBarHazeState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { topBarHeightPx = it.height }
        )
    }
}
