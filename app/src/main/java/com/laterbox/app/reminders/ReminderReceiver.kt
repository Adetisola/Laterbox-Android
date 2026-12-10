package com.laterbox.app.reminders

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.laterbox.app.LaterboxApplication
import com.laterbox.app.ai.AiCopyResult
import com.laterbox.app.ai.PlainReminderCopy
import com.laterbox.app.ai.ReminderOrigin
import com.laterbox.app.ai.SmartDigestEngine
import com.laterbox.app.reminders.smart.SmartReminderCoordinator
import com.laterbox.app.reminders.smart.SmartReminderScheduler
import com.laterbox.app.reminders.smart.SmartScheduleType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return

        val appContainer = (context.applicationContext as? LaterboxApplication)?.container ?: return
        val linkRepository = appContainer.linkRepository
        val userPreferencesRepository = appContainer.userPreferencesRepository
        val governor = appContainer.notificationGovernor

        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(GO_ASYNC_BUDGET_MS) {
                    when (action) {
                        ACTION_TRIGGER_REMINDER -> {
                            val linkId = intent.getLongExtra(EXTRA_LINK_ID, -1L)
                            if (linkId <= 0) return@withTimeoutOrNull

                            val prefs = userPreferencesRepository.userPreferencesFlow.first()
                            // Tier-1 fast-path: explicit commitments are NEVER delayed or suppressed by Quiet Hours/caps
                            if (governor.evaluate(NotificationCategory.MANUAL_LINK_REMINDER, prefs) !is GovernorDecision.Allow) {
                                return@withTimeoutOrNull
                            }

                            var link = linkRepository.getLinkById(linkId).first()
                            if (link != null && !link.isArchived && !link.nudgeDismissed) {
                                if (link.previewImageUrl.isNullOrBlank()) {
                                    withNonBlockingTimeout(METADATA_FETCH_TIMEOUT_MS) {
                                        linkRepository.fetchMetadataNow(linkId)
                                    }
                                    link = linkRepository.getLinkById(linkId).first() ?: link
                                }

                                val backendAiClient = (context.applicationContext as? com.laterbox.app.LaterboxApplication)?.container?.backendAiClient
                                val userName = prefs.userName.ifBlank { null }
                                val aiResult = withNonBlockingTimeout(AI_COPY_TIMEOUT_MS) {
                                    SmartDigestEngine.generateDigestCopy(
                                        link = link,
                                        userName = userName,
                                        origin = ReminderOrigin.MANUAL,
                                        backendAiClient = backendAiClient
                                    )
                                }

                                val copy = when (aiResult) {
                                    is AiCopyResult.Success -> aiResult.copy
                                    else -> {
                                        if (aiResult is AiCopyResult.Failure) {
                                            Log.d(TAG, "AI reminder generation failed (${aiResult.reason.userMessage}); using plain copy")
                                        }
                                        PlainReminderCopy.forManual(link)
                                    }
                                }

                                NotificationHelper.showReminderNotification(
                                    context = context,
                                    link = link,
                                    userName = userName,
                                    origin = ReminderOrigin.MANUAL,
                                    copy = copy,
                                    skipMetadataFetch = true
                                )
                                linkRepository.recordNudge(linkId)
                            }
                        }

                        ACTION_TRIGGER_SMART_SCHEDULE -> {
                            val scheduleTypeName = intent.getStringExtra(EXTRA_SCHEDULE_TYPE) ?: return@withTimeoutOrNull
                            val slotKey = intent.getStringExtra(EXTRA_SLOT_KEY) ?: return@withTimeoutOrNull
                            val targetMillis = intent.getLongExtra(EXTRA_TARGET_MILLIS, 0L)
                            val type = try {
                                SmartScheduleType.valueOf(scheduleTypeName)
                            } catch (_: Exception) {
                                return@withTimeoutOrNull
                            }

                            val scheduler = SmartReminderScheduler(context)
                            if (type != SmartScheduleType.CUSTOM) {
                                scheduler.cancelSchedule(type)
                                return@withTimeoutOrNull
                            }
                            val prefs = userPreferencesRepository.userPreferencesFlow.first()
                            val settings = prefs.toSmartReminderSettings()

                            if (!prefs.customSmartReminderEnabled || !settings.enabled) {
                                Log.d(TAG, "Custom Smart Reminder disabled; skipping $slotKey")
                                return@withTimeoutOrNull
                            }

                            try {
                                val nowMillis = System.currentTimeMillis()
                                if (targetMillis > 0 && (nowMillis - targetMillis) > STALE_THRESHOLD_MS) {
                                    Log.w(TAG, "Missed schedule slot $slotKey by ${(nowMillis - targetMillis) / 60_000} mins; skipping delivery")
                                    return@withTimeoutOrNull
                                }

                                if (prefs.deliveredSlotKeys.contains(slotKey)) {
                                    Log.d(TAG, "Slot $slotKey already delivered; skipping duplicate execution")
                                    return@withTimeoutOrNull
                                }

                                val deliveryBlock = NotificationHelper.checkDeliveryBlockReason(
                                    context,
                                    NotificationHelper.CHANNEL_ID_REMINDERS
                                )
                                if (deliveryBlock != null) {
                                    Log.w(TAG, "Delivery blocked ($deliveryBlock); skipping slot $slotKey")
                                    appContainer.notificationTelemetryClient.recordAsync(
                                        category = NotificationCategory.SMART_DIGEST,
                                        outcome = com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.SUPPRESSED,
                                        suppressionReason = deliveryBlock,
                                        explanation = deliveryBlock,
                                        timestampMs = nowMillis
                                    )
                                    return@withTimeoutOrNull
                                }

                                val digestDecision = governor.evaluate(
                                    category = NotificationCategory.SMART_DIGEST,
                                    prefs = prefs,
                                    nowMs = nowMillis,
                                    postedTier3InCurrentWakeup = false
                                )
                                if (digestDecision is GovernorDecision.Suppress) {
                                    appContainer.notificationTelemetryClient.recordAsync(
                                        category = NotificationCategory.SMART_DIGEST,
                                        outcome = com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.SUPPRESSED,
                                        suppressionReason = digestDecision.reason,
                                        explanation = digestDecision.reason,
                                        timestampMs = nowMillis
                                    )
                                } else if (digestDecision is GovernorDecision.Allow) {
                                    val candidate = linkRepository.getSmartDigestCandidate(
                                        maxNudgeCount = settings.persistence.maxNudges
                                    )
                                    if (candidate != null) {
                                        var currentLink = linkRepository.getLinkById(candidate.id).first() ?: candidate
                                        if (currentLink.previewImageUrl.isNullOrBlank()) {
                                            withNonBlockingTimeout(METADATA_FETCH_TIMEOUT_MS) {
                                                linkRepository.fetchMetadataNow(candidate.id)
                                            }
                                            currentLink = linkRepository.getLinkById(candidate.id).first() ?: candidate
                                        }

                                        val backendAiClient = (context.applicationContext as? com.laterbox.app.LaterboxApplication)?.container?.backendAiClient
                                        val result = withNonBlockingTimeout(AI_COPY_TIMEOUT_MS) {
                                            SmartDigestEngine.generateDigestCopy(
                                                link = currentLink,
                                                userName = prefs.userName.ifBlank { null },
                                                origin = ReminderOrigin.SMART_DIGEST,
                                                backendAiClient = backendAiClient
                                            )
                                        }

                                        val copy = when (result) {
                                            is AiCopyResult.Success -> result.copy
                                            else -> PlainReminderCopy.forSmartDigest(
                                                link = currentLink,
                                                userName = prefs.userName.ifBlank { null }
                                            )
                                        }

                                        val posted = NotificationHelper.showReminderNotification(
                                            context = context,
                                            link = currentLink,
                                            origin = copy.origin,
                                            copy = copy,
                                            skipMetadataFetch = true
                                        )
                                        if (posted) {
                                            linkRepository.recordNudge(currentLink.id)
                                            userPreferencesRepository.recordDeliveredSlot(slotKey)
                                            governor.recordTier3Posted(
                                                category = NotificationCategory.SMART_DIGEST,
                                                nowMs = nowMillis,
                                                dedupToken = "digest:$slotKey"
                                            )
                                            appContainer.notificationTelemetryClient.recordAsync(
                                                category = NotificationCategory.SMART_DIGEST,
                                                outcome = com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.POSTED,
                                                explanation = if (copy.isAiGenerated) "ai_digest" else "plain_digest",
                                                timestampMs = nowMillis
                                            )
                                            Log.d(TAG, "Delivered custom smart reminder for slot $slotKey (isAi=${copy.isAiGenerated})")
                                        }
                                    }
                                }
                            } finally {
                                withContext(NonCancellable) {
                                    runCatching { scheduler.scheduleNext(type) }
                                }
                            }
                        }

                        ACTION_TRIGGER_SMART_DIGEST -> {
                            // Legacy alarm action migration: cancel old alarm and sync via scheduler
                            ReminderScheduler(context).cancelLegacySmartDigest()
                            val prefs = userPreferencesRepository.userPreferencesFlow.first()
                            SmartReminderCoordinator.sync(context, prefs.toSmartReminderSettings())
                        }

                        ACTION_TRIGGER_MOVIE_REMINDER -> {
                            val mediaKey = intent.getStringExtra(EXTRA_MEDIA_KEY)
                            val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID)
                            val titleId = intent.getStringExtra(EXTRA_TITLE_ID)
                            val fallbackTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                            val fallbackNote = intent.getStringExtra(EXTRA_NOTE)
                            if (mediaKey.isNullOrBlank() || providerId.isNullOrBlank() || titleId.isNullOrBlank()) {
                                return@withTimeoutOrNull
                            }

                            val prefs = userPreferencesRepository.userPreferencesFlow.first()
                            // Tier-1 fast-path: explicit movie viewing commitments bypass Quiet Hours & caps
                            if (governor.evaluate(NotificationCategory.MOVIE_VIEWING_REMINDER, prefs) !is GovernorDecision.Allow) {
                                return@withTimeoutOrNull
                            }

                            val moviesDao = appContainer.database.moviesDao()
                            val reminder = moviesDao.getViewingReminderByMediaKey(mediaKey)
                            if (reminder == null || reminder.isDismissed) {
                                return@withTimeoutOrNull
                            }
                            val resolvedPid = reminder.providerId.ifBlank { providerId }
                            val resolvedTid = reminder.titleId.ifBlank { titleId }
                            val resolver = com.laterbox.app.movies.data.resolver.MediaResolver(moviesDao)
                            val cid = resolver.resolveCanonicalIdForProvider(resolvedPid, resolvedTid)
                            val linkedKeys = resolver.getLinksForTitle(resolvedPid, resolvedTid)
                                .map { "${it.providerId}:${it.providerTitleId}" }
                            val keysToCheck = buildSet {
                                add(mediaKey)
                                if (resolvedPid.isNotBlank() && resolvedTid.isNotBlank()) {
                                    add("$resolvedPid:$resolvedTid")
                                }
                                if (!cid.isNullOrBlank()) add(cid)
                                addAll(linkedKeys)
                            }
                            val isMuted = keysToCheck.any { k -> moviesDao.getSeriesPreferences(k)?.remindersMuted == true }
                            if (isMuted) {
                                return@withTimeoutOrNull
                            }

                            val posted = NotificationHelper.showMovieViewingReminderNotification(
                                context = context,
                                mediaKey = mediaKey,
                                providerId = reminder.providerId.ifBlank { providerId },
                                titleId = reminder.titleId.ifBlank { titleId },
                                title = reminder.title.ifBlank { fallbackTitle },
                                note = reminder.note ?: fallbackNote,
                                posterUrl = reminder.posterUrl
                            )
                            if (posted) {
                                appContainer.moviesRepository.dismissViewingReminder(
                                    providerId = reminder.providerId.ifBlank { providerId },
                                    titleId = reminder.titleId.ifBlank { titleId }
                                )
                            }
                        }

                        ACTION_DISMISS_MOVIE_REMINDER -> {
                            val mediaKey = intent.getStringExtra(EXTRA_MEDIA_KEY)
                            val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID)
                            val titleId = intent.getStringExtra(EXTRA_TITLE_ID)
                            if (!providerId.isNullOrBlank() && !titleId.isNullOrBlank()) {
                                appContainer.moviesRepository.dismissViewingReminder(providerId, titleId)
                            }
                            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                            val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
                            if (notifId != -1) {
                                notificationManager?.cancel(notifId)
                            }
                            if (!mediaKey.isNullOrBlank()) {
                                notificationManager?.cancel(NotificationIds.movieReminderId(mediaKey))
                            }
                            appContainer.intelligenceSignalLogger.logNotificationDismissed(
                                category = NotificationCategory.MOVIE_VIEWING_REMINDER,
                                targetKey = mediaKey
                            )
                        }

                        ACTION_DISMISS_REMINDER -> {
                            val linkId = intent.getLongExtra(EXTRA_LINK_ID, -1L)
                            if (linkId > 0) {
                                linkRepository.dismissReminder(linkId)
                                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                                val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, NotificationIds.linkReminderNotificationId(linkId))
                                notificationManager?.cancel(notifId)
                                notificationManager?.cancel(NotificationIds.linkReminderNotificationId(linkId))
                                notificationManager?.cancel(NotificationIds.smartDigestNotificationId(linkId))
                                // Defensive cleanup of any pre-migration notifications
                                notificationManager?.cancel(linkId.toInt())
                                notificationManager?.cancel((linkId + 500_000L).toInt())
                                appContainer.intelligenceSignalLogger.logNotificationDismissed(
                                    category = NotificationCategory.MANUAL_LINK_REMINDER,
                                    targetKey = "link:$linkId"
                                )
                                Log.d(TAG, "Dismissed reminder for link $linkId (notifId $notifId)")
                            }
                        }

                        ACTION_NOTIFICATION_SWIPED -> {
                            val categoryName = intent.getStringExtra(EXTRA_NOTIFICATION_CATEGORY)
                            val category = categoryName?.let { raw ->
                                runCatching { NotificationCategory.valueOf(raw) }.getOrNull()
                            } ?: return@withTimeoutOrNull
                            val swipeMs = System.currentTimeMillis()
                            governor.onTier3NotificationSwiped(category, swipeMs)
                            appContainer.intelligenceSignalLogger.logNotificationDismissed(category = category)
                            appContainer.notificationTelemetryClient.recordAsync(
                                category = category,
                                outcome = com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.DISMISSED,
                                actionType = "system_dismiss",
                                explanation = "user_swiped_dismiss",
                                timestampMs = swipeMs
                            )
                        }

                        ACTION_MOVIES_REMIND_LATER -> {
                            val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID).orEmpty()
                            val titleId = intent.getStringExtra(EXTRA_TITLE_ID).orEmpty()
                            val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Saved title" }
                            val posterUrl = intent.getStringExtra(EXTRA_POSTER_URL)
                            val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
                            val category = intent.getStringExtra(EXTRA_NOTIFICATION_CATEGORY)
                                ?.let { runCatching { NotificationCategory.valueOf(it) }.getOrNull() }
                                ?: NotificationCategory.MOVIES_CONTINUE_WATCHING
                            if (notifId != -1) {
                                (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(notifId)
                            }
                            if (providerId.isNotBlank() && titleId.isNotBlank()) {
                                val summary = com.laterbox.app.movies.domain.model.MovieTitleSummary(
                                    id = titleId,
                                    providerId = providerId,
                                    kind = com.laterbox.app.movies.domain.model.MediaKind.MOVIE,
                                    title = title,
                                    posterUrl = posterUrl
                                )
                                val triggerAt = System.currentTimeMillis() + SNOOZE_REMIND_LATER_MS
                                runCatching {
                                    appContainer.moviesRepository.scheduleViewingReminder(
                                        item = summary,
                                        triggerAtMillis = triggerAt,
                                        note = "Snoozed from notification"
                                    )
                                }
                            }
                            appContainer.notificationTelemetryClient.recordAsync(
                                category = category,
                                outcome = com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.ACTIONED,
                                actionType = "remind_later",
                                explanation = "quick_action:remind_later"
                            )
                        }

                        ACTION_MOVIES_ADD_WATCHLIST -> {
                            val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID).orEmpty()
                            val titleId = intent.getStringExtra(EXTRA_TITLE_ID).orEmpty()
                            val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Saved title" }
                            val posterUrl = intent.getStringExtra(EXTRA_POSTER_URL)
                            val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
                            val category = intent.getStringExtra(EXTRA_NOTIFICATION_CATEGORY)
                                ?.let { runCatching { NotificationCategory.valueOf(it) }.getOrNull() }
                                ?: NotificationCategory.MOVIES_DISCOVERY
                            if (notifId != -1) {
                                (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(notifId)
                            }
                            if (providerId.isNotBlank() && titleId.isNotBlank()) {
                                val summary = com.laterbox.app.movies.domain.model.MovieTitleSummary(
                                    id = titleId,
                                    providerId = providerId,
                                    kind = com.laterbox.app.movies.domain.model.MediaKind.MOVIE,
                                    title = title,
                                    posterUrl = posterUrl
                                )
                                runCatching {
                                    val alreadyInWatchlist = appContainer.database.moviesDao()
                                        .getWatchlistItem("$providerId:$titleId") != null
                                    if (!alreadyInWatchlist) {
                                        appContainer.moviesRepository.toggleWatchlist(summary)
                                    }
                                }
                            }
                            appContainer.notificationTelemetryClient.recordAsync(
                                category = category,
                                outcome = com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.ACTIONED,
                                actionType = "add_to_watchlist",
                                explanation = "quick_action:add_to_watchlist"
                            )
                        }

                        ACTION_MOVIES_NOT_INTERESTED -> {
                            val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID).orEmpty()
                            val titleId = intent.getStringExtra(EXTRA_TITLE_ID).orEmpty()
                            val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Title" }
                            val posterUrl = intent.getStringExtra(EXTRA_POSTER_URL)
                            val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
                            val category = intent.getStringExtra(EXTRA_NOTIFICATION_CATEGORY)
                                ?.let { runCatching { NotificationCategory.valueOf(it) }.getOrNull() }
                                ?: NotificationCategory.MOVIES_DISCOVERY
                            if (notifId != -1) {
                                (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(notifId)
                            }
                            if (providerId.isNotBlank() && titleId.isNotBlank()) {
                                val summary = com.laterbox.app.movies.domain.model.MovieTitleSummary(
                                    id = titleId,
                                    providerId = providerId,
                                    kind = com.laterbox.app.movies.domain.model.MediaKind.MOVIE,
                                    title = title,
                                    posterUrl = posterUrl
                                )
                                runCatching {
                                    appContainer.moviesRepository.setTitleReaction(
                                        item = summary,
                                        reaction = com.laterbox.app.data.local.entity.TitleReaction.DISLIKE,
                                        recordSignal = true
                                    )
                                }
                            }
                            appContainer.intelligenceSignalLogger.logNotificationDismissed(
                                category = category,
                                targetKey = if (providerId.isNotBlank() && titleId.isNotBlank()) "$providerId:$titleId" else null
                            )
                            appContainer.notificationTelemetryClient.recordAsync(
                                category = category,
                                outcome = com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.ACTIONED,
                                actionType = "not_interested",
                                explanation = "quick_action:not_interested"
                            )
                        }

                        ACTION_SNOOZE_LINK_REMINDER -> {
                            val linkId = intent.getLongExtra(EXTRA_LINK_ID, -1L)
                            val title = intent.getStringExtra(EXTRA_TITLE)
                            val url = intent.getStringExtra(EXTRA_URL)
                            val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
                            val category = intent.getStringExtra(EXTRA_NOTIFICATION_CATEGORY)
                                ?.let { runCatching { NotificationCategory.valueOf(it) }.getOrNull() }
                                ?: NotificationCategory.SMART_DIGEST
                            if (notifId != -1) {
                                (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(notifId)
                            }
                            if (linkId > 0L) {
                                val triggerAt = System.currentTimeMillis() + SNOOZE_REMIND_LATER_MS
                                ReminderScheduler(context).scheduleReminder(
                                    linkId = linkId,
                                    triggerAtMillis = triggerAt,
                                    title = title,
                                    url = url
                                )
                            }
                            appContainer.notificationTelemetryClient.recordAsync(
                                category = category,
                                outcome = com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.ACTIONED,
                                actionType = "remind_later",
                                explanation = "quick_action:remind_later"
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "Error handling reminder broadcast for action $action", e)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    private suspend fun <T> withNonBlockingTimeout(timeoutMs: Long, block: suspend () -> T): T? {
        val deferred = ioBudgetScope.async { block() }
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            if (deferred.isActive) {
                deferred.cancel()
            }
        }
    }

    companion object {
        private val ioBudgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val TAG = "ReminderReceiver"
        const val ACTION_TRIGGER_REMINDER = "com.laterbox.app.action.TRIGGER_REMINDER"
        const val ACTION_TRIGGER_SMART_SCHEDULE = "com.laterbox.app.action.TRIGGER_SMART_SCHEDULE"
        const val ACTION_TRIGGER_SMART_DIGEST = "com.laterbox.app.action.TRIGGER_SMART_DIGEST"
        const val ACTION_DISMISS_REMINDER = "com.laterbox.app.action.DISMISS_REMINDER"
        const val ACTION_TRIGGER_MOVIE_REMINDER = "com.laterbox.app.action.TRIGGER_MOVIE_REMINDER"
        const val ACTION_DISMISS_MOVIE_REMINDER = "com.laterbox.app.action.DISMISS_MOVIE_REMINDER"
        const val ACTION_NOTIFICATION_SWIPED = "com.laterbox.app.action.NOTIFICATION_SWIPED"
        const val ACTION_MOVIES_REMIND_LATER = "com.laterbox.app.action.MOVIES_REMIND_LATER"
        const val ACTION_MOVIES_ADD_WATCHLIST = "com.laterbox.app.action.MOVIES_ADD_WATCHLIST"
        const val ACTION_MOVIES_NOT_INTERESTED = "com.laterbox.app.action.MOVIES_NOT_INTERESTED"
        const val ACTION_SNOOZE_LINK_REMINDER = "com.laterbox.app.action.SNOOZE_LINK_REMINDER"
        const val EXTRA_LINK_ID = "extra_link_id"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val EXTRA_NOTIFICATION_CATEGORY = "extra_notification_category"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_SCHEDULE_TYPE = "extra_schedule_type"
        const val EXTRA_SLOT_KEY = "extra_slot_key"
        const val EXTRA_TARGET_MILLIS = "extra_target_millis"
        const val EXTRA_MEDIA_KEY = "extra_media_key"
        const val EXTRA_PROVIDER_ID = "extra_provider_id"
        const val EXTRA_TITLE_ID = "extra_title_id"
        const val EXTRA_POSTER_URL = "extra_poster_url"
        const val EXTRA_NOTE = "extra_note"
        const val STALE_THRESHOLD_MS = 3 * 60 * 60 * 1000L
        const val SNOOZE_REMIND_LATER_MS = 3 * 60 * 60 * 1000L
        const val GO_ASYNC_BUDGET_MS = 8_500L
        const val METADATA_FETCH_TIMEOUT_MS = 1_500L
        const val AI_COPY_TIMEOUT_MS = 3_000L
        const val MOVIES_CONTEXTUAL_TIMEOUT_MS = 2_500L
    }
}
