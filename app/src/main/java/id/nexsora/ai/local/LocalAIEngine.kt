package id.nexsora.ai.local

import id.nexsora.ai.AIEngine
import id.nexsora.ai.AIError
import id.nexsora.ai.AIRequest
import id.nexsora.ai.AIResponse
import id.nexsora.ai.EngineKind
import id.nexsora.ai.http.ChatResult
import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.ai.http.ServerModel
import id.nexsora.data.LocalModelSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface ModelState {
    data object Disabled : ModelState
    data object Unknown : ModelState
    data object Checking : ModelState
    /** Server mode router: model ada tetapi belum dimuat ke RAM. */
    data class NotLoaded(val modelName: String) : ModelState
    data class Loading(val modelName: String) : ModelState
    /** [managed] = server mode router, aplikasi bisa memuat/melepas model sendiri. */
    data class Ready(val modelName: String, val checkedAt: Long, val managed: Boolean = false) : ModelState
    data class Unreachable(val reason: String) : ModelState
    /** Pengguna menekan "Lepas": engine berhenti memakai model sampai "Muat" lagi. */
    data object Released : ModelState
}

/**
 * Pengelola model lokal untuk runtime llama.cpp server.
 *
 * Runtime tahap ini: `llama-server` (llama.cpp) di perangkat yang sama lewat Termux (127.0.0.1)
 * atau di jaringan lokal.
 * - Server biasa (`-m model.gguf`): model sudah termuat saat server start; "Lepas" hanya
 *   menghentikan pemakaian oleh aplikasi.
 * - Server mode router (`--models-dir`): aplikasi benar-benar memuat (`POST /models/load`) dan
 *   melepas (`POST /models/unload`) model sehingga RAM dibebaskan.
 * Thread & ukuran konteks fisik diatur saat server dijalankan; aplikasi tidak memalsukannya.
 */
interface LocalModelManager {
    val state: StateFlow<ModelState>
    suspend fun refresh(): ModelState
    suspend fun load(): ModelState
    suspend fun unload()
}

class LlamaServerModelManager(
    private val client: OpenAICompatClient,
    private val config: () -> LocalModelSettings,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cacheMs: Long = 30_000,
    private val pollMs: Long = 2_000,
) : LocalModelManager {
    private val _state = MutableStateFlow<ModelState>(ModelState.Unknown)
    override val state: StateFlow<ModelState> = _state
    private val mutex = Mutex()

    override suspend fun refresh(): ModelState = mutex.withLock {
        val cfg = config()
        if (!cfg.enabled) return@withLock ModelState.Disabled.also { _state.value = it }
        val cur = _state.value
        if (cur == ModelState.Released) return@withLock cur
        if (cur is ModelState.Ready && clock() - cur.checkedAt < cacheMs) return@withLock cur
        check(cfg)
    }

    override suspend fun load(): ModelState = mutex.withLock {
        val cfg = config()
        if (!cfg.enabled) return@withLock ModelState.Disabled.also { _state.value = it }
        when (val s = check(cfg)) {
            is ModelState.NotLoaded -> {
                _state.value = ModelState.Loading(s.modelName)
                client.routerModelAction(cfg.endpoint, "load", s.modelName).exceptionOrNull()?.let {
                    return@withLock ModelState.Unreachable("Gagal memuat ${s.modelName}: ${it.message}").also { st -> _state.value = st }
                }
                waitLoaded(cfg, s.modelName)
            }
            is ModelState.Loading -> waitLoaded(cfg, s.modelName)
            else -> s
        }
    }

    override suspend fun unload() = mutex.withLock {
        val cfg = config()
        when (val cur = _state.value) {
            is ModelState.Ready -> if (cur.managed) client.routerModelAction(cfg.endpoint, "unload", cur.modelName)
            is ModelState.Loading -> client.routerModelAction(cfg.endpoint, "unload", cur.modelName)
            else -> Unit
        }
        _state.value = ModelState.Released
    }

    /** Daftar model yang dilaporkan server (untuk dipilih di Pengaturan). */
    suspend fun availableModels(): Result<List<ServerModel>> = client.listServerModels(config().endpoint, apiKey = null)

    /** Lupakan status lama (mis. setelah endpoint/model diganti) agar pemeriksaan berikutnya mengecek ulang. */
    fun invalidate() { _state.value = ModelState.Unknown }

    /** Tandai gagal setelah inference error agar pemeriksaan berikutnya mengecek ulang. */
    fun markFailed(reason: String) { _state.value = ModelState.Unreachable(reason) }

    private suspend fun waitLoaded(cfg: LocalModelSettings, name: String): ModelState {
        val deadline = clock() + cfg.timeoutSec.coerceAtLeast(60) * 1000L
        while (clock() < deadline) {
            delay(pollMs)
            val s = check(cfg)
            if (s is ModelState.Ready || s is ModelState.Unreachable) return s
            if (s is ModelState.NotLoaded) {
                return ModelState.Unreachable("Server gagal memuat $name (cek RAM/log server)").also { _state.value = it }
            }
            _state.value = ModelState.Loading(name)
        }
        return ModelState.Unreachable("Waktu memuat $name habis").also { _state.value = it }
    }

    private suspend fun check(cfg: LocalModelSettings): ModelState {
        if (_state.value !is ModelState.Loading) _state.value = ModelState.Checking
        val next = client.listServerModels(cfg.endpoint, apiKey = null).fold(
            onSuccess = { models -> resolve(cfg, models) },
            onFailure = { ModelState.Unreachable(explainConnectionError(it.message)) },
        )
        _state.value = next
        return next
    }

    internal fun resolve(cfg: LocalModelSettings, models: List<ServerModel>): ModelState {
        val router = models.any { it.status != null }
        if (cfg.modelName.isNotBlank() && models.isNotEmpty() && models.none { it.id == cfg.modelName }) {
            return ModelState.Unreachable("Model '${cfg.modelName}' tidak ada di server (tersedia: ${models.joinToString { it.id }})")
        }
        val target = cfg.modelName.ifBlank {
            (models.firstOrNull { it.status == "loaded" } ?: models.firstOrNull())?.id.orEmpty()
        }
        if (!router) return ModelState.Ready(target, clock(), managed = false)
        if (target.isEmpty()) return ModelState.Unreachable("Server tidak memiliki model")
        return when (models.first { it.id == target }.status) {
            "loaded" -> ModelState.Ready(target, clock(), managed = true)
            "loading" -> ModelState.Loading(target)
            else -> ModelState.NotLoaded(target)
        }
    }
}

/** Terjemahkan error jaringan mentah menjadi penyebab + langkah perbaikan yang bisa dipahami pengguna. */
internal fun explainConnectionError(raw: String?): String {
    val m = raw.orEmpty()
    val low = m.lowercase()
    return when {
        "resolve host" in low || "no address associated" in low || "unknownhost" in low ->
            "Nama host tidak dikenali di HP ini ($m). Jika memakai alamat *.ts.net: pastikan aplikasi Tailscale aktif " +
                "& MagicDNS menyala, dan Private DNS Android tidak di mode 'nama host penyedia'. Atau pakai IP Tailscale (100.x.x.x)."
        "cleartext" in low -> "HTTP tanpa enkripsi diblokir sistem ($m)."
        "refused" in low || "econnrefused" in low ->
            "Koneksi ditolak ($m). Pastikan llama-server berjalan dengan --host 0.0.0.0 dan port-nya benar."
        "timeout" in low || "timed out" in low || "failed to connect" in low || "unreachable" in low ->
            "Server tidak terjangkau dari HP ini ($m). Cek Wi-Fi/Tailscale di HP dan pastikan server menyala."
        "http 404" in low -> "Endpoint bukan server OpenAI-compatible (HTTP 404). Isi alamat dasar, mis. http://host:8080"
        m.isBlank() -> "Server lokal tidak merespons"
        else -> m
    }
}

class LocalAIEngine(
    private val client: OpenAICompatClient,
    private val manager: LlamaServerModelManager,
    private val config: () -> LocalModelSettings,
) : AIEngine {
    override val kind = EngineKind.LOCAL
    override val displayName = "AI Lokal (llama.cpp)"

    /** Perkiraan kasar 1 token ≈ 3.5 karakter; sisakan ruang untuk jawaban. */
    fun maxPromptChars(): Int {
        val cfg = config()
        return ((cfg.contextTokens - cfg.maxTokens).coerceAtLeast(512) * 3.5).toInt()
    }

    /** Siap dipakai, atau bisa dimuat otomatis (server mode router). */
    override suspend fun isAvailable(): Boolean = when (manager.refresh()) {
        is ModelState.Ready, is ModelState.NotLoaded, is ModelState.Loading -> true
        else -> false
    }

    override suspend fun generate(request: AIRequest): AIResponse {
        var state = manager.refresh()
        if (state is ModelState.NotLoaded || state is ModelState.Loading) state = manager.load()
        if (state !is ModelState.Ready) {
            val reason = when (state) {
                ModelState.Disabled -> "AI lokal dinonaktifkan"
                ModelState.Released -> "Model lokal sedang dilepas"
                is ModelState.Unreachable -> state.reason
                else -> "Model lokal belum siap"
            }
            return AIResponse.Failure(AIError.ModelUnavailable(reason), kind)
        }
        val cfg = config()
        val req = request.copy(temperature = cfg.temperature, maxTokens = cfg.maxTokens)
        // llama-server mode router wajib menerima nama model; pakai id yang dilaporkan server.
        val model = cfg.modelName.ifBlank { state.modelName }
        // Model penalaran (Qwen3, dll.) di llama.cpp: matikan tahap "berpikir" agar cepat & tidak menghabiskan token.
        val extra = if (cfg.disableThinking) {
            mapOf("chat_template_kwargs" to buildJsonObject { put("enable_thinking", false) })
        } else emptyMap()
        return when (val r = client.chat(cfg.endpoint, null, model, req, cfg.timeoutSec * 1000L, extra)) {
            is ChatResult.Ok -> AIResponse.Success(r.text, kind, r.model)
            is ChatResult.Err -> {
                if (r.error is AIError.Network) {
                    val explained = explainConnectionError(r.error.message)
                    manager.markFailed(explained)
                    AIResponse.Failure(AIError.Network(explained), kind)
                } else AIResponse.Failure(r.error, kind)
            }
        }
    }
}
