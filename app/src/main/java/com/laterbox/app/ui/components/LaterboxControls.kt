package com.laterbox.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.ui.theme.LaterboxMotion
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion

typealias LaterboxShapeTokens = com.laterbox.app.ui.theme.LaterboxShapeTokens


/**
 * Standardised icon button for Laterbox with an obvious, tactile backdrop,
 * 12dp corner radius, 48dp minimum touch bounds, and 22dp Hugeicons rendering.
 */
@Composable
fun LaterboxIconButton(
    @DrawableRes iconRes: Int,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    tint: Color = Color.Unspecified,
    containerColor: Color = Color.Unspecified,
    borderColor: Color = Color.Unspecified,
    badge: (@Composable () -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val resolvedTint = if (tint != Color.Unspecified) tint else colors.textPrimary
    val resolvedContainerColor = if (containerColor != Color.Unspecified) containerColor else colors.surfaceSecondary
    val resolvedBorderColor = if (borderColor != Color.Unspecified) borderColor else colors.borderSubtle

    val interactionSource = remember { MutableInteractionSource() }
    val effectiveContainerColor = when {
        !enabled -> resolvedContainerColor.copy(alpha = 0.4f)
        selected -> colors.accentContainer
        else -> resolvedContainerColor
    }
    val effectiveTint = when {
        !enabled -> resolvedTint.copy(alpha = 0.38f)
        selected -> colors.accentPrimary
        else -> resolvedTint
    }
    val effectiveBorderColor = if (selected) colors.accentPrimary else resolvedBorderColor

    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(LaterboxShapeTokens.IconButton)
                .background(effectiveContainerColor)
                .border(
                    BorderStroke(1.dp, effectiveBorderColor),
                    LaterboxShapeTokens.IconButton
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = contentDescription,
                modifier = Modifier.size(22.dp),
                tint = effectiveTint
            )
            if (badge != null) {
                Box(
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    badge()
                }
            }
        }
    }
}

/**
 * Paper Primary tactile CTA button aligned with the Laterbox website's `.btn-paper-primary`:
 * - Warm 3-stop accent gradient with subtle top-to-bottom tonal depth.
 * - Squircle 12dp corners, fine rim border, upper specular highlight, lower inset depth shadow.
 * - Soft accent-tinted outer shadow/glow and spring-rebound press compression (0.955x).
 * - Preserves 48dp minimum touch target, reduced-motion compliance, loading and disabled states.
 */
@Composable
fun LaterboxPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    @DrawableRes leadingIcon: Int? = null,
    isDestructive: Boolean = false
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val reducedMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isInteractive = enabled && !isLoading

    val scale by animateFloatAsState(
        targetValue = if (isPressed && isInteractive && !reducedMotion) {
            LaterboxMotion.pressScale
        } else {
            1f
        },
        animationSpec = if (isPressed) {
            LaterboxMotion.tweenSpec(
                durationMillis = 95,
                easing = LaterboxMotion.decelerateEasing,
                reducedMotion = reducedMotion
            )
        } else {
            LaterboxMotion.reboundSpringSpec(reducedMotion = reducedMotion)
        },
        label = "paper_primary_scale"
    )
    val rimOverlayAlpha by animateFloatAsState(
        targetValue = if (isPressed && isInteractive) 1f else 0f,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = 120,
            reducedMotion = reducedMotion
        ),
        label = "paper_primary_rim"
    )

    val baseAccent = if (isDestructive) colors.statusDanger else colors.accentPrimary
    val bottomAccent = if (isDestructive) {
        lerp(colors.statusDanger, Color.Black, 0.10f)
    } else {
        colors.accentHover
    }
    val topAccent = lerp(baseAccent, Color.White, 0.08f)
    val rimBorderColor = lerp(bottomAccent, Color.Black, 0.15f)
    val contentColor = colors.onAccentPrimary

    val shape = LaterboxShapeTokens.Button
    val gradientBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to if (isInteractive) topAccent else topAccent.copy(alpha = 0.45f),
            0.55f to if (isInteractive) baseAccent else baseAccent.copy(alpha = 0.45f),
            1.0f to if (isInteractive) bottomAccent else bottomAccent.copy(alpha = 0.45f)
        )
    )
    val pressRimOverlay = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to Color.White.copy(alpha = if (colors.isDark) 0.20f else 0.24f),
            0.55f to Color.White.copy(alpha = 0.02f),
            1.0f to Color.Transparent
        )
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (isInteractive) {
                    Modifier.shadow(
                        elevation = if (isPressed) 3.dp else 8.dp,
                        shape = shape,
                        ambientColor = baseAccent.copy(alpha = 0.42f),
                        spotColor = baseAccent.copy(alpha = 0.52f)
                    )
                } else {
                    Modifier
                }
            )
            .heightIn(min = spacing.minTouchTarget)
            .clip(shape)
            .background(gradientBrush)
            .border(
                width = 1.dp,
                color = if (isInteractive) rimBorderColor else rimBorderColor.copy(alpha = 0.35f),
                shape = shape
            )
            .drawWithContent {
                drawContent()
                if (isInteractive) {
                    val strokePx = 1.dp.toPx()
                    val insetX = 10.dp.toPx().coerceAtMost(size.width / 4f)
                    drawLine(
                        color = colors.specularCta,
                        start = Offset(insetX, strokePx * 1.1f),
                        end = Offset(size.width - insetX, strokePx * 1.1f),
                        strokeWidth = strokePx
                    )
                    drawLine(
                        color = Color.Black.copy(alpha = 0.16f),
                        start = Offset(insetX, size.height - strokePx * 1.1f),
                        end = Offset(size.width - insetX, size.height - strokePx * 1.1f),
                        strokeWidth = strokePx
                    )
                    if (rimOverlayAlpha > 0.01f) {
                        drawRect(brush = pressRimOverlay, alpha = rimOverlayAlpha)
                    }
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = Color.White),
                enabled = isInteractive,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = spacing.base, vertical = spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = contentColor,
                strokeWidth = 2.dp
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (leadingIcon != null) {
                    Icon(
                        painter = painterResource(id = leadingIcon),
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(spacing.iconSmall)
                    )
                    Spacer(modifier = Modifier.width(spacing.xs))
                }
                Text(
                    text = text,
                    style = typography.buttonLabel,
                    color = contentColor
                )
            }
        }
    }
}

/**
 * Paper Secondary tactile button aligned with the Laterbox website's `.btn-paper-secondary`:
 * - Subtle vertical gradient from elevated to primary surface.
 * - Gentle top specular highlight, refined border, soft layered shadow, and spring rebound.
 */
@Composable
fun LaterboxSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @DrawableRes leadingIcon: Int? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val reducedMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled && !reducedMotion) {
            LaterboxMotion.pressScale
        } else {
            1f
        },
        animationSpec = if (isPressed) {
            LaterboxMotion.tweenSpec(
                durationMillis = 95,
                easing = LaterboxMotion.decelerateEasing,
                reducedMotion = reducedMotion
            )
        } else {
            LaterboxMotion.reboundSpringSpec(reducedMotion = reducedMotion)
        },
        label = "paper_secondary_scale"
    )
    val rimOverlayAlpha by animateFloatAsState(
        targetValue = if (isPressed && enabled) 1f else 0f,
        animationSpec = LaterboxMotion.tweenSpec(
            durationMillis = 120,
            reducedMotion = reducedMotion
        ),
        label = "paper_secondary_rim"
    )

    val textColor = if (enabled) colors.textPrimary else colors.textTertiary
    val borderColor = when {
        !enabled -> colors.borderSubtle.copy(alpha = 0.4f)
        isPressed -> lerp(colors.borderStrong, colors.accentPrimary, 0.38f)
        else -> colors.borderSubtle
    }
    val shape = LaterboxShapeTokens.Button
    val bgBrush = Brush.verticalGradient(
        colors = listOf(colors.surfaceElevated, colors.surfacePrimary)
    )
    val pressRimOverlay = if (colors.isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0x21FFF8F0),
                colors.accentPrimary.copy(alpha = 0.08f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                colors.accentPrimary.copy(alpha = 0.06f),
                colors.accentContainer.copy(alpha = 0.55f)
            )
        )
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (enabled) {
                    Modifier.shadow(
                        elevation = if (isPressed) 1.dp else 3.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = if (colors.isDark) 0.35f else 0.10f),
                        spotColor = Color.Black.copy(alpha = if (colors.isDark) 0.45f else 0.14f)
                    )
                } else {
                    Modifier
                }
            )
            .heightIn(min = spacing.minTouchTarget)
            .clip(shape)
            .background(bgBrush)
            .border(BorderStroke(1.dp, borderColor), shape)
            .drawWithContent {
                drawContent()
                if (enabled) {
                    val strokePx = 1.dp.toPx()
                    val insetX = 10.dp.toPx().coerceAtMost(size.width / 4f)
                    drawLine(
                        color = colors.specularTop,
                        start = Offset(insetX, strokePx * 1.1f),
                        end = Offset(size.width - insetX, strokePx * 1.1f),
                        strokeWidth = strokePx
                    )
                    if (rimOverlayAlpha > 0.01f) {
                        drawRect(brush = pressRimOverlay, alpha = rimOverlayAlpha)
                    }
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = spacing.base, vertical = spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                Icon(
                    painter = painterResource(id = leadingIcon),
                    contentDescription = null,
                    tint = textColor,
                    modifier = Modifier.size(spacing.iconSmall)
                )
                Spacer(modifier = Modifier.width(spacing.xs))
            }
            Text(
                text = text,
                style = typography.buttonLabel,
                color = textColor
            )
        }
    }
}

/**
 * Paper Quiet text button for low-emphasis actions with 48dp touch bounds and subtle press feedback.
 */
@Composable
fun LaterboxTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Color.Unspecified
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val reducedMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled && !reducedMotion) 0.96f else 1f,
        animationSpec = LaterboxMotion.reboundSpringSpec(reducedMotion = reducedMotion),
        label = "paper_quiet_scale"
    )

    val effectiveColor = when {
        !enabled -> colors.textTertiary
        color != Color.Unspecified -> color
        else -> colors.accentPrimary
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .sizeIn(minWidth = spacing.minTouchTarget, minHeight = spacing.minTouchTarget)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = spacing.sm, vertical = spacing.xs),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = typography.buttonLabel.copy(fontWeight = FontWeight.Medium),
            color = effectiveColor
        )
    }
}

/**
 * Subtle 1dp top specular hairline inspired by the Laterbox website's `.surface-folio` / `.surface-elevated`
 * cards for elevated cards and modal sheets without adding heavy chrome.
 */
fun Modifier.laterboxPaperTopSpecularRim(specularColor: Color): Modifier = this.drawWithContent {
    drawContent()
    val strokePx = 1.dp.toPx()
    val insetX = 12.dp.toPx().coerceAtMost(size.width / 4f)
    drawLine(
        color = specularColor,
        start = Offset(insetX, strokePx),
        end = Offset(size.width - insetX, strokePx),
        strokeWidth = strokePx
    )
}

/**
 * Informational / Status Banner for settings and save overlays.
 */
@Composable
fun LaterboxBanner(
    text: String,
    modifier: Modifier = Modifier,
    isWarning: Boolean = false,
    isSuccess: Boolean = false,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    val bgColor = when {
        isWarning -> colors.statusDangerContainer
        isSuccess -> colors.statusSuccessContainer
        else -> colors.accentContainer
    }
    val borderColor = when {
        isWarning -> colors.statusDanger.copy(alpha = 0.45f)
        isSuccess -> colors.statusSuccess.copy(alpha = 0.45f)
        else -> colors.accentPrimary.copy(alpha = 0.4f)
    }
    val textColor = when {
        isWarning -> colors.statusDanger
        isSuccess -> colors.statusSuccess
        else -> colors.accentPrimary
    }
    val statusIconRes = when {
        isWarning -> LaterboxIcons.BellOff
        isSuccess -> LaterboxIcons.Check
        else -> LaterboxIcons.Sparkles
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(LaterboxShapeTokens.Card)
            .background(bgColor)
            .border(BorderStroke(spacing.hairline, borderColor), LaterboxShapeTokens.Card)
            .padding(spacing.md)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                painter = painterResource(id = statusIconRes),
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(spacing.sm))
            Text(
                text = text,
                style = typography.bodySecondary,
                color = textColor,
                modifier = Modifier.weight(1f)
            )
            if (actionText != null && onActionClick != null) {
                Spacer(modifier = Modifier.width(spacing.xs))
                LaterboxTextButton(
                    text = actionText,
                    onClick = onActionClick,
                    color = textColor
                )
            }
        }
    }
}

/**
 * Sheet surface matching 24dp top corners and elevated container background.
 */
@Composable
fun LaterboxSheetSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val colors = LaterboxTheme.colors
    Surface(
        modifier = modifier,
        shape = LaterboxShapeTokens.Sheet,
        color = colors.surfaceElevated,
        tonalElevation = 6.dp,
        content = content
    )
}

/**
 * Standardised filter chip matching the Inbox reference design.
 * 12dp corner radius (LaterboxShapeTokens.Chip), >= 34dp visual height, hairline border.
 */
@Composable
fun LaterboxFilterChip(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    val bg = if (isSelected) colors.accentPrimary else colors.surfacePrimary
    val textColor = if (isSelected) colors.onAccentPrimary else colors.textSecondary
    val borderColor = if (isSelected) colors.accentPrimary else colors.borderSubtle

    Box(
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(LaterboxShapeTokens.Chip)
            .background(bg)
            .border(spacing.hairline, borderColor, LaterboxShapeTokens.Chip)
            .clickable(
                role = Role.Tab,
                onClick = onClick
            )
            .padding(horizontal = spacing.md, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = text,
                style = typography.uiMedium,
                color = textColor,
                fontSize = 12.sp,
                maxLines = 1,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
            )
            if (!badgeText.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) colors.onAccentPrimary.copy(alpha = 0.16f) else colors.accentContainer)
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = badgeText,
                        style = typography.caption.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        color = if (isSelected) colors.onAccentPrimary else colors.accentPrimary
                    )
                }
            }
        }
    }
}

/**
 * Reusable segmented control for bounded 2-3 option switches
 * (e.g. Discover | Downloads | Watchlist, Unread | All | Archive, Grid | List).
 */
@Composable
fun LaterboxSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onOptionSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "segmented_option"
) {
    if (options.isEmpty()) return
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val reducedMotion = rememberReducedMotion()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = spacing.minTouchTarget)
            .clip(LaterboxShapeTokens.SegmentedTrack)
            .background(colors.surfaceSecondary)
            .border(spacing.hairline, colors.borderSubtle, LaterboxShapeTokens.SegmentedTrack)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val bgColor by animateColorAsState(
                targetValue = if (selected) colors.surfaceElevated else Color.Transparent,
                animationSpec = LaterboxMotion.tweenSpec(
                    durationMillis = LaterboxMotion.durationShort,
                    reducedMotion = reducedMotion
                ),
                label = "segment_bg_$index"
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) colors.textPrimary else colors.textSecondary,
                animationSpec = LaterboxMotion.tweenSpec(
                    durationMillis = LaterboxMotion.durationShort,
                    reducedMotion = reducedMotion
                ),
                label = "segment_text_$index"
            )
            val tabModifier = Modifier
                .weight(1f)
                .heightIn(min = 42.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(bgColor)
                .let { mod ->
                    if (selected) {
                        mod.border(spacing.hairline, colors.borderSubtle, RoundedCornerShape(9.dp))
                    } else {
                        mod
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(),
                    role = Role.Tab,
                    onClick = { onOptionSelected(index) }
                )
                .padding(horizontal = spacing.sm, vertical = 6.dp)
                .testTag("${testTagPrefix}_$index")

            Box(
                modifier = tabModifier,
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = typography.uiLabel.copy(
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Consistent Quick Save (+) action distinctly labeled for saving links/content.
 */
@Composable
fun LaterboxQuickSaveButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = true,
    contentDescription: String = "Save link"
) {
    if (compact) {
        val colors = LaterboxTheme.colors
        LaterboxIconButton(
            iconRes = LaterboxIcons.Plus,
            contentDescription = contentDescription,
            onClick = onClick,
            tint = colors.onAccentPrimary,
            containerColor = colors.accentPrimary,
            borderColor = colors.accentPrimary,
            modifier = modifier
        )
    } else {
        LaterboxPrimaryButton(
            text = "Save link",
            leadingIcon = LaterboxIcons.Plus,
            onClick = onClick,
            modifier = modifier
        )
    }
}

/**
 * Unambiguous New Collection creation action kept distinct from Quick Save (+).
 */
@Composable
fun LaterboxNewCollectionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "New collection"
) {
    LaterboxSecondaryButton(
        text = label,
        leadingIcon = LaterboxIcons.FolderAdd,
        onClick = onClick,
        modifier = modifier
    )
}

