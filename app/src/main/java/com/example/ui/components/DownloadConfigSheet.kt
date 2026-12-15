package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AudioFormatPreset
import com.example.data.model.AudioQualityPreset
import com.example.data.model.DownloadMode
import com.example.data.model.DownloadRequestConfig
import com.example.data.model.InspectedMedia
import com.example.data.model.MediaStreamOption
import com.example.data.model.VideoContainer
import com.example.data.model.VideoQualityPreset
import com.example.ui.viewmodel.InspectSheetState
import com.example.util.Formatters
import com.example.util.UrlExtractor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadConfigSheet(
    state: InspectSheetState,
    onDismiss: () -> Unit,
    onRetryInspect: (String) -> Unit,
    onOpenCookieManager: (String?) -> Unit,
    onUpdateConfig: ((DownloadRequestConfig) -> DownloadRequestConfig) -> Unit,
    onStartDownload: () -> Unit
) {
    if (state is InspectSheetState.Hidden) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    fun clearSheetFocus() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    ModalBottomSheet(
        onDismissRequest = {
            clearSheetFocus()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            when (state) {
                is InspectSheetState.Loading -> LoadingInspectContent(
                    url = state.url,
                    platform = state.platform,
                    onCancel = onDismiss
                )

                is InspectSheetState.Ready -> ReadyInspectContent(
                    media = state.media,
                    config = state.config,
                    onUpdateConfig = onUpdateConfig,
                    onStartDownload = {
                        clearSheetFocus()
                        onStartDownload()
                    },
                    onClose = {
                        clearSheetFocus()
                        onDismiss()
                    }
                )

                is InspectSheetState.Error -> ErrorInspectContent(
                    state = state,
                    onRetry = {
                        clearSheetFocus()
                        onRetryInspect(state.url)
                    },
                    onOpenCookieManager = {
                        clearSheetFocus()
                        onOpenCookieManager(state.platform)
                    },
                    onUpdateConfig = onUpdateConfig,
                    onDownloadAnyway = {
                        clearSheetFocus()
                        onStartDownload()
                    },
                    onClose = {
                        clearSheetFocus()
                        onDismiss()
                    }
                )

                InspectSheetState.Hidden -> Unit
            }
        }
    }
}

@Composable
private fun LoadingInspectContent(
    url: String,
    platform: String,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        StatusChip(
            text = platform.uppercase(),
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
        InspectPulseOrb(size = 64.dp)
        Text(
            text = stringResource(R.string.sheet_fetching_info),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = url,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.minimumInteractiveComponentSize()
        ) {
            Text(stringResource(R.string.action_cancel))
        }
    }
}

@Composable
private fun ReadyInspectContent(
    media: InspectedMedia,
    config: DownloadRequestConfig,
    onUpdateConfig: ((DownloadRequestConfig) -> DownloadRequestConfig) -> Unit,
    onStartDownload: () -> Unit,
    onClose: () -> Unit
) {
    var showAdvancedOptions by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Header with thumbnail and media title
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            MediaThumbnailBox(
                thumbnailUrl = media.thumbnailUrl,
                isAudioOnly = config.mode == DownloadMode.AUDIO,
                durationSeconds = media.durationSeconds,
                modifier = Modifier
                    .width(108.dp)
                    .aspectRatio(16f / 10f)
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusChip(
                        text = media.platform,
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Formatters.formatCount(media.viewCount)?.let { views ->
                        Text(
                            text = views,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = media.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = media.uploader,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_close_sheet)
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Scrollable configuration body
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (UrlExtractor.isYouTubePlaylistUrl(config.url)) {
                WholePlaylistToggleCard(
                    enabled = config.downloadWholePlaylist,
                    isAudioMode = config.mode == DownloadMode.AUDIO,
                    onToggle = { checked ->
                        onUpdateConfig { it.copy(downloadWholePlaylist = checked) }
                    }
                )
            }

            ModeSwitcherBar(
                selectedMode = config.mode,
                modes = DownloadMode.entries,
                onSelectMode = { mode -> onUpdateConfig { it.copy(mode = mode) } }
            )

            when (config.mode) {
                DownloadMode.VIDEO -> VideoFormatAndResolutionSection(
                    config = config,
                    availableHeights = media.availableHeights,
                    onUpdateConfig = onUpdateConfig
                )

                DownloadMode.AUDIO -> AudioFormatAndBitrateSection(
                    config = config,
                    onUpdateConfig = onUpdateConfig
                )

                DownloadMode.CUSTOM_STREAMS -> CustomStreamSelectorSection(
                    media = media,
                    config = config,
                    onUpdateConfig = onUpdateConfig
                )
            }

            PostProcessingExpandableCard(
                config = config,
                expanded = showAdvancedOptions,
                onToggleExpanded = { showAdvancedOptions = !showAdvancedOptions },
                onUpdateConfig = onUpdateConfig
            )
        }

        Spacer(Modifier.height(16.dp))

        Button(
            onClick = onStartDownload,
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("sheet_start_download_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = buildStartButtonLabel(config),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun ErrorInspectContent(
    state: InspectSheetState.Error,
    onRetry: () -> Unit,
    onOpenCookieManager: () -> Unit,
    onUpdateConfig: ((DownloadRequestConfig) -> DownloadRequestConfig) -> Unit,
    onDownloadAnyway: () -> Unit,
    onClose: () -> Unit
) {
    val config = state.fallbackConfig

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (state.isCookieError) Icons.Rounded.Cookie else Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = if (state.isCookieError) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(26.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.isCookieError) {
                        "Cookies Required (${state.platform})"
                    } else {
                        "Quick Format & Direct Download"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = state.url,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_close_sheet))
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    if (state.isCookieError) {
                        Button(
                            onClick = onOpenCookieManager,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .testTag("sheet_fix_cookies_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Cookie,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Sign In / Import cookies.txt",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (UrlExtractor.isYouTubePlaylistUrl(config.url)) {
                WholePlaylistToggleCard(
                    enabled = config.downloadWholePlaylist,
                    isAudioMode = config.mode == DownloadMode.AUDIO,
                    onToggle = { checked ->
                        onUpdateConfig { it.copy(downloadWholePlaylist = checked) }
                    }
                )
            }

            // Always allow choosing Video/Audio, File Type, and Resolution even when metadata preview failed!
            ModeSwitcherBar(
                selectedMode = if (config.mode == DownloadMode.AUDIO) DownloadMode.AUDIO else DownloadMode.VIDEO,
                modes = listOf(DownloadMode.VIDEO, DownloadMode.AUDIO),
                onSelectMode = { mode -> onUpdateConfig { it.copy(mode = mode) } }
            )

            if (config.mode == DownloadMode.AUDIO) {
                AudioFormatAndBitrateSection(
                    config = config,
                    onUpdateConfig = onUpdateConfig
                )
            } else {
                VideoFormatAndResolutionSection(
                    config = config,
                    availableHeights = emptyList(),
                    onUpdateConfig = onUpdateConfig
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onRetry,
                modifier = Modifier
                    .weight(0.9f)
                    .height(50.dp)
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_retry))
            }
            Button(
                onClick = onDownloadAnyway,
                modifier = Modifier
                    .weight(1.3f)
                    .height(50.dp)
                    .testTag("sheet_direct_download_button")
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = buildStartButtonLabel(config),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ModeSwitcherBar(
    selectedMode: DownloadMode,
    modes: List<DownloadMode>,
    onSelectMode: (DownloadMode) -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            modes.forEach { mode ->
                val selected = selectedMode == mode
                val icon = when (mode) {
                    DownloadMode.VIDEO -> Icons.Rounded.Videocam
                    DownloadMode.AUDIO -> Icons.Rounded.Audiotrack
                    DownloadMode.CUSTOM_STREAMS -> Icons.Rounded.Tune
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectMode(mode) }
                        .testTag("sheet_mode_${mode.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoFormatAndResolutionSection(
    config: DownloadRequestConfig,
    availableHeights: List<Int>,
    onUpdateConfig: ((DownloadRequestConfig) -> DownloadRequestConfig) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.sheet_quality_label),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoQualityPreset.entries.forEach { preset ->
                    val isConfirmed = preset.maxHeight == null ||
                        availableHeights.any { it >= preset.maxHeight }
                    val selected = config.videoQuality == preset
                    FilterChip(
                        selected = selected,
                        onClick = { onUpdateConfig { it.copy(videoQuality = preset) } },
                        label = {
                            Text(
                                text = if (isConfirmed || availableHeights.isEmpty()) {
                                    preset.shortLabel
                                } else {
                                    "${preset.shortLabel} (cap)"
                                }
                            )
                        },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("quality_chip_${preset.name.lowercase()}")
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "File Type (FFmpeg Container)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoContainer.entries.forEach { container ->
                    val selected = config.container == container
                    FilterChip(
                        selected = selected,
                        onClick = { onUpdateConfig { it.copy(container = container) } },
                        label = { Text(".${container.ext.uppercase()}") },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        } else null,
                        modifier = Modifier.testTag("container_chip_${container.ext}")
                    )
                }
            }
            Text(
                text = "${config.container.label}: ${config.container.description}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        FfmpegPipelineCallout(
            text = "FFmpeg merges separate ${config.videoQuality.shortLabel} video + audio streams into .${config.container.ext.uppercase()}"
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioFormatAndBitrateSection(
    config: DownloadRequestConfig,
    onUpdateConfig: ((DownloadRequestConfig) -> DownloadRequestConfig) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Audio File Type (FFmpeg)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AudioFormatPreset.entries.forEach { format ->
                    val selected = config.audioFormat == format
                    FilterChip(
                        selected = selected,
                        onClick = { onUpdateConfig { it.copy(audioFormat = format) } },
                        label = { Text(".${format.ext.uppercase()}") },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        } else null,
                        modifier = Modifier.testTag("audio_format_chip_${format.ext}")
                    )
                }
            }
            Text(
                text = "${config.audioFormat.label}: ${config.audioFormat.description}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.sheet_audio_bitrate_label),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AudioQualityPreset.entries.forEach { quality ->
                    FilterChip(
                        selected = config.audioQuality == quality,
                        onClick = { onUpdateConfig { it.copy(audioQuality = quality) } },
                        label = { Text(quality.label) }
                    )
                }
            }
        }

        FfmpegPipelineCallout(
            text = "FFmpeg extracts & encodes audio to .${config.audioFormat.ext.uppercase()} (${config.audioQuality.label})"
        )
    }
}

@Composable
private fun PostProcessingExpandableCard(
    config: DownloadRequestConfig,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onUpdateConfig: ((DownloadRequestConfig) -> DownloadRequestConfig) -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleExpanded)
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.sheet_postprocess_label),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CompactSwitchRow(
                        label = stringResource(R.string.sheet_embed_thumbnail),
                        checked = config.embedThumbnail,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(embedThumbnail = checked) }
                        }
                    )
                    CompactSwitchRow(
                        label = stringResource(R.string.sheet_embed_metadata),
                        checked = config.embedMetadata,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(embedMetadata = checked) }
                        }
                    )
                    CompactSwitchRow(
                        label = "Embed Chapters",
                        checked = config.embedChapters,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(embedChapters = checked) }
                        }
                    )
                    if (config.mode != DownloadMode.AUDIO) {
                        CompactSwitchRow(
                            label = stringResource(R.string.sheet_embed_subtitles),
                            checked = config.embedSubtitles,
                            onCheckedChange = { checked ->
                                onUpdateConfig { it.copy(embedSubtitles = checked) }
                            }
                        )
                    }
                    CompactSwitchRow(
                        label = stringResource(R.string.sheet_sponsorblock),
                        checked = config.sponsorBlock,
                        onCheckedChange = { checked ->
                            onUpdateConfig { it.copy(sponsorBlock = checked) }
                        }
                    )

                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCut,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.sheet_clip_trim),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = config.trimStart,
                            onValueChange = { v -> onUpdateConfig { it.copy(trimStart = v) } },
                            label = { Text(stringResource(R.string.sheet_trim_start)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = config.trimEnd,
                            onValueChange = { v -> onUpdateConfig { it.copy(trimEnd = v) } },
                            label = { Text(stringResource(R.string.sheet_trim_end)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomStreamSelectorSection(
    media: InspectedMedia,
    config: DownloadRequestConfig,
    onUpdateConfig: ((DownloadRequestConfig) -> DownloadRequestConfig) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (media.videoStreams.isNotEmpty()) {
            Text(
                text = "${stringResource(R.string.sheet_video_stream_pick)} (${media.videoStreams.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                media.videoStreams.take(12).forEach { stream ->
                    StreamOptionCard(
                        stream = stream,
                        selected = config.selectedVideoFormatId == stream.formatId,
                        onClick = { onUpdateConfig { it.copy(selectedVideoFormatId = stream.formatId) } }
                    )
                }
            }
        }

        if (media.audioStreams.isNotEmpty()) {
            Text(
                text = "${stringResource(R.string.sheet_audio_stream_pick)} (${media.audioStreams.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                media.audioStreams.take(10).forEach { stream ->
                    StreamOptionCard(
                        stream = stream,
                        selected = config.selectedAudioFormatId == stream.formatId,
                        onClick = { onUpdateConfig { it.copy(selectedAudioFormatId = stream.formatId) } }
                    )
                }
            }
        }

        if (media.videoStreams.isEmpty() && media.audioStreams.isEmpty()) {
            Text(
                text = "This platform serves pre-muxed streams only. FluxDrop will automatically select the highest quality stream.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoContainer.entries.forEach { container ->
                    FilterChip(
                        selected = config.container == container,
                        onClick = { onUpdateConfig { it.copy(container = container) } },
                        label = { Text("Mux → .${container.ext.uppercase()}") }
                    )
                }
            }
            FfmpegPipelineCallout(
                text = "FFmpeg merges stream #${config.selectedVideoFormatId ?: "best"} + #${config.selectedAudioFormatId ?: "best"} into .${config.container.ext.uppercase()}"
            )
        }
    }
}

@Composable
private fun StreamOptionCard(
    stream: MediaStreamOption,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .width(126.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = stream.resolutionLabel,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                text = buildString {
                    append(if (stream.hasVideo) stream.vcodec else stream.acodec)
                    append(" • ")
                    append(stream.ext.uppercase())
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = if (stream.fileSizeBytes > 0L) Formatters.formatFileSize(stream.fileSizeBytes) else "#${stream.formatId}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FfmpegPipelineCallout(text: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.MergeType,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun CompactSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun WholePlaylistToggleCard(
    enabled: Boolean,
    isAudioMode: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (enabled) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (enabled) 1.5.dp else 1.dp,
            color = if (enabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.PlaylistPlay,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Download Whole Playlist",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isAudioMode) {
                        "Converts every track to audio with cover art & tags (skips already downloaded)"
                    } else {
                        "Downloads every video with subs, chapters & metadata (skips duplicates)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag("sheet_whole_playlist_switch")
            )
        }
    }
}

private fun buildStartButtonLabel(config: DownloadRequestConfig): String {
    if (config.downloadWholePlaylist) {
        return when (config.mode) {
            DownloadMode.AUDIO -> "Download Playlist (.${config.audioFormat.ext.uppercase()})"
            else -> "Download Playlist (${config.videoQuality.shortLabel} .${config.container.ext.uppercase()})"
        }
    }
    return when (config.mode) {
        DownloadMode.AUDIO -> "Download .${config.audioFormat.ext.uppercase()} (${config.audioQuality.label})"
        DownloadMode.VIDEO -> "Download ${config.videoQuality.shortLabel} .${config.container.ext.uppercase()}"
        DownloadMode.CUSTOM_STREAMS -> "Merge & Download .${config.container.ext.uppercase()}"
    }
}
