package id.nexsora.core

import android.util.Log

/**
 * Logging aman: setiap pesan melewati [Redactor] sehingga API key / token tidak pernah
 * tertulis ke logcat.
 */
object NxLog {
    private const val PREFIX = "Nexsora/"

    fun d(tag: String, message: String) {
        Log.d(PREFIX + tag, Redactor.redact(message))
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        Log.w(PREFIX + tag, Redactor.redact(message) + (error?.let { " | ${Redactor.redact(it.toString())}" } ?: ""))
    }

    fun e(tag: String, message: String, error: Throwable? = null) {
        Log.e(PREFIX + tag, Redactor.redact(message) + (error?.let { " | ${Redactor.redact(it.toString())}" } ?: ""))
    }
}

object Redactor {
    private val patterns = listOf(
        Regex("(?i)(bearer\\s+)[A-Za-z0-9._\\-]+"),
        Regex("(?i)(api[_-]?key[\"'=:\\s]+)[A-Za-z0-9._\\-]+"),
        Regex("(sk-[A-Za-z0-9_\\-]{4})[A-Za-z0-9_\\-]+"),
        Regex("(gsk_[A-Za-z0-9]{2})[A-Za-z0-9]+"),
        Regex("(AIza[A-Za-z0-9_\\-]{2})[A-Za-z0-9_\\-]+"),
    )

    /** Ganti bagian rahasia dengan `***`, sisakan prefix agar log masih bisa dibaca. */
    fun redact(text: String, secrets: Collection<String> = emptyList()): String {
        var out = text
        for (s in secrets) if (s.length >= 4) out = out.replace(s, "***")
        for (p in patterns) out = p.replace(out) { m -> m.groupValues[1] + "***" }
        return out
    }
}
