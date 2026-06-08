package com.android.kiosk.presentation.kiosk

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Periodically fires via AlarmManager and relaunches KioskHomeActivity if the kiosk app
 * is no longer in the foreground (crashed, killed, or accidentally closed).
 *
 * Scheduling: call schedule() on boot and when the admin enables this feature.
 * Cancel:     call cancel() when the admin disables this feature.
 */
class CrashWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val prefs = CrashWatchdogPrefs(context)
        if (!prefs.watchdogEnabled) return

        if (!isKioskForeground(context)) {
            context.startActivity(
                Intent(context, KioskHomeActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            )
        }
    }

    private fun isKioskForeground(context: Context): Boolean {
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 15_000L, now)
            if (stats.isNullOrEmpty()) true
            else stats.maxByOrNull { it.lastTimeUsed }?.packageName == context.packageName
        } catch (_: Exception) { true }
    }

    companion object {
        private const val ACTION_WATCHDOG_CHECK = "com.android.kiosk.WATCHDOG_CHECK"
        private const val REQUEST_CODE = 9001

        fun schedule(context: Context, intervalMinutes: Int = 1) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intervalMs = intervalMinutes.coerceAtLeast(1) * 60_000L
            am.setRepeating(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + intervalMs,
                intervalMs,
                buildPendingIntent(context)
            )
        }

        fun cancel(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(buildPendingIntent(context))
        }

        private fun buildPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, CrashWatchdogReceiver::class.java)
                .setAction(ACTION_WATCHDOG_CHECK)
            return PendingIntent.getBroadcast(
                context, REQUEST_CODE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
