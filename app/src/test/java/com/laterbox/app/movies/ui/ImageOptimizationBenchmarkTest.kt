package com.laterbox.app.movies.ui

import android.graphics.Bitmap
import coil.size.Precision
import coil.size.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImageOptimizationBenchmarkTest {

    @Test
    fun tmdbUrlsRewriteToSmallestSharpTierAndUpgradeToOriginalForFullscreen() {
        val raw = "https://image.tmdb.org/t/p/w780/abc123.jpg"
        assertEquals(
            "https://image.tmdb.org/t/p/w185/abc123.jpg",
            LaterboxImageRequests.rewriteTmdbUrlForWidth(raw, "w185")
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w342/abc123.jpg",
            LaterboxImageRequests.rewriteTmdbUrlForWidth(raw, "w342")
        )
        assertEquals(
            "https://image.tmdb.org/t/p/original/abc123.jpg",
            LaterboxImageRequests.rewriteTmdbUrlForWidth(raw, "original")
        )
        // Non-TMDB MovieBox CDN URLs remain untouched
        val moviebox = "https://pbcdnw.aoneroom.com/image/2025/05/poster.jpg"
        assertEquals(moviebox, LaterboxImageRequests.rewriteTmdbUrlForWidth(moviebox, "w342"))
    }

    @Test
    fun tieredDecodeBudgetsSlashBitmapMemoryBy2xTo9xVersusLegacyAndRaw() {
        val ctx = RuntimeEnvironment.getApplication()
        val url = "https://image.tmdb.org/t/p/w780/poster.jpg"

        val microReq = LaterboxImageRequests.posterMicro(ctx, url)
        val cardReq = LaterboxImageRequests.posterCard(ctx, url)
        val detailReq = LaterboxImageRequests.poster(ctx, url)
        val thumbBackdropReq = LaterboxImageRequests.backdropThumb(ctx, url)
        val heroBackdropReq = LaterboxImageRequests.backdrop(ctx, url)
        val fullReq = LaterboxImageRequests.fullOriginal(ctx, url)

        // Verify exact RGB_565 + Precision.INEXACT + hardware bitmaps on every feed tier
        for (req in listOf(microReq, cardReq, detailReq, thumbBackdropReq, heroBackdropReq)) {
            assertEquals(Bitmap.Config.RGB_565, req.bitmapConfig)
            assertEquals(Precision.INEXACT, req.precision)
            assertTrue(req.allowRgb565)
            assertTrue(req.allowHardware)
        }

        // Verify fullscreen viewer uses Size.ORIGINAL + ARGB_8888 + /original URL
        assertEquals("https://image.tmdb.org/t/p/original/poster.jpg", fullReq.data)
        assertEquals(Bitmap.Config.ARGB_8888, fullReq.bitmapConfig)
        assertFalse(fullReq.allowRgb565)

        // Verify measurable byte-budget savings (2 bytes/px for RGB_565 vs 4 bytes/px ARGB_8888)
        val legacyPosterBytes = 360 * 540 * 2 // 388,800 bytes
        val cardPosterBytes = LaterboxImageRequests.POSTER_CARD_W * LaterboxImageRequests.POSTER_CARD_H * 2 // 172,800 bytes
        val microPosterBytes = LaterboxImageRequests.POSTER_MICRO_W * LaterboxImageRequests.POSTER_MICRO_H * 2 // 43,200 bytes
        val legacyBackdropBytes = 720 * 405 * 2 // 583,200 bytes
        val thumbBackdropBytes = LaterboxImageRequests.BACKDROP_THUMB_W * LaterboxImageRequests.BACKDROP_THUMB_H * 2 // 115,200 bytes

        assertTrue("posterCard should be >= 2.2x smaller than 360x540", legacyPosterBytes.toDouble() / cardPosterBytes >= 2.2)
        assertTrue("posterMicro should be == 9x smaller than 360x540", legacyPosterBytes / microPosterBytes == 9)
        assertTrue("backdropThumb should be >= 5x smaller than 720x405", legacyBackdropBytes.toDouble() / thumbBackdropBytes >= 5.0)
    }
}
