package id.nexsora.integration

import id.nexsora.FakeTool
import id.nexsora.ai.AIOutputParser
import id.nexsora.ai.FakeEngine
import id.nexsora.ai.EngineKind
import id.nexsora.ai.PromptManager
import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.ai.local.LlamaServerModelManager
import id.nexsora.ai.local.LocalAIEngine
import id.nexsora.ai.local.ModelState
import id.nexsora.ai.router.AIMode
import id.nexsora.ai.router.AIModelRouter
import id.nexsora.ai.router.RouterPolicy
import id.nexsora.ai.rule.RuleBasedEngine
import id.nexsora.appNameParam
import id.nexsora.data.LocalModelSettings
import id.nexsora.orchestrator.AIOrchestrator
import id.nexsora.orchestrator.OrchestratorEvent
import id.nexsora.task.TaskPlanner
import id.nexsora.task.TaskRunner
import id.nexsora.tools.ActionValidator
import id.nexsora.tools.DefaultToolExecutor
import id.nexsora.tools.ParamType
import id.nexsora.tools.ToolParameter
import id.nexsora.tools.ToolRegistry
import id.nexsora.tools.ToolResult
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Menguji jalur AI lokal NYATA: orchestrator → llama.cpp server → rencana JSON → tool.
 * Tool-nya palsu (JVM tidak punya Android), tapi keputusan & JSON berasal dari model sungguhan.
 * Dilewati bila -Pnexsora.llamaUrl tidak diisi.
 */
class LocalLlamaIntegrationTest {
    private val url = System.getProperty("nexsora.llamaUrl").orEmpty()
    private val model = System.getProperty("nexsora.llamaModel").orEmpty()

    private val openApp = FakeTool("open_app", listOf(appNameParam)) { ToolResult.ok("open_app", "${it.string("app_name")} dibuka") }
    private val playMusic = FakeTool("play_music", listOf(ToolParameter("query", ParamType.STRING, "judul/suasana musik"))) {
        ToolResult.ok("play_music", "Permintaan musik dikirim")
    }
    private val gallery = FakeTool("open_gallery")
    private val registry = ToolRegistry().apply { register(openApp); register(playMusic); register(gallery) }

    private fun orchestrator(): Pair<AIOrchestrator, LlamaServerModelManager> {
        val client = OpenAICompatClient(OkHttpClient())
        val cfg = LocalModelSettings(endpoint = url, modelName = model, contextTokens = 8192, maxTokens = 400, timeoutSec = 600, temperature = 0.1f)
        val manager = LlamaServerModelManager(client, { cfg })
        val local = LocalAIEngine(client, manager) { cfg }
        val validator = ActionValidator(registry)
        // Tanpa fallback: kalau model lokal gagal, test harus gagal (bukan diselamatkan parser aturan).
        val router = AIModelRouter(local, FakeEngine(EngineKind.ONLINE, available = false), RuleBasedEngine()) {
            RouterPolicy(AIMode.LOCAL_ONLY, EngineKind.LOCAL, allowOnlineFallback = false, ruleFallback = false)
        }
        return AIOrchestrator(
            router, PromptManager(), AIOutputParser(), TaskPlanner(validator),
            TaskRunner(DefaultToolExecutor(registry, validator)), { registry.definitions() }, { local.maxPromptChars() },
        ) to manager
    }

    @Test fun openAppWithRealModel() = runBlocking {
        assumeTrue("nexsora.llamaUrl tidak diisi", url.isNotBlank())
        val (o, manager) = orchestrator()
        val state = manager.load()
        assertTrue("Server lokal tidak siap: $state", state is ModelState.Ready)
        val events = o.handle("Buka YouTube", emptyList()).toList()
        val final = events.filterIsInstance<OrchestratorEvent.Final>().single()
        println("FINAL[${final.engine}/${final.model}]: ${final.text}")
        assertEquals(EngineKind.LOCAL, final.engine)
        assertEquals(1, openApp.calls.size)
        assertTrue(openApp.calls.single().string("app_name")!!.contains("youtube", ignoreCase = true))
    }

    @Test fun multiStepWithRealModel() = runBlocking {
        assumeTrue("nexsora.llamaUrl tidak diisi", url.isNotBlank())
        val (o, manager) = orchestrator()
        manager.load()
        val events = o.handle("Putar musik santai lalu buka galeri", emptyList()).toList()
        val final = events.filterIsInstance<OrchestratorEvent.Final>().single()
        println("FINAL[${final.engine}/${final.model}]: ${final.text}")
        println("play_music calls=${playMusic.calls}, open_gallery calls=${gallery.calls.size}")
        assertEquals(1, playMusic.calls.size)
        assertEquals(1, gallery.calls.size)
    }

    @Test fun plainQuestionAnswersWithoutTools() = runBlocking {
        assumeTrue("nexsora.llamaUrl tidak diisi", url.isNotBlank())
        val (o, manager) = orchestrator()
        manager.load()
        val final = o.handle("Apa ibu kota Indonesia? Jawab singkat.", emptyList()).toList()
            .filterIsInstance<OrchestratorEvent.Final>().single()
        println("FINAL[${final.engine}/${final.model}]: ${final.text}")
        assertEquals(EngineKind.LOCAL, final.engine)
        assertTrue(openApp.calls.isEmpty() && gallery.calls.isEmpty() && playMusic.calls.isEmpty())
        assertTrue(final.text.isNotBlank())
    }
}
