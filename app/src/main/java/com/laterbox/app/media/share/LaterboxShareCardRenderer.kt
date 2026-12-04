package com.laterbox.app.media.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import com.laterbox.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Renders an exact 1080 x 1350 (4:5) branded Laterbox editorial share card off the main thread.
 *
 * All bitmap copies allocated during rendering are recycled strictly inside this renderer;
 * caller-owned Coil cache bitmaps are never mutated or recycled directly.
 */
object LaterboxShareCardRenderer {

    const val CARD_WIDTH_PX = 1080
    const val CARD_HEIGHT_PX = 1350

    private const val CARD_INSET_PX = 34f
    private const val CARD_CORNER_RADIUS_PX = 28f
    private const val CONTENT_PADDING_X_PX = 78f
    private const val CONTENT_WIDTH_PX = CARD_WIDTH_PX - (CONTENT_PADDING_X_PX * 2f)

    private data class CardPalette(
        val backgroundPrimary: Int,
        val surfacePrimary: Int,
        val posterFallbackBg: Int,
        val borderSubtle: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val textTertiary: Int,
        val accentPrimary: Int,
        val accentContainer: Int,
    )

    private val LightPalette = CardPalette(
        backgroundPrimary = Color.parseColor("#F8F7F3"),
        surfacePrimary = Color.parseColor("#FDFCF9"),
        posterFallbackBg = Color.parseColor("#F1EFEA"),
        borderSubtle = Color.parseColor("#E6E4DD"),
        textPrimary = Color.parseColor("#191919"),
        textSecondary = Color.parseColor("#66645E"),
        textTertiary = Color.parseColor("#94918A"),
        accentPrimary = Color.parseColor("#C85A32"),
        accentContainer = Color.parseColor("#F9EBE5"),
    )

    private val DarkPalette = CardPalette(
        backgroundPrimary = Color.parseColor("#141414"),
        surfacePrimary = Color.parseColor("#1C1C1B"),
        posterFallbackBg = Color.parseColor("#242422"),
        borderSubtle = Color.parseColor("#282826"),
        textPrimary = Color.parseColor("#EDEDEA"),
        textSecondary = Color.parseColor("#9E9C96"),
        textTertiary = Color.parseColor("#6E6C66"),
        accentPrimary = Color.parseColor("#E07048"),
        accentContainer = Color.parseColor("#332019"),
    )

    suspend fun renderCardBitmap(
        context: Context,
        card: TitleShareCardData,
        theme: ShareCardTheme,
    ): Bitmap {
        val loadedPoster = loadPosterBitmap(context, card.posterUrl)
        return withContext(Dispatchers.Default) {
            val output = Bitmap.createBitmap(CARD_WIDTH_PX, CARD_HEIGHT_PX, Bitmap.Config.ARGB_8888)
            var temporaryPosterCopy: Bitmap? = null
            try {
                val safePoster = loadedPoster?.let { raw ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                        raw.config == Bitmap.Config.HARDWARE
                    ) {
                        raw.copy(Bitmap.Config.ARGB_8888, false).also { temporaryPosterCopy = it }
                    } else {
                        raw
                    }
                }
                val canvas = Canvas(output)
                drawCardCanvas(
                    context = context,
                    canvas = canvas,
                    card = card,
                    theme = theme,
                    posterBitmap = safePoster
                )
                output
            } catch (t: Throwable) {
                if (!output.isRecycled) output.recycle()
                throw t
            } finally {
                temporaryPosterCopy?.let { copy ->
                    if (!copy.isRecycled) copy.recycle()
                }
            }
        }
    }

    private suspend fun loadPosterBitmap(context: Context, posterUrl: String?): Bitmap? {
        val url = posterUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .size(720, 1080)
                    .precision(Precision.INEXACT)
                    .allowHardware(false)
                    .bitmapConfig(Bitmap.Config.ARGB_8888)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .build()
                val result = context.imageLoader.execute(request) as? SuccessResult ?: return@runCatching null
                (result.drawable as? BitmapDrawable)?.bitmap
            }.getOrNull()
        }
    }

    @VisibleForTesting
    internal fun drawCardCanvas(
        context: Context,
        canvas: Canvas,
        card: TitleShareCardData,
        theme: ShareCardTheme,
        posterBitmap: Bitmap?,
    ) {
        val palette = if (theme == ShareCardTheme.DARK) DarkPalette else LightPalette
        val newsreaderBase = loadFontOrDefault(context, R.font.newsreader, Typeface.SERIF)
        val newsreaderSemiBold = Typeface.create(newsreaderBase, Typeface.BOLD)
        val interBase = loadFontOrDefault(context, R.font.inter, Typeface.SANS_SERIF)
        val interMedium = Typeface.create(interBase, Typeface.BOLD)
        val monoBase = loadFontOrDefault(context, R.font.jetbrainsmono, Typeface.MONOSPACE)
        val monoMedium = Typeface.create(monoBase, Typeface.BOLD)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = palette.borderSubtle
        }

        // 1. Full 1080 x 1350 editorial background + subtle inner sheet frame (no gradients/shadows)
        fillPaint.color = palette.backgroundPrimary
        canvas.drawRect(0f, 0f, CARD_WIDTH_PX.toFloat(), CARD_HEIGHT_PX.toFloat(), fillPaint)

        val frameRect = RectF(
            CARD_INSET_PX,
            CARD_INSET_PX,
            CARD_WIDTH_PX - CARD_INSET_PX,
            CARD_HEIGHT_PX - CARD_INSET_PX
        )
        fillPaint.color = palette.surfacePrimary
        canvas.drawRoundRect(frameRect, CARD_CORNER_RADIUS_PX, CARD_CORNER_RADIUS_PX, fillPaint)
        canvas.drawRoundRect(frameRect, CARD_CORNER_RADIUS_PX, CARD_CORNER_RADIUS_PX, strokePaint)

        // 2. Header: Laterbox brand mark + wordmark + media-type pill
        val headerTop = 76f
        val logoSize = 58f
        val logoRect = RectF(CONTENT_PADDING_X_PX, headerTop, CONTENT_PADDING_X_PX + logoSize, headerTop + logoSize)
        fillPaint.color = Color.parseColor("#1B1A18")
        canvas.drawRoundRect(logoRect, 14f, 14f, fillPaint)
        canvas.drawRoundRect(logoRect, 14f, 14f, strokePaint)
        ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.let { logoDrawable ->
            val pad = 4
            logoDrawable.setBounds(
                (logoRect.left + pad).roundToInt(),
                (logoRect.top + pad).roundToInt(),
                (logoRect.right - pad).roundToInt(),
                (logoRect.bottom - pad).roundToInt()
            )
            logoDrawable.draw(canvas)
        }

        val wordmarkPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = newsreaderSemiBold
            textSize = 40f
            letterSpacing = -0.025f
            color = palette.textPrimary
        }
        val wordmarkX = logoRect.right + 18f
        val wordmarkBaseline = headerTop + (logoSize / 2f) -
            ((wordmarkPaint.ascent() + wordmarkPaint.descent()) / 2f)
        canvas.drawText("Laterbox", wordmarkX, wordmarkBaseline, wordmarkPaint)

        val pillText = card.mediaTypeLabel.uppercase(Locale.US)
        val pillTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = monoMedium
            textSize = 19f
            letterSpacing = 0.08f
            color = palette.textSecondary
        }
        val pillTextWidth = pillTextPaint.measureText(pillText)
        val pillHorizontalPad = 22f
        val pillHeight = 40f
        val pillWidth = pillHorizontalPad + pillTextWidth + pillHorizontalPad
        val pillRight = CARD_WIDTH_PX - CONTENT_PADDING_X_PX
        val pillTop = headerTop + ((logoSize - pillHeight) / 2f)
        val pillRect = RectF(pillRight - pillWidth, pillTop, pillRight, pillTop + pillHeight)
        fillPaint.color = palette.accentContainer
        canvas.drawRoundRect(pillRect, 14f, 14f, fillPaint)
        canvas.drawRoundRect(pillRect, 14f, 14f, strokePaint)

        val pillTextBaseline = pillRect.centerY() -
            ((pillTextPaint.ascent() + pillTextPaint.descent()) / 2f)
        canvas.drawText(
            pillText,
            pillRect.left + pillHorizontalPad,
            pillTextBaseline,
            pillTextPaint
        )

        // 3. Hero poster frame (2:3 vertical proportions, prominent & unstretched)
        val posterWidth = 564f
        val posterHeight = 846f
        val posterLeft = (CARD_WIDTH_PX - posterWidth) / 2f
        val posterTop = 158f
        val posterRect = RectF(posterLeft, posterTop, posterLeft + posterWidth, posterTop + posterHeight)
        val posterRadius = 22f

        val clipPath = Path().apply {
            addRoundRect(posterRect, posterRadius, posterRadius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)
        fillPaint.color = palette.posterFallbackBg
        canvas.drawRect(posterRect, fillPaint)

        if (posterBitmap != null && posterBitmap.width > 0 && posterBitmap.height > 0) {
            val scale = max(
                posterRect.width() / posterBitmap.width.toFloat(),
                posterRect.height() / posterBitmap.height.toFloat()
            )
            val drawnW = posterBitmap.width * scale
            val drawnH = posterBitmap.height * scale
            val dx = posterRect.left + (posterRect.width() - drawnW) / 2f
            val dy = posterRect.top + (posterRect.height() - drawnH) / 2f
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate(dx, dy)
            }
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(posterBitmap, matrix, bitmapPaint)
        } else {
            drawPosterFallback(context, canvas, posterRect, card.title, palette, newsreaderSemiBold)
        }
        canvas.restore()
        canvas.drawRoundRect(posterRect, posterRadius, posterRadius, strokePaint)

        // 4. Metadata block below poster (centered editorial lockup)
        val metadataTop = posterRect.bottom + 26f
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = newsreaderSemiBold
            textSize = 50f
            letterSpacing = -0.02f
            color = palette.textPrimary
        }
        val titleLayout = StaticLayout.Builder
            .obtain(card.title, 0, card.title.length, titlePaint, CONTENT_WIDTH_PX.roundToInt())
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(2f, 1.05f)
            .build()

        canvas.save()
        canvas.translate(CONTENT_PADDING_X_PX, metadataTop)
        titleLayout.draw(canvas)
        canvas.restore()

        var cursorY = metadataTop + titleLayout.height.toFloat() + 14f

        // Metadata line: Release Year · Movie Duration (movies only) · ★ Rating (with source when known)
        val detailParts = buildList {
            card.releaseYear?.let { add(it.toString()) }
            card.durationFormatted?.let { add(it) }
            card.ratingWithSource?.let { add("★ $it") }
        }
        if (detailParts.isNotEmpty()) {
            val metaText = detailParts.joinToString("  ·  ")
            val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = interMedium
                textSize = 29f
                color = palette.textSecondary
            }
            val truncatedMeta = TextUtils.ellipsize(
                metaText,
                metaPaint,
                CONTENT_WIDTH_PX,
                TextUtils.TruncateAt.END
            ).toString()
            val measuredW = metaPaint.measureText(truncatedMeta)
            val startX = (CARD_WIDTH_PX - measuredW) / 2f
            val baseline = cursorY - metaPaint.ascent()

            val starIndex = truncatedMeta.indexOf('★')
            if (starIndex >= 0) {
                val beforeStar = truncatedMeta.substring(0, starIndex)
                val starChar = "★"
                val afterStar = truncatedMeta.substring(starIndex + 1)
                var x = startX
                if (beforeStar.isNotEmpty()) {
                    canvas.drawText(beforeStar, x, baseline, metaPaint)
                    x += metaPaint.measureText(beforeStar)
                }
                val accentTextPaint = TextPaint(metaPaint).apply { color = palette.accentPrimary }
                canvas.drawText(starChar, x, baseline, accentTextPaint)
                x += accentTextPaint.measureText(starChar)
                if (afterStar.isNotEmpty()) {
                    canvas.drawText(afterStar, x, baseline, metaPaint)
                }
            } else {
                canvas.drawText(truncatedMeta, startX, baseline, metaPaint)
            }
            cursorY += metaPaint.fontSpacing + 8f
        }

        if (card.genres.isNotEmpty()) {
            val genreText = card.genres.joinToString("  ·  ")
            val genrePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = interBase
                textSize = 26f
                color = palette.textTertiary
            }
            val truncatedGenres = TextUtils.ellipsize(
                genreText,
                genrePaint,
                CONTENT_WIDTH_PX,
                TextUtils.TruncateAt.END
            ).toString()
            val genreW = genrePaint.measureText(truncatedGenres)
            val genreBaseline = cursorY - genrePaint.ascent()
            canvas.drawText(truncatedGenres, (CARD_WIDTH_PX - genreW) / 2f, genreBaseline, genrePaint)
        }

        // 5. Compact branded footer: Laterbox logo + divider + laterbox.xyz
        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = monoMedium
            textSize = 22f
            letterSpacing = 0.06f
            color = palette.textSecondary
        }
        val footerDomain = "laterbox.xyz"
        val footerDomainWidth = footerPaint.measureText(footerDomain)
        val footerLogoSize = 32f
        val footerGap = 14f
        val footerDividerW = 1.5f
        val footerDividerH = 22f
        val totalFooterW = footerLogoSize + footerGap + footerDividerW + footerGap + footerDomainWidth
        val footerStartX = (CARD_WIDTH_PX - totalFooterW) / 2f
        val footerCenterY = 1246f

        val footerLogoRect = RectF(
            footerStartX,
            footerCenterY - (footerLogoSize / 2f),
            footerStartX + footerLogoSize,
            footerCenterY + (footerLogoSize / 2f)
        )
        fillPaint.color = Color.parseColor("#1B1A18")
        canvas.drawRoundRect(footerLogoRect, 8f, 8f, fillPaint)
        ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.let { logoDrawable ->
            val pad = 3
            logoDrawable.setBounds(
                (footerLogoRect.left + pad).roundToInt(),
                (footerLogoRect.top + pad).roundToInt(),
                (footerLogoRect.right - pad).roundToInt(),
                (footerLogoRect.bottom - pad).roundToInt()
            )
            logoDrawable.draw(canvas)
        }

        val vDivX = footerLogoRect.right + footerGap
        val vDivPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.borderSubtle
            strokeWidth = footerDividerW
        }
        canvas.drawLine(
            vDivX,
            footerCenterY - (footerDividerH / 2f),
            vDivX,
            footerCenterY + (footerDividerH / 2f),
            vDivPaint
        )

        val footerBaseline = footerCenterY - ((footerPaint.ascent() + footerPaint.descent()) / 2f)
        canvas.drawText(footerDomain, vDivX + footerDividerW + footerGap, footerBaseline, footerPaint)
    }

    private fun drawPosterFallback(
        context: Context,
        canvas: Canvas,
        posterRect: RectF,
        title: String,
        palette: CardPalette,
        displayTypeface: Typeface,
    ) {
        val badgeSize = 112f
        val badgeRect = RectF(
            posterRect.centerX() - (badgeSize / 2f),
            posterRect.centerY() - 90f,
            posterRect.centerX() + (badgeSize / 2f),
            posterRect.centerY() - 90f + badgeSize
        )
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1B1A18")
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(badgeRect, 26f, 26f, badgePaint)
        ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.let { emblem ->
            val pad = 8
            emblem.setBounds(
                (badgeRect.left + pad).roundToInt(),
                (badgeRect.top + pad).roundToInt(),
                (badgeRect.right - pad).roundToInt(),
                (badgeRect.bottom - pad).roundToInt()
            )
            emblem.draw(canvas)
        }
        val initialPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = displayTypeface
            textSize = 28f
            color = palette.textSecondary
        }
        val fallbackCaption = TextUtils.ellipsize(
            title,
            initialPaint,
            posterRect.width() - 64f,
            TextUtils.TruncateAt.END
        ).toString()
        val textW = initialPaint.measureText(fallbackCaption)
        canvas.drawText(
            fallbackCaption,
            posterRect.centerX() - (textW / 2f),
            badgeRect.bottom + 54f,
            initialPaint
        )
    }

    private fun loadFontOrDefault(context: Context, fontRes: Int, fallback: Typeface): Typeface =
        runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull() ?: fallback
}
