package com.android.kiosk.presentation.kiosk

import android.graphics.Bitmap
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.android.kiosk.R

class KioskWebViewActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var tvUrl: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var kioskSettings: KioskSettingsPrefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_kiosk_browser)
        supportActionBar?.hide()
        kioskSettings = KioskSettingsPrefs(this)

        webView     = findViewById(R.id.webview)
        tvUrl       = findViewById(R.id.tv_browser_url)
        progressBar = findViewById(R.id.browser_progress)

        setupWebView()
        setupToolbar()

        val home = kioskSettings.browserHomeUrl.ifBlank { "about:blank" }
        webView.loadUrl(home)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else finish()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun setupToolbar() {
        findViewById<ImageButton>(R.id.btn_browser_back).setOnClickListener {
            if (webView.canGoBack()) webView.goBack() else finish()
        }
        findViewById<ImageButton>(R.id.btn_browser_reload).setOnClickListener {
            webView.reload()
        }
        findViewById<ImageButton>(R.id.btn_browser_close).setOnClickListener {
            finish()
        }
    }

    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (!isUrlAllowed(url)) {
                    Toast.makeText(
                        this@KioskWebViewActivity,
                        "This URL is not permitted by the Kiosk administrator",
                        Toast.LENGTH_SHORT
                    ).show()
                    return true  // block navigation
                }
                return false  // allow
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                progressBar.visibility = View.VISIBLE
                tvUrl.text = url ?: ""
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progressBar.visibility = View.GONE
                tvUrl.text = url ?: ""
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progressBar.progress = newProgress
                if (newProgress == 100) progressBar.visibility = View.GONE
            }
        }
    }

    /** Returns true if [url] is allowed under the configured prefix whitelist. Empty whitelist = allow all. */
    private fun isUrlAllowed(url: String): Boolean {
        val allowed = kioskSettings.browserAllowedUrls
        if (allowed.isEmpty()) return true
        return allowed.any { prefix -> url.startsWith(prefix, ignoreCase = true) }
    }
}
