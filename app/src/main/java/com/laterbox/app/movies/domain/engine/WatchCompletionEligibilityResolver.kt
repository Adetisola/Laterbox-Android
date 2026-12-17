package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.model.PlaybackProgressState
import com.laterbox.app.movies.data.local.MoviesCacheJsonCodec
import com.laterbox.app.movies.data.local.dao.MoviesDao
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem

/**
 * Central three-state watch eligibility classification shared across UI badges,
 * Detail completion state, History/Continue Watching, Sync, and "Because You Watched" ranking.
 */
enum class WatchEligibilityState {
    STARTED_IN_PROGRESS,
    COMPLETED_BY_PLAYBACK,
    EXPLICITLY_MARKED_WATCHED;

    val isCompletedOrWatched: Boolean
        get() = this == COMPLETED_BY_PLAYBACK || this == EXPLICITLY_MARKED_WATCHED

    val isEligibleForBecauseYouWatched: Boolean
        get() = isCompletedOrWatched
}

data class TitleWatchEligibilityEvaluation(
    val mediaKey: String,
    val title: String,
    val kind: MediaKind,
    val state: WatchEligibilityState?,
    val completedEpisodeCount: Int = 0,
    val totalKnownEpisodes: Int = 0
) {
    val isCompleted: Boolean
        get() = state?.isCompletedOrWatched == true

    val isBywEligible: Boolean
        get() = state?.isEligibleForBecauseYouWatched == true
}

object WatchCompletionEligibilityResolver {

    fun classifyHistoryItemState(item: WatchHistoryItem): WatchEligibilityState? {
        if (item.isTrailer || item.isHiddenTitle) return null
        return when {
            item.progressState == PlaybackProgressState.EXPLICITLY_WATCHED ->
                WatchEligibilityState.EXPLICITLY_MARKED_WATCHED
            PlaybackProgressClassifier.isHistoryItemCompleted(item) ->
                WatchEligibilityState.COMPLETED_BY_PLAYBACK
            item.progressState != PlaybackProgressState.DISMISSED &&
                (item.positionMs > 0L || item.progressState == PlaybackProgressState.IN_PROGRESS || item.progressState == PlaybackProgressState.NEAR_COMPLETION) ->
                WatchEligibilityState.STARTED_IN_PROGRESS
            else -> null
        }
    }

    fun classifyEntityState(entity: MovieWatchHistoryEntity): WatchEligibilityState? {
        if (entity.isTrailer || entity.isHiddenTitle) return null
        val wireState = PlaybackProgressState.fromWire(entity.progressState)
        return when {
            wireState == PlaybackProgressState.EXPLICITLY_WATCHED ->
                WatchEligibilityState.EXPLICITLY_MARKED_WATCHED
            PlaybackProgressClassifier.isEntityCompleted(entity) ->
                WatchEligibilityState.COMPLETED_BY_PLAYBACK
            wireState != PlaybackProgressState.DISMISSED &&
                (entity.positionMs > 0L || wireState == PlaybackProgressState.IN_PROGRESS || wireState == PlaybackProgressState.NEAR_COMPLETION) ->
                WatchEligibilityState.STARTED_IN_PROGRESS
            else -> null
        }
    }

    fun evaluateMovieEntities(
        mediaKey: String,
        title: String,
        kind: MediaKind,
        entries: List<MovieWatchHistoryEntity>
    ): TitleWatchEligibilityEvaluation {
        val valid = entries
            .filter { !it.isTrailer && !it.isHiddenTitle && (it.seasonNumber ?: 0) == 0 && (it.episodeNumber ?: 0) == 0 }
            .maxByOrNull { it.lastWatchedAt }
        val state = valid?.let(::classifyEntityState)
        return TitleWatchEligibilityEvaluation(
            mediaKey = mediaKey,
            title = title,
            kind = kind,
            state = state,
            completedEpisodeCount = if (state?.isCompletedOrWatched == true) 1 else 0,
            totalKnownEpisodes = 1
        )
    }

    fun evaluateSeriesEntities(
        mediaKey: String,
        title: String,
        kind: MediaKind,
        seasons: List<SeasonSummary>,
        episodesBySeason: Map<Int, List<EpisodeItem>> = emptyMap(),
        entries: List<MovieWatchHistoryEntity>
    ): TitleWatchEligibilityEvaluation {
        val nonTrailer = entries.filter { !it.isTrailer && !it.isHiddenTitle }
        // Null-season (0:0) rows NEVER grant series completion.
        val episodeStates = linkedMapOf<Pair<Int, Int>, WatchEligibilityState>()
        var hasAnyInProgressEpisode = false
        for (entry in nonTrailer) {
            val se = entry.seasonNumber ?: continue
            val ep = entry.episodeNumber ?: continue
            if (se <= 0 || ep <= 0) continue
            val st = classifyEntityState(entry) ?: continue
            if (st == WatchEligibilityState.STARTED_IN_PROGRESS) {
                hasAnyInProgressEpisode = true
            } else if (st.isCompletedOrWatched) {
                val existing = episodeStates[se to ep]
                if (existing == null || existing == WatchEligibilityState.COMPLETED_BY_PLAYBACK) {
                    episodeStates[se to ep] = st
                }
            }
        }
        return buildSeriesEvaluation(
            mediaKey = mediaKey,
            title = title,
            kind = kind,
            seasons = seasons,
            episodesBySeason = episodesBySeason,
            completedEpisodeStates = episodeStates,
            hasAnyInProgressEpisode = hasAnyInProgressEpisode
        )
    }

    fun evaluateSeriesItems(
        mediaKey: String,
        title: String,
        kind: MediaKind,
        seasons: List<SeasonSummary>,
        episodesBySeason: Map<Int, List<EpisodeItem>> = emptyMap(),
        items: List<WatchHistoryItem>
    ): TitleWatchEligibilityEvaluation {
        val nonTrailer = items.filter { !it.isTrailer && !it.isHiddenTitle }
        val episodeStates = linkedMapOf<Pair<Int, Int>, WatchEligibilityState>()
        var hasAnyInProgressEpisode = false
        for (item in nonTrailer) {
            val se = item.seasonNumber ?: continue
            val ep = item.episodeNumber ?: continue
            if (se <= 0 || ep <= 0) continue
            val st = classifyHistoryItemState(item) ?: continue
            if (st == WatchEligibilityState.STARTED_IN_PROGRESS) {
                hasAnyInProgressEpisode = true
            } else if (st.isCompletedOrWatched) {
                val existing = episodeStates[se to ep]
                if (existing == null || existing == WatchEligibilityState.COMPLETED_BY_PLAYBACK) {
                    episodeStates[se to ep] = st
                }
            }
        }
        return buildSeriesEvaluation(
            mediaKey = mediaKey,
            title = title,
            kind = kind,
            seasons = seasons,
            episodesBySeason = episodesBySeason,
            completedEpisodeStates = episodeStates,
            hasAnyInProgressEpisode = hasAnyInProgressEpisode
        )
    }

    private fun buildSeriesEvaluation(
        mediaKey: String,
        title: String,
        kind: MediaKind,
        seasons: List<SeasonSummary>,
        episodesBySeason: Map<Int, List<EpisodeItem>>,
        completedEpisodeStates: Map<Pair<Int, Int>, WatchEligibilityState>,
        hasAnyInProgressEpisode: Boolean
    ): TitleWatchEligibilityEvaluation {
        val positiveSeasons = seasons.filter { it.seasonNumber > 0 }
        if (positiveSeasons.isEmpty()) {
            // Failed season fetches / unknown episode counts NEVER grant series completion.
            val fallbackState = if (completedEpisodeStates.isNotEmpty() || hasAnyInProgressEpisode) {
                WatchEligibilityState.STARTED_IN_PROGRESS
            } else null
            return TitleWatchEligibilityEvaluation(
                mediaKey = mediaKey,
                title = title,
                kind = kind,
                state = fallbackState,
                completedEpisodeCount = completedEpisodeStates.size,
                totalKnownEpisodes = 0
            )
        }

        val expectedTargets = LinkedHashSet<Pair<Int, Int>>()
        var hasUnknownSeasonCount = false
        for (season in positiveSeasons) {
            val loadedNumbers = episodesBySeason[season.seasonNumber]
                ?.map { it.episodeNumber }
                ?.filter { it > 0 }
                ?.distinct()
                .orEmpty()
            val seasonNumbers = when {
                loadedNumbers.isNotEmpty() -> loadedNumbers
                season.availableEpisodes.isNotEmpty() -> season.availableEpisodes.filter { it > 0 }.distinct()
                season.episodeCount > 0 -> (1..season.episodeCount).toList()
                else -> emptyList()
            }
            if (seasonNumbers.isEmpty()) {
                hasUnknownSeasonCount = true
            } else {
                seasonNumbers.forEach { epNum -> expectedTargets.add(season.seasonNumber to epNum) }
            }
        }

        val totalKnown = expectedTargets.size
        val completedKnownCount = expectedTargets.count { it in completedEpisodeStates }
        if (hasUnknownSeasonCount || totalKnown == 0) {
            val partialState = if (completedEpisodeStates.isNotEmpty() || hasAnyInProgressEpisode) {
                WatchEligibilityState.STARTED_IN_PROGRESS
            } else null
            return TitleWatchEligibilityEvaluation(
                mediaKey = mediaKey,
                title = title,
                kind = kind,
                state = partialState,
                completedEpisodeCount = completedEpisodeStates.size,
                totalKnownEpisodes = totalKnown
            )
        }

        val allCompleted = expectedTargets.all { it in completedEpisodeStates }
        val finalState = when {
            allCompleted -> {
                val anyExplicit = expectedTargets.any {
                    completedEpisodeStates[it] == WatchEligibilityState.EXPLICITLY_MARKED_WATCHED
                }
                if (anyExplicit) {
                    WatchEligibilityState.EXPLICITLY_MARKED_WATCHED
                } else {
                    WatchEligibilityState.COMPLETED_BY_PLAYBACK
                }
            }
            completedEpisodeStates.isNotEmpty() || hasAnyInProgressEpisode ->
                WatchEligibilityState.STARTED_IN_PROGRESS
            else -> null
        }

        return TitleWatchEligibilityEvaluation(
            mediaKey = mediaKey,
            title = title,
            kind = kind,
            state = finalState,
            completedEpisodeCount = completedKnownCount,
            totalKnownEpisodes = totalKnown
        )
    }

    /**
     * Filters watch history entries down to one representative row per eligible completed/watched title
     * suitable for "Because You Watched" anchoring.
     */
    fun filterEligibleBywAnchors(
        watchHistory: List<WatchHistoryItem>,
        detailsByKey: Map<String, MediaDetails> = emptyMap(),
        episodesByTitleKey: Map<String, Map<Int, List<EpisodeItem>>> = emptyMap(),
        completedKeysOverride: Set<String>? = null
    ): List<WatchHistoryItem> {
        if (watchHistory.isEmpty()) return emptyList()
        val grouped = watchHistory
            .filter { !it.isTrailer && !it.isHiddenTitle }
            .groupBy { it.stableMediaKey }

        val eligible = mutableListOf<WatchHistoryItem>()
        for ((stableKey, rows) in grouped) {
            val latest = rows.maxByOrNull { it.lastWatchedAt } ?: continue
            if (completedKeysOverride != null) {
                val matchesOverride = stableKey in completedKeysOverride ||
                    latest.compositeId in completedKeysOverride ||
                    (latest.canonicalId != null && latest.canonicalId in completedKeysOverride)
                if (matchesOverride) {
                    eligible += latest
                }
                continue
            }

            if (!latest.kind.isEpisodic) {
                val movieRows = rows.filter { (it.seasonNumber ?: 0) == 0 && (it.episodeNumber ?: 0) == 0 }
                val latestMovie = movieRows.maxByOrNull { it.lastWatchedAt } ?: continue
                if (classifyHistoryItemState(latestMovie)?.isEligibleForBecauseYouWatched == true) {
                    eligible += latestMovie
                }
            } else {
                val details = detailsByKey[stableKey]
                    ?: detailsByKey[latest.compositeId]
                    ?: latest.canonicalId?.let { detailsByKey[it] }
                val epMap = episodesByTitleKey[stableKey]
                    ?: episodesByTitleKey[latest.compositeId]
                    ?: emptyMap()
                val seasons = details?.seasons.orEmpty()
                val eval = evaluateSeriesItems(
                    mediaKey = stableKey,
                    title = latest.title,
                    kind = latest.kind,
                    seasons = seasons,
                    episodesBySeason = epMap,
                    items = rows
                )
                if (eval.isBywEligible) {
                    val bestCompletedEp = rows
                        .filter { (it.seasonNumber ?: 0) > 0 && (it.episodeNumber ?: 0) > 0 && PlaybackProgressClassifier.isHistoryItemCompleted(it) }
                        .maxByOrNull { it.lastWatchedAt }
                    if (bestCompletedEp != null) {
                        eligible += bestCompletedEp
                    }
                }
            }
        }
        return eligible.sortedByDescending { it.lastWatchedAt }
    }

    fun computeEligibleCompletedKeysFromEntities(
        history: List<MovieWatchHistoryEntity>,
        detailsByKey: Map<String, MediaDetails>,
        episodesByTitleKey: Map<String, Map<Int, List<EpisodeItem>>> = emptyMap()
    ): Set<String> {
        if (history.isEmpty()) return emptySet()
        val nonTrailer = history.filter { !it.isTrailer && !it.isHiddenTitle }
        if (nonTrailer.isEmpty()) return emptySet()
        val grouped = nonTrailer.groupBy { entity ->
            entity.canonicalId?.takeIf { it.isNotBlank() } ?: entity.compositeId
        }
        val completed = LinkedHashSet<String>()
        for ((groupKey, rows) in grouped) {
            val latest = rows.maxByOrNull { it.lastWatchedAt } ?: continue
            val kind = MediaKind.fromWire(latest.kind)
            val isEligible = if (!kind.isEpisodic) {
                evaluateMovieEntities(
                    mediaKey = groupKey,
                    title = latest.title,
                    kind = kind,
                    entries = rows
                ).isCompleted
            } else {
                val details = rows.firstNotNullOfOrNull { r ->
                    detailsByKey[r.compositeId]
                        ?: r.canonicalId?.let { detailsByKey[it] }
                } ?: detailsByKey[groupKey]
                val epMap = rows.firstNotNullOfOrNull { r ->
                    episodesByTitleKey[r.compositeId]
                        ?: r.canonicalId?.let { episodesByTitleKey[it] }
                } ?: episodesByTitleKey[groupKey]
                ?: emptyMap()
                val seasons = details?.seasons.orEmpty()
                evaluateSeriesEntities(
                    mediaKey = groupKey,
                    title = latest.title,
                    kind = kind,
                    seasons = seasons,
                    episodesBySeason = epMap,
                    entries = rows
                ).isCompleted
            }
            if (isEligible) {
                completed.add(groupKey)
                rows.forEach { r ->
                    completed.add(r.compositeId)
                    r.canonicalId?.takeIf { it.isNotBlank() }?.let { cid ->
                        completed.add(cid)
                        completed.add("canonical:$cid")
                    }
                }
            }
        }
        return completed
    }

    private val decodedDetailsCache = android.util.LruCache<String, Pair<Long, MediaDetails>>(256)

    suspend fun resolveEligibleCompletedTitleKeys(
        moviesDao: MoviesDao,
        limit: Int = 500,
        preloadedHistory: List<MovieWatchHistoryEntity>? = null
    ): Set<String> {
        val history = preloadedHistory
            ?: runCatching { moviesDao.getWatchHistorySnapshot(limit = limit) }.getOrDefault(emptyList())
        if (history.isEmpty()) return emptySet()

        // Only non-movie titles (TV series / anime / short drama) need cached season/episode metadata.
        val neededKeys = LinkedHashSet<String>()
        for (row in history) {
            if (row.isTrailer || row.isHiddenTitle) continue
            val kind = MediaKind.fromWire(row.kind)
            if (kind != MediaKind.MOVIE && row.compositeId.isNotBlank()) {
                neededKeys.add("details:${row.compositeId}")
            }
        }

        val detailsByKey = LinkedHashMap<String, MediaDetails>(neededKeys.size * 2)
        if (neededKeys.isNotEmpty()) {
            val detailEntries = runCatching {
                neededKeys.chunked(400).flatMap { chunk ->
                    moviesDao.getCacheEntriesByKeys(chunk)
                }
            }.getOrDefault(emptyList())

            for (entry in detailEntries) {
                val cached = synchronized(decodedDetailsCache) { decodedDetailsCache.get(entry.cacheKey) }
                val decoded = if (cached != null && cached.first == entry.updatedAt) {
                    cached.second
                } else {
                    MoviesCacheJsonCodec.decodeDetails(entry.payloadJson)?.also { fresh ->
                        synchronized(decodedDetailsCache) {
                            decodedDetailsCache.put(entry.cacheKey, entry.updatedAt to fresh)
                        }
                    }
                } ?: continue
                val sum = decoded.summary
                detailsByKey[sum.compositeId] = decoded
                detailsByKey[sum.stableMediaKey] = decoded
                sum.canonicalId?.takeIf { it.isNotBlank() }?.let { cid ->
                    detailsByKey[cid] = decoded
                    detailsByKey["canonical:$cid"] = decoded
                }
            }
        }
        return computeEligibleCompletedKeysFromEntities(history = history, detailsByKey = detailsByKey)
    }
}
