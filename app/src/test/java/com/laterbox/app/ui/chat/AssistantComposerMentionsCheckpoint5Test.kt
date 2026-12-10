package com.laterbox.app.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class AssistantComposerMentionsCheckpoint5Test {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleLink(
        id: Long,
        title: String,
        domain: String = "example.com",
        createdAt: Long = 1_000L
    ) = SavedLink(
        id = id,
        originalUrl = "https://$domain/item-$id",
        normalizedUrl = "https://$domain/item-$id",
        domain = domain,
        title = title,
        description = null,
        contentType = ContentType.ARTICLE,
        isRead = false,
        isArchived = false,
        createdAt = createdAt,
        updatedAt = createdAt
    )

    @Test
    fun extractActiveAtMentionQuery_triggersImmediatelyOnAt_andIgnoresEmails() {
        val bareAt = extractActiveAtMentionQuery("@")
        assertNotNull(bareAt)
        assertEquals(0, bareAt!!.startIndex)
        assertEquals(1, bareAt.endIndex)
        assertEquals("", bareAt.query)

        val singleChar = extractActiveAtMentionQuery("@a")
        assertNotNull(singleChar)
        assertEquals("a", singleChar!!.query)

        assertNull(extractActiveAtMentionQuery("email me at user@example.com"))
        assertNull(extractActiveAtMentionQuery("@ "))

        val startMention = extractActiveAtMentionQuery("@du")
        assertNotNull(startMention)
        assertEquals(0, startMention!!.startIndex)
        assertEquals(3, startMention.endIndex)
        assertEquals("du", startMention.query)

        val midMention = extractActiveAtMentionQuery("Should I watch @seve")
        assertNotNull(midMention)
        assertEquals(15, midMention!!.startIndex)
        assertEquals("seve", midMention.query)
    }

    @Test
    fun rankMentionSuggestions_returnsRecentOnEmptyQuery_andRanksMatchesDeterministically() {
        val media = listOf(
            AttachedTitleReference("moviebox", "1", "Dune", "movie", null, 2021, recencyMs = 100L),
            AttachedTitleReference("moviebox", "2", "Dune: Part Two", "movie", null, 2024, recencyMs = 500L),
            AttachedTitleReference("moviebox", "3", "Beyond the Dune", "movie", null, 2020, recencyMs = 900L),
            AttachedTitleReference("moviebox", "4", "Sandunes Documentary", "movie", null, 2022, recencyMs = 800L)
        )
        val links = listOf(
            sampleLink(10L, "Dune Review Essay", "nytimes.com", createdAt = 200L)
        )

        // Immediate @ (empty query) returns recent links & media immediately
        val immediate = rankMentionSuggestions("", media, links)
        assertTrue(immediate.isNotEmpty())
        assertEquals("Dune Review Essay", immediate.first().primaryLabel)

        val ranked = rankMentionSuggestions("dune", media, links)
        assertEquals("Dune", ranked[0].primaryLabel)
        // Next tier: prefix matches sorted by recency (Dune: Part Two @500 > Dune Review Essay @200)
        assertEquals("Dune: Part Two", ranked[1].primaryLabel)
        assertEquals("Dune Review Essay", ranked[2].primaryLabel)
        // Word-boundary match before mid-word substring match
        assertEquals("Beyond the Dune", ranked[3].primaryLabel)
        assertEquals("Sandunes Documentary", ranked[4].primaryLabel)
    }

    @Test
    fun atomicInlineLinkMention_backspaceDeletesEntireTokenAndDropsAuthoritativeReference() {
        val link = InlineLinkMention(
            linkId = 42L,
            displayLabel = "Very Long Design Systems Architecture Guide For Mobile Apps",
            url = "https://laterbox.xyz/guide",
            domain = "laterbox.xyz"
        )
        // Long title ellipsises cleanly
        assertTrue(link.ellipsizedLabel.endsWith("…"))
        assertTrue(link.ellipsizedLabel.length <= 28)

        val composed = "Summarise ${link.inlineToken}"
        // Simulate single Backspace at the end of the inline token
        val afterOneBackspace = composed.dropLast(1)
        val reconciled = reconcileAtomicInlineLinkMentions(
            oldText = composed,
            newText = afterOneBackspace,
            currentMentions = listOf(link)
        )
        assertEquals("Summarise ", reconciled.text)
        assertTrue("Deleted attachment must be removed from authoritative list", reconciled.mentions.isEmpty())

        // Selecting a link token does not re-trigger @ popover
        assertNull(extractActiveAtMentionQuery(composed))

        // Display stripping leaves natural user wording without serialized markers
        assertEquals("Summarise", stripInlineLinkTokensForDisplay(composed, listOf(link)))
        assertEquals(
            "Summarise this link",
            stripTransportMetadataForDisplay("Summarise this link\n\n[Referenced Saved Links]\n- link_id=42")
        )
    }

    @Test
    fun buildStructuredComposerReferencesBlock_includesStableIdsAndUrls() {
        val block = buildStructuredComposerReferencesBlock(
            attachedTitles = listOf(
                AttachedTitleReference("moviebox", "tt999", "Arrival", "movie", "https://img/p.jpg", 2016)
            ),
            linkMentions = listOf(
                InlineLinkMention(42L, "Design Systems Guide", "https://laterbox.xyz/guide", "laterbox.xyz")
            )
        )
        assertTrue(block.contains("[Attached Titles]"))
        assertTrue(block.contains("provider=\"moviebox\", title_id=\"tt999\""))
        assertTrue(block.contains("[Referenced Saved Links]"))
        assertTrue(block.contains("link_id=42"))
        assertTrue(block.contains("https://laterbox.xyz/guide"))
    }

    @Test
    fun chatScreen_supportsAddPopoverLinkAndMediaPickers_titleAttachmentChips_andMentionPopup() {
        val sampleMedia = AttachedTitleReference("moviebox", "m_42", "Arrival", "movie", null, 2016)
        val savedLink = sampleLink(7L, "Kotlin Coroutines Deep Dive", "kotlinlang.org")

        var attachedTitles by mutableStateOf(listOf(sampleMedia))
        var mentionSuggestions by mutableStateOf<List<MentionSuggestion>>(
            listOf(MentionSuggestion.LinkSuggestion(savedLink))
        )
        var pickedLinkId: Long? = null
        var selectedMentionKey: String? = null

        composeRule.setContent {
            LaterboxTheme {
                ChatScreen(
                    uiState = ChatUiState(
                        assistantEnabled = true,
                        aiDisclosureAccepted = true,
                        attachedTitles = attachedTitles,
                        mentionSuggestions = mentionSuggestions,
                        pickerLinks = listOf(savedLink),
                        pickerMedia = listOf(sampleMedia)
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
                    onActionClick = {},
                    onConfirmMutatingAction = {},
                    onDismissMutatingAction = {},
                    onDismissNotice = {},
                    onAttachTitle = { attachedTitles = (attachedTitles + it).distinctBy { r -> r.compositeKey } },
                    onRemoveAttachedTitle = { key -> attachedTitles = attachedTitles.filterNot { it.compositeKey == key } },
                    onInsertLinkMention = { pickedLinkId = it.id },
                    onSelectMentionSuggestion = {
                        selectedMentionKey = it.stableKey
                        mentionSuggestions = emptyList()
                    }
                )
            }
        }

        // Structured title attachment chip renders inside composer and can be removed
        composeRule.onNodeWithTag("composer_attached_title_m_42").assertIsDisplayed()
        composeRule.onNodeWithTag("composer_remove_title_m_42").performClick()
        assertTrue(attachedTitles.isEmpty())

        // @ mention popup renders and selects item
        composeRule.onNodeWithTag("assistant_mention_popup").assertIsDisplayed()
        composeRule.onNodeWithTag("mention_option_link:7").performClick()
        assertEquals("link:7", selectedMentionKey)

        // Plus button opens compact Add popover -> Add Link picker -> selects link
        composeRule.onNodeWithTag("composer_add_link_button").performClick()
        composeRule.onNodeWithTag("assistant_add_link_option").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("assistant_link_picker_item_7").assertIsDisplayed().performClick()
        assertEquals(7L, pickedLinkId)

        // Plus button -> Add Movie or Series picker -> attaches title chip
        composeRule.onNodeWithTag("composer_add_link_button").performClick()
        composeRule.onNodeWithTag("assistant_add_media_option").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("assistant_media_picker_item_m_42").assertIsDisplayed().performClick()
        assertEquals(1, attachedTitles.size)
        assertEquals("m_42", attachedTitles.first().titleId)
    }
}
