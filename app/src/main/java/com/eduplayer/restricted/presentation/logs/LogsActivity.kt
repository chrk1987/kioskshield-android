package com.android.kiosk.presentation.logs

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.kiosk.R
import com.android.kiosk.notification.EventLogStore
import com.android.kiosk.notification.LogEntry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogsActivity : AppCompatActivity() {

    private lateinit var store   : EventLogStore
    private lateinit var adapter : LogEntryAdapter
    private lateinit var rvLogs  : RecyclerView
    private lateinit var tvEmpty : TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_logs)

        store   = EventLogStore(this)
        rvLogs  = findViewById(R.id.rv_logs)
        tvEmpty = findViewById(R.id.tv_logs_empty)

        adapter = LogEntryAdapter()
        rvLogs.layoutManager = LinearLayoutManager(this)
        rvLogs.adapter       = adapter

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }

        findViewById<TextView>(R.id.btn_export_logs).setOnClickListener { exportLogs() }

        findViewById<TextView>(R.id.btn_clear_logs).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Clear All Logs")
                .setMessage("Delete all recorded alerts? This cannot be undone.")
                .setPositiveButton("Clear") { _, _ -> store.clear(); loadLogs() }
                .setNegativeButton("Cancel", null)
                .show()
        }

        loadLogs()
    }

    override fun onResume() {
        super.onResume()
        loadLogs()
    }

    private fun loadLogs() {
        val entries = store.getAll()
        adapter.submitList(entries)
        rvLogs.visibility  = if (entries.isEmpty()) View.GONE  else View.VISIBLE
        tvEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun exportLogs() {
        val entries = store.getAll()
        if (entries.isEmpty()) {
            Toast.makeText(this, "No logs to export", Toast.LENGTH_SHORT).show()
            return
        }
        val sdf = SimpleDateFormat("dd MMM yyyy  HH:mm:ss", Locale.getDefault())
        val csv = buildString {
            appendLine("Timestamp,Type,Device,Android ID,IMEI,Serial,Detail,Email Sent")
            entries.forEach { e ->
                appendLine("${csvField(sdf.format(Date(e.ms)))}," +
                    "${csvField(e.type)}," +
                    "${csvField(e.device)}," +
                    "${csvField(e.deviceAlt)}," +
                    "${csvField(e.imei)}," +
                    "${csvField(e.serial)}," +
                    "${csvField(e.detail)}," +
                    e.sent)
            }
        }
        try {
            val file = File(cacheDir, "edu_alert_logs.csv")
            file.writeText(csv)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "EduPlayer Alert Logs")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Export Alert Logs"))
        } catch (e: Exception) {
            Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun csvField(s: String) = "\"${s.replace("\"", "\"\"")}\""
}
