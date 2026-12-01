package com.laterbox.app.media

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingWorkPolicy
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.media.data.db.entity.DownloadBatchState
import com.laterbox.app.media.data.db.entity.DownloadTaskEntity
import com.laterbox.app.media.data.db.entity.DownloadedAssetEntity
import com.laterbox.app.media.data.download.BulkDownloadBatchProgress
import com.laterbox.app.media.data.download.BulkDownloadEpisodeTarget
import com.laterbox.app.media.data.download.BulkDownloadPreflight
import com.laterbox.app.media.data.download.BulkDownloadScope
import com.laterbox.app.media.data.download.DeferredEpisodeMeta
import com.laterbox.app.media.data.download.DeferredEpisodeResolver
import com.laterbox.app.media.data.download.DownloadBatchManager
import com.laterbox.app.media.data.download.DownloadWorker
import com.laterbox.app.media.data.storage.MediaStorageManager
import com.laterbox.app.media.domain.model.AssetFileStatus
import com.laterbox.app.media.domain.model.DownloadStage
import com.laterbox.app.media.domain.model.DownloadState
import com.laterbox.app.media.domain.model.FailureCode
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.BulkDownloadPreflightDialog
import com.laterbox.app.movies.ui.DownloadOptionsBottomSheet
import com.laterbox.app.movies.ui.MovieDetailViewModel
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BulkBatchDownloadTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var storageManager: MediaStorageManager
    private lateinit var prefsRepo: UserPreferencesRepository
    private val scheduledWorkIds = mutableListOf<String>()
    private val cancelledWorkIds = mutableListOf<String>()
    private var fakeAvailableBytes: Long = 8L * 1024L * 1024L * 1024L
    private var fakeNowMs: Long = 1_760_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val directExecutor = Executor { runnable -> runnable.run() }
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(directExecutor)
            .setTransactionExecutor(directExecutor)
            .build()
        storageManager = MediaStorageManager(context)
        prefsRepo = UserPreferencesRepository(
            context,
            PreferenceDataStoreFactory.create { File(context.cacheDir, "bulk_dl_${System.nanoTime()}.preferences_pb") }
        )
        scheduledWorkIds.clear()
        cancelledWorkIds.clear()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun createBatchManager(): DownloadBatchManager = DownloadBatchManager(
        context = context,
        batchDao = db.downloadBatchDao(),
        taskDao = db.downloadTaskDao(),
        assetDao = db.downloadedAssetDao(),
        storageManager = storageManager,
        ioDispatcher = Dispatchers.Unconfined,
        clockMs = { fakeNowMs },
        availableStorageBytesProvider = { fakeAvailableBytes },
        scheduleTaskWork = { taskId, _, _ -> scheduledWorkIds += taskId },
        cancelTaskWork = { taskId -> cancelledWorkIds += taskId },
        isMeteredNetworkProvider = { false }
    )

    @Test
    fun buildPreflightAndEnqueue_dedupesExistingAssetsAndTasksAndResolvesZeroStreamsUpfront() = runTest {
        val resolvePlaybackCalls = AtomicInteger(0)
        val details = MediaDetails(
            summary = MovieTitleSummary(
                id = "sev_1",
                providerId = "moviebox",
                kind = MediaKind.TV_SERIES,
                title = "Severance",
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            ),
            seasons = listOf(
                SeasonSummary(
                    seasonNumber = 2,
                    episodeCount = 10,
                    availableEpisodes = (1..10).toList(),
                    availableResolutions = listOf(1080, 720, 480)
                )
            )
        )
        val episodes = (1..10).map { ep ->
            EpisodeItem(
                id = "ep_$ep",
                seasonNumber = 2,
                episodeNumber = ep,
                title = "Chapter $ep",
                sizesMbByQuality = if (ep <= 5) mapOf(720 to 350.0) else emptyMap()
            )
        }

        // Seed Ep 1 as already downloaded locally and Ep 2 as already queued
        db.downloadedAssetDao().insertAsset(
            DownloadedAssetEntity(
                id = "asset_ep1",
                savedLinkId = null,
                sourcePlatform = "moviebox",
                originalSourceUrl = "https://cdn.example/s2e1.mp4",
                title = "Severance S2E1",
                mimeType = "video/mp4",
                mediaType = MediaType.VIDEO.name,
                localPath = "video/s2e1.mp4",
                fileStatus = AssetFileStatus.AVAILABLE.name,
                fileSize = 350_000_000L,
                checksum = "sha_ep1",
                createdAt = fakeNowMs,
                contentCategory = "EPISODE",
                sourceRef = "moviebox|sev_1|2|1|720p"
            )
        )
        db.downloadTaskDao().insertTask(
            DownloadTaskEntity(
                id = "task_ep2",
                savedLinkId = null,
                sourceUrl = "https://cdn.example/s2e2.mp4",
                sourcePlatform = "moviebox",
                candidateId = null,
                formatSelector = null,
                mediaType = MediaType.VIDEO.name,
                qualityLabel = "720p",
                title = "Severance S2E2",
                status = DownloadState.QUEUED.name,
                createdAt = fakeNowMs,
                updatedAt = fakeNowMs,
                sourceRef = "moviebox|sev_1|2|2|720p"
            )
        )

        val repo = fakeRepo(
            onGetDetails = { _, _, _ -> Result.success(details) },
            onGetEpisodes = { _, _, _ -> Result.success(episodes) },
            onResolvePlayback = { _, _, _, _ ->
                resolvePlaybackCalls.incrementAndGet()
                Result.failure(AssertionError("Upfront resolvePlayback must NOT be called during bulk enqueue!"))
            }
        )

        val batchManager = createBatchManager()
        val vm = MovieDetailViewModel(
            moviesRepository = repo,
            userPreferencesRepository = prefsRepo,
            computeDispatcher = Dispatchers.Unconfined,
            downloadBatchManager = batchManager
        )
        vm.load("moviebox", "sev_1")
        awaitCondition { vm.uiState.value.details != null && !vm.uiState.value.isLoading && !vm.uiState.value.isCheckingPlayback }
        vm.selectSeason(2)
        awaitCondition { vm.uiState.value.selectedSeasonNumber == 2 && vm.uiState.value.episodes.size == 10 && !vm.uiState.value.isCheckingPlayback }
        resolvePlaybackCalls.set(0)

        vm.prepareDownloadAllScope(
            seasonNumber = 2,
            groupKey = "season_2",
            groupLabel = "Season 2",
            preferredQualityHeight = 720
        )
        awaitCondition { vm.uiState.value.bulkDownloadPreflight != null }

        val preflight = vm.uiState.value.bulkDownloadPreflight
        assertNotNull(preflight)
        assertEquals(8, preflight!!.eligibleEpisodes.size)
        assertEquals(1, preflight.alreadyDownloadedCount)
        assertEquals(1, preflight.alreadyQueuedCount)
        assertEquals(0, preflight.unavailableCount)
        assertEquals(3, preflight.knownSizeEpisodeCount) // Eps 3,4,5 have sizes; 1,2 were skipped!
        assertTrue(preflight.hasEnoughStorage)
        assertEquals(0, resolvePlaybackCalls.get())

        vm.confirmBulkDownload()
        awaitCondition { vm.uiState.value.bulkDownloadPreflight == null && scheduledWorkIds.size == 8 }

        assertEquals(0, resolvePlaybackCalls.get())
        assertNull(vm.uiState.value.bulkDownloadPreflight)
        assertEquals(8, scheduledWorkIds.size)

        val batches = db.downloadBatchDao().observeAllBatches().first()
        assertEquals(1, batches.size)
        val batch = batches.first()
        assertEquals("season_2", batch.groupKey)
        assertEquals(8, batch.eligibleCount)
        assertEquals(2, batch.skippedCount)

        val tasks = db.downloadTaskDao().getTasksForBatch(batch.batchId)
        assertEquals(8, tasks.size)
        assertTrue(tasks.all { it.sourceUrl.isBlank() && it.deferredMetaJson != null })
        assertEquals(listOf(3, 4, 5, 6, 7, 8, 9, 10), tasks.mapNotNull {
            DeferredEpisodeMeta.fromJson(it.deferredMetaJson)?.episodeNumber
        })
    }

    @Test
    fun onePieceGroupScope_enqueuesOnlySelected100EpisodeRange() = runTest {
        val resolveCalls = AtomicInteger(0)
        val opEpisodes = (1..250).map { ep ->
            EpisodeItem(id = "op_$ep", seasonNumber = 1, episodeNumber = ep, title = "One Piece $ep")
        }
        val details = MediaDetails(
            summary = MovieTitleSummary(
                id = "op_1",
                providerId = "moviebox",
                kind = MediaKind.TV_SERIES,
                title = "One Piece",
                genres = listOf("Anime", "Adventure"),
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            ),
            seasons = listOf(
                SeasonSummary(
                    seasonNumber = 1,
                    episodeCount = 250,
                    availableEpisodes = (1..250).toList(),
                    availableResolutions = listOf(720, 480)
                )
            )
        )
        val resolvedEpisodeNumbers = java.util.concurrent.CopyOnWriteArrayList<Int?>()
        val repo = fakeRepo(
            onGetDetails = { _, _, _ -> Result.success(details) },
            onGetEpisodes = { _, _, _ -> Result.success(opEpisodes) },
            onResolvePlayback = { _, _, _, ep ->
                resolvedEpisodeNumbers += ep
                resolveCalls.incrementAndGet()
                Result.success(PlaybackResolution.Unavailable("One Piece", "unused", "MovieBox"))
            }
        )
        val batchManager = createBatchManager()
        val vm = MovieDetailViewModel(
            moviesRepository = repo,
            userPreferencesRepository = prefsRepo,
            computeDispatcher = Dispatchers.Unconfined,
            downloadBatchManager = batchManager
        )
        vm.load("moviebox", "op_1")
        awaitCondition {
            vm.uiState.value.details != null &&
                !vm.uiState.value.isLoading &&
                !vm.uiState.value.isLoadingEpisodes &&
                !vm.uiState.value.isCheckingPlayback &&
                vm.uiState.value.playbackResolution != null
        }
        resolvedEpisodeNumbers.clear()

        vm.prepareDownloadAllScope(
            seasonNumber = 1,
            groupKey = "101-200",
            groupLabel = "Eps 101-200",
            preferredQualityHeight = 720,
            scopedEpisodeNumbers = (101..200).toList()
        )
        awaitCondition { vm.uiState.value.bulkDownloadPreflight != null }

        val preflight = vm.uiState.value.bulkDownloadPreflight!!
        assertEquals("Download All Eps 101-200", preflight.scope.ctaLabel)
        assertEquals(100, preflight.eligibleEpisodes.size)
        assertEquals(101, preflight.eligibleEpisodes.first().episodeNumber)
        assertEquals(200, preflight.eligibleEpisodes.last().episodeNumber)

        vm.confirmBulkDownload()
        awaitCondition { vm.uiState.value.bulkDownloadPreflight == null && scheduledWorkIds.size == 100 }

        assertTrue(resolvedEpisodeNumbers.none { it != null && it in 101..200 })
        assertTrue(resolveCalls.get() <= 2)
        val tasks = db.downloadTaskDao().getTasksForBatch(db.downloadBatchDao().observeAllBatches().first().first().batchId)
        assertEquals(100, tasks.size)
        assertEquals(101, DeferredEpisodeMeta.fromJson(tasks.first().deferredMetaJson)?.episodeNumber)
        assertEquals(200, DeferredEpisodeMeta.fromJson(tasks.last().deferredMetaJson)?.episodeNumber)
    }

    @Test
    fun deferredEpisodeResolver_resolvesLazilyGuardsStorageAndClassifiesTransientFailure() = runTest {
        val batchManager = createBatchManager()
        val scope = BulkDownloadScope(
            seasonNumber = 1,
            groupKey = "season_1",
            groupLabel = "Season 1",
            ctaLabel = "Download All Season 1",
            episodes = listOf(
                BulkDownloadEpisodeTarget(episodeNumber = 1, title = "Pilot", estimatedBytes = 400_000_000L),
                BulkDownloadEpisodeTarget(episodeNumber = 2, title = "Second", estimatedBytes = 400_000_000L)
            )
        )
        val preflight = batchManager.buildPreflight("moviebox", "show_9", "Severance", null, scope, 720)
        val batchId = batchManager.enqueueBulkBatch(preflight)!!
        val tasks = db.downloadTaskDao().getTasksForBatch(batchId)
        val task1 = tasks[0]
        val task2 = tasks[1]

        // 1. Lazy resolution resolves target quality cleanly
        var resolvedForEp: Pair<Int?, Int?>? = null
        val okRepo = fakeRepo(
            onResolvePlayback = { _, _, se, ep ->
                resolvedForEp = se to ep
                Result.success(
                    PlaybackResolution.Available(
                        title = "Severance S1E1",
                        sources = listOf(
                            PlaybackSource(
                                id = "s_1080",
                                url = "https://cdn.example/s1e1_1080p.mp4",
                                qualityLabel = "1080p",
                                qualityHeight = 1080,
                                format = "MP4",
                                sizeMb = 800.0,
                                headers = mapOf("Referer" to "https://moviebox.example"),
                                providerName = "MovieBox"
                            ),
                            PlaybackSource(
                                id = "s_720",
                                url = "https://cdn.example/s1e1_720p.mp4?expires=1760009999",
                                qualityLabel = "720p",
                                qualityHeight = 720,
                                format = "MP4",
                                sizeMb = 320.0,
                                headers = mapOf("Referer" to "https://moviebox.example"),
                                providerName = "MovieBox"
                            )
                        )
                    )
                )
            }
        )
        val storageCheck: (Long?) -> Boolean = { req ->
            fakeAvailableBytes >= (req ?: 0L) + 50L * 1024L * 1024L
        }
        val outcome1 = DeferredEpisodeResolver.resolveIfNeeded(
            task = task1,
            taskDao = db.downloadTaskDao(),
            storageManager = storageManager,
            moviesRepository = okRepo,
            nowMs = fakeNowMs,
            hasSufficientStorageProvider = storageCheck
        )
        assertEquals(1 to 1, resolvedForEp)
        assertNotNull(outcome1.task)
        assertEquals("https://cdn.example/s1e1_720p.mp4?expires=1760009999", outcome1.task!!.sourceUrl)
        assertEquals("720p", outcome1.task.qualityLabel)
        assertEquals(335_544_320L, outcome1.task.totalBytes)

        // 2. Insufficient storage fails cleanly without calling resolvePlayback or retrying
        fakeAvailableBytes = 10L * 1024L * 1024L
        val outcomeLowStorage = DeferredEpisodeResolver.resolveIfNeeded(
            task = task2,
            taskDao = db.downloadTaskDao(),
            storageManager = storageManager,
            moviesRepository = okRepo,
            nowMs = fakeNowMs,
            hasSufficientStorageProvider = storageCheck
        )
        assertNull(outcomeLowStorage.task)
        assertEquals(FailureCode.INSUFFICIENT_STORAGE, outcomeLowStorage.failureCode)
        assertFalse(outcomeLowStorage.retryable)

        // 3. Transient IOException during lazy resolve marks failure retryable so worker can retry cleanly
        fakeAvailableBytes = 8L * 1024L * 1024L * 1024L
        val transientRepo = fakeRepo(
            onResolvePlayback = { _, _, _, _ -> Result.failure(IOException("Connection reset")) }
        )
        val outcome2 = DeferredEpisodeResolver.resolveIfNeeded(
            task = task2,
            taskDao = db.downloadTaskDao(),
            storageManager = storageManager,
            moviesRepository = transientRepo,
            nowMs = fakeNowMs,
            hasSufficientStorageProvider = storageCheck
        )
        assertNull(outcome2.task)
        assertEquals(FailureCode.NETWORK_ERROR, outcome2.failureCode)
        assertTrue(outcome2.retryable)
    }

    @Test
    fun concurrencyPermits_serializeBatchEpisodesToOneWhileAllowingTwoStandaloneDownloads() = runTest {
        val activeBatchCount = AtomicInteger(0)
        val maxBatchConcurrent = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()

        withContext(Dispatchers.Default) {
            val batchJobs = (1..3).map {
                async {
                    DownloadWorker.withTaskConcurrencyPermit(batchId = "batch_abc") {
                        val cur = activeBatchCount.incrementAndGet()
                        maxBatchConcurrent.updateAndGet { prev -> maxOf(prev, cur) }
                        delay(30)
                        activeBatchCount.decrementAndGet()
                    }
                }
            }
            batchJobs.awaitAll()
        }
        assertEquals(1, maxBatchConcurrent.get())

        val activeStandalone = AtomicInteger(0)
        val bothInside = CompletableDeferred<Unit>()
        withContext(Dispatchers.Default) {
            val s1 = async {
                DownloadWorker.withTaskConcurrencyPermit(batchId = null) {
                    if (activeStandalone.incrementAndGet() == 2) bothInside.complete(Unit)
                    bothInside.await()
                    gate.await()
                    activeStandalone.decrementAndGet()
                }
            }
            val s2 = async {
                DownloadWorker.withTaskConcurrencyPermit(batchId = null) {
                    if (activeStandalone.incrementAndGet() == 2) bothInside.complete(Unit)
                    bothInside.await()
                    gate.await()
                    activeStandalone.decrementAndGet()
                }
            }
            bothInside.await()
            gate.complete(Unit)
            listOf(s1, s2).awaitAll()
        }
        assertEquals(0, activeStandalone.get())
    }

    @Test
    fun batchControlsAndRecovery_handlePauseResumeRetryCancelAndRestart() = runTest {
        val batchManager = createBatchManager()
        val scope = BulkDownloadScope(
            seasonNumber = 1,
            groupKey = "season_1",
            groupLabel = "Season 1",
            ctaLabel = "Download All Season 1",
            episodes = (1..3).map { BulkDownloadEpisodeTarget(it, "Ep $it") }
        )
        val preflight = batchManager.buildPreflight("moviebox", "s_ctrl", "Andor", null, scope, 720)
        val batchId = batchManager.enqueueBulkBatch(preflight)!!

        // Simulate 1 downloading + 1 queued + 1 failed before pause & recovery
        val tasks = db.downloadTaskDao().getTasksForBatch(batchId)
        db.downloadTaskDao().updateStatusAndStage(tasks[0].id, DownloadState.DOWNLOADING.name, DownloadStage.DOWNLOADING.name, null)
        db.downloadTaskDao().updateError(tasks[2].id, DownloadState.FAILED.name, FailureCode.NETWORK_ERROR.name, "Timeout", 1)
        batchManager.refreshBatchState(batchId)
        assertEquals(DownloadBatchState.RUNNING.name, db.downloadBatchDao().getBatchById(batchId)!!.state)

        // Pause skips completed/failed and pauses active/queued
        batchManager.pauseBatch(batchId)
        assertEquals(DownloadBatchState.PAUSED.name, db.downloadBatchDao().getBatchById(batchId)!!.state)

        // Resume puts paused back into queue
        batchManager.resumeBatch(batchId)
        assertEquals(DownloadBatchState.RUNNING.name, db.downloadBatchDao().getBatchById(batchId)!!.state)

        // Retry failed puts failed task back to QUEUED cleanly
        batchManager.retryFailedInBatch(batchId)
        assertEquals(DownloadState.QUEUED.name, db.downloadTaskDao().getEntityById(tasks[2].id)!!.status)

        // Simulate OS process death while task 0 was DOWNLOADING -> recoverInterruptedTasks resets to QUEUED
        db.downloadTaskDao().updateStatus(tasks[0].id, DownloadState.DOWNLOADING.name)
        db.downloadTaskDao().resetInterruptedTasksToQueued(fakeNowMs)
        batchManager.recoverInterruptedBatches()
        assertEquals(DownloadState.QUEUED.name, db.downloadTaskDao().getEntityById(tasks[0].id)!!.status)

        // Cancel stops everything
        batchManager.cancelBatch(batchId)
        assertEquals(DownloadBatchState.CANCELLED.name, db.downloadBatchDao().getBatchById(batchId)!!.state)
    }

    private fun fakeRepo(
        onGetDetails: suspend (String, String, Boolean) -> Result<MediaDetails> = { _, _, _ -> Result.failure(UnsupportedOperationException()) },
        onGetEpisodes: suspend (String, String, Int) -> Result<List<EpisodeItem>> = { _, _, _ -> Result.success(emptyList()) },
        onResolvePlayback: suspend (String, String, Int?, Int?) -> Result<PlaybackResolution> = { _, _, _, _ ->
            Result.success(PlaybackResolution.Unavailable("Unavailable", "none", "MovieBox"))
        }
    ): MoviesRepository {
        val okHttp = okhttp3.OkHttpClient()
        val real = com.laterbox.app.movies.data.repository.MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider(okHttp, "https://example.invalid"),
            tvMazeProvider = com.laterbox.app.movies.data.provider.TvMazeSeriesProvider(okHttp, "https://example.invalid"),
            tmdbProvider = com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider(okHttp, { "" }, "https://example.invalid"),
            useSampleFixturesOnlyProvider = { false },
            nowMs = { fakeNowMs }
        )
        return object : MoviesRepository by real {
            override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean) =
                onGetDetails(providerId, titleId, forceRefresh)

            override suspend fun getEpisodes(providerId: String, titleId: String, seasonNumber: Int) =
                onGetEpisodes(providerId, titleId, seasonNumber)

            override suspend fun resolvePlayback(
                providerId: String,
                titleId: String,
                seasonNumber: Int?,
                episodeNumber: Int?
            ) = onResolvePlayback(providerId, titleId, seasonNumber, episodeNumber)
        }
    }

    private suspend fun awaitCondition(predicate: () -> Boolean) {
        if (predicate()) return
        withContext(Dispatchers.Default) {
            repeat(80) {
                if (predicate()) return@withContext
                delay(25)
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BulkDownloadUiSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun downloadOptionsBottomSheet_showsScopedDownloadAllCtaForRegularSeasonAndOnePieceRange() {
        var requestedScope: String? = null
        var requestedEps: List<Int> = emptyList()

        val onePieceSummary = MovieTitleSummary(
            id = "op_1",
            providerId = "moviebox",
            kind = MediaKind.TV_SERIES,
            title = "One Piece",
            genres = listOf("Anime", "Adventure"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val onePieceEps = (1..200).map { ep ->
            EpisodeItem(id = "op_$ep", seasonNumber = 1, episodeNumber = ep, title = "Episode $ep")
        }

        composeRule.setContent {
            LaterboxTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    DownloadOptionsBottomSheet(
                        title = "One Piece",
                        kind = MediaKind.TV_SERIES,
                        sources = emptyList(),
                        subtitles = emptyList(),
                        isEnqueuing = false,
                        seriesSummary = onePieceSummary,
                        seasons = listOf(
                            SeasonSummary(
                                seasonNumber = 1,
                                episodeCount = 200,
                                availableEpisodes = (1..200).toList(),
                                availableResolutions = listOf(720, 480)
                            )
                        ),
                        selectedSeasonNumber = 1,
                        currentEpisodes = onePieceEps,
                        onSelectSource = {},
                        onDownloadBatch = { _, _, _ -> },
                        onRequestDownloadAll = { _, key, _, _, eps ->
                            requestedScope = key
                            requestedEps = eps
                        },
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("download_all_scope_button").assertIsDisplayed()
        composeRule.onNodeWithText("Download All Eps 1–100").assertIsDisplayed()

        // Switch to 101-200 range and confirm CTA updates to that range
        composeRule.onNodeWithTag("batch_one_piece_range_chip_range_101_200").performClick()
        composeRule.onNodeWithText("Download All Eps 101–200").assertIsDisplayed()
        composeRule.onNodeWithTag("download_all_scope_button").performClick()

        assertEquals(100, requestedEps.size)
        assertEquals(101, requestedEps.first())
        assertEquals(200, requestedEps.last())
        assertEquals("range_101_200", requestedScope)
    }

    @Test
    fun bulkDownloadPreflightDialog_displaysDedupeCountsStorageWarningAndConfirms() {
        var confirmed = false
        val preflight = BulkDownloadPreflight(
            scope = BulkDownloadScope(
                seasonNumber = 2,
                groupKey = "season_2",
                groupLabel = "Season 2",
                ctaLabel = "Download All Season 2",
                episodes = (1..8).map { BulkDownloadEpisodeTarget(it, "Ep $it") }
            ),
            providerId = "moviebox",
            titleId = "sev",
            seriesTitle = "Severance",
            artworkUrl = null,
            selectedQualityHeight = 720,
            qualityDisplayLabel = "720p",
            eligibleEpisodes = (1..8).map { BulkDownloadEpisodeTarget(it, "Ep $it") },
            alreadyDownloadedCount = 2,
            alreadyQueuedCount = 1,
            unavailableCount = 0,
            estimatedKnownBytes = 2_400_000_000L,
            knownSizeEpisodeCount = 8,
            availableStorageBytes = 8_000_000_000L,
            hasEnoughStorage = true,
            requiresWifiWarning = true
        )

        composeRule.setContent {
            LaterboxTheme {
                BulkDownloadPreflightDialog(
                    preflight = preflight,
                    onConfirm = { confirmed = true },
                    onDismiss = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bulk_download_preflight_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Download All Season 2").assertIsDisplayed()
        composeRule.onNodeWithText("• Already downloaded: 2 (skipped)").assertIsDisplayed()
        composeRule.onNodeWithText("• Already in queue: 1 (skipped)").assertIsDisplayed()
        composeRule.onNodeWithTag("bulk_download_confirm_button").performClick()
        assertTrue(confirmed)
    }
}
