package com.photobooth.client.ui.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.*
import com.photobooth.client.data.repository.AlbumRepository
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.MemorySettingsRepository
import com.photobooth.client.data.repository.PhotoRepository
import com.photobooth.client.ui.memories.ReelFeatureController
import com.photobooth.client.ui.memories.ReelFeatureUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LibraryToolsUiState(
    // Duplicates
    val duplicateScan: DuplicateScanResponse? = null,
    val isScanningDuplicates: Boolean = false,
    val isTrashingDuplicates: Boolean = false,
    // Auto-Organize
    val albums: List<AlbumDto> = emptyList(),
    val organizeMode: String = "place_month",
    val organizeSourceAlbumId: String? = null,
    val organizeMoveFiles: Boolean = true,
    val organizePruneEmptyAlbums: Boolean = false,
    val organizePreview: OrganizeResponse? = null,
    val isPreviewingOrganize: Boolean = false,
    val isApplyingOrganize: Boolean = false,
    // Trips
    val trips: List<TripDto> = emptyList(),
    val isLoadingTrips: Boolean = false,
    val tripPreview: TripPreviewResponse? = null,
    val isPreviewingTrip: Boolean = false,
    val isCreatingTrip: Boolean = false,
    val syncingTripId: String? = null,
    val snackbarMessage: String? = null
)

@HiltViewModel
class LibraryToolsViewModel @Inject constructor(
    private val photoRepository: PhotoRepository,
    private val albumRepository: AlbumRepository,
    private val memoryRepository: MemorySettingsRepository,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryToolsUiState())
    val uiState: StateFlow<LibraryToolsUiState> = _uiState.asStateFlow()

    val reelController = ReelFeatureController(
        scope = viewModelScope,
        memoryRepository = memoryRepository,
        photoRepository = photoRepository,
        mediaUrlBuilder = mediaUrlBuilder,
        errorParser = errorParser,
        onMessage = { msg -> _uiState.update { it.copy(snackbarMessage = msg) } }
    )
    val reelState: StateFlow<ReelFeatureUiState> = reelController.state

    // --- Duplicate Check ---

    fun scanDuplicates() {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningDuplicates = true) }
            photoRepository.scanDuplicates()
                .onSuccess { res ->
                    _uiState.update {
                        it.copy(
                            isScanningDuplicates = false,
                            duplicateScan = res,
                            snackbarMessage = "Scanned ${res.totalPhotosScanned} photos • ${res.redundantCount} duplicate(s) in ${res.duplicateGroups} group(s)"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isScanningDuplicates = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun trashDuplicates(photoIds: List<String> = emptyList()) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTrashingDuplicates = true) }
            photoRepository.trashDuplicates(photoIds)
                .onSuccess { msg ->
                    _uiState.update {
                        it.copy(
                            isTrashingDuplicates = false,
                            snackbarMessage = msg.message ?: "Duplicate item(s) moved to Trash"
                        )
                    }
                    scanDuplicates()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isTrashingDuplicates = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    // --- Auto-Organize Albums ---

    fun loadAlbumsForOrganize() {
        viewModelScope.launch {
            albumRepository.getAlbums().onSuccess { list ->
                _uiState.update { it.copy(albums = list) }
            }
        }
    }

    fun setOrganizeMode(mode: String) {
        _uiState.update { it.copy(organizeMode = mode, organizePreview = null) }
    }

    fun setOrganizeSourceAlbumId(albumId: String?) {
        _uiState.update { it.copy(organizeSourceAlbumId = albumId, organizePreview = null) }
    }

    fun setOrganizeMoveFiles(moveFiles: Boolean) {
        _uiState.update { it.copy(organizeMoveFiles = moveFiles, organizePreview = null) }
    }

    fun setOrganizePruneEmptyAlbums(prune: Boolean) {
        _uiState.update { it.copy(organizePruneEmptyAlbums = prune, organizePreview = null) }
    }

    fun previewOrganize() {
        val st = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(isPreviewingOrganize = true) }
            albumRepository.previewOrganizeAlbums(
                mode = st.organizeMode,
                sourceAlbumId = st.organizeSourceAlbumId,
                moveFiles = st.organizeMoveFiles,
                pruneEmptyAlbums = st.organizePruneEmptyAlbums
            )
                .onSuccess { preview ->
                    _uiState.update {
                        it.copy(isPreviewingOrganize = false, organizePreview = preview)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isPreviewingOrganize = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun applyOrganize(onCompleted: () -> Unit = {}) {
        val st = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(isApplyingOrganize = true) }
            albumRepository.organizeAlbums(
                mode = st.organizeMode,
                sourceAlbumId = st.organizeSourceAlbumId,
                moveFiles = st.organizeMoveFiles,
                pruneEmptyAlbums = st.organizePruneEmptyAlbums
            )
                .onSuccess { result ->
                    _uiState.update {
                        it.copy(
                            isApplyingOrganize = false,
                            organizePreview = result,
                            snackbarMessage = "Created ${result.albumsCreated} album(s) • migrated ${result.photosMigrated} photo(s)"
                        )
                    }
                    loadAlbumsForOrganize()
                    onCompleted()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isApplyingOrganize = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    // --- Trips ---

    fun loadTrips() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingTrips = true) }
            albumRepository.listTrips()
                .onSuccess { list ->
                    _uiState.update { it.copy(isLoadingTrips = false, trips = list) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoadingTrips = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun clearTripPreview() {
        _uiState.update { it.copy(tripPreview = null) }
    }

    fun previewTrip(title: String, startDate: String, endDate: String) {
        if (startDate.isBlank() || endDate.isBlank()) {
            _uiState.update { it.copy(snackbarMessage = "Enter both start and end dates (YYYY-MM-DD)") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isPreviewingTrip = true) }
            albumRepository.previewTrip(title, startDate, endDate)
                .onSuccess { preview ->
                    _uiState.update { it.copy(isPreviewingTrip = false, tripPreview = preview) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isPreviewingTrip = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun createTrip(
        title: String,
        startDate: String,
        endDate: String,
        moveFiles: Boolean = true,
        onCreatedAlbum: (String) -> Unit
    ) {
        if (startDate.isBlank() || endDate.isBlank()) {
            _uiState.update { it.copy(snackbarMessage = "Enter both start and end dates (YYYY-MM-DD)") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCreatingTrip = true) }
            albumRepository.createTrip(title, startDate, endDate, moveFiles)
                .onSuccess { res ->
                    val albumId = res.album?.id?.takeIf { it.isNotBlank() } ?: res.trip.albumId
                    _uiState.update {
                        it.copy(
                            isCreatingTrip = false,
                            tripPreview = null,
                            snackbarMessage = "Trip created • migrated ${res.photosMigrated} photo(s)"
                        )
                    }
                    loadTrips()
                    if (albumId.isNotBlank()) {
                        onCreatedAlbum(albumId)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isCreatingTrip = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun syncTrip(tripId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(syncingTripId = tripId) }
            albumRepository.syncTrip(tripId)
                .onSuccess { res ->
                    _uiState.update { state ->
                        state.copy(
                            trips = mergeSyncedTrip(state.trips, res.trip),
                            syncingTripId = null,
                            snackbarMessage = "Synced ${res.photosMigrated} new photo(s) into trip album"
                        )
                    }
                    loadTrips()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(syncingTripId = null, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    companion object {
        internal fun mergeSyncedTrip(current: List<TripDto>, synced: TripDto?): List<TripDto> {
            if (synced == null) return current
            return if (current.any { it.id == synced.id }) {
                current.map { if (it.id == synced.id) synced else it }
            } else {
                listOf(synced) + current
            }
        }
    }

    fun openCreateTripReel(trip: TripDto) {
        val label = trip.title.ifBlank { "${trip.startDate} – ${trip.endDate}" }
        reelController.openCreateReelSheet(
            sourceType = "trip",
            sourceId = trip.id,
            sourceTitle = label,
            albumIdForPicker = trip.albumId.takeIf { it.isNotBlank() }
        )
    }

    fun deleteTrip(tripId: String, deleteAlbum: Boolean = false) {
        viewModelScope.launch {
            albumRepository.deleteTrip(tripId, deleteAlbum)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            trips = state.trips.filterNot { it.id == tripId },
                            snackbarMessage = if (deleteAlbum) "Trip and album deleted" else "Trip removed (album & photos kept)"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
