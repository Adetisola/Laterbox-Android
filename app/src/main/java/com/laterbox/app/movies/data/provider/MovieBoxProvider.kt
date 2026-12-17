package com.laterbox.app.movies.data.provider

import android.util.Log
import com.laterbox.app.BuildConfig
import com.laterbox.app.data.preferences.MovieBoxEndpointConfig
import com.laterbox.app.movies.domain.model.AudioDubInfo
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.CastMember
import com.laterbox.app.movies.domain.model.CataloguePage
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.EpisodeItem
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PersonFilmography
import com.laterbox.app.movies.domain.model.PlaybackMarkerWindow
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.domain.model.PlaybackSource
import com.laterbox.app.movies.domain.model.SearchSuggestion
import com.laterbox.app.movies.domain.model.SeasonSummary
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.model.SubtitleTrack
import com.laterbox.app.movies.domain.provider.MovieDetailsProvider
import com.laterbox.app.movies.domain.provider.MoviesCatalogueProvider
import com.laterbox.app.movies.domain.provider.MoviesSearchProvider
import com.laterbox.app.movies.domain.provider.PlaybackSourceProvider
import com.laterbox.app.movies.domain.provider.SubtitleProvider
import com.laterbox.app.movies.domain.provider.SeriesEpisodeProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException

enum class MovieBoxFailureCategory(val analyticsTag: String) {
    REMOTE_DISABLED("moviebox_disabled"),
    LOCAL_AUTH_UNAVAILABLE("moviebox_local_auth_error"),
    BACKEND_AUTH_REJECTED("moviebox_auth_rejected"),
    UPGRADE_REQUIRED("moviebox_upgrade_required"),
    RATE_LIMITED("moviebox_rate_limited"),
    NOT_FOUND("moviebox_not_found"),
    UPSTREAM_BOOTSTRAP_FAILED("moviebox_bootstrap_error"),
    UPSTREAM_REQUEST_FAILED("moviebox_upstream_error"),
    TIMEOUT("moviebox_timeout_error"),
    NETWORK_ERROR("moviebox_network_error"),
    PARSE_ERROR("moviebox_parse_error"),
    UNKNOWN("moviebox_unknown_error"),
}

class MovieBoxApiException(
    val httpCode: Int?,
    message: String,
    val isAuthFailure: Boolean = (httpCode == 401 || httpCode == 403),
    val isRateLimited: Boolean = (httpCode == 429),
    val isServerFailure: Boolean = (httpCode != null && httpCode in 500..599),
    val failureCategory: MovieBoxFailureCategory = inferCategory(httpCode, message, null),
    val diagnosticReason: String? = null,
    val retryAfterSeconds: Long? = null,
    cause: Throwable? = null
) : IOException(message, cause) {
    companion object {
        internal fun inferCategory(
            httpCode: Int?,
            detail: String?,
            cause: Throwable?
        ): MovieBoxFailureCategory = when {
            httpCode == 401 || httpCode == 403 -> MovieBoxFailureCategory.BACKEND_AUTH_REJECTED
            httpCode == 404 -> MovieBoxFailureCategory.NOT_FOUND
            httpCode == 426 -> MovieBoxFailureCategory.UPGRADE_REQUIRED
            httpCode == 429 -> MovieBoxFailureCategory.RATE_LIMITED
            httpCode != null && httpCode in 500..599 -> {
                val lower = detail.orEmpty().lowercase(Locale.ROOT)
                if (lower.contains("bootstrap") || lower.contains("token")) {
                    MovieBoxFailureCategory.UPSTREAM_BOOTSTRAP_FAILED
                } else {
                    MovieBoxFailureCategory.UPSTREAM_REQUEST_FAILED
                }
            }
            cause is SocketTimeoutException -> MovieBoxFailureCategory.TIMEOUT
            cause is IOException -> MovieBoxFailureCategory.NETWORK_ERROR
            else -> MovieBoxFailureCategory.UNKNOWN
        }
    }
}

class MovieBoxProvider(
    private val okHttpClient: OkHttpClient,
    private val baseUrlProvider: suspend () -> String,
    private val retryDelayMs: Long = 250L,
    private val appCheckTokenProvider: suspend (forceRefresh: Boolean) -> String? = { null },
    private val authHeaderProvider: (suspend (forceRefresh: Boolean) -> Pair<String, String>?)? = null,
    private val authDiagnosticProvider: (() -> String?)? = null,
    private val nativeStreamResolver: MovieBoxNativeStreamResolver? = null,
) : MoviesCatalogueProvider,
    MoviesSearchProvider,
    MovieDetailsProvider,
    SeriesEpisodeProvider,
    PlaybackSourceProvider,
    SubtitleProvider {

    private suspend fun resolveAuthHeader(forceRefresh: Boolean): Pair<String, String>? =
        com.laterbox.app.auth.LaterboxBackendAuthProvider.resolveAuthHeader(
            forceRefresh, authHeaderProvider, appCheckTokenProvider
        )

    override val providerId: String = PROVIDER_ID
    override val displayName: String = "Streaming Catalogue"
    override val sourceBadge: DataSourceBadge = DataSourceBadge.LIVE_MOVIEBOX

    private val detailPathCache = ConcurrentHashMap<String, String>()
    private val imdbIdCache = ConcurrentHashMap<String, String>()
    private val titleCache = ConcurrentHashMap<String, String>()
    private val trailerCache = ConcurrentHashMap<String, String>()
    private val trailerHeadersCache = ConcurrentHashMap<String, Map<String, String>>()
    private val episodeSizesCache = ConcurrentHashMap<String, ConcurrentHashMap<Int, Map<Int, Double>>>()
    private val episodeMetadataCache = ConcurrentHashMap<String, Map<Int, EpisodeMetadataEnrichment>>()
    private val markerWindowCache = ConcurrentHashMap<String, Pair<PlaybackMarkerWindow?, PlaybackMarkerWindow?>>()
    private val segmentMarkersCache = ConcurrentHashMap<String, Pair<Long, com.laterbox.app.intelligence.model.TitleSegmentMarkers>>()
    private val searchUpstreamCursor = ConcurrentHashMap<String, Int>()
    private val playbackCache = ConcurrentHashMap<String, Pair<Long, PlaybackResolution.Available>>()
    private val inflightPlayback = ConcurrentHashMap<String, CompletableDeferred<Result<PlaybackResolution>>>()
    private val lastNativeSuccessAtMs = ConcurrentHashMap<String, Long>()
    private val skipNativeOnceKeys = ConcurrentHashMap<String, Long>()

    fun invalidatePlaybackCache(titleId: String, seasonNumber: Int? = null, episodeNumber: Int? = null) {
        val se = seasonNumber?.takeIf { it > 0 } ?: 0
        val ep = episodeNumber?.takeIf { it > 0 } ?: 0
        val cacheKey = "$titleId:$se:$ep"
        playbackCache.remove(cacheKey)
        val nativeAt = lastNativeSuccessAtMs.remove(cacheKey)
        if (nativeAt != null && (System.currentTimeMillis() - nativeAt) <= 90_000L) {
            skipNativeOnceKeys[cacheKey] = System.currentTimeMillis()
        }
    }

    data class EpisodeMetadataEnrichment(
        val episodeNumber: Int,
        val title: String?,
        val overview: String?,
        val runtimeMinutes: Int?,
        val airDate: String?,
        val stillUrl: String?
    )

    @Volatile
    private var cachedGenres: List<String> = emptyList()

    suspend fun activeBaseUrl(): String = baseUrlProvider().trim().trimEnd('/')

    override suspend fun getHomeFeed(): Result<MoviesHomeFeed> = withContext(Dispatchers.IO) {
        runCatching {
            val url = requireBaseHttpUrl().newBuilder()
                .addPathSegment("home")
                .build()
            val body = executeGet(url)
            val root = JSONObject(body)
            val data = root.optJSONObject("data") ?: root
            val operatingList = data.optJSONArray("operatingList")
                ?: throw MovieBoxApiException(
                    httpCode = null,
                    message = root.optCleanString("message")
                        ?: "Discovery sections are not available right now.",
                    failureCategory = MovieBoxFailureCategory.PARSE_ERROR,
                    diagnosticReason = "missing_operating_list"
                )

            val banners = mutableListOf<MovieTitleSummary>()
            val sections = mutableListOf<BrowseSection>()
            val extractedGenres = mutableListOf<String>()
            val seenSectionIds = mutableSetOf<String>()

            for (i in 0 until operatingList.length()) {
                val op = operatingList.optJSONObject(i) ?: continue
                val opType = op.optCleanString("type").orEmpty()
                val opTitle = op.optCleanString("title")

                when {
                    opType.equals("BANNER", ignoreCase = true) ||
                        (op.has("banner") && !op.isNull("banner")) -> {
                        val bannerObj = op.optJSONObject("banner")
                        val bannerItems = bannerObj?.optJSONArray("items") ?: JSONArray()
                        for (j in 0 until bannerItems.length()) {
                            val entry = bannerItems.optJSONObject(j) ?: continue
                            val externalUrl = entry.optCleanString("url")
                            if (externalUrl != null) continue
                            val bannerImageObj = entry.optJSONObject("image")
                            val bannerImageRaw = bannerImageObj?.optCleanString("url")
                            val bannerW = bannerImageObj?.optIntOrNull("width")?.takeIf { it > 0 }
                            val bannerH = bannerImageObj?.optIntOrNull("height")?.takeIf { it > 0 }
                            val bannerIsPortrait = bannerW != null && bannerH != null && bannerH > bannerW
                            val sub = entry.optJSONObject("subject")
                            val entryStillsObj = entry.optJSONObject("stills")
                            val subStillsObj = sub?.optJSONObject("stills") ?: entryStillsObj
                            val subStillsUrl = subStillsObj?.optCleanString("url")
                            val subStillsW = subStillsObj?.optIntOrNull("width")?.takeIf { it > 0 }
                            val subStillsH = subStillsObj?.optIntOrNull("height")?.takeIf { it > 0 }
                            val subStillsIsNonLandscape = subStillsW != null && subStillsH != null &&
                                (subStillsW.toDouble() / subStillsH.toDouble()) < MovieTitleSummary.MIN_HERO_LANDSCAPE_ASPECT
                            val bannerIsNonLandscape = bannerW != null && bannerH != null &&
                                (bannerW.toDouble() / bannerH.toDouble()) < MovieTitleSummary.MIN_HERO_LANDSCAPE_ASPECT
                            val useSubStillsInstead = !subStillsUrl.isNullOrBlank() &&
                                !subStillsIsNonLandscape &&
                                (bannerImageRaw.isNullOrBlank() || bannerIsNonLandscape)
                            val selectedBannerUrl = if (useSubStillsInstead) subStillsUrl else bannerImageRaw
                            val selectedBannerW = if (useSubStillsInstead) subStillsW else bannerW
                            val selectedBannerH = if (useSubStillsInstead) subStillsH else bannerH
                            val selectedBannerBlurHash = if (useSubStillsInstead) {
                                subStillsObj?.optCleanString("blurHash") ?: subStillsObj?.optCleanString("blur_hash")
                            } else {
                                bannerImageObj?.optCleanString("blurHash") ?: bannerImageObj?.optCleanString("blur_hash")
                            }
                            val trailerUrl = (sub ?: entry)
                                .optJSONObject("trailer")
                                ?.optJSONObject("videoAddress")
                                ?.optCleanString("url")
                                ?: entry.optJSONObject("trailer")
                                    ?.optJSONObject("videoAddress")
                                    ?.optCleanString("url")

                            if (sub != null) {
                                parseSubjectObject(
                                    obj = sub,
                                    backdropOverride = selectedBannerUrl,
                                    backdropBlurHashOverride = selectedBannerBlurHash,
                                    backdropWidthOverride = selectedBannerW,
                                    backdropHeightOverride = selectedBannerH,
                                    trailerOverride = trailerUrl
                                )?.let { banners.add(it) }
                            } else {
                                val id = (entry.optCleanString("subjectId")
                                    ?: entry.optCleanString("subject_id")
                                    ?: entry.optCleanString("id"))
                                    ?.takeUnless { it == "0" }
                                val subjectType = entry.optIntOrNull("subjectType") ?: entry.optIntOrNull("subject_type")
                                if (isExcludedSubjectType(subjectType)) continue
                                val title = entry.optCleanString("title") ?: opTitle
                                if (id != null && title != null) {
                                    val dp = entry.optCleanString("detailPath") ?: entry.optCleanString("detail_path")
                                    cacheMetadata(id, title, dp, trailerUrl)
                                    val coverObj = entry.optJSONObject("cover")
                                    val cover = coverObj?.optCleanString("url") ?: entry.optCleanString("cover")
                                    val coverBlurHash = coverObj?.optCleanString("blurHash") ?: entry.optCleanString("cover_blur_hash")
                                    val releaseDateStr = entry.optCleanString("releaseDate") ?: entry.optCleanString("release_date")
                                    val durationMins = parseSummaryDurationMinutes(entry)
                                    val genres = parseGenres(entry.optCleanString("genre"))
                                    val hasEpisodicHints = hasEpisodicPayloadHints(entry)
                                    val itemKind = parseMediaKind(
                                        subjectType = subjectType,
                                        typeLabel = entry.optCleanString("type"),
                                        genreRaw = entry.optCleanString("genre"),
                                        durationMinutes = durationMins,
                                        hasEpisodicHints = hasEpisodicHints
                                    )
                                    banners.add(
                                        MovieTitleSummary(
                                            id = id,
                                            providerId = PROVIDER_ID,
                                            kind = itemKind,
                                            title = title,
                                            releaseYear = parseYear(releaseDateStr, entry.optCleanString("year")),
                                            durationMinutes = durationMins,
                                            rating = entry.optRating("imdbRatingValue", "imdb_rating", "rating"),
                                            posterUrl = cover,
                                            backdropUrl = selectedBannerUrl,
                                            genres = genres,
                                            summary = entry.optCleanString("description"),
                                            language = entry.optCleanString("language"),
                                            country = entry.optCleanString("countryName") ?: entry.optCleanString("country"),
                                            detailPath = dp,
                                            trailerUrl = trailerUrl,
                                            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                                            isPlayableHint = true,
                                            releaseDate = releaseDateStr,
                                            subjectType = subjectType ?: inferSubjectType(itemKind),
                                            posterBlurHash = coverBlurHash,
                                            backdropBlurHash = selectedBannerBlurHash,
                                            backdropWidth = selectedBannerW,
                                            backdropHeight = selectedBannerH
                                        )
                                    )
                                }
                            }
                        }
                    }

                    opType.equals("SPORT_LIVE", ignoreCase = true) -> Unit

                    opType.equals("FILTER", ignoreCase = true) || (op.has("filters") && !op.has("subjects")) -> {
                        val filters = op.optJSONArray("filters") ?: JSONArray()
                        for (j in 0 until filters.length()) {
                            filters.optJSONObject(j)?.optCleanString("title")?.let { filterTitle ->
                                val normalized = normalizeVerifiedGenre(filterTitle) ?: filterTitle
                                extractedGenres.add(normalized)
                            }
                        }
                    }

                    else -> {
                        val subjects = op.optJSONArray("subjects") ?: continue
                        val sectionItems = buildList {
                            for (j in 0 until subjects.length()) {
                                val sub = subjects.optJSONObject(j) ?: continue
                                parseSubjectObject(sub)?.let { add(it) }
                            }
                        }.distinctBy { it.id }

                        if (sectionItems.isNotEmpty()) {
                            val baseSlug = op.optCleanString("opId")
                                ?: opTitle?.lowercase(Locale.US)
                                    ?.replace(Regex("[^a-z0-9]+"), "_")
                                    ?.trim('_')
                                ?: "section_$i"
                            val uniqueId = if (seenSectionIds.add(baseSlug)) baseSlug else "${baseSlug}_$i"
                            val style = if (opType.equals("APPOINTMENT_LIST", ignoreCase = true)) {
                                SectionStyle.COLLECTION
                            } else {
                                SectionStyle.RAIL
                            }
                            sections.add(
                                BrowseSection(
                                    id = uniqueId,
                                    title = opTitle ?: "Featured",
                                    subtitle = op.optCleanString("subTitle") ?: op.optCleanString("description"),
                                    style = style,
                                    items = sectionItems
                                )
                            )
                        }
                    }
                }
            }

            val finalBanners = banners.distinctBy { it.id }

            val apiGenres = buildList {
                val arr = data.optJSONArray("genres") ?: JSONArray()
                for (gIdx in 0 until arr.length()) {
                    arr.optString(gIdx).trim()
                        .takeIf { it.isNotBlank() }
                        ?.let { raw ->
                            add(normalizeVerifiedGenre(raw) ?: raw)
                        }
                }
            }

            val genreList = buildList {
                add("All")
                val discovered = when {
                    apiGenres.isNotEmpty() -> apiGenres
                    extractedGenres.isNotEmpty() -> extractedGenres
                    else -> VERIFIED_GENRES
                }.filterNot { it.equals("All", ignoreCase = true) }
                    .distinct()
                addAll(discovered)
            }
            if (genreList.size > 1) {
                cachedGenres = genreList
            }

            MoviesHomeFeed(
                featuredBanners = finalBanners,
                sections = sections,
                genres = genreList,
                activeProviderNotice = null,
                isOfflineCached = false,
                containsSampleFixtures = false
            )
        }
    }

    override suspend fun getCatalogue(
        kind: MediaKind,
        page: Int,
        pageSize: Int,
        genre: String?,
        sort: CatalogueSort,
        country: String?,
        year: String?
    ): Result<CataloguePage> = withContext(Dispatchers.IO) {
        if (kind == MediaKind.SHORT_DRAMA) {
            return@withContext getShortDramaCatalogue(
                page = page,
                pageSize = pageSize,
                genre = genre,
                sort = sort,
                country = country,
                year = year
            )
        }
        runCatching {
            val safePage = page.coerceAtLeast(1)
            val safePageSize = pageSize.coerceIn(1, 50)
            val endpoint = if (kind == MediaKind.TV_SERIES) "tv-series" else "movies"
            val normalizedGenre = normalizeVerifiedGenre(genre)
            val normalizedCountry = normalizeVerifiedCountry(country)
            val normalizedYear = year?.trim()?.takeIf { YEAR_REGEX.matches(it) }
            val apiSort = when (sort) {
                CatalogueSort.POPULAR -> "Hottest"
                CatalogueSort.TOP_RATED -> "Rating"
                CatalogueSort.NEWEST -> "Latest"
            }

            val urlBuilder = requireBaseHttpUrl().newBuilder()
                .addPathSegment(endpoint)
                .addQueryParameter("page", safePage.toString())
                .addQueryParameter("per_page", safePageSize.toString())
                .addQueryParameter("sort", apiSort)
            if (normalizedGenre != null) {
                urlBuilder.addQueryParameter("genre", normalizedGenre)
            }
            if (normalizedCountry != null) {
                urlBuilder.addQueryParameter("country", normalizedCountry)
            }
            if (normalizedYear != null) {
                urlBuilder.addQueryParameter("year", normalizedYear)
            }

            val body = executeGet(urlBuilder.build())
            val root = JSONObject(body)
            val total = root.optIntOrNull("total")
            val rawItems = root.optJSONArray("items") ?: JSONArray()

            val parsed = buildList {
                for (i in 0 until rawItems.length()) {
                    val obj = rawItems.optJSONObject(i) ?: continue
                    val id = (obj.optCleanString("subject_id") ?: obj.optCleanString("subjectId") ?: obj.optCleanString("id"))
                        ?.takeUnless { it == "0" } ?: continue
                    val subjectType = obj.optIntOrNull("subject_type") ?: obj.optIntOrNull("subjectType")
                    if (isExcludedSubjectType(subjectType)) continue
                    val title = obj.optCleanString("title") ?: continue
                    val dp = obj.optCleanString("detail_path")
                    cacheMetadata(id, title, dp)
                    val coverObj = obj.optJSONObject("cover")
                    val cover = coverObj?.optCleanString("url") ?: obj.optCleanString("cover")
                    val coverBlurHash = parseBlurHash(coverObj, obj, "cover_blur_hash")
                    val stillsObj = obj.optJSONObject("stills")
                    val stillsUrl = stillsObj?.optCleanString("url")
                    val stillsBlurHash = parseBlurHash(stillsObj, obj, "stills_blur_hash")
                    val stillsW = stillsObj?.optIntOrNull("width")?.takeIf { it > 0 }
                    val stillsH = stillsObj?.optIntOrNull("height")?.takeIf { it > 0 }
                    val durationMins = parseSummaryDurationMinutes(obj)
                    val itemKind = parseMediaKind(
                        subjectType = subjectType,
                        typeLabel = obj.optCleanString("type"),
                        genreRaw = obj.optCleanString("genre"),
                        durationMinutes = durationMins,
                        hasEpisodicHints = hasEpisodicPayloadHints(obj),
                        fallbackKind = kind
                    )
                    val releaseDateStr = obj.optCleanString("release_date")
                    val description = obj.optCleanString("description")
                    val imdbId = obj.optCleanString("imdbId") ?: obj.optCleanString("imdb_id")
                    add(
                        MovieTitleSummary(
                            id = id,
                            providerId = PROVIDER_ID,
                            kind = itemKind,
                            title = title,
                            releaseYear = parseYear(releaseDateStr, obj.optCleanString("year")),
                            rating = obj.optRating("rating", "imdb_rating"),
                            durationMinutes = durationMins,
                            posterUrl = cover,
                            backdropUrl = stillsUrl,
                            genres = parseGenres(obj.optCleanString("genre")),
                            summary = description,
                            language = obj.optCleanString("language"),
                            country = obj.optCleanString("country"),
                            detailPath = dp,
                            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                            isPlayableHint = true,
                            imdbId = imdbId,
                            releaseDate = releaseDateStr,
                            subjectType = subjectType ?: inferSubjectType(itemKind),
                            posterBlurHash = coverBlurHash,
                            backdropBlurHash = stillsBlurHash,
                            backdropWidth = stillsW,
                            backdropHeight = stillsH
                        )
                    )
                }
            }.distinctBy { it.id }

            val hasMore = parsed.isNotEmpty() &&
                parsed.size >= safePageSize &&
                (total == null || safePage * parsed.size < total)

            CataloguePage(
                items = parsed,
                page = safePage,
                pageSize = safePageSize,
                totalCount = total ?: parsed.size,
                hasMore = hasMore
            )
        }
    }

    private suspend fun getShortDramaCatalogue(
        page: Int,
        pageSize: Int,
        genre: String?,
        sort: CatalogueSort,
        country: String?,
        year: String?
    ): Result<CataloguePage> = getHomeFeed().map { feed ->
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 50)
        val cleanGenre = genre?.trim()?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanCountry = country?.trim()?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanYear = year?.trim()?.takeIf { YEAR_REGEX.matches(it) }

        val shortDramas = (feed.sections.flatMap { it.items } + feed.featuredBanners)
            .asSequence()
            .filter { it.kind == MediaKind.SHORT_DRAMA || it.subjectType == 7 }
            .distinctBy { it.id }
            .filter { item ->
                (cleanGenre == null || item.genres.any { g -> g.equals(cleanGenre, ignoreCase = true) }) &&
                    (cleanCountry == null || item.country.equals(cleanCountry, ignoreCase = true)) &&
                    (cleanYear == null || item.releaseYear?.toString() == cleanYear)
            }
            .toList()

        val sorted = when (sort) {
            CatalogueSort.POPULAR -> shortDramas
            CatalogueSort.TOP_RATED -> shortDramas.sortedByDescending { it.rating ?: 0.0 }
            CatalogueSort.NEWEST -> shortDramas.sortedByDescending { it.releaseDate ?: it.releaseYear?.toString().orEmpty() }
        }

        val fromIndex = (safePage - 1) * safePageSize
        val pageItems = if (fromIndex < sorted.size) {
            sorted.subList(fromIndex, minOf(fromIndex + safePageSize, sorted.size))
        } else {
            emptyList()
        }
        CataloguePage(
            items = pageItems,
            page = safePage,
            pageSize = safePageSize,
            totalCount = sorted.size,
            hasMore = fromIndex + pageItems.size < sorted.size
        )
    }

    override suspend fun getGenres(): Result<List<String>> {
        val current = cachedGenres
        if (current.isNotEmpty()) return Result.success(current)
        return Result.success(DEFAULT_GENRES)
    }

    override suspend fun search(
        query: String,
        kind: MediaKind?,
        page: Int,
        pageSize: Int
    ): Result<CataloguePage> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = query.trim()
            if (clean.isBlank()) {
                return@runCatching CataloguePage(emptyList(), page, pageSize, 0, false)
            }
            val safePage = page.coerceAtLeast(1)
            val safePageSize = pageSize.coerceIn(1, 50)
            val cursorKey = "${clean.lowercase(Locale.US)}|${kind?.wireValue ?: "all"}|$safePageSize"
            var upstreamPage = if (kind == null || safePage == 1) {
                safePage
            } else {
                searchUpstreamCursor[cursorKey] ?: safePage
            }
            val maxUpstreamScans = if (kind == null) 1 else 3
            val collected = mutableListOf<MovieTitleSummary>()
            val seenIds = mutableSetOf<String>()
            var upstreamHasMore = false
            var scans = 0

            do {
                val url = requireBaseHttpUrl().newBuilder()
                    .addPathSegment("search")
                    .addQueryParameter("q", clean)
                    .addQueryParameter("page", upstreamPage.toString())
                    .addQueryParameter("per_page", safePageSize.toString())
                    .build()

                val body = executeGet(url)
                val root = JSONObject(body)
                val rawResults = root.optJSONArray("results") ?: JSONArray()

                for (i in 0 until rawResults.length()) {
                    val obj = rawResults.optJSONObject(i) ?: continue
                    val id = (obj.optCleanString("subject_id") ?: obj.optCleanString("subjectId") ?: obj.optCleanString("id"))
                        ?.takeUnless { it == "0" } ?: continue
                    val subjectType = obj.optIntOrNull("subject_type") ?: obj.optIntOrNull("subjectType")
                    if (isExcludedSubjectType(subjectType)) continue
                    val title = obj.optCleanString("title") ?: continue
                    val dp = obj.optCleanString("detail_path")
                    cacheMetadata(id, title, dp)
                    val coverObj = obj.optJSONObject("cover")
                    val cover = coverObj?.optCleanString("url") ?: obj.optCleanString("cover")
                    val coverBlurHash = parseBlurHash(coverObj, obj, "cover_blur_hash")
                    val stillsObj = obj.optJSONObject("stills")
                    val stillsUrl = stillsObj?.optCleanString("url")
                    val stillsBlurHash = parseBlurHash(stillsObj, obj, "stills_blur_hash")
                    val stillsW = stillsObj?.optIntOrNull("width")?.takeIf { it > 0 }
                    val stillsH = stillsObj?.optIntOrNull("height")?.takeIf { it > 0 }
                    val durationMins = parseSummaryDurationMinutes(obj)
                    val genreStr = obj.optCleanString("genre")
                    val itemKind = parseMediaKind(
                        subjectType = subjectType,
                        typeLabel = obj.optCleanString("type"),
                        genreRaw = genreStr,
                        durationMinutes = durationMins,
                        hasEpisodicHints = hasEpisodicPayloadHints(obj)
                    )
                    if (kind != null && itemKind != kind) continue
                    if (!seenIds.add(id)) continue
                    val releaseDateStr = obj.optCleanString("release_date")
                    collected.add(
                        MovieTitleSummary(
                            id = id,
                            providerId = PROVIDER_ID,
                            kind = itemKind,
                            title = title,
                            releaseYear = parseYear(releaseDateStr),
                            rating = obj.optRating("imdb_rating", "rating"),
                            durationMinutes = durationMins,
                            posterUrl = cover,
                            backdropUrl = stillsUrl,
                            genres = parseGenres(genreStr),
                            language = obj.optCleanString("language"),
                            country = obj.optCleanString("country"),
                            detailPath = dp,
                            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                            isPlayableHint = true,
                            imdbId = obj.optCleanString("imdb_id"),
                            releaseDate = releaseDateStr,
                            subjectType = subjectType ?: inferSubjectType(itemKind),
                            posterBlurHash = coverBlurHash,
                            backdropBlurHash = stillsBlurHash,
                            backdropWidth = stillsW,
                            backdropHeight = stillsH
                        )
                    )
                }

                upstreamHasMore = rawResults.length() >= safePageSize
                upstreamPage += 1
                scans += 1
            } while (kind != null && collected.size < safePageSize && upstreamHasMore && scans < maxUpstreamScans)

            if (kind != null) {
                if (upstreamHasMore) {
                    searchUpstreamCursor[cursorKey] = upstreamPage
                } else {
                    searchUpstreamCursor.remove(cursorKey)
                }
            }

            CataloguePage(
                items = collected,
                page = safePage,
                pageSize = safePageSize,
                totalCount = collected.size,
                hasMore = upstreamHasMore,
                primaryCount = collected.size
            )
        }
    }

    override suspend fun getSuggestions(
        query: String,
        limit: Int
    ): Result<List<SearchSuggestion>> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = query.trim()
            if (clean.isBlank()) return@runCatching emptyList()

            val url = requireBaseHttpUrl().newBuilder()
                .addPathSegment("search")
                .addPathSegment("suggest")
                .addQueryParameter("q", clean)
                .build()

            val body = executeGet(url)
            val root = JSONObject(body)
            val raw = root.optJSONArray("suggestions") ?: JSONArray()

            buildList {
                for (i in 0 until raw.length()) {
                    val obj = raw.optJSONObject(i) ?: continue
                    val title = obj.optCleanString("title") ?: continue
                    val rawId = (obj.optCleanString("subject_id") ?: obj.optCleanString("subjectId") ?: obj.optCleanString("id"))
                        ?.takeUnless { it == "0" }
                        .orEmpty()
                    val slug = obj.optCleanString("slug")
                    if (rawId.isNotBlank() && slug != null) {
                        cacheMetadata(rawId, title, slug)
                    } else if (rawId.isNotBlank()) {
                        titleCache[rawId] = title
                    }
                    val subjectType = obj.optIntOrNull("subject_type") ?: obj.optIntOrNull("subjectType")
                    val typeLabel = obj.optCleanString("type")
                    val hasValidSubjectType = !isExcludedSubjectType(subjectType)
                    val navigableId = if (hasValidSubjectType) rawId else ""
                    val resolvedKind = if (
                        navigableId.isNotBlank() &&
                        (subjectType != null || typeLabel != null || !obj.optCleanString("genre").isNullOrBlank())
                    ) {
                        parseMediaKind(
                            subjectType = subjectType,
                            typeLabel = typeLabel,
                            genreRaw = obj.optCleanString("genre"),
                            durationMinutes = parseSummaryDurationMinutes(obj),
                            hasEpisodicHints = hasEpisodicPayloadHints(obj)
                        )
                    } else {
                        null
                    }
                    val releaseYear = parseYear(
                        obj.optCleanString("release_date"),
                        obj.optCleanString("year")
                    )
                    val posterUrl = obj.optCleanString("cover")
                        ?: obj.optCleanString("poster")
                    add(
                        SearchSuggestion(
                            id = navigableId,
                            providerId = if (navigableId.isNotBlank()) PROVIDER_ID else "",
                            title = title,
                            kind = resolvedKind,
                            releaseYear = releaseYear,
                            posterUrl = posterUrl
                        )
                    )
                }
            }.distinctBy { suggestion ->
                if (suggestion.hasNavigableId) {
                    "id:${suggestion.id}"
                } else {
                    "kw:${suggestion.title.lowercase(Locale.US)}"
                }
            }.take(limit)
        }
    }

    override suspend fun getDetails(titleId: String): Result<MediaDetails> = withContext(Dispatchers.IO) {
        runCatching {
            val url = requireBaseHttpUrl().newBuilder()
                .addPathSegment("detail")
                .addPathSegment(titleId)
                .addQueryParameter("fast", "1")
                .build()

            val body = executeGet(url)
            val root = JSONObject(body)
            val id = root.optCleanString("subject_id") ?: titleId
            val title = root.optCleanString("title") ?: titleCache[id] ?: "Title $id"
            val dp = root.optCleanString("detail_path")
            val trailerObj = root.optJSONObject("trailer")
            val trailerUrl = trailerObj?.optCleanString("url")
                ?: trailerObj?.optJSONObject("videoAddress")?.optCleanString("url")
                ?: root.optCleanString("trailer_url")
                ?: trailerCache[id]
            val trailerHeaders = parseHeadersObject(trailerObj?.optJSONObject("headers"))
                .ifEmpty { trailerHeadersCache[id].orEmpty() }
            cacheMetadata(id, title, dp, trailerUrl, trailerHeaders)

            val rawSubjectType = root.optIntOrNull("subject_type") ?: root.optIntOrNull("subjectType")
            val detailSeasons = parseSeasonsArray(root.optJSONArray("seasons"))
            val durationMins = parseSummaryDurationMinutes(root)
            val genreStr = root.optCleanString("genre")
            val kind = parseMediaKind(
                subjectType = rawSubjectType,
                typeLabel = root.optCleanString("type"),
                genreRaw = genreStr,
                durationMinutes = durationMins,
                hasEpisodicHints = detailSeasons.isNotEmpty() || hasEpisodicPayloadHints(root)
            )
            val coverObj = root.optJSONObject("cover")
            val cover = coverObj?.optCleanString("url") ?: root.optCleanString("cover")
            val coverBlurHash = parseBlurHash(coverObj, root, "cover_blur_hash")
            val stillsObj = root.optJSONObject("stills")
            val stillsUrl = stillsObj?.optCleanString("url")
            val stillsBlurHash = parseBlurHash(stillsObj, root, "stills_blur_hash")
            val stillsW = stillsObj?.optIntOrNull("width")?.takeIf { it > 0 }
            val stillsH = stillsObj?.optIntOrNull("height")?.takeIf { it > 0 }
            val description = root.optCleanString("description").orEmpty()

            val dubs = buildList {
                val arr = root.optJSONArray("dubs") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    val langName = d.optCleanString("lang_name")
                    val language = d.optCleanString("language")
                    val label = langName ?: language ?: continue
                    add(
                        AudioDubInfo(
                            language = language ?: label,
                            label = label,
                            referenceId = d.optCleanString("subject_id")
                        )
                    )
                }
            }

            var directorOrCreator: String? = null
            var directorPersonId: String? = null
            val cast = buildList {
                val starsArr = root.optJSONArray("stars") ?: JSONArray()
                for (i in 0 until starsArr.length()) {
                    val star = starsArr.optJSONObject(i) ?: continue
                    val name = star.optCleanString("name") ?: continue
                    val staffType = star.optIntOrNull("staff_type")
                    val staffId = star.optCleanString("staff_id")
                    if (staffType == 2 && directorOrCreator == null) {
                        directorOrCreator = name
                        directorPersonId = staffId
                    }
                    val role = star.optCleanString("character")
                        ?: if (staffType == 2) "Director" else null
                    add(
                        CastMember(
                            name = name,
                            role = role,
                            imageUrl = star.optCleanString("avatar_url"),
                            personId = staffId,
                            providerId = PROVIDER_ID
                        )
                    )
                }
            }

            val seasons = if (kind.isEpisodic) {
                detailSeasons.ifEmpty { getSeasons(id).getOrDefault(emptyList()) }
            } else {
                emptyList()
            }

            val relatedTitles = buildList {
                val relArr = root.optJSONArray("related") ?: JSONArray()
                for (i in 0 until relArr.length()) {
                    val relObj = relArr.optJSONObject(i) ?: continue
                    parseFlatItemSummary(relObj)?.let { add(it) }
                }
            }.distinctBy { it.id }

            val detailIntro = parseMarkerWindow(root, "intro")
            val detailRecap = parseMarkerWindow(root, "recap")
            if (detailIntro != null || detailRecap != null) {
                markerWindowCache[id] = detailIntro to detailRecap
            }

            val releaseDateStr = root.optCleanString("release_date")
            val summary = MovieTitleSummary(
                id = id,
                providerId = PROVIDER_ID,
                kind = kind,
                title = title,
                releaseYear = parseYear(releaseDateStr, root.optCleanString("year")),
                rating = root.optRating("imdb_rating", "rating"),
                durationMinutes = durationMins,
                posterUrl = cover,
                backdropUrl = stillsUrl,
                genres = parseGenres(genreStr),
                summary = description.takeIf { it.isNotBlank() },
                language = root.optCleanString("language"),
                country = root.optCleanString("country"),
                detailPath = dp,
                trailerUrl = trailerUrl,
                trailerHeaders = trailerHeaders,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                isPlayableHint = true,
                imdbId = root.optCleanString("imdbId") ?: root.optCleanString("imdb_id"),
                releaseDate = releaseDateStr,
                subjectType = rawSubjectType ?: inferSubjectType(kind),
                posterBlurHash = coverBlurHash,
                backdropBlurHash = stillsBlurHash,
                backdropWidth = stillsW,
                backdropHeight = stillsH
            )
            summary.imdbId?.takeIf { it.isNotBlank() }?.let { imdbIdCache[id] = it }

            MediaDetails(
                summary = summary,
                fullDescription = description,
                directorOrCreator = directorOrCreator,
                directorPersonId = directorPersonId,
                cast = cast,
                seasons = seasons,
                audioDubs = dubs,
                relatedTitles = relatedTitles
            )
        }
    }

    override suspend fun getSeasons(seriesId: String): Result<List<SeasonSummary>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = requireBaseHttpUrl().newBuilder()
                .addPathSegment("episodes")
                .addPathSegment(seriesId)
                .build()
            val body = executeGet(url)
            val root = JSONObject(body)
            parseSeasonsArray(root.optJSONArray("seasons"))
        }
    }

    override suspend fun getEpisodes(
        seriesId: String,
        seasonNumber: Int
    ): Result<List<EpisodeItem>> = withContext(Dispatchers.IO) {
        getSeasons(seriesId).map { seasons ->
            val target = seasons.firstOrNull { it.seasonNumber == seasonNumber }
            val epNumbers = when {
                target == null -> emptyList()
                target.availableEpisodes.isNotEmpty() -> target.availableEpisodes
                target.episodeCount > 0 -> (1..target.episodeCount).toList()
                else -> emptyList()
            }
            val cachedSizesForSeason = episodeSizesCache["$seriesId:$seasonNumber"].orEmpty()
            epNumbers.map { ep ->
                EpisodeItem(
                    id = "${seriesId}_s${seasonNumber}_e$ep",
                    seasonNumber = seasonNumber,
                    episodeNumber = ep,
                    title = "Episode $ep",
                    sizesMbByQuality = cachedSizesForSeason[ep].orEmpty()
                )
            }
        }
    }

    suspend fun getSeasonEpisodeSizes(
        seriesId: String,
        seasonNumber: Int,
        episodeNumbers: List<Int> = emptyList()
    ): Result<Map<Int, Map<Int, Double>>> = withContext(Dispatchers.IO) {
        runCatching {
            val cacheKey = "$seriesId:$seasonNumber"
            val seasonMap = episodeSizesCache.getOrPut(cacheKey) { ConcurrentHashMap() }
            if (episodeNumbers.isNotEmpty() && episodeNumbers.all { seasonMap[it]?.isNotEmpty() == true }) {
                return@runCatching seasonMap.toMap()
            }

            val builder = requireBaseHttpUrl().newBuilder()
                .addPathSegment("episodes")
                .addPathSegment(seriesId)
                .addPathSegment("sizes")
                .addQueryParameter("se", seasonNumber.toString())
            if (episodeNumbers.isNotEmpty()) {
                builder.addQueryParameter("eps", episodeNumbers.take(30).joinToString(","))
            }
            detailPathCache[seriesId]?.takeIf { it.isNotBlank() }?.let { dp ->
                builder.addQueryParameter("detail_path", dp)
            }

            try {
                val body = executeGet(builder.build())
                val root = JSONObject(body)
                val epsArr = root.optJSONArray("episodes") ?: JSONArray()
                for (i in 0 until epsArr.length()) {
                    val epObj = epsArr.optJSONObject(i) ?: continue
                    val epNum = epObj.optInt("episode", 0).takeIf { it > 0 } ?: continue
                    val parsedSizes = linkedMapOf<Int, Double>()
                    val sizesObj = epObj.optJSONObject("sizes_mb")
                    if (sizesObj != null) {
                        val keys = sizesObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val q = k.toIntOrNull()?.takeIf { it > 0 } ?: continue
                            val sizeVal = sizesObj.optDouble(k, 0.0)
                            if (sizeVal > 0.0) parsedSizes[q] = sizeVal
                        }
                    }
                    if (parsedSizes.isEmpty()) {
                        val qualitiesArr = epObj.optJSONArray("qualities") ?: JSONArray()
                        for (j in 0 until qualitiesArr.length()) {
                            val qObj = qualitiesArr.optJSONObject(j) ?: continue
                            val q = qObj.optInt("quality_value", 0).takeIf { it > 0 } ?: continue
                            val sizeVal = qObj.optDouble("size_mb", 0.0)
                            if (sizeVal > 0.0) parsedSizes[q] = sizeVal
                        }
                    }
                    if (parsedSizes.isNotEmpty()) {
                        seasonMap[epNum] = parsedSizes
                    }
                }
                seasonMap.toMap()
            } catch (apiErr: MovieBoxApiException) {
                safeLogWarn("episode sizes lookup failed id=$seriesId se=$seasonNumber status=${apiErr.httpCode} category=${apiErr.failureCategory}")
                if (apiErr.httpCode == 404) {
                    seasonMap.toMap()
                } else {
                    throw apiErr
                }
            }
        }
    }

    suspend fun getSeasonEpisodeMetadata(
        seriesId: String,
        seasonNumber: Int,
        imdbId: String? = null
    ): Map<Int, EpisodeMetadataEnrichment> = withContext(Dispatchers.IO) {
        val cacheKey = "$seriesId:$seasonNumber"
        episodeMetadataCache[cacheKey]?.let { return@withContext it }

        val resolvedImdb = imdbId?.takeIf { it.isNotBlank() } ?: imdbIdCache[seriesId]
        val result = runCatching {
            val builder = requireBaseHttpUrl().newBuilder()
                .addPathSegment("episodes")
                .addPathSegment(seriesId)
                .addPathSegment("metadata")
                .addQueryParameter("se", seasonNumber.toString())
            resolvedImdb?.let { builder.addQueryParameter("imdb_id", it) }

            val body = executeGet(builder.build())
            val root = JSONObject(body)
            val arr = root.optJSONArray("episodes") ?: JSONArray()
            val mapped = linkedMapOf<Int, EpisodeMetadataEnrichment>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val epNum = obj.optInt("episode", 0).takeIf { it > 0 } ?: continue
                mapped[epNum] = EpisodeMetadataEnrichment(
                    episodeNumber = epNum,
                    title = obj.optCleanString("title"),
                    overview = obj.optCleanString("overview"),
                    runtimeMinutes = obj.optInt("runtime_minutes", 0).takeIf { it > 0 },
                    airDate = obj.optCleanString("air_date"),
                    stillUrl = obj.optCleanString("still_url")
                )
            }
            mapped.toMap()
        }.getOrDefault(emptyMap())

        if (result.isNotEmpty()) {
            episodeMetadataCache[cacheKey] = result
        }
        result
    }

    suspend fun getPersonFilmography(
        staffId: String,
        personName: String,
        personImageUrl: String? = null
    ): Result<PersonFilmography> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = staffId.trim()
            require(cleanId.isNotBlank()) { "Staff ID is required." }
            val url = requireBaseHttpUrl().newBuilder()
                .addPathSegment("staff")
                .addPathSegment(cleanId)
                .addPathSegment("titles")
                .addQueryParameter("page", "1")
                .addQueryParameter("per_page", "24")
                .build()
            val body = executeGet(url)
            val root = JSONObject(body)
            val rawItems = root.optJSONArray("items") ?: JSONArray()
            val credits = buildList {
                for (i in 0 until rawItems.length()) {
                    val obj = rawItems.optJSONObject(i) ?: continue
                    parseFlatItemSummary(obj)?.let { add(it) }
                }
            }.distinctBy { it.id }

            PersonFilmography(
                personId = cleanId,
                providerId = PROVIDER_ID,
                name = personName.ifBlank { "Cast Member" },
                imageUrl = personImageUrl,
                credits = credits
            )
        }
    }

    private fun parseSeasonsArray(seasonsArr: JSONArray?): List<SeasonSummary> {
        if (seasonsArr == null) return emptyList()
        return buildList {
            for (i in 0 until seasonsArr.length()) {
                val s = seasonsArr.optJSONObject(i) ?: continue
                val seasonNumber = s.optInt("season", 0).takeIf { it > 0 } ?: continue
                val episodeCount = s.optInt("episode_count", 0).coerceAtLeast(0)
                val allEpArr = s.optJSONArray("all_ep")
                val availableEpisodes = buildList {
                    if (allEpArr != null) {
                        for (j in 0 until allEpArr.length()) {
                            val epNum = allEpArr.optInt(j, 0)
                            if (epNum > 0) add(epNum)
                        }
                    }
                }.distinct()
                val resArr = s.optJSONArray("resolutions")
                val availableResolutions = buildList {
                    if (resArr != null) {
                        for (j in 0 until resArr.length()) {
                            val resObj = resArr.optJSONObject(j)
                            val resVal = resObj?.optInt("resolution", 0)
                                ?: resArr.optInt(j, 0)
                            if (resVal > 0) add(resVal)
                        }
                    }
                }.distinct().sortedDescending()
                add(
                    SeasonSummary(
                        seasonNumber = seasonNumber,
                        title = "Season $seasonNumber",
                        episodeCount = if (episodeCount > 0) episodeCount else availableEpisodes.size,
                        availableEpisodes = availableEpisodes,
                        availableResolutions = availableResolutions
                    )
                )
            }
        }.sortedBy { it.seasonNumber }
    }

    private fun parseFlatItemSummary(obj: JSONObject): MovieTitleSummary? {
        val id = (obj.optCleanString("subject_id") ?: obj.optCleanString("subjectId") ?: obj.optCleanString("id"))
            ?.takeUnless { it == "0" } ?: return null
        val subjectType = obj.optIntOrNull("subject_type") ?: obj.optIntOrNull("subjectType")
        if (isExcludedSubjectType(subjectType)) return null
        val title = obj.optCleanString("title") ?: return null
        val dp = obj.optCleanString("detail_path")
        cacheMetadata(id, title, dp)
        val coverObj = obj.optJSONObject("cover")
        val cover = coverObj?.optCleanString("url") ?: obj.optCleanString("cover")
        val coverBlurHash = parseBlurHash(coverObj, obj, "cover_blur_hash")
        val stillsObj = obj.optJSONObject("stills")
        val stillsUrl = stillsObj?.optCleanString("url")
        val stillsBlurHash = parseBlurHash(stillsObj, obj, "stills_blur_hash")
        val stillsW = stillsObj?.optIntOrNull("width")?.takeIf { it > 0 }
        val stillsH = stillsObj?.optIntOrNull("height")?.takeIf { it > 0 }
        val durationMins = parseSummaryDurationMinutes(obj)
        val genreStr = obj.optCleanString("genre")
        val kind = parseMediaKind(
            subjectType = subjectType,
            typeLabel = obj.optCleanString("type"),
            genreRaw = genreStr,
            durationMinutes = durationMins,
            hasEpisodicHints = hasEpisodicPayloadHints(obj)
        )
        val releaseDateStr = obj.optCleanString("release_date") ?: obj.optCleanString("releaseDate")
        return MovieTitleSummary(
            id = id,
            providerId = PROVIDER_ID,
            kind = kind,
            title = title,
            releaseYear = parseYear(releaseDateStr, obj.optCleanString("year")),
            rating = obj.optRating("imdb_rating", "rating"),
            durationMinutes = durationMins,
            posterUrl = cover,
            backdropUrl = stillsUrl,
            genres = parseGenres(genreStr),
            language = obj.optCleanString("language"),
            country = obj.optCleanString("country"),
            detailPath = dp,
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            isPlayableHint = true,
            imdbId = obj.optCleanString("imdbId") ?: obj.optCleanString("imdb_id"),
            releaseDate = releaseDateStr,
            subjectType = subjectType ?: inferSubjectType(kind),
            posterBlurHash = coverBlurHash,
            backdropBlurHash = stillsBlurHash,
            backdropWidth = stillsW,
            backdropHeight = stillsH
        )
    }

    override suspend fun resolvePlaybackSources(
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Result<PlaybackResolution> = withContext(Dispatchers.IO) {
        val se = seasonNumber?.takeIf { it > 0 } ?: 0
        val ep = episodeNumber?.takeIf { it > 0 } ?: 0
        val cacheKey = "$titleId:$se:$ep"
        val nowMs = System.currentTimeMillis()
        playbackCache[cacheKey]?.let { (expiresAt, cached) ->
            if (expiresAt > nowMs) {
                safeLogInfo("playback resolve cache_hit=true id=$titleId se=$se ep=$ep count=${cached.sources.size}")
                return@withContext Result.success(cached)
            }
            playbackCache.remove(cacheKey)
        }

        val leader = CompletableDeferred<Result<PlaybackResolution>>()
        val existing = inflightPlayback.putIfAbsent(cacheKey, leader)
        if (existing != null) {
            return@withContext existing.await()
        }

        val outcome = try {
            val result = resolvePlaybackSourcesUncached(titleId, seasonNumber, episodeNumber)
            result.getOrNull()?.let { res ->
                if (res is PlaybackResolution.Available && res.sources.isNotEmpty()) {
                    playbackCache[cacheKey] = (System.currentTimeMillis() + 45_000L) to res
                }
            }
            result
        } finally {
            inflightPlayback.remove(cacheKey, leader)
        }
        leader.complete(outcome)
        outcome
    }

    private suspend fun resolvePlaybackSourcesUncached(
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Result<PlaybackResolution> = runCatching {
        val se = seasonNumber?.takeIf { it > 0 } ?: 0
        val ep = episodeNumber?.takeIf { it > 0 } ?: 0
        val cacheKey = "$titleId:$se:$ep"
        val skipNativeAt = skipNativeOnceKeys.remove(cacheKey)
        val skipNativeOnce = skipNativeAt != null && (System.currentTimeMillis() - skipNativeAt) <= 120_000L
        val resolver = nativeStreamResolver
        if (!skipNativeOnce && resolver != null) {
            val nativeResolution = kotlinx.coroutines.coroutineScope {
                val nativeSubtitlesDeferred = async {
                    getSubtitles(titleId, seasonNumber, episodeNumber).getOrDefault(emptyList())
                }
                val nativeOutcome = runCatching {
                    resolver.resolveStreams(titleId, se, ep)
                }.onFailure { err ->
                    safeLogInfo("native resolve failed id=$titleId se=$se ep=$ep err=${err.javaClass.simpleName}; falling back")
                }.getOrNull()

                if (nativeOutcome != null && nativeOutcome.sources.isNotEmpty()) {
                    val nativeSources = nativeOutcome.sources.sortedWith(
                        compareByDescending<PlaybackSource> { it.qualityHeight }
                            .thenBy { it.format == "DASH" || it.format == "HLS" }
                    )
                    lastNativeSuccessAtMs[cacheKey] = System.currentTimeMillis()
                    if (se > 0 && ep > 0) {
                        val epSizes = nativeSources
                            .filter { it.format != "DASH" && it.format != "HLS" && it.qualityHeight > 0 && (it.sizeMb ?: 0.0) > 0.0 }
                            .associate { it.qualityHeight to (it.sizeMb ?: 0.0) }
                        if (epSizes.isNotEmpty()) {
                            episodeSizesCache.getOrPut("$titleId:$se") { ConcurrentHashMap() }[ep] = epSizes
                        }
                    }
                    // Never block stream availability or video start on slow subtitle endpoints;
                    // take subtitles if already ready (or within 40ms), otherwise MoviePlayerViewModel
                    // loads them asynchronously via getSubtitles().
                    val subtitles = kotlinx.coroutines.withTimeoutOrNull(40L) {
                        nativeSubtitlesDeferred.await()
                    }.orEmpty()
                    val resolvedTitle = titleCache[titleId]
                        ?: nativeOutcome.resolvedTitle?.takeIf { it.isNotBlank() }
                        ?: "Video"
                    val heading = if (se > 0 && ep > 0) "Season $se · Episode $ep" else null
                    val cachedDetailMarkers = markerWindowCache[titleId]
                    safeLogInfo(
                        "playback resolve native_hit=true id=$titleId se=$se ep=$ep count=${nativeSources.size} " +
                            "hosts=${nativeSources.mapNotNull { it.url.toHttpUrlOrNull()?.host }.distinct().joinToString(",")}"
                    )
                    PlaybackResolution.Available(
                        title = resolvedTitle,
                        subtitleHeading = heading,
                        sources = nativeSources,
                        subtitles = subtitles,
                        providerName = displayName,
                        sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                        introWindow = cachedDetailMarkers?.first,
                        recapWindow = cachedDetailMarkers?.second
                    )
                } else {
                    // Preserve A6: cancel unused parallel captions so fallback /api/stream/{id} populates _stream_id_cache first.
                    nativeSubtitlesDeferred.cancel()
                    null
                }
            }
            if (nativeResolution != null) {
                return@runCatching nativeResolution
            }
        }

        val builder = requireBaseHttpUrl().newBuilder()
            .addPathSegment("api")
            .addPathSegment("stream")
            .addPathSegment(titleId)
            .addQueryParameter("se", se.toString())
            .addQueryParameter("ep", ep.toString())

        detailPathCache[titleId]?.takeIf { it.isNotBlank() }?.let { dp ->
            builder.addQueryParameter("detail_path", dp)
        }

        val (body, fallbackSubtitlesDeferred) = kotlinx.coroutines.coroutineScope {
            val streamDef = async { executeGet(builder.build()) }
            val subsDef = async {
                runCatching {
                    fetchSubtitlesInternal(
                        titleId = titleId,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        dubSubjectId = null
                    ).getOrDefault(emptyList())
                }.getOrDefault(emptyList())
            }
            val streamBody = streamDef.await()
            val readySubs = kotlinx.coroutines.withTimeoutOrNull(15L) { subsDef.await() }
            if (readySubs == null) {
                subsDef.cancel()
            }
            streamBody to (readySubs ?: emptyList())
        }
        val root = JSONObject(body)
        val streamsArray = root.optJSONArray("streams") ?: JSONArray()

        val sources = buildList {
            for (i in 0 until streamsArray.length()) {
                val obj = streamsArray.optJSONObject(i) ?: continue
                val streamUrl = obj.optCleanString("url") ?: continue
                val format = (obj.optCleanString("format") ?: inferFormatFromUrl(streamUrl))
                    .uppercase(Locale.US)
                val qualityLabel = obj.optCleanString("quality")
                    ?: obj.optCleanString("resolution_tag")
                    ?: "Stream"
                val qualityHeight = obj.optIntOrNull("quality_value")?.takeIf { it > 0 }
                    ?: parseQualityHeight(qualityLabel)

                val headersMap = linkedMapOf<String, String>()
                val headersObj = obj.optJSONObject("headers")
                if (headersObj != null) {
                    val keys = headersObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        headersObj.optCleanString(key)?.let { value ->
                            headersMap[key] = value
                        }
                    }
                }
                val topCookie = obj.optCleanString("cookie")
                if (topCookie != null && headersMap.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                    headersMap["Cookie"] = topCookie
                }

                add(
                    PlaybackSource(
                        id = "mb_${i}_${qualityHeight}_${format.lowercase(Locale.US)}",
                        url = streamUrl,
                        format = format,
                        qualityLabel = qualityLabel,
                        qualityHeight = qualityHeight,
                        sizeMb = obj.optDoubleOrNull("size_mb")?.takeIf { it > 0.0 },
                        codec = obj.optCleanString("codec"),
                        durationSeconds = obj.optLongOrNull("duration_sec")?.takeIf { it > 0L },
                        headers = headersMap,
                        isAuthorised = true,
                        providerName = obj.optCleanString("source") ?: displayName
                    )
                )
            }
        }.sortedWith(
            compareByDescending<PlaybackSource> { it.qualityHeight }
                .thenBy { it.format == "DASH" || it.format == "HLS" }
        )

        if (se > 0 && ep > 0) {
            val epSizes = sources
                .filter { it.format != "DASH" && it.format != "HLS" && it.qualityHeight > 0 && (it.sizeMb ?: 0.0) > 0.0 }
                .associate { it.qualityHeight to (it.sizeMb ?: 0.0) }
            if (epSizes.isNotEmpty()) {
                episodeSizesCache.getOrPut("$titleId:$se") { ConcurrentHashMap() }[ep] = epSizes
            }
        }

        val resolvedTitle = titleCache[titleId]
            ?: root.optCleanString("title")
            ?: "Video"
        val fallbackDubLabel = root.optCleanString("fallback_dub")
        val fallbackDubSubjectId = root.optCleanString("fallback_dub_subject_id")
        if (sources.isEmpty()) {
            PlaybackResolution.Unavailable(
                title = resolvedTitle,
                reason = "This title is not currently available to play.",
                providerName = displayName,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
        } else {
            val subtitles = if (fallbackDubSubjectId.isNullOrBlank()) {
                fallbackSubtitlesDeferred
            } else {
                kotlinx.coroutines.withTimeoutOrNull(40L) {
                    fetchSubtitlesInternal(
                        titleId = titleId,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        dubSubjectId = fallbackDubSubjectId
                    ).getOrDefault(emptyList())
                } ?: fallbackSubtitlesDeferred
            }
            val heading = if (se > 0 && ep > 0) "Season $se · Episode $ep" else null
            val cachedDetailMarkers = markerWindowCache[titleId]
            val introWindow = parseMarkerWindow(root, "intro") ?: cachedDetailMarkers?.first
            val recapWindow = parseMarkerWindow(root, "recap") ?: cachedDetailMarkers?.second
            PlaybackResolution.Available(
                title = resolvedTitle,
                subtitleHeading = heading,
                sources = sources,
                subtitles = subtitles,
                providerName = displayName,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                introWindow = introWindow,
                recapWindow = recapWindow,
                fallbackDubLabel = fallbackDubLabel,
                fallbackDubTitleId = fallbackDubSubjectId
            )
        }
    }

    override suspend fun getSubtitles(
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Result<List<SubtitleTrack>> =
        fetchSubtitlesInternal(
            titleId = titleId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            dubSubjectId = null
        )

    private suspend fun fetchSubtitlesInternal(
        titleId: String,
        seasonNumber: Int?,
        episodeNumber: Int?,
        dubSubjectId: String?
    ): Result<List<SubtitleTrack>> = withContext(Dispatchers.IO) {
        runCatching {
            val se = seasonNumber?.takeIf { it > 0 } ?: 0
            val ep = episodeNumber?.takeIf { it > 0 } ?: 0
            val urlBuilder = requireBaseHttpUrl().newBuilder()
                .addPathSegment("api")
                .addPathSegment("stream")
                .addPathSegment(titleId)
                .addPathSegment("captions")
                .addQueryParameter("se", se.toString())
                .addQueryParameter("ep", ep.toString())
            dubSubjectId?.takeIf { it.isNotBlank() && it != titleId }?.let { dubId ->
                urlBuilder.addQueryParameter("dub_subject_id", dubId)
            }
            val url = urlBuilder.build()

            val body = executeGet(url)
            val root = JSONObject(body)
            val captions = root.optJSONArray("captions") ?: JSONArray()

            buildList {
                for (i in 0 until captions.length()) {
                    val obj = captions.optJSONObject(i) ?: continue
                    val subUrl = obj.optCleanString("url") ?: continue
                    val language = obj.optCleanString("language") ?: "English"
                    val code = obj.optCleanString("code")
                        ?: language.take(2).lowercase(Locale.US)
                    val id = obj.optCleanString("id") ?: "mb_sub_$i"
                    val format = if (subUrl.contains(".vtt", ignoreCase = true)) "vtt" else "srt"
                    add(
                        SubtitleTrack(
                            id = id,
                            language = language,
                            languageCode = code,
                            label = language,
                            url = subUrl,
                            format = format
                        )
                    )
                }
            }
        }
    }

    private fun parseMarkerWindow(obj: JSONObject, prefix: String): PlaybackMarkerWindow? {
        val startMs = obj.optLongOrNull("${prefix}_start_ms")
            ?: obj.optLongOrNull("${prefix}StartMs")
        val endMs = obj.optLongOrNull("${prefix}_end_ms")
            ?: obj.optLongOrNull("${prefix}EndMs")
        if (startMs != null && endMs != null && startMs >= 0L && endMs > startMs) {
            return PlaybackMarkerWindow(startMs = startMs, endMs = endMs)
        }
        return null
    }

    private fun parseSubjectObject(
        obj: JSONObject,
        backdropOverride: String? = null,
        backdropBlurHashOverride: String? = null,
        backdropWidthOverride: Int? = null,
        backdropHeightOverride: Int? = null,
        trailerOverride: String? = null
    ): MovieTitleSummary? {
        val id = (obj.optCleanString("subjectId") ?: obj.optCleanString("subject_id") ?: obj.optCleanString("id"))
            ?.takeUnless { it == "0" } ?: return null
        val subjectType = obj.optIntOrNull("subjectType") ?: obj.optIntOrNull("subject_type")
        if (isExcludedSubjectType(subjectType)) return null
        val title = obj.optCleanString("title") ?: return null
        val dp = obj.optCleanString("detailPath") ?: obj.optCleanString("detail_path")

        val coverObj = obj.optJSONObject("cover")
        val coverUrl = coverObj?.optCleanString("url")
            ?: obj.optCleanString("cover")
            ?: obj.optJSONObject("image")?.optCleanString("url")
        val coverBlurHash = parseBlurHash(coverObj, obj, "cover_blur_hash")
            ?: obj.optCleanString("blurHash")
            ?: obj.optCleanString("blur_hash")
        val stillsObj = obj.optJSONObject("stills")
        val stillsUrl = stillsObj?.optCleanString("url")
        val stillsBlurHash = parseBlurHash(stillsObj, obj, "stills_blur_hash")
        val stillsW = stillsObj?.optIntOrNull("width")?.takeIf { it > 0 }
        val stillsH = stillsObj?.optIntOrNull("height")?.takeIf { it > 0 }
        val effectiveBackdropW = if (backdropOverride != null) backdropWidthOverride else stillsW
        val effectiveBackdropH = if (backdropOverride != null) backdropHeightOverride else stillsH
        val trailerObj = obj.optJSONObject("trailer")
        val trailerUrl = trailerOverride
            ?: trailerObj?.optCleanString("url")
            ?: trailerObj?.optJSONObject("videoAddress")?.optCleanString("url")
        val trailerHeaders = parseHeadersObject(trailerObj?.optJSONObject("headers"))
        cacheMetadata(id, title, dp, trailerUrl, trailerHeaders)
        val hasResource = if (obj.has("hasResource")) obj.optBoolean("hasResource", true) else true
        val releaseDateStr = obj.optCleanString("releaseDate") ?: obj.optCleanString("release_date")
        val durationMins = parseSummaryDurationMinutes(obj)
        val genreStr = obj.optCleanString("genre")

        val kind = parseMediaKind(
            subjectType = subjectType,
            typeLabel = obj.optCleanString("type"),
            genreRaw = genreStr,
            durationMinutes = durationMins,
            hasEpisodicHints = hasEpisodicPayloadHints(obj)
        )
        return MovieTitleSummary(
            id = id,
            providerId = PROVIDER_ID,
            kind = kind,
            title = title,
            releaseYear = parseYear(releaseDateStr, obj.optCleanString("year")),
            rating = obj.optRating("imdbRatingValue", "imdb_rating", "rating"),
            durationMinutes = durationMins,
            posterUrl = coverUrl,
            backdropUrl = backdropOverride ?: stillsUrl,
            genres = parseGenres(genreStr),
            summary = obj.optCleanString("description"),
            language = obj.optCleanString("language"),
            country = obj.optCleanString("countryName") ?: obj.optCleanString("country"),
            detailPath = dp,
            trailerUrl = trailerUrl,
            trailerHeaders = trailerHeaders,
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            isPlayableHint = hasResource,
            imdbId = obj.optCleanString("imdbId") ?: obj.optCleanString("imdb_id"),
            releaseDate = releaseDateStr,
            subjectType = subjectType ?: inferSubjectType(kind),
            posterBlurHash = coverBlurHash,
            backdropBlurHash = backdropBlurHashOverride ?: stillsBlurHash,
            backdropWidth = effectiveBackdropW,
            backdropHeight = effectiveBackdropH
        )
    }

    private fun parseHeadersObject(headersObj: JSONObject?): Map<String, String> {
        if (headersObj == null) return emptyMap()
        return buildMap {
            val keys = headersObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                headersObj.optCleanString(key)?.let { value ->
                    put(key, value)
                }
            }
        }
    }

    private fun cacheMetadata(
        subjectId: String,
        title: String?,
        detailPath: String?,
        trailerUrl: String? = null,
        trailerHeaders: Map<String, String> = emptyMap()
    ) {
        if (!title.isNullOrBlank()) {
            titleCache[subjectId] = title
        }
        if (!detailPath.isNullOrBlank()) {
            detailPathCache[subjectId] = detailPath
        }
        if (!trailerUrl.isNullOrBlank()) {
            trailerCache[subjectId] = trailerUrl
        }
        if (trailerHeaders.isNotEmpty()) {
            trailerHeadersCache[subjectId] = trailerHeaders
        }
    }

    /**
     * Resolves verified movie runtimes in minutes from the Laterbox backend batch endpoint.
     * Strictly applies to MediaKind.MOVIE items; omits series/short dramas and caps batch size at 20.
     */
    suspend fun fetchMovieRuntimesBatch(
        candidates: List<MovieTitleSummary>
    ): Result<Map<String, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            val filtered = candidates
                .asSequence()
                .filter { it.kind == MediaKind.MOVIE && it.id.isNotBlank() && it.title.isNotBlank() }
                .distinctBy { it.id }
                .take(20)
                .toList()
            if (filtered.isEmpty()) return@runCatching emptyMap()

            val itemsArray = JSONArray()
            filtered.forEach { item ->
                itemsArray.put(
                    JSONObject().apply {
                        put("subject_id", item.id)
                        put("title", item.title)
                        item.releaseYear?.let { put("release_year", it) }
                        item.imdbId?.takeIf { it.isNotBlank() }?.let { put("imdb_id", it) }
                        put("subject_type", item.subjectType ?: inferSubjectType(item.kind))
                    }
                )
            }

            val payload = JSONObject().apply { put("items", itemsArray) }.toString()
            val url = requireBaseHttpUrl().newBuilder()
                .addPathSegment("movies")
                .addPathSegment("metadata")
                .addPathSegment("runtimes")
                .build()

            val raw = executePostJson(url, payload)
            val root = JSONObject(raw)
            val runtimesObj = root.optJSONObject("runtimes") ?: return@runCatching emptyMap()
            buildMap {
                val keys = runtimesObj.keys()
                while (keys.hasNext()) {
                    val subjectId = keys.next()
                    val mins = runtimesObj.optInt(subjectId, 0)
                    if (subjectId.isNotBlank() && mins in 1..600) {
                        put(subjectId, mins)
                    }
                }
            }
        }
    }

    suspend fun fetchSegmentMarkers(
        titleId: String,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        durationMs: Long? = null,
        imdbId: String? = null
    ): com.laterbox.app.intelligence.model.TitleSegmentMarkers? = withContext(Dispatchers.IO) {
        val se = seasonNumber?.takeIf { it > 0 } ?: 0
        val ep = episodeNumber?.takeIf { it > 0 } ?: 0
        val durBucket = durationMs?.takeIf { it > 0L }?.let { (it / 5000L) * 5000L } ?: 0L
        val cacheKey = "$titleId:$se:$ep:$durBucket:${imdbId.orEmpty()}"
        val now = System.currentTimeMillis()
        segmentMarkersCache[cacheKey]?.let { (expiresAt, cached) ->
            if (expiresAt > now) return@withContext cached
        }

        runCatching {
            val builder = requireBaseHttpUrl().newBuilder()
                .addPathSegment("api")
                .addPathSegment("segments")
                .addPathSegment(titleId)
                .addQueryParameter("se", se.toString())
                .addQueryParameter("ep", ep.toString())
            durationMs?.takeIf { it > 0L }?.let { builder.addQueryParameter("duration_ms", it.toString()) }
            imdbId?.takeIf { it.isNotBlank() }?.let { builder.addQueryParameter("imdb_id", it) }

            val raw = executeGet(builder.build())
            val root = JSONObject(raw)
            val arr = root.optJSONArray("segments")
            val parsedMarkers = mutableListOf<com.laterbox.app.intelligence.model.SegmentMarker>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val segType = com.laterbox.app.intelligence.model.SegmentType.fromWire(obj.optString("segmentType"))
                        ?: continue
                    val startMs = obj.optLong("startMs", -1L).takeIf { it >= 0L }
                        ?: obj.optDouble("startSec", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 }?.let { (it * 1000.0).toLong() }
                        ?: obj.optDouble("start_sec", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 }?.let { (it * 1000.0).toLong() }
                        ?: -1L
                    val endMs = obj.optLong("endMs", -1L).takeIf { it >= 0L }
                        ?: obj.optDouble("endSec", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 }?.let { (it * 1000.0).toLong() }
                        ?: obj.optDouble("end_sec", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 }?.let { (it * 1000.0).toLong() }
                        ?: -1L
                    if (startMs < 0L || endMs <= startMs) continue
                    parsedMarkers.add(
                        com.laterbox.app.intelligence.model.SegmentMarker(
                            canonicalContentId = obj.optCleanString("canonicalContentId"),
                            imdbId = obj.optCleanString("imdbId"),
                            mediaType = obj.optCleanString("mediaType") ?: "tv",
                            seasonNumber = obj.optIntOrNull("seasonNumber"),
                            episodeNumber = obj.optIntOrNull("episodeNumber"),
                            segmentType = segType,
                            startMs = startMs,
                            endMs = endMs,
                            source = obj.optCleanString("source") ?: "introdb",
                            confidence = obj.optDouble("confidence", 0.75),
                            matchType = com.laterbox.app.intelligence.model.SegmentMatchClassification.fromWire(obj.optString("matchType")),
                            adjusted = obj.optBoolean("adjusted", false),
                            streamDurationMs = obj.optLong("streamDurationMs", 0L).takeIf { it > 0L },
                            updatedAt = obj.optCleanString("updatedAt"),
                            safeForAutoSeek = obj.optBoolean("safeForAutoSeek", false)
                        )
                    )
                }
            }

            val absentArr = root.optJSONArray("confirmedAbsent")
            val absentSet = mutableSetOf<com.laterbox.app.intelligence.model.SegmentType>()
            if (absentArr != null) {
                for (i in 0 until absentArr.length()) {
                    com.laterbox.app.intelligence.model.SegmentType.fromWire(absentArr.optString(i))?.let { absentSet.add(it) }
                }
            }

            val attrArr = root.optJSONArray("attribution")
            val attributions = mutableListOf<String>()
            if (attrArr != null) {
                for (i in 0 until attrArr.length()) {
                    attrArr.optString(i)?.takeIf { it.isNotBlank() }?.let { attributions.add(it) }
                }
            }

            val provAttrArr = root.optJSONArray("providerAttributions")
            val providerAttributions = mutableListOf<com.laterbox.app.intelligence.model.ProviderAttribution>()
            if (provAttrArr != null) {
                for (i in 0 until provAttrArr.length()) {
                    val pobj = provAttrArr.optJSONObject(i) ?: continue
                    val providerIdStr = pobj.optCleanString("provider") ?: continue
                    val text = pobj.optCleanString("attributionText") ?: continue
                    providerAttributions.add(
                        com.laterbox.app.intelligence.model.ProviderAttribution(
                            provider = providerIdStr,
                            providerName = pobj.optCleanString("providerName") ?: providerIdStr,
                            attributionText = text,
                            licenseId = pobj.optCleanString("licenseId") ?: "",
                            licenseUrl = pobj.optCleanString("licenseUrl"),
                            sourceUrl = pobj.optCleanString("sourceUrl")
                        )
                    )
                }
            }

            val result = com.laterbox.app.intelligence.model.TitleSegmentMarkers(
                subjectId = root.optString("subjectId", titleId),
                imdbId = root.optCleanString("imdbId"),
                mappingVerified = root.optBoolean("mappingVerified", false),
                markers = parsedMarkers,
                confirmedAbsent = absentSet,
                attribution = attributions,
                providerAttributions = providerAttributions
            )
            if (segmentMarkersCache.size >= 64) segmentMarkersCache.clear()
            if (parsedMarkers.isNotEmpty()) {
                segmentMarkersCache[cacheKey] = (now + 30L * 60L * 1000L) to result
            } else if (durationMs != null && durationMs > 0L) {
                // Short negative TTL prevents pinning temporary empty/unresolved segment responses for 30 minutes
                segmentMarkersCache[cacheKey] = (now + 45L * 1000L) to result
            }
            result
        }.getOrNull()
    }

    private suspend fun requireBaseHttpUrl(): HttpUrl {
        val raw = activeBaseUrl()
        if (raw.isBlank()) {
            throw IllegalStateException(
                "Catalogue service address is not configured."
            )
        }
        if (!MovieBoxEndpointConfig.isValidBaseUrl(raw, allowDebugCleartextLoopback = BuildConfig.DEBUG)) {
            throw IllegalStateException(
                "Invalid service address. HTTPS is required in release builds."
            )
        }
        return runCatching { raw.toHttpUrl() }.getOrElse { err ->
            throw IllegalStateException("Invalid service address '${raw.substringBefore("?")}': ${err.message}", err)
        }
    }

    private suspend fun executeGet(url: HttpUrl): String =
        executeJsonRequest(url = url, postJsonBody = null)

    private suspend fun executePostJson(url: HttpUrl, jsonBody: String): String =
        executeJsonRequest(url = url, postJsonBody = jsonBody)

    private suspend fun executeJsonRequest(
        url: HttpUrl,
        postJsonBody: String?
    ): String {
        val redactedPath = url.encodedPath
        val methodLabel = if (postJsonBody != null) "POST" else "GET"
        val maxTransientAttempts = 2
        var transientAttempt = 1
        var authRefreshAvailable = true
        var pendingRefreshedHeader: Pair<String, String>? = null
        var lastError: IOException? = null

        while (transientAttempt <= maxTransientAttempts) {
            val sentHeader = pendingRefreshedHeader?.also { pendingRefreshedHeader = null }
                ?: runCatching { resolveAuthHeader(false) }.getOrNull()

            val requestBuilder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
            if (postJsonBody != null) {
                val mediaType = "application/json; charset=utf-8".toMediaType()
                requestBuilder.post(postJsonBody.toRequestBody(mediaType))
            } else {
                requestBuilder.get()
            }

            if (sentHeader != null && sentHeader.second.isNotBlank()) {
                requestBuilder.header(sentHeader.first, sentHeader.second)
            }

            val startElapsedMs = com.laterbox.app.diagnostics.NetworkWaterfallLogger.nowWallMs()
            val startNs = System.nanoTime()
            try {
                var shouldRetryAuthRefresh = false
                var shouldRetryTransient = false

                okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val detail = runCatching {
                            val json = JSONObject(body)
                            json.optJSONObject("detail")?.optCleanString("message")
                                ?: json.optCleanString("detail")
                        }.getOrNull()
                        val authDiag = authDiagnosticProvider?.invoke()
                        val category = when (response.code) {
                            401, 403 -> if (sentHeader == null && authHeaderProvider != null) {
                                MovieBoxFailureCategory.LOCAL_AUTH_UNAVAILABLE
                            } else {
                                MovieBoxFailureCategory.BACKEND_AUTH_REJECTED
                            }
                            else -> MovieBoxApiException.inferCategory(response.code, detail, null)
                        }
                        val diagReason = when (category) {
                            MovieBoxFailureCategory.LOCAL_AUTH_UNAVAILABLE ->
                                "http_${response.code}:local_auth(${authDiag ?: "unavailable"})"
                            MovieBoxFailureCategory.BACKEND_AUTH_REJECTED ->
                                "http_${response.code}:header=${sentHeader?.first ?: "none"}"
                            else -> "http_${response.code}:${detail?.take(120) ?: "error"}"
                        }
                        safeLogWarn(
                            "$methodLabel $redactedPath -> HTTP ${response.code} category=$category " +
                                "auth=${sentHeader?.first ?: "none"} (${elapsedMs}ms)"
                        )

                        val isGuestRestricted403 = response.code == 403 &&
                            sentHeader?.first == com.laterbox.app.auth.LaterboxBackendAuthProvider.HEADER_GUEST_AUTH
                        if ((response.code == 401 || (response.code == 403 && !isGuestRestricted403)) &&
                            authRefreshAvailable
                        ) {
                            authRefreshAvailable = false
                            val refreshed = runCatching { resolveAuthHeader(true) }.getOrNull()
                            if (refreshed != null && refreshed != sentHeader) {
                                pendingRefreshedHeader = refreshed
                                shouldRetryAuthRefresh = true
                                return@use
                            }
                        }

                        val isRetryableStatus = response.code in setOf(500, 502, 503, 504)
                        if (isRetryableStatus && transientAttempt < maxTransientAttempts) {
                            shouldRetryTransient = true
                            return@use
                        }

                        val retryAfterSeconds = com.laterbox.app.network.RetryAfterParser.parseOkHttpResponse(
                            response = response,
                            maxDelaySeconds = com.laterbox.app.network.RetryAfterParser.MAX_INTERACTIVE_PLAYBACK_DELAY_SECONDS
                        )

                        com.laterbox.app.diagnostics.NetworkWaterfallLogger.recordCall(
                            callGroup = callGroupForPath(redactedPath),
                            startElapsedMs = startElapsedMs,
                            durationMs = elapsedMs,
                            cacheStatus = com.laterbox.app.diagnostics.NetworkWaterfallLogger.CacheStatus.FAILED,
                            payloadBytes = body.length,
                            blockingFirstPaint = isBlockingFirstPaintPath(redactedPath)
                        )

                        throw MovieBoxApiException(
                            httpCode = response.code,
                            message = buildHttpErrorMessage(
                                code = response.code,
                                detail = detail,
                                sentAppCheckToken = sentHeader != null,
                                retryAfterSeconds = retryAfterSeconds
                            ),
                            failureCategory = category,
                            diagnosticReason = diagReason,
                            retryAfterSeconds = retryAfterSeconds,
                        )
                    }

                    if (body.isBlank()) {
                        safeLogWarn("$methodLabel $redactedPath -> HTTP ${response.code} empty body (${elapsedMs}ms)")
                        throw MovieBoxApiException(
                            httpCode = response.code,
                            message = "The catalogue service returned an empty response.",
                            failureCategory = MovieBoxFailureCategory.PARSE_ERROR,
                            diagnosticReason = "empty_response_body",
                        )
                    }

                    val cacheSrc = if (response.cacheResponse != null && response.networkResponse == null) {
                        com.laterbox.app.diagnostics.NetworkWaterfallLogger.CacheStatus.HTTP_CACHE_HIT
                    } else {
                        com.laterbox.app.diagnostics.NetworkWaterfallLogger.CacheStatus.NETWORK
                    }
                    com.laterbox.app.diagnostics.NetworkWaterfallLogger.recordCall(
                        callGroup = callGroupForPath(redactedPath),
                        startElapsedMs = startElapsedMs,
                        durationMs = elapsedMs,
                        cacheStatus = cacheSrc,
                        payloadBytes = body.length,
                        blockingFirstPaint = isBlockingFirstPaintPath(redactedPath)
                    )
                    safeLogInfo("$methodLabel $redactedPath -> HTTP ${response.code} (${elapsedMs}ms)")
                    return body
                }

                if (shouldRetryAuthRefresh) {
                    continue
                }
                if (shouldRetryTransient) {
                    transientAttempt++
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
            } catch (e: MovieBoxApiException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val isSlowTimeout = e is SocketTimeoutException && elapsedMs >= 15_000L
                val isNonRetryableNetwork = e is UnknownHostException || e is SSLException || isSlowTimeout
                val category = MovieBoxApiException.inferCategory(null, null, e)
                safeLogWarn("$methodLabel $redactedPath -> $category (${e.javaClass.simpleName}, ${elapsedMs}ms)")
                if (!isNonRetryableNetwork && transientAttempt < maxTransientAttempts) {
                    transientAttempt++
                    if (retryDelayMs > 0L) delay(retryDelayMs)
                    continue
                }
                throw MovieBoxApiException(
                    httpCode = null,
                    message = buildNetworkErrorMessage(e),
                    failureCategory = category,
                    diagnosticReason = "${e.javaClass.simpleName}:${e.message}",
                    cause = e
                )
            }
        }

        throw lastError ?: MovieBoxApiException(
            httpCode = null,
            message = "Unable to reach the catalogue service. Please check your connection and retry."
        )
    }

    private fun buildHttpErrorMessage(
        code: Int,
        detail: String?,
        sentAppCheckToken: Boolean = false,
        retryAfterSeconds: Long? = null
    ): String {
        val safeDetail = sanitizeDetailForUser(detail)
        return when (code) {
            401, 403 -> buildString {
                append("Access could not be verified right now. ")
                if (sentAppCheckToken) {
                    append("Please check your connection or update the app and try again.")
                } else {
                    append("Verification is temporarily unavailable on this device.")
                }
                if (safeDetail != null) {
                    append(" ").append(safeDetail)
                }
            }
            404 -> safeDetail ?: "This title is not currently available."
            429 -> if (retryAfterSeconds != null) {
                "Too many requests right now. Please try again in ${retryAfterSeconds.coerceIn(1L, 60L)}s."
            } else {
                "Too many requests right now. Please try again in a moment."
            }
            500, 502, 503, 504 -> safeDetail ?: "Playback and catalogue are temporarily unavailable. Please try again shortly."
            else -> safeDetail ?: "Could not load catalogue data right now."
        }
    }

    private fun sanitizeDetailForUser(detail: String?): String? {
        val clean = detail?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val blockedTerms = listOf(
            "moviebox",
            "tvmaze",
            "tmdb",
            "aoneroom",
            "hakunaymatata",
            "inmoviebox",
            "edgenext",
            "wefeed",
            "subject-api",
            "user-api",
            "play-info",
            "resource-position",
            "x-user",
            "x-client",
            "x-tr-",
            "app check",
            "appcheck",
            "bootstrap",
            "token",
            "http ",
            "429",
            "403",
            "401",
            "428",
            "rate limit",
            "rate-limit",
            "throttle",
            "cooldown",
            "failover",
            "upstream",
            "cdn",
            "host",
            "endpoint",
            "stub",
            "quota",
            "diagnostic",
            "debug",
            "trace",
            "signature",
            "hmac",
            "md5"
        )
        if (blockedTerms.any { clean.contains(it, ignoreCase = true) }) {
            return null
        }
        return clean
    }

    private fun buildNetworkErrorMessage(error: IOException): String = when (error) {
        is SocketTimeoutException ->
            "Request timed out. Please try again in a moment."
        is UnknownHostException ->
            "Cannot reach Laterbox right now. Check your internet connection and try again."
        is SSLException ->
            "Secure connection to Laterbox could not be established."
        else ->
            "Connection problem while reaching Laterbox. Please try again."
    }

    private fun safeLogInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private fun safeLogWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    private fun callGroupForPath(path: String): String = when {
        path.startsWith("/detail/") -> "detail"
        path.startsWith("/episodes/") && path.endsWith("/sizes") -> "episode_sizes"
        path.startsWith("/episodes/") && path.endsWith("/metadata") -> "episode_metadata"
        path.startsWith("/episodes/") -> "episodes"
        path.startsWith("/api/stream/") && path.endsWith("/captions") -> "captions"
        path.startsWith("/api/stream/") -> "stream_fallback"
        path.startsWith("/api/segments/") -> "segments"
        path.startsWith("/home") -> "home"
        path.startsWith("/search/suggest") -> "search_suggest"
        path.startsWith("/search") -> "search"
        path.startsWith("/movies") || path.startsWith("/tv-series") -> "catalogue"
        else -> path.trimStart('/').substringBefore('/').ifBlank { "other" }
    }

    private fun isBlockingFirstPaintPath(path: String): Boolean =
        path.startsWith("/detail/") || path.startsWith("/home")

    private fun isExcludedSubjectType(subjectType: Int?): Boolean =
        subjectType != null && (subjectType <= 0 || subjectType in EXCLUDED_SUBJECT_TYPES)

    private fun hasEpisodicPayloadHints(obj: JSONObject): Boolean {
        val seasonsArr = obj.optJSONArray("seasons")
        if (seasonsArr != null && seasonsArr.length() > 0) return true
        val epCount = obj.optIntOrNull("total_episode")
            ?: obj.optIntOrNull("totalEpisode")
            ?: obj.optIntOrNull("episode_count")
            ?: obj.optIntOrNull("episodeCount")
        if (epCount != null && epCount > 1) return true
        return obj.optBoolean("has_seasons", false) || obj.optBoolean("hasSeasons", false)
    }

    private fun parseMediaKind(
        subjectType: Int?,
        typeLabel: String?,
        genreRaw: String? = null,
        durationMinutes: Int? = null,
        hasEpisodicHints: Boolean = false,
        fallbackKind: MediaKind? = null
    ): MediaKind {
        when (subjectType) {
            1 -> return MediaKind.MOVIE
            2 -> return MediaKind.TV_SERIES
            7 -> return MediaKind.SHORT_DRAMA
        }
        if (hasEpisodicHints) return MediaKind.TV_SERIES
        val lbl = typeLabel?.trim()?.lowercase(Locale.US).orEmpty()
        if (lbl.contains("short") || lbl.contains("mini")) return MediaKind.SHORT_DRAMA
        val isExplicitSeriesLabel = lbl.contains("series") || lbl.contains("tv") ||
            lbl.contains("show") || lbl.contains("episode") || lbl.contains("ova") || lbl.contains("ona")
        val isExplicitMovieLabel = lbl.contains("movie") || lbl.contains("film")
        if (isExplicitSeriesLabel && !isExplicitMovieLabel) return MediaKind.TV_SERIES
        if (isExplicitMovieLabel && !isExplicitSeriesLabel) return MediaKind.MOVIE

        val isAnimeLike = genreRaw?.contains("anime", ignoreCase = true) == true ||
            lbl.contains("anime") ||
            subjectType in setOf(3, 4, 8)
        if (isAnimeLike) {
            if (durationMinutes != null && durationMinutes >= 55) return MediaKind.MOVIE
            if (durationMinutes != null && durationMinutes in 1..45) return MediaKind.TV_SERIES
            if (fallbackKind != null) return fallbackKind
            if (subjectType == 4 || lbl.contains("anime")) return MediaKind.TV_SERIES
        }
        return fallbackKind ?: MediaKind.MOVIE
    }

    private fun inferSubjectType(kind: MediaKind): Int = when (kind) {
        MediaKind.MOVIE -> 1
        MediaKind.TV_SERIES -> 2
        MediaKind.SHORT_DRAMA -> 7
    }

    private fun parseYear(releaseDate: String?, yearStr: String? = null): Int? =
        yearStr?.trim()?.take(4)?.toIntOrNull()
            ?: releaseDate?.trim()?.take(4)?.toIntOrNull()

    private fun parseGenres(raw: String?): List<String> =
        raw?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?: emptyList()

    private fun parseBlurHash(
        container: JSONObject?,
        parent: JSONObject? = null,
        flatKey: String? = null
    ): String? = container?.optCleanString("blurHash")
        ?: container?.optCleanString("blur_hash")
        ?: flatKey?.let { parent?.optCleanString(it) }

    private fun parseSummaryDurationMinutes(obj: JSONObject): Int? {
        val explicitMins = obj.optIntOrNull("runtime_minutes")?.takeIf { it in 1..600 }
        if (explicitMins != null) return explicitMins
        val secFromExplicit = obj.optLongOrNull("duration_sec")
        if (secFromExplicit != null) {
            return parseDurationMinutes(secFromExplicit)
        }
        val rawDuration = obj.optCleanString("duration") ?: obj.optCleanString("runtime") ?: return null
        rawDuration.toLongOrNull()?.let { return parseDurationMinutes(it) }
        return parseFormattedDurationMinutes(rawDuration)
    }

    private fun parseFormattedDurationMinutes(raw: String): Int? {
        val normalized = raw.trim().lowercase(Locale.US)
        if (normalized.isEmpty()) return null
        val hourMatch = Regex("""(\d+)\s*h""").find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val minMatch = Regex("""(\d+)\s*m(?:in(?:s|utes?)?)?""").find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (hourMatch != null || minMatch != null) {
            val totalMins = (hourMatch ?: 0) * 60 + (minMatch ?: 0)
            return totalMins.takeIf { it in 1..600 }
        }
        return null
    }

    private fun parseDurationMinutes(durationSeconds: Long?): Int? {
        val sec = durationSeconds?.takeIf { it > 0L } ?: return null
        val mins = (sec / 60L).toInt()
        return if (mins > 0 && mins <= 600) mins else if (mins <= 0) 1 else null
    }

    private fun parseQualityHeight(label: String): Int {
        for (q in listOf(2160, 1440, 1080, 720, 480, 360, 240)) {
            if (label.contains(q.toString())) return q
        }
        return if (label.contains("adaptive", ignoreCase = true)) 999 else 480
    }

    private fun inferFormatFromUrl(url: String): String = when {
        url.contains(".mpd", ignoreCase = true) -> "DASH"
        url.contains(".m3u8", ignoreCase = true) -> "HLS"
        url.contains(".webm", ignoreCase = true) -> "WEBM"
        url.contains(".mkv", ignoreCase = true) -> "MKV"
        else -> "MP4"
    }

    private fun JSONObject.optCleanString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val raw = opt(key)?.toString()?.trim() ?: return null
        if (raw.isEmpty() || raw.equals("null", ignoreCase = true) || raw.equals("None", ignoreCase = true)) {
            return null
        }
        return raw
    }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        optCleanString(key)?.toIntOrNull()

    private fun JSONObject.optLongOrNull(key: String): Long? =
        optCleanString(key)?.toLongOrNull()

    private fun JSONObject.optDoubleOrNull(key: String): Double? =
        optCleanString(key)?.toDoubleOrNull()

    private fun JSONObject.optRating(vararg keys: String): Double? {
        for (k in keys) {
            val v = optDoubleOrNull(k)?.takeIf { it > 0.0 }
            if (v != null) return v
        }
        return null
    }

    companion object {
        private const val TAG = "MovieBoxProvider"
        const val PROVIDER_ID = "moviebox"
        private val EXCLUDED_SUBJECT_TYPES = setOf(0, 9)
        private val YEAR_REGEX = Regex("^\\d{4}$")

        val VERIFIED_GENRES = listOf(
            "Anime", "Action", "Action & Adventure", "Adventure", "Animation", "Biography", "Comedy",
            "Crime", "Documentary", "Drama", "Family", "History",
            "Horror", "Kids", "Music", "Musical", "Mystery", "Romance",
            "Sci-Fi", "Sci-Fi & Fantasy", "Sport", "Thriller", "War", "Western"
        )

        val VERIFIED_COUNTRIES = listOf(
            "United States", "India", "Korea", "United Kingdom", "Japan", "Nigeria"
        )

        val DEFAULT_GENRES = listOf("All") + VERIFIED_GENRES

        private val GENRE_MAP = VERIFIED_GENRES.associateBy { it.lowercase(Locale.US) } + mapOf(
            "fantasy" to "Sci-Fi & Fantasy"
        )
        private val COUNTRY_MAP = VERIFIED_COUNTRIES.associateBy { it.lowercase(Locale.US) } +
            mapOf("south korea" to "Korea")

        fun normalizeVerifiedGenre(raw: String?): String? {
            val clean = raw?.trim()?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) } ?: return null
            return GENRE_MAP[clean.lowercase(Locale.US)]
        }

        fun normalizeVerifiedCountry(raw: String?): String? {
            val clean = raw?.trim()?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) } ?: return null
            return COUNTRY_MAP[clean.lowercase(Locale.US)]
        }
    }
}
