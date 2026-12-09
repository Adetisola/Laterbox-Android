package com.laterbox.app.movies.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.laterbox.app.movies.domain.model.AudioDubInfo
import com.laterbox.app.movies.domain.model.OfflineMediaAvailability
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PlayerMoreSubmenu {
    AUDIO,
    SUBTITLES,
    SPEED,
    QUALITY
}

data class PopoverAudioTrackItem(
    val index: Int,
    val label: String,
    val languageCode: String?,
    val isSelected: Boolean
)

val SUPPORTED_PLAYBACK_SPEEDS: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

fun snapToSupportedPlaybackSpeed(value: Float): Float =
    SUPPORTED_PLAYBACK_SPEEDS.minByOrNull { abs(it - value) } ?: 1.0f

@Composable
fun PlayerMoreSubmenuPopover(
    activeSubmenu: PlayerMoreSubmenu?,
    anchorOffset: IntOffset,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    if (activeSubmenu == null) return
    val colors = LaterboxTheme.colors
    val config = LocalConfiguration.current
    val maxPopoverWidth = (config.screenWidthDp.dp - 24.dp).coerceIn(200.dp, 276.dp)
    val maxPopoverHeight = (config.screenHeightDp.dp - 120.dp).coerceIn(180.dp, 300.dp)
    val tag = when (activeSubmenu) {
        PlayerMoreSubmenu.AUDIO -> "player_audio_popover"
        PlayerMoreSubmenu.SUBTITLES -> "player_subtitle_popover"
        PlayerMoreSubmenu.SPEED -> "player_speed_popover"
        PlayerMoreSubmenu.QUALITY -> "player_quality_popover"
    }

    Popup(
        alignment = Alignment.TopEnd,
        offset = anchorOffset,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            clippingEnabled = true
        )
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.borderSubtle.copy(alpha = 0.75f)),
            shadowElevation = 10.dp,
            modifier = Modifier
                .widthIn(min = 210.dp, max = maxPopoverWidth)
                .heightIn(max = maxPopoverHeight)
                .testTag(tag)
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
fun PlayerAudioSubmenuContent(
    inStreamTracks: List<PopoverAudioTrackItem>,
    hasManualAudioOverride: Boolean,
    availableDubs: List<AudioDubInfo>,
    activeTitleId: String,
    remoteOptionsLoading: Boolean,
    onSelectAutoAudio: () -> Unit,
    onSelectInStreamTrack: (Int) -> Unit,
    onSelectAudioDub: (AudioDubInfo) -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (inStreamTracks.isNotEmpty()) {
            PopoverSectionLabel("Stream Audio")
            PopoverOptionRow(
                label = "Auto / Default",
                selected = !hasManualAudioOverride,
                onClick = onSelectAutoAudio,
                modifier = Modifier.testTag("player_audio_auto_option")
            )
            inStreamTracks.forEach { option ->
                PopoverOptionRow(
                    label = option.label,
                    selected = hasManualAudioOverride && option.isSelected,
                    onClick = { onSelectInStreamTrack(option.index) },
                    modifier = Modifier.testTag("player_audio_track_${option.index}")
                )
            }
        }

        if (availableDubs.isNotEmpty()) {
            if (inStreamTracks.isNotEmpty()) {
                HorizontalDivider(
                    color = colors.borderSubtle.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            PopoverSectionLabel("Language Versions")
            availableDubs.forEach { dub ->
                val hasRef = !dub.referenceId.isNullOrBlank()
                val isSelectedDub = hasRef && dub.referenceId == activeTitleId
                PopoverOptionRow(
                    label = dub.label,
                    selected = isSelectedDub,
                    enabled = hasRef,
                    onClick = { if (!isSelectedDub) onSelectAudioDub(dub) },
                    modifier = Modifier.testTag("player_audio_dub_${dub.referenceId ?: dub.language}")
                )
            }
        }

        if (remoteOptionsLoading && availableDubs.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    color = colors.accentPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Checking audio options...",
                    style = typography.caption,
                    color = colors.textSecondary
                )
            }
        } else if (inStreamTracks.isEmpty() && availableDubs.isEmpty()) {
            Text(
                text = "Only the default audio track is available.",
                style = typography.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
fun PlayerSubtitleSubmenuContent(
    localSubtitles: List<SubtitleTrack>,
    remoteSubtitles: List<SubtitleTrack>,
    selectedSubtitle: SubtitleTrack?,
    downloadingSubtitleUrls: Set<String>,
    failedSubtitleCount: Int,
    isRetryingSubtitles: Boolean,
    remoteOptionsLoading: Boolean,
    onSelectSubtitle: (SubtitleTrack?) -> Unit,
    onDownloadSubtitle: (SubtitleTrack) -> Unit,
    onRetryFailedSubtitles: () -> Unit,
    onOpenStyleDialog: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        PopoverOptionRow(
            label = "Off",
            selected = selectedSubtitle == null,
            onClick = { onSelectSubtitle(null) },
            modifier = Modifier.testTag("player_subtitle_off_option")
        )

        if (localSubtitles.isNotEmpty()) {
            localSubtitles.forEach { track ->
                val isSelected = track.id == selectedSubtitle?.id || track.url == selectedSubtitle?.url
                PopoverOptionRow(
                    label = track.label,
                    selected = isSelected,
                    trailing = if (track.isOfflineLocal) {
                        {
                            CompactStatusPill(
                                text = OfflineMediaAvailability.READY_LABEL,
                                accentColor = Color(0xFF4CAF50)
                            )
                        }
                    } else null,
                    onClick = { onSelectSubtitle(track) },
                    modifier = Modifier.testTag("player_subtitle_option_${track.languageCode}")
                )
            }
        }

        if (remoteSubtitles.isNotEmpty()) {
            HorizontalDivider(
                color = colors.borderSubtle.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 4.dp)
            )
            PopoverSectionLabel("Available Online")
            remoteSubtitles.forEachIndexed { idx, track ->
                val isDownloading = track.url.trim() in downloadingSubtitleUrls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !isDownloading) { onDownloadSubtitle(track) }
                        .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
                        .testTag("player_remote_subtitle_$idx"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = track.label,
                        style = typography.uiLabel,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isDownloading) {
                        CircularProgressIndicator(
                            color = colors.accentPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .size(16.dp)
                        )
                    } else {
                        IconButton(
                            onClick = { onDownloadSubtitle(track) },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("player_subtitle_download_$idx")
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Download),
                                contentDescription = "Download ${track.label} subtitles",
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        if (failedSubtitleCount > 0) {
            HorizontalDivider(
                color = colors.borderSubtle.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 4.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.accentContainer.copy(alpha = 0.45f))
                    .clickable(enabled = !isRetryingSubtitles) { onRetryFailedSubtitles() }
                    .padding(horizontal = 8.dp, vertical = 7.dp)
                    .testTag("player_subtitle_retry_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isRetryingSubtitles) {
                    CircularProgressIndicator(
                        color = colors.accentPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Icon(
                        painter = painterResource(LaterboxIcons.Refresh),
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Text(
                    text = if (isRetryingSubtitles) {
                        "Retrying subtitles..."
                    } else {
                        "Retry $failedSubtitleCount failed subtitle${if (failedSubtitleCount == 1) "" else "s"}"
                    },
                    style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (localSubtitles.isEmpty() && remoteSubtitles.isEmpty()) {
            Text(
                text = if (remoteOptionsLoading) "Checking subtitles..." else "No subtitle tracks available.",
                style = typography.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }

        HorizontalDivider(
            color = colors.borderSubtle.copy(alpha = 0.5f),
            modifier = Modifier.padding(vertical = 4.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onOpenStyleDialog() }
                .padding(horizontal = 8.dp, vertical = 7.dp)
                .testTag("player_subtitle_set_style_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Set style",
                style = typography.uiLabel.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary
            )
            Icon(
                painter = painterResource(LaterboxIcons.ChevronRight),
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerSpeedSubmenuContent(
    selectedSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onPresetPicked: ((Float) -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val currentIndex = SUPPORTED_PLAYBACK_SPEEDS
        .indexOfFirst { abs(it - selectedSpeed) < 0.01f }
        .coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (abs(selectedSpeed - 1.0f) < 0.01f) "1.0x · Normal" else "${selectedSpeed}x",
                style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                color = colors.accentPrimary,
                modifier = Modifier.testTag("player_speed_value_label")
            )
            if (abs(selectedSpeed - 1.0f) >= 0.01f) {
                Text(
                    text = "Reset",
                    style = typography.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onSelectSpeed(1.0f) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        Slider(
            value = currentIndex.toFloat(),
            onValueChange = { rawIdx ->
                val snappedIdx = rawIdx.roundToInt().coerceIn(0, SUPPORTED_PLAYBACK_SPEEDS.lastIndex)
                onSelectSpeed(SUPPORTED_PLAYBACK_SPEEDS[snappedIdx])
            },
            valueRange = 0f..SUPPORTED_PLAYBACK_SPEEDS.lastIndex.toFloat(),
            steps = (SUPPORTED_PLAYBACK_SPEEDS.size - 2).coerceAtLeast(0),
            colors = SliderDefaults.colors(
                thumbColor = colors.accentPrimary,
                activeTrackColor = colors.accentPrimary,
                inactiveTrackColor = colors.borderSubtle
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("player_speed_slider")
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SUPPORTED_PLAYBACK_SPEEDS.forEach { spd ->
                val isSelected = abs(spd - selectedSpeed) < 0.01f
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isSelected) colors.accentPrimary else colors.surfaceSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            onSelectSpeed(spd)
                            onPresetPicked?.invoke(spd)
                        }
                        .testTag("player_speed_option_$spd")
                ) {
                    Text(
                        text = "${spd}x",
                        style = typography.caption.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (isSelected) colors.onAccentPrimary else colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun PlayerQualitySubmenuContent(
    localAndStreamSources: List<PlaybackSource>,
    remoteSources: List<PlaybackSource>,
    selectedSource: PlaybackSource,
    remoteOptionsLoading: Boolean,
    remoteOptionsError: String?,
    isEnqueuingDownload: Boolean,
    onSelectSource: (PlaybackSource) -> Unit,
    onDownloadSource: (PlaybackSource) -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    val seenUrls = LinkedHashSet<String>()
    val allSources = buildList {
        for (src in localAndStreamSources) {
            val key = src.url.trim().ifBlank { src.id }
            if (seenUrls.add(key)) add(src)
        }
        for (src in remoteSources) {
            val key = src.url.trim().ifBlank { src.id }
            if (seenUrls.add(key)) add(src)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        allSources.forEachIndexed { idx, source ->
            val isSelected = source.id == selectedSource.id || source.url.trim() == selectedSource.url.trim()
            val canDownload = !source.isOfflineLocal &&
                source.isAuthorised &&
                (source.url.startsWith("http://") || source.url.startsWith("https://")) &&
                !source.format.equals("DASH", ignoreCase = true) &&
                !source.format.equals("HLS", ignoreCase = true)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) colors.accentContainer.copy(alpha = 0.7f) else Color.Transparent)
                    .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectSource(source) }
                        .testTag("player_quality_play_$idx"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(
                            if (isSelected) LaterboxIcons.Check else LaterboxIcons.Play
                        ),
                        contentDescription = if (isSelected) "Active quality" else "Stream ${source.qualityLabel}",
                        tint = if (isSelected) colors.accentPrimary else colors.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${source.qualityLabel} · ${source.format}",
                            style = typography.uiLabel.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (isSelected) colors.accentPrimary else colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        source.sizeMb?.takeIf { it > 0.0 }?.let { mb ->
                            Text(
                                text = "${mb.roundToInt()} MB",
                                style = typography.caption,
                                color = colors.textSecondary
                            )
                        }
                    }
                }

                if (source.isOfflineLocal) {
                    CompactStatusPill(
                        text = OfflineMediaAvailability.READY_LABEL,
                        accentColor = Color(0xFF4CAF50),
                        modifier = Modifier.testTag("player_quality_offline_badge")
                    )
                } else if (canDownload) {
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = { onDownloadSource(source) },
                        enabled = !isEnqueuingDownload,
                        modifier = Modifier
                            .size(30.dp)
                            .testTag("player_quality_download_$idx")
                    ) {
                        Icon(
                            painter = painterResource(LaterboxIcons.Download),
                            contentDescription = "Download ${source.qualityLabel}",
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        if (remoteOptionsLoading) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    color = colors.accentPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Loading online qualities...",
                    style = typography.caption,
                    color = colors.textSecondary
                )
            }
        } else if (remoteOptionsError != null && remoteSources.isEmpty() && allSources.all { it.isOfflineLocal }) {
            Text(
                text = "Connect to the internet for streaming qualities.",
                style = typography.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun PopoverSectionLabel(text: String) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Text(
        text = text,
        style = typography.caption.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
        color = colors.textSecondary,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

@Composable
private fun PopoverOptionRow(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.accentContainer.copy(alpha = 0.7f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            Icon(
                painter = painterResource(LaterboxIcons.Check),
                contentDescription = "Selected",
                tint = colors.accentPrimary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = label,
            style = typography.uiLabel.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = when {
                !enabled -> colors.textSecondary.copy(alpha = 0.6f)
                selected -> colors.accentPrimary
                else -> colors.textPrimary
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Spacer(modifier = Modifier.width(6.dp))
            trailing()
        }
    }
}

@Composable
private fun CompactStatusPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val typography = LaterboxTheme.typography
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = accentColor.copy(alpha = 0.16f),
        border = BorderStroke(0.75.dp, accentColor.copy(alpha = 0.55f)),
        modifier = modifier.semantics { contentDescription = text }
    ) {
        Text(
            text = text,
            style = typography.caption.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
            color = accentColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
