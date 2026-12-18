package com.laterbox.app.movies.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.laterbox.app.data.preferences.SubtitleStyleConfig
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.movies.data.download.MoviesDownloadBridge
import com.laterbox.app.movies.data.provider.MovieBoxApiException
import com.laterbox.app.movies.domain.model.AudioDubInfo
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.PlaybackMarkerWindow
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.network.CdnFailureDomainResolver
import com.laterbox.app.network.RetryAfterParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class PlayerPlaybackPreferences(
    val doubleTapSeekSeconds: Int = 10,
    val swipeToSeekEnabled: Boolean = true,
    val swipeSeekSensitivity: Float = 1.0f,
    val brightnessGestureEnabled: Boolean = true,
    val volumeGestureEnabled: Boolean = true,
    val autoplayNextEpisode: Boolean = true,
    val autoplayCountdownSeconds: Int = 10,
    val showSkipButtons: Boolean = true,
    val autoSkipIntro: Boolean = false,
    val autoSkipCredits: Boolean = false,
    val defaultQualityHeight: Int = 720,
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    val ambientModeEnabled: Boolean = false
)

enum class NextEpisodeThumbnailSource {
    EPISODE_STILL,
    LOCAL_FRAME,
    SERIES_POSTER,
    NONE
}

data class NextEpisodePreview(
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val episodeLabel: String,
    val thumbnailUrl: String?,
    val targetKey: String = "",
    val thumbnailSource: NextEpisodeThumbnailSource = if (thumbnailUrl.isNullOrBlank()) {
        NextEpisodeThumbnailSource.NONE
    } else {
        NextEpisodeThumbnailSource.SERIES_POSTER
    }
)

data class MoviePlayerUiState(
    val isLoading: Boolean = true,
    val resolution: PlaybackResolution? = null,
    val selectedSource: PlaybackSource? = null,
    val selectedSubtitleTrack: SubtitleTrack? = null,
    val startPositionMs: Long = 0L,
    val summary: MovieTitleSummary? = null,
    val activeTitleId: String = "",
    val availableDubs: List<AudioDubInfo> = emptyList(),
    val seasons: List<SeasonSummary> = emptyList(),
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeLabel: String? = null,
    val episodeArtworkUrl: String? = null,
    val nextEpisodePreview: NextEpisodePreview? = null,
    val relatedTitles: List<MovieTitleSummary> = emptyList(),
    val playbackPreferences: PlayerPlaybackPreferences = PlayerPlaybackPreferences(),
    val preferredAudioLanguage: String? = null,
    val isPlayingOffline: Boolean = false,
    val introWindow: PlaybackMarkerWindow? = null,
    val recapWindow: PlaybackMarkerWindow? = null,
    val isEnqueuingDownload: Boolean = false,
    val downloadStatusMessage: String? = null,
    val errorMessage: String? = null,
    val failedSourceUrls: Set<String> = emptySet(),
    val hasAttemptedStreamRefresh: Boolean = false,
    val fallbackDubLabel: String? = null,
    val playbackNoticeMessage: String? = null,
    val segmentMarkers: com.laterbox.app.intelligence.model.TitleSegmentMarkers? = null,
    val activeLocalAssetId: String? = null,
    val activeLocalSourceRef: String? = null,
    val isGenericLocalVideo: Boolean = false,
    val remoteOptionsLoading: Boolean = false,
    val remoteOptionsError: String? = null,
    val remoteSources: List<PlaybackSource> = emptyList(),
    val remoteSubtitles: List<SubtitleTrack> = emptyList(),
    val downloadingSubtitleUrls: Set<String> = emptySet(),
    val failedSubtitleCount: Int = 0,
    val isRetryingSubtitles: Boolean = false,
    val nextEpisodeLocalAssetId: String? = null,
    val isTransitioningNextEpisode: Boolean = false,
    val transitioningEpisodeLabel: String? = null,
    val playbackReaction: com.laterbox.app.data.local.entity.TitleReaction? = null
) {
    val episodeKey: String
        get() = "${activeTitleId}:${seasonNumber ?: 0}:${episodeNumber ?: 0}"

    val allQualitySources: List<PlaybackSource>
        get() {
            val primary = (resolution as? PlaybackResolution.Available)?.sources.orEmpty()
            if (remoteSources.isEmpty()) return primary
            val seen = LinkedHashSet<String>(primary.size + remoteSources.size)
            val merged = ArrayList<PlaybackSource>(primary.size + remoteSources.size)
            for (src in primary) {
                val key = src.url.trim().ifBlank { src.id }
                if (seen.add(key)) merged.add(src)
            }
            for (src in remoteSources) {
                val key = src.url.trim().ifBlank { src.id }
                if (seen.add(key)) merged.add(src)
            }
            return merged
        }

    val nextEpisodeTarget: Pair<Int, Int>?
        get() {
            val s = seasonNumber ?: return null
            val e = episodeNumber ?: return null
            if (seasons.isNotEmpty()) {
                val ordered = seasons.sortedBy { it.seasonNumber }
                val currentIdx = ordered.indexOfFirst { it.seasonNumber == s }
                if (currentIdx >= 0) {
                    val currentSeason = ordered[currentIdx]
                    if (currentSeason.episodeCount > 0 && e < currentSeason.episodeCount) {
                        return s to (e + 1)
                    }
                    val nextSeason = ordered.getOrNull(currentIdx + 1)
                    if (nextSeason != null && (nextSeason.episodeCount <= 0 || nextSeason.episodeCount >= 1)) {
                        return nextSeason.seasonNumber to 1
                    }
                    return null
                }
            }
            return nextEpisodePreview?.let { it.seasonNumber to it.episodeNumber }
        }
}

class MoviePlayerViewModel(
    private val moviesRepository: MoviesRepository,
    private val moviesDownloadBridge: MoviesDownloadBridge? = null,
    private val userPreferencesRepository: UserPreferencesRepository? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val intelligenceSignalLogger: com.laterbox.app.intelligence.IntelligenceSignalLogger? = null,
    private val subtitleDownloadManager: com.laterbox.app.movies.data.download.SubtitleDownloadManager? = null,
    private val mediaRepository: com.laterbox.app.media.domain.repository.MediaRepository? = null,
    private val downloadPlaybackProgressDao: com.laterbox.app.media.data.db.dao.DownloadPlaybackProgressDao? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(MoviePlayerUiState())
    val uiState: StateFlow<MoviePlayerUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var nextEpisodeTransitionJob: Job? = null
    private var inFlightNextEpisodeKey: String? = null
    private var segmentsJob: Job? = null
    private var remoteDiscoveryJob: Job? = null
    private var loadedKey: String? = null
    private var loadedSegmentsKey: String? = null
    private var activeProviderId: String = ""
    private val playbackSessionGen = java.util.concurrent.atomic.AtomicLong(0L)
    private val rateLimitedDomainsUntilMs = ConcurrentHashMap<String, Long>()
    private val failedSourceAuthFingerprints = ConcurrentHashMap<String, String>()
    private val loggedStartKeys = mutableSetOf<String>()
    private val loggedEarlyExitKeys = mutableSetOf<String>()
    private val lastSavedPositionByEpisode = ConcurrentHashMap<String, Pair<Long, Long>>()

    init {
        userPreferencesRepository?.let { prefsRepo ->
            viewModelScope.launch {
                prefsRepo.userPreferencesFlow.collect { prefs ->
                    val mapped = PlayerPlaybackPreferences(
                        doubleTapSeekSeconds = prefs.moviesDoubleTapSeekSeconds,
                        swipeToSeekEnabled = prefs.moviesSwipeToSeekEnabled,
                        swipeSeekSensitivity = prefs.moviesSwipeSeekSensitivity,
                        brightnessGestureEnabled = prefs.moviesBrightnessGestureEnabled,
                        volumeGestureEnabled = prefs.moviesVolumeGestureEnabled,
                        autoplayNextEpisode = prefs.moviesAutoplayNextEpisode,
                        autoplayCountdownSeconds = prefs.moviesAutoplayCountdownSeconds,
                        showSkipButtons = prefs.moviesShowSkipButtons,
                        autoSkipIntro = prefs.moviesAutoSkipIntro,
                        autoSkipCredits = prefs.moviesAutoSkipCredits,
                        defaultQualityHeight = prefs.moviesDefaultQualityHeight,
                        subtitleStyle = prefs.toSubtitleStyleConfig(),
                        ambientModeEnabled = prefs.moviesAmbientModeEnabled
                    )
                    _uiState.update { it.copy(playbackPreferences = mapped) }
                }
            }
        }
    }

    fun updateSubtitleStyle(config: SubtitleStyleConfig) {
        _uiState.update {
            it.copy(playbackPreferences = it.playbackPreferences.copy(subtitleStyle = config))
        }
        userPreferencesRepository?.let { repo ->
            viewModelScope.launch {
                repo.setSubtitleStyleConfig(config)
            }
        }
    }

    private var reactionObserveJob: kotlinx.coroutines.Job? = null

    private fun observePlaybackReactionFor(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ) {
        reactionObserveJob?.cancel()
        _uiState.update { it.copy(playbackReaction = null) }
        if (titleId.isBlank()) return
        reactionObserveJob = viewModelScope.launch {
            moviesRepository.observePlaybackReaction(
                providerId = providerId,
                titleId = titleId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber
            ).collect { reaction ->
                _uiState.update { it.copy(playbackReaction = reaction) }
            }
        }
    }

    fun togglePlaybackReaction(
        target: com.laterbox.app.data.local.entity.TitleReaction,
        positionMs: Long,
        durationMs: Long
    ) {
        val state = _uiState.value
        val summary = state.summary ?: return
        if (state.isGenericLocalVideo) return
        val nextReaction = if (state.playbackReaction == target) null else target
        val epTag = if (state.seasonNumber != null && state.episodeNumber != null) {
            " S${state.seasonNumber}·E${state.episodeNumber}"
        } else {
            ""
        }
        val notice = when (nextReaction) {
            com.laterbox.app.data.local.entity.TitleReaction.LIKE -> "Liked$epTag"
            com.laterbox.app.data.local.entity.TitleReaction.DISLIKE -> "Disliked$epTag"
            null -> "Feedback cleared"
        }
        _uiState.update { it.copy(playbackReaction = nextReaction, playbackNoticeMessage = notice) }
        viewModelScope.launch {
            moviesRepository.setPlaybackReaction(
                item = summary,
                reaction = nextReaction,
                seasonNumber = state.seasonNumber,
                episodeNumber = state.episodeNumber,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L)
            )
        }
    }

    fun setAmbientModeEnabled(enabled: Boolean) {
        _uiState.update {
            it.copy(playbackPreferences = it.playbackPreferences.copy(ambientModeEnabled = enabled))
        }
        userPreferencesRepository?.let { repo ->
            viewModelScope.launch {
                repo.setMoviesAmbientModeEnabled(enabled)
            }
        }
    }

    fun load(
        providerId: String,
        titleId: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        forceReload: Boolean = false,
        preResolvedAvailable: PlaybackResolution.Available? = null
    ) {
        observePlaybackReactionFor(providerId, titleId, seasonNumber, episodeNumber)
        val key = "$providerId:$titleId:${seasonNumber ?: 0}:${episodeNumber ?: 0}"
        val activeStreamTarget = com.laterbox.app.movies.playback.LaterboxPlaybackBridge.activeTarget
            as? com.laterbox.app.movies.playback.PlaybackSessionTarget.MovieStream
        val matchesActiveBridgeSession = activeStreamTarget != null &&
            com.laterbox.app.movies.playback.LaterboxPlaybackBridge.activePlayer != null &&
            activeStreamTarget.providerId == providerId &&
            activeStreamTarget.titleId == titleId &&
            activeStreamTarget.seasonNumber == seasonNumber &&
            activeStreamTarget.episodeNumber == episodeNumber
        if (!forceReload && matchesActiveBridgeSession) {
            val cached = com.laterbox.app.movies.playback.LaterboxPlaybackBridge
                .getCachedPlayerUiState<MoviePlayerUiState>(key)
            if (cached != null && cached.resolution is PlaybackResolution.Available) {
                loadedKey = key
                activeProviderId = providerId
                _uiState.value = cached.copy(
                    playbackPreferences = _uiState.value.playbackPreferences,
                    isTransitioningNextEpisode = false,
                    transitioningEpisodeLabel = null
                )
                return
            }
        }
        if (!forceReload && loadedKey == key && _uiState.value.resolution != null) return
        loadedKey = key
        activeProviderId = providerId
        rateLimitedDomainsUntilMs.clear()
        failedSourceAuthFingerprints.clear()

        val mySessionGen = playbackSessionGen.incrementAndGet()
        loadJob?.cancel()
        nextEpisodeTransitionJob?.cancel()
        nextEpisodeTransitionJob = null
        inFlightNextEpisodeKey = null
        segmentsJob?.cancel()
        remoteDiscoveryJob?.cancel()
        loadedSegmentsKey = null

        val previousState = _uiState.value
        val sameSeriesTransition = previousState.summary != null &&
            (previousState.activeTitleId == titleId || previousState.summary.id == titleId) &&
            previousState.summary.providerId == providerId
        val preservedSummary = if (sameSeriesTransition) previousState.summary else null
        val preservedSeasons = if (sameSeriesTransition) previousState.seasons else emptyList()
        val preservedDubs = if (sameSeriesTransition) previousState.availableDubs else emptyList()
        val epLabelImmediate = if (seasonNumber != null && episodeNumber != null) {
            "S$seasonNumber · E$episodeNumber"
        } else null

        _uiState.update {
            MoviePlayerUiState(
                isLoading = true,
                activeTitleId = titleId,
                summary = preservedSummary,
                seasons = preservedSeasons,
                availableDubs = preservedDubs,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeLabel = epLabelImmediate,
                nextEpisodePreview = null,
                nextEpisodeLocalAssetId = null,
                playbackPreferences = it.playbackPreferences,
                isTransitioningNextEpisode = false,
                transitioningEpisodeLabel = null
            )
        }
        loadJob = viewModelScope.launch {
            val (currentPrefs, seriesPrefs, fastOfflineAsset) = coroutineScope {
                val prefsDeferred = async {
                    userPreferencesRepository?.userPreferencesFlow?.firstOrNull()?.let { prefs ->
                        PlayerPlaybackPreferences(
                            doubleTapSeekSeconds = prefs.moviesDoubleTapSeekSeconds,
                            swipeToSeekEnabled = prefs.moviesSwipeToSeekEnabled,
                            swipeSeekSensitivity = prefs.moviesSwipeSeekSensitivity,
                            brightnessGestureEnabled = prefs.moviesBrightnessGestureEnabled,
                            volumeGestureEnabled = prefs.moviesVolumeGestureEnabled,
                            autoplayNextEpisode = prefs.moviesAutoplayNextEpisode,
                            autoplayCountdownSeconds = prefs.moviesAutoplayCountdownSeconds,
                            showSkipButtons = prefs.moviesShowSkipButtons,
                            autoSkipIntro = prefs.moviesAutoSkipIntro,
                            autoSkipCredits = prefs.moviesAutoSkipCredits,
                            defaultQualityHeight = prefs.moviesDefaultQualityHeight,
                            subtitleStyle = prefs.toSubtitleStyleConfig(),
                            ambientModeEnabled = prefs.moviesAmbientModeEnabled
                        )
                    } ?: _uiState.value.playbackPreferences
                }
                val seriesPrefsDeferred = async {
                    moviesRepository.getSeriesPreferences(providerId, titleId)
                }
                val offlineAssetDeferred = async {
                    moviesRepository.findOfflineEpisodeAsset(
                        providerId = providerId,
                        titleId = titleId,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber
                    )
                }
                Triple(prefsDeferred.await(), seriesPrefsDeferred.await(), offlineAssetDeferred.await())
            }

            loadedSegmentsKey = null
            _uiState.update {
                it.copy(
                    playbackPreferences = currentPrefs,
                    segmentMarkers = null,
                    introWindow = null,
                    recapWindow = null
                )
            }
            if (fastOfflineAsset != null) {
                val fastDetails = moviesRepository.getCachedDetailsFast(providerId, titleId)?.details
                val offlineResult = moviesRepository.resolvePlayback(providerId, titleId, seasonNumber, episodeNumber)
                val offlineAvailable = offlineResult.getOrNull() as? PlaybackResolution.Available
                if (offlineAvailable != null) {
                    val details = fastDetails
                    val defaultSource = pickPreferredSource(
                        sources = offlineAvailable.sources,
                        preferredQualityHeight = currentPrefs.defaultQualityHeight
                    )
                    val defaultSub = when {
                        seriesPrefs?.subtitlesDisabled == true -> null
                        !seriesPrefs?.preferredSubtitleLanguage.isNullOrBlank() -> {
                            val prefSub = seriesPrefs!!.preferredSubtitleLanguage!!
                            offlineAvailable.subtitles.firstOrNull {
                                it.languageCode.equals(prefSub, ignoreCase = true) ||
                                    it.language.equals(prefSub, ignoreCase = true)
                            } ?: offlineAvailable.subtitles.firstOrNull {
                                it.languageCode.equals("en", ignoreCase = true)
                            } ?: offlineAvailable.subtitles.firstOrNull()
                        }
                        else -> offlineAvailable.subtitles.firstOrNull {
                            it.languageCode.equals("en", ignoreCase = true)
                        } ?: offlineAvailable.subtitles.firstOrNull()
                    }
                    val cachedSummary = moviesRepository.getCachedSummary(providerId, titleId)
                    val baseSummary = details?.summary ?: cachedSummary ?: MovieTitleSummary(
                        id = titleId,
                        providerId = providerId,
                        kind = if (seasonNumber != null) MediaKind.TV_SERIES else MediaKind.MOVIE,
                        title = offlineAvailable.title,
                        sourceBadge = offlineAvailable.sourceBadge,
                        isPlayableHint = true
                    )
                    val summary = if (baseSummary.imdbId.isNullOrBlank() && !cachedSummary?.imdbId.isNullOrBlank()) {
                        baseSummary.copy(imdbId = cachedSummary?.imdbId)
                    } else {
                        baseSummary
                    }
                    val epLabel = if (seasonNumber != null && episodeNumber != null) {
                        "S${seasonNumber} · E${episodeNumber}"
                    } else null
                    val nextTarget = computeNextEpisodeTarget(
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        seasons = details?.seasons.orEmpty()
                    )
                    val nextPreview = nextTarget?.let { target ->
                        val (thumbUrl, thumbSrc) = resolveNextEpisodeThumbnail(
                            nextEpisodeStillUrl = null,
                            currentEpisodeStillUrl = null,
                            nextLocalThumbnailPath = null,
                            currentLocalThumbnailPath = null,
                            seriesPosterUrl = summary.posterUrl
                        )
                        NextEpisodePreview(
                            seasonNumber = target.first,
                            episodeNumber = target.second,
                            title = "Episode ${target.second}",
                            episodeLabel = "S${target.first} · E${target.second}",
                            thumbnailUrl = thumbUrl,
                            targetKey = "${summary.providerId}:${summary.id}:S${target.first}:E${target.second}",
                            thumbnailSource = thumbSrc
                        )
                    }
                    val failedSubCount = subtitleDownloadManager
                        ?.getSubtitleSummary(fastOfflineAsset.assetId)
                        ?.failedCount
                        ?: 0
                    val sourceRefBuilt = com.laterbox.app.movies.data.download.MoviesDownloadBridge.buildSourceRef(
                        providerId = providerId,
                        titleId = titleId,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        qualityLabel = fastOfflineAsset.qualityLabel ?: "720p"
                    )
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            resolution = offlineAvailable,
                            selectedSource = defaultSource,
                            selectedSubtitleTrack = defaultSub,
                            startPositionMs = offlineAvailable.startPositionMs,
                            summary = summary,
                            activeTitleId = titleId,
                            availableDubs = details?.audioDubs.orEmpty(),
                            seasons = details?.seasons.orEmpty(),
                            episodeLabel = epLabel,
                            episodeArtworkUrl = null,
                            nextEpisodePreview = nextPreview,
                            relatedTitles = details?.relatedTitles.orEmpty().take(8),
                            preferredAudioLanguage = seriesPrefs?.preferredAudioLanguage,
                            isPlayingOffline = defaultSource?.isOfflineLocal == true,
                            introWindow = offlineAvailable.introWindow,
                            recapWindow = offlineAvailable.recapWindow,
                            errorMessage = null,
                            activeLocalAssetId = fastOfflineAsset.assetId,
                            activeLocalSourceRef = sourceRefBuilt,
                            isGenericLocalVideo = false,
                            failedSubtitleCount = failedSubCount
                        )
                    }
                    prefetchRemoteOptionsForOfflineSession(
                        sessionGen = mySessionGen,
                        providerId = providerId,
                        titleId = titleId,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        localAssetId = fastOfflineAsset.assetId
                    )
                    if (defaultSource?.isOfflineLocal == true) {
                        viewModelScope.launch {
                            intelligenceSignalLogger?.logOfflinePlaybackStarted(
                                summary = summary,
                                seasonNumber = seasonNumber,
                                episodeNumber = episodeNumber
                            )
                        }
                    }
                    return@launch
                }
            }

            val hasPreferredDubLang = !seriesPrefs?.preferredAudioLanguage.isNullOrBlank()
            val effectiveTitleId: String
            val preferredDubRef: String?
            val details: MediaDetails?
            val result: Result<PlaybackResolution>
            var pendingDetailsDeferred: kotlinx.coroutines.Deferred<MediaDetails?>? = null

            if (preResolvedAvailable != null) {
                preferredDubRef = null
                effectiveTitleId = titleId
                details = moviesRepository.getCachedDetailsFast(providerId, titleId)?.details
                    ?: preservedSummary?.let {
                        MediaDetails(
                            summary = it,
                            fullDescription = it.summary.orEmpty(),
                            seasons = preservedSeasons,
                            audioDubs = preservedDubs
                        )
                    }
                result = Result.success(preResolvedAvailable)
            } else if (!hasPreferredDubLang) {
                // Fast path: check in-memory/Room cached details immediately; never block ExoPlayer
                // stream startup on a slow network getDetails() round-trip when resolvePlayback() finishes first.
                val cachedDetails = moviesRepository.getCachedDetailsFast(providerId, titleId)?.details
                    ?: if (sameSeriesTransition && preservedSeasons.isNotEmpty()) {
                        preservedSummary?.let {
                            MediaDetails(
                                summary = it,
                                fullDescription = it.summary.orEmpty(),
                                seasons = preservedSeasons,
                                audioDubs = preservedDubs
                            )
                        }
                    } else {
                        null
                    }
                if (cachedDetails != null) {
                    preferredDubRef = null
                    effectiveTitleId = titleId
                    details = cachedDetails
                    result = moviesRepository.resolvePlayback(providerId, titleId, seasonNumber, episodeNumber)
                } else {
                    val detailsJob = viewModelScope.async {
                        runCatching {
                            moviesRepository.getDetails(providerId, titleId, forceRefresh = false).getOrNull()
                        }.getOrNull()
                    }
                    val loadedResult = moviesRepository.resolvePlayback(providerId, titleId, seasonNumber, episodeNumber)
                    preferredDubRef = null
                    effectiveTitleId = titleId
                    if (detailsJob.isCompleted) {
                        details = detailsJob.await()
                    } else {
                        details = null
                        pendingDetailsDeferred = detailsJob
                    }
                    result = loadedResult
                }
            } else {
                val initialDetails = moviesRepository.getDetails(providerId, titleId, forceRefresh = false).getOrNull()
                preferredDubRef = seriesPrefs?.preferredAudioLanguage?.takeIf { it.isNotBlank() }?.let { prefLang ->
                    initialDetails?.audioDubs?.firstOrNull { dub ->
                        !dub.referenceId.isNullOrBlank() &&
                            dub.referenceId != titleId &&
                            (dub.language.equals(prefLang, ignoreCase = true) ||
                                dub.label.equals(prefLang, ignoreCase = true))
                    }?.referenceId
                }
                effectiveTitleId = preferredDubRef ?: titleId
                if (preferredDubRef != null) {
                    val (dubDetails, dubResult) = coroutineScope {
                        val detailsDeferred = async {
                            moviesRepository.getDetails(providerId, effectiveTitleId, forceRefresh = false).getOrNull()
                                ?: initialDetails
                        }
                        val playbackDeferred = async {
                            moviesRepository.resolvePlayback(providerId, effectiveTitleId, seasonNumber, episodeNumber)
                        }
                        detailsDeferred.await() to playbackDeferred.await()
                    }
                    details = dubDetails
                    result = dubResult
                } else {
                    details = initialDetails
                    result = moviesRepository.resolvePlayback(providerId, effectiveTitleId, seasonNumber, episodeNumber)
                }
            }

            result.fold(
                onSuccess = { resolution ->
                    when (resolution) {
                        is PlaybackResolution.Available -> {
                            val defaultSource = pickPreferredSource(
                                sources = resolution.sources,
                                preferredQualityHeight = currentPrefs.defaultQualityHeight
                            )
                            val fallbackDub = resolution.fallbackDubLabel
                                ?.takeIf { it.isNotBlank() && preferredDubRef == null }
                            val defaultSub = when {
                                seriesPrefs?.subtitlesDisabled == true -> null
                                !seriesPrefs?.preferredSubtitleLanguage.isNullOrBlank() -> {
                                    val prefSub = seriesPrefs!!.preferredSubtitleLanguage!!
                                    resolution.subtitles.firstOrNull {
                                        it.languageCode.equals(prefSub, ignoreCase = true) ||
                                            it.language.equals(prefSub, ignoreCase = true)
                                    } ?: resolution.subtitles.firstOrNull {
                                        it.languageCode.equals("en", ignoreCase = true)
                                    } ?: resolution.subtitles.firstOrNull()
                                }
                                else -> resolution.subtitles.firstOrNull {
                                    it.languageCode.equals("en", ignoreCase = true)
                                } ?: resolution.subtitles.firstOrNull()
                            }
                            val summary = details?.summary ?: MovieTitleSummary(
                                id = effectiveTitleId,
                                providerId = providerId,
                                kind = if (seasonNumber != null) MediaKind.TV_SERIES else MediaKind.MOVIE,
                                title = resolution.title,
                                sourceBadge = resolution.sourceBadge,
                                isPlayableHint = true
                            )
                            val epLabel = if (seasonNumber != null && episodeNumber != null) {
                                "S${seasonNumber} · E${episodeNumber}"
                            } else null

                            val nextTarget = computeNextEpisodeTarget(
                                seasonNumber = seasonNumber,
                                episodeNumber = episodeNumber,
                                seasons = details?.seasons.orEmpty()
                            )
                            val initialNextPreview = nextTarget?.let { (nextS, nextE) ->
                                val (thumbUrl, thumbSrc) = resolveNextEpisodeThumbnail(
                                    nextEpisodeStillUrl = null,
                                    currentEpisodeStillUrl = null,
                                    nextLocalThumbnailPath = null,
                                    currentLocalThumbnailPath = null,
                                    seriesPosterUrl = summary.posterUrl
                                )
                                NextEpisodePreview(
                                    seasonNumber = nextS,
                                    episodeNumber = nextE,
                                    title = "Episode $nextE",
                                    episodeLabel = "S$nextS · E$nextE",
                                    thumbnailUrl = thumbUrl,
                                    targetKey = "${summary.providerId}:${summary.id}:S$nextS:E$nextE",
                                    thumbnailSource = thumbSrc
                                )
                            }

                            // Emit playback state immediately so ExoPlayer begins buffering without waiting for episode stills or slow details.
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    resolution = resolution,
                                    selectedSource = defaultSource,
                                    selectedSubtitleTrack = defaultSub,
                                    startPositionMs = resolution.startPositionMs,
                                    summary = summary,
                                    activeTitleId = effectiveTitleId,
                                    availableDubs = details?.audioDubs.orEmpty(),
                                    seasons = details?.seasons.orEmpty(),
                                    episodeLabel = epLabel,
                                    episodeArtworkUrl = null,
                                    nextEpisodePreview = initialNextPreview,
                                    relatedTitles = details?.relatedTitles.orEmpty().take(8),
                                    preferredAudioLanguage = seriesPrefs?.preferredAudioLanguage,
                                    isPlayingOffline = defaultSource?.isOfflineLocal == true,
                                    introWindow = resolution.introWindow,
                                    recapWindow = resolution.recapWindow,
                                    errorMessage = null,
                                    fallbackDubLabel = fallbackDub,
                                    playbackNoticeMessage = fallbackDub?.let { label -> "Playing $label version" },
                                    isTransitioningNextEpisode = false,
                                    transitioningEpisodeLabel = null
                                )
                            }

                            // If details were still in flight when playback resolved, enrich non-blocking metadata asynchronously.
                            pendingDetailsDeferred?.let { deferredDetails ->
                                viewModelScope.launch {
                                    val enriched = runCatching { deferredDetails.await() }.getOrNull() ?: return@launch
                                    if (mySessionGen != playbackSessionGen.get()) return@launch
                                    val enrichedNextTarget = computeNextEpisodeTarget(
                                        seasonNumber = seasonNumber,
                                        episodeNumber = episodeNumber,
                                        seasons = enriched.seasons
                                    )
                                    val enrichedNextPreview = enrichedNextTarget?.let { (nextS, nextE) ->
                                        val nextSeasonEpisodes = runCatching {
                                            moviesRepository.getEpisodes(
                                                providerId = enriched.summary.providerId,
                                                seriesId = enriched.summary.id,
                                                seasonNumber = nextS
                                            ).getOrNull().orEmpty()
                                        }.getOrDefault(emptyList())
                                        val nextEpItem = nextSeasonEpisodes.firstOrNull { it.episodeNumber == nextE }
                                        val (thumbUrl, thumbSrc) = resolveNextEpisodeThumbnail(
                                            nextEpisodeStillUrl = nextEpItem?.stillUrl,
                                            currentEpisodeStillUrl = _uiState.value.episodeArtworkUrl,
                                            nextLocalThumbnailPath = null,
                                            currentLocalThumbnailPath = null,
                                            seriesPosterUrl = enriched.summary.posterUrl
                                        )
                                        NextEpisodePreview(
                                            seasonNumber = nextS,
                                            episodeNumber = nextE,
                                            title = nextEpItem?.title?.takeIf { it.isNotBlank() } ?: "Episode $nextE",
                                            episodeLabel = "S$nextS · E$nextE",
                                            thumbnailUrl = thumbUrl,
                                            targetKey = "${enriched.summary.providerId}:${enriched.summary.id}:S$nextS:E$nextE",
                                            thumbnailSource = thumbSrc
                                        )
                                    }
                                    _uiState.update { state ->
                                        if (mySessionGen != playbackSessionGen.get()) return@update state
                                        state.copy(
                                            summary = enriched.summary,
                                            availableDubs = enriched.audioDubs,
                                            seasons = enriched.seasons,
                                            relatedTitles = enriched.relatedTitles.take(8),
                                            nextEpisodePreview = enrichedNextPreview ?: state.nextEpisodePreview
                                        )
                                    }
                                }
                            }

                            // Enrich episode artwork & Up-Next preview in the background without stalling playback start.
                            if ((seasonNumber != null && episodeNumber != null) || nextTarget != null) {
                                viewModelScope.launch {
                                    if (mySessionGen != playbackSessionGen.get()) return@launch
                                    val currentSeasonEpisodes = if (seasonNumber != null && episodeNumber != null) {
                                        runCatching {
                                            moviesRepository.getEpisodes(
                                                providerId = summary.providerId,
                                                seriesId = summary.id,
                                                seasonNumber = seasonNumber
                                            ).getOrNull().orEmpty()
                                        }.getOrDefault(emptyList())
                                    } else {
                                        emptyList()
                                    }
                                    val currentEpArtworkUrl = if (episodeNumber != null) {
                                        currentSeasonEpisodes
                                            .firstOrNull { it.episodeNumber == episodeNumber }
                                            ?.stillUrl
                                            ?.takeIf { it.isNotBlank() }
                                    } else {
                                        null
                                    }
                                    val enrichedNextPreview = if (nextTarget != null) {
                                        val nextSeasonEpisodes = if (nextTarget.first == seasonNumber && currentSeasonEpisodes.isNotEmpty()) {
                                            currentSeasonEpisodes
                                        } else {
                                            runCatching {
                                                moviesRepository.getEpisodes(
                                                    providerId = summary.providerId,
                                                    seriesId = summary.id,
                                                    seasonNumber = nextTarget.first
                                                ).getOrNull().orEmpty()
                                            }.getOrDefault(emptyList())
                                        }
                                        val nextEpItem = nextSeasonEpisodes.firstOrNull { it.episodeNumber == nextTarget.second }
                                        val nextLocalAsset = runCatching {
                                            moviesRepository.findOfflineEpisodeAsset(
                                                summary.providerId,
                                                summary.id,
                                                nextTarget.first,
                                                nextTarget.second
                                            )
                                        }.getOrNull()
                                        val nextLocalThumb = nextLocalAsset?.assetId?.let { assetId ->
                                            runCatching {
                                                mediaRepository?.getAssetById(assetId)?.firstOrNull()?.let { asset ->
                                                    asset.thumbnailPath?.takeIf { it.isNotBlank() }
                                                        ?: asset.artworkUrl?.takeIf { it.isNotBlank() }
                                                }
                                            }.getOrNull()
                                        }
                                        val (thumbUrl, thumbSrc) = resolveNextEpisodeThumbnail(
                                            nextEpisodeStillUrl = nextEpItem?.stillUrl,
                                            currentEpisodeStillUrl = currentEpArtworkUrl,
                                            nextLocalThumbnailPath = nextLocalThumb,
                                            currentLocalThumbnailPath = null,
                                            seriesPosterUrl = summary.posterUrl
                                        )
                                        NextEpisodePreview(
                                            seasonNumber = nextTarget.first,
                                            episodeNumber = nextTarget.second,
                                            title = nextEpItem?.title?.takeIf { it.isNotBlank() }
                                                ?: "Episode ${nextTarget.second}",
                                            episodeLabel = "S${nextTarget.first} · E${nextTarget.second}",
                                            thumbnailUrl = thumbUrl,
                                            targetKey = "${summary.providerId}:${summary.id}:S${nextTarget.first}:E${nextTarget.second}",
                                            thumbnailSource = thumbSrc
                                        )
                                    } else {
                                        null
                                    }
                                    _uiState.update { state ->
                                        if (mySessionGen == playbackSessionGen.get() &&
                                            state.activeTitleId == effectiveTitleId &&
                                            state.episodeLabel == epLabel
                                        ) {
                                            state.copy(
                                                episodeArtworkUrl = currentEpArtworkUrl ?: state.episodeArtworkUrl,
                                                nextEpisodePreview = enrichedNextPreview ?: state.nextEpisodePreview
                                            )
                                        } else {
                                            state
                                        }
                                    }
                                }
                            }
                            if (summary != null) {
                                viewModelScope.launch {
                                    if (defaultSource?.isOfflineLocal == true) {
                                        intelligenceSignalLogger?.logOfflinePlaybackStarted(
                                            summary = summary,
                                            seasonNumber = seasonNumber,
                                            episodeNumber = episodeNumber
                                        )
                                    } else {
                                        intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                                            summary = summary,
                                            signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_PREPARED,
                                            positionMs = resolution.startPositionMs,
                                            seasonNumber = seasonNumber,
                                            episodeNumber = episodeNumber
                                        )
                                    }
                                }
                            }
                        }
                        is PlaybackResolution.Unavailable -> {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    resolution = resolution,
                                    summary = details?.summary,
                                    activeTitleId = effectiveTitleId,
                                    availableDubs = details?.audioDubs.orEmpty(),
                                    seasons = details?.seasons.orEmpty(),
                                    relatedTitles = details?.relatedTitles.orEmpty().take(8),
                                    preferredAudioLanguage = seriesPrefs?.preferredAudioLanguage,
                                    isPlayingOffline = false,
                                    introWindow = null,
                                    recapWindow = null,
                                    errorMessage = null
                                )
                            }
                        }
                    }
                },
                onFailure = { error ->
                    val backendMsg = when {
                        error is MovieBoxApiException && error.httpCode == 429 -> {
                            val waitHint = error.retryAfterSeconds?.coerceIn(1L, 60L)
                            if (waitHint != null) {
                                "Laterbox is temporarily busy. Please try again in ${waitHint}s."
                            } else {
                                "Laterbox is temporarily busy. Please try again shortly."
                            }
                        }
                        else -> error.message?.takeIf { m -> m.isNotBlank() }
                            ?: "Unable to start playback right now."
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            activeTitleId = effectiveTitleId,
                            errorMessage = backendMsg
                        )
                    }
                }
            )
        }
    }

    /**
     * Unified entry point for local/downloaded video playback (from Downloads or Downloaded Series).
     * Starts local playback immediately without waiting on network, recovers Laterbox media
     * metadata from [asset.sourceRef], and asynchronously prefetches genuine online quality,
     * audio-dub, subtitle, and next-episode options without replacing the active local source.
     * Generic local videos without Laterbox metadata play cleanly without fake provider options.
     */
    fun loadLocalAsset(
        asset: com.laterbox.app.media.domain.model.MediaAsset,
        playbackUriString: String,
        displayTitle: String,
        fallbackSubtitles: List<SubtitleTrack>? = null,
        forceReload: Boolean = false
    ) {
        val key = "local:${asset.id}"
        if (!forceReload && loadedKey == key && _uiState.value.resolution != null) return
        loadedKey = key
        rateLimitedDomainsUntilMs.clear()
        failedSourceAuthFingerprints.clear()

        val mySessionGen = playbackSessionGen.incrementAndGet()
        loadJob?.cancel()
        segmentsJob?.cancel()
        remoteDiscoveryJob?.cancel()
        loadedSegmentsKey = null

        val movieRefParts = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.parseMediaParts(asset.sourceRef)
        val parsedEpisode = com.laterbox.app.media.ui.downloads.DownloadedSeriesGrouper.parseEpisodeSourceRef(asset)
        val providerId = movieRefParts?.providerId?.takeIf { it.isNotBlank() }.orEmpty()
        val titleId = movieRefParts?.titleId?.takeIf { it.isNotBlank() } ?: asset.id
        val seasonNumber = movieRefParts?.seasonNumber ?: parsedEpisode?.seasonNumber
        val episodeNumber = movieRefParts?.episodeNumber ?: parsedEpisode?.episodeNumber
        val isGenericLocal = movieRefParts == null
        if (!isGenericLocal && providerId.isNotBlank() && titleId.isNotBlank()) {
            observePlaybackReactionFor(providerId, titleId, seasonNumber, episodeNumber)
        } else {
            reactionObserveJob?.cancel()
            _uiState.update { it.copy(playbackReaction = null) }
        }
        activeProviderId = providerId

        val qualityText = parsedEpisode?.qualityLabel?.takeIf { it.isNotBlank() }
            ?: asset.versionTag?.takeIf { it.isNotBlank() }
            ?: asset.height?.takeIf { it > 0 }?.let { "${it}p" }
            ?: "Offline"
        val localSource = PlaybackSource(
            id = "offline_${asset.id}",
            url = playbackUriString,
            format = asset.mimeType.substringAfterLast('/', "MP4").uppercase(java.util.Locale.US),
            qualityLabel = if (qualityText.contains("Offline", ignoreCase = true) ||
                qualityText.contains("Downloaded", ignoreCase = true)
            ) qualityText else "$qualityText (Downloaded)",
            qualityHeight = asset.height ?: parseQualityHeight(qualityText),
            sizeMb = asset.fileSize.takeIf { it > 0L }?.let { it / (1024.0 * 1024.0) },
            providerName = "Offline Library",
            isAuthorised = false,
            isOfflineLocal = true
        )

        val cleanFallbackTitle = displayTitle
            .replace(Regex("\\s*·\\s*S\\d+\\s*·\\s*E\\d+(?:\\s*\\([^)]+\\))?$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\((?:360p|480p|720p|1080p|2160p|4K|HD|SD|CAM)\\)$", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { displayTitle }

        val epLabel = if (seasonNumber != null && episodeNumber != null) {
            "S${seasonNumber} · E${episodeNumber}"
        } else null

        val immediateSubtitles = fallbackSubtitles
            ?: subtitleDownloadManager?.getOfflineSubtitleTracks(asset.id).orEmpty()
        val immediateFailedSubCount = subtitleDownloadManager?.getSubtitleSummary(asset.id)?.failedCount ?: 0
        val immediateDefaultSub = immediateSubtitles.firstOrNull {
            it.languageCode.equals("en", ignoreCase = true)
        } ?: immediateSubtitles.firstOrNull()

        val initialSummary = if (!isGenericLocal) {
            MovieTitleSummary(
                id = titleId,
                providerId = providerId,
                kind = if (seasonNumber != null || episodeNumber != null) MediaKind.TV_SERIES else MediaKind.MOVIE,
                title = cleanFallbackTitle,
                posterUrl = asset.artworkUrl,
                sourceBadge = com.laterbox.app.movies.domain.model.DataSourceBadge.LIVE_MOVIEBOX,
                isPlayableHint = true
            )
        } else {
            null
        }

        val immediateResolution = PlaybackResolution.Available(
            title = if (!isGenericLocal) cleanFallbackTitle else displayTitle,
            subtitleHeading = epLabel,
            sources = listOf(localSource),
            subtitles = immediateSubtitles,
            providerName = "Offline Library",
            sourceBadge = com.laterbox.app.movies.domain.model.DataSourceBadge.LIVE_MOVIEBOX
        )

        _uiState.update { prev ->
            MoviePlayerUiState(
                isLoading = false,
                resolution = immediateResolution,
                selectedSource = localSource,
                selectedSubtitleTrack = immediateDefaultSub,
                startPositionMs = 0L,
                summary = initialSummary,
                activeTitleId = titleId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeLabel = epLabel,
                episodeArtworkUrl = asset.artworkUrl,
                playbackPreferences = prev.playbackPreferences,
                isPlayingOffline = true,
                activeLocalAssetId = asset.id,
                activeLocalSourceRef = asset.sourceRef,
                isGenericLocalVideo = isGenericLocal,
                failedSubtitleCount = immediateFailedSubCount
            )
        }

        // Hydrate saved progress, offline sibling qualities, cached metadata, and local next episode.
        loadJob = viewModelScope.launch {
            val progressKey = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.forAsset(asset)
            val dlPos = runCatching {
                val dlEntry = downloadPlaybackProgressDao?.getByKey(progressKey)
                if (dlEntry != null && !(dlEntry.durationMs > 0L && dlEntry.positionMs.toFloat() / dlEntry.durationMs.toFloat() >= 0.96f)) {
                    dlEntry.positionMs
                } else 0L
            }.getOrDefault(0L)
            val repoPos = if (!isGenericLocal) {
                runCatching {
                    moviesRepository.getSavedPositionMs(providerId, titleId, seasonNumber, episodeNumber)
                }.getOrDefault(0L)
            } else 0L
            val bestSavedPos = maxOf(dlPos, repoPos)

            val seriesPrefs = if (!isGenericLocal) {
                runCatching { moviesRepository.getSeriesPreferences(providerId, titleId) }.getOrNull()
            } else null
            val cachedDetails = if (!isGenericLocal) {
                runCatching { moviesRepository.getCachedDetailsFast(providerId, titleId)?.details }.getOrNull()
            } else null
            val cachedSummary = if (!isGenericLocal) {
                runCatching { moviesRepository.getCachedSummary(providerId, titleId) }.getOrNull()
            } else null

            // Check for already-downloaded next episode so Next Episode works completely offline.
            val localNextEpisode = if (!isGenericLocal && seasonNumber != null && episodeNumber != null && mediaRepository != null) {
                runCatching {
                    val allAssets = mediaRepository.getAllAssets().firstOrNull().orEmpty()
                    allAssets.asSequence()
                        .filter { it.id != asset.id && it.mediaType == com.laterbox.app.media.domain.model.MediaType.VIDEO }
                        .mapNotNull { candidate ->
                            val parts = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.parseMediaParts(candidate.sourceRef)
                                ?: return@mapNotNull null
                            val s = parts.seasonNumber ?: return@mapNotNull null
                            val e = parts.episodeNumber ?: return@mapNotNull null
                            if (parts.providerId == providerId && parts.titleId == titleId) {
                                Triple(s, e, candidate)
                            } else null
                        }
                        .filter { (s, e, _) -> s > seasonNumber || (s == seasonNumber && e > episodeNumber) }
                        .sortedWith(compareBy<Triple<Int, Int, com.laterbox.app.media.domain.model.MediaAsset>> { it.first }.thenBy { it.second })
                        .firstOrNull()
                }.getOrNull()
            } else null

            if (mySessionGen != playbackSessionGen.get()) return@launch

            val resolvedSummary = cachedDetails?.summary ?: cachedSummary ?: initialSummary
            val cachedSeasons = cachedDetails?.seasons.orEmpty()
            val seasonNextTarget = computeNextEpisodeTarget(
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                seasons = cachedSeasons
            )
            val effectiveNextTarget = seasonNextTarget ?: localNextEpisode?.let { it.first to it.second }
            val nextPreview = effectiveNextTarget?.let { (ns, ne) ->
                val matchingLocal = localNextEpisode?.takeIf { it.first == ns && it.second == ne }?.third
                val (thumbUrl, thumbSrc) = resolveNextEpisodeThumbnail(
                    nextEpisodeStillUrl = null,
                    currentEpisodeStillUrl = asset.artworkUrl,
                    nextLocalThumbnailPath = matchingLocal?.thumbnailPath?.takeIf { it.isNotBlank() }
                        ?: matchingLocal?.artworkUrl,
                    currentLocalThumbnailPath = asset.thumbnailPath?.takeIf { it.isNotBlank() }
                        ?: asset.artworkUrl,
                    seriesPosterUrl = resolvedSummary?.posterUrl
                )
                NextEpisodePreview(
                    seasonNumber = ns,
                    episodeNumber = ne,
                    title = matchingLocal?.title?.takeIf { it.isNotBlank() } ?: "Episode $ne",
                    episodeLabel = "S$ns · E$ne",
                    thumbnailUrl = thumbUrl,
                    targetKey = "${providerId ?: ""}:${titleId ?: ""}:S$ns:E$ne",
                    thumbnailSource = thumbSrc
                )
            }
            val matchingNextLocalId = localNextEpisode
                ?.takeIf { effectiveNextTarget == null || (it.first == effectiveNextTarget.first && it.second == effectiveNextTarget.second) }
                ?.third?.id

            _uiState.update { current ->
                if (mySessionGen != playbackSessionGen.get()) return@update current
                val updatedSub = when {
                    seriesPrefs?.subtitlesDisabled == true -> null
                    !seriesPrefs?.preferredSubtitleLanguage.isNullOrBlank() -> {
                        val prefSub = seriesPrefs!!.preferredSubtitleLanguage!!
                        immediateSubtitles.firstOrNull {
                            it.languageCode.equals(prefSub, ignoreCase = true) ||
                                it.language.equals(prefSub, ignoreCase = true)
                        } ?: current.selectedSubtitleTrack
                    }
                    else -> current.selectedSubtitleTrack
                }
                current.copy(
                    startPositionMs = if (current.startPositionMs == 0L && bestSavedPos > 0L) bestSavedPos else current.startPositionMs,
                    summary = resolvedSummary ?: current.summary,
                    availableDubs = cachedDetails?.audioDubs?.takeIf { it.isNotEmpty() } ?: current.availableDubs,
                    seasons = cachedSeasons.ifEmpty { current.seasons },
                    relatedTitles = cachedDetails?.relatedTitles?.take(8)?.takeIf { it.isNotEmpty() } ?: current.relatedTitles,
                    preferredAudioLanguage = seriesPrefs?.preferredAudioLanguage ?: current.preferredAudioLanguage,
                    selectedSubtitleTrack = updatedSub,
                    nextEpisodePreview = nextPreview ?: current.nextEpisodePreview,
                    nextEpisodeLocalAssetId = matchingNextLocalId ?: current.nextEpisodeLocalAssetId
                )
            }

            if (!isGenericLocal && providerId.isNotBlank() && titleId.isNotBlank()) {
                prefetchRemoteOptionsForOfflineSession(
                    sessionGen = mySessionGen,
                    providerId = providerId,
                    titleId = titleId,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    localAssetId = asset.id
                )
            }
        }
    }

    /**
     * Lightweight, session-generation-guarded background prefetch of genuine online quality,
     * audio-dub, subtitle, and next-episode options for an active offline/downloaded playback
     * session. Never blocks local playback, never replaces the active local source, and never
     * surfaces full-screen errors when offline.
     */
    private fun prefetchRemoteOptionsForOfflineSession(
        sessionGen: Long,
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
        localAssetId: String?
    ) {
        if (providerId.isBlank() || titleId.isBlank()) return
        if (moviesRepository.movieBoxAvailability.value.status == com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus.UNAVAILABLE) {
            return
        }
        remoteDiscoveryJob?.cancel()
        remoteDiscoveryJob = viewModelScope.launch {
            _uiState.update { current ->
                if (sessionGen != playbackSessionGen.get()) current
                else current.copy(remoteOptionsLoading = true, remoteOptionsError = null)
            }

            val (remotePlaybackResult, detailsResult, extraSubsResult) = coroutineScope {
                val playbackDef = async {
                    runCatching {
                        moviesRepository.resolveRemotePlayback(
                            providerId = providerId,
                            titleId = titleId,
                            seasonNumber = seasonNumber,
                            episodeNumber = episodeNumber
                        )
                    }.getOrElse { Result.failure(it) }
                }
                val detailsDef = async {
                    runCatching {
                        moviesRepository.getDetails(providerId, titleId, forceRefresh = false)
                    }.getOrElse { Result.failure(it) }
                }
                val subsDef = async {
                    runCatching {
                        moviesRepository.getSubtitles(
                            providerId = providerId,
                            titleId = titleId,
                            seasonNumber = seasonNumber,
                            episodeNumber = episodeNumber
                        )
                    }.getOrElse { Result.failure(it) }
                }
                Triple(playbackDef.await(), detailsDef.await(), subsDef.await())
            }

            if (sessionGen != playbackSessionGen.get()) return@launch

            val remoteAvail = remotePlaybackResult.getOrNull() as? PlaybackResolution.Available
            val details = detailsResult.getOrNull()
            val remoteSources = remoteAvail?.sources
                ?.filter { !it.isOfflineLocal && it.url.isNotBlank() }
                .orEmpty()

            val currentOfflineSubs = (_uiState.value.resolution as? PlaybackResolution.Available)
                ?.subtitles
                .orEmpty()
            val downloadedLangKeys = currentOfflineSubs.map {
                "${it.languageCode.lowercase(java.util.Locale.US)}|${it.label.lowercase(java.util.Locale.US)}"
            }.toSet()
            val downloadedUrls = currentOfflineSubs.map { it.url.trim() }.toSet()

            val rawRemoteSubs = (remoteAvail?.subtitles.orEmpty() + extraSubsResult.getOrNull().orEmpty())
                .filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
                .distinctBy { it.url.trim() }
                .filterNot { sub ->
                    sub.url.trim() in downloadedUrls ||
                        "${sub.languageCode.lowercase(java.util.Locale.US)}|${sub.label.lowercase(java.util.Locale.US)}" in downloadedLangKeys
                }

            val mergedSeasons = details?.seasons?.takeIf { it.isNotEmpty() } ?: _uiState.value.seasons
            val nextTarget = computeNextEpisodeTarget(
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                seasons = mergedSeasons
            ) ?: _uiState.value.nextEpisodeTarget

            // Resolve real next episode title, thumbnail, and local download availability.
            var resolvedNextPreview = _uiState.value.nextEpisodePreview
            var resolvedNextLocalId = _uiState.value.nextEpisodeLocalAssetId
            if (nextTarget != null) {
                val (nextSeason, nextEp) = nextTarget
                val localNextMatch = runCatching {
                    moviesRepository.findOfflineEpisodeAsset(providerId, titleId, nextSeason, nextEp)
                }.getOrNull()
                if (localNextMatch != null) {
                    resolvedNextLocalId = localNextMatch.assetId
                }
                val seasonEpisodes = runCatching {
                    moviesRepository.getEpisodes(providerId, titleId, nextSeason).getOrNull()
                }.getOrNull().orEmpty()
                val currentEpStill = if (seasonNumber == nextSeason && episodeNumber != null) {
                    seasonEpisodes.firstOrNull { it.episodeNumber == episodeNumber }?.stillUrl
                } else {
                    _uiState.value.episodeArtworkUrl
                }
                val nextEpItem = seasonEpisodes.firstOrNull { it.episodeNumber == nextEp }
                val seriesPoster = details?.summary?.posterUrl ?: _uiState.value.summary?.posterUrl
                val nextLocalThumb = localNextMatch?.assetId?.let { assetId ->
                    runCatching {
                        mediaRepository?.getAssetById(assetId)?.firstOrNull()?.let { asset ->
                            asset.thumbnailPath?.takeIf { it.isNotBlank() }
                                ?: asset.artworkUrl?.takeIf { it.isNotBlank() }
                        }
                    }.getOrNull()
                }
                val (thumbUrl, thumbSrc) = resolveNextEpisodeThumbnail(
                    nextEpisodeStillUrl = nextEpItem?.stillUrl,
                    currentEpisodeStillUrl = currentEpStill,
                    nextLocalThumbnailPath = nextLocalThumb,
                    currentLocalThumbnailPath = null,
                    seriesPosterUrl = seriesPoster
                )
                resolvedNextPreview = NextEpisodePreview(
                    seasonNumber = nextSeason,
                    episodeNumber = nextEp,
                    title = nextEpItem?.title?.takeIf { it.isNotBlank() }
                        ?: "Episode $nextEp",
                    episodeLabel = "S$nextSeason · E$nextEp",
                    thumbnailUrl = thumbUrl,
                    targetKey = "$providerId:$titleId:S$nextSeason:E$nextEp",
                    thumbnailSource = thumbSrc
                )
            }

            if (sessionGen != playbackSessionGen.get()) return@launch

            val failedSubCount = localAssetId?.let { id ->
                subtitleDownloadManager?.getSubtitleSummary(id)?.failedCount
            } ?: _uiState.value.failedSubtitleCount

            val discoveryError = if (remoteSources.isEmpty() && remotePlaybackResult.isFailure) {
                remotePlaybackResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                    ?: "Connect to the internet to load online playback options."
            } else {
                null
            }

            _uiState.update { current ->
                if (sessionGen != playbackSessionGen.get()) return@update current
                val updatedSummary = details?.summary?.let { refreshed ->
                    val existing = current.summary
                    if (existing != null && existing.id == refreshed.id) {
                        refreshed.copy(
                            imdbId = refreshed.imdbId?.takeIf { it.isNotBlank() } ?: existing.imdbId
                        )
                    } else {
                        refreshed
                    }
                } ?: current.summary
                current.copy(
                    summary = updatedSummary,
                    availableDubs = details?.audioDubs?.takeIf { it.isNotEmpty() } ?: current.availableDubs,
                    seasons = mergedSeasons,
                    relatedTitles = details?.relatedTitles?.take(8)?.takeIf { it.isNotEmpty() } ?: current.relatedTitles,
                    remoteOptionsLoading = false,
                    remoteOptionsError = discoveryError,
                    remoteSources = remoteSources,
                    remoteSubtitles = rawRemoteSubs,
                    nextEpisodePreview = resolvedNextPreview ?: current.nextEpisodePreview,
                    nextEpisodeLocalAssetId = resolvedNextLocalId ?: current.nextEpisodeLocalAssetId,
                    failedSubtitleCount = failedSubCount
                )
            }
        }
    }

    /**
     * Downloads a remote subtitle track into the active local asset's sidecar store without
     * interrupting playback, updates the selectable local subtitle list, and selects it.
     */
    fun downloadSubtitleTrack(track: SubtitleTrack, currentPositionMs: Long) {
        val state = _uiState.value
        val assetId = state.activeLocalAssetId
        val manager = subtitleDownloadManager
        if (assetId.isNullOrBlank() || manager == null) {
            // Purely streamed session: select the remote subtitle track directly.
            selectSubtitle(track, currentPositionMs)
            return
        }
        val cleanUrl = track.url.trim()
        if (cleanUrl.isBlank() || cleanUrl in state.downloadingSubtitleUrls) return
        val sessionGen = playbackSessionGen.get()

        viewModelScope.launch {
            _uiState.update { it.copy(downloadingSubtitleUrls = it.downloadingSubtitleUrls + cleanUrl) }
            val providerId = state.summary?.providerId ?: activeProviderId
            val titleId = state.summary?.id ?: state.activeTitleId
            val downloaded = runCatching {
                manager.downloadSingleSubtitleForAsset(
                    assetId = assetId,
                    sourceRef = state.activeLocalSourceRef,
                    providerId = providerId.takeIf { it.isNotBlank() },
                    titleId = titleId.takeIf { it.isNotBlank() },
                    seasonNumber = state.seasonNumber,
                    episodeNumber = state.episodeNumber,
                    track = track
                )
            }.getOrNull()

            if (sessionGen != playbackSessionGen.get()) return@launch
            val updatedFailed = manager.getSubtitleSummary(assetId)?.failedCount ?: 0

            if (downloaded != null) {
                _uiState.update { current ->
                    val avail = current.resolution as? PlaybackResolution.Available
                    val updatedLocalSubs = if (avail != null) {
                        (avail.subtitles + downloaded).distinctBy { it.url.trim() }
                    } else {
                        listOf(downloaded)
                    }
                    val updatedResolution = avail?.copy(subtitles = updatedLocalSubs) ?: current.resolution
                    val remainingRemote = current.remoteSubtitles.filterNot {
                        it.url.trim() == cleanUrl ||
                            (it.languageCode.equals(downloaded.languageCode, ignoreCase = true) &&
                                it.label.equals(downloaded.label, ignoreCase = true))
                    }
                    current.copy(
                        resolution = updatedResolution,
                        selectedSubtitleTrack = downloaded,
                        startPositionMs = currentPositionMs.coerceAtLeast(0L),
                        remoteSubtitles = remainingRemote,
                        downloadingSubtitleUrls = current.downloadingSubtitleUrls - cleanUrl,
                        failedSubtitleCount = updatedFailed,
                        playbackNoticeMessage = "Downloaded ${downloaded.label} subtitles."
                    )
                }
            } else {
                _uiState.update { current ->
                    current.copy(
                        downloadingSubtitleUrls = current.downloadingSubtitleUrls - cleanUrl,
                        failedSubtitleCount = updatedFailed,
                        playbackNoticeMessage = "Couldn't download ${track.label} subtitles. Check your connection and try again."
                    )
                }
            }
        }
    }

    /** Retries failed sidecar subtitle downloads for the active local asset inside the player. */
    fun retryFailedSubtitles() {
        val state = _uiState.value
        val assetId = state.activeLocalAssetId ?: return
        val manager = subtitleDownloadManager ?: return
        if (state.isRetryingSubtitles) return
        val sessionGen = playbackSessionGen.get()

        viewModelScope.launch {
            _uiState.update { it.copy(isRetryingSubtitles = true) }
            val summary = runCatching { manager.retryFailedSubtitles(assetId) }.getOrNull()
            if (sessionGen != playbackSessionGen.get()) return@launch
            val refreshedTracks = manager.getOfflineSubtitleTracks(assetId)
            val remainingFailed = summary?.failedCount ?: manager.getSubtitleSummary(assetId)?.failedCount ?: 0
            _uiState.update { current ->
                val avail = current.resolution as? PlaybackResolution.Available
                val mergedSubs = if (avail != null) {
                    (avail.subtitles + refreshedTracks).distinctBy { it.url.trim() }
                } else {
                    refreshedTracks
                }
                val notice = when {
                    summary == null -> "Check your connection to retry subtitle downloads."
                    remainingFailed == 0 -> "Subtitles downloaded and ready."
                    else -> "$remainingFailed subtitle(s) still couldn't be downloaded. Check your connection."
                }
                current.copy(
                    resolution = avail?.copy(subtitles = mergedSubs) ?: current.resolution,
                    isRetryingSubtitles = false,
                    failedSubtitleCount = remainingFailed,
                    playbackNoticeMessage = notice
                )
            }
        }
    }

    private fun parseQualityHeight(label: String?): Int {
        if (label.isNullOrBlank()) return 720
        val match = Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE).find(label)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: when {
            label.contains("4K", ignoreCase = true) -> 2160
            label.contains("FHD", ignoreCase = true) -> 1080
            label.contains("HD", ignoreCase = true) -> 720
            else -> 720
        }
    }

    fun selectSource(source: PlaybackSource, currentPositionMs: Long) {
        val cleanUrl = source.url.trim()
        if (cleanUrl.isNotEmpty()) {
            failedSourceAuthFingerprints.remove(cleanUrl)
        }
        _uiState.update { current ->
            val avail = current.resolution as? PlaybackResolution.Available
            val updatedResolution = if (avail != null && avail.sources.none { it.url.trim() == cleanUrl }) {
                avail.copy(sources = avail.sources + source)
            } else {
                current.resolution
            }
            current.copy(
                resolution = updatedResolution,
                selectedSource = source,
                isPlayingOffline = source.isOfflineLocal,
                startPositionMs = currentPositionMs.coerceAtLeast(0L),
                failedSourceUrls = current.failedSourceUrls - cleanUrl
            )
        }
    }

    fun handlePlaybackSourceFailure(
        failedSourceUrl: String,
        currentPositionMs: Long,
        httpStatusCode: Int?,
        retryAfterSeconds: Long? = null,
        failingHost: String? = null
    ): Boolean {
        val current = _uiState.value
        val available = current.resolution as? PlaybackResolution.Available ?: return false
        val cleanUrl = failedSourceUrl.trim()
        if (cleanUrl.isNotEmpty()) {
            val failedSrc = current.selectedSource?.takeIf { it.url.trim() == cleanUrl }
                ?: available.sources.firstOrNull { it.url.trim() == cleanUrl }
            failedSrc?.let { src ->
                sourceAuthFingerprint(src)?.let { fp -> failedSourceAuthFingerprints[cleanUrl] = fp }
            }
        }
        val failedHost = CdnFailureDomainResolver.extractNormalizedHost(failingHost)
            ?: CdnFailureDomainResolver.extractNormalizedHost(cleanUrl)
        val failedFormat = available.sources.firstOrNull { it.url.trim() == cleanUrl }?.format
            ?: current.selectedSource?.format
        val resolvedDomain = CdnFailureDomainResolver.resolve(failingHost)
            ?: CdnFailureDomainResolver.resolve(cleanUrl)
        val nowMs = clockMs()
        if (httpStatusCode == 429 && resolvedDomain != null) {
            val cooldownSec = (retryAfterSeconds ?: 2L).coerceIn(1L, RetryAfterParser.MAX_INTERACTIVE_PLAYBACK_DELAY_SECONDS)
            rateLimitedDomainsUntilMs[resolvedDomain] = nowMs + cooldownSec * 1_000L
        }

        val updatedFailed = if (cleanUrl.isNotBlank()) current.failedSourceUrls + cleanUrl else current.failedSourceUrls
        val fallback = pickNextFallbackSource(
            sources = available.sources,
            failedUrls = updatedFailed,
            preferredQualityHeight = current.playbackPreferences.defaultQualityHeight,
            cooledHosts = activeCooledDomains(nowMs)
        )
        if (fallback != null) {
            val fallbackHost = CdnFailureDomainResolver.extractNormalizedHost(fallback.url)
            com.laterbox.app.diagnostics.MediaNetworkDiagnostics.default.recordLifecycle(
                com.laterbox.app.diagnostics.MediaLifecycleEvent(
                    timestampMs = nowMs,
                    kind = com.laterbox.app.diagnostics.MediaRequestKind.PLAYBACK,
                    stage = "FALLBACK_SWITCH",
                    host = failedHost,
                    format = failedFormat,
                    statusCode = httpStatusCode,
                    refreshRequested = false,
                    failureCategory = classifyPlaybackFailureCategory(httpStatusCode),
                    note = "switchedTo=${fallbackHost ?: "unknown"}(${fallback.format})",
                )
            )
            _uiState.update {
                it.copy(
                    selectedSource = fallback,
                    isPlayingOffline = fallback.isOfflineLocal,
                    startPositionMs = currentPositionMs.coerceAtLeast(0L),
                    failedSourceUrls = updatedFailed
                )
            }
            return true
        }
        val canRefreshStreams = !current.isPlayingOffline &&
            !current.hasAttemptedStreamRefresh &&
            httpStatusCode in setOf(401, 403, 404, 410, 429) &&
            activeProviderId.isNotBlank() &&
            current.activeTitleId.isNotBlank()
        _uiState.update {
            it.copy(
                failedSourceUrls = updatedFailed,
                hasAttemptedStreamRefresh = it.hasAttemptedStreamRefresh || canRefreshStreams
            )
        }
        if (canRefreshStreams) {
            com.laterbox.app.diagnostics.MediaNetworkDiagnostics.default.recordLifecycle(
                com.laterbox.app.diagnostics.MediaLifecycleEvent(
                    timestampMs = nowMs,
                    kind = com.laterbox.app.diagnostics.MediaRequestKind.PLAYBACK,
                    stage = "REFRESH_REQUESTED",
                    host = failedHost,
                    format = failedFormat,
                    statusCode = httpStatusCode,
                    refreshRequested = true,
                    failureCategory = classifyPlaybackFailureCategory(httpStatusCode),
                )
            )
            val providerId = current.summary?.providerId ?: activeProviderId
            val targetId = current.summary?.id ?: current.activeTitleId
            val seasonNum = current.seasonNumber
            val epNum = current.episodeNumber
            val preservedPosMs = currentPositionMs.coerceAtLeast(0L)
            val delayBeforeRefreshMs = if (httpStatusCode == 429) {
                (retryAfterSeconds ?: 1L).coerceIn(0L, RetryAfterParser.MAX_INLINE_MEDIA3_RETRY_DELAY_SECONDS) * 1_000L
            } else {
                0L
            }
            loadJob?.cancel()
            loadJob = viewModelScope.launch {
                if (delayBeforeRefreshMs > 0L) {
                    delay(delayBeforeRefreshMs)
                }
                (moviesRepository as? com.laterbox.app.movies.data.repository.MoviesRepositoryImpl)
                    ?.invalidatePlaybackCache(providerId, targetId, seasonNum, epNum)
                val refreshResult = moviesRepository.resolvePlayback(providerId, targetId, seasonNum, epNum)
                val refreshed = refreshResult.getOrNull() as? PlaybackResolution.Available
                val postRefreshNowMs = clockMs()
                val cooledAfterRefresh = activeCooledDomains(postRefreshNowMs)
                val refreshedFailedUrls = if (refreshed == null) {
                    updatedFailed
                } else {
                    updatedFailed.filterNot { failedUrl ->
                        val candidate = refreshed.sources.firstOrNull { it.url.trim() == failedUrl } ?: return@filterNot false
                        val prevFp = failedSourceAuthFingerprints[failedUrl] ?: return@filterNot false
                        val nextFp = sourceAuthFingerprint(candidate) ?: return@filterNot false
                        prevFp != nextFp
                    }.toSet()
                }
                val freshFallback = refreshed?.let { res ->
                    pickNextFallbackSource(
                        sources = res.sources,
                        failedUrls = refreshedFailedUrls,
                        preferredQualityHeight = _uiState.value.playbackPreferences.defaultQualityHeight,
                        cooledHosts = cooledAfterRefresh
                    )
                }
                if (refreshed != null && freshFallback != null) {
                    val freshUrl = freshFallback.url.trim()
                    val prevFp = failedSourceAuthFingerprints[freshUrl]
                    val nextFp = sourceAuthFingerprint(freshFallback)
                    val credsChanged = (prevFp != null && nextFp != null && prevFp != nextFp) ||
                        (freshUrl !in updatedFailed && nextFp != null)
                    val targetHost = CdnFailureDomainResolver.extractNormalizedHost(freshUrl)
                    com.laterbox.app.diagnostics.MediaNetworkDiagnostics.default.recordLifecycle(
                        com.laterbox.app.diagnostics.MediaLifecycleEvent(
                            timestampMs = postRefreshNowMs,
                            kind = com.laterbox.app.diagnostics.MediaRequestKind.PLAYBACK,
                            stage = "REFRESH_APPLIED",
                            host = targetHost,
                            format = freshFallback.format,
                            statusCode = httpStatusCode,
                            refreshRequested = true,
                            refreshedCredentialsApplied = credsChanged,
                            note = if (freshUrl in updatedFailed) "sameUrlUpdatedCredentials" else "alternateUrl",
                        )
                    )
                    failedSourceAuthFingerprints.remove(freshUrl)
                    _uiState.update {
                        it.copy(
                            resolution = refreshed,
                            selectedSource = freshFallback,
                            isPlayingOffline = freshFallback.isOfflineLocal,
                            startPositionMs = preservedPosMs,
                            failedSourceUrls = refreshedFailedUrls,
                            errorMessage = null
                        )
                    }
                } else {
                    val refreshErr = refreshResult.exceptionOrNull()
                    val remainingCooldownSec = resolvedDomain?.let { dom ->
                        rateLimitedDomainsUntilMs[dom]?.let { untilMs ->
                            val remMs = untilMs - postRefreshNowMs
                            if (remMs > 0L) ((remMs + 999L) / 1_000L).coerceIn(1L, RetryAfterParser.MAX_INTERACTIVE_PLAYBACK_DELAY_SECONDS) else null
                        }
                    }
                    val waitHintSec = retryAfterSeconds?.coerceIn(1L, RetryAfterParser.MAX_INTERACTIVE_PLAYBACK_DELAY_SECONDS)
                        ?: remainingCooldownSec
                    val exhaustionMessage = when {
                        refreshErr is MovieBoxApiException && refreshErr.httpCode == 429 ->
                            refreshErr.message ?: "Video playback is temporarily busy. Please try again shortly."
                        httpStatusCode == 429 && waitHintSec != null ->
                            "Video playback is temporarily busy. Please try again in ${waitHintSec}s."
                        httpStatusCode == 429 ->
                            "Video playback is temporarily busy. Please try again shortly."
                        else ->
                            "Playback couldn't be started right now. Please try again or switch quality."
                    }
                    val finalCategory = if (refreshErr is MovieBoxApiException) {
                        refreshErr.failureCategory.name
                    } else {
                        classifyPlaybackFailureCategory(httpStatusCode)
                    }
                    com.laterbox.app.diagnostics.MediaNetworkDiagnostics.default.recordLifecycle(
                        com.laterbox.app.diagnostics.MediaLifecycleEvent(
                            timestampMs = postRefreshNowMs,
                            kind = com.laterbox.app.diagnostics.MediaRequestKind.PLAYBACK,
                            stage = "FINAL_FAILURE",
                            host = failedHost,
                            format = failedFormat,
                            statusCode = (refreshErr as? MovieBoxApiException)?.httpCode ?: httpStatusCode,
                            refreshRequested = true,
                            refreshedCredentialsApplied = false,
                            failureCategory = finalCategory,
                            note = if (refreshed != null) "allSourcesExhaustedOrCooled" else "refreshFailed",
                        )
                    )
                    _uiState.update {
                        it.copy(
                            startPositionMs = preservedPosMs,
                            errorMessage = exhaustionMessage
                        )
                    }
                }
            }
            return true
        }
        com.laterbox.app.diagnostics.MediaNetworkDiagnostics.default.recordLifecycle(
            com.laterbox.app.diagnostics.MediaLifecycleEvent(
                timestampMs = nowMs,
                kind = com.laterbox.app.diagnostics.MediaRequestKind.PLAYBACK,
                stage = "FINAL_FAILURE",
                host = failedHost,
                format = failedFormat,
                statusCode = httpStatusCode,
                refreshRequested = current.hasAttemptedStreamRefresh,
                refreshedCredentialsApplied = if (current.hasAttemptedStreamRefresh) false else null,
                failureCategory = classifyPlaybackFailureCategory(httpStatusCode),
            )
        )
        return false
    }

    private fun activeCooledDomains(nowMs: Long = clockMs()): Set<String> {
        val expired = rateLimitedDomainsUntilMs.entries.filter { it.value <= nowMs }.map { it.key }
        expired.forEach { rateLimitedDomainsUntilMs.remove(it) }
        return rateLimitedDomainsUntilMs.keys.toSet()
    }

    fun selectSubtitle(track: SubtitleTrack?, currentPositionMs: Long) {
        _uiState.update {
            it.copy(
                selectedSubtitleTrack = track,
                startPositionMs = currentPositionMs.coerceAtLeast(0L)
            )
        }
        val state = _uiState.value
        val summary = state.summary
        val providerId = summary?.providerId ?: activeProviderId
        val titleId = summary?.id ?: state.activeTitleId
        val subLang = track?.languageCode?.takeIf { it.isNotBlank() } ?: track?.language ?: "off"
        if (providerId.isNotBlank() && titleId.isNotBlank()) {
            viewModelScope.launch {
                moviesRepository.saveSeriesSubtitlePreference(
                    providerId = providerId,
                    titleId = titleId,
                    language = track?.languageCode ?: track?.language,
                    label = track?.label,
                    disabled = track == null
                )
                if (summary != null) {
                    intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                        summary = summary,
                        signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_RESUMED,
                        positionMs = currentPositionMs.coerceAtLeast(0L),
                        seasonNumber = state.seasonNumber,
                        episodeNumber = state.episodeNumber,
                        subtitleLanguage = subLang,
                        audioTrackLanguage = state.preferredAudioLanguage?.takeIf { it.isNotBlank() }
                    )
                }
            }
        }
    }

    fun saveStreamAudioPreference(language: String?, label: String?) {
        _uiState.update { it.copy(preferredAudioLanguage = language) }
        val state = _uiState.value
        val providerId = state.summary?.providerId ?: activeProviderId
        val titleId = state.summary?.id ?: state.activeTitleId
        if (providerId.isNotBlank() && titleId.isNotBlank()) {
            viewModelScope.launch {
                moviesRepository.saveSeriesAudioPreference(
                    providerId = providerId,
                    titleId = titleId,
                    language = language,
                    label = label
                )
            }
        }
    }

    fun selectAudioDub(dub: AudioDubInfo, currentPositionMs: Long) {
        val currentState = _uiState.value
        val targetId = dub.referenceId?.trim().orEmpty()
        if (targetId.isBlank() || targetId == currentState.activeTitleId) return
        val providerId = currentState.summary?.providerId ?: activeProviderId
        if (providerId.isBlank()) return

        val seasonNumber = currentState.seasonNumber
        val episodeNumber = currentState.episodeNumber
        val preservedPosMs = currentPositionMs.coerceAtLeast(0L)
        val preferredHeight = currentState.selectedSource?.qualityHeight
            ?: currentState.playbackPreferences.defaultQualityHeight
        val previousDubs = currentState.availableDubs
        val previousSeasons = currentState.seasons
        val previousSubCode = currentState.selectedSubtitleTrack?.languageCode
        val wasPlayingOffline = currentState.isPlayingOffline
        val previousLoadedKey = loadedKey

        val mySessionGen = playbackSessionGen.incrementAndGet()
        loadedKey = "$providerId:$targetId:${seasonNumber ?: 0}:${episodeNumber ?: 0}"
        loadedSegmentsKey = null
        loadJob?.cancel()
        remoteDiscoveryJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = !wasPlayingOffline,
                    preferredAudioLanguage = dub.language,
                    fallbackDubLabel = null,
                    playbackNoticeMessage = if (wasPlayingOffline) "Switching audio to ${dub.label}..." else null,
                    errorMessage = null,
                    segmentMarkers = if (wasPlayingOffline) it.segmentMarkers else null,
                    introWindow = if (wasPlayingOffline) it.introWindow else null,
                    recapWindow = if (wasPlayingOffline) it.recapWindow else null
                )
            }
            moviesRepository.saveSeriesAudioPreference(
                providerId = providerId,
                titleId = targetId,
                language = dub.language,
                label = dub.label
            )
            currentState.summary?.let { currentSummary ->
                intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                    summary = currentSummary,
                    signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_STARTED,
                    positionMs = preservedPosMs,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    audioTrackLanguage = dub.language.takeIf { it.isNotBlank() } ?: dub.label,
                    subtitleLanguage = previousSubCode,
                    isDub = true
                )
            }
            val dubDetails = runCatching {
                moviesRepository.getDetails(providerId, targetId, forceRefresh = false).getOrNull()
            }.getOrNull()
            val dubResolveResult = runCatching {
                moviesRepository.resolvePlayback(providerId, targetId, seasonNumber, episodeNumber)
            }.getOrElse { Result.failure(it) }
            if (mySessionGen != playbackSessionGen.get()) return@launch
            dubResolveResult.fold(
                onSuccess = { resolution ->
                    when (resolution) {
                        is PlaybackResolution.Available -> {
                            val matchedSource = resolution.sources.firstOrNull { it.qualityHeight == preferredHeight }
                                ?: pickPreferredSource(resolution.sources, preferredHeight)
                            val matchedSub = previousSubCode?.let { code ->
                                resolution.subtitles.firstOrNull { it.languageCode.equals(code, ignoreCase = true) }
                            } ?: currentState.selectedSubtitleTrack?.let { null } ?: resolution.subtitles.firstOrNull {
                                it.languageCode.equals("en", ignoreCase = true)
                            } ?: resolution.subtitles.firstOrNull()
                            val summary = dubDetails?.summary ?: currentState.summary?.copy(id = targetId)
                                ?: MovieTitleSummary(
                                    id = targetId,
                                    providerId = providerId,
                                    kind = if (seasonNumber != null) MediaKind.TV_SERIES else MediaKind.MOVIE,
                                    title = resolution.title,
                                    sourceBadge = resolution.sourceBadge,
                                    isPlayableHint = true
                                )
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    resolution = resolution,
                                    selectedSource = matchedSource,
                                    selectedSubtitleTrack = matchedSub,
                                    startPositionMs = preservedPosMs,
                                    summary = summary,
                                    activeTitleId = targetId,
                                    availableDubs = dubDetails?.audioDubs?.takeIf { d -> d.isNotEmpty() } ?: previousDubs,
                                    seasons = dubDetails?.seasons?.takeIf { s -> s.isNotEmpty() } ?: previousSeasons,
                                    isPlayingOffline = matchedSource?.isOfflineLocal == true,
                                    introWindow = resolution.introWindow,
                                    recapWindow = resolution.recapWindow,
                                    errorMessage = null,
                                    failedSourceUrls = emptySet(),
                                    hasAttemptedStreamRefresh = false,
                                    fallbackDubLabel = null,
                                    playbackNoticeMessage = null
                                )
                            }
                        }
                        is PlaybackResolution.Unavailable -> {
                            if (wasPlayingOffline) {
                                loadedKey = previousLoadedKey
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        playbackNoticeMessage = "Connect to the internet to switch audio to ${dub.label}."
                                    )
                                }
                            } else {
                                _uiState.update {
                                    it.copy(
                                        isLoading = false,
                                        resolution = resolution,
                                        summary = dubDetails?.summary ?: it.summary,
                                        activeTitleId = targetId,
                                        availableDubs = dubDetails?.audioDubs?.takeIf { d -> d.isNotEmpty() } ?: previousDubs,
                                        seasons = dubDetails?.seasons?.takeIf { s -> s.isNotEmpty() } ?: previousSeasons,
                                        isPlayingOffline = false,
                                        introWindow = null,
                                        recapWindow = null,
                                        fallbackDubLabel = null,
                                        playbackNoticeMessage = null,
                                        errorMessage = null
                                    )
                                }
                            }
                        }
                    }
                },
                onFailure = { error ->
                    if (wasPlayingOffline) {
                        loadedKey = previousLoadedKey
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                playbackNoticeMessage = "Connect to the internet to switch audio to ${dub.label}."
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = error.message?.takeIf { m -> m.isNotBlank() }
                                    ?: "Unable to switch audio dub stream."
                            )
                        }
                    }
                }
            )
        }
    }

    fun playNextEpisode(onSwitchLocalAsset: ((String) -> Unit)? = null) {
        val currentState = _uiState.value
        val (nextSeason, nextEpisode) = currentState.nextEpisodeTarget ?: return
        val providerId = currentState.summary?.providerId ?: activeProviderId
        val titleId = currentState.activeTitleId.ifBlank { currentState.summary?.id.orEmpty() }
        if (providerId.isBlank() || titleId.isBlank()) return

        val transitionKey = "$providerId:$titleId:$nextSeason:$nextEpisode"
        // Operation-level guard: accept one valid next-episode transition at a time for the same target.
        if (currentState.isTransitioningNextEpisode && inFlightNextEpisodeKey == transitionKey) {
            return
        }

        val summary = currentState.summary
        if (summary != null) {
            viewModelScope.launch {
                intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                    summary = summary,
                    signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.AUTOPLAY_ACCEPTED,
                    seasonNumber = nextSeason,
                    episodeNumber = nextEpisode
                )
            }
        }

        // Immediate visual acknowledgment on the very first tap.
        inFlightNextEpisodeKey = transitionKey
        _uiState.update {
            it.copy(
                isTransitioningNextEpisode = true,
                transitioningEpisodeLabel = "S$nextSeason · E$nextEpisode"
            )
        }

        // Local-first next episode transition: if the next episode is already downloaded locally,
        // transition directly to it without requiring internet.
        val knownLocalNextId = currentState.nextEpisodeLocalAssetId
        if (!knownLocalNextId.isNullOrBlank() && onSwitchLocalAsset != null) {
            inFlightNextEpisodeKey = null
            _uiState.update {
                it.copy(
                    isTransitioningNextEpisode = false,
                    transitioningEpisodeLabel = null
                )
            }
            onSwitchLocalAsset(knownLocalNextId)
            return
        }

        if (currentState.isPlayingOffline) {
            val transitionSessionGen = playbackSessionGen.get()
            nextEpisodeTransitionJob?.cancel()
            nextEpisodeTransitionJob = viewModelScope.launch {
                try {
                    val localNext = runCatching {
                        moviesRepository.findOfflineEpisodeAsset(providerId, titleId, nextSeason, nextEpisode)
                    }.getOrNull()
                    if (transitionSessionGen != playbackSessionGen.get()) return@launch
                    if (localNext != null) {
                        inFlightNextEpisodeKey = null
                        _uiState.update {
                            it.copy(isTransitioningNextEpisode = false, transitioningEpisodeLabel = null)
                        }
                        if (onSwitchLocalAsset != null) {
                            onSwitchLocalAsset(localNext.assetId)
                        } else {
                            load(
                                providerId = providerId,
                                titleId = titleId,
                                seasonNumber = nextSeason,
                                episodeNumber = nextEpisode,
                                forceReload = true
                            )
                        }
                        return@launch
                    }
                    // Next episode is not downloaded: resolve online once and pass preResolvedAvailable
                    // directly into load() so we never perform a duplicate resolvePlayback() network call.
                    val probe = runCatching {
                        moviesRepository.resolveRemotePlayback(providerId, titleId, nextSeason, nextEpisode)
                    }.getOrElse { Result.failure(it) }
                    if (transitionSessionGen != playbackSessionGen.get()) return@launch
                    val probeAvail = probe.getOrNull() as? PlaybackResolution.Available
                    if (probeAvail != null && probeAvail.sources.isNotEmpty()) {
                        inFlightNextEpisodeKey = null
                        load(
                            providerId = providerId,
                            titleId = titleId,
                            seasonNumber = nextSeason,
                            episodeNumber = nextEpisode,
                            forceReload = true,
                            preResolvedAvailable = probeAvail
                        )
                    } else {
                        inFlightNextEpisodeKey = null
                        _uiState.update {
                            it.copy(
                                isTransitioningNextEpisode = false,
                                transitioningEpisodeLabel = null,
                                playbackNoticeMessage = "S$nextSeason · E$nextEpisode isn't downloaded. Connect to the internet to stream it."
                            )
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    if (transitionSessionGen == playbackSessionGen.get()) {
                        inFlightNextEpisodeKey = null
                        _uiState.update {
                            it.copy(
                                isTransitioningNextEpisode = false,
                                transitioningEpisodeLabel = null,
                                playbackNoticeMessage = "Couldn't load S$nextSeason · E$nextEpisode right now. Please try again."
                            )
                        }
                    }
                }
            }
            return
        }

        val transitionSessionGen = playbackSessionGen.get()
        nextEpisodeTransitionJob?.cancel()
        nextEpisodeTransitionJob = viewModelScope.launch {
            try {
                val resolved = runCatching {
                    moviesRepository.resolvePlayback(providerId, titleId, nextSeason, nextEpisode)
                }.getOrElse { Result.failure(it) }
                if (transitionSessionGen != playbackSessionGen.get()) return@launch
                val available = resolved.getOrNull() as? PlaybackResolution.Available
                if (available != null && available.sources.isNotEmpty()) {
                    inFlightNextEpisodeKey = null
                    load(
                        providerId = providerId,
                        titleId = titleId,
                        seasonNumber = nextSeason,
                        episodeNumber = nextEpisode,
                        forceReload = true,
                        preResolvedAvailable = available
                    )
                } else {
                    inFlightNextEpisodeKey = null
                    val errMsg = resolved.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                        ?: (resolved.getOrNull() as? PlaybackResolution.Unavailable)?.reason?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load S$nextSeason · E$nextEpisode right now. Please try again."
                    _uiState.update {
                        it.copy(
                            isTransitioningNextEpisode = false,
                            transitioningEpisodeLabel = null,
                            errorMessage = errMsg,
                            playbackNoticeMessage = errMsg
                        )
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (transitionSessionGen == playbackSessionGen.get()) {
                    inFlightNextEpisodeKey = null
                    val errMsg = t.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't load S$nextSeason · E$nextEpisode right now. Please try again."
                    _uiState.update {
                        it.copy(
                            isTransitioningNextEpisode = false,
                            transitioningEpisodeLabel = null,
                            errorMessage = errMsg,
                            playbackNoticeMessage = errMsg
                        )
                    }
                }
            }
        }
    }

    fun logAutoplayRejected() {
        val currentState = _uiState.value
        val summary = currentState.summary ?: return
        val (nextSeason, nextEpisode) = currentState.nextEpisodeTarget ?: return
        viewModelScope.launch {
            intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                summary = summary,
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.AUTOPLAY_REJECTED,
                seasonNumber = nextSeason,
                episodeNumber = nextEpisode
            )
        }
    }

    fun logSegmentSkipped(segmentType: String, fromMs: Long, toMs: Long, autoSeek: Boolean) {
        val currentState = _uiState.value
        val summary = currentState.summary ?: return
        viewModelScope.launch {
            intelligenceSignalLogger?.logSegmentSkipped(
                summary = summary,
                segmentType = segmentType,
                fromMs = fromMs,
                toMs = toMs,
                autoSeek = autoSeek,
                seasonNumber = currentState.seasonNumber,
                episodeNumber = currentState.episodeNumber
            )
        }
    }

    fun updatePlaybackPosition(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        if (clamped <= 0L) return
        _uiState.update { it.copy(startPositionMs = clamped) }
    }

    fun fetchSegmentMarkersIfNeeded(durationMs: Long) {
        val state = _uiState.value
        val providerId = state.summary?.providerId ?: activeProviderId
        val titleId = state.activeTitleId.ifBlank { state.summary?.id.orEmpty() }
        if (providerId.isBlank() || titleId.isBlank()) return
        val normalizedDurationMs = durationMs.takeIf { it > 0L }
        val durBucketSec = normalizedDurationMs?.let { (it / 30_000L) * 30L } ?: 0L
        val imdbId = state.summary?.imdbId?.trim()?.takeIf { it.isNotEmpty() }
        val key = "${state.episodeKey}:${imdbId.orEmpty()}:$durBucketSec"
        if (loadedSegmentsKey == key) return
        val prevKey = loadedSegmentsKey
        if (prevKey != null && prevKey.startsWith("${state.episodeKey}:${imdbId.orEmpty()}:") && !prevKey.endsWith(":0") && durBucketSec == 0L) {
            return
        }
        loadedSegmentsKey = key
        val snapshotEpisodeKey = state.episodeKey
        val season = state.seasonNumber
        val episode = state.episodeNumber
        segmentsJob?.cancel()
        segmentsJob = viewModelScope.launch {
            val markers = runCatching {
                moviesRepository.fetchSegmentMarkers(
                    providerId = providerId,
                    titleId = titleId,
                    seasonNumber = season,
                    episodeNumber = episode,
                    durationMs = normalizedDurationMs,
                    imdbId = imdbId
                )
            }.getOrNull()
            if (markers == null) {
                if (loadedSegmentsKey == key) {
                    loadedSegmentsKey = null
                }
                return@launch
            }
            _uiState.update { current ->
                if (current.episodeKey == snapshotEpisodeKey) {
                    val existing = current.segmentMarkers
                    val merged = if (markers.markers.isEmpty() && existing != null && existing.markers.isNotEmpty()) {
                        existing
                    } else {
                        markers
                    }
                    current.copy(segmentMarkers = merged)
                } else {
                    current
                }
            }
        }
    }

    fun logPlaybackMilestone(
        type: com.laterbox.app.intelligence.model.ExperienceSignalType,
        positionMs: Long,
        durationMs: Long
    ) {
        val state = _uiState.value
        val summary = state.summary ?: return
        val logger = intelligenceSignalLogger ?: return
        viewModelScope.launch {
            logger.logPlaybackMilestoneLocal(
                summary = summary,
                signalType = type,
                positionMs = positionMs,
                durationMs = durationMs,
                seasonNumber = state.seasonNumber,
                episodeNumber = state.episodeNumber
            )
        }
    }

    fun saveProgress(positionMs: Long, durationMs: Long) {
        saveProgressInternal(
            positionMs = positionMs,
            durationMs = durationMs,
            expectedEpisodeKey = null,
            isPlaybackEnded = false,
            isGenuineTick = true
        )
    }

    fun saveProgressForEpisode(
        positionMs: Long,
        durationMs: Long,
        expectedEpisodeKey: String
    ) {
        saveProgressInternal(
            positionMs = positionMs,
            durationMs = durationMs,
            expectedEpisodeKey = expectedEpisodeKey,
            isPlaybackEnded = false,
            isGenuineTick = true
        )
    }

    fun saveProgressWithPlaybackState(
        positionMs: Long,
        durationMs: Long,
        expectedEpisodeKey: String,
        isPlaybackEnded: Boolean,
        isGenuineTick: Boolean
    ) {
        saveProgressInternal(
            positionMs = positionMs,
            durationMs = durationMs,
            expectedEpisodeKey = expectedEpisodeKey,
            isPlaybackEnded = isPlaybackEnded,
            isGenuineTick = isGenuineTick
        )
    }

    private fun saveProgressInternal(
        positionMs: Long,
        durationMs: Long,
        expectedEpisodeKey: String?,
        isPlaybackEnded: Boolean,
        isGenuineTick: Boolean
    ) {
        val state = _uiState.value
        if (expectedEpisodeKey != null && state.episodeKey != expectedEpisodeKey) return
        val clamped = positionMs.coerceAtLeast(0L)
        if (clamped > 0L) {
            _uiState.update { current ->
                if (expectedEpisodeKey != null && current.episodeKey != expectedEpisodeKey) {
                    current
                } else {
                    current.copy(startPositionMs = clamped)
                }
            }
        }
        val localAssetId = state.activeLocalAssetId
        val localProgressDao = downloadPlaybackProgressDao
        if (!localAssetId.isNullOrBlank() && localProgressDao != null && (clamped > 0L || durationMs > 0L)) {
            val cleanDur = durationMs.coerceAtLeast(0L)
            val progressKey = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey
                .fromSourceRef(state.activeLocalSourceRef) ?: "asset:$localAssetId"
            viewModelScope.launch {
                runCatching {
                    localProgressDao.upsert(
                        com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressEntity(
                            progressKey = progressKey,
                            assetId = localAssetId,
                            sourceRef = state.activeLocalSourceRef,
                            positionMs = clamped,
                            durationMs = cleanDur,
                            updatedAt = clockMs()
                        )
                    )
                }
            }
        }
        val summary = state.summary ?: return
        val seasonNumber = state.seasonNumber
        val episodeNumber = state.episodeNumber
        val episodeLabel = state.episodeLabel
        if (clamped < 1_000L && durationMs <= 0L) return

        val epKey = state.episodeKey
        val now = clockMs()
        val prevSample = lastSavedPositionByEpisode[epKey]
        val deltaMs = if (isGenuineTick && prevSample != null) {
            val posAdvance = (clamped - prevSample.first).coerceIn(0L, 60_000L)
            val wallAdvance = (now - prevSample.second).coerceIn(0L, 60_000L)
            minOf(posAdvance, wallAdvance + 1_500L)
        } else 0L
        lastSavedPositionByEpisode[epKey] = clamped to now

        val outroStartMs = state.segmentMarkers?.outroMarker?.startMs
        val hasPostCredits = com.laterbox.app.movies.domain.engine.SmartAutoplayController
            .hasPostCreditsOrPreviewAfterOutro(state.segmentMarkers)

        viewModelScope.launch {
            if (clamped >= 3_000L && loggedStartKeys.add(summary.stableMediaKey)) {
                val activeAudioLang = state.preferredAudioLanguage?.takeIf { it.isNotBlank() }
                    ?: state.fallbackDubLabel?.takeIf { it.isNotBlank() }
                    ?: summary.language?.takeIf { it.isNotBlank() }
                val activeSubLang = state.selectedSubtitleTrack?.let { sub ->
                    sub.languageCode.takeIf { it.isNotBlank() } ?: sub.language.takeIf { it.isNotBlank() }
                }
                val isDubActive = state.fallbackDubLabel != null || (
                    !state.preferredAudioLanguage.isNullOrBlank() &&
                        !summary.language.isNullOrBlank() &&
                        !state.preferredAudioLanguage.equals(summary.language, ignoreCase = true)
                    )
                runCatching {
                    moviesRepository.logPlaybackStarted(
                        item = summary,
                        audioTrackLanguage = activeAudioLang,
                        subtitleLanguage = activeSubLang,
                        isDub = isDubActive,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber
                    )
                }
            }
            val telemetryRepo = moviesRepository as? com.laterbox.app.movies.domain.repository.WatchProgressTelemetryRepository
            if (telemetryRepo != null) {
                telemetryRepo.saveWatchProgressDetailed(
                    item = summary,
                    positionMs = clamped,
                    durationMs = durationMs,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    episodeLabel = episodeLabel,
                    isPlaybackEnded = isPlaybackEnded,
                    cumulativeWatchedDeltaMs = deltaMs,
                    outroStartMs = outroStartMs,
                    hasPostCreditsOrPreview = hasPostCredits,
                    isGenuineTick = isGenuineTick
                )
            } else {
                moviesRepository.saveWatchProgress(
                    item = summary,
                    positionMs = clamped,
                    durationMs = durationMs,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    episodeLabel = episodeLabel
                )
            }
        }
    }

    fun reportPlaybackExit(positionMs: Long, durationMs: Long) {
        val state = _uiState.value
        val summary = state.summary ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        if (durationMs >= 600_000L &&
            clamped in 5_000L..120_000L &&
            (clamped.toFloat() / durationMs.toFloat()) < 0.06f &&
            loggedEarlyExitKeys.add(summary.stableMediaKey)
        ) {
            viewModelScope.launch {
                runCatching { moviesRepository.logEarlyPlaybackExit(summary) }
            }
        } else if (durationMs > 0L &&
            clamped >= 15_000L &&
            (clamped.toFloat() / durationMs.toFloat()) < 0.85f
        ) {
            viewModelScope.launch {
                intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                    summary = summary,
                    signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_ABANDONED,
                    positionMs = clamped,
                    durationMs = durationMs,
                    seasonNumber = state.seasonNumber,
                    episodeNumber = state.episodeNumber
                )
            }
        }
    }

    fun downloadSource(source: PlaybackSource) {
        val bridge = moviesDownloadBridge ?: return
        val state = _uiState.value
        val summary = state.summary ?: return
        if (state.isEnqueuingDownload) return

        viewModelScope.launch {
            _uiState.update { it.copy(isEnqueuingDownload = true, downloadStatusMessage = null) }
            bridge.enqueueAuthorisedDownload(
                summary = summary,
                source = source,
                seasonNumber = state.seasonNumber,
                episodeNumber = state.episodeNumber,
                episodeLabel = state.episodeLabel
            ).fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isEnqueuingDownload = false,
                            downloadStatusMessage = "Queued ${source.qualityLabel} download in Laterbox Downloads."
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isEnqueuingDownload = false,
                            downloadStatusMessage = error.message ?: "Could not enqueue download."
                        )
                    }
                }
            )
        }
    }

    fun clearDownloadStatus() {
        _uiState.update { it.copy(downloadStatusMessage = null) }
    }

    fun clearPlaybackNotice() {
        _uiState.update { it.copy(playbackNoticeMessage = null) }
    }

    companion object {
        /**
         * Resolves the Next Episode preview thumbnail using strict 4-tier priority:
         * 1. Actual next-episode still URL (must be distinct from current episode's still)
         * 2. Local frame/thumbnail of the downloaded next episode (must be distinct from current episode's local thumbnail)
         * 3. Series poster URL (never series backdrop or current episode image)
         * 4. Null (no thumbnail; render label only)
         */
        fun resolveNextEpisodeThumbnail(
            nextEpisodeStillUrl: String?,
            currentEpisodeStillUrl: String?,
            nextLocalThumbnailPath: String?,
            currentLocalThumbnailPath: String?,
            seriesPosterUrl: String?
        ): Pair<String?, NextEpisodeThumbnailSource> {
            val cleanCurrentStill = currentEpisodeStillUrl?.trim()?.takeIf { it.isNotBlank() }
            val cleanNextStill = nextEpisodeStillUrl?.trim()?.takeIf { it.isNotBlank() }
            if (cleanNextStill != null && !cleanNextStill.equals(cleanCurrentStill, ignoreCase = true)) {
                return cleanNextStill to NextEpisodeThumbnailSource.EPISODE_STILL
            }
            val cleanCurrentLocal = currentLocalThumbnailPath?.trim()?.takeIf { it.isNotBlank() }
            val cleanNextLocal = nextLocalThumbnailPath?.trim()?.takeIf { it.isNotBlank() }
            if (cleanNextLocal != null &&
                !cleanNextLocal.equals(cleanCurrentLocal, ignoreCase = true) &&
                !cleanNextLocal.equals(cleanCurrentStill, ignoreCase = true)
            ) {
                return cleanNextLocal to NextEpisodeThumbnailSource.LOCAL_FRAME
            }
            val cleanPoster = seriesPosterUrl?.trim()?.takeIf { it.isNotBlank() }
            if (cleanPoster != null) {
                return cleanPoster to NextEpisodeThumbnailSource.SERIES_POSTER
            }
            return null to NextEpisodeThumbnailSource.NONE
        }

        fun pickPreferredSource(
            sources: List<PlaybackSource>,
            preferredQualityHeight: Int
        ): PlaybackSource? {
            if (sources.isEmpty()) return null
            val target = preferredQualityHeight.coerceIn(240, 2160)
            return sources
                .filter { it.qualityHeight in 1..target }
                .maxByOrNull { it.qualityHeight }
                ?: sources.minByOrNull { abs(it.qualityHeight - target) }
                ?: sources.firstOrNull()
        }

        fun pickNextFallbackSource(
            sources: List<PlaybackSource>,
            failedUrls: Set<String>,
            preferredQualityHeight: Int,
            cooledHosts: Set<String> = emptySet()
        ): PlaybackSource? {
            val remaining = sources.filter { it.url.isNotBlank() && it.url.trim() !in failedUrls }
            if (remaining.isEmpty()) return null
            if (cooledHosts.isNotEmpty()) {
                val cooledDomains = cooledHosts
                    .mapNotNull { CdnFailureDomainResolver.resolve(it) ?: it.trim().lowercase().takeIf { raw -> raw.isNotEmpty() } }
                    .toSet()
                val uncooled = remaining.filter { src ->
                    val domain = CdnFailureDomainResolver.resolve(src.url)
                    domain == null || domain !in cooledDomains
                }
                if (uncooled.isNotEmpty()) {
                    return pickPreferredSource(uncooled, preferredQualityHeight) ?: uncooled.firstOrNull()
                }
                return null
            }
            return pickPreferredSource(remaining, preferredQualityHeight) ?: remaining.firstOrNull()
        }

        private fun classifyPlaybackFailureCategory(httpStatusCode: Int?): String = when (httpStatusCode) {
            429 -> "RATE_LIMITED"
            401, 403 -> "AUTH_EXPIRED_OR_FORBIDDEN"
            404, 410 -> "URL_EXPIRED_OR_NOT_FOUND"
            in 500..599 -> "UPSTREAM_SERVER_ERROR"
            null -> "NETWORK_OR_IO_ERROR"
            else -> "HTTP_$httpStatusCode"
        }

        private fun sourceAuthFingerprint(source: PlaybackSource): String? {
            val authEntries = source.headers.entries
                .filter { (key, value) ->
                    value.isNotBlank() && (
                        com.laterbox.app.network.MediaHeaderScope.isStreamScopedAuthHeader(key) ||
                            key.equals("Authorization", ignoreCase = true)
                        )
                }
                .sortedBy { it.key.lowercase(java.util.Locale.ROOT) }
            if (authEntries.isEmpty()) return null
            return authEntries.joinToString("\n") { "${it.key.lowercase(java.util.Locale.ROOT)}=${it.value.trim()}" }
        }

        private fun computeNextEpisodeTarget(
            seasonNumber: Int?,
            episodeNumber: Int?,
            seasons: List<SeasonSummary>
        ): Pair<Int, Int>? {
            val s = seasonNumber ?: return null
            val e = episodeNumber ?: return null
            if (seasons.isEmpty()) return null
            val ordered = seasons.sortedBy { it.seasonNumber }
            val currentIdx = ordered.indexOfFirst { it.seasonNumber == s }
            if (currentIdx < 0) return null
            val currentSeason = ordered[currentIdx]
            if (currentSeason.episodeCount > 0 && e < currentSeason.episodeCount) {
                return s to (e + 1)
            }
            val nextSeason = ordered.getOrNull(currentIdx + 1)
            return if (nextSeason != null && (nextSeason.episodeCount <= 0 || nextSeason.episodeCount >= 1)) {
                nextSeason.seasonNumber to 1
            } else {
                null
            }
        }
    }
}
