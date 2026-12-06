/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.audio

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Supported parametric filter topologies based on Robert Bristow-Johnson's Audio EQ Cookbook.
 */
@Serializable
enum class ParametricFilterType(val shortCode: String, val displayName: String) {
    PEAKING("PK", "Peaking / Bell"),
    LOW_SHELF("LS", "Low Shelf"),
    HIGH_SHELF("HS", "High Shelf"),
    LOW_PASS("LP", "Low-Pass"),
    HIGH_PASS("HP", "High-Pass"),
    NOTCH("NO", "Notch"),
    ;

    companion object {
        fun fromShortCode(code: String): ParametricFilterType {
            val upper = code.trim().uppercase()
            return when {
                upper == "PK" || upper == "PEAK" || upper == "BELL" -> PEAKING
                upper == "LS" || upper == "LSC" || upper == "LSD" || upper == "LOW_SHELF" -> LOW_SHELF
                upper == "HS" || upper == "HSC" || upper == "HSD" || upper == "HIGH_SHELF" -> HIGH_SHELF
                upper == "LP" || upper == "LPQ" || upper == "LOW_PASS" -> LOW_PASS
                upper == "HP" || upper == "HPQ" || upper == "HIGH_PASS" -> HIGH_PASS
                upper == "NO" || upper == "NOTCH" -> NOTCH
                else -> PEAKING
            }
        }
    }
}

/**
 * Immutable specification for one configurable parametric filter band (up to 10 bands).
 */
@Serializable
data class ParametricBand(
    val index: Int,
    val enabled: Boolean = true,
    val filterType: ParametricFilterType = ParametricFilterType.PEAKING,
    val frequencyHz: Float,
    val gainDb: Float = 0f,
    val q: Float = 0.707f,
) {
    fun isEffectivelyActive(): Boolean {
        if (!enabled) return false
        return when (filterType) {
            ParametricFilterType.PEAKING,
            ParametricFilterType.LOW_SHELF,
            ParametricFilterType.HIGH_SHELF,
            -> abs(gainDb) >= 0.01f
            ParametricFilterType.LOW_PASS,
            ParametricFilterType.HIGH_PASS,
            ParametricFilterType.NOTCH,
            -> true
        }
    }
}

/**
 * Normalized 64-bit biquad transfer function coefficients:
 * H(z) = (b0 + b1*z^-1 + b2*z^-2) / (1 + a1*z^-1 + a2*z^-2)
 */
data class BiquadCoefficients(
    val b0: Double = 1.0,
    val b1: Double = 0.0,
    val b2: Double = 0.0,
    val a1: Double = 0.0,
    val a2: Double = 0.0,
    val isIdentity: Boolean = true,
) {
    /**
     * Jury stability criterion check for a 2nd-order digital IIR filter:
     * Poles lie strictly inside the unit circle iff |a2| < 1 and |a1| < 1 + a2.
     */
    val isStable: Boolean
        get() = b0.isFinite() && b1.isFinite() && b2.isFinite() && a1.isFinite() && a2.isFinite() &&
            abs(a2) < 0.999999 && abs(a1) < (1.0 + a2 - 1e-7)

    /**
     * Evaluates the exact complex magnitude response |H(e^{j\omega})| (linear ratio) at [freqHz]
     * for [sampleRateHz].
     */
    fun evaluateMagnitudeLinear(freqHz: Double, sampleRateHz: Int): Double {
        if (isIdentity || sampleRateHz <= 0) return 1.0
        val nyquist = sampleRateHz * 0.5
        val clampedFreq = freqHz.coerceIn(1.0, nyquist * 0.999)
        val omega = 2.0 * PI * clampedFreq / sampleRateHz.toDouble()
        val cosW = cos(omega)
        val sinW = sin(omega)
        val cos2W = cos(2.0 * omega)
        val sin2W = sin(2.0 * omega)

        val numReal = b0 + b1 * cosW + b2 * cos2W
        val numImag = -b1 * sinW - b2 * sin2W
        val denReal = 1.0 + a1 * cosW + a2 * cos2W
        val denImag = -a1 * sinW - a2 * sin2W

        val numMagSq = numReal * numReal + numImag * numImag
        val denMagSq = (denReal * denReal + denImag * denImag).coerceAtLeast(1e-18)
        return sqrt((numMagSq / denMagSq).coerceAtLeast(1e-18))
    }

    fun evaluateMagnitudeDb(freqHz: Double, sampleRateHz: Int): Float {
        if (isIdentity) return 0f
        val mag = evaluateMagnitudeLinear(freqHz, sampleRateHz)
        return (20.0 * log10(mag)).toFloat()
    }
}

object ParametricBiquadMath {
    const val MaxParametricBands = 10
    const val MinFrequencyHz = 20f
    const val MaxFrequencyHz = 20_000f
    const val MinUiGainDb = -15f
    const val MaxUiGainDb = 15f
    const val MinSafeDspGainDb = -24f
    const val MaxSafeDspGainDb = 24f
    const val MinQ = 0.1f
    const val MaxQ = 10.0f
    const val DefaultQ = 0.707f

    val DefaultTenBandFrequencies = floatArrayOf(
        31f, 62f, 125f, 250f, 500f, 1_000f, 2_000f, 4_000f, 8_000f, 16_000f,
    )

    fun defaultTenBands(bandLevelsMb: List<Int> = emptyList()): List<ParametricBand> =
        DefaultTenBandFrequencies.mapIndexed { idx, freq ->
            val gainDb = (bandLevelsMb.getOrElse(idx) { 0 } / 100f).coerceIn(MinSafeDspGainDb, MaxSafeDspGainDb)
            val defaultType = when (idx) {
                0 -> ParametricFilterType.LOW_SHELF
                DefaultTenBandFrequencies.lastIndex -> ParametricFilterType.HIGH_SHELF
                else -> ParametricFilterType.PEAKING
            }
            ParametricBand(
                index = idx,
                enabled = true,
                filterType = defaultType,
                frequencyHz = freq,
                gainDb = gainDb,
                q = DefaultQ,
            )
        }

    /**
     * Computes stable, sample-rate-aware 64-bit biquad coefficients for [band] at [sampleRateHz].
     * Always clamps center frequency to `[20 Hz, 0.45 * sampleRateHz]` so Nyquist instability
     * cannot occur even at 32 kHz / 44.1 kHz / 48 kHz / 96 kHz / 192 kHz.
     */
    fun designBiquad(band: ParametricBand, sampleRateHz: Int): BiquadCoefficients {
        val sr = sampleRateHz.coerceIn(8_000, 384_000)
        if (!band.isEffectivelyActive()) {
            return BiquadCoefficients()
        }
        val maxAllowedFreq = (sr * 0.45).toFloat().coerceAtLeast(MinFrequencyHz)
        val fc = band.frequencyHz.coerceIn(MinFrequencyHz, minOf(MaxFrequencyHz, maxAllowedFreq)).toDouble()
        val gainDb = band.gainDb.coerceIn(MinSafeDspGainDb, MaxSafeDspGainDb).toDouble()
        val q = band.q.coerceIn(MinQ, MaxQ).toDouble()

        val w0 = 2.0 * PI * fc / sr.toDouble()
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q)
        val a = 10.0.pow(gainDb / 40.0)

        var b0: Double
        var b1: Double
        var b2: Double
        var a0: Double
        var a1: Double
        var a2: Double

        when (band.filterType) {
            ParametricFilterType.PEAKING -> {
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / a
            }
            ParametricFilterType.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            ParametricFilterType.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            ParametricFilterType.LOW_PASS -> {
                b0 = (1.0 - cosW0) * 0.5
                b1 = 1.0 - cosW0
                b2 = (1.0 - cosW0) * 0.5
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
            ParametricFilterType.HIGH_PASS -> {
                b0 = (1.0 + cosW0) * 0.5
                b1 = -(1.0 + cosW0)
                b2 = (1.0 + cosW0) * 0.5
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
            ParametricFilterType.NOTCH -> {
                b0 = 1.0
                b1 = -2.0 * cosW0
                b2 = 1.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha
            }
        }

        if (abs(a0) < 1e-12) return BiquadCoefficients()
        val invA0 = 1.0 / a0
        val candidate = BiquadCoefficients(
            b0 = b0 * invA0,
            b1 = b1 * invA0,
            b2 = b2 * invA0,
            a1 = a1 * invA0,
            a2 = a2 * invA0,
            isIdentity = false,
        )
        return if (candidate.isStable) candidate else BiquadCoefficients()
    }

    /**
     * Evaluates the composite magnitude response (in dB) of a cascade of parametric bands
     * across [pointCount] log-spaced frequencies between 20 Hz and 20 kHz.
     */
    fun computeFrequencyResponseCurveDb(
        bands: List<ParametricBand>,
        preampDb: Float = 0f,
        sampleRateHz: Int = 48_000,
        pointCount: Int = 96,
    ): List<Pair<Float, Float>> {
        val sr = sampleRateHz.takeIf { it > 0 } ?: 48_000
        val activeCoeffs = bands.take(MaxParametricBands).mapNotNull { band ->
            designBiquad(band, sr).takeIf { !it.isIdentity }
        }
        val logMin = ln(MinFrequencyHz.toDouble())
        val logMax = ln(MaxFrequencyHz.toDouble())
        val count = pointCount.coerceIn(16, 256)
        return (0 until count).map { idx ->
            val t = idx.toDouble() / (count - 1).toDouble()
            val freq = kotlin.math.exp(logMin + (logMax - logMin) * t)
            var totalDb = preampDb.toDouble()
            for (c in activeCoeffs) {
                totalDb += c.evaluateMagnitudeDb(freq, sr).toDouble()
            }
            freq.toFloat() to totalDb.toFloat()
        }
    }

    /**
     * Computes the true peak composite positive gain across the audible spectrum (`20 Hz..20 kHz`)
     * for automatic headroom management.
     */
    fun computeCascadeAutoHeadroomDb(
        eqEnabled: Boolean,
        autoClippingProtection: Boolean,
        bands: List<ParametricBand>,
        sampleRateHz: Int = 48_000,
    ): Float {
        if (!eqEnabled || !autoClippingProtection || bands.isEmpty()) return 0f
        if (bands.none { it.isEffectivelyActive() }) return 0f
        val curve = computeFrequencyResponseCurveDb(
            bands = bands,
            preampDb = 0f,
            sampleRateHz = sampleRateHz,
            pointCount = 64,
        )
        val peakPositiveDb = curve.maxOfOrNull { it.second }?.coerceAtLeast(0f) ?: 0f
        if (peakPositiveDb <= 0.05f) return 0f
        return -(peakPositiveDb.coerceAtMost(15.0f))
    }
}
