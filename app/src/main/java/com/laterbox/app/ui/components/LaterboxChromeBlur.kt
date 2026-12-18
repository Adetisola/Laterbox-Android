package com.laterbox.app.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild

/**
 * Shared [HazeState] provided by the root navigation shell so scrolling content acts as the
 * backdrop source for the frosted bottom navigation dock.
 *
 * NOTE: Descendants inside `NavHost` receive `null` from this composition local so screen-level
 * top headers can never accidentally attach `hazeChild` to `NavHost`'s own `haze` source. Each
 * screen with a frosted top header creates its own sibling `topBarHazeState`.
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
internal fun supportsNativeBackdropBlur(
    sdkInt: Int = Build.VERSION.SDK_INT,
    fingerprint: String = Build.FINGERPRINT
): Boolean =
    sdkInt >= Build.VERSION_CODES.S &&
        !fingerprint.equals("robolectric", ignoreCase = true)

/**
 * Selects the backdrop downscale factor for Haze:
 * - Android 12 (API 31, e.g. Samsung Galaxy A02s ARM32): `HazeInputScale.Fixed(0.5f)` keeps GPU
 *   bandwidth low and produces smooth, artifact-free Gaussian diffusion during scrolling.
 * - Android 12L+ (API 32+): `HazeInputScale.Auto` lets Haze adapt automatically.
 */
@OptIn(ExperimentalHazeApi::class)
internal fun resolveBackdropInputScale(sdkInt: Int = Build.VERSION.SDK_INT): HazeInputScale =
    if (sdkInt == Build.VERSION_CODES.S) {
        HazeInputScale.Fixed(0.5f)
    } else {
        HazeInputScale.Auto
    }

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
    val BlurRadius: Dp = 20.dp
    const val NoiseFactor: Float = 0.03f
    val DarkTintBase: Color = Color(0xFF141414)
    val LightTintBase: Color = Color(0xFFF8F7F3)
    const val DarkActiveTintAlpha: Float = 0.58f
    const val LightActiveTintAlpha: Float = 0.62f
    const val DarkFallbackAlpha: Float = 0.90f
    const val LightFallbackAlpha: Float = 0.92f
    val DarkSpecularHighlight: Color = Color.White.copy(alpha = 0.08f)
    val LightSpecularHighlight: Color = Color.White.copy(alpha = 0.72f)
}

private data class HazeStyleCacheKey(
    val baseColorArgb: Long,
    val isDark: Boolean,
    val blurRadiusVal: Float,
    val noiseFactor: Float
)

private val hazeStyleCache = java.util.concurrent.ConcurrentHashMap<HazeStyleCacheKey, HazeStyle>()

/**
 * Builds the theme-calibrated [HazeStyle] for Laterbox frosted-glass chrome, cached by key
 * to avoid per-recomposition `HazeStyle` and `List` allocations on hot chrome bars.
 */
internal fun buildLaterboxHazeStyle(
    baseColor: Color,
    isDark: Boolean,
    blurRadius: Dp = LaterboxChromeBlurTokens.BlurRadius,
    noiseFactor: Float = LaterboxChromeBlurTokens.NoiseFactor
): HazeStyle {
    val key = HazeStyleCacheKey(baseColor.value.toLong(), isDark, blurRadius.value, noiseFactor)
    return hazeStyleCache.getOrPut(key) {
        val tintBase = if (isDark) LaterboxChromeBlurTokens.DarkTintBase else LaterboxChromeBlurTokens.LightTintBase
        val activeTintAlpha = if (isDark) LaterboxChromeBlurTokens.DarkActiveTintAlpha else LaterboxChromeBlurTokens.LightActiveTintAlpha
        val fallbackAlpha = if (isDark) LaterboxChromeBlurTokens.DarkFallbackAlpha else LaterboxChromeBlurTokens.LightFallbackAlpha
        HazeStyle(
            backgroundColor = baseColor,
            tints = listOf(HazeTint(tintBase.copy(alpha = activeTintAlpha))),
            blurRadius = blurRadius,
            noiseFactor = noiseFactor,
            fallbackTint = HazeTint(tintBase.copy(alpha = fallbackAlpha))
        )
    }
}

/**
 * Applies genuine translucent frosted backdrop blur behind app chrome (top headers and bottom dock)
 * reproducing the visual character of the Laterbox public website's floating frosted header
 * (`SiteHeader.tsx` + `globals.css`):
 * - Blur radius: `20.dp` (calibrated for Android RenderEffect Gaussian diffusion).
 * - Dark tint: Carbon Charcoal `#141414` @ 58% alpha.
 * - Light tint: Warm Ivory `#F8F7F3` @ 62% alpha.
 *
 * CRITICAL (Android 12 / API 31 fix):
 * Haze 1.1.1 defaults `blurEnabled` to `Build.VERSION.SDK_INT >= 32`, which silently fell back to
 * a flat scrim on Android 12 / API 31 (e.g. Samsung Galaxy A02s) even though hardware
 * `android.graphics.RenderEffect.createBlurEffect` is available on API 31+. We explicitly set
 * `blurEnabled = true` and `inputScale = resolveBackdropInputScale()` inside `hazeChild`.
 *
 * Only the backdrop behind the surface is diffused; foreground text, logos, and icons remain crisp.
 * On API < 31 or non-hardware test environments, gracefully falls back to a clean translucent scrim.
 */
/**
 * Transparent, no-ripple tap boundary for floating chrome bars (top headers and bottom dock).
 * Absorbs unhandled taps on empty chrome space so they cannot leak through to clickable content
 * behind the bar, while allowing nested child controls to handle their own taps and allowing
 * vertical drag/scroll gestures to pass through unblocked.
 */
fun Modifier.laterboxChromeTouchBarrier(): Modifier =
    this.pointerInput(Unit) {
        detectTapGestures { /* intentionally absorb unhandled taps on chrome backdrop */ }
    }

@OptIn(ExperimentalHazeApi::class)
private val API31_HAZE_CHILD_CONFIG: dev.chrisbanes.haze.HazeChildScope.() -> Unit = {
    blurEnabled = true
    inputScale = HazeInputScale.Fixed(0.5f)
}

@OptIn(ExperimentalHazeApi::class)
private val AUTO_HAZE_CHILD_CONFIG: dev.chrisbanes.haze.HazeChildScope.() -> Unit = {
    blurEnabled = true
    inputScale = HazeInputScale.Auto
}

@OptIn(ExperimentalHazeApi::class)
fun Modifier.laterboxFrostedChrome(
    hazeState: HazeState?,
    baseColor: Color,
    isDark: Boolean,
    blurRadius: Dp = LaterboxChromeBlurTokens.BlurRadius,
    noiseFactor: Float = LaterboxChromeBlurTokens.NoiseFactor
): Modifier {
    val tintBase = if (isDark) LaterboxChromeBlurTokens.DarkTintBase else LaterboxChromeBlurTokens.LightTintBase
    val fallbackAlpha = if (isDark) LaterboxChromeBlurTokens.DarkFallbackAlpha else LaterboxChromeBlurTokens.LightFallbackAlpha
    val chromeBackdrop = if (hazeState != null && supportsNativeBackdropBlur()) {
        val style = buildLaterboxHazeStyle(
            baseColor = baseColor,
            isDark = isDark,
            blurRadius = blurRadius,
            noiseFactor = noiseFactor
        )
        val childConfig = if (Build.VERSION.SDK_INT == Build.VERSION_CODES.S) {
            API31_HAZE_CHILD_CONFIG
        } else {
            AUTO_HAZE_CHILD_CONFIG
        }
        this.hazeChild(
            state = hazeState,
            style = style,
            block = childConfig
        )
    } else {
        this.background(tintBase.copy(alpha = fallbackAlpha))
    }
    return chromeBackdrop.laterboxChromeTouchBarrier()
}

object LaterboxHazeHelper {
    fun Modifier.applyBackdropSource(hazeState: HazeState?): Modifier =
        this.laterboxBackdropSource(hazeState)

    fun measureHeight(onMeasured: (Int) -> Unit): Modifier =
        Modifier.onSizeChanged { size -> onMeasured(size.height) }
}
