package vn.trolygiongnoi.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Bọc SpeechRecognizer (nghe tiếng Việt) và TextToSpeech (đọc tiếng Việt).
 * Mọi hàm phải gọi trên main thread.
 */
class SpeechIO(private val ctx: Context, private val listener: Listener) {

    interface Listener {
        fun onReady()
        fun onPartial(text: String)
        fun onResults(alternatives: List<String>)
        fun onListenError(code: Int)
        fun onSpeakDone(utteranceId: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    var ttsReady = false
        private set
    var ttsHasVietnamese = false
        private set
    var isListening = false
        private set
    var isSpeaking = false
        private set

    fun init() {
        createRecognizer()
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val vi = Locale("vi", "VN")
                val r = tts?.setLanguage(vi) ?: TextToSpeech.LANG_NOT_SUPPORTED
                ttsHasVietnamese = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                tts?.setSpeechRate(1.05f)
                ttsReady = true
            }
            main.post { listener.onReady() }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                main.post { isSpeaking = false; listener.onSpeakDone(utteranceId ?: "") }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post { isSpeaking = false; listener.onSpeakDone(utteranceId ?: "") }
            }
        })
    }

    private fun createRecognizer() {
        recognizer?.destroy()
        recognizer = null
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return
        recognizer = SpeechRecognizer.createSpeechRecognizer(ctx).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onPartialResults(partialResults: Bundle?) {
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    list?.firstOrNull()?.let { if (it.isNotBlank()) listener.onPartial(it) }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.filter { it.isNotBlank() }.orEmpty()
                    if (list.isEmpty()) listener.onListenError(SpeechRecognizer.ERROR_NO_MATCH)
                    else listener.onResults(list)
                }

                override fun onError(error: Int) {
                    isListening = false
                    if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                        // Bộ nhận dạng bị kẹt: tạo lại cho chắc.
                        main.postDelayed({ createRecognizer() }, 200)
                    }
                    listener.onListenError(error)
                }
            })
        }
    }

    val recognitionAvailable: Boolean get() = recognizer != null

    fun listen() {
        if (isSpeaking) tts?.stop()
        isSpeaking = false
        val r = recognizer ?: run { createRecognizer(); recognizer } ?: run {
            listener.onListenError(SpeechRecognizer.ERROR_CLIENT); return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "vi-VN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            // Cho người nói chậm thêm chút thời gian (nhiều máy bỏ qua các giá trị này)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        }
        try {
            r.cancel()
            r.startListening(intent)
            isListening = true
        } catch (e: Exception) {
            isListening = false
            createRecognizer()
            listener.onListenError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    fun stopListening() {
        if (isListening) {
            try { recognizer?.cancel() } catch (_: Exception) {}
        }
        isListening = false
    }

    fun speak(text: String, utteranceId: String) {
        stopListening()
        val t = tts
        if (t == null || !ttsReady) {
            // TTS chưa sẵn sàng: coi như đã nói xong để luồng hội thoại không bị treo.
            main.postDelayed({ listener.onSpeakDone(utteranceId) }, 300)
            return
        }
        isSpeaking = true
        val params = Bundle()
        t.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
    }

    fun stopSpeaking() {
        tts?.stop()
        isSpeaking = false
    }

    fun destroy() {
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
