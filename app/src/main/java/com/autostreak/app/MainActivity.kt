package com.autostreak.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvLicenseStatus: TextView
    private lateinit var licenseContainer: LinearLayout
    private lateinit var scannedContainer: LinearLayout
    private lateinit var tvScannedHint: TextView
    private lateinit var etWhitelist: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        requestNotificationPermissionIfNeeded()

        tvLicenseStatus = findViewById(R.id.tvLicenseStatus)
        licenseContainer = findViewById(R.id.licenseContainer)
        val tvDeviceId = findViewById<TextView>(R.id.tvDeviceId)
        val etLicenseKey = findViewById<EditText>(R.id.etLicenseKey)

        val timePicker = findViewById<TimePicker>(R.id.timePicker)
        val etReminderHour = findViewById<EditText>(R.id.etReminderHour)
        val etReminderMinute = findViewById<EditText>(R.id.etReminderMinute)
        scannedContainer = findViewById(R.id.scannedContainer)
        tvScannedHint = findViewById(R.id.tvScannedHint)
        etWhitelist = findViewById(R.id.etWhitelist)
        val etBlacklist = findViewById<EditText>(R.id.etBlacklist)
        val etMessages = findViewById<EditText>(R.id.etMessages)
        val cbAutoUnlock = findViewById<CheckBox>(R.id.cbAutoUnlock)

        val deviceCode = LicenseManager.getDeviceCode(this)
        tvDeviceId.text = "Mã thiết bị: $deviceCode"
        refreshLicenseUi()

        findViewById<Button>(R.id.btnCopyDeviceId).setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("DeviceCode", deviceCode))
            Toast.makeText(this, "Đã sao chép mã: $deviceCode", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnActivate).setOnClickListener {
            val ok = LicenseManager.verifyAndActivate(this, etLicenseKey.text.toString())
            if (ok) {
                Toast.makeText(this, "Kích hoạt thành công trên thiết bị này!", Toast.LENGTH_SHORT).show()
                refreshLicenseUi()
            } else {
                Toast.makeText(this, "Key không hợp lệ hoặc không khớp mã máy.", Toast.LENGTH_LONG).show()
            }
        }

        timePicker.setIs24HourView(true)
        timePicker.hour = SecurePrefs.getHour(this)
        timePicker.minute = SecurePrefs.getMinute(this)
        etReminderHour.setText("%02d".format(SecurePrefs.getReminderHour(this)))
        etReminderMinute.setText("%02d".format(SecurePrefs.getReminderMinute(this)))
        etWhitelist.setText(SecurePrefs.getWhitelistRaw(this))
        etBlacklist.setText(SecurePrefs.getBlacklistRaw(this))
        etMessages.setText(SecurePrefs.getMessagesRaw(this))
        cbAutoUnlock.isChecked = SecurePrefs.isAutoUnlockEnabled(this)

        renderScannedCheckboxes()

        findViewById<Button>(R.id.btnScanInbox).setOnClickListener {
            if (!ensureActivated()) return@setOnClickListener
            val service = StreakAccessibilityService.instance
            if (service == null) {
                Toast.makeText(this, "Hãy bật quyền Trợ năng trước!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Toast.makeText(this, "Đang mở TikTok, chờ 2s tải Hộp thư...", Toast.LENGTH_SHORT).show()
            service.openTikTokAndScan { names ->
                runOnUiThread {
                    if (names.isEmpty()) {
                        Toast.makeText(this, "Không đọc được tên từ TikTok.", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this, "Đã quét được ${names.size} người", Toast.LENGTH_SHORT).show()
                        renderScannedCheckboxes()
                    }
                }
            }
        }

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            if (!ensureActivated()) return@setOnClickListener
            val h = timePicker.hour
            val m = timePicker.minute
            val remH = (etReminderHour.text.toString().trim().toIntOrNull() ?: 21).coerceIn(0, 23)
            val remM = (etReminderMinute.text.toString().trim().toIntOrNull() ?: 30).coerceIn(0, 59)
            etReminderHour.setText("%02d".format(remH))
            etReminderMinute.setText("%02d".format(remM))

            SecurePrefs.saveConfig(
                this, h, m, remH, remM,
                etWhitelist.text.toString(),
                etBlacklist.text.toString(),
                etMessages.text.toString(),
                cbAutoUnlock.isChecked
            )
            AlarmReceiver.scheduleDaily(this, h, m)
            ReminderReceiver.scheduleDailyReminder(this, remH, remM)
            Toast.makeText(
                this,
                "Đã lưu chạy %02d:%02d & nhắc cuối ngày %02d:%02d".format(h, m, remH, remM),
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnBatterySettings).setOnClickListener {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnRunNow).setOnClickListener {
            if (!ensureActivated()) return@setOnClickListener
            val service = StreakAccessibilityService.instance
            if (service == null) {
                Toast.makeText(this, "Hãy bật quyền Trợ năng trước!", Toast.LENGTH_SHORT).show()
            } else {
                service.startAutoStreak()
            }
        }

        findViewById<Button>(R.id.btnClearLog).setOnClickListener {
            SecurePrefs.clearSentToday(this)
            Toast.makeText(this, "Đã xóa nhật ký hôm nay", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    3001
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshLicenseUi()
        renderScannedCheckboxes()
    }

    private fun ensureActivated(): Boolean {
        if (!LicenseManager.isActivated(this)) {
            Toast.makeText(this, "Vui lòng nhập Key kích hoạt cho mã máy của bạn trước!", Toast.LENGTH_LONG).show()
            return false
        }
        return true
    }

    private fun refreshLicenseUi() {
        val active = LicenseManager.isActivated(this)
        if (active) {
            tvLicenseStatus.text = "Trạng thái: Đã kích hoạt bản quyền vĩnh viễn"
            licenseContainer.visibility = View.GONE
        } else {
            tvLicenseStatus.text = "Trạng thái: Chưa kích hoạt (Gửi mã thiết bị để nhận Key)"
            licenseContainer.visibility = View.VISIBLE
        }
    }

    private fun renderScannedCheckboxes() {
        scannedContainer.removeAllViews()
        val scanned = SecurePrefs.getScannedNames(this)
        if (scanned.isEmpty()) {
            tvScannedHint.text = "Chưa có danh sách quét. Bấm Quét tên để tự mở Hộp thư và lấy danh sách."
            return
        }
        tvScannedHint.text = "Tích chọn tên để thêm/bỏ khỏi Whitelist:"
        val currentWhitelist = SecurePrefs.getWhitelist(this).toMutableSet()

        for (rawLabel in scanned) {
            val cleanName = rawLabel.removeSuffix(" [Có chuỗi]").trim()
            val cb = CheckBox(this).apply {
                text = rawLabel
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.lux_text_primary))
                buttonTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.lux_gold)
                isChecked = cleanName in currentWhitelist
                setOnCheckedChangeListener { _, checked ->
                    val updated = etWhitelist.text.toString()
                        .split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .toMutableSet()
                    if (checked) updated.add(cleanName) else updated.remove(cleanName)
                    etWhitelist.setText(updated.joinToString(", "))
                }
            }
            scannedContainer.addView(cb)
        }
    }
}
