package com.laterbox.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.laterbox.app.data.preferences.ThemeMode
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.diagnostics.LocalLibraryMetrics
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxShapeTokens
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.update.AppUpdateInfo

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    onThemeModeChange: (ThemeMode) -> Unit,
    onNavigateToAppearanceProfile: () -> Unit,
    onNavigateToRemindersAi: () -> Unit,
    onNavigateToCaptureShortcuts: () -> Unit,
    onNavigateToReadingBehavior: () -> Unit,
    onNavigateToMediaDownloads: () -> Unit,
    onNavigateToDataStorage: () -> Unit,
    onNavigateToAboutPrivacy: () -> Unit = {},
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToMoviesTv: () -> Unit = {},
    onNavigateToAppStorage: () -> Unit = {},
    onNavigateToWeeklyRecap: () -> Unit = {},
    isCheckingUpdate: Boolean = false,
    availableUpdateInfo: AppUpdateInfo? = null,
    onCheckForUpdates: () -> Unit = {},
    onDismissUpdateDialog: () -> Unit = {},
    onPostponeUpdate: (String) -> Unit = {},
    localMetrics: LocalLibraryMetrics? = null,
    onResetActivityCounters: (() -> Unit)? = null,
    onResetAnalyticsInstallId: (() -> Unit)? = null,
    accountState: com.laterbox.app.auth.AccountSessionState = com.laterbox.app.auth.AccountSessionState(),
    isAccountBusy: Boolean = false,
    onSignInWithEmail: (String, String, (Boolean) -> Unit) -> Unit = { _, _, _ -> },
    onCreateAccountWithEmail: (String, String, (Boolean) -> Unit) -> Unit = { _, _, _ -> },
    onSendPasswordReset: (String) -> Unit = {},
    onSyncAccountNow: () -> Unit = {},
    onSignOutAccount: () -> Unit = {},
    onDeleteCloudData: () -> Unit = {},
    onCloudPersonalizationConsentChange: (Boolean) -> Unit = {},
    onClearAccountMessages: () -> Unit = {},
    developerToolsContent: (@Composable () -> Unit)? = null,
    onOpenStarterGuide: (() -> Unit)? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    var showAccountAuthDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var showDeleteCloudConfirm by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
    ) {
        // Sticky Header: Arrow Back + Title
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.backgroundPrimary)
                .padding(horizontal = spacing.base, vertical = spacing.sm)
                .testTag("settings_sticky_header"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LaterboxIconButton(
                iconRes = LaterboxIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = onBackClick
            )

            Spacer(modifier = Modifier.width(spacing.sm))

            Column {
                Text(
                    text = "Settings",
                    style = typography.displayLarge,
                    color = colors.textPrimary
                )
                Text(
                    text = "Preferences, media, storage, and privacy",
                    style = typography.metaText,
                    color = colors.textSecondary
                )
            }
        }

        SettingsDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("settings_scroll_content")
        ) {
            Spacer(modifier = Modifier.height(spacing.sm))

            AccountSyncSettingsCard(
                preferences = preferences,
                accountState = accountState,
                isBusy = isAccountBusy,
                onOpenSignIn = {
                    onClearAccountMessages()
                    showAccountAuthDialog = true
                },
                onSyncNow = onSyncAccountNow,
                onSignOut = onSignOutAccount,
                onDeleteCloudData = { showDeleteCloudConfirm = true }
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Quick Controls: Theme Mode
            SettingsSectionHeader(title = "Quick Controls")
            SettingsCard {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    Text(
                        text = "Theme Mode",
                        style = typography.uiMedium,
                        color = colors.textPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                    ) {
                        ThemeOptionChip(
                            label = "System Default",
                            isSelected = preferences.themeMode == ThemeMode.SYSTEM,
                            onClick = { onThemeModeChange(ThemeMode.SYSTEM) }
                        )
                        ThemeOptionChip(
                            label = "Light (Ivory)",
                            isSelected = preferences.themeMode == ThemeMode.LIGHT,
                            onClick = { onThemeModeChange(ThemeMode.LIGHT) }
                        )
                        ThemeOptionChip(
                            label = "Dark (Charcoal)",
                            isSelected = preferences.themeMode == ThemeMode.DARK,
                            onClick = { onThemeModeChange(ThemeMode.DARK) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.md))

            // Category Navigation Cards (App Storage merged into Data & Storage; About Laterbox moved inline below)
            SettingsSectionHeader(title = "Categories")

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.base),
                verticalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                SettingsCategoryRow(
                    iconRes = LaterboxIcons.Sparkles,
                    title = "Your Week in Laterbox",
                    onClick = onNavigateToWeeklyRecap,
                    modifier = Modifier.testTag("settings_category_weekly_recap")
                )

                SettingsCategoryRow(
                    iconRes = LaterboxIcons.User,
                    title = "Appearance",
                    onClick = onNavigateToAppearanceProfile
                )

                SettingsCategoryRow(
                    iconRes = LaterboxIcons.Sparkles,
                    title = "Reminders & AI",
                    onClick = onNavigateToRemindersAi
                )

                SettingsCategoryRow(
                    iconRes = LaterboxIcons.Copy,
                    title = "Capture & Shortcuts",
                    onClick = onNavigateToCaptureShortcuts
                )

                SettingsCategoryRow(
                    iconRes = LaterboxIcons.ViewList,
                    title = "Reading & Behaviour",
                    onClick = onNavigateToReadingBehavior
                )

                SettingsCategoryRow(
                    iconRes = LaterboxIcons.Download,
                    title = "Media & Downloads",
                    onClick = onNavigateToMediaDownloads
                )

                SettingsCategoryRow(
                    iconRes = LaterboxIcons.Movies,
                    title = "Movies & TV",
                    onClick = onNavigateToMoviesTv,
                    modifier = Modifier.testTag("settings_category_movies_tv")
                )

                SettingsCategoryRow(
                    iconRes = LaterboxIcons.Folder,
                    title = "Data & Storage",
                    onClick = onNavigateToDataStorage,
                    modifier = Modifier.testTag("settings_category_data_storage")
                )

                if (onOpenStarterGuide != null) {
                    SettingsCategoryRow(
                        iconRes = LaterboxIcons.Bookmark,
                        title = "Starter Guide & Tips",
                        subtitle = "Revisit welcome guide or add sample article",
                        onClick = onOpenStarterGuide,
                        modifier = Modifier.testTag("settings_category_starter_guide")
                    )
                }
            }

            if (developerToolsContent != null) {
                Spacer(modifier = Modifier.height(spacing.md))
                developerToolsContent()
            }

            Spacer(modifier = Modifier.height(spacing.lg))

            AboutLaterboxSection(
                isCheckingUpdate = isCheckingUpdate,
                availableUpdateInfo = availableUpdateInfo,
                onCheckForUpdates = onCheckForUpdates,
                onDismissUpdateDialog = onDismissUpdateDialog,
                onPostponeUpdate = onPostponeUpdate,
                localMetrics = localMetrics,
                onResetActivityCounters = onResetActivityCounters,
                onResetAnalyticsInstallId = onResetAnalyticsInstallId,
                preferences = preferences,
                onCloudPersonalizationConsentChange = onCloudPersonalizationConsentChange,
                onDeleteCloudPersonalizationData = onDeleteCloudData,
                isDeletingCloudData = isAccountBusy,
            )

            Spacer(modifier = Modifier.navigationBarsPadding().height(40.dp))
        }
    }

    SettingsAccountDialogs(
        showAccountAuthDialog = showAccountAuthDialog,
        showDeleteCloudConfirm = showDeleteCloudConfirm,
        accountState = accountState,
        isBusy = isAccountBusy,
        onDismissAuth = { showAccountAuthDialog = false },
        onDismissDeleteConfirm = { showDeleteCloudConfirm = false },
        onSignInWithEmail = onSignInWithEmail,
        onCreateAccountWithEmail = onCreateAccountWithEmail,
        onSendPasswordReset = onSendPasswordReset,
        onConfirmDeleteCloudData = onDeleteCloudData
    )
}

@Composable
private fun SettingsCategoryRow(
    iconRes: Int,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(spacing.radiusMedium))
            .background(colors.surfacePrimary)
            .border(spacing.hairline, colors.borderSubtle, RoundedCornerShape(spacing.radiusMedium))
            .clickable(
                role = Role.Button,
                onClickLabel = title,
                onClick = onClick
            )
            .padding(horizontal = spacing.md, vertical = spacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(LaterboxShapeTokens.IconButton)
                    .background(colors.surfaceSecondary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colors.accentPrimary
                )
            }

            Spacer(modifier = Modifier.width(spacing.md))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = typography.metaText,
                        color = colors.textSecondary,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.width(spacing.xs))

            Icon(
                painter = painterResource(id = LaterboxIcons.ChevronRight),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.textSecondary.copy(alpha = 0.6f)
            )
        }
    }
}

@Composable
private fun AccountSyncSettingsCard(
    preferences: UserPreferences,
    accountState: com.laterbox.app.auth.AccountSessionState,
    isBusy: Boolean,
    onOpenSignIn: () -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    onDeleteCloudData: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val signedIn = accountState.isSignedIn || preferences.isSignedIn
    val email = accountState.email.ifBlank { preferences.accountEmail }.ifBlank { "Laterbox Account" }
    val lastSync = maxOf(accountState.lastSyncAtMs, preferences.lastEiSyncAtMs)

    SettingsSectionHeader(title = "Account & Cloud Sync")
    SettingsCard(modifier = Modifier.testTag("settings_account_sync_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
            if (!signedIn) {
                Text(
                    text = "Local-first on this device",
                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
                Text(
                    text = "Laterbox works without an account. Sign in optionally to sync your library, watchlist, and personalized experience across devices.",
                    style = typography.metaText,
                    color = colors.textSecondary
                )
                Spacer(modifier = Modifier.height(spacing.xxs))
                com.laterbox.app.ui.components.LaterboxSecondaryButton(
                    text = "Sign In or Create Account",
                    onClick = onOpenSignIn,
                    modifier = Modifier.fillMaxWidth().testTag("settings_account_signin_button")
                )
            } else {
                Text(
                    text = email,
                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
                val syncLabel = if (lastSync > 0L) {
                    val formatted = java.text.DateFormat.getDateTimeInstance(
                        java.text.DateFormat.SHORT,
                        java.text.DateFormat.SHORT
                    ).format(java.util.Date(lastSync))
                    "Last synced: $formatted"
                } else {
                    "Cloud sync ready"
                }
                Text(
                    text = syncLabel,
                    style = typography.metaText,
                    color = colors.textSecondary
                )
                accountState.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                    Text(
                        text = msg,
                        style = typography.metaText,
                        color = colors.accentPrimary
                    )
                }
                accountState.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(
                        text = err,
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    com.laterbox.app.ui.components.LaterboxSecondaryButton(
                        text = if (isBusy) "Syncing..." else "Sync Now",
                        onClick = { if (!isBusy) onSyncNow() },
                        modifier = Modifier.weight(1f)
                    )
                    com.laterbox.app.ui.components.LaterboxSecondaryButton(
                        text = "Sign Out",
                        onClick = { if (!isBusy) onSignOut() },
                        modifier = Modifier.weight(1f)
                    )
                }
                androidx.compose.material3.TextButton(
                    onClick = { if (!isBusy) onDeleteCloudData() }
                ) {
                    Text(
                        text = "Delete Cloud Sync & Intelligence Data",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsAccountDialogs(
    showAccountAuthDialog: Boolean,
    showDeleteCloudConfirm: Boolean,
    accountState: com.laterbox.app.auth.AccountSessionState,
    isBusy: Boolean,
    onDismissAuth: () -> Unit,
    onDismissDeleteConfirm: () -> Unit,
    onSignInWithEmail: (String, String, (Boolean) -> Unit) -> Unit,
    onCreateAccountWithEmail: (String, String, (Boolean) -> Unit) -> Unit,
    onSendPasswordReset: (String) -> Unit,
    onConfirmDeleteCloudData: () -> Unit,
    initialCreateMode: Boolean = false
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    if (showAccountAuthDialog) {
        var email by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
        var password by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
        var isCreateMode by androidx.compose.runtime.remember(showAccountAuthDialog, initialCreateMode) {
            androidx.compose.runtime.mutableStateOf(initialCreateMode)
        }

        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!isBusy) onDismissAuth() },
            containerColor = colors.surfacePrimary,
            title = {
                Text(
                    text = if (isCreateMode) "Create Laterbox Account" else "Sign In to Laterbox",
                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Optional cloud sync for your watchlist, library, and personalized discovery across devices.",
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password (6+ chars)") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    accountState.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                        Text(text = err, style = typography.metaText, color = colors.textPrimary)
                    }
                    accountState.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                        Text(text = msg, style = typography.metaText, color = colors.accentPrimary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        androidx.compose.material3.TextButton(
                            onClick = { isCreateMode = !isCreateMode }
                        ) {
                            Text(if (isCreateMode) "Have an account? Sign in" else "Need an account? Create one")
                        }
                        if (!isCreateMode) {
                            androidx.compose.material3.TextButton(
                                onClick = { onSendPasswordReset(email) }
                            ) {
                                Text("Reset password")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = !isBusy && email.isNotBlank() && password.length >= 6,
                    onClick = {
                        if (isCreateMode) {
                            onCreateAccountWithEmail(email, password) { ok ->
                                if (ok) onDismissAuth()
                            }
                        } else {
                            onSignInWithEmail(email, password) { ok ->
                                if (ok) onDismissAuth()
                            }
                        }
                    }
                ) {
                    Text(if (isBusy) "Please wait..." else if (isCreateMode) "Create Account" else "Sign In")
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    enabled = !isBusy,
                    onClick = onDismissAuth
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteCloudConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = onDismissDeleteConfirm,
            containerColor = colors.surfacePrimary,
            title = {
                Text(
                    text = "Delete Cloud Sync Data?",
                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
            },
            text = {
                Text(
                    text = "This permanently removes your synced cloud profile, signals, and cross-device snapshots from Laterbox servers.",
                    style = typography.bodySecondary,
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onConfirmDeleteCloudData()
                        onDismissDeleteConfirm()
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = onDismissDeleteConfirm) {
                    Text("Cancel")
                }
            }
        )
    }
}
