package id.nexsora.ai.online

import id.nexsora.ai.AIEngine
import id.nexsora.ai.AIError
import id.nexsora.ai.AIRequest
import id.nexsora.ai.AIResponse
import id.nexsora.ai.EngineKind
import id.nexsora.ai.http.ChatResult
import id.nexsora.ai.http.EndpointPolicy
import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.data.OnlineSettings
import kotlinx.coroutines.delay

fun interface NetworkStatus {
    fun isOnline(): Boolean
}

data class ProviderConfig(
    val endpoint: String,
    val model: String,
    val apiKey: String?,
    val temperature: Float,
    val maxTokens: Int,
    val timeoutMs: Long,
)

interface OnlineAIProvider {
    val id: String
    val label: String
    val requiresApiKey: Boolean
    suspend fun generate(config: ProviderConfig, request: AIRequest): ChatResult
}

/** Satu implementasi mencakup OpenAI, OpenRouter, Groq, Together, DeepSeek, dsb. */
class OpenAICompatibleProvider(private val client: OpenAICompatClient) : OnlineAIProvider {
    override val id = "openai_compatible"
    override val label = "OpenAI-compatible (OpenAI / OpenRouter / Groq / dll.)"
    override val requiresApiKey = true

    override suspend fun generate(config: ProviderConfig, request: AIRequest): ChatResult =
        client.chat(
            config.endpoint, config.apiKey, config.model,
            request.copy(temperature = config.temperature, maxTokens = config.maxTokens),
            config.timeoutMs,
        )
}

class OnlineAIEngine(
    providers: List<OnlineAIProvider>,
    private val settings: () -> OnlineSettings,
    private val apiKey: (providerId: String) -> String?,
    private val network: NetworkStatus,
    private val maxRetries: Int = 1,
    private val retryDelayMs: Long = 1_500,
) : AIEngine {
    private val providers = providers.associateBy { it.id }
    override val kind = EngineKind.ONLINE
    override val displayName = "AI Online"

    val providerList: List<OnlineAIProvider> get() = providers.values.toList()

    /** Alasan engine tidak bisa dipakai, atau null bila siap. */
    fun unavailableReason(): String? {
        val s = settings()
        val p = providers[s.providerId] ?: return "Provider '${s.providerId}' tidak dikenal"
        return when {
            !s.enabled -> "AI online dinonaktifkan"
            !s.consent -> "Belum ada persetujuan pengiriman data ke AI online"
            !EndpointPolicy.isAllowedOnline(s.endpoint) -> "Endpoint online harus HTTPS"
            s.model.isBlank() -> "Model online belum diisi"
            p.requiresApiKey && apiKey(p.id).isNullOrBlank() -> "API key belum diisi"
            !network.isOnline() -> "Tidak ada koneksi internet"
            else -> null
        }
    }

    override suspend fun isAvailable(): Boolean = unavailableReason() == null

    override suspend fun generate(request: AIRequest): AIResponse {
        unavailableReason()?.let { return AIResponse.Failure(AIError.NotConfigured(it), kind) }
        val s = settings()
        val provider = providers.getValue(s.providerId)
        val cfg = ProviderConfig(s.endpoint, s.model, apiKey(provider.id), s.temperature, s.maxTokens, s.timeoutSec * 1000L)
        var attempt = 0
        while (true) {
            when (val r = provider.generate(cfg, request)) {
                is ChatResult.Ok -> return AIResponse.Success(r.text, kind, r.model)
                is ChatResult.Err -> {
                    if (!r.retryable || attempt >= maxRetries) return AIResponse.Failure(r.error, kind)
                    attempt++
                    delay(retryDelayMs * attempt)
                }
            }
        }
    }
}
