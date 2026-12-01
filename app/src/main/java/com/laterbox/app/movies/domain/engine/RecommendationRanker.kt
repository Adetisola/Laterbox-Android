package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.SessionIntentTracker
import com.laterbox.app.intelligence.UserUnderstandingEngine
import com.laterbox.app.intelligence.model.CandidateSource
import com.laterbox.app.intelligence.model.RankedScoreBreakdown
import com.laterbox.app.intelligence.model.RecommendationCandidate
import com.laterbox.app.intelligence.model.RecommendationRankingConfig
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

data class RankedRecommendation(
    val candidate: RecommendationCandidate,
    val breakdown: RankedScoreBreakdown,
    val explanationReason: String
)

/**
 * Multi-factor personalized recommendation ranking engine:
 * `S = w1*R + w2*I + w3*F + w4*D + w5*P - w6*X`
 *
 * Where each factor is normalized to `[0.0, 1.0]`, diversity is promoted via
 * bounded Maximal Marginal Relevance (MMR), computation runs off the main thread,
 * and results are cached briefly with explicit invalidation support.
 */
class RecommendationRanker(
    private val contentEngine: ContentUnderstandingEngine,
    private val userEngine: UserUnderstandingEngine,
    private val sessionIntentTracker: SessionIntentTracker,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class CacheEntry(
        val createdAtMs: Long,
        val ranked: List<RankedRecommendation>
    )

    private val rankingCache = ConcurrentHashMap<String, CacheEntry>()

    fun invalidateCache() {
        rankingCache.clear()
    }

    suspend fun rank(
        candidates: List<RecommendationCandidate>,
        preferenceLayer: UserPreferenceLayer,
        recentExposureKeys: Set<String> = emptySet(),
        recentCompletedKeys: Set<String> = emptySet(),
        config: RecommendationRankingConfig = RecommendationRankingConfig(),
        cacheKey: String? = null
    ): List<RankedRecommendation> = withContext(Dispatchers.Default) {
        if (candidates.isEmpty()) return@withContext emptyList()

        val now = nowMs()
        if (cacheKey != null) {
            rankingCache[cacheKey]?.let { entry ->
                if ((now - entry.createdAtMs) <= config.cacheTtlMs) {
                    return@withContext entry.ranked
                }
            }
        }

        val w = config.weights
        val isColdStart = preferenceLayer.longTermFacetWeights.isEmpty() &&
            preferenceLayer.recentBehavioralWeights.isEmpty() &&
            preferenceLayer.explicitLikedMediaKeys.isEmpty()

        val scored = ArrayList<Pair<RankedRecommendation, EnrichedContentProfile>>(candidates.size)
        for (cand in candidates) {
            val item = cand.item
            val profile = contentEngine.analyze(item)

            // R: Personal Relevance
            val baseRel = userEngine.scorePersonalRelevance(item, profile, preferenceLayer)
            val themeAnchorBoost = if (CandidateSource.RELATED_THEMES_STORYLINES in cand.sources ||
                CandidateSource.SIMILAR_TITLES in cand.sources
            ) cand.seedScoreHint * 0.40 else 0.0
            val rFactor = min(1.0, baseRel + themeAnchorBoost).coerceIn(0.0, 1.0)

            // I: Immediate Session Intent
            val iFactor = sessionIntentTracker.scoreCandidateIntentMatch(
                item = item,
                profile = profile,
                intent = preferenceLayer.sessionIntent
            ).coerceIn(0.0, 1.0)

            // F: Freshness
            val fFactor = if (CandidateSource.NEW_EPISODES_FOLLOWED in cand.sources) {
                min(1.0, profile.freshnessScore + 0.25)
            } else {
                profile.freshnessScore
            }.coerceIn(0.0, 1.0)

            // D: Discovery / Novelty value
            val baseDiscovery = if (CandidateSource.DISCOVERY_EXPLORATION in cand.sources) 0.85 else 0.35
            val crossGenreBonus = if (CandidateSource.RELATED_THEMES_STORYLINES in cand.sources) 0.20 else 0.0
            val coldBoost = if (isColdStart) config.coldStartExplorationBoost else 0.0
            val dFactor = min(1.0, baseDiscovery + crossGenreBonus + coldBoost).coerceIn(0.0, 1.0)

            // P: Popularity & Quality (including metadata completeness & artwork richness)
            val pFactor = (
                profile.popularityScore * 0.72 +
                    profile.artworkQualityScore * 0.14 +
                    profile.base.metadataQuality * 0.14
                ).coerceIn(0.0, 1.0)

            // X: Fatigue / Repetition / Negative signal penalty
            val xFactor = userEngine.scoreNegativePenalty(
                item = item,
                profile = profile,
                layer = preferenceLayer,
                recentExposureKeys = recentExposureKeys,
                recentCompletedKeys = recentCompletedKeys
            ).coerceIn(0.0, 1.0)

            val finalScore = (
                w.w1Relevance * rFactor +
                    w.w2Intent * iFactor +
                    w.w3Freshness * fFactor +
                    w.w4Discovery * dFactor +
                    w.w5Popularity * pFactor -
                    w.w6NegativePenalty * xFactor
                ).coerceIn(0.0, 1.5)

            val reason = buildExplanationReason(cand, iFactor, fFactor, dFactor)
            val breakdown = RankedScoreBreakdown(
                relevance = rFactor,
                intent = iFactor,
                freshness = fFactor,
                discovery = dFactor,
                popularity = pFactor,
                negativePenalty = xFactor,
                finalScore = finalScore
            )
            scored.add(RankedRecommendation(cand, breakdown, reason) to profile)
        }

        val finalRanked = applyMmrDiversity(
            scored = scored,
            lambda = config.mmrLambda,
            limit = config.maxResultCount
        )

        if (cacheKey != null) {
            if (rankingCache.size > 32) rankingCache.clear()
            rankingCache[cacheKey] = CacheEntry(now, finalRanked)
        }

        finalRanked
    }

    private fun applyMmrDiversity(
        scored: List<Pair<RankedRecommendation, EnrichedContentProfile>>,
        lambda: Double,
        limit: Int
    ): List<RankedRecommendation> {
        if (scored.size <= 1) return scored.map { it.first }
        val remaining = scored.sortedByDescending { it.first.breakdown.finalScore }.toMutableList()
        val selected = ArrayList<Pair<RankedRecommendation, EnrichedContentProfile>>(min(limit, remaining.size))

        while (selected.size < limit && remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestMmr = Double.NEGATIVE_INFINITY
            val inspectWindow = min(remaining.size, 45)
            for (idx in 0 until inspectWindow) {
                val (rec, prof) = remaining[idx]
                val maxSim = if (selected.isEmpty()) {
                    0.0
                } else {
                    selected.maxOf { (_, selProf) ->
                        contentEngine.computeCrossGenreSimilarity(selProf, prof)
                    }
                }
                val mmr = lambda * rec.breakdown.finalScore - (1.0 - lambda) * maxSim
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = idx
                }
            }
            selected.add(remaining.removeAt(bestIdx))
        }

        return selected.map { it.first }
    }

    private fun buildExplanationReason(
        cand: RecommendationCandidate,
        intentScore: Double,
        freshnessScore: Double,
        discoveryScore: Double
    ): String {
        cand.anchorTitle?.takeIf { it.isNotBlank() }?.let { anchor ->
            return if (CandidateSource.RELATED_THEMES_STORYLINES in cand.sources) {
                "Shares storyline themes with $anchor"
            } else {
                "Because you enjoyed $anchor"
            }
        }
        if (CandidateSource.NEW_EPISODES_FOLLOWED in cand.sources) {
            return "New episode in series you follow"
        }
        if (intentScore >= 0.45) {
            return "Matches your current browsing mood"
        }
        if (freshnessScore >= 0.80) {
            return "Fresh release matching your taste"
        }
        if (discoveryScore >= 0.70) {
            return "Recommended discovery"
        }
        return "Picked for your taste profile"
    }
}
