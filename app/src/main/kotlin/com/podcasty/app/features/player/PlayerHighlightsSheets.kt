/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.podcasty.app.database.HighlightCollectionItemEntity
import com.podcasty.app.domain.Episode
import com.podcasty.app.highlights.AbRepeatState
import com.podcasty.app.highlights.HighlightCollection
import com.podcasty.app.highlights.HighlightColorPreset
import com.podcasty.app.highlights.HighlightDocumentExporter
import com.podcasty.app.highlights.HighlightExportConfig
import com.podcasty.app.highlights.HighlightExportFormat
import com.podcasty.app.highlights.HighlightItemType
import com.podcasty.app.highlights.HighlightSortOption
import com.podcasty.app.highlights.MediaBookmark
import com.podcasty.app.highlights.MinAbRepeatDurationMs
import com.podcasty.app.highlights.RepeatRange
import com.podcasty.app.highlights.TimestampedNote
import com.podcasty.app.highlights.TranscriptQuote
import com.podcasty.app.highlights.UnifiedHighlightItem
import com.podcasty.app.highlights.formatMillisecondTimestamp
import com.podcasty.app.highlights.formatTagsCsv
import com.podcasty.app.highlights.generateDefaultBookmarkTitle
import com.podcasty.app.highlights.parseTagsCsv
import com.podcasty.app.highlights.toUnifiedItem
import com.podcasty.app.ui.components.ActionList
import com.podcasty.app.ui.components.ActionListContainerStyle
import com.podcasty.app.ui.components.ActionListDivider
import com.podcasty.app.ui.components.ActionListDividerStyle
import com.podcasty.app.ui.components.ActionListItem
import com.podcasty.app.ui.components.LabeledCard
import com.podcasty.app.ui.components.MaterialSymbol
import com.podcasty.app.ui.components.MaterialSymbols
import com.podcasty.app.ui.components.PodcastyBottomSheet
import com.podcasty.app.ui.components.PodcastyPillButton
import com.podcasty.app.ui.components.PodcastyPillButtonVariant
import com.podcasty.app.ui.components.PodcastyTextField
import com.podcasty.app.ui.components.PodcastyTextFieldSize
import com.podcasty.app.ui.components.TextHelper
import com.podcasty.app.ui.theme.LocalPodcastyColors
import kotlinx.coroutines.delay
import kotlin.math.abs

internal fun parseHighlightColor(hex: String, fallback: Color): Color = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrDefault(fallback)

@Composable
internal fun AddOrEditBookmarkSheet(
    episode: Episode,
    initialPositionMs: Long,
    existingBookmark: MediaBookmark? = null,
    onSave: (
        positionMs: Long,
        endPositionMs: Long?,
        title: String,
        description: String,
        tags: List<String>,
        colorHex: String,
        existingId: String?,
    ) -> Unit,
    onDelete: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    var positionMs by remember(existingBookmark, initialPositionMs) {
        mutableLongStateOf(existingBookmark?.positionMs ?: initialPositionMs.coerceAtLeast(0L))
    }
    var endPositionMs by remember(existingBookmark) {
        mutableStateOf(existingBookmark?.endPositionMs)
    }
    var title by remember(existingBookmark, positionMs) {
        mutableStateOf(existingBookmark?.title ?: generateDefaultBookmarkTitle(positionMs))
    }
    var description by remember(existingBookmark) {
        mutableStateOf(existingBookmark?.description.orEmpty())
    }
    var tagsInput by remember(existingBookmark) {
        mutableStateOf(existingBookmark?.tags?.let(::formatTagsCsv).orEmpty())
    }
    var colorHex by remember(existingBookmark) {
        mutableStateOf(existingBookmark?.colorHex ?: HighlightColorPreset.Crimson.hex)
    }

    PodcastyBottomSheet(
        title = {
            Text(
                text = if (existingBookmark == null) "Add Timestamp Bookmark" else "Edit Bookmark",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textMain,
            )
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "${episode.title} · ${formatMillisecondTimestamp(positionMs, includeMillis = true)}",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.primary,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmallStepChip("−1.0s") { positionMs = (positionMs - 1_000L).coerceAtLeast(0L) }
                SmallStepChip("−0.25s") { positionMs = (positionMs - 250L).coerceAtLeast(0L) }
                SmallStepChip("+0.25s") { positionMs += 250L }
                SmallStepChip("+1.0s") { positionMs += 1_000L }
                SmallStepChip(
                    label = if (endPositionMs == null) "+ Range End" else "End: ${formatMillisecondTimestamp(endPositionMs!!)}",
                    selected = endPositionMs != null,
                ) {
                    endPositionMs = if (endPositionMs == null) positionMs + 15_000L else null
                }
            }

            PodcastyTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = "Bookmark title",
                size = PodcastyTextFieldSize.Small,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                placeholder = { Text("Optional description or note…") },
                singleLine = false,
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )
            PodcastyTextField(
                value = tagsInput,
                onValueChange = { tagsInput = it },
                placeholder = "Tags (comma-separated, e.g. intro, key-idea, vocabulary)",
                size = PodcastyTextFieldSize.Small,
                modifier = Modifier.fillMaxWidth(),
            )

            HighlightColorSelectorRow(
                selectedHex = colorHex,
                onSelectHex = { colorHex = it },
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (existingBookmark != null && onDelete != null) {
                    PodcastyPillButton(
                        label = "Delete",
                        onClick = {
                            onDelete(existingBookmark.id)
                            onDismiss()
                        },
                        variant = PodcastyPillButtonVariant.Destructive,
                        modifier = Modifier.weight(1f),
                    )
                }
                PodcastyPillButton(
                    label = "Save Bookmark",
                    onClick = {
                        onSave(
                            positionMs,
                            endPositionMs,
                            title.trim().ifEmpty { generateDefaultBookmarkTitle(positionMs) },
                            description.trim(),
                            parseTagsCsv(tagsInput),
                            colorHex,
                            existingBookmark?.id,
                        )
                        onDismiss()
                    },
                    variant = PodcastyPillButtonVariant.Primary,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun AddOrEditTimestampedNoteSheet(
    episode: Episode,
    currentPositionMs: Long,
    existingNote: TimestampedNote? = null,
    initialDraft: TimestampedNote? = null,
    onSaveNote: (
        startPositionMs: Long,
        endPositionMs: Long?,
        title: String,
        content: String,
        tags: List<String>,
        category: String,
        colorHex: String,
        isPinned: Boolean,
        isDraft: Boolean,
        existingId: String?,
    ) -> Unit,
    onDiscardDraft: (() -> Unit)? = null,
    onDeleteNote: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    val seed = existingNote ?: initialDraft
    var startPosMs by remember(seed) {
        mutableLongStateOf(seed?.startPositionMs ?: currentPositionMs.coerceAtLeast(0L))
    }
    var endPosMs by remember(seed) {
        mutableStateOf(seed?.endPositionMs)
    }
    var title by remember(seed) {
        mutableStateOf(seed?.title ?: "Note at ${formatMillisecondTimestamp(startPosMs)}")
    }
    var content by remember(seed) {
        mutableStateOf(seed?.content.orEmpty())
    }
    var tagsInput by remember(seed) {
        mutableStateOf(seed?.tags?.let(::formatTagsCsv).orEmpty())
    }
    var category by remember(seed) {
        mutableStateOf(seed?.category.orEmpty())
    }
    var colorHex by remember(seed) {
        mutableStateOf(seed?.colorHex ?: HighlightColorPreset.Amber.hex)
    }
    var isPinned by remember(seed) {
        mutableStateOf(seed?.isPinned ?: false)
    }
    var draftSavedIndicator by remember { mutableStateOf(initialDraft != null) }

    // Automatic debounced draft saving while creating a new note so unfinished notes are never lost
    LaunchedEffect(title, content, tagsInput, category, colorHex, isPinned, startPosMs, endPosMs) {
        if (existingNote == null && content.isNotBlank()) {
            delay(450L)
            onSaveNote(
                startPosMs,
                endPosMs,
                title,
                content,
                parseTagsCsv(tagsInput),
                category,
                colorHex,
                isPinned,
                true, // isDraft = true
                initialDraft?.id,
            )
            draftSavedIndicator = true
        }
    }

    PodcastyBottomSheet(
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (existingNote == null) "Timestamped Personal Note" else "Edit Personal Note",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textMain,
                )
                if (draftSavedIndicator && existingNote == null) {
                    Text(
                        text = "· Draft saved",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.success,
                    )
                }
            }
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "${episode.title} · ${episode.podcastTitle}",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallStepChip(
                    label = "Start: ${formatMillisecondTimestamp(startPosMs)}",
                    selected = true,
                ) {
                    startPosMs = currentPositionMs.coerceAtLeast(0L)
                }
                SmallStepChip(
                    label = if (endPosMs != null) {
                        "End: ${formatMillisecondTimestamp(endPosMs!!)}"
                    } else {
                        "+ Set End (${formatMillisecondTimestamp(currentPositionMs)})"
                    },
                    selected = endPosMs != null,
                ) {
                    endPosMs = if (endPosMs == null) {
                        maxOf(startPosMs + 5_000L, currentPositionMs)
                    } else {
                        null
                    }
                }
                SmallStepChip(
                    label = if (isPinned) "Pinned ★" else "Pin Note",
                    selected = isPinned,
                ) {
                    isPinned = !isPinned
                }
            }

            PodcastyTextField(
                value = title,
                onValueChange = { title = it },
                placeholder = "Note title",
                size = PodcastyTextFieldSize.Small,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                placeholder = {
                    Text("Write your timestamped note (supports English, Tamil, Sinhala, Unicode & long-form study notes)…")
                },
                singleLine = false,
                minLines = 5,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    PodcastyTextField(
                        value = category,
                        onValueChange = { category = it },
                        placeholder = "Category (e.g. Study, Idea)",
                        size = PodcastyTextFieldSize.Small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box(Modifier.weight(1f)) {
                    PodcastyTextField(
                        value = tagsInput,
                        onValueChange = { tagsInput = it },
                        placeholder = "Tags (comma-separated)",
                        size = PodcastyTextFieldSize.Small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            HighlightColorSelectorRow(
                selectedHex = colorHex,
                onSelectHex = { colorHex = it },
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (existingNote != null && onDeleteNote != null) {
                    PodcastyPillButton(
                        label = "Delete",
                        onClick = {
                            onDeleteNote(existingNote.id)
                            onDismiss()
                        },
                        variant = PodcastyPillButtonVariant.Destructive,
                        modifier = Modifier.weight(1f),
                    )
                } else if (initialDraft != null && onDiscardDraft != null) {
                    PodcastyPillButton(
                        label = "Discard Draft",
                        onClick = {
                            onDiscardDraft()
                            onDismiss()
                        },
                        variant = PodcastyPillButtonVariant.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                PodcastyPillButton(
                    label = "Save Note",
                    onClick = {
                        onSaveNote(
                            startPosMs,
                            endPosMs,
                            title.trim().ifEmpty { "Note at ${formatMillisecondTimestamp(startPosMs)}" },
                            content.trim(),
                            parseTagsCsv(tagsInput),
                            category.trim(),
                            colorHex,
                            isPinned,
                            false, // finalized
                            existingNote?.id,
                        )
                        onDismiss()
                    },
                    variant = PodcastyPillButtonVariant.Primary,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * Interactive A–B Repeat controller bottom sheet (Section 6) with:
 * - Set Point A / Set Point B from current playback position
 * - Draggable timeline A–B range handles
 * - Fine -1s / -0.25s / +0.25s / +1s timestamp nudging
 * - Finite or infinite repetition count
 * - Configurable delay between repetitions
 * - Speed selector during repetition
 * - Saving & activating saved repeat ranges and bookmark ranges
 */
@Composable
internal fun AbRepeatControllerSheet(
    episode: Episode,
    currentPositionMs: Long,
    durationMs: Long,
    playbackSpeed: Float,
    abRepeatState: AbRepeatState,
    savedRepeatRanges: List<RepeatRange>,
    bookmarks: List<MediaBookmark>,
    onSetPointA: (Long?) -> Unit,
    onSetPointB: (Long?) -> Unit,
    onConfigureLoop: (
        startMs: Long,
        endMs: Long,
        label: String,
        repeatCountTarget: Int,
        loopDelayMs: Long,
        speed: Float?,
        seekToStart: Boolean,
    ) -> Unit,
    onUpdateLoopSettings: (repeatCountTarget: Int?, loopDelayMs: Long?, enabled: Boolean?) -> Unit,
    onPlaybackSpeedSelected: (Float) -> Unit,
    onSaveLoopRange: (startMs: Long, endMs: Long, label: String, repeatCount: Int, delayMs: Long, speed: Float) -> Unit,
    onDeleteSavedLoop: (String) -> Unit,
    onClearLoop: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    val safeDuration = maxOf(durationMs, episode.durationMs, currentPositionMs + 10_000L, 10_000L)
    val activeA = abRepeatState.pointAMs ?: currentPositionMs.coerceAtLeast(0L)
    val activeB = abRepeatState.pointBMs ?: (activeA + 15_000L).coerceAtMost(safeDuration)
    var customLabel by remember(abRepeatState.label) {
        mutableStateOf(abRepeatState.label)
    }

    PodcastyBottomSheet(
        title = {
            Text(
                text = "A–B Repeat & Loop Practice",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textMain,
            )
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Active status banner
            LabeledCard(label = "Active Loop Status") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (abRepeatState.isActiveLoop) "A–B Repeat Active" else "A–B Repeat Inactive",
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                color = if (abRepeatState.isActiveLoop) colors.accentAmber else colors.textMain,
                            )
                            Text(
                                text = abRepeatState.statusSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Switch(
                            checked = abRepeatState.isActiveLoop,
                            onCheckedChange = { enabled ->
                                if (enabled && (abRepeatState.pointAMs == null || abRepeatState.pointBMs == null)) {
                                    onConfigureLoop(
                                        activeA,
                                        maxOf(activeA + MinAbRepeatDurationMs, activeB),
                                        customLabel,
                                        abRepeatState.repeatCountTarget,
                                        abRepeatState.loopDelayMs,
                                        null,
                                        false,
                                    )
                                } else {
                                    onUpdateLoopSettings(null, null, enabled)
                                }
                            },
                        )
                    }

                    // Draggable Dual-Handle A-B Range Bar
                    AbDraggableRangeBar(
                        pointAMs = activeA,
                        pointBMs = maxOf(activeA + MinAbRepeatDurationMs, activeB),
                        currentPositionMs = currentPositionMs,
                        durationMs = safeDuration,
                        onRangeChanged = { newA, newB ->
                            onConfigureLoop(
                                newA,
                                newB,
                                customLabel,
                                abRepeatState.repeatCountTarget,
                                abRepeatState.loopDelayMs,
                                null,
                                false,
                            )
                        },
                    )

                    // Quick Set A / Set B / Reset buttons
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PodcastyPillButton(
                            label = "Set A (${formatMillisecondTimestamp(currentPositionMs)})",
                            onClick = { onSetPointA(currentPositionMs) },
                            variant = PodcastyPillButtonVariant.Primary,
                            modifier = Modifier.weight(1f),
                        )
                        PodcastyPillButton(
                            label = "Set B (${formatMillisecondTimestamp(currentPositionMs)})",
                            onClick = { onSetPointB(currentPositionMs) },
                            variant = PodcastyPillButtonVariant.Primary,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Fine adjustment controls for Point A and Point B
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Point A: ${formatMillisecondTimestamp(activeA, includeMillis = true)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallStepChip("−1s") {
                                val nextA = (activeA - 1_000L).coerceAtLeast(0L)
                                onConfigureLoop(nextA, maxOf(nextA + MinAbRepeatDurationMs, activeB), customLabel, abRepeatState.repeatCountTarget, abRepeatState.loopDelayMs, null, false)
                            }
                            SmallStepChip("−0.25s") {
                                val nextA = (activeA - 250L).coerceAtLeast(0L)
                                onConfigureLoop(nextA, maxOf(nextA + MinAbRepeatDurationMs, activeB), customLabel, abRepeatState.repeatCountTarget, abRepeatState.loopDelayMs, null, false)
                            }
                            SmallStepChip("+0.25s") {
                                val nextA = (activeA + 250L).coerceAtMost((activeB - MinAbRepeatDurationMs).coerceAtLeast(0L))
                                onConfigureLoop(nextA, maxOf(nextA + MinAbRepeatDurationMs, activeB), customLabel, abRepeatState.repeatCountTarget, abRepeatState.loopDelayMs, null, false)
                            }
                            SmallStepChip("+1s") {
                                val nextA = (activeA + 1_000L).coerceAtMost((activeB - MinAbRepeatDurationMs).coerceAtLeast(0L))
                                onConfigureLoop(nextA, maxOf(nextA + MinAbRepeatDurationMs, activeB), customLabel, abRepeatState.repeatCountTarget, abRepeatState.loopDelayMs, null, false)
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Point B: ${formatMillisecondTimestamp(activeB, includeMillis = true)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallStepChip("−1s") {
                                val nextB = (activeB - 1_000L).coerceAtLeast(activeA + MinAbRepeatDurationMs)
                                onConfigureLoop(activeA, nextB, customLabel, abRepeatState.repeatCountTarget, abRepeatState.loopDelayMs, null, false)
                            }
                            SmallStepChip("−0.25s") {
                                val nextB = (activeB - 250L).coerceAtLeast(activeA + MinAbRepeatDurationMs)
                                onConfigureLoop(activeA, nextB, customLabel, abRepeatState.repeatCountTarget, abRepeatState.loopDelayMs, null, false)
                            }
                            SmallStepChip("+0.25s") {
                                val nextB = (activeB + 250L).coerceAtMost(safeDuration)
                                onConfigureLoop(activeA, nextB, customLabel, abRepeatState.repeatCountTarget, abRepeatState.loopDelayMs, null, false)
                            }
                            SmallStepChip("+1s") {
                                val nextB = (activeB + 1_000L).coerceAtMost(safeDuration)
                                onConfigureLoop(activeA, nextB, customLabel, abRepeatState.repeatCountTarget, abRepeatState.loopDelayMs, null, false)
                            }
                        }
                    }
                }
            }

            // Repetition count, loop delay, and speed controls
            LabeledCard(label = "Repetition Count, Delay & Speed") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Repetition Count",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMain,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(0 to "∞", 2 to "2×", 3 to "3×", 5 to "5×", 10 to "10×", 20 to "20×").forEach { (count, label) ->
                            SmallStepChip(
                                label = label,
                                selected = abRepeatState.repeatCountTarget == count,
                                modifier = Modifier.weight(1f),
                            ) {
                                onUpdateLoopSettings(count, null, null)
                            }
                        }
                    }

                    Text(
                        text = "Pause Delay Between Loops",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMain,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(0L to "0s", 500L to "0.5s", 1_000L to "1s", 2_000L to "2s", 3_000L to "3s", 5_000L to "5s").forEach { (ms, label) ->
                            SmallStepChip(
                                label = label,
                                selected = abRepeatState.loopDelayMs == ms,
                                modifier = Modifier.weight(1f),
                            ) {
                                onUpdateLoopSettings(null, ms, null)
                            }
                        }
                    }

                    Text(
                        text = "Practice Playback Speed (${playbackSpeed}×)",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMain,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                            SmallStepChip(
                                label = "${spd}×",
                                selected = abs(playbackSpeed - spd) < 0.03f,
                                modifier = Modifier.weight(1f),
                            ) {
                                onPlaybackSpeedSelected(spd)
                            }
                        }
                    }
                }
            }

            // Save Loop Range & Saved Loops
            LabeledCard(label = "Save & Load Repeat Ranges") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PodcastyTextField(
                        value = customLabel,
                        onValueChange = { customLabel = it },
                        placeholder = "Loop name (e.g. Chorus, Pronunciation Drill 1)",
                        size = PodcastyTextFieldSize.Small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PodcastyPillButton(
                            label = "Save Loop Range",
                            onClick = {
                                val validB = maxOf(activeA + MinAbRepeatDurationMs, activeB)
                                onSaveLoopRange(
                                    activeA,
                                    validB,
                                    customLabel.ifBlank {
                                        "Loop ${formatMillisecondTimestamp(activeA)} – ${formatMillisecondTimestamp(validB)}"
                                    },
                                    abRepeatState.repeatCountTarget,
                                    abRepeatState.loopDelayMs,
                                    playbackSpeed,
                                )
                            },
                            variant = PodcastyPillButtonVariant.Primary,
                            modifier = Modifier.weight(1f),
                        )
                        PodcastyPillButton(
                            label = "Reset A–B",
                            onClick = onClearLoop,
                            variant = PodcastyPillButtonVariant.Secondary,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (savedRepeatRanges.isNotEmpty()) {
                        ActionListDivider(style = ActionListDividerStyle.FullWidth)
                        Text(
                            text = "Saved Loops for This Track (${savedRepeatRanges.size})",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.textMuted,
                        )
                        savedRepeatRanges.forEach { loop ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.glassElevated)
                                    .clickable {
                                        onConfigureLoop(
                                            loop.startPositionMs,
                                            loop.endPositionMs,
                                            loop.label,
                                            loop.repeatCountTarget,
                                            loop.loopDelayMs,
                                            loop.playbackSpeed,
                                            true,
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = loop.label,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textMain,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${formatMillisecondTimestamp(loop.startPositionMs)} – ${formatMillisecondTimestamp(loop.endPositionMs)} · ${loop.playbackSpeed}×",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted,
                                    )
                                }
                                SmallStepChip("Delete") { onDeleteSavedLoop(loop.id) }
                            }
                        }
                    }

                    val rangedBookmarks = remember(bookmarks) {
                        bookmarks.filter { it.endPositionMs != null && it.endPositionMs > it.positionMs + MinAbRepeatDurationMs }
                    }
                    if (rangedBookmarks.isNotEmpty()) {
                        ActionListDivider(style = ActionListDividerStyle.FullWidth)
                        Text(
                            text = "Repeat a Saved Bookmark Range",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.textMuted,
                        )
                        rangedBookmarks.forEach { bm ->
                            val endMs = bm.endPositionMs ?: return@forEach
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.glassElevated)
                                    .clickable {
                                        onConfigureLoop(bm.positionMs, endMs, bm.title, 0, 0L, null, true)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${bm.title} (${formatMillisecondTimestamp(bm.positionMs)} – ${formatMillisecondTimestamp(endMs)})",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Loop",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = colors.primary,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun AbDraggableRangeBar(
    pointAMs: Long,
    pointBMs: Long,
    currentPositionMs: Long,
    durationMs: Long,
    onRangeChanged: (Long, Long) -> Unit,
) {
    val colors = LocalPodcastyColors.current
    val safeDur = durationMs.coerceAtLeast(1_000L).toFloat()
    var draggingHandle by remember { mutableIntStateOf(0) } // 0 = none, 1 = A, 2 = B

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .semantics { contentDescription = "A to B loop range selector" }
            .pointerInput(safeDur, pointAMs, pointBMs) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val aX = (pointAMs / safeDur) * w
                        val bX = (pointBMs / safeDur) * w
                        draggingHandle = if (abs(offset.x - aX) <= abs(offset.x - bX)) 1 else 2
                    },
                    onDragEnd = { draggingHandle = 0 },
                    onDragCancel = { draggingHandle = 0 },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val frac = (change.position.x / w).coerceIn(0f, 1f)
                        val posMs = (frac * safeDur).toLong()
                        if (draggingHandle == 1) {
                            val newA = posMs.coerceIn(0L, (pointBMs - MinAbRepeatDurationMs).coerceAtLeast(0L))
                            onRangeChanged(newA, pointBMs)
                        } else if (draggingHandle == 2) {
                            val newB = posMs.coerceIn(pointAMs + MinAbRepeatDurationMs, durationMs.coerceAtLeast(pointAMs + MinAbRepeatDurationMs))
                            onRangeChanged(pointAMs, newB)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val w = size.width
            val h = size.height
            val trackH = 8.dp.toPx()
            val trackTop = (h - trackH) / 2f
            drawRoundRect(
                color = colors.sliderInactive,
                topLeft = Offset(0f, trackTop),
                size = Size(w, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )
            val aFrac = (pointAMs / safeDur).coerceIn(0f, 1f)
            val bFrac = (pointBMs / safeDur).coerceIn(aFrac, 1f)
            val aX = w * aFrac
            val bX = w * bFrac
            drawRoundRect(
                color = colors.accentAmber.copy(alpha = 0.65f),
                topLeft = Offset(aX, trackTop),
                size = Size((bX - aX).coerceAtLeast(4f), trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )
            // Current playhead indicator
            val curX = w * (currentPositionMs / safeDur).coerceIn(0f, 1f)
            drawCircle(
                color = colors.onPrimary,
                radius = 4.dp.toPx(),
                center = Offset(curX, h / 2f),
            )
            // Handle A & Handle B
            val handleR = 9.dp.toPx()
            drawCircle(color = colors.accentAmber, radius = handleR, center = Offset(aX, h / 2f))
            drawCircle(color = colors.primary, radius = handleR, center = Offset(bX, h / 2f))
        }
    }
}

/**
 * Episode Bookmarks, Notes, Saved Quotes & Loops browser sheet accessible from the player's
 * three-dot menu (Sections 3, 4, 5, 6, 7 & 10).
 */
@Composable
internal fun EpisodeHighlightsBrowserSheet(
    episode: Episode,
    initialFilterType: HighlightItemType? = null,
    bookmarks: List<MediaBookmark>,
    notes: List<TimestampedNote>,
    quotes: List<TranscriptQuote>,
    repeatRanges: List<RepeatRange>,
    onSeekTo: (Long, TranscriptQuote?) -> Unit,
    onAddBookmarkClick: () -> Unit,
    onEditBookmark: (MediaBookmark) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onAddNoteClick: () -> Unit,
    onEditNote: (TimestampedNote) -> Unit,
    onDuplicateNote: (String) -> Unit,
    onTogglePinNote: (String) -> Unit,
    onDeleteNote: (String) -> Unit,
    onDeleteQuote: (String) -> Unit,
    onStartAbLoop: (Long, Long, String) -> Unit,
    onDeleteRepeatRange: (String) -> Unit,
    onAddToCollection: (UnifiedHighlightItem) -> Unit,
    onShareItem: (UnifiedHighlightItem) -> Unit,
    onOpenExportSheet: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    var selectedType by remember(initialFilterType) { mutableStateOf(initialFilterType) }
    var searchQuery by remember { mutableStateOf("") }
    var sortOption by remember { mutableStateOf(HighlightSortOption.Timestamp) }

    val allItems = remember(bookmarks, notes, quotes, repeatRanges, selectedType, searchQuery, sortOption) {
        val base = buildList {
            if (selectedType == null || selectedType == HighlightItemType.BOOKMARK) {
                bookmarks.forEach { add(it.toUnifiedItem()) }
            }
            if (selectedType == null || selectedType == HighlightItemType.NOTE) {
                notes.forEach { add(it.toUnifiedItem()) }
            }
            if (selectedType == null || selectedType == HighlightItemType.QUOTE) {
                quotes.forEach { add(it.toUnifiedItem()) }
            }
            if (selectedType == null || selectedType == HighlightItemType.REPEAT_RANGE) {
                repeatRanges.forEach { add(it.toUnifiedItem()) }
            }
        }
        val filtered = if (searchQuery.isBlank()) {
            base
        } else {
            val q = searchQuery.trim().lowercase()
            base.filter { item ->
                item.title.lowercase().contains(q) ||
                    item.body.lowercase().contains(q) ||
                    item.tags.any { it.lowercase().contains(q) } ||
                    (item.speaker?.lowercase()?.contains(q) == true)
            }
        }
        when (sortOption) {
            HighlightSortOption.Timestamp -> filtered.sortedWith(compareByDescending<UnifiedHighlightItem> { it.isPinned }.thenBy { it.startPositionMs })
            HighlightSortOption.DateCreated -> filtered.sortedWith(compareByDescending<UnifiedHighlightItem> { it.isPinned }.thenByDescending { it.createdAt })
            HighlightSortOption.Name -> filtered.sortedWith(compareByDescending<UnifiedHighlightItem> { it.isPinned }.thenBy { it.title.lowercase() })
            HighlightSortOption.Podcast -> filtered.sortedBy { it.podcastTitle.lowercase() }
        }
    }

    PodcastyBottomSheet(
        title = {
            Text(
                text = when (selectedType) {
                    HighlightItemType.BOOKMARK -> "Bookmarks (${bookmarks.size})"
                    HighlightItemType.NOTE -> "Personal Notes (${notes.size})"
                    HighlightItemType.QUOTE -> "Saved Quotes (${quotes.size})"
                    HighlightItemType.REPEAT_RANGE -> "Saved A–B Loops (${repeatRanges.size})"
                    null -> "Bookmarks, Notes & Quotes (${bookmarks.size + notes.size + quotes.size + repeatRanges.size})"
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textMain,
            )
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Quick actions row
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmallStepChip("+ Bookmark", selected = true, modifier = Modifier.weight(1f)) {
                    onAddBookmarkClick()
                }
                SmallStepChip("+ Note", selected = true, modifier = Modifier.weight(1f)) {
                    onAddNoteClick()
                }
                SmallStepChip("Export (.md/.txt)", selected = false, modifier = Modifier.weight(1f)) {
                    onOpenExportSheet()
                }
            }

            // Category filter tabs
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SmallStepChip("All (${bookmarks.size + notes.size + quotes.size + repeatRanges.size})", selected = selectedType == null) {
                    selectedType = null
                }
                SmallStepChip("Bookmarks (${bookmarks.size})", selected = selectedType == HighlightItemType.BOOKMARK) {
                    selectedType = HighlightItemType.BOOKMARK
                }
                SmallStepChip("Notes (${notes.size})", selected = selectedType == HighlightItemType.NOTE) {
                    selectedType = HighlightItemType.NOTE
                }
                SmallStepChip("Quotes (${quotes.size})", selected = selectedType == HighlightItemType.QUOTE) {
                    selectedType = HighlightItemType.QUOTE
                }
                SmallStepChip("A–B Loops (${repeatRanges.size})", selected = selectedType == HighlightItemType.REPEAT_RANGE) {
                    selectedType = HighlightItemType.REPEAT_RANGE
                }
            }

            // Search & Sort row
            PodcastyTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search bookmarks, notes, quotes, or tags…",
                size = PodcastyTextFieldSize.Small,
                leadingSymbol = MaterialSymbols.Search,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Sort:",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                )
                listOf(
                    HighlightSortOption.Timestamp,
                    HighlightSortOption.DateCreated,
                    HighlightSortOption.Name,
                ).forEach { opt ->
                    SmallStepChip(opt.label, selected = sortOption == opt) { sortOption = opt }
                }
            }

            if (allItems.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No saved highlights match this view yet. Tap '+ Bookmark', '+ Note', or long-press any lyric/transcript line to save a quote.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                    )
                }
            } else {
                allItems.forEach { item ->
                    val accentColor = parseHighlightColor(item.colorHex, colors.primary)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.glassElevated)
                            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .clickable {
                                onSeekTo(item.startPositionMs, item.quote)
                                onDismiss()
                            }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(accentColor),
                                )
                                Text(
                                    text = buildString {
                                        append(item.itemType.displayName)
                                        if (item.isPinned) append(" ★")
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = accentColor,
                                )
                            }
                            val timeBadge = if (item.endPositionMs != null && item.endPositionMs > item.startPositionMs) {
                                "${formatMillisecondTimestamp(item.startPositionMs)} – ${formatMillisecondTimestamp(item.endPositionMs)}"
                            } else {
                                formatMillisecondTimestamp(item.startPositionMs, includeMillis = true)
                            }
                            Text(
                                text = timeBadge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = colors.onPrimary,
                            )
                        }

                        Text(
                            text = if (item.itemType == HighlightItemType.QUOTE) "“${item.title}”" else item.title,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontStyle = if (item.itemType == HighlightItemType.QUOTE) FontStyle.Italic else FontStyle.Normal,
                            ),
                            color = colors.textMain,
                        )
                        if (item.body.isNotBlank()) {
                            Text(
                                text = item.body,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        if (item.tags.isNotEmpty()) {
                            Text(
                                text = item.tags.joinToString(" ") { "#$it" },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.primary,
                            )
                        }

                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SmallStepChip("Seek") {
                                onSeekTo(item.startPositionMs, item.quote)
                                onDismiss()
                            }
                            val loopEnd = item.endPositionMs?.takeIf { it > item.startPositionMs + MinAbRepeatDurationMs }
                                ?: (item.startPositionMs + 15_000L)
                            SmallStepChip("Loop A–B") {
                                onStartAbLoop(item.startPositionMs, loopEnd, item.title)
                                onDismiss()
                            }
                            SmallStepChip("+ Collection") { onAddToCollection(item) }
                            SmallStepChip("Share") { onShareItem(item) }
                            when (item.itemType) {
                                HighlightItemType.BOOKMARK -> {
                                    item.bookmark?.let { bm ->
                                        SmallStepChip("Edit") { onEditBookmark(bm) }
                                    }
                                    SmallStepChip("Delete") { onDeleteBookmark(item.id) }
                                }
                                HighlightItemType.NOTE -> {
                                    item.note?.let { n ->
                                        SmallStepChip(if (n.isPinned) "Unpin" else "Pin") { onTogglePinNote(n.id) }
                                        SmallStepChip("Edit") { onEditNote(n) }
                                        SmallStepChip("Duplicate") { onDuplicateNote(n.id) }
                                    }
                                    SmallStepChip("Delete") { onDeleteNote(item.id) }
                                }
                                HighlightItemType.QUOTE -> {
                                    SmallStepChip("Delete") { onDeleteQuote(item.id) }
                                }
                                HighlightItemType.REPEAT_RANGE -> {
                                    SmallStepChip("Delete") { onDeleteRepeatRange(item.id) }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * Smart Highlight Collections Manager & Item Membership Picker Bottom Sheet (Section 8).
 */
@Composable
internal fun HighlightCollectionsSheet(
    collections: List<HighlightCollection>,
    collectionItems: List<HighlightCollectionItemEntity>,
    targetItemToAssign: UnifiedHighlightItem? = null,
    onCreateOrUpdateCollection: (name: String, description: String, colorHex: String, existingId: String?) -> Unit,
    onTogglePinCollection: (String) -> Unit,
    onDeleteCollection: (String) -> Unit,
    onToggleItemInCollection: (collectionId: String, itemType: HighlightItemType, itemId: String, add: Boolean) -> Unit,
    onExportCollection: (HighlightCollection) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    var showCreateForm by remember { mutableStateOf(false) }
    var editingCollection by remember { mutableStateOf<HighlightCollection?>(null) }
    var newName by remember { mutableStateOf("") }
    var newDesc by remember { mutableStateOf("") }
    var newColorHex by remember { mutableStateOf(HighlightColorPreset.Crimson.hex) }

    PodcastyBottomSheet(
        title = {
            Text(
                text = if (targetItemToAssign != null) {
                    "Add to Highlight Collection"
                } else {
                    "Smart Highlight Collections (${collections.size})"
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textMain,
            )
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (targetItemToAssign != null) {
                Text(
                    text = "Assign “${targetItemToAssign.title}” (${formatMillisecondTimestamp(targetItemToAssign.startPositionMs)}) to one or more collections:",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }

            if (showCreateForm || editingCollection != null) {
                LabeledCard(label = if (editingCollection == null) "New Highlight Collection" else "Edit Collection") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PodcastyTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            placeholder = "Collection name (e.g. AI Research, Exam Prep)",
                            size = PodcastyTextFieldSize.Small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PodcastyTextField(
                            value = newDesc,
                            onValueChange = { newDesc = it },
                            placeholder = "Optional description",
                            size = PodcastyTextFieldSize.Small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        HighlightColorSelectorRow(
                            selectedHex = newColorHex,
                            onSelectHex = { newColorHex = it },
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PodcastyPillButton(
                                label = "Cancel",
                                onClick = {
                                    showCreateForm = false
                                    editingCollection = null
                                },
                                variant = PodcastyPillButtonVariant.Secondary,
                                modifier = Modifier.weight(1f),
                            )
                            PodcastyPillButton(
                                label = "Save Collection",
                                onClick = {
                                    if (newName.isNotBlank()) {
                                        onCreateOrUpdateCollection(
                                            newName.trim(),
                                            newDesc.trim(),
                                            newColorHex,
                                            editingCollection?.id,
                                        )
                                        newName = ""
                                        newDesc = ""
                                        showCreateForm = false
                                        editingCollection = null
                                    }
                                },
                                variant = PodcastyPillButtonVariant.Primary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            } else {
                PodcastyPillButton(
                    label = "+ Create Custom Highlight Collection",
                    onClick = {
                        newName = ""
                        newDesc = ""
                        newColorHex = HighlightColorPreset.Crimson.hex
                        showCreateForm = true
                    },
                    variant = PodcastyPillButtonVariant.Secondary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            collections.forEach { col ->
                val colColor = parseHighlightColor(col.colorHex, colors.primary)
                val isAssigned = targetItemToAssign != null && collectionItems.any {
                    it.collectionId == col.id &&
                        it.itemType == targetItemToAssign.itemType.id &&
                        it.itemId == targetItemToAssign.id
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.glassElevated)
                        .border(
                            width = 1.dp,
                            color = if (isAssigned) colColor else colors.borderGlass,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable {
                            if (targetItemToAssign != null) {
                                onToggleItemInCollection(
                                    col.id,
                                    targetItemToAssign.itemType,
                                    targetItemToAssign.id,
                                    !isAssigned,
                                )
                            }
                        }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(colColor),
                            )
                            Column {
                                Text(
                                    text = buildString {
                                        append(col.name)
                                        if (col.isPinned) append(" ★")
                                    },
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = colors.textMain,
                                )
                                if (col.description.isNotBlank()) {
                                    Text(
                                        text = col.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (targetItemToAssign != null) {
                                if (isAssigned) "Added ✓" else "+ Add"
                            } else {
                                "${col.itemCount} items"
                            },
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (isAssigned) colors.success else colColor,
                        )
                    }
                    if (targetItemToAssign == null) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SmallStepChip(if (col.isPinned) "Unpin" else "Pin") { onTogglePinCollection(col.id) }
                            SmallStepChip("Rename / Edit") {
                                editingCollection = col
                                newName = col.name
                                newDesc = col.description
                                newColorHex = col.colorHex
                            }
                            SmallStepChip("Export") { onExportCollection(col) }
                            SmallStepChip("Delete") { onDeleteCollection(col.id) }
                        }
                    }
                }
            }
            TextHelper(
                text = "Deleting a collection never deletes your original saved bookmarks, notes, quotes, or A–B loops.",
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * Offline UTF-8 Markdown (.md) & Plain Text (.txt) Export Bottom Sheet (Section 9).
 */
@Composable
internal fun ExportHighlightsSheet(
    episodeTitle: String,
    episodeItems: List<UnifiedHighlightItem>,
    allItems: List<UnifiedHighlightItem>,
    collections: List<HighlightCollection>,
    collectionItems: List<HighlightCollectionItemEntity>,
    initialCollection: HighlightCollection? = null,
    onSaveToDeviceFile: (fileName: String, mimeType: String, content: String) -> Unit,
    onShareExportText: (title: String, content: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    var format by remember { mutableStateOf(HighlightExportFormat.Markdown) }
    // 0 = current episode, 1 = all highlights, 2 = collection
    var scopeMode by remember(initialCollection, episodeItems.size) {
        mutableIntStateOf(
            when {
                initialCollection != null -> 2
                episodeItems.isNotEmpty() -> 0
                else -> 1
            },
        )
    }
    var selectedCollectionId by remember(initialCollection, collections) {
        mutableStateOf(initialCollection?.id ?: collections.firstOrNull()?.id.orEmpty())
    }
    var config by remember { mutableStateOf(HighlightExportConfig()) }

    val collectionsByItemKey = remember(collections, collectionItems) {
        val colNameById = collections.associate { it.id to it.name }
        collectionItems.groupBy { "${it.itemType}:${it.itemId}" }
            .mapValues { (_, list) -> list.mapNotNull { colNameById[it.collectionId] } }
    }

    val targetItems = remember(scopeMode, episodeItems, allItems, selectedCollectionId, collectionItems) {
        when (scopeMode) {
            0 -> episodeItems
            2 -> {
                val allowedKeys = collectionItems
                    .filter { it.collectionId == selectedCollectionId }
                    .map { "${it.itemType}:${it.itemId}" }
                    .toSet()
                allItems.filter { it.compositeKey in allowedKeys }
            }
            else -> allItems
        }
    }

    val docTitle = when (scopeMode) {
        0 -> "$episodeTitle — Highlights & Notes"
        2 -> "${collections.firstOrNull { it.id == selectedCollectionId }?.name ?: "Collection"} — Highlights"
        else -> "Podcasty — All Saved Bookmarks, Notes & Quotes"
    }

    PodcastyBottomSheet(
        title = {
            Text(
                text = "Export Notes & Highlights",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textMain,
            )
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LabeledCard(label = "Export Format & Scope (${targetItems.size} items)") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HighlightExportFormat.entries.forEach { fmt ->
                            SmallStepChip(
                                label = fmt.label,
                                selected = format == fmt,
                                modifier = Modifier.weight(1f),
                            ) {
                                format = fmt
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SmallStepChip(
                            label = "This Track (${episodeItems.size})",
                            selected = scopeMode == 0,
                            modifier = Modifier.weight(1f),
                        ) { scopeMode = 0 }
                        SmallStepChip(
                            label = "All Saved (${allItems.size})",
                            selected = scopeMode == 1,
                            modifier = Modifier.weight(1f),
                        ) { scopeMode = 1 }
                        SmallStepChip(
                            label = "Collection",
                            selected = scopeMode == 2,
                            modifier = Modifier.weight(1f),
                        ) { scopeMode = 2 }
                    }
                    if (scopeMode == 2 && collections.isNotEmpty()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            collections.forEach { col ->
                                SmallStepChip(
                                    label = "${col.name} (${col.itemCount})",
                                    selected = selectedCollectionId == col.id,
                                ) {
                                    selectedCollectionId = col.id
                                }
                            }
                        }
                    }
                }
            }

            LabeledCard(label = "Included Content") {
                ActionList(
                    items = listOf(
                        ActionListItem(
                            labelText = "Podcast / music title & creator",
                            trailingContent = {
                                Switch(
                                    checked = config.includeMediaTitle && config.includeCreator,
                                    onCheckedChange = {
                                        config = config.copy(includeMediaTitle = it, includeCreator = it)
                                    },
                                )
                            },
                            onClick = {
                                val next = !(config.includeMediaTitle && config.includeCreator)
                                config = config.copy(includeMediaTitle = next, includeCreator = next)
                            },
                        ),
                        ActionListItem(
                            labelText = "Start & end timestamps",
                            trailingContent = {
                                Switch(
                                    checked = config.includeTimestamps,
                                    onCheckedChange = { config = config.copy(includeTimestamps = it) },
                                )
                            },
                            onClick = { config = config.copy(includeTimestamps = !config.includeTimestamps) },
                        ),
                        ActionListItem(
                            labelText = "Saved transcript quotes",
                            trailingContent = {
                                Switch(
                                    checked = config.includeQuotes,
                                    onCheckedChange = { config = config.copy(includeQuotes = it) },
                                )
                            },
                            onClick = { config = config.copy(includeQuotes = !config.includeQuotes) },
                        ),
                        ActionListItem(
                            labelText = "Personal notes & descriptions",
                            trailingContent = {
                                Switch(
                                    checked = config.includePersonalNotes,
                                    onCheckedChange = { config = config.copy(includePersonalNotes = it) },
                                )
                            },
                            onClick = { config = config.copy(includePersonalNotes = !config.includePersonalNotes) },
                        ),
                        ActionListItem(
                            labelText = "Tags & collection names",
                            trailingContent = {
                                Switch(
                                    checked = config.includeTagsAndCollections,
                                    onCheckedChange = { config = config.copy(includeTagsAndCollections = it) },
                                )
                            },
                            onClick = { config = config.copy(includeTagsAndCollections = !config.includeTagsAndCollections) },
                        ),
                        ActionListItem(
                            labelText = "Original source URL & creation date",
                            trailingContent = {
                                Switch(
                                    checked = config.includeSourceUrl && config.includeCreationDate,
                                    onCheckedChange = {
                                        config = config.copy(includeSourceUrl = it, includeCreationDate = it)
                                    },
                                )
                            },
                            onClick = {
                                val next = !(config.includeSourceUrl && config.includeCreationDate)
                                config = config.copy(includeSourceUrl = next, includeCreationDate = next)
                            },
                        ),
                    ),
                    containerStyle = ActionListContainerStyle.Plain,
                    dividerStyle = ActionListDividerStyle.FullWidth,
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PodcastyPillButton(
                    label = "Save File (.${format.extension})",
                    onClick = {
                        val content = HighlightDocumentExporter.export(
                            format = format,
                            documentTitle = docTitle,
                            items = targetItems,
                            collectionsByItemKey = collectionsByItemKey,
                            config = config,
                        )
                        val safeBase = docTitle.replace(Regex("[^a-zA-Z0-9._ -]"), "_").take(48).ifBlank { "Podcasty_Highlights" }
                        onSaveToDeviceFile("$safeBase.${format.extension}", format.mimeType, content)
                        onDismiss()
                    },
                    variant = PodcastyPillButtonVariant.Primary,
                    modifier = Modifier.weight(1f),
                )
                PodcastyPillButton(
                    label = "Share",
                    onClick = {
                        val content = HighlightDocumentExporter.export(
                            format = format,
                            documentTitle = docTitle,
                            items = targetItems,
                            collectionsByItemKey = collectionsByItemKey,
                            config = config,
                        )
                        onShareExportText(docTitle, content)
                        onDismiss()
                    },
                    variant = PodcastyPillButtonVariant.Secondary,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun HighlightColorSelectorRow(
    selectedHex: String,
    onSelectHex: (String) -> Unit,
) {
    val colors = LocalPodcastyColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Color:",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textMuted,
        )
        HighlightColorPreset.entries.forEach { preset ->
            val c = parseHighlightColor(preset.hex, colors.primary)
            val isSelected = preset.hex.equals(selectedHex, ignoreCase = true)
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(c)
                    .border(
                        width = if (isSelected) 2.5.dp else 1.dp,
                        color = if (isSelected) colors.onPrimary else Color.Transparent,
                        shape = CircleShape,
                    )
                    .clickable(role = Role.Button) { onSelectHex(preset.hex) }
                    .semantics { contentDescription = preset.label },
            )
        }
    }
}

@Composable
internal fun SmallStepChip(
    label: String,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.primary else colors.glassElevated)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) colors.onPrimary else colors.textMain,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
