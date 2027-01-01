package com.photobooth.client.worker

import android.content.ContentResolver
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.SyncCheckRequest
import com.photobooth.client.data.api.dto.SyncPhotoMatchDto
import com.photobooth.client.data.local.db.BackedUpMediaEntity
import com.photobooth.client.data.local.db.MediaHashCacheDao
import com.photobooth.client.data.local.db.MediaHashCacheEntity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import javax.inject.Inject
import javax.inject.Singleton

data class HashCacheKey(
    val mediaStoreId: Long,
    val dateModified: Long,
    val sizeBytes: Long
)

data class HashedSyncItem<T>(
    val item: T,
    val sha256: String
)

data class SyncedMatch<T>(
    val item: T,
    val sha256: String,
    val match: SyncPhotoMatchDto?
)

data class GenericSyncPlan<T>(
    val alreadySynced: List<SyncedMatch<T>>,
    val missingToUpload: List<HashedSyncItem<T>>,
    val unreadableItems: List<T>
)

typealias HashedLocalMediaItem = HashedSyncItem<LocalMediaItem>
typealias SyncedLibraryMatch = SyncedMatch<LocalMediaItem>
typealias LibrarySyncPlan = GenericSyncPlan<LocalMediaItem>

@Singleton
class LibrarySyncChecker @Inject constructor(
    private val apiService: ApiService,
    private val mediaHashCacheDao: MediaHashCacheDao
) {
    suspend fun buildSyncPlan(
        contentResolver: ContentResolver,
        candidates: List<LocalMediaItem>,
        existingRecordsById: Map<Long, BackedUpMediaEntity>,
        onHashProgress: suspend (checked: Int, total: Int, item: LocalMediaItem) -> Unit = { _, _, _ -> }
    ): LibrarySyncPlan = checkAndPlan(
        candidates = candidates,
        keyOf = { HashCacheKey(it.mediaStoreId, it.dateModified, it.sizeBytes) },
        existingRecordsById = existingRecordsById,
        hashProvider = { item -> ContentUriRequestBody.computeSha256Hex(contentResolver, item.contentUri) },
        onHashProgress = onHashProgress
    )

    /**
     * Resolves cached SHA-256 digests keyed by (mediaStoreId, dateModified, sizeBytes),
     * hashes only uncached/changed files, and checks library-wide presence across ALL
     * server albums via `POST /api/v1/photos/sync/check` in batches of up to 1000.
     */
    suspend fun <T> checkAndPlan(
        candidates: List<T>,
        keyOf: (T) -> HashCacheKey,
        existingRecordsById: Map<Long, BackedUpMediaEntity>,
        hashProvider: suspend (T) -> String?,
        onHashProgress: suspend (checked: Int, total: Int, item: T) -> Unit = { _, _, _ -> }
    ): GenericSyncPlan<T> {
        if (candidates.isEmpty()) {
            return GenericSyncPlan(emptyList(), emptyList(), emptyList())
        }

        val cachedByKey = HashMap<HashCacheKey, String>()
        mediaHashCacheDao.getAll().forEach { entry ->
            val clean = entry.sha256.trim().lowercase()
            if (clean.isNotEmpty()) {
                cachedByKey[HashCacheKey(entry.mediaStoreId, entry.dateModified, entry.sizeBytes)] = clean
            }
        }
        existingRecordsById.values.forEach { record ->
            val clean = record.sha256?.trim()?.lowercase().orEmpty()
            if (clean.isNotEmpty()) {
                cachedByKey.putIfAbsent(
                    HashCacheKey(record.mediaStoreId, record.dateModified, record.sizeBytes),
                    clean
                )
            }
        }

        val hashedItems = ArrayList<HashedSyncItem<T>>(candidates.size)
        val unreadableItems = mutableListOf<T>()

        candidates.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            val key = keyOf(item)
            var sha256 = cachedByKey[key]
            if (sha256.isNullOrBlank()) {
                onHashProgress(index, candidates.size, item)
                sha256 = hashProvider(item)?.trim()?.lowercase()
                if (!sha256.isNullOrBlank()) {
                    cachedByKey[key] = sha256
                    mediaHashCacheDao.pruneStaleForMediaStoreId(
                        mediaStoreId = key.mediaStoreId,
                        dateModified = key.dateModified,
                        sizeBytes = key.sizeBytes
                    )
                    mediaHashCacheDao.upsert(
                        MediaHashCacheEntity(
                            mediaStoreId = key.mediaStoreId,
                            dateModified = key.dateModified,
                            sizeBytes = key.sizeBytes,
                            sha256 = sha256
                        )
                    )
                }
            }
            if (sha256.isNullOrBlank()) {
                unreadableItems += item
            } else {
                hashedItems += HashedSyncItem(item = item, sha256 = sha256)
            }
        }

        if (hashedItems.isEmpty()) {
            return GenericSyncPlan(emptyList(), emptyList(), unreadableItems)
        }

        val existingHashes = HashSet<String>()
        val missingHashes = HashSet<String>()
        val matchesByHash = HashMap<String, SyncPhotoMatchDto>()

        val distinctHashes = hashedItems.map { it.sha256 }.distinct()
        distinctHashes.chunked(SYNC_CHECK_BATCH_SIZE).forEach { batch ->
            currentCoroutineContext().ensureActive()
            val response = apiService.checkSyncStatus(SyncCheckRequest(hashes = batch))
            when {
                response.isSuccessful -> {
                    val body = response.body()
                        ?: throw RetryableUploadException("Empty sync check response")
                    body.existingHashes.forEach { h ->
                        val norm = h.trim().lowercase()
                        if (norm.isNotEmpty()) existingHashes += norm
                    }
                    body.matches.forEach { (rawHash, match) ->
                        val norm = rawHash.trim().lowercase()
                        if (norm.isNotEmpty()) {
                            matchesByHash[norm] = match
                            if (match.alreadyInAlbum) {
                                existingHashes += norm
                            }
                        }
                    }
                    body.missingHashes.forEach { h ->
                        val norm = h.trim().lowercase()
                        if (norm.isNotEmpty() && norm !in existingHashes) {
                            missingHashes += norm
                        }
                    }
                }
                response.code() == 401 -> throw UploadAuthExpiredException()
                response.code() == 404 -> {
                    // Older server without /photos/sync/check: fall back to upload with X-File-SHA256
                    missingHashes.addAll(batch)
                }
                else -> throw RetryableUploadException("Sync check failed (HTTP ${response.code()})")
            }
        }

        val alreadySynced = mutableListOf<SyncedMatch<T>>()
        val missingToUpload = mutableListOf<HashedSyncItem<T>>()

        for (hashed in hashedItems) {
            val match = matchesByHash[hashed.sha256]
            val isExisting = hashed.sha256 in existingHashes || match?.alreadyInAlbum == true
            if (isExisting) {
                alreadySynced += SyncedMatch(
                    item = hashed.item,
                    sha256 = hashed.sha256,
                    match = match
                )
            } else if (hashed.sha256 in missingHashes) {
                missingToUpload += hashed
            }
        }

        return GenericSyncPlan(
            alreadySynced = alreadySynced,
            missingToUpload = missingToUpload,
            unreadableItems = unreadableItems
        )
    }

    companion object {
        const val SYNC_CHECK_BATCH_SIZE = 1000
    }
}
