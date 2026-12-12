package com.laterbox.app.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.laterbox.app.domain.model.SavedLink
import com.laterbox.app.movies.domain.model.MediaKind
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.theme.LaterboxTheme

@Immutable
data class AttachedTitleReference(
    val providerId: String,
    val titleId: String,
    val title: String,
    val mediaKind: String = MediaKind.MOVIE.wireValue,
    val posterUrl: String? = null,
    val releaseYear: Int? = null,
    val recencyMs: Long = 0L
) {
    val compositeKey: String
        get() = "$providerId:$titleId"
}

@Immutable
data class InlineLinkMention(
    val linkId: Long,
    val displayLabel: String,
    val url: String,
    val domain: String
) {
    val ellipsizedLabel: String
        get() {
            val clean = displayLabel.trim().ifBlank { domain.ifBlank { "Link" } }
            return if (clean.length > 28) "${clean.take(27).trimEnd()}…" else clean
        }

    /** Compact non-@ inline attachment token rendered in terracotta accent inside the composer. */
    val inlineToken: String
        get() = "🔗 $ellipsizedLabel"
}

@Immutable
data class UserMessageAttachments(
    val titles: List<AttachedTitleReference> = emptyList(),
    val links: List<InlineLinkMention> = emptyList()
) {
    val isEmpty: Boolean get() = titles.isEmpty() && links.isEmpty()

    /** Serialize attachments into a lightweight tracked-action-style JSON so they survive persistence. */
    fun toTrackedActions(): List<com.laterbox.app.ai.TrackedChatAction> {
        val result = mutableListOf<com.laterbox.app.ai.TrackedChatAction>()
        titles.forEachIndexed { index, ref ->
            val obj = org.json.JSONObject()
            obj.put("type", "ATTACHED_TITLE")
            obj.put("providerId", ref.providerId)
            obj.put("titleId", ref.titleId)
            obj.put("title", ref.title)
            ref.posterUrl?.let { obj.put("posterUrl", it) }
            result += com.laterbox.app.ai.TrackedChatAction(
                actionId = "att_${index}_${ref.compositeKey.hashCode()}",
                action = com.laterbox.app.ai.ChatAction.AttachedTitle(
                    providerId = ref.providerId,
                    titleId = ref.titleId,
                    title = ref.title,
                    posterUrl = ref.posterUrl,
                    mediaKind = ref.mediaKind
                ),
                status = com.laterbox.app.ai.ChatActionStatus.PROPOSED
            )
        }
        links.forEachIndexed { index, link ->
            val obj = org.json.JSONObject()
            obj.put("type", "ATTACHED_LINK")
            obj.put("linkId", link.linkId)
            obj.put("title", link.displayLabel)
            obj.put("url", link.url)
            obj.put("domain", link.domain)
            result += com.laterbox.app.ai.TrackedChatAction(
                actionId = "atl_${index}_${link.linkId}",
                action = com.laterbox.app.ai.ChatAction.AttachedLink(
                    linkId = link.linkId,
                    title = link.displayLabel,
                    url = link.url,
                    domain = link.domain
                ),
                status = com.laterbox.app.ai.ChatActionStatus.PROPOSED
            )
        }
        return result
    }
}

data class AtomicLinkReconcileResult(
    val text: String,
    val mentions: List<InlineLinkMention>
)

/**
 * Keeps the composer text and authoritative [InlineLinkMention] list strictly synchronized.
 * When the user presses Backspace into or at the end of an inline link token, the entire token
 * is removed atomically in one step and its link reference is removed from [mentions] so stale
 * attachments can never leak into a submitted request.
 */
fun reconcileAtomicInlineLinkMentions(
    oldText: String,
    newText: String,
    currentMentions: List<InlineLinkMention>
): AtomicLinkReconcileResult {
    if (currentMentions.isEmpty()) {
        return AtomicLinkReconcileResult(newText, emptyList())
    }
    if (newText.isBlank()) {
        return AtomicLinkReconcileResult(newText, emptyList())
    }

    var adjustedText = newText
    if (newText.length < oldText.length) {
        // Locate edit point where oldText and newText diverge
        var prefixLen = 0
        val minLen = minOf(oldText.length, newText.length)
        while (prefixLen < minLen && oldText[prefixLen] == newText[prefixLen]) {
            prefixLen++
        }
        val deletedLen = oldText.length - newText.length
        val delStart = prefixLen
        val delEnd = prefixLen + deletedLen

        // If the deletion touched any part of an inline token, strip the whole token atomically
        for (mention in currentMentions) {
            val token = mention.inlineToken
            val tokenStart = oldText.indexOf(token)
            if (tokenStart >= 0) {
                val tokenEnd = tokenStart + token.length
                val overlapsToken = delStart < tokenEnd && delEnd > tokenStart
                if (overlapsToken) {
                    val before = oldText.substring(0, tokenStart)
                    val after = oldText.substring(tokenEnd)
                    // Collapse duplicate space left behind when removing a token
                    adjustedText = when {
                        before.endsWith(" ") && after.startsWith(" ") -> before + after.drop(1)
                        before.isEmpty() && after.startsWith(" ") -> after.drop(1)
                        else -> before + after
                    }
                    break
                }
            }
        }
    }

    // Authoritative filter: only keep mentions whose full inline token still exists in adjustedText
    val surviving = currentMentions.filter { adjustedText.contains(it.inlineToken) }
    return AtomicLinkReconcileResult(adjustedText, surviving)
}

/**
 * Strips inline link tokens from user-composed text to produce clean natural-language display copy,
 * and removes any legacy serialized `[Attached Titles]` / `[Referenced Saved Links]` transport blocks.
 */
fun stripInlineLinkTokensForDisplay(
    rawText: String,
    links: List<InlineLinkMention>
): String {
    var cleaned = rawText
    for (link in links) {
        cleaned = cleaned.replace(link.inlineToken, "")
    }
    return cleaned.replace(Regex(" {2,}"), " ").trim()
}

fun stripTransportMetadataForDisplay(raw: String): String {
    val withoutBlocks = raw
        .substringBefore("\n\n[Attached Titles]")
        .substringBefore("\n\n[Referenced Saved Links]")
        .substringBefore("\n[Attached Titles]")
        .substringBefore("\n[Referenced Saved Links]")
    return withoutBlocks.trim()
}

@Immutable
data class ActiveAtMention(
    val startIndex: Int,
    val endIndex: Int,
    val query: String
)

sealed interface MentionSuggestion {
    val stableKey: String
    val primaryLabel: String
    val secondaryLabel: String

    @Immutable
    data class MediaSuggestion(
        val reference: AttachedTitleReference
    ) : MentionSuggestion {
        override val stableKey: String = "media:${reference.compositeKey}"
        override val primaryLabel: String = reference.title
        override val secondaryLabel: String = listOfNotNull(
            MediaKind.fromWire(reference.mediaKind).label,
            reference.releaseYear?.toString()
        ).joinToString(" · ")
    }

    @Immutable
    data class LinkSuggestion(
        val link: SavedLink
    ) : MentionSuggestion {
        override val stableKey: String = "link:${link.id}"
        override val primaryLabel: String = link.title.ifBlank { link.domain }
        override val secondaryLabel: String = link.domain
    }
}

/**
 * Extracts an active `@` mention query ending at [cursorIndex] immediately as soon as `@` is typed:
 * 1. `@` is at index 0 or immediately preceded by whitespace (never email addresses).
 * 2. The query after `@` contains no newlines and does not start with a space.
 *    Empty query (`""` right after `@`) is valid and triggers immediate recent suggestions.
 */
fun extractActiveAtMentionQuery(
    text: String,
    cursorIndex: Int = text.length
): ActiveAtMention? {
    val safeCursor = cursorIndex.coerceIn(0, text.length)
    if (safeCursor < 1) return null
    val prefix = text.substring(0, safeCursor)
    val atIdx = prefix.lastIndexOf('@')
    if (atIdx < 0) return null
    if (atIdx > 0 && !prefix[atIdx - 1].isWhitespace()) return null
    val query = prefix.substring(atIdx + 1, safeCursor)
    if (query.contains('\n') || query.startsWith(' ')) return null
    return ActiveAtMention(
        startIndex = atIdx,
        endIndex = safeCursor,
        query = query.trim()
    )
}

/**
 * Deterministically ranks local media titles and saved links for `@` mention autocomplete.
 * When [query] is blank (immediately after typing `@`), returns recent relevant links and titles.
 * Otherwise ranks: exact match (0) > prefix match (1) > word-boundary match (2) > substring match (3),
 * breaking ties by recency descending.
 */
fun rankMentionSuggestions(
    query: String,
    media: List<AttachedTitleReference>,
    links: List<SavedLink>,
    maxResults: Int = 8
): List<MentionSuggestion> {
    val normalizedQuery = query.trim().lowercase()
    if (normalizedQuery.isEmpty()) {
        val recentLinks = links
            .sortedByDescending { it.createdAt }
            .take(4)
            .map { MentionSuggestion.LinkSuggestion(it) }
        val recentMedia = media
            .sortedByDescending { it.recencyMs }
            .take(4)
            .map { MentionSuggestion.MediaSuggestion(it) }
        return (recentLinks + recentMedia).take(maxResults)
    }

    fun matchTier(vararg fields: String?): Int? {
        var best: Int? = null
        for (raw in fields) {
            val value = raw?.trim()?.lowercase().orEmpty()
            if (value.isEmpty()) continue
            val tier = when {
                value == normalizedQuery -> 0
                value.startsWith(normalizedQuery) -> 1
                value.split(' ', '-', '_', '.', '/', ':').any { it.startsWith(normalizedQuery) } -> 2
                value.contains(normalizedQuery) -> 3
                else -> null
            }
            if (tier != null && (best == null || tier < best)) {
                best = tier
            }
        }
        return best
    }

    data class RankedItem(
        val tier: Int,
        val recency: Long,
        val suggestion: MentionSuggestion
    )

    val ranked = mutableListOf<RankedItem>()
    for (ref in media.distinctBy { it.compositeKey }) {
        val tier = matchTier(ref.title) ?: continue
        ranked.add(RankedItem(tier, ref.recencyMs, MentionSuggestion.MediaSuggestion(ref)))
    }
    for (link in links.distinctBy { it.id }) {
        val tier = matchTier(link.title, link.domain, link.originalUrl) ?: continue
        ranked.add(RankedItem(tier, link.createdAt, MentionSuggestion.LinkSuggestion(link)))
    }

    return ranked
        .sortedWith(compareBy<RankedItem> { it.tier }.thenByDescending { it.recency }.thenBy { it.suggestion.primaryLabel.lowercase() })
        .take(maxResults)
        .map { it.suggestion }
}

/**
 * Formats structured title attachments and inline link mentions for the Assistant prompt
 * so the model always receives exact stable IDs and URLs without needing a verbose user prefix.
 */
fun buildStructuredComposerReferencesBlock(
    attachedTitles: List<AttachedTitleReference>,
    linkMentions: List<InlineLinkMention>
): String {
    if (attachedTitles.isEmpty() && linkMentions.isEmpty()) return ""
    return buildString {
        if (attachedTitles.isNotEmpty()) {
            append("[Attached Titles]\n")
            attachedTitles.forEach { ref ->
                append("- title=\"${ref.title}\", provider=\"${ref.providerId}\", title_id=\"${ref.titleId}\", kind=\"${ref.mediaKind}\"")
                ref.releaseYear?.let { append(", year=$it") }
                append("\n")
            }
        }
        if (linkMentions.isNotEmpty()) {
            append("[Referenced Saved Links]\n")
            linkMentions.forEach { link ->
                append("- link_id=${link.linkId}, title=\"${link.displayLabel}\", domain=\"${link.domain}\", url=\"${link.url}\"\n")
            }
        }
    }.trim()
}

/**
 * Compact horizontal strip of structured title attachment chips (poster thumbnail + title name + remove)
 * rendered inside the composer header.
 */
@Composable
fun ComposerTitleAttachmentsRow(
    attachments: List<AttachedTitleReference>,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (attachments.isEmpty()) return
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val context = LocalContext.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 2.dp)
            .testTag("composer_title_attachments_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        attachments.forEach { ref ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfacePrimary,
                border = BorderStroke(0.75.dp, colors.borderSubtle),
                modifier = Modifier.testTag("composer_attached_title_${ref.titleId}")
            ) {
                Row(
                    modifier = Modifier.padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val cleanPoster = ref.posterUrl?.takeIf { it.startsWith("http", true) }
                    if (cleanPoster != null) {
                        AsyncImage(
                            model = remember(cleanPoster, context) {
                                ImageRequest.Builder(context)
                                    .data(cleanPoster)
                                    .size(72, 108)
                                    .crossfade(false)
                                    .build()
                            },
                            contentDescription = ref.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 22.dp, height = 32.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surfaceSecondary)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(width = 22.dp, height = 32.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.accentContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(LaterboxIcons.Movies),
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    Text(
                        text = ref.title,
                        style = typography.uiMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 2.dp)
                    )
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "Remove ${ref.title}",
                                onClick = { onRemove(ref.compositeKey) }
                            )
                            .testTag("composer_remove_title_${ref.titleId}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(LaterboxIcons.Close),
                            contentDescription = "Remove ${ref.title}",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact `@` mention autocomplete popover rendered directly above the composer.
 */
@Composable
fun MentionAutocompletePopup(
    suggestions: List<MentionSuggestion>,
    highlightedIndex: Int,
    onSelect: (MentionSuggestion) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (suggestions.isEmpty()) return
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(0.75.dp, colors.borderSubtle),
        shadowElevation = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("assistant_mention_popup")
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
        ) {
            itemsIndexed(suggestions, key = { _, item -> item.stableKey }) { index, suggestion ->
                val isHighlighted = index == highlightedIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isHighlighted) colors.accentContainer.copy(alpha = 0.55f) else colors.surfaceElevated
                        )
                        .clickable(role = Role.Button, onClick = { onSelect(suggestion) })
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("mention_option_${suggestion.stableKey}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        painter = painterResource(
                            when (suggestion) {
                                is MentionSuggestion.MediaSuggestion -> LaterboxIcons.Movies
                                is MentionSuggestion.LinkSuggestion -> LaterboxIcons.Link
                            }
                        ),
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = suggestion.primaryLabel,
                            style = typography.uiMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (suggestion.secondaryLabel.isNotBlank()) {
                            Text(
                                text = suggestion.secondaryLabel,
                                style = typography.metaText.copy(fontSize = 11.sp),
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = when (suggestion) {
                            is MentionSuggestion.MediaSuggestion -> "Title"
                            is MentionSuggestion.LinkSuggestion -> "Link"
                        },
                        style = typography.caption.copy(fontSize = 11.sp),
                        color = colors.textTertiary
                    )
                }
            }
        }
    }
}

/**
 * Compact Add popover menu anchored to the composer `+` button offering:
 * - Add Link (Inbox link picker)
 * - Add Movie or Series (Personal library picker)
 */
@Composable
fun AssistantAddPopoverMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onAddLinkClick: () -> Unit,
    onAddMediaClick: () -> Unit
) {
    val colors = LaterboxTheme.colors
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        modifier = Modifier.testTag("assistant_add_popover")
    ) {
        DropdownMenuItem(
            text = { Text("Add Link", color = colors.textPrimary) },
            leadingIcon = {
                Icon(
                    painter = painterResource(LaterboxIcons.Link),
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = {
                onDismiss()
                onAddLinkClick()
            },
            modifier = Modifier.testTag("assistant_add_link_option")
        )
        DropdownMenuItem(
            text = { Text("Add Movie or Series", color = colors.textPrimary) },
            leadingIcon = {
                Icon(
                    painter = painterResource(LaterboxIcons.Movies),
                    contentDescription = null,
                    tint = colors.accentPrimary,
                    modifier = Modifier.size(18.dp)
                )
            },
            onClick = {
                onDismiss()
                onAddMediaClick()
            },
            modifier = Modifier.testTag("assistant_add_media_option")
        )
    }
}

@Composable
fun AssistantLinkPickerDialog(
    links: List<SavedLink>,
    onSelectLink: (SavedLink) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    var query by remember { mutableStateOf("") }
    val filtered = remember(links, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) links.take(30)
        else links.filter {
            it.title.lowercase().contains(q) ||
                it.domain.lowercase().contains(q) ||
                it.originalUrl.lowercase().contains(q)
        }.take(30)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = {
            Text(
                text = "Add Link",
                style = typography.titleLarge,
                color = colors.textPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("assistant_link_picker_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PickerSearchBox(
                    query = query,
                    placeholder = "Search Inbox links…",
                    onQueryChange = { query = it },
                    testTag = "assistant_link_picker_search"
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = "No matching saved links",
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(filtered, key = { _, link -> link.id }) { _, link ->
                            Surface(
                                onClick = { onSelectLink(link) },
                                shape = RoundedCornerShape(10.dp),
                                color = colors.surfacePrimary,
                                border = BorderStroke(0.5.dp, colors.borderSubtle),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("assistant_link_picker_item_${link.id}")
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Text(
                                        text = link.title.ifBlank { link.domain },
                                        style = typography.uiMedium,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = link.domain,
                                        style = typography.metaText,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.textSecondary)
            }
        }
    )
}

@Composable
fun AssistantMediaPickerDialog(
    mediaItems: List<AttachedTitleReference>,
    onSelectMedia: (AttachedTitleReference) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    var query by remember { mutableStateOf("") }
    val filtered = remember(mediaItems, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) mediaItems.take(30)
        else mediaItems.filter { it.title.lowercase().contains(q) }.take(30)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = {
            Text(
                text = "Add Movie or Series",
                style = typography.titleLarge,
                color = colors.textPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("assistant_media_picker_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PickerSearchBox(
                    query = query,
                    placeholder = "Search Watchlist & History…",
                    onQueryChange = { query = it },
                    testTag = "assistant_media_picker_search"
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = "No matching movies or series in your library",
                        style = typography.bodySecondary,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(filtered, key = { _, ref -> ref.compositeKey }) { _, ref ->
                            Surface(
                                onClick = { onSelectMedia(ref) },
                                shape = RoundedCornerShape(10.dp),
                                color = colors.surfacePrimary,
                                border = BorderStroke(0.5.dp, colors.borderSubtle),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("assistant_media_picker_item_${ref.titleId}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(LaterboxIcons.Movies),
                                        contentDescription = null,
                                        tint = colors.accentPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ref.title,
                                            style = typography.uiMedium,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val sub = listOfNotNull(
                                            MediaKind.fromWire(ref.mediaKind).label,
                                            ref.releaseYear?.toString()
                                        ).joinToString(" · ")
                                        if (sub.isNotBlank()) {
                                            Text(
                                                text = sub,
                                                style = typography.metaText,
                                                color = colors.textSecondary,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = colors.textSecondary)
            }
        }
    )
}

@Composable
private fun PickerSearchBox(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    testTag: String
) {
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfacePrimary)
            .border(0.75.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                painter = painterResource(LaterboxIcons.Search),
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(16.dp)
            )
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = typography.bodySecondary,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = typography.bodyPrimary.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(testTag)
                )
            }
        }
    }
}

/**
 * Compact, provenance-verified Sources strip rendered on Assistant responses ONLY when
 * genuine consulted titles or links exist.
 * - Title sources show a compact 1:1 poster thumbnail (32dp) + title + optional year -> opens title detail.
 * - Link sources show a compact 1:1 link icon (32dp) + title + domain -> opens link.
 */
@Composable
fun AssistantResponseSourcesSection(
    messageId: String,
    sources: List<com.laterbox.app.ai.AssistantResponseSource>,
    onOpenTitle: (providerId: String, titleId: String, title: String) -> Unit,
    onOpenLink: (url: String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (sources.isEmpty()) return
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .testTag("chat_sources_section_$messageId"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Sources",
            style = typography.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = colors.textTertiary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            sources.distinctBy { it.stableKey }.forEach { src ->
                val isTitle = src.kind == "title" && !src.providerId.isNullOrBlank() && !src.titleId.isNullOrBlank()
                Surface(
                    onClick = {
                        if (isTitle) {
                            onOpenTitle(src.providerId!!, src.titleId!!, src.title)
                        } else if (!src.url.isNullOrBlank()) {
                            onOpenLink(src.url)
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = colors.surfaceSecondary,
                    border = BorderStroke(0.5.dp, colors.borderSubtle),
                    modifier = Modifier.testTag("chat_source_card_${src.stableKey}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isTitle && !src.posterUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = remember(src.posterUrl, context) {
                                    ImageRequest.Builder(context)
                                        .data(src.posterUrl)
                                        .size(96, 96)
                                        .crossfade(false)
                                        .build()
                                },
                                contentDescription = src.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.surfacePrimary)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.accentContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(if (isTitle) LaterboxIcons.Movies else LaterboxIcons.Link),
                                    contentDescription = null,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.width(126.dp)) {
                            Text(
                                text = src.title,
                                style = typography.uiMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = if (isTitle) {
                                listOfNotNull(
                                    src.mediaKind?.let { MediaKind.fromWire(it).label },
                                    src.year
                                ).joinToString(" · ")
                            } else {
                                src.domain.orEmpty()
                            }
                            if (sub.isNotBlank()) {
                                Text(
                                    text = sub,
                                    style = typography.metaText.copy(fontSize = 10.sp),
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Renders compact visual attachments (terracotta link tokens + title poster chips)
 * directly above a user message bubble so the user's natural-language text stays clean
 * and separate from structured references.
 */
@Composable
fun UserMessageAttachmentsRow(
    attachments: UserMessageAttachments?,
    modifier: Modifier = Modifier
) {
    if (attachments == null || attachments.isEmpty) return
    val colors = LaterboxTheme.colors
    val typography = LaterboxTheme.typography
    val context = LocalContext.current

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 6.dp)
            .testTag("user_message_attachments_row"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        attachments.links.forEach { link ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.accentPrimary.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                border = BorderStroke(0.75.dp, colors.accentPrimary.copy(alpha = 0.45f)),
                modifier = Modifier.testTag("user_attachment_link_${link.linkId}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        painter = painterResource(LaterboxIcons.Link),
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = link.ellipsizedLabel,
                        style = typography.caption.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                        color = colors.accentPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        attachments.titles.forEach { titleRef ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(0.75.dp, colors.borderSubtle),
                modifier = Modifier.testTag("user_attachment_title_${titleRef.compositeKey}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!titleRef.posterUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(titleRef.posterUrl)
                                .size(72, 72)
                                .crossfade(false)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                    } else {
                        Icon(
                            painter = painterResource(LaterboxIcons.Movies),
                            contentDescription = null,
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = titleRef.title,
                        style = typography.caption.copy(fontWeight = FontWeight.Medium, fontSize = 11.sp),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

