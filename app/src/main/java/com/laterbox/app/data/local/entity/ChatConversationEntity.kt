package com.laterbox.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "chat_conversations",
    indices = [
        Index(value = ["updated_at"])
    ]
)
data class ChatConversationEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "last_message_preview")
    val lastMessagePreview: String? = null,
    @ColumnInfo(name = "is_pinned")
    val isPinned: Boolean = false,
    @ColumnInfo(name = "is_title_manual", defaultValue = "0")
    val isTitleManual: Boolean = false,
    @ColumnInfo(name = "pinned_context_json")
    val pinnedContextJson: String? = null,
    @ColumnInfo(name = "rolling_summary")
    val rollingSummary: String? = null,
    @ColumnInfo(name = "summarized_message_count", defaultValue = "0")
    val summarizedMessageCount: Int = 0
)
