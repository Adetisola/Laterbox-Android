package com.laterbox.app.festive

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * Pure, deterministic, timezone-aware seasonal experience evaluator.
 *
 * All user-facing calendar dates and midnight boundaries are evaluated in the
 * device's local [ZoneId] (or an injected test/simulation [ZoneId]).
 */
object FestiveExperienceEngine {
    private val monthDayRegex = Regex("^(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])$")

    fun parseMonthDayOrNull(raw: String?): MonthDay? {
        val clean = raw?.trim().orEmpty()
        if (!monthDayRegex.matches(clean)) return null
        val month = clean.substring(0, 2).toIntOrNull() ?: return null
        val day = clean.substring(3, 5).toIntOrNull() ?: return null
        return runCatching { MonthDay.of(month, day) }.getOrNull()
    }

    /**
     * Inclusive start and inclusive end check on month-day boundaries, supporting
     * year-wrapping windows such as `12-18` through `01-01`.
     */
    fun isLocalDateInMonthDayWindow(
        date: LocalDate,
        startMonthDay: String,
        endMonthDay: String,
    ): Boolean {
        val start = parseMonthDayOrNull(startMonthDay) ?: return false
        val end = parseMonthDayOrNull(endMonthDay) ?: return false
        val current = MonthDay.of(date.monthValue, date.dayOfMonth)
        return if (start <= end) {
            current >= start && current <= end
        } else {
            current >= start || current <= end
        }
    }

    /**
     * Compact tabular countdown formatting sized for Laterbox's phone top bars:
     * - >= 24 hours remaining: `06D : 14H : 22M`
     * - < 24 hours remaining:  `HH : MM : SS`
     */
    fun formatCountdown(remainingMillis: Long): Pair<String, Boolean> {
        val clampedSec = (remainingMillis.coerceAtLeast(0L)) / 1000L
        val under24h = clampedSec < 24L * 3600L
        return if (under24h) {
            val hours = clampedSec / 3600L
            val mins = (clampedSec % 3600L) / 60L
            val secs = clampedSec % 60L
            String.format(Locale.US, "%02d : %02d : %02d", hours, mins, secs) to true
        } else {
            val days = clampedSec / 86400L
            val hours = (clampedSec % 86400L) / 3600L
            val mins = (clampedSec % 3600L) / 60L
            String.format(Locale.US, "%02dD : %02dH : %02dM", days, hours, mins) to false
        }
    }

    fun evaluate(
        config: RemoteFestiveExperienceConfig,
        nowInstant: Instant,
        zoneId: ZoneId,
        dismissedChristmasYears: Set<Int> = emptySet(),
        dismissedNewYearYears: Set<Int> = emptySet(),
        isSimulated: Boolean = false,
    ): FestiveExperienceState {
        if (!config.enabled) {
            return FestiveExperienceState.INACTIVE.copy(isSimulated = isSimulated)
        }

        val nowZdt: ZonedDateTime = nowInstant.atZone(zoneId)
        val localDate: LocalDate = nowZdt.toLocalDate()
        val year = localDate.year

        // 1. Christmas campaign window (default Dec 18 - Dec 26)
        val christmasCampaignActive = config.christmas.enabled &&
            isLocalDateInMonthDayWindow(
                date = localDate,
                startMonthDay = config.christmas.startMonthDay,
                endMonthDay = config.christmas.endMonthDay,
            )

        val santaHatEnabled = christmasCampaignActive && config.christmas.santaHatEnabled

        val christmasGreetingActive = christmasCampaignActive &&
            config.christmas.greetingEnabled &&
            config.christmas.greetingText.isNotBlank() &&
            isLocalDateInMonthDayWindow(
                date = localDate,
                startMonthDay = config.christmas.greetingStartMonthDay,
                endMonthDay = config.christmas.greetingEndMonthDay,
            )

        val isChristmasDay = localDate.month == Month.DECEMBER && localDate.dayOfMonth == 25
        val christmasAlreadyDismissed = config.christmas.modal.oncePerEventYear &&
            (year in dismissedChristmasYears)
        val shouldShowChristmasModal = config.christmas.enabled &&
            config.christmas.modal.enabled &&
            isChristmasDay &&
            !christmasAlreadyDismissed &&
            config.christmas.modal.headline.isNotBlank() &&
            config.christmas.modal.message.isNotBlank()

        // 2. New Year countdown & midnight celebration (local timezone)
        val nextNewYearMidnight: ZonedDateTime = LocalDate.of(year + 1, Month.JANUARY, 1)
            .atStartOfDay(zoneId)
        val leadDays = config.newYear.countdown.leadDays.coerceIn(1, 30)
        val countdownStartZdt: ZonedDateTime = nextNewYearMidnight.minusDays(leadDays.toLong())

        val remainingDuration = Duration.between(nowZdt, nextNewYearMidnight)
        val remainingMillis = remainingDuration.toMillis()

        val countdownActive = config.newYear.enabled &&
            config.newYear.countdown.enabled &&
            config.newYear.countdown.headerPresentationEnabled &&
            !nowZdt.isBefore(countdownStartZdt) &&
            remainingMillis > 0L

        val (countdownText, under24h) = if (countdownActive) {
            formatCountdown(remainingMillis)
        } else {
            "" to false
        }

        val isNewYearsDay = localDate.month == Month.JANUARY && localDate.dayOfMonth == 1
        val newYearAlreadyDismissed = config.newYear.celebration.oncePerEventYear &&
            (year in dismissedNewYearYears)
        val shouldShowNewYearCelebration = config.newYear.enabled &&
            config.newYear.celebration.enabled &&
            isNewYearsDay &&
            !newYearAlreadyDismissed

        // 3. Winter atmosphere (Dec 18 - Jan 1 by default; ends Jan 2)
        // Active if winterAtmosphere is enabled within its date window AND at least one
        // campaign (Christmas with visualEffectsEnabled, or New Year) is enabled.
        val winterWindowActive = config.winterAtmosphere.enabled &&
            isLocalDateInMonthDayWindow(
                date = localDate,
                startMonthDay = config.winterAtmosphere.startMonthDay,
                endMonthDay = config.winterAtmosphere.endMonthDay,
            )
        val anyVisualCampaignPermitsWinter =
            (config.christmas.enabled && config.christmas.visualEffectsEnabled) ||
                config.newYear.enabled
        val winterActive = winterWindowActive && anyVisualCampaignPermitsWinter

        val snowIntensity = config.winterAtmosphere.snowIntensity.coerceIn(0, 100)
        val snowEnabled = winterActive && config.winterAtmosphere.snowEnabled && snowIntensity > 0

        val anyFestiveActive = winterActive ||
            santaHatEnabled ||
            christmasGreetingActive ||
            countdownActive ||
            shouldShowChristmasModal ||
            shouldShowNewYearCelebration

        return FestiveExperienceState(
            isFestiveActive = anyFestiveActive,
            isWinterAtmosphereActive = winterActive,
            isSnowEnabled = snowEnabled,
            snowIntensity = if (snowEnabled) snowIntensity else 0,
            isFrostedHeaderEnabled = winterActive && config.winterAtmosphere.frostedHeaderEnabled,
            isFrostedDockEnabled = winterActive && config.winterAtmosphere.frostedDockEnabled,
            isSantaHatEnabled = santaHatEnabled,
            isChristmasGreetingActive = christmasGreetingActive,
            christmasGreetingText = config.christmas.greetingText,
            isCountdownActive = countdownActive,
            countdownTargetEpochMs = if (countdownActive) nextNewYearMidnight.toInstant().toEpochMilli() else null,
            countdownRemainingMillis = if (countdownActive) remainingMillis else 0L,
            countdownFormatted = countdownText,
            countdownUnder24Hours = under24h,
            headerRotationIntervalSeconds = config.newYear.countdown.headerRotationIntervalSeconds.coerceIn(4, 30),
            shouldShowChristmasModal = shouldShowChristmasModal,
            christmasEventYear = year,
            christmasModalHeadline = config.christmas.modal.headline,
            christmasModalMessage = config.christmas.modal.message,
            shouldShowNewYearCelebration = shouldShowNewYearCelebration,
            newYearEventYear = year,
            newYearHeadlineLine1 = config.newYear.celebration.headlineLine1.ifBlank { "HAPPY" },
            newYearHeadlineLine2 = config.newYear.celebration.headlineLine2.ifBlank { "NEW YEAR" },
            newYearMessage = config.newYear.celebration.message,
            fireworksEnabled = config.newYear.celebration.fireworksEnabled,
            fireworksIntensity = config.newYear.celebration.fireworksIntensity.coerceIn(0, 100),
            isSimulated = isSimulated,
        )
    }
}
