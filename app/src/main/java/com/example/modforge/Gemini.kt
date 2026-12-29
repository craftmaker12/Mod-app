package com.example.modforge

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object Gemini {
    // The second model is used only if the first one is no longer served (HTTP 404).
    private val models = listOf("gemini-2.5-flash", "gemini-3.8-flash")

    private val client = OkHttpClient.Builder()
        .readTimeout(5, TimeUnit.MINUTES)
        .build()

    /** Blocking call; returns path -> content. */
    fun generate(key: String, fabric: Boolean, modId: String, idea: String): Map<String, String> {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject()
                .put("parts", JSONArray().put(JSONObject().put("text", prompt(fabric, modId, idea))))))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
            .toString()

        for (model in models) {
            val request = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use {
                val text = it.body?.string().orEmpty()
                if (it.isSuccessful) return parse(text)
                if (it.code != 404 || model == models.last()) {
                    val message = runCatching { JSONObject(text).getJSONObject("error").getString("message") }
                    throw IOException("Gemini HTTP ${it.code} ${message.getOrDefault("")}")
                }
            }
        }
        throw IOException("No Gemini model available")
    }

    private fun parse(response: String): Map<String, String> {
        val candidate = JSONObject(response).optJSONArray("candidates")?.optJSONObject(0)
            ?: throw IOException("Gemini returned no answer")
        val reason = candidate.optString("finishReason")
        if (reason.isNotEmpty() && reason != "STOP") throw IOException("Gemini stopped early: $reason")

        val parts = candidate.getJSONObject("content").getJSONArray("parts")
        val answer = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            if (!part.optBoolean("thought")) answer.append(part.optString("text"))
        }
        // Drop ```json wrappers or any text around the object.
        val start = answer.indexOf("{")
        val end = answer.lastIndexOf("}")
        if (start < 0 || end <= start) throw IOException("Gemini did not return JSON")

        val json = JSONObject(answer.substring(start, end + 1))
        val files = LinkedHashMap<String, String>()
        for (path in json.keys()) files[path] = json.get(path).toString()
        return files
    }

    private fun prompt(fabric: Boolean, modId: String, idea: String): String {
        val rules = if (fabric) {
            """
            Platform: Minecraft Java Fabric 1.20.1, Java 17, Yarn mappings 1.20.1+build.10, Fabric API 0.92.2+1.20.1.
            Mod id: $modId
            Include src/main/resources/fabric.mod.json and all Java files under src/main/java/.
            Declare "fabric-api" in depends if you use it. Put everything in the main source set.
            Do not include build.gradle, settings.gradle, gradle.properties or workflows; they already exist.
            """
        } else {
            """
            Platform: Minecraft Bedrock Add-on (min_engine_version 1.20.0).
            Put files under behavior_pack/ and resource_pack/ only.
            Use data-driven JSON and .mcfunction files; no scripting API.
            Do not include manifest.json or workflows; they already exist.
            """
        }
        return "You write Minecraft mods. Return ONLY one strict JSON object that maps file paths to " +
            "file contents (every value is a string). No markdown, no explanations. " +
            "Text files only, no images or other binary files, so reuse vanilla textures.\n" +
            rules.trimIndent() + "\nMod idea:\n" + idea
    }
}
