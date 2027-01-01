package com.photobooth.client.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.photobooth.client.data.local.BackupSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackupScheduler @Inject constructor(
    @ApplicationContext context: Context
) {
    private val workManager = WorkManager.getInstance(context)

    val activeBackupWork: Flow<WorkInfo?> = combine(
        workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_ONESHOT_WORK),
        workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_PERIODIC_WORK),
        workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_USB_CHARGING_WORK)
    ) { oneShot, periodic, usbPeriodic ->
        oneShot.firstOrNull { !it.state.isFinished }
            ?: usbPeriodic.firstOrNull { it.state == WorkInfo.State.RUNNING }
            ?: periodic.firstOrNull { it.state == WorkInfo.State.RUNNING }
            ?: oneShot.firstOrNull()
            ?: usbPeriodic.firstOrNull()
            ?: periodic.firstOrNull()
    }

    val activeMetadataSyncWork: Flow<WorkInfo?> = combine(
        workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_METADATA_ONESHOT_WORK),
        workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_METADATA_PERIODIC_WORK)
    ) { oneShot, periodic ->
        oneShot.firstOrNull { !it.state.isFinished }
            ?: periodic.firstOrNull { it.state == WorkInfo.State.RUNNING }
            ?: oneShot.firstOrNull()
            ?: periodic.firstOrNull()
    }

    fun syncSchedule(settings: BackupSettings) {
        if (settings.syncPaused) {
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
            workManager.cancelUniqueWork(UNIQUE_METADATA_PERIODIC_WORK)
            workManager.cancelUniqueWork(UNIQUE_USB_CHARGING_WORK)
            return
        }

        if (settings.usbTransferEnabled) {
            val usbRequest = PeriodicWorkRequestBuilder<PhotoBackupWorker>(15, TimeUnit.MINUTES)
                .addTag(TAG_PERIODIC)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresCharging(true)
                        .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                        .build()
                )
                .setInputData(workDataOf(PhotoBackupWorker.KEY_USB_TRIGGER to true))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()

            workManager.enqueueUniquePeriodicWork(
                UNIQUE_USB_CHARGING_WORK,
                ExistingPeriodicWorkPolicy.UPDATE,
                usbRequest
            )
        } else {
            workManager.cancelUniqueWork(UNIQUE_USB_CHARGING_WORK)
        }

        if (!settings.autoBackupEnabled) {
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
            workManager.cancelUniqueWork(UNIQUE_METADATA_PERIODIC_WORK)
            return
        }

        val constraints = buildConstraints(settings)
        val request = PeriodicWorkRequestBuilder<PhotoBackupWorker>(1, TimeUnit.HOURS)
            .addTag(TAG_PERIODIC)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )

        val metadataRequest = PeriodicWorkRequestBuilder<MetadataSyncWorker>(6, TimeUnit.HOURS)
            .addTag(TAG_PERIODIC)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_METADATA_PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            metadataRequest
        )
    }

    fun triggerImmediateBackup(settings: BackupSettings) {
        if (settings.syncPaused) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .build()

        val request = OneTimeWorkRequestBuilder<PhotoBackupWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(PhotoBackupWorker.KEY_MANUAL_TRIGGER to true))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        // REPLACE so relaxing Wi-Fi only or retrying from backoff never stays stuck on old constraints.
        workManager.enqueueUniqueWork(
            UNIQUE_ONESHOT_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /**
     * Triggers a USB-initiated sync immediately when USB is connected. Uses
     * [NetworkType.NOT_REQUIRED] so ADB reverse (`127.0.0.1`) works even when Wi-Fi and
     * cellular data are disabled; [PhotoBackupWorker] verifies USB/Wi-Fi safety at runtime.
     */
    fun triggerUsbBackup(settings: BackupSettings, replaceExisting: Boolean = false) {
        if (settings.syncPaused || !settings.usbTransferEnabled) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .build()

        val request = OneTimeWorkRequestBuilder<PhotoBackupWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(PhotoBackupWorker.KEY_USB_TRIGGER to true))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            UNIQUE_ONESHOT_WORK,
            if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }

    /**
     * Enqueues lightweight JSON metadata sync with only [NetworkType.CONNECTED], so it can run
     * anytime over Wi-Fi, 5G, or Tailscale without waiting for unmetered Wi-Fi or charging.
     */
    fun triggerImmediateMetadataSync(settings: BackupSettings? = null) {
        if (settings?.syncPaused == true) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<MetadataSyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            UNIQUE_METADATA_ONESHOT_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /**
     * Cancels both running/enqueued one-shot and periodic photo + metadata sync workers.
     */
    fun enqueueAlbumDownload(albumId: String, albumTitle: String) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<AlbumDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(
                workDataOf(
                    AlbumDownloadWorker.KEY_ALBUM_ID to albumId,
                    AlbumDownloadWorker.KEY_ALBUM_TITLE to albumTitle
                )
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            albumDownloadWorkName(albumId),
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun observeAlbumDownload(albumId: String): Flow<WorkInfo?> =
        workManager.getWorkInfosForUniqueWorkFlow(albumDownloadWorkName(albumId))
            .let { flow ->
                kotlinx.coroutines.flow.flow {
                    flow.collect { list -> emit(list.firstOrNull()) }
                }
            }

    fun pauseSync() {
        cancelAll()
    }

    fun cancelAll() {
        workManager.cancelUniqueWork(UNIQUE_ONESHOT_WORK)
        workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
        workManager.cancelUniqueWork(UNIQUE_USB_CHARGING_WORK)
        workManager.cancelUniqueWork(UNIQUE_METADATA_ONESHOT_WORK)
        workManager.cancelUniqueWork(UNIQUE_METADATA_PERIODIC_WORK)
    }

    private fun buildConstraints(settings: BackupSettings): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(
                if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .setRequiresCharging(settings.requiresCharging)
            .build()

    companion object {
        const val TAG_PERIODIC = "photobooth_periodic_work"
        const val UNIQUE_PERIODIC_WORK = "photobooth_periodic_backup"
        const val UNIQUE_USB_CHARGING_WORK = "photobooth_usb_charging_backup"
        const val UNIQUE_ONESHOT_WORK = "photobooth_oneshot_backup"
        const val UNIQUE_METADATA_PERIODIC_WORK = "photobooth_periodic_metadata_sync"
        const val UNIQUE_METADATA_ONESHOT_WORK = "photobooth_oneshot_metadata_sync"

        fun albumDownloadWorkName(albumId: String) = "photobooth_album_download_$albumId"
    }
}
