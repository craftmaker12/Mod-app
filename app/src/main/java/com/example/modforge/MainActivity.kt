package com.example.modforge

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

private const val DEFAULT_MODEL = "qwen/qwen-2.5-coder-32b-instruct:free"

class MainActivity : AppCompatActivity() {
    private var connectedToken: String? = null
    private var failedLog = ""

    /** Bumped to stop the running monitor thread. */
    private val monitorId = AtomicInteger()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val prefs = getSharedPreferences("modforge", MODE_PRIVATE)
        val tokenInput = findViewById<EditText>(R.id.tokenInput)
        val connectButton = findViewById<Button>(R.id.connectButton)
        val status = findViewById<TextView>(R.id.statusText)
        val providerSpinner = findViewById<Spinner>(R.id.providerSpinner)
        val geminiSection = findViewById<LinearLayout>(R.id.geminiSection)
        val openRouterSection = findViewById<LinearLayout>(R.id.openRouterSection)
        val keyInput = findViewById<EditText>(R.id.keyInput)
        val orKeyInput = findViewById<EditText>(R.id.orKeyInput)
        val modelInput = findViewById<EditText>(R.id.modelInput)
        val saveKeyButton = findViewById<Button>(R.id.saveKeyButton)
        val typeSpinner = findViewById<Spinner>(R.id.typeSpinner)
        val geckoSwitch = findViewById<SwitchCompat>(R.id.geckoSwitch)
        val repoInput = findViewById<EditText>(R.id.repoInput)
        val ideaInput = findViewById<EditText>(R.id.ideaInput)
        val suggestButton = findViewById<Button>(R.id.suggestButton)
        val createButton = findViewById<Button>(R.id.createButton)
        val buildText = findViewById<TextView>(R.id.buildText)
        val checkButton = findViewById<Button>(R.id.checkButton)
        val errorText = findViewById<TextView>(R.id.errorText)
        val copyButton = findViewById<Button>(R.id.copyButton)

        val createMode = findViewById<RadioButton>(R.id.createMode)
        val updateMode = findViewById<RadioButton>(R.id.updateMode)
        val repoSpinner = findViewById<Spinner>(R.id.repoSpinner)
        val fixButton = findViewById<Button>(R.id.fixButton)
        val claudeButton = findViewById<Button>(R.id.claudeButton)
        val errorActions = findViewById<LinearLayout>(R.id.errorActions)

        tokenInput.setText(prefs.getString("token", ""))
        keyInput.setText(prefs.getString("gemini_key", ""))
        orKeyInput.setText(prefs.getString("openrouter_key", ""))
        modelInput.setText(prefs.getString("openrouter_model", DEFAULT_MODEL))

        fun show(text: String, color: Int) {
            status.text = text
            status.setTextColor(color)
        }

        fun showBuild(text: String, color: Int) {
            buildText.visibility = View.VISIBLE
            buildText.text = text
            buildText.setTextColor(color)
        }

        fun hideError() {
            errorText.visibility = View.GONE
            errorActions.visibility = View.GONE
        }

        fun setBusy(value: Boolean) {
            listOf<View>(tokenInput, connectButton, providerSpinner, keyInput, orKeyInput, modelInput,
                saveKeyButton, typeSpinner, geckoSwitch, repoInput, ideaInput, suggestButton,
                createMode, updateMode, repoSpinner, checkButton, fixButton, copyButton, claudeButton)
                .forEach { it.isEnabled = !value }
            createButton.isEnabled = !value && connectedToken != null
        }

        fun onSelected(spinner: Spinner, action: (Int) -> Unit) {
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    action(position)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        providerSpinner.setSelection(prefs.getInt("provider", 0))
        onSelected(providerSpinner) { position ->
            geminiSection.visibility = if (position == 0) View.VISIBLE else View.GONE
            openRouterSection.visibility = if (position == 1) View.VISIBLE else View.GONE
            prefs.edit().putInt("provider", position).apply()
        }
        onSelected(typeSpinner) { position ->
            geckoSwitch.visibility = if (position == 0 || updateMode.isChecked) View.VISIBLE else View.GONE
        }

        fun loadRepos() {
            val token = connectedToken ?: return
            setBusy(true)
            show("Loading repositories...", Color.LTGRAY)
            Thread {
                val result = runCatching {
                    val url = "https://api.github.com/user/repos?sort=updated&per_page=50"
                    val array = JSONArray(String(Http.githubBytes(token, url), Charsets.UTF_8))
                    List(array.length()) { array.getJSONObject(it).getString("full_name") }
                }
                runOnUiThread {
                    result.onSuccess {
                        repoSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, it)
                        show("${it.size} repositories loaded", Color.GREEN)
                    }.onFailure { show("Error: ${it.message}", Color.RED) }
                    setBusy(false)
                }
            }.start()
        }

        fun applyMode() {
            val update = updateMode.isChecked
            repoInput.visibility = if (update) View.GONE else View.VISIBLE
            repoSpinner.visibility = if (update) View.VISIBLE else View.GONE
            geckoSwitch.visibility =
                if (update || typeSpinner.selectedItemPosition == 0) View.VISIBLE else View.GONE
            createButton.text = if (update) "Update & Push" else "Create & Push"
        }
        createMode.setOnClickListener { applyMode() }
        updateMode.setOnClickListener {
            applyMode()
            loadRepos()
        }
        applyMode()

        saveKeyButton.setOnClickListener {
            prefs.edit()
                .putString("gemini_key", keyInput.text.toString().trim())
                .putString("openrouter_key", orKeyInput.text.toString().trim())
                .putString("openrouter_model", modelInput.text.toString().trim())
                .apply()
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        }

        /** Reads the selected provider; shows an error and returns null if incomplete. */
        fun aiConfig(): AiConfig? {
            val openRouter = providerSpinner.selectedItemPosition == 1
            val key = (if (openRouter) orKeyInput else keyInput).text.toString().trim()
            val model = modelInput.text.toString().trim().ifEmpty { DEFAULT_MODEL }
            if (!key.matches(Regex("[A-Za-z0-9._-]+"))) {
                show("Enter a valid ${if (openRouter) "OpenRouter" else "Gemini"} API Key", Color.RED)
                return null
            }
            return AiConfig(openRouter, key, model)
        }

        fun useGecko() = typeSpinner.selectedItemPosition == 0 && geckoSwitch.isChecked

        suggestButton.setOnClickListener {
            val config = aiConfig() ?: return@setOnClickListener
            val fabric = typeSpinner.selectedItemPosition == 0
            val gecko = useGecko()
            setBusy(true)
            show("Thinking of an idea...", Color.LTGRAY)
            Thread {
                val result = runCatching { Ai.suggestIdea(config, fabric, gecko) }
                runOnUiThread {
                    result.onSuccess {
                        ideaInput.setText(it)
                        show("Idea ready", Color.GREEN)
                    }.onFailure { show("Error: ${it.message}", Color.RED) }
                    setBusy(false)
                }
            }.start()
        }

        fun monitor() {
            val token = connectedToken ?: return
            val repo = prefs.getString("build_repo", null) ?: return
            val sha = prefs.getString("build_sha", null) ?: return
            val id = monitorId.incrementAndGet()
            checkButton.visibility = View.VISIBLE
            checkButton.isEnabled = true
            hideError()
            showBuild("Checking $repo...", Color.LTGRAY)

            // Posts to the UI only while this monitor is still the current one.
            fun post(action: () -> Unit) = runOnUiThread { if (id == monitorId.get()) action() }

            Thread {
                val build = BuildMonitor(token, repo, sha)
                var attempts = 0
                while (id == monitorId.get() && !isDestroyed && attempts++ < 180) {
                    try {
                        when (val state = build.check()) {
                            is BuildState.Running -> post { showBuild("Build: ${state.status}", Color.YELLOW) }
                            is BuildState.Failed -> {
                                post {
                                    showBuild("Build: completed -> ${state.conclusion}", Color.RED)
                                    failedLog = state.fullLog
                                    errorText.text = state.log
                                    errorText.visibility = View.VISIBLE
                                    errorActions.visibility = View.VISIBLE
                                }
                                return@Thread
                            }
                            is BuildState.Success -> {
                                post {
                                    checkButton.isEnabled = false
                                    showBuild("Build: completed -> success. Downloading...", Color.GREEN)
                                }
                                if (id != monitorId.get()) return@Thread
                                val result = runCatching { build.download(applicationContext, state.runId) }
                                post {
                                    result.onSuccess { showBuild("Saved to Downloads: $it", Color.GREEN) }
                                        .onFailure { showBuild("Download failed: ${it.message}", Color.RED) }
                                    checkButton.isEnabled = true
                                }
                                return@Thread
                            }
                        }
                    } catch (e: Exception) {
                        post { showBuild("Check failed, retrying: ${e.message}", Color.RED) }
                    }
                    Thread.sleep(10_000)
                }
                post { showBuild("Stopped checking. Tap the button to check again.", Color.LTGRAY) }
            }.start()
        }

        fun stopMonitor() {
            monitorId.incrementAndGet()
            buildText.visibility = View.GONE
            checkButton.visibility = View.GONE
            hideError()
        }

        checkButton.setOnClickListener { monitor() }

        /** Lets the AI edit [repo] for [task], pushes the result and watches the new build. */
        fun editRepo(repo: String, task: String, gecko: Boolean, config: AiConfig) {
            val token = connectedToken ?: return
            monitorId.incrementAndGet()
            setBusy(true)
            show("Reading $repo...", Color.LTGRAY)
            Thread {
                var pushing = false
                val result = runCatching {
                    val editor = RepoEditor(token, repo)
                    editor.load()
                    val current = editor.files.mapValues { it.value.content }
                    val useGecko = gecko && editor.fabric
                    runOnUiThread { show("Generating changes with AI...", Color.LTGRAY) }
                    var ai = Ai.edit(config, editor.fabric, useGecko, current, task)
                    // Add GeckoLib to the build once, whether or not the AI touched these files.
                    if (useGecko && current["build.gradle"]?.contains("geckolib") == false) {
                        val needed = listOf("build.gradle", "src/main/resources/fabric.mod.json")
                        val merged = needed.mapNotNull { path ->
                            (ai[path] ?: current[path])?.let { path to it }
                        }
                        ai = ai + addGeckoLib(merged)
                    }
                    val changes = editor.changes(ai)
                    if (changes.isEmpty()) throw IOException("AI made no changes")
                    runOnUiThread { show("Pushing ${changes.size} files...", Color.LTGRAY) }
                    pushing = true
                    editor.push(changes)
                }
                runOnUiThread {
                    setBusy(false)
                    result.onSuccess {
                        prefs.edit().putString("build_repo", repo).putString("build_sha", it).apply()
                        show("Done!\nhttps://github.com/$repo", Color.GREEN)
                        monitor()
                    }.onFailure {
                        val partial = if (pushing) "\nSome files may already be pushed" else ""
                        show("Error: ${it.message}$partial", Color.RED)
                    }
                }
            }.start()
        }

        fixButton.setOnClickListener {
            val repo = prefs.getString("build_repo", null) ?: return@setOnClickListener
            val config = aiConfig() ?: return@setOnClickListener
            val task = "The GitHub Actions build failed. Fix the compilation or JSON errors.\nBuild log:\n$failedLog"
            editRepo(repo, task, false, config)
        }

        copyButton.setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Build error", errorText.text))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        }

        claudeButton.setOnClickListener {
            val repo = prefs.getString("build_repo", null) ?: return@setOnClickListener
            val log = failedLog.lines().takeLast(20).joinToString("\n")
            val prompt = "Fix the GitHub Actions build error in https://github.com/$repo\n\n" +
                "Error Log:\n$log\n\n" +
                "Inspect the repository files, fix the compilation/JSON issues, and push the corrected " +
                "code directly. DO NOT wait for the build after pushing."
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Claude fix prompt", prompt))
            Toast.makeText(this, "Claude fix prompt copied!", Toast.LENGTH_SHORT).show()
        }

        // Editing the token invalidates the current connection.
        tokenInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (connectedToken != null) {
                    connectedToken = null
                    createButton.isEnabled = false
                    stopMonitor()
                    repoSpinner.adapter = null
                    show("Not connected", Color.LTGRAY)
                }
            }
        })

        createButton.setOnClickListener {
            val token = connectedToken ?: return@setOnClickListener
            if (updateMode.isChecked) {
                val repo = repoSpinner.selectedItem as? String
                val feature = ideaInput.text.toString().trim()
                if (repo == null || feature.isEmpty()) {
                    show(if (repo == null) "Select a repo" else "Mod Idea is empty", Color.RED)
                    return@setOnClickListener
                }
                val config = aiConfig() ?: return@setOnClickListener
                stopMonitor()
                editRepo(repo, "New feature request:\n$feature", geckoSwitch.isChecked, config)
                return@setOnClickListener
            }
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
            val gecko = useGecko()
            val idea = ideaInput.text.toString().trim()
            val config = if (idea.isEmpty()) null else aiConfig() ?: return@setOnClickListener
            stopMonitor()
            setBusy(true)
            show(if (config == null) "Creating repo..." else "Generating mod with AI...", Color.LTGRAY)

            Thread {
                var repoUrl: String? = null
                try {
                    var files = if (fabric) {
                        Templates.fabric(name)
                    } else {
                        Templates.bedrock(name, List(4) { UUID.randomUUID().toString() })
                    }
                    // Generate before creating the repo, so an AI failure leaves nothing behind.
                    if (config != null) {
                        val generated = Ai.generate(config, fabric, gecko, Templates.modId(name), idea)
                        files = Templates.merge(files, generated, fabric)
                        runOnUiThread { show("Creating repo...", Color.LTGRAY) }
                    }
                    if (gecko) files = addGeckoLib(files)

                    val body = JSONObject().put("name", name).put("private", false).put("auto_init", true)
                    val repo = Http.github(token, "https://api.github.com/user/repos", "POST", body)
                    repoUrl = repo.getString("html_url")
                    val fullName = repo.getString("full_name")
                    Thread.sleep(2000)

                    runOnUiThread { show("Pushing files...", Color.LTGRAY) }
                    var sha = ""
                    for ((path, content) in files) {
                        val encoded = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                        val file = JSONObject().put("message", "Add $path").put("content", encoded)
                        val url = "https://api.github.com/repos/$fullName/contents/$path"
                        sha = Http.github(token, url, "PUT", file).getJSONObject("commit").getString("sha")
                    }
                    // The workflow is pushed last, so the last commit is the one being built.
                    prefs.edit().putString("build_repo", fullName).putString("build_sha", sha).apply()
                    runOnUiThread {
                        show("Done!\n$repoUrl", Color.GREEN)
                        setBusy(false)
                        monitor()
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
            stopMonitor()
            setBusy(true)
            show("Connecting...", Color.LTGRAY)

            Thread {
                val result = runCatching { Http.github(token, "https://api.github.com/user").getString("login") }
                runOnUiThread {
                    result.onSuccess {
                        connectedToken = token
                        show("Connected: $it", Color.GREEN)
                    }.onFailure { show("Failed: ${it.message}", Color.RED) }
                    setBusy(false)
                    // Offer the last build again after a restart.
                    if (connectedToken != null && prefs.getString("build_sha", null) != null) {
                        checkButton.visibility = View.VISIBLE
                    }
                    if (updateMode.isChecked) loadRepos()
                }
            }.start()
        }
    }

    override fun onDestroy() {
        monitorId.incrementAndGet()
        super.onDestroy()
    }

    private fun addGeckoLib(files: List<Pair<String, String>>) = files.map { (path, content) ->
        path to when (path) {
            "build.gradle" -> content + Templates.GECKO_GRADLE
            "src/main/resources/fabric.mod.json" -> {
                val json = JSONObject(content)
                val depends = json.optJSONObject("depends") ?: JSONObject()
                json.put("depends", depends.put("geckolib", ">=4.4.4")).toString(2)
            }
            else -> content
        }
    }
}
