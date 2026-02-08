package com.tunneltrackerfirebase

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.tunneltrackerfirebase.data.PreferencesManager
import com.tunneltrackerfirebase.databinding.ActivitySetupBinding
import com.tunneltrackerfirebase.firebase.FirebaseRepository
import kotlinx.coroutines.launch

class SetupActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySetupBinding
    private lateinit var prefs: PreferencesManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PreferencesManager(this)
        setupUI()
        loadExisting()
    }

    private fun setupUI() {
        binding.btnTestConnection.setOnClickListener {
            testConnection()
        }

        binding.btnSave.setOnClickListener {
            saveConfig()
        }

        binding.btnHelp.setOnClickListener {
            showHelp()
        }

        binding.btnPathHelp.setOnClickListener {
            showPathHelp()
        }
    }

    private fun loadExisting() {
        val url = prefs.getFirebaseUrl()
        if (url != null) {
            binding.etFirebaseUrl.setText(url)
        }

        val path = prefs.getCustomPath()
        if (path != null) {
            binding.etCustomPath.setText(path)
        }
    }

    private fun getFirebaseUrl(): String? {
        var url = binding.etFirebaseUrl.text.toString().trim()

        if (url.isBlank()) {
            binding.etFirebaseUrl.error = "Required"
            return null
        }

        url = url.trimEnd('/')

        val isValid = url.startsWith("https://") && (
                url.contains("firebaseio.com") ||
                        url.contains("firebasedatabase.app")
                )

        if (!isValid) {
            binding.etFirebaseUrl.error = "Invalid Firebase URL"
            return null
        }

        return url
    }

    private fun getCustomPath(): String {
        var path = binding.etCustomPath.text.toString().trim()

        // Clean up path
        if (path.isNotBlank()) {
            // Remove leading/trailing slashes for storage, we'll add back when using
            path = path.trim('/')
        }

        return path
    }

    private fun testConnection() {
        val url = getFirebaseUrl() ?: return

        binding.progressBar.visibility = View.VISIBLE
        binding.btnTestConnection.isEnabled = false
        binding.tvStatus.visibility = View.GONE

        lifecycleScope.launch {
            val repo = FirebaseRepository(url)
            val result = repo.testConnection()

            binding.progressBar.visibility = View.GONE
            binding.btnTestConnection.isEnabled = true

            if (result is FirebaseRepository.Result.Success) {
                binding.tvStatus.text = "✓ Connected successfully!"
                binding.tvStatus.setTextColor(getColor(R.color.success))
                Toast.makeText(this@SetupActivity, "Connected!", Toast.LENGTH_SHORT).show()
            } else if (result is FirebaseRepository.Result.Error) {
                binding.tvStatus.text = "✗ ${result.message}"
                binding.tvStatus.setTextColor(getColor(R.color.error))
            }
            binding.tvStatus.visibility = View.VISIBLE
        }
    }

    private fun saveConfig() {
        val url = getFirebaseUrl() ?: return
        val customPath = getCustomPath()

        prefs.saveFirebaseUrl(url)
        prefs.saveCustomPath(customPath)
        prefs.setSetupComplete(true)

        Toast.makeText(this, "Saved!", Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    private fun showHelp() {
        val message = """
How to get your Firebase Database URL:

1. Go to console.firebase.google.com

2. Create a new project or select existing

3. Click "Build" → "Realtime Database"

4. Click "Create Database"

5. Choose location and start in "test mode"

6. Copy your database URL:

   OLD FORMAT:
   https://your-project.firebaseio.com

   NEW FORMAT:
   https://your-project-rtdb.region.firebasedatabase.app

7. Paste it here

Make sure Python script uses the same URL!
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Firebase Setup Help")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showPathHelp() {
        val message = """
Custom Open Path (Optional)

When you click "Open" button, the app will open:
[Tunnel URL] + [Custom Path]

═══════════════════════════
EXAMPLES
═══════════════════════════

If tunnel URL is:
https://abc-xyz.trycloudflare.com

And custom path is:
/admin

Then Open will load:
https://abc-xyz.trycloudflare.com/admin

═══════════════════════════
MORE EXAMPLES
═══════════════════════════

Path: /home/media
Opens: .../home/media

Path: /setup.php
Opens: .../setup.php

Path: /dashboard
Opens: .../dashboard

Path: index.html
Opens: .../index.html

═══════════════════════════
LEAVE EMPTY
═══════════════════════════

If empty, opens the root URL:
https://abc-xyz.trycloudflare.com/

═══════════════════════════
NOTES
═══════════════════════════

• Leading slash is optional
• Path is saved and remembered
• You can change it anytime
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Custom Path Help")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }
}