package com.example.modforge

import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

class RepoFile(val content: String, val sha: String)

/** The editable text files of one existing repo. Blocking calls. */
class RepoEditor(private val token: String, private val repo: String) {
    private val api = "https://api.github.com/repos/$repo"
    private var branch = "main"

    /** Every path in the repo, including files that were not downloaded. */
    private var allPaths = emptySet<String>()
    var files: Map<String, RepoFile> = emptyMap()
        private set

    val fabric get() = "build.gradle" in files || files.keys.any { it.startsWith("src/") }

    fun load() {
        branch = Http.github(token, api).getString("default_branch")
        val tree = Http.github(token, "$api/git/trees/${encode(branch)}?recursive=1")
        // A partial view could make the AI overwrite files it never saw.
        if (tree.optBoolean("truncated")) throw IOException("Repo is too large to edit")
        val entries = tree.getJSONArray("tree")
        val paths = HashSet<String>()
        val wanted = ArrayList<String>()
        var total = 0L
        for (i in 0 until entries.length()) {
            val entry = entries.getJSONObject(i)
            val path = entry.getString("path")
            paths.add(path)
            if (entry.getString("type") == "blob" && Templates.isRelevant(path)) {
                wanted.add(path)
                total += entry.optLong("size")
            }
        }
        if (wanted.isEmpty()) throw IOException("No mod or add-on files found in $repo")
        if (wanted.size > 80 || total > 400_000) throw IOException("Repo is too large to edit")
        allPaths = paths
        files = wanted.associateWith { path ->
            val json = Http.github(token, "$api/contents/${encode(path)}?ref=${encode(branch)}")
            val bytes = Base64.decode(json.getString("content"), Base64.DEFAULT)
            RepoFile(String(bytes, Charsets.UTF_8), json.getString("sha"))
        }
    }

    /** Drops unsafe paths, unchanged files and files that exist but were not shown to the AI. */
    fun changes(ai: Map<String, String>): Map<String, String> = ai.filter { (path, content) ->
        Templates.isEditable(path, fabric) &&
            (path in files || path !in allPaths) &&
            files[path]?.content != content
    }

    /** Commits each file and returns the last commit sha. */
    fun push(changes: Map<String, String>): String {
        var commit = ""
        for ((path, content) in changes) {
            val encoded = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val body = JSONObject()
                .put("message", "ModForge: update $path")
                .put("content", encoded)
                .put("branch", branch)
            files[path]?.let { body.put("sha", it.sha) }
            commit = Http.github(token, "$api/contents/${encode(path)}", "PUT", body)
                .getJSONObject("commit").getString("sha")
        }
        return commit
    }

    private fun encode(path: String) = path.split("/").joinToString("/") {
        URLEncoder.encode(it, "UTF-8").replace("+", "%20")
    }
}
