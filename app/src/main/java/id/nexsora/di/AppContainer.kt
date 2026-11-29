package id.nexsora.di

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import id.nexsora.ai.AIOutputParser
import id.nexsora.ai.EngineKind
import id.nexsora.ai.PromptManager
import id.nexsora.ai.http.OpenAICompatClient
import id.nexsora.ai.local.LlamaServerModelManager
import id.nexsora.ai.local.LocalAIEngine
import id.nexsora.ai.online.NetworkStatus
import id.nexsora.ai.online.OnlineAIEngine
import id.nexsora.ai.online.OpenAICompatibleProvider
import id.nexsora.ai.router.AIModelRouter
import id.nexsora.ai.router.RouterPolicy
import id.nexsora.ai.rule.RuleBasedEngine
import id.nexsora.data.ConversationMemory
import id.nexsora.data.SecureKeyStore
import id.nexsora.data.SettingsRepository
import id.nexsora.orchestrator.AIOrchestrator
import id.nexsora.task.ConfirmationGate
import id.nexsora.task.Task
import id.nexsora.task.TaskPlanner
import id.nexsora.task.TaskRunner
import id.nexsora.task.TaskStep
import id.nexsora.tools.ActionValidator
import id.nexsora.tools.DefaultToolExecutor
import id.nexsora.tools.PermissionChecker
import id.nexsora.tools.ToolExecutionLog
import id.nexsora.tools.ToolRegistry
import id.nexsora.tools.android.ActivityBridge
import id.nexsora.tools.android.AppCatalog
import id.nexsora.tools.android.BatteryTool
import id.nexsora.tools.android.FindAppTool
import id.nexsora.tools.android.GetSelectedPhotoTool
import id.nexsora.tools.android.ListAppsTool
import id.nexsora.tools.android.MediaController
import id.nexsora.tools.android.MediaKeyTool
import id.nexsora.tools.android.NetworkStatusTool
import id.nexsora.tools.android.OpenAppTool
import id.nexsora.tools.android.OpenCameraTool
import id.nexsora.tools.android.OpenGalleryTool
import id.nexsora.tools.android.OpenMusicAppTool
import id.nexsora.tools.android.OpenUrlTool
import id.nexsora.tools.android.PickPhotoTool
import id.nexsora.tools.android.PlayMusicTool
import id.nexsora.tools.android.SearchWebTool
import id.nexsora.tools.android.SetVolumeTool
import id.nexsora.tools.android.StorageTool
import id.nexsora.tools.android.TimeTool
import id.nexsora.tools.android.TorchTool
import id.nexsora.voice.TextToSpeechEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

data class ConfirmationRequest(val task: Task, val step: TaskStep, val answer: CompletableDeferred<Boolean>)

/** Gerbang konfirmasi: TaskRunner menunggu, UI menampilkan dialog dan menjawab. */
class ConfirmationBroker : ConfirmationGate {
    private val _pending = MutableStateFlow<ConfirmationRequest?>(null)
    val pending: StateFlow<ConfirmationRequest?> = _pending

    override suspend fun confirm(task: Task, step: TaskStep): Boolean {
        val req = ConfirmationRequest(task, step, CompletableDeferred())
        _pending.value = req
        return try { req.answer.await() } finally { _pending.value = null }
    }

    fun respond(allowed: Boolean) { _pending.value?.answer?.complete(allowed) }
}

/** Dependency injection manual: satu instance per aplikasi. */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    val settings = SettingsRepository(app)
    val secrets = SecureKeyStore(app)

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()
    private val aiClient = OpenAICompatClient(http)

    val networkStatus = NetworkStatus {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    // ---------- AI ----------
    /** Daftar model yang dimuat NEXSORA, disimpan permanen agar tetap bisa dibongkar setelah aplikasi ditutup paksa. */
    private val ownedModels = object : id.nexsora.ai.local.OwnedModelsStore {
        private val prefs = app.getSharedPreferences("nexsora_models", Context.MODE_PRIVATE)
        override fun load(): Set<String> = prefs.getStringSet("owned", null)?.toSet() ?: emptySet()
        override fun save(models: Set<String>) { prefs.edit().putStringSet("owned", models).apply() }
    }
    val localModelManager = LlamaServerModelManager(aiClient, { settings.current.local }, owned = ownedModels)

    private val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    init {
        // Lepas model milik NEXSORA dari RAM server bila lama tidak dipakai (seperti ai_asisten
        // membongkar modelnya), agar model tidak menumpuk dan menghabiskan memori Raspberry Pi.
        appScope.launch {
            while (true) {
                kotlinx.coroutines.delay(60_000)
                val minutes = settings.current.local.autoUnloadMinutes
                if (minutes > 0) runCatching { localModelManager.unloadIfIdle(minutes * 60_000L) }
            }
        }
    }
    val localEngine = LocalAIEngine(aiClient, localModelManager) { settings.current.local }
    val onlineEngine = OnlineAIEngine(
        providers = listOf(OpenAICompatibleProvider(aiClient)),
        settings = { settings.current.online },
        apiKey = { id -> secrets.get(SecureKeyStore.onlineKey(id)) },
        network = networkStatus,
    )
    val ruleEngine = RuleBasedEngine()
    val router = AIModelRouter(localEngine, onlineEngine, ruleEngine) {
        val s = settings.current
        RouterPolicy(s.mode, s.manualEngine, s.allowOnlineFallback, s.ruleFallback)
    }

    // ---------- Tools ----------
    val bridge = ActivityBridge(app)
    val appCatalog = AppCatalog(app)
    private val media = MediaController(app)
    val toolRegistry = ToolRegistry().apply {
        register(OpenAppTool(appCatalog, bridge))
        register(FindAppTool(appCatalog))
        register(ListAppsTool(appCatalog))
        register(OpenGalleryTool(bridge))
        register(PickPhotoTool(bridge))
        register(GetSelectedPhotoTool(bridge))
        register(OpenCameraTool(bridge))
        register(OpenMusicAppTool(bridge))
        register(PlayMusicTool(media, bridge, appCatalog))
        register(MediaKeyTool(media, "pause_music", "Menjeda musik yang sedang diputar", KeyEvent.KEYCODE_MEDIA_PAUSE, false, "Musik dijeda"))
        register(MediaKeyTool(media, "resume_music", "Melanjutkan musik yang dijeda", KeyEvent.KEYCODE_MEDIA_PLAY, true, "Musik dilanjutkan"))
        register(MediaKeyTool(media, "next_track", "Lagu berikutnya", KeyEvent.KEYCODE_MEDIA_NEXT, null, "Pindah ke lagu berikutnya"))
        register(MediaKeyTool(media, "previous_track", "Lagu sebelumnya", KeyEvent.KEYCODE_MEDIA_PREVIOUS, null, "Kembali ke lagu sebelumnya"))
        register(SetVolumeTool(media))
        register(OpenUrlTool(bridge))
        register(SearchWebTool(bridge))
        register(BatteryTool(app))
        register(TimeTool())
        register(NetworkStatusTool(app))
        register(StorageTool())
        register(TorchTool(app, enable = true))
        register(TorchTool(app, enable = false))
    }
    val toolLog = ToolExecutionLog()
    val validator = ActionValidator(toolRegistry) { name -> name !in settings.current.disabledTools }
    val toolExecutor = DefaultToolExecutor(
        registry = toolRegistry,
        validator = validator,
        permissions = PermissionChecker { perms ->
            perms.filter { ContextCompat.checkSelfPermission(app, it) != PackageManager.PERMISSION_GRANTED }
        },
        log = toolLog,
    )
    val confirmations = ConfirmationBroker()

    val orchestrator = AIOrchestrator(
        router = router,
        prompts = PromptManager(),
        parser = AIOutputParser(),
        planner = TaskPlanner(validator),
        runner = TaskRunner(toolExecutor, confirmations),
        toolDefinitions = { toolRegistry.definitions { it.name !in settings.current.disabledTools } },
        promptBudgetChars = { kind -> if (kind == EngineKind.LOCAL) localEngine.maxPromptChars() else 48_000 },
        profile = { settings.current.profile },
    )

    // ---------- Memori & suara ----------
    val memory = ConversationMemory(
        dir = File(app.filesDir, "sessions"),
        enabled = { settings.current.memoryEnabled },
        legacyFile = File(app.filesDir, "conversation.json"),
    )
    val tts = TextToSpeechEngine(app)
}
