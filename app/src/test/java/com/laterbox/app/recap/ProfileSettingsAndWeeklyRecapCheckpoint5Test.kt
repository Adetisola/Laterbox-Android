package com.laterbox.app.recap

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.media.data.db.entity.DownloadedAssetEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.ui.profile.ProfileScreen
import com.laterbox.app.ui.profile.ProfileUiState
import com.laterbox.app.ui.settings.SettingsScreen
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileSettingsAndWeeklyRecapCheckpoint5Test {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun profileScreen_removesAccountCreationAndSignIn_andSupportsLocalNameEditing() {
        var savedName = ""
        composeRule.setContent {
            LaterboxTheme {
                ProfileScreen(
                    uiState = ProfileUiState(),
                    unreadNotificationsCount = 0,
                    onNotificationsClick = {},
                    onSettingsClick = {},
                    localDisplayName = "Ada",
                    localPhotoUri = null,
                    onUpdateDisplayName = { savedName = it },
                    onUpdateProfilePhoto = {},
                    onOpenHistory = {},
                    onOpenHistoryEntry = {},
                    onOpenLikedTitles = {},
                    onOpenWatchlist = {},
                    onOpenPrivacyPolicy = {},
                    onOpenTermsOfService = {}
                )
            }
        }

        composeRule.onNodeWithTag("profile_local_identity").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_avatar_picker").assertIsDisplayed()
        composeRule.onNodeWithText("Ada").assertIsDisplayed()

        // No sign-in / account creation / sign-out controls
        composeRule.onNodeWithText("Create Account").assertDoesNotExist()
        composeRule.onNodeWithText("Sign In").assertDoesNotExist()
        composeRule.onNodeWithText("Sign Out").assertDoesNotExist()
        composeRule.onNodeWithText("Guest profile").assertDoesNotExist()

        // Edit display name locally
        composeRule.onNodeWithTag("profile_name_edit_trigger").performClick()
        composeRule.onNodeWithTag("profile_name_input").performTextClearance()
        composeRule.onNodeWithTag("profile_name_input").performTextInput("Tisola")
        composeRule.onNodeWithTag("profile_save_name_button").performClick()
        assertEquals("Tisola", savedName)
    }

    @Test
    fun settingsScreen_removesAccountSyncAndCategoriesHeading_whilePreservingCategories() {
        var openedWeeklyRecap = false
        composeRule.setContent {
            LaterboxTheme {
                SettingsScreen(
                    preferences = UserPreferences(),
                    onThemeModeChange = {},
                    onNavigateToWeeklyRecap = { openedWeeklyRecap = true },
                    onNavigateToAppearanceProfile = {},
                    onNavigateToRemindersAi = {},
                    onNavigateToCaptureShortcuts = {},
                    onNavigateToReadingBehavior = {},
                    onNavigateToMediaDownloads = {},
                    onNavigateToMoviesTv = {},
                    onNavigateToDataStorage = {},
                    onBackClick = {}
                )
            }
        }

        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.onNodeWithText("Categories").assertDoesNotExist()
        composeRule.onNodeWithText("Account & Cloud Sync").assertDoesNotExist()
        composeRule.onNodeWithText("Create Account").assertDoesNotExist()

        composeRule.onNodeWithTag("settings_category_weekly_recap")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(openedWeeklyRecap)
    }

    @Test
    fun weeklyRecapCalculator_deduplicates_clampsMalformedDurations_excludesMoviesFromEpisodes_andPicksTopByWatchTime() {
        val zone = ZoneId.of("UTC")
        val wednesday = ZonedDateTime.of(2026, 12, 9, 14, 0, 0, 0, zone)
        val window = WeeklyRecapCalculator.localWeekWindow(now = wednesday, weeksAgo = 0)
        val ts = wednesday.toInstant().toEpochMilli()

        val links = listOf(
            SavedLinkEntity(id = 1L, originalUrl = "https://a.com/1", normalizedUrl = "https://a.com/1", domain = "a.com", title = "A", description = null, contentType = com.laterbox.app.domain.model.ContentType.ARTICLE, isRead = true, isArchived = false, createdAt = ts, updatedAt = ts),
            // Duplicate normalized URL should be counted once
            SavedLinkEntity(id = 2L, originalUrl = "https://a.com/1?ref=x", normalizedUrl = "https://a.com/1", domain = "a.com", title = "A dup", description = null, contentType = com.laterbox.app.domain.model.ContentType.ARTICLE, isRead = false, isArchived = false, createdAt = ts, updatedAt = ts),
            // Outside window
            SavedLinkEntity(id = 3L, originalUrl = "https://b.com/old", normalizedUrl = "https://b.com/old", domain = "b.com", title = "Old", description = null, contentType = com.laterbox.app.domain.model.ContentType.ARTICLE, isRead = false, isArchived = false, createdAt = window.startMs - 60_000L, updatedAt = window.startMs - 60_000L)
        )

        val history = listOf(
            // Completed movie with malformed positionMs > durationMs -> clamped to 120m, NOT counted as episode
            MovieWatchHistoryEntity(
                historyKey = "moviebox:m1:0:0",
                compositeId = "moviebox:m1",
                providerId = "moviebox",
                titleId = "m1",
                canonicalId = "",
                title = "Dune",
                kind = "movie",
                posterUrl = null,
                seasonNumber = null,
                episodeNumber = null,
                episodeLabel = null,
                positionMs = 999_999_999L,
                durationMs = 120 * 60_000L,
                isCompleted = true,
                lastWatchedAt = ts - 10_000L
            ),
            // Completed TV episode (45m) watched more recently, but shorter total time than Dune
            MovieWatchHistoryEntity(
                historyKey = "moviebox:s1:1:1",
                compositeId = "moviebox:s1",
                providerId = "moviebox",
                titleId = "s1",
                canonicalId = "mb:s1",
                title = "The Boys",
                kind = "tv_series",
                posterUrl = null,
                seasonNumber = 1,
                episodeNumber = 1,
                episodeLabel = "S1E1",
                positionMs = 45 * 60_000L,
                durationMs = 45 * 60_000L,
                isCompleted = true,
                lastWatchedAt = ts
            )
        )

        val downloads = listOf(
            DownloadedAssetEntity(
                id = "dl_1",
                savedLinkId = null,
                sourcePlatform = "moviebox",
                originalSourceUrl = "https://cdn/1.mp4",
                title = "Dune",
                mimeType = "video/mp4",
                mediaType = "VIDEO",
                localPath = "/storage/emulated/0/Laterbox/1.mp4",
                fileStatus = "AVAILABLE",
                fileSize = 10_000L,
                checksum = "abc",
                createdAt = ts
            ),
            // Failed/unavailable download must not be counted
            DownloadedAssetEntity(
                id = "dl_2",
                savedLinkId = null,
                sourcePlatform = "moviebox",
                originalSourceUrl = "https://cdn/2.mp4",
                title = "Failed",
                mimeType = "video/mp4",
                mediaType = "VIDEO",
                localPath = "",
                fileStatus = "FAILED",
                fileSize = 0L,
                checksum = "",
                createdAt = ts
            )
        )

        val recap = WeeklyRecapCalculator.compute(links, history, downloads, window)
        assertEquals(1, recap.savedLinksCount)
        assertEquals(1, recap.readLinksCount)
        assertEquals(2, recap.moviesWatchedCount)
        assertEquals("Only TV episodes should count toward episodesCompletedCount", 1, recap.episodesCompletedCount)
        assertEquals(165L, recap.watchTimeMinutes)
        assertEquals(1, recap.downloadsCompletedCount)
        assertEquals("Dune", recap.topTitleName)

        // Empty week renders cleanly with hasAnyActivity = false
        val emptyRecap = WeeklyRecapCalculator.compute(emptyList(), emptyList(), emptyList(), window)
        assertFalse(emptyRecap.hasAnyActivity)
        assertEquals(0, emptyRecap.savedLinksCount)
    }

    @Test
    fun weeklyRecapShareRenderer_writesToConfiguredShareCardsDir_andBuildsValidFileProviderChooser() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val window = WeeklyRecapCalculator.localWeekWindow()
        val data = WeeklyRecapCalculator.compute(emptyList(), emptyList(), emptyList(), window)

        val file = WeeklyRecapShareRenderer.renderAndWriteShareFile(context, data, isDark = true)
        assertTrue(file.exists())
        assertTrue(file.length() > 0L)
        assertTrue(file.absolutePath.contains("/share_cards/"))

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        assertNotNull(uri)

        val chooser = WeeklyRecapShareRenderer.createShareChooserIntent(context, uri, data.weekLabel)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertTrue((chooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        @Suppress("DEPRECATION")
        val target = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(target)
        assertEquals("image/png", target!!.type)
        assertNotNull(target.clipData)
        assertTrue((target.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }
}
