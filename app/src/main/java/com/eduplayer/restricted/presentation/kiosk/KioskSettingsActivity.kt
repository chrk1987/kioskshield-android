package com.android.kiosk.presentation.kiosk

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.widget.ImageView
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.widget.ProgressBar
import com.android.kiosk.R
import com.android.kiosk.data.repository.BlockRepository
import com.android.kiosk.security.DeviceOwnerManager
import android.graphics.drawable.ColorDrawable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import androidx.core.widget.NestedScrollView

class KioskSettingsActivity : AppCompatActivity() {

    private lateinit var kioskPrefs: KioskSettingsPrefs
    private lateinit var blockRepo: BlockRepository

    private val logoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) saveLogoFromUri(uri) }

    private val certPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) installCertFromUri(uri) }

    private val expandedSections = mutableSetOf<String>()

    // Theme-derived colors — computed in buildScreen() from the active body theme
    private var thTitle     = android.graphics.Color.parseColor("#0D1B2A")
    private var thSubtitle  = android.graphics.Color.parseColor("#546E7A")
    private var thCard      = android.graphics.Color.parseColor("#FFFFFF")
    private var thSection   = android.graphics.Color.parseColor("#E3F2FD")
    private var thDivider   = android.graphics.Color.parseColor("#BBDEFB")
    private var thChevron   = android.graphics.Color.parseColor("#1565C0")
    private var thHeaderBg  = android.graphics.Color.parseColor("#1565C0")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kioskPrefs = KioskSettingsPrefs(this)
        blockRepo  = BlockRepository(this)
        setContentView(R.layout.activity_kiosk_settings)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        buildScreen()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    // ─────────────────────────────────────────────────────────────
    // Screen builder
    // ─────────────────────────────────────────────────────────────

    private fun buildScreen() {
        val container = findViewById<LinearLayout>(R.id.settings_container)
        container.removeAllViews()
        val dp = resources.displayMetrics.density

        // ── Brand + theme setup ───────────────────────────────────
        val brand = kioskPrefs.organizationName.ifEmpty { "Kiosk" }
        val theme = KioskThemes.getById(kioskPrefs.bodyThemeIndex)
        val lum = (Color.red(theme.color1) * 0.299 + Color.green(theme.color1) * 0.587 +
                   Color.blue(theme.color1) * 0.114) / 255.0
        thTitle    = theme.headerTextColor
        thSubtitle = theme.headerSubtleColor
        thCard     = if (lum < 0.5) Color.argb(45, 255, 255, 255) else Color.argb(22, 0, 0, 0)
        thSection  = theme.headerColor
        thDivider  = if (lum < 0.5) Color.argb(50, 255, 255, 255) else Color.argb(28, 0, 0, 0)
        thChevron  = theme.headerSubtleColor
        thHeaderBg = theme.headerColor
        val scrollRoot = findViewById<NestedScrollView>(R.id.settings_scroll)
        scrollRoot.background = if (theme.category == KioskThemes.Category.PLAIN) {
            ColorDrawable(theme.color1)
        } else {
            GradientDrawable(theme.orientation, intArrayOf(theme.color1, theme.color2))
        }
        val titleSpan = SpannableString("$brand Settings")
        titleSpan.setSpan(ForegroundColorSpan(thTitle), 0, titleSpan.length,
            android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        supportActionBar?.apply {
            setBackgroundDrawable(ColorDrawable(theme.headerColor))
            title = titleSpan
        }

        // Status bar matches ActionBar; nav bar blends with body background
        val lumHeader = (Color.red(theme.headerColor) * 0.299 +
                         Color.green(theme.headerColor) * 0.587 +
                         Color.blue(theme.headerColor) * 0.114) / 255.0
        window.statusBarColor     = theme.headerColor
        window.navigationBarColor = if (theme.category == KioskThemes.Category.PLAIN) theme.color1
                                    else theme.color2
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { ctrl ->
                val sFlag = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                val nFlag = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                ctrl.setSystemBarsAppearance(if (lumHeader >= 0.5) sFlag else 0, sFlag)
                ctrl.setSystemBarsAppearance(if (lum >= 0.5) nFlag else 0, nFlag)
            }
        } else {
            @Suppress("DEPRECATION")
            var vis = window.decorView.systemUiVisibility
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                vis = if (lumHeader >= 0.5) vis or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                      else vis and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vis = if (lum >= 0.5) vis or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                      else vis and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            }
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = vis
        }

        // ── SCREEN ────────────────────────────────────────────────
        container.addView(makeSection("SCREEN", dp) {
            addView(makeToggleRow(
                "Keep Screen On",
                "Prevent the device from sleeping while $brand is running",
                kioskPrefs.keepScreenOn, dp
            ) { kioskPrefs.keepScreenOn = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Immersive Mode",
                "Hide status bar and navigation bar for a clean $brand look",
                kioskPrefs.immersiveMode, dp
            ) { kioskPrefs.immersiveMode = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Block Screenshots & Recording",
                "Prevent screen capture, screen recording, and sharing",
                kioskPrefs.screenshotBlock, dp
            ) { kioskPrefs.screenshotBlock = it })
            addView(makeDivider(dp))
            addView(makeSpinnerRow(
                "Screen Orientation",
                "Lock or allow rotation for this device",
                arrayOf("Auto-rotate", "Portrait (locked)", "Landscape (locked)"),
                kioskPrefs.orientation, dp
            ) { kioskPrefs.orientation = it })
        })

        // ── SCREENSAVER ───────────────────────────────────────────
        container.addView(makeSection("SCREENSAVER", dp) {
            addView(makeToggleRow(
                "Enable Screensaver",
                "Show a screensaver when the device has been idle for the configured time",
                kioskPrefs.screensaverEnabled, dp
            ) { kioskPrefs.screensaverEnabled = it })
            addView(makeDivider(dp))
            val timeoutLabels = arrayOf("1 minute", "2 minutes", "5 minutes", "10 minutes", "30 minutes")
            val timeoutValues = intArrayOf(1, 2, 5, 10, 30)
            val timeoutIdx    = timeoutValues.indexOfFirst { it == kioskPrefs.screensaverTimeoutMins }
                .takeIf { it >= 0 } ?: 2
            addView(makeSpinnerRow(
                "Idle Timeout",
                "Screensaver launches after this period of no interaction",
                timeoutLabels, timeoutIdx, dp
            ) { kioskPrefs.screensaverTimeoutMins = timeoutValues[it] })
            addView(makeDivider(dp))
            addView(makeSpinnerRow(
                "Screensaver Style",
                "Clock only · Clock + custom message · Ambient colour glow",
                arrayOf("Clock", "Clock + Message", "Ambient Glow"),
                kioskPrefs.screensaverStyle, dp
            ) { kioskPrefs.screensaverStyle = it })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Screensaver Message",
                "Displayed below the clock when style is 'Clock + Message'",
                kioskPrefs.screensaverMessage,
                "e.g.  Welcome — Please tap to continue",
                dp
            ) { kioskPrefs.screensaverMessage = it })
            addView(makeDivider(dp))
            addView(makeActionRow(
                "Test Screensaver Now",
                "Launch screensaver immediately to verify it works",
                dp
            ) {
                startActivity(android.content.Intent(this@KioskSettingsActivity, ScreensaverActivity::class.java))
            })
        })

        // ── APPEARANCE ────────────────────────────────────────────
        container.addView(makeSection("APPEARANCE", dp) {
            val curTheme = KioskThemes.getById(kioskPrefs.bodyThemeIndex)
            val curThemeLabel = "${curTheme.name}  ·  ${curTheme.category.name.lowercase().replaceFirstChar { it.uppercase() }}"
            addView(makeActionRow(
                "Background Theme",
                "Current: $curThemeLabel — tap to change",
                dp
            ) { showThemePicker() })
            addView(makeDivider(dp))
            val logoDesc = if (kioskPrefs.headerLogoPath.isNotEmpty()) "Custom logo set — tap to change or clear"
                           else "Default app icon in use — tap to upload your logo (PNG / JPG)"
            addView(makeActionRow("Header Logo", logoDesc, dp) { showLogoOptions() })
        })

        // ── DEVICE IDENTITY ───────────────────────────────────────
        container.addView(makeSection("DEVICE IDENTITY", dp) {
            addView(makeEditRow(
                "Organization Name",
                "Brand name shown in the settings title and throughout the interface",
                kioskPrefs.organizationName, "e.g.  Acme School, City Library, My Kiosk", dp
            ) { kioskPrefs.organizationName = it; buildScreen() })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Device Name",
                "Shown in the $brand header and included in alert emails",
                kioskPrefs.deviceName, "e.g.  Main Hall $brand, Library $brand 3", dp
            ) { kioskPrefs.deviceName = it })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Admin Contact",
                "Shown to students on the PIN forgotten screen",
                kioskPrefs.adminContact, "e.g.  IT Helpdesk: +91 98765 43210", dp
            ) { kioskPrefs.adminContact = it })
        })

        // ── SECURITY ──────────────────────────────────────────────
        container.addView(makeSection("SECURITY", dp) {
            addView(makeActionRow(
                "Change Admin PIN",
                "Update the PIN required to access admin settings",
                dp
            ) { showChangePinDialog() })
            addView(makeDivider(dp))
            val lockoutLabels = arrayOf("Disabled", "1 minute", "5 minutes", "15 minutes", "30 minutes")
            val lockoutValues = intArrayOf(0, 1, 5, 15, 30)
            val lockoutIdx    = lockoutValues.indexOfFirst { it == kioskPrefs.pinLockoutMinutes }
                .takeIf { it >= 0 } ?: 2
            addView(makeSpinnerRow(
                "PIN Lockout Duration",
                "Lock admin access for this long after repeated wrong PINs",
                lockoutLabels, lockoutIdx, dp
            ) { kioskPrefs.pinLockoutMinutes = lockoutValues[it] })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "User Access PIN",
                "Require a PIN whenever the screen wakes (protects kiosk from unauthorized use)",
                kioskPrefs.userPinEnabled, dp
            ) { kioskPrefs.userPinEnabled = it })
            addView(makeDivider(dp))
            addView(makeActionRow(
                "Set User PIN",
                if (kioskPrefs.userPin.isEmpty()) "No PIN set — tap to create"
                else "PIN is set  •  tap to change or remove",
                dp
            ) { showSetUserPinDialog() })
        })

        // ── DEVICE RESTRICTIONS ───────────────────────────────────
        container.addView(makeSection("DEVICE RESTRICTIONS", dp) {
            addView(makeToggleRow(
                "Developer Options",
                "Block Android Developer Options and USB debugging",
                kioskPrefs.restrictDeveloperMode, dp
            ) { kioskPrefs.restrictDeveloperMode = it; applyRestrictions() })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Factory Reset",
                "Prevent device factory reset from Settings",
                kioskPrefs.restrictFactoryReset, dp
            ) { kioskPrefs.restrictFactoryReset = it; applyRestrictions() })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "App Uninstall",
                "Block uninstalling apps from Settings or menus",
                kioskPrefs.restrictAppUninstall, dp
            ) { kioskPrefs.restrictAppUninstall = it; applyRestrictions() })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "App Preferences",
                "Block access to per-app settings (force stop, notifications, permissions)",
                kioskPrefs.restrictAppPreferences, dp
            ) { kioskPrefs.restrictAppPreferences = it; applyRestrictions() })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Clear App Cache",
                "Block clearing app cache in Settings → Apps",
                kioskPrefs.restrictCacheClear, dp
            ) { kioskPrefs.restrictCacheClear = it; applyRestrictions() })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Clear App Storage",
                "Block clearing app data and storage in Settings → Apps",
                kioskPrefs.restrictStorageClear, dp
            ) { kioskPrefs.restrictStorageClear = it; applyRestrictions() })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Lock Volume Keys",
                "Intercept physical Volume Up / Down buttons — $brand controls volume only",
                kioskPrefs.volumeKeysLocked, dp
            ) { kioskPrefs.volumeKeysLocked = it })
        })

        // ── ACCESS WINDOW ─────────────────────────────────────────
        container.addView(makeSection("ACCESS WINDOW", dp) {
            addView(makeToggleRow(
                "Time-Restricted Access",
                "Only allow app tiles during configured hours; show closed screen otherwise",
                kioskPrefs.accessWindowEnabled, dp
            ) { kioskPrefs.accessWindowEnabled = it })
            addView(makeDivider(dp))
            val hourLabels = (0..23).map { h ->
                when {
                    h == 0  -> "12:00 AM (midnight)"
                    h < 12  -> "$h:00 AM"
                    h == 12 -> "12:00 PM (noon)"
                    else    -> "${h - 12}:00 PM"
                }
            }.toTypedArray()
            addView(makeSpinnerRow(
                "Access Start",
                "$brand tiles become available from this hour",
                hourLabels, kioskPrefs.accessStartHour, dp
            ) { kioskPrefs.accessStartHour = it })
            addView(makeDivider(dp))
            addView(makeSpinnerRow(
                "Access End",
                "$brand tiles are locked after this hour",
                hourLabels, kioskPrefs.accessEndHour, dp
            ) { kioskPrefs.accessEndHour = it })
        })

        // ── APP TILES ─────────────────────────────────────────────
        container.addView(makeSection("APP TILES", dp) {
            addView(makeSpinnerRow(
                "Icon Size",
                "Size of app icons on the home screen",
                arrayOf("Small", "Medium", "Large"),
                kioskPrefs.iconSize, dp
            ) { kioskPrefs.iconSize = it })
            addView(makeDivider(dp))
            addView(makeSpinnerRow(
                "Icon Shape",
                "Shape of the coloured icon background",
                arrayOf("Rounded Square", "Circle", "Square"),
                kioskPrefs.iconShape, dp
            ) { kioskPrefs.iconShape = it })
            addView(makeDivider(dp))
            val colLabels = arrayOf("2 columns", "3 columns", "4 columns")
            val colValues = intArrayOf(2, 3, 4)
            val colIdx    = colValues.indexOfFirst { it == kioskPrefs.gridColumns }.takeIf { it >= 0 } ?: 1
            addView(makeSpinnerRow(
                "Tiles Per Row",
                "How many app tiles appear in each row",
                colLabels, colIdx, dp
            ) { kioskPrefs.gridColumns = colValues[it] })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Show App Labels",
                "Display app name and description below icons",
                kioskPrefs.showAppLabels, dp
            ) { kioskPrefs.showAppLabels = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Usage Badges",
                "Show today's foreground time as a badge on each app tile",
                kioskPrefs.tileBadgesEnabled, dp
            ) { kioskPrefs.tileBadgesEnabled = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Daily Time Limits",
                "Block tiles when their daily usage cap is reached",
                kioskPrefs.tileTimeLimitsEnabled, dp
            ) { kioskPrefs.tileTimeLimitsEnabled = it })
            addView(makeDivider(dp))
            val limitCount = kioskPrefs.getTileTimeLimits().size
            addView(makeActionRow(
                "Configure Time Limits",
                if (limitCount == 0) "No limits set — tap to configure per-app caps"
                else "$limitCount app(s) with daily cap",
                dp
            ) { showTimeLimitsDialog() })
            addView(makeDivider(dp))
            val orderCount = kioskPrefs.getTileOrder().size
            addView(makeActionRow(
                "Tile Order",
                if (orderCount == 0) "Default order — tap to customise"
                else "Custom order set ($orderCount tiles)",
                dp
            ) { showTileOrderDialog() })
            addView(makeDivider(dp))
            val schedCount = kioskPrefs.getTileSchedules().size
            addView(makeActionRow(
                "Per-Tile Schedules",
                if (schedCount == 0) "No schedules — tiles always visible"
                else "$schedCount tile(s) with time-window schedule",
                dp
            ) { showTileSchedulesDialog() })
        })

        // ── HARDWARE & PERIPHERALS ────────────────────────────────
        container.addView(makeSection("HARDWARE & PERIPHERALS", dp) {
            addView(makeToggleRow(
                "QR / Barcode Scanner Tile",
                "Show a QR scanner tile on the $brand home screen (requires a scanner app)",
                kioskPrefs.qrScanEnabled, dp
            ) { kioskPrefs.qrScanEnabled = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "NFC Reader Tile",
                "Show an NFC reader tile; tapping an NFC tag shows its data",
                kioskPrefs.nfcEnabled, dp
            ) { kioskPrefs.nfcEnabled = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Visitor Photo Capture Tile",
                "Show a camera tile for capturing visitor photos (saved to device)",
                kioskPrefs.cameraCaptureEnabled, dp
            ) { kioskPrefs.cameraCaptureEnabled = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Tamper Detection",
                "Vibrate and alert when the device is picked up or shaken",
                kioskPrefs.tamperDetectionEnabled, dp
            ) { kioskPrefs.tamperDetectionEnabled = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "USB Barcode Scanner (HID)",
                "Process keyboard-wedge input from a USB barcode scanner as scans",
                kioskPrefs.peripheralBarcodeEnabled, dp
            ) { kioskPrefs.peripheralBarcodeEnabled = it })
            addView(makeDivider(dp))
            addView(makeSpinnerRow(
                "Scan Action",
                "What to do when a barcode is scanned (USB scanner or QR tile)",
                arrayOf("Show dialog", "Copy to clipboard", "Open as URL in Browser"),
                kioskPrefs.barcodeAction, dp
            ) { kioskPrefs.barcodeAction = it })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Bluetooth Printer",
                "Enable Bluetooth thermal/label printer integration",
                kioskPrefs.peripheralPrinterEnabled, dp
            ) { kioskPrefs.peripheralPrinterEnabled = it })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Printer Address",
                "Bluetooth address or display name of the paired printer",
                kioskPrefs.printerAddress, "e.g. 00:11:22:33:44:55 or StarMicronics SP700", dp
            ) { kioskPrefs.printerAddress = it })
        })

        // ── MANAGED APPS ──────────────────────────────────────────
        container.addView(makeSection("MANAGED APPS", dp) {
            val extraCount = kioskPrefs.allowedExtraApps.size
            addView(makeActionRow(
                "App Visibility",
                if (extraCount == 0) "Only EduPlayer shown on home screen"
                else "$extraCount extra app(s) visible alongside EduPlayer",
                dp
            ) { showManagedAppsDialog() })
            addView(makeDivider(dp))
            val blockedCount = kioskPrefs.blockedApps.size
            addView(makeActionRow(
                "Blocked Apps",
                if (blockedCount == 0) "No apps blocked — accessibility service required"
                else "$blockedCount app(s) force-closed if opened",
                dp
            ) { showBlockedAppsDialog() })
            addView(makeDivider(dp))
            val userAppCount = packageManager.getInstalledApplications(0)
                .count { it.packageName != packageName
                      && it.flags and ApplicationInfo.FLAG_SYSTEM == 0
                      && packageManager.getLaunchIntentForPackage(it.packageName) != null }
            addView(makeActionRow(
                "App Control",
                if (userAppCount == 0) "No user-installed apps found"
                else "$userAppCount user app(s) — toggle $brand visibility or uninstall",
                dp
            ) { showAppControlDialog() })
        })

        // ── BROWSER ───────────────────────────────────────────────
        container.addView(makeSection("BROWSER", dp) {
            addView(makeToggleRow(
                "Enable Browser Tile",
                "Show a locked browser tile on the $brand home screen",
                kioskPrefs.browserEnabled, dp
            ) { kioskPrefs.browserEnabled = it })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Home URL",
                "Page loaded when the browser tile is tapped",
                kioskPrefs.browserHomeUrl, "https://", dp
            ) { kioskPrefs.browserHomeUrl = it })
            addView(makeDivider(dp))
            val urlCount = kioskPrefs.browserAllowedUrls.size
            addView(makeActionRow(
                "Allowed URL Prefixes",
                if (urlCount == 0) "All URLs permitted (no restriction)" else "$urlCount allowed prefix(es)",
                dp
            ) { showBrowserUrlsDialog() })
        })

        // ── USERS & SESSIONS ──────────────────────────────────────
        val userProfs = UserProfilePrefs(this)
        val shiftLog  = UserShiftLog(this)
        container.addView(makeSection("USERS & SESSIONS", dp) {
            val profNames = userProfs.profileNames
            addView(makeActionRow(
                "User Profiles",
                if (profNames.isEmpty()) "No profiles configured — tap to add"
                else "${profNames.size} profile(s): ${profNames.take(3).joinToString(", ")}",
                dp
            ) { showUserProfilesDialog(userProfs) })
            addView(makeDivider(dp))
            addView(makeToggleRow(
                "Show Profile Selector on Start",
                "Ask who is using the device each time $brand launches or a session ends",
                userProfs.showProfileSelectorOnStart, dp
            ) { userProfs.showProfileSelectorOnStart = it })
            addView(makeDivider(dp))
            val sesLabels = arrayOf("Unlimited", "30 minutes", "1 hour", "2 hours", "4 hours")
            val sesValues = intArrayOf(0, 30, 60, 120, 240)
            val sesIdx    = sesValues.indexOfFirst { it == userProfs.sessionLimitMinutes }.takeIf { it >= 0 } ?: 0
            addView(makeSpinnerRow(
                "Session Time Limit",
                "Auto-lock $brand after a user session has lasted this long",
                sesLabels, sesIdx, dp
            ) { userProfs.sessionLimitMinutes = sesValues[it] })
            addView(makeDivider(dp))
            val logCount = shiftLog.entryCount()
            addView(makeActionRow(
                "Shift Log",
                if (logCount == 0) "No sessions recorded yet" else "$logCount session event(s) recorded",
                dp
            ) { showShiftLogDialog(shiftLog) })
            val activeNow = userProfs.activeProfile
            if (activeNow.isNotEmpty()) {
                addView(makeDivider(dp))
                val elapsedMin = if (userProfs.sessionStartMs > 0)
                    (System.currentTimeMillis() - userProfs.sessionStartMs) / 60_000L else 0L
                addView(makeActionRow(
                    "End Current Session",
                    "Active: $activeNow  •  ${elapsedMin}m elapsed  •  tap to end",
                    dp
                ) {
                    val dur = userProfs.endSession()
                    shiftLog.logSessionEnd(activeNow, dur)
                    buildScreen()
                    Toast.makeText(this@KioskSettingsActivity, "Session ended", Toast.LENGTH_SHORT).show()
                })
            }
        })

        // ── PROXY & CERTIFICATES ──────────────────────────────────
        container.addView(makeSection("PROXY & CERTIFICATES", dp) {
            addView(makeToggleRow(
                "Corporate Proxy",
                "Route device traffic through an enterprise proxy server",
                kioskPrefs.proxyEnabled, dp
            ) { kioskPrefs.proxyEnabled = it; applyProxy() })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Proxy Host",
                "Hostname or IP of the corporate proxy server",
                kioskPrefs.proxyHost, "e.g.  proxy.company.com", dp
            ) { kioskPrefs.proxyHost = it; if (kioskPrefs.proxyEnabled) applyProxy() })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Proxy Port",
                "Port number for the proxy (default 8080)",
                if (kioskPrefs.proxyPort > 0) kioskPrefs.proxyPort.toString() else "",
                "e.g.  8080", dp
            ) { v -> v.toIntOrNull()?.let { kioskPrefs.proxyPort = it }; if (kioskPrefs.proxyEnabled) applyProxy() })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Exclude Hosts",
                "Comma-separated hosts that bypass the proxy",
                kioskPrefs.proxyExclusions, "localhost,127.0.0.1,*.internal", dp
            ) { kioskPrefs.proxyExclusions = it; if (kioskPrefs.proxyEnabled) applyProxy() })
            addView(makeDivider(dp))
            val certPath = kioskPrefs.caCertPath
            val certInfo = if (certPath.isNotEmpty()) parseCertInfo(certPath) else null
            val certDesc = when {
                certInfo == null               -> "No certificate installed — tap to select a PEM or DER file"
                certInfo.daysUntilExpiry <= 0  -> "EXPIRED: ${certInfo.subject}  •  expired ${certInfo.expiryStr}"
                certInfo.daysUntilExpiry <= 30 -> "Expiring soon: ${certInfo.subject}  •  ${certInfo.daysUntilExpiry} days left"
                else                           -> "${certInfo.subject}  •  expires ${certInfo.expiryStr}"
            }
            addView(makeActionRow("CA Certificate", certDesc, dp) {
                showCertInstallOptions(certInfo)
            })
        })

        // ── AUTO UPDATE ───────────────────────────────────────────
        val otaPrefs = OtaPrefs(this)
        val otaMgr   = OtaUpdateManager(this)
        container.addView(makeSection("AUTO UPDATE", dp) {
            addView(makeToggleRow(
                "Enable Auto-Update",
                "Silently check for a newer APK on boot and periodically in the background",
                otaPrefs.enabled, dp
            ) { otaPrefs.enabled = it })
            addView(makeDivider(dp))
            addView(makeEditRow(
                "Update Server URL",
                "URL of a JSON file with versionCode, versionName, apkUrl, releaseNotes",
                otaPrefs.updateUrl, "https://example.com/update.json", dp
            ) { otaPrefs.updateUrl = it })
            addView(makeDivider(dp))
            val freqLabels = arrayOf("Every 6 hours", "Every 12 hours", "Every 24 hours", "Every 3 days")
            val freqValues = intArrayOf(6, 12, 24, 72)
            val freqIdx    = freqValues.indexOfFirst { it == otaPrefs.checkIntervalHours }.takeIf { it >= 0 } ?: 2
            addView(makeSpinnerRow(
                "Check Frequency",
                "Minimum time between automatic version checks",
                freqLabels, freqIdx, dp
            ) { otaPrefs.checkIntervalHours = freqValues[it] })
            addView(makeDivider(dp))
            val checkDesc = if (otaPrefs.hasPendingUpdate())
                "Update available: v${otaPrefs.pendingVersionName}  •  tap to install"
            else
                "Current: v${otaMgr.installedVersionName()}  •  tap to check now"
            addView(makeActionRow("Check for Update", checkDesc, dp) {
                showOtaCheckNow(otaPrefs, otaMgr)
            })
            if (otaPrefs.hasBackup()) {
                addView(makeDivider(dp))
                addView(makeActionRow(
                    "Rollback to Previous",
                    "Restore v${otaPrefs.backupVersionName}  •  use if the new version has issues",
                    dp
                ) { showOtaRollbackDialog(otaPrefs, otaMgr) })
            }
        })

        // ── CRASH WATCHDOG ────────────────────────────────────────
        val watchdogPrefs = CrashWatchdogPrefs(this)
        container.addView(makeSection("CRASH WATCHDOG", dp) {
            addView(makeToggleRow(
                "Auto-Restart on Crash",
                "Periodically verify $brand is running and relaunch it automatically if it has crashed or been closed",
                watchdogPrefs.watchdogEnabled, dp
            ) { enabled ->
                watchdogPrefs.watchdogEnabled = enabled
                if (enabled) CrashWatchdogReceiver.schedule(this@KioskSettingsActivity, watchdogPrefs.checkIntervalMinutes)
                else         CrashWatchdogReceiver.cancel(this@KioskSettingsActivity)
            })
            addView(makeDivider(dp))
            val intervalLabels = arrayOf("Every 1 minute", "Every 2 minutes", "Every 5 minutes", "Every 10 minutes")
            val intervalValues = intArrayOf(1, 2, 5, 10)
            val intervalIdx = intervalValues.indexOfFirst { it == watchdogPrefs.checkIntervalMinutes }.takeIf { it >= 0 } ?: 0
            addView(makeSpinnerRow(
                "Check Interval",
                "How often to verify $brand is still running — shorter = faster recovery after a crash",
                intervalLabels, intervalIdx, dp
            ) {
                watchdogPrefs.checkIntervalMinutes = intervalValues[it]
                if (watchdogPrefs.watchdogEnabled)
                    CrashWatchdogReceiver.schedule(this@KioskSettingsActivity, intervalValues[it])
            })
        })

        // ── AUDIT LOG ─────────────────────────────────────────────
        val shiftLogForExport = UserShiftLog(this)
        container.addView(makeSection("AUDIT LOG", dp) {
            val logCount = shiftLogForExport.entryCount()
            addView(makeActionRow(
                "Export Session Log",
                if (logCount == 0) "No session events recorded yet"
                else "$logCount event(s) — tap to share as CSV",
                dp
            ) { exportShiftLog() })
        })
    }

    // ─────────────────────────────────────────────────────────────
    // Tile time limits dialog
    // ─────────────────────────────────────────────────────────────

    private fun showTimeLimitsDialog() {
        val dp    = resources.displayMetrics.density
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val pad   = (16 * dp).toInt()

        val limits = kioskPrefs.getTileTimeLimits().toMutableMap()
        val apps   = buildList {
            add(packageName to "EduPlayer")
            kioskPrefs.allowedExtraApps.sorted().forEach { pkg ->
                try {
                    val lbl = packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(pkg, 0)).toString()
                    add(pkg to lbl)
                } catch (e: Exception) { add(pkg to pkg.substringAfterLast('.')) }
            }
        }

        val scroll = ScrollView(this)
        val root   = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, pad)
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "Set a daily usage cap (minutes) per app. 0 = no limit."
            textSize = 12f
            setTextColor(thSubtitle)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })

        val editMap = mutableMapOf<String, EditText>()
        apps.forEach { (pkg, lbl) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity     = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
                    .also { it.bottomMargin = (8 * dp).toInt() }
            }
            row.addView(TextView(this).apply {
                text = lbl; textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                setTextColor(thTitle)
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val et = EditText(this).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                hint = "0"
                setText(limits[pkg]?.toString() ?: "")
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams((56 * dp).toInt(), WRAP)
                gravity = android.view.Gravity.END
                setTextColor(thTitle)
                setHintTextColor(thSubtitle)
            }
            editMap[pkg] = et
            row.addView(et)
            root.addView(row)
        }

        AlertDialog.Builder(this)
            .setTitle("Daily Time Limits")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                val newLimits = editMap.mapValues { (_, v) -> v.text.toString().toIntOrNull() ?: 0 }
                    .filter { it.value > 0 }
                kioskPrefs.setTileTimeLimits(newLimits)
                buildScreen()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    // ─────────────────────────────────────────────────────────────
    // Tile order dialog
    // ─────────────────────────────────────────────────────────────

    private fun showTileOrderDialog() {
        val dp    = resources.displayMetrics.density
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val pad   = (16 * dp).toInt()

        // Build ordered list of all tile packages
        val allPkgs = buildList {
            add(packageName to "EduPlayer")
            kioskPrefs.allowedExtraApps.sorted().forEach { pkg ->
                try {
                    val lbl = packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(pkg, 0)).toString()
                    add(pkg to lbl)
                } catch (e: Exception) { add(pkg to pkg.substringAfterLast('.')) }
            }
            if (kioskPrefs.browserEnabled)        add("__browser__" to "Kiosk Browser")
            if (kioskPrefs.qrScanEnabled)         add("__qrscan__"  to "QR Scanner")
            if (kioskPrefs.nfcEnabled)            add("__nfc__"     to "NFC Reader")
            if (kioskPrefs.cameraCaptureEnabled)  add("__camera__"  to "Photo Capture")
        }.toMutableList()

        // Apply saved order
        val saved = kioskPrefs.getTileOrder()
        if (saved.isNotEmpty()) {
            val orderMap = saved.withIndex().associate { (i, p) -> p to i }
            allPkgs.sortWith { a, b ->
                (orderMap[a.first] ?: Int.MAX_VALUE).compareTo(orderMap[b.first] ?: Int.MAX_VALUE)
            }
        }

        val scroll = ScrollView(this)
        val root   = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, pad)
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "Use ▲▼ to reorder tiles. Order is saved when you tap Save."
            textSize = 12f
            setTextColor(thSubtitle)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })

        fun rebuildRows() {
            root.removeViews(1, root.childCount - 1)
            allPkgs.forEachIndexed { idx, (pkg, lbl) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity     = android.view.Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
                        .also { it.bottomMargin = (4 * dp).toInt() }
                    setBackgroundColor(thCard)
                    setPadding((8 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt())
                }
                row.addView(TextView(this).apply {
                    text = "${idx + 1}.  $lbl"; textSize = 13f
                    layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                    setTextColor(thTitle)
                })
                val upBtn = TextView(this).apply {
                    text = "▲"; textSize = 16f; setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
                    setTextColor(thChevron)
                    isEnabled = idx > 0
                    setOnClickListener {
                        if (idx > 0) { val t = allPkgs[idx]; allPkgs[idx] = allPkgs[idx - 1]; allPkgs[idx - 1] = t; rebuildRows() }
                    }
                }
                val dnBtn = TextView(this).apply {
                    text = "▼"; textSize = 16f; setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
                    setTextColor(thChevron)
                    isEnabled = idx < allPkgs.lastIndex
                    setOnClickListener {
                        if (idx < allPkgs.lastIndex) { val t = allPkgs[idx]; allPkgs[idx] = allPkgs[idx + 1]; allPkgs[idx + 1] = t; rebuildRows() }
                    }
                }
                row.addView(upBtn); row.addView(dnBtn)
                root.addView(row)
            }
        }
        rebuildRows()

        AlertDialog.Builder(this)
            .setTitle("Tile Order")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                kioskPrefs.setTileOrder(allPkgs.map { it.first })
                buildScreen()
            }
            .setNeutralButton("Reset") { _, _ ->
                kioskPrefs.setTileOrder(emptyList()); buildScreen()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    // ─────────────────────────────────────────────────────────────
    // Per-tile schedule dialog
    // ─────────────────────────────────────────────────────────────

    private fun showTileSchedulesDialog() {
        val dp    = resources.displayMetrics.density
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val pad   = (16 * dp).toInt()

        val schedules = kioskPrefs.getTileSchedules().toMutableMap()
        val apps      = buildList {
            add(packageName to "EduPlayer")
            kioskPrefs.allowedExtraApps.sorted().forEach { pkg ->
                try {
                    val lbl = packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(pkg, 0)).toString()
                    add(pkg to lbl)
                } catch (e: Exception) { add(pkg to pkg.substringAfterLast('.')) }
            }
        }

        val hourLabels = (0..23).map { h ->
            when { h == 0 -> "12 AM"; h < 12 -> "$h AM"; h == 12 -> "12 PM"; else -> "${h - 12} PM" }
        }.toTypedArray()

        val scroll = ScrollView(this)
        val root   = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, pad)
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "Set start/end hours to show a tile. Leave both at 0 for always-visible."
            textSize = 12f
            setTextColor(thSubtitle)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })

        val startSpinners = mutableMapOf<String, Spinner>()
        val endSpinners   = mutableMapOf<String, Spinner>()

        apps.forEach { (pkg, lbl) ->
            val sch = schedules[pkg]
            root.addView(TextView(this).apply {
                text = lbl; textSize = 13f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(thTitle)
                setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity     = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
            }
            val adapt = ArrayAdapter(this, android.R.layout.simple_spinner_item, hourLabels)
                .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            val startSp = Spinner(this).apply {
                adapter = adapt
                setSelection(sch?.first ?: 0)
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            }
            val endSp = Spinner(this).apply {
                adapter = adapt
                setSelection(sch?.second ?: 0)
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            }
            row.addView(TextView(this).apply {
                text = "From "; textSize = 12f
                setTextColor(thSubtitle)
            })
            row.addView(startSp)
            row.addView(TextView(this).apply {
                text = "  To "; textSize = 12f
                setTextColor(thSubtitle)
            })
            row.addView(endSp)
            startSpinners[pkg] = startSp; endSpinners[pkg] = endSp
            root.addView(row)
        }

        AlertDialog.Builder(this)
            .setTitle("Per-Tile Schedules")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                val newSch = apps.mapNotNull { (pkg, _) ->
                    val s = startSpinners[pkg]?.selectedItemPosition ?: 0
                    val e = endSpinners[pkg]?.selectedItemPosition ?: 0
                    if (s == 0 && e == 0) null else pkg to (s to e)
                }.toMap()
                kioskPrefs.setTileSchedules(newSch)
                buildScreen()
            }
            .setNeutralButton("Clear All") { _, _ ->
                kioskPrefs.setTileSchedules(emptyMap()); buildScreen()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    // ─────────────────────────────────────────────────────────────
    // Theme picker
    // ─────────────────────────────────────────────────────────────

    private fun showThemePicker() {
        val dp     = resources.displayMetrics.density
        val MATCH  = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP   = ViewGroup.LayoutParams.WRAP_CONTENT
        val pad    = (16 * dp).toInt()
        val swSize = (48 * dp).toInt()
        val current = kioskPrefs.bodyThemeIndex

        val scroll = ScrollView(this)
        val root   = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, pad)
        }
        scroll.addView(root)
        var dialog: AlertDialog? = null

        fun addSection(title: String, themes: List<KioskThemes.Theme>, cols: Int) {
            root.addView(TextView(this).apply {
                text = title; textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(thTitle)
                setPadding(0, (18 * dp).toInt(), 0, (8 * dp).toInt())
                letterSpacing = 0.08f
            })
            themes.chunked(cols).forEach { row ->
                val rowView = LinearLayout(this).apply {
                    orientation  = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
                        .also { it.bottomMargin = (10 * dp).toInt() }
                }
                row.forEach { theme ->
                    val selected  = theme.id == current
                    val strokeW   = if (selected) (3 * dp).toInt() else (1 * dp).toInt()
                    val strokeCol = if (selected)
                        ContextCompat.getColor(this, R.color.colorPrimary)
                    else Color.parseColor("#666666")

                    val swatchBg = if (theme.category == KioskThemes.Category.PLAIN) {
                        GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(theme.color1)
                            setStroke(strokeW, strokeCol)
                        }
                    } else {
                        GradientDrawable(theme.orientation, intArrayOf(theme.color1, theme.color2)).apply {
                            shape = GradientDrawable.OVAL
                            setStroke(strokeW, strokeCol)
                        }
                    }

                    val swatch = LinearLayout(this).apply {
                        orientation  = LinearLayout.VERTICAL
                        gravity      = Gravity.CENTER_HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                    }
                    swatch.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(swSize, swSize).also { lp ->
                            lp.gravity      = Gravity.CENTER_HORIZONTAL
                            lp.bottomMargin = (4 * dp).toInt()
                        }
                        background = swatchBg
                        setOnClickListener {
                            kioskPrefs.bodyThemeIndex = theme.id
                            Toast.makeText(
                                this@KioskSettingsActivity,
                                "${theme.name} theme selected",
                                Toast.LENGTH_SHORT
                            ).show()
                            dialog?.dismiss()
                        }
                    })
                    swatch.addView(TextView(this).apply {
                        text     = theme.name; textSize = 9f; gravity = Gravity.CENTER
                        setTextColor(thSubtitle)
                        if (selected) setTypeface(null, Typeface.BOLD)
                    })
                    rowView.addView(swatch)
                }
                root.addView(rowView)
            }
        }

        val byCategory = KioskThemes.all.groupBy { it.category }
        addSection("PLAIN",      byCategory[KioskThemes.Category.PLAIN]     ?: emptyList(), 5)
        addSection("GRADIENT",   byCategory[KioskThemes.Category.GRADIENT]  ?: emptyList(), 4)
        addSection("SPLIT TONE", byCategory[KioskThemes.Category.SPLIT]     ?: emptyList(), 4)

        dialog = AlertDialog.Builder(this)
            .setTitle("Background Theme")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create()
        dialog?.show()
        dialog?.applyTheme()
    }

    // ─────────────────────────────────────────────────────────────
    // Row builders
    // ─────────────────────────────────────────────────────────────

    private fun makeSection(title: String, dp: Float, build: LinearLayout.() -> Unit): LinearLayout {
        val expanded = title in expandedSections
        val wrapper = LinearLayout(this).apply {
            orientation  = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val chevron = TextView(this).apply {
            text = if (expanded) "▾" else "▸"
            textSize = 13f
            setTextColor(thChevron)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity     = Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), (13 * dp).toInt(), (16 * dp).toInt(), (13 * dp).toInt())
            setBackgroundColor(thSection)
            isClickable = true; isFocusable = true
        }
        header.addView(TextView(this).apply {
            text = title; textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(thTitle)
            letterSpacing = 0.08f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(chevron)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility  = if (expanded) View.VISIBLE else View.GONE
        }
        body.build()
        header.setOnClickListener {
            val nowExpanded = body.visibility != View.VISIBLE
            body.visibility = if (nowExpanded) View.VISIBLE else View.GONE
            chevron.text    = if (nowExpanded) "▾" else "▸"
            if (nowExpanded) expandedSections.add(title) else expandedSections.remove(title)
        }
        wrapper.addView(header)
        wrapper.addView(body)
        return wrapper
    }

    private fun makeSectionHeader(title: String, dp: Float): TextView = TextView(this).apply {
        text = title
        textSize = 11f
        setTypeface(null, Typeface.BOLD)
        setTextColor(thTitle)
        setPadding((16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
        letterSpacing = 0.08f
        setBackgroundColor(thSection)
    }

    private fun makeToggleRow(
        label: String, desc: String, checked: Boolean, dp: Float,
        onToggle: (Boolean) -> Unit
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity     = Gravity.CENTER_VERTICAL
        setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
        setBackgroundColor(thCard)

        val textGroup = LinearLayout(this@KioskSettingsActivity).apply {
            orientation  = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textGroup.addView(TextView(this@KioskSettingsActivity).apply {
            text = label; textSize = 15f
            setTextColor(thTitle)
        })
        textGroup.addView(TextView(this@KioskSettingsActivity).apply {
            text = desc; textSize = 12f
            setTextColor(thSubtitle)
            setPadding(0, (2 * dp).toInt(), 0, 0)
        })
        addView(textGroup)
        addView(SwitchCompat(this@KioskSettingsActivity).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        })
    }

    private fun makeSpinnerRow(
        label: String, desc: String, options: Array<String>,
        selected: Int, dp: Float,
        onSelect: (Int) -> Unit
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
        setBackgroundColor(thCard)

        addView(TextView(this@KioskSettingsActivity).apply {
            text = label; textSize = 15f
            setTextColor(thTitle)
        })
        addView(TextView(this@KioskSettingsActivity).apply {
            text = desc; textSize = 12f
            setTextColor(thSubtitle)
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        })
        addView(Spinner(this@KioskSettingsActivity).apply {
            adapter = ArrayAdapter(
                this@KioskSettingsActivity,
                android.R.layout.simple_spinner_dropdown_item, options
            )
            setSelection(selected, false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) =
                    onSelect(pos)
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
    }

    private fun makeEditRow(
        label: String, desc: String, currentValue: String,
        hint: String, dp: Float,
        onSave: (String) -> Unit
    ): LinearLayout {
        var tvCurrent: TextView? = null
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity     = Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
            setBackgroundColor(thCard)
            isClickable = true; isFocusable = true

            val textGroup = LinearLayout(this@KioskSettingsActivity).apply {
                orientation  = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textGroup.addView(TextView(this@KioskSettingsActivity).apply {
                text = label; textSize = 15f
                setTextColor(thTitle)
            })
            textGroup.addView(TextView(this@KioskSettingsActivity).apply {
                text = desc; textSize = 12f
                setTextColor(thSubtitle)
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            tvCurrent = TextView(this@KioskSettingsActivity).apply {
                text = currentValue.ifEmpty { "Tap to set" }
                textSize = 12f
                setTextColor(if (currentValue.isNotEmpty()) thChevron else thSubtitle)
                setPadding(0, (3 * dp).toInt(), 0, 0)
            }
            textGroup.addView(tvCurrent)
            addView(textGroup)
            addView(TextView(this@KioskSettingsActivity).apply {
                text = "›"; textSize = 22f
                setTextColor(thSubtitle)
                setPadding((8 * dp).toInt(), 0, 0, 0)
            })

            setOnClickListener {
                val et = EditText(this@KioskSettingsActivity).apply {
                    setText(currentValue); this.hint = hint; setSingleLine()
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                    setSelection(text.length)
                }
                val wrapper = LinearLayout(this@KioskSettingsActivity).apply {
                    val pad = (16 * dp).toInt()
                    setPadding(pad, (8 * dp).toInt(), pad, 0)
                    addView(et)
                }
                AlertDialog.Builder(this@KioskSettingsActivity)
                    .setTitle(label)
                    .setView(wrapper)
                    .setPositiveButton("Save") { _, _ ->
                        val value = et.text.toString().trim()
                        onSave(value)
                        tvCurrent?.text = value.ifEmpty { "Tap to set" }
                        tvCurrent?.setTextColor(if (value.isNotEmpty()) thChevron else thSubtitle)
                    }
                    .setNegativeButton("Cancel", null)
                    .create()
                    .also { it.show(); it.applyTheme() }
            }
        }
    }

    private fun makeActionRow(
        label: String, desc: String, dp: Float,
        onClick: () -> Unit
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity     = Gravity.CENTER_VERTICAL
        setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
        setBackgroundColor(thCard)
        isClickable = true; isFocusable = true

        val textGroup = LinearLayout(this@KioskSettingsActivity).apply {
            orientation  = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textGroup.addView(TextView(this@KioskSettingsActivity).apply {
            text = label; textSize = 15f
            setTextColor(thTitle)
        })
        textGroup.addView(TextView(this@KioskSettingsActivity).apply {
            text = desc; textSize = 12f
            setTextColor(thSubtitle)
            setPadding(0, (2 * dp).toInt(), 0, 0)
        })
        addView(textGroup)
        addView(TextView(this@KioskSettingsActivity).apply {
            text = "›"; textSize = 22f
            setTextColor(thSubtitle)
            setPadding((8 * dp).toInt(), 0, 0, 0)
        })
        setOnClickListener { onClick() }
    }

    // ─────────────────────────────────────────────────────────────
    // Managed Apps (whitelist)
    // ─────────────────────────────────────────────────────────────

    private fun showManagedAppsDialog() {
        val pm    = packageManager
        val myPkg = packageName

        val userApps = pm.getInstalledApplications(0)
            .filter { info ->
                info.packageName != myPkg &&
                pm.getLaunchIntentForPackage(info.packageName) != null
            }
            .sortedBy { pm.getApplicationLabel(it).toString() }

        if (userApps.isEmpty()) {
            Toast.makeText(this, "No other apps installed on this device", Toast.LENGTH_SHORT).show()
            return
        }

        val dp    = resources.displayMetrics.density
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val pad   = (16 * dp).toInt()

        val allowed  = kioskPrefs.allowedExtraApps.toMutableSet()
        val scroll   = ScrollView(this)
        val list     = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        scroll.addView(list)

        userApps.forEach { appInfo ->
            val pkg  = appInfo.packageName
            val name = pm.getApplicationLabel(appInfo).toString()

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity     = Gravity.CENTER_VERTICAL
                setPadding(pad, (10 * dp).toInt(), pad, (10 * dp).toInt())
            }
            row.addView(TextView(this).apply {
                text = name; textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                setTextColor(thTitle)
            })
            row.addView(CheckBox(this).apply {
                isChecked = allowed.contains(pkg)
                setOnCheckedChangeListener { _, on ->
                    if (on) allowed.add(pkg) else allowed.remove(pkg)
                }
            })
            list.addView(row)
            list.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, 1)
                    .also { it.marginStart = pad }
                setBackgroundColor(thDivider)
            })
        }

        AlertDialog.Builder(this)
            .setTitle("App Visibility — tick to show on home screen")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                kioskPrefs.allowedExtraApps = allowed.toSet()
                val msg = if (allowed.isEmpty()) "Only Kiosk tiles shown on home screen"
                          else "Kiosk + ${allowed.size} extra app(s) visible"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    // ─────────────────────────────────────────────────────────────
    // Blocked Apps (blacklist) — accessibility service enforces this
    // ─────────────────────────────────────────────────────────────

    private fun showBlockedAppsDialog() {
        val pm    = packageManager
        val myPkg = packageName

        val allApps = pm.getInstalledApplications(0)
            .filter { info ->
                info.packageName != myPkg &&
                pm.getLaunchIntentForPackage(info.packageName) != null
            }
            .sortedBy { pm.getApplicationLabel(it).toString() }

        if (allApps.isEmpty()) {
            Toast.makeText(this, "No other apps found on this device", Toast.LENGTH_SHORT).show()
            return
        }

        val dp    = resources.displayMetrics.density
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val pad   = (16 * dp).toInt()

        val blocked  = kioskPrefs.blockedApps.toMutableSet()
        val scroll   = ScrollView(this)
        val list     = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        scroll.addView(list)

        allApps.forEach { appInfo ->
            val pkg  = appInfo.packageName
            val name = pm.getApplicationLabel(appInfo).toString()

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity     = Gravity.CENTER_VERTICAL
                setPadding(pad, (10 * dp).toInt(), pad, (10 * dp).toInt())
            }
            row.addView(TextView(this).apply {
                text = name; textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                setTextColor(thTitle)
            })
            row.addView(CheckBox(this).apply {
                isChecked = blocked.contains(pkg)
                setOnCheckedChangeListener { _, on ->
                    if (on) blocked.add(pkg) else blocked.remove(pkg)
                }
            })
            list.addView(row)
            list.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, 1)
                    .also { it.marginStart = pad }
                setBackgroundColor(thDivider)
            })
        }

        AlertDialog.Builder(this)
            .setTitle("Blocked Apps — tick to force-close if opened")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                kioskPrefs.blockedApps = blocked.toSet()
                val msg = if (blocked.isEmpty()) "No apps blocked"
                          else "${blocked.size} app(s) will be force-closed if opened"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    // ─────────────────────────────────────────────────────────────
    // App Control — visibility toggle + uninstall
    // ─────────────────────────────────────────────────────────────

    private fun showAppControlDialog() {
        val pm    = packageManager
        val myPkg = packageName

        val userApps = pm.getInstalledApplications(0)
            .filter { info ->
                info.packageName != myPkg &&
                info.flags and ApplicationInfo.FLAG_SYSTEM == 0 &&
                pm.getLaunchIntentForPackage(info.packageName) != null
            }
            .sortedBy { pm.getApplicationLabel(it).toString() }

        if (userApps.isEmpty()) {
            Toast.makeText(this, "No user-installed apps found", Toast.LENGTH_SHORT).show()
            return
        }

        val dp    = resources.displayMetrics.density
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val pad   = (16 * dp).toInt()
        val allowed = kioskPrefs.allowedExtraApps.toMutableSet()

        val scroll = ScrollView(this)
        val list   = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        scroll.addView(list)

        var dialog: AlertDialog? = null

        userApps.forEach { appInfo ->
            val pkg  = appInfo.packageName
            val name = pm.getApplicationLabel(appInfo).toString()

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity     = Gravity.CENTER_VERTICAL
                setPadding(pad, (10 * dp).toInt(), pad, (10 * dp).toInt())
            }

            row.addView(ImageView(this).apply {
                val sz = (36 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                    .also { it.marginEnd = (12 * dp).toInt() }
                scaleType = ImageView.ScaleType.FIT_CENTER
                try { setImageDrawable(pm.getApplicationIcon(pkg)) }
                catch (_: Exception) { setImageResource(android.R.drawable.sym_def_app_icon) }
            })

            val textGroup = LinearLayout(this).apply {
                orientation  = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            }
            textGroup.addView(TextView(this).apply {
                text = name; textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(thTitle)
            })
            textGroup.addView(TextView(this).apply {
                text = pkg; textSize = 10f
                setTextColor(thSubtitle)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            row.addView(textGroup)

            row.addView(SwitchCompat(this).apply {
                isChecked = allowed.contains(pkg)
                layoutParams = LinearLayout.LayoutParams(WRAP, WRAP)
                    .also { it.marginEnd = (8 * dp).toInt() }
                setOnCheckedChangeListener { _, on ->
                    if (on) allowed.add(pkg) else allowed.remove(pkg)
                    kioskPrefs.allowedExtraApps = allowed.toSet()
                }
            })

            row.addView(TextView(this).apply {
                text = "Uninstall"
                textSize = 11f
                setTextColor(Color.parseColor("#EF5350"))
                setTypeface(null, Typeface.BOLD)
                setPadding((8 * dp).toInt(), (5 * dp).toInt(), (8 * dp).toInt(), (5 * dp).toInt())
                background = GradientDrawable().apply {
                    shape        = GradientDrawable.RECTANGLE
                    cornerRadius = 4 * dp
                    setColor(Color.TRANSPARENT)
                    setStroke((1 * dp).toInt(), Color.parseColor("#EF5350"))
                }
                setOnClickListener {
                    AlertDialog.Builder(this@KioskSettingsActivity)
                        .setTitle("Uninstall $name?")
                        .setMessage(
                            "The system uninstall screen will open. " +
                            "Kiosk mode will resume automatically when you return."
                        )
                        .setPositiveButton("Uninstall") { _, _ ->
                            dialog?.dismiss()
                            try { stopLockTask() } catch (_: Exception) {}
                            try {
                                @Suppress("DEPRECATION")
                                startActivity(
                                    Intent(Intent.ACTION_UNINSTALL_PACKAGE,
                                        Uri.parse("package:$pkg"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (e: Exception) {
                                Toast.makeText(this@KioskSettingsActivity,
                                    "Could not open uninstaller", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .create()
                        .also { it.show(); it.applyTheme() }
                }
            })

            list.addView(row)
            list.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, 1)
                    .also { it.marginStart = pad }
                setBackgroundColor(ContextCompat.getColor(this@KioskSettingsActivity, R.color.divider))
            })
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("App Control")
            .setMessage("Toggle: show app on kiosk home  •  Uninstall: remove from device")
            .setView(scroll)
            .setNegativeButton("Done", null)
            .create()
        dialog?.show()
        dialog?.applyTheme()
    }

    // ─────────────────────────────────────────────────────────────
    // Browser allowed-URL management
    // ─────────────────────────────────────────────────────────────

    private fun showBrowserUrlsDialog() {
        val dp      = resources.displayMetrics.density
        val pad     = (16 * dp).toInt()
        val current = kioskPrefs.browserAllowedUrls.toMutableList()

        val tvList = TextView(this).apply {
            text = if (current.isEmpty()) "No restrictions — all URLs allowed"
                   else current.joinToString("\n") { "• $it" }
            textSize = 12f
            setTextColor(thSubtitle)
            setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
        }
        val etNew = EditText(this).apply {
            hint = "https://example.com"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val dialogContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, 0)
            addView(tvList)
            addView(etNew)
        }

        AlertDialog.Builder(this)
            .setTitle("Allowed URL Prefixes")
            .setView(dialogContainer)
            .setPositiveButton("Add") { _, _ ->
                val url = etNew.text.toString().trim()
                if (url.isNotBlank()) {
                    current += url
                    kioskPrefs.browserAllowedUrls = current.toSet()
                    Toast.makeText(this, "Added: $url", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Clear All") { _, _ ->
                kioskPrefs.browserAllowedUrls = emptySet()
                Toast.makeText(this, "All URL restrictions cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    private fun applyRestrictions() {
        DeviceOwnerManager(this).syncAllRestrictions(
            kioskPrefs.restrictDeveloperMode,
            kioskPrefs.restrictFactoryReset,
            kioskPrefs.restrictAppUninstall,
            kioskPrefs.restrictAppPreferences,
            kioskPrefs.restrictCacheClear,
            kioskPrefs.restrictStorageClear
        )
    }

    private fun makeDivider(dp: Float): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 1
        ).also { it.marginStart = (16 * dp).toInt() }
        setBackgroundColor(thDivider)
    }

    // ─────────────────────────────────────────────────────────────
    // Theme helper — apply active Kiosk theme to any AlertDialog
    // ─────────────────────────────────────────────────────────────

    private fun AlertDialog.applyTheme() {
        val dp = resources.displayMetrics.density
        window?.setBackgroundDrawable(
            android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 16f * dp
                setColor(thHeaderBg)
            }
        )
        fun tintViews(v: View) {
            when (v) {
                is EditText     -> { v.setTextColor(thTitle); v.setHintTextColor(thSubtitle) }
                is SwitchCompat -> {
                    val trackOn  = Color.argb(128, Color.red(thTitle), Color.green(thTitle), Color.blue(thTitle))
                    val trackOff = Color.argb( 60, Color.red(thTitle), Color.green(thTitle), Color.blue(thTitle))
                    v.trackTintList = android.content.res.ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(trackOn, trackOff)
                    )
                    v.thumbTintList = android.content.res.ColorStateList.valueOf(thTitle)
                }
                is TextView     -> v.setTextColor(thTitle)
                is LinearLayout -> {
                    // Replace hard-coded section-header panel backgrounds so they
                    // remain readable against the themed dialog background
                    if (v.background is ColorDrawable)
                        v.setBackgroundColor(Color.argb(30,
                            Color.red(thTitle), Color.green(thTitle), Color.blue(thTitle)))
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) tintViews(v.getChildAt(i))
        }
        window?.decorView?.let { tintViews(it) }
        getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(thTitle)
        getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(thSubtitle)
        getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(thSubtitle)
    }

    // ─────────────────────────────────────────────────────────────
    // Audit log export
    // ─────────────────────────────────────────────────────────────

    private fun exportShiftLog() {
        try {
            val logFile = java.io.File(filesDir, "shift_log.csv")
            if (!logFile.exists() || logFile.length() == 0L) {
                android.widget.Toast.makeText(this, "No log entries to export", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "${packageName}.fileprovider", logFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT,
                    "Kiosk Audit Log — ${android.text.format.DateFormat.format("yyyy-MM-dd", System.currentTimeMillis())}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Export Audit Log"))
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "Export failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Change PIN flow
    // ─────────────────────────────────────────────────────────────

    private fun showSetUserPinDialog() {
        val dp  = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val etNew = EditText(this).apply {
            hint = "New user PIN (min 4 digits)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val etConfirm = EditText(this).apply {
            hint = "Confirm PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(paddingLeft, (10 * dp).toInt(), paddingRight, paddingBottom)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, 0)
            addView(etNew); addView(etConfirm)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Set User Access PIN")
            .setView(container)
            .setPositiveButton("Save", null)
            .setNeutralButton("Remove PIN") { _, _ ->
                kioskPrefs.userPin = ""
                Toast.makeText(this, "User PIN removed", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newPin  = etNew.text.toString()
                val confirm = etConfirm.text.toString()
                when {
                    newPin.length < 4 ->
                        Toast.makeText(this, "PIN must be at least 4 digits", Toast.LENGTH_SHORT).show()
                    newPin != confirm ->
                        Toast.makeText(this, "PINs do not match", Toast.LENGTH_SHORT).show()
                    else -> {
                        kioskPrefs.userPin = newPin
                        kioskPrefs.kioskLocked = true
                        Toast.makeText(this, "PIN saved — lock active now", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
        dialog.applyTheme()
    }

    private fun showChangePinDialog() {
        val dp  = resources.displayMetrics.density
        val pad = (16 * dp).toInt()

        val etCurrent = EditText(this).apply {
            hint = "Current PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val etNew = EditText(this).apply {
            hint = "New PIN (min 4 digits)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(paddingLeft, (10 * dp).toInt(), paddingRight, paddingBottom)
        }
        val etConfirm = EditText(this).apply {
            hint = "Confirm new PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(paddingLeft, (6 * dp).toInt(), paddingRight, paddingBottom)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, 0)
            addView(etCurrent); addView(etNew); addView(etConfirm)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Change Admin PIN")
            .setView(container)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val current = etCurrent.text.toString()
                val newPin  = etNew.text.toString()
                val confirm = etConfirm.text.toString()
                when {
                    !blockRepo.checkPin(current) ->
                        Toast.makeText(this, "Current PIN is incorrect", Toast.LENGTH_SHORT).show()
                    newPin.length < 4 ->
                        Toast.makeText(this, "New PIN must be at least 4 digits", Toast.LENGTH_SHORT).show()
                    newPin != confirm ->
                        Toast.makeText(this, "PINs do not match", Toast.LENGTH_SHORT).show()
                    else -> {
                        blockRepo.setPin(newPin)
                        Toast.makeText(this, "PIN changed successfully", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
        dialog.applyTheme()
    }

    // ─────────────────────────────────────────────────────────────
    // Header logo
    // ─────────────────────────────────────────────────────────────

    private fun showLogoOptions() {
        val options = if (kioskPrefs.headerLogoPath.isNotEmpty())
            arrayOf("Upload new logo", "Clear logo (use default)")
        else
            arrayOf("Upload logo from gallery")

        AlertDialog.Builder(this)
            .setTitle("Header Logo")
            .setItems(options) { _, which ->
                when {
                    options[which].startsWith("Upload") -> logoPickerLauncher.launch("image/*")
                    else -> {
                        val old = java.io.File(kioskPrefs.headerLogoPath)
                        if (old.exists()) old.delete()
                        kioskPrefs.headerLogoPath = ""
                        Toast.makeText(this, "Logo cleared — default icon restored", Toast.LENGTH_SHORT).show()
                        buildScreen()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    // ─────────────────────────────────────────────────────────────
    // OTA update
    // ─────────────────────────────────────────────────────────────

    private fun showOtaCheckNow(otaPrefs: OtaPrefs, otaMgr: OtaUpdateManager) {
        if (otaPrefs.updateUrl.isEmpty()) {
            Toast.makeText(this, "Set an update server URL first", Toast.LENGTH_SHORT).show()
            return
        }
        val dp  = resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val spinner = ProgressBar(this).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).also { it.gravity = Gravity.CENTER_HORIZONTAL }
        }
        val tvStatus = TextView(this).apply {
            text = "Checking for updates…"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(thTitle)
            setPadding(0, (12 * dp).toInt(), 0, 0)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity     = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad, pad, pad)
            addView(spinner); addView(tvStatus)
        }
        val dialog = AlertDialog.Builder(this)
            .setView(content).setCancelable(false).create()
        dialog.show()
        dialog.applyTheme()

        lifecycleScope.launch {
            val update = otaMgr.checkForUpdate()
            dialog.dismiss()
            if (update == null) {
                otaPrefs.clearPending()
                Toast.makeText(this@KioskSettingsActivity, "Already up to date", Toast.LENGTH_SHORT).show()
            } else {
                otaPrefs.pendingVersionCode  = update.versionCode
                otaPrefs.pendingVersionName  = update.versionName
                otaPrefs.pendingApkUrl       = update.apkUrl
                otaPrefs.pendingReleaseNotes = update.releaseNotes
                showOtaInstallDialog(otaPrefs, otaMgr, update)
            }
            buildScreen()
        }
    }

    private fun showOtaInstallDialog(
        otaPrefs: OtaPrefs, otaMgr: OtaUpdateManager, update: OtaUpdateManager.UpdateInfo
    ) {
        val msg = buildString {
            append("Version ${update.versionName} is available.")
            if (update.releaseNotes.isNotEmpty()) append("\n\n${update.releaseNotes}")
            append("\n\nThe app will restart automatically after installation.")
        }
        AlertDialog.Builder(this)
            .setTitle("Update Available")
            .setMessage(msg)
            .setPositiveButton("Download & Install") { _, _ ->
                startOtaDownload(otaPrefs, otaMgr, update)
            }
            .setNegativeButton("Later", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    private fun startOtaDownload(
        otaPrefs: OtaPrefs, otaMgr: OtaUpdateManager, update: OtaUpdateManager.UpdateInfo
    ) {
        val dp  = resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max          = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val tvPct = TextView(this).apply {
            text = "0 %"; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(thSubtitle)
            setPadding(0, (6 * dp).toInt(), 0, 0)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, (12 * dp).toInt())
            addView(bar); addView(tvPct)
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Downloading v${update.versionName}")
            .setView(content).setCancelable(false).create()
        dlg.show()
        dlg.applyTheme()

        lifecycleScope.launch {
            val apkFile = otaMgr.downloadApk(update.apkUrl) { pct ->
                withContext(Dispatchers.Main) {
                    bar.progress = pct
                    tvPct.text   = "$pct %"
                }
            }
            dlg.dismiss()
            if (apkFile == null) {
                Toast.makeText(
                    this@KioskSettingsActivity,
                    "Download failed — check URL and connection",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                AlertDialog.Builder(this@KioskSettingsActivity)
                    .setTitle("Ready to Install")
                    .setMessage("v${update.versionName} downloaded.\n\nThe app will restart to complete the update. Install now?")
                    .setPositiveButton("Install Now") { _, _ ->
                        otaMgr.backupCurrentApk()
                        otaMgr.installApk(apkFile)
                        otaPrefs.clearPending()
                    }
                    .setNegativeButton("Cancel") { _, _ -> apkFile.delete() }
                    .create()
                    .also { it.show(); it.applyTheme() }
            }
        }
    }

    private fun showOtaRollbackDialog(otaPrefs: OtaPrefs, otaMgr: OtaUpdateManager) {
        AlertDialog.Builder(this)
            .setTitle("Rollback to Previous Version")
            .setMessage("Restore v${otaPrefs.backupVersionName}?\n\nThe app will restart to complete the rollback.")
            .setPositiveButton("Rollback") { _, _ -> otaMgr.rollback() }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    // ─────────────────────────────────────────────────────────────
    // User profiles management
    // ─────────────────────────────────────────────────────────────

    private fun showUserProfilesDialog(userProfs: UserProfilePrefs) {
        val dp    = resources.displayMetrics.density
        val pad   = (16 * dp).toInt()
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val scroll = ScrollView(this)
        val root   = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (4 * dp).toInt(), pad, (4 * dp).toInt())
        }
        scroll.addView(root)
        var dialog: AlertDialog? = null

        fun refresh() {
            root.removeAllViews()
            val names = userProfs.profileNames
            if (names.isEmpty()) {
                root.addView(TextView(this).apply {
                    text = "No profiles yet — tap Add Profile to create one"
                    textSize = 13f
                    setTextColor(thSubtitle)
                    setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
                })
            } else {
                names.forEachIndexed { idx, name ->
                    val pin = userProfs.getProfilePin(name)
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity     = Gravity.CENTER_VERTICAL
                        setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
                    }
                    val tg = LinearLayout(this).apply {
                        orientation  = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                    }
                    tg.addView(TextView(this).apply {
                        text = name; textSize = 15f
                        setTextColor(thTitle)
                    })
                    tg.addView(TextView(this).apply {
                        text = if (pin.isEmpty()) "No PIN" else "PIN set"
                        textSize = 12f
                        setTextColor(thSubtitle)
                    })
                    row.addView(tg)
                    row.addView(TextView(this).apply {
                        text = "Delete"; textSize = 11f
                        setTextColor(android.graphics.Color.parseColor("#EF5350"))
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE; cornerRadius = 4 * dp
                            setColor(android.graphics.Color.TRANSPARENT)
                            setStroke((1 * dp).toInt(), android.graphics.Color.parseColor("#EF5350"))
                        }
                        setOnClickListener {
                            AlertDialog.Builder(this@KioskSettingsActivity)
                                .setTitle("Delete \"$name\"?")
                                .setMessage("This profile and its PIN will be permanently removed.")
                                .setPositiveButton("Delete") { _, _ ->
                                    userProfs.deleteProfile(name)
                                    refresh()
                                    buildScreen()
                                }
                                .setNegativeButton("Cancel", null)
                                .create()
                                .also { it.show(); it.applyTheme() }
                        }
                    })
                    root.addView(row)
                    if (idx < names.size - 1) {
                        root.addView(View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(MATCH, 1)
                            setBackgroundColor(ContextCompat.getColor(this@KioskSettingsActivity, R.color.divider))
                        })
                    }
                }
            }
        }
        refresh()

        dialog = AlertDialog.Builder(this)
            .setTitle("User Profiles")
            .setView(scroll)
            .setPositiveButton("Add Profile", null)
            .setNegativeButton("Close", null)
            .create()
        dialog?.setOnShowListener {
            dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                showAddProfileDialog(userProfs) { refresh(); buildScreen() }
            }
        }
        dialog?.show()
        dialog?.applyTheme()
    }

    private fun showAddProfileDialog(userProfs: UserProfilePrefs, onAdded: () -> Unit) {
        val dp  = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val etName = android.widget.EditText(this).apply {
            hint      = "Profile name (e.g. Student A)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val etPin = android.widget.EditText(this).apply {
            hint      = "Optional PIN (leave blank for no PIN)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                        android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(paddingLeft, (8 * dp).toInt(), paddingRight, paddingBottom)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, 0)
            addView(etName); addView(etPin)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Add Profile")
            .setView(container)
            .setPositiveButton("Add", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = etName.text.toString().trim()
                val pin  = etPin.text.toString().trim()
                when {
                    name.isEmpty() ->
                        Toast.makeText(this, "Enter a profile name", Toast.LENGTH_SHORT).show()
                    name in userProfs.profileNames ->
                        Toast.makeText(this, "\"$name\" already exists", Toast.LENGTH_SHORT).show()
                    else -> {
                        userProfs.addProfile(name)
                        if (pin.isNotEmpty()) userProfs.setProfilePin(name, pin)
                        Toast.makeText(this, "Profile \"$name\" created", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                        onAdded()
                    }
                }
            }
        }
        dialog.show()
        dialog.applyTheme()
    }

    // ─────────────────────────────────────────────────────────────
    // Shift log viewer
    // ─────────────────────────────────────────────────────────────

    private fun showShiftLogDialog(shiftLog: UserShiftLog) {
        val entries = shiftLog.getRecentEntries()
        val dp  = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        if (entries.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Shift Log")
                .setMessage("No session events recorded yet.\n\nEvents appear here when user profiles start or end a session.")
                .setPositiveButton("OK", null)
                .create()
                .also { it.show(); it.applyTheme() }
            return
        }
        val scroll = ScrollView(this)
        val root   = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, (8 * dp).toInt())
        }
        scroll.addView(root)
        entries.forEach { entry ->
            val icon  = if (entry.type == "START") "▶" else "■"
            val color = if (entry.type == "START") R.color.colorPrimary else R.color.textSecondary
            val detail = if (entry.type == "END" && entry.durationMin > 0)
                "${entry.timestamp}  •  ${entry.durationMin}m"
            else entry.timestamp
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity     = Gravity.CENTER_VERTICAL
                setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
            }
            row.addView(TextView(this).apply {
                text = icon; textSize = 16f
                setTextColor(ContextCompat.getColor(this@KioskSettingsActivity, color))
                setPadding(0, 0, (10 * dp).toInt(), 0)
            })
            val tg = LinearLayout(this).apply {
                orientation  = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            tg.addView(TextView(this).apply {
                text = entry.profile; textSize = 14f
                setTextColor(thTitle)
            })
            tg.addView(TextView(this).apply {
                text = detail; textSize = 11f
                setTextColor(thSubtitle)
            })
            row.addView(tg)
            root.addView(row)
            root.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                    .also { it.marginStart = (4 * dp).toInt() }
                setBackgroundColor(ContextCompat.getColor(this@KioskSettingsActivity, R.color.divider))
            })
        }
        AlertDialog.Builder(this)
            .setTitle("Shift Log  (${entries.size} events)")
            .setView(scroll)
            .setPositiveButton("Export") { _, _ -> exportShiftLog() }
            .setNeutralButton("Clear All") { _, _ ->
                shiftLog.clearLog()
                buildScreen()
                Toast.makeText(this, "Shift log cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    // ─────────────────────────────────────────────────────────────
    // Proxy configuration
    // ─────────────────────────────────────────────────────────────

    private fun applyProxy() {
        val dom = com.android.kiosk.security.DeviceOwnerManager(this)
        if (!dom.isDeviceOwner) {
            Toast.makeText(this, "Device Owner required for proxy configuration", Toast.LENGTH_LONG).show()
            kioskPrefs.proxyEnabled = false
            buildScreen()
            return
        }
        if (kioskPrefs.proxyEnabled) {
            if (kioskPrefs.proxyHost.isEmpty()) {
                Toast.makeText(this, "Enter a proxy host first", Toast.LENGTH_SHORT).show()
                return
            }
            dom.setGlobalProxy(kioskPrefs.proxyHost, kioskPrefs.proxyPort, kioskPrefs.proxyExclusions)
            Toast.makeText(this, "Proxy applied: ${kioskPrefs.proxyHost}:${kioskPrefs.proxyPort}", Toast.LENGTH_SHORT).show()
        } else {
            dom.clearProxy()
            Toast.makeText(this, "Proxy cleared", Toast.LENGTH_SHORT).show()
        }
    }

    // ─────────────────────────────────────────────────────────────
    // CA certificate install + expiry
    // ─────────────────────────────────────────────────────────────

    private data class CertInfo(val subject: String, val expiryStr: String, val daysUntilExpiry: Int)

    private fun parseCertInfo(path: String): CertInfo? = try {
        val file = java.io.File(path)
        if (!file.exists()) null
        else {
            val cf   = java.security.cert.CertificateFactory.getInstance("X.509")
            val cert = file.inputStream().use { cf.generateCertificate(it) }
                       as java.security.cert.X509Certificate
            val expiry  = cert.notAfter
            val subject = cert.subjectDN.name
                .split(",").firstOrNull { it.trim().startsWith("CN=") }
                ?.substringAfter("CN=") ?: cert.subjectDN.name
            val days = ((expiry.time - System.currentTimeMillis()) / 86_400_000L).toInt()
            val fmt  = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
            CertInfo(subject, fmt.format(expiry), days)
        }
    } catch (_: Exception) { null }

    private fun showCertInstallOptions(certInfo: CertInfo?) {
        val options = if (certInfo != null)
            arrayOf("Replace certificate", "Remove certificate")
        else
            arrayOf("Install from file")
        AlertDialog.Builder(this)
            .setTitle("CA Certificate")
            .setItems(options) { _, which ->
                when {
                    options[which].startsWith("Install") || options[which].startsWith("Replace") ->
                        certPickerLauncher.launch(arrayOf("*/*"))
                    else -> {
                        val p = kioskPrefs.caCertPath
                        if (p.isNotEmpty()) java.io.File(p).delete()
                        kioskPrefs.caCertPath = ""
                        buildScreen()
                        Toast.makeText(this,
                            "Certificate removed from storage — uninstall via Settings → Security if needed",
                            Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyTheme() }
    }

    private fun installCertFromUri(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || bytes.isEmpty()) {
                Toast.makeText(this, "Could not read certificate file", Toast.LENGTH_SHORT).show()
                return
            }
            try {
                val cf = java.security.cert.CertificateFactory.getInstance("X.509")
                cf.generateCertificate(bytes.inputStream())
            } catch (e: Exception) {
                Toast.makeText(this, "Invalid certificate: ${e.message}", Toast.LENGTH_LONG).show()
                return
            }
            val certDir  = java.io.File(filesDir, "certs").apply { mkdirs() }
            val certFile = java.io.File(certDir, "ca_cert.der")
            certFile.writeBytes(bytes)
            kioskPrefs.caCertPath = certFile.absolutePath
            val dom = com.android.kiosk.security.DeviceOwnerManager(this)
            if (dom.isDeviceOwner) {
                val ok = dom.installCaCert(bytes)
                Toast.makeText(this,
                    if (ok) "CA certificate installed successfully"
                    else "Saved — Device Owner install failed (try Settings → Security)",
                    Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this,
                    "Certificate saved — Device Owner required for automatic system install",
                    Toast.LENGTH_LONG).show()
            }
            buildScreen()
        } catch (e: Exception) {
            Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveLogoFromUri(uri: Uri) {
        try {
            val input = contentResolver.openInputStream(uri) ?: return
            val bm = BitmapFactory.decodeStream(input)
            input.close()
            if (bm == null) {
                Toast.makeText(this, "Could not read image", Toast.LENGTH_SHORT).show()
                return
            }
            val file = java.io.File(filesDir, "header_logo.png")
            val out = java.io.FileOutputStream(file)
            bm.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush(); out.close()
            kioskPrefs.headerLogoPath = file.absolutePath
            Toast.makeText(this, "Logo saved — visible in kiosk header", Toast.LENGTH_SHORT).show()
            buildScreen()
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to save logo: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
