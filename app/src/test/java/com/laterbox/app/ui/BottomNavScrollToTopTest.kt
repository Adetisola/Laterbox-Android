package com.laterbox.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.laterbox.app.data.preferences.InboxViewMode
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.media.ui.downloads.DownloadLibraryEntry
import com.laterbox.app.media.ui.downloads.DownloadsUiState
import com.laterbox.app.media.ui.downloads.DownloadsScreenContent
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.ui.archive.ArchiveScreen
import com.laterbox.app.ui.archive.ArchiveUiState
import com.laterbox.app.ui.collections.CollectionsScreen
import com.laterbox.app.ui.collections.CollectionsUiState
import com.laterbox.app.ui.components.BottomBarDestination
import com.laterbox.app.ui.components.LaterboxBottomBar
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxUiState
import com.laterbox.app.ui.navigation.LaterboxDestination
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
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
class BottomNavScrollToTopTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleLink(id: Long) = SavedLink(
        id = id,
        originalUrl = "https://example.com/item/$id",
        normalizedUrl = "https://example.com/item/$id",
        title = "Saved Article $id",
        domain = "example.com",
        contentType = ContentType.ARTICLE,
        createdAt = 1_000_000L + id,
        updatedAt = 1_000_000L + id
    )

    @Test
    fun primaryScreens_scrollToTopWhenSignaledIndependently() {
        val inboxListState = LazyListState()
        val collectionsGridState = LazyGridState()
        val moviesListState = LazyListState()
        val downloadsListState = LazyListState()
        val archiveListState = LazyListState()

        val inboxSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
        val collectionsSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
        val moviesSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
        val downloadsSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
        val archiveSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 2)

        val links = (1L..30L).map { sampleLink(it) }
        val collections = (1L..30L).map { id ->
            CollectionWithCount(Collection(id = id, name = "Shelf $id", createdAt = id), itemCount = 3)
        }
        val movies = (1..20).map { idx ->
            MovieTitleSummary(
                id = "m_$idx",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Movie $idx",
                releaseYear = 2024,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
        }
        val sections = (1..8).map { s ->
            BrowseSection("sec_$s", "Section $s", null, SectionStyle.RAIL, movies.drop((s - 1) * 2).take(2))
        }

        val sampleDownloadAssets = (1..25).map { idx ->
            com.laterbox.app.media.domain.model.MediaAsset(
                id = "dl_$idx",
                savedLinkId = null,
                sourcePlatform = "moviebox",
                originalSourceUrl = "https://example.com/$idx.mp4",
                title = "Download $idx",
                mimeType = "video/mp4",
                mediaType = com.laterbox.app.media.domain.model.MediaType.VIDEO,
                localPath = "/tmp/$idx.mp4",
                exportedUri = null,
                fileSize = 1024L,
                durationMs = null,
                width = null,
                height = null,
                qualityLabel = null,
                checksum = "chk_$idx",
                createdAt = idx.toLong()
            )
        }

        var activeTab by mutableStateOf(BottomBarDestination.INBOX)
        lateinit var testScope: kotlinx.coroutines.CoroutineScope

        composeTestRule.setContent {
            testScope = androidx.compose.runtime.rememberCoroutineScope()
            LaterboxTheme {
                when (activeTab) {
                    BottomBarDestination.INBOX -> InboxScreen(
                        uiState = InboxUiState(
                            links = links,
                            isLoading = false,
                            hasCompletedOnboarding = true,
                            viewMode = InboxViewMode.COMPACT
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
                        onDelete = {},
                        listState = inboxListState,
                        scrollToTopSignal = inboxSignal
                    )

                    BottomBarDestination.COLLECTIONS -> CollectionsScreen(
                        uiState = CollectionsUiState(collections = collections, isLoading = false),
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
                        gridState = collectionsGridState,
                        scrollToTopSignal = collectionsSignal
                    )

                    BottomBarDestination.MOVIES -> MoviesScreen(
                        uiState = MoviesHomeUiState(
                            isLoading = false,
                            feed = MoviesHomeFeed(featuredBanners = movies.take(3), sections = sections)
                        ),
                        onRefresh = {},
                        onOpenCatalogue = { _, _ -> },
                        onOpenDetail = { _, _ -> },
                        onOpenPlayer = { _, _, _, _ -> },
                        onToggleWatchlist = {},
                        onToggleSampleFixtures = {},
                        homeListState = moviesListState,
                        scrollToTopSignal = moviesSignal
                    )

                    BottomBarDestination.DOWNLOADS -> DownloadsScreenContent(
                        uiState = DownloadsUiState(
                            assets = sampleDownloadAssets,
                            libraryEntries = sampleDownloadAssets.map { DownloadLibraryEntry.SingleAsset(it) }
                        ),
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
                        listState = downloadsListState,
                        scrollToTopSignal = downloadsSignal
                    )

                    BottomBarDestination.ARCHIVE -> ArchiveScreen(
                        uiState = ArchiveUiState(links = links, isLoading = false),
                        onSearchQueryChange = {},
                        onClearSearch = {},
                        onLinkClick = {},
                        onQuickOpenClick = {},
                        onRestoreLink = {},
                        onOpenDeleteDialog = {},
                        onCloseDeleteDialog = {},
                        onPermanentDelete = {},
                        viewMode = InboxViewMode.COMPACT,
                        listState = archiveListState,
                        scrollToTopSignal = archiveSignal
                    )
                }
            }
        }

        // Scroll each tab down and verify its signal brings it back to index 0
        composeTestRule.waitForIdle()
        composeTestRule.runOnUiThread { kotlinx.coroutines.CoroutineScope(testScope.coroutineContext).launch { inboxListState.scrollToItem(10) } }
        composeTestRule.waitForIdle()
        assertTrue(inboxListState.firstVisibleItemIndex >= 5)
        inboxSignal.tryEmit(Unit)
        composeTestRule.waitForIdle()
        assertEquals(0, inboxListState.firstVisibleItemIndex)

        activeTab = BottomBarDestination.COLLECTIONS
        composeTestRule.waitForIdle()
        composeTestRule.runOnUiThread { kotlinx.coroutines.CoroutineScope(testScope.coroutineContext).launch { collectionsGridState.scrollToItem(12) } }
        composeTestRule.waitForIdle()
        assertTrue(collectionsGridState.firstVisibleItemIndex >= 4)
        collectionsSignal.tryEmit(Unit)
        composeTestRule.waitForIdle()
        assertEquals(0, collectionsGridState.firstVisibleItemIndex)

        activeTab = BottomBarDestination.MOVIES
        composeTestRule.waitForIdle()
        composeTestRule.runOnUiThread { kotlinx.coroutines.CoroutineScope(testScope.coroutineContext).launch { moviesListState.scrollToItem(5) } }
        composeTestRule.waitForIdle()
        assertTrue(moviesListState.firstVisibleItemIndex >= 2)
        moviesSignal.tryEmit(Unit)
        composeTestRule.waitForIdle()
        assertEquals(0, moviesListState.firstVisibleItemIndex)

        activeTab = BottomBarDestination.DOWNLOADS
        composeTestRule.waitForIdle()
        composeTestRule.runOnUiThread { kotlinx.coroutines.CoroutineScope(testScope.coroutineContext).launch { downloadsListState.scrollToItem(10) } }
        composeTestRule.waitForIdle()
        assertTrue(downloadsListState.firstVisibleItemIndex >= 4)
        downloadsSignal.tryEmit(Unit)
        composeTestRule.waitForIdle()
        assertEquals(0, downloadsListState.firstVisibleItemIndex)

        activeTab = BottomBarDestination.ARCHIVE
        composeTestRule.waitForIdle()
        composeTestRule.runOnUiThread { kotlinx.coroutines.CoroutineScope(testScope.coroutineContext).launch { archiveListState.scrollToItem(10) } }
        composeTestRule.waitForIdle()
        assertTrue(archiveListState.firstVisibleItemIndex >= 4)
        archiveSignal.tryEmit(Unit)
        composeTestRule.waitForIdle()
        assertEquals(0, archiveListState.firstVisibleItemIndex)
    }

    @Test
    fun tappingActiveBottomBarTabScrollsToTop_whileSwitchingTabsPreservesScrollState() {
        val routes = listOf(
            LaterboxDestination.Inbox.route,
            LaterboxDestination.Movies.route
        )
        var inboxListStateRef: LazyListState? = null
        var moviesListStateRef: LazyListState? = null

        composeTestRule.setContent {
            val navController = rememberNavController()
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = navBackStackEntry?.destination?.route
            val scrollToTopByRoute = remember {
                routes.associateWith { MutableSharedFlow<Unit>(extraBufferCapacity = 4) }
            }
            LaterboxTheme {
                androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = LaterboxDestination.Inbox.route,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable(LaterboxDestination.Inbox.route) {
                            val listState = rememberLazyListState()
                            inboxListStateRef = listState
                            LaunchedEffect(scrollToTopByRoute[LaterboxDestination.Inbox.route], listState) {
                                scrollToTopByRoute.getValue(LaterboxDestination.Inbox.route).collect {
                                    listState.animateScrollToItem(0)
                                }
                            }
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(8.dp),
                                modifier = Modifier.fillMaxSize().testTag("test_inbox_list")
                            ) {
                                items((1..40).toList()) { idx ->
                                    Text("Inbox Row $idx", modifier = Modifier.height(60.dp))
                                }
                            }
                        }
                        composable(LaterboxDestination.Movies.route) {
                            val listState = rememberLazyListState()
                            moviesListStateRef = listState
                            LaunchedEffect(scrollToTopByRoute[LaterboxDestination.Movies.route], listState) {
                                scrollToTopByRoute.getValue(LaterboxDestination.Movies.route).collect {
                                    listState.animateScrollToItem(0)
                                }
                            }
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(8.dp),
                                modifier = Modifier.fillMaxSize().testTag("test_movies_list")
                            ) {
                                items((1..40).toList()) { idx ->
                                    Text("Movies Row $idx", modifier = Modifier.height(60.dp))
                                }
                            }
                        }
                    }

                    val bottomDest = when (currentRoute) {
                        LaterboxDestination.Movies.route -> BottomBarDestination.MOVIES
                        else -> BottomBarDestination.INBOX
                    }
                    LaterboxBottomBar(
                        currentDestination = bottomDest,
                        onDestinationSelected = { dest ->
                            val targetRoute = when (dest) {
                                BottomBarDestination.INBOX -> LaterboxDestination.Inbox.route
                                BottomBarDestination.MOVIES -> LaterboxDestination.Movies.route
                                else -> LaterboxDestination.Inbox.route
                            }
                            if (targetRoute != currentRoute) {
                                navController.navigate(targetRoute) {
                                    popUpTo(navController.graph.startDestinationId) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            } else {
                                scrollToTopByRoute[targetRoute]?.tryEmit(Unit)
                            }
                        }
                    )
                }
            }
        }

        // 1. Scroll Inbox down, then switch to Movies -> Inbox scroll is preserved via saveState/restoreState
        composeTestRule.onNodeWithTag("test_inbox_list").performScrollToIndex(15)
        composeTestRule.waitForIdle()
        assertTrue(inboxListStateRef!!.firstVisibleItemIndex >= 10)

        composeTestRule.onNodeWithTag("bottom_bar_movies").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("test_movies_list").performScrollToIndex(12)
        composeTestRule.waitForIdle()
        assertTrue(moviesListStateRef!!.firstVisibleItemIndex >= 8)

        // 2. Switch back to Inbox -> scroll position restored without resetting
        composeTestRule.onNodeWithTag("bottom_bar_inbox").performClick()
        composeTestRule.waitForIdle()
        assertTrue(inboxListStateRef!!.firstVisibleItemIndex >= 10)

        // 3. Tap active Inbox tab again -> smoothly scrolls Inbox to top
        composeTestRule.onNodeWithTag("bottom_bar_inbox").performClick()
        composeTestRule.waitForIdle()
        assertEquals(0, inboxListStateRef!!.firstVisibleItemIndex)

        // 4. Switch back to Movies -> Movies scroll position was NOT reset when Inbox scrolled to top
        composeTestRule.onNodeWithTag("bottom_bar_movies").performClick()
        composeTestRule.waitForIdle()
        assertTrue(moviesListStateRef!!.firstVisibleItemIndex >= 8)
    }
}
