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
               (COUNT(DISTINCT l.id) + COUNT(DISTINCT m.media_key)) AS item_count
        FROM collections c
        LEFT JOIN (
            SELECT link_id, collection_id FROM link_collection_cross_ref
            UNION
            SELECT id AS link_id, collection_id FROM saved_links WHERE collection_id IS NOT NULL
        ) xref ON c.id = xref.collection_id
        LEFT JOIN saved_links l ON xref.link_id = l.id AND l.is_archived = 0
        LEFT JOIN media_collection_cross_ref m ON c.id = m.collection_id
        GROUP BY c.id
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
