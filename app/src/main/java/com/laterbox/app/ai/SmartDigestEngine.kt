package com.laterbox.app.ai

import com.laterbox.app.domain.model.SavedLink
import org.json.JSONObject

object SmartDigestEngine {

    suspend fun generateDigestCopy(
        link: SavedLink,
        userName: String? = null,
        origin: ReminderOrigin = ReminderOrigin.SMART_DIGEST,
        backendAiClient: LaterboxBackendAiClient? = null
    ): AiCopyResult {
        if (backendAiClient == null) {
            return AiCopyResult.Failure(AiFailure.Offline)
        }
        val itemsSummary = buildItemSummary(link)
        val topics = buildList {
            add(link.contentType.displayName)
            val site = link.siteName?.takeIf { it.isNotBlank() } ?: link.domain
            if (site.isNotBlank()) add(site)
        }
        return backendAiClient.generateDigest(
            itemsSummary = itemsSummary,
            digestType = origin.name,
            pendingCount = 1,
            topTopics = topics,
            userName = userName
        )
    }

    suspend fun testGatewayConnection(backendAiClient: LaterboxBackendAiClient?): Pair<Boolean, String> {
        if (backendAiClient == null) {
            return Pair(false, "Assistant gateway client is not initialized.")
        }
        val health = backendAiClient.checkHealth()
            ?: return Pair(false, "Unable to reach Laterbox Assistant gateway. Check your connection.")
        return when {
            health.gatewayPaused -> Pair(false, "Laterbox Assistant gateway is temporarily paused for maintenance.")
            health.status.equals("ok", ignoreCase = true) && health.geminiConfigured ->
                Pair(true, "Connected to Laterbox Assistant gateway")
            health.status.equals("ok", ignoreCase = true) ->
                Pair(true, "Connected to Laterbox Assistant gateway (deterministic mode active)")
            else ->
                Pair(false, "Laterbox Assistant gateway reported status: ${health.status}")
        }
    }

    private fun buildItemSummary(link: SavedLink): String {
        val parts = buildList {
            add("Title: ${link.title.take(120).ifBlank { link.domain }}")
            add("Site: ${link.siteName ?: link.domain}")
            add("Type: ${link.contentType.displayName}")
            if (!link.personalNote.isNullOrBlank()) {
                add("User note: ${link.personalNote.take(300)}")
            }
            if (!link.description.isNullOrBlank()) {
                add("Description: ${link.description.take(160)}")
            }
        }
        return parts.joinToString("\n")
    }

    fun parseAiResponse(rawText: String, origin: ReminderOrigin = ReminderOrigin.SMART_DIGEST): SmartReminderCopy? {
        val clean = rawText
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val titleMatch = Regex("\"title\"\\s*:\\s*\"([^\"]+)\"").find(clean)?.groupValues?.get(1)?.trim()
        val bodyMatch = Regex("\"body\"\\s*:\\s*\"([^\"]+)\"").find(clean)?.groupValues?.get(1)?.trim()

        if (!titleMatch.isNullOrBlank() && !bodyMatch.isNullOrBlank()) {
            return SmartReminderCopy(
                title = titleMatch.take(50),
                body = bodyMatch.take(150),
                isAiGenerated = true,
                origin = origin
            )
        }

        return try {
            val jsonObject = JSONObject(clean)
            val title = jsonObject.optString("title").trim()
            val body = jsonObject.optString("body").trim()

            if (title.isNotEmpty() && body.isNotEmpty()) {
                SmartReminderCopy(
                    title = title.take(50),
                    body = body.take(150),
                    isAiGenerated = true,
                    origin = origin
                )
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
