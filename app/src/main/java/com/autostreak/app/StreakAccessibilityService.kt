package com.autostreak.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class StreakAccessibilityService : AccessibilityService() {

    companion object {
        const val TIKTOK_PKG = "com.ss.android.ugc.trill"
        const val ID_CHAT_ROW = "$TIKTOK_PKG:id/w8_"
        const val ID_USER_NAME = "$TIKTOK_PKG:id/user_name"

        private val TIME_REGEX = Regex("""^\d{1,2}:\d{2}$""")
        private val RELATIVE_TIME_REGEX = Regex("""^\d+\s*[mhdwMHDW]$""")

        @Volatile
        var instance: StreakAccessibilityService? = null

        @Volatile
        var isRunning = false

        fun setAccessibilityEnabledIfPermitted(context: Context, enable: Boolean): Boolean {
            return try {
                val serviceName = "${context.packageName}/${StreakAccessibilityService::class.java.canonicalName}"
                val current = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: ""

                val services = current.split(":").filter { it.isNotBlank() }.toMutableSet()
                if (enable) services.add(serviceName) else services.remove(serviceName)

                Settings.Secure.putString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    services.joinToString(":")
                )
                Settings.Secure.putInt(
                    context.contentResolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    if (services.isNotEmpty()) 1 else 0
                )
                true
            } catch (_: SecurityException) {
                false
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var scrollCount = 0
    private var lastVisibleNames = emptyList<String>()
    private var currentTargetName: String? = null
    private var stepState = State.IDLE

    private enum class State {
        IDLE, OPEN_INBOX, SCAN_AND_CLICK, TYPE_AND_SEND, GO_BACK
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        instance = null
        isRunning = false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {
        handler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        isRunning = false
    }

    private fun finishAndAutoDisable() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                disableSelf()
            } catch (_: Exception) {
            }
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoStreak:WakeLock")
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(10 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    fun openTikTokAndScan(onFinished: (List<String>) -> Unit) {
        if (!LicenseManager.isActivated(this)) {
            onFinished(emptyList())
            return
        }
        acquireWakeLock()
        val intent = packageManager.getLaunchIntentForPackage(TIKTOK_PKG) ?: run {
            releaseWakeLock()
            onFinished(emptyList())
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)

        handler.postDelayed({
            val root = rootInActiveWindow
            if (root != null && root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW).isEmpty()) {
                val inboxNode = findByContentDesc(root, "Hộp thư") ?: findByText(root, "Hộp thư")
                inboxNode?.let { clickNode(it) }
            }

            handler.postDelayed({
                val names = scanInboxNames()
                val backIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(backIntent)

                handler.postDelayed({
                    releaseWakeLock()
                    onFinished(names)
                }, 700)
            }, 2000)
        }, 2000)
    }

    fun scanInboxNames(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val result = linkedSetOf<String>()

        val rows = root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW)
        for (row in rows) {
            val name = extractUserName(row)
            if (name != null && isLikelyUserName(name)) {
                val badge = if (hasStreakNumber(row)) "$name [Có chuỗi]" else name
                result.add(badge)
            }
        }

        collectFallbackNames(root, result)

        val cleanList = result.toList()
        if (cleanList.isNotEmpty()) {
            SecurePrefs.saveScannedNames(this, cleanList)
        }
        return cleanList
    }

    private fun collectFallbackNames(node: AccessibilityNodeInfo, out: LinkedHashSet<String>) {
        val cls = node.className?.toString().orEmpty()
        if (cls.contains("EditText") || cls.contains("Button")) {
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                collectFallbackNames(child, out)
            }
            return
        }

        val rawText = node.text?.toString()
        if (!rawText.isNullOrBlank() && !rawText.contains("\n")) {
            val cleaned = rawText.replace("\u200e", "").trim()
            if (isLikelyUserName(cleaned)) {
                out.add(cleaned)
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectFallbackNames(child, out)
        }
    }

    private fun isLikelyUserName(text: String): Boolean {
        if (text.length !in 2..26) return false
        if (text.all { it.isDigit() }) return false
        if (TIME_REGEX.matches(text)) return false
        if (RELATIVE_TIME_REGEX.matches(text)) return false

        val lower = text.lowercase()
        val exactBlocked = setOf(
            "hộp thư", "tin nhắn", "tìm kiếm", "bạn bè", "hồ sơ",
            "khám phá", "trang chủ", "gửi", "hoạt động", "mới",
            "đang hoạt động", "tạo", "cửa hàng", "hôm nay", "hôm qua",
            "ghim", "đã ghim", "bỏ ghim", "xóa", "tắt tiếng"
        )
        if (lower in exactBlocked) return false

        val messageIndicators = listOf(
            "đã gửi", "đã xem", "đã nhận", "tin nhắn mới", "lời nhắn",
            "bắt đầu", "trò chuyện", "video", "hình ảnh", "sticker", "nhãn dán",
            "thu hồi", "đang nhập", "phút trước", "giờ trước", "ngày trước",
            "tuần trước", "tháng trước", "thứ hai", "thứ ba", "thứ tư",
            "thứ năm", "thứ sáu", "thứ bảy", "chủ nhật", "chuỗi", "streak"
        )
        if (messageIndicators.any { lower.contains(it) }) return false
        if (text.any { it in listOf('!', '?', ',', ';', ':', '…', '"', '“', '”') }) return false

        return true
    }

    fun startAutoStreak() {
        if (!LicenseManager.isActivated(this)) return
        if (isRunning) return
        isRunning = true
        acquireWakeLock()
        scrollCount = 0
        lastVisibleNames = emptyList()
        stepState = State.OPEN_INBOX

        val intent = packageManager.getLaunchIntentForPackage(TIKTOK_PKG)
        intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent != null) startActivity(intent)

        handler.postDelayed({ runNextStep() }, 2500)
    }

    private fun runNextStep() {
        if (!isRunning) {
            releaseWakeLock()
            return
        }
        val root = rootInActiveWindow
        if (root == null) {
            handler.postDelayed({ runNextStep() }, 600)
            return
        }

        when (stepState) {
            State.OPEN_INBOX -> {
                val chatRows = root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW)
                if (chatRows.isNotEmpty()) {
                    stepState = State.SCAN_AND_CLICK
                    handler.postDelayed({ runNextStep() }, 2000)
                } else {
                    val inboxNode = findByContentDesc(root, "Hộp thư") ?: findByText(root, "Hộp thư")
                    inboxNode?.let { clickNode(it) }
                    handler.postDelayed({ runNextStep() }, 2000)
                }
            }

            State.SCAN_AND_CLICK -> {
                val rows = root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW)
                val sentToday = SecurePrefs.getSentToday(this)
                val whitelist = SecurePrefs.getWhitelist(this)
                val blacklist = SecurePrefs.getBlacklist(this)

                val visibleNames = mutableListOf<String>()
                var targetNode: AccessibilityNodeInfo? = null
                var targetName: String? = null

                for (row in rows) {
                    val name = extractUserName(row) ?: continue
                    visibleNames.add(name)
                    if (targetNode != null) continue
                    if (name in sentToday || name in blacklist) continue

                    val hasStreak = hasStreakNumber(row)
                    if (hasStreak || name in whitelist) {
                        targetNode = row
                        targetName = name
                    }
                }

                if (targetNode == null) {
                    val fallbackCandidates = linkedSetOf<String>()
                    collectFallbackNames(root, fallbackCandidates)
                    for (candidate in fallbackCandidates) {
                        if (candidate in sentToday || candidate in blacklist) continue
                        if (candidate in whitelist) {
                            val node = findByText(root, candidate)
                            if (node != null) {
                                targetNode = node
                                targetName = candidate
                                break
                            }
                        }
                    }
                }

                if (targetNode != null && targetName != null) {
                    currentTargetName = targetName
                    clickNode(targetNode)
                    stepState = State.TYPE_AND_SEND
                    handler.postDelayed({ runNextStep() }, 1000)
                } else {
                    if (visibleNames == lastVisibleNames || scrollCount >= 10) {
                        isRunning = false
                        stepState = State.IDLE
                        releaseWakeLock()
                        finishAndAutoDisable()
                    } else {
                        lastVisibleNames = visibleNames
                        scrollCount++
                        swipeUp()
                        handler.postDelayed({ runNextStep() }, 900)
                    }
                }
            }

            State.TYPE_AND_SEND -> {
                val editBox = findByClassName(root, "android.widget.EditText")
                if (editBox != null) {
                    val msg = SecurePrefs.getMessages(this).random()
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, msg)
                    }
                    editBox.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

                    handler.postDelayed({
                        val freshRoot = rootInActiveWindow
                        val sendBtn = freshRoot?.let { findByContentDesc(it, "Gửi") ?: findByText(it, "Gửi") }
                        if (sendBtn != null) {
                            clickNode(sendBtn)
                            currentTargetName?.let { SecurePrefs.markSentToday(this, it) }
                        }
                        val randomDelay = (2500L..5000L).random()
                        stepState = State.GO_BACK
                        handler.postDelayed({ runNextStep() }, randomDelay)
                    }, 400)
                } else {
                    stepState = State.GO_BACK
                    handler.postDelayed({ runNextStep() }, 400)
                }
            }

            State.GO_BACK -> {
                if (root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW).isNotEmpty()) {
                    stepState = State.SCAN_AND_CLICK
                    handler.postDelayed({ runNextStep() }, 400)
                } else {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    handler.postDelayed({ runNextStep() }, 600)
                }
            }

            State.IDLE -> {
                isRunning = false
                releaseWakeLock()
                finishAndAutoDisable()
            }
        }
    }

    private fun extractUserName(row: AccessibilityNodeInfo): String? {
        val nodes = row.findAccessibilityNodeInfosByViewId(ID_USER_NAME)
        val raw = nodes.firstOrNull()?.text?.toString() ?: return null
        return raw.replace("\u200e", "").trim().ifEmpty { null }
    }

    private fun hasStreakNumber(node: AccessibilityNodeInfo): Boolean {
        val rid = node.viewIdResourceName
        val txt = node.text?.toString()?.trim()
        if (rid.isNullOrEmpty() && !txt.isNullOrEmpty() && txt.all { it.isDigit() }) {
            return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (hasStreakNumber(child)) return true
        }
        return false
    }

    private fun findByContentDesc(node: AccessibilityNodeInfo, desc: String): AccessibilityNodeInfo? {
        if (node.contentDescription?.toString() == desc) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findByContentDesc(child, desc)?.let { return it }
        }
        return null
    }

    private fun findByText(node: AccessibilityNodeInfo, targetText: String): AccessibilityNodeInfo? {
        if (node.text?.toString()?.trim() == targetText) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findByText(child, targetText)?.let { return it }
        }
        return null
    }

    private fun findByClassName(node: AccessibilityNodeInfo, cls: String): AccessibilityNodeInfo? {
        if (node.className?.toString() == cls) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findByClassName(child, cls)?.let { return it }
        }
        return null
    }

    private fun clickNode(node: AccessibilityNodeInfo) {
        if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.isEmpty) return
            val cx = rect.exactCenterX().coerceAtLeast(0f)
            val cy = rect.exactCenterY().coerceAtLeast(0f)
            val path = Path().apply { moveTo(cx, cy) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
                .build()
            dispatchGesture(gesture, null, null)
        }
    }

    private fun swipeUp() {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val path = Path().apply {
            moveTo(x, metrics.heightPixels * 0.78f)
            lineTo(x, metrics.heightPixels * 0.25f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 280))
            .build()
        dispatchGesture(gesture, null, null)
    }
}