package com.laterbox.app.ui.collections

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.laterbox.app.ai.AssistantContextKind
import com.laterbox.app.ai.AssistantContextPayload
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.ui.chat.ChatScreen
import com.laterbox.app.ui.chat.ChatUiState
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.LocalLaterboxBottomChromePadding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CollectionsWorkspaceAndAssistantTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private fun maybeSaveVisual(name: String) {
        if (System.getProperty("laterbox.captureVisuals") != "true") return
        val outDir = File("/home/antigravity/.gemini/jetski/brain/v1/default/jetski_remote_agents_3p_devbox/4e556fd7-5b95-4027-bf0b-11f52a4223dc/scratch/visual_e")
        outDir.mkdirs()
        composeTestRule.waitForIdle()
        val view = composeTestRule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        FileOutputStream(File(outDir, "$name.png")).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
    }

    @Test
    @Config(sdk = [31], qualifiers = "w360dp-h800dp-xhdpi")
    fun collectionsScreen_supportsGridListToggle_andDistinctQuickSaveVsNewCollectionActions() {
        var viewMode by mutableStateOf(CollectionsViewMode.GRID)
        var saveClicks = 0
        var newCollectionClicks = 0
        val shelves = listOf(
            CollectionWithCount(Collection(id = 1L, name = "Android Architecture", createdAt = 1L), itemCount = 6),
            CollectionWithCount(Collection(id = 2L, name = "Weekend Watch", createdAt = 2L), itemCount = 3)
        )

        composeTestRule.setContent {
            LaterboxTheme(fontScale = 1.3f) {
                CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 84.dp) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f)) {
                            CollectionsScreen(
                                uiState = CollectionsUiState(
                                    collections = shelves,
                                    isLoading = false,
                                    viewMode = viewMode
                                ),
                                onCollectionClick = {},
                                onOpenCreateDialog = { newCollectionClicks++ },
                                onCloseCreateDialog = {},
                                onCreateCollection = {},
                                onOpenRenameDialog = {},
                                onCloseRenameDialog = {},
                                onRenameCollection = { _, _ -> },
                                onOpenDeleteDialog = {},
                                onCloseDeleteDialog = {},
                                onDeleteCollection = {},
                                onAddLinkClick = { saveClicks++ },
                                onAssistantClick = {},
                                onNotificationsClick = {},
                                unreadNotificationsCount = 1,
                                onToggleViewMode = {
                                    viewMode = if (viewMode == CollectionsViewMode.GRID) {
                                        CollectionsViewMode.LIST
                                    } else {
                                        CollectionsViewMode.GRID
                                    }
                                }
                            )
                        }
                        LaterboxDockedBottomBar(
                            currentDestination = DockedNavDestination.COLLECTIONS,
                            onDestinationSelected = {}
                        )
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("collections_grid").assertIsDisplayed()
        maybeSaveVisual("collections_grid_a02s")

        composeTestRule.onNodeWithTag("top_bar_quick_save_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, saveClicks)
        assertEquals(0, newCollectionClicks)

        composeTestRule.onNodeWithTag("collections_new_collection_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, newCollectionClicks)
        assertEquals(1, saveClicks)

        composeTestRule.onNodeWithTag("collections_view_mode_toggle")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(CollectionsViewMode.LIST, viewMode)
        composeTestRule.onNodeWithTag("collections_list").assertIsDisplayed()
        maybeSaveVisual("collections_list_a02s")
    }

    @Test
    @Config(sdk = [31], qualifiers = "w360dp-h800dp-xhdpi")
    fun collectionDetail_andChatContext_exposeTailoredContextHandoffAndPrompts() {
        var handedOffContext by mutableStateOf<AssistantContextPayload?>(null)
        var clickedPrompt: String? = null

        composeTestRule.setContent {
            LaterboxTheme {
                val activeContext = handedOffContext
                if (activeContext == null) {
                    CollectionDetailScreen(
                        uiState = CollectionDetailUiState(
                            collectionId = 7L,
                            collectionName = "Design Systems",
                            isLoading = false
                        ),
                        onBackClick = {},
                        onLinkClick = {},
                        onQuickOpenClick = {},
                        onAskAssistant = { handedOffContext = it }
                    )
                } else {
                    ChatScreen(
                        uiState = ChatUiState(
                            assistantEnabled = true,
                            aiDisclosureAccepted = true,
                            attachedContext = activeContext
                        ),
                        onMenuClick = null,
                        onBackClick = {},
                        onNewChatClick = {},
                        onAcceptAiDisclosure = {},
                        onOpenAiSettings = {},
                        onComposerTextChange = {},
                        onSendMessage = {},
                        onStopStreaming = {},
                        onRetryMessage = {},
                        onQuickPromptClick = { clickedPrompt = it },
                        onActionClick = {},
                        onConfirmMutatingAction = {},
                        onDismissMutatingAction = {},
                        onDismissNotice = {},
                        onClearAttachedContext = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("collection_detail_ask_assistant_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        val payload = handedOffContext
        assertNotNull(payload)
        assertEquals(AssistantContextKind.COLLECTION, payload?.kind)
        assertEquals("Design Systems", payload?.title)
        assertEquals("7", payload?.targetId)

        composeTestRule.onNodeWithText("ASKING ABOUT COLLECTION").assertIsDisplayed()
        composeTestRule.onNodeWithText("Summarize what's in this shelf").performClick()
        assertEquals("Summarize what's in this shelf", clickedPrompt)
    }
}
