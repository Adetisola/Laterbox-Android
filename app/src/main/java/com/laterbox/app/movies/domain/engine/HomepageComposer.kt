package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.model.ComposedHomepageSection
import com.laterbox.app.intelligence.model.HomepageCompositionPlan
import com.laterbox.app.intelligence.model.HomepageSectionType
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import java.util.concurrent.ConcurrentHashMap

data class HomepageCompositionInput(
    val sessionId: String,
    val heroVisible: Boolean = true,
    val recommendationsEnabled: Boolean = true,
    val continueWatchingCount: Int = 0,
    val newEpisodesCount: Int = 0,
    val pickedForYouCount: Int = 0,
    val becauseYouEnjoyedCount: Int = 0,
    val recommendedDiscoveriesCount: Int = 0,
    val popularInInterestsCount: Int = 0,
    val hasSurpriseMe: Boolean = false,
    val watchlistCount: Int = 0,
    val recentlyAddedCount: Int = 0,
    val topRatedCount: Int = 0,
    val discoverySectionsCount: Int = 0,
    val preferenceLayer: UserPreferenceLayer = UserPreferenceLayer(),
    val watchHistoryCount: Int = 0
)

/**
 * Dynamically decides homepage section visibility and priority order below Hero Spotlight.
 *
 * Guarantees:
 * - Hero Spotlight stays first whenever [HomepageCompositionInput.heroVisible] is true.
 * - Never emits empty sections.
 * - Handles cold start cleanly without broken personalized claims.
 * - Caches per session ID + section availability signature so scrolling does not jump layout.
 */
class HomepageComposer(
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private val sessionCache = ConcurrentHashMap<String, Pair<String, HomepageCompositionPlan>>()

    fun clearSessionCache() {
        sessionCache.clear()
    }

    fun compose(
        input: HomepageCompositionInput,
        forceRecompute: Boolean = false
    ): HomepageCompositionPlan {
        val layer = input.preferenceLayer
        val hasPersonalHistory = input.watchHistoryCount > 0 ||
            layer.longTermFacetWeights.isNotEmpty() ||
            layer.recentBehavioralWeights.isNotEmpty() ||
            layer.explicitLikedMediaKeys.isNotEmpty()
        val isColdStart = !hasPersonalHistory && !layer.sessionIntent.hasIntentSignals
        val hasIntent = layer.sessionIntent.hasIntentSignals

        val availabilityKey = buildString {
            append(if (input.heroVisible) '1' else '0')
            append(if (input.recommendationsEnabled) '1' else '0')
            append(if (input.continueWatchingCount > 0) '1' else '0')
            append(if (input.newEpisodesCount > 0) '1' else '0')
            append(if (input.pickedForYouCount > 0) '1' else '0')
            append(if (input.becauseYouEnjoyedCount > 0) '1' else '0')
            append(if (input.recommendedDiscoveriesCount > 0) '1' else '0')
            append(if (input.popularInInterestsCount > 0) '1' else '0')
            append(if (input.hasSurpriseMe) '1' else '0')
            append(if (input.watchlistCount > 0) '1' else '0')
            append(if (input.recentlyAddedCount > 0) '1' else '0')
            append(if (input.topRatedCount > 0) '1' else '0')
            append(if (input.discoverySectionsCount > 0) '1' else '0')
            append(if (hasPersonalHistory) '1' else '0')
            append(if (hasIntent) '1' else '0')
        }

        if (!forceRecompute) {
            sessionCache[input.sessionId]?.let { (cachedKey, cachedPlan) ->
                if (cachedKey == availabilityKey) {
                    return cachedPlan
                }
            }
        }

        val sections = mutableListOf<ComposedHomepageSection>()

        if (input.heroVisible) {
            sections.add(
                ComposedHomepageSection(
                    type = HomepageSectionType.HERO_SPOTLIGHT,
                    priorityScore = 1.00,
                    reason = "Spotlight always pinned first",
                    isVisible = true
                )
            )
        }

        if (input.continueWatchingCount > 0) {
            sections.add(
                ComposedHomepageSection(
                    type = HomepageSectionType.CONTINUE_WATCHING,
                    priorityScore = 0.96,
                    reason = "Unfinished playback waiting to resume",
                    isVisible = true
                )
            )
        }

        if (input.newEpisodesCount > 0) {
            sections.add(
                ComposedHomepageSection(
                    type = HomepageSectionType.NEW_EPISODES,
                    priorityScore = if (input.continueWatchingCount > 0) 0.92 else 0.95,
                    reason = "New episodes available for series you follow",
                    isVisible = true
                )
            )
        }

        if (input.recommendationsEnabled) {
            if (input.pickedForYouCount > 0) {
                val base = when {
                    hasIntent -> 0.90
                    hasPersonalHistory -> 0.87
                    else -> 0.60
                }
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.PICKED_FOR_YOU,
                        priorityScore = base,
                        reason = if (hasIntent) "Adapted to current session mood" else "Personal taste picks",
                        isVisible = true
                    )
                )
            }

            if (input.becauseYouEnjoyedCount > 0 && hasPersonalHistory) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.BECAUSE_YOU_ENJOYED,
                        priorityScore = 0.83,
                        reason = "Anchored on recently enjoyed titles & shared themes",
                        isVisible = true
                    )
                )
            }

            if (input.recommendedDiscoveriesCount > 0) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.RECOMMENDED_DISCOVERIES,
                        priorityScore = if (isColdStart) 0.82 else 0.76,
                        reason = "Cross-genre & storyline discoveries",
                        isVisible = true
                    )
                )
            }

            if (input.popularInInterestsCount > 0) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.POPULAR_IN_YOUR_INTERESTS,
                        priorityScore = if (isColdStart) 0.88 else 0.79,
                        reason = if (isColdStart) "Popular high-rated titles" else "Popular within your interests",
                        isVisible = true
                    )
                )
            }

            if (input.hasSurpriseMe) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.SURPRISE_ME,
                        priorityScore = if (isColdStart) 0.74 else 0.69,
                        reason = "Instant curated pick",
                        isVisible = true
                    )
                )
            }
        }

        if (input.watchlistCount > 0) {
            sections.add(
                ComposedHomepageSection(
                    type = HomepageSectionType.WATCHLIST,
                    priorityScore = if (input.continueWatchingCount == 0 && hasPersonalHistory) 0.85 else 0.72,
                    reason = "Saved watchlist queue",
                    isVisible = true
                )
            )
        }

        if (input.recentlyAddedCount > 0) {
            sections.add(
                ComposedHomepageSection(
                    type = HomepageSectionType.RECENTLY_ADDED,
                    priorityScore = if (isColdStart) 0.85 else 0.66,
                    reason = "Fresh releases",
                    isVisible = true
                )
            )
        }

        if (input.topRatedCount > 0) {
            sections.add(
                ComposedHomepageSection(
                    type = HomepageSectionType.TOP_RATED,
                    priorityScore = if (isColdStart) 0.80 else 0.62,
                    reason = "Critically top rated",
                    isVisible = true
                )
            )
        }

        if (input.discoverySectionsCount > 0) {
            sections.add(
                ComposedHomepageSection(
                    type = HomepageSectionType.DISCOVERY_SECTIONS,
                    priorityScore = if (isColdStart) 0.72 else 0.56,
                    reason = "Catalog browse collections",
                    isVisible = true
                )
            )
        }

        val sorted = sections.sortedByDescending { it.priorityScore }
        val plan = HomepageCompositionPlan(
            sessionId = input.sessionId,
            isColdStart = isColdStart,
            sections = sorted,
            composedAtMs = nowMs()
        )

        if (sessionCache.size > 8) sessionCache.clear()
        sessionCache[input.sessionId] = availabilityKey to plan
        return plan
    }

    /**
     * Merges [HomepageCompositionPlan] priority order with Remote Config slots, keeping
     * HERO_CAROUSEL pinned first and FEATURED_CALLOUT_CARD slots in place while ordering
     * organic content rails dynamically.
     */
    fun resolveDynamicRailIds(
        plan: HomepageCompositionPlan,
        excludeHero: Boolean = true
    ): List<String> = plan.sections
        .asSequence()
        .filter { it.isVisible && (!excludeHero || it.type != HomepageSectionType.HERO_SPOTLIGHT) }
        .map { it.type.wireId }
        .distinct()
        .toList()

    companion object {
        private val legacyExpandedSubRails = listOf(
            "new_episodes",
            "picked_for_you",
            "because_you_watched",
            "recommended_discoveries",
            "popular_in_your_interests",
            "surprise_me"
        )

        /**
         * Combines dynamic [HomepageCompositionPlan] ordering with Remote Config [remoteSlots].
         *
         * Preserves HERO_CAROUSEL first and FEATURED_CALLOUT_CARD / ANNOUNCEMENT_BANNER slots at
         * their configured placements while dynamically ordering organic content rails.
         */
        fun mergeSlotsWithPlan(
            remoteSlots: List<com.laterbox.app.remoteconfig.MoviesHomeRenderSlot>,
            plan: HomepageCompositionPlan?
        ): List<com.laterbox.app.remoteconfig.MoviesHomeRenderSlot> {
            val slotByRailId = remoteSlots
                .filter { it.kind == com.laterbox.app.remoteconfig.MoviesHomeSlotKind.CONTENT_RAIL && it.railId != null }
                .associateBy { it.railId!! }
            val bywTemplate = slotByRailId["because_you_watched"]

            if (plan == null) {
                val expanded = mutableListOf<com.laterbox.app.remoteconfig.MoviesHomeRenderSlot>()
                for (slot in remoteSlots) {
                    if (slot.kind == com.laterbox.app.remoteconfig.MoviesHomeSlotKind.CONTENT_RAIL && slot.railId == "because_you_watched") {
                        legacyExpandedSubRails.forEachIndexed { idx, subId ->
                            val existing = slotByRailId[subId]
                            expanded.add(
                                existing ?: slot.copy(
                                    key = "rail_$subId",
                                    order = slot.order + idx,
                                    railId = subId,
                                    customTitle = ""
                                )
                            )
                        }
                    } else {
                        expanded.add(slot)
                    }
                }
                return expanded.distinctBy { it.railId ?: it.key }
            }

            val dynamicIds = plan.sections
                .asSequence()
                .filter { it.isVisible && it.type != HomepageSectionType.HERO_SPOTLIGHT }
                .map { section ->
                    if (section.type == HomepageSectionType.BECAUSE_YOU_ENJOYED && slotByRailId.containsKey("because_you_watched")) {
                        "because_you_watched"
                    } else {
                        section.type.wireId
                    }
                }
                .distinct()
                .toList()

            val dynamicQueue = ArrayDeque<com.laterbox.app.remoteconfig.MoviesHomeRenderSlot>()
            dynamicIds.forEachIndexed { idx, railId ->
                val matched = slotByRailId[railId]
                    ?: if (railId == "because_you_enjoyed") bywTemplate else null
                dynamicQueue.addLast(
                    matched?.copy(key = "rail_$railId", railId = railId)
                        ?: com.laterbox.app.remoteconfig.MoviesHomeRenderSlot(
                            key = "rail_$railId",
                            kind = com.laterbox.app.remoteconfig.MoviesHomeSlotKind.CONTENT_RAIL,
                            order = 200 + idx,
                            railId = railId,
                            maxItems = bywTemplate?.maxItems ?: 15
                        )
                )
            }

            val result = mutableListOf<com.laterbox.app.remoteconfig.MoviesHomeRenderSlot>()
            val hasHeroInPlan = plan.sections.any { it.type == HomepageSectionType.HERO_SPOTLIGHT && it.isVisible }
            for (slot in remoteSlots) {
                when (slot.kind) {
                    com.laterbox.app.remoteconfig.MoviesHomeSlotKind.HERO_CAROUSEL -> {
                        if (hasHeroInPlan) result.add(slot)
                    }
                    com.laterbox.app.remoteconfig.MoviesHomeSlotKind.ANNOUNCEMENT_BANNER,
                    com.laterbox.app.remoteconfig.MoviesHomeSlotKind.FEATURED_CALLOUT_CARD -> {
                        result.add(slot)
                    }
                    com.laterbox.app.remoteconfig.MoviesHomeSlotKind.CONTENT_RAIL -> {
                        if (dynamicQueue.isNotEmpty()) {
                            result.add(dynamicQueue.removeFirst())
                        }
                    }
                }
            }
            while (dynamicQueue.isNotEmpty()) {
                result.add(dynamicQueue.removeFirst())
            }
            return result.distinctBy { it.railId ?: it.key }
        }

        /**
         * Lightweight EI 3.0 presentation adapter: converts a validated cloud
         * [HomepageCompositionV3Dto] into deduplicated, non-empty homepage sections while keeping
         * deterministic [HomepageComposer.compose] purely as offline / cold-start / fallback.
         */
        fun composeFromCloud(
            composition: com.laterbox.app.intelligence.HomepageCompositionV3Dto,
            heroVisible: Boolean = true,
            hasContinueWatching: Boolean = false,
            hasWatchlist: Boolean = false,
            hasRecentlyAdded: Boolean = false,
            hasTopRated: Boolean = false
        ): HomepageCompositionPlan {
            val sections = mutableListOf<ComposedHomepageSection>()
            if (heroVisible) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.HERO_SPOTLIGHT,
                        priorityScore = 1.00,
                        reason = "Spotlight always pinned first",
                        isVisible = true
                    )
                )
            }
            if (hasContinueWatching) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.CONTINUE_WATCHING,
                        priorityScore = 0.99,
                        reason = "Active local playback progress",
                        isVisible = true
                    )
                )
            }
            if (hasWatchlist) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.WATCHLIST,
                        priorityScore = if (!composition.personalized) 0.85 else 0.72,
                        reason = "Saved titles in your watchlist",
                        isVisible = true
                    )
                )
            }
            val seenTypes = sections.mapTo(mutableSetOf()) { it.type }
            composition.rails
                .filter { it.items.isNotEmpty() }
                .sortedBy { it.priority }
                .forEachIndexed { idx, rail ->
                    val type = when (rail.strategy.lowercase()) {
                        "picked_for_you", "session_recommendations", "catalogue_popular" -> HomepageSectionType.PICKED_FOR_YOU
                        "because_you_enjoyed", "franchise_discovery" -> HomepageSectionType.BECAUSE_YOU_ENJOYED
                        "discover_something_new", "explore_different_genre" -> HomepageSectionType.RECOMMENDED_DISCOVERIES
                        "new_episodes" -> HomepageSectionType.NEW_EPISODES
                        "catalogue_recent" -> HomepageSectionType.RECENTLY_ADDED
                        "catalogue_top_rated" -> HomepageSectionType.TOP_RATED
                        "trending_in_interests", "similar_themes", "hidden_gems", "personalized_discovery" ->
                            HomepageSectionType.POPULAR_IN_YOUR_INTERESTS
                        else -> null
                    }
                    if (type != null && seenTypes.add(type)) {
                        sections.add(
                            ComposedHomepageSection(
                                type = type,
                                priorityScore = (0.95 - (idx * 0.05)).coerceAtLeast(0.1),
                                reason = rail.reasoning.ifBlank { rail.title },
                                isVisible = true
                            )
                        )
                    }
                }
            if (composition.surpriseMe != null && seenTypes.add(HomepageSectionType.SURPRISE_ME)) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.SURPRISE_ME,
                        priorityScore = 0.70,
                        reason = composition.surpriseMe.reason.ifBlank { "Cloud curated surprise pick" },
                        isVisible = true
                    )
                )
            }
            if (hasRecentlyAdded && seenTypes.add(HomepageSectionType.RECENTLY_ADDED)) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.RECENTLY_ADDED,
                        priorityScore = 0.45,
                        reason = "Recently added catalog titles",
                        isVisible = true
                    )
                )
            }
            if (hasTopRated && seenTypes.add(HomepageSectionType.TOP_RATED)) {
                sections.add(
                    ComposedHomepageSection(
                        type = HomepageSectionType.TOP_RATED,
                        priorityScore = 0.40,
                        reason = "Top rated titles",
                        isVisible = true
                    )
                )
            }
            val ordered = sections.distinctBy { it.type }.sortedByDescending { it.priorityScore }
            return HomepageCompositionPlan(
                sessionId = composition.sessionContextVersion.ifBlank { composition.snapshotId },
                isColdStart = !composition.personalized,
                sections = ordered,
                composedAtMs = composition.generatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
        }
    }
}
