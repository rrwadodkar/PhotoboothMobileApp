package com.photobooth.client.ui.usb

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.*
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.data.local.DiscoverySettingsStore
import com.photobooth.client.data.repository.AlbumRepository
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.UploadOutcome
import com.photobooth.client.worker.*
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class MissingUsbUploadItem(
    val file: SafMediaFile,
    val sha256: String
)

data class DeviceUsbPreScanSummary(
    val totalFiles: Int,
    val alreadyInAlbumsCount: Int,
    val newFiles: List<MissingUsbUploadItem>,
    val newBytes: Long,
    val folderSummaries: List<UsbFolderSummaryDto>
) {
    val newFilesCount: Int get() = newFiles.size
}

data class DeviceTransferProgress(
    val completed: Int,
    val total: Int,
    val uploaded: Int,
    val deduplicated: Int,
    val failed: Int,
    val currentFileName: String,
    val currentFileUploadedBytes: Long,
    val currentFileTotalBytes: Long
)

data class DeviceTransferResult(
    val uploaded: Int,
    val deduplicated: Int,
    val failed: Int,
    val albumsCreated: Int
)

data class UsbTransferUiState(
    val usbConnectionState: UsbConnectionState = UsbConnectionState(),
    val serverPort: Int = 3000,
    val libraryHashesCount: Int? = null,
    val albums: List<AlbumDto> = emptyList(),
    val preserveFolders: Boolean = true,
    val selectedTargetAlbumId: String? = null,

    // Tab 1: Device / SAF USB Folder Transfer
    val pickedFolderName: String? = null,
    val isScanningDeviceFolder: Boolean = false,
    val hashCompleted: Int = 0,
    val hashTotal: Int = 0,
    val currentScanFileName: String? = null,
    val devicePreScanSummary: DeviceUsbPreScanSummary? = null,
    val isTransferringDeviceFiles: Boolean = false,
    val transferProgress: DeviceTransferProgress? = null,
    val lastDeviceTransferResult: DeviceTransferResult? = null,

    // Tab 2: Server-Mounted USB Drive / SD Card Import (/api/v1/usb/*)
    val isLoadingServerSources: Boolean = false,
    val serverUsbMounted: Boolean = false,
    val serverUsbDir: String = "/usb",
    val serverSources: List<UsbSourceDto> = emptyList(),
    val selectedServerSource: String? = null,
    val isScanningServerSource: Boolean = false,
    val isImportingServerSource: Boolean = false,
    val serverScanResult: UsbScanResponse? = null,
    val serverImportResult: UsbImportResponse? = null,

    val snackbarMessage: String? = null
)

@HiltViewModel
class UsbTransferViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val apiService: ApiService,
    private val albumRepository: AlbumRepository,
    private val safUsbFolderScanner: SafUsbFolderScanner,
    private val resumableUploadManager: ResumableUploadManager,
    private val exifMetadataExtractor: ExifMetadataExtractor,
    private val usbConnectionMonitor: UsbConnectionMonitor,
    private val serverDiscoveryManager: ServerDiscoveryManager,
    private val discoverySettingsStore: DiscoverySettingsStore,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        UsbTransferUiState(serverPort = discoverySettingsStore.getSnapshot().serverPort)
    )
    val uiState: StateFlow<UsbTransferUiState> = _uiState.asStateFlow()

    private var lastTreeUri: Uri? = null
    private var deviceTransferJob: Job? = null
    private var activeSessionId: String? = null

    init {
        viewModelScope.launch {
            usbConnectionMonitor.state.collect { usb ->
                _uiState.update { it.copy(usbConnectionState = usb) }
            }
        }
        viewModelScope.launch {
            discoverySettingsStore.settingsFlow.collect { disc ->
                _uiState.update { it.copy(serverPort = disc.serverPort) }
            }
        }
        refreshOverview()
    }

    fun refreshOverview() {
        usbConnectionMonitor.refreshAndTriggerIfConnected(forceTrigger = false)
        loadAlbums()
        loadSyncedHashesCount()
        loadServerUsbSources()
    }

    fun loadAlbums() {
        viewModelScope.launch {
            albumRepository.getAlbums().onSuccess { list ->
                _uiState.update { state ->
                    val fallbackId = state.selectedTargetAlbumId
                        ?.takeIf { id -> list.any { it.id == id } }
                        ?: list.firstOrNull()?.id
                    state.copy(albums = list, selectedTargetAlbumId = fallbackId)
                }
            }
        }
    }

    fun loadSyncedHashesCount() {
        viewModelScope.launch {
            runCatching { apiService.listSyncedHashes() }.onSuccess { resp ->
                if (resp.isSuccessful) {
                    val count = resp.body()?.count
                    _uiState.update { it.copy(libraryHashesCount = count) }
                }
            }
        }
    }

    fun setPreserveFolders(preserve: Boolean) {
        _uiState.update { it.copy(preserveFolders = preserve, serverScanResult = null, serverImportResult = null) }
    }

    fun setSelectedTargetAlbum(albumId: String) {
        _uiState.update { it.copy(selectedTargetAlbumId = albumId, serverScanResult = null, serverImportResult = null) }
    }

    fun onFolderPicked(treeUri: Uri) {
        lastTreeUri = treeUri
        preScanDeviceFolder(treeUri)
    }

    fun rescanPickedFolder() {
        val uri = lastTreeUri ?: return
        preScanDeviceFolder(uri)
    }

    private fun preScanDeviceFolder(treeUri: Uri) {
        if (_uiState.value.isScanningDeviceFolder || _uiState.value.isTransferringDeviceFiles) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isScanningDeviceFolder = true,
                    hashCompleted = 0,
                    hashTotal = 0,
                    currentScanFileName = "Scanning directory tree...",
                    devicePreScanSummary = null,
                    lastDeviceTransferResult = null
                )
            }

            try {
                val scan = withContext(Dispatchers.IO) {
                    safUsbFolderScanner.scanTree(context.contentResolver, treeUri)
                }
                _uiState.update {
                    it.copy(
                        pickedFolderName = scan.rootFolderName,
                        hashTotal = scan.files.size,
                        currentScanFileName = if (scan.files.isEmpty()) null else "Computing SHA-256..."
                    )
                }

                if (scan.files.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isScanningDeviceFolder = false,
                            currentScanFileName = null,
                            devicePreScanSummary = DeviceUsbPreScanSummary(
                                totalFiles = 0,
                                alreadyInAlbumsCount = 0,
                                newFiles = emptyList(),
                                newBytes = 0L,
                                folderSummaries = emptyList()
                            ),
                            snackbarMessage = "No supported photos or videos found in ${scan.rootFolderName}"
                        )
                    }
                    return@launch
                }

                val hashedFiles = ArrayList<Pair<SafMediaFile, String>>(scan.files.size)
                var unreadable = 0

                withContext(Dispatchers.IO) {
                    scan.files.forEachIndexed { idx, file ->
                        _uiState.update {
                            it.copy(
                                hashCompleted = idx,
                                currentScanFileName = file.displayName
                            )
                        }
                        val sha256 = ContentUriRequestBody.computeSha256Hex(context.contentResolver, file.uri)
                        if (!sha256.isNullOrBlank()) {
                            hashedFiles += file to sha256.lowercase()
                        } else {
                            unreadable++
                        }
                    }
                }

                _uiState.update {
                    it.copy(
                        hashCompleted = scan.files.size,
                        currentScanFileName = "Checking against library..."
                    )
                }

                val existingSet = HashSet<String>()
                val missingSet = HashSet<String>()
                val matchesByHash = HashMap<String, SyncPhotoMatchDto>()

                hashedFiles.chunked(PRE_SCAN_BATCH_SIZE).forEach { batch ->
                    val batchHashes = batch.map { it.second }.distinct()
                    val batchNames = batch.map { it.first.displayName }.distinct()
                    val resp = apiService.checkSyncStatus(
                        SyncCheckRequest(hashes = batchHashes, filenames = batchNames)
                    )
                    if (!resp.isSuccessful) {
                        error("Sync check failed (HTTP ${resp.code()})")
                    }
                    val body = resp.body() ?: error("Empty sync check response")
                    body.existingHashes.forEach { existingSet += it.trim().lowercase() }
                    body.matches.forEach { (k, v) ->
                        val norm = k.trim().lowercase()
                        matchesByHash[norm] = v
                        if (v.alreadyInAlbum) existingSet += norm
                    }
                    body.missingHashes.forEach { h ->
                        val norm = h.trim().lowercase()
                        if (norm !in existingSet) missingSet += norm
                    }
                }

                val summary = buildPreScanSummary(
                    hashedFiles = hashedFiles,
                    existingSet = existingSet,
                    missingSet = missingSet,
                    matchesByHash = matchesByHash
                )

                _uiState.update {
                    it.copy(
                        isScanningDeviceFolder = false,
                        currentScanFileName = null,
                        devicePreScanSummary = summary,
                        snackbarMessage = if (unreadable > 0) {
                            "Skipped $unreadable unreadable file(s)"
                        } else null
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isScanningDeviceFolder = false,
                        currentScanFileName = null,
                        snackbarMessage = errorParser.messageFrom(e)
                    )
                }
            }
        }
    }

    fun startDeviceTransfer() {
        val summary = _uiState.value.devicePreScanSummary ?: return
        if (summary.newFiles.isEmpty() || _uiState.value.isTransferringDeviceFiles) return

        deviceTransferJob?.cancel()
        deviceTransferJob = viewModelScope.launch {
            val preserve = _uiState.value.preserveFolders
            val fixedAlbumId = _uiState.value.selectedTargetAlbumId
            val albumIdByTitle = _uiState.value.albums.associate { it.title.lowercase() to it.id }.toMutableMap()

            _uiState.update {
                it.copy(
                    isTransferringDeviceFiles = true,
                    lastDeviceTransferResult = null,
                    transferProgress = DeviceTransferProgress(
                        completed = 0,
                        total = summary.newFiles.size,
                        uploaded = 0,
                        deduplicated = 0,
                        failed = 0,
                        currentFileName = summary.newFiles.first().file.displayName,
                        currentFileUploadedBytes = 0L,
                        currentFileTotalBytes = summary.newFiles.first().file.sizeBytes
                    )
                )
            }

            serverDiscoveryManager.ensureReachableServer(preferUsb = true)

            var uploaded = 0
            var deduplicated = 0
            var failed = 0
            var albumsCreated = 0
            val handledHashes = mutableSetOf<String>()

            try {
                var fallbackAlbumId: String? = null
                if (!preserve) {
                    fallbackAlbumId = fixedAlbumId?.takeIf { it.isNotBlank() } ?: run {
                        val existingId = albumIdByTitle[SafUsbFolderScanner.DEFAULT_USB_ALBUM.lowercase()]
                        if (existingId != null) {
                            existingId
                        } else {
                            val created = albumRepository.createAlbum(
                                SafUsbFolderScanner.DEFAULT_USB_ALBUM,
                                "Imported via USB Transfer"
                            ).getOrThrow()
                            albumsCreated++
                            albumIdByTitle[created.title.lowercase()] = created.id
                            created.id
                        }
                    }
                }

                summary.newFiles.forEachIndexed { index, missingItem ->
                    val file = missingItem.file
                    val sha256 = missingItem.sha256

                    if (!handledHashes.add(sha256)) {
                        deduplicated++
                        _uiState.update {
                            it.copy(
                                transferProgress = DeviceTransferProgress(
                                    completed = index + 1,
                                    total = summary.newFiles.size,
                                    uploaded = uploaded,
                                    deduplicated = deduplicated,
                                    failed = failed,
                                    currentFileName = file.displayName,
                                    currentFileUploadedBytes = file.sizeBytes,
                                    currentFileTotalBytes = file.sizeBytes
                                )
                            )
                        }
                        return@forEachIndexed
                    }

                    val targetAlbumId = if (preserve) {
                        val title = file.folderAlbumTitle
                        val key = title.lowercase()
                        albumIdByTitle[key] ?: run {
                            val created = albumRepository.createAlbum(
                                title,
                                "Imported from USB folder"
                            ).getOrNull()
                            if (created != null) {
                                albumsCreated++
                                albumIdByTitle[key] = created.id
                                created.id
                            } else {
                                null
                            }
                        }
                    } else {
                        fallbackAlbumId
                    }

                    if (targetAlbumId.isNullOrBlank()) {
                        failed++
                        return@forEachIndexed
                    }

                    activeSessionId = null
                    try {
                        val outcome = resumableUploadManager.uploadMedia(
                            albumId = targetAlbumId,
                            uri = file.uri,
                            displayName = file.displayName,
                            mimeType = file.mimeType,
                            knownSizeBytes = file.sizeBytes,
                            precomputedSha256 = sha256,
                            onSessionCreated = { sessionId -> activeSessionId = sessionId },
                            onProgress = { sentBytes, totalBytes ->
                                _uiState.update {
                                    it.copy(
                                        transferProgress = DeviceTransferProgress(
                                            completed = index,
                                            total = summary.newFiles.size,
                                            uploaded = uploaded,
                                            deduplicated = deduplicated,
                                            failed = failed,
                                            currentFileName = file.displayName,
                                            currentFileUploadedBytes = sentBytes,
                                            currentFileTotalBytes = totalBytes
                                        )
                                    )
                                }
                            }
                        )
                        activeSessionId = null

                        when (outcome) {
                            is UploadOutcome.Uploaded -> {
                                uploaded++
                                if (outcome.photoId.isNotBlank()) {
                                    val patch = runCatching { exifMetadataExtractor.extract(file.uri) }.getOrNull()
                                    if (patch != null) {
                                        runCatching { apiService.updatePhotoMetadata(outcome.photoId, patch) }
                                    }
                                }
                            }
                            is UploadOutcome.Deduplicated -> {
                                deduplicated++
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed++
                    }

                    _uiState.update {
                        it.copy(
                            transferProgress = DeviceTransferProgress(
                                completed = index + 1,
                                total = summary.newFiles.size,
                                uploaded = uploaded,
                                deduplicated = deduplicated,
                                failed = failed,
                                currentFileName = file.displayName,
                                currentFileUploadedBytes = file.sizeBytes,
                                currentFileTotalBytes = file.sizeBytes
                            )
                        )
                    }
                }

                _uiState.update {
                    it.copy(
                        isTransferringDeviceFiles = false,
                        lastDeviceTransferResult = DeviceTransferResult(
                            uploaded = uploaded,
                            deduplicated = deduplicated,
                            failed = failed,
                            albumsCreated = albumsCreated
                        ),
                        snackbarMessage = "USB Transfer finished: $uploaded uploaded, $deduplicated skipped, $failed failed"
                    )
                }
                loadAlbums()
                loadSyncedHashesCount()
            } catch (_: CancellationException) {
                activeSessionId?.let { id ->
                    viewModelScope.launch { resumableUploadManager.cancelSession(id) }
                }
                activeSessionId = null
                _uiState.update {
                    it.copy(
                        isTransferringDeviceFiles = false,
                        snackbarMessage = "USB transfer cancelled"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isTransferringDeviceFiles = false,
                        snackbarMessage = errorParser.messageFrom(e)
                    )
                }
            }
        }
    }

    fun cancelDeviceTransfer() {
        deviceTransferJob?.cancel()
    }

    // --- Tab 2: Server-Mounted USB Drive / SD Card Import (/api/v1/usb/*) ---

    fun loadServerUsbSources() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingServerSources = true) }
            runCatching { apiService.listUsbSources() }
                .onSuccess { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body() ?: UsbSourcesResponse()
                        _uiState.update { state ->
                            val selected = state.selectedServerSource
                                ?.takeIf { s -> body.sources.any { it.source == s } }
                                ?: body.sources.firstOrNull()?.source
                            state.copy(
                                isLoadingServerSources = false,
                                serverUsbMounted = body.mounted,
                                serverUsbDir = body.usbDir.ifBlank { "/usb" },
                                serverSources = body.sources,
                                selectedServerSource = selected
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoadingServerSources = false,
                                snackbarMessage = errorParser.messageFrom(resp)
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingServerSources = false,
                            snackbarMessage = errorParser.messageFrom(err)
                        )
                    }
                }
        }
    }

    fun selectServerSource(source: String) {
        _uiState.update {
            it.copy(
                selectedServerSource = source,
                serverScanResult = null,
                serverImportResult = null
            )
        }
    }

    fun scanServerUsb() {
        val source = _uiState.value.selectedServerSource ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningServerSource = true, serverImportResult = null) }
            val preserve = _uiState.value.preserveFolders
            val targetAlbumId = if (preserve) null else _uiState.value.selectedTargetAlbumId
            runCatching {
                apiService.scanUsbSource(
                    UsbScanRequest(
                        source = source,
                        targetAlbumId = targetAlbumId,
                        preserveFolders = preserve
                    )
                )
            }
                .onSuccess { resp ->
                    if (resp.isSuccessful) {
                        _uiState.update {
                            it.copy(
                                isScanningServerSource = false,
                                serverScanResult = resp.body()
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isScanningServerSource = false,
                                snackbarMessage = errorParser.messageFrom(resp)
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isScanningServerSource = false,
                            snackbarMessage = errorParser.messageFrom(err)
                        )
                    }
                }
        }
    }

    fun importServerUsb() {
        val source = _uiState.value.selectedServerSource ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingServerSource = true) }
            val preserve = _uiState.value.preserveFolders
            val targetAlbumId = if (preserve) null else _uiState.value.selectedTargetAlbumId
            runCatching {
                apiService.importUsbSource(
                    UsbScanRequest(
                        source = source,
                        targetAlbumId = targetAlbumId,
                        preserveFolders = preserve
                    )
                )
            }
                .onSuccess { resp ->
                    if (resp.isSuccessful) {
                        val res = resp.body()
                        _uiState.update {
                            it.copy(
                                isImportingServerSource = false,
                                serverImportResult = res,
                                snackbarMessage = res?.let { r ->
                                    "Imported ${r.imported} file(s), ${r.skippedDuplicates} skipped"
                                }
                            )
                        }
                        loadAlbums()
                        loadSyncedHashesCount()
                    } else {
                        _uiState.update {
                            it.copy(
                                isImportingServerSource = false,
                                snackbarMessage = errorParser.messageFrom(resp)
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isImportingServerSource = false,
                            snackbarMessage = errorParser.messageFrom(err)
                        )
                    }
                }
        }
    }

    fun notifyMessage(msg: String) {
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    companion object {
        const val PRE_SCAN_BATCH_SIZE = 500

        internal fun buildPreScanSummary(
            hashedFiles: List<Pair<SafMediaFile, String>>,
            existingSet: Set<String>,
            missingSet: Set<String>,
            matchesByHash: Map<String, SyncPhotoMatchDto>
        ): DeviceUsbPreScanSummary {
            var alreadyCount = 0
            val newItems = mutableListOf<MissingUsbUploadItem>()
            var newBytes = 0L

            data class FolderAcc(var total: Int = 0, var newCount: Int = 0, var newBytes: Long = 0L)
            val foldersMap = linkedMapOf<String, FolderAcc>()

            for ((file, sha256) in hashedFiles) {
                val norm = sha256.trim().lowercase()
                val acc = foldersMap.getOrPut(file.folderAlbumTitle) { FolderAcc() }
                acc.total++

                val match = matchesByHash[norm]
                val isExisting = norm in existingSet || match?.alreadyInAlbum == true
                if (isExisting) {
                    alreadyCount++
                } else if (norm in missingSet) {
                    newItems += MissingUsbUploadItem(file = file, sha256 = norm)
                    newBytes += file.sizeBytes
                    acc.newCount++
                    acc.newBytes += file.sizeBytes
                }
            }

            val folderSummaries = foldersMap.entries.map { (title, acc) ->
                UsbFolderSummaryDto(
                    albumTitle = title,
                    total = acc.total,
                    newCount = acc.newCount,
                    newBytes = acc.newBytes
                )
            }

            return DeviceUsbPreScanSummary(
                totalFiles = hashedFiles.size,
                alreadyInAlbumsCount = alreadyCount,
                newFiles = newItems,
                newBytes = newBytes,
                folderSummaries = folderSummaries
            )
        }
    }
}
