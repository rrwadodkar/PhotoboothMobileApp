package com.photobooth.client.data.api

import com.photobooth.client.data.local.SessionTokenProvider
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AuthInterceptorTest {

    private lateinit var server: MockWebServer
    private lateinit var tokenProvider: FakeTokenProvider
    private lateinit var client: OkHttpClient

    private class FakeTokenProvider(
        var session: String? = "session_jwt",
        var media: String? = "media_jwt_old",
        var baseUrl: String = ""
    ) : SessionTokenProvider {
        var cleared = false
        var unauthorizedNotified = false
        var expiringSoon = false

        override fun getSessionToken(): String? = session
        override fun getMediaToken(): String? = media
        override fun getServerBaseUrl(): String = baseUrl
        override fun saveMediaToken(mediaToken: String) {
            media = mediaToken
        }
        override fun clearSession() {
            cleared = true
            session = null
            media = null
        }
        override fun notifyUnauthorized() {
            unauthorizedNotified = true
        }
        override fun isMediaTokenExpiringSoon(bufferSeconds: Long): Boolean = expiringSoon
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val baseUrl = server.url("/").toString().trimEnd('/')
        tokenProvider = FakeTokenProvider(baseUrl = baseUrl)
        val interceptor = AuthInterceptor(
            tokenProvider = tokenProvider,
            json = Json { ignoreUnknownKeys = true }
        )
        client = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun injectsBearerTokenOnProtectedEndpoint() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))

        val req = Request.Builder().url(server.url("/api/v1/albums")).build()
        client.newCall(req).execute().use { resp ->
            assertEquals(200, resp.code)
        }

        val recorded = server.takeRequest()
        assertEquals("Bearer session_jwt", recorded.getHeader("Authorization"))
    }

    @Test
    fun skipsAuthorizationOnLoginEndpoint() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        val req = Request.Builder().url(server.url("/api/v1/auth/login")).build()
        client.newCall(req).execute().use { resp ->
            assertEquals(200, resp.code)
        }

        val recorded = server.takeRequest()
        assertNull(recorded.getHeader("Authorization"))
    }

    @Test
    fun clearsSessionAndNotifiesOn401() {
        server.enqueue(MockResponse().setResponseCode(401))

        val req = Request.Builder().url(server.url("/api/v1/photos")).build()
        client.newCall(req).execute().use { resp ->
            assertEquals(401, resp.code)
        }

        assertTrue(tokenProvider.cleared)
        assertTrue(tokenProvider.unauthorizedNotified)
    }

    @Test
    fun refreshesMediaTokenOnQueryToken401AndRetries() {
        // 1st request to video returns 401
        server.enqueue(MockResponse().setResponseCode(401))
        // 2nd request is media-token refresh
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"media_token":"media_jwt_new"}"""))
        // 3rd request retries video with new token
        server.enqueue(MockResponse().setResponseCode(200).setBody("video_bytes"))

        val req = Request.Builder()
            .url(server.url("/api/v1/memories/123/video?token=media_jwt_old"))
            .build()
        client.newCall(req).execute().use { resp ->
            assertEquals(200, resp.code)
            assertEquals("video_bytes", resp.body?.string())
        }

        val first = server.takeRequest()
        assertEquals("media_jwt_old", first.requestUrl?.queryParameter("token"))

        val refresh = server.takeRequest()
        assertEquals("/api/v1/auth/media-token", refresh.path)
        assertEquals("Bearer session_jwt", refresh.getHeader("Authorization"))

        val retry = server.takeRequest()
        assertEquals("media_jwt_new", retry.requestUrl?.queryParameter("token"))
        assertEquals("media_jwt_new", tokenProvider.media)
    }
}
