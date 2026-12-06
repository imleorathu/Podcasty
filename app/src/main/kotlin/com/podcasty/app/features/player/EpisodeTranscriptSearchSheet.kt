/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.podcasty.app.domain.Episode
import com.podcasty.app.transcript.TranscriptDocument
import com.podcasty.app.transcript.TranscriptWordSearchEngine
import com.podcasty.app.transcript.TranscriptWordSearchMatch
import com.podcasty.app.transcript.TranscriptWordSearchResult
import com.podcasty.app.ui.components.MaterialSymbol
import com.podcasty.app.ui.components.MaterialSymbols
import com.podcasty.app.ui.components.PodcastyBottomSheet
import com.podcasty.app.ui.components.PodcastyPillButton
import com.podcasty.app.ui.components.PodcastyPillButtonVariant
import com.podcasty.app.ui.components.PodcastyTextField
import com.podcasty.app.ui.components.PodcastyTextFieldSize
import com.podcasty.app.ui.theme.LocalPodcastyColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-Text Spoken Word Search Bottom Sheet (Feature 4: Search Specific Words Inside Podcast Episodes).
 *
 * Supports:
 * - "Search Inside Episode" (current episode) and "Search All Episodes" (cross-episode spoken word search).
 * - Case-insensitive word and phrase search powered by SQLite FTS4 + incremental transcript indexing.
 * - Match count summary badge, timestamped snippet cards (`00:04:32`), and highlighted matched search terms.
 * - Recent transcript search history chips.
 * - Clear actionable empty state when an episode has no transcript yet (offering one-tap transcript import).
 * - Tapping any result seeks directly to the matching timestamp, opens the transcript viewer, highlights
 *   the matched line, and continues playback.
 */
@Composable
fun EpisodeTranscriptSearchSheet(
    searchEngine: TranscriptWordSearchEngine,
    currentEpisode: Episode?,
    activeDocument: TranscriptDocument?,
    initialSearchAllEpisodes: Boolean = false,
    initialQuery: String = "",
    searchHistory: List<String> = emptyList(),
    onRecordSearchHistory: (String) -> Unit = {},
    onClearSearchHistory: () -> Unit = {},
    onSelectMatch: (TranscriptWordSearchMatch) -> Unit,
    onImportTranscriptClick: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    val scope = rememberCoroutineScope()
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var searchAllEpisodes by remember(initialSearchAllEpisodes, currentEpisode) {
        mutableStateOf(initialSearchAllEpisodes || currentEpisode == null)
    }
    var isSearching by remember { mutableStateOf(false) }
    var searchResult by remember {
        mutableStateOf(
            TranscriptWordSearchResult(
                query = "",
                totalMatchCount = 0,
                episodeCount = 0,
                matches = emptyList(),
                episodeHasTranscript = true,
            ),
        )
    }

    LaunchedEffect(query, searchAllEpisodes, currentEpisode?.id, activeDocument) {
        val targetEpisodeId = if (searchAllEpisodes) null else currentEpisode?.id
        if (query.trim().isNotEmpty()) {
            delay(140L)
        }
        isSearching = true
        searchResult = searchEngine.search(
            query = query,
            episodeId = targetEpisodeId,
            currentEpisode = currentEpisode,
            activeDocument = activeDocument,
            limit = 300,
        )
        isSearching = false
    }

    PodcastyBottomSheet(
        title = {
            Column {
                Text(
                    text = if (searchAllEpisodes) "Search Spoken Words (All Episodes)" else "Search Inside Episode",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textMain,
                )
                if (!searchAllEpisodes && currentEpisode != null) {
                    Text(
                        text = currentEpisode.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Scope toggle: This Episode vs All Podcast Episodes
            if (currentEpisode != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        PodcastyPillButton(
                            label = "This Episode",
                            onClick = { searchAllEpisodes = false },
                            variant = if (!searchAllEpisodes) PodcastyPillButtonVariant.Primary else PodcastyPillButtonVariant.Secondary,
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        PodcastyPillButton(
                            label = "All Episodes",
                            onClick = { searchAllEpisodes = true },
                            variant = if (searchAllEpisodes) PodcastyPillButtonVariant.Primary else PodcastyPillButtonVariant.Secondary,
                        )
                    }
                }
            }

            // Search query input field
            PodcastyTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search spoken words or phrases (e.g., Artificial Intelligence)…",
                size = PodcastyTextFieldSize.Medium,
                modifier = Modifier.fillMaxWidth(),
            )

            // Search history quick chips when query is empty
            if (query.isBlank() && searchHistory.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Recent spoken-word searches",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textMuted,
                        )
                        Text(
                            text = "Clear",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.primary,
                            modifier = Modifier.clickable { onClearSearchHistory() },
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        searchHistory.forEach { term ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.card)
                                    .border(1.dp, colors.borderGlass, RoundedCornerShape(999.dp))
                                    .clickable { query = term }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = term,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textMain,
                                )
                            }
                        }
                    }
                }
            }

            // Missing transcript state when searching inside an episode without any transcript
            if (!searchAllEpisodes && !searchResult.episodeHasTranscript) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.card)
                        .border(1.dp, colors.borderGlass, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "No transcript available for this episode yet",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMain,
                    )
                    Text(
                        text = "Spoken-word search requires a synchronized transcript (SRT, VTT, LRC, TXT) or live AI caption history. Import a transcript file or play the episode with Live Captions enabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                    if (onImportTranscriptClick != null) {
                        PodcastyPillButton(
                            label = "Import Transcript (SRT / VTT / LRC / TXT)",
                            onClick = {
                                onDismiss()
                                onImportTranscriptClick()
                            },
                            variant = PodcastyPillButtonVariant.Primary,
                        )
                    }
                }
            } else if (isSearching) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Searching transcript index…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )
                }
            } else if (query.trim().isNotEmpty()) {
                // Match count summary bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val countLabel = if (searchAllEpisodes) {
                        "${searchResult.totalMatchCount} match${if (searchResult.totalMatchCount == 1) "" else "es"} across ${searchResult.episodeCount} episode${if (searchResult.episodeCount == 1) "" else "s"}"
                    } else {
                        "${searchResult.totalMatchCount} match${if (searchResult.totalMatchCount == 1) "" else "es"} in this episode"
                    }
                    Text(
                        text = countLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (searchResult.totalMatchCount > 0) colors.primary else colors.textMuted,
                    )
                }

                if (searchResult.matches.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.card)
                            .padding(16.dp),
                    ) {
                        Text(
                            text = "No spoken occurrences of “${query.trim()}” found.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(searchResult.matches, key = { it.segmentId }) { match ->
                            TranscriptWordSearchMatchCard(
                                match = match,
                                showEpisodeHeader = searchAllEpisodes || currentEpisode?.id != match.episodeId,
                                onClick = {
                                    scope.launch { onRecordSearchHistory(query.trim()) }
                                    onSelectMatch(match)
                                },
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = "Enter any word, phrase, or topic above to jump directly to the exact moment it is spoken.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
fun TranscriptWordSearchMatchCard(
    match: TranscriptWordSearchMatch,
    showEpisodeHeader: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalPodcastyColors.current
    val highlightedSnippet = remember(match.snippetText, match.matchedQuery, colors.primary) {
        buildHighlightedSnippet(
            snippet = match.snippetText,
            query = match.matchedQuery,
            highlightColor = colors.primary,
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .border(1.dp, colors.borderGlass, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.primary.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = match.formattedTimestamp,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.primary,
                    )
                }
                if (!match.speaker.isNullOrBlank()) {
                    Text(
                        text = match.speaker,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (showEpisodeHeader) {
                    Text(
                        text = match.episodeTitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MaterialSymbol(
                symbol = MaterialSymbols.PlayArrow,
                contentDescription = "Jump to timestamp",
                size = 18.dp,
                tint = colors.primary,
            )
        }

        Text(
            text = highlightedSnippet,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMain,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun buildHighlightedSnippet(
    snippet: String,
    query: String,
    highlightColor: androidx.compose.ui.graphics.Color,
) = buildAnnotatedString {
    append(snippet)
    val cleanQuery = query.trim()
    if (cleanQuery.isNotEmpty()) {
        var startIdx = 0
        while (startIdx < snippet.length) {
            val found = snippet.indexOf(cleanQuery, startIdx, ignoreCase = true)
            if (found < 0) break
            val end = (found + cleanQuery.length).coerceAtMost(snippet.length)
            addStyle(
                SpanStyle(
                    color = highlightColor,
                    fontWeight = FontWeight.Bold,
                    background = highlightColor.copy(alpha = 0.16f),
                ),
                start = found,
                end = end,
            )
            startIdx = end
        }
    }
}
