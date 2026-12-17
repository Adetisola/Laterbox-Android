package com.laterbox.app.ui.settings

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import com.laterbox.app.data.preferences.SmartReminderPersistence
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.ui.components.LaterboxBanner
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxSecondaryButton
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindersAiSettingsScreen(
    preferences: UserPreferences,
    onSmartRemindersEnabledChange: (Boolean) -> Unit,
    onMorningEveningEnabledChange: (Boolean) -> Unit,
    onMorningTimeChange: (Int, Int) -> Unit,
    onEveningTimeChange: (Int, Int) -> Unit,
    onWeekendRoundupEnabledChange: (Boolean) -> Unit,
    onWeekendRoundupTimeChange: (Int, Int) -> Unit,
    onDailyDigestEnabledChange: (Boolean) -> Unit,
    onDailyDigestTimeChange: (Int, Int) -> Unit,
    onDailyDigestWeekdaysOnlyChange: (Boolean) -> Unit,
    onCustomScheduleEnabledChange: (Boolean) -> Unit,
    onCustomScheduleDaysChange: (Set<Int>) -> Unit,
    onCustomScheduleTimeChange: (Int, Int) -> Unit,
    onSmartReminderPersistenceChange: (SmartReminderPersistence) -> Unit,
    aiConnectionStatus: Pair<Boolean, String>?,
    onTestAiConnection: () -> Unit,
    onSendTestSmartDigest: suspend () -> Boolean,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    onAssistantEnabledChange: (Boolean) -> Unit = {},
    onAssistantPersonalContextEnabledChange: (Boolean) -> Unit = {},
    onCloudPersonalizationConsentChange: (Boolean) -> Unit = {},
    onDeleteCloudPersonalizationData: (() -> Unit)? = null,
    onResetAiDisclosureConsent: () -> Unit = {},
    onSmartNotificationsExtractionFailureChange: (Boolean) -> Unit = {},
    onSmartNotificationsDownloadFailureChange: (Boolean) -> Unit = {},
    onSmartNotificationsAppHealthChange: (Boolean) -> Unit = {},
    onSmartNotificationsSummariesChange: (Boolean) -> Unit = {},
    onSmartNotificationsTipsChange: (Boolean) -> Unit = {},
    onSmartNotificationsMoviesTvChange: (Boolean) -> Unit = {},
    onQuietHoursEnabledChange: (Boolean) -> Unit = {},
    onQuietHoursWindowChange: (Int, Int) -> Unit = { _, _ -> },
    onDefaultNotificationsEnabledChange: (Boolean) -> Unit = {},
    onInboxNotificationsEnabledChange: (Boolean) -> Unit = {},
    onMoviesNotificationsNewEpisodesChange: (Boolean) -> Unit = {},
    onMoviesNotificationsContinueWatchingChange: (Boolean) -> Unit = {},
    onMoviesNotificationsWatchlistChange: (Boolean) -> Unit = {},
    onMoviesNotificationsDiscoveriesChange: (Boolean) -> Unit = {},
    onCustomSmartReminderEnabledChange: (Boolean) -> Unit = {}
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var timePickerTarget by remember { mutableStateOf<TimePickerTarget?>(null) }
    var showDeleteCloudConfirm by remember { mutableStateOf(false) }

    val notificationsEnabledState = remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    val canScheduleExactState = remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.canScheduleExactAlarms() ?: true
            } else {
                true
            }
        )
    }

    androidx.lifecycle.compose.LifecycleResumeEffect(preferences.smartRemindersEnabled) {
        notificationsEnabledState.value = NotificationManagerCompat.from(context).areNotificationsEnabled()
        canScheduleExactState.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.canScheduleExactAlarms() ?: true
        } else {
            true
        }
        onPauseOrDispose {}
    }

    val notificationsEnabled = notificationsEnabledState.value
    val canScheduleExact = canScheduleExactState.value
    val ensureNotificationPermission = com.laterbox.app.ui.util.rememberNotificationPermissionRequester()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
    ) {
        SettingsSubpageHeader(
            title = "Reminders & AI",
            onBackClick = onBackClick
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(spacing.xs))

            SettingsSectionHeader(title = "Notifications")
            SettingsCard {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                    // Overarching Notifications Master Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                            ) {
                                Icon(
                                    painter = painterResource(id = LaterboxIcons.Bell),
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Notifications",
                                    style = typography.uiMedium,
                                    color = colors.textPrimary
                                )
                            }
                            Text(
                                text = "Default automatic Laterbox alerts and suggestions for Inbox and Movies & TV",
                                style = typography.bodySecondary.copy(fontSize = 12.sp),
                                color = colors.textSecondary
                            )
                        }

                        Switch(
                            checked = preferences.defaultNotificationsEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    ensureNotificationPermission {
                                        notificationsEnabledState.value =
                                            NotificationManagerCompat.from(context).areNotificationsEnabled()
                                        onDefaultNotificationsEnabledChange(true)
                                    }
                                } else {
                                    onDefaultNotificationsEnabledChange(false)
                                }
                            },
                            modifier = Modifier.testTag("notifications_master_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.surfaceElevated,
                                checkedTrackColor = colors.accentPrimary
                            )
                        )
                    }

                    if (!notificationsEnabled && (preferences.defaultNotificationsEnabled || preferences.customSmartReminderEnabled)) {
                        LaterboxBanner(
                            text = "System notifications are disabled. Laterbox cannot deliver alerts until allowed in Android Settings.",
                            isWarning = true,
                            actionText = "Settings",
                            onActionClick = {
                                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                                context.startActivity(intent)
                            }
                        )
                    }

                    SettingsDivider()

                    // Inbox Parent Toggle + 4 Child Switches
                    val inboxChildrenInteractive = preferences.defaultNotificationsEnabled && preferences.inboxNotificationsEnabled
                    ScheduleRow(
                        title = "Inbox",
                        description = "Catch-up summaries, media inspection, download, and app recovery alerts",
                        enabled = preferences.inboxNotificationsEnabled,
                        onEnabledChange = onInboxNotificationsEnabledChange,
                        content = {}
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm)
                    ) {
                        NotificationChildSwitchRow(
                            title = "Smart Inbox catch-up summaries",
                            description = "Periodic summaries of unread links and items needing attention",
                            checked = preferences.smartNotificationsSummaries,
                            interactive = inboxChildrenInteractive,
                            onCheckedChange = onSmartNotificationsSummariesChange
                        )
                        NotificationChildSwitchRow(
                            title = "Extraction failure alerts",
                            description = "Notify when background media inspection exhausts retries",
                            checked = preferences.smartNotificationsExtractionFailure,
                            interactive = inboxChildrenInteractive,
                            onCheckedChange = onSmartNotificationsExtractionFailureChange
                        )
                        NotificationChildSwitchRow(
                            title = "Download failure alerts",
                            description = "Notify when a queued media download fails permanently",
                            checked = preferences.smartNotificationsDownloadFailure,
                            interactive = inboxChildrenInteractive,
                            onCheckedChange = onSmartNotificationsDownloadFailureChange
                        )
                        NotificationChildSwitchRow(
                            title = "Relevant app & recovery alerts",
                            description = "Actionable alerts for media engine, storage, or permission issues",
                            checked = preferences.smartNotificationsAppHealth,
                            interactive = inboxChildrenInteractive,
                            onCheckedChange = onSmartNotificationsAppHealthChange
                        )
                    }

                    SettingsDivider()

                    // Movies & TV Parent Toggle + 4 Child Switches
                    val moviesChildrenInteractive = preferences.defaultNotificationsEnabled && preferences.smartNotificationsMoviesTv
                    ScheduleRow(
                        title = "Movies & TV",
                        description = "New episodes, Continue Watching, watchlist, and personalized discoveries",
                        enabled = preferences.smartNotificationsMoviesTv,
                        onEnabledChange = onSmartNotificationsMoviesTvChange,
                        content = {}
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm)
                    ) {
                        NotificationChildSwitchRow(
                            title = "Verified new episodes & new seasons",
                            description = "Alerts when a tracked series adds a verified new season or episode",
                            checked = preferences.moviesNotificationsNewEpisodes,
                            interactive = moviesChildrenInteractive,
                            onCheckedChange = onMoviesNotificationsNewEpisodesChange
                        )
                        NotificationChildSwitchRow(
                            title = "Continue Watching & next-episode reminders",
                            description = "Gentle nudges to resume partially watched movies and series",
                            checked = preferences.moviesNotificationsContinueWatching,
                            interactive = moviesChildrenInteractive,
                            onCheckedChange = onMoviesNotificationsContinueWatchingChange
                        )
                        NotificationChildSwitchRow(
                            title = "Watchlist reminders",
                            description = "Reminders for titles saved to your Movies & TV watchlist",
                            checked = preferences.moviesNotificationsWatchlist,
                            interactive = moviesChildrenInteractive,
                            onCheckedChange = onMoviesNotificationsWatchlistChange
                        )
                        NotificationChildSwitchRow(
                            title = "Personalized discoveries & popular suggestions",
                            description = "Relevant trending or recommended titles from Movies & TV",
                            checked = preferences.moviesNotificationsDiscoveries,
                            interactive = moviesChildrenInteractive,
                            onCheckedChange = onMoviesNotificationsDiscoveriesChange
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.md))

            SettingsSectionHeader(title = "Custom Smart Reminder")
            SettingsCard {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                            ) {
                                Icon(
                                    painter = painterResource(id = LaterboxIcons.Sparkles),
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Custom Smart Reminder",
                                    style = typography.uiMedium,
                                    color = colors.textPrimary
                                )
                            }
                            Text(
                                text = "Optional scheduled digest on your own days & time. Works independently of automatic notifications.",
                                style = typography.bodySecondary.copy(fontSize = 12.sp),
                                color = colors.textSecondary
                            )
                        }

                        Switch(
                            checked = preferences.customSmartReminderEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    ensureNotificationPermission {
                                        notificationsEnabledState.value =
                                            NotificationManagerCompat.from(context).areNotificationsEnabled()
                                        onCustomSmartReminderEnabledChange(true)
                                    }
                                } else {
                                    onCustomSmartReminderEnabledChange(false)
                                }
                            },
                            modifier = Modifier.testTag("custom_smart_reminder_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.surfaceElevated,
                                checkedTrackColor = colors.accentPrimary
                            )
                        )
                    }

                    if (preferences.customSmartReminderEnabled) {
                        if (!canScheduleExact) {
                            LaterboxBanner(
                                text = "Exact alarm permission is disabled. Your custom reminder will use an approximate window unless exact alarms are allowed.",
                                isWarning = true,
                                actionText = "Allow",
                                onActionClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                        try {
                                            context.startActivity(intent)
                                        } catch (e: Exception) {
                                            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = Uri.parse("package:${context.packageName}")
                                            }
                                            context.startActivity(fallback)
                                        }
                                    }
                                }
                            )
                        }

                        Text(
                            text = "Schedule (${formatTime(preferences.customScheduleHour, preferences.customScheduleMinute)})",
                            style = typography.uiMedium,
                            color = colors.textPrimary
                        )

                        val daysLabels = listOf(
                            1 to "Mon", 2 to "Tue", 3 to "Wed",
                            4 to "Thu", 5 to "Fri", 6 to "Sat", 7 to "Sun"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xxs)
                        ) {
                            daysLabels.forEach { (dayVal, dayLabel) ->
                                val isSelected = preferences.customScheduleDays.contains(dayVal)
                                ThemeOptionChip(
                                    label = dayLabel,
                                    isSelected = isSelected,
                                    onClick = {
                                        val updated = if (isSelected) {
                                            preferences.customScheduleDays - dayVal
                                        } else {
                                            preferences.customScheduleDays + dayVal
                                        }
                                        if (updated.isNotEmpty()) {
                                            onCustomScheduleDaysChange(updated)
                                        }
                                    }
                                )
                            }
                            ThemeOptionChip(
                                label = formatTime(preferences.customScheduleHour, preferences.customScheduleMinute),
                                isSelected = true,
                                onClick = {
                                    timePickerTarget = TimePickerTarget.Custom(
                                        preferences.customScheduleHour,
                                        preferences.customScheduleMinute
                                    )
                                }
                            )
                        }

                        SettingsDivider()

                        Text(
                            text = "Max Nudges per Link",
                            style = typography.uiMedium,
                            color = colors.textPrimary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                        ) {
                            SmartReminderPersistence.values().forEach { persistence ->
                                ThemeOptionChip(
                                    label = persistence.label,
                                    isSelected = preferences.smartReminderPersistence == persistence,
                                    onClick = { onSmartReminderPersistenceChange(persistence) }
                                )
                            }
                        }
                    }

                    SettingsDivider()

                    LaterboxSecondaryButton(
                        text = "Test AI Connection",
                        leadingIcon = LaterboxIcons.Sparkles,
                        onClick = onTestAiConnection,
                        modifier = Modifier.fillMaxWidth()
                    )

                    aiConnectionStatus?.let { (isSuccess, message) ->
                        val isTesting = message == "Testing connection..."
                        LaterboxBanner(
                            text = if (isSuccess) "✓ $message" else if (isTesting) "⏳ $message" else "⚠ $message",
                            isSuccess = isSuccess,
                            isWarning = !isSuccess && !isTesting
                        )
                    }

                    LaterboxSecondaryButton(
                        text = "Send Test Smart Reminder",
                        leadingIcon = LaterboxIcons.Sparkles,
                        onClick = {
                            coroutineScope.launch {
                                val sent = onSendTestSmartDigest()
                                if (sent) {
                                    com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                                        context = context,
                                        message = "Test reminder sent! Check notification shade.",
                                        variant = com.laterbox.app.ui.components.LaterboxToastVariant.SUCCESS
                                    )
                                } else {
                                    com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                                        context = context,
                                        message = "Could not send test reminder. Check notification permission and AI connection.",
                                        variant = com.laterbox.app.ui.components.LaterboxToastVariant.WARNING
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.md))

            SettingsSectionHeader(title = "Hybrid AI Assistant")
            SettingsCard {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Laterbox Assistant",
                                style = typography.uiMedium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Enable conversational Assistant access from the dock bar, articles, movies & shows, collections, and transcripts",
                                style = typography.bodySecondary.copy(fontSize = 12.sp),
                                color = colors.textSecondary
                            )
                        }
                        Switch(
                            checked = preferences.assistantEnabled,
                            onCheckedChange = onAssistantEnabledChange,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.surfaceElevated,
                                checkedTrackColor = colors.accentPrimary
                            )
                        )
                    }

                    SettingsDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Remote AI Privacy Consent",
                                style = typography.uiMedium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (preferences.assistantAiDisclosureAccepted) {
                                    "Accepted — prompts & bounded library context are sent through Laterbox's secured backend"
                                } else {
                                    "Pending — consent prompt will appear before your first remote message"
                                },
                                style = typography.metaText,
                                color = colors.textSecondary
                            )
                        }
                        if (preferences.assistantAiDisclosureAccepted) {
                            TextButton(onClick = onResetAiDisclosureConsent) {
                                Text(
                                    text = "Reset",
                                    style = typography.buttonLabel,
                                    color = colors.accentPrimary
                                )
                            }
                        }
                    }

                    SettingsDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Share Taste Context with Assistant",
                                style = typography.uiMedium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Opt in to share a bounded summary of your local preferences when asking the remote Assistant for suggestions. Laterbox's on-device intelligence always stays active locally.",
                                style = typography.bodySecondary.copy(fontSize = 12.sp),
                                color = colors.textSecondary
                            )
                        }
                        Switch(
                            checked = preferences.assistantPersonalContextEnabled,
                            onCheckedChange = onAssistantPersonalContextEnabledChange,
                            enabled = preferences.assistantEnabled,
                            modifier = Modifier.testTag("reminders_ai_share_taste_context_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.surfaceElevated,
                                checkedTrackColor = colors.accentPrimary
                            )
                        )
                    }

                    SettingsDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = spacing.sm)) {
                            Text(
                                text = "Cloud Personalization & Discovery",
                                style = typography.uiMedium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Enables cloud taste modeling and homepage discovery across your Movies & Library activity and searches. Disable anytime to use local fallback only.",
                                style = typography.bodySecondary.copy(fontSize = 12.sp),
                                color = colors.textSecondary
                            )
                        }
                        Switch(
                            checked = preferences.cloudPersonalizationConsent,
                            onCheckedChange = onCloudPersonalizationConsentChange,
                            modifier = Modifier.testTag("reminders_ai_cloud_personalization_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.surfaceElevated,
                                checkedTrackColor = colors.accentPrimary
                            )
                        )
                    }

                    if (onDeleteCloudPersonalizationData != null) {
                        LaterboxSecondaryButton(
                            text = "Delete Cloud Personalization Data",
                            onClick = { showDeleteCloudConfirm = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reminders_ai_delete_cloud_data_button")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.md))

            SettingsSectionHeader(title = "Quiet Hours & Adaptive Timing")
            SettingsCard {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                    val profile = preferences.toHourlyEngagementProfile()
                    val learnedHour = com.laterbox.app.reminders.intelligence.NotificationTimingEngine.bestDeliveryHour(
                        profile = profile,
                        quietEnabled = preferences.quietHoursEnabled,
                        quietStart = preferences.quietHoursStartHour,
                        quietEnd = preferences.quietHoursEndHour
                    )
                    val timingSummary = if (profile.totalPosted >= com.laterbox.app.reminders.intelligence.NotificationTimingEngine.MIN_SAMPLES && learnedHour != null) {
                        "Adapting to your activity — preferred delivery window around ${formatTime(learnedHour, 0)}."
                    } else {
                        "Learning your activity pattern (${profile.totalPosted}/${com.laterbox.app.reminders.intelligence.NotificationTimingEngine.MIN_SAMPLES} samples). Default window around ${formatTime(com.laterbox.app.reminders.intelligence.NotificationTimingEngine.DEFAULT_HOUR, 0)}."
                    }
                    Text(
                        text = timingSummary,
                        style = typography.metaText,
                        color = colors.textSecondary
                    )
                    SettingsDivider()
                    ScheduleRow(
                        title = "Non-Repeating Tips & Tricks",
                        description = "Occasional tips for Laterbox features.",
                        enabled = preferences.smartNotificationsTips,
                        onEnabledChange = onSmartNotificationsTipsChange,
                        content = {}
                    )
                    SettingsDivider()
                    ScheduleRow(
                        title = "Quiet Hours",
                        description = "Silence automatic alerts and summaries between ${formatTime(preferences.quietHoursStartHour, 0)} and ${formatTime(preferences.quietHoursEndHour, 0)}",
                        enabled = preferences.quietHoursEnabled,
                        onEnabledChange = onQuietHoursEnabledChange
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                        ) {
                            ThemeOptionChip(
                                label = "Night (10 PM – 8 AM)",
                                isSelected = preferences.quietHoursStartHour == 22 && preferences.quietHoursEndHour == 8,
                                onClick = { onQuietHoursWindowChange(22, 8) }
                            )
                            ThemeOptionChip(
                                label = "Late (11 PM – 7 AM)",
                                isSelected = preferences.quietHoursStartHour == 23 && preferences.quietHoursEndHour == 7,
                                onClick = { onQuietHoursWindowChange(23, 7) }
                            )
                            ThemeOptionChip(
                                label = "Workday (9 AM – 5 PM)",
                                isSelected = preferences.quietHoursStartHour == 9 && preferences.quietHoursEndHour == 17,
                                onClick = { onQuietHoursWindowChange(9, 17) }
                            )
                            ThemeOptionChip(
                                label = "Early Evening (8 PM – 7 AM)",
                                isSelected = preferences.quietHoursStartHour == 20 && preferences.quietHoursEndHour == 7,
                                onClick = { onQuietHoursWindowChange(20, 7) }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.navigationBarsPadding().height(40.dp))
        }

        // Generic Time Picker Dialog
        timePickerTarget?.let { target ->
            val timePickerState = rememberTimePickerState(
                initialHour = target.hour,
                initialMinute = target.minute,
                is24Hour = false
            )
            AlertDialog(
                onDismissRequest = { timePickerTarget = null },
                confirmButton = {
                    TextButton(
                        onClick = {
                            when (target) {
                                is TimePickerTarget.DailyDigest -> onDailyDigestTimeChange(timePickerState.hour, timePickerState.minute)
                                is TimePickerTarget.Morning -> onMorningTimeChange(timePickerState.hour, timePickerState.minute)
                                is TimePickerTarget.Evening -> onEveningTimeChange(timePickerState.hour, timePickerState.minute)
                                is TimePickerTarget.Weekend -> onWeekendRoundupTimeChange(timePickerState.hour, timePickerState.minute)
                                is TimePickerTarget.Custom -> onCustomScheduleTimeChange(timePickerState.hour, timePickerState.minute)
                            }
                            timePickerTarget = null
                        }
                    ) {
                        Text("Set Time", color = colors.accentPrimary, style = typography.uiMedium)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { timePickerTarget = null }) {
                        Text("Cancel", color = colors.textSecondary, style = typography.uiMedium)
                    }
                },
                containerColor = colors.surfaceElevated,
                title = {
                    Text(
                        text = target.title,
                        style = typography.uiMedium,
                        color = colors.textPrimary
                    )
                },
                text = {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TimePicker(
                            state = timePickerState,
                            colors = TimePickerDefaults.colors(
                                clockDialColor = colors.surfaceSecondary,
                                selectorColor = colors.accentPrimary,
                                containerColor = colors.surfaceElevated,
                                timeSelectorSelectedContainerColor = colors.accentContainer,
                                timeSelectorUnselectedContainerColor = colors.surfaceSecondary,
                                timeSelectorSelectedContentColor = colors.accentPrimary,
                                timeSelectorUnselectedContentColor = colors.textPrimary
                            )
                        )
                    }
                }
            )
        }

        if (showDeleteCloudConfirm && onDeleteCloudPersonalizationData != null) {
            AlertDialog(
                onDismissRequest = { showDeleteCloudConfirm = false },
                containerColor = colors.surfaceElevated,
                title = {
                    Text(
                        text = "Delete cloud personalization data?",
                        style = typography.titleSmall,
                        color = colors.textPrimary
                    )
                },
                text = {
                    Text(
                        text = "This permanently deletes your cloud Experience Intelligence profile, raw search history, feedback metrics, and cached cloud compositions for this account.",
                        style = typography.bodySecondary,
                        color = colors.textSecondary
                    )
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteCloudConfirm = false }) {
                        Text("Cancel", style = typography.uiMedium, color = colors.textSecondary)
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDeleteCloudConfirm = false
                            onDeleteCloudPersonalizationData()
                        }
                    ) {
                        Text("Delete Data", style = typography.uiMedium, color = colors.accentPrimary)
                    }
                }
            )
        }
    }
}

@Composable
private fun NotificationChildSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    interactive: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = typography.uiMedium.copy(fontSize = 14.sp),
                color = if (interactive) colors.textPrimary else colors.textTertiary
            )
            Text(
                text = description,
                style = typography.bodySecondary.copy(fontSize = 12.sp),
                color = if (interactive) colors.textSecondary else colors.textTertiary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = interactive,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.surfaceElevated,
                checkedTrackColor = colors.accentPrimary
            )
        )
    }
}
