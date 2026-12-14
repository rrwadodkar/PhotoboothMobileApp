package com.photobooth.client.data.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AlbumDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    val title: String,
    val description: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class CreateAlbumRequest(
    val title: String,
    val description: String = ""
)

@Serializable
data class UpdateAlbumRequest(
    val title: String? = null,
    val description: String? = null
)

@Serializable
data class AlbumShareDto(
    val id: String,
    @SerialName("album_id") val albumId: String,
    @SerialName("user_id") val userId: String? = null,
    val token: String,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("created_at") val createdAt: String = ""
)
