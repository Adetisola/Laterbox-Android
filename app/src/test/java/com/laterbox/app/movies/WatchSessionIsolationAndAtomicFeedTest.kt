package com.laterbox.app.movies

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
import com.laterbox.app.movies.data.local.RoomHomepageCompositionSnapshotStore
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
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.repository.CachedHomeFeedSnapshot
import com.laterbox.app.movies.domain.repository.MoviesRepository
import com.laterbox.app.movies.ui.CatalogueRowsSectionState
import com.laterbox.app.movies.ui.ContinueWatchingSectionState
import com.laterbox.app.movies.ui.HeroCarouselSectionState
import com.laterbox.app.movies.ui.HomepageLayoutState
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.movies.ui.WatchFeedSessionState
import com.laterbox.app.movies.ui.WatchSessionSnapshot
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatchSessionIsolationAndAtomicFeedTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun TestScope.createPrefs(context: Context): UserPreferencesRepository =
        UserPreferencesRepository(
            context = context,
            dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
                tempFolder.newFile("watch_iso_${System.nanoTime()}.preferences_pb")
            }
        )

    private fun createInMemoryDb(context: Context): LaterboxDatabase {
        val direct = Executor { it.run() }
        return Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(direct)
            .setTransactionExecutor(direct)
            .build()
    }

    private fun createBaseRepo(db: LaterboxDatabase): MoviesRepositoryImpl {
        val client = OkHttpClient()
        return MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(client, "http://127.0.0.1"),
            tvMazeProvider = TvMazeSeriesProvider(client, "http://127.0.0.1"),
            tmdbProvider = TmdbOptionalMoviesProvider(client, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
            fixtureProvider = DevelopmentMoviesFixtureProvider()
        )
    }

    private fun sampleTitles(prefix: String, count: Int = 18): List<MovieTitleSummary> = (1..count).map { idx ->
        val genre = when (idx % 4) {
            0 -> "Sci-Fi"
            1 -> "Action"
            2 -> "Thriller"
            else -> "Drama"
        }
        MovieTitleSummary(
            id = "${prefix}_$idx",
            providerId = "moviebox",
            kind = if (idx % 3 == 0) MediaKind.TV_SERIES else MediaKind.MOVIE,
            title = "Title $prefix #$idx",
            releaseYear = 2021 + (idx % 4),
            releaseDate = "${2021 + (idx % 4)}-05-12",
            addedAtMs = 1_725_000_000_000L + idx * 1_000L,
            rating = 7.6 + (idx % 3) * 0.4,
            genres = listOf(genre, "Adventure"),
            posterUrl = "https://cdn.example/$prefix-$idx-p.jpg",
            backdropUrl = "https://cdn.example/$prefix-$idx-b.jpg",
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
        )["watch_iso_vm_${System.nanoTime()}", MoviesHomeViewModel::class.java]
    }

    private suspend fun TestScope.awaitCondition(
        executor: ExecutorService,
        step: String,
        timeoutMs: Long = 15_000L,
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out after ${timeoutMs}ms waiting for [$step]")
            }
            testScheduler.advanceTimeBy(50L)
            testScheduler.runCurrent()
            executor.submit {}.get()
            kotlinx.coroutines.yield()
            Thread.sleep(15L)
        }
    }

    @Test
    fun newProcessSession_neverHydratesOldCachedFeed_fallsBackToLocalOnlyOnFailure_andRecoversOnRetry() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "WatchIsoSessionWorker") }
        val store1 = ViewModelStore()
        val store2 = ViewModelStore()
        try {
            val baseRepo = createBaseRepo(db)
            val session1Items = sampleTitles("old_session", 20)
            val session2Items = sampleTitles("fresh_session", 20)
            val session1Feed = MoviesHomeFeed(
                featuredBanners = session1Items.take(3),
                sections = listOf(
                    BrowseSection("sec_old_1", "Old Trending", null, SectionStyle.RAIL, session1Items.subList(3, 12)),
                    BrowseSection("sec_old_2", "Old Action", null, SectionStyle.RAIL, session1Items.subList(12, 20))
                ),
                genres = listOf("All", "Sci-Fi", "Action", "Thriller", "Drama")
            )
            val session2Feed = MoviesHomeFeed(
                featuredBanners = session2Items.take(3),
                sections = listOf(
                    BrowseSection("sec_new_1", "Fresh Trending", null, SectionStyle.RAIL, session2Items.subList(3, 12)),
                    BrowseSection("sec_new_2", "Fresh Drama", null, SectionStyle.RAIL, session2Items.subList(12, 20))
                ),
                genres = listOf("All", "Sci-Fi", "Action", "Thriller", "Drama")
            )

            // Seed real local Continue Watching & My Watchlist items in Room
            val localContinueMovie = session1Items[0]
            val localWatchlistMovie = session1Items[1]
            baseRepo.saveWatchProgress(
                item = localContinueMovie,
                positionMs = 45_000L,
                durationMs = 120_000L
            )
            baseRepo.toggleWatchlist(localWatchlistMovie)

            val snapshotStore = RoomHomepageCompositionSnapshotStore(db.intelligenceDao(), prefs)
            val userRepo = UserUnderstandingRepository(db.intelligenceDao(), prefs)
            val forceRefreshFlags = mutableListOf<Boolean>()
            var networkMode = "SESSION1"

            val repo = object : MoviesRepository by baseRepo {
                override suspend fun getCachedHomeFeedWithinStaleCeiling(): CachedHomeFeedSnapshot =
                    CachedHomeFeedSnapshot(feed = session1Feed, isStale = false)

                override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> {
                    forceRefreshFlags += forceRefresh
                    return when (networkMode) {
                        "SESSION1" -> Result.success(session1Feed)
                        "FAIL" -> Result.failure(IllegalStateException("Network unreachable"))
                        else -> Result.success(session2Feed)
                    }
                }

                override suspend fun getCatalogue(
                    kind: MediaKind?,
                    page: Int,
                    pageSize: Int,
                    genre: String?,
                    sort: CatalogueSort,
                    country: String?,
                    year: String?
                ): Result<CataloguePage> {
                    if (networkMode == "FAIL") return Result.failure(IllegalStateException("Network unreachable"))
                    val pool = if (networkMode == "SESSION1") session1Items else session2Items
                    return Result.success(CataloguePage(pool, page, pageSize, pool.size, false))
                }
            }

            // Process Session 1: loads and persists snapshot to Room
            val vm1 = registerVm(
                store1,
                MoviesHomeViewModel(
                    moviesRepository = repo,
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = userRepo,
                    homepageSnapshotStore = snapshotStore,
                    processSessionId = "proc_session_1"
                )
            )
            awaitCondition(executor, "session1_ready") {
                vm1.feedSessionState.value is WatchFeedSessionState.Ready
            }
            assertEquals("proc_session_1", vm1.feedSessionState.value.processSessionId)
            assertTrue("New process session MUST call getHomeFeed(forceRefresh = true)", forceRefreshFlags.last())
            store1.clear()

            // Process Session 2 (new process, network fails): MUST NOT display session1Feed even briefly!
            networkMode = "FAIL"
            val vm2 = registerVm(
                store2,
                MoviesHomeViewModel(
                    moviesRepository = repo,
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = userRepo,
                    homepageSnapshotStore = snapshotStore,
                    processSessionId = "proc_session_2"
                )
            )
            awaitCondition(executor, "session2_initial_failed") {
                vm2.feedSessionState.value is WatchFeedSessionState.InitialLoadFailed &&
                    vm2.uiState.value.continueWatching.isNotEmpty() &&
                    vm2.uiState.value.watchlist.isNotEmpty()
            }
            assertEquals("proc_session_2", vm2.feedSessionState.value.processSessionId)
            assertNull("Old session feed must NEVER appear on fresh-load failure", vm2.uiState.value.feed)
            assertTrue("Personalized rails must remain empty on fresh-load failure", vm2.uiState.value.personalizedForYouRail.isEmpty())
            assertTrue("Continue Watching must remain available locally", vm2.uiState.value.continueWatching.any { it.titleId == localContinueMovie.id })
            assertTrue("My Watchlist must remain available locally", vm2.uiState.value.watchlist.any { it.id == localWatchlistMovie.id })

            // Failed retry preserves local sections and returns to InitialLoadFailed(isRetrying = false)
            vm2.refresh()
            awaitCondition(executor, "session2_failed_retry") {
                val state = vm2.feedSessionState.value
                state is WatchFeedSessionState.InitialLoadFailed && !state.isRetrying
            }
            assertNull(vm2.uiState.value.feed)
            assertTrue(vm2.uiState.value.continueWatching.isNotEmpty())
            assertTrue(vm2.uiState.value.watchlist.isNotEmpty())

            // Connectivity restored -> Retry publishes complete fresh session2Feed atomically
            networkMode = "SESSION2"
            vm2.refresh()
            awaitCondition(executor, "session2_retry_recovers") {
                vm2.feedSessionState.value is WatchFeedSessionState.Ready
            }
            val ready2 = vm2.feedSessionState.value as WatchFeedSessionState.Ready
            assertEquals("proc_session_2", ready2.snapshot.processSessionId)
            assertEquals("sec_new_1", ready2.snapshot.feed.sections.first().id)
            assertTrue(ready2.snapshot.isValidComplete())
            assertEquals(HomepageLayoutState.COMPLETE_LAYOUT_PINNED, vm2.homepageLayoutState.value)
        } finally {
            store1.clear()
            store2.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            db.close()
        }
    }

    @Test
    fun atomicPublication_waitsForComposition_rejectsOutOfOrderResponses_andPreservesActiveSessionAcrossNavigation() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "WatchAtomicWorker") }
        val store = ViewModelStore()
        try {
            val baseRepo = createBaseRepo(db)
            val clock = AtomicLong(1_750_000_000_000L)
            val feedAItems = sampleTitles("feed_a", 24)
            val feedBItems = sampleTitles("feed_b", 24)
            val feedA = MoviesHomeFeed(
                featuredBanners = feedAItems.take(3),
                sections = listOf(
                    BrowseSection("sec_a1", "Alpha Picks", null, SectionStyle.RAIL, feedAItems.subList(3, 14)),
                    BrowseSection("sec_a2", "Alpha Gems", null, SectionStyle.RAIL, feedAItems.subList(14, 24))
                ),
                genres = listOf("All", "Sci-Fi", "Action", "Thriller", "Drama")
            )
            val feedB = MoviesHomeFeed(
                featuredBanners = feedBItems.take(3),
                sections = listOf(
                    BrowseSection("sec_b1", "Beta Picks", null, SectionStyle.RAIL, feedBItems.subList(3, 14)),
                    BrowseSection("sec_b2", "Beta Gems", null, SectionStyle.RAIL, feedBItems.subList(14, 24))
                ),
                genres = listOf("All", "Sci-Fi", "Action", "Thriller", "Drama")
            )

            val secondaryGate = CompletableDeferred<Unit>()
            val firstHomeCallSeen = AtomicBoolean(false)
            val staleRefreshGate = CompletableDeferred<Unit>()
            val homeCallCounter = AtomicInteger(0)

            val repo = object : MoviesRepository by baseRepo {
                override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> {
                    val call = homeCallCounter.incrementAndGet()
                    return when (call) {
                        1 -> {
                            firstHomeCallSeen.set(true)
                            Result.success(feedA)
                        }
                        2 -> {
                            // Slow older refresh that resolves AFTER call #3 completes
                            staleRefreshGate.await()
                            Result.success(feedA)
                        }
                        else -> Result.success(feedB)
                    }
                }

                override suspend fun getCatalogue(
                    kind: MediaKind?,
                    page: Int,
                    pageSize: Int,
                    genre: String?,
                    sort: CatalogueSort,
                    country: String?,
                    year: String?
                ): Result<CataloguePage> {
                    secondaryGate.await()
                    val pool = if (homeCallCounter.get() <= 1) feedAItems else feedBItems
                    return Result.success(CataloguePage(pool, page, pageSize, pool.size, false))
                }
            }

            val vm = registerVm(
                store,
                MoviesHomeViewModel(
                    moviesRepository = repo,
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    clockMs = { clock.get() },
                    processSessionId = "proc_atomic_1",
                    atomicCompositionCeilingMs = 3_000L
                )
            )

            // Wait until primary feed returned, while secondary rails are STILL gated ->
            // atomic publication must NOT publish partial feed yet!
            awaitCondition(executor, "primary_seen_secondary_gated") { firstHomeCallSeen.get() }
            assertTrue(
                "Feed must stay InitialLoading until bounded atomic composition completes",
                vm.feedSessionState.value is WatchFeedSessionState.InitialLoading
            )
            assertNull("Partial feed must not be exposed before atomic publication", vm.uiState.value.feed)

            // Release secondary rails -> complete snapshot publishes atomically
            secondaryGate.complete(Unit)
            awaitCondition(executor, "atomic_ready") {
                vm.feedSessionState.value is WatchFeedSessionState.Ready
            }
            val initialReady = vm.feedSessionState.value as WatchFeedSessionState.Ready
            assertTrue(initialReady.snapshot.topRatedRail.isNotEmpty())
            assertTrue(initialReady.snapshot.recentlyAddedRail.isNotEmpty())
            val callsAfterInitial = homeCallCounter.get()
            val sectionsBeforeNav = initialReady.snapshot.populatedSectionCount()

            // Simulate repeated active-session navigation (Home, Inbox, Profile, Watchlist, Downloads,
            // app background/foreground) and advance time by 2 hours -> ZERO rebuilds, EVERY section kept!
            repeat(5) {
                vm.onMoviesSessionExited()
                clock.addAndGet(30L * 60L * 1000L)
                vm.onMoviesSessionEntered()
            }
            advanceUntilIdle()
            executor.submit {}.get()
            assertEquals("Tab switches must never trigger feed rebuilds", callsAfterInitial, homeCallCounter.get())
            val afterNav = vm.feedSessionState.value as WatchFeedSessionState.Ready
            assertEquals(sectionsBeforeNav, afterNav.snapshot.populatedSectionCount())
            assertEquals("sec_a1", afterNav.snapshot.feed.sections.first().id)

            // Out-of-order refresh race: start slow refresh (#2), supersede with fast refresh (#3),
            // then unblock #2 -> newer valid snapshot (#3 / feedB) MUST win!
            vm.refresh()
            awaitCondition(executor, "call2_started") { homeCallCounter.get() >= 2 }
            vm.refresh()
            awaitCondition(executor, "call3_published_feedB") {
                val state = vm.feedSessionState.value
                state is WatchFeedSessionState.Ready && state.snapshot.feed.sections.first().id == "sec_b1"
            }
            staleRefreshGate.complete(Unit)
            advanceUntilIdle()
            executor.submit {}.get()

            val finalReady = vm.feedSessionState.value as WatchFeedSessionState.Ready
            assertEquals("Out-of-order older response must never overwrite newer snapshot", "sec_b1", finalReady.snapshot.feed.sections.first().id)
        } finally {
            store.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            db.close()
        }
    }

    @Test
    fun moviesScreen_freshLoadFailureShowsLocalContinueWatchingWatchlistAndRetryCardOnly() {
        val localTitles = sampleTitles("local_ui", 4).map { it.copy(posterUrl = null, backdropUrl = null) }
        val cwItem = WatchHistoryItem(
            compositeId = localTitles[0].compositeId,
            historyKey = "moviebox:${localTitles[0].id}:0:0",
            providerId = "moviebox",
            titleId = localTitles[0].id,
            kind = MediaKind.MOVIE,
            title = "Local Continue Film",
            posterUrl = null,
            backdropUrl = null,
            positionMs = 60_000L,
            durationMs = 120_000L,
            lastWatchedAt = 1_750_000_000_000L,
            isTrailer = false
        )
        val retryClicks = AtomicInteger(0)
        val failedUiState = MoviesHomeUiState(
            isLoading = false,
            feedSessionState = WatchFeedSessionState.InitialLoadFailed(
                processSessionId = "proc_ui_fail",
                message = "Offline",
                isRetrying = false
            ),
            isContinueWatchingLoading = false,
            isHeroCarouselLoading = false,
            isCatalogueRowsLoading = false,
            feed = null,
            continueWatching = listOf(cwItem),
            watchlist = listOf(localTitles[1]),
            errorMessage = "Offline"
        )
        val cwFlow = MutableStateFlow(ContinueWatchingSectionState(isLoading = false, items = listOf(cwItem)))
        val heroFlow = MutableStateFlow(HeroCarouselSectionState(isLoading = false, banners = emptyList(), errorMessage = "Offline"))
        val catalogueFlow = MutableStateFlow(CatalogueRowsSectionState(isLoading = false, feed = null, errorMessage = "Offline"))

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                MoviesScreen(
                    uiState = failedUiState,
                    onRefresh = { retryClicks.incrementAndGet() },
                    onOpenCatalogue = { _, _ -> },
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleWatchlist = {},
                    onToggleSampleFixtures = {},
                    continueWatchingStateFlow = cwFlow,
                    heroCarouselStateFlow = heroFlow,
                    catalogueRowsStateFlow = catalogueFlow
                )
            }
        }

        composeTestRule.onNodeWithTag("movies_fresh_load_fallback_list").assertIsDisplayed()
        composeTestRule.onNodeWithText("Continue Watching").assertIsDisplayed()
        composeTestRule.onNodeWithText("My Watchlist").assertIsDisplayed()
        composeTestRule.onNodeWithTag("movies_fresh_load_fallback_list")
            .performTouchInput { swipeUp() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("movies_fresh_load_error_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("Couldn't load your Watch feed").assertIsDisplayed()
        composeTestRule.onNodeWithTag("movies_retry_button").assertIsDisplayed().performClick()
        assertEquals(1, retryClicks.get())
    }

    @Test
    fun moviesScreen_restoresScrollPositionAcrossTabSwitchDuringActiveSession() {
        val titles = sampleTitles("scroll", 16).map { it.copy(posterUrl = null, backdropUrl = null) }
        val feed = MoviesHomeFeed(
            featuredBanners = titles.take(2),
            sections = listOf(
                BrowseSection("sec_s1", "Section One", null, SectionStyle.RAIL, titles.subList(2, 7)),
                BrowseSection("sec_s2", "Section Two", null, SectionStyle.RAIL, titles.subList(7, 12)),
                BrowseSection("sec_s3", "Section Three", null, SectionStyle.RAIL, titles.subList(12, 16))
            ),
            genres = listOf("All", "Sci-Fi", "Action")
        )
        val snapshot = WatchSessionSnapshot(
            processSessionId = "proc_scroll",
            accountScope = "install:test",
            composedAtMs = 1_750_000_000_000L,
            signature = 42L,
            feed = feed,
            rankedHeroBanners = feed.featuredBanners,
            eiHeroPicks = emptyList(),
            topRatedRail = titles.take(6),
            recentlyAddedRail = titles.takeLast(6),
            personalizedSections = feed.sections,
            becauseYouWatchedGroups = emptyList(),
            personalizedForYouRail = emptyList(),
            isPersonalizationActive = false,
            newEpisodesRail = emptyList(),
            recommendedDiscoveriesRail = emptyList(),
            popularInInterestsRail = emptyList(),
            availableLanguages = listOf("All"),
            surprisePick = null,
            homepagePlan = null,
            activeV3Composition = null,
            hasCloudOverlay = false
        )
        val uiState = MoviesHomeUiState(
            isLoading = false,
            feedSessionState = WatchFeedSessionState.Ready(snapshot),
            homepageLayoutState = HomepageLayoutState.COMPLETE_LAYOUT_PINNED,
            isContinueWatchingLoading = false,
            isHeroCarouselLoading = false,
            isCatalogueRowsLoading = false,
            feed = feed,
            rankedHeroBanners = snapshot.rankedHeroBanners,
            topRatedRail = snapshot.topRatedRail,
            recentlyAddedRail = snapshot.recentlyAddedRail,
            personalizedSections = snapshot.personalizedSections
        )
        val cwFlow = MutableStateFlow(ContinueWatchingSectionState(isLoading = false, items = emptyList()))
        val heroFlow = MutableStateFlow(HeroCarouselSectionState(isLoading = false, banners = feed.featuredBanners))
        val catalogueFlow = MutableStateFlow(
            CatalogueRowsSectionState(
                isLoading = false,
                feed = feed,
                topRatedRail = snapshot.topRatedRail,
                recentlyAddedRail = snapshot.recentlyAddedRail,
                personalizedSections = snapshot.personalizedSections
            )
        )
        val hoistedListState = LazyListState()
        var activeTab by mutableStateOf("WATCH")

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true) {
                if (activeTab == "WATCH") {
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
                        homeListState = hoistedListState
                    )
                } else {
                    androidx.compose.material3.Text("Profile Tab")
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("movies_home_list").performTouchInput {
            swipeUp()
            swipeUp()
        }
        composeTestRule.waitForIdle()
        val savedIndex = hoistedListState.firstVisibleItemIndex
        val savedOffset = hoistedListState.firstVisibleItemScrollOffset
        assertTrue("Expected non-zero scroll position before leaving Watch", savedIndex > 0 || savedOffset > 0)

        // Leave Watch to Profile, then return to Watch
        activeTab = "PROFILE"
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Profile Tab").assertIsDisplayed()

        activeTab = "WATCH"
        composeTestRule.waitForIdle()
        assertEquals("Vertical scroll item index must restore on returning to Watch", savedIndex, hoistedListState.firstVisibleItemIndex)
        assertEquals("Vertical scroll offset must restore on returning to Watch", savedOffset, hoistedListState.firstVisibleItemScrollOffset)
    }
}
