package id.nexsora.ai.rule

import id.nexsora.ai.PlannedStep

/**
 * Parser perintah dasar berbasis aturan (BUKAN AI). Dipakai sebagai cadangan offline
 * terakhir agar perintah sederhana tetap bisa dijalankan saat tidak ada model yang aktif.
 * Hanya mengenali pola yang eksplisit; selain itu mengembalikan null.
 */
class CommandParser {
    private val splitter = Regex("""\s*(?:,\s*)?\b(?:lalu|kemudian|terus|setelah itu|and then|then)\b\s*""")
    private val politePrefix = Regex("""^(?:tolong|coba|bisa|bisakah|mohon|please|hey|hai|halo)?\s*(?:nexsora)?[,\s]*(?:tolong|coba|please)?\s*""")
    private val urlLike = Regex("""^(?:https?://)?[a-z0-9-]+(?:\.[a-z0-9-]+)+(?:/\S*)?$""")

    fun parse(text: String): List<PlannedStep>? {
        val segments = text.lowercase().trim().split(splitter).map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments.size > 6) return null
        val steps = segments.map { parseSingle(it) ?: return null }
        return steps
    }

    fun parseSingle(raw: String): PlannedStep? {
        val s = politePrefix.replace(raw.lowercase().trim().trimEnd('.', '!', '?'), "").trim()
        if (s.isEmpty()) return null

        // Senter
        if (Regex("""\b(senter|flashlight|torch|lampu flash)\b""").containsMatchIn(s)) {
            return when {
                Regex("""\b(matikan|padamkan|off|turn off)\b""").containsMatchIn(s) -> step("disable_torch")
                Regex("""\b(nyalakan|hidupkan|aktifkan|on|turn on)\b""").containsMatchIn(s) -> step("enable_torch")
                else -> null
            }
        }

        // Volume
        if (Regex("""\b(volume|suara)\b""").containsMatchIn(s) || Regex("""\b(bisukan|mute)\b""").containsMatchIn(s)) {
            Regex("""(\d{1,3})\s*%?""").find(s)?.let { return step("set_volume", "level" to it.groupValues[1]) }
            return when {
                Regex("""\b(bisukan|mute)\b""").containsMatchIn(s) -> step("set_volume", "level" to "0")
                Regex("""\b(keraskan|naikkan|besarkan|tambah|up|louder)\b""").containsMatchIn(s) -> step("set_volume", "direction" to "up")
                Regex("""\b(kecilkan|turunkan|pelankan|kurangi|down|lower)\b""").containsMatchIn(s) -> step("set_volume", "direction" to "down")
                else -> null
            }
        }

        // Kontrol media
        val mediaWord = Regex("""\b(musik|lagu|music|song|media)\b""").containsMatchIn(s)
        if (Regex("""^(jeda|pause|hentikan|stop)\b""").containsMatchIn(s) && (mediaWord || s.split(' ').size == 1)) return step("pause_music")
        if (Regex("""^(lanjutkan|resume)\b""").containsMatchIn(s) && (mediaWord || s.split(' ').size == 1)) return step("resume_music")
        if (Regex("""\b(lagu berikutnya|lagu selanjutnya|next track|next song|berikutnya|selanjutnya)\b""").containsMatchIn(s) && (mediaWord || s.split(' ').size <= 2)) return step("next_track")
        if (Regex("""\b(lagu sebelumnya|previous track|previous song|sebelumnya)\b""").containsMatchIn(s) && (mediaWord || s.split(' ').size <= 2)) return step("previous_track")

        // Putar musik
        Regex("""^(?:putar|putarkan|mainkan|play|setel)\s*(.*)$""").find(s)?.let { m ->
            val rest = m.groupValues[1].trim()
            val generic = rest.isEmpty() || rest in setOf("musik", "lagu", "music", "lagu dong", "musik dong")
            return if (generic) step("play_music") else step("play_music", "query" to rest)
        }

        // Ambil foto / video dari galeri
        Regex("""^(?:ambil|pilih|ambilkan|pilihkan)\s+(?:sebuah\s+|satu\s+)?(foto|gambar|video)\b""").find(s)?.let { m ->
            return step("pick_photo", "media_type" to if (m.groupValues[1] == "video") "video" else "image")
        }

        // Pencarian web
        Regex("""^(?:cari|carikan|search|googling|cari di google|cari di internet)\s+(.+)$""").find(s)?.let { m ->
            return step("search_web", "query" to m.groupValues[1].removePrefix("tentang ").trim())
        }

        // Informasi sistem
        if (Regex("""\b(baterai|battery)\b""").containsMatchIn(s)) return step("get_battery")
        if (Regex("""\b(jam berapa|pukul berapa|what time|tanggal berapa|hari apa|tanggal hari ini)\b""").containsMatchIn(s)) return step("get_time")
        if (Regex("""\b(status jaringan|cek internet|cek koneksi|koneksi internet|status internet)\b""").containsMatchIn(s)) return step("get_network_status")
        if (Regex("""\b(sisa penyimpanan|ruang penyimpanan|storage|memori internal)\b""").containsMatchIn(s)) return step("get_storage")
        if (Regex("""\b(daftar aplikasi|list apps|aplikasi apa saja)\b""").containsMatchIn(s)) return step("list_installed_apps")

        // Membuka sesuatu
        Regex("""^(?:buka|bukakan|open|jalankan|launch|start)\s+(.+)$""").find(s)?.let { m ->
            val target = m.groupValues[1].trim()
            val bare = target.removePrefix("aplikasi ").removePrefix("app ").removePrefix("situs ")
                .removePrefix("website ").removePrefix("web ").trim()
            return when {
                bare in setOf("galeri", "gallery", "foto", "galeri foto") -> step("open_gallery")
                bare in setOf("kamera", "camera") -> step("open_camera")
                bare in setOf("musik", "music", "pemutar musik") -> step("open_music_app")
                urlLike.matches(bare) -> step("open_url", "url" to bare)
                bare.isNotEmpty() -> step("open_app", "app_name" to bare)
                else -> null
            }
        }
        return null
    }

    private fun step(tool: String, vararg params: Pair<String, String>) = PlannedStep(tool, mapOf(*params))
}
