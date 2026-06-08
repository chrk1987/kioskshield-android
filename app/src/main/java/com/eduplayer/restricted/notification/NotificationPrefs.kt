package com.android.kiosk.notification

import android.content.Context
import android.content.SharedPreferences

class NotificationPrefs(context: Context) {

    companion object {
        private const val PREFS_NAME              = "edu_notifications"
        const val DEFAULT_INACTIVE_HOURS          = 2
        const val DEFAULT_PIN_FAIL_THRESHOLD      = 3
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isEnabled: Boolean
        get()      = prefs.getBoolean("enabled", false)
        set(v)     { prefs.edit().putBoolean("enabled", v).apply() }

    var logsEnabled: Boolean
        get()      = prefs.getBoolean("logs_enabled", true)
        set(v)     { prefs.edit().putBoolean("logs_enabled", v).apply() }

    fun isMonitoringNeeded(): Boolean = isEnabled || logsEnabled

    var deviceOwnerProtectionEnabled: Boolean
        get()      = prefs.getBoolean("device_owner_protection", false)
        set(v)     { prefs.edit().putBoolean("device_owner_protection", v).apply() }

    var studentName: String
        get()      = prefs.getString("student_name", "Student") ?: "Student"
        set(v)     { prefs.edit().putString("student_name", v).apply() }

    var recipientEmail: String
        get()      = prefs.getString("recipient_email", "") ?: ""
        set(v)     { prefs.edit().putString("recipient_email", v).apply() }

    var fromEmail: String
        get()      = prefs.getString("from_email", "noreply@eduplayer.app") ?: "noreply@eduplayer.app"
        set(v)     { prefs.edit().putString("from_email", v).apply() }

    var sendGridApiKey: String
        get()      = prefs.getString("sendgrid_api_key", "") ?: ""
        set(v)     { prefs.edit().putString("sendgrid_api_key", v).apply() }

    var notifyBypass: Boolean
        get()      = prefs.getBoolean("notify_bypass", true)
        set(v)     { prefs.edit().putBoolean("notify_bypass", v).apply() }

    var notifyInactive: Boolean
        get()      = prefs.getBoolean("notify_inactive", true)
        set(v)     { prefs.edit().putBoolean("notify_inactive", v).apply() }

    var notifyPinFail: Boolean
        get()      = prefs.getBoolean("notify_pin_fail", true)
        set(v)     { prefs.edit().putBoolean("notify_pin_fail", v).apply() }

    /** Numeric part of the inactivity threshold (hours or minutes depending on unit). */
    var inactiveThresholdValue: Int
        get()      = prefs.getInt("inactive_threshold_hours", DEFAULT_INACTIVE_HOURS)
        set(v)     { prefs.edit().putInt("inactive_threshold_hours", v).apply() }

    /** "hours" or "minutes" */
    var inactiveThresholdUnit: String
        get()      = prefs.getString("inactive_threshold_unit", "hours") ?: "hours"
        set(v)     { prefs.edit().putString("inactive_threshold_unit", v).apply() }

    val inactiveThresholdMs: Long
        get()      = if (inactiveThresholdUnit == "minutes")
            inactiveThresholdValue * 60_000L
        else
            inactiveThresholdValue * 3_600_000L

    var lastInactivityEmailMs: Long
        get()      = prefs.getLong("last_inactivity_email_ms", 0L)
        set(v)     { prefs.edit().putLong("last_inactivity_email_ms", v).apply() }

    var pinFailThreshold: Int
        get()      = prefs.getInt("pin_fail_threshold", DEFAULT_PIN_FAIL_THRESHOLD)
        set(v)     { prefs.edit().putInt("pin_fail_threshold", v).apply() }

    var lastActiveMs: Long
        get()      = prefs.getLong("last_active_ms", 0L)
        set(v)     { prefs.edit().putLong("last_active_ms", v).apply() }

    var pinFailCount: Int
        get()      = prefs.getInt("pin_fail_count", 0)
        set(v)     { prefs.edit().putInt("pin_fail_count", v).apply() }

    fun isConfigured(): Boolean =
        isEnabled && recipientEmail.isNotBlank() && sendGridApiKey.isNotBlank()
}
