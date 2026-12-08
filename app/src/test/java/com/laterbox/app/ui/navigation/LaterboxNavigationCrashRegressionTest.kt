package com.laterbox.app.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.media.domain.model.DownloadState
import com.laterbox.app.media.domain.model.DownloadTask
import com.laterbox.app.media.domain.model.DownloadsFilterCategory
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.ui.downloads.DownloadsScreenContent
import com.laterbox.app.media.ui.downloads.DownloadsTab
import com.laterbox.app.media.ui.downloads.DownloadsUiState
import com.laterbox.app.ui.components.DockedContextualAction
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxBrandedTopBar
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.components.LaterboxPrimaryTopBar
import com.laterbox.app.ui.components.LocalLaterboxHazeState
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.components.rememberLaterboxHazeState
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxTabScope
import com.laterbox.app.ui.inbox.InboxUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import dev.chrisbanes.haze.HazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LaterboxNavigationCrashRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun navHostDescendants_doNotInheritRootChromeHazeState_whileBottomDockDoes() {
        var hazeStateInsideNavHost: HazeState? = HazeState()
        var hazeStateAtBottomDock: HazeState? = null

        composeTestRule.setContent {
            LaterboxTheme {
                val navController = rememberNavController()
                val chromeHazeState = rememberLaterboxHazeState()
                CompositionLocalProvider(LocalLaterboxHazeState provides chromeHazeState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalLaterboxHazeState provides null) {
                            NavHost(
                                navController = navController,
                                startDestination = LaterboxDestination.Inbox.route,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .laterboxBackdropSource(chromeHazeState)
                            ) {
                                composable(LaterboxDestination.Inbox.route) {
                                    hazeStateInsideNavHost = LocalLaterboxHazeState.current
                                    LaterboxPrimaryTopBar(title = "Inbox")
                                }
                            }
                        }
                        Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                            hazeStateAtBottomDock = LocalLaterboxHazeState.current
                            LaterboxDockedBottomBar(
                                currentDestination = DockedNavDestination.INBOX,
                                onDestinationSelected = {}
                            )
                        }
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        assertNull("Screens inside NavHost must not inherit NavHost's chromeHazeState", hazeStateInsideNavHost)
        assertNotNull("Sibling LaterboxDockedBottomBar must receive chromeHazeState", hazeStateAtBottomDock)
    }

    @Test
    fun primaryAndContextualNavigationFlows_doNotCrashAcrossEmptyPopulatedAndActiveDownloads() {
        val sampleLinks = listOf(
            SavedLink(
                id = 1L,
                originalUrl = "https://example.com/article-1",
                normalizedUrl = "https://example.com/article-1",
                domain = "example.com",
                title = "Article One",
                contentType = ContentType.ARTICLE,
                createdAt = 1_700_000_000_000L
            ),
            // Duplicate ID defensively exercises LazyColumn key deduplication
            SavedLink(
                id = 1L,
                originalUrl = "https://example.com/article-1",
                normalizedUrl = "https://example.com/article-1",
                domain = "example.com",
                title = "Article One Duplicate",
                contentType = ContentType.ARTICLE,
                createdAt = 1_700_000_000_000L
            )
        )
        val activeTask = DownloadTask(
            id = "task-active-1",
            savedLinkId = null,
            sourceUrl = "https://cdn.example/ep1.mp4",
            sourcePlatform = "Laterbox",
            candidateId = "c1",
            formatSelector = null,
            mediaType = MediaType.VIDEO,
            qualityLabel = "720p",
            title = "Severance · S1E1",
            assetId = null,
            status = DownloadState.DOWNLOADING,
            progress = 55,
            downloadedBytes = 12_000_000L,
            totalBytes = 24_000_000L,
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L,
            contentCategory = "EPISODE"
        )
        val populatedAsset = MediaAsset(
            id = "asset-1",
            savedLinkId = null,
            sourcePlatform = "Laterbox",
            originalSourceUrl = "https://cdn.example/movie.mp4",
            title = "Dune: Part Two",
            mimeType = "video/mp4",
            mediaType = MediaType.VIDEO,
            localPath = "video/dune.mp4",
            exportedUri = null,
            fileSize = 800_000_000L,
            durationMs = 7_200_000L,
            width = 1920,
            height = 1080,
            qualityLabel = "1080p",
            checksum = "abc",
            createdAt = 1_700_000_000_000L,
            contentCategory = "MOVIE"
        )

        var downloadsStateHolder by mutableStateOf(DownloadsUiState())
        var observedRoute: String? = null
        var observedDownloadsParentTab: DockedNavDestination = DockedNavDestination.WATCH

        composeTestRule.setContent {
            LaterboxTheme {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route
                observedRoute = currentRoute
                var downloadsParentTab by remember { mutableStateOf(DockedNavDestination.WATCH) }
                observedDownloadsParentTab = downloadsParentTab

                val navigateTopLevel: (String) -> Unit = { route ->
                    if (route != currentRoute) {
                        navController.navigate(route) {
                            popUpTo(navController.graph.startDestinationId) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }

                val dockedDestination = when (currentRoute) {
                    LaterboxDestination.Home.route -> DockedNavDestination.HOME
                    LaterboxDestination.Inbox.route -> DockedNavDestination.INBOX
                    LaterboxDestination.Movies.route,
                    LaterboxDestination.MoviesWatchlist.route -> DockedNavDestination.WATCH
                    LaterboxDestination.Downloads.route -> downloadsParentTab
                    LaterboxDestination.Profile.route -> DockedNavDestination.PROFILE
                    else -> DockedNavDestination.HOME
                }
                val activeContextualAction = when (currentRoute) {
                    LaterboxDestination.Downloads.route -> DockedContextualAction.DOWNLOADS
                    LaterboxDestination.MoviesWatchlist.route -> DockedContextualAction.WATCHLIST
                    else -> null
                }

                val chromeHazeState = rememberLaterboxHazeState()
                CompositionLocalProvider(LocalLaterboxHazeState provides chromeHazeState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalLaterboxHazeState provides null) {
                            NavHost(
                                navController = navController,
                                startDestination = LaterboxDestination.Home.route,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .laterboxBackdropSource(chromeHazeState)
                            ) {
                                composable(LaterboxDestination.Home.route) {
                                    LaterboxPrimaryTopBar(title = "Home")
                                }
                                composable(LaterboxDestination.Inbox.route) {
                                    InboxScreen(
                                        uiState = InboxUiState(
                                            links = sampleLinks,
                                            isLoading = false,
                                            activeTabScope = InboxTabScope.ALL
                                        ),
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
                                composable(LaterboxDestination.Movies.route) {
                                    LaterboxBrandedTopBar(translucent = true)
                                }
                                composable(LaterboxDestination.MoviesWatchlist.route) {
                                    LaterboxPrimaryTopBar(title = "Watchlist")
                                }
                                composable(LaterboxDestination.Downloads.route) {
                                    val downloadsTopBarHazeState = rememberLaterboxHazeState()
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .laterboxBackdropSource(downloadsTopBarHazeState)
                                        ) {
                                            DownloadsScreenContent(
                                                uiState = downloadsStateHolder,
                                                onSettingsClick = {},
                                                onOpenLinkDetail = {},
                                                onMenuClick = null,
                                                onSearchQueryChange = {},
                                                onCategorySelected = {},
                                                onTabSelected = {},
                                                onToggleAssetSelection = {},
                                                onSelectAllAssets = {},
                                                onClearSelection = {},
                                                onDeleteSelectedAssets = {},
                                                onExportSelectedAssets = {},
                                                onOpenAsset = {},
                                                onExportAsset = {},
                                                onDeleteAsset = {},
                                                onToggleTaskSelection = {},
                                                onSelectAllTasks = {},
                                                onClearTaskSelection = {},
                                                onCancelSelectedTasks = {},
                                                onRetrySelectedTasks = {},
                                                onDismissSelectedTasks = {},
                                                onOverrideCellular = {},
                                                onPauseTask = {},
                                                onResumeTask = {},
                                                onCancelTask = {},
                                                onRetryTask = {},
                                                onDismissTask = {},
                                                showHeader = false
                                            )
                                        }
                                        LaterboxBrandedTopBar(
                                            translucent = true,
                                            hazeState = downloadsTopBarHazeState,
                                            modifier = Modifier.align(Alignment.TopCenter)
                                        )
                                    }
                                }
                                composable(LaterboxDestination.Profile.route) {
                                    LaterboxPrimaryTopBar(title = "Profile")
                                }
                            }
                        }

                        LaterboxDockedBottomBar(
                            currentDestination = dockedDestination,
                            activeContextualAction = activeContextualAction,
                            hasActiveDownloads = downloadsStateHolder.queueTasks.isNotEmpty(),
                            onDestinationSelected = { dest ->
                                val target = when (dest) {
                                    DockedNavDestination.HOME -> LaterboxDestination.Home.route
                                    DockedNavDestination.INBOX -> LaterboxDestination.Inbox.route
                                    DockedNavDestination.WATCH -> LaterboxDestination.Movies.route
                                    DockedNavDestination.PROFILE -> LaterboxDestination.Profile.route
                                }
                                navigateTopLevel(target)
                            },
                            onContextualActionSelected = { action ->
                                when (action) {
                                    DockedContextualAction.DOWNLOADS -> {
                                        downloadsParentTab = if (dockedDestination == DockedNavDestination.INBOX) {
                                            DockedNavDestination.INBOX
                                        } else {
                                            DockedNavDestination.WATCH
                                        }
                                        navigateTopLevel(LaterboxDestination.Downloads.route)
                                    }
                                    DockedContextualAction.WATCHLIST -> {
                                        navigateTopLevel(LaterboxDestination.MoviesWatchlist.route)
                                    }
                                }
                            },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
            }
        }

        // 1. Cold launch -> Inbox -> Home
        composeTestRule.onNodeWithTag("docked_bottom_bar_inbox").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.Inbox.route, observedRoute)
        composeTestRule.onNodeWithText("Article One").assertIsDisplayed()

        composeTestRule.onNodeWithTag("docked_bottom_bar_home").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.Home.route, observedRoute)

        // 2. Home -> Watch -> contextual Downloads (empty library)
        composeTestRule.onNodeWithTag("docked_bottom_bar_watch").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.Movies.route, observedRoute)

        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.Downloads.route, observedRoute)
        assertEquals(DockedNavDestination.WATCH, observedDownloadsParentTab)
        composeTestRule.onNodeWithTag("downloads_empty_state").assertIsDisplayed()

        // 3. Downloads -> Watch -> Watchlist -> Profile -> Home
        composeTestRule.onNodeWithTag("docked_bottom_bar_watch").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_watchlist").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.MoviesWatchlist.route, observedRoute)

        composeTestRule.onNodeWithTag("docked_bottom_bar_profile").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.Profile.route, observedRoute)

        composeTestRule.onNodeWithTag("docked_bottom_bar_home").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.Home.route, observedRoute)

        // 4. Populate active downloads + completed library and repeat Inbox -> contextual Downloads
        downloadsStateHolder = DownloadsUiState(
            selectedTab = DownloadsTab.LIBRARY,
            selectedCategory = DownloadsFilterCategory.ALL,
            assets = listOf(populatedAsset),
            queueTasks = listOf(activeTask, activeTask), // duplicate task ID defensively handled
            storageBreakdown = mapOf(MediaType.VIDEO to 800_000_000L),
            totalStorageBytes = 800_000_000L
        )
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("docked_bottom_bar_inbox").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.Inbox.route, observedRoute)

        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").performClick()
        composeTestRule.waitForIdle()
        assertEquals(LaterboxDestination.Downloads.route, observedRoute)
        assertEquals(DockedNavDestination.INBOX, observedDownloadsParentTab)
        composeTestRule.onNodeWithTag("downloads_unified_list").assertIsDisplayed()

        // 5. Rapidly switch between all primary tabs and contextual routes
        val rapidSequence = listOf(
            "docked_bottom_bar_home",
            "docked_bottom_bar_inbox",
            "docked_bottom_bar_watch",
            "docked_bottom_bar_profile",
            "docked_bottom_bar_inbox",
            "docked_bottom_bar_action_downloads",
            "docked_bottom_bar_watch",
            "docked_bottom_bar_action_watchlist",
            "docked_bottom_bar_home"
        )
        rapidSequence.forEach { tag ->
            composeTestRule.onNodeWithTag(tag).performClick()
            composeTestRule.waitForIdle()
        }
        assertEquals(LaterboxDestination.Home.route, observedRoute)
    }
}
