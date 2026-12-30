package app.zappwerk.remote.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.zappwerk.remote.ThemeMode

/** The one signal colour, reserved for OK and the main action. */
val Signal = Color(0xFFFFC20E)
val OnSignal = Color(0xFF1B1D1F)
val PowerRed = Color(0xFFD93A2B)

private val Light = lightColorScheme(
    primary = Signal, onPrimary = OnSignal,
    primaryContainer = Signal, onPrimaryContainer = OnSignal,
    secondary = Color(0xFF3B444A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFC6CDD2), onSecondaryContainer = Color(0xFF1B1F22),
    tertiary = Color(0xFF6B5200),
    background = Color(0xFFDDE1E4), onBackground = Color(0xFF1B1F22),
    surface = Color(0xFFDDE1E4), onSurface = Color(0xFF1B1F22), onSurfaceVariant = Color(0xFF4A5359),
    surfaceContainerLow = Color(0xFFE9ECEE), surfaceContainer = Color(0xFFF1F3F4),
    surfaceContainerHigh = Color(0xFFF7F8F9), surfaceContainerHighest = Color(0xFFCDD3D7),
    outline = Color(0xFF6C767D), outlineVariant = Color(0xFFBAC2C7),
    error = Color(0xFFB3261E), onError = Color.White,
)

private val Dark = darkColorScheme(
    primary = Signal, onPrimary = OnSignal,
    primaryContainer = Signal, onPrimaryContainer = OnSignal,
    secondary = Color(0xFFC3CBD0), onSecondary = Color(0xFF1B1F22),
    secondaryContainer = Color(0xFF3A4247), onSecondaryContainer = Color(0xFFEDF0F2),
    tertiary = Signal,
    background = Color(0xFF15181A), onBackground = Color(0xFFEDF0F2),
    surface = Color(0xFF15181A), onSurface = Color(0xFFEDF0F2), onSurfaceVariant = Color(0xFFA7B0B6),
    surfaceContainerLow = Color(0xFF1D2124), surfaceContainer = Color(0xFF262B2F),
    surfaceContainerHigh = Color(0xFF2D3337), surfaceContainerHighest = Color(0xFF394045),
    outline = Color(0xFF7F8990), outlineVariant = Color(0xFF3B4348),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
)

@Composable
fun ZappwerkTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
