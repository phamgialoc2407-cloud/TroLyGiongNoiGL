package vn.trolygiongnoi.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Dịch vụ Trợ năng: cho phép điều khiển màn hình bằng giọng nói
 * (quay lại, về màn hình chính, bấm vào chữ, cuộn, nhập chữ, đọc màn hình)
 * và tự bấm nút gọi / gửi trong Zalo, Messenger, WhatsApp...
 *
 * Người dùng phải tự bật trong Cài đặt > Trợ năng > Trợ Lý Giọng Nói.
 */
class ControlAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: ControlAccessibilityService? = null
            private set
        val isOn: Boolean get() = instance != null
    }

    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        instance = this
        AssistantBus.log("Đã bật dịch vụ Trợ năng")
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val t = task ?: return
        if (event?.packageName?.toString() == t.pkg) {
            main.removeCallbacks(poll)
            main.postDelayed(poll, 300)
        }
    }

    // ------------------------------------------------------------------ Thao tác chung

    fun global(action: Int): Boolean = performGlobalAction(action)

    fun back() = global(GLOBAL_ACTION_BACK)
    fun home() = global(GLOBAL_ACTION_HOME)
    fun recents() = global(GLOBAL_ACTION_RECENTS)
    fun notifications() = global(GLOBAL_ACTION_NOTIFICATIONS)
    fun quickSettings() = global(GLOBAL_ACTION_QUICK_SETTINGS)
    fun lockScreen() = Build.VERSION.SDK_INT >= 28 && global(GLOBAL_ACTION_LOCK_SCREEN)
    fun screenshot() = Build.VERSION.SDK_INT >= 28 && global(GLOBAL_ACTION_TAKE_SCREENSHOT)

    private fun roots(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows?.forEach { w -> w.root?.let { list += it } }
        } catch (_: Exception) {}
        if (list.isEmpty()) rootInActiveWindow?.let { list += it }
        return list
    }

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (node == null || depth > 60) return
        out += node
        for (i in 0 until node.childCount) walk(node.getChild(i), out, depth + 1)
    }

    private fun allNodes(root: AccessibilityNodeInfo? = null): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        if (root != null) walk(root, out) else roots().forEach { walk(it, out) }
        return out
    }

    private fun labelOf(n: AccessibilityNodeInfo): String =
        listOfNotNull(n.text?.toString(), n.contentDescription?.toString())
            .firstOrNull { it.isNotBlank() } ?: ""

    /** Bấm vào nút/chữ trùng với câu nói. Trả về nhãn đã bấm hoặc null. */
    fun clickByText(spoken: String): String? {
        val q = TextNorm.clean(TextNorm.norm(spoken))
        if (q.isBlank()) return null
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0.0
        for (n in allNodes()) {
            if (!n.isVisibleToUser) continue
            val label = TextNorm.clean(TextNorm.norm(labelOf(n)))
            if (label.isBlank()) continue
            val s = when {
                label == q -> 1.0
                label.startsWith(q) -> 0.9
                label.contains(q) -> 0.8
                else -> TextNorm.similarity(label, q) * 0.85
            }
            if (s > bestScore) { bestScore = s; best = n }
        }
        val node = best ?: return null
        if (bestScore < 0.6) return null
        return if (click(node)) labelOf(node) else null
    }

    private fun click(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent
        }
        // Không có phần tử nào nhận click: chạm vào giữa vị trí của chữ
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        return tap(r.exactCenterX(), r.exactCenterY())
    }

    fun tap(x: Float, y: Float): Boolean {
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 60))
            .build()
        return dispatchGesture(g, null, null)
    }

    fun scroll(forward: Boolean): Boolean {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val scrollable = allNodes().filter { it.isScrollable && it.isVisibleToUser }
        for (n in scrollable.sortedByDescending { r -> Rect().also { r.getBoundsInScreen(it) }.let { it.width() * it.height() } }) {
            if (n.performAction(action)) return true
        }
        // Dự phòng: vuốt màn hình
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val (y1, y2) = if (forward) dm.heightPixels * 0.75f to dm.heightPixels * 0.25f
        else dm.heightPixels * 0.25f to dm.heightPixels * 0.75f
        val p = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        return dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 350)).build(), null, null
        )
    }

    /** Nhập chữ vào ô đang chọn (hoặc ô nhập đầu tiên trên màn hình). */
    fun typeText(text: String, root: AccessibilityNodeInfo? = null): Boolean {
        val nodes = allNodes(root)
        val target = nodes.firstOrNull { it.isFocused && it.isEditable }
            ?: nodes.firstOrNull { it.isEditable && it.isVisibleToUser }
            ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** Đọc các chữ đang hiện trên màn hình (tối đa ~40 dòng). */
    fun readScreen(): String {
        val seen = LinkedHashSet<String>()
        val root = rootInActiveWindow ?: return ""
        for (n in allNodes(root)) {
            if (!n.isVisibleToUser) continue
            val t = n.text?.toString()?.trim().orEmpty()
            if (t.length >= 2) seen += t
            if (seen.size >= 40) break
        }
        return seen.joinToString(". ")
    }

    // ------------------------------------------------------------------ Tự động trong app liên lạc (thử nghiệm)

    enum class AppAction { CALL, VIDEO, MESSAGE }

    private enum class Stage { SEARCH, ACT }

    private class AppTask(
        val pkg: String,
        val action: AppAction,
        val searchName: String?,
        val message: String?,
        val deadline: Long,
        val onDone: (ok: Boolean, reason: String) -> Unit,
    ) {
        var stage = if (searchName != null) Stage.SEARCH else Stage.ACT
        var searchTypedAt = 0L
        var actFrom = 0L
        var typed = false
        var openedChat = false
    }

    private var task: AppTask? = null

    private val poll = object : Runnable {
        override fun run() {
            val t = task ?: return
            if (System.currentTimeMillis() > t.deadline) { finish(false, failReason(t)); return }
            try { if (step(t)) return } catch (e: Exception) { AssistantBus.log("Tự động lỗi: ${e.message}") }
            main.postDelayed(this, 700)
        }
    }

    private fun failReason(t: AppTask) = when {
        t.stage == Stage.SEARCH && t.searchTypedAt == 0L -> "search"
        t.stage == Stage.SEARCH -> "result"
        else -> "button"
    }

    /**
     * Sau khi đã mở app (hoặc mở khung chat qua link), tự làm tiếp bằng Trợ năng:
     *  - searchName != null: bấm ô "Tìm kiếm", gõ tên, bấm vào người có tên giống nhất
     *  - rồi bấm nút gọi thoại / gọi video, hoặc nhập tin nhắn và bấm Gửi.
     * LƯU Ý: các app không công bố tên nút; nhãn dưới đây là ĐOÁN theo giao diện tiếng Việt / tiếng Anh
     * và có thể phải chỉnh khi app cập nhật.
     */
    fun startAppTask(pkg: String, action: AppAction, searchName: String?, message: String?,
                     onDone: (ok: Boolean, reason: String) -> Unit) {
        task?.let { finish(false, "cancel") }
        task = AppTask(pkg, action, searchName, message, System.currentTimeMillis() + 25_000, onDone)
        main.removeCallbacks(poll)
        main.postDelayed(poll, 1500)
    }

    private val searchLabels = listOf("tim kiem", "search", "tim ban be", "tim")
    private val callLabels = listOf("goi thoai", "cuoc goi thoai", "bat dau cuoc goi thoai", "start a voice call",
        "voice call", "audio call", "goi dien", "goi", "call")
    private val videoLabels = listOf("goi video", "cuoc goi video", "bat dau cuoc goi video", "start a video chat",
        "start a video call", "video call", "video chat")
    private val chatLabels = listOf("nhan tin", "message", "chat", "gui tin nhan")
    private val sendLabels = listOf("gui", "send", "gui tin nhan")

    private fun normLabel(n: AccessibilityNodeInfo): String {
        val parts = listOfNotNull(n.text?.toString(), n.contentDescription?.toString(),
            if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString() else null)
        return TextNorm.clean(TextNorm.norm(parts.firstOrNull { it.isNotBlank() } ?: ""))
    }

    /** Nhãn 1 từ phải trùng hẳn; nhãn nhiều từ chỉ cần nằm trong. */
    private fun findByLabels(nodes: List<AccessibilityNodeInfo>, labels: List<String>): AccessibilityNodeInfo? {
        for (want in labels) {
            nodes.firstOrNull { n ->
                if (!n.isVisibleToUser || n.isEditable) return@firstOrNull false
                val l = normLabel(n)
                l == want || l.startsWith("$want ") || (want.contains(' ') && l.contains(want))
            }?.let { return it }
        }
        return null
    }

    /** Trả về true khi đã xong để dừng lặp. */
    private fun step(t: AppTask): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != t.pkg) return false
        val nodes = allNodes(root)
        val now = System.currentTimeMillis()

        if (t.stage == Stage.SEARCH) {
            val name = t.searchName ?: ""
            if (t.searchTypedAt == 0L) {
                val edit = nodes.firstOrNull { it.isEditable && it.isVisibleToUser }
                if (edit != null) {
                    if (typeText(name, root)) t.searchTypedAt = now
                } else {
                    val btn = findByLabels(nodes, searchLabels)
                        ?: nodes.firstOrNull { it.isVisibleToUser && (it.viewIdResourceName ?: "").contains("search", true) }
                    btn?.let { click(it) }
                }
                return false
            }
            if (now - t.searchTypedAt < 1500) return false
            val q = TextNorm.clean(TextNorm.norm(name))
            var best: AccessibilityNodeInfo? = null
            var bestScore = 0.0
            for (n in nodes) {
                if (!n.isVisibleToUser || n.isEditable) continue
                val l = TextNorm.clean(TextNorm.norm(n.text?.toString() ?: n.contentDescription?.toString() ?: ""))
                if (l.isBlank() || l.length > 60) continue
                val s = when {
                    l == q -> 1.0
                    l.startsWith("$q ") || l.endsWith(" $q") -> 0.9
                    l.contains(q) && q.length >= 3 -> 0.8
                    else -> TextNorm.similarity(l, q) * 0.85
                }
                if (s > bestScore) { bestScore = s; best = n }
            }
            val hit = best
            if (hit != null && bestScore >= 0.65 && click(hit)) {
                AssistantBus.log("Đã chọn: ${hit.text ?: hit.contentDescription}")
                t.stage = Stage.ACT
                t.actFrom = now + 1200
            }
            return false
        }

        if (now < t.actFrom) return false
        when (t.action) {
            AppAction.CALL, AppAction.VIDEO -> {
                val labels = if (t.action == AppAction.VIDEO) videoLabels else callLabels
                findByLabels(nodes, labels)?.let { if (click(it)) { finish(true, ""); return true } }
            }
            AppAction.MESSAGE -> {
                if (!t.typed) {
                    val edit = nodes.firstOrNull { it.isEditable && it.isVisibleToUser }
                    if (edit != null) {
                        val args = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t.message ?: "")
                        }
                        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        t.typed = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        return false
                    }
                } else {
                    findByLabels(nodes, sendLabels)?.let { if (click(it)) { finish(true, ""); return true } }
                }
            }
        }
        // Đang ở trang hồ sơ (ví dụ Zalo mở từ link): bấm "Nhắn tin" để vào khung chat
        if (!t.openedChat) findByLabels(nodes, chatLabels)?.let { if (click(it)) t.openedChat = true }
        return false
    }

    private fun finish(ok: Boolean, reason: String) {
        val t = task ?: return
        task = null
        main.removeCallbacks(poll)
        t.onDone(ok, reason)
    }
}
