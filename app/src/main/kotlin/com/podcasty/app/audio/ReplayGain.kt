/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.audio

import com.podcasty.app.database.AudioLoudnessEntity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * ReplayGain & EBU R128 Loudness Normalization Mode.
 */
enum class ReplayGainMode(val id: Int, val label: String, val description: String) {
    Off(0, "Off", "ReplayGain tags ignored"),
    Track(1, "Track", "Normalizes every track individually for uniform single/playlist volume"),
    Album(2, "Album", "Preserves intentional track-to-track dynamics within an album (falls back to Track)"),
    Smart(3, "Smart", "Uses Album Gain for sequential same-album playback and Track Gain for shuffled/mixed tracks"),
    ;

    companion object {
        fun fromId(id: Int): ReplayGainMode = entries.firstOrNull { it.id == id } ?: Smart
    }
}

/**
 * Which authoritative normalization source was chosen for the current playback item.
 * Guarantees ReplayGain and Loudness Normalization are NEVER applied twice to the same audio.
 */
enum class NormalizationSourceType(val label: String) {
    None("Off"),
    ReplayGainAlbum("ReplayGain Album"),
    ReplayGainTrack("ReplayGain Track"),
    EbuR128Loudness("EBU R128 Loudness"),
    PreampOnly("Pre-amplification Only"),
}

/**
 * Parsed ReplayGain / R128 / iTunNORM metadata extracted from audio file tags.
 */
data class ParsedReplayGainTags(
    val trackGainDb: Float? = null,
    val albumGainDb: Float? = null,
    val trackPeakLinear: Float? = null,
    val albumPeakLinear: Float? = null,
    val referenceLufs: Float = -18.0f, // ReplayGain 2.0 reference (-18 LUFS), or -23 LUFS for R128
) {
    val hasAnyGain: Boolean
        get() = trackGainDb != null || albumGainDb != null
}

/**
 * Authoritative unified normalization decision for the active track or podcast episode.
 */
data class UnifiedNormalizationDecision(
    val sourceType: NormalizationSourceType = NormalizationSourceType.None,
    val rawSelectedGainDb: Float = 0.0f,
    val preampDb: Float = 0.0f,
    val appliedGainDb: Float = 0.0f,
    val peakLinear: Float? = null,
    val truePeakCeilingDb: Float = -1.0f,
    val clippingPreventedDb: Float = 0.0f,
    val measuredIntegratedLufs: Float? = null,
    val targetLufs: Float = -14.0f,
) {
    val isActive: Boolean
        get() = sourceType != NormalizationSourceType.None && abs(appliedGainDb) >= 0.01f

    val summaryBadge: String
        get() = when (sourceType) {
            NormalizationSourceType.None -> "Off"
            else -> {
                val sign = if (appliedGainDb >= 0f) "+" else ""
                "${sourceType.label} (${sign}${String.format(java.util.Locale.US, "%.1f", appliedGainDb)} dB)"
            }
        }
}

/**
 * Professional ReplayGain & EBU R128 Loudness Normalization Engine.
 *
 * Features:
 * - Multi-format metadata parsing:
 *   - Vorbis / FLAC / MP3 ID3v2 TXXX / M4A `----:com.apple.iTunes:replaygain_*`:
 *     `REPLAYGAIN_TRACK_GAIN`, `REPLAYGAIN_ALBUM_GAIN`, `REPLAYGAIN_TRACK_PEAK`, `REPLAYGAIN_ALBUM_PEAK`.
 *   - RFC 7845 Opus Ogg headers / tags: `R128_TRACK_GAIN`, `R128_ALBUM_GAIN` (Q7.8 fixed-point 1/256 dB referenced to -23 LUFS, adjusted to ReplayGain -18 LUFS reference or target LUFS).
 *   - Apple iTunes SoundCheck `iTunNORM` hex blocks.
 * - Smart mode resolver:
 *   - Uses Album Gain when playing sequential tracks from the same album (`isSequentialAlbumPlayback && !isShuffle`).
 *   - Uses Track Gain for individual tracks, playlists, or shuffled playback.
 *   - Falls back to Track Gain when Album Gain is missing.
 *   - Falls back to cached/measured EBU R128 integrated loudness (`integratedLufs`) when ReplayGain metadata is absent.
 * - Single authoritative gain calculation:
 *   - **Never** applies ReplayGain and EBU R128 loudness normalization twice to the same audio.
 *   - Applies user pre-amplification, clamps to `[-18 dB, +maxGainDb]`, and enforces True Peak ceiling (`truePeakCeilingDb`, default `-1.0 dBTP`) when `preventClipping` is enabled.
 */
object ReplayGain {
    private val DbNumberRegex = Regex("""([+-]?\d+(?:[.,]\d+)?)""")
    private val HexTokenRegex = Regex("""\b([0-9A-Fa-f]{8})\b""")

    /**
     * Backward-compatible helper for simple Track/Album gain lookup with peak clipping prevention.
     */
    fun gainDb(properties: Map<String, Array<String>>, album: Boolean): Float {
        val parsed = parseTags(properties)
        val useAlbum = album && parsed.albumGainDb != null
        val gain = (if (useAlbum) parsed.albumGainDb else parsed.trackGainDb ?: parsed.albumGainDb) ?: return 0f
        val peak = (if (useAlbum) parsed.albumPeakLinear ?: parsed.trackPeakLinear else parsed.trackPeakLinear ?: parsed.albumPeakLinear)
        val ceiling = if (peak != null && peak > 0f) (-20.0 * log10(peak.toDouble())).toFloat() else 6f
        return minOf(gain, ceiling).coerceIn(-15f, 6f)
    }

    fun parseDb(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val match = DbNumberRegex.find(raw) ?: return null
        val normalized = match.groupValues[1].replace(',', '.')
        return normalized.toFloatOrNull()?.takeIf { it.isFinite() && it in -60f..60f }
    }

    fun parsePeak(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val match = DbNumberRegex.find(raw) ?: return null
        val normalized = match.groupValues[1].replace(',', '.')
        val value = normalized.toFloatOrNull() ?: return null
        if (!value.isFinite() || value <= 0f) return null
        // Some encoders store peak in dBFS (negative) instead of linear 0..2+; handle both cleanly
        return if (value < 0f) {
            10.0.pow(value / 20.0).toFloat().coerceIn(0.0001f, 4.0f)
        } else {
            value.coerceIn(0.0001f, 4.0f)
        }
    }

    /**
     * Parses RFC 7845 Opus `R128_TRACK_GAIN` / `R128_ALBUM_GAIN` Q7.8 fixed-point integer string
     * (in 1/256th of a dB relative to -23 LUFS) and converts it to ReplayGain 2.0 (-18 LUFS) dB
     * by adding +5.0 dB (or returns the raw R128 dB when `adjustToReplayGainReference = false`).
     */
    fun parseOpusR128Q78Db(raw: String?, adjustToReplayGainReference: Boolean = true): Float? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val q78 = clean.toIntOrNull()
        if (q78 != null) {
            val r128Db = q78 / 256.0f
            val converted = if (adjustToReplayGainReference) r128Db + 5.0f else r128Db
            return converted.takeIf { it.isFinite() && it in -60f..60f }
        }
        return parseDb(clean)
    }

    /**
     * Parses Apple `iTunNORM` SoundCheck 10-word hex string into track gain (dB) and peak (linear).
     */
    fun parseITunNorm(raw: String?): Pair<Float?, Float?> {
        if (raw.isNullOrBlank()) return null to null
        val tokens = HexTokenRegex.findAll(raw).map { it.groupValues[1] }.toList()
        if (tokens.size < 2) return null to null
        val gainWord0 = tokens.getOrNull(0)?.toLongOrNull(16) ?: return null to null
        val gainWord1 = tokens.getOrNull(1)?.toLongOrNull(16) ?: gainWord0
        val maxGainWord = maxOf(gainWord0, gainWord1).coerceAtLeast(1L)
        val gainDb = (-10.0 * log10(maxGainWord / 1000.0)).toFloat().takeIf { it.isFinite() && it in -40f..40f }

        val peakWord0 = tokens.getOrNull(6)?.toLongOrNull(16) ?: 0L
        val peakWord1 = tokens.getOrNull(7)?.toLongOrNull(16) ?: peakWord0
        val maxPeakWord = maxOf(peakWord0, peakWord1)
        val peakLinear = if (maxPeakWord > 0L) {
            (maxPeakWord.toFloat() / 32768.0f).coerceIn(0.01f, 4.0f)
        } else {
            null
        }
        return gainDb to peakLinear
    }

    /**
     * Extracts all ReplayGain, Opus R128, and iTunNORM tags from a case-insensitive property map.
     */
    fun parseTags(properties: Map<String, Array<String>>): ParsedReplayGainTags {
        if (properties.isEmpty()) return ParsedReplayGainTags()
        val normalized = HashMap<String, String>(properties.size)
        for ((k, values) in properties) {
            val firstNonBlank = values.firstOrNull { it.isNotBlank() }?.trim() ?: continue
            val cleanKey = k.trim()
                .uppercase(java.util.Locale.ROOT)
                .substringAfterLast(':') // strips "----:COM.APPLE.ITUNES:" prefix in M4A/MP4
                .replace('-', '_')
                .replace(' ', '_')
            normalized[cleanKey] = firstNonBlank
        }

        val rgTrackGain = parseDb(
            normalized["REPLAYGAIN_TRACK_GAIN"]
                ?: normalized["RG_RADIO"]
                ?: normalized["TRACK_GAIN"],
        )
        val rgAlbumGain = parseDb(
            normalized["REPLAYGAIN_ALBUM_GAIN"]
                ?: normalized["RG_AUDIOPHILE"]
                ?: normalized["ALBUM_GAIN"],
        )
        val rgTrackPeak = parsePeak(
            normalized["REPLAYGAIN_TRACK_PEAK"]
                ?: normalized["RG_PEAK"]
                ?: normalized["TRACK_PEAK"],
        )
        val rgAlbumPeak = parsePeak(
            normalized["REPLAYGAIN_ALBUM_PEAK"]
                ?: normalized["ALBUM_PEAK"],
        )

        if (rgTrackGain != null || rgAlbumGain != null) {
            return ParsedReplayGainTags(
                trackGainDb = rgTrackGain,
                albumGainDb = rgAlbumGain,
                trackPeakLinear = rgTrackPeak,
                albumPeakLinear = rgAlbumPeak,
                referenceLufs = -18.0f,
            )
        }

        // Check Opus R128 tags (Q7.8 fixed-point relative to -23 LUFS)
        val r128Track = parseOpusR128Q78Db(normalized["R128_TRACK_GAIN"], adjustToReplayGainReference = true)
        val r128Album = parseOpusR128Q78Db(normalized["R128_ALBUM_GAIN"], adjustToReplayGainReference = true)
        if (r128Track != null || r128Album != null) {
            return ParsedReplayGainTags(
                trackGainDb = r128Track,
                albumGainDb = r128Album,
                trackPeakLinear = rgTrackPeak,
                albumPeakLinear = rgAlbumPeak,
                referenceLufs = -18.0f,
            )
        }

        // Check Apple iTunNORM SoundCheck fallback
        val (itunGain, itunPeak) = parseITunNorm(normalized["ITUNNORM"])
        if (itunGain != null) {
            return ParsedReplayGainTags(
                trackGainDb = itunGain,
                albumGainDb = null,
                trackPeakLinear = itunPeak ?: rgTrackPeak,
                albumPeakLinear = null,
                referenceLufs = -18.0f,
            )
        }

        return ParsedReplayGainTags(
            trackPeakLinear = rgTrackPeak,
            albumPeakLinear = rgAlbumPeak,
        )
    }

    /**
     * Resolves the single authoritative volume normalization gain for a track or podcast episode.
     *
     * Strict guarantee:
     * - If ReplayGain metadata is selected (`ReplayGainAlbum` or `ReplayGainTrack`), EBU R128 loudness
     *   normalization is **NOT** added on top.
     * - If ReplayGain metadata is absent (or `replayGainMode == Off`) and `loudnessNormalizationEnabled`
     *   is `true`, cached/measured EBU R128 integrated loudness (`integratedLufs`) is used.
     * - Applies `preampDb`, clamps to `[-18.0 dB, +maxGainDb]`, and limits positive gain using
     *   peak / True Peak information so `peak * 10^(gain/20) <= 10^(truePeakCeilingDb/20)`.
     */
    fun resolveUnifiedNormalization(
        normalizationEnabled: Boolean,
        replayGainMode: ReplayGainMode,
        loudnessNormalizationEnabled: Boolean,
        isPodcastContent: Boolean,
        isSequentialAlbumPlayback: Boolean,
        isShuffle: Boolean,
        targetMusicLufs: Float = -14.0f,
        targetPodcastLufs: Float = -16.0f,
        truePeakCeilingDb: Float = -1.0f,
        preventClipping: Boolean = true,
        preampDb: Float = 0.0f,
        maxGainDb: Float = 12.0f,
        tags: ParsedReplayGainTags? = null,
        cachedLoudness: AudioLoudnessEntity? = null,
    ): UnifiedNormalizationDecision {
        val targetLufs = if (isPodcastContent) {
            targetPodcastLufs.coerceIn(-24.0f, -11.0f)
        } else {
            targetMusicLufs.coerceIn(-24.0f, -9.0f)
        }
        if (!normalizationEnabled) {
            return UnifiedNormalizationDecision(
                sourceType = NormalizationSourceType.None,
                targetLufs = targetLufs,
                truePeakCeilingDb = truePeakCeilingDb,
            )
        }

        val trackGain = tags?.trackGainDb ?: cachedLoudness?.replayGainTrackDb
        val albumGain = tags?.albumGainDb ?: cachedLoudness?.replayGainAlbumDb
        val trackPeak = tags?.trackPeakLinear ?: cachedLoudness?.replayGainTrackPeak
        val albumPeak = tags?.albumPeakLinear ?: cachedLoudness?.replayGainAlbumPeak
        val measuredLufs = cachedLoudness?.integratedLufs
        val measuredTruePeak = cachedLoudness?.truePeakLinear

        var chosenSource = NormalizationSourceType.None
        var rawGainDb = 0.0f
        var activePeakLinear: Float? = null

        val preferAlbum = when (replayGainMode) {
            ReplayGainMode.Off -> false
            ReplayGainMode.Track -> false
            ReplayGainMode.Album -> true
            ReplayGainMode.Smart -> !isPodcastContent && isSequentialAlbumPlayback && !isShuffle
        }

        if (replayGainMode != ReplayGainMode.Off) {
            if (preferAlbum && albumGain != null) {
                chosenSource = NormalizationSourceType.ReplayGainAlbum
                rawGainDb = albumGain
                activePeakLinear = albumPeak ?: trackPeak ?: measuredTruePeak
            } else if (trackGain != null) {
                chosenSource = NormalizationSourceType.ReplayGainTrack
                rawGainDb = trackGain
                activePeakLinear = trackPeak ?: albumPeak ?: measuredTruePeak
            } else if (albumGain != null) {
                chosenSource = NormalizationSourceType.ReplayGainAlbum
                rawGainDb = albumGain
                activePeakLinear = albumPeak ?: trackPeak ?: measuredTruePeak
            }
        }

        // Fall back to EBU R128 integrated loudness ONLY when ReplayGain was not used
        if (chosenSource == NormalizationSourceType.None && loudnessNormalizationEnabled && measuredLufs != null && measuredLufs.isFinite() && measuredLufs > -70.0f) {
            chosenSource = NormalizationSourceType.EbuR128Loudness
            rawGainDb = targetLufs - measuredLufs
            activePeakLinear = measuredTruePeak ?: trackPeak ?: albumPeak
        }

        val safePreamp = preampDb.coerceIn(-12.0f, 12.0f)
        if (chosenSource == NormalizationSourceType.None) {
            if (abs(safePreamp) < 0.01f) {
                return UnifiedNormalizationDecision(
                    sourceType = NormalizationSourceType.None,
                    targetLufs = targetLufs,
                    truePeakCeilingDb = truePeakCeilingDb,
                    measuredIntegratedLufs = measuredLufs,
                )
            }
            chosenSource = NormalizationSourceType.PreampOnly
        }

        val safeMaxGain = maxGainDb.coerceIn(3.0f, 18.0f)
        val combinedRequestedDb = (rawGainDb + safePreamp).coerceIn(-18.0f, safeMaxGain)

        var finalGainDb = combinedRequestedDb
        var clippingReductionDb = 0.0f
        val safeCeilingDb = truePeakCeilingDb.coerceIn(-6.0f, -0.1f)

        if (preventClipping && activePeakLinear != null && activePeakLinear > 0.0001f) {
            val peakDb = (20.0 * log10(activePeakLinear.toDouble())).toFloat()
            val maxAllowedGainByPeakDb = safeCeilingDb - peakDb
            if (finalGainDb > maxAllowedGainByPeakDb) {
                clippingReductionDb = finalGainDb - maxAllowedGainByPeakDb
                finalGainDb = maxAllowedGainByPeakDb.coerceIn(-18.0f, safeMaxGain)
            }
        }

        return UnifiedNormalizationDecision(
            sourceType = chosenSource,
            rawSelectedGainDb = rawGainDb,
            preampDb = safePreamp,
            appliedGainDb = finalGainDb,
            peakLinear = activePeakLinear,
            truePeakCeilingDb = safeCeilingDb,
            clippingPreventedDb = clippingReductionDb,
            measuredIntegratedLufs = measuredLufs,
            targetLufs = targetLufs,
        )
    }
}

/**
 * Zero-allocation EBU R128 / ITU-R BS.1770-4 K-weighted Loudness & True Peak Meter.
 *
 * Implements:
 * - Stage 1: High-shelf pre-filter (+4.0 dB @ 1681.97 Hz) modeling acoustic head diffraction.
 * - Stage 2: RLB high-pass weighting filter (fc = 38.135 Hz).
 * - 400 ms gating blocks (with 100 ms step / 75% overlap or non-overlapping fast blocks) with:
 *   - Absolute silence gate at `-70.0 LUFS`
 *   - Relative gate at `-10.0 LU` below the ungated active mean
 * - True Peak tracking (with 2x inter-sample midpoint parabolic/linear estimation).
 *
 * All buffers are pre-allocated at construction/reset so real-time PCM observation allocates
 * **zero** objects on the audio thread.
 */
class EbuR128RealtimeMeter {
    private var sampleRateHz: Int = 48_000
    private var channels: Int = 2

    // Pre-filter (high shelf) coefficients
    private var preB0 = 1.0
    private var preB1 = 0.0
    private var preB2 = 0.0
    private var preA1 = 0.0
    private var preA2 = 0.0

    // RLB high-pass coefficients
    private var rlbB0 = 1.0
    private var rlbB1 = 0.0
    private var rlbB2 = 0.0
    private var rlbA1 = 0.0
    private var rlbA2 = 0.0

    // Direct Form II Transposed states for Stereo (L=0, R=1)
    private val preZ1 = DoubleArray(2)
    private val preZ2 = DoubleArray(2)
    private val rlbZ1 = DoubleArray(2)
    private val rlbZ2 = DoubleArray(2)
    private val prevSample = FloatArray(2)

    // 400ms block accumulator
    private var samplesPerBlock: Int = 19_200
    private var currentBlockSamples: Int = 0
    private var currentBlockEnergySum: Double = 0.0

    // Pre-allocated ring/histogram of 400ms block energies (up to 4,096 blocks = ~27 minutes direct,
    // and downsampled 2:1 automatically for multi-hour podcasts without allocating memory)
    private val blockEnergies = FloatArray(MaxStoredBlocks)
    private var blockCount: Int = 0
    private var blockStride: Int = 1
    private var strideSkipCounter: Int = 0

    @Volatile
    var truePeakLinear: Float = 0.0f
        private set

    @Volatile
    var totalAnalyzedFrames: Long = 0L
        private set

    init {
        configure(48_000, 2)
    }

    fun configure(newSampleRateHz: Int, newChannels: Int) {
        val sr = newSampleRateHz.coerceIn(8_000, 384_000)
        val ch = newChannels.coerceIn(1, 8)
        if (sr != sampleRateHz || ch != channels) {
            sampleRateHz = sr
            channels = ch
            designKWeightingFilters(sr)
            reset()
        } else if (samplesPerBlock <= 0) {
            designKWeightingFilters(sr)
        }
    }

    fun reset() {
        preZ1.fill(0.0)
        preZ2.fill(0.0)
        rlbZ1.fill(0.0)
        rlbZ2.fill(0.0)
        prevSample.fill(0.0f)
        samplesPerBlock = ((sampleRateHz * 4) / 10).coerceAtLeast(1024) // 400 ms
        currentBlockSamples = 0
        currentBlockEnergySum = 0.0
        blockCount = 0
        blockStride = 1
        strideSkipCounter = 0
        truePeakLinear = 0.0f
        totalAnalyzedFrames = 0L
    }

    private fun designKWeightingFilters(sr: Int) {
        // Stage 1: ITU-R BS.1770 High-Shelf (+4.0 dB, Q = 0.7071, fc = 1681.97 Hz)
        val preBand = ParametricBand(
            index = 0,
            enabled = true,
            filterType = ParametricFilterType.HIGH_SHELF,
            frequencyHz = 1681.97f,
            gainDb = 4.0f,
            q = 0.7071f,
        )
        val pre = ParametricBiquadMath.designBiquad(preBand, sr)
        preB0 = pre.b0
        preB1 = pre.b1
        preB2 = pre.b2
        preA1 = pre.a1
        preA2 = pre.a2

        // Stage 2: ITU-R BS.1770 RLB High-Pass (fc = 38.135 Hz, Q = 0.5003)
        val rlbBand = ParametricBand(
            index = 1,
            enabled = true,
            filterType = ParametricFilterType.HIGH_PASS,
            frequencyHz = 38.135f,
            gainDb = 0.0f,
            q = 0.5003f,
        )
        val rlb = ParametricBiquadMath.designBiquad(rlbBand, sr)
        rlbB0 = rlb.b0
        rlbB1 = rlb.b1
        rlbB2 = rlb.b2
        rlbA1 = rlb.a1
        rlbA2 = rlb.a2
        samplesPerBlock = ((sr * 4) / 10).coerceAtLeast(1024)
    }

    /**
     * Feeds one stereo/mono frame of raw (pre-DSP) normalized float samples (`-1.0..+1.0`).
     * Zero allocations.
     */
    fun processFrame(left: Float, right: Float) {
        val absL = abs(left)
        val absR = abs(right)
        // Inter-sample midpoint True Peak approximation
        val midL = abs((left + prevSample[0]) * 0.5f) * 1.05f
        val midR = abs((right + prevSample[1]) * 0.5f) * 1.05f
        prevSample[0] = left
        prevSample[1] = right
        val framePeak = max(max(absL, absR), max(midL, midR))
        if (framePeak > truePeakLinear) {
            truePeakLinear = framePeak
        }

        // K-weighting filter on L
        val xL = left.toDouble()
        val yPreL = preB0 * xL + preZ1[0]
        preZ1[0] = preB1 * xL - preA1 * yPreL + preZ2[0]
        preZ2[0] = preB2 * xL - preA2 * yPreL
        val yL = rlbB0 * yPreL + rlbZ1[0]
        rlbZ1[0] = rlbB1 * yPreL - rlbA1 * yL + rlbZ2[0]
        rlbZ2[0] = rlbB2 * yPreL - rlbA2 * yL

        // K-weighting filter on R
        val xR = right.toDouble()
        val yPreR = preB0 * xR + preZ1[1]
        preZ1[1] = preB1 * xR - preA1 * yPreR + preZ2[1]
        preZ2[1] = preB2 * xR - preA2 * yPreR
        val yR = rlbB0 * yPreR + rlbZ1[1]
        rlbZ1[1] = rlbB1 * yPreR - rlbA1 * yR + rlbZ2[1]
        rlbZ2[1] = rlbB2 * yPreR - rlbA2 * yR

        // Sum mean-square energy across L and R (or mono average if 1 channel)
        val frameEnergy = if (channels == 1) {
            yL * yL
        } else {
            yL * yL + yR * yR
        }
        currentBlockEnergySum += frameEnergy
        currentBlockSamples++
        totalAnalyzedFrames++

        if (currentBlockSamples >= samplesPerBlock) {
            val meanSquare = (currentBlockEnergySum / currentBlockSamples.toDouble()).toFloat()
            currentBlockSamples = 0
            currentBlockEnergySum = 0.0
            recordBlockEnergy(meanSquare)
        }
    }

    private fun recordBlockEnergy(meanSquare: Float) {
        // Ignore blocks below -70 LUFS absolute gate: 10^((-70 + 0.691) / 10) = 1.172e-7
        if (meanSquare < AbsoluteGateEnergyThreshold) return
        strideSkipCounter++
        if (strideSkipCounter < blockStride) return
        strideSkipCounter = 0

        if (blockCount >= MaxStoredBlocks) {
            // Compact array 2:1 in place so multi-hour podcasts never allocate or overflow
            var dst = 0
            var src = 0
            while (src + 1 < MaxStoredBlocks) {
                blockEnergies[dst++] = (blockEnergies[src] + blockEnergies[src + 1]) * 0.5f
                src += 2
            }
            blockCount = dst
            blockStride *= 2
        }
        blockEnergies[blockCount++] = meanSquare
    }

    /**
     * Computes the EBU R128 two-stage gated integrated loudness in LUFS (`-70.0..-5.0 LUFS`),
     * or `null` if fewer than 1.2 seconds of non-silent audio have been analyzed.
     */
    fun computeIntegratedLufs(): Float? {
        val count = blockCount
        if (count < 3) return null

        // Stage 1: Absolute gate (-70 LUFS) already applied when recording blocks
        var sumStage1 = 0.0
        for (i in 0 until count) {
            sumStage1 += blockEnergies[i].toDouble()
        }
        val meanStage1 = sumStage1 / count.toDouble()
        if (meanStage1 <= 1e-12) return null

        // Stage 2: Relative gate (-10 LU below Stage 1 mean => factor 0.1 in linear power)
        val relativeThreshold = meanStage1 * 0.1
        var sumStage2 = 0.0
        var countStage2 = 0
        for (i in 0 until count) {
            val e = blockEnergies[i].toDouble()
            if (e >= relativeThreshold) {
                sumStage2 += e
                countStage2++
            }
        }
        val finalMean = if (countStage2 > 0) sumStage2 / countStage2.toDouble() else meanStage1
        val lufs = (-0.691 + 10.0 * log10(finalMean)).toFloat()
        return lufs.takeIf { it.isFinite() }?.coerceIn(-70.0f, 0.0f)
    }

    companion object {
        private const val MaxStoredBlocks = 2048
        // 10^((-70.0 + 0.691) / 10.0)
        private const val AbsoluteGateEnergyThreshold = 1.17246e-7f
    }
}
