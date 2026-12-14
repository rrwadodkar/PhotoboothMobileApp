package com.photobooth.client.ui.common

import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.data.api.dto.SpamPhotoIdsRequest
import com.photobooth.client.data.api.dto.SpamScanResponse
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DateGroupingAndSpamScanTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    @Test
    fun parsesSpamScanSummaryAndPhotos() {
        val raw = """
            {
              "summary": {
                "scanned": 10873,
                "spam_count": 4070,
                "newly_flagged": 12,
                "cleared": 0,
                "unscanned_faces": 0
              },
              "photos": [
                {
                  "id": "sp-1",
                  "spam_status": "spam",
                  "spam_reason": "receipt"
                }
              ]
            }
        """.trimIndent()

        val resp = json.decodeFromString<SpamScanResponse>(raw)
        assertEquals(10873, resp.summary.scanned)
        assertEquals(4070, resp.summary.spamCount)
        assertEquals(12, resp.summary.newlyFlagged)
        assertEquals(1, resp.photos.size)
        assertEquals("spam", resp.photos[0].spamStatus)
        assertEquals("receipt", resp.photos[0].spamReasonLabel)

        val trashAllBody = json.encodeToString(SpamPhotoIdsRequest(emptyList()))
        assertTrue(trashAllBody.contains("\"photo_ids\":[]"))
    }

    @Test
    fun groupsTimelineByDayMonthAndYearOnZoomLevels() {
        val p1 = PhotoDto(
            id = "1",
            createdAt = "2026-12-10T10:00:00Z",
            metadata = JsonObject(mapOf("taken_at" to JsonPrimitive("2026-12-10T10:00:00Z")))
        )
        val p2 = PhotoDto(
            id = "2",
            createdAt = "2026-12-02T10:00:00Z",
            metadata = JsonObject(mapOf("taken_at" to JsonPrimitive("2026-12-02T10:00:00Z")))
        )
        val p3 = PhotoDto(
            id = "3",
            createdAt = "2025-08-15T10:00:00Z",
            metadata = JsonObject(mapOf("taken_at" to JsonPrimitive("2025-08-15T10:00:00Z")))
        )
        val photos = listOf(p1, p2, p3)

        val byDay = DateGrouping.groupByDate(photos, TimelineZoomLevel.DAY)
        assertEquals(3, byDay.size)

        val byMonth = DateGrouping.groupByDate(photos, TimelineZoomLevel.MONTH)
        assertEquals(2, byMonth.size)
        assertEquals(2, byMonth[0].photos.size)

        val byYear = DateGrouping.groupByDate(photos, TimelineZoomLevel.YEAR)
        assertEquals(2, byYear.size)
        assertEquals("2026", byYear[0].dateLabel)
        assertEquals("2025", byYear[1].dateLabel)

        assertEquals(TimelineZoomLevel.MONTH, TimelineZoomLevel.DAY.zoomedOut())
        assertEquals(TimelineZoomLevel.YEAR, TimelineZoomLevel.MONTH.zoomedOut())
        assertEquals(TimelineZoomLevel.MONTH, TimelineZoomLevel.YEAR.zoomedIn())
        assertEquals(TimelineZoomLevel.DAY, TimelineZoomLevel.MONTH.zoomedIn())
    }
}
