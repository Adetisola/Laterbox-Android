package com.laterbox.app.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

object LaterboxMotion {

    // Durations
    const val durationShort: Int = 120
    const val durationMedium: Int = 220
    const val durationSpatial: Int = 280
    const val durationLong: Int = 320

    // Easing Curves
    val standardEasing: Easing = FastOutSlowInEasing
    val decelerateEasing: Easing = LinearOutSlowInEasing
    val emphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val emphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)
    val spatialEasing: Easing = CubicBezierEasing(0.20f, 0.0f, 0.0f, 1.0f)

    fun <T> tweenSpec(
        durationMillis: Int = durationMedium,
        easing: Easing = standardEasing,
        reducedMotion: Boolean = false
    ): TweenSpec<T> {
        val effectiveDuration = if (reducedMotion) 0 else durationMillis
        return tween(durationMillis = effectiveDuration, easing = easing)
    }

    /** Short tactile feedback & micro-interactions (icon tints, press states, quick fades). */
    fun <T> shortInteractionSpec(reducedMotion: Boolean = false): TweenSpec<T> =
        tweenSpec(durationMillis = durationShort, easing = standardEasing, reducedMotion = reducedMotion)

    /** Standard UI state transitions (tabs, cards, chips). */
    fun <T> standardTransitionSpec(reducedMotion: Boolean = false): TweenSpec<T> =
        tweenSpec(durationMillis = durationMedium, easing = standardEasing, reducedMotion = reducedMotion)

    /** Emphasised screen / sheet / hero transitions. */
    fun <T> emphasizedTransitionSpec(reducedMotion: Boolean = false): TweenSpec<T> =
        tweenSpec(durationMillis = durationLong, easing = emphasizedDecelerate, reducedMotion = reducedMotion)

    /**
     * Coordinated spatial expansion preset (e.g., contextual bottom-dock expansion).
     * Critically-damped spring so rapid taps and interrupted reversals feel connected,
     * crisp, and settle quickly without long low-velocity tail frames on 60Hz hardware.
     */
    fun <T> spatialExpandSpec(reducedMotion: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (reducedMotion) {
            tween(durationMillis = 0)
        } else {
            spring(dampingRatio = 0.86f, stiffness = 420f)
        }

    /** Coordinated spatial collapse preset (brisk return to rest without snap). */
    fun <T> spatialCollapseSpec(reducedMotion: Boolean = false): androidx.compose.animation.core.FiniteAnimationSpec<T> =
        if (reducedMotion) {
            tween(durationMillis = 0)
        } else {
            spring(dampingRatio = 0.90f, stiffness = 480f)
        }

    const val pressScale: Float = 0.955f

    fun <T> springSpec(
        dampingRatio: Float = Spring.DampingRatioNoBouncy,
        stiffness: Float = Spring.StiffnessMediumLow,
        reducedMotion: Boolean = false
    ): SpringSpec<T> {
        return if (reducedMotion) {
            spring(dampingRatio = dampingRatio, stiffness = Spring.StiffnessHigh)
        } else {
            spring(dampingRatio = dampingRatio, stiffness = stiffness)
        }
    }

    fun <T> reboundSpringSpec(reducedMotion: Boolean = false): SpringSpec<T> {
        return if (reducedMotion) {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh)
        } else {
            spring(dampingRatio = 0.62f, stiffness = 420f)
        }
    }
}

val LocalLaterboxReducedMotion = androidx.compose.runtime.staticCompositionLocalOf<Boolean?> { null }

internal fun readSystemReducedMotion(context: Context): Boolean =
    try {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1.0f
        )
        scale == 0.0f
    } catch (_: Exception) {
        false
    }

@Composable
fun rememberReducedMotion(): Boolean {
    val provided = LocalLaterboxReducedMotion.current
    if (provided != null) return provided
    val context = LocalContext.current
    return remember(context) {
        readSystemReducedMotion(context)
    }
}
