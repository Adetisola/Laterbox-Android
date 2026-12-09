package com.laterbox.app.movies

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.movies.data.download.SubtitleDownloadManager
import com.laterbox.app.movies.domain.model.AudioDubInfo
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.MoviePlayerViewModel
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UnifiedPlaybackParityTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeUnifiedMoviesRepository(
        var offlineMatch: OfflineMediaMatch? = null,
        var nextEpisodeOfflineMatch: OfflineMediaMatch? = null,
        var remoteResolutionResult: Result<PlaybackResolution> = Result.failure(RuntimeException("Offline")),
        var nextEpisodeRemoteResult: Result<PlaybackResolution> = Result.failure(RuntimeException("Offline")),
        var detailsResult: Result<MediaDetails> = Result.failure(RuntimeException("Offline")),
        var episodesResult: Result<List<EpisodeItem>> = Result.success(emptyList()),
        var subtitlesResult: Result<List<SubtitleTrack>> = Result.success(emptyList()),
        var dubResolveResult: Result<PlaybackResolution> = Result.failure(RuntimeException("Offline"))
    ) : MoviesRepository {
        var remotePlaybackCalls = 0

        override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> =
            Result.success(MoviesHomeFeed(emptyList(), emptyList(), emptyList()))

        override suspend fun getGenres(): Result<List<String>> = Result.success(emptyList())

        override suspend fun getSuggestions(
            query: String,
            limit: Int
        ): Result<List<com.laterbox.app.movies.domain.model.SearchSuggestion>> = Result.success(emptyList())

        override suspend fun getCatalogue(
            kind: MediaKind?,
            page: Int,
            pageSize: Int,
            genre: String?,
            sort: com.laterbox.app.movies.domain.model.CatalogueSort,
            country: String?,
            year: String?
        ) = Result.success(com.laterbox.app.movies.domain.model.CataloguePage(emptyList(), 1, 20, 0, false))

        override suspend fun search(
            query: String,
            kind: MediaKind?,
            page: Int,
            pageSize: Int
        ) = Result.success(com.laterbox.app.movies.domain.model.CataloguePage(emptyList(), 1, 20, 0, false))

        override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> =
            detailsResult

        override suspend fun getSeasons(providerId: String, seriesId: String): Result<List<SeasonSummary>> =
            Result.success(detailsResult.getOrNull()?.seasons.orEmpty())

        override suspend fun getEpisodes(providerId: String, seriesId: String, seasonNumber: Int): Result<List<EpisodeItem>> =
            episodesResult

        override suspend fun resolvePlayback(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Result<PlaybackResolution> {
            if (titleId == "dub_fr") return dubResolveResult
            if (seasonNumber == 1 && episodeNumber == 2) {
                nextEpisodeOfflineMatch?.let { m ->
                    return Result.success(
                        PlaybackResolution.Available(
                            title = "Test Series",
                            subtitleHeading = "S1 · E2",
                            sources = listOf(
                                PlaybackSource(
                                    id = "offline_${m.assetId}",
                                    url = "file:///tmp/ep2.mp4",
                                    format = "MP4",
                                    qualityLabel = "720p (Offline)",
                                    qualityHeight = 720,
                                    providerName = "Offline Library",
                                    isOfflineLocal = true
                                )
                            )
                        )
                    )
                }
                return nextEpisodeRemoteResult
            }
            offlineMatch?.let { m ->
                return Result.success(
                    PlaybackResolution.Available(
                        title = "Test Series",
                        subtitleHeading = "S1 · E1",
                        sources = listOf(
                            PlaybackSource(
                                id = "offline_${m.assetId}",
                                url = "file:///tmp/ep1.mp4",
                                format = "MP4",
                                qualityLabel = "720p (Offline)",
                                qualityHeight = 720,
                                providerName = "Offline Library",
                                isOfflineLocal = true
                            )
                        )
                    )
                )
            }
            return remoteResolutionResult
        }

        override suspend fun resolveRemotePlayback(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Result<PlaybackResolution> {
            remotePlaybackCalls++
            if (seasonNumber == 1 && episodeNumber == 2) return nextEpisodeRemoteResult
            return remoteResolutionResult
        }

        override suspend fun getSubtitles(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Result<List<SubtitleTrack>> = subtitlesResult

        override suspend fun findOfflineEpisodeAsset(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): OfflineMediaMatch? = when {
            seasonNumber == 1 && episodeNumber == 2 -> nextEpisodeOfflineMatch
            else -> offlineMatch
        }

        override fun observeWatchlist(): Flow<List<MovieTitleSummary>> = emptyFlow()
        override fun observeIsInWatchlist(compositeId: String): Flow<Boolean> = emptyFlow()
        override suspend fun toggleWatchlist(item: MovieTitleSummary): Boolean = false
        override fun observeContinueWatching(limit: Int): Flow<List<com.laterbox.app.movies.domain.model.WatchHistoryItem>> = emptyFlow()
        override suspend fun saveWatchProgress(
            item: MovieTitleSummary,
            positionMs: Long,
            durationMs: Long,
            seasonNumber: Int?,
            episodeNumber: Int?,
            episodeLabel: String?
        ) = Unit

        override suspend fun getSavedPositionMs(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Long = 0L

        override fun observeRecentSearches(limit: Int): Flow<List<String>> = emptyFlow()
        override suspend fun recordSearchQuery(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
    }

    private fun sampleDetails(): MediaDetails {
        val summary = MovieTitleSummary(
            id = "series_42",
            providerId = "moviebox",
            kind = MediaKind.TV_SERIES,
            title = "Chronicles",
            posterUrl = "https://cdn.example.com/poster.jpg",
            backdropUrl = "https://cdn.example.com/backdrop.jpg",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            isPlayableHint = true
        )
        return MediaDetails(
            summary = summary,
            fullDescription = "Synopsis",
            seasons = listOf(SeasonSummary(seasonNumber = 1, title = "Season 1", episodeCount = 6)),
            audioDubs = listOf(
                AudioDubInfo(language = "en", label = "English", referenceId = "series_42"),
                AudioDubInfo(language = "fr", label = "French", referenceId = "dub_fr")
            )
        )
    }

    private fun sampleRemoteSources(): List<PlaybackSource> = listOf(
        PlaybackSource(
            id = "remote_1080",
            url = "https://cdn.example.com/ep1_1080.mp4",
            format = "MP4",
            qualityLabel = "1080p",
            qualityHeight = 1080,
            sizeMb = 450.0,
            providerName = "MovieBox",
            isAuthorised = true,
            isOfflineLocal = false
        ),
        PlaybackSource(
            id = "remote_720",
            url = "https://cdn.example.com/ep1_720.mp4",
            format = "MP4",
            qualityLabel = "720p",
            qualityHeight = 720,
            sizeMb = 220.0,
            providerName = "MovieBox",
            isAuthorised = true,
            isOfflineLocal = false
        )
    )

    private fun sampleDownloadedAsset(sourceRef: String? = "moviebox|series_42|1|1|720p"): MediaAsset = MediaAsset(
        id = "asset_ep1",
        savedLinkId = null,
        sourcePlatform = "MovieBox",
        originalSourceUrl = "https://cdn.example.com/ep1_720.mp4",
        title = "Chronicles · S1 · E1 (720p)",
        mimeType = "video/mp4",
        mediaType = MediaType.VIDEO,
        localPath = "/tmp/ep1.mp4",
        exportedUri = null,
        fileSize = 220L * 1024L * 1024L,
        durationMs = 2_400_000L,
        width = 1280,
        height = 720,
        qualityLabel = "720p",
        checksum = "abc123",
        createdAt = 1_000L,
        sourceRef = sourceRef
    )

    @Test
    fun localLaunchAndContinueWatchingLaunch_shareIdenticalControlsAndNeverReplaceLocalSource() = runTest {
        val remoteSubs = listOf(
            SubtitleTrack(
                id = "sub_es",
                language = "Spanish",
                languageCode = "es",
                label = "Spanish",
                url = "https://cdn.example.com/ep1_es.vtt",
                format = "VTT"
            )
        )
        val repo = FakeUnifiedMoviesRepository(
            offlineMatch = OfflineMediaMatch(
                assetId = "asset_ep1",
                localPath = "/tmp/ep1.mp4",
                qualityLabel = "720p",
                fileSizeBytes = 220L * 1024L * 1024L,
                sourceRef = "moviebox|series_42|1|1|720p"
            ),
            remoteResolutionResult = Result.success(
                PlaybackResolution.Available(
                    title = "Chronicles",
                    sources = sampleRemoteSources(),
                    subtitles = remoteSubs
                )
            ),
            detailsResult = Result.success(sampleDetails()),
            episodesResult = Result.success(
                listOf(
                    EpisodeItem(
                        id = "ep_2",
                        seasonNumber = 1,
                        episodeNumber = 2,
                        title = "Second Dawn",
                        stillUrl = "https://cdn.example.com/ep2_thumb.jpg"
                    )
                )
            )
        )

        // 1. Launched from Downloads (LocalVideo)
        val vmFromDownloads = MoviePlayerViewModel(moviesRepository = repo)
        vmFromDownloads.loadLocalAsset(
            asset = sampleDownloadedAsset(),
            playbackUriString = "file:///tmp/ep1.mp4",
            displayTitle = "Chronicles · S1 · E1 (720p)"
        )
        advanceUntilIdle()

        // 2. Launched from Continue Watching (MovieStream)
        val vmFromContinueWatching = MoviePlayerViewModel(moviesRepository = repo)
        vmFromContinueWatching.load(
            providerId = "moviebox",
            titleId = "series_42",
            seasonNumber = 1,
            episodeNumber = 1
        )
        advanceUntilIdle()

        for (state in listOf(vmFromDownloads.uiState.value, vmFromContinueWatching.uiState.value)) {
            assertTrue("Active source must stay local", state.selectedSource?.isOfflineLocal == true)
            assertTrue("Playback must remain offline until user switches", state.isPlayingOffline)
            assertFalse("Laterbox download is not generic local video", state.isGenericLocalVideo)
            assertEquals("Remote qualities discovered", 2, state.remoteSources.size)
            assertEquals("Merged sources include local + 2 remote", 3, state.allQualitySources.size)
            assertEquals("Provider dubs populated", 2, state.availableDubs.size)
            assertEquals("Remote subtitles discovered", 1, state.remoteSubtitles.size)
            assertEquals(1 to 2, state.nextEpisodeTarget)
            assertEquals("Second Dawn", state.nextEpisodePreview?.title)
            assertEquals("https://cdn.example.com/ep2_thumb.jpg", state.nextEpisodePreview?.thumbnailUrl)
        }

        // Switching to a remote quality preserves timestamp
        val remote1080 = vmFromDownloads.uiState.value.remoteSources.first { it.qualityHeight == 1080 }
        vmFromDownloads.selectSource(remote1080, currentPositionMs = 45_000L)
        val switched = vmFromDownloads.uiState.value
        assertEquals("remote_1080", switched.selectedSource?.id)
        assertFalse(switched.isPlayingOffline)
        assertEquals(45_000L, switched.startPositionMs)
    }

    @Test
    fun offlineAudioDubSwitchAndUndownloadedNextEpisode_showNoticeWithoutInterruptingLocalPlayback() = runTest {
        val repo = FakeUnifiedMoviesRepository(
            remoteResolutionResult = Result.failure(RuntimeException("No internet")),
            nextEpisodeRemoteResult = Result.failure(RuntimeException("No internet")),
            detailsResult = Result.success(sampleDetails()),
            dubResolveResult = Result.failure(RuntimeException("No internet"))
        )
        val vm = MoviePlayerViewModel(moviesRepository = repo)
        vm.loadLocalAsset(
            asset = sampleDownloadedAsset(),
            playbackUriString = "file:///tmp/ep1.mp4",
            displayTitle = "Chronicles · S1 · E1 (720p)"
        )
        advanceUntilIdle()

        // Try switching to French dub while offline
        val frenchDub = vm.uiState.value.availableDubs.first { it.language == "fr" }
        vm.selectAudioDub(frenchDub, currentPositionMs = 30_000L)
        advanceUntilIdle()

        val afterDubAttempt = vm.uiState.value
        assertNull("Full-screen error must NOT appear while local file plays", afterDubAttempt.errorMessage)
        assertTrue("Local file must stay active", afterDubAttempt.selectedSource?.isOfflineLocal == true)
        assertNotNull("Clear offline notice expected", afterDubAttempt.playbackNoticeMessage)

        // Try advancing to undownloaded next episode while offline
        vm.clearPlaybackNotice()
        vm.playNextEpisode()
        advanceUntilIdle()

        val afterNextAttempt = vm.uiState.value
        assertNull("Full-screen error must NOT appear", afterNextAttempt.errorMessage)
        assertTrue("Local episode must stay active", afterNextAttempt.selectedSource?.isOfflineLocal == true)
        assertTrue(
            "Expected offline connection notice",
            afterNextAttempt.playbackNoticeMessage?.contains("Connect to the internet", ignoreCase = true) == true
        )
    }

    @Test
    fun downloadedNextEpisode_transitionsLocallyWithoutNetwork() = runTest {
        val repo = FakeUnifiedMoviesRepository(
            nextEpisodeOfflineMatch = OfflineMediaMatch(
                assetId = "asset_ep2",
                localPath = "/tmp/ep2.mp4",
                qualityLabel = "720p",
                fileSizeBytes = 210L * 1024L * 1024L,
                sourceRef = "moviebox|series_42|1|2|720p"
            ),
            remoteResolutionResult = Result.failure(RuntimeException("Offline")),
            detailsResult = Result.success(sampleDetails())
        )
        val vm = MoviePlayerViewModel(moviesRepository = repo)
        vm.loadLocalAsset(
            asset = sampleDownloadedAsset(),
            playbackUriString = "file:///tmp/ep1.mp4",
            displayTitle = "Chronicles · S1 · E1 (720p)"
        )
        advanceUntilIdle()

        var switchedLocalId: String? = null
        vm.playNextEpisode(onSwitchLocalAsset = { switchedLocalId = it })
        advanceUntilIdle()

        assertEquals("asset_ep2", switchedLocalId)
    }

    @Test
    fun subtitleDownloadInPlayer_mergesIntoAssetSidecarAndBecomesSelectableImmediately() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val subManager = SubtitleDownloadManager(context)
        val assetId = "asset_sub_test_${System.nanoTime()}"
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nHola mundo\n"))
        server.start()
        try {
            val remoteSub = SubtitleTrack(
                id = "sub_es",
                language = "Spanish",
                languageCode = "es",
                label = "Spanish",
                url = server.url("/ep1_es.vtt").toString(),
                format = "VTT"
            )
            val repo = FakeUnifiedMoviesRepository(
                remoteResolutionResult = Result.success(
                    PlaybackResolution.Available(
                        title = "Chronicles",
                        sources = sampleRemoteSources(),
                        subtitles = listOf(remoteSub)
                    )
                ),
                detailsResult = Result.success(sampleDetails())
            )
            val vm = MoviePlayerViewModel(
                moviesRepository = repo,
                subtitleDownloadManager = subManager
            )
            val asset = sampleDownloadedAsset().copy(id = assetId)
            vm.loadLocalAsset(
                asset = asset,
                playbackUriString = "file:///tmp/ep1.mp4",
                displayTitle = "Chronicles · S1 · E1 (720p)"
            )
            advanceUntilIdle()

            assertEquals(1, vm.uiState.value.remoteSubtitles.size)
            vm.downloadSubtitleTrack(remoteSub, currentPositionMs = 12_000L)
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                advanceUntilIdle()
                val s = vm.uiState.value
                if (s.selectedSubtitleTrack != null && s.downloadingSubtitleUrls.isEmpty()) break
                Thread.sleep(25L)
            }

            val afterDownload = vm.uiState.value
            val avail = afterDownload.resolution as PlaybackResolution.Available
            assertTrue("Downloaded subtitle must be local file URI (actual=${afterDownload.selectedSubtitleTrack?.url})", afterDownload.selectedSubtitleTrack?.url?.startsWith("file://") == true)
            assertTrue("Local subtitles list must include downloaded track", avail.subtitles.any { it.languageCode == "es" })
            assertTrue("Remote downloadable list must remove downloaded track", afterDownload.remoteSubtitles.isEmpty())
            assertTrue("Local playback must remain uninterrupted", afterDownload.selectedSource?.isOfflineLocal == true)
        } finally {
            subManager.deleteSubtitlesForAsset(assetId)
            server.shutdown()
        }
    }

    @Test
    fun genericLocalVideoWithoutLaterboxMetadata_playsCleanlyWithoutRemoteDiscovery() = runTest {
        val repo = FakeUnifiedMoviesRepository()
        val vm = MoviePlayerViewModel(moviesRepository = repo)
        vm.loadLocalAsset(
            asset = sampleDownloadedAsset(sourceRef = null),
            playbackUriString = "file:///tmp/camera_clip.mp4",
            displayTitle = "Camera Clip"
        )
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.isGenericLocalVideo)
        assertTrue(state.isPlayingOffline)
        assertEquals(0, repo.remotePlaybackCalls)
        assertTrue(state.remoteSources.isEmpty())
        assertNull(state.nextEpisodeTarget)
    }
}
