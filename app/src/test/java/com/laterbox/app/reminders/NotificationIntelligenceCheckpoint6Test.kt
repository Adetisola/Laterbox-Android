package com.laterbox.app.reminders

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.LaterboxApplication
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.reminders.intelligence.NotificationIntelligencePolicy
import com.laterbox.app.reminders.intelligence.NotificationTelemetryClient
import com.laterbox.app.reminders.intelligence.NotificationTelemetryEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(application = LaterboxApplication::class, sdk = [34])
class NotificationIntelligenceCheckpoint6Test {

    private lateinit var app: LaterboxApplication
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var governor: NotificationGovernor
    private val fixedZone: ZoneId = ZoneId.of("UTC")

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        prefsRepo = app.container.userPreferencesRepository
        prefsRepo.resetNotificationGovernorStateForTest()
        governor = NotificationGovernor(
            userPreferencesRepository = prefsRepo,
            zoneIdProvider = { fixedZone }
        )
        governor.resetInMemorySwipeStateForTest()
    }

    @Test
    fun independentDomainBudgets_inboxExhaustionDoesNotStarveMoviesTv() = runBlocking {
        val t0 = Instant.parse("2026-12-02T08:00:00Z").toEpochMilli()
        val t1 = t0 + 6L * 3_600_000L // +6h
        val t2 = t1 + 2L * 3_600_000L + 60_000L // +2h01m after second inbox post (past 2h anti-burst)

        // Exhaust Inbox daily cap (2/2)
        governor.recordTier3Posted(NotificationCategory.SMART_DIGEST, t0, dedupToken = "inbox-1")
        governor.recordTier3Posted(NotificationCategory.CONTEXTUAL_SUMMARY, t1, dedupToken = "inbox-2")

        val prefs = prefsRepo.userPreferencesFlow.first().copy(
            defaultNotificationsEnabled = true,
            inboxNotificationsEnabled = true,
            smartNotificationsSummaries = true,
            smartNotificationsTips = true,
            smartNotificationsMoviesTv = true,
            moviesNotificationsContinueWatching = true,
            quietHoursEnabled = false
        )

        // Third Inbox notification is capped by category_daily_cap
        assertEquals(
            GovernorDecision.Suppress("category_daily_cap"),
            governor.evaluate(NotificationCategory.HELPFUL_TIP, prefs, nowMs = t2, currentHour = 16)
        )

        // Movies & TV still has its own independent daily budget (0/2) and is ALLOWED once past 2h anti-burst
        assertEquals(
            GovernorDecision.Allow,
            governor.evaluate(NotificationCategory.MOVIES_CONTINUE_WATCHING, prefs, nowMs = t2, currentHour = 16)
        )
    }

    @Test
    fun globalAntiBurstGuard_blocksImmediateCrossDomainBurst_andUnblocksAfter2Hours() = runBlocking {
        val t0 = Instant.parse("2026-12-02T10:00:00Z").toEpochMilli()
        governor.recordTier3Posted(NotificationCategory.SMART_DIGEST, t0, dedupToken = "inbox-burst")

        val prefs = prefsRepo.userPreferencesFlow.first().copy(
            defaultNotificationsEnabled = true,
            smartNotificationsMoviesTv = true,
            moviesNotificationsContinueWatching = true,
            quietHoursEnabled = false
        )

        // 30 minutes later: blocked by global_anti_burst
        assertEquals(
            GovernorDecision.Suppress("global_anti_burst"),
            governor.evaluate(
                NotificationCategory.MOVIES_CONTINUE_WATCHING,
                prefs,
                nowMs = t0 + 30L * 60_000L,
                currentHour = 10
            )
        )

        // 2 hours + 1 minute later: allowed for Movies & TV (does not wait 6h Inbox spacing)
        assertEquals(
            GovernorDecision.Allow,
            governor.evaluate(
                NotificationCategory.MOVIES_CONTINUE_WATCHING,
                prefs,
                nowMs = t0 + 2L * 3_600_000L + 60_000L,
                currentHour = 12
            )
        )
    }

    @Test
    fun swipeFatigueMultiplier_isScopedToDomain_inboxSwipeNeverPenalizesMoviesSpacing() = runBlocking {
        val t0 = Instant.parse("2026-12-02T09:00:00Z").toEpochMilli()
        val backoffFuture = t0 + 24L * 3_600_000L
        val gov = NotificationGovernor(
            userPreferencesRepository = prefsRepo,
            zoneIdProvider = { fixedZone },
            policyProvider = {
                NotificationIntelligencePolicy(
                    minMoviesTvSpacingMs = 4L * 3_600_000L,
                    moviesNudgeCooldownMs = 4L * 3_600_000L,
                    fatigueCooldownMultiplier = 2.0
                )
            }
        )
        val prefs = UserPreferences(
            defaultNotificationsEnabled = true,
            smartNotificationsMoviesTv = true,
            moviesNotificationsContinueWatching = true,
            quietHoursEnabled = false,
            lastTier3NotificationAt = t0,
            lastMoviesTier3NotificationAt = t0,
            lastMoviesNotificationAt = t0,
            // Inbox category is fatigued, NOT Movies & TV
            tier3CategoryBackoffUntil = setOf("${NotificationCategory.HELPFUL_TIP.name}:$backoffFuture")
        )

        // At +4h01m, Movies & TV is ALLOWED (not multiplied to 8h by Inbox fatigue!)
        assertEquals(
            GovernorDecision.Allow,
            gov.evaluate(
                NotificationCategory.MOVIES_CONTINUE_WATCHING,
                prefs,
                nowMs = t0 + 4L * 3_600_000L + 60_000L,
                currentHour = 13
            )
        )
    }

    @Test
    fun checkDeliveryBlockReason_distinguishesPermissionDeniedVsChannelDisabled() {
        NotificationHelper.createNotificationChannels(app)
        assertNull(NotificationHelper.checkDeliveryBlockReason(app, NotificationHelper.CHANNEL_ID_REMINDERS))

        // Disable the channel specifically -> channel_disabled
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                "test_disabled_channel",
                "Disabled",
                NotificationManager.IMPORTANCE_NONE
            )
        )
        assertEquals(
            "channel_disabled",
            NotificationHelper.checkDeliveryBlockReason(app, "test_disabled_channel")
        )

        // Revoke POST_NOTIFICATIONS -> os_permission_denied
        Shadows.shadowOf(app as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(
            "os_permission_denied",
            NotificationHelper.checkDeliveryBlockReason(app, NotificationHelper.CHANNEL_ID_REMINDERS)
        )
    }

    @Test
    fun showMoviesSmartNudgeNotification_attachesContextualQuickActionsPerCategory() = runBlocking {
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)

        // Continue Watching -> Play + Remind me later
        val cwPosted = NotificationHelper.showMoviesSmartNudgeNotification(
            context = app,
            dedupKey = "test_cw_actions_1",
            notificationId = 960_101,
            providerId = "moviebox",
            titleId = "one-piece",
            title = "Continue One Piece",
            body = "Pick up S1E1102 where you left off.",
            category = NotificationCategory.MOVIES_CONTINUE_WATCHING
        )
        assertTrue(cwPosted)
        val cwNotif = shadowNm.getNotification(960_101)
        assertEquals(listOf("Play", "Remind me later"), cwNotif.actions.map { it.title.toString() })

        // Discovery -> Add to Watchlist + Not interested
        val discPosted = NotificationHelper.showMoviesSmartNudgeNotification(
            context = app,
            dedupKey = "test_disc_actions_1",
            notificationId = 971_101,
            providerId = "moviebox",
            titleId = "severance",
            title = "Severance",
            body = "Picked for you on Laterbox Watch.",
            category = NotificationCategory.MOVIES_DISCOVERY
        )
        assertTrue(discPosted)
        val discNotif = shadowNm.getNotification(971_101)
        assertEquals(listOf("Add to Watchlist", "Not interested"), discNotif.actions.map { it.title.toString() })
    }

    @Test
    fun isRichPreviewBitmap_rejectsSmallFaviconsAndAcceptsOgPreviews() {
        val favicon64 = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val favicon128 = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val ogBanner = Bitmap.createBitmap(600, 315, Bitmap.Config.ARGB_8888)

        assertFalse("64x64 favicon must not be stretched into BigPictureStyle", NotificationHelper.isRichPreviewBitmap(favicon64))
        assertFalse("128x128 favicon must not be stretched into BigPictureStyle", NotificationHelper.isRichPreviewBitmap(favicon128))
        assertTrue("600x315 OG image should qualify for BigPictureStyle", NotificationHelper.isRichPreviewBitmap(ogBanner))
    }

    @Test
    fun telemetryEvent_roundTripsActionTypeAndGranularSuppressionReasons() {
        val event = NotificationTelemetryEvent(
            eventId = "evt-test-001",
            installId = "inst-test-001",
            domain = "movies_tv",
            category = "movies_discovery",
            tier = 3,
            outcome = "actioned",
            actionType = "not_interested",
            timestampMs = 1_765_000_000_000L
        )
        val decoded = NotificationTelemetryEvent.fromJson(event.toJson())
        assertEquals("not_interested", decoded?.actionType)
        assertTrue("category_daily_cap" in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS)
        assertTrue("category_spacing_cooldown" in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS)
        assertTrue("global_anti_burst" in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS)
        assertTrue("os_permission_denied" in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS)
        assertTrue("channel_disabled" in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS)
        assertTrue("user_toggle_disabled" in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS)
        assertTrue("admin_disabled" in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS)
    }
}
