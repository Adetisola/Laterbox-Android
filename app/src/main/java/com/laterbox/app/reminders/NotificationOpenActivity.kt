package com.laterbox.app.reminders

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.laterbox.app.LaterboxApplication
import com.laterbox.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Trampoline-compliant Activity that handles notification interactions.
 * Routes body taps to the in-app detail sheet and action buttons to external browser,
 * while updating read states asynchronously.
 */
class NotificationOpenActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val linkId = intent.getLongExtra(EXTRA_LINK_ID, -1L)
        val targetUrl = intent.getStringExtra(EXTRA_URL)
        val notifRecordId = intent.getLongExtra(EXTRA_NOTIFICATION_RECORD_ID, -1L)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        val targetMode = intent.getStringExtra(EXTRA_TARGET_MODE) ?: MODE_OPEN_LINK_DETAIL
        val destination = intent.getStringExtra(EXTRA_DESTINATION)
        val chatInitialPrompt = intent.getStringExtra(EXTRA_CHAT_INITIAL_PROMPT)
        val isReminder = intent.getBooleanExtra(EXTRA_IS_REMINDER, false)
        val notificationCategory = intent.getStringExtra(EXTRA_NOTIFICATION_CATEGORY)?.let { raw ->
            runCatching { NotificationCategory.valueOf(raw) }.getOrNull()
        }
        val actionType = intent.getStringExtra(EXTRA_ACTION_TYPE)?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (targetMode == MODE_OPEN_BROWSER) "open_link" else "body_tap"
        val shouldIncrementReminderOpened = isReminder ||
            (linkId > 0 && targetMode != MODE_OPEN_DESTINATION && !intent.hasExtra(EXTRA_IS_REMINDER))

        // 1. Cancel the active status bar notification
        if (notificationId != -1) {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            notificationManager?.cancel(notificationId)
        }

        // 2. Mark the saved link and notification history record as read asynchronously
        val container = (applicationContext as? LaterboxApplication)?.container
        if (container != null) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    if (linkId > 0 && targetMode != MODE_OPEN_DESTINATION) {
                        container.linkRepository.setRead(linkId, true)
                    }
                    if (shouldIncrementReminderOpened) {
                        container.userPreferencesRepository.incrementRemindersOpened()
                    }
                    if (notificationCategory != null) {
                        val instanceKey = when {
                            notifRecordId > 0L -> "rec:$notifRecordId"
                            notificationId != -1 -> "nid:$notificationId:${notificationCategory.name}"
                            else -> null
                        }
                        container.notificationGovernor.recordNotificationOpened(
                            category = notificationCategory,
                            notificationInstanceKey = instanceKey
                        )
                        container.intelligenceSignalLogger.logNotificationOpened(
                            category = notificationCategory,
                            targetKey = if (linkId > 0) "link:$linkId" else null
                        )
                        val telemetryOutcome = if (actionType == "body_tap") {
                            com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.OPENED
                        } else {
                            com.laterbox.app.reminders.intelligence.NotificationTelemetryOutcome.ACTIONED
                        }
                        container.notificationTelemetryClient.recordAsync(
                            category = notificationCategory,
                            outcome = telemetryOutcome,
                            actionType = actionType,
                            explanation = if (actionType == "body_tap") "user_tapped_notification" else "quick_action:$actionType"
                        )
                    }
                    if (notifRecordId > 0) {
                        container.notificationHistoryRepository.markAsRead(notifRecordId)
                    } else if (linkId > 0) {
                        container.notificationHistoryRepository.markReadByLinkId(linkId)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to update link/notification read state", e)
                }
            }
        }

        // 3. Route according to interaction mode
        if (targetMode == MODE_OPEN_BROWSER) {
            if (!targetUrl.isNullOrBlank()) {
                try {
                    val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    startActivity(browserIntent)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to open target URL: $targetUrl", e)
                }
            }
        } else if (targetMode == MODE_OPEN_DESTINATION && !destination.isNullOrBlank()) {
            try {
                val mainIntent = Intent(this, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_OPEN_DESTINATION, destination)
                    if (!chatInitialPrompt.isNullOrBlank()) {
                        putExtra(MainActivity.EXTRA_CHAT_INITIAL_PROMPT, chatInitialPrompt)
                    }
                    if (linkId > 0) {
                        putExtra(MainActivity.EXTRA_OPEN_LINK_ID, linkId)
                    }
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                startActivity(mainIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to navigate to destination $destination", e)
            }
        } else {
            // Notification body tap: Open Laterbox and navigate to the saved link's detail sheet
            try {
                val mainIntent = Intent(this, MainActivity::class.java).apply {
                    if (linkId > 0) {
                        putExtra(MainActivity.EXTRA_OPEN_LINK_ID, linkId)
                    }
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                startActivity(mainIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to navigate to MainActivity for link $linkId", e)
            }
        }

        // 4. Cleanly finish internal routing activity
        finish()
    }

    companion object {
        private const val TAG = "NotificationOpenActivity"
        const val EXTRA_LINK_ID = "extra_link_id"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_NOTIFICATION_RECORD_ID = "extra_notification_record_id"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val EXTRA_TARGET_MODE = "extra_target_mode"
        const val EXTRA_DESTINATION = "extra_destination"
        const val EXTRA_CHAT_INITIAL_PROMPT = "extra_chat_initial_prompt"
        const val EXTRA_IS_REMINDER = "extra_is_reminder"
        const val EXTRA_NOTIFICATION_CATEGORY = "extra_notification_category"
        const val EXTRA_ACTION_TYPE = "extra_action_type"

        const val MODE_OPEN_LINK_DETAIL = "mode_open_link_detail"
        const val MODE_OPEN_BROWSER = "mode_open_browser"
        const val MODE_OPEN_DESTINATION = "mode_open_destination"

        fun createIntent(
            context: Context,
            linkId: Long,
            url: String,
            notificationRecordId: Long,
            notificationId: Int,
            mode: String = MODE_OPEN_LINK_DETAIL,
            destination: String? = null,
            chatInitialPrompt: String? = null,
            isReminder: Boolean = false,
            category: NotificationCategory? = null,
            actionType: String? = null
        ): Intent {
            return Intent(context, NotificationOpenActivity::class.java).apply {
                putExtra(EXTRA_LINK_ID, linkId)
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_NOTIFICATION_RECORD_ID, notificationRecordId)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_TARGET_MODE, mode)
                putExtra(EXTRA_IS_REMINDER, isReminder)
                if (category != null) putExtra(EXTRA_NOTIFICATION_CATEGORY, category.name)
                if (!actionType.isNullOrBlank()) putExtra(EXTRA_ACTION_TYPE, actionType)
                if (!destination.isNullOrBlank()) putExtra(EXTRA_DESTINATION, destination)
                if (!chatInitialPrompt.isNullOrBlank()) putExtra(EXTRA_CHAT_INITIAL_PROMPT, chatInitialPrompt)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
    }
}
