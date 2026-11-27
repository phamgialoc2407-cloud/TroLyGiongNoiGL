package vn.trolygiongnoi.app

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.KeyEvent
import java.util.Calendar

/**
 * Bộ não của trợ lý: hiểu câu nói tiếng Việt, hỏi lại khi thiếu thông tin, rồi thực hiện.
 *
 * Mọi việc khớp lệnh làm trên chuỗi đã bỏ dấu (norm), nhưng nội dung (tên, tin nhắn...) được cắt
 * từ chuỗi gốc có dấu nhờ TextNorm.norm giữ nguyên độ dài.
 */
class Assistant(private val ctx: Context, private val out: Output) {

    interface Output {
        /** Đọc to câu trả lời. expectReply = nghe tiếp ngay sau khi đọc. then = việc làm sau khi đọc xong. */
        fun say(text: String, expectReply: Boolean = false, then: (() -> Unit)? = null)
        fun setWakeMode(on: Boolean)
    }

    private val actions = PhoneActions(ctx)
    private val contacts = ContactRepo(ctx)
    private var lastSpoken = ""

    // ------------------------------------------------------------------ Hội thoại nhiều bước

    private class Pending(val question: String, val handler: (orig: String, norm: String) -> Boolean) {
        var retries = 0
    }

    private var pending: Pending? = null
    val isWaitingForAnswer: Boolean get() = pending != null

    private fun say(text: String, expectReply: Boolean = false, then: (() -> Unit)? = null) {
        lastSpoken = text
        AssistantBus.log("🤖 $text")
        out.say(text, expectReply, then)
    }

    /** Đặt câu hỏi và chờ câu trả lời. handler trả về false nếu không hiểu câu trả lời. */
    private fun ask(question: String, handler: (orig: String, norm: String) -> Boolean) {
        pending = Pending(question, handler)
        say(question, expectReply = true)
    }

    fun reset() { pending = null }

    /** Gọi khi người dùng im lặng / không nghe rõ. Trả về true nếu đã hỏi lại. */
    fun onSilence(): Boolean {
        val p = pending ?: return false
        if (p.retries >= 2) {
            pending = null
            say("Mình không nghe thấy gì, tạm dừng nhé.")
            return true
        }
        p.retries++
        say("Mình chưa nghe rõ. ${p.question}", expectReply = true)
        return true
    }

    /** Điểm vào: các phương án nhận dạng của một câu nói (phương án tốt nhất đứng đầu). */
    fun handle(alternatives: List<String>) {
        val texts = alternatives.map { TextNorm.clean(TextNorm.nfc(it)) }.filter { it.isNotBlank() }
        if (texts.isEmpty()) return
        AssistantBus.log("🗣 ${texts.first()}")

        val p = pending
        if (p != null) {
            val orig = texts.first()
            val norm = TextNorm.norm(orig)
            val low = TextNorm.lower(orig)
            if (listOf("thôi", "hủy", "huỷ", "bỏ qua", "không cần", "dừng lại").any { low.startsWith(it) }) {
                pending = null
                say("Đã hủy.")
                return
            }
            pending = null
            val ok = try { p.handler(orig, norm) } catch (e: Exception) {
                AssistantBus.log("Lỗi: ${e.message}"); say("Có lỗi xảy ra: ${e.message}"); true
            }
            if (!ok) {
                if (p.retries < 2) {
                    p.retries++
                    pending = p
                    say("Mình chưa rõ. ${p.question}", expectReply = true)
                } else {
                    say("Mình chưa hiểu, tạm hủy yêu cầu này nhé.")
                }
            }
            return
        }

        for (t in texts) {
            try {
                if (command(t)) return
            } catch (e: Exception) {
                AssistantBus.log("Lỗi: ${e}")
                say("Có lỗi khi thực hiện: ${e.message}")
                return
            }
        }
        say("Mình chưa hiểu câu \"${texts.first()}\". Bạn nói \"hướng dẫn\" để nghe các lệnh nhé.")
    }

    // ------------------------------------------------------------------ Tiện ích

    private fun rx(p: String) = Regex(p)

    /** Phần chuỗi gốc phía sau đoạn khớp. */
    private fun after(orig: String, m: MatchResult) = TextNorm.clean(orig.substring(minOf(orig.length, m.range.last + 1)))

    /** Bỏ các từ lịch sự ở đầu câu: "làm ơn", "hãy", "giúp tôi"... */
    private fun stripPolitePrefix(orig: String): String {
        var s = orig
        val re = rx("^(lam on|hay|giup toi|giup minh|giup em|ban oi|oi|xin|vui long|ban|em|anh|ban hay|ban giup toi)\\s+")
        while (true) {
            val m = re.find(TextNorm.norm(s)) ?: break
            val rest = s.substring(m.range.last + 1)
            if (rest.isBlank()) break
            s = rest
        }
        return TextNorm.clean(s)
    }

    /** Bỏ từ đệm ở cuối tên người / tên app / địa điểm: "mẹ giúp tôi" -> "mẹ". */
    private fun cleanTarget(s: String): String {
        var r = TextNorm.clean(s)
        val re = rx("\\s+(giup toi|giup minh|giup em|giup|ho toi|ho minh|di|nhe|nha|nhe ban|voi|duoc khong|ngay|luon|cai|a|ha)$")
        while (true) {
            val m = re.find(TextNorm.norm(r)) ?: break
            r = TextNorm.clean(r.substring(0, m.range.first))
        }
        return r
    }

    private fun needAccessibility(): Boolean {
        if (ControlAccessibilityService.isOn) return false
        say("Lệnh này cần bật Trợ năng cho Trợ Lý Giọng Nói. Mình mở cài đặt, bạn bật một lần là xong nhé.")
        actions.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        return true
    }

    // ------------------------------------------------------------------ Phân tích lệnh

    private fun command(raw: String): Boolean {
        val orig = stripPolitePrefix(raw)
        val n = TextNorm.norm(orig)
        val low = TextNorm.lower(orig)
        var m: MatchResult?

        // --- Hủy / chào / cảm ơn / hướng dẫn ---
        if (rx("^(thoi|huy|bo qua|khong can)\\b").containsMatchIn(n) || low.startsWith("dừng")) {
            say("Dạ."); return true
        }
        if (rx("(huong dan|tro giup|ban lam duoc gi|lam duoc nhung gi|co the lam gi|lenh nao|help)").containsMatchIn(n)) {
            say(HELP); return true
        }
        if (rx("^(xin chao|chao ban|chao|hello|alo)\\b").containsMatchIn(n) && n.length < 20) {
            say("Chào bạn, mình nghe đây.", expectReply = true); return true
        }
        if (rx("^(cam on|thank)").containsMatchIn(n)) { say("Không có gì ạ."); return true }
        if (rx("^(nhac lai|noi lai|lap lai)\\b").containsMatchIn(n) && n.length < 16) {
            say(lastSpoken.ifBlank { "Mình chưa nói gì cả." }); return true
        }

        // --- Chế độ rảnh tay ---
        if (rx("(tat|dung|ngung)\\s+(che do\\s+)?(ranh tay|luon nghe|nghe)").containsMatchIn(n)) {
            out.setWakeMode(false); say("Đã tắt chế độ rảnh tay."); return true
        }
        if (rx("bat\\s+(che do\\s+)?(ranh tay|luon nghe)").containsMatchIn(n)) {
            out.setWakeMode(true); say("Đã bật chế độ rảnh tay. Gọi mình bằng từ đánh thức nhé."); return true
        }

        // --- Nhắc nhở: xem / xóa ---
        val isReminderWord = low.contains("nhắc nhở") || low.contains("lịch hẹn") || low.contains("lời nhắc")
        if (isReminderWord && rx("(xoa|huy)").containsMatchIn(n)) {
            val cnt = ReminderStore.upcoming(ctx).size
            if (cnt == 0) { say("Bạn không có nhắc nhở nào."); return true }
            ask("Bạn có $cnt nhắc nhở. Xóa hết nhé?") { o, _ ->
                when (TextNorm.yesNo(o)) {
                    true -> { ReminderStore.clearAll(ctx); say("Đã xóa hết nhắc nhở."); true }
                    false -> { say("Giữ nguyên nhé."); true }
                    null -> false
                }
            }
            return true
        }
        if (isReminderWord && rx("(danh sach|xem|doc|liet ke|co gi|nao|bao nhieu|nhung)").containsMatchIn(n)) {
            val list = ReminderStore.upcoming(ctx)
            if (list.isEmpty()) say("Bạn chưa có nhắc nhở nào.")
            else say("Bạn có ${list.size} nhắc nhở. " + list.take(5).joinToString(". ") {
                "${it.text}, lúc ${TimeParser.describe(it.time)}"
            })
            return true
        }

        // --- Báo thức ---
        m = rx("^(?:(?:dat|hen|bat|tao|cai|them)\\s+)?(?:mot\\s+|cai\\s+)?(?:chuong\\s+)?bao thuc").find(n)
        if (m != null) { alarm(orig); return true }

        // --- Hẹn giờ đếm ngược ---
        m = rx("^(?:dat\\s+|bat\\s+)?(?:hen gio|dem nguoc|bam gio)\\b").find(n)
        if (m != null) { timer(after(orig, m)); return true }

        // --- Tạo nhắc nhở ("nhắc" chứ không phải "nhạc") ---
        m = rx("^(?:(?:tao|dat|them|lap|ghi|len)\\s+)?(?:mot\\s+)?(?:loi\\s+)?(nhac\\s+nho|nhac\\s+viec|nhac\\s+hen|lich\\s+hen|nhac)\\b(?:\\s+(?:cho\\s+)?(?:toi|em|anh|chi|minh|tao|con|bo|me)\\b)?(?:\\s+(?:la|ve viec|ve|rang|de)\\b)?").find(n)
        if (m != null && (low.substring(m.groups[1]!!.range).startsWith("nhắc") || low.substring(m.groups[1]!!.range).startsWith("lịch"))) {
            reminder(orig, m.range); return true
        }

        // --- Nghe / tắt cuộc gọi ---
        if (rx("^(nghe may|bat may|tra loi cuoc goi|nhan cuoc goi|nghe di)\\b").containsMatchIn(n)) {
            val r = actions.answerCall(); if (r.isNotBlank()) say(r); return true
        }
        if (rx("^(tat may|cup may|ket thuc cuoc goi|dap may|ngat may|tat cuoc goi|ngat cuoc goi)\\b").containsMatchIn(n)) {
            val r = actions.endCall(); if (r.isNotBlank()) say(r); return true
        }

        // --- Chuyển tiền ---
        m = rx("^(?:chuyen\\s+tien|chuyen\\s+khoan|ck|gui\\s+tien|tra\\s+tien|thanh\\s+toan|bank)\\b").find(n)
        if (m != null) { transfer(after(orig, m)); return true }

        // --- Gọi điện ---
        val app = "(${Channels.APP_WORDS}|sim)"
        m = rx("^(?:goi|quay so|bam so)(?:\\s+dien(?:\\s+thoai)?)?(?:\\s+(video))?(?:\\s+$app)?(?:\\s+(video))?(?:\\s+(?:cho|toi|den|ve|vao|so))?\\s+").find(n)
        if (m != null && !n.startsWith("goi y")) {
            var target = after(orig, m)
            var video = m.groupValues[1].isNotBlank() || m.groupValues.last().isNotBlank()
            var preset: Channel? = m.groupValues[2].takeIf { it.isNotBlank() }?.let { if (it == "sim") Channels.SIM else Channels.findApp(it) }
            val tail = rx("\\s+(?:bang|qua|tren|voi|dung)\\s+(.+)$").find(TextNorm.norm(target))
            if (tail != null) {
                val w = tail.groupValues[1]
                val ch = Channels.findApp(w) ?: if (Channels.meansSim(w)) Channels.SIM else null
                if (ch != null || w.trim() == "video") {
                    if (ch != null) preset = ch
                    if (w.contains("video")) video = true
                    target = TextNorm.clean(target.substring(0, tail.range.first))
                }
            }
            target = cleanTarget(target)
            if (target.isBlank()) {
                ask("Bạn muốn gọi cho ai?") { o, _ -> reach(cleanTarget(o), preset, video, Kind.CALL, null); true }
            } else reach(target, preset, video, Kind.CALL, null)
            return true
        }

        // --- Bấm / nhập chữ trên màn hình (đặt trước "nhắn" vì "nhấn" bỏ dấu cũng là "nhan") ---
        m = rx("^(?:bam|nhan|an|cham|click|chon)\\s+(?:vao\\s+)?(?:nut\\s+)?(?:chu\\s+)?").find(n)
        if (m != null && !low.startsWith("nhắn") && after(orig, m).isNotBlank()) {
            if (needAccessibility()) return true
            val what = cleanTarget(after(orig, m))
            val clicked = ControlAccessibilityService.instance?.clickByText(what)
            if (clicked == null) say("Không thấy \"$what\" trên màn hình.")
            return true
        }
        m = rx("^(?:nhap|go|viet|dien)\\s+(?:chu\\s+|noi dung\\s+|vao\\s+)?").find(n)
        if (m != null && after(orig, m).isNotBlank()) {
            if (needAccessibility()) return true
            val ok = ControlAccessibilityService.instance?.typeText(after(orig, m)) == true
            if (!ok) say("Không tìm thấy ô nhập chữ.")
            return true
        }

        // --- Nhắn tin ---
        val appW = "(sms|${Channels.APP_WORDS})"
        m = rx("^(?:nhan\\s+tin|nt|gui\\s+tin\\s+nhan|gui\\s+tin|soan\\s+tin(?:\\s+nhan)?|nhan(?=\\s+(?:cho\\s|$appW)))(?:\\s+$appW)?(?:\\s+(?:bang|qua|tren)\\s+(sms|sim|tin nhan thuong|tin nhan|${Channels.APP_WORDS}))?(?:\\s+(?:cho|toi|den))?(?:\\s+|$)").find(n)
        if (m != null && (low.startsWith("nhắn") || low.startsWith("gửi") || low.startsWith("soạn") || n.startsWith("nt"))) {
            fun chOf(w: String): Channel? = if (w.isBlank()) null else Channels.findApp(w) ?: Channels.SIM
            var preset: Channel? = chOf(m.groupValues[1]) ?: chOf(m.groupValues[2])
            var rest = after(orig, m)
            var body: String? = null
            val sep = rx("\\s+(voi noi dung|noi dung|rang|bao la|bao|la)\\s+").find(TextNorm.norm(rest))
            if (sep != null) {
                body = TextNorm.clean(rest.substring(sep.range.last + 1))
                rest = rest.substring(0, sep.range.first)
            }
            val tail = rx("\\s+(?:bang|qua|tren)\\s+(.+)$").find(TextNorm.norm(rest))
            if (tail != null) {
                val w = tail.groupValues[1]
                val ch = Channels.findApp(w) ?: if (Channels.meansSim(w)) Channels.SIM else null
                if (ch != null) { preset = ch; rest = rest.substring(0, tail.range.first) }
            }
            val name = cleanTarget(rest)
            if (name.isBlank()) {
                ask("Bạn muốn nhắn cho ai?") { o, _ -> reach(cleanTarget(o), preset, false, Kind.MSG, body); true }
            } else reach(name, preset, false, Kind.MSG, body?.ifBlank { null })
            return true
        }

        // --- Đèn pin ---
        if (rx("(den pin|den flash|flash|den chieu)").containsMatchIn(n)) {
            val on = !rx("^(tat|dong|ngat)").containsMatchIn(n)
            say(actions.flashlight(on)); return true
        }

        // --- Wi-Fi, Bluetooth, dữ liệu, định vị, máy bay ---
        if (rx("^(bat|tat|mo|vao|cai dat|chinh|ket noi|ngat)\\b").containsMatchIn(n)) {
            val kind = when {
                rx("(wifi|wi fi|wai phai|oai phai)").containsMatchIn(n) -> "wifi"
                rx("(bluetooth|blutooth|blu tut|bluetut)").containsMatchIn(n) -> "bluetooth"
                rx("(du lieu|4g|3g|5g|mang di dong|data|mang)").containsMatchIn(n) -> "internet"
                rx("(dinh vi|gps|vi tri)").containsMatchIn(n) -> "location"
                rx("(che do may bay|may bay)").containsMatchIn(n) -> "airplane"
                else -> null
            }
            if (kind != null) {
                val name = mapOf("wifi" to "Wi-Fi", "bluetooth" to "Bluetooth", "internet" to "dữ liệu di động",
                    "location" to "định vị", "airplane" to "chế độ máy bay")[kind]
                actions.openSettingsPanel(kind)
                say("Android không cho ứng dụng tự bật tắt $name, mình đã mở cài đặt. Bạn nói \"bấm vào $name\" để bật hoặc tắt nhé.",
                    expectReply = true)
                return true
            }
        }

        // --- Âm lượng ---
        when {
            rx("(tang am luong|am luong to|to len|tang tieng|lon len|to hon|tieng to)").containsMatchIn(n) -> { say(actions.volume("up")); return true }
            rx("(giam am luong|am luong nho|nho lai|nho xuong|giam tieng|be lai|nho hon|tieng nho)").containsMatchIn(n) -> { say(actions.volume("down")); return true }
            rx("(am luong toi da|to nhat|am luong lon nhat|max am luong)").containsMatchIn(n) -> { say(actions.volume("max")); return true }
            rx("(che do rung|tat tieng|im lang|tat chuong)").containsMatchIn(n) -> { say(actions.volume("mute")); return true }
            rx("(bat tieng|bat chuong|che do chuong|mo chuong)").containsMatchIn(n) -> { say(actions.volume("unmute")); return true }
        }

        // --- Độ sáng ---
        if (n.contains("do sang") || rx("man hinh (sang|toi) (hon|len|lai)").containsMatchIn(n)) {
            val cmd = when {
                rx("(toi da|cao nhat|sang nhat)").containsMatchIn(n) -> "max"
                rx("(thap nhat|toi nhat|toi thieu)").containsMatchIn(n) -> "min"
                rx("(giam|toi hon|toi lai|thap)").containsMatchIn(n) -> "down"
                else -> "up"
            }
            say(actions.brightness(cmd)); return true
        }

        // --- Giờ, ngày, pin ---
        if (rx("(may gio|gio la may|bay gio la|xem gio|thoi gian bay gio)").containsMatchIn(n)) {
            val c = Calendar.getInstance()
            say("Bây giờ là ${c.get(Calendar.HOUR_OF_DAY)} giờ ${c.get(Calendar.MINUTE)} phút."); return true
        }
        if (rx("(ngay bao nhieu|ngay may|thu may|hom nay la ngay|hom nay la thu|ngay gi)").containsMatchIn(n)) {
            val c = Calendar.getInstance()
            say("Hôm nay là ${TimeParser.weekdayName(c)}, ngày ${c.get(Calendar.DAY_OF_MONTH)} tháng ${c.get(Calendar.MONTH) + 1} năm ${c.get(Calendar.YEAR)}.")
            return true
        }
        if (low.contains("pin") && rx("(bao nhieu|con|phan tram|muc pin|kiem tra pin|xem pin)").containsMatchIn(n)) {
            say(actions.battery()); return true
        }

        // --- Điều khiển nhạc ---
        when {
            rx("^(dung nhac|tam dung|dung phat|tat nhac|dung lai)").containsMatchIn(n) && !low.startsWith("đúng") -> {
                actions.media(KeyEvent.KEYCODE_MEDIA_PAUSE); say("Đã tạm dừng."); return true
            }
            rx("^(tiep tuc|phat tiep|mo lai nhac|bat lai nhac)").containsMatchIn(n) -> {
                actions.media(KeyEvent.KEYCODE_MEDIA_PLAY); return true
            }
            rx("(bai tiep|bai sau|chuyen bai|qua bai|bai khac)").containsMatchIn(n) -> {
                actions.media(KeyEvent.KEYCODE_MEDIA_NEXT); return true
            }
            rx("(bai truoc|quay lai bai)").containsMatchIn(n) -> {
                actions.media(KeyEvent.KEYCODE_MEDIA_PREVIOUS); return true
            }
        }
        m = rx("^(?:mo|phat|bat|nghe|tim|xem)\\s+(?:nhac|bai hat|bai|video|clip|phim)\\s+").find(n)
        if (m != null && (low.contains("nhạc") || low.contains("bài") || low.contains("video") || low.contains("clip") || low.contains("phim"))) {
            val q = cleanTarget(after(orig, m))
            if (q.isNotBlank()) {
                say("Đang mở $q trên YouTube.", then = { actions.playOnYoutube(q) }); return true
            }
        }
        m = rx("\\s+tren youtube$").find(n)
        if (m != null) {
            val mm = rx("^(?:mo|phat|bat|nghe|tim|xem)\\s+").find(n)
            val q = TextNorm.clean(orig.substring(mm?.range?.last?.plus(1) ?: 0, m.range.first))
            say("Đang mở $q trên YouTube.", then = { actions.playOnYoutube(q) }); return true
        }

        // --- Chỉ đường ---
        m = rx("^(?:chi duong|dan duong|tim duong|duong di|duong|di)\\s+(?:den|toi|ve|tu day den|tu day toi|qua)\\s+").find(n)
            ?: rx("^(?:chi duong|dan duong|tim duong)\\s+").find(n)
        if (m != null) {
            val place = cleanTarget(after(orig, m))
            if (place.isNotBlank()) {
                say("Đang chỉ đường đến $place.", then = { actions.navigate(place) }); return true
            }
        }

        // --- Tìm kiếm ---
        m = rx("^(?:tim kiem|tra cuu|tim tren google|tra google|google|search|tim)\\s+(?:ve\\s+|thong tin ve\\s+|thong tin\\s+)?").find(n)
        if (m != null) {
            val q = cleanTarget(after(orig, m))
            if (q.isNotBlank()) { say("Đang tìm $q.", then = { actions.webSearch(q) }); return true }
        }

        // --- Camera ---
        if (rx("^(chup anh|chup hinh|chup selfie|mo camera|mo may anh|bat camera|quay video)").containsMatchIn(n)) {
            actions.openCamera()
            say("Đã mở camera. Bạn nói \"bấm vào chụp\" để chụp nhé.", expectReply = true); return true
        }

        // --- Điều khiển màn hình (cần Trợ năng) ---
        val screenCmd: (() -> Boolean)? = when {
            rx("^(quay lai|tro lai|tro ve|lui lai|back)$").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.back() } }
            rx("^(ve\\s+|thoat ra\\s+|tro ve\\s+)?(man hinh chinh|trang chu|home)$").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.home() } }
            rx("(da nhiem|ung dung gan day|app gan day|cac ung dung dang mo)").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.recents() } }
            rx("(mo|keo|xem|doc)\\s+(thanh\\s+)?thong bao").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.notifications() } }
            rx("(cai dat nhanh|bang dieu khien|trung tam dieu khien)").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.quickSettings() } }
            rx("chup man hinh").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.screenshot() } }
            rx("(khoa man hinh|tat man hinh|khoa may)").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.lockScreen() } }
            rx("^(cuon|luot|keo|vuot)\\s+(xuong|tiep|duoi)").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.scroll(true) } }
            rx("^(cuon|luot|keo|vuot)\\s+(len|tren)").containsMatchIn(n) -> { { ControlAccessibilityService.instance!!.scroll(false) } }
            else -> null
        }
        if (screenCmd != null) {
            if (needAccessibility()) return true
            if (!screenCmd()) say("Không thực hiện được trên máy này.")
            return true
        }
        if (rx("(doc man hinh|tren man hinh co gi|doc noi dung|man hinh dang co gi)").containsMatchIn(n)) {
            if (needAccessibility()) return true
            val text = ControlAccessibilityService.instance?.readScreen().orEmpty()
            say(text.ifBlank { "Màn hình không có chữ nào mình đọc được." }.take(1200))
            return true
        }

        // --- Mở ứng dụng ---
        m = rx("^(?:mo|khoi dong|chay|vao|bat|mo ra)\\s+(?:ung dung\\s+|app\\s+|ap\\s+|phan mem\\s+)?").find(n)
        if (m != null) {
            val name = cleanTarget(after(orig, m))
            if (name.isNotBlank()) {
                val opened = actions.openApp(name)
                if (opened == null) say("Không tìm thấy ứng dụng $name.") else say("Đã mở $opened.")
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------------ Chọn người, chọn số

    private fun <T> pickFrom(items: List<T>, label: (T) -> String, intro: String, onPick: (T) -> Unit) {
        val listText = items.mapIndexed { i, it -> "số ${i + 1}, ${label(it)}" }.joinToString(". ")
        ask("$intro $listText. Bạn chọn số mấy?") { o, nAns ->
            val ans = TextNorm.clean(nAns)
            val labels = items.map { TextNorm.clean(TextNorm.norm(label(it))) }
            // 1) trùng tên
            var idx = labels.indexOfFirst { it == ans }
            if (idx < 0) idx = labels.indexOfFirst { ans.length >= 2 && (it.contains(ans) || ans.contains(it)) }
            // 2) đuôi số điện thoại
            if (idx < 0) {
                val digits = o.filter { it.isDigit() }
                if (digits.length >= 3) idx = labels.indexOfFirst { it.replace(" ", "").endsWith(digits) }
            }
            // 3) số thứ tự
            if (idx < 0) {
                val num = if (rx("cuoi").containsMatchIn(ans)) items.size else TextNorm.firstNumber(ans)
                if (num != null && num in 1..items.size) idx = num - 1
            }
            // 4) gần giống tên
            if (idx < 0) {
                val best = labels.withIndex().maxByOrNull { TextNorm.similarity(it.value, ans) }
                if (best != null && TextNorm.similarity(best.value, ans) >= 0.6) idx = best.index
            }
            if (idx < 0) false else { onPick(items[idx]); true }
        }
    }

    private fun findContact(name: String, onFound: (Contact) -> Unit) {
        if (!contacts.hasPermission()) {
            say("Mình chưa có quyền đọc danh bạ. Hãy mở ứng dụng và bấm Cấp quyền nhé.")
            return
        }
        val list = contacts.find(name)
        when {
            list.isEmpty() -> say("Không tìm thấy $name trong danh bạ.")
            list.size == 1 -> onFound(list[0])
            else -> pickFrom(list.take(5), { it.name }, "Có ${minOf(5, list.size)} người gần giống $name:", onFound)
        }
    }

    private fun chooseNumber(c: Contact, onNumber: (String) -> Unit) {
        if (c.numbers.size == 1) { onNumber(c.numbers[0]); return }
        pickFrom(c.numbers, { TextNorm.spellPhone(it) }, "${c.name} có ${c.numbers.size} số:", onNumber)
    }

    private fun looksLikeNumber(s: String): Boolean {
        val digits = s.count { it.isDigit() }
        return digits >= 3 && s.count { it.isLetter() } <= 2
    }

    // ------------------------------------------------------------------ Gọi / nhắn qua SIM hoặc app

    private enum class Kind { CALL, MSG }

    /** Người cần liên lạc: tên để đọc, số (nếu có), tên để tìm trong app. */
    private data class Target(val display: String, val number: String?, val searchName: String)

    /** Bước 1: xác định người (danh bạ máy, số điện thoại, hoặc tìm trong app). */
    private fun reach(name: String, preset: Channel?, video: Boolean, kind: Kind, body: String?) {
        if (looksLikeNumber(name)) {
            val num = TextNorm.phoneDigits(name)
            chooseChannel(Target("số " + TextNorm.spellPhone(num), num, num), preset, video, kind, body)
            return
        }
        // Messenger / Telegram: tìm thẳng trong app theo tên
        if (preset != null && preset.preferSearch) {
            chooseChannel(Target(name, null, name), preset, video, kind, body); return
        }
        if (!contacts.hasPermission()) { notInPhonebook(name, preset, video, kind, body, noPermission = true); return }
        val list = contacts.find(name)
        val onContact: (Contact) -> Unit = { c ->
            chooseNumber(c) { num -> chooseChannel(Target(c.name, num, name), preset, video, kind, body) }
        }
        when {
            list.isEmpty() -> notInPhonebook(name, preset, video, kind, body)
            list.size == 1 -> onContact(list[0])
            else -> pickFrom(list.take(5), { it.name }, "Có ${minOf(5, list.size)} người gần giống $name:", onContact)
        }
    }

    /** Không có trong danh bạ máy: đề nghị tìm trong các app (Zalo, Messenger...). */
    private fun notInPhonebook(name: String, preset: Channel?, video: Boolean, kind: Kind, body: String?, noPermission: Boolean = false) {
        val apps = Channels.installed(ctx).filter { it.searchByName && supports(it, kind, video) }
        val why = if (noPermission) "Mình chưa có quyền đọc danh bạ máy." else "Không có $name trong danh bạ máy."
        val t = Target(name, null, name)
        when {
            preset != null && preset in apps -> go(preset, t, video, kind, body)
            apps.isEmpty() -> say("$why Máy cũng chưa có app nào như Zalo hay Messenger để tìm.")
            apps.size == 1 -> { say("$why Mình tìm trên ${apps[0].name} nhé.", then = { go(apps[0], t, video, kind, body) }) }
            else -> ask("$why Bạn muốn tìm trên ${Channels.spokenList(apps)}?") { _, a ->
                val ch = pickChannel(a, apps)
                if (ch == null) false else { go(ch, t, video || a.contains("video"), kind, body); true }
            }
        }
    }

    private fun supports(c: Channel, kind: Kind, video: Boolean) = when (kind) {
        Kind.CALL -> if (video) c.canVideo else c.canCall
        Kind.MSG -> c.canMessage
    }

    /** Hiểu câu trả lời chọn kênh: theo tên app, theo số thứ tự, hoặc "điện thoại/SIM". */
    private fun pickChannel(answer: String, options: List<Channel>): Channel? {
        Channels.findApp(answer)?.let { if (it in options) return it }
        val num = TextNorm.firstNumber(answer)
        if (num != null && num in 1..options.size && rx("(so|thu|cach|cai)\\s").containsMatchIn("$answer ")) return options[num - 1]
        if (Channels.meansSim(answer)) options.firstOrNull { it.isSim }?.let { return it }
        if (num != null && num in 1..options.size) return options[num - 1]
        return null
    }

    /** Bước 2: liệt kê mọi cách liên lạc có trên máy và hỏi người dùng. */
    private fun chooseChannel(t: Target, preset: Channel?, video: Boolean, kind: Kind, body: String?) {
        val options = Channels.installed(ctx).filter { supports(it, kind, video) && (!it.isSim || t.number != null) }
        if (preset != null) {
            if (preset.isSim && t.number != null && supports(preset, kind, video)) { go(preset, t, video, kind, body); return }
            if (preset in options) { go(preset, t, video, kind, body); return }
            if (!preset.isSim) say("Máy chưa cài ${preset.name}.")
        }
        when (options.size) {
            0 -> say("Không có cách nào để ${if (kind == Kind.CALL) "gọi" else "nhắn"} cho ${t.display}.")
            1 -> go(options[0], t, video, kind, body)
            else -> {
                val verb = if (kind == Kind.CALL) (if (video) "Gọi video" else "Gọi") else "Nhắn"
                val sim = if (kind == Kind.CALL) "số điện thoại" else "tin nhắn SMS"
                ask("$verb cho ${t.display} bằng ${Channels.spokenList(options, sim)}?") { _, a ->
                    val ch = pickChannel(a, options)
                    if (ch == null) false else { go(ch, t, video || a.contains("video"), kind, body); true }
                }
            }
        }
    }

    /** Bước 3: thực hiện. */
    private fun go(ch: Channel, t: Target, video: Boolean, kind: Kind, body: String?) {
        if (kind == Kind.CALL) {
            if (ch.isSim) phoneCall(t.display, t.number!!)
            else appRun(ch, t, if (video) ControlAccessibilityService.AppAction.VIDEO else ControlAccessibilityService.AppAction.CALL, null)
        } else askBody(ch, t, body)
    }

    private fun phoneCall(name: String, number: String) {
        say("Đang gọi $name.", then = {
            val r = actions.callPhone(number)
            if (r.isNotBlank()) say(r)
        })
    }

    /** Mở app (bằng link theo số, hoặc mở app rồi tìm theo tên) và để Trợ năng bấm tiếp. */
    private fun appRun(ch: Channel, t: Target, action: ControlAccessibilityService.AppAction, body: String?) {
        val pkg = ch.pkg ?: return
        val verb = when (action) {
            ControlAccessibilityService.AppAction.CALL -> "gọi"
            ControlAccessibilityService.AppAction.VIDEO -> "gọi video"
            ControlAccessibilityService.AppAction.MESSAGE -> "nhắn cho"
        }
        val useLink = t.number != null && ch.phoneLink != null && !ch.preferSearch
        val searchName = if (useLink) null else t.searchName
        val intro = if (useLink) "Đang mở ${ch.name} để $verb ${t.display}."
        else "Đang mở ${ch.name}, tìm $searchName rồi ${verb.removeSuffix(" cho")}${if (action == ControlAccessibilityService.AppAction.MESSAGE) " tin" else ""}."
        say(intro, then = {
            val opened = if (useLink) actions.openByLink(ch.phoneLink!!(t.number!!), pkg) else actions.launchPackage(pkg)
            if (!opened) { say("Không mở được ${ch.name}."); return@say }
            val svc = ControlAccessibilityService.instance
            if (svc == null) {
                say("Mình đã mở ${ch.name}. Cần bật Trợ năng thì mình mới tự tìm người và bấm nút được.")
                return@say
            }
            svc.startAppTask(pkg, action, searchName, body) { ok, reason ->
                if (ok) {
                    if (action == ControlAccessibilityService.AppAction.MESSAGE) say("Đã gửi ${ch.name} cho ${t.display}.")
                    else AssistantBus.log("Đã bấm nút gọi trong ${ch.name}")
                } else say(when (reason) {
                    "search" -> "Mình chưa thấy ô tìm kiếm trong ${ch.name}. Bạn nói \"bấm vào tìm kiếm\" rồi \"nhập ${t.searchName}\" nhé."
                    "result" -> "Không tìm thấy ${t.searchName} trong ${ch.name}. Bạn nói \"bấm vào\" kèm tên người đó nhé."
                    else -> if (action == ControlAccessibilityService.AppAction.MESSAGE)
                        "Mình mở ${ch.name} rồi nhưng chưa gửi được. Bạn nói \"nhập\" kèm nội dung, rồi \"bấm vào gửi\" nhé."
                    else "Mình mở ${ch.name} rồi nhưng chưa thấy nút gọi. Bạn nói \"bấm vào gọi\" nhé."
                }, expectReply = true)
            }
        })
    }

    // ------------------------------------------------------------------ Nhắn tin

    private fun askBody(ch: Channel, t: Target, body: String?) {
        if (body.isNullOrBlank()) {
            ask("Bạn muốn nhắn gì cho ${t.display}?") { o, _ ->
                if (o.isBlank()) false else { confirmSend(ch, t, o); true }
            }
        } else confirmSend(ch, t, body)
    }

    private fun confirmSend(ch: Channel, t: Target, body: String) {
        val via = if (ch.isSim) "tin nhắn" else ch.name
        ask("Gửi $via cho ${t.display}: \"$body\". Gửi nhé?") { o, _ ->
            when (TextNorm.yesNo(o)) {
                true -> { send(ch, t, body); true }
                false -> {
                    ask("Bạn muốn nói lại nội dung không? Nếu có thì đọc nội dung mới, không thì nói thôi.") { o2, _ ->
                        if (TextNorm.yesNo(o2) == false) { say("Đã hủy, không gửi."); true }
                        else { confirmSend(ch, t, o2); true }
                    }
                    true
                }
                null -> false
            }
        }
    }

    private fun send(ch: Channel, t: Target, body: String) {
        if (ch.isSim) {
            val r = actions.sendSms(t.number!!, body)
            say(r.ifBlank { "Đã gửi tin nhắn cho ${t.display}." })
        } else appRun(ch, t, ControlAccessibilityService.AppAction.MESSAGE, body)
    }

    // ------------------------------------------------------------------ Chuyển tiền

    /** Hiểu số tiền: "500 nghìn", "2 triệu", "1 triệu rưỡi", "200k", "1.500.000 đồng". Trả về (số tiền, vị trí). */
    private fun parseAmount(norm: String): Pair<Long, IntRange>? {
        val re = rx("(\\d+(?:[.,]\\d+)*)\\s*(ty|trieu|tr|cu|nghin|ngan|k|dong|d|vnd)?(?:\\s+(ruoi|\\d+(?:\\s*(?:nghin|ngan|k))?))?\\b")
        for (m in re.findAll(norm)) {
            val numStr = m.groupValues[1]
            val unit = m.groupValues[2]
            val value: Double = if (Regex("^\\d{1,3}([.,]\\d{3})+$").matches(numStr)) numStr.replace(".", "").replace(",", "").toDouble()
            else numStr.replace(",", ".").toDoubleOrNull() ?: continue
            val mul = when (unit) {
                "ty" -> 1_000_000_000.0
                "trieu", "tr", "cu" -> 1_000_000.0
                "nghin", "ngan", "k" -> 1_000.0
                else -> 1.0
            }
            if (unit.isBlank() && value < 1000) continue   // "cho Lan 2" không phải số tiền
            var total = value * mul
            val extra = m.groupValues[3]
            if (extra == "ruoi") total += mul / 2
            else if (extra.isNotBlank() && mul >= 1_000_000) {
                val x = Regex("\\d+").find(extra)?.value?.toDoubleOrNull() ?: 0.0
                total += if (Regex("(nghin|ngan|k)").containsMatchIn(extra)) x * 1000 else x * mul / 10   // "1 triệu 5" = 1,5 triệu
            }
            return total.toLong() to m.range
        }
        return null
    }

    private fun speakMoney(v: Long): String {
        val ty = v / 1_000_000_000; val tr = (v / 1_000_000) % 1000; val ng = (v / 1000) % 1000; val d = v % 1000
        val parts = mutableListOf<String>()
        if (ty > 0) parts += "$ty tỷ"
        if (tr > 0) parts += "$tr triệu"
        if (ng > 0) parts += "$ng nghìn"
        if (d > 0) parts += "$d"
        return parts.joinToString(" ") + " đồng"
    }

    private fun transfer(rest: String) {
        val norm = TextNorm.norm(rest)
        val amount = parseAmount(norm)
        var who = rest
        if (amount != null) who = TimeParser.removeSpans(rest, listOf(amount.second))
        // Tên app nếu người dùng nói luôn: "chuyển tiền bằng MoMo cho Lan"
        val apps = PaymentApps.installed(ctx)
        var preset: PaymentApps.App? = null
        rx("\\s*(?:bang|qua|tren|dung)\\s+(.+?)(?=\\s+(?:cho|toi)\\s|$)").find(TextNorm.norm(who))?.let { mm ->
            val w = TextNorm.clean(mm.groupValues[1])
            preset = apps.firstOrNull { TextNorm.norm(it.label).contains(w) || w.contains(TextNorm.clean(TextNorm.norm(it.label))) }
            if (preset != null) who = TextNorm.clean(who.removeRange(mm.range))
        }
        who = TextNorm.clean(who)
        rx("^(?:cho|toi|den|vao)\\s+").find(TextNorm.norm(who))?.let { who = who.substring(it.range.last + 1) }
        who = cleanTarget(rx("\\s+(so tien|tien|dong)$").find(TextNorm.norm(who))?.let { who.substring(0, it.range.first) } ?: who)

        if (apps.isEmpty()) { say("Máy chưa có ứng dụng ngân hàng hay ví điện tử nào."); return }
        val open: (PaymentApps.App) -> Unit = { a -> openPayment(a, who, amount?.first) }
        val p = preset
        when {
            p != null -> open(p)
            apps.size == 1 -> open(apps[0])
            else -> {
                val shown = apps.take(6)
                val names = shown.map { it.label }
                val list = names.dropLast(1).joinToString(", ") + " hay " + names.last()
                ask("Bạn muốn chuyển bằng $list?") { _, a ->
                    val ans = TextNorm.clean(a)
                    var idx = shown.indexOfFirst { val l = TextNorm.clean(TextNorm.norm(it.label)); l.contains(ans) || ans.contains(l) }
                    if (idx < 0) shown.withIndex().maxByOrNull { TextNorm.similarity(TextNorm.norm(it.value.label), ans) }
                        ?.takeIf { TextNorm.similarity(TextNorm.norm(it.value.label), ans) >= 0.55 }?.let { idx = it.index }
                    if (idx < 0) TextNorm.firstNumber(ans)?.takeIf { it in 1..shown.size }?.let { idx = it - 1 }
                    if (idx < 0) false else { open(shown[idx]); true }
                }
            }
        }
    }

    private fun openPayment(app: PaymentApps.App, who: String, amount: Long?) {
        var extra = ""
        if (who.isNotBlank() && contacts.hasPermission()) {
            val found = contacts.find(who)
            if (found.size == 1 && found[0].numbers.isNotEmpty()) {
                actions.copyToClipboard("Số điện thoại", found[0].numbers[0])
                extra = " Số điện thoại của ${found[0].name} đã được sao chép, bạn dán vào ô người nhận."
            }
        }
        val what = listOfNotNull(amount?.let { speakMoney(it) }, who.ifBlank { null }?.let { "cho $it" }).joinToString(" ")
        say("Đang mở ${app.label}.", then = {
            if (!actions.launchPackage(app.pkg)) { say("Không mở được ${app.label}."); return@say }
            say("Để an toàn, bạn tự đăng nhập, kiểm tra và xác nhận chuyển ${what.ifBlank { "tiền" }} nhé.$extra")
        })
    }

    // ------------------------------------------------------------------ Nhắc nhở, báo thức, hẹn giờ

    private fun reminder(orig: String, triggerRange: IntRange) {
        val t = TimeParser.parse(orig)
        var content = TimeParser.removeSpans(orig, t.spans + listOf(triggerRange))
        content = trimConnectors(content)
        when {
            content.isBlank() && t.millis == null ->
                ask("Bạn muốn mình nhắc việc gì?") { o, _ ->
                    val t2 = TimeParser.parse(o)
                    val c2 = trimConnectors(TimeParser.removeSpans(o, t2.spans))
                    if (c2.isBlank()) false else {
                        if (t2.millis != null) createReminder(c2, t2) else askReminderTime(c2); true
                    }
                }
            content.isBlank() -> ask("Bạn muốn mình nhắc việc gì?") { o, _ ->
                if (o.isBlank()) false else { createReminder(trimConnectors(o), t); true }
            }
            t.millis == null -> askReminderTime(content)
            else -> createReminder(content, t)
        }
    }

    private fun askReminderTime(content: String) {
        ask("Nhắc \"$content\" lúc mấy giờ?") { o, _ ->
            val t = TimeParser.parse(o)
            if (t.millis == null) {
                // Cho phép nói "10 phút" mà không có chữ "sau"/"nữa"
                val t2 = TimeParser.parse("sau $o")
                if (t2.millis == null) false else { createReminder(content, t2); true }
            } else { createReminder(content, t); true }
        }
    }

    private fun trimConnectors(s: String): String {
        var r = TextNorm.clean(s)
        val pre = rx("^(la|ve viec|ve|rang|de|vao|luc|nhe|nha|toi|cho toi|minh|cho minh|em|phai)\\s+")
        val suf = rx("\\s+(nhe|nha|nhe ban|di|vao|luc|nay|voi|giup toi|giup minh)$")
        repeat(4) {
            pre.find(TextNorm.norm(r))?.let { r = TextNorm.clean(r.substring(it.range.last + 1)) }
            suf.find(TextNorm.norm(r))?.let { r = TextNorm.clean(r.substring(0, it.range.first)) }
        }
        return r
    }

    private fun createReminder(content: String, t: TimeParser.Result) {
        val time = t.millis ?: return
        val exact = ReminderStore.add(ctx, time, content)
        val whenText = if (t.durationSec != null)
            "sau ${TimeParser.describeDuration(t.durationSec)}, lúc ${TimeParser.describe(time)}"
        else "lúc ${TimeParser.describe(time)}"
        var msg = "Đã tạo nhắc nhở: $content, $whenText."
        if (!exact) msg += " Lưu ý: chưa cấp quyền nhắc đúng giờ nên có thể trễ vài phút."
        say(msg)
    }

    private fun alarm(orig: String) {
        val t = TimeParser.parse(orig)
        if (t.millis == null) {
            ask("Đặt báo thức lúc mấy giờ?") { o, _ ->
                val t2 = TimeParser.parse(o)
                if (t2.millis == null) false else { setAlarmAt(t2.millis); true }
            }
            return
        }
        setAlarmAt(t.millis)
    }

    private fun setAlarmAt(millis: Long) {
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        val h = c.get(Calendar.HOUR_OF_DAY)
        val mi = c.get(Calendar.MINUTE)
        // Ứng dụng Đồng hồ chỉ đặt được "lần tới của h:m". Nếu ngày muốn đặt xa hơn thì dùng nhắc nhở của app.
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, mi); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (!after(Calendar.getInstance())) add(Calendar.DAY_OF_MONTH, 1)
        }
        val whenText = TimeParser.describe(millis)
        if (Math.abs(next.timeInMillis - millis) < 60_000 && actions.setAlarm(h, mi, null)) {
            say("Đã đặt báo thức lúc $whenText.")
        } else {
            ReminderStore.add(ctx, millis, "Báo thức")
            say("Đã đặt báo thức lúc $whenText.")
        }
    }

    private fun timer(rest: String) {
        // "hẹn giờ 5h30 sáng mai" là báo thức, "hẹn giờ 5 phút" là đếm ngược
        if (rest.isNotBlank()) {
            val abs = TimeParser.parse(rest)
            if (abs.millis != null && abs.durationSec == null) { setAlarmAt(abs.millis); return }
        }
        val t = if (rest.isBlank()) null else TimeParser.parse("sau $rest").durationSec
        if (t == null) {
            ask("Hẹn giờ bao lâu?") { o, _ ->
                val d = TimeParser.parse("sau $o").durationSec
                if (d == null) false else { startTimer(d); true }
            }
            return
        }
        startTimer(t)
    }

    private fun startTimer(sec: Long) {
        if (actions.setTimer(sec.toInt())) say("Đã hẹn giờ ${TimeParser.describeDuration(sec)}.")
        else say("Máy không có ứng dụng đồng hồ hỗ trợ hẹn giờ.")
    }

    companion object {
        const val HELP = "Bạn có thể nói: Gọi cho mẹ. Gọi Zalo cho anh Nam. Gọi Messenger cho Lộc. Chuyển tiền cho Lan 500 nghìn. Nhắn tin cho Lan là tối nay về muộn. " +
            "Nhắc tôi uống thuốc lúc 8 giờ tối. Nhắc tôi gọi lại sau 15 phút. Hẹn giờ 5 giờ 30 sáng mai. Hẹn giờ 5 phút. " +
            "Mở Zalo. Mở nhạc Sơn Tùng. Chỉ đường đến chợ Bến Thành. Bật đèn pin. Tăng âm lượng. Mấy giờ rồi. Pin còn bao nhiêu. " +
            "Quay lại. Về màn hình chính. Mở thông báo. Cuộn xuống. Bấm vào chữ bất kỳ trên màn hình. Đọc màn hình. Nghe máy. Tắt máy."
    }
}
