package com.laterbox.app.ui.home

import androidx.compose.runtime.Immutable
import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.OfflineMediaMatch
import com.laterbox.app.movies.domain.model.WatchHistoryItem

@Immutable
data class HomeReminderItem(
    val stableKey: String,
    val title: String,
    val subtitle: String,
    val triggerAtMs: Long,
    val isOverdue: Boolean,
    val link: SavedLink? = null,
    val mediaProviderId: String? = null,
    val mediaTitleId: String? = null
)

enum class HomeQuickSaveStatus {
    IDLE,
    SAVING,
    SAVED,
    DUPLICATE,
    ERROR
}

@Immutable
data class HomeUiState(
    val isLoading: Boolean = true,
    val userName: String = "",
    val searchQuery: String = "",
    val unreadNotificationCount: Int = 0,
    val unreadInboxCount: Int = 0,
    val totalInboxCount: Int = 0,
    val continueWatching: List<WatchHistoryItem> = emptyList(),
    val upcomingReminders: List<HomeReminderItem> = emptyList(),
    val recentInbox: List<SavedLink> = emptyList(),
    val collections: List<Collection> = emptyList(),
    val collectionPreviews: List<CollectionWithCount> = emptyList(),
    val watchPicks: List<MovieTitleSummary> = emptyList(),
    val watchPicksHeading: String = "Watch Next",
    val mediaReadyLinkIds: Set<Long> = emptySet(),
    val showWatchSection: Boolean = true,
    val shouldShowWelcomeSheet: Boolean = false,
    val hasCompletedOnboarding: Boolean = true,
    val titleReactions: Map<String, com.laterbox.app.data.local.entity.TitleReaction> = emptyMap(),
    val offlineMatches: List<OfflineMediaMatch> = emptyList(),
    val quickSaveUrl: String = "",
    val quickSaveStatus: HomeQuickSaveStatus = HomeQuickSaveStatus.IDLE,
    val quickSaveMessage: String? = null
) {
    fun reactionFor(entry: WatchHistoryItem): com.laterbox.app.data.local.entity.TitleReaction? =
        titleReactions[entry.stableMediaKey] ?: titleReactions[entry.compositeId]
    val isFirstRunEmpty: Boolean
        get() = !isLoading &&
            continueWatching.isEmpty() &&
            upcomingReminders.isEmpty() &&
            recentInbox.isEmpty() &&
            watchPicks.isEmpty()

    val isSearchActive: Boolean
        get() = searchQuery.isNotBlank()
}
