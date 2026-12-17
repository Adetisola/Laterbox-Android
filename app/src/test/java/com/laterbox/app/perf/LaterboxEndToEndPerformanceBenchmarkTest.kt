package com.laterbox.app.perf

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.auth.LaterboxBackendAuthProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.CloudTitleFeedbackDto
import com.laterbox.app.intelligence.CloudUserFacetDto
import com.laterbox.app.intelligence.CloudUserProfileDto
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.media.data.db.entity.DownloadTaskEntity
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.local.MoviesCacheJsonCodec
import com.laterbox.app.movies.data.local.entity.CanonicalMediaEntity
import com.laterbox.app.movies.data.local.entity.MediaProviderLinkEntity
import com.laterbox.app.movies.data.local.entity.MovieCacheEntryEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.data.resolver.MediaResolver
import com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.CastMember
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import okhttp3.OkHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * End-to-end subsystem performance benchmark suite for the Laterbox 3x Speedup initiative.
 *
 * Exercises real production classes across all 4 performance layers:
 * 1. Startup DataStore read/write contention (`UserPreferencesRepository`)
 * 2. Watch completion eligibility full-table scan + JSON decode (`WatchCompletionEligibilityResolver`)
 * 3. Canonical media batch resolution (`MediaResolver.resolveOrRegisterBatch`)
 * 4. User understanding cloud reconcile & maintenance (`UserUnderstandingRepository`)
 * 5. Download queue prefix query + `DownloadTaskEntity.toDomain()` JSON header parsing
 * 6. Backend auth concurrent 8-request burst (`LaterboxBackendAuthProvider`)
 * 7. Watch Home end-to-end load waterfall (`MoviesHomeViewModel.loadHome`)
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LaterboxEndToEndPerformanceBenchmarkTest {

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = UserPreferencesRepository(context)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun measureMedianMs(warmup: Int = 1, iterations: Int = 5, block: suspend () -> Unit): Double {
        repeat(warmup) { block() }
        val samples = DoubleArray(iterations) {
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / 1_000_000.0
        }
        samples.sort()
        return samples[samples.size / 2]
    }

    private fun buildSummary(i: Int, kind: MediaKind = if (i % 2 == 0) MediaKind.TV_SERIES else MediaKind.MOVIE): MovieTitleSummary {
        return MovieTitleSummary(
            id = "mb_$i",
            providerId = "moviebox",
            kind = kind,
            title = "Horizon Chronicle $i",
            releaseYear = 2015 + (i % 11),
            releaseDate = "${2015 + (i % 11)}-05-15",
            rating = 7.4 + (i % 20) / 10.0,
            genres = listOf("Sci-Fi", "Thriller", "Drama"),
            posterUrl = "https://cdn.example.com/posters/$i.jpg",
            backdropUrl = "https://cdn.example.com/backdrops/$i.jpg",
            summary = "A high-stakes investigation across a futuristic metropolis in chapter $i.",
            country = "United States",
            language = "en",
            durationMinutes = 115,
            imdbId = "tt${2000000 + i}",
            castNames = listOf("Actor A", "Actor B", "Actor C"),
            directorNames = listOf("Director $i"),
            popularityScore = 0.85,
            addedAtMs = 1_760_000_000_000L - i * 1000L
        )
    }

    @Test
    fun runEndToEndSubsystemBenchmarks() = runBlocking {
        val now = 1_760_000_000_000L

        // =========================================================================
        // 1. Cold Startup DataStore Contention (3 startup preference writes + read)
        // =========================================================================
        // Prime first launch once so subsequent launches represent repeat cold starts
        prefsRepo.recordFirstLaunchIfNeeded()
        prefsRepo.retireLegacyAnalyticsOptOutPreferences()
        prefsRepo.retireLegacyPersonalizationOptOutPreferences()
        val startupDataStoreMs = measureMedianMs(warmup = 1, iterations = 7) {
            prefsRepo.recordFirstLaunchIfNeeded()
            prefsRepo.retireLegacyAnalyticsOptOutPreferences()
            prefsRepo.retireLegacyPersonalizationOptOutPreferences()
            prefsRepo.userPreferences.first()
        }

        // =========================================================================
        // 2. Watch Completion Eligibility (180 cached details blobs + 40 watch history rows)
        // =========================================================================
        val moviesDao = db.moviesDao()
        val cacheEntries = (1..180).map { i ->
            val summary = buildSummary(i, kind = MediaKind.TV_SERIES)
            val details = MediaDetails(
                summary = summary,
                fullDescription = summary.summary ?: "",
                seasons = (1..3).map { s ->
                    SeasonSummary(seasonNumber = s, title = "Season $s", episodeCount = 10)
                },
                cast = listOf(
                    CastMember(name = "Lead One"),
                    CastMember(name = "Lead Two"),
                    CastMember(name = "Lead Three"),
                    CastMember(name = "Lead Four")
                ),
                relatedTitles = (1..6).map { k -> buildSummary(i * 10 + k) }
            )
            MovieCacheEntryEntity(
                cacheKey = "details:moviebox:mb_$i",
                providerId = "moviebox",
                payloadJson = MoviesCacheJsonCodec.encodeDetails(details),
                updatedAt = now - i * 1000L,
                expiresAt = now + 86_400_000L
            )
        }
        cacheEntries.forEach { moviesDao.upsertCacheEntry(it) }

        val historyRows = (1..40).map { i ->
            val isMovie = i % 2 == 1
            MovieWatchHistoryEntity(
                historyKey = if (isMovie) "moviebox:mb_$i" else "moviebox:mb_$i:s3:e10",
                compositeId = "moviebox:mb_$i",
                providerId = "moviebox",
                titleId = "mb_$i",
                canonicalId = null,
                kind = if (isMovie) MediaKind.MOVIE.wireValue else MediaKind.TV_SERIES.wireValue,
                title = "Horizon Chronicle $i",
                posterUrl = "https://cdn.example.com/posters/$i.jpg",
                backdropUrl = null,
                seasonNumber = if (isMovie) null else 3,
                episodeNumber = if (isMovie) null else 10,
                episodeLabel = if (isMovie) null else "S3 E10 Finale",
                positionMs = 3_480_000L,
                durationMs = 3_600_000L,
                lastWatchedAt = now - i * 5000L,
                isTrailer = false,
                isCompleted = isMovie,
                completedAt = if (isMovie) now - i * 5000L else null,
                isHiddenTitle = false,
                hiddenFromContinueWatching = false,
                progressState = if (isMovie) "COMPLETED" else "IN_PROGRESS",
                cumulativeWatchedMs = 3_480_000L
            )
        }
        historyRows.forEach { moviesDao.upsertWatchHistory(it) }

        var completedCount = 0
        val watchCompletionMs = measureMedianMs(warmup = 1, iterations = 7) {
            completedCount = WatchCompletionEligibilityResolver.resolveEligibleCompletedTitleKeys(
                moviesDao = moviesDao,
                limit = 500
            ).size
        }
        assertTrue("Expected completed keys > 0", completedCount > 0)

        // =========================================================================
        // 3. MediaResolver Batch Resolution (400 existing canonicals, 5x25-item batches)
        // =========================================================================
        val seedCanonicals = (1..400).map { i ->
            CanonicalMediaEntity(
                canonicalId = "canon_$i",
                kind = if (i % 2 == 0) MediaKind.TV_SERIES.wireValue else MediaKind.MOVIE.wireValue,
                title = "Horizon Chronicle $i",
                normTitle = "horizon chronicle $i",
                releaseYear = 2015 + (i % 11),
                imdbId = "tt${2000000 + i}",
                tvmazeId = null,
                updatedAt = now
            )
        }
        val seedLinks = (1..400).map { i ->
            MediaProviderLinkEntity(
                canonicalId = "canon_$i",
                providerId = "moviebox",
                providerTitleId = "mb_$i",
                confidence = "T1",
                updatedAt = now
            )
        }
        moviesDao.upsertCanonicalAndLinksBatch(seedCanonicals, seedLinks)

        val resolver = MediaResolver(moviesDao = moviesDao, nowMs = { now })
        val batch25 = (1..25).map { i -> buildSummary(i) }
        var resolvedBatchSize = 0
        val mediaResolverMs = measureMedianMs(warmup = 1, iterations = 7) {
            repeat(5) {
                resolvedBatchSize = resolver.resolveOrRegisterBatch(batch25).size
            }
        }
        assertTrue(resolvedBatchSize == 25)

        // =========================================================================
        // 4. UserUnderstanding Cloud Reconcile + Maintenance (60 facets + 40 feedbacks)
        // =========================================================================
        val userUnderstandingRepo = UserUnderstandingRepository(
            intelligenceDao = db.intelligenceDao(),
            userPreferencesRepository = prefsRepo,
            moviesDao = moviesDao,
            savedLinkDao = db.savedLinkDao(),
            nowMs = { now }
        )
        val cloudFacets = (1..60).map { i ->
            CloudUserFacetDto(
                facetKey = "genre:facet_$i",
                facetType = "ENDURING_INTEREST",
                surfaceScope = "MOVIES",
                displayLabel = "Genre Facet $i",
                score = 0.5 + (i % 5) * 0.1,
                confidence = 0.8,
                provenance = "cloud_ei",
                evidenceSummary = "Watched multiple titles",
                evidenceCount = 3,
                evidenceTypes = listOf("watch_complete", "like"),
                firstObservedAtMs = now - 86_400_000L * 10,
                lastObservedAtMs = now - i * 1000L,
                expiresAtMs = null,
                hasBehavioralEvidence = true,
                includeInAssistantContext = true,
                isSuppressedByUser = false
            )
        }
        val cloudFeedback = (1..40).map { i ->
            CloudTitleFeedbackDto(
                mediaKey = "moviebox:mb_$i",
                compositeId = "moviebox:mb_$i",
                providerId = "moviebox",
                titleId = "mb_$i",
                canonicalId = "canon_$i",
                kind = "movie",
                title = "Horizon Chronicle $i",
                reaction = if (i % 5 == 0) "DISLIKE" else "LIKE",
                genres = listOf("Sci-Fi", "Thriller"),
                updatedAtMs = now - i * 1000L
            )
        }
        val cloudProfile = CloudUserProfileDto(
            scopeKey = "guest",
            schemaVersion = 1,
            profileVersion = 2,
            modelVersion = "ei-v2",
            updatedAtMs = now,
            lastCloudSynthesisAtMs = now,
            totalSignalsProcessed = 120,
            summaryNarrative = "Prefers sci-fi thrillers.",
            facets = cloudFacets,
            explicitTitleFeedback = cloudFeedback,
            rawJson = "{}"
        )
        val userUnderstandingMs = measureMedianMs(warmup = 1, iterations = 5) {
            userUnderstandingRepo.reconcileCloudProfile(
                accountScope = "guest",
                cloudProfile = cloudProfile,
                syncedAtMs = now
            )
            userUnderstandingRepo.runDailyMaintenance()
        }

        // =========================================================================
        // 5. Download Queue Prefix Query + toDomain() Header JSON Mapping (150 tasks)
        // =========================================================================
        val downloadDao = db.downloadTaskDao()
        val headersJson = """{"Referer":"https://moviebox.ng/","User-Agent":"Laterbox/1.0.98","Origin":"https://moviebox.ng","Accept-Language":"en-US"}"""
        val tasks = (1..150).map { i ->
            DownloadTaskEntity(
                id = "dl_task_$i",
                savedLinkId = null,
                sourceUrl = "https://cdn.example.com/stream/$i.mp4",
                sourcePlatform = "moviebox",
                candidateId = "cand_$i",
                formatSelector = "1080p",
                mediaType = "VIDEO",
                qualityLabel = "1080p",
                title = "Horizon Chronicle $i",
                status = if (i % 3 == 0) "DOWNLOADING" else "QUEUED",
                progress = i % 100,
                downloadedBytes = i * 1024L * 512L,
                totalBytes = 100L * 1024L * 1024L,
                createdAt = now - i * 1000L,
                updatedAt = now - i * 500L,
                headersJson = headersJson,
                sourceRef = if (i <= 50) "moviebox:series_1:s1:e$i" else "moviebox:series_${i % 10}:s1:e1"
            )
        }
        tasks.forEach { downloadDao.insertTask(it) }

        var mappedSize = 0
        val downloadQueueMs = measureMedianMs(warmup = 2, iterations = 9) {
            val found = downloadDao.findAllActiveOrPausedBySourceRefPrefix("moviebox:series_1:")
            // Simulate 5 progress emissions mapping the full 150-row queue
            repeat(5) {
                mappedSize = tasks.map { it.toDomain() }.size + found.size
            }
        }
        assertTrue(mappedSize > 150)

        // =========================================================================
        // 6. Backend Auth Concurrent 8-Request Burst (simulated 25ms AppCheck IPC)
        // =========================================================================
        val authBurstMs = measureMedianMs(warmup = 1, iterations = 5) {
            val provider = LaterboxBackendAuthProvider(
                appCheckFetcher = { _ ->
                    delay(25L)
                    Result.success("appcheck_token_valid_xyz")
                },
                guestTokenFetcher = { _ -> Result.success(null) },
                isNetworkValidatedOnline = { true },
                isEmulatorHint = { false }
            )
            // Warm first token to establish verifiedAppCheckDevice, then fire 8 concurrent requests
            provider.resolveHeaderPair(false)
            val results = (1..8).map {
                async(Dispatchers.Default) { provider.resolveHeaderPair(false) }
            }.awaitAll()
            assertTrue(results.all { it?.second == "appcheck_token_valid_xyz" })
        }

        // =========================================================================
        // 7. Watch Home End-to-End Load Pipeline (simulated 80ms RTT per network call)
        // =========================================================================
        val baseClient = OkHttpClient()
        val baseRepo = MoviesRepositoryImpl(
            moviesDao = moviesDao,
            internetArchiveProvider = InternetArchiveMoviesProvider(baseClient, "http://127.0.0.1"),
            tvMazeProvider = TvMazeSeriesProvider(baseClient, "http://127.0.0.1"),
            tmdbProvider = TmdbOptionalMoviesProvider(baseClient, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
            fixtureProvider = DevelopmentMoviesFixtureProvider()
        )
        val fakeRepo = TimedBenchmarkMoviesRepository(
            delegate = baseRepo,
            homeItems = (1..24).map { buildSummary(it) },
            simulatedRttMs = 80L
        )
        val watchHomeMs = measureMedianMs(warmup = 1, iterations = 5) {
            val vm = MoviesHomeViewModel(
                moviesRepository = fakeRepo,
                userPreferencesRepository = prefsRepo,
                computeDispatcher = Dispatchers.Default,
                atomicCompositionCeilingMs = 4_000L
            )
            withTimeout(5_000L) {
                vm.uiState.first { !it.isLoading && it.feed != null }
            }
        }

        val totalMs = startupDataStoreMs + watchCompletionMs + mediaResolverMs +
            userUnderstandingMs + downloadQueueMs + authBurstMs + watchHomeMs

        println(
            String.format(
                Locale.US,
                "E2E_BENCHMARK_SUMMARY | startupDataStore=%.2fms | watchCompletion=%.2fms | " +
                    "mediaResolver=%.2fms | userUnderstanding=%.2fms | downloadQueue=%.2fms | " +
                    "authBurst8x=%.2fms | watchHomeLoad=%.2fms | TOTAL=%.2fms",
                startupDataStoreMs,
                watchCompletionMs,
                mediaResolverMs,
                userUnderstandingMs,
                downloadQueueMs,
                authBurstMs,
                watchHomeMs,
                totalMs
            )
        )
    }

    private class TimedBenchmarkMoviesRepository(
        private val delegate: MoviesRepository,
        private val homeItems: List<MovieTitleSummary>,
        private val simulatedRttMs: Long
    ) : MoviesRepository by delegate {
        override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> {
            delay(simulatedRttMs)
            return Result.success(
                MoviesHomeFeed(
                    featuredBanners = homeItems.take(5),
                    sections = listOf(
                        BrowseSection(
                            id = "trending",
                            title = "Trending Now",
                            style = SectionStyle.RAIL,
                            items = homeItems.take(12)
                        ),
                        BrowseSection(
                            id = "popular",
                            title = "Popular Picks",
                            style = SectionStyle.RAIL,
                            items = homeItems.drop(12)
                        )
                    )
                )
            )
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
            delay(simulatedRttMs)
            return Result.success(CataloguePage(items = homeItems.take(pageSize), page = page, hasMore = false))
        }
    }
}
