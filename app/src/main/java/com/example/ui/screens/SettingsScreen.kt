package com.example.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AudioFormatPreset
import com.example.data.model.AudioQualityPreset
import com.example.data.model.CookieStatus
import com.example.data.model.EngineState
import com.example.data.model.ThemeMode
import com.example.data.model.UserSettings
import com.example.data.model.VideoContainer
import com.example.data.model.VideoQualityPreset
import com.example.data.model.YouTubeClientOverride
import com.example.util.DeviceSafeguards

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    cookieStatus: CookieStatus,
    engineState: EngineState,
    onOpenCookieManager: () -> Unit,
    onUseCookiesChange: (Boolean) -> Unit,
    onClearCookies: () -> Unit,
    onVideoQualityChange: (VideoQualityPreset) -> Unit,
    onContainerChange: (VideoContainer) -> Unit,
    onAudioFormatChange: (AudioFormatPreset) -> Unit,
    onAudioQualityChange: (AudioQualityPreset) -> Unit,
    onEmbedThumbnailChange: (Boolean) -> Unit,
    onEmbedMetadataChange: (Boolean) -> Unit,
    onEmbedSubtitlesChange: (Boolean) -> Unit,
    onSponsorBlockChange: (Boolean) -> Unit,
    onInstantShareChange: (Boolean) -> Unit,
    onNotificationsChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onAutoCheckUpdatesChange: (Boolean) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    upstreamYtDlpStatus: String?,
    isCheckingUpstream: Boolean,
    onCheckUpstreamVersion: () -> Unit,
    onYouTubeClientOverrideChange: (YouTubeClientOverride) -> Unit,
    onCustomExtractorArgsSave: (String) -> Unit,
    onRetryEngineInit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val freeStorageLabel = remember { DeviceSafeguards.availableStorageLabel(context) }
    var customArgsDraft by remember(settings.customExtractorArgs) {
        mutableStateOf(settings.customExtractorArgs)
    }
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "settings_header") {
                Column {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Configure cookies, file types, resolutions, FFmpeg muxing, and Share behavior",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Cookies & Authentication Card
            item(key = "cookies_card") {
                SettingsSectionCard(
                    icon = Icons.Rounded.Cookie,
                    title = "Cookies & Platform Sign-In"
                ) {
                    Text(
                        text = if (cookieStatus.hasCookies) {
                            "Active: ${cookieStatus.entryCount} cookies stored locally for ${cookieStatus.domains.take(4).joinToString(", ")}"
                        } else {
                            "Fix YouTube \"Sign in to confirm you're not a bot\" or Instagram/X login errors by signing in or importing a Netscape cookies.txt file."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cookieStatus.hasCookies) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )

                    SettingsToggleRow(
                        title = "Pass Cookies to yt-dlp",
                        subtitle = "Automatically include stored cookies.txt during stream inspection and downloads",
                        checked = settings.useCookies,
                        onCheckedChange = onUseCookiesChange,
                        testTag = "toggle_use_cookies"
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenCookieManager,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("settings_open_cookie_manager")
                        ) {
                            Icon(Icons.Rounded.Cookie, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (cookieStatus.hasCookies) "Manage Cookies" else "Sign In / Import")
                        }
                        if (cookieStatus.hasCookies) {
                            OutlinedButton(
                                onClick = onClearCookies,
                                modifier = Modifier.height(46.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Clear Cookies",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Default Quality & File Type
            item(key = "defaults_card") {
                SettingsSectionCard(
                    icon = Icons.Rounded.Tune,
                    title = stringResource(R.string.settings_defaults_section)
                ) {
                    Text(
                        text = "Default Video Resolution",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VideoQualityPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = settings.defaultVideoQuality == preset,
                                onClick = { onVideoQualityChange(preset) },
                                label = { Text(preset.shortLabel) }
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )

                    Text(
                        text = "Video File Type (FFmpeg Container)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VideoContainer.entries.forEach { container ->
                            FilterChip(
                                selected = settings.defaultContainer == container,
                                onClick = { onContainerChange(container) },
                                label = { Text(".${container.ext.uppercase()}") }
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )

                    Text(
                        text = "Audio File Type & Bitrate (FFmpeg)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AudioFormatPreset.entries.forEach { format ->
                            FilterChip(
                                selected = settings.defaultAudioFormat == format,
                                onClick = { onAudioFormatChange(format) },
                                label = { Text(".${format.ext.uppercase()}") }
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AudioQualityPreset.entries.forEach { quality ->
                            FilterChip(
                                selected = settings.defaultAudioQuality == quality,
                                onClick = { onAudioQualityChange(quality) },
                                label = { Text(quality.label) }
                            )
                        }
                    }
                }
            }

            // FFmpeg Post-Processing
            item(key = "ffmpeg_card") {
                SettingsSectionCard(
                    icon = Icons.Rounded.AutoAwesome,
                    title = stringResource(R.string.settings_ffmpeg_section)
                ) {
                    SettingsToggleRow(
                        title = stringResource(R.string.sheet_embed_thumbnail),
                        subtitle = "Embed video cover art inside MP4, MKV, MOV, MP3, and M4A files via FFmpeg",
                        checked = settings.embedThumbnail,
                        onCheckedChange = onEmbedThumbnailChange,
                        testTag = "toggle_embed_thumbnail"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    SettingsToggleRow(
                        title = stringResource(R.string.sheet_embed_metadata),
                        subtitle = "Write creator, title, and description tags into media headers",
                        checked = settings.embedMetadata,
                        onCheckedChange = onEmbedMetadataChange,
                        testTag = "toggle_embed_metadata"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    SettingsToggleRow(
                        title = stringResource(R.string.sheet_embed_subtitles),
                        subtitle = "Mux English captions/subtitles into downloaded video containers",
                        checked = settings.embedSubtitles,
                        onCheckedChange = onEmbedSubtitlesChange,
                        testTag = "toggle_embed_subtitles"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    SettingsToggleRow(
                        title = stringResource(R.string.sheet_sponsorblock),
                        subtitle = "Automatically strip marked sponsor segments during FFmpeg processing",
                        checked = settings.sponsorBlock,
                        onCheckedChange = onSponsorBlockChange,
                        testTag = "toggle_sponsorblock"
                    )
                }
            }

            // Android Share Behavior
            item(key = "share_card") {
                SettingsSectionCard(
                    icon = Icons.Rounded.Share,
                    title = stringResource(R.string.settings_share_section)
                ) {
                    SettingsToggleRow(
                        title = stringResource(R.string.settings_instant_share),
                        subtitle = stringResource(R.string.settings_instant_share_desc),
                        checked = settings.instantShareDownload,
                        onCheckedChange = onInstantShareChange,
                        testTag = "toggle_instant_share"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    SettingsToggleRow(
                        title = stringResource(R.string.settings_notifications_title),
                        subtitle = stringResource(R.string.settings_notifications_desc),
                        checked = settings.notificationsEnabled,
                        onCheckedChange = onNotificationsChange,
                        testTag = "toggle_notifications"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    SettingsToggleRow(
                        title = "Wi-Fi Only Downloads",
                        subtitle = "Protect mobile data by pausing downloads when not on Wi-Fi",
                        checked = settings.wifiOnlyDownloads,
                        onCheckedChange = onWifiOnlyChange,
                        testTag = "toggle_wifi_only"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    SettingsToggleRow(
                        title = "Check Engine Updates on Launch",
                        subtitle = "Check GitHub for newer yt-dlp & gallery-dl releases when Horizon opens",
                        checked = settings.autoCheckUpdatesOnLaunch,
                        onCheckedChange = onAutoCheckUpdatesChange,
                        testTag = "toggle_auto_check_updates"
                    )
                }
            }

            // Appearance
            item(key = "appearance_card") {
                SettingsSectionCard(
                    icon = Icons.Rounded.Palette,
                    title = stringResource(R.string.settings_appearance_section)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        SettingsToggleRow(
                            title = stringResource(R.string.settings_dynamic_color_title),
                            subtitle = stringResource(R.string.settings_dynamic_color_desc),
                            checked = settings.dynamicColor,
                            onCheckedChange = onDynamicColorChange,
                            testTag = "toggle_dynamic_color"
                        )
                    }
                }
            }

            // Engine Diagnostics
            item(key = "engine_card") {
                SettingsSectionCard(
                    icon = Icons.Rounded.Memory,
                    title = stringResource(R.string.settings_engine_section)
                ) {
                    when (engineState) {
                        is EngineState.Ready -> {
                            DiagnosticRow("yt-dlp Engine", engineState.ytDlpVersion)
                            DiagnosticRow("Instagram Engine", "Native Posts+Reels+Carousels + yt-dlp Backup")
                            DiagnosticRow(
                                "FFmpeg Binary",
                                if (engineState.ffmpegReady) "Bundled & Active" else "Unavailable"
                            )
                            DiagnosticRow("CPU WakeLock", "Active during transfers & merges")
                            DiagnosticRow("Free Storage", "$freeStorageLabel (150 MB guard)")
                            DiagnosticRow(
                                "Cookies",
                                if (cookieStatus.hasCookies) "${cookieStatus.entryCount} entries" else "None (auto fallback)"
                            )
                            DiagnosticRow("Media Folders", "Movies / Music / Pictures / Horizon")
                        }
                        is EngineState.Error -> {
                            Text(
                                text = engineState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            OutlinedButton(onClick = onRetryEngineInit) {
                                Text("Re-initialize yt-dlp + FFmpeg")
                            }
                        }
                        else -> {
                            Text(
                                text = "Initializing bundled Python, yt-dlp, and FFmpeg native binaries…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    DiagnosticRow(
                        label = stringResource(R.string.settings_os_compat_label),
                        value = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • 10–16+ Ready"
                    )

                    if (!upstreamYtDlpStatus.isNullOrBlank()) {
                        Text(
                            text = upstreamYtDlpStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    OutlinedButton(
                        onClick = onCheckUpstreamVersion,
                        enabled = !isCheckingUpstream,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("check_ytdlp_version_button")
                    ) {
                        if (isCheckingUpstream) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (isCheckingUpstream) "Checking GitHub Releases…" else "Check yt-dlp & IG Engine Releases")
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    Text(
                        text = "YouTube Extractor Strategy",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Switch clients or set custom --extractor-args if YouTube changes its API",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        YouTubeClientOverride.entries.forEach { strategy ->
                            FilterChip(
                                selected = settings.youtubeClientOverride == strategy,
                                onClick = { onYouTubeClientOverrideChange(strategy) },
                                label = { Text(strategy.label) },
                                modifier = Modifier.testTag("yt_client_${strategy.name.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = customArgsDraft,
                            onValueChange = { customArgsDraft = it },
                            placeholder = { Text("youtube:player_client=tv,web") },
                            label = { Text("Custom --extractor-args") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("custom_extractor_args_input")
                        )
                        Button(
                            onClick = { onCustomExtractorArgsSave(customArgsDraft) },
                            modifier = Modifier
                                .height(50.dp)
                                .testTag("save_extractor_args_button")
                        ) {
                            Text("Save")
                        }
                    }
                }
            }

            item(key = "settings_bottom_spacer") {
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    icon: ImageVector,
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(6.dp)
                            .size(18.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
