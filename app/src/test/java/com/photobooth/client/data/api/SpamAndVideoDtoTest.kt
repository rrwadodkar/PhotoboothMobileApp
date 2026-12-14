package com.photobooth.client.data.api

import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.ui.common.formatVideoDuration
import com.photobooth.client.worker.ContentUriRequestBody
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpamAndVideoDtoTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    @Test
    fun parsesVideoAndSpamFieldsCorrectly() {
        val raw = """
            {
              "id": "vid-1",
              "file_path": "/library/clip.mp4",
              "media_type": "video",
              "mime_type": "video/mp4",
              "duration_seconds": 65.4,
              "is_spam": true,
              "spam_reason": "screenshot_receipt",
              "status": "completed"
            }
        """.trimIndent()

        val dto = json.decodeFromString<PhotoDto>(raw)
        assertTrue(dto.isVideo)
        assertEquals(65.4, dto.videoDurationSeconds!!, 0.01)
        assertTrue(dto.isSpam)
        assertEquals("screenshot_receipt", dto.spamReasonLabel)
    }

    @Test
    fun detectsVideoByExtensionFallbackAndImagesAreNotVideos() {
        val mov = PhotoDto(id = "v2", filePath = "/media/vacation.MOV")
        assertTrue(mov.isVideo)

        val jpg = PhotoDto(id = "p1", filePath = "/media/IMG_001.jpg", mimeType = "image/jpeg")
        assertFalse(jpg.isVideo)
    }

    @Test
    fun appliesMimeAwareUploadSizeLimitsAndDurationFormatting() {
        assertEquals(
            ContentUriRequestBody.MAX_SERVER_UPLOAD_BYTES,
            ContentUriRequestBody.maxUploadBytesForMime("image/jpeg")
        )
        assertEquals(
            ContentUriRequestBody.MAX_SERVER_VIDEO_UPLOAD_BYTES,
            ContentUriRequestBody.maxUploadBytesForMime("video/mp4")
        )
        assertEquals("0:24", formatVideoDuration(24L))
        assertEquals("1:05:09", formatVideoDuration(3909L))
        assertEquals("Video", formatVideoDuration(0L))
    }
}
