package io.github.oescal.sonydevicecenter.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DeviceCenterTheme(dark: Boolean = isSystemInDarkTheme(), dynamic: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (dynamic) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) darkColorScheme(
        primary = Color(0xFFB4CEA7), onPrimary = Color(0xFF203718),
        primaryContainer = Color(0xFF354D2D), onPrimaryContainer = Color(0xFFD0EAC3),
        secondary = Color(0xFFC3CCB9), secondaryContainer = Color(0xFF3E4A36),
        background = Color(0xFF11150F), onBackground = Color(0xFFE2E5DA),
        surface = Color(0xFF11150F), surfaceContainerLow = Color(0xFF1A1F17),
        surfaceContainer = Color(0xFF20271C), surfaceContainerHigh = Color(0xFF2B3325),
        surfaceContainerHighest = Color(0xFF343B2F), onSurface = Color(0xFFE2E5DA),
        surfaceTint = Color(0xFFB4CEA7), outline = Color(0xFF8E9985), outlineVariant = Color(0xFF444E3C),
        onSurfaceVariant = Color(0xFFC4CCBB))
    else lightColorScheme(
        primary = Color(0xFF486440), onPrimary = Color.White,
        primaryContainer = Color(0xFFD0EAC3), onPrimaryContainer = Color(0xFF12210C),
        secondary = Color(0xFF58634F), secondaryContainer = Color(0xFFE0E7D7),
        background = Color(0xFFF8F9F3), onBackground = Color(0xFF191D16),
        surface = Color(0xFFF8F9F3), surfaceContainerLow = Color(0xFFF0F3E9),
        surfaceContainer = Color(0xFFE9EEE2), surfaceContainerHigh = Color(0xFFE8EDDF),
        surfaceContainerHighest = Color(0xFFE1E7D9), onSurface = Color(0xFF191D16),
        surfaceTint = Color(0xFF486440), outline = Color(0xFF737D6A), outlineVariant = Color(0xFFC2CBB8),
        onSurfaceVariant = Color(0xFF454C3F))
    MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(), content = content)
}
