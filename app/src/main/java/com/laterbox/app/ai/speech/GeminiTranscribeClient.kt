package com.laterbox.app.ai.speech

import com.laterbox.app.ai.AiFailure
import com.laterbox.app.ai.LaterboxBackendAiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface TranscribeResult {
    data class Success(val text: String) : TranscribeResult
    data class Failure(val reason: AiFailure) : TranscribeResult
}

interface GeminiSpeechTranscriber {
    suspend fun transcribe(audio: RecordedAudio): TranscribeResult
}

/**
 * Recorded-audio transcription routed strictly through Laterbox Backend `/ai/v1/transcribe`.
 * Keeps payload size bounded before encoding to avoid unnecessary bandwidth usage.
 */
class GeminiTranscribeClient(
    private val backendAiClient: LaterboxBackendAiClient?
) : GeminiSpeechTranscriber {

    override suspend fun transcribe(audio: RecordedAudio): TranscribeResult {
        val client = backendAiClient
            ?: return TranscribeResult.Failure(AiFailure.Offline)

        return try {
            val bytes = withContext(Dispatchers.IO) {
                val len = audio.file.length()
                if (len <= 0L || len > MAX_INLINE_BYTES) null else audio.file.readBytes()
            } ?: return TranscribeResult.Failure(AiFailure.ServerError(413, "Audio clip is empty or too large"))

            client.transcribeAudio(
                audioBytes = bytes,
                mimeType = audio.mimeType
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            TranscribeResult.Failure(AiFailure.ServerError(-1))
        }
    }

    companion object {
        const val MAX_INLINE_BYTES = 5L * 1024L * 1024L
    }
}
