package com.laterbox.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.laterbox.app.data.local.entity.CollectionEntity
import com.laterbox.app.data.local.entity.CollectionWithCountEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CollectionDao {

    @Query("SELECT * FROM collections ORDER BY name ASC")
    fun getCollections(): Flow<List<CollectionEntity>>

    @Query("""
        SELECT c.id, c.name, c.created_at, c.updated_at,
               (
                   (SELECT COUNT(DISTINCT l.id)
                    FROM saved_links l
                    WHERE l.is_archived = 0
                      AND (l.collection_id = c.id
                           OR EXISTS (
                               SELECT 1 FROM link_collection_cross_ref x
                               WHERE x.collection_id = c.id AND x.link_id = l.id
                           )))
                   +
                   (SELECT COUNT(DISTINCT m.media_key)
                    FROM media_collection_cross_ref m
                    WHERE m.collection_id = c.id)
               ) AS item_count,
               COALESCE(
                   (SELECT COALESCE(NULLIF(TRIM(m.backdrop_url), ''), NULLIF(TRIM(m.poster_url), ''))
                    FROM media_collection_cross_ref m
                    WHERE m.collection_id = c.id
                      AND (NULLIF(TRIM(m.backdrop_url), '') IS NOT NULL
                           OR NULLIF(TRIM(m.poster_url), '') IS NOT NULL)
                    ORDER BY m.added_at DESC
                    LIMIT 1),
                   (SELECT NULLIF(TRIM(l.preview_image_url), '')
                    FROM saved_links l
                    WHERE l.is_archived = 0
                      AND NULLIF(TRIM(l.preview_image_url), '') IS NOT NULL
                      AND (l.collection_id = c.id
                           OR EXISTS (
                               SELECT 1 FROM link_collection_cross_ref x
                               WHERE x.collection_id = c.id AND x.link_id = l.id
                           ))
                    ORDER BY l.created_at DESC
                    LIMIT 1)
               ) AS preview_image_url
        FROM collections c
        ORDER BY c.name ASC
    """)
    fun getCollectionsWithCounts(): Flow<List<CollectionWithCountEntity>>

    @Query("SELECT * FROM collections WHERE id = :id")
    fun getCollectionById(id: Long): Flow<CollectionEntity?>

    @Query("SELECT * FROM collections WHERE id = :id LIMIT 1")
    suspend fun getCollectionByIdSync(id: Long): CollectionEntity?

    @Query("SELECT * FROM collections WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): CollectionEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCollection(collection: CollectionEntity): Long

    @Update
    suspend fun updateCollection(collection: CollectionEntity)

    @Query("SELECT * FROM collections ORDER BY name ASC")
    suspend fun getCollectionsSnapshot(): List<CollectionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCollection(collection: CollectionEntity): Long

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun deleteCollection(id: Long)

    @Query("DELETE FROM collections")
    suspend fun clearAllCollections()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCollectionRecency(recency: com.laterbox.app.data.local.entity.CollectionRecencyEntity)

    @Query("SELECT * FROM collection_recency ORDER BY last_selected_at_ms DESC")
    fun observeCollectionRecency(): Flow<List<com.laterbox.app.data.local.entity.CollectionRecencyEntity>>

    @Query("SELECT * FROM collection_recency ORDER BY last_selected_at_ms DESC")
    suspend fun getCollectionRecencySnapshot(): List<com.laterbox.app.data.local.entity.CollectionRecencyEntity>

    @Query("DELETE FROM collection_recency WHERE collection_id = :collectionId")
    suspend fun deleteCollectionRecency(collectionId: Long)
}
