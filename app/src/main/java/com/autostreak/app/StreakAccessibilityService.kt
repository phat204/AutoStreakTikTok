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
        const val TIKTOK_MUSICALY_PKG = "com.zhiliaoapp.musically"
        const val ID_CHAT_ROW = "$TIKTOK_PKG:id/w8_"
        const val ID_USER_NAME = "$TIKTOK_PKG:id/user_name"

        private val TIME_REGEX = Regex("""^\d{1,2}:\d{2}$""")
        private val RELATIVE_TIME_REGEX = Regex("""^\d+\s*[mhdwMHDW]$""")

        private val INBOX_LABELS = listOf("Hộp thư", "Inbox", "Tin nhắn", "Messages")
        private val SEND_LABELS = listOf("Gửi", "Send")

        @Volatile
        var instance: StreakAccessibilityService? = null

        @Volatile
        var isRunning = false

        @Volatile
        var isScanning = false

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
        isScanning = false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        handler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        isRunning = false
        isScanning = false
    }

    private fun resolveTikTokPackage(): String? {
        if (packageManager.getLaunchIntentForPackage(TIKTOK_PKG) != null) return TIKTOK_PKG
        if (packageManager.getLaunchIntentForPackage(TIKTOK_MUSICALY_PKG) != null) return TIKTOK_MUSICALY_PKG
        return null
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
        if (isScanning) return
        isScanning = true
        acquireWakeLock()

        val pkg = resolveTikTokPackage()
        val intent = pkg?.let { packageManager.getLaunchIntentForPackage(it) } ?: run {
            isScanning = false
            releaseWakeLock()
            onFinished(emptyList())
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)

        handler.postDelayed({
            tryOpenInboxTab()
            handler.postDelayed({
                val names = scanInboxNamesWithScroll(maxSwipes = 4)
                val backIntent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(backIntent)

                handler.postDelayed({
                    isScanning = false
                    releaseWakeLock()
                    onFinished(names)
                }, 700L)
            }, 2200L)
        }, 2200L)
    }

    private fun tryOpenInboxTab(): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW).isNotEmpty()) {
            return true
        }
        for (label in INBOX_LABELS) {
            val node = findByContentDescContains(root, label) ?: findByTextContains(root, label)
            if (node != null) {
                clickClickableAncestorOrSelf(node)
                return true
            }
        }
        return false
    }

    private fun scanInboxNamesWithScroll(maxSwipes: Int): List<String> {
        val collected = linkedSetOf<String>()
        var previousSnapshot = emptyList<String>()

        for (step in 0..maxSwipes) {
            val currentBatch = collectCurrentScreenNames()
            collected.addAll(currentBatch)

            if (step == maxSwipes || currentBatch == previousSnapshot) {
                break
            }
            previousSnapshot = currentBatch
            swipeUp()
            Thread.sleep(900L)
        }

        val finalList = collected.toList()
        if (finalList.isNotEmpty()) {
            SecurePrefs.saveScannedNames(this, finalList)
            val currentFriends = SecurePrefs.getStreakFriends(this)
            var added = false
            for (rawEntry in finalList) {
                val cleanName = rawEntry.removeSuffix(" [Có chuỗi]").trim()
                if (cleanName.isNotEmpty() && currentFriends.none { it.equals(cleanName, ignoreCase = true) }) {
                    currentFriends.add(cleanName)
                    added = true
                }
            }
            if (added) {
                SecurePrefs.saveStreakFriends(this, currentFriends)
            }
        }
        return finalList
    }

    private fun collectCurrentScreenNames(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val result = linkedSetOf<String>()

        val rows = root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW)
        for (row in rows) {
            val name = extractUserName(row)
            if (name != null && isLikelyUserName(name)) {
                val entry = if (hasStreakNumber(row)) "$name [Có chuỗi]" else name
                result.add(entry)
            }
        }

        collectFallbackNames(root, result)
        return result.toList()
    }

    fun scanInboxNames(): List<String> {
        val list = collectCurrentScreenNames()
        if (list.isNotEmpty()) {
            SecurePrefs.saveScannedNames(this, list)
        }
        return list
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
        if (text.length !in 2..30) return false
        if (text.all { it.isDigit() }) return false
        if (TIME_REGEX.matches(text)) return false
        if (RELATIVE_TIME_REGEX.matches(text)) return false

        val lower = text.lowercase()
        val exactBlocked = setOf(
            "hộp thư", "inbox", "tin nhắn", "messages", "tìm kiếm", "search",
            "bạn bè", "friends", "hồ sơ", "profile", "khám phá", "explore",
            "trang chủ", "home", "gửi", "send", "hoạt động", "activity",
            "mới", "đang hoạt động", "tạo", "cửa hàng", "hôm nay", "hôm qua",
            "ghim", "đã ghim", "bỏ ghim", "xóa", "tắt tiếng"
        )
        if (lower in exactBlocked) return false

        val messageIndicators = listOf(
            "đã gửi", "đã xem", "đã nhận", "tin nhắn mới", "lời nhắn",
            "bắt đầu", "trò chuyện", "video", "hình ảnh", "sticker", "nhãn dán",
            "thu hồi", "đang nhập", "phút trước", "giờ trước", "ngày trước",
            "tuần trước", "tháng trước", "thứ hai", "thứ ba", "thứ tư",
            "thứ năm", "thứ sáu", "thứ bảy", "chủ nhật", "chuỗi", "streak",
            "sent a message", "seen", "ago"
        )
        if (messageIndicators.any { lower.contains(it) }) return false
        if (text.any { it in listOf('!', '?', ',', ';', ':', '…', '"', '“', '”') }) return false

        return true
    }

    fun startAutoStreak() {
        if (isRunning) return
        isRunning = true
        acquireWakeLock()
        scrollCount = 0
        lastVisibleNames = emptyList()
        stepState = State.OPEN_INBOX

        val pkg = resolveTikTokPackage()
        val intent = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent != null) startActivity(intent)

        handler.postDelayed({ runNextStep() }, 2500L)
    }

    private fun runNextStep() {
        if (!isRunning) {
            releaseWakeLock()
            return
        }
        val root = rootInActiveWindow
        if (root == null) {
            handler.postDelayed({ runNextStep() }, 600L)
            return
        }

        when (stepState) {
            State.OPEN_INBOX -> {
                val chatRows = root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW)
                if (chatRows.isNotEmpty()) {
                    stepState = State.SCAN_AND_CLICK
                    handler.postDelayed({ runNextStep() }, 1500L)
                } else {
                    tryOpenInboxTab()
                    handler.postDelayed({ runNextStep() }, 2000L)
                }
            }

            State.SCAN_AND_CLICK -> {
                val rows = root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW)
                val sentToday = SecurePrefs.getSentToday(this)
                val whitelist = SecurePrefs.getWhitelist(this)
                val blacklist = SecurePrefs.getBlacklist(this)
                val streakFriends = SecurePrefs.getStreakFriends(this)
                    .map { it.removeSuffix(" [Có chuỗi]").trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()

                val targetPool = whitelist + streakFriends
                val visibleNames = mutableListOf<String>()
                var targetNode: AccessibilityNodeInfo? = null
                var targetName: String? = null

                for (row in rows) {
                    val name = extractUserName(row) ?: continue
                    visibleNames.add(name)
                    if (targetNode != null) continue
                    if (name in sentToday || name in blacklist) continue

                    val hasStreak = hasStreakNumber(row)
                    val isMatchedTarget = targetPool.any { it.equals(name, ignoreCase = true) }
                    if (hasStreak || isMatchedTarget || (targetPool.isEmpty() && isLikelyUserName(name))) {
                        targetNode = row
                        targetName = name
                    }
                }

                if (targetNode == null) {
                    val fallbackCandidates = linkedSetOf<String>()
                    collectFallbackNames(root, fallbackCandidates)
                    for (candidate in fallbackCandidates) {
                        if (candidate in sentToday || candidate in blacklist) continue
                        val isMatchedTarget = targetPool.any { it.equals(candidate, ignoreCase = true) }
                        if (isMatchedTarget) {
                            val node = findByTextContains(root, candidate)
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
                    clickClickableAncestorOrSelf(targetNode)
                    stepState = State.TYPE_AND_SEND
                    handler.postDelayed({ runNextStep() }, 1200L)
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
                        handler.postDelayed({ runNextStep() }, 950L)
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
                        val sendBtn = freshRoot?.let { r ->
                            SEND_LABELS.firstNotNullOfOrNull { label ->
                                findByContentDescContains(r, label) ?: findByTextContains(r, label)
                            }
                        }
                        if (sendBtn != null) {
                            clickClickableAncestorOrSelf(sendBtn)
                            currentTargetName?.let { SecurePrefs.markSentToday(this, it) }
                        }
                        val randomDelay = (2500L..4500L).random()
                        stepState = State.GO_BACK
                        handler.postDelayed({ runNextStep() }, randomDelay)
                    }, 450L)
                } else {
                    stepState = State.GO_BACK
                    handler.postDelayed({ runNextStep() }, 450L)
                }
            }

            State.GO_BACK -> {
                if (root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW).isNotEmpty()) {
                    stepState = State.SCAN_AND_CLICK
                    handler.postDelayed({ runNextStep() }, 450L)
                } else {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    handler.postDelayed({ runNextStep() }, 650L)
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

    private fun findByContentDescContains(node: AccessibilityNodeInfo, desc: String): AccessibilityNodeInfo? {
        val currentDesc = node.contentDescription?.toString()
        if (!currentDesc.isNullOrBlank() && currentDesc.contains(desc, ignoreCase = true)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findByContentDescContains(child, desc)?.let { return it }
        }
        return null
    }

    private fun findByTextContains(node: AccessibilityNodeInfo, targetText: String): AccessibilityNodeInfo? {
        val currentText = node.text?.toString()?.trim()
        if (!currentText.isNullOrBlank() && currentText.contains(targetText, ignoreCase = true)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findByTextContains(child, targetText)?.let { return it }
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

    private fun clickClickableAncestorOrSelf(node: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) {
            target = target.parent
        }
        clickNode(target ?: node)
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