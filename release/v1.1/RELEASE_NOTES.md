# Podcasty v1.1 – Release Notes

**Release Version:** 1.1 (`versionCode 3`)  
**Platform:** Android 12+ (`minSdk 31`, `targetSdk 37`)  
**Package Name:** `com.podcasty.app`  
**Author:** Aanantharasa Rathursikan  
**License:** GNU GPL v3.0  

---

## Overview

**Podcasty v1.1** is a major production upgrade transforming Podcasty into a high-performance, audiophile-focused music and intelligent podcast player while preserving its calm, tactile UI, offline-first architecture, and smooth 60/90/120 Hz rendering.

---

## New Features

### ReplayGain & Intelligent Loudness Normalization
- Full **ReplayGain** metadata detection across MP3, FLAC, OGG, M4A, Opus (`R128_TRACK_GAIN` / `R128_ALBUM_GAIN`), and Apple `iTunNORM`.
- **Smart Mode**: Applies Album Gain during sequential same-album playback, Track Gain for individual/shuffled tracks, and falls back to cached EBU R128 loudness analysis when ReplayGain tags are absent.
- Real-time **EBU R128–compatible loudness metering** (K-weighted integrated LUFS and inter-sample True Peak estimation) with configurable Music (`-14.0 LUFS`) and Podcast (`-16.0 LUFS`) targets, True Peak ceiling (`-1.0 dBTP`), pre-amplification, maximum positive gain, and clipping prevention.
- Unified single-stage normalization pipeline that never double-applies ReplayGain and loudness normalization.

### Professional Voice Enhancement DSP
- Real-time, zero-allocation 8-stage spoken-word DSP chain:
  1. Low-frequency rumble high-pass filter
  2. Low-mid mud reduction
  3. Speech clarity & vocal presence enhancement
  4. Dynamic de-esser (sibilance control)
  5. Speech Dynamic Range Leveler (soft-knee DRC with noise-floor gate)
  6. True-Peak soft-knee limiter
- **6 built-in presets**: *Natural Voice*, *Clear Speech*, *Podcast Studio*, *Deep Voice*, *Dialogue Boost*, and *Night Listening*, plus custom saveable user profiles.
- **Auto-Activate for Podcasts Only**: Automatically engages voice enhancement for podcast episodes while keeping music untouched and bit-transparent.

### Separate Music Queue & Podcast Queue
- Independent **Music Queue** and **Podcast Queue** domains sharing the single authoritative AndroidX Media3 `ExoPlayer` and `MediaSession`.
- Preserves each domain's queue order, current track/episode, playback position, shuffle/repeat mode, and independent playback speed across switches and app restarts.
- One-tap **Music Queue / Podcast Queue** switcher directly inside the Full-Screen Player queue panel and Multi-Queue Manager.

### Search Specific Words Inside Podcast Episodes
- Local SQLite **FTS4** full-text search across the current episode (**Search Inside Episode**) or across all indexed episodes (**Search All Episodes**).
- Displays match counts, highlighted spoken-word snippets, and exact timestamps (`MM:SS` / `HH:MM:SS`).
- Tapping any search result jumps directly to the spoken timestamp, opens the synchronized transcript viewer, and highlights the matched phrase.

### Bookmarks, Timestamped Notes, Quote Highlights & A–B Repeat
- Millisecond-precision timestamp **Bookmarks** with optional progress-bar markers, titles, tags, and colors.
- **Timestamped Notes**, selectable **Transcript Quote Highlights**, **Highlight Collections**, and Markdown/JSON export.
- **A–B Repeat** looping for focused podcast study or music practice.

### Audiophile Parametric EQ, AutoEQ & Pipeline Diagnostics
- Parametric biquad equalizer and **AutoEQ** headphone compensation profiles.
- Live **Audio Pipeline Diagnostics** showing source codec/decoder, output PCM format, audio route, normalization state, Voice Enhancement status, and EQ bypass status.

---

## Improvements & UI Refinements

- **Immersive Dynamic Artwork & Lyrics**: Calibrated living animated album artwork background, dynamic artwork color palette extraction, word-by-word and line-by-line synced lyrics/transcripts, and dedicated Lyrics & Background Display Options.
- **Updated About Page**: Added Author & Copyright attribution (`Aanantharasa Rathursikan`) and direct links to LinkedIn, Instagram, Facebook, and GitHub.
- **Non-Destructive Room v11 Migration**: Seamless schema upgrade preserving all existing user libraries, queues, playback progress, and settings.

---

## Bug Fixes

- Eliminated duplicate volume normalization gain application between the DSP processor and system dynamics effects.
- Fixed ReplayGain peak headroom clipping prevention in legacy gain calculations.
- Fixed embedded album artwork resolution for local folder tracks and improved lock-screen synced lyrics updates.

---

## Performance & Battery Optimization

- Zero heap allocations inside the real-time `PodcastyAudioDspProcessor` audio loop.
- On-demand, hash-checked transcript FTS4 indexing and cached loudness analysis without continuous background scanning or unnecessary wake locks.
- R8 code shrinking and resource optimization enabled for compact, fast-launching release builds.

---

## Compatibility

- **Minimum Android Version:** Android 12 (API 31)
- **Target Android Version:** Android 17 (API 37)
- **Architectures:** Universal APK & Android App Bundle (`.aab`)

---

## Installation & Verification

1. Download `Podcasty-v1.1-release.apk` and `Podcasty-v1.1-release.apk.sha256` from GitHub Releases.
2. Optionally verify the checksum:
   ```bash
   shasum -a 256 -c Podcasty-v1.1-release.apk.sha256
   ```
3. Install on an Android 12+ device (upgrades cleanly over Podcasty v1.0 while preserving all local data).
