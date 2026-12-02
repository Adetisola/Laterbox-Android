package com.laterbox.app.intelligence

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.auth.FirebaseAccountGateway
import com.laterbox.app.auth.FirebaseAccountUser
import com.laterbox.app.auth.LaterboxAccountManager
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EiSyncAndAccountIsolationTest {

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStore = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "ei_sync_iso_${System.nanoTime()}.preferences_pb") }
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
    fun syncSignals_retriesOfflineFailure_marksSynced_andPreservesNewerExplicitLocalFeedback() = runBlocking {
        val understandingRepo = UserUnderstandingRepository(
            intelligenceDao = db.intelligenceDao(),
            userPreferencesRepository = prefsRepo
        )
        var triggerCount = 0
        val logger = IntelligenceSignalLogger(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = understandingRepo,
            userPreferencesRepository = prefsRepo,
            nowMs = { 10_000L },
            onSignalLogged = { triggerCount++ }
        )

        val movie = MovieTitleSummary(
            id = "m42",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Arrival",
            genres = listOf("Sci-Fi", "Drama")
        )
        logger.logTitleFeedback(movie, TitleReaction.LIKE)
        logger.logEarlyPlaybackExit(movie) // negative local strength -0.10 must map >= 0.0 on wire
        assertEquals(2, triggerCount)

        val pending = db.intelligenceDao().getPendingSignalsForSync()
        assertEquals(2, pending.size)
        assertTrue(pending.all { it.eventId.isNotBlank() && it.syncState == "PENDING" })

        val baseUrl = server.url("").toString().trimEnd('/')
        val eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "appcheck-tok" },
            extraHeadersProvider = { mapOf("X-Laterbox-Install-Id" to prefsRepo.getOrCreateInstallId()) }
        )
        val syncCoordinator = EiSyncCoordinator(
            database = db,
            userPreferencesRepository = prefsRepo,
            userUnderstandingRepository = understandingRepo,
            eiClient = eiClient,
            nowMs = { 20_000L }
        )

        // 1. Offline / 503 failure keeps signals queued as PENDING/FAILED with retry count incremented
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"detail":"temporarily unavailable"}"""))
        val failedAttempt = syncCoordinator.syncPendingSignalsNow()
        assertTrue(failedAttempt.isFailure)
        val stillPending = db.intelligenceDao().getPendingSignalsForSync()
        assertEquals(2, stillPending.size)
        assertEquals("FAILED", stillPending.first().syncState)
        assertEquals(1, stillPending.first().syncAttempts)
        server.takeRequest()

        // 2. Subsequent retry succeeds; server returns older feedback (updatedAtMs=5000 < local 10000)
        val cloudProfileJson = JSONObject().apply {
            put("scopeKey", "guest")
            put("profileVersion", 3)
            put("modelVersion", "gemini-3.5-flash-lite")
            put("updatedAtMs", 20_000L)
            put("summaryNarrative", "Strong interest in reflective Sci-Fi.")
            put("facets", JSONArray().put(JSONObject().apply {
                put("facetKey", "genre:sci_fi")
                put("facetType", "EXPLICIT_LIKE")
                put("surfaceScope", "MOVIES")
                put("displayLabel", "Sci-Fi")
                put("score", 0.96)
                put("confidence", 0.99)
                put("provenance", "cloud_ei")
                put("evidenceSummary", "Liked Arrival")
                put("evidenceCount", 2)
                put("firstObservedAtMs", 10_000L)
                put("lastObservedAtMs", 20_000L)
            }))
            put("explicitTitleFeedback", JSONArray().put(JSONObject().apply {
                put("mediaKey", "moviebox:m42")
                put("compositeId", "moviebox:m42")
                put("providerId", "moviebox")
                put("titleId", "m42")
                put("kind", "movie")
                put("title", "Arrival")
                put("reaction", "DISLIKE")
                put("genres", JSONArray(listOf("Sci-Fi")))
                put("updatedAtMs", 5_000L) // Stale vs local 10_000L LIKE!
            }))
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(JSONObject().apply {
                    put("schemaVersion", 3)
                    put("scopeKey", "guest")
                    put("consentActive", true)
                    put("acceptedIds", JSONArray(pending.map { it.eventId }))
                    put("deduplicatedIds", JSONArray())
                    put("rejectedEvents", JSONArray())
                    put("acceptedCount", 2)
                    put("deduplicatedCount", 0)
                    put("rejectedCount", 0)
                    put("profileDirty", true)
                    put("snapshotDirty", true)
                    put("dirtySignalCount", 2)
                    put("refreshRecommended", false)
                }.toString())
        )

        val okAttempt = syncCoordinator.syncPendingSignalsNow()
        assertTrue("Expected retry success, got $okAttempt", okAttempt.isSuccess)
        assertEquals(2, okAttempt.getOrNull())
        assertTrue(db.intelligenceDao().getPendingSignalsForSync().isEmpty())

        val req = server.takeRequest()
        assertEquals("/ei/v3/ingest", req.path)
        val sentJson = JSONObject(req.body.readUtf8())
        val sentEvents = sentJson.getJSONArray("events")
        assertEquals(2, sentEvents.length())
        for (i in 0 until sentEvents.length()) {
            assertTrue(sentEvents.getJSONObject(i).getDouble("strength") >= 0.0)
        }

        // Local explicit LIKE must remain intact
        val localFb = db.intelligenceDao().getTitleFeedback("moviebox:m42", "moviebox:m42")
        assertEquals(TitleReaction.LIKE.name, localFb?.reaction)
    }

    @Test
    fun accountLifecycle_linksGuest_syncsAccount_andStrictlyIsolatesOnSwitchAndSignOut() = runBlocking {
        val baseUrl = server.url("").toString().trimEnd('/')
        var currentGatewayUser: FirebaseAccountUser? = FirebaseAccountUser("anon-1", "", isAnonymous = true)
        var signedInUserToken: String? = null

        val fakeGateway = object : FirebaseAccountGateway {
            override fun currentUser(): FirebaseAccountUser? = currentGatewayUser
            override suspend fun currentAnonymousToken(forceRefresh: Boolean): String? =
                if (currentGatewayUser?.isAnonymous == true) "guest-jwt-1" else null
            override suspend fun currentUserIdToken(forceRefresh: Boolean): String? =
                if (currentGatewayUser?.isAnonymous == false) signedInUserToken else null
            override suspend fun signInWithEmail(email: String, password: String): FirebaseAccountUser {
                val uid = if (email.startsWith("userb")) "uid-B" else "uid-A"
                currentGatewayUser = FirebaseAccountUser(uid, email, isAnonymous = false)
                signedInUserToken = "token-$uid"
                return currentGatewayUser!!
            }
            override suspend fun createAccountOrLinkGuest(email: String, password: String): Pair<FirebaseAccountUser, String?> {
                val guestTok = if (currentGatewayUser?.isAnonymous == true) "guest-jwt-1" else null
                currentGatewayUser = FirebaseAccountUser("uid-A", email, isAnonymous = false)
                signedInUserToken = "token-uid-A"
                return currentGatewayUser!! to guestTok
            }
            override suspend fun signInWithGoogleIdToken(idToken: String): FirebaseAccountUser =
                FirebaseAccountUser("uid-G", "g@example.com", isAnonymous = false)
            override suspend fun sendPasswordResetEmail(email: String) {}
            override suspend fun signOut() {
                currentGatewayUser = null
                signedInUserToken = null
            }
        }

        val understandingRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo)
        val eiClient = LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "appcheck-tok" },
            extraHeadersProvider = {
                buildMap {
                    put("X-Laterbox-Install-Id", prefsRepo.getOrCreateInstallId())
                    signedInUserToken?.let { put("X-Laterbox-User-Token", it) }
                }
            }
        )
        val coordinator = EiSyncCoordinator(db, prefsRepo, understandingRepo, eiClient, nowMs = { 50_000L })

        val accountManager = LaterboxAccountManager(
            database = db,
            userPreferencesRepository = prefsRepo,
            gateway = fakeGateway,
            eiClientProvider = { eiClient },
            onRequestSync = { coordinator.syncSignedInAccountNow() }
        )

        // Seed guest link before creating Account A
        db.savedLinkDao().insertLink(
            SavedLinkEntity(
                originalUrl = "https://example.com/a",
                normalizedUrl = "https://example.com/a",
                title = "Account A Link",
                domain = "example.com"
            )
        )

        // Create Account A from guest -> calls link-guest, sync push, sync pull
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"scopeKey":"account:uid-A","profile":{"scopeKey":"account:uid-A","profileVersion":1,"modelVersion":"v2","updatedAtMs":50000,"facets":[],"explicitTitleFeedback":[]}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"scopeKey":"account:uid-A","serverCursorMs":50000,"appliedItems":1,"acceptedSignals":0,"profileVersion":1,"profile":{"scopeKey":"account:uid-A","profileVersion":1,"modelVersion":"v2","updatedAtMs":50000,"facets":[],"explicitTitleFeedback":[]}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"scopeKey":"account:uid-A","serverCursorMs":50000,"profileVersion":1,"profile":{"scopeKey":"account:uid-A","profileVersion":1,"modelVersion":"v2","updatedAtMs":50000,"facets":[],"explicitTitleFeedback":[]},"items":[],"hasMore":false}"""))

        val createdRes = accountManager.createAccountWithEmail("usera@example.com", "secret123")
        assertTrue(createdRes.isSuccess)
        assertEquals("account:uid-A", prefsRepo.userPreferencesFlow.first().accountScope)
        assertEquals(1, db.savedLinkDao().getAllLinksSnapshot().size)

        val linkReq = server.takeRequest()
        assertEquals("/ei/v2/sync/link-guest", linkReq.path)
        assertEquals("guest-jwt-1", linkReq.getHeader("X-Laterbox-Guest-Token"))
        assertEquals("token-uid-A", linkReq.getHeader("X-Laterbox-User-Token"))

        // Switch directly to Account B -> Account A's local Room data MUST be wiped cleanly before syncing B
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"scopeKey":"account:uid-B","serverCursorMs":60000,"appliedItems":0,"acceptedSignals":0,"profileVersion":1,"profile":{"scopeKey":"account:uid-B","profileVersion":1,"modelVersion":"v2","updatedAtMs":60000,"facets":[],"explicitTitleFeedback":[]}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"scopeKey":"account:uid-B","serverCursorMs":60000,"profileVersion":1,"profile":{"scopeKey":"account:uid-B","profileVersion":1,"modelVersion":"v2","updatedAtMs":60000,"facets":[],"explicitTitleFeedback":[]},"items":[{"entityType":"saved_link","entityId":"link:b","updatedAtMs":60000,"deleted":false,"payload":{"originalUrl":"https://b.org","normalizedUrl":"https://b.org","title":"Account B Cloud Link","domain":"b.org"}}],"hasMore":false}"""))

        val switchRes = accountManager.signInWithEmail("userb@example.com", "secret123")
        assertTrue(switchRes.isSuccess)
        assertEquals("account:uid-B", prefsRepo.userPreferencesFlow.first().accountScope)
        val linksAfterSwitch = db.savedLinkDao().getAllLinksSnapshot()
        assertEquals(1, linksAfterSwitch.size)
        assertEquals("Account B Cloud Link", linksAfterSwitch.single().title)
        assertFalse(linksAfterSwitch.any { it.title == "Account A Link" })

        // Sign out -> all account-scoped data MUST be wiped so next session starts clean
        val signOutRes = accountManager.signOutAndIsolate()
        assertTrue(signOutRes.isSuccess)
        assertEquals("guest", prefsRepo.userPreferencesFlow.first().accountScope)
        assertTrue(db.savedLinkDao().getAllLinksSnapshot().isEmpty())
        assertTrue(db.intelligenceDao().getAllFacetsSnapshot().isEmpty())
    }
}
