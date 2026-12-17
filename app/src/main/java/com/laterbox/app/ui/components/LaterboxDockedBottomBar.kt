package com.laterbox.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.laterbox.app.movies.ui.LaterboxImageRequests
import com.laterbox.app.ui.theme.LaterboxMotion
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion

enum class DockedNavDestination(
    val label: String,
    @DrawableRes val iconRes: Int
) {
    HOME("Home", LaterboxIcons.Home),
    INBOX("Inbox", LaterboxIcons.Inbox),
    WATCH("Watch", LaterboxIcons.Movies),
    PROFILE("Profile", LaterboxIcons.User)
}

enum class DockedContextualAction(
    val label: String,
    @DrawableRes val iconRes: Int,
    val testTag: String
) {
    DOWNLOADS("Downloads", LaterboxIcons.Download, "docked_bottom_bar_action_downloads"),
    WATCHLIST("Watchlist", LaterboxIcons.Bookmark, "docked_bottom_bar_action_watchlist")
}

/**
 * Translucent frosted chrome bottom navigation dock for Laterbox:
 * - Primary destinations: Home, Inbox, Watch, Profile.
 * - Contextually expands icon-only sub-actions beside Watch (Downloads, Watchlist)
 *   and beside Inbox (Downloads), grouped closer to their parent tab.
 * - Dot-only alert indicators (no numeric badges):
 *   - Downloads dot: shown when [hasActiveDownloads] is true.
 *   - Watch dot: shown when Watch is collapsed with active downloads OR when [hasNewEpisodes] is true.
 * - Renders signed-in user avatar in the Profile tab when [profilePhotoUrl] is present.
 * - Coexists flush beneath the in-app MiniPlayerBar and owns bottom system nav insets via [ownNavigationBarInsets].
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun LaterboxDockedBottomBar(
    currentDestination: DockedNavDestination,
    onDestinationSelected: (DockedNavDestination) -> Unit,
    modifier: Modifier = Modifier,
    activeContextualAction: DockedContextualAction? = null,
    onContextualActionSelected: (DockedContextualAction) -> Unit = {},
    hasActiveDownloads: Boolean = false,
    hasNewEpisodes: Boolean = false,
    profilePhotoUrl: String? = null,
    showWatchTab: Boolean = true,
    ownNavigationBarInsets: Boolean = true,
    hazeState: dev.chrisbanes.haze.HazeState? = LocalLaterboxHazeState.current,
    showAssistantLip: Boolean = false,
    isAssistantHudExpanded: Boolean = false,
    onAssistantLipTap: (() -> Unit)? = null,
    onAssistantLipLongPress: (() -> Unit)? = null,
    onAssistantLipDragExpand: (() -> Unit)? = null,
    onAssistantLipDragCollapse: (() -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val reducedMotion = rememberReducedMotion()

    val visibleDestinations = remember(showWatchTab) {
        if (showWatchTab) {
            DockedNavDestination.entries
        } else {
            DockedNavDestination.entries.filterNot { it == DockedNavDestination.WATCH }
        }
    }

    // Single coordinated transition driving both parent cluster weights and contextual item
    // outward reveal so all surrounding destinations reposition fluidly in lockstep.
    val dockTransition = androidx.compose.animation.core.updateTransition(
        targetState = currentDestination,
        label = "docked_nav_transition"
    )
    val watchExpansion by dockTransition.animateFloat(
        transitionSpec = {
            if (targetState == DockedNavDestination.WATCH) {
                LaterboxMotion.spatialExpandSpec(reducedMotion = reducedMotion)
            } else {
                LaterboxMotion.spatialCollapseSpec(reducedMotion = reducedMotion)
            }
        },
        label = "watch_cluster_expansion"
    ) { dest ->
        if (dest == DockedNavDestination.WATCH) 1f else 0f
    }
    val inboxExpansion by dockTransition.animateFloat(
        transitionSpec = {
            if (targetState == DockedNavDestination.INBOX) {
                LaterboxMotion.spatialExpandSpec(reducedMotion = reducedMotion)
            } else {
                LaterboxMotion.spatialCollapseSpec(reducedMotion = reducedMotion)
            }
        },
        label = "inbox_cluster_expansion"
    ) { dest ->
        if (dest == DockedNavDestination.INBOX) 1f else 0f
    }

    val topSheen = remember(colors.surfaceElevated, colors.isDark) {
        Brush.verticalGradient(
            colors = listOf(
                colors.surfaceElevated.copy(alpha = if (colors.isDark) 0.18f else 0.28f),
                Color.Transparent
            )
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (showAssistantLip && !isAssistantHudExpanded) {
            AssistantDockLip(
                isExpanded = false,
                onTap = { onAssistantLipTap?.invoke() },
                onLongPress = { onAssistantLipLongPress?.invoke() },
                onDragExpand = { onAssistantLipDragExpand?.invoke() ?: onAssistantLipTap?.invoke() },
                onDragCollapse = { onAssistantLipDragCollapse?.invoke() ?: onAssistantLipTap?.invoke() }
            )
        }
        val festiveState = com.laterbox.app.festive.LocalFestiveExperienceState.current
        val festiveSurfaceActive = com.laterbox.app.festive.LocalFestiveSurfaceActive.current
        val showDockFrost = festiveSurfaceActive && festiveState.isFrostedDockEnabled

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .laterboxFrostedChrome(
                    hazeState = hazeState,
                    baseColor = colors.surfacePrimary,
                    isDark = colors.isDark
                )
                .let { mod ->
                    with(com.laterbox.app.festive.FestiveDockFrostHelper) {
                        mod.applyFrost(showDockFrost, colors.isDark)
                    }
                }
                .testTag("laterbox_docked_bottom_bar")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(topSheen)
                    .let { mod ->
                        if (ownNavigationBarInsets) {
                            mod.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                        } else {
                            mod
                        }
                    }
            ) {
                HorizontalDivider(
                    thickness = LaterboxTheme.spacing.hairline,
                    color = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.60f else 0.75f)
                )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleDestinations.forEach { destination ->
                    val isSelected = destination == currentDestination
                    val showWatchDot = destination == DockedNavDestination.WATCH &&
                        ((hasActiveDownloads && !isSelected) || hasNewEpisodes)

                    when (destination) {
                        DockedNavDestination.WATCH -> {
                            val clamped = watchExpansion.coerceIn(0f, 1f)
                            val clusterWeight = 1f + (1.35f * clamped)
                            val clusterBg = colors.surfaceSecondary.copy(
                                alpha = (if (colors.isDark) 0.55f else 0.70f) * clamped
                            )
                            Row(
                                modifier = Modifier
                                    .weight(clusterWeight)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(clusterBg)
                                    .padding(horizontal = (2f * clamped).dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                PrimaryDockItem(
                                    destination = destination,
                                    isSelected = isSelected && activeContextualAction == null,
                                    isParentSelected = isSelected,
                                    showAlertDot = showWatchDot,
                                    alertDescription = when {
                                        hasNewEpisodes && hasActiveDownloads && !isSelected ->
                                            "${destination.label}, new episodes and active downloads"
                                        hasNewEpisodes -> "${destination.label}, new episodes available"
                                        hasActiveDownloads && !isSelected -> "${destination.label}, active downloads"
                                        else -> destination.label
                                    },
                                    profilePhotoUrl = null,
                                    compactWidth = clamped > 0.25f,
                                    reducedMotion = reducedMotion,
                                    onClick = { onDestinationSelected(destination) },
                                    modifier = Modifier.weight(1f)
                                )
                                if (clamped > 0.01f) {
                                    Row(
                                        modifier = Modifier
                                            .width((92f * clamped).dp)
                                            .graphicsLayer {
                                                alpha = clamped
                                                translationX = -(1f - clamped) * 12.dp.toPx()
                                                scaleX = 0.86f + (0.14f * clamped)
                                                scaleY = 0.86f + (0.14f * clamped)
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        ContextualDockActionItem(
                                            action = DockedContextualAction.DOWNLOADS,
                                            selected = activeContextualAction == DockedContextualAction.DOWNLOADS,
                                            showAlertDot = hasActiveDownloads,
                                            reducedMotion = reducedMotion,
                                            onClick = { onContextualActionSelected(DockedContextualAction.DOWNLOADS) }
                                        )
                                        ContextualDockActionItem(
                                            action = DockedContextualAction.WATCHLIST,
                                            selected = activeContextualAction == DockedContextualAction.WATCHLIST,
                                            showAlertDot = false,
                                            reducedMotion = reducedMotion,
                                            onClick = { onContextualActionSelected(DockedContextualAction.WATCHLIST) }
                                        )
                                    }
                                }
                            }
                        }

                        DockedNavDestination.INBOX -> {
                            val clamped = inboxExpansion.coerceIn(0f, 1f)
                            val clusterWeight = 1f + (0.68f * clamped)
                            val clusterBg = colors.surfaceSecondary.copy(
                                alpha = (if (colors.isDark) 0.55f else 0.70f) * clamped
                            )
                            Row(
                                modifier = Modifier
                                    .weight(clusterWeight)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(clusterBg)
                                    .padding(horizontal = (2f * clamped).dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                PrimaryDockItem(
                                    destination = destination,
                                    isSelected = isSelected && activeContextualAction == null,
                                    isParentSelected = isSelected,
                                    showAlertDot = false,
                                    alertDescription = destination.label,
                                    profilePhotoUrl = null,
                                    compactWidth = clamped > 0.25f,
                                    reducedMotion = reducedMotion,
                                    onClick = { onDestinationSelected(destination) },
                                    modifier = Modifier.weight(1f)
                                )
                                if (clamped > 0.01f) {
                                    Box(
                                        modifier = Modifier
                                            .width((46f * clamped).dp)
                                            .graphicsLayer {
                                                alpha = clamped
                                                translationX = -(1f - clamped) * 10.dp.toPx()
                                                scaleX = 0.86f + (0.14f * clamped)
                                                scaleY = 0.86f + (0.14f * clamped)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        ContextualDockActionItem(
                                            action = DockedContextualAction.DOWNLOADS,
                                            selected = activeContextualAction == DockedContextualAction.DOWNLOADS,
                                            showAlertDot = hasActiveDownloads,
                                            reducedMotion = reducedMotion,
                                            onClick = { onContextualActionSelected(DockedContextualAction.DOWNLOADS) }
                                        )
                                    }
                                }
                            }
                        }

                        else -> {
                            PrimaryDockItem(
                                destination = destination,
                                isSelected = isSelected,
                                isParentSelected = isSelected,
                                showAlertDot = false,
                                alertDescription = destination.label,
                                profilePhotoUrl = if (destination == DockedNavDestination.PROFILE) profilePhotoUrl else null,
                                compactWidth = false,
                                reducedMotion = reducedMotion,
                                onClick = { onDestinationSelected(destination) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

/**
 * Shared Assistant tab-lip that attaches flush to the top edge of the dock background when
 * collapsed and moves up attached directly to the top edge of the expanded Assistant composer.
 * Uses rounded top corners with sharp flat bottom corners and theme-consistent surface tokens.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AssistantDockLip(
    isExpanded: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDragExpand: () -> Unit,
    onDragCollapse: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val lipContainerColor = colors.surfaceElevated
    val lipContentColor = colors.textPrimary
    val lipBorderColor = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.75f else 0.85f)
    val lipShape = RoundedCornerShape(
        topStart = 12.dp,
        topEnd = 12.dp,
        bottomStart = 0.dp,
        bottomEnd = 0.dp
    )
    var dragAccumulator by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .size(width = 72.dp, height = 36.dp)
            .pointerInput(isExpanded) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulator = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragAccumulator += dragAmount
                    },
                    onDragEnd = {
                        if (dragAccumulator < -24f && !isExpanded) {
                            onDragExpand()
                        } else if (dragAccumulator > 24f && isExpanded) {
                            onDragCollapse()
                        }
                        dragAccumulator = 0f
                    },
                    onDragCancel = { dragAccumulator = 0f }
                )
            }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = if (isExpanded) "Collapse Laterbox Assistant" else "Expand Laterbox Assistant",
                onLongClickLabel = "Open full Laterbox Assistant",
                onClick = onTap,
                onLongClick = onLongPress
            )
            .semantics {
                contentDescription = if (isExpanded) {
                    "Collapse Laterbox Assistant"
                } else {
                    "Open Laterbox Assistant"
                }
            }
            .testTag("dock_assistant_lip"),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = lipShape,
            color = lipContainerColor,
            border = BorderStroke(0.75.dp, lipBorderColor),
            shadowElevation = 2.dp,
            modifier = Modifier
                .size(width = 48.dp, height = 22.dp)
                .testTag("dock_assistant_lip_surface")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(
                        id = if (isExpanded) LaterboxIcons.ChevronDown else LaterboxIcons.Sparkles
                    ),
                    contentDescription = null,
                    tint = lipContentColor,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun PrimaryDockItem(
    destination: DockedNavDestination,
    isSelected: Boolean,
    isParentSelected: Boolean,
    showAlertDot: Boolean,
    alertDescription: String,
    profilePhotoUrl: String?,
    compactWidth: Boolean,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    val iconTint by animateColorAsState(
        targetValue = if (isParentSelected) colors.accentPrimary else colors.textSecondary,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationMedium,
            reducedMotion = reducedMotion
        ),
        label = "docked_nav_icon_${destination.name}"
    )
    val labelColor by animateColorAsState(
        targetValue = if (isParentSelected) colors.textPrimary else colors.textSecondary,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationMedium,
            reducedMotion = reducedMotion
        ),
        label = "docked_nav_label_${destination.name}"
    )
    val indicatorBg by animateColorAsState(
        targetValue = if (isSelected) colors.accentContainer else Color.Transparent,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationShort,
            reducedMotion = reducedMotion
        ),
        label = "docked_nav_pill_${destination.name}"
    )

    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .heightIn(min = LaterboxTheme.spacing.minTouchTarget)
            .clip(LaterboxShapeTokens.Button)
            .selectable(
                selected = isParentSelected,
                interactionSource = interactionSource,
                indication = ripple(),
                role = Role.Tab,
                onClick = onClick
            )
            .semantics {
                contentDescription = alertDescription
            }
            .testTag("docked_bottom_bar_${destination.name.lowercase()}")
            .padding(vertical = 6.dp, horizontal = if (compactWidth) 4.dp else 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(indicatorBg)
                .padding(horizontal = if (compactWidth) 10.dp else 14.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                if (!profilePhotoUrl.isNullOrBlank()) {
                    val ringColor = if (isParentSelected) colors.accentPrimary else colors.borderSubtle
                    val avatarContext = LocalContext.current
                    val avatarRequest = remember(profilePhotoUrl) {
                        LaterboxImageRequests.avatar(avatarContext, profilePhotoUrl)
                    }
                    val fallbackIcon = painterResource(id = destination.iconRes)
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (isParentSelected) 1.5.dp else 1.dp,
                                color = ringColor,
                                shape = CircleShape
                            )
                            .testTag("docked_bottom_bar_profile_avatar"),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = avatarRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            placeholder = fallbackIcon,
                            error = fallbackIcon,
                            fallback = fallbackIcon,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                        )
                    }
                } else {
                    Icon(
                        painter = painterResource(id = destination.iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(21.dp),
                        tint = iconTint
                    )
                }

                if (showAlertDot) {
                    Box(
                        modifier = Modifier
                            .offset(x = 4.dp, y = (-2).dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.accentPrimary)
                            .border(1.5.dp, colors.surfacePrimary, CircleShape)
                            .testTag("docked_bottom_bar_dot_${destination.name.lowercase()}")
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = destination.label,
            style = typography.uiLabel.copy(
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = if (isParentSelected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = labelColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ContextualDockActionItem(
    action: DockedContextualAction,
    selected: Boolean,
    showAlertDot: Boolean,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val iconTint by animateColorAsState(
        targetValue = if (selected) colors.accentPrimary else colors.textSecondary,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationShort,
            reducedMotion = reducedMotion
        ),
        label = "docked_contextual_icon_${action.name}"
    )
    val pillBg by animateColorAsState(
        targetValue = if (selected) colors.accentContainer else Color.Transparent,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationShort,
            reducedMotion = reducedMotion
        ),
        label = "docked_contextual_bg_${action.name}"
    )
    val interactionSource = remember { MutableInteractionSource() }
    val a11yLabel = if (showAlertDot) {
        "${action.label}, active downloads"
    } else {
        action.label
    }

    Box(
        modifier = modifier
            .widthIn(min = LaterboxTheme.spacing.minTouchTarget)
            .heightIn(min = LaterboxTheme.spacing.minTouchTarget)
            .clip(RoundedCornerShape(12.dp))
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = ripple(),
                role = Role.Tab,
                onClick = onClick
            )
            .semantics {
                contentDescription = a11yLabel
            }
            .testTag(action.testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(pillBg)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(
                    painter = painterResource(id = action.iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = iconTint
                )
                if (showAlertDot) {
                    Box(
                        modifier = Modifier
                            .offset(x = 4.dp, y = (-2).dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.accentPrimary)
                            .border(1.5.dp, colors.surfacePrimary, CircleShape)
                            .testTag("${action.testTag}_dot")
                    )
                }
            }
        }
    }
}
