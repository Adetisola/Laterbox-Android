package com.laterbox.app.ui.navigation

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.laterbox.app.movies.ui.LikedTitlesScreen
import com.laterbox.app.movies.ui.MoviesViewingHistoryScreen
import com.laterbox.app.movies.ui.MoviesWatchlistScreen
import com.laterbox.app.ui.collections.CollectionsScreen
import com.laterbox.app.ui.collections.CollectionsUiState
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxChromeBlurTokens
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.components.LaterboxFrostedChildTopBar
import com.laterbox.app.ui.components.buildLaterboxHazeStyle
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.components.rememberLaterboxHazeState
import com.laterbox.app.ui.components.resolveBackdropInputScale
import com.laterbox.app.ui.components.supportsNativeBackdropBlur
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    @OptIn(ExperimentalHazeApi::class)
    @Test
    fun chromeBlur_enablesNativeRenderEffectOnAndroid12Api31AndSelectsAdaptiveInputScale() {
        // Samsung Galaxy A02s runs Android 12 (API 31, Build.VERSION_CODES.S)
        assertTrue(
            "Android 12 (API 31) hardware devices must enable native RenderEffect backdrop blur",
            supportsNativeBackdropBlur(sdkInt = Build.VERSION_CODES.S, fingerprint = "samsung/a02qnsxx/a02q:12/SP1A")
        )
        assertTrue(
            "Android 15 (API 35) hardware devices must enable native RenderEffect backdrop blur",
            supportsNativeBackdropBlur(sdkInt = 35, fingerprint = "google/husky/husky:15/AP3A")
        )
        assertFalse(
            "Android 11 (API 30) must use translucent scrim fallback",
            supportsNativeBackdropBlur(sdkInt = Build.VERSION_CODES.R, fingerprint = "samsung/device:11/RP1A")
        )
        assertFalse(
            "Robolectric JVM environment must stay on non-RenderEffect path",
            supportsNativeBackdropBlur(sdkInt = Build.VERSION_CODES.S, fingerprint = "robolectric")
        )

        assertEquals(
            "API 31 uses 0.5x downscaled input for smooth ARM32 GPU blur",
            HazeInputScale.Fixed(0.5f),
            resolveBackdropInputScale(Build.VERSION_CODES.S)
        )
        assertEquals(
            "API 32+ delegates input downscaling to HazeInputScale.Auto",
            HazeInputScale.Auto,
            resolveBackdropInputScale(Build.VERSION_CODES.S_V2)
        )
    }

    @Test
    fun chromeBlurTokens_andHazeStyles_areCalibratedForLightAndDarkFrostedDiffusion() {
        assertTrue(
            "Blur radius should be in 16..20dp for visible RenderEffect diffusion",
            LaterboxChromeBlurTokens.BlurRadius in 16.dp..20.dp
        )
        assertTrue(
            "Dark active tint alpha should allow visible backdrop diffusion",
            LaterboxChromeBlurTokens.DarkActiveTintAlpha in 0.55f..0.66f
        )
        assertTrue(
            "Light active tint alpha should allow visible backdrop diffusion",
            LaterboxChromeBlurTokens.LightActiveTintAlpha in 0.55f..0.66f
        )

        val darkStyle = buildLaterboxHazeStyle(baseColor = Color(0xFF141414), isDark = true)
        assertEquals(LaterboxChromeBlurTokens.BlurRadius, darkStyle.blurRadius)
        assertEquals(LaterboxChromeBlurTokens.NoiseFactor, darkStyle.noiseFactor, 0.001f)
        assertEquals(1, darkStyle.tints.size)
        assertEquals(LaterboxChromeBlurTokens.DarkActiveTintAlpha, darkStyle.tints.first().color.alpha, 0.01f)
        assertNotNull(darkStyle.fallbackTint)
        assertEquals(LaterboxChromeBlurTokens.DarkFallbackAlpha, darkStyle.fallbackTint.color.alpha, 0.01f)

        val lightStyle = buildLaterboxHazeStyle(baseColor = Color(0xFFF8F7F3), isDark = false)
        assertEquals(LaterboxChromeBlurTokens.BlurRadius, lightStyle.blurRadius)
        assertEquals(1, lightStyle.tints.size)
        assertEquals(LaterboxChromeBlurTokens.LightActiveTintAlpha, lightStyle.tints.first().color.alpha, 0.01f)
        assertEquals(LaterboxChromeBlurTokens.LightFallbackAlpha, lightStyle.fallbackTint.color.alpha, 0.01f)
    }

    @Test
    fun frostedChromeHeaderAndDock_renderCrispForegroundInLightAndDarkThemes() {
        var darkTheme by androidx.compose.runtime.mutableStateOf(false)
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = darkTheme) {
                val hazeState = rememberLaterboxHazeState()
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(if (darkTheme) Color(0xFF202020) else Color(0xFFEBE8DF))
                            .laterboxBackdropSource(hazeState)
                    )
                    LaterboxFrostedChildTopBar(
                        title = if (darkTheme) "Dark Header" else "Light Header",
                        onBackClick = {},
                        hazeState = hazeState,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                    LaterboxDockedBottomBar(
                        currentDestination = DockedNavDestination.WATCH,
                        hazeState = hazeState,
                        onDestinationSelected = {},
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }
        composeTestRule.onNodeWithText("Light Header").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        composeTestRule.onNodeWithTag("laterbox_docked_bottom_bar").assertIsDisplayed()

        darkTheme = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Dark Header").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        composeTestRule.onNodeWithTag("laterbox_docked_bottom_bar").assertIsDisplayed()
    }

    @Test
    fun inboxScreen_rendersFrostedHeaderAndControls() {
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                InboxScreen(
                    uiState = InboxUiState(isLoading = false, hasCompletedOnboarding = true),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onFilterContentType = {},
                    onFilterDateRange = {},
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onAddLinkClick = {},
                    onSettingsClick = {},
                    onToggleViewMode = {},
                    onRefresh = {},
                    onCompleteOnboarding = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("inbox_brand_lockup", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("inbox_quick_filters_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inbox_scope_segmented_control").assertDoesNotExist()
    }

    @Test
    fun collectionsScreen_rendersFrostedHeader() {
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = false) {
                CollectionsScreen(
                    uiState = CollectionsUiState(isLoading = false),
                    onCollectionClick = {},
                    onOpenCreateDialog = {},
                    onCloseCreateDialog = {},
                    onCreateCollection = {},
                    onOpenRenameDialog = {},
                    onCloseRenameDialog = {},
                    onRenameCollection = { _, _ -> },
                    onOpenDeleteDialog = {},
                    onCloseDeleteDialog = {},
                    onDeleteCollection = {},
                    onToggleViewMode = {},
                    onAddLinkClick = {},
                    onSettingsClick = {}
                )
            }
        }
        composeTestRule.onNodeWithText("Collections").assertIsDisplayed()
    }

    @Test
    fun viewingHistoryScreen_rendersFrostedChildHeaderAndTabs() {
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                MoviesViewingHistoryScreen(
                    items = emptyList(),
                    onBackClick = {},
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onDeleteItem = {},
                    onClearHistory = {}
                )
            }
        }
        composeTestRule.onNodeWithText("History").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewing_history_tabs_row").assertIsDisplayed()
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
