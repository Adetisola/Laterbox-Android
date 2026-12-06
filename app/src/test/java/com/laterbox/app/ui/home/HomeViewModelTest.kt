package com.laterbox.app.ui.home

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.TitleFeedbackEntity
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.data.repository.LinkRepository
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.SearchSuggestion
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: LaterboxDatabase
    private lateinit var linkRepository: LinkRepository
    private lateinit var collectionRepository: CollectionRepository

    private class FakeMoviesRepository : MoviesRepository {
        val watchlistFlow = MutableStateFlow<List<MovieTitleSummary>>(emptyList())
        val continueWatchingFlow = MutableStateFlow<List<WatchHistoryItem>>(emptyList())
        val historyFlow = MutableStateFlow<List<WatchHistoryItem>>(emptyList())
        val feedbackFlow = MutableStateFlow<List<TitleFeedbackEntity>>(emptyList())

        override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> = Result.success(MoviesHomeFeed())
        override suspend fun getCatalogue(
            kind: MediaKind?,
            page: Int,
            pageSize: Int,
            genre: String?,
            sort: CatalogueSort,
            country: String?,
            year: String?
        ): Result<CataloguePage> = Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))

        override suspend fun getGenres(): Result<List<String>> = Result.success(emptyList())
        override suspend fun search(query: String, kind: MediaKind?, page: Int, pageSize: Int): Result<CataloguePage> =
            Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))

        override suspend fun getSuggestions(query: String, limit: Int): Result<List<SearchSuggestion>> = Result.success(emptyList())
        override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> =
            Result.failure(NoSuchElementException())

        override suspend fun getSeasons(providerId: String, seriesId: String): Result<List<SeasonSummary>> = Result.success(emptyList())
        override suspend fun getEpisodes(providerId: String, seriesId: String, seasonNumber: Int): Result<List<EpisodeItem>> = Result.success(emptyList())
        override suspend fun resolvePlayback(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Result<PlaybackResolution> = Result.success(PlaybackResolution.Unavailable("test", "test", providerId))

        override suspend fun getSubtitles(
            providerId: String,
            titleId: String,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): Result<List<SubtitleTrack>> = Result.success(emptyList())

        override fun observeWatchlist(): Flow<List<MovieTitleSummary>> = watchlistFlow
        override fun observeIsInWatchlist(compositeId: String): Flow<Boolean> = flowOf(false)
        override suspend fun toggleWatchlist(item: MovieTitleSummary): Boolean = false
        override fun observeContinueWatching(limit: Int): Flow<List<WatchHistoryItem>> = continueWatchingFlow
        override fun observeViewingHistory(limit: Int): Flow<List<WatchHistoryItem>> = historyFlow
        override fun observeAllTitleFeedback(): Flow<List<TitleFeedbackEntity>> = feedbackFlow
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

        override fun observeRecentSearches(limit: Int): Flow<List<String>> = flowOf(emptyList())
        override fun observeActiveViewingReminders(): Flow<List<com.laterbox.app.movies.domain.model.ViewingReminderItem>> = flowOf(emptyList())
        override suspend fun recordSearchQuery(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directExecutor = Executor { runnable -> runnable.run() }
        database = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(directExecutor)
            .setTransactionExecutor(directExecutor)
            .build()
        linkRepository = LinkRepository(database.savedLinkDao())
        collectionRepository = CollectionRepository(database.collectionDao())
    }

    private fun kotlinx.coroutines.test.TestScope.createIsolatedPrefs(): UserPreferencesRepository {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            tempFolder.newFile("home_prefs_${System.nanoTime()}.preferences_pb")
        }
        return UserPreferencesRepository(context, ds)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun freshInstall_showsWelcomeSheetOnce_andExistingLibraryAutoMigratesSafely() = runTest {
        val preferencesRepository = createIsolatedPrefs()
        val fakeMovies = FakeMoviesRepository()
        val vm = HomeViewModel(
            linkRepository = linkRepository,
            moviesRepository = fakeMovies,
            collectionRepository = collectionRepository,
            userPreferencesRepository = preferencesRepository
        )

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading) state = awaitItem()
            assertTrue(state.shouldShowWelcomeSheet)
            assertTrue(state.isFirstRunEmpty)

            // Returning user already has a saved link -> migration guard silently marks onboarding complete without blocking
            linkRepository.saveLink(originalUrl = "https://example.com/returning-user")
            state = awaitItem()
            while (state.totalInboxCount == 0) state = awaitItem()
            assertFalse(state.shouldShowWelcomeSheet)
            assertTrue(state.hasCompletedOnboarding)
            cancelAndIgnoreRemainingEvents()
        }

        val persisted = preferencesRepository.userPreferences.first { it.hasCompletedOnboarding }
        assertTrue(persisted.hasCompletedOnboarding)
    }

    @Test
    fun watchPicks_excludesDislikedAndAlreadyContinueWatchingTitles() = runTest {
        val preferencesRepository = createIsolatedPrefs()
        preferencesRepository.setHasCompletedOnboarding(true)
        val fakeMovies = FakeMoviesRepository()
        val continueMovie = WatchHistoryItem(
            compositeId = "moviebox:c1",
            providerId = "moviebox",
            titleId = "c1",
            kind = MediaKind.MOVIE,
            title = "Active Title",
            positionMs = 120_000L,
            durationMs = 1_200_000L,
            lastWatchedAt = 10_000L
        )
        fakeMovies.continueWatchingFlow.value = listOf(continueMovie)
        fakeMovies.watchlistFlow.value = listOf(
            MovieTitleSummary(id = "c1", providerId = "moviebox", kind = MediaKind.MOVIE, title = "Active Title", sourceBadge = DataSourceBadge.LIVE_MOVIEBOX),
            MovieTitleSummary(id = "d1", providerId = "moviebox", kind = MediaKind.MOVIE, title = "Disliked Movie", sourceBadge = DataSourceBadge.LIVE_MOVIEBOX),
            MovieTitleSummary(id = "ok1", providerId = "moviebox", kind = MediaKind.MOVIE, title = "Good Watchlist Pick", sourceBadge = DataSourceBadge.LIVE_MOVIEBOX)
        )
        fakeMovies.feedbackFlow.value = listOf(
            TitleFeedbackEntity(
                mediaKey = "moviebox:d1",
                compositeId = "moviebox:d1",
                providerId = "moviebox",
                titleId = "d1",
                kind = MediaKind.MOVIE.wireValue,
                title = "Disliked Movie",
                reaction = TitleReaction.DISLIKE.name,
                updatedAtMs = 5000L
            )
        )

        val vm = HomeViewModel(
            linkRepository = linkRepository,
            moviesRepository = fakeMovies,
            collectionRepository = collectionRepository,
            userPreferencesRepository = preferencesRepository
        )

        vm.uiState.test {
            var state = awaitItem()
            while (state.isLoading || state.watchPicks.isEmpty()) state = awaitItem()

            assertEquals(listOf("Active Title"), state.continueWatching.map { it.title })
            assertEquals(listOf("Good Watchlist Pick"), state.watchPicks.map { it.title })

            cancelAndIgnoreRemainingEvents()
        }
    }
}
