package com.laterbox.app.intelligence

import com.laterbox.app.data.local.entity.IntelligenceSignalEntity
import com.laterbox.app.data.local.entity.TitleFeedbackEntity
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

data class EiSignalEventPayload(
    val eventId: String,
    val signalType: String,
    val surfaceScope: String,
    val targetKey: String,
    val topics: List<String>,
    val isMediaCue: Boolean,
    val strength: Double,
    val createdAtMs: Long,
    val deviceId: String,
    val sourceSurface: String,
    val metadata: Map<String, Any?> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("eventId", eventId)
        put("signalType", signalType)
        put("surfaceScope", surfaceScope.ifBlank { "MOVIES" })
        put("targetKey", targetKey.take(256))
        put("topics", JSONArray(topics.take(24)))
        put("isMediaCue", isMediaCue)
        put("strength", strength.coerceIn(0.0, 10.0))
        put("createdAtMs", createdAtMs.coerceAtLeast(0L))
        put("deviceId", deviceId.take(128))
        put("sourceSurface", sourceSurface.take(64))
        put("metadata", JSONObject().apply {
            for ((k, v) in metadata) {
                if (k.isNotBlank() && v != null) put(k, v)
            }
        })
    }

    companion object {
        fun fromEntity(entity: IntelligenceSignalEntity, deviceId: String): EiSignalEventPayload {
            val safeEventId = entity.eventId.takeIf { it.length >= 4 }
                ?: "legacy-${entity.id}-${entity.createdAtMs}"
            val safeScope = when (entity.surfaceScope.uppercase()) {
                "MOVIES", "LIBRARY", "ALL" -> entity.surfaceScope.uppercase()
                else -> "MOVIES"
            }
            val topics = entity.topicsCsv.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(24)
            val metaMap = linkedMapOf<String, Any?>()
            if (entity.metadataJson.isNotBlank() && entity.metadataJson != "{}") {
                runCatching {
                    val obj = JSONObject(entity.metadataJson)
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        metaMap[k] = obj.opt(k)
                    }
                }
            }
            if (entity.strength < 0.0) {
                metaMap["signedStrength"] = entity.strength
            }
            return EiSignalEventPayload(
                eventId = safeEventId,
                signalType = entity.signalType,
                surfaceScope = safeScope,
                targetKey = entity.targetKey,
                topics = topics,
                isMediaCue = entity.isMediaCue,
                strength = abs(entity.strength).coerceIn(0.0, 10.0),
                createdAtMs = entity.createdAtMs,
                deviceId = deviceId,
                sourceSurface = entity.sourceSurface.ifBlank { safeScope.lowercase() },
                metadata = metaMap
            )
        }
    }
}

data class CloudUserFacetDto(
    val facetKey: String,
    val facetType: String,
    val surfaceScope: String,
    val displayLabel: String,
    val score: Double,
    val confidence: Double,
    val provenance: String,
    val evidenceSummary: String,
    val evidenceCount: Int,
    val evidenceTypes: List<String>,
    val firstObservedAtMs: Long,
    val lastObservedAtMs: Long,
    val expiresAtMs: Long?,
    val hasBehavioralEvidence: Boolean,
    val includeInAssistantContext: Boolean,
    val isSuppressedByUser: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("facetKey", facetKey)
        put("facetType", facetType)
        put("surfaceScope", surfaceScope)
        put("displayLabel", displayLabel)
        put("score", score)
        put("confidence", confidence)
        put("provenance", provenance.take(64))
        put("evidenceSummary", evidenceSummary.take(320))
        put("evidenceCount", evidenceCount.coerceAtLeast(1))
        put("evidenceTypes", JSONArray(evidenceTypes.take(32)))
        put("firstObservedAtMs", firstObservedAtMs.coerceAtLeast(0L))
        put("lastObservedAtMs", lastObservedAtMs.coerceAtLeast(0L))
        if (expiresAtMs != null && expiresAtMs >= 0L) put("expiresAtMs", expiresAtMs)
        put("hasBehavioralEvidence", hasBehavioralEvidence)
        put("includeInAssistantContext", includeInAssistantContext)
        put("isSuppressedByUser", isSuppressedByUser)
    }

    fun toRoomEntity(): UserTasteFacetEntity {
        val mappedScope = when (surfaceScope.uppercase()) {
            "ALL", "MOVIES", "LIBRARY" -> surfaceScope.uppercase()
            else -> "MOVIES"
        }
        val mappedType = when (facetType.uppercase()) {
            "EXPLICIT_LIKE", "EXPLICIT_DISLIKE", "ENDURING_INTEREST", "SHORT_TERM_INTENT" -> facetType.uppercase()
            "AVOIDANCE" -> "EXPLICIT_DISLIKE"
            else -> "ENDURING_INTEREST"
        }
        return UserTasteFacetEntity(
            facetKey = facetKey,
            facetType = mappedType,
            surfaceScope = mappedScope,
            displayLabel = displayLabel.take(48),
            score = score.coerceIn(0.05, 1.0),
            confidence = confidence.coerceIn(0.15, 1.0),
            provenance = provenance.take(120),
            evidenceSummary = evidenceSummary.take(140),
            includeInAssistantContext = includeInAssistantContext,
            isSuppressedByUser = isSuppressedByUser,
            firstObservedAtMs = firstObservedAtMs,
            lastReinforcedAtMs = lastObservedAtMs,
            expiresAtMs = expiresAtMs,
            hasBehavioralEvidence = hasBehavioralEvidence,
            independentEvidenceCount = evidenceCount.coerceAtLeast(1),
            supportingSignalTypesCsv = evidenceTypes.joinToString(",")
        )
    }

    companion object {
        fun fromJson(obj: JSONObject): CloudUserFacetDto? {
            val key = obj.optString("facetKey", "").trim()
            val label = obj.optString("displayLabel", "").trim()
            if (key.length < 2 || label.isEmpty()) return null
            val typesArr = obj.optJSONArray("evidenceTypes")
            val types = buildList {
                if (typesArr != null) {
                    for (i in 0 until typesArr.length()) {
                        typesArr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
            }
            return CloudUserFacetDto(
                facetKey = key,
                facetType = obj.optString("facetType", "ENDURING_INTEREST"),
                surfaceScope = obj.optString("surfaceScope", "MOVIES"),
                displayLabel = label,
                score = obj.optDouble("score", 0.5),
                confidence = obj.optDouble("confidence", 0.5),
                provenance = obj.optString("provenance", "cloud_ei"),
                evidenceSummary = obj.optString("evidenceSummary", ""),
                evidenceCount = obj.optInt("evidenceCount", 1).coerceAtLeast(1),
                evidenceTypes = types,
                firstObservedAtMs = obj.optLong("firstObservedAtMs", 0L),
                lastObservedAtMs = obj.optLong("lastObservedAtMs", 0L),
                expiresAtMs = if (obj.has("expiresAtMs") && !obj.isNull("expiresAtMs")) obj.optLong("expiresAtMs") else null,
                hasBehavioralEvidence = obj.optBoolean("hasBehavioralEvidence", true),
                includeInAssistantContext = obj.optBoolean("includeInAssistantContext", false),
                isSuppressedByUser = obj.optBoolean("isSuppressedByUser", false)
            )
        }

        fun fromEntity(entity: UserTasteFacetEntity): CloudUserFacetDto {
            val backendFacetType = when (entity.facetType.uppercase()) {
                "EXPLICIT_LIKE", "EXPLICIT_DISLIKE", "ENDURING_INTEREST", "SHORT_TERM_INTENT" -> entity.facetType.uppercase()
                else -> "ENDURING_INTEREST"
            }
            val backendScope = when (entity.surfaceScope.uppercase()) {
                "ALL", "MOVIES", "LIBRARY" -> entity.surfaceScope.uppercase()
                else -> "MOVIES"
            }
            return CloudUserFacetDto(
                facetKey = entity.facetKey,
                facetType = backendFacetType,
                surfaceScope = backendScope,
                displayLabel = entity.displayLabel.take(120),
                score = entity.score,
                confidence = entity.confidence,
                provenance = entity.provenance.take(64),
                evidenceSummary = entity.evidenceSummary.take(320),
                evidenceCount = entity.independentEvidenceCount.coerceAtLeast(1),
                evidenceTypes = entity.supportingSignalTypesCsv.split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(32),
                firstObservedAtMs = entity.firstObservedAtMs,
                lastObservedAtMs = entity.lastReinforcedAtMs,
                expiresAtMs = entity.expiresAtMs,
                hasBehavioralEvidence = entity.hasBehavioralEvidence,
                includeInAssistantContext = entity.includeInAssistantContext,
                isSuppressedByUser = entity.isSuppressedByUser
            )
        }
    }
}

data class CloudTitleFeedbackDto(
    val mediaKey: String,
    val compositeId: String,
    val providerId: String,
    val titleId: String,
    val canonicalId: String,
    val kind: String,
    val title: String,
    val reaction: String,
    val genres: List<String>,
    val updatedAtMs: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("mediaKey", mediaKey)
        put("compositeId", compositeId)
        put("providerId", providerId)
        put("titleId", titleId)
        put("canonicalId", canonicalId)
        put("kind", kind)
        put("title", title)
        put("reaction", if (reaction.equals("DISLIKE", ignoreCase = true)) "DISLIKE" else "LIKE")
        put("genres", JSONArray(genres.take(20)))
        put("updatedAtMs", updatedAtMs.coerceAtLeast(0L))
    }

    fun toRoomEntity(): TitleFeedbackEntity = TitleFeedbackEntity(
        mediaKey = mediaKey,
        compositeId = compositeId.ifBlank { mediaKey },
        providerId = providerId.ifBlank { "moviebox" },
        titleId = titleId.ifBlank { mediaKey.substringAfter(':') },
        canonicalId = canonicalId.takeIf { it.isNotBlank() },
        kind = kind.ifBlank { "movie" },
        title = title,
        reaction = if (reaction.equals("DISLIKE", ignoreCase = true)) "DISLIKE" else "LIKE",
        genresCsv = genres.joinToString(","),
        updatedAtMs = updatedAtMs
    )

    companion object {
        fun fromJson(obj: JSONObject): CloudTitleFeedbackDto? {
            val mediaKey = obj.optString("mediaKey", "").trim()
            if (mediaKey.isEmpty()) return null
            val genresArr = obj.optJSONArray("genres")
            val genres = buildList {
                if (genresArr != null) {
                    for (i in 0 until genresArr.length()) {
                        genresArr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
            }
            return CloudTitleFeedbackDto(
                mediaKey = mediaKey,
                compositeId = obj.optString("compositeId", mediaKey),
                providerId = obj.optString("providerId", "moviebox"),
                titleId = obj.optString("titleId", ""),
                canonicalId = obj.optString("canonicalId", ""),
                kind = obj.optString("kind", "movie"),
                title = obj.optString("title", ""),
                reaction = obj.optString("reaction", "LIKE"),
                genres = genres,
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        }

        fun fromEntity(entity: TitleFeedbackEntity): CloudTitleFeedbackDto = CloudTitleFeedbackDto(
            mediaKey = entity.mediaKey,
            compositeId = entity.compositeId,
            providerId = entity.providerId,
            titleId = entity.titleId,
            canonicalId = entity.canonicalId.orEmpty(),
            kind = entity.kind,
            title = entity.title,
            reaction = entity.reaction,
            genres = entity.genresCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            updatedAtMs = entity.updatedAtMs
        )
    }
}

data class CloudUserProfileDto(
    val scopeKey: String,
    val schemaVersion: Int,
    val profileVersion: Int,
    val modelVersion: String,
    val updatedAtMs: Long,
    val lastCloudSynthesisAtMs: Long,
    val totalSignalsProcessed: Int,
    val summaryNarrative: String,
    val facets: List<CloudUserFacetDto>,
    val explicitTitleFeedback: List<CloudTitleFeedbackDto>,
    val rawJson: String
) {
    fun toJson(): JSONObject = runCatching { JSONObject(rawJson) }.getOrElse {
        JSONObject().apply {
            put("scopeKey", scopeKey)
            put("schemaVersion", schemaVersion)
            put("profileVersion", profileVersion)
            put("modelVersion", modelVersion)
            put("updatedAtMs", updatedAtMs)
            put("lastCloudSynthesisAtMs", lastCloudSynthesisAtMs)
            put("totalSignalsProcessed", totalSignalsProcessed)
            put("summaryNarrative", summaryNarrative)
            put("facets", JSONArray().apply { facets.forEach { put(it.toJson()) } })
            put("explicitTitleFeedback", JSONArray().apply { explicitTitleFeedback.forEach { put(it.toJson()) } })
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): CloudUserProfileDto {
            val facetsArr = obj.optJSONArray("facets")
            val facets = buildList {
                if (facetsArr != null) {
                    for (i in 0 until facetsArr.length()) {
                        facetsArr.optJSONObject(i)?.let { CloudUserFacetDto.fromJson(it) }?.let(::add)
                    }
                }
            }
            val fbArr = obj.optJSONArray("explicitTitleFeedback")
            val feedbacks = buildList {
                if (fbArr != null) {
                    for (i in 0 until fbArr.length()) {
                        fbArr.optJSONObject(i)?.let { CloudTitleFeedbackDto.fromJson(it) }?.let(::add)
                    }
                }
            }
            return CloudUserProfileDto(
                scopeKey = obj.optString("scopeKey", ""),
                schemaVersion = obj.optInt("schemaVersion", 2),
                profileVersion = obj.optInt("profileVersion", 1),
                modelVersion = obj.optString("modelVersion", "deterministic-v2"),
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
                lastCloudSynthesisAtMs = obj.optLong("lastCloudSynthesisAtMs", 0L),
                totalSignalsProcessed = obj.optInt("totalSignalsProcessed", 0),
                summaryNarrative = obj.optString("summaryNarrative", ""),
                facets = facets,
                explicitTitleFeedback = feedbacks,
                rawJson = obj.toString()
            )
        }

        fun fromLocal(
            scopeKey: String,
            facets: List<UserTasteFacetEntity>,
            feedback: List<TitleFeedbackEntity>,
            nowMs: Long
        ): CloudUserProfileDto {
            val fDtos = facets.take(200).map { CloudUserFacetDto.fromEntity(it) }
            val fbDtos = feedback.take(500).map { CloudTitleFeedbackDto.fromEntity(it) }
            val obj = JSONObject().apply {
                put("scopeKey", scopeKey)
                put("schemaVersion", 2)
                put("profileVersion", 1)
                put("modelVersion", "ondevice-seed-v2")
                put("updatedAtMs", nowMs)
                put("lastCloudSynthesisAtMs", 0L)
                put("totalSignalsProcessed", 0)
                put("summaryNarrative", "")
                put("facets", JSONArray().apply { fDtos.forEach { put(it.toJson()) } })
                put("explicitTitleFeedback", JSONArray().apply { fbDtos.forEach { put(it.toJson()) } })
            }
            return CloudUserProfileDto(
                scopeKey = scopeKey,
                schemaVersion = 2,
                profileVersion = 1,
                modelVersion = "ondevice-seed-v2",
                updatedAtMs = nowMs,
                lastCloudSynthesisAtMs = 0L,
                totalSignalsProcessed = 0,
                summaryNarrative = "",
                facets = fDtos,
                explicitTitleFeedback = fbDtos,
                rawJson = obj.toString()
            )
        }
    }
}

data class MediaContentProfileDto(
    val mediaKey: String,
    val title: String,
    val kind: String,
    val metadataVersion: String,
    val profileVersion: Int,
    val modelVersion: String,
    val enrichedBy: String,
    val genres: List<String>,
    val subgenres: List<String>,
    val narrativeThemes: List<String>,
    val emotionalTone: List<String>,
    val storyStructure: List<String>,
    val characterDynamics: List<String>,
    val settings: List<String>,
    val pacing: String,
    val visualStyle: String,
    val audienceClass: String,
    val regionalContext: String,
    val languageCode: String,
    val franchiseStem: String,
    val confidence: Double,
    val metadataQuality: Double,
    val updatedAtMs: Long,
    val rawJson: String
) {
    companion object {
        private fun optStringList(obj: JSONObject, key: String): List<String> {
            val arr = obj.optJSONArray(key) ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
        }

        fun fromJson(obj: JSONObject): MediaContentProfileDto? {
            val key = obj.optString("mediaKey", "").trim()
            if (key.isEmpty()) return null
            return MediaContentProfileDto(
                mediaKey = key,
                title = obj.optString("title", ""),
                kind = obj.optString("kind", "movie"),
                metadataVersion = obj.optString("metadataVersion", ""),
                profileVersion = obj.optInt("profileVersion", 2),
                modelVersion = obj.optString("modelVersion", "deterministic-v2"),
                enrichedBy = obj.optString("enrichedBy", "deterministic"),
                genres = optStringList(obj, "genres"),
                subgenres = optStringList(obj, "subgenres"),
                narrativeThemes = optStringList(obj, "narrativeThemes"),
                emotionalTone = optStringList(obj, "emotionalTone"),
                storyStructure = optStringList(obj, "storyStructure"),
                characterDynamics = optStringList(obj, "characterDynamics"),
                settings = optStringList(obj, "settings"),
                pacing = obj.optString("pacing", "UNKNOWN"),
                visualStyle = obj.optString("visualStyle", "UNKNOWN"),
                audienceClass = obj.optString("audienceClass", "UNKNOWN"),
                regionalContext = obj.optString("regionalContext", ""),
                languageCode = obj.optString("languageCode", ""),
                franchiseStem = obj.optString("franchiseStem", ""),
                confidence = obj.optDouble("confidence", 0.5),
                metadataQuality = obj.optDouble("metadataQuality", 0.35),
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
                rawJson = obj.toString()
            )
        }
    }
}

data class RankedRecommendationDto(
    val mediaKey: String,
    val score: Double,
    val deterministicScore: Double,
    val decision1FitScore: Double?,
    val decision1MismatchProb: Double?,
    val semanticBoost: Double,
    val confidence: Double,
    val internalReason: String,
    val matchedDimensions: List<String>
) {
    companion object {
        fun fromJson(obj: JSONObject): RankedRecommendationDto? {
            val mediaKey = obj.optString("mediaKey", "").trim()
            if (mediaKey.isEmpty()) return null
            val dimsArr = obj.optJSONArray("matchedDimensions")
            val dims = buildList {
                if (dimsArr != null) {
                    for (i in 0 until dimsArr.length()) {
                        dimsArr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
            }
            return RankedRecommendationDto(
                mediaKey = mediaKey,
                score = obj.optDouble("score", 0.0),
                deterministicScore = obj.optDouble("deterministicScore", 0.0),
                decision1FitScore = if (obj.has("decision1FitScore") && !obj.isNull("decision1FitScore")) {
                    obj.optDouble("decision1FitScore")
                } else null,
                decision1MismatchProb = if (obj.has("decision1MismatchProb") && !obj.isNull("decision1MismatchProb")) {
                    obj.optDouble("decision1MismatchProb")
                } else null,
                semanticBoost = obj.optDouble("semanticBoost", 0.0),
                confidence = obj.optDouble("confidence", 0.5),
                internalReason = obj.optString("internalReason", ""),
                matchedDimensions = dims
            )
        }
    }
}

data class BecauseYouWatchedGroupDto(
    val anchorMediaKey: String,
    val anchorTitle: String,
    val items: List<RankedRecommendationDto>
) {
    companion object {
        fun fromJson(obj: JSONObject): BecauseYouWatchedGroupDto? {
            val anchor = obj.optString("anchorMediaKey", "").trim()
            if (anchor.isEmpty()) return null
            val arr = obj.optJSONArray("items")
            val items = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { RankedRecommendationDto.fromJson(it) }?.let(::add)
                    }
                }
            }
            return BecauseYouWatchedGroupDto(
                anchorMediaKey = anchor,
                anchorTitle = obj.optString("anchorTitle", ""),
                items = items
            )
        }
    }
}

data class RecommendationV2ResponseDto(
    val rankingVersion: String,
    val profileVersion: Int,
    val usedCloudModel: Boolean,
    val usedDecision1: Boolean,
    val degradedToDeterministic: Boolean,
    val pickedForYou: List<RankedRecommendationDto>,
    val becauseYouWatchedGroups: List<BecauseYouWatchedGroupDto>,
    val surpriseMe: RankedRecommendationDto?,
    val recentlyAdded: List<RankedRecommendationDto>,
    val enrichedProfiles: List<MediaContentProfileDto>,
    val rawJson: String
) {
    companion object {
        private fun parseList(arr: JSONArray?): List<RankedRecommendationDto> = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { RankedRecommendationDto.fromJson(it) }?.let(::add)
                }
            }
        }

        fun fromJson(obj: JSONObject): RecommendationV2ResponseDto {
            val bywArr = obj.optJSONArray("becauseYouWatchedGroups")
            val byw = buildList {
                if (bywArr != null) {
                    for (i in 0 until bywArr.length()) {
                        bywArr.optJSONObject(i)?.let { BecauseYouWatchedGroupDto.fromJson(it) }?.let(::add)
                    }
                }
            }
            val profArr = obj.optJSONArray("enrichedProfiles")
            val profs = buildList {
                if (profArr != null) {
                    for (i in 0 until profArr.length()) {
                        profArr.optJSONObject(i)?.let { MediaContentProfileDto.fromJson(it) }?.let(::add)
                    }
                }
            }
            return RecommendationV2ResponseDto(
                rankingVersion = obj.optString("rankingVersion", "ei-rec-2.0"),
                profileVersion = obj.optInt("profileVersion", 1),
                usedCloudModel = obj.optBoolean("usedCloudModel", false),
                usedDecision1 = obj.optBoolean("usedDecision1", false),
                degradedToDeterministic = obj.optBoolean("degradedToDeterministic", false),
                pickedForYou = parseList(obj.optJSONArray("pickedForYou")),
                becauseYouWatchedGroups = byw,
                surpriseMe = obj.optJSONObject("surpriseMe")?.let { RankedRecommendationDto.fromJson(it) },
                recentlyAdded = parseList(obj.optJSONArray("recentlyAdded")),
                enrichedProfiles = profs,
                rawJson = obj.toString()
            )
        }
    }
}

data class SyncEntityEnvelopeDto(
    val entityType: String,
    val entityId: String,
    val updatedAtMs: Long,
    val deleted: Boolean = false,
    val payload: JSONObject = JSONObject()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("entityType", entityType)
        put("entityId", entityId)
        put("updatedAtMs", updatedAtMs.coerceAtLeast(0L))
        put("deleted", deleted)
        put("payload", payload)
    }

    companion object {
        fun fromJson(obj: JSONObject): SyncEntityEnvelopeDto? {
            val type = obj.optString("entityType", "").trim()
            val id = obj.optString("entityId", "").trim()
            if (type.isEmpty() || id.isEmpty()) return null
            return SyncEntityEnvelopeDto(
                entityType = type,
                entityId = id,
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
                deleted = obj.optBoolean("deleted", false),
                payload = obj.optJSONObject("payload") ?: JSONObject()
            )
        }
    }
}

data class SignalBatchPushResultDto(
    val scopeKey: String,
    val acceptedCount: Int,
    val deduplicatedCount: Int,
    val profileVersion: Int,
    val synthesizedWithCloudModel: Boolean,
    val profile: CloudUserProfileDto?
)

data class AccountSyncPullResultDto(
    val scopeKey: String,
    val serverCursorMs: Long,
    val nextCursorToken: String? = null,
    val profileVersion: Int,
    val profile: CloudUserProfileDto?,
    val items: List<SyncEntityEnvelopeDto>,
    val hasMore: Boolean
)

data class AccountSyncPushResultDto(
    val scopeKey: String,
    val serverCursorMs: Long,
    val appliedItems: Int,
    val acceptedSignals: Int,
    val profileVersion: Int,
    val profile: CloudUserProfileDto?
)

data class AssistantEiContextDto(
    val permitted: Boolean,
    val scopeKey: String,
    val summaryBlock: String,
    val interests: List<String>,
    val tonalAndNarrativeCues: List<String>,
    val explicitLikes: List<String>,
    val explicitDislikes: List<String>,
    val profileVersion: Int
)

fun MovieTitleSummary.toCatalogueInputJson(details: MediaDetails? = null): JSONObject {
    val src = details?.summary ?: this
    return JSONObject().apply {
        put("mediaKey", src.stableMediaKey.take(160))
        put("providerId", src.providerId.take(64))
        put("titleId", src.id.take(128))
        if (!src.canonicalId.isNullOrBlank()) put("canonicalId", src.canonicalId.take(160))
        put("kind", src.kind.wireValue.take(32))
        put("title", src.title.ifBlank { "Untitled" }.take(240))
        val synopsisText = details?.fullDescription?.takeIf { it.isNotBlank() } ?: src.summary.orEmpty()
        put("synopsis", synopsisText.take(4000))
        put("genres", JSONArray(src.genres.take(24)))
        if (details != null) {
            put("cast", JSONArray(details.cast.map { it.name }.filter { it.isNotBlank() }.take(24)))
            if (!details.directorOrCreator.isNullOrBlank()) put("director", details.directorOrCreator.take(160))
        }
        if (!src.country.isNullOrBlank()) put("country", src.country.take(96))
        if (!src.language.isNullOrBlank()) put("language", src.language.take(64))
        val relDate = src.releaseDate?.takeIf { it.isNotBlank() } ?: src.releaseYear?.toString().orEmpty()
        if (relDate.isNotBlank()) put("releaseDate", relDate.take(32))
        if (src.rating != null) put("imdbRating", src.rating.coerceIn(0.0, 10.0))
        if (src.durationMinutes != null) put("runtimeMinutes", src.durationMinutes.coerceIn(0, 2000))
        put("addedAtMs", (src.addedAtMs ?: 0L).coerceAtLeast(0L))
    }
}
