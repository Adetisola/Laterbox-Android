package com.laterbox.app.ui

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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.media.domain.model.DownloadTask
import com.laterbox.app.media.domain.model.DownloadsFilterCategory
import com.laterbox.app.media.domain.model.InspectionResult
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaCandidate
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.domain.repository.MediaRepository
import com.laterbox.app.media.ui.downloads.DownloadsViewModel
import com.laterbox.app.movies.domain.model.CastMember
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.ui.MovieDetailScreen
import com.laterbox.app.movies.ui.MovieDetailUiState
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesWatchlistScreen
import com.laterbox.app.movies.ui.WatchContainerScreen
import com.laterbox.app.movies.ui.WatchTabSegment
import com.laterbox.app.remoteconfig.RemoteConfigSnapshot
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeUiState
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxTabScope
import com.laterbox.app.ui.inbox.InboxUiState
import com.laterbox.app.ui.profile.ProfileHistoryEntry
import com.laterbox.app.ui.profile.ProfileScreen
import com.laterbox.app.ui.profile.ProfileUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.LocalLaterboxBottomChromePadding
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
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
@Config(sdk = [31], qualifiers = "w360dp-h800dp-xhdpi")
class DeepAuditVisualBaselineTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private class FakeMediaRepo : MediaRepository {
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
        ): String = "capture_1"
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

    private fun captureIfEnabled(name: String) {
        val dirPath = System.getProperty("laterbox.visual.capture.dir")
            ?: System.getenv("LATERBOX_VISUAL_CAPTURE_DIR")
            ?: return
        composeTestRule.waitForIdle()
        val outDir = File(dirPath).apply { mkdirs() }
        val rootView = composeTestRule.activity.window.decorView.rootView
        if (rootView.width > 0 && rootView.height > 0) {
            val bitmap = Bitmap.createBitmap(rootView.width, rootView.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            rootView.draw(canvas)
            FileOutputStream(File(outDir, "$name.png")).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            bitmap.recycle()
        }
    }

    private fun sampleTitle(id: String, title: String, kind: MediaKind = MediaKind.MOVIE): MovieTitleSummary =
        MovieTitleSummary(
            id = id,
            providerId = "moviebox",
            kind = kind,
            title = title,
            releaseYear = 2026,
            rating = 8.1,
            genres = listOf("Drama"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )

    private fun sampleLink(): SavedLink = SavedLink(
        id = 1L,
        originalUrl = "https://developer.android.com/design/ui/mobile",
        normalizedUrl = "https://developer.android.com/design/ui/mobile",
        title = "Android Mobile Design & Navigation Patterns",
        domain = "developer.android.com",
        contentType = ContentType.ARTICLE,
        createdAt = System.currentTimeMillis() - 3_600_000L
    )

    @Test
    fun captureHomeDarkAndLight() {
        val uiState = HomeUiState(
            isLoading = false,
            userName = "Timi",
            unreadInboxCount = 3,
            recentInbox = listOf(sampleLink()),
            watchPicks = listOf(sampleTitle("1", "Avengers: Doomsday"), sampleTitle("2", "In a Holidaze")),
            collections = listOf(Collection(id = 1L, name = "Weekend Watch", createdAt = 1L))
        )
        var dark by mutableStateOf(true)
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 80.dp) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            HomeScreen(
                                uiState = uiState,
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
                        LaterboxDockedBottomBar(
                            currentDestination = DockedNavDestination.HOME,
                            onDestinationSelected = {}
                        )
                    }
                }
            }
        }
        captureIfEnabled("home_dark")
        composeTestRule.runOnIdle { dark = false }
        captureIfEnabled("home_light")
    }

    @Test
    fun captureWatchDarkAndLight() {
        val downloadsVm = DownloadsViewModel(FakeMediaRepo())
        val watchState = MoviesHomeUiState(
            isLoading = false,
            feed = MoviesHomeFeed(),
            watchlist = listOf(sampleTitle("w1", "Avengers: Doomsday"), sampleTitle("w2", "Holy Father"))
        )
        var dark by mutableStateOf(true)
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 80.dp) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            WatchContainerScreen(
                                selectedSegment = WatchTabSegment.DISCOVER,
                                onSelectSegment = {},
                                moviesUiState = watchState,
                                downloadsViewModel = downloadsVm,
                                activeDownloadsCount = 1,
                                unreadNotificationsCount = 2,
                                assistantEnabled = true,
                                onAssistantClick = {},
                                onNotificationsClick = {},
                                onSettingsClick = {},
                                onOpenViewingHistory = {},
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
                                onOpenSeries = {}
                            )
                        }
                        LaterboxDockedBottomBar(
                            currentDestination = DockedNavDestination.WATCH,
                            onDestinationSelected = {},
                            hasActiveDownloads = true
                        )
                    }
                }
            }
        }
        captureIfEnabled("watch_dark")
        composeTestRule.runOnIdle { dark = false }
        captureIfEnabled("watch_light")
    }

    @Test
    fun captureProfileDarkAndLight() {
        val historyItem = WatchHistoryItem(
            compositeId = "moviebox:s1",
            providerId = "moviebox",
            titleId = "s1",
            title = "Dandadan",
            kind = MediaKind.TV_SERIES,
            seasonNumber = 1,
            episodeNumber = 1,
            positionMs = 600_000L,
            durationMs = 1_440_000L,
            lastWatchedAt = System.currentTimeMillis()
        )
        val profileState = ProfileUiState(
            recentHistory = listOf(
                ProfileHistoryEntry(
                    key = "s1",
                    primaryItem = historyItem,
                    title = "Dandadan",
                    artworkUrl = null,
                    isSeries = true,
                    episodeBadge = "S1 · E1",
                    episodeCount = 1,
                    progressFraction = 0.42f
                )
            ),
            totalHistoryCount = 4,
            likedTitles = listOf(sampleTitle("l1", "The Body")),
            watchlist = listOf(sampleTitle("w1", "Avengers: Doomsday"), sampleTitle("w2", "Holy Father")),
            collections = listOf(
                CollectionWithCount(Collection(id = 1L, name = "Weekend Watch", createdAt = 1L), itemCount = 4),
                CollectionWithCount(Collection(id = 2L, name = "Design Reads", createdAt = 2L), itemCount = 7)
            )
        )
        var dark by mutableStateOf(true)
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 80.dp) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            ProfileScreen(
                                uiState = profileState,
                                unreadNotificationsCount = 1,
                                localDisplayName = "Timi",
                                onNotificationsClick = {},
                                onSettingsClick = {},
                                onOpenHistory = {},
                                onOpenHistoryEntry = {},
                                onOpenLikedTitles = {},
                                onOpenWatchlist = {},
                                onOpenPrivacyPolicy = {},
                                onOpenTermsOfService = {}
                            )
                        }
                        LaterboxDockedBottomBar(
                            currentDestination = DockedNavDestination.PROFILE,
                            onDestinationSelected = {}
                        )
                    }
                }
            }
        }
        captureIfEnabled("profile_dark")
        composeTestRule.runOnIdle { dark = false }
        captureIfEnabled("profile_light")
    }

    @Test
    fun captureMovieDetailSeriesDark() {
        val details = MediaDetails(
            summary = sampleTitle("ted_1", "Ted", MediaKind.TV_SERIES),
            fullDescription = "It's 1993, and Ted the bear's moment of fame has passed. He's living back home with his best friend, John Bennett.",
            cast = listOf(
                CastMember(name = "Seth MacFarlane", role = "Ted"),
                CastMember(name = "Max Burkholder", role = "John Bennett")
            ),
            seasons = listOf(
                SeasonSummary(seasonNumber = 1, episodeCount = 7),
                SeasonSummary(seasonNumber = 2, episodeCount = 8)
            ),
            relatedTitles = listOf(sampleTitle("rel_1", "Parks and Recreation", MediaKind.TV_SERIES))
        )
        val detailState = MovieDetailUiState(
            isLoading = false,
            details = details,
            selectedSeasonNumber = 2,
            episodes = listOf(
                EpisodeItem(id = "ep1", seasonNumber = 2, episodeNumber = 1, title = "Talk Dirty to Me", runtimeMinutes = 33, overview = "John and Ted navigate senior year."),
                EpisodeItem(id = "ep2", seasonNumber = 2, episodeNumber = 2, title = "Mrs. Robichek", runtimeMinutes = 33, overview = "An unexpected adventure unfolds.")
            ),
            playbackResolution = PlaybackResolution.Unavailable("none", "Demo", "moviebox"),
            nextUnwatchedTarget = 2 to 6
        )
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                MovieDetailScreen(
                    uiState = detailState,
                    onBackClick = {},
                    onRetry = {},
                    onToggleWatchlist = {},
                    onPlayClick = { _, _ -> },
                    onSelectSeason = {},
                    onOpenRelated = { _, _ -> },
                    onOpenExternalUrl = {}
                )
            }
        }
        captureIfEnabled("movie_detail_series_dark")
    }

    @Test
    fun captureInboxAndWatchlistDark() {
        var showWatchlist by mutableStateOf(false)
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                if (!showWatchlist) {
                    CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 80.dp) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) {
                                InboxScreen(
                                    uiState = InboxUiState(
                                        links = listOf(sampleLink()),
                                        isLoading = false,
                                        activeTabScope = InboxTabScope.ALL,
                                        unreadInboxCount = 1
                                    ),
                                    onSearchQueryChange = {},
                                    onClearSearch = {},
                                    onFilterContentType = {},
                                    onFilterDateRange = {},
                                    onSelectTabScope = {},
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
                            LaterboxDockedBottomBar(
                                currentDestination = DockedNavDestination.INBOX,
                                onDestinationSelected = {}
                            )
                        }
                    }
                } else {
                    MoviesWatchlistScreen(
                        watchlist = listOf(sampleTitle("w1", "Avengers: Doomsday"), sampleTitle("w2", "In a Holidaze")),
                        isLoading = false,
                        onBackClick = {},
                        onExploreClick = {},
                        onOpenDetail = { _, _ -> },
                        onToggleWatchlist = {},
                        onOpenViewingHistory = {}
                    )
                }
            }
        }
        captureIfEnabled("inbox_dark")
        composeTestRule.runOnIdle { showWatchlist = true }
        captureIfEnabled("watchlist_dark")
    }
}
