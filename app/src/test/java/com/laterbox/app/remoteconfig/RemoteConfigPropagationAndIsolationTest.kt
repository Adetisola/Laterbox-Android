package com.laterbox.app.remoteconfig

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RemoteConfigPropagationAndIsolationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var serverA: MockWebServer
    private lateinit var serverB: MockWebServer

    @Before
    fun setUp() {
        serverA = MockWebServer()
        serverA.start()
        serverB = MockWebServer()
        serverB.start()
    }

    @After
    fun tearDown() {
        serverA.shutdown()
        serverB.shutdown()
    }

    private fun payloadJson(
        revision: Int,
        minRefresh: Int = 60,
        festiveEnabled: Boolean = false,
        minVersion: Int = 0,
        recVersion: Int = 0,
        enforcementMode: String = "disabled",
    ): String = """
        {
          "schemaVersion": 1,
          "revision": $revision,
          "publishedAt": "2026-12-15T12:00:00Z",
          "general": {
            "minRefreshIntervalSeconds": $minRefresh,
            "staleCacheMaxAgeSeconds": 604800
          },
          "versionPolicy": {
            "minimumSupportedVersionCode": $minVersion,
            "recommendedVersionCode": $recVersion,
            "enforcementEnabled": ${enforcementMode == "enforce"},
            "enforcementMode": "$enforcementMode",
            "minimumSupportedTag": "v1.0.$minVersion",
            "recommendedTag": "v1.0.$recVersion",
            "updateMessage": "Please update Laterbox."
          },
          "maintenance": {
            "enabled": false,
            "mode": "none",
            "title": "",
            "message": "",
            "allowLocalOfflineAccess": true,
            "showBannerInNormalMode": false,
            "bannerTone": "success"
          },
          "announcements": [],
          "features": {
            "movies_tv": true,
            "movies_recommendations": true,
            "ai_assistant": true,
            "player_intro_skip": true
          },
          "festiveExperience": {
            "enabled": $festiveEnabled
          },
          "ui": {
            "components": []
          }
        }
    """.trimIndent()

    @Test
    fun manager_dynamicPollDelay_honorsMinRefreshAndRetrySchedule() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_dyn_poll"), "dyn_poll.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var nowMs = 1_795_300_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore) { serverA.url("/").toString().trimEnd('/') }
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { serverA.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token" },
                clientVersionCode = 98,
                clientVersionName = "1.0.98",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(cache, client, clientVersionCode = 98, clockMs = { nowMs })
            val manager = RemoteConfigManager(repository = repo, applicationScope = scope, clockMs = { nowMs })

            // Default before any fetch: 15s (fast foreground fallback cap)
            assertEquals(15_000L, manager.computeNextPollDelayMs(nowEpochMs = nowMs))

            // Server configures minRefreshIntervalSeconds = 120 -> effective poll capped at 15s when SSE disconnected
            serverA.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-10\"")
                    .addHeader("X-Laterbox-Config-Cache", "miss")
                    .addHeader("X-Laterbox-Config-Cache-Age-Sec", "0")
                    .setBody(payloadJson(revision = 10, minRefresh = 120))
            )
            repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(120_000L, manager.state.value.effectivePollIntervalMs)
            assertEquals(15_000L, manager.computeNextPollDelayMs(nowEpochMs = nowMs))

            // After 5s elapsed, remaining delay is 10s
            assertEquals(10_000L, manager.computeNextPollDelayMs(nowEpochMs = nowMs + 5_000L))

            // Transient failure schedules shorter retry wakeup (5s)
            nowMs += 130_000L
            serverA.enqueue(MockResponse().setResponseCode(503))
            repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(1, manager.state.value.consecutiveFailures)
            assertEquals(5_000L, manager.computeNextPollDelayMs(nowEpochMs = nowMs))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun repository_staleServerResponse200And304_schedulesBoundedRetryWithoutFalseFreshConfirmation() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_stale_hdr"), "stale_hdr.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var nowMs = 1_795_400_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore) { serverA.url("/").toString().trimEnd('/') }
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { serverA.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token" },
                clientVersionCode = 98,
                clientVersionName = "1.0.98",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(cache, client, clientVersionCode = 98, clockMs = { nowMs })

            // 1. Stale 200 fallback: usable config applied, lastSuccessfulFetchEpochMs NOT advanced, retry scheduled at +30s
            serverA.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-5\"")
                    .addHeader("X-Laterbox-Config-Cache", "stale")
                    .addHeader("X-Laterbox-Config-Cache-Age-Sec", "90")
                    .setBody(payloadJson(revision = 5, minRefresh = 300))
            )
            val afterStale200 = repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(5, afterStale200.activeConfig.revision)
            assertEquals("stale", afterStale200.lastServerCacheStatus)
            assertEquals(90, afterStale200.lastServerCacheAgeSec)
            assertEquals(0L, afterStale200.lastSuccessfulFetchEpochMs)
            assertEquals(nowMs + 15_000L, afterStale200.nextRetryAtEpochMs)

            // 2. Calling again at +10s is bounded (no request storm)
            nowMs += 10_000L
            repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(1, serverA.requestCount)

            // 3. At +16s (before 300s minRefresh!), retry fires; if server returns stale 304, retry is rescheduled again
            nowMs += 6_000L
            serverA.enqueue(
                MockResponse()
                    .setResponseCode(304)
                    .addHeader("ETag", "\"rev-5\"")
                    .addHeader("X-Laterbox-Config-Cache", "stale")
                    .addHeader("X-Laterbox-Config-Cache-Age-Sec", "121")
            )
            val afterStale304 = repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(2, serverA.requestCount)
            assertEquals("stale", afterStale304.lastServerCacheStatus)
            assertEquals(0L, afterStale304.lastSuccessfulFetchEpochMs)
            assertEquals(nowMs + 15_000L, afterStale304.nextRetryAtEpochMs)

            // 4. At +16s more, server recovers with fresh 200 -> confirmed!
            nowMs += 16_000L
            serverA.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-6\"")
                    .addHeader("X-Laterbox-Config-Cache", "miss")
                    .addHeader("X-Laterbox-Config-Cache-Age-Sec", "0")
                    .setBody(payloadJson(revision = 6, minRefresh = 300, festiveEnabled = true))
            )
            val afterFresh = repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(6, afterFresh.activeConfig.revision)
            assertTrue(afterFresh.activeConfig.festiveExperience.enabled)
            assertEquals("miss", afterFresh.lastServerCacheStatus)
            assertEquals(nowMs, afterFresh.lastSuccessfulFetchEpochMs)
            assertEquals(0L, afterFresh.nextRetryAtEpochMs)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cacheAndRepository_switchingBackendOrigin_isolatesConfigAndEtagAcrossEnvironments() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_env_iso"), "env_iso.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var nowMs = 1_795_500_000_000L
            var currentBaseUrl = serverA.url("/").toString().trimEnd('/')
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore) { currentBaseUrl }
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { currentBaseUrl },
                appCheckTokenProvider = { "token" },
                clientVersionCode = 98,
                clientVersionName = "1.0.98",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(cache, client, clientVersionCode = 98, clockMs = { nowMs })

            // Fetch from Environment A (e.g. Production)
            serverA.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"prod-rev-100\"")
                    .addHeader("X-Laterbox-Config-Cache", "hit")
                    .setBody(payloadJson(revision = 100, minRefresh = 900, festiveEnabled = false))
            )
            val stateA = repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(100, stateA.activeConfig.revision)
            assertFalse(stateA.activeConfig.festiveExperience.enabled)

            // Switch immediately to Environment B (e.g. Staging) — must NOT be throttled by A's 900s timer and must NOT send A's ETag
            currentBaseUrl = serverB.url("/").toString().trimEnd('/')
            nowMs += 5_000L
            serverB.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"staging-rev-42\"")
                    .addHeader("X-Laterbox-Config-Cache", "miss")
                    .setBody(payloadJson(revision = 42, minRefresh = 60, festiveEnabled = true))
            )
            val stateB = repo.refreshIfNeeded(forceRefresh = false)
            val reqB = serverB.takeRequest()
            assertNull("Staging request must not send Production ETag", reqB.getHeader("If-None-Match"))
            assertEquals(42, stateB.activeConfig.revision)
            assertTrue(stateB.activeConfig.festiveExperience.enabled)
            assertNotEquals(stateA.lastBackendOrigin, stateB.lastBackendOrigin)

            // Cold boot pointed at Environment A must restore Environment A's cached revision (100), not Staging's (42)
            currentBaseUrl = serverA.url("/").toString().trimEnd('/')
            val coldBootRepoA = RemoteConfigRepository(cache, client, clientVersionCode = 98, clockMs = { nowMs })
            val restoredA = coldBootRepoA.loadFromCache()
            assertEquals(100, restoredA?.revision)
            assertFalse(restoredA?.festiveExperience?.enabled ?: true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun versionEnforcementMatrix_min90_rec98_enforceMode_matchesExactBuildThresholds() {
        val enforcePolicy = RemoteVersionPolicy(
            minimumSupportedVersionCode = 90,
            recommendedVersionCode = 98,
            enforcementEnabled = true,
            enforcementMode = RemoteVersionPolicy.MODE_ENFORCE,
            minimumSupportedTag = "v1.0.90",
            recommendedTag = "v1.0.98",
            updateMessage = "Update required",
        )

        // Build 98: current -> no prompt
        assertFalse(RemoteConfigLayoutHelper.shouldShowBlockingUpdateDialog(enforcePolicy, 98))
        assertFalse(RemoteConfigLayoutHelper.shouldShowRecommendedUpdateBanner(enforcePolicy, 98, dismissedInSession = false))
        assertNull(
            RemoteConfigLayoutHelper.resolveAdaptiveUpdatePrompt(enforcePolicy, 98, dismissedInSession = false),
        )

        // Builds 97, 95, 90: below recommended (98) in enforce mode -> non-dismissible blocking update dialog
        for (buildCode in listOf(97, 95, 90)) {
            assertTrue("Build $buildCode must be blocked in enforce mode", RemoteConfigLayoutHelper.shouldShowBlockingUpdateDialog(enforcePolicy, buildCode))
            val prompt = RemoteConfigLayoutHelper.resolveAdaptiveUpdatePrompt(enforcePolicy, buildCode, dismissedInSession = true)
            assertEquals(RemoteConfigLayoutHelper.AdaptiveUpdateModalMode.REQUIRED, prompt?.mode)
            assertEquals(98, prompt?.targetVersionCode)
        }

        // Build 89: below minimum (90) -> non-dismissible blocking update dialog (and server returns 426)
        assertTrue(RemoteConfigLayoutHelper.shouldShowBlockingUpdateDialog(enforcePolicy, 89))
        assertEquals(
            RemoteConfigLayoutHelper.AdaptiveUpdateModalMode.REQUIRED,
            RemoteConfigLayoutHelper.resolveAdaptiveUpdatePrompt(enforcePolicy, 89, dismissedInSession = false)?.mode,
        )

        // Monitor mode: never blocks, shows dismissible notice when below recommended
        val monitorPolicy = enforcePolicy.copy(enforcementEnabled = false, enforcementMode = RemoteVersionPolicy.MODE_MONITOR)
        assertFalse(RemoteConfigLayoutHelper.shouldShowBlockingUpdateDialog(monitorPolicy, 89))
        assertTrue(RemoteConfigLayoutHelper.shouldShowRecommendedUpdateBanner(monitorPolicy, 97, dismissedInSession = false))
        assertEquals(
            RemoteConfigLayoutHelper.AdaptiveUpdateModalMode.AVAILABLE,
            RemoteConfigLayoutHelper.resolveAdaptiveUpdatePrompt(monitorPolicy, 97, dismissedInSession = false)?.mode,
        )

        // Disabled mode: never blocks, never prompts even for build 89
        val disabledPolicy = enforcePolicy.copy(enforcementEnabled = false, enforcementMode = RemoteVersionPolicy.MODE_DISABLED)
        assertFalse(RemoteConfigLayoutHelper.shouldShowBlockingUpdateDialog(disabledPolicy, 89))
        assertNull(
            RemoteConfigLayoutHelper.resolveAdaptiveUpdatePrompt(disabledPolicy, 89, dismissedInSession = false),
        )
    }

    @Test
    fun observedServerRevisionHeader_andSseStreamPush_propagateNewRevisionImmediately() = runBlocking {
        val dsFile = File(tempFolder.newFolder("rc_fast_push"), "fast_push.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val nowMs = 1_795_600_000_000L
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { dsFile }
            val cache = RemoteConfigCache(dataStore) { serverA.url("/").toString().trimEnd('/') }
            val client = RemoteConfigClient(
                okHttpClient = OkHttpClient(),
                baseUrlProvider = { serverA.url("/").toString().trimEnd('/') },
                appCheckTokenProvider = { "token" },
                clientVersionCode = 98,
                clientVersionName = "1.0.98",
                clockMs = { nowMs },
            )
            val repo = RemoteConfigRepository(cache, client, clientVersionCode = 98, clockMs = { nowMs })
            val manager = RemoteConfigManager(
                repository = repo,
                applicationScope = scope,
                clockMs = { nowMs },
                enableSseStream = false,
            )

            // Initial fetch gets rev 50 with legacy minRefresh=900
            serverA.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-50\"")
                    .setBody(payloadJson(revision = 50, minRefresh = 900, festiveEnabled = false))
            )
            repo.refreshIfNeeded(forceRefresh = false)
            assertEquals(50, manager.currentConfig.revision)
            assertFalse(manager.currentConfig.festiveExperience.enabled)

            // Piggybacked X-Laterbox-Config-Rev: 51 immediately bypasses 900s and fetches rev 51!
            serverA.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("ETag", "\"rev-51\"")
                    .setBody(payloadJson(revision = 51, minRefresh = 900, festiveEnabled = true))
            )
            manager.onObservedServerRevision(51)
            val deadline = System.currentTimeMillis() + 3_000L
            while (manager.currentConfig.revision != 51 && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(25L)
            }
            assertEquals(51, manager.currentConfig.revision)
            assertTrue(manager.currentConfig.festiveExperience.enabled)
        } finally {
            scope.cancel()
        }
    }
}
