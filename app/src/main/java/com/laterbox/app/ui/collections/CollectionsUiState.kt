package com.laterbox.app.ui.collections

import com.laterbox.app.domain.model.Collection
import com.laterbox.app.domain.model.CollectionWithCount

enum class CollectionsViewMode {
    GRID,
    LIST
}

data class CollectionsUiState(
    val collections: List<CollectionWithCount> = emptyList(),
    val isLoading: Boolean = true,
    val searchQuery: String = "",
    val viewMode: CollectionsViewMode = CollectionsViewMode.GRID,
    val showCreateDialog: Boolean = false,
    val collectionToRename: Collection? = null,
    val collectionToDelete: Collection? = null
) {
    val isEmpty: Boolean
        get() = !isLoading && collections.isEmpty() && searchQuery.isBlank()

    val isSearchEmpty: Boolean
        get() = !isLoading && collections.isEmpty() && searchQuery.isNotBlank()
}
