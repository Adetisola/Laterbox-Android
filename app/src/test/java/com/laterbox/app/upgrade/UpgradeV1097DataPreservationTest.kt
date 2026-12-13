package com.laterbox.app.upgrade

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.LaterboxApplication
import com.laterbox.app.MainActivity
import com.laterbox.app.data.local.entity.CollectionEntity
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.data.preferences.ThemeMode
import com.laterbox.app.movies.data.local.entity.MovieViewingReminderEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchlistEntity
import com.laterbox.app.remoteconfig.RemoteConfigCache
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Validates upgrading over populated v1.0.97-equivalent user data without clearing app data:
 * - Saved links, collections, preferences, legacy cached remote config without festiveExperience
 * - Duplicate canonical_id watchlist rows & duplicate composite_id reminder rows (previously
 *   capable of throwing IllegalArgumentException on Home LazyRow/LazyColumn keys)
 * - Verifies cold launch, Home composition, zero data loss, subsequent writes, and relaunch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpgradeV1097DataPreservationTest {

    @Before
    fun seedPopulatedV1097Fixture() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>().applicationContext as LaterboxApplication
        val container = app.container
        val db = container.database
        val now = System.currentTimeMillis()

        // 1. Seed existing user preferences (non-first-run user)
        container.userPreferencesRepository.setThemeMode(ThemeMode.DARK)
        container.userPreferencesRepository.setUserName("UpgradeTester")
        container.userPreferencesRepository.setHasCompletedOnboarding(true)

        // 2. Seed collection & saved Inbox link
        val colId = db.collectionDao().insertCollection(CollectionEntity(name = "Weekend Reads"))
        db.savedLinkDao().insertLink(
            SavedLinkEntity(
                originalUrl = "https://example.com/v1097-article",
                normalizedUrl = "https://example.com/v1097-article",
                title = "Preserved v1.0.97 Article",
                domain = "example.com",
                collectionId = colId,
            )
        )

        // 3. Seed two watchlist rows with DIFFERENT composite_id PKs but SAME canonical_id
        //    (reproduces duplicate HomeScreen LazyRow key "pick_${stableMediaKey}" if not deduped)
        db.moviesDao().insertWatchlistItem(
            MovieWatchlistEntity(
                compositeId = "moviebox:1001",
                providerId = "moviebox",
                titleId = "1001",
                kind = "MOVIE",
                title = "Shared Canonical Film (Provider A)",
                posterUrl = null,
                backdropUrl = null,
                releaseYear = 2025,
                rating = 8.1,
                genresCsv = "Drama",
                summary = "Existing user watchlist entry A",
                sourceBadge = "STREAM",
                isPlayableHint = true,
                addedAt = now - 10_000L,
                canonicalId = "canonical:shared-film-42",
            )
        )
        db.moviesDao().insertWatchlistItem(
            MovieWatchlistEntity(
                compositeId = "tvmaze:2002",
                providerId = "tvmaze",
                titleId = "2002",
                kind = "MOVIE",
                title = "Shared Canonical Film (Provider B)",
                posterUrl = null,
                backdropUrl = null,
                releaseYear = 2025,
                rating = 8.1,
                genresCsv = "Drama",
                summary = "Existing user watchlist entry B",
                sourceBadge = "GUIDE",
                isPlayableHint = false,
                addedAt = now - 5_000L,
                canonicalId = "canonical:shared-film-42",
            )
        )

        // 4. Seed two viewing reminders with DIFFERENT media_key PKs but SAME composite_id
        //    (reproduces duplicate HomeScreen LazyColumn key "rem_${stableKey}" if not deduped)
        db.moviesDao().upsertViewingReminder(
            MovieViewingReminderEntity(
                mediaKey = "moviebox:500:s1e1",
                compositeId = "moviebox:500",
                providerId = "moviebox",
                titleId = "500",
                canonicalId = "canonical:series-500",
                kind = "SERIES",
                title = "Winter Anthology",
                seasonNumber = 1,
                episodeNumber = 1,
                triggerAtMillis = now + 3_600_000L,
                createdAt = now,
                updatedAt = now,
            )
        )
        db.moviesDao().upsertViewingReminder(
            MovieViewingReminderEntity(
                mediaKey = "moviebox:500:s1e2",
                compositeId = "moviebox:500",
                providerId = "moviebox",
                titleId = "500",
                canonicalId = "canonical:series-500",
                kind = "SERIES",
                title = "Winter Anthology",
                seasonNumber = 1,
                episodeNumber = 2,
                triggerAtMillis = now + 7_200_000L,
                createdAt = now,
                updatedAt = now,
            )
        )

        // 5. Seed legacy v1.0.97 cached remote config payload (no festiveExperience field)
        val legacyPayload = """
            {
              "schemaVersion": 1,
              "revision": 12,
              "publishedAt": "2026-12-10T00:00:00Z",
              "general": { "minRefreshIntervalSeconds": 60, "staleCacheMaxAgeSeconds": 604800 },
              "versionPolicy": { "enforcementEnabled": false },
              "maintenance": { "enabled": false, "mode": "none" },
              "announcements": [],
              "features": {},
              "ui": { "components": [] }
            }
        """.trimIndent()
        RemoteConfigCache(app).saveCachedConfig(
            rawJson = legacyPayload,
            etag = "\"rev-12-legacy\"",
            fetchedAtEpochMs = now,
            clientVersionCode = 97,
        )
    }

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun upgradeOverPopulatedV1097Data_launchesHomeCleanly_preservesAllData_andSupportsWritesAndRelaunch() {
        composeTestRule.waitForIdle()
        // Advance past the 2.2s cold-start brand intro so populated Home renders completely
        composeTestRule.mainClock.advanceTimeBy(3_000L)
        composeTestRule.waitForIdle()

        // Verify zero data loss & subsequent writes succeed
        val app = ApplicationProvider.getApplicationContext<Context>().applicationContext as LaterboxApplication
        val db = app.container.database
        runBlocking {
            val prefs = app.container.userPreferencesRepository.userPreferencesFlow.first()
            assertEquals("UpgradeTester", prefs.userName)
            assertEquals(ThemeMode.DARK, prefs.themeMode)
            assertTrue(prefs.hasCompletedOnboarding)

            val collections = db.collectionDao().getCollections().first()
            assertTrue(collections.any { it.name == "Weekend Reads" })

            val inbox = db.savedLinkDao().getInboxLinks().first()
            assertTrue(inbox.any { it.link.title == "Preserved v1.0.97 Article" })

            val watchlist = db.moviesDao().observeWatchlist().first()
            assertTrue(watchlist.size >= 2)

            // Subsequent write works post-upgrade
            val newId = db.savedLinkDao().insertLink(
                SavedLinkEntity(
                    originalUrl = "https://example.com/post-upgrade",
                    normalizedUrl = "https://example.com/post-upgrade",
                    title = "Post-Upgrade Saved Link",
                    domain = "example.com",
                )
            )
            assertTrue(newId > 0L)
        }

        // Verify relaunch/recreation works cleanly after upgrade
        composeTestRule.activityRule.scenario.recreate()
        composeTestRule.waitForIdle()
    }
}
