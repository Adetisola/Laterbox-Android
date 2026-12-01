package com.laterbox.app.media.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class DownloadBatchState {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    COMPLETED_WITH_FAILURES,
    CANCELLED,
    FAILED;

    companion object {
        fun fromWire(raw: String?): DownloadBatchState =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: QUEUED
    }
}

@Entity(
    tableName = "download_batches",
    indices = [
        Index(value = ["title_id"]),
        Index(value = ["state"]),
        Index(value = ["created_at_ms"])
    ]
)
data class DownloadBatchEntity(
    @PrimaryKey
    @ColumnInfo(name = "batch_id")
    val batchId: String,
    @ColumnInfo(name = "provider_id")
    val providerId: String,
    @ColumnInfo(name = "title_id")
    val titleId: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "group_key")
    val groupKey: String,
    @ColumnInfo(name = "group_label")
    val groupLabel: String,
    @ColumnInfo(name = "season_number")
    val seasonNumber: Int,
    @ColumnInfo(name = "selected_quality_height")
    val selectedQualityHeight: Int?,
    @ColumnInfo(name = "eligible_count")
    val eligibleCount: Int,
    @ColumnInfo(name = "skipped_count")
    val skippedCount: Int = 0,
    @ColumnInfo(name = "state")
    val state: String = DownloadBatchState.QUEUED.name,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long
)
