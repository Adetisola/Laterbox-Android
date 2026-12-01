package com.laterbox.app.intelligence.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

data class MetricTypeCountRow(
    val metric_type: String,
    val cnt: Int
)

@Dao
interface ExperienceEvaluationDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMetric(event: LocalEvaluationEventEntity): Long

    @Query(
        """
        SELECT metric_type, COUNT(*) AS cnt
        FROM local_experience_metrics
        WHERE created_at_ms >= :sinceMs
        GROUP BY metric_type
        """
    )
    suspend fun getMetricCountsSince(sinceMs: Long): List<MetricTypeCountRow>

    @Query("DELETE FROM local_experience_metrics WHERE created_at_ms < :cutoffMs")
    suspend fun deleteMetricsOlderThan(cutoffMs: Long): Int

    @Query(
        """
        DELETE FROM local_experience_metrics
        WHERE id NOT IN (
            SELECT id FROM local_experience_metrics
            ORDER BY created_at_ms DESC, id DESC
            LIMIT :keepLimit
        )
        """
    )
    suspend fun trimMetricsToMaxRows(keepLimit: Int = 2000): Int

    @Query("SELECT * FROM local_experiment_assignments WHERE experiment_key = :experimentKey LIMIT 1")
    suspend fun getExperimentAssignment(experimentKey: String): LocalExperimentEntity?

    @Query("SELECT * FROM local_experiment_assignments ORDER BY experiment_key ASC")
    suspend fun getAllExperimentAssignments(): List<LocalExperimentEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertExperimentAssignment(assignment: LocalExperimentEntity): Long
}
