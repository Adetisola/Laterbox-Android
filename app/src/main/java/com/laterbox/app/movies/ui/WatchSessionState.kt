package com.laterbox.app.movies.ui

import androidx.compose.runtime.Immutable
import com.laterbox.app.intelligence.HomepageCompositionV3Dto
import com.laterbox.app.intelligence.model.HomepageCompositionPlan
import com.laterbox.app.movies.domain.model.BecauseYouWatchedGroup
import com.laterbox.app.movies.domain.model.BrowseSection
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesHomeFeed
import com.laterbox.app.movies.domain.model.PersonalizedTitleRecommendation
import com.laterbox.app.movies.domain.model.SurprisePickResult
import java.util.UUID

/**
 * Process-scoped session boundary for the Watch discovery feed.
 *
 * Generated once per Android OS process launch so:
 * - Tab switches, child-screen navigation, and app background/foreground transitions within
 *   the same live process share the same [currentProcessSessionId].
 * - Any cold start, force-stop relaunch, or OS process recreation yields a brand-new session ID,
 *   guaranteeing cached recommendation feeds from prior sessions are never displayed.
 */
object WatchProcessSession {
    val currentProcessSessionId: String = "watch_proc_${UUID.randomUUID()}"
}

/**
 * Immutable, atomically composed Watch feed snapshot owned by a specific process session and
 * account scope.
 */
@Immutable
data class WatchSessionSnapshot(
    val processSessionId: String,
    val accountScope: String,
    val composedAtMs: Long,
    val signature: Long,
    val feed: MoviesHomeFeed,
    val rankedHeroBanners: List<MovieTitleSummary>,
    val eiHeroPicks: List<PersonalizedTitleRecommendation>,
    val topRatedRail: List<MovieTitleSummary>,
    val recentlyAddedRail: List<MovieTitleSummary>,
    val personalizedSections: List<BrowseSection>,
    val becauseYouWatchedGroups: List<BecauseYouWatchedGroup>,
    val personalizedForYouRail: List<PersonalizedTitleRecommendation>,
    val isPersonalizationActive: Boolean,
    val newEpisodesRail: List<MovieTitleSummary>,
    val recommendedDiscoveriesRail: List<MovieTitleSummary>,
    val popularInInterestsRail: List<MovieTitleSummary>,
    val availableLanguages: List<String>,
    val surprisePick: SurprisePickResult?,
    val homepagePlan: HomepageCompositionPlan?,
    val activeV3Composition: HomepageCompositionV3Dto?,
    val hasCloudOverlay: Boolean
) {
    /**
     * Validates that this snapshot represents a genuinely complete Watch composition rather than
     * an empty or partially broken response.
     */
    fun isValidComplete(): Boolean {
        val hasPrimaryCatalog = feed.sections.any { it.items.isNotEmpty() } ||
            feed.featuredBanners.isNotEmpty()
        val hasComposedDiscovery = personalizedSections.any { it.items.isNotEmpty() } ||
            personalizedForYouRail.isNotEmpty() ||
            recentlyAddedRail.isNotEmpty() ||
            topRatedRail.isNotEmpty() ||
            rankedHeroBanners.isNotEmpty()
        return processSessionId.isNotBlank() && hasPrimaryCatalog && hasComposedDiscovery
    }

    /** Total number of populated discovery/catalogue sections in this snapshot (for diagnostics). */
    fun populatedSectionCount(): Int {
        var count = personalizedSections.count { it.items.isNotEmpty() }
        if (personalizedForYouRail.isNotEmpty()) count++
        if (becauseYouWatchedGroups.any { it.items.isNotEmpty() }) count++
        if (recentlyAddedRail.isNotEmpty()) count++
        if (topRatedRail.isNotEmpty()) count++
        if (newEpisodesRail.isNotEmpty()) count++
        if (recommendedDiscoveriesRail.isNotEmpty()) count++
        if (popularInInterestsRail.isNotEmpty()) count++
        if (surprisePick != null) count++
        return count
    }
}

/**
 * Explicit state machine governing the Watch feed within a single Android process session.
 */
@Immutable
sealed interface WatchFeedSessionState {
    val processSessionId: String

    /** New process session (or post-account-switch) waiting for its first complete fresh feed. */
    @Immutable
    data class InitialLoading(
        override val processSessionId: String
    ) : WatchFeedSessionState

    /** Authoritative complete feed established and pinned for the current active process session. */
    @Immutable
    data class Ready(
        val snapshot: WatchSessionSnapshot
    ) : WatchFeedSessionState {
        override val processSessionId: String get() = snapshot.processSessionId
    }

    /** Explicit pull-to-refresh in flight while preserving the established session snapshot. */
    @Immutable
    data class Refreshing(
        val snapshot: WatchSessionSnapshot
    ) : WatchFeedSessionState {
        override val processSessionId: String get() = snapshot.processSessionId
    }

    /**
     * Fresh-load failure in a new process session.
     * Old cached recommendation feeds are never shown; Watch renders only available local sections
     * (Continue Watching and My Watchlist) plus a clear Retry state.
     */
    @Immutable
    data class InitialLoadFailed(
        override val processSessionId: String,
        val message: String,
        val isRetrying: Boolean = false
    ) : WatchFeedSessionState

    /**
     * Explicit refresh failed while a valid current-session snapshot was already established.
     * Every previously rendered section in [snapshot] remains intact.
     */
    @Immutable
    data class ReadyWithRefreshError(
        val snapshot: WatchSessionSnapshot,
        val message: String
    ) : WatchFeedSessionState {
        override val processSessionId: String get() = snapshot.processSessionId
    }

    fun activeSnapshotOrNull(): WatchSessionSnapshot? = when (this) {
        is Ready -> snapshot
        is Refreshing -> snapshot
        is ReadyWithRefreshError -> snapshot
        is InitialLoading, is InitialLoadFailed -> null
    }
}

/** Vertical scroll anchor for the Watch feed, strictly scoped to the active process session. */
@Immutable
data class WatchScrollAnchor(
    val processSessionId: String = WatchProcessSession.currentProcessSessionId,
    val firstVisibleItemIndex: Int = 0,
    val firstVisibleItemScrollOffset: Int = 0
)
