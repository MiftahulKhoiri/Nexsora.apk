package id.nexsora.tools.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class PickType { IMAGE, VIDEO }

/** Diimplementasikan Activity yang mendaftarkan Android Photo Picker. */
fun interface MediaPickerHost {
    fun launchPicker(type: PickType)
}

/**
 * Jembatan antara tool (berjalan di coroutine) dan Activity di foreground.
 * Tool tidak menyimpan referensi Activity; bridge memegangnya hanya selama Activity hidup.
 */
class ActivityBridge(private val appContext: Context) {
    @Volatile private var activity: Activity? = null
    @Volatile private var picker: MediaPickerHost? = null
    private var pendingPick: CompletableDeferred<Uri?>? = null

    /** URI media terakhir yang dipilih pengguna lewat Photo Picker (hanya di memori). */
    @Volatile var lastPickedUri: Uri? = null
        private set

    fun attach(activity: Activity, picker: MediaPickerHost) {
        this.activity = activity
        this.picker = picker
    }

    fun detach(activity: Activity) {
        if (this.activity === activity) {
            this.activity = null
            this.picker = null
        }
    }

    val hasForegroundActivity: Boolean get() = activity != null

    /** Jalankan intent. Mengembalikan pesan error, atau null bila berhasil dikirim ke sistem. */
    suspend fun startActivity(intent: Intent): String? = withContext(Dispatchers.Main) {
        val a = activity
        try {
            if (a != null) a.startActivity(intent)
            else appContext.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: ActivityNotFoundException) {
            "Tidak ada aplikasi yang dapat menangani tindakan ini"
        } catch (e: SecurityException) {
            "Ditolak sistem: ${e.message ?: "SecurityException"}"
        }
    }

    /** Buka Photo Picker dan tunggu pilihan pengguna. Null = dibatalkan. */
    suspend fun pickMedia(type: PickType): Result<Uri?> {
        val host = picker ?: return Result.failure(IllegalStateException("Aplikasi tidak sedang terbuka di layar"))
        val deferred = CompletableDeferred<Uri?>()
        synchronized(this) {
            pendingPick?.cancel()
            pendingPick = deferred
        }
        withContext(Dispatchers.Main) { host.launchPicker(type) }
        val uri = deferred.await()
        if (uri != null) lastPickedUri = uri
        return Result.success(uri)
    }

    /** Dipanggil Activity saat Photo Picker mengembalikan hasil. */
    fun onMediaPicked(uri: Uri?) {
        val d = synchronized(this) { pendingPick.also { pendingPick = null } }
        d?.complete(uri)
    }
}
