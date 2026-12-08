package com.laterbox.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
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
    ownNavigationBarInsets: Boolean = true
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

    val translucentBase = if (colors.isDark) {
        colors.surfacePrimary.copy(alpha = 0.84f)
    } else {
        colors.surfacePrimary.copy(alpha = 0.86f)
    }
    val topSheen = Brush.verticalGradient(
        colors = listOf(
            colors.surfaceElevated.copy(alpha = if (colors.isDark) 0.24f else 0.34f),
            Color.Transparent
        )
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("laterbox_docked_bottom_bar"),
        color = translucentBase,
        shadowElevation = LaterboxTheme.elevations.flat,
        tonalElevation = 0.dp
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
                color = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.65f else 0.78f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 6.dp)
                    .animateContentSize(
                        animationSpec = LaterboxMotion.tweenSpec(
                            durationMillis = LaterboxMotion.durationMedium,
                            easing = LaterboxMotion.emphasizedDecelerate,
                            reducedMotion = reducedMotion
                        )
                    ),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleDestinations.forEach { destination ->
                    val isSelected = destination == currentDestination
                    val isWatchExpanded = destination == DockedNavDestination.WATCH && isSelected
                    val isInboxExpanded = destination == DockedNavDestination.INBOX && isSelected
                    val hasExpandedCluster = isWatchExpanded || isInboxExpanded

                    val showWatchDot = destination == DockedNavDestination.WATCH &&
                        ((hasActiveDownloads && !isSelected) || hasNewEpisodes)

                    val enterSpec = expandHorizontally(
                        animationSpec = LaterboxMotion.tweenSpec(
                            durationMillis = LaterboxMotion.durationMedium,
                            easing = LaterboxMotion.emphasizedDecelerate,
                            reducedMotion = reducedMotion
                        ),
                        expandFrom = Alignment.Start
                    ) + fadeIn(
                        animationSpec = LaterboxMotion.tweenSpec(
                            durationMillis = LaterboxMotion.durationShort,
                            reducedMotion = reducedMotion
                        )
                    )
                    val exitSpec = shrinkHorizontally(
                        animationSpec = LaterboxMotion.tweenSpec(
                            durationMillis = LaterboxMotion.durationShort,
                            easing = LaterboxMotion.decelerateEasing,
                            reducedMotion = reducedMotion
                        ),
                        shrinkTowards = Alignment.Start
                    ) + fadeOut(
                        animationSpec = LaterboxMotion.tweenSpec(
                            durationMillis = LaterboxMotion.durationShort,
                            reducedMotion = reducedMotion
                        )
                    )

                    if (destination == DockedNavDestination.WATCH || destination == DockedNavDestination.INBOX) {
                        val clusterBg by animateColorAsState(
                            targetValue = if (hasExpandedCluster) {
                                colors.surfaceSecondary.copy(alpha = if (colors.isDark) 0.55f else 0.70f)
                            } else {
                                Color.Transparent
                            },
                            animationSpec = LaterboxMotion.tweenSpec(
                                durationMillis = LaterboxMotion.durationMedium,
                                reducedMotion = reducedMotion
                            ),
                            label = "docked_cluster_bg_${destination.name}"
                        )
                        Row(
                            modifier = Modifier
                                .let { base ->
                                    if (hasExpandedCluster) base else base.weight(1f)
                                }
                                .clip(RoundedCornerShape(16.dp))
                                .background(clusterBg)
                                .padding(horizontal = if (hasExpandedCluster) 2.dp else 0.dp),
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
                                compactWidth = hasExpandedCluster,
                                reducedMotion = reducedMotion,
                                onClick = { onDestinationSelected(destination) },
                                modifier = if (hasExpandedCluster) {
                                    Modifier.widthIn(min = 56.dp)
                                } else {
                                    Modifier.fillMaxWidth()
                                }
                            )

                            AnimatedVisibility(
                                visible = isWatchExpanded,
                                enter = enterSpec,
                                exit = exitSpec
                            ) {
                                Row(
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

                            AnimatedVisibility(
                                visible = isInboxExpanded,
                                enter = enterSpec,
                                exit = exitSpec
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically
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
                    } else {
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
                        SubcomposeAsyncImage(
                            model = profilePhotoUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape),
                            error = {
                                Icon(
                                    painter = painterResource(id = destination.iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = iconTint
                                )
                            }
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
