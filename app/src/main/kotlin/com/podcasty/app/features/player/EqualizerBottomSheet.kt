/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.features.player

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.podcasty.app.R
import com.podcasty.app.audio.AudioProcessingMode
import com.podcasty.app.audio.AutoEqHeadphoneProfile
import com.podcasty.app.audio.AutoEqRepository
import com.podcasty.app.audio.EqualizerBandInfo
import com.podcasty.app.audio.EqualizerUiState
import com.podcasty.app.audio.ParametricBand
import com.podcasty.app.audio.ParametricBiquadMath
import com.podcasty.app.audio.ParametricFilterType
import com.podcasty.app.audio.ReplayGainMode
import com.podcasty.app.audio.VoiceEnhancementProfile
import com.podcasty.app.ui.components.ActionListDivider
import com.podcasty.app.ui.components.ActionListDividerStyle
import com.podcasty.app.ui.components.MaterialSymbol
import com.podcasty.app.ui.components.MaterialSymbols
import com.podcasty.app.ui.components.PodcastyBottomSheet
import com.podcasty.app.ui.components.PodcastyCard
import com.podcasty.app.ui.components.PodcastyDialog
import com.podcasty.app.ui.components.PodcastyPillButtonVariant
import com.podcasty.app.ui.components.PodcastyTextField
import com.podcasty.app.ui.components.PodcastyTextFieldSize
import com.podcasty.app.ui.theme.LocalPodcastyColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

@Composable
fun EqualizerBottomSheet(
    state: EqualizerUiState,
    onEnabledChanged: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onBandLevelChanged: (Int, Int) -> Unit,
    onResetBand: (Int) -> Unit,
    onPreampChanged: (Float) -> Unit,
    onAutoClippingProtectionChanged: (Boolean) -> Unit,
    onBassBoostChanged: (Int) -> Unit,
    onVirtualizerChanged: (Int) -> Unit,
    onBalanceChanged: (Float) -> Unit,
    onMonoAudioChanged: (Boolean) -> Unit,
    onSaveCustomPreset: (String) -> Unit,
    onUpdateCustomPreset: (String) -> Unit,
    onRenameCustomPreset: (String, String) -> Unit,
    onDeleteCustomPreset: (String) -> Unit,
    onResetEqualizer: () -> Unit,
    onRestoreDefaults: () -> Unit,
    onDismiss: () -> Unit,
    onUpdateParametricBand: (
        bandIndex: Int,
        enabled: Boolean?,
        filterType: ParametricFilterType?,
        frequencyHz: Float?,
        gainDb: Float?,
        q: Float?,
    ) -> Unit = { _, _, _, _, _, _ -> },
    onLimiterEnabledChanged: (Boolean) -> Unit = {},
    onDuplicatePreset: (String) -> Unit = {},
    onImportAutoEqText: (String) -> Boolean = { false },
    onExportAutoEqText: () -> String = { "" },
    onApplyAutoEqProfile: (AutoEqHeadphoneProfile) -> Unit = {},
    onClearAutoEqProfile: () -> Unit = {},
    onAutoEqAutoSwitchChanged: (Boolean) -> Unit = {},
    onAssignProfileToDevice: () -> Unit = {},
    onAudioProcessingModeChanged: (AudioProcessingMode) -> Unit = {},
    onNormalizationEnabledChanged: (Boolean) -> Unit = {},
    onReplayGainModeChanged: (ReplayGainMode) -> Unit = {},
    onLoudnessNormalizationEnabledChanged: (Boolean) -> Unit = {},
    onTargetLoudnessLufsChanged: (Float) -> Unit = {},
    onTargetPodcastLoudnessLufsChanged: (Float) -> Unit = {},
    onTruePeakCeilingDbChanged: (Float) -> Unit = {},
    onNormalizationPreventClippingChanged: (Boolean) -> Unit = {},
    onNormalizationPreampDbChanged: (Float) -> Unit = {},
    onNormalizationMaxGainDbChanged: (Float) -> Unit = {},
    onVoiceEnhancementEnabledChanged: (Boolean) -> Unit = {},
    onVoiceEnhancementAutoForPodcastsChanged: (Boolean) -> Unit = {},
    onSelectVoiceEnhancementPreset: (String) -> Unit = {},
    onUpdateVoiceEnhancementParameters: (
        rumbleCutoffHz: Float?,
        mudCutDb: Float?,
        clarityGainDb: Float?,
        presenceGainDb: Float?,
        airGainDb: Float?,
        deEsserAmount: Float?,
        compressionAmount: Float?,
        makeupGainDb: Float?,
        limiterCeilingDb: Float?,
    ) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onSaveCustomVoiceProfile: (String) -> Unit = {},
    onDeleteCustomVoiceProfile: (String) -> Unit = {},
) {
    val colors = LocalPodcastyColors.current
    val caps = state.capabilities
    val selectedCustomPreset = remember(state.selectedPresetId, state.customPresets) {
        state.customPresets.firstOrNull { it.id == state.selectedPresetId }
    }

    var showParametricEditor by remember { mutableStateOf(false) }
    var selectedParametricBandIndex by remember { mutableIntStateOf(0) }
    var showAutoEqSection by remember { mutableStateOf(state.activeAutoEqProfile != null) }
    var autoEqQuery by remember { mutableStateOf("") }
    var selectedManufacturer by remember { mutableStateOf("All") }
    var previewAutoEqProfile by remember { mutableStateOf<AutoEqHeadphoneProfile?>(null) }

    var showSaveDialog by remember { mutableStateOf(false) }
    var savePresetName by remember { mutableStateOf("") }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renamePresetName by remember { mutableStateOf("") }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showImportExportDialog by remember { mutableStateOf(false) }
    var importExportText by remember { mutableStateOf("") }
    var showSaveVoiceProfileDialog by remember { mutableStateOf(false) }
    var saveVoiceProfileName by remember { mutableStateOf("") }

    PodcastyBottomSheet(
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MaterialSymbol(MaterialSymbols.GraphicEq, null, size = 20.dp, tint = colors.primary)
                Text(
                    text = stringResource(R.string.player_equalizer_audio),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Master Enable/Disable & Hardware/DSP Capability Status
            PodcastyCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(R.string.eq_master_enable),
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        val subtitle = when {
                            state.audioProcessingMode == AudioProcessingMode.DirectUnprocessed ->
                                "Direct / Unprocessed mode active (bit-transparent bypass)"
                            !caps.isAttached && caps.unavailableReason != null -> caps.unavailableReason
                            !caps.isAttached -> stringResource(R.string.eq_waiting_for_session)
                            !state.enabled -> stringResource(R.string.eq_bypassed_status)
                            state.activeAutoEqProfile != null ->
                                "AutoEQ: ${state.activeAutoEqProfile.fullName} · ${state.connectedOutputDevice.displayName}"
                            else -> buildString {
                                append("10-band Parametric DSP")
                                if (caps.audioSessionId > 0) append(" · #${caps.audioSessionId}")
                                append(" · ${state.connectedOutputDevice.displayName}")
                            }
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.enabled && caps.isSupported) colors.primary else colors.textMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Switch(
                        checked = state.enabled,
                        onCheckedChange = onEnabledChanged,
                    )
                }
            }

            // 2. Real-Time Frequency Response Graph (20 Hz – 20 kHz log scale, -15 dB .. +15 dB)
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Frequency Response (20 Hz – 20 kHz)",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        val modeToggleLabel = if (showParametricEditor) "Parametric (F/G/Q)" else "Graphic 10-Band"
                        EqCompactActionChip(
                            label = modeToggleLabel,
                            symbol = MaterialSymbols.Tune,
                            onClick = { showParametricEditor = !showParametricEditor },
                        )
                    }

                    FrequencyResponseGraph(
                        bands = state.parametricBands,
                        preampDb = if (state.enabled) state.preampDb else 0f,
                        previewBands = previewAutoEqProfile?.filters,
                        sampleRateHz = state.diagnostics.sampleRateHz.takeIf { it > 0 } ?: 48_000,
                        enabled = state.enabled && state.audioProcessingMode != AudioProcessingMode.DirectUnprocessed,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(126.dp),
                    )
                }
            }

            // 3. Presets Selector (Built-in + User Custom Presets + Import/Export/Duplicate)
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.eq_presets_title),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Text(
                            text = when {
                                state.activeAutoEqProfile != null -> "AutoEQ Profile"
                                selectedCustomPreset != null -> stringResource(R.string.eq_custom_badge)
                                else -> stringResource(R.string.eq_builtin_badge)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.allPresets.forEach { preset ->
                            val selected = preset.id == state.selectedPresetId && state.activeAutoEqProfile == null
                            val shape = RoundedCornerShape(20.dp)
                            Box(
                                modifier = Modifier
                                    .clip(shape)
                                    .background(if (selected) colors.primary else colors.glassElevated)
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) colors.primary else colors.borderGlass,
                                        shape = shape,
                                    )
                                    .clickable {
                                        previewAutoEqProfile = null
                                        onSelectPreset(preset.id)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    color = if (selected) colors.onPrimary else colors.textMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Preset management actions (Save, Duplicate, Import/Export, Update/Rename/Delete, Reset, Restore)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EqCompactActionChip(
                            label = stringResource(R.string.eq_save_preset),
                            symbol = MaterialSymbols.Add,
                            onClick = {
                                savePresetName = ""
                                showSaveDialog = true
                            },
                        )
                        EqCompactActionChip(
                            label = "Duplicate",
                            symbol = MaterialSymbols.Add,
                            onClick = { onDuplicatePreset(state.selectedPresetId) },
                        )
                        EqCompactActionChip(
                            label = "Import / Export",
                            symbol = MaterialSymbols.Download,
                            onClick = {
                                importExportText = onExportAutoEqText()
                                showImportExportDialog = true
                            },
                        )
                        if (selectedCustomPreset != null) {
                            EqCompactActionChip(
                                label = stringResource(R.string.eq_update_preset),
                                symbol = MaterialSymbols.Check,
                                onClick = { onUpdateCustomPreset(selectedCustomPreset.id) },
                            )
                            EqCompactActionChip(
                                label = stringResource(R.string.eq_rename_preset),
                                symbol = MaterialSymbols.Edit,
                                onClick = {
                                    renamePresetName = selectedCustomPreset.name
                                    showRenameDialog = true
                                },
                            )
                            EqCompactActionChip(
                                label = stringResource(R.string.eq_delete_preset),
                                symbol = MaterialSymbols.Delete,
                                destructive = true,
                                onClick = { showDeleteConfirm = true },
                            )
                        }
                        EqCompactActionChip(
                            label = stringResource(R.string.eq_reset),
                            symbol = MaterialSymbols.Refresh,
                            onClick = {
                                previewAutoEqProfile = null
                                onResetEqualizer()
                            },
                        )
                        if (state.customPresets.isNotEmpty()) {
                            EqCompactActionChip(
                                label = stringResource(R.string.eq_restore_defaults),
                                symbol = MaterialSymbols.Close,
                                onClick = { showRestoreConfirm = true },
                            )
                        }
                    }
                }
            }

            // 4. Headphone-Specific AutoEQ Calibration (Phase 5)
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "AutoEQ Headphone Calibration",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textMain,
                            )
                            Text(
                                text = state.activeAutoEqProfile?.let {
                                    "${it.fullName} (${it.preampDb} dB preamp · ${it.measurementSource})"
                                } ?: "Measurement-based Harman target headphone profiles (${AutoEqRepository.DatasetVersion})",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.activeAutoEqProfile != null) colors.primary else colors.textMuted,
                            )
                        }
                        EqCompactActionChip(
                            label = if (showAutoEqSection) "Hide" else "Browse (${AutoEqRepository.profiles.size})",
                            symbol = MaterialSymbols.Headphones,
                            onClick = { showAutoEqSection = !showAutoEqSection },
                        )
                    }

                    if (state.activeAutoEqProfile != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            EqCompactActionChip(
                                label = "Bind to ${state.connectedOutputDevice.displayName}",
                                symbol = MaterialSymbols.Check,
                                onClick = onAssignProfileToDevice,
                            )
                            EqCompactActionChip(
                                label = "Clear AutoEQ",
                                symbol = MaterialSymbols.Close,
                                destructive = true,
                                onClick = {
                                    previewAutoEqProfile = null
                                    onClearAutoEqProfile()
                                },
                            )
                        }
                    }

                    if (showAutoEqSection) {
                        PodcastyTextField(
                            value = autoEqQuery,
                            onValueChange = { autoEqQuery = it },
                            placeholder = "Search headphones (Sony, Sennheiser, AirPods, Moondrop, Redmi…)",
                            size = PodcastyTextFieldSize.Small,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AutoEqRepository.manufacturers().forEach { mfg ->
                                val selected = mfg.equals(selectedManufacturer, ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (selected) colors.primary else colors.glassElevated)
                                        .clickable { selectedManufacturer = mfg }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = mfg,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) colors.onPrimary else colors.textMain,
                                    )
                                }
                            }
                        }

                        val matchingProfiles = remember(autoEqQuery, selectedManufacturer) {
                            AutoEqRepository.search(autoEqQuery, selectedManufacturer)
                        }

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            matchingProfiles.take(8).forEach { profile ->
                                val isActive = state.activeAutoEqProfile?.id == profile.id
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isActive) colors.primary.copy(alpha = 0.16f) else colors.glassElevated)
                                        .border(
                                            1.dp,
                                            if (isActive) colors.primary else colors.borderGlass,
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable {
                                            previewAutoEqProfile = null
                                            onApplyAutoEqProfile(profile)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = "${profile.fullName} · ${profile.formFactor}",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.textMain,
                                        )
                                        Text(
                                            text = "${profile.attributionLine} · Preamp ${formatSignedDb(profile.preampDb)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted,
                                        )
                                    }
                                    Text(
                                        text = if (isActive) "Active" else "Apply",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = colors.primary,
                                    )
                                }
                            }
                        }

                        ActionListDivider(style = ActionListDividerStyle.FullWidth)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Auto-switch profile by output device",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = colors.textMain,
                                )
                                Text(
                                    text = "Automatically activates mapped headphone EQ and restores safely on disconnect",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted,
                                )
                            }
                            Switch(
                                checked = state.autoEqAutoSwitchByDevice,
                                onCheckedChange = onAutoEqAutoSwitchChanged,
                            )
                        }
                    }
                }
            }

            // 5. Parametric 10-Band Filter Controls (Graphic Sliders OR Full Parametric F/G/Q/Type Editor)
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .alpha(if (state.enabled) 1f else 0.55f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (showParametricEditor) "Parametric Bands (Freq · Gain · Q · Type)" else stringResource(R.string.eq_bands_title),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Text(
                            text = "-15.0 dB .. +15.0 dB",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }

                    if (showParametricEditor) {
                        ParametricBandInspector(
                            bands = state.parametricBands,
                            selectedBandIndex = selectedParametricBandIndex.coerceIn(0, (state.parametricBands.size - 1).coerceAtLeast(0)),
                            onSelectBand = { selectedParametricBandIndex = it },
                            enabled = state.enabled,
                            onUpdateBand = onUpdateParametricBand,
                            onResetBand = onResetBand,
                        )
                    } else if (!caps.isSupported || caps.bands.isEmpty()) {
                        Text(
                            text = caps.unavailableReason ?: stringResource(R.string.eq_unavailable_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.eq_tap_db_to_reset_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                        val minDb = caps.minGainDb
                        val maxDb = caps.maxGainDb
                        caps.bands.forEach { band ->
                            val currentMb = state.bandLevelsMb.getOrElse(band.index) { 0 }
                                .coerceIn(caps.minGainMb, caps.maxGainMb)
                            val currentDb = currentMb / 100f
                            EqualizerBandRow(
                                band = band,
                                gainDb = currentDb,
                                minDb = minDb,
                                maxDb = maxDb,
                                enabled = state.enabled,
                                onGainChanged = { newDb ->
                                    val newMb = (newDb * 100f).roundToInt().coerceIn(caps.minGainMb, caps.maxGainMb)
                                    onBandLevelChanged(band.index, newMb)
                                },
                                onReset = { onResetBand(band.index) },
                            )
                        }
                    }
                }
            }

            // 6. Preamp (-24..+6 dB), Headroom Management & Transparent Limiter
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .alpha(if (state.enabled) 1f else 0.55f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.eq_preamp_title),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                        )
                        Text(
                            text = formatSignedDb(state.preampDb),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (abs(state.preampDb) > 0.05f) colors.primary else colors.textMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = state.enabled) { onPreampChanged(0f) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Slider(
                        value = state.preampDb.coerceIn(-24f, 6f),
                        onValueChange = onPreampChanged,
                        valueRange = -24f..6f,
                        enabled = state.enabled,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.primary,
                            activeTrackColor = colors.primary,
                            inactiveTrackColor = colors.borderGlass,
                        ),
                    )
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.eq_clipping_protection),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.textMain,
                            )
                            val headroomText = if (state.effectiveHeadroomDb < -0.05f) {
                                stringResource(R.string.eq_headroom_active, formatSignedDb(state.effectiveHeadroomDb))
                            } else {
                                stringResource(R.string.eq_headroom_neutral)
                            }
                            Text(
                                text = headroomText,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Switch(
                            checked = state.autoClippingProtection,
                            onCheckedChange = onAutoClippingProtectionChanged,
                            enabled = state.enabled,
                        )
                    }
                    ActionListDivider(style = ActionListDividerStyle.FullWidth)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Transparent Soft-Knee Limiter",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.textMain,
                            )
                            Text(
                                text = "Prevents inter-sample peaks above -0.35 dBFS without coloring normal dynamics",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Switch(
                            checked = state.limiterEnabled,
                            onCheckedChange = onLimiterEnabledChanged,
                            enabled = state.enabled,
                        )
                    }
                }
            }

            // 7. Audio Quality & Processing Mode + Effects
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Audio Processing Mode",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMain,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AudioProcessingMode.entries.forEach { mode ->
                            val selected = state.audioProcessingMode == mode
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (selected) colors.primary else colors.glassElevated)
                                    .border(1.dp, if (selected) colors.primary else colors.borderGlass, RoundedCornerShape(16.dp))
                                    .clickable { onAudioProcessingModeChanged(mode) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = mode.displayName,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    color = if (selected) colors.onPrimary else colors.textMain,
                                )
                            }
                        }
                    }
                    Text(
                        text = state.audioProcessingMode.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )

                    ActionListDivider(style = ActionListDividerStyle.FullWidth)

                    Text(
                        text = stringResource(R.string.eq_effects_title),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMain,
                    )

                    if (caps.bassBoostSupported) {
                        LabeledEffectSlider(
                            label = stringResource(R.string.eq_bass_boost),
                            valueLabel = "${(state.bassBoostStrength / 10)}%",
                            value = state.bassBoostStrength.toFloat(),
                            range = 0f..1000f,
                            enabled = state.enabled,
                            onValueChange = { onBassBoostChanged(it.roundToInt()) },
                            onReset = { onBassBoostChanged(0) },
                        )
                    }

                    if (caps.virtualizerSupported) {
                        LabeledEffectSlider(
                            label = stringResource(R.string.eq_virtualizer),
                            valueLabel = "${(state.virtualizerStrength / 10)}%",
                            value = state.virtualizerStrength.toFloat(),
                            range = 0f..1000f,
                            enabled = state.enabled,
                            onValueChange = { onVirtualizerChanged(it.roundToInt()) },
                            onReset = { onVirtualizerChanged(0) },
                        )
                    }

                    val balanceText = when {
                        abs(state.balance) < 0.04f -> stringResource(R.string.eq_balance_center)
                        state.balance < 0f -> "L ${(abs(state.balance) * 100f).roundToInt()}%"
                        else -> "R ${(state.balance * 100f).roundToInt()}%"
                    }
                    LabeledEffectSlider(
                        label = stringResource(R.string.eq_channel_balance),
                        valueLabel = balanceText,
                        value = state.balance,
                        range = -1f..1f,
                        enabled = state.enabled,
                        onValueChange = onBalanceChanged,
                        onReset = { onBalanceChanged(0f) },
                    )

                    ActionListDivider(style = ActionListDividerStyle.FullWidth)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.eq_mono_audio),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.textMain,
                            )
                            Text(
                                text = stringResource(R.string.eq_mono_audio_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Switch(
                            checked = state.monoAudio,
                            onCheckedChange = onMonoAudioChanged,
                            enabled = state.enabled,
                        )
                    }
                }
            }

            // 8. ReplayGain & Intelligent Loudness Normalization Card (Feature 1)
            val diag = state.diagnostics
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "ReplayGain & Loudness Normalization",
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textMain,
                            )
                            Text(
                                text = if (state.normalizationEnabled) {
                                    "Active: ${diag.normalizationDecision.summaryBadge} · Target ${state.targetLoudnessLufs.roundToInt()} LUFS (Music) / ${state.targetPodcastLoudnessLufs.roundToInt()} LUFS (Podcast)"
                                } else {
                                    "Consistent volume across songs, albums, and podcast episodes without clipping"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.normalizationEnabled) colors.primary else colors.textMuted,
                            )
                        }
                        Switch(
                            checked = state.normalizationEnabled,
                            onCheckedChange = onNormalizationEnabledChanged,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ReplayGainMode.entries.forEach { rgMode ->
                            val selected = state.replayGainMode == rgMode
                            val shape = RoundedCornerShape(18.dp)
                            Box(
                                modifier = Modifier
                                    .clip(shape)
                                    .background(if (selected) colors.primary else colors.glassElevated)
                                    .border(1.dp, if (selected) colors.primary else colors.borderGlass, shape)
                                    .clickable { onReplayGainModeChanged(rgMode) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = "ReplayGain: ${rgMode.label}",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    color = if (selected) colors.onPrimary else colors.textMain,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "EBU R128 Loudness Normalization",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.textMain,
                            )
                            Text(
                                text = "Analyzes integrated LUFS & True Peak when ReplayGain tags are missing (never double-applied)",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Switch(
                            checked = state.loudnessNormalizationEnabled,
                            onCheckedChange = onLoudnessNormalizationEnabledChanged,
                            enabled = state.normalizationEnabled,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Prevent Clipping (True Peak Ceiling ${formatSignedDb(state.truePeakCeilingDb)} dBTP)",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.textMain,
                            )
                            Text(
                                text = "Limits positive normalization gain using Track/Album Peak & True Peak headrooms",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Switch(
                            checked = state.normalizationPreventClipping,
                            onCheckedChange = onNormalizationPreventClippingChanged,
                            enabled = state.normalizationEnabled,
                        )
                    }

                    LabeledEffectSlider(
                        label = "Target Loudness (Music)",
                        valueLabel = "${String.format(Locale.US, "%.1f", state.targetLoudnessLufs)} LUFS",
                        value = state.targetLoudnessLufs,
                        range = -23f..-11f,
                        enabled = state.normalizationEnabled,
                        onValueChange = { onTargetLoudnessLufsChanged((it * 2f).roundToInt() / 2f) },
                        onReset = { onTargetLoudnessLufsChanged(-14.0f) },
                    )

                    LabeledEffectSlider(
                        label = "Target Loudness (Podcasts)",
                        valueLabel = "${String.format(Locale.US, "%.1f", state.targetPodcastLoudnessLufs)} LUFS",
                        value = state.targetPodcastLoudnessLufs,
                        range = -23f..-12f,
                        enabled = state.normalizationEnabled,
                        onValueChange = { onTargetPodcastLoudnessLufsChanged((it * 2f).roundToInt() / 2f) },
                        onReset = { onTargetPodcastLoudnessLufsChanged(-16.0f) },
                    )

                    LabeledEffectSlider(
                        label = "Normalization Pre-Amplification",
                        valueLabel = formatSignedDb(state.normalizationPreampDb),
                        value = state.normalizationPreampDb,
                        range = -6f..6f,
                        enabled = state.normalizationEnabled,
                        onValueChange = onNormalizationPreampDbChanged,
                        onReset = { onNormalizationPreampDbChanged(0f) },
                    )

                    LabeledEffectSlider(
                        label = "Maximum Positive Gain",
                        valueLabel = "+${String.format(Locale.US, "%.1f", state.normalizationMaxGainDb)} dB",
                        value = state.normalizationMaxGainDb,
                        range = 3f..18f,
                        enabled = state.normalizationEnabled,
                        onValueChange = { onNormalizationMaxGainDbChanged(it.roundToInt().toFloat()) },
                        onReset = { onNormalizationMaxGainDbChanged(12f) },
                    )
                }
            }

            // 9. Professional Voice Enhancement Card (Feature 2)
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Professional Voice Enhancement",
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textMain,
                            )
                            val voiceStatus = when {
                                state.isVoiceEnhancementEffectivelyActive ->
                                    "Active (${state.activeVoiceProfile.name}) · Rumble HPF ${state.activeVoiceProfile.rumbleCutoffHz.roundToInt()} Hz + De-Esser + Speech DRC"
                                state.voiceEnhancementAutoForPodcasts ->
                                    "Standby (Auto-activates for podcasts · Off for music)"
                                else ->
                                    "Off (Bit-transparent bypass)"
                            }
                            Text(
                                text = voiceStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.isVoiceEnhancementEffectivelyActive) colors.primary else colors.textMuted,
                            )
                        }
                        Switch(
                            checked = state.voiceEnhancementEnabled,
                            onCheckedChange = onVoiceEnhancementEnabledChanged,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Auto-Activate for Podcasts Only",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.textMain,
                            )
                            Text(
                                text = "Automatically enables voice clarity & leveling for podcasts while keeping music untouched",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Switch(
                            checked = state.voiceEnhancementAutoForPodcasts,
                            onCheckedChange = onVoiceEnhancementAutoForPodcastsChanged,
                        )
                    }

                    // Voice Enhancement Presets Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.allVoiceProfiles.forEach { profile ->
                            val selected = profile.id == state.selectedVoicePresetId
                            val shape = RoundedCornerShape(18.dp)
                            Box(
                                modifier = Modifier
                                    .clip(shape)
                                    .background(if (selected) colors.primary else colors.glassElevated)
                                    .border(1.dp, if (selected) colors.primary else colors.borderGlass, shape)
                                    .clickable { onSelectVoiceEnhancementPreset(profile.id) }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = profile.name,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    color = if (selected) colors.onPrimary else colors.textMain,
                                )
                            }
                        }
                    }

                    Text(
                        text = state.activeVoiceProfile.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                    )

                    val vp = state.activeVoiceProfile
                    val voiceControlsEnabled = state.voiceEnhancementEnabled || state.voiceEnhancementAutoForPodcasts
                    LabeledEffectSlider(
                        label = "Low-Frequency Rumble Cut (High-Pass)",
                        valueLabel = "${vp.rumbleCutoffHz.roundToInt()} Hz",
                        value = vp.rumbleCutoffHz,
                        range = 45f..150f,
                        enabled = voiceControlsEnabled,
                        onValueChange = { onUpdateVoiceEnhancementParameters(it, null, null, null, null, null, null, null, null) },
                        onReset = { onUpdateVoiceEnhancementParameters(85f, null, null, null, null, null, null, null, null) },
                    )
                    LabeledEffectSlider(
                        label = "Speech Clarity & Vocal Presence",
                        valueLabel = formatSignedDb(vp.presenceGainDb),
                        value = vp.presenceGainDb,
                        range = 0f..7f,
                        enabled = voiceControlsEnabled,
                        onValueChange = {
                            onUpdateVoiceEnhancementParameters(null, null, (it * 0.85f), it, null, null, null, null, null)
                        },
                        onReset = {
                            onUpdateVoiceEnhancementParameters(null, null, 2.8f, 3.2f, null, null, null, null, null)
                        },
                    )
                    LabeledEffectSlider(
                        label = "Dynamic De-Esser (Sibilance Control)",
                        valueLabel = "${(vp.deEsserAmount * 100f).roundToInt()}%",
                        value = vp.deEsserAmount,
                        range = 0f..1f,
                        enabled = voiceControlsEnabled,
                        onValueChange = { onUpdateVoiceEnhancementParameters(null, null, null, null, null, it, null, null, null) },
                        onReset = { onUpdateVoiceEnhancementParameters(null, null, null, null, null, 0.35f, null, null, null) },
                    )
                    LabeledEffectSlider(
                        label = "Speech Dynamic Range Leveler (DRC)",
                        valueLabel = "${(vp.compressionAmount * 100f).roundToInt()}% (+${String.format(Locale.US, "%.1f", vp.makeupGainDb)} dB)",
                        value = vp.compressionAmount,
                        range = 0f..1f,
                        enabled = voiceControlsEnabled,
                        onValueChange = {
                            onUpdateVoiceEnhancementParameters(null, null, null, null, null, null, it, (it * 5.0f).coerceIn(0f, 6f), null)
                        },
                        onReset = {
                            onUpdateVoiceEnhancementParameters(null, null, null, null, null, null, 0.40f, 2.0f, null)
                        },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        EqCompactActionChip(
                            label = "Save Voice Profile",
                            symbol = MaterialSymbols.Add,
                            onClick = {
                                saveVoiceProfileName = ""
                                showSaveVoiceProfileDialog = true
                            },
                        )
                        if (!vp.isBuiltIn && vp.id.startsWith("voice_user_")) {
                            EqCompactActionChip(
                                label = "Delete Profile",
                                symbol = MaterialSymbols.Delete,
                                destructive = true,
                                onClick = { onDeleteCustomVoiceProfile(vp.id) },
                            )
                        }
                    }
                }
            }

            // 10. Verified Audio Pipeline Diagnostics Card (Phase 7)
            PodcastyCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Audio Pipeline Diagnostics",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMain,
                    )
                    val codecText = diag.codecMimeType?.substringAfter('/')?.uppercase(Locale.US) ?: "IDLE"
                    val rateText = if (diag.sampleRateHz > 0) "${diag.sampleRateHz} Hz" else "—"
                    val chText = when (diag.channelCount) {
                        1 -> "Mono (1ch)"
                        2 -> "Stereo (2ch)"
                        in 3..16 -> "${diag.channelCount} Channels"
                        else -> "—"
                    }
                    val activePresetLabel = state.activeAutoEqProfile?.fullName
                        ?: state.allPresets.firstOrNull { it.id == state.selectedPresetId }?.name
                        ?: "Custom"
                    DiagnosticKeyValueRow("Source Codec & Decoder", "$codecText · ${diag.effectiveDecoderLabel}")
                    DiagnosticKeyValueRow("Output Sink Format", "${diag.encodingLabel} · $rateText · $chText")
                    DiagnosticKeyValueRow("Audio Output Route", "${state.connectedOutputDevice.displayName} (${state.connectedOutputDevice.typeLabel})")
                    DiagnosticKeyValueRow("Processing Mode", state.audioProcessingMode.displayName)
                    DiagnosticKeyValueRow(
                        "Volume Normalization",
                        if (state.normalizationEnabled) diag.normalizationDecision.summaryBadge else "Off",
                    )
                    DiagnosticKeyValueRow(
                        "Voice Enhancement",
                        if (diag.voiceEnhancementActive) "Active (${diag.activeVoiceProfileName})" else "Bypassed",
                    )
                    DiagnosticKeyValueRow(
                        "Active EQ / AutoEQ",
                        if (state.enabled && state.audioProcessingMode != AudioProcessingMode.DirectUnprocessed) {
                            "$activePresetLabel (Headroom ${formatSignedDb(state.effectiveHeadroomDb)})"
                        } else {
                            "Bypassed (Bit-Transparent)"
                        },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    // Save custom preset dialog
    if (showSaveDialog) {
        PodcastyDialog(
            title = stringResource(R.string.eq_save_preset_dialog_title),
            description = stringResource(R.string.eq_save_preset_dialog_desc),
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showSaveDialog = false },
            confirmLabel = stringResource(R.string.save),
            onConfirm = {
                if (savePresetName.isNotBlank()) {
                    onSaveCustomPreset(savePresetName)
                    showSaveDialog = false
                }
            },
            confirmVariant = PodcastyPillButtonVariant.Primary,
            content = {
                PodcastyTextField(
                    value = savePresetName,
                    onValueChange = { savePresetName = it.take(36) },
                    placeholder = stringResource(R.string.eq_preset_name_placeholder),
                    size = PodcastyTextFieldSize.Small,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }

    // Import / Export AutoEQ ParametricEQ.txt dialog
    if (showImportExportDialog) {
        PodcastyDialog(
            title = "Import / Export Parametric EQ",
            description = "Paste an AutoEq ParametricEQ.txt configuration (Preamp + Filter lines) or copy the current preset below.",
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showImportExportDialog = false },
            confirmLabel = "Apply Imported EQ",
            onConfirm = {
                if (importExportText.isNotBlank()) {
                    onImportAutoEqText(importExportText)
                    showImportExportDialog = false
                }
            },
            confirmVariant = PodcastyPillButtonVariant.Primary,
            content = {
                PodcastyTextField(
                    value = importExportText,
                    onValueChange = { importExportText = it },
                    placeholder = "Preamp: -6.2 dB\nFilter 1: ON LS Fc 105 Hz Gain -3.5 dB Q 0.71",
                    size = PodcastyTextFieldSize.Small,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }

    // Rename custom preset dialog
    if (showRenameDialog && selectedCustomPreset != null) {
        PodcastyDialog(
            title = stringResource(R.string.eq_rename_preset),
            description = stringResource(R.string.eq_rename_preset_desc),
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showRenameDialog = false },
            confirmLabel = stringResource(R.string.save),
            onConfirm = {
                if (renamePresetName.isNotBlank()) {
                    onRenameCustomPreset(selectedCustomPreset.id, renamePresetName)
                    showRenameDialog = false
                }
            },
            confirmVariant = PodcastyPillButtonVariant.Primary,
            content = {
                PodcastyTextField(
                    value = renamePresetName,
                    onValueChange = { renamePresetName = it.take(36) },
                    placeholder = stringResource(R.string.eq_preset_name_placeholder),
                    size = PodcastyTextFieldSize.Small,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }

    // Delete custom preset confirmation
    if (showDeleteConfirm && selectedCustomPreset != null) {
        PodcastyDialog(
            title = stringResource(R.string.eq_delete_preset),
            description = stringResource(R.string.eq_delete_preset_confirm, selectedCustomPreset.name),
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showDeleteConfirm = false },
            confirmLabel = stringResource(R.string.eq_delete_preset),
            onConfirm = {
                onDeleteCustomPreset(selectedCustomPreset.id)
                showDeleteConfirm = false
            },
            confirmVariant = PodcastyPillButtonVariant.Destructive,
        )
    }

    // Restore default presets confirmation
    if (showRestoreConfirm) {
        PodcastyDialog(
            title = stringResource(R.string.eq_restore_defaults),
            description = stringResource(R.string.eq_restore_defaults_confirm),
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showRestoreConfirm = false },
            confirmLabel = stringResource(R.string.eq_restore_defaults),
            onConfirm = {
                onRestoreDefaults()
                showRestoreConfirm = false
            },
            confirmVariant = PodcastyPillButtonVariant.Destructive,
        )
    }

    if (showSaveVoiceProfileDialog) {
        PodcastyDialog(
            title = "Save Voice Enhancement Profile",
            description = "Save your current rumble filter, clarity, de-esser, and dynamic range settings as a custom voice profile.",
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showSaveVoiceProfileDialog = false },
            confirmLabel = stringResource(R.string.save),
            onConfirm = {
                if (saveVoiceProfileName.isNotBlank()) {
                    onSaveCustomVoiceProfile(saveVoiceProfileName)
                    showSaveVoiceProfileDialog = false
                }
            },
            confirmVariant = PodcastyPillButtonVariant.Primary,
            content = {
                PodcastyTextField(
                    value = saveVoiceProfileName,
                    onValueChange = { saveVoiceProfileName = it.take(36) },
                    placeholder = "Profile name (e.g., Interview Clarity)",
                    size = PodcastyTextFieldSize.Small,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }
}

@Composable
private fun FrequencyResponseGraph(
    bands: List<ParametricBand>,
    preampDb: Float,
    previewBands: List<ParametricBand>?,
    sampleRateHz: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalPodcastyColors.current
    val responsePoints = remember(bands, preampDb, sampleRateHz, enabled) {
        if (!enabled) {
            listOf(20f to 0f, 20_000f to 0f)
        } else {
            ParametricBiquadMath.computeFrequencyResponseCurveDb(
                bands = bands,
                preampDb = 0f,
                sampleRateHz = sampleRateHz,
                pointCount = 96,
            )
        }
    }
    val previewPoints = remember(previewBands, sampleRateHz) {
        previewBands?.let {
            ParametricBiquadMath.computeFrequencyResponseCurveDb(
                bands = it,
                preampDb = 0f,
                sampleRateHz = sampleRateHz,
                pointCount = 96,
            )
        }
    }

    val primaryColor = colors.primary
    val borderColor = colors.borderGlass
    val subtleColor = colors.textMuted.copy(alpha = 0.45f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.glassElevated)
            .border(1.dp, colors.borderGlass, RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(114.dp)) {
            val w = size.width
            val h = size.height
            val midY = h * 0.5f
            val maxDbRange = 16f

            // Horizontal dB grid lines (-12, -6, 0, +6, +12 dB)
            listOf(-12f, -6f, 0f, 6f, 12f).forEach { db ->
                val y = (midY - (db / maxDbRange) * (h * 0.44f)).coerceIn(0f, h)
                drawLine(
                    color = if (db == 0f) subtleColor else borderColor,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = if (db == 0f) 1.5f else 1f,
                )
            }

            // Vertical log-frequency grid lines (31, 125, 500, 1k, 4k, 16k Hz)
            val logMin = ln(20.0)
            val logMax = ln(20_000.0)
            listOf(31.0, 125.0, 500.0, 1_000.0, 4_000.0, 16_000.0).forEach { freq ->
                val x = (((ln(freq) - logMin) / (logMax - logMin)).toFloat() * w).coerceIn(0f, w)
                drawLine(
                    color = borderColor,
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = 1f,
                )
            }

            if (responsePoints.size >= 2) {
                val strokePath = Path()
                val fillPath = Path()
                responsePoints.forEachIndexed { idx, (freq, db) ->
                    val x = (((ln(freq.coerceIn(20f, 20_000f).toDouble()) - logMin) / (logMax - logMin)).toFloat() * w)
                        .coerceIn(0f, w)
                    val y = (midY - (db.coerceIn(-maxDbRange, maxDbRange) / maxDbRange) * (h * 0.44f))
                        .coerceIn(2f, h - 2f)
                    if (idx == 0) {
                        strokePath.moveTo(x, y)
                        fillPath.moveTo(x, midY)
                        fillPath.lineTo(x, y)
                    } else {
                        strokePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                }
                fillPath.lineTo(w, midY)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = 0.28f),
                            primaryColor.copy(alpha = 0.04f),
                        ),
                    ),
                )
                drawPath(
                    path = strokePath,
                    color = primaryColor,
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            if (previewPoints != null && previewPoints.size >= 2) {
                val previewPath = Path()
                previewPoints.forEachIndexed { idx, (freq, db) ->
                    val x = (((ln(freq.coerceIn(20f, 20_000f).toDouble()) - logMin) / (logMax - logMin)).toFloat() * w)
                        .coerceIn(0f, w)
                    val y = (midY - (db.coerceIn(-maxDbRange, maxDbRange) / maxDbRange) * (h * 0.44f))
                        .coerceIn(2f, h - 2f)
                    if (idx == 0) previewPath.moveTo(x, y) else previewPath.lineTo(x, y)
                }
                drawPath(
                    path = previewPath,
                    color = subtleColor,
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
    }
}

@Composable
private fun ParametricBandInspector(
    bands: List<ParametricBand>,
    selectedBandIndex: Int,
    onSelectBand: (Int) -> Unit,
    enabled: Boolean,
    onUpdateBand: (
        bandIndex: Int,
        enabled: Boolean?,
        filterType: ParametricFilterType?,
        frequencyHz: Float?,
        gainDb: Float?,
        q: Float?,
    ) -> Unit,
    onResetBand: (Int) -> Unit,
) {
    val colors = LocalPodcastyColors.current
    val activeBand = bands.getOrNull(selectedBandIndex) ?: return

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Band selector pills (1..10)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            bands.forEachIndexed { idx, band ->
                val selected = idx == selectedBandIndex
                val shape = RoundedCornerShape(14.dp)
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) colors.primary else colors.glassElevated)
                        .border(1.dp, if (selected) colors.primary else colors.borderGlass, shape)
                        .clickable { onSelectBand(idx) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "B${idx + 1} · ${EqualizerBandInfo.formatFrequencyLabel(band.frequencyHz.roundToInt())}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = if (selected) colors.onPrimary else if (band.enabled) colors.textMain else colors.textMuted,
                    )
                }
            }
        }

        // Band enable + filter type selector + reset
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Switch(
                    checked = activeBand.enabled,
                    onCheckedChange = { onUpdateBand(selectedBandIndex, it, null, null, null, null) },
                    enabled = enabled,
                )
                Text(
                    text = "Band ${selectedBandIndex + 1} (${activeBand.filterType.displayName})",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textMain,
                )
            }
            EqCompactActionChip(
                label = "Reset Band",
                symbol = MaterialSymbols.Refresh,
                onClick = { onResetBand(selectedBandIndex) },
            )
        }

        // Filter type chips (Peaking, Low Shelf, High Shelf, Low-Pass, High-Pass, Notch)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ParametricFilterType.entries.forEach { type ->
                val selected = activeBand.filterType == type
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) colors.primary else colors.glassElevated)
                        .clickable(enabled = enabled) {
                            onUpdateBand(selectedBandIndex, null, type, null, null, null)
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "${type.shortCode} · ${type.displayName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) colors.onPrimary else colors.textMain,
                    )
                }
            }
        }

        // Log-scaled Frequency slider (20 Hz .. 20 kHz)
        val logMin = ln(ParametricBiquadMath.MinFrequencyHz.toDouble()).toFloat()
        val logMax = ln(ParametricBiquadMath.MaxFrequencyHz.toDouble()).toFloat()
        val currentLogFreq = ln(activeBand.frequencyHz.coerceIn(20f, 20_000f).toDouble()).toFloat()
        LabeledEffectSlider(
            label = "Frequency (Fc)",
            valueLabel = EqualizerBandInfo.formatFrequencyWithUnit(activeBand.frequencyHz.roundToInt()),
            value = currentLogFreq,
            range = logMin..logMax,
            enabled = enabled && activeBand.enabled,
            onValueChange = { logVal ->
                val hz = exp(logVal.toDouble()).toFloat().coerceIn(20f, 20_000f)
                onUpdateBand(selectedBandIndex, null, null, hz, null, null)
            },
            onReset = {
                val defaultHz = ParametricBiquadMath.DefaultTenBandFrequencies.getOrElse(selectedBandIndex) { 1000f }
                onUpdateBand(selectedBandIndex, null, null, defaultHz, null, null)
            },
        )

        // Gain slider (-15 dB .. +15 dB)
        LabeledEffectSlider(
            label = "Gain",
            valueLabel = formatSignedDb(activeBand.gainDb),
            value = activeBand.gainDb,
            range = ParametricBiquadMath.MinUiGainDb..ParametricBiquadMath.MaxUiGainDb,
            enabled = enabled && activeBand.enabled,
            onValueChange = { raw ->
                val snapped = if (abs(raw) < 0.15f) 0f else (raw * 10f).roundToInt() / 10f
                onUpdateBand(selectedBandIndex, null, null, null, snapped, null)
            },
            onReset = { onUpdateBand(selectedBandIndex, null, null, null, 0f, null) },
        )

        // Q-Factor slider (0.1 .. 10.0)
        LabeledEffectSlider(
            label = "Q Factor (Bandwidth)",
            valueLabel = String.format(Locale.US, "Q %.2f", activeBand.q),
            value = activeBand.q,
            range = ParametricBiquadMath.MinQ..ParametricBiquadMath.MaxQ,
            enabled = enabled && activeBand.enabled,
            onValueChange = { rawQ ->
                val roundedQ = (rawQ * 20f).roundToInt() / 20f
                onUpdateBand(selectedBandIndex, null, null, null, null, roundedQ)
            },
            onReset = {
                onUpdateBand(selectedBandIndex, null, null, null, null, ParametricBiquadMath.DefaultQ)
            },
        )
    }
}

@Composable
private fun DiagnosticKeyValueRow(label: String, value: String) {
    val colors = LocalPodcastyColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textMain,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EqualizerBandRow(
    band: EqualizerBandInfo,
    gainDb: Float,
    minDb: Float,
    maxDb: Float,
    enabled: Boolean,
    onGainChanged: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    val freqLabel = EqualizerBandInfo.formatFrequencyWithUnit(band.centerFreqHz)
    val dbLabel = formatSignedDb(gainDb)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = freqLabel,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textMain,
            maxLines = 1,
            modifier = Modifier.width(64.dp),
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(12.dp)
                    .background(colors.borderGlass, RoundedCornerShape(1.dp)),
            )
            Slider(
                value = gainDb.coerceIn(minDb, maxDb),
                onValueChange = { raw ->
                    val snapped = if (abs(raw) < 0.25f) 0f else (raw * 2f).roundToInt() / 2f
                    onGainChanged(snapped)
                },
                valueRange = minDb..maxDb,
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = "$freqLabel $dbLabel" },
                colors = SliderDefaults.colors(
                    thumbColor = colors.primary,
                    activeTrackColor = colors.primary,
                    inactiveTrackColor = colors.borderGlass,
                ),
            )
        }
        Text(
            text = dbLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (abs(gainDb) > 0.05f) FontWeight.Bold else FontWeight.Normal,
                fontSize = 11.sp,
            ),
            color = if (abs(gainDb) > 0.05f) colors.primary else colors.textMuted,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier
                .width(56.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(enabled = enabled, onClick = onReset)
                .padding(vertical = 6.dp, horizontal = 4.dp),
        )
    }
}

@Composable
private fun LabeledEffectSlider(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.textMain,
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = enabled, onClick = onReset)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = colors.primary,
                activeTrackColor = colors.primary,
                inactiveTrackColor = colors.borderGlass,
            ),
        )
    }
}

@Composable
private fun EqCompactActionChip(
    label: String,
    symbol: String,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalPodcastyColors.current
    val tint = if (destructive) colors.primary else colors.textMain
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(colors.glassElevated)
            .border(1.dp, colors.borderGlass, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        MaterialSymbol(symbol, null, size = 15.dp, tint = tint)
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = tint,
            maxLines = 1,
        )
    }
}

private fun formatSignedDb(db: Float): String {
    val cleaned = if (abs(db) < 0.05f) 0f else db
    return if (cleaned > 0f) {
        String.format(Locale.US, "+%.1f dB", cleaned)
    } else {
        String.format(Locale.US, "%.1f dB", cleaned)
    }
}
