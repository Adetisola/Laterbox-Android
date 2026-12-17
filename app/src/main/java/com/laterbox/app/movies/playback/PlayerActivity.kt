package com.laterbox.app.movies.playback

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.laterbox.app.LaterboxApplication
import com.laterbox.app.MainActivity
import com.laterbox.app.data.preferences.ThemeMode
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.ui.AppViewModelProvider
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.movies.ui.LocalVideoPlayerScreen
import com.laterbox.app.movies.ui.MoviePlayerScreen
import com.laterbox.app.movies.ui.MoviePlayerViewModel
import com.laterbox.app.movies.ui.PlayerPlaybackPreferences
import com.laterbox.app.ui.util.BrowserLauncher
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dedicated full-screen playback and Picture-in-Picture Activity.
 *
 * Isolates Android system PiP solely to active video playback while keeping [MainActivity]
 * out of PiP, and returns cleanly to [MainActivity] with the in-app mini-player on Back.
 */
class PlayerActivity : ComponentActivity() {

    private val isInPictureInPictureModeState = MutableStateFlow(false)
    private val launchTargetState = MutableStateFlow<PlaybackSessionTarget?>(null)
    private val pipActionReceiver = LaterboxPipActionReceiver(activityProvider = { this })
    private var isPipReceiverRegistered = false
    private val pipLifecycleTracker = LaterboxPipLifecycleTracker()
    private var ownedSessionGeneration: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        isInPictureInPictureModeState.value = initialPip
        LaterboxPlaybackBridge.setInPictureInPicture(initialPip)
        pipLifecycleTracker.onPipModeChanged(initialPip)

        if (!isPipReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                pipActionReceiver,
                LaterboxPipController.buildIntentFilter(),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isPipReceiverRegistered = true
        }

        val initialTarget = resolveTargetFromIntent(intent)
        if (initialTarget == null) {
            finish()
            return
        }
        ownedSessionGeneration = LaterboxPlaybackBridge.beginPlaybackSession(initialTarget)
        launchTargetState.value = initialTarget

        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        val container = (application as LaterboxApplication).container
        container.analyticsTracker.trackScreenView("player")

        setContent {
            val foregroundEpoch by container.analyticsTracker.foregroundEpoch.collectAsState()
            LaunchedEffect(foregroundEpoch) {
                container.analyticsTracker.trackScreenView("player")
            }
            val preferences by container.userPreferencesRepository.userPreferences.collectAsState(
                initial = UserPreferences()
            )
            val isInPip by isInPictureInPictureModeState.collectAsState()
            val target by launchTargetState.collectAsState()
            val colors = LaterboxTheme.colors

            val darkTheme = when (preferences.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            LaterboxTheme(
                darkTheme = darkTheme,
                fontScale = preferences.fontSizeScale.scaleFactor,
                lightSystemBars = false
            ) {
                CompositionLocalProvider(LocalIsInPictureInPictureMode provides isInPip) {
                    androidx.compose.runtime.key(target) {
                    when (val activeTarget = target) {
                        is PlaybackSessionTarget.MovieStream -> {
                            val moviePlayerViewModel: MoviePlayerViewModel = viewModel(
                                factory = AppViewModelProvider.Factory
                            )
                            LaunchedEffect(
                                activeTarget.providerId,
                                activeTarget.titleId,
                                activeTarget.seasonNumber,
                                activeTarget.episodeNumber
                            ) {
                                moviePlayerViewModel.load(
                                    providerId = activeTarget.providerId,
                                    titleId = activeTarget.titleId,
                                    seasonNumber = activeTarget.seasonNumber,
                                    episodeNumber = activeTarget.episodeNumber
                                )
                            }
                            val playerState by moviePlayerViewModel.uiState.collectAsState()
                            MoviePlayerScreen(
                                uiState = playerState,
                                onBackClick = { finishToMainWithMiniPlayer() },
                                onTryEnterPipOnBack = { enterNativePipFromPlayer() },
                                onRetry = {
                                    moviePlayerViewModel.load(
                                        providerId = activeTarget.providerId,
                                        titleId = activeTarget.titleId,
                                        seasonNumber = activeTarget.seasonNumber,
                                        episodeNumber = activeTarget.episodeNumber,
                                        forceReload = true
                                    )
                                },
                                onSelectSource = moviePlayerViewModel::selectSource,
                                onPlaybackSourceFailed = moviePlayerViewModel::handlePlaybackSourceFailure,
                                onPlaybackSourceFailedDetailed = { failedUrl, posMs, info ->
                                    moviePlayerViewModel.handlePlaybackSourceFailure(
                                        failedSourceUrl = failedUrl,
                                        currentPositionMs = posMs,
                                        httpStatusCode = info?.statusCode,
                                        retryAfterSeconds = info?.retryAfterSeconds,
                                        failingHost = info?.failingHost
                                    )
                                },
                                onSelectSubtitle = moviePlayerViewModel::selectSubtitle,
                                onSaveProgress = moviePlayerViewModel::saveProgress,
                                onSaveProgressForEpisode = moviePlayerViewModel::saveProgressForEpisode,
                                onSaveProgressWithState = moviePlayerViewModel::saveProgressWithPlaybackState,
                                onFetchSegmentsIfNeeded = moviePlayerViewModel::fetchSegmentMarkersIfNeeded,
                                onLogPlaybackMilestone = moviePlayerViewModel::logPlaybackMilestone,
                                onLogSegmentSkipped = moviePlayerViewModel::logSegmentSkipped,
                                onOpenExternalUrl = { url ->
                                    BrowserLauncher.openUrl(this@PlayerActivity, url, colors)
                                },
                                onDownloadSource = moviePlayerViewModel::downloadSource,
                                onDownloadSubtitleTrack = moviePlayerViewModel::downloadSubtitleTrack,
                                onRetryFailedSubtitles = moviePlayerViewModel::retryFailedSubtitles,
                                onDismissDownloadStatus = moviePlayerViewModel::clearDownloadStatus,
                                onDismissPlaybackNotice = moviePlayerViewModel::clearPlaybackNotice,
                                onSelectAudioDub = moviePlayerViewModel::selectAudioDub,
                                onSelectInStreamAudio = moviePlayerViewModel::saveStreamAudioPreference,
                                onNextEpisode = { moviePlayerViewModel.playNextEpisode() },
                                onSubtitleStyleChange = moviePlayerViewModel::updateSubtitleStyle,
                                onToggleAmbientMode = moviePlayerViewModel::setAmbientModeEnabled,
                                onTogglePlaybackReaction = moviePlayerViewModel::togglePlaybackReaction,
                                onShareClick = {
                                    val summary = playerState.summary
                                    if (summary != null && !playerState.isGenericLocalVideo) {
                                        com.laterbox.app.media.share.LaterboxShareHelper.shareMovieDetails(
                                            context = this@PlayerActivity,
                                            providerId = summary.providerId,
                                            titleId = summary.id,
                                            title = summary.title,
                                            kind = summary.kind
                                        )
                                    }
                                },
                                onOpenRelatedTitle = { relProvider, relId ->
                                    LaterboxPlaybackBridge.activePlayer?.let { player ->
                                        moviePlayerViewModel.reportPlaybackExit(
                                            positionMs = player.currentPosition,
                                            durationMs = player.duration
                                        )
                                    }
                                    LaterboxPlaybackBridge.stopAndDetach(applicationContext)
                                    val detailIntent = Intent(this@PlayerActivity, MainActivity::class.java).apply {
                                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                        putExtra(
                                            MainActivity.EXTRA_OPEN_DESTINATION,
                                            "movies/detail/$relProvider/$relId"
                                        )
                                    }
                                    startActivity(detailIntent)
                                    finish()
                                },
                                introSkipEnabled = container.remoteConfigManager.isFeatureEnabled(
                                    com.laterbox.app.ai.RemoteCapabilities.KEY_PLAYER_INTRO_SKIP,
                                    defaultValue = true
                                ),
                                introDbEnabled = container.remoteConfigManager.isFeatureEnabled(
                                    com.laterbox.app.ai.RemoteCapabilities.KEY_SEGMENTS_INTRODB,
                                    defaultValue = true
                                ),
                                skipDbEnabled = container.remoteConfigManager.isFeatureEnabled(
                                    com.laterbox.app.ai.RemoteCapabilities.KEY_SEGMENTS_SKIPDB,
                                    defaultValue = true
                                )
                            )
                        }
                        is PlaybackSessionTarget.LocalVideo -> {
                            val moviePlayerViewModel: MoviePlayerViewModel = viewModel(
                                factory = AppViewModelProvider.Factory
                            )
                            var localAsset by remember(activeTarget.assetId) {
                                mutableStateOf<MediaAsset?>(null)
                            }
                            var assetMissing by remember(activeTarget.assetId) {
                                mutableStateOf(false)
                            }
                            LaunchedEffect(activeTarget.assetId) {
                                val loaded = withContext(Dispatchers.IO) {
                                    container.mediaRepository.getAssetById(activeTarget.assetId)
                                        .firstOrNull()
                                }
                                if (loaded == null) {
                                    assetMissing = true
                                } else {
                                    localAsset = loaded
                                    val direct = java.io.File(loaded.localPath)
                                    val resolvedFile = if (direct.isAbsolute && direct.exists()) {
                                        direct
                                    } else {
                                        java.io.File(filesDir, "media/${loaded.localPath}")
                                    }
                                    val playbackUriString = when {
                                        resolvedFile.exists() -> android.net.Uri.fromFile(resolvedFile).toString()
                                        !loaded.exportedUri.isNullOrBlank() -> loaded.exportedUri
                                        loaded.localPath.startsWith("content://") ||
                                            loaded.localPath.startsWith("file://") ||
                                            loaded.localPath.startsWith("http") -> loaded.localPath
                                        else -> android.net.Uri.fromFile(resolvedFile).toString()
                                    }
                                    val displayTitle = loaded.title?.takeIf { it.isNotBlank() }
                                        ?: resolvedFile.name.takeIf { it.isNotBlank() }
                                        ?: "Saved Video"
                                    moviePlayerViewModel.loadLocalAsset(
                                        asset = loaded,
                                        playbackUriString = playbackUriString,
                                        displayTitle = displayTitle
                                    )
                                }
                            }
                            LaunchedEffect(assetMissing) {
                                if (assetMissing) {
                                    LaterboxPlaybackBridge.stopAndDetach(applicationContext)
                                    finish()
                                }
                            }

                            val asset = localAsset
                            if (asset == null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(color = LaterboxTheme.colors.accentPrimary)
                                }
                            } else {
                                val playerState by moviePlayerViewModel.uiState.collectAsState()
                                MoviePlayerScreen(
                                    uiState = playerState,
                                    sessionTargetOverride = activeTarget,
                                    onBackClick = { finishToMainWithMiniPlayer() },
                                    onTryEnterPipOnBack = { enterNativePipFromPlayer() },
                                    onRetry = {
                                        val direct = java.io.File(asset.localPath)
                                        val resolvedFile = if (direct.isAbsolute && direct.exists()) {
                                            direct
                                        } else {
                                            java.io.File(filesDir, "media/${asset.localPath}")
                                        }
                                        val uriStr = if (resolvedFile.exists()) {
                                            android.net.Uri.fromFile(resolvedFile).toString()
                                        } else {
                                            asset.exportedUri ?: asset.localPath
                                        }
                                        moviePlayerViewModel.loadLocalAsset(
                                            asset = asset,
                                            playbackUriString = uriStr,
                                            displayTitle = asset.title?.takeIf { it.isNotBlank() } ?: "Saved Video",
                                            forceReload = true
                                        )
                                    },
                                    onSelectSource = moviePlayerViewModel::selectSource,
                                    onPlaybackSourceFailed = moviePlayerViewModel::handlePlaybackSourceFailure,
                                    onPlaybackSourceFailedDetailed = { failedUrl, posMs, info ->
                                        moviePlayerViewModel.handlePlaybackSourceFailure(
                                            failedSourceUrl = failedUrl,
                                            currentPositionMs = posMs,
                                            httpStatusCode = info?.statusCode,
                                            retryAfterSeconds = info?.retryAfterSeconds,
                                            failingHost = info?.failingHost
                                        )
                                    },
                                    onSelectSubtitle = moviePlayerViewModel::selectSubtitle,
                                    onSaveProgress = moviePlayerViewModel::saveProgress,
                                    onSaveProgressForEpisode = moviePlayerViewModel::saveProgressForEpisode,
                                    onSaveProgressWithState = moviePlayerViewModel::saveProgressWithPlaybackState,
                                    onFetchSegmentsIfNeeded = moviePlayerViewModel::fetchSegmentMarkersIfNeeded,
                                    onLogPlaybackMilestone = moviePlayerViewModel::logPlaybackMilestone,
                                    onLogSegmentSkipped = moviePlayerViewModel::logSegmentSkipped,
                                    onOpenExternalUrl = { url ->
                                        BrowserLauncher.openUrl(this@PlayerActivity, url, colors)
                                    },
                                    onDownloadSource = moviePlayerViewModel::downloadSource,
                                    onDownloadSubtitleTrack = moviePlayerViewModel::downloadSubtitleTrack,
                                    onRetryFailedSubtitles = moviePlayerViewModel::retryFailedSubtitles,
                                    onDismissDownloadStatus = moviePlayerViewModel::clearDownloadStatus,
                                    onDismissPlaybackNotice = moviePlayerViewModel::clearPlaybackNotice,
                                    onSelectAudioDub = moviePlayerViewModel::selectAudioDub,
                                    onSelectInStreamAudio = moviePlayerViewModel::saveStreamAudioPreference,
                                    onNextEpisode = {
                                        moviePlayerViewModel.playNextEpisode(
                                            onSwitchLocalAsset = { nextAssetId ->
                                                val nextTarget = PlaybackSessionTarget.LocalVideo(nextAssetId)
                                                pipLifecycleTracker.onMediaReplaced()
                                                ownedSessionGeneration = LaterboxPlaybackBridge.prepareMediaReplacement(nextTarget)
                                                launchTargetState.value = nextTarget
                                            }
                                        )
                                    },
                                    onSubtitleStyleChange = moviePlayerViewModel::updateSubtitleStyle,
                                    onToggleAmbientMode = moviePlayerViewModel::setAmbientModeEnabled,
                                    onTogglePlaybackReaction = moviePlayerViewModel::togglePlaybackReaction,
                                    onShareClick = {
                                        val summary = playerState.summary
                                        if (summary != null && !playerState.isGenericLocalVideo) {
                                            com.laterbox.app.media.share.LaterboxShareHelper.shareMovieDetails(
                                                context = this@PlayerActivity,
                                                providerId = summary.providerId,
                                                titleId = summary.id,
                                                title = summary.title,
                                                kind = summary.kind
                                            )
                                        }
                                    },
                                    onOpenRelatedTitle = { relProvider, relId ->
                                        LaterboxPlaybackBridge.activePlayer?.let { player ->
                                            moviePlayerViewModel.reportPlaybackExit(
                                                positionMs = player.currentPosition,
                                                durationMs = player.duration
                                            )
                                        }
                                        LaterboxPlaybackBridge.stopAndDetach(applicationContext)
                                        val detailIntent = Intent(this@PlayerActivity, MainActivity::class.java).apply {
                                            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                            putExtra(
                                                MainActivity.EXTRA_OPEN_DESTINATION,
                                                "movies/detail/$relProvider/$relId"
                                            )
                                        }
                                        startActivity(detailIntent)
                                        finish()
                                    },
                                    introSkipEnabled = container.remoteConfigManager.isFeatureEnabled(
                                        com.laterbox.app.ai.RemoteCapabilities.KEY_PLAYER_INTRO_SKIP,
                                        defaultValue = true
                                    ),
                                    introDbEnabled = container.remoteConfigManager.isFeatureEnabled(
                                        com.laterbox.app.ai.RemoteCapabilities.KEY_SEGMENTS_INTRODB,
                                        defaultValue = true
                                    ),
                                    skipDbEnabled = container.remoteConfigManager.isFeatureEnabled(
                                        com.laterbox.app.ai.RemoteCapabilities.KEY_SEGMENTS_SKIPDB,
                                        defaultValue = true
                                    )
                                )
                            }
                        }
                        null -> Unit
                    }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val resolved = resolveTargetFromIntent(intent) ?: return
        val current = launchTargetState.value
        if (resolved != current) {
            // Single active playback session: reset PiP dismissal state so expanding from PiP
            // to fullscreen does not misclassify the PiP exit as dismissal, and swap media in-place
            // on the single shared player owner under a fresh generation token.
            pipLifecycleTracker.onMediaReplaced()
            isInPictureInPictureModeState.value = false
            ownedSessionGeneration = LaterboxPlaybackBridge.prepareMediaReplacement(resolved)
            launchTargetState.value = resolved
        } else {
            // Reopening the same active title from PiP or mini-player -> ensure PiP tracker knows
            // we are returning to fullscreen.
            if (isInPictureInPictureModeState.value) {
                pipLifecycleTracker.onMediaReplaced()
            }
            LaterboxPlaybackBridge.exitMiniPlayerToFullscreen()
        }
    }

    override fun onStart() {
        super.onStart()
        pipLifecycleTracker.onStarted()
    }

    override fun onResume() {
        super.onResume()
        val currentlyInPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        isInPictureInPictureModeState.value = currentlyInPip
        LaterboxPlaybackBridge.setInPictureInPicture(currentlyInPip)
        pipLifecycleTracker.onResumed(currentlyInPip)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !isFinishing &&
            !isChangingConfigurations &&
            !isInPictureInPictureMode &&
            LaterboxPlaybackBridge.canEnterPipOnUserLeave(
                context = this,
                isAlreadyInPip = isInPictureInPictureMode,
                isFinishing = isFinishing
            )
        ) {
            enterNativePipFromPlayer()
        }
    }

    private fun enterNativePipFromPlayer(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (isFinishing || isDestroyed || isChangingConfigurations || isInPictureInPictureMode) {
            return false
        }
        val player = LaterboxPlaybackBridge.activePlayer
        val videoSize = runCatching { player?.videoSize }.getOrNull()
        val aspectRatio = if (videoSize != null && videoSize.width > 0 && videoSize.height > 0) {
            Rational(videoSize.width, videoSize.height)
        } else {
            Rational(16, 9)
        }
        return LaterboxPipController.tryEnterPictureInPicture(
            activity = this,
            isPlaying = true,
            doubleTapSeekSeconds = LaterboxPlaybackBridge.activeDoubleTapSeekSeconds,
            aspectRatio = aspectRatio
        )
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPictureInPictureModeState.value = isInPictureInPictureMode
        LaterboxPlaybackBridge.setInPictureInPicture(isInPictureInPictureMode)
        val pipAction = pipLifecycleTracker.evaluateOnPipModeChanged(
            nowInPip = isInPictureInPictureMode,
            isChangingConfigurations = isChangingConfigurations,
            isRetainedForMiniPlayer = LaterboxPlaybackBridge.isRetainedForMiniPlayer
        )
        if (pipAction == PipStopAction.STOP_PLAYBACK_AND_FINISH) {
            stopPlaybackAndFinishFromPipDismissal()
        }
    }

    override fun onStop() {
        super.onStop()
        val currentlyInPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        val stopAction = pipLifecycleTracker.evaluateOnStop(
            isCurrentlyInPip = currentlyInPip,
            isChangingConfigurations = isChangingConfigurations,
            isRetainedForMiniPlayer = LaterboxPlaybackBridge.isRetainedForMiniPlayer
        )
        if (stopAction == PipStopAction.STOP_PLAYBACK_AND_FINISH) {
            stopPlaybackAndFinishFromPipDismissal()
        }
    }

    private fun stopPlaybackAndFinishFromPipDismissal() {
        LaterboxPipController.disableAutoEnterPip(this)
        LaterboxPlaybackBridge.setInPictureInPicture(false)
        LaterboxPlaybackBridge.persistCurrentProgress()
        LaterboxPlaybackBridge.stopAndDetachIfGenerationMatches(applicationContext, ownedSessionGeneration)
        if (!isFinishing) {
            finish()
        }
    }

    override fun onDestroy() {
        if (isPipReceiverRegistered) {
            runCatching { unregisterReceiver(pipActionReceiver) }
            isPipReceiverRegistered = false
        }
        if (!isChangingConfigurations) {
            LaterboxPlaybackBridge.setInPictureInPicture(false)
        }
        if (isFinishing && !isChangingConfigurations && !LaterboxPlaybackBridge.isRetainedForMiniPlayer) {
            LaterboxPlaybackBridge.stopAndDetachIfGenerationMatches(applicationContext, ownedSessionGeneration)
        }
        super.onDestroy()
    }

    private fun finishToMainWithMiniPlayer() {
        LaterboxPipController.disableAutoEnterPip(this)
        pipLifecycleTracker.onTransitionToMiniPlayer()
        LaterboxPlaybackBridge.setInPictureInPicture(false)
        if (isTaskRoot) {
            val mainIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            startActivity(mainIntent)
        }
        finish()
    }

    private fun resolveTargetFromIntent(intent: Intent?): PlaybackSessionTarget? {
        if (intent == null) return LaterboxPlaybackBridge.activeTarget
        return when (intent.getStringExtra(EXTRA_MODE)) {
            MODE_REOPEN -> LaterboxPlaybackBridge.activeTarget
            MODE_LOCAL_VIDEO -> {
                val assetId = intent.getStringExtra(EXTRA_LOCAL_ASSET_ID).orEmpty()
                if (assetId.isNotBlank()) PlaybackSessionTarget.LocalVideo(assetId) else null
            }
            MODE_STREAM -> {
                val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID).orEmpty()
                val titleId = intent.getStringExtra(EXTRA_TITLE_ID).orEmpty()
                if (providerId.isBlank() || titleId.isBlank()) return null
                val rawSeason = intent.getIntExtra(EXTRA_SEASON, -1)
                val rawEpisode = intent.getIntExtra(EXTRA_EPISODE, -1)
                PlaybackSessionTarget.MovieStream(
                    providerId = providerId,
                    titleId = titleId,
                    seasonNumber = rawSeason.takeIf { it > 0 },
                    episodeNumber = rawEpisode.takeIf { it > 0 }
                )
            }
            else -> LaterboxPlaybackBridge.activeTarget
        }
    }

    companion object {
        private const val EXTRA_MODE = "com.laterbox.app.player.MODE"
        private const val MODE_STREAM = "stream"
        private const val MODE_LOCAL_VIDEO = "local_video"
        private const val MODE_REOPEN = "reopen"

        private const val EXTRA_PROVIDER_ID = "com.laterbox.app.player.PROVIDER_ID"
        private const val EXTRA_TITLE_ID = "com.laterbox.app.player.TITLE_ID"
        private const val EXTRA_SEASON = "com.laterbox.app.player.SEASON"
        private const val EXTRA_EPISODE = "com.laterbox.app.player.EPISODE"
        private const val EXTRA_LOCAL_ASSET_ID = "com.laterbox.app.player.LOCAL_ASSET_ID"

        fun createStreamIntent(
            context: Context,
            providerId: String,
            titleId: String,
            seasonNumber: Int? = null,
            episodeNumber: Int? = null
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra(EXTRA_MODE, MODE_STREAM)
            putExtra(EXTRA_PROVIDER_ID, providerId)
            putExtra(EXTRA_TITLE_ID, titleId)
            putExtra(EXTRA_SEASON, seasonNumber ?: -1)
            putExtra(EXTRA_EPISODE, episodeNumber ?: -1)
        }

        fun createLocalVideoIntent(
            context: Context,
            assetId: String
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra(EXTRA_MODE, MODE_LOCAL_VIDEO)
            putExtra(EXTRA_LOCAL_ASSET_ID, assetId)
        }

        fun createReopenIntent(context: Context): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                putExtra(EXTRA_MODE, MODE_REOPEN)
            }
    }
}
