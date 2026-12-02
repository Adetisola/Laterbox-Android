package com.laterbox.app.intelligence

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.IntelligenceSurfaceScope
import com.laterbox.app.data.local.entity.TasteFacetType
import com.laterbox.app.data.local.entity.TitleReaction
import com.laterbox.app.data.local.entity.UserTasteFacetEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.local.LocalExperienceEvaluator
import com.laterbox.app.intelligence.model.BrowsingContext
import com.laterbox.app.intelligence.model.CandidateSource
import com.laterbox.app.intelligence.model.ExperimentDefinition
import com.laterbox.app.intelligence.model.ExperienceSignalType
import com.laterbox.app.intelligence.model.RecommendationRankingConfig
import com.laterbox.app.movies.data.local.entity.HiddenTitleEntity
import com.laterbox.app.movies.domain.engine.CandidateGenerationInput
import com.laterbox.app.movies.domain.engine.ContentUnderstandingEngine
import com.laterbox.app.movies.domain.engine.RecommendationCandidateGenerator
import com.laterbox.app.movies.domain.engine.RecommendationRanker
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ExperienceIntelligenceEngineTest {

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var userRepo: UserUnderstandingRepository
    private lateinit var signalLogger: IntelligenceSignalLogger
    private lateinit var contentEngine: ContentUnderstandingEngine
    private lateinit var sessionTracker: SessionIntentTracker
    private lateinit var userEngine: UserUnderstandingEngine
    private lateinit var candidateGenerator: RecommendationCandidateGenerator
    private lateinit var ranker: RecommendationRanker
    private lateinit var evaluator: LocalExperienceEvaluator
    private var fakeNowMs: Long = 1_760_000_000_000L
    private var syncTriggers: Int = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStore = PreferenceDataStoreFactory.create(
            produceFile = { File(context.cacheDir, "ei_engine_test_${System.nanoTime()}.preferences_pb") }
        )
        prefsRepo = UserPreferencesRepository(context, dataStore)
        userRepo = UserUnderstandingRepository(
            intelligenceDao = db.intelligenceDao(),
            userPreferencesRepository = prefsRepo,
            moviesDao = db.moviesDao(),
            savedLinkDao = db.savedLinkDao(),
            nowMs = { fakeNowMs }
        )
        syncTriggers = 0
        signalLogger = IntelligenceSignalLogger(
            intelligenceDao = db.intelligenceDao(),
            userUnderstandingRepository = userRepo,
            userPreferencesRepository = prefsRepo,
            nowMs = { fakeNowMs },
            onSignalLogged = { syncTriggers++ }
        )
        contentEngine = ContentUnderstandingEngine(nowMs = { fakeNowMs })
        sessionTracker = SessionIntentTracker(nowMs = { fakeNowMs })
        userEngine = UserUnderstandingEngine(
            userUnderstandingRepository = userRepo,
            moviesDao = db.moviesDao(),
            sessionIntentTracker = sessionTracker,
            nowMs = { fakeNowMs }
        )
        candidateGenerator = RecommendationCandidateGenerator(contentEngine, sessionTracker)
        ranker = RecommendationRanker(contentEngine, userEngine, sessionTracker, nowMs = { fakeNowMs })
        evaluator = LocalExperienceEvaluator(db.experienceEvaluationDao(), prefsRepo, nowMs = { fakeNowMs })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun movie(
        id: String,
        title: String,
        genres: List<String>,
        summary: String,
        year: Int = 2024,
        rating: Double = 7.8,
        cast: List<String> = emptyList(),
        directors: List<String> = emptyList(),
        backdrop: String? = "https://cdn.example/$id-bg.jpg"
    ) = MovieTitleSummary(
        id = id,
        providerId = "moviebox",
        kind = MediaKind.MOVIE,
        title = title,
        releaseYear = year,
        rating = rating,
        genres = genres,
        summary = summary,
        posterUrl = "https://cdn.example/$id-poster.jpg",
        backdropUrl = backdrop,
        castNames = cast,
        directorNames = directors
    )

    @Test
    fun behavioralMilestones_queueForCloudWhenConsented_andStayLocalOnlyWhenOptedOut() = runTest {
        val sample = movie("m1", "Shadow Play", listOf("Crime"), "A detective investigates a corrupt syndicate.")

        // 1. Default cloudPersonalizationConsent=true queues rich behavioral milestones for /ei/v3/ingest
        signalLogger.logTitleSelected(sample)
        signalLogger.logPlaybackMilestoneLocal(sample, ExperienceSignalType.PLAYBACK_SEEKED, positionMs = 10_000L, durationMs = 120_000L)
        fakeNowMs += 500L
        // Rapid burst within 3s cooldown should still be throttled
        signalLogger.logPlaybackMilestoneLocal(sample, ExperienceSignalType.PLAYBACK_SEEKED, positionMs = 20_000L, durationMs = 120_000L)
        signalLogger.logPlaybackMilestoneLocal(sample, ExperienceSignalType.STORY_COMPLETED, positionMs = 115_000L, durationMs = 120_000L)
        signalLogger.logCollectionCreated(collectionId = 42L)

        assertEquals(4, syncTriggers)
        val pendingForCloud = db.intelligenceDao().getPendingSignalsForSync(50)
        // 1 TITLE_SELECTED + 1 throttled PLAYBACK_SEEKED + 1 STORY_COMPLETED + 1 COLLECTION_CREATED = 4
        assertEquals(4, pendingForCloud.size)
        assertTrue(pendingForCloud.all { it.syncState == "PENDING" })

        // 2. Withdrawing consent keeps new milestones strictly LOCAL_ONLY and never wakes cloud sync
        prefsRepo.setCloudPersonalizationConsent(enabled = false, explicitlySet = true)
        db.intelligenceDao().cancelPendingCloudSignals("consent_withdrawn")
        assertTrue(db.intelligenceDao().getPendingSignalsForSync(50).isEmpty())

        fakeNowMs += 10_000L
        signalLogger.logTitleSelected(sample)
        signalLogger.logPlaybackMilestoneLocal(sample, ExperienceSignalType.PLAYBACK_SEEKED, positionMs = 30_000L, durationMs = 120_000L)
        assertEquals(4, syncTriggers)
        assertTrue(db.intelligenceDao().getPendingSignalsForSync(50).isEmpty())
        val allSignals = db.intelligenceDao().getRecentSignalsSnapshot(50)
        assertEquals(2, allSignals.count { it.syncState == "LOCAL_ONLY" })
    }

    @Test
    fun contentUnderstanding_detectsCrossGenreThematicAndStorylineSimilarity() {
        val sciFiSurvival = movie(
            id = "scifi_1",
            title = "Orbital Fallout",
            genres = listOf("Sci-Fi"),
            summary = "Stranded on a hostile wasteland after betrayal, a rookie engineer and a hardened mentor survive against lethal storms on a revenge mission.",
            cast = listOf("Elena Vance", "Marcus Cole")
        )
        val westernRevenge = movie(
            id = "west_1",
            title = "Dust & Iron",
            genres = listOf("Western"),
            summary = "After a brutal betrayal in the frontier wilderness, an apprentice and a veteran tracker must survive ambush to seek revenge.",
            cast = listOf("Marcus Cole")
        )
        val slapstickRomcom = movie(
            id = "rom_1",
            title = "Bakery Hearts",
            genres = listOf("Romance", "Comedy"),
            summary = "Two rival pastry chefs accidentally swap wedding cakes in sunny Paris."
        )

        val seedProfile = contentEngine.analyze(sciFiSurvival)
        val crossGenreProfile = contentEngine.analyze(westernRevenge)
        val unrelatedProfile = contentEngine.analyze(slapstickRomcom)

        val simCross = contentEngine.computeCrossGenreSimilarity(seedProfile, crossGenreProfile)
        val simUnrelated = contentEngine.computeCrossGenreSimilarity(seedProfile, unrelatedProfile)

        assertTrue("Expected cross-genre revenge/survival/mentor similarity > 0.35, was $simCross", simCross > 0.35)
        assertTrue("Cross-genre thematic match ($simCross) must beat unrelated comedy ($simUnrelated)", simCross > simUnrelated + 0.20)
    }

    @Test
    fun sessionIntentShiftsRecommendationsToComedyWithoutErasingLongTermCrimeTaste() = runTest {
        // Seed long-term strong crime drama preference
        db.intelligenceDao().upsertFacet(
            UserTasteFacetEntity(
                facetKey = "genre:crime",
                facetType = TasteFacetType.ENDURING_INTEREST.name,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                displayLabel = "Crime",
                score = 1.6,
                confidence = 0.9,
                provenance = "MOVIES_HISTORY",
                evidenceSummary = "Repeatedly completed crime dramas",
                firstObservedAtMs = fakeNowMs - 86_400_000L,
                lastReinforcedAtMs = fakeNowMs - 3_600_000L
            )
        )

        val comedyPick = movie("com1", "Midnight Laughs", listOf("Comedy"), "An improv troupe accidentally uncovers a goofy museum mix-up.", year = 2025, rating = 8.1)
        val crimePick = movie("crm1", "Precinct Nine", listOf("Crime"), "Detectives trace a quiet financial trail across three cities.", year = 2023, rating = 7.6)

        val layerBefore = userEngine.buildPreferenceLayer()
        assertFalse(layerBefore.sessionIntent.hasIntentSignals)

        // User opens session intending comedy via search & browsing
        sessionTracker.onSearchPerformed("funny comedy tonight")
        sessionTracker.onTitleOpened(comedyPick, contentEngine.analyze(comedyPick), BrowsingContext.SEARCH)

        val layerDuring = userEngine.buildPreferenceLayer()
        assertTrue(layerDuring.longTermFacetWeights.containsKey("crime"))
        assertTrue(layerDuring.sessionIntent.recentSearchGenres.containsKey("comedy"))

        val candidates = candidateGenerator.generate(
            CandidateGenerationInput(
                catalogTitles = listOf(comedyPick, crimePick),
                preferenceLayer = layerDuring
            )
        )
        val ranked = ranker.rank(
            candidates = candidates,
            preferenceLayer = layerDuring,
            config = RecommendationRankingConfig()
        )
        assertEquals(2, ranked.size)
        assertTrue(
            "Comedy intent score (${ranked.first { it.candidate.item.id == "com1" }.breakdown.intent}) should spike in session",
            ranked.first { it.candidate.item.id == "com1" }.breakdown.intent > 0.65
        )
    }

    @Test
    fun explicitDislikeAndHiddenExclusionsAreFilteredBeforeRankingAndOutweighWeakPreference() = runTest {
        // Weak inferred horror interest
        db.intelligenceDao().upsertFacet(
            UserTasteFacetEntity(
                facetKey = "genre:horror",
                facetType = TasteFacetType.SHORT_TERM_INTENT.name,
                surfaceScope = IntelligenceSurfaceScope.MOVIES.name,
                displayLabel = "Horror",
                score = 0.4,
                confidence = 0.5,
                provenance = "DETAIL_OPEN",
                evidenceSummary = "Opened once",
                firstObservedAtMs = fakeNowMs - 10_000L,
                lastReinforcedAtMs = fakeNowMs - 10_000L
            )
        )

        val dislikedHorror = movie("h1", "Haunted Cabin", listOf("Horror"), "Teens get trapped in a haunted cabin.")
        val hiddenTitle = movie("a1", "Hidden Action", listOf("Action"), "Explosive chase across the bridge.")
        val sameDislikedGenre = movie("h2", "Attic Shadows", listOf("Horror"), "A cursed mirror haunts a family home.")
        val freshSciFi = movie("s1", "Starlight Bridge", listOf("Sci-Fi"), "Astronauts chart a distant habitable moon.", year = 2025, rating = 8.4)

        userRepo.setTitleReaction(dislikedHorror, TitleReaction.DISLIKE)
        db.moviesDao().upsertHiddenTitle(
            HiddenTitleEntity(
                mediaKey = hiddenTitle.stableMediaKey,
                compositeId = hiddenTitle.compositeId,
                providerId = hiddenTitle.providerId,
                titleId = hiddenTitle.id,
                canonicalId = hiddenTitle.canonicalId,
                kind = hiddenTitle.kind.name,
                title = hiddenTitle.title,
                hiddenAt = fakeNowMs
            )
        )

        val layer = userEngine.buildPreferenceLayer()
        val candidates = candidateGenerator.generate(
            CandidateGenerationInput(
                catalogTitles = listOf(dislikedHorror, hiddenTitle, sameDislikedGenre, freshSciFi),
                preferenceLayer = layer
            )
        )
        val candIds = candidates.map { it.item.id }.toSet()
        assertFalse("Disliked title must be excluded before ranking", "h1" in candIds)
        assertFalse("Hidden title must be excluded before ranking", "a1" in candIds)

        val ranked = ranker.rank(candidates, layer)
        assertEquals("s1", ranked.first().candidate.item.id)
        val horrorBreakdown = ranked.first { it.candidate.item.id == "h2" }.breakdown
        assertTrue("Negative penalty for disliked genre must outweigh weak inferred preference", horrorBreakdown.negativePenalty >= 0.6)
    }

    @Test
    fun localExperienceEvaluator_computesKpisAndAssignsDeterministicVariantWithoutHardwareIds() = runTest {
        evaluator.recordMetric(LocalExperienceEvaluator.MetricType.REC_SHOWN, "movies_home")
        evaluator.recordMetric(LocalExperienceEvaluator.MetricType.REC_SHOWN, "movies_home")
        evaluator.recordMetric(LocalExperienceEvaluator.MetricType.REC_SELECTED, "movies_home")
        evaluator.recordMetric(LocalExperienceEvaluator.MetricType.REC_PLAYBACK_START, "movie_player")
        evaluator.recordMetric(LocalExperienceEvaluator.MetricType.SEARCH_PERFORMED, "search")
        evaluator.recordMetric(LocalExperienceEvaluator.MetricType.SEARCH_SELECTED, "search")

        val kpis = evaluator.computeKpis(windowDays = 7)
        assertEquals(2, kpis.recommendationsShown)
        assertEquals(1, kpis.recommendationsSelected)
        assertEquals(0.5, kpis.recommendationSelectionRate, 0.001)
        assertEquals(1.0, kpis.searchSuccessRate, 0.001)

        val exp = ExperimentDefinition(
            experimentKey = "home_reranker_v1",
            variants = listOf("control", "treatment"),
            trafficWeights = listOf(50, 50)
        )
        val variantFirst = evaluator.getOrAssignVariant(exp)
        val variantSecond = evaluator.getOrAssignVariant(exp)
        assertEquals(variantFirst, variantSecond)
        assertTrue(variantFirst in exp.variants)
    }
}
