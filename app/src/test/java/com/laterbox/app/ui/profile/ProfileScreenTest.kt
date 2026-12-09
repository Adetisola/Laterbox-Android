package com.laterbox.app.ui.profile

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.laterbox.app.auth.AccountSessionState
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], qualifiers = "w360dp-h800dp-xhdpi")
class ProfileScreenTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun profileScreen_guestState_showsCreateAndSignIn_libraryRows_andLegalFooter() {
        var createdClicked = false
        var signInClicked = false
        var historyClicked = false
        var likedClicked = false
        var watchlistClicked = false
        var collectionsClicked = false
        var settingsClicked = false

        val historyItem = WatchHistoryItem(
            compositeId = "moviebox:s1",
            providerId = "moviebox",
            titleId = "s1",
            kind = MediaKind.TV_SERIES,
            title = "Severance",
            seasonNumber = 2,
            episodeNumber = 4,
            positionMs = 1_200_000L,
            durationMs = 2_400_000L,
            lastWatchedAt = 1000L
        )
        val entries = ProfileViewModel.buildProfileHistoryEntries(listOf(historyItem))

        val profileListState = androidx.compose.foundation.lazy.LazyListState()
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                ProfileScreen(
                    uiState = ProfileUiState(
                        recentHistory = entries,
                        totalHistoryCount = entries.size,
                        likedTitles = listOf(
                            MovieTitleSummary(
                                id = "m1",
                                providerId = "moviebox",
                                kind = MediaKind.MOVIE,
                                title = "Arrival",
                                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                            )
                        ),
                        watchlist = emptyList(),
                        collections = listOf(
                            CollectionWithCount(Collection(id = 1L, name = "Sci-Fi", createdAt = 1L), itemCount = 3)
                        )
                    ),
                    accountState = AccountSessionState(isSignedIn = false),
                    unreadNotificationsCount = 2,
                    onNotificationsClick = {},
                    onSettingsClick = { settingsClicked = true },
                    onCreateAccountClick = { createdClicked = true },
                    onSignInClick = { signInClicked = true },
                    onSignOutClick = {},
                    onOpenHistory = { historyClicked = true },
                    onOpenHistoryEntry = {},
                    onOpenLikedTitles = { likedClicked = true },
                    onOpenWatchlist = { watchlistClicked = true },
                    onOpenCollections = { collectionsClicked = true },
                    onOpenPrivacyPolicy = {},
                    onOpenTermsOfService = {},
                    listState = profileListState
                )
            }
        }

        val expectedYear = Calendar.getInstance().get(Calendar.YEAR)
        composeTestRule.onNodeWithTag("laterbox_branded_top_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("profile_settings_button").performClick()
        assertTrue(settingsClicked)

        composeTestRule.onNodeWithTag("profile_create_account_button").assertIsDisplayed().performClick()
        assertTrue(createdClicked)
        composeTestRule.onNodeWithTag("profile_sign_in_button").assertIsDisplayed().performClick()
        assertTrue(signInClicked)

        composeTestRule.onNodeWithText("History").assertIsDisplayed()
        composeTestRule.onNodeWithText("Severance").assertIsDisplayed()
        composeTestRule.onNodeWithText("S2 · E4").assertIsDisplayed()
        composeTestRule.onNodeWithTag("profile_history_view_all_button").performClick()
        assertTrue(historyClicked)

        composeTestRule.onNodeWithText("Library").assertIsDisplayed()
        composeTestRule.onNodeWithTag("profile_library_liked_row").performClick()
        assertTrue(likedClicked)
        composeTestRule.onNodeWithTag("profile_library_watchlist_row").performClick()
        assertTrue(watchlistClicked)
        composeTestRule.onNodeWithTag("profile_library_collections_row").assertDoesNotExist()

        composeTestRule.runOnIdle {
            kotlinx.coroutines.runBlocking {
                profileListState.scrollToItem(4)
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("© $expectedYear Laterbox").assertExists()
    }

    @Test
    fun buildProfileHistoryEntries_keepsDistinctSeriesEpisodesAsSeparateRecentEntries() {
        val entries = ProfileViewModel.buildProfileHistoryEntries(
            listOf(
                WatchHistoryItem(
                    compositeId = "moviebox:series_1",
                    providerId = "moviebox",
                    titleId = "series_1",
                    kind = MediaKind.TV_SERIES,
                    title = "Andor",
                    seasonNumber = 1,
                    episodeNumber = 2,
                    positionMs = 600_000L,
                    durationMs = 2_400_000L,
                    lastWatchedAt = 100L
                ),
                WatchHistoryItem(
                    compositeId = "moviebox:series_1",
                    providerId = "moviebox",
                    titleId = "series_1",
                    kind = MediaKind.TV_SERIES,
                    title = "Andor",
                    seasonNumber = 1,
                    episodeNumber = 5,
                    positionMs = 1_200_000L,
                    durationMs = 2_400_000L,
                    lastWatchedAt = 500L
                ),
                WatchHistoryItem(
                    compositeId = "moviebox:movie_1",
                    providerId = "moviebox",
                    titleId = "movie_1",
                    kind = MediaKind.MOVIE,
                    title = "Dune",
                    positionMs = 3_000_000L,
                    durationMs = 9_000_000L,
                    lastWatchedAt = 300L
                )
            )
        )

        assertEquals(3, entries.size)
        assertEquals("Andor", entries[0].title)
        assertEquals("S1 · E5", entries[0].episodeBadge)
        assertEquals("Dune", entries[1].title)
        assertEquals("Andor", entries[2].title)
        assertEquals("S1 · E2", entries[2].episodeBadge)
    }
}
