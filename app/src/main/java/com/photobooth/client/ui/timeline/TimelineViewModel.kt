package com.photobooth.client.ui.timeline

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.AlbumDto
import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.data.local.db.BackedUpMediaDao
import com.photobooth.client.data.local.db.BackupStatus
import com.photobooth.client.data.repository.AlbumRepository
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.PhotoRepository
import com.photobooth.client.data.repository.UploadOutcome
import com.photobooth.client.ui.common.DateGrouping
import com.photobooth.client.ui.common.PhotoDateGroup
import com.photobooth.client.ui.common.PhotoSessionHolder
import com.photobooth.client.ui.common.TimelineZoomLevel
import com.photobooth.client.worker.PhotoBackupWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TimelineUiState(
    val photos: List<PhotoDto> = emptyList(),
    val groups: List<PhotoDateGroup> = emptyList(),
    val albums: List<AlbumDto> = emptyList(),
    val searchQuery: String = "",
    val favoritesOnly: Boolean = false,
    val zoomLevel: TimelineZoomLevel = TimelineZoomLevel.DAY,
    val selectedIds: Set<String> = emptySet(),
    val uploadedRemoteIds: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isUploading: Boolean = false,
    val snackbarMessage: String? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class TimelineViewModel @Inject constructor(
    private val photoRepository: PhotoRepository,
    private val albumRepository: AlbumRepository,
    private val backedUpMediaDao: BackedUpMediaDao,
    private val photoSessionHolder: PhotoSessionHolder,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(TimelineUiState())
    val uiState: StateFlow<TimelineUiState> = _uiState.asStateFlow()

    init {
        observeUploadedIds()
        loadTimeline()
    }

    private fun observeUploadedIds() {
        viewModelScope.launch {
            backedUpMediaDao.observeAll().collect { entities ->
                val remoteIds = entities.asSequence()
                    .filter {
                        it.status == BackupStatus.UPLOADED || it.status == BackupStatus.DEDUPLICATED
                    }
                    .mapNotNull { it.remotePhotoId?.takeIf { id -> id.isNotBlank() } }
                    .toSet()
                _uiState.update { it.copy(uploadedRemoteIds = remoteIds) }
            }
        }
    }

    fun loadTimeline(isRefresh: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = !isRefresh && it.photos.isEmpty(),
                    isRefreshing = isRefresh,
                    errorMessage = null
                )
            }
            val query = _uiState.value.searchQuery.trim()
            val favOnly = _uiState.value.favoritesOnly

            val result = if (query.isNotEmpty() || favOnly) {
                photoRepository.searchPhotos(query = query, favoritesOnly = favOnly)
            } else {
                photoRepository.listAllPhotos()
            }

            result
                .onSuccess { list ->
                    val groups = DateGrouping.groupByDate(list, _uiState.value.zoomLevel)
                    val orderedPhotos = groups.flatMap { it.photos }
                    photoSessionHolder.setPhotos(orderedPhotos)
                    _uiState.update {
                        it.copy(
                            photos = orderedPhotos,
                            groups = groups,
                            isLoading = false,
                            isRefreshing = false
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = errorParser.messageFrom(err)
                        )
                    }
                }

            albumRepository.getAlbums().onSuccess { albums ->
                _uiState.update { it.copy(albums = albums) }
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun applySearch() {
        loadTimeline(isRefresh = true)
    }

    fun toggleFavoritesFilter() {
        _uiState.update { it.copy(favoritesOnly = !it.favoritesOnly) }
        loadTimeline(isRefresh = true)
    }

    fun setZoomLevel(level: TimelineZoomLevel) {
        _uiState.update { state ->
            if (state.zoomLevel == level) return@update state
            val newGroups = DateGrouping.groupByDate(state.photos, level)
            state.copy(zoomLevel = level, groups = newGroups)
        }
    }

    fun zoomIn() {
        setZoomLevel(_uiState.value.zoomLevel.zoomedIn())
    }

    fun zoomOut() {
        setZoomLevel(_uiState.value.zoomLevel.zoomedOut())
    }

    fun toggleSelection(photoId: String) {
        _uiState.update { state ->
            val next = state.selectedIds.toMutableSet()
            if (!next.add(photoId)) next.remove(photoId)
            state.copy(selectedIds = next)
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    fun openPhotoInViewer(photoId: String): Int {
        val current = _uiState.value.photos
        photoSessionHolder.setPhotos(current)
        return current.indexOfFirst { it.id == photoId }.coerceAtLeast(0)
    }

    fun batchFavorite(favorite: Boolean) {
        val ids = _uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val action = if (favorite) "favorite" else "unfavorite"
            photoRepository.batchAction(action, ids)
                .onSuccess { affected ->
                    _uiState.update {
                        it.copy(
                            selectedIds = emptySet(),
                            snackbarMessage = "Updated $affected photo(s)"
                        )
                    }
                    loadTimeline(isRefresh = true)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun batchMoveToAlbum(albumId: String) {
        val ids = _uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            photoRepository.batchAction("move", ids, albumId)
                .onSuccess { affected ->
                    _uiState.update {
                        it.copy(
                            selectedIds = emptySet(),
                            snackbarMessage = "Moved $affected photo(s)"
                        )
                    }
                    loadTimeline(isRefresh = true)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun batchTrash() {
        val ids = _uiState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            photoRepository.batchAction("delete", ids)
                .onSuccess { affected ->
                    _uiState.update {
                        it.copy(
                            selectedIds = emptySet(),
                            snackbarMessage = "Moved $affected photo(s) to trash"
                        )
                    }
                    loadTimeline(isRefresh = true)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun uploadPickedPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isUploading = true) }
            val albums = _uiState.value.albums.ifEmpty {
                albumRepository.getAlbums().getOrDefault(emptyList())
            }
            val targetAlbum = albums.firstOrNull {
                it.title.equals(PhotoBackupWorker.DEFAULT_BACKUP_ALBUM, ignoreCase = true)
            } ?: albums.firstOrNull()
                ?: albumRepository.createAlbum(
                    PhotoBackupWorker.DEFAULT_BACKUP_ALBUM,
                    "Uploaded from Android"
                ).getOrNull()

            if (targetAlbum == null) {
                _uiState.update {
                    it.copy(isUploading = false, snackbarMessage = "Create an album first to upload photos")
                }
                return@launch
            }

            var uploaded = 0
            var deduped = 0
            var failed = 0
            for (uri in uris) {
                photoRepository.uploadPhotoFromUri(targetAlbum.id, uri)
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
                if (deduped > 0) append(", $deduped already backed up")
                if (failed > 0) append(", $failed failed")
            }
            _uiState.update { it.copy(isUploading = false, snackbarMessage = msg) }
            loadTimeline(isRefresh = true)
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
