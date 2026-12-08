package com.laterbox.app.ui.navigation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.laterbox.app.movies.ui.LikedTitlesScreen
import com.laterbox.app.movies.ui.MoviesWatchlistScreen
import com.laterbox.app.ui.components.LaterboxChromeBlurTokens
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class LaterboxChromeAndTransitionsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun destinationClassification_distinguishesPrimaryTabsChildScreensAndPlayer() {
        assertEquals(LaterboxDestinationClass.PRIMARY_TAB, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.Home.route))
        assertEquals(LaterboxDestinationClass.PRIMARY_TAB, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.Inbox.route))
        assertEquals(LaterboxDestinationClass.PRIMARY_TAB, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.Movies.route))
        assertEquals(LaterboxDestinationClass.PRIMARY_TAB, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.Profile.route))

        assertEquals(LaterboxDestinationClass.CHILD_SCREEN, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.MoviesLikedTitles.route))
        assertEquals(LaterboxDestinationClass.CHILD_SCREEN, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.MoviesWatchlist.route))
        assertEquals(LaterboxDestinationClass.CHILD_SCREEN, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.MoviesViewingHistory.route))
        assertEquals(LaterboxDestinationClass.CHILD_SCREEN, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.Downloads.route))
        assertEquals(LaterboxDestinationClass.CHILD_SCREEN, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.Collections.route))

        assertEquals(LaterboxDestinationClass.IMMERSIVE_PLAYER, LaterboxNavigationTransitions.classifyRoute(LaterboxDestination.MoviePlayer.route))
    }

    @Test
    fun transitionPolicy_usesTabFadeBetweenPrimaryTabs_andChildSlideForContextualAndNestedScreens() {
        // Primary tab switching keeps tab cross-fade
        assertTrue(LaterboxNavigationTransitions.isPrimaryTabSwitch(LaterboxDestination.Home.route, LaterboxDestination.Inbox.route))
        assertFalse(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Home.route, LaterboxDestination.Inbox.route))
        assertFalse(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Inbox.route, LaterboxDestination.Movies.route))
        assertFalse(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Movies.route, LaterboxDestination.Profile.route))

        // Child screen entrances (including contextual Watchlist & Downloads) use shared slide+fade
        assertTrue(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Profile.route, LaterboxDestination.MoviesLikedTitles.route))
        assertTrue(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Profile.route, LaterboxDestination.MoviesWatchlist.route))
        assertTrue(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Profile.route, LaterboxDestination.MoviesViewingHistory.route))
        assertTrue(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Movies.route, LaterboxDestination.MoviesWatchlist.route))
        assertTrue(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Movies.route, LaterboxDestination.Downloads.route))
        assertTrue(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Inbox.route, LaterboxDestination.Downloads.route))

        // Immersive player never uses child slide
        assertFalse(LaterboxNavigationTransitions.shouldUseChildSlideTransition(LaterboxDestination.Movies.route, LaterboxDestination.MoviePlayer.route))
    }

    @Test
    fun chromeBlurTokens_areCalibratedForVisibleFrostedDiffusion() {
        assertTrue(
            "Blur radius should be in 16..20dp for visible RenderEffect diffusion",
            LaterboxChromeBlurTokens.BlurRadius in 16.dp..20.dp
        )
        assertTrue(
            "Dark active tint alpha should allow visible backdrop diffusion",
            LaterboxChromeBlurTokens.DarkActiveTintAlpha in 0.55f..0.68f
        )
        assertTrue(
            "Light active tint alpha should allow visible backdrop diffusion",
            LaterboxChromeBlurTokens.LightActiveTintAlpha in 0.55f..0.68f
        )
    }

    @Test
    fun likedTitlesAndWatchlist_headersSitDirectlyAtContentTopWithoutDoubleStatusBarInset() {
        composeTestRule.setContent {
            LaterboxTheme {
                LikedTitlesScreen(
                    likedTitles = emptyList(),
                    onBackClick = {},
                    onOpenDetail = { _, _ -> },
                    onUnlikeTitle = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("liked_titles_back_button").assertIsDisplayed()
        val likedBackBounds = composeTestRule.onNodeWithTag("liked_titles_back_button").getUnclippedBoundsInRoot()
        assertTrue("Liked Titles back button top should be <= 16.dp, was ${likedBackBounds.top}", likedBackBounds.top <= 16.dp)
        composeTestRule.onNodeWithText("Liked titles").assertIsDisplayed()
    }

    @Test
    fun watchlistScreen_headerSitsDirectlyAtContentTopWithoutDoubleStatusBarInset() {
        composeTestRule.setContent {
            LaterboxTheme {
                MoviesWatchlistScreen(
                    watchlist = emptyList(),
                    onBackClick = {},
                    onExploreClick = {},
                    onOpenDetail = { _, _ -> },
                    onToggleWatchlist = {},
                    showHeader = true
                )
            }
        }
        composeTestRule.onNodeWithTag("watchlist_back_button").assertIsDisplayed()
        val watchlistBackBounds = composeTestRule.onNodeWithTag("watchlist_back_button").getUnclippedBoundsInRoot()
        assertTrue("Watchlist back button top should be <= 16.dp, was ${watchlistBackBounds.top}", watchlistBackBounds.top <= 16.dp)
    }
}
