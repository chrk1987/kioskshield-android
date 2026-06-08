package com.android.kiosk.security

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController

/**
 * Manages Lock Task Mode (kiosk mode) for the student player screen.
 *
 * Lock Task Mode requirements:
 *   The app must be set as Device Owner OR the package must be allowlisted
 *   for lock task by a Device Owner app via DevicePolicyManager.setLockTaskPackages().
 *
 * To activate Device Owner via ADB (test only — production uses MDM):
 *   adb shell dpm set-device-owner com.android.kiosk/.security.EduDeviceAdminReceiver
 *
 * What Lock Task Mode provides:
 *   - Status bar collapsed and restricted
 *   - Recent Apps button disabled
 *   - Home button disabled
 *   - Cannot switch to other apps
 *   - Cannot access notification shade
 */
class KioskManager(private val activity: Activity) {

    companion object {
        private const val TAG = "KioskManager"
    }

    fun enterKioskMode() {
        try {
            if (!isInLockTaskMode()) {
                activity.startLockTask()
                Log.i(TAG, "Lock Task Mode started")
            }
        } catch (e: Exception) {
            // Device not enrolled — Lock Task not available in this mode.
            // hideSystemUI() still provides a soft barrier against casual navigation.
            Log.w(TAG, "Lock Task Mode unavailable: ${e.message}")
        }
        hideSystemUI()
    }

    fun exitKioskMode() {
        try {
            activity.stopLockTask()
            Log.i(TAG, "Lock Task Mode stopped")
        } catch (e: Exception) {
            Log.w(TAG, "stopLockTask failed: ${e.message}")
        }
    }

    fun isInLockTaskMode(): Boolean {
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        } else {
            @Suppress("DEPRECATION")
            am.isInLockTaskMode
        }
    }

    /** Shows status bar and navigation bar (exits immersive mode). */
    @Suppress("DEPRECATION")
    fun showSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.window.insetsController?.show(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
        } else {
            activity.window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    /** Hides status bar and navigation bar in immersive sticky mode. */
    @Suppress("DEPRECATION")
    fun hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.window.insetsController?.apply {
                hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            activity.window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        }
    }
}
