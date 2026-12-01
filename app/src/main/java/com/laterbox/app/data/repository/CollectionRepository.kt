package com.laterbox.app.data.repository

import com.laterbox.app.data.local.dao.CollectionDao
import com.laterbox.app.data.local.dao.IntelligenceDao
import com.laterbox.app.data.local.entity.CollectionEntity
import com.laterbox.app.data.local.entity.CollectionWithCountEntity
import com.laterbox.app.data.local.entity.SyncTombstoneEntity
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.json.JSONObject

class CollectionRepository(
    private val collectionDao: CollectionDao,
    private val intelligenceDao: IntelligenceDao? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    val collections: Flow<List<Collection>> = collectionDao.getCollections().map { list ->
        list.map { it.toDomain() }
    }.onStart { emit(emptyList()) }

    val collectionsWithCounts: Flow<List<CollectionWithCount>> = collectionDao.getCollectionsWithCounts().map { list ->
        list.map { it.toDomain() }
    }

    fun getCollectionById(id: Long): Flow<Collection?> {
        return collectionDao.getCollectionById(id).map { it?.toDomain() }
    }

    suspend fun createCollection(name: String): Long {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Collection name cannot be empty" }
        val ts = nowMs()
        val entity = CollectionEntity(name = trimmed, createdAt = ts, updatedAt = ts)
        val insertedId = collectionDao.insertCollection(entity)
        intelligenceDao?.deleteSyncTombstone("collection", collectionEntityId(trimmed))
        return insertedId
    }

    suspend fun updateCollection(id: Long, name: String) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Collection name cannot be empty" }
        val existing = collectionDao.getCollectionByIdSync(id)
        val ts = nowMs()
        val entity = CollectionEntity(
            id = id,
            name = trimmed,
            createdAt = existing?.createdAt ?: ts,
            updatedAt = ts
        )
        collectionDao.updateCollection(entity)
        if (existing != null && existing.name.isNotBlank() && !existing.name.equals(trimmed, ignoreCase = true)) {
            intelligenceDao?.upsertSyncTombstone(
                SyncTombstoneEntity(
                    entityType = "collection",
                    entityId = collectionEntityId(existing.name),
                    deletedAtMs = ts,
                    payloadJson = JSONObject().put("name", existing.name).toString()
                )
            )
        }
        intelligenceDao?.deleteSyncTombstone("collection", collectionEntityId(trimmed))
    }

    suspend fun deleteCollection(id: Long) {
        val existing = collectionDao.getCollectionByIdSync(id)
        collectionDao.deleteCollection(id)
        if (existing != null && existing.name.isNotBlank()) {
            intelligenceDao?.upsertSyncTombstone(
                SyncTombstoneEntity(
                    entityType = "collection",
                    entityId = collectionEntityId(existing.name),
                    deletedAtMs = nowMs(),
                    payloadJson = JSONObject().put("name", existing.name).toString()
                )
            )
        }
    }

    private fun collectionEntityId(name: String): String =
        "col:${name.trim().lowercase().take(120)}"

    private fun CollectionEntity.toDomain() = Collection(
        id = id,
        name = name,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun CollectionWithCountEntity.toDomain() = CollectionWithCount(
        collection = Collection(
            id = id,
            name = name,
            createdAt = createdAt,
            updatedAt = updatedAt
        ),
        itemCount = itemCount
    )
}
