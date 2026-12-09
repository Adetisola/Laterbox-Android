package com.laterbox.app.movies

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.laterbox.app.media.domain.model.DownloadState
import com.laterbox.app.media.domain.model.DownloadTask
import com.laterbox.app.media.domain.model.FailureCode
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.ui.downloads.QueueTaskCard
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.SearchSuggestion
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.MovieDetailViewModel
import com.laterbox.app.movies.ui.MoviesCatalogueViewModel
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.movies.ui.WatchErrorCategory
import com.laterbox.app.movies.ui.WatchErrorMessageMapper
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WatchReliabilityAndRetryAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    private open class FakeAuditMoviesRepository : MoviesRepository {
        override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> =
            Result.success(MoviesHomeFeed())

        override suspend fun getCatalogue(
            kind: MediaKind?,
            page: Int,
            pageSize: Int,
            genre: String?,
            sort: CatalogueSort,
            country: String?,
            year: String?
        ): Result<CataloguePage> = Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))

        override suspend fun getGenres(): Result<List<String>> = Result.success(listOf("All", "Action"))

        override suspend fun search(
            query: String,
            kind: MediaKind?,
            page: Int,
            pageSize: Int
        ): Result<CataloguePage> = Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))

        override suspend fun getSuggestions(query: String, limit: Int): Result<List<SearchSuggestion>> =
            Result.success(emptyList())

        override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> =
            Result.failure(NoSuchElementException("Not found"))

        override suspend fun getSeasons(providerId: String, seriesId: String): Result<List<SeasonSummary>> =
            Result.success(emptyList())

        override suspend fun getEpisodes(providerId: String, seriesId: String, seasonNumber: Int): Result<List<EpisodeItem>> =
            Result.success(emptyList())

        override suspend fun resolvePlayback(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Result<PlaybackResolution> =
            Result.success(PlaybackResolution.Unavailable("Test", "none", providerId))

        override suspend fun getSubtitles(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Result<List<SubtitleTrack>> = Result.success(emptyList())

        override fun observeWatchlist(): Flow<List<MovieTitleSummary>> = flowOf(emptyList())
        override fun observeIsInWatchlist(compositeId: String): Flow<Boolean> = flowOf(false)
        override suspend fun toggleWatchlist(item: MovieTitleSummary): Boolean = false
        override fun observeContinueWatching(limit: Int): Flow<List<WatchHistoryItem>> = flowOf(emptyList())
        override fun observeViewingHistory(limit: Int): Flow<List<WatchHistoryItem>> = flowOf(emptyList())
        override fun observeMovieWatchHistory(limit: Int): Flow<List<WatchHistoryItem>> = flowOf(emptyList())
        override fun observeEpisodeWatchHistory(limit: Int): Flow<List<WatchHistoryItem>> = flowOf(emptyList())
        override fun observeTrailerHistory(limit: Int): Flow<List<WatchHistoryItem>> = flowOf(emptyList())
        override fun observeHiddenHistory(limit: Int): Flow<List<WatchHistoryItem>> = flowOf(emptyList())
        override fun observeRecentlyViewed(limit: Int): Flow<List<MovieTitleSummary>> = flowOf(emptyList())
        override fun observeOfflineAvailability(): Flow<List<OfflineMediaMatch>> = flowOf(emptyList())
        override suspend fun saveWatchProgress(
            item: MovieTitleSummary,
            positionMs: Long,
            durationMs: Long,
            seasonNumber: Int?,
            episodeNumber: Int?,
            episodeLabel: String?
        ) = Unit

        override suspend fun getSavedPositionMs(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Long = 0L

        override fun observeRecentSearches(limit: Int): Flow<List<String>> = flowOf(emptyList())
        override suspend fun recordSearchQuery(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
    }

    @Test
    fun errorMessageMapper_sanitizesRawNetworkTimeoutSslHttpAndJsonExceptions() {
        val offline = WatchErrorMessageMapper.classify(UnknownHostException("Unable to resolve host api.laterbox.internal"))
        assertEquals(WatchErrorCategory.OFFLINE, offline.category)
        assertTrue(offline.isRetryable)
        assertFalse(offline.userMessage.contains("api.laterbox.internal"))

        val timeout = WatchErrorMessageMapper.classify(SocketTimeoutException("Read timed out"))
        assertEquals(WatchErrorCategory.TIMEOUT, timeout.category)
        assertTrue(timeout.isRetryable)

        val ssl = WatchErrorMessageMapper.classify(SSLHandshakeException("CertPathValidatorException"))
        assertEquals(WatchErrorCategory.OFFLINE, ssl.category)
        assertTrue(ssl.isRetryable)

        val rateLimit = WatchErrorMessageMapper.classify(IllegalStateException("HTTP 429 Too Many Requests"))
        assertEquals(WatchErrorCategory.RATE_LIMITED, rateLimit.category)
        assertTrue(rateLimit.isRetryable)

        val notFound = WatchErrorMessageMapper.classify(IllegalStateException("HTTP 404 Not Found"))
        assertEquals(WatchErrorCategory.NOT_FOUND, notFound.category)
        assertFalse(notFound.isRetryable)

        val parse = WatchErrorMessageMapper.classify(JSONException("Value <!DOCTYPE of type java.lang.String"))
        assertEquals(WatchErrorCategory.PARSE_ERROR, parse.category)
        assertFalse(parse.userMessage.contains("java.lang.String"))
    }

    @Test
    fun cataloguePaginationFailure_preservesPageOneItems_andRetryNextPageLoadsPageTwo() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val page1Item = MovieTitleSummary(
                id = "m1",
                providerId = "moviebox",
                title = "Dune: Part Two",
                kind = MediaKind.MOVIE,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
            val page2Item = MovieTitleSummary(
                id = "m2",
                providerId = "moviebox",
                title = "Arrival",
                kind = MediaKind.MOVIE,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
            var page2Attempt = 0
            val repo = object : FakeAuditMoviesRepository() {
                override suspend fun getCatalogue(
                    kind: MediaKind?,
                    page: Int,
                    pageSize: Int,
                    genre: String?,
                    sort: CatalogueSort,
                    country: String?,
                    year: String?
                ): Result<CataloguePage> = when (page) {
                    1 -> Result.success(CataloguePage(listOf(page1Item), page = 1, pageSize = 20, totalCount = 2, hasMore = true, primaryCount = 1))
                    2 -> {
                        page2Attempt++
                        if (page2Attempt == 1) {
                            Result.failure(SocketTimeoutException("Read timed out"))
                        } else {
                            Result.success(CataloguePage(listOf(page2Item), page = 2, pageSize = 20, totalCount = 2, hasMore = false, primaryCount = 1))
                        }
                    }
                    else -> Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))
                }
            }

            val vm = MoviesCatalogueViewModel(repo)
            vm.initialize(sessionKey = "test_session")
            advanceUntilIdle()
            assertEquals(listOf("m1"), vm.uiState.value.items.map { it.id })

            // Load page 2 -> fails, preserves page 1, sets paginationErrorMessage (NOT top-level errorMessage)
            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals(listOf("m1"), vm.uiState.value.items.map { it.id })
            assertNull(vm.uiState.value.errorMessage)
            assertNotNull(vm.uiState.value.paginationErrorMessage)

            // Retry next page -> recovers and appends page 2 without discarding page 1
            vm.retryNextPage()
            advanceUntilIdle()
            assertEquals(listOf("m1", "m2"), vm.uiState.value.items.map { it.id })
            assertNull(vm.uiState.value.paginationErrorMessage)
            assertEquals(2, vm.uiState.value.page)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun movieDetailSeasonEpisodesFailure_retrySeasonEpisodesReloadsSameSeasonAndRecovers() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val summary = MovieTitleSummary(
                id = "tv_1",
                providerId = "moviebox",
                title = "Severance",
                kind = MediaKind.TV_SERIES,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
            val details = MediaDetails(
                summary = summary,
                fullDescription = "Test synopsis",
                seasons = listOf(SeasonSummary(seasonNumber = 1, episodeCount = 2))
            )
            var epAttempts = 0
            val repo = object : FakeAuditMoviesRepository() {
                override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> =
                    Result.success(details)

                override suspend fun getEpisodes(providerId: String, seriesId: String, seasonNumber: Int): Result<List<EpisodeItem>> {
                    epAttempts++
                    return if (epAttempts == 1) {
                        Result.failure(UnknownHostException("Unable to resolve host"))
                    } else {
                        Result.success(
                            listOf(
                                EpisodeItem(id = "ep1", seasonNumber = 1, episodeNumber = 1, title = "Good News About Hell"),
                                EpisodeItem(id = "ep2", seasonNumber = 1, episodeNumber = 2, title = "Half Loop")
                            )
                        )
                    }
                }
            }

            val vm = MovieDetailViewModel(repo)
            vm.load("moviebox", "tv_1")
            advanceUntilIdle()

            assertNotNull(vm.uiState.value.episodesError)
            assertTrue(vm.uiState.value.episodes.isEmpty())

            // Calling retrySeasonEpisodes() MUST actually retry Season 1 (unlike selectSeason(1) which was a no-op)
            vm.retrySeasonEpisodes()
            advanceUntilIdle()

            assertNull(vm.uiState.value.episodesError)
            assertEquals(2, vm.uiState.value.episodes.size)
            assertEquals(2, epAttempts)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun moviesScreenFilteredError_exposesRetryButtonAndInvokesCallback() {
        var retryFilteredClicks = 0
        composeRule.setContent {
            LaterboxTheme {
                MoviesScreen(
                    uiState = MoviesHomeUiState(
                        isLoading = false,
                        selectedGenre = "Action",
                        filteredItems = emptyList(),
                        filteredError = "You appear to be offline. Check your connection and try again."
                    ),
                    onRefresh = {},
                    onOpenCatalogue = { _, _ -> },
                    onOpenWatchlist = {},
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleSampleFixtures = {},
                    onToggleWatchlist = {},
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
                    onRestartContinueWatching = {},
                    onRemoveContinueWatching = {},
                    onMarkContinueWatchingWatched = {},
                    onRemoveRecentlyViewed = {},
                    onOpenCollection = { _, _ -> },
                    onClearActionFeedback = {},
                    onSettingsClick = {},
                    onRetryFiltered = { retryFilteredClicks++ }
                )
            }
        }

        composeRule.onNodeWithTag("discover_filtered_error").assertIsDisplayed()
        composeRule.onNodeWithTag("discover_filtered_retry_button").assertIsDisplayed().performClick()
        assertEquals(1, retryFilteredClicks)
    }

    @Test
    fun queueTab_distinguishesCancelledDownloadAgainFromFailedRetry_andShowsStorageGuidance() {
        var retryFailedClicks = 0
        var restartCancelledClicks = 0
        val failedTask = DownloadTask(
            id = "task_storage_fail",
            savedLinkId = null,
            sourcePlatform = "Laterbox",
            sourceUrl = "https://cdn.example/dune.mp4",
            candidateId = "cand_1",
            formatSelector = "1080p",
            mediaType = MediaType.VIDEO,
            qualityLabel = "1080p",
            title = "Dune 1080p",
            status = DownloadState.FAILED,
            progress = 15,
            downloadedBytes = 10_000L,
            totalBytes = 100_000L,
            assetId = null,
            errorCode = FailureCode.INSUFFICIENT_STORAGE,
            errorMessage = "ENOSPC",
            createdAt = 100L,
            updatedAt = 200L
        )
        val cancelledTask = DownloadTask(
            id = "task_cancelled",
            savedLinkId = null,
            sourcePlatform = "Laterbox",
            sourceUrl = "https://cdn.example/s1e1.mp4",
            candidateId = "cand_2",
            formatSelector = "720p",
            mediaType = MediaType.VIDEO,
            qualityLabel = "720p",
            title = "Severance S1E1",
            status = DownloadState.CANCELLED,
            progress = 40,
            downloadedBytes = 40_000L,
            totalBytes = 100_000L,
            assetId = null,
            createdAt = 100L,
            updatedAt = 200L
        )

        composeRule.setContent {
            LaterboxTheme {
                androidx.compose.foundation.layout.Column {
                    QueueTaskCard(
                        task = failedTask,
                        onOverrideCellular = {},
                        onPauseTask = {},
                        onResumeTask = {},
                        onCancelTask = {},
                        onRetryTask = { retryFailedClicks++ },
                        onDismissTask = {}
                    )
                    QueueTaskCard(
                        task = cancelledTask,
                        onOverrideCellular = {},
                        onPauseTask = {},
                        onResumeTask = {},
                        onCancelTask = {},
                        onRetryTask = { restartCancelledClicks++ },
                        onDismissTask = {}
                    )
                }
            }
        }

        composeRule.onNodeWithText("Not enough storage space", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("queue_task_retry_task_storage_fail").assertIsDisplayed().performClick()
        assertEquals(1, retryFailedClicks)

        composeRule.onNodeWithText("Download cancelled").assertIsDisplayed()
        composeRule.onNodeWithText("Download again").assertIsDisplayed().performClick()
        assertEquals(1, restartCancelledClicks)
    }
}
