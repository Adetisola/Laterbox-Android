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

// -----------------------------------------------------------------------------
// Experience Intelligence 3.0 (/ei/v3/*) DTOs & Resilient Parsers
// -----------------------------------------------------------------------------

const val EI_V3_SCHEMA_VERSION = 3

data class EiV3EventPayload(
    val eventId: String,
    val schemaVersion: Int = EI_V3_SCHEMA_VERSION,
    val signalType: String,
    val surfaceScope: String,
    val sourceSurface: String,
    val entryPoint: String = "",
    val sessionId: String = "",
    val sequenceNumber: Long? = null,
    val targetKey: String = "",
    val searchQuery: String? = null,
    val searchPosition: Int? = null,
    val searchFilters: Map<String, Any?> = emptyMap(),
    val recommendationId: String? = null,
    val strategy: String? = null,
    val railId: String? = null,
    val topics: List<String> = emptyList(),
    val isMediaCue: Boolean = false,
    val strength: Double = 1.0,
    val actualWatchDurationMs: Long? = null,
    val positionMs: Long? = null,
    val durationMs: Long? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val createdAtMs: Long,
    val deviceId: String = "",
    val metadata: Map<String, Any?> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("eventId", eventId)
        put("schemaVersion", schemaVersion)
        put("signalType", signalType)
        put("surfaceScope", when (surfaceScope.uppercase()) {
            "ALL", "MOVIES", "LIBRARY", "HOME", "SEARCH", "PLAYER", "DOWNLOADS" -> surfaceScope.uppercase()
            else -> "MOVIES"
        })
        put("sourceSurface", sourceSurface.take(64))
        put("entryPoint", entryPoint.take(64))
        put("sessionId", sessionId.take(128))
        sequenceNumber?.takeIf { it >= 0L }?.let { put("sequenceNumber", it) }
        put("targetKey", targetKey.take(256))
        searchQuery?.takeIf { it.isNotBlank() }?.let { put("searchQuery", it.take(512)) }
        searchPosition?.takeIf { it >= 0 }?.let { put("searchPosition", it.coerceAtMost(500)) }
        if (searchFilters.isNotEmpty()) {
            put("searchFilters", JSONObject().apply {
                for ((k, v) in searchFilters) {
                    if (k.isNotBlank() && v != null) put(k, v)
                }
            })
        }
        recommendationId?.takeIf { it.isNotBlank() }?.let { put("recommendationId", it.take(128)) }
        strategy?.takeIf { it.isNotBlank() }?.let { put("strategy", it.take(64)) }
        railId?.takeIf { it.isNotBlank() }?.let { put("railId", it.take(64)) }
        put("topics", JSONArray(topics.take(32)))
        put("isMediaCue", isMediaCue)
        put("strength", strength.coerceIn(0.0, 10.0))
        actualWatchDurationMs?.takeIf { it >= 0L }?.let { put("actualWatchDurationMs", it.coerceAtMost(86_400_000L)) }
        positionMs?.takeIf { it >= 0L }?.let { put("positionMs", it.coerceAtMost(86_400_000L)) }
        durationMs?.takeIf { it >= 0L }?.let { put("durationMs", it.coerceAtMost(86_400_000L)) }
        seasonNumber?.takeIf { it >= 0 }?.let { put("seasonNumber", it.coerceAtMost(200)) }
        episodeNumber?.takeIf { it >= 0 }?.let { put("episodeNumber", it.coerceAtMost(5000)) }
        put("createdAtMs", createdAtMs.coerceAtLeast(0L))
        put("deviceId", deviceId.take(128))
        put("metadata", JSONObject().apply {
            for ((k, v) in metadata) {
                if (k.isNotBlank() && v != null) put(k, v)
            }
        })
    }

    companion object {
        fun fromEntity(
            entity: IntelligenceSignalEntity,
            deviceId: String,
            includeSearchQueries: Boolean = true
        ): EiV3EventPayload {
            val safeEventId = entity.eventId.takeIf { it.length >= 4 }
                ?: "legacy-${entity.id}-${entity.createdAtMs}"
            val safeScope = when (entity.surfaceScope.uppercase()) {
                "ALL", "MOVIES", "LIBRARY", "HOME", "SEARCH", "PLAYER", "DOWNLOADS" -> entity.surfaceScope.uppercase()
                else -> "MOVIES"
            }
            val topics = entity.topicsCsv.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(32)
            val metaObj = if (entity.metadataJson.isNotBlank() && entity.metadataJson != "{}") {
                runCatching { JSONObject(entity.metadataJson) }.getOrNull()
            } else null

            val metaMap = linkedMapOf<String, Any?>()
            if (metaObj != null) {
                val keys = metaObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (!includeSearchQueries && (k == "searchQuery" || k == "previousQuery")) continue
                    metaMap[k] = metaObj.opt(k)
                }
            }
            if (entity.strength < 0.0) {
                metaMap["signedStrength"] = entity.strength
            }

            fun optNonBlank(key: String): String? =
                metaObj?.takeIf { it.has(key) && !it.isNull(key) }
                    ?.optString(key, "")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }

            fun optLongNullable(key: String): Long? =
                metaObj?.takeIf { it.has(key) && !it.isNull(key) }
                    ?.optLong(key, -1L)
                    ?.takeIf { it >= 0L }

            val filterMap = linkedMapOf<String, Any?>()
            metaObj?.optJSONObject("searchFilters")?.let { fObj ->
                val fKeys = fObj.keys()
                while (fKeys.hasNext()) {
                    val fk = fKeys.next()
                    val fv = fObj.opt(fk)
                    if (fk.isNotBlank() && fv != null && fv != JSONObject.NULL) {
                        filterMap[fk] = fv
                    }
                }
            }

            return EiV3EventPayload(
                eventId = safeEventId,
                schemaVersion = EI_V3_SCHEMA_VERSION,
                signalType = entity.signalType,
                surfaceScope = safeScope,
                sourceSurface = entity.sourceSurface.ifBlank { safeScope.lowercase() },
                entryPoint = optNonBlank("entryPoint").orEmpty(),
                sessionId = optNonBlank("sessionId").orEmpty(),
                sequenceNumber = optLongNullable("sequenceNumber"),
                targetKey = entity.targetKey,
                searchQuery = if (includeSearchQueries) optNonBlank("searchQuery") else null,
                searchPosition = optLongNullable("searchPosition")?.toInt(),
                searchFilters = filterMap,
                recommendationId = optNonBlank("recommendationId"),
                strategy = optNonBlank("strategy"),
                railId = optNonBlank("railId") ?: optNonBlank("rail"),
                topics = topics,
                isMediaCue = entity.isMediaCue,
                strength = abs(entity.strength).coerceIn(0.0, 10.0),
                actualWatchDurationMs = optLongNullable("actualWatchDurationMs"),
                positionMs = optLongNullable("posMs") ?: optLongNullable("positionMs"),
                durationMs = optLongNullable("durMs") ?: optLongNullable("durationMs"),
                seasonNumber = optLongNullable("seasonNumber")?.toInt(),
                episodeNumber = optLongNullable("episodeNumber")?.toInt(),
                createdAtMs = entity.createdAtMs,
                deviceId = deviceId,
                metadata = metaMap
            )
        }
    }
}

data class RejectedEventV3Dto(
    val eventId: String,
    val reason: String
)

data class IngestBatchResultV3Dto(
    val schemaVersion: Int = EI_V3_SCHEMA_VERSION,
    val scopeKey: String = "",
    val consentActive: Boolean = true,
    val acceptedIds: List<String> = emptyList(),
    val deduplicatedIds: List<String> = emptyList(),
    val rejectedEvents: List<RejectedEventV3Dto> = emptyList(),
    val acceptedCount: Int = 0,
    val deduplicatedCount: Int = 0,
    val rejectedCount: Int = 0,
    val profileDirty: Boolean = false,
    val snapshotDirty: Boolean = false,
    val dirtySignalCount: Int = 0,
    val refreshRecommended: Boolean = false
) {
    companion object {
        fun fromJson(obj: JSONObject): IngestBatchResultV3Dto {
            fun strList(key: String): List<String> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
            }
            val rejected = buildList {
                val rArr = obj.optJSONArray("rejectedEvents")
                if (rArr != null) {
                    for (i in 0 until rArr.length()) {
                        val ro = rArr.optJSONObject(i) ?: continue
                        val eid = ro.optString("eventId", "").trim()
                        if (eid.isNotEmpty()) {
                            add(RejectedEventV3Dto(eid, ro.optString("reason", "rejected")))
                        }
                    }
                }
            }
            return IngestBatchResultV3Dto(
                schemaVersion = obj.optInt("schemaVersion", EI_V3_SCHEMA_VERSION),
                scopeKey = obj.optString("scopeKey", ""),
                consentActive = obj.optBoolean("consentActive", true),
                acceptedIds = strList("acceptedIds"),
                deduplicatedIds = strList("deduplicatedIds"),
                rejectedEvents = rejected,
                acceptedCount = obj.optInt("acceptedCount", 0),
                deduplicatedCount = obj.optInt("deduplicatedCount", 0),
                rejectedCount = obj.optInt("rejectedCount", rejected.size),
                profileDirty = obj.optBoolean("profileDirty", false),
                snapshotDirty = obj.optBoolean("snapshotDirty", false),
                dirtySignalCount = obj.optInt("dirtySignalCount", 0),
                refreshRecommended = obj.optBoolean("refreshRecommended", false)
            )
        }
    }
}

data class UserUnderstandingProfileV3Dto(
    val schemaVersion: Int = EI_V3_SCHEMA_VERSION,
    val scopeKey: String = "",
    val profileVersion: Int = 1,
    val modelVersion: String = "deterministic-v3",
    val synthesizedByModel: String = "",
    val fallbackUsed: Boolean = false,
    val consentActive: Boolean = true,
    val summaryNarrative: String = "",
    val explorationAppetite: Double = 0.5,
    val confidence: Double = 0.35,
    val longTermInterests: Map<String, Double> = emptyMap(),
    val recentInterests: Map<String, Double> = emptyMap(),
    val explicitPreferences: Map<String, Double> = emptyMap(),
    val negativePreferences: Map<String, Double> = emptyMap(),
    val dirty: Boolean = false,
    val totalSignalsProcessed: Int = 0,
    val lastSynthesizedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val rawJson: String = "{}"
) {
    companion object {
        private fun parseDoubleMap(obj: JSONObject?): Map<String, Double> {
            if (obj == null) return emptyMap()
            val out = linkedMapOf<String, Double>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optDouble(k, Double.NaN)
                if (k.isNotBlank() && !v.isNaN()) out[k] = v
            }
            return out
        }

        fun fromJson(obj: JSONObject): UserUnderstandingProfileV3Dto =
            UserUnderstandingProfileV3Dto(
                schemaVersion = obj.optInt("schemaVersion", EI_V3_SCHEMA_VERSION),
                scopeKey = obj.optString("scopeKey", ""),
                profileVersion = obj.optInt("profileVersion", 1),
                modelVersion = obj.optString("modelVersion", "deterministic-v3"),
                synthesizedByModel = obj.optString("synthesizedByModel", ""),
                fallbackUsed = obj.optBoolean("fallbackUsed", false),
                consentActive = obj.optBoolean("consentActive", true),
                summaryNarrative = obj.optString("summaryNarrative", ""),
                explorationAppetite = obj.optDouble("explorationAppetite", 0.5).coerceIn(0.0, 1.0),
                confidence = obj.optDouble("confidence", 0.35).coerceIn(0.0, 1.0),
                longTermInterests = parseDoubleMap(obj.optJSONObject("longTermInterests")),
                recentInterests = parseDoubleMap(obj.optJSONObject("recentInterests")),
                explicitPreferences = parseDoubleMap(obj.optJSONObject("explicitPreferences")),
                negativePreferences = parseDoubleMap(obj.optJSONObject("negativePreferences")),
                dirty = obj.optBoolean("dirty", false),
                totalSignalsProcessed = obj.optInt("totalSignalsProcessed", 0),
                lastSynthesizedAtMs = obj.optLong("lastSynthesizedAtMs", 0L),
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
                rawJson = obj.toString()
            )
    }
}

data class UnderstandingResponseV3Dto(
    val schemaVersion: Int = EI_V3_SCHEMA_VERSION,
    val scopeKey: String = "",
    val consentActive: Boolean = true,
    val exists: Boolean = false,
    val synthesizedWithCloudModel: Boolean = false,
    val refreshStatus: String = "OK",
    val profile: UserUnderstandingProfileV3Dto? = null
) {
    companion object {
        fun fromJson(obj: JSONObject): UnderstandingResponseV3Dto = UnderstandingResponseV3Dto(
            schemaVersion = obj.optInt("schemaVersion", EI_V3_SCHEMA_VERSION),
            scopeKey = obj.optString("scopeKey", ""),
            consentActive = obj.optBoolean("consentActive", true),
            exists = obj.optBoolean("exists", false),
            synthesizedWithCloudModel = obj.optBoolean("synthesizedWithCloudModel", false),
            refreshStatus = obj.optString("refreshStatus", "OK"),
            profile = obj.optJSONObject("profile")?.let { UserUnderstandingProfileV3Dto.fromJson(it) }
        )
    }
}

data class HomepageRailItemV3Dto(
    val mediaKey: String,
    val canonicalId: String = "",
    val titleId: String = "",
    val providerId: String = "",
    val providerItemId: String = "",
    val detailPath: String = "",
    val kind: String = "movie",
    val title: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val posterWidth: Int? = null,
    val posterHeight: Int? = null,
    val backdropWidth: Int? = null,
    val backdropHeight: Int? = null,
    val releaseDate: String = "",
    val releaseYear: Int? = null,
    val runtimeMinutes: Int? = null,
    val overview: String = "",
    val genres: List<String> = emptyList(),
    val originalLanguageCode: String = "",
    val originalLanguageName: String = "",
    val productionCountries: List<String> = emptyList(),
    val cinemaIndustryClusters: List<String> = emptyList(),
    val imdbRating: Double? = null,
    val confidence: Double = 0.6,
    val recommendationId: String = "",
    val reason: String = "",
    val matchedThemes: List<String> = emptyList(),
    val matchedDimensions: List<String> = emptyList(),
    val available: Boolean = true,
    val streamStatus: String = "UNKNOWN"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("mediaKey", mediaKey)
        put("canonicalId", canonicalId)
        put("titleId", titleId)
        if (providerId.isNotBlank()) put("providerId", providerId)
        if (providerItemId.isNotBlank()) put("providerItemId", providerItemId)
        if (detailPath.isNotBlank()) put("detailPath", detailPath)
        put("kind", kind)
        put("title", title)
        put("posterUrl", posterUrl)
        if (backdropUrl.isNotBlank()) put("backdropUrl", backdropUrl)
        posterWidth?.let { put("posterWidth", it) }
        posterHeight?.let { put("posterHeight", it) }
        backdropWidth?.let { put("backdropWidth", it) }
        backdropHeight?.let { put("backdropHeight", it) }
        put("releaseDate", releaseDate)
        releaseYear?.let { put("releaseYear", it) }
        runtimeMinutes?.let { put("runtimeMinutes", it) }
        if (overview.isNotBlank()) put("overview", overview)
        put("genres", JSONArray(genres))
        if (originalLanguageCode.isNotBlank()) put("originalLanguageCode", originalLanguageCode)
        if (originalLanguageName.isNotBlank()) put("originalLanguageName", originalLanguageName)
        if (productionCountries.isNotEmpty()) put("productionCountries", JSONArray(productionCountries))
        if (cinemaIndustryClusters.isNotEmpty()) put("cinemaIndustryClusters", JSONArray(cinemaIndustryClusters))
        imdbRating?.let { put("imdbRating", it) }
        put("confidence", confidence)
        put("recommendationId", recommendationId)
        put("reason", reason)
        put("matchedThemes", JSONArray(matchedThemes))
        if (matchedDimensions.isNotEmpty()) put("matchedDimensions", JSONArray(matchedDimensions))
        put("available", available)
        put("streamStatus", streamStatus)
    }

    fun toSummary(defaultProviderId: String = "moviebox"): MovieTitleSummary {
        val parts = mediaKey.split(":", limit = 2)
        val provider = providerId.ifBlank {
            if (parts.size == 2 && parts[0].isNotBlank()) parts[0] else defaultProviderId
        }
        val resolvedTitleId = providerItemId.ifBlank {
            titleId.ifBlank { if (parts.size == 2) parts[1] else mediaKey }
        }
        val resolvedKind = com.laterbox.app.movies.domain.model.MediaKind.fromWire(kind)
        val parsedYear = releaseYear ?: releaseDate.take(4).toIntOrNull()
        return MovieTitleSummary(
            id = resolvedTitleId,
            providerId = provider,
            kind = resolvedKind,
            title = title.ifBlank { resolvedTitleId },
            releaseYear = parsedYear,
            rating = imdbRating,
            durationMinutes = runtimeMinutes,
            posterUrl = posterUrl.takeIf { it.isNotBlank() },
            backdropUrl = backdropUrl.takeIf { it.isNotBlank() },
            backdropWidth = backdropWidth,
            backdropHeight = backdropHeight,
            genres = genres,
            summary = overview.takeIf { it.isNotBlank() },
            language = originalLanguageName.ifBlank { originalLanguageCode }.takeIf { it.isNotBlank() },
            country = productionCountries.joinToString(", ").takeIf { it.isNotBlank() },
            detailPath = detailPath.takeIf { it.isNotBlank() },
            canonicalId = canonicalId.takeIf { it.isNotBlank() } ?: mediaKey,
            releaseDate = releaseDate.takeIf { it.isNotBlank() },
            isPlayableHint = available && !streamStatus.equals("UNAVAILABLE", ignoreCase = true)
        )
    }

    companion object {
        private fun parseStrArr(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
        }

        private fun optPositiveInt(obj: JSONObject, key: String): Int? =
            if (obj.has(key) && !obj.isNull(key)) obj.optInt(key, -1).takeIf { it > 0 } else null

        fun fromJson(obj: JSONObject): HomepageRailItemV3Dto? {
            val mk = obj.optString("mediaKey", "").trim()
            if (mk.isEmpty()) return null
            val ratingVal = if (obj.has("imdbRating") && !obj.isNull("imdbRating")) {
                obj.optDouble("imdbRating", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 }
            } else null
            val yearVal = if (obj.has("releaseYear") && !obj.isNull("releaseYear")) {
                obj.optInt("releaseYear", -1).takeIf { it > 1800 }
            } else null
            val runtimeVal = if (obj.has("runtimeMinutes") && !obj.isNull("runtimeMinutes")) {
                obj.optInt("runtimeMinutes", -1).takeIf { it > 0 }
            } else null
            return HomepageRailItemV3Dto(
                mediaKey = mk,
                canonicalId = obj.optString("canonicalId", ""),
                titleId = obj.optString("titleId", ""),
                providerId = obj.optString("providerId", ""),
                providerItemId = obj.optString("providerItemId", ""),
                detailPath = obj.optString("detailPath", ""),
                kind = obj.optString("kind", "movie"),
                title = obj.optString("title", ""),
                posterUrl = obj.optString("posterUrl", ""),
                backdropUrl = obj.optString("backdropUrl", ""),
                posterWidth = optPositiveInt(obj, "posterWidth"),
                posterHeight = optPositiveInt(obj, "posterHeight"),
                backdropWidth = optPositiveInt(obj, "backdropWidth"),
                backdropHeight = optPositiveInt(obj, "backdropHeight"),
                releaseDate = obj.optString("releaseDate", ""),
                releaseYear = yearVal,
                runtimeMinutes = runtimeVal,
                overview = obj.optString("overview", ""),
                genres = parseStrArr(obj.optJSONArray("genres")),
                originalLanguageCode = obj.optString("originalLanguageCode", ""),
                originalLanguageName = obj.optString("originalLanguageName", ""),
                productionCountries = parseStrArr(obj.optJSONArray("productionCountries")),
                cinemaIndustryClusters = parseStrArr(obj.optJSONArray("cinemaIndustryClusters")),
                imdbRating = ratingVal,
                confidence = obj.optDouble("confidence", 0.6).coerceIn(0.0, 1.0),
                recommendationId = obj.optString("recommendationId", ""),
                reason = obj.optString("reason", ""),
                matchedThemes = parseStrArr(obj.optJSONArray("matchedThemes")),
                matchedDimensions = parseStrArr(obj.optJSONArray("matchedDimensions")),
                available = obj.optBoolean("available", true),
                streamStatus = obj.optString("streamStatus", "UNKNOWN")
            )
        }
    }
}

data class HomepageRailV3Dto(
    val id: String,
    val title: String,
    val strategy: String = "personalized_discovery",
    val priority: Int = 0,
    val maxItems: Int = 14,
    val recommendationId: String = "",
    val reasoning: String = "",
    val anchorMediaKey: String? = null,
    val items: List<HomepageRailItemV3Dto> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("strategy", strategy)
        put("priority", priority)
        put("maxItems", maxItems)
        put("recommendationId", recommendationId)
        put("reasoning", reasoning)
        anchorMediaKey?.takeIf { it.isNotBlank() }?.let { put("anchorMediaKey", it) }
        put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(obj: JSONObject): HomepageRailV3Dto? {
            val id = obj.optString("id", "").trim()
            val title = obj.optString("title", "").trim()
            if (id.isEmpty() || title.isEmpty()) return null
            val arr = obj.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { HomepageRailItemV3Dto.fromJson(it) }?.let(::add)
                }
            }
            return HomepageRailV3Dto(
                id = id,
                title = title,
                strategy = obj.optString("strategy", "personalized_discovery"),
                priority = obj.optInt("priority", 0),
                maxItems = obj.optInt("maxItems", 14).coerceIn(1, 50),
                recommendationId = obj.optString("recommendationId", ""),
                reasoning = obj.optString("reasoning", ""),
                anchorMediaKey = obj.optString("anchorMediaKey", "").trim().takeIf { it.isNotEmpty() },
                items = items
            )
        }
    }
}

data class HomepageCompositionV3Dto(
    val schemaVersion: Int = EI_V3_SCHEMA_VERSION,
    val version: Int = EI_V3_SCHEMA_VERSION,
    val snapshotId: String,
    val scopeKey: String = "",
    val generatedAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
    val staleUntilMs: Long = 0L,
    val profileVersion: Int = 0,
    val sessionContextVersion: String = "",
    val consentActive: Boolean = true,
    val personalized: Boolean = false,
    val refreshStatus: String = "FRESH",
    val usedCloudModel: Boolean = false,
    val usedDecision1: Boolean = false,
    val modelUsed: String = "",
    val fallbackUsed: Boolean = false,
    val catalogSource: String = "cloud_catalog",
    val rails: List<HomepageRailV3Dto> = emptyList(),
    val eiHeroPicks: List<HomepageRailItemV3Dto> = emptyList(),
    val surpriseMe: HomepageRailItemV3Dto? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("version", version)
        put("snapshotId", snapshotId)
        put("scopeKey", scopeKey)
        put("generatedAtMs", generatedAtMs)
        put("expiresAtMs", expiresAtMs)
        put("staleUntilMs", staleUntilMs)
        put("profileVersion", profileVersion)
        put("sessionContextVersion", sessionContextVersion)
        put("consentActive", consentActive)
        put("personalized", personalized)
        put("refreshStatus", refreshStatus)
        put("usedCloudModel", usedCloudModel)
        put("usedDecision1", usedDecision1)
        put("modelUsed", modelUsed)
        put("fallbackUsed", fallbackUsed)
        put("catalogSource", catalogSource)
        put("rails", JSONArray().apply { rails.forEach { put(it.toJson()) } })
        put("eiHeroPicks", JSONArray().apply { eiHeroPicks.forEach { put(it.toJson()) } })
        surpriseMe?.let { put("surpriseMe", it.toJson()) }
    }

    companion object {
        fun fromJson(obj: JSONObject): HomepageCompositionV3Dto? {
            val snapId = obj.optString("snapshotId", "").trim()
            if (snapId.isEmpty()) return null
            val railsArr = obj.optJSONArray("rails") ?: JSONArray()
            val rails = buildList {
                for (i in 0 until railsArr.length()) {
                    railsArr.optJSONObject(i)?.let { HomepageRailV3Dto.fromJson(it) }?.let(::add)
                }
            }
            val heroPicksArr = obj.optJSONArray("eiHeroPicks") ?: JSONArray()
            val heroPicks = buildList {
                for (i in 0 until heroPicksArr.length()) {
                    heroPicksArr.optJSONObject(i)?.let { HomepageRailItemV3Dto.fromJson(it) }?.let(::add)
                }
            }
            return HomepageCompositionV3Dto(
                schemaVersion = obj.optInt("schemaVersion", EI_V3_SCHEMA_VERSION),
                version = obj.optInt("version", EI_V3_SCHEMA_VERSION),
                snapshotId = snapId,
                scopeKey = obj.optString("scopeKey", ""),
                generatedAtMs = obj.optLong("generatedAtMs", 0L),
                expiresAtMs = obj.optLong("expiresAtMs", 0L),
                staleUntilMs = obj.optLong("staleUntilMs", 0L),
                profileVersion = obj.optInt("profileVersion", 0),
                sessionContextVersion = obj.optString("sessionContextVersion", ""),
                consentActive = obj.optBoolean("consentActive", true),
                personalized = obj.optBoolean("personalized", false),
                refreshStatus = obj.optString("refreshStatus", "FRESH"),
                usedCloudModel = obj.optBoolean("usedCloudModel", false),
                usedDecision1 = obj.optBoolean("usedDecision1", false),
                modelUsed = obj.optString("modelUsed", ""),
                fallbackUsed = obj.optBoolean("fallbackUsed", false),
                catalogSource = obj.optString("catalogSource", "cloud_catalog"),
                rails = rails,
                eiHeroPicks = heroPicks,
                surpriseMe = obj.optJSONObject("surpriseMe")?.let { HomepageRailItemV3Dto.fromJson(it) }
            )
        }
    }
}

data class ComposeResponseV3Dto(
    val schemaVersion: Int = EI_V3_SCHEMA_VERSION,
    val composition: HomepageCompositionV3Dto,
    val servedFromCache: Boolean = false,
    val refreshTriggered: Boolean = false,
    val leaseActive: Boolean = false
) {
    companion object {
        fun fromJson(obj: JSONObject): ComposeResponseV3Dto? {
            val comp = obj.optJSONObject("composition")?.let { HomepageCompositionV3Dto.fromJson(it) }
                ?: return null
            return ComposeResponseV3Dto(
                schemaVersion = obj.optInt("schemaVersion", EI_V3_SCHEMA_VERSION),
                composition = comp,
                servedFromCache = obj.optBoolean("servedFromCache", false),
                refreshTriggered = obj.optBoolean("refreshTriggered", false),
                leaseActive = obj.optBoolean("leaseActive", false)
            )
        }
    }
}

data class FeedbackEventV3Dto(
    val feedbackId: String = java.util.UUID.randomUUID().toString(),
    val recommendationId: String,
    val snapshotId: String = "",
    val railId: String = "",
    val strategy: String = "",
    val mediaKey: String,
    val action: String,
    val positionIndex: Int? = null,
    val visibleMs: Long? = null,
    val watchDurationMs: Long? = null,
    val completed: Boolean = false,
    val genres: List<String> = emptyList(),
    val themes: List<String> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("feedbackId", feedbackId)
        put("recommendationId", recommendationId.ifBlank { "rec_default" })
        put("snapshotId", snapshotId.take(128))
        put("railId", railId.take(64))
        put("strategy", strategy.take(64))
        put("mediaKey", mediaKey.take(160))
        put("action", action)
        positionIndex?.let { put("positionIndex", it.coerceIn(0, 200)) }
        visibleMs?.let { put("visibleMs", it.coerceIn(0L, 3_600_000L)) }
        watchDurationMs?.let { put("watchDurationMs", it.coerceIn(0L, 86_400_000L)) }
        put("completed", completed)
        put("genres", JSONArray(genres.take(12)))
        put("themes", JSONArray(themes.take(12)))
        put("createdAtMs", createdAtMs.coerceAtLeast(0L))
    }
}

data class FeedbackBatchResultV3Dto(
    val schemaVersion: Int = EI_V3_SCHEMA_VERSION,
    val scopeKey: String = "",
    val acceptedIds: List<String> = emptyList(),
    val deduplicatedIds: List<String> = emptyList(),
    val acceptedCount: Int = 0,
    val deduplicatedCount: Int = 0,
    val profileDirty: Boolean = false
) {
    companion object {
        fun fromJson(obj: JSONObject): FeedbackBatchResultV3Dto {
            fun strList(key: String): List<String> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
            }
            return FeedbackBatchResultV3Dto(
                schemaVersion = obj.optInt("schemaVersion", EI_V3_SCHEMA_VERSION),
                scopeKey = obj.optString("scopeKey", ""),
                acceptedIds = strList("acceptedIds"),
                deduplicatedIds = strList("deduplicatedIds"),
                acceptedCount = obj.optInt("acceptedCount", 0),
                deduplicatedCount = obj.optInt("deduplicatedCount", 0),
                profileDirty = obj.optBoolean("profileDirty", false)
            )
        }
    }
}

