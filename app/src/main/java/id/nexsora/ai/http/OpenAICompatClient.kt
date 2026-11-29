package id.nexsora.ai.http

import id.nexsora.ai.AIError
import id.nexsora.ai.AIRequest
import id.nexsora.ai.Role
import id.nexsora.core.Redactor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ServerModel(val id: String, val status: String?)

sealed interface ChatResult {
    data class Ok(val text: String, val model: String) : ChatResult
    data class Err(val error: AIError, val retryable: Boolean) : ChatResult
}

/**
 * Klien HTTP untuk API "OpenAI-compatible" (`/v1/chat/completions`).
 * Dipakai oleh AI lokal (llama.cpp `llama-server`) maupun provider online
 * (OpenAI, OpenRouter, Groq, dsb.). API key hanya masuk ke header, tidak ke log/error.
 */
class OpenAICompatClient(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()

    suspend fun chat(
        baseUrl: String,
        apiKey: String?,
        model: String,
        request: AIRequest,
        timeoutMs: Long,
        /** Field tambahan khusus server, mis. `chat_template_kwargs` untuk llama.cpp. */
        extraBody: Map<String, JsonElement> = emptyMap(),
    ): ChatResult {
        val url = EndpointPolicy.chatCompletionsUrl(baseUrl)
            ?: return ChatResult.Err(AIError.NotConfigured("Endpoint tidak valid"), false)
        val body = buildJsonObject {
            extraBody.forEach { (k, v) -> put(k, v) }
            if (model.isNotBlank()) put("model", model)
            put("temperature", request.temperature.toDouble())
            put("max_tokens", request.maxTokens)
            put("stream", false)
            putJsonArray("messages") {
                for (m in request.messages) addJsonObject {
                    put("role", when (m.role) { Role.SYSTEM -> "system"; Role.USER -> "user"; Role.ASSISTANT -> "assistant" })
                    put("content", m.content)
                }
            }
        }
        val req = Request.Builder().url(url)
            .post(body.toString().toRequestBody(jsonType))
            .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
            .build()

        val client = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        return try {
            client.newCall(req).executeIo { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = Redactor.redact(extractErrorMessage(text) ?: "HTTP ${resp.code}", listOfNotNull(apiKey))
                    ChatResult.Err(AIError.Api(resp.code, msg.take(300)), resp.code == 429 || resp.code >= 500)
                } else parseCompletion(text, model)
            }
        } catch (e: java.io.InterruptedIOException) {
            ChatResult.Err(AIError.Timeout("Tidak ada balasan dalam ${timeoutMs / 1000} detik"), false)
        } catch (e: IOException) {
            ChatResult.Err(AIError.Network(Redactor.redact(describe(e), listOfNotNull(apiKey))), true)
        }
    }

    /** GET {base}/v1/models — untuk memeriksa koneksi & membaca nama model yang dimuat server. */
    suspend fun listModels(baseUrl: String, apiKey: String?, timeoutMs: Long = 5_000): Result<List<String>> =
        listServerModels(baseUrl, apiKey, timeoutMs).map { list -> list.map { it.id } }

    /**
     * Seperti [listModels] tetapi juga membaca `status.value` (loaded/loading/unloaded) yang dilaporkan
     * llama-server mode router (`--models-dir`). Server biasa tidak punya status (null).
     */
    suspend fun listServerModels(baseUrl: String, apiKey: String?, timeoutMs: Long = 5_000): Result<List<ServerModel>> {
        val url = EndpointPolicy.modelsUrl(baseUrl) ?: return Result.failure(IllegalArgumentException("Endpoint tidak valid"))
        val req = Request.Builder().url(url).get()
            .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
            .build()
        val client = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        return try {
            client.newCall(req).executeIo { resp ->
                if (!resp.isSuccessful) Result.failure(IOException("HTTP ${resp.code}"))
                else {
                    val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    val models = (root["data"] as? JsonArray).orEmpty().mapNotNull { el ->
                        val o = el as? JsonObject ?: return@mapNotNull null
                        val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        val status = (o["status"] as? JsonObject)?.get("value")?.let { (it as? JsonPrimitive)?.contentOrNull }
                        ServerModel(id, status)
                    }
                    Result.success(models)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IOException(Redactor.redact(describe(e), listOfNotNull(apiKey))))
        }
    }

    /** POST {root}/models/load|unload — khusus llama-server mode router. */
    suspend fun routerModelAction(baseUrl: String, action: String, model: String, timeoutMs: Long = 15_000): Result<Unit> {
        val root = EndpointPolicy.serverRoot(baseUrl) ?: return Result.failure(IllegalArgumentException("Endpoint tidak valid"))
        val body = buildJsonObject { put("model", model) }.toString().toRequestBody(jsonType)
        val req = Request.Builder().url("$root/models/$action").post(body).build()
        val client = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        return try {
            client.newCall(req).executeIo { resp ->
                if (resp.isSuccessful) Result.success(Unit)
                else Result.failure(IOException(extractErrorMessage(resp.body?.string().orEmpty()) ?: "HTTP ${resp.code}"))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IOException(describe(e)))
        }
    }

    internal fun parseCompletion(text: String, requestedModel: String): ChatResult = try {
        val root = json.parseToJsonElement(text).jsonObject
        val choice = (root["choices"] as? JsonArray)?.firstOrNull()?.jsonObject
        val content = choice?.get("message")?.jsonObject?.get("content")?.let { (it as? JsonPrimitive)?.contentOrNull }
        val model = (root["model"] as? JsonPrimitive)?.contentOrNull ?: requestedModel
        val reasoning = choice?.get("message")?.jsonObject?.get("reasoning_content")?.let { (it as? JsonPrimitive)?.contentOrNull }
        when {
            !content.isNullOrBlank() -> ChatResult.Ok(content, model)
            !reasoning.isNullOrBlank() -> ChatResult.Err(
                AIError.InvalidResponse("Model menghabiskan token untuk berpikir tanpa memberi jawaban (matikan mode berpikir atau naikkan maks token)"),
                false,
            )
            else -> ChatResult.Err(AIError.InvalidResponse("Balasan model kosong"), false)
        }
    } catch (e: Exception) {
        ChatResult.Err(AIError.InvalidResponse("Format balasan tidak dikenali"), false)
    }

    private fun extractErrorMessage(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val err = root["error"]
        when (err) {
            is JsonObject -> err["message"]?.jsonPrimitive?.contentOrNull
            is JsonPrimitive -> err.contentOrNull
            else -> null
        }
    }.getOrNull()
}

/** Pesan error yang tidak pernah kosong: beberapa exception Android tidak punya message. */
internal fun describe(e: Throwable): String =
    e.message?.takeIf { it.isNotBlank() } ?: (e.cause?.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)

/**
 * Jalankan request DAN baca body di Dispatchers.IO. Membaca body di thread UI memicu
 * NetworkOnMainThreadException di Android (exception tanpa pesan → dulu tampil "Gagal terhubung").
 */
internal suspend fun <T> Call.executeIo(block: (Response) -> T): T =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { await().use(block) }

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

object EndpointPolicy {
    private fun normalize(base: String): String? {
        val trimmed = base.trim().trimEnd('/')
        val url = trimmed.toHttpUrlOrNull() ?: return null
        if (url.scheme != "http" && url.scheme != "https") return null
        return trimmed
    }

    private fun apiRoot(base: String): String? {
        val b = normalize(base) ?: return null
        return if (b.endsWith("/v1")) b else "$b/v1"
    }

    /** Akar server tanpa akhiran /v1 (untuk endpoint non-OpenAI seperti /models/load). */
    fun serverRoot(base: String): String? = normalize(base)?.removeSuffix("/v1")

    fun chatCompletionsUrl(base: String): String? = apiRoot(base)?.let { "$it/chat/completions" }
    fun modelsUrl(base: String): String? = apiRoot(base)?.let { "$it/models" }

    /** Endpoint online wajib HTTPS, kecuali host lokal/privat (LAN, localhost). */
    fun isAllowedOnline(base: String): Boolean {
        val url = normalize(base)?.toHttpUrlOrNull() ?: return false
        if (url.scheme == "https") return true
        return isPrivateHost(url.host)
    }

    fun isPrivateHost(host: String): Boolean {
        if (host == "localhost") return true
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() == null }) return false
        return runCatching {
            val addr = InetAddress.getByName(host)
            addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress
        }.getOrDefault(false)
    }
}
