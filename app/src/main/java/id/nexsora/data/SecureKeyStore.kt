package id.nexsora.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import id.nexsora.core.NxLog

interface SecretStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
    val isAvailable: Boolean
}

/**
 * API key disimpan terenkripsi (AES-256, kunci di Android Keystore). Bila Keystore perangkat
 * bermasalah, penyimpanan DITOLAK (tidak jatuh ke plaintext).
 */
class SecureKeyStore(context: Context) : SecretStore {
    private val prefs: SharedPreferences? = try {
        val master = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context,
            "nexsora_secrets",
            master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        NxLog.e("Secrets", "Penyimpanan terenkripsi tidak tersedia", e)
        null
    }

    override val isAvailable: Boolean get() = prefs != null

    override fun get(key: String): String? = prefs?.getString(key, null)

    override fun put(key: String, value: String?) {
        val p = prefs ?: throw IllegalStateException("Penyimpanan aman tidak tersedia di perangkat ini")
        if (value.isNullOrBlank()) p.edit().remove(key).apply() else p.edit().putString(key, value.trim()).apply()
    }

    companion object {
        fun onlineKey(providerId: String) = "api_key_$providerId"
    }
}
