package com.laterbox.app.media.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.laterbox.app.media.data.db.entity.DownloadBatchEntity
import kotlinx.coroutines.flow.Flow

data class BatchTaskStatusSummary(
    val batchId: String,
    val totalCount: Int,
    val queuedCount: Int,
    val activeCount: Int,
    val completedCount: Int,
    val failedCount: Int,
    val pausedCount: Int,
    val cancelledCount: Int
)

@Dao
interface DownloadBatchDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(batch: DownloadBatchEntity)

    @Query("SELECT * FROM download_batches WHERE batch_id = :batchId LIMIT 1")
    suspend fun getBatchById(batchId: String): DownloadBatchEntity?

    @Query("SELECT * FROM download_batches ORDER BY created_at_ms DESC")
    fun observeAllBatches(): Flow<List<DownloadBatchEntity>>

    @Query("SELECT * FROM download_batches WHERE state IN ('QUEUED', 'RUNNING', 'PAUSED') ORDER BY created_at_ms DESC")
    fun observeActiveBatches(): Flow<List<DownloadBatchEntity>>

    @Query("SELECT * FROM download_batches WHERE state IN ('QUEUED', 'RUNNING') ORDER BY created_at_ms ASC")
    suspend fun getUnfinishedBatches(): List<DownloadBatchEntity>

    @Query("UPDATE download_batches SET state = :state, updated_at_ms = :updatedAtMs WHERE batch_id = :batchId")
    suspend fun updateBatchState(batchId: String, state: String, updatedAtMs: Long = System.currentTimeMillis())

    @Query(
        """
        SELECT
            batchId AS batchId,
            COUNT(*) AS totalCount,
            SUM(CASE WHEN status IN ('QUEUED', 'WAITING_FOR_WIFI') THEN 1 ELSE 0 END) AS queuedCount,
            SUM(CASE WHEN status IN ('INSPECTING', 'READY', 'DOWNLOADING', 'PROCESSING') THEN 1 ELSE 0 END) AS activeCount,
            SUM(CASE WHEN status = 'COMPLETED' THEN 1 ELSE 0 END) AS completedCount,
            SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END) AS failedCount,
            SUM(CASE WHEN status = 'PAUSED' THEN 1 ELSE 0 END) AS pausedCount,
            SUM(CASE WHEN status = 'CANCELLED' THEN 1 ELSE 0 END) AS cancelledCount
        FROM download_task
        WHERE batchId IS NOT NULL
        GROUP BY batchId
        """
    )
    fun observeBatchTaskSummaries(): Flow<List<BatchTaskStatusSummary>>

    @Query(
        """
        SELECT
            batchId AS batchId,
            COUNT(*) AS totalCount,
            SUM(CASE WHEN status IN ('QUEUED', 'WAITING_FOR_WIFI') THEN 1 ELSE 0 END) AS queuedCount,
            SUM(CASE WHEN status IN ('INSPECTING', 'READY', 'DOWNLOADING', 'PROCESSING') THEN 1 ELSE 0 END) AS activeCount,
            SUM(CASE WHEN status = 'COMPLETED' THEN 1 ELSE 0 END) AS completedCount,
            SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END) AS failedCount,
            SUM(CASE WHEN status = 'PAUSED' THEN 1 ELSE 0 END) AS pausedCount,
            SUM(CASE WHEN status = 'CANCELLED' THEN 1 ELSE 0 END) AS cancelledCount
        FROM download_task
        WHERE batchId = :batchId
        GROUP BY batchId
        """
    )
    suspend fun getBatchTaskSummary(batchId: String): BatchTaskStatusSummary?
}
