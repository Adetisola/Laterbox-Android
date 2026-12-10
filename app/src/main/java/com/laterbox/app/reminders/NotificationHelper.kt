package com.laterbox.app.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.laterbox.app.R
import com.laterbox.app.ai.ReminderOrigin
import com.laterbox.app.ai.SmartReminderCopy
import com.laterbox.app.domain.model.SavedLink
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

object NotificationHelper {

    const val CHANNEL_ID_REMINDERS = "channel_link_reminders"
    const val CHANNEL_ID_RECOVERY = "channel_recovery_alerts"
    const val CHANNEL_ID_HEALTH = "channel_app_health"
    const val CHANNEL_ID_TIPS_SUMMARIES = "channel_tips_summaries"

    private const val CHANNEL_NAME = "Link Reminders"
    private const val CHANNEL_DESCRIPTION = "Quiet reminders for links you saved to revisit later"
    private const val DEDUP_PREFS_NAME = "laterbox_notif_dedup"
    private const val MAX_DEDUP_ENTRIES = 80

    fun isWithinQuietHours(hourOfDay: Int, startHour: Int, endHour: Int): Boolean {
        val h = hourOfDay.coerceIn(0, 23)
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        if (s == e) return false
        return if (s > e) {
            h >= s || h < e
        } else {
            h in s until e
        }
    }

    internal fun claimDedupKey(context: Context, dedupKey: String): Boolean {
        if (dedupKey.isBlank()) return true
        val prefs = context.applicationContext.getSharedPreferences(DEDUP_PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains(dedupKey)) return false
        val editor = prefs.edit()
        if (prefs.all.size >= MAX_DEDUP_ENTRIES) {
            val oldest = prefs.all.entries.sortedBy { (it.value as? Long) ?: 0L }.take(20)
            oldest.forEach { editor.remove(it.key) }
        }
        editor.putLong(dedupKey, System.currentTimeMillis()).apply()
        return true
    }

    fun createNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            val remindersChannel = NotificationChannel(
                CHANNEL_ID_REMINDERS,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = CHANNEL_DESCRIPTION
                enableLights(true)
                enableVibration(true)
                setShowBadge(true)
            }

            val recoveryChannel = NotificationChannel(
                CHANNEL_ID_RECOVERY,
                "Media & Download Recovery",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when a background media inspection or download fails terminally"
                setShowBadge(true)
            }

            val healthChannel = NotificationChannel(
                CHANNEL_ID_HEALTH,
                "App Health Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Actionable alerts for media engine, storage, or permission issues"
                setShowBadge(true)
            }

            val tipsChannel = NotificationChannel(
                CHANNEL_ID_TIPS_SUMMARIES,
                "Summaries & Helpful Tips",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Contextual catch-up summaries and non-repeating Laterbox feature tips"
                setShowBadge(false)
            }

            notificationManager.createNotificationChannels(
                listOf(remindersChannel, recoveryChannel, healthChannel, tipsChannel)
            )
        }
    }

    suspend fun showReminderNotification(
        context: Context,
        link: SavedLink,
        userName: String? = null,
        origin: ReminderOrigin = ReminderOrigin.SMART_DIGEST,
        copy: SmartReminderCopy? = null,
        skipMetadataFetch: Boolean = false
    ): Boolean {
        createNotificationChannels(context)

        // Android 13+ permission check
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permissionGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!permissionGranted) {
                return false
            }
        }

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val app = context.applicationContext as? com.laterbox.app.LaterboxApplication

        // 1. Re-read latest SavedLink from Room DB so recently enriched metadata is captured
        var effectiveLink = app?.container?.linkRepository?.let { repo ->
            repo.getLinkById(link.id).first() ?: link
        } ?: link

        // 2. Best-effort non-blocking metadata retrieval if preview image is missing (skipped if caller already fetched)
        if (!skipMetadataFetch && effectiveLink.previewImageUrl.isNullOrBlank() && effectiveLink.id > 0) {
            withTimeoutOrNull(1500L) {
                app?.container?.linkRepository?.fetchMetadataNow(effectiveLink.id)
            }
            effectiveLink = app?.container?.linkRepository?.let { repo ->
                repo.getLinkById(effectiveLink.id).first() ?: effectiveLink
            } ?: effectiveLink
        }

        // Use AI copy if provided, otherwise warm personalized context title & body
        val title = copy?.title ?: if (origin == ReminderOrigin.MANUAL) {
            if (!userName.isNullOrBlank()) "Hi $userName, here is what you scheduled" else "Your scheduled reminder"
        } else {
            if (!userName.isNullOrBlank()) "Hi $userName, your link is waiting" else "Revisit your saved link"
        }

        val body = copy?.body ?: if (origin == ReminderOrigin.MANUAL) {
            if (!effectiveLink.personalNote.isNullOrBlank()) {
                "You asked to be reminded: \"${effectiveLink.personalNote}\" • ${effectiveLink.title}"
            } else {
                "You asked to revisit \"${effectiveLink.title}\" from ${effectiveLink.domain}."
            }
        } else {
            if (!effectiveLink.personalNote.isNullOrBlank()) {
                "\"${effectiveLink.personalNote}\" • ${effectiveLink.title}"
            } else {
                "${effectiveLink.title} • ${effectiveLink.domain}"
            }
        }

        val isManual = origin == ReminderOrigin.MANUAL
        val notificationId = if (isManual) {
            NotificationIds.linkReminderNotificationId(effectiveLink.id)
        } else {
            NotificationIds.smartDigestNotificationId(effectiveLink.id)
        }
        val contentRequestCode = if (isManual) {
            NotificationIds.linkReminderContentRequestCode(effectiveLink.id)
        } else {
            NotificationIds.smartDigestContentRequestCode(effectiveLink.id)
        }
        val openBrowserRequestCode = if (isManual) {
            NotificationIds.linkReminderOpenBrowserRequestCode(effectiveLink.id)
        } else {
            NotificationIds.smartDigestOpenBrowserRequestCode(effectiveLink.id)
        }
        val dismissRequestCode = if (isManual) {
            NotificationIds.linkReminderDismissRequestCode(effectiveLink.id)
        } else {
            NotificationIds.smartDigestDismissRequestCode(effectiveLink.id)
        }

        // 3. Record in-app notification history
        val historyRepo = app?.container?.notificationHistoryRepository
        val notificationRecordId = historyRepo?.recordNotification(
            linkId = effectiveLink.id,
            url = effectiveLink.originalUrl,
            title = title,
            body = body,
            origin = origin.name,
            domain = effectiveLink.domain,
            siteName = effectiveLink.siteName,
            previewImageUrl = effectiveLink.previewImageUrl,
            faviconUrl = effectiveLink.faviconUrl,
            isRead = false,
            createdAt = System.currentTimeMillis()
        ) ?: -1L

        // 4. Intent routing:
        // Body tap routes to in-app link detail sheet in Laterbox
        val openCategory = if (isManual) {
            NotificationCategory.MANUAL_LINK_REMINDER
        } else {
            NotificationCategory.SMART_DIGEST
        }
        val openDetailIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = effectiveLink.id,
            url = effectiveLink.originalUrl,
            notificationRecordId = notificationRecordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_LINK_DETAIL,
            isReminder = true,
            category = openCategory
        )
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            contentRequestCode,
            openDetailIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Action: "Open Link" button routes directly to external browser
        val openBrowserIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = effectiveLink.id,
            url = effectiveLink.originalUrl,
            notificationRecordId = notificationRecordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_BROWSER,
            isReminder = true,
            category = openCategory
        )
        val openBrowserPendingIntent = PendingIntent.getActivity(
            context,
            openBrowserRequestCode,
            openBrowserIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Action: Dismiss Reminder
        val dismissIntent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_DISMISS_REMINDER
            putExtra(ReminderReceiver.EXTRA_LINK_ID, effectiveLink.id)
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context,
            dismissRequestCode,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Action: "Remind me later" (+3h snooze) for Smart Digest; "Dismiss" for manual reminders
        val snoozeIntent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_SNOOZE_LINK_REMINDER
            putExtra(ReminderReceiver.EXTRA_LINK_ID, effectiveLink.id)
            putExtra(ReminderReceiver.EXTRA_TITLE, effectiveLink.title)
            putExtra(ReminderReceiver.EXTRA_URL, effectiveLink.originalUrl)
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_CATEGORY, openCategory.name)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(
            context,
            NotificationIds.linkActionRemindLaterRequestCode(effectiveLink.id),
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 5. Image & Branding: fetch OG preview image (must meet rich-preview size so favicons
        // are NEVER stretched into BigPictureStyle), or recognized platform brand bitmap, or site logo
        val rawPreviewBitmap: Bitmap? = fetchPreviewImage(context, effectiveLink.previewImageUrl)
        val richPreviewBitmap: Bitmap? = rawPreviewBitmap?.takeIf { isRichPreviewBitmap(it) }
        val smallPreviewAsIcon: Bitmap? = if (richPreviewBitmap == null) rawPreviewBitmap else null
        val brand = com.laterbox.app.domain.util.PlatformBrandResolver.resolve(effectiveLink.domain)
        val fallbackLogoBitmap: Bitmap? = if (richPreviewBitmap == null) {
            smallPreviewAsIcon ?: if (brand != null) {
                renderVectorToBitmap(context, brand.iconRes)
            } else {
                fetchSiteLogo(context, effectiveLink)
            }
        } else {
            null
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_laterbox) // Compliant monochrome small icon
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(
                R.drawable.ic_huge_arrow_up_right,
                "Open Link",
                openBrowserPendingIntent
            )

        if (isManual) {
            builder.addAction(
                R.drawable.ic_huge_close,
                "Dismiss",
                dismissPendingIntent
            )
        } else {
            builder.addAction(
                R.drawable.ic_stat_laterbox,
                "Remind me later",
                snoozePendingIntent
            )
        }

        if (!isManual) {
            builder.setDeleteIntent(
                createTier3SwipeDeleteIntent(
                    context = context,
                    notificationId = notificationId,
                    category = NotificationCategory.SMART_DIGEST
                )
            )
        }

        if (richPreviewBitmap != null) {
            builder.setLargeIcon(richPreviewBitmap)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(richPreviewBitmap)
                    .setBigContentTitle(title)
                    .setSummaryText(body)
            )
        } else {
            if (fallbackLogoBitmap != null) {
                builder.setLargeIcon(fallbackLogoBitmap)
            }
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }

        notificationManager.notify(notificationId, builder.build())
        try {
            app?.container?.userPreferencesRepository?.incrementRemindersDelivered()
        } catch (_: Throwable) {}
        return true
    }

    suspend fun showSmartDigestNotification(
        context: Context,
        link: SavedLink,
        copy: SmartReminderCopy
    ): Boolean {
        return showReminderNotification(
            context = context,
            link = link,
            origin = copy.origin,
            copy = copy
        )
    }

    /**
     * Checks OS notification permission, app-level notification toggle, and channel importance,
     * returning a granular suppression reason (`os_permission_denied` or `channel_disabled`),
     * or `null` when delivery is permitted.
     */
    fun checkDeliveryBlockReason(context: Context, channelId: String = CHANNEL_ID_REMINDERS): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return "os_permission_denied"
        }
        if (!androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return "os_permission_denied"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            createNotificationChannels(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = nm?.getNotificationChannel(channelId)
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                return "channel_disabled"
            }
        }
        return null
    }

    /**
     * Returns true only for bitmaps large enough to render crisply in BigPictureStyle
     * without stretching small favicons (e.g., 32x32, 64x64, 128x128).
     */
    internal fun isRichPreviewBitmap(bitmap: Bitmap): Boolean =
        bitmap.width >= MIN_BIG_PICTURE_WIDTH_PX && bitmap.height >= MIN_BIG_PICTURE_HEIGHT_PX

    private const val MIN_BIG_PICTURE_WIDTH_PX = 200
    private const val MIN_BIG_PICTURE_HEIGHT_PX = 120

    private fun hasNotificationPermission(context: Context): Boolean =
        checkDeliveryBlockReason(context, CHANNEL_ID_REMINDERS) == null

    suspend fun showExtractionFailedNotification(
        context: Context,
        savedLinkId: Long,
        url: String,
        linkTitle: String,
        errorMessage: String,
        dedupKey: String
    ): Boolean {
        createNotificationChannels(context)
        if (!hasNotificationPermission(context)) return false
        if (!claimDedupKey(context, dedupKey)) return false

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val domain = try {
            Uri.parse(url).host?.removePrefix("www.") ?: "laterbox.app"
        } catch (_: Throwable) {
            "laterbox.app"
        }
        val title = "Media inspection failed"
        val body = "$linkTitle: $errorMessage"
        val notificationId = NotificationIds.extractionFailedNotificationId(savedLinkId)

        val app = context.applicationContext as? com.laterbox.app.LaterboxApplication
        val recordId = app?.container?.notificationHistoryRepository?.recordNotification(
            linkId = savedLinkId,
            url = url,
            title = title,
            body = body,
            origin = "EXTRACTION_FAILED",
            domain = domain,
            siteName = null,
            previewImageUrl = null,
            faviconUrl = null,
            isRead = false,
            createdAt = System.currentTimeMillis()
        ) ?: -1L

        val openDetailIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = savedLinkId,
            url = url,
            notificationRecordId = recordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_LINK_DETAIL,
            category = NotificationCategory.EXTRACTION_FAILURE
        )
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openDetailIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val askAiIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = savedLinkId,
            url = url,
            notificationRecordId = recordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_DESTINATION,
            destination = "chat",
            chatInitialPrompt = "Why did media inspection fail for \"$linkTitle\" (linkId=$savedLinkId)?",
            category = NotificationCategory.EXTRACTION_FAILURE
        )
        val askAiPendingIntent = PendingIntent.getActivity(
            context,
            NotificationIds.extractionFailedAskAiRequestCode(savedLinkId),
            askAiIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_RECOVERY)
            .setSmallIcon(R.drawable.ic_stat_laterbox)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(R.drawable.ic_huge_arrow_up_right, "Open link", pendingIntent)
            .addAction(R.drawable.ic_huge_sparkles, "Ask assistant", askAiPendingIntent)
            .build()

        notificationManager.notify(notificationId, notification)
        return true
    }

    suspend fun showDownloadFailedNotification(
        context: Context,
        taskId: String,
        savedLinkId: Long,
        title: String,
        errorMessage: String,
        dedupKey: String
    ): Boolean {
        createNotificationChannels(context)
        if (!hasNotificationPermission(context)) return false
        if (!claimDedupKey(context, dedupKey)) return false

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val notifTitle = "Download failed"
        val body = "$title: $errorMessage"
        val notificationId = NotificationIds.downloadFailedNotificationId(taskId)

        val app = context.applicationContext as? com.laterbox.app.LaterboxApplication
        val recordId = app?.container?.notificationHistoryRepository?.recordNotification(
            linkId = savedLinkId.takeIf { it > 0 },
            url = "laterbox://downloads",
            title = notifTitle,
            body = body,
            origin = "DOWNLOAD_FAILED",
            domain = "downloads",
            siteName = null,
            previewImageUrl = null,
            faviconUrl = null,
            isRead = false,
            createdAt = System.currentTimeMillis()
        ) ?: -1L

        val openDownloadsIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = savedLinkId,
            url = "laterbox://downloads",
            notificationRecordId = recordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_DESTINATION,
            destination = "downloads",
            category = NotificationCategory.DOWNLOAD_FAILURE
        )
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openDownloadsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_RECOVERY)
            .setSmallIcon(R.drawable.ic_stat_laterbox)
            .setContentTitle(notifTitle)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(R.drawable.ic_huge_download, "View queue", pendingIntent)
            .build()

        notificationManager.notify(notificationId, notification)
        return true
    }

    suspend fun showAppHealthNotification(
        context: Context,
        title: String,
        body: String
    ): Boolean {
        createNotificationChannels(context)
        if (!hasNotificationPermission(context)) return false

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val notificationId = NotificationIds.APP_HEALTH_NOTIFICATION_ID
        val app = context.applicationContext as? com.laterbox.app.LaterboxApplication
        val recordId = app?.container?.notificationHistoryRepository?.recordNotification(
            linkId = null,
            url = "laterbox://chat",
            title = title,
            body = body,
            origin = "APP_HEALTH",
            domain = "laterbox.app",
            siteName = null,
            previewImageUrl = null,
            faviconUrl = null,
            isRead = false,
            createdAt = System.currentTimeMillis()
        ) ?: -1L

        val openHealthChatIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = -1L,
            url = "laterbox://chat",
            notificationRecordId = recordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_DESTINATION,
            destination = "chat",
            chatInitialPrompt = "Run an app health check and explain how to fix any issues",
            category = NotificationCategory.APP_HEALTH
        )
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openHealthChatIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_HEALTH)
            .setSmallIcon(R.drawable.ic_stat_laterbox)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        notificationManager.notify(notificationId, notification)
        return true
    }

    suspend fun showContextualSummaryOrTipNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        destination: String,
        initialPrompt: String?,
        category: NotificationCategory = if (initialPrompt != null) {
            NotificationCategory.CONTEXTUAL_SUMMARY
        } else {
            NotificationCategory.HELPFUL_TIP
        }
    ): Boolean {
        createNotificationChannels(context)
        if (!hasNotificationPermission(context)) return false

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val app = context.applicationContext as? com.laterbox.app.LaterboxApplication
        val recordId = app?.container?.notificationHistoryRepository?.recordNotification(
            linkId = null,
            url = "laterbox://$destination",
            title = title,
            body = body,
            origin = if (initialPrompt != null) "CONTEXTUAL_SUMMARY" else "HELPFUL_TIP",
            domain = "laterbox.app",
            siteName = null,
            previewImageUrl = null,
            faviconUrl = null,
            isRead = false,
            createdAt = System.currentTimeMillis()
        ) ?: -1L

        val openIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = -1L,
            url = "laterbox://$destination",
            notificationRecordId = recordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_DESTINATION,
            destination = destination,
            chatInitialPrompt = initialPrompt,
            category = category
        )
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_TIPS_SUMMARIES)
            .setSmallIcon(R.drawable.ic_stat_laterbox)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setDeleteIntent(createTier3SwipeDeleteIntent(context, notificationId, category))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        notificationManager.notify(notificationId, notification)
        return true
    }

    suspend fun showMovieViewingReminderNotification(
        context: Context,
        mediaKey: String,
        providerId: String,
        titleId: String,
        title: String,
        note: String? = null,
        posterUrl: String? = null
    ): Boolean {
        createNotificationChannels(context)
        if (!hasNotificationPermission(context)) return false

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val notificationId = NotificationIds.movieReminderId(mediaKey)
        val destinationRoute = com.laterbox.app.ui.navigation.LaterboxDestination.MovieDetail.createRoute(
            providerId = providerId,
            titleId = titleId
        )
        val deepLinkUrl = "laterbox://$destinationRoute"
        val cleanTitle = title.ifBlank { "Movies & TV reminder" }
        val body = if (!note.isNullOrBlank()) {
            "\"${note.trim()}\" • Time to watch $cleanTitle."
        } else {
            "Your reminder for \"$cleanTitle\" is ready in Movies & TV."
        }

        val app = context.applicationContext as? com.laterbox.app.LaterboxApplication
        val recordId = app?.container?.notificationHistoryRepository?.recordNotification(
            linkId = null,
            url = deepLinkUrl,
            title = cleanTitle,
            body = body,
            origin = "MOVIE_REMINDER",
            domain = "movies",
            siteName = "Movies & TV",
            previewImageUrl = posterUrl,
            faviconUrl = null,
            isRead = false,
            createdAt = System.currentTimeMillis()
        ) ?: -1L

        val openDetailIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = -1L,
            url = deepLinkUrl,
            notificationRecordId = recordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_DESTINATION,
            destination = destinationRoute,
            isReminder = true,
            category = NotificationCategory.MOVIE_VIEWING_REMINDER
        )
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openDetailIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_DISMISS_MOVIE_REMINDER
            putExtra(ReminderReceiver.EXTRA_MEDIA_KEY, mediaKey)
            putExtra(ReminderReceiver.EXTRA_PROVIDER_ID, providerId)
            putExtra(ReminderReceiver.EXTRA_TITLE_ID, titleId)
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context,
            NotificationIds.movieReminderDismissRequestCode(mediaKey),
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val posterBitmap = fetchPreviewImage(context, posterUrl)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_laterbox)
            .setContentTitle(cleanTitle)
            .setContentText(body)
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(
                R.drawable.ic_huge_close,
                "Dismiss",
                dismissPendingIntent
            )

        if (posterBitmap != null) {
            builder.setLargeIcon(posterBitmap)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(posterBitmap)
                    .setBigContentTitle(cleanTitle)
                    .setSummaryText(body)
            )
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }

        notificationManager.notify(notificationId, builder.build())
        try {
            app?.container?.userPreferencesRepository?.incrementRemindersDelivered()
        } catch (_: Throwable) {}
        return true
    }

    suspend fun showMoviesSmartNudgeNotification(
        context: Context,
        dedupKey: String,
        notificationId: Int,
        providerId: String,
        titleId: String,
        title: String,
        body: String,
        originTag: String = "MOVIES_NUDGE",
        posterUrl: String? = null,
        category: NotificationCategory = NotificationCategory.MOVIES_CONTINUE_WATCHING
    ): Boolean {
        createNotificationChannels(context)
        if (!hasNotificationPermission(context)) return false
        if (!claimDedupKey(context, dedupKey)) return false

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        val destinationRoute = com.laterbox.app.ui.navigation.LaterboxDestination.MovieDetail.createRoute(
            providerId = providerId,
            titleId = titleId
        )
        val deepLinkUrl = "laterbox://$destinationRoute"
        val app = context.applicationContext as? com.laterbox.app.LaterboxApplication
        val recordId = app?.container?.notificationHistoryRepository?.recordNotification(
            linkId = null,
            url = deepLinkUrl,
            title = title,
            body = body,
            origin = originTag,
            domain = "movies",
            siteName = "Movies & TV",
            previewImageUrl = posterUrl,
            faviconUrl = null,
            isRead = false,
            createdAt = System.currentTimeMillis()
        ) ?: -1L

        val openDetailIntent = NotificationOpenActivity.createIntent(
            context = context,
            linkId = -1L,
            url = deepLinkUrl,
            notificationRecordId = recordId,
            notificationId = notificationId,
            mode = NotificationOpenActivity.MODE_OPEN_DESTINATION,
            destination = destinationRoute,
            category = category,
            actionType = "body_tap"
        )
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openDetailIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val posterBitmap = fetchPreviewImage(context, posterUrl)
        val richPosterBitmap = posterBitmap?.takeIf { isRichPreviewBitmap(it) }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_laterbox)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pendingIntent)
            .setDeleteIntent(createTier3SwipeDeleteIntent(context, notificationId, category))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)

        // Contextual quick actions per Movies & TV notification category
        when (category) {
            NotificationCategory.MOVIES_CONTINUE_WATCHING,
            NotificationCategory.MOVIES_NEW_SEASON -> {
                val playIntent = NotificationOpenActivity.createIntent(
                    context = context,
                    linkId = -1L,
                    url = deepLinkUrl,
                    notificationRecordId = recordId,
                    notificationId = notificationId,
                    mode = NotificationOpenActivity.MODE_OPEN_DESTINATION,
                    destination = destinationRoute,
                    category = category,
                    actionType = "play"
                )
                val playPi = PendingIntent.getActivity(
                    context,
                    NotificationIds.moviesActionPrimaryRequestCode(notificationId),
                    playIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val remindLaterIntent = Intent(context, ReminderReceiver::class.java).apply {
                    action = ReminderReceiver.ACTION_MOVIES_REMIND_LATER
                    putExtra(ReminderReceiver.EXTRA_PROVIDER_ID, providerId)
                    putExtra(ReminderReceiver.EXTRA_TITLE_ID, titleId)
                    putExtra(ReminderReceiver.EXTRA_TITLE, title)
                    putExtra(ReminderReceiver.EXTRA_POSTER_URL, posterUrl)
                    putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(ReminderReceiver.EXTRA_NOTIFICATION_CATEGORY, category.name)
                }
                val remindLaterPi = PendingIntent.getBroadcast(
                    context,
                    NotificationIds.moviesActionRemindLaterRequestCode(notificationId),
                    remindLaterIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(R.drawable.ic_huge_arrow_up_right, "Play", playPi)
                builder.addAction(R.drawable.ic_stat_laterbox, "Remind me later", remindLaterPi)
            }
            NotificationCategory.MOVIES_WATCHLIST -> {
                val watchNowIntent = NotificationOpenActivity.createIntent(
                    context = context,
                    linkId = -1L,
                    url = deepLinkUrl,
                    notificationRecordId = recordId,
                    notificationId = notificationId,
                    mode = NotificationOpenActivity.MODE_OPEN_DESTINATION,
                    destination = destinationRoute,
                    category = category,
                    actionType = "open_title"
                )
                val watchNowPi = PendingIntent.getActivity(
                    context,
                    NotificationIds.moviesActionPrimaryRequestCode(notificationId),
                    watchNowIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val remindLaterIntent = Intent(context, ReminderReceiver::class.java).apply {
                    action = ReminderReceiver.ACTION_MOVIES_REMIND_LATER
                    putExtra(ReminderReceiver.EXTRA_PROVIDER_ID, providerId)
                    putExtra(ReminderReceiver.EXTRA_TITLE_ID, titleId)
                    putExtra(ReminderReceiver.EXTRA_TITLE, title)
                    putExtra(ReminderReceiver.EXTRA_POSTER_URL, posterUrl)
                    putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(ReminderReceiver.EXTRA_NOTIFICATION_CATEGORY, category.name)
                }
                val remindLaterPi = PendingIntent.getBroadcast(
                    context,
                    NotificationIds.moviesActionRemindLaterRequestCode(notificationId),
                    remindLaterIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(R.drawable.ic_huge_arrow_up_right, "Watch now", watchNowPi)
                builder.addAction(R.drawable.ic_stat_laterbox, "Remind me later", remindLaterPi)
            }
            NotificationCategory.MOVIES_DISCOVERY -> {
                val addWatchlistIntent = Intent(context, ReminderReceiver::class.java).apply {
                    action = ReminderReceiver.ACTION_MOVIES_ADD_WATCHLIST
                    putExtra(ReminderReceiver.EXTRA_PROVIDER_ID, providerId)
                    putExtra(ReminderReceiver.EXTRA_TITLE_ID, titleId)
                    putExtra(ReminderReceiver.EXTRA_TITLE, title)
                    putExtra(ReminderReceiver.EXTRA_POSTER_URL, posterUrl)
                    putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(ReminderReceiver.EXTRA_NOTIFICATION_CATEGORY, category.name)
                }
                val addWatchlistPi = PendingIntent.getBroadcast(
                    context,
                    NotificationIds.moviesActionWatchlistRequestCode(notificationId),
                    addWatchlistIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notInterestedIntent = Intent(context, ReminderReceiver::class.java).apply {
                    action = ReminderReceiver.ACTION_MOVIES_NOT_INTERESTED
                    putExtra(ReminderReceiver.EXTRA_PROVIDER_ID, providerId)
                    putExtra(ReminderReceiver.EXTRA_TITLE_ID, titleId)
                    putExtra(ReminderReceiver.EXTRA_TITLE, title)
                    putExtra(ReminderReceiver.EXTRA_POSTER_URL, posterUrl)
                    putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(ReminderReceiver.EXTRA_NOTIFICATION_CATEGORY, category.name)
                }
                val notInterestedPi = PendingIntent.getBroadcast(
                    context,
                    NotificationIds.moviesActionNotInterestedRequestCode(notificationId),
                    notInterestedIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(R.drawable.ic_stat_laterbox, "Add to Watchlist", addWatchlistPi)
                builder.addAction(R.drawable.ic_huge_close, "Not interested", notInterestedPi)
            }
            else -> Unit
        }

        if (richPosterBitmap != null) {
            builder.setLargeIcon(richPosterBitmap)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(richPosterBitmap)
                    .setBigContentTitle(title)
                    .setSummaryText(body)
            )
        } else {
            if (posterBitmap != null) {
                builder.setLargeIcon(posterBitmap)
            }
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }

        notificationManager.notify(notificationId, builder.build())
        return true
    }

    private fun createTier3SwipeDeleteIntent(
        context: Context,
        notificationId: Int,
        category: NotificationCategory
    ): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_NOTIFICATION_SWIPED
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(ReminderReceiver.EXTRA_NOTIFICATION_CATEGORY, category.name)
        }
        return PendingIntent.getBroadcast(
            context,
            NotificationIds.tier3DeleteIntentRequestCode(notificationId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    @DrawableRes
    fun resolvePlatformIcon(domain: String): Int {
        return com.laterbox.app.domain.util.PlatformBrandResolver.resolve(domain)?.iconRes
            ?: R.drawable.ic_platform_web
    }

    private fun renderVectorToBitmap(context: Context, @DrawableRes drawableRes: Int): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, drawableRes) ?: return null
        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    private suspend fun fetchPreviewImage(context: Context, url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        return withTimeoutOrNull(2_000L) {
            try {
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .allowHardware(false)
                    .size(1024, 512)
                    .scale(coil.size.Scale.FIT)
                    .precision(coil.size.Precision.INEXACT)
                    .build()
                val result = Coil.imageLoader(context).execute(request)
                if (result is SuccessResult) {
                    (result.drawable as? BitmapDrawable)?.bitmap
                } else null
            } catch (_: Exception) {
                null
            }
        }
    }

    private suspend fun fetchSiteLogo(context: Context, link: SavedLink): Bitmap? {
        return withTimeoutOrNull(1_500L) {
            val candidateUrls = listOfNotNull(
                link.faviconUrl,
                if (link.domain.isNotBlank()) "https://www.google.com/s2/favicons?domain=${link.domain}&sz=128" else null
            )

            val imageLoader = Coil.imageLoader(context)
            for (url in candidateUrls) {
                try {
                    val request = ImageRequest.Builder(context)
                        .data(url)
                        .allowHardware(false)
                        .size(192, 192)
                        .build()
                    val result = imageLoader.execute(request)
                    if (result is SuccessResult) {
                        val bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                        if (bitmap != null) return@withTimeoutOrNull bitmap
                    }
                } catch (_: Exception) {
                    // Try next candidate
                }
            }

            // Fallback: Generate clean circular monogram bitmap
            createMonogramBitmap(link.domain)
        }
    }

    private fun createMonogramBitmap(domain: String): Bitmap {
        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#C25E40") // Laterbox Terracotta accent
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)

        val cleanDomain = domain.removePrefix("www.")
        val letter = cleanDomain.firstOrNull { it.isLetter() }?.uppercaseChar()?.toString() ?: "L"
        val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 64f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD)
            textAlign = android.graphics.Paint.Align.CENTER
        }
        val yPos = (canvas.height / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(letter, canvas.width / 2f, yPos, textPaint)
        return bitmap
    }
}
