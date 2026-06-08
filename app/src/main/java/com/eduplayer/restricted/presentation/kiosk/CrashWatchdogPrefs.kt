package com.android.kiosk.presentation.kiosk

import android.content.Context

class CrashWatchdogPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("crash_watchdog", Context.MODE_PRIVATE)

    var watchdogEnabled: Boolean
        get() = prefs.getBoolean("watchdog_enabled", false)
        set(v) { prefs.edit().putBoolean("watchdog_enabled", v).apply() }

    var checkIntervalMinutes: Int
        get() = prefs.getInt("check_interval_min", 1)
        set(v) { prefs.edit().putInt("check_interval_min", v).apply() }
}
