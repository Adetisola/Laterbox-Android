package com.laterbox.app.media.share

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.laterbox.app.media.data.db.entity.DownloadPlaybackProgressKey
import com.laterbox.app.media.domain.model.MediaAsset
import com.laterbox.app.media.ui.downloads.DownloadLibraryEntry
import com.laterbox.app.movies.data.download.MoviesDownloadBridge
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.ui.navigation.LaterboxDeepLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.resume

sealed interface LaterboxShareTarget {
    data class TitleDeepLink(
        val title: String,
        val shareUrl: String,
        val kind: MediaKind
    ) : LaterboxShareTarget

    data class LocalFile(
        val title: String,
        val file: File,
        val mimeType: String
    ) : LaterboxShareTarget

    data object BlockedEpisodeShare : LaterboxShareTarget

    data object Unavailable : LaterboxShareTarget
}

object LaterboxShareHelper {

    private val shareSignalScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun isBlockedEpisodeAsset(asset: MediaAsset): Boolean {
        if (asset.contentCategory.equals(MoviesDownloadBridge.CATEGORY_EPISODE, ignoreCase = true)) {
            return true
        }
        val parts = DownloadPlaybackProgressKey.parseMediaParts(asset.sourceRef) ?: return false
        return parts.seasonNumber != null || parts.episodeNumber != null
    }

    fun resolveTitleShareUrl(item: MovieTitleSummary): String? =
        LaterboxDeepLinks.buildTitleUrl(
            providerId = item.providerId,
            titleId = item.id,
            kind = item.kind
        )

    fun resolveSeriesGroupShareUrl(group: DownloadLibraryEntry.SeriesGroup): String? =
        LaterboxDeepLinks.buildSeriesUrl(
            providerId = group.providerId,
            titleId = group.titleId
        )

    fun classifyAssetShareTarget(context: Context, asset: MediaAsset): LaterboxShareTarget {
        if (isBlockedEpisodeAsset(asset)) {
            return LaterboxShareTarget.BlockedEpisodeShare
        }

        val mediaParts = DownloadPlaybackProgressKey.parseMediaParts(asset.sourceRef)
        val isDownloadedMovie =
            asset.contentCategory.equals(MoviesDownloadBridge.CATEGORY_MOVIE, ignoreCase = true) ||
                mediaParts != null
        if (isDownloadedMovie) {
            if (mediaParts == null) return LaterboxShareTarget.Unavailable
            val shareUrl = LaterboxDeepLinks.buildMovieUrl(
                providerId = mediaParts.providerId,
                titleId = mediaParts.titleId
            ) ?: return LaterboxShareTarget.Unavailable
            val cleanTitle = cleanMovieDisplayTitle(asset.title)
            return LaterboxShareTarget.TitleDeepLink(
                title = cleanTitle,
                shareUrl = shareUrl,
                kind = MediaKind.MOVIE
            )
        }

        val shareableFile = resolveShareableFile(context, asset) ?: return LaterboxShareTarget.Unavailable
        val displayTitle = asset.title?.takeIf { it.isNotBlank() } ?: shareableFile.name
        val mime = asset.mimeType.takeIf { it.isNotBlank() } ?: "*/*"
        return LaterboxShareTarget.LocalFile(
            title = displayTitle,
            file = shareableFile,
            mimeType = mime
        )
    }

    fun resolveShareableFile(context: Context, asset: MediaAsset): File? {
        val relative = asset.localPath.trim().takeIf { it.isNotEmpty() } ?: return null
        val mediaRoot = File(context.filesDir, "media").canonicalFile
        val updatesRoot = File(context.cacheDir, "updates").canonicalFile
        val candidate = runCatching { File(mediaRoot, relative).canonicalFile }.getOrNull()
            ?: return null

        val inAllowedRoot = isPathWithinRoot(mediaRoot.path, candidate.path) ||
            isPathWithinRoot(updatesRoot.path, candidate.path)
        if (!inAllowedRoot) return null
        if (!candidate.exists() || !candidate.isFile) return null
        return candidate
    }

    internal fun isPathWithinRoot(rootCanonicalPath: String, candidateCanonicalPath: String): Boolean {
        val normalizedRoot = rootCanonicalPath.trimEnd(File.separatorChar)
        if (normalizedRoot.isEmpty()) return false
        return candidateCanonicalPath.startsWith(normalizedRoot + File.separatorChar)
    }

    internal fun cleanMovieDisplayTitle(rawTitle: String?): String {
        val cleaned = rawTitle?.trim().orEmpty()
        if (cleaned.isEmpty()) return "Movie on Laterbox"
        return cleaned.replace(Regex("""\s*\([^)]*\)\s*$"""), "").trim().ifEmpty { cleaned }
    }

    fun shareTitle(context: Context, item: MovieTitleSummary): Boolean {
        val url = resolveTitleShareUrl(item)
        if (url == null) {
            com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                context,
                "Unable to create share link for this title.",
                com.laterbox.app.ui.components.LaterboxToastVariant.ERROR
            )
            return false
        }
        val launched = launchTextShare(context, title = item.title, url = url)
        if (launched) {
            recordShareIntelligenceSignal(context, item)
        }
        return launched
    }

    fun shareMovieDetails(
        context: Context,
        providerId: String,
        titleId: String,
        title: String,
        kind: MediaKind
    ): Boolean {
        val url = LaterboxDeepLinks.buildTitleUrl(providerId, titleId, kind)
        if (url == null) {
            com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                context,
                "Unable to create share link for this title.",
                com.laterbox.app.ui.components.LaterboxToastVariant.ERROR
            )
            return false
        }
        val launched = launchTextShare(context, title = title, url = url)
        if (launched) {
            recordShareIntelligenceSignal(
                context,
                MovieTitleSummary(
                    id = titleId,
                    providerId = providerId,
                    kind = kind,
                    title = title
                )
            )
        }
        return launched
    }

    private fun recordShareIntelligenceSignal(context: Context, item: MovieTitleSummary) {
        val app = context.applicationContext as? com.laterbox.app.LaterboxApplication ?: return
        app.container.let { container ->
            shareSignalScope.launch {
                val enriched = runCatching {
                    container.moviesRepository.getDetails(item.providerId, item.id, forceRefresh = false)
                        .getOrNull()
                        ?.summary
                }.getOrNull() ?: item
                container.intelligenceSignalLogger.logTitleShared(enriched)
            }
        }
    }

    fun shareSeriesGroup(context: Context, group: DownloadLibraryEntry.SeriesGroup): Boolean {
        val url = resolveSeriesGroupShareUrl(group)
        if (url == null) {
            com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                context,
                "Unable to create share link for this series.",
                com.laterbox.app.ui.components.LaterboxToastVariant.ERROR
            )
            return false
        }
        return launchTextShare(context, title = group.seriesTitle, url = url)
    }

    fun shareAsset(context: Context, asset: MediaAsset): Boolean {
        return when (val target = classifyAssetShareTarget(context, asset)) {
            is LaterboxShareTarget.TitleDeepLink ->
                launchTextShare(context, title = target.title, url = target.shareUrl)

            is LaterboxShareTarget.LocalFile ->
                launchFileShare(context, target)

            LaterboxShareTarget.BlockedEpisodeShare -> {
                com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                    context,
                    "Share the series page instead of individual downloaded episodes.",
                    com.laterbox.app.ui.components.LaterboxToastVariant.WARNING
                )
                false
            }

            LaterboxShareTarget.Unavailable -> {
                com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                    context,
                    "This downloaded file is unavailable to share.",
                    com.laterbox.app.ui.components.LaterboxToastVariant.WARNING
                )
                false
            }
        }
    }

    sealed interface CardExportOutcome {
        data class Shared(
            val uri: Uri,
            val savedToPublicGallery: Boolean,
        ) : CardExportOutcome

        data class SavedButShareFailed(
            val uri: Uri,
            val savedToPublicGallery: Boolean,
            val errorMessage: String,
        ) : CardExportOutcome

        data class Failed(
            val errorMessage: String,
        ) : CardExportOutcome
    }

    @VisibleForTesting
    internal data class SavedShareImage(
        val uri: Uri,
        val savedToPublicGallery: Boolean,
    )

    fun buildTitleShareCaption(title: String, url: String): String =
        "Watch \"$title\" on Laterbox\n$url"

    suspend fun exportAndShareTitleCard(
        context: Context,
        item: MovieTitleSummary,
        theme: ShareCardTheme,
        nowMs: Long = System.currentTimeMillis(),
    ): CardExportOutcome {
        val shareUrl = resolveTitleShareUrl(item)
            ?: return CardExportOutcome.Failed("Unable to create share link for this title.")
        val cardData = TitleShareCardMetadataMapper.fromSummary(item)

        val bitmap = try {
            LaterboxShareCardRenderer.renderCardBitmap(
                context = context,
                card = cardData,
                theme = theme
            )
        } catch (t: Throwable) {
            return CardExportOutcome.Failed(
                t.message?.takeIf { it.isNotBlank() } ?: "Unable to render share card."
            )
        }

        val savedImage = try {
            val filename = buildShareCardFilename(item.title, theme, nowMs)
            saveBitmapToShareUri(
                context = context,
                bitmap = bitmap,
                filename = filename
            )
        } catch (t: Throwable) {
            return CardExportOutcome.Failed(
                t.message?.takeIf { it.isNotBlank() } ?: "Unable to save share card image."
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }

        val shareIntent = buildCardShareIntent(
            title = item.title,
            url = shareUrl,
            contentUri = savedImage.uri
        )
        val launched = launchChooser(
            context = context,
            sendIntent = shareIntent,
            chooserTitle = "Share ${item.title}",
            showFailureToast = false
        )
        return if (launched) {
            recordShareIntelligenceSignal(context, item)
            CardExportOutcome.Shared(
                uri = savedImage.uri,
                savedToPublicGallery = savedImage.savedToPublicGallery
            )
        } else {
            val preservationNote = if (savedImage.savedToPublicGallery) {
                "Card saved to Pictures/Laterbox, but no app was found to share it."
            } else {
                "Card exported, but no app was found to share it."
            }
            CardExportOutcome.SavedButShareFailed(
                uri = savedImage.uri,
                savedToPublicGallery = savedImage.savedToPublicGallery,
                errorMessage = preservationNote
            )
        }
    }

    @VisibleForTesting
    internal fun buildCardShareIntent(
        title: String,
        url: String,
        contentUri: Uri,
    ): Intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, buildTitleShareCaption(title = title, url = url))
        putExtra(Intent.EXTRA_STREAM, contentUri)
        clipData = ClipData.newRawUri(title, contentUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    internal fun buildShareCardFilename(
        title: String,
        theme: ShareCardTheme,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val cleanBase = title
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .trim()
            .replace(Regex("\\s+"), "_")
            .take(56)
            .ifBlank { "Laterbox_Card" }
        val themeTag = theme.name.lowercase(Locale.US)
        return "Laterbox_${cleanBase}_${themeTag}_${nowMs}.png"
    }

    @VisibleForTesting
    internal suspend fun saveBitmapToShareUri(
        context: Context,
        bitmap: Bitmap,
        filename: String,
    ): SavedShareImage = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val uri = savePngToMediaStoreApi29Plus(context, bitmap, filename)
            SavedShareImage(uri = uri, savedToPublicGallery = true)
        } else {
            savePngLegacyOrCache(context, bitmap, filename)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun savePngToMediaStoreApi29Plus(
        context: Context,
        bitmap: Bitmap,
        filename: String,
    ): Uri {
        val resolver = context.contentResolver
        val collectionUri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Laterbox")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(collectionUri, values)
            ?: throw IllegalStateException("Failed to create MediaStore image entry")
        if (uri.scheme != "content") {
            resolver.delete(uri, null, null)
            throw IllegalStateException("Unexpected non-content URI returned from MediaStore")
        }

        try {
            val written = resolver.openOutputStream(uri)?.use { out ->
                val encoded = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
                encoded
            } ?: throw IllegalStateException("Failed to open MediaStore output stream")

            if (!written) {
                throw IllegalStateException("Failed to encode share card PNG")
            }

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun savePngLegacyOrCache(
        context: Context,
        bitmap: Bitmap,
        filename: String,
    ): SavedShareImage {
        val hasLegacyWrite = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED

        if (hasLegacyWrite) {
            val legacySaved = runCatching {
                val publicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "Laterbox"
                )
                if (!publicDir.exists()) {
                    publicDir.mkdirs()
                }
                val destination = File(publicDir, filename)
                FileOutputStream(destination).use { out ->
                    val encoded = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush()
                    if (!encoded) throw IllegalStateException("PNG encode failed")
                }
                if (!destination.exists() || destination.length() <= 0L) {
                    throw IllegalStateException("Saved share card file is empty")
                }
                val scannedUri = withTimeoutOrNull(3_000L) {
                    suspendCancellableCoroutine<Uri?> { cont ->
                        MediaScannerConnection.scanFile(
                            context.applicationContext,
                            arrayOf(destination.absolutePath),
                            arrayOf("image/png")
                        ) { _, uri ->
                            if (cont.isActive) cont.resume(uri)
                        }
                    }
                }
                scannedUri?.takeIf { it.scheme == "content" }
            }.getOrNull()

            if (legacySaved != null) {
                return SavedShareImage(uri = legacySaved, savedToPublicGallery = true)
            }
        }

        // Scoped fallback on Android 8-9 when legacy storage permission is absent:
        // write into cache/share_cards and share strictly via FileProvider content:// URI.
        val cacheDir = File(context.cacheDir, "share_cards")
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        pruneStaleShareCardCache(cacheDir)
        val cacheFile = File(cacheDir, filename)
        FileOutputStream(cacheFile).use { out ->
            val encoded = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
            if (!encoded) {
                runCatching { cacheFile.delete() }
                throw IllegalStateException("Failed to encode share card PNG")
            }
        }
        if (!cacheFile.exists() || cacheFile.length() <= 0L) {
            runCatching { cacheFile.delete() }
            throw IllegalStateException("Share card cache file was not written")
        }
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            cacheFile
        )
        check(contentUri.scheme == "content") { "Share card URI must use content:// scheme" }
        return SavedShareImage(uri = contentUri, savedToPublicGallery = false)
    }

    private fun pruneStaleShareCardCache(cacheDir: File) {
        val cutoffMs = System.currentTimeMillis() - (24L * 60L * 60L * 1000L)
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoffMs) {
                runCatching { file.delete() }
            }
        }
    }

    private fun launchTextShare(context: Context, title: String, url: String): Boolean {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, buildTitleShareCaption(title = title, url = url))
        }
        return launchChooser(context, sendIntent, "Share $title")
    }

    private fun launchFileShare(context: Context, target: LaterboxShareTarget.LocalFile): Boolean {
        val contentUri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                target.file
            )
        }.getOrNull()
        if (contentUri == null || contentUri.scheme != "content") {
            com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                context,
                "Unable to prepare file for sharing.",
                com.laterbox.app.ui.components.LaterboxToastVariant.ERROR
            )
            return false
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = target.mimeType
            putExtra(Intent.EXTRA_SUBJECT, target.title)
            putExtra(Intent.EXTRA_STREAM, contentUri)
            clipData = ClipData.newRawUri(target.title, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return launchChooser(context, sendIntent, "Share ${target.title}")
    }

    private fun launchChooser(
        context: Context,
        sendIntent: Intent,
        chooserTitle: String,
        showFailureToast: Boolean = true,
    ): Boolean {
        val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(chooser)
            (context.applicationContext as? com.laterbox.app.LaterboxApplication)
                ?.container
                ?.analyticsTracker
                ?.trackFeatureUsed("media_share")
            true
        } catch (_: ActivityNotFoundException) {
            if (showFailureToast) {
                com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                    context,
                    "No app available to share with.",
                    com.laterbox.app.ui.components.LaterboxToastVariant.WARNING
                )
            }
            false
        } catch (_: SecurityException) {
            if (showFailureToast) {
                com.laterbox.app.ui.util.SaveFeedbackHelper.showInAppOrSystem(
                    context,
                    "Unable to open share sheet.",
                    com.laterbox.app.ui.components.LaterboxToastVariant.ERROR
                )
            }
            false
        }
    }

    enum class DirectShareApp(
        val id: String,
        val label: String,
        val candidatePackages: List<String>,
        val isSms: Boolean = false,
    ) {
        WHATSAPP("whatsapp", "WhatsApp", listOf("com.whatsapp", "com.whatsapp.w4b")),
        X("x", "X", listOf("com.twitter.android")),
        TELEGRAM("telegram", "Telegram", listOf("org.telegram.messenger", "org.telegram.messenger.web")),
        INSTAGRAM("instagram", "Instagram", listOf("com.instagram.android")),
        PINTEREST("pinterest", "Pinterest", listOf("com.pinterest")),
        SMS("sms", "Messages", emptyList(), isSms = true),
    }

    data class InstalledDirectShareTarget(
        val app: DirectShareApp,
        val resolvedPackage: String?,
        val iconDrawable: android.graphics.drawable.Drawable?,
    )

    fun resolveInstalledDirectShareTargets(context: Context): List<InstalledDirectShareTarget> {
        val pm = context.packageManager
        return DirectShareApp.entries.mapNotNull { app ->
            if (app.isSms) {
                val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
                val resolved = pm.resolveActivity(smsIntent, 0)
                if (resolved != null) {
                    val icon = runCatching { resolved.loadIcon(pm) }.getOrNull()
                    InstalledDirectShareTarget(app = app, resolvedPackage = resolved.activityInfo?.packageName, iconDrawable = icon)
                } else {
                    null
                }
            } else {
                val installedPkg = app.candidatePackages.firstOrNull { pkg ->
                    runCatching {
                        pm.getPackageInfo(pkg, 0)
                        true
                    }.getOrDefault(false)
                }
                if (installedPkg != null) {
                    val icon = runCatching { pm.getApplicationIcon(installedPkg) }.getOrNull()
                    InstalledDirectShareTarget(app = app, resolvedPackage = installedPkg, iconDrawable = icon)
                } else {
                    null
                }
            }
        }
    }

    suspend fun shareDirectlyToApp(
        context: Context,
        target: InstalledDirectShareTarget,
        item: MovieTitleSummary,
        theme: ShareCardTheme,
        nowMs: Long = System.currentTimeMillis(),
    ): CardExportOutcome {
        val shareUrl = resolveTitleShareUrl(item)
            ?: return CardExportOutcome.Failed("Unable to create share link for this title.")
        val caption = buildTitleShareCaption(item.title, shareUrl)

        if (target.app.isSms) {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply {
                putExtra("sms_body", caption)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            val launched = runCatching {
                context.startActivity(smsIntent)
                true
            }.getOrDefault(false)
            return if (launched) {
                recordShareIntelligenceSignal(context, item)
                CardExportOutcome.Shared(uri = Uri.parse(shareUrl), savedToPublicGallery = false)
            } else {
                val fallback = launchTextShare(context, item.title, shareUrl)
                if (fallback) {
                    recordShareIntelligenceSignal(context, item)
                    CardExportOutcome.Shared(uri = Uri.parse(shareUrl), savedToPublicGallery = false)
                } else {
                    CardExportOutcome.Failed("Unable to open Messages.")
                }
            }
        }

        val cardData = TitleShareCardMetadataMapper.fromSummary(item)
        val bitmap = try {
            LaterboxShareCardRenderer.renderCardBitmap(
                context = context,
                card = cardData,
                theme = theme
            )
        } catch (t: Throwable) {
            return CardExportOutcome.Failed(
                t.message?.takeIf { it.isNotBlank() } ?: "Unable to render share card."
            )
        }

        val savedImage = try {
            val filename = buildShareCardFilename(item.title, theme, nowMs)
            saveBitmapToShareUri(
                context = context,
                bitmap = bitmap,
                filename = filename
            )
        } catch (t: Throwable) {
            return CardExportOutcome.Failed(
                t.message?.takeIf { it.isNotBlank() } ?: "Unable to save share card image."
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }

        val pkg = target.resolvedPackage
        val directIntent = buildCardShareIntent(
            title = item.title,
            url = shareUrl,
            contentUri = savedImage.uri
        ).apply {
            if (!pkg.isNullOrBlank()) {
                setPackage(pkg)
            }
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        val directLaunched = runCatching {
            context.startActivity(directIntent)
            true
        }.getOrDefault(false)

        if (directLaunched) {
            recordShareIntelligenceSignal(context, item)
            return CardExportOutcome.Shared(
                uri = savedImage.uri,
                savedToPublicGallery = savedImage.savedToPublicGallery
            )
        }

        if (target.app == DirectShareApp.INSTAGRAM) {
            val storyIntent = Intent("com.instagram.share.ADD_TO_STORY").apply {
                setDataAndType(savedImage.uri, "image/png")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (!pkg.isNullOrBlank()) setPackage(pkg)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val storyLaunched = runCatching {
                context.startActivity(storyIntent)
                true
            }.getOrDefault(false)
            if (storyLaunched) {
                recordShareIntelligenceSignal(context, item)
                return CardExportOutcome.Shared(
                    uri = savedImage.uri,
                    savedToPublicGallery = savedImage.savedToPublicGallery
                )
            }
        }

        val fallbackIntent = buildCardShareIntent(
            title = item.title,
            url = shareUrl,
            contentUri = savedImage.uri
        )
        val fallbackLaunched = launchChooser(
            context = context,
            sendIntent = fallbackIntent,
            chooserTitle = "Share ${item.title}",
            showFailureToast = false
        )
        return if (fallbackLaunched) {
            recordShareIntelligenceSignal(context, item)
            CardExportOutcome.Shared(
                uri = savedImage.uri,
                savedToPublicGallery = savedImage.savedToPublicGallery
            )
        } else {
            CardExportOutcome.SavedButShareFailed(
                uri = savedImage.uri,
                savedToPublicGallery = savedImage.savedToPublicGallery,
                errorMessage = "Unable to open ${target.app.label}."
            )
        }
    }
}
