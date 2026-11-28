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
        private val STREAK_NUMBER_REGEX = Regex("""^\d{1,4}$""")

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
        IDLE, OPEN_INBOX_FIRST, OPEN_INBOX_TOP, SCAN_AND_CLICK, TYPE_AND_SEND, GO_BACK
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

    /**
     * Quay về màn hình chính của AutoStreak và tự động tắt Trợ năng
     */
    private fun returnToAppAndAutoDisable(statusSummary: String? = null) {
        isRunning = false
        isScanning = false
        stepState = State.IDLE
        releaseWakeLock()

        val backIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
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
        }, 600L)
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

    /**
     * Bấm Hộp thư 2 lần để lên đầu trang -> Quét chính xác tên người dùng (không dính tin nhắn) -> Về app & tắt Trợ năng
     */
    fun openTikTokAndScan(onFinished: (List<String>) -> Unit) {
        if (isScanning || isRunning) return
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

        // Lần 1: Chuyển sang tab Hộp thư
        handler.postDelayed({
            clickInboxTab()
            // Lần 2: Bấm lại tab Hộp thư để cuộn lên đầu trang
            handler.postDelayed({
                clickInboxTab()
                handler.postDelayed({
                    val names = scanInboxNamesWithScroll(maxSwipes = 5)
                    onFinished(names)
                    returnToAppAndAutoDisable("Đã quét xong hộp thư: lấy được ${names.size} người (đã lọc tin nhắn).")
                }, 1500L)
            }, 1200L)
        }, 2200L)
    }

    private fun clickInboxTab(): Boolean {
        val root = rootInActiveWindow ?: return false
        val metrics = resources.displayMetrics
        val bottomBarTopY = (metrics.heightPixels * 0.85f).toInt()

        // Ưu tiên tìm nút Hộp thư nằm ở thanh điều hướng phía dưới cùng màn hình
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

    private fun scanInboxNamesWithScroll(maxSwipes: Int): List<String> {
        val collected = linkedSetOf<String>()
        var previousSnapshot = emptyList<String>()

        for (step in 0..maxSwipes) {
            val currentBatch = collectCleanChatRowNames()
            collected.addAll(currentBatch)

            if (step == maxSwipes || (currentBatch.isNotEmpty() && currentBatch == previousSnapshot)) {
                break
            }
            previousSnapshot = currentBatch
            swipeUp()
            Thread.sleep(950L)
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

    /**
     * Chỉ lấy tên tài khoản từ từng hàng hội thoại (Chat Row), tuyệt đối không hút nhầm tin nhắn xem trước
     */
    private fun collectCleanChatRowNames(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val result = linkedSetOf<String>()

        val rows = getChatRows(root)
        for (row in rows) {
            val name = extractUserNameFromRow(row) ?: continue
            if (!isLikelyUserName(name)) continue
            val entry = if (hasStreakBadge(row)) "$name [Có chuỗi]" else name
            result.add(entry)
        }
        return result.toList()
    }

    /**
     * Lấy danh sách các node hàng chat: ưu tiên ID_CHAT_ROW, nếu TikTok đổi ID thì lấy các hàng clickable nằm trong danh sách giữa màn hình
     */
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

    /**
     * Trích xuất tên người dùng trong 1 hàng hội thoại:
     * Ưu tiên ID_USER_NAME; nếu không có thì lấy TextView đầu tiên (nằm phía trên cùng trong hàng) vì tên luôn nằm trên dòng tin nhắn xem trước
     */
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
        // Sắp xếp theo tọa độ Y từ trên xuống dưới -> dòng đầu tiên là tên người dùng, dòng dưới mới là tin nhắn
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
        if (TIME_REGEX.matches(text)) return false
        if (RELATIVE_TIME_REGEX.matches(text)) return false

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

    /**
     * Bắt đầu chạy chuỗi: Mở TikTok -> Bấm Hộp thư 2 lần lên đầu trang -> Rep từng người có hiển thị chuỗi -> Kéo đến hết -> Về app & tắt Trợ năng
     */
    fun startAutoStreak() {
        if (isRunning || isScanning) return
        isRunning = true
        acquireWakeLock()
        scrollCount = 0
        lastVisibleNames = emptyList()
        stepState = State.OPEN_INBOX_FIRST

        val pkg = resolveTikTokPackage()
        val intent = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent != null) {
            startActivity(intent)
        } else {
            returnToAppAndAutoDisable("Không tìm thấy ứng dụng TikTok trên máy.")
            return
        }

        handler.postDelayed({ runNextStep() }, 2300L)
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
            // Bước 1: Bấm vào Hộp thư lần 1 để mở tab Hộp thư
            State.OPEN_INBOX_FIRST -> {
                clickInboxTab()
                stepState = State.OPEN_INBOX_TOP
                handler.postDelayed({ runNextStep() }, 1300L)
            }

            // Bước 2: Bấm vào Hộp thư phát nữa để cuộn lên đầu trang
            State.OPEN_INBOX_TOP -> {
                clickInboxTab()
                stepState = State.SCAN_AND_CLICK
                handler.postDelayed({ runNextStep() }, 1400L)
            }

            // Bước 3: Rep từng người có hiển thị chuỗi & kéo đến hết danh sách
            State.SCAN_AND_CLICK -> {
                val rows = getChatRows(root)
                val sentToday = SecurePrefs.getSentToday(this)
                val blacklist = SecurePrefs.getBlacklist(this)

                val visibleNames = mutableListOf<String>()
                var targetNode: AccessibilityNodeInfo? = null
                var targetName: String? = null

                for (row in rows) {
                    val name = extractUserNameFromRow(row) ?: continue
                    visibleNames.add(name)
                    if (targetNode != null) continue
                    if (name in sentToday || name in blacklist) continue

                    // Chỉ rep những người có hiển thị chuỗi (số ngày chuỗi / badge chuỗi)
                    if (hasStreakBadge(row)) {
                        targetNode = row
                        targetName = name
                    }
                }

                if (targetNode != null && targetName != null) {
                    currentTargetName = targetName
                    clickClickableAncestorOrSelf(targetNode)
                    stepState = State.TYPE_AND_SEND
                    handler.postDelayed({ runNextStep() }, 1300L)
                } else {
                    // Nếu danh sách hiển thị không đổi (đã kéo đến đáy) hoặc quá 20 lần cuộn -> Kết thúc
                    if (visibleNames.isNotEmpty() && visibleNames == lastVisibleNames || scrollCount >= 20) {
                        val totalSent = SecurePrefs.getSentToday(this).size
                        returnToAppAndAutoDisable("Hoàn tất chạy chuỗi! Đã gửi hôm nay: $totalSent người. Đã tắt Trợ năng.")
                    } else {
                        lastVisibleNames = visibleNames
                        scrollCount++
                        swipeUp()
                        handler.postDelayed({ runNextStep() }, 1000L)
                    }
                }
            }

            // Bước 4: Nhập tin nhắn và bấm Gửi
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
                        val randomDelay = (2200L..3800L).random()
                        stepState = State.GO_BACK
                        handler.postDelayed({ runNextStep() }, randomDelay)
                    }, 450L)
                } else {
                    stepState = State.GO_BACK
                    handler.postDelayed({ runNextStep() }, 450L)
                }
            }

            // Bước 5: Quay lại danh sách Hộp thư để tiếp tục người tiếp theo
            State.GO_BACK -> {
                if (getChatRows(root).isNotEmpty()) {
                    stepState = State.SCAN_AND_CLICK
                    handler.postDelayed({ runNextStep() }, 450L)
                } else {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    handler.postDelayed({ runNextStep() }, 650L)
                }
            }

            State.IDLE -> {
                returnToAppAndAutoDisable()
            }
        }
    }

    /**
     * Nhận diện hàng chat có hiển thị chuỗi (số ngày chuỗi 1..9999 hoặc mô tả chuỗi/streak)
     */
    private fun hasStreakBadge(node: AccessibilityNodeInfo): Boolean {
        val rid = node.viewIdResourceName.orEmpty()
        val txt = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()

        // Số ngày chuỗi thường là TextView ngắn chỉ chứa chữ số (VD: 3, 15, 120) và không phải thời gian hh:mm
        if (txt.isNotEmpty() && STREAK_NUMBER_REGEX.matches(txt) && rid != ID_USER_NAME) {
            val num = txt.toIntOrNull() ?: 0
            if (num >= 1) return true
        }
        if (desc.contains("chuỗi", ignoreCase = true) || desc.contains("streak", ignoreCase = true)) {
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