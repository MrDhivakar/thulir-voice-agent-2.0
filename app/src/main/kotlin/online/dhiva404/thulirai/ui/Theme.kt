package online.dhiva404.thulirai.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF07110E)
val Panel = Color(0xFF10201A)
val Sprout = Color(0xFFB6F36A)
val Jade = Color(0xFF5FD39B)
val Amber = Color(0xFFFFC66D)
val Mist = Color(0xFF93AEA2)

private val colors = darkColorScheme(
    primary = Sprout, onPrimary = Ink, secondary = Jade, onSecondary = Ink, tertiary = Amber,
    background = Ink, onBackground = Color(0xFFEAF5EF), surface = Ink, onSurface = Color(0xFFEAF5EF),
    surfaceVariant = Panel, onSurfaceVariant = Mist, surfaceContainer = Panel, surfaceContainerHighest = Panel,
    primaryContainer = Color(0xFF23421F), onPrimaryContainer = Sprout,
    secondaryContainer = Color(0xFF1B3A2C), onSecondaryContainer = Jade, outline = Color(0xFF35544A),
)

private val type = Typography(
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Light, letterSpacing = 4.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 11.sp, letterSpacing = 1.5.sp),
)

@Composable
fun ThulirTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, typography = type, content = content)
