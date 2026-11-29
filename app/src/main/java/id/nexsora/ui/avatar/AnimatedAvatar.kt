package id.nexsora.ui.avatar

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import id.nexsora.R
import id.nexsora.ui.theme.NxColors

/** Suasana avatar, diturunkan dari status AI. */
enum class AvatarMood { IDLE, THINKING, WORKING, SPEAKING, SUCCESS, ERROR }

private data class MoodStyle(
    val ring: Color,
    val ringPeriodMs: Int,
    val breathePeriodMs: Int,
    val breatheAmount: Float,
    val pulsePeriodMs: Int,
)

private fun styleOf(mood: AvatarMood) = when (mood) {
    AvatarMood.IDLE -> MoodStyle(NxColors.Cyan, 7000, 3400, 0.025f, 3400)
    AvatarMood.THINKING -> MoodStyle(NxColors.Violet, 1300, 1800, 0.02f, 900)
    AvatarMood.WORKING -> MoodStyle(NxColors.Warning, 1600, 2000, 0.02f, 1100)
    AvatarMood.SPEAKING -> MoodStyle(NxColors.Cyan, 2400, 260, 0.03f, 260)
    AvatarMood.SUCCESS -> MoodStyle(NxColors.Success, 4000, 3000, 0.025f, 1600)
    AvatarMood.ERROR -> MoodStyle(NxColors.Error, 4000, 3000, 0.02f, 1600)
}

/**
 * Avatar NEXSORA yang "hidup": bernapas, melayang, cincin cahaya yang berputar & berdenyut
 * sesuai status AI, kilau hologram, dan efek paralaks 3D mengikuti kemiringan HP
 * (akselerometer, tanpa izin). Ini animasi 2.5D dari satu gambar, bukan model Live2D ber-rig.
 *
 * @param full true = gambar utuh (kartu bersudut), false = potret wajah dalam lingkaran.
 */
@Composable
fun AnimatedAvatar(
    mood: AvatarMood,
    size: Dp,
    modifier: Modifier = Modifier,
    full: Boolean = false,
    tilt: Boolean = true,
) {
    val style = styleOf(mood)
    val ringColor by animateColorAsState(style.ring, tween(600), label = "ringColor")
    val tiltState = rememberDeviceTilt(enabled = tilt)
    val tiltX by animateFloatAsState(tiltState.value.x, tween(120), label = "tiltX")
    val tiltY by animateFloatAsState(tiltState.value.y, tween(120), label = "tiltY")
    val density = LocalDensity.current

    // Transisi dibuat ulang per suasana agar kecepatan animasi ikut berubah.
    key(mood) {
        val t = rememberInfiniteTransition(label = "avatar")
        val breathe by t.animateFloat(
            1f, 1f + style.breatheAmount,
            infiniteRepeatable(tween(style.breathePeriodMs, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe",
        )
        val float by t.animateFloat(
            -1f, 1f, infiniteRepeatable(tween(4200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "float",
        )
        val ringAngle by t.animateFloat(
            0f, 360f, infiniteRepeatable(tween(style.ringPeriodMs, easing = LinearEasing)), label = "ring",
        )
        val pulse by t.animateFloat(
            0.35f, 1f, infiniteRepeatable(tween(style.pulsePeriodMs, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse",
        )
        val sheen by t.animateFloat(
            -1f, 2f, infiniteRepeatable(tween(5200, easing = LinearEasing)), label = "sheen",
        )

        val shapeCorner = if (full) size * 0.18f else size / 2
        val shape = if (full) RoundedCornerShape(shapeCorner) else CircleShape
        val ringWidth = if (full) 3.dp else 2.dp

        Box(
            modifier
                .size(size)
                .graphicsLayer {
                    scaleX = breathe
                    scaleY = breathe
                    translationY = float * with(density) { (if (full) 6.dp else 1.5.dp).toPx() }
                    rotationY = tiltX * (if (full) 12f else 8f)
                    rotationX = -tiltY * (if (full) 10f else 6f)
                    cameraDistance = 14f * density.density
                }
                .drawBehind {
                    // Cahaya lembut di belakang + cincin gradien yang berputar.
                    val glowR = this.size.minDimension * 0.62f
                    drawCircle(
                        Brush.radialGradient(listOf(ringColor.copy(alpha = 0.35f * pulse), Color.Transparent), center, glowR),
                        radius = glowR,
                    )
                    val strokePx = ringWidth.toPx()
                    rotate(ringAngle) {
                        val brush = Brush.sweepGradient(
                            listOf(Color.Transparent, ringColor.copy(alpha = 0.3f + 0.7f * pulse), NxColors.Violet, Color.Transparent),
                            center,
                        )
                        if (full) {
                            val r = shapeCorner.toPx()
                            drawRoundRect(brush, cornerRadius = CornerRadius(r, r), style = Stroke(strokePx))
                        } else {
                            drawCircle(brush, radius = this.size.minDimension / 2 - strokePx / 2, style = Stroke(strokePx))
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(if (full) R.drawable.nexsora_avatar else R.drawable.nexsora_avatar_face),
                contentDescription = "Avatar NEXSORA",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(ringWidth + 1.dp)
                    .clip(shape)
                    .drawWithContent {
                        drawContent()
                        // Kilau hologram yang menyapu diagonal.
                        val w = this.size.width
                        val x = sheen * w
                        drawRect(
                            Brush.linearGradient(
                                listOf(Color.Transparent, Color.White.copy(alpha = if (full) 0.10f else 0.07f), Color.Transparent),
                                start = Offset(x - w * 0.3f, 0f), end = Offset(x + w * 0.3f, this.size.height),
                            )
                        )
                    },
            )
        }
    }
}

/**
 * Kemiringan HP dari akselerometer (-1..1 per sumbu), sudah dihaluskan. Netral = HP dipegang
 * agak tegak seperti saat membaca. Tidak butuh izin; listener dilepas saat avatar tidak tampil.
 */
@Composable
private fun rememberDeviceTilt(enabled: Boolean): State<Offset> {
    val ctx = LocalContext.current
    val tilt = remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(enabled) {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val sensor = if (enabled) sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val tx = (-e.values[0] / 6f).coerceIn(-1f, 1f)
                val ty = ((e.values[1] - 6.5f) / 6f).coerceIn(-1f, 1f)
                val cur = tilt.value
                tilt.value = Offset(cur.x * 0.85f + tx * 0.15f, cur.y * 0.85f + ty * 0.15f)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (sensor != null) sm?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose {
            if (sensor != null) sm?.unregisterListener(listener)
            tilt.value = Offset.Zero
        }
    }
    return tilt
}
