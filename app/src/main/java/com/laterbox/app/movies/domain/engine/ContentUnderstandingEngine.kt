package com.laterbox.app.movies.domain.engine

import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import java.util.Calendar
import java.util.Collections
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Enriched, locally computed content representation extending [MediaContentProfile]
 * with cast, directors, relationship cues, popularity, freshness, artwork quality,
 * and cross-genre thematic similarity.
 */
data class EnrichedContentProfile(
    val base: MediaContentProfile,
    val castTokens: Set<String>,
    val directorTokens: Set<String>,
    val seriesRelationshipKey: String?,
    val releaseYear: Int?,
    val freshnessScore: Double,
    val popularityScore: Double,
    val artworkQualityScore: Double
) {
    val stableMediaKey: String get() = base.stableMediaKey
}

/**
 * Thread-safe, bounded Content Understanding Engine for Movies & TV.
 *
 * Uses already available catalog metadata (genres, themes, storylines, summaries,
 * cast, directors, character dynamics, release year, country, language, series IDs,
 * popularity, freshness, artwork quality) without expensive runtime AI calls.
 */
class ContentUnderstandingEngine(
    private val baseAnalyzer: MediaContentAnalyzer = MediaContentAnalyzer,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    maxCacheEntries: Int = 400
) {
    private val cacheLock = Any()
    private val profileCache: MutableMap<String, EnrichedContentProfile> = Collections.synchronizedMap(
        object : LinkedHashMap<String, EnrichedContentProfile>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EnrichedContentProfile>?): Boolean {
                return size > maxCacheEntries
            }
        }
    )

    fun clearCache() {
        synchronized(cacheLock) {
            profileCache.clear()
        }
    }

    fun analyze(
        item: MovieTitleSummary,
        details: MediaDetails? = null
    ): EnrichedContentProfile {
        val cacheKey = "${item.stableMediaKey}:${item.summary?.length ?: 0}:${item.genres.size}:${details?.cast?.size ?: 0}:${item.castNames.size}"
        synchronized(cacheLock) {
            profileCache[cacheKey]?.let { return it }
        }

        val base = baseAnalyzer.analyze(item, details)
        val castList = (item.castNames + (details?.cast?.map { it.name } ?: emptyList()))
            .map { normalizePersonToken(it) }
            .filter { it.isNotBlank() }
            .toSet()
        val directorList = item.directorNames
            .map { normalizePersonToken(it) }
            .filter { it.isNotBlank() }
            .toSet()

        val seriesKey = item.seriesId?.trim()?.takeIf { it.isNotBlank() }
            ?: base.franchiseStem?.takeIf { it.isNotBlank() }

        val year = item.releaseYear ?: parseYearFromDate(item.releaseDate)
        val freshness = computeFreshnessScore(releaseYear = year, addedAtMs = item.addedAtMs)
        val popularity = computePopularityScore(item)
        val artworkQuality = computeArtworkQualityScore(item)

        val enriched = EnrichedContentProfile(
            base = base,
            castTokens = castList,
            directorTokens = directorList,
            seriesRelationshipKey = seriesKey,
            releaseYear = year,
            freshnessScore = freshness,
            popularityScore = popularity,
            artworkQualityScore = artworkQuality
        )
        synchronized(cacheLock) {
            profileCache[cacheKey] = enriched
        }
        return enriched
    }

    /**
     * Computes semantic similarity `[0.0, 1.0]` emphasizing storyline, themes, character
     * relationships, narrative structures, cast, directors, and franchise stems so titles
     * relate meaningfully even when their primary genre tags differ.
     */
    fun computeCrossGenreSimilarity(
        seed: EnrichedContentProfile,
        candidate: EnrichedContentProfile
    ): Double {
        if (seed.stableMediaKey == candidate.stableMediaKey) return 0.0

        val baseSim = baseAnalyzer.computeContentSimilarity(seed.base, candidate.base)
        val themeOverlap = overlapRatio(seed.base.themes, candidate.base.themes)
        val dynamicsOverlap = overlapRatio(seed.base.characterDynamics, candidate.base.characterDynamics)
        val structureOverlap = overlapRatio(seed.base.narrativeStructures, candidate.base.narrativeStructures)
        val settingOverlap = overlapRatio(seed.base.settings, candidate.base.settings)
        val synopsisOverlap = overlapRatio(seed.base.synopsisTokens, candidate.base.synopsisTokens)
        val castOverlap = overlapRatio(seed.castTokens, candidate.castTokens)
        val directorOverlap = overlapRatio(seed.directorTokens, candidate.directorTokens)
        val seriesMatch = if (
            !seed.seriesRelationshipKey.isNullOrBlank() &&
            seed.seriesRelationshipKey == candidate.seriesRelationshipKey
        ) 1.0 else 0.0

        val crossGenreDeepScore = (
            themeOverlap * 0.34 +
                dynamicsOverlap * 0.22 +
                structureOverlap * 0.16 +
                settingOverlap * 0.08 +
                synopsisOverlap * 0.08 +
                castOverlap * 0.06 +
                directorOverlap * 0.04 +
                seriesMatch * 0.20
            ).coerceIn(0.0, 1.0)

        return max(baseSim.score, crossGenreDeepScore).coerceIn(0.0, 1.0)
    }

    fun computeFreshnessScore(releaseYear: Int?, addedAtMs: Long?): Double {
        val currentCalYear = Calendar.getInstance().apply { timeInMillis = nowMs() }.get(Calendar.YEAR)
        val yearScore = when {
            releaseYear == null -> 0.45
            releaseYear >= currentCalYear -> 1.0
            releaseYear == currentCalYear - 1 -> 0.88
            releaseYear >= currentCalYear - 3 -> 0.72
            releaseYear >= currentCalYear - 7 -> 0.55
            else -> 0.32
        }
        val addedBoost = if (addedAtMs != null && addedAtMs > 0L) {
            val ageDays = ((nowMs() - addedAtMs).coerceAtLeast(0L)).toDouble() / (24.0 * 3600.0 * 1000.0)
            exp(-ageDays / 30.0) * 0.25
        } else 0.0
        return min(1.0, yearScore * 0.82 + addedBoost).coerceIn(0.0, 1.0)
    }

    fun computePopularityScore(item: MovieTitleSummary): Double {
        val explicitPop = item.popularityScore?.coerceIn(0.0, 1.0)
        val ratingNorm = item.rating?.let { ((it - 4.5) / 5.0).coerceIn(0.0, 1.0) } ?: 0.52
        return if (explicitPop != null) {
            (explicitPop * 0.60 + ratingNorm * 0.40).coerceIn(0.0, 1.0)
        } else {
            ratingNorm
        }
    }

    fun computeArtworkQualityScore(item: MovieTitleSummary): Double {
        var score = 0.0
        if (!item.backdropUrl.isNullOrBlank()) score += 0.50
        if (!item.posterUrl.isNullOrBlank()) score += 0.28
        if (!item.backdropBlurHash.isNullOrBlank()) score += 0.12
        if (!item.posterBlurHash.isNullOrBlank()) score += 0.10
        return score.coerceIn(0.0, 1.0)
    }

    private fun normalizePersonToken(raw: String): String =
        raw.trim().lowercase(Locale.US).replace(Regex("\\s+"), "_")

    private fun parseYearFromDate(rawDate: String?): Int? {
        val trimmed = rawDate?.trim() ?: return null
        if (trimmed.length < 4) return null
        return trimmed.substring(0, 4).toIntOrNull()?.takeIf { it in 1888..2100 }
    }

    private fun overlapRatio(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.count { it in b }.toDouble()
        if (inter <= 0.0) return 0.0
        val denom = min(a.size, b.size).coerceAtLeast(1).toDouble()
        return (inter / denom).coerceIn(0.0, 1.0)
    }
}
