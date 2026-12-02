package com.laterbox.app.reminders.intelligence

import com.laterbox.app.remoteconfig.RemoteConfigParseResult
import com.laterbox.app.remoteconfig.RemoteConfigValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIntelligenceTest {

    @Test
    fun relevance_blocksCompletedMutedAndDislikedTitlesRegardlessOfOtherSignals() {
        val strong = MovieNudgeSignals(
            progressFraction = 0.5, onWatchlist = true, tasteAffinity = 1.0,
            categoryOpenRate = 1.0, newEpisodeAvailable = true,
        )
        assertTrue(NotificationRelevanceEngine.score(strong).eligible)
        for (blocked in listOf(
            strong.copy(isCompleted = true),
            strong.copy(isMutedOrHidden = true),
            strong.copy(isDisliked = true),
        )) {
            val r = NotificationRelevanceEngine.score(blocked)
            assertFalse(r.eligible)
            assertEquals(0.0, r.score, 0.0)
            assertTrue(r.reasons.isNotEmpty())
        }
    }

    @Test
    fun relevance_prefersRecentUnfinishedTitlesOverStaleOnes() {
        val fresh = NotificationRelevanceEngine.score(
            MovieNudgeSignals(progressFraction = 0.4, daysSinceLastActivity = 1.0, tasteAffinity = 0.8)
        )
        val stale = NotificationRelevanceEngine.score(
            MovieNudgeSignals(progressFraction = 0.4, daysSinceLastActivity = 90.0, tasteAffinity = 0.8)
        )
        assertTrue(fresh.score > stale.score)
        assertTrue("unfinished_progress" in fresh.reasons)
    }

    @Test
    fun relevance_categoryWeightScalesAndIsBounded() {
        val base = MovieNudgeSignals(progressFraction = 0.5, tasteAffinity = 0.9, newEpisodeAvailable = true)
        val low = NotificationRelevanceEngine.score(base.copy(categoryWeight = 0.2)).score
        val high = NotificationRelevanceEngine.score(base.copy(categoryWeight = 2.0)).score
        assertTrue(high > low)
        assertTrue(high <= 1.0)
    }

    @Test
    fun timing_isNeutralWithoutEnoughData() {
        val sparse = HourlyEngagementProfile(IntArray(24) { if (it == 3) 2 else 0 }, IntArray(24))
        assertTrue(NotificationTimingEngine.isGoodTimeNow(null, 4, false, 22, 7))
        assertTrue(NotificationTimingEngine.isGoodTimeNow(sparse, 4, false, 22, 7))
        assertEquals(19, NotificationTimingEngine.bestDeliveryHour(null, false, 22, 7))
    }

    @Test
    fun timing_learnsBestHourAndDefersPoorHours() {
        val posted = IntArray(24) { if (it == 8 || it == 20) 20 else 0 }
        val opened = IntArray(24).also { it[8] = 1; it[20] = 15 }
        val profile = HourlyEngagementProfile(posted, opened)
        assertEquals(20, NotificationTimingEngine.bestDeliveryHour(profile, false, 22, 7))
        assertTrue(NotificationTimingEngine.isGoodTimeNow(profile, 20, false, 22, 7))
        assertFalse(NotificationTimingEngine.isGoodTimeNow(profile, 8, false, 22, 7))
    }

    @Test
    fun timing_neverSelectsOrAllowsQuietHours() {
        val posted = IntArray(24) { 5 }
        val opened = IntArray(24).also { it[23] = 5 } // best raw hour is inside quiet hours
        val profile = HourlyEngagementProfile(posted, opened)
        val best = NotificationTimingEngine.bestDeliveryHour(profile, true, 22, 7)!!
        assertNotEquals(23, best)
        assertFalse(NotificationTimingEngine.isGoodTimeNow(profile, 23, true, 22, 7))
    }

    @Test
    fun remoteConfig_parsesAndRoundTripsNotificationPolicyWithClamping() {
        val json = """
        {"schemaVersion":1,"revision":3,"publishedAt":"2026-12-02T00:00:00Z",
         "general":{"minRefreshIntervalSeconds":60,"staleCacheMaxAgeSeconds":604800},
         "versionPolicy":{},"maintenance":{},"announcements":[],"features":{},"ui":{"components":[]},
         "notifications":{"globalPaused":true,"pausedReason":"pause","defaultDailyTier3Cap":99,
           "minTier3SpacingSeconds":1,"minRelevanceThreshold":0.7,"moviesTvNotificationsEnabled":false}}
        """.trimIndent()
        val result = RemoteConfigValidator.parseAndValidate(
            rawJson = json,
            clientVersionCode = 228,
            source = com.laterbox.app.remoteconfig.RemoteConfigSource.NETWORK,
            enforceExpiry = false,
        )
        val snap = (result as RemoteConfigParseResult.Valid).snapshot
        val p = snap.notificationPolicy
        assertTrue(p.globalPaused)
        assertFalse(p.moviesTvEnabled)
        assertEquals(10, p.dailyTier3Cap)
        assertEquals(300_000L, p.minTier3SpacingMs)
        assertEquals(0.7, p.minRelevanceThreshold, 1e-9)
    }

    @Test
    fun defaultPolicy_matchesLegacyGovernorConstants() {
        val d = NotificationIntelligencePolicy.DEFAULT
        assertEquals(com.laterbox.app.reminders.NotificationGovernor.MAX_TIER3_PER_DAY, d.dailyTier3Cap)
        assertEquals(com.laterbox.app.reminders.NotificationGovernor.MIN_TIER3_SPACING_MS, d.minTier3SpacingMs)
        assertFalse(d.globalPaused)
    }

    @Test
    fun remoteConfig_parsesAndClampsCategoryWeights() {
        val json = """
        {"schemaVersion":1,"revision":4,"publishedAt":"2026-12-02T00:00:00Z",
         "general":{"minRefreshIntervalSeconds":60,"staleCacheMaxAgeSeconds":604800},
         "versionPolicy":{},"maintenance":{},"announcements":[],"features":{},"ui":{"components":[]},
         "notifications":{"maxPendingDeferredPerCategory":5,
           "categoryWeights":{"movies_tv":1.6,"inbox_digest":0.4,"collections":9.0,"downloads":-1.0,"reminders":1.2,"system":0.8}}}
        """.trimIndent()
        val result = RemoteConfigValidator.parseAndValidate(
            rawJson = json,
            clientVersionCode = 228,
            source = com.laterbox.app.remoteconfig.RemoteConfigSource.NETWORK,
            enforceExpiry = false,
        )
        val p = (result as RemoteConfigParseResult.Valid).snapshot.notificationPolicy
        assertEquals(5, p.maxPendingDeferredPerCategory)
        assertEquals(1.6, p.categoryWeights.moviesTv, 1e-9)
        assertEquals(0.4, p.categoryWeights.inboxDigest, 1e-9)
        assertEquals(2.0, p.categoryWeights.collections, 1e-9)
        assertEquals(0.0, p.categoryWeights.downloads, 1e-9)
        assertEquals(1.2, p.categoryWeights.reminders, 1e-9)
        assertEquals(0.8, p.categoryWeights.system, 1e-9)
    }
}
