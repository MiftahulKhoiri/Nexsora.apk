package id.nexsora

import id.nexsora.tools.ParamType
import id.nexsora.tools.Tool
import id.nexsora.tools.ToolAction
import id.nexsora.tools.ToolCategory
import id.nexsora.tools.ToolDefinition
import id.nexsora.tools.ToolParameter
import id.nexsora.tools.ToolResult
import id.nexsora.tools.ToolRiskLevel

/** Tool palsu untuk pengujian: mencatat panggilan dan mengembalikan hasil yang ditentukan. */
class FakeTool(
    name: String,
    params: List<ToolParameter> = emptyList(),
    risk: ToolRiskLevel = ToolRiskLevel.LOW,
    private val behavior: (ToolAction) -> ToolResult = { ToolResult.ok(it.tool, "ok ${it.tool}") },
) : Tool {
    val calls = mutableListOf<ToolAction>()
    override val definition = ToolDefinition(name, "fake $name", ToolCategory.SYSTEM, params, risk)
    override suspend fun execute(action: ToolAction): ToolResult {
        calls += action
        return behavior(action)
    }
}

val appNameParam = ToolParameter("app_name", ParamType.STRING, "nama", required = true)
val levelParam = ToolParameter("level", ParamType.INT, "level", min = 0, max = 100)
