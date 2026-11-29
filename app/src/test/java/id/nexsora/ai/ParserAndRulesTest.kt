package id.nexsora.ai

import id.nexsora.ai.rule.CommandParser
import id.nexsora.ai.rule.RuleBasedEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AIOutputParserTest {
    private val p = AIOutputParser()

    @Test fun plainTextIsAnswer() {
        assertEquals(AIOutput.Answer("Halo!"), p.parse("Halo!"))
    }

    @Test fun answerJson() {
        assertEquals(AIOutput.Answer("Siap"), p.parse("""{"type":"answer","text":"Siap"}"""))
    }

    @Test fun planInsideCodeFenceWithNoise() {
        val raw = """Baik, ini rencananya:
            ```json
            {"type":"plan","description":"Putar musik dan buka galeri","steps":[
              {"tool":"play_music","parameters":{"query":"musik santai"}},
              {"tool":"open_gallery","parameters":{}}]}
            ```"""
        val out = p.parse(raw) as AIOutput.Plan
        assertEquals(2, out.steps.size)
        assertEquals("play_music", out.steps[0].tool)
        assertEquals("musik santai", out.steps[0].parameters["query"])
    }

    @Test fun singleToolShorthand() {
        val out = p.parse("""{"tool":"open_app","parameters":{"app_name":"YouTube"}}""") as AIOutput.Plan
        assertEquals("YouTube", out.steps.single().parameters["app_name"])
    }

    @Test fun numbersBecomeStrings() {
        val out = p.parse("""{"type":"plan","steps":[{"tool":"set_volume","parameters":{"level":40}}]}""") as AIOutput.Plan
        assertEquals("40", out.steps.single().parameters["level"])
    }

    @Test fun bracesInsideStringsHandled() {
        val out = p.parse("""{"type":"answer","text":"pakai {kurung} ya"}""")
        assertEquals(AIOutput.Answer("pakai {kurung} ya"), out)
    }

    @Test fun brokenJsonFallsBackToAnswer() {
        assertTrue(p.parse("""{"type":"plan","steps":[""") is AIOutput.Answer)
    }
}

class CommandParserTest {
    private val c = CommandParser()

    @Test fun openApp() {
        assertEquals("open_app" to "youtube", c.parseSingle("Buka YouTube")!!.let { it.tool to it.parameters["app_name"] })
        assertEquals("whatsapp", c.parseSingle("tolong buka aplikasi WhatsApp")!!.parameters["app_name"])
    }

    @Test fun specialTargets() {
        assertEquals("open_gallery", c.parseSingle("buka galeri")!!.tool)
        assertEquals("open_camera", c.parseSingle("buka aplikasi kamera")!!.tool)
        assertEquals("open_music_app", c.parseSingle("buka aplikasi musik")!!.tool)
        assertEquals("open_url", c.parseSingle("buka github.com")!!.tool)
    }

    @Test fun multiStep() {
        val steps = c.parse("Putar musik santai lalu buka galeri")!!
        assertEquals(listOf("play_music", "open_gallery"), steps.map { it.tool })
        assertEquals("musik santai", steps[0].parameters["query"])
    }

    @Test fun volume() {
        assertEquals("40", c.parseSingle("atur volume ke 40%")!!.parameters["level"])
        assertEquals("up", c.parseSingle("keraskan volume")!!.parameters["direction"])
        assertEquals("0", c.parseSingle("bisukan suara")!!.parameters["level"])
    }

    @Test fun mediaAndSystem() {
        assertEquals("pause_music", c.parseSingle("jeda musik")!!.tool)
        assertEquals("next_track", c.parseSingle("lagu berikutnya")!!.tool)
        assertEquals("play_music", c.parseSingle("putar musik")!!.tool)
        assertTrue(c.parseSingle("putar musik")!!.parameters.isEmpty())
        assertEquals("enable_torch", c.parseSingle("nyalakan senter")!!.tool)
        assertEquals("disable_torch", c.parseSingle("matikan senter")!!.tool)
        assertEquals("get_battery", c.parseSingle("cek baterai")!!.tool)
        assertEquals("pick_photo", c.parseSingle("ambil foto dari galeri")!!.tool)
        assertEquals("search_web", c.parseSingle("cari resep rendang")!!.tool)
    }

    @Test fun generalQuestionNotACommand() {
        assertEquals(null, c.parse("apa itu fotosintesis"))
        assertEquals(null, c.parse("ceritakan tentang sejarah Indonesia"))
    }
}

class RuleBasedEngineTest {
    private val engine = RuleBasedEngine()
    private val parser = AIOutputParser()

    @Test fun producesPlanForCommand() = runTest {
        val r = engine.generate(AIRequest(listOf(ChatMessage(Role.USER, "buka youtube")))) as AIResponse.Success
        val plan = parser.parse(r.text) as AIOutput.Plan
        assertEquals("open_app", plan.steps.single().tool)
    }

    @Test fun failsForNonCommand() = runTest {
        assertTrue(engine.generate(AIRequest(listOf(ChatMessage(Role.USER, "apa kabar dunia?")))) is AIResponse.Failure)
    }

    @Test fun summarizesRealResultsHonestly() = runTest {
        val msg = """HASIL_TOOL: [{"success":true,"tool":"open_gallery","message":"Galeri dibuka"},{"success":false,"tool":"open_app","error":"Aplikasi tidak ditemukan"}]
            |Sekarang balas""".trimMargin()
        val r = engine.generate(AIRequest(listOf(ChatMessage(Role.USER, msg)))) as AIResponse.Success
        val ans = parser.parse(r.text) as AIOutput.Answer
        assertTrue(ans.text.contains("✓ Galeri dibuka"))
        assertTrue(ans.text.contains("✗ open_app gagal: Aplikasi tidak ditemukan"))
    }
}
