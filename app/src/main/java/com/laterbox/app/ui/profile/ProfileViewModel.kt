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
    val progressFraction: Float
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

    val uiState: StateFlow<ProfileUiState> = combine(
        rawHistoryFlow,
        rawWatchlistFlow,
        rawFeedbackFlow,
        collectionRepository.collectionsWithCounts,
        cachedPosterByKey
    ) { history, watchlist, feedback, collections, cachedPosters ->
        val posterLookup = buildMap<String, MovieTitleSummary> {
            watchlist.forEach { summary ->
                put(summary.stableMediaKey, summary)
                put(summary.compositeId, summary)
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

    companion object {
        internal fun buildProfileHistoryEntries(
            history: List<WatchHistoryItem>,
            posterLookup: Map<String, MovieTitleSummary> = emptyMap(),
            cachedPosters: Map<String, String> = emptyMap()
        ): List<ProfileHistoryEntry> {
            if (history.isEmpty()) return emptyList()
            val sorted = history.sortedByDescending { it.lastWatchedAt }
            val seenSeries = linkedMapOf<String, MutableList<WatchHistoryItem>>()
            val orderedKeys = mutableListOf<String>()
            val singleByKey = linkedMapOf<String, WatchHistoryItem>()

            for (item in sorted) {
                val isSeries = item.kind == MediaKind.TV_SERIES ||
                    item.kind == MediaKind.SHORT_DRAMA ||
                    item.seasonNumber != null ||
                    item.episodeNumber != null
                if (isSeries) {
                    val seriesKey = "series:${item.stableMediaKey}"
                    val bucket = seenSeries.getOrPut(seriesKey) {
                        orderedKeys.add(seriesKey)
                        mutableListOf()
                    }
                    bucket.add(item)
                } else {
                    val movieKey = "movie:${item.stableMediaKey}"
                    if (movieKey !in singleByKey) {
                        orderedKeys.add(movieKey)
                        singleByKey[movieKey] = item
                    }
                }
            }

            return orderedKeys.mapNotNull { key ->
                val bucket = seenSeries[key]
                if (bucket != null) {
                    val latest = bucket.first()
                    val fallbackSummary = posterLookup[latest.stableMediaKey] ?: posterLookup[latest.compositeId]
                    val artwork = latest.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: latest.posterUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSummary?.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSummary?.posterUrl?.takeIf { it.isNotBlank() }
                        ?: cachedPosters[latest.stableMediaKey]
                    val badge = when {
                        latest.seasonNumber != null && latest.episodeNumber != null ->
                            "S${latest.seasonNumber} · E${latest.episodeNumber}"
                        latest.episodeNumber != null -> "Ep ${latest.episodeNumber}"
                        else -> null
                    }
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
                        progressFraction = fraction
                    )
                } else {
                    val item = singleByKey[key] ?: return@mapNotNull null
                    val fallbackSummary = posterLookup[item.stableMediaKey] ?: posterLookup[item.compositeId]
                    val artwork = item.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: item.posterUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSummary?.backdropUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSummary?.posterUrl?.takeIf { it.isNotBlank() }
                        ?: cachedPosters[item.stableMediaKey]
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
                        progressFraction = fraction
                    )
                }
            }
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
