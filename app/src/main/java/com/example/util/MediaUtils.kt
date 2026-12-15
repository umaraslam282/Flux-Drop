package com.example.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

sealed interface InstagramTarget {
    data class SingleMedia(val url: String, val shortcode: String?) : InstagramTarget
    data class Profile(val username: String, val normalizedUrl: String) : InstagramTarget
}

object UrlExtractor {
    private val urlRegex = Regex(
        """https?://[^\s<>"'\)\]]+""",
        RegexOption.IGNORE_CASE
    )

    fun extractFirstUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val trimmed = rawText.trim()
        // Allow typing "@username" directly for Instagram profile sync
        val handleMatch = Regex("""^@([A-Za-z0-9._]{1,30})$""").matchEntire(trimmed)
        if (handleMatch != null) {
            return "https://www.instagram.com/${handleMatch.groupValues[1]}/"
        }
        val match = urlRegex.find(trimmed) ?: return null
        return match.value.trimEnd('.', ',', ';', '!', '?')
    }

    fun isValidMediaUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (Regex("""^@[A-Za-z0-9._]{1,30}$""").matches(trimmed)) return true
        return (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)) &&
            trimmed.length > 10 &&
            trimmed.contains('.')
    }

    fun isYouTubePlaylistUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        if (!lower.contains("youtube.com") && !lower.contains("youtu.be")) return false
        return extractPlaylistId(url) != null
    }

    fun extractPlaylistId(url: String): String? {
        return runCatching {
            val uri = Uri.parse(url)
            val list = uri.getQueryParameter("list")?.trim()
            if (!list.isNullOrBlank() && list.length >= 8 && !list.startsWith("RD")) {
                list
            } else {
                null
            }
        }.getOrNull()
    }

    fun detectInstagramTarget(rawUrl: String): InstagramTarget? {
        val clean = extractFirstUrl(rawUrl) ?: rawUrl.trim()
        val uri = runCatching { Uri.parse(clean) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        if (!host.contains("instagram.com") && !host.contains("instagr.am")) return null

        val segments = uri.pathSegments.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null

        val first = segments[0].lowercase(Locale.US)
        // Single post / reel / tv
        if (first in setOf("p", "reel", "reels", "tv") && segments.size >= 2) {
            return InstagramTarget.SingleMedia(clean, segments[1])
        }
        // Format: instagram.com/<username>/reel/<shortcode> or /p/<shortcode>
        if (segments.size >= 3 && segments[1].lowercase(Locale.US) in setOf("p", "reel", "reels", "tv")) {
            return InstagramTarget.SingleMedia(clean, segments[2])
        }
        // Reserved non-profile paths
        val reserved = setOf(
            "explore", "stories", "direct", "accounts", "about", "legal",
            "developer", "api", "graphql", "share", "s", "audio", "tags"
        )
        if (first in reserved) {
            return InstagramTarget.SingleMedia(clean, null)
        }
        // Profile URL: instagram.com/<username>/ or instagram.com/<username>/reels/
        val username = segments[0].removePrefix("@")
        if (Regex("""^[A-Za-z0-9._]{1,30}$""").matches(username)) {
            return InstagramTarget.Profile(
                username = username,
                normalizedUrl = "https://www.instagram.com/$username/"
            )
        }
        return InstagramTarget.SingleMedia(clean, null)
    }

    fun detectPlatform(url: String, extractorHint: String? = null): String {
        val hint = extractorHint?.lowercase(Locale.US).orEmpty()
        val lower = url.lowercase(Locale.US)
        return when {
            lower.contains("youtube.com") || lower.contains("youtu.be") || hint.contains("youtube") -> "YouTube"
            lower.contains("instagram.com") || lower.contains("instagr.am") || lower.startsWith("@") || hint.contains("instagram") -> "Instagram"
            lower.contains("tiktok.com") || lower.contains("vm.tiktok") || hint.contains("tiktok") -> "TikTok"
            lower.contains("x.com") || lower.contains("twitter.com") || lower.contains("t.co") || hint.contains("twitter") -> "X / Twitter"
            lower.contains("reddit.com") || lower.contains("redd.it") || hint.contains("reddit") -> "Reddit"
            lower.contains("vimeo.com") || hint.contains("vimeo") -> "Vimeo"
            lower.contains("facebook.com") || lower.contains("fb.watch") || hint.contains("facebook") -> "Facebook"
            lower.contains("twitch.tv") || hint.contains("twitch") -> "Twitch"
            lower.contains("soundcloud.com") || hint.contains("soundcloud") -> "SoundCloud"
            lower.contains("bilibili.com") || lower.contains("b23.tv") || hint.contains("bilibili") -> "Bilibili"
            lower.contains("pinterest.") || lower.contains("pin.it") || hint.contains("pinterest") -> "Pinterest"
            lower.contains("dailymotion.com") || hint.contains("dailymotion") -> "Dailymotion"
            lower.contains("threads.net") || hint.contains("threads") -> "Threads"
            extractorHint != null && extractorHint.isNotBlank() && !extractorHint.equals("generic", true) ->
                extractorHint.replaceFirstChar { it.uppercase() }
            else -> "Web Media"
        }
    }
}

object Formatters {
    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return "0:00"
        val hrs = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hrs > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(Locale.US, "%d:%02d", mins, secs)
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val units = arrayOf("B", "KB", "MB", "GB")
        val digitGroups = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceIn(0, units.lastIndex)
        val value = bytes / 1024.0.pow(digitGroups.toDouble())
        return if (digitGroups >= 2) {
            String.format(Locale.US, "%.1f %s", value, units[digitGroups])
        } else {
            String.format(Locale.US, "%.0f %s", value, units[digitGroups])
        }
    }

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L) return ""
        return when {
            seconds < 60 -> "${seconds}s left"
            seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s left"
            else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m left"
        }
    }

    fun formatCount(count: Long?): String? {
        if (count == null || count <= 0L) return null
        return when {
            count >= 1_000_000_000 -> String.format(Locale.US, "%.1fB views", count / 1_000_000_000.0)
            count >= 1_000_000 -> String.format(Locale.US, "%.1fM views", count / 1_000_000.0)
            count >= 1_000 -> String.format(Locale.US, "%.1fK views", count / 1_000.0)
            else -> "$count views"
        }
    }

    fun sanitizeFileName(raw: String, maxLength: Int = 80): String {
        val cleaned = raw
            .replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { "FluxDrop_Media_${System.currentTimeMillis()}" }
        return if (cleaned.length > maxLength) cleaned.take(maxLength).trim() else cleaned
    }

    fun guessMimeType(ext: String, isAudioOnly: Boolean): String {
        val clean = ext.lowercase(Locale.US).removePrefix(".")
        val fromMap = MimeTypeMap.getSingleton().getMimeTypeFromExtension(clean)
        if (!fromMap.isNullOrBlank()) return fromMap
        return when (clean) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "webm" -> if (isAudioOnly) "audio/webm" else "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            else -> if (isAudioOnly) "audio/*" else "video/*"
        }
    }
}

data class SavedMediaLocation(
    val contentUri: String?,
    val localPath: String?
)

object MediaStorePublisher {

    /**
     * Publishes a completed media file into Android MediaStore without requiring
     * broad storage permissions on Android 10+ (API 29+), and falls back to
     * app-scoped external Downloads directory on API 24-28 (also zero permissions).
     */
    fun publishToDeviceLibrary(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        isAudioOnly: Boolean,
        isPhoto: Boolean = false
    ): SavedMediaLocation {
        val safeName = Formatters.sanitizeFileName(displayName)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val primaryDir = when {
                isPhoto -> "${Environment.DIRECTORY_PICTURES}/FluxDrop"
                isAudioOnly -> "${Environment.DIRECTORY_MUSIC}/FluxDrop"
                else -> "${Environment.DIRECTORY_MOVIES}/FluxDrop"
            }
            val primaryCollection = when {
                isPhoto -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                isAudioOnly -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }

            // Try primary Movies/Music/Pictures MediaStore first, then MediaStore.Downloads, then app-scoped storage
            insertIntoMediaStoreCollection(
                context = context,
                collection = primaryCollection,
                relativeDir = primaryDir,
                sourceFile = sourceFile,
                safeName = safeName,
                mimeType = mimeType
            ) ?: insertIntoMediaStoreCollection(
                context = context,
                collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                relativeDir = "${Environment.DIRECTORY_DOWNLOADS}/FluxDrop",
                sourceFile = sourceFile,
                safeName = safeName,
                mimeType = mimeType
            ) ?: saveToAppScopedStorage(context, sourceFile, safeName)
        } else {
            saveToAppScopedStorage(context, sourceFile, safeName)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun insertIntoMediaStoreCollection(
        context: Context,
        collection: Uri,
        relativeDir: String,
        sourceFile: File,
        safeName: String,
        mimeType: String
    ): SavedMediaLocation? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val itemUri = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return null
        return try {
            resolver.openOutputStream(itemUri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalStateException("Unable to open MediaStore output stream")
            val doneValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(itemUri, doneValues, null, null)
            SavedMediaLocation(
                contentUri = itemUri.toString(),
                localPath = "$relativeDir/$safeName"
            )
        } catch (_: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            null
        }
    }

    private fun saveToAppScopedStorage(
        context: Context,
        sourceFile: File,
        safeName: String
    ): SavedMediaLocation {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        val targetDir = File(baseDir, "FluxDrop").apply { mkdirs() }
        var targetFile = File(targetDir, safeName)
        if (targetFile.exists()) {
            val base = safeName.substringBeforeLast('.')
            val ext = safeName.substringAfterLast('.', "")
            targetFile = File(
                targetDir,
                if (ext.isNotEmpty()) "${base}_${System.currentTimeMillis()}.$ext"
                else "${base}_${System.currentTimeMillis()}"
            )
        }
        sourceFile.copyTo(targetFile, overwrite = true)
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            targetFile
        )
        return SavedMediaLocation(
            contentUri = uri.toString(),
            localPath = targetFile.absolutePath
        )
    }

    fun deletePublishedMedia(context: Context, contentUri: String?, localPath: String?) {
        if (!contentUri.isNullOrBlank()) {
            runCatching {
                val uri = Uri.parse(contentUri)
                if (uri.scheme == "content") {
                    context.contentResolver.delete(uri, null, null)
                }
            }
        }
        if (!localPath.isNullOrBlank()) {
            runCatching {
                val f = File(localPath)
                if (f.exists() && f.isFile) {
                    f.delete()
                }
            }
        }
    }

    fun openMedia(context: Context, contentUri: String?, localPath: String?, mimeType: String): Boolean {
        val uri = resolvePlayableUri(context, contentUri, localPath) ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Open media with").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    fun shareMedia(context: Context, contentUri: String?, localPath: String?, mimeType: String, title: String): Boolean {
        val uri = resolvePlayableUri(context, contentUri, localPath) ?: return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            clipData = android.content.ClipData.newRawUri(title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share media").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    private fun resolvePlayableUri(context: Context, contentUri: String?, localPath: String?): Uri? {
        if (!contentUri.isNullOrBlank()) {
            return Uri.parse(contentUri)
        }
        if (!localPath.isNullOrBlank()) {
            val file = File(localPath)
            if (file.exists()) {
                return runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull()
            }
        }
        return null
    }
}

object DeviceSafeguards {
    private const val MIN_FREE_BYTES = 150L * 1024L * 1024L // 150 MB safety cushion

    fun isOnUnmeteredWifi(context: Context): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(true)
    }

    fun hasSufficientStorage(context: Context, minRequiredBytes: Long = MIN_FREE_BYTES): Boolean {
        return runCatching {
            val stat = StatFs(context.cacheDir.absolutePath)
            stat.availableBytes >= minRequiredBytes
        }.getOrDefault(true)
    }

    fun availableStorageLabel(context: Context): String {
        return runCatching {
            val stat = StatFs(context.cacheDir.absolutePath)
            Formatters.formatFileSize(stat.availableBytes)
        }.getOrDefault("Unknown")
    }
}
