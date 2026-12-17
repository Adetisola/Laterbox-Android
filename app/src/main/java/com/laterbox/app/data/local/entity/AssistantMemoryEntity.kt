package com.laterbox.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "assistant_memories",
    indices = [
        Index(value = ["updated_at"])
    ]
)
data class AssistantMemoryEntity(
    @PrimaryKey
    val id: String,
    val note: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)
