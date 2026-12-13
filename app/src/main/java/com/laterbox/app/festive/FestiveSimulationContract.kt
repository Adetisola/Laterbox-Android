package com.laterbox.app.festive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * In-memory simulation override used exclusively by the `internal` (Laterbox Debug)
 * flavor. Public release builds never mutate this controller, and simulation
 * dismissals never touch real [FestiveDismissalStore] persistence.
 */
data class FestiveDebugOverride(
    val label: String,
    val configOverride: RemoteFestiveExperienceConfig,
    val simulatedBaseInstant: Instant,
    val simulatedZoneId: ZoneId = ZoneId.systemDefault(),
    val anchorRealtimeMs: Long = android.os.SystemClock.elapsedRealtime(),
    val advanceClock: Boolean = true,
    val dismissedChristmasYears: Set<Int> = emptySet(),
    val dismissedNewYearYears: Set<Int> = emptySet(),
) {
    fun currentInstant(nowRealtimeMs: Long = android.os.SystemClock.elapsedRealtime()): Instant {
        if (!advanceClock) return simulatedBaseInstant
        val deltaMs = (nowRealtimeMs - anchorRealtimeMs).coerceAtLeast(0L)
        return simulatedBaseInstant.plusMillis(deltaMs)
    }

    fun currentZonedDateTime(nowRealtimeMs: Long = android.os.SystemClock.elapsedRealtime()): ZonedDateTime =
        currentInstant(nowRealtimeMs).atZone(simulatedZoneId)
}

object FestiveSimulationController {
    private val _override = MutableStateFlow<FestiveDebugOverride?>(null)
    val overrideState: StateFlow<FestiveDebugOverride?> = _override.asStateFlow()

    fun applyOverride(override: FestiveDebugOverride?) {
        _override.value = override
    }

    fun markSimulatedChristmasDismissed(year: Int) {
        val current = _override.value ?: return
        _override.value = current.copy(
            dismissedChristmasYears = current.dismissedChristmasYears + year
        )
    }

    fun markSimulatedNewYearDismissed(year: Int) {
        val current = _override.value ?: return
        _override.value = current.copy(
            dismissedNewYearYears = current.dismissedNewYearYears + year
        )
    }

    fun resetSimulatedDismissals() {
        val current = _override.value ?: return
        _override.value = current.copy(
            dismissedChristmasYears = emptySet(),
            dismissedNewYearYears = emptySet(),
        )
    }

    fun clear() {
        _override.value = null
    }
}
