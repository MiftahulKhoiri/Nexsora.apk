package id.nexsora.ai.router

import id.nexsora.ai.AIEngine
import id.nexsora.ai.AIRequest
import id.nexsora.ai.EngineKind

enum class AIMode(val label: String, val description: String) {
    LOCAL_ONLY("Lokal saja", "Semua tugas memakai AI lokal"),
    ONLINE_ONLY("Online saja", "Semua tugas memakai AI online"),
    HYBRID_AUTO("Hybrid otomatis", "Router memilih sesuai kompleksitas"),
    LOCAL_FIRST("Lokal dulu", "AI lokal dulu, online bila gagal & diizinkan"),
    MANUAL("Manual", "Engine dipilih pengguna"),
}

data class RouterPolicy(
    val mode: AIMode,
    val manualEngine: EngineKind,
    val allowOnlineFallback: Boolean,
    val ruleFallback: Boolean,
)

enum class Complexity { SIMPLE, COMPLEX }

object ComplexityEstimator {
    private val complexHints = Regex(
        """\b(jelaskan|analisis|analisa|bandingkan|kenapa|mengapa|bagaimana cara|buatkan|tuliskan|ringkas|rangkum|terjemahkan|kode|program|explain|analy[sz]e|compare|why|write|summari[sz]e|translate|code)\b"""
    )

    fun estimate(request: AIRequest): Complexity {
        val text = request.lastUserText.lowercase()
        return if (text.length > 400 || complexHints.containsMatchIn(text)) Complexity.COMPLEX else Complexity.SIMPLE
    }
}

/**
 * Menentukan urutan engine yang dicoba untuk sebuah request.
 * Orchestrator mencoba sesuai urutan dan berpindah bila engine tidak tersedia atau gagal.
 *
 * Kebijakan privasi: request yang menandai [AIRequest.containsPrivateData] tidak pernah
 * dikirim ke online secara otomatis (fallback/hybrid). Hanya bila pengguna sendiri memilih
 * ONLINE_ONLY atau MANUAL=ONLINE.
 */
class AIModelRouter(
    private val local: AIEngine,
    private val online: AIEngine,
    private val rule: AIEngine,
    private val policy: () -> RouterPolicy,
) {
    suspend fun candidates(request: AIRequest): List<AIEngine> {
        val p = policy()
        val autoOnlineAllowed = !request.containsPrivateData
        val list = when (p.mode) {
            AIMode.LOCAL_ONLY -> listOf(local)
            AIMode.ONLINE_ONLY -> listOf(online)
            AIMode.MANUAL -> listOf(byKind(p.manualEngine))
            AIMode.LOCAL_FIRST ->
                if (p.allowOnlineFallback && autoOnlineAllowed) listOf(local, online) else listOf(local)
            AIMode.HYBRID_AUTO -> {
                val complex = ComplexityEstimator.estimate(request) == Complexity.COMPLEX
                when {
                    !autoOnlineAllowed -> listOf(local)
                    complex && online.isAvailable() -> listOf(online, local)
                    p.allowOnlineFallback -> listOf(local, online)
                    else -> listOf(local)
                }
            }
        }
        return if (p.ruleFallback && rule !in list) list + rule else list
    }

    suspend fun selectEngine(request: AIRequest): AIEngine = candidates(request).first()

    private fun byKind(kind: EngineKind) = when (kind) {
        EngineKind.LOCAL -> local
        EngineKind.ONLINE -> online
        EngineKind.RULE -> rule
    }
}
