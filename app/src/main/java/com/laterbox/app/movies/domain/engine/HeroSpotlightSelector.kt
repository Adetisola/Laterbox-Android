package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.SessionIntentTracker
import com.laterbox.app.intelligence.UserUnderstandingEngine
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import java.util.Locale
import kotlin.math.min

data class HeroSelectionResult(
    val slides: List<MovieTitleSummary>,
    val reasonsByMediaKey: Map<String, String> = emptyMap()
)

/**
 * Selects diverse, high-quality organic Hero Spotlight titles using relevance,
 * current session intent, freshness, discovery diversity, popularity, playability,
 * artwork quality, and exposure history.
 *
 * Explicitly leaves Remote Config custom hero slides and any future sponsored placements
 * separate so organic scores never mix with commercial/admin overrides.
 */
class HeroSpotlightSelector(
    private val contentEngine: ContentUnderstandingEngine,
    private val userEngine: UserUnderstandingEngine,
    private val sessionIntentTracker: SessionIntentTracker
) {
    fun selectOrganicSlides(
        candidatePool: List<MovieTitleSummary>,
        preferenceLayer: UserPreferenceLayer,
        completedKeys: Set<String> = emptySet(),
        excludedKeys: Set<String> = emptySet(),
        exposureCounts: Map<String, Int> = emptyMap(),
        maxSlides: Int = 6,
        preserveProviderOrderWeight: Double = 0.0
    ): HeroSelectionResult {
        if (candidatePool.isEmpty() || maxSlides <= 0) {
            return HeroSelectionResult(emptyList())
        }

        val allExcluded = preferenceLayer.negativeExclusions + excludedKeys
        val baseEligible = candidatePool
            .distinctBy { it.stableMediaKey }
            .filter { item ->
                val keys = listOfNotNull(item.stableMediaKey, item.compositeId, item.canonicalId)
                keys.none { it in allExcluded } &&
                    !item.hasExplicitPortraitBackdrop &&
                    (!item.backdropUrl.isNullOrBlank() || !item.posterUrl.isNullOrBlank())
            }
        val eligible = if (baseEligible.any { it.hasValidHeroBackdrop }) {
            baseEligible.filter { it.hasValidHeroBackdrop }
        } else {
            baseEligible
        }

        if (eligible.isEmpty()) return HeroSelectionResult(emptyList())

        val isColdStart = preferenceLayer.longTermFacetWeights.isEmpty() &&
            preferenceLayer.recentBehavioralWeights.isEmpty() &&
            preferenceLayer.explicitLikedMediaKeys.isEmpty()

        data class ScoredHero(
            val item: MovieTitleSummary,
            val score: Double,
            val primaryGenre: String,
            val reason: String
        )

        val totalEligible = eligible.size.coerceAtLeast(1)
        val scoredList = eligible.mapIndexed { index, item ->
            val profile = contentEngine.analyze(item)
            val rel = userEngine.scorePersonalRelevance(item, profile, preferenceLayer)
            val intent = sessionIntentTracker.scoreCandidateIntentMatch(item, profile, preferenceLayer.sessionIntent)
            val fresh = profile.freshnessScore
            val pop = profile.popularityScore
            val artwork = profile.artworkQualityScore
            val playableBonus = if (item.isPlayableHint) 1.0 else 0.35

            val expCount = exposureCounts[item.stableMediaKey] ?: 0
            val expPenalty = min(0.55, expCount * 0.14)
            val completedPenalty = if (item.stableMediaKey in completedKeys || item.compositeId in completedKeys) 0.45 else 0.0

            val personalScore = if (isColdStart && !preferenceLayer.sessionIntent.hasIntentSignals) {
                (0.24 * pop + 0.24 * fresh + 0.24 * artwork + 0.16 * playableBonus + 0.12 * 0.5) -
                    expPenalty - completedPenalty
            } else {
                (0.26 * rel +
                    0.20 * intent +
                    0.16 * fresh +
                    0.14 * pop +
                    0.14 * artwork +
                    0.10 * playableBonus) - expPenalty - completedPenalty
            }

            val providerAnchor = if (preserveProviderOrderWeight > 0.0) {
                val positionRatio = 1.0 - (index.toDouble() / totalEligible.toDouble())
                preserveProviderOrderWeight * (0.25 + 0.75 * positionRatio)
            } else {
                0.0
            }
            val score = providerAnchor + (1.0 - preserveProviderOrderWeight.coerceIn(0.0, 0.85)) * personalScore

            val reason = when {
                intent >= 0.45 -> "Matches your session mood"
                rel >= 0.45 -> "Tailored for your taste"
                fresh >= 0.80 -> "New release spotlight"
                else -> "Featured pick"
            }

            ScoredHero(
                item = item,
                score = score,
                primaryGenre = item.genres.firstOrNull()?.trim()?.lowercase(Locale.US) ?: item.kind.name.lowercase(Locale.US),
                reason = reason
            )
        }.sortedByDescending { it.score }

        // Apply diversity constraint: at most 2 per primary genre in hero carousel
        val selected = mutableListOf<MovieTitleSummary>()
        val reasons = linkedMapOf<String, String>()
        val genreCounts = mutableMapOf<String, Int>()

        for (candidate in scoredList) {
            if (selected.size >= maxSlides) break
            val gCount = genreCounts[candidate.primaryGenre] ?: 0
            if (gCount >= 2 && scoredList.size > maxSlides + 2) continue
            selected.add(candidate.item)
            reasons[candidate.item.stableMediaKey] = candidate.reason
            genreCounts[candidate.primaryGenre] = gCount + 1
        }

        // Backfill if diversity filter skipped too many
        if (selected.size < maxSlides) {
            for (candidate in scoredList) {
                if (selected.size >= maxSlides) break
                if (selected.none { it.stableMediaKey == candidate.item.stableMediaKey }) {
                    selected.add(candidate.item)
                    reasons[candidate.item.stableMediaKey] = candidate.reason
                }
            }
        }

        return HeroSelectionResult(slides = selected, reasonsByMediaKey = reasons)
    }
}
