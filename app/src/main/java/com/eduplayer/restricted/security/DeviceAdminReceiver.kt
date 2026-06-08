package com.android.kiosk.security

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Device Admin Receiver — enables MDM / kiosk capabilities.
 *
 * ── Activation (test environment) ─────────────────────────────────────────
 * Set as Device Owner via ADB (factory-reset device required):
 *   adb shell dpm set-device-owner \
 *       com.android.kiosk/.security.EduDeviceAdminReceiver
 *
 * ── Production ────────────────────────────────────────────────────────────
 * Deploy via EMM/MDM platform (e.g., Google Workspace, Intune, VMware AirWatch).
 * Use zero-touch enrollment or QR code provisioning for dedicated-device setup.
 *
 * ── Capabilities unlocked as Device Owner ─────────────────────────────────
 *   - Lock Task Mode (true kiosk — disables Home, Recents, status bar)
 *   - setLockTaskPackages() — allowlist apps allowed in lock task
 *   - setStatusBarDisabled() — fully collapse/lock status bar
 *   - addUserRestriction(DISALLOW_SAFE_BOOT)
 *   - addUserRestriction(DISALLOW_FACTORY_RESET)
 *   - addUserRestriction(DISALLOW_ADD_USER)
 *   - setPackagesSuspended() — suspend YouTube, Chrome, etc.
 *   - setScreenCaptureDisabled() — block screenshots
 *   - setKeyguardDisabled() — remove lock screen on dedicated devices
 */
class EduDeviceAdminReceiver : DeviceAdminReceiver() {

    companion object {
        private const val TAG = "EduDeviceAdmin"
    }

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "Device admin ENABLED")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.i(TAG, "Device admin DISABLED")
    }

    override fun onLockTaskModeEntering(context: Context, intent: Intent, pkg: String) {
        super.onLockTaskModeEntering(context, intent, pkg)
        Log.i(TAG, "Lock Task Mode entering: $pkg")
    }

    override fun onLockTaskModeExiting(context: Context, intent: Intent) {
        super.onLockTaskModeExiting(context, intent)
        Log.w(TAG, "Lock Task Mode EXITED — audit event")
    }
}
