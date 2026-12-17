package com.laterbox.app.movies.domain.engine

import com.laterbox.app.movies.domain.model.BecauseYouWatchedGroup
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation
import com.laterbox.app.movies.domain.model.SurprisePickResult
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.remoteconfig.MoviesHomeRenderSlot
import com.laterbox.app.remoteconfig.MoviesHomeSlotKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchFeedDeduplicatorTest {

    private fun movie(id: Int, title: String = "Movie $id", canonicalId: String? = "canon:$id"): MovieTitleSummary =
        MovieTitleSummary(
            providerId = "moviebox",
            id = id.toString(),
            kind = MediaKind.MOVIE,
            title = title,
            canonicalId = canonicalId
        )

    private fun railSlot(railId: String, order: Int = 0, maxItems: Int = 10): MoviesHomeRenderSlot = MoviesHomeRenderSlot(
        key = "slot_$railId",
        kind = MoviesHomeSlotKind.CONTENT_RAIL,
        order = order,
        railId = railId,
        maxItems = maxItems
    )

    @Test
    fun strictTopToBottomDeduplicationEliminatesAllCrossRowRepeats() {
        val hero = listOf(movie(1, "Dune"))
        val continueWatching = listOf(
            WatchHistoryItem(
                compositeId = "moviebox:2",
                providerId = "moviebox",
                titleId = "2",
                kind = MediaKind.TV_SERIES,
                title = "Severance",
                positionMs = 120_000L,
                durationMs = 3_000_000L,
                lastWatchedAt = 1_700_000_000_000L
            )
        )
        val watchlist = listOf(movie(3, "Interstellar"))

        val slots = listOf(
            railSlot("watchlist"),
            railSlot("new_episodes"),
            railSlot("picked_for_you"),
            railSlot("because_you_enjoyed"),
            railSlot("recommended_discoveries"),
            railSlot("popular_in_your_interests"),
            railSlot("surprise_me"),
            railSlot("recently_added"),
            railSlot("top_rated"),
            railSlot("discovery_sections")
        )

        // Intentionally inject overlapping titles across every single rail + alias title casing
        val res = WatchFeedDeduplicator.deduplicate(
            renderSlots = slots,
            heroBanners = hero,
            continueWatching = continueWatching,
            watchlist = watchlist,
            newEpisodes = listOf(movie(1, "Dune"), movie(4, "Shogun")),
            personalizedForYou = listOf(
                PersonalizedTitleRecommendation(movie(2, "  severance "), 95.0, "test"),
                PersonalizedTitleRecommendation(movie(4, "Shogun"), 90.0, "test"),
                PersonalizedTitleRecommendation(movie(5, "Arrival"), 88.0, "test")
            ),
            becauseYouWatchedGroups = listOf(
                BecauseYouWatchedGroup(
                    anchorTitle = "Blade Runner",
                    anchorKind = MediaKind.MOVIE,
                    items = listOf(movie(3, "Interstellar"), movie(5, "Arrival"), movie(6, "Ex Machina"))
                )
            ),
            recommendedDiscoveries = listOf(movie(6, "Ex Machina"), movie(7, "Past Lives")),
            popularInInterests = listOf(movie(7, "Past Lives"), movie(8, "Oppenheimer")),
            surprisePick = SurprisePickResult(movie(8, "Oppenheimer"), "dup"),
            recentlyAdded = listOf(movie(1, "Dune"), movie(9, "Poor Things")),
            topRated = listOf(movie(9, "Poor Things"), movie(10, "Parasite")),
            discoverySections = listOf(
                BrowseSection(id = "sci_fi", title = "Sci-Fi", items = emptyList()) to
                    listOf(movie(10, "Parasite"), movie(11, "Tenet"))
            ),
            recommendationsEnabled = true,
            isPersonalizationActive = true
        )

        assertEquals(listOf("4"), res.newEpisodes.map { it.id })
        assertEquals(listOf("5"), res.personalizedForYou.map { it.item.id })
        assertEquals(listOf("6"), res.becauseYouWatchedGroups.flatMap { it.items }.map { it.id })
        assertEquals(listOf("7"), res.recommendedDiscoveries.map { it.id })
        assertEquals(listOf("8"), res.popularInInterests.map { it.id })
        assertNull("Surprise pick duplicating a higher rail must be suppressed", res.surprisePick)
        assertEquals(listOf("9"), res.recentlyAdded.map { it.id })
        assertEquals(listOf("10"), res.topRated.map { it.id })
        assertEquals(listOf("11"), res.discoverySections.flatMap { it.second }.map { it.id })

        // Verify global uniqueness across every emitted item
        val allIds = buildList {
            addAll(hero.map { it.id })
            addAll(continueWatching.map { it.titleId })
            addAll(watchlist.map { it.id })
            addAll(res.newEpisodes.map { it.id })
            addAll(res.personalizedForYou.map { it.item.id })
            addAll(res.becauseYouWatchedGroups.flatMap { it.items }.map { it.id })
            addAll(res.recommendedDiscoveries.map { it.id })
            addAll(res.popularInInterests.map { it.id })
            res.surprisePick?.let { add(it.pick.id) }
            addAll(res.recentlyAdded.map { it.id })
            addAll(res.topRated.map { it.id })
            addAll(res.discoverySections.flatMap { it.second }.map { it.id })
        }
        assertEquals(allIds.size, allIds.toSet().size)
        assertFalse(res.recentlyAdded.any { it.title.equals("Dune", ignoreCase = true) })
        assertTrue(res.topRated.none { it.id == "9" })
    }
}
