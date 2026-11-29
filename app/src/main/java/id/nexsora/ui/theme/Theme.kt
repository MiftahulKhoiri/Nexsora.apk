package id.nexsora.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object NxColors {
    val Background = Color(0xFF070B14)
    val Surface = Color(0xFF0E1524)
    val SurfaceHigh = Color(0xFF162035)
    val Cyan = Color(0xFF22D3EE)
    val Violet = Color(0xFFA78BFA)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Error = Color(0xFFF87171)
    val TextDim = Color(0xFF94A3B8)
}

private val scheme = darkColorScheme(
    primary = NxColors.Cyan,
    onPrimary = Color(0xFF00202A),
    secondary = NxColors.Violet,
    onSecondary = Color(0xFF1E1240),
    background = NxColors.Background,
    onBackground = Color(0xFFE2E8F0),
    surface = NxColors.Surface,
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = NxColors.SurfaceHigh,
    onSurfaceVariant = NxColors.TextDim,
    surfaceContainer = NxColors.Surface,
    surfaceContainerHigh = NxColors.SurfaceHigh,
    surfaceContainerHighest = Color(0xFF1C2842),
    error = NxColors.Error,
    outline = Color(0xFF334155),
)

@Composable
fun NexsoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}
