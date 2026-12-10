package com.laterbox.app.reminders.intelligence

import android.content.Context
import com.laterbox.app.BuildConfig
import com.laterbox.app.reminders.NotificationCategory
import com.laterbox.app.reminders.NotificationTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

enum class NotificationTelemetryOutcome(val wireName: String) {
    EVALUATED("evaluated"),
    SCHEDULED("scheduled"),
    POSTED("posted"),
    OPENED("opened"),
    DISMISSED("dismissed"),
    ACTIONED("actioned"),
    SUPPRESSED("suppressed"),
}

data class NotificationTelemetryEvent(
    val eventId: String = UUID.randomUUID().toString(),
    val installId: String,
    val versionCode: Int = BuildConfig.VERSION_CODE,
    val domain: String,
    val category: String,
    val tier: Int,
    val outcome: String,
    val suppressionReason: String? = null,
    val actionType: String? = null,
    val relevanceScore: Double? = null,
    val fatigueScore: Double? = null,
    val localHour: Int? = null,
    val explanation: String = "",
    val timestampMs: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("eventId", eventId)
        put("installId", installId)
        put("versionCode", versionCode)
        put("domain", domain)
        put("category", category)
        put("tier", tier)
        put("outcome", outcome)
        suppressionReason?.let { put("suppressionReason", it) }
        actionType?.let { put("actionType", it) }
        relevanceScore?.let { put("relevanceScore", it.coerceIn(0.0, 1.0)) }
        fatigueScore?.let { put("fatigueScore", it.coerceIn(0.0, 1.0)) }
        localHour?.takeIf { it in 0..23 }?.let { put("localHour", it) }
        if (explanation.isNotBlank()) {
            put("explanation", explanation.take(160))
        }
        put("timestampMs", timestampMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): NotificationTelemetryEvent? {
            val eventId = obj.optString("eventId", "").trim()
            val installId = obj.optString("installId", "").trim()
            val domain = obj.optString("domain", "").trim()
            val category = obj.optString("category", "").trim()
            val tier = obj.optInt("tier", -1)
            val outcome = obj.optString("outcome", "").trim()
            val ts = obj.optLong("timestampMs", 0L)
            if (eventId.length < 4 || installId.length < 4) return null
            if (domain !in NotificationTelemetryClient.ALLOWED_DOMAINS || outcome !in NotificationTelemetryClient.ALLOWED_OUTCOMES || tier !in 1..3) return null
            if (category.length < 2 || ts < NotificationTelemetryClient.MIN_TIMESTAMP_MS || ts > NotificationTelemetryClient.MAX_TIMESTAMP_MS) return null
            val supp = obj.optString("suppressionReason", "").trim().takeIf {
                it.isNotEmpty() && it in NotificationTelemetryClient.ALLOWED_SUPPRESSION_REASONS
            }
            val action = obj.optString("actionType", "").trim().takeIf {
                it.isNotEmpty() && it in NotificationTelemetryClient.ALLOWED_ACTION_TYPES
            }
            val rel = if (obj.has("relevanceScore") && !obj.isNull("relevanceScore")) {
                obj.optDouble("relevanceScore", Double.NaN).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
            } else {
                null
            }
            val fat = if (obj.has("fatigueScore") && !obj.isNull("fatigueScore")) {
                obj.optDouble("fatigueScore", Double.NaN).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
            } else {
                null
            }
            val hour = if (obj.has("localHour") && !obj.isNull("localHour")) {
                obj.optInt("localHour", -1).takeIf { it in 0..23 }
            } else {
                null
            }
            return NotificationTelemetryEvent(
                eventId = eventId.take(96),
                installId = installId.take(96),
                versionCode = obj.optInt("versionCode", 0).coerceIn(0, 1_000_000),
                domain = domain,
                category = category.take(48),
                tier = tier,
                outcome = outcome,
                suppressionReason = supp,
                actionType = action,
                relevanceScore = rel,
                fatigueScore = fat,
                localHour = hour,
                explanation = obj.optString("explanation", "").take(160),
                timestampMs = ts,
            )
        }
    }
}

/**
 * Privacy-safe telemetry client for `/notifications/v1/events`.
 *
 * Uses only a pseudonymous `installId` and machine-readable reason/score metadata (never titles,
 * URLs, or message bodies), respects `analyticsCollectionEnabled`, persists an offline queue
 * across process death, and flushes in bounded batches of up to 50 events without blocking
 * notification delivery.
 */
class NotificationTelemetryClient(
    appContext: Context,
    private val okHttpClient: OkHttpClient,
    private val baseUrlProvider: suspend () -> String,
    private val authHeaderProvider: suspend (forceRefresh: Boolean) -> Pair<String, String>?,
    private val installIdProvider: suspend () -> String,
    private val remoteCollectionEnabledProvider: (() -> Boolean)? = null,
    private val remoteCollectionFlow: StateFlow<Boolean>? = null,
    private val versionCode: Int = BuildConfig.VERSION_CODE,
    private val autoDispatchOnRecord: Boolean = true,
    private val batchFlushDelayMs: Long = 0L,
    private val batchFlushThreshold: Int = 15,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueMutex = Mutex()
    private val flushMutex = Mutex()
    private val flushScheduleLock = Any()

    @Volatile
    private var remoteCollectionEnabled: Boolean =
        remoteCollectionFlow?.value ?: remoteCollectionEnabledProvider?.invoke() ?: true

    @Volatile
    private var serverPausedUntilMs: Long = 0L

    @Volatile
    private var transientBackoffUntilMs: Long = 0L

    @Volatile
    private var consecutiveTransientFailures: Int = 0

    private var scheduledFlushJob: Job? = null

    private val enabled: Boolean
        get() = remoteCollectionEnabled &&
            (remoteCollectionEnabledProvider?.invoke() ?: true) &&
            clockMs() >= serverPausedUntilMs

    private sealed interface DispatchResult {
        data class Accepted(val pausedByServer: Boolean = false) : DispatchResult
        data class DropPermanent(val statusCode: Int, val reason: String) : DispatchResult
        data class RetryLater(val isRateLimited: Boolean = false) : DispatchResult
    }

    init {
        if (remoteCollectionFlow != null) {
            scope.launch {
                remoteCollectionFlow.collect { allowed ->
                    val wasAllowed = remoteCollectionEnabled
                    remoteCollectionEnabled = allowed
                    if (!allowed) {
                        cancelScheduledFlush()
                    } else if (!wasAllowed) {
                        serverPausedUntilMs = 0L
                        transientBackoffUntilMs = 0L
                        consecutiveTransientFailures = 0
                        if (enabled && autoDispatchOnRecord) {
                            flushOfflineQueue()
                        }
                    }
                }
            }
        }
    }

    fun recordAsync(
        category: NotificationCategory,
        outcome: NotificationTelemetryOutcome,
        suppressionReason: String? = null,
        actionType: String? = null,
        relevanceScore: Double? = null,
        fatigueScore: Double? = null,
        localHour: Int? = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
        explanation: String = "",
        timestampMs: Long = clockMs(),
        eventId: String = UUID.randomUUID().toString(),
    ) {
        if (!enabled) return
        scope.launch {
            recordNow(
                category = category,
                outcome = outcome,
                suppressionReason = suppressionReason,
                actionType = actionType,
                relevanceScore = relevanceScore,
                fatigueScore = fatigueScore,
                localHour = localHour,
                explanation = explanation,
                timestampMs = timestampMs,
                eventId = eventId,
            )
        }
    }

    suspend fun recordNow(
        category: NotificationCategory,
        outcome: NotificationTelemetryOutcome,
        suppressionReason: String? = null,
        actionType: String? = null,
        relevanceScore: Double? = null,
        fatigueScore: Double? = null,
        localHour: Int? = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
        explanation: String = "",
        timestampMs: Long = clockMs(),
        eventId: String = UUID.randomUUID().toString(),
    ) {
        if (!enabled) return
        val rawInstallId = runCatching { installIdProvider().trim() }.getOrDefault("")
        val installId = rawInstallId.takeIf { it.length >= 4 } ?: getOrCreateFallbackInstallId()
        val safeTs = timestampMs.coerceIn(MIN_TIMESTAMP_MS, MAX_TIMESTAMP_MS)
        val mappedReason = if (outcome == NotificationTelemetryOutcome.SUPPRESSED) {
            mapSuppressionReason(suppressionReason)
        } else {
            suppressionReason?.let { mapSuppressionReasonOrNull(it) }
        }
        val mappedActionType = actionType?.trim()?.lowercase()?.takeIf { it in ALLOWED_ACTION_TYPES }
        val safeExplanation = explanation
            .replace(UNSAFE_MARKUP_REGEX, "")
            .trim()
            .take(160)
        val record = NotificationTelemetryEvent(
            eventId = eventId.trim().ifBlank { UUID.randomUUID().toString() }.take(96),
            installId = installId.take(96),
            versionCode = versionCode.coerceIn(0, 1_000_000),
            domain = domainFor(category),
            category = categoryWireName(category),
            tier = tierNumber(category.tier),
            outcome = outcome.wireName,
            suppressionReason = mappedReason,
            actionType = mappedActionType,
            relevanceScore = relevanceScore?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0),
            fatigueScore = fatigueScore?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0),
            localHour = localHour?.takeIf { it in 0..23 },
            explanation = safeExplanation,
            timestampMs = safeTs,
        )
        val queuedCount = enqueueOffline(record)
        if (autoDispatchOnRecord && enabled && queuedCount > 0) {
            if (batchFlushDelayMs <= 0L || queuedCount >= batchFlushThreshold.coerceAtLeast(1)) {
                cancelScheduledFlush()
                flushOfflineQueue()
            } else {
                scheduleDebouncedFlush(batchFlushDelayMs)
            }
        }
    }

    fun flushAsync() {
        cancelScheduledFlush()
        if (!enabled) return
        scope.launch {
            flushOfflineQueue()
        }
    }

    private fun scheduleDebouncedFlush(delayMs: Long) {
        if (!enabled) return
        val safeDelayMs = delayMs.coerceAtLeast(1L)
        synchronized(flushScheduleLock) {
            if (scheduledFlushJob?.isActive == true) {
                return
            }
            scheduledFlushJob = scope.launch {
                val selfJob = coroutineContext[Job]
                delay(safeDelayMs)
                synchronized(flushScheduleLock) {
                    if (scheduledFlushJob === selfJob) {
                        scheduledFlushJob = null
                    }
                }
                if (enabled) {
                    flushOfflineQueue()
                }
            }
        }
    }

    private fun cancelScheduledFlush() {
        synchronized(flushScheduleLock) {
            scheduledFlushJob?.cancel()
            scheduledFlushJob = null
        }
    }

    private fun recordTransientBackoff(isRateLimited: Boolean) {
        consecutiveTransientFailures += 1
        val idx = (consecutiveTransientFailures - 1).coerceIn(0, TRANSIENT_BACKOFF_MS.lastIndex)
        var backoffMs = TRANSIENT_BACKOFF_MS[idx]
        if (isRateLimited) {
            backoffMs = maxOf(backoffMs, RATE_LIMIT_BACKOFF_MS)
        }
        transientBackoffUntilMs = clockMs() + backoffMs
    }

    suspend fun flushOfflineQueue() = flushMutex.withLock {
        if (!enabled) return@withLock
        while (enabled) {
            if (clockMs() < transientBackoffUntilMs) break
            val batch = queueMutex.withLock {
                loadQueueUnlocked().take(MAX_BATCH_SIZE)
            }
            if (batch.isEmpty()) break
            when (val result = sendBatch(batch)) {
                is DispatchResult.Accepted -> {
                    consecutiveTransientFailures = 0
                    transientBackoffUntilMs = 0L
                    val sentIds = batch.map { it.eventId }.toSet()
                    queueMutex.withLock {
                        val remaining = loadQueueUnlocked().filterNot { it.eventId in sentIds }
                        saveQueueUnlocked(remaining)
                    }
                    if (result.pausedByServer) {
                        serverPausedUntilMs = clockMs() + SERVER_PAUSE_BACKOFF_MS
                        break
                    }
                }
                is DispatchResult.DropPermanent -> {
                    if (batch.size == 1) {
                        val droppedIds = setOf(batch.first().eventId)
                        queueMutex.withLock {
                            val remaining = loadQueueUnlocked().filterNot { it.eventId in droppedIds }
                            saveQueueUnlocked(remaining)
                        }
                    } else {
                        val settledIds = mutableSetOf<String>()
                        var transientFailure: DispatchResult.RetryLater? = null
                        var paused = false
                        for (item in batch) {
                            when (val singleResult = sendBatch(listOf(item))) {
                                is DispatchResult.Accepted -> {
                                    consecutiveTransientFailures = 0
                                    transientBackoffUntilMs = 0L
                                    settledIds += item.eventId
                                    if (singleResult.pausedByServer) {
                                        paused = true
                                        break
                                    }
                                }
                                is DispatchResult.DropPermanent -> {
                                    settledIds += item.eventId
                                }
                                is DispatchResult.RetryLater -> {
                                    transientFailure = singleResult
                                    break
                                }
                            }
                        }
                        if (settledIds.isNotEmpty()) {
                            queueMutex.withLock {
                                val remaining = loadQueueUnlocked().filterNot { it.eventId in settledIds }
                                saveQueueUnlocked(remaining)
                            }
                        }
                        if (paused) {
                            serverPausedUntilMs = clockMs() + SERVER_PAUSE_BACKOFF_MS
                            break
                        }
                        if (transientFailure != null) {
                            recordTransientBackoff(isRateLimited = transientFailure.isRateLimited)
                            break
                        }
                    }
                }
                is DispatchResult.RetryLater -> {
                    recordTransientBackoff(isRateLimited = result.isRateLimited)
                    break
                }
            }
        }
    }

    internal suspend fun queuedCountForTest(): Int = queueMutex.withLock { loadQueueUnlocked().size }

    internal suspend fun clearQueueForTest() = queueMutex.withLock {
        cancelScheduledFlush()
        prefs.edit().remove(KEY_OFFLINE_QUEUE).apply()
    }

    private suspend fun enqueueOffline(record: NotificationTelemetryEvent): Int = queueMutex.withLock {
        if (!enabled) return@withLock 0
        val list = loadQueueUnlocked().toMutableList()
        if (list.any { it.eventId == record.eventId }) return@withLock list.size
        list.add(record)
        while (list.size > MAX_QUEUE_SIZE) {
            list.removeAt(0)
        }
        saveQueueUnlocked(list)
        list.size
    }

    private fun loadQueueUnlocked(): List<NotificationTelemetryEvent> {
        val raw = prefs.getString(KEY_OFFLINE_QUEUE, null)?.takeIf { it.isNotBlank() } ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                NotificationTelemetryEvent.fromJson(obj)?.let { add(it) }
            }
        }
    }

    private fun saveQueueUnlocked(items: List<NotificationTelemetryEvent>) {
        if (items.isEmpty()) {
            prefs.edit().remove(KEY_OFFLINE_QUEUE).apply()
            return
        }
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_OFFLINE_QUEUE, arr.toString()).apply()
    }

    private suspend fun sendBatch(events: List<NotificationTelemetryEvent>): DispatchResult {
        if (events.isEmpty() || !enabled) return DispatchResult.RetryLater()
        val baseUrl = runCatching { baseUrlProvider() }.getOrNull()?.trim()?.trimEnd('/') ?: return DispatchResult.RetryLater()
        val parsedBase = baseUrl.toHttpUrlOrNull() ?: return DispatchResult.RetryLater()
        val url = parsedBase.newBuilder()
            .addPathSegments("notifications/v1/events")
            .build()

        val eventsArray = JSONArray().apply {
            events.take(MAX_BATCH_SIZE).forEach { put(it.toJson()) }
        }
        val payload = JSONObject().put("events", eventsArray).toString()

        var authHeader = runCatching { authHeaderProvider(false) }.getOrNull()
        for (attempt in 0..1) {
            val requestBuilder = Request.Builder()
                .url(url)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
            if (authHeader != null && authHeader.second.isNotBlank()) {
                requestBuilder.header(authHeader.first, authHeader.second)
            }
            try {
                okHttpClient.newCall(requestBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                        val paused = raw.isNotBlank() &&
                            runCatching { JSONObject(raw).optBoolean("paused", false) }.getOrDefault(false)
                        if (paused) {
                            serverPausedUntilMs = clockMs() + SERVER_PAUSE_BACKOFF_MS
                        }
                        return DispatchResult.Accepted(pausedByServer = paused)
                    }
                    val isGuestRestricted403 = resp.code == 403 &&
                        authHeader?.first == com.laterbox.app.auth.LaterboxBackendAuthProvider.HEADER_GUEST_AUTH
                    if ((resp.code == 401 || (resp.code == 403 && !isGuestRestricted403)) && attempt == 0) {
                        val refreshed = runCatching { authHeaderProvider(true) }.getOrNull()
                        if (refreshed != null && refreshed != authHeader) {
                            authHeader = refreshed
                            return@use
                        }
                    }
                    return when {
                        resp.code == 400 || resp.code == 422 ->
                            DispatchResult.DropPermanent(resp.code, "schema_rejected")
                        else -> DispatchResult.RetryLater(isRateLimited = resp.code == 429)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                return DispatchResult.RetryLater()
            }
        }
        return DispatchResult.RetryLater()
    }

    private fun getOrCreateFallbackInstallId(): String {
        val existing = prefs.getString(KEY_FALLBACK_INSTALL_ID, null)?.trim()
        if (!existing.isNullOrBlank() && existing.length >= 4) return existing
        val fresh = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_FALLBACK_INSTALL_ID, fresh).apply()
        return fresh
    }

    companion object {
        private const val PREFS_NAME = "laterbox_notif_telemetry_prefs"
        private const val KEY_OFFLINE_QUEUE = "offline_notif_events_v1"
        private const val KEY_FALLBACK_INSTALL_ID = "fallback_install_id"
        private const val MAX_QUEUE_SIZE = 200
        const val MAX_BATCH_SIZE = 50
        private const val SERVER_PAUSE_BACKOFF_MS = 5 * 60_000L
        private const val RATE_LIMIT_BACKOFF_MS = 5 * 60_000L
        private val TRANSIENT_BACKOFF_MS = longArrayOf(30_000L, 120_000L, 300_000L, 900_000L)
        internal const val MIN_TIMESTAMP_MS = 1_600_000_000_000L
        internal const val MAX_TIMESTAMP_MS = 4_102_444_800_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val UNSAFE_MARKUP_REGEX = Regex("<\\s*/?\\s*(script|iframe|object|embed|svg|html|style)\\b", RegexOption.IGNORE_CASE)

        val ALLOWED_DOMAINS = setOf("movies_tv", "inbox", "collections", "downloads", "reminders", "system")
        val ALLOWED_OUTCOMES = setOf("evaluated", "scheduled", "posted", "opened", "dismissed", "actioned", "suppressed")
        val ALLOWED_ACTION_TYPES = setOf(
            "body_tap",
            "play",
            "open_title",
            "add_to_watchlist",
            "remind_later",
            "remind_when_available",
            "open_link",
            "not_interested",
            "explicit_dismiss",
            "system_dismiss",
        )
        val ALLOWED_SUPPRESSION_REASONS = setOf(
            "fatigue_cap",
            "daily_cap",
            "category_daily_cap",
            "spacing_cooldown",
            "category_spacing_cooldown",
            "global_anti_burst",
            "entity_cooldown",
            "quiet_hours",
            "low_relevance",
            "already_completed",
            "muted_or_hidden",
            "permission_denied",
            "os_permission_denied",
            "channel_disabled",
            "user_toggle_disabled",
            "admin_disabled",
            "missing_push_token",
            "global_paused",
            "feature_disabled",
            "domain_disabled",
            "timing_deferred",
            "duplicate_recent",
            "stale_candidate",
            "candidate_expired",
            "none",
        )

        fun domainFor(category: NotificationCategory): String = when (category) {
            NotificationCategory.MOVIES_CONTINUE_WATCHING,
            NotificationCategory.MOVIES_NEW_SEASON,
            NotificationCategory.MOVIES_WATCHLIST,
            NotificationCategory.MOVIES_DISCOVERY -> "movies_tv"
            NotificationCategory.SMART_DIGEST,
            NotificationCategory.CONTEXTUAL_SUMMARY,
            NotificationCategory.HELPFUL_TIP -> "inbox"
            NotificationCategory.EXTRACTION_FAILURE,
            NotificationCategory.DOWNLOAD_FAILURE,
            NotificationCategory.FOREGROUND_PROGRESS -> "downloads"
            NotificationCategory.MANUAL_LINK_REMINDER,
            NotificationCategory.MOVIE_VIEWING_REMINDER -> "reminders"
            NotificationCategory.APP_HEALTH -> "system"
        }

        fun categoryWireName(category: NotificationCategory): String = when (category) {
            NotificationCategory.MANUAL_LINK_REMINDER -> "manual_link_reminder"
            NotificationCategory.MOVIE_VIEWING_REMINDER -> "movie_viewing_reminder"
            NotificationCategory.EXTRACTION_FAILURE -> "extraction_failure"
            NotificationCategory.DOWNLOAD_FAILURE -> "download_failure"
            NotificationCategory.APP_HEALTH -> "app_health"
            NotificationCategory.FOREGROUND_PROGRESS -> "foreground_progress"
            NotificationCategory.SMART_DIGEST -> "inbox_smart_digest"
            NotificationCategory.CONTEXTUAL_SUMMARY -> "inbox_contextual_summary"
            NotificationCategory.HELPFUL_TIP -> "inbox_helpful_tip"
            NotificationCategory.MOVIES_CONTINUE_WATCHING -> "movies_resume"
            NotificationCategory.MOVIES_NEW_SEASON -> "movies_new_season"
            NotificationCategory.MOVIES_WATCHLIST -> "movies_watchlist_nudge"
            NotificationCategory.MOVIES_DISCOVERY -> "movies_discovery"
        }

        fun tierNumber(tier: NotificationTier): Int = when (tier) {
            NotificationTier.COMMITMENT -> 1
            NotificationTier.OPERATIONAL -> 2
            NotificationTier.SUGGESTION -> 3
        }

        fun mapSuppressionReasonOrNull(raw: String?): String? {
            val clean = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            if (clean in ALLOWED_SUPPRESSION_REASONS) return clean
            return when (clean) {
                "toggle_disabled" -> "feature_disabled"
                "wakeup_burst_cap", "swipe_backoff" -> "fatigue_cap"
                "category_cooldown", "health_cooldown" -> "entity_cooldown"
                else -> "none"
            }
        }

        fun mapSuppressionReason(raw: String?): String = mapSuppressionReasonOrNull(raw) ?: "low_relevance"
    }
}
