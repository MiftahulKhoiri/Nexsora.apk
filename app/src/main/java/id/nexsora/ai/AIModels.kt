package id.nexsora.ai

enum class Role { SYSTEM, USER, ASSISTANT }

data class ChatMessage(val role: Role, val content: String)

/** Sumber kecerdasan. RULE = parser perintah dasar tanpa AI (bukan model bahasa). */
enum class EngineKind(val label: String) {
    LOCAL("AI Lokal"),
    ONLINE("AI Online"),
    RULE("Perintah Dasar"),
}

data class AIRequest(
    val messages: List<ChatMessage>,
    val maxTokens: Int = 512,
    val temperature: Float = 0.3f,
    /** True bila percakapan memuat data pribadi (mis. URI foto). Router tidak akan mengirimnya ke online otomatis. */
    val containsPrivateData: Boolean = false,
) {
    val lastUserText: String
        get() = messages.lastOrNull { it.role == Role.USER }?.content.orEmpty()
}

sealed interface AIResponse {
    data class Success(val text: String, val engine: EngineKind, val model: String) : AIResponse
    data class Failure(val error: AIError, val engine: EngineKind) : AIResponse
}

sealed class AIError(val message: String) {
    class NotConfigured(message: String) : AIError(message)
    class Network(message: String) : AIError(message)
    class Api(val code: Int, message: String) : AIError(message)
    class Timeout(message: String) : AIError(message)
    class InvalidResponse(message: String) : AIError(message)
    class ModelUnavailable(message: String) : AIError(message)
    class Unsupported(message: String) : AIError(message)

    override fun toString(): String = "${this::class.simpleName}: $message"
}

/**
 * Kontrak: [generate] TIDAK boleh melempar exception untuk kegagalan biasa dan WAJIB
 * mengembalikan [AIResponse.Failure] beserta alasannya bila engine tidak tersedia,
 * sehingga orchestrator bisa melapor dengan jujur lalu mencoba engine berikutnya.
 */
interface AIEngine {
    val kind: EngineKind
    val displayName: String

    /** Pemeriksaan cepat apakah engine bisa dipakai sekarang (terkonfigurasi, terhubung, dll). */
    suspend fun isAvailable(): Boolean

    suspend fun generate(request: AIRequest): AIResponse
}
