package com.photobooth.client.worker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.data.local.BackupSettingsStore
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.data.local.db.BackedUpMediaDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import retrofit2.HttpException
import java.io.IOException

/**
 * Lightweight background worker that patches local EXIF/GPS metadata onto already-uploaded
 * server photos via JSON PATCH without re-uploading full-resolution image bytes.
 * Runs on any network (Wi-Fi, mobile data, or Tailscale) since payloads are tiny.
 */
@HiltWorker
class MetadataSyncWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val apiService: ApiService,
    private val tokenStore: TokenStore,
    private val backupSettingsStore: BackupSettingsStore,
    private val backedUpMediaDao: BackedUpMediaDao,
    private val exifMetadataExtractor: ExifMetadataExtractor,
    private val serverDiscoveryManager: ServerDiscoveryManager
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (tokenStore.getSessionToken().isNullOrBlank()) {
            return Result.failure(workDataOf(KEY_ERROR to "Not signed in"))
        }

        if (backupSettingsStore.getSnapshot().syncPaused) {
            return Result.success()
        }

        if (!hasMediaLocationPermission()) {
            return Result.failure(
                workDataOf(KEY_ERROR to "Grant media location permission to sync unredacted GPS")
            )
        }

        serverDiscoveryManager.ensureReachableServer()

        val pending = backedUpMediaDao.getPendingMetadataSync()
        if (pending.isEmpty()) {
            return Result.success(
                workDataOf(
                    KEY_TOTAL to 0,
                    KEY_COMPLETED to 0,
                    KEY_SYNCED to 0
                )
            )
        }

        var syncedCount = 0
        var skippedCount = 0
        var failedCount = 0
        var transientFailure = false

        pending.forEachIndexed { index, entity ->
            if (isStopped) return Result.retry()

            setProgress(
                workDataOf(
                    KEY_TOTAL to pending.size,
                    KEY_COMPLETED to index,
                    KEY_CURRENT_FILE to entity.displayName,
                    KEY_SYNCED to syncedCount
                )
            )

            val remoteId = entity.remotePhotoId
            if (remoteId.isNullOrBlank()) {
                skippedCount++
                return@forEachIndexed
            }

            val patchRequest = exifMetadataExtractor.extract(entity.contentUri.toUri())
            if (patchRequest == null) {
                backedUpMediaDao.markMetadataSynced(entity.mediaStoreId)
                skippedCount++
                return@forEachIndexed
            }

            try {
                apiService.updatePhotoMetadata(remoteId, patchRequest)
                backedUpMediaDao.markMetadataSynced(entity.mediaStoreId)
                syncedCount++
            } catch (e: HttpException) {
                when (e.code()) {
                    401 -> return Result.failure(workDataOf(KEY_ERROR to "Session expired"))
                    404 -> {
                        // Photo was deleted on server; don't retry forever.
                        backedUpMediaDao.markMetadataSynced(entity.mediaStoreId)
                        skippedCount++
                    }
                    in 500..599 -> {
                        failedCount++
                        transientFailure = true
                    }
                    else -> failedCount++
                }
            } catch (_: IOException) {
                failedCount++
                transientFailure = true
            } catch (_: Exception) {
                failedCount++
            }
        }

        val output = workDataOf(
            KEY_TOTAL to pending.size,
            KEY_COMPLETED to pending.size,
            KEY_SYNCED to syncedCount,
            KEY_SKIPPED to skippedCount,
            KEY_FAILED to failedCount
        )

        return if (transientFailure && runAttemptCount < 3) {
            Result.retry()
        } else {
            Result.success(output)
        }
    }

    private fun hasMediaLocationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_MEDIA_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val KEY_TOTAL = "total"
        const val KEY_COMPLETED = "completed"
        const val KEY_SYNCED = "synced"
        const val KEY_SKIPPED = "skipped"
        const val KEY_FAILED = "failed"
        const val KEY_CURRENT_FILE = "current_file"
        const val KEY_ERROR = "error"
    }
}
