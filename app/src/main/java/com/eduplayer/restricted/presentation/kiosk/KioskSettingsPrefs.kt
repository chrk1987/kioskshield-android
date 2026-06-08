package com.android.kiosk.presentation.kiosk

import android.content.Context

class KioskSettingsPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("kiosk_settings", Context.MODE_PRIVATE)

    /** Keep screen permanently on while Kiosk is in the foreground. Default true. */
    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", true)
        set(v) { prefs.edit().putBoolean("keep_screen_on", v).apply() }

    /** Hide status bar + navigation bar (immersive sticky). */
    var immersiveMode: Boolean
        get() = prefs.getBoolean("immersive_mode", false)
        set(v) { prefs.edit().putBoolean("immersive_mode", v).apply() }

    /** FLAG_SECURE — prevent screenshots and screen recording. */
    var screenshotBlock: Boolean
        get() = prefs.getBoolean("screenshot_block", false)
        set(v) { prefs.edit().putBoolean("screenshot_block", v).apply() }

    /** 0 = auto-rotate, 1 = portrait, 2 = landscape. Default portrait. */
    var orientation: Int
        get() = prefs.getInt("orientation", 1)
        set(v) { prefs.edit().putInt("orientation", v).apply() }

    /** Human-readable device label shown in the header. */
    var deviceName: String
        get() = prefs.getString("device_name", "") ?: ""
        set(v) { prefs.edit().putString("device_name", v).apply() }

    /** Contact info shown on the PIN-forgotten screen. */
    var adminContact: String
        get() = prefs.getString("admin_contact", "") ?: ""
        set(v) { prefs.edit().putString("admin_contact", v).apply() }

    /** 0 = disabled; otherwise lock UI for this many minutes after threshold failures. */
    var pinLockoutMinutes: Int
        get() = prefs.getInt("pin_lockout_minutes", 5)
        set(v) { prefs.edit().putInt("pin_lockout_minutes", v).apply() }

    private var pinLockoutUntilMs: Long
        get() = prefs.getLong("pin_lockout_until_ms", 0L)
        set(v) { prefs.edit().putLong("pin_lockout_until_ms", v).apply() }

    fun isLockedOut(): Boolean =
        pinLockoutMinutes > 0 && System.currentTimeMillis() < pinLockoutUntilMs

    fun lockoutRemainingMs(): Long =
        if (isLockedOut()) pinLockoutUntilMs - System.currentTimeMillis() else 0L

    fun triggerLockout() {
        if (pinLockoutMinutes > 0)
            pinLockoutUntilMs = System.currentTimeMillis() + pinLockoutMinutes * 60_000L
    }

    fun clearLockout() { pinLockoutUntilMs = 0L }

    // ── App tile appearance ───────────────────────────────

    /** Icon container size: 0=Small(56dp), 1=Medium(72dp, default), 2=Large(88dp). */
    var iconSize: Int
        get() = prefs.getInt("icon_size", 1)
        set(v) { prefs.edit().putInt("icon_size", v).apply() }

    /** Number of app tile columns: 2, 3 (default), or 4. */
    var gridColumns: Int
        get() = prefs.getInt("grid_columns", 3)
        set(v) { prefs.edit().putInt("grid_columns", v).apply() }

    /** Icon shape: 0=Rounded Square (default), 1=Circle, 2=Square. */
    var iconShape: Int
        get() = prefs.getInt("icon_shape", 0)
        set(v) { prefs.edit().putInt("icon_shape", v).apply() }

    /** Show app name and description label under icon. Default true. */
    var showAppLabels: Boolean
        get() = prefs.getBoolean("show_app_labels", true)
        set(v) { prefs.edit().putBoolean("show_app_labels", v).apply() }

    // ── App whitelist ─────────────────────────────────────────────

    /** Package names of extra apps shown on kiosk home (beyond EduPlayer). Empty = EduPlayer only. */
    var allowedExtraApps: Set<String>
        get() = prefs.getStringSet("allowed_extra_apps", emptySet()) ?: emptySet()
        set(v) { prefs.edit().putStringSet("allowed_extra_apps", v).apply() }

    // ── App blacklist ─────────────────────────────────────────────

    /** Package names that the accessibility service force-closes (HOME) when they appear in foreground. */
    var blockedApps: Set<String>
        get() = prefs.getStringSet("blocked_apps", emptySet()) ?: emptySet()
        set(v) { prefs.edit().putStringSet("blocked_apps", v).apply() }

    // ── Access window ─────────────────────────────────────────────

    /** Restrict tile access to a configured time window. Default false (no restriction). */
    var accessWindowEnabled: Boolean
        get() = prefs.getBoolean("access_window_enabled", false)
        set(v) { prefs.edit().putBoolean("access_window_enabled", v).apply() }

    /** Start hour of access window (0–23). Default 8 (8:00 AM). */
    var accessStartHour: Int
        get() = prefs.getInt("access_start_hour", 8)
        set(v) { prefs.edit().putInt("access_start_hour", v).apply() }

    /** End hour of access window (0–23). Default 17 (5:00 PM). */
    var accessEndHour: Int
        get() = prefs.getInt("access_end_hour", 17)
        set(v) { prefs.edit().putInt("access_end_hour", v).apply() }

    /** Date string (yyyy-M-d) when the last SHIFT_START event was logged. Prevents duplicate logs. */
    var lastShiftStartDate: String
        get() = prefs.getString("last_shift_start_date", "") ?: ""
        set(v) { prefs.edit().putString("last_shift_start_date", v).apply() }

    // ── Kiosk Browser ─────────────────────────────────────────────

    /** Show a locked browser tile on the kiosk home screen. Default false. */
    var browserEnabled: Boolean
        get() = prefs.getBoolean("browser_enabled", false)
        set(v) { prefs.edit().putBoolean("browser_enabled", v).apply() }

    /** Home URL loaded when the browser tile is tapped. */
    var browserHomeUrl: String
        get() = prefs.getString("browser_home_url", "") ?: ""
        set(v) { prefs.edit().putString("browser_home_url", v).apply() }

    /**
     * URL prefixes allowed for navigation (empty = allow all).
     * Navigation to any URL not starting with one of these prefixes is blocked.
     */
    var browserAllowedUrls: Set<String>
        get() = prefs.getStringSet("browser_allowed_urls", emptySet()) ?: emptySet()
        set(v) { prefs.edit().putStringSet("browser_allowed_urls", v).apply() }

    // ── Appearance ────────────────────────────────────────────────

    /** Index into KioskThemes.all for the selected background/full-screen theme. 0 = Default. */
    var bodyThemeIndex: Int
        get() = prefs.getInt("body_theme_index", 0)
        set(v) { prefs.edit().putInt("body_theme_index", v).apply() }

    // ── Device restrictions (ON = blocked/restricted, OFF = no restriction) ───

    /** Block Android Developer Options and USB debugging (DISALLOW_DEBUGGING_FEATURES). */
    var restrictDeveloperMode: Boolean
        get() = prefs.getBoolean("restrict_dev_mode", true)
        set(v) { prefs.edit().putBoolean("restrict_dev_mode", v).apply() }

    /** Prevent factory reset from Settings (DISALLOW_FACTORY_RESET). */
    var restrictFactoryReset: Boolean
        get() = prefs.getBoolean("restrict_factory_reset", true)
        set(v) { prefs.edit().putBoolean("restrict_factory_reset", v).apply() }

    /** Block app uninstallation from Settings (DISALLOW_UNINSTALL_APPS). */
    var restrictAppUninstall: Boolean
        get() = prefs.getBoolean("restrict_app_uninstall", true)
        set(v) { prefs.edit().putBoolean("restrict_app_uninstall", v).apply() }

    /** Block access to per-app settings pages — force stop, notifications, etc. (DISALLOW_APPS_CONTROL). */
    var restrictAppPreferences: Boolean
        get() = prefs.getBoolean("restrict_app_prefs", true)
        set(v) { prefs.edit().putBoolean("restrict_app_prefs", v).apply() }

    /** Block clearing app cache via Settings → Apps (shares DISALLOW_APPS_CONTROL). */
    var restrictCacheClear: Boolean
        get() = prefs.getBoolean("restrict_cache_clear", true)
        set(v) { prefs.edit().putBoolean("restrict_cache_clear", v).apply() }

    /** Block clearing app storage/data via Settings → Apps (shares DISALLOW_APPS_CONTROL). */
    var restrictStorageClear: Boolean
        get() = prefs.getBoolean("restrict_storage_clear", true)
        set(v) { prefs.edit().putBoolean("restrict_storage_clear", v).apply() }

    // ── User access PIN ───────────────────────────────────────────

    /** Show a PIN gate when the device screen wakes, requiring users to unlock the kiosk. */
    var userPinEnabled: Boolean
        get() = prefs.getBoolean("user_pin_enabled", false)
        set(v) { prefs.edit().putBoolean("user_pin_enabled", v).apply() }

    /** The PIN users must enter to unlock the kiosk after screen-off. Empty = disabled. */
    var userPin: String
        get() = prefs.getString("user_pin", "") ?: ""
        set(v) { prefs.edit().putString("user_pin", v).apply() }

    /** Set to true by the screen-off receiver so the PIN gate shows even after activity recreation. */
    var kioskLocked: Boolean
        get() = prefs.getBoolean("kiosk_locked_flag", false)
        set(v) { prefs.edit().putBoolean("kiosk_locked_flag", v).apply() }

    /** Absolute path of the custom header logo PNG. Empty = use the default launcher icon. */
    var headerLogoPath: String
        get() = prefs.getString("header_logo_path", "") ?: ""
        set(v) { prefs.edit().putString("header_logo_path", v).apply() }

    /** Intercept and discard physical volume-up / volume-down key events in kiosk. */
    var volumeKeysLocked: Boolean
        get() = prefs.getBoolean("volume_keys_locked", false)
        set(v) { prefs.edit().putBoolean("volume_keys_locked", v).apply() }

    // ── Screensaver / Idle timeout ────────────────────────────────

    /** Show screensaver after idle timeout. Default false. */
    var screensaverEnabled: Boolean
        get() = prefs.getBoolean("screensaver_enabled", false)
        set(v) { prefs.edit().putBoolean("screensaver_enabled", v).apply() }

    /**
     * Minutes of inactivity before screensaver launches.
     * Supported values: 1, 2, 5, 10, 30. Default 5.
     */
    var screensaverTimeoutMins: Int
        get() = prefs.getInt("screensaver_timeout_mins", 5)
        set(v) { prefs.edit().putInt("screensaver_timeout_mins", v).apply() }

    /**
     * 0 = Clock only · 1 = Clock + Message · 2 = Ambient Glow (colour pulse background).
     */
    var screensaverStyle: Int
        get() = prefs.getInt("screensaver_style", 0)
        set(v) { prefs.edit().putInt("screensaver_style", v).apply() }

    /** Custom message shown below the clock when style = 1 (Clock + Message). */
    var screensaverMessage: String
        get() = prefs.getString("screensaver_message", "") ?: ""
        set(v) { prefs.edit().putString("screensaver_message", v).apply() }

    // ── Corporate proxy ───────────────────────────────────────────

    var proxyEnabled: Boolean
        get() = prefs.getBoolean("proxy_enabled", false)
        set(v) { prefs.edit().putBoolean("proxy_enabled", v).apply() }

    var proxyHost: String
        get() = prefs.getString("proxy_host", "") ?: ""
        set(v) { prefs.edit().putString("proxy_host", v).apply() }

    var proxyPort: Int
        get() = prefs.getInt("proxy_port", 8080)
        set(v) { prefs.edit().putInt("proxy_port", v).apply() }

    var proxyExclusions: String
        get() = prefs.getString("proxy_exclusions", "localhost,127.0.0.1") ?: "localhost,127.0.0.1"
        set(v) { prefs.edit().putString("proxy_exclusions", v).apply() }

    /** Absolute path of the installed CA cert DER file (for expiry display). Empty = none. */
    var caCertPath: String
        get() = prefs.getString("ca_cert_path", "") ?: ""
        set(v) { prefs.edit().putString("ca_cert_path", v).apply() }

    /** Organization / brand name shown in the Settings title and throughout the interface. */
    var organizationName: String
        get() = prefs.getString("organization_name", "") ?: ""
        set(v) { prefs.edit().putString("organization_name", v).apply() }

    // ── Tile badges & usage tracking ─────────────────────────────

    /** Show "Xm today" foreground-time badge on each app tile. Default false. */
    var tileBadgesEnabled: Boolean
        get() = prefs.getBoolean("tile_badges_enabled", false)
        set(v) { prefs.edit().putBoolean("tile_badges_enabled", v).apply() }

    /** Block tiles that have exceeded their configured daily time limit. Default false. */
    var tileTimeLimitsEnabled: Boolean
        get() = prefs.getBoolean("tile_time_limits_enabled", false)
        set(v) { prefs.edit().putBoolean("tile_time_limits_enabled", v).apply() }

    /**
     * Pipe-separated "pkg=minutes" entries defining per-tile daily time caps.
     * e.g. "com.example.app=30|com.other.app=60"
     */
    private var tileTimeLimitsRaw: String
        get() = prefs.getString("tile_time_limits_raw", "") ?: ""
        set(v) { prefs.edit().putString("tile_time_limits_raw", v).apply() }

    fun getTileTimeLimits(): Map<String, Int> {
        val raw = tileTimeLimitsRaw
        if (raw.isEmpty()) return emptyMap()
        return raw.split("|").mapNotNull { entry ->
            val p = entry.split("=")
            if (p.size == 2) p[0] to (p[1].toIntOrNull() ?: 0) else null
        }.toMap()
    }

    fun setTileTimeLimits(map: Map<String, Int>) {
        tileTimeLimitsRaw = map.entries.joinToString("|") { "${it.key}=${it.value}" }
    }

    // ── Tile ordering ─────────────────────────────────────────────

    /**
     * Comma-separated package names defining the custom tile display order.
     * Packages not listed appear after configured ones.
     */
    private var tileOrderRaw: String
        get() = prefs.getString("tile_order_raw", "") ?: ""
        set(v) { prefs.edit().putString("tile_order_raw", v).apply() }

    fun getTileOrder(): List<String> {
        val raw = tileOrderRaw
        return if (raw.isEmpty()) emptyList() else raw.split(",").filter { it.isNotEmpty() }
    }

    fun setTileOrder(list: List<String>) {
        tileOrderRaw = list.joinToString(",")
    }

    // ── Per-tile schedules ────────────────────────────────────────

    /**
     * Pipe-separated "pkg=startHour:endHour" entries.
     * Tiles are hidden outside [startHour, endHour).
     */
    private var tileSchedulesRaw: String
        get() = prefs.getString("tile_schedules_raw", "") ?: ""
        set(v) { prefs.edit().putString("tile_schedules_raw", v).apply() }

    fun getTileSchedules(): Map<String, Pair<Int, Int>> {
        val raw = tileSchedulesRaw
        if (raw.isEmpty()) return emptyMap()
        return raw.split("|").mapNotNull { entry ->
            val p = entry.split("=")
            if (p.size == 2) {
                val t = p[1].split(":")
                if (t.size == 2) {
                    val s = t[0].toIntOrNull() ?: return@mapNotNull null
                    val e = t[1].toIntOrNull() ?: return@mapNotNull null
                    p[0] to (s to e)
                } else null
            } else null
        }.toMap()
    }

    fun setTileSchedules(map: Map<String, Pair<Int, Int>>) {
        tileSchedulesRaw = map.entries.joinToString("|") { "${it.key}=${it.value.first}:${it.value.second}" }
    }

    // ── Hardware & Peripherals ────────────────────────────────────

    /** Show a QR/barcode scanner tile on the kiosk home screen. Default false. */
    var qrScanEnabled: Boolean
        get() = prefs.getBoolean("qr_scan_enabled", false)
        set(v) { prefs.edit().putBoolean("qr_scan_enabled", v).apply() }

    /** Show an NFC reader tile on the kiosk home screen. Default false. */
    var nfcEnabled: Boolean
        get() = prefs.getBoolean("nfc_tile_enabled", false)
        set(v) { prefs.edit().putBoolean("nfc_tile_enabled", v).apply() }

    /** Show a visitor photo capture tile on the kiosk home screen. Default false. */
    var cameraCaptureEnabled: Boolean
        get() = prefs.getBoolean("camera_capture_enabled", false)
        set(v) { prefs.edit().putBoolean("camera_capture_enabled", v).apply() }

    /** Alert via toast + vibration if device is shaken (accelerometer tamper detection). Default false. */
    var tamperDetectionEnabled: Boolean
        get() = prefs.getBoolean("tamper_detection_enabled", false)
        set(v) { prefs.edit().putBoolean("tamper_detection_enabled", v).apply() }

    /** Enable USB HID barcode scanner keyboard-wedge mode. Default false. */
    var peripheralBarcodeEnabled: Boolean
        get() = prefs.getBoolean("peripheral_barcode_enabled", false)
        set(v) { prefs.edit().putBoolean("peripheral_barcode_enabled", v).apply() }

    /**
     * Action when a USB barcode scan completes.
     * 0 = Show dialog, 1 = Copy to clipboard, 2 = Open as URL in Kiosk Browser.
     */
    var barcodeAction: Int
        get() = prefs.getInt("barcode_action", 0)
        set(v) { prefs.edit().putInt("barcode_action", v).apply() }

    /** Bluetooth address or display name for the configured thermal/label printer. */
    var printerAddress: String
        get() = prefs.getString("printer_address", "") ?: ""
        set(v) { prefs.edit().putString("printer_address", v).apply() }

    /** Enable Bluetooth thermal/label printer integration. Default false. */
    var peripheralPrinterEnabled: Boolean
        get() = prefs.getBoolean("peripheral_printer_enabled", false)
        set(v) { prefs.edit().putBoolean("peripheral_printer_enabled", v).apply() }
}
