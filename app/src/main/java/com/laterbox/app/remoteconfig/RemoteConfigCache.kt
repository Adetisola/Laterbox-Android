package com.laterbox.app.remoteconfig

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.remoteConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "laterbox_remote_config"
)

class RemoteConfigCache(
    private val dataStore: DataStore<Preferences>,
    private val backendBaseUrlProvider: suspend () -> String = {
        com.laterbox.app.data.preferences.MovieBoxEndpointConfig.DEFAULT_PRODUCTION_BASE_URL
    },
) {
    constructor(
        context: Context,
        backendBaseUrlProvider: suspend () -> String = {
            com.laterbox.app.data.preferences.MovieBoxEndpointConfig.DEFAULT_PRODUCTION_BASE_URL
        },
    ) : this(context.applicationContext.remoteConfigDataStore, backendBaseUrlProvider)

    private object LegacyKeys {
        val PAYLOAD_JSON = stringPreferencesKey("rc_payload_json")
        val ETAG = stringPreferencesKey("rc_etag")
        val FETCHED_AT_MS = longPreferencesKey("rc_fetched_at_ms")
        val LAST_ATTEMPT_MS = longPreferencesKey("rc_last_attempt_ms")
        val CLIENT_VERSION_CODE = intPreferencesKey("rc_client_version_code")
        val DISMISSED_ANNOUNCEMENTS = stringSetPreferencesKey("rc_dismissed_announcement_ids")
    }

    private data class ScopedKeys(
        val payloadJson: Preferences.Key<String>,
        val etag: Preferences.Key<String>,
        val fetchedAtMs: Preferences.Key<Long>,
        val lastAttemptMs: Preferences.Key<Long>,
        val clientVersionCode: Preferences.Key<Int>,
        val allowLegacyFallback: Boolean,
    )

    private fun keysForOrigin(normalizedOrigin: String): ScopedKeys {
        val keySuffix = originKeySuffix(normalizedOrigin)
        val defaultProdOrigin = normalizeOrigin(
            com.laterbox.app.data.preferences.MovieBoxEndpointConfig.DEFAULT_PRODUCTION_BASE_URL
        )
        return ScopedKeys(
            payloadJson = stringPreferencesKey("rc_${keySuffix}_payload_json"),
            etag = stringPreferencesKey("rc_${keySuffix}_etag"),
            fetchedAtMs = longPreferencesKey("rc_${keySuffix}_fetched_at_ms"),
            lastAttemptMs = longPreferencesKey("rc_${keySuffix}_last_attempt_ms"),
            clientVersionCode = intPreferencesKey("rc_${keySuffix}_client_version_code"),
            allowLegacyFallback = normalizedOrigin == defaultProdOrigin,
        )
    }

    suspend fun currentBackendOrigin(): String {
        val raw = runCatching { backendBaseUrlProvider() }
            .getOrDefault(com.laterbox.app.data.preferences.MovieBoxEndpointConfig.DEFAULT_PRODUCTION_BASE_URL)
        return normalizeOrigin(raw)
    }

    private val safePrefs: Flow<Preferences> = dataStore.data.catch { err ->
        if (err is IOException) {
            emit(emptyPreferences())
        } else {
            throw err
        }
    }

    val dismissedAnnouncementIdsFlow: Flow<Set<String>> = safePrefs.map { prefs ->
        prefs[LegacyKeys.DISMISSED_ANNOUNCEMENTS] ?: emptySet()
    }

    suspend fun readCachedConfig(
        clientVersionCode: Int,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): RemoteConfigSnapshot? {
        val origin = currentBackendOrigin()
        val keys = keysForOrigin(origin)
        val prefs = safePrefs.first()
        val useLegacy = prefs[keys.payloadJson].isNullOrBlank() && keys.allowLegacyFallback
        val rawJson = (if (useLegacy) prefs[LegacyKeys.PAYLOAD_JSON] else prefs[keys.payloadJson])
            ?.takeIf { it.isNotBlank() } ?: return null
        val storedVersionCode = (if (useLegacy) prefs[LegacyKeys.CLIENT_VERSION_CODE] else prefs[keys.clientVersionCode]) ?: 0
        if (clientVersionCode > 0 && storedVersionCode > 0 && storedVersionCode != clientVersionCode) {
            return null
        }
        val etag = (if (useLegacy) prefs[LegacyKeys.ETAG] else prefs[keys.etag])?.takeIf { it.isNotBlank() }
        val fetchedAtMs = (if (useLegacy) prefs[LegacyKeys.FETCHED_AT_MS] else prefs[keys.fetchedAtMs]) ?: 0L

        val parsed = RemoteConfigValidator.parseAndValidate(
            rawJson = rawJson,
            clientVersionCode = clientVersionCode,
            source = RemoteConfigSource.CACHE,
            etag = etag,
            fetchedAtEpochMs = fetchedAtMs,
            nowEpochMs = nowEpochMs,
            enforceExpiry = true,
            backendBaseUrl = origin,
        )
        val snapshot = (parsed as? RemoteConfigParseResult.Valid)?.snapshot ?: return null
        if (snapshot.isStale(nowEpochMs)) {
            return null
        }
        return snapshot
    }

    suspend fun saveCachedConfig(
        rawJson: String,
        etag: String?,
        fetchedAtEpochMs: Long,
        clientVersionCode: Int = 0,
    ) {
        val keys = keysForOrigin(currentBackendOrigin())
        dataStore.edit { prefs ->
            prefs[keys.payloadJson] = rawJson
            if (etag.isNullOrBlank()) {
                prefs.remove(keys.etag)
            } else {
                prefs[keys.etag] = etag
            }
            if (clientVersionCode > 0) {
                prefs[keys.clientVersionCode] = clientVersionCode
            }
            prefs[keys.fetchedAtMs] = fetchedAtEpochMs
            prefs[keys.lastAttemptMs] = fetchedAtEpochMs
        }
    }

    suspend fun updateFetchTimestamp(fetchedAtEpochMs: Long, etag: String? = null) {
        val keys = keysForOrigin(currentBackendOrigin())
        dataStore.edit { prefs ->
            prefs[keys.fetchedAtMs] = fetchedAtEpochMs
            prefs[keys.lastAttemptMs] = fetchedAtEpochMs
            if (!etag.isNullOrBlank()) {
                prefs[keys.etag] = etag
            }
        }
    }

    suspend fun recordFetchAttempt(attemptEpochMs: Long) {
        val keys = keysForOrigin(currentBackendOrigin())
        dataStore.edit { prefs ->
            prefs[keys.lastAttemptMs] = attemptEpochMs
        }
    }

    suspend fun readLastAttemptEpochMs(): Long {
        val keys = keysForOrigin(currentBackendOrigin())
        val prefs = safePrefs.first()
        return prefs[keys.lastAttemptMs]
            ?: if (keys.allowLegacyFallback) prefs[LegacyKeys.LAST_ATTEMPT_MS] ?: 0L else 0L
    }

    suspend fun readEtag(clientVersionCode: Int = 0): String? {
        val keys = keysForOrigin(currentBackendOrigin())
        val prefs = safePrefs.first()
        val useLegacy = prefs[keys.payloadJson].isNullOrBlank() && keys.allowLegacyFallback
        val rawJson = if (useLegacy) prefs[LegacyKeys.PAYLOAD_JSON] else prefs[keys.payloadJson]
        if (rawJson.isNullOrBlank()) {
            return null
        }
        val storedVersionCode = (if (useLegacy) prefs[LegacyKeys.CLIENT_VERSION_CODE] else prefs[keys.clientVersionCode]) ?: 0
        if (clientVersionCode > 0 && storedVersionCode > 0 && storedVersionCode != clientVersionCode) {
            return null
        }
        return (if (useLegacy) prefs[LegacyKeys.ETAG] else prefs[keys.etag])?.takeIf { it.isNotBlank() }
    }

    suspend fun dismissAnnouncement(id: String) {
        val clean = id.trim()
        if (clean.isEmpty()) return
        dataStore.edit { prefs ->
            val current = prefs[LegacyKeys.DISMISSED_ANNOUNCEMENTS] ?: emptySet()
            prefs[LegacyKeys.DISMISSED_ANNOUNCEMENTS] = (current + clean).take(100).toSet()
        }
    }

    companion object {
        internal fun normalizeOrigin(rawBaseUrl: String): String {
            val trimmed = rawBaseUrl.trim().trimEnd('/')
            val parsed = runCatching { java.net.URI(trimmed) }.getOrNull()
            val scheme = parsed?.scheme?.lowercase()?.takeIf { it == "http" || it == "https" }
            val host = parsed?.host?.lowercase()?.takeIf { it.isNotBlank() }
            if (scheme != null && host != null) {
                val port = parsed.port
                val portSuffix = if (
                    port > 0 &&
                    !((scheme == "https" && port == 443) || (scheme == "http" && port == 80))
                ) ":$port" else ""
                return "$scheme://$host$portSuffix"
            }
            return trimmed.lowercase().ifBlank {
                com.laterbox.app.data.preferences.MovieBoxEndpointConfig.DEFAULT_PRODUCTION_BASE_URL
            }
        }

        internal fun originKeySuffix(normalizedOrigin: String): String {
            val withoutScheme = normalizedOrigin.substringAfter("://", normalizedOrigin)
            val sanitized = withoutScheme.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            return sanitized.ifBlank { "default" }
        }
    }
}
