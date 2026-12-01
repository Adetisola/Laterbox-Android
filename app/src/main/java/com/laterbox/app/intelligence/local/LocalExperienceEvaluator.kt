package com.laterbox.app.intelligence.local

import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.model.ExperimentDefinition
import com.laterbox.app.intelligence.model.LocalExperienceEvaluationKpis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/**
 * Strictly on-device Experience Evaluation & deterministic lightweight experiment bucketing.
 *
 * Measures recommendation selection rate, recommendation-to-playback starts, continue watching
 * resumes, search success rate, discovery engagement, completion vs abandonment, explicit
 * likes/dislikes, and playback failure rate.
 *
 * Uses local [UserPreferencesRepository] installId (never Android hardware identifiers)
 * and never synchronizes detailed behavioral evaluation logs automatically.
 */
class LocalExperienceEvaluator(
    private val evaluationDao: ExperienceEvaluationDao,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    object MetricType {
        const val REC_SHOWN = "REC_SHOWN"
        const val REC_SELECTED = "REC_SELECTED"
        const val REC_PLAYBACK_START = "REC_PLAYBACK_START"
        const val CONTINUE_WATCHING_RESUME = "CONTINUE_WATCHING_RESUME"
        const val SEARCH_PERFORMED = "SEARCH_PERFORMED"
        const val SEARCH_SELECTED = "SEARCH_SELECTED"
        const val DISCOVERY_ENGAGEMENT = "DISCOVERY_ENGAGEMENT"
        const val PLAYBACK_COMPLETED = "PLAYBACK_COMPLETED"
        const val PLAYBACK_ABANDONED = "PLAYBACK_ABANDONED"
        const val EXPLICIT_LIKE = "EXPLICIT_LIKE"
        const val EXPLICIT_DISLIKE = "EXPLICIT_DISLIKE"
        const val PLAYBACK_ATTEMPT = "PLAYBACK_ATTEMPT"
        const val PLAYBACK_FAILURE = "PLAYBACK_FAILURE"
    }

    suspend fun recordMetric(
        metricType: String,
        surface: String,
        targetKey: String = "",
        experimentKey: String? = null,
        experimentVariant: String? = null,
        value: Double = 1.0
    ) = withContext(Dispatchers.IO) {
        val now = nowMs()
        evaluationDao.insertMetric(
            LocalEvaluationEventEntity(
                metricType = metricType,
                surface = surface,
                targetKey = targetKey,
                experimentKey = experimentKey,
                experimentVariant = experimentVariant,
                valueNum = value,
                createdAtMs = now
            )
        )
    }

    suspend fun computeKpis(windowDays: Int = 14): LocalExperienceEvaluationKpis = withContext(Dispatchers.IO) {
        val sinceMs = nowMs() - (windowDays.coerceAtLeast(1).toLong() * 24L * 3600L * 1000L)
        val counts = evaluationDao.getMetricCountsSince(sinceMs)
            .associate { it.metric_type to it.cnt }

        val recShown = counts[MetricType.REC_SHOWN] ?: 0
        val recSelected = counts[MetricType.REC_SELECTED] ?: 0
        val recPlaybackStarts = counts[MetricType.REC_PLAYBACK_START] ?: 0
        val cwResumes = counts[MetricType.CONTINUE_WATCHING_RESUME] ?: 0
        val searches = counts[MetricType.SEARCH_PERFORMED] ?: 0
        val searchSelected = counts[MetricType.SEARCH_SELECTED] ?: 0
        val discoveryEng = counts[MetricType.DISCOVERY_ENGAGEMENT] ?: 0
        val completions = counts[MetricType.PLAYBACK_COMPLETED] ?: 0
        val abandonments = counts[MetricType.PLAYBACK_ABANDONED] ?: 0
        val likes = counts[MetricType.EXPLICIT_LIKE] ?: 0
        val dislikes = counts[MetricType.EXPLICIT_DISLIKE] ?: 0
        val playbackFailures = counts[MetricType.PLAYBACK_FAILURE] ?: 0
        val playbackAttempts = (counts[MetricType.PLAYBACK_ATTEMPT] ?: 0).coerceAtLeast(playbackFailures)

        LocalExperienceEvaluationKpis(
            recommendationsShown = recShown,
            recommendationsSelected = recSelected,
            recommendationSelectionRate = if (recShown > 0) recSelected.toDouble() / recShown.toDouble() else 0.0,
            recommendationPlaybackStarts = recPlaybackStarts,
            continueWatchingResumes = cwResumes,
            searchesPerformed = searches,
            searchSelections = searchSelected,
            searchSuccessRate = if (searches > 0) searchSelected.toDouble() / searches.toDouble() else 0.0,
            discoveryEngagements = discoveryEng,
            completions = completions,
            abandonments = abandonments,
            explicitLikes = likes,
            explicitDislikes = dislikes,
            playbackFailures = playbackFailures,
            playbackAttempts = playbackAttempts,
            playbackFailureRate = if (playbackAttempts > 0) playbackFailures.toDouble() / playbackAttempts.toDouble() else 0.0
        )
    }

    suspend fun getOrAssignVariant(definition: ExperimentDefinition): String = withContext(Dispatchers.IO) {
        require(definition.variants.isNotEmpty()) { "Experiment variants cannot be empty" }
        evaluationDao.getExperimentAssignment(definition.experimentKey)?.let { existing ->
            if (existing.variant in definition.variants) {
                return@withContext existing.variant
            }
        }
        val installId = runCatching { userPreferencesRepository.userPreferencesFlow.first().installId }
            .getOrDefault("local_default_install")
        val assigned = computeDeterministicVariant(installId, definition)
        evaluationDao.insertExperimentAssignment(
            LocalExperimentEntity(
                experimentKey = definition.experimentKey,
                variant = assigned,
                assignedAtMs = nowMs()
            )
        )
        assigned
    }

    suspend fun pruneOldMetrics(maxRows: Int = 2000, maxAgeDays: Int = 30) = withContext(Dispatchers.IO) {
        val cutoffMs = nowMs() - (maxAgeDays.coerceAtLeast(1).toLong() * 24L * 3600L * 1000L)
        evaluationDao.deleteMetricsOlderThan(cutoffMs)
        evaluationDao.trimMetricsToMaxRows(maxRows)
    }

    companion object {
        fun computeDeterministicVariant(
            installId: String,
            definition: ExperimentDefinition
        ): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$installId:${definition.experimentKey}".toByteArray(Charsets.UTF_8))
            val bucket = (((digest[0].toInt() and 0xFF) shl 8) or (digest[1].toInt() and 0xFF)) % 100

            val weights = if (definition.trafficWeights.size == definition.variants.size && definition.trafficWeights.sum() > 0) {
                definition.trafficWeights
            } else {
                List(definition.variants.size) { 100 / definition.variants.size }
            }

            var cumulative = 0
            val totalWeight = weights.sum().coerceAtLeast(1)
            val scaledBucket = (bucket * totalWeight) / 100
            for (i in definition.variants.indices) {
                cumulative += weights[i]
                if (scaledBucket < cumulative) {
                    return definition.variants[i]
                }
            }
            return definition.variants.last()
        }
    }
}
