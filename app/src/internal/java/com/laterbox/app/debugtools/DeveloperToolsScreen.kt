package com.laterbox.app.debugtools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.laterbox.app.BuildConfig
import com.laterbox.app.di.AppContainer
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxSecondaryButton
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun DeveloperToolsScreen(
    environmentManager: InternalEnvironmentManager,
    appContainer: AppContainer,
    onBackClick: () -> Unit,
    onCheckForUpdates: () -> Unit,
    isCheckingUpdate: Boolean,
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val status by environmentManager.status.collectAsState()
    var stagingUrlDraft by remember(status.stagingUrl) { mutableStateOf(status.stagingUrl) }
    var showProductionConfirm by remember { mutableStateOf(false) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }

    val clearEnvironmentCaches: () -> Unit = {
        scope.launch {
            runCatching { appContainer.homepageCompositionSnapshotStore.clearAllSnapshots() }
            runCatching { appContainer.remoteConfigManager.onBackendEnvironmentChanged() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.backgroundPrimary)
                .padding(horizontal = spacing.base, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LaterboxIconButton(
                iconRes = LaterboxIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = onBackClick,
            )
            Spacer(modifier = Modifier.width(spacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Developer Tools",
                    style = typography.displayLarge,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Laterbox Debug • ${status.indicatorLabel}",
                    style = typography.metaText,
                    color = environmentBadgeColor(status),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.base, vertical = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            feedbackBanner?.let { msg ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(spacing.radiusMedium))
                        .background(colors.surfaceSecondary)
                        .border(spacing.hairline, colors.accentPrimary.copy(alpha = 0.5f), RoundedCornerShape(spacing.radiusMedium))
                        .padding(spacing.md)
                ) {
                    Text(
                        text = msg,
                        style = typography.metaText,
                        color = colors.textPrimary,
                    )
                }
            }

            // 1. Environment Switcher
            DevSectionCard(title = "Backend Environment") {
                EnvironmentStatusPill(status = status)

                if (status.isStagingNotConfigured) {
                    Text(
                        text = "Fail-closed active: Staging URL is a placeholder or unreachable. Backend calls are blocked instead of falling back to Production.",
                        style = typography.metaText,
                        color = Color(0xFFF59E0B),
                    )
                } else if (status.environment == BackendEnvironment.PRODUCTION) {
                    Text(
                        text = "Connected to Production (api.laterbox.xyz). Real account data and production services are active. Destructive developer utilities are locked.",
                        style = typography.metaText,
                        color = Color(0xFFEF4444),
                    )
                }

                OutlinedTextField(
                    value = stagingUrlDraft,
                    onValueChange = { stagingUrlDraft = it },
                    label = { Text("Staging API Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    LaterboxSecondaryButton(
                        text = if (status.isProbing) "Probing..." else "Save & Probe /health",
                        onClick = {
                            environmentManager.updateStagingUrl(stagingUrlDraft, clearEnvironmentCaches)
                            feedbackBanner = "Updated Staging URL and started /health probe."
                        },
                        modifier = Modifier.weight(1f),
                    )
                    LaterboxSecondaryButton(
                        text = "Reset Default",
                        onClick = {
                            environmentManager.resetStagingUrlToDefault(clearEnvironmentCaches)
                            feedbackBanner = "Reset Staging URL to default placeholder."
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                status.lastProbeCode?.let { code ->
                    Text(
                        text = "Last /health probe: HTTP $code ${status.lastProbeError ?: "(OK)"}",
                        style = typography.metaText,
                        color = colors.textSecondary,
                    )
                } ?: status.lastProbeError?.let { err ->
                    Text(
                        text = "Last /health probe failed: $err",
                        style = typography.metaText,
                        color = colors.textSecondary,
                    )
                }

                if (status.environment == BackendEnvironment.STAGING) {
                    LaterboxSecondaryButton(
                        text = "Switch to Production (Requires Confirmation)",
                        onClick = { showProductionConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LaterboxSecondaryButton(
                        text = "Switch Back to Staging",
                        onClick = {
                            environmentManager.switchToStaging(clearEnvironmentCaches)
                            feedbackBanner = "Switched back to Staging environment."
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // 2. Build Info
            DevSectionCard(title = "Build Info") {
                InfoRow("App Name", "Laterbox Debug")
                InfoRow("Package ID", BuildConfig.APPLICATION_ID)
                InfoRow("Channel", BuildConfig.APP_CHANNEL)
                InfoRow("Version Name", BuildConfig.VERSION_NAME)
                InfoRow("Internal Build #", BuildConfig.INTERNAL_BUILD_NUMBER.toString())
                InfoRow("Version Code", BuildConfig.VERSION_CODE.toString())
                InfoRow("Git Commit", BuildConfig.GIT_COMMIT_SHA)
                InfoRow("Build Timestamp", BuildConfig.BUILD_TIMESTAMP_UTC)
                InfoRow("Update Repo", BuildConfig.DEBUG_UPDATE_REPO)
                InfoRow("Expected Signer SHA-256", BuildConfig.EXPECTED_INTERNAL_SIGNER_SHA256)
            }

            // 3. Diagnostics & Staging Updates
            DevSectionCard(title = "Diagnostics & Staging Updates") {
                InfoRow(
                    "Active Base URL",
                    status.activeBaseUrl.ifBlank { "<blocked: staging not configured>" },
                )
                InfoRow("Backend Calls Allowed", environmentManager.isBackendOperationAllowed().toString())
                InfoRow("Analytics Allowed", environmentManager.isAnalyticsAllowed().toString())

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    LaterboxSecondaryButton(
                        text = if (isCheckingUpdate) "Checking..." else "Check Debug Update",
                        onClick = onCheckForUpdates,
                        modifier = Modifier.weight(1f),
                    )
                    LaterboxSecondaryButton(
                        text = "Copy Redacted Info",
                        onClick = {
                            scope.launch {
                                val installId = runCatching {
                                    appContainer.userPreferencesRepository.getOrCreateInstallId()
                                }.getOrDefault("")
                                val redactedId = if (installId.length > 8) "${installId.take(4)}...${installId.takeLast(4)}" else "<none>"
                                val payload = JSONObject().apply {
                                    put("app", "Laterbox Debug")
                                    put("packageId", BuildConfig.APPLICATION_ID)
                                    put("channel", BuildConfig.APP_CHANNEL)
                                    put("versionName", BuildConfig.VERSION_NAME)
                                    put("versionCode", BuildConfig.VERSION_CODE)
                                    put("commit", BuildConfig.GIT_COMMIT_SHA)
                                    put("environment", status.indicatorLabel)
                                    put("activeBaseUrl", status.activeBaseUrl.ifBlank { "BLOCKED" })
                                    put("stagingState", status.stagingState.name)
                                    put("lastProbeCode", status.lastProbeCode)
                                    put("installIdRedacted", redactedId)
                                }.toString(2)
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Laterbox Debug Diagnostics", payload))
                                feedbackBanner = "Copied redacted diagnostics JSON to clipboard."
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // 4. Testing Utilities (Locked in Production)
            DevSectionCard(title = "Testing Utilities") {
                if (!status.isDestructiveToolsEnabled) {
                    Text(
                        text = "Locked while connected to Production. Switch to Staging to enable cache resets and test utilities.",
                        style = typography.metaText,
                        color = Color(0xFFEF4444),
                    )
                } else {
                    LaterboxSecondaryButton(
                        text = "Clear Remote Config & Composition Cache",
                        onClick = {
                            clearEnvironmentCaches()
                            feedbackBanner = "Cleared composition snapshots and triggered remote config refresh."
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LaterboxSecondaryButton(
                        text = "Clear App Safe Caches",
                        onClick = {
                            scope.launch {
                                runCatching { appContainer.appStorageManager.clearSafeCaches() }
                                feedbackBanner = "Cleared safe app caches."
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LaterboxSecondaryButton(
                        text = "Reset Activity Counters",
                        onClick = {
                            scope.launch {
                                runCatching { appContainer.userPreferencesRepository.resetActivityCounters() }
                                feedbackBanner = "Reset local activity counters."
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LaterboxSecondaryButton(
                        text = "Reset Analytics Install ID",
                        onClick = {
                            scope.launch {
                                runCatching { appContainer.analyticsTracker.resetInstallId() }
                                feedbackBanner = "Rotated analytics install ID."
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // 5. Festive Experience Simulator (Internal Debug Build Only)
            val activeFestiveOverride by com.laterbox.app.festive.FestiveSimulationController
                .overrideState.collectAsState()
            DevSectionCard(title = "Festive Experience Simulator (Debug Only)") {
                InfoRow(
                    "Active Simulation",
                    activeFestiveOverride?.label ?: "Off (using live remote config & device clock)",
                )
                Text(
                    text = "Simulates seasonal dates, snow intensity, header rotations, and overlays locally using an injectable clock. Never modifies real dismissal persistence or remote config.",
                    style = typography.metaText,
                    color = colors.textSecondary,
                )

                fun activatePreset(
                    label: String,
                    month: Int,
                    day: Int,
                    hour: Int,
                    minute: Int,
                    second: Int,
                    snowIntensity: Int = 45,
                    christmasEnabled: Boolean = true,
                    newYearEnabled: Boolean = true,
                    modalEnabled: Boolean = true,
                    celebrationEnabled: Boolean = true,
                ) {
                    val zone = java.time.ZoneId.systemDefault()
                    val year = if (month == 1) java.time.LocalDate.now(zone).year + 1 else java.time.LocalDate.now(zone).year
                    val instant = java.time.ZonedDateTime.of(year, month, day, hour, minute, second, 0, zone).toInstant()
                    val cfg = com.laterbox.app.festive.RemoteFestiveExperienceConfig(
                        enabled = true,
                        winterAtmosphere = com.laterbox.app.festive.RemoteWinterAtmosphereConfig(
                            enabled = true,
                            snowEnabled = snowIntensity > 0,
                            snowIntensity = snowIntensity,
                            frostedHeaderEnabled = true,
                            frostedDockEnabled = true,
                        ),
                        christmas = com.laterbox.app.festive.RemoteChristmasCampaignConfig(
                            enabled = christmasEnabled,
                            visualEffectsEnabled = true,
                            santaHatEnabled = true,
                            greetingEnabled = true,
                            modal = com.laterbox.app.festive.RemoteChristmasModalConfig(
                                enabled = modalEnabled,
                            ),
                        ),
                        newYear = com.laterbox.app.festive.RemoteNewYearCampaignConfig(
                            enabled = newYearEnabled,
                            countdown = com.laterbox.app.festive.RemoteNewYearCountdownConfig(
                                enabled = true,
                                leadDays = 7,
                                headerPresentationEnabled = true,
                                headerRotationIntervalSeconds = 5,
                            ),
                            celebration = com.laterbox.app.festive.RemoteNewYearCelebrationConfig(
                                enabled = celebrationEnabled,
                                fireworksEnabled = true,
                                fireworksIntensity = 65,
                            ),
                        ),
                    )
                    com.laterbox.app.festive.FestiveSimulationController.applyOverride(
                        com.laterbox.app.festive.FestiveDebugOverride(
                            label = label,
                            configOverride = cfg,
                            simulatedBaseInstant = instant,
                            simulatedZoneId = zone,
                        )
                    )
                    feedbackBanner = "Festive simulation active: $label. Navigate back to Home/Inbox/Watch/Profile to inspect."
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    LaterboxSecondaryButton(
                        text = "Low Snow (20%)",
                        onClick = { activatePreset("Winter · Low Snow (Dec 20)", 12, 20, 14, 0, 0, snowIntensity = 20, modalEnabled = false) },
                        modifier = Modifier.weight(1f),
                    )
                    LaterboxSecondaryButton(
                        text = "Med Snow (45%)",
                        onClick = { activatePreset("Winter · Med Snow (Dec 20)", 12, 20, 14, 0, 0, snowIntensity = 45, modalEnabled = false) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    LaterboxSecondaryButton(
                        text = "High Snow (85%)",
                        onClick = { activatePreset("Winter · High Snow (Dec 20)", 12, 20, 14, 0, 0, snowIntensity = 85, modalEnabled = false) },
                        modifier = Modifier.weight(1f),
                    )
                    LaterboxSecondaryButton(
                        text = "0% Snow + Dock Ice",
                        onClick = { activatePreset("Winter · 0% Snow + Frost (Dec 20)", 12, 20, 14, 0, 0, snowIntensity = 0, modalEnabled = false) },
                        modifier = Modifier.weight(1f),
                    )
                }
                LaterboxSecondaryButton(
                    text = "Dec 25: Christmas Modal + Hat + Overlap Rotation",
                    onClick = { activatePreset("Christmas Day + Overlap (Dec 25 10:00)", 12, 25, 10, 0, 0, snowIntensity = 45) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LaterboxSecondaryButton(
                    text = "Dec 28: New Year Countdown (> 24h)",
                    onClick = { activatePreset("New Year Countdown >24h (Dec 28 14:30)", 12, 28, 14, 30, 0, snowIntensity = 40, christmasEnabled = false) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LaterboxSecondaryButton(
                    text = "Dec 31 23:59:45: Countdown <24h → Midnight",
                    onClick = { activatePreset("New Year Final 15s (Dec 31 23:59:45)", 12, 31, 23, 59, 45, snowIntensity = 50, christmasEnabled = false) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LaterboxSecondaryButton(
                    text = "Jan 1 00:00:05: Full-Screen New Year Celebration",
                    onClick = { activatePreset("New Year Celebration (Jan 1 00:00:05)", 1, 1, 0, 0, 5, snowIntensity = 35, christmasEnabled = false) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    LaterboxSecondaryButton(
                        text = "Reset Sim Dismissals",
                        onClick = {
                            com.laterbox.app.festive.FestiveSimulationController.resetSimulatedDismissals()
                            feedbackBanner = "Reset simulated modal/celebration dismissals."
                        },
                        modifier = Modifier.weight(1f),
                    )
                    LaterboxSecondaryButton(
                        text = "Clear All Overrides",
                        onClick = {
                            com.laterbox.app.festive.FestiveSimulationController.clear()
                            feedbackBanner = "Cleared all festive simulation overrides."
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(modifier = Modifier.navigationBarsPadding().height(32.dp))
        }
    }

    if (showProductionConfirm) {
        AlertDialog(
            onDismissRequest = { showProductionConfirm = false },
            title = { Text("Switch to Production Backend?") },
            text = {
                Text(
                    "You are about to connect Laterbox Debug to the live Production backend (api.laterbox.xyz). " +
                        "Real account data and production services will be used, and destructive developer utilities will be disabled."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showProductionConfirm = false
                        environmentManager.switchToProduction(confirmed = true, onClearCaches = clearEnvironmentCaches)
                        feedbackBanner = "Switched to Production. Destructive tools are now locked."
                    }
                ) {
                    Text("Connect to Production", color = Color(0xFFEF4444))
                }
            },
            dismissButton = {
                TextButton(onClick = { showProductionConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun DevSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(spacing.radiusMedium))
            .background(colors.surfacePrimary)
            .border(spacing.hairline, colors.borderSubtle, RoundedCornerShape(spacing.radiusMedium))
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = title,
            style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
        )
        content()
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = label, style = typography.metaText, color = colors.textSecondary)
        Text(
            text = value,
            style = typography.metaText.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun EnvironmentStatusPill(status: InternalEnvironmentStatus) {
    val accent = environmentBadgeColor(status)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.16f))
            .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = status.indicatorLabel,
            style = LaterboxTheme.typography.metaText.copy(fontWeight = FontWeight.Bold),
            color = accent,
        )
    }
}

internal fun environmentBadgeColor(status: InternalEnvironmentStatus): Color = when {
    status.environment == BackendEnvironment.PRODUCTION -> Color(0xFFEF4444)
    status.isStagingNotConfigured -> Color(0xFFF59E0B)
    else -> Color(0xFF38BDF8)
}
