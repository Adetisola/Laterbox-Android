package com.laterbox.app.intelligence

import com.laterbox.app.auth.LaterboxBackendAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class EiClientHttpException(
    val statusCode: Int,
    override val message: String
) : IOException("HTTP $statusCode: $message")

/**
 * HTTP client for Laterbox Experience Intelligence 2.0 `/ei/v2/` endpoints.
 */
class LaterboxEiClient(
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val baseUrlProvider: suspend () -> String,
    private val authHeaderProvider: suspend (forceRefresh: Boolean) -> Pair<String, String>?,
    private val extraHeadersProvider: suspend (forceRefresh: Boolean) -> Map<String, String> = { emptyMap() }
) {

    suspend fun pushSignalBatch(
        deviceId: String,
        events: List<EiSignalEventPayload>,
        refreshProfile: Boolean = true,
        seedProfile: CloudUserProfileDto? = null
    ): Result<SignalBatchPushResultDto> {
        val body = JSONObject().apply {
            put("deviceId", deviceId.take(128))
            put("events", JSONArray().apply { events.take(200).forEach { put(it.toJson()) } })
            put("refreshProfile", refreshProfile)
            if (seedProfile != null) put("seedProfile", seedProfile.toJson())
        }
        return postJson("ei/v2/signals/batch", body) { obj ->
            SignalBatchPushResultDto(
                scopeKey = obj.optString("scopeKey", ""),
                acceptedCount = obj.optInt("acceptedCount", 0),
                deduplicatedCount = obj.optInt("deduplicatedCount", 0),
                profileVersion = obj.optInt("profileVersion", 1),
                synthesizedWithCloudModel = obj.optBoolean("synthesizedWithCloudModel", false),
                profile = obj.optJSONObject("profile")?.let { CloudUserProfileDto.fromJson(it) }
            )
        }
    }

    suspend fun getUnderstandingProfile(): Result<CloudUserProfileDto?> {
        return getJson("ei/v2/understanding/profile") { obj ->
            val exists = obj.optBoolean("exists", false)
            if (!exists) null else obj.optJSONObject("profile")?.let { CloudUserProfileDto.fromJson(it) }
        }
    }

    suspend fun refreshUnderstanding(
        forceCloudSynthesis: Boolean = false,
        seedProfile: CloudUserProfileDto? = null
    ): Result<CloudUserProfileDto?> {
        val body = JSONObject().apply {
            put("forceCloudSynthesis", forceCloudSynthesis)
            if (seedProfile != null) put("seedProfile", seedProfile.toJson())
        }
        return postJson("ei/v2/understanding/refresh", body) { obj ->
            obj.optJSONObject("profile")?.let { CloudUserProfileDto.fromJson(it) }
        }
    }

    // -------------------------------------------------------------------------
    // Experience Intelligence 3.0 (/ei/v3/*)
    // -------------------------------------------------------------------------

    suspend fun ingestSignalsV3(
        deviceId: String,
        sessionId: String = "",
        clientConsentState: Boolean? = null,
        events: List<EiV3EventPayload>
    ): Result<IngestBatchResultV3Dto> {
        val body = JSONObject().apply {
            put("deviceId", deviceId.take(128))
            put("sessionId", sessionId.take(128))
            put("schemaVersion", EI_V3_SCHEMA_VERSION)
            clientConsentState?.let { put("clientConsentState", it) }
            put("events", JSONArray().apply { events.take(250).forEach { put(it.toJson()) } })
        }
        return postJson("ei/v3/ingest", body) { obj ->
            IngestBatchResultV3Dto.fromJson(obj)
        }
    }

    suspend fun getUnderstandingV3(): Result<UnderstandingResponseV3Dto> {
        return getJson("ei/v3/understanding") { obj ->
            UnderstandingResponseV3Dto.fromJson(obj)
        }
    }

    suspend fun refreshUnderstandingV3(
        forceCloudSynthesis: Boolean = false,
        reconstructionMode: String = "incremental"
    ): Result<UnderstandingResponseV3Dto> {
        val body = JSONObject().apply {
            put("forceCloudSynthesis", forceCloudSynthesis)
            put("reconstructionMode", if (reconstructionMode == "deep") "deep" else "incremental")
        }
        return postJson("ei/v3/understanding/refresh", body) { obj ->
            UnderstandingResponseV3Dto.fromJson(obj)
        }
    }

    suspend fun composeHomepageV3(
        surfaceKey: String = "movies_home",
        sessionId: String = "",
        refresh: Boolean = false,
        watchHistoryKeys: List<String> = emptyList(),
        completedKeys: List<String> = emptyList(),
        watchlistKeys: List<String> = emptyList(),
        hiddenKeys: List<String> = emptyList(),
        mutedKeys: List<String> = emptyList(),
        recentSearchHints: List<String> = emptyList()
    ): Result<ComposeResponseV3Dto> {
        val body = JSONObject().apply {
            put("surfaceKey", surfaceKey.take(64))
            put("sessionId", sessionId.take(128))
            put("refresh", refresh)
            put("watchHistoryKeys", JSONArray(watchHistoryKeys.take(200)))
            put("completedKeys", JSONArray(completedKeys.take(200)))
            put("watchlistKeys", JSONArray(watchlistKeys.take(200)))
            put("hiddenKeys", JSONArray(hiddenKeys.take(200)))
            put("mutedKeys", JSONArray(mutedKeys.take(200)))
            put("recentSearchHints", JSONArray(recentSearchHints.take(12)))
        }
        return postJson("ei/v3/compose", body) { obj ->
            ComposeResponseV3Dto.fromJson(obj)
                ?: throw IllegalStateException("Malformed EI v3 composition payload")
        }
    }

    suspend fun pushFeedbackV3(events: List<FeedbackEventV3Dto>): Result<FeedbackBatchResultV3Dto> {
        if (events.isEmpty()) return Result.success(FeedbackBatchResultV3Dto())
        val body = JSONObject().apply {
            put("events", JSONArray().apply { events.take(200).forEach { put(it.toJson()) } })
        }
        return postJson("ei/v3/feedback", body) { obj ->
            FeedbackBatchResultV3Dto.fromJson(obj)
        }
    }

    suspend fun resolveCatalogBatchV3(keys: List<String>): Result<Map<String, HomepageRailItemV3Dto>> {
        val clean = keys.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(40)
        if (clean.isEmpty()) return Result.success(emptyMap())
        val body = JSONObject().apply {
            put("keys", JSONArray(clean))
        }
        return postJson("ei/v3/catalog/resolve", body) { obj ->
            val itemsObj = obj.optJSONObject("items") ?: return@postJson emptyMap()
            buildMap {
                val iter = itemsObj.keys()
                while (iter.hasNext()) {
                    val k = iter.next()
                    itemsObj.optJSONObject(k)?.let { HomepageRailItemV3Dto.fromJson(it) }?.let { dto ->
                        put(k, dto)
                    }
                }
            }
        }
    }

    suspend fun analyzeMedia(
        items: List<JSONObject>,
        forceRefresh: Boolean = false,
        useCloudEnrichment: Boolean = true
    ): Result<List<MediaContentProfileDto>> {
        if (items.isEmpty()) return Result.success(emptyList())
        val body = JSONObject().apply {
            put("items", JSONArray().apply { items.take(25).forEach { put(it) } })
            put("forceRefresh", forceRefresh)
            put("useCloudEnrichment", useCloudEnrichment)
        }
        return postJson("ei/v2/media/analyze", body) { obj ->
            val arr = obj.optJSONArray("profiles") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { MediaContentProfileDto.fromJson(it) }?.let(::add)
                }
            }
        }
    }

    suspend fun getRecommendations(
        candidates: List<JSONObject>,
        watchHistoryKeys: List<String>,
        watchlistKeys: List<String>,
        hiddenKeys: List<String>,
        mutedKeys: List<String>,
        sessionExposureCounts: Map<String, Int>,
        surfaceKey: String = "movies_home",
        useCloudModels: Boolean = true,
        seedProfile: CloudUserProfileDto? = null,
        completedKeys: List<String>? = null
    ): Result<RecommendationV2ResponseDto> {
        if (candidates.isEmpty()) {
            return Result.failure(IllegalArgumentException("No candidates provided"))
        }
        val body = JSONObject().apply {
            put("candidates", JSONArray().apply { candidates.take(160).forEach { put(it) } })
            put("watchHistoryKeys", JSONArray(watchHistoryKeys.take(200)))
            if (completedKeys != null) {
                put("completedKeys", JSONArray(completedKeys.take(200)))
            }
            put("watchlistKeys", JSONArray(watchlistKeys.take(200)))
            put("hiddenKeys", JSONArray(hiddenKeys.take(200)))
            put("mutedKeys", JSONArray(mutedKeys.take(200)))
            put("sessionExposureCounts", JSONObject().apply {
                sessionExposureCounts.forEach { (k, v) -> put(k, v) }
            })
            put("surfaceKey", surfaceKey.take(64))
            put("useCloudModels", useCloudModels)
            if (seedProfile != null) put("seedProfile", seedProfile.toJson())
        }
        return postJson("ei/v2/recommendations", body) { obj ->
            RecommendationV2ResponseDto.fromJson(obj)
        }
    }

    suspend fun pushSync(
        deviceId: String,
        clientProfileVersion: Int,
        items: List<SyncEntityEnvelopeDto>,
        events: List<EiSignalEventPayload> = emptyList(),
        localProfileSnapshot: CloudUserProfileDto? = null,
        operationId: String = ""
    ): Result<AccountSyncPushResultDto> {
        val body = JSONObject().apply {
            put("deviceId", deviceId.take(128))
            put("clientProfileVersion", clientProfileVersion.coerceAtLeast(0))
            if (operationId.isNotBlank()) put("operationId", operationId.take(128))
            put("items", JSONArray().apply { items.take(500).forEach { put(it.toJson()) } })
            put("events", JSONArray().apply { events.take(200).forEach { put(it.toJson()) } })
            if (localProfileSnapshot != null) put("localProfileSnapshot", localProfileSnapshot.toJson())
        }
        return postJson("ei/v2/sync/push", body) { obj ->
            AccountSyncPushResultDto(
                scopeKey = obj.optString("scopeKey", ""),
                serverCursorMs = obj.optLong("serverCursorMs", 0L),
                appliedItems = obj.optInt("appliedItems", 0),
                acceptedSignals = obj.optInt("acceptedSignals", 0),
                profileVersion = obj.optInt("profileVersion", 1),
                profile = obj.optJSONObject("profile")?.let { CloudUserProfileDto.fromJson(it) }
            )
        }
    }

    suspend fun pullSync(
        sinceMs: Long = 0L,
        limit: Int = 400,
        cursorToken: String? = null
    ): Result<AccountSyncPullResultDto> {
        val params = buildMap {
            put("sinceMs", sinceMs.coerceAtLeast(0L).toString())
            put("limit", limit.coerceIn(1, 500).toString())
            if (!cursorToken.isNullOrBlank()) {
                put("cursorToken", cursorToken)
            }
        }
        return getJson(
            path = "ei/v2/sync/pull",
            queryParams = params
        ) { obj ->
            val itemsArr = obj.optJSONArray("items")
            val items = buildList {
                if (itemsArr != null) {
                    for (i in 0 until itemsArr.length()) {
                        itemsArr.optJSONObject(i)?.let { SyncEntityEnvelopeDto.fromJson(it) }?.let(::add)
                    }
                }
            }
            val nextToken = if (obj.has("nextCursorToken") && !obj.isNull("nextCursorToken")) {
                obj.optString("nextCursorToken", "").takeIf { it.isNotBlank() }
            } else {
                null
            }
            AccountSyncPullResultDto(
                scopeKey = obj.optString("scopeKey", ""),
                serverCursorMs = obj.optLong("serverCursorMs", 0L),
                nextCursorToken = nextToken,
                profileVersion = obj.optInt("profileVersion", 1),
                profile = obj.optJSONObject("profile")?.let { CloudUserProfileDto.fromJson(it) },
                items = items,
                hasMore = obj.optBoolean("hasMore", false)
            )
        }
    }

    suspend fun linkGuest(
        guestToken: String,
        deviceId: String
    ): Result<CloudUserProfileDto?> {
        val cleanGuest = guestToken.trim()
        if (cleanGuest.isEmpty()) {
            return Result.failure(IllegalArgumentException("Missing guest token"))
        }
        val body = JSONObject().apply {
            put("deviceId", deviceId.take(128))
        }
        return postJson(
            path = "ei/v2/sync/link-guest",
            body = body,
            additionalHeaders = mapOf(HEADER_GUEST_LINK_TOKEN to cleanGuest)
        ) { obj ->
            obj.optJSONObject("profile")?.let { CloudUserProfileDto.fromJson(it) }
        }
    }

    suspend fun getConsentV3(): Result<Pair<Boolean, Boolean>> {
        return getJson("ei/v3/consent") { obj ->
            val consent = obj.optBoolean("cloudPersonalizationConsent", true)
            val explicitlySet = obj.optBoolean("consentExplicitlySet", false)
            consent to explicitlySet
        }
    }

    suspend fun setConsentV3(
        enabled: Boolean,
        consentSource: String = "android_settings",
        invalidateSnapshot: Boolean = !enabled
    ): Result<Boolean> {
        val body = JSONObject().apply {
            put("cloudPersonalizationConsent", enabled)
            put("consentSource", consentSource.take(64))
            put("invalidateSnapshot", invalidateSnapshot)
        }
        return postJson("ei/v3/consent", body) { obj ->
            val state = obj.optJSONObject("consent")
            state?.optBoolean("cloudPersonalizationConsent", enabled) ?: enabled
        }
    }

    suspend fun deleteAccountDataV3(): Result<Boolean> {
        return executeJsonRequest(
            method = "DELETE",
            path = "ei/v3/account/data",
            queryParams = emptyMap(),
            body = null,
            additionalHeaders = emptyMap()
        ) { obj ->
            obj.optBoolean("deleted", true) ||
                obj.optString("status", "").equals("COMPLETED", ignoreCase = true)
        }
    }

    suspend fun deleteAccountData(): Result<Boolean> {
        val v3Res = deleteAccountDataV3()
        val v3Err = v3Res.exceptionOrNull()
        val isV3Missing = v3Err is EiClientHttpException && (v3Err.statusCode == 404 || v3Err.statusCode == 410)
        if (v3Res.isFailure && !isV3Missing) {
            return v3Res
        }
        val v2Res = executeJsonRequest(
            method = "DELETE",
            path = "ei/v2/account/data",
            queryParams = emptyMap(),
            body = null,
            additionalHeaders = emptyMap()
        ) { obj ->
            obj.optBoolean("deleted", true)
        }
        return if (v3Res.isSuccess) v3Res else v2Res
    }

    suspend fun getAssistantContext(
        personalContextEnabled: Boolean,
        remoteIntelligenceEnabled: Boolean = true,
        intentHint: String = "",
        maxItems: Int = 8
    ): Result<AssistantEiContextDto> {
        val body = JSONObject().apply {
            put("personalContextEnabled", personalContextEnabled)
            put("remoteIntelligenceEnabled", remoteIntelligenceEnabled)
            put("intentHint", intentHint.take(200))
            put("maxItems", maxItems.coerceIn(1, 20))
        }
        return postJson("ei/v2/assistant/context", body) { obj ->
            fun parseArr(key: String): List<String> {
                val arr = obj.optJSONArray(key) ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
            }
            AssistantEiContextDto(
                permitted = obj.optBoolean("permitted", false),
                scopeKey = obj.optString("scopeKey", ""),
                summaryBlock = obj.optString("summaryBlock", ""),
                interests = parseArr("interests"),
                tonalAndNarrativeCues = parseArr("tonalAndNarrativeCues"),
                explicitLikes = parseArr("explicitLikes"),
                explicitDislikes = parseArr("explicitDislikes"),
                profileVersion = obj.optInt("profileVersion", 0)
            )
        }
    }

    private suspend fun <T> getJson(
        path: String,
        queryParams: Map<String, String> = emptyMap(),
        parser: (JSONObject) -> T
    ): Result<T> = executeJsonRequest(
        method = "GET",
        path = path,
        queryParams = queryParams,
        body = null,
        additionalHeaders = emptyMap(),
        parser = parser
    )

    private suspend fun <T> postJson(
        path: String,
        body: JSONObject,
        additionalHeaders: Map<String, String> = emptyMap(),
        parser: (JSONObject) -> T
    ): Result<T> = executeJsonRequest(
        method = "POST",
        path = path,
        queryParams = emptyMap(),
        body = body,
        additionalHeaders = additionalHeaders,
        parser = parser
    )

    private suspend fun <T> executeJsonRequest(
        method: String,
        path: String,
        queryParams: Map<String, String>,
        body: JSONObject?,
        additionalHeaders: Map<String, String>,
        parser: (JSONObject) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim().trimEnd('/')
        val parsedBase = base.toHttpUrlOrNull()
            ?: return@withContext Result.failure(IllegalStateException("Invalid backend base URL"))
        val urlBuilder = parsedBase.newBuilder().addPathSegments(path)
        for ((k, v) in queryParams) {
            urlBuilder.addQueryParameter(k, v)
        }
        val url = urlBuilder.build()

        suspend fun runOnce(forceRefresh: Boolean): RawResponse {
            val authHeader = runCatching { authHeaderProvider(forceRefresh) }.getOrNull()
            val extraHeaders = runCatching { extraHeadersProvider(forceRefresh) }.getOrDefault(emptyMap())
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
            if (authHeader != null && authHeader.second.isNotBlank()) {
                reqBuilder.header(authHeader.first, authHeader.second)
            }
            for ((k, v) in extraHeaders) {
                if (k.isNotBlank() && v.isNotBlank()) reqBuilder.header(k, v)
            }
            for ((k, v) in additionalHeaders) {
                if (k.isNotBlank() && v.isNotBlank()) reqBuilder.header(k, v)
            }
            when (method) {
                "GET" -> reqBuilder.get()
                "DELETE" -> reqBuilder.delete()
                else -> {
                    val jsonStr = body?.toString() ?: "{}"
                    reqBuilder.post(jsonStr.toRequestBody(JSON_MEDIA_TYPE))
                        .header("Content-Type", "application/json")
                }
            }
            val call = okHttpClient.newCall(reqBuilder.build())
            return try {
                kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                    cont.invokeOnCancellation { runCatching { call.cancel() } }
                    call.enqueue(object : okhttp3.Callback {
                        override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                            if (cont.isActive) {
                                cont.resumeWith(
                                    Result.success(
                                        RawResponse(
                                            code = 0,
                                            body = e.message.orEmpty(),
                                            isGuestAuth = false,
                                            error = e
                                        )
                                    )
                                )
                            }
                        }

                        override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                            try {
                                response.use { resp ->
                                    val raw = RawResponse(
                                        code = resp.code,
                                        body = resp.body?.string().orEmpty(),
                                        isGuestAuth = authHeader?.first == LaterboxBackendAuthProvider.HEADER_GUEST_AUTH
                                    )
                                    if (cont.isActive) {
                                        cont.resumeWith(Result.success(raw))
                                    }
                                }
                            } catch (t: Throwable) {
                                if (cont.isActive) {
                                    cont.resumeWith(
                                        Result.success(
                                            RawResponse(code = 0, body = t.message.orEmpty(), isGuestAuth = false, error = t)
                                        )
                                    )
                                }
                            }
                        }
                    })
                }
            } catch (ce: CancellationException) {
                runCatching { call.cancel() }
                throw ce
            } catch (t: Throwable) {
                RawResponse(code = 0, body = t.message.orEmpty(), isGuestAuth = false, error = t)
            }
        }

        var attempt = runOnce(false)
        val isGuestRestricted403 = attempt.code == 403 && attempt.isGuestAuth
        if (attempt.code == 401 || (attempt.code == 403 && !isGuestRestricted403)) {
            attempt = runOnce(true)
        }
        if (attempt.code !in 200..299) {
            val err = attempt.error ?: EiClientHttpException(attempt.code, attempt.body.take(200))
            return@withContext Result.failure(err)
        }
        return@withContext runCatching {
            val obj = if (attempt.body.isBlank()) JSONObject() else JSONObject(attempt.body)
            parser(obj)
        }
    }

    private data class RawResponse(
        val code: Int,
        val body: String,
        val isGuestAuth: Boolean,
        val error: Throwable? = null
    )

    companion object {
        const val HEADER_USER_TOKEN = "X-Laterbox-User-Token"
        const val HEADER_GUEST_LINK_TOKEN = "X-Laterbox-Guest-Token"
        const val HEADER_INSTALL_ID = "X-Laterbox-Install-Id"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
