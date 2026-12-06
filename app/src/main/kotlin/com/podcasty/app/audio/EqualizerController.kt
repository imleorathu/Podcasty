/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.podcasty.app.data.PodcastPreferencesRepository
import com.podcasty.app.database.EqualizerPresetEntity
import com.podcasty.app.database.PodcastyDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Coordinates the 10-band Parametric Equalizer, AutoEQ Headphone Calibration, per-audio-output-device
 * preset switching, Audio Processing Modes, Room custom preset persistence, DataStore settings
 * persistence, and live [PodcastyAudioEffectsEngine] updates.
 */
@OptIn(UnstableApi::class)
class EqualizerController(
    private val engine: PodcastyAudioEffectsEngine,
    private val preferences: PodcastPreferencesRepository,
    private val dao: PodcastyDao,
    private val context: Context? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var persistJob: Job? = null
    private var initializedFromPrefs = false

    // Remembers speaker/fallback EQ state before an automatic headphone profile switch
    // so disconnecting headphones restores safely without unexpected volume spikes.
    private var preAutoSwitchState: Triple<String, Float, List<ParametricBand>>? = null

    private val _uiState = MutableStateFlow(
        EqualizerUiState(
            capabilities = engine.capabilities.value,
            diagnostics = engine.diagnostics.value,
        ),
    )
    val uiState: StateFlow<EqualizerUiState> = _uiState.asStateFlow()

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshConnectedAudioDevice(handleAutoSwitch = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refreshConnectedAudioDevice(handleAutoSwitch = true)
        }
    }

    init {
        context?.getSystemService(AudioManager::class.java)
            ?.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))

        // Hydrate persisted state once on startup and apply immediately without clobbering live capabilities
        scope.launch {
            val settings = preferences.settings.first()
            val customEntities = dao.getAllEqualizerPresets()
            val customPresets = customEntities.map { it.toDomain() }
            val customVoiceEntities = dao.getAllVoiceEnhancementProfiles()
            val customVoiceProfiles = customVoiceEntities.map { it.toDomain() }
            val latestCaps = engine.capabilities.value
            val latestDiag = engine.diagnostics.value
            val resolvedBands = resolveInitialBands(
                presetId = settings.eqPresetId,
                savedCsv = settings.eqBandLevelsCsv,
                customPresets = customPresets,
                capabilities = latestCaps,
            )
            val savedAutoEq = AutoEqRepository.findById(settings.autoEqProfileId)
            val savedParametric = decodeParametricBands(settings.eqParametricBandsJson)
                ?: savedAutoEq?.filters
                ?: BuiltInEqualizerPresets.resolveParametricBands(settings.eqPresetId, latestCaps, resolvedBands)
            val deviceMappings = decodeDeviceMappings(settings.autoEqDeviceMappingsJson)
            val procMode = AudioProcessingMode.fromId(settings.audioProcessingMode)
            val resolvedVoiceProfile = BuiltInVoiceEnhancementPresets.findById(settings.voiceEnhancementPresetId)
                ?: customVoiceProfiles.firstOrNull { it.id == settings.voiceEnhancementPresetId }
                ?: VoiceEnhancementProfile(
                    id = BuiltInVoiceEnhancementPresets.CustomVoiceId,
                    name = "Custom Voice",
                    description = "Customized speech enhancement chain",
                    isBuiltIn = false,
                    rumbleCutoffHz = settings.voiceRumbleCutoffHz,
                    mudCutDb = settings.voiceMudCutDb,
                    clarityGainDb = settings.voiceClarityGainDb,
                    presenceGainDb = settings.voicePresenceGainDb,
                    airGainDb = settings.voiceAirGainDb,
                    deEsserAmount = settings.voiceDeEsserAmount,
                    compressionAmount = settings.voiceCompressionAmount,
                    makeupGainDb = settings.voiceMakeupGainDb,
                    limiterCeilingDb = settings.voiceLimiterCeilingDb,
                )

            _uiState.update { current ->
                val caps = if (engine.capabilities.value.isAttached) engine.capabilities.value else current.capabilities
                val bands = if (caps.bandCount > 0 && resolvedBands.size != caps.bandCount) {
                    resolveInitialBands(settings.eqPresetId, settings.eqBandLevelsCsv, customPresets, caps)
                } else {
                    resolvedBands
                }
                current.copy(
                    enabled = settings.eqEnabled,
                    selectedPresetId = settings.eqPresetId,
                    bandLevelsMb = bands,
                    parametricBands = savedParametric,
                    preampDb = settings.eqPreampDb,
                    autoClippingProtection = settings.eqAutoClippingProtection,
                    limiterEnabled = settings.eqLimiterEnabled,
                    effectiveHeadroomDb = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                        eqEnabled = settings.eqEnabled,
                        autoClippingProtection = settings.eqAutoClippingProtection,
                        bandLevelsMb = bands,
                        parametricBands = savedParametric,
                    ),
                    bassBoostStrength = settings.eqBassBoostStrength,
                    virtualizerStrength = settings.eqVirtualizerStrength,
                    balance = settings.eqBalance,
                    monoAudio = settings.eqMonoAudio,
                    activeAutoEqProfile = savedAutoEq,
                    autoEqAutoSwitchByDevice = settings.autoEqAutoSwitchByDevice,
                    devicePresetMappings = deviceMappings,
                    audioProcessingMode = procMode,
                    capabilities = caps,
                    customPresets = customPresets,
                    diagnostics = if (engine.diagnostics.value.audioSessionId > 0) engine.diagnostics.value else latestDiag,
                    normalizationEnabled = settings.normalizationEnabled,
                    replayGainMode = ReplayGainMode.fromId(settings.replayGainMode),
                    loudnessNormalizationEnabled = settings.loudnessNormalizationEnabled,
                    targetLoudnessLufs = settings.targetLoudnessLufs,
                    targetPodcastLoudnessLufs = settings.targetPodcastLoudnessLufs,
                    truePeakCeilingDb = settings.truePeakCeilingDb,
                    normalizationPreventClipping = settings.normalizationPreventClipping,
                    normalizationPreampDb = settings.normalizationPreampDb,
                    normalizationMaxGainDb = settings.normalizationMaxGainDb,
                    voiceEnhancementEnabled = settings.voiceEnhancementEnabled,
                    voiceEnhancementAutoForPodcasts = settings.voiceEnhancementAutoForPodcasts,
                    selectedVoicePresetId = settings.voiceEnhancementPresetId,
                    activeVoiceProfile = resolvedVoiceProfile,
                    customVoiceProfiles = customVoiceProfiles,
                )
            }
            initializedFromPrefs = true
            refreshConnectedAudioDevice(handleAutoSwitch = false)
            pushStateToEngine(_uiState.value)
        }

        // Observe hardware capability updates (e.g. when ExoPlayer attaches audioSessionId)
        scope.launch {
            engine.capabilities.collect { caps ->
                _uiState.update { current ->
                    val updatedBands = when {
                        caps.bandCount <= 0 -> current.bandLevelsMb
                        current.bandLevelsMb.size == caps.bandCount ->
                            current.bandLevelsMb.map { it.coerceIn(caps.minGainMb, caps.maxGainMb) }
                        else -> resolveInitialBands(
                            presetId = current.selectedPresetId,
                            savedCsv = BuiltInEqualizerPresets.encodeCsvInts(current.bandLevelsMb),
                            customPresets = current.customPresets,
                            capabilities = caps,
                        )
                    }
                    val headroom = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                        eqEnabled = current.enabled,
                        autoClippingProtection = current.autoClippingProtection,
                        bandLevelsMb = updatedBands,
                        parametricBands = current.parametricBands,
                    )
                    current.copy(
                        capabilities = caps,
                        bandLevelsMb = updatedBands,
                        effectiveHeadroomDb = headroom,
                    )
                }
                if (initializedFromPrefs && caps.isAttached) {
                    pushStateToEngine(_uiState.value)
                }
            }
        }

        // Observe live audio diagnostics from Media3 sink
        scope.launch {
            engine.diagnostics.collect { diag ->
                _uiState.update { it.copy(diagnostics = diag) }
            }
        }

        // Observe Room-persisted user custom presets
        scope.launch {
            dao.observeEqualizerPresets().collect { entities ->
                val customPresets = entities.map { it.toDomain() }
                _uiState.update { it.copy(customPresets = customPresets) }
            }
        }

        // Observe Room-persisted user custom voice enhancement profiles
        scope.launch {
            dao.observeVoiceEnhancementProfiles().collect { entities ->
                val profiles = entities.map { it.toDomain() }
                _uiState.update { it.copy(customVoiceProfiles = profiles) }
            }
        }

        // Keep normalization & voice enhancement settings synchronized if changed from Settings screen
        scope.launch {
            preferences.settings.collect { settings ->
                if (!initializedFromPrefs) return@collect
                _uiState.update { current ->
                    val nextMode = ReplayGainMode.fromId(settings.replayGainMode)
                    if (current.normalizationEnabled == settings.normalizationEnabled &&
                        current.replayGainMode == nextMode &&
                        current.loudnessNormalizationEnabled == settings.loudnessNormalizationEnabled &&
                        current.targetLoudnessLufs == settings.targetLoudnessLufs &&
                        current.targetPodcastLoudnessLufs == settings.targetPodcastLoudnessLufs &&
                        current.truePeakCeilingDb == settings.truePeakCeilingDb &&
                        current.normalizationPreventClipping == settings.normalizationPreventClipping &&
                        current.normalizationPreampDb == settings.normalizationPreampDb &&
                        current.normalizationMaxGainDb == settings.normalizationMaxGainDb &&
                        current.voiceEnhancementEnabled == settings.voiceEnhancementEnabled &&
                        current.voiceEnhancementAutoForPodcasts == settings.voiceEnhancementAutoForPodcasts
                    ) {
                        current
                    } else {
                        current.copy(
                            normalizationEnabled = settings.normalizationEnabled,
                            replayGainMode = nextMode,
                            loudnessNormalizationEnabled = settings.loudnessNormalizationEnabled,
                            targetLoudnessLufs = settings.targetLoudnessLufs,
                            targetPodcastLoudnessLufs = settings.targetPodcastLoudnessLufs,
                            truePeakCeilingDb = settings.truePeakCeilingDb,
                            normalizationPreventClipping = settings.normalizationPreventClipping,
                            normalizationPreampDb = settings.normalizationPreampDb,
                            normalizationMaxGainDb = settings.normalizationMaxGainDb,
                            voiceEnhancementEnabled = settings.voiceEnhancementEnabled,
                            voiceEnhancementAutoForPodcasts = settings.voiceEnhancementAutoForPodcasts,
                        )
                    }
                }
                pushStateToEngine(_uiState.value)
            }
        }
    }

    fun refreshConnectedAudioDevice(handleAutoSwitch: Boolean = true) {
        val detected = queryActiveOutputDevice()
        val prevDevice = _uiState.value.connectedOutputDevice
        _uiState.update { it.copy(connectedOutputDevice = detected) }
        engine.updateTrackAudioDiagnostics(
            codecMimeType = null,
            sampleRateHz = 0,
            channelCount = 0,
            pcmEncoding = 0,
            audioSessionId = 0,
            outputDeviceName = detected.displayName,
            outputDeviceTypeLabel = detected.typeLabel,
        )
        if (!handleAutoSwitch || !initializedFromPrefs || detected.deviceKey == prevDevice.deviceKey) return

        val current = _uiState.value
        if (!current.autoEqAutoSwitchByDevice) return

        if (detected.isHeadphoneOrExternal) {
            val mappedTarget = current.devicePresetMappings[detected.deviceKey]
            val autoMatchedProfile = if (mappedTarget != null) {
                AutoEqRepository.findById(mappedTarget)
            } else {
                AutoEqRepository.matchProfileForDeviceName(detected.displayName)
            }
            if (autoMatchedProfile != null) {
                if (preAutoSwitchState == null) {
                    preAutoSwitchState = Triple(
                        current.selectedPresetId,
                        current.preampDb,
                        current.parametricBands,
                    )
                }
                applyAutoEqProfile(autoMatchedProfile)
            } else if (mappedTarget != null) {
                selectPreset(mappedTarget)
            }
        } else if (prevDevice.isHeadphoneOrExternal && !detected.isHeadphoneOrExternal) {
            // Safe restoration on headphone disconnect: never boost preamp unexpectedly
            val saved = preAutoSwitchState
            preAutoSwitchState = null
            if (saved != null) {
                val safePreamp = minOf(saved.second, 0f)
                updateStateAndApply(immediatePersist = true) { st ->
                    val levels = saved.third.map { (it.gainDb * 100f).roundToInt() }
                    st.copy(
                        selectedPresetId = saved.first,
                        activeAutoEqProfile = null,
                        preampDb = safePreamp,
                        parametricBands = saved.third,
                        bandLevelsMb = ensureBandSize(levels, st.capabilities),
                        effectiveHeadroomDb = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                            eqEnabled = st.enabled,
                            autoClippingProtection = st.autoClippingProtection,
                            bandLevelsMb = levels,
                            parametricBands = saved.third,
                        ),
                    )
                }
            } else if (current.activeAutoEqProfile != null) {
                clearAutoEqProfile()
            }
        }
    }

    private fun queryActiveOutputDevice(): ConnectedAudioOutputDevice {
        val am = context?.getSystemService(AudioManager::class.java)
            ?: return ConnectedAudioOutputDevice("speaker:builtin", "Phone Speaker", "Built-in Speaker", false)
        val devices = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull().orEmpty()
        val prioritized = devices
            .filter { it.isSink }
            .sortedBy { devicePriority(it.type) }
            .firstOrNull()
            ?: return ConnectedAudioOutputDevice("speaker:builtin", "Phone Speaker", "Built-in Speaker", false)

        val typeLabel = deviceTypeLabel(prioritized.type)
        val rawProduct = runCatching { prioritized.productName?.toString()?.trim() }.getOrNull().orEmpty()
        val displayName = if (rawProduct.isNotBlank() && !rawProduct.equals(Build.MODEL, ignoreCase = true)) {
            rawProduct
        } else {
            typeLabel
        }
        val isExternal = prioritized.type in ExternalHeadphoneDeviceTypes
        val key = "${prioritized.type}:${displayName.lowercase()}"
        return ConnectedAudioOutputDevice(
            deviceKey = key,
            displayName = displayName,
            typeLabel = typeLabel,
            isHeadphoneOrExternal = isExternal,
        )
    }

    fun setEnabled(enabled: Boolean) {
        updateStateAndApply(immediatePersist = true) { current ->
            val bands = ensureBandSize(current.bandLevelsMb, current.capabilities)
            current.copy(
                enabled = enabled,
                bandLevelsMb = bands,
                effectiveHeadroomDb = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                    eqEnabled = enabled,
                    autoClippingProtection = current.autoClippingProtection,
                    bandLevelsMb = bands,
                    parametricBands = current.parametricBands,
                ),
            )
        }
    }

    fun selectPreset(presetId: String) {
        updateStateAndApply(immediatePersist = true) { current ->
            val caps = current.capabilities
            val custom = current.customPresets.firstOrNull { it.id == presetId }
            when {
                custom != null -> {
                    val mappedBands = BuiltInEqualizerPresets.remapBandsToDevice(
                        savedLevelsMb = custom.bandLevelsMb,
                        savedFreqsHz = custom.bandFrequenciesHz,
                        capabilities = caps,
                    )
                    val paramBands = custom.parametricBands.ifEmpty {
                        ParametricBiquadMath.defaultTenBands(mappedBands)
                    }
                    current.copy(
                        selectedPresetId = custom.id,
                        activeAutoEqProfile = null,
                        bandLevelsMb = mappedBands,
                        parametricBands = paramBands,
                        preampDb = custom.preampDb.coerceIn(-24f, 6f),
                        bassBoostStrength = custom.bassBoostStrength.coerceIn(0, 1000),
                        virtualizerStrength = custom.virtualizerStrength.coerceIn(0, 1000),
                        balance = custom.balance.coerceIn(-1f, 1f),
                        monoAudio = custom.monoAudio,
                        effectiveHeadroomDb = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                            eqEnabled = current.enabled,
                            autoClippingProtection = current.autoClippingProtection,
                            bandLevelsMb = mappedBands,
                            parametricBands = paramBands,
                        ),
                    )
                }
                presetId == BuiltInEqualizerPresets.CustomId -> {
                    val bands = ensureBandSize(current.bandLevelsMb, caps)
                    current.copy(
                        selectedPresetId = BuiltInEqualizerPresets.CustomId,
                        bandLevelsMb = bands,
                    )
                }
                else -> {
                    val resolvedBands = BuiltInEqualizerPresets.resolveBandLevelsMb(presetId, caps)
                    val paramBands = BuiltInEqualizerPresets.resolveParametricBands(presetId, caps, resolvedBands)
                    current.copy(
                        selectedPresetId = presetId,
                        activeAutoEqProfile = null,
                        bandLevelsMb = resolvedBands,
                        parametricBands = paramBands,
                        effectiveHeadroomDb = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                            eqEnabled = current.enabled,
                            autoClippingProtection = current.autoClippingProtection,
                            bandLevelsMb = resolvedBands,
                            parametricBands = paramBands,
                        ),
                    )
                }
            }
        }
    }

    fun setBandLevelMb(bandIndex: Int, levelMb: Int) {
        val current = _uiState.value
        val caps = current.capabilities
        if (bandIndex !in caps.bands.indices) return
        val clamped = levelMb.coerceIn(caps.minGainMb, caps.maxGainMb)
        val updatedBands = ensureBandSize(current.bandLevelsMb, caps).toMutableList()
        if (updatedBands[bandIndex] == clamped) return
        updatedBands[bandIndex] = clamped

        val updatedParametric = current.parametricBands.toMutableList()
        if (bandIndex in updatedParametric.indices) {
            updatedParametric[bandIndex] = updatedParametric[bandIndex].copy(gainDb = clamped / 100f)
        }

        val nextPresetId = if (BuiltInEqualizerPresets.isBuiltInId(current.selectedPresetId)) {
            BuiltInEqualizerPresets.CustomId
        } else {
            current.selectedPresetId
        }
        val headroom = BuiltInEqualizerPresets.computeAutoHeadroomDb(
            eqEnabled = current.enabled,
            autoClippingProtection = current.autoClippingProtection,
            bandLevelsMb = updatedBands,
            parametricBands = updatedParametric,
        )
        val next = current.copy(
            selectedPresetId = nextPresetId,
            bandLevelsMb = updatedBands,
            parametricBands = updatedParametric,
            effectiveHeadroomDb = headroom,
        )
        _uiState.update { latest ->
            latest.copy(
                selectedPresetId = next.selectedPresetId,
                bandLevelsMb = next.bandLevelsMb,
                parametricBands = next.parametricBands,
                effectiveHeadroomDb = next.effectiveHeadroomDb,
            )
        }
        engine.updateSingleBand(bandIndex, clamped)
        schedulePersist(next, immediate = false)
    }

    fun updateParametricBand(
        bandIndex: Int,
        enabled: Boolean? = null,
        filterType: ParametricFilterType? = null,
        frequencyHz: Float? = null,
        gainDb: Float? = null,
        q: Float? = null,
    ) {
        updateStateAndApply(immediatePersist = false) { current ->
            val list = current.parametricBands.toMutableList()
            if (bandIndex !in list.indices) return@updateStateAndApply current
            val old = list[bandIndex]
            val maxSrFreq = (current.diagnostics.sampleRateHz.takeIf { it > 0 }?.times(0.45f))
                ?: ParametricBiquadMath.MaxFrequencyHz
            val updated = old.copy(
                enabled = enabled ?: old.enabled,
                filterType = filterType ?: old.filterType,
                frequencyHz = (frequencyHz ?: old.frequencyHz).coerceIn(
                    ParametricBiquadMath.MinFrequencyHz,
                    minOf(ParametricBiquadMath.MaxFrequencyHz, maxSrFreq),
                ),
                gainDb = (gainDb ?: old.gainDb).coerceIn(
                    ParametricBiquadMath.MinUiGainDb,
                    ParametricBiquadMath.MaxUiGainDb,
                ),
                q = (q ?: old.q).coerceIn(ParametricBiquadMath.MinQ, ParametricBiquadMath.MaxQ),
            )
            list[bandIndex] = updated
            val updatedMb = ensureBandSize(current.bandLevelsMb, current.capabilities).toMutableList()
            if (bandIndex in updatedMb.indices) {
                updatedMb[bandIndex] = if (updated.enabled) {
                    (updated.gainDb * 100f).roundToInt()
                        .coerceIn(current.capabilities.minGainMb, current.capabilities.maxGainMb)
                } else {
                    0
                }
            }
            val nextPresetId = if (BuiltInEqualizerPresets.isBuiltInId(current.selectedPresetId)) {
                BuiltInEqualizerPresets.CustomId
            } else {
                current.selectedPresetId
            }
            current.copy(
                selectedPresetId = nextPresetId,
                bandLevelsMb = updatedMb,
                parametricBands = list,
                effectiveHeadroomDb = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                    eqEnabled = current.enabled,
                    autoClippingProtection = current.autoClippingProtection,
                    bandLevelsMb = updatedMb,
                    parametricBands = list,
                ),
            )
        }
    }

    fun resetBand(bandIndex: Int) {
        setBandLevelMb(bandIndex, 0)
        val defaultFreq = ParametricBiquadMath.DefaultTenBandFrequencies.getOrElse(bandIndex) { 1000f }
        val defaultType = when (bandIndex) {
            0 -> ParametricFilterType.LOW_SHELF
            ParametricBiquadMath.MaxParametricBands - 1 -> ParametricFilterType.HIGH_SHELF
            else -> ParametricFilterType.PEAKING
        }
        updateParametricBand(
            bandIndex = bandIndex,
            enabled = true,
            filterType = defaultType,
            frequencyHz = defaultFreq,
            gainDb = 0f,
            q = ParametricBiquadMath.DefaultQ,
        )
    }

    fun setPreampDb(preampDb: Float) {
        val clamped = (Math.round(preampDb.coerceIn(-24f, 6f) * 2f) / 2f)
        updateStateAndApply(immediatePersist = false) { it.copy(preampDb = clamped) }
    }

    fun setAutoClippingProtection(enabled: Boolean) {
        updateStateAndApply(immediatePersist = true) { current ->
            current.copy(
                autoClippingProtection = enabled,
                effectiveHeadroomDb = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                    eqEnabled = current.enabled,
                    autoClippingProtection = enabled,
                    bandLevelsMb = current.bandLevelsMb,
                    parametricBands = current.parametricBands,
                ),
            )
        }
    }

    fun setLimiterEnabled(enabled: Boolean) {
        updateStateAndApply(immediatePersist = true) { it.copy(limiterEnabled = enabled) }
    }

    fun setBassBoostStrength(strength: Int) {
        val clamped = strength.coerceIn(0, 1000)
        updateStateAndApply(immediatePersist = false) { it.copy(bassBoostStrength = clamped) }
    }

    fun setVirtualizerStrength(strength: Int) {
        val clamped = strength.coerceIn(0, 1000)
        updateStateAndApply(immediatePersist = false) { it.copy(virtualizerStrength = clamped) }
    }

    fun setBalance(balance: Float) {
        val snapped = if (abs(balance) < 0.04f) 0f else balance.coerceIn(-1f, 1f)
        updateStateAndApply(immediatePersist = false) { it.copy(balance = snapped) }
    }

    fun setMonoAudio(enabled: Boolean) {
        updateStateAndApply(immediatePersist = true) { it.copy(monoAudio = enabled) }
    }

    fun setAudioProcessingMode(mode: AudioProcessingMode) {
        updateStateAndApply(immediatePersist = true) { it.copy(audioProcessingMode = mode) }
        scope.launch(Dispatchers.IO) {
            preferences.setAudioProcessingMode(mode.id)
        }
    }

    fun applyAutoEqProfile(profile: AutoEqHeadphoneProfile) {
        updateStateAndApply(immediatePersist = true) { current ->
            val caps = current.capabilities
            // Map AutoEQ filters onto the 10-band levels for visual slider sync while keeping exact parametric filters
            val curve = ParametricBiquadMath.computeFrequencyResponseCurveDb(
                bands = profile.filters,
                preampDb = 0f,
                sampleRateHz = 48_000,
                pointCount = 64,
            )
            val freqs = curve.map { it.first.roundToInt() }.toIntArray()
            val gains = curve.map { it.second }.toFloatArray()
            val mappedLevelsMb = if (caps.bands.isNotEmpty()) {
                caps.bands.map { band ->
                    val db = BuiltInEqualizerPresets.interpolateDb(band.centerFreqHz, freqs, gains)
                    (db * 100f).roundToInt().coerceIn(caps.minGainMb, caps.maxGainMb)
                }
            } else {
                profile.filters.map { (it.gainDb * 100f).roundToInt() }
            }
            current.copy(
                enabled = true,
                selectedPresetId = BuiltInEqualizerPresets.CustomId,
                activeAutoEqProfile = profile,
                preampDb = profile.preampDb.coerceIn(-24f, 0f),
                bandLevelsMb = mappedLevelsMb,
                parametricBands = profile.filters,
                effectiveHeadroomDb = BuiltInEqualizerPresets.computeAutoHeadroomDb(
                    eqEnabled = true,
                    autoClippingProtection = current.autoClippingProtection,
                    bandLevelsMb = mappedLevelsMb,
                    parametricBands = profile.filters,
                ),
            )
        }
    }

    fun clearAutoEqProfile() {
        updateStateAndApply(immediatePersist = true) { current ->
            val zeros = List(current.capabilities.bandCount) { 0 }
            val defaultBands = ParametricBiquadMath.defaultTenBands()
            current.copy(
                selectedPresetId = BuiltInEqualizerPresets.FlatId,
                activeAutoEqProfile = null,
                bandLevelsMb = zeros,
                parametricBands = defaultBands,
                preampDb = 0f,
                effectiveHeadroomDb = 0f,
            )
        }
    }

    fun setAutoEqAutoSwitchByDevice(enabled: Boolean) {
        _uiState.update { it.copy(autoEqAutoSwitchByDevice = enabled) }
        scope.launch(Dispatchers.IO) {
            preferences.setAutoEqAutoSwitchByDevice(enabled)
        }
        if (enabled) {
            refreshConnectedAudioDevice(handleAutoSwitch = true)
        }
    }

    fun assignCurrentProfileToConnectedDevice() {
        val current = _uiState.value
        val deviceKey = current.connectedOutputDevice.deviceKey
        val targetId = current.activeAutoEqProfile?.id ?: current.selectedPresetId
        val updatedMappings = current.devicePresetMappings.toMutableMap().apply {
            put(deviceKey, targetId)
        }
        _uiState.update { it.copy(devicePresetMappings = updatedMappings) }
        scope.launch(Dispatchers.IO) {
            preferences.setAutoEqDeviceMappingsJson(json.encodeToString(updatedMappings))
        }
    }

    fun importAutoEqOrParametricPresetText(rawText: String, fallbackName: String = "Imported AutoEQ"): Boolean {
        val parsed = AutoEqRepository.parseAutoEqParametricText(rawText, fallbackName) ?: return false
        applyAutoEqProfile(parsed)
        saveAsCustomPreset("${parsed.manufacturer} ${parsed.model}".trim())
        return true
    }

    fun exportCurrentPresetAsAutoEqText(): String {
        val current = _uiState.value
        val presetName = current.activeAutoEqProfile?.fullName
            ?: current.allPresets.firstOrNull { it.id == current.selectedPresetId }?.name
            ?: "Podcasty Custom Parametric EQ"
        return AutoEqRepository.exportToAutoEqParametricText(
            presetName = presetName,
            preampDb = current.preampDb,
            bands = current.parametricBands,
        )
    }

    fun duplicateCustomPreset(presetId: String) {
        val current = _uiState.value
        val source = current.allPresets.firstOrNull { it.id == presetId } ?: return
        saveAsCustomPreset("${source.name} (Copy)")
    }

    fun resetEqualizer() {
        updateStateAndApply(immediatePersist = true) { current ->
            val zeros = List(current.capabilities.bandCount) { 0 }
            val defaultParametric = ParametricBiquadMath.defaultTenBands()
            current.copy(
                selectedPresetId = BuiltInEqualizerPresets.FlatId,
                activeAutoEqProfile = null,
                bandLevelsMb = zeros,
                parametricBands = defaultParametric,
                preampDb = 0f,
                bassBoostStrength = 0,
                virtualizerStrength = 0,
                balance = 0f,
                monoAudio = false,
                effectiveHeadroomDb = 0f,
            )
        }
    }

    fun saveAsCustomPreset(name: String) {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return
        val current = _uiState.value
        val now = System.currentTimeMillis()
        val id = "eq_user_${UUID.randomUUID().toString().take(12)}"
        val bands = ensureBandSize(current.bandLevelsMb, current.capabilities)
        val freqs = current.capabilities.bands.map { it.centerFreqHz }
        val entity = EqualizerPresetEntity(
            id = id,
            name = cleaned,
            bandLevelsMbCsv = BuiltInEqualizerPresets.encodeCsvInts(bands),
            bandFrequenciesHzCsv = BuiltInEqualizerPresets.encodeCsvInts(freqs),
            preampDb = current.preampDb,
            bassBoostStrength = current.bassBoostStrength,
            virtualizerStrength = current.virtualizerStrength,
            balance = current.balance,
            monoAudio = current.monoAudio,
            createdAt = now,
            updatedAt = now,
        )
        scope.launch(Dispatchers.IO) {
            dao.upsertEqualizerPreset(entity)
        }
        updateStateAndApply(immediatePersist = true) { it.copy(selectedPresetId = id) }
    }

    fun updateCustomPreset(presetId: String) {
        val current = _uiState.value
        val existing = current.customPresets.firstOrNull { it.id == presetId } ?: return
        val now = System.currentTimeMillis()
        val bands = ensureBandSize(current.bandLevelsMb, current.capabilities)
        val freqs = current.capabilities.bands.map { it.centerFreqHz }
        val entity = EqualizerPresetEntity(
            id = existing.id,
            name = existing.name,
            bandLevelsMbCsv = BuiltInEqualizerPresets.encodeCsvInts(bands),
            bandFrequenciesHzCsv = BuiltInEqualizerPresets.encodeCsvInts(freqs),
            preampDb = current.preampDb,
            bassBoostStrength = current.bassBoostStrength,
            virtualizerStrength = current.virtualizerStrength,
            balance = current.balance,
            monoAudio = current.monoAudio,
            createdAt = existing.createdAt.takeIf { it > 0L } ?: now,
            updatedAt = now,
        )
        scope.launch(Dispatchers.IO) {
            dao.upsertEqualizerPreset(entity)
        }
        schedulePersist(current, immediate = true)
    }

    fun renameCustomPreset(presetId: String, newName: String) {
        val cleaned = newName.trim()
        if (cleaned.isEmpty() || BuiltInEqualizerPresets.isBuiltInId(presetId)) return
        val now = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            dao.renameEqualizerPreset(presetId, cleaned, now)
        }
    }

    fun deleteCustomPreset(presetId: String) {
        if (BuiltInEqualizerPresets.isBuiltInId(presetId)) return
        scope.launch(Dispatchers.IO) {
            dao.deleteEqualizerPreset(presetId)
        }
        if (_uiState.value.selectedPresetId == presetId) {
            selectPreset(BuiltInEqualizerPresets.FlatId)
        }
    }

    fun restoreDefaultPresets() {
        scope.launch(Dispatchers.IO) {
            dao.deleteAllCustomEqualizerPresets()
        }
        resetEqualizer()
    }

    fun readHardwareSnapshot(): HardwareEqualizerSnapshot = engine.readHardwareStateSnapshot()

    // --- Feature 1: Volume Normalization Controls ---

    fun setNormalizationEnabled(enabled: Boolean) {
        _uiState.update {
            it.copy(
                normalizationEnabled = enabled,
                replayGainMode = if (enabled && it.replayGainMode == ReplayGainMode.Off) ReplayGainMode.Smart else it.replayGainMode,
            )
        }
        scope.launch(Dispatchers.IO) { preferences.setNormalizationEnabled(enabled) }
    }

    fun setReplayGainMode(mode: ReplayGainMode) {
        _uiState.update { it.copy(replayGainMode = mode) }
        scope.launch(Dispatchers.IO) { preferences.setReplayGainMode(mode.id) }
    }

    fun setLoudnessNormalizationEnabled(enabled: Boolean) {
        _uiState.update { it.copy(loudnessNormalizationEnabled = enabled) }
        scope.launch(Dispatchers.IO) { preferences.setLoudnessNormalizationEnabled(enabled) }
    }

    fun setTargetLoudnessLufs(lufs: Float) {
        val clamped = lufs.coerceIn(-24.0f, -9.0f)
        _uiState.update { it.copy(targetLoudnessLufs = clamped) }
        scope.launch(Dispatchers.IO) { preferences.setTargetLoudnessLufs(clamped) }
    }

    fun setTargetPodcastLoudnessLufs(lufs: Float) {
        val clamped = lufs.coerceIn(-24.0f, -11.0f)
        _uiState.update { it.copy(targetPodcastLoudnessLufs = clamped) }
        scope.launch(Dispatchers.IO) { preferences.setTargetPodcastLoudnessLufs(clamped) }
    }

    fun setTruePeakCeilingDb(ceilingDb: Float) {
        val clamped = ceilingDb.coerceIn(-6.0f, -0.1f)
        val next = _uiState.updateAndGet { it.copy(truePeakCeilingDb = clamped) }
        pushStateToEngine(next)
        scope.launch(Dispatchers.IO) { preferences.setTruePeakCeilingDb(clamped) }
    }

    fun setNormalizationPreventClipping(enabled: Boolean) {
        _uiState.update { it.copy(normalizationPreventClipping = enabled) }
        scope.launch(Dispatchers.IO) { preferences.setNormalizationPreventClipping(enabled) }
    }

    fun setNormalizationPreampDb(preampDb: Float) {
        val clamped = (Math.round(preampDb.coerceIn(-12.0f, 12.0f) * 2f) / 2f)
        _uiState.update { it.copy(normalizationPreampDb = clamped) }
        scope.launch(Dispatchers.IO) { preferences.setNormalizationPreampDb(clamped) }
    }

    fun setNormalizationMaxGainDb(maxGainDb: Float) {
        val clamped = maxGainDb.coerceIn(3.0f, 18.0f)
        _uiState.update { it.copy(normalizationMaxGainDb = clamped) }
        scope.launch(Dispatchers.IO) { preferences.setNormalizationMaxGainDb(clamped) }
    }

    // --- Feature 2: Professional Voice Enhancement Controls ---

    /**
     * Called by playback service/controller whenever the active track changes so Voice Enhancement
     * can auto-activate for podcast content (`isPodcast == true`) and stay off for music (`isPodcast == false`)
     * unless manually enabled.
     */
    fun notifyCurrentContentIsPodcast(isPodcast: Boolean) {
        val prev = _uiState.value.isCurrentContentPodcast
        if (prev == isPodcast && initializedFromPrefs) return
        val next = _uiState.updateAndGet { it.copy(isCurrentContentPodcast = isPodcast) }
        pushStateToEngine(next)
    }

    fun setVoiceEnhancementEnabled(enabled: Boolean) {
        val next = _uiState.updateAndGet { it.copy(voiceEnhancementEnabled = enabled) }
        pushStateToEngine(next)
        scope.launch(Dispatchers.IO) { preferences.setVoiceEnhancementEnabled(enabled) }
    }

    fun setVoiceEnhancementAutoForPodcasts(enabled: Boolean) {
        val next = _uiState.updateAndGet { it.copy(voiceEnhancementAutoForPodcasts = enabled) }
        pushStateToEngine(next)
        scope.launch(Dispatchers.IO) { preferences.setVoiceEnhancementAutoForPodcasts(enabled) }
    }

    fun selectVoiceEnhancementPreset(presetId: String) {
        val current = _uiState.value
        val target = BuiltInVoiceEnhancementPresets.findById(presetId)
            ?: current.customVoiceProfiles.firstOrNull { it.id == presetId }
            ?: return
        val next = _uiState.updateAndGet {
            it.copy(
                selectedVoicePresetId = target.id,
                activeVoiceProfile = target,
            )
        }
        pushStateToEngine(next)
        persistVoiceProfileToPrefs(target)
    }

    fun updateVoiceEnhancementParameters(
        rumbleCutoffHz: Float? = null,
        mudCutDb: Float? = null,
        clarityGainDb: Float? = null,
        presenceGainDb: Float? = null,
        airGainDb: Float? = null,
        deEsserAmount: Float? = null,
        compressionAmount: Float? = null,
        makeupGainDb: Float? = null,
        limiterCeilingDb: Float? = null,
    ) {
        val next = _uiState.updateAndGet { current ->
            val old = current.activeVoiceProfile
            val updatedProfile = old.copy(
                id = if (old.isBuiltIn) BuiltInVoiceEnhancementPresets.CustomVoiceId else old.id,
                name = if (old.isBuiltIn) "Custom Voice" else old.name,
                isBuiltIn = false,
                rumbleCutoffHz = (rumbleCutoffHz ?: old.rumbleCutoffHz).coerceIn(40f, 160f),
                mudCutDb = (mudCutDb ?: old.mudCutDb).coerceIn(-8f, 0f),
                clarityGainDb = (clarityGainDb ?: old.clarityGainDb).coerceIn(-3f, 9f),
                presenceGainDb = (presenceGainDb ?: old.presenceGainDb).coerceIn(-3f, 9f),
                airGainDb = (airGainDb ?: old.airGainDb).coerceIn(-3f, 6f),
                deEsserAmount = (deEsserAmount ?: old.deEsserAmount).coerceIn(0f, 1f),
                compressionAmount = (compressionAmount ?: old.compressionAmount).coerceIn(0f, 1f),
                makeupGainDb = (makeupGainDb ?: old.makeupGainDb).coerceIn(0f, 9f),
                limiterCeilingDb = (limiterCeilingDb ?: old.limiterCeilingDb).coerceIn(-6f, -0.1f),
            )
            current.copy(
                selectedVoicePresetId = updatedProfile.id,
                activeVoiceProfile = updatedProfile,
            )
        }
        pushStateToEngine(next)
        persistVoiceProfileToPrefs(next.activeVoiceProfile)
    }

    fun saveCustomVoiceProfile(name: String) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val current = _uiState.value.activeVoiceProfile
        val now = System.currentTimeMillis()
        val id = "voice_user_${UUID.randomUUID().toString().take(10)}"
        val saved = current.copy(
            id = id,
            name = cleanName,
            description = "Custom saved voice enhancement profile",
            isBuiltIn = false,
            createdAt = now,
            updatedAt = now,
        )
        scope.launch(Dispatchers.IO) {
            dao.upsertVoiceEnhancementProfile(saved.toEntity(now))
        }
        val next = _uiState.updateAndGet {
            it.copy(
                selectedVoicePresetId = id,
                activeVoiceProfile = saved,
            )
        }
        pushStateToEngine(next)
        persistVoiceProfileToPrefs(saved)
    }

    fun deleteCustomVoiceProfile(profileId: String) {
        if (BuiltInVoiceEnhancementPresets.findById(profileId) != null) return
        scope.launch(Dispatchers.IO) {
            dao.deleteVoiceEnhancementProfile(profileId)
        }
        if (_uiState.value.selectedVoicePresetId == profileId) {
            selectVoiceEnhancementPreset(BuiltInVoiceEnhancementPresets.ClearSpeechId)
        }
    }

    private fun persistVoiceProfileToPrefs(profile: VoiceEnhancementProfile) {
        scope.launch(Dispatchers.IO) {
            preferences.saveVoiceEnhancementConfig(
                presetId = profile.id,
                rumbleCutoffHz = profile.rumbleCutoffHz,
                mudCutDb = profile.mudCutDb,
                clarityGainDb = profile.clarityGainDb,
                presenceGainDb = profile.presenceGainDb,
                airGainDb = profile.airGainDb,
                deEsserAmount = profile.deEsserAmount,
                compressionAmount = profile.compressionAmount,
                makeupGainDb = profile.makeupGainDb,
                limiterCeilingDb = profile.limiterCeilingDb,
            )
        }
    }

    private fun updateStateAndApply(
        immediatePersist: Boolean,
        transform: (EqualizerUiState) -> EqualizerUiState,
    ) {
        val next = _uiState.updateAndGet(transform)
        pushStateToEngine(next)
        schedulePersist(next, immediate = immediatePersist)
    }

    private fun pushStateToEngine(state: EqualizerUiState) {
        engine.applySettings(
            enabled = state.enabled,
            bandLevelsMb = state.bandLevelsMb,
            preampDb = state.preampDb,
            autoClippingProtection = state.autoClippingProtection,
            bassBoostStrength = state.bassBoostStrength,
            virtualizerStrength = state.virtualizerStrength,
            balance = state.balance,
            monoAudio = state.monoAudio,
            parametricBands = state.parametricBands,
            limiterEnabled = state.limiterEnabled,
            processingMode = state.audioProcessingMode,
            voiceEnhancementActive = state.isVoiceEnhancementEffectivelyActive,
            voiceProfile = state.activeVoiceProfile,
            limiterCeilingDb = state.truePeakCeilingDb,
        )
    }

    private fun schedulePersist(state: EqualizerUiState, immediate: Boolean) {
        persistJob?.cancel()
        persistJob = scope.launch(Dispatchers.IO) {
            if (!immediate) delay(180L)
            val bandsJson = runCatching { json.encodeToString(state.parametricBands) }.getOrDefault("")
            preferences.saveEqualizerState(
                enabled = state.enabled,
                presetId = state.selectedPresetId,
                bandLevelsCsv = BuiltInEqualizerPresets.encodeCsvInts(state.bandLevelsMb),
                preampDb = state.preampDb,
                autoClippingProtection = state.autoClippingProtection,
                bassBoostStrength = state.bassBoostStrength,
                virtualizerStrength = state.virtualizerStrength,
                balance = state.balance,
                monoAudio = state.monoAudio,
                parametricBandsJson = bandsJson,
                limiterEnabled = state.limiterEnabled,
                autoEqProfileId = state.activeAutoEqProfile?.id.orEmpty(),
            )
        }
    }

    private fun decodeParametricBands(rawJson: String): List<ParametricBand>? {
        if (rawJson.isBlank()) return null
        return runCatching {
            json.decodeFromString<List<ParametricBand>>(rawJson).takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun decodeDeviceMappings(rawJson: String): Map<String, String> {
        if (rawJson.isBlank() || rawJson == "{}") return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, String>>(rawJson)
        }.getOrDefault(emptyMap())
    }

    private fun ensureBandSize(levels: List<Int>, caps: EqualizerCapabilities): List<Int> {
        if (caps.bandCount <= 0) return levels
        return if (levels.size == caps.bandCount) {
            levels.map { it.coerceIn(caps.minGainMb, caps.maxGainMb) }
        } else {
            List(caps.bandCount) { idx -> levels.getOrElse(idx) { 0 }.coerceIn(caps.minGainMb, caps.maxGainMb) }
        }
    }

    private fun resolveInitialBands(
        presetId: String,
        savedCsv: String,
        customPresets: List<EqualizerPreset>,
        capabilities: EqualizerCapabilities,
    ): List<Int> {
        val parsed = BuiltInEqualizerPresets.parseCsvInts(savedCsv)
        if (capabilities.bandCount <= 0) return parsed
        if (parsed.size == capabilities.bandCount) {
            return parsed.map { it.coerceIn(capabilities.minGainMb, capabilities.maxGainMb) }
        }
        val custom = customPresets.firstOrNull { it.id == presetId }
        if (custom != null) {
            return BuiltInEqualizerPresets.remapBandsToDevice(
                savedLevelsMb = custom.bandLevelsMb,
                savedFreqsHz = custom.bandFrequenciesHz,
                capabilities = capabilities,
            )
        }
        if (parsed.isNotEmpty() && presetId == BuiltInEqualizerPresets.CustomId) {
            return BuiltInEqualizerPresets.remapBandsToDevice(parsed, emptyList(), capabilities)
        }
        return BuiltInEqualizerPresets.resolveBandLevelsMb(presetId, capabilities)
    }

    private fun EqualizerPresetEntity.toDomain(): EqualizerPreset {
        val levels = BuiltInEqualizerPresets.parseCsvInts(bandLevelsMbCsv)
        return EqualizerPreset(
            id = id,
            name = name,
            isBuiltIn = false,
            bandLevelsMb = levels,
            bandFrequenciesHz = BuiltInEqualizerPresets.parseCsvInts(bandFrequenciesHzCsv),
            parametricBands = ParametricBiquadMath.defaultTenBands(levels),
            preampDb = preampDb,
            bassBoostStrength = bassBoostStrength,
            virtualizerStrength = virtualizerStrength,
            balance = balance,
            monoAudio = monoAudio,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    companion object {
        private val ExternalHeadphoneDeviceTypes = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
        )

        private fun devicePriority(type: Int): Int = when (type) {
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            -> 0
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            -> 1
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            -> 2
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> 3
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 10
            else -> 20
        }

        private fun deviceTypeLabel(type: Int): String = when (type) {
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            -> "USB DAC / Headset"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            -> "Wired Headphones"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            -> "Bluetooth Audio"
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth Speaker"
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            -> "Line Out"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Built-in Speaker"
            else -> "Audio Output"
        }
    }
}
