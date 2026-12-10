package com.laterbox.app.reminders

import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.media.data.db.entity.DownloadedAssetEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.recap.WeeklyRecapCalculator
import com.laterbox.app.reminders.intelligence.HourlyEngagementProfile
import com.laterbox.app.reminders.intelligence.NotificationIntelligencePolicy
import com.laterbox.app.reminders.intelligence.NotificationTimingEngine
import com.laterbox.app.reminders.smart.ScheduleCalculator
import com.laterbox.app.reminders.smart.SmartScheduleType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class NotificationRevampAndWeeklyRecapTest {

    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var governor: NotificationGovernor

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        prefsRepo = UserPreferencesRepository(context)
        runBlocking { prefsRepo.resetNotificationGovernorStateForTest() }
        governor = NotificationGovernor(
            userPreferencesRepository = prefsRepo,
            zoneIdProvider = { ZoneId.of("UTC") },
            policyProvider = { NotificationIntelligencePolicy.DEFAULT.copy(timingPersonalizationEnabled = false) }
        )
    }

    @Test
    fun defaultNotificationsMasterOff_suppressesInboxAndMovies_butLeavesCustomSmartReminderIndependent() = runBlocking {
        val prefs = UserPreferences(
            defaultNotificationsEnabled = false,
            inboxNotificationsEnabled = true,
            smartNotificationsSummaries = true,
            smartNotificationsExtractionFailure = true,
            smartNotificationsDownloadFailure = true,
            smartNotificationsAppHealth = true,
            smartNotificationsMoviesTv = true,
            moviesNotificationsNewEpisodes = true,
            moviesNotificationsContinueWatching = true,
            moviesNotificationsWatchlist = true,
            moviesNotificationsDiscoveries = true,
            customSmartReminderEnabled = true,
            quietHoursEnabled = false
        )

        val suppressedCategories = listOf(
            NotificationCategory.EXTRACTION_FAILURE,
            NotificationCategory.DOWNLOAD_FAILURE,
            NotificationCategory.APP_HEALTH,
            NotificationCategory.CONTEXTUAL_SUMMARY,
            NotificationCategory.MOVIES_NEW_SEASON,
            NotificationCategory.MOVIES_CONTINUE_WATCHING,
            NotificationCategory.MOVIES_WATCHLIST,
            NotificationCategory.MOVIES_DISCOVERY
        )
        suppressedCategories.forEach { cat ->
            val decision = governor.evaluate(cat, prefs, nowMs = 1_700_000_000_000L, currentHour = 14)
            assertTrue("Expected $cat to be suppressed when master is off", decision is GovernorDecision.Suppress)
        }

        val customDecision = governor.evaluate(
            NotificationCategory.SMART_DIGEST,
            prefs,
            nowMs = 1_700_000_000_000L,
            currentHour = 14
        )
        assertEquals(GovernorDecision.Allow, customDecision)
    }

    @Test
    fun moviesNotifications_areDecoupledFromCustomSmartReminder_andRespectHierarchy() = runBlocking {
        val prefs = UserPreferences(
            defaultNotificationsEnabled = true,
            smartRemindersEnabled = false,
            customSmartReminderEnabled = false,
            smartNotificationsMoviesTv = true,
            moviesNotificationsNewEpisodes = true,
            moviesNotificationsContinueWatching = false,
            moviesNotificationsWatchlist = true,
            moviesNotificationsDiscoveries = true,
            quietHoursEnabled = false
        )

        assertEquals(
            GovernorDecision.Allow,
            governor.evaluate(NotificationCategory.MOVIES_NEW_SEASON, prefs, nowMs = 1_700_000_000_000L, currentHour = 15)
        )
        assertTrue(
            governor.evaluate(NotificationCategory.MOVIES_CONTINUE_WATCHING, prefs, nowMs = 1_700_000_000_000L, currentHour = 15)
                is GovernorDecision.Suppress
        )
        assertEquals(
            GovernorDecision.Allow,
            governor.evaluate(NotificationCategory.MOVIES_DISCOVERY, prefs, nowMs = 1_700_000_000_000L, currentHour = 15)
        )

        val parentOff = prefs.copy(smartNotificationsMoviesTv = false)
        assertTrue(
            governor.evaluate(NotificationCategory.MOVIES_NEW_SEASON, parentOff, nowMs = 1_700_000_000_000L, currentHour = 15)
                is GovernorDecision.Suppress
        )
        assertTrue(parentOff.moviesNotificationsNewEpisodes)
        assertTrue(parentOff.moviesNotificationsWatchlist)
    }

    @Test
    fun singleCustomSmartReminder_disablesLegacyMultiSchedules() {
        val prefs = UserPreferences(
            customSmartReminderEnabled = true,
            customScheduleDays = setOf(1, 3, 5),
            customScheduleHour = 19,
            customScheduleMinute = 30,
            morningEveningEnabled = true,
            weekendRoundupEnabled = true,
            dailyDigestEnabled = true
        )
        val settings = prefs.toSmartReminderSettings()
        val now = ZonedDateTime.of(2026, 12, 4, 10, 0, 0, 0, ZoneId.of("UTC"))

        assertNull(ScheduleCalculator.nextTrigger(SmartScheduleType.MORNING, settings, now))
        assertNull(ScheduleCalculator.nextTrigger(SmartScheduleType.EVENING, settings, now))
        assertNull(ScheduleCalculator.nextTrigger(SmartScheduleType.WEEKEND_SAT, settings, now))
        assertNull(ScheduleCalculator.nextTrigger(SmartScheduleType.WEEKEND_SUN, settings, now))
        assertNull(ScheduleCalculator.nextTrigger(SmartScheduleType.DAILY, settings, now))
        assertNotNull(ScheduleCalculator.nextTrigger(SmartScheduleType.CUSTOM, settings, now))
    }

    @Test
    fun notificationTimingEngine_learnsBestHourAfterMinSamples_andHonorsQuietHours() {
        val posted = IntArray(24)
        val opened = IntArray(24)
        posted[9] = 6; opened[9] = 0
        posted[19] = 6; opened[19] = 5
        val profile = HourlyEngagementProfile(posted, opened)

        assertEquals(19, NotificationTimingEngine.bestDeliveryHour(profile, quietEnabled = true, quietStart = 22, quietEnd = 8))
        assertTrue(NotificationTimingEngine.isGoodTimeNow(profile, 19, quietEnabled = true, quietStart = 22, quietEnd = 8))
        assertFalse(NotificationTimingEngine.isGoodTimeNow(profile, 23, quietEnabled = true, quietStart = 22, quietEnd = 8))
    }

    @Test
    fun weeklyRecapCalculator_computesRealLocalWeekStats_andHonestEmptyState() {
        val zone = ZoneId.of("UTC")
        // Friday Dec 4, 2026 -> Monday Nov 30 .. Sunday Dec 6
        val now = ZonedDateTime.of(2026, 12, 4, 12, 0, 0, 0, zone)
        val window = WeeklyRecapCalculator.localWeekWindow(now = now, weeksAgo = 0)
        val insideMs = ZonedDateTime.of(2026, 12, 2, 15, 0, 0, 0, zone).toInstant().toEpochMilli()
        val outsideMs = ZonedDateTime.of(2026, 11, 20, 15, 0, 0, 0, zone).toInstant().toEpochMilli()

        val empty = WeeklyRecapCalculator.compute(emptyList(), emptyList(), emptyList(), window)
        assertFalse(empty.hasAnyActivity)
        assertEquals(0, empty.savedLinksCount)
        assertEquals(7, empty.dailyActivity.size)

        val links = listOf(
            SavedLinkEntity(
                id = 1L,
                originalUrl = "https://example.com/a",
                normalizedUrl = "https://example.com/a",
                title = "Article A",
                domain = "example.com",
                contentType = ContentType.ARTICLE,
                isRead = true,
                updatedAt = insideMs,
                createdAt = insideMs
            ),
            SavedLinkEntity(
                id = 2L,
                originalUrl = "https://old.com/b",
                normalizedUrl = "https://old.com/b",
                title = "Old",
                domain = "old.com",
                contentType = ContentType.ARTICLE,
                isRead = false,
                createdAt = outsideMs
            )
        )
        val history = listOf(
            MovieWatchHistoryEntity(
                historyKey = "moviebox:10",
                compositeId = "moviebox:10",
                providerId = "moviebox",
                titleId = "10",
                kind = "movie",
                title = "Interstellar",
                episodeLabel = null,
                seasonNumber = null,
                episodeNumber = null,
                posterUrl = null,
                positionMs = 45 * 60_000L,
                durationMs = 90 * 60_000L,
                isCompleted = true,
                lastWatchedAt = insideMs
            )
        )
        val downloads = listOf(
            DownloadedAssetEntity(
                id = "1",
                savedLinkId = 1L,
                sourcePlatform = "moviebox",
                originalSourceUrl = "https://example.com/v.mp4",
                title = "Interstellar",
                mimeType = "video/mp4",
                mediaType = "VIDEO",
                localPath = "/tmp/v.mp4",
                fileStatus = "AVAILABLE",
                fileSize = 1024L,
                checksum = "abc123",
                createdAt = insideMs
            )
        )

        val recap = WeeklyRecapCalculator.compute(links, history, downloads, window)
        assertTrue(recap.hasAnyActivity)
        assertEquals(1, recap.savedLinksCount)
        assertEquals(1, recap.readLinksCount)
        assertEquals(1, recap.inboxUnreadCount)
        assertEquals(1, recap.moviesWatchedCount)
        assertEquals(0, recap.episodesCompletedCount)
        assertEquals(45L, recap.watchTimeMinutes)
        assertEquals(1, recap.downloadsCompletedCount)
        assertEquals("Interstellar", recap.topTitleName)
        assertEquals("example.com", recap.topDomains.first().first)
    }
}
