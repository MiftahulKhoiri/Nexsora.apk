package id.nexsora.task

import id.nexsora.tools.ToolExecutor
import id.nexsora.tools.ToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

fun interface ConfirmationGate {
    /** Tanyakan ke pengguna; true bila diizinkan. */
    suspend fun confirm(task: Task, step: TaskStep): Boolean
}

/**
 * Menjalankan langkah-langkah [Task] secara berurutan lewat [ToolExecutor].
 * - Langkah yang bergantung pada langkah gagal ditandai CANCELLED (tidak dijalankan).
 * - Retry terbatas hanya untuk hasil yang menandai `retryable=true`.
 * - Pembatalan coroutine menandai task CANCELLED lalu diteruskan.
 */
class TaskRunner(
    private val executor: ToolExecutor,
    private val gate: ConfirmationGate = ConfirmationGate { _, _ -> false },
    private val stepTimeoutMs: Long = 90_000,
    private val maxRetries: Int = 1,
) {
    suspend fun run(task: Task, confirmSteps: Set<Int> = emptySet(), onUpdate: suspend (Task) -> Unit = {}): Task {
        var current = task.copy(status = TaskStatus.RUNNING)
        onUpdate(current)
        try {
            for (original in task.steps) {
                val dep = original.dependsOn
                if (dep != null && current.steps.first { it.index == dep }.status != TaskStatus.SUCCESS) {
                    current = current.withStep(
                        original.copy(
                            status = TaskStatus.CANCELLED,
                            result = ToolResult.fail(original.action.tool, "Dilewati karena langkah ${dep + 1} tidak berhasil"),
                        )
                    )
                    onUpdate(current)
                    continue
                }

                if (original.index in confirmSteps) {
                    current = current.withStep(original.copy(status = TaskStatus.WAITING_CONFIRMATION))
                        .copy(status = TaskStatus.WAITING_CONFIRMATION)
                    onUpdate(current)
                    val allowed = gate.confirm(current, original)
                    if (!allowed) {
                        current = current.withStep(
                            original.copy(
                                status = TaskStatus.CANCELLED,
                                result = ToolResult.fail(original.action.tool, "Ditolak oleh pengguna"),
                            )
                        ).copy(status = TaskStatus.RUNNING)
                        onUpdate(current)
                        continue
                    }
                    current = current.copy(status = TaskStatus.RUNNING)
                }

                var step = original.copy(status = TaskStatus.RUNNING)
                current = current.withStep(step)
                onUpdate(current)

                var result: ToolResult
                var attempts = 0
                while (true) {
                    attempts++
                    result = try {
                        withTimeout(stepTimeoutMs) { executor.execute(step.action) }
                    } catch (e: TimeoutCancellationException) {
                        ToolResult.fail(step.action.tool, "Waktu langkah habis")
                    }
                    val retryable = !result.success && result.data["retryable"] == "true"
                    if (!retryable || attempts > maxRetries) break
                }
                step = step.copy(
                    status = if (result.success) TaskStatus.SUCCESS else TaskStatus.FAILED,
                    result = result,
                    attempts = attempts,
                )
                current = current.withStep(step)
                onUpdate(current)
            }
        } catch (e: CancellationException) {
            val cancelled = current.copy(
                status = TaskStatus.CANCELLED,
                steps = current.steps.map {
                    if (it.status == TaskStatus.PENDING || it.status == TaskStatus.RUNNING ||
                        it.status == TaskStatus.WAITING_CONFIRMATION
                    ) it.copy(status = TaskStatus.CANCELLED) else it
                },
            )
            onUpdate(cancelled)
            throw e
        }

        val final = current.copy(
            status = if (current.steps.all { it.status == TaskStatus.SUCCESS }) TaskStatus.SUCCESS else TaskStatus.FAILED
        )
        onUpdate(final)
        return final
    }
}
