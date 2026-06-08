package com.android.kiosk.presentation.kiosk

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.android.kiosk.notification.OtaInstallReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Handles all OTA lifecycle steps: version check, APK download, silent install, backup, rollback.
 *
 * Expected server JSON format:
 * {
 *   "versionCode": 12,
 *   "versionName": "1.2.0",
 *   "apkUrl": "https://example.com/eduplayer.apk",
 *   "releaseNotes": "Optional description"
 * }
 */
class OtaUpdateManager(private val context: Context) {

    companion object {
        private const val TAG = "EduOTA"
    }

    val prefs = OtaPrefs(context)

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val releaseNotes: String
    )

    /** Fetches the update manifest and returns an UpdateInfo if the server version is newer. */
    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        val url = prefs.updateUrl.trim()
        if (url.isEmpty()) return@withContext null
        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout    = 15_000
                requestMethod  = "GET"
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "Server returned HTTP ${conn.responseCode}")
                conn.disconnect()
                return@withContext null
            }
            val json = conn.inputStream.bufferedReader().readText()
            conn.disconnect()

            val obj         = JSONObject(json)
            val serverCode  = obj.getInt("versionCode")
            val currentCode = installedVersionCode()

            prefs.lastCheckMs = System.currentTimeMillis()

            if (serverCode > currentCode) {
                UpdateInfo(
                    versionCode  = serverCode,
                    versionName  = obj.optString("versionName", "$serverCode"),
                    apkUrl       = obj.getString("apkUrl"),
                    releaseNotes = obj.optString("releaseNotes", "")
                )
            } else null
        } catch (e: Exception) {
            Log.e(TAG, "Version check failed: ${e.message}")
            null
        }
    }

    /**
     * Downloads the APK from [apkUrl] to internal storage.
     * [onProgress] is called with values 0–100 (once per percentage point).
     */
    suspend fun downloadApk(
        apkUrl: String,
        onProgress: suspend (Int) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        val otaDir = File(context.filesDir, "ota").apply { mkdirs() }
        val dest   = File(otaDir, "update.apk")
        try {
            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout    = 120_000
            }
            val total      = conn.contentLength.toLong()
            var downloaded = 0L
            var lastPct    = -1
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buf = ByteArray(8 * 1024)
                    var n: Int
                    while (input.read(buf).also { n = it } >= 0) {
                        output.write(buf, 0, n)
                        downloaded += n
                        if (total > 0) {
                            val pct = ((downloaded * 100) / total).toInt()
                            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                        }
                    }
                }
            }
            conn.disconnect()
            Log.d(TAG, "Download complete: ${dest.length()} bytes")
            dest
        } catch (e: Exception) {
            Log.e(TAG, "APK download failed: ${e.message}")
            dest.delete()
            null
        }
    }

    /** Copies the currently installed APK to internal storage for rollback. */
    fun backupCurrentApk() {
        try {
            val srcPath = context.packageManager
                .getApplicationInfo(context.packageName, 0).sourceDir
            val otaDir  = File(context.filesDir, "ota").apply { mkdirs() }
            val backup  = File(otaDir, "backup.apk")
            File(srcPath).copyTo(backup, overwrite = true)
            prefs.backupApkPath     = backup.absolutePath
            prefs.backupVersionName = installedVersionName()
            Log.d(TAG, "Backed up v${prefs.backupVersionName} → ${backup.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Backup failed: ${e.message}")
        }
    }

    /** Installs [apkFile] silently via PackageInstaller (requires Device Owner). */
    fun installApk(apkFile: File) {
        try {
            val pi     = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val sid    = pi.createSession(params)
            pi.openSession(sid).use { session ->
                FileInputStream(apkFile).use { src ->
                    session.openWrite("package", 0, apkFile.length()).use { dst ->
                        src.copyTo(dst)
                        session.fsync(dst)
                    }
                }
                val callbackIntent = Intent(context, OtaInstallReceiver::class.java).apply {
                    action = OtaInstallReceiver.ACTION
                }
                val pending = PendingIntent.getBroadcast(
                    context, sid, callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                session.commit(pending.intentSender)
            }
            Log.d(TAG, "Install session $sid committed for ${apkFile.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Install failed: ${e.message}")
        }
    }

    /** Reinstalls the backup APK saved by [backupCurrentApk]. */
    fun rollback() {
        if (!prefs.hasBackup()) return
        Log.d(TAG, "Rolling back to v${prefs.backupVersionName}")
        installApk(File(prefs.backupApkPath))
    }

    /** Returns true if enough time has elapsed since the last check. */
    fun isDueForCheck(): Boolean {
        val intervalMs = prefs.checkIntervalHours * 3_600_000L
        return System.currentTimeMillis() - prefs.lastCheckMs >= intervalMs
    }

    fun installedVersionCode(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionCode
        }

    fun installedVersionName(): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
}
