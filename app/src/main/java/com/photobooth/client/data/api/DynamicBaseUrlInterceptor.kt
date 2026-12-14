package com.photobooth.client.data.api

import com.photobooth.client.data.local.SessionTokenProvider
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Rewrites Retrofit's placeholder host (http://photobooth.local/) to the user's
 * currently configured Server Base URL (e.g. http://10.0.2.2:3000 or https://photos.example.com)
 * so base URL edits on Login or Settings take effect immediately without recreating Retrofit.
 */
@Singleton
class DynamicBaseUrlInterceptor @Inject constructor(
    private val tokenProvider: SessionTokenProvider
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (original.url.host != PLACEHOLDER_HOST) {
            return chain.proceed(original)
        }

        val targetBase = tokenProvider.getServerBaseUrl().toHttpUrlOrNull()
            ?: return chain.proceed(original)

        val baseSegments = targetBase.pathSegments.filter { it.isNotEmpty() }
        val requestSegments = original.url.encodedPathSegments.filter { it.isNotEmpty() }

        val rebuiltUrl = original.url.newBuilder()
            .scheme(targetBase.scheme)
            .host(targetBase.host)
            .port(targetBase.port)
            .encodedPath("/")
            .apply {
                baseSegments.forEach { addPathSegment(it) }
                requestSegments.forEach { addEncodedPathSegment(it) }
            }
            .build()

        val updatedRequest = original.newBuilder()
            .url(rebuiltUrl)
            .build()

        return chain.proceed(updatedRequest)
    }

    companion object {
        const val PLACEHOLDER_HOST = "photobooth.local"
        const val PLACEHOLDER_BASE_URL = "http://$PLACEHOLDER_HOST/"
    }
}
