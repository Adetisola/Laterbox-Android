package com.laterbox.app.ui

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.laterbox.app.ai.AssistantContextKind
import com.laterbox.app.ai.AssistantContextPayload
import com.laterbox.app.data.preferences.SubtitleStyleConfig
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.media.domain.model.DownloadTask
import com.laterbox.app.media.domain.model.DownloadsFilterCategory
import com.laterbox.app.media.domain.model.InspectionResult
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.domain.model.MediaCandidate
import com.laterbox.app.media.domain.model.MediaType
import com.laterbox.app.media.domain.repository.MediaRepository
import com.laterbox.app.media.ui.downloads.DownloadsViewModel
import com.laterbox.app.movies.domain.model.DataSourceBadge
import com.laterbox.app.movies.domain.model.MediaDetails
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PlaybackResolution
import com.laterbox.app.movies.ui.MovieDetailScreen
import com.laterbox.app.movies.ui.MovieDetailUiState
import com.laterbox.app.movies.ui.MoviesHomeUiState
import com.laterbox.app.movies.ui.PlayerPlaybackPreferences
import com.laterbox.app.movies.ui.WatchContainerScreen
import com.laterbox.app.movies.ui.WatchTabSegment
import com.laterbox.app.remoteconfig.RemoteConfigSnapshot
import com.laterbox.app.ui.chat.ChatScreen
import com.laterbox.app.ui.chat.ChatUiState
import com.laterbox.app.ui.collections.CollectionsScreen
import com.laterbox.app.ui.collections.CollectionsUiState
import com.laterbox.app.ui.collections.CollectionsViewMode
import com.laterbox.app.ui.components.CustomReminderPickerDialog
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.components.ReminderContext
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeUiState
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxTabScope
import com.laterbox.app.ui.inbox.InboxUiState
import com.laterbox.app.ui.onboarding.OnboardingSheet
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.LocalLaterboxBottomChromePadding
import com.laterbox.app.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class RedesignSystemAuditTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private class AuditFakeMediaRepository : MediaRepository {
        override fun getAssetsForLink(linkId: Long): Flow<List<MediaAsset>> = flowOf(emptyList())
        override fun getAllAssets(): Flow<List<MediaAsset>> = flowOf(emptyList())
        override fun filterAssets(mediaType: MediaType?, query: String): Flow<List<MediaAsset>> = flowOf(emptyList())
        override fun filterAssetsByCategory(category: DownloadsFilterCategory, query: String): Flow<List<MediaAsset>> = flowOf(emptyList())
        override fun getAssetById(id: String): Flow<MediaAsset?> = flowOf(null)
        override fun getTasksForLink(linkId: Long): Flow<List<DownloadTask>> = flowOf(emptyList())
        override fun getQueueTasks(): Flow<List<DownloadTask>> = flowOf(emptyList())
        override fun getTaskById(taskId: String): Flow<DownloadTask?> = flowOf(null)
        override fun getStorageBreakdown(): Flow<Map<MediaType, Long>> = flowOf(emptyMap())
        override fun getAssetCount(): Flow<Int> = flowOf(0)
        override suspend fun enqueueDownload(
            linkId: Long,
            candidate: MediaCandidate,
            sourcePlatform: String,
            title: String?,
            artist: String?,
            album: String?,
            artworkUrl: String?,
            spotifyTrackId: String?,
            versionTag: String?
        ): String = "audit_1"
        override suspend fun overrideCellularRequirement(taskId: String) {}
        override suspend fun pauseDownload(taskId: String) {}
        override suspend fun resumeDownload(taskId: String) {}
        override suspend fun cancelDownload(taskId: String) {}
        override suspend fun dismissTask(taskId: String) {}
        override suspend fun clearTerminalTasks() {}
        override suspend fun retryDownload(taskId: String) {}
        override suspend fun deleteAsset(assetId: String) {}
        override suspend fun exportAsset(assetId: String): Result<String> = Result.success("path")
        override suspend fun deleteAssetsForLink(linkId: Long, deleteFiles: Boolean) {}
        override suspend fun runOrphanSweep() {}
        override suspend fun recoverInterruptedTasks() {}
        override fun getInspectionForLink(linkId: Long): Flow<InspectionResult?> = flowOf(null)
        override fun isInspectingLink(linkId: Long): Flow<Boolean> = flowOf(false)
        override fun startInspection(linkId: Long, url: String, previewImageUrl: String?, forceRefresh: Boolean) {}
        override suspend fun cancelInspection(linkId: Long) {}
    }

    @Test
    @Config(sdk = [31], qualifiers = "w360dp-h800dp-xhdpi")
    fun galaxyA02s_lightTheme_scaledTypographyAndReducedMotion_auditCoreTabsAndTouchTargets() {
        Settings.Global.putFloat(
            composeTestRule.activity.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f
        )

        var activeTab by mutableStateOf(DockedNavDestination.HOME)
        var collectionsViewMode by mutableStateOf(CollectionsViewMode.GRID)
        var observedReducedMotion = false

        val collections = listOf(
            CollectionWithCount(Collection(id = 1L, name = "Android Architecture", createdAt = 1L), itemCount = 5),
            CollectionWithCount(Collection(id = 2L, name = "Weekend Watch", createdAt = 2L), itemCount = 3)
        )

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = false, fontScale = 1.5f) {
                observedReducedMotion = rememberReducedMotion()
                CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 84.dp) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f)) {
                            when (activeTab) {
                                DockedNavDestination.HOME -> HomeScreen(
                                    uiState = HomeUiState(isLoading = false, unreadInboxCount = 2),
                                    assistantEnabled = true,
                                    onSearchQueryChange = {},
                                    onClearSearch = {},
                                    onAddLinkClick = {},
                                    onAssistantClick = {},
                                    onNotificationHistoryClick = {},
                                    onSettingsClick = {},
                                    onOpenInboxTab = {},
                                    onOpenWatchTab = {},
                                    onOpenCollection = {},
                                    onContinueWatchingClick = {},
                                    onMoviePickClick = {},
                                    onLinkClick = {},
                                    onQuickOpenClick = {},
                                    onToggleRead = {},
                                    onArchive = {},
                                    onDelete = {},
                                    onReminderClick = {},
                                    onDismissReminder = {},
                                    onSeedStarterGuide = {}
                                )
                                DockedNavDestination.INBOX -> InboxScreen(
                                    uiState = InboxUiState(
                                        links = emptyList(),
                                        isLoading = false,
                                        activeTabScope = InboxTabScope.UNREAD,
                                        unreadInboxCount = 2,
                                        archivedLinksCount = 1
                                    ),
                                    onSearchQueryChange = {},
                                    onClearSearch = {},
                                    onFilterContentType = {},
                                    onFilterDateRange = {},
                                    onSelectTabScope = {},
                                    onLinkClick = {},
                                    onQuickOpenClick = {},
                                    onAddLinkClick = {},
                                    onSettingsClick = {},
                                    onToggleViewMode = {},
                                    onRefresh = {},
                                    onCompleteOnboarding = {},
                                    onToggleRead = {},
                                    onArchive = {},
                                    onDelete = {}
                                )
                                DockedNavDestination.COLLECTIONS -> CollectionsScreen(
                                    uiState = CollectionsUiState(
                                        isLoading = false,
                                        collections = collections,
                                        viewMode = collectionsViewMode
                                    ),
                                    onCollectionClick = {},
                                    onOpenCreateDialog = {},
                                    onCloseCreateDialog = {},
                                    onCreateCollection = {},
                                    onOpenRenameDialog = {},
                                    onCloseRenameDialog = {},
                                    onRenameCollection = { _, _ -> },
                                    onOpenDeleteDialog = {},
                                    onCloseDeleteDialog = {},
                                    onDeleteCollection = {},
                                    onAddLinkClick = {},
                                    onToggleViewMode = {
                                        collectionsViewMode = if (collectionsViewMode == CollectionsViewMode.GRID) {
                                            CollectionsViewMode.LIST
                                        } else {
                                            CollectionsViewMode.GRID
                                        }
                                    }
                                )
                                else -> Unit
                            }
                        }
                        LaterboxDockedBottomBar(
                            currentDestination = activeTab,
                            onDestinationSelected = { activeTab = it },
                            downloadsBadgeCount = 1
                        )
                    }
                }
            }
        }

        assertTrue(observedReducedMotion)
        composeTestRule.onNodeWithTag("home_quick_save_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        composeTestRule.runOnIdle { activeTab = DockedNavDestination.INBOX }
        composeTestRule.onNodeWithTag("inbox_scope_segmented_control").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unread (2)").assertIsDisplayed()

        composeTestRule.runOnIdle { activeTab = DockedNavDestination.COLLECTIONS }
        composeTestRule.onNodeWithTag("collections_grid").assertIsDisplayed()
        composeTestRule.onNodeWithTag("collections_new_collection_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeTestRule.onNodeWithTag("collections_view_mode_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeTestRule.onNodeWithTag("collections_list").assertIsDisplayed()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
    fun pixel_darkTheme_watchDetailAssistantOnboardingAndReminder_auditAccessibility() {
        var stage by mutableStateOf(0)
        val downloadsVm = DownloadsViewModel(mediaRepository = AuditFakeMediaRepository())
        var watchSegment by mutableStateOf(WatchTabSegment.WATCHLIST)

        composeTestRule.setContent {
            LaterboxTheme(darkTheme = true, fontScale = 1.5f) {
                CompositionLocalProvider(LocalLaterboxBottomChromePadding provides 84.dp) {
                    when (stage) {
                        0 -> Column(modifier = Modifier.fillMaxSize()) {
                            Box(modifier = Modifier.weight(1f)) {
                                WatchContainerScreen(
                                    selectedSegment = watchSegment,
                                    onSelectSegment = { watchSegment = it },
                                    moviesUiState = MoviesHomeUiState(
                                        isLoading = false,
                                        feed = MoviesHomeFeed(),
                                        watchlist = listOf(
                                            MovieTitleSummary(
                                                id = "w1",
                                                providerId = "moviebox",
                                                kind = MediaKind.MOVIE,
                                                title = "Arrival",
                                                releaseYear = 2016,
                                                sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                                            )
                                        )
                                    ),
                                    downloadsViewModel = downloadsVm,
                                    activeDownloadsCount = 1,
                                    unreadNotificationsCount = 0,
                                    assistantEnabled = true,
                                    onAssistantClick = {},
                                    onNotificationsClick = {},
                                    onSettingsClick = {},
                                    onOpenViewingHistory = {},
                                    onRefreshMovies = {},
                                    onOpenCatalogue = { _, _ -> },
                                    onOpenCatalogueWithSort = { _, _, _, _ -> },
                                    onOpenDetail = { _, _ -> },
                                    onOpenPlayer = { _, _, _, _ -> },
                                    onToggleWatchlist = {},
                                    onToggleSampleFixtures = {},
                                    onSaveMovieBoxBaseUrl = {},
                                    onSearchQueryChange = {},
                                    onSearchFocusChange = {},
                                    onSubmitSearch = {},
                                    onClearSearch = {},
                                    onClearSearchHistory = {},
                                    onSelectKind = {},
                                    onSelectGenre = {},
                                    onSelectCountry = {},
                                    onSelectShortcut = {},
                                    onSelectSort = {},
                                    onResetFilters = {},
                                    onLoadMoreFiltered = {},
                                    onSelectLanguage = {},
                                    onSelectYear = {},
                                    onSelectRuntimeBucket = {},
                                    onRerollSurprise = {},
                                    onMarkWatched = {},
                                    onMarkUnwatched = {},
                                    onHideTitle = {},
                                    onAddToCollection = { _, _ -> },
                                    onCreateAndAddToCollection = { _, _ -> },
                                    observeMemberCollectionIds = null,
                                    onToggleCollectionMembership = null,
                                    onRestartContinueWatching = {},
                                    onRemoveContinueWatching = {},
                                    onMarkContinueWatchingWatched = {},
                                    onRemoveRecentlyViewed = {},
                                    onOpenCollection = { _, _ -> },
                                    onClearActionFeedback = {},
                                    remoteConfig = RemoteConfigSnapshot.default(),
                                    recommendationsEnabled = true,
                                    dismissedAnnouncementIds = emptySet(),
                                    onRemoteAction = {},
                                    onDismissRemoteAnnouncement = {},
                                    onRecordCardExposure = {},
                                    onRecordRecommendationClick = { _, _ -> },
                                    onSetTitleReaction = { _, _ -> },
                                    onSetHistoryTitleReaction = { _, _ -> },
                                    onDismissCloudPersonalizationBanner = {},
                                    onOpenPersonalizationPrivacySettings = {},
                                    onOptOutCloudPersonalization = {},
                                    continueWatchingStateFlow = null,
                                    heroCarouselStateFlow = null,
                                    catalogueRowsStateFlow = null,
                                    onOpenLinkDetail = {},
                                    onOpenVideoAsset = null,
                                    onOpenSeries = {},
                                    playbackPreferences = PlayerPlaybackPreferences(),
                                    onSubtitleStyleChange = { _: SubtitleStyleConfig -> }
                                )
                            }
                            LaterboxDockedBottomBar(
                                currentDestination = DockedNavDestination.WATCH,
                                onDestinationSelected = {},
                                downloadsBadgeCount = 1
                            )
                        }
                        1 -> MovieDetailScreen(
                            uiState = MovieDetailUiState(
                                isLoading = false,
                                details = MediaDetails(
                                    summary = MovieTitleSummary(
                                        id = "m42",
                                        providerId = "moviebox",
                                        kind = MediaKind.TV_SERIES,
                                        title = "Andor",
                                        releaseYear = 2022,
                                        rating = 8.4,
                                        genres = listOf("Sci-Fi"),
                                        sourceBadge = DataSourceBadge.LIVE_MOVIEBOX
                                    ),
                                    fullDescription = "Rebellion chronicle."
                                ),
                                playbackResolution = PlaybackResolution.Unavailable("none", "No streams", "moviebox")
                            ),
                            onBackClick = {},
                            onRetry = {},
                            onToggleWatchlist = {},
                            onPlayClick = { _, _ -> },
                            onSelectSeason = {},
                            onOpenRelated = { _, _ -> },
                            onOpenExternalUrl = {},
                            onAskAssistant = {}
                        )
                        2 -> ChatScreen(
                            uiState = ChatUiState(
                                assistantEnabled = true,
                                aiDisclosureAccepted = true,
                                attachedContext = AssistantContextPayload(
                                    kind = AssistantContextKind.COLLECTION,
                                    title = "Design Systems",
                                    targetId = "7"
                                )
                            ),
                            onMenuClick = null,
                            onBackClick = {},
                            onNewChatClick = {},
                            onAcceptAiDisclosure = {},
                            onOpenAiSettings = {},
                            onComposerTextChange = {},
                            onSendMessage = {},
                            onStopStreaming = {},
                            onRetryMessage = {},
                            onQuickPromptClick = {},
                            onActionClick = {},
                            onConfirmMutatingAction = {},
                            onDismissMutatingAction = {},
                            onDismissNotice = {},
                            onClearAttachedContext = {}
                        )
                        3 -> OnboardingSheet(
                            onDismiss = {},
                            onCompleteOnboardingWithOptions = { _, _ -> }
                        )
                        4 -> CustomReminderPickerDialog(
                            initialTimestamp = null,
                            contextType = ReminderContext.LINK,
                            itemTitle = "Android Baseline Verification",
                            onDismissRequest = {},
                            onConfirm = {}
                        )
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("watch_container_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("watchlist_viewing_history_entry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        composeTestRule.runOnIdle { stage = 1 }
        composeTestRule.onNodeWithTag("detail_ask_assistant_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        composeTestRule.runOnIdle { stage = 2 }
        composeTestRule.onNodeWithText("ASKING ABOUT COLLECTION").assertIsDisplayed()
        composeTestRule.onNodeWithText("Summarize what's in this shelf").assertIsDisplayed()

        composeTestRule.runOnIdle { stage = 3 }
        composeTestRule.onNodeWithTag("onboarding_welcome_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Start exploring").assertIsDisplayed()

        composeTestRule.runOnIdle { stage = 4 }
        composeTestRule.onNodeWithTag("reminder_notification_preview").assertIsDisplayed()
        composeTestRule.onNodeWithText("Android Baseline Verification").assertIsDisplayed()
    }
}
