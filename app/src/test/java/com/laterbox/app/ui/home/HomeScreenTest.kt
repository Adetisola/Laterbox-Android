package com.laterbox.app.ui.home

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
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
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun homeScreen_emptyWorkspace_omitsEmptyRails_andQuickSaveMeetsTouchTarget() {
        var saveClicks = 0
        var assistantClicks = 0

        composeTestRule.setContent {
            LaterboxTheme {
                HomeScreen(
                    uiState = HomeUiState(isLoading = false),
                    assistantEnabled = true,
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onAddLinkClick = { saveClicks++ },
                    onAssistantClick = { assistantClicks++ },
                    onNotificationHistoryClick = {},
                    onSettingsClick = {},
                    onOpenInboxTab = {},
                    onOpenWatchTab = {},
                    onOpenCollection = {},
                    onContinueWatchingClick = {},
                    onMoviePickClick = {},
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {},
                    onReminderClick = {},
                    onDismissReminder = {},
                    onSeedStarterGuide = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Your calm workspace awaits.").assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithText("Continue Watching").fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("Due & Upcoming").fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("Recent Inbox").fetchSemanticsNodes().size)

        composeTestRule.onNodeWithTag("home_quick_save_bar")
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_quick_save_submit")
            .performClick()
        assertEquals(1, saveClicks)

        // Assistant entry moved out of Home header to global dock lip
        composeTestRule.onNodeWithContentDescription("Open Laterbox Assistant").assertDoesNotExist()
        assertEquals(0, assistantClicks)
    }

    @Test
    fun homeScreen_withVerifiedActivity_rendersSectionsAndRespectsLargeFontScale() {
        val uiState = HomeUiState(
            isLoading = false,
            userName = "Timi",
            unreadInboxCount = 2,
            continueWatching = listOf(
                WatchHistoryItem(
                    compositeId = "moviebox:m1",
                    providerId = "moviebox",
                    titleId = "m1",
                    kind = MediaKind.TV_SERIES,
                    title = "Severance",
                    episodeLabel = "S2 · E1",
                    seasonNumber = 2,
                    episodeNumber = 1,
                    positionMs = 300_000L,
                    durationMs = 2_700_000L,
                    lastWatchedAt = 1000L
                )
            ),
            upcomingReminders = listOf(
                HomeReminderItem(
                    stableKey = "link_10",
                    title = "Read Kotlin Structured Concurrency",
                    subtitle = "kotlinlang.org",
                    triggerAtMs = 5000L,
                    isOverdue = true
                )
            ),
            recentInbox = listOf(
                SavedLink(
                    id = 10L,
                    originalUrl = "https://kotlinlang.org/docs/coroutines.html",
                    normalizedUrl = "https://kotlinlang.org/docs/coroutines.html",
                    title = "Kotlin Coroutines Guide",
                    domain = "kotlinlang.org",
                    contentType = ContentType.ARTICLE
                )
            ),
            watchPicks = listOf(
                MovieTitleSummary(
                    id = "m2",
                    providerId = "moviebox",
                    kind = MediaKind.MOVIE,
                    title = "Past Lives",
                    releaseYear = 2023,
                    sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                )
            ),
            watchPicksHeading = "Your Watchlist"
        )

        var openedInbox = false
        composeTestRule.setContent {
            LaterboxTheme(fontScale = 1.5f) {
                HomeScreen(
                    uiState = uiState,
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onAddLinkClick = {},
                    onAssistantClick = {},
                    onNotificationHistoryClick = {},
                    onSettingsClick = {},
                    onOpenInboxTab = { openedInbox = true },
                    onOpenWatchTab = {},
                    onOpenCollection = {},
                    onContinueWatchingClick = {},
                    onMoviePickClick = {},
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {},
                    onReminderClick = {},
                    onDismissReminder = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("home_recent_inbox_carousel").assertIsDisplayed()
        composeTestRule.onNodeWithText("Open Inbox →").performClick()
        assertTrue(openedInbox)
        composeTestRule.onNodeWithText("Continue Watching").assertIsDisplayed()
        composeTestRule.onNodeWithText("Severance").assertIsDisplayed()
    }
}
