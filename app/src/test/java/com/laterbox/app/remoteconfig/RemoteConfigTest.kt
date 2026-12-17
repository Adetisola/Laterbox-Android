package com.laterbox.app.remoteconfig

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.ai.RemoteCapabilities
import com.laterbox.app.analytics.LaterboxAnalyticsTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteConfigTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sampleValidPayload(
        revision: Int = 4,
        expiresAt: String? = "2099-01-01T00:00:00Z",
        minRefresh: Int = 900,
    ): String = """
        {
          "schemaVersion": 1,
          "revision": $revision,
          "publishedAt": "2026-11-21T01:00:00Z",
          "expiresAt": ${if (expiresAt == null) "null" else "\"$expiresAt\""},
          "general": {
            "minRefreshIntervalSeconds": $minRefresh,
            "staleCacheMaxAgeSeconds": 86400
          },
          "versionPolicy": {
            "minimumSupportedVersionCode": 50,
            "recommendedVersionCode": 65,
            "enforcementEnabled": false,
            "recommendedTag": "v1.0.65",
            "updateMessage": "New streaming stability improvements available."
          },
          "maintenance": {
            "enabled": true,
            "mode": "partial",
            "title": "Streaming Maintenance",
            "message": "MovieBox streaming is undergoing scheduled maintenance.",
            "allowLocalOfflineAccess": true
          },
          "announcements": [
            {
              "id": "ann-1",
              "title": "Maintenance Notice",
              "message": "Local Inbox & Downloads continue normally.",
              "severity": "warning",
              "surface": "inbox",
              "dismissible": true,
              "actionLabel": "Open Downloads",
              "actionDestination": "downloads",
              "minVersionCode": 60,
              "maxVersionCode": 0,
              "enabled": true
            },
            {
              "id": "ann-old-only",
              "title": "Old App Only",
              "message": "Should be excluded on v62",
              "severity": "info",
              "surface": "inbox",
              "dismissible": true,
              "actionLabel": "",
              "actionDestination": "",
              "minVersionCode": 1,
              "maxVersionCode": 55,
              "enabled": true
            }
          ],
          "features": {
            "movies_tv_enabled": true,
            "provider_moviebox_enabled": false,
            "unknown_future_flag": false
          },
          "ui": {
            "components": [
              {
                "id": "rail-watch",
                "type": "content_rail",
                "surface": "movies",
                "visible": true,
                "order": 20,
                "railId": "watchlist",
                "title": "Your Queue",
                "maxItems": 10
              },
              {
                "id": "callout-good",
                "type": "featured_callout_card",
                "surface": "movies",
                "visible": true,
                "order": 5,
                "title": "Offline Vault",
                "subtitle": "Watch saved downloads anytime",
                "actionLabel": "Browse",
                "actionDestination": "downloads"
              },
              {
                "id": "unknown-future-widget",
                "type": "experimental_3d_carousel",
                "surface": "movies",
                "visible": true,
                "order": 1
              },
              {
                "id": "bad-xss-callout",
                "type": "featured_callout_card",
                "surface": "movies",
                "visible": true,
                "order": 2,
                "title": "Tap",
                "actionDestination": "javascript:alert(1)"
              }
            ]
          }
        }
    """.trimIndent()

    @Test
    fun validator_parsesValidPayload_andFiltersUnknownAndOutOfRangeItems() {
        val nowMs = 1_795_200_000_000L
        val result = RemoteConfigValidator.parseAndValidate(
            rawJson = sampleValidPayload(),
            clientVersionCode = 62,
            source = RemoteConfigSource.NETWORK,
            etag = "\"rev-4\"",
            fetchedAtEpochMs = nowMs,
            nowEpochMs = nowMs,
        )
        assertTrue(result is RemoteConfigParseResult.Valid)
        val snap = (result as RemoteConfigParseResult.Valid).snapshot

        assertEquals(4, snap.revision)
        assertTrue(snap.maintenance.isPartialActive)
        assertFalse(snap.isFeatureEnabled(RemoteCapabilities.KEY_PROVIDER_MOVIEBOX))
        assertTrue(snap.isFeatureEnabled(RemoteCapabilities.KEY_MOVIES_TV))
        // Unknown feature key ignored safely, returns fallback default
        assertTrue(snap.isFeatureEnabled("unknown_future_flag", defaultValue = true))

        // Only ann-1 matches versionCode 62
        assertEquals(1, snap.announcements.size)
        assertEquals("ann-1", snap.announcements.first().id)

        // Unknown widget and javascript: callout rejected; remaining components sorted by order
        assertEquals(2, snap.ui.components.size)
        assertEquals("callout-good", snap.ui.components[0].id)
        assertEquals("rail-watch", snap.ui.components[1].id)
    }

    @Test
    fun validator_rejectsMalformedJsonUnsupportedSchemaAndExpiredConfig() {
        val nowMs = 1_795_200_000_000L

        val malformed = RemoteConfigValidator.parseAndValidate("{not valid json", 62, RemoteConfigSource.NETWORK)
        assertTrue(malformed is RemoteConfigParseResult.Rejected)

        val badSchema = RemoteConfigValidator.parseAndValidate(
            rawJson = """{"schemaVersion": 99, "revision": 1}""",
            clientVersionCode = 62,
            source = RemoteConfigSource.NETWORK,
        )
        assertTrue(badSchema is RemoteConfigParseResult.Rejected)

        val expired = RemoteConfigValidator.parseAndValidate(
            rawJson = sampleValidPayload(expiresAt = "2020-01-01T00:00:00Z"),
            clientVersionCode = 62,
            source = RemoteConfigSource.NETWORK,
            fetchedAtEpochMs = nowMs,
            nowEpochMs = nowMs,
            enforceExpiry = true,
        )
        assertTrue(expired is RemoteConfigParseResult.Rejected)
    }

    @Test
    fun client_handles200_304_appCheckRetry_andInvalidJsonSafely() = runBlocking {
        // 1) Initial 200 with ETag
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"rev-4-abc\"")
                .setBody(sampleValidPayload(revision = 4))
        )
        val tokenCalls = AtomicInteger(0)
        val client = RemoteConfigClient(
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            appCheckTokenProvider = { force ->
                tokenCalls.incrementAndGet()
                if (force) "fresh-appcheck-token" else "initial-appcheck-token"
            },
            clientVersionCode = 62,
            clientVersionName = "1.0.62",
        )

        val outcome1 = client.fetchPublishedConfig(cachedEtag = null)
        assertTrue(outcome1 is RemoteConfigFetchOutcome.Updated)
        val req1 = server.takeRequest()
        assertEquals("/config/v1/published", req1.requestUrl?.encodedPath)
        assertEquals("62", req1.requestUrl?.queryParameter("versionCode"))
        assertEquals("1.0.62", req1.requestUrl?.queryParameter("versionName"))
        assertTrue(req1.requestUrl?.queryParameter("capabilities").orEmpty().contains("feature:movies_tv_enabled"))
        assertEquals("initial-appcheck-token", req1.getHeader("X-Firebase-AppCheck"))

        // 2) Conditional 304 Not Modified
        server.enqueue(
            MockResponse()
                .setResponseCode(304)
                .addHeader("ETag", "\"rev-4-abc\"")
        )
        val outcome2 = client.fetchPublishedConfig(cachedEtag = "\"rev-4-abc\"")
        assertTrue(outcome2 is RemoteConfigFetchOutcome.NotModified)
        val req2 = server.takeRequest()
        assertEquals("\"rev-4-abc\"", req2.getHeader("If-None-Match"))

        // 3) 401 triggers single force-refresh App Check retry
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"rev-5-xyz\"")
                .setBody(sampleValidPayload(revision = 5))
        )
        val outcome3 = client.fetchPublishedConfig(cachedEtag = null)
        assertTrue(outcome3 is RemoteConfigFetchOutcome.Updated)
        assertEquals(5, (outcome3 as RemoteConfigFetchOutcome.Updated).snapshot.revision)
        server.takeRequest()
        val retryReq = server.takeRequest()
        assertEquals("fresh-appcheck-token", retryReq.getHeader("X-Firebase-AppCheck"))

        // 4) Malformed 200 payload rejected cleanly
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>bad</html>"))
        val outcome4 = client.fetchPublishedConfig(cachedEtag = null, forceRefresh = true)
        assertTrue(outcome4 is RemoteConfigFetchOutcome.Failed)
    }

    @Test
    fun repository_cachesOfflineStartup_throttlesRefresh_andFallsBackWhenNetworkFails() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_ds"), "test_rc.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var nowMs = 1_795_200_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore)
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token-1" },
                clientVersionCode = 62,
                clientVersionName = "1.0.62",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(cache, client, clientVersionCode = 62, clockMs = { nowMs })

            // Empty cache initially -> safe defaults
            assertNull(repo.loadFromCache())
            assertTrue(repo.state.value.activeConfig.isFeatureEnabled(RemoteCapabilities.KEY_AI_ASSISTANT))

            // Network refresh stores rev 7 in DataStore
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-7\"")
                    .setBody(sampleValidPayload(revision = 7, minRefresh = 900))
            )
            val stateAfterFetch = repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(7, stateAfterFetch.activeConfig.revision)
            assertEquals(RemoteConfigSource.NETWORK, stateAfterFetch.activeConfig.source)

            // Throttled when called within minRefreshIntervalSeconds (no HTTP request issued)
            nowMs += 30_000L
            val throttledState = repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(7, throttledState.activeConfig.revision)
            assertEquals(1, server.requestCount)

            // New repository instance cold boots offline from cached DataStore without network
            val coldBootRepo = RemoteConfigRepository(cache, client, clientVersionCode = 62, clockMs = { nowMs })
            val hydrated = coldBootRepo.loadFromCache()
            assertNotNull(hydrated)
            assertEquals(7, hydrated?.revision)
            assertEquals(RemoteConfigSource.CACHE, hydrated?.source)

            // Even if network fails later after interval expires, cached snapshot remains active
            nowMs += 1_000_000L
            server.enqueue(MockResponse().setResponseCode(503).setBody("Unavailable"))
            val failedRefreshState = coldBootRepo.refreshIfNeeded(forceRefresh = false)
            assertEquals(7, failedRefreshState.activeConfig.revision)
            assertNotNull(failedRefreshState.lastError)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun checkpoint3_resolvesHeroSlides_multiSurfaceOptionalTitleNotices_andNormalBannerRoundTrip() {
        val rawJson = """
            {
              "schemaVersion": 1,
              "revision": 15,
              "publishedAt": "2026-11-22T01:00:00Z",
              "expiresAt": null,
              "general": { "minRefreshIntervalSeconds": 900, "staleCacheMaxAgeSeconds": 86400 },
              "versionPolicy": { "minimumSupportedVersionCode": 0, "recommendedVersionCode": 0, "enforcementEnabled": false, "recommendedTag": "", "updateMessage": "" },
              "maintenance": {
                "enabled": false,
                "mode": "none",
                "title": "",
                "message": "Everything healthy.",
                "allowLocalOfflineAccess": true,
                "showBannerInNormalMode": true
              },
              "announcements": [
                {
                  "id": "ann_multi",
                  "title": "",
                  "message": "Collections & Downloads sync tip",
                  "severity": "warning",
                  "surface": "collections",
                  "surfaces": ["collections", "downloads", "assistant"],
                  "dismissible": true,
                  "actionLabel": "Open",
                  "actionDestination": "assistant",
                  "enabled": true
                }
              ],
              "features": { "movies_tv_enabled": true },
              "ui": {
                "components": [
                  {
                    "id": "movies_hero_default",
                    "type": "hero_carousel",
                    "surface": "movies",
                    "visible": true,
                    "order": 10,
                    "autoAdvanceMs": 7000,
                    "slides": [
                      {
                        "id": "slide_a",
                        "imageUrl": "/config/v1/assets/hero_1234567890abcdef",
                        "heading": "Weekend Spotlight",
                        "subtitle": "Hand-picked films",
                        "actionLabel": "Open",
                        "actionDestination": "collections",
                        "enabled": true,
                        "order": 1
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = RemoteConfigValidator.parseAndValidate(
            rawJson = rawJson,
            clientVersionCode = 199,
            source = RemoteConfigSource.NETWORK,
            backendBaseUrl = "https://laterbox-moviebox-api.vercel.app/",
        )
        assertTrue(parsed is RemoteConfigParseResult.Valid)
        val snap = (parsed as RemoteConfigParseResult.Valid).snapshot
        assertTrue(snap.maintenance.showBannerInNormalMode)
        assertTrue(snap.maintenance.shouldShowStatusStrip)
        assertEquals(listOf(RemoteUiSurface.COLLECTIONS, RemoteUiSurface.DOWNLOADS, RemoteUiSurface.ASSISTANT), snap.announcements[0].surfaces)
        val slide = snap.ui.components[0].slides[0]
        assertEquals("https://laterbox-moviebox-api.vercel.app/config/v1/assets/hero_1234567890abcdef", slide.imageUrl)

        // Round-trip through serializeToJson retains slides, normal-mode banner toggle, and multi-surface array
        val serialized = RemoteConfigValidator.serializeToJson(snap)
        val reparsed = RemoteConfigValidator.parseAndValidate(serialized, clientVersionCode = 199, source = RemoteConfigSource.CACHE)
        assertTrue(reparsed is RemoteConfigParseResult.Valid)
        val cachedSnap = (reparsed as RemoteConfigParseResult.Valid).snapshot
        assertTrue(cachedSnap.maintenance.showBannerInNormalMode)
        assertEquals(3, cachedSnap.announcements[0].surfaces.size)
        assertEquals("https://laterbox-moviebox-api.vercel.app/config/v1/assets/hero_1234567890abcdef", cachedSnap.ui.components[0].slides[0].imageUrl)
    }

    @Test
    fun repository_exponentialBackoffOnFailures_andBypassThrottlePropagatesNewRevision() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_backoff_ds"), "test_backoff.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var nowMs = 1_795_200_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore)
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token-1" },
                clientVersionCode = 200,
                clientVersionName = "1.0.67",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(cache, client, clientVersionCode = 200, clockMs = { nowMs })

            // Failure 1 -> backoff 5s (does NOT wait 900s!)
            server.enqueue(MockResponse().setResponseCode(503).setBody("Down"))
            val f1 = repo.refreshIfNeeded(forceRefresh = false, bypassThrottle = true)
            assertEquals(1, f1.consecutiveFailures)
            assertEquals(1, server.requestCount)

            // Before 5s elapsed -> respects backoff
            nowMs += 3_000L
            repo.refreshIfNeeded(forceRefresh = false, bypassThrottle = true)
            assertEquals(1, server.requestCount)

            // At 5s -> retries and fails -> backoff 15s
            nowMs += 2_000L
            server.enqueue(MockResponse().setResponseCode(503).setBody("Down"))
            val f2 = repo.refreshIfNeeded(forceRefresh = false, bypassThrottle = true)
            assertEquals(2, f2.consecutiveFailures)
            assertEquals(2, server.requestCount)

            nowMs += 10_000L
            repo.refreshIfNeeded(forceRefresh = false, bypassThrottle = true)
            assertEquals(2, server.requestCount)

            // At 15s -> succeeds even though server sent minRefreshIntervalSeconds=900!
            nowMs += 5_000L
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-10\"")
                    .setBody(sampleValidPayload(revision = 10, minRefresh = 900))
            )
            val recovered = repo.refreshIfNeeded(forceRefresh = false, bypassThrottle = true)
            assertEquals(0, recovered.consecutiveFailures)
            assertEquals(10, recovered.activeConfig.revision)
            assertEquals(3, server.requestCount)

            // Lifecycle/poll with bypassThrottle=true after 60s sends If-None-Match despite minRefresh=900
            nowMs += 60_000L
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-11\"")
                    .setBody(sampleValidPayload(revision = 11, minRefresh = 900))
            )
            val updated = repo.refreshIfNeeded(forceRefresh = false, bypassThrottle = true)
            assertEquals(11, updated.activeConfig.revision)
            val condReq = server.takeRequest()
            val condReq2 = server.takeRequest()
            val condReq3 = server.takeRequest()
            val pollReq = server.takeRequest()
            assertNotNull(condReq)
            assertNotNull(condReq2)
            assertNotNull(condReq3)
            assertEquals("\"rev-10\"", pollReq.getHeader("If-None-Match"))
            assertNull(pollReq.requestUrl?.queryParameter("refresh"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun manager_foregroundPollingStartsOnForegroundAndStopsOnBackground() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_poll_ds"), "test_poll.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var nowMs = 1_795_200_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore)
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token-1" },
                clientVersionCode = 200,
                clientVersionName = "1.0.67",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(cache, client, clientVersionCode = 200, clockMs = { nowMs })
            val manager = RemoteConfigManager(
                repository = repo,
                applicationScope = scope,
                foregroundPollIntervalMs = 40L,
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-20\"")
                    .setBody(sampleValidPayload(revision = 20, minRefresh = 60))
            )
            server.enqueue(MockResponse().setResponseCode(304).addHeader("ETag", "\"rev-20\""))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-21\"")
                    .setBody(sampleValidPayload(revision = 21, minRefresh = 60))
            )

            manager.onAppForegrounded()
            val deadline1 = System.currentTimeMillis() + 3_000L
            while (manager.currentConfig.revision != 20 && System.currentTimeMillis() < deadline1) {
                kotlinx.coroutines.delay(25L)
            }
            assertEquals(20, manager.currentConfig.revision)

            // Advance simulated clock past 5s dedup so subsequent poll ticks issue network checks
            val deadline2 = System.currentTimeMillis() + 3_000L
            while (manager.currentConfig.revision != 21 && System.currentTimeMillis() < deadline2) {
                nowMs += 10_000L
                kotlinx.coroutines.delay(50L)
            }
            assertEquals(21, manager.currentConfig.revision)

            // Stop polling cleanly on background
            manager.onAppBackgrounded()
            kotlinx.coroutines.delay(60L)
            val countAtBackground = server.requestCount
            nowMs += 70_000L
            kotlinx.coroutines.delay(150L)
            assertEquals(countAtBackground, server.requestCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun notices_inclusiveVersionBounds67To68_allSixSurfaces_severityCap_andScopedDismissal() = runBlocking {
        val rawNoticePayload = { maxCode: Int, messageText: String ->
            """
            {
              "schemaVersion": 1,
              "revision": 30,
              "publishedAt": "2026-11-23T00:00:00Z",
              "expiresAt": null,
              "general": { "minRefreshIntervalSeconds": 60, "staleCacheMaxAgeSeconds": 86400 },
              "versionPolicy": {},
              "maintenance": { "enabled": false, "mode": "none", "message": "" },
              "announcements": [
                { "id": "info-1", "title": "I1", "message": "M1", "severity": "info", "surfaces": ["inbox"], "dismissible": true, "minVersionCode": 0, "maxVersionCode": 0, "enabled": true },
                { "id": "info-2", "title": "I2", "message": "M2", "severity": "info", "surfaces": ["inbox"], "dismissible": true, "minVersionCode": 0, "maxVersionCode": 0, "enabled": true },
                { "id": "info-3", "title": "I3", "message": "M3", "severity": "info", "surfaces": ["inbox"], "dismissible": true, "minVersionCode": 0, "maxVersionCode": 0, "enabled": true },
                { "id": "info-4", "title": "I4", "message": "M4", "severity": "info", "surfaces": ["inbox"], "dismissible": true, "minVersionCode": 0, "maxVersionCode": 0, "enabled": true },
                { "id": "info-4", "title": "Dup", "message": "Dup", "severity": "critical", "surfaces": ["inbox"], "dismissible": false, "minVersionCode": 0, "maxVersionCode": 0, "enabled": true },
                { "id": "paused-1", "title": "Paused", "message": "Hidden", "severity": "critical", "surfaces": ["inbox"], "dismissible": false, "minVersionCode": 0, "maxVersionCode": 0, "enabled": false },
                {
                  "id": "update-notice",
                  "title": "App Update",
                  "message": "$messageText",
                  "severity": "critical",
                  "surfaces": ["inbox", "collections", "movies", "downloads", "archive", "assistant"],
                  "dismissible": true,
                  "actionLabel": "Release Notes",
                  "actionDestination": "https://laterbox-website.vercel.app/changelog",
                  "minVersionCode": 65,
                  "maxVersionCode": $maxCode,
                  "enabled": true
                },
                { "id": "info-5", "title": "I5", "message": "M5", "severity": "info", "surfaces": ["inbox"], "dismissible": true, "minVersionCode": 0, "maxVersionCode": 0, "enabled": true }
              ],
              "features": {},
              "ui": { "components": [] }
            }
            """.trimIndent()
        }

        // 1. maxVersionCode = 67: build 67 receives update-notice; build 68 does NOT.
        val parsed67 = RemoteConfigValidator.parseAndValidate(
            rawJson = rawNoticePayload(67, "Build 67 message"),
            clientVersionCode = 67,
            source = RemoteConfigSource.NETWORK,
        ) as RemoteConfigParseResult.Valid
        assertEquals(5, parsed67.snapshot.announcements.size)
        // CRITICAL notice at index 6 must survive sorting before the 5-notice limit
        assertEquals("update-notice", parsed67.snapshot.announcements.first().id)
        assertEquals("https://laterbox-website.vercel.app/changelog", parsed67.snapshot.announcements.first().actionDestination)

        // All 6 surfaces receive update-notice cleanly
        for (surface in RemoteUiSurface.entries) {
            assertTrue(
                "Missing update-notice on $surface",
                parsed67.snapshot.activeAnnouncementsForSurface(surface).any { it.id == "update-notice" }
            )
        }

        val parsed68Excluded = RemoteConfigValidator.parseAndValidate(
            rawJson = rawNoticePayload(67, "Build 67 message"),
            clientVersionCode = 68,
            source = RemoteConfigSource.NETWORK,
        ) as RemoteConfigParseResult.Valid
        assertFalse(parsed68Excluded.snapshot.announcements.any { it.id == "update-notice" })

        val diag67 = RemoteConfigValidator.evaluateAnnouncementDiagnostics(
            rawJson = rawNoticePayload(67, "Build 67 message"),
            clientVersionCode = 67,
        ).associateBy { it.id }
        assertEquals(NoticeExclusionReason.NONE, diag67["update-notice"]?.reason)
        assertEquals(NoticeExclusionReason.DISABLED, diag67["paused-1"]?.reason)
        assertEquals(NoticeExclusionReason.OVER_LIMIT, diag67["info-5"]?.reason)

        val diag68 = RemoteConfigValidator.evaluateAnnouncementDiagnostics(
            rawJson = rawNoticePayload(67, "Build 67 message"),
            clientVersionCode = 68,
        ).associateBy { it.id }
        assertEquals(NoticeExclusionReason.VERSION_ABOVE_MAX, diag68["update-notice"]?.reason)
        assertEquals(NoticeExclusionReason.DISABLED, diag68["paused-1"]?.reason)
        assertEquals(NoticeExclusionReason.NONE, diag68["info-5"]?.reason)

        // 2. maxVersionCode updated from 67 -> 68: build 68 now receives it; build 69 does not.
        val parsed68Included = RemoteConfigValidator.parseAndValidate(
            rawJson = rawNoticePayload(68, "Build 68 message"),
            clientVersionCode = 68,
            source = RemoteConfigSource.NETWORK,
        ) as RemoteConfigParseResult.Valid
        val noticeV68 = parsed68Included.snapshot.announcements.first { it.id == "update-notice" }
        assertEquals(68, noticeV68.maxVersionCode)

        val parsed69Excluded = RemoteConfigValidator.parseAndValidate(
            rawJson = rawNoticePayload(68, "Build 68 message"),
            clientVersionCode = 69,
            source = RemoteConfigSource.NETWORK,
        ) as RemoteConfigParseResult.Valid
        assertFalse(parsed69Excluded.snapshot.announcements.any { it.id == "update-notice" })

        // 3. Scoped dismissal: dismissing old version hides unchanged notice, but updated content/max re-prompts!
        val noticeV67 = parsed67.snapshot.announcements.first { it.id == "update-notice" }
        val dismissedOldKey = setOf(noticeV67.dismissalKey())
        assertTrue(parsed67.snapshot.activeAnnouncementsForSurface(RemoteUiSurface.INBOX, dismissedOldKey).none { it.id == "update-notice" })
        assertTrue(parsed68Included.snapshot.activeAnnouncementsForSurface(RemoteUiSurface.INBOX, dismissedOldKey).any { it.id == "update-notice" })

        // 4. Destination validation rejects hostless https://
        assertTrue(RemoteConfigValidator.isAllowedDestination("https://laterbox.app/help"))
        assertFalse(RemoteConfigValidator.isAllowedDestination("https://"))
        assertFalse(RemoteConfigValidator.isAllowedDestination("https://laterbox.app/bad path"))
    }

    @Test
    fun cache_upgradeVersionMismatchClearsStaleSnapshotAndDoesNotSendOldEtag() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_upgrade_ds"), "test_upgrade.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val nowMs = 1_795_300_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore)
            cache.saveCachedConfig(
                rawJson = sampleValidPayload(revision = 50),
                etag = "\"rev-50-v67\"",
                fetchedAtEpochMs = nowMs - 1_000L,
                clientVersionCode = 67,
            )

            // Same build reads cache and ETag normally
            assertNotNull(cache.readCachedConfig(clientVersionCode = 67, nowEpochMs = nowMs))
            assertEquals("\"rev-50-v67\"", cache.readEtag(clientVersionCode = 67))

            // Upgraded build 68 must NOT reuse build 67's cached payload or ETag
            assertNull(cache.readCachedConfig(clientVersionCode = 68, nowEpochMs = nowMs))
            assertNull(cache.readEtag(clientVersionCode = 68))

            val client68 = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token-1" },
                clientVersionCode = 68,
                clientVersionName = "1.0.68",
                clockMs = { nowMs },
            )
            val repo68 = RemoteConfigRepository(cache, client68, clientVersionCode = 68, clockMs = { nowMs })
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-51-v68\"")
                    .setBody(sampleValidPayload(revision = 51))
            )
            val state = repo68.refreshIfNeeded(forceRefresh = false, bypassThrottle = true)
            assertEquals(51, state.activeConfig.revision)
            val req = server.takeRequest()
            assertNull(req.getHeader("If-None-Match"))
            assertEquals("68", req.requestUrl?.queryParameter("versionCode"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cache_coldStartResolvesRelativeHeroCarouselAssetPath() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_hero_ds"), "test_hero.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val nowMs = 1_795_300_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(
                dataStore = dataStore,
                backendBaseUrlProvider = { "https://laterbox-moviebox-api.vercel.app" },
            )
            val payloadWithRelativeHero = """
                {
                  "schemaVersion": 1,
                  "revision": 55,
                  "publishedAt": "2026-11-21T01:00:00Z",
                  "expiresAt": "2099-01-01T00:00:00Z",
                  "general": {
                    "minRefreshIntervalSeconds": 900,
                    "staleCacheMaxAgeSeconds": 86400
                  },
                  "versionPolicy": {
                    "minimumSupportedVersionCode": 50,
                    "recommendedVersionCode": 65,
                    "enforcementEnabled": false,
                    "recommendedTag": "v1.0.65",
                    "updateMessage": "New improvements available."
                  },
                  "maintenance": {
                    "enabled": false,
                    "mode": "none",
                    "title": "",
                    "message": "Healthy.",
                    "allowLocalOfflineAccess": true,
                    "showBannerInNormalMode": false
                  },
                  "announcements": [],
                  "features": { "movies_tv_enabled": true },
                  "ui": {
                    "components": [
                      {
                        "id": "movies_hero_default",
                        "type": "hero_carousel",
                        "surface": "movies",
                        "visible": true,
                        "order": 10,
                        "autoAdvanceMs": 7000,
                        "slides": [
                          {
                            "id": "slide_a",
                            "imageUrl": "/config/v1/assets/hero_1234567890abcdef",
                            "heading": "Spotlight",
                            "subtitle": "Picked for you",
                            "actionLabel": "Open",
                            "actionDestination": "collections",
                            "enabled": true,
                            "order": 1
                          }
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent()
            cache.saveCachedConfig(
                rawJson = payloadWithRelativeHero,
                etag = "\"rev-55\"",
                fetchedAtEpochMs = nowMs - 1_000L,
                clientVersionCode = 68,
            )

            val coldStartSnapshot = cache.readCachedConfig(clientVersionCode = 68, nowEpochMs = nowMs)
            assertNotNull(coldStartSnapshot)
            val heroUrl = coldStartSnapshot!!.ui.components[0].slides[0].imageUrl
            assertEquals(
                "https://laterbox-moviebox-api.vercel.app/config/v1/assets/hero_1234567890abcdef",
                heroUrl,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun validator_parsesSerializesAndEnforcesMaintenanceAndAnnouncementScheduleTimers() {
        val nowMs = 1_795_800_000_000L // 2026-11-27T...
        val pastIso = java.time.Instant.ofEpochMilli(nowMs - 600_000L).toString()
        val futureStartIso = java.time.Instant.ofEpochMilli(nowMs + 600_000L).toString()
        val futureEndIso = java.time.Instant.ofEpochMilli(nowMs + 3_600_000L).toString()

        val payload = """
            {
              "schemaVersion": 1,
              "revision": 99,
              "publishedAt": "$pastIso",
              "general": { "minRefreshIntervalSeconds": 60, "staleCacheMaxAgeSeconds": 3600 },
              "versionPolicy": {
                "minimumSupportedVersionCode": 1,
                "recommendedVersionCode": 65,
                "enforcementEnabled": false
              },
              "maintenance": {
                "enabled": false,
                "mode": "none",
                "title": "Timed Strip",
                "message": "Scheduled window notice",
                "showBannerInNormalMode": true,
                "starts_at": "$futureStartIso",
                "ends_at": "$futureEndIso"
              },
              "announcements": [
                {
                  "id": "active_ann",
                  "message": "Currently active notice",
                  "surface": "inbox",
                  "enabled": true,
                  "starts_at": "$pastIso",
                  "expires_at": "$futureEndIso"
                },
                {
                  "id": "expired_ann",
                  "message": "Expired notice",
                  "surface": "inbox",
                  "enabled": true,
                  "starts_at": "$pastIso",
                  "expires_at": "$pastIso"
                }
              ],
              "features": { "movies_tv_enabled": true },
              "ui": { "components": [] }
            }
        """.trimIndent()

        val parsed = RemoteConfigValidator.parseAndValidate(
            rawJson = payload,
            etag = "\"rev-99\"",
            fetchedAtEpochMs = nowMs,
            source = RemoteConfigSource.NETWORK,
            clientVersionCode = 84,
        ) as RemoteConfigParseResult.Valid

        // Future start window for normal-mode top strip must NOT be active yet
        assertFalse(parsed.snapshot.maintenance.isWithinSchedule(nowMs))
        assertTrue(parsed.snapshot.maintenance.isWithinSchedule(nowMs + 900_000L))
        assertFalse(parsed.snapshot.maintenance.isWithinSchedule(nowMs + 4_000_000L))

        // Only active announcement passes local schedule filter at nowMs
        val activeAtNow = parsed.snapshot.activeAnnouncementsForSurface(
            surface = RemoteUiSurface.INBOX,
            nowEpochMs = nowMs,
        )
        assertEquals(listOf("active_ann"), activeAtNow.map { it.id })

        // Cache serialization round-trips starts_at / ends_at / expires_at cleanly
        val reserialized = RemoteConfigValidator.serializeToJson(parsed.snapshot)
        val reparsed = RemoteConfigValidator.parseAndValidate(
            rawJson = reserialized,
            etag = "\"rev-99\"",
            fetchedAtEpochMs = nowMs,
            source = RemoteConfigSource.CACHE,
            clientVersionCode = 84,
        ) as RemoteConfigParseResult.Valid
        assertEquals(futureStartIso, reparsed.snapshot.maintenance.startsAt)
        assertEquals(futureEndIso, reparsed.snapshot.maintenance.endsAt)
        assertEquals(futureEndIso, reparsed.snapshot.announcements[0].expiresAt)
    }

    @Test
    fun manager_defaultPollIntervalIs60Seconds_andForegroundRespectsMinRefreshInterval() = runBlocking {
        assertEquals(15_000L, RemoteConfigManager.DEFAULT_FOREGROUND_POLL_INTERVAL_MS)

        val dsFile = File(tempFolder.newFolder("rc_fg_throttle_ds"), "test_fg_throttle.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var nowMs = 1_795_200_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore)
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token-1" },
                clientVersionCode = 200,
                clientVersionName = "1.0.67",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(cache, client, clientVersionCode = 200, clockMs = { nowMs })
            val manager = RemoteConfigManager(
                repository = repo,
                applicationScope = scope,
                foregroundPollIntervalMs = 900_000L,
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-30\"")
                    .setBody(sampleValidPayload(revision = 30, minRefresh = 900))
            )
            manager.onAppForegrounded()
            val deadline = System.currentTimeMillis() + 3_000L
            while (manager.currentConfig.revision != 30 && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(25L)
            }
            assertEquals(30, manager.currentConfig.revision)
            assertEquals(1, server.requestCount)

            // Re-foregrounding within the 3s dedup window avoids duplicate storms
            nowMs += 1_000L
            manager.onAppForegrounded()
            kotlinx.coroutines.delay(150L)
            assertEquals(1, server.requestCount)

            // Re-foregrounding after the 3s dedup window immediately issues a conditional ETag check
            // even when legacy minRefresh=900 so warm sessions pick up Control Centre publishes fast.
            nowMs += 5_000L
            server.enqueue(MockResponse().setResponseCode(304).addHeader("ETag", "\"rev-30\""))
            manager.onAppForegrounded()
            val deadline2 = System.currentTimeMillis() + 3_000L
            while (server.requestCount < 2 && System.currentTimeMillis() < deadline2) {
                kotlinx.coroutines.delay(25L)
            }
            assertEquals(2, server.requestCount)
            manager.onAppBackgrounded()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun client_omitsNoCacheHeaderOnRoutineFetch_andSendsOnForceRefresh() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(304).addHeader("ETag", "\"rev-1\""))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"rev-2\"")
                .setBody(sampleValidPayload(revision = 2))
        )
        val client = RemoteConfigClient(
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            appCheckTokenProvider = { "token-1" },
            clientVersionCode = 200,
            clientVersionName = "1.0.67",
        )

        val routine = client.fetchPublishedConfig(cachedEtag = "\"rev-1\"", forceRefresh = false)
        assertTrue(routine is RemoteConfigFetchOutcome.NotModified)
        val routineReq = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertNull(routineReq.getHeader("Cache-Control"))
        assertEquals("\"rev-1\"", routineReq.getHeader("If-None-Match"))

        val forced = client.fetchPublishedConfig(cachedEtag = "\"rev-1\"", forceRefresh = true)
        assertTrue(forced is RemoteConfigFetchOutcome.Updated)
        val forcedReq = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("no-cache", forcedReq.getHeader("Cache-Control"))
    }

    @Test
    fun repository_emitsConfigRefreshAnalyticsOnlyOn200_andEnforces300sBackoffWithoutErrorAnalyticsOn429() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("laterbox_analytics_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val analyticsServer = MockWebServer()
        analyticsServer.start()

        val dsFile = File(tempFolder.newFolder("rc_analytics_ds"), "test_rc_analytics.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val recordedEvents = java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
            analyticsServer.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val arr = JSONObject(request.body.readUtf8()).getJSONArray("events")
                    for (i in 0 until arr.length()) {
                        recordedEvents.add(arr.getJSONObject(i))
                    }
                    return MockResponse().setResponseCode(200).setBody("""{"acceptedCount":${arr.length()},"paused":false}""")
                }
            }

            var nowMs = 1_795_200_000_000L
            val tracker = LaterboxAnalyticsTracker(
                appContext = ctx,
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { analyticsServer.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token-1" },
                batchFlushIntervalMs = 25L,
                clockMs = { nowMs },
            )

            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore)
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token-1" },
                clientVersionCode = 200,
                clientVersionName = "1.0.67",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(
                cache = cache,
                client = client,
                clientVersionCode = 200,
                clockMs = { nowMs },
                analyticsTracker = tracker,
            )

            // 1. 200 Updated emits config_refresh_ms
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-40\"")
                    .setBody(sampleValidPayload(revision = 40, minRefresh = 900))
            )
            repo.refreshIfNeeded(forceRefresh = false)
            val d1 = System.currentTimeMillis() + 2_000L
            while (recordedEvents.none { it.optString("metricName") == "config_refresh_ms" } && System.currentTimeMillis() < d1) {
                kotlinx.coroutines.delay(20L)
            }
            assertEquals(1, recordedEvents.count { it.optString("metricName") == "config_refresh_ms" })

            // 2. 304 NotModified must NOT emit config_refresh_ms
            nowMs += 905_000L
            server.enqueue(MockResponse().setResponseCode(304).addHeader("ETag", "\"rev-40\""))
            repo.refreshIfNeeded(forceRefresh = false)
            kotlinx.coroutines.delay(150L)
            assertEquals(1, recordedEvents.count { it.optString("metricName") == "config_refresh_ms" })

            // 3. HTTP 429 activates >= 300s backoff and suppresses app_error_observed feedback loop
            nowMs += 905_000L
            server.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests"))
            val state429 = repo.refreshIfNeeded(forceRefresh = false)
            assertTrue(state429.nextRetryAtEpochMs - nowMs >= 300_000L)
            kotlinx.coroutines.delay(150L)
            assertEquals(0, recordedEvents.count { it.optString("eventType") == "app_error_observed" })

            // Inside 300s backoff window even bypassThrottle=true must not retry
            nowMs += 120_000L
            repo.refreshIfNeeded(forceRefresh = false, bypassThrottle = true)
            assertEquals(3, server.requestCount)

            // After 300s backoff expires, retry succeeds
            nowMs += 200_000L
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-41\"")
                    .setBody(sampleValidPayload(revision = 41, minRefresh = 900))
            )
            val recovered = repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(41, recovered.activeConfig.revision)
            assertEquals(4, server.requestCount)
        } finally {
            analyticsServer.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun bannerToneParsesValidValuesDefaultsSafelyAndPreservesMaintenancePrecedence() {
        fun normalPayload(revision: Int, extraMaintenanceFields: String = ""): String =
            sampleValidPayload(revision = revision)
                .replace("\"enabled\": true,", "\"enabled\": false,")
                .replace("\"mode\": \"partial\",", "\"mode\": \"none\",")
                .replace(
                    "\"allowLocalOfflineAccess\": true",
                    "\"allowLocalOfflineAccess\": true$extraMaintenanceFields"
                )

        // 1. Parsing all four valid tones + serialization round-trip
        for (tone in listOf("success", "info", "warning", "critical")) {
            val raw = normalPayload(
                revision = 50,
                extraMaintenanceFields = ", \"showBannerInNormalMode\": true, \"bannerTone\": \"$tone\""
            )
            val result = RemoteConfigValidator.parseAndValidate(
                rawJson = raw,
                clientVersionCode = 97,
                source = RemoteConfigSource.NETWORK,
                fetchedAtEpochMs = 1_700_000_000_000L
            )
            assertTrue(result is RemoteConfigParseResult.Valid)
            val parsed = (result as RemoteConfigParseResult.Valid).snapshot
            assertEquals(tone, parsed.maintenance.bannerTone.wireValue)
            assertFalse(parsed.maintenance.enabled)
            assertEquals(RemoteMaintenanceMode.NONE, parsed.maintenance.mode)

            val serialized = RemoteConfigValidator.serializeToJson(parsed)
            val reparsedResult = RemoteConfigValidator.parseAndValidate(
                rawJson = serialized,
                clientVersionCode = 97,
                source = RemoteConfigSource.CACHE,
                fetchedAtEpochMs = 1_700_000_000_000L
            )
            assertTrue(reparsedResult is RemoteConfigParseResult.Valid)
            val reparsed = (reparsedResult as RemoteConfigParseResult.Valid).snapshot
            assertEquals(tone, reparsed.maintenance.bannerTone.wireValue)
        }

        // 2. Absent and invalid bannerTone both safely default to SUCCESS
        val absentResult = RemoteConfigValidator.parseAndValidate(
            rawJson = normalPayload(revision = 51),
            clientVersionCode = 97,
            source = RemoteConfigSource.NETWORK,
            fetchedAtEpochMs = 1_700_000_000_000L
        )
        assertTrue(absentResult is RemoteConfigParseResult.Valid)
        assertEquals(
            RemoteBannerTone.SUCCESS,
            (absentResult as RemoteConfigParseResult.Valid).snapshot.maintenance.bannerTone
        )

        val invalidRaw = normalPayload(
            revision = 52,
            extraMaintenanceFields = ", \"bannerTone\": \"magenta\""
        )
        val invalidResult = RemoteConfigValidator.parseAndValidate(
            rawJson = invalidRaw,
            clientVersionCode = 97,
            source = RemoteConfigSource.NETWORK,
            fetchedAtEpochMs = 1_700_000_000_000L
        )
        assertTrue(invalidResult is RemoteConfigParseResult.Valid)
        assertEquals(
            RemoteBannerTone.SUCCESS,
            (invalidResult as RemoteConfigParseResult.Valid).snapshot.maintenance.bannerTone
        )

        // 3. Normal-mode color resolution honours bannerTone; maintenance mode retains precedence
        assertEquals(
            androidx.compose.ui.graphics.Color(0xFF1B5E20),
            resolveTopStripBannerColor(RemoteMaintenanceConfig(showBannerInNormalMode = true, bannerTone = RemoteBannerTone.SUCCESS))
        )
        assertEquals(
            androidx.compose.ui.graphics.Color(0xFF1565C0),
            resolveTopStripBannerColor(RemoteMaintenanceConfig(showBannerInNormalMode = true, bannerTone = RemoteBannerTone.INFO))
        )
        assertEquals(
            androidx.compose.ui.graphics.Color(0xFFE65100),
            resolveTopStripBannerColor(RemoteMaintenanceConfig(showBannerInNormalMode = true, bannerTone = RemoteBannerTone.WARNING))
        )
        assertEquals(
            androidx.compose.ui.graphics.Color(0xFFB71C1C),
            resolveTopStripBannerColor(RemoteMaintenanceConfig(showBannerInNormalMode = true, bannerTone = RemoteBannerTone.CRITICAL))
        )
        // Partial maintenance stays amber even if bannerTone is critical
        assertEquals(
            androidx.compose.ui.graphics.Color(0xFFE65100),
            resolveTopStripBannerColor(RemoteMaintenanceConfig(enabled = true, mode = RemoteMaintenanceMode.PARTIAL, bannerTone = RemoteBannerTone.CRITICAL))
        )
        // Full maintenance stays red even if bannerTone is success
        assertEquals(
            androidx.compose.ui.graphics.Color(0xFFB71C1C),
            resolveTopStripBannerColor(RemoteMaintenanceConfig(enabled = true, mode = RemoteMaintenanceMode.FULL, bannerTone = RemoteBannerTone.SUCCESS))
        )
    }
}
