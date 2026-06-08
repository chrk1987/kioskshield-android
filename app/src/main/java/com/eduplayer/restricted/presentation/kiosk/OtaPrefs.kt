package com.android.kiosk.presentation.kiosk

import android.content.Context
import java.io.File

class OtaPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("ota_prefs", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }

    var updateUrl: String
        get() = prefs.getString("update_url", "") ?: ""
        set(v) { prefs.edit().putString("update_url", v).apply() }

    /** Minimum hours between automatic background checks. Default 24 h. */
    var checkIntervalHours: Int
        get() = prefs.getInt("check_interval_h", 24)
        set(v) { prefs.edit().putInt("check_interval_h", v).apply() }

    var lastCheckMs: Long
        get() = prefs.getLong("last_check_ms", 0L)
        set(v) { prefs.edit().putLong("last_check_ms", v).apply() }

    // ── Pending update info (populated when server reports a newer version) ──

    var pendingVersionCode: Int
        get() = prefs.getInt("pending_code", 0)
        set(v) { prefs.edit().putInt("pending_code", v).apply() }

    var pendingVersionName: String
        get() = prefs.getString("pending_name", "") ?: ""
        set(v) { prefs.edit().putString("pending_name", v).apply() }

    var pendingApkUrl: String
        get() = prefs.getString("pending_apk_url", "") ?: ""
        set(v) { prefs.edit().putString("pending_apk_url", v).apply() }

    var pendingReleaseNotes: String
        get() = prefs.getString("pending_notes", "") ?: ""
        set(v) { prefs.edit().putString("pending_notes", v).apply() }

    // ── Rollback backup ────────────────────────────────────────────────────

    var backupApkPath: String
        get() = prefs.getString("backup_apk_path", "") ?: ""
        set(v) { prefs.edit().putString("backup_apk_path", v).apply() }

    var backupVersionName: String
        get() = prefs.getString("backup_version_name", "") ?: ""
        set(v) { prefs.edit().putString("backup_version_name", v).apply() }

    fun hasPendingUpdate() = pendingVersionCode > 0 && pendingApkUrl.isNotEmpty()

    fun hasBackup() = backupApkPath.isNotEmpty() && File(backupApkPath).exists()

    fun clearPending() {
        prefs.edit()
            .remove("pending_code")
            .remove("pending_name")
            .remove("pending_apk_url")
            .remove("pending_notes")
            .apply()
    }
}
