package com.nuvix.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val NuvixBackground = Color(0xFF0B0E14)
val NuvixSurface = Color(0xFF131823)
val NuvixSurfaceVariant = Color(0xFF1B2333)
val NuvixOutline = Color(0xFF283449)
val NuvixAccent = Color(0xFF38BDF8)
val NuvixAccentSoft = Color(0xFF0EA5E9)
val NuvixOledPixel = Color(0xFF7DD3FC)
val NuvixSuccess = Color(0xFF22C55E)
val NuvixWarning = Color(0xFFF59E0B)
val NuvixError = Color(0xFFEF4444)
val NuvixTextPrimary = Color(0xFFF1F5F9)
val NuvixTextSecondary = Color(0xFF94A3B8)

private val NuvixDarkColorScheme = darkColorScheme(
    primary = NuvixAccent,
    onPrimary = Color(0xFF04131E),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = NuvixAccentSoft,
    onSecondary = Color(0xFF04131E),
    background = NuvixBackground,
    onBackground = NuvixTextPrimary,
    surface = NuvixSurface,
    onSurface = NuvixTextPrimary,
    surfaceVariant = NuvixSurfaceVariant,
    onSurfaceVariant = NuvixTextSecondary,
    outline = NuvixOutline,
    error = NuvixError,
    onError = Color.White,
    errorContainer = Color(0xFF3B1519),
    onErrorContainer = Color(0xFFFECACA)
)

@Composable
fun NuvixTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NuvixDarkColorScheme,
        content = content
    )
}
