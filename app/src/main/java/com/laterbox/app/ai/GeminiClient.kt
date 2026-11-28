package com.laterbox.app.ai

/**
 * Shared Assistant turn models and secret-redaction helpers.
 * Direct on-device Google AI SDK / key-based HTTP calls were removed so all model traffic
 * routes through [LaterboxBackendAiClient] and the backend Model Gateway.
 */
enum class GeminiRole(val apiValue: String) {
    USER("user"),
    MODEL("model")
}

data class GeminiTurn(
    val role: GeminiRole,
    val text: String
)

data class GeminiGenerationOptions(
    val temperature: Float = 0.7f,
    val maxOutputTokens: Int = 1024
)

object GeminiClient {

    fun redactSecrets(text: String?, apiKey: String? = null): String {
        if (text.isNullOrBlank()) return ""
        var cleaned = text
        if (!apiKey.isNullOrBlank()) {
            cleaned = cleaned.replace(apiKey, "[REDACTED]")
        }
        cleaned = cleaned.replace(Regex("AIza[0-9A-Za-z_-]{20,}"), "[REDACTED_KEY]")
        return cleaned
    }
}
