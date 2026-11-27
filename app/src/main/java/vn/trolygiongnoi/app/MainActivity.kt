package vn.trolygiongnoi.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity(), AssistantBus.UiListener {

    private lateinit var txtState: TextView
    private lateinit var txtHeard: TextView
    private lateinit var txtLog: TextView
    private lateinit var txtSetup: TextView
    private lateinit var swWake: Switch
    private lateinit var swMute: Switch
    private lateinit var edtWake: EditText

    private val runtimePerms: Array<String>
        get() {
            val l = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.SEND_SMS,
                Manifest.permission.ANSWER_PHONE_CALLS,
            )
            if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.POST_NOTIFICATIONS
            return l.toTypedArray()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        txtState = findViewById(R.id.txtState)
        txtHeard = findViewById(R.id.txtHeard)
        txtLog = findViewById(R.id.txtLog)
        txtSetup = findViewById(R.id.txtSetup)
        swWake = findViewById(R.id.swWake)
        swMute = findViewById(R.id.swMuteBeep)
        edtWake = findViewById(R.id.edtWake)

        val prefs = AssistantService.prefs(this)
        edtWake.setText(AssistantService.wakeWord(this))
        edtWake.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val w = s?.toString()?.trim().orEmpty()
                if (w.length >= 2) prefs.edit().putString("wake_word", w).apply()
            }
        })
        swMute.isChecked = AssistantService.muteBeep(this)
        swMute.setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("mute_beep", on).apply() }

        swWake.isChecked = AssistantService.wakeMode(this)
        swWake.setOnCheckedChangeListener { _, on ->
            if (on && !hasMic()) { swWake.isChecked = false; requestPerms(); return@setOnCheckedChangeListener }
            AssistantService.send(this, if (on) AssistantService.ACTION_WAKE_ON else AssistantService.ACTION_WAKE_OFF)
        }

        findViewById<Button>(R.id.btnMic).setOnClickListener { startListening() }
        findViewById<Button>(R.id.btnPerms).setOnClickListener { requestPerms() }
        findViewById<Button>(R.id.btnAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { askIgnoreBattery() }
        findViewById<Button>(R.id.btnAlarm).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 31) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
        }
        findViewById<Button>(R.id.btnWriteSettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }
        findViewById<Button>(R.id.btnHelp).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Câu lệnh mẫu")
                .setMessage(HELP_TEXT)
                .setPositiveButton("OK", null)
                .show()
        }

        if (!hasMic()) requestPerms()
        ReminderStore.ensureChannel(this)
        AssistantBus.history().asReversed().forEach { appendLog(it) }
        handleAssistIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAssistIntent(intent)
    }

    /** Mở bằng nút trợ lý / nút tai nghe: nghe lệnh luôn. */
    private fun handleAssistIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_ASSIST || i?.action == Intent.ACTION_VOICE_COMMAND) startListening()
    }

    override fun onResume() {
        super.onResume()
        AssistantBus.ui = this
        refreshSetup()
        // Bật lại chế độ rảnh tay nếu đã bật mà dịch vụ bị hệ thống tắt
        if (AssistantService.wakeMode(this) && !AssistantService.running && hasMic()) {
            AssistantService.send(this, AssistantService.ACTION_WAKE_ON)
        }
    }

    override fun onPause() {
        super.onPause()
        if (AssistantBus.ui === this) AssistantBus.ui = null
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startListening() {
        if (!hasMic()) { requestPerms(); return }
        txtHeard.text = ""
        AssistantService.send(this, AssistantService.ACTION_LISTEN)
    }

    private fun requestPerms() {
        val missing = runtimePerms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { refreshSetup(); return }
        requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshSetup()
    }

    @SuppressLint("BatteryLife")
    private fun askIgnoreBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } else {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
    }

    private fun refreshSetup() {
        fun mark(ok: Boolean) = if (ok) "✅" else "❌"
        val permsOk = runtimePerms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        val exactOk = Build.VERSION.SDK_INT < 31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        val batteryOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        txtSetup.text = buildString {
            append("${mark(permsOk)} Quyền micro, danh bạ, gọi, SMS\n")
            append("${mark(ControlAccessibilityService.isOn)} Trợ năng (bấm nút, Zalo tự gọi)\n")
            append("${mark(Settings.canDrawOverlays(this@MainActivity))} Hiển thị trên ứng dụng khác\n")
            append("${mark(batteryOk)} Không tối ưu pin\n")
            append("${mark(exactOk)} Nhắc nhở đúng giờ\n")
            append("${mark(Settings.System.canWrite(this@MainActivity))} Chỉnh độ sáng (tùy chọn)")
        }
    }

    // ------------------------------------------------------------------ AssistantBus.UiListener

    override fun onState(state: String) { txtState.text = state }
    override fun onHeard(text: String) { txtHeard.text = text }
    override fun onLog(line: String) { appendLog(line) }

    private fun appendLog(line: String) {
        val cur = txtLog.text.toString()
        txtLog.text = (line + "\n" + cur).take(6000)
    }

    companion object {
        val HELP_TEXT = """
            📞 GỌI ĐIỆN
            • Gọi cho mẹ  → mình liệt kê: số điện thoại, Zalo, Messenger, WhatsApp...
            • Gọi Zalo cho anh Nam / Gọi video Zalo cho Lan / Gọi Messenger cho Lộc
            • Gọi cho chị Hoa bằng số điện thoại
            • Gọi 0912345678
            • Nghe máy / Tắt máy

            💬 NHẮN TIN
            • Nhắn tin cho Lan là tối nay anh về muộn
            • Nhắn Zalo cho Tuấn nội dung mai họp lúc 8 giờ
            • Nhắn Messenger cho Lộc là đi cà phê

            💸 CHUYỂN TIỀN
            • Chuyển tiền cho Lan 500 nghìn → mình hỏi dùng MoMo, MB Bank hay app nào
            • Mình mở app và chép số người nhận, bạn tự xác nhận
            • Nhắn tin cho mẹ  → mình hỏi nội dung rồi đọc lại để xác nhận

            ⏰ NHẮC NHỞ, BÁO THỨC
            • Nhắc tôi uống thuốc lúc 8 giờ tối
            • Nhắc tôi gọi cho khách sau 15 phút
            • Nhắc tôi đi họp 9 giờ sáng mai / thứ hai
            • Tôi có nhắc nhở gì? / Xóa nhắc nhở
            • Hẹn giờ 5h30 sáng mai / 5h30 chiều mai (= 17h30) / Hẹn giờ 5 phút

            📱 ỨNG DỤNG, MÁY
            • Mở Zalo / Mở Facebook / Mở camera
            • Mở nhạc Sơn Tùng / Bài tiếp theo / Tạm dừng
            • Chỉ đường đến chợ Bến Thành
            • Tìm kiếm thời tiết Hà Nội
            • Bật đèn pin / Tắt đèn pin
            • Tăng âm lượng / Chế độ rung / Giảm độ sáng
            • Bật Wi-Fi / Bật Bluetooth (mở cài đặt rồi nói "bấm vào Wi-Fi")
            • Mấy giờ rồi / Hôm nay thứ mấy / Pin còn bao nhiêu

            🖐 ĐIỀU KHIỂN MÀN HÌNH (cần bật Trợ năng)
            • Quay lại / Về màn hình chính / Đa nhiệm
            • Mở thông báo / Cài đặt nhanh / Chụp màn hình / Khóa màn hình
            • Cuộn xuống / Cuộn lên
            • Bấm vào <chữ trên màn hình>   (ví dụ: bấm vào Gửi)
            • Nhập <nội dung>   (gõ chữ vào ô đang chọn)
            • Đọc màn hình

            🗣 RẢNH TAY
            • Bật công tắc "Chế độ rảnh tay", rồi nói: "Trợ lý ơi, gọi cho mẹ"
            • "Thôi" / "Hủy" để dừng giữa chừng
        """.trimIndent()
    }
}
