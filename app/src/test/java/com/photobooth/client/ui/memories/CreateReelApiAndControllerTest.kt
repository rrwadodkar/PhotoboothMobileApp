package com.photobooth.client.ui.memories

import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.CreateMemoryRequest
import com.photobooth.client.data.api.dto.MemoryVideoDto
import com.photobooth.client.data.api.dto.PreviewMemoryRequest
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

class CreateReelApiAndControllerTest {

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
    fun previewMemoryAndCreateReelSerializeAndParseAllFields() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "title": "Trip Highlights",
                  "subtitle": "Best 18 highlights",
                  "theme": "warm",
                  "selection_mode": "best",
                  "total_candidates": 120,
                  "selected_count": 2,
                  "photos": [
                    {
                      "id": "p-1",
                      "reason": "Favorite",
                      "score": 140,
                      "is_favorite": true,
                      "place": "Bonn",
                      "taken_at": "2026-07-10T09:00:00Z",
                      "is_video": false
                    },
                    {
                      "id": "p-2",
                      "reason": "People moment",
                      "score": 115,
                      "is_favorite": false,
                      "place": "Bonn",
                      "taken_at": "2026-07-10T12:00:00Z",
                      "is_video": true
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(202).setBody(
                """
                {
                  "id": "mem-1",
                  "title": "Trip Highlights",
                  "subtitle": "Best 18 highlights",
                  "theme": "cinematic",
                  "source_type": "trip",
                  "source_id": "trip-1",
                  "photo_ids": ["p-1", "p-2"],
                  "cover_photo_id": "p-1",
                  "duration_seconds": 0,
                  "video_url": "/api/v1/memories/mem-1/video",
                  "status": "queued",
                  "error_message": ""
                }
                """.trimIndent()
            )
        )

        val preview = apiService.previewMemory(
            PreviewMemoryRequest(
                sourceType = "trip",
                sourceId = "trip-1",
                selectionMode = "best",
                maxPhotos = 18,
                prompt = "sunset, beach",
                theme = "warm"
            )
        )
        assertEquals(120, preview.totalCandidates)
        assertEquals(2, preview.selectedCount)
        assertEquals("Favorite", preview.photos[0].reason)
        assertTrue(preview.photos[0].isFavorite)
        assertTrue(preview.photos[1].isVideo)

        val previewReq = server.takeRequest()
        val previewBody = previewReq.body.readUtf8()
        assertTrue(previewBody.contains("\"source_type\":\"trip\""))
        assertTrue(previewBody.contains("\"selection_mode\":\"best\""))
        assertTrue(previewBody.contains("\"max_photos\":18"))
        assertTrue(previewBody.contains("\"prompt\":\"sunset, beach\""))

        val created = apiService.createMemory(
            CreateMemoryRequest(
                title = "Trip Highlights",
                prompt = "sunset, beach",
                theme = "cinematic",
                sourceType = "trip",
                sourceId = "trip-1",
                selectionMode = "best",
                maxPhotos = 18,
                secondsPerPhoto = 3.2
            )
        )
        assertEquals("mem-1", created.id)
        assertEquals("queued", created.status)
        assertEquals("trip", created.sourceType)
        assertEquals("trip-1", created.sourceId)

        val createReq = server.takeRequest()
        val createBody = createReq.body.readUtf8()
        assertTrue(createBody.contains("\"seconds_per_photo\":3.2"))
        assertTrue(createBody.contains("\"selection_mode\":\"best\""))
    }

    @Test
    fun filtersReelsBySourceAndDetectsPendingPollingStatus() {
        val reels = listOf(
            MemoryVideoDto(id = "1", title = "A", sourceType = "album", sourceId = "alb-1", status = "completed"),
            MemoryVideoDto(id = "2", title = "B", sourceType = "trip", sourceId = "trip-1", status = "rendering"),
            MemoryVideoDto(id = "3", title = "C", sourceType = "album", sourceId = "alb-2", status = "failed")
        )

        val album1Reels = ReelFeatureController.filterReelsForSource(reels, "album", "alb-1")
        assertEquals(1, album1Reels.size)
        assertEquals("1", album1Reels[0].id)

        val trip1Reels = ReelFeatureController.filterReelsForSource(reels, "trip", "trip-1")
        assertEquals(1, trip1Reels.size)
        assertEquals("2", trip1Reels[0].id)

        assertTrue(ReelFeatureController.hasPendingReels(reels))
        assertFalse(ReelFeatureController.hasPendingReels(album1Reels))
    }
}
