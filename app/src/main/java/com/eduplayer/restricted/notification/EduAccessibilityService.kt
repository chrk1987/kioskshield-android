package com.android.kiosk.notification

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.android.kiosk.notification.urlpolicy.InAppUrlBlocker
import com.android.kiosk.notification.urlpolicy.InAppUrlPolicyStore
import com.android.kiosk.presentation.kiosk.KioskSettingsPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class EduAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "EduA11yService"
        private const val NAV_COOLDOWN_MS = 2_000L
        private const val BLOCK_COOLDOWN_MS = 400L  // separate, shorter cooldown for blocked-app enforcement

        const val ACTION_APP_BLOCKED      = "com.android.kiosk.ACTION_APP_BLOCKED"
        const val EXTRA_BLOCKED_APP_NAME  = "blocked_app_name"

        private val APPINFO_CLASSES = listOf(
            "InstalledAppDetails",
            "AppInfoDashboard",
            "AppInfo"
        )

        // SystemUI class keywords that indicate notification shade / QS panel expanding
        private val SYSTEMUI_SHADE_KEYWORDS = listOf(
            "NotificationShade", "NotificationPanel", "QuickSettings", "QSPanel",
            "ShadeViewController", "NotificationStackScroll", "ShadeContainerView",
            "StatusBarWindowView", "PanelView", "KeyguardBouncer"
        )

        // SystemUI class keywords that indicate the recent-apps / overview screen
        private val SYSTEMUI_RECENTS_KEYWORDS = listOf(
            "RecentsActivity", "RecentsView", "OverviewActivity", "TaskStackView",
            "TaskView", "FallbackRecentsActivity", "LauncherActivity"
        )

        // Harmless system overlays — do NOT navigate away for these
        private val SYSTEMUI_ALLOWED_KEYWORDS = listOf(
            "Volume", "Toast", "BatteryWarning", "ChargingAnimation",
            "Screenshot", "Brightness", "AlertDialog", "GlobalActions",
            "SysUiDialog", "BiometricPrompt", "FingerprintDialog"
        )

        // OEM launcher packages that may host the recent-apps overview
        private val RECENTS_PACKAGES = setOf(
            "com.samsung.android.app.taskedge",
            "com.android.launcher3",
            "com.sec.android.app.launcher",
            "com.samsung.android.app.nexushome"
        )

        private val SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.samsung.android.settings"
        )

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val component = "${context.packageName}/${EduAccessibilityService::class.java.name}"
            return flat.split(":").any { it.equals(component, ignoreCase = true) }
        }
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var prefs: NotificationPrefs
    private lateinit var kioskPrefs: KioskSettingsPrefs
    private lateinit var emailMgr: EmailNotificationManager
    private var lastNavMs = 0L
    private var lastAlertMs = 0L
    private var lastBlockMs = 0L  // independent cooldown for blocked-app enforcement
    private var inAppUrlBlocker: InAppUrlBlocker? = null

    override fun onServiceConnected() {
        prefs = NotificationPrefs(this)
        kioskPrefs = KioskSettingsPrefs(this)
        emailMgr = EmailNotificationManager(this)
        inAppUrlBlocker = InAppUrlBlocker(this, InAppUrlPolicyStore(this), scope)
        Log.i(TAG, "Accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // In-app URL policy (Clock → Help & feedback). Runs first: it needs content-change
        // events, which the handlers below deliberately ignore.
        inAppUrlBlocker?.onEvent(event)

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: ""

        // Never block our own kiosk app
        if (pkg == packageName) return

        when {
            pkg in kioskPrefs.blockedApps -> enforceBlock(pkg)
            pkg in SETTINGS_PACKAGES -> handleSettingsWindow(event, cls)
            pkg == "com.android.systemui" -> handleSystemUiWindow(cls)
            pkg in RECENTS_PACKAGES -> navigateHome("Recents blocked ($pkg)")
        }
    }

    // -------------------------------------------------------------------------

    private fun handleSettingsWindow(event: AccessibilityEvent, cls: String) {
        val windowText = event.text?.joinToString(" ") ?: ""

        val isAppInfo = APPINFO_CLASSES.any { cls.contains(it, ignoreCase = true) } ||
            windowText.contains("EduPlayer", ignoreCase = true) ||
            windowText.contains(MonitoringService.APP_PACKAGE, ignoreCase = true)

        val isResetPrefs =
            cls.contains("ResetAppPreferences", ignoreCase = true) ||
            windowText.contains("Reset app preferences", ignoreCase = true)

        if (!isAppInfo && !isResetPrefs) return

        Log.w(TAG, "Settings blocked — class=$cls text=\"$windowText\"")
        throttledBack()

        if (isAppInfo && prefs.notifyBypass) {
            val now = System.currentTimeMillis()
            if (now - lastAlertMs > 10_000L) {
                lastAlertMs = now
                scope.launch {
                    emailMgr.sendEvent(
                        emailMgr.buildEvent(
                            EmailNotificationManager.EventType.BYPASS,
                            "Attempt to open App Info / Settings for EduPlayer was blocked"
                        )
                    )
                }
            }
        }
    }

    private fun handleSystemUiWindow(cls: String) {
        if (SYSTEMUI_ALLOWED_KEYWORDS.any { cls.contains(it, ignoreCase = true) }) return

        val isShade = SYSTEMUI_SHADE_KEYWORDS.any { cls.contains(it, ignoreCase = true) }
        val isRecents = SYSTEMUI_RECENTS_KEYWORDS.any { cls.contains(it, ignoreCase = true) }

        if (isShade) {
            Log.w(TAG, "Notification shade blocked: $cls")
            navigateHome("Shade blocked")
        } else if (isRecents) {
            Log.w(TAG, "Recents blocked: $cls")
            navigateHome("Recents blocked")
        }
    }

    // -------------------------------------------------------------------------

    private fun enforceBlock(pkg: String) {
        val now = System.currentTimeMillis()
        if (now - lastBlockMs < BLOCK_COOLDOWN_MS) return
        lastBlockMs = now

        val appName = try {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(pkg, 0)
            ).toString()
        } catch (e: Exception) { pkg }

        // Broadcast to KioskHomeActivity — foreground activity shows Toast reliably
        sendBroadcast(Intent(ACTION_APP_BLOCKED).apply {
            putExtra(EXTRA_BLOCKED_APP_NAME, appName)
            setPackage(packageName)
        })

        Log.w(TAG, "Blocked app kicked: $pkg ($appName)")
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun navigateHome(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastNavMs < NAV_COOLDOWN_MS) return
        lastNavMs = now
        Log.w(TAG, reason)
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun throttledBack() {
        val now = System.currentTimeMillis()
        if (now - lastNavMs < NAV_COOLDOWN_MS) return
        lastNavMs = now
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        inAppUrlBlocker?.release()
        scope.cancel()
        super.onDestroy()
    }
}
