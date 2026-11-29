package id.nexsora.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.nexsora.BuildConfig
import id.nexsora.data.update.ApkInstaller
import id.nexsora.data.update.AppRelease
import id.nexsora.data.update.InstallEvent
import id.nexsora.data.update.UpdateChecker
import id.nexsora.ui.theme.NxColors
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Pengaturan → Pembaruan aplikasi: cek rilis GitHub, unduh (cek ukuran & SHA-256), pasang. */
@Composable
fun UpdateSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val available by UpdateChecker.available.collectAsState()
    val installEvent by ApkInstaller.events.collectAsState()
    var latest by remember { mutableStateOf<AppRelease?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(-1f) }

    fun checkNow() {
        busy = true
        message = null
        scope.launch {
            runCatching { UpdateChecker.check(force = true) }
                .onSuccess { r ->
                    if (r == null) {
                        latest = runCatching { UpdateChecker.latest() }.getOrNull()
                        message = "Sudah versi terbaru."
                    }
                }
                .onFailure { message = it.message ?: "Gagal memeriksa pembaruan" }
            busy = false
        }
    }

    LaunchedEffect(Unit) { if (available == null) runCatching { UpdateChecker.check() } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Terpasang: ${BuildConfig.VERSION_NAME} (build ${UpdateChecker.installedBuild})" +
                if (BuildConfig.DEBUG) " — build debug lokal" else "",
            fontSize = 13.sp,
        )
        val rel = available
        if (rel != null) {
            Text("Tersedia: ${rel.title}", color = NxColors.Success, fontSize = 13.sp)
            Text(
                "Ukuran ${"%.1f".format(Locale.US, rel.sizeBytes / 1_048_576.0)} MB" +
                    (rel.commit?.let { " · commit ${it.take(7)}" } ?: ""),
                fontSize = 12.sp, color = NxColors.TextDim,
            )
        } else {
            latest?.let { Text("Rilis terbaru di GitHub: ${it.title}", fontSize = 12.sp, color = NxColors.TextDim) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy, onClick = { checkNow() }) { Text("Periksa pembaruan") }
            if (rel != null) {
                Button(enabled = !busy, onClick = {
                    if (!ApkInstaller.canInstall(ctx)) {
                        message = "Izinkan NEXSORA memasang aplikasi, lalu tekan lagi \"Unduh & pasang\"."
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    } else {
                        busy = true
                        message = null
                        progress = 0f
                        ApkInstaller.reset()
                        scope.launch {
                            val apk = File(ctx.cacheDir, "update/Nexsora.apk")
                            runCatching {
                                UpdateChecker.updater().download(rel, apk) { done, total ->
                                    progress = if (total > 0) done.toFloat() / total else -1f
                                }
                                ApkInstaller.install(ctx, apk)
                            }.onFailure { message = it.message ?: "Pembaruan gagal" }
                            progress = -1f
                            busy = false
                        }
                    }
                }) { Text("Unduh & pasang") }
            }
        }

        if (busy && progress >= 0f) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text("Mengunduh ${(progress * 100).toInt()}%", fontSize = 12.sp, color = NxColors.TextDim)
        }
        when (val e = installEvent) {
            InstallEvent.WaitingUser -> Text("Konfirmasi \"Perbarui\" di dialog Android.", fontSize = 12.sp, color = NxColors.Warning)
            InstallEvent.Success -> Text("Pembaruan terpasang.", fontSize = 12.sp, color = NxColors.Success)
            is InstallEvent.Failed -> Text(e.message, fontSize = 12.sp, color = NxColors.Error)
            InstallEvent.None -> Unit
        }
        message?.let { Text(it, fontSize = 12.sp, color = if (it.startsWith("Sudah")) NxColors.Success else NxColors.Warning) }
        Text(
            "APK diambil dari GitHub Releases proyek ini. Android hanya menerima pembaruan bila tanda tangannya sama dengan aplikasi terpasang.",
            fontSize = 11.sp, color = NxColors.TextDim,
        )
    }
}
