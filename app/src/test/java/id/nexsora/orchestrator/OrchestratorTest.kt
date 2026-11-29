package id.nexsora.orchestrator

import id.nexsora.FakeTool
import id.nexsora.ai.AIError
import id.nexsora.ai.AIOutputParser
import id.nexsora.ai.AIResponse
import id.nexsora.ai.EngineKind
import id.nexsora.ai.FakeEngine
import id.nexsora.ai.PromptManager
import id.nexsora.ai.router.AIMode
import id.nexsora.ai.router.AIModelRouter
import id.nexsora.ai.router.RouterPolicy
import id.nexsora.ai.rule.RuleBasedEngine
import id.nexsora.appNameParam
import id.nexsora.task.TaskPlanner
import id.nexsora.task.TaskRunner
import id.nexsora.task.TaskStatus
import id.nexsora.tools.ActionValidator
import id.nexsora.tools.DefaultToolExecutor
import id.nexsora.tools.ToolRegistry
import id.nexsora.tools.ToolResult
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchestratorTest {
    private val openApp = FakeTool("open_app", listOf(appNameParam)) { a ->
        if (a.string("app_name") == "YouTube") ToolResult.ok("open_app", "YouTube dibuka")
        else ToolResult.fail("open_app", "Aplikasi tidak ditemukan")
    }
    private val gallery = FakeTool("open_gallery")
    private val registry = ToolRegistry().apply { register(openApp); register(gallery) }
    private val validator = ActionValidator(registry)

    private fun orchestrator(local: FakeEngine, online: FakeEngine = FakeEngine(EngineKind.ONLINE, available = false),
                             policy: RouterPolicy = RouterPolicy(AIMode.LOCAL_FIRST, EngineKind.LOCAL, true, true)) =
        AIOrchestrator(
            router = AIModelRouter(local, online, RuleBasedEngine()) { policy },
            prompts = PromptManager { "2026-01-01T10:00" },
            parser = AIOutputParser(),
            planner = TaskPlanner(validator),
            runner = TaskRunner(DefaultToolExecutor(registry, validator)),
            toolDefinitions = { registry.definitions() },
            promptBudgetChars = { 20_000 },
        )

    @Test fun planThenAnswerLoop() = runTest {
        var call = 0
        val local = FakeEngine(EngineKind.LOCAL) { req ->
            call++
            if (call == 1) AIResponse.Success("""{"type":"plan","steps":[{"tool":"open_app","parameters":{"app_name":"YouTube"}}]}""", EngineKind.LOCAL, "m")
            else {
                assertTrue(req.messages.last().content.startsWith("HASIL_TOOL:"))
                assertTrue(req.messages.last().content.contains("YouTube dibuka"))
                AIResponse.Success("""{"type":"answer","text":"YouTube sudah dibuka."}""", EngineKind.LOCAL, "m")
            }
        }
        val events = orchestrator(local).handle("Buka YouTube", emptyList()).toList()
        val final = events.filterIsInstance<OrchestratorEvent.Final>().single()
        assertEquals("YouTube sudah dibuka.", final.text)
        assertTrue(final.success)
        assertEquals(1, openApp.calls.size)
        val lastTask = events.filterIsInstance<OrchestratorEvent.TaskUpdated>().last().task
        assertEquals(TaskStatus.SUCCESS, lastTask.status)
        assertTrue(local.requests.first().messages.first().content.contains("open_app"))
    }

    @Test fun failedToolMarksFinalUnsuccessful() = runTest {
        var call = 0
        val local = FakeEngine(EngineKind.LOCAL) {
            call++
            if (call == 1) AIResponse.Success("""{"type":"plan","steps":[{"tool":"open_app","parameters":{"app_name":"Tidakada"}},{"tool":"open_gallery"}]}""", EngineKind.LOCAL, "m")
            else AIResponse.Success("""{"type":"answer","text":"Maaf, aplikasinya tidak ada."}""", EngineKind.LOCAL, "m")
        }
        val events = orchestrator(local).handle("buka tidakada lalu galeri", emptyList()).toList()
        assertFalse(events.filterIsInstance<OrchestratorEvent.Final>().single().success)
        val task = events.filterIsInstance<OrchestratorEvent.TaskUpdated>().last().task
        assertEquals(TaskStatus.FAILED, task.steps[0].status)
        assertEquals(TaskStatus.CANCELLED, task.steps[1].status) // bergantung pada langkah 1
        assertTrue(gallery.calls.isEmpty())
    }

    @Test fun invalidToolIsRejectedNotExecuted() = runTest {
        var call = 0
        val local = FakeEngine(EngineKind.LOCAL) { req ->
            call++
            if (call == 1) AIResponse.Success("""{"type":"plan","steps":[{"tool":"format_phone"}]}""", EngineKind.LOCAL, "m")
            else {
                assertTrue(req.messages.last().content.startsWith("RENCANA_DITOLAK"))
                AIResponse.Success("""{"type":"answer","text":"Tidak bisa."}""", EngineKind.LOCAL, "m")
            }
        }
        val final = orchestrator(local).handle("format hp", emptyList()).toList()
            .filterIsInstance<OrchestratorEvent.Final>().single()
        assertEquals("Tidak bisa.", final.text)
    }

    @Test fun repeatedPlanStopsLoop() = runTest {
        val local = FakeEngine(EngineKind.LOCAL) {
            AIResponse.Success("""{"type":"plan","steps":[{"tool":"open_gallery"}]}""", EngineKind.LOCAL, "m")
        }
        val events = orchestrator(local).handle("buka galeri", emptyList()).toList()
        assertEquals(1, gallery.calls.size)
        assertTrue(events.filterIsInstance<OrchestratorEvent.Final>().single().text.contains("mengulang"))
    }

    @Test fun fallsBackToRuleEngineWhenLocalDown() = runTest {
        val local = FakeEngine(EngineKind.LOCAL) { AIResponse.Failure(AIError.ModelUnavailable("server mati"), EngineKind.LOCAL) }
        val events = orchestrator(local).handle("buka galeri", emptyList()).toList()
        assertTrue(events.any { it is OrchestratorEvent.EngineFallback && it.from == EngineKind.LOCAL })
        val final = events.filterIsInstance<OrchestratorEvent.Final>().single()
        assertEquals(EngineKind.RULE, final.engine)
        assertTrue(final.success)
        assertEquals(1, gallery.calls.size)
    }

    @Test fun allEnginesFailReportsHonestly() = runTest {
        val local = FakeEngine(EngineKind.LOCAL) { AIResponse.Failure(AIError.ModelUnavailable("server mati"), EngineKind.LOCAL) }
        val final = orchestrator(local).handle("apa itu lubang hitam?", emptyList()).toList()
            .filterIsInstance<OrchestratorEvent.Final>().single()
        assertFalse(final.success)
        assertTrue(final.text.contains("server mati"))
    }
}
