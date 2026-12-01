package com.laterbox.app.intelligence.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Strictly on-device evaluation metric event table (never synchronized to cloud).
 */
@Entity(
    tableName = "local_experience_metrics",
    indices = [
        Index(value = ["metric_type"]),
        Index(value = ["created_at_ms"]),
        Index(value = ["surface"])
    ]
)
data class LocalEvaluationEventEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "metric_type")
    val metricType: String,
    @ColumnInfo(name = "surface")
    val surface: String,
    @ColumnInfo(name = "target_key")
    val targetKey: String = "",
    @ColumnInfo(name = "experiment_key")
    val experimentKey: String? = null,
    @ColumnInfo(name = "experiment_variant")
    val experimentVariant: String? = null,
    @ColumnInfo(name = "value_num")
    val valueNum: Double = 1.0,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long
)

/**
 * Deterministic local A/B experiment assignment persisted per experiment key.
 * Derived from local installId (never Android hardware identifiers).
 */
@Entity(
    tableName = "local_experiment_assignments"
)
data class LocalExperimentEntity(
    @PrimaryKey
    @ColumnInfo(name = "experiment_key")
    val experimentKey: String,
    @ColumnInfo(name = "variant")
    val variant: String,
    @ColumnInfo(name = "assigned_at_ms")
    val assignedAtMs: Long
)
