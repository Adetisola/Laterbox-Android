package com.laterbox.app.reminders.intelligence

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.reminders.NotificationCategory
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationTelemetryClientTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("laterbox_notif_telemetry_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun postsPrivacySafePayloadWithInstallIdOnlyAndStrictSuppressionMapping() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"acceptedCount":1,"skippedDuplicates":0,"paused":false}"""))
        val client = NotificationTelemetryClient(
            appContext = context,
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            authHeaderProvider = { "X-Firebase-AppCheck" to "token-123" },
            installIdProvider = { "inst_12345678" },
            remoteCollectionEnabledProvider = { true },
            versionCode = 228,
            autoDispatchOnRecord = true,
        )

        client.recordNow(
            category = NotificationCategory.MOVIES_CONTINUE_WATCHING,
            outcome = NotificationTelemetryOutcome.SUPPRESSED,
            suppressionReason = "toggle_disabled",
            relevanceScore = 0.62,
            fatigueScore = 0.5,
            localHour = 14,
            explanation = "recent_activity",
            timestampMs = 1_750_000_000_000L,
            eventId = "ev_privacy_1",
        )

        val req = server.takeRequest()
        assertEquals("/notifications/v1/events", req.path)
        assertEquals("token-123", req.getHeader("X-Firebase-AppCheck"))
        val body = JSONObject(req.body.readUtf8())
        val events = body.getJSONArray("events")
        assertEquals(1, events.length())
        val ev = events.getJSONObject(0)
        assertEquals("ev_privacy_1", ev.getString("eventId"))
        assertEquals("inst_12345678", ev.getString("installId"))
        assertEquals(228, ev.getInt("versionCode"))
        assertEquals("movies_tv", ev.getString("domain"))
        assertEquals("movies_resume", ev.getString("category"))
        assertEquals(3, ev.getInt("tier"))
        assertEquals("suppressed", ev.getString("outcome"))
        assertEquals("feature_disabled", ev.getString("suppressionReason"))
        assertFalse(ev.has("title"))
        assertFalse(ev.has("userId"))
        assertFalse(ev.has("email"))
        assertEquals(0, client.queuedCountForTest())
    }

    @Test
    fun respectsAnalyticsCollectionEnabledFalse_andQueuesOfflineAcrossRestartsInMax50Batches() = runBlocking {
        var collectionEnabled = false
        val baseUrl = server.url("/").toString().trimEnd('/')
        val disabledClient = NotificationTelemetryClient(
            appContext = context,
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "tok" },
            installIdProvider = { "inst_abc123" },
            remoteCollectionEnabledProvider = { collectionEnabled },
            autoDispatchOnRecord = true,
        )
        disabledClient.recordNow(
            category = NotificationCategory.MOVIES_WATCHLIST,
            outcome = NotificationTelemetryOutcome.POSTED,
            timestampMs = 1_750_000_000_000L,
        )
        assertEquals(0, server.requestCount)
        assertEquals(0, disabledClient.queuedCountForTest())

        // Now enabled with autoDispatchOnRecord=false -> persists 55 events across new client instance
        collectionEnabled = true
        val offlineClient = NotificationTelemetryClient(
            appContext = context,
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "tok" },
            installIdProvider = { "inst_abc123" },
            remoteCollectionEnabledProvider = { true },
            autoDispatchOnRecord = false,
        )
        repeat(55) { idx ->
            offlineClient.recordNow(
                category = NotificationCategory.MOVIES_WATCHLIST,
                outcome = NotificationTelemetryOutcome.POSTED,
                timestampMs = 1_750_000_000_000L + idx,
                eventId = "ev_batch_$idx",
            )
        }
        assertEquals(55, offlineClient.queuedCountForTest())

        // Recreate client after simulated process restart; enqueue two 200 responses for 50 + 5 batch flush
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"acceptedCount":50,"paused":false}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"acceptedCount":5,"paused":false}"""))
        val restartedClient = NotificationTelemetryClient(
            appContext = context,
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "tok" },
            installIdProvider = { "inst_abc123" },
            remoteCollectionEnabledProvider = { true },
            autoDispatchOnRecord = false,
        )
        restartedClient.flushOfflineQueue()
        assertEquals(0, restartedClient.queuedCountForTest())
        val req1 = JSONObject(server.takeRequest().body.readUtf8())
        val req2 = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals(50, req1.getJSONArray("events").length())
        assertEquals(5, req2.getJSONArray("events").length())
    }

    @Test
    fun refreshesAuthOn401_andMapsAllGovernorSuppressionReasons() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"acceptedCount":1,"paused":false}"""))
        var refreshed = false
        val client = NotificationTelemetryClient(
            appContext = context,
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            authHeaderProvider = { force ->
                if (force) {
                    refreshed = true
                    "X-Firebase-AppCheck" to "fresh-token"
                } else {
                    "X-Firebase-AppCheck" to "stale-token"
                }
            },
            installIdProvider = { "inst_refresh" },
            autoDispatchOnRecord = true,
        )
        client.recordNow(
            category = NotificationCategory.SMART_DIGEST,
            outcome = NotificationTelemetryOutcome.OPENED,
            timestampMs = 1_750_000_000_000L,
            eventId = "ev_auth_1",
        )
        assertTrue(refreshed)
        assertEquals(2, server.requestCount)
        assertEquals("stale-token", server.takeRequest().getHeader("X-Firebase-AppCheck"))
        assertEquals("fresh-token", server.takeRequest().getHeader("X-Firebase-AppCheck"))
        assertEquals(0, client.queuedCountForTest())

        for (raw in listOf("toggle_disabled", "wakeup_burst_cap", "swipe_backoff", "category_cooldown", "health_cooldown", "global_paused", "domain_disabled", "low_relevance", "timing_deferred", "quiet_hours", "daily_cap", "spacing_cooldown")) {
            val mapped = NotificationTelemetryClient.mapSuppressionReason(raw)
            assertTrue("Unmapped reason $raw -> $mapped", mapped in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS)
        }
    }

    @Test
    fun debouncedBatchingCoalescesEventsIntoSinglePost_and429EnforcesBackoff() = runBlocking {
        val baseUrl = server.url("/").toString().trimEnd('/')
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"acceptedCount":3,"paused":false}"""))

        val batchedClient = NotificationTelemetryClient(
            appContext = context,
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "tok" },
            installIdProvider = { "inst_batch_123" },
            autoDispatchOnRecord = true,
            batchFlushDelayMs = 80L,
            batchFlushThreshold = 10,
        )

        repeat(3) { idx ->
            batchedClient.recordNow(
                category = NotificationCategory.MOVIES_WATCHLIST,
                outcome = NotificationTelemetryOutcome.POSTED,
                timestampMs = 1_750_000_000_000L + idx,
                eventId = "ev_debounced_$idx",
            )
        }
        val req = server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)
        assertTrue(req != null)
        kotlinx.coroutines.delay(120L)
        assertEquals(1, server.requestCount)
        assertEquals(3, JSONObject(req!!.body.readUtf8()).getJSONArray("events").length())
        assertEquals(0, batchedClient.queuedCountForTest())

        // 429 triggers 5-minute backoff
        context.getSharedPreferences("laterbox_notif_telemetry_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        var nowMs = 1_750_000_100_000L
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"detail":"quota exceeded"}"""))
        val backoffClient = NotificationTelemetryClient(
            appContext = context,
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { baseUrl },
            authHeaderProvider = { "X-Firebase-AppCheck" to "tok" },
            installIdProvider = { "inst_429_123" },
            autoDispatchOnRecord = true,
            batchFlushDelayMs = 0L,
            clockMs = { nowMs },
        )
        backoffClient.recordNow(
            category = NotificationCategory.SMART_DIGEST,
            outcome = NotificationTelemetryOutcome.EVALUATED,
            timestampMs = nowMs,
            eventId = "ev_429_1",
        )
        assertEquals(2, server.requestCount)
        server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(1, backoffClient.queuedCountForTest())

        // Second event inside 5-minute backoff must buffer locally without hitting server
        backoffClient.recordNow(
            category = NotificationCategory.SMART_DIGEST,
            outcome = NotificationTelemetryOutcome.POSTED,
            timestampMs = nowMs + 10_000L,
            eventId = "ev_429_2",
        )
        assertEquals(2, server.requestCount)
        assertEquals(2, backoffClient.queuedCountForTest())

        // Advance past 5-minute backoff -> flush drains both events
        nowMs += 300_001L
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"acceptedCount":2,"paused":false}"""))
        backoffClient.flushOfflineQueue()
        assertEquals(3, server.requestCount)
        val retryReq = server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS)!!
        assertEquals(2, JSONObject(retryReq.body.readUtf8()).getJSONArray("events").length())
        assertEquals(0, backoffClient.queuedCountForTest())
    }
}
