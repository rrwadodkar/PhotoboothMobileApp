package com.photobooth.client.data.repository

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.*
import com.photobooth.client.data.local.db.BackedUpMediaDao
import com.photobooth.client.data.local.db.BackedUpMediaEntity
import com.photobooth.client.data.local.db.BackupStatus
import com.photobooth.client.worker.ContentUriRequestBody
import com.photobooth.client.worker.ExifMetadataExtractor
import com.photobooth.client.worker.ResumableUploadManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface UploadOutcome {
    data class Uploaded(val photoId: String) : UploadOutcome
    data class Deduplicated(
        val existingPhotoId: String?,
        val existingAlbumId: String? = null
    ) : UploadOutcome
}

@Singleton
class PhotoRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val apiService: ApiService,
    private val backedUpMediaDao: BackedUpMediaDao,
    private val resumableUploadManager: ResumableUploadManager,
    private val exifMetadataExtractor: ExifMetadataExtractor,
    private val errorParser: ApiErrorParser
) {
    suspend fun listAllPhotos(limit: Int? = null, offset: Int? = null): Result<List<PhotoDto>> = runCatching {
        apiService.listAllPhotos(limit, offset)
    }

    suspend fun listAlbumPhotos(
        albumId: String,
        limit: Int? = null,
        offset: Int? = null
    ): Result<List<PhotoDto>> = runCatching {
        apiService.listAlbumPhotos(albumId, limit, offset)
    }

    suspend fun searchPhotos(
        query: String? = null,
        personId: String? = null,
        albumId: String? = null,
        favoritesOnly: Boolean = false
    ): Result<List<PhotoDto>> = runCatching {
        apiService.searchPhotos(
            query = query?.takeIf { it.isNotBlank() },
            personId = personId,
            albumId = albumId,
            favorite = if (favoritesOnly) true else null
        )
    }

    suspend fun uploadPhotoFromUri(albumId: String, uri: Uri): Result<UploadOutcome> = runCatching {
        val resolver = context.contentResolver
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val sizeBytes = ContentUriRequestBody.querySizeBytes(resolver, uri)
        val displayName = ContentUriRequestBody.queryDisplayName(resolver, uri)
            ?: "upload_${System.currentTimeMillis()}"
        val sha256 = ContentUriRequestBody.computeSha256Hex(resolver, uri)
        val outcome = resumableUploadManager.uploadMedia(
            albumId = albumId,
            uri = uri,
            displayName = displayName,
            mimeType = mimeType,
            knownSizeBytes = sizeBytes,
            precomputedSha256 = sha256
        )
        var metadataSynced = false
        if (outcome is UploadOutcome.Uploaded && outcome.photoId.isNotBlank()) {
            val patch = runCatching { exifMetadataExtractor.extract(uri) }.getOrNull()
            metadataSynced = if (patch != null) {
                runCatching { apiService.updatePhotoMetadata(outcome.photoId, patch) }.isSuccess
            } else {
                false
            }
        }
        recordManualMediaStoreUpload(albumId, uri, sizeBytes, sha256, outcome, metadataSynced)
        outcome
    }

    private suspend fun recordManualMediaStoreUpload(
        albumId: String,
        uri: Uri,
        sizeBytes: Long,
        sha256: String?,
        outcome: UploadOutcome,
        metadataSynced: Boolean = false
    ) {
        if (uri.authority != MediaStore.AUTHORITY) return
        val mediaStoreId = runCatching { ContentUris.parseId(uri) }.getOrNull() ?: return
        val remoteId = when (outcome) {
            is UploadOutcome.Uploaded -> outcome.photoId
            is UploadOutcome.Deduplicated -> outcome.existingPhotoId
        }
        val effectiveAlbumId = when (outcome) {
            is UploadOutcome.Uploaded -> albumId
            is UploadOutcome.Deduplicated -> outcome.existingAlbumId?.takeIf { it.isNotBlank() } ?: albumId
        }
        val status = when (outcome) {
            is UploadOutcome.Uploaded -> BackupStatus.UPLOADED
            is UploadOutcome.Deduplicated -> BackupStatus.DEDUPLICATED
        }
        val displayName = ContentUriRequestBody.queryDisplayName(context.contentResolver, uri)
            ?: "IMG_$mediaStoreId.jpg"
        val mimeType = context.contentResolver.getType(uri) ?: "image/jpeg"
        val dateModified = queryDateModified(uri)
        backedUpMediaDao.upsert(
            BackedUpMediaEntity(
                mediaStoreId = mediaStoreId,
                contentUri = uri.toString(),
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = sizeBytes.coerceAtLeast(0L),
                dateModified = dateModified,
                albumId = effectiveAlbumId,
                remotePhotoId = remoteId,
                status = status,
                metadataSynced = metadataSynced,
                sha256 = sha256
            )
        )
    }

    private fun queryDateModified(uri: Uri): Long =
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DATE_MODIFIED),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
                } else 0L
            } ?: 0L
        }.getOrDefault(0L)

    suspend fun toggleFavorite(photoId: String): Result<Boolean> = runCatching {
        apiService.toggleFavorite(photoId).isFavorite
    }

    suspend fun updateMetadata(
        photoId: String,
        title: String?,
        description: String?,
        tags: List<String>?,
        place: String?
    ): Result<PhotoDto> = runCatching {
        apiService.updatePhotoMetadata(
            photoId,
            UpdatePhotoMetadataRequest(
                title = title,
                description = description,
                tags = tags,
                place = place
            )
        )
    }

    suspend fun deletePhoto(photoId: String, permanent: Boolean = false): Result<Unit> = runCatching {
        apiService.deletePhoto(photoId, if (permanent) true else null)
        Unit
    }

    suspend fun restorePhoto(photoId: String): Result<Unit> = runCatching {
        apiService.restorePhoto(photoId)
        Unit
    }

    suspend fun listTrash(): Result<List<PhotoDto>> = runCatching {
        apiService.listTrash()
    }

    suspend fun emptyTrash(): Result<Int> = runCatching {
        apiService.emptyTrash().deleted ?: 0
    }

    suspend fun listSpam(): Result<List<PhotoDto>> = runCatching {
        apiService.getSpamAlbum().photos
    }

    suspend fun scanSpam(): Result<SpamScanResponse> = runCatching {
        apiService.scanSpam()
    }

    suspend fun markNotSpam(photoIds: List<String>): Result<Unit> = runCatching {
        val resp = apiService.markPhotosNotSpam(SpamPhotoIdsRequest(photoIds))
        if (!resp.isSuccessful) {
            error(errorParser.messageFrom(resp))
        }
    }

    suspend fun trashSpam(photoIds: List<String> = emptyList()): Result<Unit> = runCatching {
        val resp = apiService.trashSpamPhotos(SpamPhotoIdsRequest(photoIds))
        if (!resp.isSuccessful) {
            error(errorParser.messageFrom(resp))
        }
    }

    suspend fun scanDuplicates(): Result<DuplicateScanResponse> = runCatching {
        apiService.scanDuplicates()
    }

    suspend fun trashDuplicates(photoIds: List<String> = emptyList()): Result<MessageResponse> = runCatching {
        val resp = apiService.trashDuplicates(DuplicateTrashRequest(photoIds))
        if (!resp.isSuccessful) {
            error(errorParser.messageFrom(resp))
        }
        resp.body() ?: MessageResponse(message = "Duplicates moved to Trash")
    }

    suspend fun batchAction(
        action: String,
        photoIds: List<String>,
        albumId: String? = null
    ): Result<Int> = runCatching {
        apiService.batchPhotos(BatchPhotosRequest(action, photoIds, albumId)).affected
    }

    suspend fun listDetectedFaces(photoId: String): Result<List<DetectedFaceDto>> = runCatching {
        apiService.listDetectedFaces(photoId)
    }

    suspend fun autotagPhoto(photoId: String): Result<AutotagPhotoResponse> = runCatching {
        apiService.autotagPhoto(photoId)
    }

    suspend fun assignDetectedFace(
        photoId: String,
        faceId: String,
        personId: String
    ): Result<PhotoTagDto> = runCatching {
        apiService.assignDetectedFace(photoId, faceId, AssignFaceRequest(personId))
    }

    suspend fun listPhotoTags(photoId: String): Result<List<PhotoTagDto>> = runCatching {
        apiService.listPhotoTags(photoId)
    }

    suspend fun deleteTag(tagId: String): Result<Unit> = runCatching {
        apiService.deleteTag(tagId)
        Unit
    }
}
