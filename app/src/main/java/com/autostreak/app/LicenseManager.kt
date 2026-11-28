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

    fun generateTimedVipKey(deviceId: String, yymmdd: String): String {
        val cleanId = deviceId.trim().uppercase()
        val cleanDate = yymmdd.trim()
        val sig = sha256("$cleanId:$cleanDate:$SALT_VIP").uppercase().take(8)
        return "VIP1M-$cleanDate-$sig"
    }

    enum class ActivationResult {
        INVALID, BASIC_ACTIVATED, VIP_ACTIVATED
    }

    fun verifyAndActivate(context: Context, inputKey: String): ActivationResult {
        val cleanKey = inputKey.trim().uppercase()
        val deviceId = getDeviceId(context)

        // 1. Key VIP có thời hạn (VD: VIP1M-YYMMDD-XXXXXXXX)
        val expireMillis = verifyTimedVipKey(deviceId, cleanKey)
        if (expireMillis != null) {
            val now = System.currentTimeMillis()
            // Nếu đang có hạn VIP lớn hơn (ví dụ vừa gia hạn/nạp thêm), giữ mốc lớn nhất
            val currentExpire = SecurePrefs.getVipExpiryMillis(context)
            val finalExpire = maxOf(currentExpire, expireMillis)

            SecurePrefs.saveLicenseKey(context, cleanKey)
            SecurePrefs.setVipExpiryMillis(context, finalExpire)
            SecurePrefs.updateLastSeenMillis(context, maxOf(SecurePrefs.getLastSeenMillis(context), now))
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_VIP)
            return ActivationResult.VIP_ACTIVATED
        }

        // 2. Key thường (PRO)
        if (cleanKey == generateBasicKey(deviceId)) {
            SecurePrefs.saveLicenseKey(context, cleanKey)
            // Chỉ hạ tier nếu hiện tại không còn hạn VIP hợp lệ
            if (!isVipNoAds(context)) {
                SecurePrefs.clearVipExpiry(context)
                SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_BASIC)
            }
            return ActivationResult.BASIC_ACTIVATED
        }

        return ActivationResult.INVALID
    }

    /**
     * Dùng khi webhook/API Supabase trả về mốc hết hạn VIP mới nhất (epoch millis).
     * Hỗ trợ gia hạn cộng dồn: nếu server trả về mốc mới lớn hơn mốc đang lưu sẽ cập nhật lên.
     */
    fun applyServerVipExpiry(context: Context, serverVipUntilMillis: Long, serverNowMillis: Long = System.currentTimeMillis()) {
        val currentExpire = SecurePrefs.getVipExpiryMillis(context)
        val newExpire = maxOf(currentExpire, serverVipUntilMillis)

        SecurePrefs.updateLastSeenMillis(context, maxOf(SecurePrefs.getLastSeenMillis(context), serverNowMillis))

        if (newExpire > serverNowMillis) {
            SecurePrefs.setVipExpiryMillis(context, newExpire)
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_VIP)
        } else if (SecurePrefs.getLicenseTier(context) == SecurePrefs.TIER_VIP) {
            SecurePrefs.clearVipExpiry(context)
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_BASIC)
        }
    }

    fun getVipRemainingDays(context: Context): Int {
        if (!isVipNoAds(context)) return 0
        val expireMillis = SecurePrefs.getVipExpiryMillis(context)
        val diffMs = (expireMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        return ((diffMs + 86_399_999L) / 86_400_000L).toInt()
    }

    fun isActivated(context: Context): Boolean {
        isVipNoAds(context)
        return SecurePrefs.getLicenseTier(context) != SecurePrefs.TIER_FREE
    }

    fun isVipNoAds(context: Context): Boolean {
        if (SecurePrefs.getLicenseTier(context) != SecurePrefs.TIER_VIP) {
            return false
        }

        val expireMillis = SecurePrefs.getVipExpiryMillis(context)
        if (expireMillis <= 0L) {
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_BASIC)
            return false
        }

        val now = System.currentTimeMillis()
        val lastSeen = SecurePrefs.getLastSeenMillis(context)

        // Chống chỉnh lùi đồng hồ hệ thống quá 5 phút
        if (lastSeen > 0L && now + CLOCK_BACKWARD_TOLERANCE_MS < lastSeen) {
            return false
        }

        // Hết hạn VIP -> tự chuyển về TIER_BASIC và bật lại quảng cáo
        if (now > expireMillis) {
            SecurePrefs.clearVipExpiry(context)
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_BASIC)
            return false
        }

        SecurePrefs.updateLastSeenMillis(context, maxOf(lastSeen, now))
        return true
    }

    // Định dạng: VIP1M-YYMMDD-XXXXXXXX
    private fun verifyTimedVipKey(deviceId: String, key: String): Long? {
        val parts = key.trim().uppercase().split("-")
        if (parts.size != 3 || parts[0] != "VIP1M") return null

        val yymmdd = parts[1]
        val sig = parts[2]
        if (yymmdd.length != 6 || sig.length != 8) return null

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