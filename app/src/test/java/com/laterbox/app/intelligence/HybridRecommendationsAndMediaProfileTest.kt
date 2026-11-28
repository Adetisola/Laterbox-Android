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
        prefsRepo = UserPreferencesRepository(context)
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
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
        val reqAnalyze = server.takeRequest()
        assertEquals("/ei/v2/recommendations", reqAnalyze.path)
        val reqMedia = server.takeRequest()
        assertEquals("/ei/v2/media/analyze", reqMedia.path)
        assertNotNull(db.intelligenceDao().getMediaContentProfile("moviebox:m1"))
    }
}
