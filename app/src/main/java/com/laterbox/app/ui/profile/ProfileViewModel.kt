package com.laterbox.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.laterbox.app.data.local.entity.TitleFeedbackEntity
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.MoviesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ProfileHistoryEntry(
    val key: String,
    val primaryItem: WatchHistoryItem,
    val title: String,
    val artworkUrl: String?,
    val isSeries: Boolean,
    val episodeBadge: String?,
    val episodeCount: Int,
    val progressFraction: Float,
    val activityLabel: String = com.laterbox.app.movies.ui.ViewingHistoryActivityClassifier
        .resolveForPlayback(primaryItem, isAggregatedSeries = isSeries && episodeCount > 1)
        .label,
    val isDetailsViewed: Boolean = false,
    val activityTimestampMs: Long = primaryItem.lastWatchedAt
)

data class ProfileUiState(
    val recentHistory: List<ProfileHistoryEntry> = emptyList(),
    val totalHistoryCount: Int = 0,
    val likedTitles: List<MovieTitleSummary> = emptyList(),
    val watchlist: List<MovieTitleSummary> = emptyList(),
    val collections: List<CollectionWithCount> = emptyList()
)

class ProfileViewModel(
    private val moviesRepository: MoviesRepository?,
    private val collectionRepository: CollectionRepository
) : ViewModel() {

    private val cachedPosterByKey = MutableStateFlow<Map<String, String>>(emptyMap())

    private val rawHistoryFlow = moviesRepository?.observeViewingHistory(200) ?: flowOf(emptyList())
    private val rawRecentlyViewedFlow = moviesRepository?.observeRecentlyViewed(40) ?: flowOf(emptyList())
    private val rawWatchlistFlow = moviesRepository?.observeWatchlist() ?: flowOf(emptyList())
    private val rawFeedbackFlow = moviesRepository?.observeAllTitleFeedback() ?: flowOf(emptyList())

    init {
        if (moviesRepository != null) {
            viewModelScope.launch {
                combine(rawHistoryFlow, rawFeedbackFlow) { history, feedback ->
                    Pair(history, feedback)
                }.collect { (history, feedback) ->
                    val existing = cachedPosterByKey.value
                    val missing = linkedMapOf<String, Pair<String, String>>()
                    history.take(30).forEach { entry ->
                        val key = entry.stableMediaKey
                        if (entry.backdropUrl.isNullOrBlank() && entry.posterUrl.isNullOrBlank() && key !in existing) {
                            missing[key] = entry.providerId to entry.titleId
                        }
                    }
                    feedback.filter { it.reaction == TitleReaction.LIKE.name }.take(40).forEach { fb ->
                        if (fb.mediaKey !in existing) {
                            missing[fb.mediaKey] = fb.providerId to fb.titleId
                        }
                    }
                    if (missing.isNotEmpty()) {
                        val resolved = existing.toMutableMap()
                        var changed = false
                        for ((key, ids) in missing) {
                            val snapshot = runCatching {
                                moviesRepository.getCachedDetailsFast(ids.first, ids.second)
                            }.getOrNull()
                            val url = snapshot?.details?.summary?.posterUrl?.takeIf { it.isNotBlank() }
                                ?: snapshot?.details?.summary?.backdropUrl?.takeIf { it.isNotBlank() }
                            if (url != null) {
                                resolved[key] = url
                                changed = true
                            }
                        }
                        if (changed) {
                            cachedPosterByKey.value = resolved
                        }
                    }
                }
            }
        }
    }

    private val mediaHistoryInputsFlow = combine(
        rawHistoryFlow,
        rawRecentlyViewedFlow
    ) { history, recentlyViewed ->
        history to recentlyViewed
    }

    val uiState: StateFlow<ProfileUiState> = combine(
        mediaHistoryInputsFlow,
        rawWatchlistFlow,
        rawFeedbackFlow,
        collectionRepository.collectionsWithCountsSortedByRecency,
        cachedPosterByKey
    ) { (history, recentlyViewed), watchlist, feedback, collections, cachedPosters ->
        val posterLookup = buildMap<String, MovieTitleSummary> {
            watchlist.forEach { summary ->
                put(summary.stableMediaKey, summary)
                put(summary.compositeId, summary)
            }
            recentlyViewed.forEach { summary ->
                putIfAbsent(summary.stableMediaKey, summary)
                putIfAbsent(summary.compositeId, summary)
            }
        }
        val historyLookup = buildMap<String, WatchHistoryItem> {
            history.forEach { item ->
                putIfAbsent(item.stableMediaKey, item)
                putIfAbsent(item.compositeId, item)
            }
        }

        val groupedHistory = buildProfileHistoryEntries(
            history = history,
            recentlyViewed = recentlyViewed,
            posterLookup = posterLookup,
            cachedPosters = cachedPosters
        )

        val liked = feedback
            .asSequence()
            .filter { it.reaction == TitleReaction.LIKE.name }
            .sortedByDescending { it.updatedAtMs }
            .map { fb -> fb.toMovieTitleSummary(posterLookup, historyLookup, cachedPosters) }
            .distinctBy { it.stableMediaKey }
            .toList()

        ProfileUiState(
            recentHistory = groupedHistory.take(20),
            totalHistoryCount = groupedHistory.size,
            likedTitles = liked,
            watchlist = watchlist,
            collections = collections
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProfileUiState()
    )

    fun unlikeTitle(summary: MovieTitleSummary) {
        val repo = moviesRepository ?: return
        viewModelScope.launch {
            runCatching { repo.setTitleReaction(summary, null) }
        }
    }

    fun createCollection(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            runCatching { collectionRepository.createCollection(trimmed) }
        }
    }

    fun renameCollection(id: Long, name: String) {
        val trimmed = name.trim()
        if (id <= 0L || trimmed.isEmpty()) return
        viewModelScope.launch {
            runCatching { collectionRepository.updateCollection(id, trimmed) }
        }
    }

    fun deleteCollection(id: Long) {
        if (id <= 0L) return
        viewModelScope.launch {
            runCatching { collectionRepository.deleteCollection(id) }
        }
    }

    companion object {
        internal fun buildProfileHistoryEntries(
            history: List<WatchHistoryItem>,
            recentlyViewed: List<MovieTitleSummary> = emptyList(),
            posterLookup: Map<String, MovieTitleSummary> = emptyMap(),
            cachedPosters: Map<String, String> = emptyMap()
        ): List<ProfileHistoryEntry> {
            if (history.isEmpty() && recentlyViewed.isEmpty()) return emptyList()
            val sorted = history.sortedByDescending { it.lastWatchedAt }
            val seenSeries = linkedMapOf<String, MutableList<WatchHistoryItem>>()
            val orderedKeys = mutableListOf<String>()
            val singleByKey = linkedMapOf<String, WatchHistoryItem>()
            val playbackTitleKeys = hashSetOf<String>()

            for (item in sorted) {
                playbackTitleKeys.add(item.stableMediaKey)
                playbackTitleKeys.add(item.compositeId)
                val isSeries = !item.isTrailer && (
                    item.kind == MediaKind.TV_SERIES ||
                        item.kind == MediaKind.SHORT_DRAMA ||
                        item.seasonNumber != null ||
                        item.episodeNumber != null
                    )
                if (isSeries) {
                    val seriesKey = "series:${item.stableMediaKey}"
                    val bucket = seenSeries.getOrPut(seriesKey) {
                        orderedKeys.add(seriesKey)
                        mutableListOf()
                    }
                    bucket.add(item)
                } else {
                    val singleKey = if (item.isTrailer) {
                        "trailer:${item.stableMediaKey}"
                    } else {
                        "movie:${item.stableMediaKey}"
                    }
                    if (singleKey !in singleByKey) {
                        orderedKeys.add(singleKey)
                        singleByKey[singleKey] = item
                    }
                }
            }

            val playbackEntries = orderedKeys.mapNotNull { key ->
                val bucket = seenSeries[key]
                if (bucket != null) {
                    val latest = bucket.first()
                    val fallbackSummary = posterLookup[latest.stableMediaKey] ?: posterLookup[latest.compositeId]
                    val artwork = latest.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: latest.posterUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSummary?.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSummary?.posterUrl?.takeIf { it.isNotBlank() }
                        ?: cachedPosters[latest.stableMediaKey]
                    val badge = com.laterbox.app.movies.ui.ViewingHistoryActivityClassifier
                        .formatCompactEpisodeSubtitle(latest)
                    val activityType = com.laterbox.app.movies.ui.ViewingHistoryActivityClassifier
                        .resolveForPlayback(latest, isAggregatedSeries = bucket.size > 1)
                    val fraction = if (latest.durationMs > 0L) {
                        (latest.positionMs.toFloat() / latest.durationMs.toFloat()).coerceIn(0f, 1f)
                    } else if (latest.isCompleted) {
                        1f
                    } else {
                        0f
                    }
                    ProfileHistoryEntry(
                        key = key,
                        primaryItem = latest,
                        title = latest.title,
                        artworkUrl = artwork,
                        isSeries = true,
                        episodeBadge = badge,
                        episodeCount = bucket.size,
                        progressFraction = fraction,
                        activityLabel = activityType.label,
                        isDetailsViewed = false,
                        activityTimestampMs = latest.lastWatchedAt
                    )
                } else {
                    val item = singleByKey[key] ?: return@mapNotNull null
                    val fallbackSummary = posterLookup[item.stableMediaKey] ?: posterLookup[item.compositeId]
                    val artwork = item.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: item.posterUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSummary?.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSummary?.posterUrl?.takeIf { it.isNotBlank() }
                        ?: cachedPosters[item.stableMediaKey]
                    val activityType = com.laterbox.app.movies.ui.ViewingHistoryActivityClassifier
                        .resolveForPlayback(item, isAggregatedSeries = false)
                    val fraction = if (item.durationMs > 0L) {
                        (item.positionMs.toFloat() / item.durationMs.toFloat()).coerceIn(0f, 1f)
                    } else if (item.isCompleted) {
                        1f
                    } else {
                        0f
                    }
                    ProfileHistoryEntry(
                        key = key,
                        primaryItem = item,
                        title = item.title,
                        artworkUrl = artwork,
                        isSeries = false,
                        episodeBadge = null,
                        episodeCount = 1,
                        progressFraction = fraction,
                        activityLabel = activityType.label,
                        isDetailsViewed = false,
                        activityTimestampMs = item.lastWatchedAt
                    )
                }
            }

            val seenDetailKeys = hashSetOf<String>()
            val detailEntries = recentlyViewed.mapNotNull { summary ->
                if (summary.stableMediaKey in playbackTitleKeys || summary.compositeId in playbackTitleKeys) {
                    return@mapNotNull null
                }
                if (!seenDetailKeys.add(summary.stableMediaKey)) {
                    return@mapNotNull null
                }
                val ts = summary.addedAtMs ?: 0L
                val artwork = summary.backdropUrl?.takeIf { it.isNotBlank() }
                    ?: summary.posterUrl?.takeIf { it.isNotBlank() }
                    ?: cachedPosters[summary.stableMediaKey]
                val detailAnchor = WatchHistoryItem(
                    compositeId = summary.compositeId,
                    providerId = summary.providerId,
                    titleId = summary.id,
                    title = summary.title,
                    kind = summary.kind,
                    posterUrl = summary.posterUrl,
                    backdropUrl = summary.backdropUrl,
                    positionMs = 0L,
                    durationMs = 0L,
                    lastWatchedAt = ts,
                    canonicalId = summary.canonicalId
                )
                ProfileHistoryEntry(
                    key = "detail:${summary.stableMediaKey}",
                    primaryItem = detailAnchor,
                    title = summary.title,
                    artworkUrl = artwork,
                    isSeries = summary.kind.isEpisodic,
                    episodeBadge = null,
                    episodeCount = 0,
                    progressFraction = 0f,
                    activityLabel = com.laterbox.app.movies.ui.ViewingHistoryActivityType.DETAILS_VIEWED.label,
                    isDetailsViewed = true,
                    activityTimestampMs = ts
                )
            }

            return (playbackEntries + detailEntries).sortedByDescending { it.activityTimestampMs }
        }

        private fun TitleFeedbackEntity.toMovieTitleSummary(
            posterLookup: Map<String, MovieTitleSummary>,
            historyLookup: Map<String, WatchHistoryItem>,
            cachedPosters: Map<String, String>
        ): MovieTitleSummary {
            val fromWatchlist = posterLookup[mediaKey] ?: posterLookup[compositeId]
            if (fromWatchlist != null) return fromWatchlist
            val fromHistory = historyLookup[mediaKey] ?: historyLookup[compositeId]
            val parsedKind = runCatching { MediaKind.valueOf(kind) }.getOrElse { MediaKind.MOVIE }
            return MovieTitleSummary(
                id = titleId,
                providerId = providerId,
                canonicalId = canonicalId,
                kind = parsedKind,
                title = title,
                posterUrl = fromHistory?.posterUrl ?: cachedPosters[mediaKey],
                backdropUrl = fromHistory?.backdropUrl,
                genres = genresCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
        }
    }
}
