package id.nexsora.task

import id.nexsora.FakeTool
import id.nexsora.ai.AIOutput
import id.nexsora.ai.PlannedStep
import id.nexsora.tools.ActionValidator
import id.nexsora.tools.DefaultToolExecutor
import id.nexsora.tools.ToolRegistry
import id.nexsora.tools.ToolResult
import id.nexsora.tools.ToolRiskLevel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRunnerTest {
    private var flaky = 0
    private val danger = FakeTool("danger", risk = ToolRiskLevel.HIGH)
    private val flakyTool = FakeTool("flaky") {
        flaky++
        if (flaky == 1) ToolResult.fail("flaky", "sibuk", mapOf("retryable" to "true")) else ToolResult.ok("flaky", "ok")
    }
    private val registry = ToolRegistry().apply { register(FakeTool("a")); register(danger); register(flakyTool) }
    private val validator = ActionValidator(registry)
    private val executor = DefaultToolExecutor(registry, validator)
    private val planner = TaskPlanner(validator, maxSteps = 3) { "task_t" }

    private fun plan(vararg tools: String) = AIOutput.Plan("uji", tools.map { PlannedStep(it, emptyMap()) })

    @Test fun plannerRejectsTooLongAndUnknown() {
        assertTrue(planner.create(plan("a", "a", "a", "a")) is PlanResult.Rejected)
        val r = planner.create(plan("a", "ghost")) as PlanResult.Rejected
        assertTrue(r.reasons.single().contains("ghost"))
    }

    @Test fun confirmationDeniedSkipsTool() = runTest {
        val created = planner.create(plan("danger")) as PlanResult.Created
        assertEquals(setOf(0), created.confirmSteps)
        val seen = mutableListOf<TaskStatus>()
        val t = TaskRunner(executor, ConfirmationGate { _, _ -> false }).run(created.task, created.confirmSteps) { seen += it.status }
        assertTrue(TaskStatus.WAITING_CONFIRMATION in seen)
        assertEquals(TaskStatus.CANCELLED, t.steps.single().status)
        assertTrue(danger.calls.isEmpty())
    }

    @Test fun confirmationAllowedRunsTool() = runTest {
        val created = planner.create(plan("danger")) as PlanResult.Created
        val t = TaskRunner(executor, ConfirmationGate { _, _ -> true }).run(created.task, created.confirmSteps)
        assertEquals(TaskStatus.SUCCESS, t.status)
        assertEquals(1, danger.calls.size)
    }

    @Test fun retryableFailureRetriedOnce() = runTest {
        val created = planner.create(plan("flaky")) as PlanResult.Created
        val t = TaskRunner(executor).run(created.task)
        assertEquals(TaskStatus.SUCCESS, t.status)
        assertEquals(2, t.steps.single().attempts)
    }

    @Test fun cancellationMarksTaskCancelled() = runTest {
        val gate = CompletableDeferred<Boolean>()
        val created = planner.create(plan("danger", "a")) as PlanResult.Created
        var last: Task? = null
        val job = async { TaskRunner(executor, ConfirmationGate { _, _ -> gate.await() }).run(created.task, created.confirmSteps) { last = it } }
        yield()
        job.cancel()
        runCatching { job.await() }
        assertEquals(TaskStatus.CANCELLED, last!!.status)
        assertTrue(last!!.steps.all { it.status == TaskStatus.CANCELLED })
    }
}
