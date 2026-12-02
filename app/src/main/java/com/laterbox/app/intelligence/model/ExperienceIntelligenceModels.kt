package com.laterbox.app.intelligence.model

import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary

/**
 * Canonical Experience Intelligence 3.0 behavioral signal types across Movies & TV,
 * search journeys, playback lifecycle, downloads, recommendations, and sessions.
 *
 * When Cloud Personalization consent is active, these behavioral events are queued for
 * `/ei/v3/ingest`; when consent is withdrawn, [IntelligenceSignalLogger] keeps them local
 * (`LOCAL_ONLY`) and stops cloud uploads.
 */
enum class ExperienceSignalType(
    val wireName: String,
    val isLocalOnly: Boolean = false
) {
    TITLE_OPENED("DETAIL_OPEN"),
    TITLE_SELECTED("TITLE_SELECTED"),
    HERO_CLICKED("HERO_CLICKED"),
    SURPRISE_ME_OPENED("SURPRISE_ME_OPENED"),
    PLAYBACK_PREPARED("PLAYBACK_PREPARED"),
    PLAYBACK_STARTED("PLAYBACK_START"),
    PLAYBACK_PAUSED("PLAYBACK_PAUSED"),
    PLAYBACK_RESUMED("PLAYBACK_RESUMED"),
    PLAYBACK_SEEKED("PLAYBACK_SEEKED"),
    PLAYBACK_COMPLETED("WATCH_COMPLETED"),
    STORY_COMPLETED("STORY_COMPLETED"),
    EPISODE_COMPLETED("EPISODE_COMPLETED"),
    SERIES_COMPLETED("SERIES_COMPLETED"),
    TITLE_ABANDONED("EARLY_PLAYBACK_EXIT"),
    PLAYBACK_ABANDONED("PLAYBACK_ABANDONED"),
    AUTOPLAY_ACCEPTED("AUTOPLAY_ACCEPTED"),
    AUTOPLAY_REJECTED("AUTOPLAY_REJECTED"),
    PLAYBACK_ERROR("PLAYBACK_ERROR"),
    SEGMENT_SKIPPED("SEGMENT_SKIPPED"),
    OFFLINE_PLAYBACK("OFFLINE_PLAYBACK"),
    TITLE_SAVED("WATCHLIST_ADD"),
    TITLE_REMOVED("WATCHLIST_REMOVE"),
    TITLE_DISMISSED("MOVIE_HIDE"),
    SEARCH_INITIATED("SEARCH_INITIATED"),
    SEARCH_PERFORMED("SEARCH_QUERY"),
    SEARCH_RESULT_OPENED("SEARCH_RESULT_OPENED"),
    SEARCH_REFINEMENT("SEARCH_REFINEMENT"),
    SEARCH_ABANDONED("SEARCH_ABANDONED"),
    RECOMMENDATION_SHOWN("RECOMMENDATION_SHOWN"),
    RECOMMENDATION_SELECTED("RECOMMENDATION_SELECTED"),
    RECOMMENDATION_IGNORED("RECOMMENDATION_IGNORED"),
    RECOMMENDATION_DISMISSED("RECOMMENDATION_DISMISSED"),
    DOWNLOAD_COMPLETED("DOWNLOAD_COMPLETED"),
    DOWNLOAD_FAILED("DOWNLOAD_FAILED"),
    DOWNLOAD_CANCELLED("DOWNLOAD_CANCELLED"),
    COLLECTION_CREATED("COLLECTION_CREATED"),
    TITLE_ADDED_TO_COLLECTION("COLLECTION_ADD"),
    EPISODE_RESUMED("EPISODE_RESUMED"),
    SESSION_STARTED("SESSION_STARTED"),
    SESSION_ENDED("SESSION_ENDED");

    companion object {
        fun fromWire(wire: String?): ExperienceSignalType? =
            entries.firstOrNull { it.wireName.equals(wire?.trim(), ignoreCase = true) || it.name.equals(wire?.trim(), ignoreCase = true) }
    }
}

/**
 * Separated user preference dimensions maintained locally so explicit choices,
 * long-term taste, recent behavioral shifts, negative exclusions, and current
 * session intent never silently overwrite each other.
 */
data class UserPreferenceLayer(
    val longTermFacetWeights: Map<String, Double> = emptyMap(),
    val recentBehavioralWeights: Map<String, Double> = emptyMap(),
    val explicitLikedMediaKeys: Set<String> = emptySet(),
    val explicitDislikedMediaKeys: Set<String> = emptySet(),
    val negativeExclusions: Set<String> = emptySet(),
    val negativeAttributeNudges: Map<String, Double> = emptyMap(),
    val sessionIntent: SessionIntentContext = SessionIntentContext()
)

enum class BrowsingContext {
    HOME_DISCOVERY,
    CATALOGUE_FILTER,
    SEARCH,
    WATCHLIST,
    COLLECTION,
    DETAIL_RELATED,
    CONTINUE_WATCHING
}

/**
 * Lightweight, local-only representation of immediate in-session browsing intent.
 * Computed deterministically without network or LLM requests.
 */
data class SessionIntentContext(
    val sessionId: String = "",
    val recentSearchGenres: Map<String, Double> = emptyMap(),
    val recentSearchTerms: List<String> = emptyList(),
    val recentlyOpenedGenres: Map<String, Double> = emptyMap(),
    val recentlyOpenedThemes: Map<String, Double> = emptyMap(),
    val recentSelectedKinds: Map<MediaKind, Double> = emptyMap(),
    val recentSelectedKeys: List<String> = emptyList(),
    val browsingContext: BrowsingContext = BrowsingContext.HOME_DISCOVERY,
    val activeFilterGenre: String? = null,
    val activeFilterKind: MediaKind? = null,
    val updatedAtMs: Long = 0L
) {
    val hasIntentSignals: Boolean
        get() = recentSearchGenres.isNotEmpty() ||
            recentlyOpenedGenres.isNotEmpty() ||
            recentlyOpenedThemes.isNotEmpty() ||
            recentSelectedKeys.isNotEmpty() ||
            activeFilterGenre != null ||
            activeFilterKind != null
}

enum class CandidateSource {
    LONG_TERM_INTERESTS,
    RECENT_BEHAVIOR,
    SESSION_INTENT,
    SIMILAR_TITLES,
    RELATED_THEMES_STORYLINES,
    NEW_RELEASES,
    NEW_EPISODES_FOLLOWED,
    POPULAR_IN_INTERESTS,
    DISCOVERY_EXPLORATION,
    SAVED_OR_UNFINISHED
}

data class RecommendationCandidate(
    val item: MovieTitleSummary,
    val sources: Set<CandidateSource>,
    val anchorTitle: String? = null,
    val anchorMediaKey: String? = null,
    val seedScoreHint: Double = 0.0
)

/**
 * Configurable, testable multi-factor ranking weights for:
 * S = w1*R + w2*I + w3*F + w4*D + w5*P - w6*X
 */
data class RankingWeights(
    val w1Relevance: Double = 0.34,
    val w2Intent: Double = 0.22,
    val w3Freshness: Double = 0.14,
    val w4Discovery: Double = 0.16,
    val w5Popularity: Double = 0.14,
    val w6NegativePenalty: Double = 0.45
)

data class RecommendationRankingConfig(
    val weights: RankingWeights = RankingWeights(),
    val maxCandidatePoolSize: Int = 180,
    val maxResultCount: Int = 60,
    val mmrLambda: Double = 0.72,
    val cacheTtlMs: Long = 10L * 60L * 1000L,
    val coldStartExplorationBoost: Double = 0.25
)

data class RankedScoreBreakdown(
    val relevance: Double,
    val intent: Double,
    val freshness: Double,
    val discovery: Double,
    val popularity: Double,
    val negativePenalty: Double,
    val finalScore: Double
)

enum class HomepageSectionType(val wireId: String) {
    HERO_SPOTLIGHT("hero_carousel"),
    CONTINUE_WATCHING("continue_watching"),
    NEW_EPISODES("new_episodes"),
    PICKED_FOR_YOU("picked_for_you"),
    BECAUSE_YOU_ENJOYED("because_you_enjoyed"),
    RECOMMENDED_DISCOVERIES("recommended_discoveries"),
    POPULAR_IN_YOUR_INTERESTS("popular_in_your_interests"),
    SURPRISE_ME("surprise_me"),
    WATCHLIST("watchlist"),
    RECENTLY_ADDED("recently_added"),
    TOP_RATED("top_rated"),
    DISCOVERY_SECTIONS("discovery_sections")
}

data class ComposedHomepageSection(
    val type: HomepageSectionType,
    val priorityScore: Double,
    val reason: String,
    val isVisible: Boolean = true
)

data class HomepageCompositionPlan(
    val sessionId: String,
    val isColdStart: Boolean,
    val sections: List<ComposedHomepageSection>,
    val composedAtMs: Long
)

/**
 * Explicit playback viewing progress classification states (Part 10).
 */
enum class PlaybackProgressState {
    NOT_STARTED,
    IN_PROGRESS,
    NEAR_COMPLETION,
    STORY_COMPLETED,
    PLAYBACK_COMPLETED,
    EXPLICITLY_WATCHED,
    DISMISSED;

    val isContinueWatchingEligible: Boolean
        get() = this == IN_PROGRESS || this == NEAR_COMPLETION

    val isStoryOrPlaybackCompleted: Boolean
        get() = this == STORY_COMPLETED || this == PLAYBACK_COMPLETED || this == EXPLICITLY_WATCHED

    companion object {
        fun fromWire(value: String?): PlaybackProgressState =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: NOT_STARTED
    }
}

/**
 * Media-kind configurable thresholds enforcing the 5% rule + minimum meaningful
 * playback duration safeguard and 95% near-completion guard.
 */
data class PlaybackThresholdConfig(
    val minProgressRatio: Float = 0.05f,
    val nearCompletionRatio: Float = 0.95f,
    val minMeaningfulDurationMsByKind: Map<MediaKind, Long> = mapOf(
        MediaKind.MOVIE to 120_000L,      // 2 minutes
        MediaKind.TV_SERIES to 60_000L,   // 1 minute
        MediaKind.SHORT_DRAMA to 15_000L  // 15 seconds
    )
) {
    fun minMeaningfulDurationMs(kind: MediaKind): Long =
        minMeaningfulDurationMsByKind[kind] ?: 60_000L
}

enum class SegmentType(val wireName: String) {
    INTRO("intro"),
    RECAP("recap"),
    OUTRO("outro"),
    POST_CREDITS("post_credits"),
    PREVIEW("preview");

    companion object {
        fun fromWire(raw: String?): SegmentType? = when (raw?.trim()?.lowercase()) {
            "intro" -> INTRO
            "recap" -> RECAP
            "outro" -> OUTRO
            "post_credits", "post-credits", "postcredits" -> POST_CREDITS
            "preview" -> PREVIEW
            else -> null
        }
    }
}

enum class SegmentMatchClassification(val wireName: String) {
    EXACT("exact"),
    SHIFTED("shifted"),
    AGNOSTIC("agnostic"),
    OUT_OF_RANGE("out_of_range"),
    VERIFIED("verified");

    companion object {
        fun fromWire(raw: String?): SegmentMatchClassification = when (raw?.trim()?.lowercase()) {
            "exact" -> EXACT
            "shifted" -> SHIFTED
            "agnostic" -> AGNOSTIC
            "out_of_range", "out-of-range" -> OUT_OF_RANGE
            "verified" -> VERIFIED
            else -> AGNOSTIC
        }
    }
}

data class SegmentMarker(
    val canonicalContentId: String? = null,
    val imdbId: String? = null,
    val mediaType: String = "tv",
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val segmentType: SegmentType,
    val startMs: Long,
    val endMs: Long,
    val source: String,
    val confidence: Double,
    val matchType: SegmentMatchClassification,
    val adjusted: Boolean = false,
    val streamDurationMs: Long? = null,
    val updatedAt: String? = null,
    val safeForAutoSeek: Boolean = false
) {
    val isValidWindow: Boolean
        get() = startMs >= 0L && endMs > startMs

    fun contains(positionMs: Long): Boolean =
        isValidWindow && positionMs in startMs until endMs
}

data class ProviderAttribution(
    val provider: String,
    val providerName: String,
    val attributionText: String,
    val licenseId: String = "",
    val licenseUrl: String? = null,
    val sourceUrl: String? = null
)

data class TitleSegmentMarkers(
    val subjectId: String,
    val imdbId: String? = null,
    val mappingVerified: Boolean = false,
    val markers: List<SegmentMarker> = emptyList(),
    val confirmedAbsent: Set<SegmentType> = emptySet(),
    val attribution: List<String> = emptyList(),
    val providerAttributions: List<ProviderAttribution> = emptyList()
) {
    /** Returns a valid detected segment for UI / manual skip or post-credits protection (preferring safe-for-auto-seek markers first). */
    fun markerFor(type: SegmentType): SegmentMarker? =
        markers.firstOrNull { it.segmentType == type && it.isValidWindow && it.safeForAutoSeek }
            ?: markers.firstOrNull { it.segmentType == type && it.isValidWindow }

    /** Strict selector for automatic playback seeking: never includes POST_CREDITS, PREVIEW, or unverified/shifted markers. */
    fun autoSeekMarkerFor(type: SegmentType): SegmentMarker? {
        if (type == SegmentType.POST_CREDITS || type == SegmentType.PREVIEW) return null
        return markers.firstOrNull {
            it.segmentType == type &&
                it.isValidWindow &&
                it.safeForAutoSeek &&
                !it.adjusted
        }
    }

    val introMarker: SegmentMarker? get() = markerFor(SegmentType.INTRO)
    val recapMarker: SegmentMarker? get() = markerFor(SegmentType.RECAP)
    val outroMarker: SegmentMarker? get() = markerFor(SegmentType.OUTRO)
    val postCreditsMarker: SegmentMarker? get() = markerFor(SegmentType.POST_CREDITS)
    val previewMarker: SegmentMarker? get() = markerFor(SegmentType.PREVIEW)
}

data class LocalExperienceEvaluationKpis(
    val recommendationsShown: Int = 0,
    val recommendationsSelected: Int = 0,
    val recommendationSelectionRate: Double = 0.0,
    val recommendationPlaybackStarts: Int = 0,
    val continueWatchingResumes: Int = 0,
    val searchesPerformed: Int = 0,
    val searchSelections: Int = 0,
    val searchSuccessRate: Double = 0.0,
    val discoveryEngagements: Int = 0,
    val completions: Int = 0,
    val abandonments: Int = 0,
    val explicitLikes: Int = 0,
    val explicitDislikes: Int = 0,
    val playbackFailures: Int = 0,
    val playbackAttempts: Int = 0,
    val playbackFailureRate: Double = 0.0
)

data class ExperimentDefinition(
    val experimentKey: String,
    val variants: List<String>,
    val trafficWeights: List<Int> = emptyList()
)
