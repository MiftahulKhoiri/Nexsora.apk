package id.nexsora.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import id.nexsora.ai.EngineKind
import id.nexsora.ai.Role
import id.nexsora.ai.local.ModelState
import id.nexsora.data.StoredMessage
import id.nexsora.di.AppContainer
import id.nexsora.orchestrator.AgentStatus
import id.nexsora.orchestrator.OrchestratorEvent
import id.nexsora.task.Task
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiMessage(
    val key: String,
    val role: Role,
    val text: String = "",
    val engine: EngineKind? = null,
    val model: String? = null,
    val task: Task? = null,
    val isError: Boolean = false,
    val isNote: Boolean = false,
)

data class ChatUiState(
    val messages: List<UiMessage> = emptyList(),
    val status: AgentStatus = AgentStatus.IDLE,
    val activeEngine: EngineKind? = null,
    val statusDetail: String = "",
    val busy: Boolean = false,
)

class ChatViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state
    val localModelState: StateFlow<ModelState> = c.localModelManager.state
    val settings = c.settings.settings
    val confirmations = c.confirmations.pending

    private var job: Job? = null
    private var counter = 0L

    init {
        viewModelScope.launch {
            c.memory.load()
            _state.update { it.copy(messages = c.memory.messages.value.map(::fromStored)) }
            c.localModelManager.refresh()
        }
        // Cek pembaruan APK di GitHub Releases (dibatasi 30 menit, gagal jaringan diabaikan).
        viewModelScope.launch { runCatching { id.nexsora.data.update.UpdateChecker.check() } }
        // Riwayat dihapus dari Pengaturan → kosongkan layar chat juga.
        viewModelScope.launch {
            c.memory.messages.collect { stored ->
                if (stored.isEmpty() && !_state.value.busy) _state.update { it.copy(messages = emptyList()) }
            }
        }
    }

    val isOnlineReady: Boolean get() = c.onlineEngine.unavailableReason() == null
    fun onlineReason(): String? = c.onlineEngine.unavailableReason()

    fun refreshLocal() { viewModelScope.launch { c.localModelManager.load() } }

    fun send(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || _state.value.busy) return
        job = viewModelScope.launch {
            val history = c.memory.recentContext()
            c.memory.add(Role.USER, text)
            append(UiMessage(nextKey(), Role.USER, text))
            _state.update { it.copy(busy = true, status = AgentStatus.THINKING, statusDetail = "") }
            try {
                c.orchestrator.handle(text, history).collect { e -> onEvent(e) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun cancel() {
        val j = job ?: return
        if (!j.isActive) return
        j.cancel()
        c.confirmations.respond(false)
        append(UiMessage(nextKey(), Role.ASSISTANT, "Dibatalkan oleh pengguna.", isNote = true))
        _state.update { it.copy(status = AgentStatus.IDLE, busy = false, statusDetail = "") }
    }

    fun respondConfirmation(allowed: Boolean) = c.confirmations.respond(allowed)

    private suspend fun onEvent(e: OrchestratorEvent) {
        when (e) {
            is OrchestratorEvent.Status -> _state.update {
                it.copy(status = e.status, activeEngine = e.engine ?: it.activeEngine, statusDetail = e.detail)
            }
            is OrchestratorEvent.EngineFallback -> append(
                UiMessage(nextKey(), Role.ASSISTANT, "${e.from.label} tidak dipakai: ${e.reason}", engine = e.from, isNote = true)
            )
            is OrchestratorEvent.TaskUpdated -> _state.update { s ->
                val key = "task-" + e.task.id
                val exists = s.messages.any { it.key == key }
                val msg = UiMessage(key, Role.ASSISTANT, task = e.task)
                s.copy(messages = if (exists) s.messages.map { if (it.key == key) msg else it } else s.messages + msg)
            }
            is OrchestratorEvent.Final -> {
                append(UiMessage(nextKey(), Role.ASSISTANT, e.text, e.engine, e.model, isError = !e.success && e.engine == null))
                c.memory.add(Role.ASSISTANT, e.text, e.engine?.name)
                val s = c.settings.current
                if (s.ttsEnabled) c.tts.speak(e.text, s.speechLanguage)
            }
        }
    }

    private fun append(m: UiMessage) = _state.update { it.copy(messages = it.messages + m) }
    private fun nextKey() = "m-${System.nanoTime()}-${counter++}"

    private fun fromStored(m: StoredMessage) = UiMessage(
        key = "s-${m.id}",
        role = runCatching { Role.valueOf(m.role) }.getOrDefault(Role.ASSISTANT),
        text = m.text,
        engine = m.engine?.let { n -> EngineKind.entries.firstOrNull { it.name == n } },
    )

    override fun onCleared() {
        c.tts.stop()
    }
}
