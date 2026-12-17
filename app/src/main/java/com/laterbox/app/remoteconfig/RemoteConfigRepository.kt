package com.laterbox.app.remoteconfig

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RemoteConfigRepository(
    private val cache: RemoteConfigCache,
    private val client: RemoteConfigClient,
    private val clientVersionCode: Int,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val versionGate: LaterboxVersionGate? = null,
    analyticsTracker: com.laterbox.app.analytics.LaterboxAnalyticsTracker? = null,
) {
    @Volatile
    private var analyticsTracker: com.laterbox.app.analytics.LaterboxAnalyticsTracker? = analyticsTracker

    fun attachAnalyticsTracker(tracker: com.laterbox.app.analytics.LaterboxAnalyticsTracker) {
        analyticsTracker = tracker
    }

    private val refreshMutex = Mutex()
    private val _state = MutableStateFlow(RemoteConfigState())
    val state: StateFlow<RemoteConfigState> = _state.asStateFlow()

    val dismissedAnnouncementIdsFlow: Flow<Set<String>> = cache.dismissedAnnouncementIdsFlow

    private fun resolveEffectivePollIntervalMs(snapshot: RemoteConfigSnapshot): Long {
        return snapshot.general.minRefreshIntervalSeconds
            .coerceIn(MIN_POLL_INTERVAL_SECONDS, MAX_POLL_INTERVAL_SECONDS) * 1000L
    }

    suspend fun loadFromCache(): RemoteConfigSnapshot? {
        val now = clockMs()
        val origin = runCatching { cache.currentBackendOrigin() }.getOrNull()
        val originChanged = origin != null &&
            _state.value.lastBackendOrigin != null &&
            _state.value.lastBackendOrigin != origin
        val cached = runCatching { cache.readCachedConfig(clientVersionCode, now) }.getOrNull()
        val lastAttempt = runCatching { cache.readLastAttemptEpochMs() }.getOrDefault(0L)
        if (cached != null) {
            val baseLastAttempt = if (originChanged) lastAttempt else maxOf(_state.value.lastFetchAttemptEpochMs, lastAttempt)
            val baseLastSuccess = if (originChanged) cached.fetchedAtEpochMs else maxOf(_state.value.lastSuccessfulFetchEpochMs, cached.fetchedAtEpochMs)
            _state.value = _state.value.copy(
                activeConfig = cached,
                lastFetchAttemptEpochMs = baseLastAttempt,
                lastSuccessfulFetchEpochMs = baseLastSuccess,
                lastError = null,
                consecutiveFailures = if (originChanged) 0 else _state.value.consecutiveFailures,
                nextRetryAtEpochMs = if (originChanged) 0L else _state.value.nextRetryAtEpochMs,
                lastServerCacheStatus = if (originChanged) null else _state.value.lastServerCacheStatus,
                lastServerCacheAgeSec = if (originChanged) null else _state.value.lastServerCacheAgeSec,
                lastBackendOrigin = origin ?: _state.value.lastBackendOrigin,
                effectivePollIntervalMs = resolveEffectivePollIntervalMs(cached),
            )
        } else if (originChanged) {
            val defaultSnapshot = RemoteConfigSnapshot.default(now)
            _state.value = _state.value.copy(
                activeConfig = defaultSnapshot,
                lastFetchAttemptEpochMs = lastAttempt,
                lastSuccessfulFetchEpochMs = 0L,
                lastError = null,
                consecutiveFailures = 0,
                nextRetryAtEpochMs = 0L,
                lastServerCacheStatus = null,
                lastServerCacheAgeSec = null,
                lastBackendOrigin = origin,
                effectivePollIntervalMs = resolveEffectivePollIntervalMs(defaultSnapshot),
            )
        } else {
            // Preserve current default snapshot if cache is missing/corrupt/expired
            val current = _state.value.activeConfig
            val nextConfig = if (current.source == RemoteConfigSource.CACHE && (current.isStale(now) || current.isExpired(now))) {
                RemoteConfigSnapshot.default(now)
            } else {
                current
            }
            _state.value = _state.value.copy(
                activeConfig = nextConfig,
                lastBackendOrigin = origin ?: _state.value.lastBackendOrigin,
                effectivePollIntervalMs = resolveEffectivePollIntervalMs(nextConfig),
            )
        }
        return cached
    }

    suspend fun refreshIfNeeded(
        forceRefresh: Boolean = false,
        bypassThrottle: Boolean = false,
    ): RemoteConfigState {
        return refreshMutex.withLock {
            val now = clockMs()
            val currentOrigin = runCatching { cache.currentBackendOrigin() }.getOrNull()
            val currentState = _state.value
            val originChanged = currentOrigin != null &&
                currentState.lastBackendOrigin != null &&
                currentState.lastBackendOrigin != currentOrigin
            val currentConfig = currentState.activeConfig

            // Ensure cache is checked on cold start or when the backend environment changes
            val effectiveConfig = if (
                originChanged ||
                (currentConfig.source == RemoteConfigSource.DEFAULT && currentConfig.fetchedAtEpochMs == 0L)
            ) {
                loadFromCache() ?: _state.value.activeConfig
            } else {
                currentConfig
            }
            val latestState = _state.value

            if (!forceRefresh && !originChanged) {
                // Respect failure backoff window (10s -> 30s -> 60s) without blocking 900s on transient errors
                if (latestState.consecutiveFailures > 0) {
                    if (now < latestState.nextRetryAtEpochMs) {
                        return@withLock latestState
                    }
                } else if (latestState.lastServerCacheStatus.equals("stale", ignoreCase = true) &&
                    latestState.nextRetryAtEpochMs > 0L
                ) {
                    // Stale server fallback: wait for bounded retry window, then refresh even if prior success was recent
                    if (now < latestState.nextRetryAtEpochMs) {
                        return@withLock latestState
                    }
                } else {
                    val lastSuccessMs = latestState.lastSuccessfulFetchEpochMs
                    val effectiveMinIntervalMs = if (bypassThrottle) {
                        MIN_BYPASS_DEDUP_MS
                    } else {
                        resolveEffectivePollIntervalMs(effectiveConfig)
                    }
                    if (lastSuccessMs > 0L && (now - lastSuccessMs) < effectiveMinIntervalMs) {
                        return@withLock latestState
                    }
                }
            }

            _state.value = latestState.copy(isRefreshing = true)
            runCatching { cache.recordFetchAttempt(now) }

            // Only send If-None-Match when we actually hold a valid non-default snapshot for this build & origin.
            val cachedEtag = if (effectiveConfig.source == RemoteConfigSource.DEFAULT) {
                null
            } else {
                runCatching { cache.readEtag(clientVersionCode) }.getOrNull() ?: effectiveConfig.etag
            }
            val fetchStartedMs = clockMs()
            val outcome = client.fetchPublishedConfig(cachedEtag, forceRefresh = forceRefresh)
            val fetchDurationMs = (clockMs() - fetchStartedMs).coerceAtLeast(0L)

            val nextState = when (outcome) {
                is RemoteConfigFetchOutcome.Updated -> {
                    val isStaleServer = outcome.serverCacheStatus.equals("stale", ignoreCase = true)
                    val fetchedMs = outcome.snapshot.fetchedAtEpochMs.takeIf { it > 0L } ?: now
                    runCatching {
                        cache.saveCachedConfig(
                            rawJson = outcome.rawJson,
                            etag = outcome.etag,
                            fetchedAtEpochMs = fetchedMs,
                            clientVersionCode = clientVersionCode,
                        )
                    }
                    versionGate?.syncWithPublishedConfig(outcome.snapshot)
                    analyticsTracker?.trackPerformanceMetric(
                        "config_refresh_ms",
                        fetchDurationMs.coerceIn(0L, 600_000L).toInt(),
                    )
                    _state.value.copy(
                        activeConfig = outcome.snapshot,
                        isRefreshing = false,
                        lastFetchAttemptEpochMs = now,
                        lastSuccessfulFetchEpochMs = if (isStaleServer) latestState.lastSuccessfulFetchEpochMs else now,
                        lastError = null,
                        consecutiveFailures = 0,
                        nextRetryAtEpochMs = if (isStaleServer) now + STALE_SERVER_RETRY_MS else 0L,
                        lastServerCacheStatus = outcome.serverCacheStatus,
                        lastServerCacheAgeSec = outcome.serverCacheAgeSec,
                        lastFetchDurationMs = fetchDurationMs,
                        lastBackendOrigin = currentOrigin ?: outcome.backendOrigin ?: latestState.lastBackendOrigin,
                        effectivePollIntervalMs = resolveEffectivePollIntervalMs(outcome.snapshot),
                    )
                }

                is RemoteConfigFetchOutcome.NotModified -> {
                    val isStaleServer = outcome.serverCacheStatus.equals("stale", ignoreCase = true)
                    val refreshedSnapshot = if (effectiveConfig.source == RemoteConfigSource.DEFAULT) {
                        RemoteConfigSnapshot.default(now)
                    } else if (isStaleServer) {
                        effectiveConfig.copy(
                            etag = outcome.etag ?: effectiveConfig.etag,
                        )
                    } else {
                        effectiveConfig.copy(
                            etag = outcome.etag ?: effectiveConfig.etag,
                            fetchedAtEpochMs = now,
                            source = RemoteConfigSource.NETWORK,
                        )
                    }
                    if (!isStaleServer) {
                        runCatching { cache.updateFetchTimestamp(now, outcome.etag) }
                    }
                    versionGate?.syncWithPublishedConfig(refreshedSnapshot)
                    _state.value.copy(
                        activeConfig = refreshedSnapshot,
                        isRefreshing = false,
                        lastFetchAttemptEpochMs = now,
                        lastSuccessfulFetchEpochMs = if (isStaleServer) latestState.lastSuccessfulFetchEpochMs else now,
                        lastError = null,
                        consecutiveFailures = 0,
                        nextRetryAtEpochMs = if (isStaleServer) now + STALE_SERVER_RETRY_MS else 0L,
                        lastServerCacheStatus = outcome.serverCacheStatus,
                        lastServerCacheAgeSec = outcome.serverCacheAgeSec,
                        lastFetchDurationMs = fetchDurationMs,
                        lastBackendOrigin = currentOrigin ?: outcome.backendOrigin ?: latestState.lastBackendOrigin,
                        effectivePollIntervalMs = resolveEffectivePollIntervalMs(refreshedSnapshot),
                    )
                }

                is RemoteConfigFetchOutcome.Failed -> {
                    // Fail safely: retain cached valid snapshot unless it has become expired/stale
                    val retained = if (effectiveConfig.source != RemoteConfigSource.DEFAULT &&
                        (effectiveConfig.isExpired(now) || effectiveConfig.isStale(now))
                    ) {
                        RemoteConfigSnapshot.default(now)
                    } else {
                        effectiveConfig
                    }
                    val statusCode = outcome.statusCode
                    if (statusCode != 429) {
                        val errorCategory = if (statusCode != null && statusCode in 400..599) {
                            "api_http_error"
                        } else {
                            "network_timeout"
                        }
                        analyticsTracker?.trackErrorObserved(
                            errorCategory = errorCategory,
                            httpStatus = statusCode,
                        )
                    }
                    val failures = latestState.consecutiveFailures + 1
                    val backoffMs = FAILURE_BACKOFF_MS.getOrElse(failures - 1) { FAILURE_BACKOFF_MS.last() }
                    val effectiveBackoffMs = if (statusCode == 429) {
                        maxOf(backoffMs, QUOTA_BACKOFF_MS)
                    } else {
                        backoffMs
                    }
                    _state.value.copy(
                        activeConfig = retained,
                        isRefreshing = false,
                        lastFetchAttemptEpochMs = now,
                        lastError = outcome.message,
                        consecutiveFailures = failures,
                        nextRetryAtEpochMs = now + effectiveBackoffMs,
                        lastFetchDurationMs = fetchDurationMs,
                        lastBackendOrigin = currentOrigin ?: latestState.lastBackendOrigin,
                        effectivePollIntervalMs = resolveEffectivePollIntervalMs(retained),
                    )
                }
            }
            _state.value = nextState
            nextState
        }
    }

    suspend fun streamConfigUpdates(
        lastKnownRevision: Int?,
        onConnected: () -> Unit = {},
        onRevisionEvent: suspend (Int) -> Unit,
    ): Boolean = client.streamConfigUpdates(
        lastKnownRevision = lastKnownRevision,
        onConnected = onConnected,
        onRevisionEvent = onRevisionEvent,
    )

    suspend fun dismissAnnouncement(id: String) {
        val activeItem = _state.value.activeConfig.announcements.firstOrNull { it.id == id }
        cache.dismissAnnouncement(activeItem?.dismissalKey() ?: id)
    }

    suspend fun dismissAnnouncement(item: RemoteAnnouncementItem) {
        cache.dismissAnnouncement(item.dismissalKey())
    }

    companion object {
        private const val MIN_POLL_INTERVAL_SECONDS = 15
        private const val MAX_POLL_INTERVAL_SECONDS = 86_400
        private const val MIN_BYPASS_DEDUP_MS = 3_000L
        private const val STALE_SERVER_RETRY_MS = 15_000L
        private const val QUOTA_BACKOFF_MS = 300_000L
        private val FAILURE_BACKOFF_MS = longArrayOf(5_000L, 15_000L, 30_000L, 120_000L, 300_000L)
    }
}
