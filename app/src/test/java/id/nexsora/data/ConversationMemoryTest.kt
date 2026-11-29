package id.nexsora.data

import id.nexsora.ai.Role
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ConversationMemoryTest {
    private val root: File = Files.createTempDirectory("nexsora-mem").toFile()
    private var now = 1_000L
    private fun memory(enabled: Boolean = true, legacy: File? = null) =
        ConversationMemory(File(root, "sessions"), { enabled }, clock = { now++ }, legacyFile = legacy)

    @Test fun sessionsPersistAndReload() = runBlocking {
        val m = memory()
        m.load()
        m.add(Role.USER, "Buka YouTube dong")
        m.add(Role.ASSISTANT, "YouTube dibuka")
        val first = m.currentId.value
        m.newSession()
        assertNotEquals(first, m.currentId.value)
        assertTrue(m.messages.value.isEmpty())
        m.add(Role.USER, "selamat sore")

        val again = memory()
        again.load()
        assertEquals(2, again.sessions.value.size)
        assertEquals("selamat sore", again.sessions.value.first().title) // terbaru di atas
        assertEquals("selamat sore", again.messages.value.single().text)  // sesi terakhir dibuka
        again.openSession(first)
        assertEquals(listOf("Buka YouTube dong", "YouTube dibuka"), again.messages.value.map { it.text })
    }

    @Test fun newSessionReusesEmptySession() = runBlocking {
        val m = memory()
        m.load()
        val id = m.currentId.value
        m.newSession()
        assertEquals(id, m.currentId.value)
    }

    @Test fun deleteCurrentAndAll() = runBlocking {
        val m = memory()
        m.load()
        m.add(Role.USER, "satu")
        m.newSession()
        m.add(Role.USER, "dua")
        m.clear()
        assertEquals(listOf("satu"), m.sessions.value.map { it.title })
        assertTrue(m.messages.value.isEmpty())
        m.deleteAll()
        assertTrue(m.sessions.value.isEmpty())
        val again = memory(); again.load()
        assertTrue(again.sessions.value.isEmpty())
    }

    @Test fun disabledMemoryWritesNothing() = runBlocking {
        val m = memory(enabled = false)
        m.load()
        m.add(Role.USER, "rahasia")
        assertEquals(1, m.messages.value.size) // tetap ada di RAM untuk sesi ini
        assertFalse(File(root, "sessions").exists() && File(root, "sessions").listFiles()!!.isNotEmpty())
    }

    @Test fun legacyConversationIsMigrated() = runBlocking {
        val legacy = File(root, "conversation.json")
        legacy.writeText("""[{"id":1,"role":"USER","text":"riwayat lama","timestamp":5},{"id":2,"role":"ASSISTANT","text":"ok","timestamp":6}]""")
        val m = memory(legacy = legacy)
        m.load()
        assertFalse(legacy.exists())
        assertEquals("riwayat lama", m.sessions.value.single().title)
        assertEquals(2, m.messages.value.size)
    }

    @Test fun longTitleIsShortened() = runBlocking {
        val m = memory()
        m.load()
        m.add(Role.USER, "tolong jelaskan perbedaan antara TCP dan UDP secara lengkap ya")
        assertTrue(m.sessions.value.single().title.endsWith("…"))
        assertTrue(m.sessions.value.single().title.length <= 40)
    }
}
