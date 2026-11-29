package id.nexsora.tools.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer

data class AppInfo(val label: String, val packageName: String)

sealed interface AppMatch {
    data class Found(val app: AppInfo) : AppMatch
    data class Ambiguous(val options: List<AppInfo>) : AppMatch
    data object NotFound : AppMatch
}

/** Logika pencocokan nama aplikasi (murni, bisa diuji tanpa Android). */
object AppMatcher {
    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z0-9]"), "")

    fun score(query: String, app: AppInfo): Int {
        val q = normalize(query)
        if (q.isEmpty()) return 0
        val label = normalize(app.label)
        val pkg = app.packageName.lowercase()
        return when {
            label == q -> 100
            label.startsWith(q) -> 85
            label.contains(q) -> 70
            q.length >= 4 && q.contains(label) && label.length >= 4 -> 60
            pkg.split('.').any { normalize(it) == q } -> 55
            q.length >= 4 && pkg.contains(q) -> 45
            else -> 0
        }
    }

    fun match(query: String, apps: List<AppInfo>): AppMatch {
        val scored = apps.map { it to score(query, it) }.filter { it.second > 0 }.sortedByDescending { it.second }
        if (scored.isEmpty()) return AppMatch.NotFound
        val best = scored.first().second
        val top = scored.filter { it.second == best }.map { it.first }.distinctBy { it.packageName }
        return when {
            top.size == 1 -> AppMatch.Found(top.first())
            // Beberapa aplikasi sama kuat: jangan menebak, minta pengguna memilih.
            else -> AppMatch.Ambiguous(top.take(5))
        }
    }
}

/** Daftar aplikasi yang punya launcher (sesuai <queries> di manifest, tanpa QUERY_ALL_PACKAGES). */
class AppCatalog(private val context: Context) {
    @Volatile private var cache: Pair<Long, List<AppInfo>>? = null

    suspend fun launchableApps(): List<AppInfo> = withContext(Dispatchers.IO) {
        cache?.let { (t, list) -> if (System.currentTimeMillis() - t < 60_000) return@withContext list }
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val infos = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
        }
        val list = infos.map { AppInfo(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
        cache = System.currentTimeMillis() to list
        list
    }

    suspend fun find(name: String): AppMatch = AppMatcher.match(name, launchableApps())

    fun launchIntent(packageName: String): Intent? = context.packageManager.getLaunchIntentForPackage(packageName)
}
