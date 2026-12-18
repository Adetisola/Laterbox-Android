package com.laterbox.app.ui.theme

import android.app.Activity
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val LocalLaterboxBottomChromePadding = compositionLocalOf { 0.dp }

@Composable
fun LaterboxTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    fontScale: Float = 1.0f,
    lightSystemBars: Boolean = !darkTheme,
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) DarkLaterboxColors else LightLaterboxColors
    val typography = androidx.compose.runtime.remember(fontScale) {
        DefaultLaterboxTypography.scaled(fontScale)
    }

    val materialColors = androidx.compose.runtime.remember(darkTheme, colors) {
        if (darkTheme) {
            darkColorScheme(
                primary = colors.accentPrimary,
                onPrimary = colors.onAccentPrimary,
                primaryContainer = colors.accentContainer,
                onPrimaryContainer = colors.textPrimary,
                background = colors.backgroundPrimary,
                onBackground = colors.textPrimary,
                surface = colors.surfacePrimary,
                onSurface = colors.textPrimary,
                surfaceVariant = colors.surfaceSecondary,
                onSurfaceVariant = colors.textSecondary,
                outline = colors.borderSubtle,
                outlineVariant = colors.borderStrong,
                error = colors.statusDanger,
                onError = colors.onAccentPrimary,
                errorContainer = colors.statusDangerContainer,
                onErrorContainer = colors.textPrimary
            )
        } else {
            lightColorScheme(
                primary = colors.accentPrimary,
                onPrimary = colors.onAccentPrimary,
                primaryContainer = colors.accentContainer,
                onPrimaryContainer = colors.textPrimary,
                background = colors.backgroundPrimary,
                onBackground = colors.textPrimary,
                surface = colors.surfacePrimary,
                onSurface = colors.textPrimary,
                surfaceVariant = colors.surfaceSecondary,
                onSurfaceVariant = colors.textSecondary,
                outline = colors.borderSubtle,
                outlineVariant = colors.borderStrong,
                error = colors.statusDanger,
                onError = colors.onAccentPrimary,
                errorContainer = colors.statusDangerContainer,
                onErrorContainer = colors.textPrimary
            )
        }
    }

    val materialTypography = androidx.compose.runtime.remember(typography) {
        androidx.compose.material3.Typography(
            displayLarge = typography.editorialDisplay,
            headlineLarge = typography.editorialTitle,
            headlineMedium = typography.sheetTitle,
            titleLarge = typography.titleLarge,
            titleMedium = typography.cardTitle,
            titleSmall = typography.uiMedium,
            bodyLarge = typography.bodyPrimary,
            bodyMedium = typography.bodySecondary,
            bodySmall = typography.metaText,
            labelLarge = typography.buttonLabel,
            labelMedium = typography.uiLabel,
            labelSmall = typography.caption
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                @Suppress("DEPRECATION")
                window.statusBarColor = AndroidColor.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = AndroidColor.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    window.isStatusBarContrastEnforced = false
                    window.isNavigationBarContrastEnforced = false
                }
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = lightSystemBars
                insetsController.isAppearanceLightNavigationBars = lightSystemBars
            }
        }
    }

    val shimmerController = androidx.compose.runtime.remember {
        com.laterbox.app.ui.components.SkeletonShimmerController()
    }
    shimmerController.Attach()

    val appContext = androidx.compose.ui.platform.LocalContext.current
    val reducedMotion = androidx.compose.runtime.remember(appContext) {
        readSystemReducedMotion(appContext)
    }

    CompositionLocalProvider(
        LocalLaterboxColors provides colors,
        LocalLaterboxTypography provides typography,
        LocalLaterboxReducedMotion provides reducedMotion,
        com.laterbox.app.ui.components.LocalSkeletonShimmerController provides shimmerController
    ) {
        MaterialTheme(
            colorScheme = materialColors,
            typography = materialTypography,
            content = content
        )
    }
}

object LaterboxTheme {
    val colors: LaterboxColors
        @Composable
        @ReadOnlyComposable
        get() = LocalLaterboxColors.current

    val typography: LaterboxTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalLaterboxTypography.current

    val bottomChromePadding: Dp
        @Composable
        @ReadOnlyComposable
        get() = LocalLaterboxBottomChromePadding.current

    val spacing: LaterboxSpacing
        get() = LaterboxSpacing

    val shapes: LaterboxShapeTokens
        get() = LaterboxShapeTokens

    val elevations: LaterboxElevationTokens
        get() = LaterboxElevationTokens
}
