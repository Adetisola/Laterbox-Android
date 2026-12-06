package com.laterbox.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.LocalLaterboxBottomChromePadding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LaterboxDesignSystemTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun dockedBottomBar_rendersFourDestinations_updatesSelection_andHidesWatchWhenDisabled() {
        var current by mutableStateOf(DockedNavDestination.HOME)
        var showWatch by mutableStateOf(true)

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                LaterboxDockedBottomBar(
                    currentDestination = current,
                    onDestinationSelected = { current = it },
                    downloadsBadgeCount = 3,
                    showWatchTab = showWatch
                )
            }
        }

        composeTestRule.onNodeWithText("Home").assertIsDisplayed()
        composeTestRule.onNodeWithText("Inbox").assertIsDisplayed()
        composeTestRule.onNodeWithText("Watch").assertIsDisplayed()
        composeTestRule.onNodeWithText("Collections").assertIsDisplayed()
        composeTestRule.onNodeWithText("3").assertIsDisplayed()

        composeTestRule.onNodeWithTag("docked_bottom_bar_watch").performClick()
        assertEquals(DockedNavDestination.WATCH, current)

        showWatch = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("docked_bottom_bar_watch").assertDoesNotExist()
        composeTestRule.onNodeWithText("Inbox").assertIsDisplayed()
    }

    @Test
    fun segmentedControl_handlesFontScalingAndSwitchesSelection() {
        var selected by mutableIntStateOf(0)

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = false, fontScale = 1.5f) {
                LaterboxSegmentedControl(
                    options = listOf("Discover", "Downloads", "Watchlist"),
                    selectedIndex = selected,
                    onOptionSelected = { selected = it },
                    testTagPrefix = "watch_seg"
                )
            }
        }

        composeTestRule.onNodeWithText("Discover").assertIsDisplayed()
        composeTestRule.onNodeWithText("Downloads").assertIsDisplayed()
        composeTestRule.onNodeWithText("Watchlist").assertIsDisplayed()

        composeTestRule.onNodeWithTag("watch_seg_1").performClick()
        assertEquals(1, selected)
        composeTestRule.onNodeWithTag("watch_seg_2").performClick()
        assertEquals(2, selected)
    }

    @Test
    fun primaryTopBar_andDistinctSaveVsNewCollectionActions_invokeCallbacks() {
        var savedClicks = 0
        var assistantClicks = 0
        var notificationClicks = 0
        var settingsClicks = 0
        var newCollectionClicks = 0

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                Column {
                    LaterboxPrimaryTopBar(
                        title = "Collections",
                        subtitle = "4 shelves",
                        onQuickSaveClick = { savedClicks++ },
                        onAssistantClick = { assistantClicks++ },
                        onNotificationsClick = { notificationClicks++ },
                        unreadNotificationsCount = 2,
                        onSettingsClick = { settingsClicks++ }
                    )
                    LaterboxNewCollectionButton(
                        onClick = { newCollectionClicks++ }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("top_bar_quick_save_button").performClick()
        composeTestRule.onNodeWithTag("top_bar_assistant_button").performClick()
        composeTestRule.onNodeWithTag("top_bar_notifications_button").performClick()
        composeTestRule.onNodeWithTag("top_bar_settings_button").performClick()
        composeTestRule.onNodeWithText("New collection").performClick()

        composeTestRule.onNodeWithContentDescription("Save link").assertExists()
        composeTestRule.onNodeWithContentDescription("Open Laterbox Assistant").assertExists()
        composeTestRule.onNodeWithContentDescription("Notifications, 2 unread").assertExists()
        composeTestRule.onNodeWithContentDescription("Account and settings").assertExists()

        assertEquals(1, savedClicks)
        assertEquals(1, assistantClicks)
        assertEquals(1, notificationClicks)
        assertEquals(1, settingsClicks)
        assertEquals(1, newCollectionClicks)
    }

    @Test
    fun emptyStateView_andBottomChromePaddingLocal_renderCleanly() {
        var primaryClicks = 0
        var secondaryClicks = 0
        var observedPadding = 0.dp

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 88.dp) {
                LaterboxTheme {
                    observedPadding = LaterboxTheme.bottomChromePadding
                    EmptyStateView(
                        title = "You're offline",
                        subtitle = "Your saved links and downloads are still available.",
                        variant = EmptyStateVariant.OFFLINE,
                        actionText = "Retry",
                        onActionClick = { primaryClicks++ },
                        secondaryActionText = "Open Downloads",
                        onSecondaryActionClick = { secondaryClicks++ }
                    )
                }
            }
        }

        assertEquals(88.dp, observedPadding)
        composeTestRule.onNodeWithText("You're offline").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        composeTestRule.onNodeWithText("Open Downloads").performClick()
        assertTrue(primaryClicks == 1 && secondaryClicks == 1)
    }
}
