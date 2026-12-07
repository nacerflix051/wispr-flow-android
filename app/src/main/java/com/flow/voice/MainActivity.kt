package com.flow.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val prefs = getSharedPreferences("flow_prefs", Context.MODE_PRIVATE)
        val apiKeyInput = findViewById<EditText>(R.id.apiKeyInput)
        apiKeyInput.setText(prefs.getString("groq_key", ""))

        findViewById<Button>(R.id.btnSaveKey).setOnClickListener {
            prefs.edit().putString("groq_key", apiKeyInput.text.toString().trim()).apply()
            Toast.makeText(this, "API Key Saved", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnPermissions).setOnClickListener {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnStartOverlay).setOnClickListener {
            startForegroundService(Intent(this, FloatingOverlayService::class.java))
            Toast.makeText(this, "Floating Mic Active! Open any app & hold bubble.", Toast.LENGTH_LONG).show()
        }
    }
}
