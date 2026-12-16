package com.example.data.repository

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadRecordEntity
import com.example.data.local.SyncedMediaDao
import com.example.data.local.SyncedMediaItemEntity
import com.example.data.model.DownloadMode
import com.example.data.model.DownloadRequestConfig
import com.example.data.model.DownloadStatus
import com.example.data.model.EngineState
import com.example.data.model.EngineUpdateStatus
import com.example.data.model.InspectedMedia
import com.example.data.model.YouTubeClientOverride
import com.example.engine.DownloadEngineException
import com.example.engine.FastYouTubeEngine
import com.example.engine.InstagramEngine
import com.example.engine.InstagramMediaItem
import com.example.engine.MediaEngine
import com.example.engine.WebViewYouTubeExtractor
import com.example.service.DownloadForegroundService
import com.example.util.DeviceSafeguards
import com.example.util.Formatters
import com.example.util.InstagramTarget
import com.example.util.MediaStorePublisher
import com.example.util.UrlExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

data class LiveJobSnapshot(
    val jobId: String,
    val title: String,
    val status: DownloadStatus,
    val statusDetail: String,
    val progress: Float,
    val etaSeconds: Long,
    val usedFfmpegMerge: Boolean,
    val recentLogs: List<String>
)

class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao,
    private val syncedMediaDao: SyncedMediaDao,
    val mediaEngine: MediaEngine,
    val instagramEngine: InstagramEngine,
    val fastYouTubeEngine: FastYouTubeEngine = FastYouTubeEngine(context, null),
    val webViewYouTubeExtractor: WebViewYouTubeExtractor = WebViewYouTubeExtractor(context, fastYouTubeEngine)
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrencySemaphore = Semaphore(permits = 2)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

    private val _liveSnapshots = MutableStateFlow<Map<String, LiveJobSnapshot>>(emptyMap())
    val liveSnapshots: StateFlow<Map<String, LiveJobSnapshot>> = _liveSnapshots.asStateFlow()

    val allRecords: Flow<List<DownloadRecordEntity>> = dao.observeAllRecords()
    val allSyncedItems: Flow<List<SyncedMediaItemEntity>> = syncedMediaDao.observeAllSyncedItems()
    val engineState: StateFlow<EngineState> = mediaEngine.engineState

    init {
        scope.launch {
            dao.resetStaleActiveJobs()
            cleanupOrphanedCaches()
            mediaEngine.ensureInitialized()
        }
    }

    private fun cleanupOrphanedCaches() {
        runCatching {
            File(context.cacheDir, "downloads").deleteRecursively()
            File(context.cacheDir, "ytdlp_cookies").deleteRecursively()
        }
    }

    fun initializeEngine() {
        scope.launch {
            mediaEngine.ensureInitialized()
        }
    }

    suspend fun checkUpstreamYtDlpVersion(): Result<String> {
        return mediaEngine.checkLatestUpstreamYtDlpVersion()
    }

    /**
     * Performs read-only GitHub Releases API checks for BOTH yt-dlp and gallery-dl upstream versions
     * (strictly compliant with Google Play System Integrity — never downloads remote executables).
     */
    suspend fun checkAllUpstreamVersions(): EngineUpdateStatus = coroutineScope {
        val bundled = (engineState.value as? EngineState.Ready)?.ytDlpVersion.orEmpty()
        val ytDeferred = async { mediaEngine.checkLatestUpstreamYtDlpVersion().getOrNull() }
        val igDeferred = async { instagramEngine.checkLatestGalleryDlVersion().getOrNull() }

        val latestYt = ytDeferred.await()
        val latestGallery = igDeferred.await()

        val ytHasUpdate = !latestYt.isNullOrBlank() &&
            bundled.isNotBlank() &&
            bundled != "bundled" &&
            !bundled.contains(latestYt, ignoreCase = true)

        val parts = buildList {
            if (!latestYt.isNullOrBlank()) {
                val ytTag = if (ytHasUpdate) "$latestYt (newer than $bundled)" else "$latestYt (current)"
                add("yt-dlp: $ytTag")
            }
            if (!latestGallery.isNullOrBlank()) {
                add("Instagram / gallery-dl ref: $latestGallery")
            }
        }
        val summary = if (parts.isEmpty()) {
            "Could not reach GitHub Releases API (offline or rate-limited)."
        } else {
            parts.joinToString(" • ")
        }

        EngineUpdateStatus(
            bundledYtDlp = bundled.ifBlank { "bundled" },
            latestYtDlp = latestYt,
            latestGalleryDl = latestGallery,
            hasNewerUpstream = ytHasUpdate,
            summaryMessage = summary
        )
    }

    suspend fun fastFetchYouTubePreview(url: String): InspectedMedia? {
        return mediaEngine.fastFetchYouTubePreview(url)
    }

    suspend fun inspectUrl(
        url: String,
        useCookies: Boolean = true,
        clientOverride: YouTubeClientOverride = YouTubeClientOverride.AUTO,
        customExtractorArgs: String = ""
    ): Result<InspectedMedia> {
        return mediaEngine.inspectUrl(
            rawUrl = url,
            useCookies = useCookies,
            clientOverride = clientOverride,
            customExtractorArgs = customExtractorArgs
        )
    }

    fun enqueueDownload(
        config: DownloadRequestConfig,
        showNotifications: Boolean = true,
        useCookies: Boolean = true,
        clientOverride: YouTubeClientOverride = YouTubeClientOverride.AUTO,
        customExtractorArgs: String = "",
        wifiOnly: Boolean = false
    ): String {
        val jobId = UUID.randomUUID().toString()
        val igTarget = UrlExtractor.detectInstagramTarget(config.url)
        val isYtPlaylist = config.downloadWholePlaylist && UrlExtractor.isYouTubePlaylistUrl(config.url)
        val inspected = config.inspectedMedia
        val platform = inspected?.platform ?: UrlExtractor.detectPlatform(config.url)

        val initialTitle = when {
            igTarget is InstagramTarget.Profile -> "Instagram Profile: @${igTarget.username}"
            isYtPlaylist -> inspected?.title?.let { "Playlist: $it" } ?: "YouTube Playlist Sync…"
            inspected != null -> inspected.title
            else -> "Preparing $platform media…"
        }
        val initialUploader = when {
            igTarget is InstagramTarget.Profile -> "@${igTarget.username}"
            inspected != null -> inspected.uploader
            else -> platform
        }
        val isAudio = config.mode == DownloadMode.AUDIO
        val containerExt = if (isAudio) config.audioFormat.ext else config.container.ext
        val mimeType = if (isAudio) config.audioFormat.mimeType else config.container.mimeType
        val formatSummary = when {
            igTarget is InstagramTarget.Profile -> "Profile Sync • Posts + Reels + Carousels"
            isYtPlaylist -> "Whole Playlist • ${buildFormatSummary(config)}"
            else -> buildFormatSummary(config)
        }

        val record = DownloadRecordEntity(
            id = jobId,
            url = config.url,
            title = initialTitle,
            uploader = initialUploader,
            platform = platform,
            thumbnailUrl = inspected?.thumbnailUrl,
            formatSummary = formatSummary,
            containerExt = containerExt,
            mimeType = mimeType,
            isAudioOnly = isAudio,
            usedFfmpegMerge = isAudio || config.mode == DownloadMode.CUSTOM_STREAMS,
            status = DownloadStatus.QUEUED.name,
            statusDetail = "Queued…",
            progress = 0f,
            etaSeconds = 0L,
            fileSizeBytes = 0L,
            durationSeconds = inspected?.durationSeconds ?: 0L,
            mediaStoreUri = null,
            localPath = null,
            errorMessage = null,
            consoleLog = ""
        )

        val job = scope.launch {
            dao.upsert(record)
            updateLiveSnapshot(
                jobId = jobId,
                title = initialTitle,
                status = DownloadStatus.QUEUED,
                detail = "Queued…",
                progress = 0f,
                etaSeconds = 0L,
                usedFfmpeg = record.usedFfmpegMerge,
                logLine = "[FluxDrop] Queued: ${config.url}"
            )
            if (showNotifications) {
                DownloadForegroundService.startOrUpdate(
                    context = context,
                    jobId = jobId,
                    title = initialTitle,
                    detail = "Starting download…",
                    progressPercent = 0,
                    indeterminate = true
                )
            }

            var wakeLock: PowerManager.WakeLock? = null
            try {
                // Mobile Device Safeguards: Wi-Fi Only + Free Storage Check
                if (wifiOnly && !DeviceSafeguards.isOnUnmeteredWifi(context)) {
                    dao.markFailedOrCancelled(
                        id = jobId,
                        status = DownloadStatus.FAILED.name,
                        statusDetail = "Paused — Wi-Fi Only enabled",
                        errorMessage = "Wi-Fi Only mode is turned on in Settings. Connect to Wi-Fi or turn off Wi-Fi Only to download on mobile data.",
                        consoleLog = "[Safeguard] Blocked because device is not on unmetered Wi-Fi."
                    )
                    return@launch
                }
                if (!DeviceSafeguards.hasSufficientStorage(context)) {
                    val free = DeviceSafeguards.availableStorageLabel(context)
                    dao.markFailedOrCancelled(
                        id = jobId,
                        status = DownloadStatus.FAILED.name,
                        statusDetail = "Low device storage",
                        errorMessage = "Low storage space ($free free). Free at least 150 MB so downloads and FFmpeg merges don't fail.",
                        consoleLog = "[Safeguard] Insufficient free storage: $free"
                    )
                    return@launch
                }

                concurrencySemaphore.withPermit {
                    if (cancelledIds.contains(jobId)) {
                        handleCancellation(jobId)
                        return@withPermit
                    }

                    wakeLock = acquireWakeLock(jobId)

                    when {
                        igTarget is InstagramTarget.Profile -> {
                            executeInstagramProfileSync(
                                jobId = jobId,
                                target = igTarget,
                                useCookies = useCookies,
                                showNotifications = showNotifications
                            )
                        }
                        igTarget is InstagramTarget.SingleMedia -> {
                            val handled = executeInstagramSingleWithFallback(
                                jobId = jobId,
                                target = igTarget,
                                config = config,
                                useCookies = useCookies,
                                showNotifications = showNotifications
                            )
                            if (!handled && !cancelledIds.contains(jobId)) {
                                // Backup Plan: seamlessly hand off to yt-dlp engine!
                                updateLiveSnapshot(
                                    jobId = jobId,
                                    title = initialTitle,
                                    status = DownloadStatus.FETCHING_INFO,
                                    detail = "Switching to yt-dlp backup engine…",
                                    progress = 0.05f,
                                    etaSeconds = 0L,
                                    usedFfmpeg = false,
                                    logLine = "[FluxDrop] Native IG engine fell back → yt-dlp backup engine"
                                )
                                executeStandardSingleDownload(
                                    jobId = jobId,
                                    config = config,
                                    initialTitle = initialTitle,
                                    isAudio = isAudio,
                                    containerExt = containerExt,
                                    useCookies = useCookies,
                                    clientOverride = clientOverride,
                                    customExtractorArgs = customExtractorArgs,
                                    showNotifications = showNotifications
                                )
                            }
                        }
                        isYtPlaylist -> {
                            executeYouTubePlaylistDownload(
                                jobId = jobId,
                                config = config,
                                useCookies = useCookies,
                                clientOverride = clientOverride,
                                customExtractorArgs = customExtractorArgs,
                                showNotifications = showNotifications
                            )
                        }
                        else -> {
                            executeStandardSingleDownload(
                                jobId = jobId,
                                config = config,
                                initialTitle = initialTitle,
                                isAudio = isAudio,
                                containerExt = containerExt,
                                useCookies = useCookies,
                                clientOverride = clientOverride,
                                customExtractorArgs = customExtractorArgs,
                                showNotifications = showNotifications
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                handleCancellation(jobId)
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected error in download job $jobId", e)
                val log = _liveSnapshots.value[jobId]?.recentLogs?.joinToString("\n").orEmpty()
                dao.markFailedOrCancelled(
                    id = jobId,
                    status = DownloadStatus.FAILED.name,
                    statusDetail = "Download failed",
                    errorMessage = parseFriendlyError(e.message),
                    consoleLog = log
                )
            } finally {
                releaseWakeLock(wakeLock)
                mediaEngine.cleanupStagingDir(jobId)
                activeJobs.remove(jobId)
                cancelledIds.remove(jobId)
                _liveSnapshots.update { it - jobId }
                if (activeJobs.isEmpty()) {
                    DownloadForegroundService.stopService(context)
                }
            }
        }

        activeJobs[jobId] = job
        return jobId
    }

    /**
     * Syncs a full Instagram profile across Posts tab + Carousels + Reels tab,
     * skipping anything already recorded in Room synced_media_items.
     */
    private suspend fun executeInstagramProfileSync(
        jobId: String,
        target: InstagramTarget.Profile,
        useCookies: Boolean,
        showNotifications: Boolean
    ) {
        val logBuilder = StringBuilder()
        val displayTitle = "Instagram @${target.username}"
        val sourceGroup = "ig_profile:${target.username.lowercase(Locale.US)}"

        dao.updateProgress(
            id = jobId,
            status = DownloadStatus.FETCHING_INFO.name,
            statusDetail = "Scanning @${target.username} Posts, Carousels & Reels…",
            progress = 0.04f,
            etaSeconds = 0L,
            usedFfmpegMerge = false
        )

        val profileResult = instagramEngine.fetchFullProfile(
            username = target.username,
            useCookies = useCookies
        ) { statusLine ->
            logBuilder.appendLine("[IG-Sync] $statusLine")
            updateLiveSnapshot(
                jobId = jobId,
                title = displayTitle,
                status = DownloadStatus.FETCHING_INFO,
                detail = statusLine,
                progress = 0.08f,
                etaSeconds = 0L,
                usedFfmpeg = false,
                logLine = "[IG-Sync] $statusLine"
            )
            if (showNotifications) {
                DownloadForegroundService.startOrUpdate(
                    context = context,
                    jobId = jobId,
                    title = displayTitle,
                    detail = statusLine,
                    progressPercent = 8,
                    indeterminate = true
                )
            }
        }

        val bundle = profileResult.getOrElse { err ->
            dao.markFailedOrCancelled(
                id = jobId,
                status = DownloadStatus.FAILED.name,
                statusDetail = "Instagram profile sync failed",
                errorMessage = err.message ?: "Could not load Instagram profile.",
                consoleLog = logBuilder.toString().trim()
            )
            return
        }

        dao.updateMetadata(
            id = jobId,
            title = "${bundle.fullName} (@${bundle.username})",
            uploader = "@${bundle.username}",
            platform = "Instagram",
            thumbnailUrl = bundle.avatarUrl ?: bundle.items.firstOrNull()?.thumbnailUrl,
            durationSeconds = 0L
        )

        val existingKeys = syncedMediaDao.getKeysForSourceGroup(sourceGroup).toHashSet()
        val newItems = bundle.items.filterNot { existingKeys.contains(it.canonicalKey) }
        val skippedCount = bundle.items.size - newItems.size

        logBuilder.appendLine(
            "[IG-Sync] Found ${bundle.items.size} total items " +
                "(Posts: ${bundle.postsTabCount}, Reels: ${bundle.reelsTabCount}, Carousels: ${bundle.carouselsExpandedCount}). " +
                "New: ${newItems.size}, Already synced: $skippedCount."
        )

        if (newItems.isEmpty()) {
            val detail = "Already up to date • $skippedCount items already synced"
            dao.markCompleted(
                id = jobId,
                status = DownloadStatus.COMPLETED.name,
                statusDetail = detail,
                fileSizeBytes = 0L,
                mimeType = "video/mp4",
                containerExt = "mp4",
                usedFfmpegMerge = false,
                mediaStoreUri = null,
                localPath = "Pictures & Movies / FluxDrop",
                consoleLog = logBuilder.toString().trim(),
                completedAt = System.currentTimeMillis()
            )
            if (showNotifications) {
                DownloadForegroundService.notifyCompleted(context, displayTitle, detail)
            }
            return
        }

        val stagingDir = File(context.cacheDir, "downloads/$jobId").apply { mkdirs() }
        var savedCount = 0
        var failedCount = 0
        var totalBytes = 0L
        var lastSavedUri: String? = null
        var lastSavedPath: String? = null
        var lastMime = "video/mp4"

        for ((idx, item) in newItems.withIndex()) {
            coroutineContext.ensureActive()
            if (cancelledIds.contains(jobId)) {
                handleCancellation(jobId)
                return
            }

            val frac = 0.1f + (idx.toFloat() / newItems.size.coerceAtLeast(1)) * 0.88f
            val stepDetail = "Syncing ${idx + 1}/${newItems.size} (${item.sourceTag}) • $skippedCount skipped"
            updateLiveSnapshot(
                jobId = jobId,
                title = displayTitle,
                status = DownloadStatus.DOWNLOADING,
                detail = stepDetail,
                progress = frac,
                etaSeconds = 0L,
                usedFfmpeg = false,
                logLine = "[IG-Sync] ${idx + 1}/${newItems.size}: ${item.shortcode}#${item.slideIndex} (${item.sourceTag})"
            )
            dao.updateProgress(
                id = jobId,
                status = DownloadStatus.DOWNLOADING.name,
                statusDetail = stepDetail,
                progress = frac,
                etaSeconds = 0L,
                usedFfmpegMerge = false
            )
            if (showNotifications) {
                DownloadForegroundService.startOrUpdate(
                    context = context,
                    jobId = jobId,
                    title = displayTitle,
                    detail = stepDetail,
                    progressPercent = (frac * 100).toInt().coerceIn(0, 100),
                    indeterminate = false
                )
            }

            val dlResult = instagramEngine.downloadMediaItem(item, stagingDir)
            dlResult.fold(
                onSuccess = { file ->
                    val mime = if (item.isVideo) "video/mp4" else "image/jpeg"
                    val ext = if (item.isVideo) "mp4" else "jpg"
                    val safeName = Formatters.sanitizeFileName(
                        "${bundle.username}_${item.shortcode}_${item.slideIndex + 1}",
                        68
                    ) + ".$ext"
                    val loc = MediaStorePublisher.publishToDeviceLibrary(
                        context = context,
                        sourceFile = file,
                        displayName = safeName,
                        mimeType = mime,
                        isAudioOnly = false,
                        isPhoto = !item.isVideo
                    )
                    val bytes = file.length()
                    totalBytes += bytes
                    savedCount++
                    lastSavedUri = loc.contentUri
                    lastSavedPath = loc.localPath
                    lastMime = mime
                    runCatching { file.delete() }

                    syncedMediaDao.upsert(
                        SyncedMediaItemEntity(
                            mediaKey = item.canonicalKey,
                            sourceGroup = sourceGroup,
                            sourceUrl = target.normalizedUrl,
                            sourceTitle = "@${bundle.username}",
                            itemTitle = item.caption.take(90),
                            mediaType = if (item.isVideo) "VIDEO" else "PHOTO",
                            sourceTag = item.sourceTag,
                            platform = "Instagram",
                            thumbnailUrl = item.thumbnailUrl ?: bundle.avatarUrl,
                            contentUri = loc.contentUri,
                            localPath = loc.localPath,
                            mimeType = mime,
                            fileSizeBytes = bytes
                        )
                    )
                },
                onFailure = { err ->
                    failedCount++
                    logBuilder.appendLine("[IG-Sync Warn] Skipped ${item.shortcode}#${item.slideIndex}: ${err.message}")
                }
            )
        }

        if (savedCount == 0 && failedCount > 0) {
            dao.markFailedOrCancelled(
                id = jobId,
                status = DownloadStatus.FAILED.name,
                statusDetail = "Profile sync failed",
                errorMessage = "Could not download media files from @${bundle.username}. Check network or refresh Instagram cookies.",
                consoleLog = logBuilder.toString().trim()
            )
            return
        }

        val summary = buildString {
            append("Synced $savedCount new")
            if (skippedCount > 0) append(" • $skippedCount skipped")
            if (failedCount > 0) append(" • $failedCount failed")
            append(" • ${Formatters.formatFileSize(totalBytes)}")
        }
        dao.markCompleted(
            id = jobId,
            status = DownloadStatus.COMPLETED.name,
            statusDetail = summary,
            fileSizeBytes = totalBytes,
            mimeType = lastMime,
            containerExt = if (lastMime.startsWith("image")) "jpg" else "mp4",
            usedFfmpegMerge = false,
            mediaStoreUri = lastSavedUri,
            localPath = lastSavedPath,
            consoleLog = logBuilder.toString().trim(),
            completedAt = System.currentTimeMillis()
        )
        if (showNotifications) {
            DownloadForegroundService.notifyCompleted(context, displayTitle, summary)
        }
    }

    /**
     * Handles single Instagram Reel, Post, or full multi-slide Carousel using the native InstagramEngine.
     * Returns true if handled completely, or false to trigger automatic backup fallback to yt-dlp.
     */
    private suspend fun executeInstagramSingleWithFallback(
        jobId: String,
        target: InstagramTarget.SingleMedia,
        config: DownloadRequestConfig,
        useCookies: Boolean,
        showNotifications: Boolean
    ): Boolean {
        // If the user explicitly asked for Audio conversion (e.g. Reel -> MP3), yt-dlp + FFmpeg handles it directly!
        if (config.mode == DownloadMode.AUDIO) {
            return false
        }

        val title = config.inspectedMedia?.title ?: "Instagram Media"
        updateLiveSnapshot(
            jobId = jobId,
            title = title,
            status = DownloadStatus.FETCHING_INFO,
            detail = "Extracting Instagram reel / carousel slides…",
            progress = 0.08f,
            etaSeconds = 0L,
            usedFfmpeg = false,
            logLine = "[IG-Engine] Inspecting ${target.url}"
        )

        val fetched = instagramEngine.fetchSingleMedia(
            rawUrl = target.url,
            shortcodeHint = target.shortcode,
            useCookies = useCookies
        ).getOrNull()

        if (fetched.isNullOrEmpty()) {
            return false
        }

        val stagingDir = File(context.cacheDir, "downloads/$jobId").apply { mkdirs() }
        val logBuilder = StringBuilder()
        logBuilder.appendLine("[IG-Engine] Extracted ${fetched.size} slide(s) from ${target.url}")

        val firstItem = fetched.first()
        val resolvedTitle = firstItem.caption.ifBlank { title }.take(80)
        dao.updateMetadata(
            id = jobId,
            title = resolvedTitle,
            uploader = "@${firstItem.uploader}",
            platform = "Instagram",
            thumbnailUrl = firstItem.thumbnailUrl,
            durationSeconds = 0L
        )

        var savedCount = 0
        var totalBytes = 0L
        var lastUri: String? = null
        var lastPath: String? = null
        var lastMime = "video/mp4"

        for ((idx, item) in fetched.withIndex()) {
            coroutineContext.ensureActive()
            if (cancelledIds.contains(jobId)) {
                handleCancellation(jobId)
                return true
            }

            val frac = 0.15f + (idx.toFloat() / fetched.size.coerceAtLeast(1)) * 0.80f
            val detail = if (fetched.size > 1) {
                "Saving carousel slide ${idx + 1}/${fetched.size}…"
            } else {
                "Downloading ${item.sourceTag}…"
            }
            updateLiveSnapshot(
                jobId = jobId,
                title = resolvedTitle,
                status = DownloadStatus.DOWNLOADING,
                detail = detail,
                progress = frac,
                etaSeconds = 0L,
                usedFfmpeg = false,
                logLine = "[IG-Engine] Downloading slide ${idx + 1}/${fetched.size} (${item.sourceTag})"
            )
            dao.updateProgress(
                id = jobId,
                status = DownloadStatus.DOWNLOADING.name,
                statusDetail = detail,
                progress = frac,
                etaSeconds = 0L,
                usedFfmpegMerge = false
            )

            val dl = instagramEngine.downloadMediaItem(item, stagingDir)
            dl.onSuccess { file ->
                val mime = if (item.isVideo) "video/mp4" else "image/jpeg"
                val ext = if (item.isVideo) "mp4" else "jpg"
                val safeName = Formatters.sanitizeFileName(
                    "${item.uploader}_${item.shortcode}_${idx + 1}",
                    68
                ) + ".$ext"
                val loc = MediaStorePublisher.publishToDeviceLibrary(
                    context = context,
                    sourceFile = file,
                    displayName = safeName,
                    mimeType = mime,
                    isAudioOnly = false,
                    isPhoto = !item.isVideo
                )
                val bytes = file.length()
                totalBytes += bytes
                savedCount++
                lastUri = loc.contentUri
                lastPath = loc.localPath
                lastMime = mime
                runCatching { file.delete() }

                syncedMediaDao.upsert(
                    SyncedMediaItemEntity(
                        mediaKey = item.canonicalKey,
                        sourceGroup = "single",
                        sourceUrl = target.url,
                        sourceTitle = "@${item.uploader}",
                        itemTitle = if (fetched.size > 1) "${resolvedTitle.take(60)} (${idx + 1}/${fetched.size})" else resolvedTitle,
                        mediaType = if (item.isVideo) "VIDEO" else "PHOTO",
                        sourceTag = item.sourceTag,
                        platform = "Instagram",
                        thumbnailUrl = item.thumbnailUrl,
                        contentUri = loc.contentUri,
                        localPath = loc.localPath,
                        mimeType = mime,
                        fileSizeBytes = bytes
                    )
                )
            }.onFailure { err ->
                logBuilder.appendLine("[IG-Engine Warn] Slide ${idx + 1} failed: ${err.message}")
            }
        }

        if (savedCount == 0) {
            return false // trigger yt-dlp backup plan!
        }

        val doneDetail = if (savedCount > 1) {
            "Saved $savedCount carousel items • ${Formatters.formatFileSize(totalBytes)}"
        } else {
            "Saved ${firstItem.sourceTag} • ${Formatters.formatFileSize(totalBytes)}"
        }
        dao.markCompleted(
            id = jobId,
            status = DownloadStatus.COMPLETED.name,
            statusDetail = doneDetail,
            fileSizeBytes = totalBytes,
            mimeType = lastMime,
            containerExt = if (lastMime.startsWith("image")) "jpg" else "mp4",
            usedFfmpegMerge = false,
            mediaStoreUri = lastUri,
            localPath = lastPath,
            consoleLog = logBuilder.toString().trim(),
            completedAt = System.currentTimeMillis()
        )
        if (showNotifications) {
            DownloadForegroundService.notifyCompleted(context, resolvedTitle, doneDetail)
        }
        return true
    }

    /**
     * Downloads an entire YouTube playlist (Video or Audio conversion) with subtitles, chapters,
     * metadata, cover art, per-item deduplication, and resilient backup retries.
     */
    private suspend fun executeYouTubePlaylistDownload(
        jobId: String,
        config: DownloadRequestConfig,
        useCookies: Boolean,
        clientOverride: YouTubeClientOverride,
        customExtractorArgs: String,
        showNotifications: Boolean
    ) {
        val logBuilder = StringBuilder()
        dao.updateProgress(
            id = jobId,
            status = DownloadStatus.FETCHING_INFO.name,
            statusDetail = "Scanning playlist tracks with yt-dlp…",
            progress = 0.04f,
            etaSeconds = 0L,
            usedFfmpegMerge = false
        )
        updateLiveSnapshot(
            jobId = jobId,
            title = "YouTube Playlist",
            status = DownloadStatus.FETCHING_INFO,
            detail = "Scanning playlist tracks with yt-dlp…",
            progress = 0.04f,
            etaSeconds = 0L,
            usedFfmpeg = false,
            logLine = "[Playlist] Enumerating ${config.url}"
        )

        val playlist = mediaEngine.inspectPlaylist(
            rawUrl = config.url,
            useCookies = useCookies,
            clientOverride = clientOverride,
            customExtractorArgs = customExtractorArgs
        ).getOrElse { err ->
            dao.markFailedOrCancelled(
                id = jobId,
                status = DownloadStatus.FAILED.name,
                statusDetail = "Playlist inspection failed",
                errorMessage = parseFriendlyError(err.message),
                consoleLog = logBuilder.toString().trim()
            )
            return
        }

        val sourceGroup = "yt_playlist:${playlist.playlistId}"
        val isAudio = config.mode == DownloadMode.AUDIO
        val playlistTitle = playlist.title
        dao.updateMetadata(
            id = jobId,
            title = "Playlist: $playlistTitle (${playlist.entries.size} items)",
            uploader = playlist.uploader,
            platform = "YouTube",
            thumbnailUrl = playlist.entries.firstOrNull()?.thumbnailUrl,
            durationSeconds = playlist.entries.sumOf { it.durationSeconds }
        )

        val existingKeys = syncedMediaDao.getKeysForSourceGroup(sourceGroup).toHashSet()
        var savedCount = 0
        var skippedCount = 0
        var failedCount = 0
        var totalBytes = 0L
        var anyFfmpeg = isAudio
        var lastUri: String? = null
        var lastPath: String? = null
        var lastMime = if (isAudio) config.audioFormat.mimeType else config.container.mimeType
        var lastExt = if (isAudio) config.audioFormat.ext else config.container.ext

        val totalEntries = playlist.entries.size
        for ((index, entry) in playlist.entries.withIndex()) {
            coroutineContext.ensureActive()
            if (cancelledIds.contains(jobId)) {
                handleCancellation(jobId)
                return
            }

            val dedupKey = "yt:${entry.videoId}:${config.mode.name}:${if (isAudio) config.audioFormat.ext else config.container.ext}"
            if (existingKeys.contains(dedupKey)) {
                skippedCount++
                logBuilder.appendLine("[Playlist] Skipped already-downloaded: ${entry.title}")
                continue
            }

            val itemJobId = "${jobId}_$index"
            val itemConfig = config.copy(
                url = entry.url,
                inspectedMedia = null,
                downloadWholePlaylist = false
            )
            val baseProgress = index.toFloat() / totalEntries.coerceAtLeast(1)
            val stepProgress = 1f / totalEntries.coerceAtLeast(1)

            val trackResult = executeWithThumbnailBackup(
                jobId = itemJobId,
                config = itemConfig,
                useCookies = useCookies,
                clientOverride = clientOverride,
                customExtractorArgs = customExtractorArgs
            ) { update ->
                val overall = (baseProgress + update.progress * stepProgress).coerceIn(0f, 0.99f)
                val detail = "Track ${index + 1}/$totalEntries • ${entry.title.take(28)} (${update.statusDetail})"
                updateLiveSnapshot(
                    jobId = jobId,
                    title = "Playlist: $playlistTitle",
                    status = update.status,
                    detail = detail,
                    progress = overall,
                    etaSeconds = update.etaSeconds,
                    usedFfmpeg = update.usedFfmpegMerge,
                    logLine = update.logLine
                )
                if (showNotifications) {
                    DownloadForegroundService.startOrUpdate(
                        context = context,
                        jobId = jobId,
                        title = "Playlist ($savedCount/$totalEntries): $playlistTitle",
                        detail = detail,
                        progressPercent = (overall * 100).toInt().coerceIn(0, 100),
                        indeterminate = false
                    )
                }
            }

            trackResult.fold(
                onSuccess = { exec ->
                    anyFfmpeg = anyFfmpeg || exec.usedFfmpegMerge
                    val finalExt = exec.outputFile.extension.ifBlank { lastExt }
                    val cleanTitle = Formatters.sanitizeFileName(entry.title, 72)
                    val savedLoc = MediaStorePublisher.publishToDeviceLibrary(
                        context = context,
                        sourceFile = exec.outputFile,
                        displayName = "$cleanTitle.$finalExt",
                        mimeType = exec.mimeType,
                        isAudioOnly = isAudio
                    )
                    totalBytes += exec.fileSizeBytes
                    savedCount++
                    lastUri = savedLoc.contentUri
                    lastPath = savedLoc.localPath
                    lastMime = exec.mimeType
                    lastExt = finalExt

                    syncedMediaDao.upsert(
                        SyncedMediaItemEntity(
                            mediaKey = dedupKey,
                            sourceGroup = sourceGroup,
                            sourceUrl = config.url,
                            sourceTitle = playlistTitle,
                            itemTitle = entry.title,
                            mediaType = if (isAudio) "AUDIO" else "VIDEO",
                            sourceTag = "YT Playlist",
                            platform = "YouTube",
                            thumbnailUrl = entry.thumbnailUrl,
                            contentUri = savedLoc.contentUri,
                            localPath = savedLoc.localPath,
                            mimeType = exec.mimeType,
                            fileSizeBytes = exec.fileSizeBytes
                        )
                    )
                    dao.updateProgress(
                        id = jobId,
                        status = DownloadStatus.DOWNLOADING.name,
                        statusDetail = "Saved $savedCount/$totalEntries ($skippedCount skipped)",
                        progress = ((index + 1f) / totalEntries).coerceIn(0f, 0.99f),
                        etaSeconds = 0L,
                        usedFfmpegMerge = anyFfmpeg
                    )
                },
                onFailure = { err ->
                    failedCount++
                    logBuilder.appendLine("[Playlist Warn] Failed track ${index + 1} (${entry.title}): ${err.message}")
                }
            )
            mediaEngine.cleanupStagingDir(itemJobId)
        }

        if (savedCount == 0 && skippedCount == 0) {
            dao.markFailedOrCancelled(
                id = jobId,
                status = DownloadStatus.FAILED.name,
                statusDetail = "Playlist download failed",
                errorMessage = "Could not download tracks from this playlist. Try signing in with Cookies or switching YouTube client in Settings.",
                consoleLog = logBuilder.toString().trim()
            )
            return
        }

        val doneDetail = buildString {
            append("Playlist: $savedCount saved")
            if (skippedCount > 0) append(" • $skippedCount skipped")
            if (failedCount > 0) append(" • $failedCount unavailable")
            if (totalBytes > 0) append(" • ${Formatters.formatFileSize(totalBytes)}")
        }
        dao.markCompleted(
            id = jobId,
            status = DownloadStatus.COMPLETED.name,
            statusDetail = doneDetail,
            fileSizeBytes = totalBytes,
            mimeType = lastMime,
            containerExt = lastExt,
            usedFfmpegMerge = anyFfmpeg,
            mediaStoreUri = lastUri,
            localPath = lastPath,
            consoleLog = logBuilder.toString().trim(),
            completedAt = System.currentTimeMillis()
        )
        if (showNotifications) {
            DownloadForegroundService.notifyCompleted(context, "Playlist: $playlistTitle", doneDetail)
        }
    }

    /**
     * Standard single-item yt-dlp + FFmpeg download with automatic thumbnail-embed fallback
     * and History ledger recording.
     */
    private suspend fun executeStandardSingleDownload(
        jobId: String,
        config: DownloadRequestConfig,
        initialTitle: String,
        isAudio: Boolean,
        containerExt: String,
        useCookies: Boolean,
        clientOverride: YouTubeClientOverride,
        customExtractorArgs: String,
        showNotifications: Boolean
    ) {
        var resolvedTitle = initialTitle
        var resolvedThumb = config.inspectedMedia?.thumbnailUrl
        var resolvedPlatform = config.inspectedMedia?.platform ?: UrlExtractor.detectPlatform(config.url)
        var resolvedUploader = config.inspectedMedia?.uploader ?: resolvedPlatform

        if (config.inspectedMedia == null) {
            // Fast (~200ms) native HTTP preview for YouTube instead of booting a second Python/yt-dlp process.
            val fastPreview = mediaEngine.fastFetchYouTubePreview(config.url)
            if (fastPreview != null) {
                resolvedTitle = fastPreview.title
                resolvedThumb = fastPreview.thumbnailUrl
                resolvedPlatform = fastPreview.platform
                resolvedUploader = fastPreview.uploader
                dao.updateMetadata(
                    id = jobId,
                    title = fastPreview.title,
                    uploader = fastPreview.uploader,
                    platform = fastPreview.platform,
                    thumbnailUrl = fastPreview.thumbnailUrl,
                    durationSeconds = fastPreview.durationSeconds
                )
            }
            dao.updateProgress(
                id = jobId,
                status = DownloadStatus.FETCHING_INFO.name,
                statusDetail = "Connecting to stream…",
                progress = 0.03f,
                etaSeconds = 0L,
                usedFfmpegMerge = false
            )
            updateLiveSnapshot(
                jobId = jobId,
                title = resolvedTitle,
                status = DownloadStatus.FETCHING_INFO,
                detail = "Connecting to stream…",
                progress = 0.03f,
                etaSeconds = 0L,
                usedFfmpeg = false,
                logLine = "[FluxDrop] Starting direct download…"
            )
        }

        if (cancelledIds.contains(jobId)) {
            handleCancellation(jobId)
            return
        }

        var lastDbUpdateMs = 0L
        var lastNotifUpdateMs = 0L

        val progressHandler: (com.example.data.model.DownloadProgressUpdate) -> Unit = { update ->
            updateLiveSnapshot(
                jobId = jobId,
                title = resolvedTitle,
                status = update.status,
                detail = update.statusDetail,
                progress = update.progress,
                etaSeconds = update.etaSeconds,
                usedFfmpeg = update.usedFfmpegMerge,
                logLine = update.logLine
            )

            val now = System.currentTimeMillis()
            if (now - lastDbUpdateMs >= 400L || update.status == DownloadStatus.MERGING_FFMPEG) {
                lastDbUpdateMs = now
                scope.launch {
                    dao.updateProgress(
                        id = jobId,
                        status = update.status.name,
                        statusDetail = update.statusDetail,
                        progress = update.progress,
                        etaSeconds = update.etaSeconds,
                        usedFfmpegMerge = update.usedFfmpegMerge
                    )
                }
            }

            if (showNotifications && (now - lastNotifUpdateMs >= 500L || update.status == DownloadStatus.MERGING_FFMPEG)) {
                lastNotifUpdateMs = now
                val pct = (update.progress * 100).toInt().coerceIn(0, 100)
                DownloadForegroundService.startOrUpdate(
                    context = context,
                    jobId = jobId,
                    title = resolvedTitle,
                    detail = update.statusDetail,
                    progressPercent = pct,
                    indeterminate = update.status == DownloadStatus.MERGING_FFMPEG || pct == 0
                )
            }
        }

        val canUseNativeYouTube = fastYouTubeEngine.canHandleRequest(config)

        val onResolvedMeta: suspend (String, String, String?, Long) -> Unit = { title, author, thumb, duration ->
            resolvedTitle = title
            resolvedUploader = author
            resolvedThumb = thumb ?: resolvedThumb
            resolvedPlatform = "YouTube"
            dao.updateMetadata(
                id = jobId,
                title = title,
                uploader = author,
                platform = "YouTube",
                thumbnailUrl = resolvedThumb,
                durationSeconds = duration
            )
        }

        // Tier 1: Snaptube-instant native Innertube (~0.4s, zero Python boot)
        val fastResult = if (canUseNativeYouTube) {
            fastYouTubeEngine.download(
                jobId = jobId,
                config = config,
                useCookies = useCookies,
                isCancelled = { cancelledIds.contains(jobId) },
                onMetadataResolved = onResolvedMeta,
                onProgress = progressHandler
            )
        } else {
            null
        }

        if (cancelledIds.contains(jobId)) {
            handleCancellation(jobId)
            return
        }

        // Tier 2: Live OS Chromium WebView solver (runs YouTube's own JS + PO token + cookies!)
        val webResult = if (canUseNativeYouTube && (fastResult == null || fastResult.isFailure)) {
            updateLiveSnapshot(
                jobId = jobId,
                title = resolvedTitle,
                status = DownloadStatus.FETCHING_INFO,
                detail = "Solving YouTube stream via Chrome engine…",
                progress = 0.05f,
                etaSeconds = 0L,
                usedFfmpeg = false,
                logLine = "[FluxDrop] Switching to live Chrome WebView YouTube solver…"
            )
            webViewYouTubeExtractor.download(
                jobId = jobId,
                config = config,
                isCancelled = { cancelledIds.contains(jobId) },
                onMetadataResolved = onResolvedMeta,
                onProgress = progressHandler
            )
        } else {
            null
        }

        if (cancelledIds.contains(jobId)) {
            handleCancellation(jobId)
            return
        }

        // Tier 3: yt-dlp backup engine (for non-YouTube sites, special options, or final fallback)
        val result = when {
            fastResult != null && fastResult.isSuccess -> fastResult
            webResult != null && webResult.isSuccess -> webResult
            else -> {
                if (canUseNativeYouTube) {
                    updateLiveSnapshot(
                        jobId = jobId,
                        title = resolvedTitle,
                        status = DownloadStatus.FETCHING_INFO,
                        detail = "Trying yt-dlp backup engine…",
                        progress = 0.06f,
                        etaSeconds = 0L,
                        usedFfmpeg = false,
                        logLine = "[FluxDrop] Native engines did not capture stream — trying yt-dlp backup…"
                    )
                }
                executeWithThumbnailBackup(
                    jobId = jobId,
                    config = config,
                    useCookies = useCookies,
                    clientOverride = clientOverride,
                    customExtractorArgs = customExtractorArgs,
                    onProgress = progressHandler
                )
            }
        }

        if (cancelledIds.contains(jobId)) {
            handleCancellation(jobId)
            return
        }

        result.fold(
            onSuccess = { execResult ->
                dao.updateProgress(
                    id = jobId,
                    status = DownloadStatus.SAVING.name,
                    statusDetail = "Saving to device media library…",
                    progress = 0.98f,
                    etaSeconds = 0L,
                    usedFfmpegMerge = execResult.usedFfmpegMerge
                )
                updateLiveSnapshot(
                    jobId = jobId,
                    title = resolvedTitle,
                    status = DownloadStatus.SAVING,
                    detail = "Saving to device media library…",
                    progress = 0.98f,
                    etaSeconds = 0L,
                    usedFfmpeg = execResult.usedFfmpegMerge,
                    logLine = "[FluxDrop] Publishing to MediaStore…"
                )

                val isGenericTitle = resolvedTitle.isBlank() ||
                    resolvedTitle.startsWith("Preparing ", ignoreCase = true) ||
                    resolvedTitle.endsWith(" media", ignoreCase = true) ||
                    resolvedTitle.endsWith(" video", ignoreCase = true) ||
                    resolvedTitle.endsWith(" audio", ignoreCase = true)
                if (isGenericTitle) {
                    val fromFile = execResult.outputFile.nameWithoutExtension
                        .replace(Regex("\\s*\\[[^\\]]{4,20}]\\s*$"), "")
                        .replace('_', ' ')
                        .trim()
                    if (fromFile.isNotBlank()) {
                        resolvedTitle = fromFile.take(90)
                        dao.updateMetadata(
                            id = jobId,
                            title = resolvedTitle,
                            uploader = resolvedUploader,
                            platform = resolvedPlatform,
                            thumbnailUrl = resolvedThumb,
                            durationSeconds = config.inspectedMedia?.durationSeconds ?: 0L
                        )
                    }
                }

                val finalExt = execResult.outputFile.extension.ifBlank { containerExt }
                val cleanDisplayTitle = Formatters.sanitizeFileName(resolvedTitle, 72)
                val displayName = "$cleanDisplayTitle.$finalExt"
                val savedLoc = MediaStorePublisher.publishToDeviceLibrary(
                    context = context,
                    sourceFile = execResult.outputFile,
                    displayName = displayName,
                    mimeType = execResult.mimeType,
                    isAudioOnly = isAudio
                )

                val doneDetail = if (execResult.usedFfmpegMerge) {
                    "Merged via FFmpeg • ${Formatters.formatFileSize(execResult.fileSizeBytes)}"
                } else {
                    "Saved • ${Formatters.formatFileSize(execResult.fileSizeBytes)}"
                }

                dao.markCompleted(
                    id = jobId,
                    status = DownloadStatus.COMPLETED.name,
                    statusDetail = doneDetail,
                    fileSizeBytes = execResult.fileSizeBytes,
                    mimeType = execResult.mimeType,
                    containerExt = finalExt,
                    usedFfmpegMerge = execResult.usedFfmpegMerge,
                    mediaStoreUri = savedLoc.contentUri,
                    localPath = savedLoc.localPath,
                    consoleLog = execResult.fullLog,
                    completedAt = System.currentTimeMillis()
                )

                syncedMediaDao.upsert(
                    SyncedMediaItemEntity(
                        mediaKey = "single:$jobId",
                        sourceGroup = "single",
                        sourceUrl = config.url,
                        sourceTitle = resolvedUploader,
                        itemTitle = resolvedTitle,
                        mediaType = if (isAudio) "AUDIO" else "VIDEO",
                        sourceTag = if (resolvedPlatform.equals("Instagram", true)) "IG Reel" else "Single",
                        platform = resolvedPlatform,
                        thumbnailUrl = resolvedThumb,
                        contentUri = savedLoc.contentUri,
                        localPath = savedLoc.localPath,
                        mimeType = execResult.mimeType,
                        fileSizeBytes = execResult.fileSizeBytes
                    )
                )

                if (showNotifications) {
                    DownloadForegroundService.notifyCompleted(
                        context = context,
                        title = resolvedTitle,
                        detail = doneDetail
                    )
                }
            },
            onFailure = { error ->
                if (cancelledIds.contains(jobId)) {
                    handleCancellation(jobId)
                } else {
                    val engineLog = (error as? DownloadEngineException)?.consoleLog
                        ?: _liveSnapshots.value[jobId]?.recentLogs?.joinToString("\n").orEmpty()
                    val friendly = parseFriendlyError(error.message)
                    dao.markFailedOrCancelled(
                        id = jobId,
                        status = DownloadStatus.FAILED.name,
                        statusDetail = "Download failed",
                        errorMessage = friendly,
                        consoleLog = engineLog
                    )
                }
            }
        )
    }

    /**
     * Backup Plan: if thumbnail or subtitle embedding triggers a post-processing failure on a specific
     * container/codec, automatically retries once without thumbnail/subtitle embedding so the download succeeds.
     */
    private suspend fun executeWithThumbnailBackup(
        jobId: String,
        config: DownloadRequestConfig,
        useCookies: Boolean,
        clientOverride: YouTubeClientOverride,
        customExtractorArgs: String,
        onProgress: (com.example.data.model.DownloadProgressUpdate) -> Unit
    ) = mediaEngine.executeDownload(
        jobId = jobId,
        config = config,
        useCookies = useCookies,
        clientOverride = clientOverride,
        customExtractorArgs = customExtractorArgs,
        onProgress = onProgress
    ).let { first ->
        val errMsg = first.exceptionOrNull()?.message.orEmpty().lowercase(Locale.US)
        val isPostProcessError = errMsg.contains("thumbnail") ||
            errMsg.contains("atomicparsley") ||
            errMsg.contains("mutagen") ||
            errMsg.contains("embedsubs") ||
            errMsg.contains("subtitle")
        if (first.isFailure && isPostProcessError && (config.embedThumbnail || config.embedSubtitles)) {
            Log.w(TAG, "Post-processing failed ($errMsg); retrying with safe fallback config.")
            mediaEngine.executeDownload(
                jobId = jobId,
                config = config.copy(embedThumbnail = false, embedSubtitles = false),
                useCookies = useCookies,
                clientOverride = clientOverride,
                customExtractorArgs = customExtractorArgs,
                onProgress = onProgress
            )
        } else {
            first
        }
    }

    private fun acquireWakeLock(jobId: String): PowerManager.WakeLock? {
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FluxDrop:Download_${jobId.take(8)}").apply {
                setReferenceCounted(false)
                acquire(30L * 60L * 1000L) // 30-minute safety timeout
            }
        }.getOrNull()
    }

    private fun releaseWakeLock(wakeLock: PowerManager.WakeLock?) {
        runCatching {
            if (wakeLock != null && wakeLock.isHeld) {
                wakeLock.release()
            }
        }
    }

    fun cancelDownload(jobId: String) {
        cancelledIds.add(jobId)
        mediaEngine.cancelDownload(jobId)
        activeJobs[jobId]?.cancel()
        scope.launch {
            handleCancellation(jobId)
        }
    }

    suspend fun deleteRecord(record: DownloadRecordEntity, deleteFile: Boolean) {
        if (record.downloadStatus.isActive) {
            cancelDownload(record.id)
        }
        if (deleteFile) {
            MediaStorePublisher.deletePublishedMedia(context, record.mediaStoreUri, record.localPath)
        }
        dao.deleteById(record.id)
    }

    suspend fun deleteSyncedItem(item: SyncedMediaItemEntity, deleteFile: Boolean) {
        if (deleteFile) {
            MediaStorePublisher.deletePublishedMedia(context, item.contentUri, item.localPath)
        }
        syncedMediaDao.deleteByKey(item.mediaKey)
    }

    suspend fun clearFinishedHistory() {
        dao.clearFinishedHistory()
    }

    suspend fun clearSyncedHistory() {
        syncedMediaDao.clearAll()
    }

    private suspend fun handleCancellation(jobId: String) {
        val log = _liveSnapshots.value[jobId]?.recentLogs?.joinToString("\n").orEmpty()
        dao.markFailedOrCancelled(
            id = jobId,
            status = DownloadStatus.CANCELLED.name,
            statusDetail = "Cancelled by user",
            errorMessage = null,
            consoleLog = log
        )
    }

    private fun updateLiveSnapshot(
        jobId: String,
        title: String,
        status: DownloadStatus,
        detail: String,
        progress: Float,
        etaSeconds: Long,
        usedFfmpeg: Boolean,
        logLine: String?
    ) {
        _liveSnapshots.update { current ->
            val existing = current[jobId]
            val updatedLogs = if (!logLine.isNullOrBlank()) {
                ((existing?.recentLogs ?: emptyList()) + logLine).takeLast(40)
            } else {
                existing?.recentLogs ?: emptyList()
            }
            current + (
                jobId to LiveJobSnapshot(
                    jobId = jobId,
                    title = title,
                    status = status,
                    statusDetail = detail,
                    progress = progress,
                    etaSeconds = etaSeconds,
                    usedFfmpegMerge = usedFfmpeg || (existing?.usedFfmpegMerge == true),
                    recentLogs = updatedLogs
                )
            )
        }
    }

    private fun buildFormatSummary(config: DownloadRequestConfig): String {
        return when (config.mode) {
            DownloadMode.AUDIO -> "${config.audioFormat.label} • ${config.audioQuality.label}"
            DownloadMode.CUSTOM_STREAMS -> {
                val parts = listOfNotNull(
                    config.selectedVideoFormatId?.let { "V:$it" },
                    config.selectedAudioFormatId?.let { "A:$it" }
                ).joinToString("+")
                val base = parts.ifEmpty { "Custom" }
                "$base → ${config.container.label}"
            }
            DownloadMode.VIDEO -> "${config.videoQuality.shortLabel} • ${config.container.label}"
        }
    }

    private fun parseFriendlyError(raw: String?): String {
        if (raw.isNullOrBlank()) return "Could not complete download. Check link or network."
        val lower = raw.lowercase()
        val keyLine = raw.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith("ERROR:", ignoreCase = true) }
            ?.take(140)
        return when {
            MediaEngine.isCookieAuthError(raw) -> {
                val hint = "YouTube/platform blocked this IP or requested fresh cookies. Sign in again (Wait until YouTube homepage loads) or try on mobile data/Wi-Fi."
                if (keyLine != null) "$hint ($keyLine)" else hint
            }
            lower.contains("unsupported url") -> "This URL is not supported by yt-dlp."
            lower.contains("private video") -> "This video is private and requires account cookies."
            lower.contains("drm") -> "DRM-protected streams cannot be downloaded."
            lower.contains("unable to download webpage") || lower.contains("getaddrinfo") || lower.contains("timed out") ->
                "Network error while contacting platform. Please check your connection."
            lower.contains("removed by the uploader") || lower.contains("terminated") ->
                "This video has been removed by YouTube or the uploader."
            lower.contains("requested format is not available") ->
                "YouTube restricted stream formats for this session. Try signing in fresh or toggling Cookies in Settings."
            else -> keyLine ?: raw.lineSequence().lastOrNull { it.isNotBlank() }?.take(180) ?: raw.take(180)
        }
    }

    companion object {
        private const val TAG = "DownloadRepository"
    }
}
