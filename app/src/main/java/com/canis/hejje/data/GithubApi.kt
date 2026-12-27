package com.canis.hejje.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * A GitHub reply that is not a success; [code] is the HTTP status. [rateLimited]: GitHub asks to
 * slow down (try again later, nothing is wrong with the token or the repository).
 */
class GithubError(val code: Int, message: String, val rateLimited: Boolean = false) : IOException(message)

/** The few GitHub REST calls the backup needs. */
class GithubApi(private val http: OkHttpClient, private val token: String, private val base: String = "https://api.github.com") {
    fun call(method: String, path: String, body: JsonElement? = null): JsonElement? {
        val request = Request.Builder().url(base + path)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .method(method, body?.toString()?.toRequestBody(JSON))
            .build()
        http.newCall(request).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                val msg = runCatching { Json.parseToJsonElement(text).jsonObject["message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                // GitHub's primary and secondary rate limits: 429, or 403 with these signs.
                val limited = r.code == 429 || r.code == 403 && (
                    r.header("x-ratelimit-remaining") == "0" || r.header("retry-after") != null || msg?.contains("rate limit", ignoreCase = true) == true
                    )
                throw GithubError(r.code, msg ?: "HTTP ${r.code}", limited)
            }
            return if (text.isBlank()) null else Json.parseToJsonElement(text)
        }
    }

    /** A large answer, handed over as it comes in. */
    fun stream(path: String, take: (java.io.InputStream) -> Unit) {
        val request = Request.Builder().url(base + path).header("Authorization", "Bearer $token").header("X-GitHub-Api-Version", "2022-11-28").build()
        http.newBuilder().callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build().newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw GithubError(r.code, "HTTP ${r.code}", r.code == 429 || r.header("x-ratelimit-remaining") == "0")
            take(r.body!!.byteStream())
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
