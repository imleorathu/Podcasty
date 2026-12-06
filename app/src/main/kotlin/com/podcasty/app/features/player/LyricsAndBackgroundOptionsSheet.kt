/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.podcasty.app.domain.SupportedCaptionFontScales
import com.podcasty.app.domain.displayNameForTranscriptLanguage
import com.podcasty.app.transcript.TranscriptDocument
import com.podcasty.app.ui.components.ActionList
import com.podcasty.app.ui.components.ActionListContainerStyle
import com.podcasty.app.ui.components.ActionListDivider
import com.podcasty.app.ui.components.ActionListDividerStyle
import com.podcasty.app.ui.components.ActionListItem
import com.podcasty.app.ui.components.LabeledCard
import com.podcasty.app.ui.components.MaterialSymbols
import com.podcasty.app.ui.components.PodcastyBottomSheet
import com.podcasty.app.ui.components.PodcastyDialog
import com.podcasty.app.ui.components.PodcastyPillButton
import com.podcasty.app.ui.components.PodcastyPillButtonVariant
import com.podcasty.app.ui.components.PodcastyTextField
import com.podcasty.app.ui.components.PodcastyTrackSlider
import com.podcasty.app.ui.components.TextHelper
import com.podcasty.app.ui.theme.LocalPodcastyColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Comprehensive Lyrics & Background Options bottom sheet accessible from the player & lyrics
 * three-dot menu (Phases 5 & 7).
 */
@Composable
internal fun LyricsAndBackgroundOptionsSheet(
    // Lyrics Display
    lyricsDisplayMode: String,
    onLyricsDisplayModeChanged: (String) -> Unit,
    showApproximateWordSync: Boolean,
    onShowApproximateWordSyncChanged: (Boolean) -> Unit,
    lyricsBlurEnabled: Boolean,
    onLyricsBlurEnabledChanged: (Boolean) -> Unit,
    autoScrollLyrics: Boolean,
    onAutoScrollLyricsChanged: (Boolean) -> Unit,
    autoSyncLyrics: Boolean,
    onAutoSyncLyricsChanged: (Boolean) -> Unit,
    captionFontScale: Float,
    onCaptionFontScaleChanged: (Float) -> Unit,
    lyricsAlignment: String,
    onLyricsAlignmentChanged: (String) -> Unit,
    lyricsSyncOffsetMs: Int,
    onLyricsSyncOffsetChanged: (Int) -> Unit,
    // Background Appearance
    playerBackgroundMode: String,
    onPlayerBackgroundModeChanged: (String) -> Unit,
    animatedArtworkEnabled: Boolean,
    onAnimatedArtworkChanged: (Boolean) -> Unit,
    livingArtworkBackground: Boolean,
    onLivingArtworkChanged: (Boolean) -> Unit,
    backgroundBlurIntensity: Float,
    onBackgroundBlurIntensityChanged: (Float) -> Unit,
    backgroundBrightness: Float,
    onBackgroundBrightnessChanged: (Float) -> Unit,
    backgroundMotionIntensity: Float,
    onBackgroundMotionIntensityChanged: (Float) -> Unit,
    backgroundSaturation: Float,
    onBackgroundSaturationChanged: (Float) -> Unit,
    onResetBackgroundAppearance: () -> Unit,
    // Lyrics Management
    hasLyrics: Boolean,
    currentLyricsRawText: String,
    activeDocument: TranscriptDocument?,
    availableDocuments: List<TranscriptDocument>,
    onSelectTranscriptLanguage: (String) -> Unit,
    onRefreshLyrics: () -> Unit,
    onImportLyrics: () -> Unit,
    onSaveEditedLyrics: (String) -> Unit,
    onExportLyrics: () -> Unit,
    // Additional Options
    keepScreenOnForTranscript: Boolean,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    hasTranslationAvailable: Boolean,
    showLyricsTranslation: Boolean,
    onShowLyricsTranslationChanged: (Boolean) -> Unit,
    showLockScreenLyrics: Boolean,
    onShowLockScreenLyricsChanged: (Boolean) -> Unit,
    onResetLyricsAppearance: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    var showLyricsEditorDialog by remember { mutableStateOf(false) }
    var editedLyricsDraft by remember(currentLyricsRawText) { mutableStateOf(currentLyricsRawText) }

    if (showLyricsEditorDialog) {
        PodcastyDialog(
            title = "Edit Lyrics",
            description = "Edit LRC / timed or plain lyrics for this track. Changes are saved to your local lyrics database without altering the original audio file.",
            dismissLabel = "Cancel",
            onDismiss = { showLyricsEditorDialog = false },
            confirmLabel = "Save",
            onConfirm = {
                onSaveEditedLyrics(editedLyricsDraft)
                showLyricsEditorDialog = false
            },
            confirmVariant = PodcastyPillButtonVariant.Primary,
        ) {
            OutlinedTextField(
                value = editedLyricsDraft,
                onValueChange = { editedLyricsDraft = it },
                placeholder = { Text("[00:12.00] Enter synchronized or plain lyrics…") },
                singleLine = false,
                minLines = 6,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    PodcastyBottomSheet(
        title = {
            Text(
                text = "Lyrics & Background Options",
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. LYRICS DISPLAY
            LabeledCard(label = "Lyrics Display") {
                Column(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Synchronization Style",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OptionChipButton(
                                label = "Word-by-word",
                                selected = lyricsDisplayMode != "line",
                                onClick = { onLyricsDisplayModeChanged("word") },
                                modifier = Modifier.weight(1f),
                            )
                            OptionChipButton(
                                label = "Line-by-line",
                                selected = lyricsDisplayMode == "line",
                                onClick = { onLyricsDisplayModeChanged("line") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    ActionList(
                        items = buildList {
                            add(
                                ActionListItem(
                                    labelText = "Lyrics blur effect",
                                    trailingContent = {
                                        Switch(
                                            checked = lyricsBlurEnabled,
                                            onCheckedChange = onLyricsBlurEnabledChanged,
                                        )
                                    },
                                    onClick = { onLyricsBlurEnabledChanged(!lyricsBlurEnabled) },
                                ),
                            )
                            add(
                                ActionListItem(
                                    labelText = "Auto-scroll lyrics",
                                    trailingContent = {
                                        Switch(
                                            checked = autoScrollLyrics,
                                            onCheckedChange = onAutoScrollLyricsChanged,
                                        )
                                    },
                                    onClick = { onAutoScrollLyricsChanged(!autoScrollLyrics) },
                                ),
                            )
                            if (lyricsDisplayMode != "line") {
                                add(
                                    ActionListItem(
                                        labelText = "Approximate word timing (for line-only LRC)",
                                        trailingContent = {
                                            Switch(
                                                checked = showApproximateWordSync,
                                                onCheckedChange = onShowApproximateWordSyncChanged,
                                            )
                                        },
                                        onClick = { onShowApproximateWordSyncChanged(!showApproximateWordSync) },
                                    ),
                                )
                            }
                        },
                        containerStyle = ActionListContainerStyle.Plain,
                        dividerStyle = ActionListDividerStyle.FullWidth,
                    )
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    // Text Size
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Lyrics text size (${(captionFontScale * 100).roundToInt()}%)",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val labels = listOf("85%", "100%", "115%", "130%")
                            SupportedCaptionFontScales.forEachIndexed { idx, scale ->
                                val isSelected = abs(captionFontScale - scale) < 0.05f
                                OptionChipButton(
                                    label = labels.getOrElse(idx) { "${(scale * 100).roundToInt()}%" },
                                    selected = isSelected,
                                    onClick = { onCaptionFontScaleChanged(scale) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    // Alignment
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Lyrics alignment",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("start" to "Left", "center" to "Center", "end" to "Right").forEach { (key, label) ->
                                OptionChipButton(
                                    label = label,
                                    selected = lyricsAlignment == key,
                                    onClick = { onLyricsAlignmentChanged(key) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    // Synchronization Offset
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val offsetLabel = when {
                            lyricsSyncOffsetMs == 0 -> "0 ms (In Sync)"
                            lyricsSyncOffsetMs > 0 -> "+${lyricsSyncOffsetMs} ms (Advance)"
                            else -> "${lyricsSyncOffsetMs} ms (Delay)"
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Synchronization offset",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textMain,
                            )
                            Text(
                                text = offsetLabel,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (lyricsSyncOffsetMs == 0) colors.textMuted else colors.primary,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OptionChipButton(
                                label = "−0.5s",
                                selected = false,
                                onClick = { onLyricsSyncOffsetChanged((lyricsSyncOffsetMs - 500).coerceIn(-10_000, 10_000)) },
                                modifier = Modifier.weight(1f),
                            )
                            OptionChipButton(
                                label = "−0.25s",
                                selected = false,
                                onClick = { onLyricsSyncOffsetChanged((lyricsSyncOffsetMs - 250).coerceIn(-10_000, 10_000)) },
                                modifier = Modifier.weight(1f),
                            )
                            OptionChipButton(
                                label = "Reset",
                                selected = lyricsSyncOffsetMs == 0,
                                onClick = { onLyricsSyncOffsetChanged(0) },
                                modifier = Modifier.weight(1f),
                            )
                            OptionChipButton(
                                label = "+0.25s",
                                selected = false,
                                onClick = { onLyricsSyncOffsetChanged((lyricsSyncOffsetMs + 250).coerceIn(-10_000, 10_000)) },
                                modifier = Modifier.weight(1f),
                            )
                            OptionChipButton(
                                label = "+0.5s",
                                selected = false,
                                onClick = { onLyricsSyncOffsetChanged((lyricsSyncOffsetMs + 500).coerceIn(-10_000, 10_000)) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // 2. BACKGROUND APPEARANCE
            LabeledCard(label = "Background Appearance") {
                Column(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Background Mode",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PlayerBackgroundMode.entries.forEach { mode ->
                                OptionChipButton(
                                    label = mode.displayName,
                                    selected = playerBackgroundMode == mode.id,
                                    onClick = { onPlayerBackgroundModeChanged(mode.id) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    ActionList(
                        items = listOf(
                            ActionListItem(
                                labelText = "Animated album artwork",
                                trailingContent = {
                                    Switch(
                                        checked = animatedArtworkEnabled,
                                        onCheckedChange = onAnimatedArtworkChanged,
                                    )
                                },
                                onClick = { onAnimatedArtworkChanged(!animatedArtworkEnabled) },
                            ),
                            ActionListItem(
                                labelText = "Dynamic album background",
                                trailingContent = {
                                    Switch(
                                        checked = livingArtworkBackground,
                                        onCheckedChange = onLivingArtworkChanged,
                                    )
                                },
                                onClick = { onLivingArtworkChanged(!livingArtworkBackground) },
                            ),
                        ),
                        containerStyle = ActionListContainerStyle.Plain,
                        dividerStyle = ActionListDividerStyle.FullWidth,
                    )
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    LabeledSliderRow(
                        label = "Background blur intensity",
                        valueText = "${(backgroundBlurIntensity * 100).roundToInt()}%",
                        fraction = ((backgroundBlurIntensity - 0.3f) / 1.5f).coerceIn(0f, 1f),
                        onFractionChange = { f -> onBackgroundBlurIntensityChanged(0.3f + f * 1.5f) },
                    )
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    LabeledSliderRow(
                        label = "Background brightness",
                        valueText = "${(backgroundBrightness * 100).roundToInt()}%",
                        fraction = ((backgroundBrightness - 0.5f) / 1.0f).coerceIn(0f, 1f),
                        onFractionChange = { f -> onBackgroundBrightnessChanged(0.5f + f * 1.0f) },
                    )
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    LabeledSliderRow(
                        label = "Background motion intensity",
                        valueText = "${(backgroundMotionIntensity * 100).roundToInt()}%",
                        fraction = (backgroundMotionIntensity / 1.8f).coerceIn(0f, 1f),
                        onFractionChange = { f -> onBackgroundMotionIntensityChanged(f * 1.8f) },
                    )
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    LabeledSliderRow(
                        label = "Background saturation",
                        valueText = "${(backgroundSaturation * 100).roundToInt()}%",
                        fraction = ((backgroundSaturation - 0.5f) / 1.3f).coerceIn(0f, 1f),
                        onFractionChange = { f -> onBackgroundSaturationChanged(0.5f + f * 1.3f) },
                    )
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    ActionList(
                        items = listOf(
                            ActionListItem(
                                labelText = "Reset background appearance",
                                leadingSymbol = MaterialSymbols.Refresh,
                                onClick = onResetBackgroundAppearance,
                            ),
                        ),
                        containerStyle = ActionListContainerStyle.Plain,
                    )
                }
            }

            // 3. LYRICS MANAGEMENT
            LabeledCard(label = "Lyrics Management") {
                Column(Modifier.fillMaxWidth()) {
                    if (availableDocuments.size > 1) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Select lyrics source (${availableDocuments.size})",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textMain,
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                availableDocuments.forEach { doc ->
                                    val selected = doc.language.equals(activeDocument?.language, ignoreCase = true)
                                    OptionChipButton(
                                        label = "${displayNameForTranscriptLanguage(doc.language)} (${doc.format.label})",
                                        selected = selected,
                                        onClick = { onSelectTranscriptLanguage(doc.language) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                        ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    }
                    ActionList(
                        items = buildList {
                            add(
                                ActionListItem(
                                    labelText = "Search or refresh local/embedded lyrics",
                                    leadingSymbol = MaterialSymbols.Refresh,
                                    onClick = onRefreshLyrics,
                                ),
                            )
                            add(
                                ActionListItem(
                                    labelText = "Import local lyrics (.lrc, .elrc, .ttml, .srt, .vtt)",
                                    leadingSymbol = MaterialSymbols.Download,
                                    onClick = {
                                        onDismiss()
                                        onImportLyrics()
                                    },
                                ),
                            )
                            add(
                                ActionListItem(
                                    labelText = if (hasLyrics) "Edit lyrics" else "Add / create lyrics",
                                    leadingSymbol = MaterialSymbols.Edit,
                                    onClick = {
                                        editedLyricsDraft = currentLyricsRawText
                                        showLyricsEditorDialog = true
                                    },
                                ),
                            )
                            if (hasLyrics) {
                                add(
                                    ActionListItem(
                                        labelText = "Save or export lyrics (.lrc)",
                                        leadingSymbol = MaterialSymbols.Share,
                                        onClick = {
                                            onDismiss()
                                            onExportLyrics()
                                        },
                                    ),
                                )
                            }
                            if (lyricsSyncOffsetMs != 0) {
                                add(
                                    ActionListItem(
                                        labelText = "Reset synchronization offset",
                                        leadingSymbol = MaterialSymbols.Refresh,
                                        onClick = { onLyricsSyncOffsetChanged(0) },
                                    ),
                                )
                            }
                        },
                        containerStyle = ActionListContainerStyle.Plain,
                        dividerStyle = ActionListDividerStyle.FullWidth,
                    )
                }
            }

            // 4. ADDITIONAL OPTIONS
            LabeledCard(label = "Additional Options") {
                Column(Modifier.fillMaxWidth()) {
                    ActionList(
                        items = buildList {
                            add(
                                ActionListItem(
                                    labelText = "Keep screen awake while viewing lyrics",
                                    trailingContent = {
                                        Switch(
                                            checked = keepScreenOnForTranscript,
                                            onCheckedChange = onKeepScreenOnChanged,
                                        )
                                    },
                                    onClick = { onKeepScreenOnChanged(!keepScreenOnForTranscript) },
                                ),
                            )
                            add(
                                ActionListItem(
                                    labelText = if (hasTranslationAvailable) {
                                        "Translate lyrics (show secondary language)"
                                    } else {
                                        "Translate lyrics (requires secondary language lyrics)"
                                    },
                                    trailingContent = {
                                        Switch(
                                            checked = showLyricsTranslation && hasTranslationAvailable,
                                            onCheckedChange = onShowLyricsTranslationChanged,
                                            enabled = hasTranslationAvailable,
                                        )
                                    },
                                    onClick = {
                                        if (hasTranslationAvailable) {
                                            onShowLyricsTranslationChanged(!showLyricsTranslation)
                                        }
                                    },
                                ),
                            )
                            add(
                                ActionListItem(
                                    labelText = "Lock-screen & notification lyrics",
                                    trailingContent = {
                                        Switch(
                                            checked = showLockScreenLyrics,
                                            onCheckedChange = onShowLockScreenLyricsChanged,
                                        )
                                    },
                                    onClick = { onShowLockScreenLyricsChanged(!showLockScreenLyrics) },
                                ),
                            )
                            add(
                                ActionListItem(
                                    labelText = "Reset lyrics appearance",
                                    leadingSymbol = MaterialSymbols.Refresh,
                                    onClick = onResetLyricsAppearance,
                                ),
                            )
                        },
                        containerStyle = ActionListContainerStyle.Plain,
                        dividerStyle = ActionListDividerStyle.FullWidth,
                    )
                }
            }

            TextHelper(
                text = "Genuine animated artwork (GIF, WebP, looping motion covers) plays automatically when available. For static album covers, subtle ambient motion and living palette waves are generated and automatically pause when the screen is off or in background.",
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun LabeledSliderRow(
    label: String,
    valueText: String,
    fraction: Float,
    onFractionChange: (Float) -> Unit,
) {
    val colors = LocalPodcastyColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.primary,
            )
        }
        PodcastyTrackSlider(
            value = fraction.coerceIn(0f, 1f),
            onValueChange = onFractionChange,
            trackHeight = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OptionChipButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalPodcastyColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.primary else colors.glassElevated)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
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
