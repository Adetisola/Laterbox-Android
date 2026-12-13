package com.laterbox.app.festive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.rememberReducedMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Dedicated December 25 Christmas Day greeting modal.
 * Uses Christmas-red upper framing with bespoke vector ribbons, twin bells,
 * evergreen garland hints, and gold accents. Produces zero audio.
 */
@Composable
fun ChristmasDayGreetingDialog(
    headline: String,
    message: String,
    onDismiss: () -> Unit,
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .border(
                    width = 1.dp,
                    color = Color(0xFFA82B2B).copy(alpha = if (colors.isDark) 0.65f else 0.45f),
                    shape = RoundedCornerShape(24.dp),
                )
                .testTag("festive_christmas_modal"),
            color = if (colors.isDark) Color(0xFF1A1615) else Color(0xFFFDFBF7),
            tonalElevation = 8.dp,
            shadowElevation = 16.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Upper Christmas-red ornamental header (concentrated along top edge)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0xFF9E2323),
                                    Color(0xFF7D1919),
                                    Color.Transparent,
                                )
                            )
                        ),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val gold = Color(0xFFE7C472)
                        val evergreen = Color(0xFF285838)

                        // Subtle draped evergreen garland swags on upper left & right
                        val leftSwag = Path().apply {
                            moveTo(0f, h * 0.16f)
                            quadraticTo(w * 0.22f, h * 0.44f, w * 0.46f, h * 0.24f)
                        }
                        val rightSwag = Path().apply {
                            moveTo(w, h * 0.16f)
                            quadraticTo(w * 0.78f, h * 0.44f, w * 0.54f, h * 0.24f)
                        }
                        drawPath(leftSwag, color = evergreen.copy(alpha = 0.85f), style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(rightSwag, color = evergreen.copy(alpha = 0.85f), style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round))

                        // Fine gold accent ribbon lines
                        drawPath(leftSwag, color = gold.copy(alpha = 0.75f), style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(rightSwag, color = gold.copy(alpha = 0.75f), style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round))

                        // Small decorative ornaments along garland
                        val ornamentOffsets = listOf(
                            Offset(w * 0.18f, h * 0.31f),
                            Offset(w * 0.34f, h * 0.30f),
                            Offset(w * 0.66f, h * 0.30f),
                            Offset(w * 0.82f, h * 0.31f),
                        )
                        ornamentOffsets.forEachIndexed { i, pt ->
                            drawCircle(
                                color = if (i % 2 == 0) gold else Color(0xFFD93838),
                                radius = 3.2.dp.toPx(),
                                center = pt,
                            )
                        }

                        // Central festive ribbon bow & delicate twin golden bells
                        val cx = w * 0.5f
                        val cy = h * 0.28f
                        // Ribbon bow loops
                        drawOval(
                            color = Color(0xFFC82D2D),
                            topLeft = Offset(cx - 16.dp.toPx(), cy - 6.dp.toPx()),
                            size = androidx.compose.ui.geometry.Size(14.dp.toPx(), 10.dp.toPx()),
                        )
                        drawOval(
                            color = Color(0xFFC82D2D),
                            topLeft = Offset(cx + 2.dp.toPx(), cy - 6.dp.toPx()),
                            size = androidx.compose.ui.geometry.Size(14.dp.toPx(), 10.dp.toPx()),
                        )
                        // Twin small bells
                        drawCircle(color = gold, radius = 6.5.dp.toPx(), center = Offset(cx - 6.dp.toPx(), cy + 9.dp.toPx()))
                        drawCircle(color = gold.copy(alpha = 0.90f), radius = 6.5.dp.toPx(), center = Offset(cx + 6.dp.toPx(), cy + 9.dp.toPx()))
                        drawCircle(color = Color(0xFFF9E5A9), radius = 3.2.dp.toPx(), center = Offset(cx, cy))
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 26.dp)
                        .padding(top = 4.dp, bottom = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = headline,
                        style = typography.editorialDisplay.copy(
                            fontSize = 28.sp,
                            lineHeight = 34.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("festive_christmas_modal_headline"),
                    )

                    Text(
                        text = message,
                        style = typography.bodyPrimary.copy(
                            lineHeight = 22.sp,
                        ),
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("festive_christmas_modal_message"),
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFA32626),
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("festive_christmas_modal_dismiss"),
                    ) {
                        Text(
                            text = "Warm wishes",
                            style = typography.buttonLabel,
                        )
                    }
                }
            }
        }
    }
}

private data class FireworkBurstSpec(
    val xFraction: Float,
    val yFraction: Float,
    val cycleSeconds: Float,
    val phaseOffsetSeconds: Float,
    val maxRadiusDp: Float,
    val sparkCount: Int,
    val color: Color,
)

private fun buildFireworkBursts(intensity: Int): List<FireworkBurstSpec> {
    val palette = listOf(
        Color(0xFFF7D98C), // champagne gold
        Color(0xFFE88A65), // warm Laterbox terracotta glow
        Color(0xFFBBD9FA), // soft winter starlight blue
        Color(0xFFF4B6C2), // muted rose gold
        Color(0xFFFDF3D0), // warm ivory sparkle
    )
    val all = listOf(
        FireworkBurstSpec(0.22f, 0.22f, 3.6f, 0.0f, 68f, 18, palette[0]),
        FireworkBurstSpec(0.76f, 0.19f, 4.1f, 1.1f, 76f, 20, palette[1]),
        FireworkBurstSpec(0.50f, 0.15f, 3.9f, 2.2f, 62f, 16, palette[2]),
        FireworkBurstSpec(0.18f, 0.42f, 4.5f, 0.7f, 54f, 14, palette[4]),
        FireworkBurstSpec(0.84f, 0.38f, 4.3f, 2.7f, 58f, 16, palette[3]),
        FireworkBurstSpec(0.36f, 0.29f, 3.8f, 1.6f, 64f, 18, palette[0]),
        FireworkBurstSpec(0.66f, 0.31f, 4.4f, 3.1f, 60f, 16, palette[2]),
    )
    val clamped = intensity.coerceIn(0, 100)
    if (clamped == 0) return emptyList()
    val count = when {
        clamped <= 25 -> 2
        clamped <= 50 -> 4
        clamped <= 75 -> 5
        else -> 7
    }
    return all.take(count)
}

/**
 * Full-screen opaque New Year midnight celebration overlay.
 * Renders an atmospheric night-sky background, tasteful fireworks, large two-line
 * Newsreader typography (`HAPPY` / `NEW YEAR`), configured supporting message, and
 * a clear bottom `"Let's go"` dismiss control.
 */
@Composable
fun NewYearCelebrationOverlay(
    headlineLine1: String,
    headlineLine2: String,
    message: String,
    fireworksEnabled: Boolean,
    fireworksIntensity: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typography = LaterboxTheme.typography
    val reducedMotion = rememberReducedMotion()
    val lifecycleOwner = LocalLifecycleOwner.current
    androidx.activity.compose.BackHandler(enabled = true, onBack = onDismiss)
    val bursts = remember(fireworksEnabled, fireworksIntensity) {
        if (fireworksEnabled) buildFireworkBursts(fireworksIntensity) else emptyList()
    }

    var elapsedSeconds by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lifecycleOwner, reducedMotion, bursts.isNotEmpty()) {
        if (reducedMotion || bursts.isEmpty()) return@LaunchedEffect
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

    // Opaque full-screen container intercepting all clicks so underlying app never shows through
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF070A14),
                        Color(0xFF10172D),
                        Color(0xFF0B0F1E),
                    )
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .testTag("festive_new_year_celebration"),
    ) {
        // Fireworks & night-sky starlight layer
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            // Subtle ambient stars
            val starCoords = listOf(
                0.12f to 0.14f, 0.28f to 0.09f, 0.44f to 0.18f, 0.62f to 0.11f,
                0.81f to 0.16f, 0.90f to 0.27f, 0.09f to 0.34f, 0.72f to 0.40f,
                0.24f to 0.52f, 0.86f to 0.56f, 0.15f to 0.70f, 0.78f to 0.72f,
            )
            starCoords.forEachIndexed { idx, (sx, sy) ->
                val twinkle = if (reducedMotion) 0.45f else (0.28f + 0.28f * sin(elapsedSeconds * 1.6f + idx))
                drawCircle(
                    color = Color(0xFFF6EFE0).copy(alpha = twinkle.coerceIn(0.15f, 0.65f)),
                    radius = (1.1f + (idx % 3) * 0.45f).dp.toPx(),
                    center = Offset(sx * w, sy * h),
                )
            }

            // Fireworks bursts
            bursts.forEach { burst ->
                val center = Offset(burst.xFraction * w, burst.yFraction * h)
                val maxR = burst.maxRadiusDp.dp.toPx()

                // Progress in 0..1; when reducedMotion is true, freeze at an elegant mid-bloom
                val progress = if (reducedMotion) {
                    0.52f
                } else {
                    ((elapsedSeconds + burst.phaseOffsetSeconds) % burst.cycleSeconds) / burst.cycleSeconds
                }

                // Active bloom phase is 0.0..0.78, quiet pause 0.78..1.0 so it feels celebratory, not chaotic
                if (progress <= 0.78f) {
                    val p = (progress / 0.78f).coerceIn(0f, 1f)
                    val easeOut = 1f - (1f - p) * (1f - p)
                    val alpha = when {
                        p < 0.15f -> p / 0.15f
                        p > 0.62f -> ((1f - p) / 0.38f).coerceIn(0f, 1f)
                        else -> 1f
                    } * (if (reducedMotion) 0.48f else 0.78f)

                    val gravityDrop = p * p * 18.dp.toPx()
                    val currentR = maxR * easeOut
                    val tailR = maxR * (easeOut - 0.16f).coerceAtLeast(0f)

                    for (s in 0 until burst.sparkCount) {
                        val angle = (2.0 * PI * s / burst.sparkCount).toFloat()
                        val cosA = cos(angle)
                        val sinA = sin(angle)
                        val tip = Offset(
                            center.x + cosA * currentR,
                            center.y + sinA * currentR + gravityDrop,
                        )
                        val tail = Offset(
                            center.x + cosA * tailR,
                            center.y + sinA * tailR + gravityDrop * 0.7f,
                        )
                        drawLine(
                            color = burst.color.copy(alpha = (alpha * 0.72f).coerceIn(0f, 0.8f)),
                            start = tail,
                            end = tip,
                            strokeWidth = 1.8.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        drawCircle(
                            color = burst.color.copy(alpha = alpha.coerceIn(0f, 0.9f)),
                            radius = 2.0.dp.toPx(),
                            center = tip,
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = headlineLine1,
                        style = typography.editorialDisplay.copy(
                            fontSize = 54.sp,
                            lineHeight = 56.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.5.sp,
                        ),
                        color = Color(0xFFFAF4E6),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("festive_new_year_headline_1"),
                    )
                    Text(
                        text = headlineLine2,
                        style = typography.editorialDisplay.copy(
                            fontSize = 54.sp,
                            lineHeight = 56.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.5.sp,
                        ),
                        color = Color(0xFFF6D992),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("festive_new_year_headline_2"),
                    )
                }

                if (message.isNotBlank()) {
                    Text(
                        text = message,
                        style = typography.bodyPrimary.copy(
                            fontSize = 16.sp,
                            lineHeight = 24.sp,
                        ),
                        color = Color(0xFFD5D0C8),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .widthIn(max = 340.dp)
                            .testTag("festive_new_year_message"),
                    )
                }
            }

            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFE07048),
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("festive_new_year_dismiss_button"),
            ) {
                Text(
                    text = "Let's go",
                    style = typography.buttonLabel.copy(fontSize = 15.sp),
                )
            }
        }
    }
}
