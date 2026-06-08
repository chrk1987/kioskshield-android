package com.android.kiosk.notification

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class EmailNotificationManager(private val context: Context) {

    companion object {
        private const val TAG            = "EduEmailMgr"
        private const val SENDGRID_URL   = "https://api.sendgrid.com/v3/mail/send"

        fun getDeviceId(context: Context): String {
            val aid   = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
            val model = Build.MODEL.replace(" ", "-")
            return "$model-${aid.takeLast(8).uppercase()}"
        }

        fun getImei(context: Context): String {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return "Restricted (Android 10+)"
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
                    != PackageManager.PERMISSION_GRANTED) return "Permission not granted"
            return try {
                val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                    ?: return "Not available"
                @Suppress("DEPRECATION")
                val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) tm.imei else tm.deviceId
                raw?.takeIf { it.isNotBlank() } ?: "Not available"
            } catch (e: SecurityException) { "Permission denied" }
        }

        fun getSerial(): String {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return "Restricted (Android 10+)"
            return try {
                val s = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Build.getSerial()
                        else @Suppress("DEPRECATION") Build.SERIAL
                s.takeIf { it.isNotBlank() && it != Build.UNKNOWN } ?: "Unknown"
            } catch (e: SecurityException) { "Permission denied" }
        }
    }

    enum class EventType(val displayTitle: String, val sendEmail: Boolean = true) {
        BYPASS      ("App Bypass Detected"),
        INACTIVE    ("Device Inactive — Kiosk Not Used"),
        PIN_FAIL    ("Repeated PIN Failures"),
        TEST        ("Test Notification"),
        ACTIVE      ("Kiosk Active",              sendEmail = false),
        APP_ACCESS  ("App Accessed from Kiosk",   sendEmail = false),
        ADMIN_ACCESS("Admin Menu Accessed",        sendEmail = false),
        OFFLINE     ("Device Offline",             sendEmail = true),
        ONLINE      ("Device Back Online",         sendEmail = false),
        SHIFT_START ("Kiosk Shift Start",          sendEmail = false)
    }

    data class EmailEvent(
        val type        : EventType,
        val deviceId    : String,
        val deviceAlt   : String,   // full Android ID
        val imei        : String,
        val serial      : String,
        val studentName : String,
        val detail      : String  = "",
        val timestampMs : Long    = System.currentTimeMillis()
    )

    private val prefs = NotificationPrefs(context)

    fun buildEvent(type: EventType, detail: String = ""): EmailEvent = EmailEvent(
        type        = type,
        deviceId    = getDeviceId(context),
        deviceAlt   = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "",
        imei        = getImei(context),
        serial      = getSerial(),
        studentName = prefs.studentName,
        detail      = detail
    )

    suspend fun sendEvent(event: EmailEvent): Boolean {
        val sent = if (prefs.isConfigured() && event.type.sendEmail) {
            val subject = "Kiosk Alert — ${event.type.displayTitle} | ${event.deviceId}"
            sendViaApi(
                apiKey  = prefs.sendGridApiKey,
                from    = prefs.fromEmail,
                to      = prefs.recipientEmail,
                subject = subject,
                body    = buildBody(event)
            ) == null
        } else false
        if (prefs.logsEnabled) {
            EventLogStore(context).append(
                LogEntry(ms = event.timestampMs, type = event.type.name, device = event.deviceId,
                    deviceAlt = event.deviceAlt, imei = event.imei, serial = event.serial,
                    detail = event.detail, sent = sent)
            )
        }
        return sent
    }

    /** Returns null on success, or a short error string on failure. */
    suspend fun sendViaApi(
        apiKey: String, from: String, to: String, subject: String, body: String
    ): String? = withContext(Dispatchers.IO) {
        try {
            // Strip whitespace, then if multiple SG keys were concatenated pick the last one
            val stripped = apiKey.replace(Regex("\\s"), "")
            val lastSG   = stripped.lastIndexOf("SG.")
            val cleanKey = if (lastSG > 0) stripped.substring(lastSG) else stripped
            val conn = (URL(SENDGRID_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $cleanKey")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                doOutput       = true
                connectTimeout = 12_000
                readTimeout    = 12_000
            }
            OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(buildJson(to, from, subject, body)) }
            val code      = conn.responseCode
            val errorBody = if (code !in 200..299)
                conn.errorStream?.bufferedReader()?.readText()?.take(300) ?: "" else ""
            conn.disconnect()
            if (code in 200..299) {
                Log.i(TAG, "Email sent [$code]: $subject → $to")
                null
            } else {
                Log.w(TAG, "Email failed HTTP $code: $errorBody")
                "HTTP $code — $errorBody"
            }
        } catch (e: Exception) {
            Log.e(TAG, "Email send exception", e)
            e.message ?: "Network error"
        }
    }

    private fun buildBody(event: EmailEvent): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.getDefault())
        sdf.timeZone = TimeZone.getDefault()
        val timeStr = sdf.format(Date(event.timestampMs))
        return buildString {
            appendLine("Kiosk Management — Automated Alert")
            appendLine("===================================")
            appendLine()
            appendLine("Event     : ${event.type.displayTitle}")
            appendLine("Device    : ${event.deviceId}")
            if (event.studentName.isNotBlank() && event.studentName != "Student")
                appendLine("Label     : ${event.studentName}")
            if (event.deviceAlt.isNotBlank()) appendLine("Android ID: ${event.deviceAlt}")
            if (event.imei.isNotBlank())      appendLine("IMEI      : ${event.imei}")
            if (event.serial.isNotBlank())    appendLine("Serial    : ${event.serial}")
            appendLine("Time      : $timeStr")
            if (event.detail.isNotBlank()) appendLine("Details   : ${event.detail}")
            appendLine()
            when (event.type) {
                EventType.BYPASS ->
                    appendLine("An unauthorised app appeared in the foreground while the Kiosk was running. Please check the device.")
                EventType.INACTIVE ->
                    appendLine("The Kiosk has not been active for the configured inactivity period. The device may be unattended or bypassed.")
                EventType.PIN_FAIL ->
                    appendLine("Multiple incorrect admin PIN attempts were detected. Someone may be trying to access the Kiosk settings.")
                EventType.TEST ->
                    appendLine("This is a test notification. Your email alert configuration is working correctly.")
                EventType.ACTIVE ->
                    appendLine("The Kiosk is active and in use on this device.")
                EventType.APP_ACCESS ->
                    appendLine("A whitelisted app was launched from the Kiosk home screen.")
                EventType.ADMIN_ACCESS ->
                    appendLine("The Kiosk admin menu was accessed via PIN authentication.")
                EventType.OFFLINE ->
                    appendLine("The device has lost network connectivity. Alert emails may not be delivered until the connection is restored.")
                EventType.ONLINE ->
                    appendLine("The device has restored network connectivity.")
                EventType.SHIFT_START ->
                    appendLine("The Kiosk access window has opened and the device is ready for student use.")
            }
            appendLine()
            appendLine("-- Kiosk Management System")
            appendLine("This is an automated alert. Do not reply to this email.")
        }
    }

    private fun buildJson(to: String, from: String, subject: String, body: String): String {
        fun esc(s: String) = s.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")
        val toArray = to.split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(",") { """{"email":"${esc(it)}"}""" }
        return """{"personalizations":[{"to":[$toArray],"subject":"${esc(subject)}"}],"from":{"email":"${esc(from)}"},"content":[{"type":"text/plain","value":"${esc(body)}"}]}"""
    }
}
