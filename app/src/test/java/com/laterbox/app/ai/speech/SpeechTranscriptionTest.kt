package com.laterbox.app.ai.speech

import com.laterbox.app.ai.AiFailure
import com.laterbox.app.ai.LaterboxBackendAiClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpeechTranscriptionTest {

    private lateinit var server: MockWebServer
    private lateinit var tempFile: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tempFile = File.createTempFile("laterbox_stt_", ".m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempFile.delete()
    }

    @Test
    fun geminiTranscribeClient_routesAudioThroughBackendGatewayEndpoint() = runTest {
        val baseUrl = server.url("").toString().trimEnd('/')
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"text":"Find my Kotlin videos","model":"gemini-3.5-transcribe","source":"gateway"}""")
        )

        val backendClient = LaterboxBackendAiClient(
            baseUrlProvider = { baseUrl },
            appCheckTokenProvider = { "app-check-stt" }
        )
        val client = GeminiTranscribeClient(backendClient)
        val result = client.transcribe(RecordedAudio(tempFile, "audio/mp4", 1_500L))

        assertTrue("Expected Success, got $result", result is TranscribeResult.Success)
        assertEquals("Find my Kotlin videos", (result as TranscribeResult.Success).text)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/ai/v1/transcribe", req.path)
        assertEquals("app-check-stt", req.getHeader("X-Firebase-AppCheck"))
        val json = JSONObject(req.body.readUtf8())
        assertEquals("audio/mp4", json.getString("mimeType"))
        assertTrue(json.getString("audioBase64").isNotBlank())
    }

    @Test
    fun coordinator_fallsBackAcrossRecoverableErrors_showsBadge_andDeletesTempFile() = runTest(StandardTestDispatcher()) {
        val failures = listOf(
            AiFailure.RateLimited(429),
            AiFailure.Offline,
            AiFailure.Timeout,
            AiFailure.ServerError(503),
            AiFailure.MalformedResponse
        )

        for (failure in failures) {
            val audioFile = File.createTempFile("stt_case_", ".m4a").apply { writeBytes(byteArrayOf(9, 8, 7)) }
            val recorder = FakeRecorder(RecordedAudio(audioFile, "audio/mp4", 1_200L))
            var fallbackCalls = 0
            var delivered: String? = null

            val coordinator = SpeechTranscriptionCoordinator(
                recorder = recorder,
                gemini = object : GeminiSpeechTranscriber {
                    override suspend fun transcribe(audio: RecordedAudio) = TranscribeResult.Failure(failure)
                },
                fallback = object : AndroidFallbackRecognizer {
                    override suspend fun recognize(): String {
                        fallbackCalls++
                        return "Fallback draft text"
                    }
                },
                scope = this,
                badgeVisibleMs = 2_000L
            )

            assertTrue(coordinator.startRecording())
            assertFalse("Concurrent session must be rejected", coordinator.startRecording())

            coordinator.stopAndTranscribe { delivered = it }
            runCurrent()

            assertEquals("Expected fallback for $failure", 1, fallbackCalls)
            assertEquals("Fallback draft text", delivered)
            assertFalse("Temp audio file must be cleaned up", audioFile.exists())
            assertEquals("Using Android speech recognition", coordinator.state.value.statusLabel)

            advanceTimeBy(1_500L)
            assertTrue(coordinator.state.value.fallbackBadgeVisible)
            advanceTimeBy(1_000L)
            assertFalse(coordinator.state.value.fallbackBadgeVisible)
            assertNull(coordinator.state.value.statusLabel)
        }
    }

    @Test
    fun coordinator_neverFallsBackOnCancelOrEmptyAudio() = runTest(StandardTestDispatcher()) {
        val shortFile = File.createTempFile("stt_short_", ".m4a").apply { writeBytes(byteArrayOf(1)) }
        var geminiCalled = false
        var fallbackCalled = false

        val coordinator = SpeechTranscriptionCoordinator(
            recorder = FakeRecorder(RecordedAudio(shortFile, "audio/mp4", 120L)),
            gemini = object : GeminiSpeechTranscriber {
                override suspend fun transcribe(audio: RecordedAudio): TranscribeResult {
                    geminiCalled = true
                    return TranscribeResult.Success("x")
                }
            },
            fallback = object : AndroidFallbackRecognizer {
                override suspend fun recognize(): String {
                    fallbackCalled = true
                    return "should not happen"
                }
            },
            scope = this
        )

        coordinator.startRecording()
        coordinator.stopAndTranscribe {}
        advanceUntilIdle()
        assertFalse(geminiCalled)
        assertFalse(fallbackCalled)
        assertFalse(shortFile.exists())

        val cancelFile = File.createTempFile("stt_cancel_", ".m4a").apply { writeBytes(byteArrayOf(1, 2)) }
        val c2 = SpeechTranscriptionCoordinator(
            recorder = FakeRecorder(RecordedAudio(cancelFile, "audio/mp4", 2_000L)),
            gemini = object : GeminiSpeechTranscriber {
                override suspend fun transcribe(audio: RecordedAudio) = TranscribeResult.Success("x")
            },
            fallback = object : AndroidFallbackRecognizer {
                override suspend fun recognize() = "x"
            },
            scope = this
        )
        c2.startRecording()
        c2.cancel()
        advanceUntilIdle()
        assertFalse(cancelFile.exists())
        assertEquals(SpeechStatus.IDLE, c2.state.value.status)
    }

    @Test
    fun geminiTranscribeClient_maps429ToRateLimited() = runTest {
        val baseUrl = server.url("").toString().trimEnd('/')
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"detail":"quota"}"""))

        val client = GeminiTranscribeClient(
            LaterboxBackendAiClient(
                baseUrlProvider = { baseUrl },
                appCheckTokenProvider = { "app-check-stt" }
            )
        )
        val result = client.transcribe(RecordedAudio(tempFile, "audio/mp4", 1_500L))
        assertEquals(TranscribeResult.Failure(AiFailure.RateLimited(429)), result)
    }

    @Test
    fun coordinator_startDictation_skipsRecorderWhenOfflineOrInCooldown_andErrorsWhenUnavailable() = runTest(StandardTestDispatcher()) {
        val audioFile = File.createTempFile("stt_preflight_", ".m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        var recorderStarts = 0
        val countingRecorder = object : AudioRecorder {
            override var isRecording: Boolean = false
            override fun start(): Boolean {
                recorderStarts++
                isRecording = true
                return true
            }
            override fun stop(): RecordedAudio? {
                isRecording = false
                return RecordedAudio(audioFile, "audio/mp4", 1_200L)
            }
            override fun cancel() { isRecording = false }
        }

        var online = false
        var fallbackAvailable = true
        var delivered: String? = null
        val offlineCoordinator = SpeechTranscriptionCoordinator(
            recorder = countingRecorder,
            gemini = object : GeminiSpeechTranscriber {
                override suspend fun transcribe(audio: RecordedAudio) = TranscribeResult.Success("unused")
            },
            fallback = object : AndroidFallbackRecognizer {
                override fun isAvailable(): Boolean = fallbackAvailable
                override suspend fun recognize(): String = "Live Android dictation"
            },
            scope = this,
            isNetworkAvailable = { online },
            badgeVisibleMs = 2_000L
        )

        offlineCoordinator.startDictation { delivered = it }
        runCurrent()
        assertEquals(0, recorderStarts)
        assertEquals("Live Android dictation", delivered)
        assertTrue(offlineCoordinator.state.value.fallbackBadgeVisible)
        advanceTimeBy(2_500L)

        fallbackAvailable = false
        offlineCoordinator.startDictation {}
        runCurrent()
        assertEquals(0, recorderStarts)
        assertEquals(SpeechStatus.ERROR, offlineCoordinator.state.value.status)

        online = true
        fallbackAvailable = true
        var clock = 1_000L
        var deliveredAfterCooldown: String? = null
        val cooldownCoordinator = SpeechTranscriptionCoordinator(
            recorder = countingRecorder,
            gemini = object : GeminiSpeechTranscriber {
                override suspend fun transcribe(audio: RecordedAudio) =
                    TranscribeResult.Failure(AiFailure.RateLimited(429))
            },
            fallback = object : AndroidFallbackRecognizer {
                override fun isAvailable(): Boolean = true
                override suspend fun recognize(): String = "Direct fallback during cooldown"
            },
            scope = this,
            isNetworkAvailable = { true },
            nowMs = { clock },
            rateLimitCooldownMs = 60_000L,
            badgeVisibleMs = 1_000L
        )
        cooldownCoordinator.startDictation { deliveredAfterCooldown = it }
        runCurrent()
        assertEquals(1, recorderStarts)
        cooldownCoordinator.stopAndTranscribe()
        runCurrent()
        assertEquals("Direct fallback during cooldown", deliveredAfterCooldown)
        advanceTimeBy(1_500L)

        clock += 5_000L
        deliveredAfterCooldown = null
        cooldownCoordinator.startDictation { deliveredAfterCooldown = it }
        runCurrent()
        assertEquals(1, recorderStarts)
        assertEquals("Direct fallback during cooldown", deliveredAfterCooldown)
    }

    private class FakeRecorder(private val audio: RecordedAudio) : AudioRecorder {
        override var isRecording: Boolean = false
        override fun start(): Boolean {
            if (isRecording) return false
            isRecording = true
            return true
        }
        override fun stop(): RecordedAudio? {
            if (!isRecording) return null
            isRecording = false
            return audio
        }
        override fun cancel() {
            isRecording = false
            audio.file.delete()
        }
    }
}
