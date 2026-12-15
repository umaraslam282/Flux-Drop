package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM download_records ORDER BY createdAt DESC")
    fun observeAllRecords(): Flow<List<DownloadRecordEntity>>

    @Query("SELECT * FROM download_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: DownloadRecordEntity)

    @Query(
        """
        UPDATE download_records
        SET status = :status,
            statusDetail = :statusDetail,
            progress = :progress,
            etaSeconds = :etaSeconds,
            usedFfmpegMerge = CASE WHEN :usedFfmpegMerge = 1 THEN 1 ELSE usedFfmpegMerge END
        WHERE id = :id
        """
    )
    suspend fun updateProgress(
        id: String,
        status: String,
        statusDetail: String,
        progress: Float,
        etaSeconds: Long,
        usedFfmpegMerge: Boolean
    )

    @Query(
        """
        UPDATE download_records
        SET title = :title,
            uploader = :uploader,
            platform = :platform,
            thumbnailUrl = :thumbnailUrl,
            durationSeconds = :durationSeconds
        WHERE id = :id
        """
    )
    suspend fun updateMetadata(
        id: String,
        title: String,
        uploader: String,
        platform: String,
        thumbnailUrl: String?,
        durationSeconds: Long
    )

    @Query(
        """
        UPDATE download_records
        SET status = :status,
            statusDetail = :statusDetail,
            progress = 1.0,
            etaSeconds = 0,
            fileSizeBytes = :fileSizeBytes,
            mimeType = :mimeType,
            containerExt = :containerExt,
            usedFfmpegMerge = :usedFfmpegMerge,
            mediaStoreUri = :mediaStoreUri,
            localPath = :localPath,
            consoleLog = :consoleLog,
            completedAt = :completedAt,
            errorMessage = NULL
        WHERE id = :id
        """
    )
    suspend fun markCompleted(
        id: String,
        status: String,
        statusDetail: String,
        fileSizeBytes: Long,
        mimeType: String,
        containerExt: String,
        usedFfmpegMerge: Boolean,
        mediaStoreUri: String?,
        localPath: String?,
        consoleLog: String,
        completedAt: Long
    )

    @Query(
        """
        UPDATE download_records
        SET status = :status,
            statusDetail = :statusDetail,
            errorMessage = :errorMessage,
            consoleLog = :consoleLog,
            etaSeconds = 0
        WHERE id = :id
        """
    )
    suspend fun markFailedOrCancelled(
        id: String,
        status: String,
        statusDetail: String,
        errorMessage: String?,
        consoleLog: String
    )

    @Query("DELETE FROM download_records WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM download_records WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinishedHistory()

    @Query(
        """
        UPDATE download_records
        SET status = 'CANCELLED', statusDetail = 'Interrupted before completion', etaSeconds = 0
        WHERE status IN ('QUEUED', 'FETCHING_INFO', 'DOWNLOADING', 'MERGING_FFMPEG', 'SAVING')
        """
    )
    suspend fun resetStaleActiveJobs()
}

@Dao
interface SyncedMediaDao {
    @Query("SELECT * FROM synced_media_items ORDER BY downloadedAt DESC")
    fun observeAllSyncedItems(): Flow<List<SyncedMediaItemEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM synced_media_items WHERE mediaKey = :mediaKey)")
    suspend fun existsByKey(mediaKey: String): Boolean

    @Query("SELECT mediaKey FROM synced_media_items WHERE sourceGroup = :sourceGroup")
    suspend fun getKeysForSourceGroup(sourceGroup: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: SyncedMediaItemEntity)

    @Query("DELETE FROM synced_media_items WHERE mediaKey = :mediaKey")
    suspend fun deleteByKey(mediaKey: String)

    @Query("DELETE FROM synced_media_items")
    suspend fun clearAll()
}
