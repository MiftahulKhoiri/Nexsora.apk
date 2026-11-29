package id.nexsora.data

import android.content.Context
import android.content.SharedPreferences
import id.nexsora.ai.EngineKind
import id.nexsora.ai.router.AIMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Pengaturan non-rahasia (SharedPreferences). API key disimpan terpisah di [SecureKeyStore]. */
class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("nexsora_settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings

    val current: AppSettings get() = _settings.value

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        save(next)
        _settings.value = next
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            mode = enumOr(prefs.getString("mode", null), d.mode),
            manualEngine = enumOr(prefs.getString("manual_engine", null), d.manualEngine),
            allowOnlineFallback = prefs.getBoolean("allow_online_fallback", d.allowOnlineFallback),
            ruleFallback = prefs.getBoolean("rule_fallback", d.ruleFallback),
            local = LocalModelSettings(
                enabled = prefs.getBoolean("local_enabled", d.local.enabled),
                endpoint = prefs.getString("local_endpoint", null) ?: d.local.endpoint,
                modelName = prefs.getString("local_model", null) ?: d.local.modelName,
                contextTokens = prefs.getInt("local_ctx", d.local.contextTokens),
                temperature = prefs.getFloat("local_temp", d.local.temperature),
                maxTokens = prefs.getInt("local_max_tokens", d.local.maxTokens),
                timeoutSec = prefs.getInt("local_timeout", d.local.timeoutSec),
                disableThinking = prefs.getBoolean("local_no_think", d.local.disableThinking),
                autoUnloadMinutes = prefs.getInt("local_auto_unload", d.local.autoUnloadMinutes),
            ),
            online = OnlineSettings(
                enabled = prefs.getBoolean("online_enabled", d.online.enabled),
                consent = prefs.getBoolean("online_consent", d.online.consent),
                providerId = prefs.getString("online_provider", null) ?: d.online.providerId,
                endpoint = prefs.getString("online_endpoint", null) ?: d.online.endpoint,
                model = prefs.getString("online_model", null) ?: d.online.model,
                temperature = prefs.getFloat("online_temp", d.online.temperature),
                maxTokens = prefs.getInt("online_max_tokens", d.online.maxTokens),
                timeoutSec = prefs.getInt("online_timeout", d.online.timeoutSec),
            ),
            disabledTools = prefs.getStringSet("disabled_tools", null)?.toSet() ?: d.disabledTools,
            memoryEnabled = prefs.getBoolean("memory_enabled", d.memoryEnabled),
            ttsEnabled = prefs.getBoolean("tts_enabled", d.ttsEnabled),
            speechLanguage = prefs.getString("speech_lang", null) ?: d.speechLanguage,
            profile = UserProfile(
                name = prefs.getString("profile_name", null) ?: d.profile.name,
                callName = prefs.getString("profile_call", null) ?: d.profile.callName,
                about = prefs.getString("profile_about", null) ?: d.profile.about,
                shareWithOnline = prefs.getBoolean("profile_share_online", d.profile.shareWithOnline),
            ),
            avatarEnabled = prefs.getBoolean("avatar_enabled", d.avatarEnabled),
            avatarVideo = prefs.getBoolean("avatar_video", d.avatarVideo),
            chatBackground = prefs.getBoolean("chat_bg", d.chatBackground),
            chatBackgroundVideo = prefs.getBoolean("chat_bg_video", d.chatBackgroundVideo),
            chatLayout = enumOr(prefs.getString("chat_layout", null), d.chatLayout),
        )
    }

    private fun save(s: AppSettings) {
        prefs.edit()
            .putString("mode", s.mode.name)
            .putString("manual_engine", s.manualEngine.name)
            .putBoolean("allow_online_fallback", s.allowOnlineFallback)
            .putBoolean("rule_fallback", s.ruleFallback)
            .putBoolean("local_enabled", s.local.enabled)
            .putString("local_endpoint", s.local.endpoint)
            .putString("local_model", s.local.modelName)
            .putInt("local_ctx", s.local.contextTokens)
            .putFloat("local_temp", s.local.temperature)
            .putInt("local_max_tokens", s.local.maxTokens)
            .putInt("local_timeout", s.local.timeoutSec)
            .putBoolean("local_no_think", s.local.disableThinking)
            .putInt("local_auto_unload", s.local.autoUnloadMinutes)
            .putBoolean("online_enabled", s.online.enabled)
            .putBoolean("online_consent", s.online.consent)
            .putString("online_provider", s.online.providerId)
            .putString("online_endpoint", s.online.endpoint)
            .putString("online_model", s.online.model)
            .putFloat("online_temp", s.online.temperature)
            .putInt("online_max_tokens", s.online.maxTokens)
            .putInt("online_timeout", s.online.timeoutSec)
            .putStringSet("disabled_tools", s.disabledTools)
            .putBoolean("memory_enabled", s.memoryEnabled)
            .putBoolean("tts_enabled", s.ttsEnabled)
            .putString("speech_lang", s.speechLanguage)
            .putString("profile_name", s.profile.name)
            .putString("profile_call", s.profile.callName)
            .putString("profile_about", s.profile.about)
            .putBoolean("profile_share_online", s.profile.shareWithOnline)
            .putBoolean("avatar_enabled", s.avatarEnabled)
            .putBoolean("avatar_video", s.avatarVideo)
            .putBoolean("chat_bg", s.chatBackground)
            .putBoolean("chat_bg_video", s.chatBackgroundVideo)
            .putString("chat_layout", s.chatLayout.name)
            .apply()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
