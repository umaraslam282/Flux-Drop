package com.example.data.preferences

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.example.data.model.CookieStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class CookieSiteShortcut(
    val name: String,
    val loginUrl: String,
    val cookieDomains: List<String>,
    val authCookieNames: Set<String>,
    val primaryAuthDomains: List<String> = cookieDomains,
    val preferDesktopMode: Boolean = false
)

object CookieSiteShortcuts {
    val all = listOf(
        CookieSiteShortcut(
            name = "YouTube",
            loginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&continue=https%3A%2F%2Fm.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3Dhttps%253A%252F%252Fm.youtube.com%252F",
            cookieDomains = listOf(
                "https://www.youtube.com",
                "https://m.youtube.com",
                "https://youtube.com",
                "https://accounts.google.com",
                "https://google.com"
            ),
            authCookieNames = setOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID", "LOGIN_INFO"),
            primaryAuthDomains = listOf(
                "https://www.youtube.com",
                "https://m.youtube.com",
                "https://youtube.com"
            )
        ),
        CookieSiteShortcut(
            name = "Instagram",
            loginUrl = "https://www.instagram.com/accounts/login/?hl=en",
            cookieDomains = listOf(
                "https://www.instagram.com",
                "https://instagram.com",
                "https://i.instagram.com",
                "https://m.instagram.com"
            ),
            authCookieNames = setOf("sessionid", "ds_user_id"),
            preferDesktopMode = true
        ),
        CookieSiteShortcut(
            name = "TikTok",
            loginUrl = "https://www.tiktok.com/login",
            cookieDomains = listOf("https://www.tiktok.com", "https://tiktok.com"),
            authCookieNames = setOf("sessionid", "sessionid_ss", "sid_tt")
        ),
        CookieSiteShortcut(
            name = "X / Twitter",
            loginUrl = "https://x.com/i/flow/login",
            cookieDomains = listOf("https://x.com", "https://twitter.com"),
            authCookieNames = setOf("auth_token", "ct0")
        ),
        CookieSiteShortcut(
            name = "Reddit",
            loginUrl = "https://www.reddit.com/login/",
            cookieDomains = listOf("https://www.reddit.com", "https://reddit.com"),
            authCookieNames = setOf("reddit_session", "token_v2")
        ),
        CookieSiteShortcut(
            name = "Facebook",
            loginUrl = "https://m.facebook.com/login/",
            cookieDomains = listOf("https://m.facebook.com", "https://www.facebook.com", "https://facebook.com"),
            authCookieNames = setOf("c_user", "xs")
        )
    )

    fun hasActiveWebViewAuth(site: CookieSiteShortcut): Boolean {
        return hasAuthOnDomains(site.primaryAuthDomains, site.authCookieNames)
    }

    fun hasGoogleAccountAuth(): Boolean {
        return hasAuthOnDomains(
            listOf("https://accounts.google.com", "https://google.com"),
            setOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID", "SID")
        )
    }

    private fun hasAuthOnDomains(domains: List<String>, cookieNames: Set<String>): Boolean {
        return runCatching {
            val cm = CookieManager.getInstance()
            domains.any { domainUrl ->
                val header = cm.getCookie(domainUrl).orEmpty()
                if (header.isBlank()) return@any false
                header.split(';').any { pair ->
                    val name = pair.substringBefore('=').trim()
                    val value = pair.substringAfter('=', "").trim()
                    name in cookieNames && value.isNotEmpty()
                }
            }
        }.getOrDefault(false)
    }
}

/**
 * Stores user-provided or in-app WebView-synced Netscape cookies.txt privately
 * inside app internal storage so yt-dlp can authenticate on platforms that require cookies.
 */
class CookieStore(private val context: Context) {

    private val cookieFile: File
        get() = File(File(context.filesDir, "cookies").apply { mkdirs() }, "cookies.txt")

    private val _status = MutableStateFlow(readStatusSync())
    val status: StateFlow<CookieStatus> = _status.asStateFlow()

    fun getActiveCookieFile(): File? {
        val file = cookieFile
        return if (file.exists() && file.length() > 0L) file else null
    }

    /**
     * Creates an isolated writable temporary copy of cookies.txt for a single yt-dlp process.
     * yt-dlp rewrites the cookie jar on exit; isolating per request prevents file-lock and
     * "I/O operation on closed file" collisions across concurrent or retried calls.
     */
    fun createTempCookieCopy(tag: String): File? {
        val source = getActiveCookieFile() ?: return null
        return runCatching {
            val tmpDir = File(context.cacheDir, "ytdlp_cookies").apply { mkdirs() }
            val copy = File(tmpDir, "cookies_${tag}_${System.currentTimeMillis()}.txt")
            source.copyTo(copy, overwrite = true)
            copy
        }.getOrNull()
    }

    suspend fun importFromUri(uri: Uri): Result<CookieStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                it.readText()
            } ?: throw IllegalArgumentException("Could not read selected file")
            saveRawNetscapeCookies(raw).getOrThrow()
        }
    }

    suspend fun saveRawNetscapeCookies(rawText: String): Result<CookieStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeToNetscapeFormat(rawText)
            val entries = parseNetscapeEntries(normalized)
            if (entries.isEmpty()) {
                throw IllegalArgumentException(
                    "No valid cookie entries found. Paste a Netscape cookies.txt file or use Sign In."
                )
            }
            cookieFile.writeText(normalized)
            val newStatus = readStatusSync()
            _status.value = newStatus
            newStatus
        }
    }

    /**
     * Reads cookies from Android's WebView CookieManager for the visited site and merges
     * them into the app-private Netscape cookies.txt file.
     */
    suspend fun syncFromWebView(urls: List<String>): Result<CookieStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.flush()

            val existingMap = linkedMapOf<String, NetscapeCookieEntry>()
            if (cookieFile.exists()) {
                parseNetscapeEntries(cookieFile.readText()).forEach { entry ->
                    existingMap["${entry.domain}|${entry.name}"] = entry
                }
            }

            val expiry = (System.currentTimeMillis() / 1000L) + (180L * 24L * 3600L)
            var addedCount = 0

            urls.distinct().forEach { url ->
                val cookieHeader = cm.getCookie(url).orEmpty()
                if (cookieHeader.isNotBlank()) {
                    val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
                    val rootDomain = extractRootDomain(host)
                    if (rootDomain.isNotBlank()) {
                        cookieHeader.split(';').forEach { pair ->
                            val idx = pair.indexOf('=')
                            if (idx > 0) {
                                val name = pair.substring(0, idx)
                                    .replace("\t", "")
                                    .replace("\r", "")
                                    .replace("\n", "")
                                    .trim()
                                val value = pair.substring(idx + 1)
                                    .replace("\t", "")
                                    .replace("\r", "")
                                    .replace("\n", "")
                                    .trim()
                                if (name.isNotEmpty() && value.isNotEmpty()) {
                                    val isHostOnly = name.startsWith("__Host-")
                                    val domain = if (isHostOnly) host else ".$rootDomain"
                                    val includeSubdomains = if (isHostOnly) "FALSE" else "TRUE"
                                    val entry = NetscapeCookieEntry(
                                        domain = domain,
                                        includeSubdomains = includeSubdomains,
                                        path = "/",
                                        secure = "TRUE",
                                        expiry = expiry.toString(),
                                        name = name,
                                        value = value
                                    )
                                    existingMap["${entry.domain}|${entry.name}"] = entry
                                    addedCount++
                                }
                            }
                        }
                    }
                }
            }

            if (addedCount == 0 && existingMap.isEmpty()) {
                throw IllegalStateException("No session cookies found yet. Please sign in first, then tap Sync Cookies.")
            }

            val output = buildString {
                appendLine("# Netscape HTTP Cookie File")
                appendLine("# Generated locally by Horizon Download Manager for yt-dlp")
                existingMap.values.forEach { e ->
                    appendLine(
                        "${e.domain}\t${e.includeSubdomains}\t${e.path}\t${e.secure}\t${e.expiry}\t${e.name}\t${e.value}"
                    )
                }
            }
            cookieFile.writeText(output)
            val newStatus = readStatusSync()
            _status.value = newStatus
            newStatus
        }
    }

    suspend fun clearAllCookies() = withContext(Dispatchers.IO) {
        runCatching {
            if (cookieFile.exists()) {
                cookieFile.delete()
            }
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
        _status.value = CookieStatus()
    }

    private fun readStatusSync(): CookieStatus {
        val file = cookieFile
        if (!file.exists() || file.length() == 0L) return CookieStatus()
        val text = runCatching { file.readText() }.getOrDefault("")
        val entries = parseNetscapeEntries(text)
        if (entries.isEmpty()) return CookieStatus()
        val domains = entries
            .map { it.domain.trimStart('.').lowercase(Locale.US) }
            .distinct()
            .sorted()
        return CookieStatus(
            hasCookies = true,
            entryCount = entries.size,
            domains = domains,
            updatedAt = file.lastModified()
        )
    }

    private fun normalizeToNetscapeFormat(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val lines = trimmed.lineSequence().map { it.trimEnd('\r') }.toList()
        val hasHeader = lines.firstOrNull()?.startsWith("# Netscape HTTP Cookie File", ignoreCase = true) == true ||
            lines.firstOrNull()?.startsWith("# HTTP Cookie File", ignoreCase = true) == true
        return buildString {
            if (!hasHeader) {
                appendLine("# Netscape HTTP Cookie File")
            }
            lines.forEach { appendLine(it) }
        }
    }

    private fun parseNetscapeEntries(text: String): List<NetscapeCookieEntry> {
        return text.lineSequence().mapNotNull { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@mapNotNull null
            val effectiveLine = when {
                line.startsWith("#HttpOnly_", ignoreCase = true) -> line.removePrefix("#HttpOnly_")
                line.startsWith("#") -> return@mapNotNull null
                else -> line
            }
            val parts = effectiveLine.split('\t')
            if (parts.size < 7) return@mapNotNull null
            val domain = parts[0].trim()
            val name = parts[5].trim()
            if (domain.isEmpty() || name.isEmpty()) return@mapNotNull null
            NetscapeCookieEntry(
                domain = domain,
                includeSubdomains = parts[1].trim().ifEmpty { "TRUE" },
                path = parts[2].trim().ifEmpty { "/" },
                secure = parts[3].trim().ifEmpty { "TRUE" },
                expiry = parts[4].trim().ifEmpty { "0" },
                name = name,
                value = parts[6].trim()
            )
        }.toList()
    }

    private fun extractRootDomain(host: String): String {
        val clean = host.lowercase(Locale.US).trim().removePrefix("www.").removePrefix("m.")
        val segments = clean.split('.').filter { it.isNotBlank() }
        return if (segments.size >= 2) {
            "${segments[segments.size - 2]}.${segments.last()}"
        } else {
            clean
        }
    }

    private data class NetscapeCookieEntry(
        val domain: String,
        val includeSubdomains: String,
        val path: String,
        val secure: String,
        val expiry: String,
        val name: String,
        val value: String
    )
}
