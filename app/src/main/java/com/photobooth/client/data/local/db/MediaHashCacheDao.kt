package com.photobooth.client.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MediaHashCacheDao {

    @Query("SELECT * FROM media_hash_cache")
    suspend fun getAll(): List<MediaHashCacheEntity>

    @Query(
        """
        SELECT sha256 FROM media_hash_cache
        WHERE mediaStoreId = :mediaStoreId
          AND dateModified = :dateModified
          AND sizeBytes = :sizeBytes
        LIMIT 1
        """
    )
    suspend fun getHash(
        mediaStoreId: Long,
        dateModified: Long,
        sizeBytes: Long
    ): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: MediaHashCacheEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<MediaHashCacheEntity>)

    @Query("DELETE FROM media_hash_cache WHERE mediaStoreId = :mediaStoreId AND (dateModified != :dateModified OR sizeBytes != :sizeBytes)")
    suspend fun pruneStaleForMediaStoreId(
        mediaStoreId: Long,
        dateModified: Long,
        sizeBytes: Long
    )

    @Query("DELETE FROM media_hash_cache")
    suspend fun clearAll()
}
