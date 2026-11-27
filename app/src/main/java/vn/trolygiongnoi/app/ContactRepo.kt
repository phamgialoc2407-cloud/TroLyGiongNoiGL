package vn.trolygiongnoi.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract

/** Một người trong danh bạ, có thể có nhiều số. */
data class Contact(val name: String, val numbers: List<String>)

/**
 * Tìm người trong danh bạ theo tên nói ra (không phân biệt dấu, chấp nhận sai chính tả nhẹ).
 */
class ContactRepo(private val ctx: Context) {

    private var cache: List<Contact> = emptyList()
    private var cacheTime = 0L

    fun hasPermission() =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun all(): List<Contact> {
        if (!hasPermission()) return emptyList()
        val now = System.currentTimeMillis()
        if (cache.isNotEmpty() && now - cacheTime < 60_000) return cache
        val map = LinkedHashMap<String, LinkedHashSet<String>>()
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                val digits = TextNorm.phoneDigits(num)
                if (digits.length < 3) continue
                map.getOrPut(name.trim()) { LinkedHashSet() }.add(digits)
            }
        }
        cache = map.map { Contact(it.key, it.value.toList()) }
        cacheTime = now
        return cache
    }

    /** Danh sách người khớp nhất (đã sắp xếp), rỗng nếu không thấy ai. */
    fun find(spokenName: String): List<Contact> {
        val q = TextNorm.clean(TextNorm.norm(spokenName))
        if (q.isBlank()) return emptyList()
        var res = search(q)
        if (res.isEmpty()) {
            // Bỏ cách xưng hô ở đầu: "chị Lan" -> "Lan" (nếu danh bạ lưu là "Lan")
            val words = q.split(" ")
            if (words.size > 1 && words[0] in HONORIFICS) res = search(words.drop(1).joinToString(" "))
        }
        return res
    }

    private fun search(q: String): List<Contact> {
        val qWords = q.split(" ").filter { it.isNotBlank() }
        val scored = all().mapNotNull { c ->
            val n = TextNorm.clean(TextNorm.norm(c.name))
            val nWords = n.split(" ")
            val score = when {
                n == q -> 100.0
                // Tất cả các từ nói ra đều có trong tên, đúng thứ tự liền nhau
                Regex("(^|\\s)" + Regex.escape(q) + "($|\\s)").containsMatchIn(n) -> 85.0
                qWords.all { it in nWords } -> 70.0
                else -> {
                    val sim = TextNorm.similarity(n, q)
                    // So với từng đoạn của tên có cùng số từ (ví dụ "lan anh" trong "nguyen lan anh")
                    val best = (0..maxOf(0, nWords.size - qWords.size)).maxOfOrNull { i ->
                        TextNorm.similarity(nWords.drop(i).take(qWords.size).joinToString(" "), q)
                    } ?: 0.0
                    val s = maxOf(sim, best)
                    if (s >= 0.78) s * 60 else null
                }
            }
            score?.let { c to it }
        }
        if (scored.isEmpty()) return emptyList()
        val top = scored.maxOf { it.second }
        // Nếu có người khớp chính xác thì chỉ lấy người đó (và trùng tên)
        val cutoff = if (top >= 100.0) 100.0 else top - 15
        return scored.filter { it.second >= cutoff }.sortedByDescending { it.second }.map { it.first }.take(6)
    }

    companion object {
        val HONORIFICS = setOf(
            "anh", "chi", "em", "co", "chu", "bac", "ong", "ba", "thay", "ban", "di", "cau", "mo", "duong", "thim", "bo"
        )
    }
}
