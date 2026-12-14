package com.laterbox.app.ui.collections

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.laterbox.app.auth.AccountSessionState
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.local.entity.CollectionEntity
import com.laterbox.app.data.local.entity.SavedLinkEntity
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.domain.model.ContentType
import com.laterbox.app.domain.model.MetadataStatus
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.movies.data.local.entity.MediaCollectionCrossRef
import com.laterbox.app.movies.domain.model.CollectionMediaItem
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeUiState
import com.laterbox.app.ui.profile.ProfileScreen
import com.laterbox.app.ui.profile.ProfileUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CollectionsRedesignAndCrashRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun profileScreen_rendersDedicatedCollectionsGridAndRemovesCollectionsFromLibrary() {
        var openedId = -1L
        var createdName = ""
        val scrollToCollections = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val collections = listOf(
            CollectionWithCount(Collection(id = 1L, name = "Weekend Watch"), itemCount = 3, previewImageUrl = "https://img.example/weekend.jpg"),
            CollectionWithCount(Collection(id = 2L, name = "Design Reads"), itemCount = 5, previewImageUrl = null)
        )

        composeRule.setContent {
            LaterboxTheme {
                ProfileScreen(
                    uiState = ProfileUiState(collections = collections),
                    accountState = AccountSessionState(),
                    unreadNotificationsCount = 0,
                    onNotificationsClick = {},
                    onSettingsClick = {},
                    onCreateAccountClick = {},
                    onSignInClick = {},
                    onSignOutClick = {},
                    onOpenHistory = {},
                    onOpenHistoryEntry = {},
                    onOpenLikedTitles = {},
                    onOpenWatchlist = {},
                    onOpenCollection = { openedId = it.collection.id },
                    onCreateCollection = { createdName = it },
                    onOpenPrivacyPolicy = {},
                    onOpenTermsOfService = {},
                    scrollToCollectionsSignal = scrollToCollections
                )
            }
        }

        // Collections row must be removed from Library section
        composeRule.onNodeWithTag("profile_library_collections_row").assertDoesNotExist()
        // Scroll Profile directly to the Collections section via scrollToCollectionsSignal
        scrollToCollections.tryEmit(Unit)
        composeRule.waitForIdle()
        // Dedicated Collections section with 4:3 cards & + New button
        composeRule.onNodeWithTag("profile_collections_section").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_collection_card_1")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1L, openedId)

        composeRule.onNodeWithTag("profile_collections_new_button").performClick()
        composeRule.onNodeWithTag("profile_create_collection_input").performTextInput("Sci-Fi Vault")
        composeRule.onNodeWithTag("profile_create_collection_confirm").performClick()
        assertEquals("Sci-Fi Vault", createdName)
    }

    @Test
    fun homeScreen_capsCollectionsGridAtFourCardsAndExposesSeeAll() {
        var seeAllClicked = false
        val fiveCollections = (1L..5L).map { idx ->
            CollectionWithCount(
                collection = Collection(id = idx, name = "Collection $idx"),
                itemCount = idx.toInt(),
                previewImageUrl = "https://img.example/c$idx.jpg"
            )
        }
        val seedLink = SavedLink(
            id = 99L,
            originalUrl = "https://example.com/seed",
            normalizedUrl = "https://example.com/seed",
            title = "Seed Article",
            domain = "example.com",
            contentType = ContentType.ARTICLE,
            metadataStatus = MetadataStatus.SUCCESS
        )

        composeRule.setContent {
            LaterboxTheme {
                HomeScreen(
                    uiState = HomeUiState(
                        isLoading = false,
                        recentInbox = listOf(seedLink),
                        collectionPreviews = fiveCollections
                    ),
                    onSearchQueryChange = {},
                    onClearSearch = {},
                    onAddLinkClick = {},
                    onAssistantClick = {},
                    onNotificationHistoryClick = {},
                    onSettingsClick = {},
                    onOpenInboxTab = {},
                    onOpenWatchTab = {},
                    onOpenCollection = {},
                    onSeeAllCollections = { seeAllClicked = true },
                    onContinueWatchingClick = {},
                    onMoviePickClick = {},
                    onLinkClick = {},
                    onQuickOpenClick = {},
                    onToggleRead = {},
                    onArchive = {},
                    onDelete = {},
                    onReminderClick = {},
                    onDismissReminder = {}
                )
            }
        }

        composeRule.onNodeWithTag("home_collection_card_1")
            .performScrollTo()
            .assertExists()
        composeRule.onNodeWithTag("home_collection_card_4")
            .performScrollTo()
            .assertExists()
        composeRule.onNodeWithTag("home_collection_card_5").assertDoesNotExist()

        composeRule.onNodeWithText("See all")
            .performScrollTo()
        // Nudge list slightly down so "See all" sits below the floating frosted top header
        // (which now intentionally blocks taps on content obscured behind it).
        composeRule.onNodeWithTag("home_collection_card_1")
            .performTouchInput { swipeDown(startY = centerY, endY = centerY + 220f) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("See all")
            .performClick()
        assertTrue(seeAllClicked)
    }

    @Test
    fun collectionDetailScreen_showsConsistentTotalCount_expandableSearch_andQuickFilters() {
        val sampleLink = SavedLink(
            id = 10L,
            originalUrl = "https://example.com/editorial",
            normalizedUrl = "https://example.com/editorial",
            title = "Editorial Systems Guide",
            description = "Warm paper UI",
            siteName = "Example",
            domain = "example.com",
            contentType = ContentType.ARTICLE,
            metadataStatus = MetadataStatus.SUCCESS
        )
        val sampleMovie = CollectionMediaItem(
            mediaKey = "moviebox:m1",
            collectionId = 7L,
            summary = MovieTitleSummary(
                id = "m1",
                providerId = "moviebox",
                title = "Dune Part Two",
                kind = MediaKind.MOVIE,
                releaseYear = 2024,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            ),
            addedAt = 100L
        )
        val sampleSeries = CollectionMediaItem(
            mediaKey = "moviebox:s1",
            collectionId = 7L,
            summary = MovieTitleSummary(
                id = "s1",
                providerId = "moviebox",
                title = "Severance",
                kind = MediaKind.TV_SERIES,
                releaseYear = 2022,
                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
            ),
            addedAt = 200L
        )

        composeRule.setContent {
            LaterboxTheme {
                CollectionDetailScreen(
                    uiState = CollectionDetailUiState(
                        collectionId = 7L,
                        collectionName = "Favorites",
                        links = listOf(sampleLink),
                        mediaItems = listOf(sampleMovie, sampleSeries),
                        isLoading = false
                    ),
                    onBackClick = {},
                    onLinkClick = {},
                    onQuickOpenClick = {}
                )
            }
        }

        composeRule.onNodeWithText("3 saved items").assertIsDisplayed()

        // Filter to Movies only
        composeRule.onNodeWithTag("collection_detail_filter_movies").performClick()
        composeRule.onNodeWithTag("collection_media_item_m1").assertIsDisplayed()
        composeRule.onNodeWithTag("collection_media_item_s1").assertDoesNotExist()

        // Filter to Series only
        composeRule.onNodeWithTag("collection_detail_filter_series").performClick()
        composeRule.onNodeWithTag("collection_media_item_s1").assertIsDisplayed()
        composeRule.onNodeWithTag("collection_media_item_m1").assertDoesNotExist()

        // Back to All and test expandable search
        composeRule.onNodeWithTag("collection_detail_filter_all").performClick()
        composeRule.onNodeWithTag("collection_detail_search_button").performClick()
        composeRule.onNodeWithTag("collection_detail_search_input").assertIsDisplayed().performTextInput("Dune")
        composeRule.onNodeWithTag("collection_media_item_m1").assertIsDisplayed()
        composeRule.onNodeWithTag("collection_media_item_s1").assertDoesNotExist()
    }

    @Test
    fun collectionDao_batchedQuery_computesAccurateCountAndPreviewImageUrl() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LaterboxDatabase::class.java
        ).allowMainThreadQueries().build()

        try {
            val col1Id = db.collectionDao().insertCollection(CollectionEntity(name = "Mixed"))
            val col2Id = db.collectionDao().insertCollection(CollectionEntity(name = "Links Only"))

            db.savedLinkDao().insertLink(
                SavedLinkEntity(
                    originalUrl = "https://example.com/1",
                    normalizedUrl = "https://example.com/1",
                    title = "Link 1",
                    domain = "example.com",
                    previewImageUrl = "https://img.example/link1.jpg",
                    collectionId = col1Id
                )
            )
            db.moviesDao().upsertMediaCollectionCrossRef(
                MediaCollectionCrossRef(
                    mediaKey = "moviebox:t1",
                    collectionId = col1Id,
                    compositeId = "moviebox:t1",
                    providerId = "moviebox",
                    titleId = "t1",
                    kind = "MOVIE",
                    title = "Test Movie",
                    posterUrl = "https://img.example/poster.jpg",
                    backdropUrl = "https://img.example/backdrop.jpg",
                    sourceBadge = "LIVE_MOVIEBOX",
                    addedAt = 500L
                )
            )
            db.savedLinkDao().insertLink(
                SavedLinkEntity(
                    originalUrl = "https://example.com/2",
                    normalizedUrl = "https://example.com/2",
                    title = "Link 2",
                    domain = "example.com",
                    previewImageUrl = "https://img.example/link2.jpg",
                    collectionId = col2Id
                )
            )

            val rows = db.collectionDao().getCollectionsWithCounts().first()
            val mixed = rows.first { it.id == col1Id }
            val linksOnly = rows.first { it.id == col2Id }

            assertEquals(2, mixed.itemCount)
            assertEquals("https://img.example/backdrop.jpg", mixed.previewImageUrl)
            assertEquals(1, linksOnly.itemCount)
            assertEquals("https://img.example/link2.jpg", linksOnly.previewImageUrl)
        } finally {
            db.close()
        }
    }
}
