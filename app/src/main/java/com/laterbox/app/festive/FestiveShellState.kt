package com.laterbox.app.festive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId

/**
 * Current evaluated festive experience state provided at the root shell.
 * Deliberately excludes per-second countdown text updates so ticking countdowns
 * never recompose the entire root navigation shell.
 */
val LocalFestiveExperienceState = compositionLocalOf { FestiveExperienceState.INACTIVE }

/**
 * Isolated live countdown text state read ONLY inside the header countdown Text composable.
 */
val LocalFestiveCountdownState = compositionLocalOf<State<String>> { mutableStateOf("") }

/**
 * True ONLY on the 4 primary root destinations (Home, Inbox, Watch, Profile).
 * Prevents festive visuals from leaking into auth, onboarding, settings, dialogs, or full-screen media.
 */
val LocalFestiveSurfaceActive = compositionLocalOf { false }

/**
 * Single shared header rotation step driven by the root shell's central ticker.
 */
val LocalFestiveHeaderRotationStep = compositionLocalOf { 0 }

data class FestiveShellRuntimeState(
    val experienceState: FestiveExperienceState,
    val countdownTextState: State<String>,
    val headerRotationStep: Int,
)

/**
 * Centrally evaluates [FestiveExperienceState] and maintains a single lifecycle-aware
 * ticker + timezone/date change listener for the entire app shell.
 *
 * When festive experience is disabled (and no debug simulation override is active),
 * this performs zero receiver registrations, zero background ticks, and zero root recompositions.
 */
@Composable
fun rememberFestiveShellRuntime(
    remoteConfig: RemoteFestiveExperienceConfig,
    dismissalSnapshot: FestiveDismissalSnapshot,
    debugOverride: FestiveDebugOverride?,
): FestiveShellRuntimeState {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val lifecycleOwner = LocalLifecycleOwner.current

    val effectiveConfig = debugOverride?.configOverride ?: remoteConfig
    val isRuntimeActive = effectiveConfig.enabled || debugOverride != null

    var structuralTickCounter by remember { mutableLongStateOf(0L) }
    var rotationStep by remember { mutableIntStateOf(0) }
    val countdownTextState = remember { mutableStateOf("") }

    // Only register system time/timezone receiver when festive runtime is actually enabled
    DisposableEffect(appContext, isRuntimeActive) {
        if (!isRuntimeActive) {
            onDispose { }
        } else {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    structuralTickCounter += 1L
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }
            val registered = runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                true
            }.getOrDefault(false)
            onDispose {
                if (registered) {
                    runCatching { appContext.unregisterReceiver(receiver) }
                }
            }
        }
    }

    val effectiveDismissedChristmas = debugOverride?.dismissedChristmasYears
        ?: dismissalSnapshot.dismissedChristmasYears
    val effectiveDismissedNewYear = debugOverride?.dismissedNewYearYears
        ?: dismissalSnapshot.dismissedNewYearYears

    val evaluated = remember(
        effectiveConfig,
        effectiveDismissedChristmas,
        effectiveDismissedNewYear,
        debugOverride,
        structuralTickCounter,
    ) {
        if (!isRuntimeActive) {
            FestiveExperienceState.INACTIVE
        } else {
            val nowInstant = debugOverride?.currentInstant() ?: Instant.now()
            val zoneId = debugOverride?.simulatedZoneId ?: ZoneId.systemDefault()
            FestiveExperienceEngine.evaluate(
                config = effectiveConfig,
                nowInstant = nowInstant,
                zoneId = zoneId,
                dismissedChristmasYears = effectiveDismissedChristmas,
                dismissedNewYearYears = effectiveDismissedNewYear,
                isSimulated = debugOverride != null,
            )
        }
    }

    // Keep isolated countdown text synced whenever structural state changes
    countdownTextState.value = evaluated.countdownFormatted

    // Lifecycle-aware single central clock ticker:
    // - Does nothing when festive is disabled
    // - Updates ONLY countdownTextState every 1s during active countdown (zero root recompositions!)
    // - Triggers a structural re-evaluation only at midnight rollover or every 60s
    LaunchedEffect(
        lifecycleOwner,
        isRuntimeActive,
        evaluated.isCountdownActive,
        evaluated.countdownTargetEpochMs,
        debugOverride,
    ) {
        if (!isRuntimeActive) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Re-evaluate once when returning to foreground in case date/timezone shifted
            structuralTickCounter += 1L
            var secondsSinceStructuralCheck = 0
            while (true) {
                val targetMs = evaluated.countdownTargetEpochMs
                if (evaluated.isCountdownActive && targetMs != null) {
                    delay(1_000L)
                    val nowMs = (debugOverride?.currentInstant() ?: Instant.now()).toEpochMilli()
                    val remaining = targetMs - nowMs
                    if (remaining <= 0L) {
                        // Crossed local midnight: trigger structural evaluation so celebration launches
                        countdownTextState.value = ""
                        structuralTickCounter += 1L
                        secondsSinceStructuralCheck = 0
                    } else {
                        val (formatted, _) = FestiveExperienceEngine.formatCountdown(remaining)
                        countdownTextState.value = formatted
                        secondsSinceStructuralCheck += 1
                        if (secondsSinceStructuralCheck >= 60) {
                            structuralTickCounter += 1L
                            secondsSinceStructuralCheck = 0
                        }
                    }
                } else {
                    delay(60_000L)
                    structuralTickCounter += 1L
                }
            }
        }
    }

    // Single shared header rotation ticker (only runs while header actually has >1 state to rotate)
    val shouldRotateHeader = isRuntimeActive &&
        (evaluated.isChristmasGreetingActive || evaluated.isCountdownActive)
    val rotationIntervalSec = evaluated.headerRotationIntervalSeconds.coerceIn(4, 30)
    LaunchedEffect(lifecycleOwner, shouldRotateHeader, rotationIntervalSec) {
        if (!shouldRotateHeader) {
            rotationStep = 0
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(rotationIntervalSec * 1_000L)
                rotationStep += 1
            }
        }
    }

    return FestiveShellRuntimeState(
        experienceState = evaluated,
        countdownTextState = countdownTextState,
        headerRotationStep = rotationStep,
    )
}
