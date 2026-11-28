package com.laterbox.app.ai

import com.laterbox.app.ai.speech.TranscribeResult
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeminiClientTest {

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

    @Test
    fun backendClient_routesChatStreamDigestHealthAndTranscribeThroughGateway() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"status":"ok","geminiConfigured":true,"gatewayPaused":false}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"title":"Ready for Coroutines?","body":"Take five minutes for that saved Kotlin guide.","source":"gemini-3.5-flash-lite"}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"text":"Open my watchlist","model":"gemini-3.5-transcribe","source":"gateway"}""")
        )
        val sse = buildString {
            append("event: response_start\n")
            append("data: {\"manifestRevision\":\"rev1\",\"manifestSynced\":true}\n\n")
            append("event: text_delta\n")
            append("data: {\"chunk\":\"Hello \"}\n\n")
            append("event: response_complete\n")
            append("data: {\"fullText\":\"Hello Laterbox!\",\"displayText\":\"Hello Laterbox!\",\"actions\":[]}\n\n")
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sse)
        )

        val baseUrl = server.url("").toString().trimEnd('/')
        val client = LaterboxBackendAiClient(
            baseUrlProvider = { baseUrl },
            appCheckTokenProvider = { "app-check-tok" },
            extraHeadersProvider = {
                mapOf(
                    "X-Laterbox-User-Token" to "user-jwt-1",
                    "X-Laterbox-Install-Id" to "install-xyz"
                )
            }
        )

        val health = SmartDigestEngine.testGatewayConnection(client)
        assertTrue(health.first)
        assertTrue(health.second.contains("Connected"))

        val sampleLink = SavedLink(
            id = 7L,
            originalUrl = "https://kotlinlang.org/docs/coroutines",
            normalizedUrl = "https://kotlinlang.org/docs/coroutines",
            title = "Coroutines",
            domain = "kotlinlang.org",
            contentType = ContentType.ARTICLE
        )
        val digest = SmartDigestEngine.generateDigestCopy(sampleLink, userName = "Timi", backendAiClient = client)
        assertTrue(digest is AiCopyResult.Success)
        val copy = (digest as AiCopyResult.Success).copy
        assertEquals("Ready for Coroutines?", copy.title)
        assertTrue(copy.isAiGenerated)

        val transcribe = client.transcribeAudio(byteArrayOf(1, 2, 3, 4, 5, 6), mimeType = "audio/mp4")
        assertTrue(transcribe is TranscribeResult.Success)
        assertEquals("Open my watchlist", (transcribe as TranscribeResult.Success).text)

        val events = client.streamChat(
            conversationId = "c-1",
            turns = listOf(GeminiTurn(GeminiRole.USER, "Hi")),
            capabilitySnapshot = CapabilitySnapshot(),
            runtimeContextBlock = "ctx"
        ).toList()
        assertTrue(events.any { it is BackendAiStreamEvent.TextDelta && it.chunk == "Hello " })
        assertTrue(events.any { it is BackendAiStreamEvent.Completed && it.displayText == "Hello Laterbox!" })

        val reqHealth = server.takeRequest()
        assertEquals("/ai/v1/health", reqHealth.path)

        val reqDigest = server.takeRequest()
        assertEquals("/ai/v1/digest", reqDigest.path)
        assertEquals("app-check-tok", reqDigest.getHeader("X-Firebase-AppCheck"))
        assertEquals("user-jwt-1", reqDigest.getHeader("X-Laterbox-User-Token"))
        assertEquals("install-xyz", reqDigest.getHeader("X-Laterbox-Install-Id"))

        val reqTranscribe = server.takeRequest()
        assertEquals("/ai/v1/transcribe", reqTranscribe.path)
        val transcribeBody = JSONObject(reqTranscribe.body.readUtf8())
        assertTrue(transcribeBody.getString("audioBase64").isNotBlank())

        val reqStream = server.takeRequest()
        assertEquals("/ai/v1/chat/stream", reqStream.path)
        assertEquals("user-jwt-1", reqStream.getHeader("X-Laterbox-User-Token"))
    }

    @Test
    fun backendClient_mapsOfflinePortAndErrorsGracefully() = runBlocking {
        val freePort = ServerSocket(0).use { it.localPort }
        val deadBaseUrl = "http://127.0.0.1:$freePort"
        val client = LaterboxBackendAiClient(
            baseUrlProvider = { deadBaseUrl },
            appCheckTokenProvider = { "app-check" }
        )

        val digestOffline = SmartDigestEngine.generateDigestCopy(
            link = SavedLink(
                id = 1L,
                originalUrl = "https://example.com",
                normalizedUrl = "https://example.com",
                title = "Example",
                domain = "example.com",
                contentType = ContentType.ARTICLE
            ),
            backendAiClient = client
        )
        assertEquals(AiCopyResult.Failure(AiFailure.Offline), digestOffline)

        val streamOffline = client.streamChat(
            conversationId = "c-offline",
            turns = listOf(GeminiTurn(GeminiRole.USER, "hello")),
            capabilitySnapshot = CapabilitySnapshot(),
            runtimeContextBlock = "ctx"
        ).toList()
        assertEquals(1, streamOffline.size)
        val err = streamOffline.single() as BackendAiStreamEvent.Error
        assertEquals("NETWORK_UNREACHABLE", err.code)
        assertNotNull(err.message)
    }

    @Test
    fun redactSecrets_scrubsExplicitAndPatternApiKeys() {
        val key = "custom-secret-token-xyz"
        val aiza = "AIzaSyAbCdEfGhIjKlMnOpQrStUvWxYz123456"
        val cleaned = GeminiClient.redactSecrets("Failed calling with $key and $aiza", key)
        assertFalse(cleaned.contains(key))
        assertFalse(cleaned.contains(aiza))
        assertTrue(cleaned.contains("[REDACTED]"))
        assertTrue(cleaned.contains("[REDACTED_KEY]"))
    }
}
