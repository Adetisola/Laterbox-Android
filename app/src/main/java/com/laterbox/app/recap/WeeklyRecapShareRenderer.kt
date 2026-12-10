package com.laterbox.app.recap

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.laterbox.app.movies.domain.util.DurationFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object WeeklyRecapShareRenderer {

    private const val WIDTH = 1080
    private const val HEIGHT = 1350

    fun renderBitmap(data: WeeklyRecapData, isDark: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val bgColor = Color.parseColor(if (isDark) "#141414" else "#F8F7F3")
        val cardColor = Color.parseColor(if (isDark) "#1C1C1B" else "#FDFCF9")
        val borderColor = Color.parseColor(if (isDark) "#282826" else "#E6E4DD")
        val textPrimary = Color.parseColor(if (isDark) "#EDEDEA" else "#191919")
        val textSecondary = Color.parseColor(if (isDark) "#9E9C96" else "#66645E")
        val accent = Color.parseColor(if (isDark) "#E07048" else "#C85A32")
        val accentSoft = Color.parseColor(if (isDark) "#332019" else "#F9EBE5")

        canvas.drawColor(bgColor)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = borderColor
        }

        fun drawBentoCard(left: Float, top: Float, right: Float, bottom: Float, fill: Int = cardColor) {
            val rect = RectF(left, top, right, bottom)
            paint.style = Paint.Style.FILL
            paint.color = fill
            canvas.drawRoundRect(rect, 32f, 32f, paint)
            canvas.drawRoundRect(rect, 32f, 32f, borderPaint)
        }

        val pad = 56f
        val gap = 24f

        // Header
        paint.color = accent
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        paint.textSize = 26f
        canvas.drawText("YOUR WEEK IN LATERBOX", pad, 92f, paint)

        paint.color = textPrimary
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        paint.textSize = 58f
        canvas.drawText(data.weekLabel, pad, 162f, paint)

        // Bento 1: 7-Day Rhythm Chart Card
        val chartTop = 210f
        val chartBottom = 560f
        drawBentoCard(pad, chartTop, WIDTH - pad, chartBottom)

        paint.color = textSecondary
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textSize = 26f
        canvas.drawText("7-DAY ACTIVITY RHYTHM", pad + 36f, chartTop + 56f, paint)

        val maxBarVal = (data.dailyActivity.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
        val chartAreaLeft = pad + 48f
        val chartAreaRight = WIDTH - pad - 48f
        val chartAreaBottom = chartBottom - 76f
        val chartAreaMaxHeight = 190f
        val colWidth = (chartAreaRight - chartAreaLeft) / 7f

        data.dailyActivity.forEachIndexed { i, point ->
            val cx = chartAreaLeft + colWidth * i + colWidth / 2f
            val barW = 46f
            val barH = if (point.total == 0) 8f else (point.total.toFloat() / maxBarVal.toFloat()) * chartAreaMaxHeight
            val barRect = RectF(cx - barW / 2f, chartAreaBottom - barH, cx + barW / 2f, chartAreaBottom)
            paint.style = Paint.Style.FILL
            paint.color = if (point.total > 0) accent else borderColor
            canvas.drawRoundRect(barRect, 14f, 14f, paint)

            paint.color = textSecondary
            paint.textSize = 24f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(point.dayLabel, cx, chartAreaBottom + 40f, paint)
        }
        paint.textAlign = Paint.Align.LEFT

        // Row 2: 2-Column Bento (Saved & Read | Movies & TV)
        val row2Top = chartBottom + gap
        val row2Bottom = row2Top + 310f
        val halfW = (WIDTH - pad * 2f - gap) / 2f

        drawBentoCard(pad, row2Top, pad + halfW, row2Bottom)
        drawBentoCard(pad + halfW + gap, row2Top, WIDTH - pad, row2Bottom)

        paint.color = textSecondary
        paint.textSize = 24f
        canvas.drawText("INBOX & READING", pad + 36f, row2Top + 54f, paint)
        paint.color = textPrimary
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        paint.textSize = 72f
        canvas.drawText("${data.savedLinksCount}", pad + 36f, row2Top + 148f, paint)
        paint.color = textSecondary
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        paint.textSize = 28f
        canvas.drawText("links saved · ${data.readLinksCount} read", pad + 36f, row2Top + 198f, paint)
        val topDomainText = data.topDomains.firstOrNull()?.first ?: "No top domain yet"
        paint.color = accent
        paint.textSize = 24f
        canvas.drawText("Top: $topDomainText", pad + 36f, row2Top + 256f, paint)

        val rightCardX = pad + halfW + gap
        paint.color = textSecondary
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textSize = 24f
        canvas.drawText("MOVIES & TV", rightCardX + 36f, row2Top + 54f, paint)
        val watchFormatted = DurationFormatter.formatMinutes(data.watchTimeMinutes.toInt()) ?: "0 min"
        paint.color = textPrimary
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        paint.textSize = 56f
        canvas.drawText(watchFormatted, rightCardX + 36f, row2Top + 144f, paint)
        paint.color = textSecondary
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        paint.textSize = 28f
        canvas.drawText(
            "${data.moviesWatchedCount} watched · ${data.episodesCompletedCount} completed",
            rightCardX + 36f,
            row2Top + 198f,
            paint
        )
        data.topTitleName?.let { title ->
            paint.color = accent
            paint.textSize = 24f
            canvas.drawText(title.take(26), rightCardX + 36f, row2Top + 256f, paint)
        }

        // Row 3: Downloads & Inbox Balance Card
        val row3Top = row2Bottom + gap
        val row3Bottom = row3Top + 210f
        drawBentoCard(pad, row3Top, WIDTH - pad, row3Bottom, fill = accentSoft)
        paint.color = textPrimary
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textSize = 32f
        canvas.drawText(
            "${data.downloadsCompletedCount} offline downloads saved · ${data.inboxUnreadCount} unread in Inbox",
            pad + 36f,
            row3Top + 115f,
            paint
        )

        // Footer
        paint.color = textSecondary
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        paint.textSize = 24f
        canvas.drawText("laterbox.xyz", pad, HEIGHT - 60f, paint)

        return bitmap
    }

    internal const val SHARE_CACHE_SUBDIR = "share_cards"
    internal const val SHARE_FILE_NAME = "laterbox_week_recap.png"

    internal fun createShareChooserIntent(
        context: Context,
        uri: android.net.Uri,
        weekLabel: String
    ): Intent {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "My week in Laterbox ($weekLabel)")
            clipData = android.content.ClipData.newRawUri("Laterbox Weekly Recap", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, "Share Your Week in Laterbox").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    internal fun renderAndWriteShareFile(
        context: Context,
        data: WeeklyRecapData,
        isDark: Boolean
    ): File {
        val bitmap = renderBitmap(data, isDark)
        val dir = File(context.cacheDir, SHARE_CACHE_SUBDIR).apply { mkdirs() }
        // Clean up any stale previous recap files in share_cards
        dir.listFiles()?.filter { it.name.startsWith("laterbox_week_recap") }?.forEach {
            runCatching { it.delete() }
        }
        val file = File(dir, SHARE_FILE_NAME)
        try {
            FileOutputStream(file).use { out ->
                val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
                if (!ok) error("Failed to encode weekly recap PNG")
                out.flush()
            }
        } finally {
            bitmap.recycle()
        }
        if (!file.exists() || file.length() <= 0L) {
            error("Generated weekly recap image file is empty")
        }
        return file
    }

    suspend fun shareWeeklyRecap(
        context: Context,
        data: WeeklyRecapData,
        isDark: Boolean
    ): Result<Unit> = runCatching {
        val uri = withContext(Dispatchers.IO) {
            val file = renderAndWriteShareFile(context, data, isDark)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
        val chooser = createShareChooserIntent(context, uri, data.weekLabel)
        withContext(kotlinx.coroutines.Dispatchers.Main) {
            context.startActivity(chooser)
        }
    }
}
