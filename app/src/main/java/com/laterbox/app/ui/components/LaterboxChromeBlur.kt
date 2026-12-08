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

object LaterboxChromeBlurTokens {
    val BlurRadius: Dp = 18.dp
    const val NoiseFactor: Float = 0.03f
    val DarkTintBase: Color = Color(0xFF141414)
    val LightTintBase: Color = Color(0xFFF8F7F3)
    const val DarkActiveTintAlpha: Float = 0.60f
    const val LightActiveTintAlpha: Float = 0.64f
    const val DarkFallbackAlpha: Float = 0.90f
    const val LightFallbackAlpha: Float = 0.92f
}

/**
 * Applies genuine translucent frosted backdrop blur behind app chrome (top headers and bottom dock)
 * inspired by the Laterbox public website's floating navigation header (`SiteHeader.tsx` + `globals.css`),
 * calibrated for Android's hardware `RenderEffect` Gaussian blur so scrolling artwork and text
 * visibly diffuse behind the chrome while keeping foreground text, logos, and icons crisp:
 * - Blur radius: `18.dp` (calibrated for Android RenderEffect to match CSS `backdrop-blur-md` diffusion).
 * - Dark tint: `#141414` @ 60% alpha.
 * - Light tint: `#F8F7F3` @ 64% alpha.
 *
 * Only the backdrop behind the surface is diffused; foreground chrome content is never blurred.
 * On API < 31 or non-hardware test environments, gracefully falls back to a clean translucent scrim.
 */
fun Modifier.laterboxFrostedChrome(
    hazeState: HazeState?,
    baseColor: Color,
    isDark: Boolean,
    blurRadius: Dp = LaterboxChromeBlurTokens.BlurRadius,
    noiseFactor: Float = LaterboxChromeBlurTokens.NoiseFactor
): Modifier {
    val tintBase = if (isDark) LaterboxChromeBlurTokens.DarkTintBase else LaterboxChromeBlurTokens.LightTintBase
    val activeTintAlpha = if (isDark) LaterboxChromeBlurTokens.DarkActiveTintAlpha else LaterboxChromeBlurTokens.LightActiveTintAlpha
    val fallbackAlpha = if (isDark) LaterboxChromeBlurTokens.DarkFallbackAlpha else LaterboxChromeBlurTokens.LightFallbackAlpha
    return if (hazeState != null && supportsNativeBackdropBlur()) {
        this.hazeChild(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = baseColor,
                tints = listOf(HazeTint(tintBase.copy(alpha = activeTintAlpha))),
                blurRadius = blurRadius,
                noiseFactor = noiseFactor
            )
        )
    } else {
        this.background(tintBase.copy(alpha = fallbackAlpha))
    }
}
