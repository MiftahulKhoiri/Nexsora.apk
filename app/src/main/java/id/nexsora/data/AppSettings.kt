package id.nexsora.data

import id.nexsora.ai.EngineKind
import id.nexsora.ai.router.AIMode

data class LocalModelSettings(
    val enabled: Boolean = true,
    /** Server llama.cpp (`llama-server`) di perangkat ini (Termux) atau di jaringan lokal. */
    val endpoint: String = "http://127.0.0.1:8080",
    /** Kosong = pakai model yang sedang dimuat server. */
    val modelName: String = "",
    /** Panjang konteks model (token). Dipakai untuk memangkas riwayat sebelum dikirim. */
    val contextTokens: Int = 4096,
    val temperature: Float = 0.3f,
    val maxTokens: Int = 512,
    val timeoutSec: Int = 120,
    /** Kirim `enable_thinking=false` ke template chat (model penalaran seperti Qwen3). */
    val disableThinking: Boolean = true,
    /** Lepas model milik NEXSORA dari RAM server setelah sekian menit tidak dipakai (0 = tidak). */
    val autoUnloadMinutes: Int = 10,
)

data class OnlineSettings(
    val enabled: Boolean = false,
    /** Persetujuan eksplisit pengguna bahwa isi percakapan boleh dikirim ke layanan online. */
    val consent: Boolean = false,
    val providerId: String = "openai_compatible",
    val endpoint: String = "https://api.openai.com/v1",
    val model: String = "gpt-4o-mini",
    val temperature: Float = 0.3f,
    val maxTokens: Int = 1024,
    val timeoutSec: Int = 60,
)

/** Tata letak chat di atas latar karakter. */
enum class ChatLayout(val label: String) {
    /** Chat penuh dengan gelembung tembus pandang di atas karakter. */
    TRANSPARENT("Transparan"),
    /** Chat ringkas di bagian bawah; karakter terlihat utuh. */
    IMMERSIVE("Imersif"),
}

/** Info profil yang diisi pengguna sendiri; disimpan hanya di perangkat. */
data class UserProfile(
    val name: String = "",
    /** Cara AI memanggil pengguna, mis. "Mas Khoiri". */
    val callName: String = "",
    /** Catatan bebas: pekerjaan, minat, gaya jawaban yang disukai, dll. */
    val about: String = "",
    /** Sertakan profil juga saat memakai AI online (default: hanya AI lokal). */
    val shareWithOnline: Boolean = false,
) {
    val isEmpty: Boolean get() = name.isBlank() && callName.isBlank() && about.isBlank()
}

data class AppSettings(
    val mode: AIMode = AIMode.LOCAL_FIRST,
    val manualEngine: EngineKind = EngineKind.LOCAL,
    /** Pada LOCAL_FIRST/HYBRID: boleh pindah ke AI online bila AI lokal gagal. */
    val allowOnlineFallback: Boolean = true,
    /** Parser perintah dasar (tanpa AI) sebagai cadangan terakhir saat tidak ada AI tersedia. */
    val ruleFallback: Boolean = true,
    val local: LocalModelSettings = LocalModelSettings(),
    val online: OnlineSettings = OnlineSettings(),
    val disabledTools: Set<String> = emptySet(),
    val memoryEnabled: Boolean = true,
    val ttsEnabled: Boolean = false,
    val speechLanguage: String = "id-ID",
    val profile: UserProfile = UserProfile(),
    /** Tampilkan avatar bergerak di layar chat. */
    val avatarEnabled: Boolean = true,
    /** Avatar layar sambutan memakai video loop (karakter bergerak), bukan gambar diam. */
    val avatarVideo: Boolean = true,
    /** Karakter NEXSORA seluruh badan sebagai latar layar chat. */
    val chatBackground: Boolean = true,
    /** Latar bergerak (video) atau gambar diam (hemat baterai). */
    val chatBackgroundVideo: Boolean = true,
    val chatLayout: ChatLayout = ChatLayout.TRANSPARENT,
)
