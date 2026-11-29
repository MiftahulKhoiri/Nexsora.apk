package id.nexsora.data.update

import id.nexsora.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Pemeriksa pembaruan: dipanggil saat aplikasi dibuka (dibatasi tiap 30 menit) dan manual dari
 * Pengaturan. Bila ada build lebih baru di GitHub Releases → [available] terisi (banner di chat).
 */
object UpdateChecker {
    private const val MIN_INTERVAL_MS = 30 * 60 * 1000L

    private val _available = MutableStateFlow<AppRelease?>(null)
    /** Rilis yang lebih baru dari APK terpasang, atau null. */
    val available: StateFlow<AppRelease?> = _available.asStateFlow()

    private val updater = AppUpdater()
    private val mutex = Mutex()
    private var lastCheck = 0L

    /** Versi terpasang = nomor build CI (versionCode). Build lokal bernilai 1. */
    val installedBuild: Int get() = BuildConfig.VERSION_CODE

    /**
     * Periksa GitHub. Tanpa [force]: dibatasi 30 menit dan gagal jaringan diabaikan diam-diam.
     * Dengan [force]: error dilempar sebagai [UpdateException] agar bisa ditampilkan.
     */
    suspend fun check(force: Boolean = false): AppRelease? = mutex.withLock {
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < MIN_INTERVAL_MS) return@withLock _available.value
        lastCheck = now
        val r = if (force) updater.latest() else runCatching { updater.latest() }.getOrNull() ?: return@withLock _available.value
        _available.value = if (r.build > installedBuild) r else null
        _available.value
    }

    /** Rilis terbaru apa adanya (juga bila sama dengan yang terpasang). */
    suspend fun latest(): AppRelease = updater.latest()

    fun updater(): AppUpdater = updater
}
