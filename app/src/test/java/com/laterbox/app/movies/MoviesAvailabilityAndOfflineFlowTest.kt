package com.laterbox.app.movies

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.media.data.db.entity.DownloadedAssetEntity
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.MovieBoxProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.ui.MovieDetailViewModel
import com.laterbox.app.movies.ui.MoviePlayerViewModel
import com.laterbox.app.movies.ui.MoviesCatalogueViewModel
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoviesAvailabilityAndOfflineFlowTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: LaterboxDatabase
    private lateinit var server: MockWebServer
    private var fakeClockMs = 5_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    private fun createRepo(
        tmdbKey: String = "",
        localUriResolver: ((String) -> String?)? = { path -> "file://$path" },
        isMovieBoxEnabled: () -> Boolean = { true },
        isTvMazeEnabled: () -> Boolean = { true },
        isTmdbEnabled: () -> Boolean = { true }
    ): MoviesRepositoryImpl {
        val client = OkHttpClient()
        val base = server.url("/").toString().trimEnd('/')
        return MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(client, base),
            tvMazeProvider = TvMazeSeriesProvider(client, base),
            tmdbProvider = TmdbOptionalMoviesProvider(client, apiKeyProvider = { tmdbKey }, baseUrl = base),
            fixtureProvider = DevelopmentMoviesFixtureProvider(),
            movieBoxProvider = MovieBoxProvider(client, baseUrlProvider = { base }, retryDelayMs = 1L),
            useSampleFixturesOnlyProvider = { false },
            nowMs = { fakeClockMs },
            downloadedAssetDao = db.downloadedAssetDao(),
            localMediaUriResolver = localUriResolver,
            ioDispatcher = Dispatchers.Main.immediate,
            defaultDispatcher = Dispatchers.Main.immediate,
            isMovieBoxEnabled = isMovieBoxEnabled,
            isTvMazeEnabled = isTvMazeEnabled,
            isTmdbEnabled = isTmdbEnabled
        )
    }

    private suspend fun kotlinx.coroutines.test.TestScope.awaitCondition(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            if (condition()) return
            kotlinx.coroutines.withContext(Dispatchers.Default) {
                Thread.sleep(20L)
            }
        }
        advanceUntilIdle()
    }

    @Test
    fun globalAvailability_sharedAcrossHomeCatalogueAndDetailAndRecoversOnRetryWithoutSecondaryCalls() = runTest {
        var movieBoxHealthy = false
        val secondaryRequests = mutableListOf<String>()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/advancedsearch.php") || path.startsWith("/shows") || path.startsWith("/schedule")) {
                    secondaryRequests.add(path)
                    return MockResponse().setResponseCode(200).setBody("[]")
                }
                if (!movieBoxHealthy) {
                    return MockResponse().setResponseCode(503).setBody("""{"detail":"Service unavailable"}""")
                }
                return when {
                    path == "/home" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "code": 0,
                          "data": {
                            "operatingList": [
                              {
                                "type": "SUBJECTS_MOVIE",
                                "title": "Featured",
                                "subjects": [
                                  {"subjectId": "mb_rec_1", "subjectType": 1, "title": "Recovered Movie", "cover": {"url": "https://cdn.example/r1.jpg"}}
                                ]
                              }
                            ]
                          }
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/movies") || path.startsWith("/trending") -> MockResponse().setResponseCode(200).setBody(
                        """{"page":1,"items":[{"subject_id":"mb_rec_1","subject_type":1,"title":"Recovered Movie"}]}"""
                    )
                    path.startsWith("/tv-series") -> MockResponse().setResponseCode(200).setBody(
                        """{"page":1,"items":[]}"""
                    )
                    path.startsWith("/genres") -> MockResponse().setResponseCode(200).setBody("""{"genres":["All","Drama"]}""")
                    path.startsWith("/detail/mb_rec_1") -> MockResponse().setResponseCode(200).setBody(
                        """{"subject_id":"mb_rec_1","subject_type":1,"title":"Recovered Movie","description":"Full synopsis"}"""
                    )
                    path.startsWith("/api/stream/mb_rec_1") -> MockResponse().setResponseCode(200).setBody(
                        """{"streams":[{"id":"s1","url":"https://cdn.example/rec1.mp4","format":"MP4","quality":"720p","quality_value":720}]}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repo = createRepo()
        val prefs = UserPreferencesRepository(ApplicationProvider.getApplicationContext())
        val homeVm = MoviesHomeViewModel(repo, prefs, computeDispatcher = Dispatchers.Main.immediate)
        val catVm = MoviesCatalogueViewModel(repo)
        val detailVm = MovieDetailViewModel(repo, computeDispatcher = Dispatchers.Main.immediate)

        homeVm.loadHome(forceRefresh = true)
        catVm.initialize("test_outage")
        detailVm.load("moviebox", "mb_rec_1", forceRefresh = true)
        awaitCondition {
            repo.movieBoxAvailability.value.status == MovieBoxAvailabilityStatus.UNAVAILABLE &&
                !homeVm.uiState.value.isLoading &&
                !catVm.uiState.value.isLoading &&
                !detailVm.uiState.value.isLoading
        }

        // All screens observe shared UNAVAILABLE state without falling back to IA/TVMaze
        assertEquals(MovieBoxAvailabilityStatus.UNAVAILABLE, repo.movieBoxAvailability.value.status)
        assertEquals(MovieBoxAvailabilityStatus.UNAVAILABLE, homeVm.uiState.value.movieBoxAvailability.status)
        assertEquals(MovieBoxAvailabilityStatus.UNAVAILABLE, catVm.uiState.value.movieBoxAvailability.status)
        assertEquals(MovieBoxAvailabilityStatus.UNAVAILABLE, detailVm.uiState.value.movieBoxAvailability.status)
        assertNull(homeVm.uiState.value.feed)
        assertNotNull(homeVm.uiState.value.errorMessage)
        assertTrue(catVm.uiState.value.items.isEmpty())
        assertNotNull(catVm.uiState.value.errorMessage)
        assertNull(detailVm.uiState.value.details)
        assertNotNull(detailVm.uiState.value.errorMessage)
        assertTrue(secondaryRequests.isEmpty())

        // MovieBox recovers -> explicit retry transitions shared availability back to AVAILABLE
        movieBoxHealthy = true
        catVm.retry()
        homeVm.refresh()
        detailVm.load("moviebox", "mb_rec_1", forceRefresh = true)
        awaitCondition {
            repo.movieBoxAvailability.value.status == MovieBoxAvailabilityStatus.AVAILABLE &&
                catVm.uiState.value.items.any { it.id == "mb_rec_1" } &&
                detailVm.uiState.value.details?.summary?.title == "Recovered Movie"
        }

        assertEquals(MovieBoxAvailabilityStatus.AVAILABLE, repo.movieBoxAvailability.value.status)
        assertEquals(MovieBoxAvailabilityStatus.AVAILABLE, homeVm.uiState.value.movieBoxAvailability.status)
        assertEquals(MovieBoxAvailabilityStatus.AVAILABLE, catVm.uiState.value.movieBoxAvailability.status)
        assertEquals(MovieBoxAvailabilityStatus.AVAILABLE, detailVm.uiState.value.movieBoxAvailability.status)
        assertEquals("Recovered Movie", detailVm.uiState.value.details?.summary?.title)
        assertTrue(catVm.uiState.value.items.any { it.id == "mb_rec_1" })
        assertTrue(secondaryRequests.isEmpty())
    }

    @Test
    fun conservativeMetadataEnrichment_populatesMissingFieldsWithoutSwitchingIdentityOrBreakingAvailabilityOnMetadataFailure() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/detail/mb_meta_1") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "subject_id": "mb_meta_1",
                          "subject_type": 1,
                          "title": "Minimal Movie",
                          "release_date": "2023-06-15",
                          "imdb_id": "tt9991111",
                          "description": ""
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/find/tt9991111") -> MockResponse().setResponseCode(200).setBody(
                        """{"movie_results":[{"id":555}]}"""
                    )
                    path.startsWith("/movie/555") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "id": 555,
                          "title": "TMDB Override Title",
                          "overview": "Enriched TMDB synopsis.",
                          "runtime": 118,
                          "poster_path": "/tmdb_poster.jpg",
                          "backdrop_path": "/tmdb_backdrop.jpg",
                          "credits": {
                            "cast": [{"name": "Jane Lead", "character": "Hero", "profile_path": "/jane.jpg"}]
                          }
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/detail/mb_meta_fail") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "subject_id": "mb_meta_fail",
                          "subject_type": 1,
                          "title": "MovieBox Kept Alive",
                          "release_date": "2023-06-15",
                          "imdb_id": "tt0000404"
                        }
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(500)
                }
            }
        }

        val repo = createRepo(tmdbKey = "test_key")

        // Secondary provider cannot initiate details directly
        assertTrue(repo.getDetails("ia", "ia_any").isFailure)
        assertTrue(repo.getDetails("tmdb", "movie_555").isFailure)

        // MovieBox item gets missing metadata enriched while retaining MovieBox identity & title
        val enriched = repo.getDetails("moviebox", "mb_meta_1", forceRefresh = true).getOrThrow()
        assertEquals("moviebox", enriched.summary.providerId)
        assertEquals("mb_meta_1", enriched.summary.id)
        assertEquals("Minimal Movie", enriched.summary.title)
        assertEquals("Enriched TMDB synopsis.", enriched.fullDescription)
        assertEquals(118, enriched.summary.durationMinutes)
        assertEquals("Jane Lead", enriched.cast.firstOrNull()?.name)
        assertEquals(MovieBoxAvailabilityStatus.AVAILABLE, repo.movieBoxAvailability.value.status)

        // Metadata enrichment failure does NOT fail primary MovieBox details or mark MovieBox unavailable
        val survived = repo.getDetails("moviebox", "mb_meta_fail", forceRefresh = true).getOrThrow()
        assertEquals("MovieBox Kept Alive", survived.summary.title)
        assertEquals(MovieBoxAvailabilityStatus.AVAILABLE, repo.movieBoxAvailability.value.status)
    }

    @Test
    fun offlineDownloadedMedia_remainsDirectlyPlayableInPlayerViewModelDuringMovieBoxOutage() = runTest {
        val localFile = File(tempFolder.root, "offline_ep.mp4").apply {
            writeBytes(ByteArray(2048) { 1 })
        }
        val movieBoxDetailRequests = mutableListOf<String>()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                movieBoxDetailRequests.add(request.path.orEmpty())
                return MockResponse().setResponseCode(503).setBody("""{"detail":"Unavailable"}""")
            }
        }

        val repo = createRepo(
            localUriResolver = { path -> if (File(path).exists()) "file://$path" else null }
        )

        // Verify MovieBox is in full outage state first
        assertTrue(repo.getHomeFeed(forceRefresh = true).isFailure)
        assertEquals(MovieBoxAvailabilityStatus.UNAVAILABLE, repo.movieBoxAvailability.value.status)
        movieBoxDetailRequests.clear()

        // Insert a downloaded episode asset for an episode already stored on device
        db.downloadedAssetDao().insertAsset(
            DownloadedAssetEntity(
                id = "asset_ep_1",
                savedLinkId = null,
                sourcePlatform = "Laterbox",
                originalSourceUrl = "https://cdn.example/ep1.mp4",
                title = "Chainsaw Man S1E1",
                mimeType = "video/mp4",
                mediaType = "VIDEO",
                contentCategory = "EPISODE",
                localPath = localFile.absolutePath,
                fileStatus = "AVAILABLE",
                fileSize = localFile.length(),
                checksum = "abc",
                qualityLabel = "1080p",
                sourceRef = "moviebox|mb_csm|1|1|1080p",
                createdAt = fakeClockMs
            )
        )

        val playerVm = MoviePlayerViewModel(repo)
        playerVm.load("moviebox", "mb_csm", seasonNumber = 1, episodeNumber = 1)
        awaitCondition { !playerVm.uiState.value.isLoading }

        val playerState = playerVm.uiState.value
        assertFalse(playerState.isLoading)
        assertNull(playerState.errorMessage)
        assertTrue(playerState.isPlayingOffline)
        assertTrue(playerState.resolution is PlaybackResolution.Available)
        assertTrue(playerState.selectedSource?.isOfflineLocal == true)
        assertEquals("file://${localFile.absolutePath}", playerState.selectedSource?.url)
        // Crucially, local offline playback did NOT hit MovieBox detail endpoints during the outage!
        assertTrue(movieBoxDetailRequests.isEmpty())
    }
}
