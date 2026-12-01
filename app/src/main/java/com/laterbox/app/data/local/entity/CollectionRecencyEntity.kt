package com.laterbox.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Tracks when a collection was last selected in a picker modal (Movies or Inbox),
 * allowing pickers to surface recently used collections first without altering
 * the user-defined/alphabetical ordering on the main Collections screen.
 */
@Entity(
    tableName = "collection_recency",
    indices = [
        Index(value = ["last_selected_at_ms"])
    ]
)
data class CollectionRecencyEntity(
    @PrimaryKey
    @ColumnInfo(name = "collection_id")
    val collectionId: Long,
    @ColumnInfo(name = "last_selected_at_ms")
    val lastSelectedAtMs: Long
)
