package com.laterbox.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.laterbox.app.ui.theme.LaterboxTheme

enum class EmptyStateVariant {
    DEFAULT,
    NO_RESULTS,
    OFFLINE,
    PERMISSION_DENIED,
    ERROR
}

@Composable
fun EmptyStateView(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null,
    supportingHint: String? = null,
    variant: EmptyStateVariant = EmptyStateVariant.DEFAULT,
    @DrawableRes iconRes: Int? = null,
    secondaryActionText: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    val resolvedIcon = iconRes ?: when (variant) {
        EmptyStateVariant.DEFAULT -> null
        EmptyStateVariant.NO_RESULTS -> LaterboxIcons.Search
        EmptyStateVariant.OFFLINE -> LaterboxIcons.Refresh
        EmptyStateVariant.PERMISSION_DENIED -> LaterboxIcons.BellOff
        EmptyStateVariant.ERROR -> LaterboxIcons.Refresh
    }

    val iconTint = when (variant) {
        EmptyStateVariant.ERROR -> colors.statusDanger
        EmptyStateVariant.OFFLINE, EmptyStateVariant.PERMISSION_DENIED -> colors.statusWarning
        else -> colors.accentPrimary
    }

    val iconBg = when (variant) {
        EmptyStateVariant.ERROR -> colors.statusDangerContainer
        EmptyStateVariant.OFFLINE, EmptyStateVariant.PERMISSION_DENIED -> colors.statusWarningContainer
        else -> colors.accentContainer
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.xl, vertical = spacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (resolvedIcon != null) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(iconBg)
                    .border(BorderStroke(spacing.hairline, colors.borderSubtle), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = resolvedIcon),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = iconTint
                )
            }
            Spacer(modifier = Modifier.height(spacing.m))
        }

        Text(
            text = title,
            style = typography.editorialTitle,
            color = colors.textPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(spacing.s))

        Text(
            text = subtitle,
            style = typography.bodyPrimary,
            color = colors.textSecondary,
            textAlign = TextAlign.Center
        )

        if ((actionText != null && onActionClick != null) || (secondaryActionText != null && onSecondaryActionClick != null)) {
            Spacer(modifier = Modifier.height(spacing.l))
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (secondaryActionText != null && onSecondaryActionClick != null) {
                    LaterboxSecondaryButton(
                        text = secondaryActionText,
                        onClick = onSecondaryActionClick
                    )
                }
                if (actionText != null && onActionClick != null) {
                    if (variant == EmptyStateVariant.ERROR || variant == EmptyStateVariant.PERMISSION_DENIED) {
                        LaterboxPrimaryButton(
                            text = actionText,
                            onClick = onActionClick
                        )
                    } else {
                        LaterboxSecondaryButton(
                            text = actionText,
                            onClick = onActionClick
                        )
                    }
                }
            }
        }

        if (supportingHint != null) {
            Spacer(modifier = Modifier.height(spacing.m))

            Text(
                text = supportingHint,
                style = typography.metadataMono,
                color = colors.textTertiary,
                textAlign = TextAlign.Center
            )
        }
    }
}
