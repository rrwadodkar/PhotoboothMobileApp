package com.photobooth.client.worker

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.photobooth.client.data.api.dto.GpsCoordinatesDto
import com.photobooth.client.data.api.dto.UpdatePhotoMetadataRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class ExifMetadataExtractor @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    /**
     * Reads EXIF GPS (lat, lng, alt), RFC3339 capture timestamp, camera/make, dimensions,
     * and aspect_ratio from [uri] using [ContentUriRequestBody.openInputStreamWithFallback],
     * falling back to MediaStore columns when EXIF is absent (such as video files).
     */
    fun extract(uri: Uri): UpdatePhotoMetadataRequest? {
        val exif = runCatching {
            ContentUriRequestBody.openInputStreamWithFallback(context.contentResolver, uri)
                ?.use { ExifInterface(it) }
        }.getOrNull()

        val gps = exif?.latLong
            ?.takeIf { coords -> isValidNonZeroGps(coords[0], coords[1]) }
            ?.let { coords ->
                val alt = exif.getAltitude(Double.NaN).takeIf { it.isFinite() }
                GpsCoordinatesDto(lat = coords[0], lng = coords[1], alt = alt)
            }

        val rawDate = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME)
        val rawOffset = exif?.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_OFFSET_TIME)
        var takenAt = formatExifDateTimeToRfc3339(rawDate, rawOffset)

        val make = exif?.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() }
        val camera = exif?.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() }

        var width = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)?.takeIf { it > 0 }
        var height = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)?.takeIf { it > 0 }

        if (takenAt == null || width == null || height == null) {
            val ms = queryMediaStoreFallback(uri)
            if (takenAt == null) takenAt = ms.takenAtRfc3339
            if (width == null) width = ms.width
            if (height == null) height = ms.height
        }

        val aspectRatio = if (width != null && height != null && height > 0) {
            width.toDouble() / height.toDouble()
        } else {
            null
        }

        if (gps == null && takenAt == null && make == null && camera == null && width == null && height == null) {
            return null
        }

        return UpdatePhotoMetadataRequest(
            gps = gps,
            takenAt = takenAt,
            camera = camera,
            make = make,
            width = width,
            height = height,
            aspectRatio = aspectRatio
        )
    }

    private data class MediaStoreFallback(
        val takenAtRfc3339: String? = null,
        val width: Int? = null,
        val height: Int? = null
    )

    private fun queryMediaStoreFallback(uri: Uri): MediaStoreFallback {
        return runCatching {
            val projection = arrayOf(
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use MediaStoreFallback()
                val dateCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val wCol = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val hCol = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val dateMs = if (dateCol >= 0 && !c.isNull(dateCol)) c.getLong(dateCol) else 0L
                val takenRfc = if (dateMs > 0L) {
                    Instant.ofEpochMilli(dateMs)
                        .atZone(ZoneId.systemDefault())
                        .format(ISO_DATE_FORMATTER)
                } else {
                    null
                }
                val w = if (wCol >= 0 && !c.isNull(wCol)) c.getInt(wCol).takeIf { it > 0 } else null
                val h = if (hCol >= 0 && !c.isNull(hCol)) c.getInt(hCol).takeIf { it > 0 } else null
                MediaStoreFallback(takenRfc, w, h)
            } ?: MediaStoreFallback()
        }.getOrDefault(MediaStoreFallback())
    }

    companion object {
        private val EXIF_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
        private val ISO_DATE_FORMATTER = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        private val LOCAL_ISO_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME

        fun isValidNonZeroGps(lat: Double, lng: Double): Boolean {
            if (!lat.isFinite() || !lng.isFinite()) return false
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return false
            // Android Scoped Storage redacts GPS to (0.0, 0.0) when ACCESS_MEDIA_LOCATION is missing.
            return !(abs(lat) < 1e-6 && abs(lng) < 1e-6)
        }

        fun formatExifDateTimeToIso(rawDate: String?, rawOffset: String? = null): String? {
            val cleanDate = rawDate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val localDateTime = runCatching {
                LocalDateTime.parse(cleanDate, EXIF_DATE_FORMATTER)
            }.getOrNull() ?: return null

            val cleanOffset = rawOffset?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanOffset != null) {
                val zoneOffset = runCatching { ZoneOffset.of(cleanOffset) }.getOrNull()
                if (zoneOffset != null) {
                    return localDateTime.atOffset(zoneOffset).format(ISO_DATE_FORMATTER)
                }
            }
            return localDateTime.format(LOCAL_ISO_FORMATTER)
        }

        fun formatExifDateTimeToRfc3339(
            rawDate: String?,
            rawOffset: String? = null,
            fallbackZone: ZoneId = ZoneId.systemDefault()
        ): String? {
            val cleanDate = rawDate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val localDateTime = runCatching {
                LocalDateTime.parse(cleanDate, EXIF_DATE_FORMATTER)
            }.getOrNull() ?: return null

            val cleanOffset = rawOffset?.trim()?.takeIf { it.isNotEmpty() }
            val offset = cleanOffset?.let { runCatching { ZoneOffset.of(it) }.getOrNull() }
                ?: fallbackZone.rules.getOffset(localDateTime)
            return localDateTime.atOffset(offset).format(ISO_DATE_FORMATTER)
        }
    }
}
