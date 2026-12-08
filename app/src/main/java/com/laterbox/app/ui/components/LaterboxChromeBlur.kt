package com.laterbox.app.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild

/**
 * Shared [HazeState] provided by the root navigation shell so scrolling content acts as the
 * backdrop source for the frosted bottom navigation dock and top headers.
 */
val LocalLaterboxHazeState = compositionLocalOf<HazeState?> { null }

/**
 * Top padding consumed by an overlaid frosted top bar so scrollable content starts cleanly
 * below the header at rest while scrolling genuinely underneath it for backdrop blur.
 */
val LocalLaterboxTopChromePadding = compositionLocalOf { 0.dp }

/**
 * Returns true when genuine hardware-accelerated RenderEffect backdrop blur is supported
 * (Android 12 / API 31+ outside Robolectric).
 */
internal fun supportsNativeBackdropBlur(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

@Composable
fun rememberLaterboxHazeState(): HazeState = remember { HazeState() }

/**
 * Marks a scrollable container as the backdrop source for frosted chrome bars.
 * No-op when [hazeState] is null or on unsupported environments.
 */
fun Modifier.laterboxBackdropSource(hazeState: HazeState?): Modifier {
    if (hazeState == null || !supportsNativeBackdropBlur()) return this
    return this.haze(state = hazeState)
}

/**
 * Applies genuine translucent frosted backdrop blur behind app chrome (top headers and bottom dock)
 * matching the Laterbox public website's floating navigation header (`SiteHeader.tsx` + `globals.css`):
 * - Blur radius: `12.dp` (equivalent to CSS `backdrop-blur-md`).
 * - Dark tint: `rgba(20, 20, 20, 0.76)` (`#141414` @ 76% alpha).
 * - Light tint: `rgba(248, 247, 243, 0.80)` (`#F8F7F3` @ 80% alpha).
 *
 * Only the backdrop behind the surface is diffused; text, logos, and icons remain razor-sharp.
 * On Android 12+ (API 31+) uses native hardware `RenderEffect` via Haze constrained strictly to
 * the chrome bounds. On API < 31 or non-hardware test environments, gracefully falls back to a
 * clean translucent scrim preserving legibility.
 */
fun Modifier.laterboxFrostedChrome(
    hazeState: HazeState?,
    baseColor: Color,
    isDark: Boolean,
    blurRadius: Dp = 12.dp,
    noiseFactor: Float = 0.04f
): Modifier {
    val websiteTintBase = if (isDark) Color(0xFF141414) else Color(0xFFF8F7F3)
    val activeTintAlpha = if (isDark) 0.76f else 0.80f
    val fallbackAlpha = if (isDark) 0.90f else 0.92f
    return if (hazeState != null && supportsNativeBackdropBlur()) {
        this.hazeChild(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = baseColor,
                tints = listOf(HazeTint(websiteTintBase.copy(alpha = activeTintAlpha))),
                blurRadius = blurRadius,
                noiseFactor = noiseFactor
            )
        )
    } else {
        this.background(websiteTintBase.copy(alpha = fallbackAlpha))
    }
}
