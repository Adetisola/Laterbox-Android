package com.laterbox.app.movies

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.playback.LaterboxPipLifecycleTracker
import com.laterbox.app.movies.playback.LaterboxPlaybackBridge
import com.laterbox.app.movies.playback.PipStopAction
import com.laterbox.app.movies.playback.PlaybackSessionTarget
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.ui.components.DockedContextualAction
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxBrandedTopBar
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class StabilisationRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleEpisodeHistory(
        episodeNumber: Int,
        lastWatchedAt: Long,
        title: String = "Silo"
    ): WatchHistoryItem = WatchHistoryItem(
        compositeId = "moviebox:series_99",
        providerId = "moviebox",
        titleId = "series_99",
        canonicalId = "tmdb:tv:99",
        kind = MediaKind.TV_SERIES,
        title = title,
        posterUrl = null,
        backdropUrl = null,
        seasonNumber = 1,
        episodeNumber = episodeNumber,
        episodeLabel = "S1 · E$episodeNumber",
        positionMs = 420_000L,
        durationMs = 2_400_000L,
        isCompleted = false,
        lastWatchedAt = lastWatchedAt
    )

    @Test
    fun homeScreen_multipleEpisodesOfSameSeriesInContinueWatching_neverCrashesAndDeduplicatesToMostRecent() {
        val ep2Recent = sampleEpisodeHistory(episodeNumber = 2, lastWatchedAt = 2_000L)
        val ep1Older = sampleEpisodeHistory(episodeNumber = 1, lastWatchedAt = 1_000L)

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                HomeScreen(
                    uiState = HomeUiState(
                        isLoading = false,
                        hasCompletedOnboarding = true,
                        continueWatching = listOf(ep2Recent, ep1Older)
                    ),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onAddLinkClick = {},
                    onAssistantClick = {},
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
                    onDismissReminder = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("shared_continue_watching_section").assertIsDisplayed()
        // Only ONE deduplicated card for moviebox:series_99 (the most recent episode S1 · E2)
        val cards = composeTestRule.onAllNodesWithTag("continue_watching_moviebox:series_99")
        assertEquals(1, cards.fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText("S1 · E2").assertIsDisplayed()
    }

    @Test
    fun continueWatching_homeAndWatchRenderIdenticalSharedComponentAndActions() {
        val entry = sampleEpisodeHistory(episodeNumber = 3, lastWatchedAt = 3_000L, title = "Severance")
        var restartCalls = 0
        var removeCalls = 0
        var markWatchedCalls = 0

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = false) {
                HomeScreen(
                    uiState = HomeUiState(
                        isLoading = false,
                        hasCompletedOnboarding = true,
                        continueWatching = listOf(entry)
                    ),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onAddLinkClick = {},
                    onAssistantClick = {},
                    onNotificationHistoryClick = {},
                    onSettingsClick = {},
                    onOpenInboxTab = {},
                    onOpenWatchTab = {},
                    onOpenCollection = {},
                    onContinueWatchingClick = {},
                    onRestartContinueWatching = { restartCalls++ },
                    onMarkContinueWatchingWatched = { markWatchedCalls++ },
                    onRemoveContinueWatching = { removeCalls++ },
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

        composeTestRule.onNodeWithTag("shared_continue_watching_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("continue_watching_moviebox:series_99").assertIsDisplayed()
        composeTestRule.onNodeWithTag("continue_watching_actions_series_99", useUnmergedTree = true).performClick()
        composeTestRule.onNodeWithText("Restart from Beginning").assertIsDisplayed().performClick()
        assertEquals(1, restartCalls)

        composeTestRule.onNodeWithTag("continue_watching_actions_series_99", useUnmergedTree = true).performClick()
        composeTestRule.onNodeWithText("Mark as watched").assertIsDisplayed().performClick()
        assertEquals(1, markWatchedCalls)

        composeTestRule.onNodeWithTag("continue_watching_actions_series_99", useUnmergedTree = true).performClick()
        composeTestRule.onNodeWithText("Remove from Continue Watching").assertIsDisplayed().performClick()
        assertEquals(1, removeCalls)
    }

    @Test
    fun watchDiscover_rendersSameSharedContinueWatchingComponent() {
        val entry = sampleEpisodeHistory(episodeNumber = 4, lastWatchedAt = 4_000L, title = "Andor")

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                MoviesScreen(
                    uiState = MoviesHomeUiState(
                        isLoading = false,
                        isContinueWatchingLoading = false,
                        continueWatching = listOf(entry)
                    ),
                    onRefresh = {},
                    onOpenCatalogue = { _, _ -> },
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleWatchlist = {},
                    onToggleSampleFixtures = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("shared_continue_watching_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("continue_watching_moviebox:series_99").assertIsDisplayed()
    }

    @Test
    fun pipMediaReplacement_incrementsSessionGenerationAndBlocksStaleStopAndDetach() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tracker = LaterboxPipLifecycleTracker()

        // 1. Movie A starts and enters PiP
        val movieA = PlaybackSessionTarget.MovieStream("moviebox", "movie_a")
        val genA = LaterboxPlaybackBridge.beginPlaybackSession(movieA)
        tracker.onStarted()
        tracker.onResumed(currentlyInPip = false)
        tracker.onPipModeChanged(nowInPip = true)
        LaterboxPlaybackBridge.setInPictureInPicture(true)
        assertEquals(movieA, LaterboxPlaybackBridge.activeTarget)

        // 2. While Movie A is in PiP, user opens Movie B -> single owner replaces in-place
        val movieB = PlaybackSessionTarget.MovieStream("moviebox", "movie_b")
        tracker.onMediaReplaced()
        val genB = LaterboxPlaybackBridge.prepareMediaReplacement(movieB)
        assertTrue("Replacement must advance generation token", genB > genA)
        assertEquals(movieB, LaterboxPlaybackBridge.activeTarget)
        assertFalse(LaterboxPlaybackBridge.isInPictureInPicture)

        // 3. Expanding from PiP emits onPipModeChanged(false) -> MUST NOT stop Movie B
        val pipAction = tracker.evaluateOnPipModeChanged(
            nowInPip = false,
            isChangingConfigurations = false,
            isRetainedForMiniPlayer = false
        )
        assertEquals(PipStopAction.NONE, pipAction)

        // 4. Stale stopAndDetach from Movie A's generation MUST be ignored
        val staleStopped = LaterboxPlaybackBridge.stopAndDetachIfGenerationMatches(context, genA)
        assertFalse("Stale generation must not tear down replacement playback", staleStopped)
        assertEquals(movieB, LaterboxPlaybackBridge.activeTarget)

        // 5. Downloaded A -> PiP -> Episode B also preserves single owner
        val localA = PlaybackSessionTarget.LocalVideo("asset_42")
        val genLocal = LaterboxPlaybackBridge.prepareMediaReplacement(localA)
        assertEquals(localA, LaterboxPlaybackBridge.activeTarget)
        val epB = PlaybackSessionTarget.MovieStream("moviebox", "series_7", seasonNumber = 2, episodeNumber = 5)
        val genEpB = LaterboxPlaybackBridge.prepareMediaReplacement(epB)
        assertEquals(epB, LaterboxPlaybackBridge.activeTarget)
        assertFalse(LaterboxPlaybackBridge.stopAndDetachIfGenerationMatches(context, genLocal))

        // 6. Active owner closing playback cleans up properly
        assertTrue(LaterboxPlaybackBridge.stopAndDetachIfGenerationMatches(context, genEpB))
        assertEquals(null, LaterboxPlaybackBridge.activeTarget)
    }

    @Test
    fun brandedTopBar_rendersOfficialBrandMarkAndWordmark() {
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                LaterboxBrandedTopBar(translucent = true)
            }
        }

        composeTestRule.onNodeWithTag("laterbox_branded_top_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("laterbox_brand_mark").assertIsDisplayed()
        composeTestRule.onNodeWithText("Laterbox").assertIsDisplayed()
    }

    @Test
    fun dockedBottomBar_rapidWatchInboxHomeSwitching_completesCleanlyWithoutCrash() {
        var current by mutableStateOf(DockedNavDestination.HOME)
        var contextual by mutableStateOf<DockedContextualAction?>(null)

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                LaterboxDockedBottomBar(
                    currentDestination = current,
                    activeContextualAction = contextual,
                    hasActiveDownloads = true,
                    onDestinationSelected = {
                        current = it
                        contextual = null
                    },
                    onContextualActionSelected = { contextual = it }
                )
            }
        }

        composeTestRule.onNodeWithTag("laterbox_docked_bottom_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").assertDoesNotExist()

        // Rapidly switch Watch -> Inbox -> Profile -> Watch
        composeTestRule.runOnIdle { current = DockedNavDestination.WATCH }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").assertIsDisplayed()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_watchlist").assertIsDisplayed()

        composeTestRule.runOnIdle { current = DockedNavDestination.INBOX }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").assertIsDisplayed()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_watchlist").assertDoesNotExist()

        composeTestRule.runOnIdle { current = DockedNavDestination.HOME }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").assertDoesNotExist()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_watchlist").assertDoesNotExist()
    }
}
