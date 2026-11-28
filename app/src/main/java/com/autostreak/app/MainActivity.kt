package com.autostreak.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

class MainActivity : AppCompatActivity() {

    private val supabaseCheckVipUrl =
        "https://dotgjybrumhlnxlllzer.supabase.co/functions/v1/check-vip"
    private val bankId = "MB" // Đổi thành mã ngân hàng bạn liên kết trên SePay (VD: MB, VCB, ACB, BIDV...)
    private val accountNo = "0396589808" // Đổi thành số tài khoản nhận tiền của bạn
    private val vipAmountVnd = 20000

    private lateinit var tvTierBadge: TextView
    private lateinit var tvLicenseStatus: TextView
    private lateinit var tvDeviceId: TextView
    private lateinit var edtLicenseKey: EditText
    private lateinit var btnCopyDeviceId: Button
    private lateinit var btnActivate: Button
    private lateinit var btnVipUpgrade: Button
    private lateinit var btnScanInbox: Button
    private lateinit var btnStartStreak: Button
    private lateinit var tvLogSummary: TextView

    private lateinit var nativeAdContainer: FrameLayout
    private lateinit var bannerAdContainer: FrameLayout
    private lateinit var bannerDivider: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupActions()
        refreshLicenseAndAdsState()
        syncVipFromServer(showToast = false)
    }

    override fun onResume() {
        super.onResume()
        refreshLicenseAndAdsState()
        syncVipFromServer(showToast = false)
    }

    private fun bindViews() {
        tvTierBadge = findViewById(R.id.tvTierBadge)
        tvLicenseStatus = findViewById(R.id.tvLicenseStatus)
        tvDeviceId = findViewById(R.id.tvDeviceId)
        edtLicenseKey = findViewById(R.id.edtLicenseKey)
        btnCopyDeviceId = findViewById(R.id.btnCopyDeviceId)
        btnActivate = findViewById(R.id.btnActivate)
        btnVipUpgrade = findViewById(R.id.btnVipUpgrade)
        btnScanInbox = findViewById(R.id.btnScanInbox)
        btnStartStreak = findViewById(R.id.btnStartStreak)
        tvLogSummary = findViewById(R.id.tvLogSummary)

        nativeAdContainer = findViewById(R.id.nativeAdContainer)
        bannerAdContainer = findViewById(R.id.bannerAdContainer)
        bannerDivider = findViewById(R.id.bannerDivider)
    }

    private fun setupActions() {
        val deviceId = LicenseManager.getDeviceId(this)
        tvDeviceId.text = "Mã thiết bị: $deviceId"

        btnCopyDeviceId.setOnClickListener {
            copyToClipboard("Device ID", deviceId)
            Toast.makeText(this, "Đã sao chép mã thiết bị: $deviceId", Toast.LENGTH_SHORT).show()
        }

        btnActivate.setOnClickListener {
            val rawKey = edtLicenseKey.text?.toString().orEmpty().trim()
            if (rawKey.isEmpty()) {
                Toast.makeText(this, "Vui lòng nhập mã kích hoạt PRO hoặc VIP.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            when (LicenseManager.verifyAndActivate(this, rawKey)) {
                LicenseManager.ActivationResult.VIP_ACTIVATED -> {
                    edtLicenseKey.text?.clear()
                    refreshLicenseAndAdsState()
                    Toast.makeText(
                        this,
                        "Đã kích hoạt VIP NO-ADS! Toàn bộ quảng cáo đã được tắt.",
                        Toast.LENGTH_LONG
                    ).show()
                }

                LicenseManager.ActivationResult.BASIC_ACTIVATED -> {
                    edtLicenseKey.text?.clear()
                    AdManager.showInterstitial(this) {
                        refreshLicenseAndAdsState()
                        Toast.makeText(
                            this,
                            "Đã kích hoạt gói tiêu chuẩn thành công!",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                LicenseManager.ActivationResult.INVALID -> {
                    Toast.makeText(
                        this,
                        "Mã kích hoạt không hợp lệ cho thiết bị $deviceId.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        btnVipUpgrade.setOnClickListener {
            showVipDialog(deviceId)
        }

        btnScanInbox.setOnClickListener {
            if (!LicenseManager.isActivated(this)) {
                Toast.makeText(this, "Vui lòng kích hoạt bản quyền trước khi quét.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val service = StreakAccessibilityService.instance
            if (service == null) {
                tvLogSummary.text = "Chưa bật Accessibility Service cho AUTO STREAK."
                Toast.makeText(this, "Hãy bật quyền Accessibility Service trong Cài đặt.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            tvLogSummary.text = "Đang mở TikTok để quét danh sách..."
            service.openTikTokAndScan { names ->
                runOnUiThread {
                    tvLogSummary.text = if (names.isEmpty()) {
                        "Quét xong: chưa tìm thấy tên phù hợp trên màn hình hiện tại."
                    } else {
                        "Quét xong: tìm thấy ${names.size} mục."
                    }
                    AdManager.showInterstitial(this) {}
                }
            }
        }

        btnStartStreak.setOnClickListener {
            if (!LicenseManager.isActivated(this)) {
                Toast.makeText(this, "Vui lòng kích hoạt bản quyền trước khi chạy.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val service = StreakAccessibilityService.instance
            if (service == null) {
                tvLogSummary.text = "Chưa bật Accessibility Service cho AUTO STREAK."
                Toast.makeText(this, "Hãy bật quyền Accessibility Service trong Cài đặt.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            tvLogSummary.text = "Đang khởi chạy luồng tự giữ chuỗi trên TikTok..."
            service.startAutoStreak()
        }
    }

    private fun showVipDialog(deviceId: String) {
        val isVip = LicenseManager.isVipNoAds(this)
        val remainDays = LicenseManager.getVipRemainingDays(this)
        val prefillText = "Mua VIP Auto Streak - Mã thiết bị: $deviceId"

        val statusText = if (isVip) {
            "Đang dùng VIP NO-ADS (còn khoảng $remainDays ngày).\n" +
                "Quét mã QR bên dưới để gia hạn cộng dồn thêm ngày:"
        } else {
            "Gói VIP NO-ADS (20.000đ / 30 ngày):\n" +
                "• Tắt 100% quảng cáo trên ứng dụng\n" +
                "• Tự động kích hoạt & gia hạn cộng dồn ngày"
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 16)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val tvInfo = TextView(this).apply {
            text = "$statusText\n\nNội dung CK: VIP $deviceId\n" +
                "Mã thiết bị: $deviceId\n" +
                "(Lưu ý: Tắt tạm Trợ năng nếu app Ngân hàng chặn đăng nhập)"
            textSize = 14f
        }
        container.addView(tvInfo)

        val ivQr = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(600, 600).apply {
                topMargin = 20
                bottomMargin = 16
            }
        }
        container.addView(ivQr)

        val btnOpenAccessibility = Button(this).apply {
            text = "Mở Cài đặt Trợ năng"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "Không mở được Cài đặt Trợ năng.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        container.addView(btnOpenAccessibility)

        val addInfoEncoded = Uri.encode("VIP $deviceId")
        val qrUrl =
            "https://img.vietqr.io/image/$bankId-$accountNo-compact2.png?amount=$vipAmountVnd&addInfo=$addInfoEncoded"

        Thread {
            try {
                URL(qrUrl).openStream().use { stream ->
                    val bitmap = BitmapFactory.decodeStream(stream)
                    if (bitmap != null) {
                        runOnUiThread { ivQr.setImageBitmap(bitmap) }
                    }
                }
            } catch (_: Exception) {
            }
        }.start()

        AlertDialog.Builder(this)
            .setTitle(if (isVip) "Gia hạn VIP tự động" else "Nâng cấp VIP tự động")
            .setView(container)
            .setPositiveButton("Đã CK / Kiểm tra") { _, _ ->
                syncVipFromServer(showToast = true)
            }
            .setNeutralButton("Copy nội dung CK") { _, _ ->
                copyToClipboard("Transfer Content", "VIP $deviceId")
                Toast.makeText(this, "Đã copy nội dung CK: VIP $deviceId", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Liên hệ hỗ trợ") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Liên hệ hỗ trợ / Cấp Key")
                    .setMessage(prefillText)
                    .setPositiveButton("Nhắn Telegram") { _, _ ->
                        copyToClipboard("Device ID", deviceId)
                        val encoded = Uri.encode(prefillText)
                        openExternalUrl("https://t.me/phatdt204?text=$encoded")
                    }
                    .setNeutralButton("Nhắn Zalo") { _, _ ->
                        copyToClipboard("Device ID", deviceId)
                        Toast.makeText(
                            this,
                            "Đã copy sẵn mã $deviceId, hãy dán vào khung chat Zalo!",
                            Toast.LENGTH_LONG
                        ).show()
                        openExternalUrl("https://zalo.me/0396589808")
                    }
                    .setNegativeButton("Đóng", null)
                    .show()
            }
            .show()
    }

    private fun syncVipFromServer(showToast: Boolean) {
        Thread {
            try {
                val deviceId = LicenseManager.getDeviceId(this)
                val conn = URL("$supabaseCheckVipUrl?device_id=$deviceId").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val vipUntilRaw = json.optString("vip_until", "")
                    val serverNowRaw = json.optString("server_now", "")

                    if (vipUntilRaw.isNotBlank() && vipUntilRaw != "null") {
                        val untilMs = Instant.parse(vipUntilRaw).toEpochMilli()
                        val nowMs = if (serverNowRaw.isNotBlank() && serverNowRaw != "null") {
                            Instant.parse(serverNowRaw).toEpochMilli()
                        } else {
                            System.currentTimeMillis()
                        }
                        LicenseManager.applyServerVipExpiry(this, untilMs, nowMs)
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {
            } finally {
                val activeVip = LicenseManager.isVipNoAds(this)
                runOnUiThread {
                    refreshLicenseAndAdsState()
                    if (showToast) {
                        if (activeVip) {
                            val days = LicenseManager.getVipRemainingDays(this)
                            Toast.makeText(
                                this,
                                "Đã kích hoạt/gia hạn VIP! Còn khoảng $days ngày.",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            Toast.makeText(
                                this,
                                "Chưa ghi nhận giao dịch mới. Hãy đợi vài giây rồi bấm kiểm tra lại!",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        }.start()
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Không tìm thấy ứng dụng phù hợp trên máy.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshLicenseAndAdsState() {
        val isVip = LicenseManager.isVipNoAds(this)
        val isActivated = LicenseManager.isActivated(this)

        if (isVip) {
            val remainDays = LicenseManager.getVipRemainingDays(this)
            tvTierBadge.text = "VIP NO-ADS"
            tvLicenseStatus.text = "TRẠNG THÁI: VIP PRO (CÒN ~$remainDays NGÀY - ĐÃ TẮT QC)"
            btnVipUpgrade.text = "GIA HẠN VIP"

            AdManager.destroyAllAds()
            bannerAdContainer.removeAllViews()
            bannerAdContainer.visibility = View.GONE
            bannerDivider.visibility = View.GONE
            nativeAdContainer.removeAllViews()
            nativeAdContainer.visibility = View.GONE
        } else {
            tvTierBadge.text = if (isActivated) "PRO + ADS" else "FREE + ADS"
            tvLicenseStatus.text = if (isActivated) {
                "TRẠNG THÁI: ĐÃ KÍCH HOẠT GÓI TIÊU CHUẨN"
            } else {
                "TRẠNG THÁI: CHƯA KÍCH HOẠT"
            }
            btnVipUpgrade.text = "MUA VIP TẮT QC"

            bannerDivider.visibility = View.VISIBLE
            AdManager.bindAdaptiveBanner(this, bannerAdContainer)
            AdManager.bindNativeAd(this, nativeAdContainer)
        }
    }

    private fun copyToClipboard(label: String, value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
    }

    override fun onDestroy() {
        if (isFinishing) {
            AdManager.destroyAllAds()
        }
        super.onDestroy()
    }
}