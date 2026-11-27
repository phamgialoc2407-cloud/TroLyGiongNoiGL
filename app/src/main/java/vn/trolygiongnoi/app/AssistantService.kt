package vn.trolygiongnoi.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.SpeechRecognizer

/**
 * Dịch vụ chạy nền giữ micro, TTS và bộ não trợ lý.
 *
 * Hai chế độ:
 *  - Bấm micro: nghe một lệnh (có thể hỏi đáp nhiều lượt) rồi dừng.
 *  - Rảnh tay (wake mode): nghe liên tục, khi nghe thấy từ đánh thức ("trợ lý ơi") thì nhận lệnh.
 */
class AssistantService : Service(), SpeechIO.Listener, Assistant.Output {

    companion object {
        const val ACTION_LISTEN = "vn.trolygiongnoi.app.LISTEN"
        const val ACTION_WAKE_ON = "vn.trolygiongnoi.app.WAKE_ON"
        const val ACTION_WAKE_OFF = "vn.trolygiongnoi.app.WAKE_OFF"
        const val ACTION_STOP = "vn.trolygiongnoi.app.STOP"
        private const val CHANNEL = "assistant"
        private const val NOTIF_ID = 1

        @Volatile var running = false
            private set

        fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        fun wakeWord(ctx: Context) = prefs(ctx).getString("wake_word", "trợ lý ơi") ?: "trợ lý ơi"
        fun wakeMode(ctx: Context) = prefs(ctx).getBoolean("wake_mode", false)
        fun muteBeep(ctx: Context) = prefs(ctx).getBoolean("mute_beep", true)

        fun send(ctx: Context, action: String) {
            val i = Intent(ctx, AssistantService::class.java).setAction(action)
            ctx.startForegroundService(i)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var speech: SpeechIO
    private lateinit var assistant: Assistant
    private lateinit var audio: AudioManager
    private var wakeLock: PowerManager.WakeLock? = null

    private var ready = false
    private var destroyed = false
    private var wakeMode = false
    private var inConversation = false
    private var speakRequested = false
    private var pendingListenAfterReady = false
    private var beepMuted = false
    private var utteranceSeq = 0
    private var clientErrors = 0
    private val afterSpeak = HashMap<String, Pair<Boolean, (() -> Unit)?>>()

    private val wakeRunnable = Runnable { wakeListen() }
    private val idleStop = Runnable { if (!wakeMode && !inConversation) stopSelf() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        audio = getSystemService(AudioManager::class.java)
        speech = SpeechIO(this, this)
        assistant = Assistant(this, this)
        speech.init()
        AssistantBus.speaker = { text -> say(text) }
        AssistantBus.state("Đang khởi động...")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) { stopSelf(); return START_NOT_STICKY }
        when (intent?.action) {
            ACTION_STOP -> {
                setWakeMode(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_WAKE_ON -> setWakeMode(true)
            ACTION_WAKE_OFF -> setWakeMode(false)
            ACTION_LISTEN -> {
                if (ready) startCommandListening() else pendingListenAfterReady = true
            }
            else -> if (wakeMode(this)) setWakeMode(true)   // khởi động lại sau khi bị hệ thống tắt
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            AssistantBus.log("Chưa có quyền micro")
            AssistantBus.state("Cần cấp quyền micro")
            return false
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Trợ lý đang chạy", NotificationManager.IMPORTANCE_LOW))
        }
        return try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(NOTIF_ID, n)
            true
        } catch (e: Exception) {
            AssistantBus.log("Không chạy nền được: ${e.message}")
            false
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AssistantService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val listen = PendingIntent.getService(
            this, 2, Intent(this, AssistantService::class.java).setAction(ACTION_LISTEN), PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (wakeMode) "Đang chờ bạn gọi: \"${wakeWord(this)}\"" else "Trợ lý sẵn sàng"
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Nói lệnh", listen).build())
            .addAction(Notification.Action.Builder(null, "Tắt", stop).build())
            .build()
    }

    private fun refreshNotification() {
        try { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification()) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ Chế độ rảnh tay

    override fun setWakeMode(on: Boolean) {
        wakeMode = on
        prefs(this).edit().putBoolean("wake_mode", on).apply()
        refreshNotification()
        if (on) {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TroLyGiongNoi:wake").apply {
                        setReferenceCounted(false)
                        acquire(12 * 60 * 60 * 1000L)
                    }
            }
            main.removeCallbacks(idleStop)
            if (ready && !inConversation) scheduleWake(300)
            AssistantBus.state("Rảnh tay: chờ \"${wakeWord(this)}\"")
        } else {
            main.removeCallbacks(wakeRunnable)
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
            if (!inConversation) {
                speech.stopListening()
                unmuteBeep()
                AssistantBus.state("Sẵn sàng")
                scheduleIdleStop()
            }
        }
    }

    private fun scheduleWake(delay: Long) {
        main.removeCallbacks(wakeRunnable)
        if (wakeMode && !destroyed) main.postDelayed(wakeRunnable, delay)
    }

    private fun scheduleIdleStop() {
        main.removeCallbacks(idleStop)
        main.postDelayed(idleStop, 90_000)
    }

    private fun wakeListen() {
        if (!wakeMode || inConversation || destroyed || speech.isSpeaking) return
        // Đang trong cuộc gọi: không giành micro
        if (audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION) {
            scheduleWake(3000); return
        }
        if (muteBeep(this) && !audio.isMusicActive && !beepMuted) {
            try { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0); beepMuted = true } catch (_: Exception) {}
        }
        AssistantBus.state("Rảnh tay: chờ \"${wakeWord(this)}\"")
        speech.listen()
    }

    private fun unmuteBeep() {
        if (beepMuted) {
            try { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) } catch (_: Exception) {}
            beepMuted = false
        }
    }

    /** Tìm từ đánh thức trong câu. Trả về phần lệnh phía sau (có thể rỗng) hoặc null nếu không có. */
    private fun afterWakeWord(text: String): String? {
        val o = TextNorm.clean(TextNorm.nfc(text))
        val no = TextNorm.norm(o)
        var w = TextNorm.clean(TextNorm.norm(wakeWord(this)))
        if (w.endsWith(" oi")) w = w.removeSuffix(" oi")
        if (w.isBlank()) return null
        val idx = no.indexOf(w)
        if (idx < 0) return null
        var rest = o.substring(idx + w.length)
        val m = Regex("^\\s*(oi|a|ah)?[\\s,.!]*").find(TextNorm.norm(rest))
        if (m != null) rest = rest.substring(m.range.last + 1)
        return TextNorm.clean(rest)
    }

    // ------------------------------------------------------------------ Hội thoại

    private fun startCommandListening() {
        main.removeCallbacks(wakeRunnable)
        main.removeCallbacks(idleStop)
        unmuteBeep()
        inConversation = true
        speech.stopSpeaking()
        AssistantBus.state("🎤 Đang nghe...")
        speech.listen()
    }

    private fun endConversation() {
        inConversation = false
        assistant.reset()
        if (wakeMode) scheduleWake(500)
        else {
            AssistantBus.state("Sẵn sàng")
            scheduleIdleStop()
        }
    }

    override fun say(text: String, expectReply: Boolean, then: (() -> Unit)?) {
        if (destroyed) return
        speakRequested = true
        inConversation = true
        main.removeCallbacks(wakeRunnable)
        main.removeCallbacks(idleStop)
        unmuteBeep()
        val id = "u${++utteranceSeq}"
        afterSpeak[id] = expectReply to then
        AssistantBus.state("🔊 $text")
        speech.speak(text, id)
    }

    override fun onSpeakDone(utteranceId: String) {
        val (expectReply, then) = afterSpeak.remove(utteranceId) ?: return
        speakRequested = false
        then?.invoke()
        if (speech.isSpeaking || speakRequested) return   // việc "then" lại nói tiếp
        if (expectReply) startCommandListening() else endConversation()
    }

    // ------------------------------------------------------------------ Kết quả nhận dạng

    override fun onReady() {
        ready = true
        if (!speech.recognitionAvailable) {
            AssistantBus.log("Máy không có dịch vụ nhận giọng nói. Hãy cài/cập nhật ứng dụng Google.")
        }
        if (!speech.ttsHasVietnamese) {
            AssistantBus.log("Chưa có giọng đọc tiếng Việt: vào Cài đặt > Chuyển văn bản thành giọng nói, chọn Google và tải tiếng Việt.")
        }
        AssistantBus.state("Sẵn sàng")
        when {
            pendingListenAfterReady -> { pendingListenAfterReady = false; startCommandListening() }
            wakeMode -> scheduleWake(300)
        }
    }

    override fun onPartial(text: String) {
        if (inConversation) AssistantBus.heard(text)
    }

    override fun onResults(alternatives: List<String>) {
        clientErrors = 0
        if (!inConversation) {
            // Đang chờ từ đánh thức
            var command: String? = null
            for (alt in alternatives) {
                command = afterWakeWord(alt)
                if (command != null) break
            }
            if (command == null) { scheduleWake(100); return }
            unmuteBeep()
            inConversation = true
            AssistantBus.heard(command.ifBlank { wakeWord(this) })
            if (command.length < 2) { say("Dạ?", expectReply = true); return }
            runAssistant(listOf(command))
            return
        }
        AssistantBus.heard(alternatives.first())
        runAssistant(alternatives)
    }

    private fun runAssistant(alts: List<String>) {
        speakRequested = false
        assistant.handle(alts)
        // Lệnh thực hiện xong mà không cần nói gì (ví dụ "quay lại", "bài tiếp")
        if (!speakRequested && !speech.isSpeaking) endConversation()
    }

    override fun onListenError(code: Int) {
        if (destroyed) return
        if (!inConversation) {
            val delay = when (code) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 100L
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> 5000L
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { setWakeMode(false); return }
                else -> 1500L
            }
            scheduleWake(delay)
            return
        }
        when (code) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                if (!assistant.onSilence()) {
                    AssistantBus.state("Không nghe thấy gì")
                    endConversation()
                }
            }
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                say("Lỗi mạng. Nhận giọng nói cần Internet, hoặc tải gói tiếng Việt ngoại tuyến trong ứng dụng Google.")
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> say("Ứng dụng chưa có quyền dùng micro.")
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                // Thử lại sau khi tạo lại bộ nhận dạng (tối đa 2 lần)
                if (++clientErrors > 2) {
                    clientErrors = 0
                    say("Không khởi động được bộ nhận giọng nói. Hãy kiểm tra ứng dụng Google trên máy.")
                } else main.postDelayed({ if (inConversation && !speech.isSpeaking) speech.listen() }, 600)
            }
            else -> {
                AssistantBus.log("Lỗi nhận dạng giọng nói, mã $code")
                endConversation()
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        running = false
        main.removeCallbacksAndMessages(null)
        unmuteBeep()
        wakeLock?.let { if (it.isHeld) it.release() }
        AssistantBus.speaker = null
        speech.destroy()
        AssistantBus.state("Đã tắt")
        super.onDestroy()
    }
}
