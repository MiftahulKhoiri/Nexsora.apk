package id.nexsora.ai

import id.nexsora.tools.ToolDefinition
import id.nexsora.tools.ToolResult
import kotlinx.serialization.json.JsonArray

/**
 * Menyusun prompt: system prompt berisi protokol JSON dan daftar tool, riwayat percakapan
 * dipangkas sesuai anggaran konteks.
 */
class PromptManager(private val now: () -> String = { java.time.LocalDateTime.now().toString().take(16) }) {

    fun systemPrompt(tools: List<ToolDefinition>): String = buildString {
        appendLine("Kamu adalah NEXSORA, asisten AI di ponsel Android pengguna. Jawab dalam bahasa pengguna (default Bahasa Indonesia), singkat dan jujur.")
        appendLine("Waktu perangkat: ${now()}.")
        appendLine()
        appendLine("Balas HANYA dengan satu objek JSON, tanpa teks lain, dengan salah satu bentuk:")
        appendLine("""1) Jawaban: {"type":"answer","text":"..."}""")
        appendLine("""2) Rencana tindakan: {"type":"plan","description":"...","steps":[{"tool":"nama_tool","parameters":{"nama":"nilai"}}]}""")
        appendLine()
        appendLine("Aturan:")
        appendLine("- Gunakan rencana HANYA bila pengguna meminta tindakan di perangkat dan ada tool yang cocok.")
        appendLine("- Hanya pakai tool dari daftar di bawah. Jangan mengarang tool atau parameter.")
        appendLine("- Setelah tool dijalankan kamu akan menerima HASIL_TOOL. Laporkan hasil sebenarnya; jika gagal katakan gagal beserta alasannya. Jangan pernah mengaku berhasil bila success=false.")
        appendLine("- Jika hasil berisi pilihan yang ambigu, minta pengguna memilih.")
        appendLine("- Jika permintaan tidak bisa dilakukan dengan tool yang ada, jelaskan batasannya.")
        appendLine()
        appendLine("Daftar tool:")
        for (t in tools) {
            val params = if (t.parameters.isEmpty()) "tanpa parameter" else t.parameters.joinToString("; ") { p ->
                buildString {
                    append(p.name).append(" (").append(p.type.name.lowercase())
                    if (p.required) append(", wajib")
                    if (p.min != null || p.max != null) append(", ${p.min ?: ""}..${p.max ?: ""}")
                    if (p.allowed != null) append(", salah satu: ${p.allowed.joinToString("/")}")
                    append("): ").append(p.description)
                }
            }
            appendLine("- ${t.name}: ${t.description} | parameter: $params")
        }
    }

    fun toolResultsMessage(results: List<ToolResult>): ChatMessage =
        ChatMessage(
            Role.USER,
            "HASIL_TOOL: " + JsonArray(results.map { it.toJson() }).toString() +
                "\nSekarang balas dengan {\"type\":\"answer\",\"text\":\"...\"} yang melaporkan hasil ini kepada pengguna.",
        )

    fun rejectedPlanMessage(reasons: List<String>): ChatMessage =
        ChatMessage(
            Role.USER,
            "RENCANA_DITOLAK: " + reasons.joinToString("; ") +
                "\nPerbaiki rencana memakai tool & parameter yang valid, atau balas dengan type answer.",
        )

    /**
     * Gabungkan system prompt + riwayat, buang pesan terlama sampai muat dalam [maxChars].
     * Pesan pengguna terakhir selalu dipertahankan.
     */
    fun build(system: String, history: List<ChatMessage>, maxChars: Int): List<ChatMessage> {
        val budget = (maxChars - system.length).coerceAtLeast(500)
        val kept = ArrayDeque<ChatMessage>()
        var used = 0
        for (m in history.asReversed()) {
            val len = m.content.length
            if (kept.isNotEmpty() && used + len > budget) break
            kept.addFirst(if (len > budget) m.copy(content = m.content.takeLast(budget)) else m)
            used += minOf(len, budget)
        }
        return listOf(ChatMessage(Role.SYSTEM, system)) + kept
    }
}
