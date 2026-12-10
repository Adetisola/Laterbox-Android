package com.laterbox.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.laterbox.app.ui.home.HomeQuickSaveStatus
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeUiState
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeAndInboxRefinementCheckpoint3Test {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeHeader_expandsAndCollapsesSearch_omitsAssistant_andRendersInlineQuickSaveBar() {
        var searchQuery by mutableStateOf("")
        var quickSaveUrl by mutableStateOf("")
        var quickSaveStatus by mutableStateOf(HomeQuickSaveStatus.IDLE)
        var quickSaveMessage by mutableStateOf<String?>(null)
        var submitCount = 0

        composeRule.setContent {
            LaterboxTheme {
                HomeScreen(
                    uiState = HomeUiState(
                        isLoading = false,
                        userName = "Ade",
                        searchQuery = searchQuery,
                        quickSaveUrl = quickSaveUrl,
                        quickSaveStatus = quickSaveStatus,
                        quickSaveMessage = quickSaveMessage
                    ),
                    onSearchQueryChange = { searchQuery = it },
                    onClearSearch = { searchQuery = "" },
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
                    onDismissReminder = {},
                    onQuickSaveUrlChange = { quickSaveUrl = it },
                    onQuickSaveSubmit = {
                        submitCount++
                        if (quickSaveUrl.contains("example.com")) {
                            quickSaveUrl = ""
                            quickSaveStatus = HomeQuickSaveStatus.SAVED
                            quickSaveMessage = "Saved to Inbox"
                        } else {
                            quickSaveStatus = HomeQuickSaveStatus.ERROR
                            quickSaveMessage = "Enter a valid link (e.g. https://example.com)."
                        }
                    }
                )
            }
        }

        // Assistant button removed from Home header; Search + Notifications present
        composeRule.onNodeWithContentDescription("Open Laterbox Assistant").assertDoesNotExist()
        composeRule.onNodeWithTag("home_header_search_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("home_search_input").assertDoesNotExist()

        // Tapping Search expands header search field; tapping again collapses it
        composeRule.onNodeWithTag("home_header_search_toggle").performClick()
        composeRule.onNodeWithTag("home_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("home_header_search_toggle").performClick()
        composeRule.onNodeWithTag("home_search_input").assertDoesNotExist()

        // Inline Quick Save Link field handles invalid URL (retaining text) and valid URL (clearing text)
        composeRule.onNodeWithTag("home_quick_save_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Paste a link to save…").assertIsDisplayed()
        composeRule.onNodeWithTag("home_quick_save_input").performTextInput("not-a-url")
        composeRule.onNodeWithTag("home_quick_save_submit").performClick()
        assertEquals(1, submitCount)
        assertEquals("not-a-url", quickSaveUrl)
        composeRule.onNodeWithText("Enter a valid link (e.g. https://example.com).").assertIsDisplayed()

        quickSaveUrl = "https://example.com/editorial"
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_quick_save_submit").performClick()
        assertEquals(2, submitCount)
        assertEquals("", quickSaveUrl)
        composeRule.onNodeWithText("Saved to Inbox").assertIsDisplayed()
    }

    @Test
    fun inboxHeader_replacesOldActionsWithSearchArchiveNotifications_removesScopeControl_andCombinesFiltersWithViewToggle() {
        var archiveOpens = 0
        var viewToggles = 0

        composeRule.setContent {
            LaterboxTheme {
                InboxScreen(
                    uiState = InboxUiState(
                        isLoading = false,
                        unreadInboxCount = 4
                    ),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onFilterContentType = {},
                    onFilterDateRange = {},
                    onOpenArchive = { archiveOpens++ },
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onAddLinkClick = {},
                    onSettingsClick = {},
                    onToggleViewMode = { viewToggles++ },
                    onRefresh = {},
                    onCompleteOnboarding = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {}
                )
            }
        }

        // Old actions & redundant scope segmented control removed
        composeRule.onNodeWithTag("inbox_scope_segmented_control").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Open Laterbox Assistant").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Settings").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Save link").assertDoesNotExist()

        // Header exposes Search, Archive, Notifications
        composeRule.onNodeWithTag("inbox_header_search_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("inbox_header_archive_button").assertIsDisplayed().performClick()
        assertEquals(1, archiveOpens)

        // Search + Date Filter are collapsed by default and expand together on Search tap
        composeRule.onNodeWithTag("inbox_search_input").assertDoesNotExist()
        composeRule.onNodeWithTag("inbox_header_search_toggle").performClick()
        composeRule.onNodeWithTag("inbox_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("inbox_date_filter_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("inbox_header_search_toggle").performClick()
        composeRule.onNodeWithTag("inbox_search_input").assertDoesNotExist()

        // Quick filters + View Mode toggle share the responsive row
        composeRule.onNodeWithTag("inbox_quick_filters_row").assertIsDisplayed()
        composeRule.onNodeWithText("Unread (4)").assertIsDisplayed()
        composeRule.onNodeWithTag("inbox_view_mode_toggle").assertIsDisplayed().performClick()
        assertEquals(1, viewToggles)
    }
}
