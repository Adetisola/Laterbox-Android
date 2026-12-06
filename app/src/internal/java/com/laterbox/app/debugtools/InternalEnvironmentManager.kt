package com.laterbox.app.debugtools

import android.content.Context
import com.laterbox.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the active backend environment for Laterbox Debug (internal flavor).
 *
 * Fail-closed guarantee:
 * - Defaults to [BackendEnvironment.STAGING] using [BuildConfig.DEFAULT_STAGING_API_BASE_URL].
 * - Never silently falls back to Production when Staging is unconfigured or unreachable.
 * - Switching to [BackendEnvironment.PRODUCTION] requires explicit user confirmation.
 */
class InternalEnvironmentManager(
    context: Context,
    private val okHttpClientProvider: () -> OkHttpClient,
) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val probeStarted = AtomicBoolean(false)

    private val _status = MutableStateFlow(loadInitialStatus())
    val status: StateFlow<InternalEnvironmentStatus> = _status.asStateFlow()

    private fun loadInitialStatus(): InternalEnvironmentStatus {
        val envName = prefs.getString(KEY_ENVIRONMENT, BackendEnvironment.STAGING.name)
        val env = runCatching { BackendEnvironment.valueOf(envName ?: BackendEnvironment.STAGING.name) }
            .getOrDefault(BackendEnvironment.STAGING)
        val defaultStaging = normalizeUrl(BuildConfig.DEFAULT_STAGING_API_BASE_URL)
        val savedStaging = normalizeUrl(prefs.getString(KEY_STAGING_URL, defaultStaging).orEmpty())
        val initialStagingState = computeInitialStagingState(savedStaging, defaultStaging)
        val activeUrl = when (env) {
            BackendEnvironment.PRODUCTION -> PRODUCTION_BASE_URL
            BackendEnvironment.STAGING -> savedStaging
        }
        return InternalEnvironmentStatus(
            environment = env,
            stagingUrl = savedStaging,
            stagingState = initialStagingState,
            activeBaseUrl = activeUrl,
        )
    }

    fun probeStagingIfNeeded() {
        if (!probeStarted.compareAndSet(false, true)) return
        val current = _status.value
        if (current.environment == BackendEnvironment.STAGING && current.stagingUrl.isNotBlank()) {
            probeStagingHealth()
        }
    }

    fun resolveActiveBackendBaseUrl(@Suppress("UNUSED_PARAMETER") fallbackUrl: String): String {
        val current = _status.value
        return when (current.environment) {
            BackendEnvironment.PRODUCTION -> PRODUCTION_BASE_URL
            BackendEnvironment.STAGING -> {
                if (current.isStagingNotConfigured) "" else current.stagingUrl
            }
        }
    }

    fun isBackendOperationAllowed(): Boolean {
        val current = _status.value
        return when (current.environment) {
            BackendEnvironment.PRODUCTION -> true
            BackendEnvironment.STAGING -> current.stagingUrl.isNotBlank() && !current.isStagingNotConfigured
        }
    }

    fun isAnalyticsAllowed(): Boolean {
        val current = _status.value
        return current.environment == BackendEnvironment.STAGING &&
            current.stagingUrl.isNotBlank() &&
            !current.isStagingNotConfigured
    }

    fun updateStagingUrl(rawUrl: String, onEnvironmentChanged: () -> Unit = {}) {
        val normalized = normalizeUrl(rawUrl)
        prefs.edit().putString(KEY_STAGING_URL, normalized).apply()
        val defaultStaging = normalizeUrl(BuildConfig.DEFAULT_STAGING_API_BASE_URL)
        val nextState = computeInitialStagingState(normalized, defaultStaging)
        val current = _status.value
        _status.value = current.copy(
            stagingUrl = normalized,
            stagingState = nextState,
            activeBaseUrl = if (current.environment == BackendEnvironment.PRODUCTION) PRODUCTION_BASE_URL else normalized,
            lastProbeCode = null,
            lastProbeError = null,
        )
        onEnvironmentChanged()
        if (normalized.isNotBlank()) {
            probeStagingHealth()
        }
    }

    fun resetStagingUrlToDefault(onEnvironmentChanged: () -> Unit = {}) {
        updateStagingUrl(BuildConfig.DEFAULT_STAGING_API_BASE_URL, onEnvironmentChanged)
    }

    fun switchToProduction(confirmed: Boolean, onClearCaches: () -> Unit = {}): Boolean {
        if (!confirmed) return false
        prefs.edit().putString(KEY_ENVIRONMENT, BackendEnvironment.PRODUCTION.name).apply()
        _status.value = _status.value.copy(
            environment = BackendEnvironment.PRODUCTION,
            activeBaseUrl = PRODUCTION_BASE_URL,
        )
        onClearCaches()
        return true
    }

    fun switchToStaging(onClearCaches: () -> Unit = {}) {
        prefs.edit().putString(KEY_ENVIRONMENT, BackendEnvironment.STAGING.name).apply()
        val current = _status.value
        _status.value = current.copy(
            environment = BackendEnvironment.STAGING,
            activeBaseUrl = current.stagingUrl,
        )
        onClearCaches()
        if (current.stagingUrl.isNotBlank()) {
            probeStagingHealth()
        }
    }

    fun probeStagingHealth() {
        val target = _status.value.stagingUrl
        if (target.isBlank()) {
            _status.value = _status.value.copy(
                stagingState = StagingConfigState.NOT_CONFIGURED,
                lastProbeCode = null,
                lastProbeError = "Staging URL is empty",
                isProbing = false,
            )
            return
        }
        _status.value = _status.value.copy(isProbing = true, lastProbeError = null)
        scope.launch {
            val healthUrl = "$target/health"
            val result = runCatching {
                val req = Request.Builder().url(healthUrl).get().build()
                okHttpClientProvider().newCall(req).execute().use { resp ->
                    resp.code to resp.isSuccessful
                }
            }
            val defaultStaging = normalizeUrl(BuildConfig.DEFAULT_STAGING_API_BASE_URL)
            result.onSuccess { (code, ok) ->
                val nextState = when {
                    ok -> StagingConfigState.REACHABLE
                    target == defaultStaging -> StagingConfigState.NOT_CONFIGURED
                    else -> StagingConfigState.UNREACHABLE
                }
                _status.value = _status.value.copy(
                    stagingState = nextState,
                    lastProbeCode = code,
                    lastProbeError = if (ok) null else "HTTP $code from /health",
                    isProbing = false,
                )
            }.onFailure { err ->
                val nextState = if (target == defaultStaging) {
                    StagingConfigState.NOT_CONFIGURED
                } else {
                    StagingConfigState.UNREACHABLE
                }
                _status.value = _status.value.copy(
                    stagingState = nextState,
                    lastProbeCode = null,
                    lastProbeError = err.message ?: err.javaClass.simpleName,
                    isProbing = false,
                )
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "laterbox_internal_debug_env"
        private const val KEY_ENVIRONMENT = "active_environment"
        private const val KEY_STAGING_URL = "staging_base_url"
        const val PRODUCTION_BASE_URL = "https://api.laterbox.xyz"

        internal fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            return if (trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
        }

        internal fun computeInitialStagingState(stagingUrl: String, defaultPlaceholderUrl: String): StagingConfigState {
            if (stagingUrl.isBlank()) return StagingConfigState.NOT_CONFIGURED
            if (stagingUrl == normalizeUrl(defaultPlaceholderUrl)) return StagingConfigState.NOT_CONFIGURED
            return StagingConfigState.READY
        }
    }
}
