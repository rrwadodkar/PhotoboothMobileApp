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
import com.photobooth.client.data.repository.PhotoRepository
import com.photobooth.client.data.repository.UploadOutcome
import com.photobooth.client.ui.common.PhotoSessionHolder
import com.photobooth.client.worker.AlbumDownloadWorker
import com.photobooth.client.worker.BackupScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    private val photoSessionHolder: PhotoSessionHolder,
    private val backupScheduler: BackupScheduler,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(AlbumsUiState())
    val uiState: StateFlow<AlbumsUiState> = _uiState.asStateFlow()

    private var downloadObserverJob: Job? = null

    init {
        loadAlbums()
    }

    fun loadAlbums() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            albumRepository.getAlbums()
                .onSuccess { albums ->
                    _uiState.update { it.copy(albums = albums, isLoading = false) }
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
        viewModelScope.launch {
            val covers = mutableMapOf<String, String>()
            val counts = mutableMapOf<String, Int>()
            for (album in albums) {
                photoRepository.listAlbumPhotos(album.id).onSuccess { photos ->
                    counts[album.id] = photos.size
                    photos.firstOrNull()?.let { covers[album.id] = it.id }
                }
            }
            _uiState.update { it.copy(albumCovers = covers, albumCounts = counts) }
        }
    }

    fun loadAlbumDetail(albumId: String) {
        observeAlbumDownload(albumId)
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val album = _uiState.value.albums.firstOrNull { it.id == albumId }
                ?: albumRepository.getAlbums().getOrNull()?.firstOrNull { it.id == albumId }

            photoRepository.listAlbumPhotos(albumId)
                .onSuccess { photos ->
                    photoSessionHolder.setPhotos(photos)
                    _uiState.update {
                        it.copy(
                            selectedAlbum = album,
                            albumPhotos = photos,
                            isLoading = false
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = errorParser.messageFrom(err))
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

    fun consumeSharedUrl() {
        _uiState.update { it.copy(sharedUrlToCopy = null) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
