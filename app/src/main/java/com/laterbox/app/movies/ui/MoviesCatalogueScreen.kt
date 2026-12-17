package com.laterbox.app.movies.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.laterbox.app.movies.domain.model.CatalogueSort
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.movies.domain.model.MovieTitleSummary
import com.laterbox.app.movies.domain.model.MoviesDiscoveryShortcut
import com.laterbox.app.movies.domain.model.OfflineMediaLookup
import com.laterbox.app.movies.domain.model.RuntimeBucket
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.theme.LaterboxTheme
import kotlinx.coroutines.delay
import java.time.LocalDate

private fun buildCatalogueYearOptions(currentYear: Int = LocalDate.now().year): List<String> =
    listOf("All", currentYear.toString(), (currentYear - 1).toString(), "2020s", "2010s", "2000s", "Classic")

private fun computeActiveFilterCount(uiState: MoviesCatalogueUiState): Int {
    val shortcut = uiState.activeShortcut
    var count = 0
    if (shortcut != null) {
        count += 1
        if (uiState.selectedKind != null && uiState.selectedKind != shortcut.kind) count += 1
        if (uiState.selectedGenre != "All" && !uiState.selectedGenre.equals(shortcut.genre, ignoreCase = true)) count += 1
        if (uiState.selectedCountry != "All" && !uiState.selectedCountry.equals(shortcut.country, ignoreCase = true)) count += 1
    } else {
        if (uiState.selectedKind != null) count += 1
        if (uiState.selectedGenre != "All") count += 1
        if (uiState.selectedCountry != "All") count += 1
    }
    if (uiState.selectedLanguage != "All") count += 1
    if (uiState.selectedYear != "All") count += 1
    if (uiState.selectedRuntimeBucket != RuntimeBucket.ALL) count += 1
    if (uiState.sort != CatalogueSort.POPULAR) count += 1
    return count
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MoviesCatalogueScreen(
    uiState: MoviesCatalogueUiState,
    onBackClick: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearchFocusChange: (Boolean) -> Unit,
    onSubmitSearch: (String?) -> Unit,
    onClearSearch: () -> Unit,
    onSelectKind: (MediaKind?) -> Unit,
    onSelectGenre: (String) -> Unit,
    onSelectSort: (CatalogueSort) -> Unit,
    onLoadNextPage: () -> Unit,
    onRetry: () -> Unit,
    onRetryNextPage: () -> Unit = onLoadNextPage,
    onClearSearchHistory: () -> Unit,
    onOpenDetail: (providerId: String, titleId: String) -> Unit,
    onSelectCountry: (String) -> Unit = {},
    onSelectShortcut: (MoviesDiscoveryShortcut) -> Unit = {},
    onResetFilters: () -> Unit = {},
    onSelectLanguage: (String) -> Unit = {},
    onSelectYear: (String) -> Unit = {},
    onSelectRuntimeBucket: (RuntimeBucket) -> Unit = {},
    onToggleWatchlist: (MovieTitleSummary) -> Unit = {},
    onMarkWatched: (MovieTitleSummary) -> Unit = {},
    onMarkUnwatched: (MovieTitleSummary) -> Unit = {},
    onHideTitle: (MovieTitleSummary) -> Unit = {},
    onAddToCollection: (MovieTitleSummary, Long) -> Unit = { _, _ -> },
    onCreateAndAddToCollection: (MovieTitleSummary, String) -> Unit = { _, _ -> },
    observeMemberCollectionIds: ((MovieTitleSummary) -> kotlinx.coroutines.flow.Flow<Set<Long>>)? = null,
    onToggleCollectionMembership: ((MovieTitleSummary, Long, Boolean) -> Unit)? = null,
    onSetTitleReaction: (MovieTitleSummary, com.laterbox.app.data.local.entity.TitleReaction?) -> Unit = { _, _ -> },
    onClearActionFeedback: () -> Unit = {},
    autoFocusSearch: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val adaptiveColumns = remember(screenWidthDp) {
        ((screenWidthDp - 32 + 12) / (112 + 12)).coerceAtLeast(2)
    }
    val yearOptions = remember { buildCatalogueYearOptions() }
    var showFiltersSheet by remember { mutableStateOf(false) }
    var collectionPickerTarget by remember { mutableStateOf<MovieTitleSummary?>(null) }
    var shareSheetTarget by remember { mutableStateOf<MovieTitleSummary?>(null) }

    val activeFilterCount = remember(
        uiState.selectedKind,
        uiState.selectedGenre,
        uiState.selectedCountry,
        uiState.selectedLanguage,
        uiState.selectedYear,
        uiState.selectedRuntimeBucket,
        uiState.activeShortcut,
        uiState.sort
    ) { computeActiveFilterCount(uiState) }
    val hasActiveFilters = activeFilterCount > 0

    shareSheetTarget?.let { target ->
        com.laterbox.app.media.share.LaterboxTitleShareBottomSheet(
            item = target,
            onDismiss = { shareSheetTarget = null }
        )
    }

    collectionPickerTarget?.let { target ->
        val memberIds by (observeMemberCollectionIds?.invoke(target) ?: remember { kotlinx.coroutines.flow.emptyFlow() })
            .collectAsState(initial = emptySet())
        MovieCollectionPickerBottomSheet(
            title = target.title,
            collections = uiState.collections,
            memberCollectionIds = memberIds,
            onSelectCollection = { colId ->
                val toggle = onToggleCollectionMembership
                if (toggle != null) {
                    toggle(target, colId, colId in memberIds)
                } else {
                    onAddToCollection(target, colId)
                    collectionPickerTarget = null
                }
            },
            onCreateAndAddCollection = { name ->
                onCreateAndAddToCollection(target, name)
            },
            onDismiss = { collectionPickerTarget = null }
        )
    }

    if (showFiltersSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFiltersSheet = false },
            sheetState = sheetState,
            containerColor = colors.surfaceElevated,
            contentColor = colors.textPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .testTag("catalogue_expanded_filters_panel")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (activeFilterCount > 0) "Filters ($activeFilterCount)" else "Filters",
                        style = typography.sheetTitle,
                        color = colors.textPrimary
                    )
                    if (hasActiveFilters) {
                        TextButton(
                            onClick = onResetFilters,
                            modifier = Modifier.testTag("catalogue_reset_filters")
                        ) {
                            Text(
                                text = "Reset all",
                                style = typography.uiLabel.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                color = colors.accentPrimary
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = colors.borderSubtle)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    CatalogueFilterSection(
                        title = "Type",
                        items = listOf(
                            null to "All",
                            MediaKind.MOVIE to "Movies",
                            MediaKind.TV_SERIES to "TV Series",
                            MediaKind.SHORT_DRAMA to "Short Dramas"
                        ),
                        itemLabel = { (_, label) -> label },
                        isSelected = { (kind, _) -> uiState.selectedKind == kind },
                        isDefaultOption = { (kind, _) -> kind == null },
                        itemTestTag = { (kind, _) -> "filter_kind_${kind?.wireValue ?: "all"}" },
                        onSelect = { (kind, _) -> onSelectKind(kind) }
                    )

                    CatalogueFilterSection(
                        title = "Sort by",
                        items = CatalogueSort.entries,
                        itemLabel = { it.label },
                        isSelected = { uiState.sort == it },
                        isDefaultOption = { it == CatalogueSort.POPULAR },
                        itemTestTag = { "sort_${it.wireValue}" },
                        onSelect = onSelectSort
                    )

                    CatalogueFilterSection(
                        title = "Genre",
                        items = uiState.availableGenres.distinct().filterNot { it.equals("Fantasy", ignoreCase = true) },
                        itemLabel = { it },
                        isSelected = { uiState.selectedGenre.equals(it, ignoreCase = true) },
                        isDefaultOption = { it.equals("All", ignoreCase = true) },
                        itemTestTag = { "genre_chip_$it" },
                        onSelect = onSelectGenre
                    )

                    CatalogueFilterSection(
                        title = "Region",
                        items = uiState.availableCountries,
                        itemLabel = { if (it == "All") "All Regions" else it },
                        isSelected = { uiState.selectedCountry.equals(it, ignoreCase = true) },
                        isDefaultOption = { it.equals("All", ignoreCase = true) },
                        itemTestTag = { "catalogue_country_${it.lowercase().replace(' ', '_')}" },
                        onSelect = onSelectCountry
                    )

                    CatalogueFilterSection(
                        title = "Release Year",
                        items = yearOptions,
                        itemLabel = { it },
                        isSelected = { uiState.selectedYear == it },
                        isDefaultOption = { it == "All" },
                        itemTestTag = { "catalogue_year_${it.lowercase()}" },
                        onSelect = onSelectYear
                    )

                    CatalogueFilterSection(
                        title = "Length",
                        items = RuntimeBucket.entries,
                        itemLabel = { it.label },
                        isSelected = { uiState.selectedRuntimeBucket == it },
                        isDefaultOption = { it == RuntimeBucket.ALL },
                        itemTestTag = { "catalogue_runtime_${it.name.lowercase()}" },
                        onSelect = onSelectRuntimeBucket
                    )

                    if (uiState.availableLanguages.size > 1) {
                        CatalogueFilterSection(
                            title = "Language",
                            items = uiState.availableLanguages,
                            itemLabel = { it },
                            isSelected = { uiState.selectedLanguage == it },
                            isDefaultOption = { it == "All" },
                            itemTestTag = { "catalogue_lang_${it.lowercase().replace(' ', '_')}" },
                            onSelect = onSelectLanguage
                        )
                    }

                    if (uiState.query.isBlank()) {
                        CatalogueFilterSection(
                            title = "Quick Presets",
                            items = MoviesDiscoveryShortcut.entries,
                            itemLabel = { it.label },
                            isSelected = { uiState.activeShortcut == it },
                            isDefaultOption = { false },
                            itemTestTag = { "catalogue_shortcut_${it.id}" },
                            onSelect = onSelectShortcut,
                            rowModifier = Modifier.testTag("catalogue_shortcuts_row")
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = colors.borderSubtle)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hasActiveFilters) {
                        com.laterbox.app.ui.components.LaterboxSecondaryButton(
                            text = "Reset",
                            onClick = onResetFilters,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    com.laterbox.app.ui.components.LaterboxPrimaryButton(
                        text = "Show results",
                        onClick = { showFiltersSheet = false },
                        modifier = Modifier
                            .weight(if (hasActiveFilters) 1.6f else 1f)
                            .testTag("catalogue_filters_apply")
                    )
                }
            }
        }
    }

    val dismissSearch: () -> Unit = {
        keyboardController?.hide()
        runCatching { focusManager.clearFocus(force = true) }
        onSearchFocusChange(false)
    }

    val dropdownHasContent = uiState.query.trim().length >= 2 ||
        uiState.isLoadingSuggestions ||
        uiState.suggestionsError != null ||
        uiState.suggestions.isNotEmpty() ||
        uiState.librarySuggestions.isNotEmpty() ||
        uiState.recentSearches.isNotEmpty()
    val isDropdownOpen = uiState.showSuggestionsDropdown && dropdownHasContent

    BackHandler(enabled = isDropdownOpen) {
        dismissSearch()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .navigationBarsPadding()
            .imePadding()
            .testTag("movies_catalogue_screen")
    ) {
        // Search + Back Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            com.laterbox.app.ui.components.LaterboxIconButton(
                iconRes = LaterboxIcons.ArrowLeft,
                contentDescription = "Back",
                onClick = {
                    if (isDropdownOpen) {
                        dismissSearch()
                    } else {
                        onBackClick()
                    }
                },
                modifier = Modifier.testTag("catalogue_back_button")
            )

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
                color = colors.surfacePrimary,
                border = BorderStroke(1.dp, colors.borderSubtle)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Search),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = colors.textTertiary
                    )
                    val searchFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(autoFocusSearch) {
                        if (autoFocusSearch) {
                            delay(60L)
                            runCatching { searchFocusRequester.requestFocus() }
                            onSearchFocusChange(true)
                        }
                    }
                    val searchInteractionSource = remember { MutableInteractionSource() }
                    LaunchedEffect(searchInteractionSource) {
                        searchInteractionSource.interactions.collect { interaction ->
                            if (interaction is PressInteraction.Release) {
                                onSearchFocusChange(true)
                            }
                        }
                    }
                    val searchController = com.laterbox.app.ui.components.rememberSyncedTextFieldController(uiState.query)
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchController.text.isEmpty()) {
                            Text(
                                text = "Search movies & TV series...",
                                style = typography.bodySecondary,
                                color = colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchController.text,
                            onValueChange = { next ->
                                searchController.onLocalTextChange(next, onQueryChange)
                            },
                            interactionSource = searchInteractionSource,
                            singleLine = true,
                            textStyle = typography.bodySecondary.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.accentPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboardController?.hide()
                                    runCatching { focusManager.clearFocus(force = true) }
                                    onSubmitSearch(null)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocusRequester)
                                .onFocusChanged { onSearchFocusChange(it.isFocused) }
                                .testTag("catalogue_search_input")
                        )
                    }
                    if (searchController.text.isNotEmpty() || uiState.query.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                searchController.clearLocal(onClearSearch)
                                keyboardController?.hide()
                                runCatching { focusManager.clearFocus(force = true) }
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("catalogue_search_clear")
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Close),
                                contentDescription = "Clear search",
                                modifier = Modifier.size(16.dp),
                                tint = colors.textSecondary
                            )
                        }
                    }
                }
            }

            com.laterbox.app.ui.components.LaterboxIconButton(
                iconRes = LaterboxIcons.Filter,
                contentDescription = if (activeFilterCount > 0) "Filters ($activeFilterCount active)" else "Filters",
                selected = showFiltersSheet || hasActiveFilters,
                onClick = {
                    if (isDropdownOpen) dismissSearch()
                    showFiltersSheet = !showFiltersSheet
                },
                badge = if (activeFilterCount > 0) {
                    {
                        Box(
                            modifier = Modifier
                                .padding(3.dp)
                                .size(17.dp)
                                .clip(CircleShape)
                                .background(colors.accentPrimary)
                                .testTag("catalogue_filters_badge"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (activeFilterCount > 9) "9+" else activeFilterCount.toString(),
                                style = typography.caption.copy(
                                    fontSize = 9.sp,
                                    lineHeight = 10.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = colors.onAccentPrimary,
                                maxLines = 1
                            )
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier.testTag("catalogue_filters_toggle")
            )
        }

        // Compact 1-row quick & active-filter strip (always shows active context without crowding 360dp)
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .testTag("catalogue_quick_filter_strip"),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "quick_type_all") {
                QuickFilterStripPill(
                    label = "All",
                    selected = uiState.selectedKind == null,
                    isDefaultSelected = true,
                    onClick = { onSelectKind(null) }
                )
            }
            item(key = "quick_type_movie") {
                val isSelected = uiState.selectedKind == MediaKind.MOVIE
                QuickFilterStripPill(
                    label = "Movies",
                    selected = isSelected,
                    onClick = { onSelectKind(if (isSelected) null else MediaKind.MOVIE) }
                )
            }
            item(key = "quick_type_tv") {
                val isSelected = uiState.selectedKind == MediaKind.TV_SERIES
                QuickFilterStripPill(
                    label = "TV Series",
                    selected = isSelected,
                    onClick = { onSelectKind(if (isSelected) null else MediaKind.TV_SERIES) }
                )
            }
            item(key = "quick_type_short") {
                val isSelected = uiState.selectedKind == MediaKind.SHORT_DRAMA
                QuickFilterStripPill(
                    label = "Short Dramas",
                    selected = isSelected,
                    onClick = { onSelectKind(if (isSelected) null else MediaKind.SHORT_DRAMA) }
                )
            }
            if (uiState.sort != CatalogueSort.POPULAR) {
                item(key = "active_sort") {
                    ActiveDismissibleChip(
                        label = uiState.sort.label,
                        onDismiss = { onSelectSort(CatalogueSort.POPULAR) }
                    )
                }
            }
            uiState.activeShortcut
                ?.takeUnless { it.sort == uiState.sort && uiState.sort != CatalogueSort.POPULAR }
                ?.let { shortcut ->
                    item(key = "active_shortcut") {
                        ActiveDismissibleChip(
                            label = shortcut.label,
                            onDismiss = { onSelectShortcut(shortcut) }
                        )
                    }
                }
            if (uiState.selectedGenre != "All" &&
                !uiState.selectedGenre.equals(uiState.activeShortcut?.genre, ignoreCase = true)
            ) {
                item(key = "active_genre") {
                    ActiveDismissibleChip(
                        label = uiState.selectedGenre,
                        onDismiss = { onSelectGenre("All") }
                    )
                }
            }
            if (uiState.selectedCountry != "All" &&
                !uiState.selectedCountry.equals(uiState.activeShortcut?.country, ignoreCase = true)
            ) {
                item(key = "active_country") {
                    ActiveDismissibleChip(
                        label = uiState.selectedCountry,
                        onDismiss = { onSelectCountry("All") }
                    )
                }
            }
            if (uiState.selectedYear != "All") {
                item(key = "active_year") {
                    ActiveDismissibleChip(
                        label = uiState.selectedYear,
                        onDismiss = { onSelectYear("All") }
                    )
                }
            }
            if (uiState.selectedRuntimeBucket != RuntimeBucket.ALL) {
                item(key = "active_runtime") {
                    ActiveDismissibleChip(
                        label = uiState.selectedRuntimeBucket.label,
                        onDismiss = { onSelectRuntimeBucket(RuntimeBucket.ALL) }
                    )
                }
            }
            if (uiState.selectedLanguage != "All") {
                item(key = "active_language") {
                    ActiveDismissibleChip(
                        label = uiState.selectedLanguage,
                        onDismiss = { onSelectLanguage("All") }
                    )
                }
            }
            if (activeFilterCount >= 2) {
                item(key = "strip_reset") {
                    TextButton(
                        onClick = onResetFilters,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 36.dp)
                    ) {
                        Text(
                            text = "Reset",
                            style = typography.caption.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (!uiState.activeProviderNotice.isNullOrBlank() && uiState.errorMessage == null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.accentContainer,
                        border = BorderStroke(0.75.dp, colors.accentPrimary.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("catalogue_notice_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = uiState.activeProviderNotice,
                                style = typography.metaText,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onRetry) {
                                Text("Retry", color = colors.accentPrimary)
                            }
                        }
                    }
                }

                val hasNoResults = uiState.items.isEmpty() && uiState.supplementaryItems.isEmpty()
                val effectiveErrorMessage = uiState.errorMessage ?: uiState.movieBoxAvailability.message?.takeIf {
                    uiState.movieBoxAvailability.status == com.laterbox.app.movies.domain.model.MovieBoxAvailabilityStatus.UNAVAILABLE
                }
                when {
                    uiState.isLoading && hasNoResults -> {
                        com.laterbox.app.ui.components.MediaCatalogueSkeletonGrid(
                            columns = adaptiveColumns,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("catalogue_loading_skeleton")
                        )
                    }
                    effectiveErrorMessage != null && hasNoResults -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = colors.surfacePrimary,
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Movies),
                                        contentDescription = null,
                                        modifier = Modifier.size(34.dp),
                                        tint = colors.accentPrimary
                                    )
                                    Text(
                                        text = "Couldn't load catalogue",
                                        style = typography.titleLarge,
                                        color = colors.textPrimary,
                                        textAlign = TextAlign.Center
                                    )
                                    Text(
                                        text = effectiveErrorMessage,
                                        style = typography.bodySecondary,
                                        color = colors.textSecondary,
                                        textAlign = TextAlign.Center
                                    )
                                    com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                        text = if (uiState.isLoading || uiState.isRetrying) "Retrying…" else "Retry",
                                        enabled = !uiState.isLoading && !uiState.isRetrying,
                                        onClick = onRetry,
                                        modifier = Modifier.testTag("catalogue_retry_button")
                                    )
                                }
                            }
                        }
                    }
                    hasNoResults -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp)
                                .testTag("catalogue_empty_state"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    painter = painterResource(LaterboxIcons.Movies),
                                    contentDescription = null,
                                    modifier = Modifier.size(36.dp),
                                    tint = colors.textTertiary
                                )
                                Text(
                                    text = "No matching titles",
                                    style = typography.titleLarge,
                                    color = colors.textPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "Try a different keyword or reset your filters.",
                                    style = typography.bodySecondary,
                                    color = colors.textSecondary,
                                    textAlign = TextAlign.Center
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(top = 4.dp)
                                ) {
                                    if (uiState.query.isNotBlank()) {
                                        com.laterbox.app.ui.components.LaterboxSecondaryButton(
                                            text = "Clear search",
                                            onClick = onClearSearch,
                                            modifier = Modifier.testTag("catalogue_empty_clear_search")
                                        )
                                    }
                                    if (hasActiveFilters) {
                                        com.laterbox.app.ui.components.LaterboxPrimaryButton(
                                            text = "Reset filters",
                                            onClick = onResetFilters,
                                            modifier = Modifier.testTag("catalogue_empty_reset_filters")
                                        )
                                    }
                                }
                                Text(
                                    text = "Or explore popular categories",
                                    style = typography.caption,
                                    color = colors.textTertiary,
                                    modifier = Modifier.padding(top = 8.dp)
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("catalogue_empty_suggestions")
                                ) {
                                    QuickFilterStripPill(
                                        label = "Movies",
                                        selected = false,
                                        onClick = {
                                            if (uiState.query.isNotBlank()) onClearSearch()
                                            onResetFilters()
                                            onSelectKind(MediaKind.MOVIE)
                                        },
                                        modifier = Modifier.testTag("catalogue_empty_suggest_movies")
                                    )
                                    QuickFilterStripPill(
                                        label = "TV Series",
                                        selected = false,
                                        onClick = {
                                            if (uiState.query.isNotBlank()) onClearSearch()
                                            onResetFilters()
                                            onSelectKind(MediaKind.TV_SERIES)
                                        },
                                        modifier = Modifier.testTag("catalogue_empty_suggest_series")
                                    )
                                    QuickFilterStripPill(
                                        label = "Anime",
                                        selected = false,
                                        onClick = {
                                            if (uiState.query.isNotBlank()) onClearSearch()
                                            onResetFilters()
                                            onSelectGenre("Animation")
                                        },
                                        modifier = Modifier.testTag("catalogue_empty_suggest_anime")
                                    )
                                    QuickFilterStripPill(
                                        label = "Top Rated",
                                        selected = false,
                                        onClick = {
                                            if (uiState.query.isNotBlank()) onClearSearch()
                                            onResetFilters()
                                            onSelectSort(CatalogueSort.TOP_RATED)
                                        },
                                        modifier = Modifier.testTag("catalogue_empty_suggest_top_rated")
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        val offlineLookup = remember(uiState.offlineMatches) {
                            OfflineMediaLookup.from(uiState.offlineMatches)
                        }
                        val hasSupplementary = uiState.supplementaryItems.isNotEmpty()
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 112.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("catalogue_grid")
                        ) {
                            itemsIndexed(
                                items = uiState.items,
                                key = { index, item -> "grid_${index}_${item.compositeId}" },
                                contentType = { _, _ -> "movie_card" }
                            ) { index, item ->
                                if (!hasSupplementary) {
                                    LaunchedEffect(index, uiState.items.size, uiState.hasMore, uiState.isLoadingMore, uiState.paginationErrorMessage) {
                                        if (index >= uiState.items.lastIndex - 3 &&
                                            uiState.hasMore &&
                                            !uiState.isLoadingMore &&
                                            uiState.paginationErrorMessage == null
                                        ) {
                                            onLoadNextPage()
                                        }
                                    }
                                }
                                val offlineAvail = offlineLookup.availabilityForTitle(item)
                                MoviePosterCard(
                                    item = item,
                                    onClick = { onOpenDetail(item.providerId, item.id) },
                                    modifier = Modifier.fillMaxWidth(),
                                    offlineAvailability = offlineAvail,
                                    isInWatchlist = item.compositeId in uiState.watchlistIds,
                                    isWatched = uiState.isTitleCompleted(item),
                                    onToggleWatchlist = onToggleWatchlist,
                                    onAddToCollection = { collectionPickerTarget = it },
                                    onMarkWatched = onMarkWatched,
                                    onMarkUnwatched = onMarkUnwatched,
                                    onHideTitle = onHideTitle,
                                    onShareTitle = { shareSheetTarget = it },
                                    titleReaction = uiState.reactionFor(item),
                                    onSetTitleReaction = onSetTitleReaction
                                )
                            }

                            if (hasSupplementary) {
                                item(
                                    key = "catalogue_additional_results_header",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp, bottom = 2.dp)
                                            .testTag("catalogue_additional_results_header"),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        HorizontalDivider(thickness = 0.5.dp, color = colors.borderSubtle)
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = "Additional Results",
                                            style = typography.titleLarge.copy(fontSize = 16.sp),
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "From archive & guide sources",
                                            style = typography.metaText,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                                itemsIndexed(
                                    items = uiState.supplementaryItems,
                                    key = { index, item -> "supp_${index}_${item.compositeId}" },
                                    contentType = { _, _ -> "movie_card" }
                                ) { index, item ->
                                    LaunchedEffect(
                                        index,
                                        uiState.supplementaryItems.size,
                                        uiState.hasMore,
                                        uiState.isLoadingMore
                                    ) {
                                        if (index >= uiState.supplementaryItems.lastIndex - 3 &&
                                            uiState.hasMore &&
                                            !uiState.isLoadingMore
                                        ) {
                                            onLoadNextPage()
                                        }
                                    }
                                    val offlineAvail = offlineLookup.availabilityForTitle(item)
                                    MoviePosterCard(
                                        item = item,
                                        onClick = { onOpenDetail(item.providerId, item.id) },
                                        modifier = Modifier.fillMaxWidth(),
                                        offlineAvailability = offlineAvail,
                                        isInWatchlist = item.compositeId in uiState.watchlistIds,
                                        isWatched = uiState.isTitleCompleted(item),
                                        onToggleWatchlist = onToggleWatchlist,
                                        onAddToCollection = { collectionPickerTarget = it },
                                        onMarkWatched = onMarkWatched,
                                        onMarkUnwatched = onMarkUnwatched,
                                        onHideTitle = onHideTitle,
                                        onShareTitle = { shareSheetTarget = it },
                                        titleReaction = uiState.reactionFor(item),
                                        onSetTitleReaction = onSetTitleReaction,
                                        showSourceStatusBadge = true
                                    )
                                }
                            }

                            if (uiState.isLoadingMore) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp)
                                            .testTag("catalogue_loading_more_skeleton"),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        repeat(adaptiveColumns) {
                                            com.laterbox.app.ui.components.PosterCardSkeleton(
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            } else if (uiState.paginationErrorMessage != null) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = colors.surfacePrimary,
                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp)
                                            .testTag("catalogue_pagination_error_footer")
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = uiState.paginationErrorMessage,
                                                style = typography.metaText,
                                                color = colors.textSecondary,
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(
                                                onClick = onRetryNextPage,
                                                modifier = Modifier.testTag("catalogue_pagination_retry_button")
                                            ) {
                                                Text("Retry", color = colors.accentPrimary)
                                            }
                                        }
                                    }
                                }
                            } else if (uiState.hasMore) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        TextButton(
                                            onClick = onLoadNextPage,
                                            modifier = Modifier.testTag("catalogue_load_more")
                                        ) {
                                            Text("Load more", color = colors.accentPrimary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isDropdownOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.scrim)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = dismissSearch
                        )
                        .testTag("catalogue_search_scrim")
                )
                val dropdownOfflineLookup = remember(uiState.offlineMatches) {
                    OfflineMediaLookup.from(uiState.offlineMatches)
                }
                MoviesSearchSuggestionsDropdown(
                    query = uiState.query,
                    suggestions = uiState.suggestions,
                    recentSearches = uiState.recentSearches,
                    isLoading = uiState.isLoadingSuggestions,
                    errorMessage = uiState.suggestionsError,
                    containerTag = "catalogue_suggestions_box",
                    suggestionTagPrefix = "suggestion_item_",
                    onSuggestionClick = { suggestion ->
                        dismissSearch()
                        val cleanTitle = suggestion.title.trim()
                        if (suggestion.hasNavigableId) {
                            onOpenDetail(suggestion.providerId.trim(), suggestion.id.trim())
                        } else if (cleanTitle.isNotBlank()) {
                            onSubmitSearch(cleanTitle)
                        }
                    },
                    onSubmitQuery = { q ->
                        keyboardController?.hide()
                        runCatching { focusManager.clearFocus(force = true) }
                        onSubmitSearch(q)
                    },
                    onClearRecent = onClearSearchHistory,
                    librarySuggestions = uiState.librarySuggestions,
                    offlineLookup = dropdownOfflineLookup,
                    onLibrarySuggestionClick = { entry ->
                        dismissSearch()
                        keyboardController?.hide()
                        runCatching { focusManager.clearFocus(force = true) }
                        onOpenDetail(entry.summary.providerId.trim(), entry.summary.id.trim())
                    },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun QuickFilterStripPill(
    label: String,
    selected: Boolean,
    isDefaultSelected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val isActiveAccent = selected && !isDefaultSelected
    val containerColor = when {
        isActiveAccent -> colors.accentPrimary
        selected -> colors.surfaceElevated
        else -> colors.surfacePrimary
    }
    val borderColor = when {
        isActiveAccent -> colors.accentPrimary
        selected -> colors.borderFocused
        else -> colors.borderSubtle
    }
    val textColor = when {
        isActiveAccent -> colors.onAccentPrimary
        selected -> colors.textPrimary
        else -> colors.textSecondary
    }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.dp else 0.75.dp, borderColor),
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Text(
                text = label,
                style = typography.uiLabel.copy(
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = textColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ActiveDismissibleChip(
    label: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = colors.accentContainer,
        border = BorderStroke(1.dp, colors.accentPrimary),
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onDismiss)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp)
        ) {
            Text(
                text = label,
                style = typography.uiLabel.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                color = colors.accentPrimary,
                maxLines = 1
            )
            Icon(
                painter = painterResource(LaterboxIcons.Close),
                contentDescription = "Remove $label filter",
                tint = colors.accentPrimary,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> CatalogueFilterSection(
    title: String,
    items: List<T>,
    itemLabel: (T) -> String,
    isSelected: (T) -> Boolean,
    isDefaultOption: (T) -> Boolean,
    itemTestTag: (T) -> String,
    onSelect: (T) -> Unit,
    rowModifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = rowModifier.fillMaxWidth()
    ) {
        Text(
            text = title,
            style = typography.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = colors.textSecondary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items.forEach { item ->
                val selected = isSelected(item)
                val isDefault = isDefaultOption(item)
                val isActiveAccent = selected && !isDefault
                val bgColor = when {
                    isActiveAccent -> colors.accentPrimary
                    selected -> colors.surfacePrimary
                    else -> colors.surfaceSecondary
                }
                val borderColor = when {
                    isActiveAccent -> colors.accentPrimary
                    selected -> colors.borderFocused
                    else -> colors.borderSubtle
                }
                val txtColor = when {
                    isActiveAccent -> colors.onAccentPrimary
                    else -> colors.textPrimary
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = bgColor,
                    border = BorderStroke(if (selected) 1.dp else 0.75.dp, borderColor),
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .clickable { onSelect(item) }
                        .testTag(itemTestTag(item))
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = itemLabel(item),
                            style = typography.uiLabel.copy(
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = txtColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
