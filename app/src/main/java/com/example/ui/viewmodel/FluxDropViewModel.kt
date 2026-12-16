package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.FluxDropApplication
import com.example.data.local.DownloadRecordEntity
import com.example.data.local.SyncedMediaItemEntity
import com.example.data.model.AudioFormatPreset
import com.example.data.model.AudioQualityPreset
import com.example.data.model.CookieStatus
import com.example.data.model.DownloadMode
import com.example.data.model.DownloadRequestConfig
import com.example.data.model.EngineState
import com.example.data.model.EngineUpdateStatus
import com.example.data.model.InspectedMedia
import com.example.data.model.LibraryFilter
import com.example.data.model.ThemeMode
import com.example.data.model.UserSettings
import com.example.data.model.VideoContainer
import com.example.data.model.VideoQualityPreset
import com.example.data.model.YouTubeClientOverride
import com.example.data.repository.LiveJobSnapshot
import com.example.engine.MediaEngine
import com.example.util.InstagramTarget
import com.example.util.UrlExtractor
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface InspectSheetState {
    data object Hidden : InspectSheetState
    data class Loading(val url: String, val platform: String) : InspectSheetState
    data class Ready(
        val media: InspectedMedia,
        val config: DownloadRequestConfig
    ) : InspectSheetState
    data class Error(
        val url: String,
        val platform: String,
        val message: String,
        val isCookieError: Boolean,
        val fallbackConfig: DownloadRequestConfig
    ) : InspectSheetState
}

data class FluxDropUiState(
    val urlInput: String = "",
    val clipboardUrl: String? = null,
    val searchQuery: String = "",
    val libraryFilter: LibraryFilter = LibraryFilter.ALL,
    val engineState: EngineState = EngineState.Uninitialized,
    val settings: UserSettings = UserSettings(),
    val cookieStatus: CookieStatus = CookieStatus(),
    val showCookieManager: Boolean = false,
    val cookieManagerInitialPlatform: String? = null,
    val allDownloads: List<DownloadRecordEntity> = emptyList(),
    val filteredDownloads: List<DownloadRecordEntity> = emptyList(),
    val activeDownloads: List<DownloadRecordEntity> = emptyList(),
    val syncedItems: List<SyncedMediaItemEntity> = emptyList(),
    val liveSnapshots: Map<String, LiveJobSnapshot> = emptyMap(),
    val sheetState: InspectSheetState = InspectSheetState.Hidden,
    val detailLogRecord: DownloadRecordEntity? = null,
    val upstreamYtDlpStatus: String? = null,
    val isCheckingUpstream: Boolean = false,
    val engineUpdateStatus: EngineUpdateStatus? = null,
    val updateBannerDismissed: Boolean = false
)

class FluxDropViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as FluxDropApplication
    private val repository = app.downloadRepository
    private val prefs = app.preferencesRepository
    private val cookieStore = app.cookieStore

    private val _urlInput = MutableStateFlow("")
    private val _clipboardUrl = MutableStateFlow<String?>(null)
    private val _searchQuery = MutableStateFlow("")
    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    private val _sheetState = MutableStateFlow<InspectSheetState>(InspectSheetState.Hidden)
    private val _detailLogRecord = MutableStateFlow<DownloadRecordEntity?>(null)
    private val _cookieManagerState = MutableStateFlow<Pair<Boolean, String?>>(false to null)
    private val _upstreamCheckState = MutableStateFlow<Pair<Boolean, String?>>(false to null)
    private val _engineUpdateStatus = MutableStateFlow<EngineUpdateStatus?>(null)
    private val _updateBannerDismissed = MutableStateFlow(false)

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private var activeInspectJob: Job? = null

    val settingsFlow: StateFlow<UserSettings> = prefs.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = UserSettings()
    )

    init {
        // Automatic read-only launch check for yt-dlp & gallery-dl upstream versions
        viewModelScope.launch {
            val loadedSettings = prefs.settingsFlow.first()
            // Wait until bundled yt-dlp version is initialized so comparison is accurate
            repository.engineState.first { it is EngineState.Ready || it is EngineState.Error }
            if (loadedSettings.autoCheckUpdatesOnLaunch) {
                checkAllEngineUpdates(silent = true)
            }
        }
    }

    private val inputAndFilterFlow = combine(
        _urlInput,
        _clipboardUrl,
        _searchQuery,
        _libraryFilter
    ) { url, clip, query, filter ->
        InputState(url, clip, query, filter)
    }

    private val repoRecordsAndSyncFlow = combine(
        repository.allRecords,
        repository.allSyncedItems,
        repository.liveSnapshots
    ) { records, synced, snapshots ->
        Triple(records, synced, snapshots)
    }

    private val repoAndEngineFlow = combine(
        repository.engineState,
        settingsFlow,
        repoRecordsAndSyncFlow,
        cookieStore.status
    ) { engine, settings, dataTriple, cookieStatus ->
        RepoState(
            engine = engine,
            settings = settings,
            records = dataTriple.first,
            syncedItems = dataTriple.second,
            snapshots = dataTriple.third,
            cookieStatus = cookieStatus
        )
    }

    private val modalAndUpstreamFlow = combine(
        _detailLogRecord,
        _cookieManagerState,
        _upstreamCheckState,
        _engineUpdateStatus,
        _updateBannerDismissed
    ) { logRecord, cookieModal, upstream, updateStatus, dismissed ->
        ModalAndUpstreamState(
            logRecord = logRecord,
            showCookieManager = cookieModal.first,
            cookiePlatformHint = cookieModal.second,
            isCheckingUpstream = upstream.first,
            upstreamStatus = upstream.second,
            engineUpdateStatus = updateStatus,
            updateBannerDismissed = dismissed
        )
    }

    val uiState: StateFlow<FluxDropUiState> = combine(
        inputAndFilterFlow,
        repoAndEngineFlow,
        _sheetState,
        modalAndUpstreamFlow
    ) { input, repo, sheet, modals ->
        val active = repo.records.filter { it.downloadStatus.isActive }
        val filtered = filterRecords(repo.records, input.query, input.filter)
        val freshLogRecord = modals.logRecord?.let { target ->
            repo.records.firstOrNull { it.id == target.id } ?: target
        }
        FluxDropUiState(
            urlInput = input.url,
            clipboardUrl = input.clip,
            searchQuery = input.query,
            libraryFilter = input.filter,
            engineState = repo.engine,
            settings = repo.settings,
            cookieStatus = repo.cookieStatus,
            showCookieManager = modals.showCookieManager,
            cookieManagerInitialPlatform = modals.cookiePlatformHint,
            allDownloads = repo.records,
            filteredDownloads = filtered,
            activeDownloads = active,
            syncedItems = repo.syncedItems,
            liveSnapshots = repo.snapshots,
            sheetState = sheet,
            detailLogRecord = freshLogRecord,
            upstreamYtDlpStatus = modals.upstreamStatus,
            isCheckingUpstream = modals.isCheckingUpstream,
            engineUpdateStatus = modals.engineUpdateStatus,
            updateBannerDismissed = modals.updateBannerDismissed
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FluxDropUiState()
    )

    fun onUrlInputChange(value: String) {
        _urlInput.value = value
    }

    fun onClipboardDetected(rawText: String?) {
        val extracted = UrlExtractor.extractFirstUrl(rawText)
        _clipboardUrl.value = extracted?.takeIf { UrlExtractor.isValidMediaUrl(it) }
    }

    fun applyClipboardUrlAndInspect() {
        val clip = _clipboardUrl.value ?: return
        _urlInput.value = clip
        inspectUrl(clip)
    }

    fun handleIncomingSharedText(rawText: String?) {
        val url = UrlExtractor.extractFirstUrl(rawText)
        if (url == null || !UrlExtractor.isValidMediaUrl(url)) {
            emitMessage("No valid media link found in shared text")
            return
        }
        _urlInput.value = url
        val currentSettings = settingsFlow.value
        if (UrlExtractor.detectInstagramTarget(url) is InstagramTarget.Profile) {
            startInstagramProfileSync(url)
            return
        }
        if (currentSettings.instantShareDownload) {
            startQuickDownload(url)
        } else {
            inspectUrl(url)
        }
    }

    fun inspectCurrentInput() {
        val url = UrlExtractor.extractFirstUrl(_urlInput.value)
        if (url == null || !UrlExtractor.isValidMediaUrl(url)) {
            emitMessage("Enter a valid video/playlist link or Instagram @username")
            return
        }
        _urlInput.value = url
        inspectUrl(url)
    }

    fun inspectUrl(url: String) {
        activeInspectJob?.cancel()

        // Instagram Profile URL -> route straight to our deduplicated Posts+Carousels+Reels engine!
        val igTarget = UrlExtractor.detectInstagramTarget(url)
        if (igTarget is InstagramTarget.Profile) {
            startInstagramProfileSync(igTarget.normalizedUrl)
            return
        }

        val platform = UrlExtractor.detectPlatform(url)
        val isDedicatedPlaylist = UrlExtractor.isYouTubePlaylistUrl(url) &&
            url.contains("/playlist", ignoreCase = true)
        _sheetState.value = InspectSheetState.Loading(url = url, platform = platform)

        activeInspectJob = viewModelScope.launch {
            val defaults = settingsFlow.value

            // Instant (<0.3s) YouTube preview via oEmbed — avoids booting Python just to pick Video/Audio quality!
            val fastPreview = repository.fastFetchYouTubePreview(url)
            if (fastPreview != null) {
                val config = DownloadRequestConfig(
                    url = url,
                    inspectedMedia = fastPreview,
                    mode = if (defaults.defaultMode == DownloadMode.AUDIO) DownloadMode.AUDIO else DownloadMode.VIDEO,
                    videoQuality = defaults.defaultVideoQuality,
                    container = defaults.defaultContainer,
                    audioFormat = defaults.defaultAudioFormat,
                    audioQuality = defaults.defaultAudioQuality,
                    embedThumbnail = defaults.embedThumbnail,
                    embedMetadata = defaults.embedMetadata,
                    embedSubtitles = defaults.embedSubtitles,
                    embedChapters = true,
                    sponsorBlock = defaults.sponsorBlock,
                    downloadWholePlaylist = isDedicatedPlaylist
                )
                _sheetState.value = InspectSheetState.Ready(media = fastPreview, config = config)
                return@launch
            }

            val result = repository.inspectUrl(
                url = url,
                useCookies = defaults.useCookies,
                clientOverride = defaults.youtubeClientOverride,
                customExtractorArgs = defaults.customExtractorArgs
            )
            result.fold(
                onSuccess = { media ->
                    val defaultVideoId = media.videoStreams.firstOrNull()?.formatId
                    val defaultAudioId = media.audioStreams.firstOrNull()?.formatId
                    val config = DownloadRequestConfig(
                        url = url,
                        inspectedMedia = media,
                        mode = if (defaults.defaultMode == DownloadMode.AUDIO) DownloadMode.AUDIO else DownloadMode.VIDEO,
                        videoQuality = defaults.defaultVideoQuality,
                        container = defaults.defaultContainer,
                        audioFormat = defaults.defaultAudioFormat,
                        audioQuality = defaults.defaultAudioQuality,
                        selectedVideoFormatId = defaultVideoId,
                        selectedAudioFormatId = defaultAudioId,
                        embedThumbnail = defaults.embedThumbnail,
                        embedMetadata = defaults.embedMetadata,
                        embedSubtitles = defaults.embedSubtitles,
                        embedChapters = true,
                        sponsorBlock = defaults.sponsorBlock,
                        downloadWholePlaylist = isDedicatedPlaylist
                    )
                    _sheetState.value = InspectSheetState.Ready(media = media, config = config)
                },
                onFailure = { error ->
                    val rawMsg = error.localizedMessage.orEmpty()
                    val isCookie = MediaEngine.isCookieAuthError(rawMsg)
                    val friendlyMsg = when {
                        isDedicatedPlaylist ->
                            "Playlist detected! Choose Video or Audio format below and tap Download Whole Playlist."
                        isCookie ->
                            "This platform requested sign-in cookies (bot check or login wall). Sign in once below, or choose your format to download directly."
                        else ->
                            rawMsg.take(220).ifBlank { "Could not preview streams — pick any format below to download directly." }
                    }
                    val fallback = DownloadRequestConfig(
                        url = url,
                        mode = if (defaults.defaultMode == DownloadMode.AUDIO) DownloadMode.AUDIO else DownloadMode.VIDEO,
                        videoQuality = defaults.defaultVideoQuality,
                        container = defaults.defaultContainer,
                        audioFormat = defaults.defaultAudioFormat,
                        audioQuality = defaults.defaultAudioQuality,
                        embedThumbnail = defaults.embedThumbnail,
                        embedMetadata = defaults.embedMetadata,
                        embedSubtitles = defaults.embedSubtitles,
                        embedChapters = true,
                        sponsorBlock = defaults.sponsorBlock,
                        downloadWholePlaylist = isDedicatedPlaylist
                    )
                    _sheetState.value = InspectSheetState.Error(
                        url = url,
                        platform = platform,
                        message = friendlyMsg,
                        isCookieError = isCookie,
                        fallbackConfig = fallback
                    )
                }
            )
        }
    }

    fun startInstagramProfileSync(rawUrlOrHandle: String) {
        val normalized = UrlExtractor.extractFirstUrl(rawUrlOrHandle) ?: rawUrlOrHandle.trim()
        val igTarget = UrlExtractor.detectInstagramTarget(normalized)
        if (igTarget !is InstagramTarget.Profile) {
            emitMessage("Enter an Instagram profile link or @username")
            return
        }
        val defaults = settingsFlow.value
        val config = DownloadRequestConfig(
            url = igTarget.normalizedUrl,
            mode = DownloadMode.VIDEO
        )
        repository.enqueueDownload(
            config = config,
            showNotifications = defaults.notificationsEnabled,
            useCookies = defaults.useCookies,
            clientOverride = defaults.youtubeClientOverride,
            customExtractorArgs = defaults.customExtractorArgs,
            wifiOnly = defaults.wifiOnlyDownloads
        )
        _urlInput.value = ""
        dismissInspectSheet()
        emitMessage("Syncing @${igTarget.username} (Posts + Carousels + Reels, skipping duplicates)")
    }

    fun startWholePlaylistDownload(rawUrl: String? = null) {
        val candidate = rawUrl ?: _urlInput.value
        val url = UrlExtractor.extractFirstUrl(candidate)
        if (url == null || !UrlExtractor.isYouTubePlaylistUrl(url)) {
            emitMessage("Paste a YouTube playlist URL (with list=...) first")
            return
        }
        val defaults = settingsFlow.value
        val mode = if (defaults.defaultMode == DownloadMode.AUDIO) DownloadMode.AUDIO else DownloadMode.VIDEO
        val config = DownloadRequestConfig(
            url = url,
            mode = mode,
            videoQuality = defaults.defaultVideoQuality,
            container = defaults.defaultContainer,
            audioFormat = defaults.defaultAudioFormat,
            audioQuality = defaults.defaultAudioQuality,
            embedThumbnail = defaults.embedThumbnail,
            embedMetadata = defaults.embedMetadata,
            embedSubtitles = defaults.embedSubtitles,
            embedChapters = true,
            sponsorBlock = defaults.sponsorBlock,
            downloadWholePlaylist = true
        )
        repository.enqueueDownload(
            config = config,
            showNotifications = defaults.notificationsEnabled,
            useCookies = defaults.useCookies,
            clientOverride = defaults.youtubeClientOverride,
            customExtractorArgs = defaults.customExtractorArgs,
            wifiOnly = defaults.wifiOnlyDownloads
        )
        _urlInput.value = ""
        dismissInspectSheet()
        val modeLabel = if (mode == DownloadMode.AUDIO) {
            "Audio (.${defaults.defaultAudioFormat.ext.uppercase()})"
        } else {
            "${defaults.defaultVideoQuality.shortLabel} .${defaults.defaultContainer.ext.uppercase()}"
        }
        emitMessage("Playlist sync queued ($modeLabel + metadata & dedup)")
    }

    fun resyncSource(sourceGroup: String, sourceUrl: String) {
        if (sourceGroup.startsWith("ig_profile:")) {
            startInstagramProfileSync(sourceUrl)
        } else if (sourceGroup.startsWith("yt_playlist:")) {
            startWholePlaylistDownload(sourceUrl)
        } else {
            startQuickDownload(sourceUrl)
        }
    }

    fun startQuickDownload(rawUrl: String? = null) {
        val candidate = rawUrl ?: _urlInput.value
        val url = UrlExtractor.extractFirstUrl(candidate)
        if (url == null || !UrlExtractor.isValidMediaUrl(url)) {
            emitMessage("Enter or paste a valid media link first")
            return
        }
        if (UrlExtractor.detectInstagramTarget(url) is InstagramTarget.Profile) {
            startInstagramProfileSync(url)
            return
        }
        val defaults = settingsFlow.value
        val mode = if (defaults.defaultMode == DownloadMode.AUDIO) DownloadMode.AUDIO else DownloadMode.VIDEO
        val isDedicatedPlaylist = UrlExtractor.isYouTubePlaylistUrl(url) &&
            url.contains("/playlist", ignoreCase = true)
        val config = DownloadRequestConfig(
            url = url,
            mode = mode,
            videoQuality = defaults.defaultVideoQuality,
            container = defaults.defaultContainer,
            audioFormat = defaults.defaultAudioFormat,
            audioQuality = defaults.defaultAudioQuality,
            embedThumbnail = defaults.embedThumbnail,
            embedMetadata = defaults.embedMetadata,
            embedSubtitles = defaults.embedSubtitles,
            embedChapters = true,
            sponsorBlock = defaults.sponsorBlock,
            downloadWholePlaylist = isDedicatedPlaylist
        )
        repository.enqueueDownload(
            config = config,
            showNotifications = defaults.notificationsEnabled,
            useCookies = defaults.useCookies,
            clientOverride = defaults.youtubeClientOverride,
            customExtractorArgs = defaults.customExtractorArgs,
            wifiOnly = defaults.wifiOnlyDownloads
        )
        _urlInput.value = ""
        dismissInspectSheet()
        val label = if (mode == DownloadMode.AUDIO) {
            "${defaults.defaultAudioFormat.label} • ${defaults.defaultAudioQuality.label}"
        } else {
            "${defaults.defaultVideoQuality.shortLabel} • ${defaults.defaultContainer.label}"
        }
        emitMessage(if (isDedicatedPlaylist) "Playlist sync queued ($label)" else "Download queued ($label)")
    }

    fun updateSheetConfig(transform: (DownloadRequestConfig) -> DownloadRequestConfig) {
        var needsStreamFetchUrl: String? = null
        _sheetState.update { state ->
            when (state) {
                is InspectSheetState.Ready -> {
                    val updated = transform(state.config)
                    if (updated.mode == DownloadMode.CUSTOM_STREAMS &&
                        state.media.videoStreams.isEmpty() &&
                        state.media.audioStreams.isEmpty()
                    ) {
                        needsStreamFetchUrl = state.media.url
                    }
                    state.copy(config = updated)
                }
                is InspectSheetState.Error -> state.copy(fallbackConfig = transform(state.fallbackConfig))
                else -> state
            }
        }
        needsStreamFetchUrl?.let { fetchUrl ->
            if (activeInspectJob?.isActive != true) {
                loadFullStreamsForReadySheet(fetchUrl)
            }
        }
    }

    private fun loadFullStreamsForReadySheet(url: String) {
        activeInspectJob = viewModelScope.launch {
            val defaults = settingsFlow.value
            val result = repository.inspectUrl(
                url = url,
                useCookies = defaults.useCookies,
                clientOverride = defaults.youtubeClientOverride,
                customExtractorArgs = defaults.customExtractorArgs
            )
            result.onSuccess { fullMedia ->
                _sheetState.update { state ->
                    if (state is InspectSheetState.Ready && state.media.url == url) {
                        state.copy(
                            media = fullMedia,
                            config = state.config.copy(
                                inspectedMedia = fullMedia,
                                selectedVideoFormatId = state.config.selectedVideoFormatId
                                    ?: fullMedia.videoStreams.firstOrNull()?.formatId,
                                selectedAudioFormatId = state.config.selectedAudioFormatId
                                    ?: fullMedia.audioStreams.firstOrNull()?.formatId
                            )
                        )
                    } else {
                        state
                    }
                }
            }
        }
    }

    fun confirmSheetDownload() {
        val config = when (val state = _sheetState.value) {
            is InspectSheetState.Ready -> state.config
            is InspectSheetState.Error -> state.fallbackConfig
            else -> return
        }
        val defaults = settingsFlow.value
        repository.enqueueDownload(
            config = config,
            showNotifications = defaults.notificationsEnabled,
            useCookies = defaults.useCookies,
            clientOverride = defaults.youtubeClientOverride,
            customExtractorArgs = defaults.customExtractorArgs,
            wifiOnly = defaults.wifiOnlyDownloads
        )
        _urlInput.value = ""
        dismissInspectSheet()
        val label = when (config.mode) {
            DownloadMode.AUDIO -> "${config.audioFormat.label} • ${config.audioQuality.label}"
            DownloadMode.VIDEO -> "${config.videoQuality.shortLabel} • ${config.container.label}"
            DownloadMode.CUSTOM_STREAMS -> "Custom Streams → ${config.container.label}"
        }
        emitMessage(
            if (config.downloadWholePlaylist) {
                "Playlist sync started ($label) — skipping duplicates"
            } else {
                "Download started ($label) — FFmpeg ready"
            }
        )
    }

    fun dismissInspectSheet() {
        activeInspectJob?.cancel()
        _sheetState.value = InspectSheetState.Hidden
    }

    // Cookie Manager actions
    fun openCookieManager(platformHint: String? = null) {
        _cookieManagerState.value = true to platformHint
    }

    fun closeCookieManager() {
        _cookieManagerState.value = false to null
    }

    fun importCookiesFromUri(uri: Uri) {
        viewModelScope.launch {
            cookieStore.importFromUri(uri).fold(
                onSuccess = { status ->
                    prefs.setUseCookies(true)
                    emitMessage("Imported ${status.entryCount} cookies (${status.domains.size} domains)")
                    retryPendingErrorSheetIfOpen()
                },
                onFailure = { err ->
                    emitMessage(err.localizedMessage ?: "Failed to import cookies.txt")
                }
            )
        }
    }

    fun savePastedCookies(rawText: String) {
        viewModelScope.launch {
            cookieStore.saveRawNetscapeCookies(rawText).fold(
                onSuccess = { status ->
                    prefs.setUseCookies(true)
                    closeCookieManager()
                    emitMessage("Saved ${status.entryCount} cookies")
                    retryPendingErrorSheetIfOpen()
                },
                onFailure = { err ->
                    emitMessage(err.localizedMessage ?: "Invalid Netscape cookies format")
                }
            )
        }
    }

    fun syncWebViewCookies(urls: List<String>, siteName: String) {
        viewModelScope.launch {
            cookieStore.syncFromWebView(urls).fold(
                onSuccess = { status ->
                    prefs.setUseCookies(true)
                    closeCookieManager()
                    emitMessage("Synced $siteName cookies (${status.entryCount} total entries)")
                    retryPendingErrorSheetIfOpen()
                },
                onFailure = { err ->
                    emitMessage(err.localizedMessage ?: "No cookies found yet — sign in first")
                }
            )
        }
    }

    fun clearAllCookies() {
        viewModelScope.launch {
            cookieStore.clearAllCookies()
            emitMessage("Cleared saved cookies and browser session")
        }
    }

    private fun retryPendingErrorSheetIfOpen() {
        val current = _sheetState.value
        if (current is InspectSheetState.Error) {
            inspectUrl(current.url)
        }
    }

    fun retryRecord(record: DownloadRecordEntity) {
        val defaults = settingsFlow.value
        val isPlaylist = record.formatSummary.contains("Playlist", ignoreCase = true)
        val config = DownloadRequestConfig(
            url = record.url,
            mode = if (record.isAudioOnly) DownloadMode.AUDIO else DownloadMode.VIDEO,
            videoQuality = defaults.defaultVideoQuality,
            container = defaults.defaultContainer,
            audioFormat = defaults.defaultAudioFormat,
            audioQuality = defaults.defaultAudioQuality,
            embedThumbnail = defaults.embedThumbnail,
            embedMetadata = defaults.embedMetadata,
            embedSubtitles = defaults.embedSubtitles,
            embedChapters = true,
            sponsorBlock = defaults.sponsorBlock,
            downloadWholePlaylist = isPlaylist
        )
        repository.enqueueDownload(
            config = config,
            showNotifications = defaults.notificationsEnabled,
            useCookies = defaults.useCookies,
            clientOverride = defaults.youtubeClientOverride,
            customExtractorArgs = defaults.customExtractorArgs,
            wifiOnly = defaults.wifiOnlyDownloads
        )
        emitMessage("Retrying download…")
    }

    fun cancelDownload(jobId: String) {
        repository.cancelDownload(jobId)
        emitMessage("Cancelling download…")
    }

    fun deleteRecord(record: DownloadRecordEntity, deleteFile: Boolean = true) {
        viewModelScope.launch {
            repository.deleteRecord(record, deleteFile)
            emitMessage(if (deleteFile) "Deleted item and media file" else "Removed from list")
        }
    }

    fun deleteSyncedItem(item: SyncedMediaItemEntity, deleteFile: Boolean = false) {
        viewModelScope.launch {
            repository.deleteSyncedItem(item, deleteFile)
            emitMessage(if (deleteFile) "Deleted file & history entry" else "Removed from history")
        }
    }

    fun clearFinishedHistory() {
        viewModelScope.launch {
            repository.clearFinishedHistory()
            emitMessage("Cleared finished transfer records")
        }
    }

    fun clearSyncedHistory() {
        viewModelScope.launch {
            repository.clearSyncedHistory()
            emitMessage("Cleared download history ledger")
        }
    }

    fun openLogInspector(record: DownloadRecordEntity) {
        _detailLogRecord.value = record
    }

    fun closeLogInspector() {
        _detailLogRecord.value = null
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun onLibraryFilterChange(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun retryEngineInit() {
        repository.initializeEngine()
    }

    fun dismissUpdateBanner() {
        _updateBannerDismissed.value = true
    }

    // Settings mutations
    fun setDefaultMode(mode: DownloadMode) = viewModelScope.launch {
        prefs.setDefaultMode(mode)
    }

    fun setDefaultVideoQuality(preset: VideoQualityPreset) = viewModelScope.launch {
        prefs.setDefaultVideoQuality(preset)
    }

    fun setDefaultContainer(container: VideoContainer) = viewModelScope.launch {
        prefs.setDefaultContainer(container)
    }

    fun setDefaultAudioFormat(format: AudioFormatPreset) = viewModelScope.launch {
        prefs.setDefaultAudioFormat(format)
    }

    fun setDefaultAudioQuality(quality: AudioQualityPreset) = viewModelScope.launch {
        prefs.setDefaultAudioQuality(quality)
    }

    fun setEmbedThumbnail(enabled: Boolean) = viewModelScope.launch {
        prefs.setEmbedThumbnail(enabled)
    }

    fun setEmbedMetadata(enabled: Boolean) = viewModelScope.launch {
        prefs.setEmbedMetadata(enabled)
    }

    fun setEmbedSubtitles(enabled: Boolean) = viewModelScope.launch {
        prefs.setEmbedSubtitles(enabled)
    }

    fun setSponsorBlock(enabled: Boolean) = viewModelScope.launch {
        prefs.setSponsorBlock(enabled)
    }

    fun setUseCookies(enabled: Boolean) = viewModelScope.launch {
        prefs.setUseCookies(enabled)
    }

    fun setInstantShareDownload(enabled: Boolean) = viewModelScope.launch {
        prefs.setInstantShareDownload(enabled)
    }

    fun setNotificationsEnabled(enabled: Boolean) = viewModelScope.launch {
        prefs.setNotificationsEnabled(enabled)
    }

    fun setWifiOnlyDownloads(enabled: Boolean) = viewModelScope.launch {
        prefs.setWifiOnlyDownloads(enabled)
        emitMessage(if (enabled) "Wi-Fi Only mode enabled" else "Mobile data downloads allowed")
    }

    fun setAutoCheckUpdatesOnLaunch(enabled: Boolean) = viewModelScope.launch {
        prefs.setAutoCheckUpdatesOnLaunch(enabled)
    }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch {
        prefs.setThemeMode(mode)
    }

    fun setDynamicColor(enabled: Boolean) = viewModelScope.launch {
        prefs.setDynamicColor(enabled)
    }

    fun setYouTubeClientOverride(override: YouTubeClientOverride) = viewModelScope.launch {
        prefs.setYouTubeClientOverride(override)
        emitMessage("YouTube extractor strategy: ${override.label}")
    }

    fun setCustomExtractorArgs(args: String) = viewModelScope.launch {
        prefs.setCustomExtractorArgs(args)
        emitMessage(if (args.isBlank()) "Cleared custom extractor args" else "Saved custom extractor args")
    }

    fun checkAllEngineUpdates(silent: Boolean = false) {
        if (_upstreamCheckState.value.first) return
        _upstreamCheckState.value = true to "Checking yt-dlp & gallery-dl releases…"
        viewModelScope.launch {
            val status = repository.checkAllUpstreamVersions()
            _engineUpdateStatus.value = status
            _upstreamCheckState.value = false to status.summaryMessage
            if (!silent && !status.summaryMessage.isNullOrBlank()) {
                emitMessage(status.summaryMessage)
            }
        }
    }

    fun checkUpstreamYtDlpVersion() {
        checkAllEngineUpdates(silent = false)
    }

    private fun emitMessage(message: String) {
        _snackbarMessages.tryEmit(message)
    }

    private fun filterRecords(
        records: List<DownloadRecordEntity>,
        query: String,
        filter: LibraryFilter
    ): List<DownloadRecordEntity> {
        val trimmed = query.trim().lowercase()
        return records.filter { rec ->
            val matchesFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.VIDEO -> !rec.isAudioOnly
                LibraryFilter.AUDIO -> rec.isAudioOnly
                LibraryFilter.ACTIVE -> rec.downloadStatus.isActive
                LibraryFilter.FAILED -> rec.downloadStatus == com.example.data.model.DownloadStatus.FAILED ||
                    rec.downloadStatus == com.example.data.model.DownloadStatus.CANCELLED
            }
            val matchesQuery = trimmed.isEmpty() ||
                rec.title.lowercase().contains(trimmed) ||
                rec.uploader.lowercase().contains(trimmed) ||
                rec.platform.lowercase().contains(trimmed) ||
                rec.formatSummary.lowercase().contains(trimmed)
            matchesFilter && matchesQuery
        }
    }

    private data class InputState(
        val url: String,
        val clip: String?,
        val query: String,
        val filter: LibraryFilter
    )

    private data class RepoState(
        val engine: EngineState,
        val settings: UserSettings,
        val records: List<DownloadRecordEntity>,
        val syncedItems: List<SyncedMediaItemEntity>,
        val snapshots: Map<String, LiveJobSnapshot>,
        val cookieStatus: CookieStatus
    )

    private data class ModalAndUpstreamState(
        val logRecord: DownloadRecordEntity?,
        val showCookieManager: Boolean,
        val cookiePlatformHint: String?,
        val isCheckingUpstream: Boolean,
        val upstreamStatus: String?,
        val engineUpdateStatus: EngineUpdateStatus?,
        val updateBannerDismissed: Boolean
    )
}
