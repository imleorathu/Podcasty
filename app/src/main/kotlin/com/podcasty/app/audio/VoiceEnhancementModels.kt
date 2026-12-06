/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.audio

import com.podcasty.app.database.VoiceEnhancementProfileEntity
import kotlinx.serialization.Serializable

/**
 * Real-time Voice Enhancement preset or user-saved profile for spoken-word audio
 * (podcasts, interviews, lectures, audiobooks).
 *
 * Processing stages:
 * 1. Low-frequency rumble reduction: 2nd-order Butterworth High-Pass (`rumbleCutoffHz`, 40..160 Hz).
 * 2. Low-mid mud/boxiness cleanup: Peaking cut around 250 Hz (`mudCutDb`, -8..0 dB).
 * 3. Speech clarity & vocal formants: Peaking boost around 1.65 kHz (`clarityGainDb`, -3..+9 dB).
 * 4. Vocal presence & intelligibility: Peaking boost around 3.15 kHz (`presenceGainDb`, -3..+9 dB).
 * 5. Consonant articulation / air shelf: High-shelf around 6.8 kHz (`airGainDb`, -3..+6 dB).
 * 6. Gentle dynamic de-esser: Bandpass sibilance detector around 6.4 kHz (`deEsserAmount`, 0..1).
 * 7. Smooth speech Dynamic Range Compressor (DRC): lifts quiet voices while controlling peaks (`compressionAmount`, 0..1, `makeupGainDb`, 0..9 dB).
 * 8. True-Peak Soft-Knee Limiter (`limiterCeilingDb`, -6..-0.1 dBTP).
 */
@Serializable
data class VoiceEnhancementProfile(
    val id: String,
    val name: String,
    val description: String = "",
    val isBuiltIn: Boolean = true,
    val rumbleCutoffHz: Float = 85.0f,
    val mudCutDb: Float = -2.2f,
    val clarityGainDb: Float = 2.8f,
    val presenceGainDb: Float = 3.2f,
    val airGainDb: Float = 1.5f,
    val deEsserAmount: Float = 0.35f,
    val compressionAmount: Float = 0.40f,
    val makeupGainDb: Float = 2.0f,
    val limiterCeilingDb: Float = -1.0f,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    fun toEntity(now: Long = System.currentTimeMillis()): VoiceEnhancementProfileEntity =
        VoiceEnhancementProfileEntity(
            id = id,
            name = name,
            rumbleCutoffHz = rumbleCutoffHz,
            mudCutDb = mudCutDb,
            clarityGainDb = clarityGainDb,
            presenceGainDb = presenceGainDb,
            airGainDb = airGainDb,
            deEsserAmount = deEsserAmount,
            compressionAmount = compressionAmount,
            makeupGainDb = makeupGainDb,
            limiterCeilingDb = limiterCeilingDb,
            createdAt = createdAt.takeIf { it > 0L } ?: now,
            updatedAt = now,
        )
}

fun VoiceEnhancementProfileEntity.toDomain(): VoiceEnhancementProfile =
    VoiceEnhancementProfile(
        id = id,
        name = name,
        description = "Custom saved voice enhancement profile",
        isBuiltIn = false,
        rumbleCutoffHz = rumbleCutoffHz,
        mudCutDb = mudCutDb,
        clarityGainDb = clarityGainDb,
        presenceGainDb = presenceGainDb,
        airGainDb = airGainDb,
        deEsserAmount = deEsserAmount,
        compressionAmount = compressionAmount,
        makeupGainDb = makeupGainDb,
        limiterCeilingDb = limiterCeilingDb,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

object BuiltInVoiceEnhancementPresets {
    const val NaturalVoiceId = "natural_voice"
    const val ClearSpeechId = "clear_speech"
    const val PodcastStudioId = "podcast_studio"
    const val DeepVoiceId = "deep_voice"
    const val DialogueBoostId = "dialogue_boost"
    const val NightListeningId = "night_listening"
    const val CustomVoiceId = "custom_voice"

    val all: List<VoiceEnhancementProfile> = listOf(
        VoiceEnhancementProfile(
            id = NaturalVoiceId,
            name = "Natural Voice",
            description = "Transparent rumble removal and gentle level balancing while preserving natural vocal timbre.",
            isBuiltIn = true,
            rumbleCutoffHz = 70.0f,
            mudCutDb = -1.2f,
            clarityGainDb = 1.5f,
            presenceGainDb = 1.8f,
            airGainDb = 0.8f,
            deEsserAmount = 0.25f,
            compressionAmount = 0.25f,
            makeupGainDb = 1.2f,
            limiterCeilingDb = -1.0f,
        ),
        VoiceEnhancementProfile(
            id = ClearSpeechId,
            name = "Clear Speech",
            description = "Enhances consonant articulation and vocal presence for effortless comprehension.",
            isBuiltIn = true,
            rumbleCutoffHz = 85.0f,
            mudCutDb = -2.2f,
            clarityGainDb = 2.8f,
            presenceGainDb = 3.2f,
            airGainDb = 1.5f,
            deEsserAmount = 0.35f,
            compressionAmount = 0.40f,
            makeupGainDb = 2.0f,
            limiterCeilingDb = -1.0f,
        ),
        VoiceEnhancementProfile(
            id = PodcastStudioId,
            name = "Podcast Studio",
            description = "Broadcast-grade vocal warmth, tight de-essing, and studio dynamic range leveling.",
            isBuiltIn = true,
            rumbleCutoffHz = 80.0f,
            mudCutDb = -2.8f,
            clarityGainDb = 2.4f,
            presenceGainDb = 3.5f,
            airGainDb = 2.0f,
            deEsserAmount = 0.45f,
            compressionAmount = 0.50f,
            makeupGainDb = 2.6f,
            limiterCeilingDb = -1.0f,
        ),
        VoiceEnhancementProfile(
            id = DeepVoiceId,
            name = "Deep Voice",
            description = "Rich chest resonance with controlled low-end rumble and smooth sibilance taming.",
            isBuiltIn = true,
            rumbleCutoffHz = 62.0f,
            mudCutDb = -0.8f,
            clarityGainDb = 1.8f,
            presenceGainDb = 2.2f,
            airGainDb = 0.5f,
            deEsserAmount = 0.50f,
            compressionAmount = 0.38f,
            makeupGainDb = 1.8f,
            limiterCeilingDb = -1.0f,
        ),
        VoiceEnhancementProfile(
            id = DialogueBoostId,
            name = "Dialogue Boost",
            description = "Maximum speech intelligibility for noisy environments, commuting, or distant-mic recordings.",
            isBuiltIn = true,
            rumbleCutoffHz = 100.0f,
            mudCutDb = -3.5f,
            clarityGainDb = 4.2f,
            presenceGainDb = 4.5f,
            airGainDb = 1.8f,
            deEsserAmount = 0.45f,
            compressionAmount = 0.62f,
            makeupGainDb = 3.4f,
            limiterCeilingDb = -1.0f,
        ),
        VoiceEnhancementProfile(
            id = NightListeningId,
            name = "Night Listening",
            description = "Lifts quiet whispers and tames sudden laughs or loud peaks for comfortable low-volume listening.",
            isBuiltIn = true,
            rumbleCutoffHz = 95.0f,
            mudCutDb = -2.5f,
            clarityGainDb = 2.5f,
            presenceGainDb = 2.6f,
            airGainDb = 0.4f,
            deEsserAmount = 0.55f,
            compressionAmount = 0.72f,
            makeupGainDb = 3.8f,
            limiterCeilingDb = -1.5f,
        ),
    )

    fun findById(id: String): VoiceEnhancementProfile? =
        all.firstOrNull { it.id.equals(id, ignoreCase = true) }
}
