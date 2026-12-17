package com.laterbox.app.movies.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.laterbox.app.BuildConfig
import com.laterbox.app.data.preferences.SubtitleStyleConfig
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.movies.data.download.MoviesDownloadBridge
import com.laterbox.app.movies.domain.engine.MoviesDiscoveryEngine
import com.laterbox.app.movies.domain.model.CastMember
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityState
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.movies.domain.model.PersonFilmography
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.ProviderLinkRecord
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SeriesPreferences
import com.laterbox.app.movies.domain.model.SeriesProgressSummary
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.model.ViewingReminderItem
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.reminders.ReminderScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MovieDetailUiState(
    val isLoading: Boolean = true,
    val isRefreshingDetails: Boolean = false,
    val details: MediaDetails? = null,
    val selectedSeasonNumber: Int? = null,
    val episodes: List<EpisodeItem> = emptyList(),
    val onePieceRangeState: OnePieceEpisodeRangeUiState? = null,
    val isLoadingEpisodes: Boolean = false,
    val isLoadingEpisodeSizes: Boolean = false,
    val episodesError: String? = null,
    val playbackResolution: PlaybackResolution? = null,
    val isCheckingPlayback: Boolean = false,
    val playbackError: String? = null,
    val isInWatchlist: Boolean = false,
    val savedPositionMs: Long = 0L,
    val isEnqueuingDownload: Boolean = false,
    val downloadStatusMessage: String? = null,
    val providerLinks: List<ProviderLinkRecord> = emptyList(),
    val activePersonMember: CastMember? = null,
    val selectedPerson: PersonFilmography? = null,
    val isLoadingPerson: Boolean = false,
    val personError: String? = null,
    val isTrailerPlaying: Boolean = false,
    val trailerMuted: Boolean = false,
    val trailerPositionMs: Long = 0L,
    val isTrailerFullscreen: Boolean = false,
    val trailerError: String? = null,
    val subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
    val playbackPreferences: PlayerPlaybackPreferences = PlayerPlaybackPreferences(),
    val seriesProgress: SeriesProgressSummary? = null,
    val nextUnwatchedTarget: Pair<Int, Int>? = null,
    val isTitleCompleted: Boolean = false,
    val collections: List<Collection> = emptyList(),
    val memberCollectionIds: Set<Long> = emptySet(),
    val relatedCollectionIdsByCompositeId: Map<String, Set<Long>> = emptyMap(),
    val offlineMatches: List<OfflineMediaMatch> = emptyList(),
    val viewingReminder: ViewingReminderItem? = null,
    val seriesPreferences: SeriesPreferences? = null,
    val hiddenMediaKeys: Set<String> = emptySet(),
    val rankedRelatedTitles: List<MovieTitleSummary> = emptyList(),
    val completedTitleIds: Set<String> = emptySet(),
    val titleReaction: com.laterbox.app.data.local.entity.TitleReaction? = null,
    val titleReactions: Map<String, com.laterbox.app.data.local.entity.TitleReaction> = emptyMap(),
    val episodeDownloads: Map<Pair<Int, Int>, EpisodeDownloadUiState> = emptyMap(),
    val episodeResolutionPicker: EpisodeResolutionPickerState? = null,
    val actionFeedbackMessage: String? = null,
    val actionErrorMessage: String? = null,
    val errorMessage: String? = null,
    val movieBoxAvailability: MovieBoxAvailabilityState = MovieBoxAvailabilityState(),
    val bulkDownloadPreflight: com.laterbox.app.media.data.download.BulkDownloadPreflight? = null,
    val activeDownloadBatches: List<com.laterbox.app.media.data.download.BulkDownloadBatchProgress> = emptyList()
) {
    fun isTitleCompleted(item: MovieTitleSummary): Boolean =
        item.stableMediaKey in completedTitleIds ||
            item.compositeId in completedTitleIds ||
            (!item.canonicalId.isNullOrBlank() && item.canonicalId in completedTitleIds)

    val isWatchCtaActionable: Boolean
        get() = playbackResolution is PlaybackResolution.Available ||
            (isCheckingPlayback && details?.summary?.isPlayableHint == true && playbackError == null && playbackResolution == null)
}

enum class EpisodeDownloadStatus {
    IDLE,
    STARTING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED
}

data class EpisodeDownloadUiState(
    val status: EpisodeDownloadStatus = EpisodeDownloadStatus.IDLE,
    val taskId: String? = null,
    val progressPercent: Int = 0,
    val qualityLabel: String? = null,
    val errorMessage: String? = null
)

data class EpisodeResolutionPickerState(
    val seasonNumber: Int,
    val episodeNumber: Int,
    val episodeTitle: String,
    val sources: List<PlaybackSource> = emptyList()
)

class MovieDetailViewModel(
    private val moviesRepository: MoviesRepository,
    private val moviesDownloadBridge: MoviesDownloadBridge? = null,
    private val userPreferencesRepository: UserPreferencesRepository? = null,
    private val collectionRepository: CollectionRepository? = null,
    private val reminderScheduler: ReminderScheduler? = null,
    private val computeDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Main.immediate,
    private val mediaRepository: com.laterbox.app.media.domain.repository.MediaRepository? = null,
    private val userUnderstandingRepository: com.laterbox.app.intelligence.UserUnderstandingRepository? = null,
    private val hybridRecommendationCoordinator: com.laterbox.app.intelligence.HybridRecommendationCoordinator? = null,
    private val downloadBatchManager: com.laterbox.app.media.data.download.DownloadBatchManager? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(MovieDetailUiState())
    val uiState: StateFlow<MovieDetailUiState> = _uiState.asStateFlow()

    private val _markingWatchedState = MutableStateFlow<MarkingWatchedToastState>(MarkingWatchedToastState.Idle)
    val markingWatchedState: StateFlow<MarkingWatchedToastState> = _markingWatchedState.asStateFlow()
    private val markWatchedSeq = java.util.concurrent.atomic.AtomicLong(0L)

    private var loadJob: Job? = null
    private var watchlistJob: Job? = null
    private var feedbackJob: Job? = null
    private var libraryObserversJob: Job? = null
    private var episodesJob: Job? = null
    private var episodeSizesJob: Job? = null
    private var playbackJob: Job? = null
    private var personJob: Job? = null
    private var currentKey: Pair<String, String>? = null
    private var loadRequestSeq: Long = 0L
    private var selectedOnePieceRangeKey: String? = null
    private var onePieceRangeOwnerKey: String? = null

    private var observedEpisodeTasks: List<com.laterbox.app.media.domain.model.DownloadTask> = emptyList()
    private val resolvingEpisodes = mutableSetOf<Pair<Int, Int>>()
    private val enqueuingEpisodes = mutableSetOf<Pair<Int, Int>>()
    private val resolvedEpisodeSourcesCache = mutableMapOf<Pair<Int, Int>, List<PlaybackSource>>()
    private val episodeResolveJobs = mutableMapOf<Pair<Int, Int>, Job>()

    init {
        viewModelScope.launch {
            moviesRepository.movieBoxAvailability.collect { availability ->
                _uiState.update { it.copy(movieBoxAvailability = availability) }
            }
        }
        userPreferencesRepository?.let { repo ->
            viewModelScope.launch {
                repo.userPreferencesFlow.collect { prefs ->
                    val style = prefs.toSubtitleStyleConfig()
                    val mappedPrefs = PlayerPlaybackPreferences(
                        doubleTapSeekSeconds = prefs.moviesDoubleTapSeekSeconds.coerceIn(5, 60),
                        swipeToSeekEnabled = prefs.moviesSwipeToSeekEnabled,
                        swipeSeekSensitivity = prefs.moviesSwipeSeekSensitivity,
                        brightnessGestureEnabled = prefs.moviesBrightnessGestureEnabled,
                        volumeGestureEnabled = prefs.moviesVolumeGestureEnabled,
                        autoplayNextEpisode = prefs.moviesAutoplayNextEpisode,
                        autoplayCountdownSeconds = prefs.moviesAutoplayCountdownSeconds.coerceIn(3, 30),
                        showSkipButtons = prefs.moviesShowSkipButtons,
                        autoSkipIntro = prefs.moviesAutoSkipIntro,
                        autoSkipCredits = prefs.moviesAutoSkipCredits,
                        defaultQualityHeight = prefs.moviesDefaultQualityHeight,
                        subtitleStyle = style,
                        ambientModeEnabled = prefs.moviesAmbientModeEnabled
                    )
                    _uiState.update {
                        it.copy(
                            trailerMuted = prefs.moviesTrailerMuted,
                            subtitleStyle = style,
                            playbackPreferences = mappedPrefs
                        )
                    }
                }
            }
        }
        collectionRepository?.let { repo ->
            viewModelScope.launch {
                repo.collectionsSortedByRecency.collect { cols ->
                    _uiState.update { it.copy(collections = cols) }
                }
            }
        }
        viewModelScope.launch {
            moviesRepository.observeOfflineAvailability().collect { matches ->
                _uiState.update { it.copy(offlineMatches = matches) }
                recomputeEpisodeDownloadStates()
            }
        }
        viewModelScope.launch {
            moviesRepository.observeCompletedTitleKeys().collect { completed ->
                _uiState.update { it.copy(completedTitleIds = completed) }
            }
        }
        viewModelScope.launch {
            moviesRepository.observeAllTitleFeedback().collect { list ->
                val mapped = LinkedHashMap<String, com.laterbox.app.data.local.entity.TitleReaction>(list.size * 3)
                for (entry in list) {
                    val reaction = runCatching {
                        com.laterbox.app.data.local.entity.TitleReaction.valueOf(entry.reaction)
                    }.getOrNull() ?: continue
                    mapped[entry.mediaKey] = reaction
                    mapped[entry.compositeId] = reaction
                    entry.canonicalId?.takeIf { it.isNotBlank() }?.let { mapped[it] = reaction }
                }
                _uiState.update { it.copy(titleReactions = mapped) }
            }
        }
        viewModelScope.launch {
            moviesRepository.observeHiddenHistory(100).collect { hidden ->
                val keys = hidden.map { it.stableMediaKey }.toSet()
                _uiState.update { current ->
                    val reranked = current.details?.let { details ->
                        val activeFacets = runCatching {
                            userUnderstandingRepository?.getActiveFacetsForMovies().orEmpty()
                        }.getOrDefault(emptyList())
                        MoviesDiscoveryEngine.rankMoreLikeThis(
                            anchor = details.summary,
                            relatedTitles = details.relatedTitles,
                            candidatePool = emptyList(),
                            hiddenMediaKeys = keys,
                            profile = com.laterbox.app.movies.domain.engine.IntelligenceDiscoveryProfile(
                                enabled = true,
                                facets = activeFacets
                            )
                        )
                    } ?: current.rankedRelatedTitles
                    current.copy(hiddenMediaKeys = keys, rankedRelatedTitles = reranked)
                }
            }
        }
    }

    fun load(providerId: String, titleId: String, forceRefresh: Boolean = false) {
        val key = providerId to titleId
        if (!forceRefresh && currentKey == key && _uiState.value.details != null) return
        val switchedTitle = currentKey != null && currentKey != key
        currentKey = key
        if (switchedTitle) {
            observedEpisodeTasks = emptyList()
            resolvingEpisodes.clear()
            enqueuingEpisodes.clear()
            resolvedEpisodeSourcesCache.clear()
            episodeResolveJobs.values.forEach { it.cancel() }
            episodeResolveJobs.clear()
            _uiState.update { it.copy(episodeResolutionPicker = null, episodeDownloads = emptyMap()) }
        }

        watchlistJob?.cancel()
        watchlistJob = viewModelScope.launch {
            moviesRepository.observeIsInWatchlist("$providerId:$titleId").collect { inWatchlist ->
                _uiState.update { it.copy(isInWatchlist = inWatchlist) }
            }
        }

        feedbackJob?.cancel()
        feedbackJob = viewModelScope.launch {
            moviesRepository.observeTitleReaction(providerId, titleId).collect { reaction ->
                _uiState.update { it.copy(titleReaction = reaction) }
            }
        }

        libraryObserversJob?.cancel()
        libraryObserversJob = viewModelScope.launch {
            downloadBatchManager?.let { mgr ->
                launch {
                    mgr.observeBatchesForTitle(titleId).collect { batches ->
                        _uiState.update { it.copy(activeDownloadBatches = batches) }
                    }
                }
            }
            launch {
                moviesRepository.observeSeriesProgress(providerId, titleId).collect { progress ->
                    val currentDetails = _uiState.value.details
                    val isEpisodic = currentDetails?.summary?.kind?.isEpisodic == true
                    val epMap = _uiState.value.selectedSeasonNumber?.let { sn ->
                        if (_uiState.value.episodes.isNotEmpty()) mapOf(sn to _uiState.value.episodes) else emptyMap()
                    } ?: emptyMap()
                    val effectiveSeasons = when {
                        currentDetails == null || !isEpisodic -> emptyList()
                        currentDetails.seasons.isNotEmpty() -> currentDetails.seasons
                        _uiState.value.episodes.isNotEmpty() -> {
                            _uiState.value.episodes.groupBy { it.seasonNumber }.map { (sn, eps) ->
                                SeasonSummary(
                                    seasonNumber = sn,
                                    episodeCount = eps.size,
                                    availableEpisodes = eps.map { it.episodeNumber }
                                )
                            }
                        }
                        else -> emptyList()
                    }
                    val nextTarget = if (isEpisodic && effectiveSeasons.isNotEmpty()) {
                        moviesRepository.computeNextUnwatchedEpisode(
                            currentDetails!!.summary.providerId,
                            currentDetails.summary.id,
                            effectiveSeasons,
                            epMap
                        )
                    } else null
                    val seriesCompleted = isEpisodic &&
                        effectiveSeasons.isNotEmpty() &&
                        progress.totalWatchedEpisodes > 0 &&
                        nextTarget == null
                    _uiState.update { current ->
                        current.copy(
                            seriesProgress = progress,
                            nextUnwatchedTarget = if (isEpisodic) nextTarget else current.nextUnwatchedTarget,
                            isTitleCompleted = if (isEpisodic) seriesCompleted else current.isTitleCompleted
                        )
                    }
                }
            }
            launch {
                combine(
                    moviesRepository.observeTitleCompleted(providerId, titleId),
                    moviesRepository.observeMovieWatchHistory(200),
                    _uiState.map { it.details?.summary }.distinctUntilChanged()
                ) { directCompleted, history, summary ->
                    if (summary?.kind == MediaKind.MOVIE) {
                        val mKey = summary.stableMediaKey
                        val historyCompleted = history.any {
                            (it.stableMediaKey == mKey || it.compositeId == summary.compositeId) && it.isCompleted
                        }
                        directCompleted || historyCompleted
                    } else {
                        null
                    }
                }.collect { movieCompleted ->
                    if (movieCompleted != null) {
                        _uiState.update { it.copy(isTitleCompleted = movieCompleted) }
                    }
                }
            }
            launch {
                moviesRepository.observeCollectionIdsForMedia(providerId, titleId).collect { ids ->
                    _uiState.update { it.copy(memberCollectionIds = ids.toSet()) }
                }
            }
            launch {
                moviesRepository.observeViewingReminderForTitle(providerId, titleId).collect { rem ->
                    _uiState.update { it.copy(viewingReminder = rem) }
                }
            }
            launch {
                moviesRepository.observeSeriesPreferences(providerId, titleId).collect { prefs ->
                    _uiState.update { it.copy(seriesPreferences = prefs) }
                }
            }
            mediaRepository?.let { mediaRepo ->
                launch {
                    val prefix = "${providerId.trim()}|${titleId.trim()}|"
                    mediaRepo.observeTasksBySourceRefPrefix(prefix).collect { tasks ->
                        observedEpisodeTasks = tasks
                        recomputeEpisodeDownloadStates()
                    }
                }
            }
        }

        loadJob?.cancel()
        playbackJob?.cancel()
        episodesJob?.cancel()
        episodeSizesJob?.cancel()
        personJob?.cancel()
        val requestSeq = ++loadRequestSeq
        val traceId = com.laterbox.app.diagnostics.NetworkWaterfallLogger.beginDetailOpen("$providerId:$titleId")
        val cachedSummary = moviesRepository.getCachedSummary(providerId, titleId)
        loadJob = viewModelScope.launch {
            val prev = _uiState.value
            val cachedFast = if (!forceRefresh) {
                moviesRepository.getCachedDetailsFast(providerId, titleId)
            } else null
            launch {
                runCatching { moviesRepository.reconcileOfflineAssetsExist() }
            }
            val fastSummary = cachedFast?.details?.summary ?: cachedSummary
            val cachedIsSeries = fastSummary?.kind?.isEpisodic == true
            val prefillSeason = if (cachedIsSeries) {
                cachedFast?.details?.seasons?.firstOrNull()?.seasonNumber ?: 1
            } else null
            val prefillEp = if (cachedIsSeries) 1 else null
            var startedEpisodesSeason: Int? = null
            var startedPlaybackTarget: Pair<Int?, Int?>? = null

            if (cachedFast != null) {
                _uiState.update { current ->
                    MovieDetailUiState(
                        isLoading = false,
                        isRefreshingDetails = cachedFast.isStale,
                        details = cachedFast.details,
                        selectedSeasonNumber = prefillSeason,
                        isInWatchlist = current.isInWatchlist,
                        trailerMuted = current.trailerMuted,
                        subtitleStyle = current.subtitleStyle,
                        playbackPreferences = current.playbackPreferences,
                        collections = current.collections,
                        memberCollectionIds = current.memberCollectionIds,
                        offlineMatches = current.offlineMatches,
                        hiddenMediaKeys = current.hiddenMediaKeys,
                        episodeDownloads = current.episodeDownloads,
                        movieBoxAvailability = moviesRepository.movieBoxAvailability.value
                    )
                }
                com.laterbox.app.diagnostics.NetworkWaterfallLogger.markDetailFirstPaint(traceId)
                // For series, resolve the user's resume episode from local Room (~2ms) BEFORE firing
                // checkPlayback so we never waste an S1E1 stream call or launch S1E1 on optimistic tap.
                val resolvedResumeTarget = if (cachedIsSeries) {
                    runCatching {
                        moviesRepository.computeNextUnwatchedEpisode(
                            providerId = cachedFast.details.summary.providerId,
                            titleId = cachedFast.details.summary.id,
                            seasons = cachedFast.details.seasons
                        )
                    }.getOrNull()
                } else null
                val effectiveSeason = if (cachedIsSeries) resolvedResumeTarget?.first ?: prefillSeason else null
                val effectiveEp = if (cachedIsSeries) resolvedResumeTarget?.second ?: prefillEp else null
                if (resolvedResumeTarget != null) {
                    _uiState.update {
                        it.copy(
                            selectedSeasonNumber = effectiveSeason,
                            nextUnwatchedTarget = resolvedResumeTarget
                        )
                    }
                }
                if (cachedIsSeries && effectiveSeason != null) {
                    startedEpisodesSeason = effectiveSeason
                    loadEpisodes(cachedFast.details.summary.providerId, cachedFast.details.summary.id, effectiveSeason)
                }
                startedPlaybackTarget = effectiveSeason to effectiveEp
                checkPlayback(cachedFast.details.summary.providerId, cachedFast.details.summary.id, effectiveSeason, effectiveEp)
            } else if (cachedSummary != null) {
                _uiState.update { current ->
                    MovieDetailUiState(
                        isLoading = false,
                        isRefreshingDetails = true,
                        details = MediaDetails(summary = cachedSummary),
                        selectedSeasonNumber = prefillSeason,
                        isInWatchlist = current.isInWatchlist,
                        trailerMuted = current.trailerMuted,
                        subtitleStyle = current.subtitleStyle,
                        playbackPreferences = current.playbackPreferences,
                        collections = current.collections,
                        memberCollectionIds = current.memberCollectionIds,
                        offlineMatches = current.offlineMatches,
                        hiddenMediaKeys = current.hiddenMediaKeys,
                        episodeDownloads = current.episodeDownloads,
                        movieBoxAvailability = moviesRepository.movieBoxAvailability.value
                    )
                }
                com.laterbox.app.diagnostics.NetworkWaterfallLogger.markDetailFirstPaint(traceId)
                if (cachedIsSeries && prefillSeason != null) {
                    startedEpisodesSeason = prefillSeason
                    loadEpisodes(cachedSummary.providerId, cachedSummary.id, prefillSeason)
                }
                startedPlaybackTarget = prefillSeason to prefillEp
                checkPlayback(cachedSummary.providerId, cachedSummary.id, prefillSeason, prefillEp)
            } else {
                _uiState.update { current ->
                    MovieDetailUiState(
                        isLoading = true,
                        isRefreshingDetails = true,
                        isInWatchlist = current.isInWatchlist,
                        trailerMuted = current.trailerMuted,
                        subtitleStyle = current.subtitleStyle,
                        playbackPreferences = current.playbackPreferences,
                        collections = current.collections,
                        memberCollectionIds = current.memberCollectionIds,
                        offlineMatches = current.offlineMatches,
                        hiddenMediaKeys = current.hiddenMediaKeys,
                        episodeDownloads = current.episodeDownloads,
                        movieBoxAvailability = moviesRepository.movieBoxAvailability.value
                    )
                }
                if (!providerId.equals("tvmaze", ignoreCase = true)) {
                    startedPlaybackTarget = null to null
                    checkPlayback(providerId, titleId, null, null)
                }
            }

            val detailsStartMs = com.laterbox.app.diagnostics.NetworkWaterfallLogger.nowWallMs()
            val result = when {
                cachedFast != null && !cachedFast.isStale -> Result.success(cachedFast.details)
                cachedFast != null && cachedFast.isStale -> moviesRepository.getDetails(providerId, titleId, forceRefresh = true)
                else -> moviesRepository.getDetails(providerId, titleId, forceRefresh)
            }
            val detailsDurMs = (com.laterbox.app.diagnostics.NetworkWaterfallLogger.nowWallMs() - detailsStartMs).coerceAtLeast(0L)
            if (loadRequestSeq != requestSeq) return@launch
            result.fold(
                onSuccess = { details ->
                    com.laterbox.app.diagnostics.NetworkWaterfallLogger.recordCall(
                        callGroup = "repository.getDetails",
                        startElapsedMs = detailsStartMs,
                        durationMs = detailsDurMs,
                        cacheStatus = com.laterbox.app.diagnostics.NetworkWaterfallLogger.CacheStatus.NETWORK,
                        blockingFirstPaint = cachedSummary == null,
                        explicitTraceId = traceId
                    )
                    val isSeries = details.summary.kind.isEpisodic
                    val defaultSeason = if (isSeries) {
                        details.seasons.firstOrNull()?.seasonNumber ?: 1
                    } else null

                    _uiState.update { current ->
                        val effectiveSeason = current.selectedSeasonNumber ?: defaultSeason
                        val updatedRanges = buildOnePieceRangesFor(
                            details = details,
                            seasonNumber = effectiveSeason,
                            episodes = current.episodes,
                            targetEpisodeHint = current.nextUnwatchedTarget?.second
                        )
                        current.copy(
                            isLoading = false,
                            isRefreshingDetails = false,
                            details = details,
                            selectedSeasonNumber = effectiveSeason,
                            onePieceRangeState = updatedRanges,
                            movieBoxAvailability = moviesRepository.movieBoxAvailability.value,
                            errorMessage = null
                        )
                    }
                    com.laterbox.app.diagnostics.NetworkWaterfallLogger.markDetailFirstPaint(traceId)

                    if (details.summary.kind == MediaKind.MOVIE &&
                        (details.summary.durationMinutes == null || details.summary.durationMinutes <= 0)
                    ) {
                        launch {
                            val resolved = moviesRepository.enrichMissingMovieDurations(
                                items = listOf(details.summary),
                                maxItems = 1
                            )
                            val enrichedMinutes = resolved[details.summary.compositeId]
                            if (enrichedMinutes != null &&
                                enrichedMinutes > 0 &&
                                loadRequestSeq == requestSeq
                            ) {
                                _uiState.update { current ->
                                    val curDetails = current.details ?: return@update current
                                    if (curDetails.summary.compositeId != details.summary.compositeId ||
                                        curDetails.summary.kind != MediaKind.MOVIE
                                    ) {
                                        return@update current
                                    }
                                    current.copy(
                                        details = curDetails.copy(
                                            summary = curDetails.summary.copy(durationMinutes = enrichedMinutes)
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // Trigger non-blocking Media Content Understanding v2 enrichment & cache
                    hybridRecommendationCoordinator?.let { coordinator ->
                        launch {
                            coordinator.enrichSingleMediaIfNeeded(details.summary, details)
                        }
                    }

                    // Priority 4: Rank related titles off Main
                    launch {
                        val rankedRelated = kotlinx.coroutines.withContext(computeDispatcher) {
                            val activeFacets = runCatching {
                                userUnderstandingRepository?.getActiveFacetsForMovies().orEmpty()
                            }.getOrDefault(emptyList())
                            MoviesDiscoveryEngine.rankMoreLikeThis(
                                anchor = details.summary,
                                relatedTitles = details.relatedTitles,
                                candidatePool = emptyList(),
                                hiddenMediaKeys = _uiState.value.hiddenMediaKeys,
                                profile = com.laterbox.app.movies.domain.engine.IntelligenceDiscoveryProfile(
                                    enabled = true,
                                    facets = activeFacets,
                                    titleFeedback = runCatching {
                                        userUnderstandingRepository?.getAllTitleFeedbackSnapshot().orEmpty()
                                    }.getOrDefault(emptyList())
                                )
                            )
                        }
                        if (loadRequestSeq == requestSeq) {
                            _uiState.update { it.copy(rankedRelatedTitles = rankedRelated) }
                        }
                    }

                    // Priority 3: Supporting persistence/links concurrently
                    launch {
                        runCatching { moviesRepository.recordRecentlyViewed(details.summary) }
                    }
                    if (BuildConfig.DEBUG) {
                        launch {
                            val links = runCatching {
                                moviesRepository.getProviderLinks(details.summary.providerId, details.summary.id)
                            }.getOrDefault(emptyList())
                            if (loadRequestSeq == requestSeq) {
                                _uiState.update { it.copy(providerLinks = links) }
                            }
                        }
                    }

                    // Priority 2: Seasons/episodes & playback resolution (+ resume target)
                    launch {
                        val nextUnwatched = if (isSeries) {
                            runCatching {
                                moviesRepository.computeNextUnwatchedEpisode(
                                    providerId = details.summary.providerId,
                                    titleId = details.summary.id,
                                    seasons = details.seasons
                                )
                            }.getOrNull()
                        } else null

                        if (loadRequestSeq != requestSeq) return@launch
                        val targetSeason = if (isSeries) {
                            nextUnwatched?.first ?: defaultSeason
                        } else null
                        val targetEp = if (isSeries) {
                            nextUnwatched?.second ?: 1
                        } else null

                        _uiState.update { current ->
                            current.copy(
                                selectedSeasonNumber = targetSeason,
                                nextUnwatchedTarget = nextUnwatched
                            )
                        }

                        if (isSeries && targetSeason != null && startedEpisodesSeason != targetSeason) {
                            startedEpisodesSeason = targetSeason
                            loadEpisodes(details.summary.providerId, details.summary.id, targetSeason)
                        }
                        val desiredPlaybackTarget = targetSeason to targetEp
                        if (startedPlaybackTarget != desiredPlaybackTarget) {
                            startedPlaybackTarget = desiredPlaybackTarget
                            checkPlayback(details.summary.providerId, details.summary.id, targetSeason, targetEp)
                        }

                        val savedPos = runCatching {
                            moviesRepository.getSavedPositionMs(
                                details.summary.providerId,
                                details.summary.id,
                                targetSeason,
                                targetEp
                            )
                        }.getOrDefault(0L)
                        if (loadRequestSeq == requestSeq) {
                            _uiState.update { it.copy(savedPositionMs = savedPos) }
                        }
                        episodesJob?.join()
                        playbackJob?.join()
                        if (loadRequestSeq == requestSeq) {
                            com.laterbox.app.diagnostics.NetworkWaterfallLogger.markDetailFullDisplay(traceId)
                        }
                    }
                },
                onFailure = { error ->
                    val errText = error.message?.takeIf { m -> m.isNotBlank() }
                        ?: "Unable to load title details."
                    _uiState.update { current ->
                        val hasOfflineForTitle = com.laterbox.app.movies.domain.model.OfflineAvailabilityIndex
                            .from(current.offlineMatches)
                            .hasTitle(providerId, titleId, current.details?.summary?.canonicalId)
                        val latestAvailability = moviesRepository.movieBoxAvailability.value
                        val isGlobalOutage = latestAvailability.status == MovieBoxAvailabilityStatus.UNAVAILABLE
                        val keepExistingDetails = current.details != null &&
                            (!isGlobalOutage || cachedFast != null || hasOfflineForTitle)
                        if (keepExistingDetails) {
                            current.copy(
                                isLoading = false,
                                isRefreshingDetails = false,
                                movieBoxAvailability = latestAvailability,
                                actionErrorMessage = errText
                            )
                        } else {
                            current.copy(
                                isLoading = false,
                                isRefreshingDetails = false,
                                details = null,
                                movieBoxAvailability = latestAvailability,
                                errorMessage = errText
                            )
                        }
                    }
                }
            )
        }
    }

    fun clearActionFeedback() {
        _uiState.update { it.copy(actionFeedbackMessage = null) }
    }

    fun clearMarkingWatchedState() {
        _markingWatchedState.value = MarkingWatchedToastState.Idle
    }

    fun markRelatedWatched(item: MovieTitleSummary) {
        val reqId = markWatchedSeq.incrementAndGet()
        if (item.kind.isEpisodic) {
            _markingWatchedState.value = MarkingWatchedToastState.InProgress(
                requestId = reqId,
                message = "Marking episodes as watched..."
            )
        }
        viewModelScope.launch {
            runCatching {
                if (item.kind.isEpisodic) {
                    val relatedDetails = moviesRepository.getDetails(item.providerId, item.id, forceRefresh = false).getOrNull()
                    val seasons = relatedDetails?.seasons.orEmpty()
                    val markedCount = if (seasons.isNotEmpty()) {
                        moviesRepository.markSeriesWatched(item = item, seasons = seasons)
                    } else {
                        val season1Eps = moviesRepository.getEpisodes(item.providerId, item.id, 1).getOrNull().orEmpty()
                        if (season1Eps.isNotEmpty()) {
                            moviesRepository.markSeriesWatched(
                                item = item,
                                seasons = listOf(
                                    SeasonSummary(
                                        seasonNumber = 1,
                                        episodeCount = season1Eps.size,
                                        availableEpisodes = season1Eps.map { it.episodeNumber }
                                    )
                                ),
                                episodesBySeason = mapOf(1 to season1Eps)
                            )
                        } else {
                            0
                        }
                    }
                    if (markedCount <= 0) {
                        _markingWatchedState.value = MarkingWatchedToastState.Failed(
                            requestId = reqId,
                            message = "No episode list available to mark watched."
                        )
                    } else {
                        _markingWatchedState.value = MarkingWatchedToastState.Completed(
                            requestId = reqId,
                            message = "Series marked as watched."
                        )
                    }
                } else {
                    moviesRepository.markWatched(
                        item = item,
                        durationMs = (item.durationMinutes ?: 90) * 60_000L
                    )
                    _markingWatchedState.value = MarkingWatchedToastState.Completed(
                        requestId = reqId,
                        message = "Marked ${item.title} as watched"
                    )
                }
            }.onFailure {
                _markingWatchedState.value = MarkingWatchedToastState.Failed(
                    requestId = reqId,
                    message = "Couldn't mark ${item.title} as watched."
                )
            }
        }
    }

    fun markRelatedUnwatched(item: MovieTitleSummary) {
        viewModelScope.launch {
            moviesRepository.markUnwatched(item.providerId, item.id)
            _uiState.update { it.copy(actionFeedbackMessage = "Marked ${item.title} as unwatched") }
        }
    }

    fun markTitleWatched(isRewatch: Boolean = false) {
        val state = _uiState.value
        val details = state.details ?: return
        val summary = details.summary
        val reqId = markWatchedSeq.incrementAndGet()
        if (summary.kind.isEpisodic) {
            _markingWatchedState.value = MarkingWatchedToastState.InProgress(
                requestId = reqId,
                message = "Marking episodes as watched..."
            )
        }
        viewModelScope.launch {
            runCatching {
                if (summary.kind.isEpisodic) {
                    val epMap = state.selectedSeasonNumber?.let { sn ->
                        if (state.episodes.isNotEmpty()) mapOf(sn to state.episodes) else emptyMap()
                    } ?: emptyMap()
                    val effectiveSeasons = when {
                        details.seasons.isNotEmpty() -> details.seasons
                        state.episodes.isNotEmpty() -> state.episodes.groupBy { it.seasonNumber }.map { (sn, eps) ->
                            SeasonSummary(
                                seasonNumber = sn,
                                episodeCount = eps.size,
                                availableEpisodes = eps.map { it.episodeNumber }
                            )
                        }
                        else -> emptyList()
                    }
                    val markedCount = moviesRepository.markSeriesWatched(
                        item = summary,
                        seasons = effectiveSeasons,
                        episodesBySeason = epMap,
                        isRewatch = isRewatch
                    )
                    if (markedCount <= 0) {
                        _markingWatchedState.value = MarkingWatchedToastState.Idle
                        _uiState.update {
                            it.copy(actionFeedbackMessage = "No episode list available to mark watched")
                        }
                        return@launch
                    }
                    val nextTarget = moviesRepository.computeNextUnwatchedEpisode(
                        summary.providerId,
                        summary.id,
                        effectiveSeasons,
                        epMap
                    )
                    _uiState.update {
                        it.copy(
                            isTitleCompleted = nextTarget == null,
                            nextUnwatchedTarget = nextTarget,
                            savedPositionMs = 0L
                        )
                    }
                    _markingWatchedState.value = MarkingWatchedToastState.Completed(
                        requestId = reqId,
                        message = if (isRewatch) "Logged series rewatch." else "Series marked as watched."
                    )
                } else {
                    moviesRepository.markWatched(
                        item = summary,
                        durationMs = (summary.durationMinutes ?: 90) * 60_000L,
                        isRewatch = isRewatch
                    )
                    _uiState.update {
                        it.copy(
                            isTitleCompleted = true,
                            savedPositionMs = 0L
                        )
                    }
                    _markingWatchedState.value = MarkingWatchedToastState.Completed(
                        requestId = reqId,
                        message = if (isRewatch) "Logged rewatch" else "Marked as watched"
                    )
                }
            }.onFailure {
                _markingWatchedState.value = MarkingWatchedToastState.Failed(
                    requestId = reqId,
                    message = "Couldn't mark ${summary.title} as watched."
                )
            }
        }
    }

    fun markTitleUnwatched() {
        val state = _uiState.value
        val details = state.details ?: return
        val summary = details.summary
        viewModelScope.launch {
            moviesRepository.markUnwatched(summary.providerId, summary.id)
            val epMap = state.selectedSeasonNumber?.let { sn ->
                if (state.episodes.isNotEmpty()) mapOf(sn to state.episodes) else emptyMap()
            } ?: emptyMap()
            val effectiveSeasons = when {
                !summary.kind.isEpisodic -> emptyList()
                details.seasons.isNotEmpty() -> details.seasons
                state.episodes.isNotEmpty() -> state.episodes.groupBy { it.seasonNumber }.map { (sn, eps) ->
                    SeasonSummary(
                        seasonNumber = sn,
                        episodeCount = eps.size,
                        availableEpisodes = eps.map { it.episodeNumber }
                    )
                }
                else -> emptyList()
            }
            val nextTarget = if (summary.kind.isEpisodic && effectiveSeasons.isNotEmpty()) {
                moviesRepository.computeNextUnwatchedEpisode(summary.providerId, summary.id, effectiveSeasons, epMap)
            } else null
            _uiState.update {
                it.copy(
                    isTitleCompleted = false,
                    nextUnwatchedTarget = nextTarget,
                    savedPositionMs = 0L,
                    actionFeedbackMessage = "Marked as unwatched"
                )
            }
        }
    }

    fun restartTitleFromBeginning() {
        val state = _uiState.value
        val summary = state.details?.summary ?: return
        viewModelScope.launch {
            val se = if (summary.kind.isEpisodic) state.selectedSeasonNumber ?: 1 else null
            val ep = if (summary.kind.isEpisodic) state.episodes.firstOrNull()?.episodeNumber ?: 1 else null
            moviesRepository.restartFromBeginning(summary.providerId, summary.id, se, ep)
            _uiState.update {
                it.copy(
                    savedPositionMs = 0L,
                    actionFeedbackMessage = "Progress reset to beginning"
                )
            }
        }
    }

    fun clearActionError() {
        _uiState.update { it.copy(actionErrorMessage = null) }
    }

    fun removeFromContinueWatching() {
        val summary = _uiState.value.details?.summary ?: return
        val prevFeedback = _uiState.value.actionFeedbackMessage
        _uiState.update {
            it.copy(
                actionFeedbackMessage = "Removed from Continue Watching",
                actionErrorMessage = null
            )
        }
        viewModelScope.launch {
            runCatching {
                moviesRepository.removeFromContinueWatching(summary.providerId, summary.id)
            }.onFailure {
                _uiState.update {
                    it.copy(
                        actionFeedbackMessage = prevFeedback,
                        actionErrorMessage = "Couldn't remove ${summary.title} from Continue Watching."
                    )
                }
            }
        }
    }

    fun setTitleHidden(hidden: Boolean) {
        val summary = _uiState.value.details?.summary ?: return
        val prevHidden = _uiState.value.hiddenMediaKeys
        val updatedHidden = if (hidden) {
            prevHidden + listOf(summary.stableMediaKey, summary.compositeId)
        } else {
            prevHidden - setOf(summary.stableMediaKey, summary.compositeId)
        }
        _uiState.update {
            it.copy(
                hiddenMediaKeys = updatedHidden,
                actionFeedbackMessage = if (hidden) "Title hidden from discovery" else "Title unhidden",
                actionErrorMessage = null
            )
        }
        viewModelScope.launch {
            runCatching {
                moviesRepository.setTitleHidden(summary, hidden)
            }.onFailure {
                _uiState.update {
                    it.copy(
                        hiddenMediaKeys = prevHidden,
                        actionFeedbackMessage = null,
                        actionErrorMessage = if (hidden) {
                            "Couldn't hide ${summary.title}. Please try again."
                        } else {
                            "Couldn't unhide ${summary.title}. Please try again."
                        }
                    )
                }
            }
        }
    }

    fun toggleEpisodeWatched(episode: EpisodeItem) {
        val state = _uiState.value
        val details = state.details ?: return
        val summary = details.summary
        val currentlyCompleted = state.seriesProgress?.episodeStates
            ?.get(episode.seasonNumber to episode.episodeNumber)?.isCompleted == true
        viewModelScope.launch {
            if (currentlyCompleted) {
                moviesRepository.markUnwatched(
                    providerId = summary.providerId,
                    titleId = summary.id,
                    seasonNumber = episode.seasonNumber,
                    episodeNumber = episode.episodeNumber
                )
            } else {
                moviesRepository.markWatched(
                    item = summary,
                    durationMs = (episode.runtimeMinutes ?: 45) * 60_000L,
                    seasonNumber = episode.seasonNumber,
                    episodeNumber = episode.episodeNumber,
                    episodeLabel = "S${episode.seasonNumber} · E${episode.episodeNumber}"
                )
            }
            val epMap = state.selectedSeasonNumber?.let { sn ->
                if (state.episodes.isNotEmpty()) mapOf(sn to state.episodes) else emptyMap()
            } ?: emptyMap()
            val effectiveSeasons = when {
                details.seasons.isNotEmpty() -> details.seasons
                state.episodes.isNotEmpty() -> state.episodes.groupBy { it.seasonNumber }.map { (sn, eps) ->
                    SeasonSummary(
                        seasonNumber = sn,
                        episodeCount = eps.size,
                        availableEpisodes = eps.map { it.episodeNumber }
                    )
                }
                else -> emptyList()
            }
            val nextTarget = if (effectiveSeasons.isNotEmpty()) {
                moviesRepository.computeNextUnwatchedEpisode(
                    summary.providerId,
                    summary.id,
                    effectiveSeasons,
                    epMap
                )
            } else null
            _uiState.update {
                it.copy(
                    nextUnwatchedTarget = nextTarget,
                    isTitleCompleted = effectiveSeasons.isNotEmpty() && nextTarget == null && !currentlyCompleted
                )
            }
        }
    }

    fun toggleCollectionMembership(collectionId: Long) {
        val summary = _uiState.value.details?.summary ?: return
        val isMember = collectionId in _uiState.value.memberCollectionIds
        viewModelScope.launch {
            if (isMember) {
                moviesRepository.removeMediaFromCollection(summary, collectionId)
                _uiState.update { it.copy(actionFeedbackMessage = "Removed from collection") }
            } else {
                moviesRepository.addMediaToCollection(summary, collectionId)
                collectionRepository?.recordCollectionSelection(collectionId)
                _uiState.update { it.copy(actionFeedbackMessage = "Added to collection") }
            }
        }
    }

    fun createAndAddToCollection(name: String) {
        val summary = _uiState.value.details?.summary ?: return
        val repo = collectionRepository ?: return
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val colId = repo.createCollection(clean)
            moviesRepository.addMediaToCollection(summary, colId)
            _uiState.update { it.copy(actionFeedbackMessage = "Added to \"$clean\"") }
        }
    }

    fun scheduleViewingReminder(triggerAtMillis: Long, note: String? = null) {
        val state = _uiState.value
        val summary = state.details?.summary ?: return
        val cleanNote = note?.trim()?.takeIf { it.isNotBlank() }
        val target = if (summary.kind.isEpisodic) state.nextUnwatchedTarget else null
        viewModelScope.launch {
            moviesRepository.scheduleViewingReminder(
                item = summary,
                triggerAtMillis = triggerAtMillis,
                note = cleanNote,
                seasonNumber = target?.first,
                episodeNumber = target?.second
            )
            reminderScheduler?.scheduleMovieViewingReminder(
                mediaKey = summary.stableMediaKey,
                providerId = summary.providerId,
                titleId = summary.id,
                title = summary.title,
                triggerAtMillis = triggerAtMillis,
                note = cleanNote
            )
            _uiState.update { it.copy(actionFeedbackMessage = "Viewing reminder scheduled") }
        }
    }

    fun hideRelatedTitle(item: MovieTitleSummary) {
        val prevHidden = _uiState.value.hiddenMediaKeys
        val prevRanked = _uiState.value.rankedRelatedTitles
        val keysToHide = buildSet {
            add(item.stableMediaKey)
            add(item.compositeId)
            item.canonicalId?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
        val updatedHidden = prevHidden + keysToHide
        _uiState.update { state ->
            state.copy(
                hiddenMediaKeys = updatedHidden,
                rankedRelatedTitles = state.rankedRelatedTitles.filterNot { rel ->
                    rel.stableMediaKey in keysToHide ||
                        rel.compositeId in keysToHide ||
                        (!rel.canonicalId.isNullOrBlank() && rel.canonicalId in keysToHide)
                },
                actionFeedbackMessage = "Title hidden from discovery",
                actionErrorMessage = null
            )
        }
        viewModelScope.launch {
            runCatching {
                moviesRepository.setTitleHidden(item, true)
            }.onFailure {
                _uiState.update {
                    it.copy(
                        hiddenMediaKeys = prevHidden,
                        rankedRelatedTitles = prevRanked,
                        actionFeedbackMessage = null,
                        actionErrorMessage = "Couldn't hide ${item.title}. Please try again."
                    )
                }
            }
        }
    }

    fun loadRelatedCollectionMembership(item: MovieTitleSummary) {
        viewModelScope.launch {
            val ids = runCatching {
                moviesRepository.observeCollectionIdsForMedia(item.providerId, item.id).first().toSet()
            }.getOrDefault(emptySet())
            _uiState.update { state ->
                state.copy(
                    relatedCollectionIdsByCompositeId = state.relatedCollectionIdsByCompositeId + (item.compositeId to ids)
                )
            }
        }
    }

    fun toggleRelatedCollectionMembership(item: MovieTitleSummary, collectionId: Long) {
        viewModelScope.launch {
            val currentIds = _uiState.value.relatedCollectionIdsByCompositeId[item.compositeId]
                ?: runCatching {
                    moviesRepository.observeCollectionIdsForMedia(item.providerId, item.id).first().toSet()
                }.getOrDefault(emptySet())
            val isMember = collectionId in currentIds
            if (isMember) {
                moviesRepository.removeMediaFromCollection(item, collectionId)
                val updated = currentIds - collectionId
                _uiState.update { state ->
                    state.copy(
                        relatedCollectionIdsByCompositeId = state.relatedCollectionIdsByCompositeId + (item.compositeId to updated),
                        actionFeedbackMessage = "Removed from collection"
                    )
                }
            } else {
                moviesRepository.addMediaToCollection(item, collectionId)
                collectionRepository?.recordCollectionSelection(collectionId)
                val updated = currentIds + collectionId
                _uiState.update { state ->
                    state.copy(
                        relatedCollectionIdsByCompositeId = state.relatedCollectionIdsByCompositeId + (item.compositeId to updated),
                        actionFeedbackMessage = "Added to collection"
                    )
                }
            }
        }
    }

    fun createAndAddRelatedToCollection(item: MovieTitleSummary, name: String) {
        val repo = collectionRepository ?: return
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val colId = repo.createCollection(clean)
            moviesRepository.addMediaToCollection(item, colId)
            val currentIds = _uiState.value.relatedCollectionIdsByCompositeId[item.compositeId].orEmpty()
            _uiState.update { state ->
                state.copy(
                    relatedCollectionIdsByCompositeId = state.relatedCollectionIdsByCompositeId + (item.compositeId to (currentIds + colId)),
                    actionFeedbackMessage = "Added to \"$clean\""
                )
            }
        }
    }

    fun scheduleRelatedViewingReminder(item: MovieTitleSummary, triggerAtMillis: Long, note: String? = null) {
        val cleanNote = note?.trim()?.takeIf { it.isNotBlank() }
        viewModelScope.launch {
            moviesRepository.scheduleViewingReminder(
                item = item,
                triggerAtMillis = triggerAtMillis,
                note = cleanNote,
                seasonNumber = null,
                episodeNumber = null
            )
            reminderScheduler?.scheduleMovieViewingReminder(
                mediaKey = item.stableMediaKey,
                providerId = item.providerId,
                titleId = item.id,
                title = item.title,
                triggerAtMillis = triggerAtMillis,
                note = cleanNote
            )
            _uiState.update { it.copy(actionFeedbackMessage = "Viewing reminder scheduled") }
        }
    }

    fun dismissViewingReminder() {
        val summary = _uiState.value.details?.summary ?: return
        viewModelScope.launch {
            moviesRepository.dismissViewingReminder(summary.providerId, summary.id)
            reminderScheduler?.cancelMovieViewingReminder(summary.stableMediaKey)
            _uiState.update { it.copy(actionFeedbackMessage = "Viewing reminder cancelled") }
        }
    }

    fun toggleMuteSeriesReminders() {
        val summary = _uiState.value.details?.summary ?: return
        val newMuted = !(_uiState.value.seriesPreferences?.remindersMuted ?: false)
        viewModelScope.launch {
            moviesRepository.setSeriesRemindersMuted(summary.providerId, summary.id, newMuted)
            _uiState.update {
                it.copy(
                    actionFeedbackMessage = if (newMuted) {
                        "Muted alerts for ${summary.title}"
                    } else {
                        "Unmuted alerts for ${summary.title}"
                    }
                )
            }
        }
    }

    fun selectSubtitlePreference(subtitle: SubtitleTrack) {
        val summary = _uiState.value.details?.summary ?: return
        viewModelScope.launch {
            moviesRepository.saveSeriesSubtitlePreference(
                providerId = summary.providerId,
                titleId = summary.id,
                language = subtitle.languageCode,
                label = subtitle.language,
                disabled = false
            )
            _uiState.update {
                it.copy(
                    actionFeedbackMessage = "Subtitles set to ${subtitle.language}"
                )
            }
        }
    }

    fun onPlayTrailerClick() {
        val summary = _uiState.value.details?.summary ?: return
        val url = summary.trailerUrl?.trim().orEmpty()
        if (!(url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))) {
            return
        }
        _uiState.update {
            it.copy(
                isTrailerPlaying = true,
                trailerError = null
            )
        }
        viewModelScope.launch {
            moviesRepository.recordTrailerWatch(
                item = summary,
                positionMs = _uiState.value.trailerPositionMs,
                durationMs = 0L
            )
        }
    }

    fun onStopTrailer() {
        _uiState.update {
            it.copy(
                isTrailerPlaying = false,
                isTrailerFullscreen = false
            )
        }
    }

    fun onToggleTrailerMute() {
        val newMuted = !_uiState.value.trailerMuted
        _uiState.update { it.copy(trailerMuted = newMuted) }
        userPreferencesRepository?.let { repo ->
            viewModelScope.launch {
                repo.setMoviesTrailerMuted(newMuted)
            }
        }
    }

    fun onSetTrailerFullscreen(fullscreen: Boolean, currentPositionMs: Long = _uiState.value.trailerPositionMs) {
        _uiState.update {
            it.copy(
                isTrailerFullscreen = fullscreen,
                trailerPositionMs = currentPositionMs.coerceAtLeast(0L)
            )
        }
    }

    fun onUpdateTrailerPosition(positionMs: Long) {
        _uiState.update { it.copy(trailerPositionMs = positionMs.coerceAtLeast(0L)) }
    }

    fun onRecordTrailerProgress(positionMs: Long, durationMs: Long) {
        val clampedPos = positionMs.coerceAtLeast(0L)
        _uiState.update { it.copy(trailerPositionMs = clampedPos) }
        val summary = _uiState.value.details?.summary ?: return
        viewModelScope.launch {
            moviesRepository.recordTrailerWatch(
                item = summary,
                positionMs = clampedPos,
                durationMs = durationMs.coerceAtLeast(0L)
            )
        }
    }

    fun onTrailerPlaybackError(message: String?) {
        _uiState.update {
            it.copy(
                isTrailerPlaying = false,
                isTrailerFullscreen = false,
                trailerError = message?.takeIf { m -> m.isNotBlank() } ?: "Trailer unavailable."
            )
        }
    }

    fun unlinkProviderLink(providerId: String, titleId: String) {
        val summary = _uiState.value.details?.summary ?: return
        viewModelScope.launch {
            moviesRepository.unlinkProviderTitle(providerId, titleId)
            val refreshedLinks = moviesRepository.getProviderLinks(summary.providerId, summary.id)
            _uiState.update { it.copy(providerLinks = refreshedLinks) }
        }
    }

    fun openCastMember(member: CastMember) {
        val summary = _uiState.value.details?.summary
        val providerId = member.providerId ?: summary?.providerId
        val personId = member.personId?.takeIf { it.isNotBlank() }

        personJob?.cancel()
        if (providerId.isNullOrBlank() || personId == null) {
            _uiState.update {
                it.copy(
                    activePersonMember = member,
                    selectedPerson = PersonFilmography(
                        personId = "",
                        providerId = providerId.orEmpty(),
                        name = member.name,
                        imageUrl = member.imageUrl,
                        credits = emptyList()
                    ),
                    isLoadingPerson = false,
                    personError = null
                )
            }
            return
        }

        personJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activePersonMember = member,
                    selectedPerson = null,
                    isLoadingPerson = true,
                    personError = null
                )
            }
            moviesRepository.getPersonFilmography(
                providerId = providerId,
                personId = personId,
                personName = member.name,
                personImageUrl = member.imageUrl
            ).fold(
                onSuccess = { filmography ->
                    _uiState.update {
                        it.copy(
                            isLoadingPerson = false,
                            selectedPerson = filmography,
                            personError = null
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingPerson = false,
                            personError = err.message?.takeIf { m -> m.isNotBlank() }
                                ?: "Unable to load filmography."
                        )
                    }
                }
            )
        }
    }

    fun dismissPersonSheet() {
        personJob?.cancel()
        _uiState.update {
            it.copy(
                activePersonMember = null,
                selectedPerson = null,
                isLoadingPerson = false,
                personError = null
            )
        }
    }

    fun selectSeason(seasonNumber: Int) {
        val (rawProviderId, rawTitleId) = currentKey ?: return
        val providerId = _uiState.value.details?.summary?.providerId ?: rawProviderId
        val titleId = _uiState.value.details?.summary?.id ?: rawTitleId
        if (_uiState.value.selectedSeasonNumber == seasonNumber) return
        selectedOnePieceRangeKey = null
        _uiState.update { it.copy(selectedSeasonNumber = seasonNumber, onePieceRangeState = null) }
        loadEpisodes(providerId, titleId, seasonNumber)
        if (_uiState.value.details?.summary?.kind == MediaKind.TV_SERIES) {
            viewModelScope.launch {
                val savedPos = moviesRepository.getSavedPositionMs(providerId, titleId, seasonNumber, 1)
                _uiState.update { it.copy(savedPositionMs = savedPos) }
            }
            checkPlayback(providerId, titleId, seasonNumber, 1)
        }
    }

    fun selectOnePieceEpisodeRange(rangeKey: String) {
        selectedOnePieceRangeKey = rangeKey
        _uiState.update { current ->
            val rangeState = current.onePieceRangeState ?: return@update current
            if (rangeState.ranges.none { it.key == rangeKey } || rangeState.selectedRangeKey == rangeKey) {
                current
            } else {
                current.copy(onePieceRangeState = rangeState.copy(selectedRangeKey = rangeKey))
            }
        }
    }

    private fun buildOnePieceRangesFor(
        details: MediaDetails?,
        seasonNumber: Int?,
        episodes: List<EpisodeItem>,
        targetEpisodeHint: Int?
    ): OnePieceEpisodeRangeUiState? {
        val summary = details?.summary ?: return null
        val ownerKey = "${summary.providerId}:${summary.id}:${seasonNumber ?: 0}"
        if (onePieceRangeOwnerKey != ownerKey) {
            selectedOnePieceRangeKey = null
            onePieceRangeOwnerKey = ownerKey
        }
        val state = OnePieceEpisodeRangeBuilder.buildUiState(
            details = details,
            episodes = episodes,
            preferredSelectedKey = selectedOnePieceRangeKey,
            targetEpisodeHint = targetEpisodeHint
        )
        if (state != null) {
            selectedOnePieceRangeKey = state.selectedRangeKey
        }
        return state
    }

    fun retrySeasonEpisodes() {
        val (rawProviderId, rawTitleId) = currentKey ?: return
        val state = _uiState.value
        if (state.isLoadingEpisodes && episodesJob?.isActive == true) return
        val providerId = state.details?.summary?.providerId ?: rawProviderId
        val titleId = state.details?.summary?.id ?: rawTitleId
        val seasonNumber = state.selectedSeasonNumber ?: 1
        loadEpisodes(providerId, titleId, seasonNumber)
    }

    fun retryPlaybackCheck() {
        val (rawProviderId, rawTitleId) = currentKey ?: return
        if (_uiState.value.isCheckingPlayback && playbackJob?.isActive == true) return
        val providerId = _uiState.value.details?.summary?.providerId ?: rawProviderId
        val titleId = _uiState.value.details?.summary?.id ?: rawTitleId
        val isSeries = _uiState.value.details?.summary?.kind == MediaKind.TV_SERIES
        val season = if (isSeries) _uiState.value.selectedSeasonNumber ?: 1 else null
        val firstEp = if (isSeries) _uiState.value.episodes.firstOrNull()?.episodeNumber ?: 1 else null
        checkPlayback(providerId, titleId, season, firstEp)
    }

    fun toggleWatchlist() {
        val summary = _uiState.value.details?.summary ?: return
        val wasInWatchlist = _uiState.value.isInWatchlist
        _uiState.update {
            it.copy(
                isInWatchlist = !wasInWatchlist,
                actionFeedbackMessage = if (wasInWatchlist) "Removed from Watchlist" else "Added to Watchlist",
                actionErrorMessage = null
            )
        }
        viewModelScope.launch {
            runCatching { moviesRepository.toggleWatchlist(summary) }
                .onFailure {
                    _uiState.update {
                        it.copy(
                            isInWatchlist = wasInWatchlist,
                            actionFeedbackMessage = null,
                            actionErrorMessage = "Couldn't update Watchlist for ${summary.title}."
                        )
                    }
                }
        }
    }

    private var episodesRequestSeq: Long = 0L

    private fun loadEpisodes(providerId: String, seriesId: String, seasonNumber: Int) {
        val reqSeq = ++episodesRequestSeq
        val targetKey = currentKey
        episodesJob?.cancel()
        episodeSizesJob?.cancel()
        episodesJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingEpisodes = true, episodesError = null) }
            moviesRepository.getEpisodes(providerId, seriesId, seasonNumber).fold(
                onSuccess = { episodes ->
                    if (reqSeq != episodesRequestSeq || currentKey != targetKey ||
                        _uiState.value.selectedSeasonNumber != seasonNumber
                    ) {
                        return@fold
                    }
                    val currentRes = _uiState.value.playbackResolution as? PlaybackResolution.Available
                    val ep1Sizes = extractProgressiveSizesMap(currentRes?.sources.orEmpty())
                    val seededEpisodes = if (ep1Sizes.isNotEmpty()) {
                        episodes.map { ep ->
                            if (ep.seasonNumber == seasonNumber && ep.episodeNumber == 1 && ep.sizesMbByQuality.isEmpty()) {
                                ep.copy(sizesMbByQuality = ep1Sizes)
                            } else {
                                ep
                            }
                        }
                    } else {
                        episodes
                    }
                    val seasons = _uiState.value.details?.seasons.orEmpty()
                    val refinedNext = if (seasons.isNotEmpty()) {
                        moviesRepository.computeNextUnwatchedEpisode(
                            providerId = providerId,
                            titleId = seriesId,
                            seasons = seasons,
                            episodesBySeason = mapOf(seasonNumber to seededEpisodes)
                        )
                    } else null
                    if (reqSeq != episodesRequestSeq || currentKey != targetKey ||
                        _uiState.value.selectedSeasonNumber != seasonNumber
                    ) {
                        return@fold
                    }
                    _uiState.update { current ->
                        val nextTarget = refinedNext ?: current.nextUnwatchedTarget
                        val targetEpHint = nextTarget?.takeIf { it.first == seasonNumber }?.second
                        current.copy(
                            isLoadingEpisodes = false,
                            episodes = seededEpisodes,
                            onePieceRangeState = buildOnePieceRangesFor(
                                details = current.details,
                                seasonNumber = seasonNumber,
                                episodes = seededEpisodes,
                                targetEpisodeHint = targetEpHint
                            ),
                            nextUnwatchedTarget = nextTarget,
                            episodesError = null
                        )
                    }
                },
                onFailure = { err ->
                    if (reqSeq != episodesRequestSeq || currentKey != targetKey ||
                        _uiState.value.selectedSeasonNumber != seasonNumber
                    ) {
                        return@fold
                    }
                    _uiState.update {
                        it.copy(
                            isLoadingEpisodes = false,
                            episodes = emptyList(),
                            onePieceRangeState = null,
                            episodesError = WatchErrorMessageMapper.toUserMessage(
                                throwable = err,
                                fallbackMessage = "Unable to load episodes for Season $seasonNumber."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Lazily loads progressive quality size hints for the currently selected season only when
     * the user explicitly opens batch download / quality size options and sizes are not yet populated.
     */
    fun requestSeasonEpisodeSizes() {
        val state = _uiState.value
        val summary = state.details?.summary ?: return
        val seasonNumber = state.selectedSeasonNumber ?: return
        val episodes = state.episodes
        if (episodes.isEmpty() || state.isLoadingEpisodeSizes) return
        val missing = episodes.filter { it.sizesMbByQuality.isEmpty() }.map { it.episodeNumber }
        if (missing.isEmpty()) return
        loadSeasonEpisodeSizes(
            providerId = summary.providerId,
            seriesId = summary.id,
            seasonNumber = seasonNumber,
            episodeNumbers = missing
        )
    }

    private fun loadSeasonEpisodeSizes(
        providerId: String,
        seriesId: String,
        seasonNumber: Int,
        episodeNumbers: List<Int>
    ) {
        episodeSizesJob?.cancel()
        episodeSizesJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingEpisodeSizes = true) }
            val sizesByEpisode = moviesRepository.getSeasonEpisodeSizes(
                providerId = providerId,
                seriesId = seriesId,
                seasonNumber = seasonNumber,
                episodeNumbers = episodeNumbers
            ).getOrDefault(emptyMap())
            _uiState.update { current ->
                if (current.selectedSeasonNumber != seasonNumber) {
                    current.copy(isLoadingEpisodeSizes = false)
                } else {
                    val updatedEpisodes = if (sizesByEpisode.isNotEmpty()) {
                        current.episodes.map { ep ->
                            val resolvedSizes = sizesByEpisode[ep.episodeNumber]
                            if (!resolvedSizes.isNullOrEmpty()) {
                                ep.copy(sizesMbByQuality = ep.sizesMbByQuality + resolvedSizes)
                            } else {
                                ep
                            }
                        }
                    } else {
                        current.episodes
                    }
                    val targetEpHint = current.nextUnwatchedTarget?.takeIf { it.first == seasonNumber }?.second
                    current.copy(
                        isLoadingEpisodeSizes = false,
                        episodes = updatedEpisodes,
                        onePieceRangeState = buildOnePieceRangesFor(
                            details = current.details,
                            seasonNumber = seasonNumber,
                            episodes = updatedEpisodes,
                            targetEpisodeHint = targetEpHint
                        )
                    )
                }
            }
        }
    }

    private fun extractProgressiveSizesMap(sources: List<PlaybackSource>): Map<Int, Double> =
        sources
            .filter {
                it.isAuthorised &&
                    !it.format.equals("DASH", ignoreCase = true) &&
                    !it.format.equals("HLS", ignoreCase = true) &&
                    it.qualityHeight > 0 &&
                    (it.sizeMb ?: 0.0) > 0.0
            }
            .associate { it.qualityHeight to (it.sizeMb ?: 0.0) }

    fun downloadSource(source: PlaybackSource, episodeNumber: Int? = null) {
        val bridge = moviesDownloadBridge ?: return
        val state = _uiState.value
        val summary = state.details?.summary ?: return
        if (state.isEnqueuingDownload) return

        val seasonNum = if (summary.kind.isEpisodic) state.selectedSeasonNumber ?: 1 else null
        val epNum = if (summary.kind.isEpisodic) {
            episodeNumber ?: state.episodes.firstOrNull()?.episodeNumber ?: 1
        } else null
        val episodeLabel = if (seasonNum != null && epNum != null) "S${seasonNum} · E${epNum}" else null

        viewModelScope.launch {
            _uiState.update { it.copy(isEnqueuingDownload = true, downloadStatusMessage = null) }
            bridge.enqueueAuthorisedDownload(
                summary = summary,
                source = source,
                episodeLabel = episodeLabel,
                seasonNumber = seasonNum,
                episodeNumber = epNum
            ).fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isEnqueuingDownload = false,
                            downloadStatusMessage = "Queued ${source.qualityLabel} download."
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isEnqueuingDownload = false,
                            downloadStatusMessage = error.message ?: "Could not start download."
                        )
                    }
                }
            )
        }
    }

    fun prepareDownloadAllScope(
        seasonNumber: Int,
        groupKey: String,
        groupLabel: String,
        preferredQualityHeight: Int? = null,
        scopedEpisodeNumbers: List<Int>? = null
    ) {
        val mgr = downloadBatchManager ?: return
        val current = _uiState.value
        val summary = current.details?.summary ?: return
        val effectiveProvider = summary.providerId.trim()
        val effectiveId = summary.id.trim()
        if (effectiveProvider.isEmpty() || effectiveId.isEmpty()) return

        val seasonSummary = current.details.seasons.firstOrNull { it.seasonNumber == seasonNumber }
        val loadedByEp = current.episodes
            .filter { it.seasonNumber == seasonNumber }
            .associateBy { it.episodeNumber }

        val opRange = current.onePieceRangeState?.selectedRange
        val targetNumbers = when {
            !scopedEpisodeNumbers.isNullOrEmpty() -> scopedEpisodeNumbers.distinct().sorted()
            opRange != null && seasonNumber == 1 -> {
                val loadedInRange = loadedByEp.keys.filter { opRange.containsEpisode(it) }.sorted()
                when {
                    loadedInRange.isNotEmpty() -> loadedInRange
                    opRange.episodes.isNotEmpty() -> opRange.episodes.map { it.episodeNumber }.distinct().sorted()
                    opRange.startEpisode != null && opRange.endEpisode != null ->
                        (opRange.startEpisode..opRange.endEpisode).toList()
                    else -> emptyList()
                }
            }
            seasonSummary != null && seasonSummary.availableEpisodes.isNotEmpty() -> {
                seasonSummary.availableEpisodes.distinct().sorted()
            }
            loadedByEp.isNotEmpty() -> loadedByEp.keys.sorted()
            seasonSummary != null && seasonSummary.episodeCount > 0 -> (1..seasonSummary.episodeCount).toList()
            else -> emptyList()
        }

        if (targetNumbers.isEmpty()) {
            _uiState.update { it.copy(downloadStatusMessage = "No episodes available in $groupLabel.") }
            return
        }

        val availableEpsSet = seasonSummary?.availableEpisodes?.takeIf { it.isNotEmpty() }?.toSet()
        val targets = targetNumbers.map { epNum ->
            val loaded = loadedByEp[epNum]
            val estimatedMb = if (preferredQualityHeight != null) {
                loaded?.sizesMbByQuality?.get(preferredQualityHeight)
            } else {
                loaded?.sizesMbByQuality?.values?.maxOrNull()
            }
            val estimatedBytes = estimatedMb?.takeIf { it > 0.0 }?.let { (it * 1024.0 * 1024.0).toLong() }
            val isAvailable = availableEpsSet == null || epNum in availableEpsSet || loaded != null
            com.laterbox.app.media.data.download.BulkDownloadEpisodeTarget(
                episodeNumber = epNum,
                title = loaded?.title ?: "Episode $epNum",
                estimatedBytes = estimatedBytes,
                isPlayableAvailable = isAvailable
            )
        }

        val scope = com.laterbox.app.media.data.download.BulkDownloadScope(
            seasonNumber = seasonNumber,
            groupKey = groupKey,
            groupLabel = groupLabel,
            ctaLabel = "Download All $groupLabel",
            episodes = targets
        )

        viewModelScope.launch {
            val preflight = mgr.buildPreflight(
                providerId = effectiveProvider,
                titleId = effectiveId,
                seriesTitle = summary.title,
                artworkUrl = summary.posterUrl ?: summary.backdropUrl,
                scope = scope,
                selectedQualityHeight = preferredQualityHeight
            )
            _uiState.update { it.copy(bulkDownloadPreflight = preflight) }
        }
    }

    fun dismissBulkDownloadPreflight() {
        _uiState.update { it.copy(bulkDownloadPreflight = null) }
    }

    fun confirmBulkDownload(allowCellularOverride: Boolean = false) {
        val mgr = downloadBatchManager ?: return
        val preflight = _uiState.value.bulkDownloadPreflight ?: return
        if (preflight.eligibleEpisodes.isEmpty()) {
            _uiState.update {
                it.copy(
                    bulkDownloadPreflight = null,
                    downloadStatusMessage = "All available episodes in ${preflight.scope.groupLabel} are already downloaded or queued."
                )
            }
            return
        }
        if (!preflight.hasEnoughStorage) {
            _uiState.update {
                it.copy(
                    bulkDownloadPreflight = null,
                    downloadStatusMessage = "Not enough device storage for ${preflight.scope.groupLabel}."
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isEnqueuingDownload = true) }
            val batchId = runCatching {
                mgr.enqueueBulkBatch(preflight, allowCellularOverride = allowCellularOverride)
            }.getOrNull()
            _uiState.update {
                it.copy(
                    isEnqueuingDownload = false,
                    bulkDownloadPreflight = null,
                    downloadStatusMessage = if (batchId != null) {
                        "Queued ${preflight.eligibleEpisodes.size} episodes in ${preflight.scope.groupLabel}."
                    } else {
                        "No eligible episodes to queue in ${preflight.scope.groupLabel}."
                    }
                )
            }
        }
    }

    fun pauseDownloadBatch(batchId: String) {
        val mgr = downloadBatchManager ?: return
        viewModelScope.launch { mgr.pauseBatch(batchId) }
    }

    fun resumeDownloadBatch(batchId: String) {
        val mgr = downloadBatchManager ?: return
        viewModelScope.launch { mgr.resumeBatch(batchId) }
    }

    fun cancelDownloadBatch(batchId: String) {
        val mgr = downloadBatchManager ?: return
        viewModelScope.launch { mgr.cancelBatch(batchId) }
    }

    fun retryFailedDownloadBatch(batchId: String) {
        val mgr = downloadBatchManager ?: return
        viewModelScope.launch { mgr.retryFailedInBatch(batchId) }
    }

    fun downloadEpisodesBatch(
        seasonNumber: Int,
        episodeNumbers: List<Int>,
        preferredQualityHeight: Int? = null
    ) {
        val bridge = moviesDownloadBridge ?: return
        val state = _uiState.value
        val summary = state.details?.summary ?: return
        val cleanEpisodes = episodeNumbers.filter { it > 0 }.distinct().sorted()
        if (cleanEpisodes.isEmpty() || state.isEnqueuingDownload) return

        viewModelScope.launch {
            runCatching { moviesRepository.reconcileOfflineAssetsExist() }
            _uiState.update { it.copy(isEnqueuingDownload = true, downloadStatusMessage = null) }
            val currentOfflineMatches = _uiState.value.offlineMatches
            var queuedCount = 0
            var lowerFallbackCount = 0
            var alreadyDownloadedCount = 0
            var skippedCount = 0
            var lastError: String? = null

            for (epNum in cleanEpisodes) {
                val alreadyHasQuality = currentOfflineMatches.any { match ->
                    val s = match.seasonNumber ?: return@any false
                    val e = match.episodeNumber ?: return@any false
                    if (s != seasonNumber || e != epNum) return@any false
                    val parts = match.sourceRef.split("|")
                    val matchProvider = parts.getOrNull(0).orEmpty()
                    val matchTitle = parts.getOrNull(1).orEmpty()
                    if (!matchProvider.equals(summary.providerId, ignoreCase = true) || matchTitle != summary.id) {
                        return@any false
                    }
                    val matchHeight = parseQualityHeight(match.qualityLabel.orEmpty())
                    preferredQualityHeight == null || matchHeight == preferredQualityHeight
                }
                if (alreadyHasQuality) {
                    alreadyDownloadedCount++
                    continue
                }

                val res = moviesRepository.resolvePlayback(summary.providerId, summary.id, seasonNumber, epNum)
                val available = res.getOrNull() as? PlaybackResolution.Available
                val progressiveSources = available?.sources?.filter { src ->
                    src.isAuthorised &&
                        !src.format.equals("DASH", ignoreCase = true) &&
                        !src.format.equals("HLS", ignoreCase = true) &&
                        !src.url.contains(".mpd", ignoreCase = true) &&
                        !src.url.contains(".m3u8", ignoreCase = true)
                }.orEmpty()

                val chosenSource = pickPreferredBatchSource(progressiveSources, preferredQualityHeight)
                if (chosenSource == null) {
                    skippedCount++
                    lastError = if (preferredQualityHeight != null && progressiveSources.any { it.qualityHeight > preferredQualityHeight }) {
                        "Episode $epNum is not available in ${preferredQualityHeight}p or lower."
                    } else {
                        res.exceptionOrNull()?.message
                            ?: (res.getOrNull() as? PlaybackResolution.Unavailable)?.reason
                    }
                    continue
                }

                if (preferredQualityHeight != null && chosenSource.qualityHeight in 1 until preferredQualityHeight) {
                    lowerFallbackCount++
                }

                val enqueueResult = bridge.enqueueAuthorisedDownload(
                    summary = summary,
                    source = chosenSource,
                    episodeLabel = "S${seasonNumber} · E${epNum}",
                    seasonNumber = seasonNumber,
                    episodeNumber = epNum
                )
                if (enqueueResult.isSuccess) {
                    queuedCount++
                } else {
                    skippedCount++
                    lastError = enqueueResult.exceptionOrNull()?.message
                }
            }

            val message = when {
                queuedCount > 0 && skippedCount == 0 && lowerFallbackCount == 0 ->
                    "Queued $queuedCount episode${if (queuedCount == 1) "" else "s"} from Season $seasonNumber."
                queuedCount > 0 && skippedCount == 0 ->
                    "Queued $queuedCount episode${if (queuedCount == 1) "" else "s"} from Season $seasonNumber ($lowerFallbackCount at lower available quality)."
                queuedCount > 0 ->
                    "Queued $queuedCount episode${if (queuedCount == 1) "" else "s"} ($skippedCount unavailable at ${preferredQualityHeight?.let { "${it}p" } ?: "selected quality"})."
                alreadyDownloadedCount > 0 ->
                    "Selected episode${if (alreadyDownloadedCount == 1) " is" else "s are"} already downloaded."
                else ->
                    lastError ?: "No downloadable video streams found for the selected episodes."
            }

            _uiState.update {
                it.copy(
                    isEnqueuingDownload = false,
                    downloadStatusMessage = message
                )
            }
        }
    }

    internal fun pickPreferredBatchSource(
        progressiveSources: List<PlaybackSource>,
        preferredQualityHeight: Int?
    ): PlaybackSource? {
        if (progressiveSources.isEmpty()) return null
        val target = preferredQualityHeight?.takeIf { it > 0 }
            ?: return progressiveSources.maxByOrNull { it.qualityHeight }
        return progressiveSources.firstOrNull { it.qualityHeight == target }
            ?: progressiveSources.filter { it.qualityHeight in 1..target }.maxByOrNull { it.qualityHeight }
    }

    fun clearDownloadStatus() {
        _uiState.update { it.copy(downloadStatusMessage = null) }
    }

    private fun checkPlayback(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ) {
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            _uiState.update { it.copy(isCheckingPlayback = true, playbackError = null) }
            moviesRepository.resolvePlayback(providerId, titleId, seasonNumber, episodeNumber).fold(
                onSuccess = { resolution ->
                    val available = resolution as? PlaybackResolution.Available
                    val epSizes = if (seasonNumber != null && episodeNumber != null && available != null) {
                        extractProgressiveSizesMap(available.sources)
                    } else {
                        emptyMap()
                    }
                    _uiState.update { current ->
                        val updatedEpisodes = if (epSizes.isNotEmpty() && seasonNumber != null && episodeNumber != null) {
                            current.episodes.map { ep ->
                                if (ep.seasonNumber == seasonNumber && ep.episodeNumber == episodeNumber) {
                                    ep.copy(sizesMbByQuality = ep.sizesMbByQuality + epSizes)
                                } else {
                                    ep
                                }
                            }
                        } else {
                            current.episodes
                        }
                        current.copy(
                            isCheckingPlayback = false,
                            playbackResolution = resolution,
                            playbackError = null,
                            episodes = updatedEpisodes
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isCheckingPlayback = false,
                            playbackError = error.message?.takeIf { m -> m.isNotBlank() }
                                ?: "Unable to check video availability."
                        )
                    }
                }
            )
        }
    }

    fun onEpisodeDownloadButtonClick(episode: EpisodeItem) {
        val epKey = episode.seasonNumber to episode.episodeNumber
        val currentState = _uiState.value.episodeDownloads[epKey] ?: EpisodeDownloadUiState()
        when (currentState.status) {
            EpisodeDownloadStatus.STARTING -> return
            EpisodeDownloadStatus.COMPLETED -> {
                _uiState.update {
                    it.copy(actionFeedbackMessage = "S${episode.seasonNumber} · E${episode.episodeNumber} is already downloaded offline.")
                }
                return
            }
            EpisodeDownloadStatus.DOWNLOADING -> {
                currentState.taskId?.let { pauseEpisodeDownload(it) }
                return
            }
            EpisodeDownloadStatus.PAUSED -> {
                currentState.taskId?.let { resumeEpisodeDownload(it) }
                return
            }
            EpisodeDownloadStatus.FAILED -> {
                if (currentState.taskId != null) {
                    retryEpisodeDownload(currentState.taskId)
                    return
                }
            }
            EpisodeDownloadStatus.IDLE -> Unit
        }

        val cachedSources = resolvedEpisodeSourcesCache[epKey]
        if (!cachedSources.isNullOrEmpty()) {
            handleResolvedEpisodeSources(episode, cachedSources)
            return
        }

        if (episodeResolveJobs[epKey]?.isActive == true || epKey in resolvingEpisodes || epKey in enqueuingEpisodes) {
            return
        }

        val summary = _uiState.value.details?.summary
        val providerId = summary?.providerId?.takeIf { it.isNotBlank() } ?: currentKey?.first.orEmpty()
        val titleId = summary?.id?.takeIf { it.isNotBlank() } ?: currentKey?.second.orEmpty()
        if (providerId.isBlank() || titleId.isBlank()) return

        resolvingEpisodes.add(epKey)
        recomputeEpisodeDownloadStates()

        episodeResolveJobs[epKey] = viewModelScope.launch {
            try {
                val res = moviesRepository.resolvePlayback(
                    providerId = providerId,
                    titleId = titleId,
                    seasonNumber = episode.seasonNumber,
                    episodeNumber = episode.episodeNumber
                )
                resolvingEpisodes.remove(epKey)
                res.fold(
                    onSuccess = { playback ->
                        if (playback is PlaybackResolution.Available) {
                            val downloadable = filterDownloadableProgressiveSources(playback.sources)
                            if (downloadable.isEmpty()) {
                                _uiState.update {
                                    it.copy(actionErrorMessage = "No downloadable streams available for S${episode.seasonNumber} · E${episode.episodeNumber}.")
                                }
                                recomputeEpisodeDownloadStates()
                            } else {
                                resolvedEpisodeSourcesCache[epKey] = downloadable
                                handleResolvedEpisodeSources(episode, downloadable)
                            }
                        } else {
                            _uiState.update {
                                it.copy(actionErrorMessage = "Episode download options aren't available yet.")
                            }
                            recomputeEpisodeDownloadStates()
                        }
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                actionErrorMessage = error.message?.takeIf { m -> m.isNotBlank() }
                                    ?: "Unable to load resolution options for S${episode.seasonNumber} · E${episode.episodeNumber}."
                            )
                        }
                        recomputeEpisodeDownloadStates()
                    }
                )
            } finally {
                resolvingEpisodes.remove(epKey)
                episodeResolveJobs.remove(epKey)
                recomputeEpisodeDownloadStates()
            }
        }
    }

    private fun handleResolvedEpisodeSources(episode: EpisodeItem, sources: List<PlaybackSource>) {
        if (sources.size == 1) {
            startEpisodeDownloadWithSource(
                seasonNumber = episode.seasonNumber,
                episodeNumber = episode.episodeNumber,
                episodeTitle = episode.title,
                source = sources.first()
            )
        } else {
            _uiState.update {
                it.copy(
                    episodeResolutionPicker = EpisodeResolutionPickerState(
                        seasonNumber = episode.seasonNumber,
                        episodeNumber = episode.episodeNumber,
                        episodeTitle = episode.title,
                        sources = sources
                    )
                )
            }
            recomputeEpisodeDownloadStates()
        }
    }

    fun startEpisodeDownloadWithSource(
        seasonNumber: Int,
        episodeNumber: Int,
        episodeTitle: String,
        source: PlaybackSource
    ) {
        _uiState.update { it.copy(episodeResolutionPicker = null) }
        val epKey = seasonNumber to episodeNumber
        val currentStatus = _uiState.value.episodeDownloads[epKey]?.status
        if (epKey in enqueuingEpisodes ||
            currentStatus == EpisodeDownloadStatus.DOWNLOADING ||
            currentStatus == EpisodeDownloadStatus.PAUSED
        ) {
            return
        }

        val bridge = moviesDownloadBridge
        if (bridge == null) {
            _uiState.update { it.copy(actionErrorMessage = "Downloads are not available right now.") }
            return
        }
        val summary = _uiState.value.details?.summary
        if (summary == null) {
            _uiState.update { it.copy(actionErrorMessage = "Still loading title details. Please wait.") }
            return
        }

        enqueuingEpisodes.add(epKey)
        recomputeEpisodeDownloadStates()

        viewModelScope.launch {
            try {
                val cleanEpTitle = episodeTitle.takeIf {
                    it.isNotBlank() && !it.equals("Episode $episodeNumber", ignoreCase = true)
                }
                val epLabel = if (cleanEpTitle != null) {
                    "S$seasonNumber · E$episodeNumber · $cleanEpTitle"
                } else {
                    "S$seasonNumber · E$episodeNumber"
                }
                val result = bridge.enqueueAuthorisedDownload(
                    summary = summary,
                    source = source,
                    episodeLabel = epLabel,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber
                )
                result.fold(
                    onSuccess = {
                        _uiState.update {
                            it.copy(
                                actionFeedbackMessage = "Downloading S$seasonNumber · E$episodeNumber (${source.qualityLabel})"
                            )
                        }
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                actionErrorMessage = error.message?.takeIf { m -> m.isNotBlank() }
                                    ?: "Could not start download for S$seasonNumber · E$episodeNumber."
                            )
                        }
                    }
                )
            } finally {
                enqueuingEpisodes.remove(epKey)
                recomputeEpisodeDownloadStates()
            }
        }
    }

    fun pauseEpisodeDownload(taskId: String) {
        val repo = mediaRepository ?: return
        viewModelScope.launch {
            runCatching { repo.pauseDownload(taskId) }
        }
    }

    fun resumeEpisodeDownload(taskId: String) {
        val repo = mediaRepository ?: return
        viewModelScope.launch {
            runCatching { repo.resumeDownload(taskId) }
        }
    }

    fun retryEpisodeDownload(taskId: String) {
        val repo = mediaRepository ?: return
        viewModelScope.launch {
            runCatching { repo.retryDownload(taskId) }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(actionErrorMessage = error.message ?: "Unable to retry episode download.")
                    }
                }
        }
    }

    fun dismissEpisodeResolutionPicker() {
        _uiState.update { it.copy(episodeResolutionPicker = null) }
    }

    fun setTitleReaction(reaction: com.laterbox.app.data.local.entity.TitleReaction?) {
        val summary = _uiState.value.details?.summary ?: return
        viewModelScope.launch {
            runCatching { moviesRepository.setTitleReaction(summary, reaction) }
        }
    }

    fun setRelatedTitleReaction(
        item: MovieTitleSummary,
        reaction: com.laterbox.app.data.local.entity.TitleReaction?
    ) {
        viewModelScope.launch {
            runCatching { moviesRepository.setTitleReaction(item, reaction) }
        }
    }

    private fun recomputeEpisodeDownloadStates() {
        _uiState.update { current ->
            val summary = current.details?.summary
            val providerId = summary?.providerId?.takeIf { it.isNotBlank() } ?: currentKey?.first.orEmpty()
            val titleId = summary?.id?.takeIf { it.isNotBlank() } ?: currentKey?.second.orEmpty()
            val nextMap = computeEpisodeDownloadStates(
                providerId = providerId,
                titleId = titleId,
                episodes = current.episodes,
                tasks = observedEpisodeTasks,
                offlineMatches = current.offlineMatches,
                startingKeys = resolvingEpisodes + enqueuingEpisodes,
                canonicalId = summary?.canonicalId
            )
            current.copy(episodeDownloads = nextMap)
        }
    }
}

internal fun filterDownloadableProgressiveSources(sources: List<PlaybackSource>): List<PlaybackSource> {
    val progressive = sources.filter { src ->
        src.isAuthorised &&
            !src.format.equals("DASH", ignoreCase = true) &&
            !src.format.equals("HLS", ignoreCase = true) &&
            !src.url.contains(".mpd", ignoreCase = true) &&
            !src.url.contains(".m3u8", ignoreCase = true) &&
            (src.url.startsWith("http://") || src.url.startsWith("https://"))
    }
    return progressive
        .distinctBy { it.qualityLabel.trim().lowercase() }
        .sortedByDescending { src ->
            if (src.qualityHeight > 0) src.qualityHeight else parseQualityHeight(src.qualityLabel)
        }
}

private fun parseQualityHeight(qualityLabel: String): Int {
    val digits = Regex("(\\d{3,4})").find(qualityLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
    return digits ?: 0
}

internal fun computeEpisodeDownloadStates(
    providerId: String,
    titleId: String,
    episodes: List<EpisodeItem>,
    tasks: List<com.laterbox.app.media.domain.model.DownloadTask>,
    offlineMatches: List<OfflineMediaMatch>,
    startingKeys: Set<Pair<Int, Int>>,
    canonicalId: String? = null
): Map<Pair<Int, Int>, EpisodeDownloadUiState> {
    val taskByEpisode = mutableMapOf<Pair<Int, Int>, com.laterbox.app.media.domain.model.DownloadTask>()
    tasks.sortedByDescending { it.updatedAt }.forEach { task ->
        val parts = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.parseMediaParts(task.sourceRef)
        if (parts != null &&
            parts.providerId.equals(providerId, ignoreCase = true) &&
            parts.titleId == titleId &&
            parts.seasonNumber != null &&
            parts.episodeNumber != null
        ) {
            val epKey = parts.seasonNumber to parts.episodeNumber
            if (!taskByEpisode.containsKey(epKey)) {
                taskByEpisode[epKey] = task
            }
        }
    }

    val offlineEpisodes = com.laterbox.app.movies.domain.model.OfflineAvailabilityIndex
        .from(offlineMatches)
        .allDownloadedEpisodes(providerId, titleId, canonicalId)

    val allKeys = buildSet {
        episodes.forEach { add(it.seasonNumber to it.episodeNumber) }
        addAll(taskByEpisode.keys)
        addAll(offlineEpisodes)
        addAll(startingKeys)
    }

    val result = mutableMapOf<Pair<Int, Int>, EpisodeDownloadUiState>()
    for (epKey in allKeys) {
        val task = taskByEpisode[epKey]
        val isOfflineDone = epKey in offlineEpisodes
        val isStarting = epKey in startingKeys

        val uiState = when {
            isStarting -> EpisodeDownloadUiState(
                status = EpisodeDownloadStatus.STARTING,
                taskId = task?.id,
                progressPercent = task?.progress ?: 0,
                qualityLabel = task?.qualityLabel
            )
            task != null -> when (task.status) {
                com.laterbox.app.media.domain.model.DownloadState.QUEUED,
                com.laterbox.app.media.domain.model.DownloadState.WAITING_FOR_WIFI,
                com.laterbox.app.media.domain.model.DownloadState.INSPECTING,
                com.laterbox.app.media.domain.model.DownloadState.READY -> {
                    if (task.progress > 0 || task.downloadedBytes > 0L) {
                        EpisodeDownloadUiState(
                            status = EpisodeDownloadStatus.DOWNLOADING,
                            taskId = task.id,
                            progressPercent = task.progress.coerceIn(0, 100),
                            qualityLabel = task.qualityLabel
                        )
                    } else {
                        EpisodeDownloadUiState(
                            status = EpisodeDownloadStatus.STARTING,
                            taskId = task.id,
                            progressPercent = 0,
                            qualityLabel = task.qualityLabel
                        )
                    }
                }
                com.laterbox.app.media.domain.model.DownloadState.DOWNLOADING,
                com.laterbox.app.media.domain.model.DownloadState.PROCESSING -> EpisodeDownloadUiState(
                    status = EpisodeDownloadStatus.DOWNLOADING,
                    taskId = task.id,
                    progressPercent = task.progress.coerceIn(0, 100),
                    qualityLabel = task.qualityLabel
                )
                com.laterbox.app.media.domain.model.DownloadState.PAUSED -> EpisodeDownloadUiState(
                    status = EpisodeDownloadStatus.PAUSED,
                    taskId = task.id,
                    progressPercent = task.progress.coerceIn(0, 100),
                    qualityLabel = task.qualityLabel
                )
                com.laterbox.app.media.domain.model.DownloadState.COMPLETED -> {
                    if (isOfflineDone) {
                        EpisodeDownloadUiState(
                            status = EpisodeDownloadStatus.COMPLETED,
                            taskId = task.id,
                            progressPercent = 100,
                            qualityLabel = task.qualityLabel
                        )
                    } else {
                        EpisodeDownloadUiState(status = EpisodeDownloadStatus.IDLE)
                    }
                }
                com.laterbox.app.media.domain.model.DownloadState.FAILED -> EpisodeDownloadUiState(
                    status = EpisodeDownloadStatus.FAILED,
                    taskId = task.id,
                    progressPercent = task.progress.coerceIn(0, 100),
                    qualityLabel = task.qualityLabel,
                    errorMessage = task.errorMessage ?: "Download interrupted"
                )
                com.laterbox.app.media.domain.model.DownloadState.CANCELLED -> {
                    if (isOfflineDone) {
                        EpisodeDownloadUiState(
                            status = EpisodeDownloadStatus.COMPLETED,
                            progressPercent = 100
                        )
                    } else {
                        EpisodeDownloadUiState(status = EpisodeDownloadStatus.IDLE)
                    }
                }
            }
            isOfflineDone -> EpisodeDownloadUiState(
                status = EpisodeDownloadStatus.COMPLETED,
                progressPercent = 100
            )
            else -> EpisodeDownloadUiState(status = EpisodeDownloadStatus.IDLE)
        }
        result[epKey] = uiState
    }
    return result
}

