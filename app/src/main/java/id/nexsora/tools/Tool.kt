package id.nexsora.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class ToolRiskLevel {
    /** Hanya membaca / membuka sesuatu. */
    LOW,
    /** Mengubah keadaan perangkat yang mudah dikembalikan (volume, senter). */
    MEDIUM,
    /** Tindakan yang perlu konfirmasi pengguna sebelum dijalankan. */
    HIGH,
}

enum class ToolCategory(val label: String) {
    APP("Aplikasi"), MUSIC("Musik"), GALLERY("Galeri"), SYSTEM("Sistem"), BROWSER("Browser"),
}

enum class ParamType { STRING, INT, BOOLEAN }

data class ToolParameter(
    val name: String,
    val type: ParamType,
    val description: String,
    val required: Boolean = false,
    val min: Int? = null,
    val max: Int? = null,
    val allowed: List<String>? = null,
    /**
     * Nilai wajib berasal dari ucapan pengguna (bukan karangan AI). Bila tidak ditemukan di
     * permintaan pengguna, langkah tidak langsung dijalankan tetapi meminta konfirmasi.
     */
    val grounded: Boolean = false,
)

data class ToolDefinition(
    val name: String,
    val description: String,
    val category: ToolCategory,
    val parameters: List<ToolParameter> = emptyList(),
    val risk: ToolRiskLevel = ToolRiskLevel.LOW,
    /** Permission Android (manifest/runtime) yang wajib sudah diberikan. */
    val requiredPermissions: List<String> = emptyList(),
)

/** Argumen tool dalam bentuk string mentah dari AI; konversi tipe dilakukan [ActionValidator]. */
data class ToolAction(val tool: String, val parameters: Map<String, String> = emptyMap()) {
    fun string(name: String): String? = parameters[name]?.trim()?.takeIf { it.isNotEmpty() }
    fun int(name: String): Int? = parameters[name]?.trim()?.toIntOrNull()
    fun bool(name: String): Boolean? = parameters[name]?.trim()?.lowercase()?.let {
        when (it) { "true", "ya", "1", "on" -> true; "false", "tidak", "0", "off" -> false; else -> null }
    }
}

data class ToolResult(
    val success: Boolean,
    val tool: String,
    val message: String = "",
    val error: String? = null,
    val data: Map<String, String> = emptyMap(),
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("success", success)
        put("tool", tool)
        if (message.isNotEmpty()) put("message", message)
        if (error != null) put("error", error)
        if (data.isNotEmpty()) put("data", JsonObject(data.mapValues { JsonPrimitive(it.value) }))
    }

    companion object {
        fun ok(tool: String, message: String, data: Map<String, String> = emptyMap()) =
            ToolResult(true, tool, message = message, data = data)

        fun fail(tool: String, error: String, data: Map<String, String> = emptyMap()) =
            ToolResult(false, tool, error = error, data = data)
    }
}

interface Tool {
    val definition: ToolDefinition
    suspend fun execute(action: ToolAction): ToolResult
}

interface ToolExecutor {
    suspend fun execute(action: ToolAction): ToolResult
}
