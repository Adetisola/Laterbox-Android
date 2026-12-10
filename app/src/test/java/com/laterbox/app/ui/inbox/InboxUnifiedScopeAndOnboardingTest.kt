package com.laterbox.app.ui.inbox

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.laterbox.app.ui.onboarding.OnboardingSheet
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
class InboxUnifiedScopeAndOnboardingTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun inboxScreen_displaysUnreadAllArchiveSegmentedControl_andSwitchesScope() {
        var selectedScope: InboxTabScope? = null

        composeTestRule.setContent {
            LaterboxTheme {
                InboxScreen(
                    uiState = InboxUiState(
                        links = emptyList(),
                        isLoading = false,
                        activeTabScope = InboxTabScope.ARCHIVE,
                        unreadInboxCount = 3,
                        archivedLinksCount = 0
                    ),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onFilterContentType = {},
                    onFilterDateRange = {},
                    onSelectTabScope = { selectedScope = it },
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onAddLinkClick = {},
                    onSettingsClick = {},
                    onToggleViewMode = {},
                    onRefresh = {},
                    onCompleteOnboarding = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("inbox_brand_lockup", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("inbox_scope_segmented_control").assertDoesNotExist()
        composeTestRule.onNodeWithTag("inbox_quick_filters_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inbox_header_archive_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Nothing archived yet").assertIsDisplayed()

        composeTestRule.onNodeWithText("Show Inbox").performClick()
        assertEquals(InboxTabScope.ALL, selectedScope)
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Test
    fun onboardingSheet_rendersSingleStepActionFirstWelcomeAndStarterGuideOption() {
        var completedSeed: Boolean? = null

        composeTestRule.setContent {
            LaterboxTheme {
                OnboardingSheet(
                    onDismiss = {},
                    onCompleteOnboardingWithOptions = { seed, _ ->
                        completedSeed = seed
                    }
                )
            }
        }

        composeTestRule.onNodeWithTag("onboarding_welcome_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Start exploring").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onboarding_starter_guide_cta").performClick()
        assertTrue(completedSeed == true)
    }
}
