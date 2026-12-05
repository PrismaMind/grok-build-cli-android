package ai.grokbuild.phone.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF09070A)
val Surface = Color(0xFF161218)
val Card = Color(0xFF1E1A22)
val Accent = Color(0xFFF4C38B)
val AccentDim = Color(0xFF8A6A45)
val TextPri = Color(0xFFF5F0EA)
val TextSec = Color(0xFFB9AFA4)
val ToolBg = Color(0xFF13202A)
val UserBg = Color(0xFF2A2430)
val Danger = Color(0xFFE26D6D)
val Ok = Color(0xFF7DCEA0)

private val Scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Bg,
    background = Bg,
    onBackground = TextPri,
    surface = Surface,
    onSurface = TextPri,
    secondary = AccentDim,
    error = Danger,
)

@Composable
fun GrokTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
