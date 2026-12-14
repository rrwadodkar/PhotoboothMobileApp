package com.photobooth.client.data.api

import com.photobooth.client.data.local.SessionTokenProvider
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaUrlBuilder @Inject constructor(
    private val tokenProvider: SessionTokenProvider
) {
    fun photoThumbUrl(photoId: String): String =
        "${tokenProvider.getServerBaseUrl()}/api/v1/photos/$photoId?size=thumb"

    fun photoFullUrl(photoId: String): String =
        "${tokenProvider.getServerBaseUrl()}/api/v1/photos/$photoId?size=full"

    fun photoStreamUrl(photoId: String): String =
        "${tokenProvider.getServerBaseUrl()}/api/v1/photos/$photoId"

    fun personAvatarUrl(personId: String): String =
        "${tokenProvider.getServerBaseUrl()}/api/v1/people/$personId/avatar"

    fun faceCropUrl(faceId: String): String =
        "${tokenProvider.getServerBaseUrl()}/api/v1/faces/$faceId/crop"

    fun memoryVideoUrl(memoryId: String): String {
        val token = tokenProvider.getMediaToken().orEmpty()
        val encoded = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
        return "${tokenProvider.getServerBaseUrl()}/api/v1/memories/$memoryId/video?token=$encoded"
    }

    fun publicShareUrl(shareToken: String): String =
        "${tokenProvider.getServerBaseUrl()}/share/$shareToken"
}
