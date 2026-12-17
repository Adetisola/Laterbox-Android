package com.laterbox.app.di

import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.laterbox.app.ai.LaterboxContextEngine
import com.laterbox.app.data.backup.BackupManager
import com.laterbox.app.data.local.LaterboxDatabase
import com.laterbox.app.data.preferences.UserPreferencesRepository
import com.laterbox.app.data.repository.ActivityEventRepository
import com.laterbox.app.data.repository.ChatRepository
import com.laterbox.app.data.repository.CollectionRepository
import com.laterbox.app.data.repository.LinkRepository
import com.laterbox.app.data.repository.NotificationHistoryRepository
import com.laterbox.app.diagnostics.AppHealthChecker
import com.laterbox.app.reminders.ContextualNotificationEngine

interface AppContainer {
    val database: LaterboxDatabase
    val imageOkHttpClient: okhttp3.OkHttpClient
    val linkRepository: LinkRepository
    val collectionRepository: CollectionRepository
    val userPreferencesRepository: UserPreferencesRepository
    val backupManager: BackupManager
    val reminderScheduler: com.laterbox.app.reminders.ReminderScheduler
    val notificationHistoryRepository: NotificationHistoryRepository
    val mediaRepository: com.laterbox.app.media.domain.repository.MediaRepository
    val downloadBatchManager: com.laterbox.app.media.data.download.DownloadBatchManager
    val mediaInspectionManager: com.laterbox.app.media.data.inspection.MediaInspectionManager
    val platformResolver: com.laterbox.app.media.domain.adapter.PlatformResolver
    val inboxResolverClient: com.laterbox.app.media.data.inbox.LaterboxInboxResolverClient
    val ytDlpRuntimeManager: com.laterbox.app.media.data.adapters.ytdlp.YtDlpRuntimeManager
    val ytDlpUpdater: com.laterbox.app.media.data.adapters.ytdlp.YtDlpUpdater
    val diagnosticsBuffer: com.laterbox.app.media.data.diagnostics.InspectionDiagnosticsBuffer
    val warmYtDlpServer: com.laterbox.app.media.data.adapters.ytdlp.WarmYtDlpServer
    val chatRepository: ChatRepository
    val activityEventRepository: ActivityEventRepository
    val appHealthChecker: AppHealthChecker
    val laterboxContextEngine: LaterboxContextEngine
    val notificationGovernor: com.laterbox.app.reminders.NotificationGovernor
    val notificationTelemetryClient: com.laterbox.app.reminders.intelligence.NotificationTelemetryClient
    val contextualNotificationEngine: ContextualNotificationEngine
    val speechCoordinator: com.laterbox.app.ai.speech.SpeechTranscriptionCoordinator
    val youTubeTranscriptDataSource: com.laterbox.app.transcript.data.YouTubeTranscriptDataSource
    val youTubeTranscriptExtractor: com.laterbox.app.transcript.data.YouTubeTranscriptExtractor
    val transcriptExportManager: com.laterbox.app.transcript.export.TranscriptExportManager
    val moviesRepository: com.laterbox.app.movies.domain.repository.MoviesRepository
    val moviesDownloadBridge: com.laterbox.app.movies.data.download.MoviesDownloadBridge
    val subtitleDownloadManager: com.laterbox.app.movies.data.download.SubtitleDownloadManager
    val appStorageManager: com.laterbox.app.storage.AppStorageManager
    val remoteConfigManager: com.laterbox.app.remoteconfig.RemoteConfigManager
    val versionGate: com.laterbox.app.remoteconfig.LaterboxVersionGate
    val backendAiClient: com.laterbox.app.ai.LaterboxBackendAiClient
    val analyticsTracker: com.laterbox.app.analytics.LaterboxAnalyticsTracker
    val toastController: com.laterbox.app.ui.components.LaterboxToastController
    val connectivityObserver: com.laterbox.app.network.LaterboxConnectivityObserver
    val userUnderstandingRepository: com.laterbox.app.intelligence.UserUnderstandingRepository
    val intelligenceSignalLogger: com.laterbox.app.intelligence.IntelligenceSignalLogger
    val accountManager: com.laterbox.app.auth.LaterboxAccountManager
    val eiClient: com.laterbox.app.intelligence.LaterboxEiClient
    val eiSyncCoordinator: com.laterbox.app.intelligence.EiSyncCoordinator
    val hybridRecommendationCoordinator: com.laterbox.app.intelligence.HybridRecommendationCoordinator
    val contentUnderstandingEngine: com.laterbox.app.movies.domain.engine.ContentUnderstandingEngine
    val sessionIntentTracker: com.laterbox.app.intelligence.SessionIntentTracker
    val userUnderstandingEngine: com.laterbox.app.intelligence.UserUnderstandingEngine
    val recommendationCandidateGenerator: com.laterbox.app.movies.domain.engine.RecommendationCandidateGenerator
    val recommendationRanker: com.laterbox.app.movies.domain.engine.RecommendationRanker
    val homepageComposer: com.laterbox.app.movies.domain.engine.HomepageComposer
    val heroSpotlightSelector: com.laterbox.app.movies.domain.engine.HeroSpotlightSelector
    val surpriseMeSelector: com.laterbox.app.movies.domain.engine.SurpriseMeSelector
    val localExperienceEvaluator: com.laterbox.app.intelligence.local.LocalExperienceEvaluator
    val homepageCompositionSnapshotStore: com.laterbox.app.movies.data.local.HomepageCompositionSnapshotStore
    val festiveDismissalStore: com.laterbox.app.festive.FestiveDismissalStore
    val internalDebugTools: com.laterbox.app.debugtools.InternalDebugTools
    suspend fun resolveBackendBaseUrl(): String
    suspend fun getBackendAppCheckToken(forceRefresh: Boolean = false): String?
    suspend fun getBackendAuthHeader(forceRefresh: Boolean = false): Pair<String, String>?
}

class DefaultAppContainer(private val context: Context) : AppContainer {

    private val containerScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    override val toastController: com.laterbox.app.ui.components.LaterboxToastController by lazy {
        com.laterbox.app.ui.components.LaterboxToastController(
            scope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
            )
        )
    }

    override val connectivityObserver: com.laterbox.app.network.LaterboxConnectivityObserver by lazy {
        com.laterbox.app.network.LaterboxConnectivityObserver(
            context = context.applicationContext,
            toastController = toastController
        )
    }

    @Volatile
    private var cachedBackendBaseUrl: String = com.laterbox.app.BuildConfig.MOVIEBOX_API_BASE_URL
        .trim()
        .trimEnd('/')

    override val database: LaterboxDatabase by lazy {
        LaterboxDatabase.getInstance(context)
    }

    override val userPreferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(context)
    }

    override val userUnderstandingRepository: com.laterbox.app.intelligence.UserUnderstandingRepository by lazy {
        com.laterbox.app.intelligence.UserUnderstandingRepository(
            intelligenceDao = database.intelligenceDao(),
            userPreferencesRepository = userPreferencesRepository,
            moviesDao = database.moviesDao(),
            savedLinkDao = database.savedLinkDao()
        )
    }

    override val intelligenceSignalLogger: com.laterbox.app.intelligence.IntelligenceSignalLogger by lazy {
        com.laterbox.app.intelligence.IntelligenceSignalLogger(
            intelligenceDao = database.intelligenceDao(),
            userUnderstandingRepository = userUnderstandingRepository,
            userPreferencesRepository = userPreferencesRepository,
            isIntelligenceEnabled = {
                remoteConfigManager.currentConfig.isFeatureEnabled(
                    com.laterbox.app.ai.RemoteCapabilities.KEY_EXPERIENCE_INTELLIGENCE
                )
            },
            onSignalLogged = {
                com.laterbox.app.intelligence.EiSyncWorker.enqueueSoon(context.applicationContext)
            }
        )
    }

    override val linkRepository: LinkRepository by lazy {
        LinkRepository(
            savedLinkDao = database.savedLinkDao(),
            appContext = context.applicationContext,
            intelligenceSignalLogger = intelligenceSignalLogger,
            intelligenceDao = database.intelligenceDao()
        )
    }

    override val collectionRepository: CollectionRepository by lazy {
        CollectionRepository(
            collectionDao = database.collectionDao(),
            intelligenceDao = database.intelligenceDao()
        )
    }

    override val versionGate: com.laterbox.app.remoteconfig.LaterboxVersionGate by lazy {
        com.laterbox.app.remoteconfig.LaterboxVersionGate(
            currentVersionCode = com.laterbox.app.BuildConfig.VERSION_CODE,
            onForceRefreshRequested = {
                containerScope.launch {
                    runCatching { remoteConfigManager.refreshNow() }
                }
            },
            onBlocked426 = {
                analyticsTracker.trackErrorObserved(
                    errorCategory = "unsupported_version_blocked",
                    httpStatus = 426,
                )
            },
        )
    }

    override val internalDebugTools: com.laterbox.app.debugtools.InternalDebugTools by lazy {
        com.laterbox.app.debugtools.InternalDebugToolsImpl(
            context = context.applicationContext,
            okHttpClientProvider = { sharedOkHttpClient },
        )
    }

    override val festiveDismissalStore: com.laterbox.app.festive.FestiveDismissalStore by lazy {
        com.laterbox.app.festive.FestiveDismissalStore(context.applicationContext)
    }

    private val clientHeadersInterceptor: com.laterbox.app.remoteconfig.LaterboxClientHeadersInterceptor by lazy {
        com.laterbox.app.remoteconfig.LaterboxClientHeadersInterceptor(
            clientVersionCode = com.laterbox.app.BuildConfig.VERSION_CODE,
            clientVersionName = com.laterbox.app.BuildConfig.VERSION_NAME,
            backendBaseUrlProvider = { cachedBackendBaseUrl },
            versionGate = versionGate,
            channel = com.laterbox.app.BuildConfig.APP_CHANNEL,
            packageName = com.laterbox.app.BuildConfig.APPLICATION_ID,
            backendOperationAllowedProvider = { internalDebugTools.isBackendOperationAllowed() },
            onServerConfigRevisionObserved = { rev -> remoteConfigManager.onObservedServerRevision(rev) },
        )
    }

    override val backupManager: BackupManager by lazy {
        BackupManager(
            database = database,
            reminderScheduler = reminderScheduler,
            userPreferencesRepository = userPreferencesRepository
        )
    }

    override val reminderScheduler: com.laterbox.app.reminders.ReminderScheduler by lazy {
        com.laterbox.app.reminders.ReminderScheduler(context)
    }

    override val notificationHistoryRepository: NotificationHistoryRepository by lazy {
        NotificationHistoryRepository(database.notificationHistoryDao())
    }

    override val mediaInspectionManager: com.laterbox.app.media.data.inspection.MediaInspectionManager by lazy {
        com.laterbox.app.media.data.inspection.MediaInspectionManager(
            appContext = context.applicationContext,
            inspectionDao = database.mediaInspectionDao(),
            platformResolver = platformResolver,
            warmServer = warmYtDlpServer
        )
    }

    override val subtitleDownloadManager: com.laterbox.app.movies.data.download.SubtitleDownloadManager by lazy {
        com.laterbox.app.movies.data.download.SubtitleDownloadManager(
            context = context.applicationContext,
            okHttpClient = moviesOkHttpClient
        )
    }

    override val mediaRepository: com.laterbox.app.media.domain.repository.MediaRepository by lazy {
        com.laterbox.app.media.data.repository.MediaRepositoryImpl(
            context = context.applicationContext,
            assetDao = database.downloadedAssetDao(),
            taskDao = database.downloadTaskDao(),
            inspectionManager = mediaInspectionManager,
            subtitleDownloadManager = subtitleDownloadManager,
            onDownloadStarted = { analyticsTracker.trackFeatureUsed("media_download") },
            batchDao = database.downloadBatchDao(),
        )
    }

    override val downloadBatchManager: com.laterbox.app.media.data.download.DownloadBatchManager by lazy {
        com.laterbox.app.media.data.download.DownloadBatchManager(
            context = context.applicationContext,
            batchDao = database.downloadBatchDao(),
            taskDao = database.downloadTaskDao(),
            assetDao = database.downloadedAssetDao()
        )
    }

    override val ytDlpRuntimeManager: com.laterbox.app.media.data.adapters.ytdlp.YtDlpRuntimeManager by lazy {
        com.laterbox.app.media.data.adapters.ytdlp.YtDlpRuntimeManager(context.applicationContext)
    }

    override val ytDlpUpdater: com.laterbox.app.media.data.adapters.ytdlp.YtDlpUpdater by lazy {
        com.laterbox.app.media.data.adapters.ytdlp.YtDlpUpdater(
            appContext = context.applicationContext,
            userPreferencesRepository = userPreferencesRepository,
            runtimeManager = ytDlpRuntimeManager,
            onBinaryUpdated = { warmYtDlpServer.shutdown() }
        )
    }

    override val diagnosticsBuffer: com.laterbox.app.media.data.diagnostics.InspectionDiagnosticsBuffer by lazy {
        com.laterbox.app.media.data.diagnostics.InspectionDiagnosticsBuffer()
    }

    override val warmYtDlpServer: com.laterbox.app.media.data.adapters.ytdlp.WarmYtDlpServer by lazy {
        com.laterbox.app.media.data.adapters.ytdlp.WarmYtDlpServer(
            appContext = context.applicationContext,
            userPreferencesRepository = userPreferencesRepository
        )
    }

    override val speechCoordinator: com.laterbox.app.ai.speech.SpeechTranscriptionCoordinator by lazy {
        com.laterbox.app.ai.speech.SpeechTranscriptionCoordinator(
            recorder = com.laterbox.app.ai.speech.AudioRecorderController(context.applicationContext),
            gemini = com.laterbox.app.ai.speech.GeminiTranscribeClient(backendAiClient),
            fallback = com.laterbox.app.ai.speech.AndroidSpeechRecognizerAdapter(context.applicationContext),
            scope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
            ),
            isGatewayAvailable = {
                val rc = remoteConfigManager.currentConfig
                !rc.maintenance.isOnlineServicesPaused &&
                    rc.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_AI_ASSISTANT)
            },
            isNetworkAvailable = {
                runCatching {
                    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                    val net = cm?.activeNetwork ?: return@runCatching false
                    val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
                    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }.getOrDefault(true)
            }
        )
    }

    override val chatRepository: ChatRepository by lazy {
        ChatRepository(database.chatDao())
    }

    override val activityEventRepository: ActivityEventRepository by lazy {
        ActivityEventRepository(database.activityEventDao())
    }

    override val appHealthChecker: AppHealthChecker by lazy {
        AppHealthChecker(
            appContext = context.applicationContext,
            database = database,
            runtimeManager = ytDlpRuntimeManager,
            userPreferencesRepository = userPreferencesRepository
        )
    }

    override val laterboxContextEngine: LaterboxContextEngine by lazy {
        LaterboxContextEngine(
            database = database,
            activityEventRepository = activityEventRepository,
            userPreferencesRepository = userPreferencesRepository,
            appHealthChecker = appHealthChecker,
            ytDlpRuntimeManager = ytDlpRuntimeManager,
            appContext = context.applicationContext,
            remoteConfigManager = remoteConfigManager,
            userUnderstandingRepository = userUnderstandingRepository,
            eiClient = eiClient
        )
    }

    override val notificationGovernor: com.laterbox.app.reminders.NotificationGovernor by lazy {
        com.laterbox.app.reminders.NotificationGovernor(
            userPreferencesRepository = userPreferencesRepository,
            deferredFlushScope = containerScope,
            policyProvider = { remoteConfigManager.currentConfig.notificationPolicy }
        )
    }

    override val contextualNotificationEngine: ContextualNotificationEngine by lazy {
        ContextualNotificationEngine(
            appContext = context.applicationContext,
            database = database,
            userPreferencesRepository = userPreferencesRepository,
            activityEventRepository = activityEventRepository,
            appHealthChecker = appHealthChecker,
            remoteConfigManager = remoteConfigManager,
            notificationGovernor = notificationGovernor,
            telemetryClient = notificationTelemetryClient,
            backendAiClient = backendAiClient
        )
    }

    private val sharedMediaStorageManager: com.laterbox.app.media.data.storage.MediaStorageManager by lazy {
        com.laterbox.app.media.data.storage.MediaStorageManager(context.applicationContext)
    }

    private val sharedOkHttpClient: okhttp3.OkHttpClient by lazy {
        val httpCacheDir = java.io.File(context.cacheDir, "http_cache")
        val httpCache = okhttp3.Cache(httpCacheDir, 40L * 1024L * 1024L)
        val pool = okhttp3.ConnectionPool(8, 5, java.util.concurrent.TimeUnit.MINUTES)
        okhttp3.OkHttpClient.Builder()
            .dns(com.laterbox.app.network.ResilientDns.INSTANCE)
            .connectionPool(pool)
            .cache(httpCache)
            .build()
    }

    override val imageOkHttpClient: okhttp3.OkHttpClient by lazy {
        // Coil maintains its own 120MB disk cache (image_cache). Disabling OkHttp's http_cache
        // on imageOkHttpClient prevents double disk-writes and stops images from evicting API JSON responses.
        sharedOkHttpClient.newBuilder()
            .cache(null)
            .build()
    }

    override val inboxResolverClient: com.laterbox.app.media.data.inbox.LaterboxInboxResolverClient by lazy {
        com.laterbox.app.media.data.inbox.LaterboxInboxResolverClient(
            okHttpClient = moviesOkHttpClient,
            baseUrlProvider = { resolveBackendBaseUrl() },
            appCheckTokenProvider = { forceRefresh -> getBackendAppCheckToken(forceRefresh) },
            authHeaderProvider = { forceRefresh -> getBackendAuthHeader(forceRefresh) }
        )
    }

    override val platformResolver: com.laterbox.app.media.domain.adapter.PlatformResolver by lazy {
        val directAdapter = com.laterbox.app.media.data.adapters.direct.DirectUrlAdapter(sharedOkHttpClient)
        val backendInboxAdapter = com.laterbox.app.media.data.inbox.BackendInboxMediaAdapter(inboxResolverClient)
        val spotifyDiscovery = com.laterbox.app.media.data.adapters.spotify.MusicDiscoveryProviderImpl(
            appContext = context.applicationContext,
            runtimeManager = ytDlpRuntimeManager
        )
        val spotifyAdapter = com.laterbox.app.media.data.adapters.spotify.SpotifyMusicAdapter(
            musicDiscoveryProvider = spotifyDiscovery
        )
        val ytDlpAdapter = com.laterbox.app.media.data.adapters.ytdlp.YtDlpAdapter(
            appContext = context.applicationContext,
            runtimeManager = ytDlpRuntimeManager,
            diagnosticsBuffer = diagnosticsBuffer,
            warmServer = warmYtDlpServer
        )
        val xAdapter = com.laterbox.app.media.data.adapters.x.XMediaAdapter(
            okHttpClient = sharedOkHttpClient,
            fallbackYtDlpAdapter = ytDlpAdapter
        )
        val metadataAdapter = com.laterbox.app.media.data.adapters.metadata.MetadataOnlyAdapter(sharedOkHttpClient)
        val registry = com.laterbox.app.media.domain.adapter.AdapterRegistry(
            listOf(directAdapter, backendInboxAdapter, spotifyAdapter, xAdapter, ytDlpAdapter, metadataAdapter)
        )
        com.laterbox.app.media.domain.adapter.PlatformResolver(registry)
    }

    override val youTubeTranscriptDataSource: com.laterbox.app.transcript.data.YouTubeTranscriptDataSource by lazy {
        com.laterbox.app.transcript.data.LaterboxYouTubeTranscriptDataSource(
            appContext = context.applicationContext,
            runtimeManager = ytDlpRuntimeManager,
            warmServer = warmYtDlpServer
        )
    }

    override val youTubeTranscriptExtractor: com.laterbox.app.transcript.data.YouTubeTranscriptExtractor by lazy {
        com.laterbox.app.transcript.data.YouTubeTranscriptExtractor(
            dataSource = youTubeTranscriptDataSource,
            isOnlineServicesPaused = { remoteConfigManager.currentConfig.maintenance.isOnlineServicesPaused },
            onTranscriptFeatureUsed = { analyticsTracker.trackFeatureUsed("youtube_transcripts") },
            onPerformanceMetric = { metric, ms -> analyticsTracker.trackPerformanceMetric(metric, ms) },
            onErrorObserved = { cat -> analyticsTracker.trackErrorObserved(cat) },
        )
    }

    override val transcriptExportManager: com.laterbox.app.transcript.export.TranscriptExportManager by lazy {
        com.laterbox.app.transcript.export.TranscriptExportManager(
            context = context.applicationContext,
            mediaRepository = mediaRepository
        )
    }

    private val moviesOkHttpClient: okhttp3.OkHttpClient by lazy {
        sharedOkHttpClient.newBuilder()
            .addInterceptor(clientHeadersInterceptor)
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    override val moviesRepository: com.laterbox.app.movies.domain.repository.MoviesRepository by lazy {
        val nativeOkHttpClient = sharedOkHttpClient.newBuilder()
            .cache(null) // Keep direct signed stream resolution cache-free while reusing ConnectionPool(8, 5m)
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val nativeStreamResolver = com.laterbox.app.movies.data.provider.MovieBoxNativeStreamResolver(
            okHttpClient = nativeOkHttpClient,
        )
        val movieBoxProvider = com.laterbox.app.movies.data.provider.MovieBoxProvider(
            okHttpClient = moviesOkHttpClient,
            baseUrlProvider = {
                resolveBackendBaseUrl()
            },
            appCheckTokenProvider = { forceRefresh ->
                getBackendAppCheckToken(forceRefresh)
            },
            authHeaderProvider = { forceRefresh ->
                getBackendAuthHeader(forceRefresh)
            },
            authDiagnosticProvider = {
                backendAuthProvider.lastResolutionReason
            },
            nativeStreamResolver = nativeStreamResolver,
        )
        val iaProvider = com.laterbox.app.movies.data.provider.InternetArchiveMoviesProvider(moviesOkHttpClient)
        val tvMazeProvider = com.laterbox.app.movies.data.provider.TvMazeSeriesProvider(moviesOkHttpClient)
        val tmdbProvider = com.laterbox.app.movies.data.provider.TmdbOptionalMoviesProvider(
            okHttpClient = moviesOkHttpClient,
            apiKeyProvider = { userPreferencesRepository.userPreferencesFlow.first().tmdbApiKey }
        )
        com.laterbox.app.movies.data.repository.MoviesRepositoryImpl(
            moviesDao = database.moviesDao(),
            internetArchiveProvider = iaProvider,
            tvMazeProvider = tvMazeProvider,
            tmdbProvider = tmdbProvider,
            fixtureProvider = com.laterbox.app.movies.data.fixtures.DevelopmentMoviesFixtureProvider(),
            movieBoxProvider = movieBoxProvider,
            useSampleFixturesOnlyProvider = {
                com.laterbox.app.BuildConfig.DEBUG &&
                    userPreferencesRepository.userPreferencesFlow.first().moviesUseSampleFixturesOnly
            },
            mediaResolver = com.laterbox.app.movies.data.resolver.MediaResolver(database.moviesDao()),
            downloadedAssetDao = database.downloadedAssetDao(),
            localMediaUriResolver = { relPath ->
                val file = sharedMediaStorageManager.resolveFile(relPath)
                if (file.exists() && file.length() > 0L) android.net.Uri.fromFile(file).toString() else null
            },
            subtitleDownloadManager = subtitleDownloadManager,
            downloadPlaybackProgressDao = database.downloadPlaybackProgressDao(),
            isMovieBoxEnabled = {
                val cfg = remoteConfigManager.currentConfig
                !cfg.maintenance.isOnlineServicesPaused &&
                    cfg.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_PROVIDER_MOVIEBOX)
            },
            isInternetArchiveEnabled = {
                val cfg = remoteConfigManager.currentConfig
                !cfg.maintenance.isOnlineServicesPaused &&
                    cfg.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_PROVIDER_INTERNET_ARCHIVE)
            },
            isTvMazeEnabled = {
                val cfg = remoteConfigManager.currentConfig
                !cfg.maintenance.isOnlineServicesPaused &&
                    cfg.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_PROVIDER_TVMAZE)
            },
            isTmdbEnabled = {
                !remoteConfigManager.currentConfig.maintenance.isOnlineServicesPaused
            },
            onAnalyticsPerformance = { metricName, durationMs, screenId ->
                analyticsTracker.trackPerformanceMetric(
                    metricName = metricName,
                    metricValueMs = durationMs,
                    screenId = screenId,
                )
            },
            onAnalyticsError = { category, screenId ->
                analyticsTracker.trackErrorObserved(
                    errorCategory = category,
                    screenId = screenId,
                )
            },
            intelligenceSignalLogger = intelligenceSignalLogger,
            userUnderstandingRepository = userUnderstandingRepository,
            intelligenceDao = database.intelligenceDao(),
        )
    }

    override val moviesDownloadBridge: com.laterbox.app.movies.data.download.MoviesDownloadBridge by lazy {
        com.laterbox.app.movies.data.download.MoviesDownloadBridge(
            mediaRepository = mediaRepository,
            intelligenceSignalLogger = intelligenceSignalLogger
        )
    }

    override val appStorageManager: com.laterbox.app.storage.AppStorageManager by lazy {
        com.laterbox.app.storage.AppStorageManager(
            context = context.applicationContext,
            moviesDao = database.moviesDao(),
            downloadTaskDao = database.downloadTaskDao(),
            mediaRepository = mediaRepository
        )
    }

    override val remoteConfigManager: com.laterbox.app.remoteconfig.RemoteConfigManager by lazy {
        val rcOkHttp = sharedOkHttpClient.newBuilder()
            .addInterceptor(clientHeadersInterceptor)
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val versionCode = com.laterbox.app.BuildConfig.VERSION_CODE
        val cache = com.laterbox.app.remoteconfig.RemoteConfigCache(context.applicationContext) {
            resolveBackendBaseUrl()
        }
        val client = com.laterbox.app.remoteconfig.RemoteConfigClient(
            okHttpClient = rcOkHttp,
            baseUrlProvider = { resolveBackendBaseUrl() },
            appCheckTokenProvider = { forceRefresh -> getBackendAppCheckToken(forceRefresh) },
            authHeaderProvider = { forceRefresh -> getBackendAuthHeader(forceRefresh) },
            clientVersionCode = versionCode,
            clientVersionName = com.laterbox.app.BuildConfig.VERSION_NAME,
        )
        val repository = com.laterbox.app.remoteconfig.RemoteConfigRepository(
            cache = cache,
            client = client,
            clientVersionCode = versionCode,
            versionGate = versionGate,
        )
        com.laterbox.app.remoteconfig.RemoteConfigManager(repository = repository)
    }

    override val accountManager: com.laterbox.app.auth.LaterboxAccountManager by lazy {
        com.laterbox.app.auth.LaterboxAccountManager(
            database = database,
            userPreferencesRepository = userPreferencesRepository,
            eiClientProvider = { eiClient },
            onRequestSync = { eiSyncCoordinator.syncSignedInAccountNow() }
        )
    }

    override val eiClient: com.laterbox.app.intelligence.LaterboxEiClient by lazy {
        val eiOkHttp = sharedOkHttpClient.newBuilder()
            .addInterceptor(clientHeadersInterceptor)
            .connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        com.laterbox.app.intelligence.LaterboxEiClient(
            okHttpClient = eiOkHttp,
            baseUrlProvider = { resolveBackendBaseUrl() },
            authHeaderProvider = { forceRefresh -> getBackendAuthHeader(forceRefresh) },
            extraHeadersProvider = { forceRefresh -> accountManager.resolveExtraEiHeaders(forceRefresh) }
        )
    }

    override val eiSyncCoordinator: com.laterbox.app.intelligence.EiSyncCoordinator by lazy {
        com.laterbox.app.intelligence.EiSyncCoordinator(
            database = database,
            userPreferencesRepository = userPreferencesRepository,
            userUnderstandingRepository = userUnderstandingRepository,
            eiClient = eiClient,
            isNetworkAvailable = {
                runCatching {
                    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                    val net = cm?.activeNetwork ?: return@runCatching false
                    val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
                    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }.getOrDefault(true)
            },
            isEiEnabled = {
                val cfg = remoteConfigManager.currentConfig
                !cfg.maintenance.isOnlineServicesPaused &&
                    cfg.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_EXPERIENCE_INTELLIGENCE)
            },
            onRefreshRecommended = {
                com.laterbox.app.intelligence.EiSyncWorker.enqueueCompositionRefresh(context)
            }
        )
    }

    override val hybridRecommendationCoordinator: com.laterbox.app.intelligence.HybridRecommendationCoordinator by lazy {
        com.laterbox.app.intelligence.HybridRecommendationCoordinator(
            intelligenceDao = database.intelligenceDao(),
            userUnderstandingRepository = userUnderstandingRepository,
            userPreferencesRepository = userPreferencesRepository,
            eiClient = eiClient,
            isNetworkAvailable = {
                runCatching {
                    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                    val net = cm?.activeNetwork ?: return@runCatching false
                    val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
                    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }.getOrDefault(true)
            },
            isEiEnabled = {
                val cfg = remoteConfigManager.currentConfig
                !cfg.maintenance.isOnlineServicesPaused &&
                    cfg.isFeatureEnabled(com.laterbox.app.ai.RemoteCapabilities.KEY_EXPERIENCE_INTELLIGENCE)
            },
            moviesDao = database.moviesDao()
        )
    }

    override val homepageCompositionSnapshotStore: com.laterbox.app.movies.data.local.HomepageCompositionSnapshotStore by lazy {
        com.laterbox.app.movies.data.local.RoomHomepageCompositionSnapshotStore(
            intelligenceDao = database.intelligenceDao(),
            userPreferencesRepository = userPreferencesRepository
        )
    }

    override val contentUnderstandingEngine: com.laterbox.app.movies.domain.engine.ContentUnderstandingEngine by lazy {
        com.laterbox.app.movies.domain.engine.ContentUnderstandingEngine()
    }

    override val sessionIntentTracker: com.laterbox.app.intelligence.SessionIntentTracker by lazy {
        com.laterbox.app.intelligence.SessionIntentTracker()
    }

    override val userUnderstandingEngine: com.laterbox.app.intelligence.UserUnderstandingEngine by lazy {
        com.laterbox.app.intelligence.UserUnderstandingEngine(
            userUnderstandingRepository = userUnderstandingRepository,
            moviesDao = database.moviesDao(),
            sessionIntentTracker = sessionIntentTracker
        )
    }

    override val recommendationCandidateGenerator: com.laterbox.app.movies.domain.engine.RecommendationCandidateGenerator by lazy {
        com.laterbox.app.movies.domain.engine.RecommendationCandidateGenerator(
            contentEngine = contentUnderstandingEngine,
            sessionIntentTracker = sessionIntentTracker
        )
    }

    override val recommendationRanker: com.laterbox.app.movies.domain.engine.RecommendationRanker by lazy {
        com.laterbox.app.movies.domain.engine.RecommendationRanker(
            contentEngine = contentUnderstandingEngine,
            userEngine = userUnderstandingEngine,
            sessionIntentTracker = sessionIntentTracker
        )
    }

    override val homepageComposer: com.laterbox.app.movies.domain.engine.HomepageComposer by lazy {
        com.laterbox.app.movies.domain.engine.HomepageComposer()
    }

    override val heroSpotlightSelector: com.laterbox.app.movies.domain.engine.HeroSpotlightSelector by lazy {
        com.laterbox.app.movies.domain.engine.HeroSpotlightSelector(
            contentEngine = contentUnderstandingEngine,
            userEngine = userUnderstandingEngine,
            sessionIntentTracker = sessionIntentTracker
        )
    }

    override val surpriseMeSelector: com.laterbox.app.movies.domain.engine.SurpriseMeSelector by lazy {
        com.laterbox.app.movies.domain.engine.SurpriseMeSelector(
            contentEngine = contentUnderstandingEngine,
            ranker = recommendationRanker,
            candidateGenerator = recommendationCandidateGenerator,
            sessionIntentTracker = sessionIntentTracker
        )
    }

    override val localExperienceEvaluator: com.laterbox.app.intelligence.local.LocalExperienceEvaluator by lazy {
        com.laterbox.app.intelligence.local.LocalExperienceEvaluator(
            evaluationDao = database.experienceEvaluationDao(),
            userPreferencesRepository = userPreferencesRepository
        )
    }

    override val backendAiClient: com.laterbox.app.ai.LaterboxBackendAiClient by lazy {
        val aiOkHttp = sharedOkHttpClient.newBuilder()
            .addInterceptor(clientHeadersInterceptor)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        com.laterbox.app.ai.LaterboxBackendAiClient(
            okHttpClient = aiOkHttp,
            baseUrlProvider = { resolveBackendBaseUrl() },
            appCheckTokenProvider = { forceRefresh -> getBackendAppCheckToken(forceRefresh) },
            authHeaderProvider = { forceRefresh -> getBackendAuthHeader(forceRefresh) },
            extraHeadersProvider = { forceRefresh -> accountManager.resolveExtraEiHeaders(forceRefresh) }
        )
    }

    override val analyticsTracker: com.laterbox.app.analytics.LaterboxAnalyticsTracker by lazy {
        val analyticsOkHttp = sharedOkHttpClient.newBuilder()
            .addInterceptor(clientHeadersInterceptor)
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val remoteAnalyticsEnabledFlow = remoteConfigManager.state
            .map { it.activeConfig.analyticsCollectionEnabled }
            .stateIn(
                scope = containerScope,
                started = kotlinx.coroutines.flow.SharingStarted.Eagerly,
                initialValue = remoteConfigManager.currentConfig.analyticsCollectionEnabled,
            )
        com.laterbox.app.analytics.LaterboxAnalyticsTracker(
            appContext = context.applicationContext,
            okHttpClient = analyticsOkHttp,
            baseUrlProvider = { resolveBackendBaseUrl() },
            appCheckTokenProvider = { forceRefresh -> getBackendAppCheckToken(forceRefresh) },
            authHeaderProvider = { forceRefresh -> getBackendAuthHeader(forceRefresh) },
            remoteCollectionEnabledProvider = {
                internalDebugTools.isAnalyticsAllowed() && remoteConfigManager.currentConfig.analyticsCollectionEnabled
            },
            remoteCollectionFlow = remoteAnalyticsEnabledFlow,
        ).also { tracker ->
            remoteConfigManager.attachAnalyticsTracker(tracker)
        }
    }

    override val notificationTelemetryClient: com.laterbox.app.reminders.intelligence.NotificationTelemetryClient by lazy {
        val notifOkHttp = sharedOkHttpClient.newBuilder()
            .addInterceptor(clientHeadersInterceptor)
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val remoteAnalyticsEnabledFlow = remoteConfigManager.state
            .map { it.activeConfig.analyticsCollectionEnabled }
            .stateIn(
                scope = containerScope,
                started = kotlinx.coroutines.flow.SharingStarted.Eagerly,
                initialValue = remoteConfigManager.currentConfig.analyticsCollectionEnabled,
            )
        com.laterbox.app.reminders.intelligence.NotificationTelemetryClient(
            appContext = context.applicationContext,
            okHttpClient = notifOkHttp,
            baseUrlProvider = { resolveBackendBaseUrl() },
            authHeaderProvider = { forceRefresh -> getBackendAuthHeader(forceRefresh) },
            installIdProvider = { userPreferencesRepository.getOrCreateInstallId() },
            remoteCollectionEnabledProvider = {
                internalDebugTools.isAnalyticsAllowed() && remoteConfigManager.currentConfig.analyticsCollectionEnabled
            },
            remoteCollectionFlow = remoteAnalyticsEnabledFlow,
            batchFlushDelayMs = 45_000L,
            batchFlushThreshold = 15,
        )
    }

    override suspend fun resolveBackendBaseUrl(): String {
        internalDebugTools.probeStagingIfNeeded()
        val configured = userPreferencesRepository.userPreferencesFlow.first().movieBoxApiBaseUrl
            .ifBlank { com.laterbox.app.BuildConfig.MOVIEBOX_API_BASE_URL }
            .trim()
            .trimEnd('/')
        val resolved = internalDebugTools.resolveActiveBackendBaseUrl(configured)
            .trim()
            .trimEnd('/')
        cachedBackendBaseUrl = resolved
        return resolved
    }

    private val backendAuthProvider: com.laterbox.app.auth.LaterboxBackendAuthProvider by lazy {
        com.laterbox.app.auth.LaterboxBackendAuthProvider.createFirebaseBacked(context.applicationContext)
    }

    override suspend fun getBackendAppCheckToken(forceRefresh: Boolean): String? {
        return backendAuthProvider.resolveAppCheckOnlyToken(forceRefresh)
    }

    override suspend fun getBackendAuthHeader(forceRefresh: Boolean): Pair<String, String>? {
        return backendAuthProvider.resolveHeaderPair(forceRefresh)
    }
}
