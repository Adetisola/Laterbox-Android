package com.laterbox.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.ui.theme.LaterboxTheme

/**
 * Unified horizontal collection selector shared by SaveLinkForm and SavedItemDetailSheet
 * so collection assignment, active states, and inline "+ New" creation stay consistent
 * with Material 3 accessibility sizing (>= 48.dp hit height).
 */
@Composable
fun LaterboxCollectionSelectorRow(
    collections: List<Collection>,
    selectedCollectionIds: Set<Long>,
    onToggleCollection: (Long) -> Unit,
    onCreateCollectionClick: () -> Unit,
    modifier: Modifier = Modifier,
    rowTestTag: String = "collection_selector_row"
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag(rowTestTag),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(
            count = collections.size,
            key = { idx -> collections[idx].id }
        ) { idx ->
            val collection = collections[idx]
            val isSelected = selectedCollectionIds.contains(collection.id)
            LaterboxCollectionSelectChip(
                name = collection.name,
                isSelected = isSelected,
                onClick = { onToggleCollection(collection.id) }
            )
        }

        item(key = "create_new_collection_chip") {
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = spacing.minTouchTarget, minHeight = spacing.minTouchTarget)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Create new collection",
                        onClick = onCreateCollectionClick
                    )
                    .testTag("${rowTestTag}_new_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(LaterboxShapeTokens.Chip)
                        .background(colors.surfaceSecondary)
                        .border(spacing.hairline, colors.borderSubtle, LaterboxShapeTokens.Chip)
                        .padding(horizontal = spacing.md),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = LaterboxIcons.Plus),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.accentPrimary
                        )
                        Text(
                            text = "New",
                            style = typography.metaText.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.accentPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LaterboxCollectionSelectChip(
    name: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Box(
        modifier = Modifier
            .sizeIn(minWidth = spacing.minTouchTarget, minHeight = spacing.minTouchTarget)
            .clickable(
                role = Role.Checkbox,
                onClickLabel = if (isSelected) "Remove from $name" else "Add to $name",
                onClick = onClick
            )
            .semantics { selected = isSelected },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .height(34.dp)
                .clip(LaterboxShapeTokens.Chip)
                .background(if (isSelected) colors.accentPrimary else colors.surfaceSecondary)
                .border(
                    width = spacing.hairline,
                    color = if (isSelected) colors.accentPrimary else colors.borderSubtle,
                    shape = LaterboxShapeTokens.Chip
                )
                .padding(horizontal = spacing.md),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (isSelected) {
                    Icon(
                        painter = painterResource(id = LaterboxIcons.Check),
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = colors.onAccentPrimary
                    )
                }
                Text(
                    text = name,
                    style = typography.metaText.copy(
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (isSelected) colors.onAccentPrimary else colors.textPrimary,
                    maxLines = 1
                )
            }
        }
    }
}
