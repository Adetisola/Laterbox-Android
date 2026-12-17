package com.laterbox.app.remoteconfig

import com.laterbox.app.ai.RemoteCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

sealed class RemoteConfigFetchOutcome {
    data class Updated(
        val rawJson: String,
        val snapshot: RemoteConfigSnapshot,
        val etag: String?,
        val serverCacheStatus: String? = null,
        val serverCacheAgeSec: Int? = null,
        val backendOrigin: String? = null,
    ) : RemoteConfigFetchOutcome()

    data class NotModified(
        val etag: String?,
        val serverCacheStatus: String? = null,
        val serverCacheAgeSec: Int? = null,
        val backendOrigin: String? = null,
    ) : RemoteConfigFetchOutcome()

    data class Failed(
        val message: String,
        val statusCode: Int? = null,
        val retryable: Boolean = true,
    ) : RemoteConfigFetchOutcome()
}

class RemoteConfigClient(
    private val okHttpClient: OkHttpClient,
    private val baseUrlProvider: suspend () -> String,
    private val appCheckTokenProvider: suspend (forceRefresh: Boolean) -> String?,
    private val clientVersionCode: Int,
    private val clientVersionName: String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val authHeaderProvider: (suspend (forceRefresh: Boolean) -> Pair<String, String>?)? = null,
) {
    private suspend fun resolveAuthHeader(forceRefresh: Boolean): Pair<String, String>? =
        com.laterbox.app.auth.LaterboxBackendAuthProvider.resolveAuthHeader(
            forceRefresh, authHeaderProvider, appCheckTokenProvider
        )

    suspend fun fetchPublishedConfig(
        cachedEtag: String?,
        forceRefresh: Boolean = false,
    ): RemoteConfigFetchOutcome {
        return try {
            val baseUrl = baseUrlProvider().trim().trimEnd('/')
            val parsedBase = baseUrl.toHttpUrlOrNull()
                ?: return RemoteConfigFetchOutcome.Failed("Invalid backend base URL", retryable = false)

            val urlBuilder = parsedBase.newBuilder()
                .addPathSegments("config/v1/published")
                .addQueryParameter("versionCode", clientVersionCode.toString())
                .addQueryParameter("versionName", clientVersionName)
                .addQueryParameter("capabilities", RemoteCapabilities.declaredCapabilitiesCsv())
            if (forceRefresh) {
                urlBuilder.addQueryParameter("refresh", "true")
            }
            val url = urlBuilder.build()

            val authHeader = resolveAuthHeader(false)
            val firstAttempt = executeRequest(
                url = url,
                authHeader = authHeader,
                cachedEtag = if (forceRefresh) null else cachedEtag,
                forceRefresh = forceRefresh,
            )

            // Retry once with force-refreshed credential on 401 (or 403 when not guest-restricted)
            val isGuestRestricted403 = firstAttempt is RemoteConfigFetchOutcome.Failed &&
                firstAttempt.statusCode == 403 &&
                authHeader?.first == com.laterbox.app.auth.LaterboxBackendAuthProvider.HEADER_GUEST_AUTH
            if (firstAttempt is RemoteConfigFetchOutcome.Failed &&
                (firstAttempt.statusCode == 401 || (firstAttempt.statusCode == 403 && !isGuestRestricted403))
            ) {
                val refreshedHeader = resolveAuthHeader(true)
                if (refreshedHeader != null && refreshedHeader != authHeader) {
                    return executeRequest(
                        url = url,
                        authHeader = refreshedHeader,
                        cachedEtag = if (forceRefresh) null else cachedEtag,
                        forceRefresh = forceRefresh,
                    )
                }
            }

            firstAttempt
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            RemoteConfigFetchOutcome.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    private val streamOkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .readTimeout(35, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * Opens a lightweight foreground SSE push stream (`GET /config/v1/stream`) that emits
     * `config_version` / `config_updated` revision events in <500ms after a Control Centre publish.
     * Returns true if the stream connected cleanly (and ended normally or was server-closed),
     * or false if the endpoint was unreachable/unsupported so callers can back off gracefully.
     */
    suspend fun streamConfigUpdates(
        lastKnownRevision: Int?,
        onConnected: () -> Unit = {},
        onRevisionEvent: suspend (Int) -> Unit,
    ): Boolean = withContext(ioDispatcher) {
        val baseUrl = baseUrlProvider().trim().trimEnd('/')
        val parsedBase = baseUrl.toHttpUrlOrNull() ?: return@withContext false
        val urlBuilder = parsedBase.newBuilder()
            .addPathSegments("config/v1/stream")
        if (lastKnownRevision != null && lastKnownRevision >= 0) {
            urlBuilder.addQueryParameter("lastRevision", lastKnownRevision.toString())
        }
        val url = urlBuilder.build()

        val authHeader = runCatching { resolveAuthHeader(false) }.getOrNull()
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
        if (authHeader != null && authHeader.second.isNotBlank()) {
            requestBuilder.header(authHeader.first, authHeader.second)
        }

        val call = streamOkHttpClient.newCall(requestBuilder.build())
        val currentJob = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
        val cancelHandle = currentJob?.invokeOnCompletion {
            runCatching { call.cancel() }
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext false
                }
                val body = response.body ?: return@withContext false
                onConnected()
                val reader = body.charStream().buffered()
                var eventName = ""
                val dataBuf = StringBuilder()
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith(":") -> Unit // SSE keepalive comment
                        line.startsWith("event:") -> eventName = line.substring(6).trim()
                        line.startsWith("data:") -> {
                            if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                            dataBuf.append(line.substring(5).trim())
                        }
                        line.isEmpty() -> {
                            if (dataBuf.isNotEmpty() &&
                                (eventName == "config_version" || eventName == "config_updated")
                            ) {
                                val rev = runCatching {
                                    org.json.JSONObject(dataBuf.toString()).optInt("revision", -1)
                                }.getOrDefault(-1)
                                if (rev >= 0) {
                                    onRevisionEvent(rev)
                                }
                            }
                            eventName = ""
                            dataBuf.setLength(0)
                        }
                    }
                }
                true
            }
        } catch (ce: CancellationException) {
            runCatching { call.cancel() }
            throw ce
        } catch (_: Throwable) {
            false
        } finally {
            cancelHandle?.dispose()
        }
    }

    private suspend fun executeRequest(
        url: okhttp3.HttpUrl,
        authHeader: Pair<String, String>?,
        cachedEtag: String?,
        forceRefresh: Boolean,
    ): RemoteConfigFetchOutcome = withContext(ioDispatcher) {
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
        if (forceRefresh) {
            requestBuilder.header("Cache-Control", "no-cache")
        }
        if (authHeader != null && authHeader.second.isNotBlank()) {
            requestBuilder.header(authHeader.first, authHeader.second)
        }
        if (!cachedEtag.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", cachedEtag)
        }

        try {
            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val responseEtag = response.header("ETag")?.trim()?.takeIf { it.isNotEmpty() }
                val serverCacheStatus = response.header("X-Laterbox-Config-Cache")
                    ?.trim()
                    ?.lowercase()
                    ?.takeIf { it.isNotEmpty() }
                val serverCacheAgeSec = response.header("X-Laterbox-Config-Cache-Age-Sec")
                    ?.trim()
                    ?.toIntOrNull()
                    ?.coerceAtLeast(0)
                val baseOrigin = "${url.scheme}://${url.host}" + if (
                    (url.scheme == "https" && url.port != 443) ||
                    (url.scheme == "http" && url.port != 80)
                ) ":${url.port}" else ""

                if (response.code == 304) {
                    return@withContext RemoteConfigFetchOutcome.NotModified(
                        etag = responseEtag ?: cachedEtag,
                        serverCacheStatus = serverCacheStatus,
                        serverCacheAgeSec = serverCacheAgeSec,
                        backendOrigin = baseOrigin,
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext RemoteConfigFetchOutcome.Failed(
                        message = "HTTP ${response.code}",
                        statusCode = response.code,
                        retryable = response.code >= 500 || response.code == 429,
                    )
                }

                val body = response.body?.string().orEmpty()
                val now = clockMs()
                when (
                    val parsed = RemoteConfigValidator.parseAndValidate(
                        rawJson = body,
                        clientVersionCode = clientVersionCode,
                        source = RemoteConfigSource.NETWORK,
                        etag = responseEtag,
                        fetchedAtEpochMs = now,
                        nowEpochMs = now,
                        enforceExpiry = true,
                        backendBaseUrl = baseOrigin,
                    )
                ) {
                    is RemoteConfigParseResult.Valid -> RemoteConfigFetchOutcome.Updated(
                        rawJson = body,
                        snapshot = parsed.snapshot,
                        etag = responseEtag,
                        serverCacheStatus = serverCacheStatus,
                        serverCacheAgeSec = serverCacheAgeSec,
                        backendOrigin = baseOrigin,
                    )
                    is RemoteConfigParseResult.Rejected -> RemoteConfigFetchOutcome.Failed(
                        message = "Invalid remote configuration payload: ${parsed.reason}",
                        statusCode = response.code,
                        retryable = false,
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            RemoteConfigFetchOutcome.Failed(ioe.message ?: "Network I/O failure")
        }
    }
}
