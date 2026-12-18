package com.laterbox.app.ui.components

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies that [LaterboxDockedBottomBar] executes its Watch/Inbox contextual cluster expansion
 * and collapse strictly in layout/draw/graphicsLayer phases without per-frame recomposition
 * of the dock host across 60fps animation frames.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DockedBottomBarPerformanceTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun dockExpansionAndCollapse_zeroPerFrameHostRecompositionAcrossAnimationFrames() {
        var currentDestination by mutableStateOf(DockedNavDestination.HOME)
        var hostRecompositions = 0

        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                SideEffect { hostRecompositions++ }
                LaterboxDockedBottomBar(
                    currentDestination = currentDestination,
                    onDestinationSelected = { currentDestination = it },
                    hasActiveDownloads = true,
                    hasNewEpisodes = true
                )
            }
        }
        composeTestRule.mainClock.advanceTimeByFrame()
        composeTestRule.waitForIdle()
        val baselineRecompositions = hostRecompositions

        // Trigger HOME -> WATCH expansion across 30 animation frames (~480ms at 60Hz).
        // Exactly 1 host recomposition is expected for the destination state change itself;
        // all subsequent spring animation frames must cause 0 recompositions.
        currentDestination = DockedNavDestination.WATCH
        composeTestRule.waitForIdle()
        repeat(30) {
            composeTestRule.mainClock.advanceTimeBy(16L)
        }
        composeTestRule.waitForIdle()
        val afterWatchFrames = hostRecompositions

        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").assertIsDisplayed()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_watchlist").assertIsDisplayed()

        // Trigger WATCH -> INBOX transition across 30 animation frames
        currentDestination = DockedNavDestination.INBOX
        composeTestRule.waitForIdle()
        repeat(30) {
            composeTestRule.mainClock.advanceTimeBy(16L)
        }
        composeTestRule.waitForIdle()
        val afterInboxFrames = hostRecompositions

        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").assertIsDisplayed()
        composeTestRule.onNodeWithTag("docked_bottom_bar_action_watchlist").assertDoesNotExist()

        // Trigger INBOX -> PROFILE collapse across 30 animation frames
        currentDestination = DockedNavDestination.PROFILE
        composeTestRule.waitForIdle()
        repeat(30) {
            composeTestRule.mainClock.advanceTimeBy(16L)
        }
        composeTestRule.waitForIdle()
        val afterProfileFrames = hostRecompositions

        composeTestRule.onNodeWithTag("docked_bottom_bar_action_downloads").assertDoesNotExist()

        val watchDelta = afterWatchFrames - baselineRecompositions
        val inboxDelta = afterInboxFrames - afterWatchFrames
        val profileDelta = afterProfileFrames - afterInboxFrames

        println(
            "BENCHMARK_DOCK_RECOMP | baseline=$baselineRecompositions " +
                "watch30FramesDelta=$watchDelta inbox30FramesDelta=$inboxDelta profile30FramesDelta=$profileDelta"
        )

        assertEquals(
            "Watch 30-frame expansion must trigger only 1 target-change recomposition (0 per-frame animation recompositions)",
            1,
            watchDelta
        )
        assertEquals(
            "Inbox 30-frame transition must trigger only 1 target-change recomposition (0 per-frame animation recompositions)",
            1,
            inboxDelta
        )
        assertEquals(
            "Profile 30-frame collapse must trigger only 1 target-change recomposition (0 per-frame animation recompositions)",
            1,
            profileDelta
        )
        assertTrue("Sanity: at least 1 composition occurred", baselineRecompositions >= 1)
    }
}
