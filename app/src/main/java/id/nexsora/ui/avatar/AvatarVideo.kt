package id.nexsora.ui.avatar

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.annotation.RawRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import id.nexsora.R
import id.nexsora.core.NxLog

/**
 * Video berulang tanpa audio dari res/raw (avatar atau latar karakter).
 * Memakai MediaPlayer + TextureView bawaan Android (tanpa library tambahan). TextureView dipakai
 * (bukan SurfaceView) agar bisa dipotong bulat/bersudut & ditimpa UI oleh Compose.
 * Diputar hanya saat aplikasi tampil; dilepas saat composable hilang.
 *
 * @param rawRes video yang diputar (sudah dibuat loop mulus).
 * @param centerCrop true = isi seluruh area tanpa gepeng (bagian tepi terpotong).
 * @param speed kecepatan putar (mis. lebih cepat saat AI berpikir).
 * @param onError dipanggil bila video tidak bisa diputar → pemanggil kembali ke gambar diam.
 */
@Composable
fun AvatarVideo(
    speed: Float,
    modifier: Modifier = Modifier,
    @RawRes rawRes: Int = R.raw.nexsora_avatar_loop,
    centerCrop: Boolean = false,
    onError: () -> Unit = {},
    /** Dipanggil saat frame pertama benar-benar tampil (untuk crossfade tanpa kedipan hitam). */
    onFirstFrame: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnError by rememberUpdatedState(onError)
    val currentOnFirstFrame by rememberUpdatedState(onFirstFrame)
    val holder = remember(rawRes) {
        LoopVideoHolder(ctx.applicationContext, rawRes, centerCrop, { currentOnError() }, { currentOnFirstFrame() })
    }

    LaunchedEffect(holder, speed) { holder.setSpeed(speed) }

    DisposableEffect(lifecycle, holder) {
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
        factory = { TextureView(it).apply { holder.attach(this) } },
        modifier = modifier,
    )
}

private class LoopVideoHolder(
    private val context: Context,
    @RawRes private val rawRes: Int,
    private val centerCrop: Boolean,
    private val onError: () -> Unit,
    private val onFirstFrame: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private var view: TextureView? = null
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var visible = false
    private var speed = 1f
    private var videoW = 0
    private var videoH = 0

    fun attach(v: TextureView) {
        view = v
        v.surfaceTextureListener = this
    }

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
        }.onFailure { NxLog.w("LoopVideo", "Gagal mengatur pemutar", it) }
    }

    /** TextureView merentang video ke ukuran view; matriks ini mengubahnya jadi center-crop. */
    private fun applyTransform() {
        val v = view ?: return
        val vw = v.width.toFloat()
        val vh = v.height.toFloat()
        if (!centerCrop || vw <= 0f || vh <= 0f || videoW <= 0 || videoH <= 0) {
            v.setTransform(null)
            return
        }
        val scale = maxOf(vw / videoW, vh / videoH)
        val sx = videoW * scale / vw
        val sy = videoH * scale / vh
        v.setTransform(Matrix().apply { setScale(sx, sy, vw / 2f, vh / 2f) })
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        releasePlayer()
        val s = Surface(st)
        surface = s
        try {
            val mp = MediaPlayer()
            player = mp
            context.resources.openRawResourceFd(rawRes).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setSurface(s)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoW = w
                videoH = h
                applyTransform()
            }
            mp.setOnPreparedListener {
                prepared = true
                videoW = it.videoWidth
                videoH = it.videoHeight
                applyTransform()
                apply()
            }
            mp.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) onFirstFrame()
                false
            }
            mp.setOnErrorListener { _, what, extra ->
                NxLog.w("LoopVideo", "MediaPlayer error what=$what extra=$extra")
                releasePlayer()
                onError()
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            NxLog.e("LoopVideo", "Video tidak bisa diputar", e)
            releasePlayer()
            onError()
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = applyTransform()

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        releasePlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    fun release() {
        releasePlayer()
        view = null
    }

    private fun releasePlayer() {
        prepared = false
        player?.let { runCatching { it.reset(); it.release() } }
        player = null
        surface?.release()
        surface = null
    }
}
