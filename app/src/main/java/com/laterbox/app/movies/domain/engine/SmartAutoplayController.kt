package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.model.SegmentMarker
import com.laterbox.app.intelligence.model.SegmentType
import com.laterbox.app.intelligence.model.TitleSegmentMarkers
import com.laterbox.app.movies.domain.model.PlaybackMarkerWindow

data class SkipPillTarget(
    val segmentType: SegmentType,
    val label: String,
    val targetSeekMs: Long,
    val testTag: String,
    val isNextEpisodeAction: Boolean = false
)

/**
 * Pure, testable playback intelligence decisions for Skip Intro/Recap/Credits
 * floating pills and Smart Autoplay countdown triggering & pause/buffering guards.
 */
object SmartAutoplayController {

    fun evaluateActiveSkipPill(
        positionMs: Long,
        durationMs: Long,
        segmentMarkers: TitleSegmentMarkers?,
        legacyIntro: PlaybackMarkerWindow?,
        legacyRecap: PlaybackMarkerWindow?,
        introSkipEnabled: Boolean,
        isLocked: Boolean,
        isInPip: Boolean,
        hasError: Boolean,
        isScrubbing: Boolean,
        showNextEpisodeCard: Boolean,
        showMovieEndCard: Boolean,
        showSkipButtons: Boolean = true,
        introDbEnabled: Boolean = true,
        skipDbEnabled: Boolean = true,
        isEpisodic: Boolean = false,
        hasNextEpisode: Boolean = false
    ): SkipPillTarget? {
        if (!introSkipEnabled || !showSkipButtons || isLocked || isInPip || hasError || isScrubbing || showMovieEndCard) {
            return null
        }

        val introMarker = segmentMarkers?.introMarker?.takeIf {
            isSegmentSourceAllowed(it.source, introDbEnabled, skipDbEnabled)
        }
        if (introMarker != null && introMarker.contains(positionMs) && !showNextEpisodeCard) {
            val clampedEnd = if (durationMs > 2_000L) introMarker.endMs.coerceAtMost(durationMs - 1_500L) else introMarker.endMs
            if (clampedEnd > positionMs + 1_000L) {
                return SkipPillTarget(
                    segmentType = SegmentType.INTRO,
                    label = "Skip Intro",
                    targetSeekMs = clampedEnd.coerceAtLeast(0L),
                    testTag = "player_skip_intro_button"
                )
            }
        } else if (segmentMarkers == null && !showNextEpisodeCard && legacyIntro != null && positionMs in legacyIntro.startMs until legacyIntro.endMs) {
            return SkipPillTarget(
                segmentType = SegmentType.INTRO,
                label = "Skip Intro",
                targetSeekMs = legacyIntro.endMs.coerceAtLeast(0L),
                testTag = "player_skip_intro_button"
            )
        }

        val recapMarker = segmentMarkers?.recapMarker?.takeIf {
            isSegmentSourceAllowed(it.source, introDbEnabled, skipDbEnabled)
        }
        if (recapMarker != null && recapMarker.contains(positionMs) && !showNextEpisodeCard) {
            val clampedEnd = if (durationMs > 2_000L) recapMarker.endMs.coerceAtMost(durationMs - 1_500L) else recapMarker.endMs
            if (clampedEnd > positionMs + 1_000L) {
                return SkipPillTarget(
                    segmentType = SegmentType.RECAP,
                    label = "Skip Recap",
                    targetSeekMs = clampedEnd.coerceAtLeast(0L),
                    testTag = "player_skip_recap_button"
                )
            }
        } else if (segmentMarkers == null && !showNextEpisodeCard && legacyRecap != null && positionMs in legacyRecap.startMs until legacyRecap.endMs) {
            return SkipPillTarget(
                segmentType = SegmentType.RECAP,
                label = "Skip Recap",
                targetSeekMs = legacyRecap.endMs.coerceAtLeast(0L),
                testTag = "player_skip_recap_button"
            )
        }

        val outroMarker = segmentMarkers?.outroMarker?.takeIf {
            isSegmentSourceAllowed(it.source, introDbEnabled, skipDbEnabled)
        }
        if (outroMarker != null && outroMarker.contains(positionMs)) {
            val postStart = findEarliestPostCreditsOrPreviewStart(segmentMarkers, afterMs = outroMarker.startMs)
            if (isEpisodic) {
                if (postStart != null && postStart < outroMarker.endMs && postStart > positionMs + 1_000L) {
                    return SkipPillTarget(
                        segmentType = SegmentType.OUTRO,
                        label = "Skip Credits",
                        targetSeekMs = postStart,
                        testTag = "player_skip_credits_button"
                    )
                }
                if (hasNextEpisode && !showNextEpisodeCard) {
                    return SkipPillTarget(
                        segmentType = SegmentType.OUTRO,
                        label = "Next Episode",
                        targetSeekMs = outroMarker.endMs,
                        testTag = "player_next_episode_skip_button",
                        isNextEpisodeAction = true
                    )
                }
                return null
            }

            if (!showNextEpisodeCard) {
                val targetMs = if (postStart != null && postStart < outroMarker.endMs) {
                    postStart
                } else if (durationMs > 2_000L) {
                    outroMarker.endMs.coerceAtMost(durationMs - 1_500L).coerceAtLeast(positionMs)
                } else {
                    outroMarker.endMs
                }
                if (targetMs > positionMs + 1_000L) {
                    return SkipPillTarget(
                        segmentType = SegmentType.OUTRO,
                        label = "Skip Credits",
                        targetSeekMs = targetMs,
                        testTag = "player_skip_credits_button"
                    )
                }
            }
        }

        return null
    }

    /**
     * Conservative automatic seeking guard: never triggers without reliable duration,
     * verified/exact classification, !adjusted, confidence >= 0.75, and non-protected segment type.
     */
    fun evaluateAutoSeekTarget(
        positionMs: Long,
        durationMs: Long,
        segmentMarkers: TitleSegmentMarkers?,
        autoSkipEnabled: Boolean,
        isLocked: Boolean,
        isInPip: Boolean,
        hasError: Boolean,
        isScrubbing: Boolean,
        autoSkipIntro: Boolean = autoSkipEnabled,
        autoSkipCredits: Boolean = false,
        introDbEnabled: Boolean = true,
        skipDbEnabled: Boolean = true
    ): SkipPillTarget? {
        if ((!autoSkipIntro && !autoSkipCredits) || durationMs <= 0L || isLocked || isInPip || hasError || isScrubbing) {
            return null
        }
        if (autoSkipIntro) {
            val intro = segmentMarkers?.autoSeekMarkerFor(SegmentType.INTRO)?.takeIf {
                isSegmentSourceAllowed(it.source, introDbEnabled, skipDbEnabled)
            }
            if (isSafeForAutoSeek(intro, durationMs) && intro!!.contains(positionMs)) {
                val target = intro.endMs.coerceAtMost((durationMs - 1_500L).coerceAtLeast(0L)).coerceAtLeast(0L)
                if (target > positionMs + 1_000L) {
                    return SkipPillTarget(
                        segmentType = SegmentType.INTRO,
                        label = "Skip Intro",
                        targetSeekMs = target,
                        testTag = "player_skip_intro_button"
                    )
                }
            }
            val recap = segmentMarkers?.autoSeekMarkerFor(SegmentType.RECAP)?.takeIf {
                isSegmentSourceAllowed(it.source, introDbEnabled, skipDbEnabled)
            }
            if (isSafeForAutoSeek(recap, durationMs) && recap!!.contains(positionMs)) {
                val target = recap.endMs.coerceAtMost((durationMs - 1_500L).coerceAtLeast(0L)).coerceAtLeast(0L)
                if (target > positionMs + 1_000L) {
                    return SkipPillTarget(
                        segmentType = SegmentType.RECAP,
                        label = "Skip Recap",
                        targetSeekMs = target,
                        testTag = "player_skip_recap_button"
                    )
                }
            }
        }
        if (autoSkipCredits) {
            val outro = segmentMarkers?.autoSeekMarkerFor(SegmentType.OUTRO)?.takeIf {
                isSegmentSourceAllowed(it.source, introDbEnabled, skipDbEnabled)
            }
            if (isSafeForAutoSeek(outro, durationMs) && outro!!.contains(positionMs)) {
                val postStart = findEarliestPostCreditsOrPreviewStart(segmentMarkers, afterMs = outro.startMs)
                val rawTarget = if (postStart != null && postStart < outro.endMs) {
                    postStart
                } else {
                    outro.endMs.coerceAtMost((durationMs - 1_500L).coerceAtLeast(0L))
                }
                val target = rawTarget.coerceAtLeast(0L)
                if (target > positionMs + 1_000L) {
                    return SkipPillTarget(
                        segmentType = SegmentType.OUTRO,
                        label = "Skip Credits",
                        targetSeekMs = target,
                        testTag = "player_skip_credits_button"
                    )
                }
            }
        }
        return null
    }

    private fun isSegmentSourceAllowed(
        source: String,
        introDbEnabled: Boolean,
        skipDbEnabled: Boolean
    ): Boolean = when (source.trim().lowercase()) {
        "introdb" -> introDbEnabled
        "skipdb" -> skipDbEnabled
        else -> introDbEnabled || skipDbEnabled
    }

    fun isSafeForAutoSeek(marker: SegmentMarker?, durationMs: Long): Boolean {
        if (marker == null || durationMs <= 0L) return false
        if (!marker.safeForAutoSeek || marker.adjusted) return false
        if (marker.segmentType == SegmentType.POST_CREDITS || marker.segmentType == SegmentType.PREVIEW) return false
        val endGraceMs = if (marker.segmentType == SegmentType.OUTRO) 15_000L else 5_000L
        if (!marker.isValidWindow || marker.startMs < 0L || marker.endMs > durationMs + endGraceMs) return false
        if (marker.confidence < 0.75) return false
        return marker.matchType == com.laterbox.app.intelligence.model.SegmentMatchClassification.EXACT ||
            marker.matchType == com.laterbox.app.intelligence.model.SegmentMatchClassification.VERIFIED
    }

    fun hasPostCreditsOrPreviewAfterOutro(segmentMarkers: TitleSegmentMarkers?): Boolean {
        val outro = segmentMarkers?.outroMarker ?: return false
        return findEarliestPostCreditsOrPreviewStart(segmentMarkers, afterMs = outro.startMs) != null
    }

    fun shouldTriggerNextEpisodeOverlay(
        isLocalFile: Boolean,
        hasNextEpisode: Boolean,
        nextEpisodeCancelled: Boolean,
        hasError: Boolean,
        positionMs: Long,
        durationMs: Long,
        isPlaybackEnded: Boolean,
        segmentMarkers: TitleSegmentMarkers?
    ): Boolean {
        if (isLocalFile || !hasNextEpisode || nextEpisodeCancelled || hasError) return false
        if (isPlaybackEnded) return true

        val outro = segmentMarkers?.outroMarker
        if (outro != null && outro.isValidWindow) {
            val postCredits = segmentMarkers.postCreditsMarker?.takeIf { it.startMs >= outro.startMs }
            val preview = segmentMarkers.previewMarker?.takeIf { it.startMs >= outro.startMs }
            val protectedEndMs = listOfNotNull(postCredits?.endMs, preview?.endMs).maxOrNull()
            return if (protectedEndMs != null) {
                // Preserve post-credits / preview scenes: only show countdown after they finish.
                positionMs >= protectedEndMs
            } else {
                positionMs >= outro.startMs
            }
        }

        // Fallback when outro timestamps are unavailable
        return durationMs > 25_000L && (durationMs - positionMs) in 1L..10_000L
    }

    fun shouldTickCountdown(
        showNextEpisodeCard: Boolean,
        autoplayNextEpisode: Boolean,
        nextEpisodeCancelled: Boolean,
        isInPip: Boolean,
        isPlaying: Boolean,
        isBuffering: Boolean,
        isPlaybackEnded: Boolean
    ): Boolean {
        if (!showNextEpisodeCard || !autoplayNextEpisode || nextEpisodeCancelled || isInPip) return false
        return isPlaybackEnded || (isPlaying && !isBuffering)
    }

    private fun findEarliestPostCreditsOrPreviewStart(
        segmentMarkers: TitleSegmentMarkers?,
        afterMs: Long
    ): Long? {
        if (segmentMarkers == null) return null
        val candidates: List<SegmentMarker> = listOfNotNull(
            segmentMarkers.postCreditsMarker,
            segmentMarkers.previewMarker
        ).filter { it.isValidWindow && it.startMs >= afterMs }
        return candidates.minOfOrNull { it.startMs }
    }
}
