package id.nexsora.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class PlannedStep(val tool: String, val parameters: Map<String, String>)

sealed interface AIOutput {
    data class Answer(val text: String) : AIOutput
    data class Plan(val description: String, val steps: List<PlannedStep>) : AIOutput
}

/**
 * Mengubah teks keluaran model menjadi [AIOutput].
 * Model diminta membalas JSON, tapi model kecil sering membungkus dengan ```json, menambah
 * teks, atau langsung menjawab biasa. Parser ini toleran: bila tidak ada JSON valid,
 * seluruh teks dianggap jawaban biasa (tidak pernah dianggap rencana tindakan).
 */
class AIOutputParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String): AIOutput {
        // Model penalaran (mis. Qwen3) bisa menyertakan blok <think>…</think>; bukan bagian jawaban.
        val text = raw.replace(Regex("(?s)<think>.*?</think>"), "").trim()
        val obj = extractJsonObject(text) ?: return AIOutput.Answer(text)
        return fromObject(obj) ?: AIOutput.Answer(stripJsonNoise(text))
    }

    private fun fromObject(obj: JsonObject): AIOutput? {
        val type = obj.str("type")?.lowercase()
        val stepsEl = obj["steps"]
        val singleTool = obj.str("tool")
        return when {
            type == "answer" || (type == null && obj.str("text") != null && stepsEl == null && singleTool == null) ->
                obj.str("text")?.let { AIOutput.Answer(it) }
            stepsEl is JsonArray -> {
                val steps = stepsEl.mapNotNull { (it as? JsonObject)?.toStep() }
                if (steps.isEmpty()) obj.str("text")?.let { AIOutput.Answer(it) }
                else AIOutput.Plan(obj.str("description") ?: "", steps)
            }
            singleTool != null -> obj.toStep()?.let { AIOutput.Plan(obj.str("description") ?: "", listOf(it)) }
            else -> null
        }
    }

    private fun JsonObject.toStep(): PlannedStep? {
        val tool = str("tool")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val params = (this["parameters"] as? JsonObject ?: this["params"] as? JsonObject ?: JsonObject(emptyMap()))
            .mapNotNull { (k, v) -> v.asParamString()?.let { k to it } }
            .toMap()
        return PlannedStep(tool, params)
    }

    private fun JsonElement.asParamString(): String? = when (this) {
        is JsonNull -> null
        is JsonPrimitive -> contentOrNull
        else -> toString()
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull

    private fun stripJsonNoise(text: String) = text.replace("```json", "").replace("```", "").trim()

    /** Cari objek JSON pertama yang seimbang kurungnya dan bisa di-parse. */
    internal fun extractJsonObject(text: String): JsonObject? {
        var start = text.indexOf('{')
        while (start >= 0) {
            val end = findMatchingBrace(text, start)
            if (end > start) {
                val candidate = text.substring(start, end + 1)
                runCatching { json.parseToJsonElement(candidate) }.getOrNull()?.let {
                    if (it is JsonObject) return it
                }
            }
            start = text.indexOf('{', start + 1)
        }
        return null
    }

    private fun findMatchingBrace(text: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escape -> escape = false
                    c == '\\' -> escape = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return i }
            }
        }
        return -1
    }
}
