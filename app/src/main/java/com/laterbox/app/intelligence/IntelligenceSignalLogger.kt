package com.laterbox.app.intelligence

import com.laterbox.app.data.local.dao.IntelligenceDao
import com.laterbox.app.data.local.entity.IntelligenceSignalEntity
import com.laterbox.app.data.local.entity.IntelligenceSurfaceScope
import com.laterbox.app.data.local.entity.TasteFacetType
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.reminders.NotificationCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Consent-aware Experience Intelligence 3.0 behavioral signal logger.
 *
 * When Cloud Personalization consent is active (default `true`), captures rich Movies & Library
 * behavioral telemetry (raw searches, discovery clicks, playback lifecycle, downloads, recommendations,
 * and session boundaries) and queues `PENDING` events for `/ei/v3/ingest`.
 * When consent is withdrawn (`false`), keeps local state safe and queues zero cloud uploads.
 */
class IntelligenceSignalLogger(
    private val intelligenceDao: IntelligenceDao,
    private val userUnderstandingRepository: UserUnderstandingRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val isIntelligenceEnabled: () -> Boolean = { true },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val onSignalLogged: (() -> Unit)? = null
) {

    private fun isActive(): Boolean = isIntelligenceEnabled()

    @Volatile
    private var currentSessionId: String = java.util.UUID.randomUUID().toString()
    private val sequenceCounter = java.util.concurrent.atomic.AtomicLong(0L)
    private val milestoneCooldowns = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun shouldThrottleLocalMilestone(key: String, minIntervalMs: Long): Boolean {
        if (minIntervalMs <= 0L) return false
        val now = nowMs()
        if (milestoneCooldowns.size > 256) {
            milestoneCooldowns.clear()
        }
        val prev = milestoneCooldowns[key]
        if (prev != null && (now - prev) < minIntervalMs) {
            return true
        }
        milestoneCooldowns[key] = now
        return false
    }

    private suspend fun readScopeAndConsent(): Pair<String, Boolean> = try {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        prefs.accountScope to prefs.cloudPersonalizationConsent
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        // Fail closed on read error so unverified consent never leaks cloud uploads
        "guest" to false
    }

    private fun enrichMetadataJson(
        rawJson: String,
        entryPoint: String = "",
        extraFields: Map<String, Any?> = emptyMap()
    ): String {
        val obj = runCatching {
            if (rawJson.trim().startsWith("{")) org.json.JSONObject(rawJson) else org.json.JSONObject()
        }.getOrElse { org.json.JSONObject() }
        if (!obj.has("v")) obj.put("v", 3)
        if (!obj.has("sessionId")) obj.put("sessionId", currentSessionId)
        if (!obj.has("sequenceNumber")) obj.put("sequenceNumber", sequenceCounter.incrementAndGet())
        if (entryPoint.isNotBlank() && !obj.has("entryPoint")) obj.put("entryPoint", entryPoint)
        for ((k, v) in extraFields) {
            if (v != null) obj.put(k, v)
        }
        return obj.toString()
    }

    private suspend fun insertScopedSignal(
        signal: IntelligenceSignalEntity,
        localOnly: Boolean = false
    ) {
        val (scope, cloudConsent) = readScopeAndConsent()
        val effectiveLocalOnly = localOnly || !cloudConsent
        val enrichedMeta = if (cloudConsent) {
            enrichMetadataJson(signal.metadataJson)
        } else {
            enrichMetadataJson(rawJson = signal.metadataJson).let { raw ->
                runCatching {
                    val o = org.json.JSONObject(raw)
                    o.remove("searchQuery")
                    o.remove("previousQuery")
                    o.remove("previous_query")
                    o.remove("query")
                    o.toString()
                }.getOrDefault("{}")
            }
        }
        val safeTargetKey = if (!cloudConsent && signal.targetKey.startsWith("search:", ignoreCase = true)) {
            "search:sanitized:optout"
        } else {
            signal.targetKey
        }
        val normalized = signal.copy(
            eventId = signal.eventId.takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString(),
            accountScope = scope,
            syncState = if (effectiveLocalOnly) "LOCAL_ONLY" else "PENDING",
            targetKey = safeTargetKey,
            sourceSurface = signal.sourceSurface.ifBlank { signal.surfaceScope.lowercase() },
            metadataJson = enrichedMeta
        )
        intelligenceDao.insertSignal(normalized)
        if (!effectiveLocalOnly) {
            runCatching { onSignalLogged?.invoke() }
        }
    }

    suspend fun logTitleSelected(
        summary: MovieTitleSummary,
        sourceSurface: String = "movies_home",
        entryPoint: String = sourceSurface,
        recommendationId: String? = null,
        railId: String? = null,
        strategy: String? = null,
        positionIndex: Int? = null
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val topics = buildTopicCsv(summary.genres, summary.kind.name.lowercase())
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.TITLE_SELECTED.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = sourceSurface,
                targetKey = summary.stableMediaKey,
                topicsCsv = topics,
                isMediaCue = true,
                strength = 1.0,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = entryPoint,
                    extraFields = mapOf(
                        "kind" to summary.kind.name,
                        "title" to summary.title.take(120),
                        "recommendationId" to recommendationId,
                        "railId" to railId,
                        "strategy" to strategy,
                        "positionIndex" to positionIndex
                    )
                )
            ),
            localOnly = com.laterbox.app.intelligence.model.ExperienceSignalType.TITLE_SELECTED.isLocalOnly
        )
    }

    suspend fun logDiscoveryClick(
        summary: MovieTitleSummary,
        signalType: com.laterbox.app.intelligence.model.ExperienceSignalType,
        sourceSurface: String,
        entryPoint: String = sourceSurface,
        railId: String? = null,
        recommendationId: String? = null,
        strategy: String? = null,
        positionIndex: Int? = null
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val topics = buildTopicCsv(summary.genres, sourceSurface.lowercase())
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = signalType.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = sourceSurface,
                targetKey = summary.stableMediaKey,
                topicsCsv = topics,
                isMediaCue = true,
                strength = 1.2,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = entryPoint,
                    extraFields = mapOf(
                        "kind" to summary.kind.name,
                        "title" to summary.title.take(120),
                        "railId" to railId,
                        "recommendationId" to recommendationId,
                        "strategy" to strategy,
                        "positionIndex" to positionIndex
                    )
                )
            ),
            localOnly = signalType.isLocalOnly
        )
    }

    suspend fun logPlaybackMilestoneLocal(
        summary: MovieTitleSummary,
        signalType: com.laterbox.app.intelligence.model.ExperienceSignalType,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        actualWatchDurationMs: Long = 0L,
        entryPoint: String = "movie_player",
        errorCode: String? = null,
        audioTrackLanguage: String? = null,
        subtitleLanguage: String? = null,
        isDub: Boolean? = null
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val minCooldownMs = when (signalType) {
            com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_PAUSED,
            com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_RESUMED -> 4_000L
            com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_SEEKED -> 3_000L
            else -> 0L
        }
        val throttleKey = "${signalType.wireName}:${summary.stableMediaKey}:${seasonNumber ?: 0}:${episodeNumber ?: 0}"
        if (shouldThrottleLocalMilestone(throttleKey, minCooldownMs)) return@withContext

        val topics = buildTopicCsv(summary.genres, summary.kind.name.lowercase())
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = signalType.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = "movie_player",
                targetKey = summary.stableMediaKey,
                topicsCsv = topics,
                isMediaCue = true,
                strength = when (signalType) {
                    com.laterbox.app.intelligence.model.ExperienceSignalType.STORY_COMPLETED,
                    com.laterbox.app.intelligence.model.ExperienceSignalType.EPISODE_COMPLETED -> 1.8
                    com.laterbox.app.intelligence.model.ExperienceSignalType.EPISODE_RESUMED,
                    com.laterbox.app.intelligence.model.ExperienceSignalType.AUTOPLAY_ACCEPTED -> 1.2
                    com.laterbox.app.intelligence.model.ExperienceSignalType.AUTOPLAY_REJECTED,
                    com.laterbox.app.intelligence.model.ExperienceSignalType.PLAYBACK_ABANDONED -> 0.4
                    else -> 0.7
                },
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = entryPoint,
                    extraFields = mapOf(
                        "posMs" to positionMs.coerceAtLeast(0L),
                        "durMs" to durationMs.coerceAtLeast(0L),
                        "actualWatchDurationMs" to actualWatchDurationMs.takeIf { it > 0L },
                        "se" to (seasonNumber ?: 0),
                        "ep" to (episodeNumber ?: 0),
                        "errorCode" to errorCode,
                        "audioTrackLanguage" to audioTrackLanguage?.takeIf { it.isNotBlank() },
                        "subtitleLanguage" to subtitleLanguage?.takeIf { it.isNotBlank() },
                        "isDub" to isDub,
                        "originalLanguage" to summary.language?.takeIf { it.isNotBlank() && isDub != true }
                    )
                )
            ),
            localOnly = signalType.isLocalOnly
        )
    }

    suspend fun logSegmentSkipped(
        summary: MovieTitleSummary,
        segmentType: String,
        fromMs: Long,
        toMs: Long,
        autoSeek: Boolean,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val topics = buildTopicCsv(summary.genres, segmentType.lowercase())
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.SEGMENT_SKIPPED.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = "movie_player",
                targetKey = summary.stableMediaKey,
                topicsCsv = topics,
                isMediaCue = true,
                strength = 0.6,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = "player_segment_skip",
                    extraFields = mapOf(
                        "segmentType" to segmentType,
                        "posMs" to fromMs.coerceAtLeast(0L),
                        "toMs" to toMs.coerceAtLeast(0L),
                        "autoSeek" to autoSeek,
                        "se" to (seasonNumber ?: 0),
                        "ep" to (episodeNumber ?: 0)
                    )
                )
            ),
            localOnly = com.laterbox.app.intelligence.model.ExperienceSignalType.SEGMENT_SKIPPED.isLocalOnly
        )
    }

    suspend fun logDownloadLifecycle(
        summary: MovieTitleSummary,
        signalType: com.laterbox.app.intelligence.model.ExperienceSignalType,
        qualityLabel: String = "",
        errorReason: String? = null
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val topics = buildTopicCsv(summary.genres, summary.kind.name.lowercase())
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = signalType.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = "downloads",
                targetKey = summary.stableMediaKey,
                topicsCsv = topics,
                isMediaCue = true,
                strength = when (signalType) {
                    com.laterbox.app.intelligence.model.ExperienceSignalType.DOWNLOAD_COMPLETED -> 1.1
                    else -> 0.3
                },
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = "downloads",
                    extraFields = mapOf(
                        "quality" to qualityLabel.takeIf { it.isNotBlank() },
                        "error" to errorReason?.take(120)
                    )
                )
            ),
            localOnly = signalType.isLocalOnly
        )
    }

    suspend fun logDownloadStatus(
        targetKey: String,
        title: String,
        signalType: com.laterbox.app.intelligence.model.ExperienceSignalType,
        qualityLabel: String = "",
        errorReason: String? = null
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = signalType.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = "download_worker",
                targetKey = targetKey.ifBlank { "download:${title.take(64)}" },
                topicsCsv = "",
                isMediaCue = true,
                strength = if (signalType == com.laterbox.app.intelligence.model.ExperienceSignalType.DOWNLOAD_COMPLETED) 1.1 else 0.3,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = "downloads",
                    extraFields = mapOf(
                        "title" to title.take(120),
                        "quality" to qualityLabel.takeIf { it.isNotBlank() },
                        "error" to errorReason?.take(120)
                    )
                )
            ),
            localOnly = signalType.isLocalOnly
        )
    }

    suspend fun logOfflinePlaybackStarted(
        summary: MovieTitleSummary,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val topics = buildTopicCsv(summary.genres, "offline")
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.OFFLINE_PLAYBACK.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = "downloads_player",
                targetKey = summary.stableMediaKey,
                topicsCsv = topics,
                isMediaCue = true,
                strength = 1.0,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = "offline_player",
                    extraFields = mapOf("se" to (seasonNumber ?: 0), "ep" to (episodeNumber ?: 0))
                )
            ),
            localOnly = com.laterbox.app.intelligence.model.ExperienceSignalType.OFFLINE_PLAYBACK.isLocalOnly
        )
    }

    suspend fun logRecommendationInteraction(
        summary: MovieTitleSummary,
        signalType: com.laterbox.app.intelligence.model.ExperienceSignalType,
        railId: String,
        positionIndex: Int = 0,
        recommendationId: String? = null,
        strategy: String? = null
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val isShown = signalType == com.laterbox.app.intelligence.model.ExperienceSignalType.RECOMMENDATION_SHOWN
        if (isShown && shouldThrottleLocalMilestone("REC_SHOWN:$railId:${summary.stableMediaKey}", 60_000L)) {
            return@withContext
        }
        val topics = buildTopicCsv(summary.genres, railId.lowercase())
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = signalType.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = railId,
                targetKey = summary.stableMediaKey,
                topicsCsv = topics,
                isMediaCue = true,
                strength = when (signalType) {
                    com.laterbox.app.intelligence.model.ExperienceSignalType.RECOMMENDATION_SELECTED -> 1.3
                    com.laterbox.app.intelligence.model.ExperienceSignalType.RECOMMENDATION_DISMISSED,
                    com.laterbox.app.intelligence.model.ExperienceSignalType.RECOMMENDATION_IGNORED -> 0.4
                    else -> 0.2
                },
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = railId,
                    extraFields = mapOf(
                        "rail" to railId,
                        "railId" to railId,
                        "idx" to positionIndex,
                        "recommendationId" to recommendationId,
                        "strategy" to strategy
                    )
                )
            ),
            localOnly = signalType.isLocalOnly
        )
    }

    suspend fun logCollectionCreated(
        collectionId: Long,
        surfaceScope: String = IntelligenceSurfaceScope.MOVIES.name
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.COLLECTION_CREATED.wireName,
                surfaceScope = surfaceScope,
                sourceSurface = "collections",
                targetKey = "collection:$collectionId",
                topicsCsv = "",
                isMediaCue = false,
                strength = 1.0,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson("{}", entryPoint = "collections")
            ),
            localOnly = com.laterbox.app.intelligence.model.ExperienceSignalType.COLLECTION_CREATED.isLocalOnly
        )
    }

    suspend fun logSessionLifecycle(started: Boolean, entryPoint: String = "app") = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        if (started) {
            currentSessionId = java.util.UUID.randomUUID().toString()
            sequenceCounter.set(0L)
        }
        val signalType = if (started) {
            com.laterbox.app.intelligence.model.ExperienceSignalType.SESSION_STARTED
        } else {
            com.laterbox.app.intelligence.model.ExperienceSignalType.SESSION_ENDED
        }
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = signalType.wireName,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                sourceSurface = entryPoint,
                targetKey = "session:$currentSessionId",
                topicsCsv = "",
                isMediaCue = false,
                strength = 0.2,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson("{}", entryPoint = entryPoint)
            ),
            localOnly = signalType.isLocalOnly
        )
    }

    private fun buildTopicCsv(genres: List<String>, extra: String): String =
        (genres.map { it.trim().lowercase() } + extra.trim().lowercase())
            .filter { it.isNotBlank() }
            .distinct()
            .take(8)
            .joinToString(",")

    suspend fun logTitleFeedback(item: MovieTitleSummary, reaction: TitleReaction?) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                userUnderstandingRepository.setTitleReaction(item, reaction, ts)
                if (reaction == null) return@withContext

                val facets = TopicExtractor.extractMediaFacets(item)
                val signalType = if (reaction == TitleReaction.LIKE) SIGNAL_TITLE_LIKE else SIGNAL_TITLE_DISLIKE
                val strength = if (reaction == TitleReaction.LIKE) 1.0 else -1.0
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = signalType,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = strength,
                        createdAtMs = ts
                    )
                )
                if (reaction == TitleReaction.LIKE) {
                    for (facet in facets) {
                        val delta = if (facet.facetKey.startsWith("genre:")) 0.26 else 0.10
                        userUnderstandingRepository.reinforceFacet(
                            candidate = facet,
                            delta = delta,
                            provenance = "Liked a ${facet.displayLabel} title",
                            evidenceSummary = "Explicit title like (${facet.displayLabel})",
                            facetType = TasteFacetType.ENDURING_INTEREST,
                            timestampMs = ts,
                            signalType = SIGNAL_TITLE_LIKE,
                            signalQuality = 0.42,
                            isBehavioralEvidence = true
                        )
                    }
                } else {
                    // Cautious negative implication: suppress the specific title via title_feedback,
                    // apply only a gentle attribute nudge so one dislike never bans an entire genre.
                    for (facet in facets.filter { it.facetKey.startsWith("genre:") }) {
                        userUnderstandingRepository.penalizeFacet(facet.facetKey, 0.04, ts)
                    }
                }
            }
        }
    }

    suspend fun logPlaybackFeedback(
        item: MovieTitleSummary,
        reaction: TitleReaction?,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        positionMs: Long? = null,
        durationMs: Long? = null
    ) {
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val isEpisodeScoped = seasonNumber != null && episodeNumber != null
                // Always persist explicit user Like/Dislike even when intelligence logging is disabled
                if (isEpisodeScoped) {
                    userUnderstandingRepository.setEpisodeReaction(
                        item = item,
                        seasonNumber = seasonNumber!!,
                        episodeNumber = episodeNumber!!,
                        reaction = reaction,
                        timestampMs = ts
                    )
                } else {
                    userUnderstandingRepository.setTitleReaction(item, reaction, ts)
                }
                if (reaction == null || !isActive()) return@withContext

                val facets = TopicExtractor.extractMediaFacets(item)
                val signalType = when {
                    isEpisodeScoped && reaction == TitleReaction.LIKE -> "EPISODE_LIKE"
                    isEpisodeScoped && reaction == TitleReaction.DISLIKE -> "EPISODE_DISLIKE"
                    reaction == TitleReaction.LIKE -> SIGNAL_TITLE_LIKE
                    else -> SIGNAL_TITLE_DISLIKE
                }
                val strength = if (reaction == TitleReaction.LIKE) 1.0 else -1.0
                val meta = org.json.JSONObject().apply {
                    put("reactionScope", if (isEpisodeScoped) "episode" else "title")
                    put("sourceSurface", "player")
                    if (seasonNumber != null) put("seasonNumber", seasonNumber)
                    if (episodeNumber != null) put("episodeNumber", episodeNumber)
                    if (positionMs != null && positionMs >= 0L) put("positionMs", positionMs)
                    if (durationMs != null && durationMs > 0L) put("durationMs", durationMs)
                }
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = signalType,
                        surfaceScope = "PLAYER",
                        sourceSurface = "player",
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = strength,
                        metadataJson = meta.toString(),
                        createdAtMs = ts
                    )
                )
                if (reaction == TitleReaction.LIKE) {
                    for (facet in facets) {
                        val delta = if (facet.facetKey.startsWith("genre:")) 0.22 else 0.08
                        userUnderstandingRepository.reinforceFacet(
                            candidate = facet,
                            delta = delta,
                            provenance = if (isEpisodeScoped) "Liked episode of ${facet.displayLabel} series" else "Liked a ${facet.displayLabel} title",
                            evidenceSummary = if (isEpisodeScoped) "Explicit episode like (S${seasonNumber}·E${episodeNumber})" else "Explicit title like (${facet.displayLabel})",
                            facetType = TasteFacetType.ENDURING_INTEREST,
                            timestampMs = ts,
                            signalType = signalType,
                            signalQuality = 0.42,
                            isBehavioralEvidence = true
                        )
                    }
                } else {
                    for (facet in facets.filter { it.facetKey.startsWith("genre:") }) {
                        userUnderstandingRepository.penalizeFacet(facet.facetKey, 0.03, ts)
                    }
                }
            }
        }
    }

    suspend fun logDetailOpened(item: MovieTitleSummary) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_DETAIL_OPEN,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = 0.20,
                        createdAtMs = ts
                    )
                )
                for (facet in facets) {
                    val delta = if (facet.facetKey.startsWith("genre:")) 0.03 else 0.015
                    userUnderstandingRepository.reinforceFacet(
                        candidate = facet,
                        delta = delta,
                        provenance = "Explored ${facet.displayLabel} details",
                        evidenceSummary = "Exploratory detail view (${facet.displayLabel})",
                        facetType = TasteFacetType.SHORT_TERM_INTENT,
                        timestampMs = ts,
                        signalType = SIGNAL_DETAIL_OPEN,
                        signalQuality = 0.05,
                        isBehavioralEvidence = true
                    )
                }
            }
        }
    }

    suspend fun logPlaybackStarted(
        item: MovieTitleSummary,
        audioTrackLanguage: String? = null,
        subtitleLanguage: String? = null,
        isDub: Boolean? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null
    ) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_PLAYBACK_START,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        sourceSurface = "movie_player",
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = 0.35,
                        createdAtMs = ts,
                        metadataJson = enrichMetadataJson(
                            rawJson = "{}",
                            entryPoint = "movie_player",
                            extraFields = mapOf(
                                "audioTrackLanguage" to audioTrackLanguage?.takeIf { it.isNotBlank() },
                                "subtitleLanguage" to subtitleLanguage?.takeIf { it.isNotBlank() },
                                "isDub" to isDub,
                                "originalLanguage" to item.language?.takeIf { it.isNotBlank() && isDub != true },
                                "se" to seasonNumber,
                                "ep" to episodeNumber
                            )
                        )
                    )
                )
                for (facet in facets) {
                    val delta = if (facet.facetKey.startsWith("genre:")) 0.05 else 0.02
                    userUnderstandingRepository.reinforceFacet(
                        candidate = facet,
                        delta = delta,
                        provenance = "Started watching ${facet.displayLabel}",
                        evidenceSummary = "Playback started (${facet.displayLabel})",
                        facetType = TasteFacetType.SHORT_TERM_INTENT,
                        timestampMs = ts,
                        signalType = SIGNAL_PLAYBACK_START,
                        signalQuality = 0.08,
                        isBehavioralEvidence = true
                    )
                }
            }
        }
    }

    suspend fun logEarlyPlaybackExit(item: MovieTitleSummary) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_EARLY_PLAYBACK_EXIT,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = -0.10,
                        createdAtMs = ts
                    )
                )
                // Contextual signal only; never interpret early playback exit as a broad genre dislike.
            }
        }
    }

    suspend fun logWatchlistChange(item: MovieTitleSummary, added: Boolean) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                val topicsCsv = facets.joinToString(",") { it.facetKey }
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = if (added) SIGNAL_WATCHLIST_ADD else SIGNAL_WATCHLIST_REMOVE,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = topicsCsv,
                        isMediaCue = true,
                        strength = if (added) 0.70 else 0.0,
                        createdAtMs = ts
                    )
                )
                if (added) {
                    for (facet in facets) {
                        val delta = if (facet.facetKey.startsWith("genre:")) 0.15 else 0.07
                        userUnderstandingRepository.reinforceFacet(
                            candidate = facet,
                            delta = delta,
                            provenance = "Added to watchlist",
                            evidenceSummary = "Future viewing intent (${facet.displayLabel})",
                            facetType = TasteFacetType.ENDURING_INTEREST,
                            timestampMs = ts,
                            signalType = SIGNAL_WATCHLIST_ADD,
                            signalQuality = 0.24,
                            isBehavioralEvidence = true
                        )
                    }
                }
                // Watchlist removal is NOT a dislike; never penalize genres.
            }
        }
    }

    suspend fun logReminderChange(item: MovieTitleSummary, added: Boolean) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = if (added) SIGNAL_REMINDER_SET else SIGNAL_REMINDER_REMOVE,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = if (added) 0.72 else 0.0,
                        createdAtMs = ts
                    )
                )
                if (added) {
                    for (facet in facets) {
                        val delta = if (facet.facetKey.startsWith("genre:")) 0.14 else 0.06
                        userUnderstandingRepository.reinforceFacet(
                            candidate = facet,
                            delta = delta,
                            provenance = "Set viewing reminder",
                            evidenceSummary = "Explicit future intent (${facet.displayLabel})",
                            facetType = TasteFacetType.ENDURING_INTEREST,
                            timestampMs = ts,
                            signalType = SIGNAL_REMINDER_SET,
                            signalQuality = 0.22,
                            isBehavioralEvidence = true
                        )
                    }
                }
            }
        }
    }

    suspend fun logLinkReminderChange(link: SavedLink, added: Boolean) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val topics = TopicExtractor.extractLibraryTopics(
                    url = link.originalUrl,
                    domain = link.domain,
                    title = link.title,
                    description = link.description
                )
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = if (added) SIGNAL_REMINDER_SET else SIGNAL_REMINDER_REMOVE,
                        surfaceScope = IntelligenceSurfaceScope.LIBRARY.name,
                        targetKey = "link:${link.id}",
                        topicsCsv = topics.joinToString(",") { it.facetKey },
                        isMediaCue = false,
                        strength = if (added) 0.65 else 0.0,
                        createdAtMs = ts
                    )
                )
                if (added) {
                    for (topic in topics) {
                        userUnderstandingRepository.reinforceFacet(
                            candidate = topic,
                            delta = 0.12,
                            provenance = "Set link reminder",
                            evidenceSummary = "Explicit future reading intent (${topic.displayLabel})",
                            facetType = TasteFacetType.ENDURING_INTEREST,
                            timestampMs = ts,
                            signalType = SIGNAL_REMINDER_SET,
                            signalQuality = 0.20,
                            isBehavioralEvidence = true
                        )
                    }
                }
            }
        }
    }

    suspend fun logMovieDownload(item: MovieTitleSummary, removed: Boolean = false) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = if (removed) SIGNAL_MOVIE_DOWNLOAD_REMOVE else SIGNAL_MOVIE_DOWNLOAD,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = if (removed) 0.0 else 0.62,
                        createdAtMs = ts
                    )
                )
                if (!removed) {
                    for (facet in facets) {
                        val delta = if (facet.facetKey.startsWith("genre:")) 0.11 else 0.05
                        userUnderstandingRepository.reinforceFacet(
                            candidate = facet,
                            delta = delta,
                            provenance = "Downloaded for offline viewing",
                            evidenceSummary = "Download interest (${facet.displayLabel})",
                            facetType = TasteFacetType.ENDURING_INTEREST,
                            timestampMs = ts,
                            signalType = SIGNAL_MOVIE_DOWNLOAD,
                            signalQuality = 0.16,
                            isBehavioralEvidence = true
                        )
                    }
                }
            }
        }
    }

    suspend fun logTitleShared(item: MovieTitleSummary) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_TITLE_SHARE,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = 0.45,
                        createdAtMs = ts
                    )
                )
                for (facet in facets) {
                    val delta = if (facet.facetKey.startsWith("genre:")) 0.07 else 0.03
                    userUnderstandingRepository.reinforceFacet(
                        candidate = facet,
                        delta = delta,
                        provenance = "Shared ${facet.displayLabel} title",
                        evidenceSummary = "Shared title (${facet.displayLabel})",
                        facetType = TasteFacetType.SHORT_TERM_INTENT,
                        timestampMs = ts,
                        signalType = SIGNAL_TITLE_SHARE,
                        signalQuality = 0.10,
                        isBehavioralEvidence = true
                    )
                }
            }
        }
    }

    suspend fun logWatchProgress(
        item: MovieTitleSummary,
        positionMs: Long,
        durationMs: Long,
        isCompleted: Boolean,
        isRewatch: Boolean = false,
        isManual: Boolean = false,
        actualWatchDurationMs: Long = 0L
    ) {
        if (!isActive()) return
        val fraction = if (durationMs > 0L) positionMs.toDouble() / durationMs.toDouble() else 0.0
        if (!isCompleted && !isRewatch && !isManual && fraction < 0.15) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                val topicsCsv = facets.joinToString(",") { it.facetKey }
                val signalType = when {
                    isRewatch -> SIGNAL_REWATCH
                    isManual -> SIGNAL_MANUAL_WATCHED
                    isCompleted -> SIGNAL_WATCH_COMPLETED
                    else -> SIGNAL_WATCH_PROGRESS
                }
                val strength = when (signalType) {
                    SIGNAL_REWATCH -> 1.0
                    SIGNAL_WATCH_COMPLETED -> 0.95
                    SIGNAL_MANUAL_WATCHED -> 0.80
                    else -> 0.50
                }
                val quality = when (signalType) {
                    SIGNAL_REWATCH -> 0.42
                    SIGNAL_WATCH_COMPLETED -> 0.36
                    SIGNAL_MANUAL_WATCHED -> 0.28
                    else -> 0.14
                }
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = signalType,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        sourceSurface = "movie_player",
                        targetKey = item.stableMediaKey,
                        topicsCsv = topicsCsv,
                        isMediaCue = true,
                        strength = strength,
                        createdAtMs = ts,
                        metadataJson = enrichMetadataJson(
                            rawJson = "{}",
                            entryPoint = "movie_player",
                            extraFields = mapOf(
                                "posMs" to positionMs.coerceAtLeast(0L),
                                "durMs" to durationMs.coerceAtLeast(0L),
                                "actualWatchDurationMs" to actualWatchDurationMs.takeIf { it > 0L }
                            )
                        )
                    )
                )
                for (facet in facets) {
                    val delta = when {
                        signalType == SIGNAL_REWATCH && facet.facetKey.startsWith("genre:") -> 0.26
                        signalType == SIGNAL_REWATCH -> 0.11
                        signalType == SIGNAL_WATCH_COMPLETED && facet.facetKey.startsWith("genre:") -> 0.22
                        signalType == SIGNAL_WATCH_COMPLETED -> 0.09
                        signalType == SIGNAL_MANUAL_WATCHED && facet.facetKey.startsWith("genre:") -> 0.16
                        signalType == SIGNAL_MANUAL_WATCHED -> 0.07
                        facet.facetKey.startsWith("genre:") -> 0.09
                        else -> 0.04
                    }
                    val provenanceLabel = when (signalType) {
                        SIGNAL_REWATCH -> "Rewatched ${facet.displayLabel}"
                        SIGNAL_MANUAL_WATCHED -> "Marked ${facet.displayLabel} watched"
                        SIGNAL_WATCH_COMPLETED -> "Completed watching ${facet.displayLabel}"
                        else -> "Watching ${facet.displayLabel}"
                    }
                    userUnderstandingRepository.reinforceFacet(
                        candidate = facet,
                        delta = delta,
                        provenance = provenanceLabel,
                        evidenceSummary = "Viewing history in ${facet.displayLabel}",
                        facetType = TasteFacetType.ENDURING_INTEREST,
                        timestampMs = ts,
                        signalType = signalType,
                        signalQuality = quality,
                        isBehavioralEvidence = true
                    )
                }
            }
        }
    }

    suspend fun logContinueWatchingRemoved(item: MovieTitleSummary) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_CONTINUE_WATCHING_REMOVE,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = 0.0,
                        createdAtMs = ts
                    )
                )
                // Removing from Continue Watching is NOT a genre dislike.
            }
        }
    }

    suspend fun logMovieHidden(item: MovieTitleSummary) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_MOVIE_HIDE,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = -0.35,
                        createdAtMs = ts
                    )
                )
                // Hiding one title suppresses that title; do NOT penalize every associated genre.
            }
        }
    }

    suspend fun logSeriesMuted(item: MovieTitleSummary, muted: Boolean) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = if (muted) SIGNAL_SERIES_MUTE else SIGNAL_SERIES_UNMUTE,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = if (muted) -0.15 else 0.10,
                        createdAtMs = ts
                    )
                )
                // Muting series alerts respects title-level mute semantics; never treat as broad genre dislike.
            }
        }
    }

    suspend fun logMediaAddedToCollection(item: MovieTitleSummary, @Suppress("UNUSED_PARAMETER") collectionName: String? = null) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val facets = TopicExtractor.extractMediaFacets(item)
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_COLLECTION_ADD,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        targetKey = item.stableMediaKey,
                        topicsCsv = facets.joinToString(",") { it.facetKey },
                        isMediaCue = true,
                        strength = 0.80,
                        createdAtMs = ts
                    )
                )
                for (facet in facets) {
                    val delta = if (facet.facetKey.startsWith("genre:")) 0.17 else 0.07
                    userUnderstandingRepository.reinforceFacet(
                        candidate = facet,
                        delta = delta,
                        provenance = "Saved to collection",
                        evidenceSummary = "Collection interest (${facet.displayLabel})",
                        facetType = TasteFacetType.ENDURING_INTEREST,
                        timestampMs = ts,
                        signalType = SIGNAL_COLLECTION_ADD,
                        signalQuality = 0.25,
                        isBehavioralEvidence = true
                    )
                }
            }
        }
    }

    suspend fun logLinkSaved(
        linkId: Long,
        url: String,
        domain: String,
        title: String,
        description: String? = null,
        contentType: ContentType = ContentType.WEBSITE,
        collectionNames: List<String> = emptyList()
    ) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val libraryTopics = TopicExtractor.extractLibraryTopics(
                    url = url,
                    domain = domain,
                    title = title,
                    description = description
                )
                val mediaCue = TopicExtractor.extractMediaCueFromLink(
                    url = url,
                    domain = domain,
                    title = title,
                    description = description,
                    contentType = contentType,
                    collectionNames = collectionNames
                )

                val signalFacets = mutableListOf<ExtractedFacetCandidate>()
                signalFacets.addAll(libraryTopics)
                if (mediaCue.isExplicitMediaCue) {
                    mediaCue.genres.forEach { g ->
                        signalFacets.add(
                            ExtractedFacetCandidate(
                                facetKey = TopicExtractor.genreFacetKey(g),
                                displayLabel = g,
                                surfaceScope = IntelligenceSurfaceScope.MOVIES,
                                isMediaCue = true
                            )
                        )
                    }
                    mediaCue.preferredKind?.let { kind ->
                        signalFacets.add(
                            ExtractedFacetCandidate(
                                facetKey = TopicExtractor.kindFacetKey(kind),
                                displayLabel = kind.label,
                                surfaceScope = IntelligenceSurfaceScope.MOVIES,
                                isMediaCue = true
                            )
                        )
                    }
                }

                if (signalFacets.isEmpty() && !mediaCue.isExplicitMediaCue) return@withContext

                val distinctFacets = signalFacets.distinctBy { it.facetKey }
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_LINK_SAVE,
                        surfaceScope = if (mediaCue.isExplicitMediaCue) {
                            IntelligenceSurfaceScope.ALL.name
                        } else {
                            IntelligenceSurfaceScope.LIBRARY.name
                        },
                        targetKey = "link:$linkId",
                        topicsCsv = distinctFacets.joinToString(",") { it.facetKey },
                        isMediaCue = mediaCue.isExplicitMediaCue,
                        strength = if (mediaCue.isExplicitMediaCue) 0.70 else 0.50,
                        createdAtMs = ts
                    )
                )

                for (facet in distinctFacets) {
                    val isMovieCrossSignal = facet.surfaceScope == IntelligenceSurfaceScope.MOVIES
                    userUnderstandingRepository.reinforceFacet(
                        candidate = facet,
                        delta = if (isMovieCrossSignal) 0.16 else 0.14,
                        provenance = if (isMovieCrossSignal) {
                            "Explicit media link cue"
                        } else {
                            "Saved ${facet.displayLabel} link"
                        },
                        evidenceSummary = if (isMovieCrossSignal) {
                            "Explicit media link cue for ${facet.displayLabel}"
                        } else {
                            "Saved reading interest in ${facet.displayLabel}"
                        },
                        facetType = TasteFacetType.ENDURING_INTEREST,
                        timestampMs = ts,
                        signalType = SIGNAL_LINK_SAVE,
                        signalQuality = 0.20,
                        isBehavioralEvidence = true
                    )
                }
            }
        }
    }

    suspend fun logLinkRead(link: SavedLink) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val topics = TopicExtractor.extractLibraryTopics(
                    url = link.originalUrl,
                    domain = link.domain,
                    title = link.title,
                    description = link.description
                )
                val mediaCue = TopicExtractor.extractMediaCueFromLink(
                    url = link.originalUrl,
                    domain = link.domain,
                    title = link.title,
                    description = link.description,
                    contentType = link.contentType,
                    collectionNames = link.collectionNames
                )
                if (topics.isEmpty() && !mediaCue.isExplicitMediaCue) return@withContext

                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_LINK_READ,
                        surfaceScope = IntelligenceSurfaceScope.LIBRARY.name,
                        targetKey = "link:${link.id}",
                        topicsCsv = topics.joinToString(",") { it.facetKey },
                        isMediaCue = mediaCue.isExplicitMediaCue,
                        strength = 0.80,
                        createdAtMs = ts
                    )
                )
                for (topic in topics) {
                    userUnderstandingRepository.reinforceFacet(
                        candidate = topic,
                        delta = 0.18,
                        provenance = "Read ${topic.displayLabel} link",
                        evidenceSummary = "Read saved ${topic.displayLabel} item",
                        facetType = TasteFacetType.ENDURING_INTEREST,
                        timestampMs = ts,
                        signalType = SIGNAL_LINK_READ,
                        signalQuality = 0.25,
                        isBehavioralEvidence = true
                    )
                }
            }
        }
    }

    suspend fun logLinkCollectionAdded(link: SavedLink, collectionName: String? = null) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val allCollections = (link.collectionNames + listOfNotNull(collectionName)).distinct()
                val topics = TopicExtractor.extractLibraryTopics(
                    url = link.originalUrl,
                    domain = link.domain,
                    title = link.title,
                    description = link.description
                )
                val mediaCue = TopicExtractor.extractMediaCueFromLink(
                    url = link.originalUrl,
                    domain = link.domain,
                    title = link.title,
                    description = link.description,
                    contentType = link.contentType,
                    collectionNames = allCollections
                )
                val allFacets = buildList {
                    addAll(topics)
                    if (mediaCue.isExplicitMediaCue) {
                        mediaCue.genres.forEach { g ->
                            add(
                                ExtractedFacetCandidate(
                                    facetKey = TopicExtractor.genreFacetKey(g),
                                    displayLabel = g,
                                    surfaceScope = IntelligenceSurfaceScope.MOVIES,
                                    isMediaCue = true
                                )
                            )
                        }
                    }
                }.distinctBy { it.facetKey }

                if (allFacets.isEmpty() && !mediaCue.isExplicitMediaCue) return@withContext

                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_COLLECTION_ADD,
                        surfaceScope = if (mediaCue.isExplicitMediaCue) {
                            IntelligenceSurfaceScope.ALL.name
                        } else {
                            IntelligenceSurfaceScope.LIBRARY.name
                        },
                        targetKey = "link:${link.id}",
                        topicsCsv = allFacets.joinToString(",") { it.facetKey },
                        isMediaCue = mediaCue.isExplicitMediaCue,
                        strength = 0.70,
                        createdAtMs = ts
                    )
                )
                for (facet in allFacets) {
                    userUnderstandingRepository.reinforceFacet(
                        candidate = facet,
                        delta = 0.14,
                        provenance = "Organized into collection",
                        evidenceSummary = "Collection organization (${facet.displayLabel})",
                        facetType = TasteFacetType.ENDURING_INTEREST,
                        timestampMs = ts,
                        signalType = SIGNAL_COLLECTION_ADD,
                        signalQuality = 0.22,
                        isBehavioralEvidence = true
                    )
                }
            }
        }
    }

    /**
     * Records an explicitly submitted search across Movies or Library.
     * When Cloud Personalization consent is active, preserves the normalized raw search query for
     * `/ei/v3/ingest` semantic interpretation while suppressing accidental duplicate submits.
     */
    suspend fun logSearch(
        surfaceScope: IntelligenceSurfaceScope,
        query: String,
        entryPoint: String = surfaceScope.name.lowercase(),
        previousQuery: String? = null,
        searchFilters: Map<String, Any?> = emptyMap()
    ) {
        if (!isActive()) return
        val clean = query.trim().replace(Regex("\\s+"), " ").take(256)
        if (clean.length < 2) return
        if (shouldThrottleLocalMilestone("SEARCH:${surfaceScope.name}:${clean.lowercase()}", 3_000L)) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val (_, cloudConsent) = readScopeAndConsent()
                val combined = when (surfaceScope) {
                    IntelligenceSurfaceScope.MOVIES ->
                        TopicExtractor.extractMoviesSearchFacets(clean)
                    IntelligenceSurfaceScope.LIBRARY, IntelligenceSurfaceScope.ALL ->
                        TopicExtractor.extractLibraryTopics(query = clean)
                            .map { it.copy(surfaceScope = IntelligenceSurfaceScope.LIBRARY, isMediaCue = false) }
                }.distinctBy { it.facetKey }

                val safeTarget = TopicExtractor.safeSearchTargetKey(surfaceScope, clean, combined)
                val isMediaSearch = surfaceScope == IntelligenceSurfaceScope.MOVIES && combined.isNotEmpty()
                val isRefinement = !previousQuery.isNullOrBlank() &&
                    !previousQuery.trim().equals(clean, ignoreCase = true)
                val filtersObj = if (searchFilters.isNotEmpty()) {
                    org.json.JSONObject().apply {
                        searchFilters.forEach { (k, v) -> if (v != null) put(k, v) }
                    }
                } else {
                    null
                }
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = if (isRefinement) {
                            com.laterbox.app.intelligence.model.ExperienceSignalType.SEARCH_REFINEMENT.wireName
                        } else {
                            SIGNAL_SEARCH
                        },
                        surfaceScope = surfaceScope.name,
                        sourceSurface = entryPoint,
                        targetKey = safeTarget,
                        topicsCsv = combined.joinToString(",") { it.facetKey },
                        isMediaCue = isMediaSearch,
                        strength = if (isRefinement) 0.55 else 0.45,
                        createdAtMs = ts,
                        metadataJson = enrichMetadataJson(
                            rawJson = "{}",
                            entryPoint = entryPoint,
                            extraFields = mapOf(
                                "searchQuery" to (if (cloudConsent) clean else null),
                                "previousQuery" to (if (cloudConsent && isRefinement) previousQuery?.trim()?.take(256) else null),
                                "searchFilters" to filtersObj
                            )
                        )
                    )
                )
                for (facet in combined) {
                    userUnderstandingRepository.reinforceFacet(
                        candidate = facet,
                        delta = 0.11,
                        provenance = "Recent search",
                        evidenceSummary = "Submitted search for ${facet.displayLabel}",
                        facetType = TasteFacetType.SHORT_TERM_INTENT,
                        timestampMs = ts,
                        signalType = SIGNAL_SEARCH,
                        signalQuality = 0.08,
                        isBehavioralEvidence = false
                    )
                }
            }
        }
    }

    suspend fun logSearchInitiated(
        surfaceScope: IntelligenceSurfaceScope,
        entryPoint: String = "search_bar"
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.SEARCH_INITIATED.wireName,
                surfaceScope = surfaceScope.name,
                sourceSurface = entryPoint,
                targetKey = "search:${surfaceScope.name.lowercase()}",
                topicsCsv = "",
                isMediaCue = surfaceScope == IntelligenceSurfaceScope.MOVIES,
                strength = 0.15,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson("{}", entryPoint = entryPoint)
            ),
            localOnly = com.laterbox.app.intelligence.model.ExperienceSignalType.SEARCH_INITIATED.isLocalOnly
        )
    }

    suspend fun logSearchResultOpened(
        surfaceScope: IntelligenceSurfaceScope,
        query: String,
        summary: MovieTitleSummary,
        positionIndex: Int,
        entryPoint: String = "search_results"
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val (_, cloudConsent) = readScopeAndConsent()
        val cleanQuery = query.trim().replace(Regex("\\s+"), " ").take(256)
        val topics = buildTopicCsv(summary.genres, summary.kind.name.lowercase())
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.SEARCH_RESULT_OPENED.wireName,
                surfaceScope = surfaceScope.name,
                sourceSurface = entryPoint,
                targetKey = summary.stableMediaKey,
                topicsCsv = topics,
                isMediaCue = true,
                strength = 1.1,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = entryPoint,
                    extraFields = mapOf(
                        "searchQuery" to (if (cloudConsent && cleanQuery.isNotBlank()) cleanQuery else null),
                        "searchPosition" to positionIndex.coerceAtLeast(0),
                        "title" to summary.title.take(120)
                    )
                )
            ),
            localOnly = com.laterbox.app.intelligence.model.ExperienceSignalType.SEARCH_RESULT_OPENED.isLocalOnly
        )
    }

    suspend fun logSearchAbandoned(
        surfaceScope: IntelligenceSurfaceScope,
        query: String,
        entryPoint: String = "search_bar"
    ) = withContext(Dispatchers.IO) {
        if (!isActive()) return@withContext
        val (_, cloudConsent) = readScopeAndConsent()
        val cleanQuery = query.trim().replace(Regex("\\s+"), " ").take(256)
        if (cleanQuery.length < 2) return@withContext
        insertScopedSignal(
            IntelligenceSignalEntity(
                signalType = com.laterbox.app.intelligence.model.ExperienceSignalType.SEARCH_ABANDONED.wireName,
                surfaceScope = surfaceScope.name,
                sourceSurface = entryPoint,
                targetKey = "search:${surfaceScope.name.lowercase()}",
                topicsCsv = "",
                isMediaCue = surfaceScope == IntelligenceSurfaceScope.MOVIES,
                strength = 0.2,
                createdAtMs = nowMs(),
                metadataJson = enrichMetadataJson(
                    rawJson = "{}",
                    entryPoint = entryPoint,
                    extraFields = mapOf("searchQuery" to (if (cloudConsent) cleanQuery else null))
                )
            ),
            localOnly = com.laterbox.app.intelligence.model.ExperienceSignalType.SEARCH_ABANDONED.isLocalOnly
        )
    }

    suspend fun logNotificationOpened(category: NotificationCategory, targetKey: String? = null) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_NOTIFICATION_OPENED,
                        surfaceScope = categorySurface(category).name,
                        targetKey = targetKey ?: "notif:${category.name}",
                        topicsCsv = "",
                        isMediaCue = category.name.startsWith("MOVIES_"),
                        strength = 0.60,
                        createdAtMs = nowMs()
                    )
                )
            }
        }
    }

    suspend fun logNotificationDismissed(category: NotificationCategory, targetKey: String? = null) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = SIGNAL_NOTIFICATION_DISMISSED,
                        surfaceScope = categorySurface(category).name,
                        targetKey = targetKey ?: "notif:${category.name}",
                        topicsCsv = "",
                        isMediaCue = category.name.startsWith("MOVIES_"),
                        strength = -0.15,
                        createdAtMs = nowMs()
                    )
                )
                // Notification dismissal must NEVER become a taste dislike.
            }
        }
    }

    suspend fun logResurfaceInteraction(link: SavedLink, opened: Boolean) {
        if (!isActive()) return
        runCatching {
            withContext(Dispatchers.IO) {
                val ts = nowMs()
                val topics = TopicExtractor.extractLibraryTopics(
                    url = link.originalUrl,
                    domain = link.domain,
                    title = link.title,
                    description = link.description
                )
                insertScopedSignal(
                    IntelligenceSignalEntity(
                        signalType = if (opened) SIGNAL_RESURFACE_OPENED else SIGNAL_RESURFACE_DISMISSED,
                        surfaceScope = IntelligenceSurfaceScope.LIBRARY.name,
                        targetKey = "link:${link.id}",
                        topicsCsv = topics.joinToString(",") { it.facetKey },
                        isMediaCue = false,
                        strength = if (opened) 0.65 else -0.15,
                        createdAtMs = ts
                    )
                )
                if (opened) {
                    for (topic in topics) {
                        userUnderstandingRepository.reinforceFacet(
                            candidate = topic,
                            delta = 0.10,
                            provenance = "Re-engaged with ${topic.displayLabel} link",
                            evidenceSummary = "Re-engaged with resurfaced ${topic.displayLabel} link",
                            facetType = TasteFacetType.ENDURING_INTEREST,
                            timestampMs = ts,
                            signalType = SIGNAL_RESURFACE_OPENED,
                            signalQuality = 0.14,
                            isBehavioralEvidence = true
                        )
                    }
                }
                // Dismissing a Pick Back Up suggestion must NOT become a topic dislike.
            }
        }
    }

    private fun categorySurface(category: NotificationCategory): IntelligenceSurfaceScope = when (category) {
        NotificationCategory.MOVIE_VIEWING_REMINDER,
        NotificationCategory.MOVIES_CONTINUE_WATCHING,
        NotificationCategory.MOVIES_NEW_SEASON,
        NotificationCategory.MOVIES_WATCHLIST -> IntelligenceSurfaceScope.MOVIES
        else -> IntelligenceSurfaceScope.LIBRARY
    }

    companion object {
        const val SIGNAL_TITLE_LIKE = "TITLE_LIKE"
        const val SIGNAL_TITLE_DISLIKE = "TITLE_DISLIKE"
        const val SIGNAL_DETAIL_OPEN = "DETAIL_OPEN"
        const val SIGNAL_PLAYBACK_START = "PLAYBACK_START"
        const val SIGNAL_EARLY_PLAYBACK_EXIT = "EARLY_PLAYBACK_EXIT"
        const val SIGNAL_WATCH_PROGRESS = "WATCH_PROGRESS"
        const val SIGNAL_WATCH_COMPLETED = "WATCH_COMPLETED"
        const val SIGNAL_REWATCH = "REWATCH"
        const val SIGNAL_MANUAL_WATCHED = "MANUAL_WATCHED"
        const val SIGNAL_WATCHLIST_ADD = "WATCHLIST_ADD"
        const val SIGNAL_WATCHLIST_REMOVE = "WATCHLIST_REMOVE"
        const val SIGNAL_REMINDER_SET = "REMINDER_SET"
        const val SIGNAL_REMINDER_REMOVE = "REMINDER_REMOVE"
        const val SIGNAL_MOVIE_DOWNLOAD = "MOVIE_DOWNLOAD"
        const val SIGNAL_MOVIE_DOWNLOAD_REMOVE = "MOVIE_DOWNLOAD_REMOVE"
        const val SIGNAL_TITLE_SHARE = "TITLE_SHARE"
        const val SIGNAL_CONTINUE_WATCHING_REMOVE = "CONTINUE_WATCHING_REMOVE"
        const val SIGNAL_MOVIE_HIDE = "MOVIE_HIDE"
        const val SIGNAL_SERIES_MUTE = "SERIES_MUTE"
        const val SIGNAL_SERIES_UNMUTE = "SERIES_UNMUTE"
        const val SIGNAL_LINK_SAVE = "LINK_SAVE"
        const val SIGNAL_LINK_READ = "LINK_READ"
        const val SIGNAL_COLLECTION_ADD = "COLLECTION_ADD"
        const val SIGNAL_SEARCH = "SEARCH_QUERY"
        const val SIGNAL_NOTIFICATION_OPENED = "NOTIFICATION_OPENED"
        const val SIGNAL_NOTIFICATION_DISMISSED = "NOTIFICATION_DISMISSED"
        const val SIGNAL_RESURFACE_OPENED = "RESURFACE_OPENED"
        const val SIGNAL_RESURFACE_DISMISSED = "RESURFACE_DISMISSED"
    }
}
