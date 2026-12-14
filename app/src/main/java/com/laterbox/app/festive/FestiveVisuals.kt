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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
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

internal enum class SnowParticleShape {
    CIRCLE,
    OVAL,
    SOFT_BLOB,
}

internal data class SnowflakeSpec(
    val xFraction: Float,
    val ySeed: Float,
    val radiusDp: Float,
    val speedFractionPerSec: Float,
    val driftAmplitudeDp: Float,
    val driftFrequencyRad: Float,
    val phaseOffset: Float,
    val baseAlpha: Float,
    val shape: SnowParticleShape,
    val aspectRatio: Float,
    val rotationDeg: Float,
    val lobeOffsetXFraction: Float,
    val lobeOffsetYFraction: Float,
    val lobeRadiusScale: Float,
)

private const val MAX_SNOWFLAKES = 78

internal fun buildDeterministicSnowPool(): List<SnowflakeSpec> {
    // Deterministic LCG so particle layout and shapes are stable and zero-alloc after init
    var seed = 0x5EED1225L
    fun nextFloat(): Float {
        seed = (seed * 6364136223846793005L + 1442695040888963407L)
        return ((seed ushr 40).toInt() and 0xFFFFFF) / 16777216f
    }
    return List(MAX_SNOWFLAKES) { idx ->
        val depth = nextFloat() // 0 = far/small/slow, 1 = near/slightly larger
        val xFraction = nextFloat()
        val ySeed = nextFloat()
        val driftAmplitudeDp = 6f + nextFloat() * 14f
        val driftFrequencyRad = 0.45f + nextFloat() * 0.85f
        val phaseOffset = (idx * 0.73f) + nextFloat() * (2f * PI.toFloat())
        val shapeRoll = nextFloat()
        val shape = when {
            shapeRoll < 0.65f -> SnowParticleShape.CIRCLE
            shapeRoll < 0.87f -> SnowParticleShape.OVAL
            else -> SnowParticleShape.SOFT_BLOB
        }
        val aspectRatio = 0.68f + nextFloat() * 0.20f
        val rotationDeg = nextFloat() * 180f
        val lobeOffsetXFraction = (nextFloat() - 0.5f) * 0.68f
        val lobeOffsetYFraction = (nextFloat() - 0.5f) * 0.56f
        val lobeRadiusScale = 0.62f + nextFloat() * 0.22f
        SnowflakeSpec(
            xFraction = xFraction,
            ySeed = ySeed,
            radiusDp = 1.05f + depth * 1.65f,
            speedFractionPerSec = 0.035f + depth * 0.065f,
            driftAmplitudeDp = driftAmplitudeDp,
            driftFrequencyRad = driftFrequencyRad,
            phaseOffset = phaseOffset,
            baseAlpha = 0.28f + depth * 0.46f,
            shape = shape,
            aspectRatio = aspectRatio,
            rotationDeg = rotationDeg,
            lobeOffsetXFraction = lobeOffsetXFraction,
            lobeOffsetYFraction = lobeOffsetYFraction,
            lobeRadiusScale = lobeRadiusScale,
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
            val tint = flakeColor.copy(alpha = alpha)

            when (flake.shape) {
                SnowParticleShape.CIRCLE -> {
                    drawCircle(
                        color = tint,
                        radius = radiusPx,
                        center = Offset(xPx, yPx),
                    )
                }
                SnowParticleShape.OVAL -> {
                    val rx = radiusPx * 1.12f
                    val ry = (radiusPx * flake.aspectRatio).coerceAtLeast(0.75f)
                    withTransform({
                        rotate(degrees = flake.rotationDeg, pivot = Offset(xPx, yPx))
                    }) {
                        drawOval(
                            color = tint,
                            topLeft = Offset(xPx - rx, yPx - ry),
                            size = Size(rx * 2f, ry * 2f),
                        )
                    }
                }
                SnowParticleShape.SOFT_BLOB -> {
                    // Two gently overlapping soft snow puffs creating an organic irregular outline
                    // without per-frame Path allocations.
                    drawCircle(
                        color = tint,
                        radius = radiusPx * 0.92f,
                        center = Offset(xPx, yPx),
                    )
                    drawCircle(
                        color = flakeColor.copy(alpha = (alpha * 0.82f).coerceIn(0f, 0.85f)),
                        radius = radiusPx * flake.lobeRadiusScale,
                        center = Offset(
                            xPx + radiusPx * flake.lobeOffsetXFraction,
                            yPx + radiusPx * flake.lobeOffsetYFraction,
                        ),
                    )
                }
            }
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
 * Bottom-corner crystalline frost with layered translucent ice facets, asymmetrical branching
 * micro-fractures, and subtle bevel highlights for top headers.
 * Renders BEFORE [drawContent] so the logo, wordmark, text, and action buttons stay crisp on top.
 * Leaves the central header area clean in both light and dark themes.
 */
fun Modifier.festiveHeaderFrost(
    enabled: Boolean,
    isDark: Boolean,
): Modifier = this.drawWithCache {
    val w = size.width
    val h = size.height
    if (!enabled || w <= 0f || h <= 0f) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }

    val iceBase = if (isDark) Color(0xFFD6EAFF) else Color(0xFF9AC0E6)
    val iceHighlight = if (isDark) Color(0xFFF5FAFF) else Color(0xFFEFF7FF)
    val iceShadow = if (isDark) Color(0xFF5B82AC) else Color(0xFF5C86B4)

    val cornerRadius = (h * 1.38f).coerceAtLeast(1f)
    val bottomLeftGlow = Brush.radialGradient(
        colors = listOf(
            iceHighlight.copy(alpha = if (isDark) 0.22f else 0.34f),
            iceBase.copy(alpha = if (isDark) 0.10f else 0.17f),
            Color.Transparent,
        ),
        center = Offset(0f, h),
        radius = cornerRadius,
    )
    val bottomRightGlow = Brush.radialGradient(
        colors = listOf(
            iceHighlight.copy(alpha = if (isDark) 0.21f else 0.32f),
            iceBase.copy(alpha = if (isDark) 0.09f else 0.16f),
            Color.Transparent,
        ),
        center = Offset(w, h),
        radius = cornerRadius * 0.94f,
    )
    val bottomEdgeSheen = Brush.verticalGradient(
        colors = listOf(
            Color.Transparent,
            iceBase.copy(alpha = if (isDark) 0.07f else 0.12f),
            iceHighlight.copy(alpha = if (isDark) 0.15f else 0.23f),
        ),
        startY = (h * 0.64f).coerceAtLeast(0f),
        endY = h,
    )

    val cW = (w * 0.18f).coerceAtMost(84.dp.toPx())
    val cH = (h * 0.54f).coerceAtMost(36.dp.toPx())
    val bevelShift = 0.65.dp.toPx()

    // Layered translucent angular crystal facets anchored in bottom-left & bottom-right corners
    val leftPrimaryFacet = Path().apply {
        moveTo(0f, h)
        lineTo(0f, h - cH * 0.68f)
        lineTo(cW * 0.24f, h - cH * 0.44f)
        lineTo(cW * 0.52f, h - cH * 0.26f)
        lineTo(cW * 0.86f, h - cH * 0.06f)
        lineTo(cW * 0.94f, h)
        close()
    }
    val leftOverlapFacet = Path().apply {
        moveTo(0f, h)
        lineTo(0f, h - cH * 0.36f)
        lineTo(cW * 0.34f, h - cH * 0.56f)
        lineTo(cW * 0.58f, h - cH * 0.18f)
        lineTo(cW * 0.44f, h)
        close()
    }
    // Small irregular frozen patch along the lower-left inner edge
    val leftEdgePatch = Path().apply {
        moveTo(cW * 1.05f, h)
        cubicTo(
            cW * 1.12f, h - cH * 0.14f,
            cW * 1.28f, h - cH * 0.18f,
            cW * 1.40f, h - cH * 0.04f,
        )
        lineTo(cW * 1.44f, h)
        close()
    }

    // Intentionally asymmetrical right-corner crystal facets (slightly taller, narrower footprint)
    val rightPrimaryFacet = Path().apply {
        moveTo(w, h)
        lineTo(w, h - cH * 0.78f)
        lineTo(w - cW * 0.20f, h - cH * 0.52f)
        lineTo(w - cW * 0.46f, h - cH * 0.32f)
        lineTo(w - cW * 0.76f, h - cH * 0.08f)
        lineTo(w - cW * 0.84f, h)
        close()
    }
    val rightOverlapFacet = Path().apply {
        moveTo(w, h)
        lineTo(w, h - cH * 0.40f)
        lineTo(w - cW * 0.30f, h - cH * 0.62f)
        lineTo(w - cW * 0.54f, h - cH * 0.20f)
        lineTo(w - cW * 0.38f, h)
        close()
    }
    val rightEdgePatch = Path().apply {
        moveTo(w - cW * 0.96f, h)
        cubicTo(
            w - cW * 1.04f, h - cH * 0.16f,
            w - cW * 1.18f, h - cH * 0.12f,
            w - cW * 1.28f, h - cH * 0.03f,
        )
        lineTo(w - cW * 1.32f, h)
        close()
    }

    val leftFacetBrush = Brush.linearGradient(
        colors = listOf(
            iceHighlight.copy(alpha = if (isDark) 0.18f else 0.30f),
            iceBase.copy(alpha = if (isDark) 0.06f else 0.12f),
        ),
        start = Offset(0f, h),
        end = Offset(cW * 0.90f, h - cH * 0.65f),
    )
    val rightFacetBrush = Brush.linearGradient(
        colors = listOf(
            iceHighlight.copy(alpha = if (isDark) 0.17f else 0.28f),
            iceBase.copy(alpha = if (isDark) 0.05f else 0.11f),
        ),
        start = Offset(w, h),
        end = Offset(w - cW * 0.84f, h - cH * 0.72f),
    )
    val overlapFacetColor = iceBase.copy(alpha = if (isDark) 0.11f else 0.19f)
    val overlapEdgeColor = iceShadow.copy(alpha = if (isDark) 0.16f else 0.22f)
    val patchColor = iceHighlight.copy(alpha = if (isDark) 0.11f else 0.20f)

    // Primary asymmetrical branching fractures growing upward/inward from bottom corners
    val primaryFractures = Path().apply {
        // Bottom-left primary branches
        moveTo(0f, h - cH * 0.16f)
        lineTo(cW * 0.28f, h - cH * 0.36f)
        lineTo(cW * 0.56f, h - cH * 0.24f)
        lineTo(cW * 0.82f, h - cH * 0.34f)
        moveTo(cW * 0.28f, h - cH * 0.36f)
        lineTo(cW * 0.42f, h - cH * 0.72f)
        moveTo(cW * 0.14f, h)
        lineTo(cW * 0.30f, h - cH * 0.22f)
        // Bottom-right primary branches (asymmetrical angles & lengths)
        moveTo(w, h - cH * 0.22f)
        lineTo(w - cW * 0.24f, h - cH * 0.44f)
        lineTo(w - cW * 0.52f, h - cH * 0.30f)
        lineTo(w - cW * 0.74f, h - cH * 0.40f)
        moveTo(w - cW * 0.24f, h - cH * 0.44f)
        lineTo(w - cW * 0.36f, h - cH * 0.82f)
        moveTo(w - cW * 0.16f, h)
        lineTo(w - cW * 0.34f, h - cH * 0.26f)
    }

    // Secondary & tertiary micro-cracks branching off primary fractures
    val microFractures = Path().apply {
        // Left micro-branches
        moveTo(cW * 0.36f, h - cH * 0.56f)
        lineTo(cW * 0.52f, h - cH * 0.64f)
        moveTo(cW * 0.56f, h - cH * 0.24f)
        lineTo(cW * 0.68f, h - cH * 0.11f)
        moveTo(cW * 0.20f, h - cH * 0.28f)
        lineTo(cW * 0.12f, h - cH * 0.52f)
        // Right micro-branches
        moveTo(w - cW * 0.31f, h - cH * 0.64f)
        lineTo(w - cW * 0.48f, h - cH * 0.70f)
        moveTo(w - cW * 0.52f, h - cH * 0.30f)
        lineTo(w - cW * 0.64f, h - cH * 0.14f)
        moveTo(w - cW * 0.18f, h - cH * 0.34f)
        lineTo(w - cW * 0.09f, h - cH * 0.58f)
    }

    // Fine bevel-like specular highlights along crystal ridges
    val bevelHighlights = Path().apply {
        moveTo(bevelShift, h - cH * 0.66f - bevelShift)
        lineTo(cW * 0.24f + bevelShift, h - cH * 0.44f - bevelShift)
        lineTo(cW * 0.52f + bevelShift, h - cH * 0.26f - bevelShift)
        moveTo(w - bevelShift, h - cH * 0.76f - bevelShift)
        lineTo(w - cW * 0.20f - bevelShift, h - cH * 0.52f - bevelShift)
        lineTo(w - cW * 0.46f - bevelShift, h - cH * 0.32f - bevelShift)
    }

    val primaryStroke = Stroke(width = 0.95.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val microStroke = Stroke(width = 0.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val bevelStroke = Stroke(width = 0.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val facetEdgeStroke = Stroke(width = 0.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

    onDrawWithContent {
        // Draw frost backdrop BEFORE foreground header content so logo, text & buttons stay crisp
        drawRect(brush = bottomEdgeSheen)
        drawRect(brush = bottomLeftGlow)
        drawRect(brush = bottomRightGlow)
        drawPath(path = leftPrimaryFacet, brush = leftFacetBrush)
        drawPath(path = rightPrimaryFacet, brush = rightFacetBrush)
        drawPath(path = leftOverlapFacet, color = overlapFacetColor)
        drawPath(path = rightOverlapFacet, color = overlapFacetColor)
        drawPath(path = leftOverlapFacet, color = overlapEdgeColor, style = facetEdgeStroke)
        drawPath(path = rightOverlapFacet, color = overlapEdgeColor, style = facetEdgeStroke)
        drawPath(path = leftEdgePatch, color = patchColor)
        drawPath(path = rightEdgePatch, color = patchColor)
        drawPath(
            path = primaryFractures,
            color = iceHighlight.copy(alpha = if (isDark) 0.24f else 0.36f),
            style = primaryStroke,
        )
        drawPath(
            path = microFractures,
            color = iceBase.copy(alpha = if (isDark) 0.19f else 0.30f),
            style = microStroke,
        )
        drawPath(
            path = bevelHighlights,
            color = iceHighlight.copy(alpha = if (isDark) 0.26f else 0.38f),
            style = bevelStroke,
        )
        drawContent()
    }
}

/**
 * Permanent, constant-appearance accumulated snow banks (natural irregular silhouette preserving
 * ~6.5dp reference thickness) and layered top-corner crystalline frost along the bottom navigation
 * dock. Renders BEFORE [drawContent] so dock icons and labels stay crisp on top.
 */
fun Modifier.festiveDockFrost(
    enabled: Boolean,
    isDark: Boolean,
): Modifier = this.drawWithCache {
    val w = size.width
    val h = size.height
    if (!enabled || w <= 0f || h <= 0f) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }

    val snowColor = if (isDark) Color(0xFFECF4FF) else Color(0xFFFFFFFF)
    val iceTint = if (isDark) Color(0xFFBBD8F6) else Color(0xFF96BCE3)
    val iceHighlight = if (isDark) Color(0xFFF5FAFF) else Color(0xFFEFF7FF)
    val iceShadow = if (isDark) Color(0xFF5A80AA) else Color(0xFF5B85B2)

    val cornerRadius = (h * 1.15f).coerceAtLeast(1f)
    val leftCornerFrost = Brush.radialGradient(
        colors = listOf(
            iceTint.copy(alpha = if (isDark) 0.22f else 0.30f),
            Color.Transparent,
        ),
        center = Offset(0f, 0f),
        radius = cornerRadius,
    )
    val rightCornerFrost = Brush.radialGradient(
        colors = listOf(
            iceTint.copy(alpha = if (isDark) 0.21f else 0.29f),
            Color.Transparent,
        ),
        center = Offset(w, 0f),
        radius = cornerRadius * 0.95f,
    )

    // Layered top-corner crystal facets (asymmetrical between left & right)
    val cW = (w * 0.15f).coerceAtMost(68.dp.toPx())
    val cH = (h * 0.44f).coerceAtMost(28.dp.toPx())
    val bevelShift = 0.6.dp.toPx()

    val leftFacet = Path().apply {
        moveTo(0f, 0f)
        lineTo(cW * 0.82f, 0f)
        lineTo(cW * 0.56f, cH * 0.30f)
        lineTo(cW * 0.24f, cH * 0.52f)
        lineTo(0f, cH * 0.72f)
        close()
    }
    val leftOverlap = Path().apply {
        moveTo(0f, 0f)
        lineTo(cW * 0.44f, 0f)
        lineTo(cW * 0.54f, cH * 0.26f)
        lineTo(cW * 0.28f, cH * 0.62f)
        lineTo(0f, cH * 0.42f)
        close()
    }
    val rightFacet = Path().apply {
        moveTo(w, 0f)
        lineTo(w - cW * 0.76f, 0f)
        lineTo(w - cW * 0.48f, cH * 0.34f)
        lineTo(w - cW * 0.20f, cH * 0.58f)
        lineTo(w, cH * 0.78f)
        close()
    }
    val rightOverlap = Path().apply {
        moveTo(w, 0f)
        lineTo(w - cW * 0.38f, 0f)
        lineTo(w - cW * 0.50f, cH * 0.28f)
        lineTo(w - cW * 0.24f, cH * 0.66f)
        lineTo(w, cH * 0.44f)
        close()
    }

    val leftFacetBrush = Brush.linearGradient(
        colors = listOf(
            iceHighlight.copy(alpha = if (isDark) 0.17f else 0.28f),
            iceTint.copy(alpha = if (isDark) 0.05f else 0.10f),
        ),
        start = Offset(0f, 0f),
        end = Offset(cW * 0.80f, cH * 0.70f),
    )
    val rightFacetBrush = Brush.linearGradient(
        colors = listOf(
            iceHighlight.copy(alpha = if (isDark) 0.16f else 0.26f),
            iceTint.copy(alpha = if (isDark) 0.05f else 0.10f),
        ),
        start = Offset(w, 0f),
        end = Offset(w - cW * 0.76f, cH * 0.76f),
    )
    val overlapColor = iceTint.copy(alpha = if (isDark) 0.10f else 0.18f)
    val overlapEdgeColor = iceShadow.copy(alpha = if (isDark) 0.15f else 0.22f)

    // Asymmetrical branching top-corner ice fractures + micro-cracks
    val primaryFractures = Path().apply {
        moveTo(0f, cH * 0.24f)
        lineTo(cW * 0.30f, cH * 0.46f)
        lineTo(cW * 0.62f, cH * 0.32f)
        lineTo(cW * 0.86f, cH * 0.44f)
        moveTo(cW * 0.30f, cH * 0.46f)
        lineTo(cW * 0.44f, cH * 0.84f)
        // Right corner (slightly steeper inward growth)
        moveTo(w, cH * 0.28f)
        lineTo(w - cW * 0.26f, cH * 0.50f)
        lineTo(w - cW * 0.58f, cH * 0.36f)
        lineTo(w - cW * 0.80f, cH * 0.46f)
        moveTo(w - cW * 0.26f, cH * 0.50f)
        lineTo(w - cW * 0.38f, cH * 0.88f)
    }
    val microFractures = Path().apply {
        moveTo(cW * 0.38f, cH * 0.66f)
        lineTo(cW * 0.54f, cH * 0.72f)
        moveTo(cW * 0.62f, cH * 0.32f)
        lineTo(cW * 0.72f, cH * 0.16f)
        moveTo(w - cW * 0.33f, cH * 0.70f)
        lineTo(w - cW * 0.49f, cH * 0.78f)
        moveTo(w - cW * 0.58f, cH * 0.36f)
        lineTo(w - cW * 0.68f, cH * 0.18f)
    }
    val bevelHighlights = Path().apply {
        moveTo(bevelShift, cH * 0.70f + bevelShift)
        lineTo(cW * 0.24f + bevelShift, cH * 0.52f + bevelShift)
        lineTo(cW * 0.56f + bevelShift, cH * 0.30f + bevelShift)
        moveTo(w - bevelShift, cH * 0.76f + bevelShift)
        lineTo(w - cW * 0.20f - bevelShift, cH * 0.58f + bevelShift)
        lineTo(w - cW * 0.48f - bevelShift, cH * 0.34f + bevelShift)
    }

    // Natural settled snow bank along upper edge of dock:
    // Preserves ~6.5dp reference thickness while replacing the flat top straight line with
    // organic asymmetrical mounds, shallow dips, and varied widths.
    val maxBank = 6.5.dp.toPx()
    val snowTopRim = Path().apply {
        moveTo(0f, maxBank * 0.10f)
        // Left shoulder mound -> shallow dip
        cubicTo(
            w * 0.05f, 0f,
            w * 0.12f, maxBank * 0.02f,
            w * 0.19f, maxBank * 0.28f,
        )
        // Mid-left broader settled heap
        cubicTo(
            w * 0.26f, maxBank * 0.40f,
            w * 0.34f, maxBank * 0.06f,
            w * 0.44f, maxBank * 0.16f,
        )
        // Center-right shallow saddle -> smaller irregular mound
        cubicTo(
            w * 0.52f, maxBank * 0.28f,
            w * 0.59f, maxBank * 0.36f,
            w * 0.67f, maxBank * 0.14f,
        )
        // Right-side uneven drift -> outer corner heap
        cubicTo(
            w * 0.74f, maxBank * 0.02f,
            w * 0.81f, maxBank * 0.32f,
            w * 0.89f, maxBank * 0.18f,
        )
        cubicTo(
            w * 0.94f, maxBank * 0.04f,
            w * 0.98f, maxBank * 0.02f,
            w, maxBank * 0.12f,
        )
    }

    val bankPath = Path().apply {
        addPath(snowTopRim)
        // Settled underside tapering organically across the dock's top lip (~6.5dp max depth)
        lineTo(w, maxBank * 0.84f)
        cubicTo(
            w * 0.91f, maxBank * 1.00f,
            w * 0.82f, maxBank * 0.54f,
            w * 0.71f, maxBank * 0.74f,
        )
        cubicTo(
            w * 0.61f, maxBank * 0.90f,
            w * 0.50f, maxBank * 0.48f,
            w * 0.38f, maxBank * 0.68f,
        )
        cubicTo(
            w * 0.26f, maxBank * 0.88f,
            w * 0.13f, maxBank * 1.02f,
            0f, maxBank * 0.86f,
        )
        close()
    }

    val snowFill = Brush.verticalGradient(
        colors = listOf(
            snowColor.copy(alpha = if (isDark) 0.78f else 0.92f),
            iceTint.copy(alpha = if (isDark) 0.22f else 0.34f),
        ),
        startY = 0f,
        endY = 7.dp.toPx().coerceAtLeast(1f),
    )

    val primaryStroke = Stroke(width = 0.95.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val microStroke = Stroke(width = 0.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val bevelStroke = Stroke(width = 0.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val facetEdgeStroke = Stroke(width = 0.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val snowRimStroke = Stroke(width = 0.85.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

    onDrawWithContent {
        // Draw dock frost & snow accumulation BEFORE foreground navigation controls
        drawRect(brush = leftCornerFrost)
        drawRect(brush = rightCornerFrost)
        drawPath(path = leftFacet, brush = leftFacetBrush)
        drawPath(path = rightFacet, brush = rightFacetBrush)
        drawPath(path = leftOverlap, color = overlapColor)
        drawPath(path = rightOverlap, color = overlapColor)
        drawPath(path = leftOverlap, color = overlapEdgeColor, style = facetEdgeStroke)
        drawPath(path = rightOverlap, color = overlapEdgeColor, style = facetEdgeStroke)
        drawPath(
            path = primaryFractures,
            color = iceHighlight.copy(alpha = if (isDark) 0.23f else 0.36f),
            style = primaryStroke,
        )
        drawPath(
            path = microFractures,
            color = iceTint.copy(alpha = if (isDark) 0.18f else 0.28f),
            style = microStroke,
        )
        drawPath(
            path = bevelHighlights,
            color = iceHighlight.copy(alpha = if (isDark) 0.25f else 0.38f),
            style = bevelStroke,
        )
        drawPath(path = bankPath, brush = snowFill)
        drawPath(
            path = snowTopRim,
            color = snowColor.copy(alpha = if (isDark) 0.42f else 0.72f),
            style = snowRimStroke,
        )
        drawContent()
    }
}

/**
 * Bespoke vector Christmas hat overlay worn naturally on the upper-left corner of the
 * Laterbox brand mark, with its curved crimson cone and fluffy white pom-pom leaning left.
 * Preserves the canonical `ic_laterbox_brand_mark` drawable without raster assets.
 */
@Composable
fun LaterboxChristmasHatOverlay(
    markSize: Dp,
    modifier: Modifier = Modifier,
) {
    val hatWidth = markSize * 0.78f
    val hatHeight = markSize * 0.62f
    Canvas(
        modifier = modifier
            .size(width = hatWidth, height = hatHeight)
            .offset(x = -(markSize * 0.20f), y = -(markSize * 0.20f))
            .testTag("festive_christmas_hat")
    ) {
        val w = size.width
        val h = size.height

        // Subtle contact shadow resting beneath the fur brim on the upper-left corner of the logo
        drawOval(
            color = Color.Black.copy(alpha = 0.24f),
            topLeft = Offset(w * 0.20f, h * 0.71f),
            size = Size(w * 0.74f, h * 0.24f),
        )

        // Curved crimson fabric cone leaning and drooping naturally toward the left
        val conePath = Path().apply {
            moveTo(w * 0.90f, h * 0.76f)
            cubicTo(
                w * 0.84f, h * 0.22f,
                w * 0.46f, h * 0.02f,
                w * 0.16f, h * 0.34f,
            )
            cubicTo(
                w * 0.27f, h * 0.41f,
                w * 0.31f, h * 0.59f,
                w * 0.28f, h * 0.76f,
            )
            close()
        }
        drawPath(
            path = conePath,
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0xFFE03A3A),
                    Color(0xFFC22121),
                    Color(0xFF8B1414),
                ),
                start = Offset(w * 0.76f, h * 0.14f),
                end = Offset(w * 0.24f, h * 0.82f),
            ),
        )

        // Gentle light-facing highlight along the upper-right crest of the crimson fabric
        val fabricHighlightPath = Path().apply {
            moveTo(w * 0.78f, h * 0.64f)
            cubicTo(
                w * 0.76f, h * 0.30f,
                w * 0.54f, h * 0.14f,
                w * 0.32f, h * 0.24f,
            )
            cubicTo(
                w * 0.52f, h * 0.22f,
                w * 0.68f, h * 0.38f,
                w * 0.70f, h * 0.66f,
            )
            close()
        }
        drawPath(
            path = fabricHighlightPath,
            color = Color(0xFFFF9A9A).copy(alpha = 0.24f),
        )

        // Restrained darker fold shadow along the drooping left crease and just above the brim
        val foldShadowPath = Path().apply {
            moveTo(w * 0.29f, h * 0.75f)
            cubicTo(
                w * 0.38f, h * 0.54f,
                w * 0.44f, h * 0.38f,
                w * 0.26f, h * 0.36f,
            )
            cubicTo(
                w * 0.35f, h * 0.44f,
                w * 0.34f, h * 0.60f,
                w * 0.32f, h * 0.76f,
            )
            close()
        }
        drawPath(
            path = foldShadowPath,
            color = Color(0xFF4D0909).copy(alpha = 0.30f),
        )

        // Soft scalloped/lobed white furry brim sitting convincingly against the logo's upper edge
        val brimPath = Path().apply {
            moveTo(w * 0.22f, h * 0.77f)
            cubicTo(w * 0.28f, h * 0.67f, w * 0.38f, h * 0.67f, w * 0.43f, h * 0.71f)
            cubicTo(w * 0.50f, h * 0.64f, w * 0.62f, h * 0.64f, w * 0.68f, h * 0.69f)
            cubicTo(w * 0.76f, h * 0.64f, w * 0.88f, h * 0.66f, w * 0.94f, h * 0.74f)
            cubicTo(w * 0.97f, h * 0.83f, w * 0.91f, h * 0.90f, w * 0.82f, h * 0.88f)
            cubicTo(w * 0.73f, h * 0.92f, w * 0.62f, h * 0.91f, w * 0.55f, h * 0.88f)
            cubicTo(w * 0.46f, h * 0.92f, w * 0.34f, h * 0.92f, w * 0.26f, h * 0.88f)
            cubicTo(w * 0.19f, h * 0.87f, w * 0.18f, h * 0.81f, w * 0.22f, h * 0.77f)
            close()
        }
        drawPath(
            path = brimPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFFFFFFFF),
                    Color(0xFFF4F1EC),
                    Color(0xFFE0DDD6),
                ),
                startY = h * 0.64f,
                endY = h * 0.93f,
            ),
        )
        // Subtle fluffy brim highlight puffs
        drawCircle(
            color = Color.White.copy(alpha = 0.55f),
            radius = h * 0.055f,
            center = Offset(w * 0.58f, h * 0.72f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.48f),
            radius = h * 0.048f,
            center = Offset(w * 0.78f, h * 0.72f),
        )

        // Fluffy irregular white pom-pom hanging at the far-left tip
        val pomCenter = Offset(w * 0.14f, h * 0.40f)
        val pomR = h * 0.145f
        // Soft drop shadow beneath pom-pom
        drawCircle(
            color = Color.Black.copy(alpha = 0.18f),
            radius = pomR * 1.08f,
            center = Offset(pomCenter.x - w * 0.01f, pomCenter.y + h * 0.03f),
        )
        // Layered irregular fur lobes for a soft, fluffy pom-pom silhouette
        val pomShading = Brush.radialGradient(
            colors = listOf(
                Color(0xFFFFFFFF),
                Color(0xFFF5F3EE),
                Color(0xFFDFDDD7),
            ),
            center = Offset(pomCenter.x + pomR * 0.28f, pomCenter.y - pomR * 0.28f),
            radius = pomR * 1.45f,
        )
        drawCircle(brush = pomShading, radius = pomR * 0.95f, center = pomCenter)
        drawCircle(
            color = Color(0xFFF9F8F4),
            radius = pomR * 0.64f,
            center = Offset(pomCenter.x - pomR * 0.44f, pomCenter.y - pomR * 0.18f),
        )
        drawCircle(
            color = Color(0xFFF4F2ED),
            radius = pomR * 0.62f,
            center = Offset(pomCenter.x + pomR * 0.36f, pomCenter.y - pomR * 0.32f),
        )
        drawCircle(
            color = Color(0xFFEAE7E0),
            radius = pomR * 0.60f,
            center = Offset(pomCenter.x - pomR * 0.26f, pomCenter.y + pomR * 0.42f),
        )
        drawCircle(
            color = Color(0xFFE5E2DB),
            radius = pomR * 0.56f,
            center = Offset(pomCenter.x + pomR * 0.38f, pomCenter.y + pomR * 0.30f),
        )
        // Tiny warm specular highlight on upper-right puff
        drawCircle(
            color = Color.White.copy(alpha = 0.85f),
            radius = pomR * 0.30f,
            center = Offset(pomCenter.x + pomR * 0.22f, pomCenter.y - pomR * 0.26f),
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
                modifier = Modifier.align(Alignment.TopStart),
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
