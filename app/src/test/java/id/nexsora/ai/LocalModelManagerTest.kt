package id.nexsora.ai

import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.ai.local.InMemoryOwnedModels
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
        val m = LlamaServerModelManager(client, { cfg("qwen") }, pollMs = 1)
        val s = m.load() as ModelState.Ready
        assertEquals("qwen", s.modelName)
        assertEquals(setOf("qwen"), m.ownedModels)
        assertTrue(s.managed)
        server.takeRequest()
        val loadReq = server.takeRequest()
        assertEquals("/models/load", loadReq.path)
        assertTrue(loadReq.body.readUtf8().contains("\"qwen\""))
    }

    /** Regresi crash Pi: nama model kosong tidak boleh memuat model pertama diam-diam. */
    @Test fun blankNameWithNothingLoadedAsksForSelection() = runBlocking {
        server.enqueue(models("unloaded"))
        val s = LlamaServerModelManager(client, { cfg() }).load()
        assertEquals(listOf("qwen", "gemma"), (s as ModelState.NeedsSelection).available)
        assertEquals(1, server.requestCount) // hanya GET /v1/models, tidak ada /models/load
    }

    /** Regresi crash Pi: ganti model → model lama MILIK NEXSORA dibongkar dulu, baru model baru dimuat. */
    @Test fun switchingModelUnloadsPreviousOwnedModelFirst() = runBlocking {
        val store = InMemoryOwnedModels().apply { save(setOf("gemma")) }
        server.enqueue(MockResponse().setBody(
            """{"data":[{"id":"qwen","status":{"value":"unloaded"}},{"id":"gemma","status":{"value":"loaded"}}]}"""
        ))
        server.enqueue(MockResponse().setBody("""{"success":true}""")) // unload gemma
        server.enqueue(MockResponse().setBody( // unload asinkron: gemma masih "loaded" sesaat
            """{"data":[{"id":"qwen","status":{"value":"unloaded"}},{"id":"gemma","status":{"value":"loaded"}}]}"""
        ))
        server.enqueue(models("unloaded")) // gemma sudah lepas
        server.enqueue(MockResponse().setBody("""{"success":true}""")) // load qwen
        server.enqueue(models("loaded"))
        val m = LlamaServerModelManager(client, { cfg("qwen") }, pollMs = 1, owned = store)
        assertTrue(m.load() is ModelState.Ready)
        assertEquals("/v1/models", server.takeRequest().path)
        val unload = server.takeRequest()
        assertEquals("/models/unload", unload.path)
        assertTrue(unload.body.readUtf8().contains("\"gemma\""))
        // Menunggu gemma benar-benar lepas SEBELUM memuat qwen.
        assertEquals("/v1/models", server.takeRequest().path)
        assertEquals("/v1/models", server.takeRequest().path)
        assertEquals("/models/load", server.takeRequest().path)
        assertEquals(setOf("qwen"), store.load())
    }

    @Test fun modelsLoadedByOtherAppsAreNotUnloaded() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"data":[{"id":"qwen","status":{"value":"unloaded"}},{"id":"gemma","status":{"value":"loaded"}}]}"""
        ))
        server.enqueue(MockResponse().setBody("""{"success":true}""")) // load qwen
        server.enqueue(models("loaded"))
        val m = LlamaServerModelManager(client, { cfg("qwen") }, pollMs = 1)
        m.load()
        server.takeRequest()
        assertEquals("/models/load", server.takeRequest().path) // tidak ada /models/unload untuk gemma
    }

    @Test fun idleOwnedModelIsReleasedAfterTimeout() = runBlocking {
        var now = 0L
        val store = InMemoryOwnedModels().apply { save(setOf("qwen")) }
        val m = LlamaServerModelManager(client, { cfg("qwen") }, clock = { now }, owned = store)
        now = 5 * 60_000L
        assertTrue(m.unloadIfIdle(10 * 60_000L).isEmpty())
        assertEquals(0, server.requestCount)
        now = 11 * 60_000L
        server.enqueue(MockResponse().setBody("""{"success":true}"""))
        assertEquals(listOf("qwen"), m.unloadIfIdle(10 * 60_000L))
        assertEquals("/models/unload", server.takeRequest().path)
        assertTrue(store.load().isEmpty())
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
