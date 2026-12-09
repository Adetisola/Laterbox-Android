package com.laterbox.app.movies

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.IntelligenceSurfaceScope
import com.laterbox.app.data.local.entity.TasteFacetType
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.HybridRecommendationCoordinator
import com.laterbox.app.intelligence.LaterboxEiClient
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.BecauseYouWatchedGroup
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.repository.CachedHomeFeedSnapshot
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.CatalogueRowsSectionState
import com.laterbox.app.movies.ui.ContinueWatchingSectionState
import com.laterbox.app.movies.ui.HeroCarouselSectionState
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoviesSessionStabilityTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun TestScope.createIsolatedPrefs(context: Context): UserPreferencesRepository =
        UserPreferencesRepository(
            context = context,
            dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
                tempFolder.newFile("session_prefs_${System.nanoTime()}.preferences_pb")
            }
        )

    private fun createInMemoryDb(context: Context): LaterboxDatabase {
        val directExecutor = Executor { it.run() }
        return Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(directExecutor)
            .setTransactionExecutor(directExecutor)
            .build()
    }

    private suspend fun TestScope.awaitCondition(
        executor: ExecutorService,
        timeoutMs: Long = 30_000L,
        debugMessage: () -> String = { "" },
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                val detail = runCatching { debugMessage() }.getOrDefault("")
                throw AssertionError("Timed out after ${timeoutMs}ms waiting for MoviesSessionStabilityTest condition" + if (detail.isNotBlank()) " [$detail]" else "")
            }
            testScheduler.advanceTimeBy(50L)
            testScheduler.runCurrent()
            executor.submit {}.get()
            kotlinx.coroutines.yield()
            Thread.sleep(15L)
        }
    }

    private fun createBaseRepo(
        db: LaterboxDatabase,
        nowMs: () -> Long = { System.currentTimeMillis() }
    ): MoviesRepositoryImpl {
        val client = OkHttpClient()
        return MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(client, "http://127.0.0.1"),
            tvMazeProvider = TvMazeSeriesProvider(client, "http://127.0.0.1"),
            tmdbProvider = TmdbOptionalMoviesProvider(client, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
            fixtureProvider = DevelopmentMoviesFixtureProvider(),
            nowMs = nowMs
        )
    }

    private fun sampleMovies(): List<MovieTitleSummary> = listOf(
        MovieTitleSummary(
            id = "scifi_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Orbital Horizon",
            releaseYear = 2024,
            releaseDate = "2024-05-01",
            addedAtMs = 1_720_000_004_000L,
            rating = 8.4,
            genres = listOf("Sci-Fi"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        ),
        MovieTitleSummary(
            id = "action_2",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Kinetic Strike",
            releaseYear = 2023,
            releaseDate = "2023-08-10",
            addedAtMs = 1_720_000_003_000L,
            rating = 7.9,
            genres = listOf("Action"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        ),
        MovieTitleSummary(
            id = "comedy_3",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Midnight Brunch",
            releaseYear = 2025,
            releaseDate = "2025-01-15",
            addedAtMs = 1_720_000_002_000L,
            rating = 7.5,
            genres = listOf("Comedy"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        ),
        MovieTitleSummary(
            id = "drama_4",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Autumn Letters",
            releaseYear = 2022,
            releaseDate = "2022-11-20",
            addedAtMs = 1_720_000_001_000L,
            rating = 8.1,
            genres = listOf("Drama"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
    )

    private fun registerVm(store: ViewModelStore, vm: MoviesHomeViewModel): MoviesHomeViewModel {
        @Suppress("UNCHECKED_CAST")
        return ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
            }
        )["test_vm_${System.nanoTime()}", MoviesHomeViewModel::class.java]
    }

    private fun stubRepo(
        base: MoviesRepositoryImpl,
        feed: MoviesHomeFeed,
        topRated: List<MovieTitleSummary> = emptyList(),
        newest: List<MovieTitleSummary> = emptyList(),
        cachedFeed: CachedHomeFeedSnapshot? = null
    ): MoviesRepository = object : MoviesRepository by base {
        override suspend fun getCachedHomeFeedWithinStaleCeiling(): CachedHomeFeedSnapshot? = cachedFeed
        override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> = Result.success(feed)
        override suspend fun getCatalogue(
            kind: MediaKind?,
            page: Int,
            pageSize: Int,
            genre: String?,
            sort: CatalogueSort,
            country: String?,
            year: String?
        ): Result<CataloguePage> = when (sort) {
            CatalogueSort.TOP_RATED -> Result.success(CataloguePage(topRated, page, pageSize, topRated.size, false))
            CatalogueSort.NEWEST -> Result.success(CataloguePage(newest, page, pageSize, newest.size, false))
            else -> Result.success(CataloguePage(feed.sections.flatMap { it.items }, page, pageSize, 0, false))
        }
    }

    @Test
    fun passiveFacetUpdates_stageDuringActiveSession_andPromoteOnSessionReentry() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SessionFacetWorker") }
        val vmStore = ViewModelStore()
        try {
            val userRepo = UserUnderstandingRepository(db.intelligenceDao(), prefs)
            val movies = sampleMovies()
            val feed = MoviesHomeFeed(
                featuredBanners = listOf(movies.first()),
                sections = listOf(BrowseSection("sec_main", "Featured", null, SectionStyle.RAIL, movies)),
                genres = listOf("All", "Sci-Fi", "Action", "Comedy", "Drama")
            )
            val now = System.currentTimeMillis()
            // Start with Sci-Fi as dominant facet
            db.intelligenceDao().upsertFacets(
                listOf(
                    UserTasteFacetEntity(
                        facetKey = "genre:sci_fi",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        displayLabel = "Sci-Fi",
                        score = 0.95,
                        confidence = 0.9,
                        provenance = "Test",
                        evidenceSummary = "Test",
                        hasBehavioralEvidence = true,
                        firstObservedAtMs = now,
                        lastReinforcedAtMs = now
                    )
                )
            )
            val baseRepo = createBaseRepo(db)
            val vm = registerVm(
                vmStore,
                MoviesHomeViewModel(
                    moviesRepository = stubRepo(baseRepo, feed, topRated = movies, newest = movies),
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = userRepo
                )
            )
            awaitCondition(executor) {
                val state = vm.uiState.value
                state.feed != null &&
                    !state.isLoading &&
                    state.personalizedForYouRail.isNotEmpty() &&
                    vm.homepageLayoutState.value == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }
            // Allow any initial Room facet/feedback Flow emission that arrived right after pinning to settle
            testScheduler.advanceTimeBy(100L)
            testScheduler.runCurrent()
            executor.submit {}.get()
            if (vm.hasPendingSessionRefresh.value) {
                vm.refresh()
                awaitCondition(executor) {
                    !vm.uiState.value.isLoading &&
                        !vm.hasPendingSessionRefresh.value &&
                        vm.homepageLayoutState.value == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
                }
            }

            val initialRailIds = vm.uiState.value.personalizedForYouRail.map { it.item.id }
            assertFalse("Hero item scifi_1 should not repeat in Picked for You", "scifi_1" in initialRailIds)
            assertEquals("action_2", initialRailIds.first())
            assertEquals(com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED, vm.homepageLayoutState.value)
            assertFalse(vm.hasPendingSessionRefresh.value)

            // Passive facet update strongly preferring Comedy arrives while session is active
            db.intelligenceDao().upsertFacets(
                listOf(
                    UserTasteFacetEntity(
                        facetKey = "genre:comedy",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        displayLabel = "Comedy",
                        score = 0.99,
                        confidence = 0.98,
                        provenance = "Background EI sync",
                        evidenceSummary = "Comedy binge",
                        hasBehavioralEvidence = true,
                        firstObservedAtMs = now + 100L,
                        lastReinforcedAtMs = now + 100L
                    ),
                    UserTasteFacetEntity(
                        facetKey = "genre:sci_fi",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        displayLabel = "Sci-Fi",
                        score = 0.05,
                        confidence = 0.5,
                        provenance = "Decayed",
                        evidenceSummary = "Decayed",
                        hasBehavioralEvidence = true,
                        firstObservedAtMs = now,
                        lastReinforcedAtMs = now + 100L
                    )
                )
            )
            awaitCondition(executor) { vm.hasPendingSessionRefresh.value }

            // Active browsing rail must NOT rearrange mid-session
            assertEquals(initialRailIds, vm.uiState.value.personalizedForYouRail.map { it.item.id })
            assertEquals(com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED, vm.homepageLayoutState.value)

            // Leaving and re-entering the Watch tab during the active session MUST preserve the established feed verbatim
            vm.onMoviesSessionExited()
            vm.onMoviesSessionEntered()
            advanceUntilIdle()
            executor.submit {}.get()
            assertEquals(initialRailIds, vm.uiState.value.personalizedForYouRail.map { it.item.id })
            assertEquals(com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED, vm.homepageLayoutState.value)

            // Explicit pull-to-refresh applies the updated preference layout atomically
            vm.refresh()
            awaitCondition(executor) {
                vm.uiState.value.personalizedForYouRail.firstOrNull()?.item?.id == "comedy_3" &&
                    vm.homepageLayoutState.value == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }
            assertEquals("comedy_3", vm.uiState.value.personalizedForYouRail.first().item.id)
        } finally {
            vmStore.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            runCatching { executor.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
            db.close()
        }
    }

    @Test
    fun passiveWatchHistoryUpdates_doNotRearrangeActiveRails_untilExplicitRefresh() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SessionHistoryWorker") }
        val vmStore = ViewModelStore()
        try {
            val movies = sampleMovies()
            val comedyExtra = MovieTitleSummary(
                id = "comedy_4",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Laugh Riot",
                releaseYear = 2024,
                rating = 7.8,
                genres = listOf("Comedy"),
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
            val scifiExtra = MovieTitleSummary(
                id = "scifi_2",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Nebula Horizon",
                releaseYear = 2024,
                rating = 8.0,
                genres = listOf("Sci-Fi"),
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
            val allMovies = movies + comedyExtra + scifiExtra
            val feed = MoviesHomeFeed(
                featuredBanners = listOf(allMovies.first()),
                sections = listOf(BrowseSection("sec_all", "Browse", null, SectionStyle.RAIL, allMovies)),
                genres = listOf("All", "Sci-Fi", "Action", "Comedy", "Drama")
            )
            var fakeClock = System.currentTimeMillis()
            val baseRepo = createBaseRepo(db, nowMs = { fakeClock })
            // Initial history: Sci-Fi anchor
            baseRepo.markWatched(allMovies[0], durationMs = 100_000L)

            val vm = registerVm(
                vmStore,
                MoviesHomeViewModel(
                    moviesRepository = stubRepo(baseRepo, feed, topRated = allMovies, newest = allMovies),
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher()
                )
            )
            awaitCondition(executor) {
                val state = vm.uiState.value
                state.feed != null && !state.isLoading && state.becauseYouWatchedGroups.isNotEmpty()
            }

            val initialAnchors = vm.uiState.value.becauseYouWatchedGroups.map { it.anchorTitle }
            val initialForYou = vm.uiState.value.personalizedForYouRail.map { it.item.id }

            // Passive watch history update arrives (e.g. synced from another device)
            fakeClock += 5_000L
            baseRepo.markWatched(allMovies[2], durationMs = 100_000L)
            awaitCondition(executor) { vm.hasPendingSessionRefresh.value }

            assertEquals(initialAnchors, vm.uiState.value.becauseYouWatchedGroups.map { it.anchorTitle })
            assertEquals(initialForYou, vm.uiState.value.personalizedForYouRail.map { it.item.id })
            assertTrue(vm.hasPendingSessionRefresh.value)

            // Explicit pull-to-refresh applies immediately
            vm.refresh()
            awaitCondition(executor) {
                !vm.hasPendingSessionRefresh.value &&
                    vm.uiState.value.becauseYouWatchedGroups.any { it.anchorTitle == "Midnight Brunch" }
            }
            assertFalse(vm.hasPendingSessionRefresh.value)
            assertTrue(vm.uiState.value.becauseYouWatchedGroups.any { it.anchorTitle == "Midnight Brunch" })
        } finally {
            vmStore.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            runCatching { executor.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
            db.close()
        }
    }

    @Test
    fun lateCloudOverlay_doesNotMutateActiveSession_untilReentry() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SessionCloudWorker") }
        val server = MockWebServer()
        val overlayGate = CompletableDeferred<Unit>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path?.contains("/ei/v2/recommendations") == true) {
                    kotlinx.coroutines.runBlocking { overlayGate.await() }
                    val payload = JSONObject().apply {
                        put("algorithm", "ei_v2")
                        put("surfaceScope", "MOVIES")
                        put("pickedForYou", JSONArray().put(JSONObject().apply {
                            put("mediaKey", "moviebox:drama_4")
                            put("compositeId", "moviebox:drama_4")
                            put("score", 0.99)
                            put("rationale", "Cloud pick")
                        }))
                        put("becauseYouWatchedGroups", JSONArray())
                        put("recentlyAdded", JSONArray())
                    }
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Connection", "close")
                        .setBody(payload.toString())
                }
                return MockResponse().setResponseCode(404).setHeader("Connection", "close")
            }
        }
        server.start()
        val testHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val vmStore = ViewModelStore()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val eiClient = LaterboxEiClient(
                okHttpClient = testHttpClient,
                baseUrlProvider = { baseUrl },
                authHeaderProvider = { null }
            )
            val userRepo = UserUnderstandingRepository(db.intelligenceDao(), prefs)
            val coordinator = HybridRecommendationCoordinator(
                intelligenceDao = db.intelligenceDao(),
                userUnderstandingRepository = userRepo,
                userPreferencesRepository = prefs,
                eiClient = eiClient
            )

            val movies = sampleMovies()
            val feed = MoviesHomeFeed(
                featuredBanners = listOf(movies.first()),
                sections = listOf(BrowseSection("sec_1", "Featured", null, SectionStyle.RAIL, movies)),
                genres = listOf("All", "Sci-Fi", "Action", "Comedy", "Drama")
            )
            val baseRepo = createBaseRepo(db)
            baseRepo.toggleWatchlist(movies[0])
            baseRepo.toggleWatchlist(movies[1])
            val vm = registerVm(
                vmStore,
                MoviesHomeViewModel(
                    moviesRepository = stubRepo(baseRepo, feed, topRated = movies, newest = movies),
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = userRepo,
                    hybridRecommendationCoordinator = coordinator,
                    atomicCompositionCeilingMs = 600L
                )
            )
            awaitCondition(
                executor,
                debugMessage = {
                    val s = vm.uiState.value
                    "step=init feed=${s.feed != null} loading=${s.isLoading} forYou=${s.personalizedForYouRail.map { it.item.id }} layout=${vm.homepageLayoutState.value}"
                }
            ) {
                val state = vm.uiState.value
                state.feed != null &&
                    !state.isLoading &&
                    state.personalizedForYouRail.isNotEmpty() &&
                    vm.homepageLayoutState.value == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }

            val activeIdsBeforeCloud = vm.uiState.value.personalizedForYouRail.map { it.item.id }
            assertTrue("Local picked for you should not start with drama_4 alone", activeIdsBeforeCloud != listOf("drama_4"))

            // Release late async cloud overlay response while user is actively viewing
            overlayGate.complete(Unit)
            advanceUntilIdle()

            // Active feed must remain pinned mid-session AND across ordinary tab switches
            assertEquals(activeIdsBeforeCloud, vm.uiState.value.personalizedForYouRail.map { it.item.id })
            vm.onMoviesSessionExited()
            vm.onMoviesSessionEntered()
            advanceUntilIdle()
            assertEquals(activeIdsBeforeCloud, vm.uiState.value.personalizedForYouRail.map { it.item.id })

            // Explicit pull-to-refresh fetches and atomically applies the fresh cloud overlay
            vm.refresh()
            awaitCondition(
                executor,
                debugMessage = {
                    val s = vm.uiState.value
                    "step=refresh forYou=${s.personalizedForYouRail.map { it.item.id }} loading=${s.isLoading} refreshing=${s.isRefreshing} layout=${vm.homepageLayoutState.value} err=${s.errorMessage}"
                }
            ) {
                vm.uiState.value.personalizedForYouRail.firstOrNull()?.item?.id == "drama_4" &&
                    vm.homepageLayoutState.value == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }
            assertEquals("drama_4", vm.uiState.value.personalizedForYouRail.first().item.id)
        } finally {
            overlayGate.complete(Unit)
            vmStore.clear()
            testHttpClient.dispatcher.cancelAll()
            testHttpClient.connectionPool.evictAll()
            testHttpClient.dispatcher.executorService.shutdownNow()
            advanceUntilIdle()
            runCatching { server.shutdown() }
            executor.shutdownNow()
            runCatching { executor.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
            db.close()
        }
    }

    @Test
    fun hideTitle_dislike_and_rerollSurprise_updateImmediatelyWithoutGlobalReshuffle() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SessionActionsWorker") }
        val vmStore = ViewModelStore()
        try {
            val userRepo = UserUnderstandingRepository(db.intelligenceDao(), prefs)
            val now = System.currentTimeMillis()
            db.intelligenceDao().upsertFacets(
                listOf("genre:sci_fi" to "Sci-Fi", "genre:action" to "Action", "genre:comedy" to "Comedy", "genre:drama" to "Drama")
                    .map { (key, label) ->
                        UserTasteFacetEntity(
                            facetKey = key,
                            facetType = TasteFacetType.ENDURING_INTEREST.name,
                            surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                            displayLabel = label,
                            score = 0.95,
                            confidence = 0.9,
                            provenance = "Test",
                            evidenceSummary = "Test",
                            hasBehavioralEvidence = true,
                            firstObservedAtMs = now,
                            lastReinforcedAtMs = now
                        )
                    }
            )
            val movies = sampleMovies()
            val feed = MoviesHomeFeed(
                featuredBanners = listOf(movies.first()),
                sections = listOf(BrowseSection("sec_1", "Featured", null, SectionStyle.RAIL, movies)),
                genres = listOf("All", "Sci-Fi", "Action", "Comedy", "Drama")
            )
            val baseRepo = createBaseRepo(db)
            val vm = registerVm(
                vmStore,
                MoviesHomeViewModel(
                    moviesRepository = stubRepo(baseRepo, feed, topRated = movies, newest = movies),
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = userRepo
                )
            )
            awaitCondition(executor) {
                val it = vm.uiState.value
                it.feed != null && !it.isLoading &&
                    it.personalizedForYouRail.size >= 3 &&
                    it.topRatedRail.size >= 3 &&
                    it.recentlyAddedRail.size >= 3 &&
                    vm.homepageLayoutState.value == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }

            val initialForYou = vm.uiState.value.personalizedForYouRail.map { it.item.id }
            val initialTopRated = vm.uiState.value.topRatedRail.map { it.id }
            val initialRecent = vm.uiState.value.recentlyAddedRail.map { it.id }
            val initialSections = vm.uiState.value.personalizedSections.map { s -> s.items.map { it.id } }

            // 1. Reroll surprise updates only surprisePick without reordering rails
            vm.rerollSurpriseMe()
            advanceUntilIdle()
            executor.submit {}.get()
            assertNotNull(vm.uiState.value.surprisePick)
            assertEquals(initialForYou, vm.uiState.value.personalizedForYouRail.map { it.item.id })
            assertEquals(initialTopRated, vm.uiState.value.topRatedRail.map { it.id })

            // 2. Hide middle item -> removed immediately in-place, remaining relative order preserved
            val toHide = movies[1] // action_2
            vm.hideTitle(toHide)
            advanceUntilIdle()
            executor.submit {}.get()

            assertEquals(
                initialForYou.filterNot { it == "action_2" },
                vm.uiState.value.personalizedForYouRail.map { it.item.id }
            )
            assertEquals(
                initialTopRated.filterNot { it == "action_2" },
                vm.uiState.value.topRatedRail.map { it.id }
            )
            assertEquals(
                initialRecent.filterNot { it == "action_2" },
                vm.uiState.value.recentlyAddedRail.map { it.id }
            )
            assertEquals(
                initialSections.map { list -> list.filterNot { it == "action_2" } },
                vm.uiState.value.personalizedSections.map { s -> s.items.map { it.id } }
            )

            // 3. Dislike another item -> removed immediately in-place, reaction updated, remaining order preserved
            val toDislike = movies[2] // comedy_3
            vm.setTitleReaction(toDislike, TitleReaction.DISLIKE)
            advanceUntilIdle()
            executor.submit {}.get()
            assertEquals(TitleReaction.DISLIKE, vm.uiState.value.reactionFor(toDislike))
            assertEquals(
                initialForYou.filterNot { it == "action_2" || it == "comedy_3" },
                vm.uiState.value.personalizedForYouRail.map { it.item.id }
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
    fun moviesScreen_deduplicatesKeysAndPreservesScrollPositionAcrossStateUpdates() {
        val movies = sampleMovies()
        val duplicatedMovies = listOf(movies[0], movies[0], movies[1], movies[2], movies[3])
        val feed = MoviesHomeFeed(
            featuredBanners = listOf(movies[0]),
            sections = listOf(
                BrowseSection("sec_a", "Section A", null, SectionStyle.RAIL, duplicatedMovies),
                BrowseSection("sec_b", "Section B", null, SectionStyle.RAIL, movies),
                BrowseSection("sec_c", "Section C", null, SectionStyle.RAIL, movies.reversed())
            ),
            genres = listOf("All", "Sci-Fi", "Action", "Comedy", "Drama")
        )
        val initialState = MoviesHomeUiState(
            isLoading = false,
            isContinueWatchingLoading = false,
            isHeroCarouselLoading = false,
            isCatalogueRowsLoading = false,
            feed = feed,
            watchlist = duplicatedMovies,
            topRatedRail = duplicatedMovies,
            recentlyAddedRail = duplicatedMovies,
            personalizedSections = feed.sections,
            personalizedForYouRail = duplicatedMovies.map {
                PersonalizedTitleRecommendation(item = it, score = 1.0, rationale = "Match")
            },
            becauseYouWatchedGroups = listOf(
                BecauseYouWatchedGroup(
                    anchorTitle = "Orbital Horizon",
                    anchorKind = MediaKind.MOVIE,
                    items = duplicatedMovies
                )
            ),
            isPersonalizationActive = true
        )
        val uiStateFlow = MutableStateFlow(initialState)
        val cwFlow = MutableStateFlow(ContinueWatchingSectionState(isLoading = false, items = emptyList()))
        val heroFlow = MutableStateFlow(HeroCarouselSectionState(isLoading = false, banners = feed.featuredBanners))
        val catalogueFlow = MutableStateFlow(
            CatalogueRowsSectionState(
                isLoading = false,
                feed = feed,
                topRatedRail = initialState.topRatedRail,
                recentlyAddedRail = initialState.recentlyAddedRail,
                personalizedSections = initialState.personalizedSections,
                becauseYouWatchedGroups = initialState.becauseYouWatchedGroups,
                personalizedForYouRail = initialState.personalizedForYouRail,
                isPersonalizationActive = true
            )
        )
        val listState = LazyListState()

        composeTestRule.setContent {
            LaterboxTheme {
                val uiState = uiStateFlow.collectAsState().value
                MoviesScreen(
                    uiState = uiState,
                    onRefresh = {},
                    onOpenCatalogue = { _, _ -> },
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleWatchlist = {},
                    onToggleSampleFixtures = {},
                    continueWatchingStateFlow = cwFlow,
                    heroCarouselStateFlow = heroFlow,
                    catalogueRowsStateFlow = catalogueFlow,
                    homeListState = listState
                )
            }
        }

        // Verify duplicate keys didn't crash and scroll down cleanly
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("movies_home_list").performTouchInput {
            swipeUp()
            swipeUp()
        }
        composeTestRule.waitForIdle()
        val indexBeforeUpdate = listState.firstVisibleItemIndex
        val offsetBeforeUpdate = listState.firstVisibleItemScrollOffset
        assertTrue("Expected Movies feed to scroll down", indexBeforeUpdate > 0 || offsetBeforeUpdate > 0)

        // Emit benign state updates (e.g. offline availability count / reaction update on un-displayed item)
        composeTestRule.runOnUiThread {
            uiStateFlow.value = uiStateFlow.value.copy(
                actionFeedbackMessage = "Saved",
                watchlist = listOf(movies[1], movies[2])
            )
        }
        composeTestRule.waitForIdle()

        assertEquals(indexBeforeUpdate, listState.firstVisibleItemIndex)
        assertEquals(offsetBeforeUpdate, listState.firstVisibleItemScrollOffset)
    }

    @Test
    fun swrLiveRefreshAndSecondaryRails_stageOverActiveSession_untilReentry() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "SessionSwrStageWorker") }
        val vmStore = ViewModelStore()
        try {
            val userRepo = UserUnderstandingRepository(db.intelligenceDao(), prefs)
            val now = System.currentTimeMillis()
            db.intelligenceDao().upsertFacets(
                listOf(
                    UserTasteFacetEntity(
                        facetKey = "genre:sci_fi",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        displayLabel = "Sci-Fi",
                        score = 0.95,
                        confidence = 0.9,
                        provenance = "Test",
                        evidenceSummary = "Test",
                        hasBehavioralEvidence = true,
                        firstObservedAtMs = now,
                        lastReinforcedAtMs = now
                    )
                )
            )
            val movies = sampleMovies()
            val cachedFeed = MoviesHomeFeed(
                featuredBanners = listOf(movies[0]),
                sections = listOf(BrowseSection("sec_cached", "Cached Featured", null, SectionStyle.RAIL, movies)),
                genres = listOf("All", "Sci-Fi", "Action", "Comedy", "Drama")
            )
            val liveFeed = MoviesHomeFeed(
                featuredBanners = listOf(movies[0]),
                sections = listOf(BrowseSection("sec_live", "Live Featured", null, SectionStyle.RAIL, movies)),
                genres = listOf("All", "Sci-Fi", "Action", "Comedy", "Drama")
            )
            val liveGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val baseRepo = createBaseRepo(db)
            val repo = object : MoviesRepository by baseRepo {
                override suspend fun getCachedHomeFeedWithinStaleCeiling() =
                    com.laterbox.app.movies.domain.repository.CachedHomeFeedSnapshot(feed = cachedFeed, isStale = true)

                override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> {
                    liveGate.await()
                    return Result.success(liveFeed)
                }

                override suspend fun getCatalogue(
                    kind: MediaKind?,
                    page: Int,
                    pageSize: Int,
                    genre: String?,
                    sort: com.laterbox.app.movies.domain.model.CatalogueSort,
                    country: String?,
                    year: String?
                ) = Result.success(
                    com.laterbox.app.movies.domain.model.CataloguePage(
                        items = when (sort) {
                            com.laterbox.app.movies.domain.model.CatalogueSort.TOP_RATED -> listOf(movies[2], movies[3])
                            com.laterbox.app.movies.domain.model.CatalogueSort.NEWEST -> listOf(movies[3], movies[1])
                            else -> movies
                        },
                        page = page,
                        pageSize = pageSize,
                        hasMore = false
                    )
                )
            }

            val vm = registerVm(
                vmStore,
                MoviesHomeViewModel(
                    moviesRepository = repo,
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = userRepo
                )
            )
            // Session-scoped feed awaits live /home instead of pre-painting stale cached feed
            liveGate.complete(Unit)

            awaitCondition(executor) {
                val s = vm.uiState.value
                s.feed?.sections?.firstOrNull()?.id == "sec_live" &&
                    s.topRatedRail.size == 2 &&
                    s.personalizedForYouRail.isNotEmpty() &&
                    vm.homepageLayoutState.value == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }
            val pinnedForYouBeforePassiveChange = vm.uiState.value.personalizedForYouRail.map { it.item.id }
            assertFalse("Hero item scifi_1 should not repeat in Picked for You", "scifi_1" in pinnedForYouBeforePassiveChange)
            assertEquals("action_2", pinnedForYouBeforePassiveChange.first())

            // Passive facet update while session is pinned must NOT mutate active layout mid-session
            db.intelligenceDao().upsertFacets(
                listOf(
                    UserTasteFacetEntity(
                        facetKey = "genre:comedy",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        displayLabel = "Comedy",
                        score = 0.99,
                        confidence = 0.98,
                        provenance = "Updated",
                        evidenceSummary = "Updated",
                        hasBehavioralEvidence = true,
                        firstObservedAtMs = now + 50L,
                        lastReinforcedAtMs = now + 50L
                    ),
                    UserTasteFacetEntity(
                        facetKey = "genre:sci_fi",
                        facetType = TasteFacetType.ENDURING_INTEREST.name,
                        surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                        displayLabel = "Sci-Fi",
                        score = 0.05,
                        confidence = 0.5,
                        provenance = "Decayed",
                        evidenceSummary = "Decayed",
                        hasBehavioralEvidence = true,
                        firstObservedAtMs = now,
                        lastReinforcedAtMs = now + 50L
                    )
                )
            )
            awaitCondition(executor) { vm.hasPendingSessionRefresh.value }
            assertEquals(pinnedForYouBeforePassiveChange, vm.uiState.value.personalizedForYouRail.map { it.item.id })
            assertEquals(listOf("comedy_3", "drama_4"), vm.uiState.value.topRatedRail.map { it.id })

            // Leaving and re-entering the Watch tab preserves the pinned session snapshot verbatim
            vm.onMoviesSessionExited()
            vm.onMoviesSessionEntered()
            advanceUntilIdle()
            executor.submit {}.get()
            assertEquals(pinnedForYouBeforePassiveChange, vm.uiState.value.personalizedForYouRail.map { it.item.id })

            // Explicit pull-to-refresh applies updated taste atomically
            vm.refresh()
            awaitCondition(executor) {
                vm.uiState.value.personalizedForYouRail.firstOrNull()?.item?.id == "comedy_3" &&
                    vm.homepageLayoutState.value == com.laterbox.app.movies.ui.HomepageLayoutState.COMPLETE_LAYOUT_PINNED
            }
            assertEquals("comedy_3", vm.uiState.value.personalizedForYouRail.first().item.id)
        } finally {
            vmStore.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            runCatching { executor.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS) }
            db.close()
        }
    }
}
