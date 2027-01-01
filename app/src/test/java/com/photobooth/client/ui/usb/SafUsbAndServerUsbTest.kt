package com.photobooth.client.ui.usb

import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.UsbScanRequest
import com.photobooth.client.worker.SafUsbFolderScanner
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class SafUsbAndServerUsbTest {

    private lateinit var server: MockWebServer
    private lateinit var apiService: ApiService

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        encodeDefaults = true
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        apiService = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(OkHttpClient())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ApiService::class.java)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun filtersSupportedExtensionsAndResolvesAlbumNamesFromDcimPaths() {
        assertTrue(SafUsbFolderScanner.isSupportedUsbMedia("IMG_001.JPG"))
        assertTrue(SafUsbFolderScanner.isSupportedUsbMedia("clip.mov"))
        assertTrue(SafUsbFolderScanner.isSupportedUsbMedia("drone.mkv"))
        assertFalse(SafUsbFolderScanner.isSupportedUsbMedia("README.txt"))
        assertFalse(SafUsbFolderScanner.isSupportedUsbMedia("thumbnail.thm"))

        assertTrue(SafUsbFolderScanner.isIgnoredUsbFolder(".Trashes"))
        assertTrue(SafUsbFolderScanner.isIgnoredUsbFolder("System Volume Information"))
        assertFalse(SafUsbFolderScanner.isIgnoredUsbFolder("100CANON"))

        assertEquals(
            "100CANON",
            SafUsbFolderScanner.resolveAlbumTitleFromSegments("EOS_DIGITAL", listOf("DCIM", "100CANON"))
        )
        assertEquals(
            "Goa Trip",
            SafUsbFolderScanner.resolveAlbumTitleFromSegments("USB_DRIVE", listOf("DCIM", "Goa Trip"))
        )
        assertEquals(
            "SanDisk_SD",
            SafUsbFolderScanner.resolveAlbumTitleFromSegments("SanDisk_SD", listOf("DCIM"))
        )
    }

    @Test
    fun parsesSyncedHashesAndServerUsbEndpoints() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "count": 2,
                  "hashes": ["aaa111", "bbb222"],
                  "photos": [
                    { "photo_id": "p1", "album_id": "a1", "album_title": "December 2026", "sha256": "aaa111", "already_in_album": true }
                  ]
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "mounted": true,
                  "usb_dir": "/usb",
                  "sources": [
                    { "name": "EOS_SD", "source": "EOS_SD", "media_count": 420, "total_bytes": 2147483648, "has_dcim": true }
                  ]
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "source": "EOS_SD",
                  "total_files": 420,
                  "already_in_library": 400,
                  "new_files": 20,
                  "new_bytes": 104857600,
                  "folders": [
                    { "album_title": "100CANON", "total": 420, "new_count": 20, "new_bytes": 104857600 }
                  ],
                  "sample_new": [
                    { "rel_path": "DCIM/100CANON/IMG_999.JPG", "filename": "IMG_999.JPG", "album_title": "100CANON", "size": 5242880, "is_video": false, "sha256": "zzz999" }
                  ]
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "source": "EOS_SD",
                  "imported": 20,
                  "skipped_duplicates": 400,
                  "failed": 0,
                  "albums_created": 1,
                  "photo_ids": ["new-1", "new-2"]
                }
                """.trimIndent()
            )
        )

        val hashesResp = apiService.listSyncedHashes().body()!!
        assertEquals(2, hashesResp.count)
        assertEquals("December 2026", hashesResp.photos.first().albumTitle)

        val sourcesResp = apiService.listUsbSources().body()!!
        assertTrue(sourcesResp.mounted)
        assertEquals(1, sourcesResp.sources.size)
        assertTrue(sourcesResp.sources.first().hasDcim)

        val scanResp = apiService.scanUsbSource(
            UsbScanRequest(source = "EOS_SD", preserveFolders = true)
        ).body()!!
        assertEquals(420, scanResp.totalFiles)
        assertEquals(400, scanResp.alreadyInLibrary)
        assertEquals(20, scanResp.newFiles)
        assertEquals("IMG_999.JPG", scanResp.sampleNew.first().filename)

        val importResp = apiService.importUsbSource(
            UsbScanRequest(source = "EOS_SD", preserveFolders = true)
        ).body()!!
        assertEquals(20, importResp.imported)
        assertEquals(400, importResp.skippedDuplicates)
        assertEquals(1, importResp.albumsCreated)
    }
}
