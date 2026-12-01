package com.laterbox.app.movies

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.backup.BackupManager
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.CollectionEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.LinkRepository
import com.laterbox.app.media.data.db.entity.DownloadedAssetEntity
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.CollectionMediaItem
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.LibrarySearchSuggestion
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.OfflineAvailabilityIndex
import com.laterbox.app.movies.domain.model.OfflineAvailabilityStatus
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.ui.ContinueWatchingCard
import com.laterbox.app.movies.ui.DownloadOptionsBottomSheet
import com.laterbox.app.movies.ui.MovieDetailScreen
import com.laterbox.app.movies.ui.MovieDetailUiState
import com.laterbox.app.movies.ui.MoviePlayerScreen
import com.laterbox.app.movies.ui.MoviePlayerUiState
import com.laterbox.app.movies.ui.MoviePosterCard
import com.laterbox.app.movies.ui.MoviesHeroCarousel
import com.laterbox.app.movies.ui.MoviesSearchSuggestionsDropdown
import com.laterbox.app.movies.ui.MoviesViewingHistoryScreen
import com.laterbox.app.ui.collections.CollectionDetailScreen
import com.laterbox.app.ui.collections.CollectionDetailUiState
import com.laterbox.app.ui.collections.CollectionDetailViewModel
import com.laterbox.app.ui.settings.SettingsViewModel
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineAvailabilityUnifiedTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun createInMemoryDb(context: Context): LaterboxDatabase =
        Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun TestScope.createIsolatedPrefs(context: Context): UserPreferencesRepository =
        UserPreferencesRepository(
            context = context,
            dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
                tempFolder.newFile("offline_unified_${System.nanoTime()}.preferences_pb")
            }
        )

    private fun assetEntity(
        id: String,
        sourceRef: String,
        localPath: String,
        contentCategory: String = "MOVIE",
        fileStatus: String = "AVAILABLE",
        qualityLabel: String = "720p"
    ): DownloadedAssetEntity = DownloadedAssetEntity(
        id = id,
        savedLinkId = null,
        sourcePlatform = "MovieBox",
        originalSourceUrl = "https://moviebox.example/video/$id.mp4",
        title = "Title $id",
        mimeType = "video/mp4",
        mediaType = "VIDEO",
        localPath = localPath,
        fileStatus = fileStatus,
        fileSize = 4096L,
        qualityLabel = qualityLabel,
        checksum = "chk_$id",
        createdAt = 10_000L,
        contentCategory = contentCategory,
        sourceRef = sourceRef
    )

    @Test
    fun offlineAvailabilityIndex_distinguishesMoviesEpisodesPartialAndCompleteSeries_andAliases() {
        val matches = listOf(
            OfflineMediaMatch(
                assetId = "a_movie",
                sourceRef = "moviebox|m_100|0|0|1080p",
                localPath = "/tmp/m100.mp4",
                qualityLabel = "1080p",
                fileSizeBytes = 1024L,
                canonicalId = "canon_movie_100",
                aliasTitleKeys = setOf("moviebox|m_100", "tmdb|90100")
            ),
            OfflineMediaMatch(
                assetId = "a_s1_e1",
                sourceRef = "moviebox|s_200|1|1|720p",
                localPath = "/tmp/s200_1_1.mp4",
                qualityLabel = "720p",
                fileSizeBytes = 1024L,
                seasonNumber = 1,
                episodeNumber = 1,
                canonicalId = "canon_series_200",
                aliasTitleKeys = setOf("moviebox|s_200", "tvmaze|555")
            ),
            OfflineMediaMatch(
                assetId = "a_s1_e2",
                sourceRef = "moviebox|s_200|1|2|720p",
                localPath = "/tmp/s200_1_2.mp4",
                qualityLabel = "720p",
                fileSizeBytes = 1024L,
                seasonNumber = 1,
                episodeNumber = 2,
                canonicalId = "canon_series_200",
                aliasTitleKeys = setOf("moviebox|s_200", "tvmaze|555")
            )
        )
        val index = OfflineAvailabilityIndex.from(matches)

        // Movie matched directly and by canonical/alias (never by display title!)
        val movieAvail = index.availabilityForTitle("moviebox", "m_100", kind = MediaKind.MOVIE)
        assertEquals(OfflineAvailabilityStatus.MOVIE_READY, movieAvail.status)
        assertEquals("Ready to watch", movieAvail.badgeText())
        assertTrue(index.hasMovieQuality("moviebox", "m_100", 1080))
        assertFalse(index.hasMovieQuality("moviebox", "m_100", 720))

        val aliasMovieAvail = index.availabilityForTitle(
            providerId = "tmdb",
            titleId = "90100",
            canonicalId = "canon_movie_100",
            kind = MediaKind.MOVIE
        )
        assertEquals(OfflineAvailabilityStatus.MOVIE_READY, aliasMovieAvail.status)

        // Different ID with same display title must NOT match
        assertEquals(
            OfflineAvailabilityStatus.NONE,
            index.availabilityForTitle("moviebox", "other_id", kind = MediaKind.MOVIE).status
        )

        // Partial series (2 of 10 episodes downloaded) must NOT report entire series ready
        val partialSeries = index.availabilityForTitle(
            providerId = "moviebox",
            titleId = "s_200",
            kind = MediaKind.TV_SERIES,
            knownTotalEpisodes = 10
        )
        assertEquals(OfflineAvailabilityStatus.SERIES_PARTIAL, partialSeries.status)
        assertFalse(partialSeries.isFullyReady)
        assertEquals("2/10 ready", partialSeries.badgeText())

        // Without total episode count known, still communicates partial episode count honestly
        val partialUnknownTotal = index.availabilityForTitle(
            providerId = "tvmaze",
            titleId = "555",
            canonicalId = "canon_series_200",
            kind = MediaKind.TV_SERIES
        )
        assertEquals(OfflineAvailabilityStatus.SERIES_PARTIAL, partialUnknownTotal.status)
        assertEquals("2 eps ready", partialUnknownTotal.badgeText())

        // Series with all 2 relevant episodes downloaded reports SERIES_COMPLETE
        val completeSeries = index.availabilityForTitle(
            providerId = "moviebox",
            titleId = "s_200",
            kind = MediaKind.TV_SERIES,
            knownTotalEpisodes = 2
        )
        assertEquals(OfflineAvailabilityStatus.SERIES_COMPLETE, completeSeries.status)
        assertTrue(completeSeries.isFullyReady)
        assertEquals("Ready to watch", completeSeries.badgeText())

        // Individual episodes vs non-downloaded episodes
        assertTrue(index.hasEpisode("moviebox", "s_200", 1, 1))
        assertTrue(index.hasEpisode("tvmaze", "555", 1, 2, canonicalId = "canon_series_200"))
        assertFalse(index.hasEpisode("moviebox", "s_200", 1, 3))
    }

    @Test
    fun repositoryAndViewModels_propagateReactiveOfflineUpdates_forMissingFilesAndDeletes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        try {
            val movieFile = tempFolder.newFile("dune_720.mp4").apply { writeText("video") }
            val missingFile = File(tempFolder.root, "does_not_exist.mp4")

            val client = OkHttpClient()
            val repo = MoviesRepositoryImpl(
                moviesDao = db.moviesDao(),
                internetArchiveProvider = InternetArchiveMoviesProvider(client, "http://127.0.0.1"),
                tvMazeProvider = TvMazeSeriesProvider(client, "http://127.0.0.1"),
                tmdbProvider = TmdbOptionalMoviesProvider(client, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
                fixtureProvider = DevelopmentMoviesFixtureProvider(),
                downloadedAssetDao = db.downloadedAssetDao(),
                localMediaUriResolver = { path -> File(path).takeIf { it.exists() }?.let { Uri.fromFile(it).toString() } }
            )

            // 1. Insert completed movie + unreachable file + in-progress + failed download
            db.downloadedAssetDao().insertAsset(
                assetEntity("ok_1", "moviebox|m_1|0|0|720p", movieFile.absolutePath, "MOVIE", "AVAILABLE")
            )
            db.downloadedAssetDao().insertAsset(
                assetEntity("missing_2", "moviebox|m_2|0|0|720p", missingFile.absolutePath, "MOVIE", "AVAILABLE")
            )
            db.downloadedAssetDao().insertAsset(
                assetEntity("pending_3", "moviebox|m_3|0|0|720p", movieFile.absolutePath, "MOVIE", "PENDING")
            )
            db.downloadedAssetDao().insertAsset(
                assetEntity("failed_4", "moviebox|m_4|0|0|720p", movieFile.absolutePath, "MOVIE", "FAILED")
            )

            val matches = repo.observeOfflineAvailability().first { it.isNotEmpty() }
            assertEquals(listOf("ok_1"), matches.map { it.assetId })

            // Record history, recent, and collection item for m_1
            val movieSummary = MovieTitleSummary(
                id = "m_1",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Dune",
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
            repo.markWatched(movieSummary, durationMs = 120_000L)
            repo.recordRecentlyViewed(movieSummary)
            val colId = db.collectionDao().insertCollection(CollectionEntity(name = "Offline Picks"))
            repo.addMediaToCollection(movieSummary, colId)

            val settingsVm = SettingsViewModel(
                userPreferencesRepository = prefs,
                backupManager = BackupManager(db),
                linkRepository = LinkRepository(db.savedLinkDao()),
                moviesRepository = repo
            )
            val colVm = CollectionDetailViewModel(
                linkRepository = LinkRepository(db.savedLinkDao()),
                moviesRepository = repo
            )
            colVm.setCollection(colId, "Offline Picks")

            val historyOffline = settingsVm.viewingHistoryUiState.first { !it.isLoading && it.offlineMatches.isNotEmpty() }
            assertEquals("ok_1", historyOffline.offlineMatches.single().assetId)

            val colOffline = colVm.uiState.first { !it.isLoading && it.offlineMatches.isNotEmpty() }
            assertEquals("ok_1", colOffline.offlineMatches.single().assetId)

            val suggestions = repo.searchLibrarySuggestions("Dune")
            assertTrue(suggestions.any { it.summary.id == "m_1" && it.offlineAvailability.isAnyReady })

            // Delete the local download record -> all observers emit empty automatically
            db.downloadedAssetDao().deleteAssetById("ok_1")

            val afterDeleteHistory = settingsVm.viewingHistoryUiState.first { it.offlineMatches.isEmpty() }
            assertTrue(afterDeleteHistory.offlineMatches.isEmpty())

            val afterDeleteCol = colVm.uiState.first { it.offlineMatches.isEmpty() }
            assertTrue(afterDeleteCol.offlineMatches.isEmpty())

            val suggestionsAfterDelete = repo.searchLibrarySuggestions("Dune")
            assertTrue(suggestionsAfterDelete.none { it.offlineAvailability.isAnyReady })
        } finally {
            db.close()
        }
    }

    @Test
    fun allUiSurfaces_renderConsistentReadyAndPartialWording_fromSharedIndex() {
        val movie = MovieTitleSummary(
            id = "m_10",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Inception",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val series = MovieTitleSummary(
            id = "s_20",
            providerId = "moviebox",
            kind = MediaKind.TV_SERIES,
            title = "Severance",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val matches = listOf(
            OfflineMediaMatch(
                assetId = "asset_m10",
                sourceRef = "moviebox|m_10|0|0|1080p",
                localPath = "/tmp/m10.mp4",
                qualityLabel = "1080p",
                fileSizeBytes = 2048L
            ),
            OfflineMediaMatch(
                assetId = "asset_s20_1_1",
                sourceRef = "moviebox|s_20|1|1|720p",
                localPath = "/tmp/s20_e1.mp4",
                qualityLabel = "720p",
                fileSizeBytes = 1024L,
                seasonNumber = 1,
                episodeNumber = 1
            )
        )
        val index = OfflineAvailabilityIndex.from(matches)

        val surfaceStepState = androidx.compose.runtime.mutableIntStateOf(0)
        composeTestRule.setContent {
            LaterboxTheme {
                when (surfaceStepState.intValue) {
                    0 -> androidx.compose.foundation.layout.Column {
                        MoviesHeroCarousel(
                            banners = listOf(movie),
                            watchlistIds = emptySet(),
                            onBannerClick = {},
                            onPlayClick = {},
                            onToggleWatchlist = {},
                            offlineLookup = index
                        )
                        Row {
                            MoviePosterCard(
                                item = movie,
                                onClick = {},
                                offlineAvailability = index.availabilityForTitle(movie),
                                width = 120.dp
                            )
                            MoviePosterCard(
                                item = series,
                                onClick = {},
                                offlineAvailability = index.availabilityForTitle(series, knownTotalEpisodes = 4),
                                width = 120.dp
                            )
                        }
                    }
                    1 -> androidx.compose.foundation.layout.Column {
                        ContinueWatchingCard(
                            item = WatchHistoryItem(
                                compositeId = "moviebox:m_10",
                                providerId = "moviebox",
                                titleId = "m_10",
                                kind = MediaKind.MOVIE,
                                title = "Inception",
                                positionMs = 1_000L,
                                durationMs = 10_000L,
                                lastWatchedAt = 5_000L
                            ),
                            onClick = {},
                            offlineAvailability = index.availabilityForTitle(movie)
                        )
                        MoviesSearchSuggestionsDropdown(
                            query = "inc",
                            suggestions = emptyList(),
                            recentSearches = emptyList(),
                            isLoading = false,
                            errorMessage = null,
                            containerTag = "test_search_box",
                            suggestionTagPrefix = "sug_",
                            onSuggestionClick = {},
                            onSubmitQuery = {},
                            onClearRecent = {},
                            librarySuggestions = listOf(
                                LibrarySearchSuggestion(
                                    summary = movie,
                                    sourceLabel = "Watchlist"
                                )
                            ),
                            offlineLookup = index
                        )
                    }
                    else -> CollectionDetailScreen(
                        uiState = CollectionDetailUiState(
                            collectionId = 1L,
                            collectionName = "Sci-Fi",
                            mediaItems = listOf(
                                CollectionMediaItem(
                                    collectionId = 1L,
                                    mediaKey = movie.stableMediaKey,
                                    summary = movie,
                                    addedAt = 1_000L
                                )
                            ),
                            offlineMatches = matches,
                            isLoading = false
                        ),
                        onBackClick = {},
                        onLinkClick = {},
                        onQuickOpenClick = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("hero_offline_badge_m_10", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ready to watch")))
            .assertContentDescriptionContains("Ready to watch offline")

        composeTestRule.onNodeWithTag("poster_offline_badge_m_10", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ready to watch")))

        composeTestRule.onNodeWithTag("poster_offline_badge_s_20", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("1/4 ready")))
            .assertContentDescriptionContains("1 of 4 episodes ready to watch offline")

        composeTestRule.runOnUiThread { surfaceStepState.intValue = 1 }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("continue_watching_offline_m_10", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ready to watch")))

        composeTestRule.onNodeWithTag("search_suggestion_offline_badge_m_10", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ready to watch")))

        composeTestRule.runOnUiThread { surfaceStepState.intValue = 2 }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("collection_media_offline_m_10", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ready to watch")))
    }

    @Test
    fun viewingHistoryDetailSheetAndPlayer_renderUnifiedReadyAndPartialBadges() {
        val movie = MovieTitleSummary(
            id = "m_10",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Inception",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val series = MovieTitleSummary(
            id = "s_20",
            providerId = "moviebox",
            kind = MediaKind.TV_SERIES,
            title = "Severance",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val matches = listOf(
            OfflineMediaMatch(
                assetId = "asset_m10",
                sourceRef = "moviebox|m_10|0|0|1080p",
                localPath = "/tmp/m10.mp4",
                qualityLabel = "1080p",
                fileSizeBytes = 2048L
            ),
            OfflineMediaMatch(
                assetId = "asset_s20_1_1",
                sourceRef = "moviebox|s_20|1|1|720p",
                localPath = "/tmp/s20_e1.mp4",
                qualityLabel = "720p",
                fileSizeBytes = 1024L,
                seasonNumber = 1,
                episodeNumber = 1
            )
        )

        val surfaceStepState = androidx.compose.runtime.mutableIntStateOf(0)
        composeTestRule.setContent {
            LaterboxTheme {
                when (surfaceStepState.intValue) {
                    0 -> MoviesViewingHistoryScreen(
                        items = listOf(
                            WatchHistoryItem(
                                compositeId = "moviebox:m_10",
                                providerId = "moviebox",
                                titleId = "m_10",
                                kind = MediaKind.MOVIE,
                                title = "Inception",
                                positionMs = 10_000L,
                                durationMs = 10_000L,
                                lastWatchedAt = 5_000L,
                                historyKey = "moviebox:m_10:0:0",
                                isCompleted = true
                            )
                        ),
                        recentlyViewed = listOf(movie),
                        offlineMatches = matches,
                        onBackClick = {},
                        onOpenDetail = { _, _ -> },
                        onOpenPlayer = { _, _, _, _ -> },
                        onDeleteItem = {},
                        onClearHistory = {}
                    )
                    1 -> MovieDetailScreen(
                        uiState = MovieDetailUiState(
                            isLoading = false,
                            details = MediaDetails(
                                summary = series,
                                seasons = listOf(SeasonSummary(1, "Season 1", episodeCount = 4))
                            ),
                            selectedSeasonNumber = 1,
                            episodes = listOf(
                                EpisodeItem("ep1", 1, 1, "Good News"),
                                EpisodeItem("ep2", 1, 2, "Half Loop")
                            ),
                            offlineMatches = matches
                        ),
                        onBackClick = {},
                        onRetry = {},
                        onPlayClick = { _, _ -> },
                        onToggleWatchlist = {},
                        onSelectSeason = {},
                        onOpenRelated = { _, _ -> },
                        onOpenExternalUrl = {}
                    )
                    2 -> DownloadOptionsBottomSheet(
                        title = "Inception",
                        kind = MediaKind.MOVIE,
                        sources = listOf(
                            PlaybackSource("src_1080", "https://example.com/1080.mp4", "MP4", "1080p", 1080, providerName = "MovieBox"),
                            PlaybackSource("src_720", "https://example.com/720.mp4", "MP4", "720p", 720, providerName = "MovieBox")
                        ),
                        subtitles = emptyList(),
                        seasons = emptyList(),
                        selectedSeasonNumber = null,
                        currentEpisodes = emptyList(),
                        seriesSummary = movie,
                        offlineMatches = matches,
                        onSelectSource = {},
                        onDownloadBatch = { _, _, _ -> },
                        onDismiss = {}
                    )
                    else -> MoviePlayerScreen(
                        uiState = MoviePlayerUiState(
                            isLoading = false,
                            summary = movie,
                            activeTitleId = movie.id,
                            isPlayingOffline = true,
                            resolution = PlaybackResolution.Available(
                                title = "Inception",
                                sources = listOf(PlaybackSource("src_1080", "/tmp/m10.mp4", "MP4", "1080p", 1080, providerName = "MovieBox")),
                                providerName = "MovieBox"
                            ),
                            selectedSource = PlaybackSource("src_1080", "/tmp/m10.mp4", "MP4", "1080p", 1080, providerName = "MovieBox")
                        ),
                        onBackClick = {},
                        onRetry = {},
                        onSelectSource = { _, _ -> },
                        onSelectSubtitle = { _, _ -> },
                        onSaveProgress = { _, _ -> },
                        onOpenExternalUrl = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("viewing_history_offline_moviebox:m_10:0:0", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ready to watch")))

        composeTestRule.runOnUiThread { surfaceStepState.intValue = 1 }
        composeTestRule.waitForIdle()

        // Partial series badge on Series detail must NOT claim whole series is ready
        composeTestRule.onNodeWithTag("detail_offline_ready_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("1/4 ready")))

        composeTestRule.onNodeWithTag("episode_offline_badge_1_1", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ready to watch")))

        composeTestRule.onNodeWithTag("episode_offline_badge_1_2", useUnmergedTree = true)
            .assertDoesNotExist()

        composeTestRule.runOnUiThread { surfaceStepState.intValue = 2 }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("download_quality_ready_src_1080", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ready to watch")))

        composeTestRule.runOnUiThread { surfaceStepState.intValue = 3 }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("player_offline_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Ready to watch", useUnmergedTree = true)
            .assertIsDisplayed()
    }
}
