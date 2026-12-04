package com.laterbox.app.intelligence

import androidx.room.withTransaction
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.CollectionEntity
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.data.local.entity.SuggestionDismissalEntity
import com.laterbox.app.data.local.entity.SyncCheckpointEntity
import com.laterbox.app.data.local.entity.SyncTombstoneEntity
import com.laterbox.app.data.local.entity.TitleFeedbackEntity
import com.laterbox.app.data.preferences.ThemeMode
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.MetadataStatus
import com.laterbox.app.movies.data.local.entity.HiddenTitleEntity
import com.laterbox.app.movies.data.local.entity.MovieRecentlyViewedEntity
import com.laterbox.app.movies.data.local.entity.MovieSeriesPreferencesEntity
import com.laterbox.app.movies.data.local.entity.MovieViewingReminderEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchHistoryEntity
import com.laterbox.app.movies.data.local.entity.MovieWatchlistEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Coordinates hybrid on-device + cloud Experience Intelligence 2.0 synchronization:
 * - Batches queued PENDING behavioral signals to `/ei/v2/signals/batch` and reconciles cloud profiles.
 * - Synchronizes library, collections, Movies & TV watchlist/history/feedback, and safe preferences
 *   when signed in via `/ei/v2/sync/push` and `/ei/v2/sync/pull`.
 * - Safely preserves local data and retry queue when offline or temporarily unreachable.
 */
class EiSyncCoordinator(
    private val database: LaterboxDatabase,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val userUnderstandingRepository: UserUnderstandingRepository,
    private val eiClient: LaterboxEiClient,
    private val isNetworkAvailable: () -> Boolean = { true },
    private val isEiEnabled: () -> Boolean = { true },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val maxPullPages: Int = MAX_PULL_PAGES,
    private val maxSignalBatchesPerSync: Int = MAX_SIGNAL_BATCHES_PER_SYNC,
    private val onRefreshRecommended: ((scope: String) -> Unit)? = null
) {
    private val syncMutex = Mutex()

    suspend fun runBackgroundSync(): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isEiEnabled()) return@withContext Result.success(Unit)
        if (!isNetworkAvailable()) return@withContext Result.success(Unit)
        syncMutex.withLock {
            try {
                val signalResult = syncPendingSignalsInternal()
                val prefs = userPreferencesRepository.userPreferencesFlow.first()
                if (prefs.isSignedIn) {
                    val libResult = if (classifySyncFailure(signalResult.exceptionOrNull()) == SyncFailureKind.AUTH_REQUIRED) {
                        Result.success(Unit)
                    } else {
                        syncSignedInAccountInternal()
                    }
                    return@withLock when {
                        libResult.isFailure -> libResult
                        signalResult.isFailure -> Result.failure(signalResult.exceptionOrNull()!!)
                        else -> Result.success(Unit)
                    }
                } else {
                    if (signalResult.isFailure) {
                        return@withLock Result.failure(signalResult.exceptionOrNull()!!)
                    }
                    // For guest sessions with no pending signals that haven't fetched a cloud profile yet
                    if (prefs.cloudPersonalizationConsent &&
                        signalResult.getOrDefault(0) == 0 &&
                        database.intelligenceDao().getCloudUserProfile(prefs.accountScope) == null &&
                        database.intelligenceDao().countSignals() > 0
                    ) {
                        val seed = userUnderstandingRepository.buildSeedProfileSnapshot(prefs.accountScope)
                        eiClient.refreshUnderstanding(forceCloudSynthesis = false, seedProfile = seed)
                            .onSuccess { profile ->
                                if (profile != null) {
                                    userUnderstandingRepository.reconcileCloudProfile(prefs.accountScope, profile, nowMs())
                                }
                            }
                    }
                }
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
    }

    suspend fun syncPendingSignalsNow(): Result<Int> = withContext(Dispatchers.IO) {
        if (!isEiEnabled()) return@withContext Result.success(0)
        if (!isNetworkAvailable()) return@withContext Result.success(0)
        syncMutex.withLock {
            syncPendingSignalsInternal()
        }
    }

    suspend fun syncSignedInAccountNow(): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isEiEnabled()) return@withContext Result.success(Unit)
        if (!isNetworkAvailable()) return@withContext Result.success(Unit)
        syncMutex.withLock {
            val signalResult = syncPendingSignalsInternal()
            val libResult = if (classifySyncFailure(signalResult.exceptionOrNull()) == SyncFailureKind.AUTH_REQUIRED) {
                Result.success(Unit)
            } else {
                syncSignedInAccountInternal()
            }
            when {
                libResult.isFailure -> libResult
                signalResult.isFailure -> Result.failure(signalResult.exceptionOrNull()!!)
                else -> Result.success(Unit)
            }
        }
    }

    /**
     * Updates Cloud Personalization consent locally (persisted immediately), cancels pending cloud uploads
     * and invalidates cached snapshots on withdrawal, and synchronizes with `/ei/v3/consent` when online.
     */
    suspend fun setCloudPersonalizationConsent(
        enabled: Boolean,
        source: String = "android_settings"
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            userPreferencesRepository.setCloudPersonalizationConsent(enabled = enabled, explicitlySet = true)
            val scope = userPreferencesRepository.userPreferencesFlow.first().accountScope
            if (!enabled) {
                val iDao = database.intelligenceDao()
                iDao.cancelPendingCloudSignals("consent_withdrawn")
                iDao.deleteCachedRecommendationsForScope(scope)
                iDao.clearAllCachedRecommendations()
                iDao.deleteHomepageCompositionSnapshot(scope)
                iDao.clearAllHomepageCompositionSnapshots()
                iDao.deleteCloudUserProfile(scope)
            }
            if (!isNetworkAvailable()) {
                return@withLock Result.success(enabled)
            }
            eiClient.setConsentV3(
                enabled = enabled,
                consentSource = source,
                invalidateSnapshot = !enabled
            )
        }
    }

    /**
     * Requests complete server-side deletion via `DELETE /ei/v3/account/data` (and legacy v2 cleanup)
     * and wipes local EI intelligence caches/signals/checkpoints.
     */
    suspend fun deleteCloudPersonalizationData(): Result<Boolean> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val remoteResult = eiClient.deleteAccountData()
            if (remoteResult.isFailure) {
                return@withLock remoteResult
            }
            database.withTransaction {
                val iDao = database.intelligenceDao()
                iDao.cancelPendingCloudSignals("account_data_deleted")
                iDao.clearAllFacets()
                iDao.clearAllSignals()
                iDao.clearAllTitleFeedback()
                iDao.clearAllDismissals()
                iDao.clearAllCloudUserProfiles()
                iDao.clearAllCachedRecommendations()
                iDao.clearAllHomepageCompositionSnapshots()
                iDao.clearAllSyncCheckpoints()
            }
            userPreferencesRepository.setLastEiSyncAtMs(0L)
            userPreferencesRepository.setPersonalizationBootstrapped(false)
            Result.success(true)
        }
    }

    private suspend fun syncPendingSignalsInternal(): Result<Int> {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        val scope = prefs.accountScope
        val iDao = database.intelligenceDao()

        if (!prefs.cloudPersonalizationConsent) {
            iDao.cancelPendingCloudSignals("consent_withdrawn")
            if (prefs.cloudPersonalizationExplicitlySet && isNetworkAvailable()) {
                runCatching {
                    eiClient.setConsentV3(
                        enabled = false,
                        consentSource = "sync_reconcile",
                        invalidateSnapshot = true
                    )
                }
            }
            return Result.success(0)
        }

        iDao.isolateOtherScopePendingSignals(activeScope = scope, reason = "scope_isolated")

        val installId = userPreferencesRepository.getOrCreateInstallId()
        val seedProfile = userUnderstandingRepository.buildSeedProfileSnapshot(scope)

        var totalSynced = 0
        var batchesProcessed = 0
        var latestProfile: CloudUserProfileDto? = null
        var refreshRecommended = false

        while (batchesProcessed < maxSignalBatchesPerSync) {
            currentCoroutineContext().ensureActive()
            val pending = iDao.getPendingSignalsForSyncByScope(accountScope = scope, limit = SIGNAL_BATCH_SIZE)
            if (pending.isEmpty()) break

            batchesProcessed++
            val v3Payloads = pending.map {
                EiV3EventPayload.fromEntity(it, installId, includeSearchQueries = prefs.cloudPersonalizationConsent)
            }
            val eventIds = v3Payloads.map { it.eventId }
            val sessionId = v3Payloads.lastOrNull()?.sessionId.orEmpty()

            val v3Response = eiClient.ingestSignalsV3(
                deviceId = installId,
                sessionId = sessionId,
                clientConsentState = prefs.cloudPersonalizationConsent,
                events = v3Payloads
            )

            val v3Err = v3Response.exceptionOrNull()
            if (v3Err == null) {
                val res = v3Response.getOrThrow()
                val ts = nowMs()
                if (!res.consentActive) {
                    userPreferencesRepository.setCloudPersonalizationConsent(enabled = false, explicitlySet = true)
                    iDao.cancelPendingCloudSignals("server_consent_inactive")
                    iDao.clearAllCachedRecommendations()
                    return Result.success(totalSynced)
                }

                val explicitSyncedIds = (res.acceptedIds + res.deduplicatedIds)
                    .filter { it.isNotBlank() }
                    .distinct()
                val rejectedIds = res.rejectedEvents
                    .map { it.eventId }
                    .filter { it.isNotBlank() }
                    .distinct()
                val syncedSet = if (explicitSyncedIds.isNotEmpty() || rejectedIds.isNotEmpty()) {
                    explicitSyncedIds.toSet()
                } else if (res.acceptedCount + res.deduplicatedCount >= eventIds.size) {
                    eventIds.toSet()
                } else {
                    emptySet()
                }
                val rejectedSet = rejectedIds.toSet()
                val syncedToMark = eventIds.filter { it in syncedSet }
                val rejectedToMark = eventIds.filter { it in rejectedSet && it !in syncedSet }
                val unackedToRetry = eventIds.filter { it !in syncedSet && it !in rejectedSet }

                if (syncedToMark.isNotEmpty()) {
                    iDao.markSignalsSynced(syncedToMark, ts)
                }
                if (rejectedToMark.isNotEmpty()) {
                    iDao.markSignalsSyncPermanentlyFailed(rejectedToMark, "server_rejected", MAX_SIGNAL_SYNC_ATTEMPTS)
                }
                if (unackedToRetry.isNotEmpty()) {
                    iDao.markSignalsSyncFailed(unackedToRetry, "unacknowledged_retry")
                }

                iDao.deleteSyncedSignalsOlderThan(ts - SYNCED_RETENTION_MS)
                totalSynced += syncedToMark.size
                if (res.refreshRecommended || res.snapshotDirty || res.profileDirty) {
                    refreshRecommended = true
                }
                if (unackedToRetry.size == eventIds.size) {
                    return Result.failure(IllegalStateException("Ingest returned 0 acknowledged events"))
                }
                if (unackedToRetry.isNotEmpty()) {
                    break
                }
                continue
            }

            if (v3Err is CancellationException) throw v3Err
            val isLegacyEndpointMissing = v3Err is EiClientHttpException && (v3Err.statusCode == 404 || v3Err.statusCode == 410)
            if (!isLegacyEndpointMissing) {
                val errMsg = v3Err.message?.take(120)
                if (classifySyncFailure(v3Err) == SyncFailureKind.PERMANENT_VALIDATION) {
                    iDao.markSignalsSyncPermanentlyFailed(eventIds, errMsg, MAX_SIGNAL_SYNC_ATTEMPTS)
                } else {
                    iDao.markSignalsSyncFailed(eventIds, errMsg)
                }
                latestProfile?.let { profile ->
                    userUnderstandingRepository.reconcileCloudProfile(scope, profile, nowMs())
                }
                return Result.failure(v3Err)
            }

            // Legacy /ei/v2/signals/batch fallback only when v3 routes are unavailable (404/410)
            val legacyPayloads = pending.map { EiSignalEventPayload.fromEntity(it, installId) }
            val response = eiClient.pushSignalBatch(
                deviceId = installId,
                events = legacyPayloads,
                refreshProfile = true,
                seedProfile = if (batchesProcessed == 1) seedProfile else null
            )

            val failure = response.exceptionOrNull()
            if (failure != null) {
                if (failure is CancellationException) throw failure
                val errMsg = failure.message?.take(120)
                if (classifySyncFailure(failure) == SyncFailureKind.PERMANENT_VALIDATION) {
                    iDao.markSignalsSyncPermanentlyFailed(eventIds, errMsg, MAX_SIGNAL_SYNC_ATTEMPTS)
                } else {
                    iDao.markSignalsSyncFailed(eventIds, errMsg)
                }
                latestProfile?.let { profile ->
                    userUnderstandingRepository.reconcileCloudProfile(scope, profile, nowMs())
                }
                return Result.failure(failure)
            }

            val res = response.getOrThrow()
            val ts = nowMs()
            iDao.markSignalsSynced(eventIds, ts)
            res.profile?.let { profile ->
                latestProfile = pickNewerProfile(latestProfile, profile)
            }
            iDao.deleteSyncedSignalsOlderThan(ts - SYNCED_RETENTION_MS)
            totalSynced += legacyPayloads.size
        }

        latestProfile?.let { profile ->
            userUnderstandingRepository.reconcileCloudProfile(scope, profile, nowMs())
        }
        if (refreshRecommended) {
            runCatching { onRefreshRecommended?.invoke(scope) }
        }
        return Result.success(totalSynced)
    }

    suspend fun refreshCloudIntelligenceSnapshot(
        forceCompositionRefresh: Boolean = true
    ): Result<HomepageCompositionV3Dto?> = withContext(Dispatchers.IO) {
        if (!isEiEnabled() || !isNetworkAvailable()) return@withContext Result.success(null)
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        if (!prefs.cloudPersonalizationConsent) return@withContext Result.success(null)
        val scope = prefs.accountScope

        val historyDao = database.moviesDao()
        val recentHistory = runCatching { historyDao.getWatchHistorySnapshot(limit = 80) }.getOrDefault(emptyList())
        val watchHistoryKeys = recentHistory
            .flatMap { listOfNotNull(it.canonicalId?.takeIf { c -> c.isNotBlank() }, "${it.providerId}:${it.titleId}") }
            .distinct()
            .take(100)
        val completedKeysSet = com.laterbox.app.movies.domain.engine.WatchCompletionEligibilityResolver
            .resolveEligibleCompletedTitleKeys(historyDao, limit = 500)
        val completedKeys = completedKeysSet
            .filter { ':' in it && !it.startsWith("canonical:") }
            .ifEmpty { completedKeysSet.toList() }
            .distinct()
            .take(100)

        runCatching { eiClient.refreshUnderstandingV3(forceCloudSynthesis = false, reconstructionMode = "incremental") }

        val composeRes = eiClient.composeHomepageV3(
            surfaceKey = "movies_home",
            refresh = forceCompositionRefresh,
            watchHistoryKeys = watchHistoryKeys,
            completedKeys = completedKeys
        )
        composeRes.map { dto ->
            val comp = dto.composition
            if (comp.personalized && comp.rails.isNotEmpty()) {
                database.intelligenceDao().upsertCachedRecommendation(
                    com.laterbox.app.data.local.entity.CachedRecommendationEntity(
                        cacheKey = "v3_home:$scope",
                        accountScope = scope,
                        surfaceKey = "movies_home",
                        profileVersion = comp.profileVersion,
                        payloadJson = comp.toJson().toString(),
                        generatedAtMs = comp.generatedAtMs.takeIf { it > 0L } ?: nowMs()
                    )
                )
            }
            comp
        }
    }

    private suspend fun syncSignedInAccountInternal(): Result<Unit> {
        val prefs = userPreferencesRepository.userPreferencesFlow.first()
        if (!prefs.isSignedIn) return Result.success(Unit)
        val scope = prefs.accountScope
        val installId = userPreferencesRepository.getOrCreateInstallId()
        val iDao = database.intelligenceDao()

        val cycleStartMs = nowMs()
        val checkpoint = iDao.getSyncCheckpoint(scope)
        val currentInboundCursorMs = checkpoint?.lastCursorMs ?: 0L
        var meta = parseCursorMetadata(checkpoint)
        val prevOutboundWatermarkMs = meta.outboundWatermarkMs

        val localCloudProfile = iDao.getCloudUserProfile(scope)
        var clientProfileVersion = localCloudProfile?.profileVersion ?: 0
        val seedProfile = userUnderstandingRepository.buildSeedProfileSnapshot(scope)

        val collected = collectLocalSyncItems(
            meta = meta,
            prefs = prefs,
            cycleStartMs = cycleStartMs
        )
        meta = collected.updatedMeta

        val sortedOutbound = collected.items.sortedWith(
            compareBy<SyncEntityEnvelopeDto>({ it.updatedAtMs }, { it.entityType }, { it.entityId })
        )
        val pendingOutbound = if (meta.drainKey.isEmpty()) {
            sortedOutbound
        } else {
            sortedOutbound.filter { item ->
                item.updatedAtMs > meta.drainMs ||
                    (item.updatedAtMs == meta.drainMs && item.entityKey > meta.drainKey)
            }
        }

        val batches = if (pendingOutbound.isEmpty()) {
            listOf(emptyList())
        } else {
            pendingOutbound.chunked(MAX_SYNC_PUSH_BATCH_SIZE)
        }

        var latestPushProfile: CloudUserProfileDto? = null
        batches.forEachIndexed { batchIndex, batch ->
            val batchKey = if (batch.isEmpty()) {
                "empty"
            } else {
                val first = batch.first()
                val last = batch.last()
                "${first.entityKey}..${last.entityKey}@${batch.size}@${last.updatedAtMs}"
            }
            val operationId = if (meta.pendingBatchOpId.isNotEmpty() && meta.pendingBatchKey == batchKey) {
                meta.pendingBatchOpId
            } else {
                val generated = "${installId.take(36)}:${cycleStartMs}:$batchIndex:${batch.size}"
                meta = meta.copy(pendingBatchOpId = generated, pendingBatchKey = batchKey)
                iDao.upsertSyncCheckpoint(
                    SyncCheckpointEntity(
                        accountScope = scope,
                        lastCursorMs = currentInboundCursorMs,
                        lastSyncAttemptMs = nowMs(),
                        lastSyncSuccessMs = checkpoint?.lastSyncSuccessMs ?: 0L,
                        pendingTombstonesJson = serializeCursorMetadata(meta)
                    )
                )
                generated
            }

            val pushResult = eiClient.pushSync(
                deviceId = installId,
                clientProfileVersion = clientProfileVersion,
                items = batch,
                events = emptyList(),
                localProfileSnapshot = if (batchIndex == 0) seedProfile else null,
                operationId = operationId
            )

            if (pushResult.isFailure) {
                iDao.upsertSyncCheckpoint(
                    SyncCheckpointEntity(
                        accountScope = scope,
                        lastCursorMs = currentInboundCursorMs,
                        lastSyncAttemptMs = nowMs(),
                        lastSyncSuccessMs = checkpoint?.lastSyncSuccessMs ?: 0L,
                        pendingTombstonesJson = serializeCursorMetadata(meta)
                    )
                )
                return Result.failure(pushResult.exceptionOrNull()!!)
            }

            val pushRes = pushResult.getOrThrow()
            pushRes.profile?.let { prof ->
                latestPushProfile = pickNewerProfile(latestPushProfile, prof)
                clientProfileVersion = maxOf(clientProfileVersion, prof.profileVersion)
            }

            meta = if (batch.isNotEmpty()) {
                val lastItem = batch.last()
                meta.copy(
                    drainMs = lastItem.updatedAtMs,
                    drainKey = lastItem.entityKey,
                    pendingBatchOpId = "",
                    pendingBatchKey = ""
                )
            } else {
                meta.copy(pendingBatchOpId = "", pendingBatchKey = "")
            }

            if (batchIndex < batches.lastIndex) {
                iDao.upsertSyncCheckpoint(
                    SyncCheckpointEntity(
                        accountScope = scope,
                        lastCursorMs = currentInboundCursorMs,
                        lastSyncAttemptMs = nowMs(),
                        lastSyncSuccessMs = checkpoint?.lastSyncSuccessMs ?: 0L,
                        pendingTombstonesJson = serializeCursorMetadata(meta)
                    )
                )
            }
        }

        // Pull all available pages before advancing any checkpoint cursor.
        var pullSinceMs = currentInboundCursorMs
        var nextCursorToken: String? = null
        val pulledByKey = LinkedHashMap<String, SyncEntityEnvelopeDto>()
        var latestPullRes: AccountSyncPullResultDto? = null
        var pageGuard = 0
        var pullIncomplete = false
        while (true) {
            currentCoroutineContext().ensureActive()
            if (pageGuard >= maxPullPages) {
                pullIncomplete = true
                break
            }
            pageGuard++
            val prevSinceMs = pullSinceMs
            val pageResult = eiClient.pullSync(
                sinceMs = pullSinceMs,
                limit = SYNC_PULL_PAGE_SIZE,
                cursorToken = nextCursorToken
            )
            if (pageResult.isFailure) {
                iDao.upsertSyncCheckpoint(
                    SyncCheckpointEntity(
                        accountScope = scope,
                        lastCursorMs = currentInboundCursorMs,
                        lastSyncAttemptMs = nowMs(),
                        lastSyncSuccessMs = checkpoint?.lastSyncSuccessMs ?: 0L,
                        pendingTombstonesJson = serializeCursorMetadata(meta)
                    )
                )
                return Result.failure(pageResult.exceptionOrNull()!!)
            }

            val pullPage = pageResult.getOrThrow()
            latestPullRes = pullPage
            for (item in pullPage.items) {
                val prev = pulledByKey[item.entityKey]
                if (prev == null || item.updatedAtMs >= prev.updatedAtMs) {
                    pulledByKey[item.entityKey] = item
                }
            }
            pullSinceMs = maxOf(pullSinceMs, pullPage.serverCursorMs)
            if (!pullPage.hasMore) break

            val candidateToken = pullPage.nextCursorToken?.takeIf { it.isNotBlank() }
            if (candidateToken != null && candidateToken != nextCursorToken) {
                nextCursorToken = candidateToken
            } else if (pullPage.serverCursorMs > prevSinceMs) {
                nextCursorToken = null
            } else {
                pullIncomplete = true
                break
            }
        }

        if (pullIncomplete) {
            iDao.upsertSyncCheckpoint(
                SyncCheckpointEntity(
                    accountScope = scope,
                    lastCursorMs = currentInboundCursorMs,
                    lastSyncAttemptMs = nowMs(),
                    lastSyncSuccessMs = checkpoint?.lastSyncSuccessMs ?: 0L,
                    pendingTombstonesJson = serializeCursorMetadata(meta)
                )
            )
            return Result.failure(
                IllegalStateException("Inbound sync pagination limit reached ($pageGuard pages) with more items remaining")
            )
        }

        val sortedPulledItems = pulledByKey.values.sortedWith(
            compareBy<SyncEntityEnvelopeDto>({ it.updatedAtMs }, { it.entityType }, { it.entityId })
        )
        val ts = nowMs()
        val finalProfile = pickNewerProfile(latestPushProfile, latestPullRes?.profile)
        val nextInboundCursorMs = maxOf(currentInboundCursorMs, latestPullRes?.serverCursorMs ?: 0L)

        var pulledPrefsUpdate: PulledUserPrefsUpdate? = null
        database.withTransaction {
            val activeTombstonesByKey = iDao.getAllSyncTombstonesSnapshot()
                .associateBy { "${it.entityType}:${it.entityId}" }
            pulledPrefsUpdate = applyPulledRoomItemsInTransaction(
                items = sortedPulledItems,
                currentUserPrefsUpdatedAtMs = meta.userPrefsUpdatedAtMs,
                activeTombstonesByKey = activeTombstonesByKey
            )
            for (tombstone in collected.emittedTombstones) {
                iDao.deleteSyncTombstoneIfNotNewer(
                    entityType = tombstone.entityType,
                    entityId = tombstone.entityId,
                    maxDeletedAtMs = tombstone.deletedAtMs
                )
            }
            finalProfile?.let { profile ->
                userUnderstandingRepository.reconcileCloudProfileWithinTransaction(scope, profile, ts)
            }
            val finalPrefsUpdatedAtMs = maxOf(
                meta.userPrefsUpdatedAtMs,
                pulledPrefsUpdate?.updatedAtMs ?: 0L
            )
            val localExplicitOptOut = prefs.cloudPersonalizationExplicitlySet && !prefs.cloudPersonalizationConsent
            val resolvedConsent = when {
                pulledPrefsUpdate?.cloudPersonalizationConsent == false -> false
                pulledPrefsUpdate?.cloudPersonalizationConsent == true && !localExplicitOptOut &&
                    pulledPrefsUpdate?.cloudPersonalizationExplicitlySet == true -> true
                else -> prefs.cloudPersonalizationConsent
            }
            val resolvedExplicit = prefs.cloudPersonalizationExplicitlySet ||
                (pulledPrefsUpdate?.cloudPersonalizationConsent == false) ||
                (pulledPrefsUpdate?.cloudPersonalizationExplicitlySet == true && !localExplicitOptOut)
            val finalPrefsHash = if (pulledPrefsUpdate != null) {
                computeUserPrefsHash(
                    userName = pulledPrefsUpdate!!.userName ?: prefs.userName,
                    assistantPersonalContextEnabled = pulledPrefsUpdate!!.assistantPersonalContextEnabled
                        ?: prefs.assistantPersonalContextEnabled,
                    cloudPersonalizationConsent = resolvedConsent,
                    cloudPersonalizationExplicitlySet = resolvedExplicit,
                    themeModeName = prefs.themeMode.name
                )
            } else {
                meta.userPrefsHash
            }
            val finalMeta = meta.copy(
                outboundWatermarkMs = maxOf(prevOutboundWatermarkMs, cycleStartMs),
                drainMs = 0L,
                drainKey = "",
                pendingBatchOpId = "",
                pendingBatchKey = "",
                userPrefsHash = finalPrefsHash,
                userPrefsUpdatedAtMs = finalPrefsUpdatedAtMs
            )
            iDao.upsertSyncCheckpoint(
                SyncCheckpointEntity(
                    accountScope = scope,
                    lastCursorMs = nextInboundCursorMs,
                    lastSyncAttemptMs = ts,
                    lastSyncSuccessMs = ts,
                    pendingTombstonesJson = serializeCursorMetadata(finalMeta)
                )
            )
        }

        pulledPrefsUpdate?.let { prefsUpdate ->
            prefsUpdate.userName?.takeIf { it.isNotBlank() }?.let {
                userPreferencesRepository.setUserName(it)
            }
            prefsUpdate.assistantPersonalContextEnabled?.let {
                userPreferencesRepository.setAssistantPersonalContextEnabled(it)
            }
            val localExplicitOptOut = prefs.cloudPersonalizationExplicitlySet && !prefs.cloudPersonalizationConsent
            prefsUpdate.cloudPersonalizationConsent?.let { remoteConsent ->
                if (!remoteConsent) {
                    userPreferencesRepository.setCloudPersonalizationConsent(enabled = false, explicitlySet = true)
                    database.intelligenceDao().cancelPendingCloudSignals("remote_consent_withdrawn")
                    database.intelligenceDao().clearAllCachedRecommendations()
                } else if (!localExplicitOptOut && prefsUpdate.cloudPersonalizationExplicitlySet == true) {
                    userPreferencesRepository.setCloudPersonalizationConsent(enabled = true, explicitlySet = true)
                }
            }
        }
        userPreferencesRepository.setLastEiSyncAtMs(ts)
        return Result.success(Unit)
    }

    private fun pickNewerProfile(
        first: CloudUserProfileDto?,
        second: CloudUserProfileDto?
    ): CloudUserProfileDto? {
        if (first == null) return second
        if (second == null) return first
        return if (second.profileVersion > first.profileVersion ||
            (second.profileVersion == first.profileVersion && second.updatedAtMs >= first.updatedAtMs)
        ) {
            second
        } else {
            first
        }
    }

    private suspend fun collectLocalSyncItems(
        meta: SyncCursorMetadata,
        prefs: com.laterbox.app.data.preferences.UserPreferences,
        cycleStartMs: Long
    ): CollectedOutboundSync {
        val linkDao = database.savedLinkDao()
        val colDao = database.collectionDao()
        val mDao = database.moviesDao()
        val iDao = database.intelligenceDao()
        val sinceMs = meta.outboundWatermarkMs

        val items = mutableListOf<SyncEntityEnvelopeDto>()

        for (col in colDao.getCollectionsSnapshot()) {
            if (col.updatedAt >= sinceMs) {
                items += SyncEntityEnvelopeDto(
                    entityType = "collection",
                    entityId = "col:${col.name.trim().lowercase().take(120)}",
                    updatedAtMs = col.updatedAt,
                    payload = JSONObject().apply {
                        put("name", col.name)
                        put("createdAt", col.createdAt)
                        put("updatedAt", col.updatedAt)
                    }
                )
            }
        }

        for (link in linkDao.getAllLinksSnapshot()) {
            if (link.updatedAt >= sinceMs) {
                val safeKey = link.normalizedUrl.hashCode().toUInt().toString(16) + ":" + link.domain.take(40)
                items += SyncEntityEnvelopeDto(
                    entityType = "saved_link",
                    entityId = "link:$safeKey",
                    updatedAtMs = link.updatedAt,
                    payload = JSONObject().apply {
                        put("originalUrl", link.originalUrl)
                        put("normalizedUrl", link.normalizedUrl)
                        put("title", link.title)
                        put("description", link.description ?: JSONObject.NULL)
                        put("siteName", link.siteName ?: JSONObject.NULL)
                        put("domain", link.domain)
                        put("faviconUrl", link.faviconUrl ?: JSONObject.NULL)
                        put("previewImageUrl", link.previewImageUrl ?: JSONObject.NULL)
                        put("contentType", link.contentType.name)
                        put("personalNote", link.personalNote ?: JSONObject.NULL)
                        put("isRead", link.isRead)
                        put("isArchived", link.isArchived)
                        put("reminderAt", link.reminderAt ?: JSONObject.NULL)
                        put("nudgeDismissed", link.nudgeDismissed)
                        put("createdAt", link.createdAt)
                        put("updatedAt", link.updatedAt)
                    }
                )
            }
        }

        for (w in mDao.getWatchlistSnapshot()) {
            if (w.addedAt >= sinceMs) {
                items += SyncEntityEnvelopeDto(
                    entityType = "movie_watchlist",
                    entityId = w.compositeId,
                    updatedAtMs = w.addedAt,
                    payload = JSONObject().apply {
                        put("compositeId", w.compositeId)
                        put("providerId", w.providerId)
                        put("titleId", w.titleId)
                        put("kind", w.kind)
                        put("title", w.title)
                        put("posterUrl", w.posterUrl ?: JSONObject.NULL)
                        put("backdropUrl", w.backdropUrl ?: JSONObject.NULL)
                        put("releaseYear", w.releaseYear ?: JSONObject.NULL)
                        put("rating", w.rating ?: JSONObject.NULL)
                        put("genresCsv", w.genresCsv)
                        put("summary", w.summary ?: JSONObject.NULL)
                        put("sourceBadge", w.sourceBadge)
                        put("isPlayableHint", w.isPlayableHint)
                        put("addedAt", w.addedAt)
                        put("canonicalId", w.canonicalId ?: JSONObject.NULL)
                    }
                )
            }
        }

        for (h in mDao.getWatchHistorySnapshot(Int.MAX_VALUE)) {
            if (h.lastWatchedAt >= sinceMs) {
                items += SyncEntityEnvelopeDto(
                    entityType = "movie_watch_history",
                    entityId = h.historyKey,
                    updatedAtMs = h.lastWatchedAt,
                    payload = JSONObject().apply {
                        put("historyKey", h.historyKey)
                        put("compositeId", h.compositeId)
                        put("providerId", h.providerId)
                        put("titleId", h.titleId)
                        put("kind", h.kind)
                        put("title", h.title)
                        put("episodeLabel", h.episodeLabel ?: JSONObject.NULL)
                        put("seasonNumber", h.seasonNumber ?: JSONObject.NULL)
                        put("episodeNumber", h.episodeNumber ?: JSONObject.NULL)
                        put("posterUrl", h.posterUrl ?: JSONObject.NULL)
                        put("backdropUrl", h.backdropUrl ?: JSONObject.NULL)
                        put("positionMs", h.positionMs)
                        put("durationMs", h.durationMs)
                        put("lastWatchedAt", h.lastWatchedAt)
                        put("canonicalId", h.canonicalId ?: JSONObject.NULL)
                        put("isTrailer", h.isTrailer)
                        put("isCompleted", h.isCompleted)
                        put("completedAt", h.completedAt ?: JSONObject.NULL)
                        put("rewatchCount", h.rewatchCount)
                        put("hiddenFromContinueWatching", h.hiddenFromContinueWatching)
                        put("isHiddenTitle", h.isHiddenTitle)
                        put("progressState", h.progressState)
                        put("storyCompletedAt", h.storyCompletedAt ?: JSONObject.NULL)
                        put("playbackCompletedAt", h.playbackCompletedAt ?: JSONObject.NULL)
                        put("cumulativeWatchedMs", h.cumulativeWatchedMs)
                    }
                )
            }
        }

        for (fb in iDao.getAllTitleFeedbackSnapshot()) {
            if (fb.updatedAtMs >= sinceMs) {
                items += SyncEntityEnvelopeDto(
                    entityType = "title_feedback",
                    entityId = fb.mediaKey,
                    updatedAtMs = fb.updatedAtMs,
                    payload = JSONObject().apply {
                        put("mediaKey", fb.mediaKey)
                        put("compositeId", fb.compositeId)
                        put("providerId", fb.providerId)
                        put("titleId", fb.titleId)
                        put("canonicalId", fb.canonicalId ?: JSONObject.NULL)
                        put("kind", fb.kind)
                        put("title", fb.title)
                        put("reaction", fb.reaction)
                        put("genresCsv", fb.genresCsv)
                        put("updatedAtMs", fb.updatedAtMs)
                    }
                )
            }
        }

        for (hidden in mDao.getHiddenTitlesSnapshot(Int.MAX_VALUE)) {
            if (hidden.hiddenAt >= sinceMs) {
                items += SyncEntityEnvelopeDto(
                    entityType = "hidden_title",
                    entityId = hidden.mediaKey,
                    updatedAtMs = hidden.hiddenAt,
                    payload = JSONObject().apply {
                        put("mediaKey", hidden.mediaKey)
                        put("compositeId", hidden.compositeId)
                        put("providerId", hidden.providerId)
                        put("titleId", hidden.titleId)
                        put("canonicalId", hidden.canonicalId ?: JSONObject.NULL)
                        put("kind", hidden.kind)
                        put("title", hidden.title)
                        put("posterUrl", hidden.posterUrl ?: JSONObject.NULL)
                        put("hiddenAt", hidden.hiddenAt)
                    }
                )
            }
        }

        for (sp in mDao.getAllSeriesPreferencesSnapshot()) {
            if (sp.updatedAt >= sinceMs) {
                items += SyncEntityEnvelopeDto(
                    entityType = "movie_series_pref",
                    entityId = sp.mediaKey,
                    updatedAtMs = sp.updatedAt,
                    payload = JSONObject().apply {
                        put("mediaKey", sp.mediaKey)
                        put("preferredAudioLanguage", sp.preferredAudioLanguage ?: JSONObject.NULL)
                        put("preferredAudioLabel", sp.preferredAudioLabel ?: JSONObject.NULL)
                        put("preferredSubtitleLanguage", sp.preferredSubtitleLanguage ?: JSONObject.NULL)
                        put("preferredSubtitleLabel", sp.preferredSubtitleLabel ?: JSONObject.NULL)
                        put("subtitlesDisabled", sp.subtitlesDisabled)
                        put("remindersMuted", sp.remindersMuted)
                        put("updatedAt", sp.updatedAt)
                    }
                )
            }
        }

        for (rem in mDao.getAllViewingRemindersSnapshot()) {
            if (rem.updatedAt >= sinceMs) {
                items += SyncEntityEnvelopeDto(
                    entityType = "movie_reminder",
                    entityId = rem.mediaKey,
                    updatedAtMs = rem.updatedAt,
                    payload = JSONObject().apply {
                        put("mediaKey", rem.mediaKey)
                        put("compositeId", rem.compositeId)
                        put("providerId", rem.providerId)
                        put("titleId", rem.titleId)
                        put("canonicalId", rem.canonicalId ?: JSONObject.NULL)
                        put("kind", rem.kind)
                        put("title", rem.title)
                        put("seasonNumber", rem.seasonNumber ?: JSONObject.NULL)
                        put("episodeNumber", rem.episodeNumber ?: JSONObject.NULL)
                        put("triggerAtMillis", rem.triggerAtMillis)
                        put("isDismissed", rem.isDismissed)
                        put("updatedAt", rem.updatedAt)
                    }
                )
            }
        }

        for (d in iDao.getAllDismissalsSnapshot()) {
            if (d.dismissedAtMs >= sinceMs) {
                items += SyncEntityEnvelopeDto(
                    entityType = "suggestion_dismissal",
                    entityId = d.dismissalKey,
                    updatedAtMs = d.dismissedAtMs,
                    payload = JSONObject().apply {
                        put("dismissalKey", d.dismissalKey)
                        put("suggestionType", d.suggestionType)
                        put("linkId", d.linkId)
                        put("linkIdentityHash", d.linkIdentityHash)
                        put("dismissedAtMs", d.dismissedAtMs)
                        put("suppressUntilMs", d.suppressUntilMs ?: JSONObject.NULL)
                    }
                )
            }
        }

        val currentPrefsHash = computeUserPrefsHash(
            userName = prefs.userName,
            assistantPersonalContextEnabled = prefs.assistantPersonalContextEnabled,
            cloudPersonalizationConsent = prefs.cloudPersonalizationConsent,
            cloudPersonalizationExplicitlySet = prefs.cloudPersonalizationExplicitlySet,
            themeModeName = prefs.themeMode.name
        )
        val hasCustomizedPrefs = prefs.userName.isNotBlank() ||
            prefs.assistantPersonalContextEnabled ||
            prefs.cloudPersonalizationExplicitlySet ||
            !prefs.cloudPersonalizationConsent ||
            prefs.themeMode != ThemeMode.SYSTEM
        val prefsChanged = when {
            meta.userPrefsHash.isEmpty() -> hasCustomizedPrefs
            else -> currentPrefsHash != meta.userPrefsHash
        }
        val effectivePrefsUpdatedAtMs = when {
            prefsChanged -> maxOf(cycleStartMs, meta.userPrefsUpdatedAtMs + 1L)
            else -> meta.userPrefsUpdatedAtMs
        }
        val updatedMeta = meta.copy(
            userPrefsHash = currentPrefsHash,
            userPrefsUpdatedAtMs = effectivePrefsUpdatedAtMs
        )
        if (effectivePrefsUpdatedAtMs > 0L && (prefsChanged || effectivePrefsUpdatedAtMs > sinceMs)) {
            items += SyncEntityEnvelopeDto(
                entityType = "user_preferences",
                entityId = "global",
                updatedAtMs = effectivePrefsUpdatedAtMs,
                payload = JSONObject().apply {
                    put("userName", prefs.userName)
                    put("assistantPersonalContextEnabled", prefs.assistantPersonalContextEnabled)
                    put("cloudPersonalizationConsent", prefs.cloudPersonalizationConsent)
                    put("cloudPersonalizationExplicitlySet", prefs.cloudPersonalizationExplicitlySet)
                    put("themeMode", prefs.themeMode.name)
                }
            )
        }

        val tombstones = iDao.getAllSyncTombstonesSnapshot()
        if (tombstones.isNotEmpty()) {
            val itemsByKey = LinkedHashMap<String, SyncEntityEnvelopeDto>(items.size + tombstones.size)
            for (live in items) {
                itemsByKey[live.entityKey] = live
            }
            for (tombstone in tombstones) {
                val env = SyncEntityEnvelopeDto(
                    entityType = tombstone.entityType,
                    entityId = tombstone.entityId,
                    updatedAtMs = tombstone.deletedAtMs,
                    deleted = true,
                    payload = runCatching { JSONObject(tombstone.payloadJson) }.getOrElse { JSONObject() }
                )
                val existingLive = itemsByKey[env.entityKey]
                if (existingLive == null || env.updatedAtMs >= existingLive.updatedAtMs) {
                    itemsByKey[env.entityKey] = env
                }
            }
            return CollectedOutboundSync(
                items = itemsByKey.values.toList(),
                updatedMeta = updatedMeta,
                emittedTombstones = tombstones
            )
        }

        return CollectedOutboundSync(items = items, updatedMeta = updatedMeta, emittedTombstones = tombstones)
    }

    private suspend fun applyPulledRoomItemsInTransaction(
        items: List<SyncEntityEnvelopeDto>,
        currentUserPrefsUpdatedAtMs: Long,
        activeTombstonesByKey: Map<String, SyncTombstoneEntity> = emptyMap()
    ): PulledUserPrefsUpdate? {
        if (items.isEmpty()) return null
        val linkDao = database.savedLinkDao()
        val colDao = database.collectionDao()
        val mDao = database.moviesDao()
        val iDao = database.intelligenceDao()

        val existingDismissalsByKey = iDao.getAllDismissalsSnapshot()
            .associateBy { it.dismissalKey }
            .toMutableMap()

        var pendingUserPrefs: PulledUserPrefsUpdate? = null
        var latestUserPrefsTs = currentUserPrefsUpdatedAtMs
        for (item in items) {
            val activeTombstone = activeTombstonesByKey[item.entityKey]
            if (!item.deleted && activeTombstone != null && activeTombstone.deletedAtMs >= item.updatedAtMs) {
                continue
            }
            val p = item.payload
            when (item.entityType) {
                "collection" -> {
                    val name = p.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val existing = colDao.findByName(name)
                    if (item.deleted) {
                        if (existing != null && item.updatedAtMs >= existing.updatedAt) {
                            colDao.deleteCollection(existing.id)
                        }
                    } else if (existing == null || item.updatedAtMs > existing.updatedAt) {
                        colDao.upsertCollection(
                            CollectionEntity(
                                id = existing?.id ?: 0L,
                                name = name,
                                createdAt = p.optLong("createdAt", item.updatedAtMs),
                                updatedAt = p.optLong("updatedAt", item.updatedAtMs)
                            )
                        )
                    }
                }
                "saved_link" -> {
                    val normalizedUrl = p.optString("normalizedUrl", "").trim()
                    if (normalizedUrl.isEmpty()) continue
                    val existing = linkDao.findLinkByNormalizedUrl(normalizedUrl)?.link
                    if (item.deleted) {
                        if (existing != null && item.updatedAtMs >= existing.updatedAt) {
                            linkDao.deleteLink(existing.id)
                        }
                    } else if (existing == null || item.updatedAtMs > existing.updatedAt) {
                        val ct = runCatching { ContentType.valueOf(p.optString("contentType", "WEBSITE")) }
                            .getOrDefault(ContentType.WEBSITE)
                        val entity = SavedLinkEntity(
                            id = existing?.id ?: 0L,
                            originalUrl = p.optString("originalUrl", normalizedUrl),
                            normalizedUrl = normalizedUrl,
                            title = p.optString("title", normalizedUrl),
                            description = optNullableString(p, "description"),
                            siteName = optNullableString(p, "siteName"),
                            domain = p.optString("domain", ""),
                            faviconUrl = optNullableString(p, "faviconUrl"),
                            previewImageUrl = optNullableString(p, "previewImageUrl"),
                            contentType = ct,
                            personalNote = optNullableString(p, "personalNote"),
                            collectionId = existing?.collectionId,
                            isRead = p.optBoolean("isRead", false),
                            isArchived = p.optBoolean("isArchived", false),
                            metadataStatus = existing?.metadataStatus ?: MetadataStatus.PENDING,
                            reminderAt = if (p.has("reminderAt") && !p.isNull("reminderAt")) p.optLong("reminderAt") else null,
                            nudgeDismissed = p.optBoolean("nudgeDismissed", false),
                            createdAt = p.optLong("createdAt", item.updatedAtMs),
                            updatedAt = p.optLong("updatedAt", item.updatedAtMs)
                        )
                        if (existing == null) linkDao.insertLink(entity) else linkDao.updateLink(entity)
                    }
                }
                "movie_watchlist" -> {
                    val cid = p.optString("compositeId", item.entityId).trim()
                    if (cid.isEmpty()) continue
                    val canon = optNullableString(p, "canonicalId")
                    val existing = mDao.getWatchlistItem(cid)
                        ?: canon?.let { mDao.getWatchlistItemByCanonical(it) }
                    if (item.deleted) {
                        if (existing == null || item.updatedAtMs >= existing.addedAt) {
                            mDao.deleteWatchlistItem(cid)
                            existing?.compositeId?.takeIf { it != cid }?.let { mDao.deleteWatchlistItem(it) }
                            canon?.let { mDao.deleteWatchlistItemsByCanonical(it) }
                        }
                    } else {
                        val addedAt = p.optLong("addedAt", item.updatedAtMs)
                        if (existing == null || addedAt > existing.addedAt) {
                            mDao.insertWatchlistItem(
                                MovieWatchlistEntity(
                                    compositeId = cid,
                                    providerId = p.optString("providerId", "moviebox"),
                                    titleId = p.optString("titleId", ""),
                                    kind = p.optString("kind", "movie"),
                                    title = p.optString("title", ""),
                                    posterUrl = optNullableString(p, "posterUrl"),
                                    backdropUrl = optNullableString(p, "backdropUrl"),
                                    releaseYear = if (p.has("releaseYear") && !p.isNull("releaseYear")) p.optInt("releaseYear") else null,
                                    rating = if (p.has("rating") && !p.isNull("rating")) p.optDouble("rating") else null,
                                    genresCsv = p.optString("genresCsv", ""),
                                    summary = optNullableString(p, "summary"),
                                    sourceBadge = p.optString("sourceBadge", "LIVE_MOVIEBOX"),
                                    isPlayableHint = p.optBoolean("isPlayableHint", false),
                                    addedAt = addedAt,
                                    canonicalId = canon
                                )
                            )
                        }
                    }
                }
                "movie_watch_history" -> {
                    val key = p.optString("historyKey", item.entityId).trim()
                    if (key.isEmpty()) continue
                    val pulledCanonicalId = optNullableString(p, "canonicalId")
                    val pulledSeason = if (p.has("seasonNumber") && !p.isNull("seasonNumber")) p.optInt("seasonNumber") else null
                    val pulledEpisode = if (p.has("episodeNumber") && !p.isNull("episodeNumber")) p.optInt("episodeNumber") else null
                    val existing = mDao.getWatchHistoryByKey(key)
                        ?: pulledCanonicalId?.let { cid ->
                            mDao.getWatchHistoryByCanonical(cid, pulledSeason ?: 0, pulledEpisode ?: 0)
                        }
                    if (item.deleted) {
                        if (existing == null || item.updatedAtMs >= existing.lastWatchedAt) {
                            mDao.deleteWatchHistoryEntry(key)
                        }
                    } else {
                        val lastWatched = p.optLong("lastWatchedAt", item.updatedAtMs)
                        if (existing == null || lastWatched > existing.lastWatchedAt) {
                            val pulledCompleted = p.optBoolean("isCompleted", false)
                            val fallbackProgressState = if (pulledCompleted) {
                                com.laterbox.app.intelligence.model.PlaybackProgressState.PLAYBACK_COMPLETED.name
                            } else {
                                com.laterbox.app.intelligence.model.PlaybackProgressState.NOT_STARTED.name
                            }
                            val pulledProgressState = optNullableString(p, "progressState")
                                ?: fallbackProgressState
                            val pulledStoryAt = if (p.has("storyCompletedAt") && !p.isNull("storyCompletedAt")) p.optLong("storyCompletedAt") else null
                            val pulledPlaybackAt = if (p.has("playbackCompletedAt") && !p.isNull("playbackCompletedAt")) p.optLong("playbackCompletedAt") else null
                            mDao.upsertWatchHistory(
                                MovieWatchHistoryEntity(
                                    historyKey = key,
                                    compositeId = p.optString("compositeId", ""),
                                    providerId = p.optString("providerId", "moviebox"),
                                    titleId = p.optString("titleId", ""),
                                    kind = p.optString("kind", "movie"),
                                    title = p.optString("title", ""),
                                    episodeLabel = optNullableString(p, "episodeLabel"),
                                    seasonNumber = if (p.has("seasonNumber") && !p.isNull("seasonNumber")) p.optInt("seasonNumber") else null,
                                    episodeNumber = if (p.has("episodeNumber") && !p.isNull("episodeNumber")) p.optInt("episodeNumber") else null,
                                    posterUrl = optNullableString(p, "posterUrl"),
                                    backdropUrl = optNullableString(p, "backdropUrl"),
                                    positionMs = p.optLong("positionMs", 0L),
                                    durationMs = p.optLong("durationMs", 0L),
                                    lastWatchedAt = lastWatched,
                                    canonicalId = optNullableString(p, "canonicalId"),
                                    isTrailer = p.optBoolean("isTrailer", false),
                                    isCompleted = pulledCompleted,
                                    completedAt = if (p.has("completedAt") && !p.isNull("completedAt")) p.optLong("completedAt") else null,
                                    rewatchCount = p.optInt("rewatchCount", 0),
                                    hiddenFromContinueWatching = p.optBoolean("hiddenFromContinueWatching", false),
                                    isHiddenTitle = p.optBoolean("isHiddenTitle", false),
                                    progressState = pulledProgressState,
                                    storyCompletedAt = pulledStoryAt,
                                    playbackCompletedAt = pulledPlaybackAt,
                                    cumulativeWatchedMs = p.optLong("cumulativeWatchedMs", 0L)
                                )
                            )
                        }
                    }
                }
                "title_feedback" -> {
                    val mediaKey = p.optString("mediaKey", item.entityId).trim()
                    val compId = p.optString("compositeId", mediaKey).trim()
                    if (mediaKey.isEmpty()) continue
                    val existing = iDao.getTitleFeedback(mediaKey, compId)
                    val incomingTs = p.optLong("updatedAtMs", item.updatedAtMs)
                    if (item.deleted) {
                        if (existing == null || incomingTs >= existing.updatedAtMs) {
                            iDao.deleteTitleFeedback(mediaKey, compId)
                        }
                    } else if (existing == null || incomingTs > existing.updatedAtMs) {
                        iDao.upsertTitleFeedback(
                            TitleFeedbackEntity(
                                mediaKey = mediaKey,
                                compositeId = compId,
                                providerId = p.optString("providerId", "moviebox"),
                                titleId = p.optString("titleId", ""),
                                canonicalId = optNullableString(p, "canonicalId"),
                                kind = p.optString("kind", "movie"),
                                title = p.optString("title", ""),
                                reaction = p.optString("reaction", "LIKE"),
                                genresCsv = p.optString("genresCsv", ""),
                                updatedAtMs = incomingTs
                            )
                        )
                    }
                }
                "hidden_title" -> {
                    val mediaKey = p.optString("mediaKey", item.entityId).trim()
                    if (mediaKey.isEmpty()) continue
                    val compId = p.optString("compositeId", mediaKey)
                    val providerId = p.optString("providerId", "moviebox")
                    val titleId = p.optString("titleId", "")
                    val canonicalId = optNullableString(p, "canonicalId")
                    val existing = mDao.getHiddenTitlesForTarget(
                        mediaKey = mediaKey,
                        compositeId = compId,
                        canonicalId = canonicalId,
                        providerId = providerId,
                        titleId = titleId
                    ).maxByOrNull { it.hiddenAt }
                    val incomingTs = p.optLong("hiddenAt", item.updatedAtMs)
                    if (item.deleted) {
                        if (existing == null || item.updatedAtMs >= existing.hiddenAt) {
                            mDao.deleteHiddenTitle(
                                mediaKey = mediaKey,
                                compositeId = compId,
                                canonicalId = canonicalId,
                                providerId = providerId,
                                titleId = titleId
                            )
                            mDao.setTitleHidden(compId, canonicalId, hidden = false)
                        }
                    } else if (existing == null || incomingTs > existing.hiddenAt) {
                        mDao.upsertHiddenTitle(
                            HiddenTitleEntity(
                                mediaKey = mediaKey,
                                compositeId = compId,
                                providerId = providerId,
                                titleId = titleId,
                                canonicalId = canonicalId,
                                kind = p.optString("kind", "movie"),
                                title = p.optString("title", ""),
                                posterUrl = optNullableString(p, "posterUrl"),
                                hiddenAt = incomingTs
                            )
                        )
                    }
                }
                "movie_series_pref" -> {
                    val mediaKey = p.optString("mediaKey", item.entityId).trim()
                    if (mediaKey.isEmpty() || item.deleted) continue
                    val existing = mDao.getSeriesPreferences(mediaKey)
                    val incomingTs = p.optLong("updatedAt", item.updatedAtMs)
                    if (existing == null || incomingTs > existing.updatedAt) {
                        mDao.upsertSeriesPreferences(
                            MovieSeriesPreferencesEntity(
                                mediaKey = mediaKey,
                                preferredAudioLanguage = optNullableString(p, "preferredAudioLanguage"),
                                preferredAudioLabel = optNullableString(p, "preferredAudioLabel"),
                                preferredSubtitleLanguage = optNullableString(p, "preferredSubtitleLanguage"),
                                preferredSubtitleLabel = optNullableString(p, "preferredSubtitleLabel"),
                                subtitlesDisabled = p.optBoolean("subtitlesDisabled", false),
                                remindersMuted = p.optBoolean("remindersMuted", false),
                                updatedAt = incomingTs
                            )
                        )
                    }
                }
                "movie_reminder" -> {
                    val mediaKey = p.optString("mediaKey", item.entityId).trim()
                    if (mediaKey.isEmpty() || item.deleted) continue
                    val existing = mDao.getViewingReminderByMediaKey(mediaKey)
                    val incomingTs = p.optLong("updatedAt", item.updatedAtMs)
                    if (existing == null || incomingTs > existing.updatedAt) {
                        mDao.upsertViewingReminder(
                            MovieViewingReminderEntity(
                                mediaKey = mediaKey,
                                compositeId = p.optString("compositeId", mediaKey),
                                providerId = p.optString("providerId", "moviebox"),
                                titleId = p.optString("titleId", ""),
                                canonicalId = optNullableString(p, "canonicalId"),
                                kind = p.optString("kind", "movie"),
                                title = p.optString("title", ""),
                                seasonNumber = if (p.has("seasonNumber") && !p.isNull("seasonNumber")) p.optInt("seasonNumber") else null,
                                episodeNumber = if (p.has("episodeNumber") && !p.isNull("episodeNumber")) p.optInt("episodeNumber") else null,
                                triggerAtMillis = p.optLong("triggerAtMillis", incomingTs),
                                isDismissed = p.optBoolean("isDismissed", false),
                                createdAt = p.optLong("createdAt", existing?.createdAt ?: incomingTs),
                                updatedAt = incomingTs
                            )
                        )
                    }
                }
                "suggestion_dismissal" -> {
                    val key = p.optString("dismissalKey", item.entityId).trim()
                    if (key.isEmpty()) continue
                    val existing = existingDismissalsByKey[key]
                    val incomingTs = p.optLong("dismissedAtMs", item.updatedAtMs)
                    if (item.deleted) {
                        if (existing == null || item.updatedAtMs >= existing.dismissedAtMs) {
                            iDao.deleteDismissalByKey(key)
                            existingDismissalsByKey.remove(key)
                        }
                    } else if (existing == null || incomingTs > existing.dismissedAtMs) {
                        val entity = SuggestionDismissalEntity(
                            dismissalKey = key,
                            suggestionType = p.optString("suggestionType", "PICK_BACK_UP"),
                            linkId = p.optLong("linkId", 0L),
                            linkIdentityHash = p.optString("linkIdentityHash", ""),
                            dismissedAtMs = incomingTs,
                            suppressUntilMs = if (p.has("suppressUntilMs") && !p.isNull("suppressUntilMs")) p.optLong("suppressUntilMs") else null
                        )
                        iDao.upsertDismissal(entity)
                        existingDismissalsByKey[key] = entity
                    }
                }
                "user_preferences" -> {
                    val incomingTs = item.updatedAtMs
                    if (incomingTs > latestUserPrefsTs) {
                        latestUserPrefsTs = incomingTs
                        val incomingName = optNullableString(p, "userName")
                        val incomingCtx = if (p.has("assistantPersonalContextEnabled")) {
                            p.optBoolean("assistantPersonalContextEnabled", false)
                        } else {
                            null
                        }
                        val incomingCloudConsent = if (p.has("cloudPersonalizationConsent")) {
                            p.optBoolean("cloudPersonalizationConsent", true)
                        } else {
                            null
                        }
                        val incomingCloudExplicit = if (p.has("cloudPersonalizationExplicitlySet")) {
                            p.optBoolean("cloudPersonalizationExplicitlySet", false)
                        } else {
                            null
                        }
                        pendingUserPrefs = PulledUserPrefsUpdate(
                            userName = incomingName,
                            assistantPersonalContextEnabled = incomingCtx,
                            cloudPersonalizationConsent = incomingCloudConsent,
                            cloudPersonalizationExplicitlySet = incomingCloudExplicit,
                            updatedAtMs = incomingTs
                        )
                    }
                }
            }
        }
        return pendingUserPrefs
    }

    private val SyncEntityEnvelopeDto.entityKey: String
        get() = "$entityType:$entityId"

    private fun parseCursorMetadata(checkpoint: SyncCheckpointEntity?): SyncCursorMetadata {
        if (checkpoint == null) return SyncCursorMetadata()
        val raw = checkpoint.pendingTombstonesJson.trim()
        if (raw.startsWith("{")) {
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (obj != null) {
                return SyncCursorMetadata(
                    outboundWatermarkMs = obj.optLong("outboundWatermarkMs", checkpoint.lastCursorMs).coerceAtLeast(0L),
                    drainMs = obj.optLong("drainMs", 0L).coerceAtLeast(0L),
                    drainKey = obj.optString("drainKey", ""),
                    pendingBatchOpId = obj.optString("pendingBatchOpId", ""),
                    pendingBatchKey = obj.optString("pendingBatchKey", ""),
                    userPrefsHash = obj.optString("userPrefsHash", ""),
                    userPrefsUpdatedAtMs = obj.optLong("userPrefsUpdatedAtMs", 0L).coerceAtLeast(0L)
                )
            }
        }
        return SyncCursorMetadata(outboundWatermarkMs = checkpoint.lastCursorMs.coerceAtLeast(0L))
    }

    private fun serializeCursorMetadata(meta: SyncCursorMetadata): String =
        JSONObject().apply {
            put("v", 2)
            put("outboundWatermarkMs", meta.outboundWatermarkMs)
            put("drainMs", meta.drainMs)
            put("drainKey", meta.drainKey)
            put("pendingBatchOpId", meta.pendingBatchOpId)
            put("pendingBatchKey", meta.pendingBatchKey)
            put("userPrefsHash", meta.userPrefsHash)
            put("userPrefsUpdatedAtMs", meta.userPrefsUpdatedAtMs)
        }.toString()

    private fun computeUserPrefsHash(
        userName: String,
        assistantPersonalContextEnabled: Boolean,
        cloudPersonalizationConsent: Boolean,
        cloudPersonalizationExplicitlySet: Boolean,
        themeModeName: String
    ): String =
        "${userName.trim()}|$assistantPersonalContextEnabled|$cloudPersonalizationConsent|$cloudPersonalizationExplicitlySet|$themeModeName"

    private fun optNullableString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key, "").takeIf { it.isNotBlank() }
    }

    private data class SyncCursorMetadata(
        val outboundWatermarkMs: Long = 0L,
        val drainMs: Long = 0L,
        val drainKey: String = "",
        val pendingBatchOpId: String = "",
        val pendingBatchKey: String = "",
        val userPrefsHash: String = "",
        val userPrefsUpdatedAtMs: Long = 0L
    )

    private data class CollectedOutboundSync(
        val items: List<SyncEntityEnvelopeDto>,
        val updatedMeta: SyncCursorMetadata,
        val emittedTombstones: List<SyncTombstoneEntity> = emptyList()
    )

    private data class PulledUserPrefsUpdate(
        val userName: String?,
        val assistantPersonalContextEnabled: Boolean?,
        val cloudPersonalizationConsent: Boolean?,
        val cloudPersonalizationExplicitlySet: Boolean?,
        val updatedAtMs: Long
    )

    enum class SyncFailureKind {
        RETRYABLE,
        AUTH_REQUIRED,
        PERMANENT_VALIDATION
    }

    companion object {
        private const val SYNCED_RETENTION_MS = 14L * 24L * 60L * 60L * 1000L
        private const val SIGNAL_BATCH_SIZE = 100
        private const val MAX_SIGNAL_BATCHES_PER_SYNC = 20
        private const val MAX_SIGNAL_SYNC_ATTEMPTS = 8
        private const val MAX_SYNC_PUSH_BATCH_SIZE = 500
        private const val SYNC_PULL_PAGE_SIZE = 400
        private const val MAX_PULL_PAGES = 250

        fun classifySyncFailure(error: Throwable?): SyncFailureKind {
            if (error == null) return SyncFailureKind.RETRYABLE
            if (error is EiClientHttpException) {
                return when (error.statusCode) {
                    400, 422 -> SyncFailureKind.PERMANENT_VALIDATION
                    401, 403 -> SyncFailureKind.AUTH_REQUIRED
                    408, 429 -> SyncFailureKind.RETRYABLE
                    in 500..599 -> SyncFailureKind.RETRYABLE
                    in 400..499 -> SyncFailureKind.PERMANENT_VALIDATION
                    else -> SyncFailureKind.RETRYABLE
                }
            }
            return when (error) {
                is java.io.IOException -> SyncFailureKind.RETRYABLE
                else -> SyncFailureKind.RETRYABLE
            }
        }

        fun isRetryableSyncFailure(error: Throwable?): Boolean =
            classifySyncFailure(error) == SyncFailureKind.RETRYABLE
    }
}
