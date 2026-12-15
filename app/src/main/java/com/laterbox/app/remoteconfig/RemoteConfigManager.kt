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
    private val pollLock = Any()
    private var foregroundPollingJob: Job? = null
    private val pollRescheduleSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun initializeNonBlocking(startupNetworkDelayMs: Long = DEFAULT_STARTUP_NETWORK_DELAY_MS) {
        applicationScope.launch(Dispatchers.IO) {
            runCatching { repository.loadFromCache() }
            if (startupNetworkDelayMs > 0L) {
                delay(startupNetworkDelayMs)
            }
            runCatching { repository.refreshIfNeeded(forceRefresh = false, bypassThrottle = false) }
            pollRescheduleSignal.tryEmit(Unit)
        }
    }

    fun onAppForegrounded() {
        isForegrounded = true
        ensureForegroundPollingLoop()
        applicationScope.launch(Dispatchers.IO) {
            runCatching { repository.refreshIfNeeded(forceRefresh = false, bypassThrottle = false) }
            pollRescheduleSignal.tryEmit(Unit)
        }
    }

    fun onAppBackgrounded() {
        isForegrounded = false
        synchronized(pollLock) {
            foregroundPollingJob?.cancel()
            foregroundPollingJob = null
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
            .coerceIn(60, 86_400) * 1000L
        if (currentState.nextRetryAtEpochMs > nowEpochMs) {
            return (currentState.nextRetryAtEpochMs - nowEpochMs)
                .coerceIn(MIN_DYNAMIC_POLL_DELAY_MS, configuredIntervalMs)
        }
        val lastSuccess = currentState.lastSuccessfulFetchEpochMs
        if (lastSuccess > 0L && nowEpochMs >= lastSuccess) {
            val remaining = configuredIntervalMs - (nowEpochMs - lastSuccess)
            if (remaining in MIN_DYNAMIC_POLL_DELAY_MS..configuredIntervalMs) {
                return remaining
            }
        }
        return configuredIntervalMs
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
                    runCatching { repository.refreshIfNeeded(forceRefresh = false, bypassThrottle = false) }
                }
            }
        }
    }

    suspend fun refreshNow(): RemoteConfigState {
        return repository.refreshIfNeeded(forceRefresh = true, bypassThrottle = true).also {
            pollRescheduleSignal.tryEmit(Unit)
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
        const val DEFAULT_STARTUP_NETWORK_DELAY_MS = 150L
        const val DEFAULT_FOREGROUND_POLL_INTERVAL_MS = 60_000L
        private const val MIN_DYNAMIC_POLL_DELAY_MS = 1_000L
    }
}
