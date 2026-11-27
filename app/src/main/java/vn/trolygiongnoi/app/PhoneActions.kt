package vn.trolygiongnoi.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.view.KeyEvent

/** Các thao tác trên điện thoại. Mỗi hàm trả về câu để đọc lại cho người dùng. */
class PhoneActions(private val ctx: Context) {

    fun has(perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    /**
     * Mở một màn hình/ứng dụng khác.
     * Android 10+ chặn app chạy nền tự mở màn hình; ngoại lệ là khi dịch vụ Trợ năng của app đang bật,
     * nên ưu tiên mở qua ControlAccessibilityService.
     */
    fun launch(intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            val svc = ControlAccessibilityService.instance
            if (svc != null) svc.startActivity(intent) else ctx.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            AssistantBus.log("Không mở được: ${e.message}")
            false
        }
    }

    // ------------------------------------------------------------------ Gọi điện

    fun callPhone(number: String): String {
        val uri = Uri.parse("tel:" + Uri.encode(number))
        return if (has(Manifest.permission.CALL_PHONE)) {
            if (launch(Intent(Intent.ACTION_CALL, uri))) "" else "Không gọi được số này."
        } else {
            launch(Intent(Intent.ACTION_DIAL, uri))
            "Ứng dụng chưa có quyền gọi điện nên mình chỉ mở bàn phím số. Hãy cấp quyền gọi điện trong ứng dụng."
        }
    }

    /** Mở link (ví dụ zalo.me/<số>, wa.me/<số>) bằng đúng app, không được thì để hệ thống chọn. */
    fun openByLink(uri: Uri, pkg: String?): Boolean {
        val i = Intent(Intent.ACTION_VIEW, uri)
        if (pkg != null) {
            i.setPackage(pkg)
            if (launch(i)) return true
            i.setPackage(null)
        }
        return launch(i)
    }

    /** Mở app theo tên gói. */
    fun launchPackage(pkg: String): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return launch(i)
    }

    fun copyToClipboard(label: String, text: String) {
        try {
            ctx.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    fun sendSms(number: String, body: String): String {
        if (!has(Manifest.permission.SEND_SMS)) {
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
            i.putExtra("sms_body", body)
            launch(i)
            return "Ứng dụng chưa có quyền gửi tin nhắn nên mình mở màn hình soạn tin. Hãy cấp quyền SMS trong ứng dụng."
        }
        return try {
            val sm: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            val parts = sm.divideMessage(body)
            sm.sendMultipartTextMessage(number, null, parts, null, null)
            ""
        } catch (e: Exception) {
            "Gửi tin nhắn bị lỗi: ${e.message}"
        }
    }

    @SuppressLint("MissingPermission")
    fun answerCall(): String {
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) return "Chưa có quyền trả lời cuộc gọi."
        return try {
            ctx.getSystemService(TelecomManager::class.java).acceptRingingCall(); ""
        } catch (e: Exception) { "Không nghe máy được." }
    }

    @SuppressLint("MissingPermission")
    fun endCall(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return "Máy này chưa hỗ trợ tắt cuộc gọi bằng giọng nói."
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) return "Chưa có quyền kết thúc cuộc gọi."
        return try {
            @Suppress("DEPRECATION")
            val ok = ctx.getSystemService(TelecomManager::class.java).endCall()
            if (ok) "" else "Không có cuộc gọi nào."
        } catch (e: Exception) { "Không tắt máy được." }
    }

    // ------------------------------------------------------------------ Báo thức, hẹn giờ

    fun setAlarm(hour: Int, minute: Int, label: String?): Boolean {
        val i = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
        }
        return launch(i)
    }

    fun setTimer(seconds: Int): Boolean {
        val i = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            putExtra(AlarmClock.EXTRA_MESSAGE, "Hẹn giờ")
        }
        return launch(i)
    }

    // ------------------------------------------------------------------ Ứng dụng

    data class AppEntry(val label: String, val pkg: String, val norm: String)

    private fun launcherApps(): List<AppEntry> {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0).map {
            val label = it.loadLabel(pm).toString()
            AppEntry(label, it.activityInfo.packageName, TextNorm.clean(TextNorm.norm(label)))
        }.distinctBy { it.pkg }
    }

    /** Tên hay gọi -> các tên có thể có trên máy (tiếng Việt hoặc tiếng Anh) */
    private val aliases = mapOf(
        "cai dat" to listOf("cai dat", "settings", "thiet lap"),
        "may anh" to listOf("may anh", "camera", "may chup anh"),
        "camera" to listOf("camera", "may anh"),
        "danh ba" to listOf("danh ba", "contacts", "lien he"),
        "tin nhan" to listOf("tin nhan", "messages", "messaging", "nhan tin"),
        "dien thoai" to listOf("dien thoai", "phone", "goi dien"),
        "anh" to listOf("anh", "thu vien", "bo suu tap", "gallery", "photos", "album"),
        "thu vien anh" to listOf("thu vien", "bo suu tap", "gallery", "photos", "anh"),
        "may tinh" to listOf("may tinh", "calculator"),
        "dong ho" to listOf("dong ho", "clock"),
        "lich" to listOf("lich", "calendar"),
        "ban do" to listOf("maps", "ban do", "google maps"),
        "cua hang" to listOf("play store", "cua hang play", "cua hang"),
        "fb" to listOf("facebook"),
        "mes" to listOf("messenger"),
        "ghi am" to listOf("ghi am", "recorder", "sound recorder", "voice recorder"),
        "trinh duyet" to listOf("chrome", "trinh duyet", "internet", "browser"),
    )

    /** Trả về tên app đã mở, hoặc null nếu không tìm thấy. */
    fun openApp(spoken: String): String? {
        val q = TextNorm.clean(TextNorm.norm(spoken))
        if (q.isBlank()) return null
        val apps = launcherApps()
        val candidates = aliases[q] ?: listOf(q)
        var best: AppEntry? = null
        var bestScore = 0.0
        for (app in apps) {
            for (c in candidates) {
                val s = when {
                    app.norm == c -> 1.0
                    app.norm.startsWith("$c ") || app.norm.endsWith(" $c") -> 0.9
                    app.norm.contains(c) && c.length >= 3 -> 0.8
                    else -> TextNorm.similarity(app.norm, c)
                }
                if (s > bestScore) { bestScore = s; best = app }
            }
        }
        val app = best ?: return null
        if (bestScore < 0.7) return null
        val i = ctx.packageManager.getLaunchIntentForPackage(app.pkg) ?: return null
        return if (launch(i)) app.label else null
    }

    fun openCamera(): Boolean = launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))

    // ------------------------------------------------------------------ Phần cứng

    fun flashlight(on: Boolean): String {
        return try {
            val cm = ctx.getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "Máy không có đèn flash."
            cm.setTorchMode(id, on)
            if (on) "Đã bật đèn pin." else "Đã tắt đèn pin."
        } catch (e: Exception) {
            "Không điều khiển được đèn pin."
        }
    }

    fun volume(cmd: String): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        try {
            when (cmd) {
                "up" -> repeat(3) { am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0) }
                "down" -> repeat(3) { am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0) }
                "max" -> am.setStreamVolume(stream, am.getStreamMaxVolume(stream), 0)
                "mute" -> {
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    return "Đã chuyển sang chế độ rung."
                }
                "unmute" -> {
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    return "Đã bật lại chuông."
                }
            }
        } catch (e: SecurityException) {
            return "Máy không cho đổi chế độ chuông. Cần cấp quyền Không làm phiền."
        }
        val pct = am.getStreamVolume(stream) * 100 / maxOf(1, am.getStreamMaxVolume(stream))
        return "Âm lượng bây giờ là $pct phần trăm."
    }

    fun brightness(cmd: String): String {
        if (!Settings.System.canWrite(ctx)) {
            launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            return "Mình cần quyền chỉnh cài đặt hệ thống. Hãy bật quyền này rồi nói lại nhé."
        }
        val cr = ctx.contentResolver
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        val cur = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
        val v = when (cmd) {
            "up" -> minOf(255, cur + 60)
            "down" -> maxOf(10, cur - 60)
            "max" -> 255
            "min" -> 10
            else -> cur
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v)
        return "Đã chỉnh độ sáng ${v * 100 / 255} phần trăm."
    }

    fun battery(): String {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        return "Pin còn $pct phần trăm" + if (charging) ", đang sạc." else "."
    }

    /** Mở bảng cài đặt nhanh (Android 10+ không cho app tự bật/tắt Wi-Fi). */
    fun openSettingsPanel(kind: String): Boolean {
        val action = when (kind) {
            "wifi" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            "internet" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_DATA_ROAMING_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "volume" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return launch(Intent(action))
    }

    // ------------------------------------------------------------------ Nhạc, bản đồ, tìm kiếm

    fun media(key: Int) {
        val am = ctx.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    fun playOnYoutube(query: String): Boolean {
        val i = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra(SearchManager.QUERY, query)
        }
        if (launch(i)) return true
        return launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))))
    }

    fun navigate(place: String): Boolean {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place)))
        if (launch(i)) return true
        return launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))))
    }

    fun webSearch(q: String): Boolean {
        val i = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)
        if (launch(i)) return true
        return launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
    }

    companion object {
        const val ZALO_PKG = "com.zing.zalo"
    }
}
