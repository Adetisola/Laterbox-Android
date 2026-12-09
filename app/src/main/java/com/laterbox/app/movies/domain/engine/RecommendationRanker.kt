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
        val sorted = scored.sortedByDescending { it.first.breakdown.finalScore }
        val n = sorted.size
        val targetCount = min(limit, n)
        val picked = BooleanArray(n)
        // Incremental max similarity to all already-selected items; eliminates O(limit^2 * W) recomputation
        val maxSimToSelected = DoubleArray(n)
        // Track the active window of unpicked candidates (always the first <= 45 unpicked in score order)
        val windowIndices = IntArray(min(n, 45))
        val selected = ArrayList<RankedRecommendation>(targetCount)
        val oneMinusLambda = 1.0 - lambda

        // First item always has maxSim = 0.0, so highest finalScore (index 0) always wins
        picked[0] = true
        selected.add(sorted[0].first)
        var lastSelectedProf = sorted[0].second
        var nextCandidateCursor = 0

        // Track up to which index in `sorted` we have already computed similarity against all prior selected items.
        // We compute similarity lazily for any candidate entering the 45-item inspection window.
        val syncedSelectionCount = IntArray(n)
        val selectedProfiles = ArrayList<EnrichedContentProfile>(targetCount)
        selectedProfiles.add(lastSelectedProf)

        while (selected.size < targetCount) {
            // Fill inspection window with first 45 unpicked candidates
            var windowSize = 0
            var scan = nextCandidateCursor
            while (scan < n && windowSize < 45) {
                if (!picked[scan]) {
                    windowIndices[windowSize++] = scan
                } else if (scan == nextCandidateCursor) {
                    nextCandidateCursor++
                }
                scan++
            }
            if (windowSize == 0) break

            val selCount = selectedProfiles.size
            var bestWindowPos = 0
            var bestSortedIdx = windowIndices[0]
            var bestMmr = Double.NEGATIVE_INFINITY

            for (w in 0 until windowSize) {
                val candIdx = windowIndices[w]
                val (rec, prof) = sorted[candIdx]
                var synced = syncedSelectionCount[candIdx]
                var curMax = maxSimToSelected[candIdx]
                while (synced < selCount) {
                    val sim = contentEngine.computeCrossGenreSimilarity(selectedProfiles[synced], prof)
                    if (sim > curMax) curMax = sim
                    synced++
                }
                syncedSelectionCount[candIdx] = selCount
                maxSimToSelected[candIdx] = curMax

                val mmr = lambda * rec.breakdown.finalScore - oneMinusLambda * curMax
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestWindowPos = w
                    bestSortedIdx = candIdx
                }
            }

            picked[bestSortedIdx] = true
            selected.add(sorted[bestSortedIdx].first)
            selectedProfiles.add(sorted[bestSortedIdx].second)
        }

        return selected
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
