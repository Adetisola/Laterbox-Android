package com.laterbox.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class LaterboxColors(
    val backgroundPrimary: Color,
    val surfacePrimary: Color,
    val surfaceSecondary: Color,
    val surfaceElevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val borderSubtle: Color,
    val borderFocused: Color,
    val accentPrimary: Color,
    val onAccentPrimary: Color = Color.White,
    val accentContainer: Color,
    val statusDanger: Color,
    val statusDangerContainer: Color = Color(0xFFFCE8E6),
    val statusSuccess: Color = Color(0xFF2E7D32),
    val statusSuccessContainer: Color = Color(0xFFE8F5E9),
    val statusWarning: Color = Color(0xFF8F5200),
    val statusWarningContainer: Color = Color(0xFFFFF3E0),
    val scrim: Color = Color(0x77000000),
    val isDark: Boolean
)

// Light Mode: Warm Editorial Ivory
val LightLaterboxColors = LaterboxColors(
    backgroundPrimary = Color(0xFFF8F7F3),
    surfacePrimary = Color(0xFFFDFCF9),
    surfaceSecondary = Color(0xFFF1EFEA),
    surfaceElevated = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF191919),
    textSecondary = Color(0xFF66645E),
    textTertiary = Color(0xFF737069),
    borderSubtle = Color(0xFFE6E4DD),
    borderFocused = Color(0xFF191919),
    accentPrimary = Color(0xFFBC4F28),
    onAccentPrimary = Color(0xFFFFFFFF),
    accentContainer = Color(0xFFF9EBE5),
    statusDanger = Color(0xFFB8322A),
    statusDangerContainer = Color(0xFFFAE8E6),
    statusSuccess = Color(0xFF2E7D32),
    statusSuccessContainer = Color(0xFFE9F4EA),
    statusWarning = Color(0xFF8F5200),
    statusWarningContainer = Color(0xFFFBF0DE),
    scrim = Color(0x66000000),
    isDark = false
)

// Dark Mode: Independent Carbon Deep Charcoal
val DarkLaterboxColors = LaterboxColors(
    backgroundPrimary = Color(0xFF141414),
    surfacePrimary = Color(0xFF1C1C1B),
    surfaceSecondary = Color(0xFF242422),
    surfaceElevated = Color(0xFF2B2B28),
    textPrimary = Color(0xFFEDEDEA),
    textSecondary = Color(0xFFA5A39D),
    textTertiary = Color(0xFF82807A),
    borderSubtle = Color(0xFF2C2C29),
    borderFocused = Color(0xFFEDEDEA),
    accentPrimary = Color(0xFFE07048),
    onAccentPrimary = Color(0xFF141414),
    accentContainer = Color(0xFF332019),
    statusDanger = Color(0xFFE55A50),
    statusDangerContainer = Color(0xFF341C1A),
    statusSuccess = Color(0xFF4CAF50),
    statusSuccessContainer = Color(0xFF1A2F1C),
    statusWarning = Color(0xFFF59E0B),
    statusWarningContainer = Color(0xFF332612),
    scrim = Color(0x88000000),
    isDark = true
)

val LocalLaterboxColors = staticCompositionLocalOf { LightLaterboxColors }
