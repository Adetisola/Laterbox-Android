package com.laterbox.app.festive

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import com.laterbox.app.MainActivity
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityColdStartReproTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @After
    fun tearDown() {
        FestiveSimulationController.clear()
    }

    @Test
    fun coldLaunch_reachesHome_completesBrandIntro_andSurvivesLifecycleBackgroundForeground_withFestiveDisabled() {
        composeTestRule.waitForIdle()
        // Advance past the 2.2s cold-start brand intro on Home
        composeTestRule.mainClock.advanceTimeBy(3_000L)
        composeTestRule.waitForIdle()

        // Background & foreground transition
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeTestRule.waitForIdle()
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeTestRule.waitForIdle()
    }

    @Test
    fun coldLaunch_andActivityRecreation_withActiveChristmasNewYearAndSnowMatrix() {
        val zone = ZoneId.of("UTC")
        val dec25 = ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, zone).toInstant()
        FestiveSimulationController.applyOverride(
            FestiveDebugOverride(
                label = "Test Christmas Overlap 100% Snow",
                configOverride = RemoteFestiveExperienceConfig(
                    enabled = true,
                    winterAtmosphere = RemoteWinterAtmosphereConfig(
                        enabled = true,
                        snowEnabled = true,
                        snowIntensity = 100,
                        frostedHeaderEnabled = true,
                        frostedDockEnabled = true,
                    ),
                    christmas = RemoteChristmasCampaignConfig(
                        enabled = true,
                        visualEffectsEnabled = true,
                        santaHatEnabled = true,
                        greetingEnabled = true,
                        modal = RemoteChristmasModalConfig(enabled = true),
                    ),
                    newYear = RemoteNewYearCampaignConfig(
                        enabled = true,
                        countdown = RemoteNewYearCountdownConfig(enabled = true, leadDays = 7),
                        celebration = RemoteNewYearCelebrationConfig(enabled = true),
                    ),
                ),
                simulatedBaseInstant = dec25,
                simulatedZoneId = zone,
            )
        )
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(3_000L)
        composeTestRule.waitForIdle()

        // Dismiss Christmas modal if displayed
        val christmasDismissNodes = composeTestRule.onAllNodesWithTag("festive_christmas_modal_dismiss")
            .fetchSemanticsNodes()
        if (christmasDismissNodes.isNotEmpty()) {
            composeTestRule.onNodeWithTag("festive_christmas_modal_dismiss").performClick()
            composeTestRule.waitForIdle()
        }

        // Switch simulation to Jan 1 midnight celebration and dismiss
        val jan1 = ZonedDateTime.of(2027, 1, 1, 0, 0, 5, 0, zone).toInstant()
        FestiveSimulationController.applyOverride(
            FestiveDebugOverride(
                label = "Test New Year Celebration",
                configOverride = RemoteFestiveExperienceConfig(
                    enabled = true,
                    winterAtmosphere = RemoteWinterAtmosphereConfig(
                        enabled = true,
                        snowEnabled = false,
                        snowIntensity = 0,
                        frostedHeaderEnabled = true,
                        frostedDockEnabled = true,
                    ),
                    christmas = RemoteChristmasCampaignConfig(enabled = false),
                    newYear = RemoteNewYearCampaignConfig(
                        enabled = true,
                        countdown = RemoteNewYearCountdownConfig(enabled = true),
                        celebration = RemoteNewYearCelebrationConfig(
                            enabled = true,
                            fireworksEnabled = true,
                            fireworksIntensity = 65,
                        ),
                    ),
                ),
                simulatedBaseInstant = jan1,
                simulatedZoneId = zone,
            )
        )
        composeTestRule.waitForIdle()
        val nyDismissNodes = composeTestRule.onAllNodesWithTag("festive_new_year_dismiss_button")
            .fetchSemanticsNodes()
        if (nyDismissNodes.isNotEmpty()) {
            composeTestRule.onNodeWithTag("festive_new_year_dismiss_button").performClick()
            composeTestRule.waitForIdle()
        }

        // Clear override and verify activity recreation succeeds cleanly
        FestiveSimulationController.clear()
        composeTestRule.waitForIdle()
        composeTestRule.activityRule.scenario.recreate()
        composeTestRule.waitForIdle()
    }
}
