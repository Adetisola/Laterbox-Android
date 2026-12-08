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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("liked_titles_screen")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.sm, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LaterboxIconButton(
                iconRes = LaterboxIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = onBackClick,
                modifier = Modifier.testTag("liked_titles_back_button")
            )
            Text(
                text = "Liked titles",
                style = typography.titleLarge,
                color = colors.textPrimary
            )
        }

        if (likedTitles.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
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
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.base,
                    end = spacing.base,
                    top = spacing.sm,
                    bottom = spacing.xxl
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
}
