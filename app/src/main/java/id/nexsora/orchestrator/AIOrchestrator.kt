package id.nexsora.orchestrator

import id.nexsora.ai.AIEngine
import id.nexsora.ai.AIOutput
import id.nexsora.ai.AIOutputParser
import id.nexsora.ai.AIRequest
import id.nexsora.ai.AIResponse
import id.nexsora.ai.ChatMessage
import id.nexsora.ai.EngineKind
import id.nexsora.ai.PromptManager
import id.nexsora.ai.Role
import id.nexsora.ai.router.AIModelRouter
import id.nexsora.core.NxLog
import id.nexsora.data.UserProfile
import id.nexsora.task.PlanResult
import id.nexsora.task.Task
import id.nexsora.task.TaskPlanner
import id.nexsora.task.TaskRunner
import id.nexsora.tools.ToolDefinition
import id.nexsora.tools.ToolResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow

enum class AgentStatus { IDLE, THINKING, PLANNING, EXECUTING, WAITING, SUCCESS, FAILED }

sealed interface OrchestratorEvent {
    data class Status(val status: AgentStatus, val engine: EngineKind? = null, val detail: String = "") : OrchestratorEvent
    data class EngineFallback(val from: EngineKind, val reason: String) : OrchestratorEvent
    data class TaskUpdated(val task: Task) : OrchestratorEvent
    data class Final(
        val text: String,
        val engine: EngineKind?,
        val model: String?,
        val success: Boolean,
    ) : OrchestratorEvent
}

/**
 * Pusat koordinasi AI: kirim prompt → parse jawaban/rencana → TaskPlanner → TaskRunner
 * (lewat ToolExecutor) → kirim hasil nyata ke AI → jawaban akhir. Tidak menyentuh Android API.
 */
class AIOrchestrator(
    private val router: AIModelRouter,
    private val prompts: PromptManager,
    private val parser: AIOutputParser,
    private val planner: TaskPlanner,
    private val runner: TaskRunner,
    private val toolDefinitions: () -> List<ToolDefinition>,
    private val promptBudgetChars: (EngineKind) -> Int,
    private val maxLoops: Int = 4,
    /** Profil pengguna; dikirim ke AI lokal, ke AI online hanya bila shareWithOnline. */
    private val profile: () -> UserProfile = { UserProfile() },
) {
    fun handle(userText: String, history: List<ChatMessage>): Flow<OrchestratorEvent> = flow {
        val tools = toolDefinitions()
        val p = profile()
        val systemLocal = prompts.systemPrompt(tools, p)
        val systemOnline = if (p.shareWithOnline) systemLocal else prompts.systemPrompt(tools, null)
        val system: (EngineKind) -> String = { kind -> if (kind == EngineKind.ONLINE) systemOnline else systemLocal }
        val conversation = (history + ChatMessage(Role.USER, userText)).toMutableList()
        var containsPrivate = history.any { it.content.contains("content://") }
        val seenPlans = mutableSetOf<String>()
        val allResults = mutableListOf<ToolResult>()
        var lastEngine: EngineKind? = null
        var lastModel: String? = null

        repeat(maxLoops) {
            emit(OrchestratorEvent.Status(AgentStatus.THINKING, lastEngine))
            val gen = generateWithFallback(system, conversation, containsPrivate)
            if (gen == null) {
                return@flow
            }
            val (response, engine) = gen
            lastEngine = engine.kind
            lastModel = response.model

            when (val out = parser.parse(response.text)) {
                is AIOutput.Answer -> {
                    val ok = allResults.all { it.success }
                    emit(OrchestratorEvent.Status(if (ok) AgentStatus.SUCCESS else AgentStatus.FAILED, engine.kind))
                    emit(OrchestratorEvent.Final(out.text, engine.kind, response.model, ok))
                    return@flow
                }
                is AIOutput.Plan -> {
                    emit(OrchestratorEvent.Status(AgentStatus.PLANNING, engine.kind, out.description))
                    val signature = out.steps.joinToString("|") { it.tool + it.parameters.toSortedMap() }
                    if (!seenPlans.add(signature)) {
                        finishWithResults(allResults, engine.kind, response.model, "AI mengulang rencana yang sama; dihentikan.")
                        return@flow
                    }
                    conversation += ChatMessage(Role.ASSISTANT, response.text)
                    when (val planned = planner.create(out, userText)) {
                        is PlanResult.Rejected -> {
                            NxLog.w("Orchestrator", "Rencana ditolak: ${planned.reasons}")
                            conversation += prompts.rejectedPlanMessage(planned.reasons)
                        }
                        is PlanResult.Created -> {
                            emit(OrchestratorEvent.Status(AgentStatus.EXECUTING, engine.kind, planned.task.description))
                            val finalTask = runner.run(planned.task, planned.confirmSteps) { t ->
                                emit(OrchestratorEvent.TaskUpdated(t))
                                if (t.status == id.nexsora.task.TaskStatus.WAITING_CONFIRMATION) {
                                    emit(OrchestratorEvent.Status(AgentStatus.WAITING, engine.kind, "Menunggu konfirmasi"))
                                }
                            }
                            val results = finalTask.steps.mapNotNull { it.result }
                            allResults += results
                            if (results.any { r -> r.data.keys.any { it == "uri" } }) containsPrivate = true
                            conversation += prompts.toolResultsMessage(results)
                        }
                    }
                }
            }
        }
        finishWithResults(allResults, lastEngine, lastModel, "Batas langkah AI tercapai.")
    }

    private suspend fun FlowCollector<OrchestratorEvent>.finishWithResults(
        results: List<ToolResult>, engine: EngineKind?, model: String?, note: String,
    ) {
        val ok = results.isNotEmpty() && results.all { it.success }
        val summary = results.joinToString("\n") { r ->
            if (r.success) "✓ ${r.message.ifBlank { r.tool }}" else "✗ ${r.tool} gagal: ${r.error}"
        }
        emit(OrchestratorEvent.Status(if (ok) AgentStatus.SUCCESS else AgentStatus.FAILED, engine))
        emit(OrchestratorEvent.Final(listOf(note, summary).filter { it.isNotBlank() }.joinToString("\n"), engine, model, ok))
    }

    /** Coba engine sesuai urutan router. Null bila semua gagal (event Final sudah dikirim). */
    private suspend fun FlowCollector<OrchestratorEvent>.generateWithFallback(
        system: (EngineKind) -> String, conversation: List<ChatMessage>, containsPrivate: Boolean,
    ): Pair<AIResponse.Success, AIEngine>? {
        val probe = AIRequest(conversation, containsPrivateData = containsPrivate)
        val candidates = router.candidates(probe)
        val failures = mutableListOf<String>()
        for (engine in candidates) {
            val messages = prompts.build(system(engine.kind), conversation, promptBudgetChars(engine.kind))
            val request = probe.copy(messages = messages)
            emit(OrchestratorEvent.Status(AgentStatus.THINKING, engine.kind))
            when (val r = engine.generate(request)) {
                is AIResponse.Success -> return r to engine
                is AIResponse.Failure -> {
                    failures += "${engine.kind.label}: ${r.error.message}"
                    emit(OrchestratorEvent.EngineFallback(engine.kind, r.error.message))
                }
            }
        }
        emit(OrchestratorEvent.Status(AgentStatus.FAILED))
        emit(
            OrchestratorEvent.Final(
                "Tidak ada engine yang dapat memproses permintaan ini:\n" + failures.joinToString("\n") { "• $it" },
                null, null, false,
            )
        )
        return null
    }
}
