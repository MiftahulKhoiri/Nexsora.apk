package id.nexsora.task

import id.nexsora.tools.ToolAction
import id.nexsora.tools.ToolResult

enum class TaskStatus { PENDING, RUNNING, SUCCESS, FAILED, CANCELLED, WAITING_CONFIRMATION }

data class TaskStep(
    val index: Int,
    val action: ToolAction,
    val status: TaskStatus = TaskStatus.PENDING,
    val result: ToolResult? = null,
    /** Indeks langkah yang harus sukses lebih dulu. Default: langkah sebelumnya. */
    val dependsOn: Int? = null,
    val attempts: Int = 0,
)

data class Task(
    val id: String,
    val description: String,
    val steps: List<TaskStep>,
    val status: TaskStatus = TaskStatus.PENDING,
) {
    val isFinished: Boolean
        get() = status == TaskStatus.SUCCESS || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED

    fun withStep(step: TaskStep) = copy(steps = steps.map { if (it.index == step.index) step else it })
}
