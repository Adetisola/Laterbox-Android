package com.laterbox.app.movies.ui

import android.content.Context
import android.graphics.Bitmap
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size

/**
 * Tiered, size-matched Coil [ImageRequest] builders for Watch, Home, Catalogue,
 * Detail, Profile, and Downloads.
 *
 * Every feed/card tier decodes at the smallest sharp pixel budget needed for its
 * container using [Bitmap.Config.RGB_565] (2 bytes/px) + hardware bitmaps +
 * [Precision.INEXACT] (enabling power-of-two `inSampleSize` subsampling without
 * allocating intermediate full-size bitmaps). Only [fullOriginal] decodes at
 * [Size.ORIGINAL] + [Bitmap.Config.ARGB_8888] for the fullscreen poster viewer.
 */
object LaterboxImageRequests {

    const val POSTER_MICRO_W = 120
    const val POSTER_MICRO_H = 180

    const val POSTER_CARD_W = 240
    const val POSTER_CARD_H = 360

    const val POSTER_DETAIL_W = 360
    const val POSTER_DETAIL_H = 540

    const val BACKDROP_THUMB_W = 320
    const val BACKDROP_THUMB_H = 180

    const val BACKDROP_HERO_W = 720
    const val BACKDROP_HERO_H = 405

    const val AVATAR_SIZE_PX = 160

    private val TMDB_SIZE_REGEX = Regex("(https?://image\\.tmdb\\.org/t/p/)(w\\d+|original)(/.*)", RegexOption.IGNORE_CASE)

    /**
     * Rewrites TMDB CDN URLs to the smallest sharp width tier (e.g. `w185`, `w342`, `w500`, `w780`,
     * or `original` for fullscreen inspection). Non-TMDB URLs are returned unchanged.
     */
    fun rewriteTmdbUrlForWidth(url: String?, tmdbTier: String): String? {
        if (url.isNullOrBlank()) return url
        val match = TMDB_SIZE_REGEX.matchEntire(url.trim()) ?: return url
        return "${match.groupValues[1]}$tmdbTier${match.groupValues[3]}"
    }

    /**
     * Micro poster tier (`120x180`, ~43 KB RGB_565 — 9x smaller than 360x540).
     * Ideal for search suggestions (34dp), downloaded series headers (36dp),
     * compact profile cards (52dp), and Surprise Me thumbnails (72dp).
     */
    fun posterMicro(context: Context, url: String?, crossfade: Boolean = false): ImageRequest {
        val sizedUrl = rewriteTmdbUrlForWidth(url, "w185")
        return ImageRequest.Builder(context)
            .data(sizedUrl)
            .size(POSTER_MICRO_W, POSTER_MICRO_H)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowRgb565(true)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(crossfade)
            .build()
    }

    /**
     * Standard feed/grid poster card tier (`240x360`, ~172 KB RGB_565 — 2.25x smaller than 360x540).
     * Ideal for Watch rails, Catalogue grids, Home Watch Picks, Watchlist, Liked Titles,
     * and More Like This (~112-136dp wide cards).
     */
    fun posterCard(context: Context, url: String?, crossfade: Boolean = false): ImageRequest {
        val sizedUrl = rewriteTmdbUrlForWidth(url, "w342")
        return ImageRequest.Builder(context)
            .data(sizedUrl)
            .size(POSTER_CARD_W, POSTER_CARD_H)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowRgb565(true)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(crossfade)
            .build()
    }

    /**
     * Detail-page primary poster tier (`360x540`, ~388 KB RGB_565).
     * Kept as [poster] for backward compatibility with existing callers.
     */
    fun poster(context: Context, url: String?, crossfade: Boolean = false): ImageRequest {
        val sizedUrl = rewriteTmdbUrlForWidth(url, "w500")
        return ImageRequest.Builder(context)
            .data(sizedUrl)
            .size(POSTER_DETAIL_W, POSTER_DETAIL_H)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowRgb565(true)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(crossfade)
            .build()
    }

    /**
     * Compact 16:9 thumbnail tier (`320x180`, ~115 KB RGB_565 — 5x smaller than 720x405).
     * Ideal for episode stills (112dp), collection previews, viewing history, and profile cards.
     */
    fun backdropThumb(context: Context, url: String?, crossfade: Boolean = false): ImageRequest {
        val sizedUrl = rewriteTmdbUrlForWidth(url, "w300")
        return ImageRequest.Builder(context)
            .data(sizedUrl)
            .size(BACKDROP_THUMB_W, BACKDROP_THUMB_H)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowRgb565(true)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(crossfade)
            .build()
    }

    /**
     * Hero / large backdrop tier (`720x405`, ~583 KB RGB_565).
     * Ideal for Watch Hero Carousel, Continue Watching cards, and Detail hero backdrop.
     */
    fun backdrop(context: Context, url: String?, crossfade: Boolean = false): ImageRequest {
        val sizedUrl = rewriteTmdbUrlForWidth(url, "w780")
        return ImageRequest.Builder(context)
            .data(sizedUrl)
            .size(BACKDROP_HERO_W, BACKDROP_HERO_H)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowRgb565(true)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(crossfade)
            .build()
    }

    fun avatar(context: Context, url: String?): ImageRequest {
        val sizedUrl = rewriteTmdbUrlForWidth(url, "w185")
        return ImageRequest.Builder(context)
            .data(sizedUrl)
            .size(AVATAR_SIZE_PX, AVATAR_SIZE_PX)
            .precision(Precision.INEXACT)
            .allowRgb565(true)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    /**
     * Bounded thumbnail request for arbitrary models (local [java.io.File], URI, or URL)
     * in Downloads / Library cards so local high-res images never decode at multi-MB full resolution
     * while preserving alpha transparency on PNGs via [allowRgb565].
     */
    fun localThumbnail(
        context: Context,
        data: Any?,
        widthPx: Int = POSTER_CARD_W,
        heightPx: Int = POSTER_CARD_H
    ): ImageRequest {
        val resolvedData = if (data is String) rewriteTmdbUrlForWidth(data, "w342") else data
        return ImageRequest.Builder(context)
            .data(resolvedData)
            .size(widthPx, heightPx)
            .precision(Precision.INEXACT)
            .allowRgb565(true)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
    }

    /**
     * Full raw original-resolution request (`Size.ORIGINAL`, `ARGB_8888`, TMDB `/original`,
     * TVMaze `original_untouched`). Reserved strictly for explicit fullscreen poster inspection.
     */
    fun fullOriginal(context: Context, url: String?): ImageRequest {
        val tmdbUpgraded = rewriteTmdbUrlForWidth(url, "original")
        val originalUrl = tmdbUpgraded?.replace("/medium_portrait/", "/original_untouched/", ignoreCase = true)
        return ImageRequest.Builder(context)
            .data(originalUrl)
            .size(Size.ORIGINAL)
            .bitmapConfig(Bitmap.Config.ARGB_8888)
            .allowRgb565(false)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(true)
            .build()
    }
}
