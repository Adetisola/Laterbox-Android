package com.laterbox.app.intelligence

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.data.local.entity.SyncCheckpointEntity
import com.laterbox.app.data.local.entity.TitleFeedbackEntity
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.preferences.ThemeMode
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.MetadataStatus
import com.laterbox.app.movies.data.local.entity.HiddenTitleEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchlistEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
        prefsRepo = UserPreferencesRepository(context)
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
        nowMs: () -> Long = { 50_000L }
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
            nowMs = nowMs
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
}
