package com.laterbox.app.ui.navigation

import android.content.Intent
import android.net.Uri
import com.laterbox.app.movies.domain.model.MediaKind
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class DeepLinkMediaType(val pathSegment: String) {
    MOVIE("movie"),
    SERIES("series")
}

data class ParsedTitleDeepLink(
    val mediaType: DeepLinkMediaType,
    val providerId: String,
    val titleId: String
)

/**
 * Canonical builder and hardened parser for verified Laterbox Android App Links.
 *
 * Canonical URLs:
 * - https://laterbox-website.vercel.app/movie/{id} (primary catalogue)
 * - https://laterbox-website.vercel.app/series/{id} (primary catalogue)
 * - https://laterbox-website.vercel.app/movie/{provider}/{id} (external providers & legacy routes)
 * - https://laterbox-website.vercel.app/series/{provider}/{id} (external providers & legacy routes)
 */
object LaterboxDeepLinks {

    const val CANONICAL_SCHEME = "https"
    const val CANONICAL_HOST = "laterbox.xyz"
    const val CANONICAL_ORIGIN = "$CANONICAL_SCHEME://$CANONICAL_HOST"
    private const val PRIMARY_PROVIDER = "moviebox"
    private const val NEUTRAL_ALIAS_PROVIDER = "catalogue"

    val ALLOWED_HOSTS: Set<String> = setOf(
        CANONICAL_HOST,
        "www.laterbox.xyz",
        "laterbox-website.vercel.app"
    )

    val ALLOWED_PROVIDERS: Set<String> = setOf(
        PRIMARY_PROVIDER,
        NEUTRAL_ALIAS_PROVIDER,
        "ia",
        "tmdb",
        "tvmaze",
        "canonical",
        "fixture"
    )

    private val RESERVED_PROVIDER_SEGMENTS: Set<String> = ALLOWED_PROVIDERS

    private val PROVIDER_REGEX = Regex("^[a-zA-Z0-9_-]{1,40}$")
    private val TITLE_ID_REGEX = Regex("^[a-zA-Z0-9._:-]{1,120}$")
    private val INVALID_LITERALS = setOf("0", "null", "none", "undefined", ".", "..")

    fun buildTitleUrl(
        providerId: String,
        titleId: String,
        kind: MediaKind
    ): String? = if (kind.isEpisodic) {
        buildSeriesUrl(providerId, titleId)
    } else {
        buildMovieUrl(providerId, titleId)
    }

    fun buildMovieUrl(providerId: String, titleId: String): String? =
        buildUrl(DeepLinkMediaType.MOVIE, providerId, titleId)

    fun buildSeriesUrl(providerId: String, titleId: String): String? =
        buildUrl(DeepLinkMediaType.SERIES, providerId, titleId)

    private fun buildUrl(
        mediaType: DeepLinkMediaType,
        providerId: String,
        titleId: String
    ): String? {
        val cleanProvider = normalizeProvider(providerId) ?: return null
        val cleanTitleId = normalizeTitleId(titleId) ?: return null
        val encodedTitleId = URLEncoder.encode(cleanTitleId, StandardCharsets.UTF_8.name())
            .replace("+", "%20")

        if (cleanProvider == PRIMARY_PROVIDER) {
            return if (cleanTitleId.lowercase() in RESERVED_PROVIDER_SEGMENTS) {
                "$CANONICAL_ORIGIN/${mediaType.pathSegment}/$NEUTRAL_ALIAS_PROVIDER/$encodedTitleId"
            } else {
                "$CANONICAL_ORIGIN/${mediaType.pathSegment}/$encodedTitleId"
            }
        }

        val encodedProvider = URLEncoder.encode(cleanProvider, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "$CANONICAL_ORIGIN/${mediaType.pathSegment}/$encodedProvider/$encodedTitleId"
    }

    fun parseUri(uri: Uri?): ParsedTitleDeepLink? = parseUrl(uri?.toString())

    fun parseUrl(rawUrl: String?): ParsedTitleDeepLink? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.length > 1024) return null

        val parsedUri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = parsedUri.scheme?.lowercase() ?: return null
        if (scheme != CANONICAL_SCHEME) return null

        val host = parsedUri.host?.lowercase() ?: return null
        if (host !in ALLOWED_HOSTS) return null
        if (parsedUri.userInfo != null || parsedUri.port != -1) return null

        val rawPath = parsedUri.rawPath ?: return null
        if (rawPath.contains("%2f", ignoreCase = true) ||
            rawPath.contains("%5c", ignoreCase = true) ||
            rawPath.contains("\\")
        ) {
            return null
        }

        val segments = rawPath.split('/').filter { it.isNotEmpty() }
        val mediaType = when (segments.firstOrNull()?.lowercase()) {
            DeepLinkMediaType.MOVIE.pathSegment -> DeepLinkMediaType.MOVIE
            DeepLinkMediaType.SERIES.pathSegment -> DeepLinkMediaType.SERIES
            else -> return null
        }

        return when (segments.size) {
            2 -> {
                val decodedTitleId = runCatching {
                    URLDecoder.decode(segments[1], StandardCharsets.UTF_8.name())
                }.getOrNull() ?: return null
                val cleanTitleId = normalizeTitleId(decodedTitleId) ?: return null
                if (cleanTitleId.lowercase() in RESERVED_PROVIDER_SEGMENTS) return null

                ParsedTitleDeepLink(
                    mediaType = mediaType,
                    providerId = PRIMARY_PROVIDER,
                    titleId = cleanTitleId
                )
            }

            3 -> {
                val decodedProvider = runCatching {
                    URLDecoder.decode(segments[1], StandardCharsets.UTF_8.name())
                }.getOrNull() ?: return null
                val decodedTitleId = runCatching {
                    URLDecoder.decode(segments[2], StandardCharsets.UTF_8.name())
                }.getOrNull() ?: return null

                val cleanProvider = normalizeProvider(decodedProvider) ?: return null
                val cleanTitleId = normalizeTitleId(decodedTitleId) ?: return null

                ParsedTitleDeepLink(
                    mediaType = mediaType,
                    providerId = cleanProvider,
                    titleId = cleanTitleId
                )
            }

            else -> null
        }
    }

    fun toDestinationRoute(parsed: ParsedTitleDeepLink): String {
        val encodedProvider = URLEncoder.encode(parsed.providerId, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        val encodedId = URLEncoder.encode(parsed.titleId, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "movies/detail/$encodedProvider/$encodedId"
    }

    fun parseIncomingIntent(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val parsed = parseUri(intent.data) ?: return null
        return toDestinationRoute(parsed)
    }

    private fun normalizeProvider(raw: String): String? {
        val clean = raw.trim().lowercase()
        if (clean.isEmpty() || clean in INVALID_LITERALS) return null
        if (!PROVIDER_REGEX.matches(clean)) return null
        if (clean !in ALLOWED_PROVIDERS) return null
        return if (clean == NEUTRAL_ALIAS_PROVIDER) PRIMARY_PROVIDER else clean
    }

    private fun normalizeTitleId(raw: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.lowercase() in INVALID_LITERALS) return null
        if (clean.contains('/') || clean.contains('\\') || clean.contains("..")) return null
        if (!TITLE_ID_REGEX.matches(clean)) return null
        return clean
    }
}
