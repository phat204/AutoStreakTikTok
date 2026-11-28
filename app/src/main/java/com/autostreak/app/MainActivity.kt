package com.autostreak.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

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
    }

    override fun onResume() {
        super.onResume()
        refreshLicenseAndAdsState()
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
        val prefillText = "Mua VIP Auto Streak - Mã thiết bị: $deviceId"
        val message = if (isVip) {
            "Thiết bị ($deviceId) đang sở hữu gói VIP NO-ADS: đã tắt toàn bộ quảng cáo."
        } else {
            "Quyền lợi gói VIP NO-ADS:\n" +
                "• Tắt vĩnh viễn 100% quảng cáo trên ứng dụng\n" +
                "• Giữ nguyên toàn bộ tính năng tự giữ chuỗi, quét hộp thư & nhắc cuối ngày\n\n" +
                "Mã thiết bị của bạn: $deviceId\n" +
                "Chọn kênh bên dưới để gửi mã thiết bị nhận Key VIP:"
        }

        AlertDialog.Builder(this)
            .setTitle(if (isVip) "Đang dùng VIP NO-ADS" else "Nâng cấp VIP Tắt Quảng Cáo")
            .setMessage(message)
            .setPositiveButton("Nhắn Telegram") { _, _ ->
                copyToClipboard("Device ID", deviceId)
                val encoded = android.net.Uri.encode(prefillText)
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

    private fun openExternalUrl(url: String) {
        try {
            startActivity(
                android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(url)
                )
            )
        } catch (e: Exception) {
            Toast.makeText(this, "Không tìm thấy ứng dụng phù hợp trên máy.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshLicenseAndAdsState() {
        val isVip = LicenseManager.isVipNoAds(this)
        val isActivated = LicenseManager.isActivated(this)

        if (isVip) {
            tvTierBadge.text = "VIP NO-ADS"
            tvLicenseStatus.text = "TRẠNG THÁI: VIP PRO (ĐÃ TẮT TOÀN BỘ QUẢNG CÁO)"
            btnVipUpgrade.text = "ĐÃ LÀ VIP"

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