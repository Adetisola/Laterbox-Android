package com.laterbox.app.ui.chat

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.ChatConversationEntity
import com.laterbox.app.data.local.entity.ChatMessageEntity
import com.laterbox.app.data.repository.ChatMessageStatus
import com.laterbox.app.data.repository.ChatRole
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantDockHudAndScreenCheckpoint4Test {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dockAssistantLip_tapExpandsAndCollapsesHud_longPressOpensFullAssistant_andHudReplySheetHandsOff() {
        var hudExpanded by mutableStateOf(false)
        var fullAssistantOpens = 0
        var composerText by mutableStateOf("")
        var sentCount = 0
        val messages = listOf(
            ChatMessageEntity(
                id = "m1",
                conversationId = "c1",
                role = ChatRole.USER.name,
                content = "What's on my Watchlist?",
                createdAt = 1_000L,
                status = ChatMessageStatus.COMPLETE.name
            ),
            ChatMessageEntity(
                id = "m2",
                conversationId = "c1",
                role = ChatRole.ASSISTANT.name,
                content = "You have 3 titles saved in your Watchlist.",
                createdAt = 1_500L,
                status = ChatMessageStatus.COMPLETE.name
            )
        )

        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                Column {
                    FloatingAssistantHud(
                        visible = hudExpanded,
                        uiState = ChatUiState(
                            activeConversationId = "c1",
                            activeConversationTitle = "Watchlist Check",
                            messages = messages,
                            composerText = composerText
                        ),
                        onCollapse = { hudExpanded = false },
                        onOpenFullAssistant = {
                            hudExpanded = false
                            fullAssistantOpens++
                        },
                        onComposerTextChange = { composerText = it },
                        onSendMessage = { sentCount++ },
                        onStopStreaming = {}
                    )
                    LaterboxDockedBottomBar(
                        currentDestination = DockedNavDestination.HOME,
                        onDestinationSelected = {},
                        showAssistantLip = true,
                        isAssistantHudExpanded = hudExpanded,
                        onAssistantLipTap = { hudExpanded = !hudExpanded },
                        onAssistantLipLongPress = {
                            hudExpanded = false
                            fullAssistantOpens++
                        }
                    )
                }
            }
        }

        // Protruding central lip is visible on the dock; HUD starts collapsed
        composeRule.onNodeWithTag("dock_assistant_lip").assertIsDisplayed()
        composeRule.onNodeWithTag("floating_assistant_hud").assertDoesNotExist()

        // Tap lip -> expands simplified HUD; lip moves up attached to composer (only 1 lip in tree)
        composeRule.onNodeWithTag("dock_assistant_lip").performClick()
        composeRule.onNodeWithTag("floating_assistant_hud").assertIsDisplayed()
        composeRule.onNodeWithTag("dock_assistant_lip").assertIsDisplayed()
        composeRule.onNodeWithTag("floating_assistant_hud_reply_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("You have 3 titles saved in your Watchlist.").assertIsDisplayed()

        // Removed header, Open Assistant button, and Close X must not appear
        composeRule.onNodeWithTag("floating_assistant_hud_open_full").assertDoesNotExist()
        composeRule.onNodeWithTag("floating_assistant_hud_close").assertDoesNotExist()
        composeRule.onNodeWithText("Laterbox Assistant").assertDoesNotExist()

        // Add (+) button is visible and functional in the dock HUD
        composeRule.onNodeWithContentDescription("Add link").assertIsDisplayed()

        // Tap compact expand button in HUD top strip -> hands off cleanly to full Assistant and collapses HUD
        // (reply list itself stays unintercepted so markdown links, selection, Copy, Retry, and Read-aloud work)
        composeRule.onNodeWithTag("floating_assistant_hud_expand_button").performClick()
        assertEquals(1, fullAssistantOpens)
        assertFalse(hudExpanded)

        // Long-press lip -> opens full Assistant directly
        composeRule.onNodeWithTag("dock_assistant_lip").performTouchInput { longClick() }
        assertEquals(2, fullAssistantOpens)
        assertFalse(hudExpanded)
    }

    @Test
    fun dedicatedChatScreen_rendersFrostedLogoHeader_slideInHistoryPanel_andRotatingStarterPrompts() {
        var seed by mutableIntStateOf(0)
        var searchQuery by mutableStateOf("")
        var settingsOpens = 0
        var selectedConvId: String? = null
        val convs = listOf(
            ChatConversationEntity(
                id = "conv_1",
                title = "Sci-Fi Recommendations",
                createdAt = 1_000L,
                updatedAt = 2_000L,
                lastMessagePreview = "Try Arrival or Dune"
            )
        )

        composeRule.setContent {
            LaterboxTheme {
                ChatScreen(
                    uiState = ChatUiState(
                        assistantEnabled = true,
                        aiDisclosureAccepted = true,
                        recentConversations = convs,
                        conversationSearchQuery = searchQuery,
                        conversationSearchResults = convs,
                        newChatRotationSeed = seed
                    ),
                    onMenuClick = null,
                    onNewChatClick = { seed++ },
                    onSelectConversation = { selectedConvId = it },
                    onConversationSearchQueryChange = { searchQuery = it },
                    onAcceptAiDisclosure = {},
                    onOpenAiSettings = { settingsOpens++ },
                    onComposerTextChange = {},
                    onSendMessage = {},
                    onStopStreaming = {},
                    onRetryMessage = {},
                    onQuickPromptClick = {},
                    onActionClick = {},
                    onConfirmMutatingAction = {},
                    onDismissMutatingAction = {},
                    onDismissNotice = {}
                )
            }
        }

        // Shared frosted header with logo left, New Chat + History right (no Back button)
        composeRule.onNodeWithTag("chat_header").assertIsDisplayed()
        composeRule.onNodeWithTag("laterbox_brand_lockup", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("chat_back_button").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_new_chat_button").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_history_panel_button").assertIsDisplayed()

        // Centred empty state & rotating prompt pool (rotates on genuinely new chat)
        composeRule.onNodeWithText("Ask Laterbox anything").assertIsDisplayed()
        val firstSet = selectStarterPromptsForSeed(0)
        val secondSet = selectStarterPromptsForSeed(1)
        assertEquals(5, firstSet.size)
        assertNotEquals(firstSet, secondSet)
        composeRule.onNodeWithText(firstSet.first()).assertIsDisplayed()

        composeRule.onNodeWithTag("chat_new_chat_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(secondSet.first()).assertIsDisplayed()

        // Open slide-in right-hand Conversation History panel
        composeRule.onNodeWithTag("chat_history_panel_button").performClick()
        composeRule.onNodeWithTag("chat_history_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_history_search_input").performTextInput("Sci-Fi")
        assertEquals("Sci-Fi", searchQuery)
        composeRule.onNodeWithTag("chat_history_item_conv_1").performClick()
        assertEquals("conv_1", selectedConvId)

        // Settings gear accessible inside History panel
        composeRule.onNodeWithTag("chat_history_panel_button").performClick()
        composeRule.onNodeWithTag("chat_history_settings_button").performClick()
        assertEquals(1, settingsOpens)
    }

    @Test
    fun chatDao_searchConversations_matchesBothPersistedTitleAndMessageContent() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val direct = Executor { it.run() }
        val db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(direct)
            .setTransactionExecutor(direct)
            .build()
        try {
            val dao = db.chatDao()
            dao.upsertConversation(
                ChatConversationEntity(
                    id = "c_title",
                    title = "Interstellar Notes",
                    createdAt = 100L,
                    updatedAt = 200L
                )
            )
            dao.upsertConversation(
                ChatConversationEntity(
                    id = "c_body",
                    title = "Weekend Plans",
                    createdAt = 100L,
                    updatedAt = 300L
                )
            )
            dao.upsertMessage(
                ChatMessageEntity(
                    id = "msg_body_1",
                    conversationId = "c_body",
                    role = ChatRole.USER.name,
                    content = "Can you download Severance episode 2?",
                    createdAt = 250L,
                    status = ChatMessageStatus.COMPLETE.name
                )
            )

            val byTitle = dao.searchConversations("Interstellar").first()
            assertEquals(listOf("c_title"), byTitle.map { it.id })

            val byBody = dao.searchConversations("Severance").first()
            assertEquals(listOf("c_body"), byBody.map { it.id })

            val none = dao.searchConversations("NonexistentQuery").first()
            assertTrue(none.isEmpty())
        } finally {
            db.close()
        }
    }
}
