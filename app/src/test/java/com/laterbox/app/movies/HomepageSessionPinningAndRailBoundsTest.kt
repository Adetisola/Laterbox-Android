package com.laterbox.app.movies

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.IntelligenceSurfaceScope
import com.laterbox.app.data.local.entity.TasteFacetType
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.local.RoomHomepageCompositionSnapshotStore
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.MovieBoxProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityState
import com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.HomepageLayoutState
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomepageSessionPinningAndRailBoundsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun createDb(context: Context): LaterboxDatabase =
        Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun TestScope.createPrefs(context: Context): UserPreferencesRepository {
        val ds = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "pin_test_${System.nanoTime()}.preferences_pb") }
        )
        return UserPreferencesRepository(context, ds)
    }

    private fun createBaseRepo(db: LaterboxDatabase): MoviesRepositoryImpl {
        val client = OkHttpClient()
        return MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(client, "http://127.0.0.1:9"),
            tvMazeProvider = TvMazeSeriesProvider(client, "http://127.0.0.1:9"),
            tmdbProvider = TmdbOptionalMoviesProvider(client, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1:9"),
            fixtureProvider = DevelopmentMoviesFixtureProvider(),
            movieBoxProvider = MovieBoxProvider(client, baseUrlProvider = { "http://127.0.0.1:9" }, retryDelayMs = 1L),
            useSampleFixturesOnlyProvider = { false },
            ioDispatcher = Dispatchers.Main.immediate,
            defaultDispatcher = Dispatchers.Main.immediate
        )
    }

    private fun catalogItems(count: Int): List<MovieTitleSummary> = (1..count).map { idx ->
        val genre = when (idx % 3) {
            0 -> "Action"
            1 -> "Thriller"
            else -> "Drama"
        }
        MovieTitleSummary(
            id = "title_$idx",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Sample Movie $idx",
            releaseYear = 2020 + (idx % 5),
            releaseDate = "${2020 + (idx % 5)}-04-12",
            addedAtMs = 1_720_000_000_000L + idx * 1_000L,
            rating = 7.0 + (idx % 3) * 0.6,
            genres = listOf(genre, "Mystery"),
            summary = "Suspenseful thriller investigation story #$idx.",
            posterUrl = "https://cdn.example/p$idx.jpg",
            backdropUrl = "https://cdn.example/b$idx.jpg",
            backdropWidth = 1920,
            backdropHeight = 1080,
            isPlayableHint = true,
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
    }

    private fun registerVm(store: ViewModelStore, vm: MoviesHomeViewModel): MoviesHomeViewModel {
        @Suppress("UNCHECKED_CAST")
        return ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
            }
        )["vm_${System.nanoTime()}", MoviesHomeViewModel::class.java]
    }

    private suspend fun awaitCondition(executor: ExecutorService, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000L
        while (System.currentTimeMillis() < deadline) {
            executor.submit {}.get()
            if (predicate()) return
            Thread.sleep(20L)
        }
        throw AssertionError("Condition not met within 10s")
    }

    @Test
    fun roomSnapshotRestoresCompleteHomepageOffline_andOutageNeverClearsPinnedFeed() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createDb(context)
        val prefs = createPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SnapshotPinWorker") }
        val store1 = ViewModelStore()
        val store2 = ViewModelStore()
        try {
            val catalog = catalogItems(20)
            val feed = MoviesHomeFeed(
                featuredBanners = catalog.take(3),
                sections = listOf(BrowseSection("sec_1", "Trending Now", null, SectionStyle.RAIL, catalog)),
                genres = listOf("All", "Action", "Thriller", "Drama")
            )
            val now = System.currentTimeMillis()
            db.intelligenceDao().upsertFacets(
                listOf(
                    UserTasteFacetEntity(
                        facetKey = "genre:thriller",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        displayLabel = "Thriller",
                        score = 0.92,
                        confidence = 0.90,
                        provenance = "Test",
                        evidenceSummary = "Test",
                        hasBehavioralEvidence = true,
                        firstObservedAtMs = now,
                        lastReinforcedAtMs = now
                    )
                )
            )
            val baseRepo = createBaseRepo(db)
            val availabilityFlow = MutableStateFlow(MovieBoxAvailabilityState(status = MovieBoxAvailabilityStatus.AVAILABLE))
            var failRemote = false
            val repo = object : MoviesRepository by baseRepo {
                override val movieBoxAvailability: StateFlow<MovieBoxAvailabilityState>
                    get() = availabilityFlow

                override suspend fun getCachedHomeFeedWithinStaleCeiling() = null

                override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> =
                    if (failRemote) Result.failure(IllegalStateException("Offline"))
                    else Result.success(feed)

                override suspend fun getCatalogue(
                    kind: MediaKind?,
                    page: Int,
                    pageSize: Int,
                    genre: String?,
                    sort: CatalogueSort,
                    country: String?,
                    year: String?
                ) = if (failRemote) {
                    Result.failure(IllegalStateException("Offline"))
                } else {
                    Result.success(CataloguePage(catalog, page, pageSize, catalog.size, false))
                }
            }
            val userRepo = UserUnderstandingRepository(db.intelligenceDao(), prefs)
            val snapshotStore = RoomHomepageCompositionSnapshotStore(db.intelligenceDao(), prefs)
            val installId = prefs.getOrCreateInstallId()
            assertTrue(installId.isNotBlank())

            // Session 1: Populate online and persist complete snapshot to Room
            val vm1 = registerVm(
                store1,
                MoviesHomeViewModel(
                    moviesRepository = repo,
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = userRepo,
                    homepageSnapshotStore = snapshotStore
                )
            )
            awaitCondition(executor) {
                vm1.homepageLayoutState.value == HomepageLayoutState.COMPLETE_LAYOUT_PINNED &&
                    vm1.uiState.value.personalizedForYouRail.isNotEmpty()
            }
            // Wait until Room snapshot row is persisted
            val activeScope = prefs.userPreferencesFlow.first().accountScope
            awaitCondition(executor) {
                var exists = false
                kotlinx.coroutines.runBlocking {
                    exists = db.intelligenceDao().getHomepageCompositionSnapshot(activeScope) != null
                }
                exists
            }

            // Picked for You must respect 8..10 bounds despite Hero dedup removing top 3 banners
            val pickedIds = vm1.uiState.value.personalizedForYouRail.map { it.item.id }
            assertTrue("Expected 8..10 items in Picked for You, got ${pickedIds.size}", pickedIds.size in 8..10)
            val heroIds = vm1.uiState.value.rankedHeroBanners.map { it.id }.toSet()
            assertTrue("Picked for You must not duplicate hero slides", pickedIds.none { it in heroIds })

            // MovieBoxAvailabilityStatus.UNAVAILABLE MUST NOT wipe the active pinned feed
            availabilityFlow.value = MovieBoxAvailabilityState(
                status = MovieBoxAvailabilityStatus.UNAVAILABLE,
                message = "Temporary outage"
            )
            advanceUntilIdle()
            assertNotNull("Feed must never be cleared on UNAVAILABLE", vm1.uiState.value.feed)
            assertEquals(HomepageLayoutState.COMPLETE_LAYOUT_PINNED, vm1.homepageLayoutState.value)

            // Failed explicit refresh MUST preserve pinned layout
            failRemote = true
            vm1.refresh()
            awaitCondition(executor) {
                !vm1.uiState.value.isRefreshing &&
                    vm1.homepageLayoutState.value == HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }
            assertNotNull(vm1.uiState.value.feed)
            assertEquals(pickedIds, vm1.uiState.value.personalizedForYouRail.map { it.item.id })

            // Session 2 (cold restart completely offline): restores full pinned homepage directly from Room!
            store1.clear()
            val vm2 = registerVm(
                store2,
                MoviesHomeViewModel(
                    moviesRepository = repo,
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = userRepo,
                    homepageSnapshotStore = snapshotStore
                )
            )
            awaitCondition(executor) {
                vm2.homepageLayoutState.value == HomepageLayoutState.COMPLETE_LAYOUT_PINNED &&
                    vm2.uiState.value.feed != null
            }
            assertEquals(pickedIds, vm2.uiState.value.personalizedForYouRail.map { it.item.id })
            assertEquals(heroIds, vm2.uiState.value.rankedHeroBanners.map { it.id }.toSet())
            assertFalse(vm2.uiState.value.isLoading)

            // Account scope change invalidates pinned layout & clears prior snapshot
            prefs.setSignedInAccount("user_new_42", "user42@example.com")
            awaitCondition(executor) {
                vm2.uiState.value.feed == null ||
                    vm2.homepageLayoutState.value != HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }
        } finally {
            store1.clear()
            store2.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            runCatching { executor.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
            db.close()
        }
    }
}
