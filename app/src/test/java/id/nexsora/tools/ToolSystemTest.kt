package id.nexsora.tools

import id.nexsora.FakeTool
import id.nexsora.appNameParam
import id.nexsora.levelParam
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {
    @Test fun registerAndUnregister() {
        val r = ToolRegistry()
        r.register(FakeTool("open_app"))
        assertTrue(r.get("open_app") != null)
        assertTrue(r.unregister("open_app"))
        assertNull(r.get("open_app"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateRejected() {
        val r = ToolRegistry()
        r.register(FakeTool("a"))
        r.register(FakeTool("a"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidNameRejected() {
        ToolRegistry().register(FakeTool("Open App"))
    }
}

class ActionValidatorTest {
    private val registry = ToolRegistry().apply {
        register(FakeTool("open_app", listOf(appNameParam)))
        register(FakeTool("set_volume", listOf(levelParam, ToolParameter("direction", ParamType.STRING, "", allowed = listOf("up", "down")))))
        register(FakeTool("danger", risk = ToolRiskLevel.HIGH))
    }

    @Test fun unknownTool() {
        val v = ActionValidator(registry).validate(ToolAction("hack_phone"))
        assertTrue(v is ValidationResult.Invalid)
    }

    @Test fun missingRequired() {
        val v = ActionValidator(registry).validate(ToolAction("open_app"))
        assertTrue(v is ValidationResult.Invalid)
    }

    @Test fun intRangeAndPercent() {
        val val1 = ActionValidator(registry).validate(ToolAction("set_volume", mapOf("level" to "40%")))
        assertEquals("40", (val1 as ValidationResult.Valid).action.parameters["level"])
        val bad = ActionValidator(registry).validate(ToolAction("set_volume", mapOf("level" to "150")))
        assertTrue(bad is ValidationResult.Invalid)
        val nan = ActionValidator(registry).validate(ToolAction("set_volume", mapOf("level" to "keras")))
        assertTrue(nan is ValidationResult.Invalid)
    }

    @Test fun enumAllowedAndUnknownParamsDropped() {
        val ok = ActionValidator(registry).validate(ToolAction("set_volume", mapOf("direction" to "UP", "x" to "1")))
        ok as ValidationResult.Valid
        assertEquals(mapOf("direction" to "up"), ok.action.parameters)
        val bad = ActionValidator(registry).validate(ToolAction("set_volume", mapOf("direction" to "sideways")))
        assertTrue(bad is ValidationResult.Invalid)
    }

    @Test fun disabledTool() {
        val v = ActionValidator(registry) { it != "open_app" }.validate(ToolAction("open_app", mapOf("app_name" to "YouTube")))
        assertTrue(v is ValidationResult.Invalid)
    }

    @Test fun highRiskNeedsConfirmation() {
        val v = ActionValidator(registry).validate(ToolAction("danger")) as ValidationResult.Valid
        assertTrue(v.needsConfirmation)
    }
}

class DefaultToolExecutorTest {
    @Test fun failureFromExceptionIsStructured() = runTest {
        val reg = ToolRegistry().apply { register(FakeTool("boom") { throw IllegalStateException("rusak") }) }
        val r = DefaultToolExecutor(reg, ActionValidator(reg)).execute(ToolAction("boom"))
        assertFalse(r.success)
        assertTrue(r.error!!.contains("rusak"))
    }

    @Test fun missingPermissionBlocksExecution() = runTest {
        val tool = FakeTool("cam")
        val reg = ToolRegistry().apply {
            register(object : Tool by tool {
                override val definition = tool.definition.copy(requiredPermissions = listOf("android.permission.CAMERA"))
            })
        }
        val r = DefaultToolExecutor(reg, ActionValidator(reg), PermissionChecker { it }).execute(ToolAction("cam"))
        assertFalse(r.success)
        assertTrue(tool.calls.isEmpty())
    }

    @Test fun timeout() = runTest {
        val reg = ToolRegistry().apply { register(FakeTool("slow") { error("never") }.let { slow ->
            object : Tool {
                override val definition = slow.definition
                override suspend fun execute(action: ToolAction): ToolResult { delay(10_000); return ToolResult.ok("slow", "") }
            }
        }) }
        val r = DefaultToolExecutor(reg, ActionValidator(reg), timeoutMs = 100).execute(ToolAction("slow"))
        assertFalse(r.success)
        assertTrue(r.error!!.contains("Waktu habis"))
    }

    @Test fun logRecordsEntries() = runTest {
        val reg = ToolRegistry().apply { register(FakeTool("a")) }
        val log = ToolExecutionLog()
        DefaultToolExecutor(reg, ActionValidator(reg), log = log).execute(ToolAction("a"))
        assertEquals(1, log.entries.value.size)
    }
}
