package com.laterbox.app.perf

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.MovieBoxProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.repository.CachedHomeFeedSnapshot
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.MovieDetailViewModel
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Deterministic user-perceived latency benchmark suite for the Laterbox 5x Perceived-Speed initiative.
 *
 * Measures actual user-felt Time-To-Interactive (TTI) across real ViewModel & Repository paths:
 * 1. `watchHomeWarmSwrTtiMs`: Opening Watch Home when a recent (<30m) cached feed exists in Room.
 * 2. `detailPlayableCtaTtiMs`: Opening Title Detail until the primary Watch CTA is actionable
 *    (i.e. NOT blocked behind `"Checking playback availability..."`).
 * 3. `playbackResolveFallbackMs`: `MovieBoxProvider.resolvePlayback` fallback path with 80ms `/api/stream`
 *    + 80ms `/api/stream/.../captions`.
 * 4. `catalogueRepeatLoadMs`: Calling `getCatalogue` twice with identical parameters (2nd call latency).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Laterbox5xPerceivedSpeedBenchmarkTest {

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = UserPreferencesRepository(context)
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("/captions") -> MockResponse()
                        .setResponseCode(200)
                        .setBodyDelay(100, TimeUnit.MILLISECONDS)
                        .setBody("""{"subtitles":[{"url":"https://cdn.example.com/en.vtt","lan":"en","lanName":"English"}]}""")
                    path.contains("/api/stream/") -> MockResponse()
                        .setResponseCode(200)
                        .setBodyDelay(90, TimeUnit.MILLISECONDS)
                        .setBody("""{"title":"Horizon Movie","streams":[{"url":"https://cdn.example.com/v1080.mp4","format":"MP4","quality":"1080p","quality_value":1080,"size_mb":850}]}""")
                    path.contains("/movies") || path.contains("/tv-series") -> MockResponse()
                        .setResponseCode(200)
                        .setBodyDelay(90, TimeUnit.MILLISECONDS)
                        .setBody("""{"items":[{"id":"mb_1","title":"Horizon Movie","subject_type":1,"release_date":"2024-05-01","rating":8.1,"genre":"Sci-Fi","cover":"https://cdn.example.com/p1.jpg"}],"has_more":false,"page":1}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
        Dispatchers.resetMain()
    }

    private fun sampleItem(i: Int = 1) = MovieTitleSummary(
        id = "mb_$i",
        providerId = MovieBoxProvider.PROVIDER_ID,
        kind = MediaKind.MOVIE,
        title = "Horizon Movie $i",
        releaseYear = 2024,
        releaseDate = "2024-05-01",
        rating = 8.1,
        genres = listOf("Sci-Fi", "Thriller"),
        posterUrl = "https://cdn.example.com/posters/$i.jpg",
        backdropUrl = "https://cdn.example.com/backdrops/$i.jpg",
        summary = "An epic sci-fi thriller.",
        durationMinutes = 122,
        isPlayableHint = true
    )

    private suspend fun measureMs(warmup: Int = 1, iterations: Int = 3, block: suspend () -> Unit): Double {
        repeat(warmup) { block() }
        val samples = DoubleArray(iterations) {
            val t0 = System.nanoTime()
            block()
            (System.nanoTime() - t0) / 1_000_000.0
        }
        samples.sort()
        return samples[samples.size / 2]
    }

    @Test
    fun runPerceivedSpeedBenchmarks() = runBlocking {
        val baseClient = OkHttpClient.Builder().build()
        val baseUrl = server.url("/").toString()
        val mbProvider = MovieBoxProvider(
            okHttpClient = baseClient,
            baseUrlProvider = { baseUrl },
            appCheckTokenProvider = { null },
            authHeaderProvider = { null }
        )
        val realRepo = MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(baseClient, "http://127.0.0.1"),
            tvMazeProvider = TvMazeSeriesProvider(baseClient, "http://127.0.0.1"),
            tmdbProvider = TmdbOptionalMoviesProvider(baseClient, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
            fixtureProvider = DevelopmentMoviesFixtureProvider(),
            movieBoxProvider = mbProvider
        )

        val items = (1..16).map { sampleItem(it) }
        val cachedFeed = MoviesHomeFeed(
            featuredBanners = items.take(4),
            sections = listOf(
                BrowseSection(id = "trending", title = "Trending", style = SectionStyle.RAIL, items = items.take(8)),
                BrowseSection(id = "popular", title = "Popular", style = SectionStyle.RAIL, items = items.drop(8))
            )
        )

        // =========================================================================
        // 1. Watch Home Warm-Cache SWR TTI (recent <30m cached feed in Room, 120ms live RTT)
        // =========================================================================
        val warmRepo = object : MoviesRepository by realRepo {
            override suspend fun getCachedHomeFeedWithinStaleCeiling(): CachedHomeFeedSnapshot =
                CachedHomeFeedSnapshot(feed = cachedFeed, isStale = false)

            override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> {
                delay(120L)
                return Result.success(cachedFeed)
            }

            override suspend fun getCatalogue(
                kind: MediaKind?,
                page: Int,
                pageSize: Int,
                genre: String?,
                sort: CatalogueSort,
                country: String?,
                year: String?
            ): Result<CataloguePage> {
                delay(120L)
                return Result.success(CataloguePage(items = items.take(pageSize), page = page, hasMore = false))
            }
        }
        val watchHomeWarmSwrTtiMs = measureMs {
            val vm = MoviesHomeViewModel(
                moviesRepository = warmRepo,
                userPreferencesRepository = prefsRepo,
                computeDispatcher = Dispatchers.Default,
                atomicCompositionCeilingMs = 4_000L
            )
            withTimeout(5_000L) {
                vm.uiState.first { !it.isLoading && it.feed != null }
            }
        }

        // =========================================================================
        // 2. Title Detail Playable CTA TTI (100ms /detail, 140ms /stream)
        //    Measures time until Watch CTA is ready (not blocked by Checking playback availability)
        // =========================================================================
        val heroItem = sampleItem(1)
        val detailRepo = object : MoviesRepository by realRepo {
            override fun getCachedSummary(providerId: String, titleId: String): MovieTitleSummary = heroItem

            override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> {
                delay(100L)
                return Result.success(MediaDetails(summary = heroItem, fullDescription = "Full plot summary."))
            }

            override suspend fun resolvePlayback(
                providerId: String,
                titleId: String,
                seasonNumber: Int?,
                episodeNumber: Int?
            ): Result<PlaybackResolution> {
                delay(140L)
                return Result.success(
                    PlaybackResolution.Available(
                        title = heroItem.title,
                        providerName = "Laterbox",
                        sources = listOf(
                            PlaybackSource(
                                id = "s1",
                                url = "https://cdn.example.com/v1080.mp4",
                                format = "MP4",
                                qualityLabel = "1080p",
                                qualityHeight = 1080,
                                providerName = "Laterbox"
                            )
                        )
                    )
                )
            }
        }
        val detailPlayableCtaTtiMs = measureMs {
            val detailVm = MovieDetailViewModel(
                moviesRepository = detailRepo,
                userPreferencesRepository = prefsRepo
            )
            detailVm.load(MovieBoxProvider.PROVIDER_ID, heroItem.id)
            withTimeout(5_000L) {
                detailVm.uiState.first { state ->
                    state.details != null && state.isWatchCtaActionable
                }
            }
        }

        // =========================================================================
        // 3. MovieBoxProvider Fallback Stream Resolution (90ms /api/stream + 100ms /captions)
        // =========================================================================
        val playbackResolveFallbackMs = measureMs {
            val res = mbProvider.resolvePlaybackSources("mb_1", null, null)
            assertTrue(res.isSuccess)
            assertTrue(res.getOrNull() is PlaybackResolution.Available)
        }

        // =========================================================================
        // 4. Repeat Catalogue Load (2nd call with identical filter/sort)
        // =========================================================================
        realRepo.getCatalogue(kind = MediaKind.MOVIE, page = 1, pageSize = 20, sort = CatalogueSort.POPULAR)
        val catalogueRepeatLoadMs = measureMs {
            val page2 = realRepo.getCatalogue(kind = MediaKind.MOVIE, page = 1, pageSize = 20, sort = CatalogueSort.POPULAR)
            assertTrue(page2.isSuccess)
        }

        val totalMs = watchHomeWarmSwrTtiMs + detailPlayableCtaTtiMs + playbackResolveFallbackMs + catalogueRepeatLoadMs
        println(
            String.format(
                Locale.US,
                "ANDROID_5X_PERCEIVED_BENCHMARK | watchHomeWarmSwrTti=%.2fms | detailPlayableCtaTti=%.2fms | " +
                    "playbackResolveFallback=%.2fms | catalogueRepeatLoad=%.2fms | TOTAL=%.2fms",
                watchHomeWarmSwrTtiMs,
                detailPlayableCtaTtiMs,
                playbackResolveFallbackMs,
                catalogueRepeatLoadMs,
                totalMs
            )
        )
    }
}
