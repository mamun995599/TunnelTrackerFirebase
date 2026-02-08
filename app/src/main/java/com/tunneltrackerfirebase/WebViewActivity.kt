package com.tunneltrackerfirebase

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.tunneltrackerfirebase.data.PreferencesManager
import com.tunneltrackerfirebase.databinding.ActivityWebviewBinding
import com.tunneltrackerfirebase.firebase.FirebaseRepository
import kotlinx.coroutines.launch

class WebViewActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWebviewBinding
    private lateinit var prefs: PreferencesManager

    private var currentUrl = ""
    private var homeUrl = ""
    private var baseTunnelUrl = ""
    private var customPath = ""
    private var isUrlBarVisible = false
    private var isDesktopMode = false
    private var isLocalNetworkMode = false  // NEW: Local network mode toggle

    private val desktopUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private var mobileUserAgent = ""

    private var pendingDownloadUrl: String? = null
    private var pendingDownloadMimeType: String? = null
    private var pendingDownloadFileName: String? = null

    private val urlCheckHandler = Handler(Looper.getMainLooper())
    private var urlCheckRunnable: Runnable? = null
    private var lastKnownTunnelUrl = ""

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            pendingDownloadUrl?.let { url ->
                startDownload(url, pendingDownloadMimeType, pendingDownloadFileName)
            }
        } else {
            Toast.makeText(this, "Storage permission required", Toast.LENGTH_LONG).show()
        }
        clearPendingDownload()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWebviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        prefs = PreferencesManager(this)

        baseTunnelUrl = intent.getStringExtra("url") ?: ""
        lastKnownTunnelUrl = baseTunnelUrl
        customPath = prefs.getCustomPath() ?: ""
        homeUrl = buildUrlWithPath(baseTunnelUrl, customPath)
        currentUrl = homeUrl

        setupUrlBar()
        setupWebView()
        setupDownloadListener()

        binding.urlBarLayout.visibility = View.GONE

        if (homeUrl.isNotBlank()) {
            binding.etUrl.setText(homeUrl)
            loadUrl(homeUrl)
        }

        startUrlUpdateChecker()
    }

    private fun buildUrlWithPath(baseUrl: String, path: String): String {
        if (baseUrl.isBlank()) return ""
        if (path.isBlank()) return baseUrl

        val uri = Uri.parse(baseUrl)
        val scheme = uri.scheme ?: "https"
        val host = uri.host ?: return baseUrl
        val port = if (uri.port != -1 && uri.port != 80 && uri.port != 443) ":${uri.port}" else ""
        val cleanPath = if (path.startsWith("/")) path else "/$path"

        return "$scheme://$host$port$cleanPath"
    }

    /**
     * Check if URL is a local network address
     */
    private fun isLocalNetworkUrl(url: String): Boolean {
        if (url.isBlank()) return false

        val uri = Uri.parse(url)
        val host = uri.host?.lowercase() ?: return false

        return host == "localhost" ||
                host == "127.0.0.1" ||
                host.startsWith("192.168.") ||
                host.startsWith("10.") ||
                host.matches(Regex("172\\.(1[6-9]|2[0-9]|3[0-1])\\..*")) ||
                host.endsWith(".local") ||
                host.endsWith(".lan") ||
                host.matches(Regex("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}"))
    }

    /**
     * Fix URL only when NOT in local network mode
     */
    private fun fixUrlIfNeeded(url: String): String {
        if (url.isBlank()) return url

        // If local network mode is ON, don't fix any URLs
        if (isLocalNetworkMode) {
            return url
        }

        // If it's a local network URL and we're NOT in local network mode,
        // try to fix it by replacing with tunnel URL
        if (isLocalNetworkUrl(url) && baseTunnelUrl.isNotBlank()) {
            val uri = Uri.parse(url)
            val path = uri.path ?: ""
            val query = uri.query?.let { "?$it" } ?: ""
            val fragment = uri.fragment?.let { "#$it" } ?: ""

            return buildUrlWithPath(baseTunnelUrl, path) + query + fragment
        }

        // If URL has :8080 for our tunnel domain, remove it
        if (baseTunnelUrl.isNotBlank()) {
            val tunnelHost = Uri.parse(baseTunnelUrl).host
            if (tunnelHost != null && url.contains(tunnelHost) && url.contains(":8080")) {
                return url.replace(":8080", "")
            }
        }

        // If URL is http but tunnel is https, convert it
        if (url.startsWith("http://") && baseTunnelUrl.startsWith("https://")) {
            val tunnelHost = Uri.parse(baseTunnelUrl).host
            if (tunnelHost != null && url.contains(tunnelHost)) {
                return url.replace("http://", "https://")
            }
        }

        return url
    }

    private fun startUrlUpdateChecker() {
        // Only check for updates when NOT in local network mode
        urlCheckRunnable = object : Runnable {
            override fun run() {
                if (!isLocalNetworkMode) {
                    checkForUrlUpdate()
                }
                urlCheckHandler.postDelayed(this, 15000)
            }
        }
        urlCheckHandler.postDelayed(urlCheckRunnable!!, 15000)
    }

    private fun checkForUrlUpdate() {
        if (isLocalNetworkMode) return

        val firebaseUrl = prefs.getFirebaseUrl() ?: return

        lifecycleScope.launch {
            try {
                val repo = FirebaseRepository(firebaseUrl)
                val result = repo.getTunnelData()

                if (result is FirebaseRepository.Result.Success) {
                    val newUrl = result.data.url

                    if (newUrl != null && newUrl != lastKnownTunnelUrl && newUrl.isNotBlank()) {
                        lastKnownTunnelUrl = newUrl
                        baseTunnelUrl = newUrl

                        val currentPath = extractPathFromUrl(currentUrl)
                        val newFullUrl = buildUrlWithPath(newUrl, currentPath)

                        runOnUiThread {
                            homeUrl = buildUrlWithPath(newUrl, customPath)
                            Toast.makeText(this@WebViewActivity, "Tunnel URL updated!", Toast.LENGTH_SHORT).show()
                            loadUrl(newFullUrl)
                        }
                    }
                }
            } catch (e: Exception) {
                // Ignore
            }
        }
    }

    private fun extractPathFromUrl(url: String): String {
        if (url.isBlank()) return ""
        return try {
            val uri = Uri.parse(url)
            val path = uri.path ?: ""
            val query = uri.query?.let { "?$it" } ?: ""
            val fragment = uri.fragment?.let { "#$it" } ?: ""
            path + query + fragment
        } catch (e: Exception) {
            ""
        }
    }

    private fun refreshWithLatestUrl() {
        // In local network mode, just reload
        if (isLocalNetworkMode) {
            binding.webView.reload()
            return
        }

        val firebaseUrl = prefs.getFirebaseUrl() ?: run {
            binding.webView.reload()
            return
        }

        Toast.makeText(this, "Checking for updates...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            try {
                val repo = FirebaseRepository(firebaseUrl)
                val result = repo.getTunnelData()

                if (result is FirebaseRepository.Result.Success) {
                    val newUrl = result.data.url

                    if (newUrl != null && newUrl.isNotBlank()) {
                        val urlChanged = newUrl != lastKnownTunnelUrl
                        lastKnownTunnelUrl = newUrl
                        baseTunnelUrl = newUrl
                        homeUrl = buildUrlWithPath(newUrl, customPath)

                        val currentPath = extractPathFromUrl(currentUrl)
                        val newFullUrl = if (currentPath.isNotBlank()) {
                            buildUrlWithPath(newUrl, currentPath)
                        } else {
                            homeUrl
                        }

                        runOnUiThread {
                            if (urlChanged) {
                                Toast.makeText(this@WebViewActivity, "URL updated!", Toast.LENGTH_SHORT).show()
                            }
                            loadUrl(newFullUrl)
                        }
                    } else {
                        runOnUiThread { binding.webView.reload() }
                    }
                } else {
                    runOnUiThread { binding.webView.reload() }
                }
            } catch (e: Exception) {
                runOnUiThread { binding.webView.reload() }
            }
        }
    }

    private fun setupUrlBar() {
        binding.etUrl.setText(currentUrl)

        binding.btnGo.setOnClickListener {
            navigateToUrl()
        }

        binding.etUrl.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                navigateToUrl()
                true
            } else {
                false
            }
        }

        binding.etUrl.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                binding.etUrl.selectAll()
            }
        }
    }

    private fun navigateToUrl() {
        var url = binding.etUrl.text.toString().trim()
        if (url.isBlank()) return

        // Add http:// for local addresses, https:// for others
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = if (isLocalNetworkUrl("http://$url")) {
                "http://$url"
            } else {
                "https://$url"
            }
        }

        hideKeyboard()
        loadUrl(url)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.etUrl.windowToken, 0)
        binding.etUrl.clearFocus()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        mobileUserAgent = binding.webView.settings.userAgentString

        binding.webView.settings.javaScriptEnabled = true
        binding.webView.settings.domStorageEnabled = true
        binding.webView.settings.loadWithOverviewMode = true
        binding.webView.settings.useWideViewPort = true
        binding.webView.settings.builtInZoomControls = true
        binding.webView.settings.displayZoomControls = false
        binding.webView.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        binding.webView.settings.allowFileAccess = true
        binding.webView.settings.allowContentAccess = true
        binding.webView.settings.setSupportMultipleWindows(false)
        binding.webView.settings.javaScriptCanOpenWindowsAutomatically = true
        binding.webView.settings.mediaPlaybackRequiresUserGesture = false
        binding.webView.settings.databaseEnabled = true
        binding.webView.settings.allowUniversalAccessFromFileURLs = true
        binding.webView.settings.allowFileAccessFromFileURLs = true

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(binding.webView, true)

        binding.webView.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return handleUrl(url)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return handleUrl(url ?: return false)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                binding.progressBar.visibility = View.VISIBLE
                if (url != null) {
                    currentUrl = url
                    binding.etUrl.setText(url)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                binding.progressBar.visibility = View.GONE
                if (url != null) {
                    currentUrl = url
                    binding.etUrl.setText(url)
                }
                invalidateOptionsMenu()
            }
        }

        binding.webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.progressBar.progress = newProgress
                binding.progressBar.visibility = if (newProgress == 100) View.GONE else View.VISIBLE
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                supportActionBar?.title = title ?: "Tunnel View"
            }
        }
    }

    private fun handleUrl(url: String): Boolean {
        // Handle special URL schemes
        when {
            url.startsWith("tel:") -> {
                openExternalIntent(Intent(Intent.ACTION_DIAL, Uri.parse(url)), "No phone app")
                return true
            }
            url.startsWith("mailto:") -> {
                openExternalIntent(Intent(Intent.ACTION_SENDTO, Uri.parse(url)), "No email app")
                return true
            }
            url.startsWith("sms:") || url.startsWith("smsto:") -> {
                openExternalIntent(Intent(Intent.ACTION_SENDTO, Uri.parse(url)), "No SMS app")
                return true
            }
            url.startsWith("geo:") -> {
                openExternalIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "No maps app")
                return true
            }
            url.startsWith("whatsapp:") -> {
                openExternalIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "WhatsApp not found")
                return true
            }
            url.startsWith("tg:") -> {
                openExternalIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "Telegram not found")
                return true
            }
            url.startsWith("market:") -> {
                openExternalIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "Play Store not found")
                return true
            }
            url.startsWith("intent:") -> {
                handleIntentUrl(url)
                return true
            }
            url.startsWith("blob:") || url.startsWith("data:") -> {
                return true
            }
        }

        // For http/https URLs
        if (url.startsWith("http://") || url.startsWith("https://")) {
            // If local network mode, allow all local URLs without fixing
            if (isLocalNetworkMode) {
                return false // Load in WebView
            }

            // Check if URL needs fixing
            val fixedUrl = fixUrlIfNeeded(url)
            if (fixedUrl != url) {
                loadUrl(fixedUrl)
                return true
            }
            return false // Load in WebView
        }

        // Try to open unknown schemes externally
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            if (intent.resolveActivity(packageManager) != null) {
                startActivity(intent)
                return true
            }
        } catch (e: Exception) {
            // Ignore
        }

        return false
    }

    private fun handleIntentUrl(url: String) {
        try {
            val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            if (intent.resolveActivity(packageManager) != null) {
                startActivity(intent)
            } else {
                intent.`package`?.let { pkg ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Cannot open link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExternalIntent(intent: Intent, errorMessage: String) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupDownloadListener() {
        binding.webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            showDownloadDialog(url, mimeType, fileName, contentLength)
        })
    }

    private fun showDownloadDialog(url: String, mimeType: String?, fileName: String, contentLength: Long) {
        val sizeText = if (contentLength > 0) {
            val sizeKB = contentLength / 1024
            if (sizeKB > 1024) String.format("%.2f MB", sizeKB / 1024.0) else "$sizeKB KB"
        } else "Unknown size"

        AlertDialog.Builder(this)
            .setTitle("Download File")
            .setMessage("File: $fileName\nSize: $sizeText\n\nSave to Downloads folder?")
            .setPositiveButton("Download") { _, _ ->
                checkPermissionAndDownload(url, mimeType, fileName)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun checkPermissionAndDownload(url: String, mimeType: String?, fileName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startDownload(url, mimeType, fileName)
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED) {
                startDownload(url, mimeType, fileName)
            } else {
                pendingDownloadUrl = url
                pendingDownloadMimeType = mimeType
                pendingDownloadFileName = fileName
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    private fun startDownload(url: String, mimeType: String?, fileName: String?) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
            val finalFileName = fileName ?: "download_${System.currentTimeMillis()}"

            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, finalFileName)
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            request.setTitle(finalFileName)
            request.setDescription("Downloading...")
            mimeType?.let { request.setMimeType(it) }
            request.setAllowedOverMetered(true)
            request.setAllowedOverRoaming(true)

            CookieManager.getInstance().getCookie(url)?.let {
                request.addRequestHeader("Cookie", it)
            }

            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Toast.makeText(this, "Download started: $finalFileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun clearPendingDownload() {
        pendingDownloadUrl = null
        pendingDownloadMimeType = null
        pendingDownloadFileName = null
    }

    private fun loadUrl(url: String) {
        // Only fix URL if NOT in local network mode
        val finalUrl = if (isLocalNetworkMode) url else fixUrlIfNeeded(url)
        currentUrl = finalUrl
        binding.etUrl.setText(finalUrl)
        binding.webView.loadUrl(finalUrl)
    }

    private fun toggleUrlBar() {
        isUrlBarVisible = !isUrlBarVisible
        binding.urlBarLayout.visibility = if (isUrlBarVisible) View.VISIBLE else View.GONE
        if (!isUrlBarVisible) hideKeyboard()
        invalidateOptionsMenu()
    }

    private fun toggleDesktopMode() {
        isDesktopMode = !isDesktopMode
        binding.webView.settings.userAgentString = if (isDesktopMode) desktopUserAgent else mobileUserAgent
        binding.webView.settings.useWideViewPort = true
        binding.webView.settings.loadWithOverviewMode = true
        Toast.makeText(this, if (isDesktopMode) "Desktop Mode" else "Mobile Mode", Toast.LENGTH_SHORT).show()
        binding.webView.reload()
        invalidateOptionsMenu()
    }

    private fun toggleLocalNetworkMode() {
        isLocalNetworkMode = !isLocalNetworkMode

        if (isLocalNetworkMode) {
            Toast.makeText(this, "Local Network Mode ON\nYou can access localhost, 192.168.x.x, etc.", Toast.LENGTH_LONG).show()

            // Show URL bar so user can enter local addresses
            isUrlBarVisible = true
            binding.urlBarLayout.visibility = View.VISIBLE
        } else {
            Toast.makeText(this, "Local Network Mode OFF\nTunnel URLs will be used", Toast.LENGTH_SHORT).show()
        }

        invalidateOptionsMenu()
    }

    private fun goBack() {
        if (binding.webView.canGoBack()) {
            binding.webView.goBack()
        } else {
            Toast.makeText(this, "No page to go back", Toast.LENGTH_SHORT).show()
        }
    }

    private fun goForward() {
        if (binding.webView.canGoForward()) {
            binding.webView.goForward()
        } else {
            Toast.makeText(this, "No page to go forward", Toast.LENGTH_SHORT).show()
        }
    }

    private fun goHome() {
        if (isLocalNetworkMode) {
            // In local network mode, just reload current page
            binding.webView.reload()
        } else if (homeUrl.isNotBlank()) {
            loadUrl(homeUrl)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_webview, menu)
        menu.findItem(R.id.action_show_url_bar)?.isChecked = isUrlBarVisible
        menu.findItem(R.id.action_desktop_mode)?.isChecked = isDesktopMode
        menu.findItem(R.id.action_local_network_mode)?.isChecked = isLocalNetworkMode
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_back)?.isEnabled = binding.webView.canGoBack()
        menu.findItem(R.id.action_forward)?.isEnabled = binding.webView.canGoForward()
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> { finish(); true }
            R.id.action_refresh -> { refreshWithLatestUrl(); true }
            R.id.action_back -> { goBack(); true }
            R.id.action_forward -> { goForward(); true }
            R.id.action_home -> { goHome(); true }
            R.id.action_show_url_bar -> { toggleUrlBar(); true }
            R.id.action_desktop_mode -> { toggleDesktopMode(); true }
            R.id.action_local_network_mode -> { toggleLocalNetworkMode(); true }
            R.id.action_copy_url -> {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("URL", currentUrl))
                Toast.makeText(this, "URL copied!", Toast.LENGTH_SHORT).show()
                true
            }
            R.id.action_open_browser -> {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl))) }
                catch (e: Exception) { Toast.makeText(this, "Cannot open browser", Toast.LENGTH_SHORT).show() }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onBackPressed() {
        if (binding.webView.canGoBack()) {
            binding.webView.goBack()
        }
        // Don't close - only X button closes
    }

    override fun onDestroy() {
        urlCheckRunnable?.let { urlCheckHandler.removeCallbacks(it) }
        binding.webView.stopLoading()
        binding.webView.destroy()
        super.onDestroy()
    }
}