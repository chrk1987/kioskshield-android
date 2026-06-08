package com.android.kiosk.presentation.settings

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import com.android.kiosk.R
import com.android.kiosk.data.repository.BlockRepository
import com.android.kiosk.notification.EmailNotificationManager
import com.android.kiosk.notification.MonitoringService
import com.android.kiosk.notification.NotificationPrefs
import com.android.kiosk.security.DeviceOwnerManager
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotificationSettingsActivity : AppCompatActivity() {

    private lateinit var prefs    : NotificationPrefs
    private lateinit var emailMgr : EmailNotificationManager
    private lateinit var domMgr   : DeviceOwnerManager
    private lateinit var blockRepo: BlockRepository

    private lateinit var swEnabled      : SwitchCompat
    private lateinit var swAlertLogs    : SwitchCompat
    private lateinit var etStudentName  : TextInputEditText
    private lateinit var etEmail        : TextInputEditText
    private lateinit var etFromEmail    : TextInputEditText
    private lateinit var etApiKey       : TextInputEditText
    private lateinit var swBypass       : SwitchCompat
    private lateinit var swInactive          : SwitchCompat
    private lateinit var etInactiveHours     : TextInputEditText
    private lateinit var spinnerInactiveUnit : Spinner
    private lateinit var swPinFail      : SwitchCompat
    private lateinit var etPinFailCount : TextInputEditText
    private lateinit var btnTestEmail          : Button
    private lateinit var btnUsageAccess        : Button
    private lateinit var tvUsageStatus         : TextView
    private lateinit var tvAccessibilityStatus      : TextView
    private lateinit var btnAccessibilityAccess     : Button
    private lateinit var swDeviceOwnerProtection    : SwitchCompat
    private lateinit var tvDeviceOwnerStatus        : TextView
    private lateinit var llDeviceOwnerSetup         : LinearLayout
    private lateinit var btnChangePin               : Button
    private lateinit var btnSetRecoveryPin          : Button
    private lateinit var tvRecoveryPinStatus        : TextView
    private lateinit var llStopLockTask             : LinearLayout
    private lateinit var btnStopLockTask            : Button

    private var suppressListeners = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_notification_settings)

        prefs     = NotificationPrefs(this)
        emailMgr  = EmailNotificationManager(this)
        domMgr    = DeviceOwnerManager(this)
        blockRepo = BlockRepository(this)

        bindViews()
        loadSettings()
        setupListeners()

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        updateUsageStatus()
        updateAccessibilityStatus()
        updateDeviceOwnerStatus()
        updateRecoveryPinStatus()
        updateLockTaskButton()
    }

    // -------------------------------------------------------------------------

    private fun bindViews() {
        swEnabled       = findViewById(R.id.sw_notifications_enabled)
        swAlertLogs     = findViewById(R.id.sw_alert_logs)
        etStudentName   = findViewById(R.id.et_student_name)
        etEmail         = findViewById(R.id.et_recipient_email)
        etFromEmail     = findViewById(R.id.et_from_email)
        etApiKey        = findViewById(R.id.et_api_key)
        swBypass        = findViewById(R.id.sw_notify_bypass)
        swInactive          = findViewById(R.id.sw_notify_inactive)
        etInactiveHours     = findViewById(R.id.et_inactive_hours)
        spinnerInactiveUnit = findViewById(R.id.spinner_inactive_unit)
        ArrayAdapter.createFromResource(this, R.array.inactive_units, android.R.layout.simple_spinner_item)
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                    spinnerInactiveUnit.adapter = it }
        swPinFail       = findViewById(R.id.sw_notify_pin_fail)
        etPinFailCount  = findViewById(R.id.et_pin_fail_count)
        btnTestEmail           = findViewById(R.id.btn_test_email)
        btnUsageAccess         = findViewById(R.id.btn_usage_access)
        tvUsageStatus          = findViewById(R.id.tv_usage_access_status)
        tvAccessibilityStatus      = findViewById(R.id.tv_accessibility_status)
        btnAccessibilityAccess     = findViewById(R.id.btn_accessibility_access)
        swDeviceOwnerProtection    = findViewById(R.id.sw_device_owner_protection)
        tvDeviceOwnerStatus        = findViewById(R.id.tv_device_owner_status)
        llDeviceOwnerSetup         = findViewById(R.id.ll_device_owner_setup)
        btnChangePin               = findViewById(R.id.btn_change_pin)
        btnSetRecoveryPin          = findViewById(R.id.btn_set_recovery_pin)
        tvRecoveryPinStatus        = findViewById(R.id.tv_recovery_pin_status)
        llStopLockTask             = findViewById(R.id.ll_stop_lock_task)
        btnStopLockTask            = findViewById(R.id.btn_stop_lock_task)
    }

    private fun loadSettings() {
        suppressListeners = true
        swEnabled.isChecked                 = prefs.isEnabled
        swAlertLogs.isChecked               = prefs.logsEnabled
        swDeviceOwnerProtection.isChecked   = prefs.deviceOwnerProtectionEnabled
        etStudentName.setText(prefs.studentName)
        etEmail.setText(prefs.recipientEmail)
        etFromEmail.setText(prefs.fromEmail)
        etApiKey.setText(prefs.sendGridApiKey)
        swBypass.isChecked          = prefs.notifyBypass
        swInactive.isChecked        = prefs.notifyInactive
        etInactiveHours.setText(prefs.inactiveThresholdValue.toString())
        spinnerInactiveUnit.setSelection(if (prefs.inactiveThresholdUnit == "minutes") 1 else 0)
        swPinFail.isChecked         = prefs.notifyPinFail
        etPinFailCount.setText(prefs.pinFailThreshold.toString())
        suppressListeners = false
    }

    private fun setupListeners() {
        swEnabled.setOnCheckedChangeListener { _, checked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            prefs.isEnabled = checked
            updateMonitoringService()
        }

        swAlertLogs.setOnCheckedChangeListener { _, checked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            prefs.logsEnabled = checked
            updateMonitoringService()
        }

        swDeviceOwnerProtection.setOnCheckedChangeListener { _, checked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            if (!domMgr.isDeviceOwner) {
                suppressListeners = true
                swDeviceOwnerProtection.isChecked = false
                suppressListeners = false
                Toast.makeText(this, R.string.device_owner_not_active_toast, Toast.LENGTH_LONG).show()
                return@setOnCheckedChangeListener
            }
            prefs.deviceOwnerProtectionEnabled = checked
            domMgr.syncProtections(checked)
            updateDeviceOwnerStatus()
        }

        etStudentName.watchText   { prefs.studentName      = it }
        etEmail.watchText         { prefs.recipientEmail   = it }
        etFromEmail.watchText     { prefs.fromEmail        = it }
        etApiKey.watchText        {
            val s = it.replace(Regex("\\s"), "")
            val lastSG = s.lastIndexOf("SG.")
            prefs.sendGridApiKey = if (lastSG > 0) s.substring(lastSG) else s
        }

        swBypass.setOnCheckedChangeListener { _, checked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            prefs.notifyBypass = checked
            if (checked && !hasUsageStatsPermission()) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.notif_usage_access_required_title)
                    .setMessage(R.string.notif_usage_access_required_msg)
                    .setPositiveButton(R.string.notif_grant) { _, _ ->
                        startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        swInactive.setOnCheckedChangeListener { _, checked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            prefs.notifyInactive = checked
        }

        etInactiveHours.watchText { v ->
            val isMinutes = spinnerInactiveUnit.selectedItemPosition == 1
            val max = if (isMinutes) 120 else 72
            v.toIntOrNull()?.let { if (it in 1..max) prefs.inactiveThresholdValue = it }
        }

        spinnerInactiveUnit.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!suppressListeners) prefs.inactiveThresholdUnit = if (position == 1) "minutes" else "hours"
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        swPinFail.setOnCheckedChangeListener { _, checked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            prefs.notifyPinFail = checked
        }

        etPinFailCount.watchText { v ->
            v.toIntOrNull()?.let { if (it in 1..10) prefs.pinFailThreshold = it }
        }

        btnTestEmail.setOnClickListener { sendTestEmail() }

        btnUsageAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        btnAccessibilityAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnChangePin.setOnClickListener { showChangePinDialog() }
        btnSetRecoveryPin.setOnClickListener { showSetRecoveryPinDialog() }
        btnStopLockTask.setOnClickListener {
            stopLockTask()
            llStopLockTask.visibility = View.GONE
            Toast.makeText(this, R.string.lock_task_stopped, Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendTestEmail() {
        if (!prefs.isConfigured()) {
            Toast.makeText(this, R.string.notif_test_not_configured, Toast.LENGTH_LONG).show()
            return
        }
        if (prefs.fromEmail.isBlank()) {
            Toast.makeText(this, "From Email is required — enter your SendGrid verified sender address.", Toast.LENGTH_LONG).show()
            return
        }
        btnTestEmail.isEnabled = false
        btnTestEmail.text      = getString(R.string.notif_test_sending)
        lifecycleScope.launch {
            val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            val event = emailMgr.buildEvent(
                EmailNotificationManager.EventType.TEST,
                "Sent at ${sdf.format(Date())}"
            )
            val error = emailMgr.sendViaApi(
                apiKey  = prefs.sendGridApiKey,
                from    = prefs.fromEmail,
                to      = prefs.recipientEmail,
                subject = "EduPlayer Test — ${event.deviceId}",
                body    = buildString {
                    appendLine("EduPlayer Parental Control — Test Notification")
                    appendLine("==============================================")
                    appendLine()
                    appendLine("Device  : ${event.deviceId}")
                    appendLine("Student : ${event.studentName}")
                    appendLine("Detail  : ${event.detail}")
                    appendLine()
                    appendLine("Your email alert configuration is working correctly.")
                }
            )
            runOnUiThread {
                btnTestEmail.isEnabled = true
                btnTestEmail.text      = getString(R.string.notif_test_email)
                if (error == null) {
                    Toast.makeText(
                        this@NotificationSettingsActivity,
                        getString(R.string.notif_test_sent, prefs.recipientEmail),
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    val hint = when {
                        error.contains("403") -> "HTTP 403 — From email not verified in SendGrid (add a Single Sender at sendgrid.com)"
                        error.contains("401") -> "HTTP 401 — Invalid API key"
                        error.contains("400") -> "HTTP 400 — Check email addresses are valid"
                        error.contains("Network") || error.contains("timeout", ignoreCase = true) -> "Network error — check internet connection"
                        else -> error.take(120)
                    }
                    Toast.makeText(this@NotificationSettingsActivity, hint, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun updateUsageStatus() {
        val granted = hasUsageStatsPermission()
        tvUsageStatus.text = getString(
            if (granted) R.string.notif_usage_granted else R.string.notif_usage_not_granted
        )
        tvUsageStatus.setTextColor(
            getColor(if (granted) android.R.color.holo_green_dark else android.R.color.holo_red_dark)
        )
        btnUsageAccess.visibility = if (granted)
            android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun updateMonitoringService() {
        if (prefs.isMonitoringNeeded()) MonitoringService.start(this)
        else MonitoringService.stop(this)
    }

    private fun updateDeviceOwnerStatus() {
        val isOwner = domMgr.isDeviceOwner
        tvDeviceOwnerStatus.text = getString(
            if (isOwner) R.string.device_owner_status_active else R.string.device_owner_status_inactive
        )
        tvDeviceOwnerStatus.setTextColor(
            getColor(if (isOwner) android.R.color.holo_green_dark else android.R.color.holo_red_dark)
        )
        llDeviceOwnerSetup.visibility = if (isOwner) View.GONE else View.VISIBLE
        swDeviceOwnerProtection.isEnabled = isOwner
        if (isOwner && prefs.deviceOwnerProtectionEnabled) {
            domMgr.applyProtections()
        }
    }

    private fun updateRecoveryPinStatus() {
        val hasRecovery = blockRepo.getRecoveryPin().isNotBlank()
        tvRecoveryPinStatus.text = getString(
            if (hasRecovery) R.string.pin_recovery_set else R.string.pin_recovery_not_set_status
        )
        tvRecoveryPinStatus.setTextColor(
            getColor(if (hasRecovery) android.R.color.holo_green_dark else android.R.color.holo_orange_dark)
        )
    }

    private fun updateLockTaskButton() {
        // Always show the exit button — admin may need it regardless of lock task state
        llStopLockTask.visibility = View.VISIBLE
    }

    private fun showChangePinDialog() {
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val etCurrent = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_current)
        }
        val etNew = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_new)
        }
        val etConfirm = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_confirm)
        }
        container.addView(etCurrent)
        container.addView(etNew)
        container.addView(etConfirm)
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_change_title)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val current = etCurrent.text.toString()
                val newPin  = etNew.text.toString()
                val confirm = etConfirm.text.toString()
                when {
                    !blockRepo.checkPin(current) ->
                        Toast.makeText(this, R.string.pin_wrong, Toast.LENGTH_SHORT).show()
                    newPin.length < 4 ->
                        Toast.makeText(this, R.string.pin_too_short, Toast.LENGTH_SHORT).show()
                    newPin != confirm ->
                        Toast.makeText(this, R.string.pin_mismatch, Toast.LENGTH_SHORT).show()
                    else -> {
                        blockRepo.setPin(newPin)
                        Toast.makeText(this, R.string.pin_changed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showSetRecoveryPinDialog() {
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val etRecovery = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_recovery_hint)
            setText(blockRepo.getRecoveryPin())
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_recovery_setup_title)
            .setMessage(R.string.pin_recovery_setup_desc)
            .setView(container.apply { addView(etRecovery) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val pin = etRecovery.text.toString().trim()
                if (pin.isNotEmpty() && pin.length < 4) {
                    Toast.makeText(this, R.string.pin_too_short, Toast.LENGTH_SHORT).show()
                } else {
                    blockRepo.setRecoveryPin(pin)
                    updateRecoveryPinStatus()
                    val msg = if (pin.isEmpty()) R.string.pin_recovery_cleared else R.string.pin_recovery_saved
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateAccessibilityStatus() {
        val granted = com.android.kiosk.notification.EduAccessibilityService.isEnabled(this)
        tvAccessibilityStatus.text = getString(
            if (granted) R.string.notif_accessibility_granted else R.string.notif_accessibility_not_granted
        )
        tvAccessibilityStatus.setTextColor(
            getColor(if (granted) android.R.color.holo_green_dark else android.R.color.holo_red_dark)
        )
        btnAccessibilityAccess.visibility = if (granted) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun TextInputEditText.watchText(block: (String) -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!suppressListeners) block(s?.toString()?.trim() ?: "")
            }
        })
    }
}
