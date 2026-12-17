package com.laterbox.app.movies.ui

import android.graphics.BitmapFactory
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Probes and caches real image dimensions for Hero Carousel backdrop URLs so portrait, square
 * (< 1.4 aspect ratio), unknown-failing, or broken URLs are never rendered or promoted as Hero
 * slides and never trigger portrait `posterUrl` fallbacks.
 */
class HeroImageAspectCache(
    private val dimensionProbe: suspend (String) -> HeroDimensionProbe = { url ->
        probeHttpImageDimensions(url)
    }
) {
    sealed interface Entry {
        data class VerifiedLandscape(val width: Int, val height: Int) : Entry
        data class RejectedAspect(val width: Int, val height: Int) : Entry
        data object Broken : Entry
    }

    sealed interface HeroDimensionProbe {
        data class Dimensions(val width: Int, val height: Int) : HeroDimensionProbe
        data object Failed : HeroDimensionProbe
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun statusFor(url: String?): Entry? {
        val clean = url?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return entries[clean]
    }

    fun seedFromSummaries(items: Iterable<MovieTitleSummary>) {
        var updated = false
        for (item in items) {
            val clean = item.backdropUrl?.trim()?.takeIf { isHttpUrl(it) } ?: continue
            val w = item.backdropWidth ?: continue
            val h = item.backdropHeight ?: continue
            if (w > 0 && h > 0) {
                val entry = classify(w, h)
                val prev = entries.put(clean, entry)
                if (prev != entry) updated = true
            }
        }
        if (updated) _revision.update { it + 1 }
    }

    fun recordDimensions(url: String?, width: Int, height: Int) {
        val clean = url?.trim()?.takeIf { isHttpUrl(it) } ?: return
        if (width <= 0 || height <= 0) return
        val next = classify(width, height)
        if (entries.put(clean, next) != next) {
            _revision.update { it + 1 }
        }
    }

    fun recordBroken(url: String?) {
        val clean = url?.trim()?.takeIf { isHttpUrl(it) } ?: return
        if (entries.put(clean, Entry.Broken) != Entry.Broken) {
            _revision.update { it + 1 }
        }
    }

    fun isVerifiedLandscape(item: MovieTitleSummary): Boolean {
        val clean = item.backdropUrl?.trim()?.takeIf { isHttpUrl(it) } ?: return false
        val w = item.backdropWidth
        val h = item.backdropHeight
        if (w != null && h != null) {
            return w > 0 && h > 0 && (w.toDouble() / h.toDouble()) >= MovieTitleSummary.MIN_HERO_LANDSCAPE_ASPECT
        }
        return entries[clean] is Entry.VerifiedLandscape
    }

    fun isRejectedOrBroken(item: MovieTitleSummary): Boolean {
        if (item.hasExplicitNonLandscapeBackdrop) return true
        val clean = item.backdropUrl?.trim()?.takeIf { isHttpUrl(it) } ?: return false
        return when (entries[clean]) {
            is Entry.RejectedAspect, Entry.Broken -> true
            else -> false
        }
    }

    fun isCandidateAcceptedForHero(
        item: MovieTitleSummary,
        requireVerifiedLandscape: Boolean = false
    ): Boolean {
        val clean = item.backdropUrl?.trim()?.takeIf { isHttpUrl(it) } ?: return false
        if (isRejectedOrBroken(item)) return false
        return if (requireVerifiedLandscape) isVerifiedLandscape(item) else true
    }

    suspend fun probeUrl(url: String): Entry? {
        val clean = url.trim().takeIf { isHttpUrl(it) } ?: return null
        entries[clean]?.let { return it }
        if (!inFlight.add(clean)) return entries[clean]
        return try {
            val resolved = when (val probe = runCatching { dimensionProbe(clean) }.getOrNull()) {
                is HeroDimensionProbe.Dimensions -> {
                    if (probe.width > 0 && probe.height > 0) classify(probe.width, probe.height)
                    else Entry.Broken
                }
                else -> Entry.Broken
            }
            if (entries.put(clean, resolved) != resolved) {
                _revision.update { it + 1 }
            }
            resolved
        } finally {
            inFlight.remove(clean)
        }
    }

    fun probeMissingInBackground(
        items: Iterable<MovieTitleSummary>,
        scope: CoroutineScope
    ) {
        val toProbe = items.mapNotNull { item ->
            val clean = item.backdropUrl?.trim()?.takeIf { isHttpUrl(it) } ?: return@mapNotNull null
            if (item.backdropWidth != null && item.backdropHeight != null) return@mapNotNull null
            if (entries.containsKey(clean) || inFlight.contains(clean)) return@mapNotNull null
            clean
        }.distinct().take(16)
        if (toProbe.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val semaphore = Semaphore(4)
            var changed = false
            coroutineScope {
                toProbe.map { url ->
                    async {
                        semaphore.acquire()
                        try {
                            if (probeUrlSilent(url)) {
                                changed = true
                            }
                        } finally {
                            semaphore.release()
                        }
                    }
                }.awaitAll()
            }
            if (changed) {
                _revision.update { it + 1 }
            }
        }
    }

    private suspend fun probeUrlSilent(url: String): Boolean {
        val clean = url.trim()
        if (!isHttpUrl(clean)) return false
        if (entries.containsKey(clean)) return false
        if (!inFlight.add(clean)) return false
        return try {
            val resolved = when (val probe = dimensionProbe(clean)) {
                is HeroDimensionProbe.Dimensions -> classify(probe.width, probe.height)
                HeroDimensionProbe.Failed -> Entry.Broken
            }
            entries.put(clean, resolved) != resolved
        } finally {
            inFlight.remove(clean)
        }
    }

    fun clearForTesting() {
        entries.clear()
        inFlight.clear()
        _revision.value = 0
    }

    companion object {
        val shared = HeroImageAspectCache()

        private val probeClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dns(com.laterbox.app.network.ResilientDns.INSTANCE)
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(6, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        private fun classify(width: Int, height: Int): Entry {
            if (width <= 0 || height <= 0) return Entry.Broken
            val aspect = width.toDouble() / height.toDouble()
            return if (aspect >= MovieTitleSummary.MIN_HERO_LANDSCAPE_ASPECT) {
                Entry.VerifiedLandscape(width, height)
            } else {
                Entry.RejectedAspect(width, height)
            }
        }

        private fun isHttpUrl(url: String): Boolean =
            url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

        suspend fun probeHttpImageDimensions(url: String): HeroDimensionProbe = withContext(Dispatchers.IO) {
            runCatching {
                // Request only the first 64 KB (image headers) so we never download multi-MB backdrops twice.
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Laterbox/1.0")
                    .header("Range", "bytes=0-65535")
                    .get()
                    .build()
                probeClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful && response.code != 206) return@withContext HeroDimensionProbe.Failed
                    val body = response.body ?: return@withContext HeroDimensionProbe.Failed
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    body.byteStream().use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        HeroDimensionProbe.Dimensions(opts.outWidth, opts.outHeight)
                    } else {
                        HeroDimensionProbe.Failed
                    }
                }
            }.getOrDefault(HeroDimensionProbe.Failed)
        }
    }
}
