package com.laterbox.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    COLLECTIONS("Collections", LaterboxIcons.Folder)
}

/**
 * Refined 4-tab docked bottom navigation bar for Laterbox:
 * - Flat surface with hairline top divider (no expensive floating shadows/blurs).
 * - Coexists flush beneath the in-app MiniPlayerBar.
 * - Single system bottom-inset ownership via [ownNavigationBarInsets].
 */
@Composable
fun LaterboxDockedBottomBar(
    currentDestination: DockedNavDestination,
    onDestinationSelected: (DockedNavDestination) -> Unit,
    modifier: Modifier = Modifier,
    downloadsBadgeCount: Int = 0,
    showWatchTab: Boolean = true,
    ownNavigationBarInsets: Boolean = true
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val reducedMotion = rememberReducedMotion()

    val visibleDestinations = remember(showWatchTab) {
        if (showWatchTab) {
            DockedNavDestination.entries
        } else {
            DockedNavDestination.entries.filterNot { it == DockedNavDestination.WATCH }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("laterbox_docked_bottom_bar"),
        color = colors.surfacePrimary,
        shadowElevation = LaterboxTheme.elevations.flat,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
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
                color = colors.borderSubtle
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleDestinations.forEach { destination ->
                    val isSelected = destination == currentDestination
                    val iconTint by animateColorAsState(
                        targetValue = if (isSelected) colors.accentPrimary else colors.textSecondary,
                        animationSpec = LaterboxMotion.tweenSpec(
                            durationMillis = LaterboxMotion.durationMedium,
                            reducedMotion = reducedMotion
                        ),
                        label = "docked_nav_icon_${destination.name}"
                    )
                    val labelColor by animateColorAsState(
                        targetValue = if (isSelected) colors.textPrimary else colors.textSecondary,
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

                    val showDownloadsBadge = destination == DockedNavDestination.WATCH && downloadsBadgeCount > 0
                    val a11yLabel = if (showDownloadsBadge) {
                        "${destination.label}, $downloadsBadgeCount active downloads"
                    } else {
                        destination.label
                    }
                    val interactionSource = remember { MutableInteractionSource() }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = LaterboxTheme.spacing.minTouchTarget)
                            .clip(LaterboxShapeTokens.Button)
                            .selectable(
                                selected = isSelected,
                                interactionSource = interactionSource,
                                indication = ripple(),
                                role = Role.Tab,
                                onClick = { onDestinationSelected(destination) }
                            )
                            .semantics {
                                contentDescription = a11yLabel
                            }
                            .testTag("docked_bottom_bar_${destination.name.lowercase()}")
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(indicatorBg)
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Icon(
                                    painter = painterResource(id = destination.iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(21.dp),
                                    tint = iconTint
                                )
                                if (showDownloadsBadge) {
                                    Box(
                                        modifier = Modifier
                                            .offset(x = 9.dp, y = (-5).dp)
                                            .size(
                                                width = if (downloadsBadgeCount > 9) 20.dp else 16.dp,
                                                height = 16.dp
                                            )
                                            .clip(CircleShape)
                                            .background(colors.accentPrimary)
                                            .border(1.5.dp, colors.surfacePrimary, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (downloadsBadgeCount > 9) "9+" else downloadsBadgeCount.toString(),
                                            color = colors.onAccentPrimary,
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        Text(
                            text = destination.label,
                            style = typography.uiLabel.copy(
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = labelColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
