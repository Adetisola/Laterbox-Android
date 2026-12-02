package com.laterbox.app.intelligence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.IntelligenceSignalEntity
import com.laterbox.app.data.local.entity.IntelligenceSurfaceScope
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.model.ExperienceSignalType
import com.laterbox.app.intelligence.model.HomepageSectionType
import com.laterbox.app.movies.domain.engine.HomepageComposer
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.SearchSuggestion
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EiV3RegressionCorrectionsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var understandingRepo: UserUnderstandingRepository
    private lateinit var server: MockWebServer
    private lateinit var eiClient: LaterboxEiClient

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dataStore = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "ei_v3_reg_${System.nanoTime()}.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(context, dataStore)
        runBlocking {
            prefsRepo.clearSignedInAccount()
            prefsRepo.setUserName("")
            prefsRepo.setAssistantPersonalContextEnabled(false)
        }
        understandingRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo, db.moviesDao(), db.savedLinkDao())
        server = MockWebServer()
        server.start()
        val baseUrl = server.url("").toString().trimEnd('/')
        eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "appcheck-test" },
            extraHeadersProvider = { mapOf("X-Laterbox-Install-Id" to "inst-reg-v3") }
        )
    }

    @After
    fun tearDown() {
        runBlocking {
            prefsRepo.clearSignedInAccount()
        }
        server.shutdown()
        db.close()
    }

    @Test
    fun consentOptOut_stripsSearchQueriesAndPreviousQuery_andReconcilesFailClosedOnErrors() = runBlocking {
        val logger = IntelligenceSignalLogger(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            nowMs = { 100_000L }
        )
        prefsRepo.setCloudPersonalizationConsent(enabled = false, explicitlySet = true)
        logger.logSearch(
            surfaceScope = IntelligenceSurfaceScope.MOVIES,
            query = "secret private query",
            entryPoint = "movies_search",
            previousQuery = "earlier private query"
        )
        assertTrue(db.intelligenceDao().getPendingSignalsForSyncByScope("guest", limit = 10).isEmpty())
        val stored = db.intelligenceDao().getRecentSignalsSnapshot(limit = 10).single()
        assertEquals("LOCAL_ONLY", stored.syncState)
        assertFalse(stored.metadataJson.contains("secret private query"))
        assertFalse(stored.metadataJson.contains("earlier private query"))
        assertEquals("search:sanitized:optout", stored.targetKey)

        val payload = EiV3EventPayload.fromEntity(stored, "inst-reg-v3", includeSearchQueries = false)
        assertNull(payload.searchQuery)
        assertFalse(payload.metadata.containsKey("searchQuery"))
        assertFalse(payload.metadata.containsKey("previousQuery"))

        // Fail-closed DataStore error path: consent defaults to false when reading preferences fails
        val brokenStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IllegalStateException("corrupt datastore") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw IllegalStateException("corrupt datastore")
        }
        val brokenPrefsRepo = UserPreferencesRepository(context, brokenStore)
        val brokenLogger = IntelligenceSignalLogger(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = brokenPrefsRepo,
            nowMs = { 200_000L }
        )
        brokenLogger.logSearch(
            surfaceScope = IntelligenceSurfaceScope.MOVIES,
            query = "fail closed query",
            entryPoint = "movies_search",
            previousQuery = "fail closed prev"
        )
        val afterBroken = db.intelligenceDao().getPendingSignalsForSyncByScope("guest", limit = 10)
        assertTrue(afterBroken.none { it.metadataJson.contains("fail closed query") })
    }

    @Test
    fun playbackAudioSubtitleDubTelemetry_populatesMetadataAndPreservesOriginalLanguageSeparation() = runBlocking {
        val logger = IntelligenceSignalLogger(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            nowMs = { 50_000L }
        )
        val anime = MovieTitleSummary(
            id = "m_anime_1",
            providerId = "moviebox",
            kind = MediaKind.TV_SERIES,
            title = "Attack on Titan",
            genres = listOf("Animation", "Action"),
            language = "Japanese"
        )
        logger.logPlaybackStarted(
            item = anime,
            audioTrackLanguage = "English",
            subtitleLanguage = "en",
            isDub = true,
            seasonNumber = 4,
            episodeNumber = 1
        )
        logger.logPlaybackMilestoneLocal(
            summary = anime,
            signalType = ExperienceSignalType.PLAYBACK_RESUMED,
            positionMs = 120_000L,
            durationMs = 1_400_000L,
            seasonNumber = 4,
            episodeNumber = 1,
            audioTrackLanguage = "ja",
            subtitleLanguage = "es",
            isDub = false
        )
        val pending = db.intelligenceDao().getPendingSignalsForSyncByScope("guest", limit = 10)
        assertEquals(2, pending.size)
        val startEvent = pending.first { it.signalType == IntelligenceSignalLogger.SIGNAL_PLAYBACK_START }
        val startPayload = EiV3EventPayload.fromEntity(startEvent, "inst-reg-v3", includeSearchQueries = true)
        assertEquals("English", startPayload.metadata["audioTrackLanguage"])
        assertEquals("en", startPayload.metadata["subtitleLanguage"])
        assertEquals(true, startPayload.metadata["isDub"])
        assertFalse(startPayload.metadata.containsKey("originalLanguage"))

        val switchEvent = pending.first { it.signalType == ExperienceSignalType.PLAYBACK_RESUMED.wireName }
        val switchPayload = EiV3EventPayload.fromEntity(switchEvent, "inst-reg-v3", includeSearchQueries = true)
        assertEquals("ja", switchPayload.metadata["audioTrackLanguage"])
        assertEquals("es", switchPayload.metadata["subtitleLanguage"])
        assertEquals(false, switchPayload.metadata["isDub"])
        assertEquals("Japanese", switchPayload.metadata["originalLanguage"])
    }

    @Test
    fun syncCoordinator_isolatesScopes_reconcilesConsentWithdrawal_andPropagatesAccountDeleteFailure() = runBlocking {
        val syncCoordinator = EiSyncCoordinator(
            database = db,
            userPreferencesRepository = prefsRepo,
            userUnderstandingRepository = understandingRepo,
            eiClient = eiClient,
            nowMs = { 500_000L }
        )

        // Seed signals across two scopes
        db.intelligenceDao().insertSignal(
            IntelligenceSignalEntity(
                signalType = "TITLE_LIKE",
                accountScope = "guest",
                surfaceScope = "MOVIES",
                targetKey = "moviebox:g1",
                topicsCsv = "genre:thriller",
                isMediaCue = true,
                strength = 1.0,
                createdAtMs = 100L
            )
        )
        db.intelligenceDao().insertSignal(
            IntelligenceSignalEntity(
                signalType = "TITLE_LIKE",
                accountScope = "uid:userA",
                surfaceScope = "MOVIES",
                targetKey = "moviebox:u1",
                topicsCsv = "genre:drama",
                isMediaCue = true,
                strength = 1.0,
                createdAtMs = 101L
            )
        )

        // Only active guest scope should be queried/synced; uid:userA stays isolated
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"consentActive":true,"acceptedIds":[],"deduplicatedIds":[],"acceptedCount":1,"deduplicatedCount":0,"rejectedEvents":[]}"""
            )
        )
        val syncRes = syncCoordinator.syncPendingSignalsNow()
        assertTrue(syncRes.isSuccess)
        assertEquals(1, syncRes.getOrNull())
        val guestRemaining = db.intelligenceDao().getPendingSignalsForSyncByScope("guest", 10)
        assertTrue(guestRemaining.isEmpty())
        val userARemaining = db.intelligenceDao().getPendingSignalsForSyncByScope("uid:userA", 10)
        assertTrue(userARemaining.isEmpty())
        val isolatedUserA = db.intelligenceDao().getRecentSignalsSnapshot(10).firstOrNull { it.accountScope == "uid:userA" }
        assertNotNull(isolatedUserA)
        assertEquals("LOCAL_ONLY", isolatedUserA!!.syncState)
        val ingestBody = server.takeRequest().body.readUtf8()
        assertTrue(ingestBody.contains("moviebox:g1"))
        assertFalse(ingestBody.contains("moviebox:u1"))

        // Explicit consent withdrawal offline followed by online sync must reconcile server consent
        prefsRepo.setCloudPersonalizationConsent(enabled = false, explicitlySet = true)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"scopeKey":"guest","consent":{"cloudPersonalizationConsent":false}}"""))
        val reconcileRes = syncCoordinator.syncPendingSignalsNow()
        assertTrue(reconcileRes.isSuccess)
        val consentReq = server.takeRequest()
        assertEquals("/ei/v3/consent", consentReq.path)
        assertFalse(JSONObject(consentReq.body.readUtf8()).getBoolean("cloudPersonalizationConsent"))

        // deleteAccountData must NOT silently succeed on HTTP 500
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"detail":"server error"}"""))
        val deleteFailure = eiClient.deleteAccountData()
        assertTrue(deleteFailure.isFailure)
        val failedDelReq = server.takeRequest()
        assertEquals("/ei/v3/account/data", failedDelReq.path)
    }

    @Test
    fun hybridCoordinator_batchResolvesUnhydratedCloudItems_filtersUnavailable_andComposeFromCloudOmitsEmptyRails() = runBlocking {
        val coordinator = HybridRecommendationCoordinator(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            eiClient = eiClient,
            nowMs = { 800_000L },
            moviesDao = db.moviesDao()
        )
        val composeJson = JSONObject().apply {
            put("schemaVersion", 3)
            put("servedFromCache", false)
            put("composition", JSONObject().apply {
                put("schemaVersion", 3)
                put("snapshotId", "snap-resolve-1")
                put("generatedAtMs", 800_000L)
                put("personalized", true)
                put("rails", JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", "picked_for_you")
                        put("title", "Picked For You")
                        put("strategy", "picked_for_you")
                        put("priority", 10)
                        put("items", JSONArray().apply {
                            put(JSONObject().apply {
                                put("mediaKey", "imdb:tt1001")
                                put("titleId", "tt1001")
                                put("kind", "movie")
                                put("title", "")
                                put("available", true)
                            })
                            put(JSONObject().apply {
                                put("mediaKey", "imdb:tt_unavail")
                                put("titleId", "tt_unavail")
                                put("kind", "movie")
                                put("title", "Unavailable Film")
                                put("available", false)
                            })
                        })
                    })
                    put(JSONObject().apply {
                        put("id", "continue_watching")
                        put("title", "Continue Watching")
                        put("strategy", "continue_watching")
                        put("priority", 1)
                        put("items", JSONArray())
                    })
                    put(JSONObject().apply {
                        put("id", "catalogue_popular")
                        put("title", "Top Rated")
                        put("strategy", "catalogue_popular")
                        put("priority", 50)
                        put("items", JSONArray())
                    })
                })
            })
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody(composeJson.toString()))
        val resolveJson = JSONObject().apply {
            put("items", JSONObject().apply {
                put("imdb:tt1001", JSONObject().apply {
                    put("mediaKey", "imdb:tt1001")
                    put("titleId", "subject_1001")
                    put("providerId", "moviebox")
                    put("canonicalId", "imdb:tt1001")
                    put("kind", "movie")
                    put("title", "Memories of Murder")
                    put("posterUrl", "https://cdn.example/memories.jpg")
                    put("genres", JSONArray(listOf("Crime", "Drama")))
                    put("available", true)
                })
            })
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody(resolveJson.toString()))

        val overlay = coordinator.fetchHybridOverlay(
            candidatePool = emptyList(),
            watchHistory = emptyList(),
            watchlist = emptyList(),
            hiddenMediaKeys = emptySet(),
            sessionExposureCounts = emptyMap()
        )
        assertNotNull(overlay)
        assertEquals(1, overlay!!.pickedForYou.size)
        assertEquals("Memories of Murder", overlay.pickedForYou.single().item.title)
        assertEquals("subject_1001", overlay.pickedForYou.single().item.id)

        val composeReq = server.takeRequest()
        assertEquals("/ei/v3/compose", composeReq.path)
        val resolveReq = server.takeRequest()
        assertEquals("/ei/v3/catalog/resolve", resolveReq.path)
        assertTrue(resolveReq.body.readUtf8().contains("imdb:tt1001"))

        val plan = HomepageComposer.composeFromCloud(
            composition = overlay.v3Composition!!,
            heroVisible = true,
            hasContinueWatching = false,
            hasWatchlist = false,
            hasRecentlyAdded = false,
            hasTopRated = true
        )
        assertFalse(plan.sections.any { it.type == HomepageSectionType.CONTINUE_WATCHING })
        assertTrue(plan.sections.any { it.type == HomepageSectionType.TOP_RATED })
        assertTrue(plan.sections.any { it.type == HomepageSectionType.PICKED_FOR_YOU })
    }

    @Test
    fun moviesHomeViewModel_preservesStaleFeedOffline_recordsClickFeedback_andHandlesOptOut() = runBlocking {
        val sampleMovie = MovieTitleSummary(
            id = "m_reg_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "In the Mood for Love",
            genres = listOf("Drama", "Romance")
        )
        var failHome = false
        val fakeRepo = object : MoviesRepository {
            override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> =
                if (failHome) {
                    Result.failure(RuntimeException("Offline"))
                } else {
                    Result.success(
                        MoviesHomeFeed(
                            featuredBanners = listOf(sampleMovie),
                            sections = listOf(BrowseSection("sec_1", "Trending", null, SectionStyle.RAIL, listOf(sampleMovie)))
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
            ): Result<CataloguePage> = Result.success(
                CataloguePage(items = listOf(sampleMovie), page = page, pageSize = pageSize, totalCount = 1, hasMore = false)
            )

            override suspend fun getGenres(): Result<List<String>> = Result.success(listOf("All", "Drama", "Romance"))
            override suspend fun search(query: String, kind: MediaKind?, page: Int, pageSize: Int): Result<CataloguePage> =
                Result.success(CataloguePage(listOf(sampleMovie), page, pageSize, 1, false))
            override suspend fun getSuggestions(query: String, limit: Int): Result<List<SearchSuggestion>> = Result.success(emptyList())
            override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> =
                Result.success(MediaDetails(summary = sampleMovie, fullDescription = ""))
            override suspend fun getSeasons(providerId: String, seriesId: String): Result<List<SeasonSummary>> = Result.success(emptyList())
            override suspend fun getEpisodes(providerId: String, seriesId: String, seasonNumber: Int): Result<List<EpisodeItem>> = Result.success(emptyList())
            override suspend fun resolvePlayback(providerId: String, titleId: String, seasonNumber: Int?, episodeNumber: Int?): Result<PlaybackResolution> =
                Result.success(PlaybackResolution.Unavailable(sampleMovie.title, "none", "moviebox"))
            override suspend fun getSubtitles(providerId: String, titleId: String, seasonNumber: Int?, episodeNumber: Int?): Result<List<SubtitleTrack>> =
                Result.success(emptyList())
            override fun observeWatchlist(): Flow<List<MovieTitleSummary>> = emptyFlow()
            override fun observeIsInWatchlist(compositeId: String): Flow<Boolean> = flowOf(false)
            override suspend fun toggleWatchlist(item: MovieTitleSummary): Boolean = false
            override fun observeContinueWatching(limit: Int): Flow<List<WatchHistoryItem>> = emptyFlow()
            override suspend fun saveWatchProgress(item: MovieTitleSummary, positionMs: Long, durationMs: Long, seasonNumber: Int?, episodeNumber: Int?, episodeLabel: String?) = Unit
            override suspend fun getSavedPositionMs(providerId: String, titleId: String, seasonNumber: Int?, episodeNumber: Int?): Long = 0L
            override fun observeRecentSearches(limit: Int): Flow<List<String>> = emptyFlow()
            override suspend fun recordSearchQuery(query: String) = Unit
            override suspend fun clearSearchHistory() = Unit
        }
        val coordinator = EiSyncCoordinator(
            database = db,
            userPreferencesRepository = prefsRepo,
            userUnderstandingRepository = understandingRepo,
            eiClient = eiClient,
            nowMs = { 900_000L }
        )
        val hybrid = HybridRecommendationCoordinator(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            eiClient = eiClient,
            nowMs = { 900_000L },
            moviesDao = db.moviesDao()
        )
        val composeResponseBody = JSONObject().apply {
            put("schemaVersion", 3)
            put("servedFromCache", false)
            put("composition", JSONObject().apply {
                put("schemaVersion", 3)
                put("snapshotId", "snap-vm-1")
                put("generatedAtMs", 900_000L)
                put("personalized", true)
                put("rails", JSONArray().put(JSONObject().apply {
                    put("id", "picked_for_you")
                    put("title", "Picked For You")
                    put("strategy", "picked_for_you")
                    put("priority", 10)
                    put("recommendationId", "rec-vm-1")
                    put("items", JSONArray().put(JSONObject().apply {
                        put("mediaKey", sampleMovie.stableMediaKey)
                        put("titleId", sampleMovie.id)
                        put("kind", "movie")
                        put("title", sampleMovie.title)
                        put("posterUrl", "https://cdn.example/itmf.jpg")
                        put("detailPath", "/detail/itmf")
                    }))
                }))
            })
        }.toString()
        val seenPaths = java.util.concurrent.CopyOnWriteArrayList<String>()
        val recordedFeedbackBodies = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val path = request.path ?: ""
                seenPaths.add(path)
                return when {
                    path.startsWith("/ei/v3/compose") -> MockResponse().setResponseCode(200).setBody(composeResponseBody)
                    path.startsWith("/ei/v3/feedback") -> {
                        recordedFeedbackBodies.add(request.body.readUtf8())
                        MockResponse().setResponseCode(200).setBody("""{"scopeKey":"guest","acceptedCount":1,"deduplicatedCount":0}""")
                    }
                    path.startsWith("/ei/v3/consent") ->
                        MockResponse().setResponseCode(200).setBody("""{"scopeKey":"guest","consent":{"cloudPersonalizationConsent":false}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val vm = MoviesHomeViewModel(
            moviesRepository = fakeRepo,
            userPreferencesRepository = prefsRepo,
            computeDispatcher = Dispatchers.Unconfined,
            userUnderstandingRepository = understandingRepo,
            hybridRecommendationCoordinator = hybrid,
            eiSyncCoordinator = coordinator
        )
        val initialFeedState = kotlinx.coroutines.withTimeout(5_000L) {
            vm.uiState.first { it.feed != null && !it.isLoading }
        }
        assertNotNull(initialFeedState.feed)
        vm.refresh()
        val loadedState = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
            vm.uiState.first { it.feed != null && it.activeV3Composition != null && !it.isRefreshing }
        } ?: error(
            "Timed out waiting for feed+v3Comp: feed=${vm.uiState.value.feed != null}, " +
                "v3=${vm.uiState.value.activeV3Composition}, loading=${vm.uiState.value.isLoading}, " +
                "consent=${vm.uiState.value.cloudPersonalizationConsent}, seenPaths=$seenPaths, " +
                "picked=${vm.uiState.value.personalizedForYouRail.size}, " +
                "cachedV3=${db.intelligenceDao().getCachedRecommendation("v3_home:guest")?.profileVersion}"
        )
        assertNotNull(loadedState.feed)
        assertEquals("snap-vm-1", loadedState.activeV3Composition?.snapshotId)

        // Feedback click sends POST /ei/v3/feedback
        vm.recordRecommendationClickFeedback(sampleMovie, railId = "picked_for_you", action = "open")
        kotlinx.coroutines.withTimeout(5_000L) {
            while (recordedFeedbackBodies.isEmpty()) {
                mainDispatcherRule.testDispatcher.scheduler.advanceTimeBy(250L)
                mainDispatcherRule.testDispatcher.scheduler.runCurrent()
                kotlinx.coroutines.delay(20L)
            }
        }
        assertTrue(recordedFeedbackBodies.any { it.contains("rec-vm-1") })

        // Offline refresh must preserve stale feed instead of blanking UI
        failHome = true
        vm.refresh()
        val offlineState = kotlinx.coroutines.withTimeout(5_000L) {
            vm.uiState.first { !it.isRefreshing && it.errorMessage == "Offline" }
        }
        assertNotNull(offlineState.feed)
        assertEquals("Offline", offlineState.errorMessage)

        // Opt-out routes through EiSyncCoordinator and clears active V3 composition + consent
        vm.optOutCloudPersonalization()
        val optedOutState = kotlinx.coroutines.withTimeout(5_000L) {
            vm.uiState.first { !it.cloudPersonalizationConsent && it.activeV3Composition == null }
        }
        assertFalse(optedOutState.cloudPersonalizationConsent)
        assertNull(optedOutState.activeV3Composition)
        assertFalse(prefsRepo.userPreferencesFlow.first().cloudPersonalizationConsent)
    }
}
