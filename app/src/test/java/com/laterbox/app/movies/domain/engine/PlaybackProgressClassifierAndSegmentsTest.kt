package com.laterbox.app.movies.domain.engine

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.intelligence.model.PlaybackProgressState
import com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider
import com.laterbox.app.movies.data.provider.MovieBoxProvider
import com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider
import com.laterbox.app.movies.data.provider.TvMazeSeriesProvider
import com.laterbox.app.movies.data.repository.MoviesRepositoryImpl
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackProgressClassifierAndSegmentsTest {

    @get:Rule
    val mainDispatcherRule = com.laterbox.app.util.MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var db: LaterboxDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var server: MockWebServer
    private var fakeNowMs: Long = 1_760_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LaterboxDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = UserPreferencesRepository(
            context,
            PreferenceDataStoreFactory.create { File(context.cacheDir, "prog_seg_${System.nanoTime()}.preferences_pb") }
        )
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    @Test
    fun classifier_enforcesFivePercentPlusMeaningfulDuration_andNeverAutoCompletesAt95Percent() {
        val twoHourMovieDur = 7_200_000L // 120m; 5% = 6m, min = 2m
        // 30s in a 120m movie (< 5% AND < 2m) -> NOT_STARTED, excluded from Continue Watching
        val briefOpen = PlaybackProgressClassifier.classify(
            PlaybackProgressClassifier.Input(
                kind = MediaKind.MOVIE,
                positionMs = 30_000L,
                durationMs = twoHourMovieDur,
                cumulativeWatchedDeltaMs = 15_000L,
                nowMs = fakeNowMs
            )
        )
        assertEquals(PlaybackProgressState.NOT_STARTED, briefOpen.progressState)
        assertFalse(briefOpen.isEligibleForContinueWatching)
        assertFalse(briefOpen.isCompleted)

        // 7m in -> >= 5% AND >= 2m -> IN_PROGRESS
        val inProgress = PlaybackProgressClassifier.classify(
            PlaybackProgressClassifier.Input(
                kind = MediaKind.MOVIE,
                positionMs = 420_000L,
                durationMs = twoHourMovieDur,
                previousCumulativeWatchedMs = 15_000L,
                cumulativeWatchedDeltaMs = 30_000L,
                nowMs = fakeNowMs
            )
        )
        assertEquals(PlaybackProgressState.IN_PROGRESS, inProgress.progressState)
        assertTrue(inProgress.isEligibleForContinueWatching)

        // 96% genuine watch without outro -> STORY_COMPLETED (fallback watched completion)
        val at96Percent = PlaybackProgressClassifier.classify(
            PlaybackProgressClassifier.Input(
                kind = MediaKind.MOVIE,
                positionMs = 6_912_000L,
                durationMs = twoHourMovieDur,
                previousState = PlaybackProgressState.IN_PROGRESS,
                previousPositionMs = 6_850_000L,
                previousCumulativeWatchedMs = 600_000L,
                cumulativeWatchedDeltaMs = 15_000L,
                isGenuineTick = true,
                isPlaybackEnded = false,
                nowMs = fakeNowMs
            )
        )
        assertEquals(PlaybackProgressState.STORY_COMPLETED, at96Percent.progressState)
        assertFalse(at96Percent.isEligibleForContinueWatching)
        assertTrue(at96Percent.isCompleted)
    }

    @Test
    fun classifier_protectsAgainstAccidentalForwardSeek_andSeparatesStoryFromPlaybackCompletion() {
        val dur = 2_400_000L // 40m episode

        // Accidental scrub straight from 30s to 39m without meaningful accumulated playback
        val accidentalJump = PlaybackProgressClassifier.classify(
            PlaybackProgressClassifier.Input(
                kind = MediaKind.TV_SERIES,
                positionMs = 2_340_000L,
                durationMs = dur,
                previousState = PlaybackProgressState.IN_PROGRESS,
                previousPositionMs = 30_000L,
                previousCumulativeWatchedMs = 25_000L,
                cumulativeWatchedDeltaMs = 0L,
                isGenuineTick = false,
                outroStartMs = 2_280_000L,
                nowMs = fakeNowMs
            )
        )
        assertEquals(PlaybackProgressState.NEAR_COMPLETION, accidentalJump.progressState)
        assertFalse(accidentalJump.isCompleted)

        // Genuine playback reaches outro without post-credits -> STORY_COMPLETED
        val storyDone = PlaybackProgressClassifier.classify(
            PlaybackProgressClassifier.Input(
                kind = MediaKind.TV_SERIES,
                positionMs = 2_290_000L,
                durationMs = dur,
                previousState = PlaybackProgressState.IN_PROGRESS,
                previousPositionMs = 2_275_000L,
                previousCumulativeWatchedMs = 120_000L,
                cumulativeWatchedDeltaMs = 15_000L,
                isGenuineTick = true,
                outroStartMs = 2_280_000L,
                hasPostCreditsOrPreview = false,
                nowMs = fakeNowMs
            )
        )
        assertEquals(PlaybackProgressState.STORY_COMPLETED, storyDone.progressState)
        assertNotNull(storyDone.storyCompletedAt)
        assertNull(storyDone.playbackCompletedAt)
        assertFalse(storyDone.isEligibleForContinueWatching)

        // With post-credits present, reaching outro keeps title IN_PROGRESS / NEAR_COMPLETION until STATE_ENDED
        val preservedForPostCredits = PlaybackProgressClassifier.classify(
            PlaybackProgressClassifier.Input(
                kind = MediaKind.TV_SERIES,
                positionMs = 2_290_000L,
                durationMs = dur,
                previousState = PlaybackProgressState.IN_PROGRESS,
                previousPositionMs = 2_275_000L,
                previousCumulativeWatchedMs = 120_000L,
                cumulativeWatchedDeltaMs = 15_000L,
                isGenuineTick = true,
                outroStartMs = 2_280_000L,
                hasPostCreditsOrPreview = true,
                nowMs = fakeNowMs
            )
        )
        assertFalse(preservedForPostCredits.isCompleted)

        // Reaching STATE_ENDED transitions cleanly to PLAYBACK_COMPLETED
        val playbackEnded = PlaybackProgressClassifier.classify(
            PlaybackProgressClassifier.Input(
                kind = MediaKind.TV_SERIES,
                positionMs = dur,
                durationMs = dur,
                previousState = PlaybackProgressState.STORY_COMPLETED,
                previousPositionMs = 2_380_000L,
                previousCumulativeWatchedMs = 180_000L,
                previousStoryCompletedAt = fakeNowMs - 10_000L,
                isPlaybackEnded = true,
                nowMs = fakeNowMs
            )
        )
        assertEquals(PlaybackProgressState.PLAYBACK_COMPLETED, playbackEnded.progressState)
        assertNotNull(playbackEnded.playbackCompletedAt)
    }

    @Test
    fun repository_fetchSegmentMarkersAndSaveProgressIntegration() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "subjectId": "8906",
                      "imdbId": "tt0944947",
                      "mappingVerified": true,
                      "segments": [
                        {
                          "segmentType": "intro",
                          "startMs": 10000,
                          "endMs": 95000,
                          "source": "introdb",
                          "confidence": 0.92,
                          "matchType": "verified",
                          "adjusted": false,
                          "safeForAutoSeek": true
                        }
                      ],
                      "confirmedAbsent": ["recap"],
                      "attribution": ["Contains data from IntroDB (introdb.app), available under the ODbL."]
                    }
                    """.trimIndent()
                )
        )
        val okHttp = OkHttpClient()
        val baseUrl = server.url("/").toString().trimEnd('/')
        val mbProvider = MovieBoxProvider(
            okHttpClient = okHttp,
            baseUrlProvider = { baseUrl }
        )
        val repo = MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(okHttp, baseUrl),
            tvMazeProvider = TvMazeSeriesProvider(okHttp, baseUrl),
            tmdbProvider = TmdbOptionalMoviesProvider(okHttp, apiKeyProvider = { "" }, baseUrl = baseUrl),
            movieBoxProvider = mbProvider,
            useSampleFixturesOnlyProvider = { false },
            nowMs = { fakeNowMs }
        )

        val markers = repo.fetchSegmentMarkers(
            providerId = MovieBoxProvider.PROVIDER_ID,
            titleId = "8906",
            seasonNumber = 1,
            episodeNumber = 1,
            durationMs = 3_000_000L
        )
        assertNotNull(markers)
        assertEquals("tt0944947", markers!!.imdbId)
        assertTrue(markers.mappingVerified)
        assertEquals(10_000L, markers.introMarker!!.startMs)
        assertEquals(95_000L, markers.introMarker!!.endMs)
        assertTrue(markers.confirmedAbsent.contains(com.laterbox.app.intelligence.model.SegmentType.RECAP))

        // Verify Continue Watching excludes brief open (< 5% & < 2m) and 96% stays in Continue Watching (NEAR_COMPLETION)
        val movie = MovieTitleSummary(
            id = "m_long",
            providerId = "ia",
            kind = MediaKind.MOVIE,
            title = "Long Film",
            sourceBadge = DataSourceBadge.LIVE_INTERNET_ARCHIVE
        )
        repo.saveWatchProgressDetailed(movie, positionMs = 30_000L, durationMs = 7_200_000L, cumulativeWatchedDeltaMs = 15_000L)
        assertTrue("Brief preview under 5% and 2m must stay out of Continue Watching", repo.observeContinueWatching(10).first().isEmpty())

        repo.saveWatchProgressDetailed(movie, positionMs = 6_912_000L, durationMs = 7_200_000L, cumulativeWatchedDeltaMs = 120_000L)
        val cwAt96 = repo.observeContinueWatching(10).first()
        assertEquals(1, cwAt96.size)
        assertEquals(PlaybackProgressState.NEAR_COMPLETION, cwAt96.first().progressState)
        assertFalse(cwAt96.first().isCompleted)
    }

    @Test
    fun recommendationExclusionAndClassifierAgreeAcrossTenCompletionCases() {
        val dur = 6_000_000L // 100m movie
        val contentEngine = ContentUnderstandingEngine()
        val intentTracker = com.laterbox.app.intelligence.SessionIntentTracker()
        val candidateGen = RecommendationCandidateGenerator(contentEngine, intentTracker)

        data class CaseSpec(
            val label: String,
            val kind: MediaKind,
            val posMs: Long,
            val durMs: Long,
            val previousState: PlaybackProgressState = PlaybackProgressState.IN_PROGRESS,
            val previousPosMs: Long = 3_000_000L,
            val prevWatchedMs: Long = 1_500_000L,
            val isEnded: Boolean = false,
            val manualCompleted: Boolean = false,
            val outroStartMs: Long? = null,
            val expectedState: PlaybackProgressState,
            val expectedExcluded: Boolean
        )

        val cases = listOf(
            CaseSpec("94_pct", MediaKind.MOVIE, 5_640_000L, dur, expectedState = PlaybackProgressState.IN_PROGRESS, expectedExcluded = false),
            CaseSpec("95_pct", MediaKind.MOVIE, 5_700_000L, dur, expectedState = PlaybackProgressState.STORY_COMPLETED, expectedExcluded = true),
            CaseSpec("96_pct", MediaKind.MOVIE, 5_760_000L, dur, expectedState = PlaybackProgressState.STORY_COMPLETED, expectedExcluded = true),
            CaseSpec("99_pct", MediaKind.MOVIE, 5_940_000L, dur, expectedState = PlaybackProgressState.STORY_COMPLETED, expectedExcluded = true),
            CaseSpec("100_pct_not_ended", MediaKind.MOVIE, dur, dur, expectedState = PlaybackProgressState.STORY_COMPLETED, expectedExcluded = true),
            CaseSpec(
                "short_form_video_96_pct",
                MediaKind.SHORT_DRAMA,
                96_000L,
                100_000L,
                previousPosMs = 50_000L,
                prevWatchedMs = 45_000L,
                expectedState = PlaybackProgressState.STORY_COMPLETED,
                expectedExcluded = true
            ),
            CaseSpec(
                "missing_duration_tick",
                MediaKind.MOVIE,
                120_000L,
                0L,
                previousState = PlaybackProgressState.NOT_STARTED,
                previousPosMs = 0L,
                prevWatchedMs = 0L,
                expectedState = PlaybackProgressState.NOT_STARTED,
                expectedExcluded = false
            ),
            CaseSpec(
                "accidental_forward_seek_to_end",
                MediaKind.MOVIE,
                dur,
                dur,
                previousState = PlaybackProgressState.NOT_STARTED,
                previousPosMs = 10_000L,
                prevWatchedMs = 10_000L,
                isEnded = true,
                expectedState = PlaybackProgressState.NEAR_COMPLETION,
                expectedExcluded = false
            ),
            CaseSpec(
                "genuine_playback_completion",
                MediaKind.MOVIE,
                dur,
                dur,
                isEnded = true,
                expectedState = PlaybackProgressState.PLAYBACK_COMPLETED,
                expectedExcluded = true
            ),
            CaseSpec(
                "manually_marked_watched",
                MediaKind.MOVIE,
                0L,
                dur,
                manualCompleted = true,
                expectedState = PlaybackProgressState.PLAYBACK_COMPLETED,
                expectedExcluded = true
            ),
            CaseSpec(
                "story_completed_at_outro",
                MediaKind.MOVIE,
                5_450_000L,
                dur,
                outroStartMs = 5_400_000L,
                expectedState = PlaybackProgressState.STORY_COMPLETED,
                expectedExcluded = true
            )
        )

        for (c in cases) {
            val classified = PlaybackProgressClassifier.classify(
                PlaybackProgressClassifier.Input(
                    kind = c.kind,
                    positionMs = c.posMs,
                    durationMs = c.durMs,
                    previousState = c.previousState,
                    previousPositionMs = c.previousPosMs,
                    previousCumulativeWatchedMs = c.prevWatchedMs,
                    isPlaybackEnded = c.isEnded,
                    isGenuineTick = !c.manualCompleted && (c.isEnded || c.posMs > c.previousPosMs),
                    manualCompleted = c.manualCompleted,
                    outroStartMs = c.outroStartMs
                )
            )
            assertEquals("Classifier state mismatch for ${c.label}", c.expectedState, classified.progressState)
            assertEquals("Classifier isCompleted mismatch for ${c.label}", c.expectedExcluded, classified.isCompleted)

            val candidate = MovieTitleSummary(
                id = "cand_${c.label}",
                providerId = "moviebox",
                kind = c.kind,
                title = "Candidate ${c.label}",
                genres = listOf("Sci-Fi"),
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
            val historyItem = com.laterbox.app.movies.domain.model.WatchHistoryItem(
                historyKey = "moviebox:cand_${c.label}",
                compositeId = "moviebox:cand_${c.label}",
                providerId = "moviebox",
                titleId = "cand_${c.label}",
                kind = c.kind,
                title = candidate.title,
                positionMs = c.posMs,
                durationMs = c.durMs,
                isCompleted = classified.isCompleted,
                progressState = classified.progressState,
                cumulativeWatchedMs = classified.cumulativeWatchedMs,
                lastWatchedAt = 1_000_000L
            )
            assertEquals(c.expectedExcluded, PlaybackProgressClassifier.isHistoryItemCompleted(historyItem))

            val generated = candidateGen.generate(
                CandidateGenerationInput(
                    catalogTitles = listOf(candidate),
                    preferenceLayer = com.laterbox.app.intelligence.model.UserPreferenceLayer(
                        longTermFacetWeights = mapOf("sci_fi" to 2.0)
                    ),
                    watchHistory = listOf(historyItem)
                )
            )
            val stillRecommended = generated.any { it.item.id == candidate.id }
            val expectedRecommendable = !c.expectedExcluded || c.kind.isEpisodic
            assertEquals("Recommendation exclusion mismatch for ${c.label}", expectedRecommendable, stillRecommended)
        }
    }

    @Test
    fun skipDbAttributionAndSafeVsManualSegmentSelectionAreParsedAccurately() = runTest {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            org.robolectric.RuntimeEnvironment.getApplication(),
            com.laterbox.app.data.local.LaterboxDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val server = okhttp3.mockwebserver.MockWebServer()
            server.enqueue(
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "subjectId": "title_skip",
                          "imdbId": "tt1234567",
                          "mappingVerified": true,
                          "segments": [
                            {
                              "segmentType": "intro",
                              "startMs": 12000,
                              "endMs": 82000,
                              "source": "skipdb",
                              "confidence": 0.78,
                              "matchType": "shifted",
                              "adjusted": true,
                              "safeForAutoSeek": false
                            }
                          ],
                          "attribution": ["Contains data from SkipDB (skipdb.tv), available under ODbL 1.0."],
                          "providerAttributions": [
                            {
                              "provider": "skipdb",
                              "providerName": "SkipDB",
                              "attributionText": "Contains data from SkipDB (skipdb.tv), available under ODbL 1.0.",
                              "licenseId": "ODbL-1.0",
                              "licenseUrl": "https://skipdb.tv/license",
                              "sourceUrl": "https://skipdb.tv"
                            }
                          ]
                        }
                        """.trimIndent()
                    )
            )
            val baseUrl = server.url("/").toString().trimEnd('/')
            val okHttp = OkHttpClient()
            val mb = MovieBoxProvider(okHttpClient = okHttp, baseUrlProvider = { baseUrl })
            val res = mb.fetchSegmentMarkers(titleId = "title_skip", durationMs = 5_400_000L)
            assertNotNull(res)
            assertEquals(1, res!!.providerAttributions.size)
            assertEquals("ODbL-1.0", res.providerAttributions[0].licenseId)
            assertNotNull("Manual skip UI must still see shifted valid marker", res.introMarker)
            assertEquals(null, res.autoSeekMarkerFor(com.laterbox.app.intelligence.model.SegmentType.INTRO))
            server.shutdown()
        } finally {
            db.close()
        }
    }

    @Test
    fun movieBoxProvider_parsesSecondsFallbackDoesNotPoisonZeroDurationCacheAndDefaultsBothProvidersOn() = runTest {
        assertEquals(
            true,
            com.laterbox.app.ai.RemoteCapabilities.DEFAULT_FEATURES[
                com.laterbox.app.ai.RemoteCapabilities.KEY_SEGMENTS_INTRODB
            ]
        )
        assertEquals(
            true,
            com.laterbox.app.ai.RemoteCapabilities.DEFAULT_FEATURES[
                com.laterbox.app.ai.RemoteCapabilities.KEY_SEGMENTS_SKIPDB
            ]
        )

        val server = okhttp3.mockwebserver.MockWebServer()
        // First response: empty at eager durationMs = 0L
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .setBody("""{"subjectId":"title_sec","segments":[]}""")
        )
        // Second response: real segments in seconds when player reports durationMs > 0
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "subjectId": "title_sec",
                      "imdbId": "tt7654321",
                      "mappingVerified": true,
                      "segments": [
                        {
                          "segmentType": "intro",
                          "start_sec": 15.5,
                          "end_sec": 75.0,
                          "source": "introdb",
                          "confidence": 0.93,
                          "matchType": "exact",
                          "adjusted": false,
                          "safeForAutoSeek": true
                        },
                        {
                          "segmentType": "post_credits",
                          "startSec": 1350.0,
                          "endSec": 1390.0,
                          "source": "skipdb",
                          "confidence": 0.90,
                          "matchType": "verified",
                          "adjusted": false,
                          "safeForAutoSeek": false
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val mb = MovieBoxProvider(okHttpClient = OkHttpClient(), baseUrlProvider = { baseUrl })

            val initial = mb.fetchSegmentMarkers(titleId = "title_sec", durationMs = 0L)
            assertNotNull(initial)
            assertTrue(initial!!.markers.isEmpty())

            // Must NOT return stale poisoned empty cache when durationMs arrives
            val resolved = mb.fetchSegmentMarkers(titleId = "title_sec", durationMs = 1_400_000L)
            assertNotNull(resolved)
            assertEquals(15_500L, resolved!!.introMarker?.startMs)
            assertEquals(75_000L, resolved.introMarker?.endMs)
            assertEquals(1_350_000L, resolved.postCreditsMarker?.startMs)
            assertEquals(1_390_000L, resolved.postCreditsMarker?.endMs)
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun agnosticHighConfidence_showsManualSkipPillOnly_andFailedSegmentFetchAllowsRetry() = runTest {
        val dur = 1_500_000L
        val markers = com.laterbox.app.intelligence.model.TitleSegmentMarkers(
            subjectId = "seg_ag_1",
            imdbId = "tt11280740",
            mappingVerified = true,
            markers = listOf(
                com.laterbox.app.intelligence.model.SegmentMarker(
                    segmentType = com.laterbox.app.intelligence.model.SegmentType.OUTRO,
                    startMs = 1_300_000L,
                    endMs = 1_450_000L,
                    source = "skipdb",
                    confidence = 0.88,
                    matchType = com.laterbox.app.intelligence.model.SegmentMatchClassification.AGNOSTIC,
                    adjusted = false,
                    safeForAutoSeek = false
                )
            )
        )

        val pill = SmartAutoplayController.evaluateActiveSkipPill(
            positionMs = 1_310_000L,
            durationMs = dur,
            segmentMarkers = markers,
            legacyIntro = null,
            legacyRecap = null,
            introSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            showNextEpisodeCard = false,
            showMovieEndCard = false
        )
        assertNotNull(pill)
        assertEquals("Skip Credits", pill!!.label)

        // AGNOSTIC must NEVER auto-seek even with confidence >= 0.75
        val autoTarget = SmartAutoplayController.evaluateAutoSeekTarget(
            positionMs = 1_310_000L,
            durationMs = dur,
            segmentMarkers = markers,
            autoSkipEnabled = true,
            isLocked = false,
            isInPip = false,
            hasError = false,
            isScrubbing = false,
            autoSkipIntro = true,
            autoSkipCredits = true
        )
        assertNull(autoTarget)

        // Transient failure in MoviePlayerViewModel must not poison loadedSegmentsKey
        var attempts = 0
        val okHttp = OkHttpClient()
        val baseRepo = MoviesRepositoryImpl(
            moviesDao = db.moviesDao(),
            internetArchiveProvider = InternetArchiveMoviesProvider(okHttp, "http://127.0.0.1"),
            tvMazeProvider = TvMazeSeriesProvider(okHttp, "http://127.0.0.1"),
            tmdbProvider = TmdbOptionalMoviesProvider(okHttp, apiKeyProvider = { "" }, baseUrl = "http://127.0.0.1"),
            nowMs = { fakeNowMs }
        )
        val flakyRepo = object : com.laterbox.app.movies.domain.repository.MoviesRepository by baseRepo {
            override suspend fun fetchSegmentMarkers(
                providerId: String,
                titleId: String,
                seasonNumber: Int?,
                episodeNumber: Int?,
                durationMs: Long?,
                imdbId: String?
            ): com.laterbox.app.intelligence.model.TitleSegmentMarkers? {
                attempts++
                return if (attempts == 1) null else markers
            }

            override suspend fun getDetails(providerId: String, id: String, forceRefresh: Boolean) =
                Result.success(
                    com.laterbox.app.movies.domain.model.MediaDetails(
                        summary = MovieTitleSummary(
                            id = id,
                            providerId = providerId,
                            kind = MediaKind.TV_SERIES,
                            title = "Severance",
                            imdbId = "tt11280740",
                            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                        ),
                        fullDescription = "Test",
                        seasons = listOf(com.laterbox.app.movies.domain.model.SeasonSummary(seasonNumber = 1, episodeCount = 2))
                    )
                )

            override suspend fun resolvePlayback(providerId: String, id: String, seasonNumber: Int?, episodeNumber: Int?) =
                Result.success(
                    com.laterbox.app.movies.domain.model.PlaybackResolution.Available(
                        title = "Severance",
                        sources = listOf(
                            com.laterbox.app.movies.domain.model.PlaybackSource(
                                id = "src_1",
                                url = "https://example.com/v.mp4",
                                format = "mp4",
                                qualityLabel = "720p",
                                qualityHeight = 720,
                                providerName = "moviebox"
                            )
                        )
                    )
                )
        }
        val vm = com.laterbox.app.movies.ui.MoviePlayerViewModel(
            moviesRepository = flakyRepo
        )
        vm.load(providerId = "moviebox", titleId = "sev_1", seasonNumber = 1, episodeNumber = 1)
        advanceUntilIdle()
        vm.fetchSegmentMarkersIfNeeded(dur)
        advanceUntilIdle()
        assertNull(vm.uiState.value.segmentMarkers)
        assertEquals(1, attempts)

        // Second call retries and populates markers cleanly
        vm.fetchSegmentMarkersIfNeeded(dur)
        advanceUntilIdle()
        assertEquals(2, attempts)
        assertNotNull(vm.uiState.value.segmentMarkers)
        assertEquals("tt11280740", vm.uiState.value.segmentMarkers!!.imdbId)
    }
}
