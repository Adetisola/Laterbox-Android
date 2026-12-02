package com.laterbox.app.reminders.intelligence

import com.laterbox.app.reminders.NotificationHelper

/** Per-hour (local time) counts of delivered and engaged notifications. */
class HourlyEngagementProfile(posted: IntArray, opened: IntArray) {
    val posted: IntArray = IntArray(24) { posted.getOrElse(it) { 0 }.coerceAtLeast(0) }
    val opened: IntArray = IntArray(24) { opened.getOrElse(it) { 0 }.coerceAtLeast(0) }
    val totalPosted: Int get() = posted.sum()

    /** Laplace-smoothed open rate for [hour]. */
    fun rate(hour: Int): Double = (opened[hour] + 0.5) / (posted[hour] + 2.0)
}

/**
 * Chooses delivery windows from a user's own engagement history. With too little data it
 * stays neutral (never defers), so behaviour is unchanged for new users. Quiet Hours are
 * always honoured; this engine only ever *defers* inside the allowed window.
 */
object NotificationTimingEngine {
    const val MIN_SAMPLES = 10
    const val DEFAULT_HOUR = 19
    private const val GOOD_ENOUGH_RATIO = 0.6

    private fun allowed(hour: Int, quietEnabled: Boolean, quietStart: Int, quietEnd: Int): Boolean =
        !(quietEnabled && NotificationHelper.isWithinQuietHours(hour, quietStart, quietEnd))

    fun bestDeliveryHour(
        profile: HourlyEngagementProfile?,
        quietEnabled: Boolean,
        quietStart: Int,
        quietEnd: Int,
    ): Int? {
        val candidates = (0..23).filter { allowed(it, quietEnabled, quietStart, quietEnd) }
        if (candidates.isEmpty()) return null
        if (profile == null || profile.totalPosted < MIN_SAMPLES) {
            return candidates.minByOrNull { circularDistance(it, DEFAULT_HOUR) }
        }
        return candidates.maxWithOrNull(
            compareBy<Int> { profile.rate(it) }.thenBy { -circularDistance(it, DEFAULT_HOUR) }
        )
    }

    /** True when delivering at [currentHour] is acceptable for this user. */
    fun isGoodTimeNow(
        profile: HourlyEngagementProfile?,
        currentHour: Int,
        quietEnabled: Boolean,
        quietStart: Int,
        quietEnd: Int,
    ): Boolean {
        if (!allowed(currentHour, quietEnabled, quietStart, quietEnd)) return false
        if (profile == null || profile.totalPosted < MIN_SAMPLES) return true
        val best = bestDeliveryHour(profile, quietEnabled, quietStart, quietEnd) ?: return true
        return profile.rate(currentHour) >= GOOD_ENOUGH_RATIO * profile.rate(best)
    }

    private fun circularDistance(a: Int, b: Int): Int {
        val d = kotlin.math.abs(a - b)
        return minOf(d, 24 - d)
    }
}
