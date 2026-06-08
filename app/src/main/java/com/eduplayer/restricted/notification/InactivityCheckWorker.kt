package com.android.kiosk.notification

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class InactivityCheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        private const val TAG       = "InactivityWorker"
        const val WORK_NAME         = "edu_inactivity_check"
    }

    override suspend fun doWork(): Result {
        val prefs    = NotificationPrefs(applicationContext)
        val emailMgr = EmailNotificationManager(applicationContext)

        if (!prefs.isConfigured() || !prefs.notifyInactive) return Result.success()

        val lastActive = prefs.lastActiveMs
        if (lastActive == 0L) {
            prefs.lastActiveMs = System.currentTimeMillis()
            return Result.success()
        }

        val now         = System.currentTimeMillis()
        val inactiveMs  = now - lastActive
        val thresholdMs = prefs.inactiveThresholdMs

        if (inactiveMs >= thresholdMs && prefs.lastInactivityEmailMs < lastActive) {
            val h        = inactiveMs / 3_600_000
            val m        = (inactiveMs % 3_600_000) / 60_000
            val duration = if (h > 0) "${h}h ${m}m" else "${m}m"
            Log.i(TAG, "Inactivity: $duration since last use")
            emailMgr.sendEvent(
                emailMgr.buildEvent(
                    EmailNotificationManager.EventType.INACTIVE,
                    "EduPlayer not used for $duration"
                )
            )
            prefs.lastInactivityEmailMs = now
        }

        return Result.success()
    }
}
