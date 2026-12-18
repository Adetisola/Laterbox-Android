package com.laterbox.app.ui.navigation

import androidx.compose.foundation.background

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.ui.util.SaveFeedbackHelper
import com.laterbox.app.ui.components.LaterboxShapeTokens
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.laterbox.app.update.AppUpdateDialog
import com.laterbox.app.update.GitHubUpdateChecker
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.laterbox.app.ai.ChatAction
import com.laterbox.app.data.preferences.CardTapAction
import com.laterbox.app.data.reader.ArticleContentExtractor
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.media.domain.model.DownloadState
import com.laterbox.app.media.ui.downloads.DownloadsTab
import com.laterbox.app.ui.AppViewModelProvider
import com.laterbox.app.ui.chat.ChatScreen
import com.laterbox.app.ui.chat.ChatViewModel
import com.laterbox.app.ui.collections.CollectionDetailScreen
import com.laterbox.app.ui.collections.CollectionDetailViewModel
import com.laterbox.app.ui.collections.CollectionsScreen
import com.laterbox.app.ui.collections.CollectionsViewModel
import com.laterbox.app.ai.speech.SpeechStatus
import com.laterbox.app.ui.components.DockedContextualAction
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.appendDictatedTranscript
import com.laterbox.app.ui.components.LaterboxPersistentSidePanel
import com.laterbox.app.ui.components.sectionForRoute
import com.laterbox.app.ui.home.HomeScreen
import com.laterbox.app.ui.home.HomeViewModel
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxTabScope
import com.laterbox.app.ui.inbox.InboxViewModel
import com.laterbox.app.ui.onboarding.OnboardingSheet
import com.laterbox.app.ui.reader.ArticleReaderUiState
import com.laterbox.app.ui.settings.SettingsScreen
import com.laterbox.app.ui.settings.SettingsViewModel
import com.laterbox.app.ui.sheets.DetailSheetTab
import com.laterbox.app.ui.sheets.SaveLinkBottomSheet
import com.laterbox.app.ui.sheets.SaveLinkViewModel
import com.laterbox.app.ui.sheets.SavedItemDetailSheet
import com.laterbox.app.ui.sheets.SavedItemDetailViewModel
import com.laterbox.app.ui.sheets.isReaderEligible
import com.laterbox.app.ui.theme.LaterboxMotion
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.LocalLaterboxBottomChromePadding
import com.laterbox.app.ui.theme.rememberReducedMotion
import com.laterbox.app.ui.util.BrowserLauncher
import com.laterbox.app.ui.util.rememberLaterboxHaptics
import com.laterbox.app.LaterboxApplication
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaterboxApp(
    modifier: Modifier = Modifier,
    initialOpenLinkId: Long? = null,
    onClearOpenLinkId: () -> Unit = {},
    initialOpenDestination: Pair<String, String?>? = null,
    onClearOpenDestination: () -> Unit = {},
    onRouteChanged: ((String) -> Unit)? = null
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val colors = LaterboxTheme.colors
    val haptics = rememberLaterboxHaptics()
    val reducedMotion = rememberReducedMotion()

    // Root-shell ViewModels only; screen/sheet ViewModels are scoped to their destinations/overlays.
    val rootViewModelStoreOwner = checkNotNull(androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner.current)
    val homeViewModel: HomeViewModel = viewModel(factory = AppViewModelProvider.Factory)
    val inboxViewModel: InboxViewModel = viewModel(factory = AppViewModelProvider.Factory)
    val settingsViewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory)
    val downloadsViewModel: com.laterbox.app.media.ui.downloads.DownloadsViewModel = viewModel(factory = AppViewModelProvider.Factory)
    val chatViewModel: ChatViewModel = viewModel(factory = AppViewModelProvider.Factory)
    // Defer YouTubeTranscriptViewModel (+ extractor/exportManager) until the user actually invokes transcript extraction.
    var hasActivatedTranscriptSheet by rememberSaveable { mutableStateOf(false) }
    var pendingTranscriptRequest by remember { mutableStateOf<Pair<String?, Boolean>?>(null) }

    // Resolve top-level cold-start destination directly so deep-linked or shortcut launches
    // (e.g. Watch, Inbox, Downloads) land directly on the requested tab without composing Home first.
    val initialStartDestination = remember {
        when (initialOpenDestination?.first) {
            "inbox", LaterboxDestination.Inbox.route,
            "archive", LaterboxDestination.Archive.route -> LaterboxDestination.Inbox.route
            "movies", LaterboxDestination.Movies.route -> LaterboxDestination.Movies.route
            "downloads", LaterboxDestination.Downloads.route -> LaterboxDestination.Downloads.route
            else -> LaterboxDestination.Home.route
        }
    }

    // Current route & shared state observation
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    LaunchedEffect(currentRoute) {
        currentRoute?.let { onRouteChanged?.invoke(it) }
    }
    val preferences by settingsViewModel.preferences.collectAsStateWithLifecycle()
    val remoteConfigManager = remember(context) {
        (context.applicationContext as? LaterboxApplication)?.container?.remoteConfigManager
    }
    val remoteConfigState by (
        remoteConfigManager?.state ?: remember {
            kotlinx.coroutines.flow.MutableStateFlow(com.laterbox.app.remoteconfig.RemoteConfigState())
        }
        ).collectAsState()
    val dismissedAnnouncementIds by (
        remoteConfigManager?.dismissedAnnouncementIds ?: remember {
            kotlinx.coroutines.flow.MutableStateFlow(emptySet())
        }
        ).collectAsState()
    val remoteConfig = remoteConfigState.activeConfig
    val versionGate = remember(context) {
        (context.applicationContext as? LaterboxApplication)?.container?.versionGate
    }
    val appContainer = remember(context) {
        (context.applicationContext as? LaterboxApplication)?.container
    }
    val internalDebugTools = appContainer?.internalDebugTools
    LaunchedEffect(internalDebugTools) {
        internalDebugTools?.probeStagingIfNeeded()
    }
    val toastController = remember(context) {
        appContainer?.toastController
            ?: com.laterbox.app.ui.components.LaterboxToastController(coroutineScope)
    }
    val activeToasts by toastController.toasts.collectAsState()
    val serverVersionBlockState by (
        versionGate?.serverBlockState ?: remember {
            kotlinx.coroutines.flow.MutableStateFlow<com.laterbox.app.remoteconfig.VersionEnforcementBlockState?>(null)
        }
        ).collectAsState()
    var sessionDismissedRecommendedUpdate by rememberSaveable(
        remoteConfig.versionPolicy.recommendedVersionCode
    ) { mutableStateOf(false) }
    val adaptiveUpdatePrompt = remember(
        remoteConfig.versionPolicy,
        serverVersionBlockState,
        sessionDismissedRecommendedUpdate,
    ) {
        com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.resolveAdaptiveUpdatePrompt(
            versionPolicy = remoteConfig.versionPolicy,
            currentVersionCode = com.laterbox.app.BuildConfig.VERSION_CODE,
            dismissedInSession = sessionDismissedRecommendedUpdate,
            serverBlock = serverVersionBlockState,
        )
    }
    val moviesTvEnabled = remoteConfig.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_MOVIES_TV)
    val recommendationsEnabled = remoteConfig.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_MOVIES_RECOMMENDATIONS)
    val introSkipEnabled = remoteConfig.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_PLAYER_INTRO_SKIP)
    val effectiveAssistantEnabled = preferences.assistantEnabled &&
        !remoteConfig.maintenance.isOnlineServicesPaused &&
        remoteConfig.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_AI_ASSISTANT)

    var downloadsParentTab by rememberSaveable {
        mutableStateOf(DockedNavDestination.WATCH)
    }
    var watchHasNewEpisodes by rememberSaveable { mutableStateOf(false) }

    val handleRemoteAction: (String) -> Unit = { destination ->
        val clean = destination.trim()
        when (clean) {
            "home" -> navController.navigate(LaterboxDestination.Home.route) {
                popUpTo(LaterboxDestination.Home.route) { inclusive = true }
                launchSingleTop = true
            }
            "inbox" -> {
                inboxViewModel.onSelectTabScope(InboxTabScope.ALL)
                navController.navigate(LaterboxDestination.Inbox.route) {
                    popUpTo(LaterboxDestination.Home.route)
                    launchSingleTop = true
                }
            }
            "collections" -> navController.navigate(LaterboxDestination.Collections.route) {
                popUpTo(LaterboxDestination.Home.route)
                launchSingleTop = true
            }
            "movies" -> if (moviesTvEnabled) {
                navController.navigate(LaterboxDestination.Movies.route) {
                    popUpTo(LaterboxDestination.Home.route)
                    launchSingleTop = true
                }
            }
            "downloads" -> {
                downloadsParentTab = DockedNavDestination.WATCH
                navController.navigate(LaterboxDestination.Downloads.route) {
                    popUpTo(LaterboxDestination.Home.route)
                    launchSingleTop = true
                }
            }
            "archive" -> {
                inboxViewModel.onSelectTabScope(InboxTabScope.ARCHIVE)
                navController.navigate(LaterboxDestination.Inbox.route) {
                    popUpTo(LaterboxDestination.Home.route)
                    launchSingleTop = true
                }
            }
            "assistant" -> if (effectiveAssistantEnabled) {
                navController.navigate(LaterboxDestination.Chat.createRoute()) {
                    launchSingleTop = true
                }
            }
            "settings" -> navController.navigate(LaterboxDestination.Settings.route) {
                launchSingleTop = true
            }
            else -> if (clean.startsWith("https://", ignoreCase = true)) {
                BrowserLauncher.openUrl(context, clean, colors)
            }
        }
    }

    // Narrow root-level state slices so Home, Inbox, and Chat emissions never recompose the entire navigation shell.
    val unreadNotificationCountFlow = remember(homeViewModel) {
        homeViewModel.uiState
            .map { it.unreadNotificationCount }
            .distinctUntilChanged()
    }
    val unreadNotificationCount by unreadNotificationCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val shouldShowFirstLaunchWelcomeFlow = remember(homeViewModel) {
        homeViewModel.uiState
            .map { !it.isLoading && it.shouldShowWelcomeSheet }
            .distinctUntilChanged()
    }
    val shouldShowFirstLaunchWelcome by shouldShowFirstLaunchWelcomeFlow.collectAsStateWithLifecycle(initialValue = false)
    val hasCompletedOnboardingFlow = remember(homeViewModel) {
        homeViewModel.uiState
            .map { it.hasCompletedOnboarding }
            .distinctUntilChanged()
    }
    val hasCompletedOnboarding by hasCompletedOnboardingFlow.collectAsStateWithLifecycle(initialValue = true)
    val isInboxSelectionModeFlow = remember(inboxViewModel) {
        inboxViewModel.uiState
            .map { it.isSelectionMode }
            .distinctUntilChanged()
    }
    val isInboxSelectionMode by isInboxSelectionModeFlow.collectAsStateWithLifecycle(initialValue = false)
    // Observe lightweight dedicated dock-badge flows instead of downloadsViewModel.uiState
    // so cold startup never triggers asset filtering, storage aggregation, or inspection JSON parsing.
    val activeDownloadsCount by downloadsViewModel.activeDownloadsCount.collectAsStateWithLifecycle()
    val hasDownloadedNewEpisodes by downloadsViewModel.hasNewEpisodes.collectAsStateWithLifecycle()
    val accountSessionState by settingsViewModel.accountSessionState.collectAsStateWithLifecycle()

    // Hoisted nav-scoped list/grid states & bottom chrome measurement so scroll & insets survive navigation
    val homeListState = rememberLazyListState()
    val inboxListState = rememberLazyListState()
    val collectionsGridState = rememberLazyGridState()
    val downloadsListState = rememberLazyListState()
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val moviesHomePrefetchStrategy = remember {
        androidx.compose.foundation.lazy.LazyListPrefetchStrategy(nestedPrefetchItemCount = 1)
    }
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val moviesHomeListState = rememberLazyListState(prefetchStrategy = moviesHomePrefetchStrategy)
    val moviesFilteredListState = rememberLazyListState()
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    var bottomChromeHeightPx by remember { mutableIntStateOf(0) }
    var showStarterGuideSheet by rememberSaveable { mutableStateOf(false) }

    val openAssistantWithContext: (com.laterbox.app.ai.AssistantContextPayload?) -> Unit = { ctxPayload ->
        haptics.tick()
        chatViewModel.attachContext(ctxPayload, prefillDraft = false)
        navController.navigate(LaterboxDestination.Chat.createRoute()) {
            launchSingleTop = true
        }
    }

    var pendingAudioConsentTarget by remember { mutableStateOf<String?>(null) }
    var pendingPermissionTarget by remember { mutableStateOf<String?>(null) }

    val analyticsTracker = remember(context) {
        (context.applicationContext as? LaterboxApplication)?.container?.analyticsTracker
    }
    val foregroundEpoch by (
        analyticsTracker?.foregroundEpoch ?: remember { kotlinx.coroutines.flow.MutableStateFlow(0) }
        ).collectAsState()

    LaunchedEffect(currentRoute, foregroundEpoch) {
        pendingAudioConsentTarget = null
        analyticsTracker?.trackScreenRoute(currentRoute)
    }

    LaunchedEffect(moviesTvEnabled, currentRoute) {
        if (!moviesTvEnabled && currentRoute != null && currentRoute.startsWith("movies")) {
            navController.navigate(LaterboxDestination.Home.route) {
                popUpTo(LaterboxDestination.Home.route) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    val startTargetDictation: (String) -> Unit = { _ ->
        chatViewModel.startDictationIntoChatDraft()
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val target = pendingPermissionTarget
        pendingPermissionTarget = null
        if (granted && target != null) {
            startTargetDictation(target)
        } else if (!granted) {
            val activity = context as? Activity
            val permanentlyDenied = activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
            coroutineScope.launch {
                val goSettings = toastController.showAndAwaitAction(
                    message = "Microphone permission is needed for voice input.",
                    variant = com.laterbox.app.ui.components.LaterboxToastVariant.WARNING,
                    actionLabel = if (permanentlyDenied) "Settings" else null
                )
                if (goSettings) {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    runCatching { context.startActivity(intent) }
                }
            }
        }
    }

    val beginDictationFor: (String) -> Unit = { target ->
        haptics.tick()
        if (!preferences.audioTranscriptionConsentAccepted) {
            pendingAudioConsentTarget = target
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startTargetDictation(target)
        } else {
            pendingPermissionTarget = target
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val acceptAudioConsentAndStart: () -> Unit = {
        val target = pendingAudioConsentTarget
        pendingAudioConsentTarget = null
        chatViewModel.acceptAudioConsent()
        if (target != null) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startTargetDictation(target)
            } else {
                pendingPermissionTarget = target
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    // Cancel active microphone capture ONLY if the host pauses/disposes while recording/listening
    // (reads StateFlow.value directly so speech level/transcript ticks never recompose the root nav shell).
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        onPauseOrDispose {
            val status = chatViewModel.speechState.value.status
            if (status == SpeechStatus.RECORDING ||
                status == SpeechStatus.TRANSCRIBING_FALLBACK
            ) {
                chatViewModel.cancelDictation()
            }
        }
    }

    // Modal sheet states
    var showSaveSheet by remember { mutableStateOf(false) }
    var pendingSaveReset by remember { mutableStateOf(false) }
    var createCollectionRequestNonce by remember { mutableIntStateOf(0) }
    var selectedLinkForDetails by remember { mutableStateOf<SavedLink?>(null) }
    var detailSheetInitialTab by remember { mutableStateOf(DetailSheetTab.DETAILS) }
    var detailSheetSessionNonce by remember { mutableIntStateOf(0) }
    var detailSheetActiveTab by remember { mutableStateOf(DetailSheetTab.DETAILS) }
    var hasEnteredReaderInSession by remember { mutableStateOf(false) }
    var readerMetricRecordedInSession by remember { mutableStateOf(false) }
    var readerUiState by remember { mutableStateOf<ArticleReaderUiState>(ArticleReaderUiState.Loading) }
    var readerRefreshNonce by remember { mutableIntStateOf(0) }
    var activeViewerAsset by remember { mutableStateOf<com.laterbox.app.media.domain.model.MediaAsset?>(null) }
    val saveSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val detailSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val openUnifiedDetailSheet: (SavedLink, DetailSheetTab) -> Unit = { link, requestedTab ->
        val effectiveTab = if (requestedTab == DetailSheetTab.READER && link.isReaderEligible()) {
            DetailSheetTab.READER
        } else {
            DetailSheetTab.DETAILS
        }
        detailSheetSessionNonce += 1
        detailSheetInitialTab = effectiveTab
        detailSheetActiveTab = effectiveTab
        readerRefreshNonce = 0
        readerUiState = ArticleReaderUiState.Loading
        hasEnteredReaderInSession = (effectiveTab == DetailSheetTab.READER)
        readerMetricRecordedInSession = false
        selectedLinkForDetails = link
    }

    LaunchedEffect(selectedLinkForDetails?.id, hasEnteredReaderInSession, readerRefreshNonce) {
        val link = selectedLinkForDetails ?: return@LaunchedEffect
        if (!hasEnteredReaderInSession || !link.isReaderEligible()) return@LaunchedEffect
        readerUiState = ArticleReaderUiState.Loading
        val result = ArticleContentExtractor.fetchOrLoadCached(
            url = link.originalUrl,
            cacheDir = context.cacheDir,
            forceRefresh = readerRefreshNonce > 0,
            allowNetwork = !remoteConfig.maintenance.isOnlineServicesPaused,
        )
        readerUiState = result.fold(
            onSuccess = { article -> ArticleReaderUiState.Loaded(article) },
            onFailure = { error ->
                ArticleReaderUiState.Error(
                    error.message?.takeIf { it.isNotBlank() }
                        ?: "Could not extract a clean article view for this page."
                )
            }
        )
    }

    LaunchedEffect(selectedLinkForDetails?.id, detailSheetActiveTab, detailSheetSessionNonce) {
        val link = selectedLinkForDetails ?: return@LaunchedEffect
        if (detailSheetActiveTab == DetailSheetTab.READER && !readerMetricRecordedInSession && link.isReaderEligible()) {
            readerMetricRecordedInSession = true
            inboxViewModel.onLinkOpened(link.id)
            (context.applicationContext as? LaterboxApplication)
                ?.container
                ?.userPreferencesRepository
                ?.incrementReaderOpens()
        }
    }

    LaunchedEffect(initialOpenLinkId) {
        val targetId = initialOpenLinkId ?: return@LaunchedEffect
        val app = context.applicationContext as? LaterboxApplication
        try {
            val link = app?.container?.linkRepository?.getLinkById(targetId)?.first()
            if (link != null) {
                openUnifiedDetailSheet(link, DetailSheetTab.DETAILS)
            }
        } catch (_: Exception) {}
        onClearOpenLinkId()
    }

    LaunchedEffect(initialOpenDestination) {
        val (dest, prompt) = initialOpenDestination ?: return@LaunchedEffect
        androidx.tracing.Trace.beginSection("Laterbox.DeepLinkResolve")
        try {
            val activeRoute = navController.currentBackStackEntry?.destination?.route
            when {
                dest == "home" || dest == LaterboxDestination.Home.route -> {
                    if (activeRoute != LaterboxDestination.Home.route) {
                        navController.navigate(LaterboxDestination.Home.route) {
                            popUpTo(navController.graph.startDestinationId) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                }
                dest == "inbox" || dest == LaterboxDestination.Inbox.route -> {
                    inboxViewModel.onSelectTabScope(InboxTabScope.ALL)
                    if (activeRoute != LaterboxDestination.Inbox.route) {
                        navController.navigate(LaterboxDestination.Inbox.route) {
                            popUpTo(navController.graph.startDestinationId)
                            launchSingleTop = true
                        }
                    }
                }
                dest == "archive" || dest == LaterboxDestination.Archive.route -> {
                    inboxViewModel.onSelectTabScope(InboxTabScope.ARCHIVE)
                    if (activeRoute != LaterboxDestination.Inbox.route) {
                        navController.navigate(LaterboxDestination.Inbox.route) {
                            popUpTo(navController.graph.startDestinationId)
                            launchSingleTop = true
                        }
                    }
                }
                dest == "downloads" || dest == LaterboxDestination.Downloads.route -> {
                    downloadsViewModel.onTabSelected(DownloadsTab.QUEUE)
                    downloadsParentTab = DockedNavDestination.WATCH
                    if (activeRoute != LaterboxDestination.Downloads.route) {
                        navController.navigate(LaterboxDestination.Downloads.route) {
                            popUpTo(navController.graph.startDestinationId)
                            launchSingleTop = true
                        }
                    }
                }
                dest == "chat" || dest == LaterboxDestination.Chat.BASE_ROUTE -> {
                    navController.navigate(LaterboxDestination.Chat.createRoute(initialPrompt = prompt))
                }
                dest == "movies" || dest == LaterboxDestination.Movies.route -> {
                    if (activeRoute != LaterboxDestination.Movies.route) {
                        navController.navigate(LaterboxDestination.Movies.route) {
                            popUpTo(navController.graph.startDestinationId)
                            launchSingleTop = true
                        }
                    }
                }
                dest.startsWith("movies/detail/") -> {
                    navController.navigate(dest) { launchSingleTop = true }
                }
                dest.startsWith("settings") -> {
                    navController.navigate(dest) { launchSingleTop = true }
                }
            }
            onClearOpenDestination()
        } finally {
            androidx.tracing.Trace.endSection()
        }
    }

    val handleOpenLink: (SavedLink) -> Unit = { link ->
        haptics.tick()
        BrowserLauncher.openUrl(context, link.originalUrl, colors)
        inboxViewModel.onLinkOpened(link.id)
    }

    val handleCardTap: (SavedLink) -> Unit = { link ->
        when (preferences.defaultCardTapAction) {
            CardTapAction.EXTERNAL_BROWSER -> handleOpenLink(link)
            CardTapAction.IN_APP_READER -> {
                haptics.tick()
                val initialTab = if (link.isReaderEligible()) DetailSheetTab.READER else DetailSheetTab.DETAILS
                openUnifiedDetailSheet(link, initialTab)
            }
            CardTapAction.DETAIL_HUB -> openUnifiedDetailSheet(link, DetailSheetTab.DETAILS)
        }
    }

    val festiveDebugOverride by com.laterbox.app.festive.FestiveSimulationController.overrideState
        .collectAsStateWithLifecycle()
    val isFestiveRuntimeNeeded = remoteConfig.festiveExperience.enabled || festiveDebugOverride != null
    val festiveDismissalStore = appContainer?.festiveDismissalStore
    val festiveDismissalFlow = remember(festiveDismissalStore, isFestiveRuntimeNeeded) {
        if (isFestiveRuntimeNeeded && festiveDismissalStore != null) {
            festiveDismissalStore.snapshot
        } else {
            kotlinx.coroutines.flow.flowOf(com.laterbox.app.festive.FestiveDismissalSnapshot())
        }
    }
    val festiveDismissalSnapshot by festiveDismissalFlow.collectAsStateWithLifecycle(
        initialValue = com.laterbox.app.festive.FestiveDismissalSnapshot()
    )
    val festiveRuntime = com.laterbox.app.festive.rememberFestiveShellRuntime(
        remoteConfig = remoteConfig.festiveExperience,
        dismissalSnapshot = festiveDismissalSnapshot,
        debugOverride = festiveDebugOverride,
    )
    val festiveState = festiveRuntime.experienceState
    val isFestivePrimaryDestination = currentRoute in setOf(
        LaterboxDestination.Home.route,
        LaterboxDestination.Inbox.route,
        LaterboxDestination.Movies.route,
        LaterboxDestination.Downloads.route,
        LaterboxDestination.Profile.route,
    ) && !shouldShowFirstLaunchWelcome

    androidx.compose.runtime.CompositionLocalProvider(
        com.laterbox.app.ui.components.LocalLaterboxToastController provides toastController,
        com.laterbox.app.festive.LocalFestiveExperienceState provides festiveState,
        com.laterbox.app.festive.LocalFestiveCountdownState provides festiveRuntime.countdownTextState,
        com.laterbox.app.festive.LocalFestiveSurfaceActive provides isFestivePrimaryDestination,
        com.laterbox.app.festive.LocalFestiveHeaderRotationStep provides festiveRuntime.headerRotationStep,
    ) {
        BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWideTablet = maxWidth >= 840.dp
        val currentSection = sectionForRoute(currentRoute)
        val topLevelBottomBarRoutes = remember {
            setOf(
                LaterboxDestination.Home.route,
                LaterboxDestination.Inbox.route,
                LaterboxDestination.Profile.route,
                LaterboxDestination.Movies.route,
                LaterboxDestination.Downloads.route,
                LaterboxDestination.MoviesWatchlist.route,
                LaterboxDestination.Archive.route
            )
        }
        val scrollToTopByRoute = remember(topLevelBottomBarRoutes) {
            topLevelBottomBarRoutes.associateWith {
                kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
            }
        }
        val isLocalVideoViewerActive = activeViewerAsset?.mediaType == com.laterbox.app.media.domain.model.MediaType.VIDEO

        val scrollToProfileCollections = remember {
            kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        }
        val navigateTopLevel: (String) -> Unit = { route ->
            haptics.tick()
            if (route == currentRoute && route in topLevelBottomBarRoutes) {
                scrollToTopByRoute[route]?.tryEmit(Unit)
            } else {
                navController.navigate(route) {
                    popUpTo(navController.graph.startDestinationId) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }
        val navigateToProfileCollections: () -> Unit = {
            if (currentRoute == LaterboxDestination.Profile.route) {
                scrollToProfileCollections.tryEmit(Unit)
            } else {
                navigateTopLevel(LaterboxDestination.Profile.route)
                scrollToProfileCollections.tryEmit(Unit)
            }
        }

        val handleNewChat: () -> Unit = {
            haptics.tick()
            chatViewModel.startNewChat()
            navController.navigate(LaterboxDestination.Chat.createRoute()) {
                launchSingleTop = true
            }
        }

        val handleOpenConversation: (com.laterbox.app.data.local.entity.ChatConversationEntity) -> Unit = { conv ->
            haptics.tick()
            chatViewModel.selectConversation(conv.id)
            navController.navigate(LaterboxDestination.Chat.createRoute(conversationId = conv.id)) {
                launchSingleTop = true
            }
        }

        // Drawer retired on phones; wide tablets use LaterboxPersistentSidePanel so menu button is absent everywhere.
        val openMenuHandler: (() -> Unit)? = null

        val mainContent: @Composable () -> Unit = {
            val density = LocalDensity.current
            val hasActiveMiniPlayerFlow = remember {
                com.laterbox.app.movies.playback.LaterboxPlaybackBridge.miniPlayerState
                    .map { it != null }
                    .distinctUntilChanged()
            }
            val hasActiveMiniPlayer by hasActiveMiniPlayerFlow.collectAsStateWithLifecycle(
                initialValue = false
            )
            val isImmersivePlayerRoute = currentRoute == LaterboxDestination.MoviePlayer.route || isLocalVideoViewerActive
            val isImeVisible = WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
            val navBarBottomDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
            val showHandsetBottomBar = !isWideTablet &&
                !isImmersivePlayerRoute &&
                currentRoute in topLevelBottomBarRoutes &&
                !(isInboxSelectionMode && currentRoute == LaterboxDestination.Inbox.route)

            LaunchedEffect(showHandsetBottomBar) {
                if (!showHandsetBottomBar) bottomBarHeightPx = 0
            }

            val measuredChromeDp = if (bottomChromeHeightPx > 0) {
                with(density) { bottomChromeHeightPx.toDp() }
            } else if (!isImmersivePlayerRoute) {
                navBarBottomDp
            } else {
                0.dp
            }

            @OptIn(ExperimentalComposeUiApi::class)
            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { testTagsAsResourceId = true },
                containerColor = colors.backgroundPrimary,
                contentWindowInsets = if (isImmersivePlayerRoute) WindowInsets(0, 0, 0, 0) else WindowInsets.statusBars
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = if (isImmersivePlayerRoute) 0.dp else innerPadding.calculateTopPadding())
                ) {
                    if (!isImmersivePlayerRoute) {
                        internalDebugTools?.PersistentEnvironmentBar(
                            onOpenDeveloperTools = {
                                navController.navigate(LaterboxDestination.SettingsDeveloperTools.route) {
                                    launchSingleTop = true
                                }
                            },
                        )
                    }
                    if (!isImmersivePlayerRoute && remoteConfig.maintenance.shouldShowStatusStrip) {
                        com.laterbox.app.remoteconfig.RemoteMaintenanceStatusStrip(
                            maintenance = remoteConfig.maintenance,
                            reducedMotion = reducedMotion,
                        )
                    }
                    val chromeHazeState = com.laterbox.app.ui.components.rememberLaterboxHazeState()
                    var isAssistantHudExpanded by rememberSaveable { mutableStateOf(false) }

                    // Root-scoped Assistant UI action executor, pending-dispatch collector, and TTS
                    // error collector so approving actions or playing TTS from FloatingAssistantHud
                    // works identically on every destination (without requiring ChatScreen mounted).
                    val executeReadOnlyUiAction: (ChatAction, (Boolean, String) -> Unit) -> Unit = { action, onResult ->
                        val reportAndCollapseIfNavigated: (Boolean, String, Boolean) -> Unit = { executed, detail, collapseHud ->
                            if (executed && collapseHud) {
                                isAssistantHudExpanded = false
                            }
                            onResult(executed, detail)
                        }
                        when (action) {
                            is ChatAction.SearchLinks -> {
                                inboxViewModel.onSearchQueryChange(action.query)
                                navigateTopLevel(LaterboxDestination.Inbox.route)
                                reportAndCollapseIfNavigated(true, "Filtered saved links for \"${action.query}\"", true)
                            }
                            is ChatAction.OpenLinkDetail -> {
                                coroutineScope.launch {
                                    val app = context.applicationContext as? LaterboxApplication
                                    val link = try {
                                        app?.container?.linkRepository?.getLinkById(action.linkId)?.first()
                                    } catch (_: Exception) { null }
                                    if (link != null) {
                                        openUnifiedDetailSheet(link, DetailSheetTab.DETAILS)
                                        reportAndCollapseIfNavigated(true, "Opened details for \"${link.title}\"", true)
                                    } else {
                                        toastController.showWarning("Saved link is no longer in your library.")
                                        reportAndCollapseIfNavigated(false, "Saved link is no longer in your library.", false)
                                    }
                                }
                            }
                            is ChatAction.OpenDownloads -> {
                                downloadsViewModel.onTabSelected(
                                    if (action.initialTab == 1) DownloadsTab.QUEUE else DownloadsTab.LIBRARY
                                )
                                downloadsParentTab = DockedNavDestination.WATCH
                                navigateTopLevel(LaterboxDestination.Downloads.route)
                                reportAndCollapseIfNavigated(true, "Opened Downloads", true)
                            }
                            is ChatAction.OpenYouTubeTranscripts -> {
                                hasActivatedTranscriptSheet = true
                                pendingTranscriptRequest = action.url to true
                                reportAndCollapseIfNavigated(true, "Opened YouTube Transcripts", true)
                            }
                            is ChatAction.OpenCollections -> {
                                navigateTopLevel(LaterboxDestination.Collections.route)
                                reportAndCollapseIfNavigated(true, "Opened Collections", true)
                            }
                            is ChatAction.OpenSettings -> {
                                val normalizedRoute = when (action.route) {
                                    "settings/about_privacy" -> LaterboxDestination.Settings.route
                                    "settings/app_storage" -> LaterboxDestination.SettingsDataStorage.route
                                    else -> action.route
                                }
                                val isValidSettingsRoute = normalizedRoute == LaterboxDestination.Settings.route ||
                                    normalizedRoute.startsWith("settings/")
                                if (!isValidSettingsRoute) {
                                    reportAndCollapseIfNavigated(false, "Unknown settings destination.", false)
                                } else {
                                    runCatching { navController.navigate(normalizedRoute) }
                                        .onSuccess { reportAndCollapseIfNavigated(true, "Opened Settings", true) }
                                        .onFailure { err -> reportAndCollapseIfNavigated(false, "Unable to open Settings: ${err.message}", false) }
                                }
                            }
                            is ChatAction.OpenMoviesHome -> {
                                runCatching { navigateTopLevel(LaterboxDestination.Movies.route) }
                                    .onSuccess { reportAndCollapseIfNavigated(true, "Opened Movies & TV", true) }
                                    .onFailure { err -> reportAndCollapseIfNavigated(false, "Unable to open Movies & TV: ${err.message}", false) }
                            }
                            is ChatAction.SearchMovies -> {
                                val route = LaterboxDestination.MoviesCatalogue.createRoute(
                                    kind = action.kind,
                                    genre = action.genre,
                                    query = action.query.takeIf { it.isNotBlank() }
                                )
                                runCatching { navController.navigate(route) }
                                    .onSuccess { reportAndCollapseIfNavigated(true, "Opened Movies & TV search for \"${action.query}\"", true) }
                                    .onFailure { err -> reportAndCollapseIfNavigated(false, "Unable to open Movies & TV search: ${err.message}", false) }
                            }
                            is ChatAction.OpenMovieDetail -> {
                                if (action.providerId.isBlank() || action.titleId.isBlank()) {
                                    reportAndCollapseIfNavigated(false, "Missing title reference for this movie or series.", false)
                                } else if (!action.providerId.equals("moviebox", ignoreCase = true) && action.title.isNotBlank()) {
                                    coroutineScope.launch {
                                        val canonical = runCatching {
                                            val page = appContainer?.moviesRepository?.search(
                                                query = action.title,
                                                kind = null,
                                                page = 1,
                                                pageSize = 6
                                            )?.getOrNull()
                                            page?.items?.firstOrNull { item ->
                                                item.providerId.equals("moviebox", ignoreCase = true) &&
                                                    item.title.equals(action.title, ignoreCase = true)
                                            } ?: page?.items?.firstOrNull { item ->
                                                item.providerId.equals("moviebox", ignoreCase = true)
                                            }
                                        }.getOrNull()
                                        val targetProvider = canonical?.providerId ?: action.providerId
                                        val targetId = canonical?.id ?: action.titleId
                                        val route = LaterboxDestination.MovieDetail.createRoute(
                                            providerId = targetProvider,
                                            titleId = targetId
                                        )
                                        runCatching { navController.navigate(route) }
                                            .onSuccess { reportAndCollapseIfNavigated(true, "Opened details for \"${action.title}\"", true) }
                                            .onFailure { err -> reportAndCollapseIfNavigated(false, "Unable to open title details: ${err.message}", false) }
                                    }
                                } else {
                                    val route = LaterboxDestination.MovieDetail.createRoute(
                                        providerId = action.providerId,
                                        titleId = action.titleId
                                    )
                                    runCatching { navController.navigate(route) }
                                        .onSuccess { reportAndCollapseIfNavigated(true, "Opened details for \"${action.title}\"", true) }
                                        .onFailure { err -> reportAndCollapseIfNavigated(false, "Unable to open title details: ${err.message}", false) }
                                }
                            }
                            is ChatAction.OpenMoviePlayer -> {
                                if (action.providerId.isBlank() || action.titleId.isBlank()) {
                                    reportAndCollapseIfNavigated(false, "Missing playback reference for \"${action.title}\".", false)
                                } else {
                                    coroutineScope.launch {
                                        var resolvedSeason = action.seasonNumber
                                        var resolvedEpisode = action.episodeNumber
                                        if (resolvedSeason == null && resolvedEpisode == null) {
                                            val resumeItem = runCatching {
                                                val cwList = appContainer?.moviesRepository
                                                    ?.observeContinueWatching(25)
                                                    ?.firstOrNull()
                                                cwList?.firstOrNull { item ->
                                                    !item.isCompleted && (
                                                        (item.providerId.equals(action.providerId, ignoreCase = true) && item.titleId == action.titleId) ||
                                                            (action.title.isNotBlank() && item.title.equals(action.title, ignoreCase = true))
                                                        )
                                                }
                                            }.getOrNull()
                                            if (resumeItem != null) {
                                                resolvedSeason = resumeItem.seasonNumber
                                                resolvedEpisode = resumeItem.episodeNumber
                                            }
                                        }
                                        runCatching {
                                            context.startActivity(
                                                com.laterbox.app.movies.playback.PlayerActivity.createStreamIntent(
                                                    context = context,
                                                    providerId = action.providerId,
                                                    titleId = action.titleId,
                                                    seasonNumber = resolvedSeason,
                                                    episodeNumber = resolvedEpisode
                                                )
                                            )
                                        }.onSuccess {
                                            reportAndCollapseIfNavigated(true, "Opened player for \"${action.title}\"", true)
                                        }.onFailure { err ->
                                            reportAndCollapseIfNavigated(false, "Unable to launch player for \"${action.title}\": ${err.message}", false)
                                        }
                                    }
                                }
                            }
                            else -> reportAndCollapseIfNavigated(false, "Action requires approval handler", false)
                        }
                    }

                    val pendingUiActionDispatch by chatViewModel.pendingUiActionDispatch.collectAsState()
                    LaunchedEffect(pendingUiActionDispatch?.requestId) {
                        val dispatch = pendingUiActionDispatch ?: return@LaunchedEffect
                        if (dispatch.conversationId.isNotBlank() &&
                            dispatch.conversationId != chatViewModel.uiState.value.activeConversationId
                        ) {
                            return@LaunchedEffect
                        }
                        executeReadOnlyUiAction(dispatch.action) { executed, detail ->
                            chatViewModel.reportUiActionOutcome(
                                requestId = dispatch.requestId,
                                messageId = dispatch.messageId,
                                actionId = dispatch.actionId,
                                action = dispatch.action,
                                executed = executed,
                                detail = detail
                            )
                        }
                    }

                    LaunchedEffect(chatViewModel) {
                        chatViewModel.ttsErrorEvents.collect { errorMsg ->
                            com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                                context = context,
                                message = errorMsg,
                                variant = com.laterbox.app.ui.components.LaterboxToastVariant.WARNING,
                                controller = toastController
                            )
                        }
                    }

                    val handleAssistantActionClick: (ChatAction) -> Unit = { action ->
                        when (action) {
                            is ChatAction.SearchLinks,
                            is ChatAction.OpenLinkDetail,
                            is ChatAction.OpenDownloads,
                            is ChatAction.OpenYouTubeTranscripts,
                            is ChatAction.OpenCollections,
                            is ChatAction.OpenSettings,
                            is ChatAction.OpenMoviesHome,
                            is ChatAction.SearchMovies,
                            is ChatAction.OpenMovieDetail,
                            is ChatAction.OpenMoviePlayer -> executeReadOnlyUiAction(action) { _, _ -> }
                            is ChatAction.RetryInspection,
                            is ChatAction.RetryDownload,
                            is ChatAction.RefreshMetadata,
                            is ChatAction.ToggleMovieWatchlist,
                            is ChatAction.AddMovieToCollection,
                            is ChatAction.MarkMovieWatched,
                            is ChatAction.ScheduleMovieReminder,
                            is ChatAction.MuteSeriesReminders,
                            is ChatAction.RenameConversation,
                            is ChatAction.RememberMemory,
                            is ChatAction.DeleteConversation,
                            is ChatAction.DeleteDownload -> {
                                chatViewModel.requestMutatingActionConfirmation(action)
                            }
                        }
                    }

                    val handleAssistantTrackedActionClick: (String, com.laterbox.app.ai.TrackedChatAction) -> Unit = { messageId, tracked ->
                        val action = tracked.action
                        when (action) {
                            is ChatAction.SearchLinks,
                            is ChatAction.OpenLinkDetail,
                            is ChatAction.OpenDownloads,
                            is ChatAction.OpenYouTubeTranscripts,
                            is ChatAction.OpenCollections,
                            is ChatAction.OpenSettings,
                            is ChatAction.OpenMoviesHome,
                            is ChatAction.SearchMovies,
                            is ChatAction.OpenMovieDetail,
                            is ChatAction.OpenMoviePlayer -> {
                                executeReadOnlyUiAction(action) { executed, detail ->
                                    chatViewModel.reportUiActionOutcome(
                                        requestId = null,
                                        messageId = messageId,
                                        actionId = tracked.actionId,
                                        action = action,
                                        executed = executed,
                                        detail = detail
                                    )
                                }
                            }
                            is ChatAction.RetryInspection,
                            is ChatAction.RetryDownload,
                            is ChatAction.RefreshMetadata,
                            is ChatAction.ToggleMovieWatchlist,
                            is ChatAction.AddMovieToCollection,
                            is ChatAction.MarkMovieWatched,
                            is ChatAction.ScheduleMovieReminder,
                            is ChatAction.MuteSeriesReminders,
                            is ChatAction.RenameConversation,
                            is ChatAction.RememberMemory,
                            is ChatAction.DeleteConversation,
                            is ChatAction.DeleteDownload -> {
                                chatViewModel.requestMutatingActionConfirmation(
                                    action = action,
                                    messageId = messageId,
                                    actionId = tracked.actionId
                                )
                            }
                        }
                    }

                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalLaterboxBottomChromePadding provides measuredChromeDp,
                        com.laterbox.app.ui.components.LocalLaterboxHazeState provides chromeHazeState
                    ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.laterbox.app.ui.components.LocalLaterboxHazeState provides null
                    ) {
                    NavHost(
                        navController = navController,
                        startDestination = initialStartDestination,
                        modifier = Modifier
                            .fillMaxSize()
                            .laterboxBackdropSource(chromeHazeState),
                        enterTransition = {
                            with(LaterboxNavigationTransitions) { enterTransition(reducedMotion) }
                        },
                        exitTransition = {
                            with(LaterboxNavigationTransitions) { exitTransition(reducedMotion) }
                        },
                        popEnterTransition = {
                            with(LaterboxNavigationTransitions) { popEnterTransition(reducedMotion) }
                        },
                        popExitTransition = {
                            with(LaterboxNavigationTransitions) { popExitTransition(reducedMotion) }
                        }
                    ) {
                        // Home Screen (Calm Resume-First Launchpad)
                        composable(LaterboxDestination.Home.route) {
                            val homeUiState by homeViewModel.uiState.collectAsStateWithLifecycle()
                            HomeScreen(
                                uiState = homeUiState,
                                assistantEnabled = effectiveAssistantEnabled,
                                onSearchQueryChange = homeViewModel::onSearchQueryChange,
                                onClearSearch = homeViewModel::clearSearch,
                                onAddLinkClick = {
                                    pendingSaveReset = true
                                    showSaveSheet = true
                                },
                                onAssistantClick = {
                                    openAssistantWithContext(null)
                                },
                                onNotificationHistoryClick = {
                                    navController.navigate(LaterboxDestination.NotificationHistory.route)
                                },
                                onSettingsClick = {
                                    navController.navigate(LaterboxDestination.Settings.route)
                                },
                                onOpenInboxTab = {
                                    inboxViewModel.onSelectTabScope(InboxTabScope.ALL)
                                    navigateTopLevel(LaterboxDestination.Inbox.route)
                                },
                                onOpenWatchTab = {
                                    navigateTopLevel(LaterboxDestination.Movies.route)
                                },
                                onOpenCollection = { collection ->
                                    navController.navigate(
                                        LaterboxDestination.CollectionDetail.createRoute(
                                            collectionId = collection.id,
                                            collectionName = collection.name
                                        )
                                    )
                                },
                                onSeeAllCollections = navigateToProfileCollections,
                                onContinueWatchingClick = { watchItem ->
                                    context.startActivity(
                                        com.laterbox.app.movies.playback.PlayerActivity.createStreamIntent(
                                            context = context,
                                            providerId = watchItem.providerId,
                                            titleId = watchItem.titleId,
                                            seasonNumber = watchItem.seasonNumber,
                                            episodeNumber = watchItem.episodeNumber
                                        )
                                    )
                                },
                                onRestartContinueWatching = { watchItem ->
                                    homeViewModel.restartFromBeginning(watchItem)
                                    context.startActivity(
                                        com.laterbox.app.movies.playback.PlayerActivity.createStreamIntent(
                                            context = context,
                                            providerId = watchItem.providerId,
                                            titleId = watchItem.titleId,
                                            seasonNumber = watchItem.seasonNumber,
                                            episodeNumber = watchItem.episodeNumber
                                        )
                                    )
                                },
                                onMarkContinueWatchingWatched = homeViewModel::markHistoryEntryWatched,
                                onRemoveContinueWatching = homeViewModel::removeFromContinueWatching,
                                reactionForHistory = { entry -> homeUiState.reactionFor(entry) },
                                onSetHistoryTitleReaction = homeViewModel::setHistoryTitleReaction,
                                offlineLookup = remember(homeUiState.offlineMatches) {
                                    com.laterbox.app.movies.domain.model.OfflineMediaLookup.from(homeUiState.offlineMatches)
                                },
                                onMoviePickClick = { title ->
                                    navController.navigate(
                                        LaterboxDestination.MovieDetail.createRoute(
                                            providerId = title.providerId,
                                            titleId = title.id
                                        )
                                    )
                                },
                                onLinkClick = handleCardTap,
                                onQuickOpenClick = handleOpenLink,
                                onToggleRead = { link -> inboxViewModel.onToggleRead(link.id, link.isRead) },
                                onArchive = { link ->
                                    inboxViewModel.onArchive(link.id)
                                    coroutineScope.launch {
                                        val undo = toastController.showAndAwaitAction(
                                            message = "Link archived",
                                            actionLabel = "Undo"
                                        )
                                        if (undo) {
                                            inboxViewModel.unarchive(link.id)
                                        }
                                    }
                                },
                                onDelete = { link ->
                                    inboxViewModel.onDelete(link.id)
                                    coroutineScope.launch {
                                        val undo = toastController.showAndAwaitAction(
                                            message = "Link deleted",
                                            actionLabel = "Undo"
                                        )
                                        if (undo) {
                                            inboxViewModel.onRestore(link)
                                        }
                                    }
                                },
                                onQuickSaveUrlChange = homeViewModel::onQuickSaveUrlChange,
                                onQuickSaveSubmit = homeViewModel::submitQuickSaveLink,
                                onReminderClick = { reminder ->
                                    when {
                                        reminder.link != null -> handleCardTap(reminder.link)
                                        reminder.mediaProviderId != null && reminder.mediaTitleId != null -> {
                                            navController.navigate(
                                                LaterboxDestination.MovieDetail.createRoute(
                                                    providerId = reminder.mediaProviderId,
                                                    titleId = reminder.mediaTitleId
                                                )
                                            )
                                        }
                                    }
                                },
                                onDismissReminder = { reminder ->
                                    when {
                                        reminder.link != null -> homeViewModel.dismissLinkReminder(reminder.link.id)
                                        reminder.mediaProviderId != null && reminder.mediaTitleId != null -> {
                                            homeViewModel.dismissViewingReminder(
                                                reminder.mediaProviderId,
                                                reminder.mediaTitleId
                                            )
                                        }
                                    }
                                },
                                onSeedStarterGuide = inboxViewModel::seedStarterGuide,
                                listState = homeListState,
                                scrollToTopSignal = scrollToTopByRoute.getValue(LaterboxDestination.Home.route)
                            )
                        }

                        // Inbox Screen
                        composable(LaterboxDestination.Inbox.route) {
                            val inboxUiState by inboxViewModel.uiState.collectAsStateWithLifecycle()
                            InboxScreen(
                                uiState = inboxUiState,
                                onSearchQueryChange = inboxViewModel::onSearchQueryChange,
                                onSearchSubmit = { inboxViewModel.onSearchSubmit(it) },
                                onClearSearch = inboxViewModel::onClearSearch,
                                onFilterContentType = inboxViewModel::onFilterContentType,
                                onFilterDateRange = inboxViewModel::onFilterDateRange,
                                onFilterQuickFilter = inboxViewModel::onFilterQuickFilter,
                                onSelectTabScope = inboxViewModel::onSelectTabScope,
                                onOpenArchive = null,
                                onArchiveAllRead = {
                                    inboxViewModel.onArchiveAllRead { archivedIds ->
                                        coroutineScope.launch {
                                            val undo = toastController.showAndAwaitAction(
                                                message = "Archived ${archivedIds.size} read ${if (archivedIds.size == 1) "link" else "links"}",
                                                actionLabel = "Undo"
                                            )
                                            if (undo) {
                                                inboxViewModel.unarchiveBatch(archivedIds)
                                            }
                                        }
                                    }
                                },
                                onLinkClick = handleCardTap,
                                onQuickOpenClick = handleOpenLink,
                                onAddLinkClick = {
                                    pendingSaveReset = true
                                    showSaveSheet = true
                                },
                                onSettingsClick = {
                                    navController.navigate(LaterboxDestination.Settings.route)
                                },
                                onNotificationHistoryClick = {
                                    navController.navigate(LaterboxDestination.NotificationHistory.route)
                                },
                                onAssistantClick = { openAssistantWithContext(null) },
                                showAssistantButton = effectiveAssistantEnabled,
                                onToggleViewMode = inboxViewModel::onToggleViewMode,
                                onRefresh = inboxViewModel::refresh,
                                onCompleteOnboarding = inboxViewModel::onCompleteOnboarding,
                                onCompleteOnboardingWithOptions = inboxViewModel::completeOnboardingWithOptions,
                                onSeedStarterGuide = inboxViewModel::seedStarterGuide,
                                onToggleRead = { link ->
                                    inboxViewModel.onToggleRead(link.id, link.isRead)
                                },
                                onArchive = { link ->
                                    inboxViewModel.onArchive(link.id)
                                    coroutineScope.launch {
                                        val undo = toastController.showAndAwaitAction(
                                            message = "Link archived",
                                            actionLabel = "Undo"
                                        )
                                        if (undo) {
                                            inboxViewModel.unarchive(link.id)
                                        }
                                    }
                                },
                                onRestore = { link ->
                                    inboxViewModel.unarchive(link.id)
                                    coroutineScope.launch {
                                        val undo = toastController.showAndAwaitAction(
                                            message = "Restored to Inbox",
                                            actionLabel = "Undo"
                                        )
                                        if (undo) {
                                            inboxViewModel.onArchive(link.id)
                                        }
                                    }
                                },
                                onDelete = { link ->
                                    inboxViewModel.onDelete(link.id)
                                    coroutineScope.launch {
                                        val undo = toastController.showAndAwaitAction(
                                            message = "Link deleted",
                                            actionLabel = "Undo"
                                        )
                                        if (undo) {
                                            inboxViewModel.onRestore(link)
                                        }
                                    }
                                },
                                onToggleSelectLink = inboxViewModel::onToggleSelectLink,
                                onSelectAll = { inboxViewModel.onSelectAll(inboxUiState.links) },
                                onClearSelection = inboxViewModel::onClearSelection,
                                onArchiveSelected = {
                                    inboxViewModel.onArchiveSelected()
                                    toastController.showSuccess("Selected links archived")
                                },
                                onToggleReadSelected = { inboxViewModel.onToggleReadSelected(inboxUiState.links) },
                                onDeleteSelected = {
                                    inboxViewModel.onDeleteSelected()
                                    toastController.showSuccess("Selected links deleted")
                                },
                                onCheckClipboard = inboxViewModel::checkClipboard,
                                onSaveClipboardSuggestion = { suggestion ->
                                    inboxViewModel.saveClipboardSuggestion(
                                        suggestion = suggestion,
                                        onSuccess = {
                                            SaveFeedbackHelper.showSaveSuccess(context, isUpdate = false)
                                            coroutineScope.launch {
                                                val repo = (context.applicationContext as? LaterboxApplication)
                                                    ?.container
                                                    ?.userPreferencesRepository
                                                repo?.recordCaptureSource(com.laterbox.app.capture.CaptureSource.CLIPBOARD_SUGGESTION)
                                                repo?.recordFirstLinkSavedIfNeeded()
                                            }
                                        }
                                    )
                                },
                                onDismissClipboardSuggestion = inboxViewModel::dismissClipboardSuggestion,
                                onMenuClick = openMenuHandler,
                                listState = inboxListState,
                                bottomComposerHeightPx = 0,
                                remoteConfig = remoteConfig,
                                dismissedAnnouncementIds = dismissedAnnouncementIds,
                                onRemoteAction = handleRemoteAction,
                                onDismissRemoteAnnouncement = { id -> remoteConfigManager?.dismissAnnouncement(id) },
                                onOpenResurfacedLink = inboxViewModel::onResurfacedLinkOpened,
                                onDismissResurfacedLink = inboxViewModel::onDismissResurfacedLink,
                                onAcceptCollectionSuggestion = { suggestion ->
                                    inboxViewModel.onAcceptCollectionSuggestion(suggestion)
                                    toastController.showSuccess("Added to \"${suggestion.collection.name}\"")
                                },
                                onDismissCollectionSuggestion = inboxViewModel::onDismissCollectionSuggestion,
                                scrollToTopSignal = scrollToTopByRoute.getValue(LaterboxDestination.Inbox.route)
                            )
                        }

                        // Chat Assistant Screen
                        composable(
                            route = LaterboxDestination.Chat.route,
                            arguments = listOf(
                                navArgument("conversationId") {
                                    type = NavType.StringType
                                    defaultValue = ""
                                    nullable = true
                                },
                                navArgument("initialPrompt") {
                                    type = NavType.StringType
                                    defaultValue = ""
                                    nullable = true
                                }
                            )
                        ) { backStackEntry ->
                            val decodedConvId = backStackEntry.arguments?.getString("conversationId")
                                ?.takeIf { it.isNotBlank() }
                            val decodedPrompt = backStackEntry.arguments?.getString("initialPrompt")
                                ?.takeIf { it.isNotBlank() }

                            LaunchedEffect(backStackEntry.id) {
                                chatViewModel.openChat(
                                    conversationId = decodedConvId,
                                    initialPrompt = decodedPrompt,
                                    invocationKey = backStackEntry.id
                                )
                            }

                            val chatUiState by chatViewModel.uiState.collectAsStateWithLifecycle()
                            val speechState by chatViewModel.speechState.collectAsStateWithLifecycle()
                            val chatMiniPlayerState by com.laterbox.app.movies.playback.LaterboxPlaybackBridge.miniPlayerState.collectAsStateWithLifecycle()
                            ChatScreen(
                                uiState = chatUiState,
                                onMenuClick = openMenuHandler,
                                onNewChatClick = { chatViewModel.startNewChat() },
                                onSelectConversation = chatViewModel::selectConversation,
                                onConversationSearchQueryChange = chatViewModel::onConversationSearchQueryChange,
                                onRenameConversationById = chatViewModel::renameConversation,
                                onDeleteConversationById = chatViewModel::deleteConversation,
                                onAttachTitle = chatViewModel::attachTitleReference,
                                onRemoveAttachedTitle = chatViewModel::removeAttachedTitle,
                                onInsertLinkMention = { link -> chatViewModel.insertLinkMention(link, replaceActiveAt = false) },
                                onSelectMentionSuggestion = chatViewModel::selectMentionSuggestion,
                                onDismissMentionSuggestions = chatViewModel::dismissMentionSuggestions,
                                onAcceptAiDisclosure = { chatViewModel.acceptAiDisclosure() },
                                onOpenAiSettings = { navController.navigate(LaterboxDestination.SettingsRemindersAi.route) },
                                onComposerTextChange = chatViewModel::onComposerTextChange,
                                onSendMessage = { chatViewModel.sendCurrentMessage() },
                                onStopStreaming = { chatViewModel.cancelStreaming() },
                                onRetryMessage = { msgId -> chatViewModel.retryMessage(msgId) },
                                onReadAloudClick = { msgId, content -> chatViewModel.toggleReadAloud(msgId, content) },
                                onQuickPromptClick = { prompt -> chatViewModel.sendMessage(prompt) },
                                onActionClick = { action ->
                                    when (action) {
                                        is ChatAction.SearchLinks,
                                        is ChatAction.OpenLinkDetail,
                                        is ChatAction.OpenDownloads,
                                        is ChatAction.OpenYouTubeTranscripts,
                                        is ChatAction.OpenCollections,
                                        is ChatAction.OpenSettings,
                                        is ChatAction.OpenMoviesHome,
                                        is ChatAction.SearchMovies,
                                        is ChatAction.OpenMovieDetail,
                                        is ChatAction.OpenMoviePlayer -> executeReadOnlyUiAction(action) { _, _ -> }
                                        is ChatAction.RetryInspection,
                                        is ChatAction.RetryDownload,
                                        is ChatAction.RefreshMetadata,
                                        is ChatAction.ToggleMovieWatchlist,
                                        is ChatAction.AddMovieToCollection,
                                        is ChatAction.MarkMovieWatched,
                                        is ChatAction.ScheduleMovieReminder,
                                        is ChatAction.MuteSeriesReminders,
                                        is ChatAction.RenameConversation,
                                        is ChatAction.RememberMemory,
                                        is ChatAction.DeleteConversation,
                                        is ChatAction.DeleteDownload -> {
                                            chatViewModel.requestMutatingActionConfirmation(action)
                                        }
                                    }
                                },
                                onTrackedActionClick = { messageId, tracked ->
                                    val action = tracked.action
                                    when (action) {
                                        is ChatAction.SearchLinks,
                                        is ChatAction.OpenLinkDetail,
                                        is ChatAction.OpenDownloads,
                                        is ChatAction.OpenYouTubeTranscripts,
                                        is ChatAction.OpenCollections,
                                        is ChatAction.OpenSettings,
                                        is ChatAction.OpenMoviesHome,
                                        is ChatAction.SearchMovies,
                                        is ChatAction.OpenMovieDetail,
                                        is ChatAction.OpenMoviePlayer -> {
                                            executeReadOnlyUiAction(action) { executed, detail ->
                                                chatViewModel.reportUiActionOutcome(
                                                    requestId = null,
                                                    messageId = messageId,
                                                    actionId = tracked.actionId,
                                                    action = action,
                                                    executed = executed,
                                                    detail = detail
                                                )
                                            }
                                        }
                                        is ChatAction.RetryInspection,
                                        is ChatAction.RetryDownload,
                                        is ChatAction.RefreshMetadata,
                                        is ChatAction.ToggleMovieWatchlist,
                                        is ChatAction.AddMovieToCollection,
                                        is ChatAction.MarkMovieWatched,
                                        is ChatAction.ScheduleMovieReminder,
                                        is ChatAction.MuteSeriesReminders,
                                        is ChatAction.RenameConversation,
                                        is ChatAction.RememberMemory,
                                        is ChatAction.DeleteConversation,
                                        is ChatAction.DeleteDownload -> {
                                            chatViewModel.requestMutatingActionConfirmation(
                                                action = action,
                                                messageId = messageId,
                                                actionId = tracked.actionId
                                            )
                                        }
                                    }
                                },
                                onConfirmMutatingAction = { chatViewModel.confirmMutatingAction() },
                                onDismissMutatingAction = { chatViewModel.dismissMutatingAction() },
                                onAlwaysAllowMutatingAction = { chatViewModel.alwaysAllowMutatingActionInConversation() },
                                onDismissNotice = { chatViewModel.clearStatusNotice() },
                                onAddLinkClick = {
                                    pendingSaveReset = true
                                    showSaveSheet = true
                                },
                                onMicClick = { beginDictationFor("CHAT") },
                                speechState = speechState,
                                onStopDictation = { chatViewModel.stopDictationIntoChatDraft() },
                                onSendDictation = { chatViewModel.sendDictatedChatPrompt() },
                                onCancelDictation = { chatViewModel.cancelDictation() },
                                showAudioConsent = pendingAudioConsentTarget == "CHAT",
                                onAcceptAudioConsent = acceptAudioConsentAndStart,
                                onDismissAudioConsent = { pendingAudioConsentTarget = null },
                                onRenameConversation = { newTitle ->
                                    val convId = chatUiState.activeConversationId ?: return@ChatScreen
                                    chatViewModel.renameConversation(convId, newTitle)
                                },
                                onDeleteConversation = {
                                    val convId = chatUiState.activeConversationId ?: return@ChatScreen
                                    chatViewModel.deleteConversation(convId)
                                },
                                miniPlayerState = chatMiniPlayerState,
                                onOpenMiniPlayerFullscreen = {
                                    (context.applicationContext as? LaterboxApplication)
                                        ?.container
                                        ?.analyticsTracker
                                        ?.trackFeatureUsed("mini_player")
                                    context.startActivity(
                                        com.laterbox.app.movies.playback.PlayerActivity.createReopenIntent(context)
                                    )
                                },
                                onToggleMiniPlayerPlayPause = {
                                    (context.applicationContext as? LaterboxApplication)
                                        ?.container
                                        ?.analyticsTracker
                                        ?.trackFeatureUsed("mini_player")
                                    com.laterbox.app.movies.playback.LaterboxPlaybackBridge.toggleMiniPlayerPlayPause()
                                },
                                onCloseMiniPlayer = {
                                    com.laterbox.app.movies.playback.LaterboxPlaybackBridge.dismissMiniPlayer(context)
                                },
                                onBackClick = { navController.popBackStack() },
                                onClearAttachedContext = { chatViewModel.clearAttachedContext() }
                            )
                        }

                        // Legacy Collections route: safely redirect to Profile's Collections section
                        // (fixes NoSuchElementException from missing scrollToTopByRoute entry and retires
                        // standalone Collections browsing from normal user flows).
                        composable(LaterboxDestination.Collections.route) {
                            LaunchedEffect(Unit) {
                                navController.navigate(LaterboxDestination.Profile.route) {
                                    popUpTo(LaterboxDestination.Collections.route) {
                                        inclusive = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                                scrollToProfileCollections.tryEmit(Unit)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(colors.backgroundPrimary)
                            )
                        }

                        // Collection Detail Screen
                        composable(
                            route = LaterboxDestination.CollectionDetail.route,
                            arguments = listOf(
                                navArgument("collectionId") { type = NavType.LongType },
                                navArgument("collectionName") { type = NavType.StringType }
                            )
                        ) { backStackEntry ->
                            val collectionDetailViewModel: CollectionDetailViewModel = viewModel(factory = AppViewModelProvider.Factory)
                            val collectionId = backStackEntry.arguments?.getLong("collectionId") ?: 0L
                            val collectionName = backStackEntry.arguments?.getString("collectionName") ?: ""

                            LaunchedEffect(collectionId, collectionName) {
                                collectionDetailViewModel.setCollection(collectionId, collectionName)
                            }

                            val uiState by collectionDetailViewModel.uiState.collectAsStateWithLifecycle()
                            val detailListState = rememberSaveable(collectionId, saver = LazyListState.Saver) {
                                LazyListState()
                            }
                            CollectionDetailScreen(
                                uiState = uiState,
                                onBackClick = { navController.popBackStack() },
                                onLinkClick = handleCardTap,
                                onQuickOpenClick = handleOpenLink,
                                viewMode = preferences.inboxViewMode,
                                mediaReadyLinkIds = remember(inboxViewModel) {
                                    inboxViewModel.uiState.map { it.mediaReadyLinkIds }.distinctUntilChanged()
                                }.collectAsStateWithLifecycle(initialValue = emptySet()).value,
                                onToggleRead = { link -> inboxViewModel.onToggleRead(link.id, link.isRead) },
                                onArchive = { link ->
                                    inboxViewModel.onArchive(link.id)
                                    coroutineScope.launch {
                                        val undo = toastController.showAndAwaitAction(
                                            message = "Link archived",
                                            actionLabel = "Undo"
                                        )
                                        if (undo) {
                                            inboxViewModel.unarchive(link.id)
                                        }
                                    }
                                },
                                onOpenMovieDetail = { providerId, titleId ->
                                    navController.navigate(
                                        LaterboxDestination.MovieDetail.createRoute(providerId, titleId)
                                    )
                                },
                                onRemoveMediaItem = collectionDetailViewModel::onRemoveMediaItem,
                                onAskAssistant = if (effectiveAssistantEnabled) openAssistantWithContext else null,
                                listState = detailListState
                            )
                        }

                        // Legacy Archive Route redirects into unified Inbox (Unread | All | Archive)
                        composable(LaterboxDestination.Archive.route) {
                            LaunchedEffect(Unit) {
                                inboxViewModel.onSelectTabScope(InboxTabScope.ARCHIVE)
                                navController.navigate(LaterboxDestination.Inbox.route) {
                                    popUpTo(LaterboxDestination.Archive.route) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                            Spacer(modifier = Modifier.fillMaxSize())
                        }

                        // First-class Downloads destination shared by Watch and Inbox contextual shortcuts
                        composable(LaterboxDestination.Downloads.route) {
                            val downloadsTopBarHazeState = com.laterbox.app.ui.components.rememberLaterboxHazeState()
                            val downloadsDensity = LocalDensity.current
                            var downloadsTopBarHeightPx by remember { mutableIntStateOf(0) }
                            var isDownloadsSearchExpanded by rememberSaveable { mutableStateOf(false) }
                            val downloadsTopBarHeightDp = if (downloadsTopBarHeightPx > 0) {
                                with(downloadsDensity) { downloadsTopBarHeightPx.toDp() }
                            } else {
                                60.dp
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(colors.backgroundPrimary)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .laterboxBackdropSource(downloadsTopBarHazeState)
                                ) {
                                    com.laterbox.app.media.ui.downloads.DownloadsScreen(
                                        viewModel = downloadsViewModel,
                                        onSettingsClick = { navController.navigate(LaterboxDestination.Settings.route) },
                                        onOpenLinkDetail = { targetId ->
                                            coroutineScope.launch {
                                                val app = context.applicationContext as? LaterboxApplication
                                                try {
                                                    val link = app?.container?.linkRepository?.getLinkById(targetId)?.first()
                                                    if (link != null) {
                                                        openUnifiedDetailSheet(link, DetailSheetTab.DETAILS)
                                                    }
                                                } catch (_: Exception) {}
                                            }
                                        },
                                        onMenuClick = null,
                                        onOpenVideoAsset = { asset ->
                                            if (asset.mediaType == com.laterbox.app.media.domain.model.MediaType.VIDEO) {
                                                context.startActivity(
                                                    com.laterbox.app.movies.playback.PlayerActivity.createLocalVideoIntent(
                                                        context = context,
                                                        assetId = asset.id
                                                    )
                                                )
                                            } else {
                                                activeViewerAsset = asset
                                            }
                                        },
                                        onOpenSeries = { series ->
                                            downloadsViewModel.onSeriesOpened(series.seriesKey)
                                            navController.navigate(
                                                LaterboxDestination.DownloadedSeriesDetail.createRoute(series.seriesKey)
                                            )
                                        },
                                        onOpenTitleDetails = { providerId, titleId ->
                                            navController.navigate(
                                                LaterboxDestination.MovieDetail.createRoute(providerId, titleId)
                                            )
                                        },
                                        playbackPreferences = remember(preferences) {
                                            com.laterbox.app.movies.ui.PlayerPlaybackPreferences(
                                                autoplayNextEpisode = preferences.moviesAutoplayNextEpisode,
                                                autoplayCountdownSeconds = preferences.moviesAutoplayCountdownSeconds,
                                                showSkipButtons = preferences.moviesShowSkipButtons,
                                                autoSkipIntro = preferences.moviesAutoSkipIntro,
                                                autoSkipCredits = preferences.moviesAutoSkipCredits,
                                                defaultQualityHeight = preferences.moviesDefaultQualityHeight,
                                                subtitleStyle = preferences.toSubtitleStyleConfig(),
                                                ambientModeEnabled = preferences.moviesAmbientModeEnabled
                                            )
                                        },
                                        onSubtitleStyleChange = settingsViewModel::setSubtitleStyleConfig,
                                        listState = downloadsListState,
                                        scrollToTopSignal = scrollToTopByRoute[LaterboxDestination.Downloads.route] ?: kotlinx.coroutines.flow.emptyFlow(),
                                        showHeader = false,
                                        topChromePadding = downloadsTopBarHeightDp,
                                        isSearchExpanded = isDownloadsSearchExpanded,
                                        onSearchExpandedChange = { isDownloadsSearchExpanded = it },
                                        searchInHeader = true
                                    )
                                }
                                val downloadsUiState by downloadsViewModel.uiState.collectAsStateWithLifecycle()
                                com.laterbox.app.ui.components.LaterboxBrandedTopBar(
                                    translucent = true,
                                    hazeState = downloadsTopBarHazeState,
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .onSizeChanged { downloadsTopBarHeightPx = it.height },
                                    bottomContent = {
                                        com.laterbox.app.ui.components.LaterboxExpandableHeaderSearchField(
                                            expanded = isDownloadsSearchExpanded,
                                            query = downloadsUiState.searchQuery,
                                            onQueryChange = downloadsViewModel::onSearchQueryChange,
                                            onClearQuery = { downloadsViewModel.onSearchQueryChange("") },
                                            placeholder = "Search downloads...",
                                            containerTestTag = "downloads_expandable_search_bar",
                                            inputTestTag = "downloads_search_input",
                                            clearButtonTestTag = "downloads_search_clear_button",
                                        )
                                    },
                                    actions = {
                                        com.laterbox.app.ui.components.LaterboxIconButton(
                                            iconRes = LaterboxIcons.Search,
                                            contentDescription = if (isDownloadsSearchExpanded) {
                                                "Close downloads search"
                                            } else {
                                                "Search downloads"
                                            },
                                            selected = isDownloadsSearchExpanded || downloadsUiState.searchQuery.isNotBlank(),
                                            onClick = {
                                                isDownloadsSearchExpanded = !isDownloadsSearchExpanded
                                            },
                                            modifier = Modifier.testTag("downloads_search_button")
                                        )
                                        com.laterbox.app.ui.components.LaterboxIconButton(
                                            iconRes = LaterboxIcons.Bell,
                                            contentDescription = if (unreadNotificationCount > 0) {
                                                "Notifications, $unreadNotificationCount unread"
                                            } else {
                                                "Notifications"
                                            },
                                            onClick = {
                                                navController.navigate(LaterboxDestination.NotificationHistory.route)
                                            },
                                            badge = if (unreadNotificationCount > 0) {
                                                {
                                                    Box(
                                                        modifier = Modifier
                                                            .padding(4.dp)
                                                            .size(8.dp)
                                                            .clip(CircleShape)
                                                            .background(colors.accentPrimary)
                                                    )
                                                }
                                            } else {
                                                null
                                            },
                                            modifier = Modifier.testTag("top_bar_notifications_button")
                                        )
                                    }
                                )
                            }
                        }

                        // Downloaded TV Series Detail Screen
                        composable(
                            route = LaterboxDestination.DownloadedSeriesDetail.route,
                            arguments = listOf(navArgument("seriesKey") { type = NavType.StringType })
                        ) { backStackEntry ->
                            val rawKey = backStackEntry.arguments?.getString("seriesKey").orEmpty()
                            val seriesKey = android.net.Uri.decode(rawKey)
                            val dlState by downloadsViewModel.uiState.collectAsState()
                            val seriesGroup = dlState.libraryEntries
                                .filterIsInstance<com.laterbox.app.media.ui.downloads.DownloadLibraryEntry.SeriesGroup>()
                                .firstOrNull { it.seriesKey == seriesKey }

                            com.laterbox.app.media.ui.downloads.DownloadedSeriesDetailScreen(
                                seriesGroup = seriesGroup,
                                subtitleSummaries = dlState.subtitleSummaries,
                                retryingSubtitleAssetIds = dlState.retryingSubtitleAssetIds,
                                playbackProgressByAssetId = dlState.playbackProgressByAssetId,
                                newEpisodeKeys = dlState.newEpisodeKeys,
                                onBackClick = { navController.popBackStack() },
                                onOpenEpisode = { asset ->
                                    downloadsViewModel.onEpisodeOpened(asset)
                                    if (asset.mediaType == com.laterbox.app.media.domain.model.MediaType.VIDEO) {
                                        context.startActivity(
                                            com.laterbox.app.movies.playback.PlayerActivity.createLocalVideoIntent(
                                                context = context,
                                                assetId = asset.id
                                            )
                                        )
                                    } else {
                                        activeViewerAsset = asset
                                    }
                                },
                                onExportEpisode = { asset ->
                                    downloadsViewModel.onExportAsset(asset.id) { success ->
                                        if (success) {
                                            toastController.showSuccess("Saved to device")
                                        } else {
                                            toastController.showError("Failed to save to device")
                                        }
                                    }
                                },
                                onDeleteEpisode = { asset ->
                                    downloadsViewModel.onDeleteAsset(asset.id)
                                },
                                onExportAllSeries = { group ->
                                    downloadsViewModel.onExportAssets(group.allAssets.map { it.id }) { succeeded, total ->
                                        if (succeeded > 0) {
                                            toastController.showSuccess("Saved $succeeded of $total episode${if (total == 1) "" else "s"} to device")
                                        } else {
                                            toastController.showError("Failed to save episodes")
                                        }
                                    }
                                },
                                onDeleteSeries = { group ->
                                    downloadsViewModel.onDeleteAssets(group.allAssets.map { it.id })
                                },
                                onRetrySubtitles = downloadsViewModel::onRetryAssetSubtitles
                            )
                        }

                        // Movies & TV Discovery Home
                        composable(LaterboxDestination.Movies.route) {
                            val moviesHomeViewModel: com.laterbox.app.movies.ui.MoviesHomeViewModel = viewModel(
                                viewModelStoreOwner = rootViewModelStoreOwner,
                                factory = AppViewModelProvider.Factory
                            )
                            val moviesLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                            androidx.compose.runtime.DisposableEffect(moviesLifecycleOwner, moviesHomeViewModel) {
                                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                    when (event) {
                                        androidx.lifecycle.Lifecycle.Event.ON_START -> moviesHomeViewModel.onMoviesSessionEntered()
                                        androidx.lifecycle.Lifecycle.Event.ON_STOP -> moviesHomeViewModel.onMoviesSessionExited()
                                        else -> Unit
                                    }
                                }
                                moviesLifecycleOwner.lifecycle.addObserver(observer)
                                onDispose {
                                    moviesLifecycleOwner.lifecycle.removeObserver(observer)
                                    moviesHomeViewModel.onMoviesSessionExited()
                                }
                            }
                            val moviesUiState by moviesHomeViewModel.uiState.collectAsStateWithLifecycle()
                            // Read savedScrollAnchor.value inside the one-shot restore effect instead of
                            // collecting it as Compose state so scrolling never recomposes the entire Movies route.
                            LaunchedEffect(
                                moviesHomeListState,
                                moviesUiState.feedSessionState.activeSnapshotOrNull() != null
                            ) {
                                val activeSnapshot = moviesUiState.feedSessionState.activeSnapshotOrNull()
                                val savedWatchScrollAnchor = moviesHomeViewModel.savedScrollAnchor.value
                                if (activeSnapshot != null &&
                                    savedWatchScrollAnchor.processSessionId == activeSnapshot.processSessionId &&
                                    moviesHomeListState.firstVisibleItemIndex == 0 &&
                                    moviesHomeListState.firstVisibleItemScrollOffset == 0 &&
                                    (savedWatchScrollAnchor.firstVisibleItemIndex > 0 || savedWatchScrollAnchor.firstVisibleItemScrollOffset > 0)
                                ) {
                                    val totalItems = moviesHomeListState.layoutInfo.totalItemsCount
                                    val clampedIndex = if (totalItems > 0) {
                                        savedWatchScrollAnchor.firstVisibleItemIndex.coerceIn(0, totalItems - 1)
                                    } else {
                                        savedWatchScrollAnchor.firstVisibleItemIndex
                                    }
                                    runCatching {
                                        moviesHomeListState.scrollToItem(
                                            clampedIndex,
                                            savedWatchScrollAnchor.firstVisibleItemScrollOffset
                                        )
                                    }
                                }
                            }
                            LaunchedEffect(moviesHomeListState, moviesHomeViewModel) {
                                androidx.compose.runtime.snapshotFlow {
                                    Triple(
                                        moviesHomeListState.isScrollInProgress,
                                        moviesHomeListState.firstVisibleItemIndex,
                                        moviesHomeListState.firstVisibleItemScrollOffset
                                    )
                                }.collect { (scrolling, idx, offset) ->
                                    if (!scrolling && moviesHomeViewModel.feedSessionState.value.activeSnapshotOrNull() != null) {
                                        moviesHomeViewModel.saveScrollAnchor(idx, offset)
                                    }
                                }
                            }
                            androidx.compose.runtime.DisposableEffect(moviesHomeListState, moviesHomeViewModel) {
                                onDispose {
                                    if (moviesHomeViewModel.feedSessionState.value.activeSnapshotOrNull() != null) {
                                        moviesHomeViewModel.saveScrollAnchor(
                                            moviesHomeListState.firstVisibleItemIndex,
                                            moviesHomeListState.firstVisibleItemScrollOffset
                                        )
                                    }
                                }
                            }
                            val markingWatchedState by moviesHomeViewModel.markingWatchedState.collectAsStateWithLifecycle()
                            LaunchedEffect(markingWatchedState) {
                                when (val state = markingWatchedState) {
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.InProgress -> {
                                        toastController.showLoading(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                    }
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.Completed -> {
                                        toastController.showSuccess(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                        moviesHomeViewModel.clearMarkingWatchedState()
                                    }
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.Failed -> {
                                        toastController.showError(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                        moviesHomeViewModel.clearMarkingWatchedState()
                                    }
                                    com.laterbox.app.movies.ui.MarkingWatchedToastState.Idle -> Unit
                                }
                            }
                            LaunchedEffect(moviesUiState.actionFeedbackMessage) {
                                val msg = moviesUiState.actionFeedbackMessage ?: return@LaunchedEffect
                                toastController.showSuccess(msg)
                                moviesHomeViewModel.clearActionFeedback()
                            }
                            LaunchedEffect(moviesUiState.actionErrorMessage) {
                                val err = moviesUiState.actionErrorMessage ?: return@LaunchedEffect
                                toastController.showError(err)
                                moviesHomeViewModel.clearActionError()
                            }
                            LaunchedEffect(moviesUiState.newEpisodesRail) {
                                watchHasNewEpisodes = moviesUiState.newEpisodesRail.isNotEmpty()
                            }
                            com.laterbox.app.movies.ui.WatchContainerScreen(
                                selectedSegment = com.laterbox.app.movies.ui.WatchTabSegment.DISCOVER,
                                onSelectSegment = { seg ->
                                    when (seg) {
                                        com.laterbox.app.movies.ui.WatchTabSegment.DISCOVER -> Unit
                                        com.laterbox.app.movies.ui.WatchTabSegment.DOWNLOADS -> {
                                            downloadsParentTab = DockedNavDestination.WATCH
                                            navigateTopLevel(LaterboxDestination.Downloads.route)
                                        }
                                        com.laterbox.app.movies.ui.WatchTabSegment.WATCHLIST -> {
                                            navigateTopLevel(LaterboxDestination.MoviesWatchlist.route)
                                        }
                                    }
                                },
                                moviesUiState = moviesUiState,
                                downloadsViewModel = downloadsViewModel,
                                activeDownloadsCount = activeDownloadsCount,
                                unreadNotificationsCount = unreadNotificationCount,
                                assistantEnabled = effectiveAssistantEnabled,
                                onAssistantClick = { openAssistantWithContext(null) },
                                onNotificationsClick = {
                                    navController.navigate(LaterboxDestination.NotificationHistory.route)
                                },
                                onSettingsClick = { navController.navigate(LaterboxDestination.Settings.route) },
                                onOpenViewingHistory = {
                                    navController.navigate(LaterboxDestination.MoviesViewingHistory.route)
                                },
                                onRefreshMovies = {
                                    appContainer?.connectivityObserver?.refresh(immediateOfflineWhenDisconnected = false)
                                    moviesHomeViewModel.refresh()
                                },
                                onOpenSearch = {
                                    navController.navigate(
                                        LaterboxDestination.MoviesCatalogue.createRoute(
                                            focusSearch = true
                                        )
                                    )
                                },
                                onOpenCatalogue = { kind, genre ->
                                    val queryArg = moviesUiState.activeSearchQuery.takeIf { it.isNotBlank() }
                                    val sortArg = moviesUiState.selectedSort.takeIf { it != com.laterbox.app.movies.domain.model.CatalogueSort.POPULAR }?.wireValue
                                    val countryArg = moviesUiState.selectedCountry.takeUnless { it == "All" }
                                    navController.navigate(
                                        LaterboxDestination.MoviesCatalogue.createRoute(
                                            kind = kind?.wireValue,
                                            genre = genre,
                                            query = queryArg,
                                            sort = sortArg,
                                            country = countryArg
                                        )
                                    )
                                },
                                onOpenCatalogueWithSort = { kind, genre, sort, country ->
                                    navController.navigate(
                                        LaterboxDestination.MoviesCatalogue.createRoute(
                                            kind = kind?.wireValue,
                                            genre = genre,
                                            sort = sort?.wireValue,
                                            country = country
                                        )
                                    )
                                },
                                onOpenDetail = { providerId, titleId ->
                                    navController.navigate(
                                        LaterboxDestination.MovieDetail.createRoute(providerId, titleId)
                                    )
                                },
                                onOpenPlayer = { providerId, titleId, seasonNumber, episodeNumber ->
                                    context.startActivity(
                                        com.laterbox.app.movies.playback.PlayerActivity.createStreamIntent(
                                            context = context,
                                            providerId = providerId,
                                            titleId = titleId,
                                            seasonNumber = seasonNumber,
                                            episodeNumber = episodeNumber
                                        )
                                    )
                                },
                                onToggleWatchlist = moviesHomeViewModel::toggleWatchlist,
                                onToggleSampleFixtures = moviesHomeViewModel::setSampleFixturesOnly,
                                onSaveMovieBoxBaseUrl = moviesHomeViewModel::setMovieBoxBaseUrl,
                                onSearchQueryChange = moviesHomeViewModel::onSearchQueryChange,
                                onSearchFocusChange = moviesHomeViewModel::setSearchFocused,
                                onSubmitSearch = moviesHomeViewModel::submitInlineSearch,
                                onClearSearch = moviesHomeViewModel::clearInlineSearch,
                                onClearSearchHistory = moviesHomeViewModel::clearSearchHistory,
                                onSelectKind = moviesHomeViewModel::selectKind,
                                onSelectGenre = moviesHomeViewModel::selectGenre,
                                onSelectCountry = moviesHomeViewModel::selectCountry,
                                onSelectShortcut = moviesHomeViewModel::selectShortcut,
                                onSelectSort = moviesHomeViewModel::selectSort,
                                onResetFilters = moviesHomeViewModel::resetFilters,
                                onLoadMoreFiltered = moviesHomeViewModel::loadMoreFiltered,
                                onRetryFiltered = moviesHomeViewModel::retryFiltered,
                                onRetryFilteredNextPage = moviesHomeViewModel::retryFilteredNextPage,
                                onSelectLanguage = moviesHomeViewModel::selectLanguage,
                                onSelectYear = moviesHomeViewModel::selectYear,
                                onSelectRuntimeBucket = moviesHomeViewModel::selectRuntimeBucket,
                                onRerollSurprise = moviesHomeViewModel::rerollSurpriseMe,
                                onMarkWatched = moviesHomeViewModel::markWatched,
                                onMarkUnwatched = moviesHomeViewModel::markUnwatched,
                                onHideTitle = moviesHomeViewModel::hideTitle,
                                onAddToCollection = moviesHomeViewModel::addToCollection,
                                onCreateAndAddToCollection = moviesHomeViewModel::createAndAddToCollection,
                                observeMemberCollectionIds = moviesHomeViewModel::observeCollectionIdsForTitle,
                                onToggleCollectionMembership = moviesHomeViewModel::toggleCollectionMembership,
                                onRestartContinueWatching = moviesHomeViewModel::restartFromBeginning,
                                onRemoveContinueWatching = moviesHomeViewModel::removeFromContinueWatching,
                                onMarkContinueWatchingWatched = moviesHomeViewModel::markHistoryEntryWatched,
                                onRemoveRecentlyViewed = moviesHomeViewModel::removeRecentlyViewed,
                                onOpenCollection = { colId, colName ->
                                    navController.navigate(
                                        LaterboxDestination.CollectionDetail.createRoute(colId, colName)
                                    )
                                },
                                onClearActionFeedback = moviesHomeViewModel::clearActionFeedback,
                                remoteConfig = remoteConfig,
                                recommendationsEnabled = recommendationsEnabled,
                                dismissedAnnouncementIds = dismissedAnnouncementIds,
                                onRemoteAction = handleRemoteAction,
                                onDismissRemoteAnnouncement = { id -> remoteConfigManager?.dismissAnnouncement(id) },
                                onRecordCardExposure = moviesHomeViewModel::recordCardExposure,
                                onRecordRecommendationClick = { summary, railId ->
                                    moviesHomeViewModel.recordRecommendationClickFeedback(summary, railId, action = "open")
                                },
                                onSetTitleReaction = moviesHomeViewModel::setTitleReaction,
                                onSetHistoryTitleReaction = moviesHomeViewModel::setHistoryTitleReaction,
                                onDismissCloudPersonalizationBanner = moviesHomeViewModel::dismissCloudPersonalizationBanner,
                                onOpenPersonalizationPrivacySettings = {
                                    navController.navigate(LaterboxDestination.SettingsRemindersAi.route)
                                },
                                onOptOutCloudPersonalization = moviesHomeViewModel::optOutCloudPersonalization,
                                continueWatchingStateFlow = moviesHomeViewModel.continueWatchingState,
                                heroCarouselStateFlow = moviesHomeViewModel.heroCarouselState,
                                catalogueRowsStateFlow = moviesHomeViewModel.catalogueRowsState,
                                moviesHomeListState = moviesHomeListState,
                                moviesFilteredListState = moviesFilteredListState,
                                moviesScrollToTopSignal = scrollToTopByRoute.getValue(LaterboxDestination.Movies.route),
                                onOpenLinkDetail = { targetId ->
                                    coroutineScope.launch {
                                        val app = context.applicationContext as? LaterboxApplication
                                        try {
                                            val link = app?.container?.linkRepository?.getLinkById(targetId)?.first()
                                            if (link != null) {
                                                openUnifiedDetailSheet(link, DetailSheetTab.DETAILS)
                                            }
                                        } catch (_: Exception) {}
                                    }
                                },
                                onOpenVideoAsset = { asset ->
                                    if (asset.mediaType == com.laterbox.app.media.domain.model.MediaType.VIDEO) {
                                        context.startActivity(
                                            com.laterbox.app.movies.playback.PlayerActivity.createLocalVideoIntent(
                                                context = context,
                                                assetId = asset.id
                                            )
                                        )
                                    } else {
                                        activeViewerAsset = asset
                                    }
                                },
                                onOpenSeries = { series ->
                                    downloadsViewModel.onSeriesOpened(series.seriesKey)
                                    navController.navigate(
                                        LaterboxDestination.DownloadedSeriesDetail.createRoute(series.seriesKey)
                                    )
                                },
                                playbackPreferences = remember(preferences) {
                                    com.laterbox.app.movies.ui.PlayerPlaybackPreferences(
                                        autoplayNextEpisode = preferences.moviesAutoplayNextEpisode,
                                        autoplayCountdownSeconds = preferences.moviesAutoplayCountdownSeconds,
                                        showSkipButtons = preferences.moviesShowSkipButtons,
                                        autoSkipIntro = preferences.moviesAutoSkipIntro,
                                        autoSkipCredits = preferences.moviesAutoSkipCredits,
                                        defaultQualityHeight = preferences.moviesDefaultQualityHeight,
                                        subtitleStyle = preferences.toSubtitleStyleConfig(),
                                        ambientModeEnabled = preferences.moviesAmbientModeEnabled
                                    )
                                },
                                onSubtitleStyleChange = settingsViewModel::setSubtitleStyleConfig,
                                downloadsListState = downloadsListState,
                                downloadsScrollToTopSignal = scrollToTopByRoute.getValue(LaterboxDestination.Movies.route)
                            )
                        }

                        // First-class Watchlist destination accessible from Watch contextual dock and Profile Library
                        composable(LaterboxDestination.MoviesWatchlist.route) {
                            val watchlistVm: com.laterbox.app.movies.ui.MoviesHomeViewModel = viewModel(
                                viewModelStoreOwner = rootViewModelStoreOwner,
                                factory = AppViewModelProvider.Factory
                            )
                            val watchlistUiState by watchlistVm.uiState.collectAsStateWithLifecycle()
                            com.laterbox.app.movies.ui.MoviesWatchlistScreen(
                                watchlist = watchlistUiState.watchlist,
                                offlineMatches = watchlistUiState.offlineMatches,
                                collections = watchlistUiState.collections,
                                isLoading = watchlistUiState.isLoading,
                                onBackClick = { navController.popBackStack() },
                                onExploreClick = { navigateTopLevel(LaterboxDestination.Movies.route) },
                                onOpenDetail = { providerId, titleId ->
                                    navController.navigate(
                                        LaterboxDestination.MovieDetail.createRoute(providerId, titleId)
                                    )
                                },
                                onToggleWatchlist = watchlistVm::toggleWatchlist,
                                onMarkWatched = watchlistVm::markWatched,
                                onMarkUnwatched = watchlistVm::markUnwatched,
                                completedTitleIds = watchlistUiState.completedTitleIds,
                                onHideTitle = watchlistVm::hideTitle,
                                onAddToCollection = watchlistVm::addToCollection,
                                onCreateAndAddToCollection = watchlistVm::createAndAddToCollection,
                                observeMemberCollectionIds = watchlistVm::observeCollectionIdsForTitle,
                                onToggleCollectionMembership = watchlistVm::toggleCollectionMembership,
                                titleReactions = watchlistUiState.titleReactions,
                                onSetTitleReaction = watchlistVm::setTitleReaction,
                                showHeader = true,
                                onOpenViewingHistory = {
                                    navController.navigate(LaterboxDestination.MoviesViewingHistory.route)
                                }
                            )
                        }

                        // Profile tab destination (Account, History carousel, Library rows, Legal footer)
                        composable(LaterboxDestination.Profile.route) {
                            val profileViewModel: com.laterbox.app.ui.profile.ProfileViewModel = viewModel(factory = AppViewModelProvider.Factory)
                            val profileUiState by profileViewModel.uiState.collectAsStateWithLifecycle()
                            val accountBusy by settingsViewModel.accountActionBusy.collectAsStateWithLifecycle()
                            var showProfileAuthDialog by remember { mutableStateOf(false) }
                            var profileAuthCreateMode by remember { mutableStateOf(false) }

                            com.laterbox.app.ui.profile.ProfileScreen(
                                uiState = profileUiState,
                                unreadNotificationsCount = unreadNotificationCount,
                                onNotificationsClick = {
                                    navController.navigate(LaterboxDestination.NotificationHistory.route)
                                },
                                onSettingsClick = {
                                    navController.navigate(LaterboxDestination.Settings.route)
                                },
                                localDisplayName = preferences.userName,
                                localPhotoUri = preferences.accountPhotoUrl,
                                onUpdateDisplayName = { name ->
                                    settingsViewModel.setUserName(name)
                                    toastController.showSuccess("Profile updated")
                                },
                                onUpdateProfilePhoto = { uri ->
                                    settingsViewModel.setLocalProfilePhotoUri(uri)
                                    toastController.showSuccess(if (uri != null) "Profile photo updated" else "Profile photo removed")
                                },
                                onOpenHistory = {
                                    navController.navigate(LaterboxDestination.MoviesViewingHistory.route)
                                },
                                onOpenHistoryEntry = { entry ->
                                    navController.navigate(
                                        LaterboxDestination.MovieDetail.createRoute(
                                            entry.primaryItem.providerId,
                                            entry.primaryItem.titleId
                                        )
                                    )
                                },
                                onOpenLikedTitles = {
                                    navController.navigate(LaterboxDestination.MoviesLikedTitles.route)
                                },
                                onOpenWatchlist = {
                                    navController.navigate(LaterboxDestination.MoviesWatchlist.route)
                                },
                                onOpenCollections = navigateToProfileCollections,
                                onOpenCollection = { item ->
                                    navController.navigate(
                                        LaterboxDestination.CollectionDetail.createRoute(
                                            collectionId = item.collection.id,
                                            collectionName = item.collection.name
                                        )
                                    )
                                },
                                onCreateCollection = { name ->
                                    profileViewModel.createCollection(name)
                                    toastController.showSuccess("Created \"$name\"")
                                },
                                onRenameCollection = { id, name ->
                                    profileViewModel.renameCollection(id, name)
                                    toastController.showSuccess("Renamed collection")
                                },
                                onDeleteCollection = { id ->
                                    profileViewModel.deleteCollection(id)
                                    toastController.showSuccess("Deleted collection")
                                },
                                scrollToCollectionsSignal = scrollToProfileCollections,
                                scrollToTopSignal = scrollToTopByRoute.getValue(LaterboxDestination.Profile.route),
                                onOpenPrivacyPolicy = {
                                    BrowserLauncher.openUrl(
                                        context,
                                        "${LaterboxDeepLinks.CANONICAL_ORIGIN}/privacy",
                                        colors
                                    )
                                },
                                onOpenTermsOfService = {
                                    BrowserLauncher.openUrl(
                                        context,
                                        "${LaterboxDeepLinks.CANONICAL_ORIGIN}/terms",
                                        colors
                                    )
                                }
                            )

                            com.laterbox.app.ui.settings.SettingsAccountDialogs(
                                showAccountAuthDialog = showProfileAuthDialog,
                                showDeleteCloudConfirm = false,
                                accountState = accountSessionState,
                                isBusy = accountBusy,
                                onDismissAuth = { showProfileAuthDialog = false },
                                onDismissDeleteConfirm = {},
                                onSignInWithEmail = settingsViewModel::signInWithEmail,
                                onCreateAccountWithEmail = settingsViewModel::createAccountWithEmail,
                                onSendPasswordReset = settingsViewModel::sendPasswordReset,
                                onConfirmDeleteCloudData = {},
                                initialCreateMode = profileAuthCreateMode
                            )
                        }

                        // Liked Titles destination from Profile > Library
                        composable(LaterboxDestination.MoviesLikedTitles.route) {
                            val profileViewModel: com.laterbox.app.ui.profile.ProfileViewModel = viewModel(factory = AppViewModelProvider.Factory)
                            val profileUiState by profileViewModel.uiState.collectAsStateWithLifecycle()
                            com.laterbox.app.movies.ui.LikedTitlesScreen(
                                likedTitles = profileUiState.likedTitles,
                                onBackClick = { navController.popBackStack() },
                                onOpenDetail = { providerId, titleId ->
                                    navController.navigate(
                                        LaterboxDestination.MovieDetail.createRoute(providerId, titleId)
                                    )
                                },
                                onUnlikeTitle = profileViewModel::unlikeTitle
                            )
                        }

                        // Movies & TV Catalogue + Search
                        composable(
                            route = LaterboxDestination.MoviesCatalogue.route,
                            arguments = listOf(
                                navArgument("kind") { type = NavType.StringType; defaultValue = ""; nullable = true },
                                navArgument("genre") { type = NavType.StringType; defaultValue = ""; nullable = true },
                                navArgument("query") { type = NavType.StringType; defaultValue = ""; nullable = true },
                                navArgument("sort") { type = NavType.StringType; defaultValue = ""; nullable = true },
                                navArgument("country") { type = NavType.StringType; defaultValue = ""; nullable = true },
                                navArgument("focusSearch") { type = NavType.BoolType; defaultValue = false }
                            )
                        ) { backStackEntry ->
                            val rawKind = backStackEntry.arguments?.getString("kind")
                                ?.takeIf { it.isNotBlank() }
                            val rawGenre = backStackEntry.arguments?.getString("genre")
                                ?.takeIf { it.isNotBlank() }
                            val rawQuery = backStackEntry.arguments?.getString("query")
                                ?.takeIf { it.isNotBlank() }
                            val rawSort = backStackEntry.arguments?.getString("sort")
                                ?.takeIf { it.isNotBlank() }
                            val rawCountry = backStackEntry.arguments?.getString("country")
                                ?.takeIf { it.isNotBlank() }
                            val focusSearch = backStackEntry.arguments?.getBoolean("focusSearch") == true
                            val initialKind = rawKind?.let { com.laterbox.app.movies.domain.model.MediaKind.fromWire(it) }
                            val initialSort = com.laterbox.app.movies.domain.model.CatalogueSort.fromWire(rawSort)
                            val moviesCatalogueViewModel: com.laterbox.app.movies.ui.MoviesCatalogueViewModel = viewModel(factory = AppViewModelProvider.Factory)

                            LaunchedEffect(backStackEntry.id) {
                                moviesCatalogueViewModel.initialize(
                                    sessionKey = backStackEntry.id,
                                    initialKind = initialKind,
                                    initialGenre = rawGenre,
                                    initialQuery = rawQuery,
                                    initialSort = initialSort,
                                    initialCountry = rawCountry
                                )
                            }

                            val catState by moviesCatalogueViewModel.uiState.collectAsState()
                            val markingWatchedState by moviesCatalogueViewModel.markingWatchedState.collectAsState()
                            LaunchedEffect(markingWatchedState) {
                                when (val state = markingWatchedState) {
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.InProgress -> {
                                        toastController.showLoading(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                    }
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.Completed -> {
                                        toastController.showSuccess(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                        moviesCatalogueViewModel.clearMarkingWatchedState()
                                    }
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.Failed -> {
                                        toastController.showError(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                        moviesCatalogueViewModel.clearMarkingWatchedState()
                                    }
                                    com.laterbox.app.movies.ui.MarkingWatchedToastState.Idle -> Unit
                                }
                            }
                            LaunchedEffect(catState.actionFeedbackMessage) {
                                val msg = catState.actionFeedbackMessage ?: return@LaunchedEffect
                                toastController.showSuccess(msg)
                                moviesCatalogueViewModel.clearActionFeedback()
                            }
                            LaunchedEffect(catState.actionErrorMessage) {
                                val err = catState.actionErrorMessage ?: return@LaunchedEffect
                                toastController.showError(err)
                                moviesCatalogueViewModel.clearActionError()
                            }
                            com.laterbox.app.movies.ui.MoviesCatalogueScreen(
                                uiState = catState,
                                onBackClick = { navController.popBackStack() },
                                onQueryChange = moviesCatalogueViewModel::onQueryChange,
                                onSearchFocusChange = moviesCatalogueViewModel::onSearchFocusChange,
                                onSubmitSearch = moviesCatalogueViewModel::submitSearch,
                                onClearSearch = moviesCatalogueViewModel::clearSearch,
                                onSelectKind = moviesCatalogueViewModel::selectKind,
                                onSelectGenre = moviesCatalogueViewModel::selectGenre,
                                onSelectCountry = moviesCatalogueViewModel::selectCountry,
                                onSelectShortcut = moviesCatalogueViewModel::selectShortcut,
                                onSelectSort = moviesCatalogueViewModel::selectSort,
                                onResetFilters = moviesCatalogueViewModel::resetFilters,
                                onLoadNextPage = moviesCatalogueViewModel::loadNextPage,
                                onRetry = moviesCatalogueViewModel::retry,
                                onRetryNextPage = moviesCatalogueViewModel::retryNextPage,
                                onClearSearchHistory = moviesCatalogueViewModel::clearSearchHistory,
                                onOpenDetail = { providerId, titleId ->
                                    val cleanProvider = providerId.trim()
                                    val cleanId = titleId.trim()
                                    if (cleanProvider.isNotBlank() &&
                                        cleanId.isNotBlank() &&
                                        !cleanId.equals("0", ignoreCase = true) &&
                                        !cleanId.equals("None", ignoreCase = true) &&
                                        !cleanId.equals("null", ignoreCase = true)
                                    ) {
                                        navController.navigate(
                                            LaterboxDestination.MovieDetail.createRoute(cleanProvider, cleanId)
                                        )
                                    }
                                },
                                onSelectLanguage = moviesCatalogueViewModel::selectLanguage,
                                onSelectYear = moviesCatalogueViewModel::selectYear,
                                onSelectRuntimeBucket = moviesCatalogueViewModel::selectRuntimeBucket,
                                onToggleWatchlist = moviesCatalogueViewModel::toggleWatchlist,
                                onMarkWatched = moviesCatalogueViewModel::markWatched,
                                onMarkUnwatched = moviesCatalogueViewModel::markUnwatched,
                                onHideTitle = moviesCatalogueViewModel::hideTitle,
                                onAddToCollection = moviesCatalogueViewModel::addToCollection,
                                onCreateAndAddToCollection = moviesCatalogueViewModel::createAndAddToCollection,
                                observeMemberCollectionIds = moviesCatalogueViewModel::observeCollectionIdsForTitle,
                                onToggleCollectionMembership = moviesCatalogueViewModel::toggleCollectionMembership,
                                onSetTitleReaction = moviesCatalogueViewModel::setTitleReaction,
                                onClearActionFeedback = moviesCatalogueViewModel::clearActionFeedback,
                                autoFocusSearch = focusSearch
                            )
                        }

                        // Movie & Series Detail
                        composable(
                            route = LaterboxDestination.MovieDetail.route,
                            arguments = listOf(
                                navArgument("providerId") { type = NavType.StringType },
                                navArgument("titleId") { type = NavType.StringType }
                            )
                        ) { backStackEntry ->
                            val providerId = backStackEntry.arguments?.getString("providerId").orEmpty()
                            val titleId = backStackEntry.arguments?.getString("titleId").orEmpty()
                            val movieDetailViewModel: com.laterbox.app.movies.ui.MovieDetailViewModel = viewModel(factory = AppViewModelProvider.Factory)
                            LaunchedEffect(providerId, titleId) {
                                movieDetailViewModel.load(providerId, titleId)
                            }
                            val detailState by movieDetailViewModel.uiState.collectAsState()
                            val markingWatchedState by movieDetailViewModel.markingWatchedState.collectAsState()
                            LaunchedEffect(markingWatchedState) {
                                when (val state = markingWatchedState) {
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.InProgress -> {
                                        toastController.showLoading(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                    }
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.Completed -> {
                                        toastController.showSuccess(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                        movieDetailViewModel.clearMarkingWatchedState()
                                    }
                                    is com.laterbox.app.movies.ui.MarkingWatchedToastState.Failed -> {
                                        toastController.showError(
                                            message = state.message,
                                            dedupeKey = "mark_watched_progress"
                                        )
                                        movieDetailViewModel.clearMarkingWatchedState()
                                    }
                                    com.laterbox.app.movies.ui.MarkingWatchedToastState.Idle -> Unit
                                }
                            }
                            LaunchedEffect(detailState.actionFeedbackMessage) {
                                val msg = detailState.actionFeedbackMessage ?: return@LaunchedEffect
                                toastController.showSuccess(msg)
                                movieDetailViewModel.clearActionFeedback()
                            }
                            LaunchedEffect(detailState.actionErrorMessage) {
                                val err = detailState.actionErrorMessage ?: return@LaunchedEffect
                                toastController.showError(err)
                                movieDetailViewModel.clearActionError()
                            }
                            com.laterbox.app.movies.ui.MovieDetailScreen(
                                uiState = detailState,
                                onBackClick = { navController.popBackStack() },
                                onRetry = { movieDetailViewModel.load(providerId, titleId, forceRefresh = true) },
                                onToggleWatchlist = movieDetailViewModel::toggleWatchlist,
                                onPlayClick = { seasonNum, epNum ->
                                    val resolvedSummary = detailState.details?.summary
                                    val targetProvider = resolvedSummary?.providerId ?: providerId
                                    val targetId = resolvedSummary?.id ?: titleId
                                    if (targetProvider.isNotBlank() && targetId.isNotBlank()) {
                                        context.startActivity(
                                            com.laterbox.app.movies.playback.PlayerActivity.createStreamIntent(
                                                context = context,
                                                providerId = targetProvider,
                                                titleId = targetId,
                                                seasonNumber = seasonNum,
                                                episodeNumber = epNum
                                            )
                                        )
                                    }
                                },
                                onSelectSeason = movieDetailViewModel::selectSeason,
                                onSelectEpisodeRange = movieDetailViewModel::selectOnePieceEpisodeRange,
                                onRequestEpisodeSizes = movieDetailViewModel::requestSeasonEpisodeSizes,
                                onOpenRelated = { relProvider, relId ->
                                    if (relProvider.isNotBlank() && relId.isNotBlank()) {
                                        navController.navigate(
                                            LaterboxDestination.MovieDetail.createRoute(relProvider, relId)
                                        )
                                    }
                                },
                                onOpenExternalUrl = { url ->
                                    BrowserLauncher.openUrl(context, url, colors)
                                },
                                onDownloadSource = movieDetailViewModel::downloadSource,
                                onDismissDownloadStatus = movieDetailViewModel::clearDownloadStatus,
                                onRetryPlaybackCheck = movieDetailViewModel::retryPlaybackCheck,
                                onRetryEpisodes = movieDetailViewModel::retrySeasonEpisodes,
                                onUnlinkProviderLink = movieDetailViewModel::unlinkProviderLink,
                                onCastMemberClick = movieDetailViewModel::openCastMember,
                                onDismissPersonSheet = movieDetailViewModel::dismissPersonSheet,
                                onDownloadEpisodesBatch = movieDetailViewModel::downloadEpisodesBatch,
                                onRequestDownloadAll = movieDetailViewModel::prepareDownloadAllScope,
                                onConfirmBulkDownload = movieDetailViewModel::confirmBulkDownload,
                                onDismissBulkDownloadPreflight = movieDetailViewModel::dismissBulkDownloadPreflight,
                                onPauseDownloadBatch = movieDetailViewModel::pauseDownloadBatch,
                                onResumeDownloadBatch = movieDetailViewModel::resumeDownloadBatch,
                                onRetryFailedDownloadBatch = movieDetailViewModel::retryFailedDownloadBatch,
                                onCancelDownloadBatch = movieDetailViewModel::cancelDownloadBatch,
                                onPlayTrailerClick = movieDetailViewModel::onPlayTrailerClick,
                                onStopTrailer = movieDetailViewModel::onStopTrailer,
                                onToggleTrailerMute = movieDetailViewModel::onToggleTrailerMute,
                                onSetTrailerFullscreen = movieDetailViewModel::onSetTrailerFullscreen,
                                onRecordTrailerProgress = movieDetailViewModel::onRecordTrailerProgress,
                                onTrailerPlaybackError = movieDetailViewModel::onTrailerPlaybackError,
                                onMarkWatched = movieDetailViewModel::markTitleWatched,
                                onMarkUnwatched = movieDetailViewModel::markTitleUnwatched,
                                onRestartFromBeginning = movieDetailViewModel::restartTitleFromBeginning,
                                onRemoveFromContinueWatching = movieDetailViewModel::removeFromContinueWatching,
                                onSetTitleHidden = { hidden ->
                                    movieDetailViewModel.setTitleHidden(hidden)
                                    if (hidden) {
                                        navController.popBackStack()
                                    }
                                },
                                onToggleEpisodeWatched = movieDetailViewModel::toggleEpisodeWatched,
                                onToggleCollectionMembership = movieDetailViewModel::toggleCollectionMembership,
                                onCreateAndAddToCollection = movieDetailViewModel::createAndAddToCollection,
                                onScheduleViewingReminder = movieDetailViewModel::scheduleViewingReminder,
                                onDismissViewingReminder = movieDetailViewModel::dismissViewingReminder,
                                onToggleMuteSeriesReminders = movieDetailViewModel::toggleMuteSeriesReminders,
                                onClearActionFeedback = movieDetailViewModel::clearActionFeedback,
                                onEpisodeDownloadClick = movieDetailViewModel::onEpisodeDownloadButtonClick,
                                onSelectEpisodeDownloadSource = movieDetailViewModel::startEpisodeDownloadWithSource,
                                onDismissEpisodeResolutionPicker = movieDetailViewModel::dismissEpisodeResolutionPicker,
                                onSetTitleReaction = movieDetailViewModel::setTitleReaction,
                                onSetRelatedTitleReaction = movieDetailViewModel::setRelatedTitleReaction,
                                onMarkRelatedWatched = movieDetailViewModel::markRelatedWatched,
                                onMarkRelatedUnwatched = movieDetailViewModel::markRelatedUnwatched,
                                onHideRelatedTitle = movieDetailViewModel::hideRelatedTitle,
                                onLoadRelatedCollectionMembership = movieDetailViewModel::loadRelatedCollectionMembership,
                                onToggleRelatedCollectionMembership = movieDetailViewModel::toggleRelatedCollectionMembership,
                                onCreateAndAddRelatedToCollection = movieDetailViewModel::createAndAddRelatedToCollection,
                                onScheduleRelatedViewingReminder = movieDetailViewModel::scheduleRelatedViewingReminder,
                                onAskAssistant = if (effectiveAssistantEnabled) openAssistantWithContext else null
                            )
                        }

                        // Legacy Fullscreen Video Player route redirects cleanly to dedicated PlayerActivity
                        composable(
                            route = LaterboxDestination.MoviePlayer.route,
                            arguments = listOf(
                                navArgument("providerId") { type = NavType.StringType },
                                navArgument("titleId") { type = NavType.StringType },
                                navArgument("season") { type = NavType.IntType; defaultValue = -1 },
                                navArgument("episode") { type = NavType.IntType; defaultValue = -1 }
                            )
                        ) { backStackEntry ->
                            val providerId = backStackEntry.arguments?.getString("providerId").orEmpty()
                            val titleId = backStackEntry.arguments?.getString("titleId").orEmpty()
                            val rawSeason = backStackEntry.arguments?.getInt("season") ?: -1
                            val rawEpisode = backStackEntry.arguments?.getInt("episode") ?: -1
                            val seasonNum = rawSeason.takeIf { it > 0 }
                            val episodeNum = rawEpisode.takeIf { it > 0 }

                            LaunchedEffect(providerId, titleId, seasonNum, episodeNum) {
                                if (providerId.isNotBlank() && titleId.isNotBlank()) {
                                    context.startActivity(
                                        com.laterbox.app.movies.playback.PlayerActivity.createStreamIntent(
                                            context = context,
                                            providerId = providerId,
                                            titleId = titleId,
                                            seasonNumber = seasonNum,
                                            episodeNumber = episodeNum
                                        )
                                    )
                                }
                                navController.popBackStack()
                            }
                        }

                        // Settings Screen (Landing Hub)
                        composable(LaterboxDestination.Settings.route) {
                            val isCheckingUpdate by settingsViewModel.isCheckingUpdate.collectAsState()
                            val availableUpdateInfo by settingsViewModel.updateCheckResult.collectAsState()
                            val localMetrics by settingsViewModel.localMetrics.collectAsState()
                            val accountState by settingsViewModel.accountSessionState.collectAsState()
                            val isAccountBusy by settingsViewModel.accountActionBusy.collectAsState()

                            LaunchedEffect(Unit) {
                                settingsViewModel.refreshLocalMetrics()
                                settingsViewModel.refreshAccountSession()
                            }

                            SettingsScreen(
                                preferences = preferences,
                                onThemeModeChange = settingsViewModel::setThemeMode,
                                onNavigateToAppearanceProfile = { navController.navigate(LaterboxDestination.SettingsAppearanceProfile.route) },
                                onNavigateToRemindersAi = { navController.navigate(LaterboxDestination.SettingsRemindersAi.route) },
                                onNavigateToCaptureShortcuts = { navController.navigate(LaterboxDestination.SettingsCaptureShortcuts.route) },
                                onNavigateToReadingBehavior = { navController.navigate(LaterboxDestination.SettingsReadingBehavior.route) },
                                onNavigateToMediaDownloads = { navController.navigate(LaterboxDestination.SettingsMediaDownloads.route) },
                                onNavigateToMoviesTv = { navController.navigate(LaterboxDestination.SettingsMoviesTv.route) },
                                onNavigateToDataStorage = { navController.navigate(LaterboxDestination.SettingsDataStorage.route) },
                                onNavigateToWeeklyRecap = { navController.navigate(LaterboxDestination.WeeklyRecap.route) },
                                onBackClick = { navController.popBackStack() },
                                isCheckingUpdate = isCheckingUpdate,
                                availableUpdateInfo = availableUpdateInfo,
                                onCheckForUpdates = {
                                    settingsViewModel.checkForUpdates { msg ->
                                        toastController.show(
                                            message = msg,
                                            variant = if (msg.contains("error", ignoreCase = true) || msg.contains("failed", ignoreCase = true)) {
                                                com.laterbox.app.ui.components.LaterboxToastVariant.WARNING
                                            } else {
                                                com.laterbox.app.ui.components.LaterboxToastVariant.NEUTRAL
                                            }
                                        )
                                    }
                                },
                                onDismissUpdateDialog = settingsViewModel::dismissUpdateDialog,
                                onPostponeUpdate = settingsViewModel::postponeUpdate,
                                localMetrics = localMetrics,
                                onResetActivityCounters = settingsViewModel::resetActivityCounters,
                                onResetAnalyticsInstallId = settingsViewModel::resetAnalyticsInstallId,
                                accountState = accountState,
                                isAccountBusy = isAccountBusy,
                                onSignInWithEmail = settingsViewModel::signInWithEmail,
                                onCreateAccountWithEmail = settingsViewModel::createAccountWithEmail,
                                onSendPasswordReset = settingsViewModel::sendPasswordReset,
                                onSyncAccountNow = settingsViewModel::syncAccountNow,
                                onSignOutAccount = settingsViewModel::signOutAndIsolate,
                                onDeleteCloudData = settingsViewModel::deleteCloudEiData,
                                onCloudPersonalizationConsentChange = settingsViewModel::setCloudPersonalizationConsent,
                                onClearAccountMessages = settingsViewModel::clearAccountMessages,
                                developerToolsContent = internalDebugTools?.takeIf { it.isEnabled }?.let { tools ->
                                    {
                                        tools.SettingsDeveloperToolsEntry(
                                            onOpenDeveloperTools = {
                                                navController.navigate(LaterboxDestination.SettingsDeveloperTools.route) {
                                                    launchSingleTop = true
                                                }
                                            },
                                        )
                                    }
                                },
                                onOpenStarterGuide = { showStarterGuideSheet = true }
                            )
                        }

                        // Settings: Appearance & Profile
                        composable(LaterboxDestination.SettingsAppearanceProfile.route) {
                            com.laterbox.app.ui.settings.AppearanceProfileSettingsScreen(
                                preferences = preferences,
                                onThemeModeChange = settingsViewModel::setThemeMode,
                                onFontSizeScaleChange = settingsViewModel::setFontSizeScale,
                                onUserNameChange = settingsViewModel::setUserName,
                                onBackClick = { navController.popBackStack() }
                            )
                        }

                        // Settings: Reminders & AI
                        composable(LaterboxDestination.SettingsRemindersAi.route) {
                            val aiConnectionStatus by settingsViewModel.aiConnectionStatus.collectAsState()
                            com.laterbox.app.ui.settings.RemindersAiSettingsScreen(
                                preferences = preferences,
                                onSmartRemindersEnabledChange = settingsViewModel::setSmartRemindersEnabled,
                                onMorningEveningEnabledChange = settingsViewModel::setMorningEveningEnabled,
                                onMorningTimeChange = settingsViewModel::setMorningTime,
                                onEveningTimeChange = settingsViewModel::setEveningTime,
                                onWeekendRoundupEnabledChange = settingsViewModel::setWeekendRoundupEnabled,
                                onWeekendRoundupTimeChange = settingsViewModel::setWeekendRoundupTime,
                                onDailyDigestEnabledChange = settingsViewModel::setDailyDigestEnabled,
                                onDailyDigestTimeChange = settingsViewModel::setDailyDigestTime,
                                onDailyDigestWeekdaysOnlyChange = settingsViewModel::setDailyDigestWeekdaysOnly,
                                onCustomScheduleEnabledChange = settingsViewModel::setCustomScheduleEnabled,
                                onCustomScheduleDaysChange = settingsViewModel::setCustomScheduleDays,
                                onCustomScheduleTimeChange = settingsViewModel::setCustomScheduleTime,
                                onSmartReminderPersistenceChange = settingsViewModel::setSmartReminderPersistence,
                                aiConnectionStatus = aiConnectionStatus,
                                onTestAiConnection = settingsViewModel::testAiConnection,
                                onSendTestSmartDigest = settingsViewModel::sendTestSmartDigest,
                                onBackClick = { navController.popBackStack() },
                                onAssistantEnabledChange = settingsViewModel::setAssistantEnabled,
                                onAssistantPersonalContextEnabledChange = settingsViewModel::setAssistantPersonalContextEnabled,
                                onCloudPersonalizationConsentChange = settingsViewModel::setCloudPersonalizationConsent,
                                onDeleteCloudPersonalizationData = settingsViewModel::deleteCloudEiData,
                                onResetAiDisclosureConsent = { settingsViewModel.setAssistantAiDisclosureAccepted(false) },
                                onSmartNotificationsExtractionFailureChange = settingsViewModel::setSmartNotificationsExtractionFailure,
                                onSmartNotificationsDownloadFailureChange = settingsViewModel::setSmartNotificationsDownloadFailure,
                                onSmartNotificationsAppHealthChange = settingsViewModel::setSmartNotificationsAppHealth,
                                onSmartNotificationsSummariesChange = settingsViewModel::setSmartNotificationsSummaries,
                                onSmartNotificationsTipsChange = settingsViewModel::setSmartNotificationsTips,
                                onSmartNotificationsMoviesTvChange = settingsViewModel::setSmartNotificationsMoviesTv,
                                onQuietHoursEnabledChange = settingsViewModel::setQuietHoursEnabled,
                                onQuietHoursWindowChange = settingsViewModel::setQuietHoursWindow,
                                onDefaultNotificationsEnabledChange = settingsViewModel::setDefaultNotificationsEnabled,
                                onInboxNotificationsEnabledChange = settingsViewModel::setInboxNotificationsEnabled,
                                onMoviesNotificationsNewEpisodesChange = settingsViewModel::setMoviesNotificationsNewEpisodes,
                                onMoviesNotificationsContinueWatchingChange = settingsViewModel::setMoviesNotificationsContinueWatching,
                                onMoviesNotificationsWatchlistChange = settingsViewModel::setMoviesNotificationsWatchlist,
                                onMoviesNotificationsDiscoveriesChange = settingsViewModel::setMoviesNotificationsDiscoveries,
                                onCustomSmartReminderEnabledChange = settingsViewModel::setCustomSmartReminderEnabled
                            )
                        }

                        // Your Week in Laterbox (Weekly Recap Bento)
                        composable(LaterboxDestination.WeeklyRecap.route) {
                            com.laterbox.app.recap.WeeklyRecapScreen(
                                onBackClick = { navController.popBackStack() }
                            )
                        }

                        // Settings: Capture & Shortcuts
                        composable(LaterboxDestination.SettingsCaptureShortcuts.route) {
                            com.laterbox.app.ui.settings.CaptureShortcutsSettingsScreen(
                                preferences = preferences,
                                onAccessibilityCaptureEnabledChange = settingsViewModel::setAccessibilityCaptureEnabled,
                                onClipboardSuggestionEnabledChange = settingsViewModel::setClipboardSuggestionEnabled,
                                onToggleExcludedPackage = settingsViewModel::toggleExcludedCapturePackage,
                                onBackClick = { navController.popBackStack() }
                            )
                        }

                        // Settings: Reading & Behaviour
                        composable(LaterboxDestination.SettingsReadingBehavior.route) {
                            com.laterbox.app.ui.settings.ReadingBehaviorSettingsScreen(
                                preferences = preferences,
                                onAutoMarkAsReadChange = settingsViewModel::setAutoMarkAsRead,
                                onDefaultCardTapActionChange = settingsViewModel::setDefaultCardTapAction,
                                onInboxViewModeChange = settingsViewModel::setInboxViewMode,
                                onBackClick = { navController.popBackStack() }
                            )
                        }

                        // Settings: Media & Downloads
                        composable(LaterboxDestination.SettingsMediaDownloads.route) {
                            val isUpdatingYtDlp by settingsViewModel.isUpdatingYtDlp.collectAsState()
                            val ytDlpState by settingsViewModel.ytDlpState.collectAsState()
                            val ffmpegState by settingsViewModel.ffmpegState.collectAsState()

                            com.laterbox.app.ui.settings.MediaDownloadsSettingsScreen(
                                preferences = preferences,
                                onMediaDownloadNetworkPolicyChange = settingsViewModel::setMediaDownloadNetworkPolicy,
                                onAutoInspectMediaOnSaveChange = settingsViewModel::setAutoInspectMediaOnSave,
                                onFastEngineEnabledChange = settingsViewModel::setFastEngineEnabled,
                                isUpdatingYtDlp = isUpdatingYtDlp,
                                onUpdateYtDlpClick = {
                                    settingsViewModel.updateYtDlp { msg ->
                                        toastController.showNeutral(msg)
                                    }
                                },
                                ytDlpState = ytDlpState,
                                ffmpegState = ffmpegState,
                                onSendPlaybackDiagnostics = {
                                    settingsViewModel.sendPlaybackDiagnostics { msg ->
                                        toastController.showNeutral(msg)
                                    }
                                },
                                onRetryInitializeEngine = {
                                    settingsViewModel.retryInitializeEngine { msg ->
                                        toastController.showNeutral(msg)
                                    }
                                },
                                onSetCustomExportDirectory = settingsViewModel::setCustomExportDirectory,
                                onClearCustomExportDirectory = settingsViewModel::clearCustomExportDirectory,
                                onBackClick = { navController.popBackStack() }
                            )
                        }

                        // Settings: Movies & TV
                        composable(LaterboxDestination.SettingsMoviesTv.route) {
                            com.laterbox.app.ui.settings.MoviesSettingsScreen(
                                preferences = preferences,
                                onDoubleTapSeekSecondsChange = settingsViewModel::setMoviesDoubleTapSeekSeconds,
                                onSwipeToSeekEnabledChange = settingsViewModel::setMoviesSwipeToSeekEnabled,
                                onSwipeSeekSensitivityChange = settingsViewModel::setMoviesSwipeSeekSensitivity,
                                onBrightnessGestureEnabledChange = settingsViewModel::setMoviesBrightnessGestureEnabled,
                                onVolumeGestureEnabledChange = settingsViewModel::setMoviesVolumeGestureEnabled,
                                onAutoplayNextEpisodeChange = settingsViewModel::setMoviesAutoplayNextEpisode,
                                onAutoplayCountdownSecondsChange = settingsViewModel::setMoviesAutoplayCountdownSeconds,
                                onShowSkipButtonsChange = settingsViewModel::setMoviesShowSkipButtons,
                                onAutoSkipIntroChange = settingsViewModel::setMoviesAutoSkipIntro,
                                onAutoSkipCreditsChange = settingsViewModel::setMoviesAutoSkipCredits,
                                onDefaultQualityHeightChange = settingsViewModel::setMoviesDefaultQualityHeight,
                                onSubtitleStyleChange = settingsViewModel::setSubtitleStyleConfig,
                                onOpenViewingHistory = {
                                    navController.navigate(LaterboxDestination.MoviesViewingHistory.route)
                                },
                                onBackClick = { navController.popBackStack() }
                            )
                        }

                        // Movies & TV Viewing History
                        composable(LaterboxDestination.MoviesViewingHistory.route) {
                            val historyState by settingsViewModel.viewingHistoryUiState.collectAsState()
                            LaunchedEffect(historyState.actionFeedbackMessage) {
                                val msg = historyState.actionFeedbackMessage ?: return@LaunchedEffect
                                toastController.showSuccess(msg)
                                settingsViewModel.clearViewingHistoryFeedback()
                            }
                            LaunchedEffect(historyState.actionErrorMessage) {
                                val err = historyState.actionErrorMessage ?: return@LaunchedEffect
                                toastController.showError(err)
                                settingsViewModel.clearViewingHistoryFeedback()
                            }
                            com.laterbox.app.movies.ui.MoviesViewingHistoryScreen(
                                items = historyState.historyItems,
                                isLoading = historyState.isLoading,
                                offlineMatches = historyState.offlineMatches,
                                onBackClick = { navController.popBackStack() },
                                onOpenDetail = { histProviderId, histTitleId ->
                                    navController.navigate(
                                        LaterboxDestination.MovieDetail.createRoute(histProviderId, histTitleId)
                                    )
                                },
                                onOpenPlayer = { histProviderId, histTitleId, histSeason, histEp ->
                                    context.startActivity(
                                        com.laterbox.app.movies.playback.PlayerActivity.createStreamIntent(
                                            context = context,
                                            providerId = histProviderId,
                                            titleId = histTitleId,
                                            seasonNumber = histSeason,
                                            episodeNumber = histEp
                                        )
                                    )
                                },
                                onDeleteItem = settingsViewModel::deleteViewingHistoryEntry,
                                onClearHistory = settingsViewModel::clearViewingHistory,
                                recentlyViewed = historyState.recentlyViewed,
                                hiddenTitles = historyState.hiddenTitles,
                                onUnhideTitle = settingsViewModel::unhideMovieTitle,
                                onRemoveRecentlyViewed = settingsViewModel::removeRecentlyViewed,
                                onClearRecentlyViewed = settingsViewModel::clearRecentlyViewed,
                                seriesMetadataByKey = historyState.seriesMetadataByKey
                            )
                        }

                        // Settings: Data & Storage (includes App Storage footprint & safe cache cleanup)
                        composable(LaterboxDestination.SettingsDataStorage.route) {
                            val storageReport by settingsViewModel.appStorageReport.collectAsState()
                            val isStorageLoading by settingsViewModel.isStorageLoading.collectAsState()
                            val isClearingSafeCache by settingsViewModel.isClearingSafeCache.collectAsState()
                            val storageFeedback by settingsViewModel.storageFeedbackMessage.collectAsState()
                            val storageError by settingsViewModel.storageErrorMessage.collectAsState()

                            com.laterbox.app.ui.settings.DataStorageSettingsScreen(
                                onExportBackup = settingsViewModel::exportBackup,
                                onImportBackup = settingsViewModel::importBackup,
                                onBackClick = { navController.popBackStack() },
                                storageReport = storageReport,
                                isStorageLoading = isStorageLoading,
                                isClearingSafeCache = isClearingSafeCache,
                                storageFeedbackMessage = storageFeedback,
                                storageErrorMessage = storageError,
                                onRefreshStorage = settingsViewModel::refreshAppStorage,
                                onClearSafeCache = settingsViewModel::clearSafeCaches,
                                onRunStorageMaintenance = settingsViewModel::runStorageMaintenance,
                                onDismissStorageFeedback = settingsViewModel::dismissStorageFeedback,
                                onManageDownloadsClick = {
                                    downloadsParentTab = DockedNavDestination.WATCH
                                    navController.navigate(LaterboxDestination.Downloads.route) {
                                        launchSingleTop = true
                                    }
                                }
                            )
                        }

                        // Settings: Internal Developer Tools (no-op in public flavor)
                        composable(LaterboxDestination.SettingsDeveloperTools.route) {
                            val isCheckingUpdate by settingsViewModel.isCheckingUpdate.collectAsState()
                            if (appContainer != null && internalDebugTools?.isEnabled == true) {
                                internalDebugTools.DeveloperToolsDestinationScreen(
                                    appContainer = appContainer,
                                    onBackClick = { navController.popBackStack() },
                                    onCheckForUpdates = {
                                        settingsViewModel.checkForUpdates { msg ->
                                            toastController.show(
                                                message = msg,
                                                variant = if (msg.contains("error", ignoreCase = true) || msg.contains("failed", ignoreCase = true)) {
                                                    com.laterbox.app.ui.components.LaterboxToastVariant.WARNING
                                                } else {
                                                    com.laterbox.app.ui.components.LaterboxToastVariant.NEUTRAL
                                                }
                                            )
                                        }
                                    },
                                    isCheckingUpdate = isCheckingUpdate,
                                )
                            }
                        }

                        // Notification History Screen
                        composable(LaterboxDestination.NotificationHistory.route) {
                            val notificationHistoryViewModel: com.laterbox.app.ui.notifications.NotificationHistoryViewModel = viewModel(factory = AppViewModelProvider.Factory)
                            com.laterbox.app.ui.notifications.NotificationHistoryScreen(
                                viewModel = notificationHistoryViewModel,
                                onNavigateBack = { navController.popBackStack() },
                                onOpenUrl = { url, linkId ->
                                    BrowserLauncher.openUrl(context, url, colors)
                                    if (linkId != null) {
                                        inboxViewModel.onLinkOpened(linkId)
                                    }
                                },
                                onMenuClick = openMenuHandler
                            )
                        }
                    }
                    }

                    // Persistent Bottom Chrome: Multi-Surface Floating Notice + In-App Mini-Player + Docked 4-Tab Navigation Bar
                    val isChatRoute = currentRoute?.startsWith("chat") == true
                    val showGlobalMiniPlayer = hasActiveMiniPlayer && !isChatRoute
                    val currentSurface = when {
                        currentRoute == LaterboxDestination.Home.route -> com.laterbox.app.remoteconfig.RemoteUiSurface.INBOX
                        currentRoute == LaterboxDestination.Inbox.route -> com.laterbox.app.remoteconfig.RemoteUiSurface.INBOX
                        currentRoute == LaterboxDestination.Collections.route -> com.laterbox.app.remoteconfig.RemoteUiSurface.COLLECTIONS
                        currentRoute == LaterboxDestination.Movies.route -> com.laterbox.app.remoteconfig.RemoteUiSurface.MOVIES
                        currentRoute == LaterboxDestination.Downloads.route -> com.laterbox.app.remoteconfig.RemoteUiSurface.DOWNLOADS
                        currentRoute == LaterboxDestination.Archive.route -> com.laterbox.app.remoteconfig.RemoteUiSurface.ARCHIVE
                        isChatRoute -> com.laterbox.app.remoteconfig.RemoteUiSurface.ASSISTANT
                        else -> null
                    }
                    val activeSurfaceNotices = if (currentSurface != null && !isImmersivePlayerRoute && !isImeVisible) {
                        remoteConfig.activeAnnouncementsForSurface(
                            surface = currentSurface,
                            dismissedIds = dismissedAnnouncementIds,
                        )
                    } else {
                        emptyList()
                    }
                    val floatingOverlayChoice = if (!isImmersivePlayerRoute && !isImeVisible && adaptiveUpdatePrompt?.isBlocking != true) {
                        com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.selectBottomFloatingOverlay(
                            versionPolicy = remoteConfig.versionPolicy,
                            currentVersionCode = com.laterbox.app.BuildConfig.VERSION_CODE,
                            dismissedUpdateInSession = sessionDismissedRecommendedUpdate,
                            activeSurfaceNotices = activeSurfaceNotices,
                        )
                    } else {
                        com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.BottomFloatingOverlayChoice.NONE
                    }
                    val showBottomOverlayColumn = showGlobalMiniPlayer ||
                        showHandsetBottomBar ||
                        floatingOverlayChoice != com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.BottomFloatingOverlayChoice.NONE
                    LaunchedEffect(showBottomOverlayColumn) {
                        if (!showBottomOverlayColumn) bottomChromeHeightPx = 0
                    }
                    if (isFestivePrimaryDestination && !isImmersivePlayerRoute && festiveState.isSnowEnabled) {
                        com.laterbox.app.festive.FestiveSnowfallLayer(
                            intensity = festiveState.snowIntensity,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (showBottomOverlayColumn) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .onSizeChanged { bottomChromeHeightPx = it.height },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val needsNavInsets = !showHandsetBottomBar && !showGlobalMiniPlayer
                            val floatingOverlayModifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .let { mod ->
                                    if (needsNavInsets) {
                                        mod.windowInsetsPadding(
                                            WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                                        )
                                    } else {
                                        mod
                                    }
                                }
                            when (floatingOverlayChoice) {
                                com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.BottomFloatingOverlayChoice.NOTICE_DECK -> {
                                    com.laterbox.app.remoteconfig.RemoteFloatingNoticeDeck(
                                        notices = activeSurfaceNotices,
                                        onActionClick = handleRemoteAction,
                                        onDismissClick = { id -> remoteConfigManager?.dismissAnnouncement(id) },
                                        modifier = floatingOverlayModifier,
                                    )
                                }
                                com.laterbox.app.remoteconfig.RemoteConfigLayoutHelper.BottomFloatingOverlayChoice.NONE -> Unit
                            }
                            if (showGlobalMiniPlayer) {
                                GlobalMiniPlayerSlot(
                                    showHandsetBottomBar = showHandsetBottomBar,
                                    context = context
                                )
                            }

                            if (showHandsetBottomBar) {
                                val hudChatUiState by chatViewModel.uiState.collectAsStateWithLifecycle()
                                val hudSpeechState by chatViewModel.speechState.collectAsStateWithLifecycle()
                                val openFullAssistantFromHud: () -> Unit = {
                                    isAssistantHudExpanded = false
                                    val targetConvId = hudChatUiState.activeConversationId
                                        ?.takeIf { it.isNotBlank() && hudChatUiState.messages.isNotEmpty() }
                                    val targetRoute = LaterboxDestination.Chat.createRoute(
                                        conversationId = targetConvId,
                                        initialPrompt = null
                                    )
                                    navController.navigate(targetRoute) {
                                        launchSingleTop = true
                                    }
                                }

                                if (effectiveAssistantEnabled) {
                                    com.laterbox.app.ui.chat.FloatingAssistantHud(
                                        visible = isAssistantHudExpanded,
                                        uiState = hudChatUiState,
                                        onCollapse = { isAssistantHudExpanded = false },
                                        onOpenFullAssistant = openFullAssistantFromHud,
                                        onComposerTextChange = chatViewModel::onComposerTextChange,
                                        onSendMessage = { chatViewModel.sendCurrentMessage() },
                                        onStopStreaming = { chatViewModel.cancelStreaming() },
                                        onAttachLink = { link -> chatViewModel.insertLinkMention(link) },
                                        onAttachTitle = { titleRef -> chatViewModel.attachTitleReference(titleRef) },
                                        onRemoveAttachedTitle = { key -> chatViewModel.removeAttachedTitle(key) },
                                        onSelectMentionSuggestion = { suggestion -> chatViewModel.selectMentionSuggestion(suggestion) },
                                        onDismissMentionPopover = { chatViewModel.dismissMentionSuggestions() },
                                        onMicClick = { beginDictationFor("CHAT") },
                                        speechState = hudSpeechState,
                                        onStopDictation = { chatViewModel.stopDictationIntoChatDraft() },
                                        onSendDictation = { chatViewModel.sendDictatedChatPrompt() },
                                        onCancelDictation = { chatViewModel.cancelDictation() },
                                        showAudioConsent = pendingAudioConsentTarget == "CHAT",
                                        onAcceptAudioConsent = acceptAudioConsentAndStart,
                                        onDismissAudioConsent = { pendingAudioConsentTarget = null },
                                        onDenyAction = { chatViewModel.dismissMutatingAction() },
                                        onAllowActionOnce = { chatViewModel.confirmMutatingAction() },
                                        onAlwaysAllowAction = { chatViewModel.alwaysAllowMutatingActionInConversation() },
                                        onRetryMessage = { msgId -> chatViewModel.retryMessage(msgId) },
                                        onActionClick = handleAssistantActionClick,
                                        onTrackedActionClick = handleAssistantTrackedActionClick,
                                        onMarkdownLinkClick = { url ->
                                            runCatching {
                                                context.startActivity(
                                                    android.content.Intent(
                                                        android.content.Intent.ACTION_VIEW,
                                                        android.net.Uri.parse(url)
                                                    )
                                                )
                                            }
                                        },
                                        onReadAloudClick = { msgId, content -> chatViewModel.toggleReadAloud(msgId, content) },
                                        onAcceptAiDisclosure = { chatViewModel.acceptAiDisclosure() },
                                        onOpenAiSettings = {
                                            isAssistantHudExpanded = false
                                            navController.navigate(LaterboxDestination.SettingsRemindersAi.route) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onDismissNotice = { chatViewModel.clearStatusNotice() },
                                    )
                                }

                                val dockedDestination = when (currentRoute) {
                                    LaterboxDestination.Home.route -> DockedNavDestination.HOME
                                    LaterboxDestination.Inbox.route,
                                    LaterboxDestination.Archive.route -> DockedNavDestination.INBOX
                                    LaterboxDestination.Movies.route,
                                    LaterboxDestination.MoviesWatchlist.route -> DockedNavDestination.WATCH
                                    LaterboxDestination.Downloads.route -> downloadsParentTab
                                    LaterboxDestination.Profile.route -> DockedNavDestination.PROFILE
                                    else -> DockedNavDestination.HOME
                                }
                                val activeContextualAction = when (currentRoute) {
                                    LaterboxDestination.Downloads.route -> DockedContextualAction.DOWNLOADS
                                    LaterboxDestination.MoviesWatchlist.route -> DockedContextualAction.WATCHLIST
                                    else -> null
                                }
                                if (!(isAssistantHudExpanded && isImeVisible)) {
                                LaterboxDockedBottomBar(
                                    currentDestination = dockedDestination,
                                    activeContextualAction = activeContextualAction,
                                    hasActiveDownloads = activeDownloadsCount > 0,
                                    hasNewEpisodes = hasDownloadedNewEpisodes || watchHasNewEpisodes,
                                    profilePhotoUrl = accountSessionState.photoUrl ?: preferences.accountPhotoUrl,
                                    showWatchTab = moviesTvEnabled,
                                    ownNavigationBarInsets = true,
                                    hazeState = chromeHazeState,
                                    showAssistantLip = effectiveAssistantEnabled,
                                    isAssistantHudExpanded = isAssistantHudExpanded,
                                    onAssistantLipTap = {
                                        haptics.tick()
                                        isAssistantHudExpanded = !isAssistantHudExpanded
                                    },
                                    onAssistantLipLongPress = {
                                        haptics.tick()
                                        openFullAssistantFromHud()
                                    },
                                    onAssistantLipDragExpand = {
                                        haptics.tick()
                                        isAssistantHudExpanded = true
                                    },
                                    onAssistantLipDragCollapse = {
                                        haptics.tick()
                                        isAssistantHudExpanded = false
                                    },
                                    onDestinationSelected = { dest ->
                                        val targetRoute = when (dest) {
                                            DockedNavDestination.HOME -> LaterboxDestination.Home.route
                                            DockedNavDestination.INBOX -> LaterboxDestination.Inbox.route
                                            DockedNavDestination.WATCH -> LaterboxDestination.Movies.route
                                            DockedNavDestination.PROFILE -> LaterboxDestination.Profile.route
                                        }
                                        if (targetRoute != currentRoute) {
                                            navigateTopLevel(targetRoute)
                                        } else {
                                            haptics.tick()
                                            scrollToTopByRoute[targetRoute]?.tryEmit(Unit)
                                        }
                                    },
                                    onContextualActionSelected = { action ->
                                        when (action) {
                                            DockedContextualAction.DOWNLOADS -> {
                                                downloadsParentTab = if (dockedDestination == DockedNavDestination.INBOX) {
                                                    DockedNavDestination.INBOX
                                                } else {
                                                    DockedNavDestination.WATCH
                                                }
                                                if (currentRoute != LaterboxDestination.Downloads.route) {
                                                    navigateTopLevel(LaterboxDestination.Downloads.route)
                                                } else {
                                                    haptics.tick()
                                                    scrollToTopByRoute[LaterboxDestination.Downloads.route]?.tryEmit(Unit)
                                                }
                                            }
                                            DockedContextualAction.WATCHLIST -> {
                                                if (currentRoute != LaterboxDestination.MoviesWatchlist.route) {
                                                    navigateTopLevel(LaterboxDestination.MoviesWatchlist.route)
                                                } else {
                                                    haptics.tick()
                                                    scrollToTopByRoute[LaterboxDestination.MoviesWatchlist.route]?.tryEmit(Unit)
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.onSizeChanged { bottomBarHeightPx = it.height }
                                )
                                }
                            }
                        }
                    }

                    if (!isImmersivePlayerRoute) {
                        val toastBottomPadding = when {
                            bottomChromeHeightPx > 0 -> with(density) { bottomChromeHeightPx.toDp() } + 8.dp
                            currentRoute?.startsWith("chat") == true && effectiveAssistantEnabled -> 84.dp
                            else -> 16.dp
                        }
                        val toastInsetModifier = if (bottomChromeHeightPx > 0) {
                            Modifier
                        } else {
                            Modifier.windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
                            )
                        }
                        com.laterbox.app.ui.components.LaterboxToastHost(
                            toasts = activeToasts,
                            onDismissToast = { toastId -> toastController.dismiss(toastId, byUser = true) },
                            onActionClick = { toastId -> toastController.performAction(toastId) },
                            bottomPadding = toastBottomPadding,
                            reducedMotion = reducedMotion,
                            toastController = toastController,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .then(toastInsetModifier)
                        )
                    }
                }
                }
            }
            }
        }

        val isImmersivePlayerDestination = currentRoute == LaterboxDestination.MoviePlayer.route || isLocalVideoViewerActive
        if (isWideTablet && !isImmersivePlayerDestination) {
            val activeConversationId by remember(chatViewModel) {
                chatViewModel.uiState.map { it.activeConversationId }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = null)
            val recentConversations by chatViewModel.recentConversations.collectAsStateWithLifecycle()
            Row(modifier = Modifier.fillMaxSize()) {
                LaterboxPersistentSidePanel(
                    currentSection = currentSection,
                    activeConversationId = activeConversationId,
                    recentConversations = recentConversations,
                    unreadNotificationCount = unreadNotificationCount,
                    userName = preferences.userName,
                    onNavigateInbox = {
                        inboxViewModel.onSelectTabScope(InboxTabScope.ALL)
                        navigateTopLevel(LaterboxDestination.Inbox.route)
                    },
                    onNavigateCollections = { navigateTopLevel(LaterboxDestination.Collections.route) },
                    onNavigateMovies = {
                        navigateTopLevel(LaterboxDestination.Movies.route)
                    },
                    onNavigateDownloads = {
                        downloadsParentTab = DockedNavDestination.WATCH
                        navigateTopLevel(LaterboxDestination.Downloads.route)
                    },
                    onNavigateArchive = {
                        inboxViewModel.onSelectTabScope(InboxTabScope.ARCHIVE)
                        navigateTopLevel(LaterboxDestination.Inbox.route)
                    },
                    onNavigateNotifications = { navigateTopLevel(LaterboxDestination.NotificationHistory.route) },
                    onNavigateSettings = { navigateTopLevel(LaterboxDestination.Settings.route) },
                    onNewChatClick = handleNewChat,
                    onConversationClick = handleOpenConversation,
                    onDeleteConversation = { convId -> chatViewModel.deleteConversation(convId) },
                    onRenameConversation = { convId, title -> chatViewModel.renameConversation(convId, title) },
                    currentRoute = currentRoute,
                    onNavigateMoviesSubRoute = { subRoute ->
                        haptics.tick()
                        navController.navigate(subRoute) {
                            popUpTo(LaterboxDestination.Home.route)
                            launchSingleTop = false
                        }
                    },
                    moviesTvEnabled = moviesTvEnabled
                )
                Box(modifier = Modifier.weight(1f)) {
                    mainContent()
                }
            }
        } else {
            mainContent()
        }
    }

    // Save Link Bottom Sheet
    if (showSaveSheet) {
        val saveLinkViewModel: SaveLinkViewModel = viewModel(factory = AppViewModelProvider.Factory)
        LaunchedEffect(showSaveSheet, pendingSaveReset) {
            if (pendingSaveReset) {
                saveLinkViewModel.reset()
                pendingSaveReset = false
            }
        }
        val saveUiState by saveLinkViewModel.uiState.collectAsState()
        SaveLinkBottomSheet(
            uiState = saveUiState,
            sheetState = saveSheetState,
            onUrlChange = saveLinkViewModel::onUrlChange,
            onTitleChange = saveLinkViewModel::onTitleChange,
            onPersonalNoteChange = saveLinkViewModel::onPersonalNoteChange,
            onToggleCollection = saveLinkViewModel::onToggleCollection,
            onCreateCollection = saveLinkViewModel::onCreateCollection,
            onReminderAtChange = saveLinkViewModel::onReminderAtChange,
            onSaveClick = {
                haptics.confirm()
                saveLinkViewModel.onSave { isUpdate ->
                    SaveFeedbackHelper.showSaveSuccess(context, isUpdate)
                    coroutineScope.launch {
                        if (!isUpdate) {
                            val repo = (context.applicationContext as? LaterboxApplication)
                                ?.container
                                ?.userPreferencesRepository
                            repo?.recordCaptureSource(com.laterbox.app.capture.CaptureSource.IN_APP)
                            repo?.recordFirstLinkSavedIfNeeded()
                        }
                        saveSheetState.hide()
                        showSaveSheet = false
                    }
                }
            },
            onDownloadResolvedMedia = {
                haptics.confirm()
                saveLinkViewModel.downloadResolvedMedia { enqueuedCount ->
                    coroutineScope.launch {
                        if (enqueuedCount > 0) {
                            toastController.showSuccess(
                                if (enqueuedCount == 1) "Download queued in Library" else "$enqueuedCount downloads queued in Library"
                            )
                        }
                        saveSheetState.hide()
                        showSaveSheet = false
                    }
                }
            },
            onDismissRequest = {
                coroutineScope.launch {
                    saveSheetState.hide()
                    showSaveSheet = false
                }
            }
        )
    }

    // YouTube Transcript Extraction & Multi-Format Export Sheet (lazily instantiated on first request)
    if (hasActivatedTranscriptSheet) {
        val youTubeTranscriptViewModel: com.laterbox.app.transcript.ui.YouTubeTranscriptViewModel = viewModel(
            viewModelStoreOwner = rootViewModelStoreOwner,
            factory = AppViewModelProvider.Factory
        )
        LaunchedEffect(pendingTranscriptRequest) {
            val req = pendingTranscriptRequest ?: return@LaunchedEffect
            val (url, fromAssistant) = req
            pendingTranscriptRequest = null
            if (fromAssistant) {
                youTubeTranscriptViewModel.openFromAssistant(url)
            } else if (!url.isNullOrBlank()) {
                youTubeTranscriptViewModel.openForUrl(url)
            }
        }
        val transcriptUiState by youTubeTranscriptViewModel.uiState.collectAsState()
        if (transcriptUiState.isSheetVisible) {
            val transcriptSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            com.laterbox.app.transcript.ui.YouTubeTranscriptSheet(
                uiState = transcriptUiState,
                onChooseTarget = youTubeTranscriptViewModel::chooseTargetAndExtract,
                onCancelExtraction = youTubeTranscriptViewModel::cancelExtraction,
                onRetryExtraction = youTubeTranscriptViewModel::retryExtraction,
                onRetryFailedEntries = youTubeTranscriptViewModel::retryFailedVideos,
                onToggleFormat = youTubeTranscriptViewModel::toggleFormat,
                onSetSelectAllFormats = youTubeTranscriptViewModel::setSelectAllFormats,
                hasWritableSafFolder = youTubeTranscriptViewModel::hasWritableConfiguredSafFolder,
                onExportToSafTree = youTubeTranscriptViewModel::exportToSafTree,
                onExportToDownloads = youTubeTranscriptViewModel::exportToDownloadsFolder,
                onDestinationPickerCancelled = youTubeTranscriptViewModel::notifyDestinationPickerCancelled,
                onDismiss = {
                    coroutineScope.launch {
                        transcriptSheetState.hide()
                        youTubeTranscriptViewModel.dismissSheet()
                    }
                },
                onManualUrlChange = youTubeTranscriptViewModel::onManualUrlChange,
                onSubmitManualUrl = youTubeTranscriptViewModel::submitManualUrlExtraction,
                onSaveToLibrary = youTubeTranscriptViewModel::saveToLaterboxLibrary,
                onAskAssistant = if (effectiveAssistantEnabled) { payload ->
                    coroutineScope.launch {
                        transcriptSheetState.hide()
                        youTubeTranscriptViewModel.dismissSheet()
                        openAssistantWithContext(payload)
                    }
                } else null,
                sheetState = transcriptSheetState
            )
        }
    }

    // Saved Item Detail + Media Viewer Overlay
    if (selectedLinkForDetails != null || activeViewerAsset != null) {
        val savedItemDetailViewModel: SavedItemDetailViewModel = viewModel(factory = AppViewModelProvider.Factory)
        LaunchedEffect(selectedLinkForDetails?.id, detailSheetSessionNonce) {
            selectedLinkForDetails?.let { savedItemDetailViewModel.setLink(it) }
        }
        if (selectedLinkForDetails != null && activeViewerAsset == null) {
        val detailUiState by savedItemDetailViewModel.uiState.collectAsState()
        SavedItemDetailSheet(
            uiState = detailUiState,
            sheetState = detailSheetState,
            onTitleChange = savedItemDetailViewModel::onTitleChange,
            onNoteChange = savedItemDetailViewModel::onNoteChange,
            onToggleCollection = savedItemDetailViewModel::onToggleCollection,
            onAcceptCollectionSuggestion = savedItemDetailViewModel::onAcceptCollectionSuggestion,
            onDismissCollectionSuggestion = savedItemDetailViewModel::onDismissCollectionSuggestion,
            onCreateCollection = savedItemDetailViewModel::onCreateAndAssignCollection,
            onSetReminder = savedItemDetailViewModel::onSetReminder,
            onSaveEdits = {
                haptics.confirm()
                savedItemDetailViewModel.onSaveEdits {
                    SaveFeedbackHelper.showSaveSuccess(context, isUpdate = true)
                    coroutineScope.launch {
                        detailSheetState.hide()
                        selectedLinkForDetails = null
                    }
                }
            },
            onToggleRead = {
                haptics.tick()
                savedItemDetailViewModel.onToggleRead()
            },
            onToggleArchive = {
                haptics.tick()
                val item = selectedLinkForDetails
                val wasArchived = item?.isArchived == true
                val linkId = item?.id
                savedItemDetailViewModel.onToggleArchive {
                    coroutineScope.launch {
                        detailSheetState.hide()
                        selectedLinkForDetails = null
                        if (!wasArchived && linkId != null) {
                            val undo = toastController.showAndAwaitAction(
                                message = "Archived",
                                actionLabel = "Undo"
                            )
                            if (undo) {
                                inboxViewModel.unarchive(linkId)
                            }
                        }
                    }
                }
            },
            onDelete = {
                haptics.warning()
                savedItemDetailViewModel.deleteWithUndo(deleteFiles = false) { deletedLink ->
                    coroutineScope.launch {
                        detailSheetState.hide()
                        selectedLinkForDetails = null
                        val undo = toastController.showAndAwaitAction(
                            message = "Deleted link",
                            actionLabel = "Undo"
                        )
                        if (undo) {
                            inboxViewModel.restoreLink(deletedLink)
                        }
                    }
                }
            },
            onDeleteWithFiles = { deleteFiles ->
                haptics.warning()
                savedItemDetailViewModel.deleteWithUndo(deleteFiles = deleteFiles) { deletedLink ->
                    coroutineScope.launch {
                        detailSheetState.hide()
                        selectedLinkForDetails = null
                        val undo = toastController.showAndAwaitAction(
                            message = if (deleteFiles) "Deleted link & files" else "Deleted link",
                            actionLabel = "Undo"
                        )
                        if (undo) {
                            inboxViewModel.restoreLink(deletedLink)
                        }
                    }
                }
            },
            onInspectMedia = { savedItemDetailViewModel.inspectLink(forceRefresh = false) },
            onRetryInspection = { savedItemDetailViewModel.retryInspection() },
            onCancelInspection = savedItemDetailViewModel::cancelInspection,
            onDownloadCandidate = { candidate ->
                haptics.confirm()
                savedItemDetailViewModel.downloadCandidate(candidate)
            },
            onOpenMediaAsset = { asset ->
                when (asset.mediaType) {
                    com.laterbox.app.media.domain.model.MediaType.IMAGE -> activeViewerAsset = asset
                    com.laterbox.app.media.domain.model.MediaType.VIDEO, com.laterbox.app.media.domain.model.MediaType.AUDIO -> activeViewerAsset = asset
                    com.laterbox.app.media.domain.model.MediaType.DOCUMENT, com.laterbox.app.media.domain.model.MediaType.OTHER -> com.laterbox.app.media.ui.viewer.DocumentOpener.openDocument(context, asset)
                }
            },
            onExportMediaAsset = { asset ->
                savedItemDetailViewModel.exportAsset(asset.id) { success ->
                    if (success) {
                        toastController.showSuccess("Exported successfully")
                    } else {
                        toastController.showError("Failed to export")
                    }
                }
            },
            onDeleteMediaAsset = { asset -> savedItemDetailViewModel.deleteAsset(asset.id) },
            onOverrideCellular = savedItemDetailViewModel::overrideCellular,
            onCancelTask = savedItemDetailViewModel::cancelTask,
            onDismissTask = savedItemDetailViewModel::dismissTask,
            onQuickOpen = { url ->
                BrowserLauncher.openUrl(context, url, colors)
                selectedLinkForDetails?.let { inboxViewModel.onLinkOpened(it.id) }
            },
            onRetryMetadata = savedItemDetailViewModel::onRetryMetadata,
            onExtractTranscript = {
                selectedLinkForDetails?.originalUrl?.let { url ->
                    haptics.tick()
                    hasActivatedTranscriptSheet = true
                    pendingTranscriptRequest = url to false
                }
            },
            onReadInLaterbox = {
                haptics.tick()
            },
            initialTab = detailSheetInitialTab,
            sessionKey = detailSheetSessionNonce,
            readerUiState = readerUiState,
            fontScale = preferences.fontSizeScale.scaleFactor,
            onRefreshReader = { readerRefreshNonce += 1 },
            onMarkReadAndArchive = {
                val activeLink = detailUiState.link ?: selectedLinkForDetails
                if (activeLink != null) {
                    haptics.confirm()
                    if (!activeLink.isRead) {
                        inboxViewModel.onToggleRead(activeLink.id, false)
                    }
                    val wasArchived = activeLink.isArchived
                    if (!wasArchived) {
                        inboxViewModel.onArchive(activeLink.id)
                    }
                    coroutineScope.launch {
                        detailSheetState.hide()
                        selectedLinkForDetails = null
                        if (!wasArchived) {
                            val undo = toastController.showAndAwaitAction(
                                message = "Marked read & archived",
                                actionLabel = "Undo"
                            )
                            if (undo) {
                                inboxViewModel.unarchive(activeLink.id)
                            }
                        }
                    }
                }
            },
            onTabChanged = { tab ->
                detailSheetActiveTab = tab
                if (tab == DetailSheetTab.READER && !hasEnteredReaderInSession) {
                    hasEnteredReaderInSession = true
                }
            },
            onAskAssistant = if (effectiveAssistantEnabled) {
                { payload ->
                    coroutineScope.launch {
                        detailSheetState.hide()
                        selectedLinkForDetails = null
                        openAssistantWithContext(payload)
                    }
                }
            } else {
                null
            },
            onDismissRequest = {
                coroutineScope.launch {
                    detailSheetState.hide()
                    selectedLinkForDetails = null
                }
            }
        )
        }

        // Active Media Viewer Overlay
        activeViewerAsset?.let { asset ->
            when (asset.mediaType) {
                com.laterbox.app.media.domain.model.MediaType.IMAGE -> {
                    com.laterbox.app.media.ui.viewer.ImageViewer(
                        asset = asset,
                        onDismiss = { activeViewerAsset = null },
                        onExport = {
                            savedItemDetailViewModel.exportAsset(asset.id) { success ->
                                if (success) {
                                    toastController.showSuccess("Exported to gallery")
                                } else {
                                    toastController.showError("Failed to export")
                                }
                            }
                        }
                    )
                }
                com.laterbox.app.media.domain.model.MediaType.VIDEO -> {
                    LaunchedEffect(asset.id) {
                        context.startActivity(
                            com.laterbox.app.movies.playback.PlayerActivity.createLocalVideoIntent(
                                context = context,
                                assetId = asset.id
                            )
                        )
                        activeViewerAsset = null
                    }
                }
                com.laterbox.app.media.domain.model.MediaType.AUDIO -> {
                    val localPlaybackPrefs = remember(preferences) {
                        com.laterbox.app.movies.ui.PlayerPlaybackPreferences(
                            doubleTapSeekSeconds = preferences.moviesDoubleTapSeekSeconds,
                            swipeToSeekEnabled = preferences.moviesSwipeToSeekEnabled,
                            swipeSeekSensitivity = preferences.moviesSwipeSeekSensitivity,
                            brightnessGestureEnabled = preferences.moviesBrightnessGestureEnabled,
                            volumeGestureEnabled = preferences.moviesVolumeGestureEnabled,
                            autoplayNextEpisode = preferences.moviesAutoplayNextEpisode,
                            autoplayCountdownSeconds = preferences.moviesAutoplayCountdownSeconds,
                            showSkipButtons = preferences.moviesShowSkipButtons,
                            autoSkipIntro = preferences.moviesAutoSkipIntro,
                            autoSkipCredits = preferences.moviesAutoSkipCredits,
                            defaultQualityHeight = preferences.moviesDefaultQualityHeight,
                            subtitleStyle = preferences.toSubtitleStyleConfig(),
                            ambientModeEnabled = preferences.moviesAmbientModeEnabled
                        )
                    }
                    com.laterbox.app.media.ui.viewer.MediaPlayerScreen(
                        asset = asset,
                        onDismiss = { activeViewerAsset = null },
                        onExport = {
                            savedItemDetailViewModel.exportAsset(asset.id) { success ->
                                if (success) {
                                    toastController.showSuccess("Exported to storage")
                                } else {
                                    toastController.showError("Failed to export")
                                }
                            }
                        },
                        playbackPreferences = localPlaybackPrefs,
                        onSubtitleStyleChange = settingsViewModel::setSubtitleStyleConfig
                    )
                }
                else -> {
                    activeViewerAsset = null
                }
            }
        }
    }

    // First-Launch Welcome (only genuinely new installs) & Settings Starter Guide Revisit
    if (shouldShowFirstLaunchWelcome || showStarterGuideSheet) {
        val isRevisit = showStarterGuideSheet && hasCompletedOnboarding
        OnboardingSheet(
            isStarterGuideRevisit = isRevisit,
            onDismiss = {
                showStarterGuideSheet = false
                if (!hasCompletedOnboarding) {
                    inboxViewModel.onCompleteOnboarding()
                }
            },
            onCompleteOnboardingWithOptions = { seedStarterLink, clipboardUrl ->
                showStarterGuideSheet = false
                inboxViewModel.completeOnboardingWithOptions(
                    seedStarterLink = seedStarterLink,
                    clipboardUrl = clipboardUrl
                )
            }
        )
    }

    val hasPendingFestiveOverlay = festiveState.shouldShowNewYearCelebration || festiveState.shouldShowChristmasModal
    if (hasPendingFestiveOverlay) {
        val isMiniPlayerActivelyPlayingFlow = remember {
            com.laterbox.app.movies.playback.LaterboxPlaybackBridge.miniPlayerState
                .map { it?.isPlaying == true }
                .distinctUntilChanged()
        }
        val isMiniPlayerActivelyPlaying by isMiniPlayerActivelyPlayingFlow.collectAsStateWithLifecycle(
            initialValue = false
        )
        val canPresentFestiveOverlay = isFestivePrimaryDestination &&
            currentRoute != LaterboxDestination.MoviePlayer.route &&
            activeViewerAsset?.mediaType != com.laterbox.app.media.domain.model.MediaType.VIDEO &&
            !com.laterbox.app.movies.playback.LaterboxPlaybackBridge.isInPictureInPicture &&
            !isMiniPlayerActivelyPlaying &&
            adaptiveUpdatePrompt?.isBlocking != true

        if (canPresentFestiveOverlay && festiveState.shouldShowNewYearCelebration) {
            com.laterbox.app.festive.NewYearCelebrationOverlay(
                headlineLine1 = festiveState.newYearHeadlineLine1,
                headlineLine2 = festiveState.newYearHeadlineLine2,
                message = festiveState.newYearMessage,
                fireworksEnabled = festiveState.fireworksEnabled,
                fireworksIntensity = festiveState.fireworksIntensity,
                onDismiss = {
                    if (festiveState.isSimulated) {
                        com.laterbox.app.festive.FestiveSimulationController.markSimulatedNewYearDismissed(
                            festiveState.newYearEventYear
                        )
                    } else {
                        coroutineScope.launch {
                            festiveDismissalStore?.markNewYearCelebrationDismissed(
                                festiveState.newYearEventYear
                            )
                        }
                    }
                },
            )
        } else if (canPresentFestiveOverlay && festiveState.shouldShowChristmasModal) {
            com.laterbox.app.festive.ChristmasDayGreetingDialog(
                headline = festiveState.christmasModalHeadline,
                message = festiveState.christmasModalMessage,
                onDismiss = {
                    if (festiveState.isSimulated) {
                        com.laterbox.app.festive.FestiveSimulationController.markSimulatedChristmasDismissed(
                            festiveState.christmasEventYear
                        )
                    } else {
                        coroutineScope.launch {
                            festiveDismissalStore?.markChristmasModalDismissed(
                                festiveState.christmasEventYear
                            )
                        }
                    }
                },
            )
        }
    }

    adaptiveUpdatePrompt?.let { prompt ->
        val app = context.applicationContext as? LaterboxApplication
        AppUpdateDialog(
            updateInfo = null,
            policyPrompt = prompt,
            onResolvePolicyUpdate = {
                val laterboxApp = app
                    ?: return@AppUpdateDialog com.laterbox.app.update.UpdateCheckResult.InvalidRelease(
                        "Application updater is unavailable."
                    )
                val baseUrl = laterboxApp.container.resolveBackendBaseUrl()
                GitHubUpdateChecker.checkForUpdate(
                    currentVersionName = com.laterbox.app.BuildConfig.VERSION_NAME,
                    releasesUrl = GitHubUpdateChecker.buildBackendUpdateUrl(
                        baseUrl = baseUrl,
                        forceRefresh = true,
                        targetTag = prompt.targetTag.ifBlank { null },
                    ),
                    context = context.applicationContext,
                    appCheckTokenProvider = { force -> laterboxApp.container.getBackendAppCheckToken(force) },
                    authHeaderProvider = { force -> laterboxApp.container.getBackendAuthHeader(force) },
                    forceRefresh = true,
                    currentVersionCode = com.laterbox.app.BuildConfig.VERSION_CODE,
                )
            },
            onDismiss = {
                if (!prompt.isBlocking) {
                    sessionDismissedRecommendedUpdate = true
                }
            },
            onPostpone = { _ ->
                if (!prompt.isBlocking) {
                    sessionDismissedRecommendedUpdate = true
                }
            },
            appCheckTokenProvider = app?.let { laterboxApp ->
                { forceRefresh -> laterboxApp.container.getBackendAppCheckToken(forceRefresh) }
            },
            authHeaderProvider = app?.let { laterboxApp ->
                { forceRefresh -> laterboxApp.container.getBackendAuthHeader(forceRefresh) }
            },
            dismissible = !prompt.isBlocking,
        )
    }
    }
}

@Composable
private fun GlobalMiniPlayerSlot(
    showHandsetBottomBar: Boolean,
    context: android.content.Context
) {
    val activeMini by com.laterbox.app.movies.playback.LaterboxPlaybackBridge.miniPlayerState
        .collectAsStateWithLifecycle()
    val state = activeMini ?: return
    com.laterbox.app.movies.ui.player.MiniPlayerBar(
        state = state,
        onOpenFullscreen = {
            (context.applicationContext as? LaterboxApplication)
                ?.container
                ?.analyticsTracker
                ?.trackFeatureUsed("mini_player")
            context.startActivity(
                com.laterbox.app.movies.playback.PlayerActivity.createReopenIntent(context)
            )
        },
        onTogglePlayPause = {
            (context.applicationContext as? LaterboxApplication)
                ?.container
                ?.analyticsTracker
                ?.trackFeatureUsed("mini_player")
            com.laterbox.app.movies.playback.LaterboxPlaybackBridge.toggleMiniPlayerPlayPause()
        },
        onClose = {
            com.laterbox.app.movies.playback.LaterboxPlaybackBridge.dismissMiniPlayer(context)
        },
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .let { mod ->
                if (!showHandsetBottomBar) {
                    mod.windowInsetsPadding(
                        WindowInsets.navigationBars.union(WindowInsets.ime)
                            .only(WindowInsetsSides.Bottom)
                    )
                } else {
                    mod
                }
            }
    )
}
