package com.laterbox.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.ai.speech.ComposerSpeechUiState
import com.laterbox.app.data.repository.ChatRole
import com.laterbox.app.ui.components.DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS
import com.laterbox.app.ui.components.FloatingChatComposer
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.theme.LaterboxMotion
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion

/**
 * Global expandable floating Assistant HUD hosted above [com.laterbox.app.ui.components.LaterboxDockedBottomBar].
 *
 * Keeps the user on their current tab (Home, Inbox, Watch, Profile) while displaying a compact,
 * scrollable reply sheet directly above the production [FloatingChatComposer] for quick follow-ups,
 * alongside a clear "Open Assistant" action that transfers the full conversation, history, and
 * attached context into the dedicated Assistant screen.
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
    val spacing = LaterboxTheme.spacing
    val reducedMotion = rememberReducedMotion()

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
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("floating_assistant_hud")
    ) {
        var dragDownAccumulator by remember { mutableFloatStateOf(0f) }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceElevated,
            border = BorderStroke(spacing.hairline, colors.borderSubtle),
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Drag handle + HUD header row
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragStart = { dragDownAccumulator = 0f },
                                onVerticalDrag = { _, dragAmount ->
                                    if (dragAmount > 0f) dragDownAccumulator += dragAmount
                                },
                                onDragEnd = {
                                    if (dragDownAccumulator > 28f) {
                                        onCollapse()
                                    }
                                    dragDownAccumulator = 0f
                                },
                                onDragCancel = { dragDownAccumulator = 0f }
                            )
                        }
                        .testTag("floating_assistant_hud_drag_handle"),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .size(width = 34.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(colors.borderSubtle)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(LaterboxIcons.Sparkles),
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = uiState.activeConversationTitle.ifBlank { "Laterbox Assistant" },
                            style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            onClick = onOpenFullAssistant,
                            shape = RoundedCornerShape(8.dp),
                            color = colors.accentContainer,
                            border = BorderStroke(0.5.dp, colors.accentPrimary.copy(alpha = 0.30f)),
                            modifier = Modifier.testTag("floating_assistant_hud_open_full")
                        ) {
                            Text(
                                text = "Open Assistant",
                                style = typography.caption.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                                color = colors.accentPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = "Collapse Assistant",
                                    onClick = onCollapse
                                )
                                .testTag("floating_assistant_hud_close"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Close),
                                contentDescription = "Collapse Assistant",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }

                // Compact scrollable reply sheet directly above the composer when messages exist
                if (uiState.messages.isNotEmpty() || uiState.isStreaming) {
                    HorizontalDivider(
                        thickness = spacing.hairline,
                        color = colors.borderSubtle.copy(alpha = 0.55f)
                    )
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
                            .heightIn(max = 260.dp)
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

                // Reused production FloatingChatComposer
                Box(modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp)) {
                    FloatingChatComposer(
                        text = uiState.composerText,
                        onTextChange = onComposerTextChange,
                        onSend = onSendMessage,
                        placeholder = DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS.first(),
                        rotatingPlaceholders = DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS,
                        isStreaming = uiState.isStreaming,
                        onStopStreaming = onStopStreaming,
                        onAddLinkClick = onAddClick,
                        onMicClick = onMicClick,
                        speechState = speechState,
                        onStopDictation = onStopDictation,
                        onSendDictation = onSendDictation,
                        onCancelDictation = onCancelDictation,
                        pendingApproval = uiState.pendingMutatingAction,
                        onDenyAction = onDenyAction,
                        onAllowActionOnce = onAllowActionOnce,
                        onAlwaysAllowAction = onAlwaysAllowAction,
                        headerContent = composerHeaderContent
                    )
                }
            }
        }
    }
}
