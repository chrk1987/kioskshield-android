package com.android.kiosk.presentation.player

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.util.Log
import android.view.View
import android.webkit.*
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.android.kiosk.R
import com.android.kiosk.domain.security.UrlGuard

/**
 * Hardened WebViewClient — every navigation request passes through isAllowed()
 * before the WebView is permitted to load it.
 *
 * Key design choices:
 *   • shouldOverrideUrlLoading — correct API for navigation blocking.
 *     shouldInterceptRequest runs on a background thread and is for resource
 *     modification, not page-level navigation control.
 *
 *   • Default-deny via UrlGuard — any URL not explicitly on the allowlist
 *     is blocked, including future YouTube URL patterns we haven't seen yet.
 *
 *   • SSL errors cancel the request — never call handler.proceed() for
 *     untrusted certificates.
 *
 *   • onBackPressed in the host Activity always calls finish(), never
 *     webView.goBack() — prevents traversal of WebView history which may
 *     contain redirect pages or partially-loaded blocked URLs.
 */
class SecureWebViewClient(
    private val context: Context,
    private val progressBar: ProgressBar,
    private val errorView: TextView
) : WebViewClient() {

    companion object {
        private const val TAG = "SecureWebViewClient"
    }

    // =========================================================================
    // NAVIGATION GATE — API 21+ (primary path)
    // =========================================================================

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url?.toString() ?: return true
        // Only gate the main frame. Sub-frame (iframe) navigations are YouTube's
        // internal player operations (segment loads, state updates, consent redirects)
        // and must not be blocked or the embed player breaks.
        if (!request.isForMainFrame) return false
        return blockOrAllow(url)
    }

    @Suppress("DEPRECATION")
    override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean {
        return blockOrAllow(url ?: return true)
    }

    private fun blockOrAllow(url: String): Boolean {
        if (UrlGuard.isAllowed(url)) return false  // false = let WebView load it

        val reason = UrlGuard.blockReason(url)
        Log.w(TAG, "NAV BLOCKED [$reason]: $url")
        Toast.makeText(context, reason, Toast.LENGTH_SHORT).show()
        return true  // true = consume event; WebView stays on current page
    }

    // =========================================================================
    // PAGE LIFECYCLE
    // =========================================================================

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        Log.d(TAG, "Page started: $url")
        progressBar.visibility = View.VISIBLE
        errorView.visibility = View.GONE
    }

    override fun onPageFinished(view: WebView, url: String) {
        super.onPageFinished(view, url)
        Log.d(TAG, "Page finished: $url")
        progressBar.visibility = View.GONE
    }

    // =========================================================================
    // ERROR HANDLING
    // =========================================================================

    override fun onReceivedError(
        view: WebView, request: WebResourceRequest, error: WebResourceError
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request.isForMainFrame) {
            Log.e(TAG, "Main frame error ${error.errorCode}: ${error.description}")
            progressBar.visibility = View.GONE
            showError(error.errorCode)
        }
    }

    @Suppress("DEPRECATION")
    override fun onReceivedError(
        view: WebView, errorCode: Int, description: String?, failingUrl: String?
    ) {
        Log.e(TAG, "Error $errorCode: $description @ $failingUrl")
        progressBar.visibility = View.GONE
        showError(errorCode)
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        Log.e(TAG, "SSL error — cancelling: $error")
        handler.cancel()   // NEVER call handler.proceed() — accepts invalid certs
        progressBar.visibility = View.GONE
        errorView.text = context.getString(R.string.error_ssl)
        errorView.visibility = View.VISIBLE
    }

    private fun showError(errorCode: Int) {
        val msg = context.getString(
            when (errorCode) {
                ERROR_HOST_LOOKUP, ERROR_CONNECT, ERROR_IO -> R.string.error_no_internet
                ERROR_TIMEOUT                              -> R.string.error_timeout
                ERROR_UNSUPPORTED_SCHEME                   -> R.string.error_invalid_url
                else                                       -> R.string.error_video_load_failed
            }
        )
        errorView.text = msg
        errorView.visibility = View.VISIBLE
    }
}
