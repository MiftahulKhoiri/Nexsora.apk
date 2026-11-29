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
import java.util.UUID

@Serializable
data class StoredMessage(
    val id: Long,
    val role: String,
    val text: String,
    val timestamp: Long,
    val engine: String? = null,
)

@Serializable
data class SessionInfo(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int,
)

/**
 * Memori percakapan berbasis SESI. Setiap sesi disimpan sebagai JSON di penyimpanan internal
 * aplikasi (`files/sessions/<id>.json`, tidak bisa dibaca aplikasi lain) + indeks ringkas.
 * Bila memori dinonaktifkan, sesi hanya hidup di RAM. Yang disimpan hanya teks percakapan;
 * hasil tool mentah & URI media tidak disimpan.
 */
class ConversationMemory(
    private val dir: File,
    private val enabled: () -> Boolean,
    private val maxMessagesPerSession: Int = 200,
    private val maxSessions: Int = 100,
    private val clock: () -> Long = System::currentTimeMillis,
    /** File riwayat lama (versi tanpa sesi) yang dimigrasikan sekali. */
    private val legacyFile: File? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val indexFile get() = File(dir, "index.json")

    private val _sessions = MutableStateFlow<List<SessionInfo>>(emptyList())
    /** Daftar sesi tersimpan, terbaru di atas. Sesi yang masih kosong tidak masuk daftar. */
    val sessions: StateFlow<List<SessionInfo>> = _sessions

    private val _currentId = MutableStateFlow(newId())
    val currentId: StateFlow<String> = _currentId

    private val _messages = MutableStateFlow<List<StoredMessage>>(emptyList())
    /** Pesan sesi yang sedang aktif. */
    val messages: StateFlow<List<StoredMessage>> = _messages

    /** Baca indeks, migrasi riwayat lama, lalu buka sesi terakhir. */
    suspend fun load() = mutex.withLock {
        if (!enabled()) return@withLock
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            _sessions.value = readIndex()
            migrateLegacy()
        }
        _sessions.value.firstOrNull()?.let { openInternal(it.id) }
    }

    /** Mulai sesi baru. Bila sesi aktif masih kosong, sesi itu dipakai ulang. */
    suspend fun newSession() = mutex.withLock {
        if (_messages.value.isEmpty()) return@withLock
        _currentId.value = newId()
        _messages.value = emptyList()
    }

    suspend fun openSession(id: String) = mutex.withLock { openInternal(id) }

    /** Hapus satu sesi. Bila itu sesi aktif, pindah ke sesi baru yang kosong. */
    suspend fun deleteSession(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) { File(dir, "$id.json").delete() }
        _sessions.value = _sessions.value.filterNot { it.id == id }
        writeIndex()
        if (_currentId.value == id) {
            _currentId.value = newId()
            _messages.value = emptyList()
        }
    }

    /** Hapus percakapan yang sedang aktif (sama dengan menghapus sesinya). */
    suspend fun clear() = deleteSession(_currentId.value)

    /** Hapus SEMUA sesi (Pengaturan → Privasi). */
    suspend fun deleteAll() = mutex.withLock {
        withContext(Dispatchers.IO) { dir.listFiles()?.forEach { it.delete() } }
        _sessions.value = emptyList()
        _currentId.value = newId()
        _messages.value = emptyList()
    }

    suspend fun add(role: Role, text: String, engine: String? = null): StoredMessage = mutex.withLock {
        val last = _messages.value.lastOrNull()?.id ?: 0
        val msg = StoredMessage(last + 1, role.name, text, clock(), engine)
        _messages.value = (_messages.value + msg).takeLast(maxMessagesPerSession)
        val id = _currentId.value
        val existing = _sessions.value.firstOrNull { it.id == id }
        val title = existing?.title?.takeIf { it.isNotBlank() }
            ?: _messages.value.firstOrNull { it.role == Role.USER.name }?.text?.let(::titleFrom).orEmpty()
        val info = SessionInfo(id, title.ifBlank { "Percakapan" }, existing?.createdAt ?: msg.timestamp, msg.timestamp, _messages.value.size)
        _sessions.value = (listOf(info) + _sessions.value.filterNot { it.id == id }).take(maxSessions)
        persistCurrent()
        msg
    }

    /** Riwayat untuk konteks AI (pesan terakhir saja; pemangkasan akhir oleh PromptManager). */
    fun recentContext(limit: Int = 16): List<ChatMessage> =
        _messages.value.takeLast(limit).mapNotNull { m ->
            val role = runCatching { Role.valueOf(m.role) }.getOrNull() ?: return@mapNotNull null
            if (role == Role.SYSTEM) null else ChatMessage(role, m.text)
        }

    // ---------- internal ----------

    private suspend fun openInternal(id: String) {
        if (_currentId.value == id && _messages.value.isNotEmpty()) return
        val msgs = withContext(Dispatchers.IO) {
            runCatching {
                val f = File(dir, "$id.json")
                if (f.exists()) json.decodeFromString<List<StoredMessage>>(f.readText()) else emptyList()
            }.onFailure { NxLog.e("Memory", "Gagal membaca sesi $id", it) }.getOrDefault(emptyList())
        }
        _currentId.value = id
        _messages.value = msgs
    }

    private suspend fun persistCurrent() {
        if (!enabled()) return
        val id = _currentId.value
        val snapshot = _messages.value
        withContext(Dispatchers.IO) {
            runCatching {
                dir.mkdirs()
                atomicWrite(File(dir, "$id.json"), json.encodeToString(snapshot))
                // Sesi yang tergeser dari batas maksimum ikut dihapus filenya.
                val keep = _sessions.value.map { it.id }.toSet()
                dir.listFiles { f -> f.name.endsWith(".json") && f.name != "index.json" }
                    ?.filter { it.nameWithoutExtension !in keep }?.forEach { it.delete() }
            }.onFailure { NxLog.e("Memory", "Gagal menyimpan sesi", it) }
        }
        writeIndex()
    }

    private suspend fun writeIndex() {
        if (!enabled()) return
        val snapshot = _sessions.value
        withContext(Dispatchers.IO) {
            runCatching { dir.mkdirs(); atomicWrite(indexFile, json.encodeToString(snapshot)) }
                .onFailure { NxLog.e("Memory", "Gagal menyimpan indeks sesi", it) }
        }
    }

    private fun readIndex(): List<SessionInfo> = runCatching {
        if (indexFile.exists()) json.decodeFromString<List<SessionInfo>>(indexFile.readText()) else emptyList()
    }.getOrDefault(emptyList()).sortedByDescending { it.updatedAt }

    private fun migrateLegacy() {
        val legacy = legacyFile ?: return
        if (!legacy.exists()) return
        runCatching {
            val msgs = json.decodeFromString<List<StoredMessage>>(legacy.readText())
            if (msgs.isNotEmpty()) {
                val id = newId()
                atomicWrite(File(dir, "$id.json"), json.encodeToString(msgs))
                val title = msgs.firstOrNull { it.role == Role.USER.name }?.text?.let(::titleFrom) ?: "Percakapan lama"
                val info = SessionInfo(id, title, msgs.first().timestamp, msgs.last().timestamp, msgs.size)
                _sessions.value = (listOf(info) + _sessions.value).sortedByDescending { it.updatedAt }
                atomicWrite(indexFile, json.encodeToString(_sessions.value))
            }
            legacy.delete()
        }.onFailure { NxLog.e("Memory", "Gagal migrasi riwayat lama", it) }
    }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    private fun titleFrom(text: String): String {
        val oneLine = text.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= 40) oneLine else oneLine.take(38).trimEnd() + "…"
    }

    private fun newId() = "s" + clock().toString(36) + UUID.randomUUID().toString().take(4)
}
