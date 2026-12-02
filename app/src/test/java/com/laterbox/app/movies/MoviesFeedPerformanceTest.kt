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
import com.laterbox.app.movies.data.local.MoviesCacheJsonCodec
import com.laterbox.app.movies.data.local.entity.MovieCacheEntryEntity
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.repository.CachedHomeFeedSnapshot
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoviesFeedPerformanceTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun TestScope.createIsolatedPrefs(context: Context): UserPreferencesRepository =
        UserPreferencesRepository(
            context = context,
            dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
                tempFolder.newFile("perf_prefs_${System.nanoTime()}.preferences_pb")
            }
        )

    private class CountingDispatcher(
        private val delegate: CoroutineDispatcher
    ) : CoroutineDispatcher() {
        val dispatchCount = AtomicInteger(0)
        val threadsUsed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatchCount.incrementAndGet()
            delegate.dispatch(context) {
                threadsUsed.add(Thread.currentThread().name)
                block.run()
            }
        }
    }

    private fun createBaseRepo(db: LaterboxDatabase): MoviesRepositoryImpl {
        val client = OkHttpClient()
        return MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(client, "http://127.0.0.1"),
            tvMazeProvider = TvMazeSeriesProvider(client, "http://127.0.0.1"),
            tmdbProvider = TmdbOptionalMoviesProvider(client, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
            fixtureProvider = DevelopmentMoviesFixtureProvider(),
            movieBoxProvider = com.laterbox.app.movies.data.provider.MovieBoxProvider(
                okHttpClient = client,
                baseUrlProvider = { "http://127.0.0.1" }
            ),
            nowMs = { 5_000L }
        )
    }

    private fun stubRepo(
        db: LaterboxDatabase,
        cachedFeed: CachedHomeFeedSnapshot? = null,
        onGetHome: suspend (Boolean) -> Result<MoviesHomeFeed>
    ): MoviesRepository {
        val base = createBaseRepo(db)
        return object : MoviesRepository by base {
            override suspend fun getCachedHomeFeedWithinStaleCeiling(): CachedHomeFeedSnapshot? = cachedFeed
            override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> = onGetHome(forceRefresh)
            override suspend fun getCatalogue(
                kind: MediaKind?, page: Int, pageSize: Int, genre: String?,
                sort: CatalogueSort, country: String?, year: String?
            ): Result<CataloguePage> = Result.success(CataloguePage(emptyList(), page, pageSize, 0, false))
        }
    }

    @Test
    fun cachedAndFreshPaths_runDiscoveryComputationOnComputeDispatcherNotMain() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = createIsolatedPrefs(context)
        val directExecutor = java.util.concurrent.Executor { it.run() }
        val db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(directExecutor)
            .setTransactionExecutor(directExecutor)
            .build()
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "MoviesDiscoveryWorker") }
        val countingDispatcher = CountingDispatcher(executor.asCoroutineDispatcher())

        val cachedMovie = MovieTitleSummary(
            id = "cached_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Cached Arrival",
            genres = listOf("Sci-Fi"),
            language = "English",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val freshMovie = MovieTitleSummary(
            id = "fresh_2",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Fresh Interstellar",
            genres = listOf("Sci-Fi"),
            language = "Korean",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val staleCachedFeed = MoviesHomeFeed(
            featuredBanners = listOf(cachedMovie),
            sections = listOf(BrowseSection("s1", "Cached Rail", null, SectionStyle.RAIL, listOf(cachedMovie))),
            genres = listOf("All", "Sci-Fi")
        )
        val liveFeed = MoviesHomeFeed(
            featuredBanners = listOf(freshMovie),
            sections = listOf(BrowseSection("s2", "Live Rail", null, SectionStyle.RAIL, listOf(freshMovie))),
            genres = listOf("All", "Sci-Fi")
        )
        val liveGate = CompletableDeferred<MoviesHomeFeed>()
        val repo = stubRepo(
            db = db,
            cachedFeed = CachedHomeFeedSnapshot(feed = staleCachedFeed, isStale = true),
            onGetHome = { Result.success(liveGate.await()) }
        )

        val vmStore = ViewModelStore()
        try {
            val vm = MoviesHomeViewModel(
                moviesRepository = repo,
                userPreferencesRepository = prefs,
                computeDispatcher = countingDispatcher
            )
            @Suppress("UNCHECKED_CAST")
            ViewModelProvider(
                vmStore,
                object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
                }
            )["test_vm", MoviesHomeViewModel::class.java]

            // Wait until stale cached feed is painted (before liveGate completes)
            val cachedState = vm.uiState.first { it.feed?.featuredBanners?.firstOrNull()?.id == "cached_1" }
            assertTrue("Expected computeDispatcher usage for cached discovery", countingDispatcher.dispatchCount.get() >= 1)
            assertTrue(countingDispatcher.threadsUsed.any { it.contains("MoviesDiscoveryWorker") })
            assertTrue(cachedState.isRefreshing)

            val dispatchesAfterCache = countingDispatcher.dispatchCount.get()
            liveGate.complete(liveFeed)
            val liveState = vm.uiState.first { it.feed?.featuredBanners?.firstOrNull()?.id == "fresh_2" && !it.isRefreshing }
            assertTrue(
                "Expected computeDispatcher usage for live discovery",
                countingDispatcher.dispatchCount.get() > dispatchesAfterCache
            )
            assertTrue(
                "Expected Korean in ${liveState.availableLanguages}, feed=${liveState.feed?.featuredBanners?.map { it.id to it.language }}",
                "Korean" in liveState.availableLanguages
            )
        } finally {
            vmStore.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            runCatching { executor.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
            db.close()
        }
    }

    @Test
    fun libraryOnlyFacetUpdates_doNotTriggerRedundantMoviesDiscoveryRecomputation() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = createIsolatedPrefs(context)
        val directExecutor = java.util.concurrent.Executor { it.run() }
        val db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(directExecutor)
            .setTransactionExecutor(directExecutor)
            .build()
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "MoviesSignatureWorker") }
        val countingDispatcher = CountingDispatcher(executor.asCoroutineDispatcher())
        val vmStore = ViewModelStore()

        try {
            val userRepo = UserUnderstandingRepository(
                intelligenceDao = db.intelligenceDao(),
                userPreferencesRepository = prefs
            )
            val movie = MovieTitleSummary(
                id = "m1",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Blade Runner",
                genres = listOf("Sci-Fi"),
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
            val repo = stubRepo(
                db = db,
                onGetHome = {
                    Result.success(
                        MoviesHomeFeed(
                            featuredBanners = listOf(movie),
                            sections = listOf(BrowseSection("s1", "Sci-Fi", null, SectionStyle.RAIL, listOf(movie))),
                            genres = listOf("All", "Sci-Fi")
                        )
                    )
                }
            )
            val vm = MoviesHomeViewModel(
                moviesRepository = repo,
                userPreferencesRepository = prefs,
                computeDispatcher = countingDispatcher,
                userUnderstandingRepository = userRepo
            )
            @Suppress("UNCHECKED_CAST")
            ViewModelProvider(
                vmStore,
                object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
                }
            )["test_vm", MoviesHomeViewModel::class.java]
            vm.uiState.first {
                it.feed != null &&
                    !it.isLoading &&
                    it.homepageLayoutState == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }
            advanceUntilIdle()

            val baselineDispatches = countingDispatcher.dispatchCount.get()

            // Insert multiple Library-only facets rapidly: signature for Movies remains unchanged.
            db.intelligenceDao().upsertFacets(
                listOf(
                    UserTasteFacetEntity(
                        facetKey = "topic:systems_engineering",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.LIBRARY.name,
                        displayLabel = "Systems Engineering",
                        score = 0.9,
                        confidence = 0.85,
                        provenance = "Saved articles",
                        evidenceSummary = "Read 4 systems docs",
                        firstObservedAtMs = 1_000L,
                        lastReinforcedAtMs = 2_000L
                    ),
                    UserTasteFacetEntity(
                        facetKey = "topic:rust_compilers",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.LIBRARY.name,
                        displayLabel = "Rust Compilers",
                        score = 0.8,
                        confidence = 0.8,
                        provenance = "Saved articles",
                        evidenceSummary = "Read 3 compiler docs",
                        firstObservedAtMs = 1_000L,
                        lastReinforcedAtMs = 2_500L
                    )
                )
            )
            advanceUntilIdle()

            val afterDispatches = countingDispatcher.dispatchCount.get()
            assertEquals(
                "Expected Library-only facet updates to cause zero discovery recomputation dispatches",
                baselineDispatches,
                afterDispatches
            )
        } finally {
            vmStore.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            runCatching { executor.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
            db.close()
        }
    }

    @Test
    fun staleLoadHomeResult_cannotOverwriteNewerRefreshFeed() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = createIsolatedPrefs(context)
        val db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val oldGate = CompletableDeferred<MoviesHomeFeed>()
        val newGate = CompletableDeferred<MoviesHomeFeed>()
        var callNum = 0

        val oldMovie = MovieTitleSummary(
            id = "old_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Old Stale Movie",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val newMovie = MovieTitleSummary(
            id = "new_2",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "New Fresh Movie",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )

        val repo = stubRepo(
            db = db,
            onGetHome = {
                callNum++
                if (callNum == 1) Result.success(oldGate.await()) else Result.success(newGate.await())
            }
        )

        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "MoviesGenWorker") }
        val vmStore = ViewModelStore()
        try {
            val vm = MoviesHomeViewModel(repo, prefs, computeDispatcher = executor.asCoroutineDispatcher())
            @Suppress("UNCHECKED_CAST")
            ViewModelProvider(
                vmStore,
                object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
                }
            )["test_vm", MoviesHomeViewModel::class.java]
            vm.uiState.first { !it.isLoading || it.isRefreshing || callNum >= 1 }
            vm.refresh()

            newGate.complete(
                MoviesHomeFeed(
                    featuredBanners = listOf(newMovie),
                    sections = listOf(BrowseSection("n", "Newest", null, SectionStyle.RAIL, listOf(newMovie))),
                    genres = listOf("All")
                )
            )
            val updated = vm.uiState.first { it.feed?.featuredBanners?.firstOrNull()?.id == "new_2" }
            assertEquals("new_2", updated.feed?.featuredBanners?.firstOrNull()?.id)

            oldGate.complete(
                MoviesHomeFeed(
                    featuredBanners = listOf(oldMovie),
                    sections = listOf(BrowseSection("o", "Oldest", null, SectionStyle.RAIL, listOf(oldMovie))),
                    genres = listOf("All")
                )
            )
            advanceUntilIdle()
            executor.submit {}.get()
            assertEquals("new_2", vm.uiState.value.feed?.featuredBanners?.firstOrNull()?.id)
        } finally {
            vmStore.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            runCatching { executor.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
            db.close()
        }
    }

    @Test
    fun moviesRepository_reusesInMemoryDecodedHomeFeedAcrossRepeatedCacheReads() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = createBaseRepo(db)

            val feed = MoviesHomeFeed(
                featuredBanners = listOf(
                    MovieTitleSummary(
                        id = "mem_1",
                        providerId = "moviebox",
                        kind = MediaKind.MOVIE,
                        title = "Cached Classic",
                        sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                    )
                ),
                sections = listOf(
                    BrowseSection("sec_mem", "Classics", null, SectionStyle.RAIL, emptyList())
                ),
                genres = listOf("All")
            )
            val json = MoviesCacheJsonCodec.encodeHomeFeed(feed)
            db.moviesDao().upsertCacheEntry(
                MovieCacheEntryEntity(
                    cacheKey = repo.buildMovieBoxHomeCacheKey("http://127.0.0.1"),
                    providerId = "moviebox",
                    payloadJson = json,
                    updatedAt = 4_000L,
                    expiresAt = 20_000L
                )
            )

            val snap1 = repo.getCachedHomeFeedWithinStaleCeiling()
            val snap2 = repo.getCachedHomeFeedWithinStaleCeiling()
            assertNotNull(snap1)
            assertNotNull(snap2)
            assertEquals("Cached Classic", snap1!!.feed.featuredBanners.first().title)
            assertTrue(snap1.feed === snap2!!.feed)
        } finally {
            db.close()
        }
    }
}
