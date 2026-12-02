package com.laterbox.app.movies

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.HybridRecommendationCoordinator
import com.laterbox.app.intelligence.IntelligenceSignalLogger
import com.laterbox.app.intelligence.LaterboxEiClient
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.intelligence.model.PlaybackProgressState
import com.laterbox.app.movies.data.local.MoviesCacheJsonCodec
import com.laterbox.app.movies.data.local.entity.MovieCacheEntryEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.data.resolver.MediaResolver
import com.laterbox.app.movies.domain.engine.CandidateGenerationInput
import com.laterbox.app.intelligence.SessionIntentTracker
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import com.laterbox.app.movies.domain.engine.ContentUnderstandingEngine
import com.laterbox.app.movies.domain.engine.MoviesDiscoveryEngine
import com.laterbox.app.movies.domain.engine.RecommendationCandidateGenerator
import com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver
import com.laterbox.app.movies.domain.engine.WatchEligibilityState
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.OfflineAvailabilityStatus
import com.laterbox.app.movies.domain.model.OfflineMediaAvailability
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchCompletionAndBywEligibilityTest {

    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var understandingRepo: UserUnderstandingRepository
    private lateinit var signalLogger: IntelligenceSignalLogger
    private lateinit var repo: MoviesRepositoryImpl
    private lateinit var server: MockWebServer
    private var clockMs = 1_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStore = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "byw_elig_test_${System.nanoTime()}.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(context, dataStore)
        runBlocking {
            prefsRepo.clearSignedInAccount()
        }
        server = MockWebServer()
        server.start()
        understandingRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo)
        signalLogger = IntelligenceSignalLogger(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            nowMs = { clockMs }
        )
        val okHttp = OkHttpClient()
        val baseUrl = server.url("/").toString().trimEnd('/')
        repo = MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(okHttp, baseUrl),
            tvMazeProvider = TvMazeSeriesProvider(okHttp, baseUrl),
            tmdbProvider = TmdbOptionalMoviesProvider(okHttp, apiKeyProvider = { "" }, baseUrl = baseUrl),
            nowMs = { clockMs },
            intelligenceSignalLogger = signalLogger,
            userUnderstandingRepository = understandingRepo,
            intelligenceDao = db.intelligenceDao()
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    private suspend fun cacheSeriesDetails(
        summary: MovieTitleSummary,
        seasons: List<SeasonSummary>
    ) {
        val details = MediaDetails(
            summary = summary,
            fullDescription = "Test description for ${summary.title}",
            seasons = seasons
        )
        val json = MoviesCacheJsonCodec.encodeDetails(details)
        db.moviesDao().upsertCacheEntry(
            MovieCacheEntryEntity(
                cacheKey = "details:${summary.providerId}:${summary.id}",
                providerId = summary.providerId,
                payloadJson = json,
                updatedAt = clockMs,
                expiresAt = clockMs + 3_600_000L
            )
        )
    }

    @Test
    fun movies_enforcePartialVsCompletedVsScrubBlockedVsRewindAndUnwatchedPreservesTimestamps() = runBlocking {
        val arrival = MovieTitleSummary(
            id = "m_arrival",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Arrival",
            genres = listOf("Sci-Fi", "Drama"),
            summary = "A linguist communicates with alien visitors to prevent war.",
            durationMinutes = 116,
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val recCandidate = MovieTitleSummary(
            id = "m_contact",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Contact",
            genres = listOf("Sci-Fi", "Drama"),
            summary = "An astronomer decodes an alien signal from deep space.",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )

        // 1. Brief open (<5%) -> NOT completed, NOT BYW eligible
        repo.saveWatchProgressDetailed(
            item = arrival,
            positionMs = 20_000L,
            durationMs = 6_000_000L,
            cumulativeWatchedDeltaMs = 15_000L,
            isGenuineTick = true
        )
        assertFalse(repo.observeTitleCompleted("moviebox", "m_arrival").first())
        assertTrue(repo.getEligibleCompletedTitleKeys().isEmpty())

        // 2. Partial in-progress (45%) -> STARTED_IN_PROGRESS, NOT BYW eligible
        clockMs += 10_000L
        repo.saveWatchProgressDetailed(
            item = arrival,
            positionMs = 2_700_000L,
            durationMs = 6_000_000L,
            cumulativeWatchedDeltaMs = 45_000L,
            isGenuineTick = true
        )
        assertFalse(repo.observeTitleCompleted("moviebox", "m_arrival").first())
        assertTrue(repo.getEligibleCompletedTitleKeys().isEmpty())
        val partialHistory = repo.observeMovieWatchHistory(20).first()
        assertEquals(WatchEligibilityState.STARTED_IN_PROGRESS, WatchCompletionEligibilityResolver.classifyHistoryItemState(partialHistory.single()))
        assertTrue(
            MoviesDiscoveryEngine.buildBecauseYouWatchedGroups(
                watchHistory = partialHistory,
                watchlist = listOf(arrival),
                candidatePool = listOf(arrival, recCandidate),
                completedKeysOverride = repo.getEligibleCompletedTitleKeys()
            ).isEmpty()
        )

        // 3. Scrub jump forward (isGenuineTick = false) to end -> blocked, NOT completed!
        clockMs += 10_000L
        repo.saveWatchProgressDetailed(
            item = arrival,
            positionMs = 5_980_000L,
            durationMs = 6_000_000L,
            isPlaybackEnded = true,
            isGenuineTick = false
        )
        assertFalse(repo.observeTitleCompleted("moviebox", "m_arrival").first())
        assertTrue(repo.getEligibleCompletedTitleKeys().isEmpty())

        // 4. Genuine playback completion -> COMPLETED_BY_PLAYBACK & BYW eligible
        clockMs += 10_000L
        repo.saveWatchProgressDetailed(
            item = arrival,
            positionMs = 5_900_000L,
            durationMs = 6_000_000L,
            cumulativeWatchedDeltaMs = 60_000L,
            isGenuineTick = true
        )
        clockMs += 10_000L
        repo.saveWatchProgressDetailed(
            item = arrival,
            positionMs = 6_000_000L,
            durationMs = 6_000_000L,
            cumulativeWatchedDeltaMs = 20_000L,
            isPlaybackEnded = true,
            isGenuineTick = true
        )
        assertTrue(repo.observeTitleCompleted("moviebox", "m_arrival").first())
        val completedKeys = repo.getEligibleCompletedTitleKeys()
        assertTrue("moviebox:m_arrival" in completedKeys)
        val bywCompleted = MoviesDiscoveryEngine.buildBecauseYouWatchedGroups(
            watchHistory = repo.observeMovieWatchHistory(20).first(),
            watchlist = listOf(arrival),
            candidatePool = listOf(arrival, recCandidate),
            completedKeysOverride = completedKeys
        )
        assertEquals(1, bywCompleted.size)
        assertEquals("m_contact", bywCompleted.single().items.single().id)

        // 5. Sticky rewind bug fixed: genuine rewind to 25% clears active completion & BYW eligibility
        clockMs += 10_000L
        repo.saveWatchProgressDetailed(
            item = arrival,
            positionMs = 1_500_000L,
            durationMs = 6_000_000L,
            cumulativeWatchedDeltaMs = 15_000L,
            isGenuineTick = true
        )
        assertFalse(repo.observeTitleCompleted("moviebox", "m_arrival").first())
        assertTrue(repo.getEligibleCompletedTitleKeys().isEmpty())

        // 6. Explicit Mark as watched -> EXPLICITLY_MARKED_WATCHED & BYW eligible
        clockMs += 10_000L
        repo.markWatched(arrival, durationMs = 6_000_000L, isRewatch = true)
        assertTrue(repo.observeTitleCompleted("moviebox", "m_arrival").first())
        val afterMark = db.moviesDao().getWatchHistorySnapshot(10).single { it.titleId == "m_arrival" }
        assertEquals(PlaybackProgressState.EXPLICITLY_WATCHED.name, afterMark.progressState)
        assertEquals(1, afterMark.rewatchCount)
        val savedLastWatchedAt = afterMark.lastWatchedAt

        // 7. Mark Unwatched clears completion eligibility & BYW while preserving lastWatchedAt + rewatchCount
        clockMs += 10_000L
        repo.markUnwatched("moviebox", "m_arrival")
        assertFalse(repo.observeTitleCompleted("moviebox", "m_arrival").first())
        assertTrue(repo.getEligibleCompletedTitleKeys().isEmpty())
        val afterUnwatch = db.moviesDao().getWatchHistorySnapshot(10).single { it.titleId == "m_arrival" }
        assertFalse(afterUnwatch.isCompleted)
        assertNull(afterUnwatch.completedAt)
        assertEquals(PlaybackProgressState.NOT_STARTED.name, afterUnwatch.progressState)
        assertEquals(1, afterUnwatch.rewatchCount)
        assertEquals(savedLastWatchedAt, afterUnwatch.lastWatchedAt)
    }

    @Test
    fun series_oneEpisodeUnknownSeasonsNullRowsAndNewEpisodes_enforceStrictSeriesCompletion() = runBlocking {
        val series = MovieTitleSummary(
            id = "s_severance",
            providerId = "moviebox",
            kind = MediaKind.TV_SERIES,
            title = "Severance",
            genres = listOf("Sci-Fi", "Thriller"),
            summary = "Employees undergo surgical memory separation between work and home.",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val recSeries = MovieTitleSummary(
            id = "s_silo",
            providerId = "moviebox",
            kind = MediaKind.TV_SERIES,
            title = "Silo",
            genres = listOf("Sci-Fi", "Thriller"),
            summary = "Survivors live in a giant underground silo bound by mysterious rules.",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )

        // Start with 2-episode Season 1 cached
        cacheSeriesDetails(series, listOf(SeasonSummary(seasonNumber = 1, episodeCount = 2, availableEpisodes = listOf(1, 2))))

        // Null-season (0:0) series call must NOT insert a 0:0 completed row
        repo.markWatched(series, durationMs = 2_700_000L)
        assertTrue(db.moviesDao().getWatchHistorySnapshot(10).isEmpty())

        // Even if a legacy null-season (0:0) row existed in DB, resolver rejects it
        db.moviesDao().upsertWatchHistory(
            MovieWatchHistoryEntity(
                historyKey = "moviebox:s_legacy:0:0",
                compositeId = "moviebox:s_legacy",
                providerId = "moviebox",
                titleId = "s_legacy",
                kind = MediaKind.TV_SERIES.wireValue,
                title = "Legacy Show",
                episodeLabel = null,
                seasonNumber = null,
                episodeNumber = null,
                posterUrl = null,
                positionMs = 1_000L,
                durationMs = 1_000L,
                lastWatchedAt = clockMs,
                isCompleted = true,
                completedAt = clockMs,
                progressState = PlaybackProgressState.PLAYBACK_COMPLETED.name
            )
        )
        assertFalse("moviebox:s_legacy" in repo.getEligibleCompletedTitleKeys())

        // Complete ONLY S1E1 genuinely -> series NOT completed, NO WATCH_COMPLETED emitted on title
        clockMs += 5_000L
        repo.saveWatchProgressDetailed(
            item = series,
            positionMs = 2_700_000L,
            durationMs = 2_700_000L,
            seasonNumber = 1,
            episodeNumber = 1,
            episodeLabel = "S1 · E1",
            isPlaybackEnded = true,
            cumulativeWatchedDeltaMs = 60_000L,
            isGenuineTick = true
        )
        assertFalse(repo.observeTitleCompleted("moviebox", "s_severance").first())
        assertFalse("moviebox:s_severance" in repo.getEligibleCompletedTitleKeys())

        val signalsAfterOneEp = db.intelligenceDao().getRecentSignalsSnapshot(50)
        assertTrue(signalsAfterOneEp.any { it.signalType == "EPISODE_COMPLETED" })
        assertFalse(signalsAfterOneEp.any { it.signalType == "WATCH_COMPLETED" })

        // Candidate generator must NOT treat 1-episode series as completed-to-skip
        val candGen = RecommendationCandidateGenerator(ContentUnderstandingEngine(), SessionIntentTracker())
        val epHistory = repo.observeEpisodeWatchHistory(20).first()
        val cands = candGen.generate(
            CandidateGenerationInput(
                catalogTitles = listOf(series, recSeries),
                preferenceLayer = UserPreferenceLayer(),
                watchHistory = epHistory,
                recentlyCompletedKeys = repo.getEligibleCompletedTitleKeys()
            )
        )
        assertTrue(cands.any { it.item.id == "s_severance" })

        // Complete S1E2 -> NOW all 2 known episodes complete -> observeTitleCompleted == true, SERIES_COMPLETED + WATCH_COMPLETED emitted
        clockMs += 5_000L
        repo.saveWatchProgressDetailed(
            item = series,
            positionMs = 2_700_000L,
            durationMs = 2_700_000L,
            seasonNumber = 1,
            episodeNumber = 2,
            episodeLabel = "S1 · E2",
            isPlaybackEnded = true,
            cumulativeWatchedDeltaMs = 60_000L,
            isGenuineTick = true
        )
        assertTrue(repo.observeTitleCompleted("moviebox", "s_severance").first())
        assertTrue("moviebox:s_severance" in repo.getEligibleCompletedTitleKeys())
        val signalsAfterAllEps = db.intelligenceDao().getRecentSignalsSnapshot(50)
        assertTrue(signalsAfterAllEps.any { it.signalType == "SERIES_COMPLETED" })
        assertTrue(signalsAfterAllEps.any { it.signalType == "WATCH_COMPLETED" })

        // Failed season fetch / unknown season count -> NEVER grants completion
        cacheSeriesDetails(series, listOf(SeasonSummary(seasonNumber = 1, episodeCount = 2, availableEpisodes = listOf(1, 2)), SeasonSummary(seasonNumber = 2, episodeCount = 0)))
        assertFalse(repo.observeTitleCompleted("moviebox", "s_severance").first())
        assertFalse("moviebox:s_severance" in repo.getEligibleCompletedTitleKeys())

        // Newly discovered episodes (S2 has 2 new episodes) -> re-evaluates to incomplete
        cacheSeriesDetails(series, listOf(
            SeasonSummary(seasonNumber = 1, episodeCount = 2, availableEpisodes = listOf(1, 2)),
            SeasonSummary(seasonNumber = 2, episodeCount = 2, availableEpisodes = listOf(1, 2))
        ))
        assertFalse(repo.observeTitleCompleted("moviebox", "s_severance").first())
        assertFalse("moviebox:s_severance" in repo.getEligibleCompletedTitleKeys())
    }

    @Test
    fun hybridCoordinator_stripsCloudBywRails_whenOnlyPartialOrSingleEpisodeWatched() = runBlocking {
        val baseUrl = server.url("").toString().trimEnd('/')
        val eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "tok" }
        )
        val coordinator = HybridRecommendationCoordinator(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            eiClient = eiClient,
            moviesDao = db.moviesDao(),
            nowMs = { clockMs }
        )

        val series = MovieTitleSummary("s_1", "moviebox", MediaKind.TV_SERIES, "Severance", genres = listOf("Sci-Fi"))
        val rec = MovieTitleSummary("s_2", "moviebox", MediaKind.TV_SERIES, "Dark", genres = listOf("Sci-Fi"))
        cacheSeriesDetails(series, listOf(SeasonSummary(seasonNumber = 1, episodeCount = 8, availableEpisodes = (1..8).toList())))

        // Watch only 1 of 8 episodes
        repo.saveWatchProgressDetailed(
            item = series,
            positionMs = 2_700_000L,
            durationMs = 2_700_000L,
            seasonNumber = 1,
            episodeNumber = 1,
            isPlaybackEnded = true,
            cumulativeWatchedDeltaMs = 60_000L,
            isGenuineTick = true
        )

        // Cloud wrongly sends a because_you_enjoyed rail anchored on incomplete s_1
        val v3Body = JSONObject().apply {
            put("schemaVersion", 3)
            put("composition", JSONObject().apply {
                put("snapshotId", "snap_byw_block")
                put("personalized", true)
                put("consentActive", true)
                put("rails", JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", "byw_s1")
                        put("title", "Because You Watched Severance")
                        put("strategy", "because_you_enjoyed")
                        put("anchorMediaKey", "moviebox:s_1")
                        put("items", JSONArray().put(JSONObject().apply {
                            put("mediaKey", "moviebox:s_2")
                            put("providerId", "moviebox")
                            put("providerItemId", "s_2")
                            put("title", "Dark")
                            put("kind", "tv_series")
                        }))
                    })
                    put(JSONObject().apply {
                        put("id", "picked_main")
                        put("title", "Picked For You")
                        put("strategy", "picked_for_you")
                        put("items", JSONArray().put(JSONObject().apply {
                            put("mediaKey", "moviebox:s_2")
                            put("providerId", "moviebox")
                            put("providerItemId", "s_2")
                            put("title", "Dark")
                            put("kind", "tv_series")
                        }))
                    })
                })
            })
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody(v3Body.toString()))

        val history = repo.observeEpisodeWatchHistory(20).first()
        val overlay = coordinator.fetchHybridOverlay(
            candidatePool = listOf(series, rec),
            watchHistory = history,
            watchlist = emptyList(),
            hiddenMediaKeys = emptySet(),
            sessionExposureCounts = emptyMap()
        )
        assertNotNull(overlay)
        assertTrue(overlay!!.becauseYouWatchedGroups.isEmpty())
        assertEquals(1, overlay.pickedForYou.size)

        val recorded = server.takeRequest()
        val reqBody = JSONObject(recorded.body.readUtf8())
        assertEquals(0, reqBody.getJSONArray("completedKeys").length())
    }

    @Test
    fun seriesMutePropagatesAcrossProviderAliases_andOfflineLabelsUseDownloaded() = runBlocking {
        val resolver = MediaResolver(db.moviesDao(), nowMs = { clockMs })
        val mbShow = MovieTitleSummary("mb_10", "moviebox", MediaKind.TV_SERIES, "Andor", imdbId = "tt9253284")
        val tmShow = MovieTitleSummary("tm_99", "tvmaze", MediaKind.TV_SERIES, "Andor", imdbId = "tt9253284")
        val r1 = resolver.resolveOrRegister(mbShow)
        val r2 = resolver.resolveOrRegister(tmShow)
        assertEquals(r1.canonicalId, r2.canonicalId)

        repo.setSeriesRemindersMuted("moviebox", "mb_10", muted = true)
        assertTrue(repo.getSeriesPreferences("moviebox", "mb_10")?.remindersMuted == true)
        assertTrue(repo.getSeriesPreferences("tvmaze", "tm_99")?.remindersMuted == true)

        repo.setSeriesRemindersMutedWithSignalPolicy("tvmaze", "tm_99", muted = false, recordSignal = false)
        assertFalse(repo.getSeriesPreferences("moviebox", "mb_10")?.remindersMuted == true)

        assertEquals("Downloaded", OfflineMediaAvailability.READY_LABEL)
        assertEquals(
            "3/8 downloaded",
            OfflineMediaAvailability(OfflineAvailabilityStatus.SERIES_PARTIAL, readyEpisodeCount = 3, totalEpisodeCount = 8).badgeText()
        )
    }

    @Test
    fun observeCompletedTitleKeys_reactsToMarkWatchedAndMarkUnwatched() = runBlocking {
        val movie = MovieTitleSummary("m_sync", "moviebox", MediaKind.MOVIE, "Arrival")
        assertFalse(movie.compositeId in repo.observeCompletedTitleKeys().first())

        repo.markWatched(movie, durationMs = 6_000_000L)
        val afterMark = repo.observeCompletedTitleKeys().first()
        assertTrue(movie.compositeId in afterMark || movie.stableMediaKey in afterMark)

        repo.markUnwatched(movie.providerId, movie.id)
        val afterUnmark = repo.observeCompletedTitleKeys().first()
        assertFalse(movie.compositeId in afterUnmark)
        assertFalse(movie.stableMediaKey in afterUnmark)
    }
}
