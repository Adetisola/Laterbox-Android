package com.laterbox.app.media.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.laterbox.app.media.data.db.entity.DownloadedEpisodeReadStateEntity
import com.laterbox.app.media.data.db.entity.DownloadedSeriesViewStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadedEpisodeReadStateDao {

    @Query("SELECT * FROM downloaded_episode_read_state")
    fun observeAllEpisodeStates(): Flow<List<DownloadedEpisodeReadStateEntity>>

    @Query("SELECT * FROM downloaded_series_view_state")
    fun observeAllSeriesViewStates(): Flow<List<DownloadedSeriesViewStateEntity>>

    @Query("SELECT * FROM downloaded_episode_read_state WHERE episode_key = :episodeKey LIMIT 1")
    suspend fun getEpisodeState(episodeKey: String): DownloadedEpisodeReadStateEntity?

    @Query("SELECT * FROM downloaded_series_view_state WHERE series_key = :seriesKey LIMIT 1")
    suspend fun getSeriesViewState(seriesKey: String): DownloadedSeriesViewStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEpisodeState(state: DownloadedEpisodeReadStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeriesViewState(state: DownloadedSeriesViewStateEntity)

    @Query("UPDATE downloaded_episode_read_state SET opened_at_ms = :openedAtMs WHERE episode_key = :episodeKey")
    suspend fun markEpisodeOpened(episodeKey: String, openedAtMs: Long)

    @Query("DELETE FROM downloaded_episode_read_state WHERE episode_key = :episodeKey")
    suspend fun deleteEpisodeState(episodeKey: String)

    @Query("DELETE FROM downloaded_series_view_state WHERE series_key = :seriesKey")
    suspend fun deleteSeriesViewState(seriesKey: String)
}
