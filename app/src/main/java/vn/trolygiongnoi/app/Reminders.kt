package vn.trolygiongnoi.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class Reminder(val id: Int, val time: Long, val text: String)

/** Lưu nhắc nhở trong SharedPreferences và đặt báo bằng AlarmManager. */
object ReminderStore {
    private const val PREF = "reminders"
    private const val KEY = "list"
    const val ACTION_REMIND = "vn.trolygiongnoi.app.REMIND"
    const val CHANNEL = "reminders"

    fun load(ctx: Context): MutableList<Reminder> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val out = mutableListOf<Reminder>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += Reminder(o.getInt("id"), o.getLong("time"), o.getString("text"))
        }
        return out
    }

    private fun save(ctx: Context, list: List<Reminder>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("time", it.time).put("text", it.text)) }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    /** Tạo nhắc nhở mới. Trả về true nếu đặt được báo chính xác. */
    fun add(ctx: Context, time: Long, text: String): Boolean {
        val list = load(ctx)
        val id = (list.maxOfOrNull { it.id } ?: 0) + 1
        val r = Reminder(id, time, text)
        list += r
        save(ctx, list)
        return schedule(ctx, r)
    }

    fun remove(ctx: Context, id: Int) {
        val list = load(ctx)
        list.removeAll { it.id == id }
        save(ctx, list)
    }

    fun upcoming(ctx: Context): List<Reminder> {
        val now = System.currentTimeMillis()
        return load(ctx).filter { it.time > now }.sortedBy { it.time }
    }

    fun clearAll(ctx: Context): Int {
        val list = load(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java)
        list.forEach { am.cancel(pending(ctx, it)) }
        save(ctx, emptyList())
        return list.size
    }

    private fun pending(ctx: Context, r: Reminder): PendingIntent {
        val i = Intent(ctx, ReminderReceiver::class.java).apply {
            action = ACTION_REMIND
            putExtra("id", r.id)
            putExtra("text", r.text)
        }
        return PendingIntent.getBroadcast(
            ctx, r.id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun schedule(ctx: Context, r: Reminder): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = pending(ctx, r)
        val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        return try {
            if (exactAllowed) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.time, pi)
                true
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.time, pi)
                false
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.time, pi)
            false
        }
    }

    fun rescheduleAll(ctx: Context) {
        val now = System.currentTimeMillis()
        val list = load(ctx)
        val keep = list.filter { it.time > now }
        save(ctx, keep)
        keep.forEach { schedule(ctx, it) }
    }

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            val ch = NotificationChannel(CHANNEL, "Nhắc nhở", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
            )
            ch.enableVibration(true)
            nm.createNotificationChannel(ch)
        }
    }
}

/** Đến giờ: hiện thông báo và đọc to nội dung nhắc nhở. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderStore.ACTION_REMIND) return
        val id = intent.getIntExtra("id", 0)
        val text = intent.getStringExtra("text") ?: "Bạn có một nhắc nhở"
        ReminderStore.remove(context, id)
        ReminderStore.ensureChannel(context)

        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(context, ReminderStore.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Nhắc nhở")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_REMINDER)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(1000 + id, n)
        } catch (_: SecurityException) { /* chưa cấp quyền thông báo */ }

        val spoken = "Nhắc nhở: $text"
        // Nếu trợ lý đang chạy thì nhờ nó đọc, không thì tự tạo TTS tạm.
        if (AssistantBus.speak(spoken)) return
        val result = goAsync()
        val app = context.applicationContext
        var tts: TextToSpeech? = null
        tts = TextToSpeech(app) { status ->
            val t = tts
            if (status != TextToSpeech.SUCCESS || t == null) { result.finish(); return@TextToSpeech }
            t.language = Locale("vi", "VN")
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { t.shutdown(); result.finish() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { t.shutdown(); result.finish() }
            })
            t.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "reminder")
        }
    }
}

/** Khởi động lại máy thì đặt lại các nhắc nhở. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) ReminderStore.rescheduleAll(context)
    }
}
