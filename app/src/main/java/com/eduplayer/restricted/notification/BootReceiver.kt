package com.android.kiosk.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.android.kiosk.presentation.kiosk.CrashWatchdogPrefs
import com.android.kiosk.presentation.kiosk.CrashWatchdogReceiver
import com.android.kiosk.presentation.kiosk.KioskHomeActivity

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = NotificationPrefs(context)
        if (prefs.isMonitoringNeeded()) MonitoringService.start(context)
        val watchdogPrefs = CrashWatchdogPrefs(context)
        if (watchdogPrefs.watchdogEnabled) {
            CrashWatchdogReceiver.schedule(context, watchdogPrefs.checkIntervalMinutes)
        }
        context.startActivity(
            Intent(context, KioskHomeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        )
    }
}
