package com.laterbox.app.ui.profile

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.laterbox.app.auth.AccountSessionState
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.ui.ViewingHistoryActivityClassifier
import com.laterbox.app.movies.ui.ViewingHistoryActivityType
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileHistoryActivityTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun buildProfileHistoryEntries_classifiesAllActivityTypes_deduplicatesDetailsViewed_andUsesLatestEpisode() {
        val movieItem = WatchHistoryItem(
            compositeId = "moviebox:mov_1",
            providerId = "moviebox",
            titleId = "mov_1",
            title = "Dune: Part Two",
            kind = MediaKind.MOVIE,
            posterUrl = "https://cdn.example/dune.jpg",
            backdropUrl = null,
            positionMs = 1_800_000L,
            durationMs = 3_600_000L,
            lastWatchedAt = 5_000L
        )
        val singleEpisodeItem = WatchHistoryItem(
            compositeId = "moviebox:tv_1",
            providerId = "moviebox",
            titleId = "tv_1",
            title = "Severance",
            kind = MediaKind.TV_SERIES,
            seasonNumber = 1,
            episodeNumber = 4,
            positionMs = 900_000L,
            durationMs = 2_400_000L,
            lastWatchedAt = 4_500L
        )
        val multiEpOlder = WatchHistoryItem(
            compositeId = "moviebox:tv_2",
            providerId = "moviebox",
            titleId = "tv_2",
            title = "The Bear",
            kind = MediaKind.TV_SERIES,
            seasonNumber = 1,
            episodeNumber = 2,
            positionMs = 1_500_000L,
            durationMs = 1_800_000L,
            lastWatchedAt = 2_000L
        )
        val multiEpLatest = WatchHistoryItem(
            compositeId = "moviebox:tv_2",
            providerId = "moviebox",
            titleId = "tv_2",
            title = "The Bear",
            kind = MediaKind.TV_SERIES,
            seasonNumber = 2,
            episodeNumber = 6,
            positionMs = 600_000L,
            durationMs = 1_800_000L,
            lastWatchedAt = 6_000L
        )
        val shortDramaItem = WatchHistoryItem(
            compositeId = "moviebox:sd_1",
            providerId = "moviebox",
            titleId = "sd_1",
            title = "Midnight CEO",
            kind = MediaKind.SHORT_DRAMA,
            seasonNumber = 1,
            episodeNumber = 3,
            positionMs = 60_000L,
            durationMs = 120_000L,
            lastWatchedAt = 3_500L
        )
        val trailerItem = WatchHistoryItem(
            compositeId = "moviebox:tr_1",
            providerId = "moviebox",
            titleId = "tr_1",
            title = "Interstellar",
            kind = MediaKind.MOVIE,
            isTrailer = true,
            seasonNumber = 1, // ignored for trailers
            episodeNumber = 1,
            positionMs = 45_000L,
            durationMs = 120_000L,
            lastWatchedAt = 3_000L
        )
        val episodicMissingNumbers = WatchHistoryItem(
            compositeId = "moviebox:tv_missing",
            providerId = "moviebox",
            titleId = "tv_missing",
            title = "Mystery Anthology",
            kind = MediaKind.TV_SERIES,
            seasonNumber = null,
            episodeNumber = null,
            positionMs = 100_000L,
            durationMs = 1_000_000L,
            lastWatchedAt = 2_500L
        )

        // Recently viewed includes BOTH a duplicate of movieItem (must be suppressed) and a distinct title
        val recentlyViewed = listOf(
            MovieTitleSummary(
                id = "mov_1",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Dune: Part Two",
                addedAtMs = 9_999L
            ),
            MovieTitleSummary(
                id = "detail_only_1",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Past Lives",
                posterUrl = null,
                backdropUrl = null,
                addedAtMs = 5_500L
            )
        )

        val multiEpDuplicateOlder = WatchHistoryItem(
            compositeId = "moviebox:tv_2",
            providerId = "moviebox",
            titleId = "tv_2",
            title = "The Bear",
            kind = MediaKind.TV_SERIES,
            seasonNumber = 2,
            episodeNumber = 6,
            positionMs = 100_000L,
            durationMs = 1_800_000L,
            lastWatchedAt = 1_000L
        )
        val entries = ProfileViewModel.buildProfileHistoryEntries(
            history = listOf(
                movieItem,
                singleEpisodeItem,
                multiEpOlder,
                multiEpLatest,
                multiEpDuplicateOlder,
                shortDramaItem,
                trailerItem,
                episodicMissingNumbers
            ),
            recentlyViewed = recentlyViewed
        )

        // Expect 8 distinct entries:
        // - The Bear S2E6 (deduplicated against older S2E6 play) AND The Bear S1E2 remain SEPARATE cards
        // - Duplicate detail view of mov_1 suppressed
        assertEquals(8, entries.size)
        // Sorted descending by activityTimestampMs:
        // The Bear S2E6 (6000), Past Lives (5500), Dune (5000), Severance (4500), Midnight CEO (3500),
        // Interstellar (3000), Mystery Anthology (2500), The Bear S1E2 (2000)
        assertEquals("The Bear", entries[0].title)
        assertEquals(ViewingHistoryActivityType.EPISODE.label, entries[0].activityLabel)
        assertEquals("S2 · E6", entries[0].episodeBadge)
        assertEquals(6_000L, entries[0].activityTimestampMs)

        assertEquals("Past Lives", entries[1].title)
        assertEquals(ViewingHistoryActivityType.DETAILS_VIEWED.label, entries[1].activityLabel)
        assertTrue(entries[1].isDetailsViewed)
        assertNull(entries[1].episodeBadge)
        assertNull(entries[1].artworkUrl) // missing artwork handled cleanly

        assertEquals("Dune: Part Two", entries[2].title)
        assertEquals(ViewingHistoryActivityType.MOVIE.label, entries[2].activityLabel)
        assertFalse(entries[2].isDetailsViewed)
        assertNull(entries[2].episodeBadge)

        assertEquals("Severance", entries[3].title)
        assertEquals(ViewingHistoryActivityType.EPISODE.label, entries[3].activityLabel)
        assertEquals("S1 · E4", entries[3].episodeBadge)

        assertEquals("Midnight CEO", entries[4].title)
        assertEquals(ViewingHistoryActivityType.SHORT_DRAMA.label, entries[4].activityLabel)
        assertEquals("S1 · E3", entries[4].episodeBadge)

        assertEquals("Interstellar", entries[5].title)
        assertEquals(ViewingHistoryActivityType.TRAILER.label, entries[5].activityLabel)
        assertNull(entries[5].episodeBadge)

        assertEquals("Mystery Anthology", entries[6].title)
        assertEquals(ViewingHistoryActivityType.EPISODE.label, entries[6].activityLabel)
        assertNull(entries[6].episodeBadge)

        assertEquals("The Bear", entries[7].title)
        assertEquals(ViewingHistoryActivityType.EPISODE.label, entries[7].activityLabel)
        assertEquals("S1 · E2", entries[7].episodeBadge)
        assertEquals(2_000L, entries[7].activityTimestampMs)
    }

    @Test
    fun profileScreen_rendersTopRightActivityTagAndCompactEpisodeSubtitleBelowTitle() {
        val episodeHistory = WatchHistoryItem(
            compositeId = "moviebox:tv_1",
            providerId = "moviebox",
            titleId = "tv_1",
            title = "Severance",
            kind = MediaKind.TV_SERIES,
            seasonNumber = 1,
            episodeNumber = 4,
            positionMs = 1_200_000L,
            durationMs = 2_400_000L,
            lastWatchedAt = 4_500L
        )
        val detailViewed = MovieTitleSummary(
            id = "detail_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Past Lives",
            addedAtMs = 4_000L
        )
        val entries = ProfileViewModel.buildProfileHistoryEntries(
            history = listOf(episodeHistory),
            recentlyViewed = listOf(detailViewed)
        )

        composeTestRule.setContent {
            LaterboxTheme {
                ProfileScreen(
                    uiState = ProfileUiState(
                        recentHistory = entries,
                        totalHistoryCount = entries.size,
                        likedTitles = listOf(detailViewed),
                        watchlist = listOf(detailViewed)
                    ),
                    accountState = AccountSessionState(),
                    unreadNotificationsCount = 0,
                    onNotificationsClick = {},
                    onSettingsClick = {},
                    onCreateAccountClick = {},
                    onSignInClick = {},
                    onSignOutClick = {},
                    onOpenHistory = {},
                    onOpenHistoryEntry = {},
                    onOpenLikedTitles = {},
                    onOpenWatchlist = {},
                    onOpenCollections = {},
                    onOpenPrivacyPolicy = {},
                    onOpenTermsOfService = {}
                )
            }
        }

        val epEntry = entries.first { it.title == "Severance" }
        composeTestRule.onNodeWithTag("profile_history_activity_tag_${epEntry.key}", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("Episode", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("profile_history_title_row_${epEntry.key}", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("profile_history_episode_meta_${epEntry.key}", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("S1 · E4", useUnmergedTree = true).assertExists()

        val detailEntry = entries.first { it.title == "Past Lives" }
        composeTestRule.onNodeWithTag("profile_history_card_${detailEntry.key}", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("profile_history_activity_tag_${detailEntry.key}", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("Details Viewed", useUnmergedTree = true).assertExists()

        // Enlarged 2:3 poster thumbnails on Profile Library rows (Liked titles & Watchlist only)
        composeTestRule.onNodeWithTag("profile_library_liked_row_poster", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("profile_library_watchlist_row_poster", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("profile_library_collections_row").assertDoesNotExist()
    }

    @Test
    fun activityClassifier_ignoresSeasonEpisodeForMoviesAndTrailers() {
        val movieWithBogusNumbers = WatchHistoryItem(
            compositeId = "moviebox:m1",
            providerId = "moviebox",
            titleId = "m1",
            title = "Inception",
            kind = MediaKind.MOVIE,
            isTrailer = false,
            seasonNumber = null,
            episodeNumber = null,
            positionMs = 0L,
            durationMs = 0L,
            lastWatchedAt = 1L
        )
        assertEquals(ViewingHistoryActivityType.MOVIE, ViewingHistoryActivityClassifier.resolveForPlayback(movieWithBogusNumbers))
        assertNull(ViewingHistoryActivityClassifier.formatCompactEpisodeSubtitle(movieWithBogusNumbers))
    }
}
