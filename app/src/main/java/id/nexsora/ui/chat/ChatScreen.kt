package id.nexsora.ui.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.nexsora.ai.EngineKind
import id.nexsora.ai.Role
import id.nexsora.ai.local.ModelState
import id.nexsora.orchestrator.AgentStatus
import id.nexsora.task.Task
import id.nexsora.task.TaskStatus
import id.nexsora.data.ChatLayout
import id.nexsora.ui.avatar.AnimatedAvatar
import id.nexsora.ui.avatar.CharacterBackground
import id.nexsora.ui.avatar.CharacterPose
import id.nexsora.ui.avatar.AvatarMood
import id.nexsora.ui.theme.NxColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: ChatViewModel, onOpenSettings: () -> Unit, onOpenSessions: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val local by vm.localModelState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val confirmation by vm.confirmations.collectAsStateWithLifecycle()
    val update by id.nexsora.data.update.UpdateChecker.available.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    var micListening by remember { mutableStateOf(false) }
    val mood = when {
        state.speaking -> AvatarMood.SPEAKING
        state.busy && (state.status == AgentStatus.EXECUTING || state.status == AgentStatus.WAITING) -> AvatarMood.WORKING
        state.busy -> AvatarMood.THINKING
        state.status == AgentStatus.FAILED -> AvatarMood.ERROR
        state.status == AgentStatus.SUCCESS -> AvatarMood.SUCCESS
        else -> AvatarMood.IDLE
    }

    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        micListening = false
        if (r.resultCode == Activity.RESULT_OK) {
            val heard = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!heard.isNullOrBlank()) vm.send(heard)
        }
    }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.size - 1)
    }

    val bg = settings.chatBackground
    val immersive = bg && settings.chatLayout == ChatLayout.IMMERSIVE
    Box(Modifier.fillMaxSize()) {
    // Pose karakter mengikuti apa yang sedang terjadi.
    val pose = when {
        micListening -> CharacterPose.LISTENING
        state.busy && (state.status == AgentStatus.THINKING || state.status == AgentStatus.PLANNING) -> CharacterPose.THINKING
        state.busy -> CharacterPose.EXPLAINING // menjalankan tugas / menunggu konfirmasi
        state.speaking -> CharacterPose.EXPLAINING
        state.presentation == Presentation.SUCCESS -> CharacterPose.SUCCESS
        state.presentation == Presentation.EXPLAINING -> CharacterPose.EXPLAINING
        input.isNotBlank() -> CharacterPose.LISTENING // pengguna sedang mengetik pertanyaan
        else -> CharacterPose.IDLE
    }
    if (bg) CharacterBackground(pose, settings.chatBackgroundVideo, immersive)
    Scaffold(
        containerColor = if (bg) Color.Transparent else MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                CenterAlignedTopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (settings.avatarEnabled && !bg) {
                                AnimatedAvatar(mood, 34.dp, tilt = false)
                                Spacer(Modifier.size(8.dp))
                            }
                            Text(
                                "NEXSORA", fontWeight = FontWeight.Bold, letterSpacing = 3.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onOpenSessions) { Icon(Icons.Filled.History, "Riwayat sesi") }
                    },
                    actions = {
                        IconButton(onClick = vm::newSession, enabled = state.messages.isNotEmpty()) {
                            Icon(Icons.Filled.AddComment, "Sesi baru")
                        }
                        IconButton(onClick = { confirmDelete = true }, enabled = state.messages.isNotEmpty()) {
                            Icon(Icons.Filled.Delete, "Hapus percakapan")
                        }
                        if (bg) {
                            IconButton(onClick = vm::toggleImmersive) {
                                Icon(
                                    if (immersive) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                    if (immersive) "Chat penuh" else "Mode imersif",
                                )
                            }
                        }
                        IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, "Pengaturan") }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = if (bg) Color.Transparent else MaterialTheme.colorScheme.background,
                    ),
                )
                StatusRow(
                    modeLabel = settings.mode.label,
                    local = local,
                    onlineReady = vm.isOnlineReady,
                    onlineEnabled = settings.online.enabled,
                    status = state.status,
                    engine = state.activeEngine,
                    detail = state.statusDetail,
                    busy = state.busy,
                    onRefreshLocal = vm::refreshLocal,
                )
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                update?.let { rel ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(NxColors.Success.copy(alpha = 0.12f))
                            .clickable(onClick = onOpenSettings)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Sync, null, Modifier.size(16.dp), tint = NxColors.Success)
                        Spacer(Modifier.size(8.dp))
                        Text(
                            "Pembaruan tersedia (build ${rel.build}). Ketuk untuk memperbarui.",
                            fontSize = 12.sp, color = NxColors.Success,
                        )
                    }
                }
            }
        },
        bottomBar = {
            Column(
                Modifier.background(if (bg) Color.Transparent else MaterialTheme.colorScheme.background)
                    .navigationBarsPadding().imePadding()
            ) {
                QuickTools(enabled = !state.busy) { vm.send(it) }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        enabled = !state.busy,
                        onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.speechLanguage)
                                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Ucapkan perintah…")
                            try {
                                micListening = true
                                speech.launch(intent)
                            } catch (e: ActivityNotFoundException) {
                                micListening = false
                                scope.launch { snackbar.showSnackbar("Pengenalan suara tidak tersedia di perangkat ini") }
                            }
                        },
                    ) { Icon(Icons.Filled.Mic, "Bicara", tint = MaterialTheme.colorScheme.secondary) }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Ketik perintah atau pertanyaan…") },
                        maxLines = 4,
                        shape = RoundedCornerShape(24.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (!state.busy) { vm.send(input); input = "" }
                        }),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = if (bg) 0.72f else 1f),
                            focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = if (bg) 0.85f else 1f),
                        ),
                    )
                    Spacer(Modifier.size(8.dp))
                    if (state.busy) {
                        FilledIconButton(
                            onClick = vm::cancel,
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = NxColors.Error),
                        ) { Icon(Icons.Filled.Stop, "Hentikan") }
                    } else {
                        FilledIconButton(
                            onClick = { vm.send(input); input = "" },
                            enabled = input.isNotBlank(),
                        ) { Icon(Icons.AutoMirrored.Filled.Send, "Kirim") }
                    }
                }
            }
        },
    ) { padding ->
        if (state.messages.isEmpty()) {
            EmptyState(
                Modifier.padding(padding), local, vm.onlineReason(),
                // Dengan latar karakter, kartu avatar tidak perlu (karakter sudah tampil penuh).
                showAvatar = settings.avatarEnabled && !bg, mood = mood, video = settings.avatarVideo,
                callName = settings.profile.callName.ifBlank { settings.profile.name },
                alignBottom = bg,
            )
        } else {
            Box(Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(if (immersive) 0.42f else 1f)
                        .then(if (bg) Modifier.fadingTopEdge(if (immersive) 0.30f else 0.08f) else Modifier),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.messages, key = { it.key }) { m ->
                        when {
                            m.task != null -> TaskCard(m.task, glass = bg)
                            m.isNote -> NoteLine(m.text)
                            else -> Bubble(m, glass = bg)
                        }
                    }
                }
            }
        }
    }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Hapus percakapan ini?") },
            text = { Text("Pesan di sesi ini akan dihapus permanen. Sesi lain di Riwayat tidak terpengaruh.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteCurrent() }) { Text("Hapus") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Batal") } },
        )
    }

    confirmation?.let { req ->
        AlertDialog(
            onDismissRequest = { vm.respondConfirmation(false) },
            title = { Text("Izinkan tindakan?") },
            text = { Text("NEXSORA ingin menjalankan \"${req.step.action.tool}\" ${req.step.action.parameters}.") },
            confirmButton = { TextButton(onClick = { vm.respondConfirmation(true) }) { Text("Izinkan") } },
            dismissButton = { TextButton(onClick = { vm.respondConfirmation(false) }) { Text("Tolak") } },
        )
    }
}

@Composable
private fun StatusRow(
    modeLabel: String,
    local: ModelState,
    onlineReady: Boolean,
    onlineEnabled: Boolean,
    status: AgentStatus,
    engine: EngineKind?,
    detail: String,
    busy: Boolean,
    onRefreshLocal: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (localText, localColor) = when (local) {
            is ModelState.Ready -> "LOKAL • ${local.modelName.ifBlank { "siap" }.take(24)}" to NxColors.Success
            ModelState.Checking -> "LOKAL • memeriksa…" to NxColors.Warning
            is ModelState.Loading -> "LOKAL • memuat ${local.modelName.take(18)}…" to NxColors.Warning
            is ModelState.NotLoaded -> "LOKAL • belum dimuat" to NxColors.Warning
            is ModelState.NeedsSelection -> "LOKAL • pilih model" to NxColors.Warning
            ModelState.Disabled -> "LOKAL • mati" to NxColors.TextDim
            ModelState.Released -> "LOKAL • dilepas" to NxColors.TextDim
            ModelState.Unknown -> "LOKAL • ?" to NxColors.TextDim
            is ModelState.Unreachable -> "LOKAL • tidak terhubung" to NxColors.Error
        }
        Pill(localText, localColor, onClick = onRefreshLocal)
        Pill(
            if (onlineReady) "ONLINE • siap" else if (onlineEnabled) "ONLINE • belum siap" else "ONLINE • mati",
            if (onlineReady) NxColors.Success else NxColors.TextDim,
        )
        Pill(modeLabel.uppercase(), NxColors.Violet)
        if (busy || status == AgentStatus.FAILED || status == AgentStatus.SUCCESS) {
            val (label, color) = when (status) {
                AgentStatus.THINKING -> "BERPIKIR" to NxColors.Cyan
                AgentStatus.PLANNING -> "MERENCANAKAN" to NxColors.Violet
                AgentStatus.EXECUTING -> "MENJALANKAN" to NxColors.Warning
                AgentStatus.WAITING -> "MENUNGGU" to NxColors.Warning
                AgentStatus.SUCCESS -> "BERHASIL" to NxColors.Success
                AgentStatus.FAILED -> "GAGAL" to NxColors.Error
                AgentStatus.IDLE -> "SIAP" to NxColors.TextDim
            }
            val by = engine?.let { " • ${it.label}" }.orEmpty()
            Pill(label + by + if (detail.isNotBlank() && busy) " — ${detail.take(30)}" else "", color)
        }
    }
}

@Composable
private fun Pill(text: String, color: Color, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).border(1.dp, color.copy(alpha = 0.6f), shape)
            .background(color.copy(alpha = 0.10f))
            .then(if (onClick != null) Modifier.clickableNoRipple(onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.size(6.dp))
        Text(text, fontSize = 11.sp, color = color, fontWeight = FontWeight.SemiBold)
        if (onClick != null) {
            Spacer(Modifier.size(4.dp))
            Icon(Icons.Filled.Sync, "Periksa", Modifier.size(12.dp), tint = color)
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)

@Composable
private fun QuickTools(enabled: Boolean, onCommand: (String) -> Unit) {
    data class Q(val label: String, val icon: ImageVector, val command: String)
    val items = listOf(
        Q("Galeri", Icons.Filled.PhotoLibrary, "buka galeri"),
        Q("Pilih foto", Icons.Filled.Image, "ambil foto dari galeri"),
        Q("Musik", Icons.Filled.MusicNote, "putar musik"),
        Q("Senter", Icons.Filled.FlashlightOn, "nyalakan senter"),
        Q("Baterai", Icons.Filled.BatteryFull, "cek baterai"),
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (q in items) {
            AssistChip(
                enabled = enabled,
                onClick = { onCommand(q.command) },
                label = { Text(q.label) },
                leadingIcon = { Icon(q.icon, null, Modifier.size(AssistChipDefaults.IconSize)) },
            )
        }
    }
}

@Composable
private fun Bubble(m: UiMessage, glass: Boolean = false) {
    val isUser = m.role == Role.USER
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 320.dp)
                .clip(RoundedCornerShape(18.dp, 18.dp, if (isUser) 4.dp else 18.dp, if (isUser) 18.dp else 4.dp))
                .background(
                    if (isUser) Brush.linearGradient(listOf(NxColors.Cyan.copy(alpha = 0.85f), NxColors.Violet.copy(alpha = 0.85f)))
                    else if (glass) Brush.linearGradient(listOf(NxColors.SurfaceHigh.copy(alpha = 0.74f), NxColors.Surface.copy(alpha = 0.62f)))
                    else Brush.linearGradient(listOf(NxColors.SurfaceHigh, NxColors.Surface))
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                m.text,
                color = if (isUser) Color(0xFF041018) else if (m.isError) NxColors.Error else MaterialTheme.colorScheme.onSurface,
            )
            if (!isUser && m.engine != null) {
                Text(
                    m.engine.label + (m.model?.let { " · $it" } ?: ""),
                    fontSize = 10.sp, color = NxColors.TextDim, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun NoteLine(text: String) {
    Text(text, fontSize = 12.sp, color = NxColors.TextDim, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
}

@Composable
private fun TaskCard(task: Task, glass: Boolean = false) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).border(1.dp, NxColors.Violet.copy(alpha = 0.4f), shape)
            .background(NxColors.Surface.copy(alpha = if (glass) 0.72f else 1f)).padding(12.dp)
    ) {
        Text("TUGAS • ${statusLabel(task.status)}", fontSize = 11.sp, color = NxColors.Violet, fontWeight = FontWeight.Bold)
        if (task.description.isNotBlank()) Text(task.description, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
        for (s in task.steps) {
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                val (icon, tint) = when (s.status) {
                    TaskStatus.SUCCESS -> Icons.Filled.CheckCircle to NxColors.Success
                    TaskStatus.FAILED -> Icons.Filled.Error to NxColors.Error
                    TaskStatus.CANCELLED -> Icons.Filled.Cancel to NxColors.TextDim
                    TaskStatus.RUNNING, TaskStatus.WAITING_CONFIRMATION -> Icons.Filled.HourglassTop to NxColors.Warning
                    TaskStatus.PENDING -> Icons.Filled.RadioButtonUnchecked to NxColors.TextDim
                }
                Icon(icon, null, Modifier.size(16.dp).padding(top = 2.dp), tint = tint)
                Spacer(Modifier.size(8.dp))
                Column {
                    val params = s.action.parameters.entries.joinToString { "${it.key}=${it.value}" }
                    Text(s.action.tool + if (params.isNotEmpty()) " ($params)" else "", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    s.result?.let { r ->
                        Text(
                            if (r.success) r.message else (r.error ?: "Gagal"),
                            fontSize = 12.sp, color = if (r.success) NxColors.TextDim else NxColors.Error,
                        )
                    }
                }
            }
        }
    }
}

private fun statusLabel(s: TaskStatus) = when (s) {
    TaskStatus.PENDING -> "MENUNGGU"
    TaskStatus.RUNNING -> "BERJALAN"
    TaskStatus.SUCCESS -> "BERHASIL"
    TaskStatus.FAILED -> "GAGAL"
    TaskStatus.CANCELLED -> "DIBATALKAN"
    TaskStatus.WAITING_CONFIRMATION -> "PERLU KONFIRMASI"
}

@Composable
private fun EmptyState(
    modifier: Modifier,
    local: ModelState,
    onlineReason: String?,
    showAvatar: Boolean,
    mood: AvatarMood,
    video: Boolean,
    callName: String,
    alignBottom: Boolean = false,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = if (alignBottom) Arrangement.Bottom else Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showAvatar) {
            AnimatedAvatar(mood, 220.dp, full = true, video = video)
            Spacer(Modifier.size(20.dp))
        }
        Text(
            if (callName.isNotBlank()) "Halo, ${callName.trim()}! Aku NEXSORA" else "Halo, aku NEXSORA",
            fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.size(8.dp))
        Text(
            "Coba: \"Buka YouTube\", \"Putar musik santai lalu buka galeri\", \"Atur volume 40%\".",
            color = NxColors.TextDim,
        )
        Spacer(Modifier.size(16.dp))
        if (local is ModelState.NeedsSelection) {
            Text(
                "Pilih model AI lokal dulu: Pengaturan → AI Lokal → Pilih model dari server. " +
                    "NEXSORA hanya memuat satu model agar RAM server tidak habis.",
                fontSize = 13.sp, color = NxColors.Warning,
            )
        } else if (local !is ModelState.Ready && local !is ModelState.NotLoaded && local !is ModelState.Loading) {
            Text(
                "AI lokal belum terhubung. Jalankan llama-server di Termux (lihat Pengaturan → AI Lokal). " +
                    "Sementara itu perintah dasar tetap bisa dijalankan tanpa AI.",
                fontSize = 13.sp, color = NxColors.Warning,
            )
        }
        if (onlineReason != null) {
            Spacer(Modifier.size(6.dp))
            Text("AI online: $onlineReason.", fontSize = 13.sp, color = NxColors.TextDim)
        }
    }
}

/** Memudarkan tepi atas daftar chat agar menyatu dengan latar karakter. */
private fun Modifier.fadingTopEdge(fraction: Float): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, fraction to Color.Black),
            blendMode = BlendMode.DstIn,
        )
    }
