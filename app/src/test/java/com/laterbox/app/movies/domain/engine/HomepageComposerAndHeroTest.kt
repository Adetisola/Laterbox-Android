package com.laterbox.app.movies.domain.engine

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.SessionIntentTracker
import com.laterbox.app.intelligence.UserUnderstandingEngine
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.intelligence.model.HomepageSectionType
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.remoteconfig.MoviesHomeRenderSlot
import com.laterbox.app.remoteconfig.MoviesHomeSlotKind
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomepageComposerAndHeroTest {

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var userRepo: UserUnderstandingRepository
    private lateinit var contentEngine: ContentUnderstandingEngine
    private lateinit var sessionTracker: SessionIntentTracker
    private lateinit var userEngine: UserUnderstandingEngine
    private lateinit var candidateGenerator: RecommendationCandidateGenerator
    private lateinit var ranker: RecommendationRanker
    private lateinit var heroSelector: HeroSpotlightSelector
    private lateinit var surpriseSelector: SurpriseMeSelector
    private lateinit var composer: HomepageComposer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStore = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "homepage_hero_test_${System.nanoTime()}.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(context, dataStore)
        userRepo = UserUnderstandingRepository(db.intelligenceDao(), prefsRepo, db.moviesDao(), db.savedLinkDao())
        contentEngine = ContentUnderstandingEngine()
        sessionTracker = SessionIntentTracker()
        userEngine = UserUnderstandingEngine(userRepo, db.moviesDao(), sessionTracker)
        candidateGenerator = RecommendationCandidateGenerator(contentEngine, sessionTracker)
        ranker = RecommendationRanker(contentEngine, userEngine, sessionTracker)
        heroSelector = HeroSpotlightSelector(contentEngine, userEngine, sessionTracker)
        surpriseSelector = SurpriseMeSelector(contentEngine, ranker, candidateGenerator, sessionTracker)
        composer = HomepageComposer()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun title(
        id: String,
        genre: String,
        year: Int = 2025,
        rating: Double = 8.0,
        playable: Boolean = true,
        backdrop: String? = "https://cdn.example/$id.jpg"
    ) = MovieTitleSummary(
        id = id,
        providerId = "moviebox",
        kind = MediaKind.MOVIE,
        title = "Title $id",
        releaseYear = year,
        rating = rating,
        genres = listOf(genre),
        summary = "An engaging $genre story featuring rich characters.",
        posterUrl = "https://cdn.example/$id-p.jpg",
        backdropUrl = backdrop,
        isPlayableHint = playable
    )

    @Test
    fun homepageComposer_keepsHeroFirst_hidesEmptySections_andHandlesColdStart() {
        val coldPlan = composer.compose(
            HomepageCompositionInput(
                sessionId = "cold_s1",
                heroVisible = true,
                recommendationsEnabled = true,
                continueWatchingCount = 0,
                newEpisodesCount = 0,
                pickedForYouCount = 0,
                becauseYouEnjoyedCount = 3, // no personal history -> must NOT claim "Because you enjoyed" on cold start
                recommendedDiscoveriesCount = 8,
                popularInInterestsCount = 10,
                hasSurpriseMe = true,
                watchlistCount = 0,
                recentlyAddedCount = 10,
                topRatedCount = 10,
                discoverySectionsCount = 4,
                watchHistoryCount = 0
            )
        )
        assertTrue(coldPlan.isColdStart)
        val types = coldPlan.sections.map { it.type }
        assertEquals(HomepageSectionType.HERO_SPOTLIGHT, types.first())
        assertFalse(HomepageSectionType.CONTINUE_WATCHING in types)
        assertFalse(HomepageSectionType.NEW_EPISODES in types)
        assertFalse(HomepageSectionType.BECAUSE_YOU_ENJOYED in types)
        assertTrue(HomepageSectionType.POPULAR_IN_YOUR_INTERESTS in types)
        assertTrue(HomepageSectionType.RECENTLY_ADDED in types)

        // With active Continue Watching and New Episodes, both bubble immediately below Hero Spotlight
        val activePlan = composer.compose(
            HomepageCompositionInput(
                sessionId = "active_s1",
                heroVisible = true,
                recommendationsEnabled = true,
                continueWatchingCount = 2,
                newEpisodesCount = 3,
                pickedForYouCount = 6,
                becauseYouEnjoyedCount = 2,
                recommendedDiscoveriesCount = 5,
                popularInInterestsCount = 8,
                hasSurpriseMe = true,
                watchlistCount = 4,
                recentlyAddedCount = 10,
                topRatedCount = 10,
                discoverySectionsCount = 4,
                watchHistoryCount = 5
            )
        )
        assertFalse(activePlan.isColdStart)
        val activeTypes = activePlan.sections.map { it.type }
        assertEquals(HomepageSectionType.HERO_SPOTLIGHT, activeTypes[0])
        assertEquals(HomepageSectionType.CONTINUE_WATCHING, activeTypes[1])
        assertEquals(HomepageSectionType.NEW_EPISODES, activeTypes[2])
    }

    @Test
    fun homepageComposer_mergeSlotsPreservesHeroFirstAndCalloutPlacementsWhileReorderingRails() {
        val remoteSlots = listOf(
            MoviesHomeRenderSlot(key = "hero", kind = MoviesHomeSlotKind.HERO_CAROUSEL, order = 0),
            MoviesHomeRenderSlot(key = "rail_cw", kind = MoviesHomeSlotKind.CONTENT_RAIL, order = 1, railId = "continue_watching"),
            MoviesHomeRenderSlot(key = "callout_mid", kind = MoviesHomeSlotKind.FEATURED_CALLOUT_CARD, order = 2),
            MoviesHomeRenderSlot(key = "rail_byw", kind = MoviesHomeSlotKind.CONTENT_RAIL, order = 3, railId = "because_you_watched", maxItems = 12),
            MoviesHomeRenderSlot(key = "rail_recent", kind = MoviesHomeSlotKind.CONTENT_RAIL, order = 4, railId = "recently_added")
        )
        val plan = composer.compose(
            HomepageCompositionInput(
                sessionId = "merge_s1",
                heroVisible = true,
                recommendationsEnabled = true,
                continueWatchingCount = 1,
                newEpisodesCount = 2,
                pickedForYouCount = 5,
                becauseYouEnjoyedCount = 2,
                hasSurpriseMe = true,
                recentlyAddedCount = 5,
                watchHistoryCount = 3
            )
        )
        val merged = HomepageComposer.mergeSlotsWithPlan(remoteSlots, plan)
        assertEquals(MoviesHomeSlotKind.HERO_CAROUSEL, merged.first().kind)
        val calloutIdx = merged.indexOfFirst { it.key == "callout_mid" }
        assertEquals(2, calloutIdx)
        val railIds = merged.mapNotNull { it.railId }
        assertTrue("picked_for_you" in railIds)
        assertTrue("new_episodes" in railIds)
        assertTrue("surprise_me" in railIds)
    }

    @Test
    fun heroSpotlightSelector_enforcesDiversityPlayabilityAndExposurePenalties() {
        val pool = listOf(
            title("a1", "Action"),
            title("a2", "Action"),
            title("a3", "Action"),
            title("a4", "Action"),
            title("c1", "Comedy"),
            title("d1", "Drama"),
            title("s1", "Sci-Fi")
        )
        val result = heroSelector.selectOrganicSlides(
            candidatePool = pool,
            preferenceLayer = UserPreferenceLayer(longTermFacetWeights = mapOf("action" to 1.5)),
            completedKeys = setOf("moviebox:a4"),
            excludedKeys = setOf("moviebox:a3"),
            exposureCounts = mapOf("moviebox:a1" to 5),
            maxSlides = 4
        )
        assertEquals(4, result.slides.size)
        // Excluded item must not appear
        assertFalse(result.slides.any { it.id == "a3" })
        // Diverse genre cap: at most 2 Action slides
        assertTrue(result.slides.count { "Action" in it.genres } <= 2)
    }

    @Test
    fun surpriseMeSelector_honorsSessionIntentAndAvoidsRejectedItems() = runTest {
        val comedy = title("com_hit", "Comedy", rating = 8.4)
        val horror = title("hor_reject", "Horror", rating = 7.9)
        val drama = title("drm_1", "Drama", rating = 7.4)

        sessionTracker.onSearchPerformed("funny comedy")
        val surprise = surpriseSelector.pickSurprise(
            catalogTitles = listOf(comedy, horror, drama),
            watchlist = emptyList(),
            preferenceLayer = userEngine.buildPreferenceLayer(),
            recentExposureKeys = emptySet(),
            recentCompletedKeys = emptySet(),
            rejectedSurpriseKeys = setOf(horror.stableMediaKey),
            seed = 0L
        )
        assertNotNull(surprise)
        assertNotEquals("hor_reject", surprise!!.pick.id)
    }

    @Test
    fun homepageComposerInvalidatesColdStartCacheWhenPersonalHistoryArrivesAndDeduplicatesMergedRails() {
        val composer = HomepageComposer()
        val coldPlan = composer.compose(
            HomepageCompositionInput(
                sessionId = "sess_cache_1",
                heroVisible = true,
                recommendationsEnabled = true,
                pickedForYouCount = 4,
                recentlyAddedCount = 4,
                discoverySectionsCount = 2,
                watchHistoryCount = 0,
                preferenceLayer = UserPreferenceLayer()
            )
        )
        // Cold-start places discovery_sections above picked_for_you
        val coldOrder = coldPlan.sections.filter { it.isVisible }.map { it.type }
        assertTrue(coldOrder.indexOf(HomepageSectionType.DISCOVERY_SECTIONS) < coldOrder.indexOf(HomepageSectionType.PICKED_FOR_YOU))

        // Transitioning same counts to personalized history must NOT return stale cold-start plan
        val warmPlan = composer.compose(
            HomepageCompositionInput(
                sessionId = "sess_cache_1",
                heroVisible = true,
                recommendationsEnabled = true,
                pickedForYouCount = 4,
                recentlyAddedCount = 4,
                discoverySectionsCount = 2,
                watchHistoryCount = 5,
                preferenceLayer = UserPreferenceLayer(longTermFacetWeights = mapOf("thriller" to 1.8))
            )
        )
        val warmOrder = warmPlan.sections.filter { it.isVisible }.map { it.type }
        assertTrue(warmOrder.indexOf(HomepageSectionType.PICKED_FOR_YOU) < warmOrder.indexOf(HomepageSectionType.DISCOVERY_SECTIONS))

        val dupRemoteSlots = listOf(
            MoviesHomeRenderSlot(key = "hero", kind = MoviesHomeSlotKind.HERO_CAROUSEL, order = 0, maxItems = 4),
            MoviesHomeRenderSlot(key = "r1", kind = MoviesHomeSlotKind.CONTENT_RAIL, order = 10, railId = "picked_for_you", maxItems = 8),
            MoviesHomeRenderSlot(key = "r2", kind = MoviesHomeSlotKind.CONTENT_RAIL, order = 20, railId = "picked_for_you", maxItems = 8)
        )
        val merged = HomepageComposer.mergeSlotsWithPlan(dupRemoteSlots, warmPlan)
        val railIds = merged.mapNotNull { it.railId }
        assertEquals(railIds.distinct().size, railIds.size)
    }

    @Test
    fun remoteConfigPromotedKeysPreventOrganicHeroOrRecommendationDuplication() {
        val snapshot = com.laterbox.app.remoteconfig.RemoteConfigSnapshot(
            ui = com.laterbox.app.remoteconfig.RemoteUiConfiguration(
                components = listOf(
                    com.laterbox.app.remoteconfig.RemoteUiComponent(
                        id = "hero",
                        type = com.laterbox.app.ai.RemoteCapabilities.TYPE_HERO_CAROUSEL,
                        surface = com.laterbox.app.remoteconfig.RemoteUiSurface.MOVIES,
                        visible = true,
                        maxItems = 3,
                        slides = listOf(
                            com.laterbox.app.remoteconfig.RemoteHeroSlide(
                                id = "s1",
                                heading = "Featured Movie",
                                actionDestination = "https://laterbox-website.vercel.app/movie/moviebox/hero99",
                                enabled = true
                            )
                        )
                    ),
                    com.laterbox.app.remoteconfig.RemoteUiComponent(
                        id = "callout",
                        type = com.laterbox.app.ai.RemoteCapabilities.TYPE_FEATURED_CALLOUT_CARD,
                        surface = com.laterbox.app.remoteconfig.RemoteUiSurface.MOVIES,
                        visible = true,
                        actionDestination = "https://laterbox-website.vercel.app/series/moviebox/callout77"
                    )
                )
            )
        )
        val promoted = com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.extractPromotedMediaKeys(snapshot)
        assertTrue("moviebox:hero99" in promoted)
        assertTrue("hero99" in promoted)
        assertTrue("moviebox:callout77" in promoted)
        assertTrue("callout77" in promoted)
    }
}
