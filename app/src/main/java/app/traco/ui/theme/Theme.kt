package app.traco.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.traco.settings.ThemeMode

/** Índigo-cobalto oficial da marca Traço (extraído do ícone oficial #1C1D20 + #5B7CFF). */
val Accent = Color(0xFF4A6CF7)

private val Light = lightColorScheme(
    primary = Color(0xFF4361EE),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E6FF),
    onPrimaryContainer = Color(0xFF14215C),
    background = Color(0xFFF4F5F8),
    onBackground = Color(0xFF181A20),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF181A20),
    surfaceVariant = Color(0xFFECEEF4),
    onSurfaceVariant = Color(0xFF5C6373),
    outline = Color(0xFFCFD4E0),
    outlineVariant = Color(0xFFE2E6F0),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF5B7CFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF253159),
    onPrimaryContainer = Color(0xFFE0E7FF),
    background = Color(0xFF111318),
    onBackground = Color(0xFFEDEEF3),
    surface = Color(0xFF1A1C23),
    onSurface = Color(0xFFEDEEF3),
    surfaceVariant = Color(0xFF232630),
    onSurfaceVariant = Color(0xFF989FAD),
    outline = Color(0xFF343846),
    outlineVariant = Color(0xFF282B36),
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun isDarkTheme(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun TracoTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isDarkTheme(mode)) Dark else Light,
        typography = AppTypography,
        content = content,
    )
}
