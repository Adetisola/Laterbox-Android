package com.laterbox.app.perf

import com.laterbox.app.media.data.db.dao.DownloadedEpisodeReadStateDao
import com.laterbox.app.media.data.db.dao.MediaInspectionDao
import com.laterbox.app.media.data.db.entity.DownloadedEpisodeReadStateEntity
import com.laterbox.app.media.data.db.entity.DownloadedSeriesViewStateEntity
import com.laterbox.app.media.data.db.entity.MediaInspectionEntity
import com.laterbox.app.media.domain.model.DownloadState
import com.laterbox.app.media.domain.model.DownloadTask
import com.laterbox.app.media.domain.model.DownloadsFilterCategory
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.domain.repository.MediaRepository
import com.laterbox.app.media.ui.downloads.DownloadsViewModel
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.MoviePlayerViewModel
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackAndStartupOptimizationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun playerLoad_emitsPlayableSourceImmediatelyWithoutWaitingForSlowGetDetails() = runTest {
        val detailsGate = kotlinx.coroutines.CompletableDeferred<Result<MediaDetails>>()
        val targetSource = PlaybackSource(
            id = "src_720",
            url = "https://cdn.example.com/movie/720p.mp4",
            format = "mp4",
            qualityLabel = "720p",
            qualityHeight = 720,
            providerName = "Laterbox"
        )
        val resolution = PlaybackResolution.Available(
            title = "Fast Start Movie",
            sources = listOf(targetSource),
            subtitles = emptyList(),
            sourceBadge = com.laterbox.app.movies.domain.model.DataSourceBadge.LIVE_MOVIEBOX
        )
        val slowDetails = MediaDetails(
            summary = MovieTitleSummary(
                id = "t_100",
                providerId = "moviebox",
                kind = MediaKind.TV_SERIES,
                title = "Fast Start Movie (Full Metadata)",
                posterUrl = "https://image.tmdb.org/t/p/w500/poster.jpg"
            ),
            fullDescription = "Enriched synopsis arriving after stream start",
            seasons = listOf(SeasonSummary(seasonNumber = 1, episodeCount = 8)),
            relatedTitles = listOf(
                MovieTitleSummary(id = "rel_1", providerId = "moviebox", kind = MediaKind.MOVIE, title = "Related")
            )
        )

        val repo = createStubMoviesRepository(
            resolvePlaybackFn = { Result.success(resolution) },
            getDetailsFn = { detailsGate.await() }
        )

        val vm = MoviePlayerViewModel(moviesRepository = repo)
        val startNs = System.nanoTime()
        vm.load(providerId = "moviebox", titleId = "t_100", seasonNumber = 1, episodeNumber = 1)

        // Stream MUST become playable immediately even while getDetails() is still suspended on detailsGate!
        val readyState = kotlinx.coroutines.withTimeout(2_000L) {
            vm.uiState.first { !it.isLoading && it.selectedSource != null }
        }
        val streamReadyMs = (System.nanoTime() - startNs) / 1_000_000.0

        assertFalse("getDetails() must still be in-flight when stream becomes playable", detailsGate.isCompleted)
        assertEquals("https://cdn.example.com/movie/720p.mp4", readyState.selectedSource?.url)

        // Now complete getDetails() and verify non-blocking enrichment populates metadata & Up Next
        detailsGate.complete(Result.success(slowDetails))
        val enrichedState = kotlinx.coroutines.withTimeout(2_000L) {
            vm.uiState.first { it.seasons.isNotEmpty() && it.relatedTitles.isNotEmpty() }
        }
        assertEquals("Fast Start Movie (Full Metadata)", enrichedState.summary?.title)
        assertEquals(1, enrichedState.seasons.size)
        assertEquals(1, enrichedState.relatedTitles.size)
        assertNotNull(enrichedState.nextEpisodePreview)

        println(
            "BENCHMARK_PLAYER_FAST_START | streamReadyWhileDetailsPending=true | streamReadyMs=%.2f".format(
                streamReadyMs
            )
        )
    }

    @Test
    fun downloadsDockBadges_doNotSubscribeToHeavyDownloadsUiStateQueries() = runTest {
        val assetQueryCount = AtomicInteger(0)
        val storageQueryCount = AtomicInteger(0)
        val inspectionQueryCount = AtomicInteger(0)

        val queueFlow = MutableStateFlow(
            listOf(
                DownloadTask(
                    id = "task_1",
                    savedLinkId = 1L,
                    sourceUrl = "https://example.com/v.mp4",
                    sourcePlatform = "direct",
                    candidateId = null,
                    formatSelector = null,
                    mediaType = MediaType.VIDEO,
                    qualityLabel = "720p",
                    title = "Active Video",
                    assetId = null,
                    status = DownloadState.DOWNLOADING,
                    progress = 25,
                    downloadedBytes = 1024L,
                    totalBytes = 4096L,
                    createdAt = 1_000L,
                    updatedAt = 1_000L
                )
            )
        )
        val epStatesFlow = MutableStateFlow(
            listOf(
                DownloadedEpisodeReadStateEntity(
                    episodeKey = "moviebox:100:S1:E1",
                    seriesKey = "moviebox:100",
                    seasonNumber = 1,
                    episodeNumber = 1,
                    latestDownloadAtMs = 1_000L,
                    openedAtMs = null
                )
            )
        )

        val mediaRepo = createStubMediaRepository(
            queueFlow = queueFlow,
            onFilterAssets = { assetQueryCount.incrementAndGet() },
            onStorageBreakdown = { storageQueryCount.incrementAndGet() }
        )
        val inspectionDao = createStubInspectionDao(
            onCompletedInspections = { inspectionQueryCount.incrementAndGet() }
        )
        val readStateDao = createStubEpisodeReadStateDao(epStatesFlow)

        val vm = DownloadsViewModel(
            mediaRepository = mediaRepo,
            inspectionDao = inspectionDao,
            episodeReadStateDao = readStateDao
        )

        val activeCount = vm.activeDownloadsCount.first { it == 1 }
        val hasNew = vm.hasNewEpisodes.first { it }

        assertEquals(1, activeCount)
        assertTrue(hasNew)
        assertEquals("Dock badge must not trigger asset filtering query", 0, assetQueryCount.get())
        assertEquals("Dock badge must not trigger storage breakdown query", 0, storageQueryCount.get())
        assertEquals("Dock badge must not trigger inspection JSON query", 0, inspectionQueryCount.get())

        // Update queue to completed and verify reactive update
        queueFlow.value = emptyList()
        assertEquals(0, vm.activeDownloadsCount.first { it == 0 })
        epStatesFlow.value = listOf(
            DownloadedEpisodeReadStateEntity(
                episodeKey = "moviebox:100:S1:E1",
                seriesKey = "moviebox:100",
                seasonNumber = 1,
                episodeNumber = 1,
                latestDownloadAtMs = 1_000L,
                openedAtMs = 2_000L
            )
        )
        assertFalse(vm.hasNewEpisodes.first { !it })

        println(
            "BENCHMARK_COLD_START_DOCK_BADGES | assetQueries=${assetQueryCount.get()} " +
                "storageQueries=${storageQueryCount.get()} inspectionQueries=${inspectionQueryCount.get()}"
        )
    }

    private fun createStubMoviesRepository(
        resolvePlaybackFn: suspend () -> Result<PlaybackResolution>,
        getDetailsFn: suspend () -> Result<MediaDetails>
    ): MoviesRepository {
        val fallbackProxy = Proxy.newProxyInstance(
            MoviesRepository::class.java.classLoader,
            arrayOf(MoviesRepository::class.java)
        ) { _, method, _ ->
            when (method.returnType) {
                Flow::class.java -> emptyFlow<Any>()
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as MoviesRepository

        return object : MoviesRepository by fallbackProxy {
            override suspend fun resolvePlayback(
                providerId: String,
                titleId: String,
                seasonNumber: Int?,
                episodeNumber: Int?
            ): Result<PlaybackResolution> = resolvePlaybackFn()

            override suspend fun getDetails(
                providerId: String,
                titleId: String,
                forceRefresh: Boolean
            ): Result<MediaDetails> = getDetailsFn()

            override suspend fun getCachedDetailsFast(
                providerId: String,
                titleId: String
            ): com.laterbox.app.movies.domain.repository.CachedDetailsSnapshot? = null

            override suspend fun getSeriesPreferences(
                providerId: String,
                titleId: String
            ): com.laterbox.app.movies.domain.model.SeriesPreferences? = null

            override suspend fun findOfflineEpisodeAsset(
                providerId: String,
                titleId: String,
                seasonNumber: Int?,
                episodeNumber: Int?
            ): com.laterbox.app.movies.domain.model.OfflineMediaMatch? = null

            override fun observePlaybackReaction(
                providerId: String,
                titleId: String,
                seasonNumber: Int?,
                episodeNumber: Int?
            ): Flow<com.laterbox.app.data.local.entity.TitleReaction?> = flowOf(null)

            override suspend fun getEpisodes(
                providerId: String,
                seriesId: String,
                seasonNumber: Int
            ): Result<List<com.laterbox.app.movies.domain.model.EpisodeItem>> = Result.success(emptyList())
        }
    }

    private fun createStubMediaRepository(
        queueFlow: Flow<List<DownloadTask>>,
        onFilterAssets: () -> Unit,
        onStorageBreakdown: () -> Unit
    ): MediaRepository {
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "getQueueTasks" -> queueFlow
                "filterAssetsByCategory" -> {
                    kotlinx.coroutines.flow.flow<List<MediaAsset>> {
                        onFilterAssets()
                        emit(emptyList())
                    }
                }
                "getStorageBreakdown" -> {
                    kotlinx.coroutines.flow.flow<Map<MediaType, Long>> {
                        onStorageBreakdown()
                        emit(emptyMap())
                    }
                }
                else -> emptyFlow<Any>()
            }
        }
        return Proxy.newProxyInstance(
            MediaRepository::class.java.classLoader,
            arrayOf(MediaRepository::class.java),
            handler
        ) as MediaRepository
    }

    private fun createStubInspectionDao(
        onCompletedInspections: () -> Unit
    ): MediaInspectionDao {
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "getCompletedInspections" -> kotlinx.coroutines.flow.flow<List<MediaInspectionEntity>> {
                    onCompletedInspections()
                    emit(emptyList())
                }
                else -> emptyFlow<Any>()
            }
        }
        return Proxy.newProxyInstance(
            MediaInspectionDao::class.java.classLoader,
            arrayOf(MediaInspectionDao::class.java),
            handler
        ) as MediaInspectionDao
    }

    private fun createStubEpisodeReadStateDao(
        epStatesFlow: Flow<List<DownloadedEpisodeReadStateEntity>>
    ): DownloadedEpisodeReadStateDao {
        val handler = java.lang.reflect.InvocationHandler { _, method, _ ->
            when (method.name) {
                "observeAllEpisodeStates" -> epStatesFlow
                "observeAllSeriesViewStates" -> flowOf(emptyList<DownloadedSeriesViewStateEntity>())
                else -> emptyFlow<Any>()
            }
        }
        return Proxy.newProxyInstance(
            DownloadedEpisodeReadStateDao::class.java.classLoader,
            arrayOf(DownloadedEpisodeReadStateDao::class.java),
            handler
        ) as DownloadedEpisodeReadStateDao
    }
}
