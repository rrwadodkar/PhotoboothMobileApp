package com.photobooth.client.ui.device

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.photobooth.client.data.local.BackupSettings
import com.photobooth.client.data.local.BackupSettingsStore
import com.photobooth.client.data.local.db.BackedUpMediaDao
import com.photobooth.client.data.local.db.BackupStatus
import com.photobooth.client.worker.BackupScheduler
import com.photobooth.client.worker.CleanupCandidate
import com.photobooth.client.worker.DeleteActionResult
import com.photobooth.client.worker.LocalMediaItem
import com.photobooth.client.worker.LocalPhotoCleanupManager
import com.photobooth.client.worker.MediaStoreScanner
import com.photobooth.client.worker.PhotoBackupWorker
import com.photobooth.client.worker.ResumableUploadManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class LocalSyncState {
    UPLOADED,
    PENDING,
    FAILED,
    SKIPPED_TOO_LARGE
}

enum class DeviceGalleryFilter(val label: String) {
    ALL("All"),
    UPLOADED("Uploaded"),
    PENDING("Not Uploaded"),
    FAILED("Failed")
}

enum class DeviceGalleryViewMode(val label: String) {
    FOLDERS("Folders"),
    ALL_PHOTOS("All Photos")
}

data class DevicePhotoItem(
    val mediaStoreId: Long,
    val contentUri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val dateModified: Long,
    val bucketId: String,
    val folderName: String,
    val syncState: LocalSyncState,
    val remotePhotoId: String? = null,
    val isVideo: Boolean = false,
    val durationMs: Long = 0L
)

data class DeviceFolderGroup(
    val bucketId: String,
    val folderName: String,
    val photos: List<DevicePhotoItem>,
    val coverUri: Uri?,
    val uploadedCount: Int,
    val pendingCount: Int,
    val failedCount: Int,
    val totalBytes: Long,
    val reclaimableBytes: Long,
    val syncEnabled: Boolean = true
) {
    val totalCount: Int get() = photos.size
}

data class PendingDeletePrompt(
    val intentSender: IntentSender,
    val mediaStoreIds: List<Long>,
    val batchBytes: Long,
    val remainingCount: Int
)

data class DeviceGalleryUiState(
    val viewMode: DeviceGalleryViewMode = DeviceGalleryViewMode.FOLDERS,
    val allPhotos: List<DevicePhotoItem> = emptyList(),
    val folders: List<DeviceFolderGroup> = emptyList(),
    val folderGroupedVisible: List<DeviceFolderGroup> = emptyList(),
    val visiblePhotos: List<DevicePhotoItem> = emptyList(),
    val selectedFolderId: String? = null,
    val selectedFolderName: String? = null,
    val filter: DeviceGalleryFilter = DeviceGalleryFilter.ALL,
    val selectedIds: Set<Long> = emptySet(),
    val uploadedCount: Int = 0,
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val reclaimableBytes: Long = 0L,
    val isLoading: Boolean = false,
    val hasMediaPermission: Boolean = true,
    val isSyncRunning: Boolean = false,
    val syncPaused: Boolean = false,
    val excludedFolderNames: Set<String> = emptySet(),
    val syncStatusLabel: String = "Idle",
    val pendingDeletePrompt: PendingDeletePrompt? = null,
    val snackbarMessage: String? = null
)

@HiltViewModel
class DeviceGalleryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaStoreScanner: MediaStoreScanner,
    private val backedUpMediaDao: BackedUpMediaDao,
    private val backupSettingsStore: BackupSettingsStore,
    private val backupScheduler: BackupScheduler,
    private val resumableUploadManager: ResumableUploadManager,
    private val cleanupManager: LocalPhotoCleanupManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(DeviceGalleryUiState())
    val uiState: StateFlow<DeviceGalleryUiState> = _uiState.asStateFlow()

    private val localMediaFlow = MutableStateFlow<List<LocalMediaItem>>(emptyList())

    init {
        observeState()
    }

    private fun observeState() {
        viewModelScope.launch {
            combine(
                localMediaFlow,
                backedUpMediaDao.observeAll(),
                backupSettingsStore.settingsFlow,
                backupScheduler.activeBackupWork
            ) { localItems, dbEntities, settings, workInfo ->
                val byId = dbEntities.associateBy { it.mediaStoreId }
                val merged = localItems.map { item ->
                    val record = byId[item.mediaStoreId]
                    val state = when {
                        record == null -> LocalSyncState.PENDING
                        record.status == BackupStatus.UPLOADED ||
                            record.status == BackupStatus.DEDUPLICATED -> {
                            if (record.remotePhotoId.isNullOrBlank()) {
                                LocalSyncState.PENDING
                            } else {
                                LocalSyncState.UPLOADED
                            }
                        }
                        record.status == BackupStatus.SKIPPED_TOO_LARGE -> LocalSyncState.SKIPPED_TOO_LARGE
                        record.status == BackupStatus.FAILED && !record.activeUploadId.isNullOrBlank() ->
                            LocalSyncState.PENDING
                        record.status == BackupStatus.FAILED -> LocalSyncState.FAILED
                        else -> LocalSyncState.PENDING
                    }
                    DevicePhotoItem(
                        mediaStoreId = item.mediaStoreId,
                        contentUri = item.contentUri,
                        displayName = item.displayName,
                        sizeBytes = item.sizeBytes,
                        dateModified = item.dateModified,
                        bucketId = item.bucketId,
                        folderName = item.folderName,
                        syncState = state,
                        remotePhotoId = record?.remotePhotoId,
                        isVideo = item.isVideo,
                        durationMs = item.durationMs
                    )
                }

                val (isRunning, label) = mapBackupState(settings, workInfo)
                Triple(merged to settings.excludedFolderNames, settings.syncPaused, isRunning to label)
            }.collect { (mergedAndExcluded, paused, runState) ->
                val (merged, excludedFolders) = mergedAndExcluded
                val (isRunning, label) = runState
                _uiState.update { current ->
                    rebuildUiState(
                        current = current,
                        merged = merged,
                        excludedFolderNames = excludedFolders,
                        syncPaused = paused,
                        isSyncRunning = isRunning,
                        syncStatusLabel = label
                    )
                }
            }
        }
    }

    private fun rebuildUiState(
        current: DeviceGalleryUiState,
        merged: List<DevicePhotoItem>,
        excludedFolderNames: Set<String> = current.excludedFolderNames,
        syncPaused: Boolean = current.syncPaused,
        isSyncRunning: Boolean = current.isSyncRunning,
        syncStatusLabel: String = current.syncStatusLabel
    ): DeviceGalleryUiState {
        val excludedLower = excludedFolderNames.map { it.lowercase() }.toSet()
        val allFolders = buildFolderGroups(merged, excludedLower)
        val activeFolderId = current.selectedFolderId?.takeIf { id ->
            allFolders.any { it.bucketId == id }
        }
        val activeFolder = activeFolderId?.let { id -> allFolders.firstOrNull { it.bucketId == id } }

        val scopedPhotos = activeFolder?.photos ?: merged
        val uploadedItems = scopedPhotos.filter { it.syncState == LocalSyncState.UPLOADED }
        val pendingCount = scopedPhotos.count { it.syncState == LocalSyncState.PENDING }
        val failedCount = scopedPhotos.count {
            it.syncState == LocalSyncState.FAILED || it.syncState == LocalSyncState.SKIPPED_TOO_LARGE
        }

        val visiblePhotos = applyFilter(scopedPhotos, current.filter)
        val groupedVisible = buildFolderGroups(visiblePhotos, excludedLower)
        val validSelected = current.selectedIds.intersect(merged.map { it.mediaStoreId }.toSet())

        return current.copy(
            allPhotos = merged,
            folders = allFolders,
            folderGroupedVisible = groupedVisible,
            visiblePhotos = visiblePhotos,
            selectedFolderId = activeFolderId,
            selectedFolderName = activeFolder?.folderName,
            selectedIds = validSelected,
            excludedFolderNames = excludedFolderNames,
            uploadedCount = uploadedItems.size,
            pendingCount = pendingCount,
            failedCount = failedCount,
            reclaimableBytes = uploadedItems.sumOf { it.sizeBytes },
            isSyncRunning = isSyncRunning,
            syncPaused = syncPaused,
            syncStatusLabel = syncStatusLabel
        )
    }

    private fun buildFolderGroups(
        items: List<DevicePhotoItem>,
        excludedLower: Set<String> = emptySet()
    ): List<DeviceFolderGroup> {
        if (items.isEmpty()) return emptyList()
        return items.groupBy { it.bucketId }
            .map { (bucketId, photos) ->
                val folderName = photos.firstOrNull()?.folderName ?: MediaStoreScanner.DEFAULT_FOLDER_NAME
                val uploaded = photos.filter { it.syncState == LocalSyncState.UPLOADED }
                val pending = photos.count { it.syncState == LocalSyncState.PENDING }
                val failed = photos.count {
                    it.syncState == LocalSyncState.FAILED || it.syncState == LocalSyncState.SKIPPED_TOO_LARGE
                }
                DeviceFolderGroup(
                    bucketId = bucketId,
                    folderName = folderName,
                    photos = photos,
                    coverUri = photos.firstOrNull()?.contentUri,
                    uploadedCount = uploaded.size,
                    pendingCount = pending,
                    failedCount = failed,
                    totalBytes = photos.sumOf { it.sizeBytes },
                    reclaimableBytes = uploaded.sumOf { it.sizeBytes },
                    syncEnabled = folderName.lowercase() !in excludedLower
                )
            }
            .sortedWith(
                compareByDescending<DeviceFolderGroup> { it.totalCount }
                    .thenBy { it.folderName.lowercase() }
            )
    }

    private fun mapBackupState(settings: BackupSettings, info: WorkInfo?): Pair<Boolean, String> {
        if (settings.syncPaused) return false to "Sync paused"
        if (info == null) return false to "Idle"
        val data = if (info.state == WorkInfo.State.RUNNING) info.progress else info.outputData
        val total = data.getInt(PhotoBackupWorker.KEY_TOTAL, 0)
        val completed = data.getInt(PhotoBackupWorker.KEY_COMPLETED, 0)
        val uploadedBytes = data.getLong(PhotoBackupWorker.KEY_CURRENT_FILE_UPLOADED_BYTES, 0L)
        val fileTotalBytes = data.getLong(PhotoBackupWorker.KEY_CURRENT_FILE_TOTAL_BYTES, 0L)
        val isPeriodicIdle = info.tags.contains(BackupScheduler.TAG_PERIODIC) &&
            info.state == WorkInfo.State.ENQUEUED
        val runningLabel = if (total > 0 && fileTotalBytes > 0L) {
            val pct = ((uploadedBytes * 100L) / fileTotalBytes).toInt().coerceIn(0, 100)
            val upMb = uploadedBytes / (1024.0 * 1024.0)
            val totMb = fileTotalBytes / (1024.0 * 1024.0)
            String.format(java.util.Locale.US, "Uploading %d / %d (%.1f/%.1f MB • %d%%)", completed, total, upMb, totMb, pct)
        } else if (total > 0) {
            "Uploading $completed / $total"
        } else {
            "Scanning..."
        }
        val label = when {
            isPeriodicIdle -> "Scheduled"
            info.state == WorkInfo.State.ENQUEUED -> {
                if (settings.wifiOnly) "Waiting for Wi-Fi" else "Waiting for network"
            }
            info.state == WorkInfo.State.RUNNING -> runningLabel
            info.state == WorkInfo.State.SUCCEEDED -> "Up to date"
            info.state == WorkInfo.State.FAILED -> info.outputData.getString(PhotoBackupWorker.KEY_ERROR) ?: "Sync failed"
            info.state == WorkInfo.State.BLOCKED -> "Blocked"
            else -> "Paused"
        }
        val running = info.state == WorkInfo.State.RUNNING ||
            (info.state == WorkInfo.State.ENQUEUED && !isPeriodicIdle)
        return running to label
    }

    fun loadLocalPhotos(hasPermission: Boolean) {
        _uiState.update { it.copy(hasMediaPermission = hasPermission) }
        if (!hasPermission) {
            localMediaFlow.value = emptyList()
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val scanned = withContext(Dispatchers.IO) {
                mediaStoreScanner.scanCameraRoll(context.contentResolver)
            }
            localMediaFlow.value = scanned
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun setViewMode(mode: DeviceGalleryViewMode) {
        _uiState.update { current ->
            val updated = current.copy(
                viewMode = mode,
                selectedFolderId = if (mode == DeviceGalleryViewMode.ALL_PHOTOS) null else current.selectedFolderId,
                selectedFolderName = if (mode == DeviceGalleryViewMode.ALL_PHOTOS) null else current.selectedFolderName
            )
            rebuildUiState(updated, updated.allPhotos)
        }
    }

    fun selectFolder(bucketId: String?) {
        _uiState.update { current ->
            val updated = current.copy(
                selectedFolderId = bucketId,
                selectedIds = emptySet()
            )
            rebuildUiState(updated, updated.allPhotos)
        }
    }

    fun setFilter(filter: DeviceGalleryFilter) {
        _uiState.update { current ->
            val updated = current.copy(filter = filter)
            rebuildUiState(updated, updated.allPhotos)
        }
    }

    private fun applyFilter(items: List<DevicePhotoItem>, filter: DeviceGalleryFilter): List<DevicePhotoItem> {
        return when (filter) {
            DeviceGalleryFilter.ALL -> items
            DeviceGalleryFilter.UPLOADED -> items.filter { it.syncState == LocalSyncState.UPLOADED }
            DeviceGalleryFilter.PENDING -> items.filter { it.syncState == LocalSyncState.PENDING }
            DeviceGalleryFilter.FAILED -> items.filter {
                it.syncState == LocalSyncState.FAILED || it.syncState == LocalSyncState.SKIPPED_TOO_LARGE
            }
        }
    }

    fun toggleSelection(mediaStoreId: Long) {
        _uiState.update { state ->
            val next = state.selectedIds.toMutableSet()
            if (!next.add(mediaStoreId)) next.remove(mediaStoreId)
            state.copy(selectedIds = next)
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    fun toggleFolderSync(folderName: String, enabled: Boolean) {
        viewModelScope.launch {
            backupSettingsStore.setFolderSyncEnabled(folderName, enabled)
            _uiState.update {
                it.copy(
                    snackbarMessage = if (enabled) {
                        "Sync enabled for $folderName"
                    } else {
                        "Excluded $folderName from sync"
                    }
                )
            }
        }
    }

    fun pauseSync() {
        viewModelScope.launch {
            backupSettingsStore.setSyncPaused(true)
            backupScheduler.pauseSync()
            val activeIds = backedUpMediaDao.getActiveUploadIds()
            activeIds.forEach { resumableUploadManager.cancelSession(it) }
            if (activeIds.isNotEmpty()) {
                backedUpMediaDao.clearAllActiveUploadIds()
            }
            _uiState.update { it.copy(snackbarMessage = "Sync paused") }
        }
    }

    fun resumeAndSyncNow() {
        viewModelScope.launch {
            backupSettingsStore.setSyncPaused(false)
            val snapshot = backupSettingsStore.getSnapshot()
            backupScheduler.syncSchedule(snapshot)
            backupScheduler.triggerImmediateBackup(snapshot)
            backupScheduler.triggerImmediateMetadataSync(snapshot)
            _uiState.update { it.copy(snackbarMessage = "Sync resumed") }
        }
    }

    fun requestCleanUpUploaded(onlySelected: Boolean = false) {
        viewModelScope.launch {
            val currentState = _uiState.value
            val activeFolderId = currentState.selectedFolderId
            val targets = when {
                onlySelected -> {
                    val selected = currentState.selectedIds
                    currentState.allPhotos.filter {
                        it.mediaStoreId in selected && it.syncState == LocalSyncState.UPLOADED
                    }
                }
                activeFolderId != null -> {
                    currentState.allPhotos.filter {
                        it.bucketId == activeFolderId && it.syncState == LocalSyncState.UPLOADED
                    }
                }
                else -> {
                    currentState.allPhotos.filter { it.syncState == LocalSyncState.UPLOADED }
                }
            }

            if (targets.isEmpty()) {
                _uiState.update {
                    it.copy(
                        snackbarMessage = if (onlySelected) {
                            "Select uploaded photos to clean up"
                        } else {
                            "No uploaded local photos to clean up"
                        }
                    )
                }
                return@launch
            }

            val candidates = targets.map {
                CleanupCandidate(
                    mediaStoreId = it.mediaStoreId,
                    contentUri = it.contentUri,
                    displayName = it.displayName,
                    sizeBytes = it.sizeBytes
                )
            }

            when (val result = cleanupManager.prepareCleanup(candidates)) {
                DeleteActionResult.NothingToDelete -> {
                    _uiState.update { it.copy(snackbarMessage = "Nothing to clean up") }
                }
                is DeleteActionResult.NeedsConfirmation -> {
                    _uiState.update {
                        it.copy(
                            pendingDeletePrompt = PendingDeletePrompt(
                                intentSender = result.intentSender,
                                mediaStoreIds = result.mediaStoreIds,
                                batchBytes = result.batchBytes,
                                remainingCount = result.remainingCount
                            )
                        )
                    }
                }
                is DeleteActionResult.Deleted -> {
                    _uiState.update {
                        it.copy(
                            selectedIds = emptySet(),
                            snackbarMessage = "Deleted ${result.deletedCount} photo(s) (${LocalPhotoCleanupManager.formatStorageSize(result.freedBytes)} freed)"
                        )
                    }
                    loadLocalPhotos(_uiState.value.hasMediaPermission)
                }
            }
        }
    }

    fun onDeleteConfirmationResult(confirmed: Boolean) {
        val prompt = _uiState.value.pendingDeletePrompt ?: return
        _uiState.update { it.copy(pendingDeletePrompt = null) }
        if (!confirmed) {
            _uiState.update { it.copy(snackbarMessage = "Cleanup cancelled") }
            return
        }
        viewModelScope.launch {
            cleanupManager.markDeleted(prompt.mediaStoreIds)
            val freed = LocalPhotoCleanupManager.formatStorageSize(prompt.batchBytes)
            val extra = if (prompt.remainingCount > 0) {
                " (${prompt.remainingCount} more remaining — tap Clean Up again)"
            } else {
                ""
            }
            _uiState.update {
                it.copy(
                    selectedIds = emptySet(),
                    snackbarMessage = "Cleaned up ${prompt.mediaStoreIds.size} uploaded photo(s) ($freed)$extra"
                )
            }
            loadLocalPhotos(_uiState.value.hasMediaPermission)
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
