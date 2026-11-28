package com.autostreak.app

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale

object SecurePrefs {
    const val TIER_FREE = 0
    const val TIER_VIP = 1

    private const val KEY_LICENSE_TIER = "license_tier"
    private const val KEY_VIP_EXPIRE_MILLIS = "vip_expire_millis"
    private const val KEY_LAST_SEEN_MILLIS = "last_seen_millis"
    private const val KEY_STREAK_FRIENDS = "streak_friends_json"

    private const val SECRET_SALT = "AUTOSTREAK_SECRET_2026"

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

    fun generateFreeKey(deviceId: String): String {
        val cleanId = deviceId.trim().uppercase()
        val raw = "${cleanId}_FREE_$SECRET_SALT"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        val hex = digest.joinToString("") { "%02X".format(it) }.take(12)
        return "FREE-${hex.substring(0, 4)}-${hex.substring(4, 8)}-${hex.substring(8, 12)}"
    }

    fun parseAndVerifyVipKey(deviceId: String, key: String): Long {
        val cleanId = deviceId.trim().uppercase()
        val parts = key.trim().uppercase().split("-")
        if (parts.size != 3 || parts[0] != "VIP1M") return 0L

        val dateCode = parts[1]
        val sig = parts[2]
        if (dateCode.length != 6 || sig.length != 8) return 0L

        val raw = "${cleanId}_VIP_${dateCode}_$SECRET_SALT"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        val expectedSig = digest.joinToString("") { "%02X".format(it) }.take(8)
        if (sig != expectedSig) return 0L

        return try {
            val sdf = SimpleDateFormat("yyMMdd", Locale.US)
            sdf.isLenient = false
            val date = sdf.parse(dateCode) ?: return 0L
            val cal = Calendar.getInstance().apply {
                time = date
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
            }
            cal.timeInMillis
        } catch (_: Exception) {
            0L
        }
    }

    fun isVipActive(context: Context): Boolean {
        return getVipExpiryMillis(context) > System.currentTimeMillis()
    }

    fun setLicenseTier(context: Context, tier: Int) {
        val normalized = if (tier == TIER_VIP) TIER_VIP else TIER_FREE
        prefs(context).edit().putInt(KEY_LICENSE_TIER, normalized).apply()
    }

    fun getLicenseTier(context: Context): Int {
        val stored = prefs(context).getInt(KEY_LICENSE_TIER, TIER_FREE)
        return if (stored == TIER_VIP) TIER_VIP else TIER_FREE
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

    // --- Danh sách người cần nuôi chuỗi (Thêm / Sửa / Xóa) ---
    fun getStreakFriends(ctx: Context): MutableList<String> {
        val raw = prefs(ctx).getString(KEY_STREAK_FRIENDS, "[]") ?: "[]"
        val list = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val name = arr.optString(i).trim()
                if (name.isNotEmpty()) list.add(name)
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun saveStreakFriends(ctx: Context, friends: List<String>) {
        val arr = JSONArray()
        friends.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { arr.put(it) }
        prefs(ctx).edit().putString(KEY_STREAK_FRIENDS, arr.toString()).apply()
    }

    fun addStreakFriend(ctx: Context, name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty()) return false
        val list = getStreakFriends(ctx)
        if (list.any { it.equals(clean, ignoreCase = true) }) return false
        list.add(clean)
        saveStreakFriends(ctx, list)
        return true
    }

    fun updateStreakFriend(ctx: Context, index: Int, newName: String): Boolean {
        val clean = newName.trim()
        val list = getStreakFriends(ctx)
        if (clean.isEmpty() || index !in list.indices) return false
        list[index] = clean
        saveStreakFriends(ctx, list)
        return true
    }

    fun deleteStreakFriend(ctx: Context, index: Int) {
        val list = getStreakFriends(ctx)
        if (index in list.indices) {
            list.removeAt(index)
            saveStreakFriends(ctx, list)
        }
    }
}