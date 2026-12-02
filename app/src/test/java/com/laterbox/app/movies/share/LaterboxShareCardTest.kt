package com.laterbox.app.movies.share

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.media.share.LaterboxShareCardRenderer
import com.laterbox.app.media.share.LaterboxShareHelper
import com.laterbox.app.media.share.LaterboxTitleShareBottomSheet
import com.laterbox.app.media.share.ShareCardTheme
import com.laterbox.app.media.share.TitleShareCardData
import com.laterbox.app.media.share.TitleShareCardMetadataMapper
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31])
class LaterboxShareCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `metadata mapper shows duration for movies and anime movies, hides runtime for series, and never infers rating source`() {
        val movie = MovieTitleSummary(
            id = "m1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Past Lives",
            releaseYear = 2023,
            rating = 7.94,
            durationMinutes = 106,
            genres = listOf("Drama", "Romance", "drama", "Indie", "Festival"),
            posterUrl = "https://cdn.example.com/past-lives.jpg",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            imdbId = "tt13238346"
        )
        val movieCard = TitleShareCardMetadataMapper.fromSummary(movie)
        assertEquals("Movie", movieCard.mediaTypeLabel)
        assertEquals(2023, movieCard.releaseYear)
        assertEquals("1h 46m", movieCard.durationFormatted)
        assertEquals("7.9", movieCard.ratingFormatted)
        assertNull("imdbId must NOT infer IMDb rating provenance", movieCard.ratingSourceLabel)
        assertEquals("7.9", movieCard.ratingWithSource)
        assertEquals(listOf("Drama", "Romance", "Indie"), movieCard.genres)
        assertFalse(movieCard.isEpisodic)

        val explicitSourceCard = TitleShareCardMetadataMapper.fromSummary(movie, explicitRatingSource = "IMDb")
        assertEquals("IMDb", explicitSourceCard.ratingSourceLabel)
        assertEquals("7.9 IMDb", explicitSourceCard.ratingWithSource)

        val tmdbTitle = MovieTitleSummary(
            id = "tm1",
            providerId = "tmdb",
            kind = MediaKind.MOVIE,
            title = "Dune",
            releaseYear = 2021,
            rating = 8.0,
            durationMinutes = 155,
            sourceBadge = DataSourceBadge.LIVE_TMDB,
            imdbId = "tt1160419"
        )
        val tmdbCard = TitleShareCardMetadataMapper.fromSummary(tmdbTitle)
        assertNull("TMDB provider badge must NOT infer TMDB rating provenance", tmdbCard.ratingSourceLabel)
        assertEquals("8.0", tmdbCard.ratingWithSource)

        val series = MovieTitleSummary(
            id = "tv1",
            providerId = "tvmaze",
            kind = MediaKind.TV_SERIES,
            title = "Severance",
            releaseYear = null,
            releaseDate = "2022-02-18",
            rating = 8.7,
            durationMinutes = 55, // Series must NEVER display movie runtime
            genres = listOf("Drama", "Sci-Fi"),
            tvmazeId = "44458",
            sourceBadge = DataSourceBadge.LIVE_TVMAZE
        )
        val seriesCard = TitleShareCardMetadataMapper.fromSummary(series)
        assertEquals("TV Series", seriesCard.mediaTypeLabel)
        assertEquals(2022, seriesCard.releaseYear)
        assertNull(seriesCard.durationFormatted)
        assertNull("TVMaze ID/badge must NOT infer TVMaze rating provenance", seriesCard.ratingSourceLabel)
        assertEquals("8.7", seriesCard.ratingWithSource)
        assertTrue(seriesCard.isEpisodic)

        val animeMovie = MovieTitleSummary(
            id = "an1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Spirited Away",
            releaseYear = 2001,
            rating = 0.0,
            durationMinutes = 125,
            genres = listOf("Anime", "Fantasy"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val animeMovieCard = TitleShareCardMetadataMapper.fromSummary(animeMovie)
        assertEquals("Anime Movie", animeMovieCard.mediaTypeLabel)
        assertEquals("2h 5m", animeMovieCard.durationFormatted)
        assertNull(animeMovieCard.ratingFormatted)
        assertNull(animeMovieCard.ratingWithSource)

        val unratedWithExplicitSource = TitleShareCardMetadataMapper.fromSummary(animeMovie, explicitRatingSource = "IMDb")
        assertNull("Missing rating must omit source label as well", unratedWithExplicitSource.ratingSourceLabel)
        assertNull(unratedWithExplicitSource.ratingWithSource)

        val animeSeries = MovieTitleSummary(
            id = "an2",
            providerId = "moviebox",
            kind = MediaKind.TV_SERIES,
            title = "Frieren",
            releaseYear = 2023,
            rating = Double.NaN,
            durationMinutes = 24,
            genres = listOf("Anime", "Adventure"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val animeSeriesCard = TitleShareCardMetadataMapper.fromSummary(animeSeries)
        assertEquals("Anime Series", animeSeriesCard.mediaTypeLabel)
        assertNull(animeSeriesCard.durationFormatted)
        assertNull(animeSeriesCard.ratingFormatted)
    }

    @Test
    fun `renderer exports exact 1080x1350 bitmaps in light and dark themes and tolerates missing posters`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val noPosterCard = TitleShareCardMetadataMapper.fromSummary(
            MovieTitleSummary(
                id = "m99",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Untitled Feature Film With A Deliberately Long Title",
                releaseYear = 2025,
                rating = null,
                durationMinutes = 118,
                genres = listOf("Thriller", "Mystery"),
                posterUrl = null,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            )
        )

        val lightBitmap = LaterboxShareCardRenderer.renderCardBitmap(context, noPosterCard, ShareCardTheme.LIGHT)
        val darkBitmap = LaterboxShareCardRenderer.renderCardBitmap(context, noPosterCard, ShareCardTheme.DARK)
        try {
            assertEquals(1080, lightBitmap.width)
            assertEquals(1350, lightBitmap.height)
            assertEquals(1080, darkBitmap.width)
            assertEquals(1350, darkBitmap.height)
            assertEquals(4f / 5f, lightBitmap.width.toFloat() / lightBitmap.height.toFloat(), 0.0001f)
            assertNotEquals(lightBitmap.getPixel(10, 10), darkBitmap.getPixel(10, 10))
            assertEquals(Color.parseColor("#F8F7F3"), lightBitmap.getPixel(10, 10))
            assertEquals(Color.parseColor("#141414"), darkBitmap.getPixel(10, 10))
        } finally {
            if (!lightBitmap.isRecycled) lightBitmap.recycle()
            if (!darkBitmap.isRecycled) darkBitmap.recycle()
        }
    }

    @Test
    fun `repeated bitmap renders with non-square poster complete cleanly without recycling caller bitmap`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val posterBitmap = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#C85A32"))
        }
        val card = TitleShareCardData(
            title = "Arrival",
            kind = MediaKind.MOVIE,
            mediaTypeLabel = "Movie",
            releaseYear = 2016,
            genres = listOf("Sci-Fi", "Drama"),
            ratingFormatted = "7.9",
            ratingSourceLabel = "IMDb",
            durationFormatted = "1h 56m",
            posterUrl = null,
            shareUrl = "https://laterbox-website.vercel.app/movie/arrival"
        )
        try {
            repeat(5) { idx ->
                val out = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
                val theme = if (idx % 2 == 0) ShareCardTheme.LIGHT else ShareCardTheme.DARK
                try {
                    LaterboxShareCardRenderer.drawCardCanvas(
                        context = context,
                        canvas = android.graphics.Canvas(out),
                        card = card,
                        theme = theme,
                        posterBitmap = posterBitmap
                    )
                    assertEquals(1080, out.width)
                    assertEquals(1350, out.height)
                    // Center poster pixel reflects cropped source color
                    assertEquals(Color.parseColor("#C85A32"), out.getPixel(540, 560))
                } finally {
                    out.recycle()
                }
            }
            assertFalse("Caller-provided poster bitmap must never be recycled", posterBitmap.isRecycled)
        } finally {
            if (!posterBitmap.isRecycled) posterBitmap.recycle()
        }
    }

    @Test
    @Config(sdk = [31])
    fun `android 12 export writes 1080x1350 PNG to MediaStore Pictures Laterbox and attaches content URI and caption`() = runTest {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val baos = ByteArrayOutputStream()
        val mediaUri = Uri.parse("content://media/external_primary/images/media/42")
        val resolver = activity.contentResolver
        shadowOf(resolver).registerOutputStream(mediaUri, baos)
        val shadowResolver = shadowOf(resolver)
        // Register fake MediaStore provider by inserting via ContentProvider or intercepting via FileProvider:
        val item = MovieTitleSummary(
            id = "m42",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Past Lives",
            releaseYear = 2023,
            rating = 7.9,
            durationMinutes = 106,
            genres = listOf("Drama", "Romance"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            imdbId = "tt13238346"
        )

        // Robolectric's default ContentResolver has no built-in MediaStore provider unless registered;
        // verify FileProvider/MediaStore insertion via a lightweight Robolectric ContentProvider backing MediaStore.
        val capturedValues = mutableListOf<ContentValues>()
        val fakeProvider = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ) = null

            override fun getType(uri: Uri) = "image/png"
            override fun insert(uri: Uri, values: ContentValues?): Uri {
                values?.let { capturedValues.add(ContentValues(it)) }
                return mediaUri
            }

            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 1
            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?
            ): Int {
                values?.let { capturedValues.add(ContentValues(it)) }
                return 1
            }
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
            MediaStore.AUTHORITY,
            fakeProvider
        )

        val outcome = LaterboxShareHelper.exportAndShareTitleCard(
            context = activity,
            item = item,
            theme = ShareCardTheme.DARK,
            nowMs = 1700000000000L
        )
        assertTrue(outcome is LaterboxShareHelper.CardExportOutcome.Shared)
        val shared = outcome as LaterboxShareHelper.CardExportOutcome.Shared
        assertTrue(shared.savedToPublicGallery)
        assertEquals("content", shared.uri.scheme)
        assertEquals(mediaUri, shared.uri)

        assertTrue(capturedValues.any { it.getAsString(MediaStore.MediaColumns.RELATIVE_PATH) == "Pictures/Laterbox" })
        assertTrue(capturedValues.any { it.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 0 })

        val pngBytes = baos.toByteArray()
        assertTrue(pngBytes.size > 1000)
        val decoded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
        assertNotNull(decoded)
        try {
            assertEquals(1080, decoded!!.width)
            assertEquals(1350, decoded.height)
        } finally {
            decoded?.recycle()
        }

        val launchedIntent = shadowOf(activity).nextStartedActivity
        assertNotNull(launchedIntent)
        assertEquals(Intent.ACTION_CHOOSER, launchedIntent.action)
        @Suppress("DEPRECATION")
        val targetIntent = launchedIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(targetIntent)
        assertEquals(Intent.ACTION_SEND, targetIntent!!.action)
        assertEquals("image/png", targetIntent.type)
        assertEquals(
            "Watch \"Past Lives\" on Laterbox\nhttps://laterbox-website.vercel.app/movie/m42",
            targetIntent.getStringExtra(Intent.EXTRA_TEXT)
        )
        @Suppress("DEPRECATION")
        assertEquals(mediaUri, targetIntent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertNotNull(targetIntent.clipData)
        assertEquals(mediaUri, targetIntent.clipData!!.getItemAt(0).uri)
        assertTrue((targetIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertNotNull(shadowResolver)
    }

    @Test
    @Config(sdk = [27])
    fun `android 8-9 without legacy storage permission saves PNG via FileProvider content URI without file scheme`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.DKGRAY)
        }
        try {
            val saved = LaterboxShareHelper.saveBitmapToShareUri(
                context = context,
                bitmap = bitmap,
                filename = "Laterbox_Test_dark_1.png"
            )
            assertFalse(saved.savedToPublicGallery)
            assertEquals("content", saved.uri.scheme)
            val cacheFile = File(context.cacheDir, "share_cards/Laterbox_Test_dark_1.png")
            assertTrue(cacheFile.exists())
            assertTrue(cacheFile.length() > 0L)
            val decoded = BitmapFactory.decodeFile(cacheFile.absolutePath)
            assertNotNull(decoded)
            assertEquals(1080, decoded!!.width)
            assertEquals(1350, decoded.height)
            decoded.recycle()
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    @Config(sdk = [31], qualifiers = "w412dp-h840dp")
    fun `bottom sheet renders 4 to 5 preview, switches Light Dark themes, preserves normal share, and omits missing metadata`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var dismissedCount = 0
        val tvSeriesNoRating = MovieTitleSummary(
            id = "s55",
            providerId = "tvmaze",
            kind = MediaKind.TV_SERIES,
            title = "Shogun",
            releaseYear = 2024,
            rating = null,
            durationMinutes = 60, // hidden because TV series
            genres = listOf("Drama", "History"),
            posterUrl = null,
            sourceBadge = DataSourceBadge.LIVE_TVMAZE
        )

        composeRule.setContent {
            LaterboxTheme(darkTheme = false) {
                LaterboxTitleShareBottomSheet(
                    item = tvSeriesNoRating,
                    onDismiss = { dismissedCount++ }
                )
            }
        }

        composeRule.onNodeWithTag("title_share_bottom_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("title_share_card_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("title_share_preview_title").assertIsDisplayed()
        composeRule.onNodeWithTag("title_share_preview_meta").assertIsDisplayed()
        composeRule.onNodeWithText("2024").assertIsDisplayed()
        composeRule.onNodeWithText("DISCOVERED ON LATERBOX").assertIsDisplayed()
        // TV series must not render movie duration; missing rating must not render star
        assertTrue(
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("1h", substring = true)
            ).fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("★", substring = true)
            ).fetchSemanticsNodes().isEmpty()
        )

        // Toggle Dark and back to Light cleanly
        composeRule.onNodeWithTag("share_theme_dark").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("share_theme_light").assertIsDisplayed().performClick()

        // Normal "Share title" button still launches existing text/plain share sheet
        composeRule.onNodeWithTag("share_action_link").assertIsDisplayed().performClick()
        val launched = shadowOf(activity).nextStartedActivity
        // Since composeRule uses ApplicationProvider context unless LocalContext is Activity, check started intent on ApplicationProvider too
        val appLaunched = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
            ?: launched
        assertNotNull(appLaunched)
        assertEquals(Intent.ACTION_CHOOSER, appLaunched!!.action)
        @Suppress("DEPRECATION")
        val innerIntent = appLaunched.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(innerIntent)
        assertEquals("text/plain", innerIntent!!.type)
        assertEquals(
            "Watch \"Shogun\" on Laterbox\nhttps://laterbox-website.vercel.app/series/tvmaze/s55",
            innerIntent.getStringExtra(Intent.EXTRA_TEXT)
        )
        assertEquals(1, dismissedCount)
    }

    @Test
    @Config(sdk = [31])
    fun `saved image is preserved when no share target activity handles chooser intent`() = runTest {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val noShareAppContext = object : android.content.ContextWrapper(baseContext) {
            override fun startActivity(intent: Intent?) {
                throw android.content.ActivityNotFoundException("No share app")
            }
        }
        val mediaUri = Uri.parse("content://media/external_primary/images/media/77")
        val baos = ByteArrayOutputStream()
        shadowOf(baseContext.contentResolver).registerOutputStream(mediaUri, baos)
        var deleteCount = 0
        var finalPendingValue: Int? = null
        val fakeProvider = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ) = null

            override fun getType(uri: Uri) = "image/png"
            override fun insert(uri: Uri, values: ContentValues?) = mediaUri
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
                deleteCount++
                return 1
            }

            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?
            ): Int {
                finalPendingValue = values?.getAsInteger(MediaStore.MediaColumns.IS_PENDING)
                return 1
            }
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
            MediaStore.AUTHORITY,
            fakeProvider
        )

        val item = MovieTitleSummary(
            id = "m77",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Holdovers",
            releaseYear = 2023,
            rating = 7.9,
            durationMinutes = 133,
            genres = listOf("Comedy", "Drama"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val outcome = LaterboxShareHelper.exportAndShareTitleCard(
            context = noShareAppContext,
            item = item,
            theme = ShareCardTheme.LIGHT,
            nowMs = 1700000001234L
        )
        assertTrue(
            "Expected SavedButShareFailed, got $outcome",
            outcome is LaterboxShareHelper.CardExportOutcome.SavedButShareFailed
        )
        val saved = outcome as LaterboxShareHelper.CardExportOutcome.SavedButShareFailed
        assertEquals(mediaUri, saved.uri)
        assertTrue(saved.savedToPublicGallery)
        assertEquals("Card saved to Pictures/Laterbox, but no app was found to share it.", saved.errorMessage)
        assertEquals("Saved image must never be deleted when sharing fails", 0, deleteCount)
        assertEquals(0, finalPendingValue)
        assertTrue("Exported PNG bytes must be written", baos.toByteArray().size > 1000)
    }

    @Test
    @Config(sdk = [31], qualifiers = "w412dp-h840dp")
    fun `clicking share on watchlist card menu opens custom share bottom sheet`() {
        val movie = MovieTitleSummary(
            id = "wl10",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Moonlight",
            releaseYear = 2016,
            rating = 7.4,
            durationMinutes = 111,
            genres = listOf("Drama"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            imdbId = "tt4975722"
        )
        composeRule.setContent {
            LaterboxTheme(darkTheme = false) {
                com.laterbox.app.movies.ui.MoviesWatchlistScreen(
                    watchlist = listOf(movie),
                    onBackClick = {},
                    onExploreClick = {},
                    onOpenDetail = { _, _ -> },
                    onToggleWatchlist = {}
                )
            }
        }

        composeRule.onNodeWithTag("watchlist_card_menu_wl10").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("poster_share_wl10").assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("title_share_bottom_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("title_share_card_preview").assertIsDisplayed()
        composeRule.onNodeWithText("2016  ·  1h 51m  ·  ★ 7.4").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("IMDb", substring = true)
            ).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    @Config(sdk = [31], qualifiers = "w412dp-h840dp")
    fun `clicking Export card renders 1080x1350 PNG, writes MediaStore, shares image with caption, and closes sheet`() {
        val appContext = ApplicationProvider.getApplicationContext<android.app.Application>()
        val mediaUri = Uri.parse("content://media/external_primary/images/media/901")
        val baos = ByteArrayOutputStream()
        shadowOf(appContext.contentResolver).registerOutputStream(mediaUri, baos)
        val fakeProvider = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ) = null

            override fun getType(uri: Uri) = "image/png"
            override fun insert(uri: Uri, values: ContentValues?) = mediaUri
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 1
            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?
            ) = 1
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
            MediaStore.AUTHORITY,
            fakeProvider
        )

        var dismissedCount = 0
        val movie = MovieTitleSummary(
            id = "m901",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Parasite",
            releaseYear = 2019,
            rating = 8.5,
            durationMinutes = 132,
            genres = listOf("Thriller", "Drama"),
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            imdbId = "tt6751668"
        )
        composeRule.setContent {
            LaterboxTheme(darkTheme = false) {
                LaterboxTitleShareBottomSheet(
                    item = movie,
                    onDismiss = { dismissedCount++ }
                )
            }
        }

        composeRule.onNodeWithTag("share_theme_dark").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("share_action_export_card").assertIsDisplayed().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            dismissedCount == 1
        }

        val launched = shadowOf(appContext).nextStartedActivity
        assertNotNull(launched)
        assertEquals(Intent.ACTION_CHOOSER, launched!!.action)
        @Suppress("DEPRECATION")
        val sendIntent = launched.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(sendIntent)
        assertEquals("image/png", sendIntent!!.type)
        assertEquals(
            "Watch \"Parasite\" on Laterbox\nhttps://laterbox-website.vercel.app/movie/m901",
            sendIntent.getStringExtra(Intent.EXTRA_TEXT)
        )
        @Suppress("DEPRECATION")
        assertEquals(mediaUri, sendIntent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))

        val decoded = BitmapFactory.decodeByteArray(baos.toByteArray(), 0, baos.size())
        assertNotNull(decoded)
        assertEquals(1080, decoded!!.width)
        assertEquals(1350, decoded.height)
        decoded.recycle()
    }
}
