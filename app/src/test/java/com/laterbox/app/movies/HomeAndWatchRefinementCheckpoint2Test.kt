package com.laterbox.app.movies

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.OfflineMediaLookup
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.ui.MoviesHeroCarousel
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeAndWatchRefinementCheckpoint2Test {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeContinueWatching_displaysTopLeftDownloadBadgeForMoviesAndEpisodes_andUpdatesLiveWhenRemoved() {
        val downloadedMovie = WatchHistoryItem(
            compositeId = "moviebox:movie_1",
            providerId = "moviebox",
            titleId = "movie_1",
            kind = MediaKind.MOVIE,
            title = "Downloaded Film",
            positionMs = 120_000L,
            durationMs = 600_000L,
            lastWatchedAt = 1_000L
        )
        val downloadedEpisode = WatchHistoryItem(
            compositeId = "moviebox:series_1",
            providerId = "moviebox",
            titleId = "series_1",
            kind = MediaKind.TV_SERIES,
            title = "Downloaded Series",
            seasonNumber = 1,
            episodeNumber = 2,
            episodeLabel = "S1 · E2",
            positionMs = 60_000L,
            durationMs = 300_000L,
            lastWatchedAt = 2_000L
        )
        val onlineOnlyMovie = WatchHistoryItem(
            compositeId = "moviebox:movie_online",
            providerId = "moviebox",
            titleId = "movie_online",
            kind = MediaKind.MOVIE,
            title = "Online Only Film",
            positionMs = 60_000L,
            durationMs = 300_000L,
            lastWatchedAt = 3_000L
        )
        val initialMatches = listOf(
            OfflineMediaMatch(
                assetId = "asset_m1",
                sourceRef = "moviebox|movie_1",
                localPath = "/tmp/movie_1.mp4",
                qualityLabel = "720p",
                fileSizeBytes = 1024L
            ),
            OfflineMediaMatch(
                assetId = "asset_s1e2",
                sourceRef = "moviebox|series_1|1|2",
                localPath = "/tmp/series_1_s1e2.mp4",
                qualityLabel = "720p",
                fileSizeBytes = 1024L,
                seasonNumber = 1,
                episodeNumber = 2
            )
        )

        var offlineMatches by mutableStateOf(initialMatches)

        composeRule.setContent {
            LaterboxTheme {
                HomeScreen(
                    uiState = HomeUiState(
                        isLoading = false,
                        continueWatching = listOf(downloadedMovie, downloadedEpisode, onlineOnlyMovie),
                        offlineMatches = offlineMatches
                    ),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onAddLinkClick = {},
                    onAssistantClick = {},
                    onNotificationHistoryClick = {},
                    onSettingsClick = {},
                    onOpenInboxTab = {},
                    onOpenWatchTab = {},
                    onOpenCollection = {},
                    onContinueWatchingClick = {},
                    onMoviePickClick = {},
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {},
                    onReminderClick = {},
                    onDismissReminder = {}
                )
            }
        }

        composeRule.onNodeWithTag("continue_watching_offline_movie_1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("continue_watching_offline_series_1", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("continue_watching_offline_movie_online", useUnmergedTree = true).assertDoesNotExist()

        // Removing downloads updates Home badges live without screen recreation
        offlineMatches = emptyList()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("continue_watching_offline_movie_1", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("continue_watching_offline_series_1", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun watchHeroCard_rendersTitleRowAboveCompactMetadataRow_andOmitsMissingFieldsGracefully() {
        val heroItem = MovieTitleSummary(
            id = "hero_ref_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "A Very Long Editorial Cinema Feature Title That Should Truncate Cleanly On One Line",
            releaseYear = 2025,
            genres = listOf("Sci-Fi", "Drama"),
            durationMinutes = 132,
            backdropUrl = "https://img.example.com/hero_bg.jpg",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            isPlayableHint = true
        )

        composeRule.setContent {
            LaterboxTheme {
                MoviesHeroCarousel(
                    banners = listOf(heroItem),
                    watchlistIds = emptySet(),
                    onBannerClick = {},
                    onPlayClick = {},
                    onToggleWatchlist = {},
                    offlineLookup = OfflineMediaLookup.EMPTY,
                    autoAdvanceIntervalMs = 0L
                )
            }
        }

        val titleNode = composeRule.onNodeWithTag("movies_hero_title_hero_ref_1", useUnmergedTree = true)
            .assertIsDisplayed()
        val metaNode = composeRule.onNodeWithTag("movies_hero_meta_hero_ref_1", useUnmergedTree = true)
            .assertIsDisplayed()

        val titleBounds = titleNode.getBoundsInRoot()
        val metaBounds = metaNode.getBoundsInRoot()
        assertTrue(
            "Hero title row (${titleBounds.bottom}) must sit directly above compact metadata row (${metaBounds.top})",
            titleBounds.bottom <= metaBounds.top
        )
        composeRule.onNodeWithText("Movie · 2025 · Sci-Fi · 2 hr 12 min", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun watchFeed_removesUnnecessarySectionSubtitles_whilePreservingYourWatchlistSubtitle() {
        val sampleMovie = MovieTitleSummary(
            id = "m_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Sample Film",
            posterUrl = "https://img.example.com/poster.jpg",
            backdropUrl = "https://img.example.com/backdrop.jpg",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            isPlayableHint = true
        )
        val cwItem = WatchHistoryItem(
            compositeId = "moviebox:m_1",
            providerId = "moviebox",
            titleId = "m_1",
            kind = MediaKind.MOVIE,
            title = "Sample Film",
            positionMs = 100_000L,
            durationMs = 500_000L,
            lastWatchedAt = 1_000L
        )
        val feed = MoviesHomeFeed(
            featuredBanners = listOf(sampleMovie),
            sections = listOf(
                BrowseSection(
                    id = "sec_trending",
                    title = "Trending Now",
                    subtitle = "Should not be rendered as Watch subtitle",
                    style = SectionStyle.RAIL,
                    items = listOf(sampleMovie)
                )
            )
        )

        composeRule.setContent {
            LaterboxTheme {
                MoviesScreen(
                    uiState = MoviesHomeUiState(
                        isLoading = false,
                        feed = feed,
                        rankedHeroBanners = listOf(sampleMovie),
                        continueWatching = listOf(cwItem),
                        watchlist = listOf(sampleMovie),
                        recentlyAddedRail = listOf(sampleMovie),
                        topRatedRail = listOf(sampleMovie)
                    ),
                    onRefresh = {},
                    onOpenCatalogue = { _, _ -> },
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleWatchlist = {},
                    onToggleSampleFixtures = {}
                )
            }
        }

        // Unnecessary Watch section subtitles must be absent
        composeRule.onNodeWithText("Pick up where you left off", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Tailored to your viewing history", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Latest verified additions & releases", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Highest-rated movies & TV series", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Should not be rendered as Watch subtitle", useUnmergedTree = true).assertDoesNotExist()

        // Scroll to Your Watchlist rail and verify its saved-count subtitle IS preserved
        composeRule.onNodeWithTag("movies_home_list")
            .performScrollToNode(androidx.compose.ui.test.hasTestTag("movies_home_watchlist_rail"))
        composeRule.onNodeWithText("1 saved titles", useUnmergedTree = true).assertExists()
    }
}
