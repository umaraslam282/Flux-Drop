package com.example.engine

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import com.example.data.preferences.CookieStore
import com.example.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.coroutineContext

data class InstagramMediaItem(
    val canonicalKey: String,
    val shortcode: String,
    val slideIndex: Int,
    val isVideo: Boolean,
    val mediaUrl: String,
    val thumbnailUrl: String?,
    val caption: String,
    val uploader: String,
    val sourceTag: String // "IG Reel", "IG Post", "IG Carousel"
)

data class InstagramProfileBundle(
    val username: String,
    val fullName: String,
    val avatarUrl: String?,
    val items: List<InstagramMediaItem>,
    val postsTabCount: Int,
    val reelsTabCount: Int,
    val carouselsExpandedCount: Int
)

/**
 * Native Kotlin Instagram extraction engine supporting:
 * - Single Reels, Posts, and full multi-slide Carousels (every photo & video slide)
 * - Full Profile Sync combining Posts Tab + Carousels + Reels Tab with cross-tab deduplication
 * - Multi-endpoint fallback chain (API v1 -> Web Profile GraphQL -> Embed Captioned -> Meta tags)
 */
class InstagramEngine(
    private val context: Context,
    private val cookieStore: CookieStore
) {

    /**
     * Read-only version check against GitHub Releases API for gallery-dl upstream tracking
     * (never downloads or executes remote code).
     */
    suspend fun checkLatestGalleryDlVersion(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("https://api.github.com/repos/mikf/gallery-dl/releases/latest").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "FluxDrop-Android")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("HTTP ${conn.responseCode}")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                JSONObject(body).optString("tag_name").trim().ifEmpty {
                    throw IllegalStateException("No tag")
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Fetches a single Instagram Reel, Post, or full multi-slide Carousel using a 3-layer fallback chain.
     */
    suspend fun fetchSingleMedia(
        rawUrl: String,
        shortcodeHint: String?,
        useCookies: Boolean
    ): Result<List<InstagramMediaItem>> = withContext(Dispatchers.IO) {
        val cookieHeader = if (useCookies) resolveInstagramCookieHeader() else ""
        val csrfToken = extractCookieValue(cookieHeader, "csrftoken")
        val shortcode = shortcodeHint ?: extractShortcodeFromUrl(rawUrl)

        val collected = linkedMapOf<String, InstagramMediaItem>()

        // Layer 1: Authenticated JSON API (?__a=1&__d=dis)
        if (!shortcode.isNullOrBlank()) {
            runCatching {
                val jsonUrl = "https://www.instagram.com/p/$shortcode/?__a=1&__d=dis"
                val body = httpGet(jsonUrl, cookieHeader, csrfToken)
                if (body.trimStart().startsWith("{")) {
                    val root = JSONObject(body)
                    // v1 items array
                    val itemsArr = root.optJSONArray("items")
                    if (itemsArr != null && itemsArr.length() > 0) {
                        parseV1MediaObject(
                            obj = itemsArr.getJSONObject(0),
                            fallbackUser = "Instagram",
                            defaultSourceTag = if (rawUrl.contains("/reel", true)) "IG Reel" else "IG Post",
                            out = collected
                        )
                    }
                    // GraphQL shortcode_media fallback
                    val gqlMedia = root.optJSONObject("graphql")?.optJSONObject("shortcode_media")
                    if (gqlMedia != null && collected.isEmpty()) {
                        parseGraphQlMediaNode(
                            node = gqlMedia,
                            fallbackUser = "Instagram",
                            defaultSourceTag = if (rawUrl.contains("/reel", true)) "IG Reel" else "IG Post",
                            out = collected
                        )
                    }
                }
            }.onFailure { Log.w(TAG, "Layer 1 IG JSON failed: ${it.message}") }
        }

        // Layer 2: Public Embed Captioned page (works for many public Reels & Carousels even without cookies!)
        if (collected.isEmpty() && !shortcode.isNullOrBlank()) {
            runCatching {
                val embedUrl = "https://www.instagram.com/p/$shortcode/embed/captioned/"
                val html = httpGet(embedUrl, cookieHeader, csrfToken)
                parseEmbedHtml(html, shortcode, rawUrl.contains("/reel", true), collected)
            }.onFailure { Log.w(TAG, "Layer 2 IG embed failed: ${it.message}") }
        }

        // Layer 3: Direct HTML OpenGraph meta tag extraction
        if (collected.isEmpty()) {
            runCatching {
                val html = httpGet(rawUrl, cookieHeader, csrfToken)
                parseOpenGraphFallback(html, shortcode ?: "ig_${System.currentTimeMillis()}", collected)
            }.onFailure { Log.w(TAG, "Layer 3 IG OpenGraph failed: ${it.message}") }
        }

        if (collected.isNotEmpty()) {
            Result.success(collected.values.toList())
        } else {
            val needLogin = cookieHeader.isBlank()
            Result.failure(
                IllegalStateException(
                    if (needLogin) {
                        "Instagram requested sign-in cookies to access this post/reel."
                    } else {
                        "Could not extract media from Instagram post."
                    }
                )
            )
        }
    }

    /**
     * Fetches a full Instagram profile across Posts tab, Carousels, AND Reels tab,
     * deduplicating cross-posted items so nothing is ever downloaded twice.
     */
    suspend fun fetchFullProfile(
        username: String,
        useCookies: Boolean,
        maxPagesPerTab: Int = 6,
        onStatus: (String) -> Unit
    ): Result<InstagramProfileBundle> = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().removePrefix("@").trim('/')
        val cookieHeader = if (useCookies) resolveInstagramCookieHeader() else ""
        val csrfToken = extractCookieValue(cookieHeader, "csrftoken")

        onStatus("Connecting to @$cleanUser profile…")

        // Step 1: Fetch web_profile_info to resolve userId + seed timeline posts/carousels
        val profileJson = runCatching {
            val url = "https://www.instagram.com/api/v1/users/web_profile_info/?username=${
                URLEncoder.encode(cleanUser, "UTF-8")
            }"
            val raw = httpGet(url, cookieHeader, csrfToken)
            if (!raw.trimStart().startsWith("{")) {
                throw IllegalStateException("Instagram login required to view @$cleanUser profile.")
            }
            JSONObject(raw)
        }.getOrElse { err ->
            return@withContext Result.failure(
                IllegalStateException(
                    if (cookieHeader.isBlank()) {
                        "Instagram requires sign-in cookies to sync @$cleanUser's profile. Tap Sign In and select Instagram."
                    } else {
                        "Could not load @$cleanUser profile: ${err.message}"
                    }
                )
            )
        }

        val userObj = profileJson.optJSONObject("data")?.optJSONObject("user")
            ?: return@withContext Result.failure(
                IllegalStateException("Profile @$cleanUser was not found or requires Instagram login cookies.")
            )

        val userId = userObj.optString("id").trim()
        val fullName = userObj.optString("full_name").ifBlank { "@$cleanUser" }
        val avatarUrl = userObj.optString("profile_pic_url_hd").ifBlank {
            userObj.optString("profile_pic_url").ifBlank { null }
        }
        val isPrivate = userObj.optBoolean("is_private", false)

        val deduped = linkedMapOf<String, InstagramMediaItem>()
        var postsTabCount = 0
        var reelsTabCount = 0
        var carouselsExpanded = 0

        // Seed from web_profile_info GraphQL timeline edges (works even if feed/user endpoint throttles!)
        val seedEdges = userObj.optJSONObject("edge_owner_to_timeline_media")?.optJSONArray("edges")
        if (seedEdges != null) {
            for (i in 0 until seedEdges.length()) {
                val node = seedEdges.optJSONObject(i)?.optJSONObject("node") ?: continue
                val before = deduped.size
                val wasCarousel = node.optString("__typename").contains("Sidecar", ignoreCase = true)
                parseGraphQlMediaNode(node, cleanUser, "IG Post", deduped)
                val added = deduped.size - before
                if (added > 0) {
                    postsTabCount += added
                    if (wasCarousel) carouselsExpanded++
                }
            }
        }

        // Step 2: Paginate Tab 1 — Posts & Carousels Feed (/api/v1/feed/user/<id>/)
        if (userId.isNotBlank()) {
            var nextMaxId: String? = null
            for (page in 1..maxPagesPerTab) {
                coroutineContext.ensureActive()
                onStatus("Scanning @$cleanUser Posts & Carousels (page $page)…")
                val feedUrl = buildString {
                    append("https://www.instagram.com/api/v1/feed/user/")
                    append(URLEncoder.encode(cleanUser, "UTF-8"))
                    append("/username/?count=33")
                    if (!nextMaxId.isNullOrBlank()) {
                        append("&max_id=")
                        append(URLEncoder.encode(nextMaxId, "UTF-8"))
                    }
                }
                val feedJson = runCatching {
                    val raw = httpGet(feedUrl, cookieHeader, csrfToken)
                    if (raw.trimStart().startsWith("{")) JSONObject(raw) else null
                }.getOrNull() ?: break

                val itemsArr = feedJson.optJSONArray("items") ?: break
                if (itemsArr.length() == 0) break

                for (i in 0 until itemsArr.length()) {
                    val obj = itemsArr.optJSONObject(i) ?: continue
                    val before = deduped.size
                    val isCarousel = obj.optJSONArray("carousel_media") != null
                    parseV1MediaObject(obj, cleanUser, "IG Post", deduped)
                    val added = deduped.size - before
                    if (added > 0) {
                        postsTabCount += added
                        if (isCarousel) carouselsExpanded++
                    }
                }

                val moreAvailable = feedJson.optBoolean("more_available", false)
                nextMaxId = feedJson.optString("next_max_id").takeIf { it.isNotBlank() }
                if (!moreAvailable || nextMaxId == null) break
                delay(350L)
            }

            // Step 3: Paginate Tab 2 — Dedicated Reels Tab (POST /api/v1/clips/user/)
            var clipsMaxId: String? = null
            for (page in 1..maxPagesPerTab) {
                coroutineContext.ensureActive()
                onStatus("Scanning @$cleanUser Reels tab (page $page)…")
                val formBody = buildString {
                    append("target_user_id=").append(URLEncoder.encode(userId, "UTF-8"))
                    append("&page_size=24&include_feed_video=true")
                    if (!clipsMaxId.isNullOrBlank()) {
                        append("&max_id=").append(URLEncoder.encode(clipsMaxId, "UTF-8"))
                    }
                }
                val clipsJson = runCatching {
                    val raw = httpPostForm(
                        url = "https://www.instagram.com/api/v1/clips/user/",
                        formBody = formBody,
                        cookieHeader = cookieHeader,
                        csrfToken = csrfToken
                    )
                    if (raw.trimStart().startsWith("{")) JSONObject(raw) else null
                }.getOrNull() ?: break

                val itemsArr = clipsJson.optJSONArray("items") ?: break
                if (itemsArr.length() == 0) break

                for (i in 0 until itemsArr.length()) {
                    val mediaObj = itemsArr.optJSONObject(i)?.optJSONObject("media") ?: continue
                    val before = deduped.size
                    parseV1MediaObject(mediaObj, cleanUser, "IG Reel", deduped)
                    val added = deduped.size - before
                    if (added > 0) {
                        reelsTabCount += added
                    }
                }

                val pagingInfo = clipsJson.optJSONObject("paging_info")
                val moreAvailable = pagingInfo?.optBoolean("more_available", false) == true
                clipsMaxId = pagingInfo?.optString("max_id")?.takeIf { it.isNotBlank() }
                if (!moreAvailable || clipsMaxId == null) break
                delay(350L)
            }
        }

        if (deduped.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException(
                    when {
                        isPrivate -> "@$cleanUser is a private account. Sign into an approved Instagram account in Cookie Manager first."
                        cookieHeader.isBlank() -> "Instagram blocked unauthenticated profile browsing for @$cleanUser. Tap Sign In → Instagram once to sync full profiles."
                        else -> "No downloadable posts, carousels, or reels found on @$cleanUser."
                    }
                )
            )
        }

        Result.success(
            InstagramProfileBundle(
                username = cleanUser,
                fullName = fullName,
                avatarUrl = avatarUrl,
                items = deduped.values.toList(),
                postsTabCount = postsTabCount,
                reelsTabCount = reelsTabCount,
                carouselsExpandedCount = carouselsExpanded
            )
        )
    }

    /**
     * Downloads a single extracted Instagram video or photo into a staging file.
     */
    suspend fun downloadMediaItem(
        item: InstagramMediaItem,
        stagingDir: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            stagingDir.mkdirs()
            val ext = if (item.isVideo) "mp4" else "jpg"
            val baseName = Formatters.sanitizeFileName(
                "${item.uploader}_${item.shortcode}_${item.slideIndex}",
                64
            )
            val outFile = File(stagingDir, "$baseName.$ext")
            val conn = (URL(item.mediaUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", IG_USER_AGENT)
                setRequestProperty("Referer", "https://www.instagram.com/")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("Media HTTP ${conn.responseCode}")
                }
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (!outFile.exists() || outFile.length() == 0L) {
                throw IllegalStateException("Downloaded Instagram media file was empty")
            }
            outFile
        }
    }

    private fun parseV1MediaObject(
        obj: JSONObject,
        fallbackUser: String,
        defaultSourceTag: String,
        out: MutableMap<String, InstagramMediaItem>
    ) {
        val code = obj.optString("code").ifBlank { obj.optString("pk") }.trim()
        if (code.isBlank()) return
        val uploader = obj.optJSONObject("user")?.optString("username")?.ifBlank { fallbackUser } ?: fallbackUser
        val caption = obj.optJSONObject("caption")?.optString("text")?.trim().orEmpty()
        val productType = obj.optString("product_type").lowercase(Locale.US)
        val mediaType = obj.optInt("media_type", 1) // 1=photo, 2=video, 8=carousel

        val carousel = obj.optJSONArray("carousel_media")
        if (carousel != null && carousel.length() > 0) {
            for (idx in 0 until carousel.length()) {
                val slide = carousel.optJSONObject(idx) ?: continue
                val key = "${code}_$idx"
                if (out.containsKey(key)) continue
                val slideIsVideo = slide.optInt("media_type", 1) == 2 || slide.optJSONArray("video_versions") != null
                val mediaUrl = if (slideIsVideo) {
                    pickBestVideoVersion(slide.optJSONArray("video_versions"))
                } else {
                    pickBestImageCandidate(slide.optJSONObject("image_versions2")?.optJSONArray("candidates"))
                }
                val thumbUrl = pickBestImageCandidate(slide.optJSONObject("image_versions2")?.optJSONArray("candidates"))
                if (!mediaUrl.isNullOrBlank()) {
                    out[key] = InstagramMediaItem(
                        canonicalKey = "ig:${uploader.lowercase(Locale.US)}:$key",
                        shortcode = code,
                        slideIndex = idx,
                        isVideo = slideIsVideo,
                        mediaUrl = mediaUrl,
                        thumbnailUrl = thumbUrl,
                        caption = caption.ifBlank { "@$uploader carousel #${idx + 1}" },
                        uploader = uploader,
                        sourceTag = "IG Carousel"
                    )
                }
            }
            return
        }

        val key = "${code}_0"
        if (out.containsKey(key)) return
        val isVideo = mediaType == 2 || obj.optJSONArray("video_versions") != null
        val mediaUrl = if (isVideo) {
            pickBestVideoVersion(obj.optJSONArray("video_versions"))
        } else {
            pickBestImageCandidate(obj.optJSONObject("image_versions2")?.optJSONArray("candidates"))
        }
        val thumbUrl = pickBestImageCandidate(obj.optJSONObject("image_versions2")?.optJSONArray("candidates"))
        if (!mediaUrl.isNullOrBlank()) {
            val tag = when {
                productType == "clips" || defaultSourceTag == "IG Reel" -> "IG Reel"
                isVideo -> "IG Reel"
                else -> "IG Post"
            }
            out[key] = InstagramMediaItem(
                canonicalKey = "ig:${uploader.lowercase(Locale.US)}:$key",
                shortcode = code,
                slideIndex = 0,
                isVideo = isVideo,
                mediaUrl = mediaUrl,
                thumbnailUrl = thumbUrl,
                caption = caption.ifBlank { "@$uploader $tag" },
                uploader = uploader,
                sourceTag = tag
            )
        }
    }

    private fun parseGraphQlMediaNode(
        node: JSONObject,
        fallbackUser: String,
        defaultSourceTag: String,
        out: MutableMap<String, InstagramMediaItem>
    ) {
        val code = node.optString("shortcode").ifBlank { node.optString("id") }.trim()
        if (code.isBlank()) return
        val uploader = node.optJSONObject("owner")?.optString("username")?.ifBlank { fallbackUser } ?: fallbackUser
        val caption = node.optJSONObject("edge_media_to_caption")
            ?.optJSONArray("edges")
            ?.optJSONObject(0)
            ?.optJSONObject("node")
            ?.optString("text")
            ?.trim()
            .orEmpty()

        val sidecarEdges = node.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (sidecarEdges != null && sidecarEdges.length() > 0) {
            for (idx in 0 until sidecarEdges.length()) {
                val child = sidecarEdges.optJSONObject(idx)?.optJSONObject("node") ?: continue
                val key = "${code}_$idx"
                if (out.containsKey(key)) continue
                val isVid = child.optBoolean("is_video", false)
                val mediaUrl = if (isVid) {
                    child.optString("video_url").ifBlank { child.optString("display_url") }
                } else {
                    child.optString("display_url")
                }
                val thumbUrl = child.optString("display_url").ifBlank { null }
                if (mediaUrl.isNotBlank()) {
                    out[key] = InstagramMediaItem(
                        canonicalKey = "ig:${uploader.lowercase(Locale.US)}:$key",
                        shortcode = code,
                        slideIndex = idx,
                        isVideo = isVid && child.optString("video_url").isNotBlank(),
                        mediaUrl = mediaUrl,
                        thumbnailUrl = thumbUrl,
                        caption = caption.ifBlank { "@$uploader carousel #${idx + 1}" },
                        uploader = uploader,
                        sourceTag = "IG Carousel"
                    )
                }
            }
            return
        }

        val key = "${code}_0"
        if (out.containsKey(key)) return
        val isVid = node.optBoolean("is_video", false)
        val videoUrl = node.optString("video_url")
        val displayUrl = node.optString("display_url")
        val mediaUrl = if (isVid && videoUrl.isNotBlank()) videoUrl else displayUrl
        if (mediaUrl.isNotBlank()) {
            val tag = if (isVid || node.optString("product_type") == "clips") "IG Reel" else defaultSourceTag
            out[key] = InstagramMediaItem(
                canonicalKey = "ig:${uploader.lowercase(Locale.US)}:$key",
                shortcode = code,
                slideIndex = 0,
                isVideo = isVid && videoUrl.isNotBlank(),
                mediaUrl = mediaUrl,
                thumbnailUrl = displayUrl.ifBlank { null },
                caption = caption.ifBlank { "@$uploader $tag" },
                uploader = uploader,
                sourceTag = tag
            )
        }
    }

    private fun parseEmbedHtml(
        html: String,
        shortcode: String,
        isReelUrl: Boolean,
        out: MutableMap<String, InstagramMediaItem>
    ) {
        // 1. Try embedded JSON payload inside window.__additionalDataLoaded or gql_data
        val jsonRegex = Regex("""\"gql_data\"\s*:\s*(\{.*?\})\s*,\s*\"has_""")
        val gqlMatch = jsonRegex.find(html)
        if (gqlMatch != null) {
            runCatching {
                val gqlRoot = JSONObject(gqlMatch.groupValues[1])
                val media = gqlRoot.optJSONObject("shortcode_media")
                if (media != null) {
                    parseGraphQlMediaNode(
                        node = media,
                        fallbackUser = "Instagram",
                        defaultSourceTag = if (isReelUrl) "IG Reel" else "IG Post",
                        out = out
                    )
                }
            }
        }
        if (out.isNotEmpty()) return

        // 2. Fallback: extract escaped video_url or display_url directly from embed script
        val videoMatch = Regex("""\"video_url\"\s*:\s*\"(https:[^"]+)\"""").find(html)
        val imgMatch = Regex("""\"display_url\"\s*:\s*\"(https:[^"]+)\"""").find(html)
        val videoUrl = videoMatch?.groupValues?.getOrNull(1)?.let(::unescapeJsonUrl)
        val imageUrl = imgMatch?.groupValues?.getOrNull(1)?.let(::unescapeJsonUrl)

        val chosen = videoUrl ?: imageUrl
        if (!chosen.isNullOrBlank()) {
            val isVid = !videoUrl.isNullOrBlank()
            out["${shortcode}_0"] = InstagramMediaItem(
                canonicalKey = "ig:instagram:${shortcode}_0",
                shortcode = shortcode,
                slideIndex = 0,
                isVideo = isVid,
                mediaUrl = chosen,
                thumbnailUrl = imageUrl,
                caption = "Instagram ${if (isVid) "Reel" else "Post"} ($shortcode)",
                uploader = "Instagram",
                sourceTag = if (isVid) "IG Reel" else "IG Post"
            )
        }
    }

    private fun parseOpenGraphFallback(
        html: String,
        shortcode: String,
        out: MutableMap<String, InstagramMediaItem>
    ) {
        val ogVideo = Regex("""<meta[^>]+property=["']og:video["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")
        val ogImage = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")
        val mediaUrl = ogVideo ?: ogImage ?: return
        val isVid = !ogVideo.isNullOrBlank()
        out["${shortcode}_0"] = InstagramMediaItem(
            canonicalKey = "ig:instagram:${shortcode}_0",
            shortcode = shortcode,
            slideIndex = 0,
            isVideo = isVid,
            mediaUrl = mediaUrl,
            thumbnailUrl = ogImage,
            caption = "Instagram ${if (isVid) "Reel" else "Post"} ($shortcode)",
            uploader = "Instagram",
            sourceTag = if (isVid) "IG Reel" else "IG Post"
        )
    }

    private fun pickBestVideoVersion(arr: JSONArray?): String? {
        if (arr == null || arr.length() == 0) return null
        var bestUrl: String? = null
        var bestScore = -1
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val url = item.optString("url").trim()
            if (url.isBlank()) continue
            val score = item.optInt("width", 0) * item.optInt("height", 0)
            if (score > bestScore || bestUrl == null) {
                bestScore = score
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun pickBestImageCandidate(arr: JSONArray?): String? {
        if (arr == null || arr.length() == 0) return null
        var bestUrl: String? = null
        var bestScore = -1
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val url = item.optString("url").trim()
            if (url.isBlank()) continue
            val score = item.optInt("width", 0) * item.optInt("height", 0)
            if (score > bestScore || bestUrl == null) {
                bestScore = score
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun resolveInstagramCookieHeader(): String {
        val pairs = linkedMapOf<String, String>()
        // 1. Read from private Netscape cookies.txt
        cookieStore.getActiveCookieFile()?.let { file ->
            runCatching {
                file.readLines().forEach { raw ->
                    val line = raw.trim().removePrefix("#HttpOnly_")
                    if (line.isBlank() || line.startsWith("#")) return@forEach
                    val parts = line.split('\t')
                    if (parts.size >= 7 && parts[0].contains("instagram.com", ignoreCase = true)) {
                        val name = parts[5].trim()
                        val value = parts[6].trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) {
                            pairs[name] = value
                        }
                    }
                }
            }
        }
        // 2. Supplement from in-app WebView CookieManager if present
        runCatching {
            val cmCookie = CookieManager.getInstance().getCookie("https://www.instagram.com").orEmpty()
            cmCookie.split(';').forEach { kv ->
                val idx = kv.indexOf('=')
                if (idx > 0) {
                    val name = kv.substring(0, idx).trim()
                    val value = kv.substring(idx + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty() && !pairs.containsKey(name)) {
                        pairs[name] = value
                    }
                }
            }
        }
        return pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun extractCookieValue(cookieHeader: String, name: String): String {
        if (cookieHeader.isBlank()) return ""
        return cookieHeader.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')
            ?.trim()
            .orEmpty()
    }

    private fun extractShortcodeFromUrl(url: String): String? {
        return Regex("""instagram\.com/(?:[^/]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
            .find(url)?.groupValues?.getOrNull(1)
    }

    private fun unescapeJsonUrl(raw: String): String {
        return raw
            .replace("\\u0026", "&")
            .replace("\\/", "/")
            .replace("&amp;", "&")
    }

    private fun httpGet(url: String, cookieHeader: String, csrfToken: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", IG_USER_AGENT)
            setRequestProperty("X-IG-App-ID", IG_WEB_APP_ID)
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Referer", "https://www.instagram.com/")
            if (cookieHeader.isNotBlank()) {
                setRequestProperty("Cookie", cookieHeader)
            }
            if (csrfToken.isNotBlank()) {
                setRequestProperty("X-CSRFToken", csrfToken)
            }
        }
        return try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            text
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPostForm(
        url: String,
        formBody: String,
        cookieHeader: String,
        csrfToken: String
    ): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", IG_USER_AGENT)
            setRequestProperty("X-IG-App-ID", IG_WEB_APP_ID)
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Referer", "https://www.instagram.com/")
            if (cookieHeader.isNotBlank()) {
                setRequestProperty("Cookie", cookieHeader)
            }
            if (csrfToken.isNotBlank()) {
                setRequestProperty("X-CSRFToken", csrfToken)
            }
        }
        return try {
            conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            text
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TAG = "InstagramEngine"
        private const val IG_WEB_APP_ID = "936619743392459"
        private const val IG_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
