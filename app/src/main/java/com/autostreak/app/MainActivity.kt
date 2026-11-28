package com.autostreak.app

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.nativead.NativeAdView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val supabaseCheckVipUrl =
        "https://dotgjybrumhlnxlllizer.supabase.co/functions/v1/check-vip"
    private val supabaseProfileUrl =
        "https://dotgjybrumhlnxlllizer.supabase.co/rest/v1/user_profiles?on_conflict=device_id"
    private val supabaseAnonKey = "YOUR_SUPABASE_ANON_KEY"

    private val versionJsonUrl =
        "https://github.com/phat204/AutoStreakTikTok/releases/latest/download/version.json"

    private val bankId = "MB"
    private val accountNo = "0396589808"
    private val vipAmountVnd = 20000

    private val bannerAdUnitId = "ca-app-pub-3940256099942544/6300978111"
    private val nativeAdUnitId = "ca-app-pub-3940256099942544/2247696110"

    private lateinit var tvTierBadge: TextView
    private lateinit var tvLicenseStatus: TextView
    private lateinit var tvDeviceId: TextView
    private lateinit var btnVipUpgrade: Button
    private lateinit var btnFaqHelp: Button
    private lateinit var btnScanInbox: Button
    private lateinit var btnStartStreak: Button
    private lateinit var tvLogSummary: TextView

    private lateinit var tvFriendCount: TextView
    private lateinit var btnAddFriend: Button
    private lateinit var llFriendListContainer: LinearLayout

    private lateinit var nativeAdContainer: FrameLayout
    private lateinit var bannerAdContainer: FrameLayout
    private lateinit var bannerDivider: View

    private var deviceId12: String = ""
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isPollingVip = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        MobileAds.initialize(this) {}

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        AlarmReceiver.scheduleDaily(this, SecurePrefs.getHour(this), SecurePrefs.getMinute(this))
        AlarmReceiver.schedulePreMidnightReminder(
            this,
            SecurePrefs.getReminderHour(this),
            SecurePrefs.getReminderMinute(this)
        )

        bindViews()
        deviceId12 = computeDeviceId12()
        tvDeviceId.text = "Mã thiết bị: $deviceId12  (Chạm để sao chép)"

        setupListeners()
        silentAutoSyncLicenseState()
        renderFriendList()
        loadAdsIfNeeded()

        intent?.getStringExtra("EXTRA_RUN_SUMMARY")?.takeIf { it.isNotBlank() }?.let {
            tvLogSummary.text = it
        }

        syncUserProfileToSupabase("open_app")
        syncVipStatusFromSupabase(silent = true)
        checkForAppUpdate()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        silentAutoSyncLicenseState()
        renderFriendList()
        loadAdsIfNeeded()

        val summary = intent.getStringExtra("EXTRA_RUN_SUMMARY")
        if (!summary.isNullOrBlank()) {
            tvLogSummary.text = summary
        }
    }

    override fun onResume() {
        super.onResume()
        silentAutoSyncLicenseState()
        renderFriendList()
        syncUserProfileToSupabase("resume_app")
        syncVipStatusFromSupabase(silent = true)

        if (intent?.getStringExtra("EXTRA_RUN_SUMMARY").isNullOrBlank()) {
            val statusText = if (isAccessibilityEnabled()) "ĐÃ BẬT" else "TỰ ĐỘNG"
            val count = SecurePrefs.getStreakFriends(this).size
            tvLogSummary.text = "Trợ năng: $statusText • Đang có $count người trong danh sách nuôi chuỗi."
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopVipPolling()
    }

    private fun checkForAppUpdate() {
        Thread {
            try {
                val conn = (URL(versionJsonUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 7000
                    readTimeout = 7000
                }
                if (conn.responseCode !in 200..299) {
                    conn.disconnect()
                    return@Thread
                }
                val raw = conn.inputStream.bufferedReader().readText()
                conn.disconnect()

                val json = JSONObject(raw)
                val latestCode = json.optInt("latest_version_code", 0)
                val latestName = json.optString("latest_version_name", "")
                val apkUrl = json.optString("apk_url", "")
                val changelog = json.optString("changelog", "Có phiên bản mới.")

                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(packageName, 0)
                }
                val currentCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode.toInt()
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode
                }

                if (latestCode > currentCode && apkUrl.isNotBlank()) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val title = if (latestName.isNotBlank()) {
                            "Cập nhật AutoStreak ($latestName)"
                        } else {
                            "Cập nhật AutoStreak"
                        }
                        AlertDialog.Builder(this)
                            .setTitle(title)
                            .setMessage(changelog)
                            .setPositiveButton("Tải & Cài đặt") { _, _ ->
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl)))
                            }
                            .setNegativeButton("Để sau", null)
                            .show()
                    }
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun bindViews() {
        tvTierBadge = findViewById(R.id.tvTierBadge)
        tvLicenseStatus = findViewById(R.id.tvLicenseStatus)
        tvDeviceId = findViewById(R.id.tvDeviceId)
        btnVipUpgrade = findViewById(R.id.btnVipUpgrade)
        btnFaqHelp = findViewById(R.id.btnFaqHelp)
        btnScanInbox = findViewById(R.id.btnScanInbox)
        btnStartStreak = findViewById(R.id.btnStartStreak)
        tvLogSummary = findViewById(R.id.tvLogSummary)

        tvFriendCount = findViewById(R.id.tvFriendCount)
        btnAddFriend = findViewById(R.id.btnAddFriend)
        llFriendListContainer = findViewById(R.id.llFriendListContainer)

        nativeAdContainer = findViewById(R.id.nativeAdContainer)
        bannerAdContainer = findViewById(R.id.bannerAdContainer)
        bannerDivider = findViewById(R.id.bannerDivider)
    }

    private fun computeDeviceId12(): String {
        val rawId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
            ?: "UNKNOWN_DEVICE"
        val digest = MessageDigest.getInstance("SHA-256").digest(rawId.toByteArray())
        return digest.joinToString("") { "%02X".format(it) }.take(12)
    }

    private fun silentAutoSyncLicenseState() {
        if (SecurePrefs.isVipActive(this)) {
            SecurePrefs.setLicenseTier(this, SecurePrefs.TIER_VIP)
            SecurePrefs.saveLicenseKey(this, "VIP-AUTO-$deviceId12")

            val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
            val expireStr = fmt.format(Date(SecurePrefs.getVipExpiryMillis(this)))
            tvTierBadge.text = "VIP"
            tvTierBadge.setTextColor(Color.parseColor("#FBBF24"))
            tvLicenseStatus.text = "Gói VIP (Tự động kết nối • Không quảng cáo) • Hạn: $expireStr"
        } else {
            if (SecurePrefs.getVipExpiryMillis(this) > 0L) {
                SecurePrefs.clearVipExpiry(this)
            }
            SecurePrefs.setLicenseTier(this, SecurePrefs.TIER_FREE)
            SecurePrefs.saveLicenseKey(this, SecurePrefs.generateFreeKey(deviceId12))

            tvTierBadge.text = "FREE"
            tvTierBadge.setTextColor(Color.parseColor("#38BDF8"))
            tvLicenseStatus.text = "Gói FREE (Tự động kết nối • Có quảng cáo)"
        }
    }

    /**
     * Tự động bật Trợ năng trước khi chạy nếu đã được cấp quyền (WRITE_SECURE_SETTINGS),
     * hoặc mở hướng dẫn nếu chưa có quyền.
     */
    private fun ensureAccessibilityAndRun(attempt: Int = 0, action: (StreakAccessibilityService) -> Unit) {
        val existing = StreakAccessibilityService.instance
        if (existing != null && isAccessibilityEnabled()) {
            action(existing)
            return
        }

        val enabledOk = StreakAccessibilityService.setAccessibilityEnabledIfPermitted(this, true)
        if (!enabledOk && !isAccessibilityEnabled()) {
            showAccessibilityGuideDialog()
            return
        }

        if (attempt >= 4) {
            Toast.makeText(
                this,
                "Đang khởi động Trợ năng, hãy thử bấm lại sau 1 giây.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        tvLogSummary.text = "Đang tự động bật Trợ năng..."
        mainHandler.postDelayed({
            val svc = StreakAccessibilityService.instance
            if (svc != null) {
                action(svc)
            } else {
                ensureAccessibilityAndRun(attempt + 1, action)
            }
        }, 650L)
    }

    private fun setupListeners() {
        tvDeviceId.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("AutoStreak_Device_ID", deviceId12))
            Toast.makeText(
                this,
                "Đã sao chép Mã thiết bị: $deviceId12",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnVipUpgrade.setOnClickListener {
            showVietQrUpgradeDialog()
        }

        btnFaqHelp.setOnClickListener {
            showFaqDialog()
        }

        btnScanInbox.setOnClickListener {
            ensureAccessibilityAndRun { service ->
                tvLogSummary.text = "Đang mở TikTok, bấm Hộp thư 2 lần lên đầu trang và lọc tên..."
                service.openTikTokAndScan { _ ->
                    runOnUiThread {
                        renderFriendList()
                        syncUserProfileToSupabase("friends_updated")
                        val count = SecurePrefs.getStreakFriends(this).size
                        tvLogSummary.text = "Đã quét xong hộp thư ($count người) và tự tắt Trợ năng."
                    }
                }
            }
        }

        btnStartStreak.setOnClickListener {
            ensureAccessibilityAndRun { service ->
                tvLogSummary.text = "Đang mở TikTok, lên đầu Hộp thư và rep từng người có chuỗi..."
                syncUserProfileToSupabase("streak_run")
                service.startAutoStreak()
            }
        }

        btnAddFriend.setOnClickListener {
            showAddOrEditFriendDialog(editIndex = null, currentName = "")
        }
    }

    private fun showVietQrUpgradeDialog() {
        val transferContent = "VIP $deviceId12"
        val encodedContent = URLEncoder.encode(transferContent, "UTF-8")
        val qrUrl = "https://img.vietqr.io/image/$bankId-$accountNo-compact2.png?amount=$vipAmountVnd&addInfo=$encodedContent"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(36, 24, 36, 12)
        }

        val ivQr = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(620, 620)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val tvStatus = TextView(this).apply {
            text = "Đang tải mã QR tự động điền tiền & nội dung..."
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 12)
        }

        val tvInfo = TextView(this).apply {
            text = """
                Quét mã QR bằng app Ngân hàng (đã điền sẵn):
                • Ngân hàng: $bankId - STK: $accountNo
                • Số tiền: 20.000đ (Gói VIP 30 ngày - Tắt quảng cáo)
                • Nội dung CK: $transferContent

                Thanh toán xong app tự động lên VIP ngay, không cần nhập key.
            """.trimIndent()
            textSize = 13f
        }

        container.addView(ivQr)
        container.addView(tvStatus)
        container.addView(tvInfo)

        Thread {
            try {
                val conn = URL(qrUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val bmp = BitmapFactory.decodeStream(conn.inputStream)
                runOnUiThread {
                    if (bmp != null) {
                        ivQr.setImageBitmap(bmp)
                        tvStatus.text = "Quét mã QR bên trên (Không cần sửa nội dung)"
                    } else {
                        tvStatus.text = "Không tải được ảnh QR, hãy chuyển khoản theo thông tin bên dưới."
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    tvStatus.text = "Lỗi tải ảnh QR, hãy chuyển khoản thủ công theo thông tin bên dưới."
                }
            }
        }.start()

        val dialog = AlertDialog.Builder(this)
            .setTitle("Nâng cấp VIP tự động (20.000đ / 30 ngày)")
            .setView(container)
            .setPositiveButton("Kiểm tra ngay") { _, _ ->
                syncVipStatusFromSupabase(silent = false)
            }
            .setNeutralButton("Chép Mã thiết bị") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("AutoStreak_Device_ID", deviceId12))
                Toast.makeText(this, "Đã sao chép Mã thiết bị: $deviceId12", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Đóng") { _, _ ->
                stopVipPolling()
            }
            .setOnDismissListener {
                stopVipPolling()
            }
            .create()

        dialog.show()
        startVipPolling(dialog)
    }

    private fun startVipPolling(dialog: AlertDialog) {
        isPollingVip = true
        val runnable = object : Runnable {
            override fun run() {
                if (!isPollingVip || !dialog.isShowing) return
                syncVipStatusFromSupabase(silent = true) { activated ->
                    if (activated && dialog.isShowing) {
                        stopVipPolling()
                        dialog.dismiss()
                        Toast.makeText(
                            this@MainActivity,
                            "Tự động kích hoạt VIP 30 ngày thành công!",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                mainHandler.postDelayed(this, 4000L)
            }
        }
        mainHandler.postDelayed(runnable, 4000L)
    }

    private fun stopVipPolling() {
        isPollingVip = false
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun showFaqDialog() {
        val faqText = """
            1. App có cần nhập Key không?
            -> KHÔNG. Hệ thống tự động kết nối ngầm theo Mã thiết bị ($deviceId12). Khi bạn thanh toán hoặc được cấp VIP từ hệ thống, máy tự động nâng lên VIP ngay.

            2. Khi hết hạn VIP 30 ngày thì sao?
            -> App tự động chuyển về gói FREE (vẫn dùng đầy đủ tính năng nuôi chuỗi, chỉ bật lại quảng cáo).

            3. Chạy nuôi chuỗi hoạt động thế nào?
            -> Bấm "Chạy nuôi chuỗi": app tự bật Trợ năng, mở TikTok, bấm Hộp thư 2 lần lên đầu trang, rep từng người có hiển thị chuỗi đến hết danh sách rồi tự quay về app và tắt Trợ năng.
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Hỏi đáp & Hỗ trợ")
            .setMessage(faqText)
            .setPositiveButton("Chép Mã thiết bị ($deviceId12)") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("AutoStreak_Device_ID", deviceId12))
                Toast.makeText(this, "Đã sao chép Mã thiết bị: $deviceId12", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun isAccessibilityEnabled(): Boolean {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        for (service in enabledServices) {
            if (service.resolveInfo.serviceInfo.packageName == packageName) return true
        }
        val settingValue = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(settingValue)
        while (splitter.hasNext()) {
            if (splitter.next().startsWith("$packageName/", ignoreCase = true)) return true
        }
        return false
    }

    private fun showAccessibilityGuideDialog() {
        val message = """
            Ứng dụng cần quyền Trợ năng (Accessibility) để tự chuyển sang Hộp thư và gửi tin nhắn giữ chuỗi trên TikTok.

            Các bước bật nhanh:
            1. Bấm "Mở Cài đặt Trợ năng" bên dưới.
            2. Chọn "Ứng dụng đã tải xuống" (hoặc "Dịch vụ đã cài đặt") -> chọn "AutoStreak".
            3. Gạt công tắc BẬT và chọn "Cho phép".

            * Lưu ý trên Android 13/14: Nếu nút gạt bị mờ/khóa, vào Cài đặt -> Ứng dụng -> AutoStreak -> dấu 3 chấm góc trên -> "Cho phép cài đặt bị hạn chế" rồi bật lại Trợ năng.
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Hướng dẫn bật Trợ năng")
            .setMessage(message)
            .setPositiveButton("Mở Cài đặt Trợ năng") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
            .setNegativeButton("Để sau", null)
            .show()
    }

    private fun renderFriendList() {
        val friends = SecurePrefs.getStreakFriends(this)
        tvFriendCount.text = "Danh sách nuôi chuỗi (${friends.size})"
        llFriendListContainer.removeAllViews()

        if (friends.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Chưa có ai trong danh sách. Bấm 'Quét hộp thư' hoặc '+ Thêm người' để thêm."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 13f
                setPadding(8, 16, 8, 16)
            }
            llFriendListContainer.addView(emptyTv)
            return
        }

        friends.forEachIndexed { index, friendName ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#0F172A"))
                setPadding(24, 14, 16, 14)
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                params.bottomMargin = 12
                layoutParams = params
            }

            val tvName = TextView(this).apply {
                text = "${index + 1}. $friendName"
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val btnEdit = Button(this).apply {
                text = "Sửa"
                textSize = 12f
                isAllCaps = false
                setOnClickListener {
                    showAddOrEditFriendDialog(editIndex = index, currentName = friendName)
                }
            }

            val btnDelete = Button(this).apply {
                text = "Xóa"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.parseColor("#FCA5A5"))
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Xóa khỏi danh sách?")
                        .setMessage("Bạn có chắc muốn xóa \"$friendName\"?")
                        .setPositiveButton("Xóa") { _, _ ->
                            SecurePrefs.deleteStreakFriend(this@MainActivity, index)
                            renderFriendList()
                            syncUserProfileToSupabase("friends_updated")
                            Toast.makeText(this@MainActivity, "Đã xóa $friendName", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Hủy", null)
                        .show()
                }
            }

            row.addView(tvName)
            row.addView(btnEdit)
            row.addView(btnDelete)
            llFriendListContainer.addView(row)
        }
    }

    private fun showAddOrEditFriendDialog(editIndex: Int?, currentName: String) {
        val isEdit = editIndex != null
        val input = EditText(this).apply {
            hint = if (isEdit) "Nhập tên mới" else "Nhập tên TikTok (có thể nhập nhiều dòng)"
            setText(currentName)
            setSelection(currentName.length)
            setPadding(32, 24, 32, 24)
        }

        AlertDialog.Builder(this)
            .setTitle(if (isEdit) "Sửa tên người nuôi chuỗi" else "Thêm người nuôi chuỗi")
            .setView(input)
            .setPositiveButton("Lưu") { _, _ ->
                val text = input.text.toString()
                if (isEdit && editIndex != null) {
                    if (SecurePrefs.updateStreakFriend(this, editIndex, text)) {
                        renderFriendList()
                        syncUserProfileToSupabase("friends_updated")
                        Toast.makeText(this, "Đã cập nhật tên!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Tên không hợp lệ!", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    var addedCount = 0
                    for (line in lines) {
                        if (SecurePrefs.addStreakFriend(this, line)) addedCount++
                    }
                    renderFriendList()
                    syncUserProfileToSupabase("friends_updated")
                    Toast.makeText(this, "Đã thêm $addedCount người vào danh sách", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun loadAdsIfNeeded() {
        if (SecurePrefs.isVipActive(this)) {
            nativeAdContainer.visibility = View.GONE
            bannerAdContainer.visibility = View.GONE
            bannerDivider.visibility = View.GONE
            return
        }

        nativeAdContainer.visibility = View.VISIBLE
        bannerAdContainer.visibility = View.VISIBLE
        bannerDivider.visibility = View.VISIBLE

        bannerAdContainer.removeAllViews()
        val adView = AdView(this).apply {
            adUnitId = bannerAdUnitId
            setAdSize(AdSize.BANNER)
        }
        bannerAdContainer.addView(adView)
        adView.adListener = object : AdListener() {
            override fun onAdFailedToLoad(error: LoadAdError) {
                tvLogSummary.text = "Banner Ad: ${error.message}"
            }
        }
        adView.loadAd(AdRequest.Builder().build())

        val adLoader = AdLoader.Builder(this, nativeAdUnitId)
            .forNativeAd { nativeAd ->
                if (isDestroyed) {
                    nativeAd.destroy()
                    return@forNativeAd
                }
                val adViewLayout = layoutInflater.inflate(
                    R.layout.layout_native_ad_luxury,
                    nativeAdContainer,
                    false
                ) as NativeAdView
                populateNativeAdView(nativeAd, adViewLayout)
                nativeAdContainer.removeAllViews()
                nativeAdContainer.addView(adViewLayout)
            }
            .build()
        adLoader.loadAd(AdRequest.Builder().build())
    }

    private fun populateNativeAdView(
        nativeAd: com.google.android.gms.ads.nativead.NativeAd,
        adView: NativeAdView
    ) {
        val headlineView = adView.findViewById<TextView>(R.id.ad_headline)
        val bodyView = adView.findViewById<TextView>(R.id.ad_body)
        val ctaView = adView.findViewById<Button>(R.id.ad_call_to_action)

        headlineView?.text = nativeAd.headline
        adView.headlineView = headlineView

        bodyView?.text = nativeAd.body ?: ""
        adView.bodyView = bodyView

        ctaView?.text = nativeAd.callToAction ?: "Xem ngay"
        adView.callToActionView = ctaView

        adView.setNativeAd(nativeAd)
    }

    private fun syncVipStatusFromSupabase(silent: Boolean, onResult: ((Boolean) -> Unit)? = null) {
        Thread {
            try {
                val url = URL("$supabaseCheckVipUrl?device_id=$deviceId12")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.readText().orEmpty()
                val json = JSONObject(body)
                val isVip = json.optBoolean("is_vip", false)
                val vipUntilMillis = json.optLong("vip_until_ms", 0L)

                runOnUiThread {
                    if (isVip && vipUntilMillis > System.currentTimeMillis()) {
                        SecurePrefs.setVipExpiryMillis(this, vipUntilMillis)
                        silentAutoSyncLicenseState()
                        loadAdsIfNeeded()
                        syncUserProfileToSupabase("auto_fill")
                        onResult?.invoke(true)
                        if (!silent) {
                            Toast.makeText(this, "Đã đồng bộ gói VIP tự động!", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        if (SecurePrefs.isVipActive(this) && vipUntilMillis <= System.currentTimeMillis()) {
                            SecurePrefs.clearVipExpiry(this)
                            silentAutoSyncLicenseState()
                            loadAdsIfNeeded()
                            syncUserProfileToSupabase("auto_fill")
                        }
                        onResult?.invoke(false)
                        if (!silent) {
                            Toast.makeText(
                                this,
                                "Chưa ghi nhận gói VIP cho mã $deviceId12.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    onResult?.invoke(false)
                    if (!silent) {
                        Toast.makeText(this, "Lỗi kết nối máy chủ: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    private fun syncUserProfileToSupabase(eventType: String) {
        if (deviceId12.isBlank() || supabaseAnonKey == "YOUR_SUPABASE_ANON_KEY") return

        val isoNow = Instant.now().toString()
        val tierName = if (SecurePrefs.isVipActive(this)) "VIP" else "FREE"
        val activeKey = SecurePrefs.getLicenseKey(this)
        val friendsCount = SecurePrefs.getStreakFriends(this).size
        val vipUntilMillis = SecurePrefs.getVipExpiryMillis(this)
        val vipUntilIso = if (vipUntilMillis > 0L) {
            Instant.ofEpochMilli(vipUntilMillis).toString()
        } else {
            null
        }

        val payload = JSONObject().apply {
            put("device_id", deviceId12)
            put("current_tier", tierName)
            put("active_key", activeKey)
            put("last_opened_at", isoNow)
            put("friends_count", friendsCount)
            if (eventType == "auto_fill" || eventType == "open_app") {
                put("auto_filled_at", isoNow)
            }
            if (eventType == "streak_run") {
                put("last_streak_run_at", isoNow)
            }
            if (vipUntilIso != null) {
                put("vip_until", vipUntilIso)
            } else if (eventType == "auto_fill") {
                put("vip_until", JSONObject.NULL)
            }
        }

        Thread {
            try {
                val url = URL(supabaseProfileUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", supabaseAnonKey)
                    setRequestProperty("Authorization", "Bearer $supabaseAnonKey")
                    setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal")
                }
                conn.outputStream.use { os ->
                    os.write(payload.toString().toByteArray(Charsets.UTF_8))
                }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
            }
        }.start()
    }
}