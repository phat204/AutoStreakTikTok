package com.autostreak.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import java.util.Calendar

class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action

        // Luôn đặt lại lịch cho ngày hôm sau
        scheduleDaily(context, SecurePrefs.getHour(context), SecurePrefs.getMinute(context))
        schedulePreMidnightReminder(
            context,
            SecurePrefs.getReminderHour(context),
            SecurePrefs.getReminderMinute(context)
        )

        if (action == ACTION_PRE_MIDNIGHT_REMINDER) {
            showPreMidnightNotification(context)
            return
        }

        // Đồng bộ trạng thái gói FREE / VIP ngầm trước khi chạy chuỗi
        if (SecurePrefs.isVipActive(context)) {
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_VIP)
        } else {
            SecurePrefs.setLicenseTier(context, SecurePrefs.TIER_FREE)
        }

        val pendingResult = goAsync()
        val wakeLock = acquireAlarmWakeLock(context)

        val enabledByPermission =
            StreakAccessibilityService.setAccessibilityEnabledIfPermitted(context, true)

        val handler = Handler(Looper.getMainLooper())
        var attempts = 0

        fun cleanupAndFinish() {
            releaseAlarmWakeLock(wakeLock)
            try {
                pendingResult.finish()
            } catch (_: Exception) {
            }
        }

        fun tryStartStreakService() {
            val existingService = StreakAccessibilityService.instance
            if (existingService != null) {
                existingService.startAutoStreak()
                handler.postDelayed({ cleanupAndFinish() }, 2500L)
                return
            }

            attempts++
            if (attempts <= 8) {
                handler.postDelayed({ tryStartStreakService() }, 700L)
            } else {
                // Nếu chưa tự bật được do thiếu WRITE_SECURE_SETTINGS, mở app để người dùng/app xử lý
                if (!enabledByPermission) {
                    val openApp = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    try {
                        context.startActivity(openApp)
                    } catch (_: Exception) {
                    }
                }
                cleanupAndFinish()
            }
        }

        handler.postDelayed({ tryStartStreakService() }, 800L)
    }

    private fun acquireAlarmWakeLock(context: Context): PowerManager.WakeLock? {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoStreak:AlarmWakeLock").apply {
                acquire(60 * 1000L)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun releaseAlarmWakeLock(wakeLock: PowerManager.WakeLock?) {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock.release()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val ACTION_RUN_STREAK = "com.autostreak.app.ACTION_RUN_STREAK"
        const val ACTION_PRE_MIDNIGHT_REMINDER = "com.autostreak.app.ACTION_PRE_MIDNIGHT_REMINDER"

        private const val REQ_RUN_STREAK = 1001
        private const val REQ_PRE_MIDNIGHT_REMINDER = 1002
        private const val CHANNEL_ID = "autostreak_reminder_channel"
        private const val NOTIFICATION_ID = 2001

        fun scheduleDaily(context: Context, hour: Int, minute: Int) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_RUN_STREAK
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                REQ_RUN_STREAK,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
            }
        }

        fun schedulePreMidnightReminder(context: Context, hour: Int, minute: Int) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_PRE_MIDNIGHT_REMINDER
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                REQ_PRE_MIDNIGHT_REMINDER,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
            }
        }

        fun showPreMidnightNotification(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Nhắc sắp sang ngày mới",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Thông báo những người chưa rep chuỗi trước khi sang ngày mới"
                }
                nm.createNotificationChannel(channel)
            }

            val allFriends = SecurePrefs.getStreakFriends(context)
            val sentToday = SecurePrefs.getSentToday(context)
            val pending = allFriends.filterNot { name ->
                sentToday.any { it.equals(name, ignoreCase = true) }
            }

            val title = if (pending.isEmpty()) {
                "Sắp sang ngày mới • Đã đủ chuỗi hôm nay"
            } else {
                "Sắp sang ngày mới • Còn ${pending.size} người chưa rep chuỗi"
            }

            val detail = if (pending.isEmpty()) {
                "Tất cả ${allFriends.size} người trong danh sách đã được gửi chuỗi."
            } else {
                "Chưa gửi: ${pending.take(5).joinToString(", ")}${if (pending.size > 5) "..." else ""}"
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                2001,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .build()

            nm.notify(NOTIFICATION_ID, notif)
        }
    }
}