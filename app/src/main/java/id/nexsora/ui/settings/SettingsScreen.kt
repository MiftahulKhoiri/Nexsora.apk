package id.nexsora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.nexsora.ai.EngineKind
import id.nexsora.ai.local.ModelState
import id.nexsora.ai.router.AIMode
import id.nexsora.data.SecureKeyStore
import id.nexsora.di.AppContainer
import id.nexsora.ui.theme.NxColors
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(c: AppContainer, onBack: () -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val local by c.localModelManager.state.collectAsStateWithLifecycle()
    val toolLog by c.toolLog.entries.collectAsStateWithLifecycle()
    val sessions by c.memory.sessions.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val update = c.settings::update

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Pengaturan") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Section("Pembaruan aplikasi") { UpdateSection() }
            }

            item {
                Section("Profil pengguna") {
                    Text(
                        "Dipakai AI agar mengenal Anda. Disimpan hanya di perangkat ini.",
                        fontSize = 12.sp, color = NxColors.TextDim,
                    )
                    TextSetting("Nama", s.profile.name) { v -> update { it.copy(profile = it.profile.copy(name = v)) } }
                    TextSetting("Panggil saya (mis. Mas Khoiri)", s.profile.callName) { v ->
                        update { it.copy(profile = it.profile.copy(callName = v)) }
                    }
                    OutlinedTextField(
                        value = s.profile.about,
                        onValueChange = { v -> update { it.copy(profile = it.profile.copy(about = v.take(600))) } },
                        label = { Text("Tentang saya (pekerjaan, minat, gaya jawaban yang disukai)") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${s.profile.about.length}/600", fontSize = 11.sp, color = NxColors.TextDim)
                    Toggle(
                        "Bagikan profil ke AI online",
                        "Bila mati, profil hanya dikirim ke AI lokal (llama.cpp) Anda sendiri.",
                        s.profile.shareWithOnline,
                    ) { v -> update { it.copy(profile = it.profile.copy(shareWithOnline = v)) } }
                    Toggle("Avatar bergerak", "Tampilkan avatar NEXSORA beranimasi di layar chat", s.avatarEnabled) { v ->
                        update { it.copy(avatarEnabled = v) }
                    }
                    if (s.avatarEnabled) {
                        Toggle(
                            "Avatar video",
                            "Karakter bergerak penuh (berkedip, tangan & rambut). Matikan untuk hemat baterai.",
                            s.avatarVideo,
                        ) { v -> update { it.copy(avatarVideo = v) } }
                    }
                }
            }

            item {
                Section("Tampilan") {
                    Toggle(
                        "Latar karakter NEXSORA",
                        "Karakter seluruh badan sebagai latar layar chat, chat tampil tembus pandang di atasnya",
                        s.chatBackground,
                    ) { v -> update { it.copy(chatBackground = v) } }
                    if (s.chatBackground) {
                        Toggle(
                            "Latar bergerak (video)",
                            "Matikan untuk memakai gambar diam (lebih hemat baterai)",
                            s.chatBackgroundVideo,
                        ) { v -> update { it.copy(chatBackgroundVideo = v) } }
                        Text("Tata letak chat", fontWeight = FontWeight.SemiBold)
                        for (layout in id.nexsora.data.ChatLayout.entries) {
                            Row(
                                Modifier.fillMaxWidth().clickable { update { it.copy(chatLayout = layout) } },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = s.chatLayout == layout, onClick = { update { it.copy(chatLayout = layout) } })
                                Column {
                                    Text(layout.label)
                                    Text(
                                        when (layout) {
                                            id.nexsora.data.ChatLayout.TRANSPARENT -> "Chat penuh, gelembung kaca tembus pandang"
                                            id.nexsora.data.ChatLayout.IMMERSIVE -> "Chat ringkas di bawah, karakter terlihat utuh (bisa diganti cepat dari tombol ⛶ di layar chat)"
                                        },
                                        fontSize = 12.sp, color = NxColors.TextDim,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Section("Mode AI") {
                    for (mode in AIMode.entries) {
                        Row(
                            Modifier.fillMaxWidth().clickable { update { it.copy(mode = mode) } },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = s.mode == mode, onClick = { update { it.copy(mode = mode) } })
                            Column {
                                Text(mode.label + if (mode == AIMode.LOCAL_FIRST) " (default)" else "")
                                Text(mode.description, fontSize = 12.sp, color = NxColors.TextDim)
                            }
                        }
                    }
                    if (s.mode == AIMode.MANUAL) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (k in EngineKind.entries) {
                                FilterChip(
                                    selected = s.manualEngine == k,
                                    onClick = { update { it.copy(manualEngine = k) } },
                                    label = { Text(k.label) },
                                )
                            }
                        }
                    }
                    Toggle("Fallback ke AI online", "Bila AI lokal gagal (butuh persetujuan online)", s.allowOnlineFallback) { v ->
                        update { it.copy(allowOnlineFallback = v) }
                    }
                    Toggle("Cadangan perintah dasar", "Parser perintah tanpa AI bila tidak ada model yang tersedia", s.ruleFallback) { v ->
                        update { it.copy(ruleFallback = v) }
                    }
                }
            }

            item {
                Section("AI Lokal (llama.cpp)") {
                    Toggle("Aktifkan AI lokal", null, s.local.enabled) { v -> update { it.copy(local = it.local.copy(enabled = v)) } }
                    val (stateText, color) = when (val st = local) {
                        is ModelState.Ready -> "Siap: ${st.modelName.ifBlank { "model dimuat server" }}" to NxColors.Success
                        ModelState.Checking -> "Memeriksa…" to NxColors.Warning
                        is ModelState.Loading -> "Memuat ${st.modelName} ke RAM server…" to NxColors.Warning
                        is ModelState.NotLoaded -> "${st.modelName} belum dimuat (dimuat otomatis saat dipakai)" to NxColors.Warning
                        is ModelState.NeedsSelection -> "Belum ada model dipilih — tekan \"Pilih model dari server\"" to NxColors.Warning
                        ModelState.Disabled -> "Nonaktif" to NxColors.TextDim
                        ModelState.Released -> "Dilepas (tidak dipakai)" to NxColors.TextDim
                        ModelState.Unknown -> "Belum diperiksa" to NxColors.TextDim
                        is ModelState.Unreachable -> "Tidak terhubung: ${st.reason}" to NxColors.Error
                    }
                    Text("Status: $stateText", color = color, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { scope.launch { c.localModelManager.load() } }) { Text("Hubungkan / Muat") }
                        OutlinedButton(onClick = { scope.launch { c.localModelManager.unload() } }) { Text("Lepas") }
                    }
                    TextSetting("Endpoint server", s.local.endpoint) { v ->
                        update { it.copy(local = it.local.copy(endpoint = v.trim())) }
                        c.localModelManager.invalidate()
                    }
                    TextSetting("Nama model (kosong = model yang dimuat server)", s.local.modelName) { v ->
                        update { it.copy(local = it.local.copy(modelName = v.trim())) }
                        c.localModelManager.invalidate()
                    }
                    ModelPicker(c, s.local.modelName) { picked ->
                        update { it.copy(local = it.local.copy(modelName = picked)) }
                        c.localModelManager.invalidate()
                    }
                    IntSetting("Panjang konteks (token)", s.local.contextTokens, 512, 131072) { v -> update { it.copy(local = it.local.copy(contextTokens = v)) } }
                    IntSetting("Maks token jawaban", s.local.maxTokens, 32, 8192) { v -> update { it.copy(local = it.local.copy(maxTokens = v)) } }
                    IntSetting("Timeout inference (detik)", s.local.timeoutSec, 5, 900) { v -> update { it.copy(local = it.local.copy(timeoutSec = v)) } }
                    IntSetting("Lepas model otomatis setelah tidak dipakai (menit, 0 = mati)", s.local.autoUnloadMinutes, 0, 240) { v ->
                        update { it.copy(local = it.local.copy(autoUnloadMinutes = v)) }
                    }
                    Text(
                        "Hemat RAM server: NEXSORA hanya menjaga satu model. Model lama yang dimuat NEXSORA dibongkar sebelum " +
                            "model lain dimuat; model yang dimuat aplikasi lain tidak disentuh. Tiap model juga memakai RAM untuk " +
                            "konteks server (preset -c), sering lebih besar dari ukuran file modelnya.",
                        fontSize = 12.sp, color = NxColors.TextDim,
                    )
                    FloatSetting("Temperature", s.local.temperature) { v -> update { it.copy(local = it.local.copy(temperature = v)) } }
                    Toggle("Matikan mode berpikir", "Untuk model penalaran (Qwen3, dll.): jawaban jauh lebih cepat di CPU", s.local.disableThinking) { v ->
                        update { it.copy(local = it.local.copy(disableThinking = v)) }
                    }
                    Text(
                        "Runtime: llama.cpp server di HP ini via Termux (127.0.0.1) atau di PC/Raspberry Pi di jaringan rumah. " +
                            "File model GGUF, jumlah thread, dan konteks fisik diatur saat server dijalankan, contoh:",
                        fontSize = 12.sp, color = NxColors.TextDim,
                    )
                    Text(
                        "llama-server -m model.gguf -c 4096 -t 4 --host 127.0.0.1 --port 8080",
                        fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = NxColors.Cyan,
                    )
                }
            }

            item {
                Section("AI Online") {
                    val reason = c.onlineEngine.unavailableReason()
                    Text(
                        if (reason == null) "Status: siap" else "Status: $reason",
                        color = if (reason == null) NxColors.Success else NxColors.TextDim, fontSize = 13.sp,
                    )
                    Toggle("Aktifkan AI online", null, s.online.enabled) { v -> update { it.copy(online = it.online.copy(enabled = v)) } }
                    Toggle(
                        "Saya setuju mengirim percakapan ke AI online",
                        "Isi chat dikirim ke provider yang Anda isi. Data dengan foto/URI pribadi tidak dikirim otomatis.",
                        s.online.consent,
                    ) { v -> update { it.copy(online = it.online.copy(consent = v)) } }
                    Text("Provider: ${c.onlineEngine.providerList.firstOrNull { it.id == s.online.providerId }?.label ?: s.online.providerId}", fontSize = 13.sp)
                    TextSetting("Endpoint (HTTPS)", s.online.endpoint) { v -> update { it.copy(online = it.online.copy(endpoint = v)) } }
                    TextSetting("Model", s.online.model) { v -> update { it.copy(online = it.online.copy(model = v)) } }
                    IntSetting("Maks token jawaban", s.online.maxTokens, 32, 32768) { v -> update { it.copy(online = it.online.copy(maxTokens = v)) } }
                    ApiKeySetting(c, s.online.providerId)
                }
            }

            item {
                Section("Tools") {
                    for (def in c.toolRegistry.definitions()) {
                        Toggle(def.name, "${def.category.label} • ${def.description}", def.name !in s.disabledTools) { on ->
                            update { st -> st.copy(disabledTools = if (on) st.disabledTools - def.name else st.disabledTools + def.name) }
                        }
                    }
                    Text("Permission: semua tool saat ini hanya memakai izin normal (internet, status jaringan). Photo Picker tidak butuh izin galeri.",
                        fontSize = 12.sp, color = NxColors.TextDim)
                    Spacer(Modifier.size(8.dp))
                    Text("Riwayat eksekusi", fontWeight = FontWeight.SemiBold)
                    if (toolLog.isEmpty()) Text("Belum ada.", fontSize = 12.sp, color = NxColors.TextDim)
                    val fmt = DateFormat.getTimeInstance(DateFormat.SHORT)
                    for (e in toolLog.take(15)) {
                        Text(
                            "${fmt.format(Date(e.timestamp))}  ${if (e.result.success) "✓" else "✗"} ${e.action.tool} — ${e.result.error ?: e.result.message}",
                            fontSize = 12.sp, color = if (e.result.success) NxColors.TextDim else NxColors.Error,
                        )
                    }
                    if (toolLog.isNotEmpty()) OutlinedButton(onClick = { c.toolLog.clear() }) { Text("Bersihkan riwayat tool") }
                }
            }

            item {
                Section("Suara") {
                    Toggle("Bacakan jawaban (TTS)", null, s.ttsEnabled) { v -> update { it.copy(ttsEnabled = v) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((tag, label) in listOf("id-ID" to "Indonesia", "en-US" to "English")) {
                            FilterChip(
                                selected = s.speechLanguage == tag,
                                onClick = { update { it.copy(speechLanguage = tag) } },
                                label = { Text(label) },
                            )
                        }
                    }
                    Text("Input suara: tekan tombol mikrofon (push-to-talk) memakai pengenal suara sistem.", fontSize = 12.sp, color = NxColors.TextDim)
                }
            }

            item {
                Section("Memori & Privasi") {
                    Toggle("Simpan riwayat percakapan", "Disimpan hanya di perangkat ini", s.memoryEnabled) { v ->
                        update { it.copy(memoryEnabled = v) }
                    }
                    Text("${sessions.size} sesi, ${sessions.sumOf { it.messageCount }} pesan tersimpan.", fontSize = 13.sp)
                    var confirmAll by remember { mutableStateOf(false) }
                    OutlinedButton(enabled = sessions.isNotEmpty(), onClick = { confirmAll = true }) { Text("Hapus seluruh riwayat") }
                    if (confirmAll) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { confirmAll = false },
                            title = { Text("Hapus seluruh riwayat?") },
                            text = { Text("Semua sesi percakapan di perangkat ini akan dihapus permanen.") },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = {
                                    confirmAll = false
                                    scope.launch { c.memory.deleteAll() }
                                }) { Text("Hapus") }
                            },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmAll = false }) { Text("Batal") } },
                        )
                    }
                }
            }
        }
    }
}

/** Ambil daftar model dari server lalu pilih dengan sekali ketuk (tidak perlu mengetik nama). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModelPicker(c: AppContainer, selected: String, onPick: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<id.nexsora.ai.http.ServerModel>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    OutlinedButton(enabled = !loading, onClick = {
        loading = true; error = null
        scope.launch {
            c.localModelManager.availableModels()
                .onSuccess { models = it; if (it.isEmpty()) error = "Server tidak melaporkan model" }
                .onFailure { error = id.nexsora.ai.local.explainConnectionError(it.message) }
            loading = false
        }
    }) { Text(if (loading) "Mengambil daftar…" else "Pilih model dari server") }
    error?.let { Text(it, color = NxColors.Error, fontSize = 12.sp) }
    models?.takeIf { it.isNotEmpty() }?.let { list ->
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (m in list) {
                val tag = when (m.status) { "loaded" -> " ●"; "loading" -> " …"; else -> "" }
                FilterChip(
                    selected = m.id == selected,
                    onClick = { onPick(m.id) },
                    label = { Text(m.id + tag, fontSize = 12.sp) },
                )
            }
        }
        Text("● = sedang dimuat di RAM server. Untuk perintah aplikasi, model Instruct ≥3B (mis. Qwen) bekerja paling baik.",
            fontSize = 11.sp, color = NxColors.TextDim)
    }
}

@Composable
private fun ApiKeySetting(c: AppContainer, providerId: String) {
    val keyName = SecureKeyStore.onlineKey(providerId)
    var saved by remember(providerId) { mutableStateOf(!c.secrets.get(keyName).isNullOrBlank()) }
    var draft by remember(providerId) { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    if (!c.secrets.isAvailable) {
        Text("Penyimpanan aman (Keystore) tidak tersedia, API key tidak dapat disimpan.", color = NxColors.Error, fontSize = 12.sp)
        return
    }
    Text(if (saved) "API key: tersimpan (terenkripsi)" else "API key: belum ada", fontSize = 13.sp)
    OutlinedTextField(
        value = draft, onValueChange = { draft = it },
        label = { Text("API key baru") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = draft.isNotBlank(), onClick = {
            error = runCatching { c.secrets.put(keyName, draft) }.exceptionOrNull()?.message
            if (error == null) { saved = true; draft = "" }
        }) { Text("Simpan key") }
        if (saved) OutlinedButton(onClick = { c.secrets.put(keyName, null); saved = false }) { Text("Hapus key") }
    }
    error?.let { Text(it, color = NxColors.Error, fontSize = 12.sp) }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = NxColors.TextDim)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun TextSetting(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun IntSetting(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    val parsed = text.toIntOrNull()
    val valid = parsed != null && parsed in min..max
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t.filter { it.isDigit() }.take(7); text.toIntOrNull()?.takeIf { it in min..max }?.let(onChange) },
        label = { Text("$label ($min–$max)") },
        isError = !valid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FloatSetting(label: String, value: Float, onChange: (Float) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    val valid = text.toFloatOrNull()?.let { it in 0f..2f } == true
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t.take(5); text.toFloatOrNull()?.takeIf { it in 0f..2f }?.let(onChange) },
        label = { Text("$label (0–2)") },
        isError = !valid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
}
