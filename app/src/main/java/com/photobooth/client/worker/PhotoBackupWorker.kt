package com.photobooth.client.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.photobooth.client.R
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.CreateAlbumRequest
import com.photobooth.client.data.discovery.EndpointType
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.data.discovery.TailscaleUtils
import com.photobooth.client.data.local.BackupSettingsStore
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.data.local.db.BackedUpMediaDao
import com.photobooth.client.data.local.db.BackedUpMediaEntity
import com.photobooth.client.data.local.db.BackupStatus
import com.photobooth.client.data.repository.UploadOutcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException

@HiltWorker
class PhotoBackupWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val apiService: ApiService,
    private val tokenStore: TokenStore,
    private val backupSettingsStore: BackupSettingsStore,
    private val backedUpMediaDao: BackedUpMediaDao,
    private val mediaStoreScanner: MediaStoreScanner,
    private val librarySyncChecker: LibrarySyncChecker,
    private val resumableUploadManager: ResumableUploadManager,
    private val exifMetadataExtractor: ExifMetadataExtractor,
    private val serverDiscoveryManager: ServerDiscoveryManager,
    private val usbConnectionMonitor: UsbConnectionMonitor
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (tokenStore.getSessionToken().isNullOrBlank()) {
            return Result.failure(workDataOf(KEY_ERROR to "Not signed in"))
        }

        val isManual = inputData.getBoolean(KEY_MANUAL_TRIGGER, false)
        val isUsbTrigger = inputData.getBoolean(KEY_USB_TRIGGER, false)
        val usbConnectedNow = usbConnectionMonitor.isUsbConnectedNow()
        val settings = backupSettingsStore.getSnapshot()
        if (settings.syncPaused) {
            return Result.success()
        }
        if (!isManual && !(isUsbTrigger && settings.usbTransferEnabled) && !settings.autoBackupEnabled) {
            return Result.success()
        }

        if (!hasMediaReadPermission()) {
            return Result.failure(workDataOf(KEY_ERROR to "Missing photo library permission"))
        }

        val preferUsb = isUsbTrigger || (usbConnectedNow && settings.usbTransferEnabled)
        ensureNotificationChannel()
        runCatching {
            setForeground(
                createForegroundInfo(
                    if (preferUsb) "Checking USB transfer..." else "Scanning camera roll...",
                    0,
                    0,
                    preferUsb
                )
            )
        }

        val discovered = serverDiscoveryManager.ensureReachableServer(preferUsb = preferUsb)
        val onUsbTransport = discovered?.source?.isUsb == true ||
            TailscaleUtils.classifyEndpoint(tokenStore.getServerBaseUrl()) == EndpointType.USB ||
            serverDiscoveryManager.hasActiveUsbTetherNetwork()

        if (isUsbTrigger && !isManual &&
            !shouldAllowUsbTransfer(
                wifiOnly = settings.wifiOnly,
                onUsbTransport = onUsbTransport,
                onUnmeteredWifi = serverDiscoveryManager.isOnUnmeteredWifi()
            )
        ) {
            return Result.success(
                workDataOf(KEY_ERROR to "USB power connected; waiting for USB tunnel/tether or Wi-Fi")
            )
        }

        val excludedFolders = settings.excludedFolderNames.map { it.lowercase() }.toSet()
        val deviceImages = mediaStoreScanner.scanCameraRoll(appContext.contentResolver)
            .filter { item -> item.folderName.lowercase() !in excludedFolders }
        val existingById = backedUpMediaDao.getAll().associateBy { it.mediaStoreId }

        val pending = deviceImages.filter { item ->
            val record = existingById[item.mediaStoreId]
            when {
                record == null -> true
                record.status == BackupStatus.FAILED -> true
                record.status == BackupStatus.SKIPPED_TOO_LARGE ->
                    record.dateModified != item.dateModified || record.sizeBytes != item.sizeBytes
                record.status == BackupStatus.UPLOADED ||
                    record.status == BackupStatus.DEDUPLICATED ->
                    record.dateModified != item.dateModified ||
                        record.sizeBytes != item.sizeBytes ||
                        record.remotePhotoId.isNullOrBlank()
                else -> true
            }
        }

        if (pending.isEmpty()) {
            return Result.success(
                workDataOf(
                    KEY_TOTAL to 0,
                    KEY_COMPLETED to 0,
                    KEY_DEDUPLICATED to 0
                )
            )
        }

        val oversized = mutableListOf<LocalMediaItem>()
        val checkCandidates = mutableListOf<LocalMediaItem>()
        for (item in pending) {
            if (item.sizeBytes > ContentUriRequestBody.maxUploadBytesForMime(item.mimeType)) {
                oversized += item
            } else {
                checkCandidates += item
            }
        }

        oversized.forEach { item ->
            backedUpMediaDao.upsert(
                BackedUpMediaEntity(
                    mediaStoreId = item.mediaStoreId,
                    contentUri = item.contentUri.toString(),
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                    sizeBytes = item.sizeBytes,
                    dateModified = item.dateModified,
                    albumId = existingById[item.mediaStoreId]?.albumId
                        ?: settings.targetAlbumId.orEmpty(),
                    remotePhotoId = null,
                    status = BackupStatus.SKIPPED_TOO_LARGE,
                    activeUploadId = null,
                    errorMessage = "Exceeds 4 GB server upload limit"
                )
            )
        }

        var lastHashNotifyMs = 0L
        val syncPlan = try {
            librarySyncChecker.buildSyncPlan(
                contentResolver = appContext.contentResolver,
                candidates = checkCandidates,
                existingRecordsById = existingById,
                onHashProgress = { index, total, item ->
                    val now = System.currentTimeMillis()
                    if (now - lastHashNotifyMs >= 350L) {
                        lastHashNotifyMs = now
                        setProgress(
                            workDataOf(
                                KEY_TOTAL to total,
                                KEY_COMPLETED to index,
                                KEY_CURRENT_FILE to "Checking ${item.displayName}",
                                KEY_CURRENT_FILE_UPLOADED_BYTES to 0L,
                                KEY_CURRENT_FILE_TOTAL_BYTES to 0L,
                                KEY_UPLOADED to 0,
                                KEY_DEDUPLICATED to 0
                            )
                        )
                        runCatching {
                            setForeground(
                                createForegroundInfo(
                                    "Checking library (${index + 1}/$total)...",
                                    index + 1,
                                    total,
                                    onUsbTransport
                                )
                            )
                        }
                    }
                }
            )
        } catch (_: UploadAuthExpiredException) {
            return Result.failure(workDataOf(KEY_ERROR to "Session expired"))
        } catch (_: RetryableUploadException) {
            return if (runAttemptCount < 3) Result.retry() else Result.failure(workDataOf(KEY_ERROR to "Sync check failed"))
        } catch (_: IOException) {
            return if (runAttemptCount < 3) Result.retry() else Result.failure(workDataOf(KEY_ERROR to "Network error during sync check"))
        }

        var uploadedCount = 0
        var deduplicatedCount = 0
        var failedCount = 0
        var transientFailure = false

        // Mark library-wide matches synced immediately with 0 bytes uploaded.
        for (synced in syncPlan.alreadySynced) {
            val item = synced.item
            val existing = existingById[item.mediaStoreId]
            val match = synced.match
            val remotePhotoId = match?.photoId?.takeIf { it.isNotBlank() }
                ?: existing?.remotePhotoId
            val albumId = match?.albumId?.takeIf { it.isNotBlank() }
                ?: existing?.albumId?.takeIf { it.isNotBlank() }
                ?: settings.targetAlbumId.orEmpty()
            deduplicatedCount++
            backedUpMediaDao.upsert(
                BackedUpMediaEntity(
                    mediaStoreId = item.mediaStoreId,
                    contentUri = item.contentUri.toString(),
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                    sizeBytes = item.sizeBytes,
                    dateModified = item.dateModified,
                    albumId = albumId,
                    remotePhotoId = remotePhotoId,
                    status = BackupStatus.DEDUPLICATED,
                    metadataSynced = true,
                    activeUploadId = null,
                    sha256 = synced.sha256
                )
            )
        }

        for (item in syncPlan.unreadableItems) {
            failedCount++
            backedUpMediaDao.upsert(
                BackedUpMediaEntity(
                    mediaStoreId = item.mediaStoreId,
                    contentUri = item.contentUri.toString(),
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                    sizeBytes = item.sizeBytes,
                    dateModified = item.dateModified,
                    albumId = existingById[item.mediaStoreId]?.albumId
                        ?: settings.targetAlbumId.orEmpty(),
                    remotePhotoId = null,
                    status = BackupStatus.FAILED,
                    activeUploadId = null,
                    errorMessage = "Unable to read media stream"
                )
            )
        }

        val toUpload = syncPlan.missingToUpload
        if (toUpload.isEmpty()) {
            return Result.success(
                workDataOf(
                    KEY_TOTAL to pending.size,
                    KEY_COMPLETED to pending.size,
                    KEY_UPLOADED to 0,
                    KEY_DEDUPLICATED to deduplicatedCount,
                    KEY_FAILED to failedCount
                )
            )
        }

        val albumIdByTitle = mutableMapOf<String, String>()
        val singleFallbackAlbumId = if (settings.mirrorFolderAlbums) {
            val albums = runCatching { apiService.getAlbums() }.getOrNull() ?: return Result.retry()
            albums.forEach { albumIdByTitle[it.title.lowercase()] = it.id }
            null
        } else {
            resolveTargetAlbumId(settings.targetAlbumId) ?: return Result.retry()
        }

        val handledHashesThisRun = mutableMapOf<String, Pair<String?, String>>()

        toUpload.forEachIndexed { index, hashedItem ->
            if (isStopped) {
                return Result.retry()
            }
            val item = hashedItem.item
            val sha256 = hashedItem.sha256

            setProgress(
                workDataOf(
                    KEY_TOTAL to toUpload.size,
                    KEY_COMPLETED to index,
                    KEY_CURRENT_FILE to item.displayName,
                    KEY_CURRENT_FILE_UPLOADED_BYTES to 0L,
                    KEY_CURRENT_FILE_TOTAL_BYTES to item.sizeBytes,
                    KEY_UPLOADED to uploadedCount,
                    KEY_DEDUPLICATED to deduplicatedCount
                )
            )
            runCatching {
                setForeground(
                    createForegroundInfo(
                        "Backing up ${item.displayName}",
                        index + 1,
                        toUpload.size,
                        onUsbTransport
                    )
                )
            }

            val itemAlbumId = if (settings.mirrorFolderAlbums) {
                resolveFolderAlbumId(item.folderName, albumIdByTitle) ?: run {
                    failedCount++
                    transientFailure = true
                    return@forEachIndexed
                }
            } else {
                singleFallbackAlbumId!!
            }

            handledHashesThisRun[sha256]?.let { (knownPhotoId, knownAlbumId) ->
                deduplicatedCount++
                backedUpMediaDao.upsert(
                    BackedUpMediaEntity(
                        mediaStoreId = item.mediaStoreId,
                        contentUri = item.contentUri.toString(),
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        sizeBytes = item.sizeBytes,
                        dateModified = item.dateModified,
                        albumId = knownAlbumId,
                        remotePhotoId = knownPhotoId,
                        status = BackupStatus.DEDUPLICATED,
                        metadataSynced = true,
                        activeUploadId = null,
                        sha256 = sha256
                    )
                )
                return@forEachIndexed
            }

            var currentSessionId = existingById[item.mediaStoreId]?.activeUploadId
            var lastProgressMs = 0L

            try {
                val outcome = resumableUploadManager.uploadMedia(
                    albumId = itemAlbumId,
                    uri = item.contentUri,
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                    knownSizeBytes = item.sizeBytes,
                    existingUploadId = currentSessionId,
                    precomputedSha256 = sha256,
                    onSessionCreated = { newUploadId ->
                        currentSessionId = newUploadId
                        backedUpMediaDao.upsert(
                            BackedUpMediaEntity(
                                mediaStoreId = item.mediaStoreId,
                                contentUri = item.contentUri.toString(),
                                displayName = item.displayName,
                                mimeType = item.mimeType,
                                sizeBytes = item.sizeBytes,
                                dateModified = item.dateModified,
                                albumId = itemAlbumId,
                                remotePhotoId = null,
                                status = BackupStatus.FAILED,
                                metadataSynced = false,
                                activeUploadId = newUploadId,
                                sha256 = sha256,
                                errorMessage = "Upload in progress"
                            )
                        )
                    },
                    onProgress = { uploadedBytes, totalBytes ->
                        val now = System.currentTimeMillis()
                        if (now - lastProgressMs >= 350L || uploadedBytes >= totalBytes) {
                            lastProgressMs = now
                            setProgress(
                                workDataOf(
                                    KEY_TOTAL to toUpload.size,
                                    KEY_COMPLETED to index,
                                    KEY_CURRENT_FILE to item.displayName,
                                    KEY_CURRENT_FILE_UPLOADED_BYTES to uploadedBytes,
                                    KEY_CURRENT_FILE_TOTAL_BYTES to totalBytes,
                                    KEY_UPLOADED to uploadedCount,
                                    KEY_DEDUPLICATED to deduplicatedCount
                                )
                            )
                            val pct = if (totalBytes > 0L) ((uploadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                            val upMb = uploadedBytes / (1024.0 * 1024.0)
                            val totMb = totalBytes / (1024.0 * 1024.0)
                            val label = if (totalBytes > ContentUriRequestBody.CHUNKED_UPLOAD_THRESHOLD_BYTES) {
                                String.format(java.util.Locale.US, "%s (%.1f / %.1f MB • %d%%)", item.displayName, upMb, totMb, pct)
                            } else {
                                "Backing up ${item.displayName}"
                            }
                            runCatching {
                                setForeground(createForegroundInfo(label, index + 1, toUpload.size, onUsbTransport))
                            }
                        }
                    }
                )

                when (outcome) {
                    is UploadOutcome.Uploaded -> {
                        uploadedCount++
                        handledHashesThisRun[sha256] = outcome.photoId to itemAlbumId
                        val metadataPatch = runCatching { exifMetadataExtractor.extract(item.contentUri) }.getOrNull()
                        val patchedCleanly = if (metadataPatch != null && outcome.photoId.isNotBlank()) {
                            runCatching { apiService.updatePhotoMetadata(outcome.photoId, metadataPatch) }.isSuccess
                        } else {
                            hasMediaLocationPermission()
                        }
                        backedUpMediaDao.upsert(
                            BackedUpMediaEntity(
                                mediaStoreId = item.mediaStoreId,
                                contentUri = item.contentUri.toString(),
                                displayName = item.displayName,
                                mimeType = item.mimeType,
                                sizeBytes = item.sizeBytes,
                                dateModified = item.dateModified,
                                albumId = itemAlbumId,
                                remotePhotoId = outcome.photoId,
                                status = BackupStatus.UPLOADED,
                                metadataSynced = patchedCleanly,
                                activeUploadId = null,
                                sha256 = sha256
                            )
                        )
                    }

                    is UploadOutcome.Deduplicated -> {
                        deduplicatedCount++
                        val effectiveAlbumId = outcome.existingAlbumId?.takeIf { it.isNotBlank() } ?: itemAlbumId
                        handledHashesThisRun[sha256] = outcome.existingPhotoId to effectiveAlbumId
                        backedUpMediaDao.upsert(
                            BackedUpMediaEntity(
                                mediaStoreId = item.mediaStoreId,
                                contentUri = item.contentUri.toString(),
                                displayName = item.displayName,
                                mimeType = item.mimeType,
                                sizeBytes = item.sizeBytes,
                                dateModified = item.dateModified,
                                albumId = effectiveAlbumId,
                                remotePhotoId = outcome.existingPhotoId,
                                status = BackupStatus.DEDUPLICATED,
                                metadataSynced = true,
                                activeUploadId = null,
                                sha256 = sha256
                            )
                        )
                    }
                }
            } catch (_: UploadAuthExpiredException) {
                return Result.failure(workDataOf(KEY_ERROR to "Session expired"))
            } catch (e: NonRetryableUploadException) {
                val status = if (e.httpCode == 413) BackupStatus.SKIPPED_TOO_LARGE else BackupStatus.FAILED
                if (status == BackupStatus.FAILED) failedCount++
                backedUpMediaDao.upsert(
                    BackedUpMediaEntity(
                        mediaStoreId = item.mediaStoreId,
                        contentUri = item.contentUri.toString(),
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        sizeBytes = item.sizeBytes,
                        dateModified = item.dateModified,
                        albumId = itemAlbumId,
                        remotePhotoId = null,
                        status = status,
                        activeUploadId = null,
                        sha256 = sha256,
                        errorMessage = e.localizedMessage
                    )
                )
            } catch (e: RetryableUploadException) {
                failedCount++
                transientFailure = true
                backedUpMediaDao.upsert(
                    BackedUpMediaEntity(
                        mediaStoreId = item.mediaStoreId,
                        contentUri = item.contentUri.toString(),
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        sizeBytes = item.sizeBytes,
                        dateModified = item.dateModified,
                        albumId = itemAlbumId,
                        remotePhotoId = null,
                        status = BackupStatus.FAILED,
                        activeUploadId = currentSessionId,
                        sha256 = sha256,
                        errorMessage = e.localizedMessage ?: "Retryable upload error"
                    )
                )
            } catch (e: IOException) {
                failedCount++
                transientFailure = true
                backedUpMediaDao.upsert(
                    BackedUpMediaEntity(
                        mediaStoreId = item.mediaStoreId,
                        contentUri = item.contentUri.toString(),
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        sizeBytes = item.sizeBytes,
                        dateModified = item.dateModified,
                        albumId = itemAlbumId,
                        remotePhotoId = null,
                        status = BackupStatus.FAILED,
                        activeUploadId = currentSessionId,
                        sha256 = sha256,
                        errorMessage = e.localizedMessage ?: "Network error"
                    )
                )
            } catch (e: Exception) {
                failedCount++
                backedUpMediaDao.upsert(
                    BackedUpMediaEntity(
                        mediaStoreId = item.mediaStoreId,
                        contentUri = item.contentUri.toString(),
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        sizeBytes = item.sizeBytes,
                        dateModified = item.dateModified,
                        albumId = itemAlbumId,
                        remotePhotoId = null,
                        status = BackupStatus.FAILED,
                        activeUploadId = currentSessionId,
                        sha256 = sha256,
                        errorMessage = e.localizedMessage ?: "Unexpected upload error"
                    )
                )
            }
        }

        if (settings.autoSpamScanAfterBackup && uploadedCount > 0) {
            runCatching {
                setForeground(
                    createForegroundInfo(
                        "Categorizing newly synced photos for spam...",
                        toUpload.size,
                        toUpload.size,
                        onUsbTransport
                    )
                )
            }
            // Best-effort post-backup spam categorization; server BackgroundEnricher also sweeps every 30s.
            runCatching { apiService.scanSpam() }
        }

        val output = workDataOf(
            KEY_TOTAL to toUpload.size,
            KEY_COMPLETED to toUpload.size,
            KEY_UPLOADED to uploadedCount,
            KEY_DEDUPLICATED to deduplicatedCount,
            KEY_FAILED to failedCount
        )

        return if (transientFailure && runAttemptCount < 3) {
            Result.retry()
        } else {
            Result.success(output)
        }
    }

    private suspend fun resolveFolderAlbumId(
        folderName: String,
        albumIdByTitle: MutableMap<String, String>
    ): String? {
        val desiredTitle = resolveAlbumTitleForFolder(folderName)
        val key = desiredTitle.lowercase()
        albumIdByTitle[key]?.let { return it }

        return try {
            val created = apiService.createAlbum(
                CreateAlbumRequest(
                    title = desiredTitle,
                    description = "Synced from phone folder: $folderName"
                )
            )
            albumIdByTitle[key] = created.id
            created.id
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun resolveTargetAlbumId(configuredAlbumId: String?): String? {
        if (!configuredAlbumId.isNullOrBlank()) {
            return configuredAlbumId
        }
        return try {
            val albums = apiService.getAlbums()
            val cameraRoll = albums.firstOrNull {
                it.title.equals(DEFAULT_BACKUP_ALBUM, ignoreCase = true)
            } ?: apiService.createAlbum(
                CreateAlbumRequest(
                    title = DEFAULT_BACKUP_ALBUM,
                    description = "Automatic original-quality backup from Android"
                )
            )
            backupSettingsStore.setTargetAlbum(cameraRoll.id, cameraRoll.title)
            cameraRoll.id
        } catch (_: Exception) {
            null
        }
    }

    private fun hasMediaReadPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasMediaLocationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_MEDIA_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureNotificationChannel() {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.backup_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = appContext.getString(R.string.backup_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun createForegroundInfo(
        text: String,
        progress: Int,
        max: Int,
        usbTransfer: Boolean = false
    ): ForegroundInfo {
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(if (usbTransfer) "Photobooth USB Transfer" else "Photobooth Auto-Backup")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (max > 0) {
                    setProgress(max, progress, false)
                } else {
                    setProgress(0, 0, true)
                }
            }
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "photobooth_backup_channel"
        const val NOTIFICATION_ID = 4102
        const val DEFAULT_BACKUP_ALBUM = "Camera Roll"

        const val KEY_MANUAL_TRIGGER = "manual_trigger"
        const val KEY_USB_TRIGGER = "usb_trigger"
        const val KEY_TOTAL = "total"
        const val KEY_COMPLETED = "completed"
        const val KEY_UPLOADED = "uploaded"
        const val KEY_DEDUPLICATED = "deduplicated"
        const val KEY_FAILED = "failed"
        const val KEY_CURRENT_FILE = "current_file"
        const val KEY_CURRENT_FILE_UPLOADED_BYTES = "current_file_uploaded_bytes"
        const val KEY_CURRENT_FILE_TOTAL_BYTES = "current_file_total_bytes"
        const val KEY_ERROR = "error"

        fun shouldAllowUsbTransfer(
            wifiOnly: Boolean,
            onUsbTransport: Boolean,
            onUnmeteredWifi: Boolean
        ): Boolean {
            if (!wifiOnly) return true
            return onUsbTransport || onUnmeteredWifi
        }

        fun resolveAlbumTitleForFolder(folderName: String): String {
            val clean = folderName.trim()
            return when {
                clean.isEmpty() -> DEFAULT_BACKUP_ALBUM
                clean.equals("Camera", ignoreCase = true) -> DEFAULT_BACKUP_ALBUM
                else -> clean
            }
        }
    }
}
