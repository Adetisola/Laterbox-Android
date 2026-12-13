package com.laterbox.app.festive

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion
import kotlin.math.PI
import kotlin.math.sin

private data class SnowflakeSpec(
    val xFraction: Float,
    val ySeed: Float,
    val radiusDp: Float,
    val speedFractionPerSec: Float,
    val driftAmplitudeDp: Float,
    val driftFrequencyRad: Float,
    val phaseOffset: Float,
    val baseAlpha: Float,
)

private const val MAX_SNOWFLAKES = 78

private fun buildDeterministicSnowPool(): List<SnowflakeSpec> {
    // Deterministic LCG so particle layout is stable and zero-alloc after init
    var seed = 0x5EED1225L
    fun nextFloat(): Float {
        seed = (seed * 6364136223846793005L + 1442695040888963407L)
        return ((seed ushr 40).toInt() and 0xFFFFFF) / 16777216f
    }
    return List(MAX_SNOWFLAKES) { idx ->
        val depth = nextFloat() // 0 = far/small/slow, 1 = near/slightly larger
        SnowflakeSpec(
            xFraction = nextFloat(),
            ySeed = nextFloat(),
            radiusDp = 1.05f + depth * 1.65f,
            speedFractionPerSec = 0.035f + depth * 0.065f,
            driftAmplitudeDp = 6f + nextFloat() * 14f,
            driftFrequencyRad = 0.45f + nextFloat() * 0.85f,
            phaseOffset = (idx * 0.73f) + nextFloat() * (2f * PI.toFloat()),
            baseAlpha = 0.28f + depth * 0.46f,
        )
    }
}

/**
 * Maps 0..100 remote snowfall intensity to a restrained particle count and opacity scale.
 */
internal fun resolveSnowParticleCount(intensity: Int): Int {
    val clamped = intensity.coerceIn(0, 100)
    if (clamped == 0) return 0
    return when {
        clamped <= 25 -> 10 + ((clamped / 25f) * 14f).toInt()
        clamped <= 50 -> 24 + (((clamped - 25) / 25f) * 18f).toInt()
        clamped <= 75 -> 42 + (((clamped - 50) / 25f) * 18f).toInt()
        else -> 60 + (((clamped - 75) / 25f) * 18f).toInt()
    }.coerceIn(0, MAX_SNOWFLAKES)
}

/**
 * Lightweight, non-interactive snowfall layer rendered on a single Compose Canvas.
 * Uses pre-allocated deterministic particle specs, pauses when backgrounded, and
 * respects system reduced-motion settings.
 */
@Composable
fun FestiveSnowfallLayer(
    intensity: Int,
    modifier: Modifier = Modifier,
) {
    val particleCount = remember(intensity) { resolveSnowParticleCount(intensity) }
    if (particleCount <= 0) return

    val colors = LaterboxTheme.colors
    val reducedMotion = rememberReducedMotion()
    val lifecycleOwner = LocalLifecycleOwner.current
    val pool = remember { buildDeterministicSnowPool() }

    var elapsedSeconds by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lifecycleOwner, reducedMotion, particleCount) {
        if (reducedMotion) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastNanos = 0L
            while (true) {
                withFrameNanos { frameNanos ->
                    if (lastNanos != 0L) {
                        val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        elapsedSeconds += dt
                    }
                    lastNanos = frameNanos
                }
            }
        }
    }

    val flakeColor = if (colors.isDark) Color(0xFFEAF3FF) else Color(0xFF9EB9D6)
    val opacityScale = if (colors.isDark) 0.85f else 0.72f
    val activeCount = if (reducedMotion) (particleCount / 3).coerceAtLeast(6) else particleCount

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("festive_snowfall_layer")
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        for (i in 0 until activeCount) {
            val flake = pool[i]
            val yProgress = (flake.ySeed + elapsedSeconds * flake.speedFractionPerSec) % 1.04f
            val yPx = (yProgress - 0.02f) * h
            val driftPx = if (reducedMotion) {
                0f
            } else {
                sin(elapsedSeconds * flake.driftFrequencyRad + flake.phaseOffset) *
                    flake.driftAmplitudeDp.dp.toPx()
            }
            val xPx = ((flake.xFraction * w + driftPx) % w + w) % w
            val radiusPx = flake.radiusDp.dp.toPx()

            // Soft fade near the bottom dock so flakes settle naturally
            val bottomFade = if (yProgress > 0.88f) {
                ((1.02f - yProgress) / 0.14f).coerceIn(0f, 1f)
            } else {
                1f
            }
            val alpha = (flake.baseAlpha * opacityScale * bottomFade).coerceIn(0f, 0.85f)

            drawCircle(
                color = flakeColor.copy(alpha = alpha),
                radius = radiusPx,
                center = Offset(xPx, yPx),
            )
        }
    }
}

object FestiveHeaderFrostHelper {
    fun Modifier.applyFrost(enabled: Boolean, isDark: Boolean): Modifier =
        this.festiveHeaderFrost(enabled = enabled, isDark = isDark)
}

object FestiveDockFrostHelper {
    fun Modifier.applyFrost(enabled: Boolean, isDark: Boolean): Modifier =
        this.festiveDockFrost(enabled = enabled, isDark = isDark)
}

/**
 * Corner-concentrated crystalline frost + subtle branching ice cracks for the top header.
 * Leaves the central header area crisp and readable in both light and dark themes.
 */
fun Modifier.festiveHeaderFrost(
    enabled: Boolean,
    isDark: Boolean,
): Modifier = if (!enabled) {
    this
} else {
    this.drawWithCache {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) {
            return@drawWithCache onDrawWithContent { drawContent() }
        }
        val iceBase = if (isDark) Color(0xFFDCEEFF) else Color(0xFFA9C8E8)
        val iceHighlight = if (isDark) Color(0xFFF3F8FF) else Color(0xFFEAF4FF)

        val cornerRadius = (h * 1.45f).coerceAtLeast(1f)
        val topLeftBrush = Brush.radialGradient(
            colors = listOf(
                iceHighlight.copy(alpha = if (isDark) 0.24f else 0.36f),
                iceBase.copy(alpha = if (isDark) 0.11f else 0.18f),
                Color.Transparent,
            ),
            center = Offset(0f, 0f),
            radius = cornerRadius,
        )
        val topRightBrush = Brush.radialGradient(
            colors = listOf(
                iceHighlight.copy(alpha = if (isDark) 0.24f else 0.36f),
                iceBase.copy(alpha = if (isDark) 0.11f else 0.18f),
                Color.Transparent,
            ),
            center = Offset(w, 0f),
            radius = cornerRadius,
        )
        val topEdgeSheen = Brush.verticalGradient(
            colors = listOf(
                iceHighlight.copy(alpha = if (isDark) 0.14f else 0.22f),
                Color.Transparent,
            ),
            startY = 0f,
            endY = (h * 0.34f).coerceAtLeast(1f),
        )

        // Delicate branching crystalline cracks anchored in top corners
        val crackPath = Path().apply {
            val cW = (w * 0.14f).coerceAtMost(72.dp.toPx())
            val cH = (h * 0.55f).coerceAtMost(36.dp.toPx())
            // Left corner crystal branches
            moveTo(0f, cH * 0.22f)
            lineTo(cW * 0.42f, cH * 0.48f)
            lineTo(cW * 0.78f, cH * 0.34f)
            moveTo(cW * 0.42f, cH * 0.48f)
            lineTo(cW * 0.58f, cH * 0.85f)
            moveTo(cW * 0.18f, 0f)
            lineTo(cW * 0.34f, cH * 0.28f)
            // Right corner crystal branches
            moveTo(w, cH * 0.25f)
            lineTo(w - cW * 0.44f, cH * 0.52f)
            lineTo(w - cW * 0.82f, cH * 0.36f)
            moveTo(w - cW * 0.44f, cH * 0.52f)
            lineTo(w - cW * 0.60f, cH * 0.88f)
            moveTo(w - cW * 0.20f, 0f)
            lineTo(w - cW * 0.35f, cH * 0.30f)
        }
        val crackStroke = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)

        onDrawWithContent {
            drawContent()
            drawRect(brush = topEdgeSheen)
            drawRect(brush = topLeftBrush)
            drawRect(brush = topRightBrush)
            drawPath(
                path = crackPath,
                color = iceHighlight.copy(alpha = if (isDark) 0.24f else 0.42f),
                style = crackStroke,
            )
        }
    }
}

/**
 * Permanent, constant-appearance accumulated snow banks and frosted corners along the
 * upper edge of the bottom navigation dock. Independent of falling snow intensity.
 */
fun Modifier.festiveDockFrost(
    enabled: Boolean,
    isDark: Boolean,
): Modifier = if (!enabled) {
    this
} else {
    this.drawWithCache {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) {
            return@drawWithCache onDrawWithContent { drawContent() }
        }
        val snowColor = if (isDark) Color(0xFFECF4FF) else Color(0xFFFFFFFF)
        val iceTint = if (isDark) Color(0xFFBBD8F6) else Color(0xFF9AC0E6)

        val cornerRadius = (h * 1.15f).coerceAtLeast(1f)
        val leftCornerFrost = Brush.radialGradient(
            colors = listOf(
                iceTint.copy(alpha = if (isDark) 0.24f else 0.32f),
                Color.Transparent,
            ),
            center = Offset(0f, 0f),
            radius = cornerRadius,
        )
        val rightCornerFrost = Brush.radialGradient(
            colors = listOf(
                iceTint.copy(alpha = if (isDark) 0.24f else 0.32f),
                Color.Transparent,
            ),
            center = Offset(w, 0f),
            radius = cornerRadius,
        )

        // Organic irregular snow banks resting along the upper edge of the dock
        val bankPath = Path().apply {
            val maxBank = 6.5.dp.toPx()
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w, maxBank * 0.85f)
            cubicTo(
                w * 0.90f, maxBank * 1.05f,
                w * 0.80f, maxBank * 0.32f,
                w * 0.68f, maxBank * 0.55f,
            )
            cubicTo(
                w * 0.56f, maxBank * 0.78f,
                w * 0.44f, maxBank * 0.28f,
                w * 0.31f, maxBank * 0.52f,
            )
            cubicTo(
                w * 0.19f, maxBank * 0.76f,
                w * 0.09f, maxBank * 1.05f,
                0f, maxBank * 0.90f,
            )
            close()
        }

        val snowFill = Brush.verticalGradient(
            colors = listOf(
                snowColor.copy(alpha = if (isDark) 0.78f else 0.92f),
                iceTint.copy(alpha = if (isDark) 0.22f else 0.35f),
            ),
            startY = 0f,
            endY = 7.dp.toPx().coerceAtLeast(1f),
        )

        // Subtle corner ice cracks extending inward from outer corners
        val crackPath = Path().apply {
            val cW = (w * 0.12f).coerceAtMost(56.dp.toPx())
            val cH = (h * 0.42f).coerceAtMost(26.dp.toPx())
            moveTo(0f, cH * 0.35f)
            lineTo(cW * 0.48f, cH * 0.62f)
            lineTo(cW * 0.85f, cH * 0.46f)
            moveTo(w, cH * 0.38f)
            lineTo(w - cW * 0.50f, cH * 0.64f)
            lineTo(w - cW * 0.86f, cH * 0.48f)
        }
        val crackStroke = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)

        onDrawWithContent {
            drawContent()
            drawRect(brush = leftCornerFrost)
            drawRect(brush = rightCornerFrost)
            drawPath(path = bankPath, brush = snowFill)
            drawPath(
                path = crackPath,
                color = snowColor.copy(alpha = if (isDark) 0.26f else 0.45f),
                style = crackStroke,
            )
        }
    }
}

/**
 * Bespoke vector Christmas hat overlay positioned naturally on the upper-right corner
 * of the Laterbox brand mark without altering the canonical logo asset.
 */
@Composable
fun LaterboxChristmasHatOverlay(
    markSize: Dp,
    modifier: Modifier = Modifier,
) {
    val hatWidth = markSize * 0.74f
    val hatHeight = markSize * 0.58f
    Canvas(
        modifier = modifier
            .size(width = hatWidth, height = hatHeight)
            .offset(x = markSize * 0.14f, y = -(markSize * 0.20f))
            .testTag("festive_christmas_hat")
    ) {
        val w = size.width
        val h = size.height

        // Subtle shadow beneath brim so hat stays crisp in light & dark themes
        drawOval(
            color = Color.Black.copy(alpha = 0.22f),
            topLeft = Offset(w * 0.06f, h * 0.70f),
            size = androidx.compose.ui.geometry.Size(w * 0.76f, h * 0.26f),
        )

        // Crimson hat cone with gentle festive droop toward the right
        val conePath = Path().apply {
            moveTo(w * 0.10f, h * 0.76f)
            cubicTo(
                w * 0.18f, h * 0.22f,
                w * 0.56f, h * 0.02f,
                w * 0.86f, h * 0.34f,
            )
            cubicTo(
                w * 0.74f, h * 0.42f,
                w * 0.70f, h * 0.62f,
                w * 0.74f, h * 0.78f,
            )
            close()
        }
        drawPath(
            path = conePath,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFFD43030), Color(0xFF9F1B1B)),
                start = Offset(w * 0.2f, h * 0.1f),
                end = Offset(w * 0.8f, h * 0.8f),
            ),
        )

        // Soft white fur trim along the lower rim
        val trimPath = Path().apply {
            moveTo(w * 0.05f, h * 0.75f)
            cubicTo(
                w * 0.28f, h * 0.65f,
                w * 0.56f, h * 0.67f,
                w * 0.79f, h * 0.79f,
            )
            cubicTo(
                w * 0.76f, h * 0.94f,
                w * 0.52f, h * 0.90f,
                w * 0.28f, h * 0.88f,
            )
            cubicTo(
                w * 0.14f, h * 0.88f,
                w * 0.03f, h * 0.85f,
                w * 0.05f, h * 0.75f,
            )
            close()
        }
        drawPath(path = trimPath, color = Color(0xFFFBF9F5))

        // White pom-pom at the tip
        drawCircle(
            color = Color.Black.copy(alpha = 0.14f),
            radius = h * 0.16f,
            center = Offset(w * 0.88f, h * 0.38f),
        )
        drawCircle(
            color = Color(0xFFFBF9F5),
            radius = h * 0.15f,
            center = Offset(w * 0.87f, h * 0.36f),
        )
    }
}

/**
 * Renders the Laterbox brand mark with an optional Christmas hat overlay when active
 * on a primary festive surface. Preserves the canonical `ic_laterbox_brand_mark` drawable.
 */
@Composable
fun FestiveLaterboxBrandMark(
    markSize: Dp,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    imageTestTag: String = "laterbox_brand_mark",
) {
    val festiveState = LocalFestiveExperienceState.current
    val surfaceActive = LocalFestiveSurfaceActive.current
    val showHat = surfaceActive && festiveState.isSantaHatEnabled

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(id = com.laterbox.app.R.drawable.ic_laterbox_brand_mark),
            contentDescription = "Laterbox logo",
            modifier = Modifier
                .size(markSize)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(cornerRadius))
                .testTag(imageTestTag),
        )
        if (showHat) {
            LaterboxChristmasHatOverlay(
                markSize = markSize,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

internal enum class FestiveHeaderSlotKind {
    PRIMARY_LABEL,
    CHRISTMAS_GREETING,
    NEW_YEAR_COUNTDOWN,
}

/**
 * Shared vertical fade+slide transition matching HomeScreen's existing header animation.
 * Keeps header height constant and prevents horizontal layout shifts.
 */
@Composable
fun FestiveRotatingHeaderLabel(
    primaryText: String,
    primaryStyle: TextStyle,
    includeChristmasGreeting: Boolean,
    modifier: Modifier = Modifier,
    primaryTestTag: String = "laterbox_brand_wordmark",
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val reducedMotion = rememberReducedMotion()
    val festiveState = LocalFestiveExperienceState.current
    val surfaceActive = LocalFestiveSurfaceActive.current
    val rotationStep = LocalFestiveHeaderRotationStep.current

    val slots = remember(
        surfaceActive,
        includeChristmasGreeting,
        festiveState.isChristmasGreetingActive,
        festiveState.isCountdownActive,
    ) {
        buildList {
            add(FestiveHeaderSlotKind.PRIMARY_LABEL)
            if (surfaceActive && includeChristmasGreeting && festiveState.isChristmasGreetingActive) {
                add(FestiveHeaderSlotKind.CHRISTMAS_GREETING)
            }
            if (surfaceActive && festiveState.isCountdownActive) {
                add(FestiveHeaderSlotKind.NEW_YEAR_COUNTDOWN)
            }
        }
    }

    val activeSlot = slots[Math.floorMod(rotationStep, slots.size)]

    if (slots.size == 1) {
        Text(
            text = primaryText,
            style = primaryStyle,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.testTag(primaryTestTag),
        )
        return
    }

    AnimatedContent(
        targetState = activeSlot,
        transitionSpec = {
            if (reducedMotion) {
                ContentTransform(
                    targetContentEnter = fadeIn(tween(0)),
                    initialContentExit = fadeOut(tween(0)),
                )
            } else {
                ContentTransform(
                    targetContentEnter = fadeIn(tween(340)) + slideInVertically(
                        animationSpec = tween(340),
                        initialOffsetY = { it / 4 },
                    ),
                    initialContentExit = fadeOut(tween(260)) + slideOutVertically(
                        animationSpec = tween(260),
                        targetOffsetY = { -it / 4 },
                    ),
                )
            }
        },
        modifier = modifier,
        label = "festive_header_rotation",
    ) { slot ->
        when (slot) {
            FestiveHeaderSlotKind.PRIMARY_LABEL -> Text(
                text = primaryText,
                style = primaryStyle,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(primaryTestTag),
            )
            FestiveHeaderSlotKind.CHRISTMAS_GREETING -> {
                val safeGreetingSizeSp = if (primaryStyle.fontSize.isSp && primaryStyle.fontSize.value.isFinite()) {
                    minOf(primaryStyle.fontSize.value, 22f).sp
                } else {
                    22.sp
                }
                Text(
                    text = festiveState.christmasGreetingText,
                    style = primaryStyle.copy(fontSize = safeGreetingSizeSp),
                    color = if (colors.isDark) Color(0xFFF6DEC2) else Color(0xFF9C2525),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("festive_header_christmas_greeting"),
                )
            }
            FestiveHeaderSlotKind.NEW_YEAR_COUNTDOWN -> {
                val liveCountdownText = LocalFestiveCountdownState.current.value
                    .ifBlank { festiveState.countdownFormatted }
                Text(
                    text = liveCountdownText,
                    style = typography.metadataMono.copy(
                        fontSize = 15.sp,
                        lineHeight = primaryStyle.lineHeight,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = if (colors.isDark) Color(0xFFF4E2BC) else colors.accentPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("festive_header_countdown"),
                )
            }
        }
    }
}
