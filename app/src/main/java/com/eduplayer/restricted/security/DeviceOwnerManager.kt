package com.android.kiosk.security

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.net.ProxyInfo
import android.os.Build
import android.os.UserManager
import android.util.Log

class DeviceOwnerManager(private val context: Context) {

    private val dpm: DevicePolicyManager =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    private val admin: ComponentName =
        ComponentName(context, EduDeviceAdminReceiver::class.java)

    val isDeviceOwner: Boolean
        get() = dpm.isDeviceOwnerApp(context.packageName)

    /** Core kiosk protections — always active when device owner protection is enabled. */
    fun applyProtections() {
        if (!isDeviceOwner) return
        dpm.addUserRestriction(admin, UserManager.DISALLOW_SAFE_BOOT)
        try { dpm.setLockTaskPackages(admin, arrayOf(context.packageName)) } catch (_: Exception) {}
        try { dpm.setKeyguardDisabled(admin, true) } catch (_: Exception) {}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try { dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE) } catch (_: Exception) {}
        }
    }

    /** Apply or remove a single user restriction. No-op if not device owner. */
    fun applyRestriction(restriction: String, enable: Boolean) {
        if (!isDeviceOwner) return
        try {
            if (enable) dpm.addUserRestriction(admin, restriction)
            else dpm.clearUserRestriction(admin, restriction)
        } catch (e: Exception) {
            Log.w("DeviceOwnerMgr", "Restriction $restriction=$enable failed: ${e.message}")
        }
    }

    /**
     * Sync all six configurable device restrictions from saved preferences.
     * Note: appPreferences / cacheClear / storageClear share DISALLOW_APPS_CONTROL —
     * the restriction is active if ANY of the three is enabled.
     */
    fun syncAllRestrictions(
        devMode: Boolean,
        factoryReset: Boolean,
        appUninstall: Boolean,
        appPreferences: Boolean,
        cacheClear: Boolean,
        storageClear: Boolean
    ) {
        applyRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES, devMode)
        applyRestriction(UserManager.DISALLOW_FACTORY_RESET, factoryReset)
        applyRestriction(UserManager.DISALLOW_UNINSTALL_APPS, appUninstall)
        applyRestriction(UserManager.DISALLOW_APPS_CONTROL, appPreferences || cacheClear || storageClear)
    }

    /** Expand the lock task whitelist to include kiosk + all extra whitelisted packages. */
    fun updateLockTaskPackages(extraPackages: Array<String>) {
        if (!isDeviceOwner) return
        val all = (listOf(context.packageName) + extraPackages).toTypedArray()
        try { dpm.setLockTaskPackages(admin, all) } catch (_: Exception) {}
    }

    fun removeProtections() {
        if (!isDeviceOwner) return
        val restrictions = listOf(
            UserManager.DISALLOW_APPS_CONTROL,
            UserManager.DISALLOW_UNINSTALL_APPS,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_SAFE_BOOT
        )
        restrictions.forEach { r -> try { dpm.clearUserRestriction(admin, r) } catch (_: Exception) {} }
        try { dpm.setLockTaskPackages(admin, emptyArray()) } catch (_: Exception) {}
        try { dpm.setKeyguardDisabled(admin, false) } catch (_: Exception) {}
    }

    fun reboot(): Boolean {
        if (!isDeviceOwner) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try { dpm.reboot(admin); true } catch (_: Exception) { false }
        } else false
    }

    fun isLockTaskPermitted(): Boolean =
        isDeviceOwner && dpm.isLockTaskPermitted(context.packageName)

    fun areProtectionsActive(): Boolean {
        if (!isDeviceOwner) return false
        return try { dpm.getLockTaskPackages(admin).contains(context.packageName) } catch (_: Exception) { false }
    }

    fun syncProtections(enabled: Boolean) {
        if (enabled) applyProtections() else removeProtections()
    }

    fun setGlobalProxy(host: String, port: Int, exclusions: String) {
        if (!isDeviceOwner) return
        try {
            val excList = exclusions.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val proxy = ProxyInfo.buildDirectProxy(host, port, excList)
            dpm.setRecommendedGlobalProxy(admin, proxy)
            Log.d("DeviceOwnerMgr", "Proxy set: $host:$port")
        } catch (e: Exception) {
            Log.e("DeviceOwnerMgr", "Set proxy failed: ${e.message}")
        }
    }

    fun clearProxy() {
        if (!isDeviceOwner) return
        try { dpm.setRecommendedGlobalProxy(admin, null) } catch (_: Exception) {}
    }

    fun installCaCert(certBytes: ByteArray): Boolean {
        if (!isDeviceOwner) return false
        return try {
            dpm.installCaCert(admin, certBytes)
        } catch (e: Exception) {
            Log.e("DeviceOwnerMgr", "CA cert install failed: ${e.message}")
            false
        }
    }
}
