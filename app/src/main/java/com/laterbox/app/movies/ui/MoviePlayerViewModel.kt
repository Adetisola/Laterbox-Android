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

data class NextEpisodePreview(
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val episodeLabel: String,
    val thumbnailUrl: String?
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
    val segmentMarkers: com.laterbox.app.intelligence.model.TitleSegmentMarkers? = null
) {
    val episodeKey: String
        get() = "${activeTitleId}:${seasonNumber ?: 0}:${episodeNumber ?: 0}"

    val nextEpisodeTarget: Pair<Int, Int>?
        get() {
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

class MoviePlayerViewModel(
    private val moviesRepository: MoviesRepository,
    private val moviesDownloadBridge: MoviesDownloadBridge? = null,
    private val userPreferencesRepository: UserPreferencesRepository? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val intelligenceSignalLogger: com.laterbox.app.intelligence.IntelligenceSignalLogger? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(MoviePlayerUiState())
    val uiState: StateFlow<MoviePlayerUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var segmentsJob: Job? = null
    private var loadedKey: String? = null
    private var loadedSegmentsKey: String? = null
    private var activeProviderId: String = ""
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
        forceReload: Boolean = false
    ) {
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
                _uiState.value = cached.copy(playbackPreferences = _uiState.value.playbackPreferences)
                return
            }
        }
        if (!forceReload && loadedKey == key && _uiState.value.resolution != null) return
        loadedKey = key
        activeProviderId = providerId
        rateLimitedDomainsUntilMs.clear()
        failedSourceAuthFingerprints.clear()

        loadJob?.cancel()
        segmentsJob?.cancel()
        loadedSegmentsKey = null
        _uiState.update {
            MoviePlayerUiState(
                isLoading = true,
                activeTitleId = titleId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                playbackPreferences = it.playbackPreferences
            )
        }
        loadJob = viewModelScope.launch {
            val currentPrefs = userPreferencesRepository?.userPreferencesFlow?.firstOrNull()?.let { prefs ->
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

            loadedSegmentsKey = null
            _uiState.update {
                it.copy(
                    playbackPreferences = currentPrefs,
                    segmentMarkers = null,
                    introWindow = null,
                    recapWindow = null
                )
            }

            val seriesPrefs = moviesRepository.getSeriesPreferences(providerId, titleId)
            val fastOfflineAsset = moviesRepository.findOfflineEpisodeAsset(
                providerId = providerId,
                titleId = titleId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber
            )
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
                        NextEpisodePreview(
                            seasonNumber = target.first,
                            episodeNumber = target.second,
                            title = "Episode ${target.second}",
                            episodeLabel = "S${target.first} · E${target.second}",
                            thumbnailUrl = summary.backdropUrl ?: summary.posterUrl
                        )
                    }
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
                            errorMessage = null
                        )
                    }
                    val isMovieBoxKnownUnavailable = providerId == "moviebox" &&
                        moviesRepository.movieBoxAvailability.value.status ==
                        com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus.UNAVAILABLE
                    val shouldRefreshMissingMetadata = (summary.imdbId.isNullOrBlank() || details == null) &&
                        !(defaultSource?.isOfflineLocal == true && isMovieBoxKnownUnavailable)
                    if (shouldRefreshMissingMetadata) {
                        viewModelScope.launch {
                            val refreshed = runCatching {
                                moviesRepository.getDetails(providerId, titleId, forceRefresh = false).getOrNull()
                            }.getOrNull()
                            val resolvedImdb = refreshed?.summary?.imdbId?.trim()?.takeIf { it.isNotEmpty() }
                            if (resolvedImdb != null || (details == null && refreshed != null)) {
                                _uiState.update { current ->
                                    val curSum = current.summary
                                    if (curSum != null && curSum.id == titleId) {
                                        current.copy(
                                            summary = curSum.copy(
                                                imdbId = curSum.imdbId?.takeIf { it.isNotBlank() } ?: resolvedImdb
                                            ),
                                            seasons = if (current.seasons.isEmpty() && refreshed != null) refreshed.seasons else current.seasons
                                        )
                                    } else {
                                        current
                                    }
                                }
                            }
                        }
                    }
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

            if (!hasPreferredDubLang) {
                // Common fast path: fetch details and resolve stream concurrently so neither blocks the other.
                val (loadedDetails, loadedResult) = coroutineScope {
                    val detailsDeferred = async {
                        moviesRepository.getDetails(providerId, titleId, forceRefresh = false).getOrNull()
                    }
                    val playbackDeferred = async {
                        moviesRepository.resolvePlayback(providerId, titleId, seasonNumber, episodeNumber)
                    }
                    detailsDeferred.await() to playbackDeferred.await()
                }
                preferredDubRef = null
                effectiveTitleId = titleId
                details = loadedDetails
                result = loadedResult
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
                                NextEpisodePreview(
                                    seasonNumber = nextS,
                                    episodeNumber = nextE,
                                    title = "Episode $nextE",
                                    episodeLabel = "S$nextS · E$nextE",
                                    thumbnailUrl = summary.backdropUrl ?: summary.posterUrl
                                )
                            }

                            // Emit playback state immediately so ExoPlayer begins buffering without waiting for episode stills.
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
                                    playbackNoticeMessage = fallbackDub?.let { label -> "Playing $label version" }
                                )
                            }

                            // Enrich episode artwork & Up-Next preview in the background without stalling playback start.
                            if ((seasonNumber != null && episodeNumber != null) || nextTarget != null) {
                                viewModelScope.launch {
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
                                        NextEpisodePreview(
                                            seasonNumber = nextTarget.first,
                                            episodeNumber = nextTarget.second,
                                            title = nextEpItem?.title?.takeIf { it.isNotBlank() }
                                                ?: "Episode ${nextTarget.second}",
                                            episodeLabel = "S${nextTarget.first} · E${nextTarget.second}",
                                            thumbnailUrl = nextEpItem?.stillUrl
                                                ?: summary.backdropUrl
                                                ?: summary.posterUrl
                                        )
                                    } else {
                                        null
                                    }
                                    _uiState.update { state ->
                                        if (state.activeTitleId == effectiveTitleId && state.episodeLabel == epLabel) {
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

    fun selectSource(source: PlaybackSource, currentPositionMs: Long) {
        val cleanUrl = source.url.trim()
        if (cleanUrl.isNotEmpty()) {
            failedSourceAuthFingerprints.remove(cleanUrl)
        }
        _uiState.update {
            it.copy(
                selectedSource = source,
                isPlayingOffline = source.isOfflineLocal,
                startPositionMs = currentPositionMs.coerceAtLeast(0L),
                failedSourceUrls = it.failedSourceUrls - cleanUrl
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

        loadedKey = "$providerId:$targetId:${seasonNumber ?: 0}:${episodeNumber ?: 0}"
        loadedSegmentsKey = null
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    preferredAudioLanguage = dub.language,
                    fallbackDubLabel = null,
                    playbackNoticeMessage = null,
                    errorMessage = null,
                    segmentMarkers = null,
                    introWindow = null,
                    recapWindow = null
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
            val dubDetails = moviesRepository.getDetails(providerId, targetId, forceRefresh = false).getOrNull()
            moviesRepository.resolvePlayback(providerId, targetId, seasonNumber, episodeNumber).fold(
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
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.message?.takeIf { m -> m.isNotBlank() }
                                ?: "Unable to switch audio dub stream."
                        )
                    }
                }
            )
        }
    }

    fun playNextEpisode() {
        val currentState = _uiState.value
        val (nextSeason, nextEpisode) = currentState.nextEpisodeTarget ?: return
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
        val providerId = currentState.summary?.providerId ?: activeProviderId
        val titleId = currentState.activeTitleId.ifBlank { currentState.summary?.id.orEmpty() }
        if (providerId.isBlank() || titleId.isBlank()) return
        load(
            providerId = providerId,
            titleId = titleId,
            seasonNumber = nextSeason,
            episodeNumber = nextEpisode,
            forceReload = true
        )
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
        val summary = state.summary ?: return
        val seasonNumber = state.seasonNumber
        val episodeNumber = state.episodeNumber
        val episodeLabel = state.episodeLabel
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
