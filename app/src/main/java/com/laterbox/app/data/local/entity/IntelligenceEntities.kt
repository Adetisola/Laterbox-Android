package com.laterbox.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class TasteFacetType {
    EXPLICIT_LIKE,
    EXPLICIT_DISLIKE,
    ENDURING_INTEREST,
    ACTIVE_GOAL,
    SHORT_TERM_INTENT
}

enum class IntelligenceSurfaceScope {
    ALL,
    MOVIES,
    LIBRARY
}

enum class TitleReaction {
    LIKE,
    DISLIKE
}

enum class SuggestionDismissalType {
    PICK_BACK_UP,
    COLLECTION_SUGGESTION
}

@Entity(
    tableName = "user_taste_facets",
    indices = [
        Index(value = ["surface_scope"]),
        Index(value = ["facet_type"]),
        Index(value = ["last_reinforced_at_ms"]),
        Index(value = ["expires_at_ms"]),
        Index(value = ["is_suppressed_by_user"])
    ]
)
data class UserTasteFacetEntity(
    @PrimaryKey
    @ColumnInfo(name = "facet_key")
    val facetKey: String,
    @ColumnInfo(name = "facet_type")
    val facetType: String,
    @ColumnInfo(name = "surface_scope")
    val surfaceScope: String,
    @ColumnInfo(name = "display_label")
    val displayLabel: String,
    @ColumnInfo(name = "score")
    val score: Double,
    @ColumnInfo(name = "confidence")
    val confidence: Double,
    @ColumnInfo(name = "provenance")
    val provenance: String,
    @ColumnInfo(name = "evidence_summary")
    val evidenceSummary: String,
    @ColumnInfo(name = "include_in_assistant_context", defaultValue = "0")
    val includeInAssistantContext: Boolean = false,
    @ColumnInfo(name = "is_suppressed_by_user", defaultValue = "0")
    val isSuppressedByUser: Boolean = false,
    @ColumnInfo(name = "first_observed_at_ms")
    val firstObservedAtMs: Long,
    @ColumnInfo(name = "last_reinforced_at_ms")
    val lastReinforcedAtMs: Long,
    @ColumnInfo(name = "expires_at_ms")
    val expiresAtMs: Long? = null,
    @ColumnInfo(name = "has_behavioral_evidence", defaultValue = "1")
    val hasBehavioralEvidence: Boolean = true,
    @ColumnInfo(name = "independent_evidence_count", defaultValue = "1")
    val independentEvidenceCount: Int = 1,
    @ColumnInfo(name = "supporting_signal_types_csv", defaultValue = "")
    val supportingSignalTypesCsv: String = ""
)

@Entity(
    tableName = "intelligence_signals",
    indices = [
        Index(value = ["event_id"], unique = true),
        Index(value = ["created_at_ms"]),
        Index(value = ["signal_type"]),
        Index(value = ["surface_scope"]),
        Index(value = ["is_media_cue"]),
        Index(value = ["sync_state", "created_at_ms"]),
        Index(value = ["account_scope"])
    ]
)
data class IntelligenceSignalEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "event_id", defaultValue = "")
    val eventId: String = java.util.UUID.randomUUID().toString(),
    @ColumnInfo(name = "account_scope", defaultValue = "guest")
    val accountScope: String = "guest",
    @ColumnInfo(name = "signal_type")
    val signalType: String,
    @ColumnInfo(name = "surface_scope")
    val surfaceScope: String,
    @ColumnInfo(name = "target_key")
    val targetKey: String,
    @ColumnInfo(name = "topics_csv")
    val topicsCsv: String,
    @ColumnInfo(name = "is_media_cue", defaultValue = "0")
    val isMediaCue: Boolean = false,
    @ColumnInfo(name = "strength", defaultValue = "1.0")
    val strength: Double = 1.0,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long,
    @ColumnInfo(name = "sync_state", defaultValue = "PENDING")
    val syncState: String = "PENDING",
    @ColumnInfo(name = "sync_attempts", defaultValue = "0")
    val syncAttempts: Int = 0,
    @ColumnInfo(name = "last_sync_error")
    val lastSyncError: String? = null,
    @ColumnInfo(name = "synced_at_ms", defaultValue = "0")
    val syncedAtMs: Long = 0L,
    @ColumnInfo(name = "source_surface", defaultValue = "")
    val sourceSurface: String = "",
    @ColumnInfo(name = "metadata_json", defaultValue = "{}")
    val metadataJson: String = "{}"
)

@Entity(
    tableName = "title_feedback",
    indices = [
        Index(value = ["canonical_id"]),
        Index(value = ["composite_id"]),
        Index(value = ["reaction"]),
        Index(value = ["updated_at_ms"])
    ]
)
data class TitleFeedbackEntity(
    @PrimaryKey
    @ColumnInfo(name = "media_key")
    val mediaKey: String,
    @ColumnInfo(name = "composite_id")
    val compositeId: String,
    @ColumnInfo(name = "provider_id")
    val providerId: String,
    @ColumnInfo(name = "title_id")
    val titleId: String,
    @ColumnInfo(name = "canonical_id")
    val canonicalId: String? = null,
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "reaction")
    val reaction: String,
    @ColumnInfo(name = "genres_csv", defaultValue = "")
    val genresCsv: String = "",
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long
)

@Entity(
    tableName = "suggestion_dismissals",
    indices = [
        Index(value = ["suggestion_type"]),
        Index(value = ["link_id"]),
        Index(value = ["link_identity_hash"]),
        Index(value = ["suppress_until_ms"])
    ]
)
data class SuggestionDismissalEntity(
    @PrimaryKey
    @ColumnInfo(name = "dismissal_key")
    val dismissalKey: String,
    @ColumnInfo(name = "suggestion_type")
    val suggestionType: String,
    @ColumnInfo(name = "link_id")
    val linkId: Long,
    @ColumnInfo(name = "link_identity_hash")
    val linkIdentityHash: String,
    @ColumnInfo(name = "dismissed_at_ms")
    val dismissedAtMs: Long,
    @ColumnInfo(name = "suppress_until_ms")
    val suppressUntilMs: Long? = null
)

@Entity(
    tableName = "ei_cloud_user_profiles"
)
data class CloudUserProfileCacheEntity(
    @PrimaryKey
    @ColumnInfo(name = "account_scope")
    val accountScope: String,
    @ColumnInfo(name = "profile_version")
    val profileVersion: Int,
    @ColumnInfo(name = "model_version")
    val modelVersion: String,
    @ColumnInfo(name = "summary_narrative")
    val summaryNarrative: String,
    @ColumnInfo(name = "profile_json")
    val profileJson: String,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long,
    @ColumnInfo(name = "last_synced_at_ms")
    val lastSyncedAtMs: Long
)

@Entity(
    tableName = "ei_media_content_profiles",
    indices = [
        Index(value = ["metadata_version"]),
        Index(value = ["updated_at_ms"])
    ]
)
data class MediaContentProfileEntity(
    @PrimaryKey
    @ColumnInfo(name = "media_key")
    val mediaKey: String,
    @ColumnInfo(name = "metadata_version")
    val metadataVersion: String,
    @ColumnInfo(name = "profile_version")
    val profileVersion: Int,
    @ColumnInfo(name = "model_version")
    val modelVersion: String,
    @ColumnInfo(name = "profile_json")
    val profileJson: String,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long
)

@Entity(
    tableName = "ei_cached_recommendations",
    indices = [
        Index(value = ["account_scope"]),
        Index(value = ["generated_at_ms"])
    ]
)
data class CachedRecommendationEntity(
    @PrimaryKey
    @ColumnInfo(name = "cache_key")
    val cacheKey: String,
    @ColumnInfo(name = "account_scope")
    val accountScope: String,
    @ColumnInfo(name = "surface_key")
    val surfaceKey: String,
    @ColumnInfo(name = "profile_version")
    val profileVersion: Int,
    @ColumnInfo(name = "payload_json")
    val payloadJson: String,
    @ColumnInfo(name = "generated_at_ms")
    val generatedAtMs: Long
)

@Entity(
    tableName = "ei_sync_checkpoints"
)
data class SyncCheckpointEntity(
    @PrimaryKey
    @ColumnInfo(name = "account_scope")
    val accountScope: String,
    @ColumnInfo(name = "last_cursor_ms")
    val lastCursorMs: Long = 0L,
    @ColumnInfo(name = "last_sync_attempt_ms")
    val lastSyncAttemptMs: Long = 0L,
    @ColumnInfo(name = "last_sync_success_ms")
    val lastSyncSuccessMs: Long = 0L,
    @ColumnInfo(name = "pending_tombstones_json")
    val pendingTombstonesJson: String = "[]"
)

@Entity(
    tableName = "ei_sync_tombstones",
    primaryKeys = ["entity_type", "entity_id"],
    indices = [
        Index(value = ["deleted_at_ms"])
    ]
)
data class SyncTombstoneEntity(
    @ColumnInfo(name = "entity_type")
    val entityType: String,
    @ColumnInfo(name = "entity_id")
    val entityId: String,
    @ColumnInfo(name = "deleted_at_ms")
    val deletedAtMs: Long,
    @ColumnInfo(name = "payload_json")
    val payloadJson: String = "{}"
)

@Entity(
    tableName = "ei_homepage_composition_snapshots",
    indices = [
        Index(value = ["generated_at_ms"])
    ]
)
data class HomepageCompositionSnapshotEntity(
    @PrimaryKey
    @ColumnInfo(name = "account_scope")
    val accountScope: String,
    @ColumnInfo(name = "schema_version")
    val schemaVersion: Int,
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "personalization_enabled")
    val personalizationEnabled: Boolean,
    @ColumnInfo(name = "generated_at_ms")
    val generatedAtMs: Long,
    @ColumnInfo(name = "payload_json")
    val payloadJson: String
)
