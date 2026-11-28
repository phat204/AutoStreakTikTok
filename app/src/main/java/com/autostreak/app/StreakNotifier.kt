package com.autostreak.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

object StreakNotifier {
    private const val CHANNEL_ID = "autostreak_evening_reminder"
    private const val NOTIF_ID = 2002

    fun notifyPendingStreaks(context: Context, pendingCount: Int) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Nhắc giữ chuỗi cuối ngày",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Thông báo khi vẫn còn cuộc trò chuyện chưa rep chuỗi trước khi hết ngày"
        }
        manager.createNotificationChannel(channel)

        val runIntent = Intent(context, ReminderActionReceiver::class.java).apply {
            action = ReminderActionReceiver.ACTION_RUN_STREAK_NOW
        }
        val runPendingIntent = PendingIntent.getBroadcast(
            context,
            NOTIF_ID + 1,
            runIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openAppIntent = Intent(context, ReminderActionReceiver::class.java).apply {
            action = ReminderActionReceiver.ACTION_OPEN_APP
        }
        val openAppPendingIntent = PendingIntent.getBroadcast(
            context,
            NOTIF_ID + 2,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (pendingCount > 0) {
            "Còn $pendingCount người chưa rep chuỗi hôm nay. Chạm để tự chạy giữ chuỗi ngay."
        } else {
            "Hôm nay còn chuỗi chưa gửi. Chạm để tự chạy giữ chuỗi ngay."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("AUTO STREAK PRO — Nhắc chuỗi cuối ngày")
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(runPendingIntent)
            .addAction(0, "Mở app", openAppPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        manager.notify(NOTIF_ID, notification)
    }
}
