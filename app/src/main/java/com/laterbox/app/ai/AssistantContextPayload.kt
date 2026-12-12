package com.laterbox.app.ai

import androidx.compose.runtime.Immutable
import com.laterbox.app.data.reader.ArticleBlock
import com.laterbox.app.data.reader.ExtractedArticle
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.movies.domain.model.MediaDetails

@Immutable
enum class AssistantContextKind(val displayLabel: String) {
    SAVED_ITEM("Saved Link"),
    ARTICLE("Article"),
    MEDIA("Movie & TV"),
    COLLECTION("Collection")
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
        val obj = org.json.JSONObject()
        obj.put("kind", kind.name)
        obj.put("targetId", targetId)
        obj.put("title", title)
        subtitle?.let { obj.put("subtitle", it) }
        url?.let { obj.put("url", it) }
        excerpt?.let { obj.put("excerpt", it) }
        sourceRoute?.let { obj.put("sourceRoute", it) }
        obj.put("defaultPrompt", defaultPrompt)
        posterUrl?.let { obj.put("posterUrl", it) }
        providerId?.let { obj.put("providerId", it) }
        mediaKind?.let { obj.put("mediaKind", it) }
        return obj.toString()
    }

    companion object {
        const val MAX_EXCERPT_CHARS = 1200

        fun fromJson(json: String?): AssistantContextPayload? {
            if (json.isNullOrBlank()) return null
            return try {
                val obj = org.json.JSONObject(json)
                val kind = AssistantContextKind.valueOf(obj.optString("kind", "SAVED_ITEM"))
                AssistantContextPayload(
                    kind = kind,
                    targetId = obj.optString("targetId", ""),
                    title = obj.optString("title", ""),
                    subtitle = obj.optString("subtitle", null).takeIf { it.isNotBlank() },
                    url = obj.optString("url", null).takeIf { it.isNotBlank() },
                    excerpt = obj.optString("excerpt", null).takeIf { it.isNotBlank() },
                    sourceRoute = obj.optString("sourceRoute", null).takeIf { it.isNotBlank() },
                    defaultPrompt = obj.optString("defaultPrompt", "Summarize this and suggest next steps"),
                    posterUrl = obj.optString("posterUrl", null).takeIf { it.isNotBlank() },
                    providerId = obj.optString("providerId", null).takeIf { it.isNotBlank() },
                    mediaKind = obj.optString("mediaKind", null).takeIf { it.isNotBlank() }
                )
            } catch (_: Throwable) {
                null
            }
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
                ?.take(8)
                ?.mapNotNull { block ->
                    when (block) {
                        is ArticleBlock.Heading -> block.text
                        is ArticleBlock.Paragraph -> block.text
                        is ArticleBlock.Quote -> block.text
                        is ArticleBlock.BulletItem -> "• ${block.text}"
                        is ArticleBlock.CodeBlock -> null
                    }
                }
                ?.joinToString(" ")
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
            sourceRoute: String? = null
        ): AssistantContextPayload {
            return AssistantContextPayload(
                kind = AssistantContextKind.COLLECTION,
                targetId = collectionId.toString(),
                title = collectionName,
                subtitle = "$itemCount saved ${if (itemCount == 1) "item" else "items"}",
                sourceRoute = sourceRoute,
                defaultPrompt = "Help me organize or summarize items in my \"$collectionName\" collection"
            ).sanitized()
        }
    }
}
