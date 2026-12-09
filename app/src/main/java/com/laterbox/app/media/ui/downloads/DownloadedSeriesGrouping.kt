package com.laterbox.app.media.ui.downloads

import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.movies.data.download.MoviesDownloadBridge

data class ParsedEpisodeSourceRef(
    val providerId: String,
    val titleId: String,
    val seriesKey: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val qualityLabel: String?
) {
    val episodeKey: String get() = "$seriesKey|$seasonNumber|$episodeNumber"
}

data class DownloadedEpisodeEntry(
    val asset: MediaAsset,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val qualityLabel: String?
)

data class DownloadedSeasonGroup(
    val seasonNumber: Int,
    val episodes: List<DownloadedEpisodeEntry>
)

sealed interface DownloadLibraryEntry {
    val entryKey: String
    val sortTimestamp: Long

    data class SeriesGroup(
        val seriesKey: String,
        val providerId: String,
        val titleId: String,
        val seriesTitle: String,
        val posterUrl: String?,
        val seasons: List<DownloadedSeasonGroup>,
        val allAssets: List<MediaAsset>,
        val distinctEpisodeCount: Int,
        val totalFileCount: Int,
        val totalBytes: Long,
        override val sortTimestamp: Long
    ) : DownloadLibraryEntry {
        override val entryKey: String get() = "series_$seriesKey"
    }

    data class SingleAsset(
        val asset: MediaAsset
    ) : DownloadLibraryEntry {
        override val entryKey: String get() = "asset_${asset.id}"
        override val sortTimestamp: Long get() = asset.createdAt
    }
}

object DownloadedSeriesGrouper {

    private val EPISODE_SUFFIX_REGEX = Regex(
        """\s*[·\-]\s*S\d+(?:\s*[·\-]?\s*E\d+)?(?:\s*\([^)]*\))?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val QUALITY_SUFFIX_REGEX = Regex("""\s*\([^)]*\)\s*$""")

    fun resolveMovieDetailTarget(asset: MediaAsset): Pair<String, String>? {
        if (!asset.contentCategory.equals(MoviesDownloadBridge.CATEGORY_MOVIE, ignoreCase = true)) {
            return null
        }
        val rawRef = asset.sourceRef?.trim().takeIf { !it.isNullOrEmpty() } ?: return null
        val parts = rawRef.split("|")
        if (parts.size < 2) return null
        val providerId = parts[0].trim()
        val titleId = parts[1].trim()
        if (providerId.isBlank() || titleId.isBlank()) return null
        return providerId to titleId
    }

    fun parseEpisodeSourceRef(asset: MediaAsset): ParsedEpisodeSourceRef? {
        if (!asset.contentCategory.equals(MoviesDownloadBridge.CATEGORY_EPISODE, ignoreCase = true)) {
            return null
        }
        val rawRef = asset.sourceRef?.trim().takeIf { !it.isNullOrEmpty() } ?: return null
        val parts = rawRef.split("|")
        if (parts.size < 4) return null

        val providerId = parts[0].trim()
        val titleId = parts[1].trim()
        val seasonNumber = parts[2].trim().toIntOrNull() ?: return null
        val episodeNumber = parts[3].trim().toIntOrNull() ?: return null
        if (providerId.isBlank() || titleId.isBlank() || seasonNumber <= 0 || episodeNumber <= 0) {
            return null
        }
        val refQuality = parts.getOrNull(4)?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedQuality = refQuality
            ?: asset.versionTag?.trim()?.takeIf { it.isNotEmpty() }
            ?: asset.qualityLabel?.trim()?.takeIf { it.isNotEmpty() }

        return ParsedEpisodeSourceRef(
            providerId = providerId,
            titleId = titleId,
            seriesKey = "$providerId:$titleId",
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            qualityLabel = resolvedQuality
        )
    }

    fun extractSeriesDisplayTitle(rawTitle: String?): String {
        val cleaned = rawTitle?.trim().orEmpty()
        if (cleaned.isBlank()) return "TV Series"
        val stripped = cleaned
            .replace(EPISODE_SUFFIX_REGEX, "")
            .replace(QUALITY_SUFFIX_REGEX, "")
            .trim()
        return stripped.ifBlank { cleaned }
    }

    fun group(assets: List<MediaAsset>): List<DownloadLibraryEntry> {
        if (assets.isEmpty()) return emptyList()

        data class ParsedPair(
            val asset: MediaAsset,
            val ref: ParsedEpisodeSourceRef
        )

        val groupedEpisodes = linkedMapOf<String, MutableList<ParsedPair>>()
        val singleEntries = mutableListOf<DownloadLibraryEntry.SingleAsset>()

        for (asset in assets) {
            val parsed = parseEpisodeSourceRef(asset)
            if (parsed == null) {
                singleEntries.add(DownloadLibraryEntry.SingleAsset(asset))
            } else {
                groupedEpisodes.getOrPut(parsed.seriesKey) { mutableListOf() }
                    .add(ParsedPair(asset, parsed))
            }
        }

        val seriesEntries = ArrayList<DownloadLibraryEntry>(groupedEpisodes.size + singleEntries.size)
        for ((seriesKey, pairs) in groupedEpisodes) {
            val firstRef = pairs[0].ref
            pairs.sortWith(
                compareBy<ParsedPair> { it.ref.seasonNumber }
                    .thenBy { it.ref.episodeNumber }
                    .thenBy { it.asset.createdAt }
            )
            // pairs is already sorted by (seasonNumber, episodeNumber, createdAt), so seasons & distinct episodes can be built in a single linear pass!
            val seasons = ArrayList<DownloadedSeasonGroup>(4)
            val allAssets = ArrayList<MediaAsset>(pairs.size)
            var currentSeason = -1
            var currentSeasonEpisodes = ArrayList<DownloadedEpisodeEntry>()
            var lastSeasonForDistinct = -1
            var lastEpisodeForDistinct = -1
            var distinctEpisodes = 0
            var totalBytes = 0L
            var maxCreatedAt = Long.MIN_VALUE
            var seriesTitle: String? = null
            var posterUrl: String? = null

            for (pair in pairs) {
                val ref = pair.ref
                val asset = pair.asset
                allAssets.add(asset)
                if (ref.seasonNumber != currentSeason) {
                    if (currentSeason != -1) {
                        seasons.add(DownloadedSeasonGroup(currentSeason, currentSeasonEpisodes))
                        currentSeasonEpisodes = ArrayList()
                    }
                    currentSeason = ref.seasonNumber
                }
                currentSeasonEpisodes.add(
                    DownloadedEpisodeEntry(
                        asset = asset,
                        seasonNumber = ref.seasonNumber,
                        episodeNumber = ref.episodeNumber,
                        qualityLabel = ref.qualityLabel
                    )
                )
                if (ref.seasonNumber != lastSeasonForDistinct || ref.episodeNumber != lastEpisodeForDistinct) {
                    distinctEpisodes++
                    lastSeasonForDistinct = ref.seasonNumber
                    lastEpisodeForDistinct = ref.episodeNumber
                }
                if (seriesTitle == null) {
                    seriesTitle = asset.album?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (posterUrl == null) {
                    posterUrl = asset.artworkUrl?.takeIf { it.isNotBlank() }
                        ?: asset.thumbnailPath?.takeIf { it.isNotBlank() }
                }
                val sz = asset.fileSize
                if (sz > 0L) totalBytes += sz
                if (asset.createdAt > maxCreatedAt) maxCreatedAt = asset.createdAt
            }
            if (currentSeason != -1) {
                seasons.add(DownloadedSeasonGroup(currentSeason, currentSeasonEpisodes))
            }

            seriesEntries.add(
                DownloadLibraryEntry.SeriesGroup(
                    seriesKey = seriesKey,
                    providerId = firstRef.providerId,
                    titleId = firstRef.titleId,
                    seriesTitle = seriesTitle ?: extractSeriesDisplayTitle(pairs[0].asset.title),
                    posterUrl = posterUrl,
                    seasons = seasons,
                    allAssets = allAssets,
                    distinctEpisodeCount = distinctEpisodes,
                    totalFileCount = pairs.size,
                    totalBytes = totalBytes,
                    sortTimestamp = maxCreatedAt
                )
            )
        }
        seriesEntries.addAll(singleEntries)
        seriesEntries.sortByDescending { it.sortTimestamp }
        return seriesEntries
    }
}
