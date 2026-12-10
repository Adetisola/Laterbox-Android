package com.laterbox.app.movies

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.R
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.movies.domain.model.BrowseSection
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
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SearchSuggestion
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.MoviePlayerViewModel
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import com.laterbox.app.movies.ui.NextEpisodeThumbnailSource
import com.laterbox.app.movies.ui.WatchFeedSessionState
import com.laterbox.app.ui.components.LaterboxIcons
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackRefinementCheckpoint1Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createPrefs(): UserPreferencesRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return UserPreferencesRepository(
            context = context,
            dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
                tempFolder.newFile("cp1_${System.nanoTime()}.preferences_pb")
            }
        )
    }

    private open class FakePlayerMoviesRepository : MoviesRepository {
        val resolveCalls = mutableListOf<Triple<String, Int?, Int?>>()
        val detailsCallCount = AtomicInteger(0)
        var homeFeedHandler: suspend (Boolean) -> Result<MoviesHomeFeed> = {
            Result.success(MoviesHomeFeed())
        }
        var detailsHandler: suspend (String, String, Boolean) -> Result<MediaDetails> = { providerId, titleId, _ ->
            detailsCallCount.incrementAndGet()
            Result.success(
                MediaDetails(
                    summary = MovieTitleSummary(
                        id = titleId,
                        providerId = providerId,
                        kind = MediaKind.TV_SERIES,
                        title = "Test Chronicles",
                        posterUrl = "https://img.example.com/series_poster.jpg",
                        backdropUrl = "https://img.example.com/series_backdrop.jpg",
                        sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                        isPlayableHint = true
                    ),
                    seasons = listOf(
                        SeasonSummary(seasonNumber = 1, episodeCount = 2),
                        SeasonSummary(seasonNumber = 2, episodeCount = 4)
                    )
                )
            )
        }
        var episodesHandler: suspend (String, String, Int) -> Result<List<EpisodeItem>> = { _, _, season ->
            Result.success(
                listOf(
                    EpisodeItem(
                        id = "s${season}_e1",
                        seasonNumber = season,
                        episodeNumber = 1,
                        title = "Pilot S$season",
                        stillUrl = "https://img.example.com/s${season}_e1_still.jpg"
                    ),
                    EpisodeItem(
                        id = "s${season}_e2",
                        seasonNumber = season,
                        episodeNumber = 2,
                        title = "Second S$season",
                        stillUrl = "https://img.example.com/s${season}_e2_still.jpg"
                    )
                )
            )
        }
        var resolveHandler: suspend (String, String, Int?, Int?) -> Result<PlaybackResolution> = { _, titleId, s, e ->
            Result.success(
                PlaybackResolution.Available(
                    title = "Test Chronicles",
                    subtitleHeading = "S${s ?: 1} · E${e ?: 1}",
                    sources = listOf(
                        PlaybackSource(
                            id = "src_${titleId}_s${s}_e${e}",
                            url = "https://cdn.example.com/${titleId}_s${s}_e${e}.mp4",
                            format = "MP4",
                            qualityLabel = "720p",
                            qualityHeight = 720,
                            providerName = "MovieBox"
                        )
                    )
                )
            )
        }

        override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> =
            homeFeedHandler(forceRefresh)

        override suspend fun getCatalogue(
            kind: MediaKind?,
            page: Int,
            pageSize: Int,
            genre: String?,
            sort: CatalogueSort,
            country: String?,
            year: String?
        ): Result<CataloguePage> = Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))

        override suspend fun getGenres(): Result<List<String>> = Result.success(listOf("All"))

        override suspend fun search(
            query: String,
            kind: MediaKind?,
            page: Int,
            pageSize: Int
        ): Result<CataloguePage> = Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))

        override suspend fun getSuggestions(query: String, limit: Int): Result<List<SearchSuggestion>> =
            Result.success(emptyList())

        override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> =
            detailsHandler(providerId, titleId, forceRefresh)

        override suspend fun getSeasons(providerId: String, seriesId: String): Result<List<SeasonSummary>> =
            Result.success(emptyList())

        override suspend fun getEpisodes(providerId: String, seriesId: String, seasonNumber: Int): Result<List<EpisodeItem>> =
            episodesHandler(providerId, seriesId, seasonNumber)

        override suspend fun resolvePlayback(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Result<PlaybackResolution> {
            resolveCalls.add(Triple(titleId, seasonNumber, episodeNumber))
            return resolveHandler(providerId, titleId, seasonNumber, episodeNumber)
        }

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
    fun nextEpisode_singleTapAcknowledgesImmediately_deduplicatesRapidTaps_andAvoidsDoubleResolve() = runTest {
        val repo = FakePlayerMoviesRepository()
        val gate = CompletableDeferred<PlaybackResolution>()
        repo.resolveHandler = { _, titleId, s, e ->
            if (s == 1 && e == 2) {
                Result.success(gate.await())
            } else {
                Result.success(
                    PlaybackResolution.Available(
                        title = "Test Chronicles",
                        subtitleHeading = "S$s · E$e",
                        sources = listOf(
                            PlaybackSource(
                                id = "src_${titleId}_s${s}_e${e}",
                                url = "https://cdn.example.com/${titleId}_s${s}_e${e}.mp4",
                                format = "MP4",
                                qualityLabel = "720p",
                                qualityHeight = 720,
                                providerName = "MovieBox"
                            )
                        )
                    )
                )
            }
        }

        val vm = MoviePlayerViewModel(moviesRepository = repo)
        vm.load("moviebox", "series_1", seasonNumber = 1, episodeNumber = 1)
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.seasonNumber)
        assertEquals(1, vm.uiState.value.episodeNumber)
        assertEquals("https://img.example.com/s1_e2_still.jpg", vm.uiState.value.nextEpisodePreview?.thumbnailUrl)
        assertEquals(NextEpisodeThumbnailSource.EPISODE_STILL, vm.uiState.value.nextEpisodePreview?.thumbnailSource)

        // Rapid 4 taps on Next Episode while resolution is in flight
        vm.playNextEpisode()
        assertTrue("First tap must immediately set isTransitioningNextEpisode", vm.uiState.value.isTransitioningNextEpisode)
        assertEquals("S1 · E2", vm.uiState.value.transitioningEpisodeLabel)

        vm.playNextEpisode()
        vm.playNextEpisode()
        vm.playNextEpisode()

        testScheduler.runCurrent()

        // Complete the gated S1 E2 resolution
        gate.complete(
            PlaybackResolution.Available(
                title = "Test Chronicles",
                subtitleHeading = "S1 · E2",
                sources = listOf(
                    PlaybackSource(
                        id = "src_series_1_s1_e2",
                        url = "https://cdn.example.com/series_1_s1_e2.mp4",
                        format = "MP4",
                        qualityLabel = "720p",
                        qualityHeight = 720,
                        providerName = "MovieBox"
                    )
                )
            )
        )
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isTransitioningNextEpisode)
        assertNull(vm.uiState.value.transitioningEpisodeLabel)
        assertEquals(1, vm.uiState.value.seasonNumber)
        assertEquals(2, vm.uiState.value.episodeNumber)
        assertEquals("src_series_1_s1_e2", vm.uiState.value.selectedSource?.id)

        // S1 E2 must only be resolved ONCE (no duplicate taps AND no double fetch inside load())
        val s1e2Calls = repo.resolveCalls.count { it.second == 1 && it.third == 2 }
        assertEquals("S1 E2 should be resolved exactly once", 1, s1e2Calls)
    }

    @Test
    fun nextEpisode_transitionsAcrossSeasons_andPreservesSeriesMetadata() = runTest {
        val repo = FakePlayerMoviesRepository()
        val vm = MoviePlayerViewModel(moviesRepository = repo)

        vm.load("moviebox", "series_1", seasonNumber = 1, episodeNumber = 2)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.seasonNumber)
        assertEquals(2, vm.uiState.value.episodeNumber)
        assertEquals(2 to 1, vm.uiState.value.nextEpisodeTarget)
        assertEquals("https://img.example.com/s2_e1_still.jpg", vm.uiState.value.nextEpisodePreview?.thumbnailUrl)

        val detailsBefore = repo.detailsCallCount.get()
        vm.playNextEpisode()
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.seasonNumber)
        assertEquals(1, vm.uiState.value.episodeNumber)
        assertNotNull(vm.uiState.value.summary)
        assertEquals("Test Chronicles", vm.uiState.value.summary?.title)
        assertEquals("Same-series transition should not re-fetch details", detailsBefore, repo.detailsCallCount.get())
    }

    @Test
    fun nextEpisode_failureClearsTransitioningFlag_andSubsequentTapSucceeds() = runTest {
        val repo = FakePlayerMoviesRepository()
        var failNext = true
        repo.resolveHandler = { _, titleId, s, e ->
            if (s == 1 && e == 2 && failNext) {
                Result.failure(IOException("Temporary network drop"))
            } else {
                Result.success(
                    PlaybackResolution.Available(
                        title = "Test Chronicles",
                        subtitleHeading = "S$s · E$e",
                        sources = listOf(
                            PlaybackSource(
                                id = "src_${titleId}_s${s}_e${e}",
                                url = "https://cdn.example.com/${titleId}_s${s}_e${e}.mp4",
                                format = "MP4",
                                qualityLabel = "720p",
                                qualityHeight = 720,
                                providerName = "MovieBox"
                            )
                        )
                    )
                )
            }
        }

        val vm = MoviePlayerViewModel(moviesRepository = repo)
        vm.load("moviebox", "series_1", seasonNumber = 1, episodeNumber = 1)
        advanceUntilIdle()

        // First attempt fails
        vm.playNextEpisode()
        advanceUntilIdle()

        assertFalse("Failed transition must clear transitioning flag", vm.uiState.value.isTransitioningNextEpisode)
        assertEquals(1, vm.uiState.value.episodeNumber)
        assertNotNull(vm.uiState.value.errorMessage)

        // Second attempt after network recovers succeeds
        failNext = false
        vm.playNextEpisode()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isTransitioningNextEpisode)
        assertEquals(2, vm.uiState.value.episodeNumber)
    }

    @Test
    fun nextEpisodeThumbnailPriority_enforcesStrict4TierFallback_andRejectsCurrentEpisodeStaleImage() {
        // Priority 1: Distinct next-episode still wins
        val p1 = MoviePlayerViewModel.resolveNextEpisodeThumbnail(
            nextEpisodeStillUrl = "https://img.example.com/ep2_still.jpg",
            currentEpisodeStillUrl = "https://img.example.com/ep1_still.jpg",
            nextLocalThumbnailPath = "/storage/ep2_frame.jpg",
            currentLocalThumbnailPath = "/storage/ep1_frame.jpg",
            seriesPosterUrl = "https://img.example.com/series_poster.jpg"
        )
        assertEquals("https://img.example.com/ep2_still.jpg", p1.first)
        assertEquals(NextEpisodeThumbnailSource.EPISODE_STILL, p1.second)

        // Priority 2: Identical still as current episode is rejected -> distinct local frame wins
        val p2 = MoviePlayerViewModel.resolveNextEpisodeThumbnail(
            nextEpisodeStillUrl = "https://img.example.com/ep1_still.jpg",
            currentEpisodeStillUrl = "https://img.example.com/ep1_still.jpg",
            nextLocalThumbnailPath = "/storage/ep2_frame.jpg",
            currentLocalThumbnailPath = "/storage/ep1_frame.jpg",
            seriesPosterUrl = "https://img.example.com/series_poster.jpg"
        )
        assertEquals("/storage/ep2_frame.jpg", p2.first)
        assertEquals(NextEpisodeThumbnailSource.LOCAL_FRAME, p2.second)

        // Priority 3: Duplicate local frame is rejected -> series poster wins
        val p3 = MoviePlayerViewModel.resolveNextEpisodeThumbnail(
            nextEpisodeStillUrl = null,
            currentEpisodeStillUrl = "https://img.example.com/ep1_still.jpg",
            nextLocalThumbnailPath = "/storage/ep1_frame.jpg",
            currentLocalThumbnailPath = "/storage/ep1_frame.jpg",
            seriesPosterUrl = "https://img.example.com/series_poster.jpg"
        )
        assertEquals("https://img.example.com/series_poster.jpg", p3.first)
        assertEquals(NextEpisodeThumbnailSource.SERIES_POSTER, p3.second)

        // Priority 4: No distinct still, no distinct local frame, no series poster -> null
        val p4 = MoviePlayerViewModel.resolveNextEpisodeThumbnail(
            nextEpisodeStillUrl = "https://img.example.com/ep1_still.jpg",
            currentEpisodeStillUrl = "https://img.example.com/ep1_still.jpg",
            nextLocalThumbnailPath = null,
            currentLocalThumbnailPath = null,
            seriesPosterUrl = null
        )
        assertNull(p4.first)
        assertEquals(NextEpisodeThumbnailSource.NONE, p4.second)
    }

    @Test
    fun ambientModeIcon_usesSunDrawableResource() {
        assertEquals(R.drawable.ic_huge_sun, LaterboxIcons.Sun)
    }

    @Test
    fun watchRetry_afterOfflineFailure_recoversToReadyWhenConnectivityRestored_andGuardsDuplicateRetry() = runTest {
        val repo = FakePlayerMoviesRepository()
        val feedCalls = AtomicInteger(0)
        var shouldFail = true
        val retryGate = CompletableDeferred<Result<MoviesHomeFeed>>()
        val sampleMovie = MovieTitleSummary(
            id = "m_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Recovered Film",
            backdropUrl = "https://img.example.com/recovered_backdrop.jpg",
            posterUrl = "https://img.example.com/recovered_poster.jpg",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val validFeed = MoviesHomeFeed(
            featuredBanners = listOf(sampleMovie),
            sections = listOf(
                BrowseSection(
                    id = "trending",
                    title = "Trending Now",
                    style = SectionStyle.RAIL,
                    items = listOf(sampleMovie)
                )
            )
        )

        repo.homeFeedHandler = { _ ->
            val call = feedCalls.incrementAndGet()
            if (shouldFail) {
                Result.failure(IOException("Unable to resolve host"))
            } else if (call == 2) {
                retryGate.await()
            } else {
                Result.success(validFeed)
            }
        }

        val vm = MoviesHomeViewModel(
            moviesRepository = repo,
            userPreferencesRepository = createPrefs()
        )
        advanceUntilIdle()

        assertTrue(
            "Initial offline failure should place Watch in InitialLoadFailed",
            vm.uiState.value.feedSessionState is WatchFeedSessionState.InitialLoadFailed
        )

        // Restore connectivity and tap Retry twice rapidly
        shouldFail = false
        vm.refresh()
        vm.refresh()
        testScheduler.runCurrent()

        val retryingPhase = vm.uiState.value.feedSessionState as? WatchFeedSessionState.InitialLoadFailed
        assertNotNull(retryingPhase)
        assertTrue(retryingPhase!!.isRetrying)
        assertEquals("Rapid duplicate retry taps should only start one retry request", 2, feedCalls.get())

        retryGate.complete(Result.success(validFeed))
        advanceUntilIdle()

        assertTrue(
            "Watch feed should recover cleanly to Ready after Retry",
            vm.uiState.value.feedSessionState is WatchFeedSessionState.Ready
        )
        assertEquals(1, vm.uiState.value.feed?.featuredBanners?.size)
        assertNull(vm.uiState.value.errorMessage)
    }
}
