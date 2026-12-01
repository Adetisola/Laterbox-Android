package com.laterbox.app.intelligence

import com.laterbox.app.intelligence.model.BrowsingContext
import com.laterbox.app.intelligence.model.SessionIntentContext
import com.laterbox.app.movies.domain.engine.EnrichedContentProfile
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import java.util.Locale
import java.util.UUID
import kotlin.math.exp

/**
 * Lightweight, deterministic, 100% local & offline-capable tracker for the user's
 * immediate in-session browsing intent.
 *
 * Captures recent searches, opened genres/themes, recent title selections, active
 * filters, and browsing surface context without needing an LLM or network call.
 */
class SessionIntentTracker(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val decayHalfLifeMs: Long = 30L * 60L * 1000L
) {
    private val lock = Any()
    private val sessionId: String = UUID.randomUUID().toString()

    private val searchGenreEvents = mutableListOf<WeightedGenreEvent>()
    private val openedGenreEvents = mutableListOf<WeightedGenreEvent>()
    private val openedThemeEvents = mutableListOf<WeightedGenreEvent>()
    private val selectedKindEvents = mutableListOf<Pair<MediaKind, Long>>()
    private val recentSearchTerms = ArrayDeque<String>(12)
    private val recentSelectedKeys = ArrayDeque<String>(24)
    private var browsingContext: BrowsingContext = BrowsingContext.HOME_DISCOVERY
    private var activeFilterGenre: String? = null
    private var activeFilterKind: MediaKind? = null
    private var updatedAtMs: Long = 0L

    private data class WeightedGenreEvent(
        val token: String,
        val weight: Double,
        val timestampMs: Long
    )

    fun resetSession() {
        synchronized(lock) {
            searchGenreEvents.clear()
            openedGenreEvents.clear()
            openedThemeEvents.clear()
            selectedKindEvents.clear()
            recentSearchTerms.clear()
            recentSelectedKeys.clear()
            browsingContext = BrowsingContext.HOME_DISCOVERY
            activeFilterGenre = null
            activeFilterKind = null
            updatedAtMs = nowMs()
        }
    }

    fun onSearchPerformed(query: String, inferredGenres: List<String> = emptyList()) {
        val now = nowMs()
        val cleanQuery = query.trim().lowercase(Locale.US)
        if (cleanQuery.isBlank() && inferredGenres.isEmpty()) return

        synchronized(lock) {
            browsingContext = BrowsingContext.SEARCH
            if (cleanQuery.isNotBlank()) {
                if (recentSearchTerms.size >= 10) recentSearchTerms.removeFirst()
                recentSearchTerms.addLast(cleanQuery)
            }
            val matchedGenres = (inferredGenres + inferGenresFromSearchText(cleanQuery))
                .map { it.trim().lowercase(Locale.US) }
                .filter { it.isNotBlank() }
                .distinct()
            for (g in matchedGenres) {
                searchGenreEvents.add(WeightedGenreEvent(g, 1.3, now))
            }
            trimEventsLocked()
            updatedAtMs = now
        }
    }

    fun onTitleOpened(
        item: MovieTitleSummary,
        profile: EnrichedContentProfile? = null,
        context: BrowsingContext = BrowsingContext.HOME_DISCOVERY
    ) {
        recordItemInteraction(item, profile, weight = 1.0, context = context)
    }

    fun onTitleSelected(
        item: MovieTitleSummary,
        profile: EnrichedContentProfile? = null,
        context: BrowsingContext = BrowsingContext.HOME_DISCOVERY
    ) {
        recordItemInteraction(item, profile, weight = 1.4, context = context)
    }

    fun onFilterChanged(
        genre: String?,
        kind: MediaKind?,
        context: BrowsingContext = BrowsingContext.CATALOGUE_FILTER
    ) {
        val now = nowMs()
        synchronized(lock) {
            browsingContext = context
            activeFilterGenre = genre?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() && it != "all" }
            activeFilterKind = kind
            activeFilterGenre?.let { g ->
                openedGenreEvents.add(WeightedGenreEvent(g, 1.2, now))
            }
            kind?.let { k ->
                selectedKindEvents.add(k to now)
            }
            trimEventsLocked()
            updatedAtMs = now
        }
    }

    fun onBrowsingContextChanged(context: BrowsingContext) {
        synchronized(lock) {
            browsingContext = context
            updatedAtMs = nowMs()
        }
    }

    fun currentIntentSnapshot(): SessionIntentContext {
        val now = nowMs()
        synchronized(lock) {
            val searchGenres = aggregateDecayed(searchGenreEvents, now)
            val openedGenres = aggregateDecayed(openedGenreEvents, now)
            val openedThemes = aggregateDecayed(openedThemeEvents, now)
            val kinds = mutableMapOf<MediaKind, Double>()
            for ((kind, ts) in selectedKindEvents) {
                val age = (now - ts).coerceAtLeast(0L).toDouble()
                val decay = exp(-0.693 * age / decayHalfLifeMs.toDouble())
                kinds[kind] = (kinds[kind] ?: 0.0) + decay
            }
            return SessionIntentContext(
                sessionId = sessionId,
                recentSearchGenres = searchGenres,
                recentSearchTerms = recentSearchTerms.toList(),
                recentlyOpenedGenres = openedGenres,
                recentlyOpenedThemes = openedThemes,
                recentSelectedKinds = kinds,
                recentSelectedKeys = recentSelectedKeys.toList(),
                browsingContext = browsingContext,
                activeFilterGenre = activeFilterGenre,
                activeFilterKind = activeFilterKind,
                updatedAtMs = updatedAtMs
            )
        }
    }

    /**
     * Scores how well a candidate aligns with current immediate session intent in `[0.0, 1.0]`.
     */
    fun scoreCandidateIntentMatch(
        item: MovieTitleSummary,
        profile: EnrichedContentProfile,
        intent: SessionIntentContext = currentIntentSnapshot()
    ): Double {
        if (!intent.hasIntentSignals) return 0.0

        val itemGenres = item.genres.map { it.trim().lowercase(Locale.US) }.filter { it.isNotBlank() }.toSet()
        var score = 0.0
        var weightSum = 0.0

        // Search genre intent (highest immediacy)
        if (intent.recentSearchGenres.isNotEmpty()) {
            val maxWeight = intent.recentSearchGenres.values.maxOrNull()?.coerceAtLeast(0.01) ?: 1.0
            val matched = itemGenres.sumOf { intent.recentSearchGenres[it] ?: 0.0 }
            score += ((matched / maxWeight).coerceIn(0.0, 1.0)) * 0.40
            weightSum += 0.40
        }

        // Opened genres intent
        if (intent.recentlyOpenedGenres.isNotEmpty() || intent.activeFilterGenre != null) {
            val filterMatch = if (intent.activeFilterGenre != null && intent.activeFilterGenre in itemGenres) 1.0 else 0.0
            val maxWeight = intent.recentlyOpenedGenres.values.maxOrNull()?.coerceAtLeast(0.01) ?: 1.0
            val matched = itemGenres.sumOf { intent.recentlyOpenedGenres[it] ?: 0.0 }
            val genreSignal = maxOf(filterMatch, (matched / maxWeight).coerceIn(0.0, 1.0))
            score += genreSignal * 0.30
            weightSum += 0.30
        }

        // Opened themes / storyline cues
        if (intent.recentlyOpenedThemes.isNotEmpty()) {
            val maxWeight = intent.recentlyOpenedThemes.values.maxOrNull()?.coerceAtLeast(0.01) ?: 1.0
            val matched = profile.base.themes.sumOf { intent.recentlyOpenedThemes[it] ?: 0.0 }
            score += ((matched / maxWeight).coerceIn(0.0, 1.0)) * 0.20
            weightSum += 0.20
        }

        // Search term title/summary lexical alignment
        if (intent.recentSearchTerms.isNotEmpty()) {
            val haystack = "${item.title} ${item.summary.orEmpty()}".lowercase(Locale.US)
            val termHit = intent.recentSearchTerms.any { term ->
                term.length >= 3 && haystack.contains(term)
            }
            if (termHit) score += 0.10
            weightSum += 0.10
        }

        // MediaKind alignment
        val preferredKind = intent.activeFilterKind ?: intent.recentSelectedKinds.maxByOrNull { it.value }?.key
        if (preferredKind != null) {
            if (item.kind == preferredKind) score += 0.10
            weightSum += 0.10
        }

        if (weightSum <= 0.0) return 0.0
        return (score / weightSum).coerceIn(0.0, 1.0)
    }

    private fun recordItemInteraction(
        item: MovieTitleSummary,
        profile: EnrichedContentProfile?,
        weight: Double,
        context: BrowsingContext
    ) {
        val now = nowMs()
        synchronized(lock) {
            browsingContext = context
            if (recentSelectedKeys.size >= 20) recentSelectedKeys.removeFirst()
            recentSelectedKeys.addLast(item.stableMediaKey)
            for (g in item.genres) {
                val norm = g.trim().lowercase(Locale.US)
                if (norm.isNotBlank()) {
                    openedGenreEvents.add(WeightedGenreEvent(norm, weight, now))
                }
            }
            profile?.base?.themes?.forEach { theme ->
                openedThemeEvents.add(WeightedGenreEvent(theme, weight, now))
            }
            selectedKindEvents.add(item.kind to now)
            trimEventsLocked()
            updatedAtMs = now
        }
    }

    private fun aggregateDecayed(events: List<WeightedGenreEvent>, now: Long): Map<String, Double> {
        if (events.isEmpty()) return emptyMap()
        val totals = mutableMapOf<String, Double>()
        for (ev in events) {
            val age = (now - ev.timestampMs).coerceAtLeast(0L).toDouble()
            val decay = exp(-0.693 * age / decayHalfLifeMs.toDouble())
            val contributed = ev.weight * decay
            if (contributed >= 0.03) {
                totals[ev.token] = (totals[ev.token] ?: 0.0) + contributed
            }
        }
        return totals
    }

    private fun trimEventsLocked() {
        while (searchGenreEvents.size > 40) searchGenreEvents.removeAt(0)
        while (openedGenreEvents.size > 60) openedGenreEvents.removeAt(0)
        while (openedThemeEvents.size > 60) openedThemeEvents.removeAt(0)
        while (selectedKindEvents.size > 40) selectedKindEvents.removeAt(0)
    }

    private fun inferGenresFromSearchText(query: String): List<String> {
        val hints = mutableListOf<String>()
        if (query.contains("comedy") || query.contains("funny") || query.contains("sitcom")) hints.add("comedy")
        if (query.contains("horror") || query.contains("scary") || query.contains("ghost")) hints.add("horror")
        if (query.contains("action") || query.contains("fight") || query.contains("martial")) hints.add("action")
        if (query.contains("romance") || query.contains("love") || query.contains("romcom")) hints.add("romance")
        if (query.contains("sci-fi") || query.contains("scifi") || query.contains("space")) hints.add("sci-fi")
        if (query.contains("crime") || query.contains("detective") || query.contains("heist")) hints.add("crime")
        if (query.contains("anime")) hints.add("anime")
        if (query.contains("thriller") || query.contains("mystery")) hints.add("thriller")
        if (query.contains("drama")) hints.add("drama")
        if (query.contains("documentary") || query.contains("doc")) hints.add("documentary")
        return hints
    }
}
