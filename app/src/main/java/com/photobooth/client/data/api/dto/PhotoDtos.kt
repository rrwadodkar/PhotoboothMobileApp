package com.photobooth.client.data.api.dto

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class PhotoDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    @SerialName("album_id") val albumId: String? = null,
    @SerialName("file_path") val filePath: String = "",
    @SerialName("file_hash") val fileHash: String? = null,
    val metadata: JsonObject = JsonObject(emptyMap()),
    val status: String = "pending",
    @SerialName("is_favorite") val isFavorite: Boolean = false,
    @SerialName("is_spam") val isSpam: Boolean = false,
    @SerialName("spam_status") val spamStatus: String? = null,
    @SerialName("spam_reason") val spamReason: String? = null,
    @SerialName("media_type") val mediaType: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    val url: String? = null
) {
    val title: String
        get() = metadata.stringValue("title") ?: ""

    val description: String
        get() = metadata.stringValue("description") ?: ""

    val tags: List<String>
        get() = metadata.stringList("tags")

    val place: String
        get() = metadata.stringValue("place")
            ?: metadata.stringValue("location_name")
            ?: metadata.nestedObject("location")?.stringValue("address")
            ?: ""

    val takenAt: String?
        get() = metadata.stringValue("taken_at")

    val displayTimestamp: String
        get() = takenAt?.takeIf { it.isNotBlank() } ?: createdAt

    val camera: String?
        get() = metadata.stringValue("camera")

    val make: String?
        get() = metadata.stringValue("make")

    val width: Int?
        get() = metadata.intValue("width")

    val height: Int?
        get() = metadata.intValue("height")

    val aspectRatio: Float
        get() {
            val ratio = metadata.doubleValue("aspect_ratio")?.toFloat()
            if (ratio != null && ratio in 0.25f..4.0f) return ratio
            val w = width
            val h = height
            if (w != null && h != null && h > 0) {
                return (w.toFloat() / h.toFloat()).coerceIn(0.35f, 3.0f)
            }
            return 1.0f
        }

    val gpsLat: Double?
        get() = metadata.nestedObject("gps")?.doubleValue("lat")
            ?: metadata.nestedObject("location")?.doubleValue("lat")

    val gpsLng: Double?
        get() = metadata.nestedObject("gps")?.doubleValue("lng")
            ?: metadata.nestedObject("location")?.doubleValue("lng")

    val isVideo: Boolean
        get() {
            val mt = mediaType ?: metadata.stringValue("media_type")
            if (mt.equals("video", ignoreCase = true)) return true
            val mime = mimeType ?: metadata.stringValue("content_type") ?: metadata.stringValue("mime_type")
            if (mime != null && mime.startsWith("video/", ignoreCase = true)) return true
            val ext = filePath.substringAfterLast('.', "").lowercase()
            return ext in VIDEO_EXTENSIONS
        }

    val videoDurationSeconds: Double?
        get() = durationSeconds ?: metadata.doubleValue("duration") ?: metadata.doubleValue("duration_seconds")

    val spamReasonLabel: String?
        get() = spamReason?.takeIf { it.isNotBlank() }
            ?: metadata.stringValue("spam_reason")

    companion object {
        private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "mkv", "webm", "3gp", "m4v", "avi")
    }
}

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.intValue(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.doubleValue(key: String): Double? =
    (this[key] as? JsonPrimitive)?.doubleOrNull

private fun JsonObject.nestedObject(key: String): JsonObject? =
    runCatching { this[key]?.jsonObject }.getOrNull()

private fun JsonObject.stringList(key: String): List<String> {
    val array = this[key] as? JsonArray ?: return emptyList()
    return array.mapNotNull { element ->
        runCatching { element.jsonPrimitive.contentOrNull }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }
}

@Serializable
data class UploadPhotoResponse(
    val id: String,
    @SerialName("album_id") val albumId: String? = null,
    @SerialName("file_path") val filePath: String = "",
    @SerialName("created_at") val createdAt: String = "",
    val url: String = ""
)

@Serializable
data class DuplicatePhotoResponse(
    val error: String = "",
    @SerialName("existing_photo_id") val existingPhotoId: String? = null,
    @SerialName("existing_album_id") val existingAlbumId: String? = null,
    @SerialName("already_in_album") val alreadyInAlbum: Boolean = false,
    val url: String? = null
)

@Serializable
data class SyncCheckRequest(
    val hashes: List<String> = emptyList(),
    val filenames: List<String> = emptyList()
)

@Serializable
data class SyncPhotoMatchDto(
    @SerialName("photo_id") val photoId: String = "",
    @SerialName("album_id") val albumId: String = "",
    @SerialName("album_title") val albumTitle: String = "",
    val sha256: String? = null,
    val filename: String? = null,
    @SerialName("file_path") val filePath: String? = null,
    @SerialName("already_in_album") val alreadyInAlbum: Boolean = false
)

@Serializable
data class SyncCheckResponse(
    val checked: Int = 0,
    @SerialName("existing_hashes") val existingHashes: List<String> = emptyList(),
    @SerialName("missing_hashes") val missingHashes: List<String> = emptyList(),
    val matches: Map<String, SyncPhotoMatchDto> = emptyMap(),
    @SerialName("existing_filenames") val existingFilenames: List<String> = emptyList(),
    @SerialName("missing_filenames") val missingFilenames: List<String> = emptyList(),
    @SerialName("filename_matches") val filenameMatches: Map<String, SyncPhotoMatchDto> = emptyMap()
)

@Serializable
data class SyncedHashesResponse(
    val count: Int = 0,
    val hashes: List<String> = emptyList(),
    val photos: List<SyncPhotoMatchDto> = emptyList()
)

// --- Server-Mounted USB Drive / SD Card Import (/api/v1/usb/*) ---

@Serializable
data class UsbSourceDto(
    val name: String = "",
    val source: String = "",
    @SerialName("media_count") val mediaCount: Int = 0,
    @SerialName("total_bytes") val totalBytes: Long = 0L,
    @SerialName("has_dcim") val hasDcim: Boolean = false
)

@Serializable
data class UsbSourcesResponse(
    val mounted: Boolean = false,
    @SerialName("usb_dir") val usbDir: String = "/usb",
    val sources: List<UsbSourceDto> = emptyList()
)

@Serializable
data class UsbFolderSummaryDto(
    @SerialName("album_title") val albumTitle: String = "",
    val total: Int = 0,
    @SerialName("new_count") val newCount: Int = 0,
    @SerialName("new_bytes") val newBytes: Long = 0L
)

@Serializable
data class UsbFilePreviewDto(
    @SerialName("rel_path") val relPath: String = "",
    val filename: String = "",
    @SerialName("album_title") val albumTitle: String = "",
    val size: Long = 0L,
    @SerialName("is_video") val isVideo: Boolean = false,
    val sha256: String = ""
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class UsbScanRequest(
    val source: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("target_album_id") val targetAlbumId: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("album_name") val albumName: String? = null,
    @SerialName("preserve_folders") val preserveFolders: Boolean = true
)

@Serializable
data class UsbScanResponse(
    val source: String = "",
    @SerialName("total_files") val totalFiles: Int = 0,
    @SerialName("already_in_library") val alreadyInLibrary: Int = 0,
    @SerialName("new_files") val newFiles: Int = 0,
    @SerialName("new_bytes") val newBytes: Long = 0L,
    val folders: List<UsbFolderSummaryDto> = emptyList(),
    @SerialName("sample_new") val sampleNew: List<UsbFilePreviewDto> = emptyList()
)

@Serializable
data class UsbImportResponse(
    val source: String = "",
    val imported: Int = 0,
    @SerialName("skipped_duplicates") val skippedDuplicates: Int = 0,
    val failed: Int = 0,
    @SerialName("albums_created") val albumsCreated: Int = 0,
    @SerialName("photo_ids") val photoIds: List<String> = emptyList()
)

@Serializable
data class GpsCoordinatesDto(
    val lat: Double,
    val lng: Double,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val alt: Double? = null
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class UpdatePhotoMetadataRequest(
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val title: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val description: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val tags: List<String>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val place: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val gps: GpsCoordinatesDto? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("taken_at") val takenAt: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val camera: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val make: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val width: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val height: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("aspect_ratio") val aspectRatio: Double? = null
)

@Serializable
data class ToggleFavoriteResponse(
    val id: String,
    @SerialName("is_favorite") val isFavorite: Boolean
)

@Serializable
data class BatchPhotosRequest(
    val action: String,
    @SerialName("photo_ids") val photoIds: List<String>,
    @SerialName("album_id") val albumId: String? = null
)

@Serializable
data class BatchPhotosResponse(
    val action: String,
    val affected: Int
)

@Serializable
data class DetectedFaceDto(
    val id: String,
    @SerialName("photo_id") val photoId: String,
    @SerialName("user_id") val userId: String? = null,
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double,
    val score: Double? = null,
    @SerialName("person_id") val personId: String? = null,
    val person: PersonDto? = null,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class PhotoTagDto(
    val id: String,
    @SerialName("photo_id") val photoId: String,
    @SerialName("person_id") val personId: String,
    @SerialName("user_id") val userId: String? = null,
    val x: Double? = null,
    val y: Double? = null,
    val w: Double? = null,
    val h: Double? = null,
    @SerialName("created_at") val createdAt: String = "",
    val person: PersonDto? = null,
    @SerialName("photo_url") val photoUrl: String? = null
)

@Serializable
data class AddPhotoTagRequest(
    @SerialName("person_id") val personId: String,
    val x: Double? = null,
    val y: Double? = null,
    val w: Double? = null,
    val h: Double? = null
)

@Serializable
data class AssignFaceRequest(
    @SerialName("person_id") val personId: String
)

@Serializable
data class AutotagPhotoResponse(
    @SerialName("faces_detected") val facesDetected: Int = 0,
    @SerialName("auto_tagged") val autoTagged: Int = 0,
    val unidentified: Int = 0
)

@Serializable
data class MessageResponse(
    val message: String? = null,
    val status: String? = null,
    val deleted: Int? = null
)

@Serializable
data class SpamScanSummaryDto(
    val scanned: Int = 0,
    @SerialName("spam_count") val spamCount: Int = 0,
    @SerialName("newly_flagged") val newlyFlagged: Int = 0,
    val cleared: Int = 0,
    @SerialName("unscanned_faces") val unscannedFaces: Int = 0
)

@Serializable
data class SpamScanResponse(
    val summary: SpamScanSummaryDto = SpamScanSummaryDto(),
    val photos: List<PhotoDto> = emptyList()
)

@Serializable
data class SpamAlbumResponse(
    val album: AlbumDto? = null,
    val photos: List<PhotoDto> = emptyList()
)

@Serializable
data class SpamPhotoIdsRequest(
    @SerialName("photo_ids") val photoIds: List<String> = emptyList()
)

// --- Resumable Chunked Upload Sessions ---

@Serializable
data class CreateUploadSessionRequest(
    @SerialName("album_id") val albumId: String,
    val filename: String,
    @SerialName("content_type") val contentType: String,
    @SerialName("total_size") val totalSize: Long,
    val sha256: String
)

@Serializable
data class UploadSessionResponse(
    @SerialName("upload_id") val uploadId: String = "",
    @SerialName("chunk_size") val chunkSize: Long = 8L * 1024L * 1024L,
    @SerialName("uploaded_bytes") val uploadedBytes: Long = 0L
)

// --- Duplicate Scan & Trash ---

@Serializable
data class DuplicateGroupDto(
    @SerialName("file_hash") val fileHash: String = "",
    val keep: PhotoDto? = null,
    val duplicates: List<PhotoDto> = emptyList()
)

@Serializable
data class DuplicateScanResponse(
    @SerialName("total_photos_scanned") val totalPhotosScanned: Int = 0,
    @SerialName("duplicate_groups") val duplicateGroups: Int = 0,
    @SerialName("redundant_count") val redundantCount: Int = 0,
    val groups: List<DuplicateGroupDto> = emptyList()
)

@Serializable
data class DuplicateTrashRequest(
    @SerialName("photo_ids") val photoIds: List<String> = emptyList()
)

// --- Auto-Organize Albums ---

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class OrganizeAlbumsRequest(
    val mode: String,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    @SerialName("source_album_id") val sourceAlbumId: String? = null,
    @SerialName("move_files") val moveFiles: Boolean = true,
    @SerialName("prune_empty_albums") val pruneEmptyAlbums: Boolean = false
)

@Serializable
data class OrganizeAlbumPlanDto(
    val title: String = "",
    val created: Boolean = false,
    @SerialName("migrated_count") val migratedCount: Int = 0
)

@Serializable
data class OrganizeResponse(
    @SerialName("albums_created") val albumsCreated: Int = 0,
    val albums: List<OrganizeAlbumPlanDto> = emptyList(),
    @SerialName("photos_migrated") val photosMigrated: Int = 0,
    @SerialName("files_moved") val filesMoved: Int = 0,
    val skipped: Int = 0
)

// --- Trips ---

@Serializable
data class TripDto(
    val id: String,
    val title: String = "",
    @SerialName("start_date") val startDate: String = "",
    @SerialName("end_date") val endDate: String = "",
    @SerialName("album_id") val albumId: String = "",
    @SerialName("photo_count") val photoCount: Int = 0,
    @SerialName("cover_photo_id") val coverPhotoId: String? = null
)

@Serializable
data class TripPreviewRequest(
    val title: String = "",
    @SerialName("start_date") val startDate: String,
    @SerialName("end_date") val endDate: String
)

@Serializable
data class TripPreviewResponse(
    @SerialName("matching_count") val matchingCount: Int = 0,
    val title: String? = null
)

@Serializable
data class CreateTripRequest(
    val title: String = "",
    @SerialName("start_date") val startDate: String,
    @SerialName("end_date") val endDate: String,
    @SerialName("move_files") val moveFiles: Boolean = true
)

@Serializable
data class CreateTripResponse(
    val trip: TripDto,
    val album: AlbumDto? = null,
    @SerialName("photos_migrated") val photosMigrated: Int = 0,
    @SerialName("files_moved") val filesMoved: Int = 0
)

@Serializable
data class TripSyncResponse(
    @SerialName("photos_migrated") val photosMigrated: Int = 0,
    @SerialName("files_moved") val filesMoved: Int = 0,
    val trip: TripDto? = null
)
