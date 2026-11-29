package id.nexsora.tools

import id.nexsora.core.NxLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout

fun interface PermissionChecker {
    /** Kembalikan daftar permission yang BELUM diberikan. */
    fun missing(permissions: List<String>): List<String>
}

data class ToolLogEntry(val timestamp: Long, val action: ToolAction, val result: ToolResult)

/** Riwayat eksekusi tool (di memori, maks [capacity]) untuk ditampilkan di Pengaturan. */
class ToolExecutionLog(private val capacity: Int = 50) {
    private val _entries = MutableStateFlow<List<ToolLogEntry>>(emptyList())
    val entries: StateFlow<List<ToolLogEntry>> = _entries

    fun add(entry: ToolLogEntry) = _entries.update { (listOf(entry) + it).take(capacity) }
    fun clear() { _entries.value = emptyList() }
}

class DefaultToolExecutor(
    private val registry: ToolRegistry,
    private val validator: ActionValidator,
    private val permissions: PermissionChecker = PermissionChecker { emptyList() },
    private val log: ToolExecutionLog? = null,
    private val timeoutMs: Long = 60_000,
    private val clock: () -> Long = System::currentTimeMillis,
) : ToolExecutor {

    override suspend fun execute(action: ToolAction): ToolResult {
        val result = executeInternal(action)
        log?.add(ToolLogEntry(clock(), action, result))
        NxLog.d("Tool", "${action.tool} -> success=${result.success} ${result.error ?: result.message}")
        return result
    }

    private suspend fun executeInternal(action: ToolAction): ToolResult {
        val validated = when (val v = validator.validate(action)) {
            is ValidationResult.Invalid -> return ToolResult.fail(action.tool, v.reason)
            is ValidationResult.Valid -> v.action
        }
        val tool = registry.get(validated.tool) ?: return ToolResult.fail(action.tool, "Tool tidak tersedia")
        val missing = permissions.missing(tool.definition.requiredPermissions)
        if (missing.isNotEmpty()) {
            return ToolResult.fail(action.tool, "Izin belum diberikan: ${missing.joinToString()}")
        }
        return try {
            withTimeout(timeoutMs) { tool.execute(validated) }
        } catch (e: TimeoutCancellationException) {
            ToolResult.fail(action.tool, "Waktu habis (${timeoutMs / 1000} detik)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            ToolResult.fail(action.tool, "Ditolak sistem Android: ${e.message ?: "SecurityException"}")
        } catch (e: Exception) {
            NxLog.e("Tool", "Tool ${action.tool} gagal", e)
            ToolResult.fail(action.tool, "Kesalahan: ${e.message ?: e::class.simpleName}")
        }
    }
}
