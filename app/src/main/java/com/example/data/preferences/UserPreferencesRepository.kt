package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AudioFormatPreset
import com.example.data.model.AudioQualityPreset
import com.example.data.model.DownloadMode
import com.example.data.model.ThemeMode
import com.example.data.model.UserSettings
import com.example.data.model.VideoContainer
import com.example.data.model.VideoQualityPreset
import com.example.data.model.YouTubeClientOverride
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.fluxDropDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "fluxdrop_settings"
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_MODE = stringPreferencesKey("default_download_mode")
        val VIDEO_QUALITY = stringPreferencesKey("default_video_quality")
        val VIDEO_CONTAINER = stringPreferencesKey("default_video_container")
        val AUDIO_FORMAT = stringPreferencesKey("default_audio_format")
        val AUDIO_QUALITY = stringPreferencesKey("default_audio_quality")
        val EMBED_THUMBNAIL = booleanPreferencesKey("embed_thumbnail")
        val EMBED_METADATA = booleanPreferencesKey("embed_metadata")
        val EMBED_SUBTITLES = booleanPreferencesKey("embed_subtitles")
        val SPONSOR_BLOCK = booleanPreferencesKey("sponsor_block")
        val USE_COOKIES = booleanPreferencesKey("use_cookies")
        val INSTANT_SHARE = booleanPreferencesKey("instant_share_download")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only_downloads")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates_on_launch")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val YT_CLIENT_OVERRIDE = stringPreferencesKey("yt_client_override")
        val CUSTOM_EXTRACTOR_ARGS = stringPreferencesKey("custom_extractor_args")
    }

    val settingsFlow: Flow<UserSettings> = context.fluxDropDataStore.data.map { prefs ->
        UserSettings(
            defaultMode = prefs[Keys.DEFAULT_MODE]?.let {
                runCatching { DownloadMode.valueOf(it) }.getOrNull()
            } ?: DownloadMode.VIDEO,
            defaultVideoQuality = prefs[Keys.VIDEO_QUALITY]?.let {
                runCatching { VideoQualityPreset.valueOf(it) }.getOrNull()
            } ?: VideoQualityPreset.FHD_1080,
            defaultContainer = prefs[Keys.VIDEO_CONTAINER]?.let {
                runCatching { VideoContainer.valueOf(it) }.getOrNull()
            } ?: VideoContainer.MP4,
            defaultAudioFormat = prefs[Keys.AUDIO_FORMAT]?.let {
                runCatching { AudioFormatPreset.valueOf(it) }.getOrNull()
            } ?: AudioFormatPreset.MP3,
            defaultAudioQuality = prefs[Keys.AUDIO_QUALITY]?.let {
                runCatching { AudioQualityPreset.valueOf(it) }.getOrNull()
            } ?: AudioQualityPreset.BEST,
            embedThumbnail = prefs[Keys.EMBED_THUMBNAIL] ?: true,
            embedMetadata = prefs[Keys.EMBED_METADATA] ?: true,
            embedSubtitles = prefs[Keys.EMBED_SUBTITLES] ?: false,
            sponsorBlock = prefs[Keys.SPONSOR_BLOCK] ?: false,
            useCookies = prefs[Keys.USE_COOKIES] ?: true,
            instantShareDownload = prefs[Keys.INSTANT_SHARE] ?: false,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true,
            wifiOnlyDownloads = prefs[Keys.WIFI_ONLY] ?: false,
            autoCheckUpdatesOnLaunch = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            themeMode = prefs[Keys.THEME_MODE]?.let {
                runCatching { ThemeMode.valueOf(it) }.getOrNull()
            } ?: ThemeMode.DARK,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: false,
            youtubeClientOverride = prefs[Keys.YT_CLIENT_OVERRIDE]?.let {
                runCatching { YouTubeClientOverride.valueOf(it) }.getOrNull()
            } ?: YouTubeClientOverride.AUTO,
            customExtractorArgs = prefs[Keys.CUSTOM_EXTRACTOR_ARGS].orEmpty()
        )
    }

    suspend fun setDefaultMode(mode: DownloadMode) {
        context.fluxDropDataStore.edit { it[Keys.DEFAULT_MODE] = mode.name }
    }

    suspend fun setDefaultVideoQuality(preset: VideoQualityPreset) {
        context.fluxDropDataStore.edit { it[Keys.VIDEO_QUALITY] = preset.name }
    }

    suspend fun setDefaultContainer(container: VideoContainer) {
        context.fluxDropDataStore.edit { it[Keys.VIDEO_CONTAINER] = container.name }
    }

    suspend fun setDefaultAudioFormat(format: AudioFormatPreset) {
        context.fluxDropDataStore.edit { it[Keys.AUDIO_FORMAT] = format.name }
    }

    suspend fun setDefaultAudioQuality(quality: AudioQualityPreset) {
        context.fluxDropDataStore.edit { it[Keys.AUDIO_QUALITY] = quality.name }
    }

    suspend fun setEmbedThumbnail(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.EMBED_THUMBNAIL] = enabled }
    }

    suspend fun setEmbedMetadata(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.EMBED_METADATA] = enabled }
    }

    suspend fun setEmbedSubtitles(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.EMBED_SUBTITLES] = enabled }
    }

    suspend fun setSponsorBlock(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.SPONSOR_BLOCK] = enabled }
    }

    suspend fun setUseCookies(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.USE_COOKIES] = enabled }
    }

    suspend fun setInstantShareDownload(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.INSTANT_SHARE] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.NOTIFICATIONS] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.fluxDropDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setYouTubeClientOverride(override: YouTubeClientOverride) {
        context.fluxDropDataStore.edit { it[Keys.YT_CLIENT_OVERRIDE] = override.name }
    }

    suspend fun setCustomExtractorArgs(args: String) {
        context.fluxDropDataStore.edit { it[Keys.CUSTOM_EXTRACTOR_ARGS] = args.trim() }
    }

    suspend fun setWifiOnlyDownloads(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setAutoCheckUpdatesOnLaunch(enabled: Boolean) {
        context.fluxDropDataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }
}
