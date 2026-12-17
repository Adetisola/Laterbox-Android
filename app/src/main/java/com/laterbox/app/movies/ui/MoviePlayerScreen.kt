package com.laterbox.app.movies.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.util.Rational
import android.widget.Toast
import androidx.activity.compose.BackHandler
import com.laterbox.app.movies.playback.LaterboxPipController
import com.laterbox.app.movies.playback.LaterboxPipSpec
import com.laterbox.app.movies.playback.LocalIsInPictureInPictureMode
import com.laterbox.app.movies.playback.PlaybackSessionTarget
import com.laterbox.app.movies.playback.PlayerBackAction
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.laterbox.app.data.preferences.SubtitleStyleConfig
import com.laterbox.app.movies.data.cache.MoviesMediaCache
import com.laterbox.app.movies.domain.model.AudioDubInfo
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.OfflineMediaAvailability
import com.laterbox.app.movies.domain.model.PlaybackMarkerWindow
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SubtitleTrack
import android.util.Log
import com.laterbox.app.movies.playback.LaterboxPlaybackBridge
import com.laterbox.app.movies.playback.PlaybackSessionService
import com.laterbox.app.movies.ui.player.LaterboxVideoSurface
import com.laterbox.app.movies.ui.player.PlayerAudioBoostController
import com.laterbox.app.movies.ui.player.PlayerBrightnessHelper
import com.laterbox.app.movies.ui.player.PlayerBrightnessHud
import com.laterbox.app.movies.ui.player.PlayerGesturesMath
import com.laterbox.app.movies.ui.player.PlayerHold2xSpeedBadge
import com.laterbox.app.movies.ui.player.PlayerHorizontalScrubHud
import com.laterbox.app.movies.ui.player.PlayerSeekFeedbackBadge
import com.laterbox.app.movies.ui.player.PlayerTapGestureTracker
import com.laterbox.app.movies.ui.player.PlayerTapOutcome
import com.laterbox.app.movies.ui.player.PlayerVolumeBoostHud
import com.laterbox.app.movies.ui.player.SeekSensitivityTier
import com.laterbox.app.movies.ui.player.SubtitleStyleDialog
import com.laterbox.app.movies.ui.player.SubtitleStyleHelper
import com.laterbox.app.movies.ui.player.playerDragGestures
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@Composable
fun MoviePlayerScreen(
    uiState: MoviePlayerUiState,
    onBackClick: () -> Unit,
    onRetry: () -> Unit,
    onSelectSource: (source: PlaybackSource, currentPosMs: Long) -> Unit,
    onPlaybackSourceFailed: (failedUrl: String, currentPosMs: Long, httpStatusCode: Int?) -> Boolean = { _, _, _ -> false },
    onPlaybackSourceFailedDetailed: ((failedUrl: String, currentPosMs: Long, info: PlaybackHttpFailureInfo?) -> Boolean)? = null,
    onSelectSubtitle: (track: SubtitleTrack?, currentPosMs: Long) -> Unit,
    onSaveProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onDownloadSource: (PlaybackSource) -> Unit = {},
    onDownloadSubtitleTrack: (track: SubtitleTrack, currentPosMs: Long) -> Unit = { _, _ -> },
    onRetryFailedSubtitles: () -> Unit = {},
    onDismissDownloadStatus: () -> Unit = {},
    onDismissPlaybackNotice: () -> Unit = {},
    onSelectAudioDub: (dub: AudioDubInfo, currentPosMs: Long) -> Unit = { _, _ -> },
    onSelectInStreamAudio: (language: String?, label: String?) -> Unit = { _, _ -> },
    onNextEpisode: () -> Unit = {},
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit = {},
    onToggleAmbientMode: (Boolean) -> Unit = {},
    onTogglePlaybackReaction: ((com.laterbox.app.data.local.entity.TitleReaction, Long, Long) -> Unit)? = null,
    onShareClick: (() -> Unit)? = null,
    onOpenRelatedTitle: (providerId: String, titleId: String) -> Unit = { _, _ -> },
    onSaveProgressForEpisode: ((positionMs: Long, durationMs: Long, expectedEpisodeKey: String) -> Unit)? = null,
    onSaveProgressWithState: ((positionMs: Long, durationMs: Long, expectedEpisodeKey: String, isPlaybackEnded: Boolean, isGenuineTick: Boolean) -> Unit)? = null,
    onFetchSegmentsIfNeeded: (durationMs: Long) -> Unit = {},
    onLogPlaybackMilestone: ((type: com.laterbox.app.intelligence.model.ExperienceSignalType, positionMs: Long, durationMs: Long) -> Unit)? = null,
    onLogSegmentSkipped: ((segmentType: String, fromPositionMs: Long, toPositionMs: Long, autoSkipped: Boolean) -> Unit)? = null,
    onTryEnterPipOnBack: () -> Boolean = { false },
    sessionTargetOverride: PlaybackSessionTarget? = null,
    introSkipEnabled: Boolean = true,
    introDbEnabled: Boolean = true,
    skipDbEnabled: Boolean = true,
    modifier: Modifier = Modifier,
    @androidx.annotation.VisibleForTesting simulatePlaybackEndedForTest: Boolean = false
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val toastContext = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(uiState.playbackNoticeMessage, uiState.activeTitleId) {
        val notice = uiState.playbackNoticeMessage?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        Toast.makeText(toastContext, notice, Toast.LENGTH_SHORT).show()
        onDismissPlaybackNotice()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("movie_player_screen")
    ) {
        when {
            uiState.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = colors.accentPrimary)
                        Text(
                            text = "Loading video...",
                            style = typography.bodySecondary,
                            color = Color.White.copy(alpha = 0.8f)
                        )
                    }
                }
            }
            uiState.errorMessage != null -> {
                PlayerMessageOverlay(
                    title = "Playback Error",
                    message = uiState.errorMessage,
                    primaryLabel = "Retry",
                    onPrimaryClick = onRetry,
                    secondaryLabel = "Back",
                    onSecondaryClick = onBackClick
                )
            }
            uiState.resolution is PlaybackResolution.Unavailable -> {
                val unavailable = uiState.resolution
                val extUrl = unavailable.externalReferenceUrl
                PlayerMessageOverlay(
                    title = unavailable.title,
                    message = unavailable.reason,
                    primaryLabel = if (!extUrl.isNullOrBlank()) "View Episode Guide" else "Back",
                    onPrimaryClick = {
                        if (!extUrl.isNullOrBlank()) onOpenExternalUrl(extUrl) else onBackClick()
                    },
                    secondaryLabel = if (!extUrl.isNullOrBlank()) "Back" else null,
                    onSecondaryClick = onBackClick,
                    modifier = Modifier.testTag("player_unavailable_state")
                )
            }
            uiState.resolution is PlaybackResolution.Available && uiState.selectedSource != null -> {
                val currentEpisodeKey = uiState.episodeKey
                val summary = uiState.summary
                val streamTarget = remember(
                    sessionTargetOverride,
                    summary?.providerId,
                    summary?.id,
                    uiState.activeTitleId,
                    uiState.seasonNumber,
                    uiState.episodeNumber
                ) {
                    if (sessionTargetOverride != null) {
                        sessionTargetOverride
                    } else {
                        val provId = summary?.providerId?.takeIf { it.isNotBlank() } ?: "moviebox"
                        val tId = summary?.id?.takeIf { it.isNotBlank() } ?: uiState.activeTitleId
                        if (tId.isNotBlank()) {
                            PlaybackSessionTarget.MovieStream(
                                providerId = provId,
                                titleId = tId,
                                seasonNumber = uiState.seasonNumber,
                                episodeNumber = uiState.episodeNumber
                            )
                        } else {
                            null
                        }
                    }
                }
                LaunchedEffect(uiState, streamTarget) {
                    if (streamTarget is PlaybackSessionTarget.MovieStream) {
                        val cacheKey = "${streamTarget.providerId}:${streamTarget.titleId}:${streamTarget.seasonNumber ?: 0}:${streamTarget.episodeNumber ?: 0}"
                        LaterboxPlaybackBridge.cachePlayerUiState(cacheKey, uiState)
                    }
                }
                ActiveVideoPlayerContent(
                    resolution = uiState.resolution,
                    selectedSource = uiState.selectedSource,
                    selectedSubtitle = uiState.selectedSubtitleTrack,
                    startPositionMs = uiState.startPositionMs,
                    activeTitleId = uiState.activeTitleId,
                    availableDubs = uiState.availableDubs,
                    nextEpisodeTarget = uiState.nextEpisodeTarget,
                    nextEpisodePreview = uiState.nextEpisodePreview,
                    isTransitioningNextEpisode = uiState.isTransitioningNextEpisode,
                    relatedTitles = uiState.relatedTitles,
                    playbackPreferences = uiState.playbackPreferences,
                    preferredAudioLanguage = uiState.preferredAudioLanguage,
                    isPlayingOffline = uiState.isPlayingOffline || uiState.selectedSource.isOfflineLocal,
                    introWindow = uiState.introWindow,
                    recapWindow = uiState.recapWindow,
                    segmentMarkers = uiState.segmentMarkers,
                    seasonNumber = uiState.seasonNumber,
                    episodeNumber = uiState.episodeNumber,
                    isEnqueuingDownload = uiState.isEnqueuingDownload,
                    downloadStatusMessage = uiState.downloadStatusMessage,
                    isLocalFile = uiState.isGenericLocalVideo,
                    remoteSources = uiState.remoteSources,
                    remoteOptionsLoading = uiState.remoteOptionsLoading,
                    remoteOptionsError = uiState.remoteOptionsError,
                    remoteSubtitles = uiState.remoteSubtitles,
                    downloadingSubtitleUrls = uiState.downloadingSubtitleUrls,
                    failedSubtitleCount = uiState.failedSubtitleCount,
                    isRetryingSubtitles = uiState.isRetryingSubtitles,
                    sessionTarget = streamTarget,
                    artworkUrl = uiState.episodeArtworkUrl ?: summary?.backdropUrl ?: summary?.posterUrl,
                    simulatePlaybackEndedForTest = simulatePlaybackEndedForTest,
                    onBackClick = onBackClick,
                    onRetry = onRetry,
                    onTryEnterPipOnBack = onTryEnterPipOnBack,
                    onSelectSource = onSelectSource,
                    onPlaybackSourceFailed = onPlaybackSourceFailed,
                    onPlaybackSourceFailedDetailed = onPlaybackSourceFailedDetailed,
                    onSelectSubtitle = onSelectSubtitle,
                    onDownloadSubtitleTrack = onDownloadSubtitleTrack,
                    onRetryFailedSubtitles = onRetryFailedSubtitles,
                    onSelectAudioDub = onSelectAudioDub,
                    onSelectInStreamAudio = onSelectInStreamAudio,
                    onNextEpisode = onNextEpisode,
                    onSaveProgressForEpisode = onSaveProgressForEpisode ?: { pos, dur, expectedKey ->
                        if (expectedKey == currentEpisodeKey) {
                            onSaveProgress(pos, dur)
                        }
                    },
                    onSaveProgressWithState = onSaveProgressWithState,
                    onFetchSegmentsIfNeeded = onFetchSegmentsIfNeeded,
                    onLogPlaybackMilestone = onLogPlaybackMilestone,
                    onLogSegmentSkipped = onLogSegmentSkipped,
                    onOpenExternalUrl = onOpenExternalUrl,
                    onDownloadSource = onDownloadSource,
                    onDismissDownloadStatus = onDismissDownloadStatus,
                    onSubtitleStyleChange = onSubtitleStyleChange,
                    onToggleAmbientMode = onToggleAmbientMode,
                    playbackReaction = uiState.playbackReaction,
                    showQuickEngagementActions = !uiState.isGenericLocalVideo && uiState.summary != null,
                    onTogglePlaybackReaction = onTogglePlaybackReaction,
                    onShareClick = onShareClick,
                    onOpenRelatedTitle = onOpenRelatedTitle,
                    introSkipEnabled = introSkipEnabled,
                    introDbEnabled = introDbEnabled,
                    skipDbEnabled = skipDbEnabled
                )
            }
        }

        // Top close button in loading state so user is never trapped
        if (uiState.isLoading) {
            IconButton(
                onClick = onBackClick,
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(12.dp)
                    .align(Alignment.TopStart)
                    .testTag("player_back_button")
            ) {
                Icon(
                    painter = painterResource(LaterboxIcons.ArrowLeft),
                    contentDescription = "Back",
                    tint = Color.White
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun LocalVideoPlayerScreen(
    asset: com.laterbox.app.media.domain.model.MediaAsset,
    onBackClick: () -> Unit,
    onTryEnterPipOnBack: () -> Boolean = { false },
    playbackPreferences: PlayerPlaybackPreferences = PlayerPlaybackPreferences(),
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit = {},
    onToggleAmbientMode: ((Boolean) -> Unit)? = null,
    offlineSubtitles: List<SubtitleTrack>? = null,
    onSwitchLocalAsset: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val resolvedFile = remember(asset.localPath) {
        val direct = java.io.File(asset.localPath)
        if (direct.isAbsolute && direct.exists()) {
            direct
        } else {
            java.io.File(context.filesDir, "media/${asset.localPath}")
        }
    }
    val playbackUriString = remember(asset.id, asset.localPath, asset.exportedUri, asset.originalSourceUrl) {
        when {
            resolvedFile.exists() -> Uri.fromFile(resolvedFile).toString()
            !asset.exportedUri.isNullOrBlank() -> asset.exportedUri
            asset.localPath.startsWith("content://") ||
                asset.localPath.startsWith("file://") ||
                asset.localPath.startsWith("http") -> asset.localPath
            else -> Uri.fromFile(resolvedFile).toString()
        }
    }
    val displayTitle = remember(asset.id, asset.title, asset.localPath) {
        asset.title?.takeIf { it.isNotBlank() }
            ?: resolvedFile.name.takeIf { it.isNotBlank() }
            ?: "Saved Video"
    }
    var resolvedSubtitles by remember(asset.id, offlineSubtitles) {
        mutableStateOf(offlineSubtitles ?: emptyList())
    }
    LaunchedEffect(asset.id, offlineSubtitles) {
        if (offlineSubtitles != null) {
            resolvedSubtitles = offlineSubtitles
        } else {
            val manager = (context.applicationContext as? com.laterbox.app.LaterboxApplication)
                ?.container
                ?.subtitleDownloadManager
            resolvedSubtitles = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                (manager ?: com.laterbox.app.movies.data.download.SubtitleDownloadManager(context.applicationContext))
                    .getOfflineSubtitleTracks(asset.id)
            }
        }
    }
    var selectedSubtitle by remember(asset.id, resolvedSubtitles) {
        mutableStateOf(
            resolvedSubtitles.firstOrNull { it.languageCode.equals("en", ignoreCase = true) }
                ?: resolvedSubtitles.firstOrNull()
        )
    }
    val localSource = remember(asset.id, playbackUriString) {
        PlaybackSource(
            id = "local_${asset.id}",
            url = playbackUriString,
            format = asset.mimeType.substringAfterLast('/', "MP4").uppercase(Locale.US),
            qualityLabel = "Offline",
            qualityHeight = asset.height ?: 720,
            providerName = "Local",
            isAuthorised = false
        )
    }
    val localResolution = remember(asset.id, displayTitle, localSource, resolvedSubtitles) {
        PlaybackResolution.Available(
            title = displayTitle,
            sources = listOf(localSource),
            subtitles = resolvedSubtitles
        )
    }
    val appContainer = remember(context) {
        (context.applicationContext as? com.laterbox.app.LaterboxApplication)?.container
    }
    var savedPositionMs by rememberSaveable(asset.id) { mutableLongStateOf(0L) }
    var hasLoadedSavedProgress by remember(asset.id) { mutableStateOf(appContainer == null) }
    val movieRefParts = remember(asset.sourceRef) {
        com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.parseMediaParts(asset.sourceRef)
    }
    val progressKey = remember(asset.id, asset.sourceRef) {
        com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.forAsset(asset)
    }
    val playerScope = rememberCoroutineScope()

    LaunchedEffect(asset.id, progressKey) {
        if (appContainer == null) return@LaunchedEffect
        val progressDao = appContainer.database.downloadPlaybackProgressDao()
        val moviesRepo = appContainer.moviesRepository
        val loadedPos = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dlEntry = progressDao.getByKey(progressKey)
            val dlValidPos = if (dlEntry != null &&
                !(dlEntry.durationMs > 0L && dlEntry.positionMs.toFloat() / dlEntry.durationMs.toFloat() >= 0.96f)
            ) {
                dlEntry.positionMs
            } else {
                0L
            }
            val moviePos = if (movieRefParts != null) {
                runCatching {
                    moviesRepo.getSavedPositionMs(
                        providerId = movieRefParts.providerId,
                        titleId = movieRefParts.titleId,
                        seasonNumber = movieRefParts.seasonNumber,
                        episodeNumber = movieRefParts.episodeNumber
                    )
                }.getOrDefault(0L)
            } else {
                0L
            }
            maxOf(dlValidPos, moviePos)
        }
        if (savedPositionMs == 0L && loadedPos > 0L) {
            savedPositionMs = loadedPos
        }
        hasLoadedSavedProgress = true
    }

    var nextOfflineEpisode by remember(asset.id, movieRefParts) {
        mutableStateOf<Triple<Int, Int, String>?>(null)
    }
    LaunchedEffect(asset.id, movieRefParts, onSwitchLocalAsset) {
        if (onSwitchLocalAsset == null || appContainer == null) {
            nextOfflineEpisode = null
            return@LaunchedEffect
        }
        val currentSeason = movieRefParts?.seasonNumber ?: return@LaunchedEffect
        val currentEp = movieRefParts.episodeNumber ?: return@LaunchedEffect
        nextOfflineEpisode = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val allAssets = appContainer.mediaRepository.getAllAssets().first()
                allAssets.asSequence()
                    .filter { it.id != asset.id && it.mediaType == com.laterbox.app.media.domain.model.MediaType.VIDEO }
                    .mapNotNull { candidate ->
                        val parts = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.parseMediaParts(candidate.sourceRef)
                            ?: return@mapNotNull null
                        val s = parts.seasonNumber ?: return@mapNotNull null
                        val e = parts.episodeNumber ?: return@mapNotNull null
                        if (parts.providerId == movieRefParts.providerId && parts.titleId == movieRefParts.titleId) {
                            Triple(s, e, candidate.id)
                        } else null
                    }
                    .filter { (s, e, _) -> s > currentSeason || (s == currentSeason && e > currentEp) }
                    .sortedWith(compareBy<Triple<Int, Int, String>> { it.first }.thenBy { it.second })
                    .firstOrNull()
            }.getOrNull()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("movie_player_screen")
    ) {
        ActiveVideoPlayerContent(
            resolution = localResolution,
            selectedSource = localSource,
            selectedSubtitle = selectedSubtitle,
            startPositionMs = savedPositionMs,
            activeTitleId = movieRefParts?.titleId ?: asset.id,
            availableDubs = emptyList(),
            nextEpisodeTarget = nextOfflineEpisode?.let { it.first to it.second },
            nextEpisodePreview = null,
            relatedTitles = emptyList(),
            playbackPreferences = playbackPreferences,
            preferredAudioLanguage = null,
            isPlayingOffline = true,
            introWindow = null,
            recapWindow = null,
            seasonNumber = movieRefParts?.seasonNumber,
            episodeNumber = movieRefParts?.episodeNumber,
            isEnqueuingDownload = false,
            downloadStatusMessage = null,
            isLocalFile = true,
            sessionTarget = PlaybackSessionTarget.LocalVideo(asset.id),
            artworkUrl = com.laterbox.app.movies.playback.LaterboxPlaybackArtworkHelper.resolveLocalThumbnailUri(
                context = context,
                artworkUrl = asset.artworkUrl,
                thumbnailPath = asset.thumbnailPath,
            ),
            onBackClick = onBackClick,
            onTryEnterPipOnBack = onTryEnterPipOnBack,
            onSelectSource = { _, _ -> },
            onSelectSubtitle = { track, posMs ->
                savedPositionMs = posMs.coerceAtLeast(0L)
                selectedSubtitle = track
            },
            onSelectAudioDub = { _, _ -> },
            onSelectInStreamAudio = { _, _ -> },
            onNextEpisode = {
                nextOfflineEpisode?.let { (_, _, nextId) ->
                    onSwitchLocalAsset?.invoke(nextId)
                }
            },
            onSaveProgressForEpisode = { pos, dur, _ ->
                if (hasLoadedSavedProgress && (pos > 0L || dur > 0L)) {
                    val cleanPos = pos.coerceAtLeast(0L)
                    val cleanDur = dur.coerceAtLeast(0L)
                    if (cleanPos > 0L) {
                        savedPositionMs = cleanPos
                    }
                    val progressDao = appContainer?.database?.downloadPlaybackProgressDao()
                    val moviesRepo = appContainer?.moviesRepository
                    playerScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        progressDao?.upsert(
                            com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressEntity(
                                progressKey = progressKey,
                                assetId = asset.id,
                                sourceRef = asset.sourceRef,
                                positionMs = cleanPos,
                                durationMs = cleanDur,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        if (movieRefParts != null && moviesRepo != null && cleanPos > 0L) {
                            val cleanFallbackTitle = displayTitle
                                .replace(Regex("\\s*·\\s*S\\d+\\s*·\\s*E\\d+(?:\\s*\\([^)]+\\))?$", RegexOption.IGNORE_CASE), "")
                                .replace(Regex("\\s*\\((?:360p|480p|720p|1080p|2160p|4K|HD|SD|CAM)\\)$", RegexOption.IGNORE_CASE), "")
                                .trim()
                                .ifBlank { displayTitle }
                            val summary = moviesRepo.getCachedSummary(movieRefParts.providerId, movieRefParts.titleId)
                                ?: MovieTitleSummary(
                                    id = movieRefParts.titleId,
                                    providerId = movieRefParts.providerId,
                                    kind = if (movieRefParts.seasonNumber != null || movieRefParts.episodeNumber != null) {
                                        MediaKind.TV_SERIES
                                    } else {
                                        MediaKind.MOVIE
                                    },
                                    title = cleanFallbackTitle,
                                    posterUrl = asset.artworkUrl,
                                    sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                                    isPlayableHint = true
                                )
                            runCatching {
                                moviesRepo.saveWatchProgress(
                                    item = summary,
                                    positionMs = cleanPos,
                                    durationMs = cleanDur,
                                    seasonNumber = movieRefParts.seasonNumber,
                                    episodeNumber = movieRefParts.episodeNumber,
                                    episodeLabel = if (movieRefParts.seasonNumber != null && movieRefParts.episodeNumber != null) {
                                        "S${movieRefParts.seasonNumber} · E${movieRefParts.episodeNumber}"
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                    }
                }
            },
                onOpenExternalUrl = {},
                onDownloadSource = {},
                onDismissDownloadStatus = {},
                onSubtitleStyleChange = onSubtitleStyleChange,
                onToggleAmbientMode = { enabled ->
                    if (onToggleAmbientMode != null) {
                        onToggleAmbientMode(enabled)
                    } else {
                        appContainer?.userPreferencesRepository?.let { repo ->
                            playerScope.launch { repo.setMoviesAmbientModeEnabled(enabled) }
                        }
                    }
                },
                onOpenRelatedTitle = { _, _ -> }
        )
    }
}

private data class PlayerAudioTrackOption(
    val group: TrackGroup,
    val trackIndex: Int,
    val label: String,
    val languageCode: String?,
    val isSelected: Boolean
)

@OptIn(UnstableApi::class)
@Composable
private fun ActiveVideoPlayerContent(
    resolution: PlaybackResolution.Available,
    selectedSource: PlaybackSource,
    selectedSubtitle: SubtitleTrack?,
    startPositionMs: Long,
    activeTitleId: String,
    availableDubs: List<AudioDubInfo>,
    nextEpisodeTarget: Pair<Int, Int>?,
    nextEpisodePreview: NextEpisodePreview?,
    isTransitioningNextEpisode: Boolean = false,
    relatedTitles: List<MovieTitleSummary>,
    playbackPreferences: PlayerPlaybackPreferences,
    preferredAudioLanguage: String?,
    isPlayingOffline: Boolean,
    introWindow: PlaybackMarkerWindow?,
    recapWindow: PlaybackMarkerWindow?,
    segmentMarkers: com.laterbox.app.intelligence.model.TitleSegmentMarkers? = null,
    seasonNumber: Int?,
    episodeNumber: Int?,
    isEnqueuingDownload: Boolean,
    downloadStatusMessage: String?,
    isLocalFile: Boolean = false,
    remoteSources: List<PlaybackSource> = emptyList(),
    remoteOptionsLoading: Boolean = false,
    remoteOptionsError: String? = null,
    remoteSubtitles: List<SubtitleTrack> = emptyList(),
    downloadingSubtitleUrls: Set<String> = emptySet(),
    failedSubtitleCount: Int = 0,
    isRetryingSubtitles: Boolean = false,
    sessionTarget: PlaybackSessionTarget? = null,
    artworkUrl: String? = null,
    simulatePlaybackEndedForTest: Boolean = false,
    onBackClick: () -> Unit,
    onRetry: () -> Unit = {},
    onTryEnterPipOnBack: () -> Boolean = { false },
    onSelectSource: (PlaybackSource, Long) -> Unit,
    onPlaybackSourceFailed: (String, Long, Int?) -> Boolean = { _, _, _ -> false },
    onPlaybackSourceFailedDetailed: ((String, Long, PlaybackHttpFailureInfo?) -> Boolean)? = null,
    onSelectSubtitle: (SubtitleTrack?, Long) -> Unit,
    onDownloadSubtitleTrack: (SubtitleTrack, Long) -> Unit = { _, _ -> },
    onRetryFailedSubtitles: () -> Unit = {},
    onSelectAudioDub: (AudioDubInfo, Long) -> Unit,
    onSelectInStreamAudio: (String?, String?) -> Unit,
    onNextEpisode: () -> Unit,
    onSaveProgressForEpisode: (Long, Long, String) -> Unit,
    onSaveProgressWithState: ((Long, Long, String, Boolean, Boolean) -> Unit)? = null,
    onFetchSegmentsIfNeeded: (Long) -> Unit = {},
    onLogPlaybackMilestone: ((com.laterbox.app.intelligence.model.ExperienceSignalType, Long, Long) -> Unit)? = null,
    onLogSegmentSkipped: ((String, Long, Long, Boolean) -> Unit)? = null,
    onOpenExternalUrl: (String) -> Unit,
    onDownloadSource: (PlaybackSource) -> Unit,
    onDismissDownloadStatus: () -> Unit,
    onSubtitleStyleChange: (SubtitleStyleConfig) -> Unit,
    onToggleAmbientMode: (Boolean) -> Unit = {},
    playbackReaction: com.laterbox.app.data.local.entity.TitleReaction? = null,
    showQuickEngagementActions: Boolean = false,
    onTogglePlaybackReaction: ((com.laterbox.app.data.local.entity.TitleReaction, Long, Long) -> Unit)? = null,
    onShareClick: (() -> Unit)? = null,
    onOpenRelatedTitle: (String, String) -> Unit,
    introSkipEnabled: Boolean = true,
    introDbEnabled: Boolean = true,
    skipDbEnabled: Boolean = true
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val activity = remember(context) { context.findActivity() }
    val isInPip = LocalIsInPictureInPictureMode.current
    val viewConfiguration = LocalViewConfiguration.current
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    var showControls by remember { mutableStateOf(true) }
    var isLocked by rememberSaveable { mutableStateOf(false) }
    var forcedLandscape by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val effectiveIsLandscape = forcedLandscape ?: isLandscape
    var selectedSpeed by rememberSaveable { mutableFloatStateOf(1.0f) }
    var isHolding2x by remember { mutableStateOf(false) }
    var ignoreNextTap by remember { mutableStateOf(false) }
    var resizeMode by rememberSaveable { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var ambientModeEnabled by remember(playbackPreferences.ambientModeEnabled) {
        mutableStateOf(playbackPreferences.ambientModeEnabled)
    }

    val playbackEpisodeKey = "${activeTitleId}:${seasonNumber ?: 0}:${episodeNumber ?: 0}"

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    val clockState = remember(playbackEpisodeKey) {
        PlayerClockState(initialPositionMs = startPositionMs.coerceAtLeast(0L))
    }
    val tapTracker = remember(playbackEpisodeKey) { PlayerTapGestureTracker() }
    var isSeeking by remember { mutableStateOf(false) }
    var seekFeedbackText by remember { mutableStateOf<String?>(null) }

    var inStreamAudioTracks by remember { mutableStateOf<List<PlayerAudioTrackOption>>(emptyList()) }
    var hasManualAudioOverride by remember { mutableStateOf(false) }
    var hasAppliedPreferredAudio by remember(activeTitleId, seasonNumber, episodeNumber, selectedSource.id) {
        mutableStateOf(false)
    }

    var activeMoreSubmenu by remember { mutableStateOf<com.laterbox.app.movies.ui.player.PlayerMoreSubmenu?>(null) }
    var topControlBarBottomPx by remember { mutableIntStateOf(0) }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var aspectFeedbackText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(aspectFeedbackText) {
        if (aspectFeedbackText != null) {
            delay(1_100L)
            aspectFeedbackText = null
        }
    }
    var playerErrorText by remember { mutableStateOf<String?>(null) }

    val latestSaveEpisodeProgress by rememberUpdatedState(onSaveProgressForEpisode)
    val latestSaveProgressWithState by rememberUpdatedState(onSaveProgressWithState)
    val latestSelectedSpeed by rememberUpdatedState(selectedSpeed)
    val latestIsLocked by rememberUpdatedState(isLocked)
    val latestShowControls by rememberUpdatedState(showControls)
    val latestStartPositionMs by rememberUpdatedState(startPositionMs)
    val latestOnNextEpisode by rememberUpdatedState(onNextEpisode)
    val latestSelectedSourceUrl by rememberUpdatedState(selectedSource.url)
    val latestOnPlaybackSourceFailed by rememberUpdatedState(onPlaybackSourceFailed)
    val latestOnPlaybackSourceFailedDetailed by rememberUpdatedState(onPlaybackSourceFailedDetailed)

    val brightnessHelper = remember(activity) { PlayerBrightnessHelper(activity) }
    var brightnessFraction by remember { mutableFloatStateOf(brightnessHelper.currentNormalizedBrightness) }
    var showBrightnessHud by remember { mutableStateOf(false) }
    var isBrightnessDragging by remember { mutableStateOf(false) }

    val audioBoostController = remember(context) { PlayerAudioBoostController(context) }
    var currentVolumePercent by remember { mutableIntStateOf(audioBoostController.currentVolumePercent) }
    var volumeFloatPercent by remember { mutableFloatStateOf(audioBoostController.currentVolumePercent.toFloat()) }
    var showVolumeHud by remember { mutableStateOf(false) }
    var isVolumeDragging by remember { mutableStateOf(false) }

    val baseSensitivityTier = remember(playbackPreferences.swipeSeekSensitivity) {
        SeekSensitivityTier.fromPreference(playbackPreferences.swipeSeekSensitivity)
    }
    var isHorizontalScrubbing by remember { mutableStateOf(false) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }
    var scrubDeltaMs by remember { mutableLongStateOf(0L) }
    var scrubSensitivityTier by remember(baseSensitivityTier) { mutableStateOf(baseSensitivityTier) }

    var localSubtitleStyle by remember(playbackPreferences.subtitleStyle) {
        mutableStateOf(playbackPreferences.subtitleStyle)
    }
    var showSubtitleStyleDialog by remember { mutableStateOf(false) }

    var isPlaybackEnded by remember(playbackEpisodeKey, simulatePlaybackEndedForTest) {
        mutableStateOf(simulatePlaybackEndedForTest)
    }
    var nextEpisodeCancelled by remember(playbackEpisodeKey) { mutableStateOf(false) }
    var endCardDismissed by remember(playbackEpisodeKey) { mutableStateOf(false) }
    var countdownStarted by remember(playbackEpisodeKey) { mutableStateOf(false) }
    var countdownSecondsLeft by remember(playbackEpisodeKey, playbackPreferences.autoplayCountdownSeconds) {
        mutableIntStateOf(playbackPreferences.autoplayCountdownSeconds)
    }
    var lastLoadedEpisodeKey by remember { mutableStateOf<String?>(null) }

    val isAdaptiveSource = remember(selectedSource.id, selectedSource.format, selectedSource.url) {
        selectedSource.format.equals("DASH", ignoreCase = true) ||
            selectedSource.format.equals("HLS", ignoreCase = true) ||
            selectedSource.url.contains(".mpd", ignoreCase = true) ||
            selectedSource.url.contains(".m3u8", ignoreCase = true)
    }

    val appContext = remember(context) { context.applicationContext }
    var attachedPlayerView by remember { mutableStateOf<PlayerView?>(null) }

    val exoPlayer = remember(appContext) {
        LaterboxPlaybackBridge.obtainOrCreateSharedVideoPlayer(
            context = appContext,
            doubleTapSeekSeconds = playbackPreferences.doubleTapSeekSeconds
        )
    }

    DisposableEffect(selectedSource.url, isLocalFile) {
        if (!isLocalFile) {
            MoviesMediaCache.markStreamActive(selectedSource.url)
        }
        onDispose {
            if (!isLocalFile) {
                MoviesMediaCache.markStreamInactive(selectedSource.url)
            }
        }
    }

    val hasBlockingModal = showMoreMenu || activeMoreSubmenu != null || showDownloadDialog || showSubtitleStyleDialog

    val exitToMiniPlayerOrClose: () -> Unit = {
        val pos = runCatching { exoPlayer.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
        val dur = runCatching { exoPlayer.duration.coerceAtLeast(0L) }.getOrDefault(0L)
        latestSaveEpisodeProgress(pos, dur, playbackEpisodeKey)
        LaterboxPlaybackBridge.hasPipBlockingModal = hasBlockingModal
        LaterboxPlaybackBridge.isPlayerLocked = isLocked
        val backAction = LaterboxPlaybackBridge.resolveBackTransition(
            context = appContext,
            isAlreadyInPip = isInPip,
            isFinishing = activity?.isFinishing == true,
            hasError = playerErrorText != null
        )
        if (backAction == PlayerBackAction.ENTER_NATIVE_PIP && onTryEnterPipOnBack()) {
            // Stay alive in native Picture-in-Picture while playback continues.
            showControls = false
        } else {
            forcedLandscape = null
            attachedPlayerView?.player = null
            val keptMiniPlayer = if (backAction == PlayerBackAction.ENTER_MINI_PLAYER && sessionTarget != null) {
                LaterboxPlaybackBridge.enterMiniPlayer(appContext)
            } else {
                false
            }
            if (!keptMiniPlayer) {
                LaterboxPlaybackBridge.stopAndDetach(appContext)
            }
            onBackClick()
        }
    }

    LaunchedEffect(
        activity,
        isPlaying,
        playbackPreferences.doubleTapSeekSeconds,
        isInPip,
        hasBlockingModal,
        isLocked,
        playerErrorText,
        exoPlayer
    ) {
        LaterboxPlaybackBridge.updateDoubleTapSeekSeconds(playbackPreferences.doubleTapSeekSeconds)
        LaterboxPlaybackBridge.hasPipBlockingModal = hasBlockingModal
        LaterboxPlaybackBridge.isPlayerLocked = isLocked
        val isDedicatedPlayerActivity = activity != null &&
            activity.javaClass.name != "com.laterbox.app.MainActivity"
        if (isDedicatedPlayerActivity) {
            val videoSize = runCatching { exoPlayer.videoSize }.getOrNull()
            val aspectRatio = if (videoSize != null && videoSize.width > 0 && videoSize.height > 0) {
                Rational(videoSize.width, videoSize.height)
            } else {
                Rational(16, 9)
            }
            val activeNow = LaterboxPipSpec.isIntendedActivePlayback(
                isPlaying = isPlaying,
                playWhenReady = runCatching { exoPlayer.playWhenReady }.getOrDefault(isPlaying),
                playbackState = runCatching { exoPlayer.playbackState }.getOrDefault(androidx.media3.common.Player.STATE_IDLE),
                hasError = playerErrorText != null
            )
            val shouldAutoEnter = LaterboxPipSpec.shouldEnterPipOnUserLeaveHint(
                isPlaying = activeNow,
                isPipSupported = LaterboxPipController.isPipSupportedAndAllowed(appContext),
                isAlreadyInPip = isInPip,
                hasModalOrOverlayOpen = hasBlockingModal,
                isLocked = isLocked,
                isFinishing = activity?.isFinishing == true
            )
            LaterboxPipController.updatePictureInPictureParams(
                activity = activity,
                isPlaying = isPlaying,
                doubleTapSeekSeconds = playbackPreferences.doubleTapSeekSeconds,
                aspectRatio = aspectRatio,
                autoEnterEnabled = shouldAutoEnter
            )
        }
        if (isInPip) {
            showControls = false
        }
    }

    // Hide/disable text tracks during system PiP while preserving user's selectedSubtitle preference
    LaunchedEffect(exoPlayer, isInPip, selectedSubtitle?.id) {
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, isInPip || selectedSubtitle == null)
            .build()
    }

    BackHandler(enabled = isLocked) {
        showControls = true
    }

    BackHandler(enabled = !isLocked) {
        when {
            activeMoreSubmenu != null -> activeMoreSubmenu = null
            showMoreMenu -> showMoreMenu = false
            showDownloadDialog -> showDownloadDialog = false
            showSubtitleStyleDialog -> showSubtitleStyleDialog = false
            else -> exitToMiniPlayerOrClose()
        }
    }

    LaunchedEffect(effectiveIsLandscape, isLocked) {
        showMoreMenu = false
        activeMoreSubmenu = null
        if (isLocked) {
            isHolding2x = false
            ignoreNextTap = false
        }
    }

    DisposableEffect(brightnessHelper) {
        onDispose {
            brightnessHelper.restoreOriginalBrightness()
        }
    }

    // Genuine full-screen mode by default + manual orientation toggle handling
    LaunchedEffect(forcedLandscape, effectiveIsLandscape, activity, isInPip) {
        val act = activity ?: return@LaunchedEffect
        if (isInPip) return@LaunchedEffect
        val window = act.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())

        act.requestedOrientation = when {
            forcedLandscape == true -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            forcedLandscape == false -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    DisposableEffect(activity) {
        onDispose {
            activity?.let { act ->
                if (!act.isChangingConfigurations) {
                    act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    LaunchedEffect(exoPlayer, playbackEpisodeKey, selectedSource.id, selectedSource.url, selectedSource.headers, isAdaptiveSource, selectedSubtitle?.id) {
        val isEpisodeTransition = lastLoadedEpisodeKey != playbackEpisodeKey
        lastLoadedEpisodeKey = playbackEpisodeKey
        playerErrorText = null
        LaterboxPlaybackBridge.setTargetMetadata(
            target = sessionTarget,
            episodeKey = playbackEpisodeKey,
            artworkUrl = artworkUrl,
            onSaveProgress = { pos, dur -> latestSaveEpisodeProgress(pos, dur, playbackEpisodeKey) }
        )
        LaterboxPlaybackBridge.exitMiniPlayerToFullscreen()

        if (LaterboxPlaybackBridge.isAlreadyPreparedFor(playbackEpisodeKey, selectedSource.url, selectedSubtitle?.id)) {
            isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING
            isPlaying = exoPlayer.isPlaying
            isPlaybackEnded = exoPlayer.playbackState == Player.STATE_ENDED
            clockState.durationMs = exoPlayer.duration.coerceAtLeast(0L)
            clockState.positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            inStreamAudioTracks = extractAudioTracks(exoPlayer.currentTracks)
            LaterboxPlaybackBridge.updateMetadata(
                title = resolution.title,
                subtitle = resolution.subtitleHeading,
                artworkUrl = artworkUrl
            )
            return@LaunchedEffect
        }

        isBuffering = true
        isPlaybackEnded = false
        hasManualAudioOverride = false
        try {
            val metadata = com.laterbox.app.movies.playback.LaterboxPlaybackArtworkHelper.buildPlaybackMediaMetadata(
                title = resolution.title,
                subtitle = resolution.subtitleHeading,
                artworkUrl = artworkUrl,
            )
            val itemBuilder = MediaItem.Builder()
                .setUri(Uri.parse(selectedSource.url))
                .setMediaMetadata(metadata)

            val streamMimeType = when {
                selectedSource.format.equals("DASH", ignoreCase = true) ||
                    selectedSource.url.contains(".mpd", ignoreCase = true) -> MimeTypes.APPLICATION_MPD
                selectedSource.format.equals("HLS", ignoreCase = true) ||
                    selectedSource.url.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
                else -> null
            }
            if (streamMimeType != null) {
                itemBuilder.setMimeType(streamMimeType)
            }

            if (selectedSubtitle != null) {
                val mimeType = if (selectedSubtitle.format.equals("vtt", ignoreCase = true)) {
                    MimeTypes.TEXT_VTT
                } else {
                    MimeTypes.APPLICATION_SUBRIP
                }
                val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.parse(selectedSubtitle.url))
                    .setMimeType(mimeType)
                    .setLanguage(selectedSubtitle.languageCode)
                    .setLabel(selectedSubtitle.label)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
                itemBuilder.setSubtitleConfigurations(listOf(subConfig))
            }

            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, isInPip || selectedSubtitle == null)
                .build()

            val mediaItem = itemBuilder.build()
            if (isLocalFile) {
                exoPlayer.setMediaItem(mediaItem)
            } else {
                val mediaSource = MoviesMediaCache
                    .createMediaSourceFactory(
                        context = appContext,
                        headers = selectedSource.headers,
                        useDiskCache = !isAdaptiveSource
                    )
                    .createMediaSource(mediaItem)
                exoPlayer.setMediaSource(mediaSource)
            }
            val resumeAtMs = if (isEpisodeTransition) {
                latestStartPositionMs.coerceAtLeast(0L)
            } else {
                maxOf(latestStartPositionMs, clockState.positionMs).coerceAtLeast(0L)
            }
            clockState.positionMs = resumeAtMs
            if (isEpisodeTransition) {
                clockState.durationMs = 0L
            }
            if (resumeAtMs > 0L) {
                exoPlayer.seekTo(resumeAtMs)
            }
            exoPlayer.setPlaybackSpeed(latestSelectedSpeed)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            LaterboxPlaybackBridge.markPreparedSource(
                episodeKey = playbackEpisodeKey,
                sourceUrl = selectedSource.url,
                subtitleId = selectedSubtitle?.id
            )
            LaterboxPlaybackBridge.updateMetadata(
                title = resolution.title,
                subtitle = resolution.subtitleHeading,
                artworkUrl = artworkUrl
            )
        } catch (err: kotlinx.coroutines.CancellationException) {
            throw err
        } catch (err: Throwable) {
            Log.e("MoviePlayerScreen", "Failed preparing stream playback", err)
            isBuffering = false
            playerErrorText = err.message?.takeIf { it.isNotBlank() }
                ?: "Unable to prepare playback stream."
        }
    }

    LaunchedEffect(exoPlayer, playbackEpisodeKey, startPositionMs) {
        if (startPositionMs > 0L && exoPlayer.currentPosition < 2_000L && clockState.positionMs < startPositionMs) {
            exoPlayer.seekTo(startPositionMs)
            clockState.positionMs = startPositionMs
        }
    }

    val latestSegmentMarkers by rememberUpdatedState(segmentMarkers)
    val latestPlaybackPreferences by rememberUpdatedState(playbackPreferences)
    val latestIntroSkipEnabled by rememberUpdatedState(introSkipEnabled)
    val latestIntroDbEnabled by rememberUpdatedState(introDbEnabled)
    val latestSkipDbEnabled by rememberUpdatedState(skipDbEnabled)
    val latestOnFetchSegmentsIfNeeded by rememberUpdatedState(onFetchSegmentsIfNeeded)
    val latestOnLogSegmentSkipped by rememberUpdatedState(onLogSegmentSkipped)
    val autoSkippedSegmentKeys = remember(playbackEpisodeKey) { mutableSetOf<String>() }

    LaunchedEffect(playbackEpisodeKey, activeTitleId) {
        if (!isLocalFile) {
            onFetchSegmentsIfNeeded(0L)
        }
    }

    DisposableEffect(exoPlayer, audioBoostController, playbackEpisodeKey) {
        val snapshotEpisodeKey = playbackEpisodeKey
        val prepareStartedMs = System.currentTimeMillis()
        var hasSavedEpisodeStart = false
        var hasTrackedFirstFrame = false
        val analyticsTracker = (appContext.applicationContext as? com.laterbox.app.LaterboxApplication)
            ?.container
            ?.analyticsTracker
        audioBoostController.bindToPlayer(exoPlayer)
        val listener = object : Player.Listener {
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                val resolvedDur = exoPlayer.duration.coerceAtLeast(0L)
                if (!isLocalFile && resolvedDur > 0L) {
                    latestOnFetchSegmentsIfNeeded(resolvedDur)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                isPlaybackEnded = playbackState == Player.STATE_ENDED
                if (playbackState == Player.STATE_READY) {
                    val readyDur = exoPlayer.duration.coerceAtLeast(0L)
                    if (!isLocalFile) {
                        latestOnFetchSegmentsIfNeeded(readyDur)
                    }
                    if (!hasTrackedFirstFrame) {
                        hasTrackedFirstFrame = true
                        val elapsedMs = (System.currentTimeMillis() - prepareStartedMs)
                            .coerceIn(0L, 600_000L)
                            .toInt()
                        analyticsTracker?.trackPerformanceMetric(
                            metricName = "player_first_frame_ms",
                            metricValueMs = elapsedMs,
                            screenId = "player",
                        )
                    }
                    if (!hasSavedEpisodeStart) {
                        if (readyDur > 0L) {
                            hasSavedEpisodeStart = true
                            latestSaveEpisodeProgress(
                                exoPlayer.currentPosition.coerceAtLeast(0L),
                                readyDur,
                                snapshotEpisodeKey
                            )
                        }
                    }
                }
                if (playbackState == Player.STATE_ENDED) {
                    audioBoostController.resetBoost(exoPlayer)
                    currentVolumePercent = audioBoostController.currentVolumePercent
                    volumeFloatPercent = currentVolumePercent.toFloat()
                    val posNow = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val durNow = exoPlayer.duration.coerceAtLeast(0L)
                    val saveWithState = onSaveProgressWithState
                    if (saveWithState != null) {
                        saveWithState(posNow, durNow, snapshotEpisodeKey, true, true)
                    } else {
                        latestSaveEpisodeProgress(posNow, durNow, snapshotEpisodeKey)
                    }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                inStreamAudioTracks = extractAudioTracks(tracks)
            }

            override fun onPlayerError(error: PlaybackException) {
                val failedPosMs = exoPlayer.currentPosition
                    .takeIf { it > 0L }
                    ?: clockState.positionMs.coerceAtLeast(0L)
                val httpInfo = extractHttpFailureInfo(error)
                val httpCode = httpInfo?.statusCode ?: extractHttpResponseCode(error)
                if (httpInfo != null) {
                    Log.w(
                        "MoviePlayerScreen",
                        "Media CDN playback error status=${httpInfo.statusCode} host=${httpInfo.failingHost ?: "unknown"} retryAfter=${httpInfo.retryAfterSeconds ?: "none"}"
                    )
                }
                val switched = if (!isLocalFile) {
                    latestOnPlaybackSourceFailedDetailed?.invoke(
                        latestSelectedSourceUrl,
                        failedPosMs,
                        httpInfo
                    ) ?: latestOnPlaybackSourceFailed(latestSelectedSourceUrl, failedPosMs, httpCode)
                } else {
                    false
                }
                if (switched) {
                    isBuffering = true
                    playerErrorText = null
                    return
                }
                isBuffering = false
                playerErrorText = formatPlayerErrorMessage(error)
                analyticsTracker?.trackErrorObserved(
                    errorCategory = "playback_error",
                    screenId = "player",
                )
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                val posNow = exoPlayer.currentPosition.coerceAtLeast(0L)
                val durNow = exoPlayer.duration.coerceAtLeast(0L)
                if (durNow > 0L) {
                    onLogPlaybackMilestone?.invoke(
                        if (playing) com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_RESUMED
                        else com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_PAUSED,
                        posNow,
                        durNow
                    )
                }
            }
        }
        val capturedSessionGeneration = LaterboxPlaybackBridge.activeSessionGeneration
        exoPlayer.addListener(listener)
        LaterboxPlaybackBridge.attachPlayer(
            context = appContext,
            player = exoPlayer,
            title = resolution.title,
            subtitle = resolution.subtitleHeading
        )
        onDispose {
            val pos = runCatching { exoPlayer.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
            val dur = runCatching { exoPlayer.duration.coerceAtLeast(0L) }.getOrDefault(0L)
            if (pos > 0L) {
                clockState.positionMs = pos
            }
            latestSaveEpisodeProgress(pos, dur, snapshotEpisodeKey)
            audioBoostController.release()
            exoPlayer.removeListener(listener)
            // Detach PlayerView before conditionally releasing ExoPlayer.
            // Keep shared player alive if retained for Mini-Player OR superseded by an in-place
            // media replacement (e.g. PiP Title A -> Title B).
            attachedPlayerView?.player = null
            attachedPlayerView = null
            val isStillSessionOwner = LaterboxPlaybackBridge.activeSessionGeneration == capturedSessionGeneration
            if (!LaterboxPlaybackBridge.isRetainedForMiniPlayer && isStillSessionOwner) {
                LaterboxPlaybackBridge.releasePlayer(appContext, exoPlayer)
            }
        }
    }

    LaunchedEffect(inStreamAudioTracks, preferredAudioLanguage, hasManualAudioOverride, hasAppliedPreferredAudio) {
        val pref = preferredAudioLanguage?.trim().takeIf { !it.isNullOrEmpty() } ?: return@LaunchedEffect
        if (hasAppliedPreferredAudio || hasManualAudioOverride || inStreamAudioTracks.size <= 1) return@LaunchedEffect
        val match = inStreamAudioTracks.firstOrNull { opt ->
            opt.languageCode?.equals(pref, ignoreCase = true) == true ||
                opt.label.contains(pref, ignoreCase = true)
        }
        hasAppliedPreferredAudio = true
        if (match != null && !match.isSelected) {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .addOverride(TrackSelectionOverride(match.group, match.trackIndex))
                .build()
        }
    }

    val latestIsInPip by rememberUpdatedState(isInPip)
    // Periodic progress tracker & playback position updater (writes only to isolated clockState)
    LaunchedEffect(exoPlayer, playbackEpisodeKey, clockState) {
        val snapshotEpisodeKey = playbackEpisodeKey
        var tick = 0
        while (true) {
            val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            val stateNow = exoPlayer.playbackState
            isBuffering = stateNow == Player.STATE_BUFFERING
            isPlaying = exoPlayer.isPlaying
            isPlaybackEnded = stateNow == Player.STATE_ENDED
            clockState.durationMs = dur
            if (!isLocalFile && dur > 0L) {
                latestOnFetchSegmentsIfNeeded(dur)
            }
            if (!isSeeking && !isHorizontalScrubbing) {
                clockState.positionMs = cur
            }
            tick++
            if (tick % 12 == 0 && exoPlayer.isPlaying) {
                latestSaveEpisodeProgress(cur, dur, snapshotEpisodeKey)
            }
            delay(400L)
        }
    }

    // Auto-hide controls after 3.5s during active non-buffering playback
    LaunchedEffect(
        showControls,
        isPlaying,
        isBuffering,
        isLocked,
        activeMoreSubmenu,
        showSubtitleStyleDialog,
        showDownloadDialog,
        showMoreMenu,
        isSeeking,
        isHorizontalScrubbing,
        playerErrorText,
        ambientModeEnabled,
        playbackReaction
    ) {
        if (showControls && isPlaying && !isBuffering && !isLocked && playerErrorText == null &&
            activeMoreSubmenu == null && !showSubtitleStyleDialog &&
            !showDownloadDialog && !showMoreMenu && !isSeeking && !isHorizontalScrubbing
        ) {
            delay(3_500L)
            showControls = false
        }
    }

    // Auto-clear brief double-tap seek indicator
    LaunchedEffect(seekFeedbackText) {
        if (seekFeedbackText != null) {
            delay(750L)
            seekFeedbackText = null
        }
    }

    LaunchedEffect(showBrightnessHud, brightnessFraction, isBrightnessDragging) {
        if (showBrightnessHud && !isBrightnessDragging) {
            delay(1_200L)
            showBrightnessHud = false
        }
    }

    LaunchedEffect(showVolumeHud, currentVolumePercent, isVolumeDragging) {
        if (showVolumeHud && !isVolumeDragging) {
            delay(1_400L)
            showVolumeHud = false
        }
    }

    val effectivePlaybackEnded = isPlaybackEnded || simulatePlaybackEndedForTest
    val hasNextEpisode = !isLocalFile && (nextEpisodePreview != null || nextEpisodeTarget != null)
    val shouldTriggerAutoplayOverlay by remember(
        clockState,
        isLocalFile,
        hasNextEpisode,
        nextEpisodeCancelled,
        playerErrorText,
        effectivePlaybackEnded,
        segmentMarkers
    ) {
        derivedStateOf {
            com.laterbox.app.movies.domain.engine.SmartAutoplayController.shouldTriggerNextEpisodeOverlay(
                isLocalFile = isLocalFile,
                hasNextEpisode = hasNextEpisode,
                nextEpisodeCancelled = nextEpisodeCancelled,
                hasError = playerErrorText != null,
                positionMs = clockState.positionMs,
                durationMs = clockState.durationMs,
                isPlaybackEnded = effectivePlaybackEnded,
                segmentMarkers = segmentMarkers
            )
        }
    }
    val showNextEpisodeCard = shouldTriggerAutoplayOverlay
    val showMovieEndCard = !isLocalFile && !hasNextEpisode && effectivePlaybackEnded && !endCardDismissed && playerErrorText == null
    var hasTriggeredNextEpisode by remember(playbackEpisodeKey) { mutableStateOf(false) }

    LaunchedEffect(
        showNextEpisodeCard,
        nextEpisodeCancelled,
        playbackPreferences.autoplayNextEpisode,
        playbackPreferences.autoplayCountdownSeconds,
        playbackEpisodeKey
    ) {
        val snapshotEpisodeKey = playbackEpisodeKey
        if (showNextEpisodeCard &&
            playbackPreferences.autoplayNextEpisode &&
            !nextEpisodeCancelled &&
            !countdownStarted &&
            !hasTriggeredNextEpisode
        ) {
            countdownStarted = true
            var remaining = playbackPreferences.autoplayCountdownSeconds.coerceIn(3, 30)
            countdownSecondsLeft = remaining
            while (remaining > 0 && !nextEpisodeCancelled && !hasTriggeredNextEpisode) {
                delay(1_000L)
                val canTick = com.laterbox.app.movies.domain.engine.SmartAutoplayController.shouldTickCountdown(
                    showNextEpisodeCard = showNextEpisodeCard,
                    autoplayNextEpisode = playbackPreferences.autoplayNextEpisode,
                    nextEpisodeCancelled = nextEpisodeCancelled,
                    isInPip = isInPip,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    isPlaybackEnded = effectivePlaybackEnded
                )
                if (canTick) {
                    remaining--
                    countdownSecondsLeft = remaining
                }
            }
            if (!nextEpisodeCancelled && remaining <= 0 && !hasTriggeredNextEpisode) {
                hasTriggeredNextEpisode = true
                val posNow = exoPlayer.currentPosition.coerceAtLeast(0L)
                val durNow = exoPlayer.duration.coerceAtLeast(0L)
                val saveWithState = onSaveProgressWithState
                if (saveWithState != null) {
                    saveWithState(posNow, durNow, snapshotEpisodeKey, true, true)
                } else {
                    latestSaveEpisodeProgress(posNow, durNow, snapshotEpisodeKey)
                }
                latestOnNextEpisode()
            }
        }
    }

    val seekJumpMs = (playbackPreferences.doubleTapSeekSeconds.coerceIn(5, 60) * 1000L)
    val seekJumpSeconds = playbackPreferences.doubleTapSeekSeconds.coerceIn(5, 60)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .playerDragGestures(
                enabled = !isLocked && playerErrorText == null,
                swipeToSeekEnabled = playbackPreferences.swipeToSeekEnabled,
                brightnessGestureEnabled = playbackPreferences.brightnessGestureEnabled,
                volumeGestureEnabled = playbackPreferences.volumeGestureEnabled,
                baseSensitivity = baseSensitivityTier,
                currentPositionProvider = { exoPlayer.currentPosition.coerceAtLeast(0L) },
                durationProvider = { exoPlayer.duration.coerceAtLeast(0L) },
                onHorizontalScrubStart = { startPos ->
                    isHorizontalScrubbing = true
                    scrubTargetMs = startPos
                    scrubDeltaMs = 0L
                    scrubSensitivityTier = baseSensitivityTier
                },
                onHorizontalScrubUpdate = { targetMs, deltaMs, sensitivity ->
                    scrubTargetMs = targetMs
                    scrubDeltaMs = deltaMs
                    scrubSensitivityTier = sensitivity
                },
                onHorizontalScrubEnd = { finalTargetMs ->
                    exoPlayer.seekTo(finalTargetMs)
                    clockState.positionMs = finalTargetMs
                    isHorizontalScrubbing = false
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                    val withState = latestSaveProgressWithState
                    if (withState != null) {
                        withState(finalTargetMs, dur, playbackEpisodeKey, false, false)
                    } else {
                        latestSaveEpisodeProgress(finalTargetMs, dur, playbackEpisodeKey)
                    }
                },
                onHorizontalScrubCancel = {
                    isHorizontalScrubbing = false
                },
                onBrightnessDelta = { deltaFraction ->
                    isBrightnessDragging = true
                    showBrightnessHud = true
                    val updated = PlayerGesturesMath.applyBrightnessDelta(brightnessFraction, deltaFraction)
                    brightnessFraction = updated
                    brightnessHelper.setBrightness(updated)
                },
                onBrightnessGestureEnd = {
                    isBrightnessDragging = false
                },
                onVolumeDelta = { deltaPercent ->
                    isVolumeDragging = true
                    showVolumeHud = true
                    val maxAllowed = if (audioBoostController.isBoostSupported) {
                        PlayerAudioBoostController.MAX_PERCENT
                    } else {
                        PlayerAudioBoostController.NORMAL_MAX_PERCENT
                    }
                    val updatedFloat = PlayerGesturesMath.applyVolumeDelta(volumeFloatPercent, deltaPercent, maxAllowed)
                    volumeFloatPercent = updatedFloat
                    val applied = audioBoostController.applyVolumePercent(updatedFloat.roundToInt(), exoPlayer)
                    currentVolumePercent = applied
                },
                onVolumeGestureEnd = {
                    isVolumeDragging = false
                }
            )
            .pointerInput(playbackEpisodeKey, exoPlayer) {
                // Tap-and-Hold 2x Speed gesture respecting child control consumption on Main pass
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    ignoreNextTap = false
                    val downPos = down.position
                    val slop = viewConfiguration.touchSlop
                    var activatedHold = false
                    var releasedOrMovedOut = false

                    try {
                        val deadline = System.currentTimeMillis() + 320L
                        while (!releasedOrMovedOut && !activatedHold) {
                            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
                            val event = withTimeoutOrNull(remaining) {
                                awaitPointerEvent(PointerEventPass.Main)
                            }
                            if (event == null) {
                                if (!latestIsLocked && !isSeeking && !isBrightnessDragging && !isVolumeDragging && !isHorizontalScrubbing) {
                                    activatedHold = true
                                    isHolding2x = true
                                    ignoreNextTap = true
                                    tapTracker.reset()
                                    exoPlayer.setPlaybackSpeed(2.0f)
                                } else {
                                    break
                                }
                            } else {
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null ||
                                    !change.pressed ||
                                    change.isConsumed ||
                                    abs(change.position.x - downPos.x) > slop ||
                                    abs(change.position.y - downPos.y) > slop
                                ) {
                                    releasedOrMovedOut = true
                                }
                            }
                        }

                        while (activatedHold) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                break
                            }
                        }
                    } finally {
                        if (activatedHold) {
                            isHolding2x = false
                            exoPlayer.setPlaybackSpeed(latestSelectedSpeed)
                        }
                    }
                }
            }
            .pointerInput(playbackEpisodeKey, exoPlayer, seekJumpMs, seekJumpSeconds) {
                // Zero-delay single-tap controls toggle + non-blocking consecutive left/right seek accumulation
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val downPos = down.position
                    val slop = viewConfiguration.touchSlop
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        if (event.changes.count { it.pressed } > 1) {
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed ||
                            abs(change.position.x - downPos.x) > slop ||
                            abs(change.position.y - downPos.y) > slop
                        ) {
                            break
                        }
                        if (!change.pressed) {
                            if (ignoreNextTap) {
                                ignoreNextTap = false
                            } else {
                                when (
                                    val outcome = tapTracker.onTap(
                                        touchX = change.position.x,
                                        widthPx = size.width.toFloat(),
                                        controlsVisible = latestShowControls,
                                        isLocked = latestIsLocked,
                                        stepSeconds = seekJumpSeconds,
                                        uptimeMs = change.uptimeMillis
                                    )
                                ) {
                                    is PlayerTapOutcome.SetControlsVisible -> {
                                        showControls = outcome.visible
                                    }
                                    is PlayerTapOutcome.SeekDelta -> {
                                        val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
                                        val dur = exoPlayer.duration.coerceAtLeast(0L)
                                        val stepMs = outcome.stepSeconds * 1000L
                                        val target = if (outcome.direction < 0) {
                                            (cur - stepMs).coerceAtLeast(0L)
                                        } else if (dur > 0L) {
                                            (cur + stepMs).coerceAtMost(dur)
                                        } else {
                                            cur + stepMs
                                        }
                                        exoPlayer.seekTo(target)
                                        clockState.positionMs = target
                                        seekFeedbackText = if (outcome.direction < 0) {
                                            "-${outcome.accumulatedSeconds}s"
                                        } else {
                                            "+${outcome.accumulatedSeconds}s"
                                        }
                                        showControls = outcome.keepControlsVisible
                                    }
                                }
                            }
                            break
                        }
                    }
                }
            }
            .pointerInput(playbackEpisodeKey, exoPlayer) {
                // Coordinated two-finger pinch gesture: spread (pinch-out) -> Zoom, pinch-in -> Fit
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var initialSpan = 0f
                    var appliedInGesture = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2 && !latestIsLocked) {
                            val p0 = pressed[0].position
                            val p1 = pressed[1].position
                            val dx = p0.x - p1.x
                            val dy = p0.y - p1.y
                            val span = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                            if (initialSpan <= 0f) {
                                initialSpan = span
                            } else if (!appliedInGesture && initialSpan > 16f) {
                                val ratio = span / initialSpan
                                if (ratio >= 1.14f && resizeMode != AspectRatioFrameLayout.RESIZE_MODE_ZOOM) {
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    aspectFeedbackText = "Zoom"
                                    appliedInGesture = true
                                } else if (ratio <= 0.86f && resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    aspectFeedbackText = "Fit"
                                    appliedInGesture = true
                                }
                            }
                            pressed.forEach { it.consume() }
                        }
                    }
                }
            }
    ) {
        PlayerAmbientBackdrop(
            playerView = attachedPlayerView,
            player = exoPlayer,
            ambientModeEnabled = ambientModeEnabled,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            isInPip = isInPip,
            resizeMode = resizeMode
        )
        LaterboxVideoSurface(
            player = exoPlayer,
            resizeMode = resizeMode,
            keepScreenOn = isPlaying || isBuffering,
            useTextureView = false,
            subtitleStyle = localSubtitleStyle,
            hideSubtitles = isInPip,
            onPlayerViewAttached = { attachedPlayerView = it },
            modifier = Modifier.fillMaxSize()
        )

        // Cinema Controls Overlay
        AnimatedVisibility(
            visible = !isInPip && showControls && playerErrorText == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.65f),
                                Color.Black.copy(alpha = 0.20f),
                                Color.Black.copy(alpha = 0.75f)
                            )
                        )
                    )
                    .displayCutoutPadding()
                    .testTag("player_controls_overlay")
            ) {
                if (isLocked) {
                    // Minimal Locked Controls HUD
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 32.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .isolatePlayerControlTouch()
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable { isLocked = false }
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                .testTag("player_unlock_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Unlock),
                                contentDescription = "Unlock player controls",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Screen Locked · Tap to Unlock",
                                style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White
                            )
                        }
                    }
                } else {
                    // Top Control Bar (responsive: inline controls in landscape, More overflow menu in portrait)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .windowInsetsPadding(
                                WindowInsets.displayCutout
                                    .union(WindowInsets.navigationBars)
                                    .only(WindowInsetsSides.Horizontal)
                            )
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .align(Alignment.TopCenter)
                            .onGloballyPositioned { coords ->
                                val bottom = (coords.positionInParent().y + coords.size.height).toInt()
                                if (bottom > 0) {
                                    topControlBarBottomPx = bottom
                                }
                            }
                            .testTag("player_top_control_bar")
                            .isolatePlayerControlTouch(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = exitToMiniPlayerOrClose,
                            modifier = Modifier.testTag("player_back_button")
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.ArrowLeft),
                                contentDescription = "Back",
                                tint = Color.White
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp)
                        ) {
                            Text(
                                text = resolution.title,
                                style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            resolution.subtitleHeading?.let { sub ->
                                Text(
                                    text = sub,
                                    style = typography.caption,
                                    color = Color.White.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (isPlayingOffline || isLocalFile) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF1B5E20).copy(alpha = 0.85f),
                                border = BorderStroke(0.75.dp, Color(0xFF81C784).copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .semantics { contentDescription = "Downloaded offline" }
                                    .testTag("player_offline_badge")
                            ) {
                                Text(
                                    text = OfflineMediaAvailability.READY_LABEL,
                                    style = typography.caption.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }

                        val canShowSubtitles = !isLocalFile || resolution.subtitles.isNotEmpty() || remoteSubtitles.isNotEmpty() || failedSubtitleCount > 0
                        val canShowAudio = !isLocalFile || inStreamAudioTracks.size > 1 || availableDubs.isNotEmpty()
                        val canShowQuality = !isLocalFile
                        val activeAudioBadge = inStreamAudioTracks.firstOrNull { it.isSelected }?.languageCode?.uppercase(Locale.US)
                            ?: availableDubs.firstOrNull { it.referenceId == activeTitleId }
                                ?.language?.takeIf { it.isNotBlank() }?.uppercase(Locale.US)

                        // Lock Controls Button (Playback controls lock, independent of rotation lock)
                        IconButton(
                            onClick = { isLocked = true },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("player_lock_button")
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Lock),
                                contentDescription = "Lock controls",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // Unified More Menu across portrait & landscape with compact contextual popovers
                        val popoverDensity = androidx.compose.ui.platform.LocalDensity.current
                        val submenuOffset = remember(popoverDensity) {
                            with(popoverDensity) {
                                androidx.compose.ui.unit.IntOffset(x = 0, y = 42.dp.roundToPx())
                            }
                        }
                        Box {
                            IconButton(
                                onClick = {
                                    activeMoreSubmenu = null
                                    showMoreMenu = true
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("player_more_button")
                            ) {
                                Icon(
                                    painter = painterResource(LaterboxIcons.MoreVertical),
                                    contentDescription = "More player options",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false },
                                containerColor = colors.surfaceElevated,
                                modifier = Modifier.testTag("player_more_menu")
                            ) {
                                if (canShowAudio) {
                                    val audioSummary = activeAudioBadge?.let { "Audio ($it)" } ?: "Audio"
                                    DropdownMenuItem(
                                        text = { Text(audioSummary, color = colors.textPrimary) },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Play),
                                                contentDescription = null,
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            activeMoreSubmenu = com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.AUDIO
                                        },
                                        modifier = Modifier.testTag("player_more_audio_item")
                                    )
                                }
                                if (canShowSubtitles) {
                                    val subSummary = selectedSubtitle?.languageCode?.uppercase(Locale.US) ?: "Off"
                                    DropdownMenuItem(
                                        text = { Text("Subtitles ($subSummary)", color = colors.textPrimary) },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Subtitles),
                                                contentDescription = null,
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            activeMoreSubmenu = com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.SUBTITLES
                                        },
                                        modifier = Modifier.testTag("player_more_subtitles_item")
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Speed (${selectedSpeed}x)", color = colors.textPrimary) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(LaterboxIcons.Speed),
                                            contentDescription = null,
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        activeMoreSubmenu = com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.SPEED
                                    },
                                    modifier = Modifier.testTag("player_more_speed_item")
                                )
                                if (canShowQuality) {
                                    DropdownMenuItem(
                                        text = { Text("Quality (${selectedSource.qualityLabel})", color = colors.textPrimary) },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Settings),
                                                contentDescription = null,
                                                tint = colors.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            activeMoreSubmenu = com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.QUALITY
                                        },
                                        modifier = Modifier.testTag("player_more_quality_item")
                                    )
                                }
                            }

                            com.laterbox.app.movies.ui.player.PlayerMoreSubmenuPopover(
                                activeSubmenu = activeMoreSubmenu,
                                anchorOffset = submenuOffset,
                                onDismiss = { activeMoreSubmenu = null }
                            ) {
                                when (activeMoreSubmenu) {
                                    com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.AUDIO -> {
                                        com.laterbox.app.movies.ui.player.PlayerAudioSubmenuContent(
                                            inStreamTracks = inStreamAudioTracks.mapIndexed { idx, opt ->
                                                com.laterbox.app.movies.ui.player.PopoverAudioTrackItem(
                                                    index = idx,
                                                    label = opt.label,
                                                    languageCode = opt.languageCode,
                                                    isSelected = opt.isSelected
                                                )
                                            },
                                            hasManualAudioOverride = hasManualAudioOverride,
                                            availableDubs = availableDubs,
                                            activeTitleId = activeTitleId,
                                            remoteOptionsLoading = remoteOptionsLoading,
                                            onSelectAutoAudio = {
                                                hasManualAudioOverride = false
                                                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                    .buildUpon()
                                                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                                                    .build()
                                                onSelectInStreamAudio(null, null)
                                                activeMoreSubmenu = null
                                            },
                                            onSelectInStreamTrack = { idx ->
                                                inStreamAudioTracks.getOrNull(idx)?.let { option ->
                                                    hasManualAudioOverride = true
                                                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                        .buildUpon()
                                                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                                                        .addOverride(TrackSelectionOverride(option.group, option.trackIndex))
                                                        .build()
                                                    onSelectInStreamAudio(option.languageCode ?: option.label, option.label)
                                                }
                                                activeMoreSubmenu = null
                                            },
                                            onSelectAudioDub = { dub ->
                                                activeMoreSubmenu = null
                                                onSelectAudioDub(dub, exoPlayer.currentPosition)
                                            }
                                        )
                                    }
                                    com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.SUBTITLES -> {
                                        com.laterbox.app.movies.ui.player.PlayerSubtitleSubmenuContent(
                                            localSubtitles = resolution.subtitles,
                                            remoteSubtitles = remoteSubtitles,
                                            selectedSubtitle = selectedSubtitle,
                                            downloadingSubtitleUrls = downloadingSubtitleUrls,
                                            failedSubtitleCount = failedSubtitleCount,
                                            isRetryingSubtitles = isRetryingSubtitles,
                                            remoteOptionsLoading = remoteOptionsLoading,
                                            onSelectSubtitle = { track ->
                                                onSelectSubtitle(track, exoPlayer.currentPosition)
                                                activeMoreSubmenu = null
                                            },
                                            onDownloadSubtitle = { track ->
                                                onDownloadSubtitleTrack(track, exoPlayer.currentPosition)
                                            },
                                            onRetryFailedSubtitles = onRetryFailedSubtitles,
                                            onOpenStyleDialog = {
                                                activeMoreSubmenu = null
                                                showSubtitleStyleDialog = true
                                            }
                                        )
                                    }
                                    com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.SPEED -> {
                                        com.laterbox.app.movies.ui.player.PlayerSpeedSubmenuContent(
                                            selectedSpeed = selectedSpeed,
                                            onSelectSpeed = { spd ->
                                                val snapped = com.laterbox.app.movies.ui.player.snapToSupportedPlaybackSpeed(spd)
                                                selectedSpeed = snapped
                                                exoPlayer.setPlaybackSpeed(snapped)
                                            },
                                            onPresetPicked = { activeMoreSubmenu = null }
                                        )
                                    }
                                    com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.QUALITY -> {
                                        com.laterbox.app.movies.ui.player.PlayerQualitySubmenuContent(
                                            localAndStreamSources = resolution.sources,
                                            remoteSources = remoteSources,
                                            selectedSource = selectedSource,
                                            remoteOptionsLoading = remoteOptionsLoading,
                                            remoteOptionsError = remoteOptionsError,
                                            isEnqueuingDownload = isEnqueuingDownload,
                                            onSelectSource = { source ->
                                                playerErrorText = null
                                                onSelectSource(source, exoPlayer.currentPosition)
                                                activeMoreSubmenu = null
                                            },
                                            onDownloadSource = { source ->
                                                onDownloadSource(source)
                                            }
                                        )
                                    }
                                    null -> Unit
                                }
                            }
                        }
                    }

                    // Center Transport Row (-seek, Play/Pause, +seek)
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(28.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.45f),
                            modifier = Modifier
                                .size(52.dp)
                                .isolatePlayerControlTouch()
                        ) {
                            IconButton(
                                onClick = {
                                    val target = (exoPlayer.currentPosition - seekJumpMs).coerceAtLeast(0L)
                                    exoPlayer.seekTo(target)
                                    clockState.positionMs = target
                                    seekFeedbackText = "-${seekJumpSeconds}s"
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("player_replay_10_button")
                            ) {
                                Icon(
                                    painter = painterResource(LaterboxIcons.Replay10),
                                    contentDescription = "Rewind $seekJumpSeconds seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = colors.accentPrimary,
                            modifier = Modifier
                                .size(66.dp)
                                .isolatePlayerControlTouch()
                        ) {
                            IconButton(
                                onClick = {
                                    val activeOrBuffering = exoPlayer.playWhenReady || exoPlayer.isPlaying
                                    if (activeOrBuffering) {
                                        exoPlayer.playWhenReady = false
                                        exoPlayer.pause()
                                        isPlaying = false
                                    } else {
                                        if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                            exoPlayer.seekTo(0L)
                                            isPlaybackEnded = false
                                        }
                                        exoPlayer.playWhenReady = true
                                        exoPlayer.play()
                                        isPlaying = true
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("player_play_pause_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (isBuffering && playerErrorText == null && !isHorizontalScrubbing) {
                                        CircularProgressIndicator(
                                            color = colors.onAccentPrimary,
                                            strokeWidth = 3.dp,
                                            modifier = Modifier
                                                .size(52.dp)
                                                .testTag("player_buffering_indicator")
                                        )
                                    }
                                    Icon(
                                        painter = painterResource(
                                            if (isPlaying) LaterboxIcons.Pause else LaterboxIcons.Play
                                        ),
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = colors.onAccentPrimary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.45f),
                            modifier = Modifier
                                .size(52.dp)
                                .isolatePlayerControlTouch()
                        ) {
                            IconButton(
                                onClick = {
                                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                                    val target = if (dur > 0L) {
                                        (exoPlayer.currentPosition + seekJumpMs).coerceAtMost(dur)
                                    } else {
                                        exoPlayer.currentPosition + seekJumpMs
                                    }
                                    exoPlayer.seekTo(target)
                                    clockState.positionMs = target
                                    seekFeedbackText = "+${seekJumpSeconds}s"
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("player_forward_10_button")
                            ) {
                                Icon(
                                    painter = painterResource(LaterboxIcons.Forward10),
                                    contentDescription = "Forward $seekJumpSeconds seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }

                    // Bottom Scrubber & Utility Bar
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .windowInsetsPadding(
                                WindowInsets.navigationBars
                                    .union(WindowInsets.displayCutout)
                                    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                            )
                            .isolatePlayerControlTouch()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PlayerTimelineBar(
                            clockState = clockState,
                            exoPlayer = exoPlayer,
                            isHorizontalScrubbing = isHorizontalScrubbing,
                            scrubTargetMs = scrubTargetMs,
                            isSeeking = isSeeking,
                            onSeekingChange = { seeking -> isSeeking = seeking },
                            onSaveProgress = { posMs, durMs ->
                                latestSaveEpisodeProgress(posMs, durMs, playbackEpisodeKey)
                            },
                            onSaveNonGenuineSeekProgress = { posMs, durMs ->
                                val withState = latestSaveProgressWithState
                                if (withState != null) {
                                    withState(posMs, durMs, playbackEpisodeKey, false, false)
                                } else {
                                    latestSaveEpisodeProgress(posMs, durMs, playbackEpisodeKey)
                                }
                            }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Transparent HUD Quick-Action Cluster: Ambient, Thumbs Up, Thumbs Down, Share
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                            val next = !ambientModeEnabled
                                            ambientModeEnabled = next
                                            onToggleAmbientMode(next)
                                        }
                                        .testTag("player_ambient_toggle_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Sun),
                                        contentDescription = if (ambientModeEnabled) "Disable Ambient Mode" else "Enable Ambient Mode",
                                        tint = if (ambientModeEnabled) colors.accentPrimary else Color.White.copy(alpha = 0.92f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                if (showQuickEngagementActions) {
                                    val isLiked = playbackReaction == com.laterbox.app.data.local.entity.TitleReaction.LIKE
                                    val isDisliked = playbackReaction == com.laterbox.app.data.local.entity.TitleReaction.DISLIKE

                                    if (onTogglePlaybackReaction != null) {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                                    onTogglePlaybackReaction(
                                                        com.laterbox.app.data.local.entity.TitleReaction.LIKE,
                                                        exoPlayer.currentPosition.coerceAtLeast(0L),
                                                        exoPlayer.duration.coerceAtLeast(0L)
                                                    )
                                                }
                                                .testTag("player_like_button"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(
                                                    if (isLiked) LaterboxIcons.ThumbsUpFilled else LaterboxIcons.ThumbsUp
                                                ),
                                                contentDescription = if (isLiked) "Remove like" else "Like",
                                                tint = if (isLiked) colors.accentPrimary else Color.White.copy(alpha = 0.92f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }

                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                                    onTogglePlaybackReaction(
                                                        com.laterbox.app.data.local.entity.TitleReaction.DISLIKE,
                                                        exoPlayer.currentPosition.coerceAtLeast(0L),
                                                        exoPlayer.duration.coerceAtLeast(0L)
                                                    )
                                                }
                                                .testTag("player_dislike_button"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(
                                                    if (isDisliked) LaterboxIcons.ThumbsDownFilled else LaterboxIcons.ThumbsDown
                                                ),
                                                contentDescription = if (isDisliked) "Remove dislike" else "Dislike",
                                                tint = if (isDisliked) colors.accentPrimary else Color.White.copy(alpha = 0.92f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    if (onShareClick != null) {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                                    if (exoPlayer.isPlaying) {
                                                        exoPlayer.pause()
                                                    }
                                                    onShareClick()
                                                }
                                                .testTag("player_share_button"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(LaterboxIcons.Share),
                                                contentDescription = "Share title",
                                                tint = Color.White.copy(alpha = 0.92f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (hasNextEpisode && nextEpisodeTarget != null) {
                                    // Strict target match: never display a stale preview from a previous episode.
                                    val matchedNextPreview = nextEpisodePreview?.takeIf {
                                        it.seasonNumber == nextEpisodeTarget.first &&
                                            it.episodeNumber == nextEpisodeTarget.second
                                    }
                                    val nextThumbUrl = matchedNextPreview?.thumbnailUrl?.takeIf { it.isNotBlank() }
                                    val nextThumbIdentity = "${matchedNextPreview?.targetKey.orEmpty()}:${nextEpisodeTarget.first}:${nextEpisodeTarget.second}:${nextThumbUrl.orEmpty()}"
                                    var nextThumbFailed by remember(nextThumbIdentity) { mutableStateOf(false) }
                                    val nextThumbRequest = remember(context, nextThumbIdentity) {
                                        nextThumbUrl?.let { url ->
                                            val cacheKey = "next_ep:$nextThumbIdentity"
                                            coil.request.ImageRequest.Builder(context)
                                                .data(url)
                                                .memoryCacheKey(cacheKey)
                                                .diskCacheKey(cacheKey)
                                                .size(96, 54)
                                                .crossfade(false)
                                                .build()
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = colors.accentPrimary,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable(enabled = !isTransitioningNextEpisode) {
                                                latestSaveEpisodeProgress(
                                                    exoPlayer.currentPosition,
                                                    exoPlayer.duration.coerceAtLeast(0L),
                                                    playbackEpisodeKey
                                                )
                                                onNextEpisode()
                                            }
                                            .testTag("player_next_episode_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.padding(
                                                start = if (!isTransitioningNextEpisode && nextThumbRequest != null && !nextThumbFailed) 6.dp else 10.dp,
                                                end = 10.dp,
                                                top = 4.dp,
                                                bottom = 4.dp
                                            )
                                        ) {
                                            if (isTransitioningNextEpisode) {
                                                CircularProgressIndicator(
                                                    color = colors.onAccentPrimary,
                                                    strokeWidth = 2.dp,
                                                    modifier = Modifier
                                                        .size(14.dp)
                                                        .testTag("player_next_episode_loading")
                                                )
                                            } else if (nextThumbRequest != null && !nextThumbFailed) {
                                                coil.compose.AsyncImage(
                                                    model = nextThumbRequest,
                                                    contentDescription = null,
                                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                                    onError = { nextThumbFailed = true },
                                                    modifier = Modifier
                                                        .width(42.dp)
                                                        .height(26.dp)
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .testTag("player_next_episode_thumbnail")
                                                )
                                            }
                                            Text(
                                                text = if (isTransitioningNextEpisode) {
                                                    "Loading S${nextEpisodeTarget.first}·E${nextEpisodeTarget.second}"
                                                } else {
                                                    "Next S${nextEpisodeTarget.first}·E${nextEpisodeTarget.second}"
                                                },
                                                style = typography.caption.copy(fontWeight = FontWeight.Bold),
                                                color = colors.onAccentPrimary,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }

                                // Icon-Only Fullscreen / Rotate Button (positioned right beside Next Episode)
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (forcedLandscape != null) colors.accentPrimary else Color.White.copy(alpha = 0.16f),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            forcedLandscape = !effectiveIsLandscape
                                        }
                                        .testTag("player_fullscreen_button")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.testTag("player_rotate_button")
                                    ) {
                                        Icon(
                                            painter = painterResource(
                                                if (effectiveIsLandscape) LaterboxIcons.FullscreenExit else LaterboxIcons.Fullscreen
                                            ),
                                            contentDescription = if (effectiveIsLandscape) "Rotate to portrait" else "Rotate to landscape",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Unified Top-Center Translucent Feedback Overlay Slot anchored directly below the measured top control bar
        val hudDensity = androidx.compose.ui.platform.LocalDensity.current
        val topCenterHudModifier = if (topControlBarBottomPx > 0) {
            val topBarBottomDp = with(hudDensity) { topControlBarBottomPx.toDp() }
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = topBarBottomDp + 8.dp)
        } else {
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp)
        }

        PlayerBrightnessHud(
            visible = showBrightnessHud && playerErrorText == null,
            brightnessFraction = brightnessFraction,
            modifier = topCenterHudModifier
        )

        PlayerVolumeBoostHud(
            visible = showVolumeHud && playerErrorText == null,
            volumePercent = currentVolumePercent,
            isBoostSupported = audioBoostController.isBoostSupported,
            fallbackNotice = audioBoostController.lastFallbackReason,
            modifier = topCenterHudModifier
        )

        PlayerScrubHudSlot(
            visible = isHorizontalScrubbing && playerErrorText == null,
            scrubTargetMs = scrubTargetMs,
            scrubDeltaMs = scrubDeltaMs,
            clockState = clockState,
            sensitivityTier = scrubSensitivityTier,
            modifier = topCenterHudModifier
        )

        // Center buffering spinner when controls are hidden or locked (controls-open buffering renders unified inside Play/Pause)
        if (isBuffering && playerErrorText == null && !isHorizontalScrubbing && (!showControls || isLocked)) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.60f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        color = colors.accentPrimary,
                        strokeWidth = 3.5.dp,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("player_buffering_indicator")
                    )
                }
            }
        }

        PlayerHold2xSpeedBadge(
            visible = isHolding2x,
            modifier = topCenterHudModifier
        )

        PlayerSeekFeedbackBadge(
            visible = seekFeedbackText != null && !isHorizontalScrubbing,
            text = seekFeedbackText.orEmpty(),
            modifier = topCenterHudModifier
        )

        com.laterbox.app.movies.ui.player.PlayerAspectModeFeedbackBadge(
            visible = aspectFeedbackText != null && !isHorizontalScrubbing && !isHolding2x,
            label = aspectFeedbackText.orEmpty(),
            modifier = topCenterHudModifier
        )

        // Metadata & timestamp-gated Skip Intro / Skip Recap / Skip Credits floating pills
        val activeSkipTarget by remember(
            introSkipEnabled,
            introDbEnabled,
            skipDbEnabled,
            playbackPreferences.showSkipButtons,
            introWindow,
            recapWindow,
            segmentMarkers,
            isLocked,
            isInPip,
            playerErrorText,
            isHorizontalScrubbing,
            showNextEpisodeCard,
            showMovieEndCard,
            clockState
        ) {
            derivedStateOf {
                com.laterbox.app.movies.domain.engine.SmartAutoplayController.evaluateActiveSkipPill(
                    positionMs = clockState.positionMs,
                    durationMs = clockState.durationMs,
                    segmentMarkers = segmentMarkers,
                    legacyIntro = introWindow,
                    legacyRecap = recapWindow,
                    introSkipEnabled = introSkipEnabled,
                    isLocked = isLocked,
                    isInPip = isInPip,
                    hasError = playerErrorText != null,
                    isScrubbing = isHorizontalScrubbing,
                    showNextEpisodeCard = showNextEpisodeCard,
                    showMovieEndCard = showMovieEndCard,
                    showSkipButtons = playbackPreferences.showSkipButtons,
                    introDbEnabled = introDbEnabled,
                    skipDbEnabled = skipDbEnabled,
                    isEpisodic = seasonNumber != null || episodeNumber != null || hasNextEpisode,
                    hasNextEpisode = hasNextEpisode
                )
            }
        }
        AnimatedVisibility(
            visible = !isInPip && activeSkipTarget != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 20.dp, bottom = 96.dp)
        ) {
            activeSkipTarget?.let { skipTarget ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.84f),
                    border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.75f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            if (skipTarget.isNextEpisodeAction) {
                                hasTriggeredNextEpisode = true
                                val posNow = exoPlayer.currentPosition.coerceAtLeast(clockState.positionMs).coerceAtLeast(0L)
                                val durNow = exoPlayer.duration.coerceAtLeast(clockState.durationMs).coerceAtLeast(0L)
                                val saveWithState = onSaveProgressWithState
                                if (saveWithState != null) {
                                    saveWithState(posNow, durNow, playbackEpisodeKey, true, true)
                                } else {
                                    latestSaveEpisodeProgress(posNow, durNow, playbackEpisodeKey)
                                }
                                latestOnNextEpisode()
                                return@clickable
                            }
                            val fromPos = exoPlayer.currentPosition.coerceAtLeast(clockState.positionMs).coerceAtLeast(0L)
                            val dur = exoPlayer.duration.coerceAtLeast(clockState.durationMs).coerceAtLeast(0L)
                            val rawTarget = skipTarget.targetSeekMs.coerceAtLeast(0L)
                            val target = if (dur > 1_000L) rawTarget.coerceIn(0L, dur - 500L) else rawTarget
                            val wasPlaying = exoPlayer.playWhenReady || exoPlayer.isPlaying
                            autoSkippedSegmentKeys.add(
                                "$playbackEpisodeKey:${skipTarget.segmentType.wireName}:${skipTarget.targetSeekMs}"
                            )
                            exoPlayer.seekTo(target)
                            if (wasPlaying) {
                                exoPlayer.playWhenReady = true
                            }
                            clockState.positionMs = target
                            latestOnLogSegmentSkipped?.invoke(
                                skipTarget.segmentType.wireName,
                                fromPos,
                                target,
                                false
                            )
                            onLogPlaybackMilestone?.invoke(
                                com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_SEEKED,
                                target,
                                dur
                            )
                            val saveWithState = onSaveProgressWithState
                            if (saveWithState != null) {
                                saveWithState(target, dur, playbackEpisodeKey, false, false)
                            } else {
                                latestSaveEpisodeProgress(target, dur, playbackEpisodeKey)
                            }
                        }
                        .testTag(skipTarget.testTag)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = skipTarget.label,
                            style = typography.uiLabel.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                        Icon(
                            painter = painterResource(LaterboxIcons.ChevronRight),
                            contentDescription = skipTarget.label,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // TV Series Next-Episode Compact Horizontal Bottom-End Strip
        AnimatedVisibility(
            visible = !isInPip && showNextEpisodeCard,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = if (effectivePlaybackEnded) 24.dp else 84.dp)
        ) {
            val previewSeason = nextEpisodePreview?.seasonNumber ?: nextEpisodeTarget?.first ?: 1
            val previewEp = nextEpisodePreview?.episodeNumber ?: nextEpisodeTarget?.second ?: 1
            val previewLabel = nextEpisodePreview?.episodeLabel ?: "S${previewSeason} · E${previewEp}"
            val previewTitle = nextEpisodePreview?.title ?: "Episode $previewEp"
            val previewThumb = nextEpisodePreview?.thumbnailUrl

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surfaceElevated.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.45f)),
                modifier = Modifier
                    .widthIn(min = 268.dp, max = if (effectiveIsLandscape) 410.dp else 360.dp)
                    .testTag("player_next_episode_card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(68.dp)
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceSecondary),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!previewThumb.isNullOrBlank()) {
                            AsyncImage(
                                model = previewThumb,
                                contentDescription = previewTitle,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text(
                                text = previewLabel,
                                style = typography.caption.copy(fontWeight = FontWeight.Bold),
                                color = colors.textSecondary
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = if (playbackPreferences.autoplayNextEpisode) {
                                "Up Next · $previewLabel · ${countdownSecondsLeft}s"
                            } else {
                                "Up Next · $previewLabel"
                            },
                            style = typography.caption.copy(fontWeight = FontWeight.Bold),
                            color = colors.accentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = previewTitle,
                            style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (playbackPreferences.autoplayNextEpisode) {
                            val totalSecs = playbackPreferences.autoplayCountdownSeconds.coerceIn(3, 30).toFloat()
                            val frac = (1f - (countdownSecondsLeft / totalSecs)).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { frac },
                                color = colors.accentPrimary,
                                trackColor = colors.surfaceSecondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                nextEpisodeCancelled = true
                                latestSaveEpisodeProgress(
                                    exoPlayer.currentPosition.coerceAtLeast(0L),
                                    exoPlayer.duration.coerceAtLeast(0L),
                                    playbackEpisodeKey
                                )
                                onNextEpisode()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accentPrimary,
                                contentColor = colors.onAccentPrimary
                            ),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .testTag("player_end_play_now_button")
                        ) {
                            Text("Play Now", style = typography.caption.copy(fontWeight = FontWeight.Bold))
                        }
                        OutlinedButton(
                            onClick = { nextEpisodeCancelled = true },
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .testTag("player_end_cancel_button")
                        ) {
                            Text("Cancel", style = typography.caption, color = colors.textPrimary)
                        }
                    }
                }
            }
        }

        // Movie End-of-Playback Card (Replay / Related / Back — never autoplays unrelated movies)
        AnimatedVisibility(
            visible = showMovieEndCard,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.84f))
                    .displayCutoutPadding()
                    .padding(20.dp)
                    .testTag("player_movie_end_card"),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .padding(18.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Playback Finished",
                            style = typography.caption.copy(fontWeight = FontWeight.Bold),
                            color = colors.accentPrimary
                        )
                        Text(
                            text = resolution.title,
                            style = typography.titleLarge,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    isPlaybackEnded = false
                                    endCardDismissed = false
                                    exoPlayer.seekTo(0L)
                                    clockState.positionMs = 0L
                                    exoPlayer.play()
                                    isPlaying = true
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accentPrimary,
                                    contentColor = colors.onAccentPrimary
                                ),
                                modifier = Modifier.testTag("player_end_replay_button")
                            ) {
                                Text("Replay")
                            }
                            OutlinedButton(
                                onClick = onBackClick,
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier.testTag("player_end_back_button")
                            ) {
                                Text("Back", color = colors.textPrimary)
                            }
                        }

                        if (relatedTitles.isNotEmpty()) {
                            Text(
                                text = "Related Titles",
                                style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textSecondary
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.testTag("player_end_related_row")
                            ) {
                                items(relatedTitles, key = { "end_rel_${it.compositeId}" }) { rel ->
                                    MoviePosterCard(
                                        item = rel,
                                        width = 96.dp,
                                        onClick = { onOpenRelatedTitle(rel.providerId, rel.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Download status toast card inside player
        downloadStatusMessage?.let { statusMsg ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surfaceElevated.copy(alpha = 0.95f),
                border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.4f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 88.dp)
                    .testTag("player_download_status")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = statusMsg,
                        style = typography.metaText,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onDismissDownloadStatus,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("OK", style = typography.caption, color = colors.accentPrimary)
                    }
                }
            }
        }

        if (playerErrorText != null) {
            val canSwitchQuality = resolution.sources.size > 1 || remoteSources.isNotEmpty()
            val canOpenExternalUrl = !selectedSource.isOfflineLocal &&
                (selectedSource.url.startsWith("http://", ignoreCase = true) ||
                    selectedSource.url.startsWith("https://", ignoreCase = true))
            PlayerMessageOverlay(
                title = "Playback Interrupted",
                message = playerErrorText ?: "Unable to play this video.",
                primaryLabel = "Retry",
                onPrimaryClick = {
                    playerErrorText = null
                    isBuffering = true
                    if (!isLocalFile) {
                        onRetry()
                    } else {
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }
                },
                secondaryLabel = when {
                    canSwitchQuality -> "Switch Quality"
                    canOpenExternalUrl -> "Open Video Link"
                    else -> null
                },
                onSecondaryClick = when {
                    canSwitchQuality -> {
                        { activeMoreSubmenu = com.laterbox.app.movies.ui.player.PlayerMoreSubmenu.QUALITY }
                    }
                    canOpenExternalUrl -> {
                        { onOpenExternalUrl(selectedSource.url) }
                    }
                    else -> ({})
                },
                tertiaryLabel = "Back",
                onTertiaryClick = onBackClick,
                modifier = Modifier.testTag("player_stream_error_overlay")
            )
        }
    }

    if (showSubtitleStyleDialog) {
        SubtitleStyleDialog(
            config = localSubtitleStyle,
            onConfigChange = { updated ->
                localSubtitleStyle = updated
                onSubtitleStyleChange(updated)
            },
            onDismiss = { showSubtitleStyleDialog = false }
        )
    }

    if (showDownloadDialog) {
        DownloadResolutionDialog(
            title = resolution.title,
            sources = resolution.sources,
            isEnqueuing = isEnqueuingDownload,
            onSelectSource = onDownloadSource,
            onDismiss = { showDownloadDialog = false }
        )
    }
}

@Composable
private fun PlayerMessageOverlay(
    title: String,
    message: String,
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    secondaryLabel: String?,
    onSecondaryClick: () -> Unit,
    tertiaryLabel: String? = null,
    onTertiaryClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.86f))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.surfaceElevated,
            border = BorderStroke(1.dp, colors.borderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(text = title, style = typography.titleLarge, color = colors.textPrimary)
                Text(text = message, style = typography.bodySecondary, color = colors.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onPrimaryClick,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary)
                    ) {
                        Text(primaryLabel)
                    }
                    if (secondaryLabel != null) {
                        OutlinedButton(
                            onClick = onSecondaryClick,
                            border = BorderStroke(1.dp, colors.borderSubtle)
                        ) {
                            Text(secondaryLabel, color = colors.textPrimary)
                        }
                    }
                    if (tertiaryLabel != null) {
                        TextButton(onClick = onTertiaryClick) {
                            Text(tertiaryLabel, color = colors.textSecondary)
                        }
                    }
                }
            }
        }
    }
}

private fun extractAudioTracks(tracks: Tracks): List<PlayerAudioTrackOption> {
    val options = mutableListOf<PlayerAudioTrackOption>()
    tracks.groups.forEachIndexed { groupIdx, group ->
        if (group.type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
        for (i in 0 until group.length) {
            if (!group.isTrackSupported(i)) continue
            val format = group.getTrackFormat(i)
            val lang = format.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
            val readableLang = lang?.let {
                Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH).takeIf { name -> name.isNotBlank() }
                    ?: it.uppercase(Locale.US)
            }
            val baseLabel = format.label?.takeIf { it.isNotBlank() }
                ?: readableLang
                ?: "Audio Track ${options.size + 1}"
            val channels = if (format.channelCount > 2) " · ${format.channelCount}ch" else ""
            options += PlayerAudioTrackOption(
                group = group.mediaTrackGroup,
                trackIndex = i,
                label = "$baseLabel$channels",
                languageCode = lang,
                isSelected = group.isTrackSelected(i)
            )
        }
    }
    return options
}

data class PlaybackHttpFailureInfo(
    val statusCode: Int,
    val failingHost: String?,
    val retryAfterSeconds: Long?,
    val safeHeaders: Map<String, String> = emptyMap()
)

@OptIn(UnstableApi::class)
internal fun extractHttpFailureInfo(error: PlaybackException): PlaybackHttpFailureInfo? {
    var cause: Throwable? = error.cause
    while (cause != null) {
        if (cause is HttpDataSource.InvalidResponseCodeException) {
            val host = runCatching { cause.dataSpec.uri.host?.lowercase()?.takeIf { it.isNotBlank() } }.getOrNull()
            val safeHeaders = linkedMapOf<String, String>()
            cause.headerFields.forEach { (rawKey, vals) ->
                val key = rawKey?.trim().orEmpty()
                val firstVal = vals.firstOrNull()?.trim().orEmpty()
                if (firstVal.isNotEmpty() && (
                        key.equals("Retry-After", ignoreCase = true) ||
                            key.equals("Date", ignoreCase = true) ||
                            key.equals("Content-Type", ignoreCase = true) ||
                            key.equals("Server", ignoreCase = true)
                        )
                ) {
                    safeHeaders[key] = firstVal
                }
            }
            val retryAfterSec = com.laterbox.app.network.RetryAfterParser.parseHeaderFields(
                headerFields = cause.headerFields,
                maxDelaySeconds = com.laterbox.app.network.RetryAfterParser.MAX_INTERACTIVE_PLAYBACK_DELAY_SECONDS
            )
            return PlaybackHttpFailureInfo(
                statusCode = cause.responseCode,
                failingHost = host,
                retryAfterSeconds = retryAfterSec,
                safeHeaders = safeHeaders
            )
        }
        cause = cause.cause
    }
    return null
}

internal fun extractHttpResponseCode(error: PlaybackException): Int? =
    extractHttpFailureInfo(error)?.statusCode

internal fun formatPlayerErrorMessage(error: PlaybackException): String {
    var cause: Throwable? = error.cause
    while (cause != null) {
        if (cause is HttpDataSource.InvalidResponseCodeException) {
            val info = extractHttpFailureInfo(error)
            return when (cause.responseCode) {
                401, 403 -> "Playback couldn't be started right now. Please try again or switch quality."
                404, 410 -> "This video isn't available right now. Please try again or switch quality."
                429 -> if (info?.retryAfterSeconds != null) {
                    "Video playback is temporarily busy. Please try again in ${info.retryAfterSeconds.coerceIn(1L, 60L)}s."
                } else {
                    "Video playback is temporarily busy. Please try again shortly."
                }
                else -> "Unable to load this video right now. Please try again or switch quality."
            }
        }
        if (cause is HttpDataSource.HttpDataSourceException) {
            return "Connection interrupted while loading this video. Check your internet connection or try another quality."
        }
        cause = cause.cause
    }
    return "Unable to play this video right now. Please try again or switch quality."
}

private fun formatPlaybackClock(ms: Long): String {
    val totalSeconds = (ms / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Stable
internal class PlayerClockState(initialPositionMs: Long = 0L) {
    var positionMs by mutableLongStateOf(initialPositionMs.coerceAtLeast(0L))
    var durationMs by mutableLongStateOf(0L)
}

internal fun Modifier.isolatePlayerControlTouch(): Modifier = this.pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
    }
}

@Composable
private fun PlayerTimelineBar(
    clockState: PlayerClockState,
    exoPlayer: ExoPlayer,
    isHorizontalScrubbing: Boolean,
    scrubTargetMs: Long,
    isSeeking: Boolean,
    onSeekingChange: (Boolean) -> Unit,
    onSaveProgress: (posMs: Long, durMs: Long) -> Unit,
    onSaveNonGenuineSeekProgress: ((posMs: Long, durMs: Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    var seekSliderPosMs by remember { mutableFloatStateOf(0f) }

    val durationMs = clockState.durationMs
    val effectiveDuration = durationMs.coerceAtLeast(1L)
    val displayPosition = when {
        isHorizontalScrubbing -> scrubTargetMs
        isSeeking -> seekSliderPosMs.toLong()
        else -> clockState.positionMs
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = formatPlaybackClock(displayPosition),
            style = typography.caption.copy(fontWeight = FontWeight.Medium),
            color = Color.White,
            modifier = Modifier.testTag("player_clock_position")
        )
        Slider(
            value = if (durationMs > 0L) {
                displayPosition.toFloat().coerceIn(0f, effectiveDuration.toFloat())
            } else {
                0f
            },
            valueRange = 0f..effectiveDuration.toFloat(),
            enabled = durationMs > 0L,
            onValueChange = { value ->
                onSeekingChange(true)
                seekSliderPosMs = value
            },
            onValueChangeFinished = {
                val target = seekSliderPosMs.toLong().coerceIn(0L, effectiveDuration)
                exoPlayer.seekTo(target)
                clockState.positionMs = target
                onSeekingChange(false)
                (onSaveNonGenuineSeekProgress ?: onSaveProgress)(target, durationMs)
            },
            colors = SliderDefaults.colors(
                thumbColor = colors.accentPrimary,
                activeTrackColor = colors.accentPrimary,
                inactiveTrackColor = Color.White.copy(alpha = 0.28f)
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("player_seek_slider")
        )
        Text(
            text = formatPlaybackClock(durationMs),
            style = typography.caption.copy(fontWeight = FontWeight.Medium),
            color = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.testTag("player_clock_duration")
        )
    }
}

@Composable
private fun PlayerScrubHudSlot(
    visible: Boolean,
    scrubTargetMs: Long,
    scrubDeltaMs: Long,
    clockState: PlayerClockState,
    sensitivityTier: SeekSensitivityTier,
    modifier: Modifier = Modifier
) {
    val dur = if (visible) clockState.durationMs else 0L
    PlayerHorizontalScrubHud(
        visible = visible,
        scrubTargetMs = scrubTargetMs,
        scrubDeltaMs = scrubDeltaMs,
        durationMs = dur,
        sensitivityTier = sensitivityTier,
        modifier = modifier
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlayerAmbientBackdrop(
    playerView: androidx.media3.ui.PlayerView?,
    player: ExoPlayer,
    ambientModeEnabled: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isInPip: Boolean,
    resizeMode: Int
) {
    val isLetterboxedMode = resizeMode != AspectRatioFrameLayout.RESIZE_MODE_ZOOM &&
        resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FILL
    val ambientColor = com.laterbox.app.movies.ui.player.PlayerAmbientSampler.rememberAmbientColor(
        playerView = playerView,
        player = player,
        isEnabled = ambientModeEnabled,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isInPip = isInPip,
        resizeMode = resizeMode
    )
    val ambientAlpha by animateFloatAsState(
        targetValue = if (ambientModeEnabled && !isInPip && isLetterboxedMode && ambientColor != Color.Black) 1f else 0f,
        animationSpec = tween(durationMillis = 240),
        label = "player_ambient_alpha"
    )
    if (ambientAlpha > 0.01f) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("player_ambient_backdrop")
        ) {
            drawRect(color = Color.Black)
            val maxDim = size.maxDimension.coerceAtLeast(1f)
            drawRect(
                brush = Brush.radialGradient(
                    0.0f to ambientColor.copy(
                        alpha = com.laterbox.app.movies.ui.player.PlayerAmbientSampler.AMBIENT_CENTER_ALPHA * ambientAlpha
                    ),
                    0.55f to ambientColor.copy(
                        alpha = com.laterbox.app.movies.ui.player.PlayerAmbientSampler.AMBIENT_MID_ALPHA * ambientAlpha
                    ),
                    0.84f to ambientColor.copy(
                        alpha = com.laterbox.app.movies.ui.player.PlayerAmbientSampler.AMBIENT_OUTER_ALPHA * ambientAlpha
                    ),
                    1.0f to Color.Transparent,
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.48f),
                    radius = maxDim * 0.72f
                )
            )
        }
    }
}


