package com.example.engine

import android.content.Context
import android.util.Log
import com.example.data.model.AudioFormatPreset
import com.example.data.model.DownloadExecutionResult
import com.example.data.model.DownloadMode
import com.example.data.model.DownloadProgressUpdate
import com.example.data.model.DownloadRequestConfig
import com.example.data.model.DownloadStatus
import com.example.data.model.EngineState
import com.example.data.model.InspectedMedia
import com.example.data.model.InspectedPlaylist
import com.example.data.model.MediaStreamOption
import com.example.data.model.PlaylistVideoEntry
import com.example.data.model.VideoContainer
import com.example.data.model.VideoQualityPreset
import com.example.data.model.YouTubeClientOverride
import com.example.data.preferences.CookieStore
import com.example.util.Formatters
import com.example.util.UrlExtractor
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID

private data class ExecutionStrategy(
    val label: String,
    val extractorClientArg: String?,
    val includeCookies: Boolean,
    val forceIpv4: Boolean
)

class MediaEngine(
    private val context: Context,
    private val cookieStore: CookieStore
) {

    private val initMutex = Mutex()
    private val inspectMutex = Mutex()
    private val _engineState = MutableStateFlow<EngineState>(EngineState.Uninitialized)
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    suspend fun ensureInitialized(): Result<EngineState.Ready> = initMutex.withLock {
        val current = _engineState.value
        if (current is EngineState.Ready) {
            return Result.success(current)
        }
        _engineState.value = EngineState.Initializing
        return withContext(Dispatchers.IO) {
            try {
                YoutubeDL.getInstance().init(context)
                var ffmpegReady = false
                try {
                    FFmpeg.getInstance().init(context)
                    ffmpegReady = true
                } catch (e: Exception) {
                    Log.w(TAG, "FFmpeg init warning: ${e.message}")
                }
                val version = runCatching {
                    YoutubeDL.getInstance().version(context) ?: "bundled"
                }.getOrDefault("bundled")

                val ready = EngineState.Ready(
                    ytDlpVersion = version,
                    ffmpegReady = ffmpegReady
                )
                _engineState.value = ready
                Result.success(ready)
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Failed to initialize yt-dlp and FFmpeg runtime"
                Log.e(TAG, "Engine initialization failed", e)
                _engineState.value = EngineState.Error(msg)
                Result.failure(e)
            }
        }
    }

    /**
     * Read-only version check against GitHub Releases API to compare the bundled yt-dlp version
     * against the latest upstream release without downloading or executing any remote code.
     */
    suspend fun checkLatestUpstreamYtDlpVersion(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "FluxDrop-Android")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("GitHub API returned HTTP ${conn.responseCode}")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val tag = JSONObject(body).optString("tag_name").trim()
                if (tag.isEmpty()) throw IllegalStateException("Release tag missing")
                tag
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Ultra-fast (~200ms) native HTTP YouTube preview using official oEmbed JSON.
     * Avoids booting a Python/yt-dlp process just to show the title, channel, and thumbnail.
     */
    suspend fun fastFetchYouTubePreview(rawUrl: String): InspectedMedia? = withContext(Dispatchers.IO) {
        if (!isYouTubeUrl(rawUrl)) return@withContext null
        runCatching {
            val encoded = java.net.URLEncoder.encode(rawUrl, "UTF-8")
            val endpoint = "https://www.youtube.com/oembed?url=$encoded&format=json"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            }
            try {
                if (conn.responseCode !in 200..299) return@withContext null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val title = json.optString("title").trim()
                if (title.isBlank()) return@withContext null
                val author = json.optString("author_name").trim().ifBlank { "YouTube" }
                val thumb = json.optString("thumbnail_url").trim().ifBlank { null }
                InspectedMedia(
                    url = rawUrl,
                    title = title,
                    uploader = author,
                    platform = "YouTube",
                    durationSeconds = 0L,
                    thumbnailUrl = thumb,
                    viewCount = null,
                    extractorKey = "youtube",
                    videoStreams = emptyList(),
                    audioStreams = emptyList(),
                    combinedStreams = emptyList(),
                    availableHeights = emptyList()
                )
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    suspend fun inspectUrl(
        rawUrl: String,
        useCookies: Boolean = true,
        clientOverride: YouTubeClientOverride = YouTubeClientOverride.AUTO,
        customExtractorArgs: String = ""
    ): Result<InspectedMedia> =
        withContext(Dispatchers.IO) {
            val readyResult = ensureInitialized()
            if (readyResult.isFailure) {
                return@withContext Result.failure(
                    readyResult.exceptionOrNull() ?: IllegalStateException("Engine not initialized")
                )
            }

            inspectMutex.withLock {
                val hasCookies = useCookies && cookieStore.getActiveCookieFile() != null
                val strategies = buildExecutionStrategies(
                    url = rawUrl,
                    hasCookies = hasCookies,
                    clientOverride = clientOverride,
                    customExtractorArgs = customExtractorArgs
                )
                var lastError: Exception? = null

                for ((index, strategy) in strategies.withIndex()) {
                    val tempCookieFile = if (strategy.includeCookies) {
                        cookieStore.createTempCookieCopy("inspect_${UUID.randomUUID().toString().take(8)}")
                    } else {
                        null
                    }

                    try {
                        val request = YoutubeDLRequest(rawUrl).apply {
                            addOption("--no-playlist")
                            addOption("--no-cache-dir")
                            addOption("--no-warnings")
                            addOption("--socket-timeout", "20")
                            if (strategy.forceIpv4) {
                                addOption("--force-ipv4")
                            }
                            if (tempCookieFile != null) {
                                addOption("--cookies", tempCookieFile.absolutePath)
                            }
                            if (strategy.extractorClientArg != null) {
                                addOption("--extractor-args", strategy.extractorClientArg)
                            }
                        }

                        val info: VideoInfo = YoutubeDL.getInstance().getInfo(request)
                        return@withLock Result.success(mapVideoInfo(rawUrl, info))
                    } catch (e: Exception) {
                        lastError = e
                        Log.w(
                            TAG,
                            "Inspect attempt ${index + 1}/${strategies.size} [${strategy.label}] failed: ${e.message}"
                        )
                        if (isPermanentFatalError(e.message, hasCookies) || index == strategies.lastIndex) {
                            break
                        }
                    } finally {
                        tempCookieFile?.let { runCatching { it.delete() } }
                    }
                }

                val err = lastError ?: IllegalStateException("Failed to inspect URL")
                Result.failure(err)
            }
        }

    /**
     * Enumerates all entries in a YouTube (or supported platform) playlist quickly using
     * --flat-playlist --dump-single-json with automatic multi-client fallback.
     */
    suspend fun inspectPlaylist(
        rawUrl: String,
        useCookies: Boolean = true,
        clientOverride: YouTubeClientOverride = YouTubeClientOverride.AUTO,
        customExtractorArgs: String = ""
    ): Result<InspectedPlaylist> = withContext(Dispatchers.IO) {
        val readyResult = ensureInitialized()
        if (readyResult.isFailure) {
            return@withContext Result.failure(
                readyResult.exceptionOrNull() ?: IllegalStateException("Engine not initialized")
            )
        }

        inspectMutex.withLock {
            val hasCookies = useCookies && cookieStore.getActiveCookieFile() != null
            val strategies = buildExecutionStrategies(
                url = rawUrl,
                hasCookies = hasCookies,
                clientOverride = clientOverride,
                customExtractorArgs = customExtractorArgs
            )
            var lastError: Exception? = null

            for ((index, strategy) in strategies.withIndex()) {
                val tempCookieFile = if (strategy.includeCookies) {
                    cookieStore.createTempCookieCopy("pl_${UUID.randomUUID().toString().take(8)}")
                } else {
                    null
                }
                try {
                    val request = YoutubeDLRequest(rawUrl).apply {
                        addOption("--yes-playlist")
                        addOption("--flat-playlist")
                        addOption("--dump-single-json")
                        addOption("--ignore-errors")
                        addOption("--no-cache-dir")
                        addOption("--no-warnings")
                        addOption("--socket-timeout", "25")
                        if (strategy.forceIpv4) addOption("--force-ipv4")
                        if (tempCookieFile != null) addOption("--cookies", tempCookieFile.absolutePath)
                        if (strategy.extractorClientArg != null) {
                            addOption("--extractor-args", strategy.extractorClientArg)
                        }
                    }

                    val response = YoutubeDL.getInstance().execute(request)
                    val jsonText = response.out.trim()
                    val jsonStart = jsonText.indexOf('{')
                    if (jsonStart < 0) throw IllegalStateException("Playlist metadata response was empty")
                    val root = JSONObject(jsonText.substring(jsonStart))
                    val entriesArr = root.optJSONArray("entries")
                    val entries = mutableListOf<PlaylistVideoEntry>()
                    if (entriesArr != null) {
                        for (i in 0 until entriesArr.length()) {
                            val item = entriesArr.optJSONObject(i) ?: continue
                            val id = item.optString("id").trim()
                            val entryUrl = item.optString("url").trim().ifBlank {
                                item.optString("webpage_url").trim()
                            }.let { u ->
                                when {
                                    u.startsWith("http") -> u
                                    id.isNotBlank() -> "https://www.youtube.com/watch?v=$id"
                                    else -> ""
                                }
                            }
                            if (entryUrl.isBlank()) continue
                            val title = item.optString("title").trim().ifBlank { "Track ${i + 1}" }
                            if (title.equals("[Deleted video]", true) || title.equals("[Private video]", true)) {
                                continue
                            }
                            entries.add(
                                PlaylistVideoEntry(
                                    videoId = id.ifBlank { entryUrl.hashCode().toString() },
                                    title = title,
                                    url = entryUrl,
                                    durationSeconds = item.optLong("duration", 0L).coerceAtLeast(0L),
                                    thumbnailUrl = item.optJSONArray("thumbnails")
                                        ?.optJSONObject(0)?.optString("url")?.takeIf { it.isNotBlank() }
                                )
                            )
                        }
                    }
                    if (entries.isEmpty()) {
                        throw IllegalStateException("No downloadable videos found in playlist")
                    }
                    val playlistId = root.optString("id").ifBlank {
                        UrlExtractor.extractPlaylistId(rawUrl) ?: rawUrl.hashCode().toString()
                    }
                    return@withLock Result.success(
                        InspectedPlaylist(
                            playlistId = playlistId,
                            title = root.optString("title").ifBlank { "YouTube Playlist" },
                            uploader = root.optString("uploader").ifBlank {
                                root.optString("channel").ifBlank { "YouTube" }
                            },
                            entries = entries
                        )
                    )
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "Playlist inspect attempt ${index + 1} [${strategy.label}] failed: ${e.message}")
                    if (isPermanentFatalError(e.message, hasCookies) || index == strategies.lastIndex) {
                        break
                    }
                } finally {
                    tempCookieFile?.let { runCatching { it.delete() } }
                }
            }
            Result.failure(lastError ?: IllegalStateException("Could not inspect playlist"))
        }
    }

    suspend fun executeDownload(
        jobId: String,
        config: DownloadRequestConfig,
        useCookies: Boolean = true,
        clientOverride: YouTubeClientOverride = YouTubeClientOverride.AUTO,
        customExtractorArgs: String = "",
        onProgress: (DownloadProgressUpdate) -> Unit
    ): Result<DownloadExecutionResult> = withContext(Dispatchers.IO) {
        val readyResult = ensureInitialized()
        if (readyResult.isFailure) {
            return@withContext Result.failure(
                readyResult.exceptionOrNull() ?: IllegalStateException("Engine not initialized")
            )
        }

        val hasCookies = useCookies && cookieStore.getActiveCookieFile() != null
        val strategies = buildExecutionStrategies(
            url = config.url,
            hasCookies = hasCookies,
            clientOverride = clientOverride,
            customExtractorArgs = customExtractorArgs
        )
        val logBuilder = StringBuilder()
        var lastError: Exception? = null

        for ((attemptIndex, strategy) in strategies.withIndex()) {
            val stagingDir = File(context.cacheDir, "downloads/$jobId").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }

            val tempCookieFile = if (strategy.includeCookies) {
                cookieStore.createTempCookieCopy("dl_${jobId.take(8)}_$attemptIndex")
            } else {
                null
            }

            var usedFfmpeg = false
            var lastPercent = 0f

            try {
                val request = buildYoutubeDLRequest(
                    config = config,
                    stagingDir = stagingDir,
                    cookieFile = tempCookieFile,
                    strategy = strategy
                )

                val strategyNote = when {
                    attemptIndex > 0 -> "Retrying (${strategy.label})…"
                    tempCookieFile != null -> "Connecting with cookies…"
                    else -> "Connecting with yt-dlp…"
                }

                onProgress(
                    DownloadProgressUpdate(
                        status = DownloadStatus.DOWNLOADING,
                        progress = 0f,
                        etaSeconds = 0L,
                        statusDetail = strategyNote,
                        logLine = "[FluxDrop] $strategyNote [${strategy.label}] (${config.url})",
                        usedFfmpegMerge = false
                    )
                )

                val response = YoutubeDL.getInstance().execute(
                    request = request,
                    processId = jobId
                ) { progress, etaInSeconds, line ->
                    val cleanLine = line.trim()
                    if (cleanLine.isNotEmpty() && logBuilder.length < MAX_LOG_CHARS) {
                        logBuilder.appendLine(cleanLine)
                    }

                    val isFfmpegLine = cleanLine.contains("[Merger]", ignoreCase = true) ||
                        cleanLine.contains("[ExtractAudio]", ignoreCase = true) ||
                        cleanLine.contains("[ffmpeg]", ignoreCase = true) ||
                        cleanLine.contains("[VideoRemuxer]", ignoreCase = true) ||
                        cleanLine.contains("[EmbedThumbnail]", ignoreCase = true) ||
                        cleanLine.contains("[Metadata]", ignoreCase = true) ||
                        cleanLine.contains("Merging formats into", ignoreCase = true)

                    if (isFfmpegLine) {
                        usedFfmpeg = true
                    }

                    val normalizedProgress = if (progress >= 0f) {
                        (progress / 100f).coerceIn(0f, 1f).also { lastPercent = it }
                    } else {
                        lastPercent
                    }

                    val phase = when {
                        isFfmpegLine -> DownloadStatus.MERGING_FFMPEG
                        cleanLine.contains("[download]", ignoreCase = true) -> DownloadStatus.DOWNLOADING
                        else -> if (usedFfmpeg) DownloadStatus.MERGING_FFMPEG else DownloadStatus.DOWNLOADING
                    }

                    val detail = when {
                        cleanLine.contains("[Merger]", ignoreCase = true) ||
                            cleanLine.contains("Merging formats", ignoreCase = true) ->
                            "Merging video & audio with FFmpeg…"
                        cleanLine.contains("[ExtractAudio]", ignoreCase = true) ->
                            "Converting to ${config.audioFormat.label} via FFmpeg…"
                        cleanLine.contains("[EmbedThumbnail]", ignoreCase = true) ->
                            "Embedding cover art via FFmpeg…"
                        cleanLine.contains("[Metadata]", ignoreCase = true) ->
                            "Writing media metadata via FFmpeg…"
                        cleanLine.contains("[VideoRemuxer]", ignoreCase = true) ->
                            "Remuxing to ${config.container.label} with FFmpeg…"
                        progress >= 0f -> {
                            val etaText = Formatters.formatEta(etaInSeconds)
                            if (etaText.isNotEmpty()) {
                                "Downloading ${progress.toInt()}% • $etaText"
                            } else {
                                "Downloading ${progress.toInt()}%"
                            }
                        }
                        else -> if (usedFfmpeg) "Processing with FFmpeg…" else "Preparing stream…"
                    }

                    onProgress(
                        DownloadProgressUpdate(
                            status = phase,
                            progress = if (phase == DownloadStatus.MERGING_FFMPEG) 0.95f else normalizedProgress,
                            etaSeconds = etaInSeconds.coerceAtLeast(0L),
                            statusDetail = detail,
                            logLine = cleanLine.ifEmpty { null },
                            usedFfmpegMerge = usedFfmpeg
                        )
                    )
                }

                if (response.out.isNotBlank() && logBuilder.length < MAX_LOG_CHARS) {
                    logBuilder.appendLine(response.out.take(4000))
                }

                val producedFile = findPrimaryOutputFile(stagingDir)
                    ?: return@withContext Result.failure(
                        IllegalStateException("Download finished but no output media file was produced.")
                    )

                val isAudioOnly = config.mode == DownloadMode.AUDIO
                val ext = producedFile.extension.ifBlank {
                    if (isAudioOnly) config.audioFormat.ext else config.container.ext
                }
                val mimeType = Formatters.guessMimeType(ext, isAudioOnly)

                if (isAudioOnly || config.embedMetadata || config.embedThumbnail ||
                    config.trimStart.isNotBlank() || config.trimEnd.isNotBlank()
                ) {
                    usedFfmpeg = true
                }

                return@withContext Result.success(
                    DownloadExecutionResult(
                        outputFile = producedFile,
                        fileName = producedFile.name,
                        mimeType = mimeType,
                        fileSizeBytes = producedFile.length(),
                        usedFfmpegMerge = usedFfmpeg,
                        fullLog = logBuilder.toString().trim()
                    )
                )
            } catch (e: Exception) {
                lastError = e
                val errMsg = e.localizedMessage ?: "Download failed"
                logBuilder.appendLine("[Attempt ${attemptIndex + 1} (${strategy.label}) Error] $errMsg")
                Log.w(TAG, "Download attempt ${attemptIndex + 1} [${strategy.label}] failed: $errMsg")

                if (isPermanentFatalError(errMsg, hasCookies) || attemptIndex == strategies.lastIndex) {
                    return@withContext Result.failure(
                        DownloadEngineException(errMsg, logBuilder.toString().trim(), e)
                    )
                }
            } finally {
                tempCookieFile?.let { runCatching { it.delete() } }
            }
        }

        val finalMsg = lastError?.localizedMessage ?: "Download failed"
        Result.failure(DownloadEngineException(finalMsg, logBuilder.toString().trim(), lastError))
    }

    fun cancelDownload(jobId: String): Boolean {
        return runCatching {
            YoutubeDL.getInstance().destroyProcessById(jobId)
        }.getOrDefault(false)
    }

    fun cleanupStagingDir(jobId: String) {
        runCatching {
            File(context.cacheDir, "downloads/$jobId").deleteRecursively()
        }
    }

    private fun buildExecutionStrategies(
        url: String,
        hasCookies: Boolean,
        clientOverride: YouTubeClientOverride = YouTubeClientOverride.AUTO,
        customExtractorArgs: String = ""
    ): List<ExecutionStrategy> {
        val isYouTube = isYouTubeUrl(url)
        val customArg = customExtractorArgs.trim().takeIf { it.isNotEmpty() }
        val preferredStrategies = mutableListOf<ExecutionStrategy>()

        if (customArg != null) {
            if (hasCookies) {
                preferredStrategies.add(ExecutionStrategy("custom+cookies", customArg, includeCookies = true, forceIpv4 = true))
            }
            preferredStrategies.add(ExecutionStrategy("custom", customArg, includeCookies = false, forceIpv4 = true))
        } else if (isYouTube && clientOverride != YouTubeClientOverride.AUTO && clientOverride.extractorArg != null) {
            val useCookiesWithClient = hasCookies &&
                clientOverride != YouTubeClientOverride.ANDROID_VR &&
                clientOverride != YouTubeClientOverride.ANDROID_SDKLESS
            preferredStrategies.add(
                ExecutionStrategy(
                    label = clientOverride.name.lowercase(Locale.US),
                    extractorClientArg = clientOverride.extractorArg,
                    includeCookies = useCookiesWithClient,
                    forceIpv4 = true
                )
            )
        }

        // Strategy ordering:
        // 1. Try `android_vr` without cookies first (ultra-fast on residential IPs, no JS deciphering).
        // 2. When signed in (`hasCookies`), immediately fall back to yt-dlp's native default + cookies
        //    (uses bundled QuickJS libqjs.so) and cookie-compatible browser clients (`web,web_embedded`,
        //    `web_safari`, `mweb`) — NOT `tv` which yt-dlp skips when browser cookies are passed!
        val defaults = when {
            isYouTube && hasCookies -> listOf(
                ExecutionStrategy("android_vr", "youtube:player_client=android_vr", includeCookies = false, forceIpv4 = true),
                ExecutionStrategy("default+cookies", null, includeCookies = true, forceIpv4 = true),
                ExecutionStrategy("web+cookies", "youtube:player_client=web,web_embedded", includeCookies = true, forceIpv4 = true),
                ExecutionStrategy("web_safari+cookies", "youtube:player_client=web_safari", includeCookies = true, forceIpv4 = true),
                ExecutionStrategy("mweb+cookies", "youtube:player_client=mweb", includeCookies = true, forceIpv4 = false),
                ExecutionStrategy("android_sdkless", "youtube:player_client=android_sdkless", includeCookies = false, forceIpv4 = true),
                ExecutionStrategy("default", null, includeCookies = false, forceIpv4 = false)
            )
            isYouTube -> listOf(
                ExecutionStrategy("android_vr", "youtube:player_client=android_vr", includeCookies = false, forceIpv4 = true),
                ExecutionStrategy("default-ipv4", null, includeCookies = false, forceIpv4 = true),
                ExecutionStrategy("android_sdkless", "youtube:player_client=android_sdkless", includeCookies = false, forceIpv4 = true),
                ExecutionStrategy("web_embedded", "youtube:player_client=web_embedded", includeCookies = false, forceIpv4 = false),
                ExecutionStrategy("tv", "youtube:player_client=tv", includeCookies = false, forceIpv4 = false)
            )
            hasCookies -> listOf(
                ExecutionStrategy("default+cookies", null, includeCookies = true, forceIpv4 = true),
                ExecutionStrategy("default+cookies-any", null, includeCookies = true, forceIpv4 = false),
                ExecutionStrategy("default", null, includeCookies = false, forceIpv4 = false)
            )
            else -> listOf(
                ExecutionStrategy("default-ipv4", null, includeCookies = false, forceIpv4 = true),
                ExecutionStrategy("default", null, includeCookies = false, forceIpv4 = false)
            )
        }

        return (preferredStrategies + defaults).distinctBy {
            "${it.extractorClientArg}|${it.includeCookies}|${it.forceIpv4}"
        }
    }

    private fun isYouTubeUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("youtube.com") || lower.contains("youtu.be")
    }

    private fun buildYoutubeDLRequest(
        config: DownloadRequestConfig,
        stagingDir: File,
        cookieFile: File?,
        strategy: ExecutionStrategy
    ): YoutubeDLRequest {
        return YoutubeDLRequest(config.url).apply {
            addOption("--no-playlist")
            addOption("--no-cache-dir")
            addOption("--no-mtime")
            addOption("--newline")
            addOption("--restrict-filenames")
            addOption("--socket-timeout", "15")
            addOption("--retries", "3")
            addOption("--fragment-retries", "3")
            addOption("--extractor-retries", "2")
            addOption("--concurrent-fragments", "4")
            addOption("-o", "${stagingDir.absolutePath}/%(title).70s.%(ext)s")

            if (strategy.forceIpv4) {
                addOption("--force-ipv4")
            }
            if (cookieFile != null) {
                addOption("--cookies", cookieFile.absolutePath)
            }
            if (strategy.extractorClientArg != null) {
                addOption("--extractor-args", strategy.extractorClientArg)
            }

            when (config.mode) {
                DownloadMode.AUDIO -> {
                    addOption("-f", "bestaudio[protocol!*=m3u8]/bestaudio/best")
                    addOption("-x")
                    addOption("--audio-format", config.audioFormat.ext)
                    addOption("--audio-quality", config.audioQuality.ytDlpArg)
                }

                DownloadMode.CUSTOM_STREAMS -> {
                    val vId = config.selectedVideoFormatId
                    val aId = config.selectedAudioFormatId
                    val formatSelector = when {
                        !vId.isNullOrBlank() && !aId.isNullOrBlank() -> "$vId+$aId"
                        !vId.isNullOrBlank() -> "$vId+bestaudio[protocol!*=m3u8]/$vId+bestaudio/$vId"
                        !aId.isNullOrBlank() -> aId
                        else -> "bestvideo[protocol!*=m3u8]+bestaudio[protocol!*=m3u8]/bestvideo+bestaudio/best"
                    }
                    addOption("-f", formatSelector)
                    if (!vId.isNullOrBlank()) {
                        addOption("--merge-output-format", config.container.ext)
                        addOption("--remux-video", config.container.ext)
                    }
                }

                DownloadMode.VIDEO -> {
                    val formatSelector = buildVideoFormatSelector(config.videoQuality, config.container.ext)
                    addOption("-f", formatSelector)
                    addOption("--merge-output-format", config.container.ext)
                    addOption("--remux-video", config.container.ext)
                }
            }

            if (config.embedMetadata) {
                addOption("--embed-metadata")
                if (config.embedChapters) {
                    addOption("--embed-chapters")
                }
            }

            val supportsThumbnailEmbed = when (config.mode) {
                DownloadMode.AUDIO -> config.audioFormat != AudioFormatPreset.OPUS &&
                    config.audioFormat != AudioFormatPreset.WAV
                else -> config.container != VideoContainer.WEBM
            }
            if (config.embedThumbnail && supportsThumbnailEmbed) {
                addOption("--embed-thumbnail")
            }

            if (config.embedSubtitles && config.mode != DownloadMode.AUDIO) {
                addOption("--write-subs")
                addOption("--write-auto-subs")
                addOption("--sub-langs", "en.*,en")
                addOption("--embed-subs")
            }

            if (config.sponsorBlock) {
                addOption("--sponsorblock-remove", "sponsor")
            }

            val start = config.trimStart.trim()
            val end = config.trimEnd.trim()
            if (start.isNotEmpty() || end.isNotEmpty()) {
                val rangeStart = start.ifEmpty { "0:00" }
                val rangeEnd = end.ifEmpty { "inf" }
                addOption("--download-sections", "*$rangeStart-$rangeEnd")
                addOption("--force-keyframes-at-cuts")
            }
        }
    }

    private fun buildVideoFormatSelector(preset: VideoQualityPreset, containerExt: String): String {
        val h = preset.maxHeight
        val noHls = "[protocol!*=m3u8]"
        return if (h == null) {
            when (containerExt) {
                "mp4", "mov" ->
                    "bestvideo[ext=mp4]$noHls+bestaudio[ext=m4a]$noHls/bestvideo$noHls+bestaudio$noHls/best$noHls/bestvideo+bestaudio/best"
                "webm" ->
                    "bestvideo[ext=webm]$noHls+bestaudio[ext=webm]$noHls/bestvideo$noHls+bestaudio$noHls/best$noHls/bestvideo+bestaudio/best"
                else ->
                    "bestvideo$noHls+bestaudio$noHls/best$noHls/bestvideo+bestaudio/best"
            }
        } else {
            when (containerExt) {
                "mp4", "mov" ->
                    "bestvideo[height<=$h][ext=mp4]$noHls+bestaudio[ext=m4a]$noHls/bestvideo[height<=$h]$noHls+bestaudio$noHls/best[height<=$h]$noHls/bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"
                "webm" ->
                    "bestvideo[height<=$h][ext=webm]$noHls+bestaudio[ext=webm]$noHls/bestvideo[height<=$h]$noHls+bestaudio$noHls/best[height<=$h]$noHls/bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"
                else ->
                    "bestvideo[height<=$h]$noHls+bestaudio$noHls/best[height<=$h]$noHls/bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"
            }
        }
    }

    private fun mapVideoInfo(rawUrl: String, info: VideoInfo): InspectedMedia {
        val allFormats: List<VideoFormat> = info.formats.orEmpty()
        val mappedStreams = allFormats.mapNotNull { fmt -> mapFormat(fmt) }

        val videoOnly = mappedStreams
            .filter { it.hasVideo && !it.hasAudio }
            .sortedWith(
                compareByDescending<MediaStreamOption> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.tbrKbps }
            )
            .distinctBy { "${it.height}_${it.fps}_${it.vcodec.take(6)}_${it.ext}" }

        val audioOnly = mappedStreams
            .filter { !it.hasVideo && it.hasAudio }
            .sortedByDescending { it.tbrKbps }
            .distinctBy { "${it.ext}_${it.acodec.take(6)}_${it.tbrKbps.toInt()}" }

        val combined = mappedStreams
            .filter { it.hasVideo && it.hasAudio }
            .sortedWith(
                compareByDescending<MediaStreamOption> { it.height }
                    .thenByDescending { it.tbrKbps }
            )

        val heights = mappedStreams
            .filter { it.hasVideo && it.height > 0 }
            .map { it.height }
            .distinct()
            .sortedDescending()

        val extractor = info.extractorKey ?: info.extractor ?: ""
        val platform = UrlExtractor.detectPlatform(rawUrl, extractor)

        return InspectedMedia(
            url = rawUrl,
            title = info.title?.takeIf { it.isNotBlank() } ?: "Untitled Media",
            uploader = info.uploader?.takeIf { it.isNotBlank() } ?: platform,
            platform = platform,
            durationSeconds = info.duration.toLong().coerceAtLeast(0L),
            thumbnailUrl = info.thumbnail?.takeIf { it.isNotBlank() },
            viewCount = info.viewCount?.toLongOrNull(),
            extractorKey = extractor,
            videoStreams = videoOnly,
            audioStreams = audioOnly,
            combinedStreams = combined,
            availableHeights = heights
        )
    }

    private fun mapFormat(fmt: VideoFormat): MediaStreamOption? {
        val id = fmt.formatId?.takeIf { it.isNotBlank() } ?: return null
        val ext = fmt.ext?.lowercase(Locale.US).orEmpty().ifBlank { "mp4" }
        if (ext == "mhtml" || ext == "jpg" || ext == "webp" || ext == "png") return null

        val vcodec = fmt.vcodec?.takeIf { it.isNotBlank() } ?: "none"
        val acodec = fmt.acodec?.takeIf { it.isNotBlank() } ?: "none"
        val hasVideo = !vcodec.equals("none", ignoreCase = true)
        val hasAudio = !acodec.equals("none", ignoreCase = true)
        if (!hasVideo && !hasAudio) return null

        val height = fmt.height
        val fps = fmt.fps
        val size = if (fmt.fileSize > 0L) fmt.fileSize else fmt.fileSizeApproximate
        val tbr = fmt.tbr.toDouble()
        val note = fmt.formatNote?.trim().orEmpty()

        val resolutionLabel = when {
            hasVideo && height > 0 -> {
                val fpsPart = if (fps > 30) "${fps}fps" else ""
                "${height}p${if (fpsPart.isNotEmpty()) " $fpsPart" else ""}"
            }
            hasVideo && note.isNotEmpty() -> note
            !hasVideo && tbr > 0 -> "${tbr.toInt()} kbps"
            !hasVideo -> "Audio (${ext.uppercase(Locale.US)})"
            else -> ext.uppercase(Locale.US)
        }

        return MediaStreamOption(
            formatId = id,
            ext = ext,
            resolutionLabel = resolutionLabel,
            height = height,
            fps = fps,
            vcodec = if (hasVideo) simplifyCodec(vcodec) else "none",
            acodec = if (hasAudio) simplifyCodec(acodec) else "none",
            tbrKbps = tbr,
            fileSizeBytes = size.coerceAtLeast(0L),
            hasVideo = hasVideo,
            hasAudio = hasAudio,
            formatNote = note
        )
    }

    private fun simplifyCodec(raw: String): String {
        val lower = raw.lowercase(Locale.US)
        return when {
            lower.startsWith("av01") -> "AV1"
            lower.startsWith("vp09") || lower.startsWith("vp9") -> "VP9"
            lower.startsWith("avc1") || lower.contains("h264") -> "H.264"
            lower.startsWith("hev1") || lower.startsWith("hvc1") || lower.contains("hevc") -> "HEVC"
            lower.startsWith("mp4a") -> "AAC"
            lower.contains("opus") -> "Opus"
            lower.contains("mp3") -> "MP3"
            lower.contains("flac") -> "FLAC"
            else -> raw.substringBefore('.').uppercase(Locale.US)
        }
    }

    private fun findPrimaryOutputFile(dir: File): File? {
        val excludedExtensions = setOf("part", "ytdl", "temp", "jpg", "jpeg", "png", "webp", "vtt", "srt", "json")
        return dir.listFiles()
            ?.filter { it.isFile && it.length() > 0L && it.extension.lowercase(Locale.US) !in excludedExtensions }
            ?.maxByOrNull { it.length() }
    }

    companion object {
        private const val TAG = "FluxDropMediaEngine"
        private const val MAX_LOG_CHARS = 20_000

        fun isCookieAuthError(message: String?): Boolean {
            if (message.isNullOrBlank()) return false
            val lower = message.lowercase(Locale.US)
            return lower.contains("sign in to confirm") ||
                lower.contains("not a bot") ||
                lower.contains("cookies") ||
                lower.contains("login required") ||
                lower.contains("authentication") ||
                lower.contains("sign in") ||
                lower.contains("confirm your age") ||
                lower.contains("403")
        }

        /**
         * Returns true ONLY for genuinely unrecoverable errors where trying another player client
         * or cookie strategy cannot possibly succeed. All other errors (403, 400, 429, SABR,
         * fragment failures, missing formats, bot checks, JS extraction errors) will automatically
         * fall through to the remaining strategies.
         */
        private fun isPermanentFatalError(message: String?, hasCookies: Boolean): Boolean {
            if (message.isNullOrBlank()) return false
            val lower = message.lowercase(Locale.US)
            return lower.contains("unsupported url") ||
                lower.contains("is not a valid url") ||
                lower.contains("no space left on device") ||
                lower.contains("drm") ||
                lower.contains("this video has been removed by the uploader") ||
                lower.contains("account associated with this video has been terminated") ||
                (!hasCookies && lower.contains("private video"))
        }
    }
}

class DownloadEngineException(
    message: String,
    val consoleLog: String,
    cause: Throwable? = null
) : Exception(message, cause)
