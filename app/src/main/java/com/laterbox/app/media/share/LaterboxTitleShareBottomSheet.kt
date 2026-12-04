package com.laterbox.app.media.share

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.laterbox.app.R
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.ui.LaterboxImageRequests
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxToastVariant
import com.laterbox.app.ui.theme.DarkLaterboxColors
import com.laterbox.app.ui.theme.InterFamily
import com.laterbox.app.ui.theme.JetBrainsMonoFamily
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.LightLaterboxColors
import com.laterbox.app.ui.theme.NewsreaderFamily
import com.laterbox.app.ui.util.SaveFeedbackHelper
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaterboxTitleShareBottomSheet(
    item: MovieTitleSummary,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val scope = rememberCoroutineScope()
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.92f).dp

    val cardData = remember(item) {
        TitleShareCardMetadataMapper.fromSummary(item)
    }
    var selectedThemeName by rememberSaveable(item.compositeId) {
        mutableStateOf(if (colors.isDark) ShareCardTheme.DARK.name else ShareCardTheme.LIGHT.name)
    }
    val selectedTheme = remember(selectedThemeName) {
        ShareCardTheme.entries.firstOrNull { it.name == selectedThemeName }
            ?: if (colors.isDark) ShareCardTheme.DARK else ShareCardTheme.LIGHT
    }

    var isExporting by remember { mutableStateOf(false) }
    var statusErrorMessage by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = {
            if (!isExporting) onDismiss()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceElevated,
        modifier = modifier.testTag("title_share_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Share title",
                        style = typography.sheetTitle,
                        color = colors.textPrimary
                    )
                    Text(
                        text = cardData.title,
                        style = typography.metaText,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { if (!isExporting) onDismiss() },
                    enabled = !isExporting,
                    modifier = Modifier.testTag("share_sheet_close")
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Close),
                        contentDescription = "Close share sheet",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 4:5 Branded Title Card Preview
            TitleShareCardPreview(
                card = cardData,
                theme = selectedTheme,
                modifier = Modifier
                    .widthIn(max = 228.dp)
                    .fillMaxWidth()
                    .testTag("title_share_card_preview")
            )

            // Compact Light / Dark Segmented Switcher
            ShareCardThemeSegmentedControl(
                selectedTheme = selectedTheme,
                enabled = !isExporting,
                onSelectTheme = { theme ->
                    selectedThemeName = theme.name
                    statusErrorMessage = null
                },
                modifier = Modifier.widthIn(max = 228.dp)
            )

            statusErrorMessage?.let { errorMsg ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.accentContainer.copy(alpha = 0.7f),
                    border = BorderStroke(0.75.dp, colors.accentPrimary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("share_sheet_error_banner")
                ) {
                    Text(
                        text = errorMsg,
                        style = typography.bodySecondary,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }

            // Primary Actions: Share title (link) + Export card (1080x1350 PNG + share)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        statusErrorMessage = null
                        val launched = LaterboxShareHelper.shareTitle(context, item)
                        if (launched) {
                            onDismiss()
                        }
                    },
                    enabled = !isExporting,
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("share_action_link")
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Share),
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Share title",
                        style = typography.buttonLabel,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = {
                        if (isExporting) return@Button
                        isExporting = true
                        statusErrorMessage = null
                        scope.launch {
                            val outcome = try {
                                LaterboxShareHelper.exportAndShareTitleCard(
                                    context = context,
                                    item = item,
                                    theme = selectedTheme
                                )
                            } finally {
                                isExporting = false
                            }
                            when (outcome) {
                                is LaterboxShareHelper.CardExportOutcome.Shared -> {
                                    val savedMsg = if (outcome.savedToPublicGallery) {
                                        "Card saved to Pictures/Laterbox"
                                    } else {
                                        "Card exported and ready to share"
                                    }
                                    SaveFeedbackHelper.showInAppOrSystem(
                                        context,
                                        savedMsg,
                                        LaterboxToastVariant.SUCCESS
                                    )
                                    onDismiss()
                                }
                                is LaterboxShareHelper.CardExportOutcome.SavedButShareFailed -> {
                                    statusErrorMessage = outcome.errorMessage
                                    SaveFeedbackHelper.showInAppOrSystem(
                                        context,
                                        outcome.errorMessage,
                                        LaterboxToastVariant.WARNING
                                    )
                                }
                                is LaterboxShareHelper.CardExportOutcome.Failed -> {
                                    statusErrorMessage = outcome.errorMessage
                                }
                            }
                        }
                    },
                    enabled = !isExporting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.onAccentPrimary,
                        disabledContainerColor = colors.accentPrimary.copy(alpha = 0.65f),
                        disabledContentColor = colors.onAccentPrimary.copy(alpha = 0.85f)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("share_action_export_card")
                ) {
                    if (isExporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.onAccentPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Exporting...",
                            style = typography.buttonLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Icon(
                            painter = painterResource(LaterboxIcons.Download),
                            contentDescription = null,
                            tint = colors.onAccentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Export card",
                            style = typography.buttonLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            val directTargets = remember(context) {
                LaterboxShareHelper.resolveInstalledDirectShareTargets(context)
            }
            if (directTargets.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("share_direct_targets_section"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Share directly to",
                        style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary
                    )
                    androidx.compose.foundation.lazy.LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(
                            count = directTargets.size,
                            key = { idx -> directTargets[idx].app.id }
                        ) { idx ->
                            val target = directTargets[idx]
                            val appBitmap: ImageBitmap? = remember(target.app.id, target.iconDrawable) {
                                val drawable = target.iconDrawable
                                if (drawable == null) {
                                    null
                                } else {
                                    runCatching {
                                        val bmp = android.graphics.Bitmap.createBitmap(
                                            96,
                                            96,
                                            android.graphics.Bitmap.Config.ARGB_8888
                                        )
                                        val canvas = android.graphics.Canvas(bmp)
                                        drawable.setBounds(0, 0, 96, 96)
                                        drawable.draw(canvas)
                                        bmp.asImageBitmap()
                                    }.getOrNull()
                                }
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !isExporting) {
                                        if (isExporting) return@clickable
                                        isExporting = true
                                        statusErrorMessage = null
                                        scope.launch {
                                            val outcome = try {
                                                LaterboxShareHelper.shareDirectlyToApp(
                                                    context = context,
                                                    target = target,
                                                    item = item,
                                                    theme = selectedTheme
                                                )
                                            } finally {
                                                isExporting = false
                                            }
                                            when (outcome) {
                                                is LaterboxShareHelper.CardExportOutcome.Shared -> onDismiss()
                                                is LaterboxShareHelper.CardExportOutcome.SavedButShareFailed -> {
                                                    statusErrorMessage = outcome.errorMessage
                                                }
                                                is LaterboxShareHelper.CardExportOutcome.Failed -> {
                                                    statusErrorMessage = outcome.errorMessage
                                                }
                                            }
                                        }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                    .testTag("share_direct_${target.app.id}")
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = colors.surfaceSecondary,
                                    border = BorderStroke(0.75.dp, colors.borderSubtle),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (appBitmap != null) {
                                            Image(
                                                bitmap = appBitmap,
                                                contentDescription = target.app.label,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                            )
                                        } else {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Send),
                                                contentDescription = target.app.label,
                                                tint = colors.accentPrimary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = target.app.label,
                                    style = typography.caption,
                                    color = colors.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ShareCardThemeSegmentedControl(
    selectedTheme: ShareCardTheme,
    enabled: Boolean,
    onSelectTheme: (ShareCardTheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceSecondary,
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            ShareCardTheme.entries.forEach { option ->
                val isSelected = option == selectedTheme
                val pillTag = if (option == ShareCardTheme.LIGHT) {
                    "share_theme_light"
                } else {
                    "share_theme_dark"
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (isSelected) colors.surfaceElevated else Color.Transparent
                        )
                        .then(
                            if (isSelected) {
                                Modifier.border(
                                    0.75.dp,
                                    colors.borderSubtle,
                                    RoundedCornerShape(9.dp)
                                )
                            } else {
                                Modifier
                            }
                        )
                        .clickable(
                            enabled = enabled,
                            role = Role.RadioButton
                        ) { onSelectTheme(option) }
                        .padding(vertical = 8.dp)
                        .testTag(pillTag),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) colors.accentPrimary else colors.textTertiary.copy(alpha = 0.45f)
                                )
                        )
                        Text(
                            text = option.label,
                            style = typography.labelMedium.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (isSelected) colors.textPrimary else colors.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TitleShareCardPreview(
    card: TitleShareCardData,
    theme: ShareCardTheme,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val palette = if (theme == ShareCardTheme.DARK) DarkLaterboxColors else LightLaterboxColors
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier
            .aspectRatio(4f / 5f)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.backgroundPrimary)
            .border(1.dp, palette.borderSubtle, RoundedCornerShape(14.dp))
    ) {
        val cardW = maxWidth
        fun pxToDp(px: Float) = cardW * (px / LaterboxShareCardRenderer.CARD_WIDTH_PX.toFloat())
        fun pxToSp(px: Float) = with(density) { pxToDp(px).toSp() }

        val insetPad = pxToDp(34f)
        val innerPadX = pxToDp(44f)
        val innerPadY = pxToDp(38f)

        Surface(
            shape = RoundedCornerShape(pxToDp(28f)),
            color = palette.surfacePrimary,
            border = BorderStroke(1.dp, palette.borderSubtle),
            modifier = Modifier
                .fillMaxSize()
                .padding(insetPad)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = innerPadX, vertical = innerPadY),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Header: Laterbox mark + wordmark + media badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(pxToDp(16f))
                    ) {
                        Box(
                            modifier = Modifier
                                .size(pxToDp(58f))
                                .clip(RoundedCornerShape(pxToDp(14f)))
                                .background(Color(0xFF1B1A18))
                                .border(0.75.dp, palette.borderSubtle, RoundedCornerShape(pxToDp(14f))),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                                contentDescription = "Laterbox logo",
                                modifier = Modifier.size(pxToDp(50f))
                            )
                        }
                        Text(
                            text = "Laterbox",
                            style = TextStyle(
                                fontFamily = NewsreaderFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = pxToSp(38f),
                                lineHeight = pxToSp(44f),
                                letterSpacing = (-0.5).sp
                            ),
                            color = palette.textPrimary,
                            maxLines = 1
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(pxToDp(14f)),
                        color = palette.accentContainer,
                        border = BorderStroke(0.75.dp, palette.borderSubtle)
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = pxToDp(18f),
                                vertical = pxToDp(8f)
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = card.mediaTypeLabel.uppercase(Locale.US),
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = pxToSp(18f),
                                    letterSpacing = 0.5.sp
                                ),
                                color = palette.textSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Hero Poster (2:3 aspect ratio preserved cleanly)
                var posterLoaded by remember(card.posterUrl) { mutableStateOf(false) }
                val posterBg = palette.surfaceSecondary
                Box(
                    modifier = Modifier
                        .weight(1f, fill = true)
                        .padding(vertical = pxToDp(12f))
                        .aspectRatio(2f / 3f, matchHeightConstraintsFirst = true)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(pxToDp(22f)))
                        .background(posterBg)
                        .border(0.75.dp, palette.borderSubtle, RoundedCornerShape(pxToDp(22f))),
                    contentAlignment = Alignment.Center
                ) {
                    if (!posterLoaded) {
                        Column(
                            modifier = Modifier.padding(horizontal = pxToDp(24f)),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(pxToDp(18f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(pxToDp(96f))
                                    .clip(RoundedCornerShape(pxToDp(22f)))
                                    .background(Color(0xFF1B1A18)),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_launcher_foreground),
                                    contentDescription = null,
                                    modifier = Modifier.size(pxToDp(80f))
                                )
                            }
                            Text(
                                text = card.title,
                                style = TextStyle(
                                    fontFamily = NewsreaderFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = pxToSp(26f),
                                    lineHeight = pxToSp(32f)
                                ),
                                color = palette.textSecondary,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (!card.posterUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = LaterboxImageRequests.poster(context, card.posterUrl, crossfade = false),
                            contentDescription = "${card.title} poster",
                            contentScale = ContentScale.Crop,
                            onSuccess = { posterLoaded = true },
                            onError = { posterLoaded = false },
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("title_share_preview_poster")
                        )
                    }
                }

                // Metadata below poster
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(pxToDp(10f))
                ) {
                    Text(
                        text = card.title,
                        style = TextStyle(
                            fontFamily = NewsreaderFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = pxToSp(48f),
                            lineHeight = pxToSp(52f),
                            letterSpacing = (-0.4).sp
                        ),
                        color = palette.textPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("title_share_preview_title")
                    )

                    val detailParts = buildList {
                        card.releaseYear?.let { add(it.toString()) }
                        card.durationFormatted?.let { add(it) }
                        card.ratingWithSource?.let { add("★ $it") }
                    }
                    if (detailParts.isNotEmpty()) {
                        val fullText = detailParts.joinToString("  ·  ")
                        val starIdx = fullText.indexOf('★')
                        val annotatedMeta = buildAnnotatedString {
                            if (starIdx >= 0) {
                                append(fullText.substring(0, starIdx))
                                withStyle(SpanStyle(color = palette.accentPrimary)) {
                                    append("★")
                                }
                                append(fullText.substring(starIdx + 1))
                            } else {
                                append(fullText)
                            }
                        }
                        Text(
                            text = annotatedMeta,
                            style = TextStyle(
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = pxToSp(28f),
                                lineHeight = pxToSp(33f)
                            ),
                            color = palette.textSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("title_share_preview_meta")
                        )
                    }

                    if (card.genres.isNotEmpty()) {
                        Text(
                            text = card.genres.joinToString("  ·  "),
                            style = TextStyle(
                                fontFamily = InterFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = pxToSp(25f),
                                lineHeight = pxToSp(30f)
                            ),
                            color = palette.textTertiary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("title_share_preview_genres")
                        )
                    }

                    Spacer(modifier = Modifier.height(pxToDp(6f)))
                    Row(
                        modifier = Modifier.padding(top = pxToDp(4f)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(pxToDp(12f))
                    ) {
                        Box(
                            modifier = Modifier
                                .size(pxToDp(32f))
                                .clip(RoundedCornerShape(pxToDp(8f)))
                                .background(Color(0xFF1B1A18)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                                contentDescription = "Laterbox logo",
                                modifier = Modifier.size(pxToDp(26f))
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(pxToDp(22f))
                                .background(palette.borderSubtle)
                        )
                        Text(
                            text = "laterbox.xyz",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = pxToSp(22f),
                                letterSpacing = 0.6.sp
                            ),
                            color = palette.textSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
