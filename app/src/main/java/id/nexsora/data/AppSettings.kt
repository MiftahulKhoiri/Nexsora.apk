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
)
