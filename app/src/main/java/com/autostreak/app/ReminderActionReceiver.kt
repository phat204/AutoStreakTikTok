package com.autostreak.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

class ReminderActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_OPEN_APP -> openMainActivity(context)
            ACTION_RUN_STREAK_NOW -> {
                if (!LicenseManager.isActivated(context)) {
                    Toast.makeText(context, "Chưa kích hoạt bản quyền, hãy mở app để nhập Key.", Toast.LENGTH_LONG).show()
                    openMainActivity(context)
                    return
                }

                val service = StreakAccessibilityService.instance
                if (service == null) {
                    Toast.makeText(context, "Hãy bật quyền Trợ năng trước khi chạy tự động.", Toast.LENGTH_LONG).show()
                    openMainActivity(context)
                    return
                }

                if (!StreakAccessibilityService.isRunning) {
                    service.startAutoStreak()
                }
            }
        }
    }

    private fun openMainActivity(context: Context) {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        context.startActivity(openIntent)
    }

    companion object {
        const val ACTION_RUN_STREAK_NOW = "com.autostreak.app.ACTION_RUN_STREAK_NOW"
        const val ACTION_OPEN_APP = "com.autostreak.app.ACTION_OPEN_APP"
    }
}
