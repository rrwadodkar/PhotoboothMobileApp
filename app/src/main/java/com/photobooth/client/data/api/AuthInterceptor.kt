package com.photobooth.client.data.api

import com.photobooth.client.data.api.dto.MediaTokenResponse
import com.photobooth.client.data.local.SessionTokenProvider
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Injects `Authorization: Bearer <token>` for protected API routes, automatically
 * refreshes `media_token` for `?token=` media URLs (ExoPlayer / streaming) when
 * expired or returning 401, and triggers logout navigation when the session token
 * receives 401 Unauthorized.
 */
@Singleton
class AuthInterceptor @Inject constructor(
    private val tokenProvider: SessionTokenProvider,
    private val json: Json
) : Interceptor {

    private val mediaRefreshLock = Any()

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val path = originalRequest.url.encodedPath

        if (isPublicEndpoint(path)) {
            return chain.proceed(originalRequest)
        }

        val hasQueryMediaToken = originalRequest.url.queryParameter("token") != null
        if (hasQueryMediaToken) {
            return handleMediaTokenRequest(chain, originalRequest)
        }

        val sessionToken = tokenProvider.getSessionToken()
        val authedRequest = if (!sessionToken.isNullOrBlank()) {
            originalRequest.newBuilder()
                .header("Authorization", "Bearer $sessionToken")
                .build()
        } else {
            originalRequest
        }

        val response = chain.proceed(authedRequest)
        if (response.code == 401 && !isAuthLogoutOrMediaRefresh(path)) {
            tokenProvider.clearSession()
            tokenProvider.notifyUnauthorized()
        }
        return response
    }

    private fun handleMediaTokenRequest(
        chain: Interceptor.Chain,
        originalRequest: Request
    ): Response {
        val sessionToken = tokenProvider.getSessionToken()
        var currentMediaToken = tokenProvider.getMediaToken()

        if ((currentMediaToken.isNullOrBlank() || tokenProvider.isMediaTokenExpiringSoon()) &&
            !sessionToken.isNullOrBlank()
        ) {
            val refreshed = refreshMediaTokenSync(chain, originalRequest.url, sessionToken, failedToken = null)
            if (!refreshed.isNullOrBlank()) {
                currentMediaToken = refreshed
            }
        }

        val usedToken = currentMediaToken
        val firstRequest = if (!usedToken.isNullOrBlank()) {
            replaceTokenQueryParam(originalRequest, usedToken)
        } else {
            originalRequest
        }

        val response = chain.proceed(firstRequest)
        if (response.code != 401 || sessionToken.isNullOrBlank()) {
            return response
        }

        // Refresh media_token once on 401 and retry
        val refreshedToken = refreshMediaTokenSync(
            chain = chain,
            targetUrl = originalRequest.url,
            sessionToken = sessionToken,
            failedToken = usedToken ?: originalRequest.url.queryParameter("token")
        )
        if (refreshedToken.isNullOrBlank()) {
            return response
        }

        response.close()
        val retriedRequest = replaceTokenQueryParam(originalRequest, refreshedToken)
        return chain.proceed(retriedRequest)
    }

    private fun refreshMediaTokenSync(
        chain: Interceptor.Chain,
        targetUrl: HttpUrl,
        sessionToken: String,
        failedToken: String?
    ): String? = synchronized(mediaRefreshLock) {
        // Re-check inside lock in case another thread already refreshed it
        val latest = tokenProvider.getMediaToken()
        if (!latest.isNullOrBlank()) {
            if (failedToken != null && latest != failedToken) {
                return@synchronized latest
            }
            if (failedToken == null && !tokenProvider.isMediaTokenExpiringSoon(bufferSeconds = 60L)) {
                return@synchronized latest
            }
        }

        val base = tokenProvider.getServerBaseUrl().toHttpUrlOrNull() ?: targetUrl
        val refreshUrl = base.newBuilder()
            .encodedPath("/api/v1/auth/media-token")
            .query(null)
            .build()

        val refreshReq = Request.Builder()
            .url(refreshUrl)
            .get()
            .header("Authorization", "Bearer $sessionToken")
            .build()

        return@synchronized try {
            val refreshResp = chain.proceed(refreshReq)
            refreshResp.use { resp ->
                if (resp.code == 401) {
                    tokenProvider.clearSession()
                    tokenProvider.notifyUnauthorized()
                    return@synchronized null
                }
                if (!resp.isSuccessful) {
                    return@synchronized null
                }
                val bodyStr = resp.body?.string().orEmpty()
                val parsed = json.decodeFromString<MediaTokenResponse>(bodyStr)
                if (parsed.mediaToken.isNotBlank()) {
                    tokenProvider.saveMediaToken(parsed.mediaToken)
                    parsed.mediaToken
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun replaceTokenQueryParam(request: Request, mediaToken: String): Request {
        val newUrl = request.url.newBuilder()
            .setQueryParameter("token", mediaToken)
            .build()
        return request.newBuilder().url(newUrl).build()
    }

    private fun isPublicEndpoint(path: String): Boolean =
        path.endsWith("/api/v1/auth/login") ||
            path.endsWith("/api/v1/auth/register") ||
            path.contains("/api/v1/share/") ||
            path.endsWith("/healthz") ||
            path.endsWith("/readyz")

    private fun isAuthLogoutOrMediaRefresh(path: String): Boolean =
        path.endsWith("/api/v1/auth/logout")
}
