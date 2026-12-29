package com.example.modforge

import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

class MainActivity : AppCompatActivity() {
    private val client = OkHttpClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val prefs = getSharedPreferences("modforge", MODE_PRIVATE)
        val tokenInput = findViewById<EditText>(R.id.tokenInput)
        val connectButton = findViewById<Button>(R.id.connectButton)
        val status = findViewById<TextView>(R.id.statusText)
        tokenInput.setText(prefs.getString("token", ""))

        fun show(text: String, color: Int) {
            status.text = text
            status.setTextColor(color)
        }

        connectButton.setOnClickListener {
            val token = tokenInput.text.toString().trim()
            if (token.isEmpty() || !token.all { it.code in 33..126 }) {
                show("Invalid token", Color.RED)
                return@setOnClickListener
            }
            prefs.edit().putString("token", token).apply()
            connectButton.isEnabled = false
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
                                done("Connected: $login", Color.GREEN)
                            }
                        } catch (e: Exception) {
                            done("Bad response", Color.RED)
                        }
                    }
                }

                private fun done(text: String, color: Int) {
                    runOnUiThread {
                        show(text, color)
                        connectButton.isEnabled = true
                    }
                }
            })
        }
    }
}
