package com.photobooth.client.worker

import com.photobooth.client.data.api.dto.GpsCoordinatesDto
import com.photobooth.client.data.api.dto.UpdatePhotoMetadataRequest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExifMetadataExtractorTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        encodeDefaults = true
    }

    @Test
    fun rejectsRedactedZeroGpsAndInvalidCoordinates() {
        assertFalse(ExifMetadataExtractor.isValidNonZeroGps(0.0, 0.0))
        assertFalse(ExifMetadataExtractor.isValidNonZeroGps(Double.NaN, 73.8))
        assertFalse(ExifMetadataExtractor.isValidNonZeroGps(95.0, 73.8))
        assertFalse(ExifMetadataExtractor.isValidNonZeroGps(18.5, 190.0))

        assertTrue(ExifMetadataExtractor.isValidNonZeroGps(18.5204, 73.8567))
        assertTrue(ExifMetadataExtractor.isValidNonZeroGps(-33.8688, 151.2093))
    }

    @Test
    fun formatsExifTimestampsWithAndWithoutOffset() {
        assertEquals(
            "2026-12-14T14:30:05+05:30",
            ExifMetadataExtractor.formatExifDateTimeToIso("2026:12:14 14:30:05", "+05:30")
        )
        assertEquals(
            "2026-12-14T14:30:05",
            ExifMetadataExtractor.formatExifDateTimeToIso("2026:12:14 14:30:05", null)
        )
        assertNull(ExifMetadataExtractor.formatExifDateTimeToIso("   ", "+05:30"))
        assertNull(ExifMetadataExtractor.formatExifDateTimeToIso("not-a-date", null))
    }

    @Test
    fun omitsNullFieldsWhenSerializingExifPatchEvenWithEncodeDefaultsTrue() {
        val exifOnly = UpdatePhotoMetadataRequest(
            gps = GpsCoordinatesDto(lat = 18.5204, lng = 73.8567),
            takenAt = "2026-12-14T14:30:05+05:30",
            camera = "CPH2691",
            make = "OnePlus"
        )
        val encoded = json.encodeToString(exifOnly)
        assertTrue(encoded.contains("\"gps\":{\"lat\":18.5204,\"lng\":73.8567}"))
        assertTrue(encoded.contains("\"taken_at\":\"2026-12-14T14:30:05+05:30\""))
        assertTrue(encoded.contains("\"camera\":\"CPH2691\""))
        assertTrue(encoded.contains("\"make\":\"OnePlus\""))
        assertFalse(encoded.contains("\"title\""))
        assertFalse(encoded.contains("\"description\""))
        assertFalse(encoded.contains("\"tags\""))
        assertFalse(encoded.contains("\"place\""))
    }
}
