package com.photobooth.client.data.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoginRequest(
    val username: String,
    val password: String
)

@Serializable
data class LoginResponse(
    val token: String,
    @SerialName("media_token") val mediaToken: String
)

@Serializable
data class RegisterRequest(
    val username: String,
    val email: String,
    val password: String
)

@Serializable
data class RegisterResponse(
    @SerialName("user_id") val userId: String,
    val message: String
)

@Serializable
data class MediaTokenResponse(
    @SerialName("media_token") val mediaToken: String
)

@Serializable
data class ApiErrorResponse(
    val error: String? = null,
    val message: String? = null
)

@Serializable
data class HealthResponse(
    val status: String,
    val service: String? = null
)
