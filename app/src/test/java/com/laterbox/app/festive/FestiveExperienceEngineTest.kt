package com.laterbox.app.festive

import com.laterbox.app.remoteconfig.RemoteConfigParseResult
import com.laterbox.app.remoteconfig.RemoteConfigSource
import com.laterbox.app.remoteconfig.RemoteConfigValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class FestiveExperienceEngineTest {

    private fun fullEnabledConfig(
        snowIntensity: Int = 40,
        christmasEnabled: Boolean = true,
        newYearEnabled: Boolean = true,
    ) = RemoteFestiveExperienceConfig(
        enabled = true,
        winterAtmosphere = RemoteWinterAtmosphereConfig(
            enabled = true,
            snowEnabled = snowIntensity > 0,
            snowIntensity = snowIntensity,
            frostedHeaderEnabled = true,
            frostedDockEnabled = true,
            startMonthDay = "12-18",
            endMonthDay = "01-01",
        ),
        christmas = RemoteChristmasCampaignConfig(
            enabled = christmasEnabled,
            startMonthDay = "12-18",
            endMonthDay = "12-26",
            visualEffectsEnabled = true,
            santaHatEnabled = true,
            greetingEnabled = true,
            greetingText = "Merry Christmas",
            greetingStartMonthDay = "12-25",
            greetingEndMonthDay = "12-26",
            modal = RemoteChristmasModalConfig(
                enabled = true,
                headline = "Merry Christmas",
                message = "Warm holiday wishes from Laterbox.",
                oncePerEventYear = true,
            ),
        ),
        newYear = RemoteNewYearCampaignConfig(
            enabled = newYearEnabled,
            countdown = RemoteNewYearCountdownConfig(
                enabled = true,
                leadDays = 7,
                headerPresentationEnabled = true,
                headerRotationIntervalSeconds = 8,
            ),
            celebration = RemoteNewYearCelebrationConfig(
                enabled = true,
                headlineLine1 = "HAPPY",
                headlineLine2 = "NEW YEAR",
                message = "Here is to a bright new year.",
                fireworksEnabled = true,
                fireworksIntensity = 60,
                oncePerEventYear = true,
            ),
        ),
    )

    @Test
    fun disabledMasterToggleSuppressesAllEffectsAndOverlays() {
        val zone = ZoneId.of("UTC")
        val dec25 = ZonedDateTime.of(2026, 12, 25, 12, 0, 0, 0, zone).toInstant()
        val state = FestiveExperienceEngine.evaluate(
            config = fullEnabledConfig().copy(enabled = false),
            nowInstant = dec25,
            zoneId = zone,
        )
        assertFalse(state.isFestiveActive)
        assertFalse(state.isWinterAtmosphereActive)
        assertFalse(state.isSnowEnabled)
        assertFalse(state.isSantaHatEnabled)
        assertFalse(state.isChristmasGreetingActive)
        assertFalse(state.isCountdownActive)
        assertFalse(state.shouldShowChristmasModal)
        assertFalse(state.shouldShowNewYearCelebration)
    }

    @Test
    fun christmasDayOverlapActivatesModalGreetingHatAndSevenDayCountdown() {
        val zone = ZoneId.of("Africa/Lagos")
        val dec25 = ZonedDateTime.of(2026, 12, 25, 9, 30, 0, 0, zone).toInstant()
        val state = FestiveExperienceEngine.evaluate(
            config = fullEnabledConfig(),
            nowInstant = dec25,
            zoneId = zone,
        )
        assertTrue(state.isWinterAtmosphereActive)
        assertTrue(state.isSnowEnabled)
        assertTrue(state.isFrostedHeaderEnabled)
        assertTrue(state.isFrostedDockEnabled)
        assertTrue(state.isSantaHatEnabled)
        assertTrue(state.isChristmasGreetingActive)
        assertTrue(state.shouldShowChristmasModal)
        assertEquals(2026, state.christmasEventYear)
        assertTrue(state.isCountdownActive)
        assertFalse(state.countdownUnder24Hours)
        assertEquals("06D : 14H : 30M", state.countdownFormatted)
        assertFalse(state.shouldShowNewYearCelebration)
    }

    @Test
    fun christmasHatAndGreetingStopAfterDecember26() {
        val zone = ZoneId.of("Europe/London")
        val dec26Late = ZonedDateTime.of(2026, 12, 26, 23, 59, 0, 0, zone).toInstant()
        val dec27Early = ZonedDateTime.of(2026, 12, 27, 0, 1, 0, 0, zone).toInstant()

        val state26 = FestiveExperienceEngine.evaluate(fullEnabledConfig(), dec26Late, zone)
        assertTrue(state26.isSantaHatEnabled)
        assertTrue(state26.isChristmasGreetingActive)
        assertFalse(state26.shouldShowChristmasModal) // Dec 25 only

        val state27 = FestiveExperienceEngine.evaluate(fullEnabledConfig(), dec27Early, zone)
        assertFalse(state27.isSantaHatEnabled)
        assertFalse(state27.isChristmasGreetingActive)
        assertTrue(state27.isWinterAtmosphereActive)
        assertTrue(state27.isCountdownActive)
    }

    @Test
    fun countdownSwitchesToHhMmSsUnder24HoursAndTransitionsAtLocalMidnight() {
        val zone = ZoneId.of("America/New_York")
        val under24h = ZonedDateTime.of(2026, 12, 31, 23, 45, 12, 0, zone).toInstant()
        val stateBefore = FestiveExperienceEngine.evaluate(fullEnabledConfig(), under24h, zone)
        assertTrue(stateBefore.isCountdownActive)
        assertTrue(stateBefore.countdownUnder24Hours)
        assertEquals("00 : 14 : 48", stateBefore.countdownFormatted)
        assertFalse(stateBefore.shouldShowNewYearCelebration)

        val exactMidnight = ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, zone).toInstant()
        val stateMidnight = FestiveExperienceEngine.evaluate(fullEnabledConfig(), exactMidnight, zone)
        assertFalse(stateMidnight.isCountdownActive)
        assertTrue(stateMidnight.shouldShowNewYearCelebration)
        assertEquals(2027, stateMidnight.newYearEventYear)
        assertTrue(stateMidnight.isWinterAtmosphereActive) // continues through Jan 1

        val jan2 = ZonedDateTime.of(2027, 1, 2, 0, 0, 1, 0, zone).toInstant()
        val stateJan2 = FestiveExperienceEngine.evaluate(fullEnabledConfig(), jan2, zone)
        assertFalse(stateJan2.isWinterAtmosphereActive)
        assertFalse(stateJan2.shouldShowNewYearCelebration)
    }

    @Test
    fun sameUtcInstantEvaluatesDifferentlyAcrossTimezones() {
        // 2026-12-31T12:00:00Z -> already Jan 1, 2027 01:00 in Pacific/Auckland (+13),
        // still Dec 31, 2026 04:00 in America/Los_Angeles (-8).
        val utcInstant = Instant.parse("2026-12-31T12:00:00Z")

        val auckland = FestiveExperienceEngine.evaluate(
            config = fullEnabledConfig(),
            nowInstant = utcInstant,
            zoneId = ZoneId.of("Pacific/Auckland"),
        )
        assertTrue(auckland.shouldShowNewYearCelebration)
        assertFalse(auckland.isCountdownActive)
        assertEquals(2027, auckland.newYearEventYear)

        val losAngeles = FestiveExperienceEngine.evaluate(
            config = fullEnabledConfig(),
            nowInstant = utcInstant,
            zoneId = ZoneId.of("America/Los_Angeles"),
        )
        assertFalse(losAngeles.shouldShowNewYearCelebration)
        assertTrue(losAngeles.isCountdownActive)
        assertTrue(losAngeles.countdownUnder24Hours)
        assertEquals("20 : 00 : 00", losAngeles.countdownFormatted)
    }

    @Test
    fun dismissalPersistenceIsOncePerEventYearAndReTriggersNextYear() {
        val zone = ZoneId.of("UTC")
        val dec25_2026 = ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, zone).toInstant()
        val dec25_2027 = ZonedDateTime.of(2027, 12, 25, 10, 0, 0, 0, zone).toInstant()

        val dismissed2026 = FestiveExperienceEngine.evaluate(
            config = fullEnabledConfig(),
            nowInstant = dec25_2026,
            zoneId = zone,
            dismissedChristmasYears = setOf(2026),
        )
        assertFalse(dismissed2026.shouldShowChristmasModal)

        val nextYear2027 = FestiveExperienceEngine.evaluate(
            config = fullEnabledConfig(),
            nowInstant = dec25_2027,
            zoneId = zone,
            dismissedChristmasYears = setOf(2026),
        )
        assertTrue(nextYear2027.shouldShowChristmasModal)
        assertEquals(2027, nextYear2027.christmasEventYear)

        val jan1_2027 = ZonedDateTime.of(2027, 1, 1, 0, 5, 0, 0, zone).toInstant()
        val dismissedNy = FestiveExperienceEngine.evaluate(
            config = fullEnabledConfig(),
            nowInstant = jan1_2027,
            zoneId = zone,
            dismissedNewYearYears = setOf(2027),
        )
        assertFalse(dismissedNy.shouldShowNewYearCelebration)
    }

    @Test
    fun zeroSnowIntensityDisablesParticlesWhilePreservingFrostAndDockSnow() {
        val zone = ZoneId.of("UTC")
        val dec20 = ZonedDateTime.of(2026, 12, 20, 12, 0, 0, 0, zone).toInstant()
        val state = FestiveExperienceEngine.evaluate(
            config = fullEnabledConfig(snowIntensity = 0),
            nowInstant = dec20,
            zoneId = zone,
        )
        assertTrue(state.isWinterAtmosphereActive)
        assertFalse(state.isSnowEnabled)
        assertEquals(0, state.snowIntensity)
        assertEquals(0, resolveSnowParticleCount(0))
        assertTrue(state.isFrostedHeaderEnabled)
        assertTrue(state.isFrostedDockEnabled)
    }

    @Test
    fun legacyRemoteConfigPayloadWithoutFestiveExperienceDefaultsSafelyToDisabled() {
        val rawJson = """
            {
              "schemaVersion": 1,
              "revision": 42,
              "publishedAt": "2026-12-01T00:00:00Z",
              "general": { "minRefreshIntervalSeconds": 60, "staleCacheMaxAgeSeconds": 604800 },
              "versionPolicy": { "enforcementEnabled": false },
              "maintenance": { "enabled": false, "mode": "none" },
              "announcements": [],
              "features": {},
              "ui": { "components": [] }
            }
        """.trimIndent()

        val result = RemoteConfigValidator.parseAndValidate(
            rawJson = rawJson,
            clientVersionCode = 97,
            source = RemoteConfigSource.NETWORK,
        )
        assertTrue(result is RemoteConfigParseResult.Valid)
        val snapshot = (result as RemoteConfigParseResult.Valid).snapshot
        assertFalse(snapshot.festiveExperience.enabled)
        assertFalse(snapshot.festiveExperience.christmas.enabled)
        assertFalse(snapshot.festiveExperience.newYear.enabled)
    }

    @Test
    fun malformedAndPartialFestivePayloadFallsBackSafelyAndRoundTripsSerialization() {
        val rawJson = """
            {
              "schemaVersion": 1,
              "revision": 55,
              "publishedAt": "2026-12-20T00:00:00Z",
              "general": { "minRefreshIntervalSeconds": 60, "staleCacheMaxAgeSeconds": 604800 },
              "versionPolicy": { "enforcementEnabled": false },
              "maintenance": { "enabled": false, "mode": "none" },
              "announcements": [],
              "features": {},
              "ui": { "components": [] },
              "festiveExperience": {
                "enabled": true,
                "winterAtmosphere": {
                  "snowIntensity": 999,
                  "startMonthDay": "02-30",
                  "endMonthDay": "invalid"
                },
                "christmas": {
                  "enabled": true,
                  "greetingText": "",
                  "modal": { "headline": "   ", "message": null }
                },
                "newYear": {
                  "enabled": true,
                  "countdown": { "leadDays": -5, "headerRotationIntervalSeconds": 1 },
                  "celebration": { "fireworksIntensity": -100 }
                },
                "unknownFutureCampaign": { "enabled": true }
              }
            }
        """.trimIndent()

        val parsed = RemoteConfigValidator.parseAndValidate(
            rawJson = rawJson,
            clientVersionCode = 97,
            source = RemoteConfigSource.NETWORK,
        )
        assertTrue(parsed is RemoteConfigParseResult.Valid)
        val snap = (parsed as RemoteConfigParseResult.Valid).snapshot
        assertTrue(snap.festiveExperience.enabled)
        assertEquals(100, snap.festiveExperience.winterAtmosphere.snowIntensity)
        assertEquals("12-18", snap.festiveExperience.winterAtmosphere.startMonthDay)
        assertEquals("01-01", snap.festiveExperience.winterAtmosphere.endMonthDay)
        assertEquals("Merry Christmas", snap.festiveExperience.christmas.greetingText)
        assertEquals(1, snap.festiveExperience.newYear.countdown.leadDays)
        assertEquals(4, snap.festiveExperience.newYear.countdown.headerRotationIntervalSeconds)
        assertEquals(0, snap.festiveExperience.newYear.celebration.fireworksIntensity)

        // Round-trip through serializeToJson
        val serialized = RemoteConfigValidator.serializeToJson(snap)
        val reparsed = RemoteConfigValidator.parseAndValidate(
            rawJson = serialized,
            clientVersionCode = 97,
            source = RemoteConfigSource.CACHE,
        )
        assertTrue(reparsed is RemoteConfigParseResult.Valid)
        assertEquals(snap.festiveExperience, (reparsed as RemoteConfigParseResult.Valid).snapshot.festiveExperience)
    }
}
