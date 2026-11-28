package com.autostreak.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.Calendar

object StreakScheduler {
    const val ACTION_RUN_STREAK = "com.autostreak.app.ACTION_RUN_STREAK"
    const val ACTION_PRE_MIDNIGHT_REMINDER = "com.autostreak.app.ACTION_PRE_MIDNIGHT_REMINDER"

    private const val REQ_RUN_STREAK = 1001
    private const val REQ_REMINDER = 1002
    private const val CHANNEL_ID = "autostreak_alerts_channel"

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Nhắc nhở & Tự động nuôi chuỗi",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Thông báo khi sắp sang ngày mới và trạng thái chạy chuỗi tự động"
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    fun scheduleAll(context: Context) {
        ensureNotificationChannel(context)
        val runHour = SecurePrefs.getHour(context)
        val runMinute = SecurePrefs.getMinute(context)
        val remHour = SecurePrefs.getReminderHour(context)
        val remMinute = SecurePrefs.getReminderMinute(context)

        scheduleDaily(context, ACTION_RUN_STREAK, REQ_RUN_STREAK, runHour, runMinute)
        scheduleDaily(context, ACTION_PRE_MIDNIGHT_REMINDER, REQ_REMINDER, remHour, remMinute)
    }

    private fun scheduleDaily(
        context: Context,
        action: String,
        requestCode: Int,
        hour: Int,
        minute: Int
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = action
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getBroadcast(context, requestCode, intent, flags)

        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        cal.timeInMillis,
                        pendingIntent
                    )
                    return
                }
            }
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                cal.timeInMillis,
                pendingIntent
            )
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                cal.timeInMillis,
                pendingIntent
            )
        }
    }

    fun showPreMidnightNotification(context: Context) {
        ensureNotificationChannel(context)
        val allFriends = SecurePrefs.getStreakFriends(context)
        val sentToday = SecurePrefs.getSentToday(context)
        val pendingFriends = allFriends.filterNot { name ->
            sentToday.any { it.equals(name, ignoreCase = true) }
        }

        val title = if (pendingFriends.isEmpty()) {
            "Sắp sang ngày mới • Đã hoàn tất chuỗi hôm nay"
        } else {
            "Sắp sang ngày mới • Còn ${pendingFriends.size} người chưa rep chuỗi!"
        }

        val content = if (pendingFriends.isEmpty()) {
            "Tất cả ${allFriends.size} người trong danh sách đã được gửi chuỗi hôm nay."
        } else {
            "Chưa gửi cho: ${pendingFriends.take(5).joinToString(", ")}${if (pendingFriends.size > 5) "..." else ""}"
        }

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context,
            2001,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val runNowIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_RUN_STREAK
        }
        val runNowPi = PendingIntent.getBroadcast(
            context,
            2002,
            runNowIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPi)

        if (pendingFriends.isNotEmpty()) {
            builder.addAction(0, "Chạy rep chuỗi ngay", runNowPi)
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(3001, builder.build())
    }
}