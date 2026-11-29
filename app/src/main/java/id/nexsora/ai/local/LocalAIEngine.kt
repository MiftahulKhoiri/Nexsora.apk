package id.nexsora.ai.local

import id.nexsora.ai.AIEngine
import id.nexsora.ai.AIError
import id.nexsora.ai.AIRequest
import id.nexsora.ai.AIResponse
import id.nexsora.ai.EngineKind
import id.nexsora.ai.http.ChatResult
import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.ai.http.ServerModel
import id.nexsora.core.NxLog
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
    /** Server mode router tanpa model termuat & pengguna belum memilih model: tidak memuat diam-diam. */
    data class NeedsSelection(val available: List<String>) : ModelState
    /** Server mode router: model ada tetapi belum dimuat ke RAM. */
    data class NotLoaded(val modelName: String) : ModelState
    data class Loading(val modelName: String) : ModelState
    /** [managed] = server mode router, aplikasi bisa memuat/melepas model sendiri. */
    data class Ready(val modelName: String, val checkedAt: Long, val managed: Boolean = false) : ModelState
    data class Unreachable(val reason: String) : ModelState
    /** Pengguna menekan "Lepas": engine berhenti memakai model sampai "Muat" lagi. */
    data object Released : ModelState
}

/** Nama model yang DIMUAT oleh NEXSORA sendiri (hanya ini yang boleh dibongkar otomatis). */
interface OwnedModelsStore {
    fun load(): Set<String>
    fun save(models: Set<String>)
}

class InMemoryOwnedModels : OwnedModelsStore {
    private var v: Set<String> = emptySet()
    override fun load() = v
    override fun save(models: Set<String>) { v = models }
}

/**
 * Pengelola model lokal untuk runtime llama.cpp server.
 *
 * - Server biasa (`-m model.gguf`): model sudah termuat saat server start; "Lepas" hanya
 *   menghentikan pemakaian oleh aplikasi.
 * - Server mode router (`--models-dir`): aplikasi memuat (`POST /models/load`) dan melepas
 *   (`POST /models/unload`) model. Router mengizinkan beberapa model termuat BERSAMAAN
 *   (`--models-max`, default 4) dan setiap model ikut mengalokasikan KV-cache sebesar konteks
 *   server, sehingga memori bisa habis. Karena itu NEXSORA:
 *     1. hanya menjaga SATU model miliknya: model lama yang dimuat NEXSORA dibongkar sebelum
 *        memuat model lain (model yang dimuat aplikasi lain tidak disentuh);
 *     2. tidak memuat model diam-diam bila pengguna belum memilih (lihat [ModelState.NeedsSelection]);
 *     3. melepas modelnya sendiri setelah tidak dipakai beberapa menit ([unloadIfIdle]).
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
    private val owned: OwnedModelsStore = InMemoryOwnedModels(),
) : LocalModelManager {
    private val _state = MutableStateFlow<ModelState>(ModelState.Unknown)
    override val state: StateFlow<ModelState> = _state
    private val mutex = Mutex()
    @Volatile private var lastUsed = clock()

    /** Model milik NEXSORA yang saat ini tercatat termuat. */
    val ownedModels: Set<String> get() = owned.load()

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
        lastUsed = clock()
        when (val s = check(cfg)) {
            is ModelState.NotLoaded -> {
                // Bebaskan RAM dulu: bongkar model lain yang dimuat NEXSORA sebelumnya, dan TUNGGU
                // sampai benar-benar lepas (unload di server asinkron; tanpa menunggu, model lama &
                // baru sempat berada di RAM bersamaan).
                val released = releaseOwnedExcept(cfg, s.modelName)
                if (released.isNotEmpty()) waitUnloaded(cfg, released)
                _state.value = ModelState.Loading(s.modelName)
                client.routerModelAction(cfg.endpoint, "load", s.modelName).exceptionOrNull()?.let {
                    return@withLock ModelState.Unreachable("Gagal memuat ${s.modelName}: ${it.message}").also { st -> _state.value = st }
                }
                owned.save(owned.load() + s.modelName)
                waitLoaded(cfg, s.modelName)
            }
            is ModelState.Loading -> waitLoaded(cfg, s.modelName)
            is ModelState.Ready -> {
                if (s.managed) releaseOwnedExcept(cfg, s.modelName)
                s
            }
            else -> s
        }
    }

    /** "Lepas" dari pengguna: bongkar model yang sedang dipakai (permintaan eksplisit). */
    override suspend fun unload() = mutex.withLock {
        val cfg = config()
        when (val cur = _state.value) {
            is ModelState.Ready -> if (cur.managed) unloadModel(cfg, cur.modelName)
            is ModelState.Loading -> unloadModel(cfg, cur.modelName)
            else -> Unit
        }
        // Model lain milik NEXSORA (sisa sesi sebelumnya) ikut dibongkar.
        releaseOwnedExcept(cfg, keep = null)
        _state.value = ModelState.Released
    }

    /** Tandai model baru saja dipakai (untuk pelepasan otomatis saat menganggur). */
    fun touch() { lastUsed = clock() }

    /**
     * Lepas model MILIK NEXSORA bila tidak dipakai selama [idleMs]. Status kembali ke NotLoaded,
     * sehingga pesan berikutnya memuat ulang model secara otomatis.
     * @return nama model yang dibongkar.
     */
    suspend fun unloadIfIdle(idleMs: Long): List<String> = mutex.withLock {
        if (idleMs <= 0 || clock() - lastUsed < idleMs) return@withLock emptyList()
        val mine = owned.load()
        if (mine.isEmpty()) return@withLock emptyList()
        val cfg = config()
        val released = releaseOwnedExcept(cfg, keep = null)
        val cur = _state.value
        if (cur is ModelState.Ready && cur.modelName in released) _state.value = ModelState.NotLoaded(cur.modelName)
        if (released.isNotEmpty()) NxLog.d("LocalModel", "Dilepas karena tidak dipakai: $released")
        released
    }

    /** Daftar model yang dilaporkan server (untuk dipilih di Pengaturan). */
    suspend fun availableModels(): Result<List<ServerModel>> = client.listServerModels(config().endpoint, apiKey = null)

    /** Lupakan status lama (mis. setelah endpoint/model diganti) agar pemeriksaan berikutnya mengecek ulang. */
    fun invalidate() { _state.value = ModelState.Unknown }

    /** Tandai gagal setelah inference error agar pemeriksaan berikutnya mengecek ulang. */
    fun markFailed(reason: String) { _state.value = ModelState.Unreachable(reason) }

    /** Bongkar semua model milik NEXSORA kecuali [keep]. Model milik aplikasi lain tidak disentuh. */
    private suspend fun releaseOwnedExcept(cfg: LocalModelSettings, keep: String?): List<String> {
        val released = mutableListOf<String>()
        for (name in owned.load()) {
            if (name == keep) continue
            unloadModel(cfg, name)
            released += name
        }
        return released
    }

    private suspend fun unloadModel(cfg: LocalModelSettings, name: String) {
        // Gagal (mis. 400 = memang tidak termuat) tetap dianggap lepas dari daftar milik kita.
        client.routerModelAction(cfg.endpoint, "unload", name).exceptionOrNull()?.let {
            NxLog.d("LocalModel", "Bongkar $name: ${it.message}")
        }
        owned.save(owned.load() - name)
    }

    /** Tunggu (maks 60 detik) sampai model-model ini tidak lagi termuat di server. */
    private suspend fun waitUnloaded(cfg: LocalModelSettings, names: List<String>) {
        val deadline = clock() + 60_000L
        while (true) {
            val models = client.listServerModels(cfg.endpoint, apiKey = null).getOrNull() ?: return
            val still = models.filter { it.id in names && (it.status == "loaded" || it.status == "loading" || it.status == "unloading") }
            if (still.isEmpty() || clock() >= deadline) {
                if (still.isNotEmpty()) NxLog.w("LocalModel", "Model belum lepas setelah 60 dtk: ${still.map { it.id }}")
                return
            }
            delay(pollMs)
        }
    }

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
        if (!router) return ModelState.Ready(cfg.modelName.ifBlank { models.firstOrNull()?.id.orEmpty() }, clock(), managed = false)
        if (models.isEmpty()) return ModelState.Unreachable("Server tidak memiliki model")
        // Nama kosong: pakai model yang SUDAH termuat; bila tidak ada, minta pengguna memilih
        // (dulu otomatis memuat model pertama → model menumpuk di RAM server).
        val target = cfg.modelName.ifBlank {
            models.firstOrNull { it.status == "loaded" }?.id ?: return ModelState.NeedsSelection(models.map { it.id })
        }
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

    /** Siap dipakai, atau bisa dimuat otomatis (server mode router, model sudah dipilih). */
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
                ModelState.Released -> "Model lokal sedang dilepas (tekan Hubungkan / Muat di Pengaturan)"
                is ModelState.NeedsSelection ->
                    "Belum ada model AI lokal yang dipilih. Buka Pengaturan → AI Lokal → Pilih model dari server"
                is ModelState.Unreachable -> state.reason
                else -> "Model lokal belum siap"
            }
            return AIResponse.Failure(AIError.ModelUnavailable(reason), kind)
        }
        manager.touch()
        val cfg = config()
        val req = request.copy(temperature = cfg.temperature, maxTokens = cfg.maxTokens)
        // llama-server mode router wajib menerima nama model; pakai id yang dilaporkan server.
        val model = cfg.modelName.ifBlank { state.modelName }
        // Model penalaran (Qwen3, dll.) di llama.cpp: matikan tahap "berpikir" agar cepat & tidak menghabiskan token.
        val extra = if (cfg.disableThinking) {
            mapOf("chat_template_kwargs" to buildJsonObject { put("enable_thinking", false) })
        } else emptyMap()
        val result = client.chat(cfg.endpoint, null, model, req, cfg.timeoutSec * 1000L, extra)
        manager.touch()
        return when (result) {
            is ChatResult.Ok -> AIResponse.Success(result.text, kind, result.model)
            is ChatResult.Err -> {
                if (result.error is AIError.Network) {
                    val explained = explainConnectionError(result.error.message)
                    manager.markFailed(explained)
                    AIResponse.Failure(AIError.Network(explained), kind)
                } else AIResponse.Failure(result.error, kind)
            }
        }
    }
}
