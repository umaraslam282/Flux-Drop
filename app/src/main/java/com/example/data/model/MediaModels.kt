package com.example.data.model

sealed interface EngineState {
    data object Uninitialized : EngineState
    data object Initializing : EngineState
    data class Ready(
        val ytDlpVersion: String,
        val ffmpegReady: Boolean
    ) : EngineState
    data class Error(val message: String) : EngineState
}

enum class DownloadMode(val label: String) {
    VIDEO("Video"),
    AUDIO("Audio"),
    CUSTOM_STREAMS("Streams")
}

enum class VideoQualityPreset(val label: String, val shortLabel: String, val maxHeight: Int?) {
    BEST("Best Available", "Best", null),
    UHD_4K("4K Ultra HD", "2160p", 2160),
    QHD_1440("2K Quad HD", "1440p", 1440),
    FHD_1080("Full HD", "1080p", 1080),
    HD_720("HD Ready", "720p", 720),
    SD_480("Standard", "480p", 480),
    LOW_360("Compact", "360p", 360),
    LOW_240("Data Saver", "240p", 240)
}

enum class VideoContainer(val ext: String, val label: String, val mimeType: String, val description: String) {
    MP4("mp4", "MP4", "video/mp4", "Universal compatibility"),
    MKV("mkv", "MKV", "video/x-matroska", "Lossless stream mux"),
    WEBM("webm", "WebM", "video/webm", "VP9 / AV1 web format"),
    MOV("mov", "MOV", "video/quicktime", "Editor & Apple friendly")
}

enum class AudioFormatPreset(val ext: String, val label: String, val mimeType: String, val description: String) {
    MP3("mp3", "MP3", "audio/mpeg", "Universal audio"),
    M4A("m4a", "M4A", "audio/mp4", "High-efficiency AAC"),
    OPUS("opus", "Opus", "audio/opus", "Modern low-size HQ"),
    FLAC("flac", "FLAC", "audio/flac", "Lossless studio"),
    WAV("wav", "WAV", "audio/wav", "Uncompressed PCM")
}

enum class AudioQualityPreset(val ytDlpArg: String, val label: String) {
    BEST("0", "Best"),
    HIGH_320("320K", "320 kbps"),
    STANDARD_192("192K", "192 kbps"),
    COMPACT_128("128K", "128 kbps")
}

enum class ThemeMode(val label: String) {
    DARK("Obsidian Dark"),
    LIGHT("Alabaster Light"),
    SYSTEM("System")
}

enum class YouTubeClientOverride(val label: String, val extractorArg: String?) {
    AUTO("Auto Fallback", null),
    ANDROID_VR("Android VR", "youtube:player_client=android_vr,web_embedded"),
    TV("TV Client", "youtube:player_client=tv,android_sdkless"),
    MWEB("Mobile Web", "youtube:player_client=mweb"),
    WEB_SAFARI("Web Safari", "youtube:player_client=web_safari")
}

enum class DownloadStatus(val label: String) {
    QUEUED("Queued"),
    FETCHING_INFO("Inspecting"),
    DOWNLOADING("Downloading"),
    MERGING_FFMPEG("FFmpeg Merging"),
    SAVING("Saving"),
    COMPLETED("Saved"),
    FAILED("Failed"),
    CANCELLED("Cancelled");

    val isActive: Boolean
        get() = this == QUEUED || this == FETCHING_INFO || this == DOWNLOADING ||
            this == MERGING_FFMPEG || this == SAVING
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    VIDEO("Video"),
    AUDIO("Audio"),
    ACTIVE("Active"),
    FAILED("Failed")
}

data class CookieStatus(
    val hasCookies: Boolean = false,
    val entryCount: Int = 0,
    val domains: List<String> = emptyList(),
    val updatedAt: Long? = null
)

data class MediaStreamOption(
    val formatId: String,
    val ext: String,
    val resolutionLabel: String,
    val height: Int,
    val fps: Int,
    val vcodec: String,
    val acodec: String,
    val tbrKbps: Double,
    val fileSizeBytes: Long,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val formatNote: String
)

data class InspectedMedia(
    val url: String,
    val title: String,
    val uploader: String,
    val platform: String,
    val durationSeconds: Long,
    val thumbnailUrl: String?,
    val viewCount: Long?,
    val extractorKey: String,
    val videoStreams: List<MediaStreamOption>,
    val audioStreams: List<MediaStreamOption>,
    val combinedStreams: List<MediaStreamOption>,
    val availableHeights: List<Int>
)

data class DownloadRequestConfig(
    val url: String,
    val inspectedMedia: InspectedMedia? = null,
    val mode: DownloadMode = DownloadMode.VIDEO,
    val videoQuality: VideoQualityPreset = VideoQualityPreset.FHD_1080,
    val container: VideoContainer = VideoContainer.MP4,
    val audioFormat: AudioFormatPreset = AudioFormatPreset.MP3,
    val audioQuality: AudioQualityPreset = AudioQualityPreset.BEST,
    val selectedVideoFormatId: String? = null,
    val selectedAudioFormatId: String? = null,
    val embedThumbnail: Boolean = true,
    val embedMetadata: Boolean = true,
    val embedSubtitles: Boolean = false,
    val embedChapters: Boolean = true,
    val sponsorBlock: Boolean = false,
    val downloadWholePlaylist: Boolean = false,
    val trimStart: String = "",
    val trimEnd: String = ""
)

data class PlaylistVideoEntry(
    val videoId: String,
    val title: String,
    val url: String,
    val durationSeconds: Long = 0L,
    val thumbnailUrl: String? = null
)

data class InspectedPlaylist(
    val playlistId: String,
    val title: String,
    val uploader: String,
    val entries: List<PlaylistVideoEntry>
)

data class EngineUpdateStatus(
    val bundledYtDlp: String = "",
    val latestYtDlp: String? = null,
    val latestGalleryDl: String? = null,
    val hasNewerUpstream: Boolean = false,
    val summaryMessage: String? = null
)

data class UserSettings(
    val defaultMode: DownloadMode = DownloadMode.VIDEO,
    val defaultVideoQuality: VideoQualityPreset = VideoQualityPreset.FHD_1080,
    val defaultContainer: VideoContainer = VideoContainer.MP4,
    val defaultAudioFormat: AudioFormatPreset = AudioFormatPreset.MP3,
    val defaultAudioQuality: AudioQualityPreset = AudioQualityPreset.BEST,
    val embedThumbnail: Boolean = true,
    val embedMetadata: Boolean = true,
    val embedSubtitles: Boolean = false,
    val sponsorBlock: Boolean = false,
    val useCookies: Boolean = true,
    val instantShareDownload: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val wifiOnlyDownloads: Boolean = false,
    val autoCheckUpdatesOnLaunch: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColor: Boolean = false,
    val youtubeClientOverride: YouTubeClientOverride = YouTubeClientOverride.AUTO,
    val customExtractorArgs: String = ""
)

data class DownloadProgressUpdate(
    val status: DownloadStatus,
    val progress: Float,
    val etaSeconds: Long,
    val statusDetail: String,
    val logLine: String?,
    val usedFfmpegMerge: Boolean = false
)

data class DownloadExecutionResult(
    val outputFile: java.io.File,
    val fileName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val usedFfmpegMerge: Boolean,
    val fullLog: String
)
