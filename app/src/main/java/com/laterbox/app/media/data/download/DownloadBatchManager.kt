package com.laterbox.app.media.data.download

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkManager
import com.laterbox.app.media.data.db.dao.BatchTaskStatusSummary
import com.laterbox.app.media.data.db.dao.DownloadBatchDao
import com.laterbox.app.media.data.db.dao.DownloadTaskDao
import com.laterbox.app.media.data.db.dao.DownloadedAssetDao
import com.laterbox.app.media.data.db.entity.DownloadBatchEntity
import com.laterbox.app.media.data.db.entity.DownloadBatchState
import com.laterbox.app.media.data.db.entity.DownloadTaskEntity
import com.laterbox.app.media.data.storage.MediaStorageManager
import com.laterbox.app.media.domain.model.DownloadStage
import com.laterbox.app.media.domain.model.DownloadState
import com.laterbox.app.media.domain.model.MediaType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

data class DeferredEpisodeMeta(
    val providerId: String,
    val titleId: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val episodeTitle: String,
    val seriesTitle: String,
    val preferredQualityHeight: Int?,
    val artworkUrl: String?,
    val estimatedBytes: Long? = null
) {
    fun toJson(): String = JSONObject().apply {
        put("providerId", providerId)
        put("titleId", titleId)
        put("seasonNumber", seasonNumber)
        put("episodeNumber", episodeNumber)
        put("episodeTitle", episodeTitle)
        put("seriesTitle", seriesTitle)
        if (preferredQualityHeight != null) put("preferredQualityHeight", preferredQualityHeight)
        if (!artworkUrl.isNullOrBlank()) put("artworkUrl", artworkUrl)
        if (estimatedBytes != null && estimatedBytes > 0L) put("estimatedBytes", estimatedBytes)
    }.toString()

    companion object {
        fun fromJson(raw: String?): DeferredEpisodeMeta? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val providerId = obj.optString("providerId").trim()
                val titleId = obj.optString("titleId").trim()
                val season = obj.optInt("seasonNumber", 0)
                val episode = obj.optInt("episodeNumber", 0)
                if (providerId.isEmpty() || titleId.isEmpty() || episode <= 0) return null
                DeferredEpisodeMeta(
                    providerId = providerId,
                    titleId = titleId,
                    seasonNumber = season,
                    episodeNumber = episode,
                    episodeTitle = obj.optString("episodeTitle").trim(),
                    seriesTitle = obj.optString("seriesTitle").trim(),
                    preferredQualityHeight = if (obj.has("preferredQualityHeight") && !obj.isNull("preferredQualityHeight")) {
                        obj.optInt("preferredQualityHeight").takeIf { it > 0 }
                    } else null,
                    artworkUrl = obj.optString("artworkUrl").takeIf { it.isNotBlank() },
                    estimatedBytes = if (obj.has("estimatedBytes") && !obj.isNull("estimatedBytes")) {
                        obj.optLong("estimatedBytes").takeIf { it > 0L }
                    } else null
                )
            }.getOrNull()
        }
    }
}

data class BulkDownloadEpisodeTarget(
    val episodeNumber: Int,
    val title: String,
    val estimatedBytes: Long? = null,
    val isPlayableAvailable: Boolean = true
)

data class BulkDownloadScope(
    val seasonNumber: Int,
    val groupKey: String,
    val groupLabel: String,
    val ctaLabel: String,
    val episodes: List<BulkDownloadEpisodeTarget>
)

data class BulkDownloadPreflight(
    val scope: BulkDownloadScope,
    val providerId: String,
    val titleId: String,
    val seriesTitle: String,
    val artworkUrl: String?,
    val selectedQualityHeight: Int?,
    val qualityDisplayLabel: String,
    val eligibleEpisodes: List<BulkDownloadEpisodeTarget>,
    val alreadyDownloadedCount: Int,
    val alreadyQueuedCount: Int,
    val unavailableCount: Int,
    val estimatedKnownBytes: Long?,
    val knownSizeEpisodeCount: Int,
    val availableStorageBytes: Long,
    val hasEnoughStorage: Boolean,
    val requiresWifiWarning: Boolean
)

data class BulkDownloadBatchProgress(
    val batchId: String,
    val providerId: String,
    val titleId: String,
    val title: String,
    val groupKey: String,
    val groupLabel: String,
    val seasonNumber: Int,
    val qualityLabel: String,
    val totalCount: Int,
    val queuedCount: Int,
    val activeCount: Int,
    val completedCount: Int,
    val failedCount: Int,
    val pausedCount: Int,
    val cancelledCount: Int,
    val skippedCount: Int,
    val state: DownloadBatchState
)

class DownloadBatchManager(
    private val context: Context,
    private val batchDao: DownloadBatchDao,
    private val taskDao: DownloadTaskDao,
    private val assetDao: DownloadedAssetDao,
    private val storageManager: MediaStorageManager = MediaStorageManager(context),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val availableStorageBytesProvider: () -> Long = { storageManager.getAvailableStorageBytes() },
    private val scheduleTaskWork: (taskId: String, allowCellular: Boolean, policy: ExistingWorkPolicy) -> Unit = { taskId, allowCellular, policy ->
        runCatching {
            DownloadWorker.scheduleUniqueDelayedRetry(
                context = context,
                taskId = taskId,
                allowCellular = allowCellular,
                delayMs = 0L,
                policy = policy
            )
        }
    },
    private val cancelTaskWork: (taskId: String) -> Unit = { taskId ->
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(DownloadWorker.uniqueWorkName(taskId))
        }
    },
    private val isMeteredNetworkProvider: () -> Boolean = {
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.isActiveNetworkMetered == true
        }.getOrDefault(false)
    }
) {

    fun observeBatchesForTitle(titleId: String): Flow<List<BulkDownloadBatchProgress>> {
        return combine(
            batchDao.observeAllBatches(),
            batchDao.observeBatchTaskSummaries()
        ) { batches, summaries ->
            val summaryById = summaries.associateBy { it.batchId }
            batches
                .filter { it.titleId == titleId }
                .map { batch -> toBatchProgress(batch, summaryById[batch.batchId]) }
        }
    }

    suspend fun buildPreflight(
        providerId: String,
        titleId: String,
        seriesTitle: String,
        artworkUrl: String?,
        scope: BulkDownloadScope,
        selectedQualityHeight: Int?
    ): BulkDownloadPreflight = withContext(ioDispatcher) {
        val prefix = "$providerId|$titleId|"
        val downloadedEps = assetDao.findAvailableBySourceRefPrefix(prefix)
            .mapNotNull { asset ->
                val parsed = DownloadSourceRefresher.parseSourceRef(asset.sourceRef) ?: return@mapNotNull null
                val ep = parsed.episodeNumber ?: return@mapNotNull null
                (parsed.seasonNumber ?: 0) to ep
            }
            .toSet()

        val activeOrPausedEps = taskDao.findAllActiveOrPausedBySourceRefPrefix(prefix)
            .mapNotNull { task ->
                val parsed = DownloadSourceRefresher.parseSourceRef(task.sourceRef)
                if (parsed?.episodeNumber != null) {
                    (parsed.seasonNumber ?: 0) to parsed.episodeNumber
                } else {
                    val meta = DeferredEpisodeMeta.fromJson(task.deferredMetaJson) ?: return@mapNotNull null
                    meta.seasonNumber to meta.episodeNumber
                }
            }
            .toSet()

        var alreadyDownloadedCount = 0
        var alreadyQueuedCount = 0
        var unavailableCount = 0
        val eligible = mutableListOf<BulkDownloadEpisodeTarget>()
        val seenEpisodeNumbers = mutableSetOf<Int>()

        for (target in scope.episodes.sortedBy { it.episodeNumber }) {
            if (!seenEpisodeNumbers.add(target.episodeNumber)) continue
            val key = scope.seasonNumber to target.episodeNumber
            when {
                !target.isPlayableAvailable -> unavailableCount++
                key in downloadedEps -> alreadyDownloadedCount++
                key in activeOrPausedEps -> alreadyQueuedCount++
                else -> eligible += target
            }
        }

        val knownSizes = eligible.mapNotNull { it.estimatedBytes?.takeIf { b -> b > 0L } }
        val estimatedKnownBytes = if (knownSizes.isNotEmpty()) knownSizes.sum() else null
        val availableBytes = availableStorageBytesProvider()
        val requiredBytes = (estimatedKnownBytes ?: 0L) + SAFETY_MARGIN_BYTES
        val hasEnoughStorage = availableBytes == Long.MAX_VALUE || availableBytes >= requiredBytes
        val qualityLabel = selectedQualityHeight?.let { "${it}p" } ?: "Auto (best)"

        BulkDownloadPreflight(
            scope = scope,
            providerId = providerId,
            titleId = titleId,
            seriesTitle = seriesTitle,
            artworkUrl = artworkUrl,
            selectedQualityHeight = selectedQualityHeight,
            qualityDisplayLabel = qualityLabel,
            eligibleEpisodes = eligible,
            alreadyDownloadedCount = alreadyDownloadedCount,
            alreadyQueuedCount = alreadyQueuedCount,
            unavailableCount = unavailableCount,
            estimatedKnownBytes = estimatedKnownBytes,
            knownSizeEpisodeCount = knownSizes.size,
            availableStorageBytes = availableBytes,
            hasEnoughStorage = hasEnoughStorage,
            requiresWifiWarning = isMeteredNetworkProvider() && eligible.isNotEmpty()
        )
    }

    suspend fun enqueueBulkBatch(
        preflight: BulkDownloadPreflight,
        allowCellularOverride: Boolean = false
    ): String? = withContext(ioDispatcher) {
        if (preflight.eligibleEpisodes.isEmpty()) return@withContext null

        val now = clockMs()
        val batchId = UUID.randomUUID().toString()
        val skippedCount = preflight.alreadyDownloadedCount + preflight.alreadyQueuedCount + preflight.unavailableCount
        val batchEntity = DownloadBatchEntity(
            batchId = batchId,
            providerId = preflight.providerId,
            titleId = preflight.titleId,
            title = preflight.seriesTitle,
            groupKey = preflight.scope.groupKey,
            groupLabel = preflight.scope.groupLabel,
            seasonNumber = preflight.scope.seasonNumber,
            selectedQualityHeight = preflight.selectedQualityHeight,
            eligibleCount = preflight.eligibleEpisodes.size,
            skippedCount = skippedCount,
            state = DownloadBatchState.QUEUED.name,
            createdAtMs = now,
            updatedAtMs = now
        )
        batchDao.insertBatch(batchEntity)

        val qualityTag = preflight.selectedQualityHeight?.let { "${it}p" } ?: "Auto"
        val taskIds = mutableListOf<String>()
        preflight.eligibleEpisodes.forEachIndexed { idx, ep ->
            val taskId = UUID.randomUUID().toString()
            val epCode = "S${preflight.scope.seasonNumber}E${ep.episodeNumber}"
            val epDisplayTitle = if (ep.title.isNotBlank() && !ep.title.equals(epCode, ignoreCase = true)) {
                "${preflight.seriesTitle} • $epCode ${ep.title}"
            } else {
                "${preflight.seriesTitle} • $epCode"
            }
            val meta = DeferredEpisodeMeta(
                providerId = preflight.providerId,
                titleId = preflight.titleId,
                seasonNumber = preflight.scope.seasonNumber,
                episodeNumber = ep.episodeNumber,
                episodeTitle = ep.title,
                seriesTitle = preflight.seriesTitle,
                preferredQualityHeight = preflight.selectedQualityHeight,
                artworkUrl = preflight.artworkUrl,
                estimatedBytes = ep.estimatedBytes
            )
            val entity = DownloadTaskEntity(
                id = taskId,
                savedLinkId = null,
                sourceUrl = "",
                sourcePlatform = preflight.providerId,
                candidateId = null,
                formatSelector = null,
                mediaType = MediaType.VIDEO.name,
                qualityLabel = qualityTag,
                title = epDisplayTitle,
                assetId = null,
                status = DownloadState.QUEUED.name,
                progress = 0,
                downloadedBytes = 0L,
                totalBytes = ep.estimatedBytes,
                allowCellularOverride = allowCellularOverride,
                supportsRange = true,
                retryCount = 0,
                createdAt = now + idx,
                updatedAt = now,
                artworkUrl = preflight.artworkUrl,
                stage = DownloadStage.QUEUED.name,
                stageDetail = "Queued in ${preflight.scope.groupLabel}",
                contentCategory = "EPISODE",
                sourceRef = "${preflight.providerId}|${preflight.titleId}|${preflight.scope.seasonNumber}|${ep.episodeNumber}|$qualityTag",
                batchId = batchId,
                deferredMetaJson = meta.toJson()
            )
            taskDao.insertTask(entity)
            taskIds += taskId
        }

        taskIds.forEach { taskId ->
            scheduleTaskWork(taskId, allowCellularOverride, ExistingWorkPolicy.KEEP)
        }
        batchId
    }

    suspend fun pauseBatch(batchId: String) = withContext(ioDispatcher) {
        val tasks = taskDao.getTasksForBatch(batchId)
        for (task in tasks) {
            if (task.status in ACTIVE_OR_QUEUED_STATES) {
                taskDao.updateStatus(task.id, DownloadState.PAUSED.name)
                cancelTaskWork(task.id)
            }
        }
        refreshBatchState(batchId)
    }

    suspend fun resumeBatch(batchId: String) = withContext(ioDispatcher) {
        val tasks = taskDao.getTasksForBatch(batchId)
        for (task in tasks) {
            if (task.status == DownloadState.PAUSED.name || task.status == DownloadState.WAITING_FOR_WIFI.name) {
                taskDao.updateStatusAndStage(task.id, DownloadState.QUEUED.name, DownloadStage.QUEUED.name, null)
                scheduleTaskWork(task.id, task.allowCellularOverride, ExistingWorkPolicy.REPLACE)
            }
        }
        refreshBatchState(batchId)
    }

    suspend fun cancelBatch(batchId: String) = withContext(ioDispatcher) {
        val tasks = taskDao.getTasksForBatch(batchId)
        for (task in tasks) {
            if (task.status != DownloadState.COMPLETED.name && task.status != DownloadState.CANCELLED.name) {
                taskDao.updateStatus(task.id, DownloadState.CANCELLED.name)
                cancelTaskWork(task.id)
                storageManager.deletePartFile(task.id)
            }
        }
        refreshBatchState(batchId)
    }

    suspend fun retryFailedInBatch(batchId: String) = withContext(ioDispatcher) {
        val tasks = taskDao.getTasksForBatch(batchId)
        for (task in tasks) {
            if (task.status == DownloadState.FAILED.name) {
                taskDao.updateError(task.id, DownloadState.QUEUED.name, null, null, 0)
                taskDao.clearNextRetryAt(task.id, updatedAt = clockMs())
                scheduleTaskWork(task.id, task.allowCellularOverride, ExistingWorkPolicy.REPLACE)
            }
        }
        refreshBatchState(batchId)
    }

    suspend fun refreshBatchState(batchId: String) = withContext(ioDispatcher) {
        val batch = batchDao.getBatchById(batchId) ?: return@withContext
        val summary = batchDao.getBatchTaskSummary(batchId)
        val derived = deriveBatchState(batch, summary)
        batchDao.updateBatchState(batchId, derived.name, clockMs())
    }

    suspend fun recoverInterruptedBatches() = withContext(ioDispatcher) {
        val unfinished = batchDao.getUnfinishedBatches()
        for (batch in unfinished) {
            refreshBatchState(batch.batchId)
        }
    }

    private fun toBatchProgress(
        batch: DownloadBatchEntity,
        summary: BatchTaskStatusSummary?
    ): BulkDownloadBatchProgress {
        val derivedState = deriveBatchState(batch, summary)
        return BulkDownloadBatchProgress(
            batchId = batch.batchId,
            providerId = batch.providerId,
            titleId = batch.titleId,
            title = batch.title,
            groupKey = batch.groupKey,
            groupLabel = batch.groupLabel,
            seasonNumber = batch.seasonNumber,
            qualityLabel = batch.selectedQualityHeight?.let { "${it}p" } ?: "Auto",
            totalCount = summary?.totalCount ?: batch.eligibleCount,
            queuedCount = summary?.queuedCount ?: 0,
            activeCount = summary?.activeCount ?: 0,
            completedCount = summary?.completedCount ?: 0,
            failedCount = summary?.failedCount ?: 0,
            pausedCount = summary?.pausedCount ?: 0,
            cancelledCount = summary?.cancelledCount ?: 0,
            skippedCount = batch.skippedCount,
            state = derivedState
        )
    }

    companion object {
        private const val SAFETY_MARGIN_BYTES = 50L * 1024L * 1024L
        private val ACTIVE_OR_QUEUED_STATES = setOf(
            DownloadState.QUEUED.name,
            DownloadState.WAITING_FOR_WIFI.name,
            DownloadState.INSPECTING.name,
            DownloadState.READY.name,
            DownloadState.DOWNLOADING.name,
            DownloadState.PROCESSING.name
        )

        fun deriveBatchState(
            batch: DownloadBatchEntity,
            summary: BatchTaskStatusSummary?
        ): DownloadBatchState {
            if (summary == null || summary.totalCount == 0) {
                return DownloadBatchState.fromWire(batch.state)
            }
            return when {
                summary.activeCount > 0 -> DownloadBatchState.RUNNING
                summary.queuedCount > 0 -> {
                    if (summary.completedCount > 0 || summary.failedCount > 0) DownloadBatchState.RUNNING
                    else DownloadBatchState.QUEUED
                }
                summary.pausedCount > 0 -> DownloadBatchState.PAUSED
                summary.cancelledCount == summary.totalCount -> DownloadBatchState.CANCELLED
                summary.completedCount == summary.totalCount -> DownloadBatchState.COMPLETED
                summary.completedCount > 0 && summary.failedCount > 0 -> DownloadBatchState.COMPLETED_WITH_FAILURES
                summary.failedCount > 0 -> DownloadBatchState.FAILED
                else -> DownloadBatchState.CANCELLED
            }
        }
    }
}
