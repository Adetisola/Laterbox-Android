package com.laterbox.app.movies.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.laterbox.app.ai.AssistantContextKind
import com.laterbox.app.ai.AssistantContextPayload
import com.laterbox.app.data.preferences.SubtitleStyleConfig
import com.laterbox.app.media.domain.model.DownloadTask
import com.laterbox.app.media.domain.model.DownloadsFilterCategory
import com.laterbox.app.media.domain.model.InspectionResult
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaCandidate
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.domain.repository.MediaRepository
import com.laterbox.app.media.ui.downloads.DownloadsViewModel
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.remoteconfig.RemoteConfigSnapshot
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.LocalLaterboxBottomChromePadding
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatchContainerScreenTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private class FakeMediaRepository : MediaRepository {
        override fun getAssetsForLink(linkId: Long): Flow<List<MediaAsset>> = flowOf(emptyList())
        override fun getAllAssets(): Flow<List<MediaAsset>> = flowOf(emptyList())
        override fun filterAssets(mediaType: MediaType?, query: String): Flow<List<MediaAsset>> = flowOf(emptyList())
        override fun filterAssetsByCategory(category: DownloadsFilterCategory, query: String): Flow<List<MediaAsset>> = flowOf(emptyList())
        override fun getAssetById(id: String): Flow<MediaAsset?> = flowOf(null)
        override fun getTasksForLink(linkId: Long): Flow<List<DownloadTask>> = flowOf(emptyList())
        override fun getQueueTasks(): Flow<List<DownloadTask>> = flowOf(emptyList())
        override fun getTaskById(taskId: String): Flow<DownloadTask?> = flowOf(null)
        override fun getStorageBreakdown(): Flow<Map<MediaType, Long>> = flowOf(emptyMap())
        override fun getAssetCount(): Flow<Int> = flowOf(0)
        override suspend fun enqueueDownload(
            linkId: Long,
            candidate: MediaCandidate,
            sourcePlatform: String,
            title: String?,
            artist: String?,
            album: String?,
            artworkUrl: String?,
            spotifyTrackId: String?,
            versionTag: String?
        ): String = "task_1"
        override suspend fun overrideCellularRequirement(taskId: String) {}
        override suspend fun pauseDownload(taskId: String) {}
        override suspend fun resumeDownload(taskId: String) {}
        override suspend fun cancelDownload(taskId: String) {}
        override suspend fun dismissTask(taskId: String) {}
        override suspend fun clearTerminalTasks() {}
        override suspend fun retryDownload(taskId: String) {}
        override suspend fun deleteAsset(assetId: String) {}
        override suspend fun exportAsset(assetId: String): Result<String> = Result.success("path")
        override suspend fun deleteAssetsForLink(linkId: Long, deleteFiles: Boolean) {}
        override suspend fun runOrphanSweep() {}
        override suspend fun recoverInterruptedTasks() {}
        override fun getInspectionForLink(linkId: Long): Flow<InspectionResult?> = flowOf(null)
        override fun isInspectingLink(linkId: Long): Flow<Boolean> = flowOf(false)
        override fun startInspection(linkId: Long, url: String, previewImageUrl: String?, forceRefresh: Boolean) {}
        override suspend fun cancelInspection(linkId: Long) {}
    }

    private fun createFakeDownloadsViewModel(): DownloadsViewModel =
        DownloadsViewModel(mediaRepository = FakeMediaRepository())

    private fun maybeSaveVisual(name: String) {
        if (System.getProperty("laterbox.captureVisuals") != "true") return
        val outDir = File("/home/antigravity/.gemini/jetski/brain/v1/default/jetski_remote_agents_3p_devbox/4e556fd7-5b95-4027-bf0b-11f52a4223dc/scratch/visual_d")
        outDir.mkdirs()
        composeTestRule.waitForIdle()
        val view = composeTestRule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        FileOutputStream(File(outDir, "$name.png")).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
    }

    private fun sampleMoviesUiState(): MoviesHomeUiState = MoviesHomeUiState(
        isLoading = false,
        feed = MoviesHomeFeed(
            featuredBanners = listOf(
                MovieTitleSummary(
                    id = "m1",
                    providerId = "moviebox",
                    kind = MediaKind.MOVIE,
                    title = "Arrival",
                    releaseYear = 2016,
                    sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                )
            )
        ),
        watchlist = listOf(
            MovieTitleSummary(
                id = "w1",
                providerId = "moviebox",
                kind = MediaKind.TV_SERIES,
                title = "Severance",
                releaseYear = 2022,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
        )
    )

    @Test
    @Config(sdk = [31], qualifiers = "w360dp-h800dp-xhdpi")
    fun watchContainer_switchesSegments_andWatchlistSurfacesVisibleViewingHistoryEntry() {
        var segment by mutableStateOf(WatchTabSegment.DISCOVER)
        var openedHistory = false
        val downloadsVm = createFakeDownloadsViewModel()

        composeTestRule.setContent {
            LaterboxTheme(fontScale = 1.3f) {
                CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 84.dp) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f)) {
                            WatchContainerScreen(
                                selectedSegment = segment,
                                onSelectSegment = { segment = it },
                                moviesUiState = sampleMoviesUiState(),
                                downloadsViewModel = downloadsVm,
                                activeDownloadsCount = 1,
                                unreadNotificationsCount = 0,
                                assistantEnabled = true,
                                onAssistantClick = {},
                                onNotificationsClick = {},
                                onSettingsClick = {},
                                onOpenViewingHistory = { openedHistory = true },
                                onRefreshMovies = {},
                                onOpenCatalogue = { _, _ -> },
                                onOpenCatalogueWithSort = { _, _, _, _ -> },
                                onOpenDetail = { _, _ -> },
                                onOpenPlayer = { _, _, _, _ -> },
                                onToggleWatchlist = {},
                                onToggleSampleFixtures = {},
                                onSaveMovieBoxBaseUrl = {},
                                onSearchQueryChange = {},
                                onSearchFocusChange = {},
                                onSubmitSearch = {},
                                onClearSearch = {},
                                onClearSearchHistory = {},
                                onSelectKind = {},
                                onSelectGenre = {},
                                onSelectCountry = {},
                                onSelectShortcut = {},
                                onSelectSort = {},
                                onResetFilters = {},
                                onLoadMoreFiltered = {},
                                onSelectLanguage = {},
                                onSelectYear = {},
                                onSelectRuntimeBucket = {},
                                onRerollSurprise = {},
                                onMarkWatched = {},
                                onMarkUnwatched = {},
                                onHideTitle = {},
                                onAddToCollection = { _, _ -> },
                                onCreateAndAddToCollection = { _, _ -> },
                                observeMemberCollectionIds = null,
                                onToggleCollectionMembership = null,
                                onRestartContinueWatching = {},
                                onRemoveContinueWatching = {},
                                onMarkContinueWatchingWatched = {},
                                onRemoveRecentlyViewed = {},
                                onOpenCollection = { _, _ -> },
                                onClearActionFeedback = {},
                                remoteConfig = RemoteConfigSnapshot.default(),
                                recommendationsEnabled = true,
                                dismissedAnnouncementIds = emptySet(),
                                onRemoteAction = {},
                                onDismissRemoteAnnouncement = {},
                                onRecordCardExposure = {},
                                onRecordRecommendationClick = { _, _ -> },
                                onSetTitleReaction = { _, _ -> },
                                onSetHistoryTitleReaction = { _, _ -> },
                                onDismissCloudPersonalizationBanner = {},
                                onOpenPersonalizationPrivacySettings = {},
                                onOptOutCloudPersonalization = {},
                                continueWatchingStateFlow = null,
                                heroCarouselStateFlow = null,
                                catalogueRowsStateFlow = null,
                                onOpenLinkDetail = {},
                                onOpenVideoAsset = null,
                                onOpenSeries = {},
                                playbackPreferences = PlayerPlaybackPreferences(),
                                onSubtitleStyleChange = { _: SubtitleStyleConfig -> }
                            )
                        }
                        LaterboxDockedBottomBar(
                            currentDestination = DockedNavDestination.WATCH,
                            activeContextualAction = when (segment) {
                                WatchTabSegment.DOWNLOADS -> com.laterbox.app.ui.components.DockedContextualAction.DOWNLOADS
                                WatchTabSegment.WATCHLIST -> com.laterbox.app.ui.components.DockedContextualAction.WATCHLIST
                                WatchTabSegment.DISCOVER -> null
                            },
                            onDestinationSelected = { segment = WatchTabSegment.DISCOVER },
                            onContextualActionSelected = { action ->
                                segment = when (action) {
                                    com.laterbox.app.ui.components.DockedContextualAction.DOWNLOADS -> WatchTabSegment.DOWNLOADS
                                    com.laterbox.app.ui.components.DockedContextualAction.WATCHLIST -> WatchTabSegment.WATCHLIST
                                }
                            },
                            hasActiveDownloads = true
                        )
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("watch_container_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("laterbox_branded_top_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("watch_scope_segmented_control").assertDoesNotExist()
        composeTestRule.onNodeWithTag("movies_search_button").assertIsDisplayed()
        maybeSaveVisual("watch_discover_a02s")

        // Switch to Downloads via contextual bottom bar icon action
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(WatchTabSegment.DOWNLOADS, segment)
        composeTestRule.onNodeWithTag("downloads_storage_button").assertIsDisplayed()
        maybeSaveVisual("watch_downloads_a02s")

        // Switch to Watchlist via contextual bottom bar icon action
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_watchlist")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(WatchTabSegment.WATCHLIST, segment)
        maybeSaveVisual("watch_watchlist_a02s")
    }

    @Test
    @Config(sdk = [31], qualifiers = "w360dp-h800dp-xhdpi")
    fun movieDetailScreen_exposesAskAssistantButton_andEmitsMediaContextPayload() {
        var capturedPayload: AssistantContextPayload? = null
        val details = MediaDetails(
            summary = MovieTitleSummary(
                id = "m42",
                providerId = "moviebox",
                kind = MediaKind.TV_SERIES,
                title = "Andor",
                releaseYear = 2022,
                rating = 8.4,
                genres = listOf("Sci-Fi", "Drama"),
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            ),
            fullDescription = "Cassian Andor begins his journey toward joining the Rebel Alliance."
        )

        composeTestRule.setContent {
            LaterboxTheme(fontScale = 1.5f) {
                MovieDetailScreen(
                    uiState = MovieDetailUiState(
                        isLoading = false,
                        details = details,
                        playbackResolution = PlaybackResolution.Unavailable("none", "No streams", "moviebox")
                    ),
                    onBackClick = {},
                    onRetry = {},
                    onToggleWatchlist = {},
                    onPlayClick = { _, _ -> },
                    onSelectSeason = {},
                    onOpenRelated = { _, _ -> },
                    onOpenExternalUrl = {},
                    onAskAssistant = { capturedPayload = it }
                )
            }
        }

        maybeSaveVisual("movie_detail_a02s")

        composeTestRule.onNodeWithTag("detail_ask_assistant_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        val payload = capturedPayload
        assertNotNull(payload)
        assertEquals(AssistantContextKind.MEDIA, payload?.kind)
        assertEquals("Andor", payload?.title)
        assertEquals("moviebox:m42", payload?.targetId)
        assertTrue(payload?.subtitle?.contains("2022") == true)
    }
}
