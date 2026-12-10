package com.laterbox.app.recap

import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.media.data.db.entity.DownloadedAssetEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class WeekWindow(
    val startMs: Long,
    val endExclusiveMs: Long,
    val label: String,
    val isCurrentWeek: Boolean,
    val zoneId: ZoneId
)

data class DayActivityPoint(
    val dayIndex: Int, // 0 = Mon .. 6 = Sun
    val dayLabel: String,
    val savedCount: Int,
    val watchedCount: Int
) {
    val total: Int get() = savedCount + watchedCount
}

data class WeeklyRecapData(
    val weekLabel: String,
    val isCurrentWeek: Boolean,
    val savedLinksCount: Int,
    val readLinksCount: Int,
    val inboxUnreadCount: Int,
    val moviesWatchedCount: Int,
    val episodesCompletedCount: Int,
    val watchTimeMinutes: Long,
    val downloadsCompletedCount: Int,
    val dailyActivity: List<DayActivityPoint>,
    val topDomains: List<Pair<String, Int>>,
    val topTitleName: String?
) {
    val hasAnyActivity: Boolean
        get() = savedLinksCount > 0 ||
            readLinksCount > 0 ||
            moviesWatchedCount > 0 ||
            episodesCompletedCount > 0 ||
            watchTimeMinutes > 0L ||
            downloadsCompletedCount > 0
}

object WeeklyRecapCalculator {

    private val DAY_LABELS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val DATE_FMT = DateTimeFormatter.ofPattern("MMM d", Locale.US)

    fun localWeekWindow(
        now: ZonedDateTime = ZonedDateTime.now(),
        weeksAgo: Int = 0
    ): WeekWindow {
        val safeWeeksAgo = weeksAgo.coerceAtLeast(0).toLong()
        val mondayStart = now
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .toLocalDate()
            .minusWeeks(safeWeeksAgo)
            .atStartOfDay(now.zone)
        val nextMonday = mondayStart.plusWeeks(1)
        val sunday = nextMonday.minusDays(1)
        val label = "${mondayStart.format(DATE_FMT)} – ${sunday.format(DATE_FMT)}"
        return WeekWindow(
            startMs = mondayStart.toInstant().toEpochMilli(),
            endExclusiveMs = nextMonday.toInstant().toEpochMilli(),
            label = label,
            isCurrentWeek = weeksAgo == 0,
            zoneId = now.zone
        )
    }

    fun compute(
        links: List<SavedLinkEntity>,
        watchHistory: List<MovieWatchHistoryEntity>,
        downloads: List<DownloadedAssetEntity>,
        window: WeekWindow
    ): WeeklyRecapData {
        fun inWindow(ts: Long): Boolean = ts in window.startMs until window.endExclusiveMs
        fun dayIndexOf(ts: Long): Int {
            val dow = Instant.ofEpochMilli(ts).atZone(window.zoneId).dayOfWeek.value // 1..7
            return (dow - 1).coerceIn(0, 6)
        }

        // Deduplicate links by id / normalized URL within the local week window
        val deduplicatedLinks = links
            .filter { it.originalUrl.isNotBlank() || it.normalizedUrl.isNotBlank() }
            .distinctBy { it.normalizedUrl.ifBlank { "id:${it.id}" } }

        val weekSavedLinks = deduplicatedLinks.filter { inWindow(it.createdAt) }
        val weekReadLinks = deduplicatedLinks.filter { link ->
            link.isRead && inWindow(link.updatedAt)
        }
        val inboxUnreadCount = deduplicatedLinks.count { !it.isArchived && !it.isRead }

        // Filter non-trailer watch history inside the week window and deduplicate per (titleKey, season, episode)
        val rawWeekWatch = watchHistory
            .filter { !it.isTrailer && inWindow(it.lastWatchedAt) }
            .filter { (it.canonicalId?.isNotBlank() == true) || it.compositeId.isNotBlank() }
        val weekWatch = rawWeekWatch
            .groupBy { entry ->
                val titleKey = entry.canonicalId?.takeIf { c -> c.isNotBlank() } ?: entry.compositeId
                Triple(titleKey, entry.seasonNumber ?: -1, entry.episodeNumber ?: -1)
            }
            .values
            .map { group -> group.maxBy { it.lastWatchedAt } }

        val distinctWatchedTitles = weekWatch
            .map { it.canonicalId?.takeIf { c -> c.isNotBlank() } ?: it.compositeId }
            .distinct()
            .size

        // Count only completed TV episodes (never completed movies)
        val episodesCompleted = weekWatch.count { entry ->
            val isEpisode = entry.seasonNumber != null ||
                entry.episodeNumber != null ||
                entry.kind.equals("tv_series", ignoreCase = true) ||
                entry.kind.equals("series", ignoreCase = true)
            entry.isCompleted && isEpisode
        }

        val maxReasonableEntryMs = 12L * 3_600_000L
        fun validWatchMs(entry: MovieWatchHistoryEntity): Long {
            val dur = entry.durationMs.coerceIn(0L, maxReasonableEntryMs)
            val pos = entry.positionMs.coerceAtLeast(0L)
            return when {
                pos > 0L && dur > 0L -> pos.coerceAtMost(dur)
                pos > 0L -> pos.coerceAtMost(maxReasonableEntryMs)
                entry.isCompleted && dur > 0L -> dur
                else -> 0L
            }
        }
        val watchTimeMs = weekWatch.sumOf { validWatchMs(it) }
        val watchTimeMinutes = (watchTimeMs / 60_000L).coerceAtLeast(0L)

        // Count only verified AVAILABLE downloads with valid file path/size, deduplicated
        val weekDownloads = downloads
            .filter {
                it.fileStatus.equals("AVAILABLE", ignoreCase = true) &&
                    inWindow(it.createdAt) &&
                    (it.localPath.isNotBlank() || it.fileSize > 0L)
            }
            .distinctBy { it.localPath.ifBlank { it.id } }
            .size

        val savedPerDay = IntArray(7)
        val watchedPerDay = IntArray(7)
        weekSavedLinks.forEach { savedPerDay[dayIndexOf(it.createdAt)]++ }
        weekWatch.forEach { watchedPerDay[dayIndexOf(it.lastWatchedAt)]++ }

        val dailyActivity = (0..6).map { idx ->
            DayActivityPoint(
                dayIndex = idx,
                dayLabel = DAY_LABELS[idx],
                savedCount = savedPerDay[idx],
                watchedCount = watchedPerDay[idx]
            )
        }

        val topDomains = weekSavedLinks
            .mapNotNull { it.domain.trim().takeIf { d -> d.isNotBlank() } }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .map { it.key to it.value }

        // Top title by total watch time in the week (tie-breaking by count, then recency)
        val topTitleName = weekWatch
            .filter { it.title.isNotBlank() }
            .groupBy { it.canonicalId?.takeIf { c -> c.isNotBlank() } ?: it.compositeId }
            .values
            .maxWithOrNull(
                compareBy<List<MovieWatchHistoryEntity>>(
                    { list -> list.sumOf { validWatchMs(it) } },
                    { list -> list.size },
                    { list -> list.maxOf { it.lastWatchedAt } }
                )
            )
            ?.maxByOrNull { it.lastWatchedAt }
            ?.title
            ?.takeIf { it.isNotBlank() }

        return WeeklyRecapData(
            weekLabel = window.label,
            isCurrentWeek = window.isCurrentWeek,
            savedLinksCount = weekSavedLinks.size,
            readLinksCount = weekReadLinks.size,
            inboxUnreadCount = inboxUnreadCount,
            moviesWatchedCount = distinctWatchedTitles,
            episodesCompletedCount = episodesCompleted,
            watchTimeMinutes = watchTimeMinutes,
            downloadsCompletedCount = weekDownloads,
            dailyActivity = dailyActivity,
            topDomains = topDomains,
            topTitleName = topTitleName
        )
    }
}
