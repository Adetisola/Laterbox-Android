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
import kotlinx.coroutines.flow.first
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackProgressClassifierAndSegmentsTest {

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

        // 96% watched without outro or STATE_ENDED -> NEAR_COMPLETION (NEVER auto-completes at 95%!)
        val at96Percent = PlaybackProgressClassifier.classify(
            PlaybackProgressClassifier.Input(
                kind = MediaKind.MOVIE,
                positionMs = 6_912_000L,
                durationMs = twoHourMovieDur,
                previousState = PlaybackProgressState.IN_PROGRESS,
                previousPositionMs = 6_850_000L,
                previousCumulativeWatchedMs = 600_000L,
                cumulativeWatchedDeltaMs = 15_000L,
                isPlaybackEnded = false,
                nowMs = fakeNowMs
            )
        )
        assertEquals(PlaybackProgressState.NEAR_COMPLETION, at96Percent.progressState)
        assertTrue(at96Percent.isEligibleForContinueWatching)
        assertFalse(at96Percent.isCompleted)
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
}
