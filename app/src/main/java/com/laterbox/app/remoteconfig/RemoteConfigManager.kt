package com.laterbox.app.remoteconfig

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class RemoteConfigManager(
    private val repository: RemoteConfigRepository,
    private val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val foregroundPollIntervalMs: Long = DEFAULT_FOREGROUND_POLL_INTERVAL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val enableSseStream: Boolean = (foregroundPollIntervalMs == DEFAULT_FOREGROUND_POLL_INTERVAL_MS),
) {
    val state: StateFlow<RemoteConfigState> = repository.state

    val currentConfig: RemoteConfigSnapshot
        get() = state.value.activeConfig

    val dismissedAnnouncementIds: StateFlow<Set<String>> = repository.dismissedAnnouncementIdsFlow
        .stateIn(
            scope = applicationScope,
            started = SharingStarted.Eagerly,
            initialValue = emptySet(),
        )

    @Volatile
    private var isForegrounded: Boolean = false
    @Volatile
    private var isSseConnected: Boolean = false
    private val pollLock = Any()
    private var foregroundPollingJob: Job? = null
    private var configStreamJob: Job? = null
    private val pollRescheduleSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun initializeNonBlocking(startupNetworkDelayMs: Long = DEFAULT_STARTUP_NETWORK_DELAY_MS) {
        applicationScope.launch(Dispatchers.IO) {
            runCatching { repository.loadFromCache() }
            if (startupNetworkDelayMs > 0L) {
                delay(startupNetworkDelayMs)
            }
            // Bypass the long minRefreshIntervalSeconds throttle on cold start so a conditional
            // ETag 304 check runs immediately (deduped at 3s) and picks up Control Centre changes in ~200ms.
            runCatching { repository.refreshIfNeeded(forceRefresh = false, bypassThrottle = true) }
            pollRescheduleSignal.tryEmit(Unit)
        }
    }

    fun onAppForegrounded() {
        isForegrounded = true
        ensureForegroundPollingLoop()
        if (enableSseStream) {
            ensureConfigStreamLoop()
        }
        applicationScope.launch(Dispatchers.IO) {
            // Immediately check with conditional ETag 304 on warm foreground resume (3s dedup).
            runCatching { repository.refreshIfNeeded(forceRefresh = false, bypassThrottle = true) }
            pollRescheduleSignal.tryEmit(Unit)
        }
    }

    fun onAppBackgrounded() {
        isForegrounded = false
        isSseConnected = false
        synchronized(pollLock) {
            foregroundPollingJob?.cancel()
            foregroundPollingJob = null
            configStreamJob?.cancel()
            configStreamJob = null
        }
    }

    /**
     * Called from [LaterboxClientHeadersInterceptor] whenever any backend API response carries
     * `X-Laterbox-Config-Rev`. Triggers an immediate refresh if the server has a newer revision.
     */
    fun onObservedServerRevision(serverRevision: Int) {
        if (serverRevision <= 0) return
        val localRevision = currentConfig.revision
        if (serverRevision == localRevision) return
        applicationScope.launch(Dispatchers.IO) {
            if (currentConfig.revision != serverRevision) {
                runCatching { repository.refreshIfNeeded(forceRefresh = true, bypassThrottle = true) }
                pollRescheduleSignal.tryEmit(Unit)
            }
        }
    }

    internal fun computeNextPollDelayMs(
        currentState: RemoteConfigState = state.value,
        nowEpochMs: Long = clockMs(),
    ): Long {
        if (foregroundPollIntervalMs != DEFAULT_FOREGROUND_POLL_INTERVAL_MS) {
            return foregroundPollIntervalMs.coerceAtLeast(10L)
        }
        val configuredIntervalMs = currentState.activeConfig.general.minRefreshIntervalSeconds
            .coerceIn(15, 86_400) * 1000L
        // When SSE is connected, relax polling to a 60s safety net; when SSE is disconnected,
        // cap active foreground fallback polling at 15s even if a legacy published config says 900s.
        val effectiveIntervalMs = if (isSseConnected) {
            configuredIntervalMs.coerceAtMost(SSE_CONNECTED_SAFETY_POLL_MS)
        } else {
            configuredIntervalMs.coerceAtMost(MAX_FOREGROUND_FALLBACK_POLL_MS)
        }
        if (currentState.nextRetryAtEpochMs > nowEpochMs) {
            return (currentState.nextRetryAtEpochMs - nowEpochMs)
                .coerceIn(MIN_DYNAMIC_POLL_DELAY_MS, effectiveIntervalMs)
        }
        val lastSuccess = currentState.lastSuccessfulFetchEpochMs
        if (lastSuccess > 0L && nowEpochMs >= lastSuccess) {
            val remaining = effectiveIntervalMs - (nowEpochMs - lastSuccess)
            if (remaining in MIN_DYNAMIC_POLL_DELAY_MS..effectiveIntervalMs) {
                return remaining
            }
        }
        return effectiveIntervalMs
    }

    private fun ensureConfigStreamLoop() {
        synchronized(pollLock) {
            if (configStreamJob?.isActive == true) {
                return
            }
            configStreamJob = applicationScope.launch(Dispatchers.IO) {
                var consecutiveStreamFailures = 0
                while (isActive && isForegrounded) {
                    val lastRev = currentConfig.revision.takeIf { it > 0 }
                    val connectedCleanly = runCatching {
                        repository.streamConfigUpdates(
                            lastKnownRevision = lastRev,
                            onConnected = {
                                isSseConnected = true
                                consecutiveStreamFailures = 0
                                pollRescheduleSignal.tryEmit(Unit)
                            },
                            onRevisionEvent = { serverRev ->
                                if (serverRev != currentConfig.revision) {
                                    runCatching {
                                        repository.refreshIfNeeded(forceRefresh = true, bypassThrottle = true)
                                    }
                                    pollRescheduleSignal.tryEmit(Unit)
                                }
                            },
                        )
                    }.getOrDefault(false)
                    isSseConnected = false
                    pollRescheduleSignal.tryEmit(Unit)
                    if (!isActive || !isForegrounded) break
                    val reconnectDelayMs = if (connectedCleanly) {
                        SSE_NORMAL_RECONNECT_DELAY_MS
                    } else {
                        val idx = consecutiveStreamFailures.coerceAtMost(SSE_RETRY_BACKOFF_MS.lastIndex)
                        consecutiveStreamFailures++
                        SSE_RETRY_BACKOFF_MS[idx]
                    }
                    delay(reconnectDelayMs)
                }
            }
        }
    }

    private fun ensureForegroundPollingLoop() {
        synchronized(pollLock) {
            if (foregroundPollingJob?.isActive == true) {
                return
            }
            foregroundPollingJob = applicationScope.launch(Dispatchers.IO) {
                while (isActive && isForegrounded) {
                    val nextDelayMs = computeNextPollDelayMs()
                    val wokeByReschedule = withTimeoutOrNull(nextDelayMs) {
                        pollRescheduleSignal.first()
                        true
                    } ?: false
                    if (!isActive || !isForegrounded) break
                    if (wokeByReschedule) continue
                    // Use bypassThrottle = true when SSE is disconnected so fallback 15s polling
                    // works even when a legacy published config advertises 900s.
                    runCatching {
                        repository.refreshIfNeeded(forceRefresh = false, bypassThrottle = !isSseConnected)
                    }
                }
            }
        }
    }

    suspend fun refreshNow(): RemoteConfigState {
        return repository.refreshIfNeeded(forceRefresh = true, bypassThrottle = true).also {
            pollRescheduleSignal.tryEmit(Unit)
        }
    }

    /**
     * Called when the active backend origin changes (e.g. Staging <-> Production in Developer Tools).
     * Immediately restarts the SSE push stream against the new backend and forces a fresh config sync.
     */
    fun onBackendEnvironmentChanged() {
        isSseConnected = false
        synchronized(pollLock) {
            configStreamJob?.cancel()
            configStreamJob = null
        }
        applicationScope.launch(Dispatchers.IO) {
            runCatching { repository.loadFromCache() }
            runCatching { repository.refreshIfNeeded(forceRefresh = true, bypassThrottle = true) }
            pollRescheduleSignal.tryEmit(Unit)
            if (isForegrounded && enableSseStream) {
                ensureConfigStreamLoop()
            }
        }
    }

    fun isFeatureEnabled(featureKey: String, defaultValue: Boolean = true): Boolean {
        return currentConfig.isFeatureEnabled(featureKey, defaultValue)
    }

    fun attachAnalyticsTracker(tracker: com.laterbox.app.analytics.LaterboxAnalyticsTracker) {
        repository.attachAnalyticsTracker(tracker)
    }

    fun dismissAnnouncement(id: String) {
        applicationScope.launch(Dispatchers.IO) {
            runCatching { repository.dismissAnnouncement(id) }
        }
    }

    companion object {
        const val DEFAULT_STARTUP_NETWORK_DELAY_MS = 0L
        const val DEFAULT_FOREGROUND_POLL_INTERVAL_MS = 15_000L
        private const val MAX_FOREGROUND_FALLBACK_POLL_MS = 15_000L
        private const val SSE_CONNECTED_SAFETY_POLL_MS = 60_000L
        private const val SSE_NORMAL_RECONNECT_DELAY_MS = 1_500L
        private val SSE_RETRY_BACKOFF_MS = longArrayOf(2_000L, 5_000L, 15_000L, 30_000L)
        private const val MIN_DYNAMIC_POLL_DELAY_MS = 1_000L
    }
}
