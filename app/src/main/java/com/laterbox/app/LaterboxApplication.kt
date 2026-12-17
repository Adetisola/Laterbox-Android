package com.laterbox.app

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.google.firebase.Firebase
import com.google.firebase.appcheck.appCheck
import com.laterbox.app.data.metadata.MetadataSyncWorker
import com.laterbox.app.di.AppContainer
import com.laterbox.app.di.DefaultAppContainer
import com.laterbox.app.reminders.smart.SmartReminderCoordinator
import com.laterbox.app.update.ApkInstallerHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class LaterboxApplication : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient {
                if (::container.isInitialized) {
                    container.imageOkHttpClient
                } else {
                    okhttp3.OkHttpClient.Builder()
                        .dns(com.laterbox.app.network.ResilientDns.INSTANCE)
                        .build()
                }
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.22)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(120L * 1024L * 1024L)
                    .build()
            }
            .allowRgb565(true)
            .allowHardware(true)
            .respectCacheHeaders(false)
            .crossfade(false)
            .build()
    }

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var lastReconcileAtMs: Long = 0L
    @Volatile
    private var lastEiBackgroundSyncAtMs: Long = 0L

    private suspend fun reconcileInspectionsIfNeeded(minIntervalMs: Long = 30_000L) {
        val now = System.currentTimeMillis()
        if (now - lastReconcileAtMs < minIntervalMs) return
        lastReconcileAtMs = now
        try {
            container.mediaInspectionManager.reconcileInspections()
        } catch (t: Throwable) {
            Log.w("LaterboxApplication", "Inspection reconciliation warning: ${t.message}")
        }
    }

    override fun onCreate() {
        super.onCreate()
        com.laterbox.app.ai.AppCapabilityRegistry.initialize(this)
        container = DefaultAppContainer(this)

        // Bypass background workers and App Check in Robolectric / unit test environments
        if (android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return
        }

        // Initialize Firebase App Check: Debug provider in debug builds, Play Integrity in release/benchmark builds
        try {
            Firebase.appCheck.installAppCheckProviderFactory(
                com.laterbox.app.auth.AppCheckProviderResolver.resolve()
            )
            Log.d("LaterboxApplication", "Installed App Check provider factory")
        } catch (e: Exception) {
            Log.w("LaterboxApplication", "Failed to install App Check provider: ${e.message}")
        }

        // Move Remote Config + ConnectivityManager initialization off the main thread so
        // OkHttp 40MB DiskCache, RemoteConfigCache DataStore, and Binder IPC never block Application.onCreate().
        applicationScope.launch {
            runCatching { container.connectivityObserver.start() }
            runCatching { container.remoteConfigManager.initializeNonBlocking() }
        }

        // Stage non-first-frame Room/DataStore/WorkManager/yt-dlp/FFmpeg work after initial frame renders
        val startupBeginMs = android.os.SystemClock.elapsedRealtime()
        applicationScope.launch {
            try {
                // Defer all DataStore/Room/WorkManager startup work until after initial paint
                // so nothing contends with MainActivity's splash screen preferences read.
                kotlinx.coroutines.delay(350L)

                container.userPreferencesRepository.recordFirstLaunchIfNeeded()
                container.userPreferencesRepository.retireLegacyAnalyticsOptOutPreferences()
                container.userPreferencesRepository.retireLegacyPersonalizationOptOutPreferences()
                // Pre-warm AppCapabilityRegistry manifest off the main thread
                runCatching { com.laterbox.app.ai.AppCapabilityRegistry.MANIFEST_VERSION }

                container.database.savedLinkDao().resetStuckFetchingLinks()
                MetadataSyncWorker.enqueue(this@LaterboxApplication)

                com.laterbox.app.reminders.AlarmMigrationManager.migrateIfNeeded(this@LaterboxApplication, container)
                container.userPreferencesRepository.migrateCustomSmartReminderIfNeeded()

                val prefs = container.userPreferencesRepository.userPreferencesFlow.first()
                val smartSettings = prefs.toSmartReminderSettings()
                SmartReminderCoordinator.sync(
                    context = this@LaterboxApplication,
                    settings = smartSettings.copy(
                        enabled = smartSettings.enabled &&
                            container.remoteConfigManager.isFeatureEnabled(
                                com.laterbox.app.ai.RemoteCapabilities.KEY_SMART_REMINDERS
                            )
                    )
                )
                com.laterbox.app.reminders.AutomaticNotificationWorker.sync(
                    context = this@LaterboxApplication,
                    defaultNotificationsEnabled = prefs.defaultNotificationsEnabled
                )

                // Recover any interrupted media downloads after first frame
                container.mediaRepository.recoverInterruptedTasks()
                val startupElapsedMs = (android.os.SystemClock.elapsedRealtime() - startupBeginMs).coerceIn(0L, 600_000L).toInt()
                container.analyticsTracker.trackPerformanceMetric("app_startup_ms", startupElapsedMs)
                runCatching { container.intelligenceSignalLogger.logSessionLifecycle(started = true, entryPoint = "app_launch") }

                applicationScope.launch {
                    try {
                        kotlinx.coroutines.delay(1_150L)
                        val status = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            androidx.profileinstaller.ProfileVerifier.getCompilationStatusAsync().get()
                        }
                        Log.i(
                            "LaterboxProfile",
                            "profile_result=${status.profileInstallResultCode} " +
                                "compiled=${status.isCompiledWithProfile} " +
                                "enqueued=${status.hasProfileEnqueuedForCompilation()}"
                        )
                    } catch (_: Exception) {
                    }
                }

                // Defer heavy binary warmup, file sweep, APK cleanup, and inspection reconciliation
                // until after first frame has settled
                kotlinx.coroutines.delay(2_500L)

                try {
                    container.ytDlpRuntimeManager.ensureYtDlpInitialized()
                    applicationScope.launch {
                        try {
                            container.ytDlpRuntimeManager.ensureFfmpegInitialized()
                        } catch (t: Throwable) {
                            Log.w("LaterboxApplication", "FFmpeg background pre-warm warning: ${t.message}")
                        }
                    }
                } catch (t: Throwable) {
                    Log.w("LaterboxApplication", "yt-dlp runtime init warning: ${t.message}")
                }

                container.appStorageManager.runMaintenanceCleanup()
                com.laterbox.app.storage.StorageMaintenanceWorker.enqueuePeriodic(this@LaterboxApplication)
                runCatching { container.userUnderstandingRepository.bootstrapFromExistingLibraryIfNeeded() }
                runCatching { container.userUnderstandingRepository.runDailyMaintenance() }
                runCatching { container.accountManager.refreshSessionFromStorage() }
                com.laterbox.app.intelligence.EiSyncWorker.enqueuePeriodic(this@LaterboxApplication)

                try {
                    val currentVersion = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
                    ApkInstallerHelper.cleanupOldUpdateApks(this@LaterboxApplication, currentVersion)
                } catch (t: Throwable) {
                    Log.w("LaterboxApplication", "Failed to clean old update APKs: ${t.message}")
                }

                reconcileInspectionsIfNeeded()
                com.laterbox.app.movies.data.cache.MoviesMediaCache.warmUp(this@LaterboxApplication)

                // Check for yt-dlp binary updates if > 24 hours (deferred to prevent startup lock contention)
                applicationScope.launch {
                    kotlinx.coroutines.delay(15_000L)
                    try {
                        if (container.remoteConfigManager.isFeatureEnabled(
                                com.laterbox.app.ai.RemoteCapabilities.KEY_YTDLP_AUTO_UPDATE
                            )
                        ) {
                            container.ytDlpUpdater.updateIfStale()
                        }
                    } catch (t: Throwable) {
                        Log.w("LaterboxApplication", "Deferred yt-dlp update check error: ${t.message}")
                    }
                }
            } catch (t: Throwable) {
                Log.w("LaterboxApplication", "Deferred startup background task warning: ${t.message}")
            }
        }

        // Observe app-level foreground/background transitions reliably via ProcessLifecycleOwner.
        // Dispatch connectivity/remote-config/analytics work off the main thread so cold-start
        // ProcessLifecycleOwner.onStart() never triggers SharedPreferences disk I/O or Binder IPC on UI thread.
        val isFirstProcessStart = java.util.concurrent.atomic.AtomicBoolean(true)
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                    val coldStart = isFirstProcessStart.compareAndSet(true, false)
                    applicationScope.launch {
                        if (!coldStart) {
                            runCatching { container.connectivityObserver.refresh() }
                            runCatching { container.remoteConfigManager.onAppForegrounded() }
                        }
                        runCatching { container.analyticsTracker.onAppForegrounded() }
                        reconcileInspectionsIfNeeded()
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastEiBackgroundSyncAtMs >= EI_FOREGROUND_SYNC_MIN_INTERVAL_MS) {
                            lastEiBackgroundSyncAtMs = nowMs
                            runCatching { container.eiSyncCoordinator.runBackgroundSync() }
                        }
                    }
                }

                override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                    applicationScope.launch {
                        runCatching { container.remoteConfigManager.onAppBackgrounded() }
                        runCatching { container.analyticsTracker.onAppBackgrounded() }
                        runCatching { container.notificationTelemetryClient.flushAsync() }
                    }
                }
            }
        )
    }

    companion object {
        private const val EI_FOREGROUND_SYNC_MIN_INTERVAL_MS = 5 * 60_000L
    }
}
