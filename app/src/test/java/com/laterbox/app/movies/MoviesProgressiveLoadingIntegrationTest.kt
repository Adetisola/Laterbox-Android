package com.laterbox.app.movies

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.local.MoviesCacheJsonCodec
import com.laterbox.app.movies.data.local.entity.MovieCacheEntryEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.MovieBoxProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.Executor
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoviesProgressiveLoadingIntegrationTest {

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
                tempFolder.newFile("prog_prefs_${System.nanoTime()}.preferences_pb")
            }
        )

    private fun createInMemoryDb(context: Context): LaterboxDatabase {
        return Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    private fun createRealRepo(
        db: LaterboxDatabase,
        baseUrl: String,
        nowClock: () -> Long = { System.currentTimeMillis() }
    ): MoviesRepositoryImpl {
        val client = OkHttpClient()
        val movieBoxProvider = MovieBoxProvider(
            okHttpClient = client,
            baseUrlProvider = { baseUrl },
            retryDelayMs = 1L
        )
        return MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(client, "http://127.0.0.1"),
            tvMazeProvider = TvMazeSeriesProvider(client, "http://127.0.0.1"),
            tmdbProvider = TmdbOptionalMoviesProvider(client, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
            fixtureProvider = DevelopmentMoviesFixtureProvider(),
            movieBoxProvider = movieBoxProvider,
            nowMs = nowClock,
            isInternetArchiveEnabled = { false },
            isTvMazeEnabled = { false }
        )
    }

    private fun buildHomePayload(
        heroId: String = "hero_mb_1",
        heroTitle: String = "Solaris Dawn",
        sectionTitle: String = "Featured Films",
        itemId: String = "cat_mb_1",
        itemTitle: String = "Night Courier"
    ): String {
        val heroSubject = JSONObject().apply {
            put("subjectId", heroId)
            put("subjectType", 1)
            put("title", heroTitle)
            put("releaseDate", "2024-06-15")
            put("genre", "Sci-Fi")
        }
        val bannerItem = JSONObject().apply {
            put("subjectId", heroId)
            put("subjectType", 1)
            put("title", heroTitle)
            put("subject", heroSubject)
        }
        val sectionSubject = JSONObject().apply {
            put("subjectId", itemId)
            put("subjectType", 1)
            put("title", itemTitle)
            put("releaseDate", "2024-08-20")
            put("genre", "Thriller")
        }
        val opList = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "BANNER")
                put("banner", JSONObject().put("items", JSONArray().put(bannerItem)))
            })
            put(JSONObject().apply {
                put("type", "SUBJECTS_MOVIE")
                put("opId", "sec_featured")
                put("title", sectionTitle)
                put("subjects", JSONArray().put(sectionSubject))
            })
        }
        return JSONObject().put("data", JSONObject().put("operatingList", opList)).toString()
    }

    private fun buildCataloguePayload(id: String, title: String, rating: Double, releaseDate: String): String {
        val obj = JSONObject().apply {
            put("subject_id", id)
            put("subject_type", 1)
            put("title", title)
            put("genre", "Action")
            put("release_date", releaseDate)
            put("imdb_rating_value", rating)
        }
        return JSONObject().apply {
            put("total", 1)
            put("items", JSONArray().put(obj))
        }.toString()
    }

    @Test
    fun continueWatching_rendersBeforeSlowHomeNetwork_andSingleHomeResolvesHeroAndCatalogueTogether() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "ProgLoadCwWorker") }
        val server = MockWebServer()
        val homeGate = CompletableDeferred<Unit>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/home") -> {
                        runBlocking { homeGate.await() }
                        MockResponse().setResponseCode(200).setBody(buildHomePayload())
                    }
                    path.startsWith("/movies") || path.startsWith("/tv-series") ->
                        MockResponse().setResponseCode(200).setBody("""{"total":0,"items":[]}""")
                    path.startsWith("/detail/") ->
                        MockResponse().setResponseCode(200).setBody("""{"data":{"subject":{}}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val now = System.currentTimeMillis()
            // Seed Continue Watching directly in Room (independent of /home)
            db.moviesDao().upsertWatchHistory(
                MovieWatchHistoryEntity(
                    historyKey = "moviebox:cw_real_1:0:0",
                    compositeId = "moviebox:cw_real_1",
                    providerId = "moviebox",
                    titleId = "cw_real_1",
                    canonicalId = null,
                    kind = MediaKind.MOVIE.name,
                    title = "Edge of Orbit",
                    posterUrl = null,
                    backdropUrl = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    episodeLabel = null,
                    positionMs = 300_000L,
                    durationMs = 1_200_000L,
                    isCompleted = false,
                    isHiddenTitle = false,
                    isTrailer = false,
                    lastWatchedAt = now
                )
            )
            val repo = createRealRepo(db, baseUrl) { now }
            val vm = MoviesHomeViewModel(
                moviesRepository = repo,
                userPreferencesRepository = prefs,
                computeDispatcher = executor.asCoroutineDispatcher()
            )

            // Wait until Room Continue Watching emits while /home is still gated
            vm.continueWatchingState.first { !it.isLoading && it.items.isNotEmpty() }

            composeTestRule.setContent {
                LaterboxTheme {
                    val uiState = vm.uiState.collectAsStateWithLifecycle().value
                    MoviesScreen(
                        uiState = uiState,
                        onRefresh = vm::refresh,
                        onOpenCatalogue = { _, _ -> },
                        onOpenDetail = { _, _ -> },
                        onOpenPlayer = { _, _, _, _ -> },
                        onToggleWatchlist = {},
                        onToggleSampleFixtures = {},
                        continueWatchingStateFlow = vm.continueWatchingState,
                        heroCarouselStateFlow = vm.heroCarouselState,
                        catalogueRowsStateFlow = vm.catalogueRowsState
                    )
                }
            }

            composeTestRule.waitForIdle()
            // Continue Watching is visible immediately before /home finishes, while skeletons cover Hero + Catalogue
            composeTestRule.onNodeWithText("Continue Watching").assertIsDisplayed()
            composeTestRule.onNodeWithText("Edge of Orbit").assertIsDisplayed()
            composeTestRule.onNodeWithTag("movies_hero_skeleton").assertExists()
            composeTestRule.onNodeWithTag("movies_home_list")
                .performScrollToNode(androidx.compose.ui.test.hasTestTag("movies_catalogue_skeleton"))
            composeTestRule.onNodeWithTag("movies_catalogue_skeleton").assertExists()

            // Release single /home response -> Hero & Catalogue resolve together truthfully
            homeGate.complete(Unit)
            vm.uiState.first { it.feed != null && !it.isLoading }
            advanceUntilIdle()
            executor.submit {}.get()
            composeTestRule.waitForIdle()

            assertFalse(vm.heroCarouselState.value.isLoading)
            assertFalse(vm.catalogueRowsState.value.isLoading)
            assertEquals("Solaris Dawn", vm.heroCarouselState.value.banners.single().title)
            assertEquals("Night Courier", vm.uiState.value.feed?.sections?.single()?.items?.single()?.title)
            composeTestRule.onNodeWithTag("movies_home_list")
                .performScrollToNode(androidx.compose.ui.test.hasText("Featured Films"))
            composeTestRule.onNodeWithText("Featured Films").assertIsDisplayed()
        } finally {
            server.shutdown()
            executor.shutdownNow()
            db.close()
        }
    }

    @Test
    fun cachedHomeFeed_paintsImmediatelyDuringSlowLiveRefresh() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "ProgLoadCacheWorker") }
        val server = MockWebServer()
        val liveGate = CompletableDeferred<Unit>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/home") -> {
                        runBlocking { liveGate.await() }
                        MockResponse().setResponseCode(200).setBody(
                            buildHomePayload(
                                heroId = "live_hero",
                                heroTitle = "Fresh Horizon",
                                itemId = "live_cat",
                                itemTitle = "Live Dispatch"
                            )
                        )
                    }
                    path.startsWith("/movies") || path.startsWith("/tv-series") ->
                        MockResponse().setResponseCode(200).setBody("""{"total":0,"items":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val now = 2_000_000L
            val staleCachedFeed = MoviesHomeFeed(
                featuredBanners = listOf(
                    MovieTitleSummary(
                        id = "cached_hero",
                        providerId = "moviebox",
                        kind = MediaKind.MOVIE,
                        title = "Cached Citadel",
                        sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                    )
                ),
                sections = listOf(
                    BrowseSection(
                        id = "cached_sec",
                        title = "Cached Section",
                        subtitle = null,
                        style = SectionStyle.RAIL,
                        items = listOf(
                            MovieTitleSummary(
                                id = "cached_cat",
                                providerId = "moviebox",
                                kind = MediaKind.MOVIE,
                                title = "Cached Encore",
                                releaseDate = "2024-01-01",
                                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                            )
                        )
                    )
                ),
                genres = listOf("All")
            )
            val baseUrl = server.url("").toString().trimEnd('/')
            val repo = createRealRepo(db, baseUrl) { now }
            // Insert expired (but within stale ceiling) MovieBox cached feed in Room
            db.moviesDao().upsertCacheEntry(
                MovieCacheEntryEntity(
                    cacheKey = repo.buildMovieBoxHomeCacheKey(baseUrl),
                    providerId = "moviebox",
                    payloadJson = MoviesCacheJsonCodec.encodeHomeFeed(staleCachedFeed),
                    updatedAt = now - 600_000L,
                    expiresAt = now - 60_000L
                )
            )
            val vm = MoviesHomeViewModel(
                moviesRepository = repo,
                userPreferencesRepository = prefs,
                computeDispatcher = executor.asCoroutineDispatcher()
            )

            // Cached Hero & Catalogue appear before /home resolves
            val cachedState = vm.uiState.first { it.feed?.featuredBanners?.firstOrNull()?.id == "cached_hero" }
            assertTrue(cachedState.isRefreshing)
            assertFalse(cachedState.isHeroCarouselLoading)
            assertFalse(cachedState.isCatalogueRowsLoading)
            assertNull(cachedState.errorMessage)

            // Live /home arrives -> updates feed seamlessly
            liveGate.complete(Unit)
            val liveState = vm.uiState.first { it.feed?.featuredBanners?.firstOrNull()?.id == "live_hero" && !it.isRefreshing }
            assertFalse(liveState.isHeroCarouselLoading)
            assertEquals("Live Dispatch", liveState.feed?.sections?.firstOrNull()?.items?.firstOrNull()?.title)
        } finally {
            server.shutdown()
            executor.shutdownNow()
            db.close()
        }
    }

    @Test
    fun topRatedFailureAndSlowness_neverBlockNewestOrPrimaryFeed() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createIsolatedPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "ProgLoadRailsWorker") }
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/home") ->
                        MockResponse().setResponseCode(200).setBody(buildHomePayload())
                    path.startsWith("/movies") && path.contains("sort=Rating") ->
                        MockResponse().setResponseCode(500).setBody("""{"detail":"upstream error"}""")
                    path.startsWith("/movies") && path.contains("sort=Latest") ->
                        MockResponse().setResponseCode(200).setBody(
                            buildCataloguePayload(
                                id = "newest_only_1",
                                title = "Brand New Arrival",
                                rating = 7.4,
                                releaseDate = "2026-01-10"
                            )
                        )
                    path.startsWith("/tv-series") && path.contains("sort=Rating") ->
                        MockResponse().setResponseCode(500).setBody("""{"detail":"upstream error"}""")
                    path.startsWith("/tv-series") && path.contains("sort=Latest") ->
                        MockResponse().setResponseCode(200).setBody("""{"total":0,"items":[]}""")
                    path.startsWith("/detail/") ->
                        MockResponse().setResponseCode(200).setBody("""{"data":{"subject":{}}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val repo = createRealRepo(db, baseUrl)
            val vm = MoviesHomeViewModel(
                moviesRepository = repo,
                userPreferencesRepository = prefs,
                computeDispatcher = executor.asCoroutineDispatcher()
            )

            // Wait until both /home and NEWEST rail populate even while TOP_RATED returned 500
            val ready = vm.uiState.first { state ->
                state.feed != null &&
                    !state.isLoading &&
                    state.recentlyAddedRail.any { it.id == "newest_only_1" }
            }
            advanceUntilIdle()
            executor.submit {}.get()

            assertNull("Optional Top Rated failure should not set fatal screen error", ready.errorMessage)
            assertEquals("Solaris Dawn", ready.feed?.featuredBanners?.single()?.title)
            assertTrue(ready.recentlyAddedRail.any { it.id == "newest_only_1" })
        } finally {
            server.shutdown()
            executor.shutdownNow()
            db.close()
        }
    }
}
