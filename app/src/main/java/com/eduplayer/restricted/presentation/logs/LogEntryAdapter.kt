package com.android.kiosk.presentation.logs

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.android.kiosk.R
import com.android.kiosk.notification.LogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogEntryAdapter : ListAdapter<LogEntry, LogEntryAdapter.VH>(DIFF) {

    private val expandedItems = mutableSetOf<Long>()

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<LogEntry>() {
            override fun areItemsTheSame(a: LogEntry, b: LogEntry) = a.ms == b.ms && a.type == b.type
            override fun areContentsTheSame(a: LogEntry, b: LogEntry) = a == b
        }

        private val SDF = SimpleDateFormat("dd MMM yyyy  HH:mm:ss", Locale.getDefault())

        private fun typeColor(type: String) = when (type) {
            "BYPASS"   -> Color.parseColor("#C62828")
            "INACTIVE" -> Color.parseColor("#E65100")
            "PIN_FAIL" -> Color.parseColor("#AD1457")
            "TEST"     -> Color.parseColor("#1565C0")
            "ACTIVE"   -> Color.parseColor("#2E7D32")
            else       -> Color.parseColor("#455A64")
        }

        private fun typeLabel(type: String) = when (type) {
            "BYPASS"   -> "App Bypass"
            "INACTIVE" -> "Inactive"
            "PIN_FAIL" -> "PIN Fail"
            "TEST"     -> "Test"
            "ACTIVE"   -> "Active"
            else       -> type
        }
    }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val bar            : View     = view.findViewById(R.id.log_color_bar)
        val tvType         : TextView = view.findViewById(R.id.log_tv_type)
        val tvDevice       : TextView = view.findViewById(R.id.log_tv_device)
        val tvDeviceExpand : TextView = view.findViewById(R.id.log_tv_device_expand)
        val deviceHeader   : View     = view.findViewById(R.id.log_device_header)
        val deviceExpanded : View     = view.findViewById(R.id.log_device_expanded)
        val tvDeviceAlt    : TextView = view.findViewById(R.id.log_tv_device_alt)
        val tvImei         : TextView = view.findViewById(R.id.log_tv_imei)
        val tvSerial       : TextView = view.findViewById(R.id.log_tv_serial)
        val tvTime         : TextView = view.findViewById(R.id.log_tv_time)
        val tvDetail       : TextView = view.findViewById(R.id.log_tv_detail)
        val tvStatus       : TextView = view.findViewById(R.id.log_tv_status)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_log_entry, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = getItem(position)
        val color = typeColor(entry.type)
        holder.bar.setBackgroundColor(color)
        holder.tvType.text  = typeLabel(entry.type)
        holder.tvType.setTextColor(color)
        holder.tvDevice.text = entry.device.ifBlank { "—" }
        holder.tvTime.text  = SDF.format(Date(entry.ms))
        holder.tvDetail.text = entry.detail.ifBlank { "—" }

        // Device identifier expand/collapse
        val isExpanded = expandedItems.contains(entry.ms)
        holder.deviceExpanded.visibility = if (isExpanded) View.VISIBLE else View.GONE
        holder.tvDeviceExpand.text = if (isExpanded) "▼" else "▶"
        holder.tvDeviceAlt.text  = entry.deviceAlt.ifBlank { "—" }
        holder.tvImei.text       = entry.imei.ifBlank { "—" }
        holder.tvSerial.text     = entry.serial.ifBlank { "—" }

        holder.deviceHeader.setOnClickListener {
            val adPos = holder.bindingAdapterPosition
            if (adPos == RecyclerView.NO_POSITION) return@setOnClickListener
            val key = getItem(adPos).ms
            if (expandedItems.contains(key)) expandedItems.remove(key) else expandedItems.add(key)
            notifyItemChanged(adPos)
        }

        holder.tvStatus.text = when {
            entry.type == "ACTIVE" -> "Log only"
            entry.sent             -> "Email sent"
            else                   -> "Not sent"
        }
        holder.tvStatus.setTextColor(when {
            entry.type == "ACTIVE" -> Color.parseColor("#1565C0")
            entry.sent             -> Color.parseColor("#2E7D32")
            else                   -> Color.parseColor("#9E9E9E")
        })
    }
}
