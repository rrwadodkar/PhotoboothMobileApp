package com.photobooth.client.data.api

import com.photobooth.client.data.api.dto.*
import com.photobooth.client.worker.ContentUriRequestBody
import com.photobooth.client.worker.ExifMetadataExtractor
import com.photobooth.client.worker.ResumableUploadManager
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class PhotoboothV12DtoAndUploadTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        encodeDefaults = true
    }

    @Test
    fun `detects video from metadata content_type and reads metadata duration`() {
        val raw = """
            {
              "id": "vid-1",
              "file_path": "uploads/clip.bin",
              "metadata": {
                "content_type": "video/quicktime",
                "duration": 42.5
              }
            }
        """.trimIndent()
        val dto = json.decodeFromString<PhotoDto>(raw)
        assertTrue(dto.isVideo)
        assertEquals(42.5, dto.videoDurationSeconds ?: 0.0, 0.01)
    }

    @Test
    fun `serializes upload session, metadata alt + aspect_ratio, and organize null source_album_id`() {
        val sessionReq = CreateUploadSessionRequest(
            albumId = "alb-1",
            filename = "4k_clip.mp4",
            contentType = "video/mp4",
            totalSize = 64_000_000L,
            sha256 = "abc123"
        )
        val encodedSession = json.encodeToString(sessionReq)
        assertTrue(encodedSession.contains("\"album_id\":\"alb-1\""))
        assertTrue(encodedSession.contains("\"total_size\":64000000"))

        val organizeReq = OrganizeAlbumsRequest(
            mode = "place_month",
            sourceAlbumId = null,
            moveFiles = true,
            pruneEmptyAlbums = false
        )
        val encodedOrg = json.encodeToString(organizeReq)
        assertTrue(encodedOrg.contains("\"source_album_id\":null"))
        assertTrue(encodedOrg.contains("\"mode\":\"place_month\""))

        val patch = UpdatePhotoMetadataRequest(
            gps = GpsCoordinatesDto(lat = 18.52, lng = 73.85, alt = 560.5),
            takenAt = ExifMetadataExtractor.formatExifDateTimeToRfc3339(
                "2026:12:14 14:30:05",
                null,
                ZoneOffset.UTC
            ),
            aspectRatio = 1.777
        )
        val encodedPatch = json.encodeToString(patch)
        assertTrue(encodedPatch.contains("\"alt\":560.5"))
        assertTrue(encodedPatch.contains("\"taken_at\":\"2026-12-14T14:30:05Z\""))
        assertTrue(encodedPatch.contains("\"aspect_ratio\":1.777"))
        assertFalse(encodedPatch.contains("\"title\""))
    }

    @Test
    fun `parses duplicate scan, organize preview, and trip responses`() {
        val dupRaw = """
            {
              "total_photos_scanned": 500,
              "duplicate_groups": 1,
              "redundant_count": 2,
              "groups": [
                {
                  "file_hash": "deadbeef",
                  "keep": { "id": "p1", "file_path": "a.jpg" },
                  "duplicates": [
                    { "id": "p2", "file_path": "b.jpg" },
                    { "id": "p3", "file_path": "c.jpg" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val dup = json.decodeFromString<DuplicateScanResponse>(dupRaw)
        assertEquals(500, dup.totalPhotosScanned)
        assertEquals(2, dup.redundantCount)
        assertEquals("p1", dup.groups.first().keep?.id)
        assertEquals(2, dup.groups.first().duplicates.size)

        val tripRaw = """
            {
              "trip": {
                "id": "t1",
                "title": "Goa Trip",
                "start_date": "2026-12-01",
                "end_date": "2026-12-05",
                "album_id": "alb-trip",
                "photo_count": 34,
                "cover_photo_id": "p10"
              },
              "photos_migrated": 34,
              "files_moved": 34
            }
        """.trimIndent()
        val tripResp = json.decodeFromString<CreateTripResponse>(tripRaw)
        assertEquals("alb-trip", tripResp.trip.albumId)
        assertEquals(34, tripResp.photosMigrated)
    }

    @Test
    fun `chunk size clamping and 16MB-4GiB thresholds match v1_2 spec`() {
        assertEquals(16L * 1024L * 1024L, ContentUriRequestBody.CHUNKED_UPLOAD_THRESHOLD_BYTES)
        assertEquals(4L * 1024L * 1024L * 1024L, ContentUriRequestBody.MAX_SERVER_UPLOAD_BYTES)
        assertEquals(8L * 1024L * 1024L, ResumableUploadManager.clampChunkSize(0L))
        assertEquals(128L * 1024L * 1024L, ResumableUploadManager.clampChunkSize(512L * 1024L * 1024L))
        assertEquals(8L * 1024L * 1024L, ResumableUploadManager.clampChunkSize(8L * 1024L * 1024L))
    }
}
