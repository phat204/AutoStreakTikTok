package com.autostreak.app

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.time.LocalDate

object SecurePrefs {
    const val TIER_FREE = 0
    const val TIER_BASIC = 1
    const val TIER_VIP = 2
    private const val KEY_LICENSE_TIER = "license_tier"

    private const val KEY_VIP_EXPIRE_MILLIS = "vip_expire_millis"
    private const val KEY_LAST_SEEN_MILLIS = "last_seen_millis"

    fun setLicenseTier(context: Context, tier: Int) {
        prefs(context).edit().putInt(KEY_LICENSE_TIER, tier).apply()
    }

    fun getLicenseTier(context: Context): Int {
        return prefs(context).getInt(KEY_LICENSE_TIER, TIER_FREE)
    }

    fun setVipExpiryMillis(context: Context, expireMillis: Long) {
        prefs(context).edit().putLong(KEY_VIP_EXPIRE_MILLIS, expireMillis).apply()
    }

    fun getVipExpiryMillis(context: Context): Long {
        return prefs(context).getLong(KEY_VIP_EXPIRE_MILLIS, 0L)
    }

    fun clearVipExpiry(context: Context) {
        prefs(context).edit().remove(KEY_VIP_EXPIRE_MILLIS).apply()
    }

    fun updateLastSeenMillis(context: Context, millis: Long) {
        prefs(context).edit().putLong(KEY_LAST_SEEN_MILLIS, millis).apply()
    }

    fun getLastSeenMillis(context: Context): Long {
        return prefs(context).getLong(KEY_LAST_SEEN_MILLIS, 0L)
    }

    private const val SECURE_FILE = "autostreak_commercial_vault"
    private const val FALLBACK_FILE = "autostreak_commercial_prefs"

    private fun prefs(ctx: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(ctx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                ctx,
                SECURE_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            ctx.getSharedPreferences(FALLBACK_FILE, Context.MODE_PRIVATE)
        }
    }

    fun saveLicenseKey(ctx: Context, key: String) {
        prefs(ctx).edit().putString("license_key", key.trim().uppercase()).apply()
    }

    fun getLicenseKey(ctx: Context): String = prefs(ctx).getString("license_key", "") ?: ""

    fun saveConfig(
        ctx: Context,
        hour: Int,
        minute: Int,
        reminderHour: Int,
        reminderMinute: Int,
        whitelist: String,
        blacklist: String,
        messages: String,
        autoUnlock: Boolean
    ) {
        prefs(ctx).edit()
            .putInt("hour", hour.coerceIn(0, 23))
            .putInt("minute", minute.coerceIn(0, 59))
            .putInt("reminder_hour", reminderHour.coerceIn(0, 23))
            .putInt("reminder_minute", reminderMinute.coerceIn(0, 59))
            .putString("whitelist", whitelist.trim())
            .putString("blacklist", blacklist.trim())
            .putString("messages", messages.trim())
            .putBoolean("auto_unlock", autoUnlock)
            .apply()
    }

    fun getHour(ctx: Context) = prefs(ctx).getInt("hour", 7)
    fun getMinute(ctx: Context) = prefs(ctx).getInt("minute", 30)
    fun getReminderHour(ctx: Context) = prefs(ctx).getInt("reminder_hour", 21)
    fun getReminderMinute(ctx: Context) = prefs(ctx).getInt("reminder_minute", 30)
    fun getWhitelistRaw(ctx: Context) = prefs(ctx).getString("whitelist", "") ?: ""
    fun getBlacklistRaw(ctx: Context) = prefs(ctx).getString("blacklist", "") ?: ""
    fun getMessagesRaw(ctx: Context) = prefs(ctx).getString("messages", "🔥, Giữ chuỗi 🔥, Chuỗi 🔥, Hôm nay 🔥") ?: "🔥"
    fun isAutoUnlockEnabled(ctx: Context) = prefs(ctx).getBoolean("auto_unlock", true)

    fun saveScannedNames(ctx: Context, names: List<String>) {
        prefs(ctx).edit().putString("scanned_names", names.joinToString("||")).apply()
    }

    fun getScannedNames(ctx: Context): List<String> {
        val raw = prefs(ctx).getString("scanned_names", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split("||").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun getWhitelist(ctx: Context): Set<String> =
        getWhitelistRaw(ctx).split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun getBlacklist(ctx: Context): Set<String> =
        getBlacklistRaw(ctx).split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun getMessages(ctx: Context): List<String> =
        getMessagesRaw(ctx).split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("🔥") }

    fun getSentToday(ctx: Context): MutableSet<String> {
        val today = LocalDate.now().toString()
        if (prefs(ctx).getString("log_date", "") != today) {
            return mutableSetOf()
        }
        return prefs(ctx).getStringSet("sent_names", emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    fun markSentToday(ctx: Context, name: String) {
        val today = LocalDate.now().toString()
        val set = getSentToday(ctx)
        set.add(name)
        prefs(ctx).edit()
            .putString("log_date", today)
            .putStringSet("sent_names", set)
            .apply()
    }

    fun clearSentToday(ctx: Context) {
        prefs(ctx).edit().remove("sent_names").apply()
    }
}