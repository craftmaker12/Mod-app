package com.example.modforge

import android.graphics.Color
import android.util.Base64
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Toast
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

class MainActivity : AppCompatActivity() {
    private val client = OkHttpClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val prefs = getSharedPreferences("modforge", MODE_PRIVATE)
        val tokenInput = findViewById<EditText>(R.id.tokenInput)
        val connectButton = findViewById<Button>(R.id.connectButton)
        val status = findViewById<TextView>(R.id.statusText)
        val typeSpinner = findViewById<Spinner>(R.id.typeSpinner)
        val repoInput = findViewById<EditText>(R.id.repoInput)
        val createButton = findViewById<Button>(R.id.createButton)
        var connectedToken: String? = null
        tokenInput.setText(prefs.getString("token", ""))
        val keyInput = findViewById<EditText>(R.id.keyInput)
        val saveKeyButton = findViewById<Button>(R.id.saveKeyButton)
        val ideaInput = findViewById<EditText>(R.id.ideaInput)
        keyInput.setText(prefs.getString("gemini_key", ""))
        saveKeyButton.setOnClickListener {
            prefs.edit().putString("gemini_key", keyInput.text.toString().trim()).apply()
            Toast.makeText(this, "Key saved", Toast.LENGTH_SHORT).show()
        }

        fun show(text: String, color: Int) {
            status.text = text
            status.setTextColor(color)
        }

        // Editing the token invalidates the current connection.
        tokenInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (connectedToken != null) {
                    connectedToken = null
                    createButton.isEnabled = false
                    show("Not connected", Color.LTGRAY)
                }
            }
        })

        fun setBusy(busy: Boolean) {
            tokenInput.isEnabled = !busy
            connectButton.isEnabled = !busy
            typeSpinner.isEnabled = !busy
            repoInput.isEnabled = !busy
            keyInput.isEnabled = !busy
            saveKeyButton.isEnabled = !busy
            ideaInput.isEnabled = !busy
            createButton.isEnabled = !busy && connectedToken != null
        }

        createButton.setOnClickListener {
            val token = connectedToken ?: return@setOnClickListener
            val name = repoInput.text.toString().trim()
            if (name.isEmpty()) {
                show("Repo Name is empty", Color.RED)
                return@setOnClickListener
            }
            if (!name.matches(Regex("[A-Za-z0-9._-]{1,100}")) || name == "." || name == "..") {
                show("Repo Name: use letters, digits, . _ - only", Color.RED)
                return@setOnClickListener
            }
            val fabric = typeSpinner.selectedItemPosition == 0
            val idea = ideaInput.text.toString().trim()
            val key = keyInput.text.toString().trim()
            if (idea.isNotEmpty() && !key.matches(Regex("[A-Za-z0-9._-]+"))) {
                show("Enter a valid Gemini API Key", Color.RED)
                return@setOnClickListener
            }
            setBusy(true)
            show(if (idea.isEmpty()) "Creating repo..." else "Generating mod with Gemini...", Color.LTGRAY)

            Thread {
                var repoUrl: String? = null
                try {
                    var files = if (fabric) {
                        Templates.fabric(name)
                    } else {
                        Templates.bedrock(name, List(4) { UUID.randomUUID().toString() })
                    }
                    // Generate before creating the repo, so a Gemini failure leaves nothing behind.
                    if (idea.isNotEmpty()) {
                        val generated = Gemini.generate(key, fabric, Templates.modId(name), idea)
                        files = Templates.merge(files, generated, fabric)
                        runOnUiThread { show("Creating repo...", Color.LTGRAY) }
                    }

                    val body = JSONObject().put("name", name).put("private", false).put("auto_init", true)
                    val repo = api(token, "POST", "https://api.github.com/user/repos", body)
                    repoUrl = repo.getString("html_url")
                    val fullName = repo.getString("full_name")
                    Thread.sleep(2000)

                    runOnUiThread { show("Pushing files...", Color.LTGRAY) }
                    for ((path, content) in files) {
                        val encoded = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                        val file = JSONObject().put("message", "Add $path").put("content", encoded)
                        api(token, "PUT", "https://api.github.com/repos/$fullName/contents/$path", file)
                    }
                    runOnUiThread {
                        show("Done!\n$repoUrl", Color.GREEN)
                        setBusy(false)
                    }
                } catch (e: Exception) {
                    val partial = if (repoUrl != null) "\nRepo created but incomplete: $repoUrl" else ""
                    runOnUiThread {
                        show("Error: ${e.message}$partial", Color.RED)
                        setBusy(false)
                    }
                }
            }.start()
        }

        connectButton.setOnClickListener {
            val token = tokenInput.text.toString().trim()
            if (token.isEmpty() || !token.all { it.code in 33..126 }) {
                show("Invalid token", Color.RED)
                return@setOnClickListener
            }
            prefs.edit().putString("token", token).apply()
            connectedToken = null
            setBusy(true)
            show("Connecting...", Color.LTGRAY)

            val request = Request.Builder()
                .url("https://api.github.com/user")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .build()

            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    done("Network error", Color.RED)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (!it.isSuccessful) {
                                done("Failed: HTTP ${it.code}", Color.RED)
                            } else {
                                val login = JSONObject(it.body!!.string()).getString("login")
                                done("Connected: $login", Color.GREEN, token)
                            }
                        } catch (e: Exception) {
                            done("Bad response", Color.RED)
                        }
                    }
                }

                private fun done(text: String, color: Int, verified: String? = null) {
                    runOnUiThread {
                        connectedToken = verified
                        show(text, color)
                        setBusy(false)
                    }
                }
            })
        }
    }

    /** Blocking GitHub call; must run off the main thread. */
    private fun api(token: String, method: String, url: String, json: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .method(method, json.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use {
            val text = it.body?.string().orEmpty()
            if (it.isSuccessful) return JSONObject(text)
            val error = runCatching { JSONObject(text) }.getOrNull()
            val detail = error?.optJSONArray("errors")?.optJSONObject(0)?.optString("message").orEmpty()
            var message = "HTTP ${it.code} ${error?.optString("message").orEmpty()} $detail".trim()
            if (url.contains("/.github/workflows/") && (it.code == 403 || it.code == 404)) {
                message += " (token needs 'workflow' permission)"
            }
            throw IOException(message)
        }
    }
}
