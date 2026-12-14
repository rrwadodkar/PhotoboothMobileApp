package com.photobooth.client.worker

import com.photobooth.client.data.api.dto.PhotoDto
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumDownloadAndFolderTest {

    @Test
    fun resolvesFolderNamesFromBucketOrRelativePath() {
        assertEquals("Camera", MediaStoreScanner.resolveFolderName("Camera", "DCIM/Camera/"))
        assertEquals("WhatsApp Images", MediaStoreScanner.resolveFolderName(null, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/"))
        assertEquals("Screenshots", MediaStoreScanner.resolveFolderName("  ", "Pictures/Screenshots/"))
        assertEquals("Other", MediaStoreScanner.resolveFolderName(null, null))
    }

    @Test
    fun sanitizesAlbumFolderNamesSafely() {
        assertEquals("Goa Trip 2026", AlbumDownloadWorker.sanitizeAlbumFolderName("Goa Trip 2026"))
        assertEquals("A_B_C_D", AlbumDownloadWorker.sanitizeAlbumFolderName("A/B:C*D"))
        assertEquals("Photobooth Album", AlbumDownloadWorker.sanitizeAlbumFolderName("   ...   "))
    }

    @Test
    fun resolvesDownloadFilenamesFromFilePathTitleOrId() {
        val withPath = PhotoDto(
            id = "p1",
            filePath = "/storage/camera/IMG_2026.HEIC"
        )
        assertEquals("IMG_2026.HEIC", AlbumDownloadWorker.resolveDownloadFileName(withPath, "image/heic"))

        val withTitle = PhotoDto(
            id = "p2",
            filePath = "",
            metadata = JsonObject(mapOf("title" to JsonPrimitive("Sunset Pier")))
        )
        assertEquals("Sunset Pier.png", AlbumDownloadWorker.resolveDownloadFileName(withTitle, "image/png"))

        val withIdOnly = PhotoDto(id = "p3", filePath = "")
        assertEquals("photo_p3.jpg", AlbumDownloadWorker.resolveDownloadFileName(withIdOnly, "image/jpeg"))
    }
}
