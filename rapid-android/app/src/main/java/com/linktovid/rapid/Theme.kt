package com.linktovid.rapid

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@Composable
fun LinktovidRapidTheme(
    themeMode: ThemeMode,
    accentStyle: AccentStyle,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val dark = when (themeMode) {
        ThemeMode.AMOLED, ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val primary = when (accentStyle) {
        AccentStyle.RAPID_CYAN -> Color(0xFF00E5FF)
        AccentStyle.INDIGO -> Color(0xFF6366F1)
        AccentStyle.EMERALD -> Color(0xFF10B981)
        AccentStyle.ROSE -> Color(0xFFF43F5E)
        AccentStyle.AMBER -> Color(0xFFFFB300)
        AccentStyle.DYNAMIC -> Color(0xFF00E5FF)
    }
    val secondary = if (accentStyle == AccentStyle.RAPID_CYAN) Color(0xFFFFB300) else primary.copy(alpha = 0.8f)

    val colors = if (accentStyle == AccentStyle.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val base = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        if (themeMode == ThemeMode.AMOLED) base.copy(background = Color.Black, surface = Color(0xFF0A0A0A)) else base
    } else if (dark) {
        val bg = if (themeMode == ThemeMode.AMOLED) Color.Black else Color(0xFF121216)
        val surf = if (themeMode == ThemeMode.AMOLED) Color(0xFF0B0B0E) else Color(0xFF1B1B22)
        darkColorScheme(
            primary = primary,
            onPrimary = Color.Black,
            secondary = secondary,
            background = bg,
            surface = surf,
            surfaceVariant = Color(0xFF17181E)
        )
    } else {
        lightColorScheme(
            primary = primary,
            secondary = secondary
        )
    }

    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
