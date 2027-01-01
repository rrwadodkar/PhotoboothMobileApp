package com.photobooth.client.worker

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.CreateUploadSessionRequest
import com.photobooth.client.data.api.dto.DuplicatePhotoResponse
import com.photobooth.client.data.api.dto.UploadSessionResponse
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.UploadOutcome
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

class UploadAuthExpiredException : IOException("Session expired")
class NonRetryableUploadException(val httpCode: Int, message: String) : IOException(message)
class RetryableUploadException(message: String) : IOException(message)

/**
 * Streams a single byte range `[offsetBytes, offsetBytes + lengthBytes)` from a [ContentResolver] URI
 * without buffering large chunks in heap memory.
 */
class ContentUriSliceRequestBody(
    private val contentResolver: ContentResolver,
    private val uri: Uri,
    private val mimeType: String?,
    private val offsetBytes: Long,
    private val lengthBytes: Long
) : RequestBody() {

    override fun contentType(): MediaType? {
        val resolved = mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        return resolved.toMediaTypeOrNull()
    }

    override fun contentLength(): Long = lengthBytes

    override fun writeTo(sink: BufferedSink) {
        val stream = ContentUriRequestBody.openInputStreamWithFallback(contentResolver, uri)
            ?: throw FileNotFoundException("Cannot open ContentResolver stream for $uri")
        stream.use { input ->
            var remainingSkip = offsetBytes
            while (remainingSkip > 0L) {
                val skipped = input.skip(remainingSkip)
                if (skipped > 0L) {
                    remainingSkip -= skipped
                } else {
                    if (input.read() < 0) {
                        throw EOFException("Unexpected EOF while skipping to byte $offsetBytes")
                    }
                    remainingSkip--
                }
            }

            val buffer = ByteArray(64 * 1024)
            var remainingRead = lengthBytes
            while (remainingRead > 0L) {
                val toRead = minOf(buffer.size.toLong(), remainingRead).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read < 0) {
                    throw EOFException("Unexpected EOF after reading ${lengthBytes - remainingRead} / $lengthBytes bytes")
                }
                if (read > 0) {
                    sink.write(buffer, 0, read)
                    remainingRead -= read
                }
            }
        }
    }
}

/**
 * Handles both standard multipart uploads (<= 16 MB) and resumable chunked upload sessions (> 16 MB)
 * against the Photobooth v1.2 upload API.
 */
@Singleton
class ResumableUploadManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val apiService: ApiService,
    private val errorParser: ApiErrorParser,
    private val json: Json
) {
    suspend fun uploadMedia(
        albumId: String,
        uri: Uri,
        displayName: String,
        mimeType: String,
        knownSizeBytes: Long,
        existingUploadId: String? = null,
        precomputedSha256: String? = null,
        onSessionCreated: suspend (String) -> Unit = {},
        onProgress: suspend (uploadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): UploadOutcome {
        val resolver = context.contentResolver
        val sizeBytes = if (knownSizeBytes > 0L) {
            knownSizeBytes
        } else {
            ContentUriRequestBody.querySizeBytes(resolver, uri)
        }
        val maxAllowed = ContentUriRequestBody.maxUploadBytesForMime(mimeType)
        if (sizeBytes > maxAllowed) {
            throw NonRetryableUploadException(413, "Exceeds 4 GB server upload limit")
        }

        val sha256 = precomputedSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: ContentUriRequestBody.computeSha256Hex(resolver, uri)

        if (sizeBytes <= 0L || sizeBytes <= ContentUriRequestBody.CHUNKED_UPLOAD_THRESHOLD_BYTES) {
            onProgress(0L, sizeBytes.coerceAtLeast(1L))
            val part = ContentUriRequestBody.createMultipartPart(
                contentResolver = resolver,
                uri = uri,
                partName = "file",
                fileName = displayName,
                mimeType = mimeType,
                knownSizeBytes = sizeBytes
            )
            val response = apiService.uploadPhoto(albumId, part, sha256 = sha256)
            return when {
                response.isSuccessful -> {
                    onProgress(sizeBytes.coerceAtLeast(1L), sizeBytes.coerceAtLeast(1L))
                    UploadOutcome.Uploaded(response.body()?.id.orEmpty())
                }
                response.code() == 409 -> {
                    val errJson = response.errorBody()?.string().orEmpty()
                    val dup = parseDuplicateResponse(errJson)
                    UploadOutcome.Deduplicated(dup?.existingPhotoId, dup?.existingAlbumId)
                }
                response.code() == 401 -> throw UploadAuthExpiredException()
                response.code() == 413 || response.code() == 415 ->
                    throw NonRetryableUploadException(response.code(), "HTTP ${response.code()}")
                else -> throw RetryableUploadException("HTTP ${response.code()}: ${errorParser.messageFrom(response)}")
            }
        }

        // Large file (> 16 MB): resumable chunked session
        var session = existingUploadId?.takeIf { it.isNotBlank() }?.let { id ->
            val resumeResp = runCatching { apiService.getUploadSession(id) }.getOrNull()
            when {
                resumeResp == null -> null
                resumeResp.isSuccessful -> resumeResp.body()
                resumeResp.code() == 401 -> throw UploadAuthExpiredException()
                else -> null
            }
        }

        if (session == null || session.uploadId.isBlank()) {
            currentCoroutineContext().ensureActive()
            val resolvedSha256 = sha256
                ?: throw NonRetryableUploadException(400, "Failed to compute SHA-256 checksum")
            val createResp = apiService.createUploadSession(
                CreateUploadSessionRequest(
                    albumId = albumId,
                    filename = displayName,
                    contentType = mimeType.ifBlank { "application/octet-stream" },
                    totalSize = sizeBytes,
                    sha256 = resolvedSha256
                )
            )
            when {
                createResp.isSuccessful -> {
                    session = createResp.body()
                        ?: throw RetryableUploadException("Empty upload session response")
                    onSessionCreated(session.uploadId)
                }
                createResp.code() == 409 -> {
                    val errJson = createResp.errorBody()?.string().orEmpty()
                    val dup = parseDuplicateResponse(errJson)
                    return UploadOutcome.Deduplicated(dup?.existingPhotoId, dup?.existingAlbumId)
                }
                createResp.code() == 401 -> throw UploadAuthExpiredException()
                createResp.code() == 413 || createResp.code() == 415 ->
                    throw NonRetryableUploadException(createResp.code(), "HTTP ${createResp.code()}")
                else -> throw RetryableUploadException("HTTP ${createResp.code()}: ${errorParser.messageFrom(createResp)}")
            }
        }

        val uploadId = session.uploadId
        val chunkSize = clampChunkSize(session.chunkSize)
        var offset = session.uploadedBytes.coerceIn(0L, sizeBytes)
        var conflictSeekAttempts = 0

        while (offset < sizeBytes) {
            currentCoroutineContext().ensureActive()
            onProgress(offset, sizeBytes)

            val chunkLen = minOf(chunkSize, sizeBytes - offset)
            val sliceBody = ContentUriSliceRequestBody(
                contentResolver = resolver,
                uri = uri,
                mimeType = mimeType,
                offsetBytes = offset,
                lengthBytes = chunkLen
            )
            val patchResp = apiService.uploadSessionChunk(
                uploadId = uploadId,
                offset = offset,
                uploadOffset = offset,
                chunk = sliceBody
            )

            when {
                patchResp.isSuccessful -> {
                    conflictSeekAttempts = 0
                    val nextOffset = patchResp.body()?.uploadedBytes ?: (offset + chunkLen)
                    offset = maxOf(offset + chunkLen, nextOffset).coerceAtMost(sizeBytes)
                    onProgress(offset, sizeBytes)
                }
                patchResp.code() == 409 -> {
                    conflictSeekAttempts++
                    if (conflictSeekAttempts > MAX_CONFLICT_SEEKS) {
                        throw RetryableUploadException("Repeated offset conflicts on upload $uploadId")
                    }
                    val errJson = patchResp.errorBody()?.string().orEmpty()
                    val serverOffset = parseUploadedBytes(errJson)
                        ?: runCatching { apiService.getUploadSession(uploadId).body()?.uploadedBytes }.getOrNull()
                        ?: throw RetryableUploadException("Offset conflict without server offset")
                    offset = serverOffset.coerceIn(0L, sizeBytes)
                }
                patchResp.code() == 401 -> throw UploadAuthExpiredException()
                patchResp.code() == 404 -> throw RetryableUploadException("Upload session expired on server")
                patchResp.code() == 413 || patchResp.code() == 415 ->
                    throw NonRetryableUploadException(patchResp.code(), "HTTP ${patchResp.code()}")
                else -> throw RetryableUploadException("Chunk error HTTP ${patchResp.code()}: ${errorParser.messageFrom(patchResp)}")
            }
        }

        currentCoroutineContext().ensureActive()
        val completeResp = apiService.completeUploadSession(uploadId)
        return when {
            completeResp.isSuccessful -> UploadOutcome.Uploaded(completeResp.body()?.id.orEmpty())
            completeResp.code() == 409 -> {
                val errJson = completeResp.errorBody()?.string().orEmpty()
                val dup = parseDuplicateResponse(errJson)
                UploadOutcome.Deduplicated(dup?.existingPhotoId, dup?.existingAlbumId)
            }
            completeResp.code() == 401 -> throw UploadAuthExpiredException()
            completeResp.code() == 413 || completeResp.code() == 415 ->
                throw NonRetryableUploadException(completeResp.code(), "HTTP ${completeResp.code()}")
            else -> throw RetryableUploadException("Complete error HTTP ${completeResp.code()}: ${errorParser.messageFrom(completeResp)}")
        }
    }

    suspend fun cancelSession(uploadId: String) {
        if (uploadId.isBlank()) return
        runCatching { apiService.deleteUploadSession(uploadId) }
    }

    private fun parseDuplicateResponse(rawJson: String): DuplicatePhotoResponse? =
        runCatching { json.decodeFromString<DuplicatePhotoResponse>(rawJson) }.getOrNull()

    private fun parseUploadedBytes(rawJson: String): Long? =
        runCatching { json.decodeFromString<UploadSessionResponse>(rawJson).uploadedBytes }.getOrNull()

    companion object {
        const val DEFAULT_CHUNK_SIZE_BYTES = 8L * 1024L * 1024L
        const val MIN_CHUNK_SIZE_BYTES = 256L * 1024L
        const val MAX_CHUNK_SIZE_BYTES = 128L * 1024L * 1024L
        private const val MAX_CONFLICT_SEEKS = 5

        fun clampChunkSize(requested: Long): Long =
            if (requested <= 0L) DEFAULT_CHUNK_SIZE_BYTES
            else requested.coerceIn(MIN_CHUNK_SIZE_BYTES, MAX_CHUNK_SIZE_BYTES)
    }
}
