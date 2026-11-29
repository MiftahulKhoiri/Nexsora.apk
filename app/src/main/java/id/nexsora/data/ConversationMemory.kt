package id.nexsora.data

import id.nexsora.ai.ChatMessage
import id.nexsora.ai.Role
import id.nexsora.core.NxLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class StoredMessage(
    val id: Long,
    val role: String,
    val text: String,
    val timestamp: Long,
    val engine: String? = null,
)

/**
 * Memori percakapan. Disimpan sebagai JSON di penyimpanan internal aplikasi (tidak bisa dibaca
 * aplikasi lain). Bila memori dinonaktifkan, pesan hanya hidup di RAM selama sesi.
 * Yang disimpan hanya teks percakapan; hasil tool mentah & URI media tidak disimpan.
 */
class ConversationMemory(
    private val file: File,
    private val enabled: () -> Boolean,
    private val maxStored: Int = 200,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _messages = MutableStateFlow<List<StoredMessage>>(emptyList())
    val messages: StateFlow<List<StoredMessage>> = _messages

    suspend fun load() = mutex.withLock {
        if (!enabled()) return@withLock
        _messages.value = withContext(Dispatchers.IO) {
            runCatching { if (file.exists()) json.decodeFromString<List<StoredMessage>>(file.readText()) else emptyList() }
                .onFailure { NxLog.e("Memory", "Gagal membaca riwayat", it) }
                .getOrDefault(emptyList())
        }
    }

    suspend fun add(role: Role, text: String, engine: String? = null): StoredMessage = mutex.withLock {
        val last = _messages.value.lastOrNull()?.id ?: 0
        val msg = StoredMessage(last + 1, role.name, text, System.currentTimeMillis(), engine)
        _messages.value = (_messages.value + msg).takeLast(maxStored)
        persist()
        msg
    }

    suspend fun delete(id: Long) = mutex.withLock {
        _messages.value = _messages.value.filterNot { it.id == id }
        persist()
    }

    suspend fun clear() = mutex.withLock {
        _messages.value = emptyList()
        withContext(Dispatchers.IO) { file.delete() }
    }

    /** Riwayat untuk konteks AI (pesan terakhir saja; pemangkasan akhir oleh PromptManager). */
    fun recentContext(limit: Int = 16): List<ChatMessage> =
        _messages.value.takeLast(limit).mapNotNull { m ->
            val role = runCatching { Role.valueOf(m.role) }.getOrNull() ?: return@mapNotNull null
            if (role == Role.SYSTEM) null else ChatMessage(role, m.text)
        }

    private suspend fun persist() {
        if (!enabled()) return
        val snapshot = _messages.value
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(json.encodeToString(snapshot))
                tmp.renameTo(file)
            }.onFailure { NxLog.e("Memory", "Gagal menyimpan riwayat", it) }
        }
    }
}
