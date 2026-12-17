package com.laterbox.app.ui.profile

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.laterbox.app.auth.AccountSessionState
import com.laterbox.app.ui.components.LaterboxBrandedTopBar
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.laterboxBackdropSource
import com.laterbox.app.ui.theme.LaterboxTheme
import com.laterbox.app.ui.theme.LocalLaterboxBottomChromePadding
import kotlinx.coroutines.launch
import java.util.Calendar

@Composable
fun ProfileScreen(
    uiState: ProfileUiState,
    accountState: AccountSessionState = AccountSessionState(),
    unreadNotificationsCount: Int,
    onNotificationsClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onCreateAccountClick: () -> Unit = {},
    onSignInClick: () -> Unit = {},
    onSignOutClick: () -> Unit = {},
    localDisplayName: String = "",
    localPhotoUri: String? = null,
    onUpdateDisplayName: (String) -> Unit = {},
    onUpdateProfilePhoto: (String?) -> Unit = {},
    onOpenHistory: () -> Unit,
    onOpenHistoryEntry: (ProfileHistoryEntry) -> Unit,
    onOpenLikedTitles: () -> Unit,
    onOpenWatchlist: () -> Unit,
    onOpenCollections: () -> Unit = {},
    onOpenCollection: (com.laterbox.app.domain.model.CollectionWithCount) -> Unit = {},
    onCreateCollection: ((String) -> Unit)? = null,
    onRenameCollection: ((Long, String) -> Unit)? = null,
    onDeleteCollection: ((Long) -> Unit)? = null,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenTermsOfService: () -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    scrollToCollectionsSignal: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
    scrollToTopSignal: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing
    val bottomChromePadding = LocalLaterboxBottomChromePadding.current
    val currentYear = remember { Calendar.getInstance().get(Calendar.YEAR) }

    val topBarHazeState = com.laterbox.app.ui.components.rememberLaterboxHazeState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    var topBarHeightPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val topBarHeightDp = if (topBarHeightPx > 0) with(density) { topBarHeightPx.toDp() } else 64.dp

    var showCreateCollectionDialog by remember { androidx.compose.runtime.mutableStateOf(false) }
    var renameTarget by remember { androidx.compose.runtime.mutableStateOf<com.laterbox.app.domain.model.CollectionWithCount?>(null) }
    var deleteTarget by remember { androidx.compose.runtime.mutableStateOf<com.laterbox.app.domain.model.CollectionWithCount?>(null) }

    androidx.compose.runtime.LaunchedEffect(scrollToCollectionsSignal, listState) {
        scrollToCollectionsSignal.collect {
            listState.animateScrollToItem(3)
        }
    }

    androidx.compose.runtime.LaunchedEffect(scrollToTopSignal, listState) {
        scrollToTopSignal.collect {
            listState.animateScrollToItem(0)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.backgroundPrimary)
            .testTag("profile_screen")
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .laterboxBackdropSource(topBarHazeState),
            contentPadding = PaddingValues(
                top = topBarHeightDp + spacing.md,
                bottom = bottomChromePadding + spacing.xl
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.lg)
        ) {
            item(key = "profile_account_overview") {
                LocalProfileIdentitySection(
                    displayName = localDisplayName.ifBlank { accountState.displayName },
                    photoUri = localPhotoUri ?: accountState.photoUrl,
                    onUpdateDisplayName = onUpdateDisplayName,
                    onUpdateProfilePhoto = onUpdateProfilePhoto,
                    modifier = Modifier.padding(horizontal = spacing.base)
                )
            }

            item(key = "profile_history_section") {
                ProfileHistorySection(
                    entries = uiState.recentHistory,
                    onOpenAll = onOpenHistory,
                    onEntryClick = onOpenHistoryEntry
                )
            }

            item(key = "profile_library_section") {
                ProfileLibrarySection(
                    likedCount = uiState.likedTitles.size,
                    likedPreviewUrl = uiState.likedTitles.firstOrNull()?.posterUrl
                        ?: uiState.likedTitles.firstOrNull()?.backdropUrl,
                    watchlistCount = uiState.watchlist.size,
                    watchlistPreviewUrl = uiState.watchlist.firstOrNull()?.posterUrl
                        ?: uiState.watchlist.firstOrNull()?.backdropUrl,
                    onOpenLikedTitles = onOpenLikedTitles,
                    onOpenWatchlist = onOpenWatchlist,
                    modifier = Modifier.padding(horizontal = spacing.base)
                )
            }

            item(key = "profile_collections_section") {
                ProfileCollectionsSection(
                    collections = uiState.collections,
                    onCollectionClick = onOpenCollection,
                    onCreateClick = if (onCreateCollection != null) {
                        { showCreateCollectionDialog = true }
                    } else null,
                    onRenameCollection = if (onRenameCollection != null) {
                        { target -> renameTarget = target }
                    } else null,
                    onDeleteCollection = if (onDeleteCollection != null) {
                        { target -> deleteTarget = target }
                    } else null,
                    modifier = Modifier.padding(horizontal = spacing.base)
                )
            }

            item(key = "profile_legal_footer") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.base, vertical = spacing.sm)
                        .testTag("profile_legal_footer"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(
                        thickness = spacing.hairline,
                        color = colors.borderSubtle
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button, onClick = onOpenPrivacyPolicy)
                                .padding(horizontal = 10.dp)
                                .testTag("profile_privacy_policy_link"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Privacy Policy",
                                style = typography.metaText.copy(fontWeight = FontWeight.Medium),
                                color = colors.textSecondary
                            )
                        }
                        Text(
                            text = "·",
                            style = typography.metaText,
                            color = colors.textTertiary
                        )
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button, onClick = onOpenTermsOfService)
                                .padding(horizontal = 10.dp)
                                .testTag("profile_terms_of_service_link"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Terms of Service",
                                style = typography.metaText.copy(fontWeight = FontWeight.Medium),
                                color = colors.textSecondary
                            )
                        }
                    }
                    Text(
                        text = "© $currentYear Laterbox",
                        style = typography.caption,
                        color = colors.textTertiary,
                        modifier = Modifier.testTag("profile_copyright_text")
                    )
                }
            }
        }

        LaterboxBrandedTopBar(
            translucent = true,
            hazeState = topBarHazeState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { topBarHeightPx = it.height },
            actions = {
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Bell,
                    contentDescription = if (unreadNotificationsCount > 0) {
                        "Notifications, $unreadNotificationsCount unread"
                    } else {
                        "Notifications"
                    },
                    onClick = onNotificationsClick,
                    badge = if (unreadNotificationsCount > 0) {
                        {
                            Box(
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentPrimary)
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.testTag("profile_notifications_button")
                )
                LaterboxIconButton(
                    iconRes = LaterboxIcons.Settings,
                    contentDescription = "Settings",
                    onClick = onSettingsClick,
                    modifier = Modifier.testTag("profile_settings_button")
                )
            }
        )
    }

    if (showCreateCollectionDialog && onCreateCollection != null) {
        var newName by remember { androidx.compose.runtime.mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showCreateCollectionDialog = false },
            containerColor = colors.surfaceElevated,
            title = {
                Text(
                    text = "New collection",
                    style = typography.titleLarge.copy(fontSize = 18.sp),
                    color = colors.textPrimary
                )
            },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "Collection name",
                            style = typography.bodyPrimary,
                            color = colors.textTertiary
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_create_collection_input")
                )
            },
            confirmButton = {
                com.laterbox.app.ui.components.LaterboxPrimaryButton(
                    text = "Create",
                    enabled = newName.trim().isNotEmpty(),
                    onClick = {
                        onCreateCollection(newName.trim())
                        showCreateCollectionDialog = false
                    },
                    modifier = Modifier.testTag("profile_create_collection_confirm")
                )
            },
            dismissButton = {
                com.laterbox.app.ui.components.LaterboxSecondaryButton(
                    text = "Cancel",
                    onClick = { showCreateCollectionDialog = false }
                )
            }
        )
    }

    renameTarget?.let { target ->
        if (onRenameCollection != null) {
            var editedName by remember(target.collection.id) {
                androidx.compose.runtime.mutableStateOf(target.collection.name)
            }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { renameTarget = null },
                containerColor = colors.surfaceElevated,
                title = {
                    Text(
                        text = "Rename collection",
                        style = typography.titleLarge.copy(fontSize = 18.sp),
                        color = colors.textPrimary
                    )
                },
                text = {
                    androidx.compose.material3.OutlinedTextField(
                        value = editedName,
                        onValueChange = { editedName = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    com.laterbox.app.ui.components.LaterboxPrimaryButton(
                        text = "Save",
                        enabled = editedName.trim().isNotEmpty(),
                        onClick = {
                            onRenameCollection(target.collection.id, editedName.trim())
                            renameTarget = null
                        }
                    )
                },
                dismissButton = {
                    com.laterbox.app.ui.components.LaterboxSecondaryButton(
                        text = "Cancel",
                        onClick = { renameTarget = null }
                    )
                }
            )
        }
    }

    deleteTarget?.let { target ->
        if (onDeleteCollection != null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { deleteTarget = null },
                containerColor = colors.surfaceElevated,
                title = {
                    Text(
                        text = "Delete \"${target.collection.name}\"?",
                        style = typography.titleLarge.copy(fontSize = 18.sp),
                        color = colors.textPrimary
                    )
                },
                text = {
                    Text(
                        text = "Saved links and titles inside this collection will remain in your library.",
                        style = typography.bodyPrimary,
                        color = colors.textSecondary
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            onDeleteCollection(target.collection.id)
                            deleteTarget = null
                        }
                    ) {
                        Text(
                            text = "Delete",
                            style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.statusDanger
                        )
                    }
                },
                dismissButton = {
                    com.laterbox.app.ui.components.LaterboxSecondaryButton(
                        text = "Cancel",
                        onClick = { deleteTarget = null }
                    )
                }
            )
        }
    }
}

@Composable
private fun LocalProfileIdentitySection(
    displayName: String,
    photoUri: String?,
    onUpdateDisplayName: (String) -> Unit,
    onUpdateProfilePhoto: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var showEditNameDialog by remember { mutableStateOf(false) }
    var draftName by remember(displayName) { mutableStateOf(displayName) }

    val photoPickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { pickedUri ->
        if (pickedUri != null) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val persistedPath = runCatching {
                    val dir = java.io.File(context.filesDir, "profile").apply { mkdirs() }
                    val target = java.io.File(dir, "avatar_${System.currentTimeMillis()}.jpg")
                    dir.listFiles()?.filter { it.name.startsWith("avatar_") }?.forEach {
                        runCatching { it.delete() }
                    }
                    context.contentResolver.openInputStream(pickedUri)?.use { input ->
                        java.io.FileOutputStream(target).use { output ->
                            input.copyTo(output)
                        }
                    }
                    target.takeIf { it.exists() && it.length() > 0L }?.toURI()?.toString()
                }.getOrNull()
                if (persistedPath != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onUpdateProfilePhoto(persistedPath)
                    }
                }
            }
        }
    }

    val effectiveName = displayName.trim().ifBlank { "Laterbox Reader" }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("profile_local_identity"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(colors.surfaceSecondary)
                .border(1.dp, colors.borderSubtle, CircleShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = "Change profile photo"
                ) {
                    photoPickerLauncher.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                }
                .testTag("profile_avatar_picker"),
            contentAlignment = Alignment.Center
        ) {
            var avatarLoadFailed by remember(photoUri) { mutableStateOf(false) }
            if (!photoUri.isNullOrBlank() && !avatarLoadFailed) {
                val avatarRequest = remember(context, photoUri) {
                    com.laterbox.app.movies.ui.LaterboxImageRequests.avatar(context, photoUri)
                }
                AsyncImage(
                    model = avatarRequest,
                    contentDescription = "Profile photo",
                    contentScale = ContentScale.Crop,
                    onError = { avatarLoadFailed = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            } else {
                val initial = displayName.trim().firstOrNull()?.uppercaseChar()
                if (initial != null) {
                    Text(
                        text = initial.toString(),
                        style = typography.titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                        color = colors.accentPrimary
                    )
                } else {
                    Icon(
                        painter = painterResource(id = LaterboxIcons.User),
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = colors.textSecondary
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    role = Role.Button,
                    onClickLabel = "Edit display name"
                ) {
                    draftName = displayName
                    showEditNameDialog = true
                }
                .testTag("profile_name_edit_trigger"),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = effectiveName,
                style = typography.titleLarge.copy(fontSize = 20.sp),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("profile_display_name")
            )
            Text(
                text = "Tap to personalise name or photo",
                style = typography.metaText,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (showEditNameDialog) {
        AlertDialog(
            onDismissRequest = { showEditNameDialog = false },
            containerColor = colors.surfacePrimary,
            title = {
                Text(
                    text = "Edit Profile",
                    style = typography.uiMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it.take(50) },
                        label = { Text("Display name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_name_input")
                    )
                    if (!photoUri.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                onUpdateProfilePhoto(null)
                                showEditNameDialog = false
                            },
                            modifier = Modifier.testTag("profile_remove_photo_button")
                        ) {
                            Text("Remove profile photo", color = colors.textSecondary)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateDisplayName(draftName.trim())
                        showEditNameDialog = false
                    },
                    modifier = Modifier.testTag("profile_save_name_button")
                ) {
                    Text("Save", color = colors.accentPrimary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditNameDialog = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun ProfileHistorySection(
    entries: List<ProfileHistoryEntry>,
    onOpenAll: () -> Unit,
    onEntryClick: (ProfileHistoryEntry) -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_history_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.base),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "History",
                style = typography.titleLarge.copy(fontSize = 18.sp),
                color = colors.textPrimary
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button, onClick = onOpenAll)
                    .testTag("profile_history_view_all_button")
            ) {
                Text(
                    text = "View All",
                    style = typography.uiLabel.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        if (entries.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surfaceSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.base)
            ) {
                Text(
                    text = "Titles you watch will appear here.",
                    style = typography.bodySecondary,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp)
                )
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = spacing.base),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(entries, key = { it.key }) { entry ->
                    ProfileHistoryCarouselCard(
                        entry = entry,
                        onClick = { onEntryClick(entry) }
                    )
                }
                item(key = "profile_history_trailing_view_all") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surfaceSecondary,
                        modifier = Modifier
                            .width(116.dp)
                            .height(100.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button, onClick = onOpenAll)
                            .testTag("profile_history_trailing_view_all")
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                painter = painterResource(id = LaterboxIcons.ChevronRight),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = colors.accentPrimary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "View All",
                                style = typography.uiLabel.copy(fontSize = 12.sp),
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileHistoryCarouselCard(
    entry: ProfileHistoryEntry,
    onClick: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val context = androidx.compose.ui.platform.LocalContext.current

    Column(
        modifier = Modifier
            .width(178.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("profile_history_card_${entry.key}"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceSecondary)
        ) {
            if (!entry.artworkUrl.isNullOrBlank()) {
                val request = remember(entry.artworkUrl) {
                    com.laterbox.app.movies.ui.LaterboxImageRequests.backdropThumb(context, entry.artworkUrl)
                }
                coil.compose.AsyncImage(
                    model = request,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    painter = painterResource(id = LaterboxIcons.Movies),
                    contentDescription = null,
                    modifier = Modifier
                        .size(26.dp)
                        .align(Alignment.Center),
                    tint = colors.textTertiary
                )
            }

            if (entry.activityLabel.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.74f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("profile_history_activity_tag_${entry.key}")
                ) {
                    Text(
                        text = entry.activityLabel,
                        style = typography.caption.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (entry.progressFraction > 0.02f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.Black.copy(alpha = 0.35f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(entry.progressFraction)
                            .height(3.dp)
                            .background(colors.accentPrimary)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("profile_history_title_row_${entry.key}"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = entry.title,
                style = typography.uiMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!entry.episodeBadge.isNullOrBlank()) {
                Text(
                    text = entry.episodeBadge,
                    style = typography.metaText.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    color = colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.testTag("profile_history_episode_meta_${entry.key}")
                )
            }
        }
    }
}

@Composable
private fun ProfileLibrarySection(
    likedCount: Int,
    likedPreviewUrl: String?,
    watchlistCount: Int,
    watchlistPreviewUrl: String?,
    onOpenLikedTitles: () -> Unit,
    onOpenWatchlist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("profile_library_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Library",
            style = typography.titleLarge.copy(fontSize = 18.sp),
            color = colors.textPrimary
        )

        ProfileLibraryRow(
            title = "Liked titles",
            countLabel = if (likedCount == 0) "No liked titles yet" else "$likedCount title${if (likedCount == 1) "" else "s"}",
            previewUrl = likedPreviewUrl,
            fallbackIconRes = LaterboxIcons.ThumbsUp,
            testTag = "profile_library_liked_row",
            onClick = onOpenLikedTitles
        )
        ProfileLibraryRow(
            title = "Watchlist",
            countLabel = if (watchlistCount == 0) "No saved titles yet" else "$watchlistCount title${if (watchlistCount == 1) "" else "s"}",
            previewUrl = watchlistPreviewUrl,
            fallbackIconRes = LaterboxIcons.Bookmark,
            testTag = "profile_library_watchlist_row",
            onClick = onOpenWatchlist
        )
    }
}

@Composable
private fun ProfileCollectionsSection(
    collections: List<com.laterbox.app.domain.model.CollectionWithCount>,
    onCollectionClick: (com.laterbox.app.domain.model.CollectionWithCount) -> Unit,
    onCreateClick: (() -> Unit)?,
    onRenameCollection: ((com.laterbox.app.domain.model.CollectionWithCount) -> Unit)?,
    onDeleteCollection: ((com.laterbox.app.domain.model.CollectionWithCount) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val spacing = LaterboxTheme.spacing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("profile_collections_section"),
        verticalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Collections",
                style = typography.titleLarge.copy(fontSize = 18.sp),
                color = colors.textPrimary
            )
            if (onCreateClick != null) {
                Surface(
                    onClick = onCreateClick,
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surfacePrimary,
                    border = androidx.compose.foundation.BorderStroke(spacing.hairline, colors.borderSubtle),
                    modifier = Modifier.testTag("profile_collections_new_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(LaterboxIcons.Plus),
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "New",
                            style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary
                        )
                    }
                }
            }
        }

        if (collections.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surfacePrimary,
                border = androidx.compose.foundation.BorderStroke(spacing.hairline, colors.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_collections_empty")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "No collections yet",
                            style = typography.uiLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Group saved links, movies, and series into collections.",
                            style = typography.metaText,
                            color = colors.textSecondary
                        )
                    }
                }
            }
        } else {
            com.laterbox.app.ui.collections.LaterboxCollectionsGrid(
                collections = collections,
                onCollectionClick = onCollectionClick,
                onRenameCollection = onRenameCollection,
                onDeleteCollection = onDeleteCollection,
                cardTestTagPrefix = "profile_collection_card"
            )
        }
    }
}

@Composable
private fun ProfileLibraryRow(
    title: String,
    countLabel: String,
    previewUrl: String?,
    @DrawableRes fallbackIconRes: Int,
    testTag: String,
    onClick: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val context = androidx.compose.ui.platform.LocalContext.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 84.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfacePrimary)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceSecondary)
                .testTag("${testTag}_poster"),
            contentAlignment = Alignment.Center
        ) {
            var posterLoadFailed by remember(previewUrl) { mutableStateOf(false) }
            if (!previewUrl.isNullOrBlank() && !posterLoadFailed) {
                val request = remember(previewUrl) {
                    com.laterbox.app.movies.ui.LaterboxImageRequests.posterMicro(context, previewUrl)
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onError = { posterLoadFailed = true },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    painter = painterResource(id = fallbackIconRes),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = colors.accentPrimary
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = typography.uiMedium.copy(fontSize = 15.sp),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = countLabel,
                style = typography.metaText,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Icon(
            painter = painterResource(id = LaterboxIcons.ChevronRight),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = colors.textTertiary
        )
    }
}
