package com.photobooth.client.ui.tags

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.PhotoRepository
import com.photobooth.client.ui.common.PhotoSessionHolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TagBucket(
    val tag: String,
    val count: Int,
    val coverPhotoId: String
)

data class PlaceBucket(
    val place: String,
    val count: Int,
    val coverPhotoId: String,
    val lat: Double? = null,
    val lng: Double? = null
)

data class TagsPlacesUiState(
    val tags: List<TagBucket> = emptyList(),
    val places: List<PlaceBucket> = emptyList(),
    val activeFilterTitle: String? = null,
    val filteredPhotos: List<PhotoDto> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

@HiltViewModel
class TagsPlacesViewModel @Inject constructor(
    private val photoRepository: PhotoRepository,
    private val photoSessionHolder: PhotoSessionHolder,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(TagsPlacesUiState())
    val uiState: StateFlow<TagsPlacesUiState> = _uiState.asStateFlow()

    private var allPhotosCache: List<PhotoDto> = emptyList()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            photoRepository.listAllPhotos()
                .onSuccess { photos ->
                    allPhotosCache = photos
                    val tagMap = LinkedHashMap<String, MutableList<PhotoDto>>()
                    val placeMap = LinkedHashMap<String, MutableList<PhotoDto>>()

                    for (p in photos) {
                        for (t in p.tags) {
                            tagMap.getOrPut(t.lowercase()) { mutableListOf() }.add(p)
                        }
                        val placeName = p.place.ifBlank {
                            val lat = p.gpsLat
                            val lng = p.gpsLng
                            if (lat != null && lng != null) {
                                String.format("%.3f, %.3f", lat, lng)
                            } else ""
                        }
                        if (placeName.isNotBlank()) {
                            placeMap.getOrPut(placeName) { mutableListOf() }.add(p)
                        }
                    }

                    val tagBuckets = tagMap.entries
                        .sortedByDescending { it.value.size }
                        .map { TagBucket(it.key, it.value.size, it.value.first().id) }

                    val placeBuckets = placeMap.entries
                        .sortedByDescending { it.value.size }
                        .map { entry ->
                            val first = entry.value.first()
                            PlaceBucket(
                                place = entry.key,
                                count = entry.value.size,
                                coverPhotoId = first.id,
                                lat = first.gpsLat,
                                lng = first.gpsLng
                            )
                        }

                    _uiState.update {
                        it.copy(tags = tagBuckets, places = placeBuckets, isLoading = false)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun selectTag(tag: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, activeFilterTitle = "#$tag") }
            photoRepository.searchPhotos(query = tag)
                .onSuccess { results ->
                    val fallback = if (results.isEmpty()) {
                        allPhotosCache.filter { p -> p.tags.any { it.equals(tag, ignoreCase = true) } }
                    } else results
                    photoSessionHolder.setPhotos(fallback)
                    _uiState.update { it.copy(filteredPhotos = fallback, isLoading = false) }
                }
                .onFailure {
                    val local = allPhotosCache.filter { p -> p.tags.any { it.equals(tag, ignoreCase = true) } }
                    photoSessionHolder.setPhotos(local)
                    _uiState.update { it.copy(filteredPhotos = local, isLoading = false) }
                }
        }
    }

    fun selectPlace(place: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, activeFilterTitle = place) }
            photoRepository.searchPhotos(query = place)
                .onSuccess { results ->
                    val merged = if (results.isEmpty()) {
                        allPhotosCache.filter {
                            it.place.equals(place, ignoreCase = true) ||
                                (it.gpsLat != null && it.gpsLng != null &&
                                    String.format("%.3f, %.3f", it.gpsLat, it.gpsLng) == place)
                        }
                    } else results
                    photoSessionHolder.setPhotos(merged)
                    _uiState.update { it.copy(filteredPhotos = merged, isLoading = false) }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoading = false) }
                }
        }
    }

    fun clearFilter() {
        _uiState.update { it.copy(activeFilterTitle = null, filteredPhotos = emptyList()) }
    }

    fun openPhotoInViewer(photoId: String): Int {
        val current = _uiState.value.filteredPhotos
        photoSessionHolder.setPhotos(current)
        return current.indexOfFirst { it.id == photoId }.coerceAtLeast(0)
    }
}
