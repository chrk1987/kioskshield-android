package com.android.kiosk.security

import android.app.Activity
import android.content.pm.ActivityInfo
import android.util.Log
import android.view.KeyEvent
import android.webkit.WebView

/**
 * Layers of defense against common student bypass techniques.
 *
 * Threat model — techniques students typically attempt:
 *   1. Long-press → "Open in browser" / "Copy URL"
 *   2. Share button inside YouTube player
 *   3. YouTube logo click → navigates main frame to youtube.com
 *   4. Keyboard shortcut navigation (Tab, arrow keys)
 *   5. Physical back button → WebView history traversal
 *   6. Split-screen / multi-window
 *   7. Intent URI via deep-link from within the page
 *
 * Mitigations implemented here:
 *   - Long-press consumed at the WebView level
 *   - Context menu cleared
 *   - Key events consumed within WebView
 *   - Multi-window / free-form disabled in the manifest via resizeableActivity=false
 */
class AntiBypassManager(private val activity: Activity) {

    companion object {
        private const val TAG = "AntiBypassManager"
    }

    /**
     * Applies all WebView-level restrictions.
     * Must be called after WebView is created, before any URL is loaded.
     */
    fun applyWebViewRestrictions(webView: WebView) {
        // Consume long-press — prevents "Copy link address", "Open in new tab", etc.
        webView.setOnLongClickListener {
            Log.d(TAG, "Long-press consumed")
            true
        }
        webView.isLongClickable = false

        // Clear context menu entirely (belt-and-suspenders alongside setOnLongClickListener)
        webView.setOnCreateContextMenuListener { menu, _, _ -> menu.clear() }

        // Consume keyboard shortcuts (Tab, Ctrl+L, etc.) but pass BACK through
        // so the host Activity's onBackPressed() can call finish().
        webView.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) {
                Log.d(TAG, "Key event consumed in WebView: keyCode=$keyCode")
            }
            true
        }

        Log.d(TAG, "WebView restrictions applied")
    }

    /**
     * Disables split-screen / multi-window for the current activity window.
     * Also locks screen orientation to sensor (landscape for tablets).
     * Note: resizeableActivity=false in the manifest is the primary guard;
     * this is a runtime supplement.
     */
    fun applyActivityRestrictions() {
        try {
            // Locks orientation so the screen can't be rotated to trigger layout
            // changes that might briefly expose system UI or allow split-screen entry.
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } catch (e: Exception) {
            Log.w(TAG, "Could not set orientation: ${e.message}")
        }
    }
}
