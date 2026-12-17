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
    val recommendedDiscoveries: List<MovieTitleSummary> = emptyList(),
    val popularInInterests: List<MovieTitleSummary> = emptyList(),
    val newEpisodes: List<MovieTitleSummary> = emptyList(),
    val eiHeroPicks: List<PersonalizedTitleRecommendation> = emptyList(),
    val v3Composition: HomepageCompositionV3Dto? = null,
    val refreshStatus: String = "",
    val usedCloudModel: Boolean = false,
    val usedDecision1: Boolean = false,
    val fromCache: Boolean = false
)

/**
 * Coordinates EI 3.0 Cloud-Native Homepage Composition (`/ei/v3/compose`),
 * stale-while-revalidate snapshot caching, `/ei/v3/feedback` outcome reporting,
 * and reliable offline / deterministic fallback.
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

    private suspend fun readPrefsOrFailClosed(): com.laterbox.app.data.preferences.UserPreferences? = try {
        userPreferencesRepository.userPreferencesFlow.first()
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }

    suspend fun getCachedOverlayIfValid(
        candidatePool: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>,
        watchHistory: List<WatchHistoryItem>,
        watchlist: List<MovieTitleSummary> = emptyList(),
        sessionExposureCounts: Map<String, Int> = emptyMap()
    ): HybridHomeDiscoveryOverlay? = withContext(Dispatchers.IO) {
        val prefs = readPrefsOrFailClosed() ?: return@withContext null
        if (!prefs.cloudPersonalizationConsent) return@withContext null
        val scope = prefs.accountScope

        // 1. Prefer EI 3.0 stale-while-revalidate persisted cloud composition snapshot
        val v3Cached = loadCachedV3Composition(scope)
        if (v3Cached != null) {
            val mapped = mapV3CompositionToOverlay(
                comp = v3Cached,
                candidatePool = candidatePool,
                hiddenMediaKeys = hiddenMediaKeys,
                watchHistory = watchHistory,
                fromCache = true
            )
            if (mapped != null) return@withContext mapped
        }

        // 2. Fallback to legacy EI 2.0 cache envelope if present
        if (candidatePool.isEmpty()) return@withContext null
        val cached = intelligenceDao.getCachedRecommendation(cacheKey(scope)) ?: return@withContext null
        if (cached.accountScope != scope || cached.surfaceKey != SURFACE_MOVIES_HOME) {
            return@withContext null
        }
        if (nowMs() - cached.generatedAtMs > CACHE_TTL_MS) return@withContext null

        val root = runCatching { JSONObject(cached.payloadJson) }.getOrNull() ?: return@withContext null
        if (root.optInt(KEY_CACHE_SCHEMA_VERSION, -1) != CACHE_IDENTITY_SCHEMA_VERSION) {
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

    private suspend fun resolveCompletedKeysForCoordinator(
        watchHistory: List<WatchHistoryItem>
    ): Set<String> {
        val daoKeys = moviesDao?.let { dao ->
            com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver
                .resolveEligibleCompletedTitleKeys(dao)
        }.orEmpty()
        val movieMemKeys = watchHistory
            .filter {
                !it.isTrailer &&
                    !it.isHiddenTitle &&
                    !it.kind.isEpisodic &&
                    (it.seasonNumber ?: 0) == 0 &&
                    (it.episodeNumber ?: 0) == 0 &&
                    com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver
                        .classifyHistoryItemState(it)?.isCompletedOrWatched == true
            }
            .flatMapTo(LinkedHashSet()) { w ->
                listOfNotNull(w.stableMediaKey, w.compositeId, w.canonicalId)
            }
        return daoKeys + movieMemKeys
    }

    suspend fun fetchHybridOverlay(
        candidatePool: List<MovieTitleSummary>,
        watchHistory: List<WatchHistoryItem>,
        watchlist: List<MovieTitleSummary>,
        hiddenMediaKeys: Set<String>,
        sessionExposureCounts: Map<String, Int>,
        recentSearchHints: List<String> = emptyList(),
        forceRefresh: Boolean = false
    ): HybridHomeDiscoveryOverlay? = withContext(Dispatchers.IO) {
        if (!isEiEnabled() || !isNetworkAvailable()) {
            return@withContext null
        }
        val prefs = readPrefsOrFailClosed() ?: return@withContext null
        if (!prefs.cloudPersonalizationConsent) {
            return@withContext null
        }
        val scope = prefs.accountScope

        val validHistory = watchHistory.filter { !it.isTrailer && !it.isHiddenTitle }
        val watchHistoryKeys = validHistory.map { it.stableMediaKey }.distinct().take(120)
        val eligibleCompletedSet = resolveCompletedKeysForCoordinator(validHistory)
        val completedKeys = eligibleCompletedSet
            .filter { ':' in it && !it.startsWith("canonical:") }
            .ifEmpty { eligibleCompletedSet.toList() }
            .distinct()
            .take(120)
        val watchlistKeys = watchlist.map { it.stableMediaKey }.distinct().take(120)
        val mutedKeys = loadMutedSeriesKeys()

        // 1. Primary EI 3.0 Cloud Composition (/ei/v3/compose)
        val v3Res = eiClient.composeHomepageV3(
            surfaceKey = SURFACE_MOVIES_HOME,
            refresh = forceRefresh,
            watchHistoryKeys = watchHistoryKeys,
            completedKeys = completedKeys,
            watchlistKeys = watchlistKeys,
            hiddenKeys = hiddenMediaKeys.toList(),
            mutedKeys = mutedKeys,
            recentSearchHints = recentSearchHints
        )
        val v3Err = v3Res.exceptionOrNull()
        if (v3Err == null) {
            val dto = v3Res.getOrThrow()
            val comp = dto.composition
            if (!comp.consentActive) {
                intelligenceDao.clearAllCachedRecommendations()
                return@withContext null
            }
            if (comp.rails.isNotEmpty() || comp.surpriseMe != null) {
                if (comp.personalized) {
                    runCatching {
                        intelligenceDao.upsertCachedRecommendation(
                            CachedRecommendationEntity(
                                cacheKey = v3CacheKey(scope),
                                accountScope = scope,
                                surfaceKey = SURFACE_MOVIES_HOME,
                                profileVersion = comp.profileVersion,
                                payloadJson = comp.toJson().toString(),
                                generatedAtMs = comp.generatedAtMs.takeIf { it > 0L } ?: nowMs()
                            )
                        )
                    }
                }
                val mapped = mapV3CompositionToOverlay(
                    comp = comp,
                    candidatePool = candidatePool,
                    hiddenMediaKeys = hiddenMediaKeys,
                    watchHistory = watchHistory,
                    fromCache = dto.servedFromCache
                )
                if (mapped != null) return@withContext mapped
            }
        } else if (v3Err is CancellationException) {
            throw v3Err
        }

        val isV3Missing = v3Err is EiClientHttpException && (v3Err.statusCode == 404 || v3Err.statusCode == 410)
        if (!isV3Missing) {
            // Preserve last cached v3 composition on transient failure if available
            loadCachedV3Composition(scope)?.let { staleComp ->
                mapV3CompositionToOverlay(
                    comp = staleComp,
                    candidatePool = candidatePool,
                    hiddenMediaKeys = hiddenMediaKeys,
                    watchHistory = watchHistory,
                    fromCache = true
                )?.let { return@withContext it }
            }
            return@withContext null
        }

        // 2. Fallback to legacy EI 2.0 (/ei/v2/recommendations) only if backend hasn't deployed v3
        if (candidatePool.isEmpty()) return@withContext null
        val seedProfile = runCatching { userUnderstandingRepository.buildSeedProfileSnapshot(scope) }.getOrNull()
        val candidatesPayload = candidatePool.take(120).map { it.toCatalogueInputJson() }

        val result = eiClient.getRecommendations(
            candidates = candidatesPayload,
            watchHistoryKeys = watchHistoryKeys,
            completedKeys = completedKeys,
            watchlistKeys = watchlistKeys,
            hiddenKeys = hiddenMediaKeys.toList(),
            mutedKeys = mutedKeys,
            sessionExposureCounts = sessionExposureCounts,
            surfaceKey = SURFACE_MOVIES_HOME,
            useCloudModels = true,
            seedProfile = seedProfile
        )
        val dto = result.getOrNull() ?: return@withContext null
        val now = nowMs()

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

    suspend fun pushFeedbackV3(events: List<FeedbackEventV3Dto>) = withContext(Dispatchers.IO) {
        if (events.isEmpty() || !isEiEnabled() || !isNetworkAvailable()) return@withContext
        val prefs = readPrefsOrFailClosed() ?: return@withContext
        if (!prefs.cloudPersonalizationConsent) return@withContext
        runCatching { eiClient.pushFeedbackV3(events) }
    }

    private suspend fun loadCachedV3Composition(scope: String): HomepageCompositionV3Dto? {
        val cached = intelligenceDao.getCachedRecommendation(v3CacheKey(scope)) ?: return null
        if (cached.accountScope != scope || cached.surfaceKey != SURFACE_MOVIES_HOME) return null
        val obj = runCatching { JSONObject(cached.payloadJson) }.getOrNull() ?: return null
        val dto = HomepageCompositionV3Dto.fromJson(obj) ?: return null
        if (!dto.consentActive) return null
        val maxWindow = dto.staleUntilMs.takeIf { it > 0L } ?: (cached.generatedAtMs + V3_MAX_STALE_FALLBACK_MS)
        if (nowMs() > maxWindow + V3_OFFLINE_GRACE_MS) return null
        return dto
    }

    private suspend fun mapV3CompositionToOverlay(
        comp: HomepageCompositionV3Dto,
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
        val allExcluded = hiddenMediaKeys + dislikedKeys
        val validHistory = watchHistory.filter { !it.isTrailer && !it.isHiddenTitle }
        val watchedKeys = buildSet {
            validHistory.forEach { w ->
                add(w.stableMediaKey)
                add(w.compositeId)
                w.canonicalId?.takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        val candidateByKey = LinkedHashMap<String, MovieTitleSummary>(candidatePool.size * 2)
        for (c in candidatePool) {
            candidateByKey.putIfAbsent(c.stableMediaKey, c)
            candidateByKey.putIfAbsent(c.compositeId, c)
            c.canonicalId?.takeIf { it.isNotBlank() }?.let { candidateByKey.putIfAbsent(it, c) }
        }

        // Batch-resolve any items missing from local candidatePool when they lack detailPath or metadata
        val allDtoItems = buildList {
            comp.rails.forEach { addAll(it.items) }
            addAll(comp.eiHeroPicks)
            comp.surpriseMe?.let(::add)
        }
        val keysNeedingResolve = allDtoItems
            .filter { item ->
                val inPool = candidateByKey.containsKey(item.mediaKey) ||
                    (item.canonicalId.isNotBlank() && candidateByKey.containsKey(item.canonicalId))
                !inPool && (item.detailPath.isBlank() || item.posterUrl.isBlank() || item.title.isBlank())
            }
            .map { it.mediaKey }
            .distinct()
            .take(60)
        val batchResolved = if (!fromCache && keysNeedingResolve.isNotEmpty() && isNetworkAvailable()) {
            runCatching { eiClient.resolveCatalogBatchV3(keysNeedingResolve).getOrNull() }.getOrNull().orEmpty()
        } else {
            emptyMap()
        }

        fun resolveItem(item: HomepageRailItemV3Dto): MovieTitleSummary? {
            val resolvedMeta = batchResolved[item.mediaKey]
            val availabilityDto = resolvedMeta ?: item
            if (!availabilityDto.available || availabilityDto.streamStatus.equals("UNAVAILABLE", ignoreCase = true)) {
                return null
            }
            val metaDto = if (resolvedMeta != null) {
                resolvedMeta.copy(
                    confidence = item.confidence,
                    recommendationId = item.recommendationId.ifBlank { resolvedMeta.recommendationId },
                    reason = item.reason.ifBlank { resolvedMeta.reason },
                    matchedThemes = item.matchedThemes.ifEmpty { resolvedMeta.matchedThemes },
                    matchedDimensions = item.matchedDimensions.ifEmpty { resolvedMeta.matchedDimensions },
                    backdropWidth = resolvedMeta.backdropWidth ?: item.backdropWidth,
                    backdropHeight = resolvedMeta.backdropHeight ?: item.backdropHeight,
                    posterWidth = resolvedMeta.posterWidth ?: item.posterWidth,
                    posterHeight = resolvedMeta.posterHeight ?: item.posterHeight
                )
            } else {
                item
            }
            val baseSummary = candidateByKey[metaDto.mediaKey]
                ?: metaDto.canonicalId.takeIf { it.isNotBlank() }?.let { candidateByKey[it] }
                ?: metaDto.toSummary()
            val summary = if (baseSummary.backdropWidth == null && metaDto.backdropWidth != null &&
                baseSummary.backdropHeight == null && metaDto.backdropHeight != null
            ) {
                baseSummary.copy(
                    backdropWidth = metaDto.backdropWidth,
                    backdropHeight = metaDto.backdropHeight
                )
            } else {
                baseSummary
            }
            if (summary.stableMediaKey in allExcluded ||
                summary.compositeId in allExcluded ||
                (!summary.canonicalId.isNullOrBlank() && summary.canonicalId in allExcluded)
            ) {
                return null
            }
            return summary
        }

        val eligibleCompleted = resolveCompletedKeysForCoordinator(watchHistory)
        val picked = mutableListOf<PersonalizedTitleRecommendation>()
        val bywGroups = mutableListOf<BecauseYouWatchedGroup>()
        val discoveries = mutableListOf<MovieTitleSummary>()
        val trending = mutableListOf<MovieTitleSummary>()
        val recentAdded = mutableListOf<MovieTitleSummary>()
        val newEpisodes = mutableListOf<MovieTitleSummary>()

        for (rail in comp.rails) {
            val resolvedPairs = rail.items.mapNotNull { it -> resolveItem(it)?.let { s -> it to s } }
            if (resolvedPairs.isEmpty()) continue
            val lowerStrategy = rail.strategy.lowercase()
            val isBywNamed = rail.title.trim().startsWith("because you watched", ignoreCase = true) ||
                rail.title.trim().startsWith("because you enjoyed", ignoreCase = true)
            if (lowerStrategy == "because_you_enjoyed" || lowerStrategy == "because_you_watched" || isBywNamed) {
                val anchorKey = rail.anchorMediaKey?.trim().orEmpty()
                val anchorValid = if (anchorKey.isNotBlank()) {
                    anchorKey in eligibleCompleted
                } else {
                    eligibleCompleted.isNotEmpty()
                }
                if (!anchorValid) continue
            }
            when (lowerStrategy) {
                "picked_for_you", "session_recommendations", "catalogue_popular" -> {
                    resolvedPairs.forEach { (dtoItem, summary) ->
                        picked.add(
                            PersonalizedTitleRecommendation(
                                item = summary,
                                score = dtoItem.confidence * 100.0,
                                rationale = dtoItem.reason.ifBlank { rail.reasoning.ifBlank { "Picked for you" } }
                            )
                        )
                    }
                }
                "because_you_enjoyed", "because_you_watched", "franchise_discovery" -> {
                    val anchorTitle = rail.title.removePrefix("Because You Enjoyed").trim().ifBlank { rail.title }
                    bywGroups.add(
                        BecauseYouWatchedGroup(
                            anchorTitle = anchorTitle,
                            anchorKind = resolvedPairs.first().second.kind,
                            items = resolvedPairs.map { it.second }.distinctBy { it.compositeId }.take(10),
                            rationale = rail.reasoning.ifBlank { "Matches your viewing tastes" }
                        )
                    )
                }
                "discover_something_new", "explore_different_genre" -> {
                    resolvedPairs.mapTo(discoveries) { it.second }
                }
                "catalogue_recent" -> {
                    resolvedPairs.mapTo(recentAdded) { it.second }
                }
                "new_episodes" -> {
                    resolvedPairs.mapTo(newEpisodes) { it.second }
                }
                else -> {
                    // trending_in_interests, similar_themes, hidden_gems, personalized_discovery, catalogue_top_rated
                    resolvedPairs.mapTo(trending) { it.second }
                }
            }
        }

        fun summaryMatches(s: MovieTitleSummary, keys: Set<String>): Boolean =
            s.stableMediaKey in keys ||
                s.compositeId in keys ||
                (!s.canonicalId.isNullOrBlank() && s.canonicalId in keys)

        val usedAcrossRails = mutableSetOf<String>()
        val usedTitlesAcrossRails = mutableSetOf<String>()
        fun normTitle(title: String): String = title.trim().lowercase().replace(Regex("\\s+"), " ")
        fun isAlreadyUsed(s: MovieTitleSummary): Boolean {
            if (summaryMatches(s, usedAcrossRails)) return true
            val nt = normTitle(s.title)
            return nt.isNotEmpty() && nt in usedTitlesAcrossRails
        }
        fun markUsed(s: MovieTitleSummary) {
            usedAcrossRails.add(s.stableMediaKey)
            usedAcrossRails.add(s.compositeId)
            s.canonicalId?.takeIf { it.isNotBlank() }?.let { usedAcrossRails.add(it) }
            val nt = normTitle(s.title)
            if (nt.isNotEmpty()) usedTitlesAcrossRails.add(nt)
        }

        fun backfillSummaries(
            existing: List<MovieTitleSummary>,
            minTarget: Int = 8,
            maxCap: Int = 10,
            allowWatched: Boolean = false
        ): List<MovieTitleSummary> {
            val out = existing.distinctBy { it.compositeId }.filterNot(::isAlreadyUsed).take(maxCap).toMutableList()
            out.forEach(::markUsed)
            if (out.size >= minTarget) return out
            for (cand in candidatePool) {
                if (out.size >= minTarget) break
                if (summaryMatches(cand, allExcluded) || isAlreadyUsed(cand)) continue
                if (!allowWatched && summaryMatches(cand, watchedKeys)) continue
                out.add(cand)
                markUsed(cand)
            }
            return out
        }

        val dedupPickedRaw = picked.distinctBy { it.item.compositeId }
        val basePicked = dedupPickedRaw.filterNot { rec ->
            summaryMatches(rec.item, watchedKeys)
        }.ifEmpty { dedupPickedRaw }.take(10).toMutableList()
        basePicked.forEach { markUsed(it.item) }
        if (basePicked.isNotEmpty() && basePicked.size < 8) {
            for (cand in candidatePool) {
                if (basePicked.size >= 8) break
                if (summaryMatches(cand, allExcluded) ||
                    summaryMatches(cand, watchedKeys) ||
                    summaryMatches(cand, usedAcrossRails)
                ) continue
                basePicked.add(
                    PersonalizedTitleRecommendation(
                        item = cand,
                        score = (cand.popularityScore ?: 50.0),
                        rationale = "Matches your viewing profile"
                    )
                )
                markUsed(cand)
            }
        }

        val paddedBywGroups = bywGroups.mapNotNull { grp ->
            val deduped = grp.items.filterNot(::isAlreadyUsed)
            val backfilled = backfillSummaries(deduped, minTarget = 8, maxCap = 10, allowWatched = false)
            if (backfilled.isEmpty()) null else grp.copy(items = backfilled)
        }

        val paddedDiscoveries = if (discoveries.isEmpty()) emptyList() else {
            backfillSummaries(
                discoveries.filterNot(::isAlreadyUsed),
                minTarget = 8,
                maxCap = 10
            )
        }
        val paddedTrending = if (trending.isEmpty()) emptyList() else {
            backfillSummaries(
                trending.filterNot(::isAlreadyUsed),
                minTarget = 8,
                maxCap = 10
            )
        }

        val heroPicks = comp.eiHeroPicks
            .mapNotNull { dtoItem ->
                val summary = resolveItem(dtoItem) ?: return@mapNotNull null
                if (summaryMatches(summary, watchedKeys) || isAlreadyUsed(summary)) {
                    return@mapNotNull null
                }
                markUsed(summary)
                PersonalizedTitleRecommendation(
                    item = summary,
                    score = dtoItem.confidence * 100.0,
                    rationale = dtoItem.reason.ifBlank { "Picked for you" }
                )
            }
            .distinctBy { it.item.compositeId }
            .take(2)

        val surprise = comp.surpriseMe?.let { s ->
            resolveItem(s)?.takeUnless(::isAlreadyUsed)?.let { summary ->
                markUsed(summary)
                SurprisePickResult(
                    pick = summary,
                    rationale = s.reason.ifBlank { "Picked fresh for you" },
                    signalTags = s.matchedThemes.take(3)
                )
            }
        }

        val dedupedRecentAdded = recentAdded
            .distinctBy { it.compositeId }
            .filterNot(::isAlreadyUsed)
            .take(10)
            .also { it.forEach(::markUsed) }
        val dedupedNewEpisodes = newEpisodes
            .distinctBy { it.compositeId }
            .filterNot(::isAlreadyUsed)
            .take(10)
            .also { it.forEach(::markUsed) }

        if (basePicked.isEmpty() && paddedBywGroups.isEmpty() && paddedDiscoveries.isEmpty() &&
            paddedTrending.isEmpty() && dedupedNewEpisodes.isEmpty() && dedupedRecentAdded.isEmpty() && surprise == null
        ) {
            return null
        }

        return HybridHomeDiscoveryOverlay(
            pickedForYou = basePicked,
            becauseYouWatchedGroups = paddedBywGroups,
            surprisePick = surprise,
            recentlyAdded = dedupedRecentAdded,
            recommendedDiscoveries = paddedDiscoveries,
            popularInInterests = paddedTrending,
            newEpisodes = dedupedNewEpisodes,
            eiHeroPicks = heroPicks,
            v3Composition = comp,
            refreshStatus = comp.refreshStatus,
            usedCloudModel = comp.usedCloudModel,
            usedDecision1 = comp.usedDecision1,
            fromCache = fromCache
        )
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
        val prefs = readPrefsOrFailClosed() ?: return@withContext
        if (!prefs.cloudPersonalizationConsent) return@withContext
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
        val eligibleCompletedAnchorKeys = resolveCompletedKeysForCoordinator(validWatchedHistory) - allExcluded
        val validAnchorKeys = if (validWatchedHistory.isNotEmpty()) {
            eligibleCompletedAnchorKeys
        } else {
            (eligibleCompletedAnchorKeys + likedAnchorKeys) - allExcluded
        }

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
            if (validWatchedHistory.isNotEmpty() || validAnchorKeys.isNotEmpty()) {
                if (anchorKey.isNotBlank() && anchorKey !in validAnchorKeys) {
                    return@mapNotNull null
                }
                if (anchorKey.isBlank() && validAnchorKeys.isEmpty()) {
                    return@mapNotNull null
                }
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
        private const val V3_MAX_STALE_FALLBACK_MS = 24L * 60L * 60L * 1000L
        private const val V3_OFFLINE_GRACE_MS = 12L * 60L * 60L * 1000L
        private const val MEDIA_PROFILE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        private const val SURFACE_MOVIES_HOME = "movies_home"
        private const val CACHE_IDENTITY_SCHEMA_VERSION = 4
        private const val KEY_CACHE_SCHEMA_VERSION = "_cacheSchemaVersion"
        private const val KEY_CACHE_IDENTITY_HASH = "_cacheIdentityHash"
        private const val KEY_CACHE_CLOUD_PROFILE_VER = "_cacheCloudProfileVersion"
        private const val KEY_CACHE_PAYLOAD = "_cachePayload"

        fun cacheKey(accountScope: String): String = "$accountScope:$SURFACE_MOVIES_HOME"
        fun v3CacheKey(accountScope: String): String = "v3_home:$accountScope"
    }
}
