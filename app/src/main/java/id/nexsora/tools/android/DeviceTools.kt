package id.nexsora.tools.android

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import id.nexsora.tools.ParamType
import id.nexsora.tools.Tool
import id.nexsora.tools.ToolAction
import id.nexsora.tools.ToolCategory
import id.nexsora.tools.ToolDefinition
import id.nexsora.tools.ToolParameter
import id.nexsora.tools.ToolResult
import id.nexsora.tools.ToolRiskLevel
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------- Galeri ----------

class OpenGalleryTool(private val bridge: ActivityBridge) : Tool {
    override val definition = ToolDefinition("open_gallery", "Membuka aplikasi galeri foto", ToolCategory.GALLERY)

    override suspend fun execute(action: ToolAction): ToolResult {
        val selector = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
        if (bridge.startActivity(selector) == null) return ToolResult.ok(definition.name, "Galeri dibuka")
        val view = Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        return bridge.startActivity(view)?.let { ToolResult.fail(definition.name, "Aplikasi galeri tidak ditemukan") }
            ?: ToolResult.ok(definition.name, "Galeri dibuka")
    }
}

class PickPhotoTool(private val bridge: ActivityBridge) : Tool {
    override val definition = ToolDefinition(
        name = "pick_photo",
        description = "Membuka Android Photo Picker agar pengguna memilih satu foto/video. Tidak membaca seluruh galeri",
        category = ToolCategory.GALLERY,
        parameters = listOf(ToolParameter("media_type", ParamType.STRING, "Jenis media", allowed = listOf("image", "video"))),
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val type = if (action.string("media_type") == "video") PickType.VIDEO else PickType.IMAGE
        val result = bridge.pickMedia(type)
        val err = result.exceptionOrNull()
        if (err != null) return ToolResult.fail(definition.name, err.message ?: "Photo Picker tidak bisa dibuka")
        val uri = result.getOrNull() ?: return ToolResult.fail(definition.name, "Pengguna membatalkan pemilihan")
        return ToolResult.ok(definition.name, "1 ${if (type == PickType.VIDEO) "video" else "foto"} dipilih", mapOf("uri" to uri.toString()))
    }
}

class GetSelectedPhotoTool(private val bridge: ActivityBridge) : Tool {
    override val definition = ToolDefinition("get_selected_photo", "Mengambil URI foto/video terakhir yang dipilih pengguna", ToolCategory.GALLERY)

    override suspend fun execute(action: ToolAction): ToolResult =
        bridge.lastPickedUri?.let { ToolResult.ok(definition.name, "Media terakhir yang dipilih tersedia", mapOf("uri" to it.toString())) }
            ?: ToolResult.fail(definition.name, "Belum ada foto yang dipilih")
}

class OpenCameraTool(private val bridge: ActivityBridge) : Tool {
    override val definition = ToolDefinition("open_camera", "Membuka aplikasi kamera", ToolCategory.GALLERY)

    override suspend fun execute(action: ToolAction): ToolResult =
        bridge.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))?.let {
            ToolResult.fail(definition.name, "Aplikasi kamera tidak ditemukan")
        } ?: ToolResult.ok(definition.name, "Kamera dibuka")
}

// ---------- Browser ----------

class OpenUrlTool(private val bridge: ActivityBridge) : Tool {
    override val definition = ToolDefinition(
        name = "open_url",
        description = "Membuka alamat web di browser",
        category = ToolCategory.BROWSER,
        parameters = listOf(
            ToolParameter("url", ParamType.STRING, "Alamat web yang DISEBUT pengguna", required = true, grounded = true),
        ),
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val raw = action.string("url")!!
        val withScheme = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(raw)) raw else "https://$raw"
        val uri = Uri.parse(withScheme)
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) {
            return ToolResult.fail(definition.name, "Hanya alamat http/https yang diizinkan")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        return bridge.startActivity(intent)?.let { ToolResult.fail(definition.name, it) }
            ?: ToolResult.ok(definition.name, "Membuka ${uri.host}", mapOf("url" to uri.toString()))
    }
}

class SearchWebTool(private val bridge: ActivityBridge) : Tool {
    override val definition = ToolDefinition(
        name = "search_web",
        description = "Mencari di web lewat aplikasi pencarian/browser",
        category = ToolCategory.BROWSER,
        parameters = listOf(ToolParameter("query", ParamType.STRING, "Kata kunci pencarian", required = true)),
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val q = action.string("query")!!
        if (bridge.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)) == null) {
            return ToolResult.ok(definition.name, "Mencari \"$q\"")
        }
        val url = Uri.parse("https://www.google.com/search").buildUpon().appendQueryParameter("q", q).build()
        return bridge.startActivity(Intent(Intent.ACTION_VIEW, url))?.let { ToolResult.fail(definition.name, it) }
            ?: ToolResult.ok(definition.name, "Mencari \"$q\" di browser")
    }
}

// ---------- Sistem ----------

class BatteryTool(private val context: Context) : Tool {
    override val definition = ToolDefinition("get_battery", "Membaca level & status pengisian baterai", ToolCategory.SYSTEM)

    override suspend fun execute(action: ToolAction): ToolResult {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level <= 0) return ToolResult.fail(definition.name, "Level baterai tidak tersedia")
        val charging = bm.isCharging
        return ToolResult.ok(
            definition.name, "Baterai $level%${if (charging) ", sedang diisi" else ""}",
            mapOf("level" to level.toString(), "charging" to charging.toString()),
        )
    }
}

class TimeTool : Tool {
    override val definition = ToolDefinition("get_time", "Membaca tanggal & jam perangkat", ToolCategory.SYSTEM)

    override suspend fun execute(action: ToolAction): ToolResult {
        val now = LocalDateTime.now()
        val text = now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, HH:mm", Locale("id", "ID")))
        return ToolResult.ok(definition.name, text, mapOf("iso" to now.toString()))
    }
}

class NetworkStatusTool(private val context: Context) : Tool {
    override val definition = ToolDefinition("get_network_status", "Memeriksa koneksi jaringan perangkat", ToolCategory.SYSTEM)

    override suspend fun execute(action: ToolAction): ToolResult {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            ?: return ToolResult.ok(definition.name, "Tidak terhubung ke jaringan", mapOf("connected" to "false"))
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "data seluler"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "jaringan lain"
        }
        val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        return ToolResult.ok(
            definition.name, "Terhubung lewat $type${if (internet) ", internet tersedia" else ", internet belum terverifikasi"}",
            mapOf("connected" to "true", "type" to type, "internet" to internet.toString()),
        )
    }
}

class StorageTool : Tool {
    override val definition = ToolDefinition("get_storage", "Membaca sisa ruang penyimpanan internal", ToolCategory.SYSTEM)

    override suspend fun execute(action: ToolAction): ToolResult {
        val st = StatFs(Environment.getDataDirectory().path)
        val gb = 1024.0 * 1024 * 1024
        val free = st.availableBytes / gb
        val total = st.totalBytes / gb
        return ToolResult.ok(definition.name, "Sisa %.1f GB dari %.1f GB".format(Locale.US, free, total),
            mapOf("free_gb" to "%.2f".format(Locale.US, free), "total_gb" to "%.2f".format(Locale.US, total)))
    }
}

class TorchTool(private val context: Context, private val enable: Boolean) : Tool {
    override val definition = ToolDefinition(
        if (enable) "enable_torch" else "disable_torch",
        if (enable) "Menyalakan senter (lampu flash)" else "Mematikan senter",
        ToolCategory.SYSTEM,
        risk = ToolRiskLevel.MEDIUM,
    )

    override suspend fun execute(action: ToolAction): ToolResult {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ToolResult.fail(definition.name, "Perangkat tidak memiliki lampu flash")
        return try {
            cm.setTorchMode(id, enable)
            ToolResult.ok(definition.name, if (enable) "Senter dinyalakan" else "Senter dimatikan")
        } catch (e: android.hardware.camera2.CameraAccessException) {
            ToolResult.fail(definition.name, "Kamera sedang dipakai aplikasi lain")
        }
    }
}
