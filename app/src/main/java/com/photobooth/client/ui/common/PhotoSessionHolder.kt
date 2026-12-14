package com.photobooth.client.ui.common

import com.photobooth.client.data.api.dto.PhotoDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared in-memory photo list holder so any grid (Timeline, Album, Person, Family, Search)
 * can launch the full-screen PhotoViewer pager seamlessly at the tapped index.
 */
@Singleton
class PhotoSessionHolder @Inject constructor() {
    private val _photos = MutableStateFlow<List<PhotoDto>>(emptyList())
    val photos: StateFlow<List<PhotoDto>> = _photos.asStateFlow()

    fun setPhotos(list: List<PhotoDto>) {
        _photos.value = list
    }

    fun updatePhoto(updated: PhotoDto) {
        _photos.value = _photos.value.map { if (it.id == updated.id) updated else it }
    }

    fun updateFavorite(photoId: String, isFavorite: Boolean) {
        _photos.value = _photos.value.map {
            if (it.id == photoId) it.copy(isFavorite = isFavorite) else it
        }
    }

    fun removePhoto(photoId: String) {
        _photos.value = _photos.value.filterNot { it.id == photoId }
    }
}
