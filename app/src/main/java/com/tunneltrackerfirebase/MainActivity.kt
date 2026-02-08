package com.tunneltrackerfirebase

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tunneltrackerfirebase.data.HistoryItem
import com.tunneltrackerfirebase.data.PreferencesManager
import com.tunneltrackerfirebase.data.TunnelData
import com.tunneltrackerfirebase.databinding.ActivityMainBinding
import com.tunneltrackerfirebase.firebase.FirebaseRepository
import com.tunneltrackerfirebase.utils.NotificationHelper
import com.tunneltrackerfirebase.utils.UrlHealthChecker
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PreferencesManager
    private lateinit var notificationHelper: NotificationHelper
    private lateinit var healthChecker: UrlHealthChecker

    private var firebaseRepo: FirebaseRepository? = null
    private var currentTunnel: TunnelData? = null
    private var historyAdapter: HistoryAdapter? = null
    private var isFetching = false

    private val setupLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            initializeFirebase()
            fetchTunnelData()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)

        prefs = PreferencesManager(this)
        notificationHelper = NotificationHelper(this)
        healthChecker = UrlHealthChecker()

        setupUI()
        checkSetup()
    }

    private fun setupUI() {
        binding.swipeRefresh.setOnRefreshListener {
            fetchTunnelData()
        }

        binding.btnOpenUrl.setOnClickListener {
            val url = currentTunnel?.url
            if (url != null) {
                openInWebView(url)
            }
        }

        binding.btnCopyUrl.setOnClickListener {
            val url = currentTunnel?.url
            if (url != null) {
                copyUrl(url)
            }
        }

        binding.btnCheckHealth.setOnClickListener {
            checkHealthManually()
        }

        binding.btnFetchNew.setOnClickListener {
            fetchTunnelData()
        }

        historyAdapter = HistoryAdapter { item ->
            val url = item.url
            if (url != null) {
                openInWebView(url)
            }
        }
        binding.rvHistory.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = historyAdapter
        }
    }

    private fun checkSetup() {
        if (!prefs.isSetupComplete()) {
            showSetup()
        } else {
            requestNotificationPermission()
            initializeFirebase()
            fetchTunnelData()
            startAutoRefresh()
        }
    }

    private fun showSetup() {
        setupLauncher.launch(Intent(this, SetupActivity::class.java))
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun initializeFirebase() {
        val url = prefs.getFirebaseUrl()
        if (url != null) {
            firebaseRepo = FirebaseRepository(url)
        }
    }

    private fun fetchTunnelData() {
        val repo = firebaseRepo
        if (repo == null) {
            binding.swipeRefresh.isRefreshing = false
            return
        }

        if (isFetching) return
        isFetching = true

        binding.swipeRefresh.isRefreshing = true
        binding.progressBar.visibility = View.VISIBLE
        binding.tvHealthStatus.text = "● Checking..."
        binding.tvHealthStatus.setTextColor(getColor(R.color.warning))

        lifecycleScope.launch {
            val tunnelResult = repo.getTunnelData()

            if (tunnelResult is FirebaseRepository.Result.Success) {
                val tunnel = tunnelResult.data
                val oldUrl = currentTunnel?.url
                currentTunnel = tunnel

                if (tunnel.url != null && tunnel.url != oldUrl && oldUrl != null) {
                    notificationHelper.showNewUrlNotification(tunnel.url)
                }

                if (tunnel.url != null) {
                    prefs.saveLastUrl(tunnel.url)
                }

                updateUI(tunnel)

                if (tunnel.url != null) {
                    checkHealthImmediately(tunnel.url)
                }

            } else if (tunnelResult is FirebaseRepository.Result.Error) {
                Toast.makeText(this@MainActivity, "Error: ${tunnelResult.message}", Toast.LENGTH_SHORT).show()
                showNoData()
            }

            val historyResult = repo.getHistory()

            if (historyResult is FirebaseRepository.Result.Success) {
                historyAdapter?.submitList(historyResult.data.take(10))
                binding.tvHistoryEmpty.visibility =
                    if (historyResult.data.isEmpty()) View.VISIBLE else View.GONE
            }

            binding.swipeRefresh.isRefreshing = false
            binding.progressBar.visibility = View.GONE
            isFetching = false
        }
    }

    private suspend fun checkHealthImmediately(url: String) {
        runOnUiThread {
            binding.tvHealthStatus.text = "● Checking..."
            binding.tvHealthStatus.setTextColor(getColor(R.color.warning))
        }

        val result = healthChecker.checkHealth(url)

        runOnUiThread {
            if (result is UrlHealthChecker.HealthResult.Healthy) {
                updateHealthUI(true)
            } else {
                updateHealthUI(false)
            }
        }
    }

    private fun checkHealthManually() {
        val url = currentTunnel?.url
        if (url == null) {
            Toast.makeText(this, "No URL to check", Toast.LENGTH_SHORT).show()
            return
        }

        binding.progressBar.visibility = View.VISIBLE
        binding.tvHealthStatus.text = "● Checking..."
        binding.tvHealthStatus.setTextColor(getColor(R.color.warning))

        lifecycleScope.launch {
            val result = healthChecker.checkHealth(url)

            binding.progressBar.visibility = View.GONE

            if (result is UrlHealthChecker.HealthResult.Healthy) {
                updateHealthUI(true)
                Toast.makeText(
                    this@MainActivity,
                    "Online (${result.responseTime}ms)",
                    Toast.LENGTH_SHORT
                ).show()
            } else if (result is UrlHealthChecker.HealthResult.Unhealthy) {
                updateHealthUI(false)
                Toast.makeText(
                    this@MainActivity,
                    "Offline: ${result.reason}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun updateUI(tunnel: TunnelData) {
        if (tunnel.url != null) {
            binding.layoutNoUrl.visibility = View.GONE
            binding.layoutCurrentUrl.visibility = View.VISIBLE

            binding.tvCurrentUrl.text = tunnel.url
            binding.tvTimestamp.text = "Created: ${tunnel.getDisplayTime()}"
            binding.tvStatus.text = "Status: ${tunnel.status}"
        } else {
            showNoData()
        }
    }

    private fun showNoData() {
        binding.layoutNoUrl.visibility = View.VISIBLE
        binding.layoutCurrentUrl.visibility = View.GONE
    }

    private fun updateHealthUI(isHealthy: Boolean) {
        if (isHealthy) {
            binding.tvHealthStatus.text = "● Online"
            binding.tvHealthStatus.setTextColor(getColor(R.color.success))
            binding.cardCurrentUrl.strokeColor = getColor(R.color.success)
        } else {
            binding.tvHealthStatus.text = "● Offline"
            binding.tvHealthStatus.setTextColor(getColor(R.color.error))
            binding.cardCurrentUrl.strokeColor = getColor(R.color.error)
        }
    }

    private fun startAutoRefresh() {
        lifecycleScope.launch {
            while (isActive) {
                delay(30_000)
                if (!isFetching) {
                    fetchTunnelData()
                }
            }
        }
    }

    private fun openInWebView(url: String) {
        val intent = Intent(this, WebViewActivity::class.java)
        intent.putExtra("url", url)
        startActivity(intent)
    }

    private fun copyUrl(url: String) {
        // Copy full URL with custom path
        val customPath = prefs.getCustomPath() ?: ""
        val fullUrl = if (customPath.isNotBlank()) {
            val cleanBase = url.trimEnd('/')
            val cleanPath = if (customPath.startsWith("/")) customPath else "/$customPath"
            cleanBase + cleanPath
        } else {
            url
        }

        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("URL", fullUrl)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, "Copied: $fullUrl", Toast.LENGTH_SHORT).show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_settings -> {
                showSetup()
                true
            }
            R.id.action_help -> {
                showHelp()
                true
            }
            R.id.action_about -> {
                showAbout()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun showHelp() {
        val customPath = prefs.getCustomPath() ?: "(not set)"

        val message = """
CURRENT SETTINGS
════════════════════════
Custom Path: $customPath

TROUBLESHOOTING
════════════════════════

No tunnel data found?
────────────────────────
1. Make sure Python script is running
2. Check Firebase URL is correct
3. Pull down to refresh

URL shows offline?
────────────────────────
1. Python script may have stopped
2. Tunnel may have expired
3. Local server not running

Firebase connection failed?
────────────────────────
1. Check internet connection
2. Verify Firebase URL

TIPS
════════════════════════
• Set custom path in Settings
• Open button uses custom path
• Copy button copies full URL
• WebView auto-updates URL
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Help")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showAbout() {
        val message = """
Tunnel Tracker Firebase v1.0

FEATURES
════════════════════════
• Real-time Firebase sync
• Custom open path
• Desktop/Mobile mode
• Download support
• Special links (tel, mailto, etc.)
• Auto URL updates
• Back button stays in WebView

WEBVIEW CONTROLS
════════════════════════
• ← Back: Previous page
• → Forward: Next page  
• ⌂ Home: Go to home URL
• Refresh: Get latest URL
• X button: Close WebView
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("About")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .setNeutralButton("Help") { _, _ -> showHelp() }
            .show()
    }
}

class HistoryAdapter(
    private val onItemClick: (HistoryItem) -> Unit
) : RecyclerView.Adapter<HistoryAdapter.HistoryViewHolder>() {

    private var items: List<HistoryItem> = ArrayList()

    fun submitList(newList: List<HistoryItem>) {
        items = newList
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val view = inflater.inflate(R.layout.item_url_history, parent, false)
        return HistoryViewHolder(view)
    }

    override fun onBindViewHolder(holder: HistoryViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class HistoryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvUrl: TextView = itemView.findViewById(R.id.tvUrl)
        private val tvTime: TextView = itemView.findViewById(R.id.tvTime)

        fun bind(item: HistoryItem) {
            tvUrl.text = item.url ?: "Unknown URL"
            tvTime.text = item.created_at ?: ""
            itemView.setOnClickListener { onItemClick(item) }
        }
    }
}