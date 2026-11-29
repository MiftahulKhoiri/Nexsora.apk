# NEXSORA

Asisten AI Android dengan konsep **Local-First Hybrid AI**: AI lokal adalah otak utama, AI online
otak tambahan yang bisa dimatikan, dan *Android Tool Executor* adalah tangan yang menjalankan tindakan.

> Status: **v0.1, fondasi + tool system + kontrol Android + AI lokal/online + router.**
> Lihat [Roadmap](#roadmap) untuk bagian yang belum dikerjakan.

## Arsitektur

```
Input (teks / push-to-talk)
  → AIOrchestrator ── AIModelRouter ──┬─ LocalAIEngine   (llama.cpp server)
                                      ├─ OnlineAIEngine  (provider OpenAI-compatible)
                                      └─ RuleBasedEngine (perintah dasar, tanpa AI)
  → AIOutputParser (answer | plan JSON)
  → TaskPlanner (validasi semua langkah via ActionValidator)
  → TaskRunner (urutan, dependensi, konfirmasi, retry terbatas, timeout, batal)
  → DefaultToolExecutor → ToolRegistry → tool Android (Intent, PackageManager, AudioManager, Photo Picker…)
  → hasil NYATA dikirim balik ke AI → jawaban akhir
```

| Paket | Isi |
|---|---|
| `ai/` | `AIEngine`, `AIRequest/AIResponse`, `PromptManager`, `AIOutputParser` |
| `ai/local/` | `LocalAIEngine`, `LocalModelManager`/`LlamaServerModelManager`, `ModelState` |
| `ai/online/` | `OnlineAIEngine`, `OnlineAIProvider`, `OpenAICompatibleProvider`, `ProviderConfig`, `NetworkStatus` |
| `ai/router/` | `AIModelRouter`, `AIMode`, `ComplexityEstimator` |
| `ai/rule/` | `CommandParser`, `RuleBasedEngine` (cadangan offline tanpa AI) |
| `ai/http/` | `OpenAICompatClient`, `EndpointPolicy` |
| `orchestrator/` | `AIOrchestrator` (loop maks 4, deteksi rencana berulang) |
| `task/` | `Task`, `TaskStatus`, `TaskPlanner`, `TaskRunner`, `ConfirmationGate` |
| `tools/` | `Tool`, `ToolDefinition`, `ToolRegistry`, `ActionValidator`, `DefaultToolExecutor`, `ToolResult` |
| `tools/android/` | Tool Android + `ActivityBridge`, `AppCatalog`/`AppMatcher`, `MediaController` |
| `data/` | `SettingsRepository`, `SecureKeyStore` (API key terenkripsi), `ConversationMemory` |
| `voice/` | `TextToSpeechEngine` (input suara = `RecognizerIntent` push-to-talk) |
| `ui/` | Jetpack Compose: chat, status engine, kartu tugas, pengaturan |

### Mode AI
`LOCAL_FIRST` (default), `LOCAL_ONLY`, `ONLINE_ONLY`, `HYBRID_AUTO`, `MANUAL`.
Percakapan yang memuat URI media pribadi **tidak pernah** dikirim ke online secara otomatis
(hanya bila pengguna sendiri memilih `ONLINE_ONLY`/`MANUAL=Online`). AI online butuh: diaktifkan,
persetujuan eksplisit, endpoint HTTPS, model, dan API key.

### Tool yang tersedia
| Kategori | Tool |
|---|---|
| Aplikasi | `open_app`, `find_app`, `list_installed_apps` |
| Musik | `open_music_app`, `play_music`, `pause_music`, `resume_music`, `next_track`, `previous_track` |
| Galeri | `open_gallery`, `pick_photo` (Android Photo Picker), `get_selected_photo`, `open_camera` |
| Browser | `open_url`, `search_web` |
| Sistem | `set_volume`, `get_battery`, `get_time`, `get_network_status`, `get_storage`, `enable_torch`, `disable_torch` |

Batasan yang dijaga jujur:
- `play_music` dengan judul memakai intent `MEDIA_PLAY_FROM_SEARCH`; tidak semua aplikasi mendukungnya.
  Hasil diverifikasi lewat `AudioManager.isMusicActive` dan dilaporkan apa adanya.
- `next/previous_track` tidak bisa diverifikasi (hanya "perintah dikirim").
- Pencarian aplikasi tanpa `QUERY_ALL_PACKAGES` (hanya aplikasi ber-launcher lewat `<queries>`).
  Bila beberapa aplikasi sama cocoknya, pengguna diminta memilih.
- Permission: hanya `INTERNET` & `ACCESS_NETWORK_STATE` (izin normal). Photo Picker tidak butuh izin galeri.

## AI lokal (llama.cpp)

Runtime tahap ini adalah **llama.cpp `llama-server`** (API OpenAI-compatible), di HP yang sama lewat Termux
atau di PC/Raspberry Pi di jaringan rumah. Model GGUF, thread, dan konteks diatur saat server dijalankan.

Termux di HP:
```bash
pkg install llama-cpp        # atau build llama.cpp sendiri
llama-server -m ~/models/Qwen3.5-4B-Instruct-Q4_K_M.gguf -c 4096 -t 4 --host 127.0.0.1 --port 8080
```
Lalu di NEXSORA → Pengaturan → AI Lokal: endpoint `http://127.0.0.1:8080` → **Hubungkan / Muat**.
Untuk server mode router (`--models-dir`), isi *Nama model* atau biarkan kosong (dipakai model yang sedang dimuat,
atau id pertama dari `/v1/models`). Pada mode router, **Muat/Lepas** benar-benar memanggil `POST /models/load|unload`
(RAM server dibebaskan), dan model dimuat otomatis saat pesan pertama bila belum dimuat.

Untuk model penalaran (Qwen3/Qwen3.5, dll.) opsi *Matikan mode berpikir* (default aktif) mengirim
`chat_template_kwargs.enable_thinking=false`; tanpa ini model di CPU bisa menghabiskan seluruh token untuk "berpikir".

Embedding llama.cpp langsung ke APK (JNI/NDK) direncanakan di fase berikutnya; antarmuka
`LocalModelManager`/`AIEngine` sudah dipisah agar runtime bisa diganti tanpa mengubah aplikasi.

## Unduh APK

APK terbaru selalu ada di **[Releases → android-latest](https://github.com/MiftahulKhoiri/Nexsora.apk/releases/tag/android-latest)**
(`Nexsora.apk`), dibuat otomatis oleh GitHub Actions setiap push ke `main`. Instal di Android 8.0 ke atas.

**Tanda tangan rilis**: isi secret repo `ANDROID_KEYSTORE_PASSWORD` (Settings → Secrets and variables → Actions)
dengan isi file `~/.nexsora_signing/ANDROID_KEYSTORE_PASSWORD` di Raspberry Pi. Sampai secret diisi, CI memakai
kunci debug (APK tetap jalan; saat beralih ke kunci rilis, hapus aplikasi sekali lalu pasang ulang).
Kunci asli: `~/.nexsora_signing/release.jks`, yang di repo hanya `signing/release.jks.enc` (terenkripsi AES-256).
Simpan cadangan kunci & password di tempat aman lain, karena tanpa itu update APK tidak bisa dipasang menimpa.

## Build

```bash
./gradlew testDebugUnitTest      # unit test
./gradlew assembleDebug          # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease -Pnexsora.allowDebugSigning   # APK release uji lokal (kunci debug)
```
- Di host ARM64 (Raspberry Pi) `compileSdk` otomatis 34 karena aapt2 arm64; CI (x86_64) memakai 35.
- Integration test dengan model lokal sungguhan:
  `./gradlew testDebugUnitTest --tests 'id.nexsora.integration.*' -Pnexsora.llamaUrl=http://127.0.0.1:8080 -Pnexsora.llamaModel=<id>`
  Terverifikasi di Raspberry Pi 5 dengan `Qwen3.5-4B-Instruct-Q4_K_M` (CPU): "Buka YouTube" → `open_app`,
  "Putar musik santai lalu buka galeri" → `play_music` + `open_gallery`, dan pertanyaan biasa dijawab tanpa tool.
- GitHub Actions menjalankan unit test & mengunggah APK debug sebagai artifact.
- `signing/debug.keystore` adalah kunci debug PUBLIK (agar APK debug bisa di-update). Jangan dipakai untuk rilis.

## Roadmap
- [x] Phase 1–2: audit, fondasi Compose, chat, pengaturan, data layer
- [x] Phase 3–4: tool system, validator, executor, kontrol Android prioritas awal
- [x] Phase 5 (tahap 1): AI lokal via llama.cpp server
- [x] Phase 6–7: AI online OpenAI-compatible, router 5 mode, fallback
- [x] Phase 8 (dasar): push-to-talk (`RecognizerIntent`) + TTS
- [x] Phase 9 (dasar): memori percakapan lokal, hapus/kosongkan
- [ ] llama.cpp tertanam (JNI) di APK + unduh/kelola file GGUF
- [ ] Streaming jawaban, MediaSession/NotificationListener untuk kontrol media lebih akurat
- [ ] Memori preferensi & konteks (Room), tampilan/hapus per pesan
- [ ] Instrumented test Android (open app, photo picker, navigasi UI), kunci rilis & APK release
