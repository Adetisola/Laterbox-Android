package com.laterbox.app.intelligence

import com.laterbox.app.data.local.dao.IntelligenceDao
import com.laterbox.app.data.local.entity.CachedRecommendationEntity
import com.laterbox.app.data.local.entity.MediaContentProfileEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.movies.data.local.dao.MoviesDao
import com.laterbox.app.movies.domain.model.BecauseYouWatchedGroup
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation
import com.laterbox.app.movies.domain.model.SurprisePickResult
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class HybridHomeDiscoveryOverlay(
    val pickedForYou: List<PersonalizedTitleRecommendation> = emptyList(),
    val becauseYouWatchedGroups: List<BecauseYouWatchedGroup> = emptyList(),
    val surprisePick: SurprisePickResult? = null,
    val recentlyAdded: List<MovieTitleSummary> = emptyList(),
    val usedCloudModel: Boolean = false,
    val usedDecision1: Boolean = false,
    val fromCache: Boolean = false
)

/**
 * Coordinates hybrid cloud + on-device Recommendations 2.0 and Media Content Understanding
 * caching so Movies & TV discovery starts instantly offline and smoothly upgrades via
 * `/ei/v2/recommendations` and `/ei/v2/media/analyze` when online.
 */
class HybridRecommendationCoordinator(
    private val intelligenceDao: IntelligenceDao,
    private val userUnderstandingRepository: UserUnderstandingRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val eiClient: LaterboxEiClient,
    private val isNetworkAvailable: () -> Boolean = { true },
    private val isEiEnabled: () -> Boolean = { true },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val moviesDao: MoviesDao? = null
) {

    suspend fun getCachedOverlayIfValid(
        candidatePool: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>,
        watchHistory: List<WatchHistoryItem>,
        watchlist: List<MovieTitleSummary> = emptyList(),
        sessionExposureCounts: Map<String, Int> = emptyMap()
    ): HybridHomeDiscoveryOverlay? = withContext(Dispatchers.IO) {
        if (candidatePool.isEmpty()) return@withContext null
        val scope = runCatching { userPreferencesRepository.userPreferencesFlow.first().accountScope }
            .getOrDefault("guest")
        val cached = intelligenceDao.getCachedRecommendation(cacheKey(scope)) ?: return@withContext null
        if (cached.accountScope != scope || cached.surfaceKey != SURFACE_MOVIES_HOME) {
            return@withContext null
        }
        if (nowMs() - cached.generatedAtMs > CACHE_TTL_MS) return@withContext null

        val root = runCatching { JSONObject(cached.payloadJson) }.getOrNull() ?: return@withContext null
        if (root.optInt(KEY_CACHE_SCHEMA_VERSION, -1) != CACHE_IDENTITY_SCHEMA_VERSION) {
            // Incomplete or legacy entry without structured identity envelope: treat cleanly as miss.
            return@withContext null
        }
        val storedIdentity = root.optString(KEY_CACHE_IDENTITY_HASH, "")
        if (storedIdentity.isBlank()) return@withContext null

        val cloudProfile = runCatching { intelligenceDao.getCloudUserProfile(scope) }.getOrNull()
        val storedCloudVersion = root.optInt(KEY_CACHE_CLOUD_PROFILE_VER, -1)
        val currentCloudVersion = cloudProfile?.profileVersion ?: 0
        if (storedCloudVersion != currentCloudVersion) {
            return@withContext null
        }
        if (cloudProfile != null && cloudProfile.profileVersion > cached.profileVersion) {
            return@withContext null
        }

        val mutedKeys = loadMutedSeriesKeys()
        val currentIdentity = computeCacheIdentityHash(
            accountScope = scope,
            surfaceKey = SURFACE_MOVIES_HOME,
            candidatePool = candidatePool,
            hiddenMediaKeys = hiddenMediaKeys,
            watchHistory = watchHistory,
            watchlist = watchlist,
            mutedKeys = mutedKeys,
            sessionExposureCounts = sessionExposureCounts,
            cloudProfileVersion = currentCloudVersion
        )
        if (storedIdentity != currentIdentity) return@withContext null

        val payloadObj = root.optJSONObject(KEY_CACHE_PAYLOAD) ?: return@withContext null
        val dto = runCatching {
            RecommendationV2ResponseDto.fromJson(payloadObj)
        }.getOrNull() ?: return@withContext null
        mapDtoToOverlay(dto, candidatePool, hiddenMediaKeys, watchHistory, fromCache = true)
    }

    suspend fun fetchHybridOverlay(
        candidatePool: List<MovieTitleSummary>,
        watchHistory: List<WatchHistoryItem>,
        watchlist: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>,
        sessionExposureCounts: Map<String, Int>
    ): HybridHomeDiscoveryOverlay? = withContext(Dispatchers.IO) {
        if (!isEiEnabled() || !isNetworkAvailable() || candidatePool.isEmpty()) {
            return@withContext null
        }
        val scope = runCatching { userPreferencesRepository.userPreferencesFlow.first().accountScope }
            .getOrDefault("guest")
        val seedProfile = runCatching { userUnderstandingRepository.buildSeedProfileSnapshot(scope) }
            .getOrNull()

        val candidatesPayload = candidatePool.take(120).map { it.toCatalogueInputJson() }
        val watchHistoryKeys = watchHistory.filter { !it.isTrailer && !it.isHiddenTitle }
            .map { it.stableMediaKey }
            .distinct()
            .take(120)
        val watchlistKeys = watchlist.map { it.stableMediaKey }.distinct().take(120)
        val mutedKeys = loadMutedSeriesKeys()

        val result = eiClient.getRecommendations(
            candidates = candidatesPayload,
            watchHistoryKeys = watchHistoryKeys,
            watchlistKeys = watchlistKeys,
            hiddenKeys = hiddenMediaKeys.toList(),
            mutedKeys = mutedKeys,
            sessionExposureCounts = sessionExposureCounts,
            surfaceKey = "movies_home",
            useCloudModels = true,
            seedProfile = seedProfile
        )
        val dto = result.getOrNull() ?: return@withContext null
        val now = nowMs()

        // Cache enriched content profiles and recommendation response in Room
        if (dto.enrichedProfiles.isNotEmpty()) {
            val entities = dto.enrichedProfiles.map { p ->
                MediaContentProfileEntity(
                    mediaKey = p.mediaKey,
                    metadataVersion = p.metadataVersion,
                    profileVersion = p.profileVersion,
                    modelVersion = p.modelVersion,
                    profileJson = p.rawJson,
                    updatedAtMs = now
                )
            }
            runCatching { intelligenceDao.upsertMediaContentProfiles(entities) }
        }
        runCatching {
            val cloudProfileVersion = runCatching {
                intelligenceDao.getCloudUserProfile(scope)?.profileVersion ?: 0
            }.getOrDefault(0)
            val identityHash = computeCacheIdentityHash(
                accountScope = scope,
                surfaceKey = SURFACE_MOVIES_HOME,
                candidatePool = candidatePool,
                hiddenMediaKeys = hiddenMediaKeys,
                watchHistory = watchHistory,
                watchlist = watchlist,
                mutedKeys = mutedKeys,
                sessionExposureCounts = sessionExposureCounts,
                cloudProfileVersion = cloudProfileVersion
            )
            val wrappedJson = JSONObject().apply {
                put(KEY_CACHE_SCHEMA_VERSION, CACHE_IDENTITY_SCHEMA_VERSION)
                put(KEY_CACHE_IDENTITY_HASH, identityHash)
                put(KEY_CACHE_CLOUD_PROFILE_VER, cloudProfileVersion)
                put(KEY_CACHE_PAYLOAD, JSONObject(dto.rawJson))
            }.toString()
            intelligenceDao.upsertCachedRecommendation(
                CachedRecommendationEntity(
                    cacheKey = cacheKey(scope),
                    accountScope = scope,
                    surfaceKey = SURFACE_MOVIES_HOME,
                    profileVersion = dto.profileVersion,
                    payloadJson = wrappedJson,
                    generatedAtMs = now
                )
            )
        }

        mapDtoToOverlay(dto, candidatePool, hiddenMediaKeys, watchHistory, fromCache = false)
    }

    private suspend fun loadMutedSeriesKeys(): List<String> = runCatching {
        moviesDao?.getAllSeriesPreferencesSnapshot()
            .orEmpty()
            .filter { it.remindersMuted }
            .map { it.mediaKey }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }.getOrDefault(emptyList())

    suspend fun enrichSingleMediaIfNeeded(
        summary: MovieTitleSummary,
        details: MediaDetails? = null
    ) = withContext(Dispatchers.IO) {
        if (!isEiEnabled() || !isNetworkAvailable()) return@withContext
        try {
            val existing = intelligenceDao.getMediaContentProfile(summary.stableMediaKey)
            val now = nowMs()
            val expectedMetaVer = computeLocalMetadataVersion(summary, details)
            if (existing != null &&
                existing.metadataVersion == expectedMetaVer &&
                (now - existing.updatedAtMs) < MEDIA_PROFILE_TTL_MS
            ) {
                return@withContext
            }
            val resp = eiClient.analyzeMedia(
                items = listOf(summary.toCatalogueInputJson(details)),
                forceRefresh = false,
                useCloudEnrichment = true
            ).getOrNull().orEmpty()
            if (resp.isNotEmpty()) {
                val entities = resp.map { p ->
                    MediaContentProfileEntity(
                        mediaKey = p.mediaKey,
                        metadataVersion = p.metadataVersion.ifBlank { expectedMetaVer },
                        profileVersion = p.profileVersion,
                        modelVersion = p.modelVersion,
                        profileJson = p.rawJson,
                        updatedAtMs = now
                    )
                }
                intelligenceDao.upsertMediaContentProfiles(entities)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Non-blocking background enrichment
        }
    }

    private suspend fun mapDtoToOverlay(
        dto: RecommendationV2ResponseDto,
        candidatePool: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>,
        watchHistory: List<WatchHistoryItem>,
        fromCache: Boolean
    ): HybridHomeDiscoveryOverlay? {
        val feedback = runCatching { intelligenceDao.getAllTitleFeedbackSnapshot() }.getOrDefault(emptyList())
        val dislikedKeys = buildSet {
            feedback.forEach { fb ->
                if (fb.reaction.equals("DISLIKE", ignoreCase = true)) {
                    add(fb.mediaKey)
                    add(fb.compositeId)
                    fb.canonicalId?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val likedAnchorKeys = buildSet {
            feedback.forEach { fb ->
                if (fb.reaction.equals("LIKE", ignoreCase = true)) {
                    add(fb.mediaKey)
                    fb.canonicalId?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val allExcluded = hiddenMediaKeys + dislikedKeys
        val validWatchedHistory = watchHistory.filter { !it.isTrailer && !it.isHiddenTitle }
        val watchedKeys = buildSet {
            validWatchedHistory.forEach { w ->
                add(w.stableMediaKey)
                add(w.compositeId)
                w.canonicalId?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        val validAnchorKeys = (watchedKeys + likedAnchorKeys) - allExcluded

        val lookup = LinkedHashMap<String, MovieTitleSummary>(candidatePool.size * 3)
        for (item in candidatePool) {
            if (item.stableMediaKey in allExcluded ||
                item.compositeId in allExcluded ||
                (!item.canonicalId.isNullOrBlank() && item.canonicalId in allExcluded)
            ) {
                continue
            }
            lookup.putIfAbsent(item.stableMediaKey, item)
            lookup.putIfAbsent(item.compositeId, item)
            item.canonicalId?.takeIf { it.isNotBlank() }?.let { lookup.putIfAbsent(it, item) }
        }
        if (lookup.isEmpty()) return null

        val historyKindByKey = validWatchedHistory.associate { it.stableMediaKey to it.kind }

        val rawPicked = dto.pickedForYou.mapNotNull { rec ->
            val summary = lookup[rec.mediaKey] ?: return@mapNotNull null
            val rationale = rec.internalReason.ifBlank {
                rec.matchedDimensions.firstOrNull()?.let { "Matches $it" } ?: "Recommended for you"
            }
            PersonalizedTitleRecommendation(
                item = summary,
                score = rec.score,
                rationale = rationale
            )
        }
        val unwatchedPicked = rawPicked.filterNot { rec ->
            rec.item.stableMediaKey in watchedKeys ||
                rec.item.compositeId in watchedKeys ||
                (!rec.item.canonicalId.isNullOrBlank() && rec.item.canonicalId in watchedKeys)
        }
        val filteredPicked = if (unwatchedPicked.size >= 4 || rawPicked.size == unwatchedPicked.size) {
            unwatchedPicked
        } else {
            rawPicked
        }
        // Guard against partial/corrupted cloud overlays that lost most items during validation
        val pickedForYou = if (dto.pickedForYou.size >= 3 && filteredPicked.size < 2) {
            emptyList()
        } else {
            filteredPicked
        }

        val bywGroups = dto.becauseYouWatchedGroups.mapNotNull { g ->
            val anchorKey = g.anchorMediaKey.trim()
            if (anchorKey.isNotBlank() && validAnchorKeys.isNotEmpty() && anchorKey !in validAnchorKeys) {
                return@mapNotNull null
            }
            val items = g.items
                .mapNotNull { r -> lookup[r.mediaKey] }
                .filterNot { item ->
                    item.stableMediaKey == anchorKey ||
                        item.compositeId == anchorKey ||
                        item.stableMediaKey in watchedKeys ||
                        item.compositeId in watchedKeys ||
                        item.stableMediaKey in allExcluded ||
                        item.compositeId in allExcluded
                }
                .distinctBy { it.compositeId }
            if (g.items.size >= 3 && items.size < 2) return@mapNotNull null
            if (items.isEmpty()) return@mapNotNull null
            val rationales = buildMap {
                for (r in g.items) {
                    val matched = lookup[r.mediaKey] ?: continue
                    if (r.internalReason.isNotBlank()) {
                        put(matched.compositeId, r.internalReason)
                    }
                }
            }
            BecauseYouWatchedGroup(
                anchorTitle = g.anchorTitle.ifBlank { "Recent Watch" },
                anchorKind = historyKindByKey[g.anchorMediaKey] ?: items.first().kind,
                items = items,
                rationale = "Matches narrative themes & tone",
                itemRationales = rationales
            )
        }

        val surprise = dto.surpriseMe?.let { s ->
            val summary = lookup[s.mediaKey] ?: return@let null
            SurprisePickResult(
                pick = summary,
                rationale = s.internalReason.ifBlank { "A fresh pick tailored to your taste" },
                signalTags = s.matchedDimensions.take(3)
            )
        }

        val recent = dto.recentlyAdded.mapNotNull { r -> lookup[r.mediaKey] }.let { mapped ->
            if (dto.recentlyAdded.size >= 3 && mapped.size < 2) emptyList() else mapped
        }

        if (pickedForYou.isEmpty() && bywGroups.isEmpty() && surprise == null && recent.isEmpty()) {
            return null
        }

        return HybridHomeDiscoveryOverlay(
            pickedForYou = pickedForYou,
            becauseYouWatchedGroups = bywGroups,
            surprisePick = surprise,
            recentlyAdded = recent,
            usedCloudModel = dto.usedCloudModel,
            usedDecision1 = dto.usedDecision1,
            fromCache = fromCache
        )
    }

    private suspend fun computeCacheIdentityHash(
        accountScope: String,
        surfaceKey: String,
        candidatePool: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>,
        watchHistory: List<WatchHistoryItem>,
        watchlist: List<MovieTitleSummary>,
        mutedKeys: List<String>,
        sessionExposureCounts: Map<String, Int>,
        cloudProfileVersion: Int
    ): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        fun feedStr(value: String) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update('|'.code.toByte())
        }

        feedStr("schema=$CACHE_IDENTITY_SCHEMA_VERSION")
        feedStr("scope=$accountScope")
        feedStr("surface=$surfaceKey")
        feedStr("cloudVer=$cloudProfileVersion")

        val facets = runCatching { intelligenceDao.getAllFacetsSnapshot() }.getOrDefault(emptyList())
        facets
            .filter {
                it.surfaceScope == com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.MOVIES.name ||
                    it.surfaceScope == com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.ALL.name
            }
            .sortedBy { it.facetKey }
            .forEach { f ->
                feedStr("f:${f.facetKey}:${f.facetType}:${f.surfaceScope}:${f.score}:${f.confidence}:${f.lastReinforcedAtMs}:${f.isSuppressedByUser}")
            }

        val feedback = runCatching { intelligenceDao.getAllTitleFeedbackSnapshot() }.getOrDefault(emptyList())
        feedback
            .sortedBy { it.mediaKey }
            .forEach { fb ->
                feedStr("fb:${fb.mediaKey}:${fb.reaction}:${fb.updatedAtMs}")
            }

        val cues = runCatching {
            intelligenceDao.getRecentMediaCueSignals(sinceMs = 0L, limit = 50)
        }.getOrDefault(emptyList())
        cues
            .filter { it.surfaceScope != com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.LIBRARY.name }
            .sortedBy { it.eventId }
            .forEach { cue ->
                feedStr("cue:${cue.eventId}:${cue.targetKey}:${cue.topicsCsv}:${cue.strength}:${cue.createdAtMs}")
            }

        val allRecentSignals = runCatching {
            intelligenceDao.getRecentSignalsSnapshot(limit = 60)
        }.getOrDefault(emptyList())
        allRecentSignals
            .filter { !it.isMediaCue && it.surfaceScope != com.laterbox.app.data.local.entity.IntelligenceSurfaceScope.LIBRARY.name }
            .sortedBy { it.eventId }
            .forEach { sig ->
                feedStr("sig:${sig.eventId}:${sig.signalType}:${sig.targetKey}:${sig.strength}:${sig.createdAtMs}")
            }

        watchHistory
            .filter { !it.isTrailer && !it.isHiddenTitle }
            .sortedBy { it.historyKey }
            .take(120)
            .forEach { wh ->
                feedStr("wh:${wh.historyKey}:${wh.stableMediaKey}:${wh.lastWatchedAt}:${wh.isCompleted}")
            }

        watchlist
            .map { it.stableMediaKey }
            .distinct()
            .sorted()
            .take(120)
            .forEach { wk ->
                feedStr("wl:$wk")
            }

        mutedKeys
            .distinct()
            .sorted()
            .forEach { mk ->
                feedStr("mute:$mk")
            }

        sessionExposureCounts.entries
            .sortedBy { it.key }
            .forEach { (k, count) ->
                feedStr("exp:$k:$count")
            }

        candidatePool
            .take(120)
            .sortedWith(compareBy<MovieTitleSummary> { it.stableMediaKey }.thenBy { it.compositeId })
            .forEach { item ->
                val genresNorm = item.genres.map { it.trim() }.sorted().joinToString(",")
                val descHash = item.summary?.trim()?.hashCode() ?: 0
                feedStr(
                    "cand:${item.compositeId}:${item.stableMediaKey}:${item.kind.wireValue}:" +
                        "${item.title}:${item.releaseDate.orEmpty()}:${item.addedAtMs ?: 0L}:" +
                        "${item.durationMinutes ?: 0}:${item.country.orEmpty()}:${item.language.orEmpty()}:$genresNorm:$descHash"
                )
            }

        hiddenMediaKeys.sorted().forEach { hk ->
            feedStr("hide:$hk")
        }

        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun computeLocalMetadataVersion(summary: MovieTitleSummary, details: MediaDetails?): String {
        val synopsis = details?.fullDescription?.takeIf { it.isNotBlank() } ?: summary.summary.orEmpty()
        val raw = "${summary.title.trim().lowercase()}|${summary.kind.wireValue}|${synopsis.trim()}|" +
            (details?.summary?.genres ?: summary.genres).sorted().joinToString(",")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val CACHE_TTL_MS = 4L * 60L * 60L * 1000L
        private const val MEDIA_PROFILE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        private const val SURFACE_MOVIES_HOME = "movies_home"
        private const val CACHE_IDENTITY_SCHEMA_VERSION = 4
        private const val KEY_CACHE_SCHEMA_VERSION = "_cacheSchemaVersion"
        private const val KEY_CACHE_IDENTITY_HASH = "_cacheIdentityHash"
        private const val KEY_CACHE_CLOUD_PROFILE_VER = "_cacheCloudProfileVersion"
        private const val KEY_CACHE_PAYLOAD = "_cachePayload"

        fun cacheKey(accountScope: String): String = "$accountScope:$SURFACE_MOVIES_HOME"
    }
}
