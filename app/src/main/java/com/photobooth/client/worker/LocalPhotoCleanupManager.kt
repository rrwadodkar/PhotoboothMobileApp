package com.photobooth.client.worker

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.net.toUri
import com.photobooth.client.data.local.db.BackedUpMediaDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class CleanupCandidate(
    val mediaStoreId: Long,
    val contentUri: Uri,
    val displayName: String,
    val sizeBytes: Long
)

data class CleanupSummary(
    val candidates: List<CleanupCandidate>,
    val totalBytes: Long
)

sealed interface DeleteActionResult {
    data object NothingToDelete : DeleteActionResult
    data class NeedsConfirmation(
        val intentSender: IntentSender,
        val mediaStoreIds: List<Long>,
        val batchBytes: Long,
        val remainingCount: Int
    ) : DeleteActionResult

    data class Deleted(
        val deletedCount: Int,
        val freedBytes: Long
    ) : DeleteActionResult
}

@Singleton
class LocalPhotoCleanupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backedUpMediaDao: BackedUpMediaDao,
    private val mediaStoreScanner: MediaStoreScanner
) {
    /**
     * Finds local MediaStore files that are confirmed backed up on the server
     * (UPLOADED or DEDUPLICATED with a valid remotePhotoId) and still exist on the phone.
     */
    suspend fun findCleanupCandidates(filterIds: Set<Long>? = null): CleanupSummary =
        withContext(Dispatchers.IO) {
            val uploaded = backedUpMediaDao.getUploadedForCleanup()
            if (uploaded.isEmpty()) {
                return@withContext CleanupSummary(emptyList(), 0L)
            }
            val existingLocalIds = mediaStoreScanner.scanCameraRoll(context.contentResolver)
                .associateBy { it.mediaStoreId }

            // Prune stale Room rows if user already deleted those photos outside the app.
            val staleIds = uploaded
                .filter { it.mediaStoreId !in existingLocalIds }
                .map { it.mediaStoreId }
            if (staleIds.isNotEmpty()) {
                staleIds.chunked(SQLITE_MAX_ARGS).forEach { chunk ->
                    backedUpMediaDao.deleteByMediaStoreIds(chunk)
                }
            }

            val candidates = uploaded
                .asSequence()
                .filter { it.mediaStoreId in existingLocalIds }
                .filter { filterIds == null || it.mediaStoreId in filterIds }
                .map { entity ->
                    val localItem = existingLocalIds[entity.mediaStoreId]
                    CleanupCandidate(
                        mediaStoreId = entity.mediaStoreId,
                        contentUri = localItem?.contentUri ?: entity.contentUri.toUri(),
                        displayName = entity.displayName,
                        sizeBytes = localItem?.sizeBytes ?: entity.sizeBytes
                    )
                }
                .toList()

            CleanupSummary(
                candidates = candidates,
                totalBytes = candidates.sumOf { it.sizeBytes }
            )
        }

    suspend fun prepareCleanup(candidates: List<CleanupCandidate>): DeleteActionResult =
        withContext(Dispatchers.IO) {
            if (candidates.isEmpty()) return@withContext DeleteActionResult.NothingToDelete

            val batch = candidates.take(MAX_BATCH_URIS)
            val remaining = (candidates.size - batch.size).coerceAtLeast(0)
            val batchUris = batch.map { it.contentUri }
            val batchIds = batch.map { it.mediaStoreId }
            val batchBytes = batch.sumOf { it.sizeBytes }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, batchUris)
                return@withContext DeleteActionResult.NeedsConfirmation(
                    intentSender = pendingIntent.intentSender,
                    mediaStoreIds = batchIds,
                    batchBytes = batchBytes,
                    remainingCount = remaining
                )
            }

            // API 26-29 fallback: direct ContentResolver.delete
            val deletedIds = mutableListOf<Long>()
            var freedBytes = 0L
            for (item in batch) {
                try {
                    val rows = context.contentResolver.delete(item.contentUri, null, null)
                    if (rows > 0) {
                        deletedIds += item.mediaStoreId
                        freedBytes += item.sizeBytes
                    }
                } catch (e: SecurityException) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                        if (deletedIds.isNotEmpty()) {
                            backedUpMediaDao.deleteByMediaStoreIds(deletedIds)
                        }
                        return@withContext DeleteActionResult.NeedsConfirmation(
                            intentSender = e.userAction.actionIntent.intentSender,
                            mediaStoreIds = listOf(item.mediaStoreId),
                            batchBytes = item.sizeBytes,
                            remainingCount = (candidates.size - deletedIds.size - 1).coerceAtLeast(0)
                        )
                    }
                }
            }
            if (deletedIds.isNotEmpty()) {
                backedUpMediaDao.deleteByMediaStoreIds(deletedIds)
            }
            DeleteActionResult.Deleted(
                deletedCount = deletedIds.size,
                freedBytes = freedBytes
            )
        }

    suspend fun markDeleted(mediaStoreIds: List<Long>) = withContext(Dispatchers.IO) {
        if (mediaStoreIds.isEmpty()) return@withContext
        mediaStoreIds.chunked(SQLITE_MAX_ARGS).forEach { chunk ->
            backedUpMediaDao.deleteByMediaStoreIds(chunk)
        }
    }

    companion object {
        private const val MAX_BATCH_URIS = 100
        private const val SQLITE_MAX_ARGS = 500

        fun formatStorageSize(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val kb = 1024.0
            val mb = kb * 1024.0
            val gb = mb * 1024.0
            return when {
                bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
                bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
                bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
                else -> "$bytes B"
            }
        }
    }
}
