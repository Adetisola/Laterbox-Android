package com.laterbox.app.intelligence

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.IntelligenceSurfaceScope
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.model.HomepageSectionType
import com.laterbox.app.movies.domain.engine.HomepageComposer
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
class EiV3IntegrationTest {

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var dataStore: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var understandingRepo: UserUnderstandingRepository
    private lateinit var logger: IntelligenceSignalLogger
    private lateinit var server: MockWebServer
    private lateinit var eiClient: LaterboxEiClient
    private lateinit var coordinator: EiSyncCoordinator
    private lateinit var hybridCoordinator: HybridRecommendationCoordinator
    private var nowClockMs: Long = 1_765_000_000_000L
    private var refreshTriggeredCount: Int = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dataStore = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "ei_v3_test_${System.nanoTime()}.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(context, dataStore)
        understandingRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo, db.moviesDao(), db.savedLinkDao())
        logger = IntelligenceSignalLogger(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            nowMs = { nowClockMs }
        )
        server = MockWebServer()
        server.start()
        val baseUrl = server.url("").toString().trimEnd('/')
        eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "appcheck-test" },
            extraHeadersProvider = { mapOf("X-Laterbox-Install-Id" to "inst-test-v3") }
        )
        refreshTriggeredCount = 0
        coordinator = EiSyncCoordinator(
            database = db,
            userPreferencesRepository = prefsRepo,
            userUnderstandingRepository = understandingRepo,
            eiClient = eiClient,
            nowMs = { nowClockMs },
            onRefreshRecommended = { refreshTriggeredCount++ }
        )
        hybridCoordinator = HybridRecommendationCoordinator(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            eiClient = eiClient,
            nowMs = { nowClockMs },
            moviesDao = db.moviesDao()
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    @Test
    fun consentDefaults_migration_withdrawal_andBannerDismissalAreIndependent() = runBlocking {
        // 1. New install defaults cloudPersonalizationConsent=true and bannerDismissed=false
        val initial = prefsRepo.userPreferencesFlow.first()
        assertTrue(initial.cloudPersonalizationConsent)
        assertFalse(initial.cloudPersonalizationBannerDismissed)

        // 2. Banner dismissal does NOT grant or withdraw consent
        prefsRepo.setCloudPersonalizationBannerDismissed(true)
        assertTrue(prefsRepo.userPreferencesFlow.first().cloudPersonalizationConsent)
        assertTrue(prefsRepo.userPreferencesFlow.first().cloudPersonalizationBannerDismissed)

        // 3. Explicit opt-out + withdrawal cancels pending uploads & invalidates cached v3 snapshots
        val sample = MovieTitleSummary("m1", "moviebox", MediaKind.MOVIE, "Arrival", genres = listOf("Sci-Fi"))
        logger.logTitleSelected(sample)
        db.intelligenceDao().upsertCachedRecommendation(
            com.laterbox.app.data.local.entity.CachedRecommendationEntity(
                cacheKey = HybridRecommendationCoordinator.v3CacheKey("guest"),
                accountScope = "guest",
                surfaceKey = "movies_home",
                profileVersion = 1,
                payloadJson = JSONObject().put("snapshotId", "snap-1").put("consentActive", true).toString(),
                generatedAtMs = nowClockMs
            )
        )
        assertEquals(1, db.intelligenceDao().getPendingSignalsForSync().size)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"scopeKey":"guest","consent":{"cloudPersonalizationConsent":false}}"""))
        val withdrawRes = coordinator.setCloudPersonalizationConsent(enabled = false, source = "android_settings")
        assertTrue(withdrawRes.isSuccess)
        assertFalse(prefsRepo.userPreferencesFlow.first().cloudPersonalizationConsent)
        assertTrue(db.intelligenceDao().getPendingSignalsForSync().isEmpty())
        assertNull(hybridCoordinator.getCachedOverlayIfValid(listOf(sample), emptySet(), emptyList()))

        val req = server.takeRequest()
        assertEquals("/ei/v3/consent", req.path)
        assertFalse(JSONObject(req.body.readUtf8()).getBoolean("cloudPersonalizationConsent"))

        // 4. Legacy opt-out key retirement preserves explicit false opt-out on fresh DataStore
        val dsLegacy = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "ei_v3_legacy_${System.nanoTime()}.preferences_pb") }
        )
        dsLegacy.edit { it[booleanPreferencesKey("personalization_enabled")] = false }
        val legacyRepo = UserPreferencesRepository(context, dsLegacy)
        legacyRepo.retireLegacyPersonalizationOptOutPreferences()
        val migrated = legacyRepo.userPreferencesFlow.first()
        assertFalse(migrated.cloudPersonalizationConsent)
        assertTrue(migrated.cloudPersonalizationExplicitlySet)
    }

    @Test
    fun searchTelemetry_preservesRawMoviesAndLibraryQueriesWithDedupAndRespectsOptOut() = runBlocking {
        // Raw search queries captured across Movies & Library when consented
        logger.logSearch(IntelligenceSurfaceScope.MOVIES, "  dark knight   health therapist  ")
        logger.logSearch(IntelligenceSurfaceScope.LIBRARY, "kotlin coroutines architecture")
        // Duplicate within 3s is suppressed
        nowClockMs += 500L
        logger.logSearch(IntelligenceSurfaceScope.LIBRARY, "kotlin coroutines architecture")

        val pending = db.intelligenceDao().getPendingSignalsForSync(20)
        assertEquals(2, pending.size)
        val moviesEvent = EiV3EventPayload.fromEntity(pending.first { it.surfaceScope == "MOVIES" }, "dev-1")
        val libEvent = EiV3EventPayload.fromEntity(pending.first { it.surfaceScope == "LIBRARY" }, "dev-1")
        assertEquals("dark knight health therapist", moviesEvent.searchQuery)
        assertEquals("kotlin coroutines architecture", libEvent.searchQuery)
        assertTrue(moviesEvent.sessionId.isNotBlank())
        assertTrue((moviesEvent.sequenceNumber ?: 0L) >= 1L)

        // Withdrawing consent strips/avoids raw search capture and keeps LOCAL_ONLY
        prefsRepo.setCloudPersonalizationConsent(enabled = false, explicitlySet = true)
        db.intelligenceDao().cancelPendingCloudSignals("consent_withdrawn")
        nowClockMs += 5_000L
        logger.logSearch(IntelligenceSurfaceScope.MOVIES, "sensitive opted out query")
        assertTrue(db.intelligenceDao().getPendingSignalsForSync(20).isEmpty())
    }

    @Test
    fun partialAckIngest_marksAcceptedAndDeduped_failsRejected_retainsUnacked_andTriggersRefresh() = runBlocking {
        val sample = MovieTitleSummary("m10", "moviebox", MediaKind.MOVIE, "Dune", genres = listOf("Sci-Fi"))
        logger.logTitleSelected(sample)
        nowClockMs += 4_000L
        logger.logSearch(IntelligenceSurfaceScope.MOVIES, "sandworm sci fi")
        nowClockMs += 4_000L
        logger.logSearch(IntelligenceSurfaceScope.MOVIES, "villeneuve")
        nowClockMs += 4_000L
        logger.logSearch(IntelligenceSurfaceScope.MOVIES, "retry me")

        val pending = db.intelligenceDao().getPendingSignalsForSync(20)
        assertEquals(4, pending.size)

        val ackBody = JSONObject().apply {
            put("schemaVersion", 3)
            put("scopeKey", "guest")
            put("consentActive", true)
            put("acceptedIds", JSONArray(listOf(pending[0].eventId)))
            put("deduplicatedIds", JSONArray(listOf(pending[1].eventId)))
            put("rejectedEvents", JSONArray().put(JSONObject().put("eventId", pending[2].eventId).put("reason", "invalid_schema")))
            // pending[3] intentionally omitted -> remains retryable FAILED (attempts=1)
            put("acceptedCount", 1)
            put("deduplicatedCount", 1)
            put("rejectedCount", 1)
            put("profileDirty", true)
            put("snapshotDirty", true)
            put("dirtySignalCount", 3)
            put("refreshRecommended", true)
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody(ackBody.toString()))

        val res = coordinator.syncPendingSignalsNow()
        assertTrue(res.isSuccess)
        assertEquals(2, res.getOrNull()) // 1 accepted + 1 deduped
        assertEquals(1, refreshTriggeredCount)

        val stillRetryable = db.intelligenceDao().getPendingSignalsForSync(20)
        assertEquals(1, stillRetryable.size)
        assertEquals(pending[3].eventId, stillRetryable.single().eventId)
    }

    @Test
    fun v3CloudCompose_cachesStaleWhileRevalidateSnapshot_drivesComposer_pushesFeedback_andDeletesCloudData() = runBlocking {
        val composeJson = JSONObject().apply {
            put("schemaVersion", 3)
            put("servedFromCache", false)
            put("refreshTriggered", false)
            put("leaseActive", false)
            put("composition", JSONObject().apply {
                put("schemaVersion", 3)
                put("version", 3)
                put("snapshotId", "snap-cloud-1")
                put("scopeKey", "guest")
                put("generatedAtMs", nowClockMs)
                put("expiresAtMs", nowClockMs + 600_000L)
                put("staleUntilMs", nowClockMs + 3_600_000L)
                put("profileVersion", 5)
                put("consentActive", true)
                put("personalized", true)
                put("refreshStatus", "FRESH")
                put("usedCloudModel", true)
                put("usedDecision1", true)
                put("modelUsed", "gemini-3.5-flash-lite")
                put("rails", JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", "picked_for_you")
                        put("title", "Picked For You")
                        put("strategy", "picked_for_you")
                        put("priority", 10)
                        put("recommendationId", "rec-pfy")
                        put("reasoning", "Cerebral sci-fi match")
                        put("items", JSONArray().put(JSONObject().apply {
                            put("mediaKey", "moviebox:m_cloud_only")
                            put("titleId", "m_cloud_only")
                            put("kind", "movie")
                            put("title", "Primer")
                            put("posterUrl", "https://cdn.example/primer.jpg")
                            put("detailPath", "/detail/primer")
                            put("genres", JSONArray(listOf("Sci-Fi", "Thriller")))
                            put("imdbRating", 7.8)
                            put("confidence", 0.91)
                            put("recommendationId", "rec-pfy")
                            put("reason", "Time travel match")
                        }))
                    })
                    put(JSONObject().apply {
                        put("id", "discover_new")
                        put("title", "Discover Something New")
                        put("strategy", "discover_something_new")
                        put("priority", 20)
                        put("items", JSONArray().put(JSONObject().apply {
                            put("mediaKey", "moviebox:m_explore")
                            put("titleId", "m_explore")
                            put("kind", "movie")
                            put("title", "Parasite")
                            put("posterUrl", "https://cdn.example/parasite.jpg")
                            put("detailPath", "/detail/parasite")
                            put("genres", JSONArray(listOf("Drama", "Thriller")))
                        }))
                    })
                })
                put("surpriseMe", JSONObject().apply {
                    put("mediaKey", "moviebox:m_surprise")
                    put("titleId", "m_surprise")
                    put("kind", "movie")
                    put("title", "Coherence")
                    put("posterUrl", "https://cdn.example/coherence.jpg")
                    put("detailPath", "/detail/coherence")
                    put("reason", "Mind-bending dinner party")
                })
            })
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody(composeJson.toString()))

        // Cloud discovery succeeds WITHOUT client submitting candidate lists!
        val overlay = hybridCoordinator.fetchHybridOverlay(
            candidatePool = emptyList(),
            watchHistory = emptyList(),
            watchlist = emptyList(),
            hiddenMediaKeys = emptySet(),
            sessionExposureCounts = emptyMap(),
            recentSearchHints = listOf("time loop")
        )
        assertNotNull(overlay)
        assertTrue(overlay!!.usedCloudModel)
        assertEquals("Primer", overlay.pickedForYou.single().item.title)
        assertEquals("Parasite", overlay.recommendedDiscoveries.single().title)
        assertEquals("Coherence", overlay.surprisePick?.pick?.title)

        // Offline snapshot cache serves even when network goes offline
        val cachedOffline = hybridCoordinator.getCachedOverlayIfValid(emptyList(), emptySet(), emptyList())
        assertNotNull(cachedOffline)
        assertEquals("snap-cloud-1", cachedOffline!!.v3Composition?.snapshotId)

        // HomepageComposer.composeFromCloud converts cloud rails cleanly
        val plan = HomepageComposer.composeFromCloud(overlay.v3Composition!!, heroVisible = true)
        assertEquals(HomepageSectionType.HERO_SPOTLIGHT, plan.sections.first().type)
        assertTrue(plan.sections.any { it.type == HomepageSectionType.PICKED_FOR_YOU })
        assertTrue(plan.sections.any { it.type == HomepageSectionType.RECOMMENDED_DISCOVERIES })

        // Feedback v3 endpoint call
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"scopeKey":"guest","acceptedCount":1,"deduplicatedCount":0}"""))
        hybridCoordinator.pushFeedbackV3(
            listOf(
                FeedbackEventV3Dto(
                    recommendationId = "rec-pfy",
                    snapshotId = "snap-cloud-1",
                    railId = "picked_for_you",
                    strategy = "picked_for_you",
                    mediaKey = "moviebox:m_cloud_only",
                    action = "open"
                )
            )
        )
        server.takeRequest() // consume /ei/v3/compose
        val fbReq = server.takeRequest()
        assertEquals("/ei/v3/feedback", fbReq.path)

        // Account data deletion calls DELETE /ei/v3/account/data and clears cached snapshot
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"COMPLETED","deleted":true}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"deleted":true}"""))
        val delRes = coordinator.deleteCloudPersonalizationData()
        assertTrue(delRes.isSuccess)
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/ei/v3/account/data", delReq.path)
        assertNull(hybridCoordinator.getCachedOverlayIfValid(emptyList(), emptySet(), emptyList()))
    }
}
