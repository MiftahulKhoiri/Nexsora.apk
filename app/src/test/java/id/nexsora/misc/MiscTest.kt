package id.nexsora.misc

import id.nexsora.ai.ChatMessage
import id.nexsora.ai.PromptManager
import id.nexsora.ai.Role
import id.nexsora.core.Redactor
import id.nexsora.tools.android.AppInfo
import id.nexsora.tools.android.AppMatch
import id.nexsora.tools.android.AppMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMatcherTest {
    private val apps = listOf(
        AppInfo("YouTube", "com.google.android.youtube"),
        AppInfo("YouTube Music", "com.google.android.apps.youtube.music"),
        AppInfo("WhatsApp", "com.whatsapp"),
        AppInfo("WhatsApp Business", "com.whatsapp.w4b"),
        AppInfo("Kamera", "com.android.camera"),
        AppInfo("Notes", "com.vendor.notes"),
        AppInfo("Notes", "com.other.notes"),
    )

    @Test fun exactLabelWins() {
        assertEquals("com.google.android.youtube", (AppMatcher.match("youtube", apps) as AppMatch.Found).app.packageName)
        assertEquals("com.whatsapp", (AppMatcher.match("WhatsApp", apps) as AppMatch.Found).app.packageName)
    }

    @Test fun partialAndCaseInsensitive() {
        assertEquals("YouTube Music", (AppMatcher.match("youtube music", apps) as AppMatch.Found).app.label)
        assertEquals("Kamera", (AppMatcher.match("kam", apps) as AppMatch.Found).app.label)
    }

    @Test fun ambiguousAsksUser() {
        val m = AppMatcher.match("notes", apps)
        assertTrue(m is AppMatch.Ambiguous)
        assertEquals(2, (m as AppMatch.Ambiguous).options.size)
    }

    @Test fun notFound() {
        assertEquals(AppMatch.NotFound, AppMatcher.match("telegram", apps))
    }
}

class RedactorTest {
    @Test fun redactsKeys() {
        val out = Redactor.redact("Authorization: Bearer abc.def-123 and sk-proj-ABCDEFGHIJKLMNOP api_key=xyz987")
        assertFalse(out.contains("abc.def-123"))
        assertFalse(out.contains("ABCDEFGHIJKLMNOP"))
        assertFalse(out.contains("xyz987"))
    }

    @Test fun redactsExplicitSecrets() {
        assertEquals("kunci *** bocor", Redactor.redact("kunci rahasiaku bocor", listOf("rahasiaku")))
    }
}

class PromptManagerTest {
    private val pm = PromptManager { "2026-01-01T10:00" }

    @Test fun keepsLastUserMessageAndTrims() {
        val history = (1..50).map { ChatMessage(if (it % 2 == 0) Role.ASSISTANT else Role.USER, "pesan $it " + "x".repeat(200)) } +
            ChatMessage(Role.USER, "terakhir")
        val built = pm.build("SYS", history, maxChars = 2_000)
        assertEquals(Role.SYSTEM, built.first().role)
        assertEquals("terakhir", built.last().content)
        assertTrue(built.sumOf { it.content.length } <= 2_000 + 300)
    }
}
