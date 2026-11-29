package id.nexsora.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import id.nexsora.core.NxLog
import java.util.Locale

/** Text-to-speech memakai engine TTS bawaan Android. Dibuat malas (saat pertama dipakai). */
class TextToSpeechEngine(private val context: Context) {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private var pending: Pair<String, String>? = null

    fun speak(text: String, languageTag: String) {
        val clean = text.replace(Regex("[✓✗•*#`]"), "").take(3900)
        val engine = tts
        if (engine == null) {
            pending = clean to languageTag
            tts = TextToSpeech(context.applicationContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (!ready) NxLog.w("TTS", "Engine TTS tidak tersedia (status=$status)")
                pending?.let { (t, l) -> if (ready) doSpeak(t, l) }
                pending = null
            }
            return
        }
        if (ready) doSpeak(clean, languageTag)
    }

    private fun doSpeak(text: String, languageTag: String) {
        val engine = tts ?: return
        val r = engine.setLanguage(Locale.forLanguageTag(languageTag))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            NxLog.w("TTS", "Bahasa $languageTag tidak didukung engine TTS")
        }
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nexsora-${System.nanoTime()}")
    }

    fun stop() { tts?.stop() }

    fun shutdown() {
        tts?.shutdown()
        tts = null
        ready = false
    }
}
