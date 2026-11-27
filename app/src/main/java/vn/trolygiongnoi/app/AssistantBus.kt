package vn.trolygiongnoi.app

import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Kênh liên lạc đơn giản giữa AssistantService, MainActivity và các receiver.
 * Mọi callback được gọi trên main thread.
 */
object AssistantBus {

    interface UiListener {
        fun onState(state: String)
        fun onHeard(text: String)
        fun onLog(line: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val logLines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    var ui: UiListener? = null
        set(value) {
            field = value
            value?.onState(lastState)
        }
    var lastState: String = "Chưa chạy"
        private set

    /** Do AssistantService gán khi đang chạy, để nơi khác nhờ đọc to. */
    var speaker: ((String) -> Unit)? = null

    fun state(s: String) = main.post { lastState = s; ui?.onState(s) }
    fun heard(s: String) = main.post { ui?.onHeard(s) }

    fun log(s: String) = main.post {
        val line = "${fmt.format(Date())}  $s"
        logLines.addFirst(line)
        while (logLines.size > 80) logLines.removeLast()
        ui?.onLog(line)
    }

    fun history(): List<String> = logLines.toList()

    /** Trả về true nếu trợ lý đang chạy và đã nhận đọc. */
    fun speak(text: String): Boolean {
        val s = speaker ?: return false
        main.post { s(text) }
        return true
    }
}
