package com.laterbox.app.festive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.laterbox.app.ai.speech.ComposerSpeechUiState
import com.laterbox.app.ai.speech.SpeechStatus
import com.laterbox.app.data.local.entity.ChatMessageEntity
import com.laterbox.app.data.repository.ChatRole
import com.laterbox.app.movies.ui.MoviesWatchlistScreen
import com.laterbox.app.ui.chat.AttachedTitleReference
import com.laterbox.app.ui.chat.ChatUiState
import com.laterbox.app.ui.chat.FloatingAssistantHud
import com.laterbox.app.ui.components.FloatingChatComposer
import com.laterbox.app.ui.components.LaterboxExpandableHeaderSearchField
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeUiState
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxTabScope
import com.laterbox.app.ui.inbox.InboxUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34])
class FestivalSearchAndAssistantHudRefinementTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun inboxArchiveToggle_switchesBetweenInboxAndArchive_cleanlyOnRepeatedTaps() {
        var scope by mutableStateOf(InboxTabScope.ALL)

        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                InboxScreen(
                    uiState = InboxUiState(
                        links = emptyList(),
                        isLoading = false,
                        hasCompletedOnboarding = true,
                        activeTabScope = scope,
                    ),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onFilterContentType = {},
                    onFilterDateRange = {},
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onAddLinkClick = {},
                    onSettingsClick = {},
                    onToggleViewMode = {},
                    onRefresh = {},
                    onCompleteOnboarding = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {},
                    onMenuClick = {},
                    onSelectTabScope = { scope = it },
                    onOpenArchive = null,
                )
            }
        }

        // 1. Inbox -> Archive -> Inbox -> Archive -> Inbox rapidly
        repeat(2) {
            composeRule.onNodeWithTag("inbox_header_archive_button").performClick()
            composeRule.waitForIdle()
            assertEquals(InboxTabScope.ARCHIVE, scope)
            composeRule.onNodeWithContentDescription("Back to Inbox").assertIsDisplayed()

            composeRule.onNodeWithTag("inbox_header_archive_button").performClick()
            composeRule.waitForIdle()
            assertEquals(InboxTabScope.ALL, scope)
            composeRule.onNodeWithContentDescription("Archive").assertIsDisplayed()
        }
    }

    @Test
    fun inboxPullToRefreshIndicator_isPositionedBelowMeasuredFloatingHeader() {
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                InboxScreen(
                    uiState = InboxUiState(
                        links = emptyList(),
                        isLoading = false,
                        isRefreshing = true,
                        hasCompletedOnboarding = true,
                    ),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onFilterContentType = {},
                    onFilterDateRange = {},
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onAddLinkClick = {},
                    onSettingsClick = {},
                    onToggleViewMode = {},
                    onRefresh = {},
                    onCompleteOnboarding = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {},
                    onMenuClick = {},
                )
            }
        }

        composeRule.waitForIdle()
        val headerBounds = composeRule.onNodeWithTag("inbox_frosted_header").getUnclippedBoundsInRoot()
        val indicatorBounds = composeRule.onNodeWithTag("inbox_pull_to_refresh_indicator").getUnclippedBoundsInRoot()

        assertTrue(
            "Pull-to-refresh indicator top (${indicatorBounds.top}) must be at or below header bottom (${headerBounds.bottom})",
            indicatorBounds.top >= headerBounds.bottom - 2.dp
        )
    }

    @Test
    fun sharedExpandableSearch_reopensReliably_andClearButtonOnlyClearsWithoutCollapsing() {
        var expanded by mutableStateOf(false)
        var query by mutableStateOf("")

        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                LaterboxExpandableHeaderSearchField(
                    expanded = expanded,
                    query = query,
                    onQueryChange = { query = it },
                    onClearQuery = { query = "" },
                    placeholder = "Search downloads...",
                    containerTestTag = "shared_search_container",
                    inputTestTag = "shared_search_input",
                    clearButtonTestTag = "shared_search_clear",
                )
            }
        }

        // Open -> Close -> Reopen
        expanded = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shared_search_input").assertIsDisplayed()
        // X must be hidden when query is empty
        assertEquals(0, composeRule.onAllNodesWithTag("shared_search_clear").fetchSemanticsNodes().size)

        expanded = false
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("shared_search_input").fetchSemanticsNodes().size)

        expanded = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shared_search_input").assertIsDisplayed().performTextInput("Dune")
        composeRule.waitForIdle()
        assertEquals("Dune", query)

        // X appears when non-empty, clears query, and does NOT collapse the search field
        composeRule.onNodeWithTag("shared_search_clear").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals("", query)
        assertTrue("Clearing text must not collapse search", expanded)
        composeRule.onNodeWithTag("shared_search_input").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("shared_search_clear").fetchSemanticsNodes().size)
    }

    @Test
    fun homeAndWatchlistHeaderSearch_openCloseReopenReliably() {
        var homeQuery by mutableStateOf("")

        composeRule.setContent {
            LaterboxTheme(darkTheme = false) {
                HomeScreen(
                    uiState = HomeUiState(searchQuery = homeQuery),
                    onSearchQueryChange = { homeQuery = it },
                    onClearSearch = { homeQuery = "" },
                    onAddLinkClick = {},
                    onAssistantClick = {},
                    onNotificationHistoryClick = {},
                    onSettingsClick = {},
                    onOpenInboxTab = {},
                    onOpenWatchTab = {},
                    onOpenCollection = {},
                    onSeeAllCollections = {},
                    onContinueWatchingClick = {},
                    onMoviePickClick = {},
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {},
                    onReminderClick = {},
                    onDismissReminder = {},
                )
            }
        }

        // Open -> Close -> Reopen on Home
        composeRule.onNodeWithTag("home_header_search_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_search_input").assertIsDisplayed()

        composeRule.onNodeWithTag("home_header_search_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("home_search_input").fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("home_header_search_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_search_input").assertIsDisplayed()
    }

    @Test
    fun watchlistHeaderSearch_expandsInsideFrostedHeader_andReopensReliably() {
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                MoviesWatchlistScreen(
                    watchlist = emptyList(),
                    offlineMatches = emptyList(),
                    onBackClick = {},
                    onExploreClick = {},
                    onOpenDetail = { _, _ -> },
                    onToggleWatchlist = {},
                    showHeader = true,
                )
            }
        }

        composeRule.onNodeWithTag("watchlist_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("watchlist_search_input").assertIsDisplayed()

        composeRule.onNodeWithTag("watchlist_search_button").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("watchlist_search_input").fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("watchlist_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("watchlist_search_input").assertIsDisplayed()
    }

    @Test
    fun floatingAssistantHud_rendersSingleExpandingContainer_dictation_andExpandButton() {
        var micClicks = 0
        var expandClicks = 0
        var consentAccepted = false
        val messages = listOf(
            ChatMessageEntity(
                id = "m1",
                conversationId = "conv-1",
                role = ChatRole.USER.name,
                content = "Find sci-fi movies",
                status = "COMPLETE",
                createdAt = 1_000L,
            ),
            ChatMessageEntity(
                id = "m2",
                conversationId = "conv-1",
                role = ChatRole.ASSISTANT.name,
                content = "Here are top **sci-fi** picks for tonight.",
                status = "COMPLETE",
                createdAt = 2_000L,
            ),
        )

        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                FloatingAssistantHud(
                    visible = true,
                    uiState = ChatUiState(
                        activeConversationId = "conv-1",
                        messages = messages,
                        assistantEnabled = true,
                        aiDisclosureAccepted = true,
                    ),
                    onCollapse = {},
                    onOpenFullAssistant = { expandClicks++ },
                    onComposerTextChange = {},
                    onSendMessage = {},
                    onStopStreaming = {},
                    onMicClick = { micClicks++ },
                    speechState = ComposerSpeechUiState(status = SpeechStatus.IDLE),
                    showAudioConsent = true,
                    onAcceptAudioConsent = { consentAccepted = true },
                )
            }
        }

        // Unified composer container + conversation transcript + divider + expand button
        composeRule.onNodeWithTag("floating_chat_composer").assertIsDisplayed()
        composeRule.onNodeWithTag("floating_assistant_hud_reply_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("floating_assistant_hud_divider").assertIsDisplayed()
        composeRule.onNodeWithTag("floating_assistant_hud_expand_button").assertIsDisplayed().performClick()
        assertEquals(1, expandClicks)

        // Dictation mic button & audio consent card wired in HUD
        composeRule.onNodeWithTag("composer_mic_button").assertIsDisplayed().performClick()
        assertEquals(1, micClicks)
        composeRule.onNodeWithTag("audio_consent_accept").assertIsDisplayed().performClick()
        assertTrue(consentAccepted)
    }

    @Test
    fun floatingChatComposer_enablesSendWhenAttachmentsPresentWithBlankText() {
        var sendClicks = 0
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                FloatingChatComposer(
                    text = "",
                    onTextChange = {},
                    onSend = { sendClicks++ },
                    hasAttachments = true,
                )
            }
        }

        composeRule.onNodeWithTag("composer_send_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, sendClicks)
    }

    @Test
    fun christmasHat_compactAndStandardLockups_remainUpperLeftAfterAdjustment() {
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalFestiveExperienceState provides FestiveExperienceState(
                        isFestiveActive = true,
                        isSantaHatEnabled = true,
                    ),
                    LocalFestiveSurfaceActive provides true,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        FestiveLaterboxBrandMark(
                            markSize = 34.dp,
                            cornerRadius = 9.dp,
                        )
                    }
                }
            }
        }

        val markBounds = composeRule.onNodeWithTag("laterbox_brand_mark").getUnclippedBoundsInRoot()
        val hatBounds = composeRule.onNodeWithTag("festive_christmas_hat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val markCenterX = (markBounds.left + markBounds.right) / 2
        val hatCenterX = (hatBounds.left + hatBounds.right) / 2

        assertTrue(hatBounds.left <= markBounds.left)
        assertTrue(hatCenterX < markCenterX)
        assertTrue(hatBounds.top < markBounds.top)
    }
}
