/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.audio

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Capability-aware audio processing modes (Phase 7).
 */
enum class AudioProcessingMode(
    val id: String,
    val displayName: String,
    val description: String,
) {
    Standard(
        id = "standard",
        displayName = "Standard",
        description = "Balanced playback with hardware/software decoding and active EQ/effects.",
    ),
    HighQuality(
        id = "high_quality",
        displayName = "High-Quality",
        description = "32-bit float internal pipeline, 64-bit biquad DSP, and automatic headroom protection.",
    ),
    Dsp(
        id = "dsp",
        displayName = "DSP Mastering",
        description = "Full 10-band parametric biquad cascade, AutoEQ headphone calibration, and transparent soft-knee limiter.",
    ),
    BatteryEfficient(
        id = "battery_efficient",
        displayName = "Battery-Efficient",
        description = "Low-wake scheduling and hardware audio offload when EQ, speed, and live captions are inactive.",
    ),
    DirectUnprocessed(
        id = "direct_unprocessed",
        displayName = "Direct / Unprocessed",
        description = "Bit-transparent bypass of all EQ, AutoEQ, BassBoost, Virtualizer, and PCM gain stages.",
    ),
    ;

    companion object {
        fun fromId(id: String?): AudioProcessingMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: Standard
    }
}

/**
 * Hardware-reported equalizer band metadata queried dynamically from
 * [android.media.audiofx.Equalizer] or 10-band parametric DSP.
 */
data class EqualizerBandInfo(
    val index: Int,
    val centerFreqHz: Int,
    val minFreqHz: Int,
    val maxFreqHz: Int,
) {
    val shortLabel: String
        get() = formatFrequencyLabel(centerFreqHz)

    companion object {
        fun formatFrequencyLabel(hz: Int): String = when {
            hz >= 10_000 -> "${(hz / 1000.0).roundToInt()}k"
            hz >= 1_000 -> {
                val khz = hz / 1000.0
                if (khz % 1.0 == 0.0) "${khz.toInt()}k" else String.format(java.util.Locale.US, "%.1fk", khz)
            }
            else -> "$hz"
        }

        fun formatFrequencyWithUnit(hz: Int): String = when {
            hz >= 1_000 -> {
                val khz = hz / 1000.0
                if (khz % 1.0 == 0.0) "${khz.toInt()} kHz" else String.format(java.util.Locale.US, "%.1f kHz", khz)
            }
            else -> "$hz Hz"
        }
    }
}

/**
 * Runtime capabilities reported by the active Android device's AudioEffect framework.
 */
data class EqualizerCapabilities(
    val isSupported: Boolean = false,
    val isAttached: Boolean = false,
    val audioSessionId: Int = 0,
    val bands: List<EqualizerBandInfo> = emptyList(),
    val minGainMb: Int = -1500,
    val maxGainMb: Int = 1500,
    val bassBoostSupported: Boolean = false,
    val virtualizerSupported: Boolean = false,
    val equalizerImplementor: String? = null,
    val unavailableReason: String? = null,
) {
    val bandCount: Int get() = bands.size
    val minGainDb: Float get() = minGainMb / 100f
    val maxGainDb: Float get() = maxGainMb / 100f
}

/**
 * Represents either a built-in preset or a Room-persisted user custom preset.
 */
data class EqualizerPreset(
    val id: String,
    val name: String,
    val isBuiltIn: Boolean,
    val bandLevelsMb: List<Int> = emptyList(),
    val bandFrequenciesHz: List<Int> = emptyList(),
    val parametricBands: List<ParametricBand> = emptyList(),
    val preampDb: Float = 0f,
    val bassBoostStrength: Int = 0,
    val virtualizerStrength: Int = 0,
    val balance: Float = 0f,
    val monoAudio: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/**
 * Live audio output pipeline diagnostics reported directly from Media3 / AudioSink (Phase 7).
 */
data class AudioOutputDiagnostics(
    val codecMimeType: String? = null,
    val containerMimeType: String? = null,
    val decoderName: String? = null,
    val bitrateKbps: Int = 0,
    val sourceSampleRateHz: Int = 0,
    val sourceBitDepth: Int = 0,
    val sampleRateHz: Int = 0,
    val channelCount: Int = 0,
    val pcmEncoding: Int = 0,
    val audioSessionId: Int = 0,
    val floatOutputEnabled: Boolean = true,
    val dspBypassed: Boolean = true,
    val appliedHeadroomDb: Float = 0f,
    val clippedSamplesCount: Long = 0L,
    val outputDeviceName: String = "Phone Speaker",
    val outputDeviceTypeLabel: String = "Built-in Speaker",
    val activeProcessingMode: AudioProcessingMode = AudioProcessingMode.Standard,
    val audioOffloadActive: Boolean = false,
    val normalizationDecision: UnifiedNormalizationDecision = UnifiedNormalizationDecision(),
    val voiceEnhancementActive: Boolean = false,
    val activeVoiceProfileName: String = "Off",
) {
    val encodingLabel: String
        get() = when (pcmEncoding) {
            androidx.media3.common.C.ENCODING_PCM_FLOAT -> "32-bit Float PCM"
            androidx.media3.common.C.ENCODING_PCM_32BIT -> "32-bit PCM"
            androidx.media3.common.C.ENCODING_PCM_24BIT -> "24-bit PCM"
            androidx.media3.common.C.ENCODING_PCM_16BIT -> "16-bit PCM"
            else -> "Standard PCM"
        }

    val effectiveDecoderLabel: String
        get() = when {
            !decoderName.isNullOrBlank() -> decoderName
            codecMimeType?.contains("flac", ignoreCase = true) == true ||
                codecMimeType?.contains("opus", ignoreCase = true) == true ||
                codecMimeType?.contains("vorbis", ignoreCase = true) == true ||
                codecMimeType?.contains("alac", ignoreCase = true) == true -> "Media3 / FFmpeg"
            !codecMimeType.isNullOrBlank() -> "MediaCodec Hardware"
            else -> "Idle"
        }
}

/**
 * Complete reactive UI state for the Equalizer, Parametric Biquad DSP & AutoEQ sheet.
 */
data class EqualizerUiState(
    val enabled: Boolean = false,
    val selectedPresetId: String = BuiltInEqualizerPresets.FlatId,
    val bandLevelsMb: List<Int> = emptyList(),
    val parametricBands: List<ParametricBand> = ParametricBiquadMath.defaultTenBands(),
    val preampDb: Float = 0f,
    val autoClippingProtection: Boolean = true,
    val limiterEnabled: Boolean = true,
    val effectiveHeadroomDb: Float = 0f,
    val bassBoostStrength: Int = 0,
    val virtualizerStrength: Int = 0,
    val balance: Float = 0f,
    val monoAudio: Boolean = false,
    val activeAutoEqProfile: AutoEqHeadphoneProfile? = null,
    val autoEqAutoSwitchByDevice: Boolean = false,
    val devicePresetMappings: Map<String, String> = emptyMap(),
    val connectedOutputDevice: ConnectedAudioOutputDevice = ConnectedAudioOutputDevice(
        deviceKey = "speaker:builtin",
        displayName = "Phone Speaker",
        typeLabel = "Built-in Speaker",
        isHeadphoneOrExternal = false,
    ),
    val audioProcessingMode: AudioProcessingMode = AudioProcessingMode.Standard,
    val capabilities: EqualizerCapabilities = EqualizerCapabilities(),
    val customPresets: List<EqualizerPreset> = emptyList(),
    val diagnostics: AudioOutputDiagnostics = AudioOutputDiagnostics(),
    // Feature 1: ReplayGain & Intelligent Loudness Normalization
    val normalizationEnabled: Boolean = false,
    val replayGainMode: ReplayGainMode = ReplayGainMode.Smart,
    val loudnessNormalizationEnabled: Boolean = true,
    val targetLoudnessLufs: Float = -14.0f,
    val targetPodcastLoudnessLufs: Float = -16.0f,
    val truePeakCeilingDb: Float = -1.0f,
    val normalizationPreventClipping: Boolean = true,
    val normalizationPreampDb: Float = 0.0f,
    val normalizationMaxGainDb: Float = 12.0f,
    // Feature 2: Professional Voice Enhancement
    val voiceEnhancementEnabled: Boolean = false,
    val voiceEnhancementAutoForPodcasts: Boolean = true,
    val selectedVoicePresetId: String = BuiltInVoiceEnhancementPresets.ClearSpeechId,
    val activeVoiceProfile: VoiceEnhancementProfile = BuiltInVoiceEnhancementPresets.all[1],
    val customVoiceProfiles: List<VoiceEnhancementProfile> = emptyList(),
    val isCurrentContentPodcast: Boolean = false,
) {
    val allPresets: List<EqualizerPreset>
        get() = BuiltInEqualizerPresets.allBuiltIn(capabilities) + customPresets

    val allVoiceProfiles: List<VoiceEnhancementProfile>
        get() = BuiltInVoiceEnhancementPresets.all + customVoiceProfiles

    val isVoiceEnhancementEffectivelyActive: Boolean
        get() = audioProcessingMode != AudioProcessingMode.DirectUnprocessed &&
            (voiceEnhancementEnabled || (voiceEnhancementAutoForPodcasts && isCurrentContentPodcast))
}

/**
 * Musically calibrated built-in presets mapped dynamically to ANY device's reported
 * equalizer band count, center frequencies, and gain limits via log-frequency interpolation,
 * plus exact 10-band parametric biquad definitions.
 */
object BuiltInEqualizerPresets {
    const val FlatId = "flat"
    const val BalancedId = "balanced"
    const val BassBoostId = "bass_boost"
    const val DeepBassId = "deep_bass"
    const val TrebleBoostId = "treble_boost"
    const val VocalId = "vocal"
    const val VocalClarityId = "vocal_clarity"
    const val PodcastVoiceId = "podcast_voice"
    const val ClassicalId = "classical"
    const val JazzId = "jazz"
    const val RockId = "rock"
    const val PopId = "pop"
    const val AcousticId = "acoustic"
    const val ElectronicId = "electronic"
    const val HipHopId = "hip_hop"
    const val CustomId = "custom"

    // Reference anchor frequencies (Hz): 60, 150, 400, 1000, 2400, 6000, 15000
    private val anchorFreqsHz = intArrayOf(60, 150, 400, 1_000, 2_400, 6_000, 15_000)

    data class BuiltInSpec(
        val id: String,
        val name: String,
        val anchorGainsDb: FloatArray,
    )

    val specs: List<BuiltInSpec> = listOf(
        BuiltInSpec(FlatId, "Flat", floatArrayOf(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f)),
        BuiltInSpec(BalancedId, "Balanced", floatArrayOf(2.0f, 1.5f, 0.0f, 0.5f, 1.5f, 2.0f, 2.0f)),
        BuiltInSpec(BassBoostId, "Bass Boost", floatArrayOf(5.5f, 4.0f, 1.5f, 0.0f, 0.0f, 0.5f, 0.5f)),
        BuiltInSpec(DeepBassId, "Deep Bass", floatArrayOf(6.5f, 5.0f, 1.8f, -0.5f, 0.5f, 1.5f, 1.5f)),
        BuiltInSpec(VocalClarityId, "Vocal Clarity", floatArrayOf(-2.0f, -1.0f, 1.5f, 3.8f, 4.2f, 2.0f, 0.5f)),
        BuiltInSpec(PodcastVoiceId, "Podcast Voice", floatArrayOf(-3.5f, -1.0f, 2.0f, 4.0f, 4.5f, 1.5f, -1.5f)),
        BuiltInSpec(AcousticId, "Acoustic", floatArrayOf(2.5f, 2.0f, 1.0f, 1.5f, 2.5f, 2.0f, 1.5f)),
        BuiltInSpec(ClassicalId, "Classical", floatArrayOf(3.0f, 2.0f, 0.0f, -0.5f, 1.0f, 2.5f, 3.5f)),
        BuiltInSpec(RockId, "Rock", floatArrayOf(4.5f, 3.0f, -1.0f, -1.5f, 2.0f, 3.5f, 4.0f)),
        BuiltInSpec(ElectronicId, "Electronic", floatArrayOf(5.0f, 3.5f, 0.5f, -1.5f, 1.5f, 3.5f, 4.5f)),
        BuiltInSpec(JazzId, "Jazz", floatArrayOf(2.5f, 1.5f, -1.0f, 1.5f, 2.5f, 2.0f, 1.5f)),
        BuiltInSpec(PopId, "Pop", floatArrayOf(-1.0f, 1.5f, 3.0f, 3.5f, 2.0f, 0.5f, -0.5f)),
        BuiltInSpec(HipHopId, "Hip-Hop", floatArrayOf(5.5f, 4.5f, 1.0f, -1.0f, 1.0f, 2.5f, 2.0f)),
        BuiltInSpec(TrebleBoostId, "Treble Boost", floatArrayOf(0.0f, 0.0f, 0.0f, 0.5f, 2.5f, 4.5f, 5.5f)),
        BuiltInSpec(VocalId, "Vocal", floatArrayOf(-2.0f, -1.0f, 1.5f, 3.5f, 4.0f, 1.5f, -0.5f)),
        BuiltInSpec(CustomId, "Custom", floatArrayOf(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f)),
    )

    fun isBuiltInId(id: String): Boolean = specs.any { it.id == id }

    fun specById(id: String): BuiltInSpec? = specs.firstOrNull { it.id == id }

    fun allBuiltIn(capabilities: EqualizerCapabilities): List<EqualizerPreset> =
        specs.map { spec ->
            val levels = resolveBandLevelsMb(spec.id, capabilities)
            EqualizerPreset(
                id = spec.id,
                name = spec.name,
                isBuiltIn = true,
                bandLevelsMb = levels,
                bandFrequenciesHz = capabilities.bands.map { it.centerFreqHz },
                parametricBands = resolveParametricBands(spec.id, capabilities, levels),
            )
        }

    fun resolveParametricBands(
        presetId: String,
        capabilities: EqualizerCapabilities,
        bandLevelsMb: List<Int> = resolveBandLevelsMb(presetId, capabilities),
    ): List<ParametricBand> {
        val defaultFreqs = ParametricBiquadMath.DefaultTenBandFrequencies
        return (0 until ParametricBiquadMath.MaxParametricBands).map { idx ->
            val freq = capabilities.bands.getOrNull(idx)?.centerFreqHz?.toFloat()
                ?: defaultFreqs[idx]
            val gainDb = if (presetId == FlatId) {
                0f
            } else {
                val mb = bandLevelsMb.getOrNull(idx) ?: run {
                    val spec = specById(presetId)
                    if (spec != null) (interpolateDb(freq.roundToInt(), anchorFreqsHz, spec.anchorGainsDb) * 100f).roundToInt()
                    else 0
                }
                (mb / 100f).coerceIn(ParametricBiquadMath.MinUiGainDb, ParametricBiquadMath.MaxUiGainDb)
            }
            val filterType = when {
                presetId == PodcastVoiceId && idx == 0 -> ParametricFilterType.HIGH_PASS
                idx == 0 -> ParametricFilterType.LOW_SHELF
                idx == ParametricBiquadMath.MaxParametricBands - 1 -> ParametricFilterType.HIGH_SHELF
                else -> ParametricFilterType.PEAKING
            }
            val resolvedFreq = if (presetId == PodcastVoiceId && idx == 0) 75f else freq
            ParametricBand(
                index = idx,
                enabled = true,
                filterType = filterType,
                frequencyHz = resolvedFreq,
                gainDb = gainDb,
                q = ParametricBiquadMath.DefaultQ,
            )
        }
    }

    /**
     * Maps a built-in preset curve onto the device's actual bands via log2-frequency interpolation,
     * clamped strictly within `[capabilities.minGainMb, capabilities.maxGainMb]`.
     */
    fun resolveBandLevelsMb(presetId: String, capabilities: EqualizerCapabilities): List<Int> {
        val bands = capabilities.bands
        if (bands.isEmpty()) return emptyList()
        val spec = specById(presetId) ?: return List(bands.size) { 0 }
        if (presetId == FlatId) return List(bands.size) { 0 }
        return bands.map { band ->
            val db = interpolateDb(band.centerFreqHz, anchorFreqsHz, spec.anchorGainsDb)
            (db * 100f).roundToInt().coerceIn(capabilities.minGainMb, capabilities.maxGainMb)
        }
    }

    /**
     * Remaps a saved custom preset onto a target device's band layout if the saved band count
     * or center frequencies differ from the active hardware.
     */
    fun remapBandsToDevice(
        savedLevelsMb: List<Int>,
        savedFreqsHz: List<Int>,
        capabilities: EqualizerCapabilities,
    ): List<Int> {
        val targetBands = capabilities.bands
        if (targetBands.isEmpty()) return emptyList()
        if (savedLevelsMb.isEmpty()) return List(targetBands.size) { 0 }
        if (savedLevelsMb.size == targetBands.size &&
            (savedFreqsHz.isEmpty() || savedFreqsHz == targetBands.map { it.centerFreqHz })
        ) {
            return savedLevelsMb.map { it.coerceIn(capabilities.minGainMb, capabilities.maxGainMb) }
        }
        if (savedFreqsHz.size == savedLevelsMb.size && savedFreqsHz.all { it > 0 }) {
            val pairs = savedFreqsHz.zip(savedLevelsMb).sortedBy { it.first }
            val freqs = pairs.map { it.first }.toIntArray()
            val dbs = pairs.map { it.second / 100f }.toFloatArray()
            return targetBands.map { band ->
                val db = interpolateDb(band.centerFreqHz, freqs, dbs)
                (db * 100f).roundToInt().coerceIn(capabilities.minGainMb, capabilities.maxGainMb)
            }
        }
        return targetBands.indices.map { idx ->
            val srcIdx = ((idx.toFloat() / targetBands.size) * savedLevelsMb.size)
                .toInt()
                .coerceIn(0, savedLevelsMb.lastIndex)
            savedLevelsMb[srcIdx].coerceIn(capabilities.minGainMb, capabilities.maxGainMb)
        }
    }

    internal fun interpolateDb(targetFreqHz: Int, freqsHz: IntArray, gainsDb: FloatArray): Float {
        if (freqsHz.isEmpty() || gainsDb.isEmpty()) return 0f
        if (freqsHz.size == 1 || targetFreqHz <= freqsHz.first()) return gainsDb.first()
        if (targetFreqHz >= freqsHz.last()) return gainsDb.last()
        val logTarget = ln(targetFreqHz.coerceAtLeast(1).toDouble())
        for (i in 0 until freqsHz.lastIndex) {
            val f0 = freqsHz[i]
            val f1 = freqsHz[i + 1]
            if (targetFreqHz in f0..f1) {
                val log0 = ln(f0.coerceAtLeast(1).toDouble())
                val log1 = ln(f1.coerceAtLeast(1).toDouble())
                val denom = (log1 - log0).takeIf { it > 1e-6 } ?: return gainsDb[i]
                val t = ((logTarget - log0) / denom).toFloat().coerceIn(0f, 1f)
                return gainsDb[i] + (gainsDb[i + 1] - gainsDb[i]) * t
            }
        }
        return gainsDb.last()
    }

    /**
     * Computes safe automatic headroom attenuation (in dB, <= 0f) to prevent digital clipping
     * when positive equalizer boosts are active.
     */
    fun computeAutoHeadroomDb(
        eqEnabled: Boolean,
        autoClippingProtection: Boolean,
        bandLevelsMb: List<Int>,
        parametricBands: List<ParametricBand> = emptyList(),
    ): Float {
        if (!eqEnabled || !autoClippingProtection) return 0f
        val maxBandMb = (bandLevelsMb.maxOrNull() ?: 0).coerceAtLeast(0)
        val bandHeadroom = if (maxBandMb > 0) -(maxBandMb / 100f).coerceAtMost(12.0f) else 0f
        val parametricHeadroom = if (parametricBands.isNotEmpty()) {
            ParametricBiquadMath.computeCascadeAutoHeadroomDb(
                eqEnabled = true,
                autoClippingProtection = true,
                bands = parametricBands,
            )
        } else {
            0f
        }
        return minOf(bandHeadroom, parametricHeadroom)
    }

    fun parseCsvInts(csv: String): List<Int> =
        csv.split(',')
            .mapNotNull { it.trim().toIntOrNull() }

    fun encodeCsvInts(values: List<Int>): String =
        values.joinToString(",")
}
