package com.laterbox.app.intelligence

import com.laterbox.app.data.local.dao.IntelligenceDao
import com.laterbox.app.data.local.entity.CachedRecommendationEntity
import com.laterbox.app.data.local.entity.MediaContentProfileEntity
import com.laterbox.app.data.preferences.UserPreferencesRepository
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
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    suspend fun getCachedOverlayIfValid(
        candidatePool: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>,
        watchHistory: List<WatchHistoryItem>
    ): HybridHomeDiscoveryOverlay? = withContext(Dispatchers.IO) {
        if (candidatePool.isEmpty()) return@withContext null
        val scope = runCatching { userPreferencesRepository.userPreferencesFlow.first().accountScope }
            .getOrDefault("guest")
        val cached = intelligenceDao.getCachedRecommendation(cacheKey(scope)) ?: return@withContext null
        if (nowMs() - cached.generatedAtMs > CACHE_TTL_MS) return@withContext null
        val dto = runCatching {
            RecommendationV2ResponseDto.fromJson(JSONObject(cached.payloadJson))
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

        val result = eiClient.getRecommendations(
            candidates = candidatesPayload,
            watchHistoryKeys = watchHistoryKeys,
            watchlistKeys = watchlistKeys,
            hiddenKeys = hiddenMediaKeys.toList(),
            mutedKeys = emptyList(),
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
            intelligenceDao.upsertCachedRecommendation(
                CachedRecommendationEntity(
                    cacheKey = cacheKey(scope),
                    accountScope = scope,
                    surfaceKey = "movies_home",
                    profileVersion = dto.profileVersion,
                    payloadJson = dto.rawJson,
                    generatedAtMs = now
                )
            )
        }

        mapDtoToOverlay(dto, candidatePool, hiddenMediaKeys, watchHistory, fromCache = false)
    }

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

    private fun mapDtoToOverlay(
        dto: RecommendationV2ResponseDto,
        candidatePool: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>,
        watchHistory: List<WatchHistoryItem>,
        fromCache: Boolean
    ): HybridHomeDiscoveryOverlay? {
        val lookup = LinkedHashMap<String, MovieTitleSummary>(candidatePool.size * 3)
        for (item in candidatePool) {
            if (item.stableMediaKey in hiddenMediaKeys || item.compositeId in hiddenMediaKeys) continue
            lookup.putIfAbsent(item.stableMediaKey, item)
            lookup.putIfAbsent(item.compositeId, item)
            item.canonicalId?.takeIf { it.isNotBlank() }?.let { lookup.putIfAbsent(it, item) }
        }
        if (lookup.isEmpty()) return null

        val historyKindByKey = watchHistory.associate { it.stableMediaKey to it.kind }

        val pickedForYou = dto.pickedForYou.mapNotNull { rec ->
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

        val bywGroups = dto.becauseYouWatchedGroups.mapNotNull { g ->
            val items = g.items.mapNotNull { r -> lookup[r.mediaKey] }.distinctBy { it.compositeId }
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

        val recent = dto.recentlyAdded.mapNotNull { r -> lookup[r.mediaKey] }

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

        fun cacheKey(accountScope: String): String = "$accountScope:movies_home"
    }
}
