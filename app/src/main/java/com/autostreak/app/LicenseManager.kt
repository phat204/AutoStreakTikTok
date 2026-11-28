package com.autostreak.app

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object LicenseManager {
    private const val SALT_BASIC = "AUTO_STREAK_COMMERCIAL_2026_BASIC_SALT"
    private const val SALT_VIP = "AUTO_STREAK_COMMERCIAL_2026_VIP_NOADS_SALT"
    private const val CLOCK_BACKWARD_TOLERANCE_MS = 5 * 60_000L

    @SuppressLint("HardwareIds")
    fun getDeviceId(context: Context): String {
        val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "UNKNOWN_DEVICE"
        return sha256(raw).take(12).uppercase()
    }

    fun generateBasicKey(deviceId: String): String {
        val hash = sha256("${deviceId.trim().uppercase()}:$SALT_BASIC").uppercase()
        return "PRO-${hash.substring(0, 4)}-${hash.substring(4, 8)}-${hash.substring(8, 12)}"
    }

    fun generateVipKey(deviceId: String): String {
        val hash = sha256("${deviceId.trim().uppercase()}:$SALT_VIP").uppercase()
        return "VIP-${hash.substring(0, 4)}-${hash.substring(4, 8)}-${hash.substring(8, 12)}"
    }

    enum class ActivationResult {
        INVALID, BASIC_ACTIVATED, VIP_ACTIVATED
    }

    fun verifyAndActivate(context: Context, inputKey: String): ActivationResult {
        val cleanKey = inputKey.trim().uppercase()
        val deviceId = getDeviceId(context)

        // 1. Key VIP vĩnh viễn
        if (cleanKey == generateVipKey(deviceId)) {
            SecurePrefs.clearVipExpiry(context)
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_VIP)
            return ActivationResult.VIP_ACTIVATED
        }

        // 2. Key VIP có thời hạn (ví dụ 1 tháng: VIP1M-YYMMDD-XXXXXXXX)
        val expireMillis = verifyTimedVipKey(context, cleanKey)
        if (expireMillis != null) {
            SecurePrefs.setVipExpiryMillis(context, expireMillis)
            SecurePrefs.updateLastSeenMillis(context, System.currentTimeMillis())
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_VIP)
            return ActivationResult.VIP_ACTIVATED
        }

        // 3. Key thường (PRO)
        if (cleanKey == generateBasicKey(deviceId)) {
            SecurePrefs.clearVipExpiry(context)
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_BASIC)
            return ActivationResult.BASIC_ACTIVATED
        }

        return ActivationResult.INVALID
    }

    fun isActivated(context: Context): Boolean {
        // Đảm bảo đồng bộ trạng thái nếu VIP 1 tháng đã hết hạn
        isVipNoAds(context)
        return SecurePrefs.getLicenseTier(context) != SecurePrefs.TIER_FREE
    }

    fun isVipNoAds(context: Context): Boolean {
        if (SecurePrefs.getLicenseTier(context) != SecurePrefs.TIER_VIP) {
            return false
        }

        val expireMillis = SecurePrefs.getVipExpiryMillis(context)
        // Nếu expireMillis <= 0L nghĩa là key VIP vĩnh viễn
        if (expireMillis <= 0L) {
            return true
        }

        val now = System.currentTimeMillis()
        val lastSeen = SecurePrefs.getLastSeenMillis(context)

        // Chống lùi đồng hồ hệ thống quá 5 phút
        if (lastSeen > 0L && now + CLOCK_BACKWARD_TOLERANCE_MS < lastSeen) {
            return false
        }

        // Hết hạn 1 tháng -> hạ xuống gói PRO (hoặc TIER_FREE nếu muốn)
        if (now > expireMillis) {
            SecurePrefs.clearVipExpiry(context)
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_BASIC)
            return false
        }

        SecurePrefs.updateLastSeenMillis(context, maxOf(lastSeen, now))
        return true
    }

    // Phần 3: Kiểm tra key VIP có hạn dùng (VIP1M-YYMMDD-XXXXXXXX)
    private fun verifyTimedVipKey(context: Context, key: String): Long? {
        val parts = key.trim().uppercase().split("-")
        if (parts.size != 3 || parts[0] != "VIP1M") return null

        val yymmdd = parts[1]
        val sig = parts[2]
        if (yymmdd.length != 6 || sig.length != 8) return null

        val deviceId = getDeviceId(context)
        val expectedSig = sha256("$deviceId:$yymmdd:$SALT_VIP").uppercase().take(8)
        if (sig != expectedSig) return null

        val sdf = SimpleDateFormat("yyMMdd HH:mm:ss", Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getDefault()
        }
        val parsedDate = try {
            sdf.parse("$yymmdd 23:59:59")
        } catch (_: Exception) {
            null
        } ?: return null

        val expireMillis = parsedDate.time
        if (System.currentTimeMillis() > expireMillis) return null

        return expireMillis
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}