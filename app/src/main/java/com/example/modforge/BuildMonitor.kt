package com.example.modforge

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.ZipInputStream

sealed class BuildState {
    class Running(val status: String) : BuildState()
    class Failed(val conclusion: String, val log: String, val fullLog: String) : BuildState()
    class Success(val runId: Long) : BuildState()
}

/** Blocking calls for the Actions run of one commit. */
class BuildMonitor(private val token: String, private val repo: String, private val sha: String) {
    private val api = "https://api.github.com/repos/$repo/actions"

    fun check(): BuildState {
        val runs = Http.github(token, "$api/runs?head_sha=$sha").getJSONArray("workflow_runs")
        if (runs.length() == 0) return BuildState.Running("queued")
        val run = runs.getJSONObject(0)
        val status = run.getString("status")
        if (status != "completed") return BuildState.Running(status)
        val conclusion = run.getString("conclusion")
        val runId = run.getLong("id")
        if (conclusion == "success") return BuildState.Success(runId)
        val log = runCatching { failedLog(runId) }.getOrElse { "Could not read log: ${it.message}" }
        // The screen shows 15 lines; the AI gets more so it can see the compiler errors.
        return BuildState.Failed(conclusion, tail(log, 15), tail(log, 200))
    }

    private fun failedLog(runId: Long): String {
        val jobs = Http.github(token, "$api/runs/$runId/jobs").getJSONArray("jobs")
        for (i in 0 until jobs.length()) {
            val job = jobs.getJSONObject(i)
            if (job.optString("conclusion") != "success") {
                val bytes = Http.githubBytes(token, "$api/jobs/${job.getLong("id")}/logs")
                return String(bytes, Charsets.UTF_8)
            }
        }
        return "No failed job found"
    }

    /** Downloads the run's artifact and saves the mod file; returns the saved name. */
    fun download(context: Context, runId: Long): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IOException("Saving needs Android 10+")
        val artifacts = Http.github(token, "$api/runs/$runId/artifacts").getJSONArray("artifacts")
        if (artifacts.length() == 0) throw IOException("Build has no artifacts")
        val zip = Http.githubBytes(token, artifacts.getJSONObject(0).getString("archive_download_url"))

        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val file = entry.name.substringAfterLast('/')
                val isJar = file.endsWith(".jar") && !file.endsWith("-sources.jar") && !file.endsWith("-dev.jar")
                if (isJar) return save(context, file, input.readBytes())
                if (file.endsWith(".mcaddon")) {
                    return save(context, repo.substringAfter('/') + ".mcaddon", input.readBytes())
                }
            }
        }
        throw IOException("No .jar or .mcaddon in artifact")
    }

    private fun save(context: Context, name: String, bytes: ByteArray): String {
        val resolver = context.contentResolver
        val values = ContentValues()
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        // A generic type keeps Android from changing the file extension.
        values.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
        values.put(MediaStore.MediaColumns.IS_PENDING, 1)
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Cannot create file in Downloads")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("Cannot write file")
            output.use { it.write(bytes) }
            val done = ContentValues()
            done.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        // Android renames duplicates, so ask for the final name.
        val column = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
        return resolver.query(uri, column, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else name
        } ?: name
    }

    companion object {
        /** Last [count] lines up to the first error marker, skipping GitHub's cleanup steps. */
        fun tail(log: String, count: Int): String {
            val lines = log.trimEnd().lines().map {
                it.replace(Regex("^\\S+Z "), "").replace(Regex("\u001B\\[[0-9;]*m"), "")
            }
            val error = lines.indexOfFirst { it.startsWith("##[error]") }
            val end = if (error >= 0) error + 1 else lines.size
            return lines.subList(0, end).takeLast(count).joinToString("\n")
        }
    }
}
