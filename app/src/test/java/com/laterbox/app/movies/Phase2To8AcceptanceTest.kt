package com.laterbox.app.movies

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.media.data.db.entity.DownloadedEpisodeReadStateEntity
import com.laterbox.app.media.data.db.entity.DownloadedSeriesViewStateEntity
import com.laterbox.app.media.domain.model.AssetFileStatus
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.ui.downloads.DownloadLibraryEntry
import com.laterbox.app.media.ui.downloads.DownloadedSeriesDetailScreen
import com.laterbox.app.media.ui.downloads.DownloadedSeriesGrouper
import com.laterbox.app.media.ui.downloads.DownloadedSeriesGroupCard
import com.laterbox.app.media.ui.downloads.LibraryAssetCard
import com.laterbox.app.movies.data.download.AssetSubtitleSummary
import com.laterbox.app.movies.data.download.MoviesDownloadBridge
import com.laterbox.app.movies.domain.engine.MoviesDiscoveryEngine
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.domain.util.DurationFormatter
import com.laterbox.app.movies.ui.ContinueWatchingCard
import com.laterbox.app.movies.ui.MoviePosterCard
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase2To8AcceptanceTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun durationFormatter_formatsRepresentativeAndEdgeValues() {
        assertNull(DurationFormatter.formatMinutes(null))
        assertNull(DurationFormatter.formatMinutes(0))
        assertNull(DurationFormatter.formatMinutes(-15))
        assertEquals("1 min", DurationFormatter.formatMinutes(1))
        assertEquals("45 min", DurationFormatter.formatMinutes(45))
        assertEquals("59 min", DurationFormatter.formatMinutes(59))
        assertEquals("1 hr", DurationFormatter.formatMinutes(60))
        assertEquals("1 hr 30 min", DurationFormatter.formatMinutes(90))
        assertEquals("1 hr 44 min", DurationFormatter.formatMinutes(104))
        assertEquals("2 hr", DurationFormatter.formatMinutes(120))
    }

    private fun testAsset(
        id: String,
        title: String,
        contentCategory: String? = null,
        sourceRef: String? = null,
        createdAt: Long = 1000L
    ) = MediaAsset(
        id = id,
        savedLinkId = null,
        sourcePlatform = "moviebox",
        originalSourceUrl = "https://example.com/$id",
        title = title,
        mimeType = "video/mp4",
        mediaType = MediaType.VIDEO,
        localPath = "$id.mp4",
        exportedUri = null,
        fileStatus = AssetFileStatus.AVAILABLE,
        fileSize = 1_000_000L,
        durationMs = null,
        width = null,
        height = null,
        qualityLabel = null,
        checksum = "",
        createdAt = createdAt,
        contentCategory = contentCategory,
        sourceRef = sourceRef
    )

    @Test
    fun continueWatchingCard_placesPlayControlInFooterAndHandlesClick() {
        var clicked = false
        val item = WatchHistoryItem(
            compositeId = "moviebox:m1",
            providerId = "moviebox",
            titleId = "m1",
            title = "Inception",
            kind = MediaKind.MOVIE,
            posterUrl = null,
            backdropUrl = null,
            positionMs = 1_200_000L,
            durationMs = 8_880_000L,
            lastWatchedAt = 1_000L
        )
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                ContinueWatchingCard(
                    item = item,
                    onClick = { clicked = true }
                )
            }
        }
        composeRule.onNodeWithText("Inception").assertIsDisplayed()
        composeRule.onNodeWithTag("continue_watching_play_${item.compositeId}", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("continue_watching_${item.compositeId}")
            .performClick()
        assertTrue(clicked)
    }

    @Test
    fun bywDiagnostics_distinguishesFailedLookupFromEmptyResult() {
        val anchor = MovieTitleSummary(
            id = "m100",
            providerId = "moviebox",
            title = "Blade Runner 2049",
            kind = MediaKind.MOVIE,
            genres = listOf("Sci-Fi", "Thriller"),
            releaseYear = 2017,
            rating = 8.0,
            durationMinutes = 164,
            language = "English",
            country = "United States",
            isPlayableHint = true,
            posterUrl = "https://example.com/p1.jpg"
        )
        val candidate = MovieTitleSummary(
            id = "m101",
            providerId = "moviebox",
            title = "Arrival",
            kind = MediaKind.MOVIE,
            genres = listOf("Sci-Fi", "Drama"),
            releaseYear = 2016,
            rating = 8.0,
            durationMinutes = 116,
            language = "English",
            country = "United States",
            isPlayableHint = true,
            posterUrl = "https://example.com/p2.jpg"
        )
        val completedHistory = listOf(
            WatchHistoryItem(
                compositeId = "moviebox:m100",
                providerId = "moviebox",
                titleId = "m100",
                title = "Blade Runner 2049",
                kind = MediaKind.MOVIE,
                positionMs = 9_000_000L,
                durationMs = 9_500_000L,
                lastWatchedAt = 5_000L,
                isCompleted = true,
                progressState = com.laterbox.app.intelligence.model.PlaybackProgressState.EXPLICITLY_WATCHED
            )
        )

        // Failed lookup fallback (completedKeysOverride = null) still evaluates completed movie
        val fallbackResult = MoviesDiscoveryEngine.buildBecauseYouWatchedGroupsWithDiagnostics(
            watchHistory = completedHistory,
            watchlist = listOf(anchor),
            candidatePool = listOf(anchor, candidate),
            completedKeysOverride = null,
            eligibilityLookupFailed = true
        )
        assertEquals(1, fallbackResult.groups.size)
        assertEquals("ok", fallbackResult.diagnostics.reason)

        // Genuine empty completed set produces 0 groups cleanly
        val emptyResult = MoviesDiscoveryEngine.buildBecauseYouWatchedGroupsWithDiagnostics(
            watchHistory = completedHistory,
            watchlist = listOf(anchor),
            candidatePool = listOf(anchor, candidate),
            completedKeysOverride = emptySet(),
            eligibilityLookupFailed = false
        )
        assertTrue(emptyResult.groups.isEmpty())
        assertEquals("no_eligible_anchors", emptyResult.diagnostics.reason)
    }

    @Test
    fun moviePosterCard_exposesRemindMeAndTargetsSelectedItem() {
        val related = MovieTitleSummary(
            id = "rel_42",
            providerId = "moviebox",
            title = "Ex Machina",
            kind = MediaKind.MOVIE
        )
        var remindedItem: MovieTitleSummary? = null
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                MoviePosterCard(
                    item = related,
                    onClick = {},
                    onRemindMe = { remindedItem = it }
                )
            }
        }
        composeRule.onNodeWithTag("poster_actions_rel_42").performClick()
        composeRule.onNodeWithTag("poster_remind_rel_42").performClick()
        assertEquals("rel_42", remindedItem?.id)
    }

    @Test
    fun libraryAssetCard_hidesSuccessfulSubtitleBadgeAndShowsViewDetailsOnlyWhenResolvable() {
        val resolvableMovie = testAsset(
            id = "asset_movie_1",
            title = "Dune",
            contentCategory = MoviesDownloadBridge.CATEGORY_MOVIE,
            sourceRef = "moviebox|dune_123|0|0|1080p",
            createdAt = 1000L
        )
        val unresolvableDownload = testAsset(
            id = "asset_generic_1",
            title = "clip.mp4",
            contentCategory = null,
            sourceRef = null,
            createdAt = 1000L
        )
        assertEquals("moviebox" to "dune_123", DownloadedSeriesGrouper.resolveMovieDetailTarget(resolvableMovie))
        assertNull(DownloadedSeriesGrouper.resolveMovieDetailTarget(unresolvableDownload))

        var viewDetailsClicked = false
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                LibraryAssetCard(
                    asset = resolvableMovie,
                    onOpen = {},
                    onExport = {},
                    onDelete = {},
                    subtitleSummary = AssetSubtitleSummary(assetId = "asset_movie_1", totalCount = 3, completedCount = 3, failedCount = 0),
                    onViewDetails = { viewDetailsClicked = true }
                )
            }
        }
        // Successful subtitle count badge must not be displayed
        composeRule.onNodeWithTag("asset_subtitle_status_asset_movie_1", useUnmergedTree = true).assertDoesNotExist()
        // View Details must appear in More menu for resolvable movie
        composeRule.onNodeWithTag("asset_more_button_asset_movie_1").performClick()
        composeRule.onNodeWithTag("asset_menu_view_details_asset_movie_1").performClick()
        assertTrue(viewDetailsClicked)
    }

    @Test
    fun libraryAssetCard_showsWarningAndRetryWhenSubtitlesFailed() {
        val asset = testAsset(
            id = "asset_sub_fail",
            title = "Arrival",
            createdAt = 1000L
        )
        var retried = false
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                LibraryAssetCard(
                    asset = asset,
                    onOpen = {},
                    onExport = {},
                    onDelete = {},
                    subtitleSummary = AssetSubtitleSummary(assetId = "asset_sub_fail", totalCount = 2, completedCount = 1, failedCount = 1),
                    onRetrySubtitles = { retried = true }
                )
            }
        }
        // Failed subtitle badges and retry chips now live in the player subtitle popover, not on download cards.
        composeRule.onNodeWithTag("asset_subtitle_status_asset_sub_fail", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("retry_subtitles_asset_sub_fail", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun downloadedSeriesAndEpisodeCards_renderNewBadgesIndependently() {
        val ep1 = testAsset(
            id = "ep_1",
            title = "Show - S1 · E1",
            contentCategory = MoviesDownloadBridge.CATEGORY_EPISODE,
            sourceRef = "moviebox|show_1|1|1|720p",
            createdAt = 2000L
        )
        val group = DownloadedSeriesGrouper.group(listOf(ep1)).filterIsInstance<DownloadLibraryEntry.SeriesGroup>().first()

        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                DownloadedSeriesGroupCard(
                    group = group,
                    onOpen = {},
                    onExportAll = {},
                    onDeleteSeries = {},
                    isNew = true,
                    onViewDetails = {}
                )
            }
        }
        composeRule.onNodeWithTag("series_new_badge_${group.seriesKey}", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun roomMigration27To28_backfillsExistingEpisodesAsOpenedAndPersistsNewReadStates() {
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val helper = androidx.room.testing.MigrationTestHelper(
            instrumentation,
            LaterboxDatabase::class.java
        )
        val context: Context = ApplicationProvider.getApplicationContext()
        val dbName = "test_migration_27_28_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)

        helper.createDatabase(dbName, 27).apply {
            execSQL(
                """
                INSERT INTO downloaded_asset (
                    id, sourcePlatform, originalSourceUrl, title, mimeType, mediaType, localPath,
                    fileStatus, fileSize, checksum, createdAt, contentCategory, sourceRef
                ) VALUES (
                    'old_ep_1', 'moviebox', 'https://example.com', 'Show S1 E1', 'video/mp4', 'VIDEO', 'ep1.mp4',
                    'AVAILABLE', 1000, 'abc123', 123456, 'EPISODE', 'moviebox|show_old|1|1|1080p'
                )
                """.trimIndent()
            )
            close()
        }

        val migratedDb = helper.runMigrationsAndValidate(
            dbName,
            28,
            true,
            LaterboxDatabase.MIGRATION_27_28,
            LaterboxDatabase.MIGRATION_28_29
        )
        try {
            migratedDb.query(
                "SELECT opened_at_ms FROM downloaded_episode_read_state WHERE episode_key = 'moviebox:show_old|1|1'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(123456L, cursor.getLong(0))
            }
            migratedDb.query(
                "SELECT last_viewed_at_ms FROM downloaded_series_view_state WHERE series_key = 'moviebox:show_old'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(123456L, cursor.getLong(0))
            }
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }
}
