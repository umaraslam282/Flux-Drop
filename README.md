# FluxDrop

FluxDrop is an Android media downloader built with Kotlin, Jetpack Compose (Material 3), bundled `yt-dlp`, `FFmpeg`, and a native Instagram extraction engine. It supports Snaptube-style share-sheet overlays, full Instagram profile syncing without duplicates, YouTube playlist downloads (video or audio), and zero-permission MediaStore saving for Android 10 through Android 16+.

## Features

- **Share Sheet Quick Overlay**: Share any link from YouTube, Instagram, TikTok, X, Reddit, Vimeo, or a browser directly to **Download with FluxDrop** for a floating quality & format picker.
- **yt-dlp + FFmpeg Pipeline**: Automatically merges adaptive video and audio streams into `MP4`, `MKV`, `WebM`, or `MOV`, or extracts/converts audio into `MP3`, `M4A`, `Opus`, `FLAC`, or `WAV` with cover art, metadata tags, subtitles, chapters, SponsorBlock, and clip trimming.
- **Native Instagram Engine + Automatic Fallback**:
  - Downloads single Reels, Posts, and **all slides** of multi-slide Carousels (photos & videos).
  - Syncs entire Instagram profiles (`instagram.com/<username>/` or `@username`) across **Posts**, **Carousels**, and the **Reels** tab in one pass.
  - Deduplicates every item in Room so cross-posted Reels and repeat syncs never download anything twice.
  - Automatically falls back to `yt-dlp` if an Instagram endpoint changes or fails.
- **Full YouTube Playlist Sync**: Download an entire playlist as Video or Audio with subtitles, chapters, cover art, and metadata, skipping already-downloaded tracks and continuing past deleted/private items.
- **Saved History Tab**: Dedicated History view listing every individually saved video, audio track, and photo with 1-tap **Open**, **Share**, and **Re-Sync New Only** for profiles and playlists.
- **One-Time Cookie Manager**: Full-screen IME-friendly browser sign-in with automatic session detection, plus Netscape `cookies.txt` import/paste for age-restricted or login-walled content.
- **Mobile Protections**: Scoped CPU `WakeLock` during active downloads/FFmpeg merges, Wi-Fi Only mode, 150 MB low-storage guard, and launch-time upstream version checks for `yt-dlp` and `gallery-dl`.

## Tech Stack

- **Language & UI**: Kotlin, Jetpack Compose, Material Design 3, Navigation Compose, Coil
- **Media Engines**: `youtubedl-android` (`0.18.1`) with bundled Python + `yt-dlp` + `FFmpeg`, plus native `InstagramEngine`
- **Storage & State**: Room (SQLite deduplication ledger + transfer records), Jetpack DataStore Preferences, Coroutines & `StateFlow`
- **Compatibility**: `minSdk 24` (Android 7.0), optimized for Android 10–16+ (`targetSdk 36`) using zero-permission `MediaStore`

## How to Get the APK

### Option 1: Automatic APK Build via GitHub Actions (No PC Required)
1. Push this project to your GitHub account using the **GitHub** button in AI Studio.
2. Open your new repository on GitHub and go to the **Actions** tab.
3. Click the **Build FluxDrop APK** workflow run (or tap **Run workflow**).
4. Once finished, download **FluxDrop-Debug-APK** from the **Artifacts** section, unzip it, and install the `.apk` on your Android phone.

### Option 2: Build Locally in Android Studio or Command Line
1. Install JDK 17+ and Android SDK (API 36).
2. Decode the debug keystore if `debug.keystore` is not yet present:
   ```bash
   base64 -d debug.keystore.base64 > debug.keystore
   ```
3. Build the debug APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```
4. The APK is generated at:
   ```text
   app/build/outputs/apk/debug/app-debug.apk
   ```

## License

For personal archival and educational use. Respect the terms of service and copyright policies of the platforms you access.
