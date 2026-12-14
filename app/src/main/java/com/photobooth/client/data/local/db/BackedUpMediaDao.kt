package com.photobooth.client.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BackedUpMediaDao {

    @Query("SELECT * FROM backed_up_media")
    suspend fun getAll(): List<BackedUpMediaEntity>

    @Query("SELECT * FROM backed_up_media")
    fun observeAll(): Flow<List<BackedUpMediaEntity>>

    @Query("SELECT * FROM backed_up_media WHERE mediaStoreId = :mediaStoreId LIMIT 1")
    suspend fun getByMediaStoreId(mediaStoreId: Long): BackedUpMediaEntity?

    @Query(
        """
        SELECT * FROM backed_up_media
        WHERE status IN ('UPLOADED', 'DEDUPLICATED')
          AND remotePhotoId IS NOT NULL
          AND remotePhotoId != ''
          AND metadataSynced = 0
        """
    )
    suspend fun getPendingMetadataSync(): List<BackedUpMediaEntity>

    @Query(
        """
        SELECT * FROM backed_up_media
        WHERE status IN ('UPLOADED', 'DEDUPLICATED')
          AND remotePhotoId IS NOT NULL
          AND remotePhotoId != ''
        """
    )
    suspend fun getUploadedForCleanup(): List<BackedUpMediaEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BackedUpMediaEntity)

    @Query(
        """
        UPDATE backed_up_media
        SET metadataSynced = 1, updatedAtEpochMs = :syncedAtMs
        WHERE mediaStoreId = :mediaStoreId
        """
    )
    suspend fun markMetadataSynced(
        mediaStoreId: Long,
        syncedAtMs: Long = System.currentTimeMillis()
    )

    @Query("UPDATE backed_up_media SET metadataSynced = 0")
    suspend fun resetMetadataSyncFlags()

    @Query("UPDATE backed_up_media SET activeUploadId = :uploadId, updatedAtEpochMs = :updatedAtMs WHERE mediaStoreId = :mediaStoreId")
    suspend fun updateActiveUploadId(
        mediaStoreId: Long,
        uploadId: String?,
        updatedAtMs: Long = System.currentTimeMillis()
    )

    @Query("SELECT activeUploadId FROM backed_up_media WHERE activeUploadId IS NOT NULL AND activeUploadId != ''")
    suspend fun getActiveUploadIds(): List<String>

    @Query("UPDATE backed_up_media SET activeUploadId = NULL WHERE activeUploadId IS NOT NULL")
    suspend fun clearAllActiveUploadIds()

    @Query("DELETE FROM backed_up_media WHERE mediaStoreId IN (:ids)")
    suspend fun deleteByMediaStoreIds(ids: List<Long>)

    @Query(
        """
        SELECT
            COALESCE(SUM(CASE WHEN status = 'UPLOADED' THEN 1 ELSE 0 END), 0) AS uploadedCount,
            COALESCE(SUM(CASE WHEN status = 'DEDUPLICATED' THEN 1 ELSE 0 END), 0) AS deduplicatedCount,
            COALESCE(SUM(CASE WHEN status = 'FAILED' THEN 1 ELSE 0 END), 0) AS failedCount,
            COALESCE(SUM(CASE WHEN status = 'SKIPPED_TOO_LARGE' THEN 1 ELSE 0 END), 0) AS skippedCount,
            COALESCE(
                SUM(
                    CASE
                        WHEN status IN ('UPLOADED', 'DEDUPLICATED')
                         AND remotePhotoId IS NOT NULL
                         AND remotePhotoId != ''
                         AND metadataSynced = 0
                        THEN 1 ELSE 0
                    END
                ),
                0
            ) AS metadataPendingCount,
            COALESCE(
                SUM(
                    CASE
                        WHEN status IN ('UPLOADED', 'DEDUPLICATED')
                         AND remotePhotoId IS NOT NULL
                         AND remotePhotoId != ''
                        THEN sizeBytes ELSE 0
                    END
                ),
                0
            ) AS uploadedSizeBytes
        FROM backed_up_media
        """
    )
    fun observeStats(): Flow<BackupStats>

    @Query("SELECT * FROM backed_up_media ORDER BY updatedAtEpochMs DESC LIMIT 20")
    fun observeRecent(): Flow<List<BackedUpMediaEntity>>

    @Query("DELETE FROM backed_up_media WHERE status = 'FAILED'")
    suspend fun clearFailed()

    @Query("DELETE FROM backed_up_media")
    suspend fun clearAll()
}
