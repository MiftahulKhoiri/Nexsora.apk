package id.nexsora.ai

import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.ai.local.LlamaServerModelManager
import id.nexsora.ai.local.LocalAIEngine
import id.nexsora.ai.local.ModelState
import id.nexsora.data.LocalModelSettings
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LocalModelManagerTest {
    private lateinit var server: MockWebServer
    private val client = OpenAICompatClient(OkHttpClient())

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun cfg(model: String = "") = LocalModelSettings(endpoint = server.url("/").toString(), modelName = model, timeoutSec = 60)
    private fun models(status: String?) = MockResponse().setBody(
        if (status == null) """{"data":[{"id":"tiny.gguf"}]}"""
        else """{"data":[{"id":"qwen","status":{"value":"$status"}},{"id":"gemma","status":{"value":"unloaded"}}]}"""
    )

    @Test fun plainServerIsReadyImmediately() = runBlocking {
        server.enqueue(models(null))
        val s = LlamaServerModelManager(client, { cfg() }).load()
        assertEquals("tiny.gguf", (s as ModelState.Ready).modelName)
        assertTrue(!s.managed)
    }

    @Test fun routerModeLoadsModelThenReady() = runBlocking {
        server.enqueue(models("unloaded"))
        server.enqueue(MockResponse().setBody("""{"success":true}"""))
        server.enqueue(models("loading"))
        server.enqueue(models("loaded"))
        val m = LlamaServerModelManager(client, { cfg() }, pollMs = 1)
        val s = m.load() as ModelState.Ready
        assertEquals("qwen", s.modelName)
        assertTrue(s.managed)
        server.takeRequest()
        val loadReq = server.takeRequest()
        assertEquals("/models/load", loadReq.path)
        assertTrue(loadReq.body.readUtf8().contains("\"qwen\""))
    }

    @Test fun unknownConfiguredModelReported() = runBlocking {
        server.enqueue(models("loaded"))
        val s = LlamaServerModelManager(client, { cfg("llama-70b") }).load()
        assertTrue((s as ModelState.Unreachable).reason.contains("tidak ada"))
    }

    @Test fun unloadCallsServerInRouterMode() = runBlocking {
        server.enqueue(models("loaded"))
        server.enqueue(MockResponse().setBody("""{"success":true}"""))
        val m = LlamaServerModelManager(client, { cfg() })
        m.load()
        m.unload()
        server.takeRequest()
        assertEquals("/models/unload", server.takeRequest().path)
        assertEquals(ModelState.Released, m.state.value)
    }

    @Test fun engineSendsServerModelIdWhenNameBlank() = runBlocking {
        server.enqueue(models("loaded"))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"{\"type\":\"answer\",\"text\":\"hai\"}"}}]}"""))
        val m = LlamaServerModelManager(client, { cfg() })
        val engine = LocalAIEngine(client, m) { cfg() }
        val r = engine.generate(AIRequest(listOf(ChatMessage(Role.USER, "hai"))))
        assertTrue(r is AIResponse.Success)
        server.takeRequest()
        assertTrue(server.takeRequest().body.readUtf8().contains("\"model\":\"qwen\""))
    }

    @Test fun connectionErrorsAreExplained() {
        val dns = id.nexsora.ai.local.explainConnectionError("Unable to resolve host \"raspberrypi.tail3e263f.ts.net\": No address associated with hostname")
        assertTrue(dns.contains("Tailscale"))
        assertTrue(id.nexsora.ai.local.explainConnectionError("Failed to connect to /100.73.67.114:8080").contains("tidak terjangkau"))
        assertTrue(id.nexsora.ai.local.explainConnectionError("failed to connect: ECONNREFUSED (Connection refused)").contains("ditolak"))
    }

    @Test fun availableModelsListsServerModels() = runBlocking {
        server.enqueue(models("loaded"))
        val list = LlamaServerModelManager(client, { cfg() }).availableModels().getOrThrow()
        assertEquals(listOf("qwen", "gemma"), list.map { it.id })
    }

    @Test fun serverDownGivesHonestFailure() = runBlocking {
        server.shutdown()
        val m = LlamaServerModelManager(client, { cfg() })
        val r = LocalAIEngine(client, m) { cfg() }.generate(AIRequest(listOf(ChatMessage(Role.USER, "hai"))))
        assertTrue(r is AIResponse.Failure)
    }
}
