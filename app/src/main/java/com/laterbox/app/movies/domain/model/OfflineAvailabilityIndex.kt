package com.laterbox.app.movies.domain.model

import java.util.Locale

enum class OfflineAvailabilityStatus {
    NONE,
    MOVIE_READY,
    EPISODE_READY,
    SERIES_PARTIAL,
    SERIES_COMPLETE
}

data class OfflineMediaAvailability(
    val status: OfflineAvailabilityStatus = OfflineAvailabilityStatus.NONE,
    val readyEpisodeCount: Int = 0,
    val totalEpisodeCount: Int? = null,
    val bestQualityLabel: String? = null
) {
    val isAnyReady: Boolean
        get() = status != OfflineAvailabilityStatus.NONE

    val isFullyReady: Boolean
        get() = status == OfflineAvailabilityStatus.MOVIE_READY ||
            status == OfflineAvailabilityStatus.EPISODE_READY ||
            status == OfflineAvailabilityStatus.SERIES_COMPLETE

    fun badgeText(): String? = when (status) {
        OfflineAvailabilityStatus.NONE -> null
        OfflineAvailabilityStatus.MOVIE_READY,
        OfflineAvailabilityStatus.EPISODE_READY,
        OfflineAvailabilityStatus.SERIES_COMPLETE -> READY_LABEL
        OfflineAvailabilityStatus.SERIES_PARTIAL ->
            if (totalEpisodeCount != null && totalEpisodeCount > 0) {
                "$readyEpisodeCount/$totalEpisodeCount downloaded"
            } else if (readyEpisodeCount == 1) {
                "1 ep downloaded"
            } else {
                "$readyEpisodeCount eps downloaded"
            }
    }

    fun accessibilityDescription(): String? = when (status) {
        OfflineAvailabilityStatus.NONE -> null
        OfflineAvailabilityStatus.MOVIE_READY -> "Ready to watch offline"
        OfflineAvailabilityStatus.EPISODE_READY -> "Episode ready to watch offline"
        OfflineAvailabilityStatus.SERIES_COMPLETE -> "All episodes ready to watch offline"
        OfflineAvailabilityStatus.SERIES_PARTIAL ->
            if (totalEpisodeCount != null && totalEpisodeCount > 0) {
                "$readyEpisodeCount of $totalEpisodeCount episodes ready to watch offline"
            } else {
                "$readyEpisodeCount ${if (readyEpisodeCount == 1) "episode" else "episodes"} ready to watch offline"
            }
    }

    companion object {
        const val READY_LABEL = "Downloaded"
        val NONE = OfflineMediaAvailability(OfflineAvailabilityStatus.NONE)
    }
}

/**
 * Shared, centralized offline availability index built from Room `DownloadedAssetEntity`
 * matches emitted by [com.laterbox.app.movies.domain.repository.MoviesRepository.observeOfflineAvailability].
 *
 * Matches strictly by provider/title/episode identity and canonical/alias links — never by display title —
 * and distinguishes full movie downloads, individual episodes, partial series downloads, and full series downloads.
 */
class OfflineAvailabilityIndex private constructor(
    private val movieReadyKeys: Set<String>,
    private val episodeKeys: Set<String>,
    private val episodesByTitleKey: Map<String, Set<Pair<Int, Int>>>,
    private val episodeHeightsByKey: Map<String, Set<Int>>,
    private val movieHeightsByTitleKey: Map<String, Set<Int>>,
    private val bestQualityByTitleKey: Map<String, String>,
    private val bestQualityByEpisodeKey: Map<String, String>
) {

    fun availabilityForTitle(
        item: MovieTitleSummary,
        knownTotalEpisodes: Int? = null
    ): OfflineMediaAvailability = availabilityForTitle(
        providerId = item.providerId,
        titleId = item.id,
        canonicalId = item.canonicalId,
        kind = item.kind,
        knownTotalEpisodes = knownTotalEpisodes
    )

    fun availabilityForTitle(
        providerId: String,
        titleId: String,
        canonicalId: String? = null,
        kind: MediaKind = MediaKind.MOVIE,
        knownTotalEpisodes: Int? = null
    ): OfflineMediaAvailability {
        val keys = candidateTitleKeys(providerId, titleId, canonicalId)
        if (keys.isEmpty()) return OfflineMediaAvailability.NONE

        val bestQuality = keys.firstNotNullOfOrNull { bestQualityByTitleKey[it] }
        val downloadedEpisodes = linkedSetOf<Pair<Int, Int>>()
        for (key in keys) {
            episodesByTitleKey[key]?.let(downloadedEpisodes::addAll)
        }

        if (!kind.isEpisodic) {
            if (keys.any { it in movieReadyKeys }) {
                return OfflineMediaAvailability(
                    status = OfflineAvailabilityStatus.MOVIE_READY,
                    bestQualityLabel = bestQuality
                )
            }
            if (downloadedEpisodes.isNotEmpty()) {
                return OfflineMediaAvailability(
                    status = OfflineAvailabilityStatus.MOVIE_READY,
                    bestQualityLabel = bestQuality
                )
            }
            return OfflineMediaAvailability.NONE
        }

        if (downloadedEpisodes.isNotEmpty()) {
            val readyCount = downloadedEpisodes.size
            val total = knownTotalEpisodes?.takeIf { it > 0 }
            val status = if (total != null && readyCount >= total) {
                OfflineAvailabilityStatus.SERIES_COMPLETE
            } else {
                OfflineAvailabilityStatus.SERIES_PARTIAL
            }
            return OfflineMediaAvailability(
                status = status,
                readyEpisodeCount = readyCount,
                totalEpisodeCount = total,
                bestQualityLabel = bestQuality
            )
        }

        // Legacy fallback when an episodic download was stored without season/episode numbers:
        // report as partial availability rather than claiming the entire series is downloaded.
        if (keys.any { it in movieReadyKeys }) {
            return OfflineMediaAvailability(
                status = OfflineAvailabilityStatus.SERIES_PARTIAL,
                readyEpisodeCount = 1,
                totalEpisodeCount = knownTotalEpisodes?.takeIf { it > 0 },
                bestQualityLabel = bestQuality
            )
        }

        return OfflineMediaAvailability.NONE
    }

    fun availabilityForEpisode(
        providerId: String,
        titleId: String,
        seasonNumber: Int,
        episodeNumber: Int,
        canonicalId: String? = null
    ): OfflineMediaAvailability {
        val keys = candidateTitleKeys(providerId, titleId, canonicalId)
        for (key in keys) {
            val epKey = "$key|$seasonNumber|$episodeNumber"
            if (epKey in episodeKeys) {
                return OfflineMediaAvailability(
                    status = OfflineAvailabilityStatus.EPISODE_READY,
                    readyEpisodeCount = 1,
                    totalEpisodeCount = 1,
                    bestQualityLabel = bestQualityByEpisodeKey[epKey]
                )
            }
        }
        return OfflineMediaAvailability.NONE
    }

    fun hasTitle(
        providerId: String,
        titleId: String,
        canonicalId: String? = null
    ): Boolean {
        val keys = candidateTitleKeys(providerId, titleId, canonicalId)
        return keys.any { it in movieReadyKeys || episodesByTitleKey[it]?.isNotEmpty() == true }
    }

    fun hasEpisode(
        providerId: String,
        titleId: String,
        seasonNum: Int,
        episodeNum: Int,
        canonicalId: String? = null
    ): Boolean = availabilityForEpisode(providerId, titleId, seasonNum, episodeNum, canonicalId).isAnyReady

    fun hasMovieQuality(
        providerId: String,
        titleId: String,
        qualityHeight: Int?,
        canonicalId: String? = null
    ): Boolean {
        val keys = candidateTitleKeys(providerId, titleId, canonicalId)
        if (keys.none { it in movieReadyKeys }) return false
        if (qualityHeight == null || qualityHeight <= 0) return true
        return keys.any { key -> qualityHeight in movieHeightsByTitleKey[key].orEmpty() }
    }

    fun allDownloadedEpisodes(
        providerId: String,
        titleId: String,
        canonicalId: String? = null
    ): Set<Pair<Int, Int>> {
        val keys = candidateTitleKeys(providerId, titleId, canonicalId)
        if (keys.isEmpty()) return emptySet()
        return buildSet {
            for (key in keys) {
                episodesByTitleKey[key]?.let(::addAll)
            }
        }
    }

    fun downloadedEpisodesForSeason(
        providerId: String,
        titleId: String,
        seasonNumber: Int,
        canonicalId: String? = null,
        qualityHeight: Int? = null
    ): Set<Int> {
        val keys = candidateTitleKeys(providerId, titleId, canonicalId)
        if (keys.isEmpty()) return emptySet()
        return buildSet {
            for (key in keys) {
                episodesByTitleKey[key]?.forEach { (s, e) ->
                    if (s == seasonNumber) {
                        if (qualityHeight == null || qualityHeight <= 0) {
                            add(e)
                        } else {
                            val heights = episodeHeightsByKey["$key|$s|$e"].orEmpty()
                            if (qualityHeight in heights) add(e)
                        }
                    }
                }
            }
        }
    }

    fun seasonAvailability(
        providerId: String,
        titleId: String,
        seasonNumber: Int,
        seasonEpisodeCount: Int? = null,
        canonicalId: String? = null
    ): OfflineMediaAvailability {
        val readyEps = downloadedEpisodesForSeason(providerId, titleId, seasonNumber, canonicalId)
        if (readyEps.isEmpty()) return OfflineMediaAvailability.NONE
        val total = seasonEpisodeCount?.takeIf { it > 0 }
        val status = if (total != null && readyEps.size >= total) {
            OfflineAvailabilityStatus.SERIES_COMPLETE
        } else {
            OfflineAvailabilityStatus.SERIES_PARTIAL
        }
        return OfflineMediaAvailability(
            status = status,
            readyEpisodeCount = readyEps.size,
            totalEpisodeCount = total
        )
    }

    companion object {
        val EMPTY = OfflineAvailabilityIndex(
            movieReadyKeys = emptySet(),
            episodeKeys = emptySet(),
            episodesByTitleKey = emptyMap(),
            episodeHeightsByKey = emptyMap(),
            movieHeightsByTitleKey = emptyMap(),
            bestQualityByTitleKey = emptyMap(),
            bestQualityByEpisodeKey = emptyMap()
        )

        private fun normalizeCompositeKey(providerId: String, titleId: String): String? {
            val p = providerId.trim().lowercase(Locale.US)
            val t = titleId.trim().lowercase(Locale.US)
            if (p.isEmpty() || t.isEmpty()) return null
            return "$p|$t"
        }

        private fun normalizeCanonicalKey(canonicalId: String?): String? {
            val cid = canonicalId?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return null
            return "canonical:$cid"
        }

        private fun candidateTitleKeys(
            providerId: String,
            titleId: String,
            canonicalId: String?
        ): List<String> = buildList {
            normalizeCompositeKey(providerId, titleId)?.let(::add)
            normalizeCanonicalKey(canonicalId)?.let(::add)
        }

        private val QUALITY_HEIGHT_REGEX = Regex("(\\d{3,4})")

        private fun parseHeight(qualityLabel: String?): Int {
            if (qualityLabel.isNullOrBlank()) return 0
            return QUALITY_HEIGHT_REGEX.find(qualityLabel)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }

        fun from(matches: List<OfflineMediaMatch>): OfflineAvailabilityIndex {
            if (matches.isEmpty()) return EMPTY
            val movieReady = HashSet<String>(matches.size * 2)
            val episodes = HashSet<String>(matches.size * 2)
            val episodesByTitle = HashMap<String, MutableSet<Pair<Int, Int>>>(matches.size * 2)
            val episodeHeights = HashMap<String, MutableSet<Int>>()
            val movieHeights = HashMap<String, MutableSet<Int>>()
            val bestQualityTitle = HashMap<String, String>()
            val bestQualityEpisode = HashMap<String, String>()

            fun recordBestQuality(map: MutableMap<String, String>, key: String, quality: String?) {
                val q = quality?.trim()?.takeIf { it.isNotEmpty() } ?: return
                val existing = map[key]
                if (existing == null || parseHeight(q) > parseHeight(existing)) {
                    map[key] = q
                }
            }

            for (match in matches) {
                val parts = match.sourceRef.split("|")
                if (parts.size < 2) continue
                val primaryKey = normalizeCompositeKey(parts[0], parts[1]) ?: continue
                val keys = buildSet {
                    add(primaryKey)
                    match.aliasTitleKeys.forEach { alias ->
                        val aliasParts = alias.split("|", limit = 2)
                        if (aliasParts.size == 2) {
                            normalizeCompositeKey(aliasParts[0], aliasParts[1])?.let(::add)
                        } else {
                            alias.trim().lowercase(Locale.US).takeIf { it.isNotEmpty() }?.let(::add)
                        }
                    }
                    normalizeCanonicalKey(match.canonicalId)?.let(::add)
                }

                val s = match.seasonNumber?.takeIf { it > 0 }
                val e = match.episodeNumber?.takeIf { it > 0 }
                val qHeight = parseHeight(match.qualityLabel)
                if (s != null && e != null) {
                    for (key in keys) {
                        val epKey = "$key|$s|$e"
                        episodes.add(epKey)
                        episodesByTitle.getOrPut(key) { linkedSetOf() }.add(s to e)
                        if (qHeight > 0) {
                            episodeHeights.getOrPut(epKey) { hashSetOf() }.add(qHeight)
                        }
                        recordBestQuality(bestQualityTitle, key, match.qualityLabel)
                        recordBestQuality(bestQualityEpisode, epKey, match.qualityLabel)
                    }
                } else {
                    for (key in keys) {
                        movieReady.add(key)
                        if (qHeight > 0) {
                            movieHeights.getOrPut(key) { hashSetOf() }.add(qHeight)
                        }
                        recordBestQuality(bestQualityTitle, key, match.qualityLabel)
                    }
                }
            }

            return OfflineAvailabilityIndex(
                movieReadyKeys = movieReady,
                episodeKeys = episodes,
                episodesByTitleKey = episodesByTitle,
                episodeHeightsByKey = episodeHeights,
                movieHeightsByTitleKey = movieHeights,
                bestQualityByTitleKey = bestQualityTitle,
                bestQualityByEpisodeKey = bestQualityEpisode
            )
        }
    }
}

typealias OfflineMediaLookup = OfflineAvailabilityIndex
