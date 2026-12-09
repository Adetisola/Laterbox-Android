package com.laterbox.app.perf

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.intelligence.SessionIntentTracker
import com.laterbox.app.intelligence.UserUnderstandingEngine
import com.laterbox.app.intelligence.UserUnderstandingRepository
import com.laterbox.app.intelligence.model.CandidateSource
import com.laterbox.app.intelligence.model.RecommendationCandidate
import com.laterbox.app.intelligence.model.RecommendationRankingConfig
import com.laterbox.app.intelligence.model.UserPreferenceLayer
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.ui.downloads.DownloadedSeriesGrouper
import com.laterbox.app.movies.data.download.MoviesDownloadBridge
import com.laterbox.app.movies.data.local.MoviesCacheJsonCodec
import com.laterbox.app.movies.domain.engine.ContentUnderstandingEngine
import com.laterbox.app.movies.domain.engine.MediaContentAnalyzer
import com.laterbox.app.movies.domain.engine.MovieBoxPriorityDeduplicator
import com.laterbox.app.movies.domain.engine.RecommendationRanker
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.SectionStyle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * Deterministic performance benchmark suite for Laterbox Android hot paths.
 *
 * Measures wall-clock median latency (in milliseconds) after warmup across:
 * 1. ContentUnderstandingEngine + MediaContentAnalyzer cold analysis (300 titles)
 * 2. Cross-genre pairwise similarity computation (2,500 pairs)
 * 3. RecommendationRanker multi-factor ranking + MMR diversity (250 candidates -> top 60)
 * 4. MovieBoxPriorityDeduplicator multi-provider catalog deduplication (400 titles)
 * 5. DownloadedSeriesGrouper grouping (200 episodes + 20 movies)
 * 6. MoviesCacheJsonCodec HomeFeed encode + decode round-trip (12 sections, 180 titles)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LaterboxPerformanceBenchmarkSuiteTest {

    private lateinit var db: LaterboxDatabase

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun buildCatalog(count: Int): List<MovieTitleSummary> {
        val genrePools = listOf(
            listOf("Sci-Fi", "Thriller", "Action"),
            listOf("Drama", "Crime", "Mystery"),
            listOf("Comedy", "Romance", "Family"),
            listOf("Horror", "Supernatural", "Mystery"),
            listOf("Action & Adventure", "Fantasy", "Anime"),
            listOf("Documentary", "History", "Biography"),
            listOf("Thriller", "Conspiracy", "War & Politics"),
            listOf("Sci-Fi & Fantasy", "Adventure", "Drama")
        )
        val countries = listOf("United States", "South Korea", "United Kingdom", "Japan", "Nigeria", "France", "India")
        val languages = listOf("en", "ko", "en", "ja", "en", "fr", "hi")
        val summaries = listOf(
            "A haunted detective investigates a cold case conspiracy involving an estranged daughter, a shadowy syndicate, and a ticking clock heist across a dystopian metropolis.",
            "In deep space aboard a stranded starship, an unlikely duo of astronauts uncovers an artificial intelligence simulation and a time loop threatening humanity.",
            "A heartwarming coming-of-age comedy set in a sleepy coastal town where two rival high school friends reunite for a cross-country road trip and second chance at love.",
            "A brutal underworld kingpin seeks ruthless vengeance after a double-cross betrayal, sparking a cat-and-mouse manhunt with a forensic profiler.",
            "Chronicles the true story of an underdog boxer and his mentor preparing for an epic championship tournament against impossible odds."
        )
        val castPools = listOf(
            listOf("Cillian Murphy", "Florence Pugh", "Robert Downey Jr.", "Emily Blunt"),
            listOf("Song Kang-ho", "Bae Doona", "Lee Jung-jae", "Park So-dam"),
            listOf("Zendaya Coleman", "Timothee Chalamet", "Rebecca Ferguson", "Oscar Isaac"),
            listOf("Idris Elba", "Viola Davis", "Denzel Washington", "Lupita Nyong'o")
        )
        val directors = listOf("Christopher Nolan", "Bong Joon-ho", "Denis Villeneuve", "Greta Gerwig")
        val providers = listOf("moviebox", "tmdb", "tvmaze", "ia")

        return (1..count).map { i ->
            val kind = if (i % 3 == 0) MediaKind.TV_SERIES else MediaKind.MOVIE
            val provider = providers[i % providers.size]
            val year = 2005 + (i % 22)
            MovieTitleSummary(
                id = "title_$i",
                providerId = provider,
                kind = kind,
                title = "Chronicles of Horizon ${i % 45}: Part ${(i % 3) + 1}",
                releaseYear = year,
                releaseDate = "$year-0${(i % 9) + 1}-15",
                rating = 5.5 + ((i * 7) % 40) / 10.0,
                genres = genrePools[i % genrePools.size],
                posterUrl = "https://cdn.example.com/posters/$i.jpg",
                backdropUrl = "https://cdn.example.com/backdrops/$i.jpg",
                summary = summaries[i % summaries.size],
                country = countries[i % countries.size],
                language = languages[i % languages.size],
                durationMinutes = 95 + (i % 65),
                imdbId = if (i % 4 == 0) "tt${1000000 + (i % 90)}" else null,
                castNames = castPools[i % castPools.size],
                directorNames = listOf(directors[i % directors.size]),
                popularityScore = ((i * 13) % 100) / 100.0,
                addedAtMs = 1_750_000_000_000L - (i * 86_400_000L)
            )
        }
    }

    private fun measureMedianMs(warmup: Int = 2, iterations: Int = 9, block: () -> Unit): Double {
        repeat(warmup) { block() }
        val samples = DoubleArray(iterations) {
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / 1_000_000.0
        }
        samples.sort()
        return samples[samples.size / 2]
    }

    @Test
    fun runAllHotPathBenchmarks() = runBlocking {
        val catalog300 = buildCatalog(300)
        val catalog400 = buildCatalog(400)
        val fixedNow = 1_760_000_000_000L

        // 1. Cold ContentUnderstandingEngine + MediaContentAnalyzer analysis (300 titles)
        val contentEngine = ContentUnderstandingEngine(nowMs = { fixedNow }, maxCacheEntries = 500)
        val analyzeMs = measureMedianMs(warmup = 2, iterations = 9) {
            contentEngine.clearCache()
            // Force cold MediaContentAnalyzer by varying summary slightly or clearing via unique items
            for (item in catalog300) {
                contentEngine.analyze(item)
            }
        }

        // 1b. Strictly cold MediaContentAnalyzer.analyze (unique keys each iteration)
        var coldRun = 0
        val coldAnalyzerMs = measureMedianMs(warmup = 1, iterations = 7) {
            coldRun++
            val prefix = "cold${coldRun}_"
            for (item in catalog300) {
                MediaContentAnalyzer.analyze(item.copy(id = prefix + item.id))
            }
        }

        // 2. Pairwise computeCrossGenreSimilarity (2,500 pairs)
        contentEngine.clearCache()
        val profiles = catalog300.take(100).map { contentEngine.analyze(it) }
        var simSum = 0.0
        val similarityMs = measureMedianMs(warmup = 2, iterations = 9) {
            var acc = 0.0
            for (i in 0 until 50) {
                val seed = profiles[i]
                for (j in 50 until 100) {
                    acc += contentEngine.computeCrossGenreSimilarity(seed, profiles[j])
                }
            }
            simSum = acc
        }
        assertTrue(simSum > 0.0)

        // 3. RecommendationRanker.rank with MMR (250 candidates -> top 60)
        val sessionIntentTracker = SessionIntentTracker(nowMs = { fixedNow })
        sessionIntentTracker.onSearchPerformed("sci fi space thriller", listOf("sci_fi", "thriller"))
        val userPrefs = com.laterbox.app.data.preferences.UserPreferencesRepository(ApplicationProvider.getApplicationContext())
        val userRepo = UserUnderstandingRepository(db.intelligenceDao(), userPrefs, db.moviesDao(), db.savedLinkDao())
        val userEngine = UserUnderstandingEngine(userRepo, db.moviesDao(), sessionIntentTracker, nowMs = { fixedNow })
        val ranker = RecommendationRanker(contentEngine, userEngine, sessionIntentTracker, nowMs = { fixedNow })
        val candidates = catalog300.take(250).mapIndexed { idx, item ->
            RecommendationCandidate(
                item = item,
                sources = setOf(
                    if (idx % 3 == 0) CandidateSource.SIMILAR_TITLES else CandidateSource.DISCOVERY_EXPLORATION
                ),
                seedScoreHint = 0.65
            )
        }
        val prefLayer = UserPreferenceLayer(
            longTermFacetWeights = mapOf(
                "sci_fi" to 1.8, "thriller" to 1.5, "mystery" to 1.2, "crime" to 1.1,
                "ai_technology" to 1.4, "space_exploration" to 1.3, "dark_gritty" to 1.0,
                "tense_suspenseful" to 1.1, "conspiracy_coverup" to 1.25, "heist_caper" to 0.9,
                "drama" to 0.8, "action" to 0.7, "korean" to 1.0, "hollywood_us" to 0.6
            ),
            recentBehavioralWeights = mapOf(
                "sci_fi" to 1.4, "thriller" to 1.2, "time_memory" to 1.1, "mystery" to 0.9,
                "dark_gritty" to 0.85, "space_opera" to 1.0
            ),
            explicitLikedMediaKeys = setOf(catalog300[0].stableMediaKey, catalog300[5].stableMediaKey),
            explicitDislikedMediaKeys = setOf(catalog300[10].stableMediaKey),
            negativeExclusions = setOf(catalog300[10].stableMediaKey),
            negativeAttributeNudges = mapOf("horror" to 0.7, "supernatural_curse" to 0.6),
            sessionIntent = sessionIntentTracker.currentIntentSnapshot()
        )
        val config = RecommendationRankingConfig(maxResultCount = 60, mmrLambda = 0.72)
        var rankedSize = 0
        val rankerMs = measureMedianMs(warmup = 2, iterations = 7) {
            ranker.invalidateCache()
            val ranked = runBlocking {
                ranker.rank(
                    candidates = candidates,
                    preferenceLayer = prefLayer,
                    config = config,
                    cacheKey = null
                )
            }
            rankedSize = ranked.size
        }
        assertEquals(60, rankedSize)

        // 4. MovieBoxPriorityDeduplicator (400 multi-provider summaries)
        var dedupedSize = 0
        val dedupeMs = measureMedianMs(warmup = 2, iterations = 9) {
            dedupedSize = MovieBoxPriorityDeduplicator.deduplicateSummariesPreferringMovieBox(catalog400).size
        }
        assertTrue(dedupedSize > 0)

        // 5. DownloadedSeriesGrouper (200 episodes across 10 series + 20 movies)
        val assets = (1..200).map { i ->
            val seriesIdx = (i % 10) + 1
            val season = ((i / 10) % 4) + 1
            val ep = (i % 12) + 1
            MediaAsset(
                id = "asset_$i",
                savedLinkId = null,
                sourcePlatform = "moviebox",
                originalSourceUrl = "https://cdn.example.com/v/$i.mp4",
                title = "Horizon Show $seriesIdx · S${season} · E$ep (1080p)",
                mimeType = "video/mp4",
                mediaType = MediaType.VIDEO,
                localPath = "/storage/emulated/0/Movies/$i.mp4",
                exportedUri = null,
                fileSize = 250_000_000L,
                durationMs = 2_700_000L,
                width = 1920,
                height = 1080,
                qualityLabel = "1080p",
                checksum = "chk_$i",
                createdAt = 1_700_000_000_000L + i * 1_000L,
                contentCategory = MoviesDownloadBridge.CATEGORY_EPISODE,
                sourceRef = "moviebox|series_$seriesIdx|$season|$ep|1080p",
                album = "Horizon Show $seriesIdx"
            )
        } + (1..20).map { m ->
            MediaAsset(
                id = "movie_$m",
                savedLinkId = null,
                sourcePlatform = "moviebox",
                originalSourceUrl = "https://cdn.example.com/m/$m.mp4",
                title = "Feature Movie $m (1080p)",
                mimeType = "video/mp4",
                mediaType = MediaType.VIDEO,
                localPath = "/storage/emulated/0/Movies/m$m.mp4",
                exportedUri = null,
                fileSize = 1_200_000_000L,
                durationMs = 6_400_000L,
                width = 1920,
                height = 1080,
                qualityLabel = "1080p",
                checksum = "mchk_$m",
                createdAt = 1_700_000_000_000L + m * 5_000L,
                contentCategory = MoviesDownloadBridge.CATEGORY_MOVIE,
                sourceRef = "moviebox|movie_$m"
            )
        }
        var groupedCount = 0
        val grouperMs = measureMedianMs(warmup = 2, iterations = 11) {
            groupedCount = DownloadedSeriesGrouper.group(assets).size
        }
        assertEquals(30, groupedCount)

        // 6. MoviesCacheJsonCodec encode + decode full HomeFeed (12 sections, 180 items)
        val sections = (1..12).map { s ->
            BrowseSection(
                id = "sec_$s",
                title = "Section $s",
                subtitle = "Curated section $s",
                style = SectionStyle.RAIL,
                items = catalog300.subList((s - 1) * 15, s * 15)
            )
        }
        val feed = MoviesHomeFeed(
            featuredBanners = catalog300.take(6),
            sections = sections,
            genres = listOf("Sci-Fi", "Thriller", "Drama", "Action", "Comedy", "Horror")
        )
        var decodedFeed: MoviesHomeFeed? = null
        val jsonCodecMs = measureMedianMs(warmup = 2, iterations = 9) {
            val encoded = MoviesCacheJsonCodec.encodeHomeFeed(feed)
            decodedFeed = MoviesCacheJsonCodec.decodeHomeFeed(encoded)
        }
        assertNotNull(decodedFeed)
        assertEquals(12, decodedFeed?.sections?.size)

        val totalMs = analyzeMs + coldAnalyzerMs + similarityMs + rankerMs + dedupeMs + grouperMs + jsonCodecMs
        println(
            String.format(
                Locale.US,
                "PERF_BENCHMARK_SUMMARY | analyze300=%.2fms | coldAnalyzer300=%.2fms | similarity2500=%.2fms | rankerMmr250=%.2fms | dedupe400=%.2fms | grouper220=%.2fms | jsonCodec180=%.2fms | TOTAL=%.2fms",
                analyzeMs,
                coldAnalyzerMs,
                similarityMs,
                rankerMs,
                dedupeMs,
                grouperMs,
                jsonCodecMs,
                totalMs
            )
        )
    }
}
