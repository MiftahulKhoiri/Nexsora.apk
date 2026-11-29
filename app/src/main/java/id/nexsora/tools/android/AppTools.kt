package id.nexsora.tools.android

import id.nexsora.tools.ParamType
import id.nexsora.tools.Tool
import id.nexsora.tools.ToolAction
import id.nexsora.tools.ToolCategory
import id.nexsora.tools.ToolDefinition
import id.nexsora.tools.ToolParameter
import id.nexsora.tools.ToolResult

private val appNameParam = ToolParameter("app_name", ParamType.STRING, "Nama aplikasi seperti yang terlihat di layar, mis. YouTube", required = true)

class OpenAppTool(private val catalog: AppCatalog, private val bridge: ActivityBridge) : Tool {
    override val definition = ToolDefinition(
        name = "open_app",
        description = "Membuka aplikasi terpasang berdasarkan namanya",
        category = ToolCategory.APP,
        parameters = listOf(appNameParam),
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val name = action.string("app_name")!!
        return when (val m = catalog.find(name)) {
            AppMatch.NotFound -> ToolResult.fail(definition.name, "Aplikasi \"$name\" tidak ditemukan di perangkat")
            is AppMatch.Ambiguous -> ToolResult.fail(
                definition.name,
                "Ada beberapa aplikasi yang cocok dengan \"$name\": ${m.options.joinToString { it.label }}. Pilih salah satu.",
                data = mapOf("options" to m.options.joinToString("|") { it.label }),
            )
            is AppMatch.Found -> {
                val intent = catalog.launchIntent(m.app.packageName)
                    ?: return ToolResult.fail(definition.name, "${m.app.label} tidak memiliki layar pembuka")
                bridge.startActivity(intent)?.let { ToolResult.fail(definition.name, it) }
                    ?: ToolResult.ok(definition.name, "${m.app.label} dibuka", mapOf("package" to m.app.packageName))
            }
        }
    }
}

class FindAppTool(private val catalog: AppCatalog) : Tool {
    override val definition = ToolDefinition(
        name = "find_app",
        description = "Mencari aplikasi terpasang berdasarkan nama tanpa membukanya",
        category = ToolCategory.APP,
        parameters = listOf(appNameParam),
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val name = action.string("app_name")!!
        return when (val m = catalog.find(name)) {
            AppMatch.NotFound -> ToolResult.fail(definition.name, "Aplikasi \"$name\" tidak ditemukan")
            is AppMatch.Ambiguous -> ToolResult.ok(
                definition.name, "Beberapa aplikasi cocok: ${m.options.joinToString { it.label }}",
                mapOf("options" to m.options.joinToString("|") { it.label }),
            )
            is AppMatch.Found -> ToolResult.ok(
                definition.name, "Ditemukan: ${m.app.label}",
                mapOf("label" to m.app.label, "package" to m.app.packageName),
            )
        }
    }
}

class ListAppsTool(private val catalog: AppCatalog) : Tool {
    override val definition = ToolDefinition(
        name = "list_installed_apps",
        description = "Menampilkan daftar aplikasi yang bisa dibuka",
        category = ToolCategory.APP,
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val apps = catalog.launchableApps()
        val shown = apps.take(80).joinToString { it.label }
        val more = if (apps.size > 80) " (dan ${apps.size - 80} lainnya)" else ""
        return ToolResult.ok(definition.name, "${apps.size} aplikasi: $shown$more", mapOf("count" to apps.size.toString()))
    }
}
