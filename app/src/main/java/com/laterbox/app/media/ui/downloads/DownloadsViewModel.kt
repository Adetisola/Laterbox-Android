package com.laterbox.app.media.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.laterbox.app.media.data.adapters.InspectionResultJsonAdapter
import com.laterbox.app.media.data.db.dao.MediaInspectionDao
import com.laterbox.app.media.domain.model.AcquisitionSource
import com.laterbox.app.media.domain.model.DownloadTask
import com.laterbox.app.media.domain.model.DownloadsFilterCategory
import com.laterbox.app.media.domain.model.InspectionResult
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.domain.repository.MediaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class DownloadsTab {
    LIBRARY,
    QUEUE,
    STORAGE
}

data class ReadyToDownloadItem(
    val savedLinkId: Long,
    val title: String,
    val url: String,
    val thumbnailUrl: String?,
    val candidateCount: Int,
    val mediaType: MediaType = MediaType.VIDEO
)

data class DownloadsUiState(
    val selectedTab: DownloadsTab = DownloadsTab.LIBRARY,
    val selectedCategory: DownloadsFilterCategory = DownloadsFilterCategory.ALL,
    val selectedMediaType: MediaType? = null,
    val searchQuery: String = "",
    val assets: List<MediaAsset> = emptyList(),
    val queueTasks: List<DownloadTask> = emptyList(),
    val storageBreakdown: Map<MediaType, Long> = emptyMap(),
    val totalStorageBytes: Long = 0L,
    val selectedAssetIds: Set<String> = emptySet(),
    val isSelectionMode: Boolean = false,
    val readyToDownloadItems: List<ReadyToDownloadItem> = emptyList(),
    val selectedTaskIds: Set<String> = emptySet(),
    val isQueueSelectionMode: Boolean = false,
    val subtitleSummaries: Map<String, com.laterbox.app.movies.data.download.AssetSubtitleSummary> = emptyMap(),
    val retryingSubtitleAssetIds: Set<String> = emptySet(),
    val playbackProgressByAssetId: Map<String, com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressEntity> = emptyMap(),
    val libraryEntries: List<DownloadLibraryEntry> = emptyList(),
    val newEpisodeKeys: Set<String> = emptySet(),
    val newSeriesKeys: Set<String> = emptySet()
)

private data class ViewSelections(
    val selectedTab: DownloadsTab,
    val selectedCategory: DownloadsFilterCategory,
    val searchQuery: String,
    val selectedAssetIds: Set<String>,
    val isSelectionMode: Boolean,
    val selectedTaskIds: Set<String>,
    val isQueueSelectionMode: Boolean
)

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModel(
    private val mediaRepository: MediaRepository,
    private val inspectionDao: MediaInspectionDao? = null,
    private val subtitleDownloadManager: com.laterbox.app.movies.data.download.SubtitleDownloadManager? = null,
    private val progressDao: com.laterbox.app.media.data.db.dao.DownloadPlaybackProgressDao? = null,
    private val episodeReadStateDao: com.laterbox.app.media.data.db.dao.DownloadedEpisodeReadStateDao? = null
) : ViewModel() {

    private val _selectedTab = MutableStateFlow(DownloadsTab.LIBRARY)
    private val _selectedCategory = MutableStateFlow(DownloadsFilterCategory.ALL)
    private val _searchQuery = MutableStateFlow("")
    private val _selectedAssetIds = MutableStateFlow<Set<String>>(emptySet())
    private val _isSelectionMode = MutableStateFlow(false)
    private val _selectedTaskIds = MutableStateFlow<Set<String>>(emptySet())
    private val _isQueueSelectionMode = MutableStateFlow(false)
    private val _retryingSubtitleAssetIds = MutableStateFlow<Set<String>>(emptySet())

    private val _selections = combine(
        _selectedTab,
        _selectedCategory,
        _searchQuery,
        _selectedAssetIds,
        _isSelectionMode,
        _selectedTaskIds,
        _isQueueSelectionMode
    ) { args: Array<Any?> ->
        ViewSelections(
            selectedTab = args[0] as DownloadsTab,
            selectedCategory = args[1] as DownloadsFilterCategory,
            searchQuery = args[2] as String,
            selectedAssetIds = args[3] as Set<String>,
            isSelectionMode = args[4] as Boolean,
            selectedTaskIds = args[5] as Set<String>,
            isQueueSelectionMode = args[6] as Boolean
        )
    }

    private val _assets = combine(_selectedCategory, _searchQuery) { category, query ->
        category to query
    }.flatMapLatest { (category, query) ->
        mediaRepository.filterAssetsByCategory(category, query)
    }

    private val computationDispatcher =
        if (android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            Dispatchers.Main.immediate
        } else {
            Dispatchers.Default
        }

    private val _queueTasks = mediaRepository.getQueueTasks()

    /**
     * Lightweight dock-badge counter observing only the download queue table so the root
     * navigation shell never subscribes to [uiState] (asset filtering, storage aggregation,
     * and inspection JSON parsing) during cold startup.
     */
    val activeDownloadsCount: StateFlow<Int> = _queueTasks
        .map { tasks ->
            tasks.count { task ->
                task.status == com.laterbox.app.media.domain.model.DownloadState.QUEUED ||
                    task.status == com.laterbox.app.media.domain.model.DownloadState.DOWNLOADING ||
                    task.status == com.laterbox.app.media.domain.model.DownloadState.PROCESSING ||
                    task.status == com.laterbox.app.media.domain.model.DownloadState.WAITING_FOR_WIFI
            }
        }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    /**
     * Lightweight dock-badge indicator observing only episode read-state rows so the root
     * navigation shell avoids subscribing to [uiState] on cold startup.
     */
    val hasNewEpisodes: StateFlow<Boolean> = (episodeReadStateDao?.observeAllEpisodeStates() ?: flowOf(emptyList()))
        .map { states ->
            states.any { state ->
                state.openedAtMs == null || state.latestDownloadAtMs > state.openedAtMs
            }
        }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    private val _storageBreakdown = mediaRepository.getStorageBreakdown()
    private val _parsedReadyItems = (inspectionDao?.getCompletedInspections() ?: flowOf(emptyList()))
        .map { inspections ->
            inspections.mapNotNull { entity ->
                val result = entity.resultJson?.let { json ->
                    try {
                        InspectionResultJsonAdapter.fromJson(json)
                    } catch (_: Exception) { null }
                }
                if (result is InspectionResult.Available && result.candidates.isNotEmpty()) {
                    val nonThumbCandidates = result.candidates.filter { !it.isThumbnail }
                    val thumb = result.thumbnailUrl ?: result.candidates.firstOrNull { it.isThumbnail }?.source?.let { (it as? AcquisitionSource.DirectHttp)?.url }
                    ReadyToDownloadItem(
                        savedLinkId = entity.savedLinkId,
                        title = result.title ?: entity.url,
                        url = entity.url,
                        thumbnailUrl = thumb,
                        candidateCount = if (nonThumbCandidates.isNotEmpty()) nonThumbCandidates.size else result.candidates.size,
                        mediaType = nonThumbCandidates.firstOrNull()?.mediaType ?: MediaType.VIDEO
                    )
                } else null
            }
        }
        .distinctUntilChanged()
        .flowOn(computationDispatcher)
    private val _subtitleSummaries = subtitleDownloadManager?.summaries ?: flowOf(emptyMap())
    private val _progressEntries = progressDao?.observeAll() ?: flowOf(emptyList())
    private val _readStatesPair = combine(
        episodeReadStateDao?.observeAllEpisodeStates() ?: flowOf(emptyList()),
        episodeReadStateDao?.observeAllSeriesViewStates() ?: flowOf(emptyList())
    ) { epStates, seriesStates -> epStates to seriesStates }

    val uiState: StateFlow<DownloadsUiState> = combine(
        _selections,
        _assets,
        _queueTasks,
        _storageBreakdown,
        _parsedReadyItems,
        _subtitleSummaries,
        _retryingSubtitleAssetIds,
        _progressEntries,
        _readStatesPair
    ) { args: Array<Any?> ->
        @Suppress("UNCHECKED_CAST")
        val selections = args[0] as ViewSelections
        @Suppress("UNCHECKED_CAST")
        val assets = args[1] as List<MediaAsset>
        @Suppress("UNCHECKED_CAST")
        val tasks = args[2] as List<DownloadTask>
        @Suppress("UNCHECKED_CAST")
        val storage = args[3] as Map<MediaType, Long>
        @Suppress("UNCHECKED_CAST")
        val parsedReadyItems = args[4] as List<ReadyToDownloadItem>
        @Suppress("UNCHECKED_CAST")
        val subtitleSummaries = args[5] as Map<String, com.laterbox.app.movies.data.download.AssetSubtitleSummary>
        @Suppress("UNCHECKED_CAST")
        val retryingSubIds = args[6] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val progressEntries = args[7] as List<com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressEntity>
        @Suppress("UNCHECKED_CAST")
        val readStatesPair = args[8] as Pair<
            List<com.laterbox.app.media.data.db.entity.DownloadedEpisodeReadStateEntity>,
            List<com.laterbox.app.media.data.db.entity.DownloadedSeriesViewStateEntity>
        >
        val (epReadStates, seriesViewStates) = readStatesPair
        val seriesViewByKey = seriesViewStates.associateBy { it.seriesKey }
        val activeEpisodeKeys = assets.mapNotNull { DownloadedSeriesGrouper.parseEpisodeSourceRef(it)?.episodeKey }.toSet()
        val unreadEpStates = epReadStates.filter { state ->
            state.episodeKey in activeEpisodeKeys &&
                (state.openedAtMs == null || state.latestDownloadAtMs > state.openedAtMs)
        }
        val newEpisodeKeys = unreadEpStates.mapTo(mutableSetOf()) { it.episodeKey }
        val newSeriesKeys = unreadEpStates
            .filter { ep ->
                val lastViewed = seriesViewByKey[ep.seriesKey]?.lastViewedAtMs ?: 0L
                ep.latestDownloadAtMs > lastViewed
            }
            .mapTo(mutableSetOf()) { it.seriesKey }

        val progressByKey = progressEntries.associateBy { it.progressKey }
        val progressByAssetId = assets.mapNotNull { asset ->
            val key = com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey.forAsset(asset)
            val entry = progressByKey[key] ?: progressEntries.firstOrNull { it.assetId == asset.id }
            entry?.let { asset.id to it }
        }.toMap()

        val downloadedLinkIds = assets.mapNotNull { it.savedLinkId }.toSet()
        val readyItems = parsedReadyItems.filter { !downloadedLinkIds.contains(it.savedLinkId) }

        val mappedLegacyType = when (selections.selectedCategory) {
            DownloadsFilterCategory.ALL -> null
            DownloadsFilterCategory.IMAGE -> MediaType.IMAGE
            DownloadsFilterCategory.VIDEO, DownloadsFilterCategory.MOVIES -> MediaType.VIDEO
            DownloadsFilterCategory.AUDIO -> MediaType.AUDIO
            DownloadsFilterCategory.DOCUMENTS -> MediaType.DOCUMENT
        }

        DownloadsUiState(
            selectedTab = selections.selectedTab,
            selectedCategory = selections.selectedCategory,
            selectedMediaType = mappedLegacyType,
            searchQuery = selections.searchQuery,
            assets = assets,
            queueTasks = tasks,
            storageBreakdown = storage,
            totalStorageBytes = storage.values.sum(),
            selectedAssetIds = selections.selectedAssetIds,
            isSelectionMode = selections.isSelectionMode,
            readyToDownloadItems = readyItems,
            selectedTaskIds = selections.selectedTaskIds,
            isQueueSelectionMode = selections.isQueueSelectionMode,
            subtitleSummaries = subtitleSummaries,
            retryingSubtitleAssetIds = retryingSubIds,
            playbackProgressByAssetId = progressByAssetId,
            libraryEntries = DownloadedSeriesGrouper.group(assets),
            newEpisodeKeys = newEpisodeKeys,
            newSeriesKeys = newSeriesKeys
        )
    }.distinctUntilChanged()
        .flowOn(computationDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = DownloadsUiState()
        )

    fun onTabSelected(tab: DownloadsTab) {
        _selectedTab.value = tab
    }

    fun onCategorySelected(category: DownloadsFilterCategory) {
        _selectedCategory.value = category
    }

    fun onMediaTypeSelected(type: MediaType?) {
        _selectedCategory.value = when (type) {
            null -> DownloadsFilterCategory.ALL
            MediaType.IMAGE -> DownloadsFilterCategory.IMAGE
            MediaType.VIDEO -> DownloadsFilterCategory.VIDEO
            MediaType.AUDIO -> DownloadsFilterCategory.AUDIO
            MediaType.DOCUMENT -> DownloadsFilterCategory.DOCUMENTS
            MediaType.OTHER -> DownloadsFilterCategory.ALL
        }
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun onToggleAssetSelection(assetId: String) {
        val current = _selectedAssetIds.value.toMutableSet()
        if (current.contains(assetId)) {
            current.remove(assetId)
        } else {
            current.add(assetId)
        }
        _selectedAssetIds.value = current
        _isSelectionMode.value = current.isNotEmpty()
    }

    fun onToggleSeriesSelection(assetIds: List<String>) {
        if (assetIds.isEmpty()) return
        val current = _selectedAssetIds.value.toMutableSet()
        val allSelected = assetIds.all { it in current }
        if (allSelected) {
            current.removeAll(assetIds.toSet())
        } else {
            current.addAll(assetIds)
        }
        _selectedAssetIds.value = current
        _isSelectionMode.value = current.isNotEmpty()
    }

    fun onSelectAllAssets(assets: List<MediaAsset>) {
        _selectedAssetIds.value = assets.map { it.id }.toSet()
        _isSelectionMode.value = true
    }

    fun onClearSelection() {
        _selectedAssetIds.value = emptySet()
        _isSelectionMode.value = false
    }

    fun onDeleteSelectedAssets() {
        val ids = _selectedAssetIds.value.toList()
        viewModelScope.launch {
            for (id in ids) {
                mediaRepository.deleteAsset(id)
            }
            onClearSelection()
        }
    }

    fun onDeleteAssets(assetIds: List<String>) {
        if (assetIds.isEmpty()) return
        viewModelScope.launch {
            for (id in assetIds) {
                mediaRepository.deleteAsset(id)
            }
        }
    }

    fun onExportAssets(assetIds: List<String>, onResult: (Int, Int) -> Unit = { _, _ -> }) {
        if (assetIds.isEmpty()) {
            onResult(0, 0)
            return
        }
        viewModelScope.launch {
            var successCount = 0
            for (id in assetIds) {
                val res = mediaRepository.exportAsset(id)
                if (res.isSuccess) successCount++
            }
            onResult(successCount, assetIds.size)
        }
    }

    fun onExportSelectedAssets(onResult: (Int, Int) -> Unit = { _, _ -> }) {
        val ids = _selectedAssetIds.value.toList()
        viewModelScope.launch {
            var successCount = 0
            for (id in ids) {
                val res = mediaRepository.exportAsset(id)
                if (res.isSuccess) successCount++
            }
            onClearSelection()
            onResult(successCount, ids.size)
        }
    }

    fun onToggleTaskSelection(taskId: String) {
        val current = _selectedTaskIds.value.toMutableSet()
        if (current.contains(taskId)) {
            current.remove(taskId)
        } else {
            current.add(taskId)
        }
        _selectedTaskIds.value = current
        _isQueueSelectionMode.value = current.isNotEmpty()
    }

    fun onSelectAllTasks(tasks: List<DownloadTask>) {
        _selectedTaskIds.value = tasks.map { it.id }.toSet()
        _isQueueSelectionMode.value = true
    }

    fun onClearTaskSelection() {
        _selectedTaskIds.value = emptySet()
        _isQueueSelectionMode.value = false
    }

    fun onCancelSelectedTasks() {
        val ids = _selectedTaskIds.value.toList()
        viewModelScope.launch {
            for (id in ids) {
                mediaRepository.cancelDownload(id)
            }
            onClearTaskSelection()
        }
    }

    fun onRetrySelectedTasks() {
        val ids = _selectedTaskIds.value.toList()
        viewModelScope.launch {
            for (id in ids) {
                mediaRepository.retryDownload(id)
            }
            onClearTaskSelection()
        }
    }

    fun onDismissSelectedTasks() {
        val ids = _selectedTaskIds.value.toList()
        viewModelScope.launch {
            for (id in ids) {
                mediaRepository.dismissTask(id)
            }
            onClearTaskSelection()
        }
    }

    fun onSeriesOpened(seriesKey: String) {
        val dao = episodeReadStateDao ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val prev = dao.getSeriesViewState(seriesKey)?.lastViewedAtMs ?: 0L
            val maxAssetCreatedAt = uiState.value.assets
                .filter { DownloadedSeriesGrouper.parseEpisodeSourceRef(it)?.seriesKey == seriesKey }
                .maxOfOrNull { it.createdAt } ?: 0L
            dao.upsertSeriesViewState(
                com.laterbox.app.media.data.db.entity.DownloadedSeriesViewStateEntity(
                    seriesKey = seriesKey,
                    lastViewedAtMs = maxOf(now, prev, maxAssetCreatedAt)
                )
            )
        }
    }

    fun onEpisodeOpened(asset: MediaAsset) {
        val dao = episodeReadStateDao ?: return
        val parsed = DownloadedSeriesGrouper.parseEpisodeSourceRef(asset) ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = dao.getEpisodeState(parsed.episodeKey)
            val openedAt = maxOf(now, existing?.latestDownloadAtMs ?: 0L, asset.createdAt)
            if (existing != null) {
                dao.markEpisodeOpened(parsed.episodeKey, openedAt)
            } else {
                dao.upsertEpisodeState(
                    com.laterbox.app.media.data.db.entity.DownloadedEpisodeReadStateEntity(
                        episodeKey = parsed.episodeKey,
                        seriesKey = parsed.seriesKey,
                        seasonNumber = parsed.seasonNumber,
                        episodeNumber = parsed.episodeNumber,
                        latestDownloadAtMs = asset.createdAt,
                        openedAtMs = openedAt
                    )
                )
            }
        }
    }

    fun onDeleteAsset(assetId: String) {
        viewModelScope.launch {
            val snapshotAssets = uiState.value.assets
            val targetAsset = snapshotAssets.firstOrNull { it.id == assetId }
            mediaRepository.deleteAsset(assetId)
            val dao = episodeReadStateDao ?: return@launch
            val parsed = targetAsset?.let { DownloadedSeriesGrouper.parseEpisodeSourceRef(it) } ?: return@launch
            val remaining = snapshotAssets.filter { it.id != assetId }
            val hasOtherAssetForEpisode = remaining.any {
                DownloadedSeriesGrouper.parseEpisodeSourceRef(it)?.episodeKey == parsed.episodeKey
            }
            if (!hasOtherAssetForEpisode) {
                dao.deleteEpisodeState(parsed.episodeKey)
            }
            val hasOtherAssetForSeries = remaining.any {
                DownloadedSeriesGrouper.parseEpisodeSourceRef(it)?.seriesKey == parsed.seriesKey
            }
            if (!hasOtherAssetForSeries) {
                dao.deleteSeriesViewState(parsed.seriesKey)
            }
        }
    }

    fun onRetryAssetSubtitles(assetId: String) {
        val manager = subtitleDownloadManager ?: return
        if (_retryingSubtitleAssetIds.value.contains(assetId)) return
        _retryingSubtitleAssetIds.value = _retryingSubtitleAssetIds.value + assetId
        viewModelScope.launch {
            try {
                manager.retryFailedSubtitles(assetId)
            } finally {
                _retryingSubtitleAssetIds.value = _retryingSubtitleAssetIds.value - assetId
            }
        }
    }

    fun onExportAsset(assetId: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val result = mediaRepository.exportAsset(assetId)
            onResult(result.isSuccess)
        }
    }

    fun onOverrideCellular(taskId: String) {
        viewModelScope.launch {
            mediaRepository.overrideCellularRequirement(taskId)
        }
    }

    fun onPauseTask(taskId: String) {
        viewModelScope.launch {
            mediaRepository.pauseDownload(taskId)
        }
    }

    fun onResumeTask(taskId: String) {
        viewModelScope.launch {
            mediaRepository.resumeDownload(taskId)
        }
    }

    fun onCancelTask(taskId: String) {
        viewModelScope.launch {
            mediaRepository.cancelDownload(taskId)
        }
    }

    fun onDismissTask(taskId: String) {
        viewModelScope.launch {
            mediaRepository.dismissTask(taskId)
        }
    }

    private val inFlightTaskRetries = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun onRetryTask(taskId: String) {
        if (!inFlightTaskRetries.add(taskId)) return
        viewModelScope.launch {
            try {
                mediaRepository.retryDownload(taskId)
            } finally {
                inFlightTaskRetries.remove(taskId)
            }
        }
    }
}
