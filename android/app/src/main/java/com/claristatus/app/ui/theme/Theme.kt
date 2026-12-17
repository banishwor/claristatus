package com.claristatus.app.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// Dark only (UI pack C8, Bani's call): there is no light scheme. The
// previous LightColorScheme was a byte-copy of this dark scheme under a
// misleading name, so it was deleted rather than implemented; the app
// always renders dark regardless of the system setting.
private val DarkColorScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = ObsidianBackground,
    primaryContainer = ObsidianCard,
    onPrimaryContainer = EmeraldLight,
    secondary = AccentBlue,
    onSecondary = ObsidianBackground,
    background = ObsidianBackground,
    onBackground = TextPrimary,
    surface = ObsidianSurface,
    onSurface = TextPrimary,
    surfaceVariant = ObsidianCard,
    onSurfaceVariant = TextSecondary,
    outline = ObsidianBorder
)

@Composable
fun ClariStatusTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = Typography,
        content = content
    )
}

// Screen surfaces own the inset background. Dialog windows manage their own icons.
@Composable
internal fun SystemBarContrast(lightSurface: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, lightSurface) {
        val window = (view.context as? Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val status = bars?.isAppearanceLightStatusBars ?: false
        val navigation = bars?.isAppearanceLightNavigationBars ?: false
        bars?.isAppearanceLightStatusBars = lightSurface
        bars?.isAppearanceLightNavigationBars = lightSurface
        onDispose {
            bars?.isAppearanceLightStatusBars = status
            bars?.isAppearanceLightNavigationBars = navigation
        }
    }
}
