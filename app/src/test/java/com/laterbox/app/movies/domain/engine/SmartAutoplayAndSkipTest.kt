package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.model.SegmentMarker
import com.laterbox.app.intelligence.model.SegmentMatchClassification
import com.laterbox.app.intelligence.model.SegmentType
import com.laterbox.app.intelligence.model.TitleSegmentMarkers
import com.laterbox.app.movies.domain.model.PlaybackMarkerWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartAutoplayAndSkipTest {

    private fun marker(
        type: SegmentType,
        startMs: Long,
        endMs: Long,
        safe: Boolean = true
    ) = SegmentMarker(
        segmentType = type,
        startMs = startMs,
        endMs = endMs,
        source = "introdb",
        confidence = 0.92,
        matchType = SegmentMatchClassification.VERIFIED,
        safeForAutoSeek = safe
    )

    @Test
    fun skipPill_evaluatesIntroRecapCreditsAndRespectsPostCreditsTarget() {
        val segments = TitleSegmentMarkers(
            subjectId = "show_1",
            mappingVerified = true,
            markers = listOf(
                marker(SegmentType.RECAP, 0L, 45_000L),
                marker(SegmentType.INTRO, 46_000L, 120_000L),
                marker(SegmentType.OUTRO, 1_300_000L, 1_395_000L),
                marker(SegmentType.POST_CREDITS, 1_360_000L, 1_390_000L)
            )
        )

        val recapPill = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 15_000L,
            durationMs = 1_400_000L,
            segmentMarkers = segments,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false
        )
        assertNotNull(recapPill)
        assertEquals("Skip Recap", recapPill!!.label)
        assertEquals(45_000L, recapPill.targetSeekMs)

        val introPill = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 60_000L,
            durationMs = 1_400_000L,
            segmentMarkers = segments,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false
        )
        assertNotNull(introPill)
        assertEquals("Skip Intro", introPill!!.label)
        assertEquals(120_000L, introPill.targetSeekMs)

        // When post-credits follow credits, Skip Credits jumps to post-credits start instead of skipping them!
        val creditsPill = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 1_315_000L,
            durationMs = 1_400_000L,
            segmentMarkers = segments,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false
        )
        assertNotNull(creditsPill)
        assertEquals("Skip Credits", creditsPill!!.label)
        assertEquals(1_360_000L, creditsPill.targetSeekMs)

        // PiP or locked mode hides pills
        val hiddenInPip = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 60_000L,
            durationMs = 1_400_000L,
            segmentMarkers = segments,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = true,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false
        )
        assertNull(hiddenInPip)

        // Legacy intro window fallback when remote segmentMarkers is null
        val legacy = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 12_000L,
            durationMs = 1_400_000L,
            segmentMarkers = null,
            legacyIntro = PlaybackMarkerWindow(5_000L, 85_000L),
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false
        )
        assertEquals(85_000L, legacy?.targetSeekMs)
    }

    @Test
    fun smartAutoplay_triggersAtOutro_preservesPostCredits_neverTriggersOnMovies_andPausesWhileBuffering() {
        val dur = 1_400_000L
        val simpleOutro = TitleSegmentMarkers(
            subjectId = "ep_1",
            mappingVerified = true,
            markers = listOf(marker(SegmentType.OUTRO, 1_310_000L, 1_395_000L))
        )

        // Never triggers on movies (hasNextEpisode = false)
        assertFalse(
            SmartAutoplayController.shouldTriggerNextEpisodeOverlay(
                isLocalFile = false,
                hasNextEpisode = false,
                nextEpisodeCancelled = false,
                hasError = false,
                positionMs = 1_320_000L,
                durationMs = dur,
                isPlaybackEnded = true,
                segmentMarkers = simpleOutro
            )
        )

        // Episode triggers accurately when outro begins
        assertTrue(
            SmartAutoplayController.shouldTriggerNextEpisodeOverlay(
                isLocalFile = false,
                hasNextEpisode = true,
                nextEpisodeCancelled = false,
                hasError = false,
                positionMs = 1_315_000L,
                durationMs = dur,
                isPlaybackEnded = false,
                segmentMarkers = simpleOutro
            )
        )

        // Episode with post-credits preserves post-credits until after they finish!
        val withPostCredits = TitleSegmentMarkers(
            subjectId = "ep_2",
            mappingVerified = true,
            markers = listOf(
                marker(SegmentType.OUTRO, 1_300_000L, 1_395_000L),
                marker(SegmentType.POST_CREDITS, 1_360_000L, 1_390_000L)
            )
        )
        assertFalse(
            SmartAutoplayController.shouldTriggerNextEpisodeOverlay(
                isLocalFile = false,
                hasNextEpisode = true,
                nextEpisodeCancelled = false,
                hasError = false,
                positionMs = 1_350_000L,
                durationMs = dur,
                isPlaybackEnded = false,
                segmentMarkers = withPostCredits
            )
        )
        assertTrue(
            SmartAutoplayController.shouldTriggerNextEpisodeOverlay(
                isLocalFile = false,
                hasNextEpisode = true,
                nextEpisodeCancelled = false,
                hasError = false,
                positionMs = 1_391_000L,
                durationMs = dur,
                isPlaybackEnded = false,
                segmentMarkers = withPostCredits
            )
        )

        // Fallback when outro marker missing -> final 10s window
        assertTrue(
            SmartAutoplayController.shouldTriggerNextEpisodeOverlay(
                isLocalFile = false,
                hasNextEpisode = true,
                nextEpisodeCancelled = false,
                hasError = false,
                positionMs = 1_394_000L,
                durationMs = dur,
                isPlaybackEnded = false,
                segmentMarkers = null
            )
        )

        // Countdown pauses during buffering or user pause, resumes when playing cleanly
        assertFalse(
            SmartAutoplayController.shouldTickCountdown(
                showNextEpisodeCard = true,
                autoplayNextEpisode = true,
                nextEpisodeCancelled = false,
                isInPip = false,
                isPlaying = true,
                isBuffering = true,
                isPlaybackEnded = false
            )
        )
        assertFalse(
            SmartAutoplayController.shouldTickCountdown(
                showNextEpisodeCard = true,
                autoplayNextEpisode = true,
                nextEpisodeCancelled = false,
                isInPip = false,
                isPlaying = false,
                isBuffering = false,
                isPlaybackEnded = false
            )
        )
        assertTrue(
            SmartAutoplayController.shouldTickCountdown(
                showNextEpisodeCard = true,
                autoplayNextEpisode = true,
                nextEpisodeCancelled = false,
                isInPip = false,
                isPlaying = true,
                isBuffering = false,
                isPlaybackEnded = false
            )
        )
    }

    @Test
    fun evaluateAutoSeekTargetRequiresSafeVerifiedMarkerAndReliableDurationWhileManualPillStaysAvailable() {
        val shiftedMarkers = TitleSegmentMarkers(
            subjectId = "s_shift",
            mappingVerified = true,
            markers = listOf(
                SegmentMarker(
                    segmentType = SegmentType.INTRO,
                    startMs = 5_000L,
                    endMs = 65_000L,
                    source = "skipdb",
                    confidence = 0.80,
                    matchType = SegmentMatchClassification.SHIFTED,
                    adjusted = true,
                    safeForAutoSeek = false
                ),
                SegmentMarker(
                    segmentType = SegmentType.POST_CREDITS,
                    startMs = 1_300_000L,
                    endMs = 1_350_000L,
                    source = "introdb",
                    confidence = 0.95,
                    matchType = SegmentMatchClassification.VERIFIED,
                    adjusted = false,
                    safeForAutoSeek = true
                )
            )
        )

        // Shifted/non-safe marker: manual skip pill STILL works, auto-seek MUST NOT fire
        val manualPill = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 20_000L,
            durationMs = 1_400_000L,
            segmentMarkers = shiftedMarkers,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false
        )
        assertNotNull(manualPill)
        assertEquals(65_000L, manualPill!!.targetSeekMs)

        val autoSeekBlockedForShifted = SmartAutoplayController.evaluateAutoSeekTarget(
            positionMs = 20_000L,
            durationMs = 1_400_000L,
            segmentMarkers = shiftedMarkers,
            autoSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false
        )
        assertNull(autoSeekBlockedForShifted)

        // Exact/verified safe marker: blocked without reliable duration, allowed when duration > 0
        val exactMarkers = TitleSegmentMarkers(
            subjectId = "s_exact",
            mappingVerified = true,
            markers = listOf(
                SegmentMarker(
                    segmentType = SegmentType.INTRO,
                    startMs = 10_000L,
                    endMs = 80_000L,
                    source = "introdb",
                    confidence = 0.92,
                    matchType = SegmentMatchClassification.EXACT,
                    adjusted = false,
                    safeForAutoSeek = true
                )
            )
        )
        assertNull(
            SmartAutoplayController.evaluateAutoSeekTarget(
                positionMs = 20_000L,
                durationMs = 0L,
                segmentMarkers = exactMarkers,
                autoSkipEnabled = true,
                isLocked = false,
                isInPip = false,
                hasError = false,
                isScrubbing = false
            )
        )
        val autoTarget = SmartAutoplayController.evaluateAutoSeekTarget(
            positionMs = 20_000L,
            durationMs = 1_400_000L,
            segmentMarkers = exactMarkers,
            autoSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false
        )
        assertNotNull(autoTarget)
        assertEquals(80_000L, autoTarget!!.targetSeekMs)
    }

    @Test
    fun evaluateActiveSkipPill_respectsShowSkipButtonsProviderTogglesAndOutroPostCreditsBoundary() {
        val multiSourceMarkers = TitleSegmentMarkers(
            subjectId = "s_multi",
            mappingVerified = true,
            markers = listOf(
                SegmentMarker(
                    segmentType = SegmentType.INTRO,
                    startMs = 10_000L,
                    endMs = 70_000L,
                    source = "introdb",
                    confidence = 0.96,
                    matchType = SegmentMatchClassification.EXACT,
                    adjusted = false,
                    safeForAutoSeek = true
                ),
                SegmentMarker(
                    segmentType = SegmentType.OUTRO,
                    startMs = 1_200_000L,
                    endMs = 1_360_000L,
                    source = "skipdb",
                    confidence = 0.90,
                    matchType = SegmentMatchClassification.VERIFIED,
                    adjusted = false,
                    safeForAutoSeek = true
                ),
                SegmentMarker(
                    segmentType = SegmentType.POST_CREDITS,
                    startMs = 1_310_000L,
                    endMs = 1_355_000L,
                    source = "skipdb",
                    confidence = 0.92,
                    matchType = SegmentMatchClassification.VERIFIED,
                    adjusted = false,
                    safeForAutoSeek = false
                )
            )
        )

        // Hidden when user disables manual skip buttons
        assertNull(
            SmartAutoplayController.evaluateActiveSkipPill(
                positionMs = 25_000L,
                durationMs = 1_400_000L,
                segmentMarkers = multiSourceMarkers,
                legacyIntro = null,
                legacyRecap = null,
                introSkipEnabled = true,
                isLocked = false,
                isInPip = false,
                hasError = false,
                isScrubbing = false,
                showNextEpisodeCard = false,
                showMovieEndCard = false,
                showSkipButtons = false
            )
        )

        // Independent provider toggles: disabling IntroDB hides introdb intro while keeping skipdb outro
        assertNull(
            SmartAutoplayController.evaluateActiveSkipPill(
                positionMs = 25_000L,
                durationMs = 1_400_000L,
                segmentMarkers = multiSourceMarkers,
                legacyIntro = null,
                legacyRecap = null,
                introSkipEnabled = true,
                isLocked = false,
                isInPip = false,
                hasError = false,
                isScrubbing = false,
                showNextEpisodeCard = false,
                showMovieEndCard = false,
                introDbEnabled = false,
                skipDbEnabled = true
            )
        )

        val creditsPill = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 1_210_000L,
            durationMs = 1_400_000L,
            segmentMarkers = multiSourceMarkers,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false,
            introDbEnabled = false,
            skipDbEnabled = true
        )
        assertNotNull(creditsPill)
        assertEquals("Skip Credits", creditsPill!!.label)
        assertEquals("player_skip_credits_button", creditsPill.testTag)
        // Must stop right at POST_CREDITS start rather than skipping over the post-credits scene
        assertEquals(1_310_000L, creditsPill.targetSeekMs)

        // Disabling SkipDB hides the skipdb credits pill
        assertNull(
            SmartAutoplayController.evaluateActiveSkipPill(
                positionMs = 1_210_000L,
                durationMs = 1_400_000L,
                segmentMarkers = multiSourceMarkers,
                legacyIntro = null,
                legacyRecap = null,
                introSkipEnabled = true,
                isLocked = false,
                isInPip = false,
                hasError = false,
                isScrubbing = false,
                showNextEpisodeCard = false,
                showMovieEndCard = false,
                introDbEnabled = true,
                skipDbEnabled = false
            )
        )
    }

    @Test
    fun evaluateAutoSeekTarget_supportsIndependentIntroCreditsAndOutroDurationGrace() {
        val durationMs = 1_400_000L
        val markers = TitleSegmentMarkers(
            subjectId = "s_auto",
            mappingVerified = true,
            markers = listOf(
                SegmentMarker(
                    segmentType = SegmentType.INTRO,
                    startMs = 15_000L,
                    endMs = 85_000L,
                    source = "introdb",
                    confidence = 0.94,
                    matchType = SegmentMatchClassification.EXACT,
                    adjusted = false,
                    safeForAutoSeek = true
                ),
                SegmentMarker(
                    segmentType = SegmentType.OUTRO,
                    startMs = 1_260_000L,
                    endMs = 1_410_000L, // 10s grace beyond reported durationMs (allowed up to +15s for OUTRO)
                    source = "skipdb",
                    confidence = 0.91,
                    matchType = SegmentMatchClassification.VERIFIED,
                    adjusted = false,
                    safeForAutoSeek = true
                ),
                SegmentMarker(
                    segmentType = SegmentType.POST_CREDITS,
                    startMs = 1_360_000L,
                    endMs = 1_395_000L,
                    source = "skipdb",
                    confidence = 0.95,
                    matchType = SegmentMatchClassification.VERIFIED,
                    adjusted = false,
                    safeForAutoSeek = false
                )
            )
        )

        // Auto-skip credits off -> outro must NOT auto-seek
        assertNull(
            SmartAutoplayController.evaluateAutoSeekTarget(
                positionMs = 1_270_000L,
                durationMs = durationMs,
                segmentMarkers = markers,
                autoSkipEnabled = true,
                isLocked = false,
                isInPip = false,
                hasError = false,
                isScrubbing = false,
                autoSkipIntro = true,
                autoSkipCredits = false
            )
        )

        // Auto-skip credits on + intro off -> skips outro up to postCredits start
        val creditsAuto = SmartAutoplayController.evaluateAutoSeekTarget(
            positionMs = 1_270_000L,
            durationMs = durationMs,
            segmentMarkers = markers,
            autoSkipEnabled = false,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            autoSkipIntro = false,
            autoSkipCredits = true,
            introDbEnabled = false,
            skipDbEnabled = true
        )
        assertNotNull(creditsAuto)
        assertEquals(SegmentType.OUTRO, creditsAuto!!.segmentType)
        assertEquals(1_360_000L, creditsAuto.targetSeekMs)

        // Blocked if SkipDB is disabled
        assertNull(
            SmartAutoplayController.evaluateAutoSeekTarget(
                positionMs = 1_270_000L,
                durationMs = durationMs,
                segmentMarkers = markers,
                autoSkipEnabled = false,
                isLocked = false,
                isInPip = false,
                hasError = false,
                isScrubbing = false,
                autoSkipIntro = false,
                autoSkipCredits = true,
                introDbEnabled = true,
                skipDbEnabled = false
            )
        )
    }

    @Test
    fun evaluateActiveSkipPill_episodicShowsNextEpisodeDuringCreditsAndMovieShowsSkipCredits() {
        val durationMs = 1_400_000L
        val outroOnly = TitleSegmentMarkers(
            subjectId = "ep_outro",
            mappingVerified = true,
            markers = listOf(marker(SegmentType.OUTRO, 1_260_000L, 1_395_000L))
        )

        // TV episode with next episode -> shows manual "Next Episode" pill during credits
        val tvNextPill = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 1_280_000L,
            durationMs = durationMs,
            segmentMarkers = outroOnly,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false,
            isEpisodic = true,
            hasNextEpisode = true
        )
        assertNotNull(tvNextPill)
        assertEquals("Next Episode", tvNextPill!!.label)
        assertTrue(tvNextPill.isNextEpisodeAction)
        assertEquals("player_next_episode_skip_button", tvNextPill.testTag)

        // TV episode without next episode and without post-credits -> no generic Skip Credits pill
        val tvNoNext = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 1_280_000L,
            durationMs = durationMs,
            segmentMarkers = outroOnly,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false,
            isEpisodic = true,
            hasNextEpisode = false
        )
        assertNull(tvNoNext)

        // Movie -> shows "Skip Credits" pill during credits
        val movieCreditsPill = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 1_280_000L,
            durationMs = durationMs,
            segmentMarkers = outroOnly,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false,
            isEpisodic = false,
            hasNextEpisode = false
        )
        assertNotNull(movieCreditsPill)
        assertEquals("Skip Credits", movieCreditsPill!!.label)
        assertFalse(movieCreditsPill.isNextEpisodeAction)
        assertEquals("player_skip_credits_button", movieCreditsPill.testTag)
    }
}
