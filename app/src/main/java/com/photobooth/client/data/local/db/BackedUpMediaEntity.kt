package com.photobooth.client.data.local.db

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class BackupStatus {
    UPLOADED,
    DEDUPLICATED,
    SKIPPED_TOO_LARGE,
    FAILED
}

@Entity(tableName = "backed_up_media")
data class BackedUpMediaEntity(
    @PrimaryKey
    val mediaStoreId: Long,
    val contentUri: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateModified: Long,
    val albumId: String,
    val remotePhotoId: String?,
    val status: BackupStatus,
    val metadataSynced: Boolean = false,
    val activeUploadId: String? = null,
    val sha256: String? = null,
    val errorMessage: String? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

data class BackupStats(
    val uploadedCount: Int = 0,
    val deduplicatedCount: Int = 0,
    val failedCount: Int = 0,
    val skippedCount: Int = 0,
    val metadataPendingCount: Int = 0,
    val uploadedSizeBytes: Long = 0L
) {
    val totalSyncedCount: Int get() = uploadedCount + deduplicatedCount
}
