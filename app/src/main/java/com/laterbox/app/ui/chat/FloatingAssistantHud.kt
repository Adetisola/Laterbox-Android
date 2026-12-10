package com.laterbox.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.ai.speech.ComposerSpeechUiState
import com.laterbox.app.data.repository.ChatRole
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.ui.components.AssistantDockLip
import com.laterbox.app.ui.components.DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS
import com.laterbox.app.ui.components.FloatingChatComposer
import com.laterbox.app.ui.theme.LaterboxMotion
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion

/**
 * Simplified global expandable Assistant HUD hosted directly above
 * [com.laterbox.app.ui.components.LaterboxDockedBottomBar].
 *
 * The [AssistantDockLip] moves up with the composer and stays attached flush to its top edge.
 * No separate outer card, title header, close X, or "Open Assistant" chrome surrounds the input bar.
 * When messages exist, a compact scrollable reply sheet appears above the composer (tapping a reply
 * or long-pressing the lip opens the dedicated Assistant screen). Respects IME insets so the
 * composer and attached lip stay above the keyboard.
 */
@Composable
fun FloatingAssistantHud(
    visible: Boolean,
    uiState: ChatUiState,
    onCollapse: () -> Unit,
    onOpenFullAssistant: () -> Unit,
    onComposerTextChange: (String) -> Unit,
    onSendMessage: () -> Unit,
    onStopStreaming: () -> Unit,
    onAddClick: (() -> Unit)? = null,
    onAttachLink: ((SavedLink) -> Unit)? = null,
    onAttachTitle: ((AttachedTitleReference) -> Unit)? = null,
    onRemoveAttachedTitle: ((String) -> Unit)? = null,
    onSelectMentionSuggestion: ((MentionSuggestion) -> Unit)? = null,
    onDismissMentionPopover: (() -> Unit)? = null,
    onMicClick: (() -> Unit)? = null,
    speechState: ComposerSpeechUiState = ComposerSpeechUiState(),
    onStopDictation: () -> Unit = {},
    onSendDictation: () -> Unit = onStopDictation,
    onCancelDictation: () -> Unit = {},
    onDenyAction: () -> Unit = {},
    onAllowActionOnce: () -> Unit = {},
    onAlwaysAllowAction: () -> Unit = {},
    composerHeaderContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val reducedMotion = rememberReducedMotion()

    var showAddPopover by remember { mutableStateOf(false) }
    var showLinkPicker by remember { mutableStateOf(false) }
    var showMediaPicker by remember { mutableStateOf(false) }
    var highlightedMentionIndex by remember(uiState.mentionSuggestions) { mutableIntStateOf(0) }

    val effectiveAddClick: () -> Unit = onAddClick ?: { showAddPopover = true }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + expandVertically(
            animationSpec = LaterboxMotion.spatialExpandSpec(reducedMotion),
            expandFrom = Alignment.Bottom
        ),
        exit = fadeOut() + shrinkVertically(
            animationSpec = LaterboxMotion.spatialCollapseSpec(reducedMotion),
            shrinkTowards = Alignment.Bottom
        ),
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("floating_assistant_hud")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Compact scrollable reply sheet directly above the composer when messages exist.
            // Tapping the reply opens the dedicated Assistant screen with full conversation history.
            if (uiState.messages.isNotEmpty() || uiState.isStreaming) {
                val hudListState = rememberLazyListState()
                LaunchedEffect(uiState.messages.size, uiState.streamingPartialText.length) {
                    val lastIdx = uiState.messages.lastIndex
                    if (lastIdx >= 0) {
                        runCatching { hudListState.animateScrollToItem(lastIdx) }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceElevated.copy(alpha = if (colors.isDark) 0.96f else 0.98f),
                    border = BorderStroke(0.75.dp, colors.borderSubtle),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                ) {
                    LazyColumn(
                        state = hudListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "Open full Assistant conversation",
                                onClick = onOpenFullAssistant
                            )
                            .testTag("floating_assistant_hud_reply_sheet"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(uiState.messages, key = { "hud_${it.id}" }) { msg ->
                            val isUser = msg.role == ChatRole.USER.name
                            val isActiveStream = uiState.isStreaming && msg.id == uiState.streamingAssistantMessageId
                            val body = if (isActiveStream) {
                                uiState.streamingPartialText.ifBlank { "Thinking…" }
                            } else {
                                msg.content
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isUser) colors.accentPrimary else colors.surfaceSecondary,
                                    border = if (isUser) null else BorderStroke(0.5.dp, colors.borderSubtle),
                                    modifier = Modifier.fillMaxWidth(if (isUser) 0.82f else 0.94f)
                                ) {
                                    Text(
                                        text = body,
                                        style = typography.bodySecondary.copy(fontSize = 13.sp, lineHeight = 18.sp),
                                        color = if (isUser) Color.White else colors.textPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // @ mention autocomplete popup directly above the composer
            if (uiState.mentionSuggestions.isNotEmpty() && onSelectMentionSuggestion != null) {
                MentionAutocompletePopup(
                    suggestions = uiState.mentionSuggestions,
                    highlightedIndex = highlightedMentionIndex,
                    onSelect = onSelectMentionSuggestion,
                    onDismiss = { onDismissMentionPopover?.invoke() }
                )
            }

            // The lip moves with the expanded composer and stays attached flush to its top edge
            AssistantDockLip(
                isExpanded = true,
                onTap = onCollapse,
                onLongPress = onOpenFullAssistant,
                onDragExpand = {},
                onDragCollapse = onCollapse
            )

            // Production FloatingChatComposer as the primary visual surface (no outer decorative wrapper)
            Box(modifier = Modifier.fillMaxWidth()) {
                FloatingChatComposer(
                    text = uiState.composerText,
                    onTextChange = onComposerTextChange,
                    onSend = onSendMessage,
                    placeholder = DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS.first(),
                    rotatingPlaceholders = emptyList(),
                    isStreaming = uiState.isStreaming,
                    onStopStreaming = onStopStreaming,
                    onAddLinkClick = effectiveAddClick,
                    onMicClick = onMicClick,
                    speechState = speechState,
                    onStopDictation = onStopDictation,
                    onSendDictation = onSendDictation,
                    onCancelDictation = onCancelDictation,
                    pendingApproval = uiState.pendingMutatingAction,
                    onDenyAction = onDenyAction,
                    onAllowActionOnce = onAllowActionOnce,
                    onAlwaysAllowAction = onAlwaysAllowAction,
                    headerContent = composerHeaderContent ?: if (uiState.attachedTitles.isNotEmpty() && onRemoveAttachedTitle != null) {
                        {
                            ComposerTitleAttachmentsRow(
                                attachments = uiState.attachedTitles,
                                onRemove = onRemoveAttachedTitle
                            )
                        }
                    } else {
                        null
                    }
                )

                AssistantAddPopoverMenu(
                    expanded = showAddPopover,
                    onDismiss = { showAddPopover = false },
                    onAddLinkClick = {
                        showAddPopover = false
                        showLinkPicker = true
                    },
                    onAddMediaClick = {
                        showAddPopover = false
                        showMediaPicker = true
                    }
                )
            }
        }
    }

    if (showLinkPicker && onAttachLink != null) {
        AssistantLinkPickerDialog(
            links = uiState.pickerLinks,
            onSelectLink = { link ->
                showLinkPicker = false
                onAttachLink(link)
            },
            onDismiss = { showLinkPicker = false }
        )
    }

    if (showMediaPicker && onAttachTitle != null) {
        AssistantMediaPickerDialog(
            mediaItems = uiState.pickerMedia,
            onSelectMedia = { item ->
                showMediaPicker = false
                onAttachTitle(item)
            },
            onDismiss = { showMediaPicker = false }
        )
    }
}
