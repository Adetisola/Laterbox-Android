package com.laterbox.app.movies

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.ui.CatalogueRowsSectionState
import com.laterbox.app.movies.ui.ContinueWatchingSectionState
import com.laterbox.app.movies.ui.HeroCarouselSectionState
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoviesProgressiveLoadingUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun moviesScreen_rendersContinueWatchingWhileHeroAndCatalogueShowSkeletonsThenSwapsProgressively() {
        val cwItem = WatchHistoryItem(
            compositeId = "moviebox:csm_1",
            providerId = "moviebox",
            titleId = "csm_1",
            title = "Chainsaw Man",
            posterUrl = null,
            kind = MediaKind.TV_SERIES,
            seasonNumber = 1,
            episodeNumber = 4,
            episodeLabel = "S1 · E4",
            positionMs = 420_000L,
            durationMs = 1_400_000L,
            isCompleted = false,
            lastWatchedAt = 10_000L
        )
        val heroItem = MovieTitleSummary(
            id = "hero_42",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Blade Runner 2049",
            releaseYear = 2017,
            genres = listOf("Sci-Fi"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            isPlayableHint = true
        )
        val railItem = MovieTitleSummary(
            id = "rail_99",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Dune Part Two",
            releaseYear = 2024,
            genres = listOf("Sci-Fi"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )

        val cwFlow = MutableStateFlow(ContinueWatchingSectionState(isLoading = false, items = listOf(cwItem)))
        val heroFlow = MutableStateFlow(HeroCarouselSectionState(isLoading = true, banners = emptyList()))
        val catalogueFlow = MutableStateFlow(CatalogueRowsSectionState(isLoading = true, feed = null))

        composeTestRule.setContent {
            LaterboxTheme {
                MoviesScreen(
                    uiState = MoviesHomeUiState(
                        isLoading = true,
                        isContinueWatchingLoading = false,
                        isHeroCarouselLoading = true,
                        isCatalogueRowsLoading = true,
                        continueWatching = listOf(cwItem)
                    ),
                    onRefresh = {},
                    onOpenCatalogue = { _, _ -> },
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleWatchlist = {},
                    onToggleSampleFixtures = {},
                    continueWatchingStateFlow = cwFlow,
                    heroCarouselStateFlow = heroFlow,
                    catalogueRowsStateFlow = catalogueFlow
                )
            }
        }

        // Continue Watching and independent skeletons render simultaneously on screen open
        composeTestRule.onNodeWithTag("movies_hero_skeleton").assertExists()
        composeTestRule.onNodeWithText("Continue Watching").assertIsDisplayed()
        composeTestRule.onNodeWithText("Chainsaw Man").assertIsDisplayed()
        composeTestRule.onNodeWithTag("movies_home_list").performScrollToNode(hasTestTag("movies_catalogue_skeleton"))
        composeTestRule.onNodeWithTag("movies_catalogue_skeleton").assertExists()

        // Hero resolves independently without clearing Continue Watching
        heroFlow.value = HeroCarouselSectionState(
            isLoading = false,
            banners = listOf(heroItem)
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("movies_catalogue_skeleton").assertExists()
        composeTestRule.onNodeWithTag("movies_home_list").performScrollToNode(hasText("Chainsaw Man"))
        composeTestRule.onNodeWithText("Chainsaw Man").assertIsDisplayed()
        composeTestRule.onNodeWithTag("movies_home_list").performScrollToNode(hasText("Blade Runner 2049"))
        composeTestRule.onNodeWithText("Blade Runner 2049").assertIsDisplayed()
        composeTestRule.onNodeWithTag("movies_hero_skeleton").assertDoesNotExist()

        // Catalogue resolves independently without clearing Hero or Continue Watching
        catalogueFlow.value = CatalogueRowsSectionState(
            isLoading = false,
            feed = MoviesHomeFeed(
                featuredBanners = listOf(heroItem),
                sections = listOf(
                    BrowseSection("sec_scifi", "Trending Sci-Fi", null, SectionStyle.RAIL, listOf(railItem))
                ),
                genres = listOf("All", "Sci-Fi")
            )
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("movies_catalogue_skeleton").assertDoesNotExist()
        composeTestRule.onNodeWithTag("movies_home_list").performScrollToNode(hasText("Chainsaw Man"))
        composeTestRule.onNodeWithText("Chainsaw Man").assertIsDisplayed()
        composeTestRule.onNodeWithTag("movies_home_list").performScrollToNode(hasText("Trending Sci-Fi"))
        composeTestRule.onNodeWithText("Trending Sci-Fi").assertIsDisplayed()
    }
}
