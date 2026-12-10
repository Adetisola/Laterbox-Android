package com.laterbox.app.movies.ui

import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesDiscoveryShortcut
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchSearchAndOnePieceCheckpoint1Test {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeCatalogueMoviesRepository : MoviesRepository {
        val requestedSorts = mutableListOf<CatalogueSort>()

        override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> =
            Result.success(MoviesHomeFeed())

        override suspend fun getCatalogue(
            kind: MediaKind?,
            page: Int,
            pageSize: Int,
            genre: String?,
            sort: CatalogueSort,
            country: String?,
            year: String?
        ): Result<CataloguePage> {
            requestedSorts += sort
            return Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))
        }

        override suspend fun getGenres(): Result<List<String>> = Result.success(listOf("All", "Action", "Anime"))
        override suspend fun search(query: String, kind: MediaKind?, page: Int, pageSize: Int): Result<CataloguePage> =
            Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))
        override suspend fun getSuggestions(query: String, limit: Int): Result<List<SearchSuggestion>> =
            Result.success(emptyList())
        override suspend fun getDetails(providerId: String, titleId: String, forceRefresh: Boolean): Result<MediaDetails> =
            Result.failure(NoSuchElementException())
        override suspend fun getSeasons(providerId: String, seriesId: String): Result<List<SeasonSummary>> =
            Result.success(emptyList())
        override suspend fun getEpisodes(providerId: String, seriesId: String, seasonNumber: Int): Result<List<EpisodeItem>> =
            Result.success(emptyList())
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
        override fun observeWatchlist(): Flow<List<MovieTitleSummary>> = flowOf(emptyList())
        override fun observeIsInWatchlist(compositeId: String): Flow<Boolean> = flowOf(false)
        override suspend fun toggleWatchlist(item: MovieTitleSummary): Boolean = false
        override fun observeContinueWatching(limit: Int): Flow<List<WatchHistoryItem>> = flowOf(emptyList())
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
        override suspend fun recordSearchQuery(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
    }

    @Test
    fun watchSearch_defaultsToAllOnly_withoutAutoSelectingTopRated_andSupportsManualTopRatedToggle() = runTest {
        val repo = FakeCatalogueMoviesRepository()
        val vm = MoviesCatalogueViewModel(repo)

        // Fresh launch into Watch search (no sort/kind/genre/country args)
        vm.initialize(sessionKey = "search_session_1")
        advanceUntilIdle()

        val initial = vm.uiState.value
        assertNull("Default Watch search must not auto-select Top Rated shortcut", initial.activeShortcut)
        assertNull("Default kind must be All (null)", initial.selectedKind)
        assertEquals("All", initial.selectedGenre)
        assertEquals("All", initial.selectedCountry)
        assertEquals(CatalogueSort.POPULAR, initial.sort)
        assertEquals(CatalogueSort.POPULAR, repo.requestedSorts.last())

        // Manually selecting Top Rated sort activates TOP_RATED cleanly
        vm.selectSort(CatalogueSort.TOP_RATED)
        advanceUntilIdle()
        assertEquals(CatalogueSort.TOP_RATED, vm.uiState.value.sort)
        assertEquals(MoviesDiscoveryShortcut.TOP_RATED, vm.uiState.value.activeShortcut)
        assertEquals(CatalogueSort.TOP_RATED, repo.requestedSorts.last())

        // Re-opening Watch search in a new session resets back to All only
        vm.initialize(sessionKey = "search_session_2")
        advanceUntilIdle()
        assertNull(vm.uiState.value.activeShortcut)
        assertEquals(CatalogueSort.POPULAR, vm.uiState.value.sort)

        // Toggling TOP_RATED shortcut on and back off restores POPULAR
        vm.selectShortcut(MoviesDiscoveryShortcut.TOP_RATED)
        advanceUntilIdle()
        assertEquals(CatalogueSort.TOP_RATED, vm.uiState.value.sort)
        assertEquals(MoviesDiscoveryShortcut.TOP_RATED, vm.uiState.value.activeShortcut)

        vm.selectShortcut(MoviesDiscoveryShortcut.TOP_RATED)
        advanceUntilIdle()
        assertEquals(CatalogueSort.POPULAR, vm.uiState.value.sort)
        assertNull(vm.uiState.value.activeShortcut)
    }
}
