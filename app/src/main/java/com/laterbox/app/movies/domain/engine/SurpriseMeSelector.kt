package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.SessionIntentTracker
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.SurprisePickResult
import kotlin.math.abs

/**
 * Intelligent Surprise Me selector incorporating user preference layers,
 * immediate session intent, novelty, quality, and recently-seen avoidance.
 */
class SurpriseMeSelector(
    private val contentEngine: ContentUnderstandingEngine,
    private val ranker: RecommendationRanker,
    private val candidateGenerator: RecommendationCandidateGenerator,
    private val sessionIntentTracker: SessionIntentTracker
) {
    suspend fun pickSurprise(
        catalogTitles: List<MovieTitleSummary>,
        watchlist: List<MovieTitleSummary>,
        preferenceLayer: UserPreferenceLayer,
        recentExposureKeys: Set<String>,
        recentCompletedKeys: Set<String>,
        rejectedSurpriseKeys: Set<String>,
        preferredKind: MediaKind? = null,
        seed: Long = System.currentTimeMillis()
    ): SurprisePickResult? {
        val kindFiltered = if (preferredKind != null) {
            catalogTitles.filter { it.kind == preferredKind }.ifEmpty { catalogTitles }
        } else {
            catalogTitles
        }

        val candidates = candidateGenerator.generate(
            CandidateGenerationInput(
                catalogTitles = kindFiltered,
                preferenceLayer = preferenceLayer,
                watchlistTitles = watchlist,
                excludedMediaKeys = rejectedSurpriseKeys,
                recentlyCompletedKeys = recentCompletedKeys,
                recentlyRejectedKeys = rejectedSurpriseKeys
            )
        )
        if (candidates.isEmpty()) return null

        val ranked = ranker.rank(
            candidates = candidates,
            preferenceLayer = preferenceLayer,
            recentExposureKeys = recentExposureKeys,
            recentCompletedKeys = recentCompletedKeys
        ).filter { it.candidate.item.stableMediaKey !in rejectedSurpriseKeys }

        if (ranked.isEmpty()) return null

        val topPool = ranked.take(minOf(6, ranked.size))
        val pickIndex = abs(seed % topPool.size).toInt()
        val chosen = topPool[pickIndex]

        val matchLabel = if (sessionIntentTracker.currentIntentSnapshot().hasIntentSignals && chosen.breakdown.intent >= 0.45) {
            "Session mood pick"
        } else if (chosen.breakdown.discovery >= 0.70) {
            "Fresh discovery"
        } else {
            "Surprise for you"
        }

        return SurprisePickResult(
            pick = chosen.candidate.item,
            rationale = chosen.explanationReason,
            signalTags = listOf(matchLabel)
        )
    }
}
