package id.nexsora.ui.avatar

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import id.nexsora.R
import id.nexsora.core.NxLog

/**
 * Video avatar berulang (res/raw/nexsora_avatar_loop.mp4, loop ping-pong 10 detik, tanpa audio).
 * Memakai MediaPlayer + TextureView bawaan Android (tanpa library tambahan). TextureView dipakai
 * (bukan SurfaceView) agar bisa dipotong bulat/bersudut oleh Compose.
 * Diputar hanya saat aplikasi tampil; dilepas saat composable hilang.
 *
 * @param speed kecepatan putar (mis. lebih cepat saat AI berpikir).
 * @param onError dipanggil bila video tidak bisa diputar → pemanggil kembali ke gambar diam.
 */
@Composable
fun AvatarVideo(speed: Float, modifier: Modifier = Modifier, onError: () -> Unit = {}) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val holder = remember { AvatarVideoHolder(ctx.applicationContext, onError) }

    LaunchedEffect(speed) { holder.setSpeed(speed) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> holder.setVisible(true)
                Lifecycle.Event.ON_STOP -> holder.setVisible(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        holder.setVisible(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        onDispose {
            lifecycle.removeObserver(observer)
            holder.release()
        }
    }

    AndroidView(
        factory = { TextureView(it).apply { surfaceTextureListener = holder } },
        modifier = modifier,
    )
}

private class AvatarVideoHolder(
    private val context: Context,
    private val onError: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var visible = false
    private var speed = 1f

    fun setVisible(v: Boolean) {
        visible = v
        apply()
    }

    fun setSpeed(s: Float) {
        speed = s.coerceIn(0.5f, 2f)
        apply()
    }

    /** Sinkronkan status pemutar dengan [visible] & [speed]. */
    private fun apply() {
        val mp = player ?: return
        if (!prepared) return
        runCatching {
            if (visible) {
                if (!mp.isPlaying) mp.start()
                // setPlaybackParams saat dijeda akan memulai pemutaran, jadi hanya saat tampil.
                mp.playbackParams = mp.playbackParams.setSpeed(speed)
            } else if (mp.isPlaying) {
                mp.pause()
            }
        }.onFailure { NxLog.w("AvatarVideo", "Gagal mengatur pemutar", it) }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        releasePlayer()
        val s = Surface(st)
        surface = s
        try {
            val mp = MediaPlayer()
            player = mp
            context.resources.openRawResourceFd(R.raw.nexsora_avatar_loop).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setSurface(s)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnPreparedListener {
                prepared = true
                apply()
            }
            mp.setOnErrorListener { _, what, extra ->
                NxLog.w("AvatarVideo", "MediaPlayer error what=$what extra=$extra")
                releasePlayer()
                onError()
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            NxLog.e("AvatarVideo", "Video avatar tidak bisa diputar", e)
            releasePlayer()
            onError()
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        releasePlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    fun release() = releasePlayer()

    private fun releasePlayer() {
        prepared = false
        player?.let { runCatching { it.reset(); it.release() } }
        player = null
        surface?.release()
        surface = null
    }
}
