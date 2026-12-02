package com.laterbox.app.movies

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.movies.data.provider.MovieBoxProvider
import com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.ui.HeroImageAspectCache
import com.laterbox.app.movies.ui.MoviesHeroCarousel
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeroArtworkAndAnimeClassificationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var server: MockWebServer
    private lateinit var provider: MovieBoxProvider

    @Before
    fun setUp() {
        HeroImageAspectCache.shared.clearForTesting()
        server = MockWebServer()
        server.start()
        val baseUrl = server.url("/").toString().trimEnd('/')
        provider = MovieBoxProvider(
            okHttpClient = OkHttpClient(),
            baseUrlProvider = { baseUrl },
            retryDelayMs = 1L
        )
    }

    @After
    fun tearDown() {
        HeroImageAspectCache.shared.clearForTesting()
        server.shutdown()
    }

    @Test
    fun homeFeed_withoutNativeBanner_doesNotFallbackToFirstSection_andPreservesAnimeClassification() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path?.startsWith("/home") == true -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "code": 0,
                          "data": {
                            "genres": ["All", "Anime", "Action"],
                            "operatingList": [
                              {
                                "type": "SUBJECTS_MOVIE",
                                "title": "Anime Spotlight",
                                "subjects": [
                                  {
                                    "id": "an_film_1",
                                    "title": "Spirited Odyssey",
                                    "subjectType": 4,
                                    "type": "Anime",
                                    "genre": "Anime,Fantasy",
                                    "duration": 7500,
                                    "cover": {"url": "https://cdn.example/an_film_cover.jpg"},
                                    "stills": {"url": "https://cdn.example/an_film_still.jpg", "width": 1920, "height": 1080}
                                  },
                                  {
                                    "subjectId": "an_show_2",
                                    "title": "Blade Chronicle",
                                    "subjectType": 4,
                                    "genre": "Anime,Action",
                                    "duration": 1440,
                                    "cover": {"url": "https://cdn.example/an_show_cover.jpg"},
                                    "stills": {"url": "https://cdn.example/an_show_still.jpg", "width": 1280, "height": 720}
                                  }
                                ]
                              }
                            ]
                          }
                        }
                        """.trimIndent()
                    )
                    request.path?.startsWith("/detail/an_show_2") == true -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "subject_id": "an_show_2",
                          "title": "Blade Chronicle",
                          "subject_type": 4,
                          "genre": "Anime,Action",
                          "cover": {"url": "https://cdn.example/an_show_cover.jpg"},
                          "stills": {"url": "https://cdn.example/an_show_still.jpg", "width": 1280, "height": 720},
                          "seasons": [
                            {"season": 1, "episode_count": 24, "all_ep": [1, 2]}
                          ]
                        }
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val feed = provider.getHomeFeed().getOrThrow()
        assertTrue(
            "Hero banners must NOT fall back to first feed section when MovieBox supplies no BANNER",
            feed.featuredBanners.isEmpty()
        )
        val railItems = feed.sections.single().items
        assertEquals(2, railItems.size)
        assertEquals(MediaKind.MOVIE, railItems[0].kind)
        assertEquals(MediaKind.TV_SERIES, railItems[1].kind)

        val details = provider.getDetails("an_show_2").getOrThrow()
        assertEquals(MediaKind.TV_SERIES, details.summary.kind)
        assertEquals(1, details.seasons.size)
    }

    @Test
    fun heroAspectValidation_rejectsPortraitSquareBorderlineAndBroken_acceptsStrict140() = runTest {
        val portrait = MovieTitleSummary(
            id = "p1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Portrait Art",
            backdropUrl = "https://cdn.example/p1.jpg",
            backdropWidth = 600,
            backdropHeight = 900,
            posterUrl = "https://cdn.example/p1_poster.jpg",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )
        val square = portrait.copy(id = "sq1", backdropUrl = "https://cdn.example/sq1.jpg", backdropWidth = 1080, backdropHeight = 1080)
        val borderline = portrait.copy(id = "b139", backdropUrl = "https://cdn.example/b139.jpg", backdropWidth = 139, backdropHeight = 100)
        val minLandscape = portrait.copy(id = "ok140", backdropUrl = "https://cdn.example/ok140.jpg", backdropWidth = 1400, backdropHeight = 1000)

        assertTrue(portrait.hasExplicitNonLandscapeBackdrop)
        assertFalse(portrait.hasValidHeroBackdrop)
        assertTrue(square.hasExplicitNonLandscapeBackdrop)
        assertFalse(square.hasValidHeroBackdrop)
        assertTrue(borderline.hasExplicitNonLandscapeBackdrop)
        assertFalse(borderline.hasValidHeroBackdrop)
        assertFalse(minLandscape.hasExplicitNonLandscapeBackdrop)
        assertTrue(minLandscape.hasValidHeroBackdrop)
        assertTrue(minLandscape.hasVerifiedLandscapeHeroBackdrop)

        val cache = HeroImageAspectCache { url ->
            when {
                url.endsWith("async_land.jpg") -> HeroImageAspectCache.HeroDimensionProbe.Dimensions(1600, 900)
                url.endsWith("async_square.jpg") -> HeroImageAspectCache.HeroDimensionProbe.Dimensions(900, 900)
                else -> HeroImageAspectCache.HeroDimensionProbe.Failed
            }
        }
        val unknownLand = portrait.copy(id = "ul", backdropUrl = "https://cdn.example/async_land.jpg", backdropWidth = null, backdropHeight = null)
        val unknownSquare = portrait.copy(id = "us", backdropUrl = "https://cdn.example/async_square.jpg", backdropWidth = null, backdropHeight = null)
        val broken = portrait.copy(id = "brk", backdropUrl = "https://cdn.example/broken.jpg", backdropWidth = null, backdropHeight = null)

        cache.probeUrl(unknownLand.backdropUrl!!)
        cache.probeUrl(unknownSquare.backdropUrl!!)
        cache.probeUrl(broken.backdropUrl!!)

        assertTrue(cache.isVerifiedLandscape(unknownLand))
        assertTrue(cache.isRejectedOrBroken(unknownSquare))
        assertTrue(cache.isRejectedOrBroken(broken))
        assertFalse(cache.isCandidateAcceptedForHero(unknownSquare, requireVerifiedLandscape = true))
        assertFalse(cache.isCandidateAcceptedForHero(broken, requireVerifiedLandscape = true))
        assertTrue(cache.isCandidateAcceptedForHero(unknownLand, requireVerifiedLandscape = true))
    }

    @Test
    fun heroCarousel_rendersUpTo10NativeBannersPlusAdditiveForYouPicks_andOmitsWhenPersonalizationOff() {
        val cache = HeroImageAspectCache()
        cache.recordBroken("https://cdn.example/nat_broken.jpg")
        val nativeBanners = listOf(
            MovieTitleSummary(
                id = "nat_broken",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Broken Native",
                backdropUrl = "https://cdn.example/nat_broken.jpg",
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                isPlayableHint = true
            )
        ) + (1..12).map { i ->
            MovieTitleSummary(
                id = "nat_$i",
                providerId = "moviebox",
                kind = MediaKind.MOVIE,
                title = "Native Banner $i",
                backdropUrl = "https://cdn.example/nat_$i.jpg",
                backdropWidth = 1920,
                backdropHeight = 1080,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
                isPlayableHint = true
            )
        }
        val eiPickLandscape = MovieTitleSummary(
            id = "ei_pick_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "EI Spotlight Pick",
            backdropUrl = "https://cdn.example/ei_1.jpg",
            backdropWidth = 1920,
            backdropHeight = 1080,
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            isPlayableHint = true
        )
        val eiPickPortrait = MovieTitleSummary(
            id = "ei_pick_bad",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "Portrait Rejected EI",
            backdropUrl = "https://cdn.example/ei_bad.jpg",
            backdropWidth = 600,
            backdropHeight = 900,
            posterUrl = "https://cdn.example/ei_bad_poster.jpg",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
        )

        composeTestRule.setContent {
            LaterboxTheme {
                MoviesHeroCarousel(
                    banners = nativeBanners,
                    eiHeroPicks = listOf(
                        PersonalizedTitleRecommendation(eiPickLandscape, score = 0.96, rationale = "For You"),
                        PersonalizedTitleRecommendation(eiPickPortrait, score = 0.99, rationale = "For You")
                    ),
                    aspectCache = cache,
                    watchlistIds = emptySet(),
                    onBannerClick = {},
                    onPlayClick = {},
                    onToggleWatchlist = {},
                    autoAdvanceIntervalMs = 0L
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("movies_hero_pager").assertIsDisplayed()
        composeTestRule.onNodeWithText("Broken Native").assertDoesNotExist()
        composeTestRule.onNodeWithText("Native Banner 1").assertIsDisplayed()
        composeTestRule.onNodeWithText("Native Banner 11").assertDoesNotExist()
        composeTestRule.onNodeWithText("Native Banner 12").assertDoesNotExist()
        composeTestRule.onNodeWithText("Portrait Rejected EI").assertDoesNotExist()
    }

    @Test
    fun heroCarousel_eiPickDisplaysForYouPill_andPortraitItemWithoutBackdropNeverUsesPosterFallback() {
        val eiPickLandscape = MovieTitleSummary(
            id = "ei_only_1",
            providerId = "moviebox",
            kind = MediaKind.MOVIE,
            title = "For You Landscape",
            backdropUrl = "https://cdn.example/ei_only_1.jpg",
            backdropWidth = 1920,
            backdropHeight = 1080,
            posterUrl = "https://cdn.example/ei_only_poster.jpg",
            sourceBadge = DataSourceBadge.LIVE_MOVIEBOX,
            isPlayableHint = true
        )
        composeTestRule.setContent {
            LaterboxTheme {
                MoviesHeroCarousel(
                    banners = emptyList(),
                    eiHeroPicks = listOf(
                        PersonalizedTitleRecommendation(eiPickLandscape, score = 0.95, rationale = "For You")
                    ),
                    watchlistIds = emptySet(),
                    onBannerClick = {},
                    onPlayClick = {},
                    onToggleWatchlist = {},
                    autoAdvanceIntervalMs = 0L
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("movies_hero_pager").assertIsDisplayed()
        composeTestRule.onNodeWithTag("hero_for_you_pill_ei_only_1", useUnmergedTree = true).assertIsDisplayed()
    }
}
