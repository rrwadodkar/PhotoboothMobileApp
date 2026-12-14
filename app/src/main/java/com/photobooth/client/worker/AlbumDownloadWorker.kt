package com.photobooth.client.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.data.local.db.BackedUpMediaDao
import com.photobooth.client.data.local.db.BackedUpMediaEntity
import com.photobooth.client.data.local.db.BackupStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.sink
import java.io.File
import java.io.IOException

@HiltWorker
class AlbumDownloadWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val apiService: ApiService,
    private val okHttpClient: OkHttpClient,
    private val mediaUrlBuilder: MediaUrlBuilder,
    private val tokenStore: TokenStore,
    private val backedUpMediaDao: BackedUpMediaDao,
    private val serverDiscoveryManager: ServerDiscoveryManager
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val albumId = inputData.getString(KEY_ALBUM_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure(workDataOf(KEY_ERROR to "Missing album ID"))
        val albumTitle = inputData.getString(KEY_ALBUM_TITLE)?.takeIf { it.isNotBlank() }
            ?: "Album"

        if (tokenStore.getSessionToken().isNullOrBlank()) {
            return Result.failure(workDataOf(KEY_ERROR to "Not signed in"))
        }

        ensureNotificationChannel()
        runCatching {
            setForeground(createForegroundInfo("Preparing $albumTitle...", 0, 0))
        }

        serverDiscoveryManager.ensureReachableServer()

        val photos = try {
            apiService.listAlbumPhotos(albumId)
        } catch (e: IOException) {
            return if (runAttemptCount < 3) Result.retry()
            else Result.failure(workDataOf(KEY_ERROR to (e.localizedMessage ?: "Network error")))
        } catch (e: Exception) {
            return Result.failure(workDataOf(KEY_ERROR to (e.localizedMessage ?: "Failed to load album")))
        }

        if (photos.isEmpty()) {
            return Result.success(
                workDataOf(
                    KEY_ALBUM_ID to albumId,
                    KEY_TOTAL to 0,
                    KEY_COMPLETED to 0,
                    KEY_DOWNLOADED to 0,
                    KEY_SKIPPED to 0,
                    KEY_FAILED to 0
                )
            )
        }

        val safeFolder = sanitizeAlbumFolderName(albumTitle)
        var downloadedCount = 0
        var skippedCount = 0
        var failedCount = 0
        var transientFailure = false

        photos.forEachIndexed { index, photo ->
            if (isStopped) return Result.retry()

            setProgress(
                workDataOf(
                    KEY_ALBUM_ID to albumId,
                    KEY_TOTAL to photos.size,
                    KEY_COMPLETED to index,
                    KEY_DOWNLOADED to downloadedCount,
                    KEY_SKIPPED to skippedCount,
                    KEY_CURRENT_FILE to (photo.title.ifBlank { photo.id })
                )
            )
            runCatching {
                setForeground(
                    createForegroundInfo(
                        "Downloading $albumTitle (${index + 1}/${photos.size})",
                        index + 1,
                        photos.size
                    )
                )
            }

            try {
                val request = Request.Builder()
                    .url(mediaUrlBuilder.photoFullUrl(photo.id))
                    .get()
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        if (response.code in 500..599) transientFailure = true
                        failedCount++
                        return@use
                    }
                    val body = response.body ?: run {
                        failedCount++
                        return@use
                    }
                    val contentType = response.header("Content-Type")
                        ?.substringBefore(';')
                        ?.trim()
                        ?.takeIf {
                            it.startsWith("image/", ignoreCase = true) ||
                                it.startsWith("video/", ignoreCase = true)
                        }
                        ?: if (photo.isVideo) "video/mp4" else "image/jpeg"
                    val isVideo = photo.isVideo || contentType.startsWith("video/", ignoreCase = true)
                    val fileName = resolveDownloadFileName(photo, contentType)

                    if (alreadyExistsInAlbumFolder(safeFolder, fileName, isVideo)) {
                        skippedCount++
                        return@use
                    }

                    val saved = saveStreamToGallery(
                        safeFolder = safeFolder,
                        fileName = fileName,
                        mimeType = contentType,
                        isVideo = isVideo,
                        writeTo = { out ->
                            out.sink().use { sink ->
                                body.source().use { source ->
                                    source.readAll(sink)
                                }
                            }
                        }
                    )

                    if (saved != null) {
                        downloadedCount++
                        backedUpMediaDao.upsert(
                            BackedUpMediaEntity(
                                mediaStoreId = saved.mediaStoreId,
                                contentUri = saved.contentUri.toString(),
                                displayName = fileName,
                                mimeType = contentType,
                                sizeBytes = saved.sizeBytes,
                                dateModified = System.currentTimeMillis() / 1000L,
                                albumId = albumId,
                                remotePhotoId = photo.id,
                                status = BackupStatus.DEDUPLICATED,
                                metadataSynced = true
                            )
                        )
                    } else {
                        failedCount++
                    }
                }
            } catch (_: IOException) {
                failedCount++
                transientFailure = true
            } catch (_: Exception) {
                failedCount++
            }
        }

        val output = workDataOf(
            KEY_ALBUM_ID to albumId,
            KEY_TOTAL to photos.size,
            KEY_COMPLETED to photos.size,
            KEY_DOWNLOADED to downloadedCount,
            KEY_SKIPPED to skippedCount,
            KEY_FAILED to failedCount
        )

        return if (transientFailure && downloadedCount == 0 && runAttemptCount < 3) {
            Result.retry()
        } else {
            Result.success(output)
        }
    }

    private data class SavedMediaRecord(
        val mediaStoreId: Long,
        val contentUri: Uri,
        val sizeBytes: Long
    )

    private fun alreadyExistsInAlbumFolder(
        safeFolder: String,
        fileName: String,
        isVideo: Boolean
    ): Boolean {
        val baseDir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = "$baseDir/Photobooth/$safeFolder/"
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
            appContext.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                arrayOf(relPath, fileName),
                null
            )?.use { cursor -> cursor.moveToFirst() } == true
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(baseDir),
                "Photobooth/$safeFolder"
            )
            File(dir, fileName).exists()
        }
    }

    private fun saveStreamToGallery(
        safeFolder: String,
        fileName: String,
        mimeType: String,
        isVideo: Boolean,
        writeTo: (java.io.OutputStream) -> Unit
    ): SavedMediaRecord? {
        val resolver = appContext.contentResolver
        val baseDir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = "$baseDir/Photobooth/$safeFolder"
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val insertedUri = resolver.insert(collection, values)
                ?: return null
            return try {
                resolver.openOutputStream(insertedUri)?.use(writeTo)
                    ?: throw IOException("Unable to open MediaStore OutputStream")
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(insertedUri, doneValues, null, null)
                val size = ContentUriRequestBody.querySizeBytes(resolver, insertedUri).coerceAtLeast(0L)
                val id = ContentUris.parseId(insertedUri)
                SavedMediaRecord(mediaStoreId = id, contentUri = insertedUri, sizeBytes = size)
            } catch (e: Exception) {
                runCatching { resolver.delete(insertedUri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(baseDir),
                "Photobooth/$safeFolder"
            )
            if (!dir.exists() && !dir.mkdirs()) return null
            val outFile = File(dir, fileName)
            outFile.outputStream().use(writeTo)
            MediaScannerConnection.scanFile(appContext, arrayOf(outFile.absolutePath), arrayOf(mimeType), null)
            return SavedMediaRecord(
                mediaStoreId = -outFile.absolutePath.hashCode().toLong(),
                contentUri = Uri.fromFile(outFile),
                sizeBytes = outFile.length()
            )
        }
    }

    private fun ensureNotificationChannel() {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Photobooth Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Album download progress"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun createForegroundInfo(text: String, progress: Int, max: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Photobooth Album Download")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (max > 0) setProgress(max, progress, false) else setProgress(0, 0, true)
            }
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "photobooth_download_channel"
        const val NOTIFICATION_ID = 4103

        const val KEY_ALBUM_ID = "album_id"
        const val KEY_ALBUM_TITLE = "album_title"
        const val KEY_TOTAL = "total"
        const val KEY_COMPLETED = "completed"
        const val KEY_DOWNLOADED = "downloaded"
        const val KEY_SKIPPED = "skipped"
        const val KEY_FAILED = "failed"
        const val KEY_CURRENT_FILE = "current_file"
        const val KEY_ERROR = "error"

        fun sanitizeAlbumFolderName(albumTitle: String): String {
            val cleaned = albumTitle
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('.')
            return cleaned.ifBlank { "Photobooth Album" }
        }

        fun resolveDownloadFileName(photo: PhotoDto, mimeType: String?): String {
            val rawBase = photo.filePath
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .trim()
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            if (rawBase.isNotBlank() && rawBase.contains('.')) {
                return rawBase
            }
            val baseName = rawBase.ifBlank {
                photo.title.trim()
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    .ifBlank { if (photo.isVideo) "video_${photo.id}" else "photo_${photo.id}" }
            }
            val ext = when (mimeType?.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/heic" -> "heic"
                "image/heif" -> "heif"
                "image/gif" -> "gif"
                "video/mp4" -> "mp4"
                "video/quicktime" -> "mov"
                "video/webm" -> "webm"
                "video/x-matroska" -> "mkv"
                "video/3gpp" -> "3gp"
                else -> if (photo.isVideo || mimeType?.startsWith("video/", ignoreCase = true) == true) "mp4" else "jpg"
            }
            return "$baseName.$ext"
        }
    }
}
