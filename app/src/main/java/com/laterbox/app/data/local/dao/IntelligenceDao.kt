package com.laterbox.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.laterbox.app.data.local.entity.CachedRecommendationEntity
import com.laterbox.app.data.local.entity.CloudUserProfileCacheEntity
import com.laterbox.app.data.local.entity.IntelligenceSignalEntity
import com.laterbox.app.data.local.entity.MediaContentProfileEntity
import com.laterbox.app.data.local.entity.SuggestionDismissalEntity
import com.laterbox.app.data.local.entity.SyncCheckpointEntity
import com.laterbox.app.data.local.entity.TitleFeedbackEntity
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface IntelligenceDao {

    @Query("SELECT * FROM user_taste_facets ORDER BY score DESC, last_reinforced_at_ms DESC")
    fun observeAllFacets(): Flow<List<UserTasteFacetEntity>>

    @Query("SELECT * FROM user_taste_facets ORDER BY score DESC, last_reinforced_at_ms DESC")
    suspend fun getAllFacetsSnapshot(): List<UserTasteFacetEntity>

    @Query("SELECT * FROM user_taste_facets WHERE facet_key = :facetKey LIMIT 1")
    suspend fun getFacetByKey(facetKey: String): UserTasteFacetEntity?

    @Query(
        """
        SELECT * FROM user_taste_facets
        WHERE is_suppressed_by_user = 0
          AND (expires_at_ms IS NULL OR expires_at_ms > :nowMs)
          AND (surface_scope = :scope OR surface_scope = 'ALL')
        ORDER BY score DESC, last_reinforced_at_ms DESC
        """
    )
    suspend fun getActiveFacetsForScope(scope: String, nowMs: Long = System.currentTimeMillis()): List<UserTasteFacetEntity>

    @Query(
        """
        SELECT * FROM user_taste_facets
        WHERE is_suppressed_by_user = 0
          AND include_in_assistant_context = 1
          AND (expires_at_ms IS NULL OR expires_at_ms > :nowMs)
          AND (
              facet_type IN ('EXPLICIT_LIKE', 'EXPLICIT_DISLIKE')
              OR (has_behavioral_evidence = 1 AND score >= 0.30 AND confidence >= 0.40)
          )
        ORDER BY score DESC, confidence DESC, last_reinforced_at_ms DESC
        LIMIT :limit
        """
    )
    suspend fun getAssistantEligibleFacets(limit: Int = 8, nowMs: Long = System.currentTimeMillis()): List<UserTasteFacetEntity>

    @Query("SELECT COUNT(*) FROM user_taste_facets")
    suspend fun countFacets(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFacet(facet: UserTasteFacetEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFacets(facets: List<UserTasteFacetEntity>)

    @Query("UPDATE user_taste_facets SET is_suppressed_by_user = :suppressed WHERE facet_key = :facetKey")
    suspend fun setFacetSuppressed(facetKey: String, suppressed: Boolean)

    @Query("UPDATE user_taste_facets SET include_in_assistant_context = :include WHERE facet_key = :facetKey")
    suspend fun setFacetIncludeInAssistant(facetKey: String, include: Boolean)

    @Query("DELETE FROM user_taste_facets WHERE facet_key = :facetKey")
    suspend fun deleteFacetByKey(facetKey: String)

    @Query("DELETE FROM user_taste_facets WHERE facet_key IN (:facetKeys)")
    suspend fun deleteFacetsByKeys(facetKeys: List<String>)

    @Transaction
    suspend fun applyCloudReconciliationBatch(
        profile: CloudUserProfileCacheEntity,
        facetsToUpsert: List<UserTasteFacetEntity>,
        feedbackToUpsert: List<TitleFeedbackEntity>
    ) {
        upsertCloudUserProfile(profile)
        if (facetsToUpsert.isNotEmpty()) {
            upsertFacets(facetsToUpsert)
        }
        if (feedbackToUpsert.isNotEmpty()) {
            upsertAllTitleFeedback(feedbackToUpsert)
        }
    }

    @Transaction
    suspend fun applyMaintenanceBatch(
        facetsToUpsert: List<UserTasteFacetEntity>,
        facetKeysToDelete: List<String>,
        cutoffMs: Long,
        maxRows: Int
    ): Pair<Int, Int> {
        if (facetsToUpsert.isNotEmpty()) {
            upsertFacets(facetsToUpsert)
        }
        if (facetKeysToDelete.isNotEmpty()) {
            facetKeysToDelete.chunked(400).forEach { deleteFacetsByKeys(it) }
        }
        val oldSignalsRemoved = deleteSignalsOlderThan(cutoffMs)
        val trimmedSignals = trimSignalsToMaxRows(maxRows)
        return oldSignalsRemoved to trimmedSignals
    }

    @Query("DELETE FROM user_taste_facets WHERE expires_at_ms IS NOT NULL AND expires_at_ms <= :nowMs")
    suspend fun deleteExpiredFacets(nowMs: Long = System.currentTimeMillis()): Int

    @Query("DELETE FROM user_taste_facets")
    suspend fun clearAllFacets()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSignal(signal: IntelligenceSignalEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSignals(signals: List<IntelligenceSignalEntity>)

    @Query("SELECT COUNT(*) FROM intelligence_signals")
    fun observeSignalCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM intelligence_signals")
    suspend fun countSignals(): Int

    @Query("SELECT * FROM intelligence_signals ORDER BY created_at_ms DESC LIMIT :limit")
    suspend fun getRecentSignalsSnapshot(limit: Int = 500): List<IntelligenceSignalEntity>

    @Query(
        """
        SELECT * FROM intelligence_signals
        WHERE sync_state IN ('PENDING', 'FAILED')
          AND sync_attempts < :maxAttempts
        ORDER BY created_at_ms ASC
        LIMIT :limit
        """
    )
    suspend fun getPendingSignalsForSync(limit: Int = 100, maxAttempts: Int = 8): List<IntelligenceSignalEntity>

    @Query(
        """
        SELECT * FROM intelligence_signals
        WHERE account_scope = :accountScope
          AND sync_state IN ('PENDING', 'FAILED')
          AND sync_attempts < :maxAttempts
        ORDER BY created_at_ms ASC
        LIMIT :limit
        """
    )
    suspend fun getPendingSignalsForSyncByScope(
        accountScope: String,
        limit: Int = 100,
        maxAttempts: Int = 8
    ): List<IntelligenceSignalEntity>

    @Query(
        """
        UPDATE intelligence_signals
        SET sync_state = 'LOCAL_ONLY', last_sync_error = :reason
        WHERE account_scope != :activeScope AND sync_state IN ('PENDING', 'FAILED')
        """
    )
    suspend fun isolateOtherScopePendingSignals(activeScope: String, reason: String = "scope_isolated")

    @Query("UPDATE intelligence_signals SET sync_state = 'SYNCED', synced_at_ms = :syncedAtMs, last_sync_error = NULL WHERE event_id IN (:eventIds)")
    suspend fun markSignalsSynced(eventIds: List<String>, syncedAtMs: Long)

    @Query("UPDATE intelligence_signals SET sync_state = 'FAILED', sync_attempts = sync_attempts + 1, last_sync_error = :error WHERE event_id IN (:eventIds)")
    suspend fun markSignalsSyncFailed(eventIds: List<String>, error: String?)

    @Query("UPDATE intelligence_signals SET sync_state = 'FAILED', sync_attempts = :attempts, last_sync_error = :error WHERE event_id IN (:eventIds)")
    suspend fun markSignalsSyncPermanentlyFailed(eventIds: List<String>, error: String?, attempts: Int = 8)

    @Query(
        """
        SELECT * FROM intelligence_signals
        WHERE is_media_cue = 1
          AND created_at_ms >= :sinceMs
        ORDER BY created_at_ms DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentMediaCueSignals(sinceMs: Long, limit: Int = 30): List<IntelligenceSignalEntity>

    @Query(
        """
        UPDATE intelligence_signals
        SET target_key = 'search:sanitized:legacy'
        WHERE signal_type = 'SEARCH_QUERY'
          AND target_key LIKE 'search:%'
          AND target_key NOT LIKE 'search:sanitized:%'
        """
    )
    suspend fun sanitizeLegacySearchSignals(): Int

    @Query("DELETE FROM intelligence_signals WHERE created_at_ms < :cutoffMs AND sync_state = 'SYNCED'")
    suspend fun deleteSyncedSignalsOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM intelligence_signals WHERE created_at_ms < :cutoffMs")
    suspend fun deleteSignalsOlderThan(cutoffMs: Long): Int

    @Query(
        """
        DELETE FROM intelligence_signals
        WHERE id NOT IN (
            SELECT id FROM intelligence_signals
            ORDER BY created_at_ms DESC, id DESC
            LIMIT :keepLimit
        )
        """
    )
    suspend fun trimSignalsToMaxRows(keepLimit: Int = 500): Int

    @Query("DELETE FROM intelligence_signals")
    suspend fun clearAllSignals()

    @Query("SELECT * FROM title_feedback WHERE media_key NOT GLOB '*:s[0-9]*:e[0-9]*' ORDER BY updated_at_ms DESC")
    fun observeAllTitleFeedback(): Flow<List<TitleFeedbackEntity>>

    @Query(
        """
        SELECT * FROM title_feedback
        WHERE media_key = :mediaKey OR canonical_id = :mediaKey OR composite_id = :compositeId
        ORDER BY updated_at_ms DESC
        LIMIT 1
        """
    )
    fun observeTitleFeedback(mediaKey: String, compositeId: String): Flow<TitleFeedbackEntity?>

    @Query("SELECT * FROM title_feedback ORDER BY updated_at_ms DESC")
    suspend fun getAllTitleFeedbackSnapshot(): List<TitleFeedbackEntity>

    @Query(
        """
        SELECT * FROM title_feedback
        WHERE media_key = :mediaKey OR canonical_id = :mediaKey OR composite_id = :compositeId
        ORDER BY updated_at_ms DESC
        LIMIT 1
        """
    )
    suspend fun getTitleFeedback(mediaKey: String, compositeId: String): TitleFeedbackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTitleFeedback(feedback: TitleFeedbackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllTitleFeedback(items: List<TitleFeedbackEntity>)

    @Query("SELECT * FROM title_feedback WHERE media_key = :mediaKey OR composite_id = :compositeId ORDER BY updated_at_ms DESC LIMIT 1")
    fun observeTitleFeedbackByMediaKey(mediaKey: String, compositeId: String): Flow<TitleFeedbackEntity?>

    @Query("DELETE FROM title_feedback WHERE media_key = :mediaKey OR composite_id = :compositeId")
    suspend fun deleteTitleFeedbackByMediaKey(mediaKey: String, compositeId: String)

    @Query("DELETE FROM title_feedback WHERE media_key = :mediaKey OR canonical_id = :mediaKey OR composite_id = :compositeId")
    suspend fun deleteTitleFeedback(mediaKey: String, compositeId: String)

    @Query("DELETE FROM title_feedback")
    suspend fun clearAllTitleFeedback()

    @Query(
        """
        SELECT * FROM suggestion_dismissals
        WHERE suppress_until_ms IS NULL OR suppress_until_ms > :nowMs
        ORDER BY dismissed_at_ms DESC
        """
    )
    fun observeActiveDismissals(nowMs: Long = System.currentTimeMillis()): Flow<List<SuggestionDismissalEntity>>

    @Query("SELECT * FROM suggestion_dismissals ORDER BY dismissed_at_ms DESC")
    suspend fun getAllDismissalsSnapshot(): List<SuggestionDismissalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDismissal(dismissal: SuggestionDismissalEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDismissals(dismissals: List<SuggestionDismissalEntity>)

    @Query("DELETE FROM suggestion_dismissals WHERE suppress_until_ms IS NOT NULL AND suppress_until_ms <= :nowMs")
    suspend fun deleteExpiredDismissals(nowMs: Long = System.currentTimeMillis()): Int

    @Query("DELETE FROM suggestion_dismissals WHERE dismissal_key = :dismissalKey")
    suspend fun deleteDismissalByKey(dismissalKey: String)

    @Query("DELETE FROM suggestion_dismissals")
    suspend fun clearAllDismissals()

    // -------------------------------------------------------------------------
    // EI 2.0 Cloud Profile Cache, Content Profiles, Recommendations & Sync
    // -------------------------------------------------------------------------

    @Query("SELECT * FROM ei_cloud_user_profiles WHERE account_scope = :accountScope LIMIT 1")
    suspend fun getCloudUserProfile(accountScope: String): CloudUserProfileCacheEntity?

    @Query("SELECT * FROM ei_cloud_user_profiles WHERE account_scope = :accountScope LIMIT 1")
    fun observeCloudUserProfile(accountScope: String): Flow<CloudUserProfileCacheEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCloudUserProfile(profile: CloudUserProfileCacheEntity)

    @Query("DELETE FROM ei_cloud_user_profiles WHERE account_scope = :accountScope")
    suspend fun deleteCloudUserProfile(accountScope: String)

    @Query("DELETE FROM ei_cloud_user_profiles")
    suspend fun clearAllCloudUserProfiles()

    @Query("SELECT * FROM ei_media_content_profiles WHERE media_key = :mediaKey LIMIT 1")
    suspend fun getMediaContentProfile(mediaKey: String): MediaContentProfileEntity?

    @Query("SELECT * FROM ei_media_content_profiles WHERE media_key IN (:mediaKeys)")
    suspend fun getMediaContentProfiles(mediaKeys: List<String>): List<MediaContentProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMediaContentProfiles(profiles: List<MediaContentProfileEntity>)

    @Query("SELECT * FROM ei_cached_recommendations WHERE cache_key = :cacheKey LIMIT 1")
    suspend fun getCachedRecommendation(cacheKey: String): CachedRecommendationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedRecommendation(entry: CachedRecommendationEntity)

    @Query("UPDATE intelligence_signals SET sync_state = 'CANCELLED', last_sync_error = :reason WHERE sync_state IN ('PENDING', 'FAILED')")
    suspend fun cancelPendingCloudSignals(reason: String = "consent_withdrawn")

    @Query("DELETE FROM ei_cached_recommendations WHERE cache_key = :cacheKey")
    suspend fun deleteCachedRecommendation(cacheKey: String)

    @Query("DELETE FROM ei_cached_recommendations WHERE account_scope = :accountScope")
    suspend fun deleteCachedRecommendationsForScope(accountScope: String)

    @Query("DELETE FROM ei_cached_recommendations")
    suspend fun clearAllCachedRecommendations()

    @Query("SELECT * FROM ei_sync_checkpoints WHERE account_scope = :accountScope LIMIT 1")
    suspend fun getSyncCheckpoint(accountScope: String): SyncCheckpointEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncCheckpoint(checkpoint: SyncCheckpointEntity)

    @Query("DELETE FROM ei_sync_checkpoints")
    suspend fun clearAllSyncCheckpoints()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncTombstone(tombstone: com.laterbox.app.data.local.entity.SyncTombstoneEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncTombstones(tombstones: List<com.laterbox.app.data.local.entity.SyncTombstoneEntity>)

    @Query("SELECT * FROM ei_sync_tombstones ORDER BY deleted_at_ms ASC")
    suspend fun getAllSyncTombstonesSnapshot(): List<com.laterbox.app.data.local.entity.SyncTombstoneEntity>

    @Query("DELETE FROM ei_sync_tombstones WHERE entity_type = :entityType AND entity_id = :entityId")
    suspend fun deleteSyncTombstone(entityType: String, entityId: String)

    @Query("DELETE FROM ei_sync_tombstones WHERE entity_type = :entityType AND entity_id = :entityId AND deleted_at_ms <= :maxDeletedAtMs")
    suspend fun deleteSyncTombstoneIfNotNewer(entityType: String, entityId: String, maxDeletedAtMs: Long)

    @Query("DELETE FROM ei_sync_tombstones")
    suspend fun clearAllSyncTombstones()

    @Query("SELECT * FROM ei_homepage_composition_snapshots WHERE account_scope = :accountScope LIMIT 1")
    suspend fun getHomepageCompositionSnapshot(
        accountScope: String
    ): com.laterbox.app.data.local.entity.HomepageCompositionSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHomepageCompositionSnapshot(
        snapshot: com.laterbox.app.data.local.entity.HomepageCompositionSnapshotEntity
    )

    @Query("DELETE FROM ei_homepage_composition_snapshots WHERE account_scope = :accountScope")
    suspend fun deleteHomepageCompositionSnapshot(accountScope: String)

    @Query("DELETE FROM ei_homepage_composition_snapshots")
    suspend fun clearAllHomepageCompositionSnapshots()
}
