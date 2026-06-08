package com.android.kiosk.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.android.kiosk.presentation.kiosk.KioskSettingsPrefs
import com.android.kiosk.security.DeviceOwnerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MonitoringService : Service() {

    companion object {
        private const val TAG              = "EduMonitorService"
        private const val CHANNEL_ID       = "edu_monitor_ch"
        private const val NOTIF_ID         = 9001
        private const val POLL_MS          = 20_000L    // check every 20 s
        private const val GRACE_MS         = 40_000L    // ignore switches shorter than 40 s
        private const val COOLDOWN_MS      = 5 * 60_000L // min 5 min between bypass emails for same app
        const val  APP_PACKAGE             = "com.android.kiosk"

        private val IGNORED_PKGS = setOf(
            "android", "com.android.systemui", "com.android.settings",
            "com.google.android.gms", "com.google.android.gsf",
            "com.android.vending", "com.android.inputmethod.latin",
            "com.samsung.android.inputmethod", "com.google.android.inputmethod.latin"
        )

        fun start(context: Context) =
            context.startForegroundService(Intent(context, MonitoringService::class.java))

        fun stop(context: Context) =
            context.stopService(Intent(context, MonitoringService::class.java))
    }

    private val scope    = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private lateinit var prefs         : NotificationPrefs
    private lateinit var emailMgr      : EmailNotificationManager
    private lateinit var kioskSettings : KioskSettingsPrefs

    private var awayFromMs      = 0L   // timestamp when EduPlayer left foreground (0 = in fg)
    private var lastEmailMs     = 0L
    private var lastBypassPkg   = ""
    private var lastActiveLogMs = 0L   // last time we logged an ACTIVE entry

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var wasOnline       = true  // assume online at start; callback corrects if otherwise

    override fun onCreate() {
        super.onCreate()
        prefs         = NotificationPrefs(this)
        emailMgr      = EmailNotificationManager(this)
        kioskSettings = KioskSettingsPrefs(this)
        if (prefs.deviceOwnerProtectionEnabled) {
            val dom = DeviceOwnerManager(this)
            dom.applyProtections()
            dom.syncAllRestrictions(
                kioskSettings.restrictDeveloperMode,
                kioskSettings.restrictFactoryReset,
                kioskSettings.restrictAppUninstall,
                kioskSettings.restrictAppPreferences,
                kioskSettings.restrictCacheClear,
                kioskSettings.restrictStorageClear
            )
        }
        createChannel()
        startForeground(NOTIF_ID, buildNotification())
        registerNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        scope.launch { monitorLoop() }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() { unregisterNetworkCallback(); scope.cancel(); super.onDestroy() }

    // -------------------------------------------------------------------------

    private suspend fun monitorLoop() {
        while (scope.isActive) {
            try {
                checkForeground()
                checkInactivity()
            } catch (e: Exception) { Log.e(TAG, "monitor error", e) }
            delay(POLL_MS)
        }
    }

    private suspend fun checkInactivity() {
        if (!prefs.isMonitoringNeeded() || !prefs.notifyInactive) return
        val lastActive = prefs.lastActiveMs
        if (lastActive == 0L) return
        val now         = System.currentTimeMillis()
        val inactiveMs  = now - lastActive
        val thresholdMs = prefs.inactiveThresholdMs
        if (inactiveMs < thresholdMs) return
        if (prefs.lastInactivityEmailMs >= lastActive) return  // already sent for this inactivity period
        prefs.lastInactivityEmailMs = now
        val h        = inactiveMs / 3_600_000
        val m        = (inactiveMs % 3_600_000) / 60_000
        val duration = if (h > 0) "${h}h ${m}m" else "${m}m"
        Log.w(TAG, "Inactivity detected: $duration")
        emailMgr.sendEvent(
            emailMgr.buildEvent(EmailNotificationManager.EventType.INACTIVE, "Kiosk not used for $duration")
        )
    }

    private suspend fun checkForeground() {
        if (!prefs.isMonitoringNeeded()) return

        val usm  = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return
        val now  = System.currentTimeMillis()
        val evs  = usm.queryEvents(now - POLL_MS - 5_000L, now)
        val ev   = UsageEvents.Event()
        var lastResumed: String? = null
        while (evs.hasNextEvent()) {
            evs.getNextEvent(ev)
            if (ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                lastResumed = ev.packageName
            }
        }

        val fg = lastResumed ?: return
        if (fg in IGNORED_PKGS) return

        if (fg == APP_PACKAGE) {
            prefs.lastActiveMs = now  // keep inactivity timer alive while Kiosk is visible
            val wasAway = awayFromMs != 0L
            val awayMs  = if (wasAway) now - awayFromMs else 0L
            awayFromMs  = 0L
            val shouldLog = wasAway
                || lastActiveLogMs == 0L
                || (now - lastActiveLogMs >= prefs.inactiveThresholdMs)
            if (shouldLog && prefs.logsEnabled) {
                lastActiveLogMs = now
                val detail = when {
                    wasAway -> "Returned to Kiosk (was away ${awayMs / 1000}s)"
                    else    -> "Kiosk active"
                }
                emailMgr.sendEvent(emailMgr.buildEvent(EmailNotificationManager.EventType.ACTIVE, detail))
            }
            return
        }

        // Whitelisted kiosk apps — authorized launches, keep activity alive, no BYPASS alert
        if (fg in kioskSettings.allowedExtraApps) {
            prefs.lastActiveMs = now  // counts as active kiosk session
            awayFromMs = 0L           // not away — user is in an allowed app
            return
        }

        // Bypass detection — only proceed if enabled
        if (!prefs.notifyBypass) return

        if (awayFromMs == 0L) awayFromMs = now
        val awayMs = now - awayFromMs
        if (awayMs < GRACE_MS) return

        val sinceLastEmail = now - lastEmailMs
        val sameApp        = fg == lastBypassPkg
        if (sinceLastEmail < COOLDOWN_MS && sameApp) return

        lastEmailMs   = now
        lastBypassPkg = fg

        val appLabel = try {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(fg, PackageManager.GET_META_DATA)
            ).toString()
        } catch (_: Exception) { fg }

        Log.w(TAG, "Bypass detected: $appLabel ($fg), away ${awayMs / 1000}s")
        emailMgr.sendEvent(
            emailMgr.buildEvent(
                EmailNotificationManager.EventType.BYPASS,
                "App opened: $appLabel, away for ${awayMs / 1000}s"
            )
        )
    }

    // ── Network connectivity monitoring ──────────────────────────

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        // Establish initial state so we don't fire a false OFFLINE on boot if already disconnected
        wasOnline = cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!wasOnline && prefs.logsEnabled) {
                    wasOnline = true
                    scope.launch {
                        emailMgr.sendEvent(emailMgr.buildEvent(
                            EmailNotificationManager.EventType.ONLINE,
                            "Network connectivity restored"
                        ))
                    }
                }
            }
            override fun onLost(network: Network) {
                if (wasOnline && prefs.logsEnabled) {
                    wasOnline = false
                    scope.launch {
                        emailMgr.sendEvent(emailMgr.buildEvent(
                            EmailNotificationManager.EventType.OFFLINE,
                            "Device lost network connectivity"
                        ))
                    }
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(networkCallback!!)
            } else {
                cm.registerNetworkCallback(NetworkRequest.Builder().build(), networkCallback!!)
            }
        } catch (e: Exception) { Log.e(TAG, "network callback register failed", e) }
    }

    private fun unregisterNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkCallback?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {} }
    }

    private fun createChannel() {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Kiosk Monitor",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Kiosk background monitoring (bypass detection, app access logging)"
                    setShowBadge(false)
                }
            )
    }

    private fun buildNotification(): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Kiosk Monitor")
            .setContentText("Monitoring active")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .build()
}
