package com.laterbox.app.intelligence

import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import com.laterbox.app.movies.data.local.dao.MoviesDao
import com.laterbox.app.movies.domain.engine.EnrichedContentProfile
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Separates user preferences into 5 orthogonal layers:
 * 1. Long-term taste profile
 * 2. Recent behavioral preferences (time-decayed 14d window)
 * 3. Explicit likes / watchlist / positive choices
 * 4. Negative preferences and exclusions (outweigh weak inferred preferences)
 * 5. Current session intent (supplied by [SessionIntentTracker])
 */
class UserUnderstandingEngine(
    private val userUnderstandingRepository: UserUnderstandingRepository,
    private val moviesDao: MoviesDao,
    private val sessionIntentTracker: SessionIntentTracker,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    suspend fun buildPreferenceLayer(): UserPreferenceLayer = withContext(Dispatchers.IO) {
        val now = nowMs()
        val facets = runCatching { userUnderstandingRepository.getActiveFacetsForMovies(now) }
            .getOrDefault(emptyList())
        val feedback = runCatching { userUnderstandingRepository.getAllTitleFeedbackSnapshot() }
            .getOrDefault(emptyList())
        val hidden = runCatching { moviesDao.getHiddenTitlesSnapshot(200) }
            .getOrDefault(emptyList())
        val watchlist = runCatching { moviesDao.getWatchlistSnapshot() }
            .getOrDefault(emptyList())

        val longTerm = mutableMapOf<String, Double>()
        val recentBehavioral = mutableMapOf<String, Double>()
        val negativeAttributeNudges = mutableMapOf<String, Double>()

        val fourteenDaysMs = 14L * 24L * 3600L * 1000L
        for (facet: UserTasteFacetEntity in facets) {
            if (facet.isSuppressedByUser) continue
            val token = extractFacetToken(facet) ?: continue
            val effective = (facet.score * facet.confidence).coerceIn(-1.0, 2.5)
            if (effective < 0.0) {
                negativeAttributeNudges[token] = max(negativeAttributeNudges[token] ?: 0.0, -effective)
            } else {
                longTerm[token] = max(longTerm[token] ?: 0.0, effective)
                val ageMs = (now - facet.lastReinforcedAtMs).coerceAtLeast(0L)
                if (ageMs <= fourteenDaysMs) {
                    val decay = exp(-0.693 * ageMs.toDouble() / (5.0 * 24.0 * 3600.0 * 1000.0))
                    recentBehavioral[token] = max(recentBehavioral[token] ?: 0.0, effective * decay)
                }
            }
        }

        val explicitLikes = mutableSetOf<String>()
        val explicitDislikes = mutableSetOf<String>()
        for (fb in feedback) {
            when (fb.reaction.uppercase(Locale.US)) {
                TitleReaction.LIKE.name -> {
                    explicitLikes.add(fb.mediaKey)
                    explicitLikes.add(fb.compositeId)
                    fb.canonicalId?.let { explicitLikes.add(it) }
                    fb.genresCsv.split(',').forEach { g ->
                        val norm = g.trim().lowercase(Locale.US)
                        if (norm.isNotBlank()) {
                            longTerm[norm] = (longTerm[norm] ?: 0.0) + 0.35
                        }
                    }
                }
                TitleReaction.DISLIKE.name -> {
                    explicitDislikes.add(fb.mediaKey)
                    explicitDislikes.add(fb.compositeId)
                    fb.canonicalId?.let { explicitDislikes.add(it) }
                    // Explicit dislike outweighs weak inferred preference for those genres
                    fb.genresCsv.split(',').forEach { g ->
                        val norm = g.trim().lowercase(Locale.US)
                        if (norm.isNotBlank()) {
                            negativeAttributeNudges[norm] = (negativeAttributeNudges[norm] ?: 0.0) + 0.65
                        }
                    }
                }
            }
        }

        for (w in watchlist) {
            explicitLikes.add(w.compositeId)
            w.canonicalId?.let { explicitLikes.add(it) }
        }

        val exclusions = mutableSetOf<String>()
        exclusions.addAll(explicitDislikes)
        for (h in hidden) {
            exclusions.add(h.compositeId)
            h.canonicalId?.let { exclusions.add(it) }
        }

        UserPreferenceLayer(
            longTermFacetWeights = longTerm,
            recentBehavioralWeights = recentBehavioral,
            explicitLikedMediaKeys = explicitLikes,
            explicitDislikedMediaKeys = explicitDislikes,
            negativeExclusions = exclusions,
            negativeAttributeNudges = negativeAttributeNudges,
            sessionIntent = sessionIntentTracker.currentIntentSnapshot()
        )
    }

    /**
     * Scores personal relevance `[0.0, 1.0]` combining long-term, recent behavioral, and explicit signals.
     */
    fun scorePersonalRelevance(
        item: MovieTitleSummary,
        profile: EnrichedContentProfile,
        layer: UserPreferenceLayer
    ): Double {
        if (isExcluded(item, layer)) return 0.0

        val attributeTokens = buildSet {
            addAll(profile.base.normalizedGenres)
            addAll(profile.base.subgenres)
            addAll(profile.base.themes)
            addAll(profile.base.tones)
            profile.base.regionCluster?.let { add(it.lowercase(Locale.US)) }
        }

        val longTermScore = matchWeights(attributeTokens, layer.longTermFacetWeights)
        val recentScore = matchWeights(attributeTokens, layer.recentBehavioralWeights)
        val explicitBoost = if (item.stableMediaKey in layer.explicitLikedMediaKeys || item.compositeId in layer.explicitLikedMediaKeys) 0.25 else 0.0

        return (longTermScore * 0.55 + recentScore * 0.45 + explicitBoost).coerceIn(0.0, 1.0)
    }

    /**
     * Computes negative preference penalty `[0.0, 1.0]`.
     * Explicit dislikes/hidden titles trigger immediate hard penalty (1.0), and disliked
     * genre/theme patterns outweigh weak inferred preferences.
     */
    fun scoreNegativePenalty(
        item: MovieTitleSummary,
        profile: EnrichedContentProfile,
        layer: UserPreferenceLayer,
        recentExposureKeys: Set<String> = emptySet(),
        recentCompletedKeys: Set<String> = emptySet()
    ): Double {
        if (isExcluded(item, layer)) return 1.0
        var penalty = 0.0

        // Penalize genre/theme patterns associated with explicit dislikes
        val tokens = profile.base.normalizedGenres + profile.base.themes
        if (tokens.isNotEmpty() && layer.negativeAttributeNudges.isNotEmpty()) {
            val negMatch = tokens.mapNotNull { layer.negativeAttributeNudges[it] }.maxOrNull() ?: 0.0
            val posMatch = tokens.mapNotNull { layer.longTermFacetWeights[it] }.maxOrNull() ?: 0.0
            // Explicit negative outweighs weak inferred preference
            if (negMatch > posMatch * 0.8) {
                penalty += min(0.75, negMatch)
            }
        }

        if (item.stableMediaKey in recentCompletedKeys || item.compositeId in recentCompletedKeys) {
            penalty += 0.70
        }
        if (item.stableMediaKey in recentExposureKeys || item.compositeId in recentExposureKeys) {
            penalty += 0.22
        }

        return penalty.coerceIn(0.0, 1.0)
    }

    fun isExcluded(item: MovieTitleSummary, layer: UserPreferenceLayer): Boolean =
        item.stableMediaKey in layer.negativeExclusions ||
            item.compositeId in layer.negativeExclusions ||
            item.canonicalId in layer.negativeExclusions

    private fun extractFacetToken(facet: UserTasteFacetEntity): String? {
        val raw = facet.facetKey.substringAfterLast(':', facet.displayLabel)
            .trim()
            .lowercase(Locale.US)
        return raw.takeIf { it.isNotBlank() }
    }

    private fun matchWeights(tokens: Set<String>, weights: Map<String, Double>): Double {
        if (tokens.isEmpty() || weights.isEmpty()) return 0.0
        val maxPossible = weights.values.sortedDescending().take(3).sum().coerceAtLeast(0.5)
        val matched = tokens.sumOf { weights[it] ?: 0.0 }
        return (matched / maxPossible).coerceIn(0.0, 1.0)
    }
}
