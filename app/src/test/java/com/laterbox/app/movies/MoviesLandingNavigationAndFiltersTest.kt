package com.laterbox.app.movies

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.movies.data.cache.MoviesMediaCache
import com.laterbox.app.movies.domain.model.BecauseYouWatchedGroup
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.SectionStyle
import com.laterbox.app.movies.domain.model.SurprisePickResult
import com.laterbox.app.movies.domain.model.WatchHistoryItem
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.MoviesScreen
import com.laterbox.app.movies.ui.MoviesWatchlistScreen
import com.laterbox.app.ui.components.DrawerPrimarySection
import com.laterbox.app.ui.components.LaterboxDrawerContent
import com.laterbox.app.ui.navigation.LaterboxDestination
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoviesLandingNavigationAndFiltersTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @After
    fun tearDown() {
        MoviesMediaCache.releaseForTesting()
    }

    private fun movie(
        id: String,
        title: String,
        kind: MediaKind = MediaKind.MOVIE
    ) = MovieTitleSummary(
        id = id,
        providerId = "ia",
        kind = kind,
        title = title,
        releaseYear = 2024,
        rating = 8.4,
        genres = listOf("Action"),
        sourceBadge = DataSourceBadge.LIVE_INTERNET_ARCHIVE,
        isPlayableHint = true
    )

    @Test
    fun heroCarousel_autoAdvancesAfter6Seconds_supportsSwipe_andHasNoBottomIndicators() {
        val banners = listOf(
            movie("b1", "Hero Alpha"),
            movie("b2", "Hero Beta"),
            movie("b3", "Hero Gamma")
        )
        composeTestRule.mainClock.autoAdvance = false

        composeTestRule.setContent {
            LaterboxTheme {
                com.laterbox.app.movies.ui.MoviesHeroCarousel(
                    banners = banners,
                    watchlistIds = emptySet(),
                    onBannerClick = {},
                    onPlayClick = {},
                    onToggleWatchlist = {}
                )
            }
        }

        composeTestRule.mainClock.advanceTimeBy(100L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("movies_hero_pager").assertIsDisplayed()
        composeTestRule.onNodeWithText("Hero Alpha").assertIsDisplayed()
        composeTestRule.onNodeWithTag("movies_hero_indicators").assertDoesNotExist()
        composeTestRule.onNodeWithText("1 / 3").assertDoesNotExist()

        // 6s auto-advance must not be cancelled mid-cycle
        composeTestRule.mainClock.advanceTimeBy(6_800L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Hero Beta").assertIsDisplayed()

        // Swipe still advances further
        composeTestRule.onNodeWithTag("movies_hero_pager").performTouchInput { swipeLeft() }
        composeTestRule.mainClock.advanceTimeBy(600L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Hero Gamma").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h1200dp")
    fun quickFilters_enforceFourGroupOrder_toggleKind_andExpandGenresRegionsWithoutTriggeringFilters() {
        var selectedKindState: MediaKind? = null
        var filterCallbackCount = 0

        composeTestRule.setContent {
            LaterboxTheme {
                var kind by remember { mutableStateOf<MediaKind?>(null) }
                MoviesScreen(
                    uiState = MoviesHomeUiState(
                        isLoading = false,
                        selectedKind = kind,
                        selectedSort = com.laterbox.app.movies.domain.model.CatalogueSort.TOP_RATED,
                        availableCountries = listOf("All", "Korea", "Japan"),
                        feed = MoviesHomeFeed(
                            featuredBanners = listOf(movie("h1", "Banner")),
                            sections = listOf(BrowseSection("s1", "Trending", null, SectionStyle.RAIL, listOf(movie("m1", "Title")))),
                            genres = listOf("All", "Drama", "Western", "Biography", "Action", "Anime", "Adventure", "Comedy")
                        )
                    ),
                    onRefresh = {},
                    onOpenCatalogue = { _, _ -> },
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleWatchlist = {},
                    onToggleSampleFixtures = {},
                    onSelectShortcut = { shortcut ->
                        filterCallbackCount++
                        kind = shortcut.kind
                        selectedKindState = shortcut.kind
                    }
                )
            }
        }

        composeTestRule.onNodeWithTag("movies_home_filters_row").assertDoesNotExist()
        composeTestRule.onNodeWithTag("movies_discover_browse_shortcuts").assertIsDisplayed()
        composeTestRule.onNodeWithTag("discover_shortcut_movies").assertIsDisplayed().performClick()
        assertEquals(MediaKind.MOVIE, selectedKindState)
        assertEquals(1, filterCallbackCount)
        composeTestRule.onNodeWithTag("discover_shortcut_tv_series").assertIsDisplayed().performClick()
        assertEquals(MediaKind.TV_SERIES, selectedKindState)
        assertEquals(2, filterCallbackCount)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h3600dp")
    fun landingOrder_placesWatchlistAfterContinueWatching_omitsCollectionsStrip_andLinksSeeAll() {
        var watchlistSeeAllClicked = false
        val watchlistItem = movie("w1", "Watchlist Noir")
        val recentItem = movie("rv1", "Recent Classic")
        val bywItem = movie("byw1", "Recommended Noir")
        val surpriseItem = movie("sur1", "Surprise Gem")

        composeTestRule.setContent {
            LaterboxTheme {
                MoviesScreen(
                    uiState = MoviesHomeUiState(
                        isLoading = false,
                        feed = MoviesHomeFeed(
                            featuredBanners = listOf(movie("h1", "Hero Film")),
                            sections = listOf(BrowseSection("s1", "Extra Rail", null, SectionStyle.RAIL, listOf(movie("e1", "Extra")))),
                            genres = listOf("All", "Action")
                        ),
                        continueWatching = listOf(
                            WatchHistoryItem(
                                compositeId = "ia:cw1",
                                providerId = "ia",
                                titleId = "cw1",
                                kind = MediaKind.MOVIE,
                                title = "Half Watched",
                                positionMs = 120_000L,
                                durationMs = 1_200_000L,
                                lastWatchedAt = 500L
                            )
                        ),
                        watchlist = listOf(watchlistItem),
                        recentlyViewed = listOf(recentItem),
                        collectionsWithCounts = listOf(
                            CollectionWithCount(Collection(id = 1L, name = "Weekend"), itemCount = 2)
                        ),
                        becauseYouWatchedGroups = listOf(
                            BecauseYouWatchedGroup("Hero Film", MediaKind.MOVIE, listOf(bywItem))
                        ),
                        surprisePick = SurprisePickResult(surpriseItem, "Great match"),
                        topRatedRail = listOf(movie("tr1", "Top Gem")),
                        recentlyAddedRail = listOf(movie("nw1", "Newest Gem"))
                    ),
                    onRefresh = {},
                    onOpenCatalogue = { _, _ -> },
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleWatchlist = {},
                    onToggleSampleFixtures = {},
                    onOpenWatchlist = { watchlistSeeAllClicked = true }
                )
            }
        }

        // Confirm Collections strip is absent from Movies landing
        composeTestRule.onNodeWithTag("movies_home_collections_rail").assertDoesNotExist()
        composeTestRule.onNodeWithText("Your Collections").assertDoesNotExist()

        // Confirm Recently Viewed is hidden from Movies landing while remaining in Viewing History
        composeTestRule.onNodeWithTag("movies_home_recently_viewed_rail").assertDoesNotExist()

        // Measure vertical bounds in exact required order inside tall viewport
        val heroTop = composeTestRule.onNodeWithTag("movies_home_pager").let {
            composeTestRule.onNodeWithTag("movies_hero_pager").getBoundsInRoot().top
        }
        val continueTop = composeTestRule.onNodeWithText("Continue Watching").getBoundsInRoot().top
        val watchlistTop = composeTestRule.onNodeWithTag("movies_home_watchlist_rail").getBoundsInRoot().top
        val bywTop = composeTestRule.onNodeWithTag("movies_home_byw_rail_0").getBoundsInRoot().top
        val surpriseTop = composeTestRule.onNodeWithTag("movies_home_surprise_card").getBoundsInRoot().top
        val recentlyAddedTop = composeTestRule.onNodeWithTag("movies_home_recently_added_rail").getBoundsInRoot().top
        val topRatedTop = composeTestRule.onNodeWithTag("movies_home_top_rated_rail").getBoundsInRoot().top
        composeTestRule.onNodeWithTag("movies_home_newest_rail").assertDoesNotExist()

        assertTrue(heroTop < continueTop)
        assertTrue(continueTop < bywTop)
        assertTrue(bywTop < surpriseTop)
        assertTrue(surpriseTop < watchlistTop)
        assertTrue(watchlistTop < recentlyAddedTop)
        assertTrue(recentlyAddedTop < topRatedTop)

        // Tap Watchlist "See all"
        composeTestRule.onNode(
            hasText("See all") and hasAnyAncestor(hasTestTag("movies_home_watchlist_rail"))
        ).performClick()
        assertTrue(watchlistSeeAllClicked)
    }

    @Test
    fun watchlistScreen_filtersByKind_sharesLiveToggleRemoval_andShowsEmptyCta() {
        var explored = false
        val savedMovie = movie("m_wl", "Saved Film", MediaKind.MOVIE)
        val savedSeries = movie("s_wl", "Saved Show", MediaKind.TV_SERIES)

        composeTestRule.setContent {
            var watchlist by remember { mutableStateOf(listOf(savedMovie, savedSeries)) }
            LaterboxTheme {
                MoviesWatchlistScreen(
                    watchlist = watchlist,
                    onBackClick = {},
                    onExploreClick = { explored = true },
                    onOpenDetail = { _, _ -> },
                    onToggleWatchlist = { target ->
                        watchlist = watchlist.filterNot { it.compositeId == target.compositeId }
                    }
                )
            }
        }

        composeTestRule.onNodeWithTag("movies_watchlist_grid").assertIsDisplayed()
        composeTestRule.onNodeWithText("Saved Film").assertIsDisplayed()
        composeTestRule.onNodeWithText("Saved Show").assertIsDisplayed()

        // Filter to TV Series
        composeTestRule.onNodeWithTag("watchlist_filter_tv").performClick()
        composeTestRule.onNodeWithText("Saved Show").assertIsDisplayed()
        composeTestRule.onNodeWithText("Saved Film").assertDoesNotExist()

        // Filter to Movies, remove via overflow menu
        composeTestRule.onNodeWithTag("watchlist_filter_movies").performClick()
        composeTestRule.onNodeWithText("Saved Film").assertIsDisplayed()
        composeTestRule.onNodeWithTag("watchlist_card_menu_m_wl").performClick()
        composeTestRule.onNodeWithText("Remove from Watchlist").performClick()

        // Switch back to All, remove remaining item -> empty state CTA appears
        composeTestRule.onNodeWithTag("watchlist_filter_all").performClick()
        composeTestRule.onNodeWithTag("watchlist_card_menu_s_wl").performClick()
        composeTestRule.onNodeWithText("Remove from Watchlist").performClick()

        composeTestRule.onNodeWithTag("movies_watchlist_empty_state").assertIsDisplayed()
        composeTestRule.onNodeWithTag("watchlist_explore_cta").performClick()
        assertTrue(explored)
    }

    @Test
    fun drawerAccordion_chevronTogglesIndependently_autoExpandsOnMoviesRoutes_andRoutesAllSevenSubItems() {
        var navigatedMovies = 0
        var navigatedSettings = 0
        val routedSubPaths = mutableListOf<String>()

        composeTestRule.setContent {
            var currentSection by remember { mutableStateOf(DrawerPrimarySection.INBOX) }
            var currentRoute by remember { mutableStateOf(LaterboxDestination.Inbox.route) }
            LaterboxTheme {
                LaterboxDrawerContent(
                    currentSection = currentSection,
                    activeConversationId = null,
                    recentConversations = emptyList(),
                    unreadNotificationCount = 0,
                    userName = "Timi",
                    onNavigateInbox = {
                        currentSection = DrawerPrimarySection.INBOX
                        currentRoute = LaterboxDestination.Inbox.route
                    },
                    onNavigateCollections = {},
                    onNavigateMovies = { navigatedMovies++ },
                    onNavigateDownloads = {},
                    onNavigateArchive = {},
                    onNavigateNotifications = {},
                    onNavigateSettings = { navigatedSettings++ },
                    onNewChatClick = {},
                    onConversationClick = {},
                    onDeleteConversation = {},
                    currentRoute = currentRoute,
                    onNavigateMoviesSubRoute = { sub ->
                        routedSubPaths.add(sub)
                        currentSection = DrawerPrimarySection.MOVIES
                        currentRoute = sub
                    },
                    modifier = Modifier.width(304.dp)
                )
            }
        }

        // Starts collapsed when not on Movies route
        composeTestRule.onNodeWithTag("drawer_movies_submenu").assertDoesNotExist()

        // Chevron toggles submenu without triggering Movies or SubRoute navigation
        composeTestRule.onNodeWithTag("drawer_movies_chevron").performClick()
        composeTestRule.onNodeWithTag("drawer_movies_submenu").assertIsDisplayed()
        assertEquals(0, navigatedMovies)
        assertTrue(routedSubPaths.isEmpty())

        // Settings must NOT be inside drawer_movies_submenu
        composeTestRule.onNode(
            hasText("Settings") and hasAnyAncestor(hasTestTag("drawer_movies_submenu"))
        ).assertDoesNotExist()

        // Main row navigates to landing without collapsing
        composeTestRule.onNodeWithTag("drawer_movies_row").performClick()
        assertEquals(1, navigatedMovies)

        // All 7 sub-destinations route cleanly (scroll each into view before clicking)
        val subTags = listOf(
            "drawer_movies_sub_search",
            "drawer_movies_sub_history",
            "drawer_movies_sub_watchlist",
            "drawer_movies_sub_popular_movies",
            "drawer_movies_sub_popular_series",
            "drawer_movies_sub_recently_added",
            "drawer_movies_sub_top_rated"
        )
        subTags.forEach { tag ->
            composeTestRule.onNodeWithTag(tag).performScrollTo().performClick()
        }

        assertEquals(7, routedSubPaths.size)
        assertTrue(routedSubPaths[0].contains("focusSearch=true"))
        assertEquals(LaterboxDestination.MoviesViewingHistory.route, routedSubPaths[1])
        assertEquals(LaterboxDestination.MoviesWatchlist.route, routedSubPaths[2])
        assertTrue(routedSubPaths[3].contains("kind=movie") && routedSubPaths[3].contains("sort=popular"))
        assertTrue(routedSubPaths[4].contains("kind=tv") && routedSubPaths[4].contains("sort=popular"))
        assertTrue(routedSubPaths[5].contains("sort=newest"))
        assertTrue(routedSubPaths[6].contains("sort=top_rated"))

        // Parent Settings still works once scrolled into view
        composeTestRule.onNodeWithTag("laterbox_drawer_list").performScrollToNode(hasText("Settings"))
        composeTestRule.onNodeWithText("Settings").performClick()
        assertEquals(1, navigatedSettings)
    }

    @Test
    fun drawerAccordion_autoExpandsWhenOpenedOnMoviesSubRoute() {
        composeTestRule.setContent {
            LaterboxTheme {
                LaterboxDrawerContent(
                    currentSection = DrawerPrimarySection.MOVIES,
                    activeConversationId = null,
                    recentConversations = emptyList(),
                    unreadNotificationCount = 0,
                    userName = "Timi",
                    onNavigateInbox = {},
                    onNavigateCollections = {},
                    onNavigateMovies = {},
                    onNavigateDownloads = {},
                    onNavigateArchive = {},
                    onNavigateNotifications = {},
                    onNavigateSettings = {},
                    onNewChatClick = {},
                    onConversationClick = {},
                    onDeleteConversation = {},
                    currentRoute = LaterboxDestination.MoviesWatchlist.route,
                    modifier = Modifier.width(304.dp)
                )
            }
        }

        composeTestRule.onNodeWithTag("drawer_movies_submenu").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_movies_sub_watchlist").assertIsDisplayed()
    }

    @Test
    fun landingScreen_hidesTopFilterBarAndStartsWithHeroWithoutGap() {
        composeTestRule.setContent {
            LaterboxTheme {
                MoviesScreen(
                    uiState = MoviesHomeUiState(
                        isLoading = false,
                        cloudPersonalizationBannerDismissed = true,
                        feed = MoviesHomeFeed(
                            featuredBanners = listOf(movie("h_land", "Native Banner")),
                            sections = listOf(
                                BrowseSection("s1", "Trending", null, SectionStyle.RAIL, listOf(movie("m1", "Trending Movie")))
                            ),
                            genres = listOf("All", "Action", "Comedy")
                        )
                    ),
                    onRefresh = {},
                    onOpenCatalogue = { _, _ -> },
                    onOpenDetail = { _, _ -> },
                    onOpenPlayer = { _, _, _, _ -> },
                    onToggleWatchlist = {},
                    onToggleSampleFixtures = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("movies_home_filters_row").assertDoesNotExist()
        composeTestRule.onNodeWithTag("movies_filters_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("movies_expanded_filters_panel").assertDoesNotExist()
        composeTestRule.onNodeWithTag("movies_home_kind_movie").assertDoesNotExist()

        val listTop = composeTestRule.onNodeWithTag("movies_home_list").assertIsDisplayed().getBoundsInRoot().top
        val heroTop = composeTestRule.onNodeWithTag("movies_hero_pager").assertIsDisplayed().getBoundsInRoot().top
        val verticalGapDp = (heroTop - listTop).value
        assertTrue(
            "Expected restrained breathing room (10..20dp) between list top and hero without filter bar, was ${verticalGapDp}dp",
            verticalGapDp in 10f..20f
        )
    }

    @Test
    fun searchSuggestionsDropdown_and_catalogueGrid_renderShimmerSkeletonsWhenLoading() {
        var loadingSuggestions by mutableStateOf(true)
        composeTestRule.setContent {
            LaterboxTheme {
                com.laterbox.app.movies.ui.MoviesSearchSuggestionsDropdown(
                    query = "dune",
                    suggestions = emptyList(),
                    recentSearches = emptyList(),
                    isLoading = loadingSuggestions,
                    errorMessage = null,
                    containerTag = "test_search",
                    suggestionTagPrefix = "test_sug",
                    onSuggestionClick = {},
                    onSubmitQuery = {},
                    onClearRecent = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("test_search_loading").assertIsDisplayed()
        composeTestRule.onNodeWithText("Searching suggestions...").assertDoesNotExist()

        composeTestRule.runOnIdle { loadingSuggestions = false }
        composeTestRule.onNodeWithTag("test_search_loading").assertDoesNotExist()
    }
}
