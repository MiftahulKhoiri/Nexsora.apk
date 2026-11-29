package id.nexsora.tools.android

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.provider.MediaStore
import android.view.KeyEvent
import id.nexsora.tools.ParamType
import id.nexsora.tools.Tool
import id.nexsora.tools.ToolAction
import id.nexsora.tools.ToolCategory
import id.nexsora.tools.ToolDefinition
import id.nexsora.tools.ToolParameter
import id.nexsora.tools.ToolResult
import id.nexsora.tools.ToolRiskLevel
import kotlinx.coroutines.delay

/** Kontrol media lewat API resmi AudioManager. Hasil diverifikasi dengan `isMusicActive`. */
class MediaController(context: Context) {
    val audio: AudioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun sendKey(keyCode: Int) {
        val t = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, keyCode, 0))
    }

    val isPlaying: Boolean get() = audio.isMusicActive

    suspend fun waitFor(expectPlaying: Boolean, timeoutMs: Long): Boolean {
        val step = 250L
        var waited = 0L
        while (waited < timeoutMs) {
            if (isPlaying == expectPlaying) return true
            delay(step); waited += step
        }
        return isPlaying == expectPlaying
    }
}

private fun musicAppIntent() = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)

class OpenMusicAppTool(private val bridge: ActivityBridge) : Tool {
    override val definition = ToolDefinition("open_music_app", "Membuka aplikasi musik bawaan/default", ToolCategory.MUSIC)

    override suspend fun execute(action: ToolAction): ToolResult =
        bridge.startActivity(musicAppIntent())?.let { ToolResult.fail(definition.name, "Aplikasi musik default tidak ditemukan") }
            ?: ToolResult.ok(definition.name, "Aplikasi musik dibuka")
}

class PlayMusicTool(
    private val media: MediaController,
    private val bridge: ActivityBridge,
    private val catalog: AppCatalog,
) : Tool {
    override val definition = ToolDefinition(
        name = "play_music",
        description = "Memutar musik. Dengan 'query' meminta aplikasi musik mencari & memutar lagu/genre; tanpa query melanjutkan pemutar aktif",
        category = ToolCategory.MUSIC,
        parameters = listOf(
            ToolParameter("query", ParamType.STRING, "Judul lagu, artis, atau suasana musik (opsional)"),
            ToolParameter("app_name", ParamType.STRING, "Aplikasi musik yang dipakai, mis. Spotify (opsional)"),
        ),
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val query = action.string("query")
        if (query == null) {
            media.sendKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            if (media.waitFor(expectPlaying = true, timeoutMs = 1500)) {
                return ToolResult.ok(definition.name, "Pemutaran dilanjutkan", mapOf("playing" to "true"))
            }
            // Fallback jujur: tidak ada pemutar yang merespons → buka aplikasi musik.
            val err = bridge.startActivity(musicAppIntent())
            return if (err == null) ToolResult.ok(
                definition.name,
                "Tidak ada pemutar yang aktif, jadi aplikasi musik dibuka. Pilih lagu di sana.",
                mapOf("playing" to "false"),
            ) else ToolResult.fail(definition.name, "Tidak ada pemutar aktif dan aplikasi musik tidak ditemukan")
        }

        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            putExtra(SearchManager.QUERY, query)
        }
        val appName = action.string("app_name")
        if (appName != null) {
            when (val m = catalog.find(appName)) {
                is AppMatch.Found -> intent.setPackage(m.app.packageName)
                is AppMatch.Ambiguous -> return ToolResult.fail(definition.name, "Aplikasi musik ambigu: ${m.options.joinToString { it.label }}")
                AppMatch.NotFound -> return ToolResult.fail(definition.name, "Aplikasi \"$appName\" tidak ditemukan")
            }
        }
        bridge.startActivity(intent)?.let {
            return ToolResult.fail(definition.name, "Tidak ada aplikasi musik yang mendukung pencarian lagu lewat perintah")
        }
        val playing = media.waitFor(expectPlaying = true, timeoutMs = 4000)
        return ToolResult.ok(
            definition.name,
            if (playing) "Permintaan \"$query\" dikirim dan audio terdeteksi sedang diputar"
            else "Permintaan \"$query\" dikirim ke aplikasi musik, tetapi belum terdeteksi audio diputar (tergantung dukungan aplikasi)",
            mapOf("playing" to playing.toString()),
        )
    }
}

class MediaKeyTool(
    private val media: MediaController,
    name: String,
    description: String,
    private val keyCode: Int,
    /** true/false = verifikasi status putar sesudahnya; null = tidak bisa diverifikasi. */
    private val expectPlaying: Boolean?,
    private val doneMessage: String,
) : Tool {
    override val definition = ToolDefinition(name, description, ToolCategory.MUSIC)

    override suspend fun execute(action: ToolAction): ToolResult {
        if (expectPlaying == true && media.isPlaying) return ToolResult.ok(definition.name, "Musik memang sedang diputar")
        if (expectPlaying == false && !media.isPlaying) return ToolResult.ok(definition.name, "Tidak ada musik yang sedang diputar")
        media.sendKey(keyCode)
        if (expectPlaying == null) {
            return ToolResult.ok(definition.name, "$doneMessage (perintah dikirim ke pemutar aktif)")
        }
        return if (media.waitFor(expectPlaying, 1500)) ToolResult.ok(definition.name, doneMessage)
        else ToolResult.fail(definition.name, "Pemutar tidak merespons perintah")
    }
}

class SetVolumeTool(private val media: MediaController) : Tool {
    override val definition = ToolDefinition(
        name = "set_volume",
        description = "Mengatur volume media. Isi 'level' (0-100 persen) ATAU 'direction' (up/down)",
        category = ToolCategory.SYSTEM,
        parameters = listOf(
            ToolParameter("level", ParamType.INT, "Volume dalam persen", min = 0, max = 100),
            ToolParameter("direction", ParamType.STRING, "Naik/turun satu langkah", allowed = listOf("up", "down")),
        ),
        risk = ToolRiskLevel.MEDIUM,
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val audio = media.audio
        val stream = AudioManager.STREAM_MUSIC
        val max = audio.getStreamMaxVolume(stream)
        val level = action.int("level")
        val direction = action.string("direction")
        when {
            level != null -> audio.setStreamVolume(stream, Math.round(level / 100f * max), AudioManager.FLAG_SHOW_UI)
            direction == "up" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            direction == "down" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            else -> return ToolResult.fail(definition.name, "Isi 'level' atau 'direction'")
        }
        val now = audio.getStreamVolume(stream)
        val pct = if (max == 0) 0 else Math.round(now * 100f / max)
        if (level != null && kotlin.math.abs(pct - level) > 100 / max.coerceAtLeast(1) + 1) {
            return ToolResult.fail(definition.name, "Volume tidak berubah sesuai permintaan (sekarang $pct%). Mungkin dibatasi mode Jangan Ganggu.")
        }
        return ToolResult.ok(definition.name, "Volume media sekarang $pct%", mapOf("volume_percent" to pct.toString()))
    }
}
