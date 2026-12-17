package com.laterbox.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.ai.ChatAction
import com.laterbox.app.ai.TrackedChatAction
import com.laterbox.app.ai.speech.ComposerSpeechUiState
import com.laterbox.app.data.repository.ChatRole
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.ui.components.AssistantDockLip
import com.laterbox.app.ui.components.DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS
import com.laterbox.app.ui.components.FloatingChatComposer
import com.laterbox.app.ui.components.LaterboxBanner
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.theme.LaterboxMotion
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion

/**
 * Global expandable Assistant HUD hosted directly above
 * [com.laterbox.app.ui.components.LaterboxDockedBottomBar].
 *
 * Uses ONE continuous adaptive composer container (`FloatingChatComposer`):
 * - [AssistantDockLip] stays flush at the top edge as the container expands.
 * - Conversation messages render with the exact same [ChatMessageBubble] component as [ChatScreen]
 *   (Markdown, streaming indicator, attachments, sources/citations, tracked action status chips,
 *   Copy, Retry, and Read-aloud controls) inside the upper area of the composer container.
 * - A subtle divider separates the conversation area from the input/control row.
 * - Height expands smoothly up to an adaptive viewport-based ceiling, then scrolls internally
 *   while keeping input focus, cursor position, and controls stable.
 * - Long-pressing the lip or tapping the compact expand icon opens the dedicated Assistant screen.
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
    showAudioConsent: Boolean = false,
    onAcceptAudioConsent: () -> Unit = {},
    onDismissAudioConsent: () -> Unit = {},
    onDenyAction: () -> Unit = {},
    onAllowActionOnce: () -> Unit = {},
    onAlwaysAllowAction: () -> Unit = {},
    onRetryMessage: (String) -> Unit = {},
    onActionClick: (ChatAction) -> Unit = {},
    onTrackedActionClick: ((messageId: String, tracked: TrackedChatAction) -> Unit)? = null,
    onMarkdownLinkClick: ((String) -> Unit)? = null,
    onReadAloudClick: ((messageId: String, content: String) -> Unit)? = null,
    onAcceptAiDisclosure: () -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onDismissNotice: () -> Unit = {},
    composerHeaderContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val reducedMotion = rememberReducedMotion()
    val configuration = LocalConfiguration.current
    val maxConversationHeight = remember(configuration.screenHeightDp) {
        (configuration.screenHeightDp * 0.42f).dp.coerceIn(180.dp, 360.dp)
    }

    var showAddPopover by remember { mutableStateOf(false) }
    var showLinkPicker by remember { mutableStateOf(false) }
    var showMediaPicker by remember { mutableStateOf(false) }
    var highlightedMentionIndex by remember(uiState.mentionSuggestions) { mutableIntStateOf(0) }

    val effectiveAddClick: () -> Unit = onAddClick ?: { showAddPopover = true }
    val hasConversation = uiState.messages.isNotEmpty() || uiState.isStreaming
    val showDisclosure = !uiState.aiDisclosureAccepted && uiState.assistantEnabled &&
        (hasConversation || uiState.statusNotice != null)

    androidx.activity.compose.BackHandler(enabled = visible) {
        onCollapse()
    }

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
            // @ mention autocomplete popup directly above the lip + unified composer
            if (uiState.mentionSuggestions.isNotEmpty() && onSelectMentionSuggestion != null) {
                MentionAutocompletePopup(
                    suggestions = uiState.mentionSuggestions,
                    highlightedIndex = highlightedMentionIndex,
                    onSelect = onSelectMentionSuggestion,
                    onDismiss = { onDismissMentionPopover?.invoke() }
                )
            }

            // The lip moves with the expanding composer and stays attached flush to its top edge
            AssistantDockLip(
                isExpanded = true,
                onTap = onCollapse,
                onLongPress = onOpenFullAssistant,
                onDragExpand = {},
                onDragCollapse = onCollapse
            )

            // ONE continuous adaptive composer container holding the shared conversation transcript,
            // optional AI disclosure / notices, attachment chips, action approvals, and input controls.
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
                    showAudioConsent = showAudioConsent,
                    onAcceptAudioConsent = onAcceptAudioConsent,
                    onDismissAudioConsent = onDismissAudioConsent,
                    pendingApproval = uiState.pendingMutatingAction,
                    onDenyAction = onDenyAction,
                    onAllowActionOnce = onAllowActionOnce,
                    onAlwaysAllowAction = onAlwaysAllowAction,
                    hasAttachments = uiState.attachedTitles.isNotEmpty() || uiState.attachedContext != null,
                    headerContent = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Subtle top strip with compact expand button when a conversation is active
                            if (hasConversation) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (uiState.isStreaming) "Assistant · Responding…" else "Assistant",
                                        style = typography.labelMedium.copy(
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        ),
                                        color = colors.textTertiary
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .clickable(
                                                role = Role.Button,
                                                onClickLabel = "Open full Assistant conversation",
                                                onClick = onOpenFullAssistant
                                            )
                                            .testTag("floating_assistant_hud_expand_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            painter = painterResource(id = LaterboxIcons.ArrowUpRight),
                                            contentDescription = "Open full Assistant",
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                val hudListState = rememberLazyListState()
                                LaunchedEffect(uiState.messages.size, uiState.streamingPartialText.length) {
                                    val lastIdx = uiState.messages.lastIndex
                                    if (lastIdx >= 0) {
                                        runCatching { hudListState.animateScrollToItem(lastIdx) }
                                    }
                                }

                                LazyColumn(
                                    state = hudListState,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = maxConversationHeight)
                                        .testTag("floating_assistant_hud_reply_sheet"),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    itemsIndexed(
                                        items = uiState.messages,
                                        key = { _, msg -> "hud_${msg.id}" }
                                    ) { index, msg ->
                                        val isStreamingThis =
                                            uiState.isStreaming && msg.id == uiState.streamingAssistantMessageId
                                        val displayedContent = if (isStreamingThis) {
                                            uiState.streamingPartialText
                                        } else {
                                            msg.content
                                        }
                                        val hasPrecedingUserPrompt =
                                            msg.role != ChatRole.USER.name &&
                                                uiState.messages
                                                    .take(index)
                                                    .any { it.role == ChatRole.USER.name }
                                        ChatMessageBubble(
                                            message = msg,
                                            displayedContent = displayedContent,
                                            isStreamingThis = isStreamingThis,
                                            isAnyStreaming = uiState.isStreaming,
                                            hasPrecedingUserPrompt = hasPrecedingUserPrompt,
                                            onRetry = { onRetryMessage(msg.id) },
                                            onActionClick = onActionClick,
                                            onMarkdownLinkClick = onMarkdownLinkClick,
                                            onTrackedActionClick = onTrackedActionClick,
                                            isTtsLoading = uiState.ttsLoadingMessageId == msg.id,
                                            isTtsPlaying = uiState.ttsPlayingMessageId == msg.id,
                                            onReadAloudClick = onReadAloudClick,
                                            sources = uiState.messageSourcesById[msg.id].orEmpty(),
                                            userAttachments = uiState.messageAttachmentsById[msg.id],
                                        )
                                    }
                                }

                                HorizontalDivider(
                                    thickness = spacing.hairline,
                                    color = colors.borderSubtle.copy(alpha = 0.72f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("floating_assistant_hud_divider")
                                )
                            }

                            uiState.statusNotice?.let { notice ->
                                LaterboxBanner(
                                    text = notice,
                                    actionText = "Dismiss",
                                    onActionClick = onDismissNotice,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }

                            if (showDisclosure) {
                                AiDisclosureConsentCard(
                                    onAccept = onAcceptAiDisclosure,
                                    onOpenSettings = onOpenAiSettings,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }

                            if (composerHeaderContent != null) {
                                composerHeaderContent()
                            } else if (uiState.attachedTitles.isNotEmpty() && onRemoveAttachedTitle != null) {
                                ComposerTitleAttachmentsRow(
                                    attachments = uiState.attachedTitles,
                                    onRemove = onRemoveAttachedTitle
                                )
                            }
                        }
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
            onSelectMedia = { title ->
                showMediaPicker = false
                onAttachTitle(title)
            },
            onDismiss = { showMediaPicker = false }
        )
    }
}
