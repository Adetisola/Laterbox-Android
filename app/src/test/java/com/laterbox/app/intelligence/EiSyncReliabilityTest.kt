package com.laterbox.app.intelligence

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.IntelligenceSignalEntity
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.data.local.entity.SuggestionDismissalType
import com.laterbox.app.data.local.entity.SyncCheckpointEntity
import com.laterbox.app.data.local.entity.TitleFeedbackEntity
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.preferences.ThemeMode
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.data.repository.LinkRepository
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.MetadataStatus
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.local.entity.HiddenTitleEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchlistEntity
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EiSyncReliabilityTest {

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
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            produceFile = { java.io.File(context.cacheDir, "ei_sync_rel_${System.nanoTime()}.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(context, dataStore)
        runBlocking {
            prefsRepo.clearSignedInAccount()
            prefsRepo.setUserName("")
            prefsRepo.setAssistantPersonalContextEnabled(false)
            prefsRepo.setThemeMode(ThemeMode.SYSTEM)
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
            prefsRepo.setThemeMode(ThemeMode.SYSTEM)
        }
        server.shutdown()
        db.close()
    }

    private fun newEiClient(): LaterboxEiClient {
        val baseUrl = server.url("").toString().trimEnd('/')
        return LaterboxEiClient(
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "synthetic-appcheck" },
            extraHeadersProvider = {
                mapOf(
                    "X-Laterbox-Install-Id" to "install-synthetic-1",
                    "X-Laterbox-User-Token" to "user-jwt-synthetic"
                )
            }
        )
    }

    private fun newCoordinator(
        database: LaterboxDatabase = db,
        nowMs: () -> Long = { 50_000L },
        maxPullPages: Int = 250,
        maxSignalBatchesPerSync: Int = 20
    ): EiSyncCoordinator {
        val understandingRepo = UserUnderstandingRepository(
            intelligenceDao = database.intelligenceDao(),
            userPreferencesRepository = prefsRepo,
            nowMs = nowMs
        )
        return EiSyncCoordinator(
            database = database,
            userPreferencesRepository = prefsRepo,
            userUnderstandingRepository = understandingRepo,
            eiClient = newEiClient(),
            nowMs = nowMs,
            maxPullPages = maxPullPages,
            maxSignalBatchesPerSync = maxSignalBatchesPerSync
        )
    }

    private suspend fun signIn(uid: String = "uid-sync-1") {
        prefsRepo.setSignedInAccount(uid = uid, email = "$uid@example.com")
    }

    private fun emptyProfileJson(scopeKey: String = "user:uid-sync-1", version: Int = 1): JSONObject =
        JSONObject().apply {
            put("scopeKey", scopeKey)
            put("profileVersion", version)
            put("updatedAtMs", 1_000L)
            put("facets", JSONArray())
            put("explicitTitleFeedback", JSONArray())
        }

    private fun makeSavedLink(idx: Int, updatedAt: Long): SavedLinkEntity {
        val url = "https://example.com/articles/item-$idx"
        return SavedLinkEntity(
            originalUrl = url,
            normalizedUrl = url,
            title = "Synthetic Article $idx",
            description = "Summary $idx",
            domain = "example.com",
            contentType = ContentType.WEBSITE,
            metadataStatus = MetadataStatus.PENDING,
            createdAt = updatedAt,
            updatedAt = updatedAt
        )
    }

    /**
     * Stateful LWW + keyset-paginating in-memory cloud server mirroring `/ei/v2/sync/push`
     * and `/ei/v2/sync/pull` contracts.
     */
    private class StatefulSyncDispatcher(
        var defaultPullPageLimit: Int = 400,
        var forcedServerCursorMs: Long = 0L,
        var failPushOnAttempt: Int? = null,
        var failPushAfterStoringOnAttempt: Int? = null,
        var failPullOnAttempt: Int? = null,
        var onPushHandled: ((attempt: Int, body: JSONObject) -> Unit)? = null
    ) : Dispatcher() {
        val storedByKey = LinkedHashMap<String, JSONObject>()
        val operationCache = HashMap<String, Pair<Int, Long>>()
        val pushRequests = CopyOnWriteArrayList<JSONObject>()
        val pullPaths = CopyOnWriteArrayList<String>()
        val pushAttemptCounter = AtomicInteger(0)
        val pullAttemptCounter = AtomicInteger(0)

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            return when {
                path.startsWith("/ei/v2/sync/push") -> handlePush(request)
                path.startsWith("/ei/v2/sync/pull") -> handlePull(request)
                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun handlePush(request: RecordedRequest): MockResponse {
            val attempt = pushAttemptCounter.incrementAndGet()
            val body = JSONObject(request.body.readUtf8())
            pushRequests.add(body)
            onPushHandled?.invoke(attempt, body)

            if (failPushOnAttempt == attempt) {
                return MockResponse().setResponseCode(503).setBody("""{"detail":"transient"}""")
            }

            val opId = body.optString("operationId", "").trim()
            val cached = if (opId.isNotEmpty()) operationCache[opId] else null
            val (appliedCount, cursorMs) = if (cached != null) {
                cached
            } else {
                var applied = 0
                var maxTs = forcedServerCursorMs
                val items = body.optJSONArray("items") ?: JSONArray()
                for (i in 0 until items.length()) {
                    val env = items.getJSONObject(i)
                    val key = "${env.getString("entityType")}:${env.getString("entityId")}"
                    val ts = env.getLong("updatedAtMs")
                    val existing = storedByKey[key]
                    if (existing == null || existing.getLong("updatedAtMs") <= ts) {
                        storedByKey[key] = JSONObject(env.toString())
                        applied++
                    }
                    if (ts > maxTs) maxTs = ts
                }
                val pair = applied to maxTs
                if (opId.isNotEmpty()) {
                    operationCache[opId] = pair
                }
                pair
            }

            if (failPushAfterStoringOnAttempt == attempt) {
                return MockResponse().setResponseCode(500).setBody("""{"detail":"timeout after commit"}""")
            }

            val resp = JSONObject().apply {
                put("scopeKey", "user:uid-sync-1")
                put("serverCursorMs", cursorMs)
                put("appliedItems", appliedCount)
                put("acceptedSignals", 0)
                put("profileVersion", 2)
                put("profile", JSONObject().apply {
                    put("scopeKey", "user:uid-sync-1")
                    put("profileVersion", 2)
                    put("updatedAtMs", cursorMs)
                    put("facets", JSONArray())
                    put("explicitTitleFeedback", JSONArray())
                })
            }
            return MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(resp.toString())
        }

        private fun handlePull(request: RecordedRequest): MockResponse {
            val attempt = pullAttemptCounter.incrementAndGet()
            val url = request.requestUrl!!
            pullPaths.add(request.path ?: "")
            if (failPullOnAttempt == attempt) {
                return MockResponse().setResponseCode(503).setBody("""{"detail":"pull error"}""")
            }

            val sinceMs = url.queryParameter("sinceMs")?.toLongOrNull() ?: 0L
            val limit = (url.queryParameter("limit")?.toIntOrNull() ?: defaultPullPageLimit)
                .coerceAtMost(defaultPullPageLimit)
            val cursorToken = url.queryParameter("cursorToken")
            val decoded = cursorToken?.let { tok ->
                runCatching {
                    val raw = String(Base64.getUrlDecoder().decode(tok))
                    val obj = JSONObject(raw)
                    obj.getLong("ts") to obj.getString("k")
                }.getOrNull()
            }

            val sorted = storedByKey.entries
                .map { it.key to it.value }
                .filter { (key, obj) ->
                    val ts = obj.getLong("updatedAtMs")
                    if (decoded != null) {
                        ts > decoded.first || (ts == decoded.first && key > decoded.second)
                    } else {
                        ts > sinceMs
                    }
                }
                .sortedWith(compareBy({ it.second.getLong("updatedAtMs") }, { it.first }))

            val hasMore = sorted.size > limit
            val pageItems = sorted.take(limit)
            val baseTs = decoded?.first ?: sinceMs
            val pageMaxTs = pageItems.maxOfOrNull { it.second.getLong("updatedAtMs") } ?: baseTs
            val cursorMs = maxOf(baseTs, forcedServerCursorMs, pageMaxTs)
            val nextToken = if (hasMore && pageItems.isNotEmpty()) {
                val last = pageItems.last()
                val tokenJson = JSONObject().apply {
                    put("ts", last.second.getLong("updatedAtMs"))
                    put("k", last.first)
                }.toString()
                Base64.getUrlEncoder().withoutPadding().encodeToString(tokenJson.toByteArray())
            } else {
                null
            }

            val resp = JSONObject().apply {
                put("scopeKey", "user:uid-sync-1")
                put("serverCursorMs", cursorMs)
                if (nextToken != null) put("nextCursorToken", nextToken) else put("nextCursorToken", JSONObject.NULL)
                put("profileVersion", 2)
                put("profile", JSONObject().apply {
                    put("scopeKey", "user:uid-sync-1")
                    put("profileVersion", 2)
                    put("updatedAtMs", cursorMs)
                    put("facets", JSONArray())
                    put("explicitTitleFeedback", JSONArray())
                })
                put("items", JSONArray().apply {
                    pageItems.forEach { put(it.second) }
                })
                put("hasMore", hasMore)
            }
            return MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(resp.toString())
        }
    }

    @Test
    fun pushFailure_abortsBeforePull_andNeverAdvancesSyncCursor() = runBlocking {
        signIn("uid-push-fail")
        val scope = "account:uid-push-fail"
        db.intelligenceDao().upsertSyncCheckpoint(
            SyncCheckpointEntity(
                accountScope = scope,
                lastCursorMs = 1_000L,
                lastSyncAttemptMs = 1_000L,
                lastSyncSuccessMs = 1_000L,
                pendingTombstonesJson = "[]"
            )
        )
        db.savedLinkDao().insertLink(makeSavedLink(1, 2_000L))

        val dispatcher = StatefulSyncDispatcher(failPushOnAttempt = 1)
        server.dispatcher = dispatcher

        val res = newCoordinator(nowMs = { 3_000L }).syncSignedInAccountNow()
        assertTrue(res.isFailure)
        assertEquals(1, dispatcher.pushAttemptCounter.get())
        assertEquals(0, dispatcher.pullAttemptCounter.get())

        val cp = db.intelligenceDao().getSyncCheckpoint(scope)!!
        assertEquals(1_000L, cp.lastCursorMs)
        assertEquals(1_000L, cp.lastSyncSuccessMs)
    }

    @Test
    fun partialMultiBatchFailure_retainsRemainingItems_andResumesFromBatch2() = runBlocking {
        signIn("uid-batch-resume")
        val scope = "account:uid-batch-resume"
        for (i in 0 until 650) {
            db.savedLinkDao().insertLink(makeSavedLink(i, 1_000L + i))
        }

        val dispatcher = StatefulSyncDispatcher(failPushOnAttempt = 2)
        server.dispatcher = dispatcher

        val firstAttempt = newCoordinator(nowMs = { 5_000L }).syncSignedInAccountNow()
        assertTrue(firstAttempt.isFailure)
        assertEquals(2, dispatcher.pushAttemptCounter.get())
        assertEquals(0, dispatcher.pullAttemptCounter.get())
        assertEquals(500, dispatcher.pushRequests[0].getJSONArray("items").length())

        val midCp = db.intelligenceDao().getSyncCheckpoint(scope)!!
        assertEquals(0L, midCp.lastCursorMs)

        // Second attempt must only push the remaining 150 items and then pull cleanly.
        dispatcher.failPushOnAttempt = null
        val secondAttempt = newCoordinator(nowMs = { 6_000L }).syncSignedInAccountNow()
        assertTrue(secondAttempt.isSuccess)
        assertEquals(3, dispatcher.pushAttemptCounter.get())
        assertEquals(150, dispatcher.pushRequests[2].getJSONArray("items").length())
        assertEquals(650, dispatcher.storedByKey.size)
        assertEquals(2, dispatcher.pullAttemptCounter.get())
    }

    @Test
    fun outboundOver500Items_acrossAllEntityTypes_fullyDrainedWithoutTruncation() = runBlocking {
        signIn("uid-no-truncation")
        for (i in 0 until 200) {
            db.savedLinkDao().insertLink(makeSavedLink(i, 1_000L + i))
        }
        for (i in 0 until 180) {
            db.moviesDao().insertWatchlistItem(
                MovieWatchlistEntity(
                    compositeId = "moviebox:w_$i",
                    providerId = "moviebox",
                    titleId = "w_$i",
                    kind = "movie",
                    title = "Watchlist $i",
                    posterUrl = null,
                    backdropUrl = null,
                    releaseYear = 2024,
                    rating = 8.0,
                    genresCsv = "Drama",
                    summary = null,
                    sourceBadge = "LIVE_MOVIEBOX",
                    isPlayableHint = true,
                    addedAt = 2_000L + i
                )
            )
        }
        for (i in 0 until 120) {
            db.moviesDao().upsertWatchHistory(
                MovieWatchHistoryEntity(
                    historyKey = "moviebox:h_$i",
                    compositeId = "moviebox:h_$i",
                    providerId = "moviebox",
                    titleId = "h_$i",
                    kind = "movie",
                    title = "History $i",
                    episodeLabel = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    posterUrl = null,
                    backdropUrl = null,
                    positionMs = 1_000L,
                    durationMs = 5_000L,
                    lastWatchedAt = 3_000L + i
                )
            )
        }
        for (i in 0 until 150) {
            db.intelligenceDao().upsertTitleFeedback(
                TitleFeedbackEntity(
                    mediaKey = "moviebox:fb_$i",
                    compositeId = "moviebox:fb_$i",
                    providerId = "moviebox",
                    titleId = "fb_$i",
                    kind = "movie",
                    title = "Feedback $i",
                    reaction = TitleReaction.LIKE.name,
                    updatedAtMs = 4_000L + i
                )
            )
        }
        for (i in 0 until 80) {
            db.moviesDao().upsertHiddenTitle(
                HiddenTitleEntity(
                    mediaKey = "moviebox:hid_$i",
                    compositeId = "moviebox:hid_$i",
                    providerId = "moviebox",
                    titleId = "hid_$i",
                    kind = "movie",
                    title = "Hidden $i",
                    hiddenAt = 5_000L + i
                )
            )
        }

        val dispatcher = StatefulSyncDispatcher()
        server.dispatcher = dispatcher

        val res = newCoordinator(nowMs = { 10_000L }).syncSignedInAccountNow()
        assertTrue(res.isSuccess)
        assertEquals(2, dispatcher.pushAttemptCounter.get())
        assertEquals(730, dispatcher.storedByKey.size)
    }

    @Test
    fun pullLoop_drainsAllHasMorePages_withCursorToken_andAppliesAllItems() = runBlocking {
        signIn("uid-pull-loop")
        val dispatcher = StatefulSyncDispatcher(defaultPullPageLimit = 2)
        for (i in 0 until 5) {
            val env = JSONObject().apply {
                put("entityType", "saved_link")
                put("entityId", "link:remote_$i")
                put("updatedAtMs", 1_000L + (i * 100L))
                put("deleted", false)
                put("payload", JSONObject().apply {
                    put("originalUrl", "https://example.com/remote/$i")
                    put("normalizedUrl", "https://example.com/remote/$i")
                    put("title", "Remote $i")
                    put("domain", "example.com")
                    put("contentType", ContentType.WEBSITE.name)
                    put("createdAt", 1_000L + (i * 100L))
                    put("updatedAt", 1_000L + (i * 100L))
                })
            }
            dispatcher.storedByKey["saved_link:link:remote_$i"] = env
        }
        server.dispatcher = dispatcher

        val res = newCoordinator(nowMs = { 20_000L }).syncSignedInAccountNow()
        assertTrue(res.isSuccess)
        assertEquals(3, dispatcher.pullAttemptCounter.get())
        assertEquals(5, db.savedLinkDao().getAllLinksSnapshot().size)
    }

    @Test
    fun page2PullFailure_abortsBeforeCheckpointAdvance_andRollsBackHalfPull() = runBlocking {
        signIn("uid-pull-fail-p2")
        val scope = "account:uid-pull-fail-p2"
        val dispatcher = StatefulSyncDispatcher(defaultPullPageLimit = 2, failPullOnAttempt = 2)
        for (i in 0 until 4) {
            dispatcher.storedByKey["saved_link:link:half_$i"] = JSONObject().apply {
                put("entityType", "saved_link")
                put("entityId", "link:half_$i")
                put("updatedAtMs", 1_000L + (i * 100L))
                put("deleted", false)
                put("payload", JSONObject().apply {
                    put("originalUrl", "https://example.com/half/$i")
                    put("normalizedUrl", "https://example.com/half/$i")
                    put("title", "Half $i")
                    put("domain", "example.com")
                    put("contentType", ContentType.WEBSITE.name)
                    put("createdAt", 1_000L + (i * 100L))
                    put("updatedAt", 1_000L + (i * 100L))
                })
            }
        }
        server.dispatcher = dispatcher

        val failedRes = newCoordinator(nowMs = { 20_000L }).syncSignedInAccountNow()
        assertTrue(failedRes.isFailure)
        assertEquals(2, dispatcher.pullAttemptCounter.get())
        assertEquals(0, db.savedLinkDao().getAllLinksSnapshot().size)
        val cp = db.intelligenceDao().getSyncCheckpoint(scope)!!
        assertEquals(0L, cp.lastCursorMs)

        // Next sync succeeds cleanly and imports all 4 items.
        dispatcher.failPullOnAttempt = null
        val okRes = newCoordinator(nowMs = { 21_000L }).syncSignedInAccountNow()
        assertTrue(okRes.isSuccess)
        assertEquals(4, db.savedLinkDao().getAllLinksSnapshot().size)
    }

    @Test
    fun sameMillisecondBoundaryPagination_usesCursorToken_withoutSkippingItems() = runBlocking {
        signIn("uid-tie-pull")
        val dispatcher = StatefulSyncDispatcher(defaultPullPageLimit = 2)
        val identicalTs = 5_000L
        for (i in 0 until 5) {
            dispatcher.storedByKey["saved_link:link:tie_$i"] = JSONObject().apply {
                put("entityType", "saved_link")
                put("entityId", "link:tie_$i")
                put("updatedAtMs", identicalTs)
                put("deleted", false)
                put("payload", JSONObject().apply {
                    put("originalUrl", "https://example.com/tie/$i")
                    put("normalizedUrl", "https://example.com/tie/$i")
                    put("title", "Tie $i")
                    put("domain", "example.com")
                    put("contentType", ContentType.WEBSITE.name)
                    put("createdAt", identicalTs)
                    put("updatedAt", identicalTs)
                })
            }
        }
        server.dispatcher = dispatcher

        val res = newCoordinator(nowMs = { 10_000L }).syncSignedInAccountNow()
        assertTrue(res.isSuccess)
        assertEquals(3, dispatcher.pullAttemptCounter.get())
        assertEquals(5, db.savedLinkDao().getAllLinksSnapshot().size)
    }

    @Test
    fun serverClockAheadOfClient_doesNotSkipLocalDirtyWrites() = runBlocking {
        signIn("uid-clock-skew")
        val dispatcher = StatefulSyncDispatcher(forcedServerCursorMs = 900_000_000L)
        server.dispatcher = dispatcher

        val clock = AtomicLong(50_000L)
        val coord = newCoordinator(nowMs = { clock.get() })

        // First sync picks up serverCursorMs = 900_000_000L while local clock is 50_000L.
        assertTrue(coord.syncSignedInAccountNow().isSuccess)
        val cp = db.intelligenceDao().getSyncCheckpoint("account:uid-clock-skew")!!
        assertEquals(900_000_000L, cp.lastCursorMs)

        // Device saves an item at client clock 55_000L (< server cursor 900_000_000L).
        clock.set(55_000L)
        db.savedLinkDao().insertLink(makeSavedLink(99, 55_000L))

        assertTrue(coord.syncSignedInAccountNow().isSuccess)
        val pushedKeys = dispatcher.storedByKey.keys
        assertTrue(pushedKeys.any { it.startsWith("saved_link:") })
    }

    @Test
    fun concurrentLocalWriteDuringSync_staysQueuedForNextCycle() = runBlocking {
        signIn("uid-concurrent")
        db.savedLinkDao().insertLink(makeSavedLink(1, 10_000L))

        val clock = AtomicLong(10_000L)
        var injected = false
        val dispatcher = StatefulSyncDispatcher(
            onPushHandled = { _, _ ->
                if (!injected) {
                    injected = true
                    runBlocking {
                        db.savedLinkDao().insertLink(makeSavedLink(2, 10_005L))
                    }
                }
            }
        )
        server.dispatcher = dispatcher

        val coord = newCoordinator(nowMs = { clock.get() })
        assertTrue(coord.syncSignedInAccountNow().isSuccess)
        assertEquals(1, dispatcher.storedByKey.keys.count { it.startsWith("saved_link:") })

        // Second sync picks up the concurrent item stamped at 10_005L (>= outboundWatermarkMs=10_000L).
        clock.set(11_000L)
        assertTrue(coord.syncSignedInAccountNow().isSuccess)
        assertEquals(2, dispatcher.storedByKey.keys.count { it.startsWith("saved_link:") })
    }

    @Test
    fun retryAfterTimeout_reusesOperationId_forServerIdempotency() = runBlocking {
        signIn("uid-op-idemp")
        db.savedLinkDao().insertLink(makeSavedLink(1, 5_000L))

        val dispatcher = StatefulSyncDispatcher(failPushAfterStoringOnAttempt = 1)
        server.dispatcher = dispatcher

        val coord = newCoordinator(nowMs = { 6_000L })
        val failed = coord.syncSignedInAccountNow()
        assertTrue(failed.isFailure)

        dispatcher.failPushAfterStoringOnAttempt = null
        val retried = coord.syncSignedInAccountNow()
        assertTrue(retried.isSuccess)
        assertEquals(2, dispatcher.pushRequests.size)
        val op1 = dispatcher.pushRequests[0].optString("operationId")
        val op2 = dispatcher.pushRequests[1].optString("operationId")
        assertTrue(op1.isNotBlank())
        assertEquals(op1, op2)
    }

    @Test
    fun twoDeviceBidirectionalConvergence_viaStatefulCloudDispatcher() = runBlocking {
        signIn("uid-two-device")
        val dbDeviceB = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dispatcher = StatefulSyncDispatcher(defaultPullPageLimit = 2)
            server.dispatcher = dispatcher

            // Device A creates Link 1 & Watchlist 1; Device B creates Link 2 & updates Link 1 later.
            db.savedLinkDao().insertLink(makeSavedLink(1, 10_000L))
            dbDeviceB.savedLinkDao().insertLink(makeSavedLink(2, 11_000L))
            dbDeviceB.savedLinkDao().insertLink(makeSavedLink(1, 12_000L).copy(title = "Updated on Device B"))

            val coordA = newCoordinator(database = db, nowMs = { 10_000L })
            val coordB = newCoordinator(database = dbDeviceB, nowMs = { 12_000L })

            assertTrue(coordA.syncSignedInAccountNow().isSuccess)
            assertTrue(coordB.syncSignedInAccountNow().isSuccess)
            // Second pass on A pulls B's items (plus the newer title for link 1).
            assertTrue(
                newCoordinator(database = db, nowMs = { 13_000L }).syncSignedInAccountNow().isSuccess
            )

            val linksA = db.savedLinkDao().getAllLinksSnapshot().associateBy { it.normalizedUrl }
            val linksB = dbDeviceB.savedLinkDao().getAllLinksSnapshot().associateBy { it.normalizedUrl }
            assertEquals(linksA.keys, linksB.keys)
            assertEquals(2, linksA.size)
            assertEquals("Updated on Device B", linksA["https://example.com/articles/item-1"]?.title)
            assertEquals("Updated on Device B", linksB["https://example.com/articles/item-1"]?.title)
        } finally {
            dbDeviceB.close()
        }
    }

    @Test
    fun userPreferences_timestampStability_andAccountIsolationPreserved() = runBlocking {
        signIn("uid-prefs-stable")
        prefsRepo.setUserName("Timi")
        val dispatcher = StatefulSyncDispatcher()
        server.dispatcher = dispatcher

        val coord = newCoordinator(nowMs = { 10_000L })
        assertTrue(coord.syncSignedInAccountNow().isSuccess)
        val firstPushItems = dispatcher.pushRequests[0].getJSONArray("items")
        var firstPrefsTs = -1L
        for (i in 0 until firstPushItems.length()) {
            val env = firstPushItems.getJSONObject(i)
            if (env.getString("entityType") == "user_preferences") {
                firstPrefsTs = env.getLong("updatedAtMs")
            }
        }
        assertEquals(10_000L, firstPrefsTs)

        // Even after clock advances, unchanged user_preferences is not re-stamped with a brand-new clock.
        assertTrue(newCoordinator(nowMs = { 99_000L }).syncSignedInAccountNow().isSuccess)
        val secondPushItems = dispatcher.pushRequests[1].getJSONArray("items")
        assertEquals(0, secondPushItems.length())

        // Stale remote user_preferences must NOT clobber newer local name.
        dispatcher.storedByKey["user_preferences:global"] = JSONObject().apply {
            put("entityType", "user_preferences")
            put("entityId", "global")
            put("updatedAtMs", 5_000L)
            put("deleted", false)
            put("payload", JSONObject().apply { put("userName", "StaleName") })
        }
        assertTrue(newCoordinator(nowMs = { 100_000L }).syncSignedInAccountNow().isSuccess)
        assertEquals("Timi", prefsRepo.userPreferencesFlow.first().userName)

        // Switching account scope keeps separate checkpoint cleanly.
        signIn("uid-second-account")
        assertTrue(newCoordinator(nowMs = { 101_000L }).syncSignedInAccountNow().isSuccess)
        assertNotNull(db.intelligenceDao().getSyncCheckpoint("account:uid-prefs-stable"))
        assertNotNull(db.intelligenceDao().getSyncCheckpoint("account:uid-second-account"))
    }

    @Test
    fun pendingSignals_drainMultipleBatchesWithinBound_andPropagateFailure() = runBlocking {
        val signalBatches = CopyOnWriteArrayList<Int>()
        var failSignalsWithStatus: Int? = null
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    path.startsWith("/ei/v2/signals/batch") -> {
                        val failCode = failSignalsWithStatus
                        if (failCode != null) {
                            MockResponse().setResponseCode(failCode).setBody("""{"detail":"signal outage"}""")
                        } else {
                            val obj = JSONObject(request.body.readUtf8())
                            val events = obj.optJSONArray("events") ?: JSONArray()
                            signalBatches.add(events.length())
                            MockResponse().setResponseCode(200).setBody(
                                JSONObject().apply {
                                    put("accepted", events.length())
                                    put("deduplicated", 0)
                                    put("profileVersion", 3)
                                    put("profile", emptyProfileJson(version = 3))
                                }.toString()
                            )
                        }
                    }
                    path.startsWith("/ei/v2/sync/push") -> MockResponse().setResponseCode(200).setBody(
                        JSONObject().apply {
                            put("scopeKey", "user:uid-signal-test")
                            put("serverCursorMs", 60_000L)
                            put("appliedItems", 0)
                            put("acceptedSignals", 0)
                            put("profileVersion", 3)
                            put("profile", emptyProfileJson(version = 3))
                        }.toString()
                    )
                    path.startsWith("/ei/v2/sync/pull") -> MockResponse().setResponseCode(200).setBody(
                        JSONObject().apply {
                            put("scopeKey", "user:uid-signal-test")
                            put("serverCursorMs", 60_000L)
                            put("hasMore", false)
                            put("items", JSONArray())
                        }.toString()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val iDao = db.intelligenceDao()
        val batchSignals = (1..250).map { idx ->
            IntelligenceSignalEntity(
                eventId = "sig-$idx",
                accountScope = "guest",
                signalType = "TITLE_VIEWED",
                surfaceScope = "MOVIES",
                targetKey = "moviebox:m_$idx",
                topicsCsv = "genre:action",
                isMediaCue = true,
                strength = 1.0,
                createdAtMs = 1_000L + idx
            )
        }
        iDao.insertSignals(batchSignals)

        // Bounded drain at 2 batches -> syncs 200 signals and leaves 50 PENDING for next cycle
        val boundedRes = newCoordinator(maxSignalBatchesPerSync = 2).syncPendingSignalsNow()
        assertTrue(boundedRes.isSuccess)
        assertEquals(200, boundedRes.getOrThrow())
        assertEquals(listOf(100, 100), signalBatches.toList())
        assertEquals(50, iDao.getPendingSignalsForSync(limit = 100).size)

        // Default drain empties remaining 50
        val remainderRes = newCoordinator().syncPendingSignalsNow()
        assertTrue(remainderRes.isSuccess)
        assertEquals(50, remainderRes.getOrThrow())
        assertEquals(0, iDao.getPendingSignalsForSync(limit = 100).size)

        // Signal push failure must propagate through runBackgroundSync() AND syncSignedInAccountNow()
        iDao.insertSignal(
            IntelligenceSignalEntity(
                eventId = "sig-fail-prop",
                accountScope = "guest",
                signalType = "TITLE_LIKE",
                surfaceScope = "MOVIES",
                targetKey = "moviebox:m_999",
                topicsCsv = "genre:drama",
                isMediaCue = true,
                strength = 1.0,
                createdAtMs = 5_000L
            )
        )
        failSignalsWithStatus = 503

        val guestBgRes = newCoordinator().runBackgroundSync()
        assertTrue(guestBgRes.isFailure)

        signIn("uid-signal-test")
        // Guest signal must stay isolated from the newly signed-in account scope
        val emptySignedInRes = newCoordinator().syncPendingSignalsNow()
        assertTrue(emptySignedInRes.isSuccess)
        assertEquals(0, emptySignedInRes.getOrNull())

        iDao.insertSignal(
            IntelligenceSignalEntity(
                eventId = "sig-fail-signed-in",
                accountScope = "account:uid-signal-test",
                signalType = "TITLE_LIKE",
                surfaceScope = "MOVIES",
                targetKey = "moviebox:m_998",
                topicsCsv = "genre:drama",
                isMediaCue = true,
                strength = 1.0,
                createdAtMs = 5_100L
            )
        )
        val signedInBgRes = newCoordinator().runBackgroundSync()
        assertTrue(signedInBgRes.isFailure)
        val signedInNowRes = newCoordinator().syncSignedInAccountNow()
        assertTrue(signedInNowRes.isFailure)
        assertEquals(1, iDao.getPendingSignalsForSyncByScope("account:uid-signal-test", limit = 10).size)
    }

    @Test
    fun signalErrorClassification_separatesRetryableAuthAndPermanentValidation_andWorkerOutcome() = runBlocking {
        var responseCode = 503
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.path?.startsWith("/ei/v2/signals/batch") == true) {
                    MockResponse().setResponseCode(responseCode).setBody("""{"detail":"err_$responseCode"}""")
                } else {
                    MockResponse().setResponseCode(404)
                }
            }
        }

        // 503/429/408/IOException -> retryable; 401/403 -> auth permanent for worker; 400/422 -> permanent validation
        assertEquals(EiSyncCoordinator.SyncFailureKind.RETRYABLE, EiSyncCoordinator.classifySyncFailure(EiClientHttpException(503, "down")))
        assertEquals(EiSyncCoordinator.SyncFailureKind.RETRYABLE, EiSyncCoordinator.classifySyncFailure(EiClientHttpException(429, "rate")))
        assertEquals(EiSyncCoordinator.SyncFailureKind.RETRYABLE, EiSyncCoordinator.classifySyncFailure(java.net.SocketTimeoutException("timeout")))
        assertEquals(EiSyncCoordinator.SyncFailureKind.AUTH_REQUIRED, EiSyncCoordinator.classifySyncFailure(EiClientHttpException(401, "unauth")))
        assertEquals(EiSyncCoordinator.SyncFailureKind.AUTH_REQUIRED, EiSyncCoordinator.classifySyncFailure(EiClientHttpException(403, "forbidden")))
        assertEquals(EiSyncCoordinator.SyncFailureKind.PERMANENT_VALIDATION, EiSyncCoordinator.classifySyncFailure(EiClientHttpException(400, "bad")))
        assertEquals(EiSyncCoordinator.SyncFailureKind.PERMANENT_VALIDATION, EiSyncCoordinator.classifySyncFailure(EiClientHttpException(422, "unprocessable")))

        assertEquals(
            ListenableWorker.Result.retry(),
            EiSyncWorker.decideWorkerResult(kotlin.Result.failure(EiClientHttpException(503, "down")), runAttemptCount = 0)
        )
        assertEquals(
            ListenableWorker.Result.failure(),
            EiSyncWorker.decideWorkerResult(kotlin.Result.failure(EiClientHttpException(503, "down")), runAttemptCount = 3)
        )
        assertEquals(
            ListenableWorker.Result.failure(),
            EiSyncWorker.decideWorkerResult(kotlin.Result.failure(EiClientHttpException(401, "unauth")), runAttemptCount = 0)
        )
        assertEquals(
            ListenableWorker.Result.failure(),
            EiSyncWorker.decideWorkerResult(kotlin.Result.failure(EiClientHttpException(400, "bad")), runAttemptCount = 0)
        )

        val iDao = db.intelligenceDao()
        iDao.insertSignal(
            IntelligenceSignalEntity(
                eventId = "sig-401",
                accountScope = "guest",
                signalType = "TITLE_VIEWED",
                surfaceScope = "MOVIES",
                targetKey = "moviebox:m_401",
                topicsCsv = "",
                isMediaCue = true,
                strength = 1.0,
                createdAtMs = 1_000L
            )
        )
        responseCode = 401
        val res401 = newCoordinator().syncPendingSignalsNow()
        assertTrue(res401.isFailure)
        // Auth failure increments syncAttempts once so re-auth can still upload later
        val after401 = iDao.getPendingSignalsForSync(limit = 10)
        assertEquals(1, after401.size)
        assertEquals(1, after401.first().syncAttempts)

        // 400 validation failure permanently exhausts signal retry attempts
        responseCode = 400
        val res400 = newCoordinator().syncPendingSignalsNow()
        assertTrue(res400.isFailure)
        assertTrue(iDao.getPendingSignalsForSync(limit = 10).isEmpty())
    }

    @Test
    fun inboundPull_hittingMaxPullPagesOrStalledCursor_failsSafelyWithoutAdvancingCheckpoint() = runBlocking {
        signIn("uid-pull-limit")
        val iDao = db.intelligenceDao()
        iDao.upsertSyncCheckpoint(
            SyncCheckpointEntity(
                accountScope = "account:uid-pull-limit",
                lastCursorMs = 1_000L,
                lastSyncAttemptMs = 1_000L,
                lastSyncSuccessMs = 1_000L,
                pendingTombstonesJson = "{}"
            )
        )

        var stallCursor = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return when {
                    path.startsWith("/ei/v2/sync/push") -> MockResponse().setResponseCode(200).setBody(
                        JSONObject().apply {
                            put("scopeKey", "user:uid-pull-limit")
                            put("serverCursorMs", 1_000L)
                            put("appliedItems", 0)
                            put("acceptedSignals", 0)
                            put("profileVersion", 1)
                            put("profile", emptyProfileJson("user:uid-pull-limit", 1))
                        }.toString()
                    )
                    path.startsWith("/ei/v2/sync/pull") -> {
                        val url = request.requestUrl!!
                        val cursorToken = url.queryParameter("cursor_token")
                        val pageIdx = cursorToken?.removePrefix("tok_")?.toIntOrNull() ?: 1
                        val linkPayload = JSONObject().apply {
                            put("originalUrl", "https://example.com/page-$pageIdx")
                            put("normalizedUrl", "https://example.com/page-$pageIdx")
                            put("title", "Page $pageIdx")
                            put("domain", "example.com")
                            put("contentType", "WEBSITE")
                            put("createdAt", 1_000L + pageIdx)
                            put("updatedAt", 1_000L + pageIdx)
                        }
                        MockResponse().setResponseCode(200).setBody(
                            JSONObject().apply {
                                put("scopeKey", "user:uid-pull-limit")
                                put("serverCursorMs", if (stallCursor) 1_000L else 1_000L + pageIdx * 100L)
                                put("hasMore", true)
                                if (!stallCursor) put("nextCursorToken", "tok_${pageIdx + 1}")
                                put("items", JSONArray().put(
                                    JSONObject().apply {
                                        put("entityType", "saved_link")
                                        put("entityId", "link:page-$pageIdx")
                                        put("updatedAtMs", 1_000L + pageIdx)
                                        put("deleted", false)
                                        put("payload", linkPayload)
                                    }
                                ))
                            }.toString()
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        // Case 1: maxPullPages = 2 reached while hasMore=true -> must fail and preserve cursor 1_000L + empty Room table
        val limitFail = newCoordinator(maxPullPages = 2).syncSignedInAccountNow()
        assertTrue(limitFail.isFailure)
        assertEquals(1_000L, iDao.getSyncCheckpoint("account:uid-pull-limit")?.lastCursorMs)
        assertTrue(db.savedLinkDao().getAllLinksSnapshot().isEmpty())

        // Case 2: Backend returns hasMore=true with stalled cursor -> must fail and preserve cursor 1_000L
        stallCursor = true
        val stallFail = newCoordinator(maxPullPages = 50).syncSignedInAccountNow()
        assertTrue(stallFail.isFailure)
        assertEquals(1_000L, iDao.getSyncCheckpoint("account:uid-pull-limit")?.lastCursorMs)
        assertTrue(db.savedLinkDao().getAllLinksSnapshot().isEmpty())
    }

    @Test
    fun durableDeletionTombstones_propagateAcrossAllEntityTypesWithoutResurrection() = runBlocking {
        signIn("uid-tombstone-e2e")
        val dbDeviceB = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dispatcher = StatefulSyncDispatcher(defaultPullPageLimit = 50)
            server.dispatcher = dispatcher

            var clockMs = 10_000L
            fun createRepos(targetDb: LaterboxDatabase): Triple<CollectionRepository, LinkRepository, Pair<UserUnderstandingRepository, MoviesRepositoryImpl>> {
                val iDao = targetDb.intelligenceDao()
                val colRepo = CollectionRepository(targetDb.collectionDao(), iDao, nowMs = { clockMs })
                val linkRepo = LinkRepository(targetDb.savedLinkDao(), intelligenceDao = iDao, nowMs = { clockMs })
                val understandingRepo = UserUnderstandingRepository(
                    intelligenceDao = iDao,
                    userPreferencesRepository = prefsRepo,
                    moviesDao = targetDb.moviesDao(),
                    savedLinkDao = targetDb.savedLinkDao(),
                    nowMs = { clockMs }
                )
                val okHttp = OkHttpClient()
                val moviesRepo = MoviesRepositoryImpl(
                    moviesDao = targetDb.moviesDao(),
                    internetArchiveProvider = InternetArchiveMoviesProvider(okHttp, "http://127.0.0.1"),
                    tvMazeProvider = TvMazeSeriesProvider(okHttp, "http://127.0.0.1"),
                    tmdbProvider = TmdbOptionalMoviesProvider(okHttp, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
                    fixtureProvider = DevelopmentMoviesFixtureProvider(),
                    nowMs = { clockMs },
                    intelligenceDao = iDao
                )
                return Triple(colRepo, linkRepo, understandingRepo to moviesRepo)
            }

            val (colRepoA, linkRepoA, pairA) = createRepos(db)
            val (understandingA, moviesRepoA) = pairA
            val (_, _, pairB) = createRepos(dbDeviceB)
            val (_, _) = pairB

            val m1 = MovieTitleSummary(
                id = "m_1",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Arrival",
                genres = listOf("Sci-Fi")
            )
            val mHidden = MovieTitleSummary(
                id = "m_h1",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Hidden Film"
            )

            // 1. Device A creates items across every synced deletable entity type
            val colId = colRepoA.createCollection("Favorites")
            val linkId = linkRepoA.saveLink(originalUrl = "https://example.com/article-tomb", title = "Article Tomb", autoFetchMetadata = false)
            assertTrue(linkId > 0)
            assertTrue(moviesRepoA.toggleWatchlist(m1))
            moviesRepoA.markWatched(m1, durationMs = 120_000L)
            understandingA.setTitleReaction(m1, TitleReaction.LIKE, timestampMs = clockMs)
            moviesRepoA.setTitleHidden(mHidden, hidden = true)
            understandingA.recordSuggestionDismissal(
                SuggestionDismissalType.PICK_BACK_UP,
                linkId,
                "https://example.com/article-tomb",
                timestampMs = clockMs
            )

            // Device A pushes, Device B pulls all 7 entities
            assertTrue(newCoordinator(database = db, nowMs = { clockMs }).syncSignedInAccountNow().isSuccess)
            assertTrue(newCoordinator(database = dbDeviceB, nowMs = { clockMs }).syncSignedInAccountNow().isSuccess)

            assertEquals(1, dbDeviceB.collectionDao().getCollectionsSnapshot().size)
            assertEquals(1, dbDeviceB.savedLinkDao().getAllLinksSnapshot().size)
            assertEquals(1, dbDeviceB.moviesDao().getWatchlistSnapshot().size)
            assertEquals(1, dbDeviceB.moviesDao().getWatchHistorySnapshot(50).size)
            assertEquals(1, dbDeviceB.intelligenceDao().getAllTitleFeedbackSnapshot().size)
            assertEquals(1, dbDeviceB.moviesDao().getHiddenTitlesSnapshot().size)
            assertEquals(1, dbDeviceB.intelligenceDao().getAllDismissalsSnapshot().size)

            // 2. Device A deletes/unhides/clears all 7 items at t = 20_000L
            clockMs = 20_000L
            colRepoA.deleteCollection(colId)
            linkRepoA.deleteLink(linkId)
            assertFalse(moviesRepoA.toggleWatchlist(m1))
            moviesRepoA.deleteViewingHistoryEntry("moviebox:m_1:0:0")
            understandingA.setTitleReaction(m1, null, timestampMs = clockMs)
            moviesRepoA.setTitleHidden(mHidden, hidden = false)
            understandingA.clearSuggestionDismissal(SuggestionDismissalType.PICK_BACK_UP, "https://example.com/article-tomb")

            val recordedTombstones = db.intelligenceDao().getAllSyncTombstonesSnapshot()
            assertEquals(7, recordedTombstones.size)

            // Simulate push failure -> tombstones must remain durable locally
            dispatcher.failPushOnAttempt = dispatcher.pushAttemptCounter.get() + 1
            assertTrue(newCoordinator(database = db, nowMs = { clockMs }).syncSignedInAccountNow().isFailure)
            assertEquals(7, db.intelligenceDao().getAllSyncTombstonesSnapshot().size)

            // Recover & Device A pushes tombstones -> local tombstones are cleaned after ack
            dispatcher.failPushOnAttempt = null
            clockMs = 21_000L
            assertTrue(newCoordinator(database = db, nowMs = { clockMs }).syncSignedInAccountNow().isSuccess)
            assertTrue(db.intelligenceDao().getAllSyncTombstonesSnapshot().isEmpty())

            // Device B pulls tombstones -> all 7 deleted on Device B
            assertTrue(newCoordinator(database = dbDeviceB, nowMs = { clockMs }).syncSignedInAccountNow().isSuccess)

            assertTrue(dbDeviceB.collectionDao().getCollectionsSnapshot().isEmpty())
            assertTrue(dbDeviceB.savedLinkDao().getAllLinksSnapshot().isEmpty())
            assertTrue(dbDeviceB.moviesDao().getWatchlistSnapshot().isEmpty())
            assertTrue(dbDeviceB.moviesDao().getWatchHistorySnapshot(50).isEmpty())
            assertTrue(dbDeviceB.intelligenceDao().getAllTitleFeedbackSnapshot().isEmpty())
            assertTrue(dbDeviceB.moviesDao().getHiddenTitlesSnapshot().isEmpty())
            assertTrue(dbDeviceB.intelligenceDao().getAllDismissalsSnapshot().isEmpty())

            // 3. Re-sync both devices to verify ZERO resurrection
            clockMs = 25_000L
            assertTrue(newCoordinator(database = db, nowMs = { clockMs }).syncSignedInAccountNow().isSuccess)
            assertTrue(newCoordinator(database = dbDeviceB, nowMs = { clockMs }).syncSignedInAccountNow().isSuccess)

            assertTrue(db.collectionDao().getCollectionsSnapshot().isEmpty())
            assertTrue(db.savedLinkDao().getAllLinksSnapshot().isEmpty())
            assertTrue(db.moviesDao().getWatchlistSnapshot().isEmpty())
            assertTrue(db.moviesDao().getWatchHistorySnapshot(50).isEmpty())
            assertTrue(db.intelligenceDao().getAllTitleFeedbackSnapshot().isEmpty())
            assertTrue(db.moviesDao().getHiddenTitlesSnapshot().isEmpty())
            assertTrue(db.intelligenceDao().getAllDismissalsSnapshot().isEmpty())
            assertTrue(dbDeviceB.collectionDao().getCollectionsSnapshot().isEmpty())
            assertTrue(dbDeviceB.savedLinkDao().getAllLinksSnapshot().isEmpty())
            assertTrue(dbDeviceB.moviesDao().getWatchlistSnapshot().isEmpty())
            assertTrue(dbDeviceB.moviesDao().getWatchHistorySnapshot(50).isEmpty())
            assertTrue(dbDeviceB.intelligenceDao().getAllTitleFeedbackSnapshot().isEmpty())
            assertTrue(dbDeviceB.moviesDao().getHiddenTitlesSnapshot().isEmpty())
            assertTrue(dbDeviceB.intelligenceDao().getAllDismissalsSnapshot().isEmpty())

            // 4. Re-adding on Device A clears tombstone and propagates to Device B without older tombstone deleting it
            clockMs = 30_000L
            colRepoA.createCollection("Favorites")
            assertTrue(moviesRepoA.toggleWatchlist(m1))
            assertTrue(newCoordinator(database = db, nowMs = { clockMs }).syncSignedInAccountNow().isSuccess)
            assertTrue(newCoordinator(database = dbDeviceB, nowMs = { clockMs }).syncSignedInAccountNow().isSuccess)
            assertEquals(1, dbDeviceB.collectionDao().getCollectionsSnapshot().size)
            assertEquals(1, dbDeviceB.moviesDao().getWatchlistSnapshot().size)
        } finally {
            dbDeviceB.close()
        }
    }
}
