package vn.trolygiongnoi.app

import android.content.Context
import android.net.Uri

/**
 * Các "kênh" để gọi / nhắn: SIM của máy và các app liên lạc phổ biến ở Việt Nam.
 * App nào có trên máy thì mới được liệt kê cho người dùng chọn.
 */
data class Channel(
    val id: String,
    val name: String,              // tên đọc cho người dùng
    val pkg: String?,              // null = SIM / app mặc định của máy
    val canCall: Boolean,
    val canVideo: Boolean,
    val canMessage: Boolean,
    val aliases: List<String>,     // cách người dùng có thể gọi tên (đã bỏ dấu)
    /** Link mở cuộc trò chuyện theo số điện thoại (nếu app hỗ trợ). */
    val phoneLink: ((String) -> Uri)? = null,
    /** Có thể tìm người ngay trong app theo tên (dùng Trợ năng). */
    val searchByName: Boolean = false,
    /** Ưu tiên tìm theo tên trong app kể cả khi có số (Messenger không tìm được theo số). */
    val preferSearch: Boolean = false,
) {
    val isSim get() = pkg == null
}

object Channels {

    /** "0912345678" -> "84912345678" */
    private fun intl(phone: String): String {
        val d = TextNorm.phoneDigits(phone)
        return if (d.startsWith("0")) "84" + d.substring(1) else d
    }

    val SIM = Channel(
        "sim", "điện thoại", null, canCall = true, canVideo = false, canMessage = true,
        aliases = listOf("so dien thoai", "dien thoai", "cuoc goi thuong", "goi thuong", "binh thuong", "tin nhan thuong",
            "nhan tin thuong", "di dong", "sdt", "sim", "sms", "tin nhan", "may", "so")
    )

    val ZALO = Channel(
        "zalo", "Zalo", "com.zing.zalo", true, true, true,
        aliases = listOf("zalo", "da lo", "za lo", "dalo", "gia lo"),
        phoneLink = { Uri.parse("https://zalo.me/" + TextNorm.phoneDigits(it)) },
        searchByName = true
    )

    val MESSENGER = Channel(
        "messenger", "Messenger", "com.facebook.orca", true, true, true,
        aliases = listOf("messenger", "mesenger", "met xen gio", "mess", "mes", "facebook", "face", "fb", "phay buc"),
        searchByName = true, preferSearch = true
    )

    val WHATSAPP = Channel(
        "whatsapp", "WhatsApp", "com.whatsapp", true, true, true,
        aliases = listOf("whatsapp", "whats app", "what app", "whatsap", "oat ap", "quat ap"),
        phoneLink = { Uri.parse("https://wa.me/" + intl(it)) },
        searchByName = true
    )

    val TELEGRAM = Channel(
        "telegram", "Telegram", "org.telegram.messenger", true, true, true,
        aliases = listOf("telegram", "te le gram", "tele"),
        searchByName = true, preferSearch = true
    )

    val VIBER = Channel(
        "viber", "Viber", "com.viber.voip", true, true, true,
        aliases = listOf("viber", "vai bo", "vibe"),
        phoneLink = { Uri.parse("viber://chat?number=%2B" + intl(it)) },
        searchByName = true
    )

    val ALL = listOf(SIM, ZALO, MESSENGER, WHATSAPP, TELEGRAM, VIBER)

    /** Regex (đã bỏ dấu) khớp tên bất kỳ app nào, dùng khi phân tích câu lệnh. */
    val APP_WORDS: String = ALL.filter { !it.isSim }.flatMap { it.aliases }
        .sortedByDescending { it.length }.joinToString("|") { it.replace(" ", "\\s+") }

    fun installed(ctx: Context): List<Channel> = ALL.filter { it.isSim || isInstalled(ctx, it.pkg!!) }

    fun isInstalled(ctx: Context, pkg: String) = ctx.packageManager.getLaunchIntentForPackage(pkg) != null

    /** Tìm kênh trong câu nói (đã bỏ dấu). Chỉ tìm tên app, không tìm SIM. */
    fun findApp(norm: String): Channel? {
        for (c in ALL) {
            if (c.isSim) continue
            for (a in c.aliases.sortedByDescending { it.length }) {
                if (Regex("(^|\\s)" + Regex.escape(a) + "($|\\s)").containsMatchIn(norm)) return c
            }
        }
        return null
    }

    /** Câu trả lời có phải là chọn SIM / điện thoại thường không. */
    fun meansSim(norm: String): Boolean =
        SIM.aliases.any { Regex("(^|\\s)" + Regex.escape(it) + "($|\\s)").containsMatchIn(norm) }

    /** "điện thoại, Zalo, Messenger hay WhatsApp" */
    fun spokenList(list: List<Channel>, sim: String = "điện thoại"): String {
        val names = list.map { if (it.isSim) sim else it.name }
        return if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " hay " + names.last()
    }
}

/** Các app ngân hàng / ví điện tử phổ biến ở Việt Nam (có thể bổ sung thêm). */
object PaymentApps {
    private val KNOWN = linkedMapOf(
        "com.mservice.momotransfer" to "MoMo",
        "vn.com.vng.zalopay" to "ZaloPay",
        "com.viettel.viettelpay" to "Viettel Money",
        "vn.vnpay.walletcustomer" to "VNPay",
        "com.mbmobile" to "MB Bank",
        "com.VCB" to "Vietcombank",
        "vn.com.techcombank.bb.app" to "Techcombank",
        "com.vnpay.bidv" to "BIDV",
        "com.vietinbank.ipay" to "VietinBank iPay",
        "com.vnpay.Agribank3g" to "Agribank",
        "mobile.acb.com.vn" to "ACB",
        "com.tpb.mb.gprsandroid" to "TPBank",
        "com.vnpay.vpbankonline" to "VPBank",
        "com.sacombank.ewallet" to "Sacombank",
        "vn.com.msb.smartBanking" to "MSB",
        "com.vib.myvib2" to "MyVIB",
        "com.hdbank.mobilebanking" to "HDBank",
        "com.ocb.omniextra" to "OCB OMNI",
        "vn.shb.mbanking" to "SHB",
        "com.vnpay.SCB" to "SCB",
        "vn.cake.app" to "Cake",
        "vn.timo.app" to "Timo",
        "com.shopeepay.vn" to "ShopeePay",
    )

    /** Từ khóa trong tên app để đoán app có chức năng chuyển tiền. */
    private val KEYWORDS = listOf("bank", "ngan hang", "banking", "pay", "vi dien tu", "momo", "money", "smart ob", "mobile banking")

    data class App(val label: String, val pkg: String)

    fun installed(ctx: Context): List<App> {
        val pm = ctx.packageManager
        val out = LinkedHashMap<String, App>()
        for ((pkg, label) in KNOWN) {
            if (pm.getLaunchIntentForPackage(pkg) != null) out[pkg] = App(label, pkg)
        }
        val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        for (ri in pm.queryIntentActivities(main, 0)) {
            val pkg = ri.activityInfo.packageName
            if (pkg in out || pkg == ctx.packageName) continue
            val label = ri.loadLabel(pm).toString()
            val n = TextNorm.norm(label) + " " + pkg.lowercase()
            if (KEYWORDS.any { n.contains(it) } && !n.contains("google pay") && !n.contains("play")) out[pkg] = App(label, pkg)
        }
        return out.values.toList()
    }
}
