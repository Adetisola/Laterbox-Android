package com.laterbox.app.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.ai.ActionCategory
import com.laterbox.app.ai.AssistantActionHandler
import com.laterbox.app.ai.ChatAction
import com.laterbox.app.ai.ChatActionStatus
import com.laterbox.app.ai.TrackedChatAction
import com.laterbox.app.ai.speech.ComposerSpeechUiState
import com.laterbox.app.data.local.entity.ChatMessageEntity
import com.laterbox.app.data.repository.ChatMessageStatus
import com.laterbox.app.data.repository.ChatRole
import com.laterbox.app.ui.components.ComposerInsetHost
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import com.laterbox.app.ui.components.DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS
import com.laterbox.app.ui.components.FloatingChatComposer
import com.laterbox.app.ui.components.LaterboxBanner
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxPrimaryButton
import com.laterbox.app.ui.components.LaterboxShapeTokens
import com.laterbox.app.ui.components.MarkdownText
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.components.laterboxFrostedChrome
import com.laterbox.app.ui.theme.LaterboxTheme

@Composable
fun ChatScreen(
    uiState: ChatUiState,
    onMenuClick: (() -> Unit)?,
    onNewChatClick: () -> Unit,
    onAcceptAiDisclosure: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onComposerTextChange: (String) -> Unit,
    onSendMessage: () -> Unit,
    onStopStreaming: () -> Unit,
    onRetryMessage: (String) -> Unit,
    onQuickPromptClick: (String) -> Unit,
    onActionClick: (ChatAction) -> Unit,
    onConfirmMutatingAction: () -> Unit,
    onDismissMutatingAction: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    onAlwaysAllowMutatingAction: () -> Unit = {},
    onAddLinkClick: (() -> Unit)? = null,
    onMicClick: (() -> Unit)? = null,
    speechState: ComposerSpeechUiState = ComposerSpeechUiState(),
    onStopDictation: () -> Unit = {},
    onSendDictation: () -> Unit = onStopDictation,
    onCancelDictation: () -> Unit = {},
    showAudioConsent: Boolean = false,
    onAcceptAudioConsent: () -> Unit = {},
    onDismissAudioConsent: () -> Unit = {},
    onMarkdownLinkClick: ((String) -> Unit)? = null,
    onRenameConversation: (String) -> Unit = {},
    onDeleteConversation: () -> Unit = {},
    miniPlayerState: com.laterbox.app.movies.playback.MiniPlayerState? = null,
    onOpenMiniPlayerFullscreen: () -> Unit = {},
    onToggleMiniPlayerPlayPause: () -> Unit = {},
    onCloseMiniPlayer: () -> Unit = {},
    onTrackedActionClick: ((messageId: String, tracked: TrackedChatAction) -> Unit)? = null,
    onMessageCopied: (() -> Unit)? = null,
    ttsLoadingMessageId: String? = uiState.ttsLoadingMessageId,
    ttsPlayingMessageId: String? = uiState.ttsPlayingMessageId,
    onReadAloudClick: ((messageId: String, content: String) -> Unit)? = null,
    onBackClick: (() -> Unit)? = null,
    onClearAttachedContext: () -> Unit = {},
    onSelectConversation: (String) -> Unit = {},
    onConversationSearchQueryChange: (String) -> Unit = {},
    onRenameConversationById: ((String, String) -> Unit)? = null,
    onDeleteConversationById: ((String) -> Unit)? = null,
    onAttachTitle: (AttachedTitleReference) -> Unit = {},
    onRemoveAttachedTitle: (String) -> Unit = {},
    onInsertLinkMention: (com.laterbox.app.domain.model.SavedLink) -> Unit = {},
    onSelectMentionSuggestion: (MentionSuggestion) -> Unit = {},
    onDismissMentionSuggestions: () -> Unit = {},
    composerHeaderContent: (@Composable () -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val listState = rememberLazyListState()
    var showContextTransparencyDialog by remember { mutableStateOf(false) }
    var showHistoryPanel by remember { mutableStateOf(false) }
    var pendingRenameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var pendingDeleteTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    val chatHazeState = com.laterbox.app.ui.components.rememberLaterboxHazeState()
    var topBarHeightPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }

    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
    val itemCount = uiState.messages.size
    val isNearBottom by remember(itemCount) {
        androidx.compose.runtime.derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            itemCount == 0 || lastVisible >= (itemCount - 2).coerceAtLeast(0)
        }
    }
    LaunchedEffect(itemCount, isImeVisible, uiState.pendingMutatingAction != null) {
        if (itemCount > 0) {
            listState.animateScrollToItem((itemCount - 1).coerceAtLeast(0))
        }
    }
    LaunchedEffect(uiState.streamingPartialText.length) {
        if (itemCount > 0 && isNearBottom && uiState.streamingPartialText.isNotEmpty()) {
            listState.scrollToItem((itemCount - 1).coerceAtLeast(0))
        }
    }

    val renameTarget = pendingRenameTarget
    if (renameTarget != null) {
        var draftTitle by remember(renameTarget.first, renameTarget.second) {
            mutableStateOf(renameTarget.second)
        }
        AlertDialog(
            onDismissRequest = { pendingRenameTarget = null },
            containerColor = colors.surfaceElevated,
            title = {
                Text(
                    text = "Rename conversation",
                    style = typography.titleLarge,
                    color = colors.textPrimary
                )
            },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { if (it.length <= 60) draftTitle = it },
                    singleLine = true,
                    placeholder = { Text("Conversation title") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_rename_input")
                )
            },
            confirmButton = {
                TextButton(
                    enabled = draftTitle.trim().isNotEmpty(),
                    onClick = {
                        val targetId = renameTarget.first
                        val trimmed = draftTitle.trim()
                        pendingRenameTarget = null
                        if (trimmed.isNotEmpty()) {
                            if (onRenameConversationById != null) {
                                onRenameConversationById(targetId, trimmed)
                            } else if (targetId == uiState.activeConversationId) {
                                onRenameConversation(trimmed)
                            }
                        }
                    }
                ) {
                    Text("Save", color = colors.accentPrimary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRenameTarget = null }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            }
        )
    }

    val deleteTarget = pendingDeleteTarget
    if (deleteTarget != null) {
        com.laterbox.app.ui.components.LaterboxConfirmDialog(
            title = "Delete conversation?",
            message = "\"${deleteTarget.second}\" will be permanently removed from this device.",
            confirmText = "Delete",
            onConfirm = {
                val idToDelete = deleteTarget.first
                pendingDeleteTarget = null
                if (onDeleteConversationById != null) {
                    onDeleteConversationById(idToDelete)
                } else if (idToDelete == uiState.activeConversationId) {
                    onDeleteConversation()
                }
            },
            onDismiss = { pendingDeleteTarget = null },
            isDestructive = true
        )
    } else if (showDeleteConfirmDialog && uiState.activeConversationId != null) {
        com.laterbox.app.ui.components.LaterboxConfirmDialog(
            title = "Delete conversation?",
            message = "\"${uiState.activeConversationTitle}\" will be permanently removed from this device.",
            confirmText = "Delete",
            onConfirm = {
                showDeleteConfirmDialog = false
                onDeleteConversation()
            },
            onDismiss = { showDeleteConfirmDialog = false },
            isDestructive = true
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val topBarHeightDp = with(density) {
                if (topBarHeightPx > 0) topBarHeightPx.toDp() else 60.dp
            }
            val hasStatusBanners = !uiState.assistantEnabled ||
                uiState.manifestOutOfSync ||
                uiState.statusNotice != null ||
                (!uiState.aiDisclosureAccepted && uiState.assistantEnabled)

            // Frosted backdrop content area: messages scroll directly behind the translucent header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .laterboxBackdropSource(chatHazeState)
                ) {
                    if (hasStatusBanners) {
                        Spacer(modifier = Modifier.height(topBarHeightDp))
                        if (!uiState.assistantEnabled) {
                            LaterboxBanner(
                                text = "Laterbox Assistant is currently disabled in Settings.",
                                isWarning = true,
                                actionText = "Settings",
                                onActionClick = onOpenAiSettings,
                                modifier = Modifier.padding(horizontal = spacing.base, vertical = spacing.xs)
                            )
                        }

                        if (uiState.manifestOutOfSync) {
                            LaterboxBanner(
                                text = "Assistant features updated; review Settings if needed.",
                                isWarning = true,
                                actionText = "Settings",
                                onActionClick = onOpenAiSettings,
                                modifier = Modifier.padding(horizontal = spacing.base, vertical = spacing.xs)
                            )
                        }

                        uiState.statusNotice?.let { notice ->
                            LaterboxBanner(
                                text = notice,
                                actionText = "Dismiss",
                                onActionClick = onDismissNotice,
                                modifier = Modifier.padding(horizontal = spacing.base, vertical = spacing.xs)
                            )
                        }

                        if (!uiState.aiDisclosureAccepted && uiState.assistantEnabled) {
                            AiDisclosureConsentCard(
                                onAccept = onAcceptAiDisclosure,
                                onOpenSettings = onOpenAiSettings,
                                modifier = Modifier.padding(horizontal = spacing.base, vertical = spacing.xs)
                            )
                        }
                    }

                    // Messages or Starter Prompts
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        if (uiState.messages.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = if (hasStatusBanners) 0.dp else topBarHeightDp)
                            ) {
                                ChatEmptyStarter(
                                    assistantEnabled = uiState.assistantEnabled,
                                    aiDisclosureAccepted = uiState.aiDisclosureAccepted,
                                    attachedContext = uiState.attachedContext,
                                    newChatRotationSeed = uiState.newChatRotationSeed,
                                    onQuickPromptClick = onQuickPromptClick
                                )
                            }
                        } else {
                            val firstUserPromptIndex = remember(uiState.messages) {
                                uiState.messages.indexOfFirst {
                                    it.role == ChatRole.USER.name && it.content.isNotBlank()
                                }
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = spacing.base,
                                    end = spacing.base,
                                    top = if (hasStatusBanners) spacing.sm else topBarHeightDp + spacing.sm,
                                    bottom = 16.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(spacing.md)
                            ) {
                                itemsIndexed(
                                    items = uiState.messages,
                                    key = { _, msg -> msg.id },
                                    contentType = { _, msg -> msg.role }
                                ) { index, message ->
                                    val isActiveStreamingBubble =
                                        uiState.isStreaming && message.id == uiState.streamingAssistantMessageId
                                    val displayedContent = if (isActiveStreamingBubble) {
                                        uiState.streamingPartialText
                                    } else {
                                        message.content
                                    }
                                    val hasPrecedingUserPrompt =
                                        firstUserPromptIndex in 0 until index
                                    ChatMessageBubble(
                                        message = message,
                                        displayedContent = displayedContent,
                                        isStreamingThis = isActiveStreamingBubble,
                                        isAnyStreaming = uiState.isStreaming,
                                        hasPrecedingUserPrompt = hasPrecedingUserPrompt,
                                        onRetry = { onRetryMessage(message.id) },
                                        onActionClick = onActionClick,
                                        onTrackedActionClick = onTrackedActionClick,
                                        onMarkdownLinkClick = onMarkdownLinkClick,
                                        onMessageCopied = onMessageCopied,
                                        isTtsLoading = ttsLoadingMessageId == message.id,
                                        isTtsPlaying = ttsPlayingMessageId == message.id,
                                        onReadAloudClick = onReadAloudClick,
                                        sources = uiState.messageSourcesById[message.id].orEmpty(),
                                        userAttachments = uiState.messageAttachmentsById[message.id]
                                    )
                                }
                            }
                        }
                    }
                }

                // Flush Frosted Editorial Header matching Home / Inbox / Watch backdrop chrome
                if (onBackClick != null) {
                    val festiveState = com.laterbox.app.festive.LocalFestiveExperienceState.current
                    val festiveSurfaceActive = com.laterbox.app.festive.LocalFestiveSurfaceActive.current
                    val showHeaderFrost = festiveSurfaceActive && festiveState.isFrostedHeaderEnabled
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .laterboxFrostedChrome(
                                hazeState = chatHazeState,
                                baseColor = colors.surfacePrimary,
                                isDark = colors.isDark
                            )
                            .let { mod ->
                                with(com.laterbox.app.festive.FestiveHeaderFrostHelper) {
                                    mod.applyFrost(showHeaderFrost, colors.isDark)
                                }
                            }
                            .onSizeChanged { topBarHeightPx = it.height }
                            .testTag("chat_header")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = spacing.base, vertical = spacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                        ) {
                            LaterboxIconButton(
                                iconRes = LaterboxIcons.ArrowLeft,
                                contentDescription = "Back",
                                onClick = onBackClick,
                                modifier = Modifier.testTag("chat_back_button")
                            )
                            val headerTitle = uiState.activeConversationTitle
                                .takeIf { uiState.activeConversationId != null && it.isNotBlank() && it != "New conversation" }
                                ?: "Laterbox Assistant"
                            Text(
                                text = headerTitle,
                                style = typography.editorialTitle.copy(fontSize = 18.sp, lineHeight = 24.sp),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(LaterboxShapeTokens.Chip)
                                    .clickable(enabled = uiState.activeConversationId != null) {
                                        val activeId = uiState.activeConversationId
                                        if (activeId != null) {
                                            pendingRenameTarget = activeId to uiState.activeConversationTitle
                                        }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp)
                            )
                            LaterboxIconButton(
                                iconRes = LaterboxIcons.Chat,
                                contentDescription = "New chat",
                                onClick = onNewChatClick,
                                modifier = Modifier.testTag("chat_new_chat_button")
                            )
                            LaterboxIconButton(
                                iconRes = LaterboxIcons.Menu,
                                contentDescription = "Conversation history",
                                selected = showHistoryPanel,
                                onClick = { showHistoryPanel = !showHistoryPanel },
                                modifier = Modifier.testTag("chat_history_panel_button")
                            )
                        }
                        HorizontalDivider(
                            thickness = spacing.hairline,
                            color = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.55f else 0.72f)
                        )
                    }
                } else {
                    com.laterbox.app.ui.components.LaterboxBrandedTopBar(
                        translucent = true,
                        hazeState = chatHazeState,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .onSizeChanged { topBarHeightPx = it.height }
                            .testTag("chat_header")
                    ) {
                        LaterboxIconButton(
                            iconRes = LaterboxIcons.Chat,
                            contentDescription = "New chat",
                            onClick = onNewChatClick,
                            modifier = Modifier.testTag("chat_new_chat_button")
                        )
                        LaterboxIconButton(
                            iconRes = LaterboxIcons.Menu,
                            contentDescription = "Conversation history",
                            selected = showHistoryPanel,
                            onClick = { showHistoryPanel = !showHistoryPanel },
                            modifier = Modifier.testTag("chat_history_panel_button")
                        )
                    }
                }
            }

            miniPlayerState?.let { activeMini ->
                com.laterbox.app.movies.ui.player.MiniPlayerBar(
                    state = activeMini,
                    onOpenFullscreen = onOpenMiniPlayerFullscreen,
                    onTogglePlayPause = onToggleMiniPlayerPlayPause,
                    onClose = onCloseMiniPlayer,
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .let { mod ->
                            if (!uiState.assistantEnabled) {
                                mod.windowInsetsPadding(
                                    WindowInsets.navigationBars.union(WindowInsets.ime)
                                        .only(WindowInsetsSides.Bottom)
                                )
                            } else {
                                mod
                            }
                        }
                )
            }

            val attachedContext = uiState.attachedContext
            val showLegacyAttachedBanner = uiState.assistantEnabled &&
                attachedContext != null &&
                !(attachedContext.kind == com.laterbox.app.ai.AssistantContextKind.MEDIA && uiState.attachedTitles.isNotEmpty())
            if (showLegacyAttachedBanner && attachedContext != null) {
                Surface(
                    shape = LaterboxShapeTokens.Chip,
                    color = colors.accentContainer.copy(alpha = 0.55f),
                    border = BorderStroke(spacing.hairline, colors.accentPrimary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.base, vertical = spacing.xxs)
                        .testTag("chat_attached_context_chip")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = spacing.md, end = spacing.xs, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                    ) {
                        Icon(
                            painter = painterResource(id = LaterboxIcons.Sparkles),
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${attachedContext.kind.displayLabel}: ${attachedContext.title}",
                                style = typography.uiMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            attachedContext.subtitle?.let { sub ->
                                Text(
                                    text = sub,
                                    style = typography.metaText.copy(fontSize = 11.sp),
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        LaterboxIconButton(
                            iconRes = LaterboxIcons.Close,
                            contentDescription = "Remove attached context",
                            onClick = onClearAttachedContext,
                            modifier = Modifier.testTag("chat_attached_context_clear")
                        )
                    }
                }
            }

            // Docked Floating Composer anchored calmly at the bottom
            if (uiState.assistantEnabled) {
                var showAddPopover by remember { mutableStateOf(false) }
                var showLinkPicker by remember { mutableStateOf(false) }
                var showMediaPicker by remember { mutableStateOf(false) }
                var highlightedMentionIdx by remember(uiState.mentionSuggestions) { androidx.compose.runtime.mutableIntStateOf(0) }

                if (showLinkPicker) {
                    AssistantLinkPickerDialog(
                        links = uiState.pickerLinks,
                        onSelectLink = { link ->
                            showLinkPicker = false
                            onInsertLinkMention(link)
                        },
                        onDismiss = { showLinkPicker = false }
                    )
                }
                if (showMediaPicker) {
                    AssistantMediaPickerDialog(
                        mediaItems = uiState.pickerMedia,
                        onSelectMedia = { ref ->
                            showMediaPicker = false
                            onAttachTitle(ref)
                        },
                        onDismiss = { showMediaPicker = false }
                    )
                }

                if (uiState.mentionSuggestions.isNotEmpty()) {
                    MentionAutocompletePopup(
                        suggestions = uiState.mentionSuggestions,
                        highlightedIndex = highlightedMentionIdx.coerceIn(0, (uiState.mentionSuggestions.size - 1).coerceAtLeast(0)),
                        onSelect = { suggestion -> onSelectMentionSuggestion(suggestion) },
                        onDismiss = onDismissMentionSuggestions
                    )
                }

                val combinedHeaderContent: (@Composable () -> Unit)? = if (
                    uiState.attachedTitles.isNotEmpty() || composerHeaderContent != null
                ) {
                    {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            composerHeaderContent?.invoke()
                            if (uiState.attachedTitles.isNotEmpty()) {
                                ComposerTitleAttachmentsRow(
                                    attachments = uiState.attachedTitles,
                                    onRemove = onRemoveAttachedTitle
                                )
                            }
                        }
                    }
                } else {
                    null
                }

                ComposerInsetHost(
                    horizontalPadding = spacing.base,
                    modifier = Modifier.onPreviewKeyEvent { keyEvent ->
                        if (uiState.mentionSuggestions.isEmpty() ||
                            keyEvent.type != androidx.compose.ui.input.key.KeyEventType.KeyDown
                        ) {
                            return@onPreviewKeyEvent false
                        }
                        when (keyEvent.key) {
                            androidx.compose.ui.input.key.Key.DirectionDown -> {
                                highlightedMentionIdx = (highlightedMentionIdx + 1) % uiState.mentionSuggestions.size
                                true
                            }
                            androidx.compose.ui.input.key.Key.DirectionUp -> {
                                highlightedMentionIdx = (highlightedMentionIdx - 1 + uiState.mentionSuggestions.size) % uiState.mentionSuggestions.size
                                true
                            }
                            androidx.compose.ui.input.key.Key.Enter -> {
                                uiState.mentionSuggestions.getOrNull(highlightedMentionIdx)?.let(onSelectMentionSuggestion)
                                true
                            }
                            androidx.compose.ui.input.key.Key.Escape -> {
                                onDismissMentionSuggestions()
                                true
                            }
                            else -> false
                        }
                    }
                ) {
                    Box {
                        AssistantAddPopoverMenu(
                            expanded = showAddPopover,
                            onDismiss = { showAddPopover = false },
                            onAddLinkClick = { showLinkPicker = true },
                            onAddMediaClick = { showMediaPicker = true }
                        )
                        FloatingChatComposer(
                            text = uiState.composerText,
                            onTextChange = onComposerTextChange,
                            onSend = onSendMessage,
                            isStreaming = uiState.isStreaming,
                            hasAttachments = uiState.attachedTitles.isNotEmpty() || uiState.attachedContext != null,
                            onStopStreaming = onStopStreaming,
                            placeholder = if (uiState.attachedTitles.isNotEmpty()) {
                                "Ask about ${uiState.attachedTitles.first().title}..."
                            } else if (attachedContext != null) {
                                "Ask about \"${attachedContext.title}\"..."
                            } else {
                                DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS.first()
                            },
                            rotatingPlaceholders = if (attachedContext != null || uiState.attachedTitles.isNotEmpty()) {
                                emptyList()
                            } else {
                                DEFAULT_ASSISTANT_COMPOSER_PLACEHOLDERS
                            },
                            onAddLinkClick = { showAddPopover = true },
                            onMicClick = onMicClick,
                            speechState = speechState,
                            onStopDictation = onStopDictation,
                            onSendDictation = onSendDictation,
                            onCancelDictation = onCancelDictation,
                            pendingApproval = uiState.pendingMutatingAction,
                            onDenyAction = onDismissMutatingAction,
                            onAllowActionOnce = onConfirmMutatingAction,
                            onAlwaysAllowAction = onAlwaysAllowMutatingAction,
                            showAudioConsent = showAudioConsent,
                            onAcceptAudioConsent = onAcceptAudioConsent,
                            onDismissAudioConsent = onDismissAudioConsent,
                            headerContent = combinedHeaderContent
                        )
                    }
                }
            }
        }

        // Slide-in right-hand Conversation History panel
        BackHandler(enabled = showHistoryPanel) {
            showHistoryPanel = false
        }
        AnimatedVisibility(
            visible = showHistoryPanel,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Close conversation history",
                        onClick = { showHistoryPanel = false }
                    )
                    .testTag("chat_history_scrim")
            )
        }
        AnimatedVisibility(
            visible = showHistoryPanel,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            ChatHistorySidePanel(
                conversations = uiState.conversationSearchResults,
                activeConversationId = uiState.activeConversationId,
                searchQuery = uiState.conversationSearchQuery,
                onSearchQueryChange = onConversationSearchQueryChange,
                onSelectConversation = { id ->
                    showHistoryPanel = false
                    onSelectConversation(id)
                },
                onNewChat = {
                    showHistoryPanel = false
                    onNewChatClick()
                },
                onRenameConversation = { id, currentTitle ->
                    showHistoryPanel = false
                    pendingRenameTarget = id to currentTitle
                },
                onDeleteConversation = { id ->
                    val targetTitle = uiState.conversationSearchResults.firstOrNull { it.id == id }?.title
                        ?: uiState.activeConversationTitle.ifBlank { "this conversation" }
                    pendingDeleteTarget = id to targetTitle
                },
                onOpenAssistantInfo = {
                    showHistoryPanel = false
                    showContextTransparencyDialog = true
                },
                onOpenSettings = {
                    showHistoryPanel = false
                    onOpenAiSettings()
                },
                onClose = { showHistoryPanel = false }
            )
        }

        if (showContextTransparencyDialog) {
            AlertDialog(
                onDismissRequest = { showContextTransparencyDialog = false },
                containerColor = colors.surfaceElevated,
                title = {
                    Text(
                        text = "What Laterbox Shares on Prompt",
                        style = typography.titleSmall,
                        color = colors.textPrimary
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs)
                    ) {
                        Text(
                            text = "• Sent only when you press Send: Prompts go through Laterbox's secured backend only when you interact.",
                            style = typography.bodySecondary.copy(fontSize = 13.sp),
                            color = colors.textSecondary
                        )
                        Text(
                            text = "• Bounded library context: Relevant saved links, pinned items, saved memories, and active collections (never private file paths or full downloaded videos).",
                            style = typography.bodySecondary.copy(fontSize = 13.sp),
                            color = colors.textSecondary
                        )
                        Text(
                            text = "• Live web answers: When you ask about outside news or release dates, verified web sources may be consulted.",
                            style = typography.bodySecondary.copy(fontSize = 13.sp),
                            color = colors.textSecondary
                        )
                        Text(
                            text = "• Action control: Read-only navigation runs automatically, reversible changes are easy to review in Settings, and destructive deletes always confirm.",
                            style = typography.bodySecondary.copy(fontSize = 13.sp),
                            color = colors.textPrimary
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showContextTransparencyDialog = false
                            onOpenAiSettings()
                        }
                    ) {
                        Text(
                            text = "AI Settings",
                            style = typography.uiMedium,
                            color = colors.textSecondary
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showContextTransparencyDialog = false }) {
                        Text(
                            text = "Got it",
                            style = typography.uiMedium,
                            color = colors.accentPrimary
                        )
                    }
                }
            )
        }
    }
}

@Composable
internal fun AiDisclosureConsentCard(
    onAccept: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ai_disclosure_card"),
        shape = LaterboxShapeTokens.Card,
        color = colors.surfacePrimary,
        border = BorderStroke(spacing.hairline, colors.accentPrimary.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                Icon(
                    painter = painterResource(id = LaterboxIcons.Sparkles),
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Remote AI Privacy Notice",
                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
            }
            Text(
                text = "Your prompts and relevant saved link metadata are processed remotely to generate replies and voice transcriptions, and you can turn this off anytime in Settings.",
                style = typography.bodySecondary.copy(fontSize = 13.sp),
                color = colors.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LaterboxPrimaryButton(
                    text = "Accept & Continue",
                    onClick = onAccept,
                    modifier = Modifier.testTag("accept_ai_disclosure_button")
                )
                Text(
                    text = "Reminders & AI settings",
                    style = typography.metaText.copy(fontWeight = FontWeight.Medium),
                    color = colors.accentPrimary,
                    modifier = Modifier
                        .clip(LaterboxShapeTokens.Button)
                        .clickable(role = Role.Button, onClick = onOpenSettings)
                        .padding(horizontal = spacing.sm, vertical = spacing.xs)
                )
            }
        }
    }
}

internal val ASSISTANT_STARTER_PROMPT_POOL: List<String> = listOf(
    "Summarize what I saved recently",
    "What's on my Watchlist tonight?",
    "Find my unread videos",
    "Check my active downloads",
    "Recommend a movie based on my history",
    "Extract a YouTube transcript for me",
    "Find a sci-fi series to watch",
    "Which links have upcoming reminders?",
    "Help organize my saved articles",
    "Resume what I was watching",
    "Search my saved links for design notes",
    "What are my top-rated Watchlist picks?",
    "Find a short movie for tonight",
    "Show my recently saved links",
    "Why did a download fail?"
)

internal fun selectStarterPromptsForSeed(seed: Int): List<String> {
    val poolSize = ASSISTANT_STARTER_PROMPT_POOL.size
    val start = (Math.floorMod(seed, 3) * 5) % poolSize
    return List(5) { offset ->
        ASSISTANT_STARTER_PROMPT_POOL[(start + offset) % poolSize]
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatEmptyStarter(
    assistantEnabled: Boolean,
    aiDisclosureAccepted: Boolean,
    attachedContext: com.laterbox.app.ai.AssistantContextPayload?,
    newChatRotationSeed: Int,
    onQuickPromptClick: (String) -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    val starterPrompts = remember(attachedContext, newChatRotationSeed) {
        when (attachedContext?.kind) {
            com.laterbox.app.ai.AssistantContextKind.ARTICLE -> listOf(
                "Summarize the key takeaways",
                "Explain the main argument simply",
                "What action items are here?"
            )
            com.laterbox.app.ai.AssistantContextKind.MEDIA -> listOf(
                "Give me a spoiler-free overview",
                "Should I watch this next?",
                "Recommend similar titles"
            )
            com.laterbox.app.ai.AssistantContextKind.COLLECTION -> listOf(
                "Summarize what's in this shelf",
                "How should I organize this?",
                "What should I read first?"
            )
            com.laterbox.app.ai.AssistantContextKind.SAVED_ITEM -> listOf(
                "Summarize this saved link",
                "Suggest a collection or reminder",
                "Pull out key insights"
            )
            com.laterbox.app.ai.AssistantContextKind.TRANSCRIPT -> listOf(
                "Pull the 3 main takeaways",
                "Explain the key points simply",
                "What topics are covered here?"
            )
            null -> selectStarterPromptsForSeed(newChatRotationSeed)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = spacing.base, vertical = spacing.lg)
            .testTag("chat_empty_starter"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            painter = painterResource(id = LaterboxIcons.Sparkles),
            contentDescription = null,
            tint = colors.accentPrimary,
            modifier = Modifier.size(32.dp)
        )
        Spacer(modifier = Modifier.height(spacing.sm))
        if (attachedContext != null) {
            Text(
                text = "ASKING ABOUT ${attachedContext.kind.displayLabel.uppercase()}",
                style = typography.metadataMono,
                color = colors.accentPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(spacing.xxs))
            Text(
                text = attachedContext.title,
                style = typography.editorialTitle,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            attachedContext.subtitle?.let { sub ->
                Spacer(modifier = Modifier.height(spacing.xxs))
                Text(
                    text = sub,
                    style = typography.labelMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Text(
                text = "Ask Laterbox anything",
                style = typography.editorialTitle,
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = "Catch up on your saves, discuss movies & shows, study transcripts, or brainstorm ideas.",
                style = typography.bodySecondary,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )
        }
        Spacer(modifier = Modifier.height(spacing.md))

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_starter_prompts"),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            maxLines = 3
        ) {
            starterPrompts.forEach { prompt ->
                StarterChip(
                    label = prompt,
                    enabled = assistantEnabled && aiDisclosureAccepted,
                    onClick = { onQuickPromptClick(prompt) }
                )
            }
        }
    }
}

@Composable
private fun ChatHistorySidePanel(
    conversations: List<com.laterbox.app.data.local.entity.ChatConversationEntity>,
    activeConversationId: String?,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectConversation: (String) -> Unit,
    onNewChat: () -> Unit,
    onRenameConversation: (id: String, currentTitle: String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onOpenAssistantInfo: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Surface(
        color = colors.surfaceElevated,
        border = BorderStroke(spacing.hairline, colors.borderSubtle),
        shadowElevation = 12.dp,
        modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth(0.84f)
            .testTag("chat_history_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                .padding(horizontal = spacing.base, vertical = spacing.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "History",
                    style = typography.editorialTitle,
                    color = colors.textPrimary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LaterboxIconButton(
                        iconRes = LaterboxIcons.Chat,
                        contentDescription = "New chat",
                        onClick = onNewChat
                    )
                    LaterboxIconButton(
                        iconRes = LaterboxIcons.Close,
                        contentDescription = "Close history",
                        onClick = onClose,
                        modifier = Modifier.testTag("chat_history_close_button")
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.sm))

            // Debounced persisted conversation search (titles + message content)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surfacePrimary)
                    .border(spacing.hairline, colors.borderSubtle, RoundedCornerShape(10.dp))
                    .padding(horizontal = spacing.sm),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Search),
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search conversations…",
                                style = typography.bodySecondary,
                                color = colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = typography.bodyPrimary.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.accentPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_history_search_input")
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            painter = painterResource(LaterboxIcons.Close),
                            contentDescription = "Clear history search",
                            tint = colors.textSecondary,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable(role = Role.Button, onClick = { onSearchQueryChange("") })
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.sm))

            if (conversations.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) "No matching conversations" else "No conversations yet",
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("chat_history_list"),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    items(conversations.size, key = { idx -> conversations[idx].id }) { idx ->
                        val conv = conversations[idx]
                        val isActive = conv.id == activeConversationId
                        Surface(
                            onClick = { onSelectConversation(conv.id) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isActive) colors.accentContainer.copy(alpha = 0.65f) else colors.surfacePrimary,
                            border = BorderStroke(
                                spacing.hairline,
                                if (isActive) colors.accentPrimary.copy(alpha = 0.45f) else colors.borderSubtle
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_history_item_${conv.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = spacing.sm, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = conv.title.ifBlank { "New conversation" },
                                        style = typography.uiMedium.copy(
                                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
                                        ),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    conv.lastMessagePreview?.takeIf { it.isNotBlank() }?.let { preview ->
                                        Text(
                                            text = preview,
                                            style = typography.metaText,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                var menuExpanded by remember(conv.id) { mutableStateOf(false) }
                                Box {
                                    LaterboxIconButton(
                                        iconRes = LaterboxIcons.MoreVertical,
                                        contentDescription = "Conversation options",
                                        onClick = { menuExpanded = true },
                                        modifier = Modifier.testTag("chat_history_more_${conv.id}")
                                    )
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false },
                                        containerColor = colors.surfaceElevated
                                    ) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "Rename",
                                                    style = typography.uiMedium,
                                                    color = colors.textPrimary
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                onRenameConversation(conv.id, conv.title)
                                            },
                                            modifier = Modifier.testTag("chat_history_rename_${conv.id}")
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "Delete",
                                                    style = typography.uiMedium,
                                                    color = colors.statusDanger
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                onDeleteConversation(conv.id)
                                            },
                                            modifier = Modifier.testTag("chat_history_delete_${conv.id}")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.sm))
            androidx.compose.material3.HorizontalDivider(
                thickness = spacing.hairline,
                color = colors.borderSubtle
            )
            Spacer(modifier = Modifier.height(spacing.xs))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = onOpenAssistantInfo,
                    modifier = Modifier.testTag("chat_action_assistant_info")
                ) {
                    Text(
                        text = "Assistant Info",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onOpenSettings)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("chat_history_settings_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Settings),
                        contentDescription = "Assistant Settings",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Settings",
                        style = typography.uiMedium,
                        color = colors.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun StarterChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(LaterboxShapeTokens.Chip)
            .background(colors.surfacePrimary)
            .border(spacing.hairline, colors.borderSubtle, LaterboxShapeTokens.Chip)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = typography.labelMedium,
            color = if (enabled) colors.textPrimary else colors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatMessageBubble(
    message: ChatMessageEntity,
    displayedContent: String,
    isStreamingThis: Boolean,
    isAnyStreaming: Boolean,
    hasPrecedingUserPrompt: Boolean,
    onRetry: () -> Unit,
    onActionClick: (ChatAction) -> Unit,
    onMarkdownLinkClick: ((String) -> Unit)?,
    onTrackedActionClick: ((messageId: String, tracked: TrackedChatAction) -> Unit)? = null,
    onMessageCopied: (() -> Unit)? = null,
    isTtsLoading: Boolean = false,
    isTtsPlaying: Boolean = false,
    onReadAloudClick: ((messageId: String, content: String) -> Unit)? = null,
    sources: List<com.laterbox.app.ai.AssistantResponseSource> = emptyList(),
    userAttachments: UserMessageAttachments? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val clipboard = LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val toastController = com.laterbox.app.ui.components.LocalLaterboxToastController.current
    val isUser = message.role == ChatRole.USER.name
    val visibleBubbleContent = remember(displayedContent, isUser) {
        if (isUser) stripTransportMetadataForDisplay(displayedContent)
        else sanitizeAssistantProseForDisplay(displayedContent)
    }

    val trackedActions = remember(message.actionsJson) {
        AssistantActionHandler.fromTrackedJsonList(message.actionsJson)
    }
    val hasBlockingMutatingAction = remember(trackedActions) {
        trackedActions.any { item ->
            item.action.category == ActionCategory.STATE_CHANGING &&
                (item.status == ChatActionStatus.EXECUTED || item.status == ChatActionStatus.AUTO_EXECUTING)
        }
    }
    val canCopy = !isUser && !isStreamingThis && visibleBubbleContent.isNotBlank()
    val canRetry = !isUser && !isStreamingThis && hasPrecedingUserPrompt && !hasBlockingMutatingAction
    val canReadAloud = !isUser && !isStreamingThis && visibleBubbleContent.isNotBlank() && onReadAloudClick != null

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier.widthIn(max = if (isUser) 312.dp else 348.dp),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
        ) {
            if (isUser && userAttachments != null && !userAttachments.isEmpty) {
                UserMessageAttachmentsRow(attachments = userAttachments)
            }
            val userBubbleColor = if (colors.isDark) Color(0xFF9E4424) else colors.accentPrimary
            Surface(
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = if (isUser) 18.dp else 4.dp,
                    bottomEnd = if (isUser) 4.dp else 18.dp
                ),
                color = if (isUser) userBubbleColor else colors.surfacePrimary,
                border = if (isUser) null else BorderStroke(spacing.hairline, colors.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = if (isUser) 14.dp else 15.dp,
                        vertical = if (isUser) 10.dp else 12.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isStreamingThis && visibleBubbleContent.isBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.5.dp,
                                color = colors.accentPrimary
                            )
                            Text(
                                text = "Thinking…",
                                style = typography.bodySecondary,
                                color = colors.textSecondary
                            )
                        }
                    } else if (visibleBubbleContent.isNotBlank()) {
                        MarkdownText(
                            markdown = visibleBubbleContent,
                            isUserMessage = isUser,
                            isStreaming = isStreamingThis,
                            selectable = !isStreamingThis,
                            onLinkClick = onMarkdownLinkClick
                        )
                    } else if (!isUser && sources.isEmpty() &&
                        message.status != ChatMessageStatus.FAILED.name &&
                        message.status != ChatMessageStatus.CANCELLED.name
                    ) {
                        Text(
                            text = "Couldn't generate a reply. Tap Retry to try again.",
                            style = typography.bodySecondary.copy(fontSize = 13.sp),
                            color = colors.textSecondary
                        )
                    }

                    if (!isUser && !isStreamingThis && sources.isNotEmpty()) {
                        AssistantResponseSourcesSection(
                            messageId = message.id,
                            sources = sources,
                            onOpenTitle = { providerId, titleId, title ->
                                onActionClick(
                                    ChatAction.OpenMovieDetail(
                                        providerId = providerId,
                                        titleId = titleId,
                                        title = title
                                    )
                                )
                            },
                            onOpenLink = { url -> onMarkdownLinkClick?.invoke(url) }
                        )
                    }

                    if (message.status == ChatMessageStatus.CANCELLED.name) {
                        Text(
                            text = if (visibleBubbleContent.isBlank()) {
                                message.errorMessage ?: "Stopped before response started."
                            } else {
                                "Stopped"
                            },
                            style = typography.metaText.copy(fontSize = 11.sp),
                            color = colors.textTertiary
                        )
                    }

                    if (message.status == ChatMessageStatus.FAILED.name) {
                        Text(
                            text = message.errorMessage ?: "Couldn't complete response.",
                            style = typography.bodySecondary.copy(fontSize = 12.sp),
                            color = colors.statusDanger
                        )
                    }
                }
            }

            if (!isUser && trackedActions.isNotEmpty() && !isStreamingThis) {
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    trackedActions.forEach { tracked ->
                        val action = tracked.action
                        val isInteractive = tracked.status == ChatActionStatus.PROPOSED ||
                            tracked.status == ChatActionStatus.AWAITING_APPROVAL
                        val chipBg = when (tracked.status) {
                            ChatActionStatus.PROPOSED,
                            ChatActionStatus.AWAITING_APPROVAL,
                            ChatActionStatus.AUTO_EXECUTING -> colors.accentContainer
                            ChatActionStatus.EXECUTED,
                            ChatActionStatus.DENIED -> colors.surfaceSecondary
                            ChatActionStatus.FAILED -> colors.statusDanger.copy(alpha = 0.1f)
                        }
                        val chipBorder = when (tracked.status) {
                            ChatActionStatus.PROPOSED,
                            ChatActionStatus.AWAITING_APPROVAL -> colors.accentPrimary.copy(alpha = 0.35f)
                            ChatActionStatus.AUTO_EXECUTING -> colors.accentPrimary.copy(alpha = 0.25f)
                            ChatActionStatus.EXECUTED,
                            ChatActionStatus.DENIED -> colors.borderSubtle
                            ChatActionStatus.FAILED -> colors.statusDanger.copy(alpha = 0.35f)
                        }
                        val chipTextColor = when (tracked.status) {
                            ChatActionStatus.PROPOSED,
                            ChatActionStatus.AWAITING_APPROVAL,
                            ChatActionStatus.AUTO_EXECUTING -> colors.accentPrimary
                            ChatActionStatus.EXECUTED -> colors.textSecondary
                            ChatActionStatus.DENIED -> colors.textTertiary
                            ChatActionStatus.FAILED -> colors.statusDanger
                        }
                        val chipLabel = when (tracked.status) {
                            ChatActionStatus.PROPOSED -> action.label
                            ChatActionStatus.AWAITING_APPROVAL -> "Approve · ${action.label}"
                            ChatActionStatus.AUTO_EXECUTING -> "Running · ${action.label}"
                            ChatActionStatus.EXECUTED -> "Done · ${action.label}"
                            ChatActionStatus.FAILED -> "Failed · ${action.label}"
                            ChatActionStatus.DENIED -> "Declined · ${action.label}"
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(LaterboxShapeTokens.Chip)
                                .background(chipBg)
                                .border(spacing.hairline, chipBorder, LaterboxShapeTokens.Chip)
                                .let { base ->
                                    if (isInteractive) {
                                        base.clickable(role = Role.Button) {
                                            if (onTrackedActionClick != null) {
                                                onTrackedActionClick(message.id, tracked)
                                            } else {
                                                onActionClick(action)
                                            }
                                        }
                                    } else {
                                        base
                                    }
                                }
                                .testTag("chat_action_${tracked.status.name.lowercase()}_${tracked.actionId}")
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            when (tracked.status) {
                                ChatActionStatus.AUTO_EXECUTING -> CircularProgressIndicator(
                                    modifier = Modifier.size(11.dp),
                                    strokeWidth = 1.5.dp,
                                    color = chipTextColor
                                )
                                ChatActionStatus.EXECUTED -> Icon(
                                    painter = painterResource(id = LaterboxIcons.Check),
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = colors.statusSuccess
                                )
                                ChatActionStatus.FAILED,
                                ChatActionStatus.DENIED -> Icon(
                                    painter = painterResource(id = LaterboxIcons.Close),
                                    contentDescription = null,
                                    modifier = Modifier.size(11.dp),
                                    tint = chipTextColor
                                )
                                else -> Unit
                            }
                            Text(
                                text = chipLabel,
                                style = typography.metaText.copy(
                                    fontSize = 12.sp,
                                    fontWeight = if (isInteractive) FontWeight.Medium else FontWeight.Normal
                                ),
                                color = chipTextColor
                            )
                        }
                    }
                }
            }

            if (canCopy || canRetry || canReadAloud) {
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag("chat_quick_actions_${message.id}")
                ) {
                    if (canReadAloud) {
                        val readLabel = when {
                            isTtsLoading -> "Loading…"
                            isTtsPlaying -> "Stop"
                            else -> "Read aloud"
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(LaterboxShapeTokens.Chip)
                                .background(
                                    if (isTtsPlaying) colors.accentContainer
                                    else colors.surfaceSecondary.copy(alpha = 0.72f)
                                )
                                .clickable(role = Role.Button) {
                                    onReadAloudClick?.invoke(message.id, displayedContent)
                                }
                                .testTag("chat_quick_read_aloud_${message.id}")
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            if (isTtsLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(11.dp),
                                    strokeWidth = 1.5.dp,
                                    color = colors.accentPrimary
                                )
                            } else {
                                Icon(
                                    painter = painterResource(
                                        id = if (isTtsPlaying) LaterboxIcons.Stop else LaterboxIcons.Play
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = if (isTtsPlaying) colors.accentPrimary else colors.textSecondary
                                )
                            }
                            Text(
                                text = readLabel,
                                style = typography.metaText.copy(
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = if (isTtsPlaying) colors.accentPrimary else colors.textSecondary
                            )
                        }
                    }
                    if (canCopy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(LaterboxShapeTokens.Chip)
                                .background(colors.surfaceSecondary.copy(alpha = 0.72f))
                                .clickable(role = Role.Button) {
                                    clipboard.setText(AnnotatedString(displayedContent))
                                    if (onMessageCopied != null) {
                                        onMessageCopied()
                                    } else {
                                        com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                                            context = context,
                                            message = "Copied",
                                            variant = com.laterbox.app.ui.components.LaterboxToastVariant.SUCCESS,
                                            controller = toastController
                                        )
                                    }
                                }
                                .testTag("chat_quick_copy_${message.id}")
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                painter = painterResource(id = LaterboxIcons.Copy),
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = colors.textSecondary
                            )
                            Text(
                                text = "Copy",
                                style = typography.metaText.copy(
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textSecondary
                            )
                        }
                    }
                    if (canRetry) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(LaterboxShapeTokens.Chip)
                                .background(colors.surfaceSecondary.copy(alpha = 0.72f))
                                .let { base ->
                                    if (!isAnyStreaming) base.clickable(role = Role.Button, onClick = onRetry) else base
                                }
                                .testTag("chat_quick_retry_${message.id}")
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                painter = painterResource(id = LaterboxIcons.Refresh),
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = if (!isAnyStreaming) colors.textSecondary else colors.textTertiary
                            )
                            Text(
                                text = "Retry",
                                style = typography.metaText.copy(
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = if (!isAnyStreaming) colors.textSecondary else colors.textTertiary
                            )
                        }
                    }
                }
            }
        }
    }
}

private val LEAKED_BRACKET_ID_REGEX = Regex(
    """\s*\[(?:providerId|titleId|linkId|taskId|assetId|collectionId)\s*=[^\]]*]""",
    RegexOption.IGNORE_CASE
)
private val LEAKED_PAREN_ID_REGEX = Regex(
    """\s*\((?:(?:providerId|titleId|linkId|taskId|assetId|collectionId)\s*[:=][^)]*)\)""",
    RegexOption.IGNORE_CASE
)
private val LEAKED_INLINE_ID_REGEX = Regex(
    """\b(?:providerId|titleId|linkId|taskId|assetId|collectionId)\s*[:=]\s*['"]?[A-Za-z0-9_:\-]+['"]?""",
    RegexOption.IGNORE_CASE
)
private val LEAKED_PROVIDER_BRAND_REGEX = Regex("""\b(?:MovieBox|TVMaze|TVmaze|TMDB)\b""")
private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")

internal fun sanitizeAssistantProseForDisplay(raw: String): String {
    if (raw.isEmpty()) return raw
    return raw
        .replace(LEAKED_BRACKET_ID_REGEX, "")
        .replace(LEAKED_PAREN_ID_REGEX, "")
        .replace(LEAKED_INLINE_ID_REGEX, "")
        .replace(LEAKED_PROVIDER_BRAND_REGEX, "Laterbox")
        .replace(MULTI_SPACE_REGEX, " ")
}
