package com.laterbox.app.ai

import androidx.compose.runtime.Immutable
import com.laterbox.app.data.reader.ArticleBlock
import com.laterbox.app.data.reader.ExtractedArticle
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.movies.domain.model.MediaDetails
import org.json.JSONObject

@Immutable
enum class AssistantContextKind(val displayLabel: String) {
    SAVED_ITEM("Saved Link"),
    ARTICLE("Article"),
    MEDIA("Movie & TV"),
    COLLECTION("Collection"),
    TRANSCRIPT("Transcript")
}

@Immutable
data class AssistantContextPayload(
    val kind: AssistantContextKind,
    val targetId: String,
    val title: String,
    val subtitle: String? = null,
    val url: String? = null,
    val excerpt: String? = null,
    val sourceRoute: String? = null,
    val defaultPrompt: String = "Summarize this and suggest next steps",
    val posterUrl: String? = null,
    val providerId: String? = null,
    val mediaKind: String? = null
) {
    fun sanitized(): AssistantContextPayload {
        val cleanTitle = title.trim().ifBlank { subtitle?.trim().orEmpty() }.ifBlank { kind.displayLabel }.take(140)
        val cleanSubtitle = subtitle?.trim()?.takeIf { it.isNotBlank() }?.take(100)
        val cleanUrl = url?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }?.take(512)
        val cleanExcerpt = excerpt
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.take(MAX_EXCERPT_CHARS)
        val cleanPrompt = defaultPrompt.trim().ifBlank { "Help me with this ${kind.displayLabel.lowercase()}" }.take(200)
        val cleanPoster = posterUrl?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }?.take(512)
        return copy(
            targetId = targetId.trim().take(128),
            title = cleanTitle,
            subtitle = cleanSubtitle,
            url = cleanUrl,
            excerpt = cleanExcerpt,
            sourceRoute = sourceRoute?.trim()?.take(128),
            defaultPrompt = cleanPrompt,
            posterUrl = cleanPoster,
            providerId = providerId?.trim()?.takeIf { it.isNotBlank() }?.take(64),
            mediaKind = mediaKind?.trim()?.takeIf { it.isNotBlank() }?.take(32)
        )
    }

    fun buildContextualPrompt(userMessage: String): String {
        val trimmedQuestion = userMessage.trim().ifBlank { defaultPrompt }
        val clean = sanitized()
        return buildString {
            append("[Context: ${clean.kind.displayLabel}] ")
            append(clean.title)
            clean.subtitle?.let { append(" ($it)") }
            if (!clean.providerId.isNullOrBlank()) {
                append("\nReference: provider=${clean.providerId}, target_id=${clean.targetId}")
                clean.mediaKind?.let { append(", kind=$it") }
            }
            clean.url?.let { append("\nURL: $it") }
            clean.excerpt?.let { append("\nExcerpt: $it") }
            append("\n\nUser request: ")
            append(trimmedQuestion)
        }
    }

    fun toJson(): String {
        val clean = sanitized()
        return JSONObject().apply {
            put("kind", clean.kind.name)
            put("targetId", clean.targetId)
            put("title", clean.title)
            clean.subtitle?.let { put("subtitle", it) }
            clean.url?.let { put("url", it) }
            clean.excerpt?.let { put("excerpt", it) }
            clean.sourceRoute?.let { put("sourceRoute", it) }
            put("defaultPrompt", clean.defaultPrompt)
            clean.posterUrl?.let { put("posterUrl", it) }
            clean.providerId?.let { put("providerId", it) }
            clean.mediaKind?.let { put("mediaKind", it) }
        }.toString()
    }

    companion object {
        const val MAX_EXCERPT_CHARS = 3600

        fun fromJson(raw: String?): AssistantContextPayload? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val kind = runCatching { AssistantContextKind.valueOf(obj.optString("kind")) }
                    .getOrDefault(AssistantContextKind.SAVED_ITEM)
                AssistantContextPayload(
                    kind = kind,
                    targetId = obj.optString("targetId", ""),
                    title = obj.optString("title", ""),
                    subtitle = obj.optString("subtitle").takeIf { it.isNotBlank() },
                    url = obj.optString("url").takeIf { it.isNotBlank() },
                    excerpt = obj.optString("excerpt").takeIf { it.isNotBlank() },
                    sourceRoute = obj.optString("sourceRoute").takeIf { it.isNotBlank() },
                    defaultPrompt = obj.optString("defaultPrompt", "Summarize this and suggest next steps"),
                    posterUrl = obj.optString("posterUrl").takeIf { it.isNotBlank() },
                    providerId = obj.optString("providerId").takeIf { it.isNotBlank() },
                    mediaKind = obj.optString("mediaKind").takeIf { it.isNotBlank() }
                ).sanitized()
            }.getOrNull()
        }

        fun forTranscript(
            videoTitle: String,
            videoUrl: String? = null,
            transcriptText: String,
            sourceRoute: String? = "transcript"
        ): AssistantContextPayload {
            val cleanTitle = videoTitle.trim().ifBlank { "YouTube Transcript" }
            return AssistantContextPayload(
                kind = AssistantContextKind.TRANSCRIPT,
                targetId = videoUrl?.hashCode()?.toString() ?: cleanTitle.hashCode().toString(),
                title = cleanTitle,
                subtitle = "YouTube Transcript",
                url = videoUrl,
                excerpt = transcriptText,
                sourceRoute = sourceRoute,
                defaultPrompt = "Pull the key takeaways from \"$cleanTitle\""
            ).sanitized()
        }

        fun forSavedLink(
            link: SavedLink,
            sourceRoute: String? = null,
            articleTextExcerpt: String? = null
        ): AssistantContextPayload {
            val isArticle = !articleTextExcerpt.isNullOrBlank()
            val snippet = articleTextExcerpt?.takeIf { it.isNotBlank() }
                ?: link.personalNote?.takeIf { it.isNotBlank() }
                ?: link.description?.takeIf { it.isNotBlank() }
            return AssistantContextPayload(
                kind = if (isArticle) AssistantContextKind.ARTICLE else AssistantContextKind.SAVED_ITEM,
                targetId = link.id.toString(),
                title = link.title.ifBlank { link.domain },
                subtitle = link.domain,
                url = link.originalUrl,
                excerpt = snippet,
                sourceRoute = sourceRoute,
                defaultPrompt = if (isArticle) {
                    "Summarize the key ideas from \"${link.title.ifBlank { link.domain }}\""
                } else {
                    "Tell me what \"${link.title.ifBlank { link.domain }}\" is about and what to do next"
                }
            ).sanitized()
        }

        fun forArticle(
            link: SavedLink,
            article: ExtractedArticle?,
            sourceRoute: String? = null
        ): AssistantContextPayload {
            val extractedExcerpt = article?.blocks
                ?.take(20)
                ?.mapNotNull { block ->
                    when (block) {
                        is ArticleBlock.Heading -> block.text
                        is ArticleBlock.Paragraph -> block.text
                        is ArticleBlock.Quote -> block.text
                        is ArticleBlock.BulletItem -> "• ${block.text}"
                        is ArticleBlock.CodeBlock -> block.text.take(400).takeIf { it.isNotBlank() }?.let { "```$it```" }
                    }
                }
                ?.joinToString("\n")
                ?.takeIf { it.isNotBlank() }
            return forSavedLink(
                link = link,
                sourceRoute = sourceRoute,
                articleTextExcerpt = extractedExcerpt ?: link.description
            ).copy(
                kind = AssistantContextKind.ARTICLE,
                defaultPrompt = "Summarize the key takeaways from \"${article?.title?.takeIf { it.isNotBlank() } ?: link.title.ifBlank { link.domain }}\""
            ).sanitized()
        }

        fun forMovieDetail(
            details: MediaDetails,
            sourceRoute: String? = null
        ): AssistantContextPayload {
            val summary = details.summary
            val yearLabel = summary.releaseYear?.toString()?.takeIf { it.isNotBlank() }
            val kindLabel = summary.kind.label
            val subtitle = listOfNotNull(yearLabel, kindLabel).joinToString(" · ").takeIf { it.isNotBlank() }
            val synopsis = details.fullDescription.takeIf { it.isNotBlank() } ?: summary.summary
            return AssistantContextPayload(
                kind = AssistantContextKind.MEDIA,
                targetId = summary.compositeId,
                title = summary.title,
                subtitle = subtitle,
                excerpt = synopsis,
                sourceRoute = sourceRoute,
                defaultPrompt = "Should I watch \"${summary.title}\"? Give me a spoiler-free overview.",
                posterUrl = summary.posterUrl,
                providerId = summary.providerId,
                mediaKind = summary.kind.wireValue
            ).sanitized()
        }

        fun forCollection(
            collectionId: Long,
            collectionName: String,
            itemCount: Int,
            sourceRoute: String? = null,
            itemTitles: List<String> = emptyList()
        ): AssistantContextPayload {
            val itemsExcerpt = itemTitles
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .take(20)
                .takeIf { it.isNotEmpty() }
                ?.joinToString(separator = "\n") { "• $it" }
            return AssistantContextPayload(
                kind = AssistantContextKind.COLLECTION,
                targetId = collectionId.toString(),
                title = collectionName,
                subtitle = "$itemCount saved ${if (itemCount == 1) "item" else "items"}",
                excerpt = itemsExcerpt,
                sourceRoute = sourceRoute,
                defaultPrompt = "Help me organize or summarize items in my \"$collectionName\" collection"
            ).sanitized()
        }
    }
}
