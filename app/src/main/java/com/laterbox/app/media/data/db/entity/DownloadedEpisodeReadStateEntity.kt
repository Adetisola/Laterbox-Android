package com.laterbox.app.media.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "downloaded_episode_read_state",
    indices = [
        Index(value = ["series_key"])
    ]
)
data class DownloadedEpisodeReadStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "episode_key")
    val episodeKey: String,

    @ColumnInfo(name = "series_key")
    val seriesKey: String,

    @ColumnInfo(name = "season_number")
    val seasonNumber: Int,

    @ColumnInfo(name = "episode_number")
    val episodeNumber: Int,

    @ColumnInfo(name = "latest_download_at_ms")
    val latestDownloadAtMs: Long,

    @ColumnInfo(name = "opened_at_ms")
    val openedAtMs: Long? = null
)

@Entity(tableName = "downloaded_series_view_state")
data class DownloadedSeriesViewStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "series_key")
    val seriesKey: String,

    @ColumnInfo(name = "last_viewed_at_ms")
    val lastViewedAtMs: Long
)
