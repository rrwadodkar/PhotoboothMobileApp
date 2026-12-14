package com.photobooth.client.data.repository

import com.photobooth.client.data.api.dto.ApiErrorResponse
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ApiErrorParser @Inject constructor(
    private val json: Json
) {
    fun messageFrom(throwable: Throwable): String {
        if (throwable is HttpException) {
            val raw = throwable.response()?.errorBody()?.string().orEmpty()
            parseJsonError(raw)?.let { return it }
            return "Request failed (HTTP ${throwable.code()})"
        }
        return throwable.localizedMessage ?: "Unexpected network error"
    }

    fun messageFrom(response: Response<*>): String {
        val raw = response.errorBody()?.string().orEmpty()
        return parseJsonError(raw) ?: "Request failed (HTTP ${response.code()})"
    }

    private fun parseJsonError(raw: String): String? {
        if (raw.isBlank()) return null
        return runCatching {
            val parsed = json.decodeFromString<ApiErrorResponse>(raw)
            parsed.error?.takeIf { it.isNotBlank() } ?: parsed.message?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}
