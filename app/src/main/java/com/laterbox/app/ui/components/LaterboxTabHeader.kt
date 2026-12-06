package com.laterbox.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.ui.theme.LaterboxTheme

/**
 * Shared top-level tab header used across primary Laterbox destinations
 * (Inbox, Collections, Movies & TV, Downloads, Archive) to guarantee consistent
 * spacing, menu button styling, typography, and right-aligned action buttons.
 */
@Composable
fun LaterboxTabHeader(
    title: String,
    subtitle: String? = null,
    onMenuClick: (() -> Unit)? = null,
    menuButtonTestTag: String? = null,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.base, vertical = spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (onMenuClick != null) {
                val menuModifier = if (!menuButtonTestTag.isNullOrBlank()) {
                    Modifier.testTag(menuButtonTestTag)
                } else {
                    Modifier
                }
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Menu,
                    contentDescription = "Open navigation menu",
                    onClick = onMenuClick,
                    modifier = menuModifier
                )
                Spacer(modifier = Modifier.width(spacing.sm))
            }
            Column {
                Text(
                    text = title,
                    style = typography.displayLarge,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = typography.metaText,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            content = actions
        )
    }
}

/**
 * Unified top bar for primary destinations (Home, Inbox, Watch, Collections)
 * exposing persistent Assistant, Notifications, Settings, and optional Quick Save (+)
 * without requiring a phone navigation drawer.
 */
@Composable
fun LaterboxPrimaryTopBar(
    title: String,
    subtitle: String? = null,
    onAssistantClick: (() -> Unit)? = null,
    onNotificationsClick: (() -> Unit)? = null,
    unreadNotificationsCount: Int = 0,
    onSettingsClick: (() -> Unit)? = null,
    onQuickSaveClick: (() -> Unit)? = null,
    showAssistant: Boolean = true,
    modifier: Modifier = Modifier,
    extraLeadingActions: (@Composable RowScope.() -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.base, vertical = spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val actionCount = listOf(
                onQuickSaveClick != null,
                showAssistant && onAssistantClick != null,
                onNotificationsClick != null,
                onSettingsClick != null,
                extraLeadingActions != null
            ).count { it }
            val hasSpace = title.contains(' ')
            val titleStyle = when {
                !hasSpace && title.length > 8 && actionCount >= 4 -> typography.editorialDisplay.copy(
                    fontSize = 21.sp,
                    lineHeight = 25.sp
                )
                title.length > 14 -> typography.editorialDisplay.copy(
                    fontSize = 22.sp,
                    lineHeight = 26.sp
                )
                else -> typography.editorialDisplay
            }
            Text(
                text = title,
                style = titleStyle,
                color = colors.textPrimary,
                maxLines = if (hasSpace) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = typography.metaText,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs)
        ) {
            extraLeadingActions?.invoke(this)

            if (onQuickSaveClick != null) {
                LaterboxQuickSaveButton(
                    onClick = onQuickSaveClick,
                    compact = true,
                    modifier = Modifier.testTag("top_bar_quick_save_button")
                )
            }

            if (showAssistant && onAssistantClick != null) {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Sparkles,
                    contentDescription = "Open Laterbox Assistant",
                    onClick = onAssistantClick,
                    tint = colors.accentPrimary,
                    modifier = Modifier.testTag("top_bar_assistant_button")
                )
            }

            if (onNotificationsClick != null) {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Bell,
                    contentDescription = if (unreadNotificationsCount > 0) {
                        "Notifications, $unreadNotificationsCount unread"
                    } else {
                        "Notifications"
                    },
                    onClick = onNotificationsClick,
                    badge = if (unreadNotificationsCount > 0) {
                        {
                            Box(
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentPrimary)
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.testTag("top_bar_notifications_button")
                )
            }

            if (onSettingsClick != null) {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.User,
                    contentDescription = "Account and settings",
                    onClick = onSettingsClick,
                    modifier = Modifier.testTag("top_bar_settings_button")
                )
            }
        }
    }
}
