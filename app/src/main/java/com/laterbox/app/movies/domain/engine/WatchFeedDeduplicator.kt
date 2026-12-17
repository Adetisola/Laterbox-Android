package com.laterbox.app.movies.domain.engine

import com.laterbox.app.movies.domain.model.BecauseYouWatchedGroup
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation
import com.laterbox.app.movies.domain.model.SurprisePickResult
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.remoteconfig.MoviesHomeRenderSlot
import com.laterbox.app.remoteconfig.MoviesHomeSlotKind

/**
 * Strict top-to-bottom cross-row deduplicator for the Watch home feed.
 *
 * Netflix / Prime Video principle:
 * - Pinned user/editorial rows (Hero Carousel, Continue Watching, Watchlist) always keep their items
 *   and seed the seen-title registry.
 * - Every subsequent recommendation or discovery rail is walked in exact visual [renderSlots] order;
 *   any title already shown in a higher row (matching by stableMediaKey, compositeId, canonicalId,
 *   or normalized title) is strictly suppressed from all lower rows.
 */
object WatchFeedDeduplicator {

    data class DeduplicatedWatchFeed(
        val newEpisodes: List<MovieTitleSummary>,
        val personalizedForYou: List<PersonalizedTitleRecommendation>,
        val becauseYouWatchedGroups: List<BecauseYouWatchedGroup>,
        val recommendedDiscoveries: List<MovieTitleSummary>,
        val popularInInterests: List<MovieTitleSummary>,
        val surprisePick: SurprisePickResult?,
        val recentlyAdded: List<MovieTitleSummary>,
        val topRated: List<MovieTitleSummary>,
        val discoverySections: List<Pair<BrowseSection, List<MovieTitleSummary>>>
    )

    private class SeenTitleRegistry {
        private val keys = HashSet<String>(128)
        private val titles = HashSet<String>(128)

        fun seedHistory(items: List<WatchHistoryItem>) {
            for (item in items) {
                if (item.compositeId.isNotBlank()) keys.add(item.compositeId)
                if (item.providerId.isNotBlank() && item.titleId.isNotBlank()) {
                    keys.add("${item.providerId}:${item.titleId}")
                }
                val nt = normalizeTitle(item.title)
                if (nt.isNotEmpty()) titles.add(nt)
            }
        }

        fun seedSummaries(items: List<MovieTitleSummary>) {
            for (item in items) {
                markSeen(item)
            }
        }

        fun isSeen(item: MovieTitleSummary): Boolean {
            if (item.stableMediaKey.isNotBlank() && item.stableMediaKey in keys) return true
            if (item.compositeId.isNotBlank() && item.compositeId in keys) return true
            val cid = item.canonicalId?.trim().orEmpty()
            if (cid.isNotEmpty() && cid in keys) return true
            val nt = normalizeTitle(item.title)
            if (nt.isNotEmpty() && nt in titles) return true
            return false
        }

        fun markSeen(item: MovieTitleSummary) {
            if (item.stableMediaKey.isNotBlank()) keys.add(item.stableMediaKey)
            if (item.compositeId.isNotBlank()) keys.add(item.compositeId)
            val cid = item.canonicalId?.trim().orEmpty()
            if (cid.isNotEmpty()) keys.add(cid)
            val nt = normalizeTitle(item.title)
            if (nt.isNotEmpty()) titles.add(nt)
        }

        fun takeUniqueSummaries(
            source: List<MovieTitleSummary>,
            maxItems: Int
        ): List<MovieTitleSummary> {
            if (source.isEmpty() || maxItems <= 0) return emptyList()
            val out = ArrayList<MovieTitleSummary>(minOf(source.size, maxItems))
            for (item in source) {
                if (out.size >= maxItems) break
                if (isSeen(item)) continue
                out.add(item)
                markSeen(item)
            }
            return out
        }

        fun takeUniqueRecommendations(
            source: List<PersonalizedTitleRecommendation>,
            maxItems: Int
        ): List<PersonalizedTitleRecommendation> {
            if (source.isEmpty() || maxItems <= 0) return emptyList()
            val out = ArrayList<PersonalizedTitleRecommendation>(minOf(source.size, maxItems))
            for (rec in source) {
                if (out.size >= maxItems) break
                if (isSeen(rec.item)) continue
                out.add(rec)
                markSeen(rec.item)
            }
            return out
        }
    }

    internal fun normalizeTitle(raw: String): String {
        val trimmed = raw.trim().lowercase()
        if (trimmed.isEmpty()) return ""
        return trimmed.replace(WHITESPACE_REGEX, " ")
    }

    private val WHITESPACE_REGEX = Regex("\\s+")

    fun deduplicate(
        renderSlots: List<MoviesHomeRenderSlot>,
        heroBanners: List<MovieTitleSummary>,
        continueWatching: List<WatchHistoryItem>,
        watchlist: List<MovieTitleSummary>,
        newEpisodes: List<MovieTitleSummary>,
        personalizedForYou: List<PersonalizedTitleRecommendation>,
        becauseYouWatchedGroups: List<BecauseYouWatchedGroup>,
        recommendedDiscoveries: List<MovieTitleSummary>,
        popularInInterests: List<MovieTitleSummary>,
        surprisePick: SurprisePickResult?,
        recentlyAdded: List<MovieTitleSummary>,
        topRated: List<MovieTitleSummary>,
        discoverySections: List<Pair<BrowseSection, List<MovieTitleSummary>>>,
        recommendationsEnabled: Boolean,
        isPersonalizationActive: Boolean
    ): DeduplicatedWatchFeed {
        val registry = SeenTitleRegistry()

        // 1. Pinned user/editorial rows always keep their items and seed the seen set
        registry.seedSummaries(heroBanners)
        registry.seedHistory(continueWatching)
        registry.seedSummaries(watchlist)

        var outNewEpisodes: List<MovieTitleSummary> = emptyList()
        var outPickedForYou: List<PersonalizedTitleRecommendation> = emptyList()
        var outBywGroups: List<BecauseYouWatchedGroup> = emptyList()
        var outDiscoveries: List<MovieTitleSummary> = emptyList()
        var outPopularInInterests: List<MovieTitleSummary> = emptyList()
        var outSurprisePick: SurprisePickResult? = null
        var outRecentlyAdded: List<MovieTitleSummary> = emptyList()
        var outTopRated: List<MovieTitleSummary> = emptyList()
        var outDiscoverySections: List<Pair<BrowseSection, List<MovieTitleSummary>>> = emptyList()

        val processedRailIds = HashSet<String>()

        // 2. Walk dynamic rails in exact visual slot order
        for (slot in renderSlots) {
            if (slot.kind != MoviesHomeSlotKind.CONTENT_RAIL) continue
            val railId = slot.railId ?: continue
            val normalizedRailId = if (railId == "because_you_enjoyed") "because_you_watched" else railId
            if (!processedRailIds.add(normalizedRailId)) continue
            val limit = slot.maxItems.coerceAtLeast(1)

            when (normalizedRailId) {
                "new_episodes" -> {
                    outNewEpisodes = registry.takeUniqueSummaries(newEpisodes, limit)
                }
                "picked_for_you" -> {
                    if (recommendationsEnabled && isPersonalizationActive) {
                        outPickedForYou = registry.takeUniqueRecommendations(personalizedForYou, limit)
                    }
                }
                "because_you_watched", "because_you_enjoyed" -> {
                    if (recommendationsEnabled) {
                        val distinctGroups = becauseYouWatchedGroups
                            .filter { it.items.isNotEmpty() }
                            .distinctBy { "${it.anchorKind.wireValue}:${it.anchorTitle.trim().lowercase()}" }
                        outBywGroups = distinctGroups.mapNotNull { group ->
                            val kept = registry.takeUniqueSummaries(group.items, limit)
                            if (kept.isEmpty()) null else group.copy(items = kept)
                        }
                    }
                }
                "recommended_discoveries" -> {
                    if (recommendationsEnabled) {
                        outDiscoveries = registry.takeUniqueSummaries(recommendedDiscoveries, limit)
                    }
                }
                "popular_in_your_interests" -> {
                    if (recommendationsEnabled) {
                        outPopularInInterests = registry.takeUniqueSummaries(popularInInterests, limit)
                    }
                }
                "surprise_me" -> {
                    if (recommendationsEnabled && surprisePick != null && !registry.isSeen(surprisePick.pick)) {
                        outSurprisePick = surprisePick
                        registry.markSeen(surprisePick.pick)
                    }
                }
                "recently_added" -> {
                    outRecentlyAdded = registry.takeUniqueSummaries(recentlyAdded, limit)
                }
                "top_rated" -> {
                    outTopRated = registry.takeUniqueSummaries(topRated, limit)
                }
                "discovery_sections" -> {
                    outDiscoverySections = discoverySections.mapNotNull { (section, items) ->
                        val kept = registry.takeUniqueSummaries(items, limit)
                        if (kept.isEmpty()) null else section to kept
                    }
                }
            }
        }

        return DeduplicatedWatchFeed(
            newEpisodes = outNewEpisodes,
            personalizedForYou = outPickedForYou,
            becauseYouWatchedGroups = outBywGroups,
            recommendedDiscoveries = outDiscoveries,
            popularInInterests = outPopularInInterests,
            surprisePick = outSurprisePick,
            recentlyAdded = outRecentlyAdded,
            topRated = outTopRated,
            discoverySections = outDiscoverySections
        )
    }
}
