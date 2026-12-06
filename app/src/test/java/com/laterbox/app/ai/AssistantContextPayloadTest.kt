package com.laterbox.app.ai

import com.laterbox.app.data.reader.ArticleBlock
import com.laterbox.app.data.reader.ExtractedArticle
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantContextPayloadTest {

    @Test
    fun forSavedLink_sanitizesFieldsAndBuildsFocusedPrompt() {
        val link = SavedLink(
            id = 42L,
            originalUrl = "https://example.com/compose-internals",
            normalizedUrl = "https://example.com/compose-internals",
            title = "  Deep Dive into Compose Layouts  ",
            description = "Long description with   extra   whitespace",
            domain = "example.com",
            contentType = ContentType.ARTICLE
        )

        val payload = AssistantContextPayload.forSavedLink(link, sourceRoute = "inbox")

        assertEquals(AssistantContextKind.SAVED_ITEM, payload.kind)
        assertEquals("42", payload.targetId)
        assertEquals("Deep Dive into Compose Layouts", payload.title)
        assertEquals("example.com", payload.subtitle)
        assertEquals("https://example.com/compose-internals", payload.url)
        assertEquals("Long description with extra whitespace", payload.excerpt)
        val prompt = payload.buildContextualPrompt("Summarize key takeaways")
        assertTrue(prompt.contains("[Context: Saved Link]"))
        assertTrue(prompt.contains("Summarize key takeaways"))
    }

    @Test
    fun forArticle_boundsLargeArticleExcerptToMaxChars() {
        val link = SavedLink(
            id = 7L,
            originalUrl = "https://example.com/long-essay",
            normalizedUrl = "https://example.com/long-essay",
            title = "Long Essay",
            domain = "example.com",
            contentType = ContentType.ARTICLE
        )
        val longText = "word ".repeat(500)
        val article = ExtractedArticle(
            url = link.originalUrl,
            title = "Long Essay",
            byline = "Author",
            siteName = "Example",
            leadImageUrl = null,
            blocks = listOf(ArticleBlock.Paragraph(longText)),
            wordCount = 500,
            estimatedReadMinutes = 3,
            fetchedAt = 1000L
        )

        val payload = AssistantContextPayload.forArticle(link, article)

        assertEquals(AssistantContextKind.ARTICLE, payload.kind)
        assertTrue((payload.excerpt?.length ?: 0) <= AssistantContextPayload.MAX_EXCERPT_CHARS)
    }

    @Test
    fun forSavedLink_dropsNonHttpUrls() {
        val link = SavedLink(
            id = 9L,
            originalUrl = "javascript:alert(1)",
            normalizedUrl = "javascript:alert(1)",
            title = "Suspicious Link",
            domain = "unknown"
        )

        val payload = AssistantContextPayload.forSavedLink(link)

        assertEquals(null, payload.url)
    }
}
