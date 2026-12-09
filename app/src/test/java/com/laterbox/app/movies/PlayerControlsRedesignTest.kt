package com.laterbox.app.movies

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.laterbox.app.movies.domain.model.AudioDubInfo
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.ui.MoviePlayerScreen
import com.laterbox.app.movies.ui.MoviePlayerUiState
import com.laterbox.app.movies.ui.NextEpisodePreview
import com.laterbox.app.movies.ui.player.SUPPORTED_PLAYBACK_SPEEDS
import com.laterbox.app.movies.ui.player.snapToSupportedPlaybackSpeed
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerControlsRedesignTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun samplePlayerState(
        withNextThumb: Boolean = true,
        failedSubCount: Int = 1
    ): MoviePlayerUiState {
        val localSource = PlaybackSource(
            id = "offline_ep1",
            url = "file:///tmp/ep1.mp4",
            format = "MP4",
            qualityLabel = "720p (Downloaded)",
            qualityHeight = 720,
            providerName = "Offline Library",
            isOfflineLocal = true
        )
        val remote1080 = PlaybackSource(
            id = "remote_1080",
            url = "https://cdn.example.com/ep1_1080.mp4",
            format = "MP4",
            qualityLabel = "1080p",
            qualityHeight = 1080,
            sizeMb = 450.0,
            providerName = "MovieBox",
            isAuthorised = true,
            isOfflineLocal = false
        )
        val localSub = SubtitleTrack(
            id = "sub_en",
            language = "English",
            languageCode = "en",
            label = "English",
            url = "file:///tmp/en.vtt",
            format = "VTT"
        )
        val remoteSub = SubtitleTrack(
            id = "sub_es",
            language = "Spanish",
            languageCode = "es",
            label = "Spanish",
            url = "https://cdn.example.com/es.vtt",
            format = "VTT"
        )
        return MoviePlayerUiState(
            isLoading = false,
            resolution = PlaybackResolution.Available(
                title = "Chronicles",
                subtitleHeading = "S1 · E1",
                sources = listOf(localSource),
                subtitles = listOf(localSub)
            ),
            selectedSource = localSource,
            selectedSubtitleTrack = localSub,
            summary = MovieTitleSummary(
                id = "series_1",
                providerId = "moviebox",
                kind = MediaKind.TV_SERIES,
                title = "Chronicles",
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                isPlayableHint = true
            ),
            activeTitleId = "series_1",
            availableDubs = listOf(
                AudioDubInfo("en", "English", "series_1"),
                AudioDubInfo("fr", "French", "series_fr")
            ),
            seasons = listOf(SeasonSummary(1, "Season 1", 6)),
            seasonNumber = 1,
            episodeNumber = 1,
            nextEpisodePreview = NextEpisodePreview(
                seasonNumber = 1,
                episodeNumber = 2,
                title = "Second Dawn",
                episodeLabel = "S1 · E2",
                thumbnailUrl = if (withNextThumb) {
                    val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
                    val f = java.io.File(ctx.cacheDir, "test_next_ep_thumb.png")
                    if (!f.exists()) {
                        val bmp = android.graphics.Bitmap.createBitmap(16, 9, android.graphics.Bitmap.Config.ARGB_8888)
                        f.outputStream().use { out -> bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) }
                    }
                    android.net.Uri.fromFile(f).toString()
                } else null
            ),
            isPlayingOffline = true,
            isGenericLocalVideo = false,
            remoteSources = listOf(remote1080),
            remoteSubtitles = listOf(remoteSub),
            failedSubtitleCount = failedSubCount
        )
    }

    @Test
    fun morePopovers_showDistinctQualityPlayAndDownload_subtitleDownloadAndRetry_speedSlider_andNextEpThumbnail() {
        var playedSourceId: String? = null
        var downloadedSourceId: String? = null
        var downloadedSubLang: String? = null
        var retriedSubtitles = false

        composeTestRule.setContent {
            LaterboxTheme {
                MoviePlayerScreen(
                    uiState = samplePlayerState(withNextThumb = true, failedSubCount = 2),
                    onBackClick = {},
                    onRetry = {},
                    onSelectSource = { src, _ -> playedSourceId = src.id },
                    onSelectSubtitle = { _, _ -> },
                    onDownloadSubtitleTrack = { sub, _ -> downloadedSubLang = sub.languageCode },
                    onRetryFailedSubtitles = { retriedSubtitles = true },
                    onSaveProgress = { _, _ -> },
                    onOpenExternalUrl = {},
                    onDownloadSource = { src -> downloadedSourceId = src.id }
                )
            }
        }

        // Next episode button with thumbnail is visible in portrait too
        composeTestRule.onNodeWithTag("player_top_control_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_next_episode_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_next_episode_thumbnail", useUnmergedTree = true).assertIsDisplayed()

        // Quality popover: distinct Play vs Download actions, no old dialog
        composeTestRule.onNodeWithTag("player_more_button").performClick()
        composeTestRule.onNodeWithTag("player_more_quality_item").performClick()
        composeTestRule.onNodeWithTag("player_quality_popover").assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_quality_dialog").assertDoesNotExist()
        composeTestRule.onNodeWithTag("player_quality_download_1").assertIsDisplayed().performClick()
        assertEquals("remote_1080", downloadedSourceId)
        composeTestRule.onNodeWithTag("player_quality_play_1").assertIsDisplayed().performClick()
        assertEquals("remote_1080", playedSourceId)

        // Subtitle popover: remote download action + inline retry failed subtitles
        composeTestRule.onNodeWithTag("player_more_button").performClick()
        composeTestRule.onNodeWithTag("player_more_subtitles_item").performClick()
        composeTestRule.onNodeWithTag("player_subtitle_popover").assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_subtitles_dialog").assertDoesNotExist()
        composeTestRule.onNodeWithTag("player_subtitle_download_0").assertIsDisplayed().performClick()
        assertEquals("es", downloadedSubLang)
        composeTestRule.onNodeWithTag("player_subtitle_retry_button").assertIsDisplayed().performClick()
        assertTrue(retriedSubtitles)

        // Speed popover: discrete slider + exact presets
        composeTestRule.onNodeWithTag("player_more_button").performClick()
        composeTestRule.onNodeWithTag("player_more_speed_item").performClick()
        composeTestRule.onNodeWithTag("player_speed_popover").assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_speed_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_speed_option_1.25").assertIsDisplayed().performClick()
    }

    @Test
    fun nextEpisodeButton_withoutThumbnail_rendersCleanTextOnlyAction() {
        composeTestRule.setContent {
            LaterboxTheme {
                MoviePlayerScreen(
                    uiState = samplePlayerState(withNextThumb = false, failedSubCount = 0),
                    onBackClick = {},
                    onRetry = {},
                    onSelectSource = { _, _ -> },
                    onSelectSubtitle = { _, _ -> },
                    onSaveProgress = { _, _ -> },
                    onOpenExternalUrl = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("player_next_episode_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_next_episode_thumbnail").assertDoesNotExist()
    }

    @Test
    fun speedSnapping_onlySelectsSupportedPresets() {
        assertEquals(listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f), SUPPORTED_PLAYBACK_SPEEDS)
        assertEquals(0.5f, snapToSupportedPlaybackSpeed(0.4f), 0.001f)
        assertEquals(0.75f, snapToSupportedPlaybackSpeed(0.8f), 0.001f)
        assertEquals(1.25f, snapToSupportedPlaybackSpeed(1.2f), 0.001f)
        assertEquals(2.0f, snapToSupportedPlaybackSpeed(2.3f), 0.001f)
    }
}
