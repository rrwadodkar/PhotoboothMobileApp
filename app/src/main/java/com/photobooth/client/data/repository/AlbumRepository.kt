package com.photobooth.client.data.repository

import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AlbumRepository @Inject constructor(
    private val apiService: ApiService,
    private val mediaUrlBuilder: MediaUrlBuilder
) {
    suspend fun getAlbums(): Result<List<AlbumDto>> = runCatching {
        apiService.getAlbums()
    }

    suspend fun createAlbum(title: String, description: String = ""): Result<AlbumDto> = runCatching {
        apiService.createAlbum(CreateAlbumRequest(title.trim(), description.trim()))
    }

    suspend fun updateAlbum(albumId: String, title: String?, description: String?): Result<AlbumDto> =
        runCatching {
            apiService.updateAlbum(
                albumId,
                UpdateAlbumRequest(
                    title = title?.trim(),
                    description = description?.trim()
                )
            )
        }

    suspend fun deleteAlbum(albumId: String): Result<Unit> = runCatching {
        apiService.deleteAlbum(albumId)
        Unit
    }

    suspend fun createShareUrl(albumId: String): Result<String> = runCatching {
        val share = apiService.createAlbumShare(albumId)
        mediaUrlBuilder.publicShareUrl(share.token)
    }

    suspend fun revokeShare(albumId: String): Result<Unit> = runCatching {
        apiService.revokeAlbumShare(albumId)
        Unit
    }

    suspend fun previewOrganizeAlbums(
        mode: String,
        sourceAlbumId: String?,
        moveFiles: Boolean,
        pruneEmptyAlbums: Boolean
    ): Result<OrganizeResponse> = runCatching {
        apiService.previewOrganizeAlbums(
            OrganizeAlbumsRequest(
                mode = mode,
                sourceAlbumId = sourceAlbumId?.takeIf { it.isNotBlank() },
                moveFiles = moveFiles,
                pruneEmptyAlbums = pruneEmptyAlbums
            )
        )
    }

    suspend fun organizeAlbums(
        mode: String,
        sourceAlbumId: String?,
        moveFiles: Boolean,
        pruneEmptyAlbums: Boolean
    ): Result<OrganizeResponse> = runCatching {
        apiService.organizeAlbums(
            OrganizeAlbumsRequest(
                mode = mode,
                sourceAlbumId = sourceAlbumId?.takeIf { it.isNotBlank() },
                moveFiles = moveFiles,
                pruneEmptyAlbums = pruneEmptyAlbums
            )
        )
    }

    suspend fun listTrips(): Result<List<TripDto>> = runCatching {
        apiService.listTrips()
    }

    suspend fun previewTrip(title: String, startDate: String, endDate: String): Result<TripPreviewResponse> =
        runCatching {
            apiService.previewTrip(
                TripPreviewRequest(
                    title = title.trim(),
                    startDate = startDate.trim(),
                    endDate = endDate.trim()
                )
            )
        }

    suspend fun createTrip(
        title: String,
        startDate: String,
        endDate: String,
        moveFiles: Boolean = true
    ): Result<CreateTripResponse> = runCatching {
        apiService.createTrip(
            CreateTripRequest(
                title = title.trim(),
                startDate = startDate.trim(),
                endDate = endDate.trim(),
                moveFiles = moveFiles
            )
        )
    }

    suspend fun syncTrip(tripId: String): Result<TripSyncResponse> = runCatching {
        apiService.syncTrip(tripId)
    }

    suspend fun deleteTrip(tripId: String, deleteAlbum: Boolean = false): Result<Unit> = runCatching {
        val resp = apiService.deleteTrip(tripId, deleteAlbum)
        if (!resp.isSuccessful) {
            error("Failed to delete trip (HTTP ${resp.code()})")
        }
    }
}
