package com.laterbox.app.update

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.Keep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Distinct possible outcomes when checking for application updates.
 */
@Keep
sealed class UpdateCheckResult {
    @Keep data class UpdateAvailable(val updateInfo: AppUpdateInfo) : UpdateCheckResult()
    @Keep data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    @Keep data class NetworkError(val message: String, val cause: Throwable? = null) : UpdateCheckResult()
    @Keep data class ApiError(val statusCode: Int, val message: String) : UpdateCheckResult()
    @Keep data class AuthError(val statusCode: Int, val message: String) : UpdateCheckResult()
    @Keep data class RateLimited(val retryAfterSeconds: Int?, val message: String) : UpdateCheckResult()
    @Keep data class InvalidRelease(val message: String) : UpdateCheckResult()
    @Keep data class NoCompatibleApk(val releaseVersion: String, val deviceAbis: List<String>) : UpdateCheckResult()

    val isUpdateAvailable: Boolean
        get() = this is UpdateAvailable

    val updateInfoOrNull: AppUpdateInfo?
        get() = (this as? UpdateAvailable)?.updateInfo
}

/**
 * Checks for published updates via Laterbox's authenticated backend update endpoint
 * (`/updates/laterbox/latest`) so both public and private GitHub repositories are
 * supported securely without embedding GitHub credentials in the Android app.
 * Also preserves compatibility with direct release/manifest JSON payloads in tests.
 */
object GitHubUpdateChecker {

    private const val TAG = "GitHubUpdateChecker"
    private const val REPO_BASE_URL = "https://github.com/Adetisola/Laterbox/releases"
    const val DEFAULT_BACKEND_UPDATE_PATH = "/updates/laterbox/latest"

    fun buildBackendUpdateUrl(
        baseUrl: String = com.laterbox.app.BuildConfig.MOVIEBOX_API_BASE_URL,
        forceRefresh: Boolean = false,
        targetTag: String? = null,
        channel: String = if (com.laterbox.app.BuildConfig.IS_INTERNAL_DEBUG_APP) "internal" else "public",
    ): String {
        val cleanBase = baseUrl.trim()
            .ifBlank { com.laterbox.app.BuildConfig.MOVIEBOX_API_BASE_URL }
            .trim()
            .trimEnd('/')
        val cleanTag = targetTag?.trim()?.takeIf { it.isNotEmpty() }
        val cleanChannel = channel.trim().lowercase()
        val params = buildList {
            if (cleanChannel == "internal") add("channel=internal")
            if (forceRefresh) add("refresh=1")
            if (cleanTag != null) {
                add("tag=${java.net.URLEncoder.encode(cleanTag, "UTF-8")}")
            }
        }
        val path = "$cleanBase$DEFAULT_BACKEND_UPDATE_PATH"
        return if (params.isEmpty()) path else "$path?${params.joinToString("&")}"
    }

    fun buildPublicFallbackUrl(targetTag: String? = null): String {
        val cleanTag = targetTag?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanTag != null) {
            val encoded = java.net.URLEncoder.encode(cleanTag, "UTF-8")
            "https://api.github.com/repos/Adetisola/Laterbox/releases/tags/$encoded"
        } else {
            UpdateNetworkSupport.PUBLIC_RELEASES_LATEST_URL
        }
    }

    private fun extractTargetTagFromUrl(url: String): String? = try {
        val query = java.net.URI(url).rawQuery ?: return null
        query.split('&')
            .firstOrNull { it.startsWith("tag=") }
            ?.substringAfter("tag=")
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    private fun withRefreshQueryIfApplicable(url: String, forceRefresh: Boolean): String {
        if (!forceRefresh) return url
        if (!url.contains(DEFAULT_BACKEND_UPDATE_PATH) || url.contains("refresh=")) return url
        val separator = if (url.contains("?")) "&" else "?"
        return "$url${separator}refresh=1"
    }

    private fun resolveRelativeUrl(baseRequestUrl: String, pathOrUrl: String): String {
        return try {
            URL(URL(baseRequestUrl), pathOrUrl).toString()
        } catch (_: Exception) {
            pathOrUrl
        }
    }

    private data class ParsedErrorBody(
        val code: String?,
        val message: String?,
        val retryAfterSeconds: Int?
    )

    private fun parseErrorBody(rawBody: String?): ParsedErrorBody {
        if (rawBody.isNullOrBlank()) return ParsedErrorBody(null, null, null)
        return try {
            val root = JSONObject(rawBody)
            val detailObj = root.optJSONObject("detail")
            if (detailObj != null) {
                val code = detailObj.optString("code", "").trim().ifBlank { null }
                val message = detailObj.optString("message", "").trim().ifBlank { null }
                val retryAfter = if (detailObj.has("retry_after_seconds")) {
                    detailObj.optInt("retry_after_seconds", -1).takeIf { it > 0 }
                } else {
                    null
                }
                ParsedErrorBody(code, message, retryAfter)
            } else {
                val detailStr = root.optString("detail", "").trim().ifBlank { null }
                val msgStr = root.optString("message", "").trim().ifBlank { null }
                ParsedErrorBody(null, detailStr ?: msgStr, null)
            }
        } catch (_: Exception) {
            ParsedErrorBody(null, rawBody.trim().take(240).ifBlank { null }, null)
        }
    }

    private fun parseRetryAfterSeconds(connection: HttpURLConnection, bodyRetryAfter: Int?): Int? {
        if (bodyRetryAfter != null && bodyRetryAfter > 0) return bodyRetryAfter
        val headerRetry = connection.getHeaderField("Retry-After")?.trim()?.toIntOrNull()
        if (headerRetry != null && headerRetry > 0) return headerRetry
        val resetEpoch = connection.getHeaderField("X-RateLimit-Reset")?.trim()?.toLongOrNull()
        if (resetEpoch != null) {
            val delta = (resetEpoch - (System.currentTimeMillis() / 1000L)).toInt()
            if (delta > 0) return delta
        }
        return null
    }

    private fun readErrorStreamText(connection: HttpURLConnection): String? {
        return try {
            connection.errorStream?.bufferedReader()?.use { it.readText() }
        } catch (_: Exception) {
            null
        }
    }

    data class ReleaseAsset(
        val name: String,
        val downloadUrl: String,
        val size: Long
    )

    data class SelectedApkAsset(
        val asset: ReleaseAsset,
        val targetAbiLabel: String
    )

    /**
     * Inspects device supported ABIs and selects the best matching APK asset from the release.
     */
    fun selectBestApkAsset(
        assets: List<ReleaseAsset>,
        supportedAbis: Array<String> = Build.SUPPORTED_ABIS ?: emptyArray()
    ): SelectedApkAsset? {
        val apkAssets = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apkAssets.isEmpty()) return null

        val is64BitSupported = supportedAbis.any { it.equals("arm64-v8a", ignoreCase = true) }
        val isArm32Supported = supportedAbis.any { it.startsWith("armeabi", ignoreCase = true) }

        // Find candidate APKs
        val arm64Apk = apkAssets.firstOrNull {
            it.name.contains("arm64", ignoreCase = true)
        }
        val arm32Apk = apkAssets.firstOrNull {
            it.name.contains("arm32", ignoreCase = true) || it.name.contains("armeabi-v7a", ignoreCase = true)
        }
        val universalApk = apkAssets.firstOrNull {
            it.name.contains("universal", ignoreCase = true) || it.name.equals("app-release.apk", ignoreCase = true)
        }

        return when {
            // 64-bit device: Prefer ARM64 split -> Universal -> Fallback to any non-conflicting
            is64BitSupported && arm64Apk != null ->
                SelectedApkAsset(arm64Apk, "ARM64 (arm64-v8a)")

            // 32-bit only device (e.g., Galaxy A02s): Prefer ARM32 split -> Universal -> any non-arm64
            !is64BitSupported && isArm32Supported && arm32Apk != null ->
                SelectedApkAsset(arm32Apk, "ARM32 (armeabi-v7a)")

            // Universal fallback
            universalApk != null ->
                SelectedApkAsset(universalApk, "Universal")

            // If 64-bit device and no specific split name matched, accept first available apk
            is64BitSupported ->
                SelectedApkAsset(apkAssets.first(), "Universal")

            // If 32-bit device: only accept non-arm64 APKs; NEVER return an arm64-only APK to a 32-bit device
            else -> {
                val non64Apk = apkAssets.firstOrNull { !it.name.contains("arm64", ignoreCase = true) }
                if (non64Apk != null) {
                    SelectedApkAsset(non64Apk, "Universal")
                } else {
                    // No 32-bit or universal APK available in this release
                    null
                }
            }
        }
    }

    private data class ManifestFetchOutcome(
        val manifest: DeltaManifest? = null,
        val errorDetail: String? = null
    )

    private suspend fun resolveAuthHeader(
        forceRefresh: Boolean,
        authHeaderProvider: (suspend (Boolean) -> Pair<String, String>?)?,
        appCheckTokenProvider: (suspend (Boolean) -> String?)?
    ): Pair<String, String>? {
        authHeaderProvider?.invoke(forceRefresh)?.let { (name, value) ->
            if (name.isNotBlank() && value.isNotBlank()) return name to value
        }
        val appCheckToken = appCheckTokenProvider?.invoke(forceRefresh)?.takeIf { it.isNotBlank() }
        return appCheckToken?.let { com.laterbox.app.auth.LaterboxBackendAuthProvider.HEADER_APP_CHECK to it }
    }

    private suspend fun fetchDeltaManifest(
        manifestAsset: ReleaseAsset,
        appCheckTokenProvider: (suspend (Boolean) -> String?)? = null,
        authHeaderProvider: (suspend (Boolean) -> Pair<String, String>?)? = null
    ): ManifestFetchOutcome {
        var conn: HttpURLConnection? = null
        return try {
            val targetUrl = if (ApkInstallerHelper.isBackendAssetResolverUrl(manifestAsset.downloadUrl)) {
                val resolved = ApkInstallerHelper.resolveSignedAssetDownloadUrl(
                    resolverUrl = manifestAsset.downloadUrl,
                    appCheckTokenProvider = appCheckTokenProvider,
                    authHeaderProvider = authHeaderProvider
                )
                if (resolved.downloadUrl == null) {
                    return ManifestFetchOutcome(
                        errorDetail = resolved.errorMessage ?: "Failed to resolve download URL for delta-manifest.json"
                    )
                }
                resolved.downloadUrl
            } else {
                manifestAsset.downloadUrl
            }
            val url = URL(targetUrl)
            conn = UpdateNetworkSupport.connectionFactory(url).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", "Laterbox-App")
                setRequestProperty("Accept", "application/json")
            }
            val statusCode = conn.responseCode
            if (statusCode in 200..299) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = DeltaManifest.fromJson(text)
                if (parsed != null) {
                    ManifestFetchOutcome(manifest = parsed)
                } else {
                    ManifestFetchOutcome(errorDetail = "delta-manifest.json failed schema validation or JSON parsing")
                }
            } else {
                ManifestFetchOutcome(errorDetail = "delta-manifest.json download returned HTTP $statusCode")
            }
        } catch (e: Exception) {
            ManifestFetchOutcome(errorDetail = "Exception fetching delta-manifest.json: ${e.message ?: e::class.java.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    private const val FALLBACK_CACHE_TTL_MS = 10 * 60 * 1000L
    private const val FALLBACK_FORCE_COOLDOWN_MS = 60 * 1000L

    private data class FallbackCacheEntry(
        val body: UpdateCheckResult,
        val currentVersionName: String,
        val fallbackUrl: String,
        val storedAtMs: Long
    )

    @Volatile
    private var fallbackCache: FallbackCacheEntry? = null

    internal var clock: () -> Long = { System.currentTimeMillis() }

    internal fun resetFallbackCache() {
        fallbackCache = null
    }

    private fun isBackendLatestUrl(url: String): Boolean = try {
        (java.net.URI(url).path ?: "").trimEnd('/').endsWith("/updates/laterbox/latest")
    } catch (_: Exception) {
        false
    }

    private fun isNetworkLevelFailure(cause: Throwable?): Boolean =
        cause is UnknownHostException || cause is ConnectException ||
            cause is java.net.NoRouteToHostException || cause is SocketTimeoutException

    /**
     * Checks the backend first. Only when the backend is unreachable at the network level
     * (DNS / connect / timeout) does it consult the unauthenticated public GitHub Releases API.
     * Auth, rate-limit, API and malformed-data failures never trigger the fallback.
     */
    suspend fun checkForUpdate(
        currentVersionName: String,
        releasesUrl: String = buildBackendUpdateUrl(),
        deviceSupportedAbis: Array<String> = Build.SUPPORTED_ABIS ?: emptyArray(),
        context: Context? = null,
        appCheckTokenProvider: (suspend (Boolean) -> String?)? = null,
        forceRefresh: Boolean = false,
        publicFallbackUrl: String? = UpdateNetworkSupport.PUBLIC_RELEASES_LATEST_URL,
        currentVersionCode: Int = 0,
        authHeaderProvider: (suspend (Boolean) -> Pair<String, String>?)? = null,
    ): UpdateCheckResult {
        val primary = checkForUpdateAt(
            currentVersionName,
            releasesUrl,
            deviceSupportedAbis,
            context,
            appCheckTokenProvider,
            authHeaderProvider,
            forceRefresh,
            currentVersionCode = currentVersionCode,
        )
        val isInternalBackendCheck = com.laterbox.app.BuildConfig.IS_INTERNAL_DEBUG_APP &&
            isBackendLatestUrl(releasesUrl) &&
            publicFallbackUrl == UpdateNetworkSupport.PUBLIC_RELEASES_LATEST_URL
        if (isInternalBackendCheck) {
            val shouldFallback = (primary is UpdateCheckResult.NetworkError && isNetworkLevelFailure(primary.cause)) ||
                (primary is UpdateCheckResult.ApiError && primary.statusCode in listOf(404, 502))
            if (!shouldFallback) {
                return primary
            }
            val debugFallback = checkForDebugUpdate(
                currentVersionName = currentVersionName,
                currentVersionCode = currentVersionCode,
                deviceSupportedAbis = deviceSupportedAbis,
                context = context,
            )
            return if (debugFallback is UpdateCheckResult.UpdateAvailable || debugFallback is UpdateCheckResult.UpToDate) {
                debugFallback
            } else {
                primary
            }
        }
        if (primary !is UpdateCheckResult.NetworkError ||
            publicFallbackUrl == null ||
            !isNetworkLevelFailure(primary.cause) ||
            !isBackendLatestUrl(releasesUrl)
        ) {
            return primary
        }
        val effectiveFallbackUrl = if (publicFallbackUrl == UpdateNetworkSupport.PUBLIC_RELEASES_LATEST_URL) {
            buildPublicFallbackUrl(extractTargetTagFromUrl(releasesUrl))
        } else {
            publicFallbackUrl
        }
        val host = UpdateNetworkSupport.safeHost(releasesUrl)
        Log.w(TAG, "Backend unreachable host=$host cause=${primary.cause?.javaClass?.simpleName}; trying public GitHub release metadata")
        val now = clock()
        val cached = fallbackCache
        if (cached != null &&
            cached.currentVersionName == currentVersionName &&
            cached.fallbackUrl == effectiveFallbackUrl
        ) {
            val age = now - cached.storedAtMs
            val ttl = if (forceRefresh) FALLBACK_FORCE_COOLDOWN_MS else FALLBACK_CACHE_TTL_MS
            if (age in 0 until ttl) return cached.body
        }
        val fallback = checkForUpdateAt(
            currentVersionName,
            effectiveFallbackUrl,
            deviceSupportedAbis,
            context,
            null,
            null,
            false,
            currentVersionCode = currentVersionCode,
        )
        return when (fallback) {
            is UpdateCheckResult.UpdateAvailable, is UpdateCheckResult.UpToDate -> {
                fallbackCache = FallbackCacheEntry(fallback, currentVersionName, effectiveFallbackUrl, now)
                fallback
            }
            is UpdateCheckResult.RateLimited -> fallback
            else -> primary
        }
    }

    suspend fun checkForDebugUpdate(
        currentVersionName: String,
        currentVersionCode: Int,
        deviceSupportedAbis: Array<String> = Build.SUPPORTED_ABIS ?: emptyArray(),
        releaseApiUrl: String = "https://api.github.com/repos/${com.laterbox.app.BuildConfig.DEBUG_UPDATE_REPO.ifBlank { "Adetisola/Laterbox-Dist-Staging" }}/releases?per_page=10",
        expectedPackageName: String = com.laterbox.app.BuildConfig.APPLICATION_ID,
        expectedSignerSha256: String = com.laterbox.app.BuildConfig.EXPECTED_INTERNAL_SIGNER_SHA256,
        context: Context? = null,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val releaseJson = fetchGitHubPublicJson(releaseApiUrl).trim()
            val root = if (releaseJson.startsWith("[")) {
                val releasesArr = org.json.JSONArray(releaseJson)
                var selected: JSONObject? = null
                for (i in 0 until releasesArr.length()) {
                    val candidate = releasesArr.optJSONObject(i) ?: continue
                    if (candidate.optBoolean("draft", false)) continue
                    val assets = candidate.optJSONArray("assets")
                    val hasDebugManifest = assets != null && (0 until assets.length()).any { idx ->
                        assets.optJSONObject(idx)?.optString("name") == "debug-manifest.json"
                    }
                    if (hasDebugManifest) {
                        selected = candidate
                        break
                    }
                    if (selected == null) {
                        selected = candidate
                    }
                }
                selected ?: return@withContext UpdateCheckResult.InvalidRelease("No published staging releases found.")
            } else {
                JSONObject(releaseJson)
            }
            val releasePageUrl = root.optString("html_url", "https://github.com/Adetisola/Laterbox-Dist-Staging/releases")
            val releaseTitle = root.optString("name", root.optString("tag_name", "Laterbox Debug"))
            val assetsArr = root.optJSONArray("assets")
                ?: return@withContext UpdateCheckResult.InvalidRelease("Staging release has no assets.")

            var manifestUrl: String? = null
            var deltaManifestUrl: String? = null
            val parsedAssets = mutableListOf<ReleaseAsset>()
            for (i in 0 until assetsArr.length()) {
                val asset = assetsArr.optJSONObject(i) ?: continue
                val assetName = asset.optString("name").trim()
                val dlUrl = asset.optString("browser_download_url").trim()
                val size = asset.optLong("size", 0L)
                if (assetName.isNotBlank() && dlUrl.isNotBlank()) {
                    parsedAssets.add(ReleaseAsset(assetName, dlUrl, size))
                }
                if (assetName == "debug-manifest.json" && dlUrl.isNotBlank()) {
                    manifestUrl = dlUrl
                } else if (assetName.equals(DeltaManifest.MANIFEST_FILENAME, ignoreCase = true) && dlUrl.isNotBlank()) {
                    deltaManifestUrl = dlUrl
                }
            }
            if (manifestUrl == null) {
                return@withContext UpdateCheckResult.InvalidRelease("Staging release is missing debug-manifest.json.")
            }

            val manifestJson = fetchGitHubPublicJson(manifestUrl)
            val manifest = DebugUpdateManifest.parse(manifestJson)
                ?: return@withContext UpdateCheckResult.InvalidRelease("Invalid debug-manifest.json payload.")

            val deltaOutcome = if (context != null && deltaManifestUrl != null && manifest.versionCode > currentVersionCode) {
                val deltaText = runCatching { fetchGitHubPublicJson(deltaManifestUrl) }.getOrNull()
                val parsedDelta = deltaText?.let { DeltaManifest.fromJson(it) }
                resolveDeltaPatch(
                    context = context,
                    deviceSupportedAbis = deviceSupportedAbis,
                    parsedAssets = parsedAssets,
                    manifestProvider = {
                        if (parsedDelta != null) {
                            ManifestFetchOutcome(manifest = parsedDelta)
                        } else {
                            ManifestFetchOutcome(errorDetail = "Staging delta-manifest.json unavailable or invalid")
                        }
                    },
                    patchUrlResolver = { patch ->
                        parsedAssets.firstOrNull { it.name.equals(patch.patchFilename, ignoreCase = true) }
                            ?.downloadUrl
                            ?.takeIf { it.isNotBlank() }
                    }
                )
            } else {
                null
            }

            evaluateDebugManifest(
                manifest = manifest,
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                deviceSupportedAbis = deviceSupportedAbis,
                expectedPackageName = expectedPackageName,
                expectedSignerSha256 = expectedSignerSha256,
                releaseTitle = releaseTitle,
                releasePageUrl = releasePageUrl,
                deltaOutcome = deltaOutcome,
            )
        } catch (e: UnknownHostException) {
            UpdateCheckResult.NetworkError(UpdateNetworkSupport.userMessage(UpdateFailureKind.DNS), e)
        } catch (e: SocketTimeoutException) {
            UpdateCheckResult.NetworkError("Staging update check timed out.", e)
        } catch (e: ConnectException) {
            UpdateCheckResult.NetworkError("Failed to connect to staging update server.", e)
        } catch (e: IOException) {
            if (e.message?.contains("HTTP 403") == true || e.message?.contains("HTTP 429") == true) {
                UpdateCheckResult.RateLimited(null, "GitHub staging API rate limit reached. Please try again shortly.")
            } else {
                UpdateCheckResult.NetworkError(e.message ?: "Network error during staging update check.", e)
            }
        } catch (e: Exception) {
            UpdateCheckResult.InvalidRelease("Unexpected staging update error: ${e.message}")
        }
    }

    internal fun evaluateDebugManifest(
        manifest: DebugUpdateManifest,
        currentVersionCode: Int,
        currentVersionName: String,
        deviceSupportedAbis: Array<String>,
        expectedPackageName: String,
        expectedSignerSha256: String,
        releaseTitle: String,
        releasePageUrl: String,
        deltaOutcome: DeltaResolutionOutcome? = null,
    ): UpdateCheckResult {
        if (!manifest.channel.equals("internal", ignoreCase = true)) {
            return UpdateCheckResult.InvalidRelease("Rejected update from non-internal channel '${manifest.channel}'.")
        }
        if (manifest.applicationId != expectedPackageName) {
            return UpdateCheckResult.InvalidRelease("Package mismatch: expected '$expectedPackageName', got '${manifest.applicationId}'.")
        }
        val normalizedExpectedSigner = expectedSignerSha256.replace(":", "").lowercase()
        if (normalizedExpectedSigner.isNotBlank() &&
            !manifest.signingCertSha256.equals(normalizedExpectedSigner, ignoreCase = true)
        ) {
            return UpdateCheckResult.InvalidRelease("Signing certificate fingerprint mismatch in debug-manifest.json.")
        }
        if (manifest.versionCode <= currentVersionCode) {
            return UpdateCheckResult.UpToDate(currentVersionName)
        }
        val selected = manifest.selectAssetForAbis(deviceSupportedAbis.toList())
            ?: return UpdateCheckResult.NoCompatibleApk(
                releaseVersion = manifest.versionName,
                deviceAbis = deviceSupportedAbis.toList(),
            )
        val deltaPatch = deltaOutcome?.patch
        return UpdateCheckResult.UpdateAvailable(
            AppUpdateInfo(
                versionName = manifest.versionName,
                releaseTitle = releaseTitle.ifBlank { "Laterbox Debug ${manifest.versionName}" },
                releaseNotes = manifest.releaseNotes,
                downloadUrl = selected.downloadUrl,
                releasePageUrl = releasePageUrl,
                apkSize = selected.sizeBytes,
                isNewer = true,
                targetAbiLabel = deltaPatch?.architectureLabel?.ifBlank { selected.abi } ?: selected.abi,
                assetName = deltaPatch?.targetApkFilename?.ifBlank { selected.name } ?: selected.name,
                versionCode = manifest.versionCode,
                expectedSha256 = selected.sha256,
                deltaPatch = deltaPatch,
                deltaDiagnosticReason = deltaOutcome?.reason,
                deltaDiagnosticDetail = deltaOutcome?.detail,
            )
        )
    }

    private fun fetchGitHubPublicJson(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Laterbox-Debug-Android")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code from $urlString")
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun checkForUpdateAt(
        currentVersionName: String,
        releasesUrl: String,
        deviceSupportedAbis: Array<String>,
        context: Context?,
        appCheckTokenProvider: (suspend (Boolean) -> String?)?,
        authHeaderProvider: (suspend (Boolean) -> Pair<String, String>?)?,
        forceRefresh: Boolean,
        currentVersionCode: Int = 0,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val effectiveUrl = withRefreshQueryIfApplicable(releasesUrl, forceRefresh)
        try {
            var responseText: String? = null
            var pendingHeader = if (isBackendLatestUrl(effectiveUrl)) {
                resolveAuthHeader(
                    forceRefresh = false,
                    authHeaderProvider = authHeaderProvider,
                    appCheckTokenProvider = appCheckTokenProvider
                )
            } else {
                null
            }

            for (authAttempt in 0..1) {
                var connection: HttpURLConnection? = null
                try {
                    val url = URL(effectiveUrl)
                    val sentHeader = pendingHeader
                    connection = UpdateNetworkSupport.connectionFactory(url).apply {
                        requestMethod = "GET"
                        connectTimeout = 12_000
                        readTimeout = 15_000
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("User-Agent", "Laterbox-App")
                        if (isBackendLatestUrl(effectiveUrl)) {
                            val effectiveVCode = if (currentVersionCode > 0) currentVersionCode else com.laterbox.app.BuildConfig.VERSION_CODE
                            setRequestProperty("X-Laterbox-Client", "android")
                            setRequestProperty("X-Laterbox-Version-Code", effectiveVCode.toString())
                            setRequestProperty("X-Laterbox-Version-Name", com.laterbox.app.BuildConfig.VERSION_NAME)
                        }
                        if (sentHeader != null) {
                            setRequestProperty(sentHeader.first, sentHeader.second)
                        }
                        instanceFollowRedirects = true
                    }

                    val responseCode = connection.responseCode
                    if (responseCode in 200..299) {
                        responseText = connection.inputStream.bufferedReader().use { it.readText() }
                        break
                    }

                    val rawError = readErrorStreamText(connection)
                    val parsedError = parseErrorBody(rawError)

                    if (responseCode == 401) {
                        if (authAttempt == 0) {
                            if (authHeaderProvider != null) {
                                val refreshed = resolveAuthHeader(
                                    forceRefresh = true,
                                    authHeaderProvider = authHeaderProvider,
                                    appCheckTokenProvider = appCheckTokenProvider
                                )
                                if (refreshed != null && refreshed != sentHeader) {
                                    pendingHeader = refreshed
                                    continue
                                }
                            } else if (appCheckTokenProvider != null) {
                                pendingHeader = resolveAuthHeader(
                                    forceRefresh = true,
                                    authHeaderProvider = null,
                                    appCheckTokenProvider = appCheckTokenProvider
                                )
                                continue
                            }
                        }
                        return@withContext UpdateCheckResult.AuthError(
                            statusCode = 401,
                            message = parsedError.message
                                ?: "App authentication failed while contacting update service."
                        )
                    }

                    if (parsedError.code == "github_auth_failed") {
                        return@withContext UpdateCheckResult.AuthError(
                            statusCode = responseCode,
                            message = parsedError.message
                                ?: "Update server could not authenticate with GitHub Releases."
                        )
                    }

                    val isRateLimit403 = responseCode == 403 && (
                        connection.getHeaderField("X-RateLimit-Remaining")?.trim() == "0" ||
                            connection.getHeaderField("Retry-After") != null ||
                            (parsedError.message ?: "").contains("rate limit", ignoreCase = true) ||
                            (parsedError.message ?: "").contains("abuse", ignoreCase = true) ||
                            (parsedError.message ?: "").contains("too many requests", ignoreCase = true)
                        )

                    if (responseCode == 429 || parsedError.code == "github_rate_limited" || isRateLimit403) {
                        val retryAfter = parseRetryAfterSeconds(connection, parsedError.retryAfterSeconds)
                        return@withContext UpdateCheckResult.RateLimited(
                            retryAfterSeconds = retryAfter,
                            message = parsedError.message
                                ?: "Update checks are temporarily busy. Please try again later."
                        )
                    }

                    if (responseCode == 403) {
                        return@withContext UpdateCheckResult.AuthError(
                            statusCode = 403,
                            message = parsedError.message
                                ?: "Update service is temporarily unavailable."
                        )
                    }

                    if (responseCode == 404) {
                        return@withContext UpdateCheckResult.ApiError(
                            statusCode = 404,
                            message = parsedError.message ?: "No published releases found."
                        )
                    }

                    if (parsedError.code == "invalid_release_metadata") {
                        return@withContext UpdateCheckResult.InvalidRelease(
                            parsedError.message ?: "Could not read update details right now."
                        )
                    }

                    return@withContext UpdateCheckResult.ApiError(
                        statusCode = responseCode,
                        message = parsedError.message ?: "Could not check for updates right now. Please try again later."
                    )
                } finally {
                    connection?.disconnect()
                }
            }

            val body = responseText
                ?: return@withContext UpdateCheckResult.AuthError(401, "App authentication failed while contacting update service.")

            val root = try {
                JSONObject(body)
            } catch (e: Exception) {
                return@withContext UpdateCheckResult.InvalidRelease("Could not parse release JSON from update server: ${e.message}")
            }

            if (root.has("targetVersion") && root.has("patches")) {
                return@withContext parseFromDeltaManifest(
                    responseText = body,
                    currentVersionName = currentVersionName,
                    deviceSupportedAbis = deviceSupportedAbis,
                    context = context
                )
            }

            val isDraft = root.optBoolean("draft", false)
            val isPrerelease = root.optBoolean("prerelease", false)
            val isInternalChannel = com.laterbox.app.BuildConfig.IS_INTERNAL_DEBUG_APP ||
                root.optString("channel", "").equals("internal", ignoreCase = true) ||
                effectiveUrl.contains("channel=internal")
            if (isDraft || (isPrerelease && !isInternalChannel)) {
                return@withContext UpdateCheckResult.UpToDate(currentVersionName)
            }

            val debugManifestObj = root.optJSONObject("debug_manifest")
            if (isInternalChannel && debugManifestObj != null) {
                val parsedDebug = DebugUpdateManifest.parse(debugManifestObj.toString())
                if (parsedDebug != null) {
                    if (!parsedDebug.channel.equals("internal", ignoreCase = true)) {
                        return@withContext UpdateCheckResult.InvalidRelease("Rejected update from non-internal channel '${parsedDebug.channel}'.")
                    }
                    if (parsedDebug.applicationId != com.laterbox.app.BuildConfig.APPLICATION_ID) {
                        return@withContext UpdateCheckResult.InvalidRelease("Package mismatch: expected '${com.laterbox.app.BuildConfig.APPLICATION_ID}', got '${parsedDebug.applicationId}'.")
                    }
                    val expectedSigner = com.laterbox.app.BuildConfig.EXPECTED_INTERNAL_SIGNER_SHA256.replace(":", "").lowercase()
                    if (expectedSigner.isNotBlank() && !parsedDebug.signingCertSha256.equals(expectedSigner, ignoreCase = true)) {
                        return@withContext UpdateCheckResult.InvalidRelease("Signing certificate fingerprint mismatch in debug-manifest.json.")
                    }
                }
            }

            val tagName = root.optString("tag_name", "").trim()
            if (tagName.isBlank()) {
                return@withContext UpdateCheckResult.InvalidRelease("Release metadata is missing tag_name.")
            }

            val resolvedVersionCode = root.optInt("versionCode", 0).takeIf { it > 0 }
                ?: debugManifestObj?.optInt("version_code", 0)?.takeIf { it > 0 }
                ?: root.optJSONObject("delta_manifest")?.optInt("targetVersionCode", 0)?.takeIf { it > 0 }

            val cleanVersion = debugManifestObj?.optString("version_name", "")?.trim()?.takeIf { it.isNotBlank() }
                ?: AppUpdateInfo.cleanVersion(tagName)
            val isNewerByCode = currentVersionCode > 0 && resolvedVersionCode != null && resolvedVersionCode > currentVersionCode
            val isNewerByName = if (isInternalChannel && currentVersionCode > 0 && resolvedVersionCode != null) {
                false
            } else {
                AppUpdateInfo.isNewerVersion(cleanVersion, currentVersionName)
            }
            if (!isNewerByName && !isNewerByCode) {
                return@withContext UpdateCheckResult.UpToDate(currentVersionName)
            }

            val releaseTitle = root.optString("name", tagName)
            val releaseNotes = root.optString("body", "")
            val releasePageUrl = root.optString("html_url", "https://github.com/Adetisola/Laterbox/releases")

            val jsonAssets = root.optJSONArray("assets") ?: org.json.JSONArray()
            val parsedAssets = mutableListOf<ReleaseAsset>()

            for (i in 0 until jsonAssets.length()) {
                val assetObj = jsonAssets.optJSONObject(i) ?: continue
                val name = assetObj.optString("name", "").trim()
                val downloadPath = assetObj.optString("download_path", "").trim()
                val browserUrl = assetObj.optString("browser_download_url", "").trim()
                val downloadUrl = when {
                    downloadPath.isNotBlank() -> resolveRelativeUrl(effectiveUrl, downloadPath)
                    browserUrl.isNotBlank() -> browserUrl
                    else -> ""
                }
                val size = assetObj.optLong("size", 0L)
                if (name.isNotBlank() && downloadUrl.isNotBlank()) {
                    parsedAssets.add(ReleaseAsset(name, downloadUrl, size))
                }
            }

            val selected = selectBestApkAsset(parsedAssets, deviceSupportedAbis)
            if (selected == null) {
                return@withContext UpdateCheckResult.NoCompatibleApk(cleanVersion, deviceSupportedAbis.toList())
            }

            val deltaOutcome = resolveDeltaPatch(
                context = context,
                deviceSupportedAbis = deviceSupportedAbis,
                parsedAssets = parsedAssets,
                appCheckTokenProvider = appCheckTokenProvider,
                authHeaderProvider = authHeaderProvider,
                manifestProvider = {
                    val inlineManifestJson = root.optJSONObject("delta_manifest")
                    if (inlineManifestJson != null) {
                        val parsed = DeltaManifest.fromJson(inlineManifestJson.toString())
                        if (parsed != null) {
                            ManifestFetchOutcome(manifest = parsed)
                        } else {
                            ManifestFetchOutcome(errorDetail = "Inline delta_manifest failed schema validation or JSON parsing")
                        }
                    } else {
                        val manifestAsset = parsedAssets.firstOrNull {
                            it.name.equals(DeltaManifest.MANIFEST_FILENAME, ignoreCase = true)
                        }
                        if (manifestAsset != null) {
                            fetchDeltaManifest(manifestAsset, appCheckTokenProvider, authHeaderProvider)
                        } else {
                            val backendError = root.optString("delta_manifest_error", "").trim().ifBlank { null }
                            ManifestFetchOutcome(
                                errorDetail = backendError ?: "Release does not include ${DeltaManifest.MANIFEST_FILENAME}"
                            )
                        }
                    }
                },
                patchUrlResolver = { patch ->
                    parsedAssets.firstOrNull { it.name.equals(patch.patchFilename, ignoreCase = true) }
                        ?.downloadUrl
                        ?.takeIf { it.isNotBlank() }
                }
            )

            logDeltaOutcome(deltaOutcome)

            val deltaPatch = deltaOutcome.patch
            val matchedTargetAsset = if (deltaPatch != null) {
                parsedAssets.firstOrNull { it.name.equals(deltaPatch.targetApkFilename, ignoreCase = true) }
            } else {
                null
            }
            val apkDownloadUrl = matchedTargetAsset?.downloadUrl?.takeIf { it.isNotBlank() }
                ?: selected.asset.downloadUrl.ifBlank { releasePageUrl }
            val effectiveApkSize = matchedTargetAsset?.size?.takeIf { it > 0L }
                ?: deltaPatch?.targetApkSize?.takeIf { it > 0L }
                ?: selected.asset.size
            val effectiveAbiLabel = deltaPatch?.architectureLabel?.ifBlank { selected.targetAbiLabel }
                ?: selected.targetAbiLabel
            val effectiveAssetName = matchedTargetAsset?.name
                ?: deltaPatch?.targetApkFilename?.ifBlank { selected.asset.name }
                ?: selected.asset.name

            val info = AppUpdateInfo(
                versionName = cleanVersion,
                releaseTitle = releaseTitle,
                releaseNotes = releaseNotes,
                downloadUrl = apkDownloadUrl,
                releasePageUrl = releasePageUrl,
                apkSize = effectiveApkSize,
                isNewer = true,
                targetAbiLabel = effectiveAbiLabel,
                assetName = effectiveAssetName,
                deltaPatch = deltaPatch,
                deltaDiagnosticReason = deltaOutcome.reason,
                deltaDiagnosticDetail = deltaOutcome.detail,
                versionCode = resolvedVersionCode,
            )

            UpdateCheckResult.UpdateAvailable(info)
        } catch (e: UnknownHostException) {
            UpdateCheckResult.NetworkError(UpdateNetworkSupport.userMessage(UpdateFailureKind.DNS), e)
        } catch (e: SocketTimeoutException) {
            UpdateCheckResult.NetworkError("Update check timed out while connecting to update server.", e)
        } catch (e: ConnectException) {
            UpdateCheckResult.NetworkError("Failed to connect to update server.", e)
        } catch (e: IOException) {
            UpdateCheckResult.NetworkError(e.message ?: "Network error during update check.", e)
        } catch (e: Exception) {
            UpdateCheckResult.InvalidRelease("Unexpected error: ${e.message}")
        }
    }

    internal data class DeltaResolutionOutcome(
        val patch: DeltaPatchInfo?,
        val reason: DeltaDiagnosticReason,
        val detail: String
    )

    private fun logDeltaOutcome(outcome: DeltaResolutionOutcome) {
        if (outcome.patch != null && outcome.reason == DeltaDiagnosticReason.SELECTED) {
            Log.i(TAG, "Delta [${outcome.reason.logCode}]: ${outcome.detail}")
        } else {
            Log.w(TAG, "Delta unavailable [${outcome.reason.logCode}]: ${outcome.detail}")
        }
    }

    private suspend fun resolveDeltaPatch(
        context: Context?,
        deviceSupportedAbis: Array<String>,
        parsedAssets: List<ReleaseAsset>,
        appCheckTokenProvider: (suspend (Boolean) -> String?)? = null,
        authHeaderProvider: (suspend (Boolean) -> Pair<String, String>?)? = null,
        manifestProvider: suspend () -> ManifestFetchOutcome,
        patchUrlResolver: (DeltaPatchInfo) -> String?
    ): DeltaResolutionOutcome {
        if (context == null) {
            return DeltaResolutionOutcome(
                patch = null,
                reason = DeltaDiagnosticReason.INSTALLED_APK_CONTEXT_UNAVAILABLE,
                detail = DeltaDiagnosticReason.INSTALLED_APK_CONTEXT_UNAVAILABLE.description
            )
        }
        return try {
            when (val inspection = InstalledApkHelper.inspectInstalledApk(context)) {
                is InstalledApkHelper.InstalledApkInspection.ApkFileInaccessible -> {
                    DeltaResolutionOutcome(
                        patch = null,
                        reason = DeltaDiagnosticReason.INSTALLED_APK_INACCESSIBLE,
                        detail = DeltaDiagnosticReason.INSTALLED_APK_INACCESSIBLE.description
                    )
                }
                is InstalledApkHelper.InstalledApkInspection.Sha256CalculationFailed -> {
                    DeltaResolutionOutcome(
                        patch = null,
                        reason = DeltaDiagnosticReason.INSTALLED_APK_SHA256_FAILED,
                        detail = inspection.errorMessage ?: DeltaDiagnosticReason.INSTALLED_APK_SHA256_FAILED.description
                    )
                }
                is InstalledApkHelper.InstalledApkInspection.Ready -> {
                    val manifestOutcome = manifestProvider()
                    val manifest = manifestOutcome.manifest
                    if (manifest == null) {
                        DeltaResolutionOutcome(
                            patch = null,
                            reason = DeltaDiagnosticReason.INVALID_OR_UNAVAILABLE_MANIFEST,
                            detail = manifestOutcome.errorDetail ?: DeltaDiagnosticReason.INVALID_OR_UNAVAILABLE_MANIFEST.description
                        )
                    } else {
                        val match = manifest.findCompatiblePatchDetailed(
                            installedApkSha256 = inspection.sha256,
                            deviceSupportedAbis = deviceSupportedAbis,
                            installedApkAbis = inspection.nativeAbis
                        )
                        val compatiblePatch = match.patch
                        if (compatiblePatch == null) {
                            DeltaResolutionOutcome(
                                patch = null,
                                reason = match.reason,
                                detail = match.detail
                            )
                        } else {
                            val patchUrl = patchUrlResolver(compatiblePatch)
                            if (patchUrl.isNullOrBlank()) {
                                DeltaResolutionOutcome(
                                    patch = null,
                                    reason = DeltaDiagnosticReason.PATCH_ASSET_UNAVAILABLE,
                                    detail = "Manifest references '${compatiblePatch.patchFilename}' (base=${compatiblePatch.baseVersion}, arch=${compatiblePatch.architecture}), which is missing from release assets"
                                )
                            } else {
                                DeltaResolutionOutcome(
                                    patch = compatiblePatch.copy(downloadUrl = patchUrl),
                                    reason = DeltaDiagnosticReason.SELECTED,
                                    detail = "${match.detail} (${compatiblePatch.patchSize} bytes)"
                                )
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            DeltaResolutionOutcome(
                patch = null,
                reason = DeltaDiagnosticReason.INVALID_OR_UNAVAILABLE_MANIFEST,
                detail = "Unexpected error resolving delta patch: ${e.message ?: e::class.java.simpleName}"
            )
        }
    }

    private suspend fun parseFromDeltaManifest(
        responseText: String,
        currentVersionName: String,
        deviceSupportedAbis: Array<String>,
        context: Context?
    ): UpdateCheckResult {
        val manifest = DeltaManifest.fromJson(responseText)
            ?: return UpdateCheckResult.InvalidRelease("Could not parse delta-manifest.json from GitHub.")

        val cleanVersion = AppUpdateInfo.cleanVersion(manifest.targetVersion)
        if (cleanVersion.isBlank()) {
            return UpdateCheckResult.InvalidRelease("delta-manifest.json is missing targetVersion.")
        }

        if (!AppUpdateInfo.isNewerVersion(cleanVersion, currentVersionName)) {
            return UpdateCheckResult.UpToDate(currentVersionName)
        }

        val tag = "v$cleanVersion"
        val downloadBase = "$REPO_BASE_URL/download/$tag"
        val releasePageUrl = "$REPO_BASE_URL/tag/$tag"

        val parsedAssets = manifest.patches
            .filter { it.targetApkFilename.isNotBlank() }
            .distinctBy { it.targetApkFilename }
            .map { patch ->
                ReleaseAsset(
                    name = patch.targetApkFilename,
                    downloadUrl = "$downloadBase/${patch.targetApkFilename}",
                    size = patch.targetApkSize
                )
            }

        val selected = selectBestApkAsset(parsedAssets, deviceSupportedAbis)
            ?: return UpdateCheckResult.NoCompatibleApk(cleanVersion, deviceSupportedAbis.toList())

        val deltaOutcome = resolveDeltaPatch(
            context = context,
            deviceSupportedAbis = deviceSupportedAbis,
            parsedAssets = parsedAssets,
            manifestProvider = { ManifestFetchOutcome(manifest = manifest) },
            patchUrlResolver = { patch ->
                patch.patchFilename.takeIf { it.isNotBlank() }?.let { "$downloadBase/$it" }
            }
        )
        logDeltaOutcome(deltaOutcome)

        val deltaPatch = deltaOutcome.patch
        val matchedTargetAsset = if (deltaPatch != null) {
            parsedAssets.firstOrNull { it.name.equals(deltaPatch.targetApkFilename, ignoreCase = true) }
        } else {
            null
        }

        val info = AppUpdateInfo(
            versionName = cleanVersion,
            releaseTitle = "Laterbox $tag",
            releaseNotes = "",
            downloadUrl = matchedTargetAsset?.downloadUrl ?: selected.asset.downloadUrl.ifBlank { releasePageUrl },
            releasePageUrl = releasePageUrl,
            apkSize = matchedTargetAsset?.size ?: deltaPatch?.targetApkSize ?: selected.asset.size,
            isNewer = true,
            targetAbiLabel = deltaPatch?.architectureLabel?.ifBlank { selected.targetAbiLabel } ?: selected.targetAbiLabel,
            assetName = matchedTargetAsset?.name ?: deltaPatch?.targetApkFilename ?: selected.asset.name,
            deltaPatch = deltaPatch,
            deltaDiagnosticReason = deltaOutcome.reason,
            deltaDiagnosticDetail = deltaOutcome.detail
        )
        return UpdateCheckResult.UpdateAvailable(info)
    }
}
