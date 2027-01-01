package com.photobooth.client.ui.albums

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.AlbumDto
import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.data.repository.AlbumRepository
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.MemorySettingsRepository
import com.photobooth.client.data.repository.PhotoRepository
import com.photobooth.client.data.repository.UploadOutcome
import com.photobooth.client.ui.common.PhotoSessionHolder
import com.photobooth.client.ui.memories.ReelFeatureController
import com.photobooth.client.ui.memories.ReelFeatureUiState
import com.photobooth.client.worker.AlbumDownloadWorker
import com.photobooth.client.worker.BackupScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

data class AlbumDownloadStatusUi(
    val isDownloading: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val statusText: String = ""
)

data class AlbumsUiState(
    val albums: List<AlbumDto> = emptyList(),
    val albumCovers: Map<String, String> = emptyMap(),
    val albumCounts: Map<String, Int> = emptyMap(),
    val selectedAlbum: AlbumDto? = null,
    val albumPhotos: List<PhotoDto> = emptyList(),
    val isLoading: Boolean = false,
    val isUploading: Boolean = false,
    val downloadStatus: AlbumDownloadStatusUi? = null,
    val sharedUrlToCopy: String? = null,
    val snackbarMessage: String? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class AlbumsViewModel @Inject constructor(
    private val albumRepository: AlbumRepository,
    private val photoRepository: PhotoRepository,
    private val memoryRepository: MemorySettingsRepository,
    private val photoSessionHolder: PhotoSessionHolder,
    private val backupScheduler: BackupScheduler,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(AlbumsUiState())
    val uiState: StateFlow<AlbumsUiState> = _uiState.asStateFlow()

    val reelController = ReelFeatureController(
        scope = viewModelScope,
        memoryRepository = memoryRepository,
        photoRepository = photoRepository,
        mediaUrlBuilder = mediaUrlBuilder,
        errorParser = errorParser,
        onMessage = { msg -> _uiState.update { it.copy(snackbarMessage = msg) } }
    )
    val reelState: StateFlow<ReelFeatureUiState> = reelController.state

    private var downloadObserverJob: Job? = null
    private var albumPreviewsJob: Job? = null
    private var albumDetailJob: Job? = null

    fun loadAlbums() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            albumRepository.getAlbums()
                .onSuccess { albums ->
                    val validIds = albums.mapTo(HashSet()) { it.id }
                    _uiState.update { state ->
                        state.copy(
                            albums = albums,
                            albumCovers = state.albumCovers.filterKeys { it in validIds },
                            albumCounts = state.albumCounts.filterKeys { it in validIds },
                            isLoading = false
                        )
                    }
                    loadAlbumPreviews(albums)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    private fun loadAlbumPreviews(albums: List<AlbumDto>) {
        albumPreviewsJob?.cancel()
        if (albums.isEmpty()) return
        albumPreviewsJob = viewModelScope.launch {
            val semaphore = Semaphore(4)
            coroutineScope {
                albums.map { album ->
                    async {
                        semaphore.withPermit {
                            photoRepository.listAlbumPhotos(album.id).onSuccess { photos ->
                                _uiState.update { state ->
                                    val updatedCounts = state.albumCounts + (album.id to photos.size)
                                    val updatedCovers = photos.firstOrNull()?.let { first ->
                                        state.albumCovers + (album.id to first.id)
                                    } ?: (state.albumCovers - album.id)
                                    state.copy(
                                        albumCovers = updatedCovers,
                                        albumCounts = updatedCounts
                                    )
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    fun loadAlbumDetail(albumId: String) {
        if (albumId.isBlank()) {
            _uiState.update { it.copy(isLoading = false, errorMessage = "Invalid album ID") }
            return
        }
        observeAlbumDownload(albumId)
        reelController.loadReels()
        albumDetailJob?.cancel()
        albumDetailJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            coroutineScope {
                val albumDeferred = async {
                    _uiState.value.albums.firstOrNull { it.id == albumId }
                        ?: _uiState.value.selectedAlbum?.takeIf { it.id == albumId }
                        ?: albumRepository.getAlbums().getOrNull()?.firstOrNull { it.id == albumId }
                }
                val photosDeferred = async { photoRepository.listAlbumPhotos(albumId) }

                val photosResult = photosDeferred.await()
                val album = albumDeferred.await()

                photosResult
                    .onSuccess { photos ->
                        photoSessionHolder.setPhotos(photos)
                        _uiState.update { state ->
                            val updatedCovers = photos.firstOrNull()?.let { first ->
                                state.albumCovers + (albumId to first.id)
                            } ?: (state.albumCovers - albumId)
                            state.copy(
                                selectedAlbum = album ?: state.selectedAlbum,
                                albumPhotos = photos,
                                albumCounts = state.albumCounts + (albumId to photos.size),
                                albumCovers = updatedCovers,
                                isLoading = false,
                                errorMessage = null
                            )
                        }
                    }
                    .onFailure { err ->
                        _uiState.update { state ->
                            state.copy(
                                selectedAlbum = album ?: state.selectedAlbum,
                                isLoading = false,
                                errorMessage = errorParser.messageFrom(err)
                            )
                        }
                    }
            }
        }
    }

    private fun observeAlbumDownload(albumId: String) {
        downloadObserverJob?.cancel()
        downloadObserverJob = viewModelScope.launch {
            backupScheduler.observeAlbumDownload(albumId).collect { info ->
                if (info == null) {
                    _uiState.update { it.copy(downloadStatus = null) }
                    return@collect
                }
                val data = if (info.state == WorkInfo.State.RUNNING) info.progress else info.outputData
                val total = data.getInt(AlbumDownloadWorker.KEY_TOTAL, 0)
                val completed = data.getInt(AlbumDownloadWorker.KEY_COMPLETED, 0)
                val downloaded = data.getInt(AlbumDownloadWorker.KEY_DOWNLOADED, 0)
                val skipped = data.getInt(AlbumDownloadWorker.KEY_SKIPPED, 0)
                val status = when (info.state) {
                    WorkInfo.State.ENQUEUED -> AlbumDownloadStatusUi(
                        isDownloading = true,
                        statusText = "Waiting for network..."
                    )
                    WorkInfo.State.RUNNING -> AlbumDownloadStatusUi(
                        isDownloading = true,
                        completed = completed,
                        total = total,
                        statusText = if (total > 0) "Downloading $completed / $total..." else "Preparing album download..."
                    )
                    WorkInfo.State.SUCCEEDED -> AlbumDownloadStatusUi(
                        isDownloading = false,
                        completed = total,
                        total = total,
                        statusText = "Saved $downloaded photo(s)" + if (skipped > 0) " ($skipped already on device)" else ""
                    )
                    WorkInfo.State.FAILED -> AlbumDownloadStatusUi(
                        isDownloading = false,
                        statusText = info.outputData.getString(AlbumDownloadWorker.KEY_ERROR) ?: "Album download failed"
                    )
                    else -> null
                }
                _uiState.update { it.copy(downloadStatus = status) }
            }
        }
    }

    fun downloadAlbum(albumId: String, albumTitle: String) {
        backupScheduler.enqueueAlbumDownload(albumId, albumTitle)
        observeAlbumDownload(albumId)
        val folder = AlbumDownloadWorker.sanitizeAlbumFolderName(albumTitle)
        _uiState.update {
            it.copy(snackbarMessage = "Downloading '$albumTitle' to Pictures/Photobooth/$folder")
        }
    }

    fun createAlbum(title: String, description: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            albumRepository.createAlbum(title, description)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Album created") }
                    loadAlbums()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun renameAlbum(albumId: String, title: String, description: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            albumRepository.updateAlbum(albumId, title, description)
                .onSuccess { updated ->
                    _uiState.update { state ->
                        state.copy(
                            selectedAlbum = if (state.selectedAlbum?.id == albumId) updated else state.selectedAlbum,
                            snackbarMessage = "Album updated"
                        )
                    }
                    loadAlbums()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun deleteAlbum(albumId: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            albumRepository.deleteAlbum(albumId)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Album deleted") }
                    loadAlbums()
                    onDeleted()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun createAndCopyShareLink(albumId: String) {
        viewModelScope.launch {
            albumRepository.createShareUrl(albumId)
                .onSuccess { shareUrl ->
                    _uiState.update {
                        it.copy(
                            sharedUrlToCopy = shareUrl,
                            snackbarMessage = "Share link copied to clipboard"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun revokeShareLink(albumId: String) {
        viewModelScope.launch {
            albumRepository.revokeShare(albumId)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Share link revoked") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun uploadPhotosToAlbum(albumId: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isUploading = true) }
            var uploaded = 0
            var deduped = 0
            var failed = 0
            for (uri in uris) {
                photoRepository.uploadPhotoFromUri(albumId, uri)
                    .onSuccess { outcome ->
                        when (outcome) {
                            is UploadOutcome.Uploaded -> uploaded++
                            is UploadOutcome.Deduplicated -> deduped++
                        }
                    }
                    .onFailure { failed++ }
            }
            val msg = buildString {
                append("Uploaded $uploaded")
                if (deduped > 0) append(", $deduped deduplicated")
                if (failed > 0) append(", $failed failed")
            }
            _uiState.update { it.copy(isUploading = false, snackbarMessage = msg) }
            loadAlbumDetail(albumId)
        }
    }

    fun openPhotoInViewer(photoId: String): Int {
        val current = _uiState.value.albumPhotos
        photoSessionHolder.setPhotos(current)
        return current.indexOfFirst { it.id == photoId }.coerceAtLeast(0)
    }

    fun openCreateAlbumReel(albumId: String) {
        val state = _uiState.value
        val title = state.selectedAlbum?.title ?: "Album"
        reelController.openCreateReelSheet(
            sourceType = "album",
            sourceId = albumId,
            sourceTitle = title,
            initialPhotos = state.albumPhotos,
            albumIdForPicker = albumId
        )
    }

    fun consumeSharedUrl() {
        _uiState.update { it.copy(sharedUrlToCopy = null) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
