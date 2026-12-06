/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.audio

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * Measurement-based headphone profile from the open-source AutoEq project
 * (https://github.com/jaakkopasanen/AutoEq, MIT License).
 */
@Serializable
data class AutoEqHeadphoneProfile(
    val id: String,
    val manufacturer: String,
    val model: String,
    val formFactor: String, // Over-Ear, In-Ear, Earbuds
    val measurementSource: String, // oratory1990, crinacle, Rtings, Reference Audio Analyzer
    val targetCurve: String, // Harman Over-Ear 2018, Harman In-Ear 2019, Diffuse Field
    val preampDb: Float,
    val filters: List<ParametricBand>,
    val datasetVersion: String = AutoEqRepository.DatasetVersion,
) {
    val fullName: String
        get() = "$manufacturer $model"

    val attributionLine: String
        get() = "Measured by $measurementSource · Target: $targetCurve · $datasetVersion"
}

/**
 * Connected audio output device snapshot for per-device AutoEQ/preset memory.
 */
@Serializable
data class ConnectedAudioOutputDevice(
    val deviceKey: String,
    val displayName: String,
    val typeLabel: String,
    val isHeadphoneOrExternal: Boolean,
)

/**
 * Curated offline AutoEq headphone database + standard AutoEq `ParametricEQ.txt` / JSON parser
 * & exporter (Phase 5).
 *
 * Official open-source reference:
 * https://github.com/jaakkopasanen/AutoEq (Copyright (c) Jaakko Pasanen, MIT License).
 */
object AutoEqRepository {
    const val DatasetVersion = "AutoEq-2026.1"
    const val AttributionText =
        "Headphone equalization profiles powered by the open-source AutoEq project " +
            "(github.com/jaakkopasanen/AutoEq, MIT License) using acoustic measurements by " +
            "oratory1990, Crinacle, Rtings, and Reference Audio Analyzer."

    private val ParametricFilterLineRegex = Regex(
        """^Filter\s+(\d+)\s*:\s*(ON|OFF)\s+([A-Za-z_]+)\s+Fc\s+([0-9.]+)\s*Hz(?:\s+Gain\s+([+-]?[0-9.]+)\s*dB)?(?:\s+Q\s+([0-9.]+))?""",
        RegexOption.IGNORE_CASE,
    )
    private val PreampLineRegex = Regex(
        """^Preamp\s*:\s*([+-]?[0-9.]+)\s*dB""",
        RegexOption.IGNORE_CASE,
    )

    val profiles: List<AutoEqHeadphoneProfile> by lazy { buildBundledProfiles() }

    fun search(query: String, manufacturerFilter: String? = null): List<AutoEqHeadphoneProfile> {
        val q = query.trim().lowercase()
        val mfg = manufacturerFilter?.trim()?.takeIf { it.isNotEmpty() && !it.equals("All", ignoreCase = true) }
        return profiles.filter { profile ->
            val matchesMfg = mfg == null || profile.manufacturer.equals(mfg, ignoreCase = true)
            val matchesQuery = q.isEmpty() ||
                profile.fullName.lowercase().contains(q) ||
                profile.model.lowercase().contains(q) ||
                profile.manufacturer.lowercase().contains(q) ||
                profile.formFactor.lowercase().contains(q) ||
                profile.measurementSource.lowercase().contains(q)
            matchesMfg && matchesQuery
        }
    }

    fun manufacturers(): List<String> =
        listOf("All") + profiles.map { it.manufacturer }.distinct().sorted()

    fun findById(id: String?): AutoEqHeadphoneProfile? {
        if (id.isNullOrBlank()) return null
        return profiles.firstOrNull { it.id == id }
    }

    /**
     * Auto-matches a connected Bluetooth / USB / Wired audio device product name against
     * the bundled AutoEq catalog when high-confidence model tokens match.
     */
    fun matchProfileForDeviceName(deviceName: String): AutoEqHeadphoneProfile? {
        val clean = deviceName.trim().lowercase()
        if (clean.length < 4) return null
        return profiles.firstOrNull { profile ->
            val modelLower = profile.model.lowercase()
            val fullLower = profile.fullName.lowercase()
            clean.contains(modelLower) || clean == fullLower
        }
    }

    /**
     * Parses a standard AutoEq `ParametricEQ.txt` configuration file (or Equalizer APO format)
     * into a validated [AutoEqHeadphoneProfile].
     */
    fun parseAutoEqParametricText(
        rawText: String,
        fallbackName: String = "Imported AutoEQ Profile",
    ): AutoEqHeadphoneProfile? {
        if (rawText.isBlank()) return null
        var preampDb = 0f
        val bands = ArrayList<ParametricBand>(ParametricBiquadMath.MaxParametricBands)
        var customTitle: String? = null
        var source = "Imported AutoEQ"
        var target = "Harman Target"

        for (rawLine in rawText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#") || line.startsWith("//")) {
                val comment = line.trimStart('#', '/', ' ').trim()
                if (customTitle == null && comment.isNotEmpty() && !comment.startsWith("Preamp", ignoreCase = true)) {
                    customTitle = comment
                }
                continue
            }
            val preampMatch = PreampLineRegex.find(line)
            if (preampMatch != null) {
                preampDb = preampMatch.groupValues[1].toFloatOrNull()?.coerceIn(-24f, 6f) ?: 0f
                continue
            }
            val filterMatch = ParametricFilterLineRegex.find(line)
            if (filterMatch != null && bands.size < ParametricBiquadMath.MaxParametricBands) {
                val enabled = filterMatch.groupValues[2].equals("ON", ignoreCase = true)
                val typeCode = filterMatch.groupValues[3]
                val freq = filterMatch.groupValues[4].toFloatOrNull() ?: continue
                val gain = filterMatch.groupValues[5].toFloatOrNull() ?: 0f
                val q = filterMatch.groupValues[6].toFloatOrNull() ?: ParametricBiquadMath.DefaultQ
                bands += ParametricBand(
                    index = bands.size,
                    enabled = enabled,
                    filterType = ParametricFilterType.fromShortCode(typeCode),
                    frequencyHz = freq.coerceIn(ParametricBiquadMath.MinFrequencyHz, ParametricBiquadMath.MaxFrequencyHz),
                    gainDb = gain.coerceIn(ParametricBiquadMath.MinSafeDspGainDb, ParametricBiquadMath.MaxSafeDspGainDb),
                    q = q.coerceIn(ParametricBiquadMath.MinQ, ParametricBiquadMath.MaxQ),
                )
            }
        }
        if (bands.isEmpty()) return null
        while (bands.size < ParametricBiquadMath.MaxParametricBands) {
            val idx = bands.size
            val defaultFreq = ParametricBiquadMath.DefaultTenBandFrequencies.getOrElse(idx) { 1000f }
            bands += ParametricBand(
                index = idx,
                enabled = true,
                filterType = ParametricFilterType.PEAKING,
                frequencyHz = defaultFreq,
                gainDb = 0f,
                q = ParametricBiquadMath.DefaultQ,
            )
        }

        val resolvedTitle = (customTitle ?: fallbackName).trim().ifBlank { "Imported AutoEQ" }
        val parts = resolvedTitle.split(' ', limit = 2)
        val mfg = if (parts.size > 1) parts[0] else "Custom"
        val model = if (parts.size > 1) parts[1] else resolvedTitle
        return AutoEqHeadphoneProfile(
            id = "autoeq_import_${resolvedTitle.lowercase().replace(Regex("[^a-z0-9]+"), "_")}",
            manufacturer = mfg,
            model = model,
            formFactor = "Imported",
            measurementSource = source,
            targetCurve = target,
            preampDb = preampDb,
            filters = bands,
        )
    }

    /**
     * Exports the active parametric filter bank + preamp as a standard AutoEq `ParametricEQ.txt` string.
     */
    fun exportToAutoEqParametricText(
        presetName: String,
        preampDb: Float,
        bands: List<ParametricBand>,
    ): String = buildString {
        appendLine("# $presetName")
        appendLine("# Generated by Podcasty Parametric Equalizer ($DatasetVersion)")
        appendLine(String.format(java.util.Locale.US, "Preamp: %.1f dB", preampDb))
        bands.take(ParametricBiquadMath.MaxParametricBands).forEachIndexed { idx, band ->
            val state = if (band.enabled) "ON" else "OFF"
            appendLine(
                String.format(
                    java.util.Locale.US,
                    "Filter %d: %s %s Fc %d Hz Gain %.1f dB Q %.2f",
                    idx + 1,
                    state,
                    band.filterType.shortCode,
                    band.frequencyHz.roundToInt(),
                    band.gainDb,
                    band.q,
                ),
            )
        }
    }

    private fun profile(
        id: String,
        manufacturer: String,
        model: String,
        formFactor: String,
        source: String,
        target: String,
        preampDb: Float,
        vararg specs: Pair<Pair<ParametricFilterType, Float>, Pair<Float, Float>>, // ((type to freqHz) to (gainDb to Q))
    ): AutoEqHeadphoneProfile {
        val bands = (0 until ParametricBiquadMath.MaxParametricBands).map { idx ->
            val spec = specs.getOrNull(idx)
            if (spec != null) {
                ParametricBand(
                    index = idx,
                    enabled = true,
                    filterType = spec.first.first,
                    frequencyHz = spec.first.second,
                    gainDb = spec.second.first,
                    q = spec.second.second,
                )
            } else {
                ParametricBand(
                    index = idx,
                    enabled = false,
                    filterType = ParametricFilterType.PEAKING,
                    frequencyHz = ParametricBiquadMath.DefaultTenBandFrequencies[idx],
                    gainDb = 0f,
                    q = 1.0f,
                )
            }
        }
        return AutoEqHeadphoneProfile(
            id = id,
            manufacturer = manufacturer,
            model = model,
            formFactor = formFactor,
            measurementSource = source,
            targetCurve = target,
            preampDb = preampDb,
            filters = bands,
        )
    }

    private fun buildBundledProfiles(): List<AutoEqHeadphoneProfile> {
        val LS = ParametricFilterType.LOW_SHELF
        val PK = ParametricFilterType.PEAKING
        val HS = ParametricFilterType.HIGH_SHELF
        return listOf(
            // Sony
            profile(
                id = "autoeq_sony_wh1000xm5",
                manufacturer = "Sony",
                model = "WH-1000XM5",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -6.2f,
                LS to 105f to (-3.5f to 0.71f),
                PK to 195f to (-3.2f to 1.15f),
                PK to 470f to (2.4f to 1.30f),
                PK to 1250f to (-1.8f to 1.80f),
                PK to 2450f to (4.5f to 1.65f),
                PK to 4200f to (-2.1f to 2.40f),
                PK to 6200f to (3.8f to 2.10f),
                PK to 8500f to (-2.6f to 3.00f),
                HS to 10500f to (2.5f to 0.71f),
                PK to 14500f to (-1.2f to 2.20f),
            ),
            profile(
                id = "autoeq_sony_wh1000xm4",
                manufacturer = "Sony",
                model = "WH-1000XM4",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -6.5f,
                LS to 105f to (-2.8f to 0.71f),
                PK to 180f to (-4.6f to 0.95f),
                PK to 520f to (2.1f to 1.40f),
                PK to 1100f to (-1.6f to 2.00f),
                PK to 2600f to (5.4f to 1.50f),
                PK to 4500f to (-2.4f to 2.60f),
                PK to 6800f to (3.9f to 2.20f),
                PK to 9200f to (-3.1f to 3.20f),
                HS to 11000f to (3.2f to 0.71f),
                PK to 15000f to (-1.0f to 2.00f),
            ),
            profile(
                id = "autoeq_sony_wf1000xm5",
                manufacturer = "Sony",
                model = "WF-1000XM5",
                formFactor = "In-Ear",
                source = "crinacle",
                target = "Harman In-Ear 2019",
                preampDb = -5.4f,
                LS to 105f to (1.2f to 0.71f),
                PK to 230f to (-2.1f to 1.10f),
                PK to 750f to (1.4f to 1.50f),
                PK to 1800f to (-1.2f to 2.10f),
                PK to 3200f to (3.6f to 1.90f),
                PK to 5400f to (-2.8f to 2.80f),
                PK to 7800f to (4.2f to 2.40f),
                HS to 10500f to (2.0f to 0.71f),
                PK to 13500f to (-1.5f to 2.50f),
                PK to 16000f to (1.0f to 2.00f),
            ),
            // Sennheiser
            profile(
                id = "autoeq_sennheiser_hd600",
                manufacturer = "Sennheiser",
                model = "HD 600",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -7.5f,
                LS to 105f to (5.5f to 0.71f),
                PK to 45f to (2.2f to 0.90f),
                PK to 210f to (-2.1f to 1.10f),
                PK to 1100f to (-1.0f to 2.00f),
                PK to 3200f to (-2.8f to 2.20f),
                PK to 4800f to (1.6f to 2.80f),
                PK to 6800f to (-1.4f to 3.10f),
                PK to 9500f to (1.8f to 2.50f),
                HS to 11000f to (-1.2f to 0.71f),
                PK to 14500f to (0.8f to 2.00f),
            ),
            profile(
                id = "autoeq_sennheiser_hd650",
                manufacturer = "Sennheiser",
                model = "HD 650 / HD 6XX",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -6.8f,
                LS to 105f to (5.0f to 0.71f),
                PK to 165f to (-2.4f to 1.00f),
                PK to 980f to (-0.8f to 1.90f),
                PK to 2100f to (1.4f to 2.10f),
                PK to 3400f to (-1.9f to 2.50f),
                PK to 5200f to (2.3f to 2.60f),
                PK to 7600f to (1.5f to 2.90f),
                HS to 10500f to (1.8f to 0.71f),
                PK to 13500f to (-0.9f to 2.40f),
                PK to 16000f to (0.6f to 2.00f),
            ),
            profile(
                id = "autoeq_sennheiser_momentum4",
                manufacturer = "Sennheiser",
                model = "Momentum 4 Wireless",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -5.6f,
                LS to 105f to (-3.8f to 0.71f),
                PK to 190f to (-1.9f to 1.25f),
                PK to 420f to (1.8f to 1.40f),
                PK to 1500f to (-1.4f to 2.00f),
                PK to 2900f to (3.5f to 1.80f),
                PK to 4600f to (-2.2f to 2.70f),
                PK to 7200f to (-2.6f to 2.90f),
                HS to 10500f to (1.9f to 0.71f),
                PK to 13000f to (-1.2f to 2.40f),
                PK to 15500f to (0.8f to 2.00f),
            ),
            // Apple
            profile(
                id = "autoeq_apple_airpods_pro2",
                manufacturer = "Apple",
                model = "AirPods Pro (2nd Gen)",
                formFactor = "In-Ear",
                source = "oratory1990",
                target = "Harman In-Ear 2019",
                preampDb = -4.5f,
                LS to 105f to (1.6f to 0.71f),
                PK to 210f to (-1.8f to 1.20f),
                PK to 680f to (-0.9f to 1.60f),
                PK to 1650f to (1.2f to 2.00f),
                PK to 3100f to (2.4f to 2.10f),
                PK to 5600f to (-2.5f to 2.80f),
                PK to 8200f to (-1.8f to 3.00f),
                HS to 11000f to (1.5f to 0.71f),
                PK to 14000f to (1.1f to 2.30f),
                PK to 16000f to (-0.6f to 2.00f),
            ),
            profile(
                id = "autoeq_apple_airpods_max",
                manufacturer = "Apple",
                model = "AirPods Max",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -5.8f,
                LS to 105f to (-1.4f to 0.71f),
                PK to 195f to (1.5f to 1.30f),
                PK to 540f to (-1.2f to 1.50f),
                PK to 1950f to (4.2f to 1.70f),
                PK to 3800f to (2.6f to 2.30f),
                PK to 5900f to (-3.2f to 2.90f),
                PK to 8400f to (2.1f to 2.70f),
                HS to 11000f to (-1.5f to 0.71f),
                PK to 13800f to (1.0f to 2.40f),
                PK to 16000f to (-0.8f to 2.00f),
            ),
            // Samsung
            profile(
                id = "autoeq_samsung_buds2_pro",
                manufacturer = "Samsung",
                model = "Galaxy Buds2 Pro",
                formFactor = "In-Ear",
                source = "oratory1990",
                target = "Harman In-Ear 2019",
                preampDb = -4.2f,
                LS to 105f to (-1.1f to 0.71f),
                PK to 240f to (-1.2f to 1.30f),
                PK to 950f to (0.9f to 1.70f),
                PK to 2400f to (-1.8f to 2.20f),
                PK to 3900f to (2.1f to 2.40f),
                PK to 6200f to (-3.4f to 2.90f),
                PK to 8600f to (-2.2f to 3.10f),
                HS to 11000f to (1.8f to 0.71f),
                PK to 14200f to (1.2f to 2.20f),
                PK to 16000f to (-0.5f to 2.00f),
            ),
            // Bose
            profile(
                id = "autoeq_bose_qc_ultra",
                manufacturer = "Bose",
                model = "QuietComfort Ultra Headphones",
                formFactor = "Over-Ear",
                source = "Rtings",
                target = "Harman Over-Ear 2018",
                preampDb = -5.5f,
                LS to 105f to (-2.6f to 0.71f),
                PK to 180f to (-2.2f to 1.20f),
                PK to 460f to (1.9f to 1.35f),
                PK to 1400f to (-1.5f to 1.90f),
                PK to 2800f to (3.4f to 1.85f),
                PK to 4900f to (-2.7f to 2.60f),
                PK to 7400f to (2.8f to 2.50f),
                HS to 10500f to (-1.8f to 0.71f),
                PK to 13500f to (1.4f to 2.30f),
                PK to 15800f to (-0.9f to 2.00f),
            ),
            // Beyerdynamic
            profile(
                id = "autoeq_beyerdynamic_dt770_80",
                manufacturer = "Beyerdynamic",
                model = "DT 770 PRO (80 Ohm)",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -6.9f,
                LS to 105f to (1.8f to 0.71f),
                PK to 85f to (-2.9f to 1.30f),
                PK to 215f to (4.8f to 1.40f),
                PK to 620f to (-1.4f to 1.70f),
                PK to 2300f to (2.1f to 2.10f),
                PK to 3900f to (3.4f to 2.50f),
                PK to 6100f to (-4.6f to 3.00f),
                PK to 8500f to (-5.8f to 3.20f),
                HS to 11000f to (-2.4f to 0.71f),
                PK to 14200f to (1.2f to 2.40f),
            ),
            profile(
                id = "autoeq_beyerdynamic_dt990_250",
                manufacturer = "Beyerdynamic",
                model = "DT 990 PRO (250 Ohm)",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -7.2f,
                LS to 105f to (4.8f to 0.71f),
                PK to 170f to (-3.6f to 1.00f),
                PK to 750f to (1.2f to 1.60f),
                PK to 2200f to (1.9f to 2.00f),
                PK to 4100f to (2.2f to 2.60f),
                PK to 6200f to (-4.2f to 3.10f),
                PK to 8700f to (-6.4f to 3.30f),
                HS to 11000f to (-3.1f to 0.71f),
                PK to 13800f to (1.0f to 2.50f),
                PK to 15800f to (-1.2f to 2.00f),
            ),
            // Audio-Technica
            profile(
                id = "autoeq_audiotechnica_m50x",
                manufacturer = "Audio-Technica",
                model = "ATH-M50x",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -6.1f,
                LS to 105f to (2.4f to 0.71f),
                PK to 145f to (-4.2f to 1.15f),
                PK to 310f to (3.9f to 1.50f),
                PK to 1200f to (-1.8f to 1.90f),
                PK to 2400f to (2.8f to 2.10f),
                PK to 4500f to (-3.5f to 2.70f),
                PK to 7200f to (2.2f to 2.80f),
                PK to 9800f to (-3.8f to 3.20f),
                HS to 11500f to (1.6f to 0.71f),
                PK to 14800f to (-1.1f to 2.20f),
            ),
            // Moondrop & IEMs
            profile(
                id = "autoeq_moondrop_chu2",
                manufacturer = "Moondrop",
                model = "Chu II",
                formFactor = "In-Ear",
                source = "crinacle",
                target = "Harman In-Ear 2019",
                preampDb = -4.4f,
                LS to 105f to (-1.5f to 0.71f),
                PK to 220f to (-1.1f to 1.25f),
                PK to 900f to (1.0f to 1.60f),
                PK to 2800f to (1.8f to 2.10f),
                PK to 4800f to (-2.2f to 2.70f),
                PK to 7200f to (-1.9f to 2.90f),
                PK to 9500f to (2.1f to 3.00f),
                HS to 11500f to (-1.4f to 0.71f),
                PK to 14000f to (1.2f to 2.30f),
                PK to 16000f to (-0.6f to 2.00f),
            ),
            profile(
                id = "autoeq_moondrop_aria",
                manufacturer = "Moondrop",
                model = "Aria (2021)",
                formFactor = "In-Ear",
                source = "crinacle",
                target = "Harman In-Ear 2019",
                preampDb = -4.6f,
                LS to 105f to (-0.9f to 0.71f),
                PK to 200f to (-1.8f to 1.15f),
                PK to 820f to (1.2f to 1.50f),
                PK to 2600f to (2.2f to 2.00f),
                PK to 4900f to (-1.9f to 2.60f),
                PK to 7500f to (-2.4f to 2.90f),
                HS to 11000f to (2.1f to 0.71f),
                PK to 13500f to (-1.3f to 2.40f),
                PK to 15500f to (0.9f to 2.10f),
                PK to 16800f to (-0.4f to 2.00f),
            ),
            profile(
                id = "autoeq_truthear_hexa",
                manufacturer = "Truthear",
                model = "HEXA",
                formFactor = "In-Ear",
                source = "crinacle",
                target = "Harman In-Ear 2019",
                preampDb = -5.1f,
                LS to 105f to (2.9f to 0.71f),
                PK to 180f to (-0.8f to 1.30f),
                PK to 650f to (0.7f to 1.60f),
                PK to 1900f to (-1.1f to 2.10f),
                PK to 3300f to (1.9f to 2.30f),
                PK to 5800f to (-1.6f to 2.80f),
                PK to 8200f to (-2.5f to 3.10f),
                HS to 11000f to (1.4f to 0.71f),
                PK to 14000f to (-0.9f to 2.30f),
                PK to 16000f to (0.7f to 2.00f),
            ),
            // Xiaomi / Redmi / Nothing / JBL / Hifiman
            profile(
                id = "autoeq_xiaomi_buds5_pro",
                manufacturer = "Xiaomi",
                model = "Redmi Buds 5 Pro",
                formFactor = "In-Ear",
                source = "Reference Audio Analyzer",
                target = "Harman In-Ear 2019",
                preampDb = -5.3f,
                LS to 105f to (-3.2f to 0.71f),
                PK to 210f to (-2.1f to 1.20f),
                PK to 580f to (1.6f to 1.45f),
                PK to 1600f to (-1.3f to 1.95f),
                PK to 3100f to (2.8f to 2.10f),
                PK to 5400f to (-2.9f to 2.75f),
                PK to 7800f to (-2.1f to 2.90f),
                HS to 10800f to (2.2f to 0.71f),
                PK to 13600f to (-1.1f to 2.40f),
                PK to 15800f to (0.8f to 2.00f),
            ),
            profile(
                id = "autoeq_nothing_ear_2024",
                manufacturer = "Nothing",
                model = "Ear (2024)",
                formFactor = "In-Ear",
                source = "crinacle",
                target = "Harman In-Ear 2019",
                preampDb = -4.9f,
                LS to 105f to (-2.1f to 0.71f),
                PK to 230f to (-1.7f to 1.25f),
                PK to 720f to (1.3f to 1.55f),
                PK to 2200f to (1.9f to 2.05f),
                PK to 4400f to (-2.4f to 2.65f),
                PK to 6900f to (-2.8f to 2.95f),
                HS to 10500f to (2.0f to 0.71f),
                PK to 13200f to (-1.2f to 2.35f),
                PK to 15200f to (1.0f to 2.10f),
                PK to 16500f to (-0.5f to 2.00f),
            ),
            profile(
                id = "autoeq_hifiman_sundara",
                manufacturer = "HIFIMAN",
                model = "Sundara (2020)",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -6.6f,
                LS to 105f to (5.2f to 0.71f),
                PK to 160f to (-1.2f to 1.15f),
                PK to 950f to (-1.6f to 1.80f),
                PK to 2100f to (3.1f to 1.90f),
                PK to 4200f to (-1.8f to 2.50f),
                PK to 6300f to (-2.9f to 2.90f),
                PK to 8800f to (2.4f to 2.80f),
                HS to 11000f to (-1.5f to 0.71f),
                PK to 13800f to (1.1f to 2.30f),
                PK to 16000f to (-0.7f to 2.00f),
            ),
            profile(
                id = "autoeq_akg_k371",
                manufacturer = "AKG",
                model = "K371",
                formFactor = "Over-Ear",
                source = "oratory1990",
                target = "Harman Over-Ear 2018",
                preampDb = -3.8f,
                LS to 105f to (-0.8f to 0.71f),
                PK to 210f to (1.4f to 1.30f),
                PK to 620f to (-0.9f to 1.60f),
                PK to 1800f to (-1.2f to 2.10f),
                PK to 3700f to (3.1f to 2.30f),
                PK to 5800f to (-2.2f to 2.80f),
                PK to 8400f to (1.9f to 2.90f),
                HS to 11000f to (-1.1f to 0.71f),
                PK to 14000f to (0.9f to 2.30f),
                PK to 16000f to (-0.5f to 2.00f),
            ),
        )
    }
}
