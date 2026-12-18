package com.laterbox.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.laterbox.app.movies.ui.LaterboxImageRequests
import com.laterbox.app.ui.theme.LaterboxMotion
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion
import kotlin.math.roundToInt

private val ClusterPillShape = RoundedCornerShape(16.dp)
private val PrimaryPillShape = RoundedCornerShape(14.dp)
private val ContextualActionShape = RoundedCornerShape(12.dp)
private val AssistantLipShape = RoundedCornerShape(
    topStart = 12.dp,
    topEnd = 12.dp,
    bottomStart = 0.dp,
    bottomEnd = 0.dp
)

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
 *
 * Performance architecture:
 * - Expansion/collapse progress (`State<Float>`) is read strictly inside custom [Layout]
 *   measure/placement, [drawBehind], and [graphicsLayer] lambdas — never in composition —
 *   so animating between tabs causes zero recompositions of the dock chrome, Haze backdrop,
 *   or primary tab items.
 * - Contextual action visibility uses [derivedStateOf] on the `0.01f` threshold so items enter
 *   and leave composition once per transition rather than recomposing every frame.
 * - Indicator pill and cluster background colors are painted in the draw phase via [drawBehind].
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
    // Kept as State<Float> (NOT delegated via `by`) so reading `.value` is deferred to
    // layout/draw/graphicsLayer phases with zero per-frame recomposition of the dock.
    val dockTransition = updateTransition(
        targetState = currentDestination,
        label = "docked_nav_transition"
    )
    val watchExpansionState: State<Float> = dockTransition.animateFloat(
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
    val inboxExpansionState: State<Float> = dockTransition.animateFloat(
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
                DockedNavClusterRow(
                    visibleDestinations = visibleDestinations,
                    currentDestination = currentDestination,
                    activeContextualAction = activeContextualAction,
                    hasActiveDownloads = hasActiveDownloads,
                    hasNewEpisodes = hasNewEpisodes,
                    profilePhotoUrl = profilePhotoUrl,
                    reducedMotion = reducedMotion,
                    watchExpansionState = watchExpansionState,
                    inboxExpansionState = inboxExpansionState,
                    onDestinationSelected = onDestinationSelected,
                    onContextualActionSelected = onContextualActionSelected
                )
            }
        }
    }
}

@Composable
private fun DockedNavClusterRow(
    visibleDestinations: List<DockedNavDestination>,
    currentDestination: DockedNavDestination,
    activeContextualAction: DockedContextualAction?,
    hasActiveDownloads: Boolean,
    hasNewEpisodes: Boolean,
    profilePhotoUrl: String?,
    reducedMotion: Boolean,
    watchExpansionState: State<Float>,
    inboxExpansionState: State<Float>,
    onDestinationSelected: (DockedNavDestination) -> Unit,
    onContextualActionSelected: (DockedContextualAction) -> Unit
) {
    val colors = LaterboxTheme.colors
    val clusterBaseColor = colors.surfaceSecondary
    val clusterMaxAlpha = if (colors.isDark) 0.55f else 0.70f

    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(horizontal = 6.dp),
        content = {
            visibleDestinations.forEach { destination ->
                val isSelected = destination == currentDestination
                val showWatchDot = destination == DockedNavDestination.WATCH &&
                    ((hasActiveDownloads && !isSelected) || hasNewEpisodes)

                when (destination) {
                    DockedNavDestination.WATCH -> {
                        ExpandableDockCluster(
                            expansionState = watchExpansionState,
                            contextualFullWidth = 92.dp,
                            slideOffset = 12.dp,
                            clusterBaseColor = clusterBaseColor,
                            clusterMaxAlpha = clusterMaxAlpha,
                            primary = {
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
                                    reducedMotion = reducedMotion,
                                    onClick = { onDestinationSelected(destination) }
                                )
                            },
                            contextual = {
                                Row(
                                    modifier = Modifier.width(92.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)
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
                        )
                    }

                    DockedNavDestination.INBOX -> {
                        ExpandableDockCluster(
                            expansionState = inboxExpansionState,
                            contextualFullWidth = 46.dp,
                            slideOffset = 10.dp,
                            clusterBaseColor = clusterBaseColor,
                            clusterMaxAlpha = clusterMaxAlpha,
                            primary = {
                                PrimaryDockItem(
                                    destination = destination,
                                    isSelected = isSelected && activeContextualAction == null,
                                    isParentSelected = isSelected,
                                    showAlertDot = false,
                                    alertDescription = destination.label,
                                    profilePhotoUrl = null,
                                    reducedMotion = reducedMotion,
                                    onClick = { onDestinationSelected(destination) }
                                )
                            },
                            contextual = {
                                Box(
                                    modifier = Modifier.width(46.dp),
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
                        )
                    }

                    else -> {
                        PrimaryDockItem(
                            destination = destination,
                            isSelected = isSelected,
                            isParentSelected = isSelected,
                            showAlertDot = false,
                            alertDescription = destination.label,
                            profilePhotoUrl = if (destination == DockedNavDestination.PROFILE) profilePhotoUrl else null,
                            reducedMotion = reducedMotion,
                            onClick = { onDestinationSelected(destination) }
                        )
                    }
                }
            }
        }
    ) { measurables, constraints ->
        val count = measurables.size
        val rowHeight = constraints.maxHeight
        val totalWidth = constraints.maxWidth
        if (count == 0) {
            return@Layout layout(totalWidth, rowHeight) {}
        }

        val spacingPx = 2.dp.roundToPx()
        val availableWidth = (totalWidth - spacingPx * (count - 1)).coerceAtLeast(0)
        val watchF = watchExpansionState.value.coerceIn(0f, 1f)
        val inboxF = inboxExpansionState.value.coerceIn(0f, 1f)

        val weights = FloatArray(count) { idx ->
            when (visibleDestinations[idx]) {
                DockedNavDestination.WATCH -> 1f + (1.35f * watchF)
                DockedNavDestination.INBOX -> 1f + (0.68f * inboxF)
                else -> 1f
            }
        }
        var totalWeight = 0f
        for (w in weights) totalWeight += w

        val slotWidths = IntArray(count)
        var usedWidth = 0
        for (i in 0 until count) {
            val w = if (i == count - 1) {
                (availableWidth - usedWidth).coerceAtLeast(0)
            } else {
                ((availableWidth * (weights[i] / totalWeight))).roundToInt().coerceAtLeast(0)
            }
            slotWidths[i] = w
            usedWidth += w
        }

        val placeables = Array(count) { i ->
            measurables[i].measure(
                Constraints(
                    minWidth = slotWidths[i],
                    maxWidth = slotWidths[i],
                    minHeight = 0,
                    maxHeight = rowHeight
                )
            )
        }

        layout(totalWidth, rowHeight) {
            var x = 0
            for (i in 0 until count) {
                val p = placeables[i]
                val y = ((rowHeight - p.height) / 2).coerceAtLeast(0)
                p.placeRelative(x, y)
                x += slotWidths[i] + spacingPx
            }
        }
    }
}

/**
 * Expandable cluster layout for Watch and Inbox tabs:
 * - Draws the rounded cluster background strictly in the draw phase via [drawBehind].
 * - Interpolates primary vs. contextual horizontal allocation strictly in the measure/layout phase.
 * - Keeps the contextual actions measured at their crisp full target width and reveals them via
 *   GPU-accelerated [graphicsLayer] (alpha, translationX, scale) inside the clipped cluster pill
 *   so action items never reflow at tiny intermediate widths during animation.
 * - Uses [derivedStateOf] on `expansionState.value > 0.01f` so contextual items enter/exit
 *   composition once per transition (preserving TalkBack cleanliness and test assertions).
 */
@Composable
private fun ExpandableDockCluster(
    expansionState: State<Float>,
    contextualFullWidth: Dp,
    slideOffset: Dp,
    clusterBaseColor: Color,
    clusterMaxAlpha: Float,
    primary: @Composable () -> Unit,
    contextual: @Composable () -> Unit
) {
    val showContextual by remember(expansionState) {
        derivedStateOf { expansionState.value > 0.01f }
    }

    Layout(
        modifier = Modifier
            .clip(ClusterPillShape)
            .drawBehind {
                val f = expansionState.value.coerceIn(0f, 1f)
                if (f > 0.005f) {
                    val radiusPx = 16.dp.toPx()
                    drawRoundRect(
                        color = clusterBaseColor.copy(alpha = clusterMaxAlpha * f),
                        cornerRadius = CornerRadius(radiusPx, radiusPx)
                    )
                }
            },
        content = {
            primary()
            if (showContextual) {
                Box(
                    modifier = Modifier.graphicsLayer {
                        val f = expansionState.value.coerceIn(0f, 1f)
                        alpha = f
                        translationX = -(1f - f) * slideOffset.toPx()
                        val scale = 0.86f + (0.14f * f)
                        scaleX = scale
                        scaleY = scale
                    },
                    contentAlignment = Alignment.Center
                ) {
                    contextual()
                }
            }
        }
    ) { measurables, constraints ->
        val f = expansionState.value.coerceIn(0f, 1f)
        val totalWidth = constraints.maxWidth
        val height = constraints.maxHeight
        val padPx = (2.dp.toPx() * f).roundToInt()
        val innerWidth = (totalWidth - padPx * 2).coerceAtLeast(0)
        val contextualFullPx = contextualFullWidth.roundToPx()
        val allocatedContextualPx = if (measurables.size > 1) {
            (contextualFullPx * f).roundToInt().coerceAtMost(innerWidth)
        } else {
            0
        }
        val primaryWidth = (innerWidth - allocatedContextualPx).coerceAtLeast(0)

        val primaryPlaceable = measurables[0].measure(
            Constraints(
                minWidth = primaryWidth,
                maxWidth = primaryWidth,
                minHeight = 0,
                maxHeight = height
            )
        )
        val contextualPlaceable = if (measurables.size > 1) {
            // Measure at crisp full target width (capped by innerWidth) so icon buttons
            // never squeeze or reflow during intermediate frames; clipped cleanly by ClusterPillShape.
            val measureW = contextualFullPx.coerceAtMost(innerWidth)
            measurables[1].measure(
                Constraints(
                    minWidth = measureW,
                    maxWidth = measureW,
                    minHeight = 0,
                    maxHeight = height
                )
            )
        } else {
            null
        }

        val layoutHeight = maxOf(primaryPlaceable.height, contextualPlaceable?.height ?: 0)
        layout(totalWidth, layoutHeight) {
            val primaryY = ((layoutHeight - primaryPlaceable.height) / 2).coerceAtLeast(0)
            primaryPlaceable.placeRelative(padPx, primaryY)
            if (contextualPlaceable != null) {
                val ctxY = ((layoutHeight - contextualPlaceable.height) / 2).coerceAtLeast(0)
                contextualPlaceable.placeRelative(padPx + primaryWidth, ctxY)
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
            shape = AssistantLipShape,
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
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    val iconTintState = animateColorAsState(
        targetValue = if (isParentSelected) colors.accentPrimary else colors.textSecondary,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationMedium,
            reducedMotion = reducedMotion
        ),
        label = "docked_nav_icon_${destination.name}"
    )
    val labelColorState = animateColorAsState(
        targetValue = if (isParentSelected) colors.textPrimary else colors.textSecondary,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationMedium,
            reducedMotion = reducedMotion
        ),
        label = "docked_nav_label_${destination.name}"
    )
    val indicatorBgState = animateColorAsState(
        targetValue = if (isSelected) colors.accentContainer else Color.Transparent,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationShort,
            reducedMotion = reducedMotion
        ),
        label = "docked_nav_pill_${destination.name}"
    )

    val labelStyle = remember(typography.uiLabel, isParentSelected) {
        typography.uiLabel.copy(
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = if (isParentSelected) FontWeight.SemiBold else FontWeight.Medium
        )
    }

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
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .clip(PrimaryPillShape)
                .drawBehind {
                    val bg = indicatorBgState.value
                    if (bg.alpha > 0f) {
                        val r = 14.dp.toPx()
                        drawRoundRect(color = bg, cornerRadius = CornerRadius(r, r))
                    }
                }
                .padding(horizontal = 12.dp, vertical = 4.dp),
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
                    DockTintedIcon(
                        iconRes = destination.iconRes,
                        tintState = iconTintState,
                        size = 21.dp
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

        DockTintedLabel(
            text = destination.label,
            style = labelStyle,
            colorState = labelColorState
        )
    }
}

@Composable
private fun DockTintedIcon(
    @DrawableRes iconRes: Int,
    tintState: State<Color>,
    size: Dp
) {
    Icon(
        painter = painterResource(id = iconRes),
        contentDescription = null,
        modifier = Modifier.size(size),
        tint = tintState.value
    )
}

@Composable
private fun DockTintedLabel(
    text: String,
    style: TextStyle,
    colorState: State<Color>
) {
    Text(
        text = text,
        style = style,
        color = colorState.value,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
    )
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
    val iconTintState = animateColorAsState(
        targetValue = if (selected) colors.accentPrimary else colors.textSecondary,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = LaterboxMotion.durationShort,
            reducedMotion = reducedMotion
        ),
        label = "docked_contextual_icon_${action.name}"
    )
    val pillBgState = animateColorAsState(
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
            .clip(ContextualActionShape)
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
                .clip(ContextualActionShape)
                .drawBehind {
                    val bg = pillBgState.value
                    if (bg.alpha > 0f) {
                        val r = 12.dp.toPx()
                        drawRoundRect(color = bg, cornerRadius = CornerRadius(r, r))
                    }
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                DockTintedIcon(
                    iconRes = action.iconRes,
                    tintState = iconTintState,
                    size = 20.dp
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
