/*
 * Podcasty — Android Podcast & Music Player
 * Licensed under GNU GPL v3.0.
 */
package com.podcasty.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.podcasty.app.domain.FolderSortOption
import com.podcasty.app.domain.FolderViewMode
import com.podcasty.app.domain.MusicLibraryCategory
import com.podcasty.app.domain.PodcastLayoutMode
import com.podcasty.app.domain.SongSortOption
import com.podcasty.app.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.podcastyDataStore: DataStore<Preferences> by preferencesDataStore(name = "podcasty_prefs")

@Serializable
data class FavoriteMusicFolder(val treeUri: String, val relativePath: String, val name: String)

val DefaultPlayerSecondaryControls = listOf("lyrics", "sleep", "output", "queue")
fun parsePlayerSecondaryControls(csv: String): List<String> = csv.split(',').filter { it in DefaultPlayerSecondaryControls }.distinct()

data class PodcastUserSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val reduceTransparency: Boolean = false,
    val livingArtworkBackground: Boolean = true,
    val animatedArtworkEnabled: Boolean = true,
    val playerBackgroundMode: String = "immersive_blur",
    val backgroundBlurIntensity: Float = 1.0f,
    val backgroundBrightness: Float = 1.0f,
    val backgroundMotionIntensity: Float = 1.0f,
    val backgroundSaturation: Float = 1.15f,
    val showSpeedBadge: Boolean = true,
    val keepScreenOnForTranscript: Boolean = false,
    val defaultPlaybackSpeed: Float = 1.0f,
    val skipBackwardSeconds: Int = 10,
    val skipForwardSeconds: Int = 30,
    val autoDownloadSaved: Boolean = false,
    val podcastLayoutMode: PodcastLayoutMode = PodcastLayoutMode.Grid,
    val recentSearches: List<String> = emptyList(),
    val lastEpisodeId: String? = null,
    // Music Library & Storage
    val defaultMusicFolderUri: String? = null,
    val defaultMusicFolderName: String? = null,
    val autoLibraryRefresh: Boolean = true,
    val includeSubfolders: Boolean = true,
    val folderViewMode: FolderViewMode = FolderViewMode.Hierarchical,
    val folderSortOption: FolderSortOption = FolderSortOption.Name,
    val songSortOption: SongSortOption = SongSortOption.Title,
    val musicLibraryCategory: MusicLibraryCategory = MusicLibraryCategory.Folders,
    val lastFolderTreeUri: String? = null,
    val lastFolderSubpath: String = "",
    val artworkResolverVersion: Int = 0,
    val onlineArtworkRepairEnabled: Boolean = false,
    val preferWifiForArtworkDownloads: Boolean = true,
    // Lyrics & Captions (notification lyrics disabled by default for privacy)
    val autoSyncLyrics: Boolean = true,
    val autoScrollLyrics: Boolean = true,
    val lyricsDisplayMode: String = "word",
    val lyricsBlurEnabled: Boolean = true,
    val lyricsAlignment: String = "start",
    val preferredTranscriptLanguage: String = "en",
    val captionFontSizeScale: Float = 1.0f,
    val lyricsSyncOffsetMs: Int = 0,
    val showApproximateWordSync: Boolean = false,
    val showLockScreenLyrics: Boolean = false,
    val lockScreenLyricsExpanded: Boolean = true,
    val showMiniPlayerLyrics: Boolean = true,
    val showLyricsTranslation: Boolean = true,
    val showLockScreenCaptions: Boolean = false,
    val showTranscriptNotification: Boolean = false,
    val hasRequestedNotificationPermission: Boolean = false,
    // Playback & Sleep Timer
    val sleepFadeOutSeconds: Int = 30,
    val activeSleepTimer: String = "",
    val resumePreviousPlayback: Boolean = true,
    val gaplessPlayback: Boolean = true,
    val crossfadeDurationMs: Int = 0,
    val playbackFadeDurationMs: Int = 0,
    val removePlayedFromQueue: Boolean = false,
    val optionalHomeCategory: String = "",
    val shakeSkipSensitivity: Int = 0,
    // ReplayGain & Intelligent Loudness Normalization (Feature 1)
    val normalizationEnabled: Boolean = false,
    val replayGainMode: Int = 3, // 0 = Off, 1 = Track, 2 = Album, 3 = Smart
    val loudnessNormalizationEnabled: Boolean = true,
    val targetLoudnessLufs: Float = -14.0f,
    val targetPodcastLoudnessLufs: Float = -16.0f,
    val truePeakCeilingDb: Float = -1.0f,
    val normalizationPreventClipping: Boolean = true,
    val normalizationPreampDb: Float = 0.0f,
    val normalizationMaxGainDb: Float = 12.0f,
    // Professional Voice Enhancement (Feature 2)
    val voiceEnhancementEnabled: Boolean = false,
    val voiceEnhancementAutoForPodcasts: Boolean = true,
    val voiceEnhancementPresetId: String = "clear_speech",
    val voiceRumbleCutoffHz: Float = 85.0f,
    val voiceMudCutDb: Float = -2.2f,
    val voiceClarityGainDb: Float = 2.8f,
    val voicePresenceGainDb: Float = 3.2f,
    val voiceAirGainDb: Float = 1.5f,
    val voiceDeEsserAmount: Float = 0.35f,
    val voiceCompressionAmount: Float = 0.40f,
    val voiceMakeupGainDb: Float = 2.0f,
    val voiceLimiterCeilingDb: Float = -1.0f,
    // Separate Music & Podcast Queue Persistence (Feature 3)
    val activeQueueDomain: String = "MUSIC",
    val lastMusicEpisodeId: String? = null,
    val lastPodcastEpisodeId: String? = null,
    val musicPlaybackSpeed: Float = 1.0f,
    val podcastPlaybackSpeed: Float = 1.0f,
    // Spoken-Word Podcast Transcript Search History (Feature 4)
    val transcriptSearchHistory: List<String> = emptyList(),
    val audioProcessingMode: String = "standard",
    val playerSecondaryControls: List<String> = DefaultPlayerSecondaryControls,
    val favoriteMusicFolders: List<FavoriteMusicFolder> = emptyList(),
    // Bluetooth
    val pauseOnHeadphoneDisconnect: Boolean = true,
    val bluetoothMediaControls: Boolean = true,
    val autoResumeOnBluetoothReconnect: Boolean = false,
    // Real-Time AI Podcast Captions (ASR)
    val autoStartLiveCaptions: Boolean = true,
    val saveCaptionHistory: Boolean = true,
    val asrEngineId: String = "google_cloud",
    val asrLanguageCode: String = "en-US",
    val asrBackendUrl: String = "",
    // Audio Equalizer, Parametric DSP & AutoEQ (disabled by default so original audio is untouched)
    val eqEnabled: Boolean = false,
    val eqPresetId: String = "flat",
    val eqBandLevelsCsv: String = "",
    val eqParametricBandsJson: String = "",
    val eqPreampDb: Float = 0f,
    val eqAutoClippingProtection: Boolean = true,
    val eqLimiterEnabled: Boolean = true,
    val eqBassBoostStrength: Int = 0,
    val eqVirtualizerStrength: Int = 0,
    val eqBalance: Float = 0f,
    val eqMonoAudio: Boolean = false,
    val autoEqProfileId: String = "",
    val autoEqAutoSwitchByDevice: Boolean = true,
    val autoEqDeviceMappingsJson: String = "{}",
)

class PodcastPreferencesRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val ThemeModeKey = stringPreferencesKey("theme_mode")
        val ReduceTransparencyKey = booleanPreferencesKey("reduce_transparency")
        val LivingArtworkKey = booleanPreferencesKey("living_artwork_background")
        val AnimatedArtworkKey = booleanPreferencesKey("animated_artwork_enabled")
        val PlayerBackgroundModeKey = stringPreferencesKey("player_background_mode")
        val BackgroundBlurIntensityKey = floatPreferencesKey("background_blur_intensity")
        val BackgroundBrightnessKey = floatPreferencesKey("background_brightness")
        val BackgroundMotionIntensityKey = floatPreferencesKey("background_motion_intensity")
        val BackgroundSaturationKey = floatPreferencesKey("background_saturation")
        val ShowSpeedBadgeKey = booleanPreferencesKey("show_speed_badge")
        val KeepScreenOnTranscriptKey = booleanPreferencesKey("keep_screen_on_transcript")
        val DefaultSpeedKey = floatPreferencesKey("default_playback_speed")
        val SkipBackwardKey = intPreferencesKey("skip_backward_seconds")
        val SkipForwardKey = intPreferencesKey("skip_forward_seconds")
        val AutoDownloadSavedKey = booleanPreferencesKey("auto_download_saved")
        val PodcastLayoutModeKey = stringPreferencesKey("podcast_layout_mode")
        val RecentSearchesKey = stringPreferencesKey("recent_searches_json")
        val LastEpisodeIdKey = stringPreferencesKey("last_episode_id")

        val DefaultMusicFolderUriKey = stringPreferencesKey("default_music_folder_uri")
        val DefaultMusicFolderNameKey = stringPreferencesKey("default_music_folder_name")
        val AutoLibraryRefreshKey = booleanPreferencesKey("auto_library_refresh")
        val IncludeSubfoldersKey = booleanPreferencesKey("include_subfolders")
        val FolderViewModeKey = stringPreferencesKey("folder_view_mode")
        val FolderSortOptionKey = stringPreferencesKey("folder_sort_option")
        val SongSortOptionKey = stringPreferencesKey("song_sort_option")
        val MusicLibraryCategoryKey = stringPreferencesKey("music_library_category")
        val LastFolderTreeUriKey = stringPreferencesKey("last_folder_tree_uri")
        val LastFolderSubpathKey = stringPreferencesKey("last_folder_subpath")
        val ArtworkResolverVersionKey = intPreferencesKey("artwork_resolver_version")
        val OnlineArtworkRepairKey = booleanPreferencesKey("online_artwork_repair_enabled")
        val PreferWifiArtworkKey = booleanPreferencesKey("prefer_wifi_artwork_downloads")

        val AutoSyncLyricsKey = booleanPreferencesKey("auto_sync_lyrics")
        val AutoScrollLyricsKey = booleanPreferencesKey("auto_scroll_lyrics")
        val LyricsDisplayModeKey = stringPreferencesKey("lyrics_display_mode")
        val LyricsBlurEnabledKey = booleanPreferencesKey("lyrics_blur_enabled")
        val LyricsAlignmentKey = stringPreferencesKey("lyrics_alignment")
        val PreferredTranscriptLanguageKey = stringPreferencesKey("preferred_transcript_language")
        val CaptionFontSizeScaleKey = floatPreferencesKey("caption_font_size_scale")
        val LyricsSyncOffsetMsKey = intPreferencesKey("lyrics_sync_offset_ms")
        val ShowApproximateWordSyncKey = booleanPreferencesKey("show_approximate_word_sync")
        val ShowLockScreenLyricsKey = booleanPreferencesKey("show_lock_screen_lyrics")
        val LockScreenLyricsExpandedKey = booleanPreferencesKey("lock_screen_lyrics_expanded")
        val ShowMiniPlayerLyricsKey = booleanPreferencesKey("show_mini_player_lyrics")
        val ShowLyricsTranslationKey = booleanPreferencesKey("show_lyrics_translation")
        val ShowLockScreenCaptionsKey = booleanPreferencesKey("show_lock_screen_captions")
        val ShowTranscriptNotificationKey = booleanPreferencesKey("show_transcript_notification")
        val HasRequestedNotificationPermissionKey = booleanPreferencesKey("has_requested_notification_permission")

        val ActiveSleepTimerKey = stringPreferencesKey("active_sleep_timer")
        val SleepFadeOutSecondsKey = intPreferencesKey("sleep_fade_out_seconds")
        val ResumePreviousPlaybackKey = booleanPreferencesKey("resume_previous_playback")
        val FavoriteMusicFoldersKey = stringPreferencesKey("favorite_music_folders")
        val PlayerSecondaryControlsKey = stringPreferencesKey("player_secondary_controls")
        val NormalizationEnabledKey = booleanPreferencesKey("normalization_enabled")
        val ReplayGainModeKey = intPreferencesKey("replay_gain_mode")
        val LoudnessNormalizationEnabledKey = booleanPreferencesKey("loudness_normalization_enabled")
        val TargetLoudnessLufsKey = floatPreferencesKey("target_loudness_lufs")
        val TargetPodcastLoudnessLufsKey = floatPreferencesKey("target_podcast_loudness_lufs")
        val TruePeakCeilingDbKey = floatPreferencesKey("true_peak_ceiling_db")
        val NormalizationPreventClippingKey = booleanPreferencesKey("normalization_prevent_clipping")
        val NormalizationPreampDbKey = floatPreferencesKey("normalization_preamp_db")
        val NormalizationMaxGainDbKey = floatPreferencesKey("normalization_max_gain_db")

        val VoiceEnhancementEnabledKey = booleanPreferencesKey("voice_enhancement_enabled")
        val VoiceEnhancementAutoForPodcastsKey = booleanPreferencesKey("voice_enhancement_auto_for_podcasts")
        val VoiceEnhancementPresetIdKey = stringPreferencesKey("voice_enhancement_preset_id")
        val VoiceRumbleCutoffHzKey = floatPreferencesKey("voice_rumble_cutoff_hz")
        val VoiceMudCutDbKey = floatPreferencesKey("voice_mud_cut_db")
        val VoiceClarityGainDbKey = floatPreferencesKey("voice_clarity_gain_db")
        val VoicePresenceGainDbKey = floatPreferencesKey("voice_presence_gain_db")
        val VoiceAirGainDbKey = floatPreferencesKey("voice_air_gain_db")
        val VoiceDeEsserAmountKey = floatPreferencesKey("voice_deesser_amount")
        val VoiceCompressionAmountKey = floatPreferencesKey("voice_compression_amount")
        val VoiceMakeupGainDbKey = floatPreferencesKey("voice_makeup_gain_db")
        val VoiceLimiterCeilingDbKey = floatPreferencesKey("voice_limiter_ceiling_db")

        val ActiveQueueDomainKey = stringPreferencesKey("active_queue_domain")
        val LastMusicEpisodeIdKey = stringPreferencesKey("last_music_episode_id")
        val LastPodcastEpisodeIdKey = stringPreferencesKey("last_podcast_episode_id")
        val MusicPlaybackSpeedKey = floatPreferencesKey("music_playback_speed")
        val PodcastPlaybackSpeedKey = floatPreferencesKey("podcast_playback_speed")
        val TranscriptSearchHistoryKey = stringPreferencesKey("transcript_search_history_json")

        val AudioProcessingModeKey = stringPreferencesKey("audio_processing_mode")
        val ShakeSkipSensitivityKey = intPreferencesKey("shake_skip_sensitivity")
        val OptionalHomeCategoryKey = stringPreferencesKey("optional_home_category")
        val RemovePlayedQueueKey = booleanPreferencesKey("remove_played_from_queue")
        val PlaybackFadeDurationKey = intPreferencesKey("playback_fade_duration_ms")
        val CrossfadeDurationKey = intPreferencesKey("crossfade_duration_ms")
        val GaplessPlaybackKey = booleanPreferencesKey("gapless_playback")

        val PauseOnHeadphoneDisconnectKey = booleanPreferencesKey("pause_on_headphone_disconnect")
        val BluetoothMediaControlsKey = booleanPreferencesKey("bluetooth_media_controls")
        val AutoResumeBluetoothKey = booleanPreferencesKey("auto_resume_bluetooth")

        val AutoStartLiveCaptionsKey = booleanPreferencesKey("auto_start_live_captions")
        val SaveCaptionHistoryKey = booleanPreferencesKey("save_caption_history")
        val AsrEngineIdKey = stringPreferencesKey("asr_engine_id")
        val AsrLanguageCodeKey = stringPreferencesKey("asr_language_code")
        val AsrBackendUrlKey = stringPreferencesKey("asr_backend_url")

        val EqEnabledKey = booleanPreferencesKey("eq_enabled")
        val EqPresetIdKey = stringPreferencesKey("eq_preset_id")
        val EqBandLevelsCsvKey = stringPreferencesKey("eq_band_levels_csv")
        val EqParametricBandsJsonKey = stringPreferencesKey("eq_parametric_bands_json")
        val EqPreampDbKey = floatPreferencesKey("eq_preamp_db")
        val EqAutoClippingProtectionKey = booleanPreferencesKey("eq_auto_clipping_protection")
        val EqLimiterEnabledKey = booleanPreferencesKey("eq_limiter_enabled")
        val EqBassBoostStrengthKey = intPreferencesKey("eq_bass_boost_strength")
        val EqVirtualizerStrengthKey = intPreferencesKey("eq_virtualizer_strength")
        val EqBalanceKey = floatPreferencesKey("eq_balance")
        val EqMonoAudioKey = booleanPreferencesKey("eq_mono_audio")
        val AutoEqProfileIdKey = stringPreferencesKey("autoeq_profile_id")
        val AutoEqAutoSwitchKey = booleanPreferencesKey("autoeq_auto_switch")
        val AutoEqDeviceMappingsJsonKey = stringPreferencesKey("autoeq_device_mappings_json")
    }

    val settings: Flow<PodcastUserSettings> = context.podcastyDataStore.data.map { prefs ->
        val recentJson = prefs[Keys.RecentSearchesKey]
        val recent = if (recentJson.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<String>>(recentJson) }.getOrDefault(emptyList())
        }
        PodcastUserSettings(
            themeMode = ThemeMode.fromKey(prefs[Keys.ThemeModeKey]),
            reduceTransparency = prefs[Keys.ReduceTransparencyKey] ?: false,
            livingArtworkBackground = prefs[Keys.LivingArtworkKey] ?: true,
            animatedArtworkEnabled = prefs[Keys.AnimatedArtworkKey] ?: true,
            playerBackgroundMode = prefs[Keys.PlayerBackgroundModeKey] ?: "immersive_blur",
            backgroundBlurIntensity = (prefs[Keys.BackgroundBlurIntensityKey] ?: 1.0f).coerceIn(0.3f, 1.8f),
            backgroundBrightness = (prefs[Keys.BackgroundBrightnessKey] ?: 1.0f).coerceIn(0.5f, 1.5f),
            backgroundMotionIntensity = (prefs[Keys.BackgroundMotionIntensityKey] ?: 1.0f).coerceIn(0.0f, 1.8f),
            backgroundSaturation = (prefs[Keys.BackgroundSaturationKey] ?: 1.15f).coerceIn(0.5f, 1.8f),
            showSpeedBadge = prefs[Keys.ShowSpeedBadgeKey] ?: true,
            keepScreenOnForTranscript = prefs[Keys.KeepScreenOnTranscriptKey] ?: false,
            defaultPlaybackSpeed = (prefs[Keys.DefaultSpeedKey] ?: 1.0f).coerceIn(0.5f, 2.5f),
            skipBackwardSeconds = prefs[Keys.SkipBackwardKey] ?: 10,
            skipForwardSeconds = prefs[Keys.SkipForwardKey] ?: 30,
            autoDownloadSaved = prefs[Keys.AutoDownloadSavedKey] ?: false,
            podcastLayoutMode = if (prefs[Keys.PodcastLayoutModeKey] == "list") {
                PodcastLayoutMode.List
            } else {
                PodcastLayoutMode.Grid
            },
            recentSearches = recent,
            lastEpisodeId = prefs[Keys.LastEpisodeIdKey],
            defaultMusicFolderUri = prefs[Keys.DefaultMusicFolderUriKey],
            defaultMusicFolderName = prefs[Keys.DefaultMusicFolderNameKey],
            autoLibraryRefresh = prefs[Keys.AutoLibraryRefreshKey] ?: true,
            includeSubfolders = prefs[Keys.IncludeSubfoldersKey] ?: true,
            folderViewMode = prefs[Keys.FolderViewModeKey]?.let { name ->
                runCatching { FolderViewMode.valueOf(name) }.getOrNull()
            } ?: FolderViewMode.Hierarchical,
            folderSortOption = prefs[Keys.FolderSortOptionKey]?.let { name ->
                runCatching { FolderSortOption.valueOf(name) }.getOrNull()
            } ?: FolderSortOption.Name,
            songSortOption = prefs[Keys.SongSortOptionKey]?.let { name ->
                runCatching { SongSortOption.valueOf(name) }.getOrNull()
            } ?: SongSortOption.Title,
            musicLibraryCategory = prefs[Keys.MusicLibraryCategoryKey]?.let { name ->
                runCatching { MusicLibraryCategory.valueOf(name) }.getOrNull()
            } ?: MusicLibraryCategory.Folders,
            lastFolderTreeUri = prefs[Keys.LastFolderTreeUriKey],
            lastFolderSubpath = prefs[Keys.LastFolderSubpathKey] ?: "",
            artworkResolverVersion = prefs[Keys.ArtworkResolverVersionKey] ?: 0,
            onlineArtworkRepairEnabled = prefs[Keys.OnlineArtworkRepairKey] ?: false,
            preferWifiForArtworkDownloads = prefs[Keys.PreferWifiArtworkKey] ?: true,
            autoSyncLyrics = prefs[Keys.AutoSyncLyricsKey] ?: true,
            autoScrollLyrics = prefs[Keys.AutoScrollLyricsKey] ?: true,
            lyricsDisplayMode = prefs[Keys.LyricsDisplayModeKey] ?: "word",
            lyricsBlurEnabled = prefs[Keys.LyricsBlurEnabledKey] ?: true,
            lyricsAlignment = prefs[Keys.LyricsAlignmentKey] ?: "start",
            preferredTranscriptLanguage = prefs[Keys.PreferredTranscriptLanguageKey] ?: "en",
            captionFontSizeScale = (prefs[Keys.CaptionFontSizeScaleKey] ?: 1.0f).coerceIn(0.75f, 1.5f),
            lyricsSyncOffsetMs = (prefs[Keys.LyricsSyncOffsetMsKey] ?: 0).coerceIn(-15_000, 15_000),
            showApproximateWordSync = prefs[Keys.ShowApproximateWordSyncKey] ?: false,
            showLockScreenLyrics = prefs[Keys.ShowLockScreenLyricsKey] ?: false,
            lockScreenLyricsExpanded = prefs[Keys.LockScreenLyricsExpandedKey] ?: true,
            showMiniPlayerLyrics = prefs[Keys.ShowMiniPlayerLyricsKey] ?: true,
            showLyricsTranslation = prefs[Keys.ShowLyricsTranslationKey] ?: true,
            showLockScreenCaptions = prefs[Keys.ShowLockScreenCaptionsKey] ?: false,
            showTranscriptNotification = prefs[Keys.ShowTranscriptNotificationKey] ?: false,
            hasRequestedNotificationPermission = prefs[Keys.HasRequestedNotificationPermissionKey] ?: false,
            activeSleepTimer = prefs[Keys.ActiveSleepTimerKey] ?: "",
            sleepFadeOutSeconds = (prefs[Keys.SleepFadeOutSecondsKey] ?: 30).coerceIn(0, 120),
            resumePreviousPlayback = prefs[Keys.ResumePreviousPlaybackKey] ?: true,
            favoriteMusicFolders = runCatching { json.decodeFromString<List<FavoriteMusicFolder>>(prefs[Keys.FavoriteMusicFoldersKey] ?: "[]") }.getOrDefault(emptyList()),
            playerSecondaryControls = prefs[Keys.PlayerSecondaryControlsKey]?.let(::parsePlayerSecondaryControls) ?: DefaultPlayerSecondaryControls,
            normalizationEnabled = prefs[Keys.NormalizationEnabledKey] ?: ((prefs[Keys.ReplayGainModeKey] ?: 0) > 0),
            replayGainMode = (prefs[Keys.ReplayGainModeKey] ?: 3).coerceIn(0, 3),
            loudnessNormalizationEnabled = prefs[Keys.LoudnessNormalizationEnabledKey] ?: true,
            targetLoudnessLufs = (prefs[Keys.TargetLoudnessLufsKey] ?: -14.0f).coerceIn(-24.0f, -9.0f),
            targetPodcastLoudnessLufs = (prefs[Keys.TargetPodcastLoudnessLufsKey] ?: -16.0f).coerceIn(-24.0f, -11.0f),
            truePeakCeilingDb = (prefs[Keys.TruePeakCeilingDbKey] ?: -1.0f).coerceIn(-6.0f, -0.1f),
            normalizationPreventClipping = prefs[Keys.NormalizationPreventClippingKey] ?: true,
            normalizationPreampDb = (prefs[Keys.NormalizationPreampDbKey] ?: 0.0f).coerceIn(-12.0f, 12.0f),
            normalizationMaxGainDb = (prefs[Keys.NormalizationMaxGainDbKey] ?: 12.0f).coerceIn(3.0f, 18.0f),
            voiceEnhancementEnabled = prefs[Keys.VoiceEnhancementEnabledKey] ?: false,
            voiceEnhancementAutoForPodcasts = prefs[Keys.VoiceEnhancementAutoForPodcastsKey] ?: true,
            voiceEnhancementPresetId = prefs[Keys.VoiceEnhancementPresetIdKey] ?: "clear_speech",
            voiceRumbleCutoffHz = (prefs[Keys.VoiceRumbleCutoffHzKey] ?: 85.0f).coerceIn(40.0f, 160.0f),
            voiceMudCutDb = (prefs[Keys.VoiceMudCutDbKey] ?: -2.2f).coerceIn(-8.0f, 0.0f),
            voiceClarityGainDb = (prefs[Keys.VoiceClarityGainDbKey] ?: 2.8f).coerceIn(-3.0f, 9.0f),
            voicePresenceGainDb = (prefs[Keys.VoicePresenceGainDbKey] ?: 3.2f).coerceIn(-3.0f, 9.0f),
            voiceAirGainDb = (prefs[Keys.VoiceAirGainDbKey] ?: 1.5f).coerceIn(-3.0f, 6.0f),
            voiceDeEsserAmount = (prefs[Keys.VoiceDeEsserAmountKey] ?: 0.35f).coerceIn(0.0f, 1.0f),
            voiceCompressionAmount = (prefs[Keys.VoiceCompressionAmountKey] ?: 0.40f).coerceIn(0.0f, 1.0f),
            voiceMakeupGainDb = (prefs[Keys.VoiceMakeupGainDbKey] ?: 2.0f).coerceIn(0.0f, 9.0f),
            voiceLimiterCeilingDb = (prefs[Keys.VoiceLimiterCeilingDbKey] ?: -1.0f).coerceIn(-6.0f, -0.1f),
            activeQueueDomain = prefs[Keys.ActiveQueueDomainKey]?.takeIf { it == "PODCAST" || it == "MUSIC" } ?: "MUSIC",
            lastMusicEpisodeId = prefs[Keys.LastMusicEpisodeIdKey],
            lastPodcastEpisodeId = prefs[Keys.LastPodcastEpisodeIdKey],
            musicPlaybackSpeed = (prefs[Keys.MusicPlaybackSpeedKey] ?: 1.0f).coerceIn(0.5f, 2.5f),
            podcastPlaybackSpeed = (prefs[Keys.PodcastPlaybackSpeedKey] ?: (prefs[Keys.DefaultSpeedKey] ?: 1.0f)).coerceIn(0.5f, 2.5f),
            transcriptSearchHistory = runCatching {
                json.decodeFromString<List<String>>(prefs[Keys.TranscriptSearchHistoryKey] ?: "[]")
            }.getOrDefault(emptyList()),
            audioProcessingMode = prefs[Keys.AudioProcessingModeKey] ?: "standard",
            shakeSkipSensitivity = (prefs[Keys.ShakeSkipSensitivityKey] ?: 0).coerceIn(0, 3),
            optionalHomeCategory = prefs[Keys.OptionalHomeCategoryKey] ?: "",
            removePlayedFromQueue = prefs[Keys.RemovePlayedQueueKey] ?: false,
            playbackFadeDurationMs = (prefs[Keys.PlaybackFadeDurationKey] ?: 0).coerceIn(0, 3000),
            crossfadeDurationMs = (prefs[Keys.CrossfadeDurationKey] ?: 0).coerceIn(0, 6000),
            gaplessPlayback = prefs[Keys.GaplessPlaybackKey] ?: true,
            pauseOnHeadphoneDisconnect = prefs[Keys.PauseOnHeadphoneDisconnectKey] ?: true,
            bluetoothMediaControls = prefs[Keys.BluetoothMediaControlsKey] ?: true,
            autoResumeOnBluetoothReconnect = prefs[Keys.AutoResumeBluetoothKey] ?: false,
            autoStartLiveCaptions = prefs[Keys.AutoStartLiveCaptionsKey] ?: true,
            saveCaptionHistory = prefs[Keys.SaveCaptionHistoryKey] ?: true,
            asrEngineId = prefs[Keys.AsrEngineIdKey] ?: "google_cloud",
            asrLanguageCode = prefs[Keys.AsrLanguageCodeKey] ?: "en-US",
            asrBackendUrl = prefs[Keys.AsrBackendUrlKey] ?: "",
            eqEnabled = prefs[Keys.EqEnabledKey] ?: false,
            eqPresetId = prefs[Keys.EqPresetIdKey] ?: "flat",
            eqBandLevelsCsv = prefs[Keys.EqBandLevelsCsvKey] ?: "",
            eqParametricBandsJson = prefs[Keys.EqParametricBandsJsonKey] ?: "",
            eqPreampDb = (prefs[Keys.EqPreampDbKey] ?: 0f).coerceIn(-24f, 6f),
            eqAutoClippingProtection = prefs[Keys.EqAutoClippingProtectionKey] ?: true,
            eqLimiterEnabled = prefs[Keys.EqLimiterEnabledKey] ?: true,
            eqBassBoostStrength = (prefs[Keys.EqBassBoostStrengthKey] ?: 0).coerceIn(0, 1000),
            eqVirtualizerStrength = (prefs[Keys.EqVirtualizerStrengthKey] ?: 0).coerceIn(0, 1000),
            eqBalance = (prefs[Keys.EqBalanceKey] ?: 0f).coerceIn(-1f, 1f),
            eqMonoAudio = prefs[Keys.EqMonoAudioKey] ?: false,
            autoEqProfileId = prefs[Keys.AutoEqProfileIdKey] ?: "",
            autoEqAutoSwitchByDevice = prefs[Keys.AutoEqAutoSwitchKey] ?: true,
            autoEqDeviceMappingsJson = prefs[Keys.AutoEqDeviceMappingsJsonKey] ?: "{}",
        )
    }

    suspend fun toggleFavoriteMusicFolder(folder: FavoriteMusicFolder) {
        context.podcastyDataStore.edit { prefs ->
            val previous = runCatching { json.decodeFromString<List<FavoriteMusicFolder>>(prefs[Keys.FavoriteMusicFoldersKey] ?: "[]") }.getOrDefault(emptyList())
            val found = previous.any { it.treeUri == folder.treeUri && it.relativePath == folder.relativePath }
            val next = if (found) previous.filterNot { it.treeUri == folder.treeUri && it.relativePath == folder.relativePath } else (previous + folder).take(100)
            prefs[Keys.FavoriteMusicFoldersKey] = json.encodeToString(next)
        }
    }

    suspend fun setPlayerSecondaryControls(value: List<String>) {
        context.podcastyDataStore.edit { it[Keys.PlayerSecondaryControlsKey] = value.filter { action -> action in DefaultPlayerSecondaryControls }.distinct().joinToString(",") }
    }

    suspend fun setReplayGainMode(value: Int) {
        val clamped = value.coerceIn(0, 3)
        context.podcastyDataStore.edit { prefs ->
            prefs[Keys.ReplayGainModeKey] = clamped
            if (clamped > 0 && prefs[Keys.NormalizationEnabledKey] == null) {
                prefs[Keys.NormalizationEnabledKey] = true
            }
        }
    }

    suspend fun setNormalizationEnabled(enabled: Boolean) {
        context.podcastyDataStore.edit { prefs ->
            prefs[Keys.NormalizationEnabledKey] = enabled
            if (enabled && (prefs[Keys.ReplayGainModeKey] ?: 0) == 0) {
                prefs[Keys.ReplayGainModeKey] = 3 // Smart default
            }
        }
    }

    suspend fun setLoudnessNormalizationEnabled(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.LoudnessNormalizationEnabledKey] = enabled }
    }

    suspend fun setTargetLoudnessLufs(lufs: Float) {
        context.podcastyDataStore.edit { it[Keys.TargetLoudnessLufsKey] = lufs.coerceIn(-24.0f, -9.0f) }
    }

    suspend fun setTargetPodcastLoudnessLufs(lufs: Float) {
        context.podcastyDataStore.edit { it[Keys.TargetPodcastLoudnessLufsKey] = lufs.coerceIn(-24.0f, -11.0f) }
    }

    suspend fun setTruePeakCeilingDb(ceilingDb: Float) {
        context.podcastyDataStore.edit { it[Keys.TruePeakCeilingDbKey] = ceilingDb.coerceIn(-6.0f, -0.1f) }
    }

    suspend fun setNormalizationPreventClipping(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.NormalizationPreventClippingKey] = enabled }
    }

    suspend fun setNormalizationPreampDb(preampDb: Float) {
        context.podcastyDataStore.edit { it[Keys.NormalizationPreampDbKey] = preampDb.coerceIn(-12.0f, 12.0f) }
    }

    suspend fun setNormalizationMaxGainDb(maxGainDb: Float) {
        context.podcastyDataStore.edit { it[Keys.NormalizationMaxGainDbKey] = maxGainDb.coerceIn(3.0f, 18.0f) }
    }

    suspend fun setVoiceEnhancementEnabled(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.VoiceEnhancementEnabledKey] = enabled }
    }

    suspend fun setVoiceEnhancementAutoForPodcasts(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.VoiceEnhancementAutoForPodcastsKey] = enabled }
    }

    suspend fun saveVoiceEnhancementConfig(
        presetId: String,
        rumbleCutoffHz: Float,
        mudCutDb: Float,
        clarityGainDb: Float,
        presenceGainDb: Float,
        airGainDb: Float,
        deEsserAmount: Float,
        compressionAmount: Float,
        makeupGainDb: Float,
        limiterCeilingDb: Float = -1.0f,
    ) {
        context.podcastyDataStore.edit { prefs ->
            prefs[Keys.VoiceEnhancementPresetIdKey] = presetId
            prefs[Keys.VoiceRumbleCutoffHzKey] = rumbleCutoffHz.coerceIn(40.0f, 160.0f)
            prefs[Keys.VoiceMudCutDbKey] = mudCutDb.coerceIn(-8.0f, 0.0f)
            prefs[Keys.VoiceClarityGainDbKey] = clarityGainDb.coerceIn(-3.0f, 9.0f)
            prefs[Keys.VoicePresenceGainDbKey] = presenceGainDb.coerceIn(-3.0f, 9.0f)
            prefs[Keys.VoiceAirGainDbKey] = airGainDb.coerceIn(-3.0f, 6.0f)
            prefs[Keys.VoiceDeEsserAmountKey] = deEsserAmount.coerceIn(0.0f, 1.0f)
            prefs[Keys.VoiceCompressionAmountKey] = compressionAmount.coerceIn(0.0f, 1.0f)
            prefs[Keys.VoiceMakeupGainDbKey] = makeupGainDb.coerceIn(0.0f, 9.0f)
            prefs[Keys.VoiceLimiterCeilingDbKey] = limiterCeilingDb.coerceIn(-6.0f, -0.1f)
        }
    }

    suspend fun setActiveQueueDomain(domainKey: String) {
        val valid = if (domainKey.equals("PODCAST", ignoreCase = true)) "PODCAST" else "MUSIC"
        context.podcastyDataStore.edit { it[Keys.ActiveQueueDomainKey] = valid }
    }

    suspend fun setLastMusicEpisodeId(episodeId: String?) {
        context.podcastyDataStore.edit { prefs ->
            if (episodeId == null) prefs.remove(Keys.LastMusicEpisodeIdKey)
            else prefs[Keys.LastMusicEpisodeIdKey] = episodeId
        }
    }

    suspend fun setLastPodcastEpisodeId(episodeId: String?) {
        context.podcastyDataStore.edit { prefs ->
            if (episodeId == null) prefs.remove(Keys.LastPodcastEpisodeIdKey)
            else prefs[Keys.LastPodcastEpisodeIdKey] = episodeId
        }
    }

    suspend fun setMusicPlaybackSpeed(speed: Float) {
        context.podcastyDataStore.edit { it[Keys.MusicPlaybackSpeedKey] = speed.coerceIn(0.5f, 2.5f) }
    }

    suspend fun setPodcastPlaybackSpeed(speed: Float) {
        context.podcastyDataStore.edit { it[Keys.PodcastPlaybackSpeedKey] = speed.coerceIn(0.5f, 2.5f) }
    }

    suspend fun addTranscriptSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return
        context.podcastyDataStore.edit { prefs ->
            val current = runCatching {
                json.decodeFromString<List<String>>(prefs[Keys.TranscriptSearchHistoryKey] ?: "[]")
            }.getOrDefault(emptyList())
            val updated = (listOf(trimmed) + current.filterNot { it.equals(trimmed, ignoreCase = true) }).take(10)
            prefs[Keys.TranscriptSearchHistoryKey] = json.encodeToString(updated)
        }
    }

    suspend fun clearTranscriptSearchHistory() {
        context.podcastyDataStore.edit { it[Keys.TranscriptSearchHistoryKey] = "[]" }
    }

    suspend fun setShakeSkipSensitivity(value: Int) {
        context.podcastyDataStore.edit { it[Keys.ShakeSkipSensitivityKey] = value.coerceIn(0, 3) }
    }

    suspend fun setOptionalHomeCategory(value: String) {
        context.podcastyDataStore.edit { it[Keys.OptionalHomeCategoryKey] = value.takeIf { category -> category in setOf("favorites", "most", "never", "longest") } ?: "" }
    }

    suspend fun setRemovePlayedFromQueue(value: Boolean) {
        context.podcastyDataStore.edit { it[Keys.RemovePlayedQueueKey] = value }
    }

    suspend fun setPlaybackFadeDurationMs(value: Int) {
        context.podcastyDataStore.edit { it[Keys.PlaybackFadeDurationKey] = value.coerceIn(0, 3000) }
    }

    suspend fun setActiveSleepTimer(snapshot: String) {
        context.podcastyDataStore.edit { it[Keys.ActiveSleepTimerKey] = snapshot }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.podcastyDataStore.edit { it[Keys.ThemeModeKey] = mode.key }
    }

    suspend fun setReduceTransparency(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ReduceTransparencyKey] = enabled }
    }

    suspend fun setLivingArtworkBackground(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.LivingArtworkKey] = enabled }
    }

    suspend fun setShowSpeedBadge(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ShowSpeedBadgeKey] = enabled }
    }

    suspend fun setKeepScreenOnForTranscript(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.KeepScreenOnTranscriptKey] = enabled }
    }

    suspend fun setDefaultPlaybackSpeed(speed: Float) {
        context.podcastyDataStore.edit { it[Keys.DefaultSpeedKey] = speed.coerceIn(0.5f, 2.5f) }
    }

    suspend fun setSkipBackwardSeconds(seconds: Int) {
        context.podcastyDataStore.edit { it[Keys.SkipBackwardKey] = seconds }
    }

    suspend fun setSkipForwardSeconds(seconds: Int) {
        context.podcastyDataStore.edit { it[Keys.SkipForwardKey] = seconds }
    }

    suspend fun setAutoDownloadSaved(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.AutoDownloadSavedKey] = enabled }
    }

    suspend fun setPodcastLayoutMode(mode: PodcastLayoutMode) {
        context.podcastyDataStore.edit {
            it[Keys.PodcastLayoutModeKey] = if (mode == PodcastLayoutMode.List) "list" else "grid"
        }
    }

    suspend fun setDefaultMusicFolder(uri: String?, displayName: String?) {
        context.podcastyDataStore.edit { prefs ->
            if (uri == null) {
                prefs.remove(Keys.DefaultMusicFolderUriKey)
                prefs.remove(Keys.DefaultMusicFolderNameKey)
            } else {
                prefs[Keys.DefaultMusicFolderUriKey] = uri
                prefs[Keys.DefaultMusicFolderNameKey] = displayName ?: uri
            }
        }
    }

    suspend fun setAutoLibraryRefresh(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.AutoLibraryRefreshKey] = enabled }
    }

    suspend fun setIncludeSubfolders(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.IncludeSubfoldersKey] = enabled }
    }

    suspend fun setFolderViewMode(mode: FolderViewMode) {
        context.podcastyDataStore.edit { it[Keys.FolderViewModeKey] = mode.name }
    }

    suspend fun setFolderSortOption(option: FolderSortOption) {
        context.podcastyDataStore.edit { it[Keys.FolderSortOptionKey] = option.name }
    }

    suspend fun setSongSortOption(option: SongSortOption) {
        context.podcastyDataStore.edit { it[Keys.SongSortOptionKey] = option.name }
    }

    suspend fun setMusicLibraryCategory(category: MusicLibraryCategory) {
        context.podcastyDataStore.edit { it[Keys.MusicLibraryCategoryKey] = category.name }
    }

    suspend fun setLastFolderPosition(treeUri: String?, subpath: String) {
        context.podcastyDataStore.edit { prefs ->
            if (treeUri == null) prefs.remove(Keys.LastFolderTreeUriKey) else prefs[Keys.LastFolderTreeUriKey] = treeUri
            prefs[Keys.LastFolderSubpathKey] = subpath
        }
    }

    suspend fun setArtworkResolverVersion(version: Int) {
        context.podcastyDataStore.edit { it[Keys.ArtworkResolverVersionKey] = version }
    }

    suspend fun setAutoSyncLyrics(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.AutoSyncLyricsKey] = enabled }
    }

    suspend fun setAutoScrollLyrics(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.AutoScrollLyricsKey] = enabled }
    }

    suspend fun setPreferredTranscriptLanguage(lang: String) {
        context.podcastyDataStore.edit { it[Keys.PreferredTranscriptLanguageKey] = lang }
    }

    suspend fun setCaptionFontSizeScale(scale: Float) {
        context.podcastyDataStore.edit { it[Keys.CaptionFontSizeScaleKey] = scale.coerceIn(0.75f, 1.5f) }
    }

    suspend fun setShowLockScreenLyrics(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ShowLockScreenLyricsKey] = enabled }
    }

    suspend fun setLockScreenLyricsExpanded(expanded: Boolean) {
        context.podcastyDataStore.edit { it[Keys.LockScreenLyricsExpandedKey] = expanded }
    }

    suspend fun setShowMiniPlayerLyrics(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ShowMiniPlayerLyricsKey] = enabled }
    }

    suspend fun setShowLyricsTranslation(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ShowLyricsTranslationKey] = enabled }
    }

    suspend fun setShowLockScreenCaptions(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ShowLockScreenCaptionsKey] = enabled }
    }

    suspend fun setShowTranscriptNotification(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ShowTranscriptNotificationKey] = enabled }
    }

    suspend fun markNotificationPermissionRequested() {
        context.podcastyDataStore.edit { it[Keys.HasRequestedNotificationPermissionKey] = true }
    }

    suspend fun setSleepFadeOutSeconds(seconds: Int) {
        context.podcastyDataStore.edit { it[Keys.SleepFadeOutSecondsKey] = seconds.coerceIn(0, 120) }
    }

    suspend fun setResumePreviousPlayback(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ResumePreviousPlaybackKey] = enabled }
    }

    suspend fun setGaplessPlayback(enabled: Boolean) {
        context.podcastyDataStore.edit {
            it[Keys.GaplessPlaybackKey] = enabled
            if (enabled) it[Keys.CrossfadeDurationKey] = 0
        }
    }

    suspend fun setCrossfadeDurationMs(durationMs: Int) {
        val clamped = durationMs.coerceIn(0, 6_000)
        context.podcastyDataStore.edit {
            it[Keys.CrossfadeDurationKey] = clamped
            if (clamped > 0) it[Keys.GaplessPlaybackKey] = false
        }
    }

    suspend fun setPauseOnHeadphoneDisconnect(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.PauseOnHeadphoneDisconnectKey] = enabled }
    }

    suspend fun setBluetoothMediaControls(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.BluetoothMediaControlsKey] = enabled }
    }

    suspend fun setAutoResumeOnBluetoothReconnect(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.AutoResumeBluetoothKey] = enabled }
    }

    suspend fun addRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return
        context.podcastyDataStore.edit { prefs ->
            val current = prefs[Keys.RecentSearchesKey]?.let {
                runCatching { json.decodeFromString<List<String>>(it) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = (listOf(trimmed) + current.filterNot { it.equals(trimmed, ignoreCase = true) }).take(8)
            prefs[Keys.RecentSearchesKey] = json.encodeToString(updated)
        }
    }

    suspend fun removeRecentSearch(query: String) {
        context.podcastyDataStore.edit { prefs ->
            val current = prefs[Keys.RecentSearchesKey]?.let {
                runCatching { json.decodeFromString<List<String>>(it) }.getOrDefault(emptyList())
            }.orEmpty()
            val updated = current.filterNot { it == query }
            prefs[Keys.RecentSearchesKey] = json.encodeToString(updated)
        }
    }

    suspend fun clearRecentSearches() {
        context.podcastyDataStore.edit { prefs ->
            prefs[Keys.RecentSearchesKey] = "[]"
        }
    }

    suspend fun setLastEpisodeId(episodeId: String?) {
        context.podcastyDataStore.edit { prefs ->
            if (episodeId == null) prefs.remove(Keys.LastEpisodeIdKey)
            else prefs[Keys.LastEpisodeIdKey] = episodeId
        }
    }

    suspend fun setAutoStartLiveCaptions(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.AutoStartLiveCaptionsKey] = enabled }
    }

    suspend fun setSaveCaptionHistory(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.SaveCaptionHistoryKey] = enabled }
    }

    suspend fun setAsrEngineId(engineId: String) {
        context.podcastyDataStore.edit { it[Keys.AsrEngineIdKey] = engineId }
    }

    suspend fun setAsrLanguageCode(languageCode: String) {
        context.podcastyDataStore.edit { it[Keys.AsrLanguageCodeKey] = languageCode }
    }

    suspend fun setAsrBackendUrl(url: String) {
        context.podcastyDataStore.edit { it[Keys.AsrBackendUrlKey] = url.trim() }
    }

    suspend fun saveEqualizerState(
        enabled: Boolean,
        presetId: String,
        bandLevelsCsv: String,
        preampDb: Float,
        autoClippingProtection: Boolean,
        bassBoostStrength: Int,
        virtualizerStrength: Int,
        balance: Float,
        monoAudio: Boolean,
        parametricBandsJson: String = "",
        limiterEnabled: Boolean = true,
        autoEqProfileId: String = "",
    ) {
        context.podcastyDataStore.edit { prefs ->
            prefs[Keys.EqEnabledKey] = enabled
            prefs[Keys.EqPresetIdKey] = presetId
            prefs[Keys.EqBandLevelsCsvKey] = bandLevelsCsv
            prefs[Keys.EqPreampDbKey] = preampDb.coerceIn(-24f, 6f)
            prefs[Keys.EqAutoClippingProtectionKey] = autoClippingProtection
            prefs[Keys.EqBassBoostStrengthKey] = bassBoostStrength.coerceIn(0, 1000)
            prefs[Keys.EqVirtualizerStrengthKey] = virtualizerStrength.coerceIn(0, 1000)
            prefs[Keys.EqBalanceKey] = balance.coerceIn(-1f, 1f)
            prefs[Keys.EqMonoAudioKey] = monoAudio
            prefs[Keys.EqParametricBandsJsonKey] = parametricBandsJson
            prefs[Keys.EqLimiterEnabledKey] = limiterEnabled
            prefs[Keys.AutoEqProfileIdKey] = autoEqProfileId
        }
    }

    suspend fun setAnimatedArtworkEnabled(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.AnimatedArtworkKey] = enabled }
    }

    suspend fun setPlayerBackgroundMode(mode: String) {
        val valid = mode.takeIf { it in setOf("original", "dynamic", "animated", "immersive_blur") } ?: "immersive_blur"
        context.podcastyDataStore.edit { it[Keys.PlayerBackgroundModeKey] = valid }
    }

    suspend fun setBackgroundBlurIntensity(value: Float) {
        context.podcastyDataStore.edit { it[Keys.BackgroundBlurIntensityKey] = value.coerceIn(0.3f, 1.8f) }
    }

    suspend fun setBackgroundBrightness(value: Float) {
        context.podcastyDataStore.edit { it[Keys.BackgroundBrightnessKey] = value.coerceIn(0.5f, 1.5f) }
    }

    suspend fun setBackgroundMotionIntensity(value: Float) {
        context.podcastyDataStore.edit { it[Keys.BackgroundMotionIntensityKey] = value.coerceIn(0.0f, 1.8f) }
    }

    suspend fun setBackgroundSaturation(value: Float) {
        context.podcastyDataStore.edit { it[Keys.BackgroundSaturationKey] = value.coerceIn(0.5f, 1.8f) }
    }

    suspend fun resetBackgroundAppearance() {
        context.podcastyDataStore.edit { prefs ->
            prefs[Keys.AnimatedArtworkKey] = true
            prefs[Keys.LivingArtworkKey] = true
            prefs[Keys.PlayerBackgroundModeKey] = "immersive_blur"
            prefs[Keys.BackgroundBlurIntensityKey] = 1.0f
            prefs[Keys.BackgroundBrightnessKey] = 1.0f
            prefs[Keys.BackgroundMotionIntensityKey] = 1.0f
            prefs[Keys.BackgroundSaturationKey] = 1.15f
        }
    }

    suspend fun setLyricsDisplayMode(mode: String) {
        val valid = if (mode == "line") "line" else "word"
        context.podcastyDataStore.edit { it[Keys.LyricsDisplayModeKey] = valid }
    }

    suspend fun setLyricsBlurEnabled(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.LyricsBlurEnabledKey] = enabled }
    }

    suspend fun setLyricsAlignment(alignment: String) {
        val valid = alignment.takeIf { it in setOf("start", "center", "end") } ?: "start"
        context.podcastyDataStore.edit { it[Keys.LyricsAlignmentKey] = valid }
    }

    suspend fun resetLyricsAppearance() {
        context.podcastyDataStore.edit { prefs ->
            prefs[Keys.LyricsDisplayModeKey] = "word"
            prefs[Keys.LyricsBlurEnabledKey] = true
            prefs[Keys.AutoScrollLyricsKey] = true
            prefs[Keys.AutoSyncLyricsKey] = true
            prefs[Keys.CaptionFontSizeScaleKey] = 1.0f
            prefs[Keys.LyricsAlignmentKey] = "start"
            prefs[Keys.LyricsSyncOffsetMsKey] = 0
            prefs[Keys.ShowApproximateWordSyncKey] = false
        }
    }

    suspend fun setOnlineArtworkRepairEnabled(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.OnlineArtworkRepairKey] = enabled }
    }

    suspend fun setPreferWifiForArtworkDownloads(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.PreferWifiArtworkKey] = enabled }
    }

    suspend fun setLyricsSyncOffsetMs(offsetMs: Int) {
        context.podcastyDataStore.edit { it[Keys.LyricsSyncOffsetMsKey] = offsetMs.coerceIn(-10_000, 10_000) }
    }

    suspend fun setShowApproximateWordSync(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.ShowApproximateWordSyncKey] = enabled }
    }

    suspend fun setAudioProcessingMode(modeId: String) {
        context.podcastyDataStore.edit { it[Keys.AudioProcessingModeKey] = modeId }
    }

    suspend fun setAutoEqProfileId(profileId: String) {
        context.podcastyDataStore.edit { it[Keys.AutoEqProfileIdKey] = profileId }
    }

    suspend fun setAutoEqAutoSwitchByDevice(enabled: Boolean) {
        context.podcastyDataStore.edit { it[Keys.AutoEqAutoSwitchKey] = enabled }
    }

    suspend fun setAutoEqDeviceMappingsJson(mappingsJson: String) {
        context.podcastyDataStore.edit { it[Keys.AutoEqDeviceMappingsJsonKey] = mappingsJson }
    }
}
