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
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider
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
import com.laterbox.app.movies.ui.HomepageLayoutState
import com.laterbox.app.movies.ui.MoviesHomeViewModel
import com.laterbox.app.util.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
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
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchFeedPersistenceRegressionTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun TestScope.createPrefs(context: Context): UserPreferencesRepository =
        UserPreferencesRepository(
            context = context,
            dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
                tempFolder.newFile("watch_persist_${System.nanoTime()}.preferences_pb")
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

    private fun sampleCatalogue(prefix: String, count: Int = 16): List<MovieTitleSummary> = (1..count).map { idx ->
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
            releaseYear = 2020 + (idx % 5),
            releaseDate = "${2020 + (idx % 5)}-06-15",
            addedAtMs = 1_720_000_000_000L + idx * 1_000L,
            rating = 7.4 + (idx % 3) * 0.5,
            genres = listOf(genre, "Adventure"),
            posterUrl = "https://cdn.example/$prefix-$idx-poster.jpg",
            backdropUrl = "https://cdn.example/$prefix-$idx-backdrop.jpg",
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
        )["watch_persist_vm_${System.nanoTime()}", MoviesHomeViewModel::class.java]
    }

    private suspend fun TestScope.awaitCondition(
        executor: ExecutorService,
        step: String = "",
        timeoutMs: Long = 15_000L,
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out after ${timeoutMs}ms waiting for WatchFeedPersistenceRegressionTest condition [$step]")
            }
            testScheduler.advanceTimeBy(50L)
            testScheduler.runCurrent()
            executor.submit {}.get()
            kotlinx.coroutines.yield()
            Thread.sleep(15L)
        }
    }

    @Test
    fun tabSwitchReturnWithinTtl_preservesAllSectionsWithoutTriggeringRefresh_andDegradedRefreshesNeverBlankRails() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = createInMemoryDb(context)
        val prefs = createPrefs(context)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "WatchPersistWorker") }
        val store = ViewModelStore()
        try {
            val baseClock = AtomicLong(System.currentTimeMillis())
            val initialItems = sampleCatalogue("init", 36)
            val refreshedItems = sampleCatalogue("fresh", 36)
            val initialFeed = MoviesHomeFeed(
                featuredBanners = initialItems.take(3),
                sections = listOf(
                    BrowseSection("sec_trending", "Trending Now", null, SectionStyle.RAIL, initialItems.subList(3, 18)),
                    BrowseSection("sec_action", "Action & Adventure", null, SectionStyle.RAIL, initialItems.subList(18, 36))
                ),
                genres = listOf("All", "Sci-Fi", "Action", "Thriller", "Drama")
            )
            val refreshedFeed = MoviesHomeFeed(
                featuredBanners = refreshedItems.take(3),
                sections = listOf(
                    BrowseSection("sec_trending", "Trending Now", null, SectionStyle.RAIL, refreshedItems.subList(3, 18)),
                    BrowseSection("sec_action", "Action & Adventure", null, SectionStyle.RAIL, refreshedItems.subList(18, 36))
                ),
                genres = listOf("All", "Sci-Fi", "Action", "Thriller", "Drama")
            )
            val emptyFeed = MoviesHomeFeed(
                featuredBanners = emptyList(),
                sections = emptyList(),
                genres = emptyList()
            )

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
                        firstObservedAtMs = baseClock.get(),
                        lastReinforcedAtMs = baseClock.get()
                    )
                )
            )

            val homeFeedCalls = AtomicInteger(0)
            var feedProviderMode = "INITIAL"
            val baseRepo = createBaseRepo(db)
            val repo = object : MoviesRepository by baseRepo {
                override suspend fun getCachedHomeFeedWithinStaleCeiling(): CachedHomeFeedSnapshot? = null
                override suspend fun getHomeFeed(forceRefresh: Boolean): Result<MoviesHomeFeed> {
                    homeFeedCalls.incrementAndGet()
                    return when (feedProviderMode) {
                        "FAIL" -> Result.failure(IllegalStateException("Provider timeout"))
                        "EMPTY" -> Result.success(emptyFeed)
                        "FRESH" -> Result.success(refreshedFeed)
                        else -> Result.success(initialFeed)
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
                    if (feedProviderMode == "FAIL") return Result.failure(IllegalStateException("Offline"))
                    val pool = if (feedProviderMode == "FRESH") refreshedItems else initialItems
                    return Result.success(CataloguePage(pool, page, pageSize, pool.size, false))
                }
            }

            val vm = registerVm(
                store,
                MoviesHomeViewModel(
                    moviesRepository = repo,
                    userPreferencesRepository = prefs,
                    computeDispatcher = executor.asCoroutineDispatcher(),
                    userUnderstandingRepository = UserUnderstandingRepository(db.intelligenceDao(), prefs),
                    clockMs = { baseClock.get() },
                    sessionRevalidationTtlMs = 60_000L
                )
            )

            // 1. Initial load settles with full rails
            awaitCondition(
                executor,
                step = "step1_initial_load"
            ) {
                vm.homepageLayoutState.value == HomepageLayoutState.COMPLETE_LAYOUT_PINNED &&
                    vm.uiState.value.feed != null &&
                    vm.uiState.value.personalizedForYouRail.isNotEmpty() &&
                    vm.uiState.value.personalizedSections.isNotEmpty()
            }
            val initialCalls = homeFeedCalls.get()
            val initialSectionCount = vm.uiState.value.personalizedSections.size
            val initialForYouCount = vm.uiState.value.personalizedForYouRail.size
            assertTrue("Expected populated provider sections", initialSectionCount >= 2)
            assertTrue("Expected populated Picked for You rail", initialForYouCount > 0)

            // 2. Navigate away to Profile and return within TTL (10 seconds later)
            vm.onMoviesSessionExited()
            baseClock.addAndGet(10_000L)
            vm.onMoviesSessionEntered()
            advanceUntilIdle()
            executor.submit {}.get()

            assertEquals("Returning within TTL must not re-fetch home feed", initialCalls, homeFeedCalls.get())
            assertEquals(initialSectionCount, vm.uiState.value.personalizedSections.size)
            assertEquals(initialForYouCount, vm.uiState.value.personalizedForYouRail.size)
            assertNotNull(vm.uiState.value.feed)

            // 3. Advance time well past legacy TTL and simulate tab exit/re-entry with provider offline ->
            // ordinary tab switches NEVER invalidate or re-fetch an active-session feed!
            feedProviderMode = "FAIL"
            vm.onMoviesSessionExited()
            baseClock.addAndGet(120_000L)
            vm.onMoviesSessionEntered()
            advanceUntilIdle()
            executor.submit {}.get()

            assertEquals("Ordinary tab return must not re-fetch even after elapsed time", initialCalls, homeFeedCalls.get())
            assertEquals(initialSectionCount, vm.uiState.value.personalizedSections.size)
            assertEquals(initialForYouCount, vm.uiState.value.personalizedForYouRail.size)
            assertFalse(vm.uiState.value.feed!!.sections.isEmpty())

            // Explicit pull-to-refresh against a FAILED provider -> preserves every existing section
            vm.refresh()
            awaitCondition(executor, step = "step3_failed_explicit_refresh") {
                homeFeedCalls.get() > initialCalls && !vm.uiState.value.isRefreshing
            }
            assertEquals(initialSectionCount, vm.uiState.value.personalizedSections.size)
            assertEquals(initialForYouCount, vm.uiState.value.personalizedForYouRail.size)
            assertFalse(vm.uiState.value.feed!!.sections.isEmpty())

            // 4. Explicit pull-to-refresh receiving an EMPTY provider response -> preserves populated rails
            feedProviderMode = "EMPTY"
            val callsBeforeEmpty = homeFeedCalls.get()
            vm.refresh()
            awaitCondition(executor, step = "step4_empty_refresh") {
                homeFeedCalls.get() > callsBeforeEmpty && !vm.uiState.value.isRefreshing
            }
            assertEquals(initialSectionCount, vm.uiState.value.personalizedSections.size)
            assertEquals(initialForYouCount, vm.uiState.value.personalizedForYouRail.size)
            assertFalse(vm.uiState.value.feed!!.sections.isEmpty())

            // 5. Hide and dislike titles before full authoritative refresh -> must stay excluded after refresh
            val hiddenItem = refreshedItems[0]
            val dislikedItem = refreshedItems[1]
            vm.hideTitle(hiddenItem)
            vm.setTitleReaction(dislikedItem, TitleReaction.DISLIKE)
            awaitCondition(executor, step = "step5_hide_and_dislike") {
                val hiddenNow = vm.uiState.value.hiddenMediaKeys
                val reactionsNow = vm.uiState.value.titleReactions
                (hiddenItem.stableMediaKey in hiddenNow || hiddenItem.compositeId in hiddenNow) &&
                    (reactionsNow[dislikedItem.stableMediaKey] == TitleReaction.DISLIKE ||
                        reactionsNow[dislikedItem.compositeId] == TitleReaction.DISLIKE)
            }

            feedProviderMode = "FRESH"
            val callsBeforeFresh = homeFeedCalls.get()
            vm.refresh()
            awaitCondition(executor, step = "step6_fresh_refresh") {
                homeFeedCalls.get() > callsBeforeFresh &&
                    !vm.uiState.value.isRefreshing &&
                    vm.uiState.value.feed?.sections?.firstOrNull()?.items?.any { it.id.startsWith("fresh_") } == true
            }
            val visibleIds = buildSet {
                vm.uiState.value.personalizedForYouRail.forEach { add(it.item.id) }
                vm.uiState.value.recentlyAddedRail.forEach { add(it.id) }
                vm.uiState.value.popularInInterestsRail.forEach { add(it.id) }
                vm.uiState.value.recommendedDiscoveriesRail.forEach { add(it.id) }
            }
            assertFalse("Hidden title must remain excluded after refresh", hiddenItem.id in visibleIds)
            assertFalse("Disliked title must remain excluded after refresh", dislikedItem.id in visibleIds)
        } finally {
            store.clear()
            advanceUntilIdle()
            executor.shutdownNow()
            db.close()
        }
    }
}
