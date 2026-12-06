package com.laterbox.app.ui.onboarding

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.capture.ClipboardSuggestionManager
import com.laterbox.app.capture.UrlCaptureExtractor
import com.laterbox.app.capture.UrlExtractionResult
import com.laterbox.app.domain.util.UrlNormalizer
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxPrimaryButton
import com.laterbox.app.ui.components.LaterboxSecondaryButton
import com.laterbox.app.ui.components.LaterboxShapeTokens
import com.laterbox.app.ui.theme.LaterboxTheme

/**
 * 1-step action-first welcome and revisit-able Starter Guide sheet.
 * Works 100% offline with zero mandatory account or permission walls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    onCompleteOnboardingWithOptions: ((seedStarterLink: Boolean, clipboardUrl: String?) -> Unit)? = null,
    isStarterGuideRevisit: Boolean = false
) {
    val context = LocalContext.current
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    val detectedClipboardLink = remember(context, isStarterGuideRevisit) {
        if (isStarterGuideRevisit) return@remember null
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipMeta = ClipboardSuggestionManager.extractClipMetadata(cm)
            if (clipMeta != null && !clipMeta.isSensitive && !clipMeta.text.isNullOrBlank()) {
                val extracted = UrlCaptureExtractor.extract(clipMeta.text)
                if (extracted is UrlExtractionResult.SingleUrl) {
                    extracted.normalizedUrl to UrlNormalizer.extractDomain(extracted.normalizedUrl)
                } else {
                    null
                }
            } else {
                null
            }
        }.getOrNull()
    }
    var saveClipboardUrl by remember(detectedClipboardLink) {
        mutableStateOf(detectedClipboardLink != null)
    }

    val finishOnboarding: (seedGuide: Boolean) -> Unit = { seedGuide ->
        val clipUrl = if (saveClipboardUrl) detectedClipboardLink?.first else null
        if (onCompleteOnboardingWithOptions != null) {
            onCompleteOnboardingWithOptions(seedGuide, clipUrl)
        } else {
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { finishOnboarding(false) },
        sheetState = sheetState,
        shape = LaterboxTheme.shapes.Sheet,
        containerColor = colors.surfaceElevated,
        contentColor = colors.textPrimary,
        tonalElevation = 0.dp,
        modifier = modifier.testTag("onboarding_welcome_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = spacing.l, vertical = spacing.xs)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isStarterGuideRevisit) "STARTER GUIDE" else "WELCOME TO LATERBOX",
                        style = typography.metadataMono,
                        color = colors.accentPrimary,
                        letterSpacing = 1.sp
                    )
                    TextButton(
                        onClick = { finishOnboarding(false) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    ) {
                        Text(
                            text = "Close",
                            style = typography.uiMedium,
                            color = colors.textSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(spacing.xs))

                Text(
                    text = "A calm home for everything worth coming back to.",
                    style = typography.editorialDisplay.copy(fontSize = 22.sp, lineHeight = 27.sp),
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(spacing.xs))
                Text(
                    text = "Save links from any app, read clean distraction-free articles offline, and pick up shows right where you left off.",
                    style = typography.bodyPrimary,
                    color = colors.textSecondary
                )

                Spacer(modifier = Modifier.height(spacing.sm))

                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    WelcomeCapabilityRow(
                        iconRes = LaterboxIcons.Plus,
                        title = "Save in one tap",
                        subtitle = "Paste links, use Android Share, or tap Quick Save (+) anytime"
                    )
                    WelcomeCapabilityRow(
                        iconRes = LaterboxIcons.Folder,
                        title = "Stay organized effortlessly",
                        subtitle = "Filter Unread & Archive, group into Collections, set gentle reminders"
                    )
                    WelcomeCapabilityRow(
                        iconRes = LaterboxIcons.Play,
                        title = "Read & Watch offline",
                        subtitle = "Saved articles, YouTube transcripts, and downloads stay private on your device"
                    )
                }

                if (detectedClipboardLink != null) {
                    Spacer(modifier = Modifier.height(spacing.sm))
                    Surface(
                        shape = LaterboxShapeTokens.Card,
                        color = colors.accentContainer.copy(alpha = 0.45f),
                        border = BorderStroke(spacing.hairline, colors.accentPrimary.copy(alpha = 0.3f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Switch) { saveClipboardUrl = !saveClipboardUrl }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = spacing.md, vertical = spacing.xs),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = spacing.sm)
                            ) {
                                Text(
                                    text = "Save link in your clipboard",
                                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = detectedClipboardLink.second,
                                    style = typography.metaText,
                                    color = colors.accentPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = saveClipboardUrl,
                                onCheckedChange = { saveClipboardUrl = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = colors.onAccentPrimary,
                                    checkedTrackColor = colors.accentPrimary
                                )
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.md))

            LaterboxPrimaryButton(
                text = if (isStarterGuideRevisit) "Back to Laterbox" else "Start exploring",
                onClick = { finishOnboarding(false) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_primary_cta")
            )

            Spacer(modifier = Modifier.height(spacing.xs))

            LaterboxSecondaryButton(
                text = "See what Laterbox can do",
                onClick = { finishOnboarding(true) },
                leadingIcon = LaterboxIcons.Sparkles,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_starter_guide_cta")
            )

            Spacer(modifier = Modifier.height(spacing.sm))
        }
    }
}

@Composable
private fun WelcomeCapabilityRow(
    iconRes: Int,
    title: String,
    subtitle: String
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(spacing.cardRadius))
            .background(colors.surfaceSecondary)
            .border(spacing.hairline, colors.borderSubtle, RoundedCornerShape(spacing.cardRadius))
            .padding(horizontal = spacing.md, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(LaterboxShapeTokens.IconButton)
                .background(colors.accentContainer.copy(alpha = 0.65f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = null,
                tint = colors.accentPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary
            )
            Text(
                text = subtitle,
                style = typography.metaText,
                color = colors.textSecondary
            )
        }
    }
}
