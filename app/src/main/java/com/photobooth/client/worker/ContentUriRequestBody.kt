package com.photobooth.client.worker

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Streams raw bytes directly from a [ContentResolver] URI into OkHttp's [BufferedSink]
 * without decoding into a Bitmap or buffering the entire file in memory.
 *
 * Uses [MediaStore.setRequireOriginal] on Android 10+ so EXIF GPS bytes are preserved
 * when ACCESS_MEDIA_LOCATION is granted.
 */
class ContentUriRequestBody(
    private val contentResolver: ContentResolver,
    private val uri: Uri,
    private val mimeType: String? = null,
    private val knownSizeBytes: Long = -1L
) : RequestBody() {

    override fun contentType(): MediaType? {
        val resolved = mimeType?.takeIf { it.isNotBlank() }
            ?: contentResolver.getType(uri)
            ?: "application/octet-stream"
        return resolved.toMediaTypeOrNull()
    }

    override fun contentLength(): Long {
        if (knownSizeBytes > 0L) return knownSizeBytes
        val readUri = resolveOriginalUri(uri)
        return runCatching {
            openAssetFileDescriptorWithFallback(contentResolver, readUri, uri)?.use { afd ->
                if (afd.length >= 0L) afd.length else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    override fun writeTo(sink: BufferedSink) {
        val inputStream = openInputStreamWithFallback(contentResolver, uri)
            ?: throw FileNotFoundException("Cannot open ContentResolver stream for $uri")
        inputStream.source().use { source ->
            sink.writeAll(source)
        }
    }

    companion object {
        private const val TAG = "ContentUriRequestBody"
        const val CHUNKED_UPLOAD_THRESHOLD_BYTES = 16L * 1024L * 1024L
        const val MAX_SERVER_UPLOAD_BYTES = 4L * 1024L * 1024L * 1024L
        const val MAX_SERVER_VIDEO_UPLOAD_BYTES = 4L * 1024L * 1024L * 1024L

        fun maxUploadBytesForMime(@Suppress("UNUSED_PARAMETER") mimeType: String?): Long =
            MAX_SERVER_UPLOAD_BYTES

        fun computeSha256Hex(contentResolver: ContentResolver, uri: Uri): String? {
            val stream = openInputStreamWithFallback(contentResolver, uri) ?: return null
            return runCatching {
                stream.use { input ->
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                    }
                    digest.digest().joinToString("") { "%02x".format(it) }
                }
            }.getOrNull()
        }

        fun resolveOriginalUri(uri: Uri): Uri {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return uri
            if (uri.authority != MediaStore.AUTHORITY) return uri
            return runCatching {
                MediaStore.setRequireOriginal(uri)
            }.getOrElse { uri }
        }

        internal fun openInputStreamWithFallback(
            contentResolver: ContentResolver,
            uri: Uri
        ): InputStream? {
            val originalUri = resolveOriginalUri(uri)
            if (originalUri != uri) {
                try {
                    return contentResolver.openInputStream(originalUri)
                } catch (e: Exception) {
                    if (e is SecurityException ||
                        e is UnsupportedOperationException ||
                        e is IllegalArgumentException
                    ) {
                        Log.w(TAG, "setRequireOriginal stream unavailable for $uri, falling back: ${e.message}")
                    } else {
                        throw e
                    }
                }
            }
            return contentResolver.openInputStream(uri)
        }

        private fun openAssetFileDescriptorWithFallback(
            contentResolver: ContentResolver,
            originalUri: Uri,
            fallbackUri: Uri
        ) = try {
            contentResolver.openAssetFileDescriptor(originalUri, "r")
        } catch (e: Exception) {
            if (originalUri != fallbackUri &&
                (e is SecurityException ||
                    e is UnsupportedOperationException ||
                    e is IllegalArgumentException)
            ) {
                contentResolver.openAssetFileDescriptor(fallbackUri, "r")
            } else {
                throw e
            }
        }

        fun createMultipartPart(
            contentResolver: ContentResolver,
            uri: Uri,
            partName: String = "file",
            fileName: String? = null,
            mimeType: String? = null,
            knownSizeBytes: Long = -1L
        ): MultipartBody.Part {
            val resolvedName = fileName?.takeIf { it.isNotBlank() }
                ?: queryDisplayName(contentResolver, uri)
                ?: "photo_${System.currentTimeMillis()}.jpg"
            val body = ContentUriRequestBody(
                contentResolver = contentResolver,
                uri = uri,
                mimeType = mimeType,
                knownSizeBytes = knownSizeBytes
            )
            return MultipartBody.Part.createFormData(partName, resolvedName, body)
        }

        fun queryDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
            return runCatching {
                contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
            }.getOrNull()
        }

        fun querySizeBytes(contentResolver: ContentResolver, uri: Uri): Long {
            val fromQuery = runCatching {
                contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else -1L
                    } else -1L
                } ?: -1L
            }.getOrDefault(-1L)
            if (fromQuery > 0L) return fromQuery
            val readUri = resolveOriginalUri(uri)
            return runCatching {
                openAssetFileDescriptorWithFallback(contentResolver, readUri, uri)?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
        }
    }
}
