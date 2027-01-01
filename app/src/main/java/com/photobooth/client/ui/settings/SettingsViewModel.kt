package com.photobooth.client.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.photobooth.client.data.api.dto.*
import com.photobooth.client.data.discovery.DiscoveryStatus
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.data.local.BackupSettings
import com.photobooth.client.data.local.BackupSettingsStore
import com.photobooth.client.data.local.DiscoverySettings
import com.photobooth.client.data.local.DiscoverySettingsStore
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.data.local.db.BackedUpMediaDao
import com.photobooth.client.data.local.db.BackupStats
import com.photobooth.client.data.repository.*
import android.content.Context
import com.photobooth.client.worker.BackupScheduler
import com.photobooth.client.worker.DeleteActionResult
import com.photobooth.client.worker.LocalPhotoCleanupManager
import com.photobooth.client.worker.MediaStoreScanner
import com.photobooth.client.worker.MetadataSyncWorker
import com.photobooth.client.worker.PhotoBackupWorker
import com.photobooth.client.worker.ResumableUploadManager
import com.photobooth.client.worker.UsbConnectionMonitor
import com.photobooth.client.worker.UsbConnectionState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BackupProgressUi(
    val isRunning: Boolean = false,
    val stateLabel: String = "Idle",
    val completed: Int = 0,
    val total: Int = 0,
    val currentFile: String? = null
)

data class SettingsUiState(
    val serverUrl: String = TokenStore.DEFAULT_SERVER_URL,
    val username: String? = null,
    val autoDiscoveryEnabled: Boolean = true,
    val tailscaleHostname: String = "",
    val serverPortInput: String = DiscoverySettings.DEFAULT_PORT.toString(),
    val tailscaleApiKeyInput: String = "",
    val tailscaleActive: Boolean = false,
    val isDiscovering: Boolean = false,
    val lastLanUrl: String? = null,
    val lastTailscaleUrl: String? = null,
    val discoveryStatusText: String? = null,
    val backupSettings: BackupSettings = BackupSettings(),
    val usbState: UsbConnectionState = UsbConnectionState(),
    val backupStats: BackupStats = BackupStats(),
    val backupProgress: BackupProgressUi = BackupProgressUi(),
    val metadataSyncProgress: BackupProgressUi = BackupProgressUi(),
    val deviceFolders: List<String> = emptyList(),
    val pendingDeletePrompt: DeleteActionResult.NeedsConfirmation? = null,
    val albums: List<AlbumDto> = emptyList(),
    val scanJob: ScanJobDto? = null,
    val librarySettings: LibrarySettingsResponse? = null,
    val aiSettings: AISettingsDto? = null,
    val aiProviders: List<AIProviderDto> = emptyList(),
    val aiApiKeyInput: String = "",
    val aiProbeResult: AIProbeResultDto? = null,
    val isTestingAI: Boolean = false,
    val isSavingAI: Boolean = false,
    val isScanningSpam: Boolean = false,
    val spamScanSummary: SpamScanSummaryDto? = null,
    val snackbarMessage: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tokenStore: TokenStore,
    private val discoverySettingsStore: DiscoverySettingsStore,
    private val serverDiscoveryManager: ServerDiscoveryManager,
    private val backupSettingsStore: BackupSettingsStore,
    private val backedUpMediaDao: BackedUpMediaDao,
    private val mediaStoreScanner: MediaStoreScanner,
    private val backupScheduler: BackupScheduler,
    private val usbConnectionMonitor: UsbConnectionMonitor,
    private val resumableUploadManager: ResumableUploadManager,
    private val cleanupManager: LocalPhotoCleanupManager,
    private val albumRepository: AlbumRepository,
    private val photoRepository: PhotoRepository,
    private val authRepository: AuthRepository,
    private val memorySettingsRepository: MemorySettingsRepository,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        run {
            val discovery = discoverySettingsStore.getSnapshot()
            SettingsUiState(
                serverUrl = tokenStore.getServerBaseUrl(),
                username = tokenStore.username.value,
                autoDiscoveryEnabled = discovery.autoDiscoveryEnabled,
                tailscaleHostname = discovery.tailscaleHostname,
                serverPortInput = discovery.serverPort.toString(),
                tailscaleApiKeyInput = discovery.tailscaleApiKey,
                tailscaleActive = serverDiscoveryManager.isTailscaleActive(),
                lastLanUrl = discovery.lastLanUrl,
                lastTailscaleUrl = discovery.lastTailscaleUrl
            )
        }
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private var scanPollingJob: Job? = null

    init {
        observeDiscoveryFlows()
        observeBackupFlows()
        loadRemoteSettings()
    }

    private fun observeDiscoveryFlows() {
        viewModelScope.launch {
            tokenStore.serverBaseUrl.collect { activeUrl ->
                _uiState.update { it.copy(serverUrl = activeUrl) }
            }
        }
        viewModelScope.launch {
            discoverySettingsStore.settingsFlow.collect { discovery ->
                _uiState.update {
                    it.copy(
                        autoDiscoveryEnabled = discovery.autoDiscoveryEnabled,
                        lastLanUrl = discovery.lastLanUrl,
                        lastTailscaleUrl = discovery.lastTailscaleUrl
                    )
                }
            }
        }
        viewModelScope.launch {
            serverDiscoveryManager.tailscaleActive.collect { active ->
                _uiState.update { it.copy(tailscaleActive = active) }
            }
        }
        viewModelScope.launch {
            serverDiscoveryManager.status.collect { status ->
                val text = when (status) {
                    DiscoveryStatus.Idle -> null
                    DiscoveryStatus.Discovering -> "Searching LAN & Tailscale..."
                    is DiscoveryStatus.Found -> "Active: ${status.server.url} (${status.server.source.label})"
                    is DiscoveryStatus.NotFound -> status.message
                }
                _uiState.update {
                    it.copy(
                        isDiscovering = status is DiscoveryStatus.Discovering,
                        discoveryStatusText = text
                    )
                }
            }
        }
    }

    private fun observeBackupFlows() {
        viewModelScope.launch {
            backupSettingsStore.settingsFlow.collect { settings ->
                _uiState.update { it.copy(backupSettings = settings) }
            }
        }
        viewModelScope.launch {
            usbConnectionMonitor.state.collect { usb ->
                _uiState.update { it.copy(usbState = usb) }
            }
        }
        viewModelScope.launch {
            backedUpMediaDao.observeStats().collect { stats ->
                _uiState.update { it.copy(backupStats = stats) }
            }
        }
        viewModelScope.launch {
            combine(
                backupScheduler.activeBackupWork,
                backupSettingsStore.settingsFlow
            ) { info, settings ->
                mapWorkInfo(info, settings)
            }.collect { progress ->
                _uiState.update { it.copy(backupProgress = progress) }
            }
        }
        viewModelScope.launch {
            backupScheduler.activeMetadataSyncWork.collect { info ->
                val progress = mapMetadataWorkInfo(info)
                _uiState.update { it.copy(metadataSyncProgress = progress) }
            }
        }
    }

    private fun mapWorkInfo(info: WorkInfo?, settings: BackupSettings): BackupProgressUi {
        if (info == null) return BackupProgressUi()
        val data = if (info.state == WorkInfo.State.RUNNING) info.progress else info.outputData
        val total = data.getInt(PhotoBackupWorker.KEY_TOTAL, 0)
        val completed = data.getInt(PhotoBackupWorker.KEY_COMPLETED, 0)
        val currentFile = data.getString(PhotoBackupWorker.KEY_CURRENT_FILE)
        val uploadedBytes = data.getLong(PhotoBackupWorker.KEY_CURRENT_FILE_UPLOADED_BYTES, 0L)
        val fileTotalBytes = data.getLong(PhotoBackupWorker.KEY_CURRENT_FILE_TOTAL_BYTES, 0L)
        val fileDetail = if (!currentFile.isNullOrBlank() && fileTotalBytes > 0L) {
            val pct = ((uploadedBytes * 100L) / fileTotalBytes).toInt().coerceIn(0, 100)
            val upMb = uploadedBytes / (1024.0 * 1024.0)
            val totMb = fileTotalBytes / (1024.0 * 1024.0)
            String.format(java.util.Locale.US, "%s (%.1f / %.1f MB • %d%%)", currentFile, upMb, totMb, pct)
        } else {
            currentFile
        }
        val isPeriodicIdle = info.tags.contains(BackupScheduler.TAG_PERIODIC) &&
            info.state == WorkInfo.State.ENQUEUED
        val label = when {
            isPeriodicIdle -> "Scheduled (auto-backup idle)"
            info.state == WorkInfo.State.ENQUEUED -> {
                if (settings.wifiOnly) {
                    "Waiting for unmetered Wi-Fi (or turn off 'Wi-Fi only')"
                } else {
                    "Waiting for network..."
                }
            }
            info.state == WorkInfo.State.RUNNING -> if (total > 0) "Uploading $completed / $total" else "Scanning..."
            info.state == WorkInfo.State.SUCCEEDED -> "Last sync complete"
            info.state == WorkInfo.State.FAILED -> info.outputData.getString(PhotoBackupWorker.KEY_ERROR) ?: "Sync failed"
            info.state == WorkInfo.State.BLOCKED -> "Blocked"
            else -> "Cancelled"
        }
        val active = info.state == WorkInfo.State.RUNNING ||
            (info.state == WorkInfo.State.ENQUEUED && !isPeriodicIdle)
        return BackupProgressUi(
            isRunning = active,
            stateLabel = label,
            completed = completed,
            total = total,
            currentFile = fileDetail
        )
    }

    private fun mapMetadataWorkInfo(info: WorkInfo?): BackupProgressUi {
        if (info == null) return BackupProgressUi()
        val data = if (info.state == WorkInfo.State.RUNNING) info.progress else info.outputData
        val total = data.getInt(MetadataSyncWorker.KEY_TOTAL, 0)
        val completed = data.getInt(MetadataSyncWorker.KEY_COMPLETED, 0)
        val synced = data.getInt(MetadataSyncWorker.KEY_SYNCED, 0)
        val currentFile = data.getString(MetadataSyncWorker.KEY_CURRENT_FILE)
        val isPeriodicIdle = info.tags.contains(BackupScheduler.TAG_PERIODIC) &&
            info.state == WorkInfo.State.ENQUEUED
        val label = when {
            isPeriodicIdle -> "Idle"
            info.state == WorkInfo.State.ENQUEUED -> "Waiting for network..."
            info.state == WorkInfo.State.RUNNING -> if (total > 0) "Syncing metadata $completed / $total" else "Reading EXIF..."
            info.state == WorkInfo.State.SUCCEEDED -> "Metadata synced ($synced updated)"
            info.state == WorkInfo.State.FAILED -> info.outputData.getString(MetadataSyncWorker.KEY_ERROR) ?: "Metadata sync failed"
            info.state == WorkInfo.State.BLOCKED -> "Blocked"
            else -> "Cancelled"
        }
        val active = info.state == WorkInfo.State.RUNNING ||
            (info.state == WorkInfo.State.ENQUEUED && !isPeriodicIdle)
        return BackupProgressUi(
            isRunning = active,
            stateLabel = label,
            completed = completed,
            total = total,
            currentFile = currentFile
        )
    }

    fun loadRemoteSettings() {
        viewModelScope.launch {
            albumRepository.getAlbums().onSuccess { albums ->
                _uiState.update { it.copy(albums = albums) }
            }
            memorySettingsRepository.getScanStatus().onSuccess { job ->
                _uiState.update { it.copy(scanJob = job) }
                if (job.active || job.status == "running" || job.status == "queued") {
                    pollScanStatus()
                }
            }
            memorySettingsRepository.getLibrarySettings().onSuccess { lib ->
                _uiState.update { it.copy(librarySettings = lib) }
            }
            memorySettingsRepository.getAISettings().onSuccess { resp ->
                _uiState.update {
                    it.copy(
                        aiSettings = resp.settings,
                        aiProviders = resp.providers
                    )
                }
            }
        }
    }

    fun onServerUrlChanged(url: String) {
        _uiState.update { it.copy(serverUrl = url) }
    }

    fun saveServerUrl() {
        val normalized = tokenStore.setServerBaseUrl(_uiState.value.serverUrl)
        discoverySettingsStore.recordDiscoveredUrl(normalized)
        _uiState.update { it.copy(serverUrl = normalized, snackbarMessage = "Server URL updated") }
        loadRemoteSettings()
    }

    fun onAutoDiscoveryChanged(enabled: Boolean) {
        _uiState.update { it.copy(autoDiscoveryEnabled = enabled) }
        discoverySettingsStore.setAutoDiscoveryEnabled(enabled)
        if (enabled) {
            discoverNow()
        }
    }

    fun onTailscaleHostnameChanged(host: String) {
        _uiState.update { it.copy(tailscaleHostname = host) }
    }

    fun onServerPortChanged(port: String) {
        _uiState.update { it.copy(serverPortInput = port.filter { ch -> ch.isDigit() }) }
    }

    fun onTailscaleApiKeyChanged(key: String) {
        _uiState.update { it.copy(tailscaleApiKeyInput = key) }
    }

    fun saveDiscoverySettings() {
        persistDiscoveryConfig()
        _uiState.update { it.copy(snackbarMessage = "Discovery settings saved") }
    }

    fun discoverNow() {
        persistDiscoveryConfig()
        viewModelScope.launch {
            serverDiscoveryManager.discoverBestServer(updateActiveUrl = true)
                .onSuccess { server ->
                    _uiState.update {
                        it.copy(
                            serverUrl = server.url,
                            snackbarMessage = "Connected via ${server.source.label}"
                        )
                    }
                    loadRemoteSettings()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(snackbarMessage = err.message ?: "No Photobooth server discovered")
                    }
                }
        }
    }

    private fun persistDiscoveryConfig() {
        val state = _uiState.value
        val parsedPort = state.serverPortInput.toIntOrNull() ?: DiscoverySettings.DEFAULT_PORT
        discoverySettingsStore.updateDiscoveryConfig(
            autoDiscoveryEnabled = state.autoDiscoveryEnabled,
            tailscaleHostname = state.tailscaleHostname,
            serverPort = parsedPort,
            tailscaleApiKey = state.tailscaleApiKeyInput
        )
    }

    fun setAutoBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            backupSettingsStore.setAutoBackupEnabled(enabled)
            val updated = backupSettingsStore.getSnapshot()
            backupScheduler.syncSchedule(updated)
            if (enabled) {
                backupScheduler.triggerImmediateBackup(updated)
                backupScheduler.triggerImmediateMetadataSync(updated)
            }
        }
    }

    fun setUsbTransferEnabled(enabled: Boolean) {
        viewModelScope.launch {
            backupSettingsStore.setUsbTransferEnabled(enabled)
            val updated = backupSettingsStore.getSnapshot()
            backupScheduler.syncSchedule(updated)
            if (enabled) {
                usbConnectionMonitor.refreshAndTriggerIfConnected(forceTrigger = false)
            }
        }
    }

    fun triggerUsbTransferNow() {
        viewModelScope.launch {
            backupSettingsStore.setSyncPaused(false)
            val updated = backupSettingsStore.getSnapshot()
            backupScheduler.syncSchedule(updated)
            usbConnectionMonitor.refreshAndTriggerIfConnected(forceTrigger = true)
            if (updated.usbTransferEnabled) {
                backupScheduler.triggerUsbBackup(updated, replaceExisting = true)
                _uiState.update { it.copy(snackbarMessage = "Checking USB connection & starting transfer") }
            }
        }
    }

    fun notifyMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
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

    fun resumeSync() {
        viewModelScope.launch {
            backupSettingsStore.setSyncPaused(false)
            val updated = backupSettingsStore.getSnapshot()
            backupScheduler.syncSchedule(updated)
            backupScheduler.triggerImmediateBackup(updated)
            backupScheduler.triggerImmediateMetadataSync(updated)
            _uiState.update { it.copy(snackbarMessage = "Sync resumed") }
        }
    }

    fun setMirrorFolderAlbums(mirror: Boolean) {
        viewModelScope.launch {
            backupSettingsStore.setMirrorFolderAlbums(mirror)
        }
    }

    fun loadDeviceFolders() {
        viewModelScope.launch {
            val folders = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    mediaStoreScanner.scanCameraRoll(context.contentResolver)
                        .map { it.folderName }
                        .distinct()
                        .sortedBy { it.lowercase() }
                }.getOrDefault(emptyList())
            }
            _uiState.update { it.copy(deviceFolders = folders) }
        }
    }

    fun toggleFolderSync(folderName: String, enabled: Boolean) {
        viewModelScope.launch {
            backupSettingsStore.setFolderSyncEnabled(folderName, enabled)
        }
    }

    fun selectAllFoldersForSync() {
        viewModelScope.launch {
            backupSettingsStore.setExcludedFolderNames(emptySet())
        }
    }

    fun selectCameraOnlyForSync() {
        viewModelScope.launch {
            val all = _uiState.value.deviceFolders
            val excluded = all.filterNot { it.equals("Camera", ignoreCase = true) }.toSet()
            backupSettingsStore.setExcludedFolderNames(excluded)
        }
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch {
            backupSettingsStore.setWifiOnly(wifiOnly)
            val updated = backupSettingsStore.getSnapshot()
            backupScheduler.syncSchedule(updated)
            if (!updated.syncPaused && (updated.autoBackupEnabled || _uiState.value.backupProgress.isRunning)) {
                backupScheduler.triggerImmediateBackup(updated)
            }
        }
    }

    fun setRequiresCharging(requiresCharging: Boolean) {
        viewModelScope.launch {
            backupSettingsStore.setRequiresCharging(requiresCharging)
            val updated = backupSettingsStore.getSnapshot()
            backupScheduler.syncSchedule(updated)
            if (!updated.syncPaused && (updated.autoBackupEnabled || _uiState.value.backupProgress.isRunning)) {
                backupScheduler.triggerImmediateBackup(updated)
            }
        }
    }

    fun setAutoSpamScanAfterBackup(enabled: Boolean) {
        viewModelScope.launch {
            backupSettingsStore.setAutoSpamScanAfterBackup(enabled)
        }
    }

    fun setTargetAlbum(album: AlbumDto) {
        viewModelScope.launch {
            backupSettingsStore.setTargetAlbum(album.id, album.title)
        }
    }

    fun triggerManualBackup() {
        viewModelScope.launch {
            backupSettingsStore.setSyncPaused(false)
            val snapshot = backupSettingsStore.getSnapshot()
            backupScheduler.syncSchedule(snapshot)
            backupScheduler.triggerImmediateBackup(snapshot)
            _uiState.update { it.copy(snackbarMessage = "Original-quality backup queued") }
        }
    }

    fun triggerMetadataSync(forceResyncAll: Boolean = false) {
        viewModelScope.launch {
            if (forceResyncAll) {
                backedUpMediaDao.resetMetadataSyncFlags()
            }
            backupSettingsStore.setSyncPaused(false)
            val snapshot = backupSettingsStore.getSnapshot()
            backupScheduler.triggerImmediateMetadataSync(snapshot)
            _uiState.update { it.copy(snackbarMessage = "Metadata-only sync queued") }
        }
    }

    fun requestCleanUpUploaded() {
        viewModelScope.launch {
            val summary = cleanupManager.findCleanupCandidates()
            when (val result = cleanupManager.prepareCleanup(summary.candidates)) {
                DeleteActionResult.NothingToDelete -> {
                    _uiState.update { it.copy(snackbarMessage = "No uploaded local photos to clean up") }
                }
                is DeleteActionResult.NeedsConfirmation -> {
                    _uiState.update { it.copy(pendingDeletePrompt = result) }
                }
                is DeleteActionResult.Deleted -> {
                    _uiState.update {
                        it.copy(
                            snackbarMessage = "Deleted ${result.deletedCount} photo(s) (${LocalPhotoCleanupManager.formatStorageSize(result.freedBytes)} freed)"
                        )
                    }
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
                it.copy(snackbarMessage = "Cleaned up ${prompt.mediaStoreIds.size} uploaded photo(s) ($freed)$extra")
            }
        }
    }

    fun retryFailedBackups() {
        viewModelScope.launch {
            backedUpMediaDao.clearFailed()
            backupScheduler.triggerImmediateBackup(backupSettingsStore.getSnapshot())
            _uiState.update { it.copy(snackbarMessage = "Retrying failed backups") }
        }
    }

    fun resetBackupHistory() {
        viewModelScope.launch {
            val activeIds = backedUpMediaDao.getActiveUploadIds()
            activeIds.forEach { resumableUploadManager.cancelSession(it) }
            backedUpMediaDao.clearAll()
            _uiState.update { it.copy(snackbarMessage = "Local sync history cleared") }
        }
    }

    fun triggerScan(folder: String = "") {
        viewModelScope.launch {
            memorySettingsRepository.triggerScan(folder)
                .onSuccess { res ->
                    _uiState.update {
                        it.copy(snackbarMessage = if (res.alreadyRunning) "Scan already running" else "Library scan started")
                    }
                    pollScanStatus()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun triggerSpamScan() {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningSpam = true) }
            photoRepository.scanSpam()
                .onSuccess { res ->
                    val s = res.summary
                    val unscannedNote = if (s.unscannedFaces > 0) {
                        " • ${s.unscannedFaces} pending AI/face scan"
                    } else {
                        ""
                    }
                    _uiState.update {
                        it.copy(
                            isScanningSpam = false,
                            spamScanSummary = s,
                            snackbarMessage = "Spam scan: ${s.scanned} checked • ${s.spamCount} spam (${s.newlyFlagged} new)$unscannedNote"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isScanningSpam = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    private fun pollScanStatus() {
        if (scanPollingJob?.isActive == true) return
        scanPollingJob = viewModelScope.launch {
            while (isActive) {
                val job = memorySettingsRepository.getScanStatus().getOrNull() ?: break
                _uiState.update { it.copy(scanJob = job) }
                if (!job.active && job.status != "running" && job.status != "queued") break
                delay(1500L)
            }
        }
    }

    fun updateLibraryFolder(folder: String) {
        viewModelScope.launch {
            memorySettingsRepository.updateLibrarySettings(folder)
                .onSuccess { lib ->
                    _uiState.update {
                        it.copy(librarySettings = lib, snackbarMessage = "Library folder updated")
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun updateLocalAISettings(transform: (AISettingsDto) -> AISettingsDto) {
        _uiState.update { state ->
            val current = state.aiSettings ?: AISettingsDto()
            state.copy(aiSettings = transform(current), aiProbeResult = null)
        }
    }

    fun onAIApiKeyChanged(key: String) {
        _uiState.update { it.copy(aiApiKeyInput = key) }
    }

    fun testAIConnection() {
        val ai = _uiState.value.aiSettings ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingAI = true, aiProbeResult = null) }
            memorySettingsRepository.testAISettings(
                provider = ai.provider,
                baseUrl = ai.baseUrl,
                apiKey = _uiState.value.aiApiKeyInput
            )
                .onSuccess { res ->
                    _uiState.update { it.copy(isTestingAI = false, aiProbeResult = res) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isTestingAI = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun saveAISettings() {
        val ai = _uiState.value.aiSettings ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingAI = true) }
            memorySettingsRepository.updateAISettings(
                UpdateAISettingsRequest(
                    provider = ai.provider,
                    baseUrl = ai.baseUrl,
                    model = ai.model,
                    apiKey = _uiState.value.aiApiKeyInput,
                    fallbackProviders = ai.fallbackProviders,
                    timeoutSeconds = ai.timeoutSeconds,
                    maxTokens = ai.maxTokens,
                    maxTagsLimit = ai.maxTagsLimit
                )
            )
                .onSuccess { resp ->
                    _uiState.update {
                        it.copy(
                            aiSettings = resp.settings,
                            aiProviders = resp.providers,
                            aiApiKeyInput = "",
                            isSavingAI = false,
                            snackbarMessage = "AI inference settings saved"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isSavingAI = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun logout(onLoggedOut: () -> Unit) {
        viewModelScope.launch {
            authRepository.logout()
            onLoggedOut()
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
