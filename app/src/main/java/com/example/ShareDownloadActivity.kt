package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AudioFormatPreset
import com.example.data.model.AudioQualityPreset
import com.example.data.model.DownloadMode
import com.example.data.model.DownloadRequestConfig
import com.example.data.model.DownloadStatus
import com.example.data.model.InspectedMedia
import com.example.data.model.ThemeMode
import com.example.data.model.UserSettings
import com.example.data.model.VideoContainer
import com.example.data.model.VideoQualityPreset
import com.example.data.repository.LiveJobSnapshot
import com.example.engine.MediaEngine
import com.example.ui.components.CookieManagerDialog
import com.example.ui.components.DownloadKineticBadge
import com.example.ui.components.DownloadStageStepper
import com.example.ui.components.InspectPulseOrb
import com.example.ui.components.LiquidShimmerProgressBar
import com.example.ui.components.MediaThumbnailBox
import com.example.ui.components.StatusChip
import com.example.ui.theme.HorizonTheme
import com.example.util.Formatters
import com.example.util.InstagramTarget
import com.example.util.UrlExtractor
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private sealed interface ShareSheetPhase {
    data class Loading(val url: String, val platform: String) : ShareSheetPhase
    data class Ready(val media: InspectedMedia) : ShareSheetPhase
    data class Error(
        val url: String,
        val platform: String,
        val message: String,
        val isCookieError: Boolean
    ) : ShareSheetPhase
    data class Downloading(
        val jobId: String,
        val title: String,
        val platform: String,
        val formatLabel: String,
        val thumbnailUrl: String?
    ) : ShareSheetPhase
}

private data class QuickAudioTile(
    val format: AudioFormatPreset,
    val quality: AudioQualityPreset,
    val badge: String,
    val subtitle: String
)

private val QuickAudioTiles = listOf(
    QuickAudioTile(AudioFormatPreset.MP3, AudioQualityPreset.COMPACT_128, "MP3", "128 kbps • Small"),
    QuickAudioTile(AudioFormatPreset.MP3, AudioQualityPreset.HIGH_320, "MP3 HQ", "320 kbps • Crisp"),
    QuickAudioTile(AudioFormatPreset.M4A, AudioQualityPreset.BEST, "M4A", "Best AAC Audio"),
    QuickAudioTile(AudioFormatPreset.OPUS, AudioQualityPreset.BEST, "OPUS", "Modern HQ"),
    QuickAudioTile(AudioFormatPreset.FLAC, AudioQualityPreset.BEST, "FLAC", "Lossless Studio"),
    QuickAudioTile(AudioFormatPreset.WAV, AudioQualityPreset.BEST, "WAV", "Uncompressed")
)

/**
 * Snaptube-style floating Share Sheet overlay activity.
 * Pops up transparently over YouTube, Instagram, TikTok, X, Reddit, or any browser when the user
 * taps Share -> Download with FluxDrop, letting them pick Audio/Video quality in 1 tap and
 * immediately keep watching while FFmpeg + yt-dlp download in the background.
 */
class ShareDownloadActivity : ComponentActivity() {

    private var sharedUrlState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val extracted = extractSharedUrl(intent)
        if (extracted == null) {
            Toast.makeText(this, "No valid video or audio link found", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sharedUrlState.value = extracted

        val app = application as FluxDropApplication

        setContent {
            val settings by app.preferencesRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = UserSettings()
            )
            val isDark = when (settings.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.Transparent.toArgb())
                    } else {
                        SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.Transparent.toArgb())
                    } else {
                        SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                    }
                )
                onDispose {}
            }

            val currentUrl = sharedUrlState.value
            if (currentUrl != null) {
                HorizonTheme(
                    themeMode = settings.themeMode,
                    dynamicColor = settings.dynamicColor
                ) {
                    ShareOverlayContent(
                        url = currentUrl,
                        app = app,
                        settings = settings,
                        onOpenFullApp = {
                            val openMain = Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            }
                            startActivity(openMain)
                            finish()
                        },
                        onCloseOverlay = { finish() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val extracted = extractSharedUrl(intent)
        if (extracted != null) {
            sharedUrlState.value = extracted
        }
    }

    private fun extractSharedUrl(intent: Intent?): String? {
        if (intent == null) return null
        val raw = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: intent.dataString
        val url = UrlExtractor.extractFirstUrl(raw)
        return url?.takeIf { UrlExtractor.isValidMediaUrl(it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShareOverlayContent(
    url: String,
    app: FluxDropApplication,
    settings: UserSettings,
    onOpenFullApp: () -> Unit,
    onCloseOverlay: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val platform = remember(url) { UrlExtractor.detectPlatform(url) }
    val cookieStatus by app.cookieStore.status.collectAsStateWithLifecycle()
    val liveSnapshots by app.downloadRepository.liveSnapshots.collectAsStateWithLifecycle()
    val allRecords by app.downloadRepository.allRecords.collectAsStateWithLifecycle(initialValue = emptyList())

    var phase by remember(url) { mutableStateOf<ShareSheetPhase>(ShareSheetPhase.Loading(url, platform)) }
    var selectedContainer by remember(settings.defaultContainer) { mutableStateOf(settings.defaultContainer) }
    var showCookieSignIn by remember { mutableStateOf(false) }
    var sheetVisible by remember { mutableStateOf(false) }
    var inspectJob by remember { mutableStateOf<Job?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            if (!granted) {
                scope.launch { app.preferencesRepository.setNotificationsEnabled(false) }
            }
        }
    )

    fun maybeRequestNotifications() {
        if (settings.notificationsEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun startDownloadWithConfig(config: DownloadRequestConfig, titleHint: String, thumbHint: String?) {
        inspectJob?.cancel()
        maybeRequestNotifications()
        val jobId = app.downloadRepository.enqueueDownload(
            config = config,
            showNotifications = settings.notificationsEnabled,
            useCookies = settings.useCookies,
            clientOverride = settings.youtubeClientOverride,
            customExtractorArgs = settings.customExtractorArgs,
            wifiOnly = settings.wifiOnlyDownloads
        )
        val formatLabel = when {
            UrlExtractor.detectInstagramTarget(config.url) is InstagramTarget.Profile ->
                "Posts + Carousels + Reels Sync"
            config.downloadWholePlaylist ->
                "Whole Playlist • ${if (config.mode == DownloadMode.AUDIO) config.audioFormat.label else config.videoQuality.shortLabel}"
            config.mode == DownloadMode.AUDIO -> "${config.audioFormat.label} • ${config.audioQuality.label}"
            config.mode == DownloadMode.VIDEO -> "${config.videoQuality.shortLabel} • .${config.container.ext.uppercase()}"
            else -> "Custom • .${config.container.ext.uppercase()}"
        }
        phase = ShareSheetPhase.Downloading(
            jobId = jobId,
            title = titleHint,
            platform = platform,
            formatLabel = formatLabel,
            thumbnailUrl = thumbHint
        )
    }

    fun runInspection(targetUrl: String) {
        inspectJob?.cancel()
        phase = ShareSheetPhase.Loading(targetUrl, UrlExtractor.detectPlatform(targetUrl))
        inspectJob = scope.launch {
            // Instant (<0.3s) YouTube preview without starting a slow Python subprocess!
            val fastPreview = app.downloadRepository.fastFetchYouTubePreview(targetUrl)
            if (fastPreview != null) {
                phase = ShareSheetPhase.Ready(fastPreview)
                return@launch
            }

            val latestSettings = app.preferencesRepository.settingsFlow.first()
            val result = app.downloadRepository.inspectUrl(
                url = targetUrl,
                useCookies = latestSettings.useCookies,
                clientOverride = latestSettings.youtubeClientOverride,
                customExtractorArgs = latestSettings.customExtractorArgs
            )
            result.fold(
                onSuccess = { media ->
                    phase = ShareSheetPhase.Ready(media)
                },
                onFailure = { err ->
                    val raw = err.localizedMessage.orEmpty()
                    val isCookie = MediaEngine.isCookieAuthError(raw)
                    phase = ShareSheetPhase.Error(
                        url = targetUrl,
                        platform = UrlExtractor.detectPlatform(targetUrl),
                        message = if (isCookie) {
                            "Sign in once to unlock this $platform video, or pick any format below to download directly."
                        } else {
                            raw.take(180).ifBlank { "Could not fetch preview. Pick a format below to download directly." }
                        },
                        isCookieError = isCookie
                    )
                }
            )
        }
    }

    LaunchedEffect(url) {
        sheetVisible = true
        val latestSettings = app.preferencesRepository.settingsFlow.first()
        selectedContainer = latestSettings.defaultContainer
        val igTarget = UrlExtractor.detectInstagramTarget(url)
        if (igTarget is InstagramTarget.Profile) {
            val config = DownloadRequestConfig(
                url = igTarget.normalizedUrl,
                mode = DownloadMode.VIDEO
            )
            startDownloadWithConfig(config, "Instagram @${igTarget.username}", null)
            return@LaunchedEffect
        }
        if (latestSettings.instantShareDownload) {
            val mode = if (latestSettings.defaultMode == DownloadMode.AUDIO) {
                DownloadMode.AUDIO
            } else {
                DownloadMode.VIDEO
            }
            val isDedicatedPlaylist = UrlExtractor.isYouTubePlaylistUrl(url) &&
                url.contains("/playlist", ignoreCase = true)
            val config = DownloadRequestConfig(
                url = url,
                mode = mode,
                videoQuality = latestSettings.defaultVideoQuality,
                container = latestSettings.defaultContainer,
                audioFormat = latestSettings.defaultAudioFormat,
                audioQuality = latestSettings.defaultAudioQuality,
                embedThumbnail = latestSettings.embedThumbnail,
                embedMetadata = latestSettings.embedMetadata,
                embedSubtitles = latestSettings.embedSubtitles,
                embedChapters = true,
                sponsorBlock = latestSettings.sponsorBlock,
                downloadWholePlaylist = isDedicatedPlaylist
            )
            startDownloadWithConfig(config, "$platform media", null)
        } else {
            runInspection(url)
        }
    }

    BackHandler(enabled = !showCookieSignIn) {
        onCloseOverlay()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (!showCookieSignIn) {
            // Tapping outside the bottom card dismisses smoothly back to YouTube
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onCloseOverlay
                    )
            )

            AnimatedVisibility(
                visible = sheetVisible,
                enter = slideInVertically(
                    initialOffsetY = { it / 2 },
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .imePadding()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .testTag("snaptube_share_sheet")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 18.dp)
                            .padding(top = 10.dp, bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Drag Handle
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(40.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        )

                        // Top Brand Strip
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_horizon_logo_1797450370810),
                                    contentDescription = "Horizon Download Manager",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Text(
                                    text = "Horizon Quick Save",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                StatusChip(
                                    text = platform,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = onOpenFullApp,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.OpenInNew,
                                        contentDescription = "Open Horizon Download Manager",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(
                                    onClick = onCloseOverlay,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Close",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        when (val current = phase) {
                            is ShareSheetPhase.Loading -> {
                                ShareLoadingBody(
                                    url = current.url,
                                    platform = current.platform,
                                    settings = settings,
                                    selectedContainer = selectedContainer,
                                    onQuickDownloadNow = {
                                        val config = DownloadRequestConfig(
                                            url = current.url,
                                            mode = DownloadMode.VIDEO,
                                            videoQuality = settings.defaultVideoQuality,
                                            container = selectedContainer,
                                            embedThumbnail = settings.embedThumbnail,
                                            embedMetadata = settings.embedMetadata,
                                            embedSubtitles = settings.embedSubtitles,
                                            sponsorBlock = settings.sponsorBlock
                                        )
                                        startDownloadWithConfig(config, "${current.platform} video", null)
                                    }
                                )
                            }

                            is ShareSheetPhase.Ready -> {
                                SharePickerBody(
                                    url = current.media.url,
                                    media = current.media,
                                    errorBanner = null,
                                    isCookieError = false,
                                    selectedContainer = selectedContainer,
                                    onSelectContainer = { selectedContainer = it },
                                    onOpenSignIn = { showCookieSignIn = true },
                                    onRetry = { runInspection(url) },
                                    onPickAudio = { tile ->
                                        val config = DownloadRequestConfig(
                                            url = current.media.url,
                                            inspectedMedia = current.media,
                                            mode = DownloadMode.AUDIO,
                                            audioFormat = tile.format,
                                            audioQuality = tile.quality,
                                            embedThumbnail = settings.embedThumbnail,
                                            embedMetadata = settings.embedMetadata,
                                            sponsorBlock = settings.sponsorBlock
                                        )
                                        startDownloadWithConfig(config, current.media.title, current.media.thumbnailUrl)
                                    },
                                    onPickVideo = { preset ->
                                        val config = DownloadRequestConfig(
                                            url = current.media.url,
                                            inspectedMedia = current.media,
                                            mode = DownloadMode.VIDEO,
                                            videoQuality = preset,
                                            container = selectedContainer,
                                            embedThumbnail = settings.embedThumbnail,
                                            embedMetadata = settings.embedMetadata,
                                            embedSubtitles = settings.embedSubtitles,
                                            sponsorBlock = settings.sponsorBlock
                                        )
                                        startDownloadWithConfig(config, current.media.title, current.media.thumbnailUrl)
                                    }
                                )
                            }

                            is ShareSheetPhase.Error -> {
                                SharePickerBody(
                                    url = current.url,
                                    media = null,
                                    errorBanner = current.message,
                                    isCookieError = current.isCookieError,
                                    selectedContainer = selectedContainer,
                                    onSelectContainer = { selectedContainer = it },
                                    onOpenSignIn = { showCookieSignIn = true },
                                    onRetry = { runInspection(url) },
                                    onPickAudio = { tile ->
                                        val config = DownloadRequestConfig(
                                            url = current.url,
                                            mode = DownloadMode.AUDIO,
                                            audioFormat = tile.format,
                                            audioQuality = tile.quality,
                                            embedThumbnail = settings.embedThumbnail,
                                            embedMetadata = settings.embedMetadata,
                                            sponsorBlock = settings.sponsorBlock
                                        )
                                        startDownloadWithConfig(config, "${current.platform} audio", null)
                                    },
                                    onPickVideo = { preset ->
                                        val config = DownloadRequestConfig(
                                            url = current.url,
                                            mode = DownloadMode.VIDEO,
                                            videoQuality = preset,
                                            container = selectedContainer,
                                            embedThumbnail = settings.embedThumbnail,
                                            embedMetadata = settings.embedMetadata,
                                            embedSubtitles = settings.embedSubtitles,
                                            sponsorBlock = settings.sponsorBlock
                                        )
                                        startDownloadWithConfig(config, "${current.platform} video", null)
                                    }
                                )
                            }

                            is ShareSheetPhase.Downloading -> {
                                val dbRecord = allRecords.firstOrNull { it.id == current.jobId }
                                ShareLiveDownloadingBody(
                                    state = current,
                                    snapshot = liveSnapshots[current.jobId],
                                    record = dbRecord,
                                    onMinimizeBack = onCloseOverlay,
                                    onOpenFullApp = onOpenFullApp,
                                    onPlayCompleted = { rec ->
                                        com.example.util.MediaStorePublisher.openMedia(
                                            context = context,
                                            contentUri = rec.mediaStoreUri,
                                            localPath = rec.localPath,
                                            mimeType = rec.mimeType
                                        )
                                        onCloseOverlay()
                                    },
                                    onOpenSignIn = { showCookieSignIn = true },
                                    onCancel = {
                                        app.downloadRepository.cancelDownload(current.jobId)
                                        onCloseOverlay()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Full-screen one-time Sign-In right inside the Share flow!
            CookieManagerDialog(
                cookieStatus = cookieStatus,
                initialPlatformHint = platform,
                onDismiss = { showCookieSignIn = false },
                onImportUri = { uri ->
                    scope.launch {
                        app.cookieStore.importFromUri(uri).onSuccess {
                            app.preferencesRepository.setUseCookies(true)
                            showCookieSignIn = false
                            runInspection(url)
                        }.onFailure {
                            Toast.makeText(context, it.localizedMessage ?: "Import failed", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onSavePastedText = { raw ->
                    scope.launch {
                        app.cookieStore.saveRawNetscapeCookies(raw).onSuccess {
                            app.preferencesRepository.setUseCookies(true)
                            showCookieSignIn = false
                            runInspection(url)
                        }.onFailure {
                            Toast.makeText(context, it.localizedMessage ?: "Invalid cookies", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onSyncWebView = { urls, siteName ->
                    scope.launch {
                        app.cookieStore.syncFromWebView(urls).onSuccess {
                            app.preferencesRepository.setUseCookies(true)
                            showCookieSignIn = false
                            Toast.makeText(
                                context,
                                "$siteName login saved — fetching video…",
                                Toast.LENGTH_SHORT
                            ).show()
                            runInspection(url)
                        }.onFailure {
                            Toast.makeText(
                                context,
                                it.localizedMessage ?: "Please sign in first",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                onClearCookies = {
                    scope.launch { app.cookieStore.clearAllCookies() }
                }
            )
        }
    }
}

@Composable
private fun ShareLoadingBody(
    url: String,
    platform: String,
    settings: UserSettings,
    selectedContainer: VideoContainer,
    onQuickDownloadNow: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        InspectPulseOrb(size = 68.dp)
        Text(
            text = "Inspecting $platform streams…",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = url,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        OutlinedButton(
            onClick = onQuickDownloadNow,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
        ) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Skip & Download ${settings.defaultVideoQuality.shortLabel} .${selectedContainer.ext.uppercase()}"
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharePickerBody(
    url: String,
    media: InspectedMedia?,
    errorBanner: String?,
    isCookieError: Boolean,
    selectedContainer: VideoContainer,
    onSelectContainer: (VideoContainer) -> Unit,
    onOpenSignIn: () -> Unit,
    onRetry: () -> Unit,
    onPickAudio: (QuickAudioTile) -> Unit,
    onPickVideo: (VideoQualityPreset) -> Unit
) {
    val bestAudioBytes = remember(media) {
        media?.audioStreams?.maxOfOrNull { it.fileSizeBytes } ?: 0L
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Video preview header when inspected
        if (media != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MediaThumbnailBox(
                    thumbnailUrl = media.thumbnailUrl,
                    isAudioOnly = false,
                    durationSeconds = media.durationSeconds,
                    modifier = Modifier
                        .width(104.dp)
                        .aspectRatio(16f / 10f)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = media.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = buildString {
                            append(media.uploader)
                            Formatters.formatCount(media.viewCount)?.let {
                                append(" • ")
                                append(it)
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else if (!errorBanner.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = errorBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isCookieError) {
                            Button(
                                onClick = onOpenSignIn,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .testTag("share_signin_button")
                            ) {
                                Icon(Icons.Rounded.Cookie, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sign In Once", fontWeight = FontWeight.Bold)
                            }
                        }
                        OutlinedButton(
                            onClick = onRetry,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.height(44.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Retry")
                        }
                    }
                }
            }
            Text(
                text = url,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Section 1: Music / Audio (1-tap Snaptube-style tiles)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Audiotrack,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(17.dp)
                )
                Text(
                    text = "Music & Audio (Tap to Download)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                maxItemsInEachRow = 2,
                modifier = Modifier.fillMaxWidth()
            ) {
                QuickAudioTiles.forEach { tile ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPickAudio(tile) }
                            .testTag("share_audio_${tile.format.ext}_${tile.quality.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tile.badge,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = tile.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "Download ${tile.badge}",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

        // Section 2: Video Quality + Container (1-tap Snaptube-style grid)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = "Video + FFmpeg Merge",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MergeType,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = ".${selectedContainer.ext.uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Video container selector pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoContainer.entries.forEach { container ->
                    FilterChip(
                        selected = selectedContainer == container,
                        onClick = { onSelectContainer(container) },
                        label = { Text(".${container.ext.uppercase()}") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }

            // Snaptube 2-column resolution tiles
            val presetsToShow = remember(media) {
                if (media == null || media.availableHeights.isEmpty()) {
                    listOf(
                        VideoQualityPreset.BEST,
                        VideoQualityPreset.UHD_4K,
                        VideoQualityPreset.QHD_1440,
                        VideoQualityPreset.FHD_1080,
                        VideoQualityPreset.HD_720,
                        VideoQualityPreset.SD_480,
                        VideoQualityPreset.LOW_360,
                        VideoQualityPreset.LOW_240
                    )
                } else {
                    val maxH = media.availableHeights.maxOrNull() ?: 1080
                    listOf(VideoQualityPreset.BEST) + VideoQualityPreset.entries.filter { p ->
                        p.maxHeight != null && p.maxHeight <= maxH
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                maxItemsInEachRow = 2,
                modifier = Modifier.fillMaxWidth()
            ) {
                presetsToShow.forEach { preset ->
                    val estBytes = remember(media, preset, bestAudioBytes) {
                        if (media == null) 0L
                        else {
                            val matchingVideo = if (preset.maxHeight == null) {
                                media.videoStreams.firstOrNull()
                            } else {
                                media.videoStreams.firstOrNull { it.height <= preset.maxHeight }
                            }
                            val vBytes = matchingVideo?.fileSizeBytes ?: 0L
                            if (vBytes > 0L) vBytes + bestAudioBytes else 0L
                        }
                    }

                    val isHd = (preset.maxHeight ?: 2160) >= 720
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (preset == VideoQualityPreset.FHD_1080 || preset == VideoQualityPreset.BEST) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        border = BorderStroke(
                            1.dp,
                            if (preset == VideoQualityPreset.FHD_1080 || preset == VideoQualityPreset.BEST) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPickVideo(preset) }
                            .testTag("share_video_${preset.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = preset.shortLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (isHd) {
                                        StatusChip(
                                            text = if ((preset.maxHeight ?: 0) >= 2160) "4K" else "HD",
                                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                            contentColor = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Text(
                                    text = if (estBytes > 0L) {
                                        "~${Formatters.formatFileSize(estBytes)} • .${selectedContainer.ext.uppercase()}"
                                    } else {
                                        "${preset.label} • .${selectedContainer.ext.uppercase()}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "Download ${preset.shortLabel}",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareLiveDownloadingBody(
    state: ShareSheetPhase.Downloading,
    snapshot: LiveJobSnapshot?,
    record: com.example.data.local.DownloadRecordEntity?,
    onMinimizeBack: () -> Unit,
    onOpenFullApp: () -> Unit,
    onPlayCompleted: (com.example.data.local.DownloadRecordEntity) -> Unit,
    onOpenSignIn: () -> Unit,
    onCancel: () -> Unit
) {
    val status = snapshot?.status ?: record?.downloadStatus ?: DownloadStatus.QUEUED
    val isCompleted = status == DownloadStatus.COMPLETED
    val isFailed = status == DownloadStatus.FAILED || status == DownloadStatus.CANCELLED
    val progress = when {
        isCompleted -> 1f
        snapshot != null -> snapshot.progress
        record != null -> record.progress
        else -> 0f
    }
    val detail = when {
        isFailed -> record?.errorMessage ?: record?.statusDetail ?: "Download failed"
        snapshot != null -> snapshot.statusDetail
        record != null -> record.statusDetail
        else -> "Starting yt-dlp + FFmpeg…"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                1.dp,
                when {
                    isCompleted -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
                    isFailed -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                }
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DownloadKineticBadge(
                        status = status,
                        progress = progress,
                        size = 56.dp
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusChip(
                                text = status.label.uppercase(),
                                containerColor = when {
                                    isCompleted -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                                    isFailed -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                                    else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                },
                                contentColor = when {
                                    isCompleted -> MaterialTheme.colorScheme.onTertiaryContainer
                                    isFailed -> MaterialTheme.colorScheme.onErrorContainer
                                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                                }
                            )
                            Text(
                                text = state.formatLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = snapshot?.title?.takeIf { it.isNotBlank() }
                                ?: record?.title?.takeIf { it.isNotBlank() }
                                ?: state.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!isCompleted && !isFailed) {
                        IconButton(
                            onClick = onCancel,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cancel Download",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (!isFailed) {
                    LiquidShimmerProgressBar(
                        progress = progress,
                        status = status,
                        height = 9.dp
                    )
                    DownloadStageStepper(status = status)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onOpenFullApp,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .weight(0.95f)
                    .height(48.dp)
            ) {
                Text("Open Horizon", maxLines = 1)
            }
            when {
                isCompleted && record != null -> {
                    Button(
                        onClick = { onPlayCompleted(record) },
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        modifier = Modifier
                            .weight(1.25f)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Play Saved File", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                isFailed && MediaEngine.isCookieAuthError(detail) -> {
                    Button(
                        onClick = onOpenSignIn,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1.25f)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Cookie, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sign In Once", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                else -> {
                    Button(
                        onClick = onMinimizeBack,
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .weight(1.25f)
                            .height(48.dp)
                            .testTag("share_keep_watching_button")
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isFailed) "Close" else "Download in Background",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
