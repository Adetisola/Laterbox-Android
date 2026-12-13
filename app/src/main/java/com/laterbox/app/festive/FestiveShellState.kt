package com.laterbox.app.festive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId

/**
 * Current evaluated festive experience state provided at the root shell.
 */
val LocalFestiveExperienceState = compositionLocalOf { FestiveExperienceState.INACTIVE }

/**
 * True ONLY on the 4 primary root destinations (Home, Inbox, Watch, Profile).
 * Prevents festive visuals from leaking into auth, onboarding, settings, dialogs, or full-screen media.
 */
val LocalFestiveSurfaceActive = compositionLocalOf { false }

/**
 * Single shared header rotation step driven by the root shell's central ticker.
 */
val LocalFestiveHeaderRotationStep = compositionLocalOf { 0 }

/**
 * Centrally evaluates [FestiveExperienceState] and maintains a single lifecycle-aware
 * ticker + timezone/date change listener for the entire app shell.
 */
@Composable
fun rememberFestiveShellRuntime(
    remoteConfig: RemoteFestiveExperienceConfig,
    dismissalSnapshot: FestiveDismissalSnapshot,
    debugOverride: FestiveDebugOverride?,
): Pair<FestiveExperienceState, Int> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var tickCounter by remember { mutableLongStateOf(0L) }
    var rotationStep by remember { mutableIntStateOf(0) }

    // Listen for device timezone, clock, or calendar date changes
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                tickCounter += 1L
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        runCatching {
            context.registerReceiver(receiver, filter)
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val effectiveConfig = debugOverride?.configOverride ?: remoteConfig
    val effectiveDismissedChristmas = debugOverride?.dismissedChristmasYears
        ?: dismissalSnapshot.dismissedChristmasYears
    val effectiveDismissedNewYear = debugOverride?.dismissedNewYearYears
        ?: dismissalSnapshot.dismissedNewYearYears

    val evaluated = remember(
        effectiveConfig,
        effectiveDismissedChristmas,
        effectiveDismissedNewYear,
        debugOverride,
        tickCounter,
    ) {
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

    // Lifecycle-aware single central clock ticker: pauses automatically when app is backgrounded
    LaunchedEffect(
        lifecycleOwner,
        effectiveConfig.enabled,
        evaluated.isCountdownActive,
        debugOverride,
    ) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Immediate re-evaluation on every resume/foreground
            tickCounter += 1L
            if (!effectiveConfig.enabled) return@repeatOnLifecycle
            while (true) {
                val intervalMs = if (evaluated.isCountdownActive || debugOverride != null) {
                    1_000L
                } else {
                    60_000L
                }
                delay(intervalMs)
                tickCounter += 1L
            }
        }
    }

    // Single shared header rotation ticker (only runs while header actually has >1 state to rotate)
    val shouldRotateHeader = evaluated.isChristmasGreetingActive || evaluated.isCountdownActive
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

    return evaluated to rotationStep
}
