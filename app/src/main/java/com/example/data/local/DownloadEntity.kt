package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.DownloadStatus

@Entity(tableName = "download_records")
data class DownloadRecordEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val uploader: String,
    val platform: String,
    val thumbnailUrl: String?,
    val formatSummary: String,
    val containerExt: String,
    val mimeType: String,
    val isAudioOnly: Boolean,
    val usedFfmpegMerge: Boolean,
    val status: String,
    val statusDetail: String,
    val progress: Float,
    val etaSeconds: Long,
    val fileSizeBytes: Long,
    val durationSeconds: Long,
    val mediaStoreUri: String?,
    val localPath: String?,
    val errorMessage: String?,
    val consoleLog: String,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null
) {
    val downloadStatus: DownloadStatus
        get() = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.FAILED)
}

/**
 * Deduplicated history ledger for every individually saved media file
 * (single videos, audio tracks, Instagram profile posts/carousels/reels, and YouTube playlist items).
 * Prevents duplicate downloads across Instagram Posts/Reels tabs and repeat profile/playlist syncs.
 */
@Entity(tableName = "synced_media_items")
data class SyncedMediaItemEntity(
    @PrimaryKey val mediaKey: String,
    val sourceGroup: String,
    val sourceUrl: String,
    val sourceTitle: String,
    val itemTitle: String,
    val mediaType: String, // "VIDEO", "AUDIO", "PHOTO"
    val sourceTag: String, // "Single", "IG Reel", "IG Post", "IG Carousel", "YT Playlist"
    val platform: String,
    val thumbnailUrl: String?,
    val contentUri: String?,
    val localPath: String?,
    val mimeType: String,
    val fileSizeBytes: Long,
    val downloadedAt: Long = System.currentTimeMillis()
)
