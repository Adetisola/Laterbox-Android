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
    translucent: Boolean = true,
    hazeState: dev.chrisbanes.haze.HazeState? = null,
    titleContent: (@Composable () -> Unit)? = null,
    extraLeadingActions: (@Composable RowScope.() -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    val festiveState = com.laterbox.app.festive.LocalFestiveExperienceState.current
    val festiveSurfaceActive = com.laterbox.app.festive.LocalFestiveSurfaceActive.current
    val showHeaderFrost = translucent && festiveSurfaceActive && festiveState.isFrostedHeaderEnabled

    val chromeModifier = if (translucent) {
        Modifier.laterboxFrostedChrome(
            hazeState = hazeState,
            baseColor = colors.surfacePrimary,
            isDark = colors.isDark
        )
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(chromeModifier)
            .let { mod ->
                with(com.laterbox.app.festive.FestiveHeaderFrostHelper) {
                    mod.applyFrost(showHeaderFrost, colors.isDark)
                }
            }
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.base, vertical = spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (titleContent != null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = spacing.xs),
                contentAlignment = Alignment.CenterStart
            ) {
                titleContent()
            }
        } else {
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
                    iconRes = LaterboxIcons.Settings,
                    contentDescription = "Settings",
                    onClick = onSettingsClick,
                    modifier = Modifier.testTag("top_bar_settings_button")
                )
            }
        }
    }
    if (translucent) {
        androidx.compose.material3.HorizontalDivider(
            thickness = spacing.hairline,
            color = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.50f else 0.68f)
        )
    }
    }
}

/**
 * Shared enlarged Laterbox brand lockup (logo mark + Newsreader wordmark) used across
 * Watch, Downloads, Profile, Inbox, and Home's cold-start intro header.
 */
@Composable
fun LaterboxBrandLockup(
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val markSize = if (compact) 34.dp else 40.dp
    val cornerRadius = if (compact) 9.dp else 10.dp
    val wordmarkSize = if (compact) 23.sp else 25.sp
    val wordmarkLineHeight = if (compact) 27.sp else 29.sp

    Row(
        modifier = modifier.testTag("laterbox_brand_lockup"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
    ) {
        com.laterbox.app.festive.FestiveLaterboxBrandMark(
            markSize = markSize,
            cornerRadius = cornerRadius,
            imageTestTag = "laterbox_brand_mark",
        )
        com.laterbox.app.festive.FestiveRotatingHeaderLabel(
            primaryText = "Laterbox",
            primaryStyle = typography.editorialDisplay.copy(
                fontSize = wordmarkSize,
                lineHeight = wordmarkLineHeight,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                letterSpacing = (-0.35).sp
            ),
            includeChristmasGreeting = true,
            primaryTestTag = "laterbox_brand_wordmark",
        )
    }
}

/**
 * Branded top header for Watch, Downloads, and Profile:
 * - Left: Enlarged Laterbox logo mark + editorial wordmark.
 * - Right: destination-specific actions (e.g. Search + Notifications for Watch/Downloads;
 *   Notifications + gear Settings for Profile).
 * - Genuine translucent frosted backdrop blur matching the docked bottom bar chrome.
 */
@Composable
fun LaterboxBrandedTopBar(
    modifier: Modifier = Modifier,
    translucent: Boolean = true,
    hazeState: dev.chrisbanes.haze.HazeState? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = LaterboxTheme.colors
    val spacing = LaterboxTheme.spacing

    val festiveState = com.laterbox.app.festive.LocalFestiveExperienceState.current
    val festiveSurfaceActive = com.laterbox.app.festive.LocalFestiveSurfaceActive.current
    val showHeaderFrost = translucent && festiveSurfaceActive && festiveState.isFrostedHeaderEnabled

    val chromeModifier = if (translucent) {
        Modifier.laterboxFrostedChrome(
            hazeState = hazeState,
            baseColor = colors.surfacePrimary,
            isDark = colors.isDark
        )
    } else {
        Modifier.background(colors.backgroundPrimary)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(chromeModifier)
            .let { mod ->
                with(com.laterbox.app.festive.FestiveHeaderFrostHelper) {
                    mod.applyFrost(showHeaderFrost, colors.isDark)
                }
            }
            .testTag("laterbox_branded_top_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.base, vertical = spacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LaterboxBrandLockup(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(end = spacing.xs)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                content = actions
            )
        }
        if (translucent) {
            androidx.compose.material3.HorizontalDivider(
                thickness = spacing.hairline,
                color = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.55f else 0.72f)
            )
        }
    }
}

/**
 * Shared floating frosted top header for child screens (Watchlist, Liked Titles, Viewing History)
 * providing a back button, title/optional subtitle, trailing actions, and genuine Haze backdrop blur
 * matching [LaterboxPrimaryTopBar], [LaterboxBrandedTopBar], and [LaterboxDockedBottomBar].
 */
@Composable
fun LaterboxFrostedChildTopBar(
    title: String,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    titleStyle: androidx.compose.ui.text.TextStyle? = null,
    backButtonTestTag: String? = null,
    hazeState: dev.chrisbanes.haze.HazeState? = null,
    translucent: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    val chromeModifier = if (translucent) {
        Modifier.laterboxFrostedChrome(
            hazeState = hazeState,
            baseColor = colors.surfacePrimary,
            isDark = colors.isDark
        )
    } else {
        Modifier.background(colors.backgroundPrimary)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(chromeModifier)
            .testTag("laterbox_frosted_child_top_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.base, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LaterboxIconButton(
                iconRes = LaterboxIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = onBackClick,
                modifier = if (!backButtonTestTag.isNullOrBlank()) {
                    Modifier.testTag(backButtonTestTag)
                } else {
                    Modifier
                }
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = titleStyle ?: typography.titleLarge,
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                content = actions
            )
        }
        if (translucent) {
            androidx.compose.material3.HorizontalDivider(
                thickness = spacing.hairline,
                color = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.50f else 0.68f)
            )
        }
    }
}


