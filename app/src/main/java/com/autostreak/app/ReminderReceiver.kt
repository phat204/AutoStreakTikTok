package com.autostreak.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        scheduleDailyReminder(
            context,
            SecurePrefs.getReminderHour(context),
            SecurePrefs.getReminderMinute(context)
        )

        if (!LicenseManager.isActivated(context)) return

        val sentToday = SecurePrefs.getSentToday(context)
        val blacklist = SecurePrefs.getBlacklist(context)
        val scanned = SecurePrefs.getScannedNames(context)
        val whitelist = SecurePrefs.getWhitelist(context)

        val candidates = (scanned.map { it.removeSuffix(" [Có chuỗi]").trim() } + whitelist)
            .filter { it.isNotBlank() && it !in blacklist }
            .distinct()

        val pendingCount = if (candidates.isNotEmpty()) {
            candidates.count { it !in sentToday }
        } else {
            if (sentToday.isEmpty()) 1 else 0
        }

        if (pendingCount > 0) {
            StreakNotifier.notifyPendingStreaks(context, pendingCount)
        }
    }

    companion object {
        fun scheduleDailyReminder(context: Context, hour: Int, minute: Int) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, ReminderReceiver::class.java)
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                1002,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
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
    }
}
