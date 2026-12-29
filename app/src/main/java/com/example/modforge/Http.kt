package com.example.modforge

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Shared client and blocking GitHub calls; never call from the main thread. */
object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(90, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    fun github(token: String, url: String, method: String = "GET", json: JSONObject? = null): JSONObject =
        JSONObject(String(githubBytes(token, url, method, json), Charsets.UTF_8))

    /** OkHttp drops the Authorization header when GitHub redirects downloads to another host. */
    fun githubBytes(token: String, url: String, method: String = "GET", json: JSONObject? = null): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .method(method, json?.toString()?.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use {
            val bytes = it.body?.bytes() ?: ByteArray(0)
            if (it.isSuccessful) return bytes
            val error = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull()
            val detail = error?.optJSONArray("errors")?.optJSONObject(0)?.optString("message").orEmpty()
            var message = "HTTP ${it.code} ${error?.optString("message").orEmpty()} $detail".trim()
            if (url.contains("/.github/workflows/") && (it.code == 403 || it.code == 404)) {
                message += " (token needs 'workflow' permission)"
            }
            throw IOException(message)
        }
    }
}
