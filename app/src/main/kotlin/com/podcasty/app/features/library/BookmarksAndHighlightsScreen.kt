/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.library

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.podcasty.app.core.formatShortDate
import com.podcasty.app.database.HighlightCollectionItemEntity
import com.podcasty.app.domain.Episode
import com.podcasty.app.features.player.ExportHighlightsSheet
import com.podcasty.app.features.player.HighlightCollectionsSheet
import com.podcasty.app.features.player.SmallStepChip
import com.podcasty.app.features.player.parseHighlightColor
import com.podcasty.app.highlights.HighlightCollection
import com.podcasty.app.highlights.HighlightItemType
import com.podcasty.app.highlights.HighlightLibraryTab
import com.podcasty.app.highlights.HighlightSortOption
import com.podcasty.app.highlights.MinAbRepeatDurationMs
import com.podcasty.app.highlights.TimestampShareFormatter
import com.podcasty.app.highlights.UnifiedHighlightItem
import com.podcasty.app.highlights.formatMillisecondTimestamp
import com.podcasty.app.ui.components.HeroCard
import com.podcasty.app.ui.components.MaterialSymbols
import com.podcasty.app.ui.components.PodcastyTextField
import com.podcasty.app.ui.components.PodcastyTextFieldSize
import com.podcasty.app.ui.components.rememberArtworkThumbnail
import com.podcasty.app.ui.theme.LocalPodcastyColors

@Composable
fun BookmarksAndHighlightsScreen(
    allItems: List<UnifiedHighlightItem>,
    collections: List<HighlightCollection>,
    collectionItems: List<HighlightCollectionItemEntity>,
    episodesById: Map<String, Episode>,
    listState: LazyListState,
    contentPadding: PaddingValues,
    onOpenItemAtTimestamp: (episodeId: String, positionMs: Long, startAbLoopEndMs: Long?, loopLabel: String?) -> Unit,
    onDeleteItem: (HighlightItemType, String) -> Unit,
    onTogglePinNote: (String) -> Unit,
    onDuplicateNote: (String) -> Unit,
    onCreateOrUpdateCollection: (name: String, description: String, colorHex: String, existingId: String?) -> Unit,
    onTogglePinCollection: (String) -> Unit,
    onDeleteCollection: (String) -> Unit,
    onToggleItemInCollection: (collectionId: String, itemType: HighlightItemType, itemId: String, add: Boolean) -> Unit,
    onShareText: (subject: String, body: String) -> Unit,
    onSaveExportFile: (fileName: String, mimeType: String, content: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalPodcastyColors.current
    var selectedTab by rememberSaveable { mutableStateOf(HighlightLibraryTab.AllHighlights) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortOption by rememberSaveable { mutableStateOf(HighlightSortOption.DateCreated) }
    var activeCollectionFilterId by rememberSaveable { mutableStateOf<String?>(null) }

    var showCollectionsManager by remember { mutableStateOf(false) }
    var itemToAssignToCollection by remember { mutableStateOf<UnifiedHighlightItem?>(null) }
    var showExportSheet by remember { mutableStateOf(false) }
    var exportInitialCollection by remember { mutableStateOf<HighlightCollection?>(null) }

    val collectionNamesByItemKey = remember(collections, collectionItems) {
        val mapById = collections.associate { it.id to it.name }
        collectionItems.groupBy { "${it.itemType}:${it.itemId}" }
            .mapValues { (_, rows) -> rows.mapNotNull { mapById[it.collectionId] } }
    }

    val filteredItems = remember(
        allItems,
        selectedTab,
        searchQuery,
        sortOption,
        activeCollectionFilterId,
        collectionItems,
    ) {
        val tabFiltered = when (selectedTab) {
            HighlightLibraryTab.AllHighlights -> allItems
            HighlightLibraryTab.Bookmarks -> allItems.filter { it.itemType == HighlightItemType.BOOKMARK }
            HighlightLibraryTab.Notes -> allItems.filter { it.itemType == HighlightItemType.NOTE }
            HighlightLibraryTab.Quotes -> allItems.filter { it.itemType == HighlightItemType.QUOTE }
            HighlightLibraryTab.SavedLoops -> allItems.filter { it.itemType == HighlightItemType.REPEAT_RANGE }
            HighlightLibraryTab.RecentlySaved -> allItems.sortedByDescending { it.createdAt }.take(40)
            HighlightLibraryTab.Collections -> {
                if (activeCollectionFilterId == null) {
                    allItems
                } else {
                    val allowed = collectionItems
                        .filter { it.collectionId == activeCollectionFilterId }
                        .map { "${it.itemType}:${it.itemId}" }
                        .toSet()
                    allItems.filter { it.compositeKey in allowed }
                }
            }
        }
        val queryFiltered = if (searchQuery.isBlank()) {
            tabFiltered
        } else {
            val q = searchQuery.trim().lowercase()
            tabFiltered.filter { item ->
                item.title.lowercase().contains(q) ||
                    item.body.lowercase().contains(q) ||
                    item.episodeTitle.lowercase().contains(q) ||
                    item.podcastTitle.lowercase().contains(q) ||
                    item.tags.any { it.lowercase().contains(q) } ||
                    (item.speaker?.lowercase()?.contains(q) == true)
            }
        }
        when (sortOption) {
            HighlightSortOption.DateCreated ->
                queryFiltered.sortedWith(compareByDescending<UnifiedHighlightItem> { it.isPinned }.thenByDescending { it.createdAt })
            HighlightSortOption.Timestamp ->
                queryFiltered.sortedWith(compareByDescending<UnifiedHighlightItem> { it.isPinned }.thenBy { it.startPositionMs })
            HighlightSortOption.Name ->
                queryFiltered.sortedWith(compareByDescending<UnifiedHighlightItem> { it.isPinned }.thenBy { it.title.lowercase() })
            HighlightSortOption.Podcast ->
                queryFiltered.sortedWith(compareBy<UnifiedHighlightItem> { it.podcastTitle.lowercase() }.thenBy { it.startPositionMs })
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 20.dp,
            end = 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "highlights-search-and-actions") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PodcastyTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search bookmarks, notes, quotes, tags, or episodes…",
                    size = PodcastyTextFieldSize.Small,
                    leadingSymbol = MaterialSymbols.Search,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HighlightLibraryTab.entries.forEach { tab ->
                        val count = when (tab) {
                            HighlightLibraryTab.AllHighlights -> allItems.size
                            HighlightLibraryTab.Bookmarks -> allItems.count { it.itemType == HighlightItemType.BOOKMARK }
                            HighlightLibraryTab.Notes -> allItems.count { it.itemType == HighlightItemType.NOTE }
                            HighlightLibraryTab.Quotes -> allItems.count { it.itemType == HighlightItemType.QUOTE }
                            HighlightLibraryTab.Collections -> collections.size
                            HighlightLibraryTab.SavedLoops -> allItems.count { it.itemType == HighlightItemType.REPEAT_RANGE }
                            HighlightLibraryTab.RecentlySaved -> minOf(allItems.size, 40)
                        }
                        SmallStepChip(
                            label = "${tab.label} ($count)",
                            selected = selectedTab == tab,
                        ) {
                            selectedTab = tab
                            if (tab != HighlightLibraryTab.Collections) {
                                activeCollectionFilterId = null
                            }
                        }
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Sort:",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                    )
                    HighlightSortOption.entries.forEach { opt ->
                        SmallStepChip(
                            label = opt.label,
                            selected = sortOption == opt,
                        ) {
                            sortOption = opt
                        }
                    }
                    SmallStepChip(
                        label = "Manage Collections",
                        selected = false,
                    ) {
                        itemToAssignToCollection = null
                        showCollectionsManager = true
                    }
                    SmallStepChip(
                        label = "Export (.md / .txt)",
                        selected = false,
                    ) {
                        exportInitialCollection = collections.firstOrNull { it.id == activeCollectionFilterId }
                        showExportSheet = true
                    }
                }
            }
        }

        if (selectedTab == HighlightLibraryTab.Collections) {
            item(key = "collections-grid-selector") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SmallStepChip(
                            label = "All Collections (${collections.size})",
                            selected = activeCollectionFilterId == null,
                        ) {
                            activeCollectionFilterId = null
                        }
                        collections.forEach { col ->
                            SmallStepChip(
                                label = "${col.name} (${col.itemCount})",
                                selected = activeCollectionFilterId == col.id,
                            ) {
                                activeCollectionFilterId = if (activeCollectionFilterId == col.id) null else col.id
                            }
                        }
                    }
                }
            }
        }

        if (filteredItems.isEmpty()) {
            item(key = "highlights-empty-state") {
                HeroCard(
                    symbol = MaterialSymbols.Star,
                    title = "No saved highlights yet",
                    description = "Bookmark timestamps, write personal notes, save favorite lyric or transcript quotes, or save A–B practice loops from the player's three-dot menu.",
                )
            }
        } else {
            items(filteredItems, key = { it.compositeKey }) { item ->
                val accentColor = parseHighlightColor(item.colorHex, colors.primary)
                val assignedCols = collectionNamesByItemKey[item.compositeKey].orEmpty()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.glassElevated)
                        .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) {
                            val loopEnd = if (item.itemType == HighlightItemType.REPEAT_RANGE) item.endPositionMs else null
                            onOpenItemAtTimestamp(item.episodeId, item.startPositionMs, loopEnd, item.title)
                        }
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val artPath = item.artworkAsset ?: episodesById[item.episodeId]?.artworkAsset
                        val artBitmap = rememberArtworkThumbnail(artPath)
                        if (artBitmap != null) {
                            Image(
                                bitmap = artBitmap,
                                contentDescription = item.episodeTitle,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(accentColor.copy(alpha = 0.22f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(accentColor),
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = buildString {
                                        append(item.itemType.displayName.uppercase())
                                        if (item.isPinned) append(" ★")
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = accentColor,
                                )
                                Text(
                                    text = "· ${formatShortDate(item.createdAt)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted,
                                )
                            }
                            Text(
                                text = item.episodeTitle.ifBlank { "Untitled Track" },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.podcastTitle.isNotBlank()) {
                                Text(
                                    text = item.podcastTitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        val timeText = if (item.endPositionMs != null && item.endPositionMs > item.startPositionMs) {
                            "${formatMillisecondTimestamp(item.startPositionMs)} – ${formatMillisecondTimestamp(item.endPositionMs)}"
                        } else {
                            formatMillisecondTimestamp(item.startPositionMs, includeMillis = true)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accentColor.copy(alpha = 0.20f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = timeText,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = accentColor,
                            )
                        }
                    }

                    Text(
                        text = if (item.itemType == HighlightItemType.QUOTE) "“${item.title}”" else item.title,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontStyle = if (item.itemType == HighlightItemType.QUOTE) FontStyle.Italic else FontStyle.Normal,
                        ),
                        color = colors.textMain,
                    )

                    if (item.body.isNotBlank()) {
                        Text(
                            text = item.body,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                        )
                    }

                    if (item.tags.isNotEmpty() || assignedCols.isNotEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            assignedCols.forEach { colName ->
                                Text(
                                    text = "[$colName]",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = colors.accentAmber,
                                )
                            }
                            item.tags.forEach { tag ->
                                Text(
                                    text = "#$tag",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.primary,
                                )
                            }
                        }
                    }

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SmallStepChip("Jump to Timestamp") {
                            onOpenItemAtTimestamp(item.episodeId, item.startPositionMs, null, null)
                        }
                        val loopEnd = item.endPositionMs?.takeIf { it > item.startPositionMs + MinAbRepeatDurationMs }
                            ?: (item.startPositionMs + 15_000L)
                        SmallStepChip("Loop A–B") {
                            onOpenItemAtTimestamp(item.episodeId, item.startPositionMs, loopEnd, item.title)
                        }
                        SmallStepChip("+ Collection") {
                            itemToAssignToCollection = item
                            showCollectionsManager = true
                        }
                        SmallStepChip("Share") {
                            val ep = episodesById[item.episodeId]
                            val payload = TimestampShareFormatter.formatUnifiedItemShare(item, ep)
                            onShareText(payload.subject, payload.body)
                        }
                        if (item.itemType == HighlightItemType.NOTE) {
                            SmallStepChip(if (item.isPinned) "Unpin" else "Pin") {
                                onTogglePinNote(item.id)
                            }
                            SmallStepChip("Duplicate") {
                                onDuplicateNote(item.id)
                            }
                        }
                        SmallStepChip("Delete") {
                            onDeleteItem(item.itemType, item.id)
                        }
                    }
                }
            }
        }
    }

    if (showCollectionsManager) {
        HighlightCollectionsSheet(
            collections = collections,
            collectionItems = collectionItems,
            targetItemToAssign = itemToAssignToCollection,
            onCreateOrUpdateCollection = onCreateOrUpdateCollection,
            onTogglePinCollection = onTogglePinCollection,
            onDeleteCollection = onDeleteCollection,
            onToggleItemInCollection = onToggleItemInCollection,
            onExportCollection = { col ->
                showCollectionsManager = false
                exportInitialCollection = col
                showExportSheet = true
            },
            onDismiss = {
                showCollectionsManager = false
                itemToAssignToCollection = null
            },
        )
    }

    if (showExportSheet) {
        ExportHighlightsSheet(
            episodeTitle = "Podcasty Library",
            episodeItems = filteredItems,
            allItems = allItems,
            collections = collections,
            collectionItems = collectionItems,
            initialCollection = exportInitialCollection,
            onSaveToDeviceFile = onSaveExportFile,
            onShareExportText = onShareText,
            onDismiss = {
                showExportSheet = false
                exportInitialCollection = null
            },
        )
    }
}
