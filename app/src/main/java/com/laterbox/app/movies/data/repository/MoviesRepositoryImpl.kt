package com.laterbox.app.movies.data.repository

import android.util.Log
import com.laterbox.app.BuildConfig
import com.laterbox.app.media.data.db.dao.DownloadedAssetDao
import com.laterbox.app.movies.data.download.MoviesDownloadBridge
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.local.MoviesCacheJsonCodec
import com.laterbox.app.movies.data.local.dao.MoviesDao
import com.laterbox.app.movies.data.local.entity.HiddenTitleEntity
import com.laterbox.app.movies.data.local.entity.MediaCollectionCrossRef
import com.laterbox.app.movies.data.local.entity.MovieCacheEntryEntity
import com.laterbox.app.movies.data.local.entity.MovieRecentlyViewedEntity
import com.laterbox.app.movies.data.local.entity.MovieSearchHistoryEntity
import com.laterbox.app.movies.data.local.entity.MovieSeriesPreferencesEntity
import com.laterbox.app.movies.data.local.entity.MovieViewingReminderEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchlistEntity
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.MovieBoxApiException
import com.laterbox.app.movies.data.provider.MovieBoxFailureCategory
import com.laterbox.app.movies.data.provider.MovieBoxProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.resolver.MatchCandidate
import com.laterbox.app.movies.data.resolver.MediaMatcher
import com.laterbox.app.movies.data.resolver.MediaResolver
import com.laterbox.app.movies.domain.engine.MovieBoxPriorityDeduplicator
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.CollectionMediaItem
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.EpisodeProgressState
import com.laterbox.app.movies.domain.model.LibrarySearchSuggestion
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityState
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.movies.domain.model.PersonFilmography
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.ProviderLinkRecord
import com.laterbox.app.movies.domain.model.SearchSuggestion
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SeriesPreferences
import com.laterbox.app.movies.domain.model.SeriesProgressSummary
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.model.ViewingReminderItem
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.MovieDurationCoverageStats
import com.laterbox.app.movies.domain.repository.MoviesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import com.laterbox.app.movies.data.cache.StaleAge
import com.laterbox.app.movies.domain.repository.CachedDetailsSnapshot
import com.laterbox.app.movies.domain.repository.CachedHomeFeedSnapshot
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class MoviesRepositoryImpl(
    private val moviesDao: MoviesDao,
    private val internetArchiveProvider: InternetArchiveMoviesProvider,
    private val tvMazeProvider: TvMazeSeriesProvider,
    private val tmdbProvider: TmdbOptionalMoviesProvider,
    private val fixtureProvider: DevelopmentMoviesFixtureProvider = DevelopmentMoviesFixtureProvider(),
    private val movieBoxProvider: MovieBoxProvider? = null,
    private val useSampleFixturesOnlyProvider: suspend () -> Boolean = { false },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val mediaResolver: MediaResolver = MediaResolver(moviesDao, nowMs),
    private val downloadedAssetDao: DownloadedAssetDao? = null,
    private val localMediaUriResolver: ((String) -> String?)? = null,
    private val subtitleDownloadManager: com.laterbox.app.movies.data.download.SubtitleDownloadManager? = null,
    private val downloadPlaybackProgressDao: com.laterbox.app.media.data.db.dao.DownloadPlaybackProgressDao? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val isMovieBoxEnabled: () -> Boolean = { true },
    private val isInternetArchiveEnabled: () -> Boolean = { true },
    private val isTvMazeEnabled: () -> Boolean = { true },
    private val isTmdbEnabled: () -> Boolean = { true },
    private val onAnalyticsPerformance: ((metricName: String, durationMs: Int, screenId: String?) -> Unit)? = null,
    private val onAnalyticsError: ((category: String, screenId: String?) -> Unit)? = null,
    private val intelligenceSignalLogger: com.laterbox.app.intelligence.IntelligenceSignalLogger? = null,
    private val userUnderstandingRepository: com.laterbox.app.intelligence.UserUnderstandingRepository? = null,
    private val intelligenceDao: com.laterbox.app.data.local.dao.IntelligenceDao? = null,
) : MoviesRepository, com.laterbox.app.movies.domain.repository.WatchProgressTelemetryRepository {

    @Volatile
    var lastPrimaryFailureCategory: MovieBoxFailureCategory? = null
        private set

    @Volatile
    var lastPrimaryFailureDetail: String? = null
        private set

    private val _movieBoxAvailability = MutableStateFlow(MovieBoxAvailabilityState())
    override val movieBoxAvailability: StateFlow<MovieBoxAvailabilityState> = _movieBoxAvailability.asStateFlow()

    private suspend fun clearSyncTombstone(entityType: String, entityId: String) {
        val key = entityId.trim()
        if (key.isEmpty()) return
        intelligenceDao?.deleteSyncTombstone(entityType, key)
    }

    private suspend fun recordWatchlistRemovalTombstones(
        existingCompositeId: String,
        existingCanonicalId: String?,
        resolvedCompositeId: String,
        resolvedCanonicalId: String?
    ) {
        val dao = intelligenceDao ?: return
        val ts = nowMs()
        val entries = linkedMapOf<String, String?>()
        entries[existingCompositeId] = existingCanonicalId
        if (resolvedCompositeId != existingCompositeId) {
            entries[resolvedCompositeId] = resolvedCanonicalId ?: existingCanonicalId
        }
        val tombstones = entries.entries.mapNotNull { (cid, canon) ->
            val clean = cid.trim()
            if (clean.isEmpty()) null else com.laterbox.app.data.local.entity.SyncTombstoneEntity(
                entityType = "movie_watchlist",
                entityId = clean,
                deletedAtMs = ts,
                payloadJson = org.json.JSONObject().apply {
                    put("compositeId", clean)
                    put("canonicalId", canon ?: org.json.JSONObject.NULL)
                }.toString()
            )
        }
        if (tombstones.isNotEmpty()) dao.upsertSyncTombstones(tombstones)
    }

    private suspend fun recordWatchHistoryDeletionTombstones(historyKeys: List<String>) {
        val dao = intelligenceDao ?: return
        val ts = nowMs()
        val tombstones = historyKeys.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { key ->
                com.laterbox.app.data.local.entity.SyncTombstoneEntity(
                    entityType = "movie_watch_history",
                    entityId = key,
                    deletedAtMs = ts,
                    payloadJson = org.json.JSONObject().put("historyKey", key).toString()
                )
            }
            .toList()
        if (tombstones.isNotEmpty()) dao.upsertSyncTombstones(tombstones)
    }

    private fun activeMovieBox(): MovieBoxProvider? {
        val provider = movieBoxProvider ?: return null
        return if (isMovieBoxEnabled()) {
            provider
        } else {
            lastPrimaryFailureCategory = MovieBoxFailureCategory.REMOTE_DISABLED
            lastPrimaryFailureDetail = "provider_moviebox_enabled=false"
            null
        }
    }

    private fun clearPrimaryFailure() {
        lastPrimaryFailureCategory = null
        lastPrimaryFailureDetail = null
    }

    private fun markMovieBoxAvailable() {
        clearPrimaryFailure()
        _movieBoxAvailability.value = MovieBoxAvailabilityState(
            status = MovieBoxAvailabilityStatus.AVAILABLE,
            message = null,
            failureCategoryTag = null,
            isRetryable = true,
            updatedAtMs = nowMs()
        )
    }

    private fun classifyPrimaryFailure(error: Throwable?): MovieBoxFailureCategory {
        val apiErr = error as? MovieBoxApiException
        if (apiErr != null) return apiErr.failureCategory
        return when (error) {
            is java.net.SocketTimeoutException -> MovieBoxFailureCategory.TIMEOUT
            is java.io.IOException -> MovieBoxFailureCategory.NETWORK_ERROR
            else -> MovieBoxFailureCategory.UNKNOWN
        }
    }

    private fun recordPrimaryFallback(
        operation: String,
        error: Throwable?,
        screenId: String = "movies",
    ) {
        val category = classifyPrimaryFailure(error)
        val detail = (error as? MovieBoxApiException)?.diagnosticReason
            ?: error?.message?.take(200)
            ?: category.name
        lastPrimaryFailureCategory = category
        lastPrimaryFailureDetail = "$operation:$detail"
        runCatching {
            Log.w(
                "MoviesRepositoryImpl",
                "Primary catalogue failure [$operation] category=$category detail=$detail"
            )
        }
        val analyticsCategory = when (category) {
            MovieBoxFailureCategory.NOT_FOUND -> "metadata_fetch_error"
            MovieBoxFailureCategory.TIMEOUT,
            MovieBoxFailureCategory.NETWORK_ERROR -> "network_timeout"
            MovieBoxFailureCategory.UPGRADE_REQUIRED -> "unsupported_version_blocked"
            MovieBoxFailureCategory.PARSE_ERROR -> "metadata_fetch_error"
            MovieBoxFailureCategory.REMOTE_DISABLED,
            MovieBoxFailureCategory.LOCAL_AUTH_UNAVAILABLE,
            MovieBoxFailureCategory.BACKEND_AUTH_REJECTED,
            MovieBoxFailureCategory.RATE_LIMITED,
            MovieBoxFailureCategory.UPSTREAM_BOOTSTRAP_FAILED,
            MovieBoxFailureCategory.UPSTREAM_REQUEST_FAILED,
            MovieBoxFailureCategory.UNKNOWN -> "api_http_error"
        }
        onAnalyticsError?.invoke(analyticsCategory, screenId)
        if (category != MovieBoxFailureCategory.NOT_FOUND) {
            _movieBoxAvailability.value = MovieBoxAvailabilityState(
                status = MovieBoxAvailabilityStatus.UNAVAILABLE,
                message = buildPrimaryUnavailableMessage(error),
                failureCategoryTag = category.analyticsTag,
                isRetryable = category != MovieBoxFailureCategory.UPGRADE_REQUIRED,
                updatedAtMs = nowMs()
            )
        }
    }

    override suspend fun checkMovieBoxAvailability(): MovieBoxAvailabilityState = withContext(ioDispatcher) {
        if (isDebugSampleFixturesEnabled()) {
            markMovieBoxAvailable()
            return@withContext _movieBoxAvailability.value
        }
        _movieBoxAvailability.update { current ->
            current.copy(
                status = MovieBoxAvailabilityStatus.CHECKING,
                updatedAtMs = nowMs()
            )
        }
        val mb = activeMovieBox()
        if (mb == null) {
            val disabledErr = MovieBoxApiException(
                httpCode = null,
                message = "Catalogue service is currently unavailable. Downloaded titles remain playable offline.",
                failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                diagnosticReason = "provider_moviebox_enabled=false"
            )
            recordPrimaryFallback("availability_check", disabledErr, screenId = "movies")
            return@withContext _movieBoxAvailability.value
        }
        val currentMs = nowMs()
        val mbCacheKey = buildMovieBoxHomeCacheKey(mb.activeBaseUrl())
        val mbResult = mb.getHomeFeed()
        mbResult.fold(
            onSuccess = { feed ->
                markMovieBoxAvailable()
                val enrichedFeed = registerFeedCanonical(feed)
                val encodedJson = withContext(defaultDispatcher) {
                    MoviesCacheJsonCodec.encodeHomeFeed(enrichedFeed)
                }
                moviesDao.upsertCacheEntry(
                    MovieCacheEntryEntity(
                        cacheKey = mbCacheKey,
                        providerId = MovieBoxProvider.PROVIDER_ID,
                        payloadJson = encodedJson,
                        updatedAt = currentMs,
                        expiresAt = currentMs + CACHE_TTL_MS
                    )
                )
                memoryHomeFeedCache = MemoryHomeFeedEntry(
                    cacheKey = mbCacheKey,
                    updatedAtMs = currentMs,
                    isOfflineCached = false,
                    feed = enrichedFeed
                )
            },
            onFailure = { error ->
                recordPrimaryFallback("availability_check", error, screenId = "movies")
            }
        )
        _movieBoxAvailability.value
    }

    @Volatile
    private var hasBackfilledCanonicalState: Boolean = false

    private data class CachedDurationEntry(
        val minutes: Int?,
        val recordedAtMs: Long
    )

    private data class CachedDetailsEntry(
        val details: MediaDetails,
        val updatedAtMs: Long,
        val expiresAtMs: Long
    )

    private data class MemoryHomeFeedEntry(
        val cacheKey: String,
        val updatedAtMs: Long,
        val isOfflineCached: Boolean,
        val feed: MoviesHomeFeed,
        val expiresAtMs: Long = 0L
    )

    private data class CachedCatalogueEntry(
        val page: CataloguePage,
        val expiresAtMs: Long
    )

    @Volatile
    private var memoryHomeFeedCache: MemoryHomeFeedEntry? = null
    private val registeredCanonicalCache = ConcurrentHashMap<String, String>()
    private val summaryMemoryCache = ConcurrentHashMap<String, MovieTitleSummary>()
    private val detailsMemoryCache = android.util.LruCache<String, CachedDetailsEntry>(48)
    private val catalogueMemoryCache = ConcurrentHashMap<String, CachedCatalogueEntry>()
    private val searchMemoryCache = android.util.LruCache<String, Pair<Long, CataloguePage>>(32)
    private val suggestMemoryCache = android.util.LruCache<String, Pair<Long, List<SearchSuggestion>>>(48)
    private val durationLookupCache = ConcurrentHashMap<String, CachedDurationEntry>()
    private val inFlightDurationLookups = ConcurrentHashMap<String, CompletableDeferred<Int?>>()
    private val tvMazeShowIdByMovieBoxSeries = ConcurrentHashMap<String, String>()
    private val tvMazeShowLookupCooldown = ConcurrentHashMap<String, Long>()
    private val tvMazeStillCooldownBySeason = ConcurrentHashMap<String, Long>()
    private val movieBoxEpisodeEnrichCooldownBySeason = ConcurrentHashMap<String, Long>()
    private val totalMoviesObservedCount = AtomicInteger(0)
    private val initialDurationMoviesCount = AtomicInteger(0)
    private val enrichedMoviesCount = AtomicInteger(0)
    private val failedEnrichmentsCount = AtomicInteger(0)
    private val observedCoverageKeys = ConcurrentHashMap.newKeySet<String>()

    private fun cacheSummaries(items: List<MovieTitleSummary>) {
        val ts = nowMs()
        for (item in items) {
            if (item.providerId.isNotBlank() && item.id.isNotBlank()) {
                val existing = summaryMemoryCache[item.compositeId]
                val bestDuration = item.durationMinutes?.takeIf { it in 1..600 }
                    ?: existing?.durationMinutes?.takeIf { it in 1..600 }
                    ?: durationLookupCache[item.compositeId]?.minutes?.takeIf { it in 1..600 }
                val mergedItem = if (item.kind == MediaKind.MOVIE && bestDuration != item.durationMinutes) {
                    item.copy(durationMinutes = bestDuration)
                } else {
                    item
                }
                summaryMemoryCache[item.compositeId] = mergedItem
                if (item.kind == MediaKind.MOVIE && observedCoverageKeys.add(item.compositeId)) {
                    totalMoviesObservedCount.incrementAndGet()
                    if (bestDuration != null) {
                        initialDurationMoviesCount.incrementAndGet()
                    }
                }
                if (item.kind == MediaKind.MOVIE && bestDuration != null) {
                    durationLookupCache[item.compositeId] = CachedDurationEntry(bestDuration, ts)
                }
                item.canonicalId?.takeIf { it.isNotBlank() }?.let { cid ->
                    summaryMemoryCache["canonical:$cid"] = mergedItem
                    registeredCanonicalCache[item.compositeId] = cid
                }
            }
        }
    }

    override fun getCachedSummary(providerId: String, titleId: String): MovieTitleSummary? {
        if (providerId == MediaResolver.CANONICAL_PROVIDER_ID) {
            return summaryMemoryCache["canonical:$titleId"]
        }
        return summaryMemoryCache["$providerId:$titleId"]
    }

    override fun getDurationCoverageStats(): MovieDurationCoverageStats = MovieDurationCoverageStats(
        totalMoviesObserved = totalMoviesObservedCount.get(),
        moviesWithInitialDuration = initialDurationMoviesCount.get(),
        enrichedMovies = enrichedMoviesCount.get(),
        failedEnrichments = failedEnrichmentsCount.get()
    )

    override suspend fun enrichMissingMovieDurations(
        items: List<MovieTitleSummary>,
        maxItems: Int
    ): Map<String, Int> = withContext(ioDispatcher) {
        val cap = maxItems.coerceIn(1, 20)
        val movieCandidates = items
            .asSequence()
            .filter { it.kind == MediaKind.MOVIE && it.id.isNotBlank() && it.providerId.isNotBlank() }
            .distinctBy { it.compositeId }
            .toList()
        if (movieCandidates.isEmpty()) return@withContext emptyMap()

        val ts = nowMs()
        val resolved = linkedMapOf<String, Int>()
        val toLookup = mutableListOf<MovieTitleSummary>()
        val awaitedInFlight = mutableListOf<Pair<MovieTitleSummary, CompletableDeferred<Int?>>>()

        for (item in movieCandidates) {
            val currentDuration = item.durationMinutes?.takeIf { it in 1..600 }
                ?: summaryMemoryCache[item.compositeId]?.durationMinutes?.takeIf { it in 1..600 }
            if (currentDuration != null) {
                resolved[item.compositeId] = currentDuration
                continue
            }

            val cachedLookup = durationLookupCache[item.compositeId]
            if (cachedLookup != null) {
                val age = ts - cachedLookup.recordedAtMs
                if (cachedLookup.minutes != null && age < CACHE_TTL_MS) {
                    resolved[item.compositeId] = cachedLookup.minutes
                    applyEnrichedDurationToCache(item, cachedLookup.minutes)
                    continue
                }
                if (cachedLookup.minutes == null && age < DURATION_MISS_COOLDOWN_MS) {
                    continue
                }
            }

            if (toLookup.size + awaitedInFlight.size >= cap) continue

            val existingFlight = inFlightDurationLookups[item.compositeId]
            if (existingFlight != null) {
                awaitedInFlight.add(item to existingFlight)
            } else {
                val created = CompletableDeferred<Int?>()
                val racer = inFlightDurationLookups.putIfAbsent(item.compositeId, created)
                if (racer != null) {
                    awaitedInFlight.add(item to racer)
                } else {
                    toLookup.add(item)
                }
            }
        }

        if (toLookup.isNotEmpty()) {
            val newlyResolved = linkedMapOf<String, Int>()
            try {
                // 1. Batch resolve via Laterbox backend when MovieBox items exist
                val mb = activeMovieBox()
                val mbCandidates = toLookup.filter { it.providerId == MovieBoxProvider.PROVIDER_ID }
                if (mb != null && mbCandidates.isNotEmpty()) {
                    val batchMap = mb.fetchMovieRuntimesBatch(mbCandidates).getOrNull().orEmpty()
                    mbCandidates.forEach { cand ->
                        val mins = batchMap[cand.id]?.takeIf { it in 1..600 }
                        if (mins != null) {
                            newlyResolved[cand.compositeId] = mins
                        }
                    }
                }

                // 2. Fallback to strict TMDB runtime lookup for remaining unresolved movies
                for (cand in toLookup) {
                    if (cand.compositeId in newlyResolved) continue
                    val fallbackMins: Int? = if (isTmdbEnabled()) {
                        runCatching {
                            tmdbProvider.findMovieRuntimeMinutes(
                                imdbId = cand.imdbId,
                                title = cand.title,
                                releaseYear = cand.releaseYear
                            )
                        }.getOrNull()
                    } else null
                    if (fallbackMins != null) {
                        newlyResolved[cand.compositeId] = fallbackMins
                    }
                }
            } finally {
                val doneTs = nowMs()
                for (cand in toLookup) {
                    val found = newlyResolved[cand.compositeId]
                    if (found != null) {
                        durationLookupCache[cand.compositeId] = CachedDurationEntry(found, doneTs)
                        applyEnrichedDurationToCache(cand, found)
                        enrichedMoviesCount.incrementAndGet()
                        resolved[cand.compositeId] = found
                    } else {
                        durationLookupCache[cand.compositeId] = CachedDurationEntry(null, doneTs)
                        failedEnrichmentsCount.incrementAndGet()
                    }
                    inFlightDurationLookups.remove(cand.compositeId)?.complete(found)
                }
            }
        }

        for ((item, deferred) in awaitedInFlight) {
            val found = runCatching { deferred.await() }.getOrNull()
            if (found != null && found in 1..600) {
                resolved[item.compositeId] = found
            }
        }

        resolved
    }

    private suspend fun applyEnrichedDurationToCache(item: MovieTitleSummary, minutes: Int) {
        if (item.kind != MediaKind.MOVIE || minutes !in 1..600) return
        val existing = summaryMemoryCache[item.compositeId] ?: item
        val updated = existing.copy(durationMinutes = minutes)
        summaryMemoryCache[item.compositeId] = updated
        updated.canonicalId?.takeIf { it.isNotBlank() }?.let { cid ->
            summaryMemoryCache["canonical:$cid"] = updated
        }

        val detailKey = "details:${item.providerId}:${item.id}"
        detailsMemoryCache.remove(detailKey)
        val cachedEntry = moviesDao.getCacheEntry(detailKey) ?: return
        val decoded = withContext(defaultDispatcher) {
            MoviesCacheJsonCodec.decodeDetails(cachedEntry.payloadJson)
        } ?: return
        if (decoded.summary.kind == MediaKind.MOVIE &&
            (decoded.summary.durationMinutes == null || decoded.summary.durationMinutes <= 0)
        ) {
            val encoded = withContext(defaultDispatcher) {
                MoviesCacheJsonCodec.encodeDetails(decoded.copy(summary = decoded.summary.copy(durationMinutes = minutes)))
            }
            moviesDao.upsertCacheEntry(
                cachedEntry.copy(payloadJson = encoded, updatedAt = nowMs())
            )
        }
    }

    private suspend fun isDebugSampleFixturesEnabled(): Boolean =
        BuildConfig.DEBUG && useSampleFixturesOnlyProvider()

    override suspend fun getCachedHomeFeedWithinStaleCeiling(): CachedHomeFeedSnapshot? = withContext(ioDispatcher) {
        if (isDebugSampleFixturesEnabled()) return@withContext null
        if (_movieBoxAvailability.value.status == MovieBoxAvailabilityStatus.UNAVAILABLE) return@withContext null
        val currentMs = nowMs()
        val mb = activeMovieBox() ?: return@withContext null
        val key = buildMovieBoxHomeCacheKey(mb.activeBaseUrl())
        val entry = moviesDao.getCacheEntry(key) ?: return@withContext null
        if ((currentMs - entry.updatedAt) > StaleAge.HOME_MS) return@withContext null
        val memHit = memoryHomeFeedCache?.takeIf {
            it.cacheKey == key && it.updatedAtMs == entry.updatedAt && !it.isOfflineCached
        }?.feed
        val decoded = memHit ?: withContext(defaultDispatcher) {
            MoviesCacheJsonCodec.decodeHomeFeed(entry.payloadJson, isOfflineCached = false)
        }?.also { freshDecoded ->
            memoryHomeFeedCache = MemoryHomeFeedEntry(
                cacheKey = key,
                updatedAtMs = entry.updatedAt,
                isOfflineCached = false,
                feed = freshDecoded
            )
        } ?: return@withContext null
        cacheSummaries(decoded.featuredBanners)
        decoded.sections.forEach { cacheSummaries(it.items) }
        CachedHomeFeedSnapshot(
            feed = decoded,
            isStale = entry.expiresAt <= currentMs
        )
    }

    override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> = withContext(ioDispatcher) {
        if (isDebugSampleFixturesEnabled()) {
            return@withContext fixtureProvider.getHomeFeed().onSuccess {
                markMovieBoxAvailable()
            }
        }

        if (!hasBackfilledCanonicalState) {
            mediaResolver.backfillWatchlistAndHistoryIfNeeded()
            hasBackfilledCanonicalState = true
        }

        val currentMs = nowMs()
        val mb = activeMovieBox()
        if (mb == null) {
            val disabledErr = MovieBoxApiException(
                httpCode = null,
                message = "Catalogue service is currently unavailable. Downloaded titles remain playable offline.",
                failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                diagnosticReason = "home:provider_moviebox_enabled=false"
            )
            recordPrimaryFallback("home", disabledErr, screenId = "movies")
            runCatching {
                Log.i("MoviesRepositoryImpl", "Primary catalogue unavailable or disabled by remote configuration")
            }
            return@withContext Result.failure(disabledErr)
        }

        val mbCacheKey = buildMovieBoxHomeCacheKey(mb.activeBaseUrl())
        if (!forceRefresh && _movieBoxAvailability.value.status != MovieBoxAvailabilityStatus.UNAVAILABLE) {
            val fastMemHit = memoryHomeFeedCache?.takeIf {
                it.cacheKey == mbCacheKey && !it.isOfflineCached && it.expiresAtMs > currentMs
            }?.feed
            if (fastMemHit != null) {
                markMovieBoxAvailable()
                return@withContext Result.success(fastMemHit)
            }
        }

        val mbCachedEntry = moviesDao.getCacheEntry(mbCacheKey)

        if (!forceRefresh &&
            _movieBoxAvailability.value.status != MovieBoxAvailabilityStatus.UNAVAILABLE &&
            mbCachedEntry != null &&
            mbCachedEntry.expiresAt > currentMs
        ) {
            val memHit = memoryHomeFeedCache?.takeIf {
                it.cacheKey == mbCacheKey && it.updatedAtMs == mbCachedEntry.updatedAt && !it.isOfflineCached
            }?.feed
            val decoded = memHit ?: withContext(defaultDispatcher) {
                MoviesCacheJsonCodec.decodeHomeFeed(mbCachedEntry.payloadJson, isOfflineCached = false)
            }
            if (decoded != null) {
                val registered = registerFeedCanonical(decoded)
                memoryHomeFeedCache = MemoryHomeFeedEntry(
                    cacheKey = mbCacheKey,
                    updatedAtMs = mbCachedEntry.updatedAt,
                    isOfflineCached = false,
                    feed = registered,
                    expiresAtMs = mbCachedEntry.expiresAt
                )
                markMovieBoxAvailable()
                return@withContext Result.success(registered)
            }
        }

        val fetchStartedMs = nowMs()
        val mbResult = mb.getHomeFeed()
        if (mbResult.isSuccess) {
            onAnalyticsPerformance?.invoke(
                "catalogue_load_ms",
                (nowMs() - fetchStartedMs).coerceIn(0L, 600_000L).toInt(),
                "movies",
            )
            val enrichedFeed = registerFeedCanonical(mbResult.getOrThrow())
            val encodedJson = withContext(defaultDispatcher) {
                MoviesCacheJsonCodec.encodeHomeFeed(enrichedFeed)
            }
            val expiresAt = currentMs + CACHE_TTL_MS
            moviesDao.upsertCacheEntry(
                MovieCacheEntryEntity(
                    cacheKey = mbCacheKey,
                    providerId = MovieBoxProvider.PROVIDER_ID,
                    payloadJson = encodedJson,
                    updatedAt = currentMs,
                    expiresAt = expiresAt
                )
            )
            memoryHomeFeedCache = MemoryHomeFeedEntry(
                cacheKey = mbCacheKey,
                updatedAtMs = currentMs,
                isOfflineCached = false,
                feed = enrichedFeed,
                expiresAtMs = expiresAt
            )
            moviesDao.pruneExpiredCache(currentMs - STALE_RETENTION_MS)
            markMovieBoxAvailable()
            return@withContext Result.success(enrichedFeed)
        }

        val failure = mbResult.exceptionOrNull()
            ?: IllegalStateException("Unable to load Movies & TV catalogue")
        recordPrimaryFallback("home", failure, screenId = "movies")
        Result.failure(failure)
    }

    override suspend fun getCatalogue(
        kind: MediaKind?,
        page: Int,
        pageSize: Int,
        genre: String?,
        sort: CatalogueSort,
        country: String?,
        year: String?
    ): Result<CataloguePage> = withContext(ioDispatcher) {
        val reportFailureToGlobalAvailability =
            kotlin.coroutines.coroutineContext[com.laterbox.app.movies.domain.repository.SuppressGlobalOutageReporting.Key] == null
        if (isDebugSampleFixturesEnabled()) {
            return@withContext when (kind) {
                MediaKind.MOVIE, MediaKind.TV_SERIES, MediaKind.SHORT_DRAMA ->
                    fixtureProvider.getCatalogue(kind, page, pageSize, genre, sort, country, year)
                null -> {
                    val m = async { fixtureProvider.getCatalogue(MediaKind.MOVIE, page, pageSize, genre, sort, country, year) }.await()
                    val t = async { fixtureProvider.getCatalogue(MediaKind.TV_SERIES, page, pageSize, genre, sort, country, year) }.await()
                    val combined = interleaveLists(
                        listOf(m.getOrNull()?.items.orEmpty(), t.getOrNull()?.items.orEmpty())
                    ).distinctBy { it.compositeId }
                    Result.success(
                        CataloguePage(
                            items = combined,
                            page = page,
                            pageSize = pageSize,
                            totalCount = combined.size,
                            hasMore = false
                        )
                    )
                }
            }
        }

        val effectiveGenre = genre?.takeUnless { it.equals("All", ignoreCase = true) }
        val effectiveCountry = country?.takeUnless { it.equals("All", ignoreCase = true) }
        val effectiveYear = year?.takeUnless { it.equals("All", ignoreCase = true) }

        val mb = activeMovieBox()
        if (mb == null) {
            val disabledErr = MovieBoxApiException(
                httpCode = null,
                message = "Catalogue service is currently unavailable. Downloaded titles remain playable offline.",
                failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                diagnosticReason = "catalogue:provider_moviebox_enabled=false"
            )
            if (reportFailureToGlobalAvailability) {
                recordPrimaryFallback("catalogue:${kind?.name?.lowercase(Locale.US) ?: "all"}", disabledErr, screenId = "catalogue")
            }
            return@withContext Result.failure(disabledErr)
        }

        val catalogueCacheKey = buildString {
            append(mb.activeBaseUrl()).append('|')
            append(kind?.wireValue ?: "all").append('|')
            append(page).append('|').append(pageSize).append('|')
            append(effectiveGenre.orEmpty()).append('|')
            append(sort.name).append('|')
            append(effectiveCountry.orEmpty()).append('|')
            append(effectiveYear.orEmpty())
        }
        if (_movieBoxAvailability.value.status != MovieBoxAvailabilityStatus.UNAVAILABLE) {
            val nowMs = nowMs()
            catalogueMemoryCache[catalogueCacheKey]?.let { entry ->
                if (entry.expiresAtMs > nowMs) {
                    return@withContext Result.success(entry.page)
                }
            }
        }

        if (kind == MediaKind.SHORT_DRAMA &&
            _movieBoxAvailability.value.status != MovieBoxAvailabilityStatus.UNAVAILABLE
        ) {
            // Prefer fresh/cached home feed Short Drama rails before forcing a fresh /home network call.
            val mbCacheKey = buildMovieBoxHomeCacheKey(mb.activeBaseUrl())
            val cachedEntry = moviesDao.getCacheEntry(mbCacheKey)
            val cachedFeed = cachedEntry?.let { entry ->
                withContext(defaultDispatcher) {
                    MoviesCacheJsonCodec.decodeHomeFeed(entry.payloadJson, isOfflineCached = false)
                }
            }
            val fromCachedHome = cachedFeed?.let { feed ->
                extractShortDramaCataloguePage(
                    feed = feed,
                    page = page,
                    pageSize = pageSize,
                    genre = effectiveGenre,
                    sort = sort,
                    country = effectiveCountry,
                    year = effectiveYear
                )
            }
            if (fromCachedHome != null && fromCachedHome.items.isNotEmpty()) {
                return@withContext Result.success(
                    fromCachedHome.copy(items = registerSummariesCanonical(fromCachedHome.items))
                )
            }
        }
        val mbResult = when (kind) {
            MediaKind.MOVIE, MediaKind.TV_SERIES, MediaKind.SHORT_DRAMA ->
                mb.getCatalogue(kind, page, pageSize, effectiveGenre, sort, effectiveCountry, effectiveYear)
            null -> {
                val halfSize = (pageSize / 2).coerceAtLeast(10)
                val moviesDef = async {
                    mb.getCatalogue(MediaKind.MOVIE, page, halfSize, effectiveGenre, sort, effectiveCountry, effectiveYear)
                }
                val seriesDef = async {
                    mb.getCatalogue(MediaKind.TV_SERIES, page, halfSize, effectiveGenre, sort, effectiveCountry, effectiveYear)
                }
                val moviesRes = moviesDef.await()
                val seriesRes = seriesDef.await()
                val pages = listOfNotNull(moviesRes.getOrNull(), seriesRes.getOrNull())
                if (pages.isEmpty()) {
                    val err = moviesRes.exceptionOrNull()
                        ?: seriesRes.exceptionOrNull()
                        ?: IllegalStateException("Catalogue request failed.")
                    Result.failure(err)
                } else {
                    val combined = MovieBoxPriorityDeduplicator.deduplicateSummariesPreferringMovieBox(
                        interleaveLists(pages.map { it.items })
                    )
                    Result.success(
                        CataloguePage(
                            items = combined,
                            page = page,
                            pageSize = pageSize,
                            totalCount = pages.sumOf { it.totalCount ?: it.items.size },
                            hasMore = pages.any { it.hasMore }
                        )
                    )
                }
            }
        }
        if (mbResult.isSuccess) {
            markMovieBoxAvailable()
            val pageData = mbResult.getOrThrow()
            val dedupedItems = MovieBoxPriorityDeduplicator.deduplicateSummariesPreferringMovieBox(
                registerSummariesCanonical(pageData.items)
            )
            val finalPage = pageData.copy(items = dedupedItems, primaryCount = dedupedItems.size)
            if (dedupedItems.isNotEmpty()) {
                cacheSummaries(dedupedItems)
                if (catalogueMemoryCache.size >= 48) {
                    catalogueMemoryCache.clear()
                }
                catalogueMemoryCache[catalogueCacheKey] = CachedCatalogueEntry(
                    page = finalPage,
                    expiresAtMs = nowMs() + 120_000L
                )
            }
            return@withContext Result.success(finalPage)
        }
        val mbFailure = mbResult.exceptionOrNull()
            ?: IllegalStateException("Catalogue request failed")
        if (reportFailureToGlobalAvailability) {
            recordPrimaryFallback("catalogue:${kind?.name?.lowercase(Locale.US) ?: "all"}", mbFailure, screenId = "catalogue")
        }
        Result.failure(mbFailure)
    }

    private fun extractShortDramaCataloguePage(
        feed: MoviesHomeFeed,
        page: Int,
        pageSize: Int,
        genre: String?,
        sort: CatalogueSort,
        country: String?,
        year: String?
    ): CataloguePage {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 50)
        val cleanYear = year?.trim()?.takeIf { Regex("^\\d{4}$").matches(it) }
        val filtered = MovieBoxPriorityDeduplicator.deduplicateSummariesPreferringMovieBox(
            (feed.sections.flatMap { it.items } + feed.featuredBanners)
                .filter { it.kind == MediaKind.SHORT_DRAMA || it.subjectType == 7 }
        )
            .filter { item ->
                (genre == null || item.genres.any { g -> g.equals(genre, ignoreCase = true) }) &&
                    (country == null || item.country.equals(country, ignoreCase = true)) &&
                    (cleanYear == null || item.releaseYear?.toString() == cleanYear)
            }
        val sorted = when (sort) {
            CatalogueSort.POPULAR -> filtered
            CatalogueSort.TOP_RATED -> filtered.sortedByDescending { it.rating ?: 0.0 }
            CatalogueSort.NEWEST -> filtered.sortedByDescending { it.releaseDate ?: it.releaseYear?.toString().orEmpty() }
        }
        val fromIndex = (safePage - 1) * safePageSize
        val pageItems = if (fromIndex < sorted.size) {
            sorted.subList(fromIndex, minOf(fromIndex + safePageSize, sorted.size))
        } else {
            emptyList()
        }
        return CataloguePage(
            items = pageItems,
            page = safePage,
            pageSize = safePageSize,
            totalCount = sorted.size,
            hasMore = fromIndex + pageItems.size < sorted.size
        )
    }

    override suspend fun getGenres(): Result<List<String>> = withContext(ioDispatcher) {
        if (isDebugSampleFixturesEnabled()) {
            return@withContext fixtureProvider.getGenres().onSuccess { markMovieBoxAvailable() }
        }
        val mb = activeMovieBox()
        if (mb == null) {
            val disabledErr = MovieBoxApiException(
                httpCode = null,
                message = "Catalogue service is currently unavailable.",
                failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                diagnosticReason = "genres:provider_moviebox_enabled=false"
            )
            recordPrimaryFallback("genres", disabledErr, screenId = "catalogue")
            return@withContext Result.failure(disabledErr)
        }
        val mbResult = mb.getGenres()
        if (mbResult.isSuccess) {
            markMovieBoxAvailable()
            return@withContext mbResult
        }
        val err = mbResult.exceptionOrNull() ?: IllegalStateException("Genres unavailable")
        recordPrimaryFallback("genres", err, screenId = "catalogue")
        Result.failure(err)
    }

    override suspend fun search(
        query: String,
        kind: MediaKind?,
        page: Int,
        pageSize: Int
    ): Result<CataloguePage> = withContext(ioDispatcher) {
        val clean = query.trim()
        if (clean.isBlank()) {
            return@withContext Result.success(CataloguePage(emptyList(), page, pageSize, 0, false, 0))
        }
        if (isDebugSampleFixturesEnabled()) {
            return@withContext fixtureProvider.search(clean, kind, page, pageSize).onSuccess {
                markMovieBoxAvailable()
            }
        }
        val searchKey = "$clean:${kind?.wireValue ?: "all"}:$page:$pageSize"
        if (_movieBoxAvailability.value.status != MovieBoxAvailabilityStatus.UNAVAILABLE) {
            searchMemoryCache.get(searchKey)?.let { (recordedAt, cachedPage) ->
                if ((nowMs() - recordedAt) < StaleAge.SEARCH_MS) {
                    return@withContext Result.success(cachedPage)
                }
            }
        }

        val mb = activeMovieBox()
        if (mb == null) {
            val disabledErr = MovieBoxApiException(
                httpCode = null,
                message = "Catalogue service is currently unavailable. Downloaded titles remain playable offline.",
                failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                diagnosticReason = "search:provider_moviebox_enabled=false"
            )
            recordPrimaryFallback("search", disabledErr, screenId = "search")
            return@withContext Result.failure(disabledErr)
        }

        val mbResult = mb.search(clean, kind, page, pageSize)
        if (mbResult.isSuccess) {
            markMovieBoxAvailable()
            val mbPage = mbResult.getOrThrow()
            val registered = MovieBoxPriorityDeduplicator.deduplicateSummariesPreferringMovieBox(
                registerSummariesCanonical(mbPage.items)
            )
            val finalSearchPage = CataloguePage(
                items = registered,
                page = mbPage.page,
                pageSize = mbPage.pageSize,
                totalCount = mbPage.totalCount ?: registered.size,
                hasMore = mbPage.hasMore,
                primaryCount = registered.size
            )
            if (finalSearchPage.items.isNotEmpty()) {
                searchMemoryCache.put(searchKey, nowMs() to finalSearchPage)
            }
            return@withContext Result.success(finalSearchPage)
        }

        val err = mbResult.exceptionOrNull() ?: IllegalStateException("Search failed")
        recordPrimaryFallback("search", err, screenId = "search")
        Result.failure(err)
    }

    override suspend fun getSuggestions(query: String, limit: Int): Result<List<SearchSuggestion>> = withContext(ioDispatcher) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext Result.success(emptyList())
        if (isDebugSampleFixturesEnabled()) {
            return@withContext fixtureProvider.getSuggestions(clean, limit).onSuccess {
                markMovieBoxAvailable()
            }
        }
        val suggestKey = "$clean:$limit"
        if (_movieBoxAvailability.value.status != MovieBoxAvailabilityStatus.UNAVAILABLE) {
            suggestMemoryCache.get(suggestKey)?.let { (recordedAt, cachedList) ->
                if ((nowMs() - recordedAt) < StaleAge.SUGGEST_MS) {
                    return@withContext Result.success(cachedList)
                }
            }
        }

        val mb = activeMovieBox()
        if (mb == null) {
            val disabledErr = MovieBoxApiException(
                httpCode = null,
                message = "Catalogue service is currently unavailable.",
                failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                diagnosticReason = "suggest:provider_moviebox_enabled=false"
            )
            recordPrimaryFallback("suggest", disabledErr, screenId = "search")
            return@withContext Result.failure(disabledErr)
        }

        val mbResult = mb.getSuggestions(clean, limit)
        if (mbResult.isSuccess) {
            markMovieBoxAvailable()
            return@withContext mbResult.map { rawList ->
                MovieBoxPriorityDeduplicator.deduplicateSuggestionsPreferringMovieBox(rawList)
                    .take(limit)
                    .also { deduped ->
                        if (deduped.isNotEmpty()) {
                            suggestMemoryCache.put(suggestKey, nowMs() to deduped)
                        }
                    }
            }
        }

        val err = mbResult.exceptionOrNull() ?: IllegalStateException("Suggestions unavailable")
        recordPrimaryFallback("suggest", err, screenId = "search")
        Result.failure(err)
    }

    override suspend fun searchLibrarySuggestions(
        query: String,
        limit: Int
    ): List<LibrarySearchSuggestion> = withContext(ioDispatcher) {
        if (limit <= 0) return@withContext emptyList()
        val clean = query.trim()
        val normalizedQuery = clean.lowercase(Locale.US)

        val hiddenEntities = moviesDao.getHiddenTitlesSnapshot(200)
        val hiddenKeys = buildSet {
            hiddenEntities.forEach { hidden ->
                add(hidden.mediaKey)
                add(hidden.compositeId)
                add("${hidden.providerId}:${hidden.titleId}")
                hidden.canonicalId?.let(::add)
            }
        }

        val offlineIndex = com.laterbox.app.movies.domain.model.OfflineAvailabilityIndex.from(
            observeOfflineAvailability().firstOrNull().orEmpty()
        )

        data class Candidate(
            val summary: MovieTitleSummary,
            val sourceLabel: String,
            val timestamp: Long,
            val priority: Int
        )

        val candidates = mutableListOf<Candidate>()

        moviesDao.getWatchHistorySnapshot(50)
            .filter { !it.isTrailer && !it.isHiddenTitle }
            .forEach { entry ->
                val isContinueWatching = !entry.isCompleted && !entry.hiddenFromContinueWatching && entry.positionMs > 0L
                val cached = getCachedSummary(entry.providerId, entry.titleId)
                val summary = MovieTitleSummary(
                    id = entry.titleId,
                    providerId = entry.providerId,
                    kind = MediaKind.fromWire(entry.kind),
                    title = entry.title,
                    releaseYear = cached?.releaseYear,
                    rating = cached?.rating,
                    posterUrl = entry.posterUrl ?: cached?.posterUrl,
                    backdropUrl = entry.backdropUrl ?: cached?.backdropUrl,
                    genres = cached?.genres.orEmpty(),
                    sourceBadge = cached?.sourceBadge ?: when (entry.providerId) {
                        MovieBoxProvider.PROVIDER_ID -> DataSourceBadge.LIVE_MOVIEBOX
                        InternetArchiveMoviesProvider.PROVIDER_ID -> DataSourceBadge.LIVE_INTERNET_ARCHIVE
                        TvMazeSeriesProvider.PROVIDER_ID -> DataSourceBadge.LIVE_TVMAZE
                        TmdbOptionalMoviesProvider.PROVIDER_ID -> DataSourceBadge.LIVE_TMDB
                        DevelopmentMoviesFixtureProvider.PROVIDER_ID -> DataSourceBadge.SAMPLE_FIXTURE
                        else -> DataSourceBadge.LIVE_MOVIEBOX
                    },
                    isPlayableHint = true,
                    canonicalId = entry.canonicalId
                )
                candidates.add(
                    Candidate(
                        summary = summary,
                        sourceLabel = if (isContinueWatching) "Continue Watching" else "History",
                        timestamp = entry.lastWatchedAt,
                        priority = if (isContinueWatching) 4 else 2
                    )
                )
            }

        moviesDao.getWatchlistSnapshot().forEach { entry ->
            candidates.add(
                Candidate(
                    summary = entry.toDomain(),
                    sourceLabel = "Watchlist",
                    timestamp = entry.addedAt,
                    priority = 3
                )
            )
        }

        moviesDao.getCollectionMediaSnapshot(50).forEach { entry ->
            candidates.add(
                Candidate(
                    summary = entry.toDomain().summary,
                    sourceLabel = "Collection",
                    timestamp = entry.addedAt,
                    priority = 2
                )
            )
        }

        moviesDao.getRecentlyViewedSnapshot(30).forEach { entry ->
            candidates.add(
                Candidate(
                    summary = entry.toDomain(),
                    sourceLabel = "Recently Viewed",
                    timestamp = entry.viewedAt,
                    priority = 1
                )
            )
        }

        fun isHidden(summary: MovieTitleSummary): Boolean =
            summary.stableMediaKey in hiddenKeys ||
                summary.compositeId in hiddenKeys ||
                (summary.canonicalId != null && summary.canonicalId in hiddenKeys)

        val deduplicated = linkedMapOf<String, Candidate>()
        candidates
            .filterNot { isHidden(it.summary) }
            .sortedWith(compareByDescending<Candidate> { it.priority }.thenByDescending { it.timestamp })
            .forEach { candidate ->
                val key = candidate.summary.stableMediaKey
                val existing = deduplicated[key]
                if (existing == null || candidate.timestamp > existing.timestamp && candidate.priority >= existing.priority) {
                    deduplicated[key] = candidate
                }
            }

        val matching = if (normalizedQuery.isBlank()) {
            deduplicated.values.toList()
        } else {
            val queryTokens = normalizedQuery.split(Regex("\\s+")).filter { it.isNotBlank() }
            deduplicated.values
                .mapNotNull { candidate ->
                    val lowerTitle = candidate.summary.title.lowercase(Locale.US)
                    val score = when {
                        lowerTitle.startsWith(normalizedQuery) -> 3
                        lowerTitle.contains(normalizedQuery) -> 2
                        queryTokens.size > 1 && queryTokens.all { lowerTitle.contains(it) } -> 1
                        else -> 0
                    }
                    if (score > 0) score to candidate else null
                }
                .sortedWith(
                    compareByDescending<Pair<Int, Candidate>> { it.first }
                        .thenByDescending { it.second.priority }
                        .thenByDescending { it.second.timestamp }
                )
                .map { it.second }
        }

        matching
            .take(limit)
            .map { candidate ->
                val summary = candidate.summary
                val availability = offlineIndex.availabilityForTitle(summary)
                LibrarySearchSuggestion(
                    summary = summary,
                    sourceLabel = candidate.sourceLabel,
                    isDownloaded = availability.isAnyReady,
                    offlineAvailability = availability
                )
            }
    }

    private suspend fun hasOfflineAssetsForTitle(providerId: String, titleId: String): Boolean {
        val dao = downloadedAssetDao ?: return false
        val linked = mediaResolver.getLinksForTitle(providerId, titleId)
        val candidatePairs = buildList {
            add(providerId to titleId)
            linked.forEach { link -> add(link.providerId to link.providerTitleId) }
        }.distinct()
        for ((pId, tId) in candidatePairs) {
            val prefix = "${pId.trim()}|${tId.trim()}|"
            val matches = dao.findAvailableBySourceRefPrefix(prefix)
            if (matches.any { asset ->
                    localMediaUriResolver == null || localMediaUriResolver.invoke(asset.localPath) != null
                }
            ) {
                return true
            }
        }
        return false
    }

    override suspend fun getCachedDetailsFast(providerId: String, titleId: String): CachedDetailsSnapshot? = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = titleId,
            preferPlayable = true
        )
        if (resolvedProviderId == DevelopmentMoviesFixtureProvider.PROVIDER_ID) {
            return@withContext null
        }
        if (resolvedProviderId != MovieBoxProvider.PROVIDER_ID) {
            return@withContext null
        }
        if (_movieBoxAvailability.value.status == MovieBoxAvailabilityStatus.UNAVAILABLE &&
            !hasOfflineAssetsForTitle(resolvedProviderId, resolvedTitleId)
        ) {
            return@withContext null
        }
        val currentMs = nowMs()
        val cacheKey = "details:$resolvedProviderId:$resolvedTitleId"
        detailsMemoryCache.get(cacheKey)?.let { memEntry ->
            if ((currentMs - memEntry.updatedAtMs) <= StaleAge.DETAIL_MS) {
                com.laterbox.app.diagnostics.NetworkWaterfallLogger.recordCall(
                    callGroup = "repository.detailsMemoryCache",
                    startElapsedMs = com.laterbox.app.diagnostics.NetworkWaterfallLogger.nowWallMs(),
                    durationMs = 0L,
                    cacheStatus = com.laterbox.app.diagnostics.NetworkWaterfallLogger.CacheStatus.MEMORY_HIT,
                    blockingFirstPaint = false
                )
                return@withContext CachedDetailsSnapshot(
                    details = memEntry.details,
                    isStale = memEntry.expiresAtMs <= currentMs
                )
            }
        }
        val cachedEntry = moviesDao.getCacheEntry(cacheKey) ?: return@withContext null
        if ((currentMs - cachedEntry.updatedAt) > StaleAge.DETAIL_MS) return@withContext null
        val decoded = withContext(defaultDispatcher) {
            MoviesCacheJsonCodec.decodeDetails(cachedEntry.payloadJson)
        } ?: return@withContext null
        val resolvedSummary = mediaResolver.resolveOrRegister(
            decoded.summary,
            seasonCount = decoded.seasons.size.takeIf { it > 0 }
        )
        val finalDetails = decoded.copy(summary = resolvedSummary)
        cacheSummaries(listOf(finalDetails.summary) + finalDetails.relatedTitles)
        detailsMemoryCache.put(
            cacheKey,
            CachedDetailsEntry(finalDetails, cachedEntry.updatedAt, cachedEntry.expiresAt)
        )
        com.laterbox.app.diagnostics.NetworkWaterfallLogger.recordCall(
            callGroup = "repository.detailsRoomCache",
            startElapsedMs = com.laterbox.app.diagnostics.NetworkWaterfallLogger.nowWallMs(),
            durationMs = 0L,
            cacheStatus = com.laterbox.app.diagnostics.NetworkWaterfallLogger.CacheStatus.ROOM_HIT,
            blockingFirstPaint = false
        )
        CachedDetailsSnapshot(
            details = finalDetails,
            isStale = cachedEntry.expiresAt <= currentMs
        )
    }

    override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = titleId,
            preferPlayable = true
        )
        if (resolvedProviderId == DevelopmentMoviesFixtureProvider.PROVIDER_ID) {
            return@withContext fixtureProvider.getDetails(resolvedTitleId).also { res ->
                res.getOrNull()?.let { d ->
                    markMovieBoxAvailable()
                    cacheSummaries(listOf(d.summary) + d.relatedTitles)
                }
            }
        }
        if (resolvedProviderId != MovieBoxProvider.PROVIDER_ID) {
            return@withContext Result.failure(
                MovieBoxApiException(
                    httpCode = 404,
                    message = "This title is not available in the primary streaming catalogue.",
                    failureCategory = MovieBoxFailureCategory.NOT_FOUND,
                    diagnosticReason = "unsupported_provider:$resolvedProviderId"
                )
            )
        }

        val currentMs = nowMs()
        val cachedSummarySnapshot = getCachedSummary(resolvedProviderId, resolvedTitleId)
        val cacheKey = "details:$resolvedProviderId:$resolvedTitleId"
        val isUnavailable = _movieBoxAvailability.value.status == MovieBoxAvailabilityStatus.UNAVAILABLE
        if (!forceRefresh && !isUnavailable) {
            detailsMemoryCache.get(cacheKey)?.let { memEntry ->
                if (memEntry.expiresAtMs > currentMs) {
                    cacheSummaries(listOf(memEntry.details.summary) + memEntry.details.relatedTitles)
                    return@withContext Result.success(memEntry.details)
                }
            }
        }
        val cachedEntry = moviesDao.getCacheEntry(cacheKey)
        if (!forceRefresh && !isUnavailable && cachedEntry != null && cachedEntry.expiresAt > currentMs) {
            val decoded = withContext(defaultDispatcher) {
                MoviesCacheJsonCodec.decodeDetails(cachedEntry.payloadJson)
            }
            if (decoded != null) {
                val patchedSummary = decoded.summary.let { sum ->
                    var next = sum
                    if (next.trailerUrl.isNullOrBlank() && !cachedSummarySnapshot?.trailerUrl.isNullOrBlank()) {
                        next = next.copy(
                            trailerUrl = cachedSummarySnapshot?.trailerUrl,
                            trailerHeaders = cachedSummarySnapshot?.trailerHeaders.orEmpty()
                        )
                    }
                    if (next.kind == MediaKind.MOVIE && (next.durationMinutes ?: 0) <= 0 &&
                        (cachedSummarySnapshot?.durationMinutes ?: 0) > 0
                    ) {
                        next = next.copy(durationMinutes = cachedSummarySnapshot?.durationMinutes)
                    }
                    next
                }
                val resolvedSummary = mediaResolver.resolveOrRegister(
                    patchedSummary,
                    seasonCount = decoded.seasons.size.takeIf { it > 0 }
                )
                val finalDetails = decoded.copy(summary = resolvedSummary)
                cacheSummaries(listOf(finalDetails.summary) + finalDetails.relatedTitles)
                detailsMemoryCache.put(
                    cacheKey,
                    CachedDetailsEntry(finalDetails, cachedEntry.updatedAt, cachedEntry.expiresAt)
                )
                return@withContext Result.success(finalDetails)
            }
        }

        val primaryResult = fetchProviderDetails(resolvedProviderId, resolvedTitleId)
        if (primaryResult.isSuccess) {
            markMovieBoxAvailable()
            val rawDetails = primaryResult.getOrThrow()
            val previousDecodedSummary = cachedEntry?.let { entry ->
                withContext(defaultDispatcher) { MoviesCacheJsonCodec.decodeDetails(entry.payloadJson) }
            }?.summary
            val previousDecodedDuration = previousDecodedSummary?.durationMinutes
            val cachedSummaryDuration = cachedSummarySnapshot?.durationMinutes
            val preservedDuration = if (rawDetails.summary.kind == MediaKind.MOVIE) {
                rawDetails.summary.durationMinutes?.takeIf { it > 0 }
                    ?: cachedSummaryDuration?.takeIf { it > 0 }
                    ?: previousDecodedDuration?.takeIf { it > 0 }
            } else {
                null
            }
            val preservedTrailerUrl = rawDetails.summary.trailerUrl?.takeIf { it.isNotBlank() }
                ?: cachedSummarySnapshot?.trailerUrl?.takeIf { it.isNotBlank() }
                ?: previousDecodedSummary?.trailerUrl?.takeIf { it.isNotBlank() }
            val preservedTrailerHeaders = when {
                !rawDetails.summary.trailerUrl.isNullOrBlank() -> rawDetails.summary.trailerHeaders
                !cachedSummarySnapshot?.trailerUrl.isNullOrBlank() -> cachedSummarySnapshot?.trailerHeaders.orEmpty()
                !previousDecodedSummary?.trailerUrl.isNullOrBlank() -> previousDecodedSummary?.trailerHeaders.orEmpty()
                else -> rawDetails.summary.trailerHeaders
            }
            val mergedSummary = rawDetails.summary.copy(
                durationMinutes = preservedDuration,
                trailerUrl = preservedTrailerUrl,
                trailerHeaders = preservedTrailerHeaders
            )
            val resolvedSummary = mediaResolver.resolveOrRegister(
                mergedSummary,
                seasonCount = rawDetails.seasons.size.takeIf { it > 0 }
            )
            val resolvedRelated = MovieBoxPriorityDeduplicator.deduplicateSummariesPreferringMovieBox(
                registerSummariesCanonical(rawDetails.relatedTitles)
            )
            cacheSummaries(listOf(resolvedSummary) + resolvedRelated)
            val enriched = enrichDetailsWithApprovedMetadata(
                details = rawDetails.copy(
                    summary = resolvedSummary,
                    relatedTitles = resolvedRelated
                ),
                currentMs = currentMs
            )
            cacheSummaries(listOf(enriched.summary) + enriched.relatedTitles)
            val encoded = withContext(defaultDispatcher) {
                MoviesCacheJsonCodec.encodeDetails(enriched)
            }
            moviesDao.upsertCacheEntry(
                MovieCacheEntryEntity(
                    cacheKey = cacheKey,
                    providerId = resolvedProviderId,
                    payloadJson = encoded,
                    updatedAt = currentMs,
                    expiresAt = currentMs + CACHE_TTL_MS
                )
            )
            detailsMemoryCache.put(
                cacheKey,
                CachedDetailsEntry(enriched, currentMs, currentMs + CACHE_TTL_MS)
            )
            return@withContext Result.success(enriched)
        }

        val primaryError = primaryResult.exceptionOrNull()
            ?: IllegalStateException("Unable to load title details.")
        recordPrimaryFallback("details", primaryError, screenId = "details")

        if (hasOfflineAssetsForTitle(resolvedProviderId, resolvedTitleId)) {
            val offlineDecoded = cachedEntry
                ?.takeIf { (currentMs - it.updatedAt) <= STALE_RETENTION_MS }
                ?.let { entry ->
                    withContext(defaultDispatcher) { MoviesCacheJsonCodec.decodeDetails(entry.payloadJson) }
                }
            if (offlineDecoded != null) {
                cacheSummaries(listOf(offlineDecoded.summary) + offlineDecoded.relatedTitles)
                return@withContext Result.success(offlineDecoded)
            }
        }
        Result.failure(primaryError)
    }

    private suspend fun enrichDetailsWithApprovedMetadata(
        details: MediaDetails,
        currentMs: Long
    ): MediaDetails {
        val s = details.summary
        val missingDescription = details.fullDescription.isBlank()
        val missingCast = details.cast.isEmpty()
        val missingPoster = s.posterUrl.isNullOrBlank()
        val missingBackdrop = s.backdropUrl.isNullOrBlank()
        val missingRuntime = s.kind == MediaKind.MOVIE && (s.durationMinutes == null || s.durationMinutes <= 0)
        if (!missingDescription && !missingCast && !missingPoster && !missingBackdrop && !missingRuntime) {
            return details
        }

        var nextDetails = details
        if (s.kind.isEpisodic && isTvMazeEnabled() && (missingDescription || missingCast || missingPoster || missingBackdrop)) {
            try {
                val tvMazeId = resolveTvMazeShowIdForMovieBox(s.id, currentMs, summaryHint = s)
                val tvDetails = tvMazeId?.let { id ->
                    tvMazeProvider.getDetails(id).getOrNull()
                }
                if (tvDetails != null) {
                    val mbCand = MatchCandidate.fromSummary(s, seasonCount = details.seasons.size.takeIf { it > 0 })
                    val tvCand = MatchCandidate.fromSummary(tvDetails.summary, seasonCount = tvDetails.seasons.size.takeIf { it > 0 })
                    if (MediaMatcher.evaluate(mbCand, tvCand).isMatch || (!s.imdbId.isNullOrBlank() && s.imdbId == tvDetails.summary.imdbId)) {
                        val patchedSummary = nextDetails.summary.copy(
                            posterUrl = nextDetails.summary.posterUrl?.takeIf { it.isNotBlank() } ?: tvDetails.summary.posterUrl,
                            backdropUrl = nextDetails.summary.backdropUrl?.takeIf { it.isNotBlank() } ?: tvDetails.summary.backdropUrl,
                            summary = nextDetails.summary.summary?.takeIf { it.isNotBlank() } ?: tvDetails.summary.summary
                        )
                        nextDetails = nextDetails.copy(
                            summary = patchedSummary,
                            fullDescription = nextDetails.fullDescription.ifBlank { tvDetails.fullDescription },
                            cast = nextDetails.cast.ifEmpty { tvDetails.cast },
                            networkOrStudio = nextDetails.networkOrStudio ?: tvDetails.networkOrStudio
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Enrichment failure never breaks primary MovieBox details or affects availability
            }
        }

        val postTv = nextDetails.summary
        val stillMissing = nextDetails.fullDescription.isBlank() ||
            nextDetails.cast.isEmpty() ||
            postTv.posterUrl.isNullOrBlank() ||
            postTv.backdropUrl.isNullOrBlank() ||
            (postTv.kind == MediaKind.MOVIE && (postTv.durationMinutes == null || postTv.durationMinutes <= 0))

        if (stillMissing && isTmdbEnabled()) {
            try {
                val tmdbDetails = tmdbProvider.findDetailsMetadata(
                    kind = postTv.kind,
                    imdbId = postTv.imdbId,
                    title = postTv.title,
                    releaseYear = postTv.releaseYear
                )
                if (tmdbDetails != null) {
                    val patchedSummary = nextDetails.summary.copy(
                        posterUrl = nextDetails.summary.posterUrl?.takeIf { it.isNotBlank() } ?: tmdbDetails.summary.posterUrl,
                        backdropUrl = nextDetails.summary.backdropUrl?.takeIf { it.isNotBlank() } ?: tmdbDetails.summary.backdropUrl,
                        summary = nextDetails.summary.summary?.takeIf { it.isNotBlank() } ?: tmdbDetails.summary.summary,
                        durationMinutes = if (postTv.kind == MediaKind.MOVIE) {
                            postTv.durationMinutes?.takeIf { it in 1..600 } ?: tmdbDetails.summary.durationMinutes?.takeIf { it in 1..600 }
                        } else {
                            postTv.durationMinutes
                        }
                    )
                    nextDetails = nextDetails.copy(
                        summary = patchedSummary,
                        fullDescription = nextDetails.fullDescription.ifBlank { tmdbDetails.fullDescription },
                        cast = nextDetails.cast.ifEmpty { tmdbDetails.cast }
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Enrichment failure never breaks primary MovieBox details or affects availability
            }
        }
        return nextDetails
    }

    private suspend fun fetchProviderDetails(providerId: String, titleId: String): Result<MediaDetails> =
        when (providerId) {
            MovieBoxProvider.PROVIDER_ID -> activeMovieBox()?.getDetails(titleId)
                ?: Result.failure(
                    MovieBoxApiException(
                        httpCode = null,
                        message = "Catalogue service is currently unavailable. Downloaded titles remain playable offline.",
                        failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                        diagnosticReason = "details:provider_moviebox_enabled=false"
                    )
                )
            DevelopmentMoviesFixtureProvider.PROVIDER_ID -> fixtureProvider.getDetails(titleId)
            else -> Result.failure(
                MovieBoxApiException(
                    httpCode = 404,
                    message = "This title is not available in the primary streaming catalogue.",
                    failureCategory = MovieBoxFailureCategory.NOT_FOUND,
                    diagnosticReason = "unsupported_provider:$providerId"
                )
            )
        }

    override suspend fun getPersonFilmography(
        providerId: String,
        personId: String,
        personName: String,
        personImageUrl: String?
    ): Result<PersonFilmography> = withContext(ioDispatcher) {
        val result = when (providerId) {
            MovieBoxProvider.PROVIDER_ID -> activeMovieBox()?.getPersonFilmography(personId, personName, personImageUrl)
                ?: Result.failure(
                    MovieBoxApiException(
                        httpCode = null,
                        message = "Catalogue service is currently unavailable.",
                        failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                        diagnosticReason = "person:provider_moviebox_enabled=false"
                    )
                )
            else -> Result.failure(UnsupportedOperationException("Person filmography is not supported for $providerId"))
        }
        result.fold(
            onSuccess = { filmography ->
                markMovieBoxAvailable()
                Result.success(filmography.copy(credits = registerSummariesCanonical(filmography.credits)))
            },
            onFailure = { error ->
                if (providerId == MovieBoxProvider.PROVIDER_ID && error !is UnsupportedOperationException) {
                    recordPrimaryFallback("person", error, screenId = "details")
                }
                Result.failure(error)
            }
        )
    }

    override suspend fun getSeasons(providerId: String, seriesId: String): Result<List<SeasonSummary>> = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedSeriesId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = seriesId,
            preferPlayable = true
        )
        val primary = when (resolvedProviderId) {
            MovieBoxProvider.PROVIDER_ID -> activeMovieBox()?.getSeasons(resolvedSeriesId)
                ?: Result.failure(
                    MovieBoxApiException(
                        httpCode = null,
                        message = "Catalogue service is currently unavailable.",
                        failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                        diagnosticReason = "seasons:provider_moviebox_enabled=false"
                    )
                )
            DevelopmentMoviesFixtureProvider.PROVIDER_ID -> fixtureProvider.getSeasons(resolvedSeriesId)
            else -> Result.failure(
                MovieBoxApiException(
                    httpCode = 404,
                    message = "This series is not available in the primary streaming catalogue.",
                    failureCategory = MovieBoxFailureCategory.NOT_FOUND,
                    diagnosticReason = "unsupported_provider:$resolvedProviderId"
                )
            )
        }
        if (primary.isSuccess) {
            markMovieBoxAvailable()
            return@withContext primary
        }
        if (resolvedProviderId == MovieBoxProvider.PROVIDER_ID) {
            recordPrimaryFallback("seasons", primary.exceptionOrNull(), screenId = "details")
        }
        primary
    }

    override suspend fun getEpisodes(providerId: String, seriesId: String, seasonNumber: Int): Result<List<EpisodeItem>> = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedSeriesId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = seriesId,
            preferPlayable = true
        )
        if (resolvedProviderId == DevelopmentMoviesFixtureProvider.PROVIDER_ID) {
            return@withContext fixtureProvider.getEpisodes(resolvedSeriesId, seasonNumber).onSuccess {
                markMovieBoxAvailable()
            }
        }
        if (resolvedProviderId != MovieBoxProvider.PROVIDER_ID) {
            return@withContext Result.failure(
                MovieBoxApiException(
                    httpCode = 404,
                    message = "Episodes are not available in the primary streaming catalogue.",
                    failureCategory = MovieBoxFailureCategory.NOT_FOUND,
                    diagnosticReason = "unsupported_provider:$resolvedProviderId"
                )
            )
        }
        val currentMs = nowMs()
        val cacheKey = "episodes:$resolvedProviderId:$resolvedSeriesId:$seasonNumber"
        val cachedEntry = moviesDao.getCacheEntry(cacheKey)
        val isUnavailable = _movieBoxAvailability.value.status == MovieBoxAvailabilityStatus.UNAVAILABLE
        if (!isUnavailable && cachedEntry != null && cachedEntry.expiresAt > currentMs) {
            val decoded = withContext(defaultDispatcher) {
                MoviesCacheJsonCodec.decodeEpisodes(cachedEntry.payloadJson)
            }
            if (decoded != null) {
                if (decoded.isNotEmpty() && decoded.needsTvMazeMetadataEnrichment()) {
                    var enriched = enrichEpisodesWithMovieBoxMetadata(
                        resolvedProviderId = resolvedProviderId,
                        resolvedSeriesId = resolvedSeriesId,
                        seasonNumber = seasonNumber,
                        episodes = decoded,
                        currentMs = currentMs
                    )
                    if (enriched.needsTvMazeMetadataEnrichment() &&
                        isTvMazeEnabled() &&
                        !isTvMazeStillInCooldown(resolvedSeriesId, seasonNumber, currentMs)
                    ) {
                        enriched = try {
                            enrichEpisodesWithTvMazeMetadata(resolvedSeriesId, seasonNumber, enriched, currentMs)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            enriched
                        }
                    }
                    if (enriched != decoded) {
                        val encoded = withContext(defaultDispatcher) {
                            MoviesCacheJsonCodec.encodeEpisodes(enriched)
                        }
                        moviesDao.upsertCacheEntry(
                            cachedEntry.copy(payloadJson = encoded, updatedAt = currentMs)
                        )
                        return@withContext Result.success(enriched)
                    }
                }
                return@withContext Result.success(decoded)
            }
        }

        val result = activeMovieBox()?.getEpisodes(resolvedSeriesId, seasonNumber)
            ?: Result.failure(
                MovieBoxApiException(
                    httpCode = null,
                    message = "Catalogue service is currently unavailable.",
                    failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                    diagnosticReason = "episodes:provider_moviebox_enabled=false"
                )
            )
        if (result.isSuccess) {
            markMovieBoxAvailable()
            var episodes = result.getOrThrow()
            if (episodes.isNotEmpty() && episodes.needsTvMazeMetadataEnrichment()) {
                episodes = enrichEpisodesWithMovieBoxMetadata(
                    resolvedProviderId = resolvedProviderId,
                    resolvedSeriesId = resolvedSeriesId,
                    seasonNumber = seasonNumber,
                    episodes = episodes,
                    currentMs = currentMs
                )
                if (episodes.needsTvMazeMetadataEnrichment() && isTvMazeEnabled()) {
                    episodes = try {
                        enrichEpisodesWithTvMazeMetadata(
                            seriesId = resolvedSeriesId,
                            seasonNumber = seasonNumber,
                            episodes = episodes,
                            currentMs = currentMs,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        episodes
                    }
                }
            }
            val encoded = withContext(defaultDispatcher) {
                MoviesCacheJsonCodec.encodeEpisodes(episodes)
            }
            moviesDao.upsertCacheEntry(
                MovieCacheEntryEntity(
                    cacheKey = cacheKey,
                    providerId = resolvedProviderId,
                    payloadJson = encoded,
                    updatedAt = currentMs,
                    expiresAt = currentMs + CACHE_TTL_MS
                )
            )
            return@withContext Result.success(episodes)
        }

        val error = result.exceptionOrNull() ?: IllegalStateException("Unable to load season episodes.")
        recordPrimaryFallback("episodes", error, screenId = "details")

        if (hasOfflineAssetsForTitle(resolvedProviderId, resolvedSeriesId)) {
            val offlineDecoded = cachedEntry?.let { entry ->
                withContext(defaultDispatcher) { MoviesCacheJsonCodec.decodeEpisodes(entry.payloadJson) }
            }
            if (offlineDecoded != null) {
                return@withContext Result.success(offlineDecoded)
            }
        }
        Result.failure(error)
    }

    private fun isGenericEpisodeTitle(title: String?, episodeNumber: Int): Boolean {
        val clean = title?.trim().orEmpty()
        if (clean.isBlank()) return true
        val lower = clean.lowercase(java.util.Locale.ROOT)
        return lower == "episode $episodeNumber" ||
            lower == "ep $episodeNumber" ||
            lower == "ep. $episodeNumber" ||
            lower == "e$episodeNumber" ||
            lower == "$episodeNumber"
    }

    private fun List<EpisodeItem>.needsTvMazeMetadataEnrichment(): Boolean =
        any {
            it.stillUrl.isNullOrBlank() ||
                it.airDate.isNullOrBlank() ||
                isGenericEpisodeTitle(it.title, it.episodeNumber) ||
                (it.runtimeMinutes == null || it.runtimeMinutes <= 0)
        }

    private fun isMovieBoxEpisodeEnrichInCooldown(seriesId: String, seasonNumber: Int, currentMs: Long): Boolean {
        val lastMiss = movieBoxEpisodeEnrichCooldownBySeason["$seriesId:$seasonNumber"] ?: return false
        return (currentMs - lastMiss) in 0L until TVMAZE_STILL_ENRICH_COOLDOWN_MS
    }

    private suspend fun enrichEpisodesWithMovieBoxMetadata(
        resolvedProviderId: String,
        resolvedSeriesId: String,
        seasonNumber: Int,
        episodes: List<EpisodeItem>,
        currentMs: Long,
    ): List<EpisodeItem> {
        if (episodes.isEmpty() || !episodes.needsTvMazeMetadataEnrichment()) return episodes
        if (isMovieBoxEpisodeEnrichInCooldown(resolvedSeriesId, seasonNumber, currentMs)) return episodes

        val cachedEntryDetail = moviesDao.getCacheEntry("details:$resolvedProviderId:$resolvedSeriesId")
            ?: moviesDao.getCacheEntry("detail:$resolvedProviderId:$resolvedSeriesId")
        val cachedImdb = cachedEntryDetail?.let {
            withContext(defaultDispatcher) {
                MoviesCacheJsonCodec.decodeDetails(it.payloadJson)?.summary?.imdbId
            }
        }
        val enrichment = runCatching {
            activeMovieBox()?.getSeasonEpisodeMetadata(
                seriesId = resolvedSeriesId,
                seasonNumber = seasonNumber,
                imdbId = cachedImdb
            ).orEmpty()
        }.getOrDefault(emptyMap())
        if (enrichment.isEmpty()) {
            movieBoxEpisodeEnrichCooldownBySeason["$resolvedSeriesId:$seasonNumber"] = currentMs
            return episodes
        }
        var patchedCount = 0
        val patched = episodes.map { ep ->
            val patch = enrichment[ep.episodeNumber] ?: return@map ep
            val genericTitle = isGenericEpisodeTitle(ep.title, ep.episodeNumber)
            val nextTitle = if (genericTitle && !patch.title.isNullOrBlank() && !isGenericEpisodeTitle(patch.title, ep.episodeNumber)) {
                patch.title.trim()
            } else {
                ep.title
            }
            val nextOverview = ep.overview?.takeIf { it.isNotBlank() } ?: patch.overview?.takeIf { it.isNotBlank() }
            val nextRuntime = ep.runtimeMinutes?.takeIf { it > 0 } ?: patch.runtimeMinutes?.takeIf { it > 0 }
            val nextAirDate = ep.airDate?.takeIf { it.isNotBlank() } ?: patch.airDate?.takeIf { it.isNotBlank() }
            val nextStill = ep.stillUrl?.takeIf { it.isNotBlank() } ?: patch.stillUrl?.takeIf { it.isNotBlank() }
            if (nextTitle != ep.title || nextOverview != ep.overview || nextRuntime != ep.runtimeMinutes || nextAirDate != ep.airDate || nextStill != ep.stillUrl) {
                patchedCount++
                ep.copy(
                    title = nextTitle,
                    overview = nextOverview,
                    runtimeMinutes = nextRuntime,
                    airDate = nextAirDate,
                    stillUrl = nextStill
                )
            } else {
                ep
            }
        }
        if (patchedCount == 0) {
            movieBoxEpisodeEnrichCooldownBySeason["$resolvedSeriesId:$seasonNumber"] = currentMs
        }
        return patched
    }

    private fun isTvMazeStillInCooldown(seriesId: String, seasonNumber: Int, currentMs: Long): Boolean {
        val lastMiss = tvMazeStillCooldownBySeason["$seriesId:$seasonNumber"] ?: return false
        return (currentMs - lastMiss) in 0L until TVMAZE_STILL_ENRICH_COOLDOWN_MS
    }

    private suspend fun enrichEpisodesWithTvMazeMetadata(
        seriesId: String,
        seasonNumber: Int,
        episodes: List<EpisodeItem>,
        currentMs: Long,
    ): List<EpisodeItem> {
        if (episodes.isEmpty() || !episodes.needsTvMazeMetadataEnrichment() || !isTvMazeEnabled()) {
            return episodes
        }
        val cooldownKey = "$seriesId:$seasonNumber"
        if (isTvMazeStillInCooldown(seriesId, seasonNumber, currentMs)) {
            return episodes
        }

        val tvMazeShowId = resolveTvMazeShowIdForMovieBox(seriesId, currentMs)
        if (tvMazeShowId.isNullOrBlank()) {
            tvMazeStillCooldownBySeason[cooldownKey] = currentMs
            return episodes
        }

        val tvEpisodesCacheKey = "episodes:${TvMazeSeriesProvider.PROVIDER_ID}:$tvMazeShowId:$seasonNumber"
        val cachedTvEntry = moviesDao.getCacheEntry(tvEpisodesCacheKey)
        var tvEpisodes: List<EpisodeItem>? = if (cachedTvEntry != null && cachedTvEntry.expiresAt > currentMs) {
            withContext(defaultDispatcher) { MoviesCacheJsonCodec.decodeEpisodes(cachedTvEntry.payloadJson) }
        } else {
            null
        }

        if (tvEpisodes == null) {
            val fetched = runCatching { tvMazeProvider.getEpisodes(tvMazeShowId, seasonNumber) }
                .getOrNull()
                ?.getOrNull()
            if (fetched != null) {
                tvEpisodes = fetched
                val encoded = withContext(defaultDispatcher) { MoviesCacheJsonCodec.encodeEpisodes(fetched) }
                moviesDao.upsertCacheEntry(
                    MovieCacheEntryEntity(
                        cacheKey = tvEpisodesCacheKey,
                        providerId = TvMazeSeriesProvider.PROVIDER_ID,
                        payloadJson = encoded,
                        updatedAt = currentMs,
                        expiresAt = currentMs + CACHE_TTL_MS
                    )
                )
            } else {
                // Offline fallback to stale TVMaze episode cache if present
                tvEpisodes = cachedTvEntry?.let { entry ->
                    withContext(defaultDispatcher) { MoviesCacheJsonCodec.decodeEpisodes(entry.payloadJson) }
                }
            }
        }

        if (tvEpisodes.isNullOrEmpty()) {
            tvMazeStillCooldownBySeason[cooldownKey] = currentMs
            return episodes
        }

        val stillsBySeasonEpisode = HashMap<Pair<Int, Int>, String>(tvEpisodes.size)
        val airDatesBySeasonEpisode = HashMap<Pair<Int, Int>, String>(tvEpisodes.size)
        val titlesBySeasonEpisode = HashMap<Pair<Int, Int>, String>(tvEpisodes.size)
        val runtimesBySeasonEpisode = HashMap<Pair<Int, Int>, Int>(tvEpisodes.size)
        val overviewsBySeasonEpisode = HashMap<Pair<Int, Int>, String>(tvEpisodes.size)
        for (tvEp in tvEpisodes) {
            val key = tvEp.seasonNumber to tvEp.episodeNumber
            tvEp.stillUrl?.trim()?.takeIf { it.isNotBlank() }?.let { url ->
                stillsBySeasonEpisode.putIfAbsent(key, url)
            }
            tvEp.airDate?.trim()?.takeIf { it.isNotBlank() }?.let { date ->
                airDatesBySeasonEpisode.putIfAbsent(key, date)
            }
            tvEp.title.trim().takeIf { it.isNotBlank() && !isGenericEpisodeTitle(it, tvEp.episodeNumber) }?.let { title ->
                titlesBySeasonEpisode.putIfAbsent(key, title)
            }
            tvEp.runtimeMinutes?.takeIf { it > 0 }?.let { runtime ->
                runtimesBySeasonEpisode.putIfAbsent(key, runtime)
            }
            tvEp.overview?.trim()?.takeIf { it.isNotBlank() }?.let { overview ->
                overviewsBySeasonEpisode.putIfAbsent(key, overview)
            }
        }
        if (stillsBySeasonEpisode.isEmpty() &&
            airDatesBySeasonEpisode.isEmpty() &&
            titlesBySeasonEpisode.isEmpty() &&
            runtimesBySeasonEpisode.isEmpty() &&
            overviewsBySeasonEpisode.isEmpty()
        ) {
            tvMazeStillCooldownBySeason[cooldownKey] = currentMs
            return episodes
        }

        var patchedCount = 0
        val patched = episodes.map { ep ->
            val key = ep.seasonNumber to ep.episodeNumber
            val currentStill = ep.stillUrl?.takeIf { it.isNotBlank() }
            val currentAirDate = ep.airDate?.takeIf { it.isNotBlank() }
            val currentOverview = ep.overview?.takeIf { it.isNotBlank() }
            val nextStill = currentStill ?: stillsBySeasonEpisode[key] ?: ep.stillUrl
            val nextAirDate = currentAirDate ?: airDatesBySeasonEpisode[key] ?: ep.airDate
            val nextTitle = if (isGenericEpisodeTitle(ep.title, ep.episodeNumber)) {
                titlesBySeasonEpisode[key] ?: ep.title
            } else {
                ep.title
            }
            val nextRuntime = ep.runtimeMinutes?.takeIf { it > 0 } ?: runtimesBySeasonEpisode[key] ?: ep.runtimeMinutes
            val nextOverview = currentOverview ?: overviewsBySeasonEpisode[key] ?: ep.overview
            if (nextStill != ep.stillUrl ||
                nextAirDate != ep.airDate ||
                nextTitle != ep.title ||
                nextRuntime != ep.runtimeMinutes ||
                nextOverview != ep.overview
            ) {
                patchedCount++
                ep.copy(
                    title = nextTitle,
                    stillUrl = nextStill,
                    airDate = nextAirDate,
                    runtimeMinutes = nextRuntime,
                    overview = nextOverview
                )
            } else {
                ep
            }
        }
        if (patchedCount == 0) {
            tvMazeStillCooldownBySeason[cooldownKey] = currentMs
        }
        return patched
    }

    private suspend fun resolveTvMazeShowIdForMovieBox(
        seriesId: String,
        currentMs: Long,
        summaryHint: MovieTitleSummary? = null,
    ): String? {
        tvMazeShowIdByMovieBoxSeries[seriesId]?.let { return it }

        val linked = mediaResolver.getLinksForTitle(MovieBoxProvider.PROVIDER_ID, seriesId)
            .firstOrNull { it.providerId == TvMazeSeriesProvider.PROVIDER_ID }
            ?.providerTitleId
            ?.takeIf { it.isNotBlank() }
        if (linked != null) {
            tvMazeShowIdByMovieBoxSeries[seriesId] = linked
            return linked
        }

        val lastShowMiss = tvMazeShowLookupCooldown[seriesId]
        if (lastShowMiss != null && (currentMs - lastShowMiss) in 0L until TVMAZE_STILL_ENRICH_COOLDOWN_MS) {
            return null
        }

        val detailEntry = moviesDao.getCacheEntry("details:${MovieBoxProvider.PROVIDER_ID}:$seriesId")
            ?: moviesDao.getCacheEntry("detail:${MovieBoxProvider.PROVIDER_ID}:$seriesId")
        val cachedDetails = detailEntry?.let { entry ->
            withContext(defaultDispatcher) { MoviesCacheJsonCodec.decodeDetails(entry.payloadJson) }
        }
        val mbSummary = summaryHint
            ?: cachedDetails?.summary
            ?: getCachedSummary(MovieBoxProvider.PROVIDER_ID, seriesId)

        val directTvMazeId = mbSummary?.tvmazeId?.takeIf { it.isNotBlank() }
        if (directTvMazeId != null) {
            tvMazeShowIdByMovieBoxSeries[seriesId] = directTvMazeId
            return directTvMazeId
        }

        val cleanImdb = MediaMatcher.normalizeImdbId(mbSummary?.imdbId)
        if (cleanImdb != null) {
            val lookupRes = runCatching { tvMazeProvider.lookupShowByImdb(cleanImdb) }.getOrNull()?.getOrNull()
            if (lookupRes != null && lookupRes.id.isNotBlank()) {
                val linkedShow = if (mbSummary != null) {
                    mediaResolver.resolveOrRegister(
                        lookupRes.copy(canonicalId = mbSummary.canonicalId),
                        seasonCount = cachedDetails?.seasons?.size?.takeIf { it > 0 }
                    )
                } else {
                    lookupRes
                }
                tvMazeShowIdByMovieBoxSeries[seriesId] = linkedShow.id
                return linkedShow.id
            }
        }

        if (mbSummary == null || mbSummary.title.isBlank()) {
            tvMazeShowLookupCooldown[seriesId] = currentMs
            return null
        }

        val mbSeasonCount = cachedDetails?.seasons?.size?.takeIf { it > 0 }
        val mbCandidate = MatchCandidate.fromSummary(mbSummary, seasonCount = mbSeasonCount)
        val searchItems = runCatching {
            tvMazeProvider.search(mbSummary.title, MediaKind.TV_SERIES, page = 1, pageSize = 8)
        }.getOrNull()?.getOrNull()?.items.orEmpty()

        val normMbTitle = MediaMatcher.normalizeTitle(mbSummary.title)
        val shortlisted = searchItems.filter { cand ->
            MediaMatcher.normalizeTvMazeId(cand.id) != null && (
                (cleanImdb != null && MediaMatcher.normalizeImdbId(cand.imdbId) == cleanImdb) ||
                    MediaMatcher.normalizeTitle(cand.title) == normMbTitle
                )
        }.take(2)

        for (cand in shortlisted) {
            val quickEval = MediaMatcher.evaluate(mbCandidate, MatchCandidate.fromSummary(cand))
            if (quickEval.isMatch) {
                mediaResolver.resolveOrRegister(
                    cand.copy(canonicalId = mbSummary.canonicalId),
                    seasonCount = mbSeasonCount
                )
                tvMazeShowIdByMovieBoxSeries[seriesId] = cand.id
                return cand.id
            }
            val yearGapOk = mbSummary.releaseYear != null &&
                cand.releaseYear != null &&
                kotlin.math.abs(mbSummary.releaseYear - cand.releaseYear) <= 1
            if (yearGapOk && (mbSeasonCount != null || mbSummary.durationMinutes != null)) {
                val candDetails = runCatching { tvMazeProvider.getDetails(cand.id) }
                    .getOrNull()?.getOrNull()
                if (candDetails != null) {
                    val detailedCand = MatchCandidate.fromSummary(
                        candDetails.summary,
                        seasonCount = candDetails.seasons.size.takeIf { it > 0 }
                    )
                    if (MediaMatcher.evaluate(mbCandidate, detailedCand).isMatch) {
                        mediaResolver.resolveOrRegister(
                            candDetails.summary.copy(canonicalId = mbSummary.canonicalId),
                            seasonCount = candDetails.seasons.size.takeIf { it > 0 }
                        )
                        tvMazeShowIdByMovieBoxSeries[seriesId] = candDetails.summary.id
                        return candDetails.summary.id
                    }
                }
            }
        }

        tvMazeShowLookupCooldown[seriesId] = currentMs
        return null
    }

    override suspend fun getSeasonEpisodeSizes(
        providerId: String,
        seriesId: String,
        seasonNumber: Int,
        episodeNumbers: List<Int>
    ): Result<Map<Int, Map<Int, Double>>> = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedSeriesId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = seriesId,
            preferPlayable = true
        )
        when (resolvedProviderId) {
            MovieBoxProvider.PROVIDER_ID ->
                activeMovieBox()?.getSeasonEpisodeSizes(resolvedSeriesId, seasonNumber, episodeNumbers)
                    ?: Result.success(emptyMap())
            else -> Result.success(emptyMap())
        }
    }

    override suspend fun fetchSegmentMarkers(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
        durationMs: Long?,
        imdbId: String?
    ): com.laterbox.app.intelligence.model.TitleSegmentMarkers? = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = titleId,
            preferPlayable = true
        )
        val targetIdForSegments = when {
            resolvedProviderId == MovieBoxProvider.PROVIDER_ID -> resolvedTitleId
            !imdbId.isNullOrBlank() -> "imdb:${imdbId.trim()}"
            else -> return@withContext null
        }
        movieBoxProvider?.fetchSegmentMarkers(
            titleId = targetIdForSegments,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            durationMs = durationMs,
            imdbId = imdbId
        )
    }

    override suspend fun resolvePlayback(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Result<PlaybackResolution> = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = titleId,
            preferPlayable = true
        )
        val offlineMatches = findOfflineEpisodeAssets(resolvedProviderId, resolvedTitleId, seasonNumber, episodeNumber)
        val offlineSourcesWithMatch = offlineMatches.mapNotNull { match ->
            localMediaUriResolver?.invoke(match.localPath)?.let { fileUri ->
                match to PlaybackSource(
                    id = "offline_${match.assetId}",
                    url = fileUri,
                    format = "MP4",
                    qualityLabel = "${match.qualityLabel ?: "Downloaded"} (Offline)",
                    qualityHeight = parseHeightFromQuality(match.qualityLabel),
                    sizeMb = match.fileSizeBytes / (1024.0 * 1024.0),
                    providerName = "Offline Library",
                    isOfflineLocal = true
                )
            }
        }
        val savedPos = getSavedPositionMs(resolvedProviderId, resolvedTitleId, seasonNumber, episodeNumber)

        if (offlineSourcesWithMatch.isNotEmpty()) {
            val primaryMatch = offlineSourcesWithMatch.first().first
            val offlineSources = offlineSourcesWithMatch.map { it.second }
            val offlineSubtitles = offlineSourcesWithMatch
                .flatMap { (match, _) ->
                    subtitleDownloadManager?.getOfflineSubtitleTracksForTitle(
                        providerId = resolvedProviderId,
                        titleId = resolvedTitleId,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        assetId = match.assetId
                    ).orEmpty()
                }
                .distinctBy { "${it.languageCode.lowercase()}|${it.format.lowercase()}" }

            val cachedTitle = getCachedSummary(resolvedProviderId, resolvedTitleId)?.title
                ?: getCachedSummary(providerId, titleId)?.title
                ?: "Offline Playback"
            val heading = if (seasonNumber != null && episodeNumber != null) {
                "S${seasonNumber} · E${episodeNumber}"
            } else {
                null
            }
            return@withContext Result.success(
                PlaybackResolution.Available(
                    title = cachedTitle,
                    subtitleHeading = heading,
                    sources = offlineSources,
                    subtitles = offlineSubtitles,
                    startPositionMs = savedPos,
                    providerName = "Offline Library",
                    sourceBadge = when (resolvedProviderId) {
                        MovieBoxProvider.PROVIDER_ID -> DataSourceBadge.LIVE_MOVIEBOX
                        InternetArchiveMoviesProvider.PROVIDER_ID -> DataSourceBadge.LIVE_INTERNET_ARCHIVE
                        TvMazeSeriesProvider.PROVIDER_ID -> DataSourceBadge.LIVE_TVMAZE
                        else -> DataSourceBadge.LIVE_MOVIEBOX
                    }
                )
            )
        }

        resolveRemotePlaybackInternal(
            resolvedProviderId = resolvedProviderId,
            resolvedTitleId = resolvedTitleId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            savedPos = savedPos,
            reportOutageOnFailure = true
        )
    }

    override suspend fun resolveRemotePlayback(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Result<PlaybackResolution> = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = titleId,
            preferPlayable = true
        )
        val savedPos = getSavedPositionMs(resolvedProviderId, resolvedTitleId, seasonNumber, episodeNumber)
        resolveRemotePlaybackInternal(
            resolvedProviderId = resolvedProviderId,
            resolvedTitleId = resolvedTitleId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            savedPos = savedPos,
            reportOutageOnFailure = false
        )
    }

    private suspend fun resolveRemotePlaybackInternal(
        resolvedProviderId: String,
        resolvedTitleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
        savedPos: Long,
        reportOutageOnFailure: Boolean
    ): Result<PlaybackResolution> {
        val resolveStartedMs = nowMs()
        val networkResult = when (resolvedProviderId) {
            MovieBoxProvider.PROVIDER_ID ->
                activeMovieBox()?.resolvePlaybackSources(resolvedTitleId, seasonNumber, episodeNumber)
                    ?: Result.failure(
                        MovieBoxApiException(
                            httpCode = null,
                            message = "Streaming service is currently unavailable. Downloaded local files remain playable offline.",
                            failureCategory = MovieBoxFailureCategory.REMOTE_DISABLED,
                            diagnosticReason = "playback:provider_moviebox_enabled=false"
                        )
                    )
            DevelopmentMoviesFixtureProvider.PROVIDER_ID ->
                fixtureProvider.resolvePlaybackSources(resolvedTitleId, seasonNumber, episodeNumber)
            else -> Result.failure(
                MovieBoxApiException(
                    httpCode = 404,
                    message = "Playback is not available for this title.",
                    failureCategory = MovieBoxFailureCategory.NOT_FOUND,
                    diagnosticReason = "unsupported_playback_provider:$resolvedProviderId"
                )
            )
        }

        val resolveDurationMs = (nowMs() - resolveStartedMs).coerceIn(0L, 600_000L).toInt()
        return networkResult.fold(
            onSuccess = { resolution ->
                if (resolvedProviderId == MovieBoxProvider.PROVIDER_ID ||
                    resolvedProviderId == DevelopmentMoviesFixtureProvider.PROVIDER_ID
                ) {
                    markMovieBoxAvailable()
                }
                when (resolution) {
                    is PlaybackResolution.Available -> {
                        onAnalyticsPerformance?.invoke("stream_resolve_ms", resolveDurationMs, "player")
                        Result.success(resolution.copy(startPositionMs = savedPos))
                    }
                    is PlaybackResolution.Unavailable -> {
                        if (reportOutageOnFailure) {
                            onAnalyticsError?.invoke("stream_resolution_failed", "player")
                        }
                        Result.success(resolution)
                    }
                }
            },
            onFailure = { error ->
                if (reportOutageOnFailure) {
                    if (resolvedProviderId == MovieBoxProvider.PROVIDER_ID) {
                        recordPrimaryFallback("playback", error, screenId = "player")
                    }
                    onAnalyticsError?.invoke("stream_resolution_failed", "player")
                }
                Result.failure(error)
            },
        )
    }

    suspend fun invalidatePlaybackCache(
        providerId: String,
        titleId: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null
    ) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = titleId,
            preferPlayable = true
        )
        if (resolvedProviderId == MovieBoxProvider.PROVIDER_ID) {
            activeMovieBox()?.invalidatePlaybackCache(resolvedTitleId, seasonNumber, episodeNumber)
        }
    }

    override suspend fun getSubtitles(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Result<List<SubtitleTrack>> {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(
            providerId = providerId,
            titleId = titleId,
            preferPlayable = true
        )
        return when (resolvedProviderId) {
            MovieBoxProvider.PROVIDER_ID ->
                activeMovieBox()?.getSubtitles(resolvedTitleId, seasonNumber, episodeNumber)
                    ?: Result.success(emptyList())
            DevelopmentMoviesFixtureProvider.PROVIDER_ID ->
                fixtureProvider.getSubtitles(resolvedTitleId, seasonNumber, episodeNumber)
            else -> Result.success(emptyList())
        }
    }

    override fun observeWatchlist(): Flow<List<MovieTitleSummary>> =
        moviesDao.observeWatchlist()
            .map { entities ->
                entities.map { it.toDomain() }.also { cacheSummaries(it) }
            }
            .distinctUntilChanged()
            .flowOn(defaultDispatcher)

    override fun observeIsInWatchlist(compositeId: String): Flow<Boolean> =
        moviesDao.observeIsInWatchlist(compositeId).distinctUntilChanged().flowOn(ioDispatcher)

    override suspend fun toggleWatchlist(item: MovieTitleSummary): Boolean = withContext(ioDispatcher) {
        val resolved = mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        val cid = resolved.canonicalId
        val existing = moviesDao.getWatchlistItem(resolved.compositeId)
            ?: cid?.let { moviesDao.getWatchlistItemByCanonical(it) }
        if (existing != null) {
            moviesDao.deleteWatchlistItem(existing.compositeId)
            cid?.let { moviesDao.deleteWatchlistItemsByCanonical(it) }
            recordWatchlistRemovalTombstones(existing.compositeId, existing.canonicalId, resolved.compositeId, cid)
            intelligenceSignalLogger?.logWatchlistChange(resolved, added = false)
            false
        } else {
            moviesDao.insertWatchlistItem(resolved.toWatchlistEntity(nowMs()))
            clearSyncTombstone("movie_watchlist", resolved.compositeId)
            intelligenceSignalLogger?.logWatchlistChange(resolved, added = true)
            true
        }
    }

    override fun observeContinueWatching(limit: Int): Flow<List<WatchHistoryItem>> =
        moviesDao.observeContinueWatching((limit * 3).coerceAtLeast(limit))
            .map { entities ->
                entities
                    .map { it.toDomain() }
                    .distinctBy { it.stableMediaKey }
                    .take(limit)
            }
            .distinctUntilChanged()
            .flowOn(defaultDispatcher)

    private suspend fun resolveCleanOfflineSummary(
        item: MovieTitleSummary,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): MovieTitleSummary {
        val rawTitle = item.title.trim()
        val existingHistory = moviesDao.getAnyHistoryForTitle(item.compositeId, item.canonicalId)
        val recent = if (existingHistory == null) {
            moviesDao.getRecentlyViewedForTitle(item.compositeId, item.canonicalId)
        } else null
        val watchlist = if (existingHistory == null && recent == null) {
            moviesDao.getWatchlistItem(item.compositeId)
                ?: item.canonicalId?.let { moviesDao.getWatchlistItemByCanonical(it) }
        } else null

        val strippedTitle = stripDownloadEpisodeAndQualitySuffix(rawTitle)
        val isDownloadSuffixTitle = rawTitle.isBlank() || strippedTitle != rawTitle
        val cleanTitle = if (isDownloadSuffixTitle) {
            existingHistory?.title?.takeIf { it.isNotBlank() }
                ?: recent?.title?.takeIf { it.isNotBlank() }
                ?: watchlist?.title?.takeIf { it.isNotBlank() }
                ?: strippedTitle.ifBlank { rawTitle }
        } else {
            rawTitle
        }
        val cleanKind = when {
            item.kind == MediaKind.SHORT_DRAMA -> MediaKind.SHORT_DRAMA
            !isDownloadSuffixTitle -> item.kind
            existingHistory != null -> MediaKind.fromWire(existingHistory.kind)
            recent != null -> MediaKind.fromWire(recent.kind)
            watchlist != null -> MediaKind.fromWire(watchlist.kind)
            seasonNumber != null || episodeNumber != null -> MediaKind.TV_SERIES
            else -> item.kind
        }
        return item.copy(
            title = cleanTitle,
            kind = cleanKind,
            posterUrl = item.posterUrl ?: existingHistory?.posterUrl ?: recent?.posterUrl ?: watchlist?.posterUrl,
            backdropUrl = item.backdropUrl ?: existingHistory?.backdropUrl ?: recent?.backdropUrl ?: watchlist?.backdropUrl
        )
    }

    private fun stripDownloadEpisodeAndQualitySuffix(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        if (trimmed.isEmpty()) return trimmed
        // Matches suffixes added by MoviesDownloadBridge, e.g. "Chainsaw Man · S1 · E1 (720p)" or "Arrival (1080p)"
        return trimmed
            .replace(Regex("\\s*·\\s*S\\d+\\s*·\\s*E\\d+(?:\\s*\\([^)]+\\))?$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\((?:360p|480p|720p|1080p|2160p|4K|HD|SD|CAM)\\)$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    override suspend fun reconcileOfflineWatchHistory(): Int = withContext(ioDispatcher) {
        val progressDao = downloadPlaybackProgressDao ?: return@withContext 0
        val progressEntries = progressDao.getAllSnapshot()
        if (progressEntries.isEmpty()) return@withContext 0

        val offlineAssets = downloadedAssetDao?.getAvailableOfflineMovieAssetsSnapshot().orEmpty()
        val assetsById = offlineAssets.associateBy { it.id }
        val assetsBySourceRef = offlineAssets.mapNotNull { asset ->
            asset.sourceRef?.takeIf { it.isNotBlank() }?.let { ref ->
                (com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.fromSourceRef(ref) ?: ref) to asset
            }
        }.toMap()

        val toInsert = mutableListOf<MovieWatchHistoryEntity>()
        for (dl in progressEntries) {
            if (dl.positionMs <= 0L && dl.durationMs <= 0L) continue
            val parts = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.parseMediaParts(dl.sourceRef)
                ?: parseMediaPartsFromProgressKey(dl.progressKey)
                ?: continue

            val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(
                parts.providerId,
                parts.titleId,
                preferPlayable = false
            )
            val cid = mediaResolver.resolveCanonicalIdForProvider(parts.providerId, parts.titleId)
                ?: mediaResolver.resolveCanonicalIdForProvider(resolvedProviderId, resolvedTitleId)
            val key = buildHistoryKey(resolvedProviderId, resolvedTitleId, parts.seasonNumber, parts.episodeNumber)
            val rawKey = buildHistoryKey(parts.providerId, parts.titleId, parts.seasonNumber, parts.episodeNumber)

            val existing = moviesDao.getWatchHistoryByKey(key)
                ?: (if (rawKey != key) moviesDao.getWatchHistoryByKey(rawKey) else null)
                ?: cid?.let { moviesDao.getWatchHistoryByCanonical(it, parts.seasonNumber ?: 0, parts.episodeNumber ?: 0) }
            if (existing != null) continue

            val asset = assetsById[dl.assetId] ?: assetsBySourceRef[dl.progressKey]
            val cachedSummary = getCachedSummary(resolvedProviderId, resolvedTitleId)
                ?: getCachedSummary(parts.providerId, parts.titleId)
            val rawComposite = "${resolvedProviderId}:${resolvedTitleId}"
            val anyHistory = moviesDao.getAnyHistoryForTitle(rawComposite, cid)
            val recent = moviesDao.getRecentlyViewedForTitle(rawComposite, cid)
            val watchlist = moviesDao.getWatchlistItem(rawComposite) ?: cid?.let { moviesDao.getWatchlistItemByCanonical(it) }

            val cleanTitle = cachedSummary?.title?.takeIf { it.isNotBlank() }
                ?: anyHistory?.title?.takeIf { it.isNotBlank() }
                ?: recent?.title?.takeIf { it.isNotBlank() }
                ?: watchlist?.title?.takeIf { it.isNotBlank() }
                ?: stripDownloadEpisodeAndQualitySuffix(asset?.title.orEmpty()).takeIf { it.isNotBlank() }
                ?: continue

            val cleanKind = when {
                cachedSummary != null -> cachedSummary.kind
                anyHistory != null -> MediaKind.fromWire(anyHistory.kind)
                recent != null -> MediaKind.fromWire(recent.kind)
                watchlist != null -> MediaKind.fromWire(watchlist.kind)
                parts.seasonNumber != null || parts.episodeNumber != null -> MediaKind.TV_SERIES
                asset?.contentCategory == "EPISODE" -> MediaKind.TV_SERIES
                else -> MediaKind.MOVIE
            }
            val cleanPoster = cachedSummary?.posterUrl
                ?: anyHistory?.posterUrl
                ?: recent?.posterUrl
                ?: watchlist?.posterUrl
                ?: asset?.artworkUrl
            val cleanBackdrop = cachedSummary?.backdropUrl
                ?: anyHistory?.backdropUrl
                ?: recent?.backdropUrl
                ?: watchlist?.backdropUrl
            val cleanDur = dl.durationMs.coerceAtLeast(0L)
            val cleanPos = dl.positionMs.coerceAtLeast(0L)
            val completed = false
            val epLabel = if (parts.seasonNumber != null && parts.episodeNumber != null) {
                "S${parts.seasonNumber} · E${parts.episodeNumber}"
            } else null

            toInsert += MovieWatchHistoryEntity(
                historyKey = key,
                compositeId = rawComposite,
                providerId = resolvedProviderId,
                titleId = resolvedTitleId,
                kind = cleanKind.wireValue,
                title = cleanTitle,
                episodeLabel = epLabel,
                seasonNumber = parts.seasonNumber,
                episodeNumber = parts.episodeNumber,
                posterUrl = cleanPoster,
                backdropUrl = cleanBackdrop,
                positionMs = cleanPos,
                durationMs = cleanDur,
                lastWatchedAt = dl.updatedAt,
                canonicalId = cid,
                isTrailer = false,
                isCompleted = completed,
                completedAt = if (completed) dl.updatedAt else null,
                rewatchCount = 0,
                hiddenFromContinueWatching = false,
                isHiddenTitle = false
            )
        }
        if (toInsert.isNotEmpty()) {
            moviesDao.upsertWatchHistoryBatch(toInsert)
        }
        toInsert.size
    }

    private fun parseMediaPartsFromProgressKey(
        progressKey: String
    ): com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.MovieRefParts? {
        if (!progressKey.startsWith("media:")) return null
        val parts = progressKey.removePrefix("media:").split("|")
        if (parts.size < 4) return null
        val providerId = parts[0].trim().takeIf { it.isNotBlank() } ?: return null
        val titleId = parts[1].trim().takeIf { it.isNotBlank() } ?: return null
        val se = parts[2].trim().toIntOrNull()?.takeIf { it > 0 }
        val ep = parts[3].trim().toIntOrNull()?.takeIf { it > 0 }
        return com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.MovieRefParts(
            providerId = providerId,
            titleId = titleId,
            seasonNumber = se,
            episodeNumber = ep
        )
    }

    override suspend fun saveWatchProgress(
        item: MovieTitleSummary,
        positionMs: Long,
        durationMs: Long,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeLabel: String?
    ) = saveWatchProgressDetailed(
        item = item,
        positionMs = positionMs,
        durationMs = durationMs,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        episodeLabel = episodeLabel
    )

    override suspend fun saveWatchProgressDetailed(
        item: MovieTitleSummary,
        positionMs: Long,
        durationMs: Long,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeLabel: String?,
        isPlaybackEnded: Boolean,
        cumulativeWatchedDeltaMs: Long,
        outroStartMs: Long?,
        hasPostCreditsOrPreview: Boolean,
        isGenuineTick: Boolean
    ) = withContext(ioDispatcher) {
        val baseResolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        val resolved = resolveCleanOfflineSummary(baseResolved, seasonNumber, episodeNumber)
        cacheSummaries(listOf(resolved))
        val key = buildHistoryKey(resolved.providerId, resolved.id, seasonNumber, episodeNumber)
        val rawKey = buildHistoryKey(item.providerId, item.id, seasonNumber, episodeNumber)
        val existing = moviesDao.getWatchHistoryByKey(key)
            ?: (if (rawKey != key) moviesDao.getWatchHistoryByKey(rawKey) else null)
            ?: resolved.canonicalId?.let {
                moviesDao.getWatchHistoryByCanonical(it, seasonNumber ?: 0, episodeNumber ?: 0)
            }
        val cleanPos = positionMs.coerceAtLeast(0L)
        val cleanDur = durationMs.coerceAtLeast(0L)
        val now = nowMs()

        val prevState = existing?.let {
            val parsed = com.laterbox.app.intelligence.model.PlaybackProgressState.fromWire(it.progressState)
            if (parsed == com.laterbox.app.intelligence.model.PlaybackProgressState.NOT_STARTED && it.isCompleted) {
                com.laterbox.app.intelligence.model.PlaybackProgressState.PLAYBACK_COMPLETED
            } else {
                parsed
            }
        } ?: com.laterbox.app.intelligence.model.PlaybackProgressState.NOT_STARTED

        val classification = com.laterbox.app.movies.domain.engine.PlaybackProgressClassifier.classify(
            com.laterbox.app.movies.domain.engine.PlaybackProgressClassifier.Input(
                kind = resolved.kind,
                positionMs = cleanPos,
                durationMs = cleanDur,
                previousState = prevState,
                previousPositionMs = existing?.positionMs ?: 0L,
                previousCumulativeWatchedMs = existing?.cumulativeWatchedMs ?: 0L,
                previousStoryCompletedAt = existing?.storyCompletedAt,
                previousPlaybackCompletedAt = existing?.playbackCompletedAt,
                cumulativeWatchedDeltaMs = cumulativeWatchedDeltaMs,
                isPlaybackEnded = isPlaybackEnded,
                isGenuineTick = isGenuineTick,
                outroStartMs = outroStartMs,
                hasPostCreditsOrPreview = hasPostCreditsOrPreview,
                dismissedFromContinueWatching = false,
                nowMs = now
            )
        )

        val wasCompleted = existing?.isCompleted == true
        val priorCompletedWatermark = existing?.playbackCompletedAt ?: existing?.storyCompletedAt ?: existing?.completedAt
        val prevFraction = if (existing != null && existing.durationMs > 0L) {
            existing.positionMs.toFloat() / existing.durationMs.toFloat()
        } else 0f
        val isRewatchCompletionNow = isGenuineTick &&
            priorCompletedWatermark != null &&
            !wasCompleted &&
            prevFraction < 0.90f &&
            (classification.isCompleted || (cleanDur > 0L && cleanPos.toFloat() / cleanDur.toFloat() >= 0.95f))
        val effectiveProgressState = if (isRewatchCompletionNow && !classification.isCompleted) {
            com.laterbox.app.intelligence.model.PlaybackProgressState.PLAYBACK_COMPLETED
        } else {
            classification.progressState
        }
        val isCompleted = classification.isCompleted || isRewatchCompletionNow
        val newRewatchCount = when {
            isCompleted && (wasCompleted || priorCompletedWatermark != null) && prevFraction < 0.90f ->
                (existing?.rewatchCount ?: 0) + 1
            else -> existing?.rewatchCount ?: 0
        }
        val completedAt = when {
            isCompleted -> existing?.completedAt ?: classification.playbackCompletedAt ?: classification.storyCompletedAt ?: priorCompletedWatermark ?: now
            else -> null
        }
        val storyCompletedAtToPersist = if (isCompleted || classification.progressState != com.laterbox.app.intelligence.model.PlaybackProgressState.IN_PROGRESS) {
            classification.storyCompletedAt
        } else {
            existing?.storyCompletedAt
        }
        val playbackCompletedAtToPersist = if (isCompleted) {
            classification.playbackCompletedAt ?: priorCompletedWatermark ?: now
        } else if (classification.progressState == com.laterbox.app.intelligence.model.PlaybackProgressState.IN_PROGRESS) {
            existing?.playbackCompletedAt
        } else {
            classification.playbackCompletedAt
        }
        val hidePrematureFromCw = !classification.isEligibleForContinueWatching &&
            !isCompleted &&
            (existing == null || existing.hiddenFromContinueWatching)

        moviesDao.upsertWatchHistory(
            MovieWatchHistoryEntity(
                historyKey = existing?.historyKey ?: key,
                compositeId = existing?.compositeId ?: resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                episodeLabel = episodeLabel ?: existing?.episodeLabel,
                seasonNumber = seasonNumber ?: existing?.seasonNumber,
                episodeNumber = episodeNumber ?: existing?.episodeNumber,
                posterUrl = resolved.posterUrl ?: existing?.posterUrl,
                backdropUrl = resolved.backdropUrl ?: item.backdropUrl ?: existing?.backdropUrl,
                positionMs = cleanPos,
                durationMs = cleanDur,
                lastWatchedAt = now,
                canonicalId = resolved.canonicalId ?: existing?.canonicalId,
                isTrailer = false,
                isCompleted = isCompleted,
                completedAt = completedAt,
                rewatchCount = newRewatchCount,
                hiddenFromContinueWatching = hidePrematureFromCw,
                isHiddenTitle = existing?.isHiddenTitle ?: false,
                progressState = effectiveProgressState.name,
                storyCompletedAt = storyCompletedAtToPersist,
                playbackCompletedAt = playbackCompletedAtToPersist,
                cumulativeWatchedMs = classification.cumulativeWatchedMs
            )
        )
        clearSyncTombstone("movie_watch_history", existing?.historyKey ?: key)

        if (wasCompleted != isCompleted || newRewatchCount > (existing?.rewatchCount ?: 0)) {
            runCatching { intelligenceDao?.clearAllCachedRecommendations() }
        }

        val isEpisodeRow = (seasonNumber != null && episodeNumber != null && episodeNumber > 0) || resolved.kind.isEpisodic
        if (!isEpisodeRow) {
            if (!wasCompleted && isCompleted) {
                intelligenceSignalLogger?.logWatchProgress(resolved, cleanPos, cleanDur, isCompleted = true, isRewatch = false, isManual = false, actualWatchDurationMs = classification.cumulativeWatchedMs)
            } else if (newRewatchCount > (existing?.rewatchCount ?: 0)) {
                intelligenceSignalLogger?.logWatchProgress(resolved, cleanPos, cleanDur, isCompleted = true, isRewatch = true, isManual = false, actualWatchDurationMs = classification.cumulativeWatchedMs)
            } else if (cleanDur > 0L && prevFraction < 0.25f && (cleanPos.toFloat() / cleanDur.toFloat()) >= 0.25f) {
                intelligenceSignalLogger?.logWatchProgress(resolved, cleanPos, cleanDur, isCompleted = false, actualWatchDurationMs = classification.cumulativeWatchedMs)
            }
        } else if (cleanDur > 0L && prevFraction < 0.25f && (cleanPos.toFloat() / cleanDur.toFloat()) >= 0.25f && !isCompleted) {
            intelligenceSignalLogger?.logWatchProgress(resolved, cleanPos, cleanDur, isCompleted = false, actualWatchDurationMs = classification.cumulativeWatchedMs)
        }

        if (classification.reachedStoryCompletionNow) {
            intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                summary = resolved,
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.STORY_COMPLETED,
                positionMs = cleanPos,
                durationMs = cleanDur,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber
            )
        }
        if (isEpisodeRow && seasonNumber != null && episodeNumber != null && episodeNumber > 0 &&
            (!wasCompleted && isCompleted || classification.reachedStoryCompletionNow)
        ) {
            intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                summary = resolved,
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.EPISODE_COMPLETED,
                positionMs = cleanPos,
                durationMs = cleanDur,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber
            )
            emitSeriesCompletionSignalsIfComplete(
                resolved = resolved,
                positionMs = cleanPos,
                durationMs = cleanDur,
                isRewatch = newRewatchCount > (existing?.rewatchCount ?: 0),
                isManual = false,
                actualWatchDurationMs = classification.cumulativeWatchedMs
            )
        }

        val dlProgressDao = downloadPlaybackProgressDao
        if (dlProgressDao != null) {
            val progressKey = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.forMediaItem(
                providerId = resolved.providerId,
                titleId = resolved.id,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber
            )
            val matchingAsset = findOfflineEpisodeAsset(resolved.providerId, resolved.id, seasonNumber, episodeNumber)
            dlProgressDao.upsert(
                com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressEntity(
                    progressKey = progressKey,
                    assetId = matchingAsset?.assetId ?: resolved.compositeId,
                    sourceRef = matchingAsset?.sourceRef,
                    positionMs = cleanPos,
                    durationMs = cleanDur,
                    updatedAt = now
                )
            )
        }
    }

    override suspend fun getSavedPositionMs(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Long = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val key = buildHistoryKey(resolvedProviderId, resolvedTitleId, seasonNumber, episodeNumber)
        val historyEntry = moviesDao.getWatchHistoryByKey(key) ?: run {
            val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
            if (cid != null) {
                moviesDao.getWatchHistoryByCanonical(cid, seasonNumber ?: 0, episodeNumber ?: 0)
            } else null
        }
        val dlEntry = downloadPlaybackProgressDao?.let { dao ->
            val dlKey = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.forMediaItem(
                providerId = resolvedProviderId,
                titleId = resolvedTitleId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber
            )
            dao.getByKey(dlKey) ?: if (resolvedProviderId != providerId || resolvedTitleId != titleId) {
                dao.getByKey(
                    com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.forMediaItem(
                        providerId = providerId,
                        titleId = titleId,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber
                    )
                )
            } else null
        }

        val bestPair = when {
            dlEntry != null && (historyEntry == null || dlEntry.updatedAt > historyEntry.lastWatchedAt) ->
                dlEntry.positionMs to dlEntry.durationMs
            historyEntry != null ->
                historyEntry.positionMs to historyEntry.durationMs
            else -> return@withContext 0L
        }
        val (pos, dur) = bestPair
        // Start from beginning if user reached >= 96% completion
        if (dur > 0L && pos.toFloat() / dur.toFloat() >= 0.96f) {
            return@withContext 0L
        }
        pos
    }

    override fun observeViewingHistory(limit: Int): Flow<List<WatchHistoryItem>> =
        moviesDao.observeViewingHistory(limit)
            .map { entities -> entities.map { it.toDomain() } }
            .distinctUntilChanged()
            .flowOn(defaultDispatcher)

    override fun observeMovieWatchHistory(limit: Int): Flow<List<WatchHistoryItem>> =
        moviesDao.observeMovieWatchHistory(limit)
            .map { entities -> entities.map { it.toDomain() } }
            .distinctUntilChanged()
            .flowOn(defaultDispatcher)

    override fun observeEpisodeWatchHistory(limit: Int): Flow<List<WatchHistoryItem>> =
        moviesDao.observeEpisodeWatchHistory(limit)
            .map { entities -> entities.map { it.toDomain() } }
            .distinctUntilChanged()
            .flowOn(defaultDispatcher)

    override fun observeTrailerHistory(limit: Int): Flow<List<WatchHistoryItem>> =
        moviesDao.observeTrailerHistory(limit)
            .map { entities -> entities.map { it.toDomain() } }
            .distinctUntilChanged()
            .flowOn(defaultDispatcher)

    override fun observeHiddenHistory(limit: Int): Flow<List<WatchHistoryItem>> =
        moviesDao.observeHiddenTitles(limit)
            .map { entities -> entities.map { it.toDomainHistoryItem() } }
            .distinctUntilChanged()
            .flowOn(defaultDispatcher)

    override fun observeSeriesProgress(
        providerId: String,
        titleId: String,
        title: String
    ): Flow<SeriesProgressSummary> = flow {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val compositeId = "$resolvedProviderId:$resolvedTitleId"
        val mediaKey = cid ?: compositeId
        emitAll(
            moviesDao.observeHistoryForTitle(compositeId, cid).map { entries ->
                val epStates = mutableMapOf<Pair<Int, Int>, EpisodeProgressState>()
                var latestEntry: MovieWatchHistoryEntity? = null
                for (entry in entries) {
                    val se = entry.seasonNumber ?: continue
                    val ep = entry.episodeNumber ?: continue
                    val completed = com.laterbox.app.movies.domain.engine.PlaybackProgressClassifier.isEntityCompleted(entry)
                    epStates[se to ep] = EpisodeProgressState(
                        seasonNumber = se,
                        episodeNumber = ep,
                        isCompleted = completed,
                        positionMs = entry.positionMs,
                        durationMs = entry.durationMs,
                        rewatchCount = entry.rewatchCount,
                        lastWatchedAt = entry.lastWatchedAt
                    )
                    if (latestEntry == null || entry.lastWatchedAt > latestEntry.lastWatchedAt) {
                        latestEntry = entry
                    }
                }
                SeriesProgressSummary(
                    mediaKey = mediaKey,
                    compositeId = compositeId,
                    providerId = resolvedProviderId,
                    titleId = resolvedTitleId,
                    title = title.ifBlank { latestEntry?.title ?: "" },
                    totalWatchedEpisodes = epStates.values.count { it.isCompleted },
                    lastWatchedSeason = latestEntry?.seasonNumber,
                    lastWatchedEpisode = latestEntry?.episodeNumber,
                    lastWatchedAt = latestEntry?.lastWatchedAt ?: 0L,
                    nextUnwatchedSeason = null,
                    nextUnwatchedEpisode = null,
                    episodeStates = epStates
                )
            }
        )
    }.flowOn(ioDispatcher)

    override suspend fun computeNextUnwatchedEpisode(
        providerId: String,
        titleId: String,
        seasons: List<SeasonSummary>,
        episodesBySeason: Map<Int, List<EpisodeItem>>
    ): Pair<Int, Int>? = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val entries = moviesDao.getHistoryListForTitle("$resolvedProviderId:$resolvedTitleId", cid)
        val completedKeys = entries
            .filter { com.laterbox.app.movies.domain.engine.PlaybackProgressClassifier.isEntityCompleted(it) }
            .mapNotNull { e ->
                val se = e.seasonNumber ?: return@mapNotNull null
                val ep = e.episodeNumber ?: return@mapNotNull null
                se to ep
            }
            .toSet()

        val sortedSeasons = seasons.sortedBy { it.seasonNumber }
        for (season in sortedSeasons) {
            val loadedEpisodes = episodesBySeason[season.seasonNumber]
            if (!loadedEpisodes.isNullOrEmpty()) {
                for (ep in loadedEpisodes.sortedBy { it.episodeNumber }) {
                    if ((season.seasonNumber to ep.episodeNumber) !in completedKeys) {
                        return@withContext season.seasonNumber to ep.episodeNumber
                    }
                }
            } else if (season.availableEpisodes.isNotEmpty()) {
                for (epNum in season.availableEpisodes.sorted()) {
                    if ((season.seasonNumber to epNum) !in completedKeys) {
                        return@withContext season.seasonNumber to epNum
                    }
                }
            } else if (season.episodeCount > 0) {
                for (epNum in 1..season.episodeCount) {
                    if ((season.seasonNumber to epNum) !in completedKeys) {
                        return@withContext season.seasonNumber to epNum
                    }
                }
            }
        }
        null
    }

    private suspend fun emitSeriesCompletionSignalsIfComplete(
        resolved: MovieTitleSummary,
        positionMs: Long,
        durationMs: Long,
        isRewatch: Boolean,
        isManual: Boolean,
        actualWatchDurationMs: Long = 0L
    ) {
        if (!resolved.kind.isEpisodic) return
        val cacheKey = "details:${resolved.providerId}:${resolved.id}"
        val details = moviesDao.getCacheEntry(cacheKey)?.let {
            com.laterbox.app.movies.data.local.MoviesCacheJsonCodec.decodeDetails(it.payloadJson)
        } ?: return
        val seasons = details.seasons
        if (seasons.isEmpty()) return
        val entries = moviesDao.getHistoryListForTitle(resolved.compositeId, resolved.canonicalId)
        val eval = com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver.evaluateSeriesEntities(
            mediaKey = resolved.stableMediaKey,
            title = resolved.title,
            kind = resolved.kind,
            seasons = seasons,
            entries = entries
        )
        if (!eval.isCompleted) return
        intelligenceSignalLogger?.logPlaybackMilestoneLocal(
            summary = resolved,
            signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.SERIES_COMPLETED,
            positionMs = positionMs,
            durationMs = durationMs,
            actualWatchDurationMs = actualWatchDurationMs
        )
        intelligenceSignalLogger?.logWatchProgress(
            resolved,
            positionMs,
            durationMs,
            isCompleted = true,
            isRewatch = isRewatch,
            isManual = isManual,
            actualWatchDurationMs = actualWatchDurationMs
        )
        runCatching { intelligenceDao?.clearAllCachedRecommendations() }
    }

    override fun observeCompletedTitleKeys(): Flow<Set<String>> =
        moviesDao.observeViewingHistory(500)
            .map { history ->
                com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver
                    .resolveEligibleCompletedTitleKeys(
                        moviesDao = moviesDao,
                        limit = 500,
                        preloadedHistory = history
                    )
            }
            .distinctUntilChanged()
            .flowOn(ioDispatcher)

    override suspend fun getEligibleCompletedTitleKeys(): Set<String> = withContext(ioDispatcher) {
        com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver
            .resolveEligibleCompletedTitleKeys(moviesDao = moviesDao, limit = 500)
    }

    override suspend fun markWatched(
        item: MovieTitleSummary,
        durationMs: Long,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeLabel: String?,
        isRewatch: Boolean
    ) = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        val hasPositiveEpisode = seasonNumber != null && episodeNumber != null && seasonNumber > 0 && episodeNumber > 0
        if (resolved.kind.isEpisodic && !hasPositiveEpisode) {
            // Null-season (0:0) rows must NEVER mark an episodic TV series watched.
            return@withContext
        }
        val key = buildHistoryKey(resolved.providerId, resolved.id, seasonNumber, episodeNumber)
        val existing = moviesDao.getWatchHistoryByKey(key)
            ?: resolved.canonicalId?.let {
                moviesDao.getWatchHistoryByCanonical(it, seasonNumber ?: 0, episodeNumber ?: 0)
            }
        val now = nowMs()
        val effectiveDuration = when {
            durationMs > 0L -> durationMs
            existing != null && existing.durationMs > 0L -> existing.durationMs
            resolved.durationMinutes != null && resolved.durationMinutes > 0 -> resolved.durationMinutes * 60_000L
            else -> 1_000L
        }
        val alreadyCompleted = existing?.isCompleted == true
        val newRewatchCount = when {
            isRewatch || alreadyCompleted -> (existing?.rewatchCount ?: 0) + 1
            else -> existing?.rewatchCount ?: 0
        }
        val persistedHistoryKey = existing?.historyKey ?: key
        moviesDao.upsertWatchHistory(
            MovieWatchHistoryEntity(
                historyKey = persistedHistoryKey,
                compositeId = existing?.compositeId ?: resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                episodeLabel = episodeLabel ?: existing?.episodeLabel,
                seasonNumber = seasonNumber ?: existing?.seasonNumber,
                episodeNumber = episodeNumber ?: existing?.episodeNumber,
                posterUrl = resolved.posterUrl ?: existing?.posterUrl,
                backdropUrl = resolved.backdropUrl ?: existing?.backdropUrl,
                positionMs = effectiveDuration,
                durationMs = effectiveDuration,
                lastWatchedAt = now,
                canonicalId = resolved.canonicalId ?: existing?.canonicalId,
                isTrailer = false,
                isCompleted = true,
                completedAt = now,
                rewatchCount = newRewatchCount,
                hiddenFromContinueWatching = false,
                isHiddenTitle = false,
                progressState = com.laterbox.app.intelligence.model.PlaybackProgressState.EXPLICITLY_WATCHED.name,
                storyCompletedAt = existing?.storyCompletedAt ?: now,
                playbackCompletedAt = existing?.playbackCompletedAt ?: now,
                cumulativeWatchedMs = existing?.cumulativeWatchedMs ?: effectiveDuration
            )
        )
        clearSyncTombstone("movie_watch_history", persistedHistoryKey)
        runCatching { intelligenceDao?.clearAllCachedRecommendations() }
        if (hasPositiveEpisode && resolved.kind.isEpisodic) {
            intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                summary = resolved,
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.EPISODE_COMPLETED,
                positionMs = effectiveDuration,
                durationMs = effectiveDuration,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber
            )
            emitSeriesCompletionSignalsIfComplete(
                resolved = resolved,
                positionMs = effectiveDuration,
                durationMs = effectiveDuration,
                isRewatch = isRewatch || alreadyCompleted,
                isManual = true
            )
        } else {
            intelligenceSignalLogger?.logWatchProgress(
                resolved,
                effectiveDuration,
                effectiveDuration,
                isCompleted = true,
                isRewatch = isRewatch || alreadyCompleted,
                isManual = true
            )
        }
        Unit
    }

    override suspend fun markSeriesWatched(
        item: MovieTitleSummary,
        seasons: List<SeasonSummary>,
        episodesBySeason: Map<Int, List<EpisodeItem>>,
        isRewatch: Boolean
    ): Int = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))

        data class EpisodeTarget(
            val seasonNumber: Int,
            val episodeNumber: Int,
            val durationMs: Long
        )

        val targets = mutableListOf<EpisodeTarget>()
        val sortedSeasons = seasons.sortedBy { it.seasonNumber }
        if (sortedSeasons.isNotEmpty()) {
            val resolvedSeasons = sortedSeasons.map { season ->
                val cached = episodesBySeason[season.seasonNumber]?.takeIf { it.isNotEmpty() }
                if (cached != null) {
                    season to cached
                } else {
                    null
                }
            }
            val missingIndices = sortedSeasons.indices.filter { resolvedSeasons[it] == null }
            val fetchedMissing = if (missingIndices.isNotEmpty()) {
                coroutineScope {
                    missingIndices.map { idx ->
                        async {
                            val season = sortedSeasons[idx]
                            idx to runCatching {
                                getEpisodes(resolved.providerId, resolved.id, season.seasonNumber).getOrNull()
                            }.getOrNull()?.takeIf { it.isNotEmpty() }
                        }
                    }.awaitAll().toMap()
                }
            } else emptyMap()

            sortedSeasons.forEachIndexed { idx, season ->
                val loaded = episodesBySeason[season.seasonNumber]?.takeIf { it.isNotEmpty() }
                    ?: fetchedMissing[idx]
                if (loaded != null) {
                    loaded.sortedBy { it.episodeNumber }.forEach { ep ->
                        targets.add(
                            EpisodeTarget(
                                seasonNumber = season.seasonNumber,
                                episodeNumber = ep.episodeNumber,
                                durationMs = (ep.runtimeMinutes ?: 45) * 60_000L
                            )
                        )
                    }
                } else {
                    val knownNumbers = when {
                        season.availableEpisodes.isNotEmpty() ->
                            season.availableEpisodes.filter { it > 0 }.distinct().sorted()
                        season.episodeCount > 0 ->
                            (1..season.episodeCount).toList()
                        else -> emptyList()
                    }
                    knownNumbers.forEach { epNum ->
                        targets.add(
                            EpisodeTarget(
                                seasonNumber = season.seasonNumber,
                                episodeNumber = epNum,
                                durationMs = 45 * 60_000L
                            )
                        )
                    }
                }
            }
        } else if (episodesBySeason.isNotEmpty()) {
            for ((seasonNum, eps) in episodesBySeason.toSortedMap()) {
                eps.sortedBy { it.episodeNumber }.forEach { ep ->
                    targets.add(
                        EpisodeTarget(
                            seasonNumber = seasonNum,
                            episodeNumber = ep.episodeNumber,
                            durationMs = (ep.runtimeMinutes ?: 45) * 60_000L
                        )
                    )
                }
            }
        }

        if (targets.isEmpty()) return@withContext 0

        val existingList = moviesDao.getHistoryListForTitle(resolved.compositeId, resolved.canonicalId)
        val existingByEp = existingList.mapNotNull { entry ->
            val se = entry.seasonNumber ?: return@mapNotNull null
            val ep = entry.episodeNumber ?: return@mapNotNull null
            (se to ep) to entry
        }.toMap()
        val now = nowMs()

        val toUpsert = ArrayList<MovieWatchHistoryEntity>(targets.size)
        targets.forEach { target ->
            val key = buildHistoryKey(resolved.providerId, resolved.id, target.seasonNumber, target.episodeNumber)
            val existing = existingByEp[target.seasonNumber to target.episodeNumber]
                ?: moviesDao.getWatchHistoryByKey(key)
            val effectiveDuration = when {
                target.durationMs > 0L -> target.durationMs
                existing != null && existing.durationMs > 0L -> existing.durationMs
                else -> 45 * 60_000L
            }
            val alreadyCompleted = existing?.isCompleted == true
            val newRewatchCount = when {
                isRewatch -> (existing?.rewatchCount ?: 0) + 1
                else -> existing?.rewatchCount ?: 0
            }
            if (!isRewatch && alreadyCompleted) {
                return@forEach
            }
            toUpsert += MovieWatchHistoryEntity(
                historyKey = existing?.historyKey ?: key,
                compositeId = existing?.compositeId ?: resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                episodeLabel = "S${target.seasonNumber} · E${target.episodeNumber}",
                seasonNumber = target.seasonNumber,
                episodeNumber = target.episodeNumber,
                posterUrl = resolved.posterUrl ?: existing?.posterUrl,
                backdropUrl = resolved.backdropUrl ?: existing?.backdropUrl,
                positionMs = effectiveDuration,
                durationMs = effectiveDuration,
                lastWatchedAt = now,
                canonicalId = resolved.canonicalId ?: existing?.canonicalId,
                isTrailer = false,
                isCompleted = true,
                completedAt = now,
                rewatchCount = newRewatchCount,
                hiddenFromContinueWatching = false,
                isHiddenTitle = false,
                progressState = com.laterbox.app.intelligence.model.PlaybackProgressState.EXPLICITLY_WATCHED.name,
                storyCompletedAt = existing?.storyCompletedAt ?: now,
                playbackCompletedAt = existing?.playbackCompletedAt ?: now,
                cumulativeWatchedMs = existing?.cumulativeWatchedMs ?: effectiveDuration
            )
        }
        if (toUpsert.isNotEmpty()) {
            moviesDao.upsertWatchHistoryBatch(toUpsert)
            toUpsert.forEach { clearSyncTombstone("movie_watch_history", it.historyKey) }
            runCatching { intelligenceDao?.clearAllCachedRecommendations() }
        }
        if (targets.isNotEmpty()) {
            val totalDurationMs = targets.sumOf { it.durationMs }.coerceAtLeast(45 * 60_000L)
            intelligenceSignalLogger?.logPlaybackMilestoneLocal(
                summary = resolved,
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.SERIES_COMPLETED,
                positionMs = totalDurationMs,
                durationMs = totalDurationMs,
                actualWatchDurationMs = totalDurationMs
            )
            intelligenceSignalLogger?.logWatchProgress(
                resolved,
                totalDurationMs,
                totalDurationMs,
                isCompleted = true,
                isRewatch = isRewatch,
                isManual = true
            )
        }
        targets.size
    }

    override suspend fun markUnwatched(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ) = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
            ?: mediaResolver.resolveCanonicalIdForProvider(resolvedProviderId, resolvedTitleId)
        fun resetEntry(entry: MovieWatchHistoryEntity): MovieWatchHistoryEntity = entry.copy(
            positionMs = 0L,
            isCompleted = false,
            completedAt = null,
            storyCompletedAt = null,
            playbackCompletedAt = null,
            progressState = com.laterbox.app.intelligence.model.PlaybackProgressState.NOT_STARTED.name,
            hiddenFromContinueWatching = false
        )
        if (seasonNumber == null && episodeNumber == null) {
            val resolvedComposite = "$resolvedProviderId:$resolvedTitleId"
            val rawComposite = "$providerId:$titleId"
            val affectedRows = buildList {
                addAll(moviesDao.getAllWatchHistoryForTitleSnapshot(resolvedComposite, cid))
                if (rawComposite != resolvedComposite) {
                    addAll(moviesDao.getAllWatchHistoryForTitleSnapshot(rawComposite, cid))
                }
            }.distinctBy { it.historyKey }
            if (affectedRows.isNotEmpty()) {
                moviesDao.upsertWatchHistoryBatch(affectedRows.map(::resetEntry))
            }
            runCatching { intelligenceDao?.clearAllCachedRecommendations() }
            return@withContext
        }
        val key = buildHistoryKey(resolvedProviderId, resolvedTitleId, seasonNumber, episodeNumber)
        val existing = moviesDao.getWatchHistoryByKey(key)
            ?: cid?.let {
                moviesDao.getWatchHistoryByCanonical(it, seasonNumber ?: 0, episodeNumber ?: 0)
            }
        if (existing != null) {
            moviesDao.upsertWatchHistory(resetEntry(existing))
        }
        runCatching { intelligenceDao?.clearAllCachedRecommendations() }
        Unit
    }

    override suspend fun restartFromBeginning(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ) = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val key = buildHistoryKey(resolvedProviderId, resolvedTitleId, seasonNumber, episodeNumber)
        val existing = moviesDao.getWatchHistoryByKey(key)
            ?: mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)?.let { cid ->
                moviesDao.getWatchHistoryByCanonical(cid, seasonNumber ?: 0, episodeNumber ?: 0)
            }
        if (existing != null) {
            moviesDao.resetSavedPositionPreservingCompletion(existing.historyKey, nowMs())
        }
    }

    override suspend fun removeFromContinueWatching(providerId: String, titleId: String) = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        moviesDao.setHiddenFromContinueWatching("$resolvedProviderId:$resolvedTitleId", cid, hidden = true)
        val summary = resolveSummaryForSignal(resolvedProviderId, resolvedTitleId, cid)
        if (summary != null) {
            intelligenceSignalLogger?.logContinueWatchingRemoved(summary)
        }
    }

    override suspend fun setTitleHidden(providerId: String, titleId: String, hidden: Boolean) {
        setTitleHiddenInternal(providerId, titleId, hidden, itemHint = null)
    }

    override suspend fun setTitleHidden(item: MovieTitleSummary, hidden: Boolean) {
        cacheSummaries(listOf(item))
        setTitleHiddenInternal(item.providerId, item.id, hidden, itemHint = item)
    }

    private suspend fun setTitleHiddenInternal(
        providerId: String,
        titleId: String,
        hidden: Boolean,
        itemHint: MovieTitleSummary?
    ) = withContext(ioDispatcher) {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val resolvedCompositeId = "$resolvedProviderId:$resolvedTitleId"
        val rawCompositeId = "$providerId:$titleId"
        val cid = itemHint?.canonicalId
            ?: mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
            ?: mediaResolver.resolveCanonicalIdForProvider(resolvedProviderId, resolvedTitleId)

        if (hidden) {
            val cached = itemHint
                ?: getCachedSummary(resolvedProviderId, resolvedTitleId)
                ?: getCachedSummary(providerId, titleId)
            val watchlistEntry = if (cached == null) {
                moviesDao.getWatchlistItem(resolvedCompositeId)
                    ?: moviesDao.getWatchlistItem(rawCompositeId)
                    ?: cid?.let { moviesDao.getWatchlistItemByCanonical(it) }
            } else null
            val recentEntry = if (cached == null && watchlistEntry == null) {
                moviesDao.getRecentlyViewedForTitle(resolvedCompositeId, cid)
                    ?: moviesDao.getRecentlyViewedForTitle(rawCompositeId, cid)
            } else null
            val historyEntry = if (cached == null && watchlistEntry == null && recentEntry == null) {
                moviesDao.getAnyHistoryForTitle(resolvedCompositeId, cid)
                    ?: moviesDao.getAnyHistoryForTitle(rawCompositeId, cid)
            } else null

            val resolvedKind = cached?.kind?.wireValue
                ?: watchlistEntry?.kind
                ?: recentEntry?.kind
                ?: historyEntry?.kind
                ?: MediaKind.MOVIE.wireValue
            val resolvedTitle = cached?.title
                ?: watchlistEntry?.title
                ?: recentEntry?.title
                ?: historyEntry?.title
                ?: resolvedTitleId
            val resolvedPoster = cached?.posterUrl
                ?: watchlistEntry?.posterUrl
                ?: recentEntry?.posterUrl
                ?: historyEntry?.posterUrl
            val mediaKey = cid ?: "$resolvedProviderId:$resolvedTitleId:$resolvedKind"

            moviesDao.upsertHiddenTitle(
                HiddenTitleEntity(
                    mediaKey = mediaKey,
                    compositeId = resolvedCompositeId,
                    providerId = resolvedProviderId,
                    titleId = resolvedTitleId,
                    canonicalId = cid,
                    kind = resolvedKind,
                    title = resolvedTitle,
                    posterUrl = resolvedPoster,
                    hiddenAt = nowMs()
                )
            )
            clearSyncTombstone("hidden_title", mediaKey)
            val signalSummary = cached ?: MovieTitleSummary(
                id = resolvedTitleId,
                providerId = resolvedProviderId,
                kind = MediaKind.fromWire(resolvedKind),
                title = resolvedTitle,
                posterUrl = resolvedPoster,
                genres = watchlistEntry?.genresCsv?.split(',')?.map { it.trim() }?.filter { it.isNotBlank() }
                    ?: recentEntry?.genresCsv?.split(',')?.map { it.trim() }?.filter { it.isNotBlank() }
                    ?: emptyList(),
                canonicalId = cid
            )
            intelligenceSignalLogger?.logMovieHidden(signalSummary)
        } else {
            val fallbackKind = itemHint?.kind?.wireValue ?: MediaKind.MOVIE.wireValue
            val mediaKey = cid ?: "$resolvedProviderId:$resolvedTitleId:$fallbackKind"
            val matchedHidden = LinkedHashSet<HiddenTitleEntity>().apply {
                addAll(moviesDao.getHiddenTitlesForTarget(mediaKey, resolvedCompositeId, cid, resolvedProviderId, resolvedTitleId))
                if (rawCompositeId != resolvedCompositeId) {
                    addAll(
                        moviesDao.getHiddenTitlesForTarget(
                            cid ?: "$providerId:$titleId:$fallbackKind",
                            rawCompositeId,
                            cid,
                            providerId,
                            titleId
                        )
                    )
                }
            }
            moviesDao.deleteHiddenTitle(
                mediaKey = mediaKey,
                compositeId = resolvedCompositeId,
                canonicalId = cid,
                providerId = resolvedProviderId,
                titleId = resolvedTitleId
            )
            if (rawCompositeId != resolvedCompositeId) {
                moviesDao.deleteHiddenTitle(
                    mediaKey = cid ?: "$providerId:$titleId:$fallbackKind",
                    compositeId = rawCompositeId,
                    canonicalId = cid,
                    providerId = providerId,
                    titleId = titleId
                )
            }
            moviesDao.setTitleHidden(resolvedCompositeId, cid, hidden = false)
            moviesDao.setHiddenFromContinueWatching(resolvedCompositeId, cid, hidden = false)
            val ts = nowMs()
            val tombstoneKeys = linkedSetOf<String>().apply {
                matchedHidden.forEach { if (it.mediaKey.isNotBlank()) add(it.mediaKey) }
                add(mediaKey)
            }
            val tombstones = tombstoneKeys.map { key ->
                com.laterbox.app.data.local.entity.SyncTombstoneEntity(
                    entityType = "hidden_title",
                    entityId = key,
                    deletedAtMs = ts,
                    payloadJson = org.json.JSONObject().apply {
                        put("mediaKey", key)
                        put("compositeId", resolvedCompositeId)
                        put("providerId", resolvedProviderId)
                        put("titleId", resolvedTitleId)
                        put("canonicalId", cid ?: org.json.JSONObject.NULL)
                    }.toString()
                )
            }
            if (tombstones.isNotEmpty()) {
                intelligenceDao?.upsertSyncTombstones(tombstones)
            }
        }
    }

    override suspend fun recordTrailerWatch(
        item: MovieTitleSummary,
        positionMs: Long,
        durationMs: Long
    ) = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        val key = "trailer:${resolved.providerId}:${resolved.id}"
        moviesDao.upsertWatchHistory(
            MovieWatchHistoryEntity(
                historyKey = key,
                compositeId = resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                episodeLabel = "Trailer",
                seasonNumber = null,
                episodeNumber = null,
                posterUrl = resolved.posterUrl,
                backdropUrl = resolved.backdropUrl ?: item.backdropUrl,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                lastWatchedAt = nowMs(),
                canonicalId = resolved.canonicalId,
                isTrailer = true
            )
        )
        clearSyncTombstone("movie_watch_history", key)
    }

    override suspend fun deleteViewingHistoryEntry(historyKey: String) = withContext(ioDispatcher) {
        moviesDao.deleteWatchHistoryEntry(historyKey)
        recordWatchHistoryDeletionTombstones(listOf(historyKey))
    }

    override suspend fun clearViewingHistory(trailersOnly: Boolean?) = withContext(ioDispatcher) {
        val affected = when (trailersOnly) {
            null -> moviesDao.getWatchHistorySnapshot(Int.MAX_VALUE)
            else -> moviesDao.getWatchHistoryByTrailerFlagSnapshot(trailersOnly)
        }
        when (trailersOnly) {
            null -> moviesDao.clearWatchHistory()
            else -> moviesDao.clearWatchHistoryByTrailerFlag(trailersOnly)
        }
        recordWatchHistoryDeletionTombstones(affected.map { it.historyKey })
    }

    override fun observeRecentlyViewed(limit: Int): Flow<List<MovieTitleSummary>> =
        moviesDao.observeRecentlyViewed(limit)
            .map { list -> list.map { it.toDomain() }.also { cacheSummaries(it) } }
            .distinctUntilChanged()
            .flowOn(defaultDispatcher)

    override suspend fun recordRecentlyViewed(item: MovieTitleSummary) = withContext(ioDispatcher) {
        if (item.id.isBlank() || item.providerId.isBlank()) return@withContext
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        moviesDao.upsertRecentlyViewed(
            MovieRecentlyViewedEntity(
                mediaKey = resolved.stableMediaKey,
                compositeId = resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                canonicalId = resolved.canonicalId,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                posterUrl = resolved.posterUrl,
                backdropUrl = resolved.backdropUrl,
                releaseYear = resolved.releaseYear,
                rating = resolved.rating,
                genresCsv = resolved.genres.joinToString(","),
                sourceBadge = resolved.sourceBadge.name,
                isPlayableHint = resolved.isPlayableHint,
                viewedAt = nowMs()
            )
        )
        intelligenceSignalLogger?.logDetailOpened(resolved)
    }

    override suspend fun removeRecentlyViewed(providerId: String, titleId: String) = withContext(ioDispatcher) {
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val concrete = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val compositeId = "$providerId:$titleId"
        moviesDao.deleteRecentlyViewed(
            mediaKey = cid ?: compositeId,
            compositeId = compositeId,
            canonicalId = cid ?: compositeId,
            providerId = providerId,
            titleId = titleId
        )
        if (concrete.first != providerId || concrete.second != titleId) {
            val concreteComposite = "${concrete.first}:${concrete.second}"
            moviesDao.deleteRecentlyViewed(
                mediaKey = cid ?: concreteComposite,
                compositeId = concreteComposite,
                canonicalId = cid ?: concreteComposite,
                providerId = concrete.first,
                titleId = concrete.second
            )
        }
    }

    override suspend fun clearRecentlyViewed() = withContext(ioDispatcher) {
        moviesDao.clearRecentlyViewed()
    }

    override fun observeCollectionIdsForMedia(providerId: String, titleId: String): Flow<List<Long>> = flow {
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val compositeId = "$providerId:$titleId"
        emitAll(moviesDao.observeCollectionIdsForMedia(cid ?: compositeId, compositeId))
    }.flowOn(ioDispatcher)

    override fun observeMediaInCollection(collectionId: Long): Flow<List<CollectionMediaItem>> =
        moviesDao.observeMediaInCollection(collectionId).map { refs ->
            refs.map { it.toDomain() }.also { items -> cacheSummaries(items.map { m -> m.summary }) }
        }.flowOn(defaultDispatcher)

    override suspend fun addMediaToCollection(item: MovieTitleSummary, collectionId: Long) = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        moviesDao.upsertMediaCollectionCrossRef(
            MediaCollectionCrossRef(
                mediaKey = resolved.stableMediaKey,
                collectionId = collectionId,
                compositeId = resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                canonicalId = resolved.canonicalId,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                posterUrl = resolved.posterUrl,
                backdropUrl = resolved.backdropUrl,
                releaseYear = resolved.releaseYear,
                rating = resolved.rating,
                genresCsv = resolved.genres.joinToString(","),
                sourceBadge = resolved.sourceBadge.name,
                isPlayableHint = resolved.isPlayableHint,
                addedAt = nowMs()
            )
        )
        intelligenceSignalLogger?.logMediaAddedToCollection(resolved)
        Unit
    }

    override suspend fun removeMediaFromCollection(item: MovieTitleSummary, collectionId: Long) = withContext(ioDispatcher) {
        val cid = item.canonicalId ?: mediaResolver.resolveCanonicalIdForProvider(item.providerId, item.id)
        moviesDao.removeMediaFromCollection(cid ?: item.compositeId, item.compositeId, collectionId)
    }

    override suspend fun getSeriesPreferences(providerId: String, titleId: String): SeriesPreferences? = withContext(ioDispatcher) {
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val key = cid ?: "$providerId:$titleId"
        moviesDao.getSeriesPreferences(key)?.toDomain()
            ?: moviesDao.getSeriesPreferences("$providerId:$titleId")?.toDomain()
    }

    override fun observeSeriesPreferences(providerId: String, titleId: String): Flow<SeriesPreferences?> = flow {
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val key = cid ?: "$providerId:$titleId"
        emitAll(moviesDao.observeSeriesPreferences(key).map { it?.toDomain() })
    }.flowOn(ioDispatcher)

    override suspend fun saveSeriesAudioPreference(
        providerId: String,
        titleId: String,
        language: String?,
        label: String?
    ) = withContext(ioDispatcher) {
        val key = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId) ?: "$providerId:$titleId"
        val current = moviesDao.getSeriesPreferences(key) ?: MovieSeriesPreferencesEntity(
            mediaKey = key,
            updatedAt = nowMs()
        )
        moviesDao.upsertSeriesPreferences(
            current.copy(
                preferredAudioLanguage = language,
                preferredAudioLabel = label,
                updatedAt = nowMs()
            )
        )
    }

    override suspend fun saveSeriesSubtitlePreference(
        providerId: String,
        titleId: String,
        language: String?,
        label: String?,
        disabled: Boolean
    ) = withContext(ioDispatcher) {
        val key = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId) ?: "$providerId:$titleId"
        val current = moviesDao.getSeriesPreferences(key) ?: MovieSeriesPreferencesEntity(
            mediaKey = key,
            updatedAt = nowMs()
        )
        moviesDao.upsertSeriesPreferences(
            current.copy(
                preferredSubtitleLanguage = language,
                preferredSubtitleLabel = label,
                subtitlesDisabled = disabled,
                updatedAt = nowMs()
            )
        )
    }

    private suspend fun upsertSeriesMuteAcrossAliases(
        providerId: String,
        titleId: String,
        muted: Boolean
    ): String? {
        val (resolvedPid, resolvedTid) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
            ?: mediaResolver.resolveCanonicalIdForProvider(resolvedPid, resolvedTid)
        val linkedKeys = buildList {
            addAll(mediaResolver.getLinksForTitle(providerId, titleId).map { "${it.providerId}:${it.providerTitleId}" })
            if (resolvedPid != providerId || resolvedTid != titleId) {
                addAll(mediaResolver.getLinksForTitle(resolvedPid, resolvedTid).map { "${it.providerId}:${it.providerTitleId}" })
            }
        }
        val targetKeys = buildSet {
            if (!cid.isNullOrBlank()) add(cid)
            add("$providerId:$titleId")
            add("$resolvedPid:$resolvedTid")
            addAll(linkedKeys)
        }
        val ts = nowMs()
        val template = targetKeys.firstNotNullOfOrNull { moviesDao.getSeriesPreferences(it) }
        for (targetKey in targetKeys) {
            val current = moviesDao.getSeriesPreferences(targetKey) ?: MovieSeriesPreferencesEntity(
                mediaKey = targetKey,
                preferredAudioLanguage = template?.preferredAudioLanguage,
                preferredAudioLabel = template?.preferredAudioLabel,
                preferredSubtitleLanguage = template?.preferredSubtitleLanguage,
                preferredSubtitleLabel = template?.preferredSubtitleLabel,
                subtitlesDisabled = template?.subtitlesDisabled ?: false,
                updatedAt = ts
            )
            moviesDao.upsertSeriesPreferences(
                current.copy(
                    remindersMuted = muted,
                    updatedAt = ts
                )
            )
        }
        return cid
    }

    override suspend fun setSeriesRemindersMuted(providerId: String, titleId: String, muted: Boolean) = withContext(ioDispatcher) {
        val cid = upsertSeriesMuteAcrossAliases(providerId, titleId, muted)
        val summary = resolveSummaryForSignal(providerId, titleId, cid)
        if (summary != null) {
            intelligenceSignalLogger?.logSeriesMuted(summary, muted)
        }
    }

    override fun observeOfflineAvailability(): Flow<List<OfflineMediaMatch>> {
        val dao = downloadedAssetDao ?: return flowOf(emptyList())
        return dao.observeAvailableOfflineMovieAssets().map { assets ->
            val identityCache = HashMap<Pair<String, String>, Pair<String?, Set<String>>>()
            assets.mapNotNull { asset ->
                val isReachable = localMediaUriResolver == null ||
                    localMediaUriResolver.invoke(asset.localPath) != null
                if (!isReachable) return@mapNotNull null
                val ref = asset.sourceRef?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val parts = ref.split("|")
                val pId = parts.getOrNull(0)?.trim().orEmpty()
                val tId = parts.getOrNull(1)?.trim().orEmpty()
                val se = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 }
                val ep = parts.getOrNull(3)?.toIntOrNull()?.takeIf { it > 0 }
                val (cid, aliases) = if (pId.isNotBlank() && tId.isNotBlank()) {
                    identityCache.getOrPut(pId to tId) {
                        val resolvedCid = mediaResolver.resolveCanonicalIdForProvider(pId, tId)
                        val linked = mediaResolver.getLinksForTitle(pId, tId)
                        val aliasSet = buildSet {
                            add("${pId.lowercase(Locale.US)}|${tId.lowercase(Locale.US)}")
                            linked.forEach { link ->
                                add("${link.providerId.trim().lowercase(Locale.US)}|${link.providerTitleId.trim().lowercase(Locale.US)}")
                            }
                        }
                        resolvedCid to aliasSet
                    }
                } else {
                    null to emptySet()
                }
                OfflineMediaMatch(
                    assetId = asset.id,
                    sourceRef = ref,
                    localPath = asset.localPath,
                    qualityLabel = asset.qualityLabel ?: parts.getOrNull(4)?.takeIf { it.isNotBlank() },
                    fileSizeBytes = asset.fileSize,
                    seasonNumber = se,
                    episodeNumber = ep,
                    canonicalId = cid,
                    aliasTitleKeys = aliases
                )
            }
        }.flowOn(ioDispatcher)
    }

    override suspend fun reconcileOfflineAssetsExist() = withContext(ioDispatcher) {
        val dao = downloadedAssetDao ?: return@withContext
        val resolver = localMediaUriResolver ?: return@withContext
        val assets = dao.getAvailableOfflineMovieAssetsSnapshot()
        for (asset in assets) {
            if (resolver.invoke(asset.localPath) == null) {
                dao.deleteAssetById(asset.id)
            }
        }
    }

    override fun observeTitleCompleted(providerId: String, titleId: String): Flow<Boolean> = flow {
        val (resolvedProviderId, resolvedTitleId) = mediaResolver.resolveConcreteTarget(providerId, titleId, preferPlayable = false)
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
            ?: mediaResolver.resolveCanonicalIdForProvider(resolvedProviderId, resolvedTitleId)
        val compositeId = "$resolvedProviderId:$resolvedTitleId"
        emitAll(
            moviesDao.observeHistoryForTitle(compositeId, cid).map { entries ->
                val nonTrailer = entries.filter { !it.isTrailer && !it.isHiddenTitle }
                if (nonTrailer.isEmpty()) return@map false
                val cachedSummary = getCachedSummary(resolvedProviderId, resolvedTitleId)
                    ?: getCachedSummary(providerId, titleId)
                val kind = cachedSummary?.kind
                    ?: MediaKind.fromWire(nonTrailer.first().kind)
                if (!kind.isEpisodic) {
                    com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver.evaluateMovieEntities(
                        mediaKey = cid ?: compositeId,
                        title = cachedSummary?.title ?: nonTrailer.first().title,
                        kind = kind,
                        entries = nonTrailer
                    ).isCompleted
                } else {
                    val details = moviesDao.getCacheEntry("details:$resolvedProviderId:$resolvedTitleId")
                        ?.let { com.laterbox.app.movies.data.local.MoviesCacheJsonCodec.decodeDetails(it.payloadJson) }
                        ?: moviesDao.getCacheEntry("details:$providerId:$titleId")
                            ?.let { com.laterbox.app.movies.data.local.MoviesCacheJsonCodec.decodeDetails(it.payloadJson) }
                    val seasons = details?.seasons.orEmpty()
                    com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver.evaluateSeriesEntities(
                        mediaKey = cid ?: compositeId,
                        title = cachedSummary?.title ?: nonTrailer.first().title,
                        kind = kind,
                        seasons = seasons,
                        entries = nonTrailer
                    ).isCompleted
                }
            }
        )
    }.flowOn(ioDispatcher)

    private suspend fun findOfflineEpisodeAssets(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): List<OfflineMediaMatch> = withContext(ioDispatcher) {
        val dao = downloadedAssetDao ?: return@withContext emptyList()
        val se = seasonNumber ?: 0
        val ep = episodeNumber ?: 0
        val linked = mediaResolver.getLinksForTitle(providerId, titleId)
        val candidatePairs = buildList {
            add(providerId to titleId)
            linked.forEach { link -> add(link.providerId to link.providerTitleId) }
        }.distinct()

        val allVerified = mutableListOf<Pair<com.laterbox.app.media.data.db.entity.DownloadedAssetEntity, OfflineMediaMatch>>()
        for ((pId, tId) in candidatePairs) {
            val prefix = "${pId.trim()}|${tId.trim()}|$se|$ep|"
            val matches = dao.findAvailableBySourceRefPrefix(prefix)
            matches.forEach { asset ->
                val isReachable = localMediaUriResolver == null ||
                    localMediaUriResolver.invoke(asset.localPath) != null
                if (!isReachable) return@forEach
                val ref = asset.sourceRef.orEmpty()
                val parts = ref.split("|")
                val quality = asset.qualityLabel ?: parts.getOrNull(4)?.takeIf { it.isNotBlank() }
                allVerified.add(
                    asset to OfflineMediaMatch(
                        assetId = asset.id,
                        sourceRef = ref,
                        localPath = asset.localPath,
                        qualityLabel = quality,
                        fileSizeBytes = asset.fileSize,
                        seasonNumber = se.takeIf { it > 0 },
                        episodeNumber = ep.takeIf { it > 0 }
                    )
                )
            }
        }
        allVerified
            .distinctBy { it.first.id }
            .sortedWith(
                compareByDescending<Pair<com.laterbox.app.media.data.db.entity.DownloadedAssetEntity, OfflineMediaMatch>> {
                    parseHeightFromQuality(it.second.qualityLabel)
                }.thenByDescending { it.first.createdAt }
            )
            .map { it.second }
    }

    override suspend fun findOfflineEpisodeAsset(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): OfflineMediaMatch? = findOfflineEpisodeAssets(providerId, titleId, seasonNumber, episodeNumber).firstOrNull()

    override fun observeActiveViewingReminders(): Flow<List<ViewingReminderItem>> =
        moviesDao.observeActiveViewingReminders()
            .map { list -> list.map { it.toDomain() } }
            .flowOn(defaultDispatcher)

    override fun observeViewingReminderForTitle(providerId: String, titleId: String): Flow<ViewingReminderItem?> = flow {
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val compositeId = "$providerId:$titleId"
        emitAll(moviesDao.observeViewingReminderForTitle(cid ?: compositeId, compositeId).map { it?.toDomain() })
    }.flowOn(ioDispatcher)

    override suspend fun scheduleViewingReminder(
        item: MovieTitleSummary,
        triggerAtMillis: Long,
        note: String?,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Unit = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        val now = nowMs()
        val key = resolved.stableMediaKey
        val existing = moviesDao.getViewingReminderByMediaKey(key)
        moviesDao.upsertViewingReminder(
            MovieViewingReminderEntity(
                mediaKey = key,
                compositeId = resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                canonicalId = resolved.canonicalId,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                posterUrl = resolved.posterUrl,
                note = note?.trim()?.takeIf { it.isNotBlank() },
                triggerAtMillis = triggerAtMillis,
                isDismissed = false,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
        )
        intelligenceSignalLogger?.logReminderChange(resolved, added = true)
    }

    override suspend fun dismissViewingReminder(providerId: String, titleId: String): Unit = withContext(ioDispatcher) {
        val cid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val compositeId = "$providerId:$titleId"
        moviesDao.dismissViewingReminder(cid ?: compositeId, compositeId, nowMs())
        val summary = resolveSummaryForSignal(providerId, titleId, cid)
        if (summary != null) {
            intelligenceSignalLogger?.logReminderChange(summary, added = false)
        }
    }

    override fun observeRecentSearches(limit: Int): Flow<List<String>> =
        moviesDao.observeRecentSearches((limit * 2).coerceAtLeast(limit))
            .map { queries ->
                queries
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinctBy { it.lowercase(Locale.US) }
                    .take(limit)
            }
            .flowOn(ioDispatcher)

    override suspend fun recordSearchQuery(query: String) = withContext(ioDispatcher) {
        val clean = query.trim().replace(Regex("\\s+"), " ")
        if (clean.length < 2) return@withContext
        moviesDao.upsertSearchQuery(
            MovieSearchHistoryEntity(query = clean, searchedAt = nowMs())
        )
        intelligenceSignalLogger?.logSearch(
            surfaceScope = com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.MOVIES,
            query = clean
        )
    }

    override suspend fun clearSearchHistory() = withContext(ioDispatcher) {
        moviesDao.clearSearchHistory()
    }

    override suspend fun getProviderLinks(providerId: String, titleId: String): List<ProviderLinkRecord> = withContext(ioDispatcher) {
        mediaResolver.getLinksForTitle(providerId, titleId)
    }

    override suspend fun unlinkProviderTitle(providerId: String, titleId: String): String? = withContext(ioDispatcher) {
        registeredCanonicalCache.remove("$providerId:$titleId")
        mediaResolver.unlinkProviderTitle(providerId, titleId)
    }

    override fun observeAllTitleFeedback(): Flow<List<com.laterbox.app.data.local.entity.TitleFeedbackEntity>> =
        userUnderstandingRepository?.observeAllTitleFeedback() ?: flowOf(emptyList())

    override fun observeTitleReaction(
        providerId: String,
        titleId: String,
        canonicalId: String?
    ): Flow<com.laterbox.app.data.local.entity.TitleReaction?> = flow {
        val repo = userUnderstandingRepository
        if (repo == null) {
            emit(null)
            return@flow
        }
        val resolvedCid = canonicalId?.takeIf { it.isNotBlank() }
            ?: mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val compositeId = "$providerId:$titleId"
        val mediaKey = resolvedCid ?: compositeId
        emitAll(
            repo.observeTitleReaction(mediaKey = mediaKey, compositeId = compositeId).map { entity ->
                entity?.reaction?.let { raw ->
                    runCatching { com.laterbox.app.data.local.entity.TitleReaction.valueOf(raw) }.getOrNull()
                }
            }
        )
    }.flowOn(ioDispatcher)

    override suspend fun setTitleReaction(
        item: MovieTitleSummary,
        reaction: com.laterbox.app.data.local.entity.TitleReaction?,
        recordSignal: Boolean
    ) = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        if (recordSignal && intelligenceSignalLogger != null) {
            intelligenceSignalLogger.logTitleFeedback(resolved, reaction)
        } else {
            userUnderstandingRepository?.setTitleReaction(resolved, reaction, nowMs())
        }
        Unit
    }

    override fun observePlaybackReaction(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Flow<com.laterbox.app.data.local.entity.TitleReaction?> = kotlinx.coroutines.flow.flow {
        val repo = userUnderstandingRepository
        if (repo == null) {
            emit(null)
            return@flow
        }
        val compositeId = "$providerId:$titleId"
        val resolvedCid = mediaResolver.resolveCanonicalIdForProvider(providerId, titleId)
        val baseMediaKey = resolvedCid ?: compositeId
        if (seasonNumber != null && episodeNumber != null) {
            val epKey = "${baseMediaKey}:s${seasonNumber}:e${episodeNumber}"
            val epCompositeId = "${compositeId}:s${seasonNumber}:e${episodeNumber}"
            emitAll(
                repo.observeEpisodeReaction(epKey, epCompositeId).map { entity ->
                    entity?.reaction?.let { raw ->
                        runCatching { com.laterbox.app.data.local.entity.TitleReaction.valueOf(raw) }.getOrNull()
                    }
                }
            )
        } else {
            emitAll(
                repo.observeTitleReaction(mediaKey = baseMediaKey, compositeId = compositeId).map { entity ->
                    entity?.reaction?.let { raw ->
                        runCatching { com.laterbox.app.data.local.entity.TitleReaction.valueOf(raw) }.getOrNull()
                    }
                }
            )
        }
    }.flowOn(ioDispatcher)

    override suspend fun setPlaybackReaction(
        item: MovieTitleSummary,
        reaction: com.laterbox.app.data.local.entity.TitleReaction?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        positionMs: Long?,
        durationMs: Long?
    ) = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        if (intelligenceSignalLogger != null) {
            intelligenceSignalLogger.logPlaybackFeedback(
                item = resolved,
                reaction = reaction,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                positionMs = positionMs,
                durationMs = durationMs
            )
        } else if (seasonNumber != null && episodeNumber != null) {
            userUnderstandingRepository?.setEpisodeReaction(resolved, seasonNumber, episodeNumber, reaction, nowMs())
        } else {
            userUnderstandingRepository?.setTitleReaction(resolved, reaction, nowMs())
        }
        Unit
    }

    override suspend fun logPlaybackStarted(item: MovieTitleSummary) =
        logPlaybackStarted(item, audioTrackLanguage = null, subtitleLanguage = null, isDub = null, seasonNumber = null, episodeNumber = null)

    override suspend fun logPlaybackStarted(
        item: MovieTitleSummary,
        audioTrackLanguage: String?,
        subtitleLanguage: String?,
        isDub: Boolean?,
        seasonNumber: Int?,
        episodeNumber: Int?
    ) = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        intelligenceSignalLogger?.logPlaybackStarted(
            item = resolved,
            audioTrackLanguage = audioTrackLanguage,
            subtitleLanguage = subtitleLanguage,
            isDub = isDub,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber
        )
        Unit
    }

    override suspend fun logEarlyPlaybackExit(item: MovieTitleSummary) = withContext(ioDispatcher) {
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        intelligenceSignalLogger?.logEarlyPlaybackExit(resolved)
        Unit
    }

    override suspend fun toggleWatchlistWithSignalPolicy(item: MovieTitleSummary, recordSignal: Boolean): Boolean = withContext(ioDispatcher) {
        if (recordSignal) return@withContext toggleWatchlist(item)
        val resolved = mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        val cid = resolved.canonicalId
        val existing = moviesDao.getWatchlistItem(resolved.compositeId)
            ?: cid?.let { moviesDao.getWatchlistItemByCanonical(it) }
        if (existing != null) {
            moviesDao.deleteWatchlistItem(existing.compositeId)
            cid?.let { moviesDao.deleteWatchlistItemsByCanonical(it) }
            recordWatchlistRemovalTombstones(existing.compositeId, existing.canonicalId, resolved.compositeId, cid)
            false
        } else {
            moviesDao.insertWatchlistItem(resolved.toWatchlistEntity(nowMs()))
            clearSyncTombstone("movie_watchlist", resolved.compositeId)
            true
        }
    }

    override suspend fun markWatchedWithSignalPolicy(
        item: MovieTitleSummary,
        durationMs: Long,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeLabel: String?,
        isRewatch: Boolean,
        recordSignal: Boolean
    ): Unit = withContext(ioDispatcher) {
        if (recordSignal) {
            markWatched(
                item = item,
                durationMs = durationMs,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeLabel = episodeLabel,
                isRewatch = isRewatch
            )
            return@withContext
        }
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        val hasPositiveEpisode = seasonNumber != null && episodeNumber != null && seasonNumber > 0 && episodeNumber > 0
        if (resolved.kind.isEpisodic && !hasPositiveEpisode) {
            return@withContext
        }
        val key = buildHistoryKey(resolved.providerId, resolved.id, seasonNumber, episodeNumber)
        val existing = moviesDao.getWatchHistoryByKey(key)
            ?: resolved.canonicalId?.let { moviesDao.getWatchHistoryByCanonical(it, seasonNumber ?: 0, episodeNumber ?: 0) }
        val now = nowMs()
        val effectiveDuration = when {
            durationMs > 0L -> durationMs
            existing != null && existing.durationMs > 0L -> existing.durationMs
            resolved.durationMinutes != null && resolved.durationMinutes > 0 -> resolved.durationMinutes * 60_000L
            else -> 1_000L
        }
        val alreadyCompleted = existing?.isCompleted == true
        val newRewatchCount = if (isRewatch || alreadyCompleted) (existing?.rewatchCount ?: 0) + 1 else (existing?.rewatchCount ?: 0)
        val persistedHistoryKey = existing?.historyKey ?: key
        moviesDao.upsertWatchHistory(
            MovieWatchHistoryEntity(
                historyKey = persistedHistoryKey,
                compositeId = existing?.compositeId ?: resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                episodeLabel = episodeLabel ?: existing?.episodeLabel,
                seasonNumber = seasonNumber ?: existing?.seasonNumber,
                episodeNumber = episodeNumber ?: existing?.episodeNumber,
                posterUrl = resolved.posterUrl ?: existing?.posterUrl,
                backdropUrl = resolved.backdropUrl ?: existing?.backdropUrl,
                positionMs = effectiveDuration,
                durationMs = effectiveDuration,
                lastWatchedAt = now,
                canonicalId = resolved.canonicalId ?: existing?.canonicalId,
                isTrailer = false,
                isCompleted = true,
                completedAt = now,
                rewatchCount = newRewatchCount,
                hiddenFromContinueWatching = false,
                isHiddenTitle = false,
                progressState = com.laterbox.app.intelligence.model.PlaybackProgressState.EXPLICITLY_WATCHED.name,
                storyCompletedAt = existing?.storyCompletedAt ?: now,
                playbackCompletedAt = existing?.playbackCompletedAt ?: now,
                cumulativeWatchedMs = existing?.cumulativeWatchedMs ?: effectiveDuration
            )
        )
        clearSyncTombstone("movie_watch_history", persistedHistoryKey)
        runCatching { intelligenceDao?.clearAllCachedRecommendations() }
    }

    override suspend fun scheduleViewingReminderWithSignalPolicy(
        item: MovieTitleSummary,
        triggerAtMillis: Long,
        note: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        recordSignal: Boolean
    ) = withContext(ioDispatcher) {
        if (recordSignal) {
            scheduleViewingReminder(item, triggerAtMillis, note, seasonNumber, episodeNumber)
            return@withContext
        }
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        val now = nowMs()
        val key = resolved.stableMediaKey
        val existing = moviesDao.getViewingReminderByMediaKey(key)
        moviesDao.upsertViewingReminder(
            MovieViewingReminderEntity(
                mediaKey = key,
                compositeId = resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                canonicalId = resolved.canonicalId,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                posterUrl = resolved.posterUrl,
                note = note?.trim()?.takeIf { it.isNotBlank() },
                triggerAtMillis = triggerAtMillis,
                isDismissed = false,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now
            )
        )
    }

    override suspend fun addMediaToCollectionWithSignalPolicy(
        item: MovieTitleSummary,
        collectionId: Long,
        recordSignal: Boolean
    ) = withContext(ioDispatcher) {
        if (recordSignal) {
            addMediaToCollection(item, collectionId)
            return@withContext
        }
        val resolved = if (item.canonicalId != null) item else mediaResolver.resolveOrRegister(item)
        cacheSummaries(listOf(resolved))
        moviesDao.upsertMediaCollectionCrossRef(
            MediaCollectionCrossRef(
                mediaKey = resolved.stableMediaKey,
                collectionId = collectionId,
                compositeId = resolved.compositeId,
                providerId = resolved.providerId,
                titleId = resolved.id,
                canonicalId = resolved.canonicalId,
                kind = resolved.kind.wireValue,
                title = resolved.title,
                posterUrl = resolved.posterUrl,
                backdropUrl = resolved.backdropUrl,
                releaseYear = resolved.releaseYear,
                rating = resolved.rating,
                genresCsv = resolved.genres.joinToString(","),
                sourceBadge = resolved.sourceBadge.name,
                isPlayableHint = resolved.isPlayableHint,
                addedAt = nowMs()
            )
        )
        Unit
    }

    override suspend fun setSeriesRemindersMutedWithSignalPolicy(
        providerId: String,
        titleId: String,
        muted: Boolean,
        recordSignal: Boolean
    ) = withContext(ioDispatcher) {
        if (recordSignal) {
            setSeriesRemindersMuted(providerId, titleId, muted)
            return@withContext
        }
        upsertSeriesMuteAcrossAliases(providerId, titleId, muted)
        Unit
    }

    private suspend fun resolveSummaryForSignal(
        providerId: String,
        titleId: String,
        canonicalId: String?
    ): MovieTitleSummary? {
        getCachedSummary(providerId, titleId)?.let { return it }
        val compositeId = "$providerId:$titleId"
        moviesDao.getWatchlistItem(compositeId)?.toDomain()?.let { return it }
        if (canonicalId != null) {
            moviesDao.getWatchlistItemByCanonical(canonicalId)?.toDomain()?.let { return it }
        }
        moviesDao.getRecentlyViewedForTitle(compositeId, canonicalId)?.toDomain()?.let { return it }
        val history = moviesDao.getAnyHistoryForTitle(compositeId, canonicalId) ?: return null
        return MovieTitleSummary(
            id = history.titleId,
            providerId = history.providerId,
            kind = MediaKind.fromWire(history.kind),
            title = history.title,
            posterUrl = history.posterUrl,
            backdropUrl = history.backdropUrl,
            canonicalId = history.canonicalId
        )
    }

    private suspend fun registerSummariesCanonical(items: List<MovieTitleSummary>): List<MovieTitleSummary> {
        if (items.isEmpty()) return items
        cacheSummaries(items)

        val uncached = items.filter { item ->
            item.id.isNotBlank() &&
                item.providerId.isNotBlank() &&
                registeredCanonicalCache[item.compositeId] == null
        }
        if (uncached.isNotEmpty()) {
            val resolvedBatch = mediaResolver.resolveOrRegisterBatch(uncached)
            cacheSummaries(resolvedBatch)
        }

        val finalItems = items.map { item ->
            val cachedCid = registeredCanonicalCache[item.compositeId]
            if (cachedCid != null && cachedCid != item.canonicalId) {
                item.copy(canonicalId = cachedCid)
            } else {
                item
            }
        }
        cacheSummaries(finalItems)
        return finalItems
    }

    private suspend fun registerFeedCanonical(feed: MoviesHomeFeed): MoviesHomeFeed {
        // Batch all uncached summaries across banners + every section into a single Room scan/write transaction
        // instead of repeating full-table scans once per section.
        val allItems = buildList(feed.featuredBanners.size + feed.sections.sumOf { it.items.size }) {
            addAll(feed.featuredBanners)
            feed.sections.forEach { addAll(it.items) }
        }
        if (allItems.isNotEmpty()) {
            cacheSummaries(allItems)
            val uncached = allItems.filter { item ->
                item.id.isNotBlank() &&
                    item.providerId.isNotBlank() &&
                    registeredCanonicalCache[item.compositeId] == null
            }
            if (uncached.isNotEmpty()) {
                val resolvedBatch = mediaResolver.resolveOrRegisterBatch(uncached)
                cacheSummaries(resolvedBatch)
            }
        }
        val registeredBanners = MovieBoxPriorityDeduplicator.deduplicateSummariesPreferringMovieBox(
            registerSummariesCanonical(feed.featuredBanners)
        )
        val registeredSections = feed.sections.map { section ->
            section.copy(
                items = MovieBoxPriorityDeduplicator.deduplicateSummariesPreferringMovieBox(
                    registerSummariesCanonical(section.items)
                )
            )
        }
        return feed.copy(
            featuredBanners = registeredBanners,
            sections = registeredSections
        )
    }

    internal fun buildMovieBoxHomeCacheKey(baseUrl: String): String {
        val normalized = baseUrl.trim().trimEnd('/').lowercase()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }
        return "home_feed:moviebox:$digest"
    }

    private fun buildHistoryKey(
        providerId: String,
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): String = "$providerId:$titleId:${seasonNumber ?: 0}:${episodeNumber ?: 0}"

    private fun parseHeightFromQuality(quality: String?): Int {
        if (quality.isNullOrBlank()) return 720
        val match = Regex("(\\d{3,4})").find(quality)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 720
    }

    private fun <T> interleaveLists(lists: List<List<T>>): List<T> {
        if (lists.isEmpty()) return emptyList()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        return buildList {
            for (i in 0 until maxLen) {
                for (list in lists) {
                    if (i < list.size) add(list[i])
                }
            }
        }
    }

    private fun MovieWatchlistEntity.toDomain(): MovieTitleSummary = MovieTitleSummary(
        id = titleId,
        providerId = providerId,
        kind = MediaKind.fromWire(kind),
        title = title,
        releaseYear = releaseYear,
        rating = rating,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        genres = genresCsv.split(",").map { it.trim() }.filter { it.isNotBlank() },
        summary = summary,
        sourceBadge = DataSourceBadge.fromName(sourceBadge),
        isPlayableHint = isPlayableHint,
        canonicalId = canonicalId
    )

    private fun MovieTitleSummary.toWatchlistEntity(addedAt: Long): MovieWatchlistEntity = MovieWatchlistEntity(
        compositeId = compositeId,
        providerId = providerId,
        titleId = id,
        kind = kind.wireValue,
        title = title,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        releaseYear = releaseYear,
        rating = rating,
        genresCsv = genres.joinToString(","),
        summary = summary,
        sourceBadge = sourceBadge.name,
        isPlayableHint = isPlayableHint,
        addedAt = addedAt,
        canonicalId = canonicalId
    )

    private fun MovieWatchHistoryEntity.toDomain(): WatchHistoryItem = WatchHistoryItem(
        compositeId = compositeId,
        providerId = providerId,
        titleId = titleId,
        kind = MediaKind.fromWire(kind),
        title = title,
        episodeLabel = episodeLabel,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        positionMs = positionMs,
        durationMs = durationMs,
        lastWatchedAt = lastWatchedAt,
        historyKey = historyKey,
        isTrailer = isTrailer,
        canonicalId = canonicalId,
        isCompleted = isCompleted,
        completedAt = completedAt,
        rewatchCount = rewatchCount,
        hiddenFromContinueWatching = hiddenFromContinueWatching,
        isHiddenTitle = isHiddenTitle,
        progressState = com.laterbox.app.intelligence.model.PlaybackProgressState.fromWire(progressState),
        storyCompletedAt = storyCompletedAt,
        playbackCompletedAt = playbackCompletedAt,
        cumulativeWatchedMs = cumulativeWatchedMs
    )

    private fun MovieRecentlyViewedEntity.toDomain(): MovieTitleSummary = MovieTitleSummary(
        id = titleId,
        providerId = providerId,
        kind = MediaKind.fromWire(kind),
        title = title,
        releaseYear = releaseYear,
        rating = rating,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        genres = genresCsv.split(",").map { it.trim() }.filter { it.isNotBlank() },
        sourceBadge = DataSourceBadge.fromName(sourceBadge),
        isPlayableHint = isPlayableHint,
        canonicalId = canonicalId
    )

    private fun MediaCollectionCrossRef.toDomain(): CollectionMediaItem = CollectionMediaItem(
        collectionId = collectionId,
        mediaKey = mediaKey,
        summary = MovieTitleSummary(
            id = titleId,
            providerId = providerId,
            kind = MediaKind.fromWire(kind),
            title = title,
            releaseYear = releaseYear,
            rating = rating,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            genres = genresCsv.split(",").map { it.trim() }.filter { it.isNotBlank() },
            sourceBadge = DataSourceBadge.fromName(sourceBadge),
            isPlayableHint = isPlayableHint,
            canonicalId = canonicalId
        ),
        addedAt = addedAt
    )

    private fun MovieSeriesPreferencesEntity.toDomain(): SeriesPreferences = SeriesPreferences(
        mediaKey = mediaKey,
        preferredAudioLanguage = preferredAudioLanguage,
        preferredAudioLabel = preferredAudioLabel,
        preferredSubtitleLanguage = preferredSubtitleLanguage,
        preferredSubtitleLabel = preferredSubtitleLabel,
        subtitlesDisabled = subtitlesDisabled,
        remindersMuted = remindersMuted,
        updatedAt = updatedAt
    )

    private fun MovieViewingReminderEntity.toDomain(): ViewingReminderItem = ViewingReminderItem(
        mediaKey = mediaKey,
        compositeId = compositeId,
        providerId = providerId,
        titleId = titleId,
        canonicalId = canonicalId,
        kind = MediaKind.fromWire(kind),
        title = title,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        posterUrl = posterUrl,
        note = note,
        triggerAtMillis = triggerAtMillis,
        isDismissed = isDismissed
    )

    private fun HiddenTitleEntity.toDomainHistoryItem(): WatchHistoryItem = WatchHistoryItem(
        compositeId = compositeId,
        providerId = providerId,
        titleId = titleId,
        kind = MediaKind.fromWire(kind),
        title = title,
        posterUrl = posterUrl,
        positionMs = 0L,
        durationMs = 0L,
        lastWatchedAt = hiddenAt,
        historyKey = "hidden:$mediaKey",
        canonicalId = canonicalId,
        isHiddenTitle = true
    )

    private fun buildPrimaryUnavailableMessage(error: Throwable?): String {
        val apiErr = error as? MovieBoxApiException
        return when {
            apiErr?.failureCategory == MovieBoxFailureCategory.UPGRADE_REQUIRED ->
                "Please update Laterbox to continue using the catalogue."
            apiErr?.failureCategory == MovieBoxFailureCategory.LOCAL_AUTH_UNAVAILABLE ||
                apiErr?.failureCategory == MovieBoxFailureCategory.BACKEND_AUTH_REJECTED ||
                apiErr?.isAuthFailure == true ->
                "Access verification is temporarily unavailable. Please retry shortly."
            apiErr?.failureCategory == MovieBoxFailureCategory.RATE_LIMITED ||
                apiErr?.isRateLimited == true ->
                "Catalogue service is temporarily busy. Please try again shortly."
            else -> MOVIEBOX_UNAVAILABLE_NOTICE
        }
    }

    companion object {
        const val CACHE_TTL_MS = 6L * 60 * 60 * 1000L
        const val STALE_RETENTION_MS = 7L * 24 * 60 * 60 * 1000L
        const val DURATION_MISS_COOLDOWN_MS = 15L * 60 * 1000L
        const val TVMAZE_STILL_ENRICH_COOLDOWN_MS = 10L * 60 * 1000L
        const val MOVIEBOX_UNAVAILABLE_NOTICE =
            "Catalogue service is temporarily unavailable. Downloaded titles remain playable offline."
    }
}
