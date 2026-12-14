package com.photobooth.client.data.api

import com.photobooth.client.data.api.dto.PhotoDto
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoDtoTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    @Test
    fun parsesMetadataFieldsAccurately() {
        val raw = """
            {
              "id": "abc-123",
              "album_id": "alb-1",
              "file_path": "/data/storage/a.jpg",
              "status": "completed",
              "is_favorite": true,
              "created_at": "2026-12-10T10:00:00Z",
              "metadata": {
                "title": "Sunset Pier",
                "description": "Golden hour by the water",
                "tags": ["sunset", "ocean", "pier"],
                "place": "Santa Monica",
                "camera": "Pixel 9 Pro",
                "make": "Google",
                "width": 4000,
                "height": 3000,
                "aspect_ratio": 1.3333,
                "taken_at": "2026-12-09T17:30:00Z",
                "gps": { "lat": 34.0092, "lng": -118.4976 }
              }
            }
        """.trimIndent()

        val photo = json.decodeFromString<PhotoDto>(raw)
        assertEquals("Sunset Pier", photo.title)
        assertEquals("Golden hour by the water", photo.description)
        assertEquals(listOf("sunset", "ocean", "pier"), photo.tags)
        assertEquals("Santa Monica", photo.place)
        assertEquals("Pixel 9 Pro", photo.camera)
        assertEquals("Google", photo.make)
        assertEquals(4000, photo.width)
        assertEquals(3000, photo.height)
        assertEquals(1.3333f, photo.aspectRatio, 0.001f)
        assertEquals(34.0092, photo.gpsLat!!, 0.0001)
        assertEquals(-118.4976, photo.gpsLng!!, 0.0001)
    }
}
