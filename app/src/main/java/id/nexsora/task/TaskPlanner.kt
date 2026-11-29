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
 *
 * Grounding: parameter bertanda `grounded` (mis. URL) harus berasal dari ucapan pengguna.
 * Bila AI mengarang nilainya (mis. "https://api.example.com" saat pengguna hanya menyapa),
 * langkah itu tidak dijalankan otomatis tetapi menunggu konfirmasi pengguna.
 */
class TaskPlanner(
    private val validator: ActionValidator,
    private val maxSteps: Int = 6,
    private val idGenerator: () -> String = { "task_" + UUID.randomUUID().toString().take(8) },
) {
    fun create(plan: AIOutput.Plan, userText: String = ""): PlanResult {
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
                    val ungrounded = v.groundedParams.any { name ->
                        val value = v.action.parameters[name]
                        value != null && !Grounding.isMentioned(value, userText)
                    }
                    if (v.needsConfirmation || ungrounded) confirm += i
                }
            }
        }
        if (reasons.isNotEmpty()) return PlanResult.Rejected(reasons)
        val description = plan.description.ifBlank { steps.joinToString(" → ") { it.action.tool } }
        return PlanResult.Created(Task(idGenerator(), description, steps), confirm)
    }
}

/** Apakah sebuah nilai (teks atau URL) memang disebut pengguna. */
object Grounding {
    private val schemeRegex = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

    fun isMentioned(value: String, userText: String): Boolean {
        val text = userText.lowercase()
        val v = value.trim().lowercase()
        if (v.isEmpty() || text.isBlank()) return false
        if (text.contains(v)) return true
        val host = urlHost(v) ?: return false
        if (text.contains(host)) return true
        // "buka situs google" → https://www.google.com : cocokkan label utama domain.
        val labels = host.removePrefix("www.").split('.').filter { it.isNotEmpty() }
        val main = when {
            labels.size >= 3 && labels[labels.size - 2].length <= 3 -> labels[labels.size - 3] // mis. tokopedia.co.id
            labels.size >= 2 -> labels[labels.size - 2]
            else -> labels.firstOrNull()
        } ?: return false
        return main.length >= 3 && Regex("\\b${Regex.escape(main)}\\b").containsMatchIn(text)
    }

    private fun urlHost(v: String): String? {
        val noScheme = v.replace(schemeRegex, "")
        val host = noScheme.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        return host.takeIf { it.contains('.') }
    }
}
