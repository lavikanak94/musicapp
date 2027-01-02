# Shruti for Android

Native **Kotlin / Jetpack Compose / Media3 ExoPlayer** music player for Android with a GPU-accelerated **OKLab Voronoi mosaic backdrop**, **Liquid Glass** chrome, **word-level karaoke lyrics**, local lossless library playback, and YouTube Music discovery/streaming.

Android companion port of the native desktop player (`mochy-omarchy`), built in the spirit of the open-source [Mochy-Music](https://github.com/realidkroo/Mochy-Music) ecosystem.

---

## Features

- **Liquid Glass & OKLab Mosaic Backdrop**
  - Extracts an 8-patch OKLab palette directly from the active track's cover art ([ArtworkPalette.kt](app/src/main/java/com/mochy/android/ui/theme/ArtworkPalette.kt)) and renders a smooth animated 8-patch OKLab Voronoi mesh using Android **AGSL (`RuntimeShader`)** on API 33+ with a Canvas gradient fallback on API 26–32 ([MeshBackdrop.kt](app/src/main/java/com/mochy/android/ui/glass/MeshBackdrop.kt)).
  - Floating frosted bottom navigation dock with 5 tabs (`Home`, `Search`, `Library`, `Queue`, `Settings`), mini-player bar, and shared-element hero morph into the full-screen Now Playing view.
  - Configurable glass quality (`High`, `Balanced`, `Reduced`), ambient motion (`On`, `Paused`, `Static`), and backdrop readability scrim.

- **Word-Synced Lyrics & Interlude Dots**
  - Supports **word-level TTML**, **enhanced word-level LRC**, **line-synced LRC**, and plain-text lyrics ([LrcParser.kt](app/src/main/java/com/mochy/android/lyrics/LrcParser.kt)), with an **8-tap AGSL `RenderEffect` feathered left-to-right sweep & exterior bloom** on Android 13+ (API 26–32 Compose gradient fallback) ([LyricWordSweep.kt](app/src/main/java/com/mochy/android/ui/components/LyricWordSweep.kt)).
  - Very-top active-line anchor directly beneath the Now Playing header, dual-active overlap retention, fixed reserved `x-bg` slots, left/right duet alignment (`v1`/`v2`), instrumental interlude `•••` dots, bottom controls-zone touch guard, dynamic `AudioDeviceCallback` latency compensation, and persistent per-track timing offset (`±100 ms`).
  - Parallel multi-provider lyrics lookup across **BetterLyrics**, **Unison** (with `If-None-Match` ETag caching), **LyricsPlus**, **BiniLyrics**, **SimpMusic** (with HTTP 429/5xx exponential backoff), and **LRCLIB**, with Cloudflare HTML challenge rejection, socket cancellation on track skip, and SQLite `lyrics_cache` (30-day hit cache, 7-day miss cache) ([LyricsRepository.kt](app/src/main/java/com/mochy/android/lyrics/LyricsRepository.kt)).

- **Local-First Lossless Playback & YouTube Music Integration**
  - Scans device audio via `MediaStore` (automatically filtering short voice notes and call recordings by default, with an optional toggle in Settings), parses raw FLAC `STREAMINFO` headers when `MediaExtractor` omits bit depth/sample rate (preserving `Hi-Res Lossless` for 24-bit/96 kHz files), and supports opening single files via system file picker ([MediaScanner.kt](app/src/main/java/com/mochy/android/data/MediaScanner.kt)).
  - **Local-First Lossless Matching:** When an online result matches a local FLAC, ALAC, or WAV track on your device, Shruti automatically plays the local lossless master instead ([LocalTrackMatcher.kt](app/src/main/java/com/mochy/android/online/LocalTrackMatcher.kt)).
  - **YouTube Music Discovery & Account Sign-In:** Browse Home shelves and playlists, search songs/albums/artists, and optionally sign in locally via in-app WebView (including multi-profile switching; credentials stay on device in local app preferences) ([YouTubeMusicClient.kt](app/src/main/java/com/mochy/android/online/YouTubeMusicClient.kt), [YouTubeAuthManager.kt](app/src/main/java/com/mochy/android/online/YouTubeAuthManager.kt)).
  - **Audio-Only Streaming:** Resolves adaptive Opus/AAC streams via **NewPipeExtractor** (and TVHTML5 Samsung fallback) with HTTP stream pre-verification (un-ranged GET + open-ended `bytes=0-` reading up to 8 KB from byte 0; bounded `bytes=0-65535` slice probe for `C=ANDROID`/`C=IOS` clients) and matching HTTP headers to minimize mid-track `403` errors ([NewPipeStreamResolver.kt](app/src/main/java/com/mochy/android/online/NewPipeStreamResolver.kt)).
  - **Queue + Infinite `Automix (∞)`:** Separate **Up Next** user queue and **Automix (`RDAMVM`)** autoplay recommendations inside Now Playing.

- **Media3 Playback Service & Audio DSP Lab**
  - Background playback and lock-screen/system media controls via `MediaSessionService` + `ExoPlayer` ([MochyPlaybackService.kt](app/src/main/java/com/mochy/android/playback/MochyPlaybackService.kt)).
  - Clickable audio format badge & modal dialog showing honest source specs (e.g. `FLAC • 24-bit / 96 kHz` vs `AAC • 128 kbps`) ([QualityUi.kt](app/src/main/java/com/mochy/android/ui/components/QualityUi.kt)).
  - Built-in Android `Equalizer` presets and `LoudnessEnhancer` boost (`0` to `+10 dB`) attached directly to the ExoPlayer audio session; internal player gain is locked to `100%` so hardware volume keys control output cleanly.

---

## Download & Install

- **Prebuilt APK:** Download the latest `.apk` from [GitHub Releases](https://github.com/lavikanak94/musicapp/releases/latest) (`mochy-android-v0.2.0-debug.apk`) and install it on Android 8.0+ (API 26+).
- **Local build output path:** `app/build/outputs/apk/debug/app-debug.apk`

---

## Requirements

- **Android:** `minSdk 26` (Android 8.0), `targetSdk 36` (Android 16) *(AGSL shaders activate on Android 13 / API 33+, with automatic Canvas fallback on older devices)*
- **Build Tools:** JDK 17, Android SDK (`compileSdk 36`), Gradle Wrapper (`./gradlew` included)

---

## Build, Test & Install

```bash
# Run JVM unit tests
./gradlew :app:testDebugUnitTest --no-daemon

# Build debug APK
./gradlew :app:assembleDebug --no-daemon

# Install / update over ADB while preserving local library & login data
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Output APK path: `app/build/outputs/apk/debug/app-debug.apk`.

---

## Project Structure

```text
app/src/main/java/com/mochy/android/
├── MainActivity.kt               # Edge-to-edge host activity, permissions, SAF audio picker
├── data/                         # Track model, MediaStore scanner, SQLite DB, SettingsStore
├── lyrics/                       # LRC/enhanced-LRC/TTML parser & parallel lyrics repository
├── online/                       # InnerTube client, WebView auth, NewPipeExtractor resolver, matcher
├── playback/                     # Media3 ExoPlayer service, EQ/Loudness DSP bridge, queue logic
└── ui/
    ├── MochyApp.kt               # Shell, Home/Search/Library/Playlist views, hero overlay
    ├── AppNavigation.kt          # 5-tab dock host, BackHandler routing, error toast
    ├── MiniPlayer.kt             # Floating mini-player bar & progress indicator
    ├── NowPlayingScreen.kt       # Artwork/Lyrics/Queue Now Playing stage & auto-fade
    ├── NowPlayingControls.kt     # Scrubber, codec pill, transport row, utility pills
    ├── MochyViewModel.kt         # Playback, queue, Automix, YouTube Music & UI state
    ├── PlaybackRecoveryController.kt # Stream resolution & mid-stream recovery guards
    ├── LyricsCoordinator.kt      # Lyrics fetch, cache clearing & offset persistence
    ├── components/               # WordSweepLyrics (+ LyricEntryRow, LyricWordSweep, InterludeDotsRow), TrackSheets, QualityUi
    ├── glass/                    # LiquidGlassSurface, AppleScrubber, MeshBackdrop (AGSL)
    ├── screens/                  # Liquid Glass Settings & About screen
    └── theme/                    # OKLab ArtworkPaletteExtractor, bundled Inter typography
```

---

## Notes & Privacy

- **Honest quality labels:** Online streams are compressed adaptive audio (Opus/AAC) from YouTube and are never labeled lossless. True lossless badges apply only to verified local lossless files (`FLAC`, `ALAC`, `WAV`).
- **Local-only credentials:** Optional YouTube Music sign-in cookies are stored strictly locally on-device to fetch your personalized Home shelves and playlists.
- **Online lyrics lookup:** When enabled in Settings, Shruti sends track title, artist, album, and duration to public lyrics APIs (`lrclib.net`, BetterLyrics, Unison, LyricsPlus, BiniLyrics, SimpMusic). Can be toggled off in Settings.

---

## License & Credits

Licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE).

Bundled **Inter** fonts (`app/src/main/res/font/inter_*.ttf`) are licensed under the **SIL Open Font License 1.1** — see [licenses/ofl-1.1.txt](licenses/ofl-1.1.txt).

Upstream projects and APIs credited (`mochy-credit`):
- **Mochy Music** by [realidkroo](https://github.com/realidkroo/Mochy-Music) — upstream inspiration & reference (GPL-3.0)
- **NewPipeExtractor** by [TeamNewPipe](https://github.com/TeamNewPipe/NewPipeExtractor)
- **AndroidX Media3 (ExoPlayer)** & **Jetpack Compose**
- **LRCLIB**, **Better Lyrics**, **Unison Lyrics**, **LyricsPlus**, **BiniLyrics**, **SimpMusic**
