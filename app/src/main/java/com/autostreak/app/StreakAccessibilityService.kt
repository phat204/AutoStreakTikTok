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

        private val TIME_HH_MM_REGEX = Regex("""^\d{1,2}:\d{2}$""")
        private val WITHIN_24H_SHORT_REGEX = Regex(
            """^([1-9]|[1-5]\d)\s*(m|phút)|^([1-9]|1\d|2[0-3])\s*(h|giờ)(\s*trước)?$""",
            RegexOption.IGNORE_CASE
        )
        private val OVER_24H_SHORT_REGEX = Regex(
            """^(\d+\s*(d|w|ngày|tuần|tháng|năm)(\s*trước)?|2[4-9]\s*(h|giờ)(\s*trước)?|\d{1,2}[/-]\d{1,2}([/-]\d{2,4})?)$""",
            RegexOption.IGNORE_CASE
        )
        private val STREAK_NUMBER_REGEX = Regex(
            """^[·•\s]*(\d{1,4})(\s*(ngày|days?))?$""",
            RegexOption.IGNORE_CASE
        )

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

    private var inboxSeekAttempts = 0
    private val maxInboxSeekAttempts = 6

    private var scrollCount = 0
    private var consecutiveOver24h = 0
    private var lastVisibleNames = emptyList<String>()
    private var currentTargetName: String? = null
    private var stepState = State.IDLE

    private enum class State {
        IDLE, SCAN_AND_CLICK, TYPE_AND_SEND, GO_BACK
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

    private fun returnToAppAndAutoDisable(statusSummary: String? = null) {
        isRunning = false
        isScanning = false
        stepState = State.IDLE
        releaseWakeLock()

        val backIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            if (statusSummary != null) {
                putExtra("EXTRA_RUN_SUMMARY", statusSummary)
            }
        }
        try {
            startActivity(backIntent)
        } catch (_: Exception) {
        }

        handler.postDelayed({
            setAccessibilityEnabledIfPermitted(this, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    disableSelf()
                } catch (_: Exception) {
                }
            }
        }, 450L)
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

    private fun ensureOnInboxScreen(
        onReady: () -> Unit,
        onFailed: () -> Unit
    ) {
        if (!isRunning && !isScanning) {
            onFailed()
            return
        }

        if (clickInboxTab()) {
            handler.postDelayed({
                clickInboxTab()
                handler.postDelayed({ onReady() }, 850L)
            }, 750L)
            return
        }

        if (inboxSeekAttempts >= maxInboxSeekAttempts) {
            onFailed()
            return
        }

        inboxSeekAttempts++
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({
            ensureOnInboxScreen(onReady, onFailed)
        }, 650L)
    }

    fun openTikTokAndScan(onFinished: (List<String>) -> Unit) {
        if (isScanning || isRunning) return
        isScanning = true
        inboxSeekAttempts = 0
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
            ensureOnInboxScreen(
                onReady = {
                    val names = fastScanStreakNamesUnder24h(maxSwipes = 40)
                    onFinished(names)
                    returnToAppAndAutoDisable(
                        "Quét nhanh xong: tìm thấy ${names.size} người có chuỗi (trong 24h)."
                    )
                },
                onFailed = {
                    onFinished(emptyList())
                    returnToAppAndAutoDisable(
                        "Không tìm thấy nút Hộp thư sau khi thoát màn hình hiện tại."
                    )
                }
            )
        }, 1600L)
    }

    private fun clickInboxTab(): Boolean {
        val root = rootInActiveWindow ?: return false
        val metrics = resources.displayMetrics
        val bottomBarTopY = (metrics.heightPixels * 0.85f).toInt()

        for (label in INBOX_LABELS) {
            val candidates = findAllByDescOrText(root, label)
            val bottomNode = candidates.firstOrNull { node ->
                val rect = Rect()
                node.getBoundsInScreen(rect)
                rect.centerY() >= bottomBarTopY
            } ?: candidates.firstOrNull()

            if (bottomNode != null) {
                clickClickableAncestorOrSelf(bottomNode)
                return true
            }
        }
        return false
    }

    private fun fastScanStreakNamesUnder24h(maxSwipes: Int): List<String> {
        val streakOnlyNames = linkedSetOf<String>()
        var previousRowSnapshot = emptyList<String>()
        var over24hStreak = 0

        for (step in 0..maxSwipes) {
            val root = rootInActiveWindow ?: break
            val rows = getChatRows(root)
            val currentRowSnapshot = mutableListOf<String>()
            var hitOver24h = false

            for (row in rows) {
                val name = extractUserNameFromRow(row) ?: continue
                currentRowSnapshot.add(name)

                if (isRowOver24Hours(row)) {
                    over24hStreak++
                    if (over24hStreak >= 3) {
                        hitOver24h = true
                        break
                    }
                    continue
                } else {
                    over24hStreak = 0
                }

                if (hasStreakBadge(row)) {
                    streakOnlyNames.add(name)
                }
            }

            if (hitOver24h) break
            if (step == maxSwipes || (currentRowSnapshot.isNotEmpty() && currentRowSnapshot == previousRowSnapshot)) {
                break
            }

            previousRowSnapshot = currentRowSnapshot
            swipeUpSmooth()
            Thread.sleep(850L)
        }

        val finalList = streakOnlyNames.toList()
        SecurePrefs.saveScannedNames(this, finalList)
        val currentFriends = SecurePrefs.getStreakFriends(this)
        var added = false
        for (name in finalList) {
            if (currentFriends.none { it.equals(name, ignoreCase = true) }) {
                currentFriends.add(name)
                added = true
            }
        }
        if (added) {
            SecurePrefs.saveStreakFriends(this, currentFriends)
        }
        return finalList
    }

    private fun isRowOver24Hours(row: AccessibilityNodeInfo): Boolean {
        var over24h = false

        fun inspect(node: AccessibilityNodeInfo?) {
            if (node == null || over24h) return
            val rid = node.viewIdResourceName.orEmpty()
            if (rid != ID_USER_NAME) {
                val raw = node.text?.toString()?.replace("\u200e", "")?.trim().orEmpty()
                if (raw.isNotEmpty() && isOver24hTimestamp(raw)) {
                    over24h = true
                    return
                }
            }
            for (i in 0 until node.childCount) {
                inspect(node.getChild(i))
            }
        }

        inspect(row)
        return over24h
    }

    private fun isOver24hTimestamp(rawText: String): Boolean {
        val cleaned = rawText.trimStart('·', '•', '-', ' ').trim()
        if (cleaned.isEmpty()) return false

        if (TIME_HH_MM_REGEX.matches(cleaned) || WITHIN_24H_SHORT_REGEX.matches(cleaned)) {
            return false
        }

        val lower = cleaned.lowercase()
        if (lower == "hôm qua" || lower == "yesterday") return true
        if (OVER_24H_SHORT_REGEX.matches(cleaned)) return true

        val dayKeywords = listOf(
            "ngày trước", "tuần trước", "tháng trước", "năm trước",
            "days ago", "day ago", "weeks ago", "week ago", "months ago",
            "thứ hai", "thứ ba", "thứ tư", "thứ năm", "thứ sáu", "thứ bảy", "chủ nhật",
            "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"
        )
        return dayKeywords.any { lower == it || lower.endsWith(it) }
    }

    private fun getChatRows(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val byId = root.findAccessibilityNodeInfosByViewId(ID_CHAT_ROW)
        if (!byId.isNullOrEmpty()) return byId

        val metrics = resources.displayMetrics
        val minTop = (metrics.heightPixels * 0.16f).toInt()
        val maxBottom = (metrics.heightPixels * 0.88f).toInt()
        val fallbackRows = mutableListOf<AccessibilityNodeInfo>()

        fun findClickableRows(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isClickable && node.childCount >= 2) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() >= metrics.widthPixels * 0.75 &&
                    rect.height() in 110..320 &&
                    rect.top >= minTop &&
                    rect.bottom <= maxBottom
                ) {
                    fallbackRows.add(node)
                    return
                }
            }
            for (i in 0 until node.childCount) {
                findClickableRows(node.getChild(i))
            }
        }

        findClickableRows(root)
        return fallbackRows
    }

    private fun extractUserNameFromRow(row: AccessibilityNodeInfo): String? {
        val byId = row.findAccessibilityNodeInfosByViewId(ID_USER_NAME)
        val idText = byId.firstOrNull()?.text?.toString()?.replace("\u200e", "")?.trim()
        if (!idText.isNullOrEmpty() && isLikelyUserName(idText)) {
            return idText
        }

        val textCandidates = mutableListOf<Pair<Int, String>>()
        fun collectTexts(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val cls = node.className?.toString().orEmpty()
            val txt = node.text?.toString()?.replace("\u200e", "")?.trim().orEmpty()
            if (cls == "android.widget.TextView" && txt.isNotEmpty() && !txt.contains("\n")) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                textCandidates.add(rect.top to txt)
            }
            for (i in 0 until node.childCount) {
                collectTexts(node.getChild(i))
            }
        }

        collectTexts(row)
        val sorted = textCandidates.sortedBy { it.first }
        for ((_, candidate) in sorted) {
            if (isLikelyUserName(candidate)) {
                return candidate
            }
        }
        return null
    }

    private fun isLikelyUserName(text: String): Boolean {
        if (text.length !in 2..30) return false
        if (text.all { it.isDigit() }) return false
        if (TIME_HH_MM_REGEX.matches(text)) return false
        if (WITHIN_24H_SHORT_REGEX.matches(text) || OVER_24H_SHORT_REGEX.matches(text)) return false

        val lower = text.lowercase()
        val exactBlocked = setOf(
            "hộp thư", "inbox", "tin nhắn", "messages", "tìm kiếm", "search",
            "bạn bè", "friends", "hồ sơ", "profile", "khám phá", "explore",
            "trang chủ", "home", "gửi", "send", "hoạt động", "activity",
            "mới", "đang hoạt động", "active now", "tạo", "cửa hàng",
            "hôm nay", "hôm qua", "today", "yesterday",
            "ghim", "đã ghim", "bỏ ghim", "xóa", "tắt tiếng",
            "hoạt động mới", "người theo dõi mới", "tin nhắn từ người lạ"
        )
        if (lower in exactBlocked) return false

        val messageIndicators = listOf(
            "bạn:", "you:", "đã gửi", "đã xem", "đã nhận", "tin nhắn mới", "lời nhắn",
            "bắt đầu", "trò chuyện", "video", "hình ảnh", "ảnh", "sticker", "nhãn dán",
            "thu hồi", "đang nhập", "phút trước", "giờ trước", "ngày trước",
            "tuần trước", "tháng trước", "thứ hai", "thứ ba", "thứ tư",
            "thứ năm", "thứ sáu", "thứ bảy", "chủ nhật", "chuỗi", "streak",
            "sent a message", "sent a video", "seen", "ago", "replied", "reacted",
            "đã bày tỏ", "đã trả lời", "đã chia sẻ"
        )
        if (messageIndicators.any { lower.contains(it) }) return false
        if (text.any { it in listOf('!', '?', ',', ';', ':', '…', '"', '“', '”') }) return false

        return true
    }

    fun startAutoStreak() {
        if (isRunning || isScanning) return
        isRunning = true
        inboxSeekAttempts = 0
        scrollCount = 0
        consecutiveOver24h = 0
        lastVisibleNames = emptyList()
        stepState = State.SCAN_AND_CLICK
        acquireWakeLock()

        val pkg = resolveTikTokPackage()
        val intent = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent != null) {
            startActivity(intent)
        } else {
            returnToAppAndAutoDisable("Không tìm thấy ứng dụng TikTok trên máy.")
            return
        }

        handler.postDelayed({
            ensureOnInboxScreen(
                onReady = { runNextStep() },
                onFailed = {
                    returnToAppAndAutoDisable(
                        "Không tìm thấy nút Hộp thư sau khi thoát màn hình hiện tại."
                    )
                }
            )
        }, 1600L)
    }

    private fun runNextStep() {
        if (!isRunning) {
            releaseWakeLock()
            return
        }
        val root = rootInActiveWindow
        if (root == null) {
            handler.postDelayed({ runNextStep() }, 450L)
            return
        }

        when (stepState) {
            State.SCAN_AND_CLICK -> {
                val rows = getChatRows(root)
                val sentToday = SecurePrefs.getSentToday(this)
                val blacklist = SecurePrefs.getBlacklist(this)

                val visibleNames = mutableListOf<String>()
                var targetNode: AccessibilityNodeInfo? = null
                var targetName: String? = null
                var hitOver24h = false

                for (row in rows) {
                    val name = extractUserNameFromRow(row) ?: continue
                    visibleNames.add(name)

                    if (isRowOver24Hours(row)) {
                        consecutiveOver24h++
                        if (consecutiveOver24h >= 3) {
                            hitOver24h = true
                            break
                        }
                        continue
                    } else {
                        consecutiveOver24h = 0
                    }

                    if (targetNode != null) continue
                    if (name in sentToday || name in blacklist) continue

                    if (hasStreakBadge(row)) {
                        targetNode = row
                        targetName = name
                    }
                }

                if (targetNode != null && targetName != null) {
                    currentTargetName = targetName
                    clickClickableAncestorOrSelf(targetNode)
                    stepState = State.TYPE_AND_SEND
                    handler.postDelayed({ runNextStep() }, 950L)
                } else if (
                    hitOver24h ||
                    (visibleNames.isNotEmpty() && visibleNames == lastVisibleNames) ||
                    scrollCount >= 40
                ) {
                    val totalSent = SecurePrefs.getSentToday(this).size
                    returnToAppAndAutoDisable(
                        "Hoàn tất chạy chuỗi (trong 24h)! Đã gửi hôm nay: $totalSent người."
                    )
                } else {
                    lastVisibleNames = visibleNames
                    scrollCount++
                    swipeUpSmooth()
                    handler.postDelayed({ runNextStep() }, 950L)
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
                        val randomDelay = (1400L..2300L).random()
                        stepState = State.GO_BACK
                        handler.postDelayed({ runNextStep() }, randomDelay)
                    }, 350L)
                } else {
                    stepState = State.GO_BACK
                    handler.postDelayed({ runNextStep() }, 350L)
                }
            }

            State.GO_BACK -> {
                if (getChatRows(root).isNotEmpty()) {
                    stepState = State.SCAN_AND_CLICK
                    handler.postDelayed({ runNextStep() }, 350L)
                } else {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    handler.postDelayed({ runNextStep() }, 450L)
                }
            }

            State.IDLE -> {
                returnToAppAndAutoDisable()
            }
        }
    }

    private fun hasStreakBadge(node: AccessibilityNodeInfo): Boolean {
        val rid = node.viewIdResourceName.orEmpty()
        val txt = node.text?.toString()?.replace("\u200e", "")?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.replace("\u200e", "")?.trim().orEmpty()

        if (rid != ID_USER_NAME && txt.isNotEmpty()) {
            val match = STREAK_NUMBER_REGEX.matchEntire(txt)
            if (match != null) {
                val num = match.groupValues[1].toIntOrNull() ?: 0
                if (num >= 1) return true
            }
        }
        if (desc.contains("chuỗi", ignoreCase = true) ||
            desc.contains("streak", ignoreCase = true) ||
            desc.contains("lửa", ignoreCase = true) ||
            desc.contains("fire", ignoreCase = true)
        ) {
            return true
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (hasStreakBadge(child)) return true
        }
        return false
    }

    private fun findAllByDescOrText(node: AccessibilityNodeInfo, keyword: String): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        fun traverse(n: AccessibilityNodeInfo?) {
            if (n == null) return
            val d = n.contentDescription?.toString()?.trim().orEmpty()
            val t = n.text?.toString()?.trim().orEmpty()
            if (d.equals(keyword, ignoreCase = true) || t.equals(keyword, ignoreCase = true)) {
                list.add(n)
            }
            for (i in 0 until n.childCount) {
                traverse(n.getChild(i))
            }
        }
        traverse(node)
        return list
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
                .addStroke(GestureDescription.StrokeDescription(path, 0, 40))
                .build()
            dispatchGesture(gesture, null, null)
        }
    }

    private fun swipeUpSmooth() {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val path = Path().apply {
            moveTo(x, metrics.heightPixels * 0.76f)
            lineTo(x, metrics.heightPixels * 0.30f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 280))
            .build()
        dispatchGesture(gesture, null, null)
    }
}