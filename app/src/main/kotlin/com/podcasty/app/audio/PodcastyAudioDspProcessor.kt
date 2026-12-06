/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tanh

/**
 * Real-time 64-bit Biquad Parametric Equalizer, Unified ReplayGain / EBU R128 Loudness Normalizer,
 * and Professional Voice Enhancement DSP Media3 AudioProcessor.
 *
 * Implements:
 * - Up to 10 configurable parametric biquad filter bands per channel (`PEAKING`, `LOW_SHELF`,
 *   `HIGH_SHELF`, `LOW_PASS`, `HIGH_PASS`, `NOTCH`).
 * - Unified ReplayGain & EBU R128 Loudness Normalization stage with smooth per-sample cross-buffer
 *   gain ramping and configurable True Peak ceiling (`-1.0 dBTP`).
 * - Real-time zero-allocation EBU R128 K-weighted integrated loudness & True Peak meter
 *   ([EbuR128RealtimeMeter]) so tracks without ReplayGain tags are analyzed once during playback
 *   and cached to Room (`audio_loudness_cache`).
 * - Dedicated 8-stage Voice Enhancement chain for spoken-word audio:
 *   1. Low-frequency rumble reduction (`40..160 Hz` high-pass)
 *   2. Low-mid mud/boxiness cleanup (`250 Hz` peaking cut)
 *   3. Speech clarity boost (`1.65 kHz` peaking)
 *   4. Vocal presence & intelligibility boost (`3.15 kHz` peaking)
 *   5. Consonant articulation / air shelf (`6.8 kHz` high-shelf)
 *   6. Dynamic De-Esser (`6.4 kHz` sidechain sibilance detector + proportional high-frequency attenuation)
 *   7. Smooth Speech Dynamic Range Compressor (fast 8 ms attack, smooth 140 ms release, soft-knee makeup gain)
 *   8. True-Peak Soft-Knee Limiter (`truePeakCeilingLinear`)
 *
 * Real-time thread safety & performance guarantees:
 * - Zero heap allocations, zero locks, zero I/O on the real-time `queueInput()` audio thread.
 * - Pre-allocated 64-bit Direct Form II Transposed state arrays (`z1`, `z2`) for up to 8 channels.
 * - Exact bit-transparent fast path when EQ, Voice Enhancement, and Normalization are disabled/neutral.
 */
@UnstableApi
class PodcastyAudioDspProcessor : BaseAudioProcessor() {

    private class VoiceDspSnapshot(
        val active: Boolean = false,
        val profile: VoiceEnhancementProfile? = null,
        val biquads: Array<BiquadCoefficients> = emptyArray(),
        val deEsserSidechainBiquad: BiquadCoefficients = BiquadCoefficients(),
        val deEsserAmount: Float = 0f,
        val compressionAmount: Float = 0f,
        val compressorThresholdLinear: Float = 0.25f,
        val compressorSlope: Float = 0f,
        val makeupGainLinear: Float = 1.0f,
        val attackCoeff: Float = 0.995f,
        val releaseCoeff: Float = 0.9995f,
        val deEsserAttackCoeff: Float = 0.985f,
        val deEsserReleaseCoeff: Float = 0.9985f,
    )

    private class DspConfigSnapshot(
        val enabled: Boolean = false,
        val directUnprocessed: Boolean = false,
        val parametricBands: List<ParametricBand> = emptyList(),
        val biquadsForSampleRate: Int = 0,
        val activeBiquads: Array<BiquadCoefficients> = emptyArray(),
        val targetLeftGain: Float = 1.0f,
        val targetRightGain: Float = 1.0f,
        val monoEnabled: Boolean = false,
        val limiterEnabled: Boolean = true,
        val limiterCeilingLinear: Float = 0.89125f, // -1.0 dBTP default
        val voiceDsp: VoiceDspSnapshot = VoiceDspSnapshot(),
        val bypassed: Boolean = true,
    )

    private val configRef = AtomicReference(DspConfigSnapshot())
    private val clippedSamplesCounter = AtomicLong(0L)

    // Pre-allocated real-time EBU R128 loudness & True Peak meter (zero allocations on audio thread)
    private val r128Meter = EbuR128RealtimeMeter()

    @Volatile
    var lastConfiguredFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET
        private set

    // Pre-allocated Direct Form II Transposed filter state for 10-band EQ: [bandIndex * MaxSupportedChannels + channel]
    private val z1State = DoubleArray(ParametricBiquadMath.MaxParametricBands * MaxSupportedChannels)
    private val z2State = DoubleArray(ParametricBiquadMath.MaxParametricBands * MaxSupportedChannels)

    // Pre-allocated Direct Form II Transposed filter state for 5 Voice Enhancement EQ stages
    private val voiceZ1State = DoubleArray(MaxVoiceBiquadStages * MaxSupportedChannels)
    private val voiceZ2State = DoubleArray(MaxVoiceBiquadStages * MaxSupportedChannels)

    // Pre-allocated De-Esser sidechain filter state & envelope per channel
    private val deEsserScZ1 = DoubleArray(MaxSupportedChannels)
    private val deEsserScZ2 = DoubleArray(MaxSupportedChannels)
    private var deEsserEnvelope: Float = 0.0f

    // Pre-allocated Speech Dynamic Range Compressor envelope follower
    private var drcEnvelope: Float = 0.0f

    // Audio-thread smoothed gain state (prevents pops/clicks when changing preamp, normalization, or presets)
    private var currentLeftGain: Float = 1.0f
    private var currentRightGain: Float = 1.0f
    private var activeBiquadCountOnAudioThread: Int = 0
    private var voiceWasActiveOnAudioThread: Boolean = false

    fun isBypassed(): Boolean = configRef.get().bypassed

    fun getClippedSampleCount(): Long = clippedSamplesCounter.get()

    fun resetClippedSampleCount() {
        clippedSamplesCounter.set(0L)
    }

    /**
     * Resets the real-time EBU R128 loudness integrator at the start of a new track/episode.
     */
    fun resetRealtimeLoudnessMeter() {
        val fmt = lastConfiguredFormat
        if (fmt.sampleRate > 0 && fmt.channelCount > 0) {
            r128Meter.configure(fmt.sampleRate, fmt.channelCount)
        }
        r128Meter.reset()
    }

    /**
     * Reads the current track's measured EBU R128 integrated loudness (LUFS) and True Peak (linear)
     * if at least 2.4 seconds of non-silent audio have been played.
     */
    fun getMeasuredLoudnessSnapshot(): Pair<Float, Float>? {
        val lufs = r128Meter.computeIntegratedLufs() ?: return null
        val peak = r128Meter.truePeakLinear.takeIf { it > 0.0001f } ?: return null
        return lufs to peak
    }

    private fun buildVoiceDspSnapshot(
        voiceActive: Boolean,
        voiceProfile: VoiceEnhancementProfile?,
        sampleRateHz: Int,
    ): VoiceDspSnapshot {
        if (!voiceActive || voiceProfile == null) {
            return VoiceDspSnapshot(active = false)
        }
        val sr = sampleRateHz.coerceIn(8_000, 384_000)
        val stageBands = listOf(
            // 1. Low-frequency rumble reduction (2nd-order Butterworth High-Pass)
            ParametricBand(
                index = 0,
                enabled = voiceProfile.rumbleCutoffHz > 25f,
                filterType = ParametricFilterType.HIGH_PASS,
                frequencyHz = voiceProfile.rumbleCutoffHz.coerceIn(40f, 160f),
                gainDb = 0f,
                q = 0.7071f,
            ),
            // 2. Low-mid mud & room boominess cut (~250 Hz)
            ParametricBand(
                index = 1,
                enabled = abs(voiceProfile.mudCutDb) >= 0.1f,
                filterType = ParametricFilterType.PEAKING,
                frequencyHz = 250f,
                gainDb = voiceProfile.mudCutDb.coerceIn(-8f, 0f),
                q = 1.15f,
            ),
            // 3. Speech formant clarity boost (~1650 Hz)
            ParametricBand(
                index = 2,
                enabled = abs(voiceProfile.clarityGainDb) >= 0.1f,
                filterType = ParametricFilterType.PEAKING,
                frequencyHz = 1_650f,
                gainDb = voiceProfile.clarityGainDb.coerceIn(-3f, 9f),
                q = 1.10f,
            ),
            // 4. Vocal presence & consonant intelligibility (~3150 Hz)
            ParametricBand(
                index = 3,
                enabled = abs(voiceProfile.presenceGainDb) >= 0.1f,
                filterType = ParametricFilterType.PEAKING,
                frequencyHz = 3_150f,
                gainDb = voiceProfile.presenceGainDb.coerceIn(-3f, 9f),
                q = 1.05f,
            ),
            // 5. Articulation air shelf (~6800 Hz)
            ParametricBand(
                index = 4,
                enabled = abs(voiceProfile.airGainDb) >= 0.1f,
                filterType = ParametricFilterType.HIGH_SHELF,
                frequencyHz = 6_800f,
                gainDb = voiceProfile.airGainDb.coerceIn(-3f, 6f),
                q = 0.7071f,
            ),
        )
        val voiceCoeffs = stageBands
            .mapNotNull { band ->
                ParametricBiquadMath.designBiquad(band, sr).takeIf { !it.isIdentity && it.isStable }
            }
            .toTypedArray()

        // De-Esser sibilance detection peaking filter at 6.4 kHz (+12 dB Q=2.2 sidechain emphasis)
        val scBand = ParametricBand(
            index = 0,
            enabled = true,
            filterType = ParametricFilterType.PEAKING,
            frequencyHz = 6_400f,
            gainDb = 12.0f,
            q = 2.2f,
        )
        val scBiquad = ParametricBiquadMath.designBiquad(scBand, sr)

        val compAmt = voiceProfile.compressionAmount.coerceIn(0f, 1f)
        // Threshold between -14 dBFS (0.20) and -22 dBFS (0.08) depending on compression amount
        val thresholdDb = -12.0f - (compAmt * 10.0f)
        val thresholdLinear = 10.0.pow(thresholdDb / 20.0).toFloat()
        val slope = (compAmt * 0.65f).coerceIn(0f, 0.75f)
        val makeupLinear = 10.0.pow(voiceProfile.makeupGainDb.coerceIn(0f, 9f) / 20.0).toFloat()

        // Envelope time constants: 8 ms attack, 140 ms release for speech DRC; 2 ms attack, 35 ms release for De-Esser
        val attackSamples = (sr * 0.008).coerceAtLeast(1.0)
        val releaseSamples = (sr * 0.140).coerceAtLeast(1.0)
        val deEssAttackSamples = (sr * 0.002).coerceAtLeast(1.0)
        val deEssReleaseSamples = (sr * 0.035).coerceAtLeast(1.0)

        return VoiceDspSnapshot(
            active = true,
            profile = voiceProfile,
            biquads = voiceCoeffs,
            deEsserSidechainBiquad = scBiquad,
            deEsserAmount = voiceProfile.deEsserAmount.coerceIn(0f, 1f),
            compressionAmount = compAmt,
            compressorThresholdLinear = thresholdLinear,
            compressorSlope = slope,
            makeupGainLinear = makeupLinear,
            attackCoeff = exp(-1.0 / attackSamples).toFloat(),
            releaseCoeff = exp(-1.0 / releaseSamples).toFloat(),
            deEsserAttackCoeff = exp(-1.0 / deEssAttackSamples).toFloat(),
            deEsserReleaseCoeff = exp(-1.0 / deEssReleaseSamples).toFloat(),
        )
    }

    /**
     * Updates live DSP, 10-band parametric EQ, unified normalization gain, and Voice Enhancement
     * parameters safely from any thread.
     */
    fun updateParameters(
        enabled: Boolean,
        preampDb: Float,
        autoHeadroomDb: Float,
        balance: Float,
        monoAudio: Boolean,
        parametricBands: List<ParametricBand> = emptyList(),
        limiterEnabled: Boolean = true,
        directUnprocessed: Boolean = false,
        normalizationGainDb: Float = 0.0f,
        limiterCeilingDb: Float = -0.35f,
        voiceEnhancementActive: Boolean = false,
        voiceEnhancementProfile: VoiceEnhancementProfile? = null,
    ) {
        if (directUnprocessed || (!enabled && abs(normalizationGainDb) < 0.01f && !voiceEnhancementActive)) {
            configRef.set(
                DspConfigSnapshot(
                    enabled = false,
                    directUnprocessed = directUnprocessed,
                    bypassed = true,
                ),
            )
            return
        }

        val sr = lastConfiguredFormat.sampleRate.takeIf { it > 0 } ?: 48_000
        val activeCoeffs = if (enabled) {
            parametricBands
                .take(ParametricBiquadMath.MaxParametricBands)
                .mapNotNull { band ->
                    ParametricBiquadMath.designBiquad(band, sr).takeIf { !it.isIdentity && it.isStable }
                }
                .toTypedArray()
        } else {
            emptyArray()
        }

        val voiceSnap = buildVoiceDspSnapshot(
            voiceActive = voiceEnhancementActive,
            voiceProfile = voiceEnhancementProfile,
            sampleRateHz = sr,
        )

        val clampedPreamp = if (enabled) preampDb.coerceIn(-24.0f, 6.0f) else 0.0f
        val clampedHeadroom = if (enabled) autoHeadroomDb.coerceIn(-15.0f, 0.0f) else 0.0f
        val clampedNorm = normalizationGainDb.coerceIn(-18.0f, 18.0f)
        val totalGainDb = (clampedPreamp + clampedHeadroom + clampedNorm).coerceIn(-30.0f, 18.0f)
        val clampedBalance = if (enabled) balance.coerceIn(-1.0f, 1.0f) else 0.0f
        val effectiveMono = enabled && monoAudio

        val effectiveCeilingDb = if (voiceSnap.active && voiceEnhancementProfile != null) {
            minOf(limiterCeilingDb, voiceEnhancementProfile.limiterCeilingDb)
        } else {
            limiterCeilingDb
        }.coerceIn(-6.0f, -0.05f)
        val ceilingLinear = 10.0.pow(effectiveCeilingDb / 20.0).toFloat().coerceIn(0.45f, 0.999f)

        val isNeutral = activeCoeffs.isEmpty() &&
            !voiceSnap.active &&
            abs(totalGainDb) < 0.01f &&
            abs(clampedBalance) < 0.01f &&
            !effectiveMono
        if (isNeutral) {
            configRef.set(
                DspConfigSnapshot(
                    enabled = enabled,
                    directUnprocessed = false,
                    parametricBands = parametricBands,
                    biquadsForSampleRate = sr,
                    activeBiquads = emptyArray(),
                    targetLeftGain = 1.0f,
                    targetRightGain = 1.0f,
                    monoEnabled = false,
                    limiterEnabled = limiterEnabled,
                    limiterCeilingLinear = ceilingLinear,
                    voiceDsp = voiceSnap,
                    bypassed = true,
                ),
            )
            return
        }

        val linearGain = 10.0.pow(totalGainDb / 20.0).toFloat()
        val leftBal = if (clampedBalance > 0f) (1.0f - clampedBalance).coerceIn(0f, 1f) else 1.0f
        val rightBal = if (clampedBalance < 0f) (1.0f + clampedBalance).coerceIn(0f, 1f) else 1.0f

        configRef.set(
            DspConfigSnapshot(
                enabled = enabled || abs(clampedNorm) >= 0.01f || voiceSnap.active,
                directUnprocessed = false,
                parametricBands = parametricBands,
                biquadsForSampleRate = sr,
                activeBiquads = activeCoeffs,
                targetLeftGain = linearGain * leftBal,
                targetRightGain = linearGain * rightBal,
                monoEnabled = effectiveMono,
                limiterEnabled = limiterEnabled || voiceSnap.active,
                limiterCeilingLinear = ceilingLinear,
                voiceDsp = voiceSnap,
                bypassed = false,
            ),
        )
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (!supported) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        val prevSampleRate = lastConfiguredFormat.sampleRate
        lastConfiguredFormat = inputAudioFormat
        r128Meter.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        if (inputAudioFormat.sampleRate > 0 && inputAudioFormat.sampleRate != prevSampleRate) {
            // Re-design biquad coefficients for the new track's exact sample rate
            val current = configRef.get()
            if (current.enabled && !current.directUnprocessed) {
                val redesigned = if (current.parametricBands.isNotEmpty() && current.activeBiquads.isNotEmpty()) {
                    current.parametricBands
                        .take(ParametricBiquadMath.MaxParametricBands)
                        .mapNotNull { band ->
                            ParametricBiquadMath.designBiquad(band, inputAudioFormat.sampleRate)
                                .takeIf { !it.isIdentity && it.isStable }
                        }
                        .toTypedArray()
                } else {
                    emptyArray()
                }
                val redesignedVoice = buildVoiceDspSnapshot(
                    voiceActive = current.voiceDsp.active,
                    voiceProfile = current.voiceDsp.profile,
                    sampleRateHz = inputAudioFormat.sampleRate,
                )
                configRef.set(
                    DspConfigSnapshot(
                        enabled = current.enabled,
                        directUnprocessed = current.directUnprocessed,
                        parametricBands = current.parametricBands,
                        biquadsForSampleRate = inputAudioFormat.sampleRate,
                        activeBiquads = redesigned,
                        targetLeftGain = current.targetLeftGain,
                        targetRightGain = current.targetRightGain,
                        monoEnabled = current.monoEnabled,
                        limiterEnabled = current.limiterEnabled,
                        limiterCeilingLinear = current.limiterCeilingLinear,
                        voiceDsp = redesignedVoice,
                        bypassed = current.bypassed && redesigned.isEmpty() && !redesignedVoice.active,
                    ),
                )
            }
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val outputBuffer = replaceOutputBuffer(remaining)
        val cfg = configRef.get()
        val tgtL = cfg.targetLeftGain
        val tgtR = cfg.targetRightGain
        val mono = cfg.monoEnabled
        val biquads = cfg.activeBiquads
        val voice = cfg.voiceDsp
        val ceiling = cfg.limiterCeilingLinear

        // Clear unused higher filter stage states when band count decreases
        if (biquads.size < activeBiquadCountOnAudioThread) {
            for (b in biquads.size until activeBiquadCountOnAudioThread) {
                val base = b * MaxSupportedChannels
                for (c in 0 until MaxSupportedChannels) {
                    z1State[base + c] = 0.0
                    z2State[base + c] = 0.0
                }
            }
        }
        activeBiquadCountOnAudioThread = biquads.size

        if (!voice.active && voiceWasActiveOnAudioThread) {
            voiceZ1State.fill(0.0)
            voiceZ2State.fill(0.0)
            deEsserScZ1.fill(0.0)
            deEsserScZ2.fill(0.0)
            deEsserEnvelope = 0.0f
            drcEnvelope = 0.0f
        }
        voiceWasActiveOnAudioThread = voice.active

        // Exact bit-transparent fast path when bypassed and ramp has settled to unity
        if (cfg.bypassed &&
            biquads.isEmpty() &&
            !voice.active &&
            abs(currentLeftGain - 1.0f) < 0.0005f &&
            abs(currentRightGain - 1.0f) < 0.0005f
        ) {
            currentLeftGain = 1.0f
            currentRightGain = 1.0f
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }

        val channels = inputAudioFormat.channelCount.coerceIn(1, MaxSupportedChannels)
        val limitSafety = cfg.limiterEnabled
        val src = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val dst = outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> processPcm16(src, dst, channels, tgtL, tgtR, mono, limitSafety, ceiling, biquads, voice)
            C.ENCODING_PCM_FLOAT -> processPcmFloat(src, dst, channels, tgtL, tgtR, mono, limitSafety, ceiling, biquads, voice)
            C.ENCODING_PCM_24BIT -> processPcm24(src, dst, channels, tgtL, tgtR, mono, limitSafety, ceiling, biquads, voice)
            C.ENCODING_PCM_32BIT -> processPcm32(src, dst, channels, tgtL, tgtR, mono, limitSafety, ceiling, biquads, voice)
            else -> dst.put(src)
        }
        dst.flip()
    }

    private fun processSampleThroughBiquads(
        sample: Double,
        channel: Int,
        biquads: Array<BiquadCoefficients>,
    ): Double {
        var x = sample
        for (b in biquads.indices) {
            val coeff = biquads[b]
            val stateIdx = b * MaxSupportedChannels + channel
            val z1 = z1State[stateIdx]
            val z2 = z2State[stateIdx]
            val y = coeff.b0 * x + z1
            z1State[stateIdx] = coeff.b1 * x - coeff.a1 * y + z2
            z2State[stateIdx] = coeff.b2 * x - coeff.a2 * y
            x = y
        }
        return x
    }

    private fun processSampleThroughVoiceBiquads(
        sample: Double,
        channel: Int,
        voiceBiquads: Array<BiquadCoefficients>,
    ): Double {
        var x = sample
        for (b in voiceBiquads.indices) {
            val coeff = voiceBiquads[b]
            val stateIdx = b * MaxSupportedChannels + channel
            val z1 = voiceZ1State[stateIdx]
            val z2 = voiceZ2State[stateIdx]
            val y = coeff.b0 * x + z1
            voiceZ1State[stateIdx] = coeff.b1 * x - coeff.a1 * y + z2
            voiceZ2State[stateIdx] = coeff.b2 * x - coeff.a2 * y
            x = y
        }
        return x
    }

    /**
     * Processes a stereo or mono frame through the Voice Enhancement DSP chain:
     * 1. Voice biquad stages (Rumble HPF, Mud cut, Clarity, Presence, Air shelf)
     * 2. Dynamic De-Esser (sidechain sibilance detector at 6.4 kHz -> smooth high-frequency gain reduction)
     * 3. Smooth Speech Dynamic Range Compressor (envelope follower + soft-knee gain reduction + makeup gain)
     */
    private fun computeVoiceDynamicGain(
        sampleL: Float,
        sampleR: Float,
        voice: VoiceDspSnapshot,
    ): Float {
        var combinedGain = 1.0f

        // Stage A: Dynamic De-Esser
        if (voice.deEsserAmount > 0.01f && !voice.deEsserSidechainBiquad.isIdentity) {
            val sc = voice.deEsserSidechainBiquad
            val xL = sampleL.toDouble()
            val yL = sc.b0 * xL + deEsserScZ1[0]
            deEsserScZ1[0] = sc.b1 * xL - sc.a1 * yL + deEsserScZ2[0]
            deEsserScZ2[0] = sc.b2 * xL - sc.a2 * yL

            val xR = sampleR.toDouble()
            val yR = sc.b0 * xR + deEsserScZ1[1]
            deEsserScZ1[1] = sc.b1 * xR - sc.a1 * yR + deEsserScZ2[1]
            deEsserScZ2[1] = sc.b2 * xR - sc.a2 * yR

            val scPeak = max(abs(yL), abs(yR)).toFloat()
            val coeff = if (scPeak > deEsserEnvelope) voice.deEsserAttackCoeff else voice.deEsserReleaseCoeff
            deEsserEnvelope = coeff * deEsserEnvelope + (1.0f - coeff) * scPeak

            val sibilanceThreshold = 0.22f
            if (deEsserEnvelope > sibilanceThreshold) {
                val excess = (deEsserEnvelope - sibilanceThreshold) * voice.deEsserAmount * 1.6f
                val deEssGain = (1.0f / (1.0f + excess)).coerceIn(0.52f, 1.0f)
                combinedGain *= deEssGain
            }
        }

        // Stage B: Speech Dynamic Range Compressor (DRC)
        if (voice.compressionAmount > 0.01f) {
            val framePeak = max(abs(sampleL), abs(sampleR))
            val coeff = if (framePeak > drcEnvelope) voice.attackCoeff else voice.releaseCoeff
            drcEnvelope = coeff * drcEnvelope + (1.0f - coeff) * framePeak

            val thresh = voice.compressorThresholdLinear
            val compGain = if (drcEnvelope > thresh && thresh > 0.001f) {
                // Soft-knee power-law gain reduction: (env / thresh)^(-slope)
                (drcEnvelope / thresh).toDouble().pow(-voice.compressorSlope.toDouble()).toFloat()
            } else {
                1.0f
            }
            // Noise gate floor protection: avoid boosting silent room floor below -48 dBFS (0.004)
            val noiseFloorFade = if (drcEnvelope < 0.004f) {
                1.0f + (voice.makeupGainLinear - 1.0f) * (drcEnvelope / 0.004f).coerceIn(0f, 1f)
            } else {
                voice.makeupGainLinear
            }
            combinedGain *= (compGain * noiseFloorFade)
        }

        return combinedGain
    }

    private fun finalizeSample(sample: Float, limitSafety: Boolean, ceilingLinear: Float): Float {
        if (abs(sample) > 1.0f) {
            clippedSamplesCounter.incrementAndGet()
        }
        return if (limitSafety) {
            softLimitWithCeiling(sample, ceilingLinear)
        } else {
            sample.coerceIn(-1.0f, 1.0f)
        }
    }

    private fun processPcm16(
        src: ByteBuffer,
        dst: ByteBuffer,
        channels: Int,
        tgtL: Float,
        tgtR: Float,
        mono: Boolean,
        limitSafety: Boolean,
        ceilingLinear: Float,
        biquads: Array<BiquadCoefficients>,
        voice: VoiceDspSnapshot,
    ) {
        val frameBytes = channels * 2
        val frames = src.remaining() / frameBytes
        if (frames <= 0) {
            dst.put(src)
            return
        }
        val stepL = (tgtL - currentLeftGain) / frames
        val stepR = (tgtR - currentRightGain) / frames
        var gL = currentLeftGain
        var gR = currentRightGain
        val invScale = 1.0f / 32768.0f
        val hasBiquads = biquads.isNotEmpty()
        val hasVoice = voice.active
        val voiceBiquads = voice.biquads

        for (f in 0 until frames) {
            gL += stepL
            gR += stepR
            if (channels == 2) {
                val rawL = src.short.toFloat() * invScale
                val rawR = src.short.toFloat() * invScale
                r128Meter.processFrame(rawL, rawR)
                var outL: Float
                var outR: Float
                if (mono) {
                    val m = (rawL + rawR) * 0.5f
                    outL = m * gL
                    outR = m * gR
                } else {
                    outL = rawL * gL
                    outR = rawR * gR
                }
                if (hasVoice) {
                    if (voiceBiquads.isNotEmpty()) {
                        outL = processSampleThroughVoiceBiquads(outL.toDouble(), 0, voiceBiquads).toFloat()
                        outR = processSampleThroughVoiceBiquads(outR.toDouble(), 1, voiceBiquads).toFloat()
                    }
                    val dynGain = computeVoiceDynamicGain(outL, outR, voice)
                    outL *= dynGain
                    outR *= dynGain
                }
                if (hasBiquads) {
                    outL = processSampleThroughBiquads(outL.toDouble(), 0, biquads).toFloat()
                    outR = processSampleThroughBiquads(outR.toDouble(), 1, biquads).toFloat()
                }
                outL = finalizeSample(outL, limitSafety, ceilingLinear)
                outR = finalizeSample(outR, limitSafety, ceilingLinear)
                dst.putShort(floatToPcm16(outL))
                dst.putShort(floatToPcm16(outR))
            } else {
                val g = (gL + gR) * 0.5f
                for (c in 0 until channels) {
                    val raw = src.short.toFloat() * invScale
                    if (c == 0) r128Meter.processFrame(raw, raw)
                    var s = raw * g
                    if (hasVoice) {
                        if (voiceBiquads.isNotEmpty()) {
                            s = processSampleThroughVoiceBiquads(s.toDouble(), c, voiceBiquads).toFloat()
                        }
                        if (c == 0) {
                            val dynGain = computeVoiceDynamicGain(s, s, voice)
                            s *= dynGain
                        }
                    }
                    if (hasBiquads) {
                        s = processSampleThroughBiquads(s.toDouble(), c, biquads).toFloat()
                    }
                    s = finalizeSample(s, limitSafety, ceilingLinear)
                    dst.putShort(floatToPcm16(s))
                }
            }
        }
        currentLeftGain = tgtL
        currentRightGain = tgtR
        if (src.hasRemaining()) dst.put(src)
    }

    private fun processPcmFloat(
        src: ByteBuffer,
        dst: ByteBuffer,
        channels: Int,
        tgtL: Float,
        tgtR: Float,
        mono: Boolean,
        limitSafety: Boolean,
        ceilingLinear: Float,
        biquads: Array<BiquadCoefficients>,
        voice: VoiceDspSnapshot,
    ) {
        val frameBytes = channels * 4
        val frames = src.remaining() / frameBytes
        if (frames <= 0) {
            dst.put(src)
            return
        }
        val stepL = (tgtL - currentLeftGain) / frames
        val stepR = (tgtR - currentRightGain) / frames
        var gL = currentLeftGain
        var gR = currentRightGain
        val hasBiquads = biquads.isNotEmpty()
        val hasVoice = voice.active
        val voiceBiquads = voice.biquads

        for (f in 0 until frames) {
            gL += stepL
            gR += stepR
            if (channels == 2) {
                val rawL = src.float
                val rawR = src.float
                r128Meter.processFrame(rawL, rawR)
                var outL: Float
                var outR: Float
                if (mono) {
                    val m = (rawL + rawR) * 0.5f
                    outL = m * gL
                    outR = m * gR
                } else {
                    outL = rawL * gL
                    outR = rawR * gR
                }
                if (hasVoice) {
                    if (voiceBiquads.isNotEmpty()) {
                        outL = processSampleThroughVoiceBiquads(outL.toDouble(), 0, voiceBiquads).toFloat()
                        outR = processSampleThroughVoiceBiquads(outR.toDouble(), 1, voiceBiquads).toFloat()
                    }
                    val dynGain = computeVoiceDynamicGain(outL, outR, voice)
                    outL *= dynGain
                    outR *= dynGain
                }
                if (hasBiquads) {
                    outL = processSampleThroughBiquads(outL.toDouble(), 0, biquads).toFloat()
                    outR = processSampleThroughBiquads(outR.toDouble(), 1, biquads).toFloat()
                }
                outL = finalizeSample(outL, limitSafety, ceilingLinear)
                outR = finalizeSample(outR, limitSafety, ceilingLinear)
                dst.putFloat(outL)
                dst.putFloat(outR)
            } else {
                val g = (gL + gR) * 0.5f
                for (c in 0 until channels) {
                    val raw = src.float
                    if (c == 0) r128Meter.processFrame(raw, raw)
                    var s = raw * g
                    if (hasVoice) {
                        if (voiceBiquads.isNotEmpty()) {
                            s = processSampleThroughVoiceBiquads(s.toDouble(), c, voiceBiquads).toFloat()
                        }
                        if (c == 0) {
                            val dynGain = computeVoiceDynamicGain(s, s, voice)
                            s *= dynGain
                        }
                    }
                    if (hasBiquads) {
                        s = processSampleThroughBiquads(s.toDouble(), c, biquads).toFloat()
                    }
                    s = finalizeSample(s, limitSafety, ceilingLinear)
                    dst.putFloat(s)
                }
            }
        }
        currentLeftGain = tgtL
        currentRightGain = tgtR
        if (src.hasRemaining()) dst.put(src)
    }

    private fun processPcm24(
        src: ByteBuffer,
        dst: ByteBuffer,
        channels: Int,
        tgtL: Float,
        tgtR: Float,
        mono: Boolean,
        limitSafety: Boolean,
        ceilingLinear: Float,
        biquads: Array<BiquadCoefficients>,
        voice: VoiceDspSnapshot,
    ) {
        val frameBytes = channels * 3
        val frames = src.remaining() / frameBytes
        if (frames <= 0) {
            dst.put(src)
            return
        }
        val stepL = (tgtL - currentLeftGain) / frames
        val stepR = (tgtR - currentRightGain) / frames
        var gL = currentLeftGain
        var gR = currentRightGain
        val invScale = 1.0f / 8388608.0f
        val hasBiquads = biquads.isNotEmpty()
        val hasVoice = voice.active
        val voiceBiquads = voice.biquads

        for (f in 0 until frames) {
            gL += stepL
            gR += stepR
            if (channels == 2) {
                val rawL = readInt24(src) * invScale
                val rawR = readInt24(src) * invScale
                r128Meter.processFrame(rawL, rawR)
                var outL: Float
                var outR: Float
                if (mono) {
                    val m = (rawL + rawR) * 0.5f
                    outL = m * gL
                    outR = m * gR
                } else {
                    outL = rawL * gL
                    outR = rawR * gR
                }
                if (hasVoice) {
                    if (voiceBiquads.isNotEmpty()) {
                        outL = processSampleThroughVoiceBiquads(outL.toDouble(), 0, voiceBiquads).toFloat()
                        outR = processSampleThroughVoiceBiquads(outR.toDouble(), 1, voiceBiquads).toFloat()
                    }
                    val dynGain = computeVoiceDynamicGain(outL, outR, voice)
                    outL *= dynGain
                    outR *= dynGain
                }
                if (hasBiquads) {
                    outL = processSampleThroughBiquads(outL.toDouble(), 0, biquads).toFloat()
                    outR = processSampleThroughBiquads(outR.toDouble(), 1, biquads).toFloat()
                }
                outL = finalizeSample(outL, limitSafety, ceilingLinear)
                outR = finalizeSample(outR, limitSafety, ceilingLinear)
                writeInt24(dst, floatToPcm24(outL))
                writeInt24(dst, floatToPcm24(outR))
            } else {
                val g = (gL + gR) * 0.5f
                for (c in 0 until channels) {
                    val raw = readInt24(src) * invScale
                    if (c == 0) r128Meter.processFrame(raw, raw)
                    var s = raw * g
                    if (hasVoice) {
                        if (voiceBiquads.isNotEmpty()) {
                            s = processSampleThroughVoiceBiquads(s.toDouble(), c, voiceBiquads).toFloat()
                        }
                        if (c == 0) {
                            val dynGain = computeVoiceDynamicGain(s, s, voice)
                            s *= dynGain
                        }
                    }
                    if (hasBiquads) {
                        s = processSampleThroughBiquads(s.toDouble(), c, biquads).toFloat()
                    }
                    s = finalizeSample(s, limitSafety, ceilingLinear)
                    writeInt24(dst, floatToPcm24(s))
                }
            }
        }
        currentLeftGain = tgtL
        currentRightGain = tgtR
        if (src.hasRemaining()) dst.put(src)
    }

    private fun processPcm32(
        src: ByteBuffer,
        dst: ByteBuffer,
        channels: Int,
        tgtL: Float,
        tgtR: Float,
        mono: Boolean,
        limitSafety: Boolean,
        ceilingLinear: Float,
        biquads: Array<BiquadCoefficients>,
        voice: VoiceDspSnapshot,
    ) {
        val frameBytes = channels * 4
        val frames = src.remaining() / frameBytes
        if (frames <= 0) {
            dst.put(src)
            return
        }
        val stepL = (tgtL - currentLeftGain) / frames
        val stepR = (tgtR - currentRightGain) / frames
        var gL = currentLeftGain
        var gR = currentRightGain
        val invScale = 1.0 / 2147483648.0
        val hasBiquads = biquads.isNotEmpty()
        val hasVoice = voice.active
        val voiceBiquads = voice.biquads

        for (f in 0 until frames) {
            gL += stepL
            gR += stepR
            if (channels == 2) {
                val rawL = (src.int.toDouble() * invScale).toFloat()
                val rawR = (src.int.toDouble() * invScale).toFloat()
                r128Meter.processFrame(rawL, rawR)
                var outL: Float
                var outR: Float
                if (mono) {
                    val m = (rawL + rawR) * 0.5f
                    outL = m * gL
                    outR = m * gR
                } else {
                    outL = rawL * gL
                    outR = rawR * gR
                }
                if (hasVoice) {
                    if (voiceBiquads.isNotEmpty()) {
                        outL = processSampleThroughVoiceBiquads(outL.toDouble(), 0, voiceBiquads).toFloat()
                        outR = processSampleThroughVoiceBiquads(outR.toDouble(), 1, voiceBiquads).toFloat()
                    }
                    val dynGain = computeVoiceDynamicGain(outL, outR, voice)
                    outL *= dynGain
                    outR *= dynGain
                }
                if (hasBiquads) {
                    outL = processSampleThroughBiquads(outL.toDouble(), 0, biquads).toFloat()
                    outR = processSampleThroughBiquads(outR.toDouble(), 1, biquads).toFloat()
                }
                outL = finalizeSample(outL, limitSafety, ceilingLinear)
                outR = finalizeSample(outR, limitSafety, ceilingLinear)
                dst.putInt(floatToPcm32(outL))
                dst.putInt(floatToPcm32(outR))
            } else {
                val g = (gL + gR) * 0.5f
                for (c in 0 until channels) {
                    val raw = (src.int.toDouble() * invScale).toFloat()
                    if (c == 0) r128Meter.processFrame(raw, raw)
                    var s = raw * g
                    if (hasVoice) {
                        if (voiceBiquads.isNotEmpty()) {
                            s = processSampleThroughVoiceBiquads(s.toDouble(), c, voiceBiquads).toFloat()
                        }
                        if (c == 0) {
                            val dynGain = computeVoiceDynamicGain(s, s, voice)
                            s *= dynGain
                        }
                    }
                    if (hasBiquads) {
                        s = processSampleThroughBiquads(s.toDouble(), c, biquads).toFloat()
                    }
                    s = finalizeSample(s, limitSafety, ceilingLinear)
                    dst.putInt(floatToPcm32(s))
                }
            }
        }
        currentLeftGain = tgtL
        currentRightGain = tgtR
        if (src.hasRemaining()) dst.put(src)
    }

    override fun onFlush() {
        val cfg = configRef.get()
        currentLeftGain = cfg.targetLeftGain
        currentRightGain = cfg.targetRightGain
        z1State.fill(0.0)
        z2State.fill(0.0)
        voiceZ1State.fill(0.0)
        voiceZ2State.fill(0.0)
        deEsserScZ1.fill(0.0)
        deEsserScZ2.fill(0.0)
        deEsserEnvelope = 0.0f
        drcEnvelope = 0.0f
    }

    override fun onReset() {
        currentLeftGain = 1.0f
        currentRightGain = 1.0f
        z1State.fill(0.0)
        z2State.fill(0.0)
        voiceZ1State.fill(0.0)
        voiceZ2State.fill(0.0)
        deEsserScZ1.fill(0.0)
        deEsserScZ2.fill(0.0)
        deEsserEnvelope = 0.0f
        drcEnvelope = 0.0f
        activeBiquadCountOnAudioThread = 0
        voiceWasActiveOnAudioThread = false
        r128Meter.reset()
    }

    companion object {
        private const val MaxSupportedChannels = 8
        private const val MaxVoiceBiquadStages = 5
        private const val SoftLimitThreshold = 0.96f
        private const val SoftLimitHeadroom = 0.039f

        internal fun softLimit(sample: Float): Float =
            softLimitWithCeiling(sample, 0.9999f)

        internal fun softLimitWithCeiling(sample: Float, ceilingLinear: Float): Float {
            val ceiling = ceilingLinear.coerceIn(0.45f, 0.9999f)
            val kneeStart = minOf(SoftLimitThreshold, ceiling * 0.94f)
            val absSample = abs(sample)
            if (absSample <= kneeStart) return sample
            val headroom = (ceiling - kneeStart).coerceAtLeast(0.01f)
            val excess = (absSample - kneeStart) / headroom
            val limited = kneeStart + headroom * tanh(excess.toDouble()).toFloat()
            return if (sample >= 0f) limited.coerceAtMost(ceiling) else (-limited).coerceAtLeast(-ceiling)
        }

        private fun floatToPcm16(sample: Float): Short =
            (sample.coerceIn(-1.0f, 1.0f) * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()

        private fun floatToPcm24(sample: Float): Int =
            (sample.coerceIn(-1.0f, 1.0f) * 8388607.0f).toInt().coerceIn(-8388608, 8388607)

        private fun floatToPcm32(sample: Float): Int =
            (sample.coerceIn(-1.0f, 1.0f).toDouble() * 2147483647.0).toLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

        private fun readInt24(buf: ByteBuffer): Int {
            val b0 = buf.get().toInt() and 0xFF
            val b1 = buf.get().toInt() and 0xFF
            val b2 = buf.get().toInt()
            return (b2 shl 16) or (b1 shl 8) or b0
        }

        private fun writeInt24(buf: ByteBuffer, value: Int) {
            buf.put((value and 0xFF).toByte())
            buf.put(((value ushr 8) and 0xFF).toByte())
            buf.put(((value ushr 16) and 0xFF).toByte())
        }
    }
}
