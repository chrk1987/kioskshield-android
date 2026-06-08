package com.android.kiosk.presentation.player

import android.net.Uri
import android.os.Message
import android.util.Log
import android.view.View
import android.webkit.*
import android.widget.ProgressBar

/**
 * Hardened WebChromeClient — blocks JS dialogs, popups, file chooser,
 * and geolocation, all of which could be misused to escape the sandbox.
 */
class SecureChromeClient(private val progressBar: ProgressBar) : WebChromeClient() {

    companion object {
        private const val TAG = "SecureChromeClient"
    }

    // Block all JS dialogs — phishing overlays mimic OS dialogs to confuse users.
    override fun onJsAlert(view: WebView, url: String?, msg: String?, result: JsResult?): Boolean {
        Log.w(TAG, "JS alert blocked from: $url")
        result?.cancel()
        return true
    }

    override fun onJsConfirm(view: WebView, url: String?, msg: String?, result: JsResult?): Boolean {
        Log.w(TAG, "JS confirm blocked from: $url")
        result?.cancel()
        return true
    }

    override fun onJsPrompt(
        view: WebView, url: String?, msg: String?, default: String?, result: JsPromptResult?
    ): Boolean {
        Log.w(TAG, "JS prompt blocked from: $url")
        result?.cancel()
        return true
    }

    // Block popups — related video links open target="_blank" windows.
    override fun onCreateWindow(
        view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?
    ): Boolean {
        Log.w(TAG, "Popup window blocked (isDialog=$isDialog, userGesture=$isUserGesture)")
        return false
    }

    // Block file chooser — prevents upload dialogs that could expose file system.
    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams?
    ): Boolean {
        Log.w(TAG, "File chooser blocked")
        filePathCallback.onReceiveValue(null)
        return true
    }

    // Block geolocation — YouTube requests location for regional content.
    override fun onGeolocationPermissionsShowPrompt(
        origin: String?, callback: GeolocationPermissions.Callback?
    ) {
        Log.w(TAG, "Geolocation blocked for: $origin")
        callback?.invoke(origin, false, false)
    }

    // Block permission requests (camera, microphone).
    override fun onPermissionRequest(request: PermissionRequest?) {
        Log.w(TAG, "Permission request denied: ${request?.resources?.toList()}")
        request?.deny()
    }

    // Progress bar tied to Chromium's load progress (more accurate than onPageStarted/Finished).
    override fun onProgressChanged(view: WebView, newProgress: Int) {
        super.onProgressChanged(view, newProgress)
        progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
    }
}
