package id.nexsora.ai

import id.nexsora.ai.http.ChatResult
import id.nexsora.ai.http.EndpointPolicy
import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.ai.online.NetworkStatus
import id.nexsora.ai.online.OnlineAIEngine
import id.nexsora.ai.online.OpenAICompatibleProvider
import id.nexsora.data.OnlineSettings
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenAICompatClientTest {
    private lateinit var server: MockWebServer
    private val client = OpenAICompatClient(OkHttpClient())
    private val req = AIRequest(listOf(ChatMessage(Role.SYSTEM, "sys"), ChatMessage(Role.USER, "halo")), maxTokens = 64)

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun base() = server.url("/").toString().trimEnd('/')

    @Test fun successSendsCorrectRequest() = runTest {
        server.enqueue(MockResponse().setBody("""{"model":"qwen2.5-1.5b","choices":[{"message":{"role":"assistant","content":"Hai!"}}]}"""))
        val r = client.chat(base(), "sk-test-secret-123", "qwen", req, 5_000) as ChatResult.Ok
        assertEquals("Hai!", r.text)
        assertEquals("qwen2.5-1.5b", r.model)
        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-test-secret-123", recorded.getHeader("Authorization"))
        val body = recorded.body.readUtf8()
        assertTrue(body.contains("\"role\":\"system\""))
        assertTrue(body.contains("\"max_tokens\":64"))
    }

    @Test fun baseWithV1NotDuplicated() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
        client.chat(base() + "/v1", null, "", req, 5_000)
        assertEquals("/v1/chat/completions", server.takeRequest().path)
    }

    @Test fun apiErrorDoesNotLeakKey() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Invalid key sk-test-secret-123"}}"""))
        val r = client.chat(base(), "sk-test-secret-123", "m", req, 5_000) as ChatResult.Err
        assertFalse(r.error.message.contains("secret-123"))
        assertFalse(r.retryable)
    }

    @Test fun serverErrorIsRetryable() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        val r = client.chat(base(), null, "m", req, 5_000) as ChatResult.Err
        assertTrue(r.retryable)
    }

    @Test fun emptyContentIsInvalid() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":""}}]}"""))
        assertTrue((client.chat(base(), null, "m", req, 5_000) as ChatResult.Err).error is AIError.InvalidResponse)
    }

    /**
     * Regresi: di Android, membaca body di thread UI = NetworkOnMainThreadException (tanpa pesan),
     * tampil sebagai "Gagal terhubung". Body wajib dibaca di thread lain, bukan thread pemanggil.
     */
    @Test fun responseBodyIsReadOffCallerThread() {
        val readThreads = java.util.Collections.synchronizedList(mutableListOf<String>())
        val http = OkHttpClient.Builder().addNetworkInterceptor { chain ->
            val resp = chain.proceed(chain.request())
            val body = resp.body!!
            val source = object : okio.ForwardingSource(body.source()) {
                override fun read(sink: okio.Buffer, byteCount: Long): Long {
                    readThreads += Thread.currentThread().name
                    return super.read(sink, byteCount)
                }
            }
            resp.newBuilder().body(source.buffer().asResponseBody(body.contentType(), body.contentLength())).build()
        }.build()
        val ui = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "fake-ui") }
        val uiDispatcher = ui.asCoroutineDispatcher()
        try {
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"m1"}]}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
            val c = OpenAICompatClient(http)
            kotlinx.coroutines.runBlocking(uiDispatcher) {
                assertEquals(listOf("m1"), c.listModels(base(), null).getOrThrow())
                assertTrue(c.chat(base(), null, "m", req, 5_000) is ChatResult.Ok)
            }
            assertTrue("body tidak terbaca sama sekali", readThreads.isNotEmpty())
            assertTrue("body dibaca di thread pemanggil: $readThreads", readThreads.none { it == "fake-ui" })
        } finally {
            ui.shutdownNow()
        }
    }

    @Test fun reasoningOnlyGivesClearError() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"","reasoning_content":"Hmm, pengguna ingin..."}}]}"""))
        val r = client.chat(base(), null, "m", req, 5_000) as ChatResult.Err
        assertTrue(r.error.message.contains("berpikir"))
    }

    @Test fun extraBodyIsSent() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
        client.chat(base(), null, "m", req, 5_000,
            mapOf("chat_template_kwargs" to kotlinx.serialization.json.buildJsonObject {
                put("enable_thinking", kotlinx.serialization.json.JsonPrimitive(false))
            }))
        assertTrue(server.takeRequest().body.readUtf8().contains("\"chat_template_kwargs\":{\"enable_thinking\":false}"))
    }

    @Test fun listModels() = runTest {
        server.enqueue(MockResponse().setBody("""{"object":"list","data":[{"id":"gemma-3-1b.gguf"}]}"""))
        assertEquals(listOf("gemma-3-1b.gguf"), client.listModels(base(), null).getOrThrow())
        assertEquals("/v1/models", server.takeRequest().path)
    }

    @Test fun onlineEngineRetriesOnceThenSucceeds() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"pulih"}}]}"""))
        val engine = OnlineAIEngine(
            providers = listOf(OpenAICompatibleProvider(client)),
            // MockWebServer berjalan di localhost (HTTP diizinkan untuk host lokal).
            settings = { OnlineSettings(enabled = true, consent = true, endpoint = base(), model = "m") },
            apiKey = { "key" },
            network = NetworkStatus { true },
            retryDelayMs = 1,
        )
        val r = engine.generate(req) as AIResponse.Success
        assertEquals("pulih", r.text)
        assertEquals(2, server.requestCount)
    }

    @Test fun onlineEngineRequiresConsentAndKey() = runTest {
        var s = OnlineSettings(enabled = true, consent = false, endpoint = "https://api.example.com/v1", model = "m")
        var key: String? = "k"
        val engine = OnlineAIEngine(listOf(OpenAICompatibleProvider(client)), { s }, { key }, NetworkStatus { true })
        assertTrue(engine.unavailableReason()!!.contains("persetujuan"))
        s = s.copy(consent = true); key = null
        assertTrue(engine.unavailableReason()!!.contains("API key"))
        key = "k"
        assertNull(engine.unavailableReason())
        s = s.copy(endpoint = "http://api.example.com/v1")
        assertTrue(engine.unavailableReason()!!.contains("HTTPS"))
    }
}

class EndpointPolicyTest {
    @Test fun urls() {
        assertEquals("http://127.0.0.1:8080/v1/chat/completions", EndpointPolicy.chatCompletionsUrl("http://127.0.0.1:8080/"))
        assertEquals("https://openrouter.ai/api/v1/models", EndpointPolicy.modelsUrl("https://openrouter.ai/api/v1"))
        assertNull(EndpointPolicy.chatCompletionsUrl("ftp://x"))
        assertNull(EndpointPolicy.chatCompletionsUrl("bukan url"))
    }

    @Test fun onlineHttpsRule() {
        assertTrue(EndpointPolicy.isAllowedOnline("https://api.openai.com/v1"))
        assertTrue(EndpointPolicy.isAllowedOnline("http://192.168.1.10:8080"))
        assertFalse(EndpointPolicy.isAllowedOnline("http://api.openai.com/v1"))
    }
}
