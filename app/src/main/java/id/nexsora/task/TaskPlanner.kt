package id.nexsora.task

import id.nexsora.ai.AIOutput
import id.nexsora.tools.ActionValidator
import id.nexsora.tools.ToolAction
import id.nexsora.tools.ValidationResult
import java.util.UUID

sealed interface PlanResult {
    data class Created(val task: Task, val confirmSteps: Set<Int>) : PlanResult
    data class Rejected(val reasons: List<String>) : PlanResult
}

/**
 * Mengubah rencana dari AI menjadi [Task] terstruktur.
 * Setiap langkah divalidasi lebih dulu; rencana dengan langkah tidak valid ditolak utuh
 * (alasannya dikirim balik ke AI) sehingga tidak ada eksekusi setengah jalan dari rencana rusak.
 */
class TaskPlanner(
    private val validator: ActionValidator,
    private val maxSteps: Int = 6,
    private val idGenerator: () -> String = { "task_" + UUID.randomUUID().toString().take(8) },
) {
    fun create(plan: AIOutput.Plan): PlanResult {
        if (plan.steps.isEmpty()) return PlanResult.Rejected(listOf("Rencana tidak berisi langkah"))
        if (plan.steps.size > maxSteps) {
            return PlanResult.Rejected(listOf("Rencana terlalu panjang (${plan.steps.size} langkah, maks $maxSteps)"))
        }
        val reasons = mutableListOf<String>()
        val steps = mutableListOf<TaskStep>()
        val confirm = mutableSetOf<Int>()
        plan.steps.forEachIndexed { i, s ->
            when (val v = validator.validate(ToolAction(s.tool, s.parameters))) {
                is ValidationResult.Invalid -> reasons += "Langkah ${i + 1} (${s.tool}): ${v.reason}"
                is ValidationResult.Valid -> {
                    steps += TaskStep(index = i, action = v.action, dependsOn = if (i == 0) null else i - 1)
                    if (v.needsConfirmation) confirm += i
                }
            }
        }
        if (reasons.isNotEmpty()) return PlanResult.Rejected(reasons)
        val description = plan.description.ifBlank { steps.joinToString(" → ") { it.action.tool } }
        return PlanResult.Created(Task(idGenerator(), description, steps), confirm)
    }
}
