package id.nexsora.ui.avatar

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import id.nexsora.R

/**
 * Latar layar penuh berisi karakter NEXSORA seluruh badan. Bila video aktif, karakter berganti
 * POSE mengikuti status AI (diam, mendengar, berpikir, menjelaskan, berhasil) dengan crossfade;
 * bila dimatikan/gagal, tampil gambar diam. Ditambah gradasi gelap agar UI tetap terbaca.
 *
 * @param immersive true = chat ringkas di bawah, sehingga bagian tengah dibiarkan lebih terang.
 */
@Composable
fun CharacterBackground(
    pose: CharacterPose,
    video: Boolean,
    immersive: Boolean,
    modifier: Modifier = Modifier,
) {
    var failed by remember { mutableStateOf(false) }
    val midDark by animateFloatAsState(if (immersive) 0.05f else 0.40f, tween(450), label = "midDark")

    Box(modifier.fillMaxSize()) {
        if (video && !failed) {
            PoseVideoStack(
                pose = pose,
                // Pose sudah menunjukkan status; kecepatan normal agar gerakan tetap alami.
                speed = 1f,
                modifier = Modifier.fillMaxSize(),
                onError = { failed = true },
            )
        } else {
            Image(
                painter = painterResource(R.drawable.nexsora_background),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.55f),
                    0.16f to Color.Black.copy(alpha = 0.10f),
                    0.45f to Color.Black.copy(alpha = midDark),
                    1f to Color.Black.copy(alpha = 0.88f),
                )
            )
        )
    }
}
