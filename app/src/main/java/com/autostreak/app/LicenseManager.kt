package com.autostreak.app

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.security.MessageDigest

object LicenseManager {
    private const val SALT_BASIC = "AUTO_STREAK_COMMERCIAL_2026_BASIC_SALT"
    private const val SALT_VIP = "AUTO_STREAK_COMMERCIAL_2026_VIP_NOADS_SALT"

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
        return when (cleanKey) {
            generateVipKey(deviceId) -> {
                SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_VIP)
                ActivationResult.VIP_ACTIVATED
            }
            generateBasicKey(deviceId) -> {
                SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_BASIC)
                ActivationResult.BASIC_ACTIVATED
            }
            else -> ActivationResult.INVALID
        }
    }

    fun isActivated(context: Context): Boolean {
        return SecurePrefs.getLicenseTier(context) != SecurePrefs.TIER_FREE
    }

    fun isVipNoAds(context: Context): Boolean {
        return SecurePrefs.getLicenseTier(context) == SecurePrefs.TIER_VIP
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}