package com.android.kiosk.presentation.kiosk

import android.content.Context

class UserProfilePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("user_profiles", Context.MODE_PRIVATE)

    var profileNames: List<String>
        get() = (prefs.getStringSet("profile_names", emptySet()) ?: emptySet())
            .toList().sorted()
        set(v) { prefs.edit().putStringSet("profile_names", v.toSet()).apply() }

    fun getProfilePin(name: String): String =
        prefs.getString("pin_$name", "") ?: ""

    fun setProfilePin(name: String, pin: String) {
        prefs.edit().putString("pin_$name", pin).apply()
    }

    fun addProfile(name: String) {
        profileNames = (profileNames + name).distinct()
    }

    fun deleteProfile(name: String) {
        prefs.edit().remove("pin_$name").apply()
        profileNames = profileNames - name
        if (activeProfile == name) {
            activeProfile  = ""
            sessionStartMs = 0L
        }
    }

    var showProfileSelectorOnStart: Boolean
        get() = prefs.getBoolean("show_selector", false)
        set(v) { prefs.edit().putBoolean("show_selector", v).apply() }

    var sessionLimitMinutes: Int
        get() = prefs.getInt("session_limit_min", 0)
        set(v) { prefs.edit().putInt("session_limit_min", v).apply() }

    var activeProfile: String
        get() = prefs.getString("active_profile", "") ?: ""
        set(v) { prefs.edit().putString("active_profile", v).apply() }

    var sessionStartMs: Long
        get() = prefs.getLong("session_start_ms", 0L)
        set(v) { prefs.edit().putLong("session_start_ms", v).apply() }

    fun startSession(profileName: String) {
        activeProfile  = profileName
        sessionStartMs = System.currentTimeMillis()
    }

    fun endSession(): Long {
        val duration = if (sessionStartMs > 0) System.currentTimeMillis() - sessionStartMs else 0L
        activeProfile  = ""
        sessionStartMs = 0L
        return duration
    }

    fun isSessionExpired(): Boolean {
        val limit = sessionLimitMinutes
        if (limit <= 0 || sessionStartMs <= 0L) return false
        return System.currentTimeMillis() - sessionStartMs >= limit * 60_000L
    }
}
