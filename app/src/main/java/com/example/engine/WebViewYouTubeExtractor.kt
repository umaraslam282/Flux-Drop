package com.example.engine

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.model.AudioFormatPreset
import com.example.data.model.DownloadExecutionResult
import com.example.data.model.DownloadMode
import com.example.data.model.DownloadProgressUpdate
import com.example.data.model.DownloadRequestConfig
import com.example.data.model.DownloadStatus
import com.example.data.model.VideoContainer
import com.example.util.Formatters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class CapturedWebStream(
    val url: String,
    val mimeType: String,
    val itag: Int,
    val contentLength: Long,
    val isVideo: Boolean,
    val isAudio: Boolean,
    val isProgressive: Boolean,
    val isHlsManifest: Boolean,
    val userAgent: String,
    val cookieHeader: String?,
    val referer: String
)

data class HlsVariant(
    val url: String,
    val height: Int,
    val bandwidth: Long,
    val audioGroupId: String?
)

data class HlsMasterParseResult(
    val videoVariants: List<HlsVariant>,
    val audioTracks: Map<String, String>,
    val fallbackAudioUrl: String?
)

data class WebViewExtractionResult(
    val videoId: String,
    val title: String,
    val author: String,
    val durationSeconds: Long,
    val thumbnailUrl: String?,
    val streams: List<CapturedWebStream>
)

/**
 * Bulletproof YouTube extractor powered by Android's real OS Chromium WebView.
 *
 * Why this works even when YouTube changes JS ciphers, PO tokens, or SABR:
 * Android's Chromium WebView runs YouTube's OWN live JavaScript (`base.js` + BotGuard + PO token
 * + `n`-sig solver) using the user's real browser cookies, then intercepts the freshly signed
 * `googlevideo.com` HLS `.m3u8` manifests and/or direct `videoplayback` streams.
 *
 * Zero external code downloaded; 100% Google Play compliant.
 */
class WebViewYouTubeExtractor(
    private val context: Context?,
    private val fastYouTubeEngine: FastYouTubeEngine
) {

    suspend fun download(
        jobId: String,
        config: DownloadRequestConfig,
        isCancelled: () -> Boolean,
        onMetadataResolved: suspend (title: String, author: String, thumbnailUrl: String?, durationSeconds: Long) -> Unit,
        onProgress: (DownloadProgressUpdate) -> Unit
    ): Result<DownloadExecutionResult> {
        val ctx = context ?: return Result.failure(IllegalStateException("Context required"))
        val videoId = FastYouTubeEngine.extractVideoId(config.url)
            ?: return Result.failure(IllegalArgumentException("Not a valid YouTube video URL"))

        val logBuilder = StringBuilder()
        fun log(line: String) {
            if (logBuilder.length < 16_000) logBuilder.appendLine(line)
        }

        onProgress(
            DownloadProgressUpdate(
                status = DownloadStatus.FETCHING_INFO,
                progress = 0.04f,
                etaSeconds = 0L,
                statusDetail = "Solving YouTube stream via Chrome engine…",
                logLine = "[WebEngine] Launching Chrome player solver for $videoId",
                usedFfmpegMerge = false
            )
        )
        log("[WebEngine] Solving YouTube stream for $videoId using OS Chromium WebView")

        // Phase 1: iOS Safari Mobile UA with MediaSource disabled -> YouTube's own JS produces
        // signed HLS `.m3u8` (up to 1080p/4K + AAC audio) AND/OR progressive MP4 with valid PO token!
        var extracted = extractInWebView(
            ctx = ctx,
            videoId = videoId,
            userAgent = IOS_SAFARI_UA,
            disableMediaSource = true,
            timeoutMs = 11_000L,
            isCancelled = isCancelled,
            log = ::log
        )

        // Phase 2: If Safari non-MSE didn't produce streams, try standard Android Chrome UA
        if (extracted == null && !isCancelled()) {
            log("[WebEngine] Phase 1 returned no streams; trying Android Chrome mode")
            extracted = extractInWebView(
                ctx = ctx,
                videoId = videoId,
                userAgent = ANDROID_CHROME_UA,
                disableMediaSource = false,
                timeoutMs = 10_000L,
                isCancelled = isCancelled,
                log = ::log
            )
        }

        if (isCancelled()) {
            return Result.failure(IllegalStateException("Cancelled"))
        }

        if (extracted == null || extracted.streams.isEmpty()) {
            return Result.failure(
                DownloadEngineException(
                    "Chrome player could not capture stream URL",
                    logBuilder.toString().trim()
                )
            )
        }

        runCatching {
            onMetadataResolved(
                extracted.title,
                extracted.author,
                extracted.thumbnailUrl,
                extracted.durationSeconds
            )
        }

        return withContext(Dispatchers.IO) {
            val stagingDir = File(ctx.cacheDir, "downloads/$jobId").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            val safeTitle = Formatters.sanitizeFileName(extracted.title, 70)

            try {
                // Prefer direct videoplayback GET streams first, then signed HLS .m3u8 manifest
                val hlsManifest = extracted.streams.firstOrNull { it.isHlsManifest }
                val directVideos = extracted.streams.filter { !it.isHlsManifest && it.isVideo && !it.isAudio }
                val directAudios = extracted.streams.filter { !it.isHlsManifest && it.isAudio && !it.isVideo }
                val directProgressives = extracted.streams.filter { !it.isHlsManifest && it.isProgressive }

                // 1) If we have a signed HLS master manifest (.m3u8), it has ALL resolutions (1080p/720p/480p/360p) + Audio!
                if (hlsManifest != null && (config.mode == DownloadMode.AUDIO || directVideos.isEmpty())) {
                    log("[WebEngine] Downloading signed HLS manifest via bundled FFmpeg")
                    val hlsResult = downloadFromHlsManifest(
                        ctx = ctx,
                        manifest = hlsManifest,
                        extracted = extracted,
                        config = config,
                        stagingDir = stagingDir,
                        safeTitle = safeTitle,
                        isCancelled = isCancelled,
                        onProgress = onProgress,
                        log = ::log
                    )
                    if (hlsResult != null) return@withContext Result.success(hlsResult)
                }

                // 2) Audio mode from direct audio stream
                if (config.mode == DownloadMode.AUDIO) {
                    val audioStream = directAudios.firstOrNull() ?: directProgressives.firstOrNull()
                    if (audioStream != null) {
                        val res = downloadSingleCapturedStream(
                            ctx = ctx,
                            stream = audioStream,
                            extracted = extracted,
                            config = config,
                            stagingDir = stagingDir,
                            safeTitle = safeTitle,
                            isAudioOnly = true,
                            isCancelled = isCancelled,
                            onProgress = onProgress,
                            log = ::log
                        )
                        if (res != null) return@withContext Result.success(res)
                    }
                }

                // 3) Adaptive video + audio captured directly
                if (directVideos.isNotEmpty() && directAudios.isNotEmpty()) {
                    val vStream = directVideos.maxByOrNull { it.contentLength } ?: directVideos.first()
                    val aStream = directAudios.maxByOrNull { it.contentLength } ?: directAudios.first()
                    val vFile = File(stagingDir, "${safeTitle}_v.mp4")
                    val aFile = File(stagingDir, "${safeTitle}_a.m4a")
                    val outFile = File(stagingDir, "$safeTitle.${config.container.ext}")

                    log("[WebEngine] Downloading adaptive captured streams (itag=${vStream.itag} + itag=${aStream.itag})")
                    downloadHttpDirect(
                        stream = vStream,
                        targetFile = vFile,
                        progressStart = 0.08f,
                        progressEnd = 0.78f,
                        isCancelled = isCancelled,
                        onProgress = onProgress
                    )
                    downloadHttpDirect(
                        stream = aStream,
                        targetFile = aFile,
                        progressStart = 0.78f,
                        progressEnd = 0.90f,
                        isCancelled = isCancelled,
                        onProgress = onProgress
                    )

                    onProgress(
                        DownloadProgressUpdate(
                            status = DownloadStatus.MERGING_FFMPEG,
                            progress = 0.93f,
                            etaSeconds = 0L,
                            statusDetail = "Merging video & audio…",
                            logLine = "[WebEngine] Merging captured streams into ${config.container.label}",
                            usedFfmpegMerge = true
                        )
                    )

                    val ok = fastYouTubeEngine.muxStreams(
                        ctx = ctx,
                        videoFile = vFile,
                        audioFile = aFile,
                        outputFile = outFile,
                        container = config.container,
                        title = extracted.title,
                        author = extracted.author,
                        log = ::log
                    )
                    runCatching { vFile.delete() }
                    runCatching { aFile.delete() }
                    if (ok && outFile.exists() && outFile.length() > 0L) {
                        return@withContext Result.success(
                            DownloadExecutionResult(
                                outputFile = outFile,
                                fileName = outFile.name,
                                mimeType = Formatters.guessMimeType(config.container.ext, false),
                                fileSizeBytes = outFile.length(),
                                usedFfmpegMerge = true,
                                fullLog = logBuilder.toString().trim()
                            )
                        )
                    }
                }

                // 4) Progressive MP4 captured directly (instant single-file download!)
                val prog = directProgressives.firstOrNull()
                if (prog != null) {
                    val res = downloadSingleCapturedStream(
                        ctx = ctx,
                        stream = prog,
                        extracted = extracted,
                        config = config,
                        stagingDir = stagingDir,
                        safeTitle = safeTitle,
                        isAudioOnly = false,
                        isCancelled = isCancelled,
                        onProgress = onProgress,
                        log = ::log
                    )
                    if (res != null) return@withContext Result.success(res)
                }

                // 5) Fallback to HLS manifest if we haven't tried it yet
                if (hlsManifest != null) {
                    val hlsResult = downloadFromHlsManifest(
                        ctx = ctx,
                        manifest = hlsManifest,
                        extracted = extracted,
                        config = config,
                        stagingDir = stagingDir,
                        safeTitle = safeTitle,
                        isCancelled = isCancelled,
                        onProgress = onProgress,
                        log = ::log
                    )
                    if (hlsResult != null) return@withContext Result.success(hlsResult)
                }

                Result.failure(
                    DownloadEngineException(
                        "Captured streams could not be downloaded",
                        logBuilder.toString().trim()
                    )
                )
            } catch (e: Exception) {
                log("[WebEngine] Error: ${e.message}")
                Result.failure(DownloadEngineException(e.message ?: "WebView extractor error", logBuilder.toString().trim(), e))
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun extractInWebView(
        ctx: Context,
        videoId: String,
        userAgent: String,
        disableMediaSource: Boolean,
        timeoutMs: Long,
        isCancelled: () -> Boolean,
        log: (String) -> Unit
    ): WebViewExtractionResult? {
        val captured = CopyOnWriteArrayList<CapturedWebStream>()
        val readySignal = CompletableDeferred<Unit>()
        val resolvedTitle = AtomicReference("YouTube Video")
        val resolvedAuthor = AtomicReference("YouTube")
        val resolvedDuration = AtomicLong(0L)
        val resolvedThumb = AtomicReference<String?>("https://i.ytimg.com/vi/$videoId/hqdefault.jpg")

        val watchUrl = "https://m.youtube.com/watch?v=$videoId"
        val cookieHeader = runCatching { CookieManager.getInstance().getCookie(watchUrl) }.getOrNull()

        fun checkReady() {
            val hasHls = captured.any { it.isHlsManifest }
            val hasProg = captured.any { !it.isHlsManifest && it.isProgressive }
            val hasPair = captured.any { !it.isHlsManifest && it.isVideo && !it.isAudio } &&
                captured.any { !it.isHlsManifest && it.isAudio && !it.isVideo }
            if (hasHls || hasProg || hasPair) {
                readySignal.complete(Unit)
            }
        }

        fun recordCandidateUrl(rawUrl: String, method: String = "GET", sourceTag: String = "net") {
            if (method != "GET") return
            val lower = rawUrl.lowercase(Locale.US)
            if (lower.contains("sabr=1")) return

            val isHls = lower.contains(".m3u8") &&
                (lower.contains("googlevideo.com") || lower.contains("youtube.com"))
            val isPlayback = lower.contains("googlevideo.com/videoplayback")

            if (!isHls && !isPlayback) return

            val cleanUrl = if (isPlayback) cleanVideoPlaybackUrl(rawUrl) else rawUrl
            if (captured.any { it.url == cleanUrl }) return

            val parsed = parseCapturedStreamMeta(
                url = cleanUrl,
                isHls = isHls,
                userAgent = userAgent,
                cookieHeader = cookieHeader,
                referer = "https://m.youtube.com/"
            ) ?: return

            captured.add(parsed)
            log("[WebEngine:$sourceTag] Captured ${if (isHls) "HLS .m3u8" else "itag=${parsed.itag} (${parsed.mimeType})"}")
            checkReady()
        }

        var webView: WebView? = null
        try {
            withContext(Dispatchers.Main) {
                val wv = WebView(ctx).apply {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        userAgentString = userAgent
                        blockNetworkImage = true
                    }

                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onMeta(jsonStr: String) {
                                runCatching {
                                    val obj = JSONObject(jsonStr)
                                    obj.optString("title").trim().takeIf { it.isNotBlank() }?.let { resolvedTitle.set(it) }
                                    obj.optString("author").trim().takeIf { it.isNotBlank() }?.let { resolvedAuthor.set(it) }
                                    obj.optLong("duration", 0L).takeIf { it > 0L }?.let { resolvedDuration.set(it) }
                                    obj.optString("thumb").trim().takeIf { it.isNotBlank() }?.let { resolvedThumb.set(it) }
                                    val videoSrc = obj.optString("videoSrc").trim()
                                    if (videoSrc.startsWith("http")) {
                                        recordCandidateUrl(videoSrc, "GET", "dom")
                                    }
                                    val hlsUrl = obj.optString("hlsUrl").trim()
                                    if (hlsUrl.startsWith("http")) {
                                        recordCandidateUrl(hlsUrl, "GET", "player")
                                    }
                                    val formats = obj.optJSONArray("directUrls")
                                    if (formats != null) {
                                        for (i in 0 until formats.length()) {
                                            val u = formats.optString(i).trim()
                                            if (u.startsWith("http")) {
                                                recordCandidateUrl(u, "GET", "player")
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        "FluxDropBridge"
                    )

                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString() ?: return null
                            val method = request.method ?: "GET"
                            recordCandidateUrl(reqUrl, method, "net")
                            return null
                        }

                        override fun onPageStarted(
                            view: WebView?,
                            url: String?,
                            favicon: android.graphics.Bitmap?
                        ) {
                            if (disableMediaSource) {
                                view?.evaluateJavascript(DISABLE_MSE_JS, null)
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            view?.evaluateJavascript(PROBE_AND_PLAY_JS, null)
                        }
                    }

                    // Give WebView a realistic viewport so YouTube mounts its full player
                    layout(0, 0, 1080, 1920)
                    onResume()
                    resumeTimers()
                    loadUrl(watchUrl)
                }
                webView = wv
            }

            // Poll JS every 750ms to mute + trigger playback + read ytInitialPlayerResponse until ready
            val deadline = System.currentTimeMillis() + timeoutMs
            withTimeoutOrNull(timeoutMs) {
                while (!readySignal.isCompleted && !isCancelled() && System.currentTimeMillis() < deadline) {
                    withContext(Dispatchers.Main) {
                        if (disableMediaSource) {
                            webView?.evaluateJavascript(DISABLE_MSE_JS, null)
                        }
                        webView?.evaluateJavascript(PROBE_AND_PLAY_JS, null)
                    }
                    delay(650L)
                }
            }
        } catch (e: Exception) {
            log("[WebEngine] WebView error: ${e.message}")
        } finally {
            withContext(Dispatchers.Main) {
                runCatching {
                    webView?.apply {
                        stopLoading()
                        loadUrl("about:blank")
                        clearHistory()
                        removeJavascriptInterface("FluxDropBridge")
                        onPause()
                        destroy()
                    }
                }
                webView = null
            }
        }

        if (captured.isEmpty()) return null
        return WebViewExtractionResult(
            videoId = videoId,
            title = resolvedTitle.get(),
            author = resolvedAuthor.get(),
            durationSeconds = resolvedDuration.get(),
            thumbnailUrl = resolvedThumb.get(),
            streams = captured.toList()
        )
    }

    private fun downloadFromHlsManifest(
        ctx: Context,
        manifest: CapturedWebStream,
        extracted: WebViewExtractionResult,
        config: DownloadRequestConfig,
        stagingDir: File,
        safeTitle: String,
        isCancelled: () -> Boolean,
        onProgress: (DownloadProgressUpdate) -> Unit,
        log: (String) -> Unit
    ): DownloadExecutionResult? {
        val m3u8Text = fetchText(manifest.url, manifest.userAgent, manifest.cookieHeader, manifest.referer)
            ?: return null
        val parsedHls = parseHlsMasterPlaylist(m3u8Text, manifest.url)

        val headerStr = buildString {
            append("User-Agent: ${manifest.userAgent}\r\n")
            append("Referer: ${manifest.referer}\r\n")
            if (!manifest.cookieHeader.isNullOrBlank()) {
                append("Cookie: ${manifest.cookieHeader}\r\n")
            }
        }

        if (config.mode == DownloadMode.AUDIO) {
            val audioPlaylistUrl = parsedHls.fallbackAudioUrl
                ?: parsedHls.audioTracks.values.firstOrNull()
                ?: manifest.url
            val outFile = File(stagingDir, "$safeTitle.${config.audioFormat.ext}")
            onProgress(
                DownloadProgressUpdate(
                    status = DownloadStatus.DOWNLOADING,
                    progress = 0.25f,
                    etaSeconds = 0L,
                    statusDetail = "Downloading & converting ${config.audioFormat.label}…",
                    logLine = "[WebEngine] Streaming HLS audio -> ${config.audioFormat.label}",
                    usedFfmpegMerge = true
                )
            )
            val kbps = when (config.audioQuality.ytDlpArg) {
                "128K" -> "128k"
                "192K" -> "192k"
                "320K" -> "320k"
                else -> "192k"
            }
            val args = buildList {
                add("-y")
                add("-headers"); add(headerStr)
                add("-i"); add(audioPlaylistUrl)
                add("-vn")
                when (config.audioFormat) {
                    AudioFormatPreset.MP3 -> { add("-c:a"); add("libmp3lame"); add("-b:a"); add(kbps) }
                    AudioFormatPreset.M4A -> { add("-c:a"); add("aac"); add("-b:a"); add(kbps) }
                    AudioFormatPreset.OPUS -> { add("-c:a"); add("libopus"); add("-b:a"); add(kbps) }
                    AudioFormatPreset.FLAC -> { add("-c:a"); add("flac") }
                    AudioFormatPreset.WAV -> { add("-c:a"); add("pcm_s16le") }
                }
                add("-metadata"); add("title=${extracted.title}")
                add("-metadata"); add("artist=${extracted.author}")
                add(outFile.absolutePath)
            }
            val ok = fastYouTubeEngine.runBundledFfmpegPublic(ctx, args, log)
            if (ok && outFile.exists() && outFile.length() > 0L && !isCancelled()) {
                return DownloadExecutionResult(
                    outputFile = outFile,
                    fileName = outFile.name,
                    mimeType = Formatters.guessMimeType(config.audioFormat.ext, true),
                    fileSizeBytes = outFile.length(),
                    usedFfmpegMerge = true,
                    fullLog = "[WebEngine] Completed HLS audio extraction (${outFile.name})"
                )
            }
            return null
        }

        val targetMaxHeight = config.videoQuality.maxHeight ?: Int.MAX_VALUE
        val bestVariant = parsedHls.videoVariants
            .filter { it.height in 1..targetMaxHeight }
            .maxWithOrNull(compareBy<HlsVariant> { it.height }.thenBy { it.bandwidth })
            ?: parsedHls.videoVariants.maxWithOrNull(compareBy<HlsVariant> { it.height }.thenBy { it.bandwidth })

        val chosenVideoUrl = bestVariant?.url ?: manifest.url
        val chosenAudioUrl = bestVariant?.audioGroupId?.let { parsedHls.audioTracks[it] }
            ?: parsedHls.fallbackAudioUrl
        val outFile = File(stagingDir, "$safeTitle.${config.container.ext}")
        val resLabel = bestVariant?.height?.takeIf { it > 0 }?.let { "${it}p" } ?: "HD"

        onProgress(
            DownloadProgressUpdate(
                status = DownloadStatus.DOWNLOADING,
                progress = 0.25f,
                etaSeconds = 0L,
                statusDetail = "Downloading $resLabel stream via FFmpeg…",
                logLine = "[WebEngine] Streaming signed HLS $resLabel -> ${config.container.label}",
                usedFfmpegMerge = true
            )
        )

        val args = buildList {
            add("-y")
            add("-headers"); add(headerStr)
            add("-i"); add(chosenVideoUrl)
            if (!chosenAudioUrl.isNullOrBlank() && chosenAudioUrl != chosenVideoUrl) {
                add("-headers"); add(headerStr)
                add("-i"); add(chosenAudioUrl)
                add("-map"); add("0:v:0")
                add("-map"); add("1:a:0")
            }
            add("-c"); add("copy")
            if (config.container == VideoContainer.MP4 || config.container == VideoContainer.MOV) {
                add("-bsf:a"); add("aac_adtstoasc")
                add("-movflags"); add("+faststart")
            }
            add("-metadata"); add("title=${extracted.title}")
            add("-metadata"); add("artist=${extracted.author}")
            add(outFile.absolutePath)
        }

        val ok = fastYouTubeEngine.runBundledFfmpegPublic(ctx, args, log)
        if (ok && outFile.exists() && outFile.length() > 0L && !isCancelled()) {
            return DownloadExecutionResult(
                outputFile = outFile,
                fileName = outFile.name,
                mimeType = Formatters.guessMimeType(config.container.ext, false),
                fileSizeBytes = outFile.length(),
                usedFfmpegMerge = true,
                fullLog = "[WebEngine] Completed HLS $resLabel download (${outFile.name})"
            )
        }
        return null
    }

    private fun downloadSingleCapturedStream(
        ctx: Context,
        stream: CapturedWebStream,
        extracted: WebViewExtractionResult,
        config: DownloadRequestConfig,
        stagingDir: File,
        safeTitle: String,
        isAudioOnly: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (DownloadProgressUpdate) -> Unit,
        log: (String) -> Unit
    ): DownloadExecutionResult? {
        val rawExt = if (stream.mimeType.contains("webm", true)) "webm" else if (isAudioOnly) "m4a" else "mp4"
        val rawFile = File(stagingDir, "${safeTitle}_raw.$rawExt")
        downloadHttpDirect(
            stream = stream,
            targetFile = rawFile,
            progressStart = 0.08f,
            progressEnd = 0.88f,
            isCancelled = isCancelled,
            onProgress = onProgress
        )

        val targetExt = if (isAudioOnly) config.audioFormat.ext else config.container.ext
        val finalFile = File(stagingDir, "$safeTitle.$targetExt")

        val needsConvert = if (isAudioOnly) {
            !(config.audioFormat == AudioFormatPreset.M4A && rawExt == "m4a")
        } else {
            rawExt != targetExt
        }

        var usedFfmpeg = false
        if (needsConvert) {
            onProgress(
                DownloadProgressUpdate(
                    status = DownloadStatus.MERGING_FFMPEG,
                    progress = 0.92f,
                    etaSeconds = 0L,
                    statusDetail = "Finalizing ${targetExt.uppercase(Locale.US)}…",
                    logLine = "[WebEngine] Converting to $targetExt via FFmpeg",
                    usedFfmpegMerge = true
                )
            )
            val ok = if (isAudioOnly) {
                fastYouTubeEngine.transcodeAudio(
                    ctx = ctx,
                    inputFile = rawFile,
                    outputFile = finalFile,
                    format = config.audioFormat,
                    bitrateArg = config.audioQuality.ytDlpArg,
                    title = extracted.title,
                    author = extracted.author,
                    log = log
                )
            } else {
                fastYouTubeEngine.runBundledFfmpegPublic(
                    ctx,
                    listOf("-y", "-i", rawFile.absolutePath, "-c", "copy", finalFile.absolutePath),
                    log
                )
            }
            if (ok && finalFile.exists() && finalFile.length() > 0L) {
                runCatching { rawFile.delete() }
                usedFfmpeg = true
            } else {
                rawFile.renameTo(finalFile)
            }
        } else {
            rawFile.renameTo(finalFile)
        }

        val out = if (finalFile.exists() && finalFile.length() > 0L) finalFile else rawFile
        if (!out.exists() || out.length() == 0L) return null
        val ext = out.extension.ifBlank { targetExt }
        return DownloadExecutionResult(
            outputFile = out,
            fileName = out.name,
            mimeType = Formatters.guessMimeType(ext, isAudioOnly),
            fileSizeBytes = out.length(),
            usedFfmpegMerge = usedFfmpeg,
            fullLog = "[WebEngine] Direct captured stream saved (${out.name})"
        )
    }

    private fun downloadHttpDirect(
        stream: CapturedWebStream,
        targetFile: File,
        progressStart: Float,
        progressEnd: Float,
        isCancelled: () -> Boolean,
        onProgress: (DownloadProgressUpdate) -> Unit
    ) {
        var totalKnown = stream.contentLength
        var downloaded = 0L
        val startMs = System.currentTimeMillis()
        var lastEmitMs = 0L

        FileOutputStream(targetFile).use { fos ->
            var attempt = 0
            while (attempt < 4) {
                attempt++
                val conn = (URL(stream.url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", stream.userAgent)
                    setRequestProperty("Referer", stream.referer)
                    setRequestProperty("Origin", "https://m.youtube.com")
                    if (!stream.cookieHeader.isNullOrBlank()) {
                        setRequestProperty("Cookie", stream.cookieHeader)
                    }
                    if (downloaded > 0L) {
                        setRequestProperty("Range", "bytes=$downloaded-")
                    }
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code downloading captured stream")
                    }
                    if (totalKnown <= 0L) {
                        val cl = conn.contentLengthLong
                        if (cl > 0L) totalKnown = downloaded + cl
                    }
                    val buf = ByteArray(64 * 1024)
                    conn.inputStream.use { input ->
                        while (true) {
                            if (isCancelled()) throw IllegalStateException("Cancelled")
                            val n = input.read(buf)
                            if (n == -1) break
                            fos.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 200L) {
                                lastEmitMs = now
                                val elapsedSec = ((now - startMs).coerceAtLeast(250L)) / 1000.0
                                val bps = downloaded / elapsedSec
                                val speedMb = bps / (1024.0 * 1024.0)
                                val frac = if (totalKnown > 0L) {
                                    (downloaded.toFloat() / totalKnown.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0.5f
                                }
                                val overall = progressStart + frac * (progressEnd - progressStart)
                                val eta = if (totalKnown > downloaded && bps > 1000.0) {
                                    ((totalKnown - downloaded) / bps).toLong().coerceAtLeast(1L)
                                } else {
                                    0L
                                }
                                val pct = (overall * 100).toInt().coerceIn(1, 99)
                                val speedStr = String.format(Locale.US, "%.1f MB/s", speedMb)
                                val detail = if (totalKnown > 0L) {
                                    "Downloading $pct% • $speedStr (${Formatters.formatFileSize(downloaded)}/${Formatters.formatFileSize(totalKnown)})"
                                } else {
                                    "Downloading • $speedStr (${Formatters.formatFileSize(downloaded)})"
                                }
                                onProgress(
                                    DownloadProgressUpdate(
                                        status = DownloadStatus.DOWNLOADING,
                                        progress = overall,
                                        etaSeconds = eta,
                                        statusDetail = detail,
                                        logLine = null,
                                        usedFfmpegMerge = false
                                    )
                                )
                            }
                        }
                    }
                    if (totalKnown <= 0L || downloaded >= totalKnown) break
                } finally {
                    conn.disconnect()
                }
            }
        }
        if (downloaded <= 0L) {
            throw IllegalStateException("Captured stream returned 0 bytes")
        }
    }

    private fun fetchText(
        url: String,
        userAgent: String,
        cookieHeader: String?,
        referer: String
    ): String? {
        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Referer", referer)
                if (!cookieHeader.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookieHeader)
                }
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    companion object {
        private const val TAG = "WebViewYouTubeExtractor"

        private const val IOS_SAFARI_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"

        private const val ANDROID_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private const val DISABLE_MSE_JS = """
            (function(){
                try {
                    Object.defineProperty(window, 'MediaSource', { value: undefined, configurable: true });
                    Object.defineProperty(window, 'ManagedMediaSource', { value: undefined, configurable: true });
                } catch(e) {}
            })();
        """

        private const val PROBE_AND_PLAY_JS = """
            (function(){
                try {
                    var vids = document.querySelectorAll('video');
                    var vSrc = '';
                    for (var i = 0; i < vids.length; i++) {
                        vids[i].muted = true;
                        vids[i].volume = 0;
                        if (vids[i].currentSrc && vids[i].currentSrc.indexOf('http') === 0) vSrc = vids[i].currentSrc;
                        else if (vids[i].src && vids[i].src.indexOf('http') === 0) vSrc = vids[i].src;
                        if (vids[i].paused) { vids[i].play().catch(function(){}); }
                    }
                    var playBtn = document.querySelector('.ytp-large-play-button, button[aria-label="Play"], .player-control-play-pause-icon');
                    if (playBtn && !vSrc) { try { playBtn.click(); } catch(e) {} }
                    var pr = window.ytInitialPlayerResponse;
                    var out = { title: '', author: '', duration: 0, thumb: '', videoSrc: vSrc, hlsUrl: '', directUrls: [] };
                    if (pr && pr.videoDetails) {
                        out.title = pr.videoDetails.title || '';
                        out.author = pr.videoDetails.author || '';
                        out.duration = parseInt(pr.videoDetails.lengthSeconds || '0', 10) || 0;
                        var ts = pr.videoDetails.thumbnail && pr.videoDetails.thumbnail.thumbnails;
                        if (ts && ts.length) out.thumb = ts[ts.length - 1].url || '';
                    }
                    if (pr && pr.streamingData) {
                        if (pr.streamingData.hlsManifestUrl) out.hlsUrl = pr.streamingData.hlsManifestUrl;
                        var fmts = pr.streamingData.formats || [];
                        for (var j = 0; j < fmts.length; j++) {
                            if (fmts[j] && fmts[j].url) out.directUrls.push(fmts[j].url);
                        }
                        var afmts = pr.streamingData.adaptiveFormats || [];
                        for (var k = 0; k < afmts.length; k++) {
                            if (afmts[k] && afmts[k].url) out.directUrls.push(afmts[k].url);
                        }
                    }
                    if (window.FluxDropBridge && (out.title || out.videoSrc || out.hlsUrl || out.directUrls.length)) {
                        window.FluxDropBridge.onMeta(JSON.stringify(out));
                    }
                } catch(e) {}
            })();
        """

        /**
         * Strips transient chunk/buffer query parameters (`range`, `rn`, `rbuf`, `ump`) from a
         * Chrome-captured `googlevideo.com/videoplayback` URL while preserving all signature,
         * `n`-parameter, expiry, and `pot` (PO Token) parameters.
         */
        fun cleanVideoPlaybackUrl(rawUrl: String): String {
            val qIdx = rawUrl.indexOf('?')
            if (qIdx < 0) return rawUrl
            val base = rawUrl.substring(0, qIdx)
            val query = rawUrl.substring(qIdx + 1)
            val dropKeys = setOf("range", "rn", "rbuf", "ump", "alr", "cver")
            val kept = query.split('&').filter { pair ->
                val key = pair.substringBefore('=').lowercase(Locale.US)
                key.isNotEmpty() && key !in dropKeys
            }
            return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
        }

        fun parseCapturedStreamMeta(
            url: String,
            isHls: Boolean,
            userAgent: String,
            cookieHeader: String?,
            referer: String
        ): CapturedWebStream? {
            if (isHls) {
                return CapturedWebStream(
                    url = url,
                    mimeType = "application/x-mpegURL",
                    itag = 0,
                    contentLength = 0L,
                    isVideo = true,
                    isAudio = true,
                    isProgressive = false,
                    isHlsManifest = true,
                    userAgent = userAgent,
                    cookieHeader = cookieHeader,
                    referer = referer
                )
            }

            val params = parseQueryParams(url)
            val mime = params["mime"].orEmpty().lowercase(Locale.US)
            val itag = params["itag"]?.toIntOrNull() ?: 0
            val clen = params["clen"]?.toLongOrNull() ?: 0L
            if (mime.isBlank() && itag == 0) return null

            val progressiveItags = setOf(18, 22, 37, 38, 43)
            val isProg = itag in progressiveItags
            val isVideo = mime.startsWith("video/") || isProg
            val isAudio = mime.startsWith("audio/") || isProg
            if (!isVideo && !isAudio) return null

            return CapturedWebStream(
                url = url,
                mimeType = mime.ifBlank { if (isVideo) "video/mp4" else "audio/mp4" },
                itag = itag,
                contentLength = clen,
                isVideo = isVideo,
                isAudio = isAudio,
                isProgressive = isProg,
                isHlsManifest = false,
                userAgent = userAgent,
                cookieHeader = cookieHeader,
                referer = referer
            )
        }

        fun parseHlsMasterPlaylist(content: String, baseUrl: String): HlsMasterParseResult {
            val variants = mutableListOf<HlsVariant>()
            val audioTracks = linkedMapOf<String, String>()
            var fallbackAudio: String? = null
            val lines = content.lineSequence().map { it.trim() }.toList()

            val resRegex = Regex("""RESOLUTION=\d+x(\d+)""")
            val bwRegex = Regex("""BANDWIDTH=(\d+)""")
            val audioGroupRegex = Regex("""AUDIO="([^"]+)"""")
            val groupIdRegex = Regex("""GROUP-ID="([^"]+)"""")
            val uriRegex = Regex("""URI="([^"]+)"""")

            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                if (line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=AUDIO")) {
                    val groupId = groupIdRegex.find(line)?.groupValues?.get(1)
                    val uri = uriRegex.find(line)?.groupValues?.get(1)?.let { resolveRelativeUrl(baseUrl, it) }
                    if (!uri.isNullOrBlank()) {
                        if (groupId != null) {
                            // Prefer higher-listed or default audio tracks
                            if (!audioTracks.containsKey(groupId) || line.contains("DEFAULT=YES")) {
                                audioTracks[groupId] = uri
                            }
                        }
                        if (fallbackAudio == null || line.contains("DEFAULT=YES")) {
                            fallbackAudio = uri
                        }
                    }
                } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    val height = resRegex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val bw = bwRegex.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val audioGroup = audioGroupRegex.find(line)?.groupValues?.get(1)
                    val nextUrl = lines.getOrNull(i + 1)?.takeIf { it.isNotBlank() && !it.startsWith("#") }
                    if (nextUrl != null) {
                        variants.add(
                            HlsVariant(
                                url = resolveRelativeUrl(baseUrl, nextUrl),
                                height = height,
                                bandwidth = bw,
                                audioGroupId = audioGroup
                            )
                        )
                        i++
                    }
                }
                i++
            }
            return HlsMasterParseResult(variants, audioTracks, fallbackAudio)
        }

        private fun resolveRelativeUrl(baseUrl: String, ref: String): String {
            return if (ref.startsWith("http://") || ref.startsWith("https://")) {
                ref
            } else {
                runCatching { URL(URL(baseUrl), ref).toString() }.getOrDefault(ref)
            }
        }

        private fun parseQueryParams(url: String): Map<String, String> {
            val qIdx = url.indexOf('?')
            if (qIdx < 0) return emptyMap()
            val map = linkedMapOf<String, String>()
            url.substring(qIdx + 1).split('&').forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = pair.substring(0, eq).lowercase(Locale.US)
                    val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }
                        .getOrDefault(pair.substring(eq + 1))
                    map[k] = v
                }
            }
            return map
        }
    }
}
