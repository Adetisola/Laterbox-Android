package com.laterbox.app.intelligence

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HybridRecommendationsAndMediaProfileTest {

    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStore = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "hybrid_rec_test_${System.nanoTime()}.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(context, dataStore)
        runBlocking {
            prefsRepo.clearSignedInAccount()
            prefsRepo.setUserName("")
            prefsRepo.setAssistantPersonalContextEnabled(false)
        }
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runBlocking {
            prefsRepo.clearSignedInAccount()
            prefsRepo.setUserName("")
            prefsRepo.setAssistantPersonalContextEnabled(false)
        }
        server.shutdown()
        db.close()
    }

    @Test
    fun hybridCoordinator_fetchesCloudRecommendations_cachesMediaProfiles_andServesOfflineCache() = runBlocking {
        val baseUrl = server.url("").toString().trimEnd('/')
        val eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "appcheck-tok" }
        )
        val understandingRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo)
        val coordinator = HybridRecommendationCoordinator(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            eiClient = eiClient,
            nowMs = { 100_000L }
        )

        val m1 = MovieTitleSummary("m1", "moviebox", MediaKind.MOVIE, "Arrival", genres = listOf("Sci-Fi"))
        val m2 = MovieTitleSummary("m2", "moviebox", MediaKind.MOVIE, "Annihilation", genres = listOf("Sci-Fi"))
        val mHidden = MovieTitleSummary("m3", "moviebox", MediaKind.MOVIE, "Hidden Title", genres = listOf("Horror"))

        val recJson = JSONObject().apply {
            put("rankingVersion", "ei-rec-2.0")
            put("profileVersion", 4)
            put("usedCloudModel", true)
            put("usedDecision1", true)
            put("degradedToDeterministic", false)
            put("pickedForYou", JSONArray()
                .put(JSONObject().apply {
                    put("mediaKey", "moviebox:m2")
                    put("score", 0.94)
                    put("deterministicScore", 0.80)
                    put("decision1FitScore", 0.92)
                    put("internalReason", "Matches reflective Sci-Fi mystery")
                    put("matchedDimensions", JSONArray(listOf("Sci-Fi", "first_contact")))
                })
                .put(JSONObject().apply {
                    put("mediaKey", "moviebox:m3")
                    put("score", 0.88)
                    put("deterministicScore", 0.50)
                    put("internalReason", "Hidden should be filtered locally")
                })
            )
            put("becauseYouWatchedGroups", JSONArray().put(JSONObject().apply {
                put("anchorMediaKey", "moviebox:m1")
                put("anchorTitle", "Arrival")
                put("items", JSONArray().put(JSONObject().apply {
                    put("mediaKey", "moviebox:m2")
                    put("score", 0.91)
                    put("deterministicScore", 0.78)
                    put("internalReason", "Shared first-contact atmosphere")
                }))
            }))
            put("surpriseMe", JSONObject().apply {
                put("mediaKey", "moviebox:m2")
                put("score", 0.85)
                put("deterministicScore", 0.70)
                put("internalReason", "Worth exploring tonight")
                put("matchedDimensions", JSONArray(listOf("Atmospheric")))
            })
            put("recentlyAdded", JSONArray().put(JSONObject().apply {
                put("mediaKey", "moviebox:m1")
                put("score", 0.75)
                put("deterministicScore", 0.75)
            }))
            put("enrichedProfiles", JSONArray().put(JSONObject().apply {
                put("mediaKey", "moviebox:m2")
                put("title", "Annihilation")
                put("kind", "movie")
                put("metadataVersion", "abcdef1234567890")
                put("profileVersion", 2)
                put("modelVersion", "gemini-3.5-flash-lite")
                put("enrichedBy", "gemini-3.5-flash-lite")
                put("genres", JSONArray(listOf("Sci-Fi")))
                put("narrativeThemes", JSONArray(listOf("transformation")))
                put("emotionalTone", JSONArray(listOf("hypnotic")))
            }))
        }

        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(recJson.toString())
        )

        val overlay = coordinator.fetchHybridOverlay(
            candidatePool = listOf(m1, m2, mHidden),
            watchHistory = emptyList(),
            watchlist = emptyList(),
            hiddenMediaKeys = setOf("moviebox:m3"),
            sessionExposureCounts = emptyMap()
        )
        assertNotNull(overlay)
        assertTrue(overlay!!.usedCloudModel)
        assertTrue(overlay.usedDecision1)
        assertEquals(1, overlay.pickedForYou.size) // mHidden filtered out!
        assertEquals("Annihilation", overlay.pickedForYou.single().item.title)
        assertEquals(1, overlay.becauseYouWatchedGroups.size)
        assertEquals("Arrival", overlay.becauseYouWatchedGroups.single().anchorTitle)

        val cachedMedia = db.intelligenceDao().getMediaContentProfile("moviebox:m2")
        assertNotNull(cachedMedia)
        assertEquals("abcdef1234567890", cachedMedia!!.metadataVersion)

        // Cached recommendations work offline with zero network calls
        val cachedOverlay = coordinator.getCachedOverlayIfValid(
            candidatePool = listOf(m1, m2, mHidden),
            hiddenMediaKeys = setOf("moviebox:m3"),
            watchHistory = emptyList()
        )
        assertNotNull(cachedOverlay)
        assertTrue(cachedOverlay!!.fromCache)
        assertEquals(1, cachedOverlay.pickedForYou.size)

        // Detail open media enrichment hits /ei/v2/media/analyze and caches profile
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"profiles":[{"mediaKey":"moviebox:m1","title":"Arrival","kind":"movie","metadataVersion":"1122334455667788","profileVersion":2,"modelVersion":"gemini-3.5-flash-lite","enrichedBy":"gemini-3.5-flash-lite","genres":["Sci-Fi"]}],"cacheHits":0,"cloudEnrichedCount":1}""")
        )
        coordinator.enrichSingleMediaIfNeeded(
            m1,
            MediaDetails(summary = m1, fullDescription = "Linguist communicates with visitors.")
        )
        val reqV3Probe = server.takeRequest()
        assertEquals("/ei/v3/compose", reqV3Probe.path)
        val reqAnalyze = server.takeRequest()
        assertEquals("/ei/v2/recommendations", reqAnalyze.path)
        val reqMedia = server.takeRequest()
        assertEquals("/ei/v2/media/analyze", reqMedia.path)
        assertNotNull(db.intelligenceDao().getMediaContentProfile("moviebox:m1"))
    }

    @Test
    fun cachedOverlay_invalidatesOnLocalChanges_cloudVersion_candidates_accountSwitch_andLegacyEntries() = runBlocking {
        val baseUrl = server.url("").toString().trimEnd('/')
        val eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "appcheck-tok" }
        )
        val understandingRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo)
        val coordinator = HybridRecommendationCoordinator(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            eiClient = eiClient,
            nowMs = { 100_000L }
        )

        val m1 = MovieTitleSummary("m1", "moviebox", MediaKind.MOVIE, "Arrival", genres = listOf("Sci-Fi"), releaseDate = "2016-11-11")
        val m2 = MovieTitleSummary("m2", "moviebox", MediaKind.MOVIE, "Annihilation", genres = listOf("Sci-Fi"), releaseDate = "2018-02-23")
        val m3 = MovieTitleSummary("m3", "moviebox", MediaKind.MOVIE, "Dune", genres = listOf("Sci-Fi"), releaseDate = "2021-10-22")

        val recJson = JSONObject().apply {
            put("rankingVersion", "ei-rec-2.0")
            put("profileVersion", 4)
            put("usedCloudModel", false)
            put("usedDecision1", false)
            put("pickedForYou", JSONArray().put(JSONObject().apply {
                put("mediaKey", "moviebox:m2")
                put("score", 4.5)
                put("deterministicScore", 4.0)
                put("confidence", 0.8)
            }))
            put("becauseYouWatchedGroups", JSONArray())
            put("recentlyAdded", JSONArray())
        }

        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        val pool = listOf(m1, m2)
        val initial = coordinator.fetchHybridOverlay(
            candidatePool = pool,
            watchHistory = emptyList(),
            watchlist = emptyList(),
            hiddenMediaKeys = emptySet(),
            sessionExposureCounts = emptyMap()
        )
        assertNotNull(initial)
        // Baseline offline cache hit with identical inputs
        assertNotNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))

        // 1. Candidate catalogue change invalidates cache
        org.junit.Assert.assertNull(
            coordinator.getCachedOverlayIfValid(listOf(m1, m2, m3), emptySet(), emptyList())
        )
        // Still valid with original pool
        assertNotNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))

        // 2. Hidden exclusions change invalidates cache
        org.junit.Assert.assertNull(
            coordinator.getCachedOverlayIfValid(pool, setOf("moviebox:m2"), emptyList())
        )

        // 3. Explicit title reaction change invalidates cache
        db.intelligenceDao().upsertTitleFeedback(
            com.laterbox.app.data.local.entity.TitleFeedbackEntity(
                mediaKey = "moviebox:m1",
                compositeId = "moviebox:m1",
                providerId = "moviebox",
                titleId = "m1",
                kind = MediaKind.MOVIE.name,
                title = "Arrival",
                reaction = "LIKE",
                genresCsv = "Sci-Fi",
                updatedAtMs = 100_500L
            )
        )
        org.junit.Assert.assertNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))

        // Re-fetch to capture updated fingerprint including title feedback
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        assertNotNull(coordinator.fetchHybridOverlay(pool, emptyList(), emptyList(), emptySet(), emptyMap()))
        assertNotNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))

        // 4. Local MOVIES facet update invalidates cache
        db.intelligenceDao().upsertFacet(
            com.laterbox.app.data.local.entity.UserTasteFacetEntity(
                facetKey = "genre:thriller",
                facetType = com.laterbox.app.data.local.entity.TasteFacetType.ENDURING_INTEREST.name,
                surfaceScope = com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.MOVIES.name,
                displayLabel = "Thriller",
                score = 0.85,
                confidence = 0.8,
                provenance = "Local signal",
                evidenceSummary = "Test",
                hasBehavioralEvidence = true,
                firstObservedAtMs = 101_000L,
                lastReinforcedAtMs = 101_000L
            )
        )
        org.junit.Assert.assertNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))

        // Re-fetch with facet included
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        assertNotNull(coordinator.fetchHybridOverlay(pool, emptyList(), emptyList(), emptySet(), emptyMap()))
        assertNotNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))

        // 5. Cloud user profile version change invalidates cache
        db.intelligenceDao().upsertCloudUserProfile(
            com.laterbox.app.data.local.entity.CloudUserProfileCacheEntity(
                accountScope = "guest",
                profileVersion = 6,
                modelVersion = "v2",
                summaryNarrative = "Updated cloud profile",
                profileJson = "{}",
                updatedAtMs = 102_000L,
                lastSyncedAtMs = 102_000L
            )
        )
        org.junit.Assert.assertNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))

        // 6. Account scope switch isolates cache cleanly
        prefsRepo.setSignedInAccount("user_42", "user42@example.com")
        org.junit.Assert.assertNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))

        // 7. Legacy raw cache entry without structured identity envelope misses safely without crash
        db.intelligenceDao().upsertCachedRecommendation(
            com.laterbox.app.data.local.entity.CachedRecommendationEntity(
                cacheKey = HybridRecommendationCoordinator.cacheKey("account:user_42"),
                accountScope = "account:user_42",
                surfaceKey = "movies_home",
                profileVersion = 4,
                payloadJson = recJson.toString(),
                generatedAtMs = 100_000L
            )
        )
        org.junit.Assert.assertNull(coordinator.getCachedOverlayIfValid(pool, emptySet(), emptyList()))
    }

    @Test
    fun cacheIdentity_invalidatesOnWatchHistoryWatchlistMutedSeriesExposureNonCueSignal_andIsOrderIndependent() = runBlocking {
        val baseUrl = server.url("").toString().trimEnd('/')
        val eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "appcheck-tok" }
        )
        val understandingRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo)
        val coordinator = HybridRecommendationCoordinator(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            eiClient = eiClient,
            moviesDao = db.moviesDao(),
            nowMs = { 100_000L }
        )

        val m1 = MovieTitleSummary("m1", "moviebox", MediaKind.MOVIE, "Arrival", genres = listOf("Sci-Fi"), releaseDate = "2016-11-11")
        val m2 = MovieTitleSummary("m2", "moviebox", MediaKind.MOVIE, "Annihilation", genres = listOf("Sci-Fi"), releaseDate = "2018-02-23")

        val recJson = JSONObject().apply {
            put("rankingVersion", "ei-rec-2.0")
            put("profileVersion", 4)
            put("usedCloudModel", true)
            put("usedDecision1", true)
            put("pickedForYou", JSONArray().put(JSONObject().apply {
                put("mediaKey", "moviebox:m2")
                put("score", 0.92)
                put("deterministicScore", 0.80)
            }))
        }

        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        assertNotNull(coordinator.fetchHybridOverlay(listOf(m1, m2), emptyList(), emptyList(), emptySet(), emptyMap()))

        // Candidate list order permutation still hits cache cleanly
        assertNotNull(coordinator.getCachedOverlayIfValid(listOf(m2, m1), emptySet(), emptyList(), emptyList(), emptyMap()))

        // 1. Watchlist change invalidates cache
        org.junit.Assert.assertNull(
            coordinator.getCachedOverlayIfValid(listOf(m1, m2), emptySet(), emptyList(), listOf(m2), emptyMap())
        )
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        assertNotNull(coordinator.fetchHybridOverlay(listOf(m1, m2), emptyList(), listOf(m2), emptySet(), emptyMap()))
        assertNotNull(coordinator.getCachedOverlayIfValid(listOf(m1, m2), emptySet(), emptyList(), listOf(m2), emptyMap()))

        // 2. Watch history change invalidates cache
        val wh1 = com.laterbox.app.movies.domain.model.WatchHistoryItem(
            compositeId = "moviebox:m1",
            providerId = "moviebox",
            titleId = "m1",
            kind = MediaKind.MOVIE,
            title = "Arrival",
            positionMs = 1_000L,
            durationMs = 5_000L,
            lastWatchedAt = 99_000L,
            historyKey = "moviebox:m1:0:0"
        )
        org.junit.Assert.assertNull(
            coordinator.getCachedOverlayIfValid(listOf(m1, m2), emptySet(), listOf(wh1), listOf(m2), emptyMap())
        )
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        assertNotNull(coordinator.fetchHybridOverlay(listOf(m1, m2), listOf(wh1), listOf(m2), emptySet(), emptyMap()))
        assertNotNull(coordinator.getCachedOverlayIfValid(listOf(m1, m2), emptySet(), listOf(wh1), listOf(m2), emptyMap()))

        // 3. Muted series preference invalidates cache via MoviesDao
        db.moviesDao().upsertSeriesPreferences(
            com.laterbox.app.movies.data.local.entity.MovieSeriesPreferencesEntity(
                mediaKey = "moviebox:m2",
                remindersMuted = true,
                updatedAt = 100_100L
            )
        )
        org.junit.Assert.assertNull(
            coordinator.getCachedOverlayIfValid(listOf(m1, m2), emptySet(), listOf(wh1), listOf(m2), emptyMap())
        )
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        assertNotNull(coordinator.fetchHybridOverlay(listOf(m1, m2), listOf(wh1), listOf(m2), emptySet(), emptyMap()))

        // 4. Session exposure change invalidates cache
        org.junit.Assert.assertNull(
            coordinator.getCachedOverlayIfValid(
                listOf(m1, m2),
                emptySet(),
                listOf(wh1),
                listOf(m2),
                mapOf("moviebox:m2" to 2)
            )
        )
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        assertNotNull(
            coordinator.fetchHybridOverlay(
                listOf(m1, m2),
                listOf(wh1),
                listOf(m2),
                emptySet(),
                mapOf("moviebox:m2" to 2)
            )
        )

        // 5. Non-cue recent signal invalidates cache
        db.intelligenceDao().insertSignal(
            com.laterbox.app.data.local.entity.IntelligenceSignalEntity(
                eventId = "sig_noncue_1",
                signalType = "DETAIL_OPEN",
                surfaceScope = com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.MOVIES.name,
                targetKey = "moviebox:m2",
                topicsCsv = "Sci-Fi",
                isMediaCue = false,
                strength = 1.0,
                createdAtMs = 101_000L
            )
        )
        org.junit.Assert.assertNull(
            coordinator.getCachedOverlayIfValid(
                listOf(m1, m2),
                emptySet(),
                listOf(wh1),
                listOf(m2),
                mapOf("moviebox:m2" to 2)
            )
        )
    }

    @Test
    fun mapOverlay_validatesBywAnchors_excludesWatchedSelfAnchorAndShrunkPickedForYou() = runBlocking {
        val baseUrl = server.url("").toString().trimEnd('/')
        val eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "appcheck-tok" }
        )
        val understandingRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo)
        val coordinator = HybridRecommendationCoordinator(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            eiClient = eiClient,
            moviesDao = db.moviesDao(),
            nowMs = { 100_000L }
        )

        val m1 = MovieTitleSummary("m1", "moviebox", MediaKind.MOVIE, "Arrival", genres = listOf("Sci-Fi"))
        val m2 = MovieTitleSummary("m2", "moviebox", MediaKind.MOVIE, "Annihilation", genres = listOf("Sci-Fi"))
        val mHidden = MovieTitleSummary("m3", "moviebox", MediaKind.MOVIE, "Hidden", genres = listOf("Horror"))
        val mDisliked = MovieTitleSummary("m4", "moviebox", MediaKind.MOVIE, "Disliked", genres = listOf("Drama"))

        db.intelligenceDao().upsertTitleFeedback(
            com.laterbox.app.data.local.entity.TitleFeedbackEntity(
                mediaKey = "moviebox:m4",
                compositeId = "moviebox:m4",
                providerId = "moviebox",
                titleId = "m4",
                kind = MediaKind.MOVIE.name,
                title = "Disliked",
                reaction = com.laterbox.app.data.local.entity.TitleReaction.DISLIKE.name,
                genresCsv = "Drama",
                updatedAtMs = 99_500L
            )
        )

        val wh1 = com.laterbox.app.movies.domain.model.WatchHistoryItem(
            compositeId = "moviebox:m1",
            providerId = "moviebox",
            titleId = "m1",
            kind = MediaKind.MOVIE,
            title = "Arrival",
            positionMs = 1_000L,
            durationMs = 5_000L,
            lastWatchedAt = 99_000L,
            historyKey = "moviebox:m1:0:0",
            isCompleted = true
        )

        val recJson = JSONObject().apply {
            put("rankingVersion", "ei-rec-2.0")
            put("profileVersion", 4)
            put("usedCloudModel", true)
            put("usedDecision1", true)
            // 3 raw items: mHidden (hidden), mDisliked (disliked), m2? Let's put m1 (watched), mHidden, mDisliked => 0 unwatched from 3 -> rejected as shrunk!
            put("pickedForYou", JSONArray().apply {
                put(JSONObject().put("mediaKey", "moviebox:m1").put("score", 0.90).put("deterministicScore", 0.70))
                put(JSONObject().put("mediaKey", "moviebox:m3").put("score", 0.89).put("deterministicScore", 0.69))
                put(JSONObject().put("mediaKey", "moviebox:m4").put("score", 0.88).put("deterministicScore", 0.68))
            })
            put("becauseYouWatchedGroups", JSONArray().apply {
                // Unwatched anchor must be rejected when validAnchorKeys is non-empty
                put(JSONObject().apply {
                    put("anchorMediaKey", "moviebox:unwatched_anchor")
                    put("anchorTitle", "Phantom Anchor")
                    put("items", JSONArray().put(JSONObject().put("mediaKey", "moviebox:m2").put("score", 0.95)))
                })
                // Valid watched anchor keeps m2 while excluding self-anchor m1
                put(JSONObject().apply {
                    put("anchorMediaKey", "moviebox:m1")
                    put("anchorTitle", "Arrival")
                    put("items", JSONArray().apply {
                        put(JSONObject().put("mediaKey", "moviebox:m1").put("score", 0.96))
                        put(JSONObject().put("mediaKey", "moviebox:m2").put("score", 0.91))
                    })
                })
            })
        }

        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody(recJson.toString()))
        val overlay = coordinator.fetchHybridOverlay(
            candidatePool = listOf(m1, m2, mHidden, mDisliked),
            watchHistory = listOf(wh1),
            watchlist = emptyList(),
            hiddenMediaKeys = setOf("moviebox:m3"),
            sessionExposureCounts = emptyMap()
        )
        assertNotNull(overlay)
        assertTrue("Shrunk pickedForYou (<2 kept of >=3) must be discarded", overlay!!.pickedForYou.isEmpty())
        assertEquals(1, overlay.becauseYouWatchedGroups.size)
        assertEquals("Arrival", overlay.becauseYouWatchedGroups.single().anchorTitle)
        assertEquals(listOf("m2"), overlay.becauseYouWatchedGroups.single().items.map { it.id })
    }
}
