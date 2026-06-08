package com.android.kiosk.presentation.kiosk

import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.pm.ActivityInfo
import android.view.WindowInsets
import android.view.WindowManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.net.Uri
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.android.kiosk.R
import com.android.kiosk.data.repository.BlockRepository
import com.android.kiosk.notification.EduAccessibilityService
import com.android.kiosk.notification.EmailNotificationManager
import com.android.kiosk.notification.MonitoringService
import com.android.kiosk.notification.NotificationPrefs
import com.android.kiosk.presentation.home.HomeActivity
import com.android.kiosk.presentation.logs.LogsActivity
import com.android.kiosk.presentation.settings.NotificationSettingsActivity
import com.android.kiosk.security.DeviceOwnerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import android.util.Log
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.nfc.NfcAdapter
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContracts

class KioskHomeActivity : AppCompatActivity() {

    private lateinit var notifPrefs: NotificationPrefs
    private lateinit var blockRepo: BlockRepository
    private lateinit var emailMgr: EmailNotificationManager
    private lateinit var kioskSettings: KioskSettingsPrefs
    private lateinit var tvAppSubtitle: TextView

    // Status widget views
    private lateinit var ivBatteryIcon: ImageView
    private lateinit var tvBatteryPct: TextView
    private lateinit var tvWifi: TextView
    private lateinit var widgetWifi: LinearLayout
    private lateinit var vWifiDot: View
    private lateinit var tvVolume: TextView
    private lateinit var tvBrightness: TextView

    // Device Health chip views
    private lateinit var ivHealthIcon: ImageView
    private lateinit var tvDeviceHealthChip: TextView

    // Footer views — weather · AQI · city · IP · version
    private lateinit var ivFooterWeather: ImageView
    private lateinit var tvFooterTemp: TextView
    private lateinit var ivFooterAqi: ImageView
    private lateinit var tvFooterAqi: TextView
    private lateinit var tvFooterCity: TextView
    private lateinit var tvFooterIp: TextView
    private lateinit var tvFooterVersion: TextView

    private var weatherData: FooterWeatherData? = null
    private var weatherFetchMs = 0L

    private var wasInsideWindow = true   // tracks access-window state for auto-refresh

    private var browserFavicon: Bitmap? = null
    private var browserFaviconLoadedFor = ""

    // User access PIN — persisted to SharedPreferences so it survives activity recreation
    private val screenLockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) kioskSettings.kioskLocked = true
        }
    }

    // Display overlay views (Extra Dim / Eye Comfort)
    private var extraDimOverlay: View? = null
    private var eyeComfortOverlay: View? = null
    private val displayPrefs by lazy { getSharedPreferences("kiosk_display", MODE_PRIVATE) }

    // ── Hardware & Peripherals ────────────────────────────────────
    private var sensorManager: SensorManager? = null
    private var tamperAccel: Sensor? = null
    private var lastTamperAlertMs = 0L
    private val barcodeBuffer = StringBuilder()
    private var barcodeLastKeyMs = 0L
    private var nfcAdapter: NfcAdapter? = null
    private var cameraOutputUri: android.net.Uri? = null

    private val cameraCaptureResult = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            Toast.makeText(this, "Visitor photo captured", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                emailMgr.sendEvent(emailMgr.buildEvent(
                    com.android.kiosk.notification.EmailNotificationManager.EventType.APP_ACCESS,
                    "Visitor photo captured via Kiosk camera tile"
                ))
            }
        }
    }

    private val qrScanResult = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val code = result.data?.getStringExtra("SCAN_RESULT") ?: return@registerForActivityResult
            handleBarcodeScan(code)
        }
    }

    private val tamperListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
            val x = event.values[0]; val y = event.values[1]; val z = event.values[2]
            val g = Math.sqrt((x * x + y * y + z * z).toDouble())
            val now = System.currentTimeMillis()
            if (g > 20.0 && now - lastTamperAlertMs > 30_000L) {
                lastTamperAlertMs = now
                onTamperDetected()
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusRunnable = object : Runnable {
        override fun run() {
            updateStatusWidgets()
            statusHandler.postDelayed(this, 30_000)
        }
    }

    // Idle timeout → screensaver
    private val idleHandler  = Handler(Looper.getMainLooper())
    private val idleRunnable = Runnable { launchScreensaver() }

    private val sessionHandler  = Handler(Looper.getMainLooper())
    private val sessionRunnable = Runnable { onSessionExpired() }

    private val appBlockedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != EduAccessibilityService.ACTION_APP_BLOCKED) return
            val name = intent.getStringExtra(EduAccessibilityService.EXTRA_BLOCKED_APP_NAME) ?: "That app"
            Toast.makeText(this@KioskHomeActivity,
                "$name is restricted by your administrator",
                Toast.LENGTH_SHORT).show()
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_BATTERY_CHANGED) return
            val level  = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale  = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val pct    = if (scale > 0) level * 100 / scale else 0
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                           status == BatteryManager.BATTERY_STATUS_FULL
            val color  = when {
                pct > 50 -> Color.WHITE
                pct > 20 -> Color.parseColor("#FFD600")
                else     -> Color.parseColor("#EF5350")
            }
            tvBatteryPct.text = if (charging) "$pct% ⚡" else "$pct% ↓"
            tvBatteryPct.setTextColor(color)
            ivBatteryIcon.imageTintList = ColorStateList.valueOf(color)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Dark theme is now initialised in EduPlayerApp.onCreate() for all activities.
        super.onCreate(savedInstanceState)

        kioskSettings = KioskSettingsPrefs(this)

        // Apply orientation lock before layout
        requestedOrientation = when (kioskSettings.orientation) {
            1    -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            2    -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }

        // Apply screenshot / screen-recording block
        if (kioskSettings.screenshotBlock)
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)

        // Keep screen on so Samsung's native display timeout doesn't fire before our
        // idle screensaver timer — without this, SCREEN_OFF triggers onPause() which
        // cancels the handler, and the screensaver never launches.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(R.layout.activity_kiosk_home)

        // Transparent system bars: spacer views in the layout carry the exact header/footer colour
        // so there is no Samsung scrim difference between the bar and the app content.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.kiosk_root_layout)) { _, insets ->
            val statusH = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val navH    = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            findViewById<View>(R.id.status_bar_spacer)?.let { it.layoutParams = it.layoutParams.also { lp -> lp.height = statusH } }
            findViewById<View>(R.id.nav_bar_spacer)?.let    { it.layoutParams = it.layoutParams.also { lp -> lp.height = navH    } }
            insets
        }

        notifPrefs = NotificationPrefs(this)
        blockRepo  = BlockRepository(this)
        emailMgr   = EmailNotificationManager(this)

        tvAppSubtitle = findViewById(R.id.tv_app_subtitle)
        updateDeviceNameHeader()

        DeviceOwnerManager(this).let { dom ->
            if (dom.isDeviceOwner) {
                dom.applyProtections()
                notifPrefs.deviceOwnerProtectionEnabled = true
            }
        }

        if (notifPrefs.isMonitoringNeeded()) MonitoringService.start(this)

        // Request READ_PHONE_STATE for IMEI/serial capture on Android 6–9
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                arrayOf(Manifest.permission.READ_PHONE_STATE), 0)
        }

        // Request ACCESS_FINE_LOCATION for WiFi signal strength (RSSI)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1)
        }

        ivBatteryIcon = findViewById(R.id.iv_battery_icon)
        tvBatteryPct  = findViewById(R.id.tv_battery_pct)
        tvWifi          = findViewById(R.id.tv_wifi)
        widgetWifi      = findViewById(R.id.widget_wifi)
        vWifiDot        = findViewById(R.id.v_wifi_dot)
        tvVolume        = findViewById(R.id.tv_volume)
        tvBrightness    = findViewById(R.id.tv_brightness)

        ivHealthIcon      = findViewById(R.id.iv_health_icon)
        tvDeviceHealthChip = findViewById(R.id.tv_device_health_chip)

        // Widget tap → interactive controls
        findViewById<LinearLayout>(R.id.widget_battery_card).setOnClickListener { showBatteryInfo() }
        widgetWifi.setOnClickListener { showWifiInfo() }
        findViewById<LinearLayout>(R.id.widget_volume).setOnClickListener { showVolumeControl() }
        findViewById<LinearLayout>(R.id.widget_brightness).setOnClickListener { showDisplaySettings() }
        findViewById<LinearLayout>(R.id.widget_device_health).setOnClickListener { showDeviceHealthDialog() }

        ivFooterWeather = findViewById(R.id.iv_footer_weather)
        tvFooterTemp    = findViewById(R.id.tv_footer_temp)
        ivFooterAqi     = findViewById(R.id.iv_footer_aqi)
        tvFooterAqi     = findViewById(R.id.tv_footer_aqi)
        tvFooterCity    = findViewById(R.id.tv_footer_city)
        tvFooterIp      = findViewById(R.id.tv_footer_ip)
        tvFooterVersion = findViewById(R.id.tv_footer_version)

        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) { "2.0" }
        tvFooterVersion.text = "v$versionName"

        restoreDisplaySettings()

        findViewById<ImageButton>(R.id.btn_overflow).setOnClickListener { showAdminGate(it) }
        findViewById<ImageView>(R.id.iv_footer_pin).setOnClickListener { showUserPinSettings() }
        findViewById<ImageView>(R.id.iv_footer_restart).setOnClickListener { showRestartDialog() }

        // Register here (not onResume) so ACTION_SCREEN_OFF is caught even after onPause fires.
        // Android fires onPause before the screen actually turns off, so a receiver registered
        // only in onResume/unregistered in onPause misses every screen-off event.
        registerReceiver(screenLockReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onResume() {
        super.onResume()
        notifPrefs.lastActiveMs = System.currentTimeMillis()
        val dom = DeviceOwnerManager(this)
        if (dom.isLockTaskPermitted() && notifPrefs.deviceOwnerProtectionEnabled) {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
                startLockTask()
            }
            // Keep all whitelisted apps inside lock task so they launch without exiting kiosk
            dom.updateLockTaskPackages(kioskSettings.allowedExtraApps.toTypedArray())
        }

        // Log SHIFT_START the first time the access window opens each day
        if (kioskSettings.accessWindowEnabled) {
            val cal   = java.util.Calendar.getInstance()
            val hour  = cal.get(java.util.Calendar.HOUR_OF_DAY)
            val today = "${cal.get(java.util.Calendar.YEAR)}-${cal.get(java.util.Calendar.MONTH) + 1}-${cal.get(java.util.Calendar.DAY_OF_MONTH)}"
            if (hour == kioskSettings.accessStartHour && kioskSettings.lastShiftStartDate != today) {
                kioskSettings.lastShiftStartDate = today
                lifecycleScope.launch {
                    emailMgr.sendEvent(emailMgr.buildEvent(
                        EmailNotificationManager.EventType.SHIFT_START,
                        "Access window opened at ${kioskSettings.accessStartHour}:00"
                    ))
                }
            }
        }

        // Re-apply kiosk settings that may have changed in KioskSettingsActivity
        if (kioskSettings.keepScreenOn)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (kioskSettings.screenshotBlock)
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)

        requestedOrientation = when (kioskSettings.orientation) {
            1    -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            2    -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }

        updateDeviceNameHeader()
        applyBodyTheme()
        refreshTiles()

        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ContextCompat.registerReceiver(this, appBlockedReceiver,
            IntentFilter(EduAccessibilityService.ACTION_APP_BLOCKED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        statusHandler.removeCallbacks(statusRunnable)
        updateStatusWidgets()
        statusHandler.postDelayed(statusRunnable, 30_000)

        // Restart idle timer here too — onWindowFocusChanged is unreliable on Samsung One UI
        // when returning from KioskSettingsActivity, so the timer would never start after
        // the user enables the screensaver in settings and presses Back.
        resetIdleTimer()
        resetSessionTimer()

        // Silent background OTA check — result stored in OtaPrefs; admin sees it in Settings
        val otaPrefs = OtaPrefs(this)
        if (otaPrefs.enabled && otaPrefs.updateUrl.isNotEmpty()) {
            val otaMgr = OtaUpdateManager(this)
            if (otaMgr.isDueForCheck()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val update = otaMgr.checkForUpdate()
                    if (update != null) {
                        otaPrefs.pendingVersionCode  = update.versionCode
                        otaPrefs.pendingVersionName  = update.versionName
                        otaPrefs.pendingApkUrl       = update.apkUrl
                        otaPrefs.pendingReleaseNotes = update.releaseNotes
                    }
                }
            }
        }

        // Hardware: init NFC adapter and tamper sensor references
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        tamperAccel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        // Hardware: start tamper detection if configured
        if (kioskSettings.tamperDetectionEnabled) startTamperDetection()

        // Hardware: enable NFC foreground dispatch if configured
        if (kioskSettings.nfcEnabled) enableNfcForegroundDispatch()

    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (kioskSettings.immersiveMode) applyImmersiveMode()
        // Checked here (not onResume) so the window is truly interactive when the dialog shows.
        // onResume can fire before the window is fully visible, causing the first tap to be
        // "swallowed" by the waking touch event rather than reaching the PIN dialog.
        var showingPinGate = false
        if (kioskSettings.userPinEnabled && kioskSettings.userPin.isNotEmpty() && kioskSettings.kioskLocked) {
            kioskSettings.kioskLocked = false
            showKioskPinGate()
            showingPinGate = true
        }
        if (!showingPinGate) {
            val profilePrefs = UserProfilePrefs(this)
            if (profilePrefs.showProfileSelectorOnStart
                    && profilePrefs.profileNames.isNotEmpty()
                    && profilePrefs.activeProfile.isEmpty()) {
                showProfileSelector(profilePrefs)
            }
        }
        resetIdleTimer()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        resetIdleTimer()
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(batteryReceiver) } catch (e: Exception) { /* not registered */ }
        try { unregisterReceiver(appBlockedReceiver) } catch (e: Exception) { /* not registered */ }
        statusHandler.removeCallbacks(statusRunnable)
        stopTamperDetection()
        try { nfcAdapter?.disableForegroundDispatch(this) } catch (e: Exception) { /* NFC not available */ }
        // Do NOT stop the idle timer here — the main looper keeps running while paused,
        // so the Handler fires correctly even when Samsung's Dream takes focus.
        // Stopping here was the bug: Dream → onPause() → stopIdleTimer() → timer gone.
    }

    override fun onDestroy() {
        super.onDestroy()
        try { unregisterReceiver(screenLockReceiver) } catch (e: Exception) { /* not registered */ }
        stopIdleTimer()
        stopSessionTimer()
        stopTamperDetection()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val action = intent.action ?: return
        if (action == NfcAdapter.ACTION_NDEF_DISCOVERED ||
            action == NfcAdapter.ACTION_TAG_DISCOVERED ||
            action == NfcAdapter.ACTION_TECH_DISCOVERED) {
            handleNfcTag(intent)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Suppress back — kiosk mode, students cannot exit
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (kioskSettings.volumeKeysLocked &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (kioskSettings.peripheralBarcodeEnabled && event.action == KeyEvent.ACTION_DOWN) {
            val now = System.currentTimeMillis()
            if (now - barcodeLastKeyMs > 150L && barcodeBuffer.isNotEmpty()) {
                barcodeBuffer.clear()
            }
            barcodeLastKeyMs = now
            when (event.keyCode) {
                KeyEvent.KEYCODE_ENTER -> {
                    val code = barcodeBuffer.toString().trim()
                    barcodeBuffer.clear()
                    if (code.length >= 3) { handleBarcodeScan(code); return true }
                }
                else -> {
                    val ch = event.unicodeChar.toChar()
                    if (ch.code > 0) barcodeBuffer.append(ch)
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ─────────────────────────────────────────────────────────────
    // Interactive widget controls
    // ─────────────────────────────────────────────────────────────

    private fun showDisplaySettings() {
        val dp   = resources.displayMetrics.density
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT

        val lp = window.attributes
        val currentPct = if (lp.screenBrightness > 0f) (lp.screenBrightness * 100).toInt()
        else try { Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100 / 255 }
             catch (e: Settings.SettingNotFoundException) { 50 }

        val scrollView = ScrollView(this)
        val container  = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, (8 * dp).toInt())
        }
        scrollView.addView(container)

        // ── Brightness ──────────────────────────────────────────
        container.addView(TextView(this).apply {
            text = "☀  Brightness"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
            setPadding(0, (8 * dp).toInt(), 0, 0)
        })
        val tvBVal = TextView(this).apply {
            text = "$currentPct%"
            textSize = 32f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.colorPrimary))
        }
        container.addView(tvBVal)
        val brightnessSeek = SeekBar(this).apply {
            max = 100; progress = currentPct
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).also { it.bottomMargin = (6 * dp).toInt() }
        }
        container.addView(brightnessSeek)
        brightnessSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                val safe = progress.coerceAtLeast(5)
                window.attributes = window.attributes.also { it.screenBrightness = safe / 100f }
                tvBVal.text = "$safe%"; tvBrightness.text = "$safe%"
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        container.addView(makeDivider(dp))

        // ── Adaptive Brightness ──────────────────────────────────
        val isAdaptive = try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) ==
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        } catch (_: Exception) { false }
        container.addView(makeToggleRow(
            "Adaptive Brightness", "Auto-adjust based on ambient light sensor",
            isAdaptive, dp
        ) { enabled ->
            if (!Settings.System.canWrite(this)) {
                Toast.makeText(this, "Grant 'Modify system settings' permission first", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))
            } else {
                Settings.System.putInt(
                    contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    if (enabled) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                    else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
            }
        })

        container.addView(makeDivider(dp))

        // ── Dark Theme ───────────────────────────────────────────
        container.addView(makeToggleRow(
            "Dark Theme", "Switch app to dark background",
            displayPrefs.getBoolean("dark_theme", false), dp
        ) { applyDarkTheme(it) })

        container.addView(makeDivider(dp))

        // ── Extra Dim ────────────────────────────────────────────
        container.addView(makeToggleRow(
            "Extra Dim", "Go below minimum brightness level",
            displayPrefs.getBoolean("extra_dim", false), dp
        ) { applyExtraDim(it) })

        container.addView(makeDivider(dp))

        // ── Eye Comfort ──────────────────────────────────────────
        container.addView(makeToggleRow(
            "Eye Comfort", "Warm amber filter to reduce blue light",
            displayPrefs.getBoolean("eye_comfort", false), dp
        ) { applyEyeComfort(it) })

        AlertDialog.Builder(this)
            .setTitle("Display Settings")
            .setView(scrollView)
            .setPositiveButton("Done", null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun makeDivider(dp: Float): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()).also {
            it.topMargin    = (8 * dp).toInt()
            it.bottomMargin = (8 * dp).toInt()
        }
        setBackgroundColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.divider))
    }

    // ─────────────────────────────────────────────────────────────
    // Theme helper — apply active Kiosk theme to any AlertDialog
    // ─────────────────────────────────────────────────────────────

    private fun AlertDialog.applyKioskTheme() {
        val t  = KioskThemes.getById(kioskSettings.bodyThemeIndex)
        val dp = resources.displayMetrics.density
        window?.setBackgroundDrawable(
            android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 16f * dp
                setColor(t.headerColor)
            }
        )
        val textColor   = t.headerTextColor
        val subtleColor = t.headerSubtleColor
        fun tintViews(v: View) {
            when (v) {
                is EditText      -> { v.setTextColor(textColor); v.setHintTextColor(subtleColor) }
                is androidx.appcompat.widget.SwitchCompat -> {
                    val trackOn  = Color.argb(128, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
                    val trackOff = Color.argb( 60, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
                    v.trackTintList = android.content.res.ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(trackOn, trackOff)
                    )
                    v.thumbTintList = android.content.res.ColorStateList.valueOf(textColor)
                }
                is android.widget.TextView -> v.setTextColor(textColor)
                is LinearLayout  -> {
                    // Replace hard-coded section-header panel backgrounds so they
                    // remain readable against the themed dialog background
                    if (v.background is android.graphics.drawable.ColorDrawable)
                        v.setBackgroundColor(Color.argb(30,
                            Color.red(textColor), Color.green(textColor), Color.blue(textColor)))
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) tintViews(v.getChildAt(i))
        }
        window?.decorView?.let { tintViews(it) }
        getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(textColor)
        getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(subtleColor)
        getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(subtleColor)
    }

    private fun makeToggleRow(
        label: String, desc: String, checked: Boolean, dp: Float,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val t    = KioskThemes.getById(kioskSettings.bodyThemeIndex)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity     = Gravity.CENTER_VERTICAL
            setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())

            val textGroup = LinearLayout(this@KioskHomeActivity).apply {
                orientation  = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            }
            textGroup.addView(TextView(this@KioskHomeActivity).apply {
                text = label; textSize = 15f; setTypeface(null, Typeface.BOLD)
                setTextColor(t.headerTextColor)
            })
            textGroup.addView(TextView(this@KioskHomeActivity).apply {
                text = desc; textSize = 11f
                setTextColor(t.headerSubtleColor)
            })
            addView(textGroup)

            addView(SwitchCompat(this@KioskHomeActivity).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            })
        }
    }

    private fun applyDarkTheme(enabled: Boolean) {
        displayPrefs.edit().putBoolean("dark_theme", enabled).apply()
        AppCompatDelegate.setDefaultNightMode(
            if (enabled) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
        // recreate() applies the new night mode to the current activity immediately;
        // sub-apps will inherit it via AppCompatDelegate's process-wide setting.
        recreate()
    }

    private fun applyExtraDim(enabled: Boolean) {
        displayPrefs.edit().putBoolean("extra_dim", enabled).apply()
        if (enabled) {
            if (extraDimOverlay == null) {
                extraDimOverlay = View(this).apply {
                    setBackgroundColor(Color.parseColor("#88000000"))
                    isClickable = false; isFocusable = false
                }
                (window.decorView as ViewGroup).addView(
                    extraDimOverlay!!,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
            } else extraDimOverlay!!.visibility = View.VISIBLE
        } else {
            extraDimOverlay?.visibility = View.GONE
        }
    }

    private fun applyEyeComfort(enabled: Boolean) {
        displayPrefs.edit().putBoolean("eye_comfort", enabled).apply()
        if (enabled) {
            if (eyeComfortOverlay == null) {
                eyeComfortOverlay = View(this).apply {
                    setBackgroundColor(Color.parseColor("#40E65100"))  // warm amber, 25% opacity
                    isClickable = false; isFocusable = false
                }
                (window.decorView as ViewGroup).addView(
                    eyeComfortOverlay!!,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
            } else eyeComfortOverlay!!.visibility = View.VISIBLE
        } else {
            eyeComfortOverlay?.visibility = View.GONE
        }
    }

    private fun restoreDisplaySettings() {
        if (displayPrefs.getBoolean("extra_dim",   false)) applyExtraDim(true)
        if (displayPrefs.getBoolean("eye_comfort", false)) applyEyeComfort(true)
    }

    private fun showVolumeControl() {
        val dp = resources.displayMetrics.density
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)

        val tvValue = TextView(this).apply {
            text = "$current / $max"
            textSize = 28f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.colorPrimary))
        }
        val seekBar = SeekBar(this).apply {
            this.max = max
            progress = current
            setPadding((8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt(), 0)
        }
        val tvHint = TextView(this).apply {
            text = "Drag to adjust media volume"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
            setPadding(0, (4 * dp).toInt(), 0, 0)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * dp).toInt()
            setPadding(pad, (8 * dp).toInt(), pad, (8 * dp).toInt())
            addView(tvValue)
            addView(seekBar)
            addView(tvHint)
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                tvValue.text = "$progress / $max"
                tvVolume.text = "$progress/$max"
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        AlertDialog.Builder(this)
            .setTitle("🔊  Media Volume")
            .setView(container)
            .setPositiveButton("Done", null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun showWifiInfo() {
        val cm   = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val isWifi   = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isMobile = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true

        val title: String
        val rxBytes: Long
        val txBytes: Long
        val extraLines: String

        when {
            isWifi -> {
                title    = "WiFi  Connected"
                rxBytes  = TrafficStats.getTotalRxBytes()
                txBytes  = TrafficStats.getTotalTxBytes()
                val wm   = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val info = wm.connectionInfo
                val ssid = info.ssid?.removeSurrounding("\"") ?: "Unknown"
                val rssi = info.rssi
                val bars = WifiManager.calculateSignalLevel(rssi, 5)
                val ip   = getLocalIpAddress()
                extraLines = "SSID           : $ssid\n" +
                             "Signal          : $bars/5 bars ($rssi dBm)\n" +
                             "IP Address   : $ip\n" +
                             "Transport     : WiFi"
            }
            isMobile -> {
                title    = "Mobile Data  Connected"
                rxBytes  = TrafficStats.getMobileRxBytes()
                txBytes  = TrafficStats.getMobileTxBytes()
                val ip   = getLocalIpAddress()
                extraLines = "Transport     : Mobile / Cellular\n" +
                             "IP Address   : $ip"
            }
            else -> {
                title    = "Network  Offline"
                rxBytes  = 0L
                txBytes  = 0L
                extraLines = "Transport     : None"
            }
        }

        val dataLine = if (rxBytes > 0 || txBytes > 0)
            "\nDownload      : ${fmtBytes(rxBytes)}\n" +
            "Upload           : ${fmtBytes(txBytes)}"
        else
            "\nDownload      : --\nUpload           : --"

        val status = when {
            isWifi || isMobile -> "Connected"
            else               -> "Not Connected"
        }

        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(
                "Status          : $status\n" +
                extraLines +
                dataLine
            )
            .setPositiveButton("OK", null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun showBatteryInfo() {
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level   = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale   = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status  = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val health  = sticky.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
        val temp    = sticky.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10
        val voltage = sticky.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val pct     = if (scale > 0) level * 100 / scale else 0

        val statusStr = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING     -> "Charging ⚡"
            BatteryManager.BATTERY_STATUS_DISCHARGING  -> "Discharging"
            BatteryManager.BATTERY_STATUS_FULL         -> "Full ✓"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not Charging"
            else -> "Unknown"
        }
        val healthStr = when (health) {
            BatteryManager.BATTERY_HEALTH_GOOD      -> "Good ✓"
            BatteryManager.BATTERY_HEALTH_OVERHEAT  -> "Overheating ⚠"
            BatteryManager.BATTERY_HEALTH_DEAD       -> "Dead ✗"
            BatteryManager.BATTERY_HEALTH_COLD       -> "Too Cold ⚠"
            else -> "Unknown"
        }

        AlertDialog.Builder(this)
            .setTitle("🔋  Battery Details")
            .setMessage(
                "Charge Level : $pct%\n" +
                "Status           : $statusStr\n" +
                "Health           : $healthStr\n" +
                "Temperature  : $temp°C\n" +
                "Voltage          : ${voltage}mV"
            )
            .setPositiveButton("OK", null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun updateStatusWidgets() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        tvVolume.text = "$vol/$max"

        val windowBrightness = window.attributes.screenBrightness
        if (windowBrightness > 0f) {
            tvBrightness.text = "${(windowBrightness * 100).toInt()}%"
        } else {
            try {
                val b = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
                tvBrightness.text = "${b * 100 / 255}%"
            } catch (e: Settings.SettingNotFoundException) {
                tvBrightness.text = "--"
            }
        }

        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val dotColor: Int
        when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> {
                tvWifi.text = "WiFi"; widgetWifi.alpha = 1f
                dotColor = Color.parseColor("#4CAF50")
            }
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> {
                tvWifi.text = "Mobile"; widgetWifi.alpha = 1f
                dotColor = Color.parseColor("#2196F3")
            }
            else -> {
                tvWifi.text = "Offline"; widgetWifi.alpha = 0.5f
                dotColor = Color.parseColor("#F44336")
            }
        }
        val dotShape = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
        vWifiDot.background = dotShape

        updateDeviceHealth()
        updateFooter()

        // Auto-refresh tiles when the access window opens or closes (checked every 30 s)
        val nowInsideWindow = !kioskSettings.accessWindowEnabled || isInsideAccessWindow()
        if (nowInsideWindow != wasInsideWindow) {
            wasInsideWindow = nowInsideWindow
            refreshTiles()
        }
    }

    private fun updateFooter() {
        tvFooterIp.text = getLocalIpAddress()
        // Use cached data if fresh; otherwise kick off an async fetch (15 min TTL)
        val now = System.currentTimeMillis()
        if (weatherData != null && now - weatherFetchMs < 15 * 60_000L) {
            bindWeatherToFooter(weatherData!!)
            return
        }
        lifecycleScope.launch {
            val data = WeatherFooterHelper.fetch(this@KioskHomeActivity)
            if (data != null) {
                weatherData    = data
                weatherFetchMs = System.currentTimeMillis()
                bindWeatherToFooter(data)
            }
        }
    }

    private fun bindWeatherToFooter(data: FooterWeatherData) {
        tvFooterTemp.text = "${data.tempC}°C"
        tvFooterAqi.text  = "${data.aqi}"
        tvFooterCity.text = data.city
    }

    private fun applyBodyTheme() {
        val theme = KioskThemes.getById(kioskSettings.bodyThemeIndex)

        // Body background — solid or gradient
        val bgDrawable = if (theme.category == KioskThemes.Category.PLAIN) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(theme.color1)
            }
        } else {
            GradientDrawable(theme.orientation, intArrayOf(theme.color1, theme.color2))
        }
        findViewById<LinearLayout>(R.id.kiosk_root_layout)?.background = bgDrawable

        // Header, chip strip, section label, footer backgrounds
        findViewById<View>(R.id.header_container)?.setBackgroundColor(theme.headerColor)
        findViewById<View>(R.id.widget_bar)?.setBackgroundColor(theme.chipBarColor)
        val sectionLabel = findViewById<TextView>(R.id.tv_section_label)
        sectionLabel?.setBackgroundColor(theme.sectionBgColor)
        sectionLabel?.setTextColor(theme.sectionTextColor)
        findViewById<View>(R.id.footer_bar)?.setBackgroundColor(theme.footerColor)

        // Header text / icon colors
        val hTc = theme.headerTextColor
        val hDim = theme.headerSubtleColor
        (findViewById<View>(R.id.tv_app_title) as? TextView)?.setTextColor(hTc)
        tvAppSubtitle.setTextColor(hDim)
        (findViewById<View>(R.id.tv_clock) as? TextView)?.setTextColor(hTc)
        (findViewById<View>(R.id.tv_date_widget) as? TextView)?.setTextColor(hDim)
        findViewById<ImageButton>(R.id.btn_overflow)?.imageTintList = ColorStateList.valueOf(hTc)

        // Footer text / icon colors — skip AQI which uses functional colour
        val fDim = theme.footerSubtleColor
        ivFooterWeather.imageTintList = ColorStateList.valueOf(fDim)
        tvFooterTemp.setTextColor(fDim)
        findViewById<TextView>(R.id.tv_footer_aqi_label)?.setTextColor(fDim)
        findViewById<ImageView>(R.id.iv_footer_aqi)?.imageTintList = ColorStateList.valueOf(fDim)
        tvFooterAqi.setTextColor(fDim)
        findViewById<ImageView>(R.id.iv_footer_location)?.imageTintList = ColorStateList.valueOf(fDim)
        tvFooterCity.setTextColor(fDim)
        tvFooterIp.setTextColor(fDim)
        tvFooterVersion.setTextColor(fDim)

        // Footer PIN icon — key icon, same subtle tint as restart button
        val ivFooterPin = findViewById<ImageView>(R.id.iv_footer_pin)
        ivFooterPin?.setImageResource(R.drawable.ic_key)
        ivFooterPin?.imageTintList = ColorStateList.valueOf(fDim)

        // Footer restart icon — always subtle
        findViewById<ImageView>(R.id.iv_footer_restart)?.imageTintList = ColorStateList.valueOf(fDim)

        // Header logo — custom file if set, else default launcher icon as placeholder
        val ivLogo = findViewById<ImageView>(R.id.iv_header_logo)
        val logoPath = kioskSettings.headerLogoPath
        if (logoPath.isNotEmpty() && java.io.File(logoPath).exists()) {
            val bm = BitmapFactory.decodeFile(logoPath)
            if (bm != null) { ivLogo?.setImageBitmap(bm); ivLogo?.imageTintList = null }
        } else {
            ivLogo?.setImageResource(R.mipmap.ic_launcher_round)
            ivLogo?.imageTintList = null
        }

        // Spacers behind transparent bars carry the exact same colour — pixel-perfect match
        window.statusBarColor     = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        findViewById<View>(R.id.status_bar_spacer)?.setBackgroundColor(theme.headerColor)
        findViewById<View>(R.id.nav_bar_spacer)?.setBackgroundColor(theme.footerColor)
        val lightStatusIcons = !isColorDark(theme.headerColor)
        val lightNavIcons    = !isColorDark(theme.footerColor)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { ctrl ->
                val sFlag = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                val nFlag = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                ctrl.setSystemBarsAppearance(if (lightStatusIcons) sFlag else 0, sFlag)
                ctrl.setSystemBarsAppearance(if (lightNavIcons)    nFlag else 0, nFlag)
            }
        } else {
            @Suppress("DEPRECATION")
            var vis = window.decorView.systemUiVisibility
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                vis = if (lightStatusIcons) vis or  View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                      else                  vis and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vis = if (lightNavIcons) vis or  View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                      else               vis and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            }
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = vis
        }
    }

    private suspend fun fetchFavicon(url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val host = java.net.URL(url).host ?: return@withContext null
            // Try site's own favicon first, then DuckDuckGo's reliable favicon CDN as fallback
            tryFaviconUrl("https://$host/favicon.ico")
                ?: tryFaviconUrl("https://icons.duckduckgo.com/ip3/$host.ico")
        } catch (_: Exception) { null }
    }

    private fun tryFaviconUrl(faviconUrl: String): Bitmap? = try {
        val conn = (java.net.URL(faviconUrl).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 5_000; readTimeout = 5_000
            instanceFollowRedirects = true
        }
        conn.connect()
        if (conn.responseCode == 200) {
            val bm = BitmapFactory.decodeStream(conn.inputStream)
            if (bm != null && bm.width > 0) bm else null
        } else null
    } catch (_: Exception) { null }

    @Suppress("DEPRECATION")
    // ── Screensaver idle timer ────────────────────────────────────

    private fun resetIdleTimer() {
        if (!kioskSettings.screensaverEnabled) {
            Log.d("EduScreensaver", "resetIdleTimer: screensaver disabled, skipping")
            return
        }
        val delaySec = kioskSettings.screensaverTimeoutMins * 60
        Log.d("EduScreensaver", "resetIdleTimer: posting timer for ${delaySec}s")
        idleHandler.removeCallbacks(idleRunnable)
        idleHandler.postDelayed(idleRunnable, delaySec * 1_000L)
    }

    private fun stopIdleTimer() {
        idleHandler.removeCallbacks(idleRunnable)
    }

    private fun launchScreensaver() {
        Log.d("EduScreensaver", "launchScreensaver: enabled=${kioskSettings.screensaverEnabled}")
        if (!kioskSettings.screensaverEnabled) return
        Log.d("EduScreensaver", "launchScreensaver: starting ScreensaverActivity")
        startActivity(Intent(this, ScreensaverActivity::class.java))
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, 0)
    }

    private fun getLocalIpAddress(): String {
        try {
            val nets = java.net.NetworkInterface.getNetworkInterfaces() ?: return "No IP"
            for (intf in nets.iterator()) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses.iterator()) {
                    if (!addr.isLoopbackAddress && addr is java.net.Inet4Address) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
        } catch (_: Exception) {}
        return "No IP"
    }

    private fun updateDeviceHealth() {
        // Storage %
        val storPct = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            if (stat.totalBytes > 0) ((stat.totalBytes - stat.availableBytes) * 100 / stat.totalBytes).toInt() else 0
        } catch (e: Exception) { -1 }

        // RAM %
        val ramPct = try {
            val mi = ActivityManager.MemoryInfo().also {
                (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
            }
            if (mi.totalMem > 0) ((mi.totalMem - mi.availMem) * 100 / mi.totalMem).toInt() else -1
        } catch (e: Exception) { -1 }

        // Battery hardware health
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val battHealth = sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
            ?: BatteryManager.BATTERY_HEALTH_UNKNOWN
        val battHealthCritical = battHealth in listOf(
            BatteryManager.BATTERY_HEALTH_DEAD,
            BatteryManager.BATTERY_HEALTH_OVERHEAT,
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE
        )

        // Overall health → worst-case wins
        val (chipText, chipColor) = when {
            storPct >= 90 || ramPct >= 85 || battHealthCritical ->
                "Critical" to Color.parseColor("#EF5350")
            storPct >= 75 || ramPct >= 65 || battHealth == BatteryManager.BATTERY_HEALTH_COLD ->
                "Warning"  to Color.parseColor("#FFD600")
            else ->
                "Good"     to Color.parseColor("#66BB6A")
        }

        tvDeviceHealthChip.text = chipText
        tvDeviceHealthChip.setTextColor(chipColor)
        ivHealthIcon.imageTintList = ColorStateList.valueOf(chipColor)
    }

    private fun showDeviceHealthDialog() {
        val dp    = resources.displayMetrics.density
        val RED   = Color.parseColor("#EF5350")
        val AMBER = Color.parseColor("#FFD600")
        val GREEN = Color.parseColor("#66BB6A")

        // ── Compute all metrics upfront ───────────────────────────
        val storageStat = StatFs(Environment.getDataDirectory().path)
        val storTotal = storageStat.totalBytes
        val storFree  = storageStat.availableBytes
        val storUsed  = storTotal - storFree
        val storPct   = if (storTotal > 0) (storUsed * 100 / storTotal).toInt() else 0
        val (storStatus, storColor) = when {
            storPct >= 90 -> "Critical ✗" to RED
            storPct >= 75 -> "Low ⚠"      to AMBER
            else          -> "Healthy ✓"   to GREEN
        }

        val actMgr  = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo().also { actMgr.getMemoryInfo(it) }
        val ramTotal = memInfo.totalMem; val ramAvail = memInfo.availMem
        val ramUsed  = ramTotal - ramAvail
        val ramPct   = if (ramTotal > 0) (ramUsed * 100 / ramTotal).toInt() else 0
        val (ramStatus, ramColor) = when {
            ramPct >= 85 -> "High Usage ⚠" to RED
            ramPct >= 65 -> "Moderate"      to AMBER
            else         -> "Normal ✓"      to GREEN
        }

        val sticky     = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val battHealth = sticky?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
            ?: BatteryManager.BATTERY_HEALTH_UNKNOWN
        val battTemp   = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.div(10) ?: 0
        val (battStatus, battColor) = when (battHealth) {
            BatteryManager.BATTERY_HEALTH_GOOD         -> "Good ✓"         to GREEN
            BatteryManager.BATTERY_HEALTH_OVERHEAT     -> "Overheating ⚠"  to RED
            BatteryManager.BATTERY_HEALTH_DEAD         -> "Dead ✗"         to RED
            BatteryManager.BATTERY_HEALTH_COLD         -> "Too Cold ⚠"     to Color.parseColor("#FFB300")
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage ⚠" to RED
            else                                        -> "Unknown"         to Color.GRAY
        }

        val rt       = Runtime.getRuntime()
        val heapUsed = rt.totalMemory() - rt.freeMemory()
        val heapMax  = rt.maxMemory()
        val heapPct  = (heapUsed * 100 / heapMax).toInt()
        val (heapStatus, heapColor) = when {
            heapPct >= 85 -> "High Usage ⚠" to RED
            heapPct >= 65 -> "Moderate"      to AMBER
            else          -> "Normal ✓"      to GREEN
        }

        val cm   = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasLocation = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        data class WifiSignalInfo(val status: String, val color: Int, val detail: String, val sub: String)
        val wifiInfo: WifiSignalInfo = when {
            !isWifi      -> WifiSignalInfo("Not on WiFi",  Color.GRAY, "Using mobile data or offline", "")
            !hasLocation -> WifiSignalInfo("No Permission", Color.GRAY,
                "Location permission required for RSSI",
                "Grant Location in Settings → Apps → EduPlayer → Permissions")
            else -> {
                @Suppress("DEPRECATION")
                val wm   = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val rssi = wm.connectionInfo?.rssi ?: -100
                val (sigStr, sigColor) = when {
                    rssi >= -50 -> "Excellent ✓" to GREEN
                    rssi >= -60 -> "Good ✓"       to GREEN
                    rssi >= -70 -> "Fair"          to AMBER
                    else        -> "Weak ⚠"        to RED
                }
                WifiSignalInfo(sigStr, sigColor, "Signal: $rssi dBm",
                    "${WifiManager.calculateSignalLevel(rssi, 5)} / 4 bars")
            }
        }

        val adbEnabled = Settings.Global.getInt(contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        val devOptions = Settings.Global.getInt(contentResolver,
            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        val (secStatus, secColor) = when {
            adbEnabled && devOptions -> "ADB + Dev ON ⚠"  to RED
            adbEnabled               -> "ADB Enabled ⚠"   to AMBER
            devOptions               -> "Dev Options ON"   to AMBER
            else                     -> "Secure ✓"         to GREEN
        }

        // Compliance pre-check for category header summary
        val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        val compIssues = listOfNotNull(
            if (!km.isKeyguardSecure) "No lock screen" else null,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try { if (packageManager.canRequestPackageInstalls()) "Unknown sources on" else null }
                catch (_: Exception) { null }
            } else {
                @Suppress("DEPRECATION")
                if (Settings.Secure.getInt(contentResolver, "install_non_market_apps", 0) == 1) "Unknown sources on" else null
            },
            if (Settings.Global.getInt(contentResolver, Settings.Global.AUTO_TIME, 1) != 1) "Auto-time off" else null,
            if (cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) "VPN active" else null,
            if (listOf("/system/bin/su","/system/xbin/su","/sbin/su").any { java.io.File(it).exists() }
                || Build.TAGS?.contains("test-keys") == true) "Root detected" else null
        )
        val (compSummary, compSummaryColor) = if (compIssues.isEmpty())
            "Compliant ✓" to GREEN else "${compIssues.size} issue(s) ⚠" to RED

        // ── Helpers ───────────────────────────────────────────────
        fun worstColor(vararg colors: Int): Int = when {
            colors.any { it == RED }   -> RED
            colors.any { it == AMBER } -> AMBER
            else -> GREEN
        }
        fun statusLabel(c: Int) = when (c) { RED -> "Issues Detected ⚠"; AMBER -> "Warning"; else -> "All Good ✓" }

        // ── Build dialog ─────────────────────────────────────────
        val scrollView = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, p)
        }
        scrollView.addView(root)

        // Device Info — always visible at top
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (6 * dp).toInt(), 0, (10 * dp).toInt())
            addView(TextView(this@KioskHomeActivity).apply {
                text = "${Build.MANUFACTURER} ${Build.MODEL}"
                textSize = 15f; setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textPrimary))
            })
            addView(TextView(this@KioskHomeActivity).apply {
                text = "Android ${Build.VERSION.RELEASE}  •  API ${Build.VERSION.SDK_INT}  •  Uptime: ${formatUptime()}"
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
        })
        root.addView(makeDivider(dp))

        // ── HARDWARE (expandable) ─────────────────────────────────
        val hwContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        hwContent.addView(makeHealthSection("Storage", storStatus, storColor, storPct,
            "${formatBytes(storUsed)} used of ${formatBytes(storTotal)}", "Free: ${formatBytes(storFree)}", dp))
        hwContent.addView(makeDivider(dp))
        hwContent.addView(makeHealthSection("RAM / Memory", ramStatus, ramColor, ramPct,
            "${formatBytes(ramUsed)} used of ${formatBytes(ramTotal)}",
            "Available: ${formatBytes(ramAvail)}${if (memInfo.lowMemory) "  ⚠ Low Memory!" else ""}", dp))
        hwContent.addView(makeDivider(dp))
        hwContent.addView(makeHealthSection("Battery Hardware", battStatus, battColor, -1,
            "Physical health of battery cells", "Temperature: $battTemp°C", dp))
        hwContent.addView(makeDivider(dp))
        hwContent.addView(makeHealthSection("App Memory (Heap)", heapStatus, heapColor, heapPct,
            "${formatBytes(heapUsed)} used of ${formatBytes(heapMax)}",
            "Free heap: ${formatBytes(heapMax - heapUsed)}", dp))
        val hwWorst = worstColor(storColor, ramColor, battColor, heapColor)
        root.addView(makeExpandableHeader("HARDWARE", statusLabel(hwWorst), hwWorst, hwContent, dp))
        root.addView(hwContent)
        root.addView(makeDivider(dp))

        // ── NETWORK & SECURITY (expandable) ───────────────────────
        val netContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        netContent.addView(makeHealthSection("WiFi Signal", wifiInfo.status, wifiInfo.color, -1,
            wifiInfo.detail, wifiInfo.sub, dp))
        netContent.addView(makeDivider(dp))
        netContent.addView(makeHealthSection("Security Flags", secStatus, secColor, -1,
            "ADB debugging: ${if (adbEnabled) "ENABLED ⚠" else "Disabled ✓"}",
            "Developer options: ${if (devOptions) "ON ⚠" else "Off ✓"}", dp))
        val netWorst = worstColor(wifiInfo.color, secColor)
        root.addView(makeExpandableHeader("NETWORK & SECURITY", statusLabel(netWorst), netWorst, netContent, dp))
        root.addView(netContent)
        root.addView(makeDivider(dp))

        // ── COMPLIANCE (expandable) ───────────────────────────────
        val compContent = buildComplianceSection(dp).also { it.visibility = View.GONE }
        root.addView(makeExpandableHeader("COMPLIANCE", compSummary, compSummaryColor, compContent, dp))
        root.addView(compContent)
        root.addView(makeDivider(dp))

        // ── POLICY & RESTRICTIONS (expandable) ───────────────────
        val dom = DeviceOwnerManager(this)
        val isOwner = dom.isDeviceOwner
        val polRows = listOf(
            Triple("Device Owner",        isOwner,                            "Required for MDM restrictions"),
            Triple("Developer Options",   kioskSettings.restrictDeveloperMode, "USB Debugging / Dev Settings"),
            Triple("Factory Reset",       kioskSettings.restrictFactoryReset,  "Reset from Settings blocked"),
            Triple("App Uninstall",       kioskSettings.restrictAppUninstall,  "Uninstall blocked"),
            Triple("App Settings",        kioskSettings.restrictAppPreferences,"Force-stop / notifications blocked"),
            Triple("Volume Keys",         kioskSettings.volumeKeysLocked,      "Physical volume keys intercepted"),
            Triple("User Access PIN",     kioskSettings.userPinEnabled && kioskSettings.userPin.isNotEmpty(),
                "PIN gate on screen unlock")
        )
        val offCount = if (!isOwner) -1 else polRows.drop(1).count { !it.second }
        val (polSummary, polSummaryColor) = when {
            !isOwner  -> "Device Owner required ⚠" to AMBER
            offCount == 0 -> "Fully Protected ✓"   to GREEN
            else          -> "$offCount restriction(s) off ⚠" to if (offCount >= 3) RED else AMBER
        }
        val polContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        polRows.forEachIndexed { idx, (label, enforced, desc) ->
            if (idx > 0) polContent.addView(makeDivider(dp))
            val rowColor = when {
                !enforced && idx == 0 -> AMBER  // device owner off
                !enforced             -> AMBER
                else                  -> GREEN
            }
            polContent.addView(makeHealthSection(
                label,
                if (enforced) "Enabled ✓" else "Off ⚠",
                rowColor, -1, desc, "", dp
            ))
        }
        root.addView(makeExpandableHeader("POLICY & RESTRICTIONS", polSummary, polSummaryColor, polContent, dp))
        root.addView(polContent)
        root.addView(makeDivider(dp))

        // ── PERMISSIONS (expandable) ──────────────────────────────
        data class PermRow(
            val label: String, val desc: String, val granted: Boolean,
            val critical: Boolean = true, val fix: (() -> Unit)? = null
        )
        val pm2 = packageManager
        fun runtimeGranted(perm: String) =
            ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
        fun openAppDetails() = startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null))
        )
        val gPhoneState  = runtimeGranted(Manifest.permission.READ_PHONE_STATE)
        val gCoarse      = runtimeGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
        val gFine        = runtimeGranted(Manifest.permission.ACCESS_FINE_LOCATION)
        val gNotif       = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            runtimeGranted(Manifest.permission.POST_NOTIFICATIONS) else true
        val gUsage       = try {
            val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName) ==
                AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) { false }
        val gWriteSet    = Settings.System.canWrite(this)
        val gInstallPkgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            try { pm2.canRequestPackageInstalls() } catch (_: Exception) { false } else true
        val permRows = listOf(
            PermRow("Phone State",       "Read device ID / call state",               gPhoneState,  false,
                if (!gPhoneState)  { { openAppDetails() } } else null),
            PermRow("Coarse Location",   "Approximate network-based location",        gCoarse,      true,
                if (!gCoarse)      { { openAppDetails() } } else null),
            PermRow("Fine Location",     "Precise GPS — needed for WiFi RSSI",        gFine,        true,
                if (!gFine)        { { openAppDetails() } } else null),
            PermRow("Notifications",     "Post foreground-service alerts",            gNotif,       true,
                if (!gNotif)       { { openAppDetails() } } else null),
            PermRow("Usage Stats",       "Track foreground app for bypass detection", gUsage,       true,
                if (!gUsage)       { { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } } else null),
            PermRow("Modify Settings",   "Adaptive brightness control",               gWriteSet,    false,
                if (!gWriteSet)    { { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.fromParts("package", packageName, null))) } } else null),
            PermRow("Install Packages",  "Remote APK sideload via admin",             gInstallPkgs, false,
                if (!gInstallPkgs && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) { {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", packageName, null)))
                } } else null),
            PermRow("Internet",          "Content & API access",          true, false),
            PermRow("Network State",     "Connectivity checks",            true, false),
            PermRow("WiFi State",        "WiFi RSSI & SSID read",          true, false),
            PermRow("Boot Completed",    "Auto-start kiosk after reboot",  true, false),
            PermRow("Foreground Service","Monitoring service keepalive",   true, false)
        )
        val criticalMissing = permRows.count { it.critical && !it.granted }
        val totalMissing    = permRows.count { !it.granted }
        val (permSummary, permSummaryColor) = when {
            criticalMissing > 0 -> "$criticalMissing critical missing ⚠" to RED
            totalMissing    > 0 -> "$totalMissing optional not granted"  to AMBER
            else                -> "All Granted ✓"                       to GREEN
        }
        val permContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        permRows.forEachIndexed { idx, row ->
            if (idx > 0) permContent.addView(makeDivider(dp))
            val rowColor = when {
                !row.granted && row.critical -> RED
                !row.granted                 -> AMBER
                else                         -> GREEN
            }
            val hint = when {
                row.fix != null -> "Tap to open settings and grant →"
                else            -> ""
            }
            val view = makeHealthSection(
                row.label,
                if (row.granted) "Granted ✓" else if (row.critical) "Missing ✗" else "Not Granted",
                rowColor, -1, row.desc, hint, dp
            )
            row.fix?.let { action ->
                view.isClickable = true; view.isFocusable = true
                val ripple = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                if (ripple.resourceId != 0)
                    view.foreground = ContextCompat.getDrawable(this, ripple.resourceId)
                view.setOnClickListener { action() }
            }
            permContent.addView(view)
        }
        root.addView(makeExpandableHeader("PERMISSIONS", permSummary, permSummaryColor, permContent, dp))
        root.addView(permContent)
        root.addView(makeDivider(dp))

        // ── ACTIVITY (expandable) ─────────────────────────────────
        // Data consumption — session totals since last reboot
        val totalRx  = TrafficStats.getTotalRxBytes().coerceAtLeast(0)
        val totalTx  = TrafficStats.getTotalTxBytes().coerceAtLeast(0)
        val mobileRx = TrafficStats.getMobileRxBytes().coerceAtLeast(0)
        val mobileTx = TrafficStats.getMobileTxBytes().coerceAtLeast(0)
        val wifiRx   = (totalRx - mobileRx).coerceAtLeast(0)
        val wifiTx   = (totalTx - mobileTx).coerceAtLeast(0)

        val actContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(buildAppUsageSection(dp))
            addView(makeDivider(dp))
            addView(makeHealthSection(
                "WiFi Data (session)",
                if (wifiRx + wifiTx > 0) "Active" else "No usage",
                if (wifiRx + wifiTx > 0) GREEN else Color.GRAY,
                -1,
                "Download : ${fmtBytes(wifiRx)}   Upload : ${fmtBytes(wifiTx)}",
                "Total transferred : ${fmtBytes(wifiRx + wifiTx)}",
                dp
            ))
            addView(makeDivider(dp))
            addView(makeHealthSection(
                "Mobile / Cellular Data (session)",
                if (mobileRx + mobileTx > 0) "Active" else "No usage",
                if (mobileRx + mobileTx > 0) Color.parseColor("#2196F3") else Color.GRAY,
                -1,
                "Download : ${fmtBytes(mobileRx)}   Upload : ${fmtBytes(mobileTx)}",
                "Total transferred : ${fmtBytes(mobileRx + mobileTx)}",
                dp
            ))
        }
        root.addView(makeExpandableHeader("ACTIVITY", "App usage + Data consumption", Color.GRAY, actContent, dp))
        root.addView(actContent)

        AlertDialog.Builder(this)
            .setTitle("Device Health")
            .setView(scrollView)
            .setPositiveButton("OK", null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun makeHealthSection(
        title: String, status: String, statusColor: Int,
        pct: Int, usageText: String, subText: String, dp: Float
    ): LinearLayout {
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())

            val titleRow = LinearLayout(this@KioskHomeActivity).apply {
                orientation  = LinearLayout.HORIZONTAL
                gravity      = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
            }
            titleRow.addView(TextView(this@KioskHomeActivity).apply {
                text = title; textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textPrimary))
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            })
            titleRow.addView(TextView(this@KioskHomeActivity).apply {
                text = status; textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(statusColor)
            })
            addView(titleRow)

            if (pct >= 0) {
                addView(ProgressBar(this@KioskHomeActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100; progress = pct
                    progressTintList = ColorStateList.valueOf(statusColor)
                    layoutParams = LinearLayout.LayoutParams(MATCH, (8 * dp).toInt()).also {
                        it.topMargin    = (8 * dp).toInt()
                        it.bottomMargin = (4 * dp).toInt()
                    }
                })
            }

            addView(TextView(this@KioskHomeActivity).apply {
                text = if (pct >= 0) "$pct%  —  $usageText" else usageText
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
            })

            if (subText.isNotEmpty()) {
                addView(TextView(this@KioskHomeActivity).apply {
                    text = subText; textSize = 11f
                    setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
                    setPadding(0, (2 * dp).toInt(), 0, 0)
                })
            }
        }
    }

    private fun makeExpandableHeader(
        title: String, summary: String, summaryColor: Int,
        contentView: View, dp: Float
    ): LinearLayout {
        val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val tvChevron = TextView(this).apply {
            text = "▶"; textSize = 11f
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
            setPadding((8 * dp).toInt(), 0, (4 * dp).toInt(), 0)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity     = Gravity.CENTER_VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.sectionHeaderBg))
            val vp = (10 * dp).toInt()
            setPadding(0, vp, 0, vp)
            isClickable = true; isFocusable = true
            val tv = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            if (tv.resourceId != 0) foreground = ContextCompat.getDrawable(this@KioskHomeActivity, tv.resourceId)

            addView(TextView(this@KioskHomeActivity).apply {
                text = title; textSize = 11f; setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.colorPrimary))
                letterSpacing = 0.08f
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            })
            addView(TextView(this@KioskHomeActivity).apply {
                text = summary; textSize = 11f
                setTextColor(summaryColor)
            })
            addView(tvChevron)

            setOnClickListener {
                if (contentView.visibility == View.VISIBLE) {
                    contentView.visibility = View.GONE
                    tvChevron.text = "▶"
                } else {
                    contentView.visibility = View.VISIBLE
                    tvChevron.text = "▼"
                }
            }
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_073_741_824L -> String.format("%.1f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576L     -> String.format("%.0f MB",  bytes / 1_048_576.0)
        else                    -> "${bytes / 1024} KB"
    }

    private fun formatUptime(): String {
        val ms    = SystemClock.elapsedRealtime()
        val days  = ms / 86_400_000L
        val hours = (ms % 86_400_000L) / 3_600_000L
        val mins  = (ms % 3_600_000L)  / 60_000L
        return when {
            days  > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${mins}m"
            else      -> "${mins}m"
        }
    }

    // ─────────────────────────────────────────────────────────────
    // App tile grid (EduPlayer + whitelisted extras)
    // ─────────────────────────────────────────────────────────────

    private fun refreshTiles() {
        val container = findViewById<LinearLayout>(R.id.tiles_container)
        container.removeAllViews()

        // Outside access window — show closed message instead of tiles
        if (kioskSettings.accessWindowEnabled && !isInsideAccessWindow()) {
            container.addView(buildClosedMessage(resources.displayMetrics.density))
            return
        }

        val dp      = resources.displayMetrics.density
        val cols    = kioskSettings.gridColumns
        val screenW = resources.displayMetrics.widthPixels
        val sidePad = (32 * dp).toInt()                   // 16dp each side in tiles_container
        val gapPx   = ((cols - 1) * 8 * dp).toInt()
        val tileW   = (screenW - sidePad - gapPx) / cols

        val (bgSizeDp, iconSizeDp) = when (kioskSettings.iconSize) {
            0    -> 56 to 32
            2    -> 88 to 52
            else -> 72 to 40
        }
        val bgPx = (bgSizeDp * dp).toInt()
        val icoP = (iconSizeDp * dp).toInt()

        val cornerRadius = when (kioskSettings.iconShape) {
            1    -> bgPx / 2f
            2    -> 0f
            else -> 16 * dp
        }
        val showLabels = kioskSettings.showAppLabels

        // Build tile spec list: EduPlayer always first
        data class TileSpec(
            val pkg: String, val label: String, val subLabel: String, val isEduPlayer: Boolean
        )
        val specs = mutableListOf(
            TileSpec(packageName, getString(R.string.eduplayer_title), getString(R.string.eduplayer_desc), true)
        )
        val pm = packageManager
        kioskSettings.allowedExtraApps.sorted().forEach { pkg ->
            try {
                val info = pm.getApplicationInfo(pkg, 0)
                if (pm.getLaunchIntentForPackage(pkg) != null)
                    specs += TileSpec(pkg, pm.getApplicationLabel(info).toString(),
                        pkg.substringAfterLast('.'), false)
            } catch (e: PackageManager.NameNotFoundException) { /* app uninstalled */ }
        }
        if (kioskSettings.browserEnabled) {
            specs += TileSpec("__browser__", "Kiosk Browser", "Web Access", false)
        }
        if (kioskSettings.qrScanEnabled) {
            specs += TileSpec("__qrscan__", "QR Scanner", "Scan code", false)
        }
        if (kioskSettings.nfcEnabled) {
            specs += TileSpec("__nfc__", "NFC Reader", "Tap to read", false)
        }
        if (kioskSettings.cameraCaptureEnabled) {
            specs += TileSpec("__camera__", "Photo Capture", "Visitor photo", false)
        }

        // Apply per-tile schedule filter — hide tiles outside their configured time window
        val tileSchedules = kioskSettings.getTileSchedules()
        if (tileSchedules.isNotEmpty()) {
            val currentHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            specs.removeAll { spec ->
                val sch = tileSchedules[spec.pkg] ?: return@removeAll false
                currentHour < sch.first || currentHour >= sch.second
            }
        }

        // Apply custom tile ordering from admin-saved order
        val customOrder = kioskSettings.getTileOrder()
        if (customOrder.isNotEmpty()) {
            val orderMap = customOrder.withIndex().associate { (i, p) -> p to i }
            specs.sortWith { a, b ->
                val oa = orderMap[a.pkg] ?: Int.MAX_VALUE
                val ob = orderMap[b.pkg] ?: Int.MAX_VALUE
                oa.compareTo(ob)
            }
        }

        // Tile label colour follows the current kiosk theme
        val tileLabelColor = KioskThemes.getById(kioskSettings.bodyThemeIndex).bodyTextColor

        // Lay out rows: up to `cols` tiles per row with 8dp gaps between tiles
        specs.chunked(cols).forEach { row ->
            val rowView = LinearLayout(this).apply {
                orientation  = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).also { it.bottomMargin = (8 * dp).toInt() }
            }
            row.forEachIndexed { idx, spec ->
                if (idx > 0) {
                    rowView.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams((8 * dp).toInt(), 1)
                    })
                }
                rowView.addView(buildTileView(spec.pkg, spec.label, spec.subLabel,
                    spec.isEduPlayer, tileW, bgPx, icoP, cornerRadius, showLabels, dp, tileLabelColor))
            }
            container.addView(rowView)
        }
    }

    private fun buildTileView(
        pkg: String, label: String, subLabel: String, isEduPlayer: Boolean,
        tileW: Int, bgPx: Int, icoP: Int, cornerRadius: Float, showLabels: Boolean, dp: Float,
        labelColor: Int = ContextCompat.getColor(this, R.color.textPrimary)
    ): View {
        val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        val tv   = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)

        val specialPkgs = setOf("__browser__", "__qrscan__", "__nfc__", "__camera__")

        fun makeSpecialIconBg(bgColor: Int): FrameLayout = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(bgPx, bgPx)
                .also { it.gravity = Gravity.CENTER_HORIZONTAL }
            background = GradientDrawable().apply {
                shape             = GradientDrawable.RECTANGLE
                this.cornerRadius = cornerRadius
                setColor(bgColor)
            }
        }
        fun makeIconInBg(bg: FrameLayout, resId: Int) {
            bg.addView(ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(icoP, icoP).also { it.gravity = Gravity.CENTER }
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(resId)
                imageTintList = ColorStateList.valueOf(Color.WHITE)
            })
        }

        val tileContent = LinearLayout(this).apply {
            orientation  = LinearLayout.VERTICAL
            gravity      = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(tileW, WRAP)
            setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            if (tv.resourceId != 0) setBackgroundResource(tv.resourceId)
            isClickable = true; isFocusable = true

            when {
                isEduPlayer -> {
                    val iconBg = makeSpecialIconBg(
                        ContextCompat.getColor(this@KioskHomeActivity, R.color.colorPrimary))
                    iconBg.addView(ImageView(this@KioskHomeActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(icoP, icoP).also { it.gravity = Gravity.CENTER }
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageResource(R.drawable.ic_eduplayer_tile)
                    })
                    addView(iconBg)
                }
                pkg == "__browser__" -> {
                    val iconBg = makeSpecialIconBg(Color.parseColor("#5C6BC0"))
                    val browserIv = ImageView(this@KioskHomeActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(icoP, icoP).also { it.gravity = Gravity.CENTER }
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    }
                    val homeUrl = kioskSettings.browserHomeUrl
                    val cached  = browserFavicon
                    if (cached != null && browserFaviconLoadedFor == homeUrl) {
                        browserIv.setImageBitmap(cached)
                    } else {
                        browserIv.setImageResource(R.drawable.ic_browser_tile)
                        browserIv.imageTintList = ColorStateList.valueOf(Color.WHITE)
                        if (homeUrl.isNotBlank()) {
                            lifecycleScope.launch {
                                val bm = fetchFavicon(homeUrl)
                                if (bm != null) {
                                    val whiteBacked = Bitmap.createBitmap(bm.width, bm.height, Bitmap.Config.ARGB_8888)
                                    Canvas(whiteBacked).apply { drawColor(Color.WHITE); drawBitmap(bm, 0f, 0f, null) }
                                    browserFavicon          = whiteBacked
                                    browserFaviconLoadedFor = homeUrl
                                    browserIv.setImageBitmap(whiteBacked)
                                    browserIv.imageTintList = null
                                }
                            }
                        }
                    }
                    iconBg.addView(browserIv)
                    addView(iconBg)
                }
                pkg == "__qrscan__" -> {
                    val iconBg = makeSpecialIconBg(Color.parseColor("#00897B"))
                    makeIconInBg(iconBg, android.R.drawable.ic_menu_camera)
                    addView(iconBg)
                }
                pkg == "__nfc__" -> {
                    val iconBg = makeSpecialIconBg(Color.parseColor("#1E88E5"))
                    makeIconInBg(iconBg, android.R.drawable.ic_menu_share)
                    addView(iconBg)
                }
                pkg == "__camera__" -> {
                    val iconBg = makeSpecialIconBg(Color.parseColor("#E53935"))
                    makeIconInBg(iconBg, android.R.drawable.ic_menu_camera)
                    addView(iconBg)
                }
                else -> {
                    addView(ImageView(this@KioskHomeActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(bgPx, bgPx)
                            .also { it.gravity = Gravity.CENTER_HORIZONTAL }
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        try {
                            setImageDrawable(packageManager.getApplicationIcon(pkg))
                        } catch (e: PackageManager.NameNotFoundException) {
                            setImageResource(android.R.drawable.sym_def_app_icon)
                        }
                    })
                }
            }

            if (showLabels) {
                addView(TextView(this@KioskHomeActivity).apply {
                    text = label; textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(labelColor)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(WRAP, WRAP)
                        .also { it.topMargin = (7 * dp).toInt() }
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                })
            }

            setOnClickListener {
                // Check daily time limit before launching real apps
                if (kioskSettings.tileTimeLimitsEnabled && !isEduPlayer && pkg !in specialPkgs) {
                    val limitMins = kioskSettings.getTileTimeLimits()[pkg] ?: 0
                    if (limitMins > 0) {
                        val usedMins = getTodayUsageMinutes(pkg)
                        if (usedMins >= limitMins) {
                            showTimeLimitBlockedDialog(label, limitMins, usedMins)
                            return@setOnClickListener
                        }
                    }
                }
                when {
                    isEduPlayer -> {
                        lifecycleScope.launch {
                            emailMgr.sendEvent(emailMgr.buildEvent(
                                EmailNotificationManager.EventType.APP_ACCESS,
                                "EduPlayer opened from Kiosk home screen"
                            ))
                        }
                        startActivity(Intent(this@KioskHomeActivity, HomeActivity::class.java))
                    }
                    pkg == "__browser__" -> {
                        lifecycleScope.launch {
                            emailMgr.sendEvent(emailMgr.buildEvent(
                                EmailNotificationManager.EventType.APP_ACCESS, "Kiosk Browser opened"))
                        }
                        startActivity(Intent(this@KioskHomeActivity, KioskWebViewActivity::class.java))
                    }
                    pkg == "__qrscan__" -> launchQrScanner()
                    pkg == "__nfc__"    -> showNfcStatusDialog()
                    pkg == "__camera__" -> launchCameraCapture()
                    else -> {
                        val intent = packageManager.getLaunchIntentForPackage(pkg)
                            ?: Intent(Intent.ACTION_MAIN).apply {
                                addCategory(Intent.CATEGORY_LAUNCHER); setPackage(pkg)
                            }
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        lifecycleScope.launch {
                            emailMgr.sendEvent(emailMgr.buildEvent(
                                EmailNotificationManager.EventType.APP_ACCESS,
                                "App opened from Kiosk: $label ($pkg)"
                            ))
                        }
                        try {
                            startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(this@KioskHomeActivity, "Cannot open $label", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }

        // Wrap in FrameLayout and add usage badge overlay when enabled
        val isRealApp = !isEduPlayer && pkg !in specialPkgs
        if (kioskSettings.tileBadgesEnabled && isRealApp) {
            val usedMins = getTodayUsageMinutes(pkg)
            if (usedMins > 0) {
                val badgeText = if (usedMins >= 60) "${usedMins / 60}h${usedMins % 60}m" else "${usedMins}m"
                return FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(tileW, WRAP)
                    addView(tileContent.also { it.layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT) })
                    addView(TextView(this@KioskHomeActivity).apply {
                        text = badgeText; textSize = 9f
                        setTextColor(Color.WHITE)
                        setBackgroundColor(Color.argb(200, 0, 0, 0))
                        setPadding((4 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt())
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT
                        ).also { it.gravity = Gravity.TOP or Gravity.END; it.topMargin = (8 * dp).toInt() }
                    })
                }
            }
        }
        return tileContent
    }

    // ─────────────────────────────────────────────────────────────
    // Hardware & peripheral helpers
    // ─────────────────────────────────────────────────────────────

    private fun getTodayUsageMinutes(pkg: String): Long {
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            @Suppress("DEPRECATION")
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), packageName
            )
            if (mode != AppOpsManager.MODE_ALLOWED) return 0L
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val cal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0);      set(java.util.Calendar.MILLISECOND, 0)
            }
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, cal.timeInMillis, now)
            val totalMs = stats.filter { it.packageName == pkg }.sumOf { it.totalTimeInForeground }
            totalMs / 60_000L
        } catch (e: Exception) { 0L }
    }

    private fun showTimeLimitBlockedDialog(label: String, limitMins: Int, usedMins: Long) {
        val dp  = resources.displayMetrics.density
        val msg = "Daily limit of ${limitMins}m reached for $label.\n" +
                  "Used today: ${usedMins}m  •  Resets at midnight."
        AlertDialog.Builder(this)
            .setTitle("Time Limit Reached")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun handleBarcodeScan(code: String) {
        when (kioskSettings.barcodeAction) {
            1 -> {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Barcode", code))
                Toast.makeText(this, "Copied: $code", Toast.LENGTH_SHORT).show()
            }
            2 -> {
                val url = if (code.startsWith("http")) code else "https://$code"
                val i = Intent(this, KioskWebViewActivity::class.java)
                    .putExtra("launch_url", url)
                startActivity(i)
            }
            else -> {
                AlertDialog.Builder(this)
                    .setTitle("Barcode Scanned")
                    .setMessage(code)
                    .setPositiveButton("Copy") { _, _ ->
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Barcode", code))
                        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Close", null)
                    .create()
                    .also { it.show(); it.applyKioskTheme() }
            }
        }
    }

    private fun launchQrScanner() {
        try {
            val intent = Intent("com.google.zxing.client.android.SCAN").apply {
                putExtra("SCAN_MODE", "QR_CODE_MODE,PRODUCT_MODE")
            }
            qrScanResult.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(this,
                "Install a barcode scanner app (e.g. ZXing Barcode Scanner)", Toast.LENGTH_LONG).show()
        }
    }

    private fun showNfcStatusDialog() {
        val nfc = NfcAdapter.getDefaultAdapter(this)
        val dp  = resources.displayMetrics.density
        val msg = when {
            nfc == null    -> "This device does not have NFC hardware."
            !nfc.isEnabled -> "NFC is available but currently disabled.\nGo to Settings → Connected devices → NFC to enable it."
            else           -> "NFC is enabled and ready.\nTap an NFC tag or card to the back of the device."
        }
        AlertDialog.Builder(this)
            .setTitle("NFC Reader")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .apply {
                if (nfc != null && !nfc.isEnabled) {
                    setNeutralButton("Open NFC Settings") { _, _ ->
                        startActivity(Intent(android.provider.Settings.ACTION_NFC_SETTINGS))
                    }
                }
            }
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun handleNfcTag(intent: Intent) {
        val rawMsgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES,
                android.nfc.NdefMessage::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        }
        val text = if (!rawMsgs.isNullOrEmpty()) {
            val msg = rawMsgs[0] as? android.nfc.NdefMessage
            msg?.records?.firstOrNull()?.let { record ->
                String(record.payload).trimStart()
            } ?: "NFC tag detected (no NDEF data)"
        } else {
            val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, android.nfc.Tag::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
            }
            if (tag != null) "NFC tag detected\nID: ${tag.id?.joinToString(":") { "%02X".format(it) }}"
            else "NFC event received"
        }
        handleBarcodeScan(text)
    }

    private fun enableNfcForegroundDispatch() {
        val nfc = nfcAdapter ?: return
        if (!nfc.isEnabled) return
        try {
            val pendingIntent = PendingIntent.getActivity(
                this, 0,
                Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            nfc.enableForegroundDispatch(this, pendingIntent, null, null)
        } catch (e: Exception) { /* NFC setup failed */ }
    }

    private fun launchCameraCapture() {
        try {
            val photoFile = java.io.File(cacheDir, "visitor_${System.currentTimeMillis()}.jpg")
            cameraOutputUri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", photoFile
            )
            cameraCaptureResult.launch(cameraOutputUri!!)
        } catch (e: Exception) {
            Toast.makeText(this, "Camera unavailable: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startTamperDetection() {
        val accel = tamperAccel ?: return
        sensorManager?.registerListener(tamperListener, accel, SensorManager.SENSOR_DELAY_NORMAL)
    }

    private fun stopTamperDetection() {
        try { sensorManager?.unregisterListener(tamperListener) } catch (e: Exception) { /* already unregistered */ }
    }

    private fun onTamperDetected() {
        runOnUiThread {
            Toast.makeText(this, "⚠ Device tamper detected!", Toast.LENGTH_LONG).show()
            try {
                val vib = getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(android.os.VibrationEffect.createOneShot(600,
                        android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(600)
                }
            } catch (e: Exception) { /* vibration unavailable */ }
            lifecycleScope.launch {
                emailMgr.sendEvent(emailMgr.buildEvent(
                    com.android.kiosk.notification.EmailNotificationManager.EventType.APP_ACCESS,
                    "Tamper alert: device was moved or picked up"
                ))
            }
        }
    }

    // ─────────────────────────────────────────────────────────────
    // App usage section (inside Device Health dialog)
    // ─────────────────────────────────────────────────────────────

    private fun buildAppUsageSection(dp: Float): LinearLayout {
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity     = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }
        titleRow.addView(TextView(this).apply {
            text = "App Usage  (today)"; textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textPrimary))
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        })
        section.addView(titleRow)

        // Check PACKAGE_USAGE_STATS at runtime via AppOpsManager
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(), packageName
        )
        if (mode != AppOpsManager.MODE_ALLOWED) {
            section.addView(TextView(this).apply {
                text = "Usage access not granted"
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
                setPadding(0, (4 * dp).toInt(), 0, 0)
            })
            section.addView(TextView(this).apply {
                text = "Tap to open Usage Access Settings →"
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.colorPrimary))
                setPadding(0, (6 * dp).toInt(), 0, 0)
                setOnClickListener {
                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
            })
            return section
        }

        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0);      set(Calendar.MILLISECOND, 0)
        }
        val rawStats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, cal.timeInMillis, now)

        // Aggregate by package (INTERVAL_DAILY can return multiple buckets)
        val agg = mutableMapOf<String, Long>()
        rawStats.forEach { s -> agg[s.packageName] = (agg[s.packageName] ?: 0L) + s.totalTimeInForeground }

        val topApps = agg.entries
            .filter { it.value > 0L }
            .sortedByDescending { it.value }
            .take(5)

        if (topApps.isEmpty()) {
            section.addView(TextView(this).apply {
                text = "No usage data available yet for today"
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
                setPadding(0, (4 * dp).toInt(), 0, 0)
            })
            return section
        }

        val maxMs = topApps.first().value

        topApps.forEach { (pkg, totalMs) ->
            val appName = try {
                packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(pkg, 0)
                ).toString()
            } catch (e: Exception) {
                pkg.substringAfterLast('.')
            }
            val mins    = totalMs / 60_000L
            val timeStr = if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
            val pct     = ((totalMs * 100) / maxMs).toInt().coerceIn(1, 100)

            section.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (6 * dp).toInt(), 0, 0)

                addView(LinearLayout(this@KioskHomeActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity     = Gravity.CENTER_VERTICAL
                    addView(TextView(this@KioskHomeActivity).apply {
                        text = appName; textSize = 12f
                        setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textPrimary))
                        layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(this@KioskHomeActivity).apply {
                        text = timeStr; textSize = 11f
                        setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
                        setPadding((8 * dp).toInt(), 0, 0, 0)
                    })
                })
                addView(ProgressBar(this@KioskHomeActivity, null,
                    android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100; progress = pct
                    progressTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(this@KioskHomeActivity, R.color.colorPrimary))
                    layoutParams = LinearLayout.LayoutParams(MATCH, (4 * dp).toInt())
                        .also { it.topMargin = (3 * dp).toInt() }
                })
            })
        }

        section.addView(TextView(this).apply {
            text = "Top 5 apps by foreground time today"
            textSize = 10f
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
            setPadding(0, (8 * dp).toInt(), 0, 0)
        })
        return section
    }

    // ─────────────────────────────────────────────────────────────
    // Device compliance checks
    // ─────────────────────────────────────────────────────────────

    private fun buildComplianceSection(dp: Float): LinearLayout {
        val WRAP  = ViewGroup.LayoutParams.WRAP_CONTENT
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

        // ── Screen lock ───────────────────────────────────────────
        val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        val hasSecureLock = km.isKeyguardSecure
        val (lockSt, lockCol) = if (hasSecureLock)
            "Secure ✓"       to Color.parseColor("#66BB6A")
        else
            "No Lock Screen ⚠" to Color.parseColor("#EF5350")

        // ── Unknown / sideload sources ────────────────────────────
        val unknownSources = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try { packageManager.canRequestPackageInstalls() } catch (_: Exception) { false }
        } else {
            @Suppress("DEPRECATION")
            Settings.Secure.getInt(contentResolver, "install_non_market_apps", 0) == 1
        }
        val (unknownSt, unknownCol) = if (unknownSources)
            "Enabled ⚠"  to Color.parseColor("#FFD600")
        else
            "Disabled ✓" to Color.parseColor("#66BB6A")

        // ── Auto time sync ────────────────────────────────────────
        val autoTime = Settings.Global.getInt(contentResolver, Settings.Global.AUTO_TIME, 1) == 1
        val (autoTimeSt, autoTimeCol) = if (autoTime)
            "Enabled ✓"  to Color.parseColor("#66BB6A")
        else
            "Disabled ⚠" to Color.parseColor("#FFD600")

        // ── VPN active ────────────────────────────────────────────
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val isVpn = cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val (vpnSt, vpnCol) = if (isVpn)
            "Active ⚠"      to Color.parseColor("#FFD600")
        else
            "None detected ✓" to Color.parseColor("#66BB6A")

        // ── Root indicators ───────────────────────────────────────
        val isRooted = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su")
            .any { java.io.File(it).exists() } ||
            Build.TAGS?.contains("test-keys") == true
        val (rootSt, rootCol) = if (isRooted)
            "Root detected ⚠"  to Color.parseColor("#EF5350")
        else
            "Not rooted ✓"     to Color.parseColor("#66BB6A")

        // ── Screen timeout ────────────────────────────────────────
        val timeoutMs  = Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0)
        val timeoutMin = timeoutMs / 60_000
        val (timeoutSt, timeoutCol) = when {
            timeoutMs <= 0        -> "Always on"   to Color.parseColor("#66BB6A")
            timeoutMin <= 5       -> "${timeoutMin}m ✓"  to Color.parseColor("#66BB6A")
            timeoutMin <= 30      -> "${timeoutMin}m"     to Color.parseColor("#FFD600")
            else                  -> "${timeoutMin}m ⚠"  to Color.parseColor("#EF5350")
        }

        // ── Overall compliance badge ──────────────────────────────
        val issues = listOfNotNull(
            if (!hasSecureLock) "No lock screen" else null,
            if (unknownSources) "Unknown sources on" else null,
            if (!autoTime)      "Auto-time off" else null,
            if (isVpn)          "VPN active" else null,
            if (isRooted)       "Root detected" else null,
        )
        val (overallSt, overallCol) = if (issues.isEmpty())
            "Compliant ✓"             to Color.parseColor("#66BB6A")
        else
            "${issues.size} issue(s) ⚠" to Color.parseColor("#EF5350")

        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
        }

        fun addRow(title: String, status: String, color: Int, detail: String) {
            section.addView(makeHealthSection(title, status, color, -1, detail, "", dp))
            section.addView(View(this@KioskHomeActivity).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, 1)
                    .also { it.marginStart = (20 * dp).toInt() }
                setBackgroundColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.divider))
            })
        }

        // Overall badge
        section.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity     = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, (12 * dp).toInt())
            addView(TextView(this@KioskHomeActivity).apply {
                text = "Overall Status"
                textSize = 16f; setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textPrimary))
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            })
            addView(TextView(this@KioskHomeActivity).apply {
                text = overallSt; textSize = 14f; setTypeface(null, Typeface.BOLD)
                setTextColor(overallCol)
            })
        })

        addRow("Screen Lock",       lockSt,      lockCol,    "Device has a secure lock screen")
        addRow("Unknown Sources",   unknownSt,   unknownCol, "Installing apps from unknown sources")
        addRow("Auto Time Sync",    autoTimeSt,  autoTimeCol,"Network time synchronisation")
        addRow("VPN Connection",    vpnSt,       vpnCol,     "Active VPN tunnel detected")
        addRow("Root Access",       rootSt,      rootCol,    "Superuser binaries / test-keys check")
        section.addView(makeHealthSection("Screen Timeout", timeoutSt, timeoutCol, -1,
            "Screen auto-off: ${if (timeoutMs <= 0) "Never" else "${timeoutMin}m"}", "", dp))

        return section
    }

    private fun showAdminGate(anchor: View) {
        // Check PIN lockout first
        if (kioskSettings.isLockedOut()) {
            val ms   = kioskSettings.lockoutRemainingMs()
            val mins = ms / 60_000L
            val secs = (ms % 60_000L) / 1000L
            AlertDialog.Builder(this)
                .setTitle("Admin Access Locked")
                .setMessage("Too many wrong PIN attempts.\nTry again in ${if (mins > 0) "${mins}m " else ""}${secs}s.")
                .setPositiveButton("OK", null)
                .create()
                .also { it.show(); it.applyKioskTheme() }
            return
        }

        val dp  = resources.displayMetrics.density
        val pad = (16 * dp).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val etPin = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_enter)
        }

        // Show admin contact if set
        val contact = kioskSettings.adminContact
        if (contact.isNotEmpty()) {
            container.addView(TextView(this).apply {
                text = contact; textSize = 11f
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
                setPadding(0, 0, 0, (6 * dp).toInt())
            })
        }
        container.addView(etPin)
        container.addView(TextView(this).apply {
            text = getString(R.string.pin_forgot)
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.colorPrimary))
            setPadding(0, (8 * dp).toInt(), 0, 0)
            setOnClickListener { showRecoveryGate(anchor) }
        })

        AlertDialog.Builder(this)
            .setTitle(R.string.pin_title)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (blockRepo.checkPin(etPin.text.toString())) {
                    notifPrefs.pinFailCount = 0
                    kioskSettings.clearLockout()
                    showAdminMenu(anchor)
                } else {
                    Toast.makeText(this, R.string.pin_wrong, Toast.LENGTH_SHORT).show()
                    handlePinFail()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun showRecoveryGate(anchor: View) {
        if (blockRepo.getRecoveryPin().isBlank()) {
            Toast.makeText(this, R.string.pin_recovery_not_set, Toast.LENGTH_LONG).show()
            return
        }
        val etRecovery = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_recovery_enter)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_recovery_title)
            .setView(etRecovery)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (blockRepo.checkRecoveryPin(etRecovery.text.toString())) {
                    notifPrefs.pinFailCount = 0
                    showAdminMenu(anchor)
                } else {
                    Toast.makeText(this, R.string.pin_wrong, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun showAdminMenu(anchor: View) {
        lifecycleScope.launch {
            emailMgr.sendEvent(emailMgr.buildEvent(
                EmailNotificationManager.EventType.ADMIN_ACCESS,
                "Admin menu opened via PIN"
            ))
        }
        val profilePrefs = UserProfilePrefs(this)
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_kiosk_home, popup.menu)
        popup.menu.findItem(R.id.kiosk_action_switch_profile)?.isVisible =
            profilePrefs.profileNames.isNotEmpty()
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.kiosk_action_settings -> {
                    startActivity(Intent(this, KioskSettingsActivity::class.java))
                    true
                }
                R.id.kiosk_action_notification_settings -> {
                    startActivity(Intent(this, NotificationSettingsActivity::class.java))
                    true
                }
                R.id.kiosk_action_alert_logs -> {
                    startActivity(Intent(this, LogsActivity::class.java))
                    true
                }
                R.id.kiosk_action_switch_profile -> {
                    val active = profilePrefs.activeProfile
                    if (active.isNotEmpty()) {
                        val dur = profilePrefs.endSession()
                        UserShiftLog(this).logSessionEnd(active, dur)
                    }
                    showProfileSelector(profilePrefs)
                    true
                }
                R.id.kiosk_action_exit -> {
                    try { stopLockTask() } catch (e: Exception) { /* not in lock task */ }
                    finishAffinity()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun handlePinFail() {
        val failCount = notifPrefs.pinFailCount + 1
        notifPrefs.pinFailCount = failCount
        if (failCount >= notifPrefs.pinFailThreshold) {
            notifPrefs.pinFailCount = 0
            kioskSettings.triggerLockout()
            if (notifPrefs.isMonitoringNeeded() && notifPrefs.notifyPinFail) {
                lifecycleScope.launch {
                    emailMgr.sendEvent(
                        emailMgr.buildEvent(
                            EmailNotificationManager.EventType.PIN_FAIL,
                            "$failCount consecutive wrong PIN attempts"
                        )
                    )
                }
            }
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Kiosk settings helpers
    // ─────────────────────────────────────────────────────────────

    private fun updateDeviceNameHeader() {
        val org = kioskSettings.organizationName
        (findViewById<View>(R.id.tv_app_title) as? android.widget.TextView)?.text =
            org.ifEmpty { getString(R.string.app_name) }
        val name = kioskSettings.deviceName
        tvAppSubtitle.text = if (name.isNotEmpty()) name else getString(R.string.app_subtitle)
    }

    // ─────────────────────────────────────────────────────────────
    // Access window helpers
    // ─────────────────────────────────────────────────────────────

    private fun isInsideAccessWindow(): Boolean {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return hour >= kioskSettings.accessStartHour && hour < kioskSettings.accessEndHour
    }

    private fun buildClosedMessage(dp: Float): LinearLayout {
        val start = kioskSettings.accessStartHour
        val end   = kioskSettings.accessEndHour
        val fmt   = { h: Int -> when { h == 0 -> "12:00 AM"; h < 12 -> "$h:00 AM"; h == 12 -> "12:00 PM"; else -> "${h - 12}:00 PM" } }
        return LinearLayout(this).apply {
            orientation  = LinearLayout.VERTICAL
            gravity      = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (260 * dp).toInt()
            )
            addView(ImageView(this@KioskHomeActivity).apply {
                setImageResource(R.drawable.ic_lock)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
                layoutParams = LinearLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt())
                    .also { it.gravity = Gravity.CENTER_HORIZONTAL }
            })
            addView(TextView(this@KioskHomeActivity).apply {
                text = "Kiosk is currently closed"
                textSize = 18f; gravity = Gravity.CENTER
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textPrimary))
                setPadding(0, (14 * dp).toInt(), 0, 0)
            })
            addView(TextView(this@KioskHomeActivity).apply {
                text = "Opens at ${fmt(start)} — Closes at ${fmt(end)}"
                textSize = 13f; gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
                setPadding(0, (6 * dp).toInt(), 0, 0)
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveMode() {
        // Nav bar buttons (Back / Recent / Home) are intentionally kept visible.
        // In Lock Task Mode they are system-disabled; Back is suppressed in onBackPressed().
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        )
    }

    // ─────────────────────────────────────────────────────────────
    // User PIN settings — accessible directly from header (no admin PIN needed)
    // ─────────────────────────────────────────────────────────────

    private fun showUserPinSettings() {
        val dp   = resources.displayMetrics.density
        val pad  = (20 * dp).toInt()
        val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, 0)
        }

        val currentPin = kioskSettings.userPin
        val pinEnabled = kioskSettings.userPinEnabled

        // Toggle row: enable/disable PIN gate
        container.addView(makeToggleRow(
            "Lock on screen wake",
            if (currentPin.isEmpty()) "Set a PIN below to activate" else "Require PIN when kiosk resumes",
            pinEnabled, dp
        ) { enabled ->
            if (enabled && kioskSettings.userPin.isEmpty()) {
                Toast.makeText(this, "Set a PIN first", Toast.LENGTH_SHORT).show()
            } else {
                kioskSettings.userPinEnabled = enabled
                applyBodyTheme()   // refresh lock icon in header
            }
        })

        container.addView(makeDivider(dp))

        // Current PIN status
        container.addView(TextView(this).apply {
            text = if (currentPin.isEmpty()) "No PIN set" else "PIN is set (••••)"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textSecondary))
            setPadding(0, (4 * dp).toInt(), 0, (2 * dp).toInt())
        })

        // Set / Change PIN field
        val etNew = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = if (currentPin.isEmpty()) "New PIN (4+ digits)" else "New PIN to change"
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
                .also { it.topMargin = (6 * dp).toInt() }
        }
        val etConfirm = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Confirm PIN"
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
                .also { it.topMargin = (6 * dp).toInt() }
        }
        container.addView(etNew)
        container.addView(etConfirm)

        // Clear PIN button (only shown when PIN exists)
        val tvClear = TextView(this).apply {
            text = "Clear PIN and disable lock"
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.colorPrimary))
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            visibility = if (currentPin.isEmpty()) View.GONE else View.VISIBLE
        }
        container.addView(tvClear)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Access PIN")
            .setView(container)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()

        tvClear.setOnClickListener {
            kioskSettings.userPin = ""
            kioskSettings.userPinEnabled = false
            applyBodyTheme()
            dialog.dismiss()
            Toast.makeText(this, "PIN cleared", Toast.LENGTH_SHORT).show()
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newPin    = etNew.text.toString().trim()
                val confirmed = etConfirm.text.toString().trim()
                if (newPin.isEmpty() && currentPin.isNotEmpty()) {
                    // Nothing typed — just save toggle state (already done in toggle listener)
                    dialog.dismiss()
                    return@setOnClickListener
                }
                if (newPin.length < 4) {
                    Toast.makeText(this, "PIN must be at least 4 digits", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (newPin != confirmed) {
                    Toast.makeText(this, "PINs do not match", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                kioskSettings.userPin = newPin
                kioskSettings.userPinEnabled = true
                kioskSettings.kioskLocked = true
                applyBodyTheme()
                dialog.dismiss()
                Toast.makeText(this, "PIN saved — lock active now", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
        dialog.applyKioskTheme()
    }

    // ─────────────────────────────────────────────────────────────
    // User access PIN gate (shown on screen wake if PIN is set)
    // ─────────────────────────────────────────────────────────────

    private fun showKioskPinGate() {
        val dp  = resources.displayMetrics.density
        val pad = (24 * dp).toInt()

        val etPin = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Enter PIN"
            textSize = 22f
            gravity = Gravity.CENTER
            letterSpacing = 0.25f
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity     = Gravity.CENTER
            setPadding(pad, pad, pad, 0)
            addView(TextView(this@KioskHomeActivity).apply {
                text = "Kiosk Locked"
                textSize = 20f; setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(this@KioskHomeActivity, R.color.textPrimary))
                setPadding(0, 0, 0, (16 * dp).toInt())
            })
            addView(etPin)
        }

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setCancelable(false)
            .setPositiveButton("Unlock", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (etPin.text.toString() == kioskSettings.userPin) {
                    dialog.dismiss()
                } else {
                    Toast.makeText(this, "Incorrect PIN", Toast.LENGTH_SHORT).show()
                    etPin.text.clear()
                }
            }
        }
        dialog.show()
        dialog.applyKioskTheme()
    }

    // ─────────────────────────────────────────────────────────────
    // Footer actions: restart device
    // ─────────────────────────────────────────────────────────────

    private fun showRestartDialog() {
        AlertDialog.Builder(this)
            .setTitle("Restart Device")
            .setMessage("The device will restart now. Confirm?")
            .setPositiveButton("Restart") { _, _ ->
                val dom = DeviceOwnerManager(this)
                if (!dom.reboot()) {
                    Toast.makeText(this,
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N)
                            "Restart requires Android 7+"
                        else
                            "Device owner not active — restart unavailable",
                        Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    /** Returns true if the color is dark enough to warrant white/light icons on top. */
    private fun isColorDark(color: Int): Boolean {
        val r = Color.red(color)   / 255.0
        val g = Color.green(color) / 255.0
        val b = Color.blue(color)  / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b < 0.5
    }

    // ─────────────────────────────────────────────────────────────
    // Session timer — fires when user session time limit is reached
    // ─────────────────────────────────────────────────────────────

    private fun resetSessionTimer() {
        sessionHandler.removeCallbacks(sessionRunnable)
        val profilePrefs = UserProfilePrefs(this)
        val limitMs = profilePrefs.sessionLimitMinutes * 60_000L
        if (limitMs <= 0 || profilePrefs.sessionStartMs <= 0L) return
        val elapsed   = System.currentTimeMillis() - profilePrefs.sessionStartMs
        val remaining = (limitMs - elapsed).coerceAtLeast(1_000L)
        sessionHandler.postDelayed(sessionRunnable, remaining)
    }

    private fun stopSessionTimer() {
        sessionHandler.removeCallbacks(sessionRunnable)
    }

    private fun onSessionExpired() {
        val profilePrefs = UserProfilePrefs(this)
        val name = profilePrefs.activeProfile
        if (name.isEmpty()) return
        val durationMs = profilePrefs.endSession()
        UserShiftLog(this).logSessionEnd(name, durationMs)
        Toast.makeText(this, "Session ended: $name", Toast.LENGTH_LONG).show()
        if (profilePrefs.showProfileSelectorOnStart && profilePrefs.profileNames.isNotEmpty()) {
            showProfileSelector(profilePrefs)
        } else if (kioskSettings.userPinEnabled && kioskSettings.userPin.isNotEmpty()) {
            kioskSettings.kioskLocked = true
            showKioskPinGate()
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Profile selector — shown on start or after session expires
    // ─────────────────────────────────────────────────────────────

    private fun showProfileSelector(profilePrefs: UserProfilePrefs) {
        val profiles = profilePrefs.profileNames
        if (profiles.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Who is using this device?")
            .setItems(profiles.toTypedArray()) { _, idx ->
                val name = profiles[idx]
                val pin  = profilePrefs.getProfilePin(name)
                if (pin.isEmpty()) startProfileSession(name, profilePrefs)
                else showProfilePinDialog(name, pin, profilePrefs)
            }
            .setCancelable(false)
            .create()
            .also { it.show(); it.applyKioskTheme() }
    }

    private fun showProfilePinDialog(name: String, expectedPin: String, profilePrefs: UserProfilePrefs) {
        val dp  = resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val et  = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                        android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint     = "Enter PIN for $name"
            textSize = 20f
            gravity  = Gravity.CENTER
        }
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, 0)
            addView(et)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Profile: $name")
            .setView(wrapper)
            .setCancelable(false)
            .setPositiveButton("Unlock", null)
            .setNegativeButton("Back") { _, _ -> showProfileSelector(profilePrefs) }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (et.text.toString() == expectedPin) {
                    dialog.dismiss()
                    startProfileSession(name, profilePrefs)
                } else {
                    Toast.makeText(this, "Incorrect PIN", Toast.LENGTH_SHORT).show()
                    et.text.clear()
                }
            }
        }
        dialog.show()
        dialog.applyKioskTheme()
    }

    private fun startProfileSession(name: String, profilePrefs: UserProfilePrefs) {
        profilePrefs.startSession(name)
        UserShiftLog(this).logSessionStart(name)
        resetSessionTimer()
        Toast.makeText(this, "Welcome, $name", Toast.LENGTH_SHORT).show()
    }
}
