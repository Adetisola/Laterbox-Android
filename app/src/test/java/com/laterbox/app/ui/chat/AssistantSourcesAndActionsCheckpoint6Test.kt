package com.laterbox.app.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.laterbox.app.ai.AssistantActionHandler
import com.laterbox.app.ai.AssistantResponseSource
import com.laterbox.app.ai.ChatAction
import com.laterbox.app.data.local.entity.ChatMessageEntity
import com.laterbox.app.data.repository.ChatMessageStatus
import com.laterbox.app.data.repository.ChatRole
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
class AssistantSourcesAndActionsCheckpoint6Test {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun assistantMessage_rendersProvenanceVerifiedTitleAndLinkSources_andNavigatesOnTap() {
        var clickedAction: ChatAction? = null
        var clickedUrl: String? = null
        val assistantMsg = ChatMessageEntity(
            id = "msg_src_1",
            conversationId = "conv_1",
            role = ChatRole.ASSISTANT.name,
            content = "Arrival (2016) is available to watch, and here is the official review.",
            createdAt = 2_000L,
            status = ChatMessageStatus.COMPLETE.name
        )
        val plainMsg = ChatMessageEntity(
            id = "msg_plain_2",
            conversationId = "conv_1",
            role = ChatRole.ASSISTANT.name,
            content = "Hello! How can I help you today?",
            createdAt = 3_000L,
            status = ChatMessageStatus.COMPLETE.name
        )
        val sources = listOf(
            AssistantResponseSource(
                kind = "title",
                title = "Arrival",
                providerId = "moviebox",
                titleId = "mb_arrival",
                year = "2016",
                mediaKind = "movie",
                posterUrl = "https://img.example.com/arrival.jpg"
            ),
            AssistantResponseSource(
                kind = "link",
                title = "Arrival Review",
                url = "https://example.com/arrival-review",
                domain = "example.com"
            )
        )

        composeRule.setContent {
            LaterboxTheme {
                ChatScreen(
                    uiState = ChatUiState(
                        assistantEnabled = true,
                        aiDisclosureAccepted = true,
                        activeConversationId = "conv_1",
                        messages = listOf(assistantMsg, plainMsg),
                        messageSourcesById = mapOf("msg_src_1" to sources)
                    ),
                    onMenuClick = null,
                    onNewChatClick = {},
                    onAcceptAiDisclosure = {},
                    onOpenAiSettings = {},
                    onComposerTextChange = {},
                    onSendMessage = {},
                    onStopStreaming = {},
                    onRetryMessage = {},
                    onQuickPromptClick = {},
                    onActionClick = { clickedAction = it },
                    onMarkdownLinkClick = { clickedUrl = it },
                    onConfirmMutatingAction = {},
                    onDismissMutatingAction = {},
                    onDismissNotice = {}
                )
            }
        }

        // Message with genuine consulted sources renders compact Sources section
        composeRule.onNodeWithTag("chat_sources_section_msg_src_1").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_source_card_title:moviebox:mb_arrival").assertIsDisplayed().performClick()
        assertTrue(clickedAction is ChatAction.OpenMovieDetail)
        val detailAction = clickedAction as ChatAction.OpenMovieDetail
        assertEquals("moviebox", detailAction.providerId)
        assertEquals("mb_arrival", detailAction.titleId)

        composeRule.onNodeWithTag("chat_source_card_link:https://example.com/arrival-review").assertIsDisplayed().performClick()
        assertEquals("https://example.com/arrival-review", clickedUrl)

        // Message without consulted sources completely omits Sources section
        composeRule.onNodeWithTag("chat_sources_section_msg_plain_2").assertDoesNotExist()
    }

    @Test
    fun actionParser_distinguishesOpenDetail_PlayEpisode_andWatchlistIntentsCleanly() {
        val openResp = AssistantActionHandler.parseModelResponse(
            """
            Opening details for Arrival.
            [ACTIONS]
            [{"type":"OPEN_MOVIE_DETAIL","providerId":"moviebox","titleId":"mb_arrival","title":"Arrival"}]
            [/ACTIONS]
            """.trimIndent()
        )
        assertEquals(1, openResp.actions.size)
        assertTrue(openResp.actions.first() is ChatAction.OpenMovieDetail)

        val playResp = AssistantActionHandler.parseModelResponse(
            """
            Starting Severance S1 E2.
            [ACTIONS]
            [{"type":"OPEN_MOVIE_PLAYER","providerId":"moviebox","titleId":"mb_sev","seasonNumber":1,"episodeNumber":2,"title":"Severance"}]
            [/ACTIONS]
            """.trimIndent()
        )
        assertEquals(1, playResp.actions.size)
        val play = playResp.actions.first() as ChatAction.OpenMoviePlayer
        assertEquals(1, play.seasonNumber)
        assertEquals(2, play.episodeNumber)

        val watchlistResp = AssistantActionHandler.parseModelResponse(
            """
            Ready to add Arrival to your Watchlist.
            [ACTIONS]
            [{"type":"TOGGLE_MOVIE_WATCHLIST","providerId":"moviebox","titleId":"mb_arrival","add":true,"title":"Arrival"}]
            [/ACTIONS]
            """.trimIndent()
        )
        assertEquals(1, watchlistResp.actions.size)
        assertTrue(watchlistResp.actions.first() is ChatAction.ToggleMovieWatchlist)
    }
}
