package com.autostreak.app

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.security.MessageDigest

object LicenseManager {
    private const val SALT = "DOAN_TAN_PHAT_21122004_AUTO_STREAK_PRO_V1"

    @SuppressLint("HardwareIds")
    fun getDeviceCode(context: Context): String {
        val rawId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "UNKNOWN_DEVICE"
        val hash = sha256(rawId)
        return hash.take(8).uppercase()
    }

    fun expectedKeyForDevice(deviceCode: String): String {
        val clean = deviceCode.trim().uppercase()
        return sha256("$clean:$SALT").take(10).uppercase()
    }

    fun verifyAndActivate(context: Context, inputKey: String): Boolean {
        val deviceCode = getDeviceCode(context)
        val expected = expectedKeyForDevice(deviceCode)
        val cleanInput = inputKey.trim().uppercase()
        return if (cleanInput == expected) {
            SecurePrefs.saveLicenseKey(context, cleanInput)
            true
        } else {
            false
        }
    }

    fun isActivated(context: Context): Boolean {
        val savedKey = SecurePrefs.getLicenseKey(context)
        if (savedKey.isBlank()) return false
        val deviceCode = getDeviceCode(context)
        return savedKey.trim().uppercase() == expectedKeyForDevice(deviceCode)
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
