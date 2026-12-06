# Podcasty

**Podcasty** is a modern, offline-first Android music and podcast player built on AndroidX Media3 (ExoPlayer) and Jetpack Compose. Designed for audiophile playback and intelligent podcast listening, it combines real-time audio DSP, ReplayGain & EBU R128 loudness normalization, separate Music and Podcast queues, spoken-word transcript search, timestamped bookmarks and notes, and immersive dynamic artwork in a smooth 60/90/120 Hz interface.

**Latest Release:** `v1.1` (`versionCode 3`) — [Download from GitHub Releases](https://github.com/imleorathu/Podcasty/releases/tag/v1.1)

## Key Features

- **ReplayGain & Intelligent Loudness Normalization**: Automatic Track/Album Gain and Peak detection across MP3, FLAC, OGG, M4A, Opus (`R128_*`), and `iTunNORM`, Smart Mode, and real-time EBU R128 integrated loudness metering with True Peak clipping prevention.
- **Professional Voice Enhancement DSP**: Zero-allocation 8-stage spoken-word DSP (rumble high-pass, clarity & presence, dynamic de-esser, soft-knee speech DRC, True-Peak limiter) with 6 built-in presets, custom user profiles, and optional podcast-only auto-activation.
- **Audiophile Equalizer & Pipeline Diagnostics**: Parametric biquad EQ, AutoEQ headphone profiles, bit-transparent bypass mode, and live Audio Pipeline Diagnostics.
- **Separate Music Queue & Podcast Queue**: Independent Music and Podcast queues sharing a single Media3 `ExoPlayer` / `MediaSession`, preserving each domain's queue order, playback position, shuffle/repeat state, and playback speed.
- **Search Specific Words Inside Podcast Episodes**: Local SQLite FTS4 full-text transcript search across a single episode or all episodes with match counts, highlighted snippets, and one-tap seek to the exact spoken timestamp.
- **Bookmarks, Timestamped Notes, Highlights & A–B Repeat**: Millisecond-precision bookmarks with progress-bar markers, timestamped notes, transcript quote highlights, Highlight Collections, export, and A–B Repeat looping.
- **Immersive Dynamic Artwork & Synced Lyrics**: Animated living album artwork background, dynamic palette extraction, word-by-word and line-by-line synced lyrics/transcripts, and background/lock-screen media controls.
- **Smart Library & Podcast Importing**: Dedicated Podcasts section, Albums grid, Folders browser with embedded artwork, YouTube/RSS podcast importing, and non-destructive Room v11 database migrations.

## Android Requirements

- **Minimum Android Version:** Android 12 (`minSdk = 31`)
- **Compile / Target SDK:** API 37 (`compileSdk = 37`, `targetSdk = 37`)
- **Build Environment:** JDK 21 (e.g., Android Studio JBR)

## Installation (Pre-built Release)

1. Download `Podcasty-v1.1-release.apk` and `Podcasty-v1.1-release.apk.sha256` from [GitHub Releases](https://github.com/imleorathu/Podcasty/releases).
2. Verify the SHA-256 checksum:
   ```bash
   shasum -a 256 -c Podcasty-v1.1-release.apk.sha256
   ```
3. Install the signed APK on your Android 12+ device.

## Building & Release Signing

Debug build and unit tests:

```bash
./gradlew testDebugUnitTest lintRelease
./gradlew assembleDebug
```

Signed production APK and Android App Bundle (`.aab`) — provide release signing credentials via environment variables or gitignored `local.properties` (never commit keystores or passwords):

```properties
PODCASTY_RELEASE_STORE_FILE=/path/to/podcasty-release.jks
PODCASTY_RELEASE_STORE_PASSWORD=<store-password>
PODCASTY_RELEASE_KEY_ALIAS=<key-alias>
PODCASTY_RELEASE_KEY_PASSWORD=<key-password>
```

Then run:

```bash
./gradlew assembleRelease bundleRelease
```

## Author & Links

© 2026 **Aanantharasa Rathursikan** — Licensed under **GNU GPL v3.0**

- [GitHub](https://github.com/imleorathu)
- [LinkedIn](https://www.linkedin.com/in/anantharasa-rathursikan-178591392/)
- [Instagram](https://www.instagram.com/imleorathu/)
- [Facebook](https://www.facebook.com/leo.rathu)
