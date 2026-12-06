/*
 * Podcasty — Android Podcast & Music Player
 * Adapted from Airmedy (https://github.com/misa198/airmedy), licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.podcasty.app.R
import com.podcasty.app.asr.LiveCaptionSessionStatus
import com.podcasty.app.asr.LiveCaptionStatus
import com.podcasty.app.asr.LiveCaptionUiState
import com.podcasty.app.asr.SupportedAsrLanguages
import com.podcasty.app.domain.TranscriptLine
import com.podcasty.app.domain.displayNameForTranscriptLanguage
import com.podcasty.app.highlights.TranscriptQuote
import com.podcasty.app.highlights.formatMillisecondTimestamp
import com.podcasty.app.transcript.CaptionSyncEngine
import com.podcasty.app.transcript.TimedWord
import com.podcasty.app.transcript.TranscriptCue
import com.podcasty.app.transcript.TranscriptDocument
import com.podcasty.app.transcript.TranscriptParser
import com.podcasty.app.ui.components.PodcastyPillButton
import com.podcasty.app.ui.components.PodcastyPillButtonVariant
import com.podcasty.app.ui.theme.LocalPodcastyColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TranscriptMotionDurationMs = 340
private const val TranscriptPlaybackTickMs = 120
private const val TranscriptAutoReturnIdleMs = 4_000L

internal fun parseEpisodeTranscript(content: String): List<TranscriptLine> =
    TranscriptParser.parse(episodeId = "inline", content = content).cues.map { cue ->
        TranscriptLine(
            timestampSeconds = if (cue.startMs >= 0L) cue.startMs / 1_000f else null,
            speaker = cue.speaker,
            text = cue.text,
        )
    }

internal fun syncedTranscriptBlurRadius(distance: Int) = when (distance) {
    0 -> 0.dp
    1 -> 0.9.dp
    2 -> 2.2.dp
    3 -> 3.6.dp
    else -> 5.0.dp
}

/**
 * Apple Music-style signed progressive blur hierarchy:
 * - Current line (0): 0.dp (sharp)
 * - Immediately upcoming line (+1): 0.85.dp (readable with soft reduced emphasis)
 * - Distant upcoming lines (+2, +3, +4+): gradually softer and more blurred (2.1.dp -> 3.5.dp -> 4.8.dp)
 * - Previously played lines (-1, -2, -3-): gradually faded and blurred (1.8.dp -> 3.4.dp -> 4.8.dp)
 */
internal fun syncedTranscriptProgressiveBlurRadius(
    signedDistance: Int,
    blurEnabled: Boolean = true,
) = if (!blurEnabled) {
    0.dp
} else {
    when {
        signedDistance == 0 -> 0.dp
        signedDistance == 1 -> 0.85.dp
        signedDistance == 2 -> 2.1.dp
        signedDistance == 3 -> 3.5.dp
        signedDistance >= 4 -> 4.8.dp
        signedDistance == -1 -> 1.8.dp
        signedDistance == -2 -> 3.4.dp
        else -> 4.8.dp
    }
}

/**
 * Apple Music-style signed progressive opacity hierarchy:
 * - Current line (0): 1.0f (sharp and prominent)
 * - Immediately upcoming line (+1): 0.64f (clearly readable)
 * - Distant upcoming lines (+2, +3, +4+): 0.46f -> 0.32f -> 0.22f
 * - Previously played lines (-1, -2, -3-): 0.36f -> 0.22f -> 0.14f
 * - When manually scrolling (focusMode == false): 0.86f..1.0f so every line is easy to read and select
 */
internal fun syncedTranscriptProgressiveOpacity(
    signedDistance: Int,
    focusMode: Boolean = true,
    isPartial: Boolean = false,
): Float = if (!focusMode) {
    when {
        isPartial -> 0.82f
        signedDistance == 0 -> 1.0f
        else -> 0.86f
    }
} else {
    when {
        signedDistance == 0 -> if (isPartial) 0.86f else 1.0f
        signedDistance == 1 -> 0.64f
        signedDistance == 2 -> 0.46f
        signedDistance == 3 -> 0.32f
        signedDistance >= 4 -> 0.22f
        signedDistance == -1 -> 0.36f
        signedDistance == -2 -> 0.22f
        else -> 0.14f
    }
}

/**
 * Unified display row adapter that renders either normal music lyrics OR live podcast AI captions
 * without mixing the underlying data sources.
 */
private data class DisplayCaptionRow(
    val key: String,
    val cue: TranscriptCue,
    val translation: String? = cue.translation,
    val isPartial: Boolean = false,
)

private val QuickLyricsFontScales = listOf(0.85f, 1.0f, 1.15f, 1.30f)

@Composable
internal fun FullScreenPlayerTranscriptPanel(
    episodeId: String,
    transcript: String?,
    currentPositionMs: Long,
    isPlaying: Boolean,
    pendingSeekPositionMs: Long?,
    seekRequestId: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    playbackSpeed: Float = 1.0f,
    useLargeText: Boolean = false,
    textScale: Float = 1f,
    captionFontScale: Float = 1f,
    autoSyncEnabled: Boolean = true,
    autoScrollEnabled: Boolean = true,
    lyricsDisplayMode: String = "word",
    lyricsBlurEnabled: Boolean = true,
    lyricsAlignment: String = "start",
    showTranslation: Boolean = true,
    lyricsSyncOffsetMs: Int = 0,
    showApproximateWordSync: Boolean = false,
    onLyricsSyncOffsetChange: ((Int) -> Unit)? = null,
    onToggleApproximateWordSync: ((Boolean) -> Unit)? = null,
    onToggleTranslation: ((Boolean) -> Unit)? = null,
    onFontScaleChange: ((Float) -> Unit)? = null,
    activeDocument: TranscriptDocument? = null,
    availableDocuments: List<TranscriptDocument> = emptyList(),
    isYouTubeReference: Boolean = false,
    hasLinkedAudio: Boolean = true,
    isExtractingTranscript: Boolean = false,
    liveCaptionState: LiveCaptionUiState = LiveCaptionUiState(),
    onSelectAsrLanguage: (String) -> Unit = {},
    onRetryLiveCaptions: () -> Unit = {},
    onOpenCaptionSettings: () -> Unit = {},
    onSelectLanguage: (String) -> Unit = {},
    onImportTranscriptClick: () -> Unit = {},
    onOpenYouTubeClick: (() -> Unit)? = null,
    onLinkAudioClick: (() -> Unit)? = null,
    savedQuotes: List<TranscriptQuote> = emptyList(),
    highlightedQuoteId: String? = null,
    highlightedSearchTerm: String? = null,
    onOpenTranscriptSearch: (() -> Unit)? = null,
    onSaveQuote: ((startMs: Long, endMs: Long, text: String, speaker: String?) -> Unit)? = null,
    onAddBookmarkAt: ((positionMs: Long, text: String) -> Unit)? = null,
    onAddNoteAt: ((startMs: Long, endMs: Long, text: String) -> Unit)? = null,
    onAddQuoteToCollection: ((startMs: Long, endMs: Long, text: String, speaker: String?) -> Unit)? = null,
    onShareQuoteText: ((startMs: Long, endMs: Long, text: String, speaker: String?) -> Unit)? = null,
    onRepeatSection: ((startMs: Long, endMs: Long, label: String) -> Unit)? = null,
) {
    val colors = LocalPodcastyColors.current
    val effectiveScale = (textScale * captionFontScale).coerceIn(0.75f, 2.0f)

    // Strictly separate data sources:
    // - RSS / online podcast streams -> live AI captions (or imported transcript if attached)
    // - Normal music / local tracks -> existing lyrics only (never replaced by ASR)
    val isLivePodcastMode = liveCaptionState.isPodcastCaptionMode && liveCaptionState.episodeId == episodeId
    val staticCues = remember(episodeId, activeDocument, transcript, showApproximateWordSync) {
        val baseCues = when {
            activeDocument != null && activeDocument.cues.isNotEmpty() -> activeDocument.cues
            !transcript.isNullOrBlank() -> TranscriptParser.parse(episodeId, transcript).cues
            else -> emptyList()
        }
        if (showApproximateWordSync && baseCues.any { it.startMs >= 0L } && baseCues.none { it.hasGenuineWordTiming }) {
            TranscriptParser.estimateApproximateWords(baseCues)
        } else {
            baseCues
        }
    }

    val hasGenuineWordLevelLyrics = remember(staticCues) {
        staticCues.any { it.hasGenuineWordTiming }
    }
    val hasApproximateWordLevelLyrics = remember(staticCues) {
        !hasGenuineWordLevelLyrics && staticCues.any { cue -> cue.words.any { it.isApproximate } }
    }

    val secondaryDoc = remember(activeDocument, availableDocuments) {
        if (activeDocument == null || availableDocuments.size < 2) null
        else availableDocuments.firstOrNull {
            !it.language.equals(activeDocument.language, ignoreCase = true) && it.cues.isNotEmpty()
        }
    }

    val hasAnyTranslation = remember(staticCues, secondaryDoc) {
        staticCues.any { !it.translation.isNullOrBlank() } || secondaryDoc != null
    }

    val displayRows: List<DisplayCaptionRow> = remember(
        isLivePodcastMode,
        liveCaptionState.finalizedSegments,
        liveCaptionState.activePartial,
        staticCues,
        secondaryDoc,
        showTranslation,
    ) {
        if (isLivePodcastMode && staticCues.isEmpty()) {
            liveCaptionState.allDisplaySegments.mapIndexed { idx, seg ->
                DisplayCaptionRow(
                    key = "${seg.id}_${seg.status.name}_$idx",
                    cue = TranscriptCue(
                        id = idx.toLong(),
                        startMs = seg.startMs,
                        endMs = seg.endMs,
                        text = seg.text,
                        speaker = if (seg.status == LiveCaptionStatus.PARTIAL) "LIVE" else null,
                    ),
                    isPartial = seg.status == LiveCaptionStatus.PARTIAL,
                )
            }
        } else {
            val secTimedCues = secondaryDoc?.cues?.filter { it.startMs >= 0L }?.sortedBy { it.startMs }.orEmpty()
            staticCues.mapIndexed { idx, cue ->
                val pairedTranslation = when {
                    !showTranslation -> null
                    !cue.translation.isNullOrBlank() -> cue.translation
                    secTimedCues.isNotEmpty() && cue.startMs >= 0L -> {
                        val matchIdx = CaptionSyncEngine.findActiveCueIndex(secTimedCues, cue.startMs)
                        val candidate = secTimedCues.getOrNull(matchIdx)
                        if (candidate != null && abs(candidate.startMs - cue.startMs) <= 1_500L &&
                            !candidate.text.equals(cue.text, ignoreCase = true)
                        ) {
                            candidate.text
                        } else {
                            null
                        }
                    }
                    else -> null
                }
                DisplayCaptionRow(
                    key = "${cue.id}_$idx",
                    cue = cue,
                    translation = pairedTranslation,
                    isPartial = false,
                )
            }
        }
    }

    val syncedRows = remember(displayRows) { displayRows.filter { it.cue.startMs >= 0L } }
    var resyncTrigger by remember(episodeId) { mutableLongStateOf(0L) }
    var isManuallyBrowsing by remember(episodeId) { mutableStateOf(false) }
    var quoteSelectionStartIdx by remember(episodeId) { mutableStateOf<Int?>(null) }
    var quoteSelectionEndIdx by remember(episodeId) { mutableStateOf<Int?>(null) }
    val clipboardManager = LocalClipboardManager.current
    val hapticFeedback = LocalHapticFeedback.current
    val selectionRowsSource = if (syncedRows.isNotEmpty() && autoSyncEnabled) syncedRows else displayRows

    Column(
        modifier = modifier.padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Subtle Airmedy-native live podcast caption status & language switcher (only during RSS podcast playback)
        if (isLivePodcastMode && staticCues.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .excludeFullScreenSwipe(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveCaptionStatusPill(
                    status = liveCaptionState.status,
                    isSpeechDetected = liveCaptionState.isSpeechDetected,
                )
                SupportedAsrLanguages.forEach { lang ->
                    val selected = lang.code.equals(liveCaptionState.languageCode, ignoreCase = true)
                    CaptionChip(
                        label = lang.shortLabel,
                        selected = selected,
                        onClick = { onSelectAsrLanguage(lang.code) },
                    )
                }
                if (liveCaptionState.status == LiveCaptionSessionStatus.Error ||
                    liveCaptionState.status == LiveCaptionSessionStatus.ConfigurationRequired
                ) {
                    CaptionChip(
                        label = stringResource(R.string.live_captions_retry),
                        selected = false,
                        onClick = onRetryLiveCaptions,
                    )
                }
            }
        }

        // Clean, immersive Apple Music-style lyrics viewport:
        // Additional lyrics customization controls live inside the three-dot menu (Phase 5).
        // Only show the subtle "Re-sync" pill while manually scrolling, or language switcher if >1 language doc is attached.
        val showMinimalBar = !isLivePodcastMode && displayRows.isNotEmpty() && (
            isManuallyBrowsing || availableDocuments.size > 1 || onOpenTranscriptSearch != null || !highlightedSearchTerm.isNullOrBlank()
            )
        if (showMinimalBar) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .excludeFullScreenSwipe(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onOpenTranscriptSearch != null) {
                    CaptionChip(
                        label = if (!highlightedSearchTerm.isNullOrBlank()) "Search: “$highlightedSearchTerm”" else "Search Words",
                        selected = !highlightedSearchTerm.isNullOrBlank(),
                        onClick = onOpenTranscriptSearch,
                    )
                }
                if (isManuallyBrowsing) {
                    CaptionChip(
                        label = stringResource(R.string.lyrics_resync),
                        selected = true,
                        onClick = { resyncTrigger += 1L },
                    )
                }
                if (availableDocuments.size > 1) {
                    availableDocuments.forEach { doc ->
                        val selected = doc.language.equals(activeDocument?.language, ignoreCase = true)
                        CaptionChip(
                            label = displayNameForTranscriptLanguage(doc.language),
                            selected = selected,
                            onClick = { onSelectLanguage(doc.language) },
                        )
                    }
                }
            }
        }

        // Non-intrusive inline error notice if recognition fails mid-episode while preserving previous finalized lines
        if (isLivePodcastMode && !liveCaptionState.errorMessage.isNullOrBlank() && displayRows.isNotEmpty()) {
            Text(
                text = liveCaptionState.errorMessage,
                color = colors.onPrimary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.primary.copy(alpha = 0.25f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        // Contextual Transcript Quote Selection Bar (Section 5)
        val selStartIdx = quoteSelectionStartIdx
        val selEndIdx = quoteSelectionEndIdx ?: selStartIdx
        if (selStartIdx != null && selEndIdx != null && selectionRowsSource.isNotEmpty()) {
            val safeFirst = minOf(selStartIdx, selEndIdx).coerceIn(0, selectionRowsSource.lastIndex)
            val safeLast = maxOf(selStartIdx, selEndIdx).coerceIn(safeFirst, selectionRowsSource.lastIndex)
            val selectedSlice = selectionRowsSource.subList(safeFirst, safeLast + 1)
            val startCue = selectedSlice.first().cue
            val endCue = selectedSlice.last().cue
            val startMs = startCue.startMs.coerceAtLeast(0L)
            val endMs = when {
                endCue.endMs > startMs -> endCue.endMs
                safeLast + 1 <= selectionRowsSource.lastIndex ->
                    selectionRowsSource[safeLast + 1].cue.startMs.coerceAtLeast(startMs + 3_000L)
                else -> startMs + 6_000L
            }
            val combinedText = selectedSlice.joinToString("\n") { it.cue.text.trim() }.trim()
            val primarySpeaker = selectedSlice.firstNotNullOfOrNull { it.cue.speaker }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.glassElevated)
                    .border(1.dp, colors.accentAmber.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .excludeFullScreenSwipe(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Selected (${selectedSlice.size} line${if (selectedSlice.size > 1) "s" else ""}) · ${formatMillisecondTimestamp(startMs)} – ${formatMillisecondTimestamp(endMs)}",
                        color = colors.accentAmber,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (safeLast < selectionRowsSource.lastIndex) {
                            CaptionChip(
                                label = "+ Next Line",
                                selected = false,
                                onClick = { quoteSelectionEndIdx = safeLast + 1 },
                            )
                        }
                        CaptionChip(
                            label = "Done",
                            selected = false,
                            onClick = {
                                quoteSelectionStartIdx = null
                                quoteSelectionEndIdx = null
                            },
                        )
                    }
                }
                Text(
                    text = "“$combinedText”",
                    color = colors.onPrimary,
                    style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (onSaveQuote != null) {
                        CaptionChip(
                            label = "Save Quote",
                            selected = true,
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                onSaveQuote(startMs, endMs, combinedText, primarySpeaker)
                                quoteSelectionStartIdx = null
                                quoteSelectionEndIdx = null
                            },
                        )
                    }
                    if (onAddBookmarkAt != null) {
                        CaptionChip(
                            label = "Add Bookmark",
                            selected = false,
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                                onAddBookmarkAt(startMs, combinedText)
                                quoteSelectionStartIdx = null
                                quoteSelectionEndIdx = null
                            },
                        )
                    }
                    if (onAddNoteAt != null) {
                        CaptionChip(
                            label = "Add Personal Note",
                            selected = false,
                            onClick = {
                                onAddNoteAt(startMs, endMs, combinedText)
                                quoteSelectionStartIdx = null
                                quoteSelectionEndIdx = null
                            },
                        )
                    }
                    if (onAddQuoteToCollection != null) {
                        CaptionChip(
                            label = "Add to Collection",
                            selected = false,
                            onClick = {
                                onAddQuoteToCollection(startMs, endMs, combinedText, primarySpeaker)
                                quoteSelectionStartIdx = null
                                quoteSelectionEndIdx = null
                            },
                        )
                    }
                    CaptionChip(
                        label = "Copy Text",
                        selected = false,
                        onClick = {
                            clipboardManager.setText(AnnotatedString(combinedText))
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                            quoteSelectionStartIdx = null
                            quoteSelectionEndIdx = null
                        },
                    )
                    if (onShareQuoteText != null) {
                        CaptionChip(
                            label = "Share Quote",
                            selected = false,
                            onClick = {
                                onShareQuoteText(startMs, endMs, combinedText, primarySpeaker)
                                quoteSelectionStartIdx = null
                                quoteSelectionEndIdx = null
                            },
                        )
                    }
                    if (onRepeatSection != null) {
                        CaptionChip(
                            label = "Repeat Selected Section",
                            selected = false,
                            onClick = {
                                onRepeatSection(startMs, endMs, combinedText.take(40))
                                quoteSelectionStartIdx = null
                                quoteSelectionEndIdx = null
                            },
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (displayRows.isEmpty()) {
                if (isLivePodcastMode) {
                    LiveCaptionsStatusState(
                        state = liveCaptionState,
                        onRetry = onRetryLiveCaptions,
                        onConfigure = onOpenCaptionSettings,
                        onImportTranscriptClick = onImportTranscriptClick,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    TranscriptEmptyState(
                        isYouTubeReference = isYouTubeReference,
                        hasLinkedAudio = hasLinkedAudio,
                        isExtractingTranscript = isExtractingTranscript,
                        onImportTranscriptClick = onImportTranscriptClick,
                        onOpenYouTubeClick = onOpenYouTubeClick,
                        onLinkAudioClick = onLinkAudioClick,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                val typography = MaterialTheme.typography
                MaterialTheme(
                    typography = typography.copy(
                        titleLarge = typography.titleLarge.copy(
                            fontSize = (if (useLargeText) 26.sp else typography.titleLarge.fontSize) * effectiveScale,
                            lineHeight = (if (useLargeText) 36.sp else typography.titleLarge.lineHeight) * effectiveScale,
                        ),
                        bodyLarge = typography.bodyLarge.copy(
                            fontSize = (if (useLargeText) 18.sp else typography.bodyLarge.fontSize) * effectiveScale,
                            lineHeight = (if (useLargeText) 28.sp else typography.bodyLarge.lineHeight) * effectiveScale,
                        ),
                    ),
                ) {
                    if (syncedRows.isNotEmpty() && autoSyncEnabled) {
                        SyncedTranscriptList(
                            episodeId = episodeId,
                            rows = syncedRows,
                            currentPositionMs = currentPositionMs,
                            lyricsSyncOffsetMs = lyricsSyncOffsetMs.toLong(),
                            playbackSpeed = playbackSpeed,
                            isPlaying = isPlaying,
                            autoScrollEnabled = autoScrollEnabled,
                            wordSyncEnabled = lyricsDisplayMode != "line",
                            lyricsBlurEnabled = lyricsBlurEnabled,
                            lyricsAlignment = lyricsAlignment,
                            pendingSeekPositionMs = pendingSeekPositionMs,
                            seekRequestId = seekRequestId,
                            resyncTrigger = resyncTrigger,
                            onBrowsingChanged = { isManuallyBrowsing = it },
                            canSeek = hasLinkedAudio,
                            overrideActiveIndex = if (isLivePodcastMode && staticCues.isEmpty() && liveCaptionState.activeSegmentIndex >= 0) {
                                liveCaptionState.activeSegmentIndex.coerceIn(0, syncedRows.lastIndex)
                            } else {
                                null
                            },
                            onSeek = onSeek,
                            savedQuotes = savedQuotes,
                            highlightedQuoteId = highlightedQuoteId,
                            highlightedSearchTerm = highlightedSearchTerm,
                            selectionRange = quoteSelectionStartIdx?.let { s ->
                                val e = quoteSelectionEndIdx ?: s
                                minOf(s, e)..maxOf(s, e)
                            },
                            onRowLongClick = { idx ->
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (quoteSelectionStartIdx == null) {
                                    quoteSelectionStartIdx = idx
                                    quoteSelectionEndIdx = idx
                                } else {
                                    quoteSelectionEndIdx = idx
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        PlainTranscriptList(
                            rows = displayRows,
                            lyricsAlignment = lyricsAlignment,
                            onRowLongClick = { idx ->
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (quoteSelectionStartIdx == null) {
                                    quoteSelectionStartIdx = idx
                                    quoteSelectionEndIdx = idx
                                } else {
                                    quoteSelectionEndIdx = idx
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveCaptionStatusPill(
    status: LiveCaptionSessionStatus,
    isSpeechDetected: Boolean,
) {
    val colors = LocalPodcastyColors.current
    val label = when (status) {
        LiveCaptionSessionStatus.Initializing -> "Initializing AI…"
        LiveCaptionSessionStatus.Listening -> if (isSpeechDetected) "Live AI · Speaking" else "Live AI"
        LiveCaptionSessionStatus.Paused -> "Live AI · Paused"
        LiveCaptionSessionStatus.Reconnecting -> "Reconnecting…"
        LiveCaptionSessionStatus.ConfigurationRequired -> "Setup needed"
        LiveCaptionSessionStatus.Error -> "Caption error"
        LiveCaptionSessionStatus.Idle -> "Live AI"
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.onPrimary.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (status == LiveCaptionSessionStatus.Initializing || status == LiveCaptionSessionStatus.Reconnecting) {
            CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                strokeWidth = 1.5.dp,
                color = colors.onPrimary,
            )
        } else {
            val dotColor = when (status) {
                LiveCaptionSessionStatus.Listening -> if (isSpeechDetected) colors.success else colors.onPrimary.copy(alpha = 0.7f)
                LiveCaptionSessionStatus.Error, LiveCaptionSessionStatus.ConfigurationRequired -> colors.primary
                else -> colors.foregroundSubtle
            }
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
        Text(
            text = label,
            color = colors.onPrimary,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CaptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) colors.onPrimary.copy(alpha = 0.26f)
                else colors.sliderInactive.copy(alpha = 0.12f),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (selected) colors.onPrimary else colors.foregroundSubtle,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LiveCaptionsStatusState(
    state: LiveCaptionUiState,
    onRetry: () -> Unit,
    onConfigure: () -> Unit,
    onImportTranscriptClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = LocalPodcastyColors.current
    Box(modifier = modifier.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.status == LiveCaptionSessionStatus.Initializing ||
                state.status == LiveCaptionSessionStatus.Reconnecting ||
                state.status == LiveCaptionSessionStatus.Listening
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = colors.onPrimary,
                )
            }
            val message = when {
                !state.errorMessage.isNullOrBlank() -> state.errorMessage
                !state.statusMessage.isNullOrBlank() -> state.statusMessage
                state.status == LiveCaptionSessionStatus.Listening ->
                    "Listening for speech (${state.languageCode})… Live captions will appear automatically as the speaker talks."
                else -> "Live AI captions are ready for this podcast."
            }
            Text(
                text = message,
                color = colors.foregroundSubtle,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            if (state.status == LiveCaptionSessionStatus.ConfigurationRequired ||
                state.status == LiveCaptionSessionStatus.Error
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PodcastyPillButton(
                        label = stringResource(R.string.live_captions_configure_settings),
                        onClick = onConfigure,
                        variant = PodcastyPillButtonVariant.Primary,
                        modifier = Modifier.weight(1f),
                    )
                    PodcastyPillButton(
                        label = stringResource(R.string.live_captions_retry),
                        onClick = onRetry,
                        variant = PodcastyPillButtonVariant.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            PodcastyPillButton(
                label = stringResource(R.string.transcript_import_action),
                onClick = onImportTranscriptClick,
                variant = PodcastyPillButtonVariant.Secondary,
            )
        }
    }
}

@Composable
private fun rememberTranscriptDisplayPosition(
    episodeId: String,
    currentPositionMs: Long,
    pendingSeekPositionMs: Long?,
    isPlaying: Boolean,
    playbackSpeed: Float,
): Long {
    val speed = playbackSpeed.coerceIn(0.5f, 2.5f)
    val maxAdvanceMs = (TranscriptPlaybackTickMs * speed).toLong().coerceAtLeast(100L)
    val clock = remember(episodeId) { Animatable(currentPositionMs.toFloat()) }
    LaunchedEffect(episodeId, currentPositionMs, pendingSeekPositionMs, isPlaying, speed) {
        val pos = (pendingSeekPositionMs ?: currentPositionMs).toFloat()
        clock.snapTo(pos)
        if (isPlaying && pendingSeekPositionMs == null) {
            clock.animateTo(pos + maxAdvanceMs, tween(TranscriptPlaybackTickMs, easing = LinearEasing))
        }
    }
    val clockMs = clock.value.toLong()
    return pendingSeekPositionMs ?: if (isPlaying && abs(clockMs - currentPositionMs) <= maxAdvanceMs + 50L) {
        clockMs
    } else {
        currentPositionMs
    }
}

@Composable
private fun SyncedTranscriptList(
    episodeId: String,
    rows: List<DisplayCaptionRow>,
    currentPositionMs: Long,
    lyricsSyncOffsetMs: Long,
    playbackSpeed: Float,
    isPlaying: Boolean,
    autoScrollEnabled: Boolean,
    wordSyncEnabled: Boolean = true,
    lyricsBlurEnabled: Boolean = true,
    lyricsAlignment: String = "start",
    pendingSeekPositionMs: Long?,
    seekRequestId: Long,
    resyncTrigger: Long,
    onBrowsingChanged: (Boolean) -> Unit,
    canSeek: Boolean,
    overrideActiveIndex: Int?,
    onSeek: (Long) -> Unit,
    savedQuotes: List<TranscriptQuote> = emptyList(),
    highlightedQuoteId: String? = null,
    highlightedSearchTerm: String? = null,
    selectionRange: IntRange? = null,
    onRowLongClick: (Int) -> Unit = {},
    modifier: Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val listState = rememberLazyListState()
    val cues = remember(rows) { rows.map { it.cue } }
    val rowHeights = remember(rows) { mutableStateMapOf<Int, Int>() }
    val trailingHeights = remember(rows) { mutableStateMapOf<Int, Int>() }
    val rowBottomPaddingPx = with(LocalDensity.current) { 10.dp.roundToPx() }
    var hasPositionedInitial by rememberSaveable(episodeId) { mutableStateOf(false) }
    var previousActiveIndex by rememberSaveable(episodeId) { mutableStateOf<Int?>(null) }
    var isBrowsing by rememberSaveable(episodeId) { mutableStateOf(false) }
    var selectedLineIndex by rememberSaveable(episodeId) { mutableStateOf<Int?>(null) }
    var isFollowingSelected by rememberSaveable(episodeId) { mutableStateOf(false) }
    var returnedToForeground by rememberSaveable(episodeId) { mutableStateOf(false) }
    var previousPositionMs by rememberSaveable(episodeId) { mutableLongStateOf(currentPositionMs) }
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()
    val baseDisplayedPositionMs = ((pendingSeekPositionMs ?: currentPositionMs) + lyricsSyncOffsetMs).coerceAtLeast(0L)

    val activeIndex = remember(cues, baseDisplayedPositionMs, overrideActiveIndex) {
        overrideActiveIndex ?: CaptionSyncEngine.findActiveCueIndex(cues, baseDisplayedPositionMs)
    }

    LaunchedEffect(isBrowsing) {
        onBrowsingChanged(isBrowsing)
    }

    // Automatic return to the currently playing lyric after manual scrolling is idle
    LaunchedEffect(isBrowsing, isUserDragging, autoScrollEnabled) {
        if (isBrowsing && !isUserDragging && autoScrollEnabled) {
            delay(TranscriptAutoReturnIdleMs)
            isBrowsing = false
        }
    }

    DisposableEffect(lifecycleOwner, episodeId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                returnedToForeground = true
                isBrowsing = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(episodeId) {
        isBrowsing = false
        selectedLineIndex = null
        hasPositionedInitial = false
        previousActiveIndex = null
        listState.scrollToItem(0)
    }
    LaunchedEffect(episodeId, currentPositionMs) {
        if (previousPositionMs > 1_000L && currentPositionMs <= 1_000L) {
            isBrowsing = false
            selectedLineIndex = null
            listState.scrollToItem(0)
        }
        previousPositionMs = currentPositionMs
    }
    LaunchedEffect(isUserDragging, isFollowingSelected) {
        if (isUserDragging && !isFollowingSelected) isBrowsing = true
    }

    suspend fun previousLineOffset(targetIndex: Int): Int {
        val prev = (targetIndex - 1).coerceAtLeast(0)
        if (prev >= targetIndex) return 0
        val (h, trailing) = snapshotFlow { rowHeights[prev] to trailingHeights[prev] }
            .first { (rowH, tH) -> rowH != null && tH != null }
        return ((h ?: 0) - (trailing ?: 0) - rowBottomPaddingPx).coerceAtLeast(0)
    }

    suspend fun scrollToActive(targetIndex: Int, animate: Boolean) {
        val prev = (targetIndex - 1).coerceAtLeast(0)
        val visibleTarget = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == prev }
        if (animate && visibleTarget != null) {
            val offset = previousLineOffset(targetIndex)
            listState.animateScrollBy(
                (visibleTarget.offset + offset).toFloat(),
                animationSpec = tween(TranscriptMotionDurationMs, easing = FastOutSlowInEasing),
            )
        } else {
            listState.scrollToItem(prev)
            listState.scrollToItem(prev, previousLineOffset(targetIndex))
        }
    }

    LaunchedEffect(seekRequestId, resyncTrigger) {
        if (seekRequestId > 0L || resyncTrigger > 0L) {
            isBrowsing = false
            selectedLineIndex = null
            scrollToActive(activeIndex.coerceAtLeast(0), animate = true)
            hasPositionedInitial = true
            previousActiveIndex = activeIndex.coerceAtLeast(0)
        }
    }

    LaunchedEffect(selectedLineIndex) {
        val sel = selectedLineIndex ?: return@LaunchedEffect
        isFollowingSelected = true
        try {
            scrollToActive(sel, animate = true)
            hasPositionedInitial = true
            previousActiveIndex = sel
        } finally {
            isFollowingSelected = false
            selectedLineIndex = null
        }
    }

    LaunchedEffect(rows.size, activeIndex, isBrowsing, selectedLineIndex, returnedToForeground, autoScrollEnabled) {
        if (!autoScrollEnabled || isBrowsing || selectedLineIndex != null) return@LaunchedEffect
        val safeTarget = activeIndex.coerceAtLeast(0)
        if (!hasPositionedInitial) {
            scrollToActive(safeTarget, animate = false)
            hasPositionedInitial = true
            returnedToForeground = false
        } else {
            val prevVisible = previousActiveIndex?.let { idx ->
                listState.layoutInfo.visibleItemsInfo.any { it.index == idx }
            } ?: false
            if (prevVisible || returnedToForeground || safeTarget == rows.lastIndex) {
                scrollToActive(safeTarget, animate = !returnedToForeground)
                returnedToForeground = false
            }
        }
        previousActiveIndex = safeTarget
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = 12.dp, bottom = 128.dp),
        modifier = modifier.testTag("synced_transcript_list"),
    ) {
        itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
            val signedDistance = if (activeIndex < 0) index + 1 else index - activeIndex
            val distance = abs(signedDistance)
            val isActiveLine = index == activeIndex
            val hasWords = isActiveLine && wordSyncEnabled && row.cue.words.isNotEmpty()
            val rowDisplayedPosMs = if (hasWords) {
                (rememberTranscriptDisplayPosition(
                    episodeId = episodeId,
                    currentPositionMs = currentPositionMs,
                    pendingSeekPositionMs = pendingSeekPositionMs,
                    isPlaying = isPlaying,
                    playbackSpeed = playbackSpeed,
                ) + lyricsSyncOffsetMs).coerceAtLeast(0L)
            } else {
                0L
            }
            val activeWordIndex = if (hasWords) {
                CaptionSyncEngine.findActiveWordIndex(row.cue.words, rowDisplayedPosMs)
            } else {
                -1
            }
            val activeWordProgress = if (hasWords && activeWordIndex >= 0) {
                row.cue.words.getOrNull(activeWordIndex)?.let { word ->
                    val raw = CaptionSyncEngine.computeWordProgress(word, rowDisplayedPosMs)
                    (raw * 24f).roundToInt() / 24f
                } ?: 0f
            } else {
                0f
            }
            val isSelectedForQuote = selectionRange != null && index in selectionRange
            val matchingSavedQuote = remember(savedQuotes, row.cue.startMs, row.cue.endMs, highlightedQuoteId) {
                if (savedQuotes.isEmpty() || row.cue.startMs < 0L) {
                    null
                } else {
                    val cueEnd = if (row.cue.endMs > row.cue.startMs) row.cue.endMs else row.cue.startMs + 2_500L
                    savedQuotes.firstOrNull { q ->
                        (highlightedQuoteId != null && q.id == highlightedQuoteId && row.cue.startMs <= q.endPositionMs && cueEnd >= q.startPositionMs)
                    } ?: savedQuotes.firstOrNull { q ->
                        row.cue.startMs in q.startPositionMs..q.endPositionMs ||
                            (row.cue.startMs <= q.startPositionMs && cueEnd >= q.startPositionMs)
                    }
                }
            }
            SyncedTranscriptRow(
                cue = row.cue,
                translation = row.translation,
                isPartial = row.isPartial,
                distance = distance,
                signedDistance = signedDistance,
                focusMode = !isBrowsing && selectionRange == null,
                wordSyncEnabled = wordSyncEnabled,
                lyricsBlurEnabled = lyricsBlurEnabled,
                lyricsAlignment = lyricsAlignment,
                activeWordIndex = activeWordIndex,
                activeWordProgress = activeWordProgress,
                isSelectedForQuote = isSelectedForQuote,
                isSavedQuoteRow = matchingSavedQuote != null,
                isHighlightedQuoteRow = (matchingSavedQuote != null && matchingSavedQuote.id == highlightedQuoteId) ||
                    (!highlightedSearchTerm.isNullOrBlank() && row.cue.text.contains(highlightedSearchTerm, ignoreCase = true)),
                highlightedSearchTerm = highlightedSearchTerm,
                onClick = {
                    if (selectionRange != null) {
                        onRowLongClick(index)
                    } else if (canSeek && !row.isPartial) {
                        isBrowsing = false
                        selectedLineIndex = index
                        val rawSeekTarget = (row.cue.startMs - lyricsSyncOffsetMs).coerceAtLeast(0L)
                        onSeek(rawSeekTarget)
                    }
                },
                onLongClick = {
                    isBrowsing = true
                    onRowLongClick(index)
                },
                onWordClick = { word ->
                    if (selectionRange != null) {
                        onRowLongClick(index)
                    } else if (canSeek && !row.isPartial && word.startMs >= 0L) {
                        isBrowsing = false
                        selectedLineIndex = index
                        val rawSeekTarget = (word.startMs - lyricsSyncOffsetMs).coerceAtLeast(0L)
                        onSeek(rawSeekTarget)
                    }
                },
                onRowHeightChanged = { rowHeights[index] = it },
                onTrailingLineHeightChanged = { trailingHeights[index] = it },
            )
        }
    }
}

private data class WordSpanRange(
    val wordIndex: Int,
    val word: TimedWord,
    val startChar: Int,
    val endChar: Int,
)

@Composable
private fun SyncedTranscriptRow(
    cue: TranscriptCue,
    translation: String?,
    isPartial: Boolean,
    distance: Int,
    signedDistance: Int = distance,
    focusMode: Boolean,
    wordSyncEnabled: Boolean = true,
    lyricsBlurEnabled: Boolean = true,
    lyricsAlignment: String = "start",
    activeWordIndex: Int = -1,
    activeWordProgress: Float = 0f,
    isSelectedForQuote: Boolean = false,
    isSavedQuoteRow: Boolean = false,
    isHighlightedQuoteRow: Boolean = false,
    highlightedSearchTerm: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onWordClick: (TimedWord) -> Unit = {},
    onRowHeightChanged: (Int) -> Unit,
    onTrailingLineHeightChanged: (Int) -> Unit,
) {
    val colors = LocalPodcastyColors.current
    val latestOnClick = rememberUpdatedState(onClick)
    val latestOnLongClick = rememberUpdatedState(onLongClick)
    val latestOnWordClick = rememberUpdatedState(onWordClick)
    val targetOpacity = syncedTranscriptProgressiveOpacity(
        signedDistance = signedDistance,
        focusMode = focusMode,
        isPartial = isPartial,
    )
    val opacity by animateFloatAsState(
        targetOpacity,
        tween(TranscriptMotionDurationMs, easing = FastOutSlowInEasing),
        label = "synced-transcript-opacity",
    )
    val animatedBlur by animateDpAsState(
        if (focusMode) {
            syncedTranscriptProgressiveBlurRadius(signedDistance, lyricsBlurEnabled)
        } else {
            0.dp
        },
        tween(TranscriptMotionDurationMs, easing = FastOutSlowInEasing),
        label = "synced-transcript-blur",
    )
    val scale by animateFloatAsState(
        if (focusMode && distance == 0) 1.028f else 1f,
        tween(TranscriptMotionDurationMs, easing = FastOutSlowInEasing),
        label = "synced-transcript-scale",
    )
    val tapSlopPx = with(LocalDensity.current) { 20.dp.toPx() }
    val activeOffsetPx = with(LocalDensity.current) { 2.5.dp.toPx() }
    val translationY by animateFloatAsState(
        if (focusMode && distance == 0) -activeOffsetPx else 0f,
        tween(TranscriptMotionDurationMs, easing = FastOutSlowInEasing),
        label = "synced-transcript-offset",
    )
    val isRtlLine = remember(cue.text) { TranscriptParser.isRightToLeftText(cue.text) }
    val resolvedTextAlign = when {
        lyricsAlignment == "center" -> TextAlign.Center
        lyricsAlignment == "end" || isRtlLine -> TextAlign.End
        else -> TextAlign.Start
    }
    val originX = when {
        lyricsAlignment == "center" -> 0.5f
        lyricsAlignment == "end" || isRtlLine -> 1f
        else -> 0f
    }
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    val wordRanges = remember(cue.text, cue.words, wordSyncEnabled) {
        if (!wordSyncEnabled || cue.words.isEmpty()) {
            emptyList()
        } else {
            val ranges = ArrayList<WordSpanRange>(cue.words.size)
            var searchCursor = 0
            for ((idx, word) in cue.words.withIndex()) {
                val token = word.text.trim()
                if (token.isEmpty()) continue
                val foundIdx = cue.text.indexOf(token, startIndex = searchCursor)
                if (foundIdx >= 0) {
                    val endIdx = (foundIdx + token.length).coerceAtMost(cue.text.length)
                    ranges += WordSpanRange(idx, word, foundIdx, endIdx)
                    searchCursor = endIdx
                }
            }
            ranges
        }
    }

    val styledLyricText: AnnotatedString = remember(
        cue.text,
        wordRanges,
        distance,
        wordSyncEnabled,
        activeWordIndex,
        activeWordProgress,
        opacity,
        highlightedSearchTerm,
        colors.onPrimary,
        colors.primary,
        colors.accentAmber,
    ) {
        val searchTerm = highlightedSearchTerm?.trim().orEmpty()
        if (searchTerm.isNotEmpty() && cue.text.contains(searchTerm, ignoreCase = true)) {
            buildAnnotatedString {
                append(cue.text)
                var startIdx = 0
                while (startIdx < cue.text.length) {
                    val found = cue.text.indexOf(searchTerm, startIdx, ignoreCase = true)
                    if (found < 0) break
                    val end = (found + searchTerm.length).coerceAtMost(cue.text.length)
                    addStyle(
                        SpanStyle(
                            color = colors.accentAmber,
                            fontWeight = FontWeight.ExtraBold,
                            background = colors.accentAmber.copy(alpha = 0.22f),
                        ),
                        start = found,
                        end = end,
                    )
                    startIdx = end
                }
            }
        } else if (distance != 0 || !wordSyncEnabled || wordRanges.isEmpty()) {
            AnnotatedString(cue.text)
        } else {
            val activeFullColor = colors.onPrimary.copy(alpha = opacity)
            val activeLeadColor = colors.onPrimary.copy(
                alpha = (opacity * (0.62f + 0.38f * activeWordProgress.coerceIn(0f, 1f))).coerceIn(0.35f, 1f),
            )
            val activeTrailColor = colors.onPrimary.copy(
                alpha = (opacity * (0.44f + 0.32f * activeWordProgress.coerceIn(0f, 1f))).coerceIn(0.28f, 0.85f),
            )
            val upcomingColor = colors.onPrimary.copy(alpha = (opacity * 0.44f).coerceIn(0.18f, 0.72f))
            buildAnnotatedString {
                var cursor = 0
                for (range in wordRanges) {
                    if (range.startChar > cursor) {
                        val gapColor = if (range.wordIndex <= activeWordIndex) activeFullColor else upcomingColor
                        withStyle(SpanStyle(color = gapColor)) {
                            append(cue.text.substring(cursor, range.startChar))
                        }
                    }
                    val wordText = cue.text.substring(range.startChar, range.endChar)
                    when {
                        range.wordIndex < activeWordIndex -> {
                            withStyle(SpanStyle(color = activeFullColor)) {
                                append(wordText)
                            }
                        }
                        range.wordIndex == activeWordIndex -> {
                            // Smooth progressive character/grapheme fill across the active word
                            val progress = activeWordProgress.coerceIn(0f, 1f)
                            val splitChar = (wordText.length * progress).toInt().coerceIn(0, wordText.length)
                            // Avoid splitting surrogate pairs or combining marks in Tamil/Sinhala/Hindi
                            var safeSplit = splitChar
                            while (safeSplit < wordText.length &&
                                (Character.isLowSurrogate(wordText[safeSplit]) ||
                                    Character.getType(wordText[safeSplit]) == Character.NON_SPACING_MARK.toInt() ||
                                    Character.getType(wordText[safeSplit]) == Character.COMBINING_SPACING_MARK.toInt() ||
                                    Character.getType(wordText[safeSplit]) == Character.ENCLOSING_MARK.toInt())
                            ) {
                                safeSplit++
                            }
                            if (safeSplit > 0) {
                                withStyle(SpanStyle(color = activeFullColor)) {
                                    append(wordText.substring(0, safeSplit))
                                }
                            }
                            if (safeSplit < wordText.length) {
                                // Smooth transition character right after the split point
                                var nextGraphemeEnd = (safeSplit + 1).coerceAtMost(wordText.length)
                                while (nextGraphemeEnd < wordText.length &&
                                    (Character.isLowSurrogate(wordText[nextGraphemeEnd]) ||
                                        Character.getType(wordText[nextGraphemeEnd]) == Character.NON_SPACING_MARK.toInt() ||
                                        Character.getType(wordText[nextGraphemeEnd]) == Character.COMBINING_SPACING_MARK.toInt() ||
                                        Character.getType(wordText[nextGraphemeEnd]) == Character.ENCLOSING_MARK.toInt())
                                ) {
                                    nextGraphemeEnd++
                                }
                                withStyle(SpanStyle(color = activeLeadColor)) {
                                    append(wordText.substring(safeSplit, nextGraphemeEnd))
                                }
                                if (nextGraphemeEnd < wordText.length) {
                                    withStyle(SpanStyle(color = activeTrailColor)) {
                                        append(wordText.substring(nextGraphemeEnd))
                                    }
                                }
                            }
                        }
                        else -> {
                            withStyle(SpanStyle(color = upcomingColor)) {
                                append(wordText)
                            }
                        }
                    }
                    cursor = range.endChar
                }
                if (cursor < cue.text.length) {
                    val tailColor = if (activeWordIndex >= wordRanges.lastIndex) activeFullColor else upcomingColor
                    withStyle(SpanStyle(color = tailColor)) {
                        append(cue.text.substring(cursor))
                    }
                }
            }
        }
    }

    val rowHighlightBg = when {
        isSelectedForQuote -> colors.accentAmber.copy(alpha = 0.24f)
        isHighlightedQuoteRow -> colors.primary.copy(alpha = 0.24f)
        isSavedQuoteRow -> colors.onPrimary.copy(alpha = 0.08f)
        else -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (rowHighlightBg != null) {
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(rowHighlightBg)
                        .padding(horizontal = 8.dp)
                } else {
                    Modifier
                },
            )
            .padding(top = 11.dp, bottom = 11.dp, end = 16.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.translationY = translationY
                transformOrigin = TransformOrigin(originX, 0.5f)
                clip = false
            }
            .then(
                if (animatedBlur > 0.05.dp && !isSelectedForQuote && !isHighlightedQuoteRow) {
                    Modifier.blur(animatedBlur, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                } else {
                    Modifier
                },
            )
            .onSizeChanged { onRowHeightChanged(it.height) }
            .pointerInput(cue.startMs, isPartial, wordRanges) {
                detectTapGestures(
                    onLongPress = {
                        latestOnLongClick.value()
                    },
                    onTap = { tapOffset ->
                        val layout = textLayoutResult
                        val tappedWord = if (layout != null && wordRanges.isNotEmpty()) {
                            val charOffset = runCatching { layout.getOffsetForPosition(tapOffset) }.getOrDefault(-1)
                            wordRanges.firstOrNull { charOffset in it.startChar..it.endChar }?.word
                        } else {
                            null
                        }
                        if (tappedWord != null && !tappedWord.isApproximate) {
                            latestOnWordClick.value(tappedWord)
                        } else {
                            latestOnClick.value()
                        }
                    },
                )
            }
            .semantics {
                role = Role.Button
                onClick { latestOnClick.value(); true }
                onLongClick { latestOnLongClick.value(); true }
            },
    ) {
        if (isSavedQuoteRow) {
            Text(
                text = "★ SAVED QUOTE",
                color = colors.accentAmber.copy(alpha = (opacity + 0.25f).coerceIn(0.4f, 1f)),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                textAlign = resolvedTextAlign,
                modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
            )
        }
        cue.speaker?.let { speaker ->
            Text(
                text = speaker.uppercase(),
                color = colors.foregroundSubtle.copy(alpha = (opacity * 0.9f).coerceIn(0.1f, 1f)),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                textAlign = resolvedTextAlign,
                modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp),
            )
        }
        Text(
            text = styledLyricText,
            color = colors.onPrimary.copy(alpha = opacity),
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = if (isPartial) FontWeight.SemiBold else FontWeight.Bold,
                fontStyle = if (isPartial) FontStyle.Italic else FontStyle.Normal,
                textAlign = resolvedTextAlign,
            ),
            modifier = Modifier.fillMaxWidth(),
            onTextLayout = { layout ->
                textLayoutResult = layout
                val last = layout.lineCount - 1
                if (last >= 0) {
                    onTrailingLineHeightChanged((layout.getLineBottom(last) - layout.getLineTop(last)).roundToInt())
                }
            },
        )
        if (!translation.isNullOrBlank()) {
            val isTranslationRtl = remember(translation) { TranscriptParser.isRightToLeftText(translation) }
            val translationAlign = when {
                lyricsAlignment == "center" -> TextAlign.Center
                lyricsAlignment == "end" || isTranslationRtl -> TextAlign.End
                else -> TextAlign.Start
            }
            Text(
                text = translation,
                color = colors.onPrimary.copy(alpha = (opacity * 0.78f).coerceIn(0.10f, 0.86f)),
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Medium,
                    textAlign = translationAlign,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun PlainTranscriptList(
    rows: List<DisplayCaptionRow>,
    lyricsAlignment: String = "start",
    onRowLongClick: (Int) -> Unit = {},
    modifier: Modifier,
) {
    val colors = LocalPodcastyColors.current
    val resolvedAlign = when (lyricsAlignment) {
        "center" -> TextAlign.Center
        "end" -> TextAlign.End
        else -> TextAlign.Start
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        itemsIndexed(rows, key = { index, row -> "${row.key}_$index" }) { index, row ->
            val cue = row.cue
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { onRowLongClick(index) }
                    .padding(vertical = 8.dp),
            ) {
                cue.speaker?.let { speaker ->
                    Text(
                        text = speaker.uppercase(),
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        textAlign = resolvedAlign,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                    )
                }
                Text(
                    text = cue.text,
                    color = colors.onPrimary,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = resolvedAlign,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!row.translation.isNullOrBlank()) {
                    Text(
                        text = row.translation,
                        color = colors.foregroundSubtle,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = resolvedAlign,
                        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TranscriptEmptyState(
    isYouTubeReference: Boolean,
    hasLinkedAudio: Boolean,
    isExtractingTranscript: Boolean,
    onImportTranscriptClick: () -> Unit,
    onOpenYouTubeClick: (() -> Unit)?,
    onLinkAudioClick: (() -> Unit)?,
    modifier: Modifier,
) {
    val colors = LocalPodcastyColors.current
    Box(modifier = modifier.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isExtractingTranscript) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = colors.onPrimary,
                )
            }
            val message = when {
                isExtractingTranscript -> "Extracting & embedding synchronized YouTube captions…"
                isYouTubeReference -> stringResource(R.string.youtube_transcript_unavailable)
                else -> stringResource(R.string.player_transcript_not_available)
            }
            Text(
                text = message,
                color = colors.foregroundSubtle,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            if (!isExtractingTranscript) {
                PodcastyPillButton(
                    label = stringResource(R.string.transcript_import_action),
                    onClick = onImportTranscriptClick,
                    variant = PodcastyPillButtonVariant.Secondary,
                )
                if (isYouTubeReference && onOpenYouTubeClick != null) {
                    PodcastyPillButton(
                        label = stringResource(R.string.youtube_open_official),
                        onClick = onOpenYouTubeClick,
                        variant = PodcastyPillButtonVariant.Primary,
                    )
                }
                if (isYouTubeReference && !hasLinkedAudio && onLinkAudioClick != null) {
                    PodcastyPillButton(
                        label = stringResource(R.string.youtube_link_audio_source),
                        onClick = onLinkAudioClick,
                        variant = PodcastyPillButtonVariant.Secondary,
                    )
                }
            }
        }
    }
}
