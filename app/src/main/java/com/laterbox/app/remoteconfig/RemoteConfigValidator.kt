package com.laterbox.app.remoteconfig

import com.laterbox.app.reminders.intelligence.NotificationIntelligencePolicy
import com.laterbox.app.ai.RemoteCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.Instant

sealed class RemoteConfigParseResult {
    data class Valid(val snapshot: RemoteConfigSnapshot) : RemoteConfigParseResult()
    data class Rejected(val reason: String) : RemoteConfigParseResult()
}

object RemoteConfigValidator {
    private val safeIdRegex = Regex("^[A-Za-z0-9_.-]{1,64}$")
    private val safeAssetPathRegex = Regex("^/config/v1/assets/hero_[a-f0-9]{16,32}$")
    private val unsafeMarkupRegex = Regex("<\\s*script|javascript:|onerror=|onload=", RegexOption.IGNORE_CASE)

    fun parseAndValidate(
        rawJson: String,
        clientVersionCode: Int,
        source: RemoteConfigSource,
        etag: String? = null,
        fetchedAtEpochMs: Long = System.currentTimeMillis(),
        nowEpochMs: Long = fetchedAtEpochMs,
        enforceExpiry: Boolean = true,
        backendBaseUrl: String = "",
    ): RemoteConfigParseResult {
        if (rawJson.isBlank()) {
            return RemoteConfigParseResult.Rejected("Empty remote configuration payload")
        }

        val root = try {
            JSONObject(rawJson)
        } catch (t: Throwable) {
            return RemoteConfigParseResult.Rejected("Malformed JSON: ${t.message}")
        }

        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion != SUPPORTED_REMOTE_CONFIG_SCHEMA_VERSION) {
            return RemoteConfigParseResult.Rejected("Unsupported schemaVersion: $schemaVersion")
        }

        val revision = root.optInt("revision", -1)
        if (revision < 0) {
            return RemoteConfigParseResult.Rejected("Invalid revision: $revision")
        }

        val publishedAt = sanitizePlainText(root.optString("publishedAt", ""), 64)
        val rawExpiresAt = root.opt("expiresAt")
            ?.takeIf { it != JSONObject.NULL }
            ?.toString()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (rawExpiresAt != null) {
            val parsedExpiry = runCatching { Instant.parse(rawExpiresAt).toEpochMilli() }.getOrNull()
                ?: return RemoteConfigParseResult.Rejected("Malformed expiresAt timestamp")
            if (enforceExpiry && parsedExpiry <= nowEpochMs) {
                return RemoteConfigParseResult.Rejected("Remote configuration has expired at $rawExpiresAt")
            }
        }

        val generalObj = root.optJSONObject("general")
        val general = RemoteGeneralPolicy(
            minRefreshIntervalSeconds = (generalObj?.optInt("minRefreshIntervalSeconds", 15) ?: 15)
                .coerceIn(15, 86400),
            staleCacheMaxAgeSeconds = (generalObj?.optInt("staleCacheMaxAgeSeconds", 604800) ?: 604800)
                .coerceIn(300, 2592000),
        )

        val vpObj = root.optJSONObject("versionPolicy")
        val rawEnforcementEnabled = vpObj?.optBoolean("enforcementEnabled", false) ?: false
        val rawMode = vpObj?.optString("enforcementMode", "")?.trim()?.lowercase().orEmpty()
        val resolvedMode = when (rawMode) {
            RemoteVersionPolicy.MODE_ENFORCE -> RemoteVersionPolicy.MODE_ENFORCE
            RemoteVersionPolicy.MODE_MONITOR -> RemoteVersionPolicy.MODE_MONITOR
            RemoteVersionPolicy.MODE_DISABLED -> RemoteVersionPolicy.MODE_DISABLED
            else -> if (rawEnforcementEnabled) RemoteVersionPolicy.MODE_ENFORCE else RemoteVersionPolicy.MODE_DISABLED
        }
        val rawMinCode = (vpObj?.optInt("minimumSupportedVersionCode", 0) ?: 0).coerceIn(0, 1_000_000)
        val rawRecCode = (vpObj?.optInt("recommendedVersionCode", 0) ?: 0).coerceIn(0, 1_000_000)
        val rawMinTag = sanitizePlainText(vpObj?.optString("minimumSupportedTag", "") ?: "", 32)
        val rawRecTag = sanitizePlainText(vpObj?.optString("recommendedTag", "") ?: "", 32)
        val versionPolicy = when (resolvedMode) {
            RemoteVersionPolicy.MODE_DISABLED -> RemoteVersionPolicy(
                minimumSupportedVersionCode = 0,
                recommendedVersionCode = 0,
                enforcementEnabled = false,
                enforcementMode = RemoteVersionPolicy.MODE_DISABLED,
                minimumSupportedTag = "",
                recommendedTag = "",
                updateMessage = sanitizePlainText(vpObj?.optString("updateMessage", "") ?: "", 500),
            )
            RemoteVersionPolicy.MODE_MONITOR -> RemoteVersionPolicy(
                minimumSupportedVersionCode = rawMinCode,
                recommendedVersionCode = rawRecCode,
                enforcementEnabled = false,
                enforcementMode = RemoteVersionPolicy.MODE_MONITOR,
                minimumSupportedTag = if (rawMinCode > 0) rawMinTag else "",
                recommendedTag = if (rawRecCode > 0) rawRecTag else "",
                updateMessage = sanitizePlainText(vpObj?.optString("updateMessage", "") ?: "", 500),
            )
            else -> RemoteVersionPolicy(
                minimumSupportedVersionCode = rawMinCode,
                recommendedVersionCode = rawRecCode,
                enforcementEnabled = true,
                enforcementMode = RemoteVersionPolicy.MODE_ENFORCE,
                minimumSupportedTag = if (rawMinCode > 0) rawMinTag else "",
                recommendedTag = if (rawRecCode > 0) rawRecTag else "",
                updateMessage = sanitizePlainText(vpObj?.optString("updateMessage", "") ?: "", 500),
            )
        }

        val maintObj = root.optJSONObject("maintenance")
        val maintMode = RemoteMaintenanceMode.fromWire(maintObj?.optString("mode", "none"))
        val maintEnabled = maintObj?.optBoolean("enabled", false) ?: false
        val maintenance = RemoteMaintenanceConfig(
            enabled = maintEnabled && maintMode != RemoteMaintenanceMode.NONE,
            mode = if (maintEnabled) maintMode else RemoteMaintenanceMode.NONE,
            title = sanitizePlainText(maintObj?.optString("title", "") ?: "", 120),
            message = sanitizePlainText(maintObj?.optString("message", "") ?: "", 600),
            allowLocalOfflineAccess = maintObj?.optBoolean("allowLocalOfflineAccess", true) ?: true,
            showBannerInNormalMode = maintObj?.optBoolean("showBannerInNormalMode", false) ?: false,
            bannerTone = RemoteBannerTone.fromWire(maintObj?.optString("bannerTone", "success")),
            startsAt = maintObj.optNullableTimestamp("starts_at"),
            endsAt = maintObj.optNullableTimestamp("ends_at"),
            expiresAt = maintObj.optNullableTimestamp("expires_at"),
        )

        // Allowlist-filtered features; unknown keys ignored safely without failure
        val featuresMap = RemoteCapabilities.DEFAULT_FEATURES.toMutableMap()
        val featuresObj = root.optJSONObject("features")
        if (featuresObj != null) {
            for (key in RemoteCapabilities.SUPPORTED_FEATURE_KEYS) {
                if (featuresObj.has(key) && featuresObj.opt(key) is Boolean) {
                    featuresMap[key] = featuresObj.optBoolean(key, true)
                }
            }
        }

        // Announcements (parse candidates, sort by severity, then retain up to 5)
        val candidateAnnouncements = mutableListOf<RemoteAnnouncementItem>()
        val announcementsArr = root.optJSONArray("announcements")
        val seenAnnouncementIds = mutableSetOf<String>()
        if (announcementsArr != null) {
            for (i in 0 until minOf(announcementsArr.length(), 20)) {
                val item = announcementsArr.optJSONObject(i) ?: continue
                val parsed = parseAnnouncement(item, clientVersionCode) ?: continue
                if (seenAnnouncementIds.add(parsed.id)) {
                    candidateAnnouncements += parsed
                }
            }
        }
        val announcementsList = candidateAnnouncements
            .sortedBy { item ->
                when (item.severity) {
                    RemoteAnnouncementSeverity.CRITICAL -> 0
                    RemoteAnnouncementSeverity.WARNING -> 1
                    RemoteAnnouncementSeverity.INFO -> 2
                }
            }
            .take(5)

        // Native SDUI components (strict allowlist; unknown types/rails silently skipped)
        val uiObj = root.optJSONObject("ui")
        val componentsArr = uiObj?.optJSONArray("components")
        val componentList = mutableListOf<RemoteUiComponent>()
        val seenComponentIds = mutableSetOf<String>()
        if (componentsArr != null) {
            for (i in 0 until minOf(componentsArr.length(), 30)) {
                val item = componentsArr.optJSONObject(i) ?: continue
                val parsed = parseUiComponent(item, clientVersionCode, backendBaseUrl) ?: continue
                if (seenComponentIds.add(parsed.id)) {
                    componentList += parsed
                    if (componentList.size >= 20) break
                }
            }
        }

        val sortedComponents = componentList.sortedBy { it.order }

        val analyticsObj = root.optJSONObject("analytics")
        val analyticsCollectionEnabled = analyticsObj?.optBoolean("collectionEnabled", true) ?: true
        val analyticsPausedReason = sanitizePlainText(analyticsObj?.optString("pausedReason", "") ?: "", 240)

        val notifObj = root.optJSONObject("notifications")
        val notificationPolicy = parseNotificationPolicy(notifObj)
        val seasonalCategoryRules = parseSeasonalCategoryRules(root.optJSONArray("seasonalCategoryRules"))
        val festiveExperience = parseFestiveExperience(root.optJSONObject("festiveExperience"))

        return RemoteConfigParseResult.Valid(
            RemoteConfigSnapshot(
                schemaVersion = schemaVersion,
                revision = revision,
                publishedAt = publishedAt,
                expiresAt = rawExpiresAt,
                etag = etag,
                fetchedAtEpochMs = fetchedAtEpochMs,
                source = source,
                general = general,
                versionPolicy = versionPolicy,
                maintenance = maintenance,
                announcements = announcementsList,
                features = featuresMap.toMap(),
                ui = RemoteUiConfiguration(components = sortedComponents),
                analyticsCollectionEnabled = analyticsCollectionEnabled,
                analyticsPausedReason = analyticsPausedReason,
                notificationPolicy = notificationPolicy,
                seasonalCategoryRules = seasonalCategoryRules,
                festiveExperience = festiveExperience,
            )
        )
    }

    private fun parseFestiveExperience(obj: JSONObject?): com.laterbox.app.festive.RemoteFestiveExperienceConfig {
        val defaults = com.laterbox.app.festive.RemoteFestiveExperienceConfig.DISABLED
        if (obj == null) return defaults

        fun validMonthDay(source: JSONObject?, key: String, fallback: String): String {
            val raw = source?.optString(key, "")?.trim().orEmpty()
            return if (com.laterbox.app.festive.FestiveExperienceEngine.parseMonthDayOrNull(raw) != null) {
                raw
            } else {
                fallback
            }
        }

        val waObj = obj.optJSONObject("winterAtmosphere")
        val dw = defaults.winterAtmosphere
        val winterAtmosphere = com.laterbox.app.festive.RemoteWinterAtmosphereConfig(
            enabled = waObj?.optBoolean("enabled", dw.enabled) ?: dw.enabled,
            snowEnabled = waObj?.optBoolean("snowEnabled", dw.snowEnabled) ?: dw.snowEnabled,
            snowIntensity = (waObj?.optInt("snowIntensity", dw.snowIntensity) ?: dw.snowIntensity).coerceIn(0, 100),
            frostedHeaderEnabled = waObj?.optBoolean("frostedHeaderEnabled", dw.frostedHeaderEnabled) ?: dw.frostedHeaderEnabled,
            frostedDockEnabled = waObj?.optBoolean("frostedDockEnabled", dw.frostedDockEnabled) ?: dw.frostedDockEnabled,
            startMonthDay = validMonthDay(waObj, "startMonthDay", dw.startMonthDay),
            endMonthDay = validMonthDay(waObj, "endMonthDay", dw.endMonthDay),
        )

        val xmasObj = obj.optJSONObject("christmas")
        val dx = defaults.christmas
        val modalObj = xmasObj?.optJSONObject("modal")
        val dm = dx.modal
        val christmas = com.laterbox.app.festive.RemoteChristmasCampaignConfig(
            enabled = xmasObj?.optBoolean("enabled", dx.enabled) ?: dx.enabled,
            startMonthDay = validMonthDay(xmasObj, "startMonthDay", dx.startMonthDay),
            endMonthDay = validMonthDay(xmasObj, "endMonthDay", dx.endMonthDay),
            visualEffectsEnabled = xmasObj?.optBoolean("visualEffectsEnabled", dx.visualEffectsEnabled) ?: dx.visualEffectsEnabled,
            santaHatEnabled = xmasObj?.optBoolean("santaHatEnabled", dx.santaHatEnabled) ?: dx.santaHatEnabled,
            greetingEnabled = xmasObj?.optBoolean("greetingEnabled", dx.greetingEnabled) ?: dx.greetingEnabled,
            greetingText = sanitizePlainText(xmasObj?.optString("greetingText", dx.greetingText) ?: dx.greetingText, 48)
                .ifBlank { dx.greetingText },
            greetingStartMonthDay = validMonthDay(xmasObj, "greetingStartMonthDay", dx.greetingStartMonthDay),
            greetingEndMonthDay = validMonthDay(xmasObj, "greetingEndMonthDay", dx.greetingEndMonthDay),
            modal = com.laterbox.app.festive.RemoteChristmasModalConfig(
                enabled = modalObj?.optBoolean("enabled", dm.enabled) ?: dm.enabled,
                headline = sanitizePlainText(modalObj?.optString("headline", dm.headline) ?: dm.headline, 80)
                    .ifBlank { dm.headline },
                message = sanitizePlainText(modalObj?.optString("message", dm.message) ?: dm.message, 400)
                    .ifBlank { dm.message },
                oncePerEventYear = modalObj?.optBoolean("oncePerEventYear", dm.oncePerEventYear) ?: dm.oncePerEventYear,
            ),
        )

        val nyObj = obj.optJSONObject("newYear")
        val dny = defaults.newYear
        val cdObj = nyObj?.optJSONObject("countdown")
        val dcd = dny.countdown
        val celObj = nyObj?.optJSONObject("celebration")
        val dcel = dny.celebration
        val newYear = com.laterbox.app.festive.RemoteNewYearCampaignConfig(
            enabled = nyObj?.optBoolean("enabled", dny.enabled) ?: dny.enabled,
            countdown = com.laterbox.app.festive.RemoteNewYearCountdownConfig(
                enabled = cdObj?.optBoolean("enabled", dcd.enabled) ?: dcd.enabled,
                leadDays = (cdObj?.optInt("leadDays", dcd.leadDays) ?: dcd.leadDays).coerceIn(1, 30),
                headerPresentationEnabled = cdObj?.optBoolean("headerPresentationEnabled", dcd.headerPresentationEnabled)
                    ?: dcd.headerPresentationEnabled,
                headerRotationIntervalSeconds = (cdObj?.optInt(
                    "headerRotationIntervalSeconds",
                    dcd.headerRotationIntervalSeconds,
                ) ?: dcd.headerRotationIntervalSeconds).coerceIn(4, 30),
            ),
            celebration = com.laterbox.app.festive.RemoteNewYearCelebrationConfig(
                enabled = celObj?.optBoolean("enabled", dcel.enabled) ?: dcel.enabled,
                headlineLine1 = sanitizePlainText(
                    celObj?.optString("headlineLine1", dcel.headlineLine1) ?: dcel.headlineLine1,
                    24,
                ).ifBlank { dcel.headlineLine1 },
                headlineLine2 = sanitizePlainText(
                    celObj?.optString("headlineLine2", dcel.headlineLine2) ?: dcel.headlineLine2,
                    24,
                ).ifBlank { dcel.headlineLine2 },
                message = sanitizePlainText(
                    celObj?.optString("message", dcel.message) ?: dcel.message,
                    400,
                ).ifBlank { dcel.message },
                fireworksEnabled = celObj?.optBoolean("fireworksEnabled", dcel.fireworksEnabled) ?: dcel.fireworksEnabled,
                fireworksIntensity = (celObj?.optInt("fireworksIntensity", dcel.fireworksIntensity)
                    ?: dcel.fireworksIntensity).coerceIn(0, 100),
                oncePerEventYear = celObj?.optBoolean("oncePerEventYear", dcel.oncePerEventYear) ?: dcel.oncePerEventYear,
            ),
        )

        return com.laterbox.app.festive.RemoteFestiveExperienceConfig(
            enabled = obj.optBoolean("enabled", false),
            winterAtmosphere = winterAtmosphere,
            christmas = christmas,
            newYear = newYear,
        )
    }

    private fun parseSeasonalCategoryRules(arr: org.json.JSONArray?): List<SeasonalCategoryRule> {
        if (arr == null || arr.length() == 0) return emptyList()
        val rules = mutableListOf<SeasonalCategoryRule>()
        for (i in 0 until minOf(arr.length(), 24)) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = sanitizePlainText(obj.optString("id", ""), 64)
            if (id.isBlank()) continue
            val startMonth = obj.optInt("startMonth", 0)
            val endMonth = obj.optInt("endMonth", 0)
            if (startMonth !in 1..12 || endMonth !in 1..12) continue
            val startDay = obj.optInt("startDay", 1).coerceIn(1, 31)
            val endDay = obj.optInt("endDay", 31).coerceIn(1, 31)
            val keywordsArr = obj.optJSONArray("keywords")
            val keywords = mutableListOf<String>()
            if (keywordsArr != null) {
                for (k in 0 until minOf(keywordsArr.length(), 20)) {
                    val kw = sanitizePlainText(keywordsArr.optString(k, ""), 48).lowercase()
                    if (kw.isNotBlank()) keywords += kw
                }
            }
            if (keywords.isEmpty()) continue
            rules += SeasonalCategoryRule(
                id = id,
                label = sanitizePlainText(obj.optString("label", ""), 80),
                startMonth = startMonth,
                startDay = startDay,
                endMonth = endMonth,
                endDay = endDay,
                keywords = keywords,
                boost = obj.optDouble("boost", 30.0).coerceIn(0.0, 100.0),
                enabled = obj.optBoolean("enabled", true),
            )
        }
        return rules
    }

    private fun parseNotificationPolicy(obj: org.json.JSONObject?): NotificationIntelligencePolicy {
        val d = NotificationIntelligencePolicy.DEFAULT
        if (obj == null) return d
        fun secs(key: String, fallbackMs: Long, minS: Long, maxS: Long): Long {
            val v = obj.optLong(key, fallbackMs / 1000L)
            return v.coerceIn(minS, maxS) * 1000L
        }
        fun boundedDouble(source: org.json.JSONObject?, key: String, fallback: Double, min: Double, max: Double): Double {
            if (source == null || !source.has(key)) return fallback
            val v = source.optDouble(key, fallback)
            return if (v.isFinite()) v.coerceIn(min, max) else fallback
        }
        val weightsObj = obj.optJSONObject("categoryWeights")
        val dw = d.categoryWeights
        val weights = com.laterbox.app.reminders.intelligence.NotificationCategoryWeights(
            moviesTv = boundedDouble(weightsObj, "movies_tv", dw.moviesTv, 0.0, 2.0),
            inboxDigest = boundedDouble(weightsObj, "inbox_digest", dw.inboxDigest, 0.0, 2.0),
            collections = boundedDouble(weightsObj, "collections", dw.collections, 0.0, 2.0),
            downloads = boundedDouble(weightsObj, "downloads", dw.downloads, 0.0, 2.0),
            reminders = boundedDouble(weightsObj, "reminders", dw.reminders, 0.0, 2.0),
            system = boundedDouble(weightsObj, "system", dw.system, 0.0, 2.0),
        )
        return NotificationIntelligencePolicy(
            globalPaused = obj.optBoolean("globalPaused", d.globalPaused),
            pausedReason = sanitizePlainText(obj.optString("pausedReason", ""), 240),
            moviesTvEnabled = obj.optBoolean("moviesTvNotificationsEnabled", d.moviesTvEnabled),
            timingPersonalizationEnabled = obj.optBoolean(
                "timingPersonalizationEnabled", d.timingPersonalizationEnabled
            ),
            dailyTier3Cap = obj.optInt("defaultDailyTier3Cap", d.dailyTier3Cap).coerceIn(0, 10),
            minTier3SpacingMs = secs("minTier3SpacingSeconds", d.minTier3SpacingMs, 300L, 604800L),
            moviesNudgeCooldownMs = secs("moviesNudgeCooldownSeconds", d.moviesNudgeCooldownMs, 3600L, 2592000L),
            fatigueCooldownMultiplier = boundedDouble(
                obj, "fatigueCooldownMultiplier", d.fatigueCooldownMultiplier, 1.0, 5.0
            ),
            minRelevanceThreshold = boundedDouble(
                obj, "minRelevanceThreshold", d.minRelevanceThreshold, 0.0, 1.0
            ),
            maxPendingDeferredPerCategory = obj.optInt(
                "maxPendingDeferredPerCategory", d.maxPendingDeferredPerCategory
            ).coerceIn(1, 10),
            categoryWeights = weights,
        )
    }

    fun isAllowedDestination(destination: String): Boolean {
        val clean = destination.trim()
        if (clean.isEmpty()) return true
        if (clean in RemoteCapabilities.SUPPORTED_DESTINATIONS) return true
        if (clean.startsWith("https://", ignoreCase = true) &&
            clean.length <= 256 &&
            !unsafeMarkupRegex.containsMatchIn(clean) &&
            !clean.any { it.isWhitespace() }
        ) {
            val uri = runCatching { URI(clean) }.getOrNull() ?: return false
            return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        }
        return false
    }

    fun evaluateAnnouncementDiagnostics(
        rawJson: String,
        clientVersionCode: Int,
        targetSurface: RemoteUiSurface? = null,
        dismissedIds: Set<String> = emptySet(),
    ): List<RemoteNoticeDiagnostic> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val announcementsArr = root.optJSONArray("announcements") ?: return emptyList()
        val seenIds = mutableSetOf<String>()
        val includedCandidates = mutableListOf<RemoteAnnouncementItem>()
        val results = mutableListOf<RemoteNoticeDiagnostic>()

        for (i in 0 until minOf(announcementsArr.length(), 20)) {
            val obj = announcementsArr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val minVersion = obj.optInt("minVersionCode", 0).coerceIn(0, 1_000_000)
            val maxVersion = obj.optInt("maxVersionCode", 0).coerceIn(0, 1_000_000)
            val severity = RemoteAnnouncementSeverity.fromWire(obj.optString("severity", "info"))

            val rejection = when {
                !safeIdRegex.matches(id) -> NoticeExclusionReason.INVALID_ID
                !seenIds.add(id) -> NoticeExclusionReason.DUPLICATE_ID
                !obj.optBoolean("enabled", true) -> NoticeExclusionReason.DISABLED
                clientVersionCode > 0 && minVersion > 0 && clientVersionCode < minVersion -> NoticeExclusionReason.VERSION_BELOW_MIN
                clientVersionCode > 0 && maxVersion > 0 && clientVersionCode > maxVersion -> NoticeExclusionReason.VERSION_ABOVE_MAX
                sanitizePlainText(obj.optString("message", ""), 500).isBlank() -> NoticeExclusionReason.EMPTY_MESSAGE
                else -> null
            }
            if (rejection != null) {
                results += RemoteNoticeDiagnostic(
                    id = id.ifEmpty { "index-$i" },
                    reason = rejection,
                    minVersionCode = minVersion,
                    maxVersionCode = maxVersion,
                    severity = severity,
                )
                continue
            }

            val parsed = parseAnnouncement(obj, clientVersionCode) ?: continue
            if (targetSurface != null && !parsed.targetsSurface(targetSurface)) {
                results += RemoteNoticeDiagnostic(
                    id = parsed.id,
                    reason = NoticeExclusionReason.SURFACE_MISMATCH,
                    minVersionCode = minVersion,
                    maxVersionCode = maxVersion,
                    severity = severity,
                )
                continue
            }
            if (parsed.dismissible && (parsed.id in dismissedIds || parsed.dismissalKey() in dismissedIds)) {
                results += RemoteNoticeDiagnostic(
                    id = parsed.id,
                    reason = NoticeExclusionReason.DISMISSED,
                    minVersionCode = minVersion,
                    maxVersionCode = maxVersion,
                    severity = severity,
                )
                continue
            }
            includedCandidates += parsed
        }

        val sorted = includedCandidates.sortedBy { item ->
            when (item.severity) {
                RemoteAnnouncementSeverity.CRITICAL -> 0
                RemoteAnnouncementSeverity.WARNING -> 1
                RemoteAnnouncementSeverity.INFO -> 2
            }
        }
        sorted.forEachIndexed { idx, item ->
            results += RemoteNoticeDiagnostic(
                id = item.id,
                reason = if (idx < 5) NoticeExclusionReason.NONE else NoticeExclusionReason.OVER_LIMIT,
                minVersionCode = item.minVersionCode,
                maxVersionCode = item.maxVersionCode,
                severity = item.severity,
            )
        }
        return results
    }

    private fun parseAndResolveHeroImageUrl(rawUrl: String, backendBaseUrl: String): String {
        val clean = rawUrl.trim()
        if (clean.isEmpty() || unsafeMarkupRegex.containsMatchIn(clean)) return ""
        if (safeAssetPathRegex.matches(clean)) {
            val base = backendBaseUrl.trim().trimEnd('/')
            return if (base.startsWith("https://", ignoreCase = true) || base.startsWith("http://", ignoreCase = true)) {
                "$base$clean"
            } else {
                clean
            }
        }
        if (clean.startsWith("https://", ignoreCase = true) && clean.length <= 512) {
            return clean
        }
        return ""
    }

    fun serializeToJson(snapshot: RemoteConfigSnapshot): String {
        val root = JSONObject()
        root.put("schemaVersion", snapshot.schemaVersion)
        root.put("revision", snapshot.revision)
        root.put("publishedAt", snapshot.publishedAt)
        root.put("expiresAt", snapshot.expiresAt ?: JSONObject.NULL)

        val general = JSONObject()
        general.put("minRefreshIntervalSeconds", snapshot.general.minRefreshIntervalSeconds)
        general.put("staleCacheMaxAgeSeconds", snapshot.general.staleCacheMaxAgeSeconds)
        root.put("general", general)

        val vp = JSONObject()
        vp.put("minimumSupportedVersionCode", snapshot.versionPolicy.minimumSupportedVersionCode)
        vp.put("recommendedVersionCode", snapshot.versionPolicy.recommendedVersionCode)
        vp.put("enforcementEnabled", snapshot.versionPolicy.isEnforceModeActive)
        vp.put("enforcementMode", snapshot.versionPolicy.normalizedEnforcementMode)
        vp.put("minimumSupportedTag", snapshot.versionPolicy.minimumSupportedTag)
        vp.put("recommendedTag", snapshot.versionPolicy.recommendedTag)
        vp.put("updateMessage", snapshot.versionPolicy.updateMessage)
        root.put("versionPolicy", vp)

        val maint = JSONObject()
        maint.put("enabled", snapshot.maintenance.enabled)
        maint.put("mode", snapshot.maintenance.mode.wireValue)
        maint.put("title", snapshot.maintenance.title)
        maint.put("message", snapshot.maintenance.message)
        maint.put("allowLocalOfflineAccess", snapshot.maintenance.allowLocalOfflineAccess)
        maint.put("showBannerInNormalMode", snapshot.maintenance.showBannerInNormalMode)
        maint.put("bannerTone", snapshot.maintenance.bannerTone.wireValue)
        maint.put("starts_at", snapshot.maintenance.startsAt ?: JSONObject.NULL)
        maint.put("ends_at", snapshot.maintenance.endsAt ?: JSONObject.NULL)
        maint.put("expires_at", snapshot.maintenance.expiresAt ?: JSONObject.NULL)
        root.put("maintenance", maint)

        val announcementsArr = JSONArray()
        snapshot.announcements.forEach { ann ->
            announcementsArr.put(
                JSONObject().apply {
                    put("id", ann.id)
                    put("title", ann.title)
                    put("message", ann.message)
                    put("severity", ann.severity.wireValue)
                    put("surface", ann.surface.wireValue)
                    put(
                        "surfaces",
                        JSONArray().apply {
                            val effective = ann.surfaces.ifEmpty { listOf(ann.surface) }
                            effective.forEach { put(it.wireValue) }
                        }
                    )
                    put("dismissible", ann.dismissible)
                    put("actionLabel", ann.actionLabel)
                    put("actionDestination", ann.actionDestination)
                    put("minVersionCode", ann.minVersionCode)
                    put("maxVersionCode", ann.maxVersionCode)
                    put("enabled", ann.enabled)
                    put("starts_at", ann.startsAt ?: JSONObject.NULL)
                    put("ends_at", ann.endsAt ?: JSONObject.NULL)
                    put("expires_at", ann.expiresAt ?: JSONObject.NULL)
                }
            )
        }
        root.put("announcements", announcementsArr)

        val featuresObj = JSONObject()
        snapshot.features.toSortedMap().forEach { (k, v) ->
            featuresObj.put(k, v)
        }
        root.put("features", featuresObj)

        val analyticsObj = JSONObject()
        analyticsObj.put("collectionEnabled", snapshot.analyticsCollectionEnabled)
        analyticsObj.put("pausedReason", snapshot.analyticsPausedReason)
        root.put("analytics", analyticsObj)

        val np = snapshot.notificationPolicy
        val notifObj = JSONObject()
        notifObj.put("globalPaused", np.globalPaused)
        notifObj.put("pausedReason", np.pausedReason)
        notifObj.put("moviesTvNotificationsEnabled", np.moviesTvEnabled)
        notifObj.put("timingPersonalizationEnabled", np.timingPersonalizationEnabled)
        notifObj.put("defaultDailyTier3Cap", np.dailyTier3Cap)
        notifObj.put("minTier3SpacingSeconds", np.minTier3SpacingMs / 1000L)
        notifObj.put("moviesNudgeCooldownSeconds", np.moviesNudgeCooldownMs / 1000L)
        notifObj.put("fatigueCooldownMultiplier", np.fatigueCooldownMultiplier)
        notifObj.put("minRelevanceThreshold", np.minRelevanceThreshold)
        root.put("notifications", notifObj)

        val compsArr = JSONArray()
        snapshot.ui.components.forEach { comp ->
            compsArr.put(
                JSONObject().apply {
                    put("id", comp.id)
                    put("type", comp.type)
                    put("surface", comp.surface.wireValue)
                    put("visible", comp.visible)
                    put("order", comp.order)
                    put("minVersionCode", comp.minVersionCode)
                    put("maxVersionCode", comp.maxVersionCode)
                    put("railId", comp.railId ?: JSONObject.NULL)
                    put("title", comp.title)
                    put("subtitle", comp.subtitle)
                    put("severity", comp.severity.wireValue)
                    put("dismissible", comp.dismissible)
                    put("maxItems", comp.maxItems)
                    put("autoAdvanceMs", comp.autoAdvanceMs)
                    put("actionLabel", comp.actionLabel)
                    put("actionDestination", comp.actionDestination)
                    if (comp.slides.isNotEmpty()) {
                        put(
                            "slides",
                            JSONArray().apply {
                                comp.slides.forEach { slide ->
                                    put(
                                        JSONObject().apply {
                                            put("id", slide.id)
                                            put("imageUrl", slide.imageUrl)
                                            put("heading", slide.heading)
                                            put("subtitle", slide.subtitle)
                                            put("actionLabel", slide.actionLabel)
                                            put("actionDestination", slide.actionDestination)
                                            put("enabled", slide.enabled)
                                            put("order", slide.order)
                                        }
                                    )
                                }
                            }
                        )
                    }
                }
            )
        }
        root.put("ui", JSONObject().apply { put("components", compsArr) })

        val fe = snapshot.festiveExperience
        root.put(
            "festiveExperience",
            JSONObject().apply {
                put("enabled", fe.enabled)
                put(
                    "winterAtmosphere",
                    JSONObject().apply {
                        put("enabled", fe.winterAtmosphere.enabled)
                        put("snowEnabled", fe.winterAtmosphere.snowEnabled)
                        put("snowIntensity", fe.winterAtmosphere.snowIntensity)
                        put("frostedHeaderEnabled", fe.winterAtmosphere.frostedHeaderEnabled)
                        put("frostedDockEnabled", fe.winterAtmosphere.frostedDockEnabled)
                        put("startMonthDay", fe.winterAtmosphere.startMonthDay)
                        put("endMonthDay", fe.winterAtmosphere.endMonthDay)
                    }
                )
                put(
                    "christmas",
                    JSONObject().apply {
                        put("enabled", fe.christmas.enabled)
                        put("startMonthDay", fe.christmas.startMonthDay)
                        put("endMonthDay", fe.christmas.endMonthDay)
                        put("visualEffectsEnabled", fe.christmas.visualEffectsEnabled)
                        put("santaHatEnabled", fe.christmas.santaHatEnabled)
                        put("greetingEnabled", fe.christmas.greetingEnabled)
                        put("greetingText", fe.christmas.greetingText)
                        put("greetingStartMonthDay", fe.christmas.greetingStartMonthDay)
                        put("greetingEndMonthDay", fe.christmas.greetingEndMonthDay)
                        put(
                            "modal",
                            JSONObject().apply {
                                put("enabled", fe.christmas.modal.enabled)
                                put("headline", fe.christmas.modal.headline)
                                put("message", fe.christmas.modal.message)
                                put("oncePerEventYear", fe.christmas.modal.oncePerEventYear)
                            }
                        )
                    }
                )
                put(
                    "newYear",
                    JSONObject().apply {
                        put("enabled", fe.newYear.enabled)
                        put(
                            "countdown",
                            JSONObject().apply {
                                put("enabled", fe.newYear.countdown.enabled)
                                put("leadDays", fe.newYear.countdown.leadDays)
                                put("headerPresentationEnabled", fe.newYear.countdown.headerPresentationEnabled)
                                put("headerRotationIntervalSeconds", fe.newYear.countdown.headerRotationIntervalSeconds)
                            }
                        )
                        put(
                            "celebration",
                            JSONObject().apply {
                                put("enabled", fe.newYear.celebration.enabled)
                                put("headlineLine1", fe.newYear.celebration.headlineLine1)
                                put("headlineLine2", fe.newYear.celebration.headlineLine2)
                                put("message", fe.newYear.celebration.message)
                                put("fireworksEnabled", fe.newYear.celebration.fireworksEnabled)
                                put("fireworksIntensity", fe.newYear.celebration.fireworksIntensity)
                                put("oncePerEventYear", fe.newYear.celebration.oncePerEventYear)
                            }
                        )
                    }
                )
            }
        )

        return root.toString()
    }

    private fun parseAnnouncement(obj: JSONObject, clientVersionCode: Int): RemoteAnnouncementItem? {
        val id = obj.optString("id", "").trim()
        if (!safeIdRegex.matches(id)) return null
        val enabled = obj.optBoolean("enabled", true)
        if (!enabled) return null
        val minVersion = obj.optInt("minVersionCode", 0).coerceIn(0, 1_000_000)
        val maxVersion = obj.optInt("maxVersionCode", 0).coerceIn(0, 1_000_000)
        if (clientVersionCode > 0) {
            if (minVersion > 0 && clientVersionCode < minVersion) return null
            if (maxVersion > 0 && clientVersionCode > maxVersion) return null
        }

        val title = sanitizePlainText(obj.optString("title", ""), 120)
        val message = sanitizePlainText(obj.optString("message", ""), 500)
        if (message.isBlank()) return null

        val rawDest = obj.optString("actionDestination", "").trim()
        val safeDest = if (isAllowedDestination(rawDest)) rawDest else ""

        val primarySurface = RemoteUiSurface.fromWire(obj.optString("surface", "inbox"))
        val surfacesArr = obj.optJSONArray("surfaces")
        val parsedSurfaces = buildList {
            if (surfacesArr != null) {
                for (i in 0 until minOf(surfacesArr.length(), 6)) {
                    val sRaw = surfacesArr.optString(i, "")
                    if (sRaw.isNotBlank()) {
                        val mapped = RemoteUiSurface.fromWire(sRaw)
                        if (mapped !in this) add(mapped)
                    }
                }
            }
            if (isEmpty()) add(primarySurface)
        }

        return RemoteAnnouncementItem(
            id = id,
            title = title,
            message = message,
            severity = RemoteAnnouncementSeverity.fromWire(obj.optString("severity", "info")),
            surface = parsedSurfaces.first(),
            surfaces = parsedSurfaces,
            dismissible = obj.optBoolean("dismissible", true),
            actionLabel = if (safeDest.isEmpty()) "" else sanitizePlainText(obj.optString("actionLabel", ""), 40),
            actionDestination = safeDest,
            minVersionCode = minVersion,
            maxVersionCode = maxVersion,
            enabled = true,
            startsAt = obj.optNullableTimestamp("starts_at"),
            endsAt = obj.optNullableTimestamp("ends_at"),
            expiresAt = obj.optNullableTimestamp("expires_at"),
        )
    }

    private fun parseUiComponent(
        obj: JSONObject,
        clientVersionCode: Int,
        backendBaseUrl: String = "",
    ): RemoteUiComponent? {
        val id = obj.optString("id", "").trim()
        val type = obj.optString("type", "").trim()
        if (!safeIdRegex.matches(id)) return null
        if (type !in RemoteCapabilities.SUPPORTED_UI_COMPONENT_TYPES) return null

        val minVersion = obj.optInt("minVersionCode", 0).coerceIn(0, 1_000_000)
        val maxVersion = obj.optInt("maxVersionCode", 0).coerceIn(0, 1_000_000)
        if (clientVersionCode > 0) {
            if (minVersion > 0 && clientVersionCode < minVersion) return null
            if (maxVersion > 0 && clientVersionCode > maxVersion) return null
        }

        val railIdRaw = obj.opt("railId")
            ?.takeIf { it != JSONObject.NULL }
            ?.toString()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (type == RemoteCapabilities.TYPE_CONTENT_RAIL) {
            if (railIdRaw == null || railIdRaw !in RemoteCapabilities.SUPPORTED_RAIL_IDS) {
                return null
            }
        }

        val title = sanitizePlainText(obj.optString("title", ""), 120)
        val subtitle = sanitizePlainText(obj.optString("subtitle", ""), 300)
        val rawDest = obj.optString("actionDestination", "").trim()
        val safeDest = if (isAllowedDestination(rawDest)) rawDest else ""

        if (type == RemoteCapabilities.TYPE_ANNOUNCEMENT_BANNER && title.isBlank() && subtitle.isBlank()) return null
        if (type == RemoteCapabilities.TYPE_FEATURED_CALLOUT_CARD && (title.isBlank() || safeDest.isBlank())) {
            return null
        }

        val slides = mutableListOf<RemoteHeroSlide>()
        if (type == RemoteCapabilities.TYPE_HERO_CAROUSEL) {
            val slidesArr = obj.optJSONArray("slides")
            val seenSlideIds = mutableSetOf<String>()
            if (slidesArr != null) {
                for (i in 0 until minOf(slidesArr.length(), 12)) {
                    val sObj = slidesArr.optJSONObject(i) ?: continue
                    val slideId = sObj.optString("id", "").trim()
                    if (!safeIdRegex.matches(slideId) || !seenSlideIds.add(slideId)) continue
                    val slideEnabled = sObj.optBoolean("enabled", true)
                    val safeImg = parseAndResolveHeroImageUrl(sObj.optString("imageUrl", ""), backendBaseUrl)
                    val sHeading = sanitizePlainText(sObj.optString("heading", ""), 120)
                    if (slideEnabled && safeImg.isBlank() && sHeading.isBlank()) continue
                    val sDestRaw = sObj.optString("actionDestination", "").trim()
                    val sSafeDest = if (isAllowedDestination(sDestRaw)) sDestRaw else ""
                    slides += RemoteHeroSlide(
                        id = slideId,
                        imageUrl = safeImg,
                        heading = sHeading,
                        subtitle = sanitizePlainText(sObj.optString("subtitle", ""), 240),
                        actionLabel = if (sSafeDest.isEmpty()) "" else sanitizePlainText(sObj.optString("actionLabel", ""), 40),
                        actionDestination = sSafeDest,
                        enabled = slideEnabled,
                        order = sObj.optInt("order", i * 10).coerceIn(0, 500),
                    )
                }
            }
            slides.sortBy { it.order }
        }

        return RemoteUiComponent(
            id = id,
            type = type,
            surface = RemoteUiSurface.fromWire(obj.optString("surface", "movies")),
            visible = obj.optBoolean("visible", true),
            order = obj.optInt("order", 0).coerceIn(0, 500),
            minVersionCode = minVersion,
            maxVersionCode = maxVersion,
            railId = railIdRaw,
            title = title,
            subtitle = subtitle,
            severity = RemoteAnnouncementSeverity.fromWire(obj.optString("severity", "info")),
            dismissible = obj.optBoolean("dismissible", true),
            maxItems = obj.optInt("maxItems", 12).coerceIn(1, 50),
            autoAdvanceMs = obj.optInt("autoAdvanceMs", 6000).coerceIn(2000, 30000),
            actionLabel = if (safeDest.isEmpty()) "" else sanitizePlainText(obj.optString("actionLabel", ""), 40),
            actionDestination = safeDest,
            slides = slides,
        )
    }

    private fun JSONObject?.optNullableTimestamp(key: String): String? {
        if (this == null || !has(key) || isNull(key)) return null
        return optString(key, "").trim().takeIf {
            it.isNotEmpty() && !it.equals("null", ignoreCase = true)
        }
    }

    private fun sanitizePlainText(raw: String, maxLen: Int): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || unsafeMarkupRegex.containsMatchIn(trimmed)) {
            return ""
        }
        return if (trimmed.length > maxLen) trimmed.substring(0, maxLen) else trimmed
    }
}
