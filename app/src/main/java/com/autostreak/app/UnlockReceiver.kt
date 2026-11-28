package com.autostreak.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

class UnlockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_USER_PRESENT) return
        if (!LicenseManager.isActivated(context)) return
        if (!SecurePrefs.isAutoUnlockEnabled(context)) return
        if (StreakAccessibilityService.isRunning) return
        if (StreakAccessibilityService.instance == null) return

        val sentToday = SecurePrefs.getSentToday(context)
        val scanned = SecurePrefs.getScannedNames(context)

        val hasPendingTarget = scanned.isEmpty() || scanned.any { raw ->
            val clean = raw.removeSuffix(" [Có chuỗi]").trim()
            clean !in sentToday && clean !in SecurePrefs.getBlacklist(context)
        }

        if (hasPendingTarget) {
            val pendingResult = goAsync()
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    if (!StreakAccessibilityService.isRunning) {
                        StreakAccessibilityService.instance?.startAutoStreak()
                    }
                } finally {
                    pendingResult.finish()
                }
            }, 2500)
        }
    }
}
