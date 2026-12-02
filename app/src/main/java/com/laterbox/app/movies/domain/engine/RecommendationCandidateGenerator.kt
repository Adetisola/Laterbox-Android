package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.SessionIntentTracker
import com.laterbox.app.intelligence.model.CandidateSource
import com.laterbox.app.intelligence.model.RecommendationCandidate
import com.laterbox.app.intelligence.model.RecommendationRankingConfig
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import java.util.Locale

data class CandidateGenerationInput(
    val catalogTitles: List<MovieTitleSummary>,
    val preferenceLayer: UserPreferenceLayer,
    val watchHistory: List<WatchHistoryItem> = emptyList(),
    val watchlistTitles: List<MovieTitleSummary> = emptyList(),
    val seedAnchorTitles: List<MovieTitleSummary> = emptyList(),
    val followedSeriesWithNewEpisodes: List<MovieTitleSummary> = emptyList(),
    val excludedMediaKeys: Set<String> = emptySet(),
    val recentlyCompletedKeys: Set<String> = emptySet(),
    val recentlyRejectedKeys: Set<String> = emptySet(),
    val config: RecommendationRankingConfig = RecommendationRankingConfig()
)

/**
 * Separates bounded recommendation candidate generation from ranking.
 *
 * Collects candidates across 10 distinct sources while applying pre-ranking
 * exclusions BEFORE scoring and keeping the pool strictly bounded for low-end devices.
 */
class RecommendationCandidateGenerator(
    private val contentEngine: ContentUnderstandingEngine,
    private val sessionIntentTracker: SessionIntentTracker
) {
    fun generate(input: CandidateGenerationInput): List<RecommendationCandidate> {
        val layer = input.preferenceLayer
        val intent = layer.sessionIntent
        val watchlistKeys = input.watchlistTitles.flatMapTo(mutableSetOf()) { listOf(it.stableMediaKey, it.compositeId) }

        val completedFromHistory = input.watchHistory
            .filter {
                !it.kind.isEpisodic &&
                    (it.seasonNumber ?: 0) == 0 &&
                    (it.episodeNumber ?: 0) == 0 &&
                    WatchCompletionEligibilityResolver.classifyHistoryItemState(it)?.isCompletedOrWatched == true
            }
            .flatMapTo(mutableSetOf()) { listOf(it.stableMediaKey, it.compositeId) }

        val allExcludedKeys = buildSet {
            addAll(layer.negativeExclusions)
            addAll(input.excludedMediaKeys)
            addAll(input.recentlyRejectedKeys)
        }
        val completedToSkip = (input.recentlyCompletedKeys + completedFromHistory)
            .filterTo(mutableSetOf()) { key -> key !in watchlistKeys }

        // Deduplicated bounded pool across catalog + watchlist + new-episode anchors
        val rawPool = (input.catalogTitles + input.watchlistTitles + input.followedSeriesWithNewEpisodes)
            .distinctBy { it.stableMediaKey }
            .filter { item ->
                val keys = listOfNotNull(item.stableMediaKey, item.compositeId, item.canonicalId)
                val isExcluded = keys.any { it in allExcludedKeys }
                val isCompletedNonWatchlist = keys.any { it in completedToSkip } &&
                    keys.none { it in watchlistKeys }
                !isExcluded && !isCompletedNonWatchlist
            }
            .take(input.config.maxCandidatePoolSize.coerceAtLeast(24) * 2)

        if (rawPool.isEmpty()) return emptyList()

        val profilesByKey = HashMap<String, EnrichedContentProfile>(rawPool.size)
        for (item in rawPool) {
            profilesByKey[item.stableMediaKey] = contentEngine.analyze(item)
        }

        val anchorProfiles = input.seedAnchorTitles.take(5).map { it to contentEngine.analyze(it) }
        val poolAccumulator = LinkedHashMap<String, MutableCandidate>()

        fun addFromSource(
            item: MovieTitleSummary,
            source: CandidateSource,
            hint: Double,
            anchorTitle: String? = null,
            anchorKey: String? = null
        ) {
            val acc = poolAccumulator.getOrPut(item.stableMediaKey) { MutableCandidate(item) }
            acc.sources.add(source)
            if (hint > acc.bestHint) {
                acc.bestHint = hint
                if (anchorTitle != null) {
                    acc.anchorTitle = anchorTitle
                    acc.anchorMediaKey = anchorKey
                }
            }
        }

        val topLongTerm = layer.longTermFacetWeights.entries.sortedByDescending { it.value }.take(6).map { it.key }.toSet()
        val topRecent = layer.recentBehavioralWeights.entries.sortedByDescending { it.value }.take(5).map { it.key }.toSet()

        for (item in rawPool) {
            val profile = profilesByKey.getValue(item.stableMediaKey)
            val tokens = (profile.base.normalizedGenres + profile.base.themes + profile.base.subgenres)

            // 1. Long-term interests
            if (topLongTerm.isNotEmpty() && tokens.any { it in topLongTerm }) {
                val matchCount = tokens.count { it in topLongTerm }.toDouble()
                addFromSource(item, CandidateSource.LONG_TERM_INTERESTS, (matchCount / 3.0).coerceIn(0.2, 1.0))
            }

            // 2. Recent behavior
            if (topRecent.isNotEmpty() && tokens.any { it in topRecent }) {
                val matchCount = tokens.count { it in topRecent }.toDouble()
                addFromSource(item, CandidateSource.RECENT_BEHAVIOR, (matchCount / 2.5).coerceIn(0.2, 1.0))
            }

            // 3. Current session intent
            if (intent.hasIntentSignals) {
                val intentScore = sessionIntentTracker.scoreCandidateIntentMatch(item, profile, intent)
                if (intentScore >= 0.25) {
                    addFromSource(item, CandidateSource.SESSION_INTENT, intentScore)
                }
            }

            // 4 & 5. Similar titles + Cross-genre related storylines and themes
            for ((anchorItem, anchorProfile) in anchorProfiles) {
                if (anchorItem.stableMediaKey == item.stableMediaKey) continue
                val sameGenre = anchorItem.genres.any { g -> item.genres.any { it.equals(g, ignoreCase = true) } }
                val crossGenreSim = contentEngine.computeCrossGenreSimilarity(anchorProfile, profile)
                if (sameGenre && crossGenreSim >= 0.28) {
                    addFromSource(
                        item,
                        CandidateSource.SIMILAR_TITLES,
                        crossGenreSim,
                        anchorTitle = anchorItem.title,
                        anchorKey = anchorItem.stableMediaKey
                    )
                } else if (crossGenreSim >= 0.36) {
                    addFromSource(
                        item,
                        CandidateSource.RELATED_THEMES_STORYLINES,
                        crossGenreSim,
                        anchorTitle = anchorItem.title,
                        anchorKey = anchorItem.stableMediaKey
                    )
                }
            }

            // 6. New releases
            if (profile.freshnessScore >= 0.72) {
                addFromSource(item, CandidateSource.NEW_RELEASES, profile.freshnessScore)
            }

            // 8. Popular titles within relevant interests
            if (profile.popularityScore >= 0.62 && (topLongTerm.isEmpty() || tokens.any { it in topLongTerm } || intent.hasIntentSignals)) {
                addFromSource(item, CandidateSource.POPULAR_IN_INTERESTS, profile.popularityScore)
            }

            // 9. Discovery & exploration (novel genres/regions/ratings >= 6.5)
            val isNovel = topLongTerm.isEmpty() || tokens.none { it in topLongTerm }
            if (isNovel && (item.rating ?: 7.0) >= 6.5) {
                addFromSource(item, CandidateSource.DISCOVERY_EXPLORATION, profile.popularityScore * 0.7 + profile.freshnessScore * 0.3)
            }

            // 10. Saved / watchlist / unfinished recovery
            if (item.stableMediaKey in watchlistKeys || item.compositeId in watchlistKeys) {
                addFromSource(item, CandidateSource.SAVED_OR_UNFINISHED, 0.75)
            }
        }

        // 7. New episodes from followed series
        for (item in input.followedSeriesWithNewEpisodes) {
            if (item.stableMediaKey !in allExcludedKeys && item.compositeId !in allExcludedKeys) {
                addFromSource(item, CandidateSource.NEW_EPISODES_FOLLOWED, 0.95)
            }
        }

        return poolAccumulator.values
            .sortedByDescending { it.bestHint + (it.sources.size * 0.08) }
            .take(input.config.maxCandidatePoolSize.coerceAtLeast(24))
            .map { acc ->
                RecommendationCandidate(
                    item = acc.item,
                    sources = acc.sources.toSet(),
                    anchorTitle = acc.anchorTitle,
                    anchorMediaKey = acc.anchorMediaKey,
                    seedScoreHint = acc.bestHint
                )
            }
    }

    private class MutableCandidate(val item: MovieTitleSummary) {
        val sources = linkedSetOf<CandidateSource>()
        var bestHint: Double = 0.0
        var anchorTitle: String? = null
        var anchorMediaKey: String? = null
    }
}
