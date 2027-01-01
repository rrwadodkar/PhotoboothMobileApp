package com.photobooth.client.data.local.db

import androidx.room.Entity

/**
 * Caches each local MediaStore item's SHA-256 hex digest keyed by
 * (mediaStoreId, dateModified, sizeBytes) so unchanged files are never re-hashed across sync runs.
 */
@Entity(
    tableName = "media_hash_cache",
    primaryKeys = ["mediaStoreId", "dateModified", "sizeBytes"]
)
data class MediaHashCacheEntity(
    val mediaStoreId: Long,
    val dateModified: Long,
    val sizeBytes: Long,
    val sha256: String,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)
