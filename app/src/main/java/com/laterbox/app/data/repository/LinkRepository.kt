package com.laterbox.app.data.repository

import android.content.Context
import com.laterbox.app.data.local.dao.SavedLinkDao
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.data.local.entity.SavedLinkWithCollection
import com.laterbox.app.data.metadata.JsoupMetadataExtractor
import com.laterbox.app.data.metadata.MetadataFetchException
import com.laterbox.app.data.metadata.MetadataSyncWorker
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.MetadataStatus
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.domain.util.UrlNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.jsoup.HttpStatusException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

class LinkRepository(
    private val savedLinkDao: SavedLinkDao,
    private val appContext: Context? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val reminderScheduler: com.laterbox.app.reminders.ReminderScheduler? = null,
    private val intelligenceSignalLogger: com.laterbox.app.intelligence.IntelligenceSignalLogger? = null,
    private val intelligenceDao: com.laterbox.app.data.local.dao.IntelligenceDao? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    private val saveMutex = Mutex()
    private val extractionSemaphore = Semaphore(permits = 4)
    private val inFlightIds = ConcurrentHashMap.newKeySet<Long>()

    private fun Flow<List<SavedLink>>.distinctListChanges(): Flow<List<SavedLink>> =
        distinctUntilChanged { oldList, newList ->
            if (oldList.size != newList.size) return@distinctUntilChanged false
            for (i in oldList.indices) {
                val a = oldList[i]
                val b = newList[i]
                val aPending = a.metadataStatus == MetadataStatus.PENDING || a.metadataStatus == MetadataStatus.FETCHING
                val bPending = b.metadataStatus == MetadataStatus.PENDING || b.metadataStatus == MetadataStatus.FETCHING
                if (a.id != b.id ||
                    a.title != b.title ||
                    a.description != b.description ||
                    a.siteName != b.siteName ||
                    a.domain != b.domain ||
                    a.faviconUrl != b.faviconUrl ||
                    a.previewImageUrl != b.previewImageUrl ||
                    a.contentType != b.contentType ||
                    a.personalNote != b.personalNote ||
                    a.collectionId != b.collectionId ||
                    a.collectionName != b.collectionName ||
                    a.collectionIds != b.collectionIds ||
                    a.collectionNames != b.collectionNames ||
                    a.reminderAt != b.reminderAt ||
                    a.nudgeDismissed != b.nudgeDismissed ||
                    a.isRead != b.isRead ||
                    a.isArchived != b.isArchived ||
                    a.createdAt != b.createdAt ||
                    aPending != bPending
                ) {
                    return@distinctUntilChanged false
                }
            }
            true
        }

    val inboxLinks: Flow<List<SavedLink>> = savedLinkDao.getInboxLinks().map { list ->
        list.map { it.toDomain() }
    }.distinctListChanges()

    val archivedLinks: Flow<List<SavedLink>> = savedLinkDao.getArchivedLinks().map { list ->
        list.map { it.toDomain() }
    }.distinctListChanges()

    val archivedLinksCount: Flow<Int> = savedLinkDao.observeArchivedCount().distinctUntilChanged()

    fun getLinksByCollection(collectionId: Long): Flow<List<SavedLink>> {
        return savedLinkDao.getLinksByCollection(collectionId).map { list ->
            list.map { it.toDomain() }
        }.distinctListChanges()
    }

    fun searchLinks(query: String): Flow<List<SavedLink>> {
        return savedLinkDao.searchLinks(query.trim()).map { list ->
            list.map { it.toDomain() }
        }.distinctListChanges()
    }

    suspend fun findDuplicate(rawUrl: String): SavedLink? {
        val normalized = UrlNormalizer.normalize(rawUrl)
        if (normalized.isEmpty()) return null
        return savedLinkDao.findLinkByNormalizedUrl(normalized)?.toDomain()
    }

    fun getLinkById(id: Long): Flow<SavedLink?> {
        return savedLinkDao.getLinkById(id).map { it?.toDomain() }
    }

    suspend fun saveLink(
        originalUrl: String,
        title: String? = null,
        personalNote: String? = null,
        collectionId: Long? = null,
        collectionIds: List<Long> = emptyList(),
        contentType: ContentType = ContentType.WEBSITE,
        autoFetchMetadata: Boolean = true,
        reminderAt: Long? = null
    ): Long {
        val trimmedUrl = originalUrl.trim()
        val normalized = UrlNormalizer.normalize(trimmedUrl)
        val domain = UrlNormalizer.extractDomain(trimmedUrl)
        val resolvedTitle = if (!title.isNullOrBlank()) title.trim() else domain
        val cleanedNote = personalNote?.trim()?.ifEmpty { null }
        val targetColId = collectionId ?: collectionIds.firstOrNull()

        val linkId: Long = saveMutex.withLock {
            val entity = SavedLinkEntity(
                originalUrl = trimmedUrl,
                normalizedUrl = normalized,
                title = resolvedTitle,
                domain = domain,
                contentType = contentType,
                personalNote = cleanedNote,
                collectionId = targetColId,
                reminderAt = reminderAt,
                isRead = false,
                isArchived = false,
                metadataStatus = MetadataStatus.PENDING,
                createdAt = nowMs(),
                updatedAt = nowMs()
            )
            try {
                savedLinkDao.insertLink(entity)
            } catch (_: Exception) {
                val existing = if (normalized.isNotEmpty()) {
                    savedLinkDao.findLinkByNormalizedUrl(normalized)?.link
                } else {
                    null
                }
                if (existing != null) {
                    val mergedTitle = if (!title.isNullOrBlank() && title.trim() != domain) {
                        title.trim()
                    } else {
                        existing.title
                    }
                    val mergedNote = when {
                        cleanedNote == null -> existing.personalNote
                        existing.personalNote.isNullOrBlank() -> cleanedNote
                        existing.personalNote.contains(cleanedNote) -> existing.personalNote
                        else -> "${existing.personalNote}\n\n$cleanedNote"
                    }
                    val mergedCollectionId = targetColId ?: existing.collectionId
                    val updated = existing.copy(
                        title = mergedTitle,
                        personalNote = mergedNote,
                        collectionId = mergedCollectionId,
                        reminderAt = reminderAt ?: existing.reminderAt,
                        isArchived = false,
                        updatedAt = nowMs()
                    )
                    savedLinkDao.updateLink(updated)
                    existing.id
                } else {
                    -1L
                }
            }
        }

        if (linkId > 0) {
            if (normalized.isNotBlank()) {
                intelligenceDao?.deleteSyncTombstone("saved_link", savedLinkEntityId(normalized, domain))
            }
            val allColIds = (collectionIds + listOfNotNull(collectionId)).distinct()
            for (cId in allColIds) {
                savedLinkDao.insertLinkCollectionCrossRef(
                    com.laterbox.app.data.local.entity.LinkCollectionCrossRef(linkId, cId)
                )
            }
            if (reminderAt != null) {
                val effectiveScheduler = reminderScheduler ?: appContext?.let { com.laterbox.app.reminders.ReminderScheduler(it) }
                effectiveScheduler?.scheduleReminder(linkId, reminderAt, title, trimmedUrl)
            }
            if (autoFetchMetadata) {
                appContext?.let { MetadataSyncWorker.enqueue(it) }
                scope.launch {
                    fetchMetadataNow(linkId, isManualRetry = false)
                }
            }

            // Automatically schedule background media inspection across all save paths
            val app = appContext?.applicationContext as? com.laterbox.app.LaterboxApplication
            val inspectionMgr = app?.container?.mediaInspectionManager
            val userPrefsRepo = app?.container?.userPreferencesRepository
            val activityRepo = app?.container?.activityEventRepository
            scope.launch {
                try {
                    userPrefsRepo?.recordFirstLinkSavedIfNeeded()
                } catch (_: Throwable) {}
                try {
                    activityRepo?.recordEvent(
                        type = com.laterbox.app.data.repository.ActivityEventType.LINK_SAVED,
                        title = "Saved $resolvedTitle",
                        detail = domain,
                        linkId = linkId
                    )
                } catch (_: Throwable) {}
                try {
                    val savedWithCols = savedLinkDao.getLinkById(linkId).first()
                    val colNames = savedWithCols?.collections?.map { it.name }.orEmpty()
                    intelligenceSignalLogger?.logLinkSaved(
                        linkId = linkId,
                        url = trimmedUrl,
                        domain = domain,
                        title = savedWithCols?.link?.title ?: resolvedTitle,
                        description = savedWithCols?.link?.description,
                        contentType = savedWithCols?.link?.contentType ?: contentType,
                        collectionNames = colNames
                    )
                } catch (_: Throwable) {}
                try {
                    val shouldInspect = userPrefsRepo?.userPreferencesFlow?.first()?.autoInspectMediaOnSave ?: true
                    if (shouldInspect) {
                        val existingEntity = savedLinkDao.getEntityById(linkId)
                        // Single coordinated inspection owner (avoids dual-start generation races)
                        inspectionMgr?.requestInspection(
                            savedLinkId = linkId,
                            url = trimmedUrl,
                            previewImageUrl = existingEntity?.previewImageUrl,
                            forceRefresh = false
                        )
                    }
                } catch (_: Throwable) {
                }
            }
        }

        return linkId
    }

    suspend fun setReminder(linkId: Long, reminderAt: Long?) {
        savedLinkDao.updateReminder(linkId, reminderAt)
        val effectiveScheduler = reminderScheduler ?: appContext?.let { com.laterbox.app.reminders.ReminderScheduler(it) }
        val entity = savedLinkDao.getEntityById(linkId)
        if (reminderAt != null) {
            effectiveScheduler?.scheduleReminder(
                linkId = linkId,
                triggerAtMillis = reminderAt,
                title = entity?.title,
                url = entity?.originalUrl
            )
        } else {
            effectiveScheduler?.cancelReminder(linkId)
        }
        entity?.let {
            val savedWithCols = runCatching { savedLinkDao.getLinkById(linkId).first() }.getOrNull()
            savedWithCols?.toDomain()?.let { domainLink ->
                intelligenceSignalLogger?.logLinkReminderChange(domainLink, added = reminderAt != null)
            }
        }
    }

    suspend fun dismissReminder(linkId: Long) {
        savedLinkDao.dismissReminder(linkId)
        val effectiveScheduler = reminderScheduler ?: appContext?.let { com.laterbox.app.reminders.ReminderScheduler(it) }
        effectiveScheduler?.cancelReminder(linkId)
    }

    suspend fun recordNudge(linkId: Long) {
        savedLinkDao.recordNudge(linkId)
    }

    suspend fun getDueReminders(): List<SavedLink> {
        return savedLinkDao.getDueReminders().map { it.toDomain() }
    }

    suspend fun getScheduledReminders(): List<SavedLink> {
        return savedLinkDao.getScheduledReminders().map { it.toDomain() }
    }

    suspend fun getSmartDigestCandidates(
        minAgeThreshold: Long = System.currentTimeMillis() - 24 * 60 * 60 * 1000L,
        recentNudgeThreshold: Long = System.currentTimeMillis() - 3 * 24 * 60 * 60 * 1000L,
        maxNudgeCount: Int = 2,
        limit: Int = 10
    ): List<SavedLink> {
        return savedLinkDao.getSmartDigestCandidates(minAgeThreshold, recentNudgeThreshold, maxNudgeCount, limit).map { it.toDomain() }
    }

    suspend fun getSmartDigestCandidate(maxNudgeCount: Int = 2): SavedLink? {
        val candidates = savedLinkDao.getSmartDigestCandidates(
            minAgeThreshold = System.currentTimeMillis() - 24 * 60 * 60 * 1000L,
            recentNudgeThreshold = System.currentTimeMillis() - 3 * 24 * 60 * 60 * 1000L,
            maxNudgeCount = maxNudgeCount,
            limit = 5
        )
        if (candidates.isNotEmpty()) {
            return candidates.first().toDomain()
        }
        val relaxed = savedLinkDao.getRelaxedDigestCandidates(
            recentNudgeThreshold = System.currentTimeMillis() - 6 * 60 * 60 * 1000L,
            maxNudgeCount = maxNudgeCount,
            limit = 5
        )
        if (relaxed.isNotEmpty()) {
            return relaxed.first().toDomain()
        }
        return null
    }

    suspend fun getLatestUnreadLink(): SavedLink? {
        return savedLinkDao.getLatestUnreadLink()?.toDomain()
    }

    /**
     * Unified metadata extraction and persistence pipeline for a single link.
     * Deduplicates in-flight requests, bounds concurrency with a Semaphore, and merges fields
     * non-destructively so user titles, notes, collections, and previously extracted fields are preserved.
     *
     * @return true if extraction completed or was skipped safely; false if a transient/retriable error occurred.
     */
    suspend fun fetchMetadataNow(linkId: Long, isManualRetry: Boolean = false): Boolean {
        if (!inFlightIds.add(linkId)) {
            // Already being fetched by another coroutine/worker
            return true
        }

        try {
            return extractionSemaphore.withPermit {
                val initialLink = savedLinkDao.getEntityById(linkId) ?: return@withPermit true

                // Avoid re-fetching already complete records unless explicitly retried
                if (!isManualRetry && initialLink.metadataStatus == MetadataStatus.SUCCESS &&
                    !initialLink.previewImageUrl.isNullOrBlank() &&
                    JsoupMetadataExtractor.isMeaningfulTitle(initialLink.title, initialLink.domain)
                ) {
                    return@withPermit true
                }

                savedLinkDao.updateMetadataStatus(linkId, MetadataStatus.FETCHING)

                val result = JsoupMetadataExtractor.extract(initialLink.originalUrl)

                // Re-read latest entity from DB so concurrent user edits (notes, title, collection, read/archive) are never lost
                val currentLink = savedLinkDao.getEntityById(linkId) ?: return@withPermit true

                if (result.isSuccess) {
                    val meta = result.getOrThrow()

                    val userHasCustomTitle = currentLink.title.isNotBlank() &&
                        currentLink.title != currentLink.domain &&
                        !currentLink.title.equals("www.${currentLink.domain}", ignoreCase = true) &&
                        !currentLink.title.startsWith("http://", ignoreCase = true) &&
                        !currentLink.title.startsWith("https://", ignoreCase = true)

                    val resolvedTitle: String = when {
                        userHasCustomTitle -> currentLink.title
                        JsoupMetadataExtractor.isMeaningfulTitle(meta.title, currentLink.domain) -> meta.title ?: currentLink.domain
                        currentLink.title.isNotBlank() -> currentLink.title
                        else -> currentLink.domain
                    }

                    val resolvedDescription = if (!meta.description.isNullOrBlank()) {
                        meta.description
                    } else {
                        currentLink.description
                    }

                    val resolvedSiteName = if (!meta.siteName.isNullOrBlank() && meta.siteName != currentLink.domain) {
                        meta.siteName
                    } else {
                        currentLink.siteName ?: meta.siteName
                    }

                    val defaultFavicon = "https://${currentLink.domain}/favicon.ico"
                    val resolvedFavicon = when {
                        !meta.faviconUrl.isNullOrBlank() && meta.faviconUrl != defaultFavicon -> meta.faviconUrl
                        !currentLink.faviconUrl.isNullOrBlank() -> currentLink.faviconUrl
                        else -> meta.faviconUrl
                    }

                    val resolvedPreviewImage = if (!meta.previewImageUrl.isNullOrBlank()) {
                        meta.previewImageUrl
                    } else {
                        currentLink.previewImageUrl
                    }

                    val resolvedContentType = if (meta.contentType != ContentType.WEBSITE) {
                        meta.contentType
                    } else {
                        currentLink.contentType
                    }

                    val hasUsefulTitle = JsoupMetadataExtractor.isMeaningfulTitle(resolvedTitle, currentLink.domain)
                    val hasRichContent = !resolvedPreviewImage.isNullOrBlank() || !resolvedDescription.isNullOrBlank()

                    val status = when {
                        hasUsefulTitle && hasRichContent -> MetadataStatus.SUCCESS
                        hasUsefulTitle || hasRichContent -> MetadataStatus.PARTIAL
                        else -> MetadataStatus.FAILED
                    }

                    savedLinkDao.updateLink(
                        currentLink.copy(
                            title = resolvedTitle,
                            description = resolvedDescription,
                            siteName = resolvedSiteName,
                            faviconUrl = resolvedFavicon,
                            previewImageUrl = resolvedPreviewImage,
                            contentType = resolvedContentType,
                            metadataStatus = status,
                            lastFetchedAt = System.currentTimeMillis(),
                            updatedAt = System.currentTimeMillis()
                        )
                    )

                    // Pre-warm Coil disk cache for instant, offline-ready rendering
                    if (appContext != null) {
                        try {
                            val imageLoader = coil.Coil.imageLoader(appContext)
                            resolvedPreviewImage?.let { imgUrl ->
                                imageLoader.enqueue(
                                    coil.request.ImageRequest.Builder(appContext)
                                        .data(imgUrl)
                                        .diskCacheKey(imgUrl)
                                        .build()
                                )
                            }
                            resolvedFavicon?.let { favUrl ->
                                imageLoader.enqueue(
                                    coil.request.ImageRequest.Builder(appContext)
                                        .data(favUrl)
                                        .diskCacheKey(favUrl)
                                        .build()
                                )
                            }
                        } catch (_: Exception) {
                            // Non-blocking pre-warm safeguard
                        }
                    }

                    true
                } else {
                    val error = result.exceptionOrNull()
                    val statusCode = (error as? MetadataFetchException)?.httpStatusCode
                        ?: (error?.cause as? HttpStatusException)?.statusCode
                        ?: (error as? HttpStatusException)?.statusCode

                    val isTransientNetworkError = isTransientNetworkError(error)
                    val isPermanentHttpRestriction = statusCode in listOf(401, 403, 404, 410, 451)

                    // Preserve any existing partial metadata if present
                    val hasExistingUsefulMetadata = JsoupMetadataExtractor.isMeaningfulTitle(currentLink.title, currentLink.domain) ||
                        !currentLink.previewImageUrl.isNullOrBlank() ||
                        !currentLink.description.isNullOrBlank()

                    when {
                        isTransientNetworkError -> {
                            // Keep PENDING on offline/DNS/timeout without burning permanent failure retries
                            savedLinkDao.updateLink(
                                currentLink.copy(
                                    metadataStatus = if (hasExistingUsefulMetadata) MetadataStatus.PARTIAL else MetadataStatus.PENDING,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                            false
                        }
                        isPermanentHttpRestriction -> {
                            // Avoid endless retries on 404 or 403 authentication walls
                            savedLinkDao.updateLink(
                                currentLink.copy(
                                    retryCount = maxOf(currentLink.retryCount + 1, 3),
                                    metadataStatus = if (hasExistingUsefulMetadata) MetadataStatus.PARTIAL else MetadataStatus.FAILED,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                            true
                        }
                        else -> {
                            // HTTP 429, 5xx, or parse error: bounded retry
                            val baseRetry = if (isManualRetry && currentLink.retryCount >= 3) 2 else currentLink.retryCount
                            val newRetry = baseRetry + 1
                            val nextStatus = when {
                                newRetry >= 3 && hasExistingUsefulMetadata -> MetadataStatus.PARTIAL
                                newRetry >= 3 -> MetadataStatus.FAILED
                                else -> MetadataStatus.PENDING
                            }
                            savedLinkDao.updateLink(
                                currentLink.copy(
                                    retryCount = newRetry,
                                    metadataStatus = nextStatus,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                            newRetry >= 3
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            return false
        } finally {
            inFlightIds.remove(linkId)
        }
    }

    /**
     * Drains all pending links in bounded-concurrency batches, looping if new links were saved
     * while the current batch was executing.
     *
     * @return true if all pending links resolved cleanly; false if any link encountered a transient failure needing WorkManager backoff.
     */
    suspend fun syncPendingLinks(): Boolean {
        var allClean = true
        val processedInRun = mutableSetOf<Long>()

        val fetchSemaphore = kotlinx.coroutines.sync.Semaphore(4)
        while (true) {
            val pending = savedLinkDao.getPendingLinks()
                .filter { it.id !in processedInRun }

            if (pending.isEmpty()) break

            processedInRun.addAll(pending.map { it.id })

            val results = coroutineScope {
                pending.map { link ->
                    async {
                        fetchSemaphore.acquire()
                        try {
                            fetchMetadataNow(link.id, isManualRetry = false)
                        } finally {
                            fetchSemaphore.release()
                        }
                    }
                }.awaitAll()
            }

            if (results.any { !it }) {
                allClean = false
            }
        }

        return allClean
    }

    /**
     * Triggered by manual Pull-to-Refresh: retries eligible PENDING, PARTIAL, and FAILED links concurrently
     * with bounded concurrency to prevent socket/memory exhaustion on large queues.
     */
    suspend fun retryPendingAndFailedFetches() {
        val linksToRetry = savedLinkDao.getLinksNeedingEnrichment()
        if (linksToRetry.isEmpty()) return

        val fetchSemaphore = kotlinx.coroutines.sync.Semaphore(4)
        coroutineScope {
            linksToRetry.map { link ->
                async {
                    fetchSemaphore.acquire()
                    try {
                        fetchMetadataNow(link.id, isManualRetry = true)
                    } finally {
                        fetchSemaphore.release()
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun retrySingleLink(linkId: Long) {
        val current = savedLinkDao.getEntityById(linkId) ?: return
        savedLinkDao.updateLink(
            current.copy(
                metadataStatus = MetadataStatus.PENDING,
                updatedAt = nowMs()
            )
        )
        appContext?.let { MetadataSyncWorker.enqueue(it) }
        fetchMetadataNow(linkId, isManualRetry = true)
    }

    private fun isTransientNetworkError(error: Throwable?): Boolean {
        var curr: Throwable? = error
        while (curr != null) {
            if (curr is UnknownHostException ||
                curr is SocketTimeoutException ||
                curr is ConnectException
            ) {
                return true
            }
            if (curr is IOException && curr !is HttpStatusException) {
                return true
            }
            curr = curr.cause
        }
        return false
    }

    suspend fun updateLink(link: SavedLink) {
        val existing = savedLinkDao.getEntityById(link.id)
        val entity = SavedLinkEntity(
            id = link.id,
            originalUrl = link.originalUrl,
            normalizedUrl = link.normalizedUrl,
            title = link.title,
            description = link.description ?: existing?.description,
            siteName = link.siteName ?: existing?.siteName,
            domain = link.domain,
            faviconUrl = link.faviconUrl ?: existing?.faviconUrl,
            previewImageUrl = link.previewImageUrl ?: existing?.previewImageUrl,
            contentType = link.contentType,
            personalNote = link.personalNote,
            collectionId = link.collectionId ?: existing?.collectionId,
            reminderAt = link.reminderAt ?: existing?.reminderAt,
            lastNudgedAt = link.lastNudgedAt ?: existing?.lastNudgedAt,
            nudgeCount = link.nudgeCount,
            nudgeDismissed = link.nudgeDismissed,
            isRead = link.isRead,
            isArchived = link.isArchived,
            metadataStatus = link.metadataStatus,
            retryCount = link.retryCount,
            lastFetchedAt = link.lastFetchedAt ?: existing?.lastFetchedAt,
            createdAt = link.createdAt,
            updatedAt = nowMs()
        )
        savedLinkDao.updateLink(entity)
        if (link.collectionIds.isNotEmpty()) {
            setLinkCollections(link.id, link.collectionIds)
        }
    }

    suspend fun deleteLink(id: Long) {
        val existing = savedLinkDao.getEntityById(id)
        savedLinkDao.deleteLink(id)
        if (existing != null && existing.normalizedUrl.isNotBlank()) {
            intelligenceDao?.upsertSyncTombstone(
                com.laterbox.app.data.local.entity.SyncTombstoneEntity(
                    entityType = "saved_link",
                    entityId = savedLinkEntityId(existing.normalizedUrl, existing.domain),
                    deletedAtMs = nowMs(),
                    payloadJson = org.json.JSONObject().put("normalizedUrl", existing.normalizedUrl).toString()
                )
            )
        }
    }

    suspend fun deleteLinks(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val idList = ids.toList()
        val existingList = savedLinkDao.getEntitiesByIds(idList)
        savedLinkDao.deleteLinks(idList)
        val ts = nowMs()
        val tombstones = existingList
            .filter { it.normalizedUrl.isNotBlank() }
            .map { existing ->
                com.laterbox.app.data.local.entity.SyncTombstoneEntity(
                    entityType = "saved_link",
                    entityId = savedLinkEntityId(existing.normalizedUrl, existing.domain),
                    deletedAtMs = ts,
                    payloadJson = org.json.JSONObject().put("normalizedUrl", existing.normalizedUrl).toString()
                )
            }
        if (tombstones.isNotEmpty()) {
            intelligenceDao?.upsertSyncTombstones(tombstones)
        }
    }

    suspend fun restoreLink(link: SavedLink) {
        val existing = savedLinkDao.getEntityById(link.id)
        if (existing == null) {
            val ts = nowMs()
            val entity = SavedLinkEntity(
                id = link.id,
                originalUrl = link.originalUrl,
                normalizedUrl = link.normalizedUrl,
                title = link.title,
                description = link.description,
                siteName = link.siteName,
                domain = link.domain,
                faviconUrl = link.faviconUrl,
                previewImageUrl = link.previewImageUrl,
                contentType = link.contentType,
                personalNote = link.personalNote,
                collectionId = link.collectionId,
                reminderAt = link.reminderAt,
                lastNudgedAt = link.lastNudgedAt,
                nudgeCount = link.nudgeCount,
                nudgeDismissed = link.nudgeDismissed,
                isRead = link.isRead,
                isArchived = link.isArchived,
                metadataStatus = link.metadataStatus,
                retryCount = link.retryCount,
                lastFetchedAt = link.lastFetchedAt,
                createdAt = link.createdAt,
                updatedAt = ts
            )
            savedLinkDao.insertLink(entity)
            if (link.normalizedUrl.isNotBlank()) {
                intelligenceDao?.deleteSyncTombstone(
                    "saved_link",
                    savedLinkEntityId(link.normalizedUrl, link.domain)
                )
            }
            for (colId in link.collectionIds) {
                savedLinkDao.insertLinkCollectionCrossRef(
                    com.laterbox.app.data.local.entity.LinkCollectionCrossRef(link.id, colId)
                )
            }
        }
    }

    private fun savedLinkEntityId(normalizedUrl: String, domain: String): String {
        val safeKey = normalizedUrl.hashCode().toUInt().toString(16) + ":" + domain.take(40)
        return "link:$safeKey"
    }

    suspend fun toggleLinkCollection(linkId: Long, collectionId: Long) {
        val currentIds = savedLinkDao.getCollectionIdsForLink(linkId)
        if (currentIds.contains(collectionId)) {
            savedLinkDao.deleteLinkCollectionCrossRef(linkId, collectionId)
        } else {
            savedLinkDao.insertLinkCollectionCrossRef(
                com.laterbox.app.data.local.entity.LinkCollectionCrossRef(linkId, collectionId)
            )
            runCatching {
                val link = savedLinkDao.getLinkById(linkId).first()?.toDomain()
                if (link != null) {
                    val colName = link.collectionNames.firstOrNull()
                    intelligenceSignalLogger?.logLinkCollectionAdded(link, colName)
                }
            }
        }
    }

    suspend fun addLinkToCollection(linkId: Long, collectionId: Long) {
        val currentIds = savedLinkDao.getCollectionIdsForLink(linkId)
        if (!currentIds.contains(collectionId)) {
            savedLinkDao.insertLinkCollectionCrossRef(
                com.laterbox.app.data.local.entity.LinkCollectionCrossRef(linkId, collectionId)
            )
            val entity = savedLinkDao.getEntityById(linkId)
            if (entity != null && entity.collectionId == null) {
                savedLinkDao.updateLink(entity.copy(collectionId = collectionId, updatedAt = nowMs()))
            }
            runCatching {
                val link = savedLinkDao.getLinkById(linkId).first()?.toDomain()
                if (link != null) {
                    val colName = link.collectionNames.firstOrNull()
                    intelligenceSignalLogger?.logLinkCollectionAdded(link, colName)
                }
            }
        }
    }

    suspend fun setLinkCollections(linkId: Long, collectionIds: List<Long>) {
        savedLinkDao.deleteLinkCollectionCrossRefsForLink(linkId)
        for (colId in collectionIds) {
            savedLinkDao.insertLinkCollectionCrossRef(
                com.laterbox.app.data.local.entity.LinkCollectionCrossRef(linkId, colId)
            )
        }
    }

    suspend fun setArchived(id: Long, isArchived: Boolean) {
        savedLinkDao.setArchived(id, isArchived, updatedAt = nowMs())
    }

    suspend fun setArchivedBatch(ids: Collection<Long>, isArchived: Boolean) {
        if (ids.isEmpty()) return
        savedLinkDao.setArchivedBatch(ids.toList(), isArchived, updatedAt = nowMs())
    }

    suspend fun archiveAllReadInboxLinks(): List<Long> {
        val readIds = savedLinkDao.getReadInboxLinkIds()
        if (readIds.isNotEmpty()) {
            savedLinkDao.setArchivedBatch(readIds, true, updatedAt = nowMs())
        }
        return readIds
    }

    suspend fun seedStarterGuideIfMissing(): Long? {
        val guideUrl = com.laterbox.app.data.reader.ArticleContentExtractor.STARTER_GUIDE_URL
        val normalized = UrlNormalizer.normalize(guideUrl)
        if (savedLinkDao.findLinkByNormalizedUrl(normalized) != null) return null
        val now = nowMs()
        val entity = SavedLinkEntity(
            originalUrl = guideUrl,
            normalizedUrl = normalized,
            title = "Welcome to Laterbox: Read Offline, Organize & Remember",
            description = "Learn how to save links from any app, read distraction-free offline, inspect media, and schedule calm reminders.",
            siteName = "Laterbox Guide",
            domain = "example.com",
            contentType = ContentType.ARTICLE,
            personalNote = "Tip: Tap 'Read in Laterbox' for distraction-free reading, or long-press cards for batch triage.",
            isRead = false,
            isArchived = false,
            metadataStatus = MetadataStatus.SUCCESS,
            lastFetchedAt = now,
            createdAt = now,
            updatedAt = now
        )
        return runCatching { savedLinkDao.insertLink(entity) }.getOrNull()
    }

    suspend fun setRead(id: Long, isRead: Boolean) {
        savedLinkDao.setRead(id, isRead)
        if (isRead) {
            runCatching {
                savedLinkDao.getLinkById(id).first()?.toDomain()?.let { link ->
                    intelligenceSignalLogger?.logLinkRead(link)
                }
            }
        }
    }

    suspend fun setReadBatch(ids: Collection<Long>, isRead: Boolean) {
        if (ids.isEmpty()) return
        savedLinkDao.setReadBatch(ids.toList(), isRead)
        if (isRead && intelligenceSignalLogger != null) {
            runCatching {
                ids.take(10).forEach { id ->
                    savedLinkDao.getLinkById(id).first()?.toDomain()?.let { link ->
                        intelligenceSignalLogger?.logLinkRead(link)
                    }
                }
            }
        }
    }

    private fun SavedLinkWithCollection.toDomain(): SavedLink {
        val colNames = collections.map { it.name }
        val colIds = collections.map { it.id }
        return SavedLink(
            id = link.id,
            originalUrl = link.originalUrl,
            normalizedUrl = link.normalizedUrl,
            title = link.title,
            description = link.description,
            siteName = link.siteName,
            domain = link.domain,
            faviconUrl = link.faviconUrl,
            previewImageUrl = link.previewImageUrl,
            contentType = link.contentType,
            personalNote = link.personalNote,
            collectionId = colIds.firstOrNull(),
            collectionName = colNames.firstOrNull(),
            collectionIds = colIds,
            collectionNames = colNames,
            reminderAt = link.reminderAt,
            lastNudgedAt = link.lastNudgedAt,
            nudgeCount = link.nudgeCount,
            nudgeDismissed = link.nudgeDismissed,
            isRead = link.isRead,
            isArchived = link.isArchived,
            metadataStatus = link.metadataStatus,
            retryCount = link.retryCount,
            lastFetchedAt = link.lastFetchedAt,
            createdAt = link.createdAt,
            updatedAt = link.updatedAt
        )
    }
}
