package id.nexsora.ai.rule

import id.nexsora.ai.AIEngine
import id.nexsora.ai.AIError
import id.nexsora.ai.AIRequest
import id.nexsora.ai.AIResponse
import id.nexsora.ai.EngineKind
import id.nexsora.ai.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Engine cadangan tanpa AI. Mengubah perintah eksplisit menjadi rencana (protokol JSON yang
 * sama dengan AI) dan merangkum HASIL_TOOL apa adanya. Tidak menjawab pertanyaan umum.
 */
class RuleBasedEngine(private val parser: CommandParser = CommandParser()) : AIEngine {
    override val kind = EngineKind.RULE
    override val displayName = "Perintah Dasar (tanpa AI)"
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun isAvailable() = true

    override suspend fun generate(request: AIRequest): AIResponse {
        val last = request.messages.lastOrNull { it.role == Role.USER }?.content.orEmpty()
        val text = when {
            last.startsWith("HASIL_TOOL:") -> answer(summarize(last.removePrefix("HASIL_TOOL:").substringBefore('\n').trim()))
            last.startsWith("RENCANA_DITOLAK:") -> answer(
                "Perintah tidak dapat dijalankan: " + last.removePrefix("RENCANA_DITOLAK:").substringBefore('\n').trim()
            )
            else -> {
                val steps = parser.parse(last) ?: return AIResponse.Failure(
                    AIError.ModelUnavailable("Tidak ada AI yang aktif dan perintah tidak dikenali sebagai perintah dasar"),
                    kind,
                )
                buildJsonObject {
                    put("type", "plan")
                    put("description", last.take(80))
                    putJsonArray("steps") {
                        for (s in steps) addJsonObject {
                            put("tool", s.tool)
                            putJsonObject("parameters") { s.parameters.forEach { (k, v) -> put(k, v) } }
                        }
                    }
                }.toString()
            }
        }
        return AIResponse.Success(text, kind, "rules")
    }

    private fun answer(text: String) = buildJsonObject { put("type", "answer"); put("text", text) }.toString()

    internal fun summarize(resultsJson: String): String {
        val arr = runCatching { json.parseToJsonElement(resultsJson) as? JsonArray }.getOrNull()
            ?: return "Hasil tindakan tidak dapat dibaca."
        return arr.mapNotNull { it as? JsonObject }.joinToString("\n") { r ->
            val ok = (r["success"] as? JsonPrimitive)?.contentOrNull == "true"
            val tool = (r["tool"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val msg = (r["message"] as? JsonPrimitive)?.contentOrNull
            val err = (r["error"] as? JsonPrimitive)?.contentOrNull
            if (ok) "✓ ${msg ?: tool}" else "✗ $tool gagal: ${err ?: "tanpa keterangan"}"
        }.ifEmpty { "Tidak ada tindakan yang dijalankan." }
    }
}
