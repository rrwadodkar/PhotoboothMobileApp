package com.photobooth.client.ui.common

import com.photobooth.client.data.api.dto.PhotoDto
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TimelineZoomLevel(
    val label: String,
    val tileMinSizeDp: Int
) {
    DAY("Day", 140),
    MONTH("Month", 100),
    YEAR("Year", 68);

    fun zoomedIn(): TimelineZoomLevel = when (this) {
        YEAR -> MONTH
        MONTH -> DAY
        DAY -> DAY
    }

    fun zoomedOut(): TimelineZoomLevel = when (this) {
        DAY -> MONTH
        MONTH -> YEAR
        YEAR -> YEAR
    }
}

data class PhotoDateGroup(
    val dateLabel: String,
    val photos: List<PhotoDto>
)

object DateGrouping {
    private val dayHeaderFormatter = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())
    private val monthHeaderFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
    private val yearHeaderFormatter = DateTimeFormatter.ofPattern("yyyy", Locale.getDefault())
    private val detailFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy • h:mm a", Locale.getDefault())

    fun parseInstant(iso: String?): Instant? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso) }
            .recoverCatching { OffsetDateTime.parse(iso).toInstant() }
            .getOrNull()
    }

    fun formatDetailTimestamp(iso: String?): String {
        val instant = parseInstant(iso) ?: return iso.orEmpty()
        return instant.atZone(ZoneId.systemDefault()).format(detailFormatter)
    }

    fun groupByDate(
        photos: List<PhotoDto>,
        zoomLevel: TimelineZoomLevel = TimelineZoomLevel.DAY
    ): List<PhotoDateGroup> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)

        val sorted = photos.sortedByDescending {
            parseInstant(it.displayTimestamp)?.toEpochMilli() ?: 0L
        }

        val grouped = LinkedHashMap<String, MutableList<PhotoDto>>()
        for (photo in sorted) {
            val instant = parseInstant(photo.displayTimestamp)
            val label = if (instant == null) {
                "Undated"
            } else {
                val date = instant.atZone(zone).toLocalDate()
                when (zoomLevel) {
                    TimelineZoomLevel.DAY -> when (date) {
                        today -> "Today"
                        yesterday -> "Yesterday"
                        else -> date.format(dayHeaderFormatter)
                    }
                    TimelineZoomLevel.MONTH -> date.format(monthHeaderFormatter)
                    TimelineZoomLevel.YEAR -> date.format(yearHeaderFormatter)
                }
            }
            grouped.getOrPut(label) { mutableListOf() }.add(photo)
        }
        return grouped.entries.map { PhotoDateGroup(it.key, it.value) }
    }
}
