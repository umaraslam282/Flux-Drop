# Horizon Download Manager

Horizon Download Manager for Android is built with Kotlin, Jetpack Compose (Material 3), a live Chromium WebView YouTube solver, bundled `yt-dlp` and `FFmpeg`, and a native Instagram extraction engine. It supports floating share-sheet overlays, full Instagram profile syncing without duplicates, YouTube playlist downloads (video or audio), and zero-permission MediaStore saving for Android 10 through Android 16+.

## Features

- **Share Sheet Quick Overlay**: Share links from YouTube, Instagram, TikTok, X, Reddit, Vimeo, or any browser directly to **Download with Horizon** for a floating quality and format picker.
- **yt-dlp + FFmpeg Pipeline**: Automatically merges separate high-resolution video and audio streams into `MP4`, `MKV`, `WebM`, or `MOV`, or converts audio into `MP3`, `M4A`, `Opus`, `FLAC`, or `WAV` with cover art, metadata tags, subtitles, chapters, SponsorBlock, and clip trimming.
- **Native Instagram Engine with Automatic Fallback**:
  - Downloads single Reels, Posts, and all slides of multi-slide Carousels (photos and videos).
  - Syncs entire Instagram profiles (`instagram.com/<username>/` or `@username`) across Posts, Carousels, and the Reels tab in a single pass.
  - Deduplicates every item in Room so cross-posted Reels and repeat syncs never download anything twice.
  - Automatically falls back to `yt-dlp` if an Instagram endpoint changes or fails.
- **YouTube Playlist Sync**: Download whole playlists as Video or Audio with subtitles, chapters, cover art, and metadata, skipping already-downloaded tracks and continuing past unavailable videos.
- **Saved History Tab**: Browse every individually saved video, audio track, and photo with one-tap **Open**, **Share**, and **Re-Sync New Only** for synced profiles and playlists.
- **Cookie Manager**: Full-screen in-app sign-in with automatic session detection, plus Netscape `cookies.txt` import or paste for age-restricted or login-walled media.
- **Mobile Safeguards**: Scoped CPU `WakeLock` during active downloads and FFmpeg merges, Wi-Fi Only mode, 150 MB low-storage guard, and launch-time upstream version checks for `yt-dlp` and `gallery-dl`.

## Tech Stack

- **Language & UI**: Kotlin, Jetpack Compose, Material Design 3, Navigation Compose, Coil
- **Media Engines**: `youtubedl-android` (`0.18.1`) with bundled Python, `yt-dlp`, and `FFmpeg`, plus native `InstagramEngine`
- **Storage & State**: Room (SQLite deduplication ledger and transfer records), Jetpack DataStore Preferences, Kotlin Coroutines & `StateFlow`
- **Android Compatibility**: `minSdk 24` (Android 7.0), `targetSdk 36` (Android 16+), zero-permission `MediaStore` publishing on Android 10+

## Building from Source

### Requirements
- JDK 17 or newer
- Android SDK (API 36)

### Command Line
```bash
# Decode debug keystore if not already present
base64 -d debug.keystore.base64 > debug.keystore

# Build the debug APK
./gradlew :app:assembleDebug
```

The compiled APK is output to `app/build/outputs/apk/debug/app-debug.apk`.

## License

For personal archival and educational use. Please respect the terms of service and copyright policies of the platforms you access.
