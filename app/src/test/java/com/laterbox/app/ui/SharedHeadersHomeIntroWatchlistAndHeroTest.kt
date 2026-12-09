package com.laterbox.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.ui.MoviesHeroCarousel
import com.laterbox.app.movies.ui.MoviesWatchlistScreen
import com.laterbox.app.ui.components.LaterboxBrandedTopBar
import com.laterbox.app.ui.home.HomeHeaderIntroSession
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SharedHeadersHomeIntroWatchlistAndHeroTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun brandedTopBar_rendersEnlargedBrandLockup() {
        composeRule.setContent {
            LaterboxTheme {
                LaterboxBrandedTopBar()
            }
        }

        composeRule.onNodeWithTag("laterbox_brand_lockup", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("laterbox_brand_mark", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("laterbox_brand_wordmark", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Laterbox", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun homeScreen_playsColdStartBrandIntroOncePerProcessThenShowsGreeting() {
        HomeHeaderIntroSession.resetForTests()
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LaterboxTheme {
                HomeScreen(
                    uiState = HomeUiState(isLoading = false, userName = "Ade"),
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

        // Initial cold-start frame shows the Laterbox brand lockup
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.onNodeWithTag("home_cold_start_brand_intro", useUnmergedTree = true).assertExists()

        // After ~2.2s, transitions to the time-based greeting and marks session intro played
        composeRule.mainClock.advanceTimeBy(HomeHeaderIntroSession.INTRO_DURATION_MS + 500L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_header_greeting", useUnmergedTree = true).assertExists()
        assertTrue(HomeHeaderIntroSession.hasPlayedBrandIntro)
    }

    @Test
    fun watchlistScreen_expandsContextualSearchAndFiltersTitles() {
        val items = listOf(
            MovieTitleSummary(
                id = "m1",
                providerId = "moviebox",
                title = "Dune: Part Two",
                kind = MediaKind.MOVIE,
                releaseYear = 2024,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            ),
            MovieTitleSummary(
                id = "s1",
                providerId = "moviebox",
                title = "Severance",
                kind = MediaKind.TV_SERIES,
                releaseYear = 2022,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
        )

        composeRule.setContent {
            LaterboxTheme {
                MoviesWatchlistScreen(
                    watchlist = items,
                    onBackClick = {},
                    onExploreClick = {},
                    onOpenDetail = { _, _ -> },
                    onToggleWatchlist = {}
                )
            }
        }

        composeRule.onNodeWithText("Dune: Part Two").assertIsDisplayed()
        composeRule.onNodeWithText("Severance").assertIsDisplayed()

        composeRule.onNodeWithTag("watchlist_search_button").performClick()
        composeRule.onNodeWithTag("watchlist_search_input").assertIsDisplayed().performTextInput("Severance")

        composeRule.onNodeWithTag("watchlist_card_menu_s1", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Dune: Part Two").assertDoesNotExist()
    }

    @Test
    fun watchHeroCarousel_removesRedundantDetailsButtonAndKeepsTitleAndWatchNowOnSameRow() {
        var playedId = ""
        var openedDetailId = ""
        val banner = MovieTitleSummary(
            id = "hero_1",
            providerId = "moviebox",
            title = "Blade Runner 2049",
            kind = MediaKind.MOVIE,
            releaseYear = 2017,
            isPlayableHint = true,
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )

        composeRule.setContent {
            LaterboxTheme {
                MoviesHeroCarousel(
                    banners = listOf(banner),
                    onBannerClick = { openedDetailId = it.id },
                    onPlayClick = { playedId = it.id },
                    watchlistIds = emptySet(),
                    onToggleWatchlist = {}
                )
            }
        }

        composeRule.onNodeWithTag("movies_hero_title_cta_row_hero_1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("movies_hero_title_hero_1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Watch now", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Details").assertDoesNotExist()

        composeRule.onNodeWithTag("movies_hero_primary_cta_hero_1", useUnmergedTree = true).performClick()
        assertEquals("hero_1", playedId)

        // Card tap still opens details
        composeRule.onNodeWithTag("movies_hero_title_hero_1", useUnmergedTree = true).performClick()
        assertEquals("hero_1", openedDetailId)
    }
}
