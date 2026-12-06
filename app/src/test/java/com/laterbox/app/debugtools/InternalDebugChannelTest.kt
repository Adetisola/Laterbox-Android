package com.laterbox.app.debugtools

import com.laterbox.app.BuildConfig
import com.laterbox.app.remoteconfig.LaterboxClientHeadersInterceptor
import com.laterbox.app.update.DebugUpdateManifest
import com.laterbox.app.update.GitHubUpdateChecker
import com.laterbox.app.update.UpdateCheckResult
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InternalDebugChannelTest {

    @Test
    fun `debug update manifest parses and selects best ABI`() {
        val json = """
            {
              "schema_version": 1,
              "channel": "internal",
              "application_id": "com.laterbox.app.debug",
              "version_code": 1005,
              "version_name": "1.0.96-debug.1005",
              "git_commit_sha": "abc1234",
              "build_timestamp_utc": "2026-12-06T00:00:00Z",
              "signing_cert_sha256": "68:63:56:87:51:E2:0E:EA:D8:57:6F:69:2B:0B:89:10:26:58:1E:F7:FA:59:AC:58:8A:11:2F:01:3B:13:67:56",
              "release_notes": "Test build",
              "assets": {
                "arm64-v8a": {
                  "name": "Laterbox-Debug-ARM64.apk",
                  "download_url": "https://example.com/arm64.apk",
                  "sha256": "aaaa",
                  "size_bytes": 1234
                },
                "universal": {
                  "name": "Laterbox-Debug-Universal.apk",
                  "download_url": "https://example.com/uni.apk",
                  "sha256": "bbbb",
                  "size_bytes": 2345
                }
              }
            }
        """.trimIndent()

        val manifest = DebugUpdateManifest.parse(json)
        assertNotNull(manifest)
        assertEquals(1005, manifest!!.versionCode)
        assertEquals("6863568751e20eead8576f692b0b891026581ef7fa59ac588a112f013b136756", manifest.signingCertSha256)
        assertEquals("Laterbox-Debug-ARM64.apk", manifest.selectAssetForAbis(listOf("arm64-v8a", "armeabi-v7a"))?.name)
        assertEquals("Laterbox-Debug-Universal.apk", manifest.selectAssetForAbis(listOf("x86_64"))?.name)
    }

    @Test
    fun `evaluateDebugManifest rejects mismatched package, channel, and signer`() {
        val base = DebugUpdateManifest.parse(
            """
            {
              "channel": "internal",
              "application_id": "com.laterbox.app.debug",
              "version_code": 1005,
              "version_name": "1.0.96-debug.1005",
              "signing_cert_sha256": "6863568751e20eead8576f692b0b891026581ef7fa59ac588a112f013b136756",
              "assets": {
                "universal": { "name": "u.apk", "download_url": "https://example.com/u.apk", "sha256": "abc", "size_bytes": 10 }
              }
            }
            """.trimIndent()
        )!!

        val wrongPkg = GitHubUpdateChecker.evaluateDebugManifest(
            manifest = base.copy(applicationId = "com.laterbox.app"),
            currentVersionCode = 1000,
            currentVersionName = "1.0.96-debug.1000",
            deviceSupportedAbis = arrayOf("arm64-v8a"),
            expectedPackageName = "com.laterbox.app.debug",
            expectedSignerSha256 = "6863568751e20eead8576f692b0b891026581ef7fa59ac588a112f013b136756",
            releaseTitle = "Debug",
            releasePageUrl = "https://example.com",
        )
        assertTrue(wrongPkg is UpdateCheckResult.InvalidRelease)

        val wrongChannel = GitHubUpdateChecker.evaluateDebugManifest(
            manifest = base.copy(channel = "public"),
            currentVersionCode = 1000,
            currentVersionName = "1.0.96-debug.1000",
            deviceSupportedAbis = arrayOf("arm64-v8a"),
            expectedPackageName = "com.laterbox.app.debug",
            expectedSignerSha256 = "6863568751e20eead8576f692b0b891026581ef7fa59ac588a112f013b136756",
            releaseTitle = "Debug",
            releasePageUrl = "https://example.com",
        )
        assertTrue(wrongChannel is UpdateCheckResult.InvalidRelease)

        val wrongSigner = GitHubUpdateChecker.evaluateDebugManifest(
            manifest = base.copy(signingCertSha256 = "deadbeef"),
            currentVersionCode = 1000,
            currentVersionName = "1.0.96-debug.1000",
            deviceSupportedAbis = arrayOf("arm64-v8a"),
            expectedPackageName = "com.laterbox.app.debug",
            expectedSignerSha256 = "6863568751e20eead8576f692b0b891026581ef7fa59ac588a112f013b136756",
            releaseTitle = "Debug",
            releasePageUrl = "https://example.com",
        )
        assertTrue(wrongSigner is UpdateCheckResult.InvalidRelease)

        val valid = GitHubUpdateChecker.evaluateDebugManifest(
            manifest = base,
            currentVersionCode = 1000,
            currentVersionName = "1.0.96-debug.1000",
            deviceSupportedAbis = arrayOf("arm64-v8a"),
            expectedPackageName = "com.laterbox.app.debug",
            expectedSignerSha256 = "6863568751e20eead8576f692b0b891026581ef7fa59ac588a112f013b136756",
            releaseTitle = "Debug",
            releasePageUrl = "https://example.com",
        )
        assertTrue(valid is UpdateCheckResult.UpdateAvailable)
        assertEquals("abc", (valid as UpdateCheckResult.UpdateAvailable).updateInfo.expectedSha256)
    }

    @Test
    fun `client headers interceptor attaches channel headers and fails closed when staging unconfigured`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            var allowed = false
            val client = OkHttpClient.Builder()
                .addInterceptor(
                    LaterboxClientHeadersInterceptor(
                        clientVersionCode = 1001,
                        clientVersionName = "1.0.96-debug.1001",
                        backendBaseUrlProvider = { baseUrl },
                        channel = "internal",
                        packageName = "com.laterbox.app.debug",
                        backendOperationAllowedProvider = { allowed },
                    )
                )
                .build()

            // Fail-closed: non-health call returns 503 without hitting server
            client.newCall(Request.Builder().url("$baseUrl/config/v1/published").build()).execute().use { resp ->
                assertEquals(503, resp.code)
            }
            assertEquals(0, server.requestCount)

            // When allowed, attaches X-Laterbox-Channel and X-Laterbox-Package
            allowed = true
            client.newCall(Request.Builder().url("$baseUrl/config/v1/published").build()).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            val recorded = server.takeRequest()
            assertEquals("internal", recorded.getHeader(LaterboxClientHeadersInterceptor.HEADER_CHANNEL))
            assertEquals("com.laterbox.app.debug", recorded.getHeader(LaterboxClientHeadersInterceptor.HEADER_PACKAGE))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `flavor BuildConfig flags match channel isolation`() {
        if (BuildConfig.IS_INTERNAL_DEBUG_APP) {
            assertEquals("internal", BuildConfig.APP_CHANNEL)
            assertEquals("com.laterbox.app.debug", BuildConfig.APPLICATION_ID)
            assertEquals("Adetisola/Laterbox-Dist-Staging", BuildConfig.DEBUG_UPDATE_REPO)
        } else {
            assertEquals("public", BuildConfig.APP_CHANNEL)
            assertEquals("com.laterbox.app", BuildConfig.APPLICATION_ID)
            assertFalse(BuildConfig.IS_INTERNAL_DEBUG_APP)
        }
    }
}
