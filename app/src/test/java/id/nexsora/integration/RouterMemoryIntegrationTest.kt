package id.nexsora.integration

import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.ai.local.InMemoryOwnedModels
import id.nexsora.ai.local.LlamaServerModelManager
import id.nexsora.ai.local.ModelState
import id.nexsora.data.LocalModelSettings
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Regresi crash Raspberry Pi: dengan llama-server mode router SUNGGUHAN, berganti model lewat
 * NEXSORA tidak boleh menumpuk model di RAM. Memakai dua model kecil agar aman.
 * Dilewati bila -Pnexsora.llamaUrl tidak diisi atau server bukan mode router.
 */
class RouterMemoryIntegrationTest {
    private val url = System.getProperty("nexsora.llamaUrl").orEmpty()
    private val client = OpenAICompatClient(OkHttpClient())

    private fun loaded(): List<String> = runBlocking {
        client.listServerModels(url, null).getOrThrow().filter { it.status == "loaded" }.map { it.id }
    }

    @Test fun switchingModelsKeepsOnlyOneNexsoraModelLoaded() = runBlocking {
        assumeTrue("nexsora.llamaUrl tidak diisi", url.isNotBlank())
        val models = client.listServerModels(url, null).getOrThrow()
        assumeTrue("server bukan mode router", models.any { it.status != null })
        val small = listOf("Qwen3_1.7B.Q4_K_M", "Llama-3.2-3B-Instruct-Q4_K_M").filter { n -> models.any { it.id == n } }
        assumeTrue("model uji kecil tidak tersedia", small.size == 2)
        val (a, b) = small
        val before = loaded()

        var name = a
        val store = InMemoryOwnedModels()
        val m = LlamaServerModelManager(client, { LocalModelSettings(endpoint = url, modelName = name, timeoutSec = 300) }, owned = store)
        try {
            assertTrue(m.load() is ModelState.Ready)
            println("setelah memuat $a: termuat=${loaded()}")
            assertTrue(a in loaded())

            name = b // pengguna memilih model lain di Pengaturan
            m.invalidate()
            assertTrue(m.load() is ModelState.Ready)
            // Saat model baru siap, model lama sudah harus lepas (NEXSORA menunggu unload selesai).
            val after = loaded()
            println("setelah ganti ke $b: termuat=$after")
            assertTrue("$b harus termuat", b in after)
            assertTrue("$a (milik NEXSORA) harus sudah dibongkar", a !in after)
            assertEquals(setOf(b), store.load())
            // Model yang dimuat aplikasi lain sebelum tes tidak boleh disentuh.
            assertTrue(after.containsAll(before - setOf(a, b)))
        } finally {
            m.unload()
            // Unload di server asinkron: tunggu sampai lepas.
            repeat(30) { if (b in loaded()) Thread.sleep(1000) }
            println("setelah Lepas: termuat=${loaded()}")
        }
        assertTrue(store.load().isEmpty())
        assertTrue("$b harus lepas setelah Lepas", b !in loaded())
    }
}
