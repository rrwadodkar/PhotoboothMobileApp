package com.photobooth.client.worker

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import javax.inject.Inject
import javax.inject.Singleton

data class LocalMediaItem(
    val mediaStoreId: Long,
    val contentUri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateModified: Long,
    val bucketId: String = MediaStoreScanner.UNKNOWN_BUCKET_ID,
    val folderName: String = MediaStoreScanner.DEFAULT_FOLDER_NAME,
    val relativePath: String? = null,
    val isVideo: Boolean = false,
    val durationMs: Long = 0L
)

@Singleton
class MediaStoreScanner @Inject constructor() {

    fun scanCameraRoll(
        contentResolver: ContentResolver,
        includeVideos: Boolean = true
    ): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        items += queryMediaCollection(
            contentResolver = contentResolver,
            collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            isVideo = false
        )
        if (includeVideos) {
            runCatching {
                items += queryMediaCollection(
                    contentResolver = contentResolver,
                    collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    isVideo = true
                )
            }
        }
        return items.sortedByDescending { it.dateModified }
    }

    private fun queryMediaCollection(
        contentResolver: ContentResolver,
        collectionUri: Uri,
        isVideo: Boolean
    ): List<LocalMediaItem> {
        val items = mutableListOf<LocalMediaItem>()
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.BUCKET_ID)
            add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            }
            if (isVideo) {
                add(MediaStore.Video.VideoColumns.DURATION)
            }
        }.toTypedArray()

        val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        contentResolver.query(
            collectionUri,
            projection,
            null,
            null,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val bucketIdCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
            val bucketNameCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            } else {
                -1
            }
            val durationCol = if (isVideo) {
                cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
            } else {
                -1
            }

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val fallbackName = if (isVideo) "VID_$id.mp4" else "IMG_$id.jpg"
                val fallbackMime = if (isVideo) "video/mp4" else "image/jpeg"
                val name = cursor.getString(nameCol) ?: fallbackName
                val mime = cursor.getString(mimeCol) ?: fallbackMime
                val size = cursor.getLong(sizeCol)
                val dateModified = cursor.getLong(modCol)
                val rawBucketId = if (bucketIdCol >= 0) cursor.getString(bucketIdCol) else null
                val rawBucketName = if (bucketNameCol >= 0) cursor.getString(bucketNameCol) else null
                val rawRelPath = if (relPathCol >= 0) cursor.getString(relPathCol) else null
                val durationMs = if (durationCol >= 0 && !cursor.isNull(durationCol)) {
                    cursor.getLong(durationCol).coerceAtLeast(0L)
                } else {
                    0L
                }
                val folderName = resolveFolderName(rawBucketName, rawRelPath)
                val bucketId = rawBucketId?.takeIf { it.isNotBlank() } ?: folderName.lowercase()
                val uri = ContentUris.withAppendedId(collectionUri, id)
                if (size > 0L) {
                    items += LocalMediaItem(
                        mediaStoreId = id,
                        contentUri = uri,
                        displayName = name,
                        mimeType = mime,
                        sizeBytes = size,
                        dateModified = dateModified,
                        bucketId = bucketId,
                        folderName = folderName,
                        relativePath = rawRelPath,
                        isVideo = isVideo,
                        durationMs = durationMs
                    )
                }
            }
        }
        return items
    }

    companion object {
        const val UNKNOWN_BUCKET_ID = "unknown"
        const val DEFAULT_FOLDER_NAME = "Other"

        fun resolveFolderName(bucketDisplayName: String?, relativePath: String?): String {
            val cleanBucket = bucketDisplayName?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanBucket != null) return cleanBucket

            val pathSegment = relativePath
                ?.trim()
                ?.trimEnd('/', '\\')
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            return pathSegment ?: DEFAULT_FOLDER_NAME
        }
    }
}
