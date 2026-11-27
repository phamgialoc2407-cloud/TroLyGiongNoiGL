package vn.trolygiongnoi.app

import java.text.Normalizer

/**
 * Xử lý chuỗi tiếng Việt.
 *
 * norm() bỏ dấu + viết thường NHƯNG GIỮ NGUYÊN ĐỘ DÀI chuỗi (mỗi ký tự -> đúng 1 ký tự),
 * nên vị trí tìm được trên chuỗi đã bỏ dấu dùng được để cắt chuỗi gốc có dấu.
 * Ví dụ: "Gọi cho Mẹ" -> "goi cho me", khớp "cho " ở vị trí 4 thì cắt chuỗi gốc từ 8 được "Mẹ".
 */
object TextNorm {

    fun nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC).trim()

    /** Viết thường, giữ dấu, giữ độ dài. */
    fun lower(s: String): String {
        val chars = CharArray(s.length)
        for (i in s.indices) chars[i] = s[i].lowercaseChar()
        return String(chars)
    }

    /** Bỏ dấu, viết thường, giữ độ dài. */
    fun norm(s: String): String {
        val chars = CharArray(s.length)
        for (i in s.indices) chars[i] = baseChar(s[i])
        return String(chars)
    }

    private fun baseChar(c: Char): Char {
        if (c == 'đ' || c == 'Đ') return 'd'
        val lower = c.lowercaseChar()
        if (lower.code < 128) return lower
        val decomposed = Normalizer.normalize(lower.toString(), Normalizer.Form.NFD)
        for (ch in decomposed) {
            if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) return ch
        }
        return lower
    }

    /** Gộp khoảng trắng, bỏ dấu câu ở hai đầu. */
    fun clean(s: String): String =
        s.replace(Regex("\\s+"), " ").trim().trim('.', ',', '!', '?', ';', ':', '"', '\'').trim()

    /** Số điện thoại: chỉ giữ chữ số, đổi +84 / 84 thành 0. */
    fun phoneDigits(raw: String): String {
        var d = raw.filter { it.isDigit() || it == '+' }
        if (d.startsWith("+84")) d = "0" + d.substring(3)
        d = d.filter { it.isDigit() }
        if (d.startsWith("84") && d.length == 11) d = "0" + d.substring(2)
        return d
    }

    /** Đọc số điện thoại cho dễ nghe: "0912 345 678". */
    fun spellPhone(phone: String): String {
        val d = phoneDigits(phone)
        return d.chunked(3).joinToString(" ") { it.toCharArray().joinToString(" ") }
    }

    /** Chuỗi số viết bằng chữ (cho câu trả lời lựa chọn): "hai" -> 2. */
    private val numberWords = linkedMapOf(
        "mot tram" to 100,
        "chin muoi" to 90, "tam muoi" to 80, "bay muoi" to 70, "sau muoi" to 60,
        "nam muoi" to 50, "bon muoi" to 40, "ba muoi" to 30, "hai muoi" to 20,
        "muoi lam" to 15, "muoi nam" to 15, "muoi" to 10,
        "nhat" to 1, "mot" to 1, "hai" to 2, "ba" to 3, "bon" to 4, "tu" to 4,
        "nam" to 5, "lam" to 5, "sau" to 6, "bay" to 7, "tam" to 8, "chin" to 9
    )

    /** Regex nhóm số (chữ số hoặc chữ), dùng trong các regex khác. Đã bỏ dấu. */
    val NUM: String = "(\\d+|" + numberWords.keys.joinToString("|") { it.replace(" ", "\\s+") } + ")"

    fun numberValue(token: String): Int? {
        val t = token.trim().replace(Regex("\\s+"), " ")
        t.toIntOrNull()?.let { return it }
        return numberWords[t]
    }

    /** Tìm số đầu tiên trong câu trả lời (ví dụ "số hai", "người thứ 3"). */
    fun firstNumber(normText: String): Int? {
        Regex("\\d+").find(normText)?.let { return it.value.toIntOrNull() }
        val m = Regex("\\b$NUM\\b").find(normText) ?: return null
        return numberValue(m.value)
    }

    /** Khoảng cách Levenshtein để so tên gần đúng. */
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    fun similarity(a: String, b: String): Double {
        val m = maxOf(a.length, b.length)
        if (m == 0) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / m
    }

    // ---- Trả lời có / không: so trên chuỗi CÓ DẤU vì "đúng" và "dừng" đều thành "dung" khi bỏ dấu ----
    private val noWords = listOf("không", "khong", "thôi", "hủy", "huỷ", "dừng", "sai", "đừng", "no", "chưa")
    private val yesWords = listOf(
        "có", "đúng", "ok", "oke", "okay", "ừ", "ờ", "vâng", "dạ", "gửi", "đồng ý", "chắc chắn",
        "được", "gọi đi", "yes", "chuẩn", "phải", "làm đi", "xác nhận"
    )

    /** true = có, false = không, null = không rõ. */
    fun yesNo(original: String): Boolean? {
        val l = lower(nfc(original))
        if (noWords.any { l.startsWith(it) } || l.contains("không phải") || l.contains("không gửi")) return false
        if (yesWords.any { l.startsWith(it) || l.endsWith(it) }) return true
        return null
    }
}
