package com.android.kiosk

import android.app.Application
import android.webkit.WebView
import androidx.appcompat.app.AppCompatDelegate
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.android.kiosk.notification.InactivityCheckWorker
import java.util.concurrent.TimeUnit

class EduPlayerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Apply saved dark theme before any activity inflates its layout.
        // Runs once per process — affects KioskHomeActivity AND all sub-apps.
        val dark = getSharedPreferences("kiosk_display", MODE_PRIVATE)
            .getBoolean("dark_theme", false)
        AppCompatDelegate.setDefaultNightMode(
            if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
        WebView.setWebContentsDebuggingEnabled(false)
        scheduleInactivityCheck()
    }

    private fun scheduleInactivityCheck() {
        val request = PeriodicWorkRequestBuilder<InactivityCheckWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            InactivityCheckWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
