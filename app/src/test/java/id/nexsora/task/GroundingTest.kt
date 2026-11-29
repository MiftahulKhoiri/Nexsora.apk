package id.nexsora.task

import id.nexsora.FakeTool
import id.nexsora.ai.AIOutput
import id.nexsora.ai.PlannedStep
import id.nexsora.ai.PromptManager
import id.nexsora.data.UserProfile
import id.nexsora.tools.ActionValidator
import id.nexsora.tools.DefaultToolExecutor
import id.nexsora.tools.ParamType
import id.nexsora.tools.ToolParameter
import id.nexsora.tools.ToolRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundingTest {
    private val openUrl = FakeTool("open_url", listOf(ToolParameter("url", ParamType.STRING, "url", required = true, grounded = true)))
    private val registry = ToolRegistry().apply { register(openUrl) }
    private val planner = TaskPlanner(ActionValidator(registry)) { "t" }

    private fun plan(url: String) = AIOutput.Plan("x", listOf(PlannedStep("open_url", mapOf("url" to url))))

    @Test fun mentionRules() {
        assertTrue(Grounding.isMentioned("https://github.com", "buka github.com"))
        assertTrue(Grounding.isMentioned("https://www.google.com", "buka situs google"))
        assertTrue(Grounding.isMentioned("https://www.tokopedia.co.id", "buka tokopedia"))
        assertFalse(Grounding.isMentioned("https://api.example.com/welcomes", "selamat sore"))
        assertFalse(Grounding.isMentioned("https://googleads.com", "buka goo"))
    }

    /** Kasus nyata: pengguna menyapa, model mengarang URL → tidak boleh dibuka tanpa izin. */
    @Test fun hallucinatedUrlNeedsConfirmationAndIsNotOpenedWhenDenied() = runTest {
        val created = planner.create(plan("https://api.example.com/welcomes"), "selamat sore") as PlanResult.Created
        assertEquals(setOf(0), created.confirmSteps)
        val t = TaskRunner(DefaultToolExecutor(registry, ActionValidator(registry))) // gerbang default: tolak
            .run(created.task, created.confirmSteps)
        assertEquals(TaskStatus.CANCELLED, t.steps.single().status)
        assertTrue(openUrl.calls.isEmpty())
    }

    @Test fun mentionedUrlRunsWithoutConfirmation() {
        val created = planner.create(plan("https://github.com"), "tolong buka github.com") as PlanResult.Created
        assertTrue(created.confirmSteps.isEmpty())
    }

    @Test fun promptHasGreetingRuleAndProfile() {
        val pm = PromptManager { "2026-01-01T10:00" }
        val withProfile = pm.systemPrompt(emptyList(), UserProfile(name = "Miftahul", callName = "Mas Khoiri"))
        assertTrue(withProfile.contains("selamat sore"))
        assertTrue(withProfile.contains("Mas Khoiri"))
        assertFalse(pm.systemPrompt(emptyList(), null).contains("Tentang pengguna"))
    }
}
