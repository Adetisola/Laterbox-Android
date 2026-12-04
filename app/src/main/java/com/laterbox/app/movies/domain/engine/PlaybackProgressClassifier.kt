package com.laterbox.app.movies.domain.engine

import com.laterbox.app.intelligence.model.PlaybackProgressState
import com.laterbox.app.intelligence.model.PlaybackThresholdConfig
import com.laterbox.app.movies.domain.model.MediaKind
import kotlin.math.min

/**
 * Classifies playback progress milestones cleanly and deterministically (Part 10).
 *
 * Guarantees:
 * - Entry into Continue Watching requires >= 5% progress AND minimum meaningful duration by [MediaKind].
 * - Reaching 95% never auto-completes a title (`NEAR_COMPLETION` instead).
 * - Accidental forward seeks past 95% do not erroneously mark completion without genuine playback.
 * - Distinguishes [PlaybackProgressState.STORY_COMPLETED] from [PlaybackProgressState.PLAYBACK_COMPLETED].
 * - Preserves post-credit/preview playback when those segments exist after outro.
 */
object PlaybackProgressClassifier {

    data class Input(
        val kind: MediaKind,
        val positionMs: Long,
        val durationMs: Long,
        val previousState: PlaybackProgressState = PlaybackProgressState.NOT_STARTED,
        val previousPositionMs: Long = 0L,
        val previousCumulativeWatchedMs: Long = 0L,
        val previousStoryCompletedAt: Long? = null,
        val previousPlaybackCompletedAt: Long? = null,
        val cumulativeWatchedDeltaMs: Long = 0L,
        val isPlaybackEnded: Boolean = false,
        val isGenuineTick: Boolean = true,
        val outroStartMs: Long? = null,
        val hasPostCreditsOrPreview: Boolean = false,
        val manualCompleted: Boolean = false,
        val dismissedFromContinueWatching: Boolean = false,
        val nowMs: Long = System.currentTimeMillis(),
        val config: PlaybackThresholdConfig = PlaybackThresholdConfig()
    )

    data class ClassificationResult(
        val progressState: PlaybackProgressState,
        val isCompleted: Boolean,
        val isEligibleForContinueWatching: Boolean,
        val reachedStoryCompletionNow: Boolean,
        val reachedPlaybackCompletionNow: Boolean,
        val storyCompletedAt: Long?,
        val playbackCompletedAt: Long?,
        val cumulativeWatchedMs: Long
    )

    fun isHistoryItemCompleted(item: com.laterbox.app.movies.domain.model.WatchHistoryItem): Boolean =
        item.isCompleted || item.progressState.isStoryOrPlaybackCompleted

    fun isEntityCompleted(entity: com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity): Boolean =
        entity.isCompleted || PlaybackProgressState.fromWire(entity.progressState).isStoryOrPlaybackCompleted

    fun classify(input: Input): ClassificationResult {
        val cleanPos = input.positionMs.coerceAtLeast(0L)
        val cleanDur = input.durationMs.coerceAtLeast(0L)
        val delta = if (input.isGenuineTick) input.cumulativeWatchedDeltaMs.coerceIn(0L, 60_000L) else 0L
        val totalWatchedMs = (input.previousCumulativeWatchedMs + delta).coerceAtLeast(0L)

        if (input.dismissedFromContinueWatching) {
            return ClassificationResult(
                progressState = PlaybackProgressState.DISMISSED,
                isCompleted = input.previousState.isStoryOrPlaybackCompleted,
                isEligibleForContinueWatching = false,
                reachedStoryCompletionNow = false,
                reachedPlaybackCompletionNow = false,
                storyCompletedAt = input.previousStoryCompletedAt,
                playbackCompletedAt = input.previousPlaybackCompletedAt,
                cumulativeWatchedMs = totalWatchedMs
            )
        }

        if (input.manualCompleted) {
            val completedAt = input.previousPlaybackCompletedAt ?: input.nowMs
            return ClassificationResult(
                progressState = PlaybackProgressState.PLAYBACK_COMPLETED,
                isCompleted = true,
                isEligibleForContinueWatching = false,
                reachedStoryCompletionNow = input.previousStoryCompletedAt == null,
                reachedPlaybackCompletionNow = input.previousPlaybackCompletedAt == null,
                storyCompletedAt = input.previousStoryCompletedAt ?: completedAt,
                playbackCompletedAt = completedAt,
                cumulativeWatchedMs = totalWatchedMs
            )
        }

        val minMeaningfulMs = input.config.minMeaningfulDurationMs(input.kind)
        val ratio = if (cleanDur > 0L) (cleanPos.toFloat() / cleanDur.toFloat()).coerceIn(0f, 1f) else 0f

        // Safeguard against accidental huge forward scrub near the end.
        val jumpMs = (cleanPos - input.previousPositionMs).coerceAtLeast(0L)
        val minGenuineWatchForAutoEnd = if (cleanDur > 0L) {
            min(minMeaningfulMs, (cleanDur * 0.25).toLong().coerceAtLeast(5_000L))
        } else {
            minMeaningfulMs
        }
        val likelyForwardSeekJump = !input.isGenuineTick ||
            (jumpMs > 90_000L && totalWatchedMs < minGenuineWatchForAutoEnd)

        val meetsMinimumEntryThreshold = cleanDur > 0L &&
            ratio >= input.config.minProgressRatio &&
            cleanPos >= min(minMeaningfulMs, (cleanDur * 0.25).toLong().coerceAtLeast(10_000L))

        val reachedStoryBoundaryViaOutro = !input.hasPostCreditsOrPreview &&
            input.outroStartMs != null &&
            input.outroStartMs > 0L &&
            cleanPos >= input.outroStartMs &&
            !likelyForwardSeekJump &&
            totalWatchedMs >= minGenuineWatchForAutoEnd

        val reachedFinalEnd = input.isPlaybackEnded &&
            !likelyForwardSeekJump &&
            (cleanDur == 0L || totalWatchedMs >= minGenuineWatchForAutoEnd || input.previousState == PlaybackProgressState.IN_PROGRESS || input.previousState == PlaybackProgressState.NEAR_COMPLETION)

        val wasStoryDone = input.previousStoryCompletedAt != null ||
            input.previousState == PlaybackProgressState.STORY_COMPLETED
        val wasPlaybackDone = (input.previousPlaybackCompletedAt != null && !likelyForwardSeekJump) ||
            input.previousState == PlaybackProgressState.PLAYBACK_COMPLETED ||
            input.previousState == PlaybackProgressState.EXPLICITLY_WATCHED

        // Rewind back into mid-content starts an active rewatch cleanly in Continue Watching
        val rewoundIntoContent = (wasStoryDone || wasPlaybackDone) &&
            !input.isPlaybackEnded &&
            cleanDur > 0L &&
            ratio in input.config.minProgressRatio..0.88f &&
            input.isGenuineTick

        val nextState: PlaybackProgressState
        var nextStoryAt = input.previousStoryCompletedAt
        var nextPlaybackAt = input.previousPlaybackCompletedAt

        when {
            rewoundIntoContent -> {
                nextState = PlaybackProgressState.IN_PROGRESS
            }
            reachedFinalEnd -> {
                nextState = PlaybackProgressState.PLAYBACK_COMPLETED
                if (nextStoryAt == null) nextStoryAt = input.nowMs
                if (nextPlaybackAt == null) nextPlaybackAt = input.nowMs
            }
            reachedStoryBoundaryViaOutro -> {
                nextState = PlaybackProgressState.STORY_COMPLETED
                if (nextStoryAt == null) nextStoryAt = input.nowMs
            }
            wasPlaybackDone -> {
                nextState = PlaybackProgressState.PLAYBACK_COMPLETED
            }
            wasStoryDone -> {
                nextState = PlaybackProgressState.STORY_COMPLETED
            }
            cleanDur > 0L && ratio >= input.config.nearCompletionRatio -> {
                val canFallbackComplete = input.outroStartMs == null &&
                    input.isGenuineTick &&
                    !likelyForwardSeekJump &&
                    (totalWatchedMs >= minGenuineWatchForAutoEnd || input.previousState == PlaybackProgressState.IN_PROGRESS || input.previousState == PlaybackProgressState.NEAR_COMPLETION)
                if (canFallbackComplete) {
                    nextState = PlaybackProgressState.STORY_COMPLETED
                    if (nextStoryAt == null) nextStoryAt = input.nowMs
                } else {
                    nextState = PlaybackProgressState.NEAR_COMPLETION
                }
            }
            meetsMinimumEntryThreshold || input.previousState.isContinueWatchingEligible -> {
                nextState = PlaybackProgressState.IN_PROGRESS
            }
            else -> {
                nextState = PlaybackProgressState.NOT_STARTED
            }
        }

        val isCompleted = nextState.isStoryOrPlaybackCompleted
        return ClassificationResult(
            progressState = nextState,
            isCompleted = isCompleted,
            isEligibleForContinueWatching = nextState.isContinueWatchingEligible,
            reachedStoryCompletionNow = input.previousStoryCompletedAt == null && nextStoryAt != null,
            reachedPlaybackCompletionNow = input.previousPlaybackCompletedAt == null && nextPlaybackAt != null,
            storyCompletedAt = nextStoryAt,
            playbackCompletedAt = nextPlaybackAt,
            cumulativeWatchedMs = totalWatchedMs
        )
    }
}
