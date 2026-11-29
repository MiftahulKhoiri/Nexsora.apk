package id.nexsora.ai

import id.nexsora.ai.router.AIMode
import id.nexsora.ai.router.AIModelRouter
import id.nexsora.ai.router.RouterPolicy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FakeEngine(
    override val kind: EngineKind,
    var available: Boolean = true,
    var reply: (AIRequest) -> AIResponse = { AIResponse.Success("""{"type":"answer","text":"dari $kind"}""", kind, "fake") },
) : AIEngine {
    val requests = mutableListOf<AIRequest>()
    override val displayName = kind.label
    override suspend fun isAvailable() = available
    // Kontrak AIEngine: generate() mengembalikan Failure bila engine tidak tersedia.
    override suspend fun generate(request: AIRequest): AIResponse {
        requests += request
        if (!available) return AIResponse.Failure(AIError.NotConfigured("$kind tidak tersedia"), kind)
        return reply(request)
    }
}

class RouterTest {
    private val local = FakeEngine(EngineKind.LOCAL)
    private val online = FakeEngine(EngineKind.ONLINE)
    private val rule = FakeEngine(EngineKind.RULE)
    private var policy = RouterPolicy(AIMode.LOCAL_FIRST, EngineKind.LOCAL, allowOnlineFallback = true, ruleFallback = true)
    private val router = AIModelRouter(local, online, rule) { policy }

    private fun req(text: String, private: Boolean = false) =
        AIRequest(listOf(ChatMessage(Role.USER, text)), containsPrivateData = private)

    private suspend fun kinds(r: AIRequest) = router.candidates(r).map { it.kind }

    @Test fun localFirstIsDefaultOrder() = runTest {
        assertEquals(listOf(EngineKind.LOCAL, EngineKind.ONLINE, EngineKind.RULE), kinds(req("buka youtube")))
    }

    @Test fun localFirstWithoutFallback() = runTest {
        policy = policy.copy(allowOnlineFallback = false)
        assertEquals(listOf(EngineKind.LOCAL, EngineKind.RULE), kinds(req("halo")))
    }

    @Test fun privateDataNeverAutoOnline() = runTest {
        assertEquals(listOf(EngineKind.LOCAL, EngineKind.RULE), kinds(req("jelaskan foto ini", private = true)))
        policy = policy.copy(mode = AIMode.HYBRID_AUTO)
        assertEquals(listOf(EngineKind.LOCAL, EngineKind.RULE), kinds(req("jelaskan foto ini", private = true)))
    }

    @Test fun explicitOnlineOnlyIsRespected() = runTest {
        policy = policy.copy(mode = AIMode.ONLINE_ONLY, ruleFallback = false)
        assertEquals(listOf(EngineKind.ONLINE), kinds(req("halo", private = true)))
    }

    @Test fun hybridSendsComplexToOnlineFirst() = runTest {
        policy = policy.copy(mode = AIMode.HYBRID_AUTO)
        assertEquals(EngineKind.ONLINE, kinds(req("jelaskan perbedaan TCP dan UDP")).first())
        assertEquals(EngineKind.LOCAL, kinds(req("buka galeri")).first())
        online.available = false
        assertEquals(EngineKind.LOCAL, kinds(req("jelaskan perbedaan TCP dan UDP")).first())
    }

    @Test fun localOnlyAndManual() = runTest {
        policy = policy.copy(mode = AIMode.LOCAL_ONLY, ruleFallback = false)
        assertEquals(listOf(EngineKind.LOCAL), kinds(req("x")))
        policy = policy.copy(mode = AIMode.MANUAL, manualEngine = EngineKind.ONLINE)
        assertEquals(listOf(EngineKind.ONLINE), kinds(req("x")))
    }
}
