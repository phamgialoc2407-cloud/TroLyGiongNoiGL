package vn.trolygiongnoi.app

import java.util.Calendar

/**
 * Hiểu thời gian nói bằng tiếng Việt cho nhắc nhở / báo thức / hẹn giờ.
 *
 * Hỗ trợ:
 *  - Tương đối: "sau 10 phút", "15 phút nữa", "nửa tiếng nữa", "2 tiếng rưỡi nữa", "sau 1 giờ 20 phút"
 *  - Giờ cụ thể: "lúc 7 giờ", "7h30", "7:30", "3 giờ rưỡi chiều", "8 giờ kém 15", "9 giờ tối"
 *  - Ngày: "hôm nay", "ngày mai", "sáng mai", "ngày kia/ngày mốt", "thứ hai".."chủ nhật", "ngày 25 tháng 12"
 *
 * Trả về thời điểm (millis) và các đoạn chữ đã dùng (để cắt khỏi nội dung nhắc nhở).
 */
object TimeParser {

    data class Result(
        val millis: Long?,          // null = không thấy thời gian
        val durationSec: Long?,     // khác null nếu là thời gian tương đối ("10 phút nữa")
        val hasExplicitClock: Boolean,
        val spans: List<IntRange>,  // vị trí đã dùng (trên chuỗi gốc)
        val defaultedHour: Boolean = false
    )

    private val NUM = TextNorm.NUM

    // Tương đối: (sau|trong)? N đơn vị (rưỡi | M phút)? (nữa)?
    private val REL = Regex(
        "\\b(sau|trong|khoang)?\\s*$NUM\\s+(giay|phut|tieng|gio)(?:\\s+(ruoi|$NUM\\s+phut))?(\\s+nua)?\\b"
    )
    private val HALF_HOUR = Regex("\\b(sau\\s+|trong\\s+)?nua\\s+(tieng|gio)(\\s+nua)?\\b")

    // Giờ cụ thể (chỉ chấp nhận chữ số cho giờ để tránh nhầm "bây giờ" = "bay gio")
    private val CLOCK = Regex(
        "\\b(?:vao\\s+luc\\s+|luc\\s+|vao\\s+)?(\\d{1,2})\\s*(?:gio|h|:)(?:\\s*(\\d{1,2})(?:\\s*phut)?|\\s*(ruoi)|\\s*kem\\s*(\\d{1,2})(?:\\s*phut)?)?"
    )

    // Buổi: dùng chuỗi CÓ DẤU vì "tối" và "tôi" đều thành "toi" khi bỏ dấu
    private val PERIOD = Regex("(?U)\\b(buổi\\s+)?(sáng|trưa|chiều|tối|đêm|khuya)(\\s+(nay|mai))?\\b")
    private val DAY = Regex("(?U)\\b(ngày\\s+mai|hôm\\s+nay|ngày\\s+kia|ngày\\s+mốt|hôm\\s+sau)\\b")
    private val WEEKDAY = Regex("(?U)\\b(thứ\\s+(hai|ba|tư|năm|sáu|bảy|bẩy|2|3|4|5|6|7)|chủ\\s+nhật)(\\s+(này|tới|tuần\\s+sau|sau))?\\b")
    private val DATE = Regex("(?U)\\bngày\\s+(\\d{1,2})(?:\\s*(?:tháng|/)\\s*(\\d{1,2}))?\\b")

    fun parse(original: String, now: Calendar = Calendar.getInstance()): Result {
        val norm = TextNorm.norm(original)
        val low = TextNorm.lower(original)
        val spans = mutableListOf<IntRange>()

        // ---------- 1. Thời gian tương đối ----------
        HALF_HOUR.find(norm)?.let { m ->
            val prefixed = m.groupValues[1].isNotBlank() || m.groupValues[3].isNotBlank()
            if (prefixed) {
                spans += m.range
                val sec = 30 * 60L
                return Result(now.timeInMillis + sec * 1000, sec, false, spans)
            }
        }
        for (m in REL.findAll(norm)) {
            val prefix = m.groupValues[1]
            val nua = m.groupValues.last()
            if ((prefix.isBlank() || prefix == "khoang") && nua.isBlank()) continue
            val n = TextNorm.numberValue(m.groupValues[2]) ?: continue
            val unit = m.groupValues[3]
            var sec = when (unit) {
                "giay" -> n.toLong()
                "phut" -> n * 60L
                else -> n * 3600L
            }
            val extra = m.groupValues[4]
            if (extra == "ruoi") sec += if (unit == "phut") 30 else 1800
            else if (extra.isNotBlank()) {
                val mm = TextNorm.numberValue(m.groupValues[5])
                if (mm != null) sec += mm * 60L
            }
            spans += m.range
            return Result(now.timeInMillis + sec * 1000, sec, false, spans)
        }

        // ---------- 2. Ngày ----------
        val cal = now.clone() as Calendar
        var dayGiven = false
        DAY.find(low)?.let { m ->
            spans += m.range
            dayGiven = true
            when {
                m.value.contains("mai") || m.value.contains("sau") -> cal.add(Calendar.DAY_OF_MONTH, 1)
                m.value.contains("kia") || m.value.contains("mốt") -> cal.add(Calendar.DAY_OF_MONTH, 2)
            }
        }
        if (!dayGiven) WEEKDAY.find(low)?.let { m ->
            spans += m.range
            dayGiven = true
            val target = when {
                m.value.startsWith("chủ") -> Calendar.SUNDAY
                else -> when (m.groupValues[2]) {
                    "hai", "2" -> Calendar.MONDAY
                    "ba", "3" -> Calendar.TUESDAY
                    "tư", "4" -> Calendar.WEDNESDAY
                    "năm", "5" -> Calendar.THURSDAY
                    "sáu", "6" -> Calendar.FRIDAY
                    else -> Calendar.SATURDAY
                }
            }
            var diff = (target - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7
            if (diff == 0) diff = 7
            if (m.groupValues[3].contains("tuần sau") && diff < 7) diff += 7
            cal.add(Calendar.DAY_OF_MONTH, diff)
        }
        if (!dayGiven) DATE.find(low)?.let { m ->
            val d = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toIntOrNull()
            if (d in 1..31) {
                spans += m.range
                dayGiven = true
                if (mo != null && mo in 1..12) cal.set(Calendar.MONTH, mo - 1)
                cal.set(Calendar.DAY_OF_MONTH, d)
                if (cal.before(now) && cal.get(Calendar.DAY_OF_YEAR) != now.get(Calendar.DAY_OF_YEAR)) {
                    if (mo != null) cal.add(Calendar.YEAR, 1) else cal.add(Calendar.MONTH, 1)
                }
            }
        }

        // ---------- 3. Buổi ----------
        val periodMatch = PERIOD.find(low)
        var period: String? = null
        if (periodMatch != null) {
            period = periodMatch.groupValues[2]
            spans += periodMatch.range
            val after = periodMatch.groupValues[4]
            if (after == "mai" && !dayGiven) { cal.add(Calendar.DAY_OF_MONTH, 1); dayGiven = true }
            if (after == "nay") dayGiven = true
        }

        // ---------- 4. Giờ cụ thể ----------
        val cm = CLOCK.findAll(norm).firstOrNull { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 99
            // tránh nhầm "ngày 25" hoặc số điện thoại
            h in 0..24 && spans.none { it.first <= m.range.first && m.range.first <= it.last }
        }
        if (cm == null) {
            if (!dayGiven && period == null) return Result(null, null, false, emptyList())
            // Có ngày/buổi nhưng không có giờ: chọn giờ mặc định theo buổi
            val h = when (period) {
                "sáng" -> 8; "trưa" -> 12; "chiều" -> 15; "tối" -> 20; "đêm", "khuya" -> 22; else -> 8
            }
            cal.set(Calendar.HOUR_OF_DAY, h); cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            if (!cal.after(now)) cal.add(Calendar.DAY_OF_MONTH, 1)
            return Result(cal.timeInMillis, null, false, spans, defaultedHour = true)
        }
        spans += cm.range
        var hour = cm.groupValues[1].toInt()
        var minute = 0
        when {
            cm.groupValues[2].isNotBlank() -> minute = cm.groupValues[2].toInt().coerceIn(0, 59)
            cm.groupValues[3].isNotBlank() -> minute = 30
            cm.groupValues[4].isNotBlank() -> {
                hour -= 1
                minute = 60 - cm.groupValues[4].toInt().coerceIn(0, 59)
            }
        }
        // "mai" ngay sau giờ: "3 giờ chiều mai"
        if (!dayGiven) {
            val tail = low.substring(minOf(cm.range.last + 1, low.length)).trimStart()
            val tail2 = if (periodMatch != null && periodMatch.range.first > cm.range.last)
                low.substring(minOf(periodMatch.range.last + 1, low.length)).trimStart() else tail
            if (Regex("(?U)^mai\\b").containsMatchIn(tail2)) {
                cal.add(Calendar.DAY_OF_MONTH, 1); dayGiven = true
                val start = low.indexOf("mai", minOf(cm.range.last + 1, low.length))
                if (start >= 0) spans += start until start + 3
            }
        }
        when (period) {
            "sáng" -> if (hour == 12) hour = 0
            "trưa" -> if (hour in 1..4) hour += 12
            "chiều", "tối" -> if (hour in 1..11) hour += 12
            "đêm", "khuya" -> if (hour in 6..11) hour += 12 else if (hour == 12) hour = 0
        }
        if (hour == 24) hour = 0
        cal.set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        if (period == null && !dayGiven && hour in 1..11 && !cal.after(now)) {
            // "lúc 5 giờ" nói lúc 14h -> hiểu là 17h
            val pm = cal.clone() as Calendar
            pm.add(Calendar.HOUR_OF_DAY, 12)
            if (pm.after(now)) return Result(pm.timeInMillis, null, true, spans)
        }
        if (!cal.after(now) && !dayGiven) cal.add(Calendar.DAY_OF_MONTH, 1)
        return Result(cal.timeInMillis, null, true, spans)
    }

    /** Đọc thời điểm thành câu: "15 giờ 30, ngày mai". */
    fun describe(millis: Long, now: Calendar = Calendar.getInstance()): String {
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        val h = c.get(Calendar.HOUR_OF_DAY)
        val m = c.get(Calendar.MINUTE)
        val time = if (m == 0) "$h giờ" else "$h giờ $m"
        val dayDiff = daysBetween(now, c)
        val day = when (dayDiff) {
            0 -> "hôm nay"
            1 -> "ngày mai"
            2 -> "ngày kia"
            else -> "${weekdayName(c)}, ngày ${c.get(Calendar.DAY_OF_MONTH)} tháng ${c.get(Calendar.MONTH) + 1}"
        }
        return "$time $day"
    }

    fun describeDuration(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        val parts = mutableListOf<String>()
        if (h > 0) parts += "$h tiếng"
        if (m > 0) parts += "$m phút"
        if (s > 0 && h == 0L) parts += "$s giây"
        return parts.joinToString(" ").ifBlank { "0 giây" }
    }

    private fun daysBetween(a: Calendar, b: Calendar): Int {
        val x = (a.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val y = (b.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return Math.round((y.timeInMillis - x.timeInMillis) / 86_400_000.0).toInt()
    }

    fun weekdayName(c: Calendar): String = when (c.get(Calendar.DAY_OF_WEEK)) {
        Calendar.MONDAY -> "thứ hai"
        Calendar.TUESDAY -> "thứ ba"
        Calendar.WEDNESDAY -> "thứ tư"
        Calendar.THURSDAY -> "thứ năm"
        Calendar.FRIDAY -> "thứ sáu"
        Calendar.SATURDAY -> "thứ bảy"
        else -> "chủ nhật"
    }

    /** Bỏ các đoạn đã dùng khỏi chuỗi gốc. */
    fun removeSpans(original: String, spans: List<IntRange>): String {
        val keep = BooleanArray(original.length) { true }
        for (r in spans) for (i in r) if (i in keep.indices) keep[i] = false
        val sb = StringBuilder()
        for (i in original.indices) sb.append(if (keep[i]) original[i] else ' ')
        return TextNorm.clean(sb.toString())
    }
}
