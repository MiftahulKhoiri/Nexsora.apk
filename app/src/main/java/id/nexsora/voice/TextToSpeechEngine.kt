package id.nexsora.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import id.nexsora.core.NxLog
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Text-to-speech memakai engine TTS bawaan Android. Dibuat malas (saat pertama dipakai). */
class TextToSpeechEngine(private val context: Context) {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private var pending: Triple<String, String, (() -> Unit)?>? = null
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()

    /** Bacakan [text]; [onDone] dipanggil saat selesai, dihentikan, atau gagal. */
    fun speak(text: String, languageTag: String, onDone: (() -> Unit)? = null) {
        val clean = text.replace(Regex("[✓✗•*#`]"), "").take(3900)
        val engine = tts
        if (engine == null) {
            pending = Triple(clean, languageTag, onDone)
            tts = TextToSpeech(context.applicationContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String) = Unit
                        override fun onDone(utteranceId: String) { callbacks.remove(utteranceId)?.invoke() }
                        override fun onStop(utteranceId: String, interrupted: Boolean) { callbacks.remove(utteranceId)?.invoke() }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String) { callbacks.remove(utteranceId)?.invoke() }
                    })
                } else {
                    NxLog.w("TTS", "Engine TTS tidak tersedia (status=$status)")
                }
                val p = pending
                pending = null
                if (p != null) {
                    if (ready) doSpeak(p.first, p.second, p.third) else p.third?.invoke()
                }
            }
            return
        }
        if (ready) doSpeak(clean, languageTag, onDone) else onDone?.invoke()
    }

    private fun doSpeak(text: String, languageTag: String, onDone: (() -> Unit)?) {
        val engine = tts ?: run { onDone?.invoke(); return }
        val r = engine.setLanguage(Locale.forLanguageTag(languageTag))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            NxLog.w("TTS", "Bahasa $languageTag tidak didukung engine TTS")
        }
        val id = "nexsora-${System.nanoTime()}"
        if (onDone != null) callbacks[id] = onDone
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            callbacks.remove(id)?.invoke()
        }
    }

    fun stop() {
        tts?.stop()
        // onStop tidak selalu dipanggil semua engine; pastikan status "berbicara" dilepas.
        callbacks.keys.toList().forEach { callbacks.remove(it)?.invoke() }
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
