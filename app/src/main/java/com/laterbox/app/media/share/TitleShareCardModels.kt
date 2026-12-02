package com.laterbox.app.media.share

import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import java.util.Locale

enum class ShareCardTheme(val label: String) {
    LIGHT("Light"),
    DARK("Dark")
}

data class TitleShareCardData(
    val title: String,
    val kind: MediaKind,
    val mediaTypeLabel: String,
    val releaseYear: Int?,
    val genres: List<String>,
    val ratingFormatted: String?,
    val ratingSourceLabel: String?,
    val durationFormatted: String?,
    val posterUrl: String?,
    val shareUrl: String?,
) {
    val isEpisodic: Boolean get() = kind.isEpisodic

    val ratingWithSource: String?
        get() {
            val score = ratingFormatted ?: return null
            return if (!ratingSourceLabel.isNullOrBlank()) {
                "$score $ratingSourceLabel"
            } else {
                score
            }
        }
}

object TitleShareCardMetadataMapper {

    private val FOUR_DIGIT_YEAR_REGEX = Regex("""\b(18\d{2}|19\d{2}|20\d{2}|2100)\b""")

    fun fromSummary(
        item: MovieTitleSummary,
        explicitRatingSource: String? = null,
    ): TitleShareCardData {
        val cleanTitle = item.title.trim().ifBlank { "Untitled" }
        val cleanGenres = item.genres
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(3)
            .toList()

        val isAnime = cleanGenres.any { it.equals("Anime", ignoreCase = true) }
        val mediaTypeLabel = if (isAnime) {
            if (item.kind.isEpisodic) "Anime Series" else "Anime Movie"
        } else {
            item.kind.label
        }

        val resolvedYear = item.releaseYear?.takeIf { it in 1888..2100 }
            ?: item.releaseDate
                ?.let { FOUR_DIGIT_YEAR_REGEX.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
                ?.takeIf { it in 1888..2100 }

        val validRating = item.rating?.takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 }
        val ratingFormatted = validRating?.let { String.format(Locale.US, "%.1f", it) }
        // Never infer rating provenance from imdbId, tvmazeId, providerId, or sourceBadge;
        // only attach a source label when the score's provenance is explicitly provided.
        val ratingSourceLabel = if (ratingFormatted != null) {
            explicitRatingSource?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        // Only movies expose runtime on exported cards; TV series / episodic titles never invent runtime or episode counts.
        val durationFormatted = if (!item.kind.isEpisodic) {
            formatMovieDuration(item.durationMinutes)
        } else {
            null
        }

        val cleanPosterUrl = item.posterUrl
            ?.trim()
            ?.takeIf {
                it.startsWith("https://", ignoreCase = true) ||
                    it.startsWith("http://", ignoreCase = true)
            }

        return TitleShareCardData(
            title = cleanTitle,
            kind = item.kind,
            mediaTypeLabel = mediaTypeLabel,
            releaseYear = resolvedYear,
            genres = cleanGenres,
            ratingFormatted = ratingFormatted,
            ratingSourceLabel = ratingSourceLabel,
            durationFormatted = durationFormatted,
            posterUrl = cleanPosterUrl,
            shareUrl = LaterboxShareHelper.resolveTitleShareUrl(item)
        )
    }

    internal fun formatMovieDuration(durationMinutes: Int?): String? {
        val mins = durationMinutes?.takeIf { it > 0 } ?: return null
        val hours = mins / 60
        val rem = mins % 60
        return when {
            hours > 0 && rem > 0 -> "${hours}h ${rem}m"
            hours > 0 -> "${hours}h"
            else -> "${rem}m"
        }
    }
}
