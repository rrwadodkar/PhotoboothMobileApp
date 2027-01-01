package com.photobooth.client.ui.albums

import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.TripDto
import com.photobooth.client.data.local.SessionTokenProvider
import com.photobooth.client.data.repository.AlbumRepository
import com.photobooth.client.ui.tools.LibraryToolsViewModel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class TripAlbumRefreshTest {

    private lateinit var server: MockWebServer
    private lateinit var apiService: ApiService
    private lateinit var albumRepository: AlbumRepository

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
        val tokenProvider = object : SessionTokenProvider {
            override fun getSessionToken(): String = "session"
            override fun getMediaToken(): String = "media"
            override fun getServerBaseUrl(): String = server.url("/").toString().trimEnd('/')
            override fun saveMediaToken(mediaToken: String) {}
            override fun clearSession() {}
            override fun notifyUnauthorized() {}
            override fun isMediaTokenExpiringSoon(bufferSeconds: Long): Boolean = false
        }
        albumRepository = AlbumRepository(apiService, MediaUrlBuilder(tokenProvider))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun syncTripUpdatesExistingTripEntryAndAlbumPhotosLoadForTripAlbum() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "photos_migrated": 12,
                  "files_moved": 12,
                  "trip": {
                    "id": "trip-1",
                    "title": "Goa Trip",
                    "start_date": "2026-12-20",
                    "end_date": "2026-12-24",
                    "album_id": "album-goa",
                    "photo_count": 12,
                    "cover_photo_id": "photo-1"
                  }
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                [
                  {
                    "id": "photo-1",
                    "album_id": "album-goa",
                    "file_path": "/library/Goa Trip/IMG_001.jpg",
                    "metadata": {},
                    "status": "completed",
                    "created_at": "2026-12-20T10:00:00Z",
                    "updated_at": "2026-12-20T10:00:00Z"
                  }
                ]
                """.trimIndent()
            )
        )

        val syncRes = albumRepository.syncTrip("trip-1").getOrThrow()
        assertEquals(12, syncRes.photosMigrated)
        assertEquals("album-goa", syncRes.trip?.albumId)

        val initialTrips = listOf(
            TripDto(
                id = "trip-1",
                title = "Goa Trip",
                startDate = "2026-12-20",
                endDate = "2026-12-24",
                albumId = "album-goa",
                photoCount = 0,
                coverPhotoId = null
            )
        )
        val merged = LibraryToolsViewModel.mergeSyncedTrip(initialTrips, syncRes.trip)
        assertEquals(1, merged.size)
        assertEquals(12, merged[0].photoCount)
        assertEquals("photo-1", merged[0].coverPhotoId)

        val albumPhotos = apiService.listAlbumPhotos("album-goa")
        assertEquals(1, albumPhotos.size)
        assertEquals("photo-1", albumPhotos[0].id)
    }
}
