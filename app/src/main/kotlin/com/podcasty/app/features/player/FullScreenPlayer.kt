/*
 * Podcasty — Android Podcast Player
 * Adapted from Airmedy (https://github.com/misa198/airmedy), licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import com.podcasty.app.R
import com.podcasty.app.asr.LiveCaptionUiState
import com.podcasty.app.database.HighlightCollectionItemEntity
import com.podcasty.app.domain.Episode
import com.podcasty.app.domain.MediaContentType
import com.podcasty.app.domain.PlaybackQueueSnapshot
import com.podcasty.app.domain.PlaybackState
import com.podcasty.app.domain.RepeatMode
import com.podcasty.app.domain.SleepTimerPreset
import com.podcasty.app.domain.SleepTimerRequest
import com.podcasty.app.domain.SleepTimerState
import com.podcasty.app.domain.durationMsOrZero
import com.podcasty.app.domain.itemOrNull
import com.podcasty.app.domain.playbackSpeedOrDefault
import com.podcasty.app.domain.positionMsOrZero
import com.podcasty.app.highlights.AbRepeatState
import com.podcasty.app.highlights.HighlightCollection
import com.podcasty.app.highlights.HighlightItemType
import com.podcasty.app.highlights.MediaBookmark
import com.podcasty.app.highlights.RepeatRange
import com.podcasty.app.highlights.TimestampShareFormatter
import com.podcasty.app.highlights.TimestampedNote
import com.podcasty.app.highlights.TranscriptQuote
import com.podcasty.app.highlights.UnifiedHighlightItem
import com.podcasty.app.highlights.generateDefaultBookmarkTitle
import com.podcasty.app.highlights.toUnifiedItem
import com.podcasty.app.transcript.TranscriptDocument
import com.podcasty.app.ui.components.EpisodeContextBottomSheetRequest
import kotlin.math.roundToInt

@Composable
fun FullScreenPlayer(
    visible: Boolean,
    dragProgress: Float,
    isDragging: Boolean,
    openingFromMiniPlayerSwipe: Boolean,
    playbackState: PlaybackState,
    playbackPositionFlow: StateFlow<Long>? = null,
    currentEpisode: Episode? = null,
    queue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    queueEpisodes: List<Episode> = emptyList(),
    sleepTimer: SleepTimerState = SleepTimerState(),
    skipBackwardSeconds: Int = 15,
    skipForwardSeconds: Int = 30,
    livingArtworkBackground: Boolean = true,
    animatedArtworkEnabled: Boolean = true,
    playerBackgroundMode: String = "immersive_blur",
    backgroundBlurIntensity: Float = 1.0f,
    backgroundBrightness: Float = 1.0f,
    backgroundMotionIntensity: Float = 1.0f,
    backgroundSaturation: Float = 1.15f,
    lyricsDisplayMode: String = "word",
    lyricsBlurEnabled: Boolean = true,
    lyricsAlignment: String = "start",
    lyricsSyncOffsetMs: Int = 0,
    showApproximateWordSync: Boolean = false,
    showLockScreenLyrics: Boolean = false,
    onLyricsSyncOffsetChanged: ((Int) -> Unit)? = null,
    onToggleApproximateWordSync: ((Boolean) -> Unit)? = null,
    onLyricsDisplayModeChanged: (String) -> Unit = {},
    onLyricsBlurEnabledChanged: (Boolean) -> Unit = {},
    onLyricsAlignmentChanged: (String) -> Unit = {},
    onAutoScrollLyricsChanged: (Boolean) -> Unit = {},
    onAutoSyncLyricsChanged: (Boolean) -> Unit = {},
    onKeepScreenOnChanged: (Boolean) -> Unit = {},
    onShowLockScreenLyricsChanged: (Boolean) -> Unit = {},
    onPlayerBackgroundModeChanged: (String) -> Unit = {},
    onAnimatedArtworkChanged: (Boolean) -> Unit = {},
    onLivingArtworkChanged: (Boolean) -> Unit = {},
    onBackgroundBlurIntensityChanged: (Float) -> Unit = {},
    onBackgroundBrightnessChanged: (Float) -> Unit = {},
    onBackgroundMotionIntensityChanged: (Float) -> Unit = {},
    onBackgroundSaturationChanged: (Float) -> Unit = {},
    onResetBackgroundAppearance: () -> Unit = {},
    onResetLyricsAppearance: () -> Unit = {},
    onRefreshLyricsForEpisode: (Episode) -> Unit = {},
    onSaveEditedLyricsForEpisode: (Episode, String) -> Unit = { _, _ -> },
    onExportLyricsForEpisode: (Episode, String) -> Unit = { _, _ -> },
    secondaryControls: List<String> = com.podcasty.app.data.DefaultPlayerSecondaryControls,
    showSpeedBadge: Boolean = true,
    keepScreenOnForTranscript: Boolean = false,
    autoSyncLyrics: Boolean = true,
    autoScrollLyrics: Boolean = true,
    captionFontScale: Float = 1.0f,
    showLyricsTranslation: Boolean = true,
    openLyricsRequestId: Long = 0L,
    onCaptionFontScaleSelected: ((Float) -> Unit)? = null,
    onToggleLyricsTranslation: ((Boolean) -> Unit)? = null,
    sleepFadeOutSeconds: Int = 30,
    activeTranscriptDocument: TranscriptDocument? = null,
    availableTranscriptDocuments: List<TranscriptDocument> = emptyList(),
    isExtractingTranscript: Boolean = false,
    liveCaptionState: LiveCaptionUiState = LiveCaptionUiState(),
    onSelectAsrLanguage: (String) -> Unit = {},
    onRetryLiveCaptions: () -> Unit = {},
    onOpenCaptionSettings: () -> Unit = {},
    volume: Float,
    onSeek: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onPrevious: () -> Unit,
    onSkipBackward: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipForward: () -> Unit,
    onNext: () -> Unit,
    onPlaybackSpeedSelected: (Float) -> Unit,
    onSleepTimerConfigured: (SleepTimerRequest) -> Unit,
    onSleepFadeOutChanged: (Int) -> Unit = {},
    onSelectTranscriptLanguage: (String) -> Unit = {},
    onImportTranscriptForEpisode: (Episode) -> Unit = {},
    onOpenYouTubeForEpisode: (Episode) -> Unit = {},
    onLinkAudioForEpisode: (Episode) -> Unit = {},
    onQueueEpisodeSelected: (String) -> Unit = {},
    onQueueReordered: (List<String>) -> Unit = {},
    onQueueEpisodeRemoved: (String) -> Unit = {},
    onShuffleChange: (Boolean) -> Unit = {},
    onRepeatModeChange: (RepeatMode) -> Unit = {},
    onOpenQueueManager: () -> Unit = {},
    onSwitchQueueDomain: (MediaContentType) -> Unit = {},
    onOpenTranscriptWordSearch: (searchAllEpisodes: Boolean) -> Unit = {},
    highlightedSearchTerm: String? = null,
    isSaved: Boolean = false,
    onSaveToggle: (String, Boolean) -> Unit = { _, _ -> },
    onDownloadToggle: (String, Boolean) -> Unit = { _, _ -> },
    onEpisodePlayNext: (String) -> Unit = {},
    onEpisodeAddToQueue: (String) -> Unit = {},
    onEpisodeGoToPodcast: (String) -> Unit = {},
    onEpisodeGoToHost: (String) -> Unit = {},
    onOpenEqualizer: () -> Unit = {},
    abRepeatState: AbRepeatState = AbRepeatState(),
    episodeBookmarks: List<MediaBookmark> = emptyList(),
    episodeNotes: List<TimestampedNote> = emptyList(),
    episodeQuotes: List<TranscriptQuote> = emptyList(),
    episodeRepeatRanges: List<RepeatRange> = emptyList(),
    allUnifiedHighlights: List<UnifiedHighlightItem> = emptyList(),
    highlightCollections: List<HighlightCollection> = emptyList(),
    highlightCollectionItems: List<HighlightCollectionItemEntity> = emptyList(),
    draftNote: TimestampedNote? = null,
    onQuickAddBookmark: (Episode, Long, String?) -> Unit = { _, _, _ -> },
    onSaveBookmark: (
        episode: Episode,
        positionMs: Long,
        endPositionMs: Long?,
        title: String,
        description: String,
        tags: List<String>,
        colorHex: String,
        existingId: String?,
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onDeleteBookmark: (String) -> Unit = {},
    onSaveNote: (
        episode: Episode,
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
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _ -> },
    onDiscardDraftNote: (String) -> Unit = {},
    onDuplicateNote: (String) -> Unit = {},
    onTogglePinNote: (String) -> Unit = {},
    onDeleteNote: (String) -> Unit = {},
    onSaveQuote: (Episode, Long, Long, String, String?) -> Unit = { _, _, _, _, _ -> },
    onDeleteQuote: (String) -> Unit = {},
    onSetAbPointA: (Long?) -> Unit = {},
    onSetAbPointB: (Long?) -> Unit = {},
    onConfigureAbRepeat: (
        startMs: Long,
        endMs: Long,
        label: String,
        repeatCountTarget: Int,
        loopDelayMs: Long,
        speed: Float?,
        seekToStart: Boolean,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
    onUpdateAbRepeatSettings: (Int?, Long?, Boolean?) -> Unit = { _, _, _ -> },
    onSaveRepeatRange: (Episode, Long, Long, String, Int, Long, Float) -> Unit = { _, _, _, _, _, _, _ -> },
    onDeleteRepeatRange: (String) -> Unit = {},
    onClearAbRepeat: () -> Unit = {},
    onCreateOrUpdateHighlightCollection: (String, String, String, String?) -> Unit = { _, _, _, _ -> },
    onTogglePinHighlightCollection: (String) -> Unit = {},
    onDeleteHighlightCollection: (String) -> Unit = {},
    onToggleItemInHighlightCollection: (String, HighlightItemType, String, Boolean) -> Unit = { _, _, _, _ -> },
    onShareText: (String, String) -> Unit = { _, _ -> },
    onSaveExportFile: (String, String, String) -> Unit = { _, _, _ -> },
    onEpisodeContextBottomSheet: (EpisodeContextBottomSheetRequest) -> Unit = {},
    onCloseFullscreenThen: ((() -> Unit) -> Unit) = { action -> action() },
    onOpenMediaOutputSwitcher: () -> Unit,
    onDismiss: () -> Unit,
    onDismissAnimationFinished: () -> Unit = {},
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    val item = playbackState.itemOrNull() ?: return
    val fullScreenHazeState = rememberHazeState()
    val glassHazeState = fullScreenHazeState.takeIf { hazeState != null }
    val coroutineScope = rememberCoroutineScope()
    val dragOffset = remember { Animatable(0f) }
    val expansionProgress = remember { Animatable(0f) }
    val closeThresholdPx = with(LocalDensity.current) { 96.dp.toPx() }
    val playerDescription = stringResource(R.string.full_screen_player)
    var hasBeenVisible by remember { mutableStateOf(visible) }

    LaunchedEffect(isDragging, dragProgress, visible, openingFromMiniPlayerSwipe) {
        if (isDragging) {
            expansionProgress.snapTo(dragProgress)
        } else {
            if (visible) {
                hasBeenVisible = true
                dragOffset.snapTo(0f)
            }
            expansionProgress.animateTo(
                targetValue = if (visible) 1f else 0f,
                animationSpec = tween(
                    durationMillis = if (visible && openingFromMiniPlayerSwipe) 760 else if (visible) 520 else 400,
                    easing = FastOutSlowInEasing,
                ),
            )
            if (!visible) {
                dragOffset.snapTo(0f)
                if (hasBeenVisible) {
                    hasBeenVisible = false
                    onDismissAnimationFinished()
                }
            }
        }
    }

    if (expansionProgress.value <= 0f) return
    val artwork = rememberFullscreenArtwork(item.artworkAsset)
    val contextEpisode = currentEpisode?.takeIf { it.id == item.episodeId }
        ?: queueEpisodes.firstOrNull { it.id == item.episodeId }
    val currentPositionMs = playbackState.positionMsOrZero()
    val durationMs = playbackState.durationMsOrZero()
    val displayedDurationMs = durationMs.takeIf { it > 0L } ?: contextEpisode?.durationMs ?: item.durationMs
    val playbackSpeed = playbackState.playbackSpeedOrDefault()
    val isPreparing = playbackState is PlaybackState.Preparing
    val isPlaying = playbackState is PlaybackState.Playing
    var selectedPanel by rememberSaveable { mutableStateOf<FullScreenPlayerPanel?>(null) }
    val canNavigatePrevious = queue.canNavigatePrevious()
    val canNavigateNext = queue.canNavigateNext()
    var isEpisodeContextMenuExpanded by remember(item.episodeId) { mutableStateOf(false) }
    var speedSheetVisible by remember { mutableStateOf(false) }
    var sleepTimerSheetVisible by remember { mutableStateOf(false) }
    var lyricsOptionsSheetVisible by remember { mutableStateOf(false) }
    var bookmarkSheetVisible by remember { mutableStateOf(false) }
    var editingBookmark by remember { mutableStateOf<MediaBookmark?>(null) }
    var bookmarkInitialPositionMs by remember { mutableLongStateOf(0L) }
    var noteSheetVisible by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<TimestampedNote?>(null) }
    var noteInitialStartMs by remember { mutableLongStateOf(0L) }
    var noteInitialEndMs by remember { mutableStateOf<Long?>(null) }
    var noteInitialSeedText by remember { mutableStateOf<String?>(null) }
    var abRepeatSheetVisible by remember { mutableStateOf(false) }
    var highlightsBrowserVisible by remember { mutableStateOf(false) }
    var highlightsBrowserFilter by remember { mutableStateOf<HighlightItemType?>(null) }
    var collectionsSheetVisible by remember { mutableStateOf(false) }
    var targetItemForCollection by remember { mutableStateOf<UnifiedHighlightItem?>(null) }
    var exportSheetVisible by remember { mutableStateOf(false) }
    var exportSheetInitialCollection by remember { mutableStateOf<HighlightCollection?>(null) }
    var highlightedQuoteId by remember(item.episodeId) { mutableStateOf<String?>(null) }
    val hapticFeedback = LocalHapticFeedback.current
    val bookmarkPositionsMs = remember(episodeBookmarks) { episodeBookmarks.map { it.positionMs } }
    val window = LocalActivity.current?.window
    val isPanelOpen = selectedPanel != null
    var isQueueReordering by remember { mutableStateOf(false) }

    LaunchedEffect(selectedPanel, visible) {
        if (!visible || selectedPanel != FullScreenPlayerPanel.Queue) {
            isQueueReordering = false
        }
    }
    LaunchedEffect(openLyricsRequestId) {
        if (openLyricsRequestId > 0L) {
            selectedPanel = FullScreenPlayerPanel.Transcript
        }
    }

    val artworkScale by animateFloatAsState(
        targetValue = if (playbackState is PlaybackState.Paused && !isPanelOpen) 0.75f else 1f,
        animationSpec = tween(if (isPanelOpen) 320 else 500, easing = FastOutSlowInEasing),
        label = "full-screen-artwork-scale",
    )
    val artworkTransformOrigin by animateFloatAsState(
        targetValue = if (isPanelOpen) 0f else 0.5f,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "full-screen-artwork-transform-origin",
    )
    var transcriptSeekPositionMs by rememberSaveable(item.episodeId) { mutableStateOf<Long?>(null) }
    var transcriptSeekRequestId by rememberSaveable(item.episodeId) { mutableLongStateOf(0L) }
    val seekState = rememberPlayerSeekState(item.episodeId)

    val horizontalSwipeState = remember { FullScreenPlayerSwipeState() }
    val displayedHorizontalSwipeOffset by animateFloatAsState(
        targetValue = if (horizontalSwipeState.isDragging) horizontalSwipeState.dragOffset else 0f,
        animationSpec = spring(),
        label = "full-screen-player-swipe",
    )

    val layoutState = rememberSaveableStateHolder()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val insets = WindowInsets.safeDrawing
        val safeWidth = maxWidth - with(density) {
            (insets.getLeft(density, LayoutDirection.Ltr) + insets.getRight(density, LayoutDirection.Ltr)).toDp()
        }
        val safeHeight = maxHeight - with(density) {
            (insets.getTop(density) + insets.getBottom(density)).toDp()
        }
        val layoutMode = resolvePlayerLayout(safeWidth.value, safeHeight.value)
        val displayedPanel = selectedPanel ?: FullScreenPlayerPanel.Transcript.takeIf { layoutMode == PlayerLayoutMode.Wide }
        val canCommitReorder = rememberUpdatedState(visible && displayedPanel == FullScreenPlayerPanel.Queue)

        LaunchedEffect(layoutMode, maxWidth, maxHeight) {
            isEpisodeContextMenuExpanded = false
            isQueueReordering = false
            horizontalSwipeState.reset()
            if (!seekState.isScrubbing.value && !seekState.awaitingConfirmation.value) {
                seekState.pendingFraction.value = null
            }
            dragOffset.snapTo(0f)
        }

        val keepScreenOn = keepScreenOnForTranscript && visible && isPlaying && displayedPanel == FullScreenPlayerPanel.Transcript
        DisposableEffect(window, keepScreenOn) {
            if (keepScreenOn) window?.addFlags(FLAG_KEEP_SCREEN_ON)
            else window?.clearFlags(FLAG_KEEP_SCREEN_ON)
            onDispose { window?.clearFlags(FLAG_KEEP_SCREEN_ON) }
        }

        val panelHeightPx = with(density) { maxHeight.toPx() }
        val panelOffsetPx = panelHeightPx * (1f - expansionProgress.value)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, (panelOffsetPx + dragOffset.value).roundToInt()) }
                .alpha((expansionProgress.value * 8f).coerceIn(0f, 1f))
                .semantics { contentDescription = playerDescription }
                .pointerInput(closeThresholdPx, layoutMode) {
                    detectVerticalDragGestures(
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            if (dragAmount > 0f || dragOffset.value > 0f) {
                                coroutineScope.launch {
                                    dragOffset.snapTo((dragOffset.value + dragAmount).coerceAtLeast(0f))
                                }
                            }
                        },
                        onDragCancel = { coroutineScope.launch { dragOffset.animateTo(0f, spring()) } },
                        onDragEnd = {
                            coroutineScope.launch {
                                if (dragOffset.value >= closeThresholdPx) onDismiss()
                                else dragOffset.animateTo(0f, spring())
                            }
                        },
                    )
                },
        ) {
            val currentAudioUri = contextEpisode?.effectivePlaybackUri ?: item.sourceUri
            val isLyricsOpen = displayedPanel == FullScreenPlayerPanel.Transcript
            val activeHazeState = glassHazeState.takeIf {
                isEpisodeContextMenuExpanded || displayedPanel == FullScreenPlayerPanel.Queue
            }
            FullScreenPlayerBackground(
                artwork = artwork,
                artworkPath = item.artworkAsset,
                audioSourceUri = currentAudioUri,
                livingArtworkBackground = livingArtworkBackground,
                animatedArtworkEnabled = animatedArtworkEnabled,
                backgroundMode = playerBackgroundMode,
                blurIntensity = backgroundBlurIntensity,
                brightness = backgroundBrightness,
                motionIntensity = backgroundMotionIntensity,
                saturation = backgroundSaturation,
                isLyricsPanelOpen = isLyricsOpen,
                isPlaying = isPlaying,
                isVisible = visible && expansionProgress.value > 0.1f,
                showArtwork = layoutMode == PlayerLayoutMode.Square && selectedPanel == null,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (activeHazeState == null) Modifier else Modifier.hazeSource(activeHazeState)),
            )

            val fallbackEpisode = remember(item, contextEpisode) {
                contextEpisode ?: Episode(
                    id = item.episodeId,
                    podcastId = item.podcastId,
                    podcastTitle = item.podcastTitle,
                    hostId = item.hostId,
                    hostName = item.hostName,
                    categoryId = "",
                    categoryName = "",
                    episodeNumber = 1,
                    title = item.title,
                    summary = "",
                    artworkAsset = item.artworkAsset,
                    audioAsset = item.audioAsset,
                    durationMs = item.durationMs,
                    playbackPositionMs = 0L,
                    isPlayed = false,
                    isSaved = false,
                    isDownloaded = false,
                    fileSizeBytes = 0L,
                    playCount = 0,
                    publishedAt = 0L,
                    lastPlayedAt = null,
                    transcriptLrc = null,
                )
            }

            val metadataContent: @Composable (Boolean) -> Unit = { compact ->
                FullScreenPlayerMetadataTransition(
                    item = item,
                    displayedHorizontalSwipeOffset = displayedHorizontalSwipeOffset,
                    hazeState = activeHazeState,
                    compact = compact,
                    showMore = layoutMode != PlayerLayoutMode.Square,
                    isSaved = isSaved,
                    onSaveToggle = onSaveToggle,
                    onDownloadToggle = onDownloadToggle,
                    contextEpisode = fallbackEpisode,
                    contextMenuExpanded = isEpisodeContextMenuExpanded,
                    onContextMenuOpen = { isEpisodeContextMenuExpanded = true },
                    onContextMenuDismiss = { isEpisodeContextMenuExpanded = false },
                    playbackQueue = queue,
                    onEpisodePlayNext = onEpisodePlayNext,
                    onEpisodeAddToQueue = onEpisodeAddToQueue,
                    onEpisodeGoToPodcast = onEpisodeGoToPodcast,
                    onEpisodeGoToHost = onEpisodeGoToHost,
                    onOpenEqualizer = onOpenEqualizer,
                    onOpenLyricsOptions = { lyricsOptionsSheetVisible = true },
                    isLyricsPanelOpen = isLyricsOpen,
                    lyricsWordSyncActive = lyricsDisplayMode != "line",
                    onToggleLyricsWordSync = {
                        onLyricsDisplayModeChanged(if (lyricsDisplayMode == "line") "word" else "line")
                    },
                    lyricsBlurActive = lyricsBlurEnabled,
                    onToggleLyricsBlur = { onLyricsBlurEnabledChanged(!lyricsBlurEnabled) },
                    animatedArtworkActive = animatedArtworkEnabled,
                    onToggleAnimatedArtwork = { onAnimatedArtworkChanged(!animatedArtworkEnabled) },
                    onRefreshLyrics = { onRefreshLyricsForEpisode(fallbackEpisode) },
                    onAddBookmark = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                        val livePos = playbackPositionFlow?.value ?: currentPositionMs
                        onQuickAddBookmark(fallbackEpisode, livePos, null)
                        editingBookmark = null
                        bookmarkInitialPositionMs = livePos
                        bookmarkSheetVisible = true
                    },
                    onAddTimestampedNote = {
                        val livePos = playbackPositionFlow?.value ?: currentPositionMs
                        editingNote = null
                        noteInitialStartMs = livePos
                        noteInitialEndMs = null
                        noteInitialSeedText = null
                        noteSheetVisible = true
                    },
                    onOpenBookmarksAndNotes = {
                        highlightsBrowserFilter = null
                        highlightsBrowserVisible = true
                    },
                    onOpenAbRepeat = { abRepeatSheetVisible = true },
                    onOpenSavedQuotes = {
                        highlightsBrowserFilter = HighlightItemType.QUOTE
                        highlightsBrowserVisible = true
                    },
                    onOpenHighlightCollections = {
                        targetItemForCollection = null
                        collectionsSheetVisible = true
                    },
                    onShareTimestamp = {
                        val livePos = playbackPositionFlow?.value ?: currentPositionMs
                        val payload = TimestampShareFormatter.formatTimestampShare(
                            episode = fallbackEpisode,
                            startPositionMs = livePos,
                            endPositionMs = abRepeatState.takeIf { it.isActiveLoop }?.pointBMs,
                        )
                        onShareText(payload.subject, payload.body)
                    },
                    onExportNotes = {
                        exportSheetInitialCollection = null
                        exportSheetVisible = true
                    },
                    onSearchInEpisode = {
                        onOpenTranscriptWordSearch(false)
                    },
                    onEpisodeContextBottomSheet = onEpisodeContextBottomSheet,
                    onCloseFullscreenThen = onCloseFullscreenThen,
                )
            }

            val panelContent: @Composable (FullScreenPlayerPanel?, Dp) -> Unit = { panel, queuePanelWidth ->
                if (panel == FullScreenPlayerPanel.Queue) {
                    FullScreenQueuePanel(
                        queue = queue,
                        episodes = queueEpisodes,
                        currentEpisodeId = item.episodeId,
                        isPlaying = isPlaying,
                        onEpisodeSelected = onQueueEpisodeSelected,
                        onEpisodeRemoved = onQueueEpisodeRemoved,
                        onEpisodePlayNext = onEpisodePlayNext,
                        onReorder = { ids -> if (canCommitReorder.value) onQueueReordered(ids) },
                        onReorderDragStateChange = { isQueueReordering = it },
                        onShuffleChange = onShuffleChange,
                        onRepeatModeChange = onRepeatModeChange,
                        onOpenQueueManager = onOpenQueueManager,
                        onSwitchQueueDomain = onSwitchQueueDomain,
                        onSaveToggle = onSaveToggle,
                        onDownloadToggle = onDownloadToggle,
                        onEpisodeGoToPodcast = onEpisodeGoToPodcast,
                        onEpisodeGoToHost = onEpisodeGoToHost,
                        onEpisodeContextBottomSheet = onEpisodeContextBottomSheet,
                        onCloseFullscreenThen = onCloseFullscreenThen,
                        hazeState = glassHazeState,
                        modifier = Modifier.requiredWidth(queuePanelWidth).fillMaxSize(),
                    )
                } else {
                    key(item.episodeId, contextEpisode?.transcriptLrc, activeTranscriptDocument?.language) {
                        val liveTranscriptPosMs = if (playbackPositionFlow != null) {
                            playbackPositionFlow.collectAsStateWithLifecycle().value
                        } else {
                            currentPositionMs
                        }
                        FullScreenPlayerTranscriptPanel(
                            episodeId = item.episodeId,
                            transcript = contextEpisode?.transcriptLrc,
                            playbackSpeed = playbackSpeed,
                            useLargeText = layoutMode == PlayerLayoutMode.Wide && safeHeight >= 480.dp,
                            textScale = if (isLargeWidePlayer(safeWidth.value, safeHeight.value)) 1.5f else 1f,
                            captionFontScale = captionFontScale,
                            autoSyncEnabled = autoSyncLyrics,
                            autoScrollEnabled = autoScrollLyrics,
                            lyricsDisplayMode = lyricsDisplayMode,
                            lyricsBlurEnabled = lyricsBlurEnabled,
                            lyricsAlignment = lyricsAlignment,
                            showTranslation = showLyricsTranslation,
                            lyricsSyncOffsetMs = lyricsSyncOffsetMs,
                            showApproximateWordSync = showApproximateWordSync,
                            onLyricsSyncOffsetChange = onLyricsSyncOffsetChanged,
                            onToggleApproximateWordSync = onToggleApproximateWordSync,
                            onToggleTranslation = onToggleLyricsTranslation,
                            onFontScaleChange = onCaptionFontScaleSelected,
                            activeDocument = activeTranscriptDocument,
                            availableDocuments = availableTranscriptDocuments,
                            isYouTubeReference = contextEpisode?.isYouTubeReference == true,
                            hasLinkedAudio = contextEpisode?.effectivePlaybackUri != null ||
                                contextEpisode?.isYouTubeReference == true ||
                                !item.sourceUri.isNullOrBlank(),
                            isExtractingTranscript = isExtractingTranscript,
                            liveCaptionState = liveCaptionState,
                            onSelectAsrLanguage = onSelectAsrLanguage,
                            onRetryLiveCaptions = onRetryLiveCaptions,
                            onOpenCaptionSettings = { onCloseFullscreenThen(onOpenCaptionSettings) },
                            currentPositionMs = liveTranscriptPosMs,
                            isPlaying = isPlaying,
                            pendingSeekPositionMs = transcriptSeekPositionMs,
                            seekRequestId = transcriptSeekRequestId,
                            onSeek = onSeek,
                            onSelectLanguage = onSelectTranscriptLanguage,
                            onImportTranscriptClick = {
                                if (contextEpisode != null) onImportTranscriptForEpisode(contextEpisode)
                                else onImportTranscriptForEpisode(
                                    Episode(
                                        id = item.episodeId,
                                        podcastId = item.podcastId,
                                        podcastTitle = item.podcastTitle,
                                        hostId = item.hostId,
                                        hostName = item.hostName,
                                        categoryId = "",
                                        categoryName = "",
                                        episodeNumber = 1,
                                        title = item.title,
                                        summary = "",
                                        artworkAsset = item.artworkAsset,
                                        audioAsset = item.audioAsset,
                                        durationMs = item.durationMs,
                                        playbackPositionMs = 0L,
                                        isPlayed = false,
                                        isSaved = false,
                                        isDownloaded = false,
                                        fileSizeBytes = 0L,
                                        playCount = 0,
                                        publishedAt = 0L,
                                        lastPlayedAt = null,
                                        transcriptLrc = null,
                                    ),
                                )
                            },
                            onOpenYouTubeClick = contextEpisode?.takeIf { it.isYouTubeReference }?.let { ep ->
                                { onOpenYouTubeForEpisode(ep) }
                            },
                            onLinkAudioClick = contextEpisode?.takeIf { it.isYouTubeReference }?.let { ep ->
                                { onCloseFullscreenThen { onLinkAudioForEpisode(ep) } }
                            },
                            savedQuotes = episodeQuotes,
                            highlightedQuoteId = highlightedQuoteId,
                            highlightedSearchTerm = highlightedSearchTerm,
                            onOpenTranscriptSearch = { onOpenTranscriptWordSearch(false) },
                            onSaveQuote = { startMs, endMs, text, speaker ->
                                onSaveQuote(fallbackEpisode, startMs, endMs, text, speaker)
                            },
                            onAddBookmarkAt = { posMs, text ->
                                onQuickAddBookmark(fallbackEpisode, posMs, text.take(80))
                            },
                            onAddNoteAt = { startMs, endMs, text ->
                                editingNote = null
                                noteInitialStartMs = startMs
                                noteInitialEndMs = endMs
                                noteInitialSeedText = text
                                noteSheetVisible = true
                            },
                            onAddQuoteToCollection = { startMs, endMs, text, speaker ->
                                onSaveQuote(fallbackEpisode, startMs, endMs, text, speaker)
                                targetItemForCollection = null
                                collectionsSheetVisible = true
                            },
                            onShareQuoteText = { startMs, endMs, text, speaker ->
                                val payload = TimestampShareFormatter.formatTimestampShare(
                                    episode = fallbackEpisode,
                                    startPositionMs = startMs,
                                    endPositionMs = endMs,
                                    quoteText = if (!speaker.isNullOrBlank()) "$speaker: $text" else text,
                                )
                                onShareText(payload.subject, payload.body)
                            },
                            onRepeatSection = { startMs, endMs, label ->
                                onConfigureAbRepeat(startMs, endMs, label, 0, 0L, null, true)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            AdaptivePlayerContent(
                mode = layoutMode,
                wide = {
                    layoutState.SaveableStateProvider("wide") {
                        WidePlayerLayout(
                            selectedPanel = requireNotNull(displayedPanel),
                            horizontalSwipeState = horizontalSwipeState,
                            displayedHorizontalSwipeOffset = displayedHorizontalSwipeOffset,
                            canNavigatePrevious = canNavigatePrevious,
                            canNavigateNext = canNavigateNext,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            swipeEnabled = visible,
                            artwork = { artworkMod ->
                                FullScreenPlayerArtwork(
                                    artwork = artwork,
                                    modifier = artworkMod,
                                    livingArtworkBackground = livingArtworkBackground,
                                    artworkPath = item.artworkAsset,
                                    audioSourceUri = currentAudioUri,
                                    animatedArtworkEnabled = animatedArtworkEnabled,
                                    motionIntensity = backgroundMotionIntensity,
                                    isPlaying = isPlaying,
                                    isVisible = visible && expansionProgress.value > 0.5f,
                                )
                            },
                            metadata = { metadataContent(false) },
                            controls = {
                                FullScreenPlayerControls(
                                    secondaryControls = secondaryControls,
                                    episodeId = item.episodeId,
                                    seekState = seekState,
                                    currentPositionMs = currentPositionMs,
                                    playbackPositionFlow = playbackPositionFlow,
                                    durationMs = durationMs,
                                    displayedDurationMs = displayedDurationMs,
                                    playbackSpeed = playbackSpeed,
                                    skipBackwardSeconds = skipBackwardSeconds,
                                    skipForwardSeconds = skipForwardSeconds,
                                    sleepTimer = sleepTimer,
                                    showSpeedBadge = showSpeedBadge,
                                    isPreparing = isPreparing,
                                    isPlaying = isPlaying,
                                    canNavigatePrevious = canNavigatePrevious,
                                    canNavigateNext = canNavigateNext,
                                    volume = volume,
                                    compactControls = usesCompactPlayerControls(safeWidth.value, safeHeight.value),
                                    queue = queue,
                                    selectedPanel = displayedPanel,
                                    isQueueReordering = false,
                                    onPanelSelected = { if (it != null) selectedPanel = it },
                                    onSeekRequested = { posMs ->
                                        transcriptSeekPositionMs = posMs
                                        transcriptSeekRequestId += 1
                                        onSeek(posMs)
                                    },
                                    onSeekConfirmed = { transcriptSeekPositionMs = null },
                                    onVolumeChange = onVolumeChange,
                                    onPrevious = onPrevious,
                                    onSkipBackward = onSkipBackward,
                                    onPlayPause = onPlayPause,
                                    onSkipForward = onSkipForward,
                                    onNext = onNext,
                                    onOpenSpeedSheet = { speedSheetVisible = true },
                                    onOpenSleepTimerSheet = { sleepTimerSheetVisible = true },
                                    onOpenMediaOutputSwitcher = onOpenMediaOutputSwitcher,
                                    bookmarkPositionsMs = bookmarkPositionsMs,
                                    abRepeatState = abRepeatState,
                                    onOpenAbRepeatSheet = { abRepeatSheetVisible = true },
                                )
                            },
                            panelContent = { width -> panelContent(displayedPanel, width) },
                        )
                    }
                },
                square = {
                    layoutState.SaveableStateProvider("square") {
                        val minTouchSize = with(density) { LocalViewConfiguration.current.minimumTouchTargetSize.toSize() }
                        val swipeExclusions = remember(minTouchSize) { FullScreenSwipeExclusions(minTouchSize) }
                        FullScreenPlayerSwipeTarget(
                            testTag = "square_player_swipe_target",
                            swipeState = horizontalSwipeState,
                            displayedOffset = displayedHorizontalSwipeOffset,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            canNavigatePrevious = canNavigatePrevious,
                            canNavigateNext = canNavigateNext,
                            enabled = visible && selectedPanel == null,
                            exclusions = swipeExclusions,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            SquarePlayerLayout(
                                selectedPanel = selectedPanel,
                                metadata = { metadataContent(false) },
                                controls = {
                                    FullScreenSeekControls(
                                        episodeId = item.episodeId,
                                        seekState = seekState,
                                        currentPositionMs = currentPositionMs,
                                        playbackPositionFlow = playbackPositionFlow,
                                        durationMs = durationMs,
                                        displayedDurationMs = displayedDurationMs,
                                        playbackSpeed = playbackSpeed,
                                        showSpeedBadge = showSpeedBadge,
                                        isPreparing = isPreparing,
                                        onSeekRequested = { posMs ->
                                            transcriptSeekPositionMs = posMs
                                            transcriptSeekRequestId += 1
                                            onSeek(posMs)
                                        },
                                        onSeekConfirmed = { transcriptSeekPositionMs = null },
                                        onOpenSpeedSheet = { speedSheetVisible = true },
                                        bookmarkPositionsMs = bookmarkPositionsMs,
                                        abRepeatState = abRepeatState,
                                        onOpenAbRepeatSheet = { abRepeatSheetVisible = true },
                                    )
                                    FullScreenPlaybackButtons(
                                        isPreparing = isPreparing,
                                        isPlaying = isPlaying,
                                        skipBackwardSeconds = skipBackwardSeconds,
                                        skipForwardSeconds = skipForwardSeconds,
                                        canNavigatePrevious = canNavigatePrevious,
                                        canNavigateNext = canNavigateNext,
                                        onPrevious = onPrevious,
                                        onSkipBackward = onSkipBackward,
                                        onPlayPause = onPlayPause,
                                        onSkipForward = onSkipForward,
                                        onNext = onNext,
                                    )
                                },
                                panelContent = { width -> panelContent(selectedPanel, width) },
                                footer = {
                                    FullScreenPanelButtons(
                                        controls = secondaryControls,
                                        selectedPanel = selectedPanel,
                                        queue = queue,
                                        sleepTimer = sleepTimer,
                                        onPanelSelected = { selectedPanel = it },
                                        onOpenSleepTimer = { sleepTimerSheetVisible = true },
                                    )
                                },
                            )
                        }
                    }
                },
                phone = {
                    layoutState.SaveableStateProvider("phone") {
                        PhonePlayerLayout(
                            isPanelOpen = isPanelOpen,
                            isQueueReordering = isQueueReordering,
                            artworkScale = artworkScale,
                            artworkTransformOrigin = artworkTransformOrigin,
                            horizontalSwipeState = horizontalSwipeState,
                            displayedHorizontalSwipeOffset = displayedHorizontalSwipeOffset,
                            canNavigatePrevious = canNavigatePrevious,
                            canNavigateNext = canNavigateNext,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            onClosePanel = { selectedPanel = null },
                            artwork = { artworkMod ->
                                FullScreenPlayerArtwork(
                                    artwork = artwork,
                                    modifier = artworkMod,
                                    livingArtworkBackground = livingArtworkBackground,
                                    artworkPath = item.artworkAsset,
                                    audioSourceUri = currentAudioUri,
                                    animatedArtworkEnabled = animatedArtworkEnabled,
                                    motionIntensity = backgroundMotionIntensity,
                                    isPlaying = isPlaying,
                                    isVisible = visible && expansionProgress.value > 0.5f,
                                )
                            },
                            metadata = metadataContent,
                            panelContent = { queuePanelWidth ->
                                AnimatedContent(
                                    targetState = selectedPanel,
                                    transitionSpec = {
                                        (fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                                            slideInVertically(tween(200, easing = FastOutSlowInEasing)) { 12 }) togetherWith
                                            (fadeOut(tween(120, easing = FastOutSlowInEasing)) +
                                                slideOutVertically(tween(120, easing = FastOutSlowInEasing)) { -10 })
                                    },
                                    label = "full-screen-player-panel-content",
                                ) { panel ->
                                    panelContent(panel, queuePanelWidth)
                                }
                            },
                            controls = { controlsMod ->
                                FullScreenPlayerControls(
                                    secondaryControls = secondaryControls,
                                    episodeId = item.episodeId,
                                    seekState = seekState,
                                    currentPositionMs = currentPositionMs,
                                    playbackPositionFlow = playbackPositionFlow,
                                    durationMs = durationMs,
                                    displayedDurationMs = displayedDurationMs,
                                    playbackSpeed = playbackSpeed,
                                    skipBackwardSeconds = skipBackwardSeconds,
                                    skipForwardSeconds = skipForwardSeconds,
                                    sleepTimer = sleepTimer,
                                    showSpeedBadge = showSpeedBadge,
                                    isPreparing = isPreparing,
                                    isPlaying = isPlaying,
                                    canNavigatePrevious = canNavigatePrevious,
                                    canNavigateNext = canNavigateNext,
                                    volume = volume,
                                    compactControls = usesCompactPlayerControls(safeWidth.value, safeHeight.value),
                                    queue = queue,
                                    selectedPanel = selectedPanel,
                                    isQueueReordering = isQueueReordering,
                                    onPanelSelected = { selectedPanel = it },
                                    onSeekRequested = { posMs ->
                                        transcriptSeekPositionMs = posMs
                                        transcriptSeekRequestId += 1
                                        onSeek(posMs)
                                    },
                                    onSeekConfirmed = { transcriptSeekPositionMs = null },
                                    onVolumeChange = onVolumeChange,
                                    onPrevious = onPrevious,
                                    onSkipBackward = onSkipBackward,
                                    onPlayPause = onPlayPause,
                                    onSkipForward = onSkipForward,
                                    onNext = onNext,
                                    onOpenSpeedSheet = { speedSheetVisible = true },
                                    onOpenSleepTimerSheet = { sleepTimerSheetVisible = true },
                                    onOpenMediaOutputSwitcher = onOpenMediaOutputSwitcher,
                                    bookmarkPositionsMs = bookmarkPositionsMs,
                                    abRepeatState = abRepeatState,
                                    onOpenAbRepeatSheet = { abRepeatSheetVisible = true },
                                    modifier = controlsMod,
                                )
                            },
                        )
                    }
                },
            )
        }
    }

    if (speedSheetVisible) {
        PlaybackSpeedBottomSheet(
            currentSpeed = playbackSpeed,
            onSpeedSelected = onPlaybackSpeedSelected,
            onDismiss = { speedSheetVisible = false },
        )
    }
    if (sleepTimerSheetVisible) {
        SleepTimerBottomSheet(
            sleepTimer = sleepTimer,
            defaultFadeOutSeconds = sleepFadeOutSeconds,
            onConfigureTimer = onSleepTimerConfigured,
            onFadeOutChanged = onSleepFadeOutChanged,
            onDismiss = { sleepTimerSheetVisible = false },
        )
    }
    if (lyricsOptionsSheetVisible) {
        val rawLyricsText = remember(contextEpisode?.transcriptLrc, activeTranscriptDocument) {
            when {
                !contextEpisode?.transcriptLrc.isNullOrBlank() -> contextEpisode?.transcriptLrc.orEmpty()
                activeTranscriptDocument != null && activeTranscriptDocument.cues.isNotEmpty() ->
                    activeTranscriptDocument.cues.joinToString("\n") { cue ->
                        if (cue.startMs >= 0L) {
                            val min = (cue.startMs / 60_000L)
                            val sec = (cue.startMs % 60_000L) / 1_000L
                            val cs = (cue.startMs % 1_000L) / 10L
                            "[%02d:%02d.%02d] %s".format(min, sec, cs, cue.text)
                        } else {
                            cue.text
                        }
                    }
                else -> ""
            }
        }
        val hasTranslationAvailable = remember(activeTranscriptDocument, availableTranscriptDocuments) {
            (activeTranscriptDocument?.cues?.any { !it.translation.isNullOrBlank() } == true) ||
                availableTranscriptDocuments.size > 1
        }
        val fallbackEp = contextEpisode ?: Episode(
            id = item.episodeId,
            podcastId = item.podcastId,
            podcastTitle = item.podcastTitle,
            hostId = item.hostId,
            hostName = item.hostName,
            categoryId = "",
            categoryName = "",
            episodeNumber = 1,
            title = item.title,
            summary = "",
            artworkAsset = item.artworkAsset,
            audioAsset = item.audioAsset,
            durationMs = item.durationMs,
            playbackPositionMs = 0L,
            isPlayed = false,
            isSaved = false,
            isDownloaded = false,
            fileSizeBytes = 0L,
            playCount = 0,
            publishedAt = 0L,
            lastPlayedAt = null,
            transcriptLrc = null,
        )
        LyricsAndBackgroundOptionsSheet(
            lyricsDisplayMode = lyricsDisplayMode,
            onLyricsDisplayModeChanged = onLyricsDisplayModeChanged,
            showApproximateWordSync = showApproximateWordSync,
            onShowApproximateWordSyncChanged = { onToggleApproximateWordSync?.invoke(it) },
            lyricsBlurEnabled = lyricsBlurEnabled,
            onLyricsBlurEnabledChanged = onLyricsBlurEnabledChanged,
            autoScrollLyrics = autoScrollLyrics,
            onAutoScrollLyricsChanged = onAutoScrollLyricsChanged,
            autoSyncLyrics = autoSyncLyrics,
            onAutoSyncLyricsChanged = onAutoSyncLyricsChanged,
            captionFontScale = captionFontScale,
            onCaptionFontScaleChanged = { onCaptionFontScaleSelected?.invoke(it) },
            lyricsAlignment = lyricsAlignment,
            onLyricsAlignmentChanged = onLyricsAlignmentChanged,
            lyricsSyncOffsetMs = lyricsSyncOffsetMs,
            onLyricsSyncOffsetChanged = { onLyricsSyncOffsetChanged?.invoke(it) },
            playerBackgroundMode = playerBackgroundMode,
            onPlayerBackgroundModeChanged = onPlayerBackgroundModeChanged,
            animatedArtworkEnabled = animatedArtworkEnabled,
            onAnimatedArtworkChanged = onAnimatedArtworkChanged,
            livingArtworkBackground = livingArtworkBackground,
            onLivingArtworkChanged = onLivingArtworkChanged,
            backgroundBlurIntensity = backgroundBlurIntensity,
            onBackgroundBlurIntensityChanged = onBackgroundBlurIntensityChanged,
            backgroundBrightness = backgroundBrightness,
            onBackgroundBrightnessChanged = onBackgroundBrightnessChanged,
            backgroundMotionIntensity = backgroundMotionIntensity,
            onBackgroundMotionIntensityChanged = onBackgroundMotionIntensityChanged,
            backgroundSaturation = backgroundSaturation,
            onBackgroundSaturationChanged = onBackgroundSaturationChanged,
            onResetBackgroundAppearance = onResetBackgroundAppearance,
            hasLyrics = rawLyricsText.isNotBlank(),
            currentLyricsRawText = rawLyricsText,
            activeDocument = activeTranscriptDocument,
            availableDocuments = availableTranscriptDocuments,
            onSelectTranscriptLanguage = onSelectTranscriptLanguage,
            onRefreshLyrics = { onRefreshLyricsForEpisode(fallbackEp) },
            onImportLyrics = { onImportTranscriptForEpisode(fallbackEp) },
            onSaveEditedLyrics = { updatedText -> onSaveEditedLyricsForEpisode(fallbackEp, updatedText) },
            onExportLyrics = { onExportLyricsForEpisode(fallbackEp, rawLyricsText) },
            keepScreenOnForTranscript = keepScreenOnForTranscript,
            onKeepScreenOnChanged = onKeepScreenOnChanged,
            hasTranslationAvailable = hasTranslationAvailable,
            showLyricsTranslation = showLyricsTranslation,
            onShowLyricsTranslationChanged = { onToggleLyricsTranslation?.invoke(it) },
            showLockScreenLyrics = showLockScreenLyrics,
            onShowLockScreenLyricsChanged = onShowLockScreenLyricsChanged,
            onResetLyricsAppearance = onResetLyricsAppearance,
            onDismiss = { lyricsOptionsSheetVisible = false },
        )
    }

    val sheetEpisode = contextEpisode ?: Episode(
        id = item.episodeId,
        podcastId = item.podcastId,
        podcastTitle = item.podcastTitle,
        hostId = item.hostId,
        hostName = item.hostName,
        categoryId = "",
        categoryName = "",
        episodeNumber = 1,
        title = item.title,
        summary = "",
        artworkAsset = item.artworkAsset,
        audioAsset = item.audioAsset,
        durationMs = item.durationMs,
        playbackPositionMs = 0L,
        isPlayed = false,
        isSaved = false,
        isDownloaded = false,
        fileSizeBytes = 0L,
        playCount = 0,
        publishedAt = 0L,
        lastPlayedAt = null,
        transcriptLrc = null,
    )

    if (bookmarkSheetVisible) {
        AddOrEditBookmarkSheet(
            episode = sheetEpisode,
            initialPositionMs = bookmarkInitialPositionMs,
            existingBookmark = editingBookmark ?: episodeBookmarks.firstOrNull {
                kotlin.math.abs(it.positionMs - bookmarkInitialPositionMs) <= 750L
            },
            onSave = { posMs, endMs, title, desc, tags, colorHex, existingId ->
                onSaveBookmark(sheetEpisode, posMs, endMs, title, desc, tags, colorHex, existingId)
            },
            onDelete = onDeleteBookmark,
            onDismiss = {
                bookmarkSheetVisible = false
                editingBookmark = null
            },
        )
    }

    if (noteSheetVisible) {
        val seedDraft = if (editingNote == null && noteInitialSeedText != null) {
            TimestampedNote(
                id = draftNote?.id ?: "seed_draft",
                episodeId = sheetEpisode.id,
                mediaSignature = "",
                startPositionMs = noteInitialStartMs,
                endPositionMs = noteInitialEndMs,
                title = "Note on “${noteInitialSeedText!!.take(32)}”",
                content = "“${noteInitialSeedText!!}”\n\n",
                tags = emptyList(),
                category = "",
                colorHex = "#F59E0B",
                isPinned = false,
                isDraft = true,
                episodeTitle = sheetEpisode.title,
                podcastTitle = sheetEpisode.podcastTitle,
                hostName = sheetEpisode.hostName,
                artworkAsset = sheetEpisode.artworkAsset,
                sourceUrl = sheetEpisode.youtubeUrl ?: sheetEpisode.sourceUri,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
            )
        } else {
            draftNote
        }
        AddOrEditTimestampedNoteSheet(
            episode = sheetEpisode,
            currentPositionMs = noteInitialStartMs,
            existingNote = editingNote,
            initialDraft = seedDraft,
            onSaveNote = { startMs, endMs, title, content, tags, category, colorHex, isPinned, isDraft, existingId ->
                onSaveNote(
                    sheetEpisode,
                    startMs,
                    endMs,
                    title,
                    content,
                    tags,
                    category,
                    colorHex,
                    isPinned,
                    isDraft,
                    existingId,
                )
            },
            onDiscardDraft = { onDiscardDraftNote(sheetEpisode.id) },
            onDeleteNote = onDeleteNote,
            onDismiss = {
                noteSheetVisible = false
                editingNote = null
                noteInitialSeedText = null
            },
        )
    }

    if (abRepeatSheetVisible) {
        val livePos = playbackPositionFlow?.collectAsStateWithLifecycle()?.value ?: currentPositionMs
        AbRepeatControllerSheet(
            episode = sheetEpisode,
            currentPositionMs = livePos,
            durationMs = displayedDurationMs,
            playbackSpeed = playbackSpeed,
            abRepeatState = abRepeatState,
            savedRepeatRanges = episodeRepeatRanges,
            bookmarks = episodeBookmarks,
            onSetPointA = onSetAbPointA,
            onSetPointB = onSetAbPointB,
            onConfigureLoop = onConfigureAbRepeat,
            onUpdateLoopSettings = onUpdateAbRepeatSettings,
            onPlaybackSpeedSelected = onPlaybackSpeedSelected,
            onSaveLoopRange = { startMs, endMs, label, repeatCount, delayMs, spd ->
                onSaveRepeatRange(sheetEpisode, startMs, endMs, label, repeatCount, delayMs, spd)
            },
            onDeleteSavedLoop = onDeleteRepeatRange,
            onClearLoop = onClearAbRepeat,
            onDismiss = { abRepeatSheetVisible = false },
        )
    }

    if (highlightsBrowserVisible) {
        EpisodeHighlightsBrowserSheet(
            episode = sheetEpisode,
            initialFilterType = highlightsBrowserFilter,
            bookmarks = episodeBookmarks,
            notes = episodeNotes,
            quotes = episodeQuotes,
            repeatRanges = episodeRepeatRanges,
            onSeekTo = { posMs, quote ->
                transcriptSeekPositionMs = posMs
                transcriptSeekRequestId += 1
                if (quote != null) {
                    highlightedQuoteId = quote.id
                    selectedPanel = FullScreenPlayerPanel.Transcript
                }
                onSeek(posMs)
            },
            onAddBookmarkClick = {
                highlightsBrowserVisible = false
                val livePos = playbackPositionFlow?.value ?: currentPositionMs
                editingBookmark = null
                bookmarkInitialPositionMs = livePos
                bookmarkSheetVisible = true
            },
            onEditBookmark = { bm ->
                highlightsBrowserVisible = false
                editingBookmark = bm
                bookmarkInitialPositionMs = bm.positionMs
                bookmarkSheetVisible = true
            },
            onDeleteBookmark = onDeleteBookmark,
            onAddNoteClick = {
                highlightsBrowserVisible = false
                val livePos = playbackPositionFlow?.value ?: currentPositionMs
                editingNote = null
                noteInitialStartMs = livePos
                noteInitialEndMs = null
                noteInitialSeedText = null
                noteSheetVisible = true
            },
            onEditNote = { n ->
                highlightsBrowserVisible = false
                editingNote = n
                noteInitialStartMs = n.startPositionMs
                noteInitialEndMs = n.endPositionMs
                noteInitialSeedText = null
                noteSheetVisible = true
            },
            onDuplicateNote = onDuplicateNote,
            onTogglePinNote = onTogglePinNote,
            onDeleteNote = onDeleteNote,
            onDeleteQuote = onDeleteQuote,
            onStartAbLoop = { startMs, endMs, label ->
                onConfigureAbRepeat(startMs, endMs, label, 0, 0L, null, true)
            },
            onDeleteRepeatRange = onDeleteRepeatRange,
            onAddToCollection = { unified ->
                targetItemForCollection = unified
                collectionsSheetVisible = true
            },
            onShareItem = { unified ->
                val payload = TimestampShareFormatter.formatUnifiedItemShare(unified, sheetEpisode)
                onShareText(payload.subject, payload.body)
            },
            onOpenExportSheet = {
                highlightsBrowserVisible = false
                exportSheetInitialCollection = null
                exportSheetVisible = true
            },
            onDismiss = { highlightsBrowserVisible = false },
        )
    }

    if (collectionsSheetVisible) {
        HighlightCollectionsSheet(
            collections = highlightCollections,
            collectionItems = highlightCollectionItems,
            targetItemToAssign = targetItemForCollection,
            onCreateOrUpdateCollection = onCreateOrUpdateHighlightCollection,
            onTogglePinCollection = onTogglePinHighlightCollection,
            onDeleteCollection = onDeleteHighlightCollection,
            onToggleItemInCollection = onToggleItemInHighlightCollection,
            onExportCollection = { col ->
                collectionsSheetVisible = false
                exportSheetInitialCollection = col
                exportSheetVisible = true
            },
            onDismiss = {
                collectionsSheetVisible = false
                targetItemForCollection = null
            },
        )
    }

    if (exportSheetVisible) {
        val episodeUnifiedItems = remember(episodeBookmarks, episodeNotes, episodeQuotes, episodeRepeatRanges) {
            buildList {
                episodeBookmarks.forEach { add(it.toUnifiedItem()) }
                episodeNotes.forEach { add(it.toUnifiedItem()) }
                episodeQuotes.forEach { add(it.toUnifiedItem()) }
                episodeRepeatRanges.forEach { add(it.toUnifiedItem()) }
            }.sortedBy { it.startPositionMs }
        }
        ExportHighlightsSheet(
            episodeTitle = sheetEpisode.title,
            episodeItems = episodeUnifiedItems,
            allItems = allUnifiedHighlights.ifEmpty { episodeUnifiedItems },
            collections = highlightCollections,
            collectionItems = highlightCollectionItems,
            initialCollection = exportSheetInitialCollection,
            onSaveToDeviceFile = onSaveExportFile,
            onShareExportText = onShareText,
            onDismiss = {
                exportSheetVisible = false
                exportSheetInitialCollection = null
            },
        )
    }
}
