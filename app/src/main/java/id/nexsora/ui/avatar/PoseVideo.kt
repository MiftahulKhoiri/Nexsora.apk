package id.nexsora.ui.avatar

import androidx.annotation.RawRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import id.nexsora.R
import kotlinx.coroutines.launch

/**
 * Pose karakter, masing-masing berupa klip loop mulus (res/raw/pose_*.mp4).
 * Klip saat ini dipotong dari satu video pengguna; nanti cukup ganti file klipnya.
 */
enum class CharacterPose(@RawRes val res: Int, val label: String) {
    IDLE(R.raw.pose_idle, "Diam"),
    LISTENING(R.raw.pose_listening, "Mendengar"),
    THINKING(R.raw.pose_thinking, "Berpikir"),
    EXPLAINING(R.raw.pose_explaining, "Menjelaskan"),
    SUCCESS(R.raw.pose_success, "Berhasil"),
}

private const val FADE_MS = 450

/**
 * Memutar klip [pose] dan berpindah antar-pose dengan crossfade. Klip baru disiapkan di lapisan
 * atas dengan alpha 0 dan baru dimunculkan setelah frame pertamanya tampil (tanpa kedipan hitam);
 * lapisan di bawahnya dilepas setelah crossfade selesai. Maksimal 3 lapisan (pergantian cepat).
 */
@Composable
fun PoseVideoStack(
    pose: CharacterPose,
    speed: Float,
    modifier: Modifier = Modifier,
    onError: () -> Unit = {},
) {
    val layers = remember { mutableStateListOf(pose) }
    val alphas = remember { mutableStateMapOf<CharacterPose, Animatable<Float, AnimationVector1D>>(pose to Animatable(1f)) }
    val scope = rememberCoroutineScope()

    fun finishFade(top: CharacterPose) {
        scope.launch {
            alphas[top]?.animateTo(1f, tween(FADE_MS))
            if (layers.lastOrNull() == top) {
                layers.removeAll { it != top }
                alphas.keys.retainAll(setOf(top))
            }
        }
    }

    LaunchedEffect(pose) {
        if (layers.lastOrNull() == pose) return@LaunchedEffect
        if (pose in layers) {
            // Masih ada di bawah (pergantian cepat bolak-balik): naikkan lagi tanpa memutar ulang.
            layers.remove(pose)
            layers.add(pose)
            finishFade(pose)
        } else {
            alphas[pose] = Animatable(0f)
            layers.add(pose)
            while (layers.size > 3) alphas.remove(layers.removeAt(0))
        }
    }

    Box(modifier) {
        for (clip in layers) {
            key(clip) {
                val alpha = alphas[clip]
                AvatarVideo(
                    speed = speed,
                    modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha?.value ?: 1f },
                    rawRes = clip.res,
                    centerCrop = true,
                    onError = onError,
                    onFirstFrame = { if (layers.lastOrNull() == clip) finishFade(clip) },
                )
            }
        }
    }
}
