package com.laterbox.app.festive

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.ZoneId

@Immutable
data class RemoteWinterAtmosphereConfig(
    val enabled: Boolean = true,
    val snowEnabled: Boolean = true,
    val snowIntensity: Int = 35,
    val frostedHeaderEnabled: Boolean = true,
    val frostedDockEnabled: Boolean = true,
    val startMonthDay: String = "12-18",
    val endMonthDay: String = "01-01",
)

@Immutable
data class RemoteChristmasModalConfig(
    val enabled: Boolean = true,
    val headline: String = "Merry Christmas",
    val message: String = "Wishing you warmth, joy and unforgettable moments this Christmas. Thank you for being part of Laterbox.",
    val oncePerEventYear: Boolean = true,
)

@Immutable
data class RemoteChristmasCampaignConfig(
    val enabled: Boolean = false,
    val startMonthDay: String = "12-18",
    val endMonthDay: String = "12-26",
    val visualEffectsEnabled: Boolean = true,
    val santaHatEnabled: Boolean = true,
    val greetingEnabled: Boolean = true,
    val greetingText: String = "Merry Christmas",
    val greetingStartMonthDay: String = "12-25",
    val greetingEndMonthDay: String = "12-26",
    val modal: RemoteChristmasModalConfig = RemoteChristmasModalConfig(),
)

@Immutable
data class RemoteNewYearCountdownConfig(
    val enabled: Boolean = true,
    val leadDays: Int = 7,
    val headerPresentationEnabled: Boolean = true,
    val headerRotationIntervalSeconds: Int = 8,
)

@Immutable
data class RemoteNewYearCelebrationConfig(
    val enabled: Boolean = true,
    val headlineLine1: String = "HAPPY",
    val headlineLine2: String = "NEW YEAR",
    val message: String = "A new year, new memories and more moments worth keeping.",
    val fireworksEnabled: Boolean = true,
    val fireworksIntensity: Int = 50,
    val oncePerEventYear: Boolean = true,
)

@Immutable
data class RemoteNewYearCampaignConfig(
    val enabled: Boolean = false,
    val countdown: RemoteNewYearCountdownConfig = RemoteNewYearCountdownConfig(),
    val celebration: RemoteNewYearCelebrationConfig = RemoteNewYearCelebrationConfig(),
)

@Immutable
data class RemoteFestiveExperienceConfig(
    val enabled: Boolean = false,
    val winterAtmosphere: RemoteWinterAtmosphereConfig = RemoteWinterAtmosphereConfig(),
    val christmas: RemoteChristmasCampaignConfig = RemoteChristmasCampaignConfig(),
    val newYear: RemoteNewYearCampaignConfig = RemoteNewYearCampaignConfig(),
) {
    companion object {
        val DISABLED = RemoteFestiveExperienceConfig(enabled = false)
    }
}

interface FestiveClock {
    fun nowInstant(): Instant
    fun zoneId(): ZoneId
}

object SystemFestiveClock : FestiveClock {
    override fun nowInstant(): Instant = Instant.now()
    override fun zoneId(): ZoneId = ZoneId.systemDefault()
}

@Immutable
data class FestiveExperienceState(
    val isFestiveActive: Boolean = false,
    val isWinterAtmosphereActive: Boolean = false,
    val isSnowEnabled: Boolean = false,
    val snowIntensity: Int = 0,
    val isFrostedHeaderEnabled: Boolean = false,
    val isFrostedDockEnabled: Boolean = false,
    val isSantaHatEnabled: Boolean = false,
    val isChristmasGreetingActive: Boolean = false,
    val christmasGreetingText: String = "Merry Christmas",
    val isCountdownActive: Boolean = false,
    val countdownTargetEpochMs: Long? = null,
    val countdownRemainingMillis: Long = 0L,
    val countdownFormatted: String = "",
    val countdownUnder24Hours: Boolean = false,
    val headerRotationIntervalSeconds: Int = 8,
    val shouldShowChristmasModal: Boolean = false,
    val christmasEventYear: Int = 0,
    val christmasModalHeadline: String = "Merry Christmas",
    val christmasModalMessage: String = "",
    val shouldShowNewYearCelebration: Boolean = false,
    val newYearEventYear: Int = 0,
    val newYearHeadlineLine1: String = "HAPPY",
    val newYearHeadlineLine2: String = "NEW YEAR",
    val newYearMessage: String = "",
    val fireworksEnabled: Boolean = true,
    val fireworksIntensity: Int = 50,
    val isSimulated: Boolean = false,
) {
    companion object {
        val INACTIVE = FestiveExperienceState()
    }
}
