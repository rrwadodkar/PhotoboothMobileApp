package com.photobooth.client.worker

import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.CreateUploadSessionRequest
import com.photobooth.client.data.api.dto.DuplicatePhotoResponse
import com.photobooth.client.data.api.dto.SyncCheckRequest
import com.photobooth.client.data.api.dto.SyncCheckResponse
import com.photobooth.client.data.api.dto.SyncPhotoMatchDto
import com.photobooth.client.data.local.db.MediaHashCacheDao
import com.photobooth.client.data.local.db.MediaHashCacheEntity
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class LibrarySyncCheckerTest {

    private lateinit var server: MockWebServer
    private lateinit var apiService: ApiService
    private lateinit var hashCacheDao: FakeMediaHashCacheDao

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        encodeDefaults = true
    }

    private data class TestMediaItem(
        val mediaStoreId: Long,
        val dateModified: Long,
        val sizeBytes: Long
    )

    private class FakeMediaHashCacheDao : MediaHashCacheDao {
        private val entries = linkedMapOf<Triple<Long, Long, Long>, MediaHashCacheEntity>()

        override suspend fun getAll(): List<MediaHashCacheEntity> = entries.values.toList()

        override suspend fun getHash(mediaStoreId: Long, dateModified: Long, sizeBytes: Long): String? =
            entries[Triple(mediaStoreId, dateModified, sizeBytes)]?.sha256

        override suspend fun upsert(entry: MediaHashCacheEntity) {
            entries[Triple(entry.mediaStoreId, entry.dateModified, entry.sizeBytes)] = entry
        }

        override suspend fun upsertAll(entries: List<MediaHashCacheEntity>) {
            entries.forEach { upsert(it) }
        }

        override suspend fun pruneStaleForMediaStoreId(
            mediaStoreId: Long,
            dateModified: Long,
            sizeBytes: Long
        ) {
            entries.keys.removeAll { key ->
                key.first == mediaStoreId && (key.second != dateModified || key.third != sizeBytes)
            }
        }

        override suspend fun clearAll() {
            entries.clear()
        }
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
        hashCacheDao = FakeMediaHashCacheDao()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun reusesCachedHashes_batchesSyncCheckBy1000_andSkipsServerExistingAcrossAlbums() = runTest {
        val totalItems = 1500
        // Pre-seed cache for item #1 so hashProvider is NOT invoked for it
        hashCacheDao.upsert(
            MediaHashCacheEntity(
                mediaStoreId = 1L,
                dateModified = 1001L,
                sizeBytes = 5001L,
                sha256 = "hash_0001"
            )
        )
        // Stale cache entry for item #2 (old dateModified) should NOT match and should be pruned
        hashCacheDao.upsert(
            MediaHashCacheEntity(
                mediaStoreId = 2L,
                dateModified = 999L,
                sizeBytes = 5002L,
                sha256 = "stale_hash_0002"
            )
        )

        val candidates = (1..totalItems).map { idx ->
            val id = idx.toLong()
            TestMediaItem(
                mediaStoreId = id,
                dateModified = 1000L + id,
                sizeBytes = 5000L + id
            )
        }

        // Batch 1 (1000 hashes): items 1..999 exist in "December 2026", item 1000 is missing
        val batch1Existing = (1..999).map { "hash_%04d".format(it) }
        val batch1Matches = batch1Existing.associateWith { h ->
            SyncPhotoMatchDto(
                photoId = "photo_$h",
                albumId = "alb-dec-2026",
                albumTitle = "December 2026",
                sha256 = h,
                alreadyInAlbum = true
            )
        }
        val batch1Resp = SyncCheckResponse(
            checked = 1000,
            existingHashes = batch1Existing,
            missingHashes = listOf("hash_1000"),
            matches = batch1Matches
        )
        // Batch 2 (500 hashes): items 1001..1499 matched only via matches.already_in_album, item 1500 missing
        val batch2Matches = (1001..1499).associate { idx ->
            val h = "hash_%04d".format(idx)
            h to SyncPhotoMatchDto(
                photoId = "photo_$h",
                albumId = "alb-trip",
                albumTitle = "Goa Trip",
                sha256 = h,
                alreadyInAlbum = true
            )
        }
        val batch2Resp = SyncCheckResponse(
            checked = 500,
            existingHashes = emptyList(),
            missingHashes = listOf("hash_1500"),
            matches = batch2Matches
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(json.encodeToString(SyncCheckResponse.serializer(), batch1Resp))
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(json.encodeToString(SyncCheckResponse.serializer(), batch2Resp))
        )

        val hashedIds = mutableListOf<Long>()
        val checker = LibrarySyncChecker(apiService, hashCacheDao)
        val plan = checker.checkAndPlan(
            candidates = candidates,
            keyOf = { HashCacheKey(it.mediaStoreId, it.dateModified, it.sizeBytes) },
            existingRecordsById = emptyMap(),
            hashProvider = { item ->
                hashedIds += item.mediaStoreId
                "hash_%04d".format(item.mediaStoreId.toInt())
            }
        )

        assertEquals(totalItems - 1, hashedIds.size)
        assertTrue(1L !in hashedIds) // Item #1 reused cached hash
        assertTrue(2L in hashedIds)  // Item #2 re-hashed after dateModified changed
        assertNull(hashCacheDao.getHash(2L, 999L, 5002L)) // Stale cache entry pruned
        assertEquals("hash_0002", hashCacheDao.getHash(2L, 1002L, 5002L))

        assertEquals(1498, plan.alreadySynced.size)
        assertEquals(2, plan.missingToUpload.size)
        assertEquals(listOf("hash_1000", "hash_1500"), plan.missingToUpload.map { it.sha256 })
        assertEquals("alb-dec-2026", plan.alreadySynced.first().match?.albumId)
        assertEquals("photo_hash_0001", plan.alreadySynced.first().match?.photoId)

        // Verify 2 batched requests of 1000 and 500 hashes
        val req1 = json.decodeFromString<SyncCheckRequest>(server.takeRequest().body.readUtf8())
        val req2 = json.decodeFromString<SyncCheckRequest>(server.takeRequest().body.readUtf8())
        assertEquals(1000, req1.hashes.size)
        assertEquals(500, req2.hashes.size)
        assertEquals("hash_1500", hashCacheDao.getHash(1500L, 2500L, 6500L))
    }

    @Test
    fun uploadPhotoSendsSha256HeaderAndCreateSessionIncludesSha256AndParses409Conflict() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(409)
                .setBody(
                    """
                    {
                      "error": "duplicate photo already exists",
                      "existing_photo_id": "photo-99",
                      "existing_album_id": "alb-dec-2026",
                      "already_in_album": true
                    }
                    """.trimIndent()
                )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(409)
                .setBody(
                    """
                    {
                      "error": "duplicate photo already exists",
                      "existing_photo_id": "photo-big-7",
                      "existing_album_id": "alb-trip",
                      "already_in_album": true
                    }
                    """.trimIndent()
                )
        )

        val part = MultipartBody.Part.createFormData(
            "file",
            "IMG_1.jpg",
            "fakebytes".toRequestBody("image/jpeg".toMediaType())
        )
        val resp = apiService.uploadPhoto("alb-camera-roll", part, sha256 = "deadbeef1234")
        assertEquals(409, resp.code())

        val recordedUpload = server.takeRequest()
        assertEquals("deadbeef1234", recordedUpload.getHeader("X-File-SHA256"))

        val dup = json.decodeFromString<DuplicatePhotoResponse>(resp.errorBody()!!.string())
        assertEquals("photo-99", dup.existingPhotoId)
        assertEquals("alb-dec-2026", dup.existingAlbumId)
        assertTrue(dup.alreadyInAlbum)

        val sessionResp = apiService.createUploadSession(
            CreateUploadSessionRequest(
                albumId = "alb-camera-roll",
                filename = "VID_99.mp4",
                contentType = "video/mp4",
                totalSize = 50_000_000L,
                sha256 = "cafebabe5678"
            )
        )
        assertEquals(409, sessionResp.code())
        val recordedSession = server.takeRequest()
        assertTrue(recordedSession.body.readUtf8().contains("\"sha256\":\"cafebabe5678\""))
    }
}
