package com.android.kiosk.presentation.kiosk

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class UserShiftLog(private val context: Context) {

    companion object {
        private const val LOG_FILE  = "shift_log.csv"
        private const val MAX_LINES = 200
        private val DATE_FMT = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    }

    data class ShiftEntry(
        val type: String,
        val profile: String,
        val timestamp: String,
        val durationMin: Int
    )

    private val logFile: File get() = File(context.filesDir, LOG_FILE)

    fun logSessionStart(profileName: String) {
        logFile.appendText("START,${sanitize(profileName)},${DATE_FMT.format(Date())},0\n")
        trim()
    }

    fun logSessionEnd(profileName: String, durationMs: Long) {
        val min = (durationMs / 60_000L).toInt().coerceAtLeast(0)
        logFile.appendText("END,${sanitize(profileName)},${DATE_FMT.format(Date())},$min\n")
        trim()
    }

    fun getRecentEntries(limit: Int = 60): List<ShiftEntry> {
        if (!logFile.exists()) return emptyList()
        return try {
            logFile.readLines()
                .filter { it.isNotBlank() }
                .takeLast(limit)
                .mapNotNull { parse(it) }
                .reversed()
        } catch (_: Exception) { emptyList() }
    }

    fun entryCount(): Int =
        if (!logFile.exists()) 0
        else try { logFile.readLines().count { it.isNotBlank() } } catch (_: Exception) { 0 }

    fun clearLog() { if (logFile.exists()) logFile.delete() }

    private fun parse(line: String): ShiftEntry? {
        val p = line.split(",")
        if (p.size < 4) return null
        return ShiftEntry(p[0], p[1], p[2], p[3].trim().toIntOrNull() ?: 0)
    }

    private fun sanitize(s: String) = s.replace(",", " ")

    private fun trim() {
        if (!logFile.exists()) return
        try {
            val lines = logFile.readLines().filter { it.isNotBlank() }
            if (lines.size > MAX_LINES)
                logFile.writeText(lines.takeLast(MAX_LINES).joinToString("\n") + "\n")
        } catch (_: Exception) {}
    }
}
