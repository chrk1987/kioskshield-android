package com.android.kiosk.notification

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

data class LogEntry(
    val ms        : Long,
    val type      : String,
    val device    : String,
    val deviceAlt : String = "",  // full Android ID
    val imei      : String = "",
    val serial    : String = "",
    val detail    : String,
    val sent      : Boolean
)

class EventLogStore(context: Context) {

    companion object {
        private const val TAG         = "EduEventLog"
        private const val FILE_NAME   = "edu_alerts.log"
        private const val MAX_ENTRIES = 300
    }

    private val file = File(context.filesDir, FILE_NAME)

    fun append(entry: LogEntry) {
        try {
            val line = JSONObject().apply {
                put("ms",         entry.ms)
                put("type",       entry.type)
                put("device",     entry.device)
                put("device_alt", entry.deviceAlt)
                put("imei",       entry.imei)
                put("serial",     entry.serial)
                put("detail",     entry.detail)
                put("sent",       entry.sent)
            }.toString() + "\n"
            file.appendText(line)
            trimIfNeeded()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write log entry", e)
        }
    }

    fun getAll(): List<LogEntry> {
        if (!file.exists()) return emptyList()
        return try {
            file.readLines()
                .filter { it.isNotBlank() }
                .mapNotNull { parseLine(it) }
                .sortedByDescending { it.ms }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read log", e)
            emptyList()
        }
    }

    fun clear() {
        try { file.delete() } catch (e: Exception) { Log.e(TAG, "Failed to clear log", e) }
    }

    private fun parseLine(line: String): LogEntry? = try {
        val j = JSONObject(line)
        LogEntry(
            ms        = j.getLong("ms"),
            type      = j.getString("type"),
            device    = j.optString("device", ""),
            deviceAlt = j.optString("device_alt", ""),
            imei      = j.optString("imei", ""),
            serial    = j.optString("serial", ""),
            detail    = j.optString("detail", ""),
            sent      = j.optBoolean("sent", false)
        )
    } catch (_: Exception) { null }

    private fun trimIfNeeded() {
        try {
            val lines = file.readLines().filter { it.isNotBlank() }
            if (lines.size > MAX_ENTRIES)
                file.writeText(lines.takeLast(MAX_ENTRIES).joinToString("\n") + "\n")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to trim log", e)
        }
    }
}
