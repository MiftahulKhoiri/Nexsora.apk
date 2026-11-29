package id.nexsora.update

import id.nexsora.data.update.AppRelease
import id.nexsora.data.update.AppUpdater
import id.nexsora.data.update.UpdateException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class AppUpdaterTest {
    private lateinit var server: MockWebServer
    private lateinit var updater: AppUpdater

    @Before fun setUp() {
        server = MockWebServer(); server.start()
        updater = AppUpdater(OkHttpClient(), server.url("/").toString())
    }
    @After fun tearDown() { server.shutdown() }

    @Test fun parseBuildNumber() {
        assertEquals(7, AppUpdater.parseBuildNumber("NEXSORA Android (build #7)"))
        assertEquals(null, AppUpdater.parseBuildNumber("v0.1"))
    }

    @Test fun readsLatestRelease() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"name":"NEXSORA Android (build #4)","tag_name":"android-latest","target_commitish":"abc1234def",
               "assets":[{"name":"Nexsora.apk","size":2048,"digest":"sha256:ABCD","browser_download_url":"https://x/Nexsora.apk"}]}"""
        ))
        val r = updater.latest()
        assertEquals(4, r.build)
        assertEquals("abcd", r.sha256)
        assertEquals("/repos/MiftahulKhoiri/Nexsora.apk/releases/tags/android-latest", server.takeRequest().path)
    }

    @Test fun missingReleaseIsExplained() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        try { updater.latest(); fail() } catch (e: UpdateException) { assertTrue(e.message!!.contains("Belum ada rilis")) }
    }

    @Test fun downloadVerifiesChecksum() = runBlocking {
        val bytes = ByteArray(4096) { (it % 251).toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val dest = File.createTempFile("nexsora", ".apk")

        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val good = AppRelease(5, "b5", server.url("/a.apk").toString(), bytes.size.toLong(), sha, null)
        updater.download(good, dest) { _, _ -> }
        assertEquals(bytes.size.toLong(), dest.length())

        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val bad = good.copy(sha256 = "00".repeat(32))
        try { updater.download(bad, dest) { _, _ -> }; fail() } catch (e: UpdateException) {
            assertTrue(e.message!!.contains("SHA-256"))
        }
        assertFalse("file rusak harus dihapus", dest.exists())
    }
}
